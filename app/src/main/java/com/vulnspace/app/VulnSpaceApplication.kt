package com.vulnspace.app

import android.app.Application
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.playintegrity.PlayIntegrityAppCheckProviderFactory

import com.google.firebase.ai.ondevice.FirebaseAIOnDevice
import com.google.firebase.ai.ondevice.OnDeviceModelStatus
import com.google.firebase.ai.type.PublicPreviewAPI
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
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (FirebaseAIOnDevice.checkStatus() == OnDeviceModelStatus.DOWNLOADABLE) {
                    FirebaseAIOnDevice.download().collect {}
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Local model preparation is optional. The SDK can still use cloud inference.
            }
        }
    }
}
