package com.androidharness.app.agent

import android.content.Intent
import android.graphics.Bitmap
import android.provider.Settings
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.androidharness.app.access.AppControlService
import com.androidharness.app.tools.AppControlTools
import com.androidharness.app.tools.ToolContext
import com.androidharness.app.workspace.FileFs
import kotlinx.serialization.json.buildJsonObject
import com.androidharness.app.data.MemoryCategory
import com.androidharness.app.data.MemoryScope
import com.androidharness.app.reminders.Reminder
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.time.LocalDateTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The proofs that these three things are real, run on a real Android 10 emulator:
 * a reminder that outlives the app being killed and a reboot, a memory that outlives the
 * process, and app control that taps and types inside another app while it is switched on.
 *
 * The host script drives the parts a test cannot do from inside the process (killing it,
 * rebooting, turning the accessibility service on), so several tests here run in separate
 * `am instrument` invocations and hand over through small files in the app's own folder.
 */
@RunWith(AndroidJUnit4::class)
class AgentProofDeviceTest {

    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val app get() = (context.applicationContext as com.androidharness.app.HarnessApp).container

    private fun proofFile(name: String) = File(context.filesDir, name)

    private fun shell(command: String): String =
        instrumentation.uiAutomation.executeShellCommand(command).use { descriptor ->
            FileInputStream(descriptor.fileDescriptor).use { it.readBytes().toString(Charsets.UTF_8) }
        }

    /**
     * The accessibility service, connected. Starting an instrumented run replaces the app process,
     * which drops the service connection, so the test asks the system to bind it again and waits.
     */
    private suspend fun awaitService(): AppControlService {
        AppControlService.instance?.let { return it }
        val component = AppControlService.component(context).flattenToString()
        // A real off/on toggle: writing the same values again changes nothing, so the system never
        // rebinds. Starting an instrumented run force-stops the app, which drops the connection.
        repeat(3) {
            shell("settings put secure accessibility_enabled 0")
            delay(700)
            shell("settings put secure enabled_accessibility_services $component")
            shell("settings put secure accessibility_enabled 1")
            repeat(20) {
                AppControlService.instance?.let { return it }
                delay(500)
            }
        }
        throw AssertionError(
            "app control never connected; enabled=${AppControlService.isEnabled(context)} " +
                "settings=${shell("settings get secure enabled_accessibility_services").trim()}",
        )
    }

    private fun screenshot(name: String) {
        val bitmap: Bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
        val dir = context.getExternalFilesDir(null) ?: context.filesDir
        FileOutputStream(File(dir, "$name.png")).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    // ---------------------------------------------------------------- app control

    /** Runs before the host turns app control on: with it off, nothing is connected. */
    @Test
    fun appControlIsOffUntilHeTurnsItOn() {
        assertFalse("app control reported itself on with nothing enabled", AppControlService.isEnabled(context))
        assertNull("a service instance exists while app control is off", AppControlService.instance)
    }

    /**
     * Not runnable from here: Android does not hand an accessibility service to a process under
     * instrumentation, so this would always find no service. The emulator proof drives the same
     * tools through the debug-only receiver instead (see scripts/emulator-proof.sh).
     */
    @org.junit.Ignore("needs a normally running app; proven through the debug receiver instead")
    @Test
    fun readsTapsAndTypesInsideAnotherApp(): Unit = runBlocking {
        // Another app in front first, so the system has a screen to hand the service.
        context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        delay(1500)
        val service = awaitService()
        var rows = emptyList<AppControlService.Row>()
        for (attempt in 0 until 20) {
            delay(500)
            rows = service.read()
            if (rows.size >= 5 && service.foregroundPackage() == "com.android.settings") break
        }
        assertEquals("the read did not see the Settings app", "com.android.settings", service.foregroundPackage())
        assertTrue("the read returned ${rows.size} rows, too few to be a real screen", rows.size >= 5)
        File(context.filesDir, "proof-app-control-read.txt").writeText(
            rows.take(40).joinToString("\n") { "${it.index}\t${it.role}\t${it.label}" },
        )

        // Type into the first field on screen, opening the search field first if Settings hides it.
        var field = rows.firstOrNull { it.editable }
        if (field == null) {
            val search = rows.firstOrNull {
                val label = it.label.lowercase()
                label.contains("search") || label.contains("بحث")
            }
            if (search != null) {
                assertNull(service.tap(search))
                delay(1200)
                rows = service.read()
                field = rows.firstOrNull { it.editable }
            }
        }
        if (field != null) {
            assertNull(service.type(field, "wifi"))
            delay(1200)
            val typed = service.read()
            screenshot("proof-app-control-typed")
            assertTrue(
                "typing did not reach the field; screen reads: " + typed.take(15).joinToString { it.label },
                typed.any { it.label.lowercase().contains("wifi") },
            )
            File(context.filesDir, "proof-app-control-typed.txt").writeText(typed.take(40).joinToString("\n") { "${it.index}\t${it.role}\t${it.label}" })
        } else {
            // No text field on this screen: prove the tap by the screen changing under it.
            val target = rows.firstOrNull { it.clickable && it.label.isNotEmpty() }
                ?: throw AssertionError("nothing on the Settings screen could be tapped")
            val before = rows.joinToString { it.label }
            assertNull(service.tap(target))
            delay(1500)
            val after = service.read()
            screenshot("proof-app-control-tapped")
            assertTrue(
                "the tap changed nothing on screen (tapped '${target.label}')",
                after.joinToString { it.label } != before,
            )
        }
        service.back()
    }

    /** Same reason as above: the stop square is proven through the debug receiver. */
    @org.junit.Ignore("needs a normally running app; proven through the debug receiver instead")
    @Test
    fun theStopControlEndsItAndSaysSo(): Unit = runBlocking {
        // Another app in front first, so the system has a screen to hand the service.
        context.startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        delay(1500)
        val service = awaitService()
        delay(1500)
        service.beginAction()
        delay(1200)
        screenshot("proof-app-control-stop-visible")
        assertFalse("a stop square is showing before anything acted", service.isStopped())
        service.stop()
        delay(600)
        assertTrue("pressing stop did not stop app control", service.isStopped())
        val read = AppControlTools.all().first { it.name == "screen_read" }
        val result = read.execute(buildJsonObject { }, ToolContext(FileFs(context.cacheDir)))
        assertFalse("a tool still ran after stop", result.ok)
        assertTrue("the refusal does not say the user stopped: ${result.output}", result.output.contains("stop", ignoreCase = true))
        screenshot("proof-app-control-stopped")
        File(context.filesDir, "proof-stop.txt").writeText("stopped=${service.isStopped()}\nrefusal=${result.output}")
    }

    // ---------------------------------------------------------------- reminders

    /** Schedules a reminder two minutes out and leaves its id for the next process to check. */
    @Test
    fun schedulesAReminderThatOutlivesTheProcess(): Unit = runBlocking {
        val at = LocalDateTime.now().plusSeconds(120).withNano(0).withSecond(0)
        val reminder = Reminder(text = "شرب الماية", localAt = at.toString())
        app.reminders.add(reminder)
        proofFile("proof-reminder-id").writeText(reminder.id)
        val alarms = shell("dumpsys alarm")
        assertTrue("AlarmManager does not hold an alarm for the app", alarms.contains(context.packageName))
        File(context.filesDir, "proof-reminder-alarm.txt").writeText(
            alarms.lines().filter { it.contains(context.packageName) }.take(20).joinToString("\n"),
        )
    }

    /** A second reminder, for the reboot check: it must still fire after the phone restarts. */
    @Test
    fun schedulesAReminderForAfterAReboot(): Unit = runBlocking {
        val at = LocalDateTime.now().plusSeconds(240).withNano(0).withSecond(0)
        val reminder = Reminder(text = "بعد الريستارت", localAt = at.toString())
        app.reminders.add(reminder)
        proofFile("proof-reboot-id").writeText(reminder.id)
    }

    /** Runs in a fresh process after the host killed the app: the alarm still fired. */
    @Test
    fun theReminderFiredWhileTheAppWasDead(): Unit = runBlocking {
        val id = proofFile("proof-reminder-id").readText().trim()
        val stored = app.reminders.store.get(id) ?: throw AssertionError("the reminder itself did not survive the process being killed")
        assertNotNull("the reminder never fired: no fired time on it", stored.firedAt)
        val notifications = shell("dumpsys notification --noredact")
        assertTrue(
            "no notification from the app is posted",
            notifications.contains(context.packageName),
        )
        File(context.filesDir, "proof-reminder-notification.txt").writeText(
            notifications.lines().filter { it.contains(context.packageName) }.take(20).joinToString("\n"),
        )
        screenshot("proof-reminder-fired")
    }

    /** Runs after the emulator rebooted: the reminder was re-armed from disk and then fired. */
    @Test
    fun theReminderFiredAfterAReboot(): Unit = runBlocking {
        val id = proofFile("proof-reboot-id").readText().trim()
        val stored = app.reminders.store.get(id) ?: throw AssertionError("the reminder did not survive the reboot")
        assertNotNull("the reminder never fired after the reboot", stored.firedAt)
    }

    // ---------------------------------------------------------------- memory

    @Test
    fun writesAMemoryThatOutlivesTheProcess(): Unit = runBlocking {
        val result = app.memory.rememberResult(
            text = "بيسكن في حلوان",
            category = MemoryCategory.PROFILE,
            requestedScope = MemoryScope.GLOBAL,
            sessionId = null,
        )
        proofFile("proof-memory-id").writeText(result.memory.id)
        assertEquals("the memory was not written", "بيسكن في حلوان", result.memory.text)
    }

    /** A fresh process reads the fact back, then deletes it, which is what the memory screen does. */
    @Test
    fun readsAndDeletesThatMemoryInAFreshProcess(): Unit = runBlocking {
        val id = proofFile("proof-memory-id").readText().trim()
        val rows = app.memory.memories.first()
        val kept = rows.firstOrNull { it.id == id } ?: throw AssertionError("the memory did not survive the process being killed")
        assertEquals("بيسكن في حلوان", kept.text)
        app.memory.remove(id)
        val after = app.memory.memories.first()
        assertNull("the memory is still there after delete", after.firstOrNull { it.id == id })
    }
}
