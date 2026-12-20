package com.linktag.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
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

        private val shareSheetSignatureKeywords = listOf(
            "add to story",
            "copy link",
            "share to",
            "send to",
            "add to your story",
            "افزودن به استوری",
            "کپی کردن پیوند",
            "کپی لینک",
            "اشتراک‌گذاری در",
            "ارسال به"
        )

        private val shareExactKeywords = listOf(
            "send post",
            "send reel",
            "share post",
            "share reel",
            "share",
            "share via",
            "اشتراک",
            "اشتراک‌گذاری",
            "هم‌رسانی",
            "همرسانی"
        )

        private val shareKeywords = listOf(
            "send post",
            "send reel",
            "share post",
            "share reel",
            "share",
            "share via",
            "send",
            "اشتراک",
            "هم‌رسانی",
            "همرسانی",
            "ارسال"
        )

        private val dmBlacklistKeywords = listOf(
            "direct",
            "inbox",
            "messenger",
            "message",
            "messages",
            "chat",
            "unread",
            "دایرکت",
            "پیام",
            "چت"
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

        // Save/Bookmark resource ID fragments used by Instagram across Feed, Reels, and viewer screens.
        private val saveResourceIdHints = listOf(
            "button_save",
            "save_button",
            "clips_save",
            "bookmark",
            "feed_action_save",
            "reel_viewer_save",
            "media_save"
        )

        // Ambiguous labels: ONLY click if node/parent explicitly reports selected/checked/saved/remove state.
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
            "remove",
            "حذف"
        )

        private val unsavedExactLabels = listOf(
            "add to saved",
            "add to favorites",
            "add to favourites",
            "افزودن به ذخیره",
            "افزودن به ذخیره‌شده",
            "افزودن به علاقه‌مندی"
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
     * Collects ALL visible interactive window roots (handles Instagram modal BottomSheets & dialogs).
     */
    private fun getAllRoots(): List<AccessibilityNodeInfo> {
        val result = mutableListOf<AccessibilityNodeInfo>()
        try {
            windows?.forEach { win ->
                val r = win.root
                if (r != null) result.add(r)
            }
        } catch (_: Exception) {
        }
        val active = rootInActiveWindow
        if (active != null && result.none { it == active }) {
            result.add(0, active)
        }
        return result
    }

    private fun getInstagramRoot(): AccessibilityNodeInfo? {
        val roots = getAllRoots()
        return roots.firstOrNull {
            it.packageName?.toString()?.lowercase()?.contains("instagram") == true
        } ?: rootInActiveWindow
    }

    private fun isShareSheetVisible(): Boolean {
        val active = rootInActiveWindow ?: return false
        val pkg = active.packageName?.toString()?.lowercase() ?: ""
        if (pkg.contains("linktag")) return false

        val sheetExactLabels = setOf(
            "copy link",
            "add to story",
            "add to your story",
            "کپی کردن پیوند",
            "کپی لینک",
            "افزودن به استوری"
        )
        val minSheetTop = (resources.displayMetrics.heightPixels * 0.25f).toInt()
        val rect = Rect()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(active)

        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (!node.isVisibleToUser) continue

            val text = node.text?.toString()?.lowercase()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.lowercase()?.trim().orEmpty()
            if (sheetExactLabels.contains(text) || sheetExactLabels.contains(desc)) {
                node.getBoundsInScreen(rect)
                if (rect.top >= minSheetTop && rect.bottom > rect.top) {
                    return true
                }
            }

            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return false
    }

    /**
     * Triggered only by explicit user tap on the floating overlay button.
     */
    fun triggerSmartCapture() {
        if (!::store.isInitialized) store = LinkTagStore(this)

        val root = rootInActiveWindow
        if (root == null) {
            showToast("صفحه فعال قابل خواندن نیست؛ یک بار دوباره بزنید.")
            return
        }

        // 1. If we're in a browser with a visible URL bar, grab it directly.
        val browserUrl = findBrowserUrl(root)
        if (!browserUrl.isNullOrBlank()) {
            val extracted = UrlFormatter.extractFirstUrl(browserUrl)
            if (extracted != null) {
                openQuickTag(
                    initialUrl = extracted,
                    fromClipboard = false,
                    fromFreshCopy = true,
                    didUnsave = false
                )
                return
            }
        }

        val pkg = root.packageName?.toString()?.lowercase() ?: ""

        // 2. If a "Copy link" option is already visible on screen (sheet already open), tap it!
        for (winRoot in getAllRoots()) {
            if (clickCopyLinkButton(winRoot)) {
                finishAfterCopyClick(pkg = pkg, sheetWasOpen = true)
                return
            }
        }

        // 3. Otherwise tap the active post/reel's Share button (avoiding top DM bar & bottom nav).
        if (clickShareButton(root)) {
            waitForCopyLinkAndOpen(attempt = 0, pkg = pkg)
            return
        }

        // 4. Fallback for Instagram posts where Share may live under the 3-dot More menu.
        if (pkg.contains("instagram") && clickNodeMatching(root, moreKeywords)) {
            waitForCopyLinkAndOpen(attempt = 0, pkg = pkg)
            return
        }

        // Do NOT read stale clipboard silently — that caused duplicate re-saves of the previous post!
        showToast("دکمه Share روی این پست پیدا نشد؛ یک بار دستی Copy Link بزنید.")
    }

    private fun waitForCopyLinkAndOpen(attempt: Int, pkg: String) {
        handler.postDelayed({
            for (winRoot in getAllRoots()) {
                if (clickCopyLinkButton(winRoot)) {
                    finishAfterCopyClick(pkg = pkg, sheetWasOpen = true)
                    return@postDelayed
                }
            }

            if (attempt < 7) {
                // Only re-tap Share if the bottom sheet isn't already open.
                val currentRoot = rootInActiveWindow
                if (attempt == 2 && pkg.contains("instagram") && currentRoot != null && !isShareSheetVisible()) {
                    clickShareButton(currentRoot)
                }
                waitForCopyLinkAndOpen(attempt + 1, pkg)
            } else {
                // Never fall back to re-saving the old clipboard link!
                showToast("گزینه Copy Link پیدا نشد؛ لینک جدیدی ذخیره نشد.")
            }
        }, 360)
    }

    /**
     * After tapping Copy link:
     * 1. Wait 650ms so Android 16 / Instagram reliably flush the new URL to clipboard.
     * 2. Reliably dismiss the "Add to story / Copy link" bottom sheet.
     * 3. On Instagram, safely unsave ONLY if the post/reel is currently saved/favorited.
     * 4. Launch QuickTagActivity with EXTRA_FRESH_COPY=true so stale output is rejected.
     */
    private fun finishAfterCopyClick(pkg: String, sheetWasOpen: Boolean) {
        val shouldClose = sheetWasOpen && store.shouldAutoCloseSheet()
        val shouldUnsave = pkg.contains("instagram") && store.shouldAutoUnsave()

        handler.postDelayed({
            if (shouldClose) {
                dismissShareSheetStep(attempt = 0) {
                    proceedToOptionalUnsave(shouldUnsave)
                }
            } else {
                proceedToOptionalUnsave(shouldUnsave)
            }
        }, 650L)
    }

    private fun dismissShareSheetStep(attempt: Int, didSendBack: Boolean = false, onDone: () -> Unit) {
        val sheetOpen = isShareSheetVisible()
        if (!sheetOpen || attempt >= 2) {
            handler.postDelayed(onDone, if (attempt > 0) 240L else 100L)
            return
        }

        if (attempt == 0) {
            // Attempt 1: non-destructive backdrop dismiss first (never exits Reels/Home).
            if (!tryClickSheetBackdrop()) {
                dispatchBackdropTap()
            }
            handler.postDelayed({
                dismissShareSheetStep(attempt = 1, didSendBack = false, onDone = onDone)
            }, 380L)
        } else if (!didSendBack) {
            // Attempt 2: fire GLOBAL_ACTION_BACK strictly AT MOST ONCE only if sheet is still open.
            performGlobalAction(GLOBAL_ACTION_BACK)
            handler.postDelayed({
                dismissShareSheetStep(attempt = 2, didSendBack = true, onDone = onDone)
            }, 320L)
        } else {
            handler.postDelayed(onDone, 160L)
        }
    }

    private fun tryClickSheetBackdrop(): Boolean {
        val ids = listOf(
            "com.instagram.android:id/touch_outside",
            "com.instagram.android:id/bottom_sheet_background",
            "com.instagram.android:id/modal_dim_background",
            "com.instagram.android:id/drag_handle"
        )
        for (root in getAllRoots()) {
            for (id in ids) {
                val nodes = try {
                    root.findAccessibilityNodeInfosByViewId(id)
                } catch (_: Exception) {
                    null
                }
                val match = nodes?.firstOrNull { it.isVisibleToUser && it.isClickable }
                if (match != null && match.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true
                }
            }
        }
        return false
    }

    private fun dispatchBackdropTap() {
        val dm = resources.displayMetrics
        val x = dm.widthPixels * 0.5f
        val y = dm.heightPixels * 0.16f
        val path = Path().apply {
            moveTo(x, y)
            lineTo(x + 2f, y + 2f)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 80))
            .build()
        dispatchGesture(gesture, null, null)
    }

    private fun proceedToOptionalUnsave(shouldUnsave: Boolean) {
        if (!shouldUnsave) {
            openQuickTag(initialUrl = null, fromClipboard = true, fromFreshCopy = true, didUnsave = false)
            return
        }

        val igRoot = getInstagramRoot()
        when (tryUnsaveInstagramDirect(igRoot)) {
            UnsaveResult.UNSAVED -> {
                handler.postDelayed({
                    openQuickTag(initialUrl = null, fromClipboard = true, fromFreshCopy = true, didUnsave = true)
                }, 180L)
            }

            UnsaveResult.NOT_SAVED -> {
                // Confirmed Save button exists and is NOT saved -> do nothing!
                openQuickTag(initialUrl = null, fromClipboard = true, fromFreshCopy = true, didUnsave = false)
            }

            UnsaveResult.BUTTON_NOT_FOUND -> {
                // Avoid opening extra 3-dot menus on feed posts; continue straight to save/return.
                openQuickTag(initialUrl = null, fromClipboard = true, fromFreshCopy = true, didUnsave = false)
            }
        }
    }

    private enum class UnsaveResult {
        UNSAVED,
        NOT_SAVED,
        BUTTON_NOT_FOUND
    }

    /**
     * Checks visible Instagram Post/Reel screen for the Save/Bookmark button using BOTH
     * explicit labels and Instagram resource IDs + selected/checked state on node or parent.
     * NEVER saves an unsaved post.
     */
    private fun tryUnsaveInstagramDirect(root: AccessibilityNodeInfo?): UnsaveResult {
        if (root == null) return UnsaveResult.BUTTON_NOT_FOUND

        // Pass 1: Explicit "Remove from saved / Unsave / Remove from favorites" labels.
        if (clickNodeMatching(root, explicitUnsaveKeywords)) {
            return UnsaveResult.UNSAVED
        }

        // Pass 2: Scan for Bookmark/Save button by resourceId OR text/contentDescription.
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var sawUnsavedSaveButton = false

        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (!node.isVisibleToUser) continue

            val resId = node.viewIdResourceName?.lowercase().orEmpty()
            val text = node.text?.toString()?.lowercase()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.lowercase()?.trim().orEmpty()
            val stateDesc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                node.stateDescription?.toString()?.lowercase()?.trim().orEmpty()
            } else {
                ""
            }
            val combined = "$text $desc".trim()

            val isSaveById = saveResourceIdHints.any { hint -> resId.contains(hint) }
            val isSaveByLabel = combined.isNotEmpty() && stateCheckedSaveKeywords.any { kw ->
                combined == kw || combined.contains(kw)
            }
            val isRemoveOnlySaveId = isSaveById && (combined.contains("remove") || combined.contains("حذف"))

            if (isSaveById || isSaveByLabel) {
                val parent = node.parent
                val parentSelected = parent?.isSelected == true || parent?.isChecked == true
                val isMarkedSaved =
                    isRemoveOnlySaveId ||
                        node.isSelected ||
                        node.isChecked ||
                        parentSelected ||
                        stateDesc.contains("selected") ||
                        stateDesc.contains("checked") ||
                        stateDesc.contains("saved") ||
                        stateDesc.contains("انتخاب") ||
                        stateDesc.contains("ذخیره شده") ||
                        (isSaveById && alreadySavedWordHints.any { combined.contains(it) }) ||
                        alreadySavedWordHints.any { hint ->
                            hint != "remove" && hint != "حذف" && combined.contains(hint)
                        }

                val looksUnsaved = unsavedExactLabels.any { combined.contains(it) } ||
                    (combined == "save" && !node.isSelected && !node.isChecked && !parentSelected && stateDesc.isEmpty()) ||
                    (combined == "ذخیره" && !node.isSelected && !node.isChecked && !parentSelected && stateDesc.isEmpty())

                if (isMarkedSaved && !looksUnsaved) {
                    var clickable: AccessibilityNodeInfo? = node
                    while (clickable != null && !clickable.isClickable) {
                        clickable = clickable.parent
                    }
                    if (clickable?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) {
                        return UnsaveResult.UNSAVED
                    }
                } else {
                    sawUnsavedSaveButton = true
                }
            }

            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }

        return if (sawUnsavedSaveButton) UnsaveResult.NOT_SAVED else UnsaveResult.BUTTON_NOT_FOUND
    }

    /**
     * Checks inside Instagram's 3-dot More menu (used on Reels where Save is hidden inside it).
     */
    private fun tryUnsaveInstagramInMenu(root: AccessibilityNodeInfo?): UnsaveResult {
        if (root == null) return UnsaveResult.BUTTON_NOT_FOUND
        if (clickNodeMatching(root, explicitUnsaveKeywords)) {
            return UnsaveResult.UNSAVED
        }
        val exactSavedMenuLabels = listOf(
            "saved",
            "remove",
            "unsave",
            "ذخیره‌شده",
            "ذخیره شده"
        )
        if (clickNodeExact(root, exactSavedMenuLabels)) {
            return UnsaveResult.UNSAVED
        }
        if (hasNodeMatching(root, stateCheckedSaveKeywords)) {
            return UnsaveResult.NOT_SAVED
        }
        return UnsaveResult.BUTTON_NOT_FOUND
    }

    private fun hasNodeMatching(root: AccessibilityNodeInfo, keywords: List<String>): Boolean {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (!node.isVisibleToUser) continue
            val text = node.text?.toString()?.lowercase()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.lowercase()?.trim().orEmpty()
            val combined = "$text $desc".trim()
            if (combined.isNotEmpty() && keywords.any { combined == it || combined.contains(it) }) {
                return true
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }
        return false
    }

    private fun clickNodeExact(root: AccessibilityNodeInfo, exactKeywords: List<String>): Boolean {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (!node.isVisibleToUser) continue
            val text = node.text?.toString()?.lowercase()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.lowercase()?.trim().orEmpty()
            if (exactKeywords.any { kw -> text == kw || desc == kw }) {
                var clickable: AccessibilityNodeInfo? = node
                while (clickable != null && !clickable.isClickable) {
                    clickable = clickable.parent
                }
                if (clickable?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) {
                    return true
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

    private fun clickCopyLinkButton(root: AccessibilityNodeInfo): Boolean {
        val screenH = resources.displayMetrics.heightPixels
        val minSheetTop = (screenH * 0.20f).toInt()
        val rect = Rect()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var bestMatch: AccessibilityNodeInfo? = null

        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (!node.isVisibleToUser) continue

            val text = node.text?.toString()?.lowercase()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.lowercase()?.trim().orEmpty()
            val combined = "$text $desc".trim()

            if (combined.isNotEmpty() && copyLinkKeywords.any { kw -> combined == kw || combined.contains(kw) }) {
                node.getBoundsInScreen(rect)
                if (rect.top >= minSheetTop && rect.bottom > rect.top) {
                    bestMatch = node
                    break
                }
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

    private fun clickShareButton(root: AccessibilityNodeInfo): Boolean {
        val screenH = resources.displayMetrics.heightPixels
        val minTop = (screenH * 0.11f).toInt()
        val maxBottom = (screenH * 0.94f).toInt()
        val centerY = screenH * 0.55f
        val rect = Rect()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)

        var bestNode: AccessibilityNodeInfo? = null
        var bestScore = Int.MIN_VALUE

        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (!node.isVisibleToUser) continue

            val text = node.text?.toString()?.lowercase()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.lowercase()?.trim().orEmpty()
            val combined = "$text $desc".trim()

            if (combined.isNotEmpty()) {
                val isDmButton = dmBlacklistKeywords.any { combined.contains(it) }
                val isExact = !isDmButton && shareExactKeywords.any { kw ->
                    text == kw || desc == kw || combined == kw
                }
                val isContains = !isDmButton && shareKeywords.any { kw ->
                    combined == kw || combined.contains(kw)
                }

                if (isExact || isContains) {
                    node.getBoundsInScreen(rect)
                    if (rect.top >= minTop && rect.bottom <= maxBottom && rect.bottom > rect.top) {
                        val distFromCenter = kotlin.math.abs(rect.centerY() - centerY).toInt()
                        val baseScore = if (isExact) 10000 else 5000
                        val score = baseScore - distFromCenter
                        if (score > bestScore) {
                            bestScore = score
                            bestNode = node
                        }
                    }
                }
            }

            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.add(it) }
            }
        }

        var clickable = bestNode
        while (clickable != null && !clickable.isClickable) {
            clickable = clickable.parent
        }
        return clickable?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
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
        fromFreshCopy: Boolean,
        didUnsave: Boolean
    ) {
        val intent = Intent(this, QuickTagActivity::class.java).apply {
            action = QuickTagActivity.ACTION_QUICK_TAG
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TASK or
                Intent.FLAG_ACTIVITY_NO_ANIMATION
            if (!initialUrl.isNullOrBlank()) {
                putExtra(QuickTagActivity.EXTRA_URL, initialUrl)
            }
            putExtra(QuickTagActivity.EXTRA_READ_CLIPBOARD, fromClipboard)
            putExtra(QuickTagActivity.EXTRA_FRESH_COPY, fromFreshCopy)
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
