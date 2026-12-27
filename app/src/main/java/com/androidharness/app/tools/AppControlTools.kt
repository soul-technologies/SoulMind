package com.androidharness.app.tools

import com.androidharness.app.access.AppControlService
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Acting inside other apps, through the accessibility service he turned on.
 *
 * Every tool is refused, in one plain sentence, when that service is off, and every row index is
 * valid only for the read that produced it: the tools say so rather than tapping something that
 * moved. Nothing here decides to act; the model asks and he started the run.
 */
object AppControlTools {

    val names: Set<String> = setOf("screen_read", "screen_tap", "screen_type", "screen_scroll", "screen_back")

    private fun off() = "App control is off. Turn it on in Settings, Chat, App control, and try again."

    private fun service(): AppControlService? = AppControlService.instance

    /** The hands only move while he has not pressed stop. */
    private fun ready(): Pair<AppControlService?, ToolResult?> {
        val s = AppControlService.instance ?: return null to ToolResult(false, off())
        if (s.isStopped()) return null to ToolResult(false, s.stoppedMessage())
        s.beginAction()
        return s to null
    }

    /** True when the service is connected right now, not merely switched on. */
    fun connected(): Boolean = service() != null

    private fun describe(row: AppControlService.Row): String {
        val flags = buildList {
            if (row.clickable) add("tap")
            if (row.editable) add("type")
            if (row.scrollable) add("scroll")
            row.checked?.let { add(if (it) "checked" else "unchecked") }
        }
        val where = "${row.bounds.left},${row.bounds.top} ${row.bounds.width()}x${row.bounds.height()}"
        return "${row.index}\t${row.role}\t${row.label.ifEmpty { "(no label)" }}\t${flags.joinToString(",")}\t$where"
    }

    class Read : Tool {
        override val name = "screen_read"
        override val description =
            "Read the screen in front of the user as a numbered list: index, role, label, what it accepts, and its box. " +
                "Read before every tap or type, and use the index from this read only; a new read renumbers everything. " +
                "Password fields come back masked, and banking, password-manager and authenticator apps are refused."
        override val parametersSchema = Schema.obj(
            mapOf(
                "limit" to Schema.integer("Maximum rows to return. Default 200."),
            ),
        )
        override val isReadOnly = true

        override fun isAvailable(ctx: ToolContext): Boolean = connected()

        override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
            val (s, refused) = ready()
            if (s == null) return refused!!
            val limit = args["limit"]?.jsonPrimitive?.intOrNull ?: 200
            val rows = s.read(limit.coerceIn(20, 400))
            s.blockedPackage?.let { blocked ->
                return ToolResult(
                    false,
                    "Not reading $blocked: banking, password-manager and authenticator apps are on the " +
                        "do-not-read list, because a screen read goes to the model. Nothing was read.",
                )
            }
            if (rows.isEmpty()) return ToolResult(false, "The screen is empty or the app does not expose its content.")
            val windows = s.windows()
            val body = buildString {
                appendLine("app: ${s.foregroundPackage()}")
                if (windows.isNotEmpty()) appendLine(windows.joinToString("\n"))
                appendLine("index\trole\tlabel\taccepts\tbox")
                rows.forEach { appendLine(describe(it)) }
            }.trim()
            return ToolResult(true, body)
        }
    }

    class Tap : Tool {
        override val name = "screen_tap"
        override val description =
            "Tap one row from the last screen_read, by its index, or tap the first row whose label contains a text. " +
                "Read again after the screen changes."
        override val parametersSchema = Schema.obj(
            mapOf(
                "index" to Schema.integer("Row index from the last screen_read."),
                "text" to Schema.string("Tap the first row whose label contains this text, when no index is given."),
            ),
        )
        override val isReadOnly = false

        override fun isAvailable(ctx: ToolContext): Boolean = connected()

        override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
            val (s, refused) = ready()
            if (s == null) return refused!!
            val index = args["index"]?.jsonPrimitive?.intOrNull
            val text = args["text"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val row = when {
                index != null -> s.node(index)
                text.isNotEmpty() -> {
                    s.read()
                    (0 until 400).mapNotNull { s.node(it) }
                        .firstOrNull { it.label.contains(text, ignoreCase = true) }
                }
                else -> null
            } ?: return ToolResult(false, "No row matches. Run screen_read again and use a current index.")
            val err = s.tap(row)
            return if (err == null) ToolResult(true, "Tapped ${row.index}: ${row.label.ifEmpty { row.role }}")
            else ToolResult(false, err)
        }
    }

    class TypeText : Tool {
        override val name = "screen_type"
        override val description =
            "Type into a field row from the last screen_read. Sets the whole text of that field. " +
                "Read again afterwards to confirm what the app shows."
        override val parametersSchema = Schema.obj(
            mapOf(
                "index" to Schema.integer("Row index of the field from the last screen_read."),
                "text" to Schema.string("The text to put in the field."),
            ),
            required = listOf("index", "text"),
        )
        override val isReadOnly = false

        override fun isAvailable(ctx: ToolContext): Boolean = connected()

        override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
            val (s, refused) = ready()
            if (s == null) return refused!!
            val index = args["index"]?.jsonPrimitive?.intOrNull
                ?: return ToolResult(false, "Give the field index from the last screen_read.")
            val text = args["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val row = s.node(index) ?: return ToolResult(false, "That row is gone. Run screen_read again.")
            val err = s.type(row, text)
            return if (err == null) ToolResult(true, "Typed into ${row.index}.") else ToolResult(false, err)
        }
    }

    class Scroll : Tool {
        override val name = "screen_scroll"
        override val description = "Scroll the current screen down (forward) or up (back). Then read again."
        override val parametersSchema = Schema.obj(
            mapOf(
                "forward" to Schema.boolean("true scrolls down, false scrolls up. Default true."),
            ),
        )
        override val isReadOnly = false

        override fun isAvailable(ctx: ToolContext): Boolean = connected()

        override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
            val (s, refused) = ready()
            if (s == null) return refused!!
            val forward = args["forward"]?.jsonPrimitive?.booleanOrNull ?: true
            val err = s.scroll(forward)
            return if (err == null) ToolResult(true, if (forward) "Scrolled down." else "Scrolled up.")
            else ToolResult(false, err)
        }
    }

    class Back : Tool {
        override val name = "screen_back"
        override val description =
            "Press the system back or home button, to leave a screen or close a dialog. Then read again."
        override val parametersSchema = Schema.obj(
            mapOf(
                "home" to Schema.boolean("true goes to the home screen instead of back. Default false."),
            ),
        )
        override val isReadOnly = false

        override fun isAvailable(ctx: ToolContext): Boolean = connected()

        override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult {
            val (s, refused) = ready()
            if (s == null) return refused!!
            val home = args["home"]?.jsonPrimitive?.booleanOrNull ?: false
            val err = if (home) s.home() else s.back()
            return if (err == null) ToolResult(true, if (home) "Went home." else "Went back.")
            else ToolResult(false, err)
        }
    }

    fun all(): List<Tool> = listOf(Read(), Tap(), TypeText(), Scroll(), Back())
}
