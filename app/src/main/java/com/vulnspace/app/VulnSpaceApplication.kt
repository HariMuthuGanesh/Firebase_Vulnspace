package com.vulnspace.app

import android.app.Application
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.InferenceMode
import com.google.firebase.ai.OnDeviceConfig
import com.google.firebase.ai.OnDeviceModelStatus
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class VulnSpaceApplication : Application() {
    @OptIn(PublicPreviewAPI::class)
    override fun onCreate() {
        super.onCreate()
        if (FirebaseApp.initializeApp(this) == null) return
        FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
            if (BuildConfig.DEBUG) DebugAppCheckProviderFactory.getInstance()
            else PlayIntegrityAppCheckProviderFactory.getInstance()
        )
        if (BuildConfig.DEBUG) {
            try {
                val app = FirebaseApp.getInstance()
                val prefsName = "com.google.firebase.appcheck.debug.store.${app.persistenceKey}"
                val prefs = getSharedPreferences(prefsName, android.content.Context.MODE_PRIVATE)
                val hasStoredSecret = !prefs.getString("com.google.firebase.appcheck.debug.DEBUG_SECRET", null).isNullOrBlank()
                val resourceTokenId = resources.getIdentifier("firebase_app_check_debug_token", "string", packageName)
                val hasResourceSecret = resourceTokenId != 0 && getString(resourceTokenId).isNotBlank()
                android.util.Log.i(
                    "VulnSpaceAI",
                    "[APP_CHECK] Debug App Check installed. HasResourceSecret=$hasResourceSecret, HasStoredSecret=$hasStoredSecret"
                )
                FirebaseAppCheck.getInstance().getAppCheckToken(false).addOnCompleteListener { task ->
                    if (task.isSuccessful) {
                        android.util.Log.i("VulnSpaceAI", "[APP_CHECK] Debug App Check token exchange SUCCESSFUL.")
                    } else {
                        val ex = task.exception
                        android.util.Log.e(
                            "VulnSpaceAI",
                            "[APP_CHECK] Debug App Check token exchange FAILED (${ex?.javaClass?.simpleName}: ${ex?.message}). " +
                                "Register the device debug token (see DebugAppCheckProvider in Logcat) in Firebase Console -> App Check -> Apps -> com.vulnspace.app.",
                            ex
                        )
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("VulnSpaceAI", "[APP_CHECK] Diagnostic error (${e.javaClass.simpleName}): ${e.message}")
            }
        }
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val extension = Firebase.ai(backend = GenerativeBackend.googleAI())
                    .generativeModel(
                        modelName = BuildConfig.AI_CLOUD_MODEL,
                        onDeviceConfig = OnDeviceConfig(mode = InferenceMode.PREFER_ON_DEVICE)
                    )
                    .onDeviceExtension
                if (extension?.checkStatus() == OnDeviceModelStatus.DOWNLOADABLE) {
                    extension.download().collect {}
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Local model preparation is optional. The SDK can still use cloud inference.
            }
        }
    }
}
