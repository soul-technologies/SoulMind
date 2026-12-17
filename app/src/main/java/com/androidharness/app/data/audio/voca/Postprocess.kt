package com.androidharness.app.data.audio.voca

/**
 * Word-level IPA post-processing: espeak's arz output -> Cairene surface form.
 *
 * Ported 1:1 from the model's own front end (arz_frontend/postprocess.py). Every function takes
 * and returns ONE word's IPA, no spaces. The order is fixed: prepareWord, then finishWord, then
 * caireneStress last, because every earlier step can move syllables.
 */
object Postprocess {

    const val V = "aeiouɑ"
    private val VSET = V.toSet()
    private val MARKS = "ˈˌːˤ".toSet()

    private val LANG_MARK = Regex("\\((?:en|arz|[a-z-]{2,8})\\)")
    private val STRIP_CHARS = "ˤ̪()[]{}.ˈˌ˞̃ʰʲʷ"

    /** Symbols the TTS has no token for, mapped onto their nearest phone. */
    private val STRAY = linkedMapOf(
        "aɪ" to "aj", "eɪ" to "eː", "oʊ" to "oː", "əʊ" to "oː", "aʊ" to "aw", "ɔɪ" to "oj", "ɪə" to "ija",
        "ə" to "a", "ɐ" to "a", "æ" to "a", "ʌ" to "a", "ɜ" to "e", "ɛ" to "e", "ɪ" to "i",
        "ɨ" to "i", "ʊ" to "u", "ɔ" to "o", "ɒ" to "o", "ø" to "e", "œ" to "e", "y" to "i",
        "ɚ" to "ar", "ᵻ" to "i", "ᵊ" to "", "θ" to "s", "ð" to "z", "ŋ" to "nɡ", "ɹ" to "r",
        "ɾ" to "r", "ɻ" to "r", "ʁ" to "ɣ", "χ" to "x", "ɫ" to "l", "ʤ" to "dʒ", "ʧ" to "tʃ",
        "ç" to "ʃ", "c" to "k", "g" to "ɡ", "ɟ" to "ɡ", "ʝ" to "j", "ɲ" to "nj", "ʎ" to "lj",
        "ɕ" to "ʃ", "ʂ" to "ʃ", "ʐ" to "ʒ", "ɖ" to "d", "ʈ" to "t", "β" to "b", "ɸ" to "f",
        "ʋ" to "w", "ɥ" to "w", "ɰ" to "w", "ʦ" to "ts", "ʣ" to "dz", "ʨ" to "tʃ", "ʥ" to "dʒ",
        "ɯ" to "u", "ɤ" to "o", "ʡ" to "ʔ", "ɦ" to "h", "ɧ" to "ʃ", "ɱ" to "m", "ɴ" to "n",
        "ɳ" to "n", "ɽ" to "r", "ʀ" to "r", "ᵝ" to ""
    )

    /** Longest keys first, so "aɪ" wins over "a". */
    private val STRAY_KEYS = STRAY.keys.sortedByDescending { it.length }

    private val GEMINATE = Regex("([^${V}ː])ː")
    private val TRIPLE = Regex("([^${V}ː])\\1\\1+")
    private val PROCLITIC_HIATUS = Regex("^([wblf]i|wu)(?=[${V}])")
    private val GLIDE = Regex("(?<=[^${V}ːj])iː?(?=[${V}])")
    private val DOUBLE_VOWEL = Regex("([${V}])ː?\\1ː?")
    private val BACK_PAIR = Regex("(?:ɑː?aː?|aː?ɑː?)")
    private val LONG = Regex("([${V}])ː")
    private val INITIAL_VOWEL = Regex("^(?=[${V}])")
    private val PROCLITIC_GLOTTAL = Regex("^((?:li|wi|wu|bi|fi|ha|ʕa|ka)ʔ)ʔ")
    private val SYL_VOWEL = Regex("[${V}]ː?")

    /** Step 1 on a whole espeak line, which may contain spaces. */
    fun stripMarkup(ph: String): String {
        var w = LANG_MARK.replace(ph, "")
        w = w.filter { it !in STRIP_CHARS }
        return w
    }

    private fun mapStray(w: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < w.length) {
            var hit: String? = null
            for (k in STRAY_KEYS) {
                if (w.startsWith(k, i)) { hit = k; break }
            }
            if (hit != null) {
                sb.append(STRAY[hit])
                i += hit.length
            } else {
                sb.append(w[i])
                i++
            }
        }
        return sb.toString()
    }

    /** Steps 1-6: one espeak word -> a canonical, inventory-only word. */
    fun prepareWord(word: String): String {
        var w = stripMarkup(word)
        w = GEMINATE.replace(w, "$1$1")
        w = mapStray(w)
        w = GEMINATE.replace(w, "$1$1")
        w = w.replace("ːː", "ː")
        w = TRIPLE.replace(w, "$1$1")
        w = PROCLITIC_HIATUS.replace(w, "$1ʔ")
        w = GLIDE.replace(w, "j")
        w = BACK_PAIR.replace(w, "ɑː")
        w = DOUBLE_VOWEL.replace(w, "$1ː")
        return w
    }

    /** Step 7: keep only the last long vowel of a word; shorten the others. */
    fun oneLongVowel(w: String): String {
        val longs = LONG.findAll(w).toList()
        if (longs.size < 2) return w
        val sb = StringBuilder()
        var last = 0
        for (m in longs.dropLast(1)) {
            sb.append(w, last, m.groups[1]!!.range.first + 1)
            last = m.range.last + 1
        }
        sb.append(w, last, w.length)
        return sb.toString()
    }

    private fun isCons(ch: Char): Boolean = ch !in VSET && ch !in MARKS

    /** Step 8: a long vowel before two consonants shortens. */
    fun shortenVcc(w: String): String {
        val out = StringBuilder()
        var i = 0
        val n = w.length
        while (i < n) {
            val ch = w[i]
            if (ch in VSET && i + 1 < n && w[i + 1] == 'ː') {
                val rest = w.substring(i + 2)
                var j = 0
                val cons = StringBuilder()
                while (j < rest.length && isCons(rest[j])) { cons.append(rest[j]); j++ }
                if (cons.length >= 2) {
                    if (j == rest.length && cons.length == 2 && cons[0] == cons[1]) {
                        out.append(ch).append('ː').append(cons[0])
                        i = n
                        continue
                    }
                    if ((ch == 'e' || ch == 'o') && cons[0] != cons[1]) {
                        out.append(ch).append('ː')
                        i += 2
                        continue
                    }
                    out.append(ch)
                    i += 2
                    continue
                }
            }
            out.append(ch)
            i++
        }
        return out.toString()
    }

    /** Step 9: no CCC inside a word; break a cluster with an epenthetic vowel. */
    fun breakCcc(w: String): String {
        val run = ArrayList<Int>()
        for (k in w.indices) {
            val ch = w[k]
            if (ch in MARKS) continue
            if (ch in VSET) { run.clear(); continue }
            run.add(k)
            if (run.size == 3) {
                val rest = w.substring(run[2])
                val v = when {
                    rest.startsWith("hu") || rest.startsWith("kum") -> 'u'
                    rest.startsWith("ha") -> 'a'
                    else -> 'i'
                }
                return breakCcc(w.substring(0, run[2]) + v + w.substring(run[2]))
            }
        }
        return w
    }

    /** Step 10: every vowel-initial word carries a glottal onset. */
    fun initialGlottal(w: String): String = INITIAL_VOWEL.replace(w, "ʔ")

    /** Step 11: ب/ل/و/ف before a hamza-initial host keeps one glottal, not two. */
    fun procliticGlottal(w: String): String = PROCLITIC_GLOTTAL.replace(w, "$1")

    /** Steps 7-11. */
    fun finishWord(w0: String, repairClusters: Boolean = true, keepVcc: Boolean = false): String {
        var w = oneLongVowel(w0)
        if (!keepVcc) w = shortenVcc(w)
        if (repairClusters) w = breakCcc(w)
        w = initialGlottal(w)
        w = procliticGlottal(w)
        return w
    }

    /** A long vowel outside the stressed syllable is short in Cairene. */
    fun shortenUnstressed(w: String): String {
        val out = StringBuilder()
        var stressed = false
        var i = 0
        while (i < w.length) {
            val ch = w[i]
            if (ch == 'ˈ') {
                stressed = true
            } else if (ch in VSET) {
                if (i + 1 < w.length && w[i + 1] == 'ː') {
                    out.append(ch)
                    if (stressed) out.append('ː')
                    stressed = false
                    i += 2
                    continue
                }
                stressed = false
            }
            out.append(ch)
            i++
        }
        return out.toString()
    }

    /** Step 12: one primary stress by the Cairene rule (as espeak's stressRule 16). */
    fun caireneStress(word: String): String {
        val w = word.replace("ˈ", "").replace("ˌ", "")
        val nuclei = SYL_VOWEL.findAll(w).toList()
        val n = nuclei.size
        if (n == 0) return w

        fun consAfter(i: Int): Int {
            val end = if (i + 1 < n) nuclei[i + 1].range.first else w.length
            var c = 0
            for (k in nuclei[i].range.last + 1 until end) if (w[k] !in MARKS) c++
            return c
        }

        fun weight(i: Int): Int {
            var wt = if (nuclei[i].value.endsWith("ː")) 1 else 0
            val c = consAfter(i)
            if (c >= 2 || (c == 1 && i == n - 1)) wt += 1
            return wt
        }

        val last = n - 1
        val k: Int = when {
            n == 1 -> 0
            (nuclei[last].value.endsWith("ː") && consAfter(last) >= 1) || consAfter(last) >= 2 -> last
            weight(last - 1) >= 1 -> last - 1
            else -> {
                var ref = -1
                for (i in last - 2 downTo 0) {
                    if (weight(i) >= 1) { ref = i; break }
                }
                if ((last - 1 - ref - 1) % 2 == 0) last - 1 else last - 2
            }
        }
        val pos = nuclei[k].range.first
        return w.substring(0, pos) + "ˈ" + w.substring(pos)
    }

    /** The whole word pipeline, the way the reference calls it. */
    fun word(rawEspeakIpa: String): String = caireneStress(finishWord(prepareWord(rawEspeakIpa)))
}
