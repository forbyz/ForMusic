package com.zukatune.app.data.auth

import com.zukatune.app.model.AccountInfo

data class AuthSession(
    val cookie: String,
    val dataSyncId: String? = null,
    val visitorData: String? = null,
    val account: AccountInfo? = null
) {
    val isLoggedIn: Boolean
        get() = SapisidAuth.hasValidAuthCookies(cookie)
}
