package com.toonmaker.studio.engine.cloud

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Google sign-in for Drive backup, through Google Play services' authorization API.
 * Asks only for the user's email/name and the Drive "app data" folder (a private folder in the
 * user's own Drive that only this app can see). No server of ours is involved.
 */
class GoogleAccount(private val context: Context) {
    data class Profile(val email: String, val name: String)

    private val prefs = context.getSharedPreferences("cloud", Context.MODE_PRIVATE)
    private val _profile = MutableStateFlow(prefs.getString("email", null)?.let { Profile(it, prefs.getString("name", "") ?: "") })
    val profile: StateFlow<Profile?> = _profile

    /** Outcome of [authorize]: either a token, or a consent screen the activity must show. */
    sealed interface Step {
        data class Token(val accessToken: String) : Step
        data class NeedsConsent(val intent: PendingIntent) : Step
    }

    private fun request() = AuthorizationRequest.builder()
        .setRequestedScopes(listOf(Scope(SCOPE_APPDATA), Scope("email"), Scope("profile")))
        .build()

    suspend fun authorize(activity: Activity? = null): Step = suspendCancellableCoroutine { cont ->
        val client = if (activity != null) Identity.getAuthorizationClient(activity) else Identity.getAuthorizationClient(context)
        client.authorize(request())
            .addOnSuccessListener { r: AuthorizationResult ->
                val pi = r.pendingIntent
                if (r.hasResolution() && pi != null) cont.resume(Step.NeedsConsent(pi))
                else r.accessToken?.let { cont.resume(Step.Token(it)) } ?: cont.resumeWithException(IllegalStateException("Google didn't return access"))
            }
            .addOnFailureListener { cont.resumeWithException(friendly(it)) }
    }

    /** Reads the consent screen's result. */
    fun tokenFrom(data: Intent?): String? =
        runCatching { Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data).accessToken }.getOrNull()

    /** A fresh token without UI, or null if the user must sign in again. */
    suspend fun silentToken(): String? = runCatching { (authorize() as? Step.Token)?.accessToken }.getOrNull()

    suspend fun completeSignIn(token: String): Profile = withContext(Dispatchers.IO) {
        val conn = URL("https://www.googleapis.com/oauth2/v3/userinfo").openConnection() as HttpURLConnection
        conn.setRequestProperty("Authorization", "Bearer $token")
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        val j = JSONObject(body)
        val p = Profile(j.optString("email"), j.optString("name", j.optString("given_name")))
        prefs.edit().putString("email", p.email).putString("name", p.name).apply()
        _profile.value = p
        p
    }

    fun signOut() {
        prefs.edit().remove("email").remove("name").apply()
        _profile.value = null
    }

    private fun friendly(t: Throwable): Exception {
        val m = t.message ?: ""
        return IllegalStateException(when {
            "10:" in m || "DEVELOPER_ERROR" in m -> "Google sign-in isn't set up for this build yet (OAuth client missing)"
            "7:" in m || "NETWORK" in m -> "No internet connection"
            "SERVICE_INVALID" in m || "SERVICE_MISSING" in m || "API_UNAVAILABLE" in m || "17:" in m -> "Google sign-in needs Google Play services on this phone"
            "16:" in m || "12501" in m -> "Sign-in was cancelled"
            else -> "Google sign-in failed: $m"
        }, t)
    }

    companion object {
        const val SCOPE_APPDATA = "https://www.googleapis.com/auth/drive.appdata"
    }
}
