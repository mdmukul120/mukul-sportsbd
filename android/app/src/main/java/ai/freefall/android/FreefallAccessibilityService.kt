package ai.freefall.android

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class FreefallAccessibilityService : AccessibilityService() {
    data class ActionResult(val ok: Boolean, val via: String? = null, val error: String? = null)

    companion object {
        @Volatile var instance: FreefallAccessibilityService? = null
            private set
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() {
        // The user or Android interrupted access; stop the session rather than resume later.
        instance = null
        stopActiveSession()
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
            stopActiveSession()
        }
        super.onDestroy()
    }

    private fun stopActiveSession() {
        runCatching {
            startService(Intent(this, FreefallSessionService::class.java).setAction(FreefallSessionService.ACTION_STOP))
        }
    }

    /**
     * Fail closed if the active window tree is unavailable. Every visible password
     * field is painted black in-place before the frame can leave the phone.
     */
    fun maskPasswordFields(bitmap: Bitmap): Boolean {
        val roots = runCatching { windows.mapNotNull { it.root } }.getOrNull().orEmpty()
        val visibleRoots = if (roots.isNotEmpty()) roots else listOfNotNull(runCatching { rootInActiveWindow }.getOrNull())
        if (visibleRoots.isEmpty()) return false
        val passwordBounds = mutableListOf<Rect>()
        visibleRoots.forEach { collectPasswordBounds(it, passwordBounds, 0) }
        if (passwordBounds.isNotEmpty()) {
            val canvas = Canvas(bitmap)
            val paint = Paint().apply { color = Color.BLACK; style = Paint.Style.FILL }
            passwordBounds.forEach { bounds ->
                val left = bounds.left.coerceIn(0, bitmap.width)
                val top = bounds.top.coerceIn(0, bitmap.height)
                val right = bounds.right.coerceIn(0, bitmap.width)
                val bottom = bounds.bottom.coerceIn(0, bitmap.height)
                if (right > left && bottom > top) canvas.drawRect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat(), paint)
            }
        }
        return true
    }

    private fun collectPasswordBounds(node: AccessibilityNodeInfo, out: MutableList<Rect>, depth: Int) {
        if (depth > 40 || out.size >= 100) return
        if (runCatching { node.isPassword }.getOrDefault(false)) {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (!rect.isEmpty) out += rect
        }
        for (i in 0 until node.childCount.coerceAtMost(100)) {
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            collectPasswordBounds(child, out, depth + 1)
        }
    }

    fun performApprovedCommand(line: String, scaleX: Float = 1f, scaleY: Float = 1f): ActionResult {
        if (!FreefallSessionService.isSessionActive(this)) return ActionResult(false, error = "session_stopped")
        val normalized = line.trim()
        val click = Regex("^click\\s+(-?\\d+(?:\\.\\d+)?)\\s+(-?\\d+(?:\\.\\d+)?)$", RegexOption.IGNORE_CASE).matchEntire(normalized)
        if (click != null) {
            val x = (click.groupValues[1].toFloatOrNull() ?: return ActionResult(false, error = "bad_coordinates")) * scaleX
            val y = (click.groupValues[2].toFloatOrNull() ?: return ActionResult(false, error = "bad_coordinates")) * scaleY
            val maxX = resources.displayMetrics.widthPixels.toFloat()
            val maxY = resources.displayMetrics.heightPixels.toFloat()
            if (x < 0 || y < 0 || x >= maxX || y >= maxY) return ActionResult(false, error = "coordinates_out_of_bounds")
            return if (tap(x, y)) ActionResult(true, via = "hid-events") else ActionResult(false, error = "gesture_rejected")
        }

        if (normalized.startsWith("type ", ignoreCase = true)) {
            val value = normalized.substringAfter(' ').trim().removeSurrounding("\"", "\"")
            if (value.isEmpty()) return ActionResult(false, error = "empty_text")
            val target = findFocusedEditable(rootInActiveWindow) ?: return ActionResult(false, error = "no_focused_editable")
            if (target.isPassword) return ActionResult(false, error = "password_fields_blocked")
            val arguments = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
            val ok = runCatching { target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments) }.getOrDefault(false)
            return if (ok) ActionResult(true, via = "ax-insert") else ActionResult(false, error = "text_insert_refused")
        }

        val press = Regex("^press\\s+(back|home|enter|return|escape)$", RegexOption.IGNORE_CASE).matchEntire(normalized)
        if (press != null) {
            return when (press.groupValues[1].lowercase()) {
                "back", "escape" -> if (performGlobalAction(GLOBAL_ACTION_BACK)) ActionResult(true, via = "ax-press") else ActionResult(false, error = "back_refused")
                "home" -> if (performGlobalAction(GLOBAL_ACTION_HOME)) ActionResult(true, via = "ax-press") else ActionResult(false, error = "home_refused")
                else -> {
                    if (Build.VERSION.SDK_INT < 30) return ActionResult(false, error = "enter_not_supported_on_android_version")
                    val target = findFocusedEditable(rootInActiveWindow) ?: return ActionResult(false, error = "no_focused_editable")
                    if (target.isPassword) return ActionResult(false, error = "password_fields_blocked")
                    if (target.performAction(AccessibilityNodeInfo.ACTION_IME_ENTER)) ActionResult(true, via = "ax-press")
                    else ActionResult(false, error = "enter_refused")
                }
            }
        }

        val scroll = Regex("^scroll\\s+(up|down)(?:\\s+\\d+)?$", RegexOption.IGNORE_CASE).matchEntire(normalized)
        if (scroll != null) {
            val forward = scroll.groupValues[1].equals("down", ignoreCase = true)
            val action = if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            val scrollable = findScrollable(rootInActiveWindow)
            if (scrollable != null && runCatching { scrollable.performAction(action) }.getOrDefault(false)) {
                return ActionResult(true, via = "ax-press")
            }
            val size = resources.displayMetrics
            val x = size.widthPixels / 2f
            val startY = if (forward) size.heightPixels * 0.78f else size.heightPixels * 0.25f
            val endY = if (forward) size.heightPixels * 0.25f else size.heightPixels * 0.78f
            return if (swipe(x, startY, x, endY)) ActionResult(true, via = "hid-events") else ActionResult(false, error = "scroll_refused")
        }

        return ActionResult(false, error = "unsupported_android_command")
    }

    private fun findFocusedEditable(root: AccessibilityNodeInfo?, depth: Int = 0): AccessibilityNodeInfo? {
        if (root == null || depth > 40) return null
        if (root.isEditable && root.isFocused) return root
        for (i in 0 until root.childCount.coerceAtMost(100)) {
            val child = runCatching { root.getChild(i) }.getOrNull() ?: continue
            findFocusedEditable(child, depth + 1)?.let { return it }
        }
        return null
    }

    private fun findScrollable(root: AccessibilityNodeInfo?, depth: Int = 0): AccessibilityNodeInfo? {
        if (root == null || depth > 40) return null
        if (root.isScrollable && root.isEnabled) return root
        for (i in 0 until root.childCount.coerceAtMost(100)) {
            val child = runCatching { root.getChild(i) }.getOrNull() ?: continue
            findScrollable(child, depth + 1)?.let { return it }
        }
        return null
    }

    private fun tap(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 90))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    private fun swipe(x1: Float, y1: Float, x2: Float, y2: Float): Boolean {
        val path = Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 350))
            .build()
        return dispatchGesture(gesture, null, null)
    }
}
