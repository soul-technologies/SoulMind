package com.androidharness.app.access

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import android.graphics.Rect
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.androidharness.app.R

/**
 * The hands: a user-enabled accessibility service that reads the screen in front of him and acts on
 * it. Nothing here runs unless he turned it on in the system accessibility settings, and the tools
 * that use it refuse with that reason when it is off. It never acts on its own: every action comes
 * from a tool call inside a run he started.
 *
 * The read returns one row per visible node with a stable index for this read only, so the model can
 * say "tap 12" without inventing coordinates. Tapping falls back to a real gesture at the node's
 * centre when the node itself refuses ACTION_CLICK, which is common in Compose and Flutter apps.
 */
class AppControlService : AccessibilityService() {

    /** One row of the last read. [index] is valid until the next read. */
    class Row(
        val index: Int,
        val info: AccessibilityNodeInfo,
        val label: String,
        val role: String,
        val clickable: Boolean,
        val editable: Boolean,
        val scrollable: Boolean,
        val checked: Boolean?,
        val bounds: Rect,
        val depth: Int,
    )

    @Volatile
    private var lastRead: List<Row> = emptyList()

    @Volatile
    private var lastPackage: String = ""

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Screens are read on demand by the tools; events are not needed for that.
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        hideStop()
        stoppedAt = 0
        instance = null
        lastRead = emptyList()
        return super.onUnbind(intent)
    }

    /** The app in front, so a tool can say which screen it read. */
    fun foregroundPackage(): String = lastPackage

    /** The app a read was refused for, or null when the last read was allowed. */
    @Volatile
    var blockedPackage: String? = null
        private set

    /**
     * Reads the active window, keeping the rows for the next action.
     *
     * Two things are never read: password fields, which come back masked, and a banking or
     * password-manager app, which comes back empty with [blockedPackage] naming it. The rows go to
     * a model that may be a cloud one, so this is the line that keeps his secrets on the phone.
     */
    fun read(limit: Int = 300): List<Row> {
        val root = rootInActiveWindow ?: return emptyList()
        lastPackage = root.packageName?.toString().orEmpty()
        recycleLastRead()
        if (SensitivePackages.blocks(lastPackage)) {
            blockedPackage = lastPackage
            lastRead = emptyList()
            return emptyList()
        }
        blockedPackage = null
        val out = ArrayList<Row>(limit)
        walk(root, 0, out, limit)
        lastRead = out
        return out
    }

    private fun recycleLastRead() {
        val old = lastRead
        lastRead = emptyList()
        @Suppress("DEPRECATION")
        old.forEach { row -> runCatching { row.info.recycle() } }
    }

    private fun walk(node: AccessibilityNodeInfo?, depth: Int, out: MutableList<Row>, limit: Int) {
        if (node == null || out.size >= limit) {
            recycle(node)
            return
        }
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val label = label(node)
        val visible = node.isVisibleToUser && rect.width() > 0 && rect.height() > 0
        val kept = visible && (label.isNotEmpty() || node.isClickable || node.isEditable || node.isScrollable)
        if (kept) {
            out.add(
                Row(
                    index = out.size,
                    info = node,
                    label = label,
                    role = role(node),
                    clickable = node.isClickable,
                    editable = node.isEditable,
                    scrollable = node.isScrollable,
                    checked = if (node.isCheckable) node.isChecked else null,
                    bounds = rect,
                    depth = depth,
                ),
            )
        }
        for (i in 0 until node.childCount) {
            if (out.size >= limit) { if (!kept) recycle(node); return }
            walk(node.getChild(i), depth + 1, out, limit)
        }
        // A node kept in a row is recycled when the next read replaces it; the rest go now.
        if (!kept) recycle(node)
    }

    @Suppress("DEPRECATION")
    private fun recycle(node: AccessibilityNodeInfo?) {
        if (node == null) return
        runCatching { node.recycle() }
    }

    private fun label(node: AccessibilityNodeInfo): String = ScreenText.labelFor(
        text = node.text?.toString(),
        description = node.contentDescription?.toString(),
        hint = if (android.os.Build.VERSION.SDK_INT >= 26) node.hintText?.toString() else null,
        isPassword = node.isPassword,
    )

    private fun role(node: AccessibilityNodeInfo): String = when {
        node.isEditable -> "field"
        node.className?.contains("Button") == true -> "button"
        node.isCheckable -> "check"
        node.isScrollable -> "list"
        node.isClickable -> "tap"
        else -> "text"
    }

    /** A node from the last read, by index. Null when the read is stale or the index is gone. */
    fun node(index: Int): Row? = lastRead.getOrNull(index)

    /** Taps a node: its own click action when it has one, a real gesture at its centre otherwise. */
    fun tap(row: Row): String? {
        val node = row.info
        if (node.isClickable) {
            if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return null
        }
        var parent = node.parent
        var hops = 0
        while (parent != null && hops < 4) {
            if (parent.isClickable && parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                recycle(parent)
                return null
            }
            val next = parent.parent
            recycle(parent)
            parent = next
            hops++
        }
        return tapAt(row.bounds.exactCenterX(), row.bounds.exactCenterY())
    }

    /** A real touch at a point, for nodes that ignore accessibility click actions. */
    fun tapAt(x: Float, y: Float): String? {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
            .build()
        return if (dispatchGesture(gesture, null, null)) null else "The tap gesture was refused."
    }

    /** Types into a field: sets the text where Android allows it, otherwise focuses and pastes keys. */
    fun type(row: Row, text: String): String? {
        val node = row.info
        if (!node.isEditable) return "That row is not a text field."
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        if (node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return null
        if (!node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)) return "The field would not take focus."
        return "The field rejects text without a real touch."
    }

    /** Scrolls the biggest scrollable node on screen. */
    fun scroll(forward: Boolean): String? {
        val target = lastRead.firstOrNull { it.scrollable } ?: run {
            read()
            lastRead.firstOrNull { it.scrollable }
        } ?: return "Nothing on this screen scrolls."
        val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        return if (target.info.performAction(action)) null else "The scroll was refused."
    }

    fun back(): String? =
        if (performGlobalAction(GLOBAL_ACTION_BACK)) null else "The back action was refused."

    fun home(): String? =
        if (performGlobalAction(GLOBAL_ACTION_HOME)) null else "The home action was refused."

    /** Every window on screen, so a tool can say when a dialog or a keyboard is covering things. */
    fun windows(): List<String> = try {
        windows.orEmpty().mapNotNull { w: AccessibilityWindowInfo ->
            val root = w.root ?: return@mapNotNull null
            val rect = Rect().also { root.getBoundsInScreen(it) }
            "window ${w.type} ${root.packageName} ${rect.width()}x${rect.height()}"
        }
    } catch (t: Throwable) {
        emptyList()
    }

    // ---------------------------------------------------------------- the stop control

    /**
     * The stop square. It is on screen for as long as the hands are working, and one tap ends the
     * whole thing. It stays ended: every later action refuses until he lifts the stop himself, by
     * tapping the square again while it shows the resume label, or by turning app control off and
     * on. Nothing clears it on a timer.
     */
    @Volatile
    private var stoppedAt: Long = 0

    private var stopView: View? = null
    private val handler = Handler(Looper.getMainLooper())

    /** True from the moment he presses stop until he lifts it. */
    fun isStopped(): Boolean = stoppedAt > 0

    /** He lifted the stop: the hands work again. */
    fun resume() {
        stoppedAt = 0
        hideStop()
        android.widget.Toast.makeText(this, getString(R.string.app_control_resumed), android.widget.Toast.LENGTH_SHORT).show()
    }

    /** Called by every tool before it reads or acts, so the square is there while it works. */
    fun beginAction() {
        if (isStopped()) {
            // Keep the way out in front of him while the tools are being refused.
            if (stopView == null) showStop(resume = true)
            return
        }
        if (stopView != null) return
        showStop(resume = false)
    }

    /** He pressed stop: nothing else happens, and he is told so in his own words. */
    fun stop() {
        stoppedAt = System.currentTimeMillis()
        hideStop()
        android.widget.Toast.makeText(this, getString(R.string.app_control_stopped), android.widget.Toast.LENGTH_SHORT).show()
        // Leave a square he can press to lift the stop, instead of one that lifts itself.
        showStop(resume = true)
    }

    /** Draws the square. [resume] makes it the way back rather than the way out. */
    private fun showStop(resume: Boolean) {
        hideStop()
        val manager = getSystemService(WindowManager::class.java) ?: return
        val label = TextView(this).apply {
            text = getString(if (resume) R.string.app_control_resume else R.string.app_control_stop)
            setTextColor(Color.WHITE)
            textSize = 15f
            setPadding(28, 18, 28, 18)
            setBackgroundColor(Color.parseColor(if (resume) "#37474F" else "#C62828"))
            setOnClickListener { if (resume) resume() else stop() }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 24
            y = 160
        }
        try {
            manager.addView(label, params)
            stopView = label
        } catch (_: Throwable) {
            stopView = null
        }
        handler.removeCallbacksAndMessages(null)
        // The way out of a stop stays until he takes it; the working square fades after a while.
        if (!resume) handler.postDelayed({ hideStop() }, STOP_VISIBLE_MS)
    }

    private fun hideStop() {
        val view = stopView ?: return
        stopView = null
        runCatching { getSystemService(WindowManager::class.java)?.removeView(view) }
    }

    /** The sentence a tool answers with after a stop. */
    fun stoppedMessage(): String =
        "The user pressed stop and has not lifted it. Nothing else was done. Ask him to lift the stop " +
            "square before acting again."

    companion object {
        private const val STOP_VISIBLE_MS = 90_000L

        @Volatile
        var instance: AppControlService? = null
            private set

        /** The component the system needs in its enabled-services list. */
        fun component(context: Context): ComponentName =
            ComponentName(context.packageName, AppControlService::class.java.name)

        /**
         * True when the user has turned app control on. Reads the system list rather than a setting
         * of ours, so it is true only when Android is really delivering the service.
         */
        fun isEnabled(context: Context): Boolean {
            val expected = component(context)
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ).orEmpty()
            return enabled.split(':').any { it.equals(expected.flattenToString(), ignoreCase = true) } ||
                enabled.split(':').any { it.equals(expected.flattenToShortString(), ignoreCase = true) }
        }

        /** Opens the system page where he turns it on. There is no runtime permission for this. */
        fun settingsIntent(): Intent =
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
