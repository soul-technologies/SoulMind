package com.androidharness.app.data.audio.voca

/**
 * Text preparation for tiny-voca: the part of the model's front end that decides what is Arabic,
 * what is English, and where the pauses are. Ported from code/tiny_voca/text.py.
 *
 * Nothing here phonemises. Arabic runs go to espeak-ng (the arz fork, shipped in the app); English
 * runs go to the English front end. This class only splits the text and marks the article that is
 * written for an English word ("الـ meeting" -> il + meeting).
 */
object TextPlan {

    /** Pause marks that end a phrase; the model gets one punctuation token per phrase. */
    const val PAUSE_PUNCT = "،,.؟?!:;؛…"

    /** A . , : between two digits belongs to the number, so it is swapped for a private-use
     *  stand-in before the phrase split and swapped back afterwards. */
    private val SEP_HOLD = mapOf('.' to '\uE0A1', ',' to '\uE0A2', ':' to '\uE0A3')
    private val SEP_BACK = SEP_HOLD.entries.associate { (k, v) -> v to k }

    private val AR_LETTER = Regex("[ء-يٱ]")
    private val ANY_LETTER_OR_DIGIT = Regex("[A-Za-z0-9]")
    private val LATIN_TOKEN = Regex("^[A-Za-z][A-Za-z0-9']*$|^[0-9]+[A-Za-z][A-Za-z0-9']*$")
    private val DIGITS = Regex("^[0-9\uE0A1\uE0A2\uE0A3]+$")

    /**
     * The article or bare prefix written before an English word:
     * (و|ف)? (ب|ك)? ال + tatweel, (و|ف)? لل + tatweel, or ع + ال + tatweel.
     * Groups: pre (prefix before the article), al ("ال" / "لل"), only (a bare prefix: بـ processor).
     */
    private val ARTICLE = Regex(
        "^(?<pre>[وف]?[بك]?|[وف]?ع)(?<al>ال|لل)ـ$|^(?<only>[وف]?[بكل])ـ$"
    )

    class Run(val kind: String, val text: String, val article: Pair<String, String>?)

    class Phrase(val text: String, val punct: String)

    /** One word group while the phrase is being walked: an Arabic run, an English run, or an article. */
    private class Pending(var kind: String, var text: String, var article: Pair<String, String>?)

    /** NFC, straight quotes, protected number separators, and the clean-ups the model was trained on. */
    fun normalize(text: String): String {
        var t = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFC)
            .replace('’', '\'').replace('‘', '\'')
        t = Regex("(?<=\\d)([.,:])(?=\\d)").replace(t) { m ->
            SEP_HOLD[m.groupValues[1][0]]?.toString() ?: m.value
        }
        t = Regex("ـ(?!\\s*[A-Za-z0-9])").replace(t, "")
        t = Regex("(?<=[A-Za-z0-9])\\+\\+").replace(t, " plus plus")
        t = Regex("(?<=[A-Za-z0-9])\\s*\\+\\s*(?=[A-Za-z0-9])").replace(t, " plus ")
        t = Regex("(?<=[A-Za-z])\\s*&\\s*(?=[A-Za-z])").replace(t, " and ").replace("&", " و ")
        t = Regex("[\"«»“”()\\[\\]{}<>*_~`|/\\\\]").replace(t, " ")
        t = Regex("(?<=[A-Za-z0-9])-(?=[A-Za-z0-9])").replace(t, " ")
        t = Regex("\\s*-\\s*").replace(t, " ")
        t = Regex("(?<=[A-Za-z])\\.(?=[A-Za-z])").replace(t, " dot ")
        t = Regex("(?<=[0-9])(?=[ء-ي])|(?<=[ء-ي])(?=[0-9])").replace(t, " ")
        t = Regex("ـ\\s*").replace(t, "ـ ")
        return t.replace(Regex("\\s+"), " ").trim()
    }

    private fun isPause(c: Char): Boolean = PAUSE_PUNCT.indexOf(c) >= 0

    /**
     * Split at pause punctuation. A phrase keeps the first mark that closed it; "" means the text
     * simply ended. A mark with no words before it is attached to the phrase before it.
     */
    fun splitPhrases(text: String): List<Phrase> {
        val norm = normalize(text)
        val out = ArrayList<Phrase>()
        val cur = StringBuilder()
        fun flush(punct: String) {
            val ph = cur.toString().trim()
            cur.setLength(0)
            if (ph.isNotEmpty() && (AR_LETTER.containsMatchIn(ph) || ANY_LETTER_OR_DIGIT.containsMatchIn(ph))) {
                out.add(Phrase(ph, punct))
            } else if (punct.isNotEmpty() && out.isNotEmpty()) {
                val last = out.removeAt(out.size - 1)
                out.add(Phrase(last.text, if (last.punct.isNotEmpty()) last.punct else punct))
            }
        }
        var i = 0
        while (i < norm.length) {
            val c = norm[i]
            if (isPause(c)) {
                val mark = c.toString()
                while (i < norm.length && isPause(norm[i])) i++
                flush(mark)
            } else {
                cur.append(c)
                i++
            }
        }
        flush("")
        return out
    }

    /**
     * The runs of one phrase: Arabic words together, English words together, with the article that
     * belongs to an English run. A number is English only right after an English word (iPhone 15),
     * otherwise the Arabic front end reads it as an Egyptian number.
     */
    fun runs(phrase: String): List<Run> {
        val pending = ArrayList<Pending>()
        for (raw in phrase.split(Regex("\\s+")).filter { it.isNotEmpty() }) {
            var w = raw
            val m = ARTICLE.find(w)
            if (m != null) {
                val pre = m.groups["pre"]?.value
                val al = m.groups["al"]?.value
                val only = m.groups["only"]?.value
                val article = if (al != null) Pair(pre ?: "", al) else Pair(only ?: "", "")
                pending.add(Pending("art", "", article))
                continue
            }
            val kind: String
            if (LATIN_TOKEN.matches(w)) {
                kind = "en"
            } else if (DIGITS.matches(w)) {
                kind = if (pending.isNotEmpty() && pending.last().kind == "en") "en" else "ar"
                w = if (kind == "ar") unhold(w) else unhold(w).replace(".", " point ")
            } else if (AR_LETTER.containsMatchIn(w)) {
                kind = "ar"
            } else {
                continue
            }
            if (pending.isNotEmpty() && pending.last().kind == kind) {
                pending.last().text = pending.last().text + " " + w
            } else {
                var article: Pair<String, String>? = null
                if (pending.isNotEmpty() && pending.last().kind == "art") {
                    article = pending.removeAt(pending.size - 1).article
                }
                if (article != null && kind != "en") {
                    // الـ before an Arabic word or a number is just Arabic: glue the prefix back on.
                    w = article.first + article.second + w
                    article = null
                }
                pending.add(Pending(kind, w, article))
            }
        }
        return pending.filter { it.kind != "art" }.map { Run(it.kind, it.text, it.article) }
    }

    private fun unhold(w: String): String {
        var s = w
        for ((k, v) in SEP_BACK) s = s.replace(k, v)
        return s
    }
}
