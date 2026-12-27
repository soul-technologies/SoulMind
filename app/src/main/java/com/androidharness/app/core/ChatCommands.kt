package com.androidharness.app.core

import com.androidharness.app.reminders.ReminderRepeat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters

/**
 * Reads the two things a person asks for in plain words, without a model:
 * "فكرني بعد ساعة" and "افتكر إن ...".
 *
 * It exists because the small on-device model cannot call tools. When tools are
 * off, nothing else would turn those sentences into a real alarm or a real memory.
 * Everything here is pure (no Android, no clock), so the rules are unit tested and
 * every phrase it does not fully understand returns null and the message goes to
 * the model exactly as before.
 */
object ChatCommands {

    /** A reminder the person asked for, already resolved to wall-clock time. */
    data class ReminderAsk(
        val text: String,
        val at: LocalDateTime,
        val repeat: ReminderRepeat = ReminderRepeat.NONE,
        /** True when the sentence was Arabic, so the reply comes back in Arabic too. */
        val arabic: Boolean = true,
    )

    /** A fact the person asked to keep. */
    data class MemoryAsk(val text: String, val arabic: Boolean = true)

    // ---------------------------------------------------------------- triggers

    private val reminderTriggers = listOf(
        "فكرني", "فكرنى", "ذكرني", "ذكرنى", "افتكرني", "افتكرنى", "نبهني", "نبهنى", "بلغني", "بلغنى",
    )
    private val memoryTriggers = listOf(
        "افتكر ان", "افتكر اني", "افتكر إن", "احفظ ان", "احفظ اني", "سجل ان", "خد بالك ان", "متنساش ان",
        "خلي بالك ان", "اعرف ان",
    )
    private val englishReminder = Regex("^\\s*remind me\\b(.*)$", RegexOption.IGNORE_CASE)
    private val englishMemory = Regex("^\\s*(remember that|note that|keep in mind that)\\b(.*)$", RegexOption.IGNORE_CASE)

    // ---------------------------------------------------------------- entry

    /** A reminder request, or null when the sentence is not one or was not understood. */
    fun reminder(input: String, now: LocalDateTime): ReminderAsk? {
        val raw = input.trim()
        if (raw.isEmpty() || raw.length > 300) return null
        englishReminder.find(raw)?.let { match ->
            return englishReminder(match.groupValues[1], now)
        }
        val tokens = raw.split(Regex("\\s+"))
        val norm = tokens.map { normalise(it) }
        val trigger = reminderTriggers.firstOrNull { t ->
            val parts = t.split(" ")
            norm.size >= parts.size && parts.indices.all { norm[it] == parts[it] }
        } ?: return null
        val triggerWords = trigger.split(" ").size
        return arabicReminder(tokens.drop(triggerWords), now)
    }

    private val yes = setOf(
        "ايوه", "ايوه", "أيوه", "ايوة", "أيوة", "اه", "أه", "آه", "تمام", "ماشي", "احفظها", "احفظها", "احفظ",
        "حفظها", "اكيد", "أكيد", "يلا", "طبعا", "طبعاً", "yes", "y", "yeah", "sure", "ok", "okay", "save it",
        "keep it", "do it", "go ahead",
    )

    private val no = setOf(
        "لا", "لأ", "لاء", "مش", "بلاش", "متحفظهاش", "متحفظهاش", "الغاء", "إلغاء", "خلاص", "no", "n", "nope",
        "don't", "dont", "cancel", "forget it", "never mind", "nevermind",
    )

    /** True when the message is a yes, on its own or with a little padding. */
    fun isAffirmation(input: String): Boolean = plain(input) in yes

    /** True when the message is a no, on its own or with a little padding. */
    fun isNegation(input: String): Boolean = plain(input) in no

    private fun plain(input: String): String {
        val cleaned = input.trim().lowercase().trimEnd('.', '!', '؟', '?', '،', ',', ' ')
        return cleaned.split(Regex("\\s+")).joinToString(" ") { normalise(it) }
    }

    /** A fact the person asked to keep, or null when the sentence is not one. */
    fun memory(input: String): MemoryAsk? {
        val raw = input.trim()
        if (raw.isEmpty() || raw.length > 600) return null
        englishMemory.find(raw)?.let { match ->
            val fact = match.groupValues[2].trim().trimEnd('.', '!', '؟', '?')
            if (fact.length >= 3) return MemoryAsk(fact, arabic = false)
        }
        val tokens = raw.split(Regex("\\s+"))
        val norm = tokens.map { normalise(it) }
        for (trigger in memoryTriggers) {
            val key = normalise(trigger).split(" ")
            if (norm.size <= key.size) continue
            val matched = key.indices.all { i ->
                if (i == key.lastIndex) norm[i].startsWith(key[i]) else norm[i] == key[i]
            }
            if (!matched) continue
            // The words after the trigger are the fact; a leading "اني" belongs to the trigger.
            val rest = tokens.drop(key.size).dropWhile { normalise(it) in factConnectors }
            val fact = rest.joinToString(" ").trim().trim(':', '،', '-', '.', '!', '؟', '?')
            if (fact.length >= 3) return MemoryAsk(fact, arabic = true)
        }
        return null
    }

    private val factConnectors = setOf("ان", "اني", "أن", "أني", "إن", "إني", "اني", "بأن", "ان ")

    // ---------------------------------------------------------------- English

    private fun englishReminder(rest: String, now: LocalDateTime): ReminderAsk? {
        val body = rest.trim().trimStart(',', ':', '-', ' ')
        if (body.isEmpty()) return null
        val lower = body.lowercase()
        // "in 10 minutes", "in half an hour", "in an hour and a half"
        val inRelative = Regex("^in\\s+(.+?)(?:\\s+to\\s+|\\s+about\\s+|\\s*,\\s*|\\s+that\\s+)(.*)$").find(lower)
        if (inRelative != null) {
            val at = relative(inRelative.groupValues[1], now)
            if (at != null) return ReminderAsk(inRelative.groupValues[2].trim().ifEmpty { "Reminder" }, at, arabic = false)
        }
        val onlyRelative = Regex("^in\\s+(.+)$").find(lower)
        if (onlyRelative != null) {
            val at = relative(onlyRelative.groupValues[1], now)
            if (at != null) return ReminderAsk("Reminder", at, arabic = false)
        }
        // "tomorrow at 7", "at 18:30", "on friday at 9"
        val day = dayOf(lower, now.toLocalDate())
        val time = clockOf(lower)
        val at = when {
            time != null && day != null -> day.atTime(time).let { if (it.isAfter(now)) it else it.plusDays(7) }
            time != null -> nextTime(now, time)
            day != null -> day.atTime(9, 0)
            else -> null
        } ?: return null
        val text = lower.replace(Regex("\\b(tomorrow|today|tonight|at\\s+\\d{1,2}(:\\d{2})?\\s*(am|pm)?|in the morning|in the evening|every day)\\b"), "")
            .replace(Regex("\\s+"), " ").trim().trim(',', '.', '-').ifEmpty { "Reminder" }
        val repeat = if (lower.contains("every day") || lower.contains("daily")) ReminderRepeat.DAILY else ReminderRepeat.NONE
        return ReminderAsk(text.replaceFirstChar { it.uppercase() }, at, repeat, arabic = false)
    }

    private fun relative(phrase: String, now: LocalDateTime): LocalDateTime? {
        val words = phrase.trim().split(Regex("\\s+"))
        var total = 0.0
        var found = false
        var pending: Double? = null
        var lastUnit: Double? = null
        for (word in words) {
            val clean = word.trim('.', ',', '!')
            val n = clean.toDoubleOrNull()
            if (n != null) { pending = n; continue }
            val unit = englishUnit(clean)
            if (unit != null) {
                total += unit * (pending ?: fraction(clean) ?: 1.0)
                lastUnit = unit
                pending = null
                found = true
                continue
            }
            val half = fraction(clean)
            if (half != null && lastUnit != null) total += lastUnit * half
        }
        if (!found || total <= 0) return null
        return now.withSecond(0).withNano(0).plusMinutes(total.toLong())
    }

    private fun englishUnit(word: String): Double? = when (word.trim('s')) {
        "minute", "min" -> 1.0
        "hour", "hr" -> 60.0
        "day" -> 1440.0
        "week" -> 10080.0
        else -> null
    }

    private fun fraction(word: String): Double? = when (word) {
        "half" -> 0.5
        "quarter" -> 0.25
        else -> null
    }

    private fun dayOf(lower: String, today: LocalDate): LocalDate? {
        return when {
            lower.contains("day after tomorrow") -> today.plusDays(2)
            lower.contains("tomorrow") -> today.plusDays(1)
            lower.contains("today") || lower.contains("tonight") -> today
            else -> englishWeekday(lower)?.let { weekday ->
                val candidate = today.with(TemporalAdjusters.nextOrSame(weekday))
                candidate
            }
        }
    }

    /** The next time the clock shows [time], today if it is still ahead, otherwise tomorrow. */
    private fun nextTime(now: LocalDateTime, time: LocalTime): LocalDateTime {
        val at = now.toLocalDate().atTime(time)
        return if (at.isAfter(now)) at else at.plusDays(1)
    }

    private fun englishWeekday(lower: String): DayOfWeek? = DayOfWeek.entries.firstOrNull { d ->
        Regex("\\b${d.name.lowercase()}\\b").containsMatchIn(lower)
    }

    private fun clockOf(lower: String): LocalTime? {
        val m = Regex("\\b(?:at|@)?\\s*(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm|a\\.m|p\\.m)?\\b").find(lower) ?: return null
        val hasMarker = lower.contains(" at ") || lower.contains("@") || m.groupValues[3].isNotEmpty()
        if (!hasMarker) return null
        var hour = m.groupValues[1].toIntOrNull() ?: return null
        val minute = m.groupValues[2].toIntOrNull() ?: 0
        if (hour !in 0..23 || minute !in 0..59) return null
        val marker = m.groupValues[3].replace(".", "")
        if (marker == "pm" && hour < 12) hour += 12
        if (marker == "am" && hour == 12) hour = 0
        if (marker.isEmpty() && hour in 1..7 && lower.contains("evening")) hour += 12
        return LocalTime.of(hour, minute)
    }

    // ---------------------------------------------------------------- Arabic

    private fun arabicReminder(tokens: List<String>, now: LocalDateTime): ReminderAsk? {
        if (tokens.isEmpty()) return null
        val norm = tokens.map { normalise(it) }
        var repeat = ReminderRepeat.NONE
        var start = 0
        // "كل يوم" / "كل جمعة" repeat the reminder.
        if (norm.getOrNull(0) == "كل") {
            val next = norm.getOrNull(1)
            val weekday = next?.let { weekdayOf(it) }
            when {
                weekday != null -> { repeat = ReminderRepeat.WEEKLY; start = 2 }
                next == "يوم" -> { repeat = ReminderRepeat.DAILY; start = 2 }
                else -> return null
            }
        }
        val body = tokens.drop(start)
        val bodyNorm = norm.drop(start)
        if (body.isEmpty()) return null
        val parsed = parseArabicTime(bodyNorm, now) ?: return null
        val at = adjustForRepeat(parsed.at, repeat, parsed.explicitDay, now) ?: return null
        val used = parsed.used.toMutableSet()
        val text = body.filterIndexed { i, _ -> i !in used }
            .filterNot { it in connectors }
            .joinToString(" ").trim().trim('،', ',', '.', ':', '-')
            .ifEmpty { "تذكير" }
        return ReminderAsk(text, at, repeat, arabic = true)
    }

    private val connectors = setOf(
        "ان", "إن", "أن", "اني", "إني", "أني", "با", "بـ", "على", "علي", "في", "عند", "عشان",
        "يا", "من", "فضلك", "لو", "سمحت", "و", "يوم", "بقى", "بقي",
    )

    private data class ParsedTime(val at: LocalDateTime, val used: Set<Int>, val explicitDay: Boolean)

    /** Walks the words after the trigger and resolves one time expression. */
    private fun parseArabicTime(norm: List<String>, now: LocalDateTime): ParsedTime? {
        // 1. بعد <amount> <unit>
        val after = norm.indexOfFirst { it == "بعد" }
        if (after >= 0) {
            val relative = relativeArabic(norm, after, now)
            if (relative != null) {
                val consumed = (after until relative.second).toSet()
                // "بكرة" may follow: "بعد ساعة بكرة" is not a thing, so ignore.
                return ParsedTime(relative.first, consumed, explicitDay = false)
            }
        }
        // 2. يوم/بكرة/النهاردة + الساعة <n> + period
        var day: LocalDate? = null
        var dayIndex = -1
        var explicitDay = false
        for ((i, word) in norm.withIndex()) {
            val date = dateOf(word, now.toLocalDate())
            if (date != null) { day = date; dayIndex = i; explicitDay = true; break }
            val weekday = weekdayOf(word)
            if (weekday != null) {
                day = now.toLocalDate().with(TemporalAdjusters.nextOrSame(weekday))
                dayIndex = i; explicitDay = true; break
            }
        }
        // "بعد بكرة" is two words: the day is the day after tomorrow.
        if (dayIndex >= 0 && norm[dayIndex] == "بكره" && norm.getOrNull(dayIndex - 1) == "بعد") {
            day = now.toLocalDate().plusDays(2); dayIndex = dayIndex - 1
        }
        val period = norm.indexOfFirst { periodHour(it) != null }.takeIf { it >= 0 }
        val clockIndex = norm.indexOfFirst { it == "الساعه" || it == "الساعة" }
        if (clockIndex >= 0) {
            val clockToken = norm.getOrNull(clockIndex + 1) ?: return null
            var minute = 0
            var usedEnd = clockIndex + 2
            var hour: Int? = null
            if (clockToken.contains(':')) {
                val parts = clockToken.split(':')
                hour = parts[0].toIntOrNull()
                minute = parts.getOrNull(1)?.toIntOrNull() ?: 0
            } else {
                hour = digits(clockToken) ?: wordNumber(clockToken)
                val maybeMinute = norm.getOrNull(clockIndex + 2)
                if (maybeMinute != null && maybeMinute.length == 2 && maybeMinute.all { it.isDigit() }) {
                    val m = maybeMinute.toIntOrNull()
                    if (m != null && m in 0..59) { minute = m; usedEnd = clockIndex + 3 }
                }
            }
            if (hour == null || minute !in 0..59) return null
            val periodWord = norm.drop(clockIndex + 1).firstOrNull { periodHour(it) != null }
            val target = resolveHour(now, day, hour, minute, periodWord)
                ?: return null
            val used = mutableSetOf<Int>()
            used.add(clockIndex); used.add(clockIndex + 1)
            if (usedEnd > clockIndex + 2) used.add(clockIndex + 2)
            if (period != null) used.add(period)
            if (dayIndex >= 0) { used.add(dayIndex); if (norm.getOrNull(dayIndex - 1) == "بعد" && norm[dayIndex] == "بكره") used.add(dayIndex - 1) }
            return ParsedTime(target, used, explicitDay)
        }
        // 3. A period word alone: "بكرة الصبح", "بالليل".
        if (period != null) {
            val hour = periodHour(norm[period]) ?: return null
            val base = day ?: now.toLocalDate()
            var at = base.atTime(hour, 0)
            if (!at.isAfter(now)) at = at.plusDays(1)
            val used = mutableSetOf(period)
            if (dayIndex >= 0) used.add(dayIndex)
            return ParsedTime(at, used, explicitDay || day != null)
        }
        // 4. A day alone: "فكرني بكرة" lands at 9 in the morning.
        if (day != null) {
            var at = day.atTime(9, 0)
            if (!at.isAfter(now)) at = at.plusDays(1).withHour(9)
            return ParsedTime(at, setOf(dayIndex), explicitDay)
        }
        return null
    }

    private fun relativeArabic(norm: List<String>, after: Int, now: LocalDateTime): Pair<LocalDateTime, Int>? {
        var i = after + 1
        var amount: Double? = null
        var fraction: Double? = null
        if (i < norm.size) {
            val word = norm[i]
            when {
                digits(word) != null -> { amount = digits(word)!!.toDouble(); i++ }
                wordNumber(word) != null -> { amount = wordNumber(word)!!.toDouble(); i++ }
                fractionOf(word) != null -> { fraction = fractionOf(word); i++ }
                word == "نص" || word == "نصف" -> { fraction = 0.5; i++ }
                word == "ربع" -> { fraction = 0.25; i++ }
                word == "تلت" || word == "ثلث" -> { fraction = 1.0 / 3.0; i++ }
            }
        }
        val unitWord = norm.getOrNull(i) ?: return null
        val unit = unitMinutes(unitWord) ?: return null
        // "ساعتين" and "دقيقتين" already mean two.
        val dual = if (amount == null && fraction == null && dualUnit(unitWord)) 2.0 else 1.0
        var minutes = unit * (amount ?: dual) * (fraction ?: 1.0)
        var end = i + 1
        // "ساعة ونص", or "ساعة و نص" when he types it with a space.
        val tail = norm.getOrNull(end)
        val afterWaw = when {
            tail == "و" -> norm.getOrNull(end + 1)
            tail != null && tail.startsWith("و") -> tail.substring(1)
            else -> null
        }
        val extra = when (afterWaw) {
            "نص", "نصف" -> 0.5
            "ربع" -> 0.25
            "تلت", "ثلث" -> 1.0 / 3.0
            else -> null
        }
        if (extra != null) { minutes += unit * extra; end += if (tail == "و") 2 else 1 }
        if (minutes <= 0) return null
        return now.withSecond(0).withNano(0).plusMinutes(minutes.toLong()) to end
    }

    private fun unitMinutes(word: String): Double? = when (word) {
        "دقيقه", "دقيقتين", "دقايق", "دقائق", "دقيقتان" -> 1.0
        "ساعه", "ساعتين", "ساعات", "ساعتان" -> 60.0
        "يوم", "يومين", "ايام", "أيام" -> 1440.0
        "اسبوع", "اسبوعين", "اسابيع", "أسابيع" -> 10080.0
        "شهر", "شهرين", "شهور" -> 43200.0
        else -> null
    }

    private fun dualUnit(word: String): Boolean =
        word in setOf("ساعتين", "دقيقتين", "يومين", "اسبوعين", "شهرين", "ساعتان", "دقيقتان")

    private fun fractionOf(word: String): Double? = when (word) {
        "نص", "نصف" -> 0.5
        "ربع" -> 0.25
        "تلت", "ثلث" -> 1.0 / 3.0
        else -> null
    }

    /** The hour a period word means when no clock is given. */
    private fun periodHour(word: String): Int? = when (word) {
        "الصبح", "صبح", "الفجر", "فجر" -> 7
        "الضهر", "الظهر", "ضهر", "ظهر" -> 12
        "العصر", "عصر" -> 16
        "المغرب", "مغرب" -> 18
        "العشا", "العشاء", "بالليل", "الليل", "ليل" -> 21
        else -> null
    }

    private fun resolveHour(now: LocalDateTime, day: LocalDate?, hour: Int, minute: Int, periodWord: String?): LocalDateTime? {
        if (hour !in 0..23 || minute !in 0..59) return null
        var h = hour
        when {
            periodWord != null -> {
                val evening = periodHour(periodWord)!! >= 12
                if (evening && h in 1..11) h += 12
                if (!evening && h == 12 && periodHour(periodWord)!! < 12) h = 0
                if (!evening && h in 13..23) h -= 12
            }
            h in 1..11 -> {
                // No am/pm: the reading nearest to now that is still ahead.
                val base = day ?: now.toLocalDate()
                val first = base.atTime(h, minute)
                val second = base.atTime(h + 12, minute)
                val candidates = listOf(first, second).filter { it.isAfter(now) }.ifEmpty { listOf(first.plusDays(1), second.plusDays(1)) }
                return candidates.minBy { java.time.Duration.between(now, it).toMinutes() }
            }
            h == 12 -> {
                val base = day ?: now.toLocalDate()
                val at = base.atTime(12, minute)
                return if (at.isAfter(now)) at else at.plusDays(1)
            }
        }
        val base = day ?: now.toLocalDate()
        val at = base.atTime(h, minute)
        return when {
            day != null -> at
            at.isAfter(now) -> at
            else -> at.plusDays(1)
        }
    }

    private fun adjustForRepeat(at: LocalDateTime, repeat: ReminderRepeat, explicitDay: Boolean, now: LocalDateTime): LocalDateTime? = when (repeat) {
        ReminderRepeat.NONE -> if (at.isAfter(now)) at else null
        ReminderRepeat.DAILY -> if (at.isAfter(now)) at else at.plusDays(1)
        ReminderRepeat.WEEKLY -> if (at.isAfter(now)) at else at.plusWeeks(1)
    }

    private fun dateOf(word: String, today: LocalDate): LocalDate? = when (word) {
        "النهارده", "النهاردة", "اليوم", "دلوقتي" -> today
        "بكره", "بكرة", "غدا", "غداً" -> today.plusDays(1)
        else -> null
    }

    private fun weekdayOf(word: String): DayOfWeek? = when (word.removePrefix("يوم").trim()) {
        "السبت", "سبت" -> DayOfWeek.SATURDAY
        "الحد", "حد", "الاحد", "احد" -> DayOfWeek.SUNDAY
        "الاتنين", "الاثنين", "اتنين", "اثنين" -> DayOfWeek.MONDAY
        "التلات", "الثلاثاء", "تلات", "ثلاثاء" -> DayOfWeek.TUESDAY
        "الاربع", "الاربعاء", "اربع", "أربعاء" -> DayOfWeek.WEDNESDAY
        "الخميس", "خميس" -> DayOfWeek.THURSDAY
        "الجمعه", "الجمعة", "جمعه", "جمعة" -> DayOfWeek.FRIDAY
        else -> null
    }

    private fun wordNumber(word: String): Int? = when (word) {
        "واحد", "واحده" -> 1
        "اتنين", "اثنين", "تنين" -> 2
        "تلاته", "ثلاثه", "تلات" -> 3
        "اربعه", "أربعة" -> 4
        "خمسه" -> 5
        "سته" -> 6
        "سبعه" -> 7
        "تمانيه", "ثمانيه" -> 8
        "تسعه" -> 9
        "عشره" -> 10
        "حداشر", "احداشر", "احد عشر" -> 11
        "اتناشر", "اثناشر" -> 12
        "عشرين" -> 20
        "تلاتين" -> 30
        else -> null
    }

    private fun digits(word: String): Int? = word.trim(':').takeIf { it.isNotEmpty() && it.all { c -> c.isDigit() } }?.toIntOrNull()

    /** One character for one character, so word positions stay where they were. */
    internal fun normalise(word: String): String {
        val out = StringBuilder(word.length)
        for (c in word) {
            val mapped: Char? = when (c) {
                'أ', 'إ', 'آ', 'ٱ' -> 'ا'
                'ى' -> 'ي'
                'ة' -> 'ه'
                'ؤ' -> 'و'
                'ئ' -> 'ي'
                '٠' -> '0'; '١' -> '1'; '٢' -> '2'; '٣' -> '3'; '٤' -> '4'
                '٥' -> '5'; '٦' -> '6'; '٧' -> '7'; '٨' -> '8'; '٩' -> '9'
                '۰' -> '0'; '۱' -> '1'; '۲' -> '2'; '۳' -> '3'; '۴' -> '4'
                '۵' -> '5'; '۶' -> '6'; '۷' -> '7'; '۸' -> '8'; '۹' -> '9'
                '\u064B', '\u064C', '\u064D', '\u064E', '\u064F', '\u0650', '\u0651', '\u0652' -> null
                else -> c
            }
            if (mapped != null) out.append(mapped)
        }
        return out.toString()
    }
}
