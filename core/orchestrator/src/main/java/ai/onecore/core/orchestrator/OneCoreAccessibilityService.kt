package ai.onecore.core.orchestrator

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.lang.ref.WeakReference

/**
 * Optional AccessibilityService that lets the Dynamic Island Voice Assistant
 * read screen text and perform navigation actions (Back, Home, Quick Settings, Tap by text).
 */
class OneCoreAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Passive listener — only inspects active window on demand when user asks.
    }

    override fun onInterrupt() {
        // No-op
    }

    override fun onDestroy() {
        if (instanceRef?.get() === this) {
            instanceRef = null
        }
        super.onDestroy()
    }

    companion object {
        @Volatile
        private var instanceRef: WeakReference<OneCoreAccessibilityService>? = null

        fun isEnabled(): Boolean = instanceRef?.get() != null

        fun performBack(): Boolean =
            instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_BACK) ?: false

        fun performHome(): Boolean =
            instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_HOME) ?: false

        fun openNotifications(): Boolean =
            instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS) ?: false

        fun openQuickSettings(): Boolean =
            instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS) ?: false

        fun takeScreenshot(): Boolean =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                instanceRef?.get()?.performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT) ?: false
            } else {
                false
            }

        fun readScreenSummary(maxLines: Int = 18): String {
            val root = instanceRef?.get()?.rootInActiveWindow ?: return ""
            val collected = LinkedHashSet<String>()
            collectTexts(root, collected, maxLines)
            return collected.joinToString(". ")
        }

        fun clickByText(query: String): Boolean {
            val root = instanceRef?.get()?.rootInActiveWindow ?: return false
            val matches = root.findAccessibilityNodeInfosByText(query) ?: return false
            for (node in matches) {
                var current: AccessibilityNodeInfo? = node
                while (current != null) {
                    if (current.isClickable) {
                        return current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    }
                    current = current.parent
                }
            }
            return false
        }

        private fun collectTexts(
            node: AccessibilityNodeInfo?,
            out: MutableSet<String>,
            maxItems: Int,
        ) {
            if (node == null || out.size >= maxItems) return
            val text = node.text?.toString()?.trim()
            val desc = node.contentDescription?.toString()?.trim()
            val candidate = text?.takeIf { it.length in 2..120 } ?: desc?.takeIf { it.length in 2..120 }
            if (candidate != null) {
                out.add(candidate)
            }
            for (i in 0 until node.childCount) {
                if (out.size >= maxItems) break
                collectTexts(node.getChild(i), out, maxItems)
            }
        }
    }
}
