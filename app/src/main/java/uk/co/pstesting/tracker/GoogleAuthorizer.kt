package uk.co.pstesting.tracker

import android.accounts.Account
import android.app.PendingIntent
import android.content.Context
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope

const val SHEETS_SCOPE = "https://www.googleapis.com/auth/spreadsheets"

sealed interface GoogleAccess {
    data class Granted(val token: String) : GoogleAccess
    data class Consent(val intent: PendingIntent) : GoogleAccess
    data object MissingPermission : GoogleAccess
}

fun AuthorizationResult.access(): GoogleAccess = when {
    hasResolution() && pendingIntent != null -> GoogleAccess.Consent(requireNotNull(pendingIntent))
    !accessToken.isNullOrBlank() && SHEETS_SCOPE in grantedScopes -> GoogleAccess.Granted(requireNotNull(accessToken))
    else -> GoogleAccess.MissingPermission
}

fun interface GoogleAuthorizer {
    fun authorize(accountName: String, success: (GoogleAccess) -> Unit, failure: () -> Unit)
}

/** Holds only application context. Results are delivered to the retained ViewModel, never an Activity. */
class PlayServicesAuthorizer(context: Context) : GoogleAuthorizer {
    private val client = Identity.getAuthorizationClient(context.applicationContext)
    override fun authorize(accountName: String, success: (GoogleAccess) -> Unit, failure: () -> Unit) {
        val request = AuthorizationRequest.builder().setAccount(Account(accountName, "com.google"))
            .setRequestedScopes(listOf(Scope(SHEETS_SCOPE))).build()
        client.authorize(request).addOnSuccessListener { success(it.access()) }.addOnFailureListener { failure() }
    }
}
