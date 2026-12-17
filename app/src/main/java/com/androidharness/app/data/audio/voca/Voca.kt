package com.androidharness.app.data.audio.voca

/**
 * tiny-voca's token table and IPA tokenizer, ported 1:1 from the model's own front end
 * (code/tiny_voca/text.py in the model repository). The order of SYMBOLS is the model's
 * embedding order: reordering it, or dropping a symbol, breaks the model.
 */
object Voca {
    const val PAD = "<pad>"
    const val BOS = "<bos>"
    const val EOS = "<eos>"
    const val SP = "<sp>"
    const val UNK = "<unk>"
    const val SAMPLE_RATE = 24000
    const val FEMALE = 1L
    const val MALE = 0L

    val SPECIALS = listOf(PAD, BOS, EOS, SP, UNK)
    val PUNCTUATION = listOf(",", ".", "?", "!", ";", ":", "\u2026")
    private val PUNCT_MAP = mapOf(
        "\u060C" to ",", "," to ",", "." to ".", "\u061F" to "?", "?" to "?",
        "!" to "!", "\u061B" to ";", ";" to ";", ":" to ":", "\u2026" to "\u2026"
    )
    private val CONJ = mapOf("\u0648" to listOf("w", "i"), "\u0641" to listOf("f", "a"))
    private val PREFIX = mapOf(
        "\u0648" to listOf("w", "i"), "\u0641" to listOf("f", "a"), "\u0628" to listOf("b", "i"),
        "\u0643" to listOf("k", "a"), "\u0639" to listOf("\u0295", "a"), "\u0644" to listOf("l", "i")
    )
    private val SUN_EN = setOf("t", "d", "s", "z", "n", "l", "\u0279", "\u0283", "\u03B8", "\u00F0")

    private val AR_CONSONANTS = listOf("b", "t", "d", "k", "ɡ", "q", "ʔ", "f", "v", "p", "s", "z", "ʃ", "ʒ", "x", "ɣ", "ħ", "ʕ", "h", "m", "n", "l", "r", "w", "j")
    private val AR_VOWELS = listOf("a", "aː", "i", "iː", "u", "uː", "e", "eː", "o", "oː", "ɑ", "ɑː")
    private val EN_CONSONANTS = listOf("p", "b", "t", "d", "k", "ɡ", "f", "v", "θ", "ð", "s", "z", "ʃ", "ʒ", "h", "m", "n", "ŋ", "l", "ɹ", "j", "w", "tʃ", "dʒ", "ɾ", "ʔ")
    private val EN_VOWELS = listOf("ə", "ɐ", "ɚ", "ᵻ", "ɪ", "i", "iː", "ɛ", "æ", "ʌ", "ɑː", "ɔ", "ɔː", "ʊ", "uː", "ɜː", "eɪ", "aɪ", "ɔɪ", "oʊ", "aʊ", "iə", "oː", "ɑːɹ", "ɔːɹ", "oːɹ", "ɪɹ", "ɛɹ", "ʊɹ", "aɪɚ", "aɪə", "əl", "n̩")

    private val CONSONANTS: List<String> = (AR_CONSONANTS + EN_CONSONANTS).distinct()
    private val VOWELS: List<String> = (AR_VOWELS + EN_VOWELS).distinct().filter { it !in CONSONANTS }
    private val PHONES: List<String> = CONSONANTS + VOWELS

    /** The model's whole token table, in embedding order. */
    val SYMBOLS: List<String> = SPECIALS + PUNCTUATION + PHONES
    val SYMBOL_TO_ID: Map<String, Int> = SYMBOLS.withIndex().associate { it.value to it.index }
    val PHONE_SET: Set<String> = PHONES.toSet()
    private val VOWEL_CHARS = setOf('a', 'i', 'u', 'e', 'o', '\u0251')
    private val AR_CONSONANT_CHARS: Set<String> = AR_CONSONANTS.toSet()
    private val STRESS_MARKS = mapOf('\u02C8' to 1, '\u02CC' to 2)


    /** One phoneme with the model's two side features: stress (0/1/2) and optional (0/1). */
    class Phone(val sym: String, val stress: Int, val optional: Int)

    /** A run of one kind inside a phrase. Arabic runs carry IPA; English runs carry their phones. */
    class Run(
        val kind: String,
        val text: String,
        val ipa: String = "",
        val words: List<List<Phone>> = emptyList(),
        val article: Pair<String, String>? = null
    )

    class Phrase(val punct: String, val runs: List<Run>)

    class Encoded(val symbols: List<String>, val ids: IntArray, val stress: IntArray, val optional: IntArray)

    /**
     * arz IPA of one run -> words of phones. A "ː" after a consonant is a geminate and becomes
     * two identical consonants; after a vowel it makes the long vowel a single token.
     */
    fun tokenizeIpa(ipa: String): List<List<Phone>> {
        val out = ArrayList<List<Phone>>()
        for (word in ipa.split(Regex("\\s+")).filter { it.isNotEmpty() }) {
            val cur = ArrayList<Phone>()
            var pending = 0
            var i = 0
            while (i < word.length) {
                val ch = word[i]
                val mark = STRESS_MARKS[ch]
                if (mark != null) { pending = mark; i++; continue }
                val long = i + 1 < word.length && word[i + 1] == 'ː'
                when {
                    VOWEL_CHARS.contains(ch) -> {
                        cur.add(Phone(if (long) ch.toString() + "ː" else ch.toString(), pending, 0))
                        pending = 0
                    }
                    AR_CONSONANT_CHARS.contains(ch.toString()) -> {
                        cur.add(Phone(ch.toString(), 0, 0))
                        if (long) cur.add(Phone(ch.toString(), 0, 0))
                    }
                    ch == 'ː' -> { }
                    else -> cur.add(Phone(ch.toString(), 0, 0))
                }
                i += if (long) 2 else 1
            }
            if (cur.isNotEmpty()) out.add(cur)
        }
        return out
    }

    /** The phones of the Egyptian article il before an English word, and their optional flags. */
    private fun article(pre: String, al: String, firstPhone: String, phraseInitial: Boolean): Pair<List<String>, List<Int>> {
        val ph = ArrayList<String>()
        val opt = ArrayList<Int>()
        for (ch in pre) {
            val add = PREFIX[ch.toString()] ?: continue
            ph.addAll(add); opt.add(0); opt.add(0)
        }
        if (al == "لل") {
            ph.add("l"); ph.add("i"); opt.add(0); opt.add(0)
        } else if (al.isEmpty()) {
            return ph to opt
        } else if (pre.isEmpty()) {
            if (phraseInitial) { ph.add("ʔ"); ph.add("i"); opt.add(1); opt.add(0) }
            else { ph.add("i"); opt.add(1) }
        }
        ph.add(if (firstPhone in SUN_EN) firstPhone else "l"); opt.add(0)
        return ph to opt
    }

    /**
     * Phrases -> the model's token ids, with the stress and optional features beside them.
     * This is the assembly step of the reference front end, unchanged.
     */
    fun encode(phrases: List<Phrase>): Encoded {
        val symbols = ArrayList<String>()
        val stress = ArrayList<Int>()
        val optional = ArrayList<Int>()
        fun add(sym: String, st: Int = 0, op: Int = 0) { symbols.add(sym); stress.add(st); optional.add(op) }
        add(BOS)
        for (phrase in phrases) {
            var first = true
            for (run in phrase.runs) {
                var words: List<List<Phone>>
                if (run.kind == "ar") {
                    val got = tokenizeIpa(run.ipa).toMutableList()
                    val firstWord = run.text.split(Regex("\\s+")).firstOrNull() ?: ""
                    if (got.isNotEmpty() && CONJ.containsKey(firstWord)) {
                        val conj = CONJ[firstWord]!!
                        got[0] = conj.map { Phone(it, 0, 0) }
                    } else if (got.isNotEmpty() && !first && firstWord.startsWith("ا") &&
                        got[0].size > 1 && got[0][0].sym == "ʔ") {
                        val w = got[0].toMutableList()
                        w[0] = Phone(w[0].sym, w[0].stress, 1)
                        w[1] = Phone(w[1].sym, w[1].stress, 1)
                        got[0] = w
                    }
                    words = got
                } else {
                    val w = run.words.map { it.toMutableList() }.toMutableList()
                    val art = run.article
                    if (w.isNotEmpty() && w[0].isNotEmpty() && art != null) {
                        val (ph, op) = article(art.first, art.second, w[0][0].sym, first)
                        val head = ph.mapIndexed { idx, p -> Phone(p, 0, op.getOrElse(idx) { 0 }) }
                        w[0] = (head + w[0]).toMutableList()
                    }
                    words = w
                }
                for (w in words) {
                    if (w.isEmpty()) continue
                    if (symbols.last() != BOS && symbols.last() !in PUNCTUATION) add(SP)
                    for (p in w) {
                        if (PHONE_SET.contains(p.sym)) add(p.sym, p.stress, p.optional) else add(UNK)
                    }
                    first = false
                }
            }
            if (phrase.punct.isNotEmpty() && symbols.last() != BOS && symbols.last() !in PUNCTUATION) {
                add(PUNCT_MAP[phrase.punct] ?: ",")
            }
        }
        add(EOS)
        val ids = IntArray(symbols.size) { SYMBOL_TO_ID[symbols[it]] ?: SYMBOL_TO_ID[UNK]!! }
        return Encoded(symbols, ids, stress.toIntArray(), optional.toIntArray())
    }
}
