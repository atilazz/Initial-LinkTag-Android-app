package com.linktag.app

enum class PlatformType(val labelFa: String) {
    INSTAGRAM("اینستاگرام"),
    TWITTER("ایکس (توییتر)"),
    YOUTUBE("یوتیوب"),
    OTHER("سایر")
}

data class LinkCategory(
    val id: String,
    val name: String
)

data class SavedLink(
    val id: String,
    val rawUrl: String,
    val cleanUrl: String,
    val code: Int,
    val categoryId: String,
    val platform: PlatformType,
    val createdAt: Long
) {
    fun formattedOutput(): String = "$cleanUrl $code"
}
