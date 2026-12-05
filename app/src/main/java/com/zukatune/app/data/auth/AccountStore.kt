package com.zukatune.app.data.auth

import android.content.Context
import com.zukatune.app.model.AccountInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * Local credential store kept in a dedicated SharedPreferences file (`zukatune_auth`)
 * encrypted with Android Keystore AES-GCM and excluded from Android cloud/device backup rules.
 */
class AccountStore(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    private val _session = MutableStateFlow(readStoredSession())
    val session: StateFlow<AuthSession?> = _session.asStateFlow()

    val isLoggedIn: Boolean
        get() = _session.value?.isLoggedIn == true

    fun currentSession(): AuthSession? = _session.value?.takeIf { it.isLoggedIn }

    fun saveLogin(
        cookie: String,
        dataSyncId: String? = null,
        visitorData: String? = null,
        account: AccountInfo? = null
    ): Boolean {
        val trimmed = cookie.trim()
        if (!SapisidAuth.hasValidAuthCookies(trimmed)) return false

        val cleanDataSync = SapisidAuth.normalizeDelegatedDataSyncId(dataSyncId)
        val cleanVisitor = visitorData?.trim()?.takeIf { it.isNotBlank() }

        prefs.edit()
            .putString(KEY_COOKIE, AndroidAuthCrypto.encrypt(trimmed) ?: trimmed)
            .putString(KEY_DATA_SYNC_ID, cleanDataSync?.let { AndroidAuthCrypto.encrypt(it) ?: it })
            .putString(KEY_VISITOR_DATA, cleanVisitor?.let { AndroidAuthCrypto.encrypt(it) ?: it })
            .apply {
                if (account != null) {
                    putString(KEY_NAME, account.name)
                    putString(KEY_EMAIL, account.email)
                    putString(KEY_HANDLE, account.handle)
                    putString(KEY_AVATAR, account.avatarUrl)
                }
            }
            .apply()

        _session.value = AuthSession(
            cookie = trimmed,
            dataSyncId = cleanDataSync,
            visitorData = cleanVisitor,
            account = account ?: _session.value?.account
        )
        return true
    }

    fun updateAccountInfo(account: AccountInfo) {
        val current = _session.value ?: return
        prefs.edit()
            .putString(KEY_NAME, account.name)
            .putString(KEY_EMAIL, account.email)
            .putString(KEY_HANDLE, account.handle)
            .putString(KEY_AVATAR, account.avatarUrl)
            .apply()
        _session.value = current.copy(account = account)
    }

    fun clearDataSyncId() {
        val current = _session.value ?: return
        if (current.dataSyncId == null) return
        prefs.edit().remove(KEY_DATA_SYNC_ID).apply()
        _session.value = current.copy(dataSyncId = null)
    }

    fun logout() {
        prefs.edit().clear().apply()
        _session.value = null
        clearWebViewDataDirs()
    }

    private fun clearWebViewDataDirs() {
        Thread({
            val dataDir = runCatching { appContext.dataDir }.getOrNull() ?: return@Thread
            for (dirName in listOf("app_webview", "app_webview_login")) {
                runCatching {
                    val dir = File(dataDir, dirName)
                    if (dir.exists()) dir.deleteRecursively()
                }
            }
        }, "ZukaTune-WebViewCleanup").apply {
            isDaemon = true
            start()
        }
    }

    private fun readStoredSession(): AuthSession? {
        val rawCookie = prefs.getString(KEY_COOKIE, null)?.trim() ?: return null
        var needsMigration = false
        val cookie = if (AndroidAuthCrypto.isEncrypted(rawCookie)) {
            AndroidAuthCrypto.decrypt(rawCookie)?.trim() ?: return null
        } else {
            needsMigration = true
            rawCookie
        }
        if (!SapisidAuth.hasValidAuthCookies(cookie)) return null

        val (rawDataSync, dsPlain) = readDecryptedField(KEY_DATA_SYNC_ID)
        val (rawVisitor, vdPlain) = readDecryptedField(KEY_VISITOR_DATA)
        if (dsPlain || vdPlain) needsMigration = true

        val cleanDataSync = SapisidAuth.normalizeDelegatedDataSyncId(rawDataSync)
        val cleanVisitor = rawVisitor?.trim()?.takeIf { it.isNotBlank() }

        if (needsMigration) {
            val encCookie = AndroidAuthCrypto.encrypt(cookie)
            if (encCookie != null) {
                prefs.edit()
                    .putString(KEY_COOKIE, encCookie)
                    .putString(KEY_DATA_SYNC_ID, cleanDataSync?.let { AndroidAuthCrypto.encrypt(it) ?: it })
                    .putString(KEY_VISITOR_DATA, cleanVisitor?.let { AndroidAuthCrypto.encrypt(it) ?: it })
                    .apply()
            }
        }

        val name = prefs.getString(KEY_NAME, null)
        val account = if (!name.isNullOrBlank()) {
            AccountInfo(
                name = name,
                email = prefs.getString(KEY_EMAIL, "").orEmpty(),
                handle = prefs.getString(KEY_HANDLE, "").orEmpty(),
                avatarUrl = prefs.getString(KEY_AVATAR, "").orEmpty()
            )
        } else {
            null
        }
        return AuthSession(
            cookie = cookie,
            dataSyncId = cleanDataSync,
            visitorData = cleanVisitor,
            account = account
        )
    }

    private fun readDecryptedField(key: String): Pair<String?, Boolean> {
        val raw = prefs.getString(key, null)?.trim()
        if (raw.isNullOrEmpty()) return null to false
        return if (AndroidAuthCrypto.isEncrypted(raw)) {
            AndroidAuthCrypto.decrypt(raw) to false
        } else {
            raw to true
        }
    }

    companion object {
        const val PREFS_NAME = "zukatune_auth"
        private const val KEY_COOKIE = "cookie"
        private const val KEY_DATA_SYNC_ID = "data_sync_id"
        private const val KEY_VISITOR_DATA = "visitor_data"
        private const val KEY_NAME = "account_name"
        private const val KEY_EMAIL = "account_email"
        private const val KEY_HANDLE = "account_handle"
        private const val KEY_AVATAR = "account_avatar"
    }
}
