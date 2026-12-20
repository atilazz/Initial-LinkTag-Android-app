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
        private const val KEY_DB_LINKS = "db_links_json"
        private const val KEY_DB_MIGRATED = "db_migrated_v13"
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

    init {
        migrateActiveLinksToDatabaseIfNeeded()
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
        // Reassign links from deleted category to general in both active list and database
        val links = getLinks().map {
            if (it.categoryId == id) it.copy(categoryId = DEFAULT_CATEGORY_ID) else it
        }
        saveLinks(links)
        val dbLinks = getDatabaseLinks().map {
            if (it.categoryId == id) it.copy(categoryId = DEFAULT_CATEGORY_ID) else it
        }
        saveDatabaseLinks(dbLinks)
        if (getLastCategoryId() == id) {
            setLastCategoryId(DEFAULT_CATEGORY_ID)
        }
        if (getAutoCategoryId() == id) {
            setAutoCategoryId(DEFAULT_CATEGORY_ID)
        }
        return true
    }

    private fun migrateActiveLinksToDatabaseIfNeeded() {
        if (prefs.getBoolean(KEY_DB_MIGRATED, false)) return
        val active = loadLinksByKey(KEY_LINKS)
        if (active.isNotEmpty()) {
            val db = loadLinksByKey(KEY_DB_LINKS)
            mergeIntoList(db, active)
            saveLinksByKey(KEY_DB_LINKS, db)
        }
        prefs.edit().putBoolean(KEY_DB_MIGRATED, true).apply()
    }

    private fun loadLinksByKey(key: String): MutableList<SavedLink> {
        val raw = prefs.getString(key, null) ?: return mutableListOf()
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

    private fun saveLinksByKey(key: String, links: List<SavedLink>) {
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
        prefs.edit().putString(key, arr.toString()).apply()
    }

    fun getLinks(): MutableList<SavedLink> = loadLinksByKey(KEY_LINKS)

    private fun saveLinks(links: List<SavedLink>) = saveLinksByKey(KEY_LINKS, links)

    fun getDatabaseLinks(): MutableList<SavedLink> = loadLinksByKey(KEY_DB_LINKS)

    private fun saveDatabaseLinks(links: List<SavedLink>) = saveLinksByKey(KEY_DB_LINKS, links)

    private fun mergeIntoList(target: MutableList<SavedLink>, incoming: List<SavedLink>): Int {
        val existingKeys = target.map { normalizeForDedup(it.cleanUrl) }.filter { it.isNotBlank() }.toHashSet()
        var added = 0
        for (item in incoming) {
            val key = normalizeForDedup(item.cleanUrl)
            if (key.isNotBlank() && existingKeys.add(key)) {
                target.add(0, item)
                added++
            }
        }
        return added
    }

    enum class DuplicateSource {
        ACTIVE,
        DATABASE
    }

    data class SaveResult(
        val link: SavedLink,
        val isDuplicate: Boolean,
        val source: DuplicateSource? = null
    )

    fun normalizeForDedup(url: String): String {
        val cleaned = UrlFormatter.cleanUrl(url.trim(), stripProtocolAndWww = true)
        val withoutFragment = cleaned.substringBefore('#')
        return withoutFragment.trim().lowercase().trimEnd('/')
    }

    fun findDuplicateMatch(cleanUrl: String): Pair<SavedLink, DuplicateSource>? {
        val key = normalizeForDedup(cleanUrl)
        if (key.isBlank()) return null
        val inActive = getLinks().firstOrNull { normalizeForDedup(it.cleanUrl) == key }
        if (inActive != null) return inActive to DuplicateSource.ACTIVE
        val inDb = getDatabaseLinks().firstOrNull { normalizeForDedup(it.cleanUrl) == key }
        if (inDb != null) return inDb to DuplicateSource.DATABASE
        return null
    }

    fun findDuplicate(cleanUrl: String): SavedLink? = findDuplicateMatch(cleanUrl)?.first

    fun hasDuplicateUrl(cleanUrl: String): Boolean = findDuplicateMatch(cleanUrl) != null

    fun addLinkIfNew(rawUrl: String, cleanUrl: String, code: Int, categoryId: String): SaveResult {
        val existingMatch = findDuplicateMatch(cleanUrl)
        if (existingMatch != null) {
            return SaveResult(
                link = existingMatch.first,
                isDuplicate = true,
                source = existingMatch.second
            )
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
        // Add to active list
        val activeLinks = getLinks()
        activeLinks.add(0, item)
        saveLinks(activeLinks)

        // Immediately record in the permanent internal database as well
        val dbLinks = getDatabaseLinks()
        dbLinks.add(0, item)
        saveDatabaseLinks(dbLinks)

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

    fun removeDuplicates(fromDatabase: Boolean = false): Int {
        val current = if (fromDatabase) getDatabaseLinks() else getLinks()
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
            if (fromDatabase) {
                saveDatabaseLinks(unique)
            } else {
                // Ensure unique items stay recorded in internal database
                val db = getDatabaseLinks()
                if (mergeIntoList(db, unique) > 0) saveDatabaseLinks(db)
                saveLinks(unique)
            }
        }
        return removed
    }

    fun updateLink(id: String, newCode: Int, newCategoryId: String, inDatabase: Boolean = false) {
        if (inDatabase) {
            val dbLinks = getDatabaseLinks()
            val target = dbLinks.firstOrNull { it.id == id }
            val updatedDb = dbLinks.map {
                if (it.id == id) it.copy(code = newCode, categoryId = newCategoryId) else it
            }
            saveDatabaseLinks(updatedDb)
            if (target != null) {
                val key = normalizeForDedup(target.cleanUrl)
                val updatedActive = getLinks().map {
                    if (normalizeForDedup(it.cleanUrl) == key) it.copy(code = newCode, categoryId = newCategoryId) else it
                }
                saveLinks(updatedActive)
            }
        } else {
            val activeLinks = getLinks()
            val target = activeLinks.firstOrNull { it.id == id }
            val updatedActive = activeLinks.map {
                if (it.id == id) it.copy(code = newCode, categoryId = newCategoryId) else it
            }
            saveLinks(updatedActive)
            if (target != null) {
                val key = normalizeForDedup(target.cleanUrl)
                val updatedDb = getDatabaseLinks().map {
                    if (normalizeForDedup(it.cleanUrl) == key) it.copy(code = newCode, categoryId = newCategoryId) else it
                }
                saveDatabaseLinks(updatedDb)
            }
        }
        if (newCode > getMaxCode()) {
            setMaxCode(newCode)
        }
    }

    /**
     * Deletes from the active list ONLY; ensures the item stays inside the internal database
     * so future captures still detect it as duplicate.
     */
    fun deleteLink(id: String) {
        val current = getLinks()
        val removed = current.firstOrNull { it.id == id }
        if (removed != null) {
            val db = getDatabaseLinks()
            if (mergeIntoList(db, listOf(removed)) > 0) {
                saveDatabaseLinks(db)
            }
        }
        saveLinks(current.filterNot { it.id == id })
    }

    /**
     * Deletes permanently from the internal database (future captures will be treated as new).
     */
    fun deleteDatabaseLink(id: String) {
        saveDatabaseLinks(getDatabaseLinks().filterNot { it.id == id })
    }

    /**
     * Clears the active list after archiving every link into the permanent internal database.
     */
    fun clearAllLinks(): Int {
        val current = getLinks()
        if (current.isEmpty()) return 0
        val db = getDatabaseLinks()
        mergeIntoList(db, current)
        saveDatabaseLinks(db)
        saveLinks(emptyList())
        return current.size
    }

    /**
     * Clears the entire internal database permanently.
     */
    fun clearDatabaseLinks(): Int {
        val count = getDatabaseLinks().size
        saveDatabaseLinks(emptyList())
        return count
    }

    fun buildGroupedExportText(categoryFilterId: String? = null, fromDatabase: Boolean = false): String {
        val categories = getCategories()
        val sourceList = if (fromDatabase) getDatabaseLinks() else getLinks()
        val links = sourceList.let { all ->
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
