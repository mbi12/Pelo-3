package ai.moeru.airi_pocket

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.AlertDialog
import android.app.Dialog
import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.getcapacitor.JSArray
import com.getcapacitor.JSObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Reads the screen and acts on it for the owner. Android runs it only after the owner turns it on in Settings.
 *
 * Android also keeps the process of an accessibility service alive and starts it again after a stop, which helps the
 * companion stay on screen.
 */
class AiriAccessibilityService : AccessibilityService() {
    companion object {
        @Volatile
        var instance: AiriAccessibilityService? = null
            private set

        private const val MAX_LABEL = 140
        private const val MAX_DEPTH = 60
        // An app that is busy answers each question after up to five seconds, so a reading stops after this time.
        private const val MAX_READING_MS = 6000L
    }

    private class Element(val node: AccessibilityNodeInfo, val label: String, val kind: String, val bounds: Rect)

    @Volatile
    private var lastChangeAt = 0L

    @Volatile
    private var readUntil = 0L

    // The elements of the last reading. The model names them by their number.
    @Volatile
    private var elements: List<Element> = emptyList()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        CompanionService.sync(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.packageName != packageName) lastChangeAt = SystemClock.uptimeMillis()
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    /** Asks above every app and gives the answer to [done]. Closing the question means no. Null when it cannot open. */
    fun showQuestion(text: String, done: (Boolean) -> Unit): Dialog? = runCatching {
        AlertDialog.Builder(ContextThemeWrapper(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert))
            .setTitle("AIRI asks")
            .setMessage(text)
            .setPositiveButton("Yes") { _, _ -> done(true) }
            .setNegativeButton("No") { _, _ -> done(false) }
            .setOnCancelListener { done(false) }
            .create()
            .apply {
                window?.setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
                window?.attributes = window?.attributes?.apply { title = "AIRI question" }
                show()
            }
    }.onFailure { Log.w("AiriAccessibility", "The question could not open above the apps", it) }.getOrNull()

    /** Waits until the screen stops changing, so the next reading shows the result of the last action. */
    fun settle(maxMs: Long = 3000) {
        val start = SystemClock.uptimeMillis()
        SystemClock.sleep(350)
        while (SystemClock.uptimeMillis() - start < maxMs) {
            if (SystemClock.uptimeMillis() - lastChangeAt > 400) return
            SystemClock.sleep(80)
        }
    }

    fun readScreen(limit: Int = 90): JSObject {
        val result = JSObject()
        val locked = (getSystemService(KEYGUARD_SERVICE) as KeyguardManager).isKeyguardLocked
        result.put("locked", locked)
        val found = ArrayList<Element>()
        var app = ""
        readUntil = SystemClock.uptimeMillis() + MAX_READING_MS
        if (!locked) {
            for (root in readableRoots()) {
                if (app.isEmpty()) app = root.packageName?.toString().orEmpty()
                collect(root, found, limit, 0, false)
                if (found.size >= limit) break
            }
        }
        elements = found
        val list = JSArray()
        found.forEachIndexed { index, element -> list.put(describe(index, element)) }
        result.put("app", appLabel(app))
        result.put("packageName", app)
        result.put("elements", list)
        result.put("truncated", found.size >= limit || SystemClock.uptimeMillis() > readUntil)
        return result
    }

    fun describeElement(index: Int): JSObject? = elements.getOrNull(index)?.let { describe(index, it) }

    /** Returns null on success, or what went wrong in words for the model. */
    fun tap(index: Int, long: Boolean): String? {
        val element = current(index) ?: return staleElement(index)
        val action = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        var target: AccessibilityNodeInfo? = element.node
        while (target != null && !(if (long) target.isLongClickable else target.isClickable)) target = target.parent
        if (target != null && target.performAction(action)) return null

        val bounds = Rect().also(element.node::getBoundsInScreen)
        if (bounds.isEmpty) return "That element is not on the screen. Scroll to it first."
        val x = bounds.exactCenterX()
        val y = bounds.exactCenterY()
        return if (gesture(x, y, x, y, if (long) 700 else 80)) null else "Android refused the tap."
    }

    fun type(index: Int, text: String, submit: Boolean): String? {
        val node = if (index >= 0) (current(index) ?: return staleElement(index)).node else findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (node == null || node.packageName == packageName) return "No text field is selected. Tap one first."
        if (node.isPassword) return "This is a password field. Ask the user to type it themselves."
        if (!node.isEditable) return "That element is not a text field."

        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val arguments = Bundle()
        arguments.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)) {
            // Some fields accept only a paste.
            (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("AIRI", text))
            if (!node.performAction(AccessibilityNodeInfo.ACTION_PASTE)) return "This field does not accept text."
        }
        if (submit) {
            SystemClock.sleep(250)
            val sent = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && node.refresh() &&
                node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            if (!sent) return "The text is in the field, but Enter did not work. Tap the send or search button instead."
        }
        return null
    }

    fun scroll(direction: String, index: Int): String? {
        val vertical = direction == "down" || direction == "up"
        val list = if (index >= 0) {
            (current(index) ?: return staleElement(index)).node
        } else {
            readableRoots().firstNotNullOfOrNull { largestScrollable(it, vertical) }
        }
        val forward = direction == "down" || direction == "right"
        val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        if (vertical && list != null && scrollsVertically(list, action) && list.performAction(action)) return null

        val area = Rect()
        if (list != null) list.getBoundsInScreen(area)
        if (area.isEmpty) area.set(0, 0, resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
        val x = area.exactCenterX()
        val y = area.exactCenterY()
        val dx = area.width() * 0.3f
        val dy = area.height() * 0.3f
        val done = when (direction) {
            "down" -> gesture(x, y + dy, x, y - dy, 350)
            "up" -> gesture(x, y - dy, x, y + dy, 350)
            "right" -> gesture(x + dx, y, x - dx, y, 300)
            "left" -> gesture(x - dx, y, x + dx, y, 300)
            else -> return "The direction must be up, down, left or right."
        }
        return if (done) null else "Nothing scrolled."
    }

    fun press(key: String): Boolean {
        val action = when (key) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents" -> GLOBAL_ACTION_RECENTS
            "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings" -> GLOBAL_ACTION_QUICK_SETTINGS
            "power_menu" -> GLOBAL_ACTION_POWER_DIALOG
            "lock_screen" -> if (Build.VERSION.SDK_INT >= 28) GLOBAL_ACTION_LOCK_SCREEN else return false
            "screenshot" -> if (Build.VERSION.SDK_INT >= 28) GLOBAL_ACTION_TAKE_SCREENSHOT else return false
            else -> return false
        }
        return performGlobalAction(action)
    }

    // The app in front, or a system panel such as the notifications when it covers a good part of the screen.
    private fun readableRoots(): List<AccessibilityNodeInfo> {
        val height = resources.displayMetrics.heightPixels
        val roots = windows.sortedByDescending { it.layer }.filter { window ->
            when (window.type) {
                AccessibilityWindowInfo.TYPE_APPLICATION -> true
                AccessibilityWindowInfo.TYPE_SYSTEM -> window.isActive || window.isFocused ||
                    Rect().also(window::getBoundsInScreen).height() > height / 3
                else -> false
            }
        }
            // Asking for the content of AIRI's own window makes the WebView describe the whole page, which is slow.
            .filter { it.title?.toString() !in listOf(CompanionService.WINDOW_TITLE, CompanionService.CONTROLS_TITLE) }
            .mapNotNull { it.root }.filter { it.packageName != packageName }
        return roots.ifEmpty { listOfNotNull(rootInActiveWindow?.takeIf { it.packageName != packageName }) }
    }

    private fun collect(node: AccessibilityNodeInfo, out: MutableList<Element>, limit: Int, depth: Int, insideLabelled: Boolean) {
        if (out.size >= limit || depth > MAX_DEPTH || SystemClock.uptimeMillis() > readUntil || !node.isVisibleToUser) return
        val interactive = node.isClickable || node.isEditable || node.isCheckable
        val own = ownLabel(node)
        val label = if (interactive && own.isEmpty()) childLabels(node) else own
        // A button already carries the text of its children, so they do not repeat as rows of their own.
        val show = if (interactive) true else node.isScrollable || (own.isNotEmpty() && !insideLabelled)
        if (show) {
            val bounds = Rect().also(node::getBoundsInScreen)
            if (!bounds.isEmpty && (label.isNotEmpty() || interactive || node.isScrollable)) {
                out.add(Element(node, label, kindOf(node), bounds))
            }
        }
        val labelled = insideLabelled || (interactive && label.isNotEmpty())
        for (index in 0 until node.childCount) {
            // Each question to a busy app can take seconds, so the time also counts between children.
            if (SystemClock.uptimeMillis() > readUntil) return
            node.getChild(index)?.let { collect(it, out, limit, depth + 1, labelled) }
        }
    }

    private fun kindOf(node: AccessibilityNodeInfo) = when {
        node.isPassword -> "password field"
        node.isEditable -> "text field"
        node.isCheckable -> "switch"
        node.isClickable -> "button"
        node.isScrollable -> "list"
        else -> "text"
    }

    private fun ownLabel(node: AccessibilityNodeInfo): String {
        if (node.isPassword) return "(hidden)"
        val text = node.text?.toString()?.trim().orEmpty()
        val description = node.contentDescription?.toString()?.trim().orEmpty()
        val hint = if (text.isEmpty() && description.isEmpty()) node.hintText?.toString()?.trim().orEmpty() else ""
        return listOf(text, description.takeIf { it != text }.orEmpty(), hint)
            .filter { it.isNotEmpty() }.joinToString(" - ").replace('\n', ' ').take(MAX_LABEL)
    }

    private fun childLabels(node: AccessibilityNodeInfo): String {
        val parts = ArrayList<String>()
        fun visit(current: AccessibilityNodeInfo, depth: Int) {
            if (depth > 8 || parts.size >= 6 || SystemClock.uptimeMillis() > readUntil) return
            for (index in 0 until current.childCount) {
                if (SystemClock.uptimeMillis() > readUntil) return
                val child = current.getChild(index) ?: continue
                ownLabel(child).takeIf { it.isNotEmpty() }?.let(parts::add)
                visit(child, depth + 1)
            }
        }
        visit(node, 0)
        return parts.distinct().joinToString(", ").take(MAX_LABEL)
    }

    // The pages of a home screen lie side by side. They accept a plain scroll and then do nothing that is up or down.
    private fun scrollsVertically(node: AccessibilityNodeInfo, action: Int): Boolean {
        val actions = node.actionList
        val sideways = mutableListOf(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT, AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT)
        if (Build.VERSION.SDK_INT >= 29) {
            sideways += AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_LEFT
            sideways += AccessibilityNodeInfo.AccessibilityAction.ACTION_PAGE_RIGHT
        }
        return node.isScrollable && actions.any { it.id == action } && actions.none(sideways::contains)
    }

    private fun largestScrollable(root: AccessibilityNodeInfo, vertical: Boolean): AccessibilityNodeInfo? {
        // A low strip, such as the date on a home screen, accepts a scroll down and only turns its own pages.
        val lowest = if (vertical) resources.displayMetrics.heightPixels / 5 else 0
        readUntil = SystemClock.uptimeMillis() + MAX_READING_MS
        var best: AccessibilityNodeInfo? = null
        var bestArea = 0L
        fun visit(node: AccessibilityNodeInfo, depth: Int) {
            if (depth > MAX_DEPTH || !node.isVisibleToUser) return
            if (node.isScrollable) {
                val bounds = Rect().also(node::getBoundsInScreen)
                val area = bounds.width().toLong() * bounds.height()
                if (area > bestArea && bounds.height() >= lowest) {
                    best = node
                    bestArea = area
                }
            }
            for (index in 0 until node.childCount) {
                if (SystemClock.uptimeMillis() > readUntil) return
                node.getChild(index)?.let { visit(it, depth + 1) }
            }
        }
        visit(root, 0)
        return best
    }

    private fun current(index: Int): Element? = elements.getOrNull(index)?.takeIf { it.node.refresh() }

    private fun staleElement(index: Int) = "Element $index is no longer on the screen. Read the screen again."

    private fun describe(index: Int, element: Element) = JSObject().apply {
        put("index", index)
        put("kind", element.kind)
        put("label", element.label)
        put("id", element.node.viewIdResourceName?.substringAfter(":id/").orEmpty())
        if (element.node.isCheckable) put("checked", element.node.isChecked)
        if (element.node.isFocused) put("focused", true)
        if (!element.node.isEnabled) put("disabled", true)
        put("app", appLabel(element.node.packageName?.toString().orEmpty()))
    }

    private fun appLabel(name: String): String = runCatching {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(name, 0)).toString()
    }.getOrDefault(name)

    private fun gesture(startX: Float, startY: Float, endX: Float, endY: Float, durationMs: Long): Boolean {
        // The companion is a window over the app, so it would catch a touch that starts on it.
        CompanionService.instance?.stepAside(startX, startY)
        val path = Path().apply {
            moveTo(startX, startY)
            if (startX != endX || startY != endY) lineTo(endX, endY)
        }
        val gesture = GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, durationMs)).build()
        val finished = CountDownLatch(1)
        var completed = false
        val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(description: GestureDescription?) {
                completed = true
                finished.countDown()
            }

            override fun onCancelled(description: GestureDescription?) = finished.countDown()
        }, null)
        if (accepted) finished.await(durationMs + 2000, TimeUnit.MILLISECONDS)
        Log.i("AiriCompanion", "Touch from ${startX.toInt()},${startY.toInt()} to ${endX.toInt()},${endY.toInt()}: accepted $accepted, completed $completed")
        return accepted && completed
    }
}
