package com.abinaavk.songs

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import androidx.browser.customtabs.CustomTabsIntent
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * "Continue with Google" for the app. Google refuses sign-in inside apps' web views, so this opens the phone's
 * browser at the Songs server, which signs in and sends a one-time code back to songs://auth. The code only
 * works together with [verifier], which never leaves this phone (PKCE).
 */
object GoogleSignIn {
    private const val KEY = "google.verifier"

    fun start(context: Context) {
        val graph = context.graph
        val bytes = ByteArray(48).also { SecureRandom().nextBytes(it) }
        val verifier = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        graph.prefs.put(KEY, verifier)
        val challenge = Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val scheme = if (BuildConfig.DEBUG) "songs-debug" else "songs"
        val url = graph.api.url("api/auth/app/start").newBuilder()
            .addQueryParameter("challenge", challenge).addQueryParameter("scheme", scheme).build().toString()
        val uri = Uri.parse(url)
        runCatching { CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, uri) }
            .onFailure { context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /** The verifier for the sign-in in progress (used once). */
    fun takeVerifier(context: Context): String? {
        val g = context.graph
        return g.prefs.get(KEY).also { g.prefs.put(KEY, null) }
    }

    fun errorMessage(code: String?): String = when (code) {
        "google_off" -> "Google sign-in isn't set up yet. Sign in with your email and password."
        "google_denied" -> "Google sign-in was cancelled."
        "registration_closed" -> "Songs isn't taking new accounts right now."
        "invite_required" -> "You need an invite to join. Ask the admin."
        "account_disabled" -> "This account is turned off. Ask the admin."
        "approval_pending" -> "Thanks for signing up. The admin needs to approve your account before your first sign-in. Once it's approved you can sign in any time."
        "expired" -> "The sign-in took too long. Try again."
        else -> "Google sign-in didn't work. Try again, or use your email and password."
    }
}
