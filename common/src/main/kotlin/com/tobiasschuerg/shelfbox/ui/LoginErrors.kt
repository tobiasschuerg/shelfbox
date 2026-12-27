package com.tobiasschuerg.shelfbox.ui

import android.content.res.Resources
import com.tobiasschuerg.shelfbox.AccountActions
import com.tobiasschuerg.shelfbox.LoginResult
import com.tobiasschuerg.shelfbox.common.R

/** What to tell the user about [result], null when nothing went wrong. */
fun loginErrorMessage(resources: Resources, result: LoginResult): String? = when (result) {
    LoginResult.Success, is LoginResult.OpenIdStarted, is LoginResult.Connected -> null
    LoginResult.InvalidUrl -> resources.getString(R.string.login_error_url)
    LoginResult.WrongCredentials -> resources.getString(R.string.login_error_credentials)
    LoginResult.AccessBlocked -> resources.getString(R.string.login_error_access)
    is LoginResult.Unreachable -> resources.getString(R.string.login_error_unreachable, result.reason)
    LoginResult.NoBrowser -> resources.getString(R.string.login_error_no_browser)
    LoginResult.OpenIdUnavailable -> resources.getString(R.string.login_error_openid_unavailable)
    LoginResult.OpenIdRedirectNotAllowed -> resources.getString(R.string.login_error_openid_redirect, AccountActions.OPENID_REDIRECT_URI)
    LoginResult.WatchUnreachable -> resources.getString(R.string.watch_login_failed)
    LoginResult.OpenIdExpired -> resources.getString(R.string.login_error_openid_expired)
}
