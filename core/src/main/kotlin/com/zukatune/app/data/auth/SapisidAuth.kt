package com.zukatune.app.data.auth

import java.security.MessageDigest

/**
 * Pure-Kotlin YouTube Music WEB_REMIX SAPISIDHASH authentication helper.
 * Extracts SAPISID / __Secure-3PAPISID from cookie strings and computes the
 * `Authorization: SAPISIDHASH <epoch>_<sha1>` header.
 */
object SapisidAuth {

    const val YTM_ORIGIN = "https://music.youtube.com"

    fun parseCookies(rawCookie: String): Map<String, String> {
        if (rawCookie.isBlank()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (part in rawCookie.split(';')) {
            val idx = part.indexOf('=')
            if (idx <= 0) continue
            val key = part.substring(0, idx).trim()
            val value = part.substring(idx + 1).trim()
            if (key.isNotEmpty() && value.isNotEmpty()) {
                result[key] = value
            }
        }
        return result
    }

    fun extractSapisid(rawCookie: String): String? {
        val map = parseCookies(rawCookie)
        return map["SAPISID"]
            ?: map["__Secure-3PAPISID"]
            ?: map["__Secure-1PAPISID"]
    }

    fun hasValidAuthCookies(rawCookie: String): Boolean {
        return !extractSapisid(rawCookie).isNullOrBlank()
    }

    fun buildAuthorizationHeader(
        rawCookie: String,
        origin: String = YTM_ORIGIN,
        timestampSec: Long = System.currentTimeMillis() / 1000L
    ): String? {
        val map = parseCookies(rawCookie)
        val primary = map["SAPISID"]
            ?: map["__Secure-3PAPISID"]
            ?: map["__Secure-1PAPISID"]
            ?: return null

        val parts = ArrayList<String>(3)
        parts.add("SAPISIDHASH ${timestampSec}_${sha1Hex("$timestampSec $primary $origin")}")
        map["__Secure-1PAPISID"]?.takeIf { it.isNotBlank() }?.let { p1 ->
            parts.add("SAPISID1PHASH ${timestampSec}_${sha1Hex("$timestampSec $p1 $origin")}")
        }
        map["__Secure-3PAPISID"]?.takeIf { it.isNotBlank() }?.let { p3 ->
            parts.add("SAPISID3PHASH ${timestampSec}_${sha1Hex("$timestampSec $p3 $origin")}")
        }
        return parts.joinToString(" ")
    }

    /**
     * YouTube `DATASYNC_ID` is `<gaiaId>||` (empty RHS) for personal Google accounts and
     * `<brandPageId>||<ownerGaiaId>` for Brand Accounts. Sending personal `<gaiaId>` in
     * `X-Goog-PageId` / `onBehalfOfUser` triggers HTTP 401 from InnerTube.
     */
    fun normalizeDelegatedDataSyncId(raw: String?): String? {
        val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() && it != "null" } ?: return null
        val sepIdx = trimmed.indexOf("||")
        if (sepIdx >= 0) {
            val left = trimmed.substring(0, sepIdx).trim()
            val right = trimmed.substring(sepIdx + 2).trim()
            return if (left.isNotEmpty() && right.isNotEmpty()) left else null
        }
        return trimmed
    }

    fun sha1Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(input.toByteArray(Charsets.UTF_8))
        val chars = CharArray(digest.size * 2)
        val hex = "0123456789abcdef"
        for (i in digest.indices) {
            val v = digest[i].toInt() and 0xFF
            chars[i * 2] = hex[v ushr 4]
            chars[i * 2 + 1] = hex[v and 0x0F]
        }
        return String(chars)
    }
}
