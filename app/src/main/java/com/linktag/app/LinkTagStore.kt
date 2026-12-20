package com.linktag.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class LinkTagStore(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    companion object {
        private const val PREFS_NAME = "linktag_storage_v1"
        private const val KEY_CATEGORIES = "categories_json"
        private const val KEY_LINKS = "links_json"
        private const val KEY_MAX_CODE = "max_code"
        private const val KEY_LAST_CODE = "last_code"
        private const val KEY_LAST_CATEGORY_ID = "last_category_id"
        private const val KEY_STRIP_PROTOCOL = "strip_protocol"
        private const val KEY_AUTO_SAVE_ENABLED = "auto_save_enabled"
        private const val KEY_AUTO_CODE = "auto_code"
        private const val KEY_AUTO_CATEGORY_ID = "auto_category_id"
        private const val KEY_AUTO_CLOSE_SHEET = "auto_close_sheet"
        private const val KEY_AUTO_UNSAVE = "auto_unsave"
        const val DEFAULT_CATEGORY_ID = "cat_general"
        const val DEFAULT_MAX_CODE = 20
    }

    fun getMaxCode(): Int = prefs.getInt(KEY_MAX_CODE, DEFAULT_MAX_CODE).coerceAtLeast(1)

    fun setMaxCode(value: Int) {
        val clamped = value.coerceIn(1, 500)
        prefs.edit().putInt(KEY_MAX_CODE, clamped).apply()
    }

    fun getLastCode(): Int = prefs.getInt(KEY_LAST_CODE, 1).coerceIn(1, getMaxCode())

    fun setLastCode(code: Int) {
        prefs.edit().putInt(KEY_LAST_CODE, code.coerceAtLeast(1)).apply()
    }

    fun getLastCategoryId(): String =
        prefs.getString(KEY_LAST_CATEGORY_ID, DEFAULT_CATEGORY_ID) ?: DEFAULT_CATEGORY_ID

    fun setLastCategoryId(id: String) {
        prefs.edit().putString(KEY_LAST_CATEGORY_ID, id).apply()
    }

    fun shouldStripProtocol(): Boolean = prefs.getBoolean(KEY_STRIP_PROTOCOL, true)

    fun setStripProtocol(strip: Boolean) {
        prefs.edit().putBoolean(KEY_STRIP_PROTOCOL, strip).apply()
    }

    fun isAutoSaveEnabled(): Boolean = prefs.getBoolean(KEY_AUTO_SAVE_ENABLED, false)

    fun setAutoSaveEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_SAVE_ENABLED, enabled).apply()
    }

    fun getAutoCode(): Int = prefs.getInt(KEY_AUTO_CODE, 1).coerceIn(1, 500)

    fun setAutoCode(code: Int) {
        val clamped = code.coerceIn(1, 500)
        prefs.edit().putInt(KEY_AUTO_CODE, clamped).apply()
        if (clamped > getMaxCode()) {
            setMaxCode(clamped)
        }
    }

    fun getAutoCategoryId(): String =
        prefs.getString(KEY_AUTO_CATEGORY_ID, DEFAULT_CATEGORY_ID) ?: DEFAULT_CATEGORY_ID

    fun setAutoCategoryId(id: String) {
        prefs.edit().putString(KEY_AUTO_CATEGORY_ID, id).apply()
    }

    fun shouldAutoCloseSheet(): Boolean = prefs.getBoolean(KEY_AUTO_CLOSE_SHEET, true)

    fun setAutoCloseSheet(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_CLOSE_SHEET, enabled).apply()
    }

    fun shouldAutoUnsave(): Boolean = prefs.getBoolean(KEY_AUTO_UNSAVE, true)

    fun setAutoUnsave(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_UNSAVE, enabled).apply()
    }

    fun getCategories(): MutableList<LinkCategory> {
        val raw = prefs.getString(KEY_CATEGORIES, null)
        if (raw.isNullOrBlank()) {
            val defaults = mutableListOf(
                LinkCategory(DEFAULT_CATEGORY_ID, "عمومی"),
                LinkCategory("cat_reels", "ریلز"),
                LinkCategory("cat_twitter", "توییتر"),
                LinkCategory("cat_youtube", "یوتیوب"),
                LinkCategory("cat_dm", "دایرکت")
            )
            saveCategories(defaults)
            return defaults
        }

        val list = mutableListOf<LinkCategory>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(LinkCategory(obj.getString("id"), obj.getString("name")))
            }
        } catch (_: Exception) {
            list.add(LinkCategory(DEFAULT_CATEGORY_ID, "عمومی"))
        }
        if (list.isEmpty()) {
            list.add(LinkCategory(DEFAULT_CATEGORY_ID, "عمومی"))
        }
        return list
    }

    private fun saveCategories(categories: List<LinkCategory>) {
        val arr = JSONArray()
        for (cat in categories) {
            arr.put(JSONObject().apply {
                put("id", cat.id)
                put("name", cat.name)
            })
        }
        prefs.edit().putString(KEY_CATEGORIES, arr.toString()).apply()
    }

    fun addCategory(name: String): LinkCategory {
        val cleanName = name.trim()
        val categories = getCategories()
        val existing = categories.firstOrNull { it.name.equals(cleanName, ignoreCase = true) }
        if (existing != null) return existing
        val created = LinkCategory("cat_${UUID.randomUUID().toString().take(8)}", cleanName)
        categories.add(created)
        saveCategories(categories)
        return created
    }

    fun renameCategory(id: String, newName: String) {
        val categories = getCategories().map {
            if (it.id == id) it.copy(name = newName.trim()) else it
        }
        saveCategories(categories)
    }

    fun deleteCategory(id: String): Boolean {
        if (id == DEFAULT_CATEGORY_ID) return false
        val categories = getCategories().filterNot { it.id == id }
        saveCategories(categories)
        // Reassign links from deleted category to general
        val links = getLinks().map {
            if (it.categoryId == id) it.copy(categoryId = DEFAULT_CATEGORY_ID) else it
        }
        saveLinks(links)
        if (getLastCategoryId() == id) {
            setLastCategoryId(DEFAULT_CATEGORY_ID)
        }
        if (getAutoCategoryId() == id) {
            setAutoCategoryId(DEFAULT_CATEGORY_ID)
        }
        return true
    }

    fun getLinks(): MutableList<SavedLink> {
        val raw = prefs.getString(KEY_LINKS, null) ?: return mutableListOf()
        val list = mutableListOf<SavedLink>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val platformName = obj.optString("platform", PlatformType.OTHER.name)
                val platform = try {
                    PlatformType.valueOf(platformName)
                } catch (_: Exception) {
                    PlatformType.OTHER
                }
                list.add(
                    SavedLink(
                        id = obj.getString("id"),
                        rawUrl = obj.getString("rawUrl"),
                        cleanUrl = obj.getString("cleanUrl"),
                        code = obj.getInt("code"),
                        categoryId = obj.getString("categoryId"),
                        platform = platform,
                        createdAt = obj.getLong("createdAt")
                    )
                )
            }
        } catch (_: Exception) {
            return mutableListOf()
        }
        return list.sortedByDescending { it.createdAt }.toMutableList()
    }

    private fun saveLinks(links: List<SavedLink>) {
        val arr = JSONArray()
        for (link in links) {
            arr.put(JSONObject().apply {
                put("id", link.id)
                put("rawUrl", link.rawUrl)
                put("cleanUrl", link.cleanUrl)
                put("code", link.code)
                put("categoryId", link.categoryId)
                put("platform", link.platform.name)
                put("createdAt", link.createdAt)
            })
        }
        prefs.edit().putString(KEY_LINKS, arr.toString()).apply()
    }

    data class SaveResult(
        val link: SavedLink,
        val isDuplicate: Boolean
    )

    fun normalizeForDedup(url: String): String {
        val cleaned = UrlFormatter.cleanUrl(url.trim(), stripProtocolAndWww = true)
        val withoutFragment = cleaned.substringBefore('#')
        return withoutFragment.trim().lowercase().trimEnd('/')
    }

    fun findDuplicate(cleanUrl: String): SavedLink? {
        val key = normalizeForDedup(cleanUrl)
        if (key.isBlank()) return null
        return getLinks().firstOrNull { normalizeForDedup(it.cleanUrl) == key }
    }

    fun hasDuplicateUrl(cleanUrl: String): Boolean = findDuplicate(cleanUrl) != null

    fun addLinkIfNew(rawUrl: String, cleanUrl: String, code: Int, categoryId: String): SaveResult {
        val existing = findDuplicate(cleanUrl)
        if (existing != null) {
            return SaveResult(link = existing, isDuplicate = true)
        }
        val item = SavedLink(
            id = UUID.randomUUID().toString(),
            rawUrl = rawUrl,
            cleanUrl = cleanUrl,
            code = code,
            categoryId = categoryId,
            platform = UrlFormatter.detectPlatform(cleanUrl),
            createdAt = System.currentTimeMillis()
        )
        val links = getLinks()
        links.add(0, item)
        saveLinks(links)
        if (code > getMaxCode()) {
            setMaxCode(code)
        }
        setLastCode(code)
        setLastCategoryId(categoryId)
        return SaveResult(link = item, isDuplicate = false)
    }

    fun addLink(rawUrl: String, cleanUrl: String, code: Int, categoryId: String): SavedLink {
        return addLinkIfNew(rawUrl, cleanUrl, code, categoryId).link
    }

    fun removeDuplicates(): Int {
        val current = getLinks()
        val seen = HashSet<String>()
        val unique = mutableListOf<SavedLink>()
        for (item in current) {
            val key = normalizeForDedup(item.cleanUrl)
            if (key.isBlank() || seen.add(key)) {
                unique.add(item)
            }
        }
        val removed = current.size - unique.size
        if (removed > 0) {
            saveLinks(unique)
        }
        return removed
    }

    fun updateLink(id: String, newCode: Int, newCategoryId: String) {
        val links = getLinks().map {
            if (it.id == id) it.copy(code = newCode, categoryId = newCategoryId) else it
        }
        saveLinks(links)
        if (newCode > getMaxCode()) {
            setMaxCode(newCode)
        }
    }

    fun deleteLink(id: String) {
        val links = getLinks().filterNot { it.id == id }
        saveLinks(links)
    }

    fun clearAllLinks() {
        saveLinks(emptyList())
    }

    fun buildGroupedExportText(categoryFilterId: String? = null): String {
        val categories = getCategories()
        val links = getLinks().let { all ->
            if (categoryFilterId == null) all else all.filter { it.categoryId == categoryFilterId }
        }
        if (links.isEmpty()) return ""

        val sb = StringBuilder()
        val grouped = links.groupBy { it.categoryId }
        for (cat in categories) {
            val catLinks = grouped[cat.id] ?: continue
            if (categoryFilterId == null) {
                sb.appendLine("=== ${cat.name} (${catLinks.size}) ===")
            }
            for (item in catLinks) {
                sb.appendLine(item.formattedOutput())
            }
            if (categoryFilterId == null) {
                sb.appendLine()
            }
        }
        return sb.toString().trim()
    }
}
