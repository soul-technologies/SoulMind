package com.androidharness.app.data.audio.voca

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import com.androidharness.app.data.audio.TtsTextChunker
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * tiny-voca on the phone, end to end: the arz espeak fork phonemises, the Kotlin front end repairs
 * the IPA into Cairene surface form, the token table turns it into the model's symbols, and the
 * ONNX model speaks, and the samples are written to a WAV that the app's own player plays.
 *
 * The ONNX runtime is the one the app ships as a dependency (onnxruntime-android). Nothing else in
 * this app uses it, so there is no second runtime and no version to satisfy twice.
 *
 * The model file is not in the APK (27 MB). It is downloaded once and pinned by size and hash, so a
 * cut download can never be mistaken for a model.
 */
class VocaTts(private val dir: File) {

    companion object {
        const val MODEL = "tiny-voca-neural-egyptian-fp32.onnx"

        /** The model's own home: Apache-2.0, published by its author. One file, 27 MB. */
        const val URL =
            "https://huggingface.co/oddadmix/tiny-voca-neural-egyptian-code-switching/resolve/main/" + MODEL
        const val RATE = 24000

        /** Speaker 1 in the model is the voice he approved by ear. */
        const val VOICE = 1L

        /** The exact size the publisher ships. A file that is not this size is not the model. */
        const val EXPECTED = 27_285_164L
        const val MODEL_SHA = "f3099dc042bfb9c66d0f61802c23e11c0f601102c618a751deb3dee4e8716a64"

        /** The eSpeak data archive we publish, pinned by size and hash. */
        const val ESPEAK_ZIP_BYTES = 16_659_060L
        const val ESPEAK_ZIP_SHA = "7e605dc857358eac3b3bc5e1b8b555b703c27a453f773e41d96db8df9279ac5f"

        private const val GAP_MS = 90
        private const val CHUNK_CHARS = 400
    }

    @Volatile
    var failed: String? = null
        private set

    @Volatile
    var ready = false
        private set

    @Volatile
    private var stopFlag = false

    private var env: OrtEnvironment? = null
    private var session: OrtSession? = null

    fun modelFile(): File = File(dir, MODEL)

    /** Present means present in full: a truncated file is treated as absent, never loaded. */
    fun modelsPresent(): Boolean {
        val f = modelFile()
        return f.exists() && f.length() == EXPECTED
    }

    fun espeakProvisioned(): Boolean = espeakDataDir() != null

    /**
     * Downloads the model once, and only accepts it when the size and hash are exactly right.
     *
     * A cut connection is the normal case on a phone: every attempt resumes from the bytes already
     * on disk with a Range request, and the file is only moved into place when it verifies.
     */
    fun download(url: String = URL, progress: (Int) -> Unit = {}): String? {
        val out = modelFile()
        if (modelsPresent()) return null
        try { if (out.exists()) out.delete() } catch (e: Exception) { }
        val tmp = File(dir, MODEL + ".part")
        var lastError = ""
        for (attempt in 1..3) {
            var conn: java.net.HttpURLConnection? = null
            try {
                dir.mkdirs()
                val have = if (tmp.exists()) tmp.length() else 0L
                conn = (java.net.URL(url).openConnection() as java.net.HttpURLConnection)
                conn.connectTimeout = 20000
                conn.readTimeout = 45000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", "SoulMind/Android")
                if (have > 0) conn.setRequestProperty("Range", "bytes=" + have + "-")
                conn.connect()
                val code = conn.responseCode
                if (code != 200 && code != 206) {
                    conn.disconnect()
                    lastError = "السيرفر رجّع $code"
                    if (code in 400..499) break
                    continue
                }
                // 200 means the server ignored the Range header: start from zero.
                val base = if (code == 206) have else 0L
                if (base == 0L) { try { tmp.delete() } catch (e: Exception) { } }
                val total = if (conn.contentLengthLong > 0) base + conn.contentLengthLong else EXPECTED
                var got = base
                var lastPct = -1
                conn.inputStream.use { ins ->
                    java.io.FileOutputStream(tmp, base > 0).use { fos ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = ins.read(buf)
                            if (n <= 0) break
                            fos.write(buf, 0, n)
                            got += n
                            if (total > 0) {
                                val pct = (got * 100 / total).toInt()
                                if (pct != lastPct) { lastPct = pct; progress(pct) }
                            }
                        }
                        fos.flush()
                    }
                }
                conn.disconnect()
                if (got == EXPECTED && sha256(tmp) == MODEL_SHA) {
                    if (!tmp.renameTo(out)) {
                        tmp.copyTo(out, overwrite = true)
                        tmp.delete()
                    }
                    return if (modelsPresent()) null else {
                        try { out.delete() } catch (e: Exception) { }
                        "الملف نزل بحجم غلط — جرّب تاني"
                    }
                }
                lastError = "نزل $got من $EXPECTED بايت"
            } catch (t: Throwable) {
                lastError = t.message ?: t.javaClass.simpleName
                try { conn?.disconnect() } catch (e: Exception) { }
            }
            // Keep the .part and try again from where it stopped.
        }
        try { tmp.delete() } catch (e: Exception) { }
        return "مش قادر أنزّل الموديل: $lastError"
    }

    /**
     * Puts the eSpeak data tree on the phone, once, and only accepts a complete one.
     *
     * The APK ships the library but not its data, and without the data eSpeak cannot phonemise a
     * single word. The archive is ours, its hash is pinned, and it is extracted beside the real
     * folder and swapped in only after every entry landed.
     */
    fun provisionEspeak(baseUrl: String, progress: (Int) -> Unit = {}): String? {
        if (espeakDataDir() != null) return null
        val zip = File(dir, "espeak-data.zip.part")
        val staging = File(dir, "espeak-ng-data.new")
        try {
            dir.mkdirs()
            var conn: java.net.HttpURLConnection? = null
            try {
                conn = (java.net.URL(baseUrl.trimEnd('/') + "/espeak-arz-data.zip").openConnection()
                        as java.net.HttpURLConnection)
                conn.connectTimeout = 20000
                conn.readTimeout = 45000
                conn.instanceFollowRedirects = true
                conn.setRequestProperty("User-Agent", "SoulMind/Android")
                conn.connect()
                if (conn.responseCode != 200) return "السيرفر رجّع ${conn.responseCode} على بيانات الصوت"
                val total = conn.contentLengthLong
                var got = 0L
                var lastPct = -1
                conn.inputStream.use { ins ->
                    zip.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            val n = ins.read(buf)
                            if (n <= 0) break
                            out.write(buf, 0, n)
                            got += n
                            if (total > 0) {
                                val pct = (got * 100 / total).toInt()
                                if (pct != lastPct) { lastPct = pct; progress(pct) }
                            }
                        }
                    }
                }
            } finally {
                try { conn?.disconnect() } catch (e: Exception) { }
            }
            if (zip.length() != ESPEAK_ZIP_BYTES) {
                zip.delete()
                return "بيانات الصوت نزلت ناقصة (${zip.length()} من $ESPEAK_ZIP_BYTES)"
            }
            val sha = sha256(zip)
            if (sha != ESPEAK_ZIP_SHA) {
                zip.delete()
                return "بيانات الصوت مش مطابقة للبصمة"
            }
            if (staging.exists()) staging.deleteRecursively()
            staging.mkdirs()
            var files = 0
            java.util.zip.ZipInputStream(zip.inputStream().buffered()).use { zin ->
                while (true) {
                    val e = zin.nextEntry ?: break
                    val out = File(staging, e.name)
                    if (e.isDirectory) { out.mkdirs(); continue }
                    out.parentFile?.mkdirs()
                    out.outputStream().use { fos -> zin.copyTo(fos, 64 * 1024) }
                    files++
                }
            }
            zip.delete()
            if (files < 5) { staging.deleteRecursively(); return "الملف فاضي — جرّب تاني" }
            val target = File(dir, "espeak-ng-data")
            if (target.exists()) target.deleteRecursively()
            if (!staging.renameTo(target)) {
                staging.copyRecursively(target, overwrite = true)
                staging.deleteRecursively()
            }
            return if (espeakDataDir() != null) null else "بيانات الصوت ناقصة بعد الفك"
        } catch (t: Throwable) {
            try { zip.delete() } catch (e: Exception) { }
            try { staging.deleteRecursively() } catch (e: Exception) { }
            return "مش قادر أنزّل بيانات الصوت: " + (t.message ?: t.javaClass.simpleName)
        }
    }

    private fun sha256(f: File): String = try {
        val d = java.security.MessageDigest.getInstance("SHA-256")
        f.inputStream().use { ins ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = ins.read(buf)
                if (n <= 0) break
                d.update(buf, 0, n)
            }
        }
        d.digest().joinToString("") { String.format("%02x", it) }
    } catch (e: Throwable) { "" }

    /**
     * Loads espeak and the ONNX session. Null on success, a plain Arabic reason otherwise.
     * Nothing here can kill the process: espeak is initialised with DONT_EXIT, and every failure
     * is a returned string.
     */
    @Synchronized
    fun prepare(): String? {
        if (ready) return null
        if (!modelsPresent()) return "ملف تايني فوكا مش موجود أو ناقص"
        val dataParent = espeakDataDir() ?: return "بيانات espeak مش موجودة على التليفون"
        val espeakErr = VocaEspeak.init(dataParent)
        if (espeakErr != null) return "espeak مش قادر يقرا بياناته: $espeakErr"
        return try {
            val e = OrtEnvironment.getEnvironment()
            val opts = OrtSession.SessionOptions()
            opts.setIntraOpNumThreads(4)
            val s = e.createSession(modelFile().absolutePath, opts)
            env = e
            session = s
            ready = true
            null
        } catch (t: Throwable) {
            val why = t.message ?: t.javaClass.simpleName
            failed = why
            "مش قادر أحمّل الموديل: $why"
        }
    }

    /**
     * Where the arz data lives on the phone. espeak wants the folder that holds its
     * "espeak-ng-data" tree, and a real tree has the arz voice in it.
     */
    private fun espeakDataDir(): String? {
        val roots = listOf(
            File(dir, "espeak-ng-data"),
            File(dir, "espeak-arz-data/espeak-ng-data")
        )
        for (root in roots) {
            if (File(root, "voices/!v/ar").exists() || File(root, "lang/arz").exists() ||
                File(root, "voices/arz").exists() || File(root, "phondata").exists()
            ) {
                return root.parentFile?.absolutePath ?: dir.absolutePath
            }
        }
        return null
    }

    /**
     * One sentence of Egyptian Arabic -> the model's tokens. English runs are refused rather than
     * guessed: the phone only carries the arz voice, and a wrong phoneme is worse than a clear no.
     */
    fun encode(text: String): Voca.Encoded? {
        val phrases = ArrayList<Voca.Phrase>()
        for (p in TextPlan.splitPhrases(TextPlan.normalize(text))) {
            val runs = ArrayList<Voca.Run>()
            for (r in TextPlan.runs(p.text)) {
                if (r.kind != "ar") {
                    failed = "في كلام إنجليزي في الجملة — لسه مش متوصل"
                    return null
                }
                val ipa = VocaEspeak.phonemes(r.text)
                if (ipa.isBlank()) {
                    failed = "espeak مرجّعش نطق للجملة: " + VocaEspeak.lastError()
                    return null
                }
                val fixed = ipa.trim().split(" ").filter { it.isNotBlank() }
                    .joinToString(" ") { w ->
                        Postprocess.finishWord(Postprocess.prepareWord(w))
                    }
                runs.add(Voca.Run(r.kind, r.text, ipa = fixed, article = r.article))
            }
            phrases.add(Voca.Phrase(p.punct, runs))
        }
        if (phrases.isEmpty()) {
            failed = "مفيش كلام يتنطق"
            return null
        }
        return Voca.encode(phrases)
    }

    /** The model's audio for one encoded sentence, at 24 kHz mono. */
    private fun synth(enc: Voca.Encoded, speed: Float): FloatArray? {
        val e = env ?: return null
        val s = session ?: return null
        if (enc.ids.isEmpty()) return null
        val n = enc.ids.size
        var tensors: List<OnnxTensor> = emptyList()
        try {
            val tokens = LongArray(n) { enc.ids[it].toLong() }
            val stress = LongArray(n) { enc.stress[it].toLong() }
            val tokT = OnnxTensor.createTensor(e, LongBuffer.wrap(tokens), longArrayOf(1, n.toLong()))
            val strT = OnnxTensor.createTensor(e, LongBuffer.wrap(stress), longArrayOf(1, n.toLong()))
            val voiceT = OnnxTensor.createTensor(e, LongBuffer.wrap(longArrayOf(VOICE)), longArrayOf(1))
            val speedT = OnnxTensor.createTensor(e, FloatBuffer.wrap(floatArrayOf(speed)), longArrayOf(1))
            tensors = listOf(tokT, strT, voiceT, speedT)
            val inputs = mapOf(
                "tokens" to tokT,
                "stress" to strT,
                "voice" to voiceT,
                "speed" to speedT,
            )
            s.run(inputs, setOf("audio")).use { result ->
                val value = result.get(0).value
                // The model returns [1, samples]; anything else is a shape we do not understand.
                return when (value) {
                    is Array<*> -> {
                        @Suppress("UNCHECKED_CAST")
                        val rows = value as Array<FloatArray>
                        if (rows.isEmpty()) null else rows[0]
                    }
                    is FloatArray -> value
                    else -> null
                }
            }
        } catch (t: Throwable) {
            failed = "الموديل مرجّعش صوت: " + (t.message ?: t.javaClass.simpleName)
            return null
        } finally {
            tensors.forEach { runCatching { it.close() } }
        }
    }

    /**
     * Renders [text] to a 24 kHz mono 16-bit WAV at [out]. Null on success, or the engine's own
     * reason on failure, in the words of whatever failed (espeak, the model, or the disk).
     */
    fun synthesize(text: String, speed: Float, out: File): String? {
        val err = prepare()
        if (err != null) return err
        stopFlag = false
        val samples = ArrayList<FloatArray>()
        var total = 0
        try {
            for (sentence in TtsTextChunker.chunk(text, CHUNK_CHARS)) {
                if (stopFlag) break
                val enc = encode(sentence) ?: return failed ?: "مش قادر أجهّز الجملة"
                val audio = synth(enc, speed) ?: return failed ?: "الموديل مرجّعش صوت"
                if (audio.isEmpty()) continue
                samples.add(audio)
                total += audio.size
                samples.add(FloatArray(RATE * GAP_MS / 1000))
                total += RATE * GAP_MS / 1000
            }
        } catch (t: Throwable) {
            failed = t.message ?: t.javaClass.simpleName
            return failed
        }
        if (total <= 0) return failed ?: "مفيش صوت يتولّد"
        return try {
            out.parentFile?.mkdirs()
            out.outputStream().buffered().use { fos ->
                writeWavHeader(fos, total)
                val buf = java.nio.ByteBuffer.allocate(8192 * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
                for (chunk in samples) {
                    var i = 0
                    while (i < chunk.size) {
                        buf.clear()
                        val n = minOf(8192, chunk.size - i)
                        for (k in 0 until n) {
                            val v = (chunk[i + k].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                            buf.putShort(v)
                        }
                        fos.write(buf.array(), 0, n * 2)
                        i += n
                    }
                }
            }
            null
        } catch (t: Throwable) {
            failed = t.message ?: t.javaClass.simpleName
            "مش قادر أكتب ملف الصوت: $failed"
        }
    }

    /** 44-byte RIFF header for 16-bit mono PCM at [RATE]. */
    private fun writeWavHeader(out: java.io.OutputStream, sampleCount: Int) {
        val dataBytes = sampleCount * 2
        val header = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray())
        header.putInt(36 + dataBytes)
        header.put("WAVE".toByteArray())
        header.put("fmt ".toByteArray())
        header.putInt(16)
        header.putShort(1)
        header.putShort(1)
        header.putInt(RATE)
        header.putInt(RATE * 2)
        header.putShort(2)
        header.putShort(16)
        header.put("data".toByteArray())
        header.putInt(dataBytes)
        out.write(header.array())
    }

    fun stop() { stopFlag = true }

    @Synchronized
    fun close() {
        VocaEspeak.close()
        runCatching { session?.close() }
        session = null
        ready = false
    }
}
