package com.zukatune.app.data.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SapisidAuthTest {

    @Test
    fun `extracts SAPISID and fallback __Secure-3PAPISID from cookie string`() {
        val cookie = "SID=abc; SAPISID=my_secret_sapisid/123; PREF=tz=Asia.Jakarta"
        assertTrue(SapisidAuth.hasValidAuthCookies(cookie))
        assertEquals("my_secret_sapisid/123", SapisidAuth.extractSapisid(cookie))

        val secureOnly = "HSID=111; __Secure-3PAPISID=secure_val_999"
        assertTrue(SapisidAuth.hasValidAuthCookies(secureOnly))
        assertEquals("secure_val_999", SapisidAuth.extractSapisid(secureOnly))
    }

    @Test
    fun `rejects empty or non-authenticated cookie strings`() {
        assertFalse(SapisidAuth.hasValidAuthCookies(""))
        assertFalse(SapisidAuth.hasValidAuthCookies("PREF=hl=en; YSC=xyz"))
        assertNull(SapisidAuth.buildAuthorizationHeader("PREF=hl=en"))
    }

    @Test
    fun `computes deterministic SAPISIDHASH SHA-1 header`() {
        val cookie = "SAPISID=test_sapisid_value"
        val header = SapisidAuth.buildAuthorizationHeader(
            rawCookie = cookie,
            origin = "https://music.youtube.com",
            timestampSec = 1700000000L
        )
        val expectedHash = SapisidAuth.sha1Hex("1700000000 test_sapisid_value https://music.youtube.com")
        assertEquals("SAPISIDHASH 1700000000_$expectedHash", header)
        assertEquals(40, expectedHash.length)

        val multiCookie = "SAPISID=p_val; __Secure-1PAPISID=p1_val; __Secure-3PAPISID=p3_val"
        val multiHeader = SapisidAuth.buildAuthorizationHeader(multiCookie, timestampSec = 1700000000L)!!
        assertTrue(multiHeader.contains("SAPISIDHASH 1700000000_"))
        assertTrue(multiHeader.contains("SAPISID1PHASH 1700000000_"))
        assertTrue(multiHeader.contains("SAPISID3PHASH 1700000000_"))
    }

    @Test
    fun `normalizes personal vs delegated DATASYNC_ID cleanly`() {
        assertNull(SapisidAuth.normalizeDelegatedDataSyncId("108273645102938475612||"))
        assertNull(SapisidAuth.normalizeDelegatedDataSyncId("null"))
        assertEquals("brand_page_99", SapisidAuth.normalizeDelegatedDataSyncId("brand_page_99||owner_123"))
        assertEquals("delegated_88", SapisidAuth.normalizeDelegatedDataSyncId("delegated_88"))
    }
}
