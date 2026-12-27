package com.androidharness.app.core

import com.androidharness.app.reminders.ReminderRepeat
import java.time.LocalDateTime
import java.time.temporal.TemporalAdjusters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The plain-word reminder and memory rules, checked without a phone and without a model.
 * A wrong time here would ring at the wrong hour, so every shape he actually types has a case.
 */
class ChatCommandsTest {

    private val now = LocalDateTime.of(2026, 12, 19, 22, 0)

    private fun reminder(text: String) = ChatCommands.reminder(text, now)

    @Test
    fun inOneHour() {
        val ask = reminder("فكرني بعد ساعة")!!
        assertEquals(now.plusHours(1), ask.at)
        assertEquals(ReminderRepeat.NONE, ask.repeat)
        assertTrue(ask.arabic)
    }

    @Test
    fun inHalfAnHourWithWhatToSay() {
        val ask = reminder("فكرني بعد نص ساعة أشرب الماية")!!
        assertEquals(now.plusMinutes(30), ask.at)
        assertEquals("أشرب الماية", ask.text)
    }

    @Test
    fun inTenMinutes() {
        assertEquals(now.plusMinutes(10), reminder("فكرني بعد 10 دقايق")!!.at)
    }

    @Test
    fun inTwoHours() {
        assertEquals(now.plusHours(2), reminder("فكرني بعد ساعتين")!!.at)
        assertEquals(now.plusHours(2), reminder("فكرني بعد اتنين ساعة")!!.at)
    }

    @Test
    fun hourAndAHalf() {
        assertEquals(now.plusMinutes(90), reminder("فكرني بعد ساعة ونص")!!.at)
    }

    @Test
    fun tomorrowMorning() {
        val ask = reminder("فكرني بكرة الصبح")!!
        assertEquals(now.toLocalDate().plusDays(1).atTime(7, 0), ask.at)
    }

    @Test
    fun tomorrowAtSeven() {
        assertEquals(now.toLocalDate().plusDays(1).atTime(7, 0), reminder("فكرني بكرة الساعة 7")!!.at)
    }

    @Test
    fun arabicIndicDigits() {
        assertEquals(now.toLocalDate().plusDays(1).atTime(10, 30), reminder("ذكرني بكرة الساعة ١٠:٣٠")!!.at)
    }

    @Test
    fun tonightWhenItHasNotPassed() {
        assertEquals(now.toLocalDate().atTime(23, 0), reminder("فكرني الساعة 11 بالليل")!!.at)
    }

    @Test
    fun aPassedEveningHourMovesToTomorrow() {
        assertEquals(now.toLocalDate().plusDays(1).atTime(21, 0), reminder("فكرني الساعة 9 بالليل")!!.at)
    }

    @Test
    fun aWeekdayAtAnAfternoonHour() {
        val friday = now.toLocalDate().with(TemporalAdjusters.nextOrSame(java.time.DayOfWeek.FRIDAY))
        assertEquals(friday.atTime(17, 0), reminder("فكرني يوم الجمعة الساعة 5 العصر")!!.at)
    }

    @Test
    fun everyDay() {
        val ask = reminder("فكرني كل يوم الساعة 8 الصبح")!!
        assertEquals(ReminderRepeat.DAILY, ask.repeat)
        assertEquals(now.toLocalDate().plusDays(1).atTime(8, 0), ask.at)
    }

    @Test
    fun everyDayLaterTonightStaysTonight() {
        val ask = reminder("فكرني كل يوم الساعة 11 بالليل")!!
        assertEquals(ReminderRepeat.DAILY, ask.repeat)
        assertEquals(now.toLocalDate().atTime(23, 0), ask.at)
    }

    @Test
    fun aSentenceThatIsNotAReminderIsLeftToTheModel() {
        assertNull(reminder("ايه الأخبار النهاردة"))
        assertNull(reminder("فكرني فيك"))
        assertNull(reminder("عايز أروح البيت"))
    }

    @Test
    fun englishRemindersWorkToo() {
        val ask = ChatCommands.reminder("remind me in 10 minutes", now)!!
        assertEquals(now.plusMinutes(10), ask.at)
        assertTrue(!ask.arabic)
        val tomorrow = ChatCommands.reminder("remind me tomorrow at 7", now)!!
        assertEquals(now.toLocalDate().plusDays(1).atTime(7, 0), tomorrow.at)
    }

    @Test
    fun memoryFacts() {
        assertEquals("اسمي أحمد", ChatCommands.memory("افتكر إن اسمي أحمد")!!.text)
        assertEquals("بحب القهوة السادة", ChatCommands.memory("خد بالك اني بحب القهوة السادة")!!.text)
        assertEquals("I park in the garage", ChatCommands.memory("remember that I park in the garage")!!.text)
    }

    @Test
    fun yesAndNoAreReadPlainly() {
        assertTrue(ChatCommands.isAffirmation("أيوه"))
        assertTrue(ChatCommands.isAffirmation("تمام"))
        assertTrue(ChatCommands.isAffirmation("yes"))
        assertTrue(ChatCommands.isAffirmation(" احفظها "))
        assertFalse(ChatCommands.isAffirmation("أيوه بس مش دلوقتي خالص"))
        assertTrue(ChatCommands.isNegation("لأ"))
        assertTrue(ChatCommands.isNegation("بلاش"))
        assertTrue(ChatCommands.isNegation("no"))
        assertFalse(ChatCommands.isNegation("تمام"))
    }

    @Test
    fun aQuestionIsNotAFact() {
        assertNull(ChatCommands.memory("ايه الأخبار"))
        assertNull(ChatCommands.memory("فكرني بعد ساعة"))
    }
}
