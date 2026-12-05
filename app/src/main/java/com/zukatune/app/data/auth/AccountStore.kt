package com.zukatune.app.data.auth

import android.content.Context
import com.zukatune.app.model.AccountInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Local credential store kept in a dedicated SharedPreferences file (`zukatune_auth`)
 * explicitly excluded from Android cloud/device backup rules.
 */
class AccountStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(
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
            .putString(KEY_COOKIE, trimmed)
            .putString(KEY_DATA_SYNC_ID, cleanDataSync)
            .putString(KEY_VISITOR_DATA, cleanVisitor)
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
    }

    private fun readStoredSession(): AuthSession? {
        val cookie = prefs.getString(KEY_COOKIE, null)?.trim() ?: return null
        if (!SapisidAuth.hasValidAuthCookies(cookie)) return null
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
            dataSyncId = SapisidAuth.normalizeDelegatedDataSyncId(prefs.getString(KEY_DATA_SYNC_ID, null)),
            visitorData = prefs.getString(KEY_VISITOR_DATA, null),
            account = account
        )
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
