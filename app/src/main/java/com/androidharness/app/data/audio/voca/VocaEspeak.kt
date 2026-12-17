package com.androidharness.app.data.audio.voca

/**
 * The espeak-ng arz voice, behind the small JNI shim in cpp/voca_espeak.cpp.
 *
 * The library is loaded at run time there, so a missing library or data tree is a returned reason,
 * never a crash and never a process exit. Every method here mirrors that: it reports, it does not
 * throw.
 */
object VocaEspeak {

    @Volatile
    private var tried = false

    @Volatile
    private var lastFailure: String = ""

    /** True when the native side is loaded and phonemising. */
    @Volatile
    var ready: Boolean = false
        private set

    /** The reason the last attempt failed, in the native library's own words. */
    fun lastError(): String = if (lastFailure.isNotBlank()) lastFailure else nativeLastError().orEmpty()

    /**
     * Initialises espeak against the data tree at [dataDir] and selects the arz voice.
     * Returns null on success, or a plain reason on failure.
     */
    @Synchronized
    fun init(dataDir: String): String? {
        if (ready) return null
        val err = try {
            nativeInit(dataDir)
        } catch (t: Throwable) {
            // UnsatisfiedLinkError on an ABI we did not build the shim for.
            "مكتبة espeak مش موجودة على الجهاز (" + (t.message ?: t.javaClass.simpleName) + ")"
        }
        tried = true
        if (err.isNullOrBlank()) {
            ready = true
            lastFailure = ""
            return null
        }
        ready = false
        lastFailure = err
        return err
    }

    /** One sentence of Egyptian Arabic to IPA. Empty when espeak is not ready. */
    fun phonemes(text: String): String = try {
        if (!ready) "" else nativePhonemes(text)
    } catch (t: Throwable) {
        lastFailure = t.message ?: t.javaClass.simpleName
        ""
    }

    fun close() {
        try {
            if (tried) nativeClose()
        } catch (t: Throwable) {
            // Nothing to do: the library is going away with the process anyway.
        }
        ready = false
    }

    private external fun nativeInit(dataDir: String): String
    private external fun nativePhonemes(text: String): String
    private external fun nativeClose(): Boolean
    private external fun nativeLastError(): String

    init {
        // The shim lives in libharness_espeak.so and is loaded on first use of this object.
        try {
            System.loadLibrary("harness_espeak")
        } catch (t: Throwable) {
            lastFailure = "مكتبة espeak مش موجودة في النسخة دي (" + (t.message ?: t.javaClass.simpleName) + ")"
        }
    }
}
