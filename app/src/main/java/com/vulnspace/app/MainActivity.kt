package com.vulnspace.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import com.vulnspace.app.data.supabase.SupabaseApi
import com.vulnspace.app.notifications.PushNotifications
import com.vulnspace.app.presentation.navigation.VulnSpaceNavGraph
import com.vulnspace.app.ui.theme.AppBackground
import com.vulnspace.app.ui.theme.VulnSpaceTheme
import io.github.jan.supabase.gotrue.auth
import io.github.jan.supabase.gotrue.handleDeeplinks

class MainActivity : ComponentActivity() {

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            SupabaseApi.client.auth.currentUserOrNull()?.id?.let { uid ->
                PushNotifications.bind(this, uid)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PushNotifications.channel(this)
        if (Build.VERSION.SDK_INT >= 33) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        SupabaseApi.client.handleDeeplinks(intent)
        PushNotifications.open(intent)

        setContent {
            VulnSpaceTheme {
                Surface(
                    modifier = Modifier.fillMaxSize().safeDrawingPadding(),
                    color = AppBackground
                ) {
                    VulnSpaceNavGraph()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        SupabaseApi.client.handleDeeplinks(intent)
        PushNotifications.open(intent)
    }
}
