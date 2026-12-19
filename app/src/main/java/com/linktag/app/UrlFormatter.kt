package com.linktag.app

import android.net.Uri

object UrlFormatter {

    private val urlRegex = Regex(
        """(https?://[^\s]+|(?:www\.)?(?:instagram\.com|instagr\.am|x\.com|twitter\.com|youtube\.com|youtu\.be)/[^\s]+)""",
        RegexOption.IGNORE_CASE
    )

    private val trackingParams = setOf(
        "igsh", "igshid", "si", "s", "t", "fbclid", "gclid", "feature",
        "ref", "ref_src", "ref_url", "spm", "mbid", "mc_cid", "mc_eid"
    )

    fun extractFirstUrl(rawText: String?): String? {
        if (rawText.isNullOrBlank()) return null
        val match = urlRegex.find(rawText.trim()) ?: return null
        return match.value.trimEnd('.', ',', ';', ')', ']', '"', '\'')
    }

    fun cleanUrl(rawUrl: String, stripProtocolAndWww: Boolean): String {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) return ""

        val withScheme = if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
            trimmed
        } else {
            "https://$trimmed"
        }

        val normalized = try {
            val uri = Uri.parse(withScheme)
            val scheme = uri.scheme?.lowercase() ?: "https"
            val rawHost = uri.host?.lowercase() ?: ""
            val host = if (stripProtocolAndWww) rawHost.removePrefix("www.") else rawHost
            val path = uri.encodedPath?.trimEnd('/') ?: ""

            val keptParams = mutableListOf<Pair<String, String>>()
            val paramNames = uri.queryParameterNames
            for (name in paramNames) {
                val lower = name.lowercase()
                if (lower.startsWith("utm_") || trackingParams.contains(lower)) continue
                val value = uri.getQueryParameter(name) ?: continue
                keptParams.add(name to value)
            }

            val queryString = if (keptParams.isEmpty()) {
                ""
            } else {
                "?" + keptParams.joinToString("&") { (k, v) ->
                    "${Uri.encode(k)}=${Uri.encode(v)}"
                }
            }

            if (stripProtocolAndWww) {
                "$host$path$queryString"
            } else {
                "$scheme://$host$path$queryString"
            }
        } catch (_: Exception) {
            if (stripProtocolAndWww) {
                trimmed
                    .removePrefix("https://")
                    .removePrefix("http://")
                    .removePrefix("www.")
                    .trimEnd('/')
            } else {
                trimmed
            }
        }

        return normalized
    }

    fun detectPlatform(url: String): PlatformType {
        val lower = url.lowercase()
        return when {
            lower.contains("instagram.com") || lower.contains("instagr.am") -> PlatformType.INSTAGRAM
            lower.contains("x.com") || lower.contains("twitter.com") -> PlatformType.TWITTER
            lower.contains("youtube.com") || lower.contains("youtu.be") -> PlatformType.YOUTUBE
            else -> PlatformType.OTHER
        }
    }

    fun formatWithCode(cleanUrl: String, code: Int): String = "$cleanUrl $code"
}
