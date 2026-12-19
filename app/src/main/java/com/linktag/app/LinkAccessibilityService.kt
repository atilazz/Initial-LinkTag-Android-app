package com.linktag.app

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast

class LinkAccessibilityService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var store: LinkTagStore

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

        // Explicit labels meaning the post IS ALREADY saved/favorited (safe to click to unsave).
        private val explicitUnsaveKeywords = listOf(
            "remove from saved",
            "remove from collection",
            "unsave",
            "remove from favorites",
            "remove from favourites",
            "unfavorite",
            "حذف از ذخیره‌شده",
            "حذف از ذخیره شده",
            "حذف از ذخیره",
            "حذف از علاقه‌مندی",
            "حذف از علاقه مندی"
        )

        // Ambiguous labels: ONLY click if node explicitly reports selected/checked/saved state.
        private val stateCheckedSaveKeywords = listOf(
            "save",
            "saved",
            "bookmark",
            "add to saved",
            "favorite",
            "favourite",
            "ذخیره",
            "ذخیره‌شده",
            "ذخیره شده",
            "علاقه‌مندی",
            "برگزیده"
        )

        private val alreadySavedWordHints = listOf(
            "saved",
            "favorited",
            "favourited",
            "ذخیره‌شده",
            "ذخیره شده",
            "برگزیده‌شده",
            "remove"
        )
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        store = LinkTagStore(this)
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
        if (!::store.isInitialized) store = LinkTagStore(this)

        val root = rootInActiveWindow
        if (root == null) {
            showToast("صفحه فعال قابل خواندن نیست. از دکمه «از کلیپ‌بورد» استفاده کنید.")
            openQuickTag(initialUrl = null, fromClipboard = true, didUnsave = false)
            return
        }

        // 1. If we're in a browser with a visible URL bar, grab it directly.
        val browserUrl = findBrowserUrl(root)
        if (!browserUrl.isNullOrBlank()) {
            val extracted = UrlFormatter.extractFirstUrl(browserUrl)
            if (extracted != null) {
                openQuickTag(initialUrl = extracted, fromClipboard = false, didUnsave = false)
                return
            }
        }

        val pkg = root.packageName?.toString()?.lowercase() ?: ""

        // 2. If a "Copy link" option is already visible on screen (sheet already open), tap it!
        if (clickNodeMatching(root, copyLinkKeywords)) {
            finishAfterCopyClick(pkg = pkg, sheetWasOpen = true)
            return
        }

        // 3. Otherwise tap Share / Send first, then wait for the bottom sheet and tap Copy link.
        if (clickNodeMatching(root, shareKeywords)) {
            waitForCopyLinkAndOpen(attempt = 0, pkg = pkg)
            return
        }

        // 4. Fallback for Instagram posts where Share may live under the 3-dot More menu.
        if (pkg.contains("instagram") && clickNodeMatching(root, moreKeywords)) {
            waitForCopyLinkAndOpen(attempt = 0, pkg = pkg)
            return
        }

        // 5. Graceful fallback (e.g., plain DM chat screen): open QuickTag reading current clipboard.
        showToast("دکمه Share روی این صفحه پیدا نشد؛ از کلیپ‌بورد خوانده شد.")
        openQuickTag(initialUrl = null, fromClipboard = true, didUnsave = false)
    }

    private fun waitForCopyLinkAndOpen(attempt: Int, pkg: String) {
        handler.postDelayed({
            val currentRoot = rootInActiveWindow
            if (currentRoot != null && clickNodeMatching(currentRoot, copyLinkKeywords)) {
                finishAfterCopyClick(pkg = pkg, sheetWasOpen = true)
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
                openQuickTag(initialUrl = null, fromClipboard = true, didUnsave = false)
            }
        }, 380)
    }

    /**
     * After tapping Copy link:
     * 1. Optionally dismiss the Share/Copy bottom sheet (GLOBAL_ACTION_BACK).
     * 2. On Instagram, optionally remove the post from Saved/Favorites ONLY if it is already saved.
     * 3. Launch QuickTagActivity (either silent auto-save or manual popup).
     */
    private fun finishAfterCopyClick(pkg: String, sheetWasOpen: Boolean) {
        val shouldClose = sheetWasOpen && store.shouldAutoCloseSheet()
        val shouldUnsave = pkg.contains("instagram") && store.shouldAutoUnsave()

        val afterCloseDelay = if (shouldClose) 420L else 280L

        handler.postDelayed({
            if (shouldClose) {
                performGlobalAction(GLOBAL_ACTION_BACK)
            }

            if (shouldUnsave) {
                handler.postDelayed({
                    val unsaved = tryUnsaveInstagramIfSaved(rootInActiveWindow)
                    handler.postDelayed({
                        openQuickTag(
                            initialUrl = null,
                            fromClipboard = true,
                            didUnsave = unsaved
                        )
                    }, if (unsaved) 180L else 80L)
                }, afterCloseDelay)
            } else {
                handler.postDelayed({
                    openQuickTag(
                        initialUrl = null,
                        fromClipboard = true,
                        didUnsave = false
                    )
                }, afterCloseDelay)
            }
        }, 280L)
    }

    /**
     * Strictly removes a post from Saved / Favorites ONLY when we have explicit evidence
     * that it is ALREADY saved/favorited. Never saves an unsaved post.
     */
    private fun tryUnsaveInstagramIfSaved(root: AccessibilityNodeInfo?): Boolean {
        if (root == null) return false

        // Pass 1: Explicit "Remove from saved / Unsave / Remove from favorites" labels.
        if (clickNodeMatching(root, explicitUnsaveKeywords)) {
            return true
        }

        // Pass 2: Check state-aware Save/Bookmark/Favorite nodes.
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)

        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (!node.isVisibleToUser) continue

            val text = node.text?.toString()?.lowercase()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.lowercase()?.trim().orEmpty()
            val stateDesc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                node.stateDescription?.toString()?.lowercase()?.trim().orEmpty()
            } else {
                ""
            }
            val combined = "$text $desc".trim()
            val isSaveControl = combined.isNotEmpty() && stateCheckedSaveKeywords.any { kw ->
                combined == kw || combined.contains(kw)
            }

            if (isSaveControl) {
                val explicitSavedState = node.isSelected ||
                    node.isChecked ||
                    stateDesc.contains("selected") ||
                    stateDesc.contains("checked") ||
                    stateDesc.contains("saved") ||
                    stateDesc.contains("انتخاب") ||
                    stateDesc.contains("ذخیره شده") ||
                    alreadySavedWordHints.any { hint -> combined.contains(hint) }

                // Extra safety: ignore generic "Save" / "Add to Saved" without selected state!
                val looksLikeUnsavedPrompt =
                    combined.contains("add to saved") ||
                        combined.contains("add to favorites") ||
                        combined.contains("افزودن به ذخیره") ||
                        combined.contains("افزودن به علاقه‌مندی")

                if (explicitSavedState && !looksLikeUnsavedPrompt) {
                    var clickable: AccessibilityNodeInfo? = node
                    while (clickable != null && !clickable.isClickable) {
                        clickable = clickable.parent
                    }
                    if (clickable?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) {
                        return true
                    }
                }
            }

            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return false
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

    private fun openQuickTag(
        initialUrl: String?,
        fromClipboard: Boolean,
        didUnsave: Boolean
    ) {
        val intent = Intent(this, QuickTagActivity::class.java).apply {
            action = QuickTagActivity.ACTION_QUICK_TAG
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (!initialUrl.isNullOrBlank()) {
                putExtra(QuickTagActivity.EXTRA_URL, initialUrl)
            }
            putExtra(QuickTagActivity.EXTRA_READ_CLIPBOARD, fromClipboard)
            putExtra(QuickTagActivity.EXTRA_AUTO_SAVE, store.isAutoSaveEnabled())
            putExtra(QuickTagActivity.EXTRA_DID_UNSAVE, didUnsave)
        }
        startActivity(intent)
    }

    private fun showToast(message: String) {
        handler.post {
            Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
        }
    }
}
