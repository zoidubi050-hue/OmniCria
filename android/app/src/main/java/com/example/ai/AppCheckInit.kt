package com.example.ai

import android.content.Context
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

private const val TAG = "AppCheckInit"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"

private val appCheckProviderInstalled = AtomicBoolean(false)

/**
 * Install the production reCAPTCHA Enterprise attestation provider for every build type.
 *
 * Debug builds intentionally do not use DebugAppCheckProviderFactory: debug tokens require
 * manual allow-list registration in Firebase and are unsafe to distribute inside APKs.
 * The same registered Android reCAPTCHA key is used by both debug and release builds.
 */
fun configureAppCheck(context: Context) {
    if (appCheckProviderInstalled.get()) return

    try {
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }
        check(FirebaseApp.getApps(context).isNotEmpty()) {
            "Firebase não foi inicializado. Verifique google-services.json."
        }

        val resId = context.resources.getIdentifier(
            RECAPTCHA_SITE_KEY_RES,
            "string",
            context.packageName,
        )
        check(resId != 0) {
            "A chave reCAPTCHA Enterprise não foi incluída no APK."
        }

        val siteKey = context.getString(resId).trim()
        check(siteKey.isNotEmpty()) {
            "A chave reCAPTCHA Enterprise está vazia."
        }

        if (appCheckProviderInstalled.compareAndSet(false, true)) {
            try {
                FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                    RecaptchaAppCheckProviderFactory.getInstance(siteKey),
                )
                Log.i(TAG, "Firebase App Check configured with reCAPTCHA Enterprise (all build types).")
            } catch (error: Exception) {
                appCheckProviderInstalled.set(false)
                throw error
            }
        }
    } catch (error: Exception) {
        Log.e(TAG, "Firebase App Check configuration failed. Check the Firebase app registration and reCAPTCHA key.", error)
    }
}

suspend fun refreshAppCheckToken(forceRefresh: Boolean = true): Boolean {
    return withTimeoutOrNull(8_000L) {
        suspendCancellableCoroutine { cont ->
            runCatching {
                FirebaseAppCheck.getInstance()
                    .getAppCheckToken(forceRefresh)
                    .addOnSuccessListener { result ->
                        val ok = !result?.token.isNullOrBlank()
                        Log.d(TAG, "App Check token refresh completed (ok=$ok).")
                        if (cont.isActive) cont.resume(ok)
                    }
                    .addOnFailureListener { error ->
                        Log.w(TAG, "App Check token refresh failed: ${error.message}", error)
                        if (cont.isActive) cont.resume(false)
                    }
            }.onFailure { error ->
                Log.w(TAG, "Unable to request App Check token refresh", error)
                if (cont.isActive) cont.resume(false)
            }
        }
    } ?: false
}
