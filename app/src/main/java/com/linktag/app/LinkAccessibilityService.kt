package com.linktag.app

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast

class LinkAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())

    companion object {
        @Volatile
        var instance: LinkAccessibilityService? = null
            private set

        fun isConnected(): Boolean = instance != null

        private val copyLinkKeywords = listOf(
            "copy link",
            "copy url",
            "کپی کردن پیوند",
            "کپی لینک",
            "کپی پیوند",
            "کپی آدرس"
        )

        private val shareKeywords = listOf(
            "share",
            "send",
            "send post",
            "share via",
            "اشتراک",
            "هم‌رسانی",
            "همرسانی",
            "ارسال"
        )

        private val moreKeywords = listOf(
            "more actions",
            "more options",
            "options",
            "گزینه‌های بیشتر",
            "بیشتر"
        )
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // We only act when the user explicitly taps the floating bubble.
    }

    override fun onInterrupt() {
        // No background work to interrupt.
    }

    override fun onDestroy() {
        instance = null
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    /**
     * Triggered only by explicit user tap on the floating overlay button.
     */
    fun triggerSmartCapture() {
        val root = rootInActiveWindow
        if (root == null) {
            showToast("صفحه فعال قابل خواندن نیست. از دکمه «از کلیپ‌بورد» استفاده کنید.")
            openQuickTag(initialUrl = null, fromClipboard = true)
            return
        }

        // 1. If we're in a browser with a visible URL bar, grab it directly!
        val browserUrl = findBrowserUrl(root)
        if (!browserUrl.isNullOrBlank()) {
            val extracted = UrlFormatter.extractFirstUrl(browserUrl)
            if (extracted != null) {
                openQuickTag(initialUrl = extracted, fromClipboard = false)
                return
            }
        }

        // 2. If a "Copy link" option is already visible on screen, tap it right away.
        if (clickNodeMatching(root, copyLinkKeywords)) {
            handler.postDelayed({
                openQuickTag(initialUrl = null, fromClipboard = true)
            }, 650)
            return
        }

        // 3. Otherwise tap Share / Send first, then wait for the bottom sheet and tap Copy link.
        val pkg = root.packageName?.toString()?.lowercase() ?: ""
        val clickedShare = clickNodeMatching(root, shareKeywords)

        if (clickedShare) {
            waitForCopyLinkAndOpen(attempt = 0, pkg = pkg)
            return
        }

        // 4. Fallback for Instagram posts where Share may live under the 3-dot More menu.
        if (pkg.contains("instagram") && clickNodeMatching(root, moreKeywords)) {
            waitForCopyLinkAndOpen(attempt = 0, pkg = pkg)
            return
        }

        // 5. Graceful fallback (e.g., plain DM chat screen): open QuickTag reading current clipboard.
        showToast("دکمه Share روی این صفحه پیدا نشد؛ از کلیپ‌بورد باز شد.")
        openQuickTag(initialUrl = null, fromClipboard = true)
    }

    private fun waitForCopyLinkAndOpen(attempt: Int, pkg: String) {
        handler.postDelayed({
            val currentRoot = rootInActiveWindow
            if (currentRoot != null && clickNodeMatching(currentRoot, copyLinkKeywords)) {
                handler.postDelayed({
                    openQuickTag(initialUrl = null, fromClipboard = true)
                }, 650)
                return@postDelayed
            }

            if (attempt < 5) {
                // On Instagram DM/share sheets, sometimes a second tap on "Share" opens the system sheet.
                if (attempt == 2 && pkg.contains("instagram") && currentRoot != null) {
                    clickNodeMatching(currentRoot, shareKeywords)
                }
                waitForCopyLinkAndOpen(attempt + 1, pkg)
            } else {
                showToast("گزینه کپی لینک خودکار پیدا نشد؛ دستی کپی کنید یا از منوی Share بزنید.")
                openQuickTag(initialUrl = null, fromClipboard = true)
            }
        }, 420)
    }

    private fun findBrowserUrl(root: AccessibilityNodeInfo): String? {
        val candidateIds = listOf(
            "com.android.chrome:id/url_bar",
            "org.mozilla.firefox:id/mozac_browser_toolbar_url_view",
            "com.sec.android.app.sbrowser:id/location_bar_edit_text",
            "com.brave.browser:id/url_bar",
            "com.microsoft.emmx:id/url_bar"
        )
        for (viewId in candidateIds) {
            val nodes = root.findAccessibilityNodeInfosByViewId(viewId)
            val text = nodes?.firstOrNull()?.text?.toString()
            if (!text.isNullOrBlank() && text.contains('.')) {
                return if (text.startsWith("http")) text else "https://$text"
            }
        }
        return null
    }

    private fun clickNodeMatching(
        root: AccessibilityNodeInfo,
        keywords: List<String>
    ): Boolean {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var bestMatch: AccessibilityNodeInfo? = null

        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (!node.isVisibleToUser) continue

            val text = node.text?.toString()?.lowercase()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.lowercase()?.trim().orEmpty()
            val combined = "$text $desc".trim()

            if (combined.isNotEmpty() && keywords.any { kw ->
                    combined == kw || combined.contains(kw)
                }
            ) {
                bestMatch = node
                break
            }

            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }

        var clickable = bestMatch
        while (clickable != null && !clickable.isClickable) {
            clickable = clickable.parent
        }
        return clickable?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    private fun openQuickTag(initialUrl: String?, fromClipboard: Boolean) {
        val intent = Intent(this, QuickTagActivity::class.java).apply {
            action = QuickTagActivity.ACTION_QUICK_TAG
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (!initialUrl.isNullOrBlank()) {
                putExtra(QuickTagActivity.EXTRA_URL, initialUrl)
            }
            putExtra(QuickTagActivity.EXTRA_READ_CLIPBOARD, fromClipboard)
        }
        startActivity(intent)
    }

    private fun showToast(message: String) {
        handler.post {
            Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
        }
    }
}
