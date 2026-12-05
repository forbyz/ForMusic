package com.zukatune.desktop

import com.zukatune.app.data.auth.AuthSession
import com.zukatune.app.data.auth.SapisidAuth
import com.zukatune.app.data.network.NetworkClient
import com.zukatune.app.model.AccountInfo
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString

class DesktopAccountStore(
    private val db: DesktopDatabase
) {
    @Serializable
    private data class StoredAuth(
        val cookie: String,
        val dataSyncId: String? = null,
        val visitorData: String? = null,
        val account: AccountInfoDto? = null
    )

    @Volatile
    private var cachedSession: AuthSession? = loadFromDb()

    val isLoggedIn: Boolean
        get() = cachedSession?.isLoggedIn == true

    fun currentSession(): AuthSession? = cachedSession?.takeIf { it.isLoggedIn }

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
        val effectiveAccount = account ?: cachedSession?.account
        val next = AuthSession(
            cookie = trimmed,
            dataSyncId = cleanDataSync,
            visitorData = cleanVisitor,
            account = effectiveAccount
        )
        persist(next)
        cachedSession = next
        return true
    }

    fun updateAccountInfo(account: AccountInfo) {
        val current = cachedSession ?: return
        val next = current.copy(account = account)
        persist(next)
        cachedSession = next
    }

    fun clearDataSyncId() {
        val current = cachedSession ?: return
        if (current.dataSyncId == null) return
        val next = current.copy(dataSyncId = null)
        persist(next)
        cachedSession = next
    }

    fun logout() {
        db.deleteSetting(KEY_AUTH_SESSION)
        cachedSession = null
    }

    private fun persist(session: AuthSession) {
        val payload = StoredAuth(
            cookie = session.cookie,
            dataSyncId = session.dataSyncId,
            visitorData = session.visitorData,
            account = session.account?.let(AccountInfoDto::from)
        )
        val rawJson = NetworkClient.json.encodeToString(payload)
        db.setSetting(KEY_AUTH_SESSION, DesktopSecretCrypto.encrypt(rawJson))
    }

    private fun loadFromDb(): AuthSession? {
        val raw = db.getSetting(KEY_AUTH_SESSION) ?: return null
        val wasEncrypted = DesktopSecretCrypto.isEncrypted(raw)
        val jsonText = if (wasEncrypted) {
            DesktopSecretCrypto.decrypt(raw) ?: return null
        } else {
            raw
        }
        val session = runCatching {
            val stored = NetworkClient.json.decodeFromString<StoredAuth>(jsonText)
            if (!SapisidAuth.hasValidAuthCookies(stored.cookie)) return null
            AuthSession(
                cookie = stored.cookie,
                dataSyncId = SapisidAuth.normalizeDelegatedDataSyncId(stored.dataSyncId),
                visitorData = stored.visitorData,
                account = stored.account?.toModel()
            )
        }.getOrNull() ?: return null

        if (!wasEncrypted && DesktopSecretCrypto.isWindows()) {
            runCatching { persist(session) }
        }
        return session
    }

    companion object {
        private const val KEY_AUTH_SESSION = "auth_session_json"
    }
}
