package com.androidharness.app.core

import com.androidharness.app.data.MemoryCategory
import com.androidharness.app.data.MemoryRepository
import com.androidharness.app.data.MemoryScope
import com.androidharness.app.reminders.Reminder
import com.androidharness.app.reminders.ReminderBackend
import com.androidharness.app.reminders.ReminderRepeat
import java.time.DayOfWeek
import java.time.LocalDateTime

/**
 * Carries out the plain-word asks that [ChatCommands] understood: a real alarm, or a
 * real memory row. It answers in the language the person wrote in and returns null
 * when it could not act, so the message still goes to the model as usual.
 */
class ChatActions(
    private val reminders: ReminderBackend,
    private val memory: MemoryRepository?,
    private val now: () -> LocalDateTime = { LocalDateTime.now() },
) {

    suspend fun handle(sessionId: String?, text: String): String? {
        val at = now()
        ChatCommands.reminder(text, at)?.let { ask ->
            val reminder = Reminder(
                text = ask.text.take(Reminder.MAX_TEXT),
                localAt = ask.at.toString(),
                repeat = ask.repeat,
                sessionId = sessionId,
            )
            return runCatching { reminders.add(reminder) }.getOrNull()?.let {
                if (ask.arabic) "تمام، هفكرك: ${ask.text}. ${whenArabic(ask.at, at, ask.repeat)}."
                else "Done. I'll remind you: ${ask.text}. ${whenEnglish(ask.at, at, ask.repeat)}."
            }
        }
        ChatCommands.memory(text)?.let { ask ->
            val repo = memory ?: return null
            if (!runCatching { repo.isEnabled(sessionId) }.getOrDefault(false)) return null
            val saved = runCatching {
                repo.rememberResult(
                    text = ask.text,
                    category = MemoryCategory.FACT,
                    requestedScope = MemoryScope.GLOBAL,
                    sessionId = sessionId,
                )
            }.getOrNull() ?: return if (ask.arabic)
                "عندي حاجة قريبة من ده محفوظة بالفعل. تقدر تشوفها أو تعدّلها من الإعدادات ← الذاكرة."
            else "I already keep something close to that. You can see or edit it in Settings, Memory."
            return when (saved.action) {
                MemoryRepository.Action.SAVED -> if (ask.arabic)
                    "تمام، حفظت: ${ask.text}. تقدر تشوفها أو تمسحها من الإعدادات ← الذاكرة."
                else "Saved: ${ask.text}. You can see or delete it in Settings, Memory."
                MemoryRepository.Action.UPDATED -> if (ask.arabic) "حدّثت المعلومة دي عندي." else "Updated what I keep about that."
                MemoryRepository.Action.UNCHANGED -> if (ask.arabic) "المعلومة دي محفوظة عندي بالفعل." else "I already keep that."
            }
        }
        return null
    }

    // ------------------------------------------------------------ time in words

    private fun whenArabic(at: LocalDateTime, now: LocalDateTime, repeat: ReminderRepeat): String {
        val clock = "%d:%02d".format(hour12(at.hour), at.minute) + " " + periodArabic(at.hour)
        if (repeat == ReminderRepeat.DAILY) return "كل يوم الساعة $clock"
        if (repeat == ReminderRepeat.WEEKLY) return "كل ${weekdayArabic(at.dayOfWeek)} الساعة $clock"
        val day = when {
            at.toLocalDate() == now.toLocalDate() -> "النهاردة"
            at.toLocalDate() == now.toLocalDate().plusDays(1) -> "بكرة"
            else -> "${weekdayArabic(at.dayOfWeek)} ${at.dayOfMonth} ${monthArabic(at.monthValue)}"
        }
        return "$day الساعة $clock"
    }

    private fun whenEnglish(at: LocalDateTime, now: LocalDateTime, repeat: ReminderRepeat): String {
        val clock = "%d:%02d %s".format(hour12(at.hour), at.minute, if (at.hour < 12) "AM" else "PM")
        if (repeat == ReminderRepeat.DAILY) return "every day at $clock"
        if (repeat == ReminderRepeat.WEEKLY) return "every ${at.dayOfWeek.name.lowercase()} at $clock"
        val day = when {
            at.toLocalDate() == now.toLocalDate() -> "today"
            at.toLocalDate() == now.toLocalDate().plusDays(1) -> "tomorrow"
            else -> "on ${at.dayOfWeek.name.lowercase()} ${at.dayOfMonth} ${at.month.name.lowercase().take(3)}"
        }
        return "$day at $clock"
    }

    private fun hour12(hour: Int): Int = when {
        hour == 0 -> 12
        hour > 12 -> hour - 12
        else -> hour
    }

    private fun periodArabic(hour: Int): String = when (hour) {
        in 5..11 -> "الصبح"
        12 -> "الضهر"
        in 13..16 -> "بعد الضهر"
        in 17..23 -> "بالليل"
        else -> "بعد نص الليل"
    }

    private fun weekdayArabic(day: DayOfWeek): String = when (day) {
        DayOfWeek.SATURDAY -> "السبت"
        DayOfWeek.SUNDAY -> "الحد"
        DayOfWeek.MONDAY -> "الاتنين"
        DayOfWeek.TUESDAY -> "التلات"
        DayOfWeek.WEDNESDAY -> "الأربع"
        DayOfWeek.THURSDAY -> "الخميس"
        DayOfWeek.FRIDAY -> "الجمعة"
    }

    private fun monthArabic(month: Int): String = listOf(
        "يناير", "فبراير", "مارس", "أبريل", "مايو", "يونيو",
        "يوليو", "أغسطس", "سبتمبر", "أكتوبر", "نوفمبر", "ديسمبر",
    )[(month - 1).coerceIn(0, 11)]
}
