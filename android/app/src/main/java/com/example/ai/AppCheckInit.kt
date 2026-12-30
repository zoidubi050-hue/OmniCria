package com.example.ai

import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.AppCheckProviderFactory
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

private const val TAG = "AppCheckInit"
private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"
private const val DEBUG_FACTORY_CLASS =
    "com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory"

private val appCheckProviderInstalled = AtomicBoolean(false)

/**
 * Initializes App Check before any Firebase AI or ViewModel operation.
 *
 * Debug builds use a per-installation debug token so it can be registered once in Firebase
 * Console. The token is stored only in the app's private preferences and survives APK updates.
 * Release builds keep using the reCAPTCHA Enterprise provider.
 *
 * The debug factory is loaded reflectively because its dependency is debugImplementation-only;
 * this prevents the debug provider from being packaged in release APKs.
 */
fun configureAppCheck(context: Context, intent: Intent?): String? {
    var debugTokenForSetup: String? = null
    try {
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }
        check(FirebaseApp.getApps(context).isNotEmpty()) {
            "Firebase não foi inicializado. Verifique google-services.json."
        }

        if (BuildConfig.DEBUG) {
            val app = FirebaseApp.getInstance()
            val prefs = context.getSharedPreferences(
                "$DEBUG_STORE_PREFIX${app.persistenceKey}",
                Context.MODE_PRIVATE,
            )
            val tokenFromIntent = intent
                ?.getStringExtra(DEBUG_TOKEN_EXTRA)
                ?.trim()
                ?.takeIf { it.isNotBlank() }
            val tokenAlreadyStored = prefs
                .getString(DEBUG_SECRET_KEY, null)
                ?.trim()
                ?.takeIf { it.isNotBlank() }

            // Keep the same token across APK updates. Only a fresh install creates a new one.
            val debugToken = tokenFromIntent ?: tokenAlreadyStored ?: UUID.randomUUID().toString()
            check(prefs.edit().putString(DEBUG_SECRET_KEY, debugToken).commit()) {
                "Não foi possível salvar o token de depuração do App Check."
            }
            debugTokenForSetup = debugToken

            if (appCheckProviderInstalled.compareAndSet(false, true)) {
                try {
                    val factoryClass = Class.forName(DEBUG_FACTORY_CLASS)
                    val factory = factoryClass.getMethod("getInstance").invoke(null)
                        as AppCheckProviderFactory
                    FirebaseAppCheck.getInstance().installAppCheckProviderFactory(factory)
                    Log.i(TAG, "Firebase App Check debug provider initialized.")
                } catch (error: Exception) {
                    appCheckProviderInstalled.set(false)
                    throw error
                }
            }
        } else {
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
                    Log.i(TAG, "Firebase App Check reCAPTCHA provider initialized.")
                } catch (error: Exception) {
                    appCheckProviderInstalled.set(false)
                    throw error
                }
            }
        }
    } catch (error: Exception) {
        Log.e(TAG, "Firebase App Check initialization failed.", error)
    }
    return debugTokenForSetup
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
