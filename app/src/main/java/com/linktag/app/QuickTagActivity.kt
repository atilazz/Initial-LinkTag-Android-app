package com.linktag.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.switchmaterial.SwitchMaterial

class QuickTagActivity : AppCompatActivity() {

    companion object {
        const val ACTION_QUICK_TAG = "com.linktag.app.ACTION_QUICK_TAG"
        const val EXTRA_URL = "extra_url"
        const val EXTRA_READ_CLIPBOARD = "extra_read_clipboard"
        const val EXTRA_FRESH_COPY = "extra_fresh_copy"
        const val EXTRA_AUTO_SAVE = "extra_auto_save"
        const val EXTRA_DID_UNSAVE = "extra_did_unsave"
        private const val CLIP_LABEL_OUTPUT = "LinkTag_Out"
    }

    private lateinit var store: LinkTagStore
    private lateinit var etUrl: EditText
    private lateinit var tvPreview: TextView
    private lateinit var switchStrip: SwitchMaterial
    private lateinit var chipGroupCategories: ChipGroup
    private lateinit var codeGridContainer: LinearLayout

    private var selectedCategoryId: String = LinkTagStore.DEFAULT_CATEGORY_ID
    private var selectedCode: Int = 1
    private var shouldReadClipboardOnFocus = false
    private var didReadClipboardOnce = false
    private var autoSaveMode = false
    private var fromFreshCopy = false
    private var didUnsavePost = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_quick_tag)

        store = LinkTagStore(this)
        selectedCategoryId = store.getLastCategoryId()
        selectedCode = store.getLastCode()
        autoSaveMode = intent?.getBooleanExtra(EXTRA_AUTO_SAVE, store.isAutoSaveEnabled())
            ?: store.isAutoSaveEnabled()
        fromFreshCopy = intent?.getBooleanExtra(EXTRA_FRESH_COPY, false) ?: false
        didUnsavePost = intent?.getBooleanExtra(EXTRA_DID_UNSAVE, false) ?: false

        etUrl = findViewById(R.id.etQuickUrl)
        tvPreview = findViewById(R.id.tvQuickPreview)
        switchStrip = findViewById(R.id.switchQuickStrip)
        chipGroupCategories = findViewById(R.id.chipGroupQuickCategories)
        codeGridContainer = findViewById(R.id.layoutQuickCodeGrid)

        switchStrip.isChecked = store.shouldStripProtocol()

        handleIncomingIntent(intent)
        if (isFinishing) return

        setupListeners()
        renderCategories()
        renderCodeGrid()
        updatePreview()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        didReadClipboardOnce = false
        autoSaveMode = intent.getBooleanExtra(EXTRA_AUTO_SAVE, store.isAutoSaveEnabled())
        fromFreshCopy = intent.getBooleanExtra(EXTRA_FRESH_COPY, false)
        didUnsavePost = intent.getBooleanExtra(EXTRA_DID_UNSAVE, false)
        handleIncomingIntent(intent)
        if (!isFinishing) updatePreview()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Android 10+ allows reading clipboard only when activity window has focus.
        if (hasFocus && shouldReadClipboardOnFocus && !didReadClipboardOnce) {
            didReadClipboardOnce = true
            readClipboardIntoInput(tryAutoSave = autoSaveMode, retriesLeft = 3)
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                val extracted = UrlFormatter.extractFirstUrl(sharedText) ?: sharedText.orEmpty()
                etUrl.setText(extracted)
                shouldReadClipboardOnFocus = false
                if (autoSaveMode && extracted.isNotBlank()) {
                    performAutoSave(extracted)
                }
            }

            else -> {
                val directUrl = intent.getStringExtra(EXTRA_URL)
                if (!directUrl.isNullOrBlank()) {
                    etUrl.setText(directUrl)
                    shouldReadClipboardOnFocus = false
                    if (autoSaveMode) {
                        performAutoSave(directUrl)
                    }
                } else {
                    shouldReadClipboardOnFocus = intent.getBooleanExtra(EXTRA_READ_CLIPBOARD, true)
                }
            }
        }
    }

    private fun readClipboardIntoInput(tryAutoSave: Boolean = false, retriesLeft: Int = 0) {
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip
        val clipLabel = clip?.description?.label?.toString()
        val clipText = clip?.getItemAt(0)?.coerceToText(this)?.toString()
        val isOwnPreviousOutput = clipLabel == CLIP_LABEL_OUTPUT

        // When invoked right after clicking Instagram "Copy link", reject our own previous output!
        if (fromFreshCopy && isOwnPreviousOutput) {
            if (retriesLeft > 0) {
                etUrl.postDelayed({
                    if (!isFinishing && !isDestroyed) {
                        readClipboardIntoInput(tryAutoSave = tryAutoSave, retriesLeft = retriesLeft - 1)
                    }
                }, 280L)
                return
            }
            Toast.makeText(
                applicationContext,
                "لینک جدید کپی نشد (کلیپ‌بورد هنوز لینک قبلی بود)",
                Toast.LENGTH_SHORT
            ).show()
            closeAndReturn()
            return
        }

        val extracted = UrlFormatter.extractFirstUrl(clipText)
        if (!extracted.isNullOrBlank()) {
            etUrl.setText(extracted)
            updatePreview()
            if (tryAutoSave) {
                performAutoSave(extracted)
            }
        } else if ((tryAutoSave || fromFreshCopy) && retriesLeft > 0) {
            etUrl.postDelayed({
                if (!isFinishing && !isDestroyed) {
                    readClipboardIntoInput(tryAutoSave = tryAutoSave, retriesLeft = retriesLeft - 1)
                }
            }, 280L)
        } else if (tryAutoSave) {
            Toast.makeText(
                applicationContext,
                "لینکی در کلیپ‌بورد پیدا نشد",
                Toast.LENGTH_SHORT
            ).show()
            closeAndReturn()
        } else if (etUrl.text.isNullOrBlank() && !clipText.isNullOrBlank()) {
            val trimmed = clipText.trim()
            etUrl.setText(trimmed)
            updatePreview()
        }
    }

    private fun closeAndReturn() {
        try {
            finishAndRemoveTask()
        } catch (_: Exception) {
            finish()
        }
    }

    private fun performAutoSave(rawUrl: String) {
        val code = store.getAutoCode()
        val categories = store.getCategories()
        val catId = store.getAutoCategoryId().let { id ->
            if (categories.any { it.id == id }) id else categories.first().id
        }
        val clean = UrlFormatter.cleanUrl(rawUrl, store.shouldStripProtocol())
        if (clean.isBlank()) return

        val result = store.addLinkIfNew(
            rawUrl = rawUrl,
            cleanUrl = clean,
            code = code,
            categoryId = catId
        )

        if (result.isDuplicate) {
            val where = if (result.source == LinkTagStore.DuplicateSource.DATABASE) {
                "در دیتابیس اصلی"
            } else {
                "در لیست فعلی"
            }
            Toast.makeText(
                applicationContext,
                "تکراری است ($where · کد ${result.link.code})",
                Toast.LENGTH_SHORT
            ).show()
            closeAndReturn()
            return
        }

        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(CLIP_LABEL_OUTPUT, result.link.formattedOutput()))

        val suffix = if (didUnsavePost) " · از Save خارج شد" else ""
        Toast.makeText(
            applicationContext,
            "خودکار ذخیره شد: ${result.link.formattedOutput()}$suffix",
            Toast.LENGTH_SHORT
        ).show()
        closeAndReturn()
    }

    private fun setupListeners() {
        etUrl.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                updatePreview()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        switchStrip.setOnCheckedChangeListener { _, isChecked ->
            store.setStripProtocol(isChecked)
            updatePreview()
        }

        findViewById<Button>(R.id.btnQuickSaveCopy).setOnClickListener {
            saveCurrent(copyToClipboard = true)
        }

        findViewById<Button>(R.id.btnQuickSaveOnly).setOnClickListener {
            saveCurrent(copyToClipboard = false)
        }

        findViewById<Button>(R.id.btnQuickCancel).setOnClickListener {
            closeAndReturn()
        }

        findViewById<Button>(R.id.btnQuickPaste).setOnClickListener {
            readClipboardIntoInput()
        }

        findViewById<Button>(R.id.btnQuickAddCategory).setOnClickListener {
            showAddCategoryDialog()
        }

        findViewById<Button>(R.id.btnQuickExpandCodes).setOnClickListener {
            val newMax = store.getMaxCode() + 5
            store.setMaxCode(newMax)
            renderCodeGrid()
            Toast.makeText(this, "کدها تا عدد $newMax افزایش یافت", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnQuickCustomMaxCode).setOnClickListener {
            showCustomMaxCodeDialog()
        }
    }

    private fun renderCategories() {
        chipGroupCategories.removeAllViews()
        val categories = store.getCategories()
        if (categories.none { it.id == selectedCategoryId }) {
            selectedCategoryId = categories.first().id
        }

        for (cat in categories) {
            val chip = Chip(this).apply {
                text = cat.name
                isCheckable = true
                isChecked = cat.id == selectedCategoryId
                setOnClickListener {
                    selectedCategoryId = cat.id
                    renderCategories()
                }
            }
            chipGroupCategories.addView(chip)
        }
    }

    private fun renderCodeGrid() {
        codeGridContainer.removeAllViews()
        val maxCode = store.getMaxCode()
        if (selectedCode > maxCode) selectedCode = maxCode

        val columns = 5
        val density = resources.displayMetrics.density
        val marginPx = (3 * density).toInt()
        val heightPx = (40 * density).toInt()

        var row: LinearLayout? = null
        for (code in 1..maxCode) {
            if ((code - 1) % columns == 0) {
                row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                }
                codeGridContainer.addView(row)
            }

            val isSelected = code == selectedCode
            val btn = Button(this).apply {
                text = code.toString()
                textSize = 13f
                gravity = Gravity.CENTER
                minHeight = 0
                minimumHeight = 0
                minWidth = 0
                minimumWidth = 0
                setPadding(0, 0, 0, 0)
                setTextColor(
                    ContextCompat.getColor(
                        context,
                        if (isSelected) R.color.white else R.color.ink_primary
                    )
                )
                setBackgroundResource(
                    if (isSelected) R.drawable.bg_code_selected else R.drawable.bg_code_unselected
                )
                layoutParams = LinearLayout.LayoutParams(0, heightPx, 1f).apply {
                    setMargins(marginPx, marginPx, marginPx, marginPx)
                }
                setOnClickListener {
                    selectedCode = code
                    renderCodeGrid()
                    updatePreview()
                }
            }
            row?.addView(btn)
        }

        // Fill trailing slots in last row so button widths remain balanced.
        val remainder = maxCode % columns
        if (remainder != 0 && row != null) {
            repeat(columns - remainder) {
                row.addView(
                    LinearLayout(this).apply {
                        layoutParams = LinearLayout.LayoutParams(0, heightPx, 1f).apply {
                            setMargins(marginPx, marginPx, marginPx, marginPx)
                        }
                    }
                )
            }
        }
    }

    private fun updatePreview() {
        val raw = etUrl.text.toString().trim()
        val extracted = UrlFormatter.extractFirstUrl(raw) ?: raw
        if (extracted.isBlank()) {
            tvPreview.text = "لینک هنوز وارد نشده است"
            return
        }
        val clean = UrlFormatter.cleanUrl(extracted, switchStrip.isChecked)
        tvPreview.text = UrlFormatter.formatWithCode(clean, selectedCode)
    }

    private fun saveCurrent(copyToClipboard: Boolean) {
        val raw = etUrl.text.toString().trim()
        val extracted = UrlFormatter.extractFirstUrl(raw) ?: raw
        if (extracted.isBlank()) {
            Toast.makeText(this, "لطفاً لینک معتبری وارد کنید", Toast.LENGTH_SHORT).show()
            return
        }

        val clean = UrlFormatter.cleanUrl(extracted, switchStrip.isChecked)
        val result = store.addLinkIfNew(
            rawUrl = extracted,
            cleanUrl = clean,
            code = selectedCode,
            categoryId = selectedCategoryId
        )

        if (result.isDuplicate) {
            val where = if (result.source == LinkTagStore.DuplicateSource.DATABASE) {
                "در دیتابیس اصلی"
            } else {
                "در لیست فعلی"
            }
            Toast.makeText(
                this,
                "تکراری است؛ قبلاً $where با کد ${result.link.code} ذخیره شده",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        if (copyToClipboard) {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText(CLIP_LABEL_OUTPUT, result.link.formattedOutput()))
            Toast.makeText(this, "ذخیره و کپی شد: ${result.link.formattedOutput()}", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "ذخیره شد: ${result.link.formattedOutput()}", Toast.LENGTH_SHORT).show()
        }
        closeAndReturn()
    }

    private fun showAddCategoryDialog() {
        val input = EditText(this).apply {
            hint = "مثلاً: محصولات، ایده‌ها..."
            setPadding(40, 28, 40, 28)
        }
        AlertDialog.Builder(this)
            .setTitle("ساخت دسته‌بندی جدید")
            .setView(input)
            .setPositiveButton("افزودن") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    val created = store.addCategory(name)
                    selectedCategoryId = created.id
                    renderCategories()
                }
            }
            .setNegativeButton("انصراف", null)
            .show()
    }

    private fun showCustomMaxCodeDialog() {
        val input = EditText(this).apply {
            hint = "مثلاً 40 یا 100"
            setText(store.getMaxCode().toString())
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setPadding(40, 28, 40, 28)
        }
        AlertDialog.Builder(this)
            .setTitle("تنظیم حداکثر عدد کد")
            .setView(input)
            .setPositiveButton("ذخیره") { _, _ ->
                val value = input.text.toString().toIntOrNull()
                if (value != null && value in 1..500) {
                    store.setMaxCode(value)
                    renderCodeGrid()
                }
            }
            .setNegativeButton("انصراف", null)
            .show()
    }
}
