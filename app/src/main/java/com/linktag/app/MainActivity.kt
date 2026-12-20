package com.linktag.app

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.switchmaterial.SwitchMaterial

class MainActivity : AppCompatActivity() {

    private lateinit var store: LinkTagStore
    private lateinit var adapter: SavedLinksAdapter

    private lateinit var tvOverlayStatus: TextView
    private lateinit var tvAccessibilityStatus: TextView
    private lateinit var tvCodeRangeInfo: TextView
    private lateinit var tvEmptyState: TextView
    private lateinit var tvCountLabel: TextView
    private lateinit var tvSectionHint: TextView
    private lateinit var btnTabActive: Button
    private lateinit var btnTabDatabase: Button
    private lateinit var btnToggleOverlay: Button
    private lateinit var chipGroupFilter: ChipGroup
    private lateinit var etSearch: EditText
    private lateinit var recyclerLinks: RecyclerView

    // Auto-Save & Instagram Automation Controls
    private lateinit var switchAutoSave: SwitchMaterial
    private lateinit var switchAutoCloseSheet: SwitchMaterial
    private lateinit var switchAutoUnsave: SwitchMaterial
    private lateinit var etAutoCode: EditText
    private lateinit var spinnerAutoCategory: Spinner
    private lateinit var layoutAutoOptions: View
    private var suppressSpinnerCallback = false

    private var activeCategoryFilterId: String? = null
    private var searchQuery: String = ""
    private var isViewingDatabase: Boolean = false

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            startOverlayService()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        store = LinkTagStore(this)
        bindViews()
        setupRecycler()
        setupListeners()
        refreshAll()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        refreshAll()
    }

    private fun bindViews() {
        tvOverlayStatus = findViewById(R.id.tvOverlayStatus)
        tvAccessibilityStatus = findViewById(R.id.tvAccessibilityStatus)
        tvCodeRangeInfo = findViewById(R.id.tvCodeRangeInfo)
        tvEmptyState = findViewById(R.id.tvEmptyState)
        tvCountLabel = findViewById(R.id.tvCountLabel)
        tvSectionHint = findViewById(R.id.tvSectionHint)
        btnTabActive = findViewById(R.id.btnTabActive)
        btnTabDatabase = findViewById(R.id.btnTabDatabase)
        btnToggleOverlay = findViewById(R.id.btnToggleOverlay)
        chipGroupFilter = findViewById(R.id.chipGroupFilter)
        etSearch = findViewById(R.id.etSearch)
        recyclerLinks = findViewById(R.id.recyclerLinks)

        switchAutoSave = findViewById(R.id.switchAutoSave)
        switchAutoCloseSheet = findViewById(R.id.switchAutoCloseSheet)
        switchAutoUnsave = findViewById(R.id.switchAutoUnsave)
        etAutoCode = findViewById(R.id.etAutoCode)
        spinnerAutoCategory = findViewById(R.id.spinnerAutoCategory)
        layoutAutoOptions = findViewById(R.id.layoutAutoOptions)
    }

    private fun setupRecycler() {
        adapter = SavedLinksAdapter(
            onCopy = { item ->
                copyText(item.formattedOutput(), "کپی شد: ${item.formattedOutput()}")
            },
            onEdit = { item -> showEditLinkDialog(item) },
            onDelete = { item ->
                if (isViewingDatabase) {
                    store.deleteDatabaseLink(item.id)
                    Toast.makeText(this, "از دیتابیس اصلی حذف شد", Toast.LENGTH_SHORT).show()
                } else {
                    store.deleteLink(item.id)
                    Toast.makeText(this, "از لیست فعلی حذف شد (در دیتابیس می‌ماند)", Toast.LENGTH_SHORT).show()
                }
                refreshLinks()
            }
        )
        recyclerLinks.layoutManager = LinearLayoutManager(this)
        recyclerLinks.adapter = adapter
    }

    private fun setupListeners() {
        findViewById<Button>(R.id.btnGrantOverlay).setOnClickListener {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }

        findViewById<Button>(R.id.btnGrantAccessibility).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            Toast.makeText(
                this,
                "سرویس LinkTag را در لیست پیدا و فعال کنید",
                Toast.LENGTH_LONG
            ).show()
        }

        btnToggleOverlay.setOnClickListener {
            if (FloatingOverlayService.isRunning) {
                stopService(Intent(this, FloatingOverlayService::class.java).apply {
                    action = FloatingOverlayService.ACTION_STOP
                })
                btnToggleOverlay.postDelayed({ refreshStatus() }, 250)
            } else {
                if (!Settings.canDrawOverlays(this)) {
                    Toast.makeText(this, "اول مجوز نمایش روی صفحه را فعال کنید", Toast.LENGTH_SHORT).show()
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                    startActivity(intent)
                    return@setOnClickListener
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED
                ) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    startOverlayService()
                }
            }
        }

        findViewById<Button>(R.id.btnQuickAddFromClipboard).setOnClickListener {
            val intent = Intent(this, QuickTagActivity::class.java).apply {
                action = QuickTagActivity.ACTION_QUICK_TAG
                putExtra(QuickTagActivity.EXTRA_READ_CLIPBOARD, true)
            }
            startActivity(intent)
        }

        findViewById<Button>(R.id.btnManageCategories).setOnClickListener {
            showManageCategoriesDialog()
        }

        findViewById<Button>(R.id.btnExpandCodes).setOnClickListener {
            showSetMaxCodeDialog()
        }

        btnTabActive.setOnClickListener {
            if (isViewingDatabase) {
                isViewingDatabase = false
                refreshLinks()
            }
        }

        btnTabDatabase.setOnClickListener {
            if (!isViewingDatabase) {
                isViewingDatabase = true
                refreshLinks()
            }
        }

        findViewById<Button>(R.id.btnRemoveDuplicates).setOnClickListener {
            val removed = store.removeDuplicates(fromDatabase = isViewingDatabase)
            if (removed > 0) {
                refreshLinks()
                Toast.makeText(this, "$removed لینک تکراری حذف شد", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "لینک تکراری پیدا نشد", Toast.LENGTH_SHORT).show()
            }
        }

        findViewById<Button>(R.id.btnCopyAll).setOnClickListener {
            val exported = store.buildGroupedExportText(
                categoryFilterId = activeCategoryFilterId,
                fromDatabase = isViewingDatabase
            )
            if (exported.isBlank()) {
                Toast.makeText(this, "لینکی برای کپی وجود ندارد", Toast.LENGTH_SHORT).show()
            } else {
                copyText(
                    exported,
                    if (isViewingDatabase) "همه لینک‌های دیتابیس کپی شدند" else "همه لینک‌های فعلی کپی شدند"
                )
            }
        }

        findViewById<Button>(R.id.btnShareExport).setOnClickListener {
            val exported = store.buildGroupedExportText(
                categoryFilterId = activeCategoryFilterId,
                fromDatabase = isViewingDatabase
            )
            if (exported.isBlank()) {
                Toast.makeText(this, "لینکی برای خروجی وجود ندارد", Toast.LENGTH_SHORT).show()
            } else {
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, exported)
                }
                startActivity(Intent.createChooser(shareIntent, "اشتراک‌گذاری لیست لینک‌ها"))
            }
        }

        findViewById<Button>(R.id.btnClearAllSection).setOnClickListener {
            confirmClearCurrentSection()
        }

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString()?.trim().orEmpty()
                refreshLinks()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        switchAutoSave.setOnCheckedChangeListener { _, isChecked ->
            store.setAutoSaveEnabled(isChecked)
            layoutAutoOptions.visibility = if (isChecked) View.VISIBLE else View.GONE
        }

        switchAutoCloseSheet.setOnCheckedChangeListener { _, isChecked ->
            store.setAutoCloseSheet(isChecked)
        }

        switchAutoUnsave.setOnCheckedChangeListener { _, isChecked ->
            store.setAutoUnsave(isChecked)
        }

        etAutoCode.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val parsed = s?.toString()?.toIntOrNull()
                if (parsed != null && parsed in 1..500) {
                    store.setAutoCode(parsed)
                    tvCodeRangeInfo.text = "محدوده کد: 1 تا ${store.getMaxCode()}"
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        spinnerAutoCategory.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(
                parent: AdapterView<*>?,
                view: View?,
                position: Int,
                id: Long
            ) {
                if (suppressSpinnerCallback) return
                val cat = store.getCategories().getOrNull(position) ?: return
                store.setAutoCategoryId(cat.id)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    private fun startOverlayService() {
        val intent = Intent(this, FloatingOverlayService::class.java).apply {
            action = FloatingOverlayService.ACTION_START
        }
        ContextCompat.startForegroundService(this, intent)
        btnToggleOverlay.postDelayed({ refreshStatus() }, 300)
    }

    private fun refreshStatus() {
        val hasOverlay = Settings.canDrawOverlays(this)
        val hasAccessibility = LinkAccessibilityService.isConnected()

        tvOverlayStatus.text = if (hasOverlay) "فعال" else "غیرفعال"
        tvOverlayStatus.setTextColor(
            ContextCompat.getColor(this, if (hasOverlay) R.color.accent_teal else R.color.text_muted)
        )

        tvAccessibilityStatus.text = if (hasAccessibility) "فعال" else "غیرفعال"
        tvAccessibilityStatus.setTextColor(
            ContextCompat.getColor(this, if (hasAccessibility) R.color.accent_teal else R.color.text_muted)
        )

        btnToggleOverlay.text = if (FloatingOverlayService.isRunning) {
            "خاموش کردن دکمه شناور"
        } else {
            "روشن کردن دکمه شناور"
        }
    }

    private fun refreshAll() {
        tvCodeRangeInfo.text = "محدوده کد: 1 تا ${store.getMaxCode()}"

        val autoOn = store.isAutoSaveEnabled()
        switchAutoSave.isChecked = autoOn
        layoutAutoOptions.visibility = if (autoOn) View.VISIBLE else View.GONE
        switchAutoCloseSheet.isChecked = store.shouldAutoCloseSheet()
        switchAutoUnsave.isChecked = store.shouldAutoUnsave()

        val currentCodeStr = store.getAutoCode().toString()
        if (etAutoCode.text.toString() != currentCodeStr) {
            etAutoCode.setText(currentCodeStr)
        }

        val categories = store.getCategories()
        suppressSpinnerCallback = true
        spinnerAutoCategory.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            categories.map { it.name }
        )
        val autoCatIdx = categories.indexOfFirst { it.id == store.getAutoCategoryId() }.coerceAtLeast(0)
        spinnerAutoCategory.setSelection(autoCatIdx)
        suppressSpinnerCallback = false

        renderFilterChips()
        refreshLinks()
    }

    private fun renderFilterChips() {
        chipGroupFilter.removeAllViews()
        val allChip = Chip(this).apply {
            text = "همه"
            isCheckable = true
            isChecked = activeCategoryFilterId == null
            setOnClickListener {
                activeCategoryFilterId = null
                renderFilterChips()
                refreshLinks()
            }
        }
        chipGroupFilter.addView(allChip)

        for (cat in store.getCategories()) {
            val chip = Chip(this).apply {
                text = cat.name
                isCheckable = true
                isChecked = activeCategoryFilterId == cat.id
                setOnClickListener {
                    activeCategoryFilterId = cat.id
                    renderFilterChips()
                    refreshLinks()
                }
            }
            chipGroupFilter.addView(chip)
        }
    }

    private fun refreshLinks() {
        val categories = store.getCategories()
        val activeList = store.getLinks()
        val dbList = store.getDatabaseLinks()

        btnTabActive.text = "لینک‌های فعلی (${activeList.size})"
        btnTabDatabase.text = "دیتابیس اصلی (${dbList.size})"

        btnTabActive.setBackgroundResource(
            if (!isViewingDatabase) R.drawable.bg_code_selected else R.drawable.bg_code_unselected
        )
        btnTabActive.setTextColor(
            ContextCompat.getColor(this, if (!isViewingDatabase) R.color.white else R.color.ink_primary)
        )
        btnTabDatabase.setBackgroundResource(
            if (isViewingDatabase) R.drawable.bg_code_selected else R.drawable.bg_code_unselected
        )
        btnTabDatabase.setTextColor(
            ContextCompat.getColor(this, if (isViewingDatabase) R.color.white else R.color.ink_primary)
        )

        tvSectionHint.text = if (isViewingDatabase) {
            "مرجع بررسی تکراری؛ حذف از اینجا امکان ذخیره مجدد آن لینک‌ها را باز می‌کند."
        } else {
            "صف کاری امروز؛ با حذف تکی یا «حذف همه»، لینک‌ها داخل دیتابیس اصلی باقی می‌مانند."
        }

        val sourceList = if (isViewingDatabase) dbList else activeList
        val filtered = sourceList.filter { item ->
            val matchesCat = activeCategoryFilterId == null || item.categoryId == activeCategoryFilterId
            val matchesQuery = searchQuery.isEmpty() ||
                item.formattedOutput().contains(searchQuery, ignoreCase = true) ||
                item.platform.labelFa.contains(searchQuery, ignoreCase = true)
            matchesCat && matchesQuery
        }

        adapter.submitData(filtered, categories)
        tvCountLabel.text = "${filtered.size} لینک"
        tvEmptyState.text = if (isViewingDatabase) {
            "دیتابیس داخلی خالی است.\nهر لینک جدیدی که ذخیره کنید به صورت خودکار اینجا ثبت می‌شود."
        } else {
            "لیست فعلی خالی است.\nلینک‌های قبلی همچنان داخل تب «دیتابیس اصلی» برای جلوگیری از تکرار ذخیره شده‌اند."
        }
        tvEmptyState.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
        recyclerLinks.visibility = if (filtered.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun confirmClearCurrentSection() {
        if (isViewingDatabase) {
            val count = store.getDatabaseLinks().size
            if (count == 0) {
                Toast.makeText(this, "دیتابیس اصلی هم‌اکنون خالی است", Toast.LENGTH_SHORT).show()
                return
            }
            AlertDialog.Builder(this)
                .setTitle("حذف همه لینک‌های دیتابیس اصلی؟")
                .setMessage("تمامی $count لینک آرشیوشده پاک می‌شوند و بعداً اگر دوباره همان لینک‌ها را بگیرید، تکراری تشخیص داده نمی‌شوند.")
                .setPositiveButton("حذف کامل") { _, _ ->
                    val removed = store.clearDatabaseLinks()
                    refreshLinks()
                    Toast.makeText(this, "$removed لینک از دیتابیس اصلی حذف شد", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("انصراف", null)
                .show()
        } else {
            val count = store.getLinks().size
            if (count == 0) {
                Toast.makeText(this, "لیست فعلی هم‌اکنون خالی است", Toast.LENGTH_SHORT).show()
                return
            }
            AlertDialog.Builder(this)
                .setTitle("حذف همه لینک‌های فعلی؟")
                .setMessage("$count لینک از لیست امروز پاک می‌شوند، اما همه آن‌ها داخل «دیتابیس اصلی» باقی می‌مانند تا لینک تکراری ذخیره نشود.")
                .setPositiveButton("پاک کردن لیست") { _, _ ->
                    val cleared = store.clearAllLinks()
                    refreshLinks()
                    Toast.makeText(this, "$cleared لینک پاک و در دیتابیس حفظ شد", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("انصراف", null)
                .show()
        }
    }

    private fun showSetMaxCodeDialog() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(store.getMaxCode().toString())
            hint = "مثلاً 20 یا 50"
            setPadding(40, 28, 40, 28)
        }
        AlertDialog.Builder(this)
            .setTitle("تنظیم حداکثر کد (پیش‌فرض ۲۰)")
            .setMessage("می‌توانید تا عدد ۵۰۰ افزایش دهید.")
            .setView(input)
            .setPositiveButton("ذخیره") { _, _ ->
                val num = input.text.toString().toIntOrNull()
                if (num != null && num in 1..500) {
                    store.setMaxCode(num)
                    refreshAll()
                    Toast.makeText(this, "کدها تا عدد $num تنظیم شد", Toast.LENGTH_SHORT).show()
                }
            }
            .setNeutralButton("+5 سریع") { _, _ ->
                val next = (store.getMaxCode() + 5).coerceAtMost(500)
                store.setMaxCode(next)
                refreshAll()
            }
            .setNegativeButton("انصراف", null)
            .show()
    }

    private fun showManageCategoriesDialog() {
        val categories = store.getCategories()
        val names = categories.map { it.name }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("مدیریت دسته‌بندی‌ها")
            .setItems(names) { _, which ->
                val selected = categories[which]
                showCategoryActionsDialog(selected)
            }
            .setPositiveButton("دسته جدید") { _, _ ->
                showAddCategoryDialog()
            }
            .setNegativeButton("بستن", null)
            .show()
    }

    private fun showAddCategoryDialog() {
        val input = EditText(this).apply {
            hint = "نام دسته‌بندی جدید"
            setPadding(40, 28, 40, 28)
        }
        AlertDialog.Builder(this)
            .setTitle("افزودن دسته‌بندی")
            .setView(input)
            .setPositiveButton("ذخیره") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    store.addCategory(name)
                    refreshAll()
                }
            }
            .setNegativeButton("انصراف", null)
            .show()
    }

    private fun showCategoryActionsDialog(cat: LinkCategory) {
        val actions = if (cat.id == LinkTagStore.DEFAULT_CATEGORY_ID) {
            arrayOf("تغییر نام")
        } else {
            arrayOf("تغییر نام", "حذف دسته")
        }
        AlertDialog.Builder(this)
            .setTitle(cat.name)
            .setItems(actions) { _, index ->
                if (index == 0) {
                    val input = EditText(this).apply {
                        setText(cat.name)
                        setPadding(40, 28, 40, 28)
                    }
                    AlertDialog.Builder(this)
                        .setTitle("تغییر نام دسته")
                        .setView(input)
                        .setPositiveButton("ذخیره") { _, _ ->
                            val newName = input.text.toString().trim()
                            if (newName.isNotEmpty()) {
                                store.renameCategory(cat.id, newName)
                                refreshAll()
                            }
                        }
                        .setNegativeButton("انصراف", null)
                        .show()
                } else {
                    store.deleteCategory(cat.id)
                    if (activeCategoryFilterId == cat.id) activeCategoryFilterId = null
                    refreshAll()
                }
            }
            .setNegativeButton("بستن", null)
            .show()
    }

    private fun showEditLinkDialog(item: SavedLink) {
        val categories = store.getCategories()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }

        val codeInput = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(item.code.toString())
            hint = "کد (مثلاً 12)"
        }
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                categories.map { it.name }
            )
            setSelection(categories.indexOfFirst { it.id == item.categoryId }.coerceAtLeast(0))
        }

        container.addView(TextView(this).apply { text = "کد عددی:" })
        container.addView(codeInput)
        container.addView(TextView(this).apply {
            text = "دسته‌بندی:"
            setPadding(0, 24, 0, 0)
        })
        container.addView(spinner)

        AlertDialog.Builder(this)
            .setTitle("ویرایش لینک")
            .setMessage(item.cleanUrl)
            .setView(container)
            .setPositiveButton("ذخیره") { _, _ ->
                val newCode = codeInput.text.toString().toIntOrNull()?.coerceIn(1, 500) ?: item.code
                val newCatId = categories.getOrNull(spinner.selectedItemPosition)?.id ?: item.categoryId
                store.updateLink(item.id, newCode, newCatId, inDatabase = isViewingDatabase)
                refreshAll()
            }
            .setNegativeButton("انصراف", null)
            .show()
    }

    private fun copyText(text: String, toastMessage: String) {
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("LinkTag_Out", text))
        Toast.makeText(this, toastMessage, Toast.LENGTH_SHORT).show()
    }
}
