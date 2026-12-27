package com.androidharness.app.access

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.androidharness.app.tools.AppControlTools
import com.androidharness.app.tools.ToolContext
import com.androidharness.app.workspace.FileFs
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Debug-only doorway for the emulator proof. The instrumented test runner replaces the app
 * process, and Android does not hand an accessibility service to a process under instrumentation,
 * so the screen tools cannot be proven from inside a test. This receiver lets the proof drive the
 * same tools the model calls, from a normally running app, and writes what happened to a file the
 * host reads. It exists only in debug builds; the release manifest never declares it.
 */
class AppControlProofReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val command = intent.getStringExtra("cmd").orEmpty()
        val out = File(context.filesDir, "proof-${command.ifEmpty { "none" }}.txt")
        val result = runCatching {
            runBlocking {
                if (command == "resume") {
                    val live = AppControlService.instance
                    live?.resume()
                    return@runBlocking "ok=${live != null}\nservice=${live != null}\nstopped=${live?.isStopped()}\nthe stop was lifted"
                }
                if (command == "stop") {
                    val live = AppControlService.instance
                    live?.stop()
                    return@runBlocking "ok=${live != null}\nservice=${live != null}\nstopped=${live?.isStopped()}\nthe stop square was pressed"
                }
                val tools = AppControlTools.all().associateBy { it.name }
                val ctx = ToolContext(FileFs(context.cacheDir))
                val tool = when (command) {
                    "read" -> tools.getValue("screen_read")
                    "tap" -> tools.getValue("screen_tap")
                    "type" -> tools.getValue("screen_type")
                    "scroll" -> tools.getValue("screen_scroll")
                    "back" -> tools.getValue("screen_back")
                    else -> return@runBlocking "unknown command '$command'"
                }
                val args = buildJsonObject {
                    intent.getStringExtra("index")?.toIntOrNull()?.let { put("index", it) }
                    intent.getStringExtra("text")?.let { put("text", it) }
                    intent.getStringExtra("label")?.let { put("text", it) }
                }
                val answer = tool.execute(args, ctx)
                "ok=${answer.ok}\nservice=${AppControlService.instance != null}\n${answer.output}"
            }
        }
        val text = result.getOrElse { "error=${it::class.java.simpleName}: ${it.message}" }
        runCatching { out.writeText(text) }
        android.util.Log.i("AppControlProof", "$command -> ${text.take(400)}")
    }
}
