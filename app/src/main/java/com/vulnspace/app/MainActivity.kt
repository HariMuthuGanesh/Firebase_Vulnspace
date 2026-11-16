package com.vulnspace.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.vulnspace.app.data.supabase.SupabaseApi
import com.vulnspace.app.notifications.PushNotifications
import com.vulnspace.app.presentation.navigation.VulnSpaceNavGraph
import com.vulnspace.app.ui.theme.AppBackground
import com.vulnspace.app.ui.theme.VulnSpaceTheme
import io.github.jan.supabase.auth.handleDeeplinks

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!SupabaseApi.configured) {
            setContent {
                VulnSpaceTheme {
                    Surface(modifier = Modifier.fillMaxSize().safeDrawingPadding(), color = AppBackground) {
                        androidx.compose.foundation.layout.Box(contentAlignment = androidx.compose.ui.Alignment.Center) {
                            androidx.compose.material3.Text("App setup is incomplete")
                        }
                    }
                }
            }
            return
        }
        PushNotifications.channel(this)
        if (SupabaseApi.configured) SupabaseApi.client.handleDeeplinks(intent)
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
        if (SupabaseApi.configured) SupabaseApi.client.handleDeeplinks(intent)
        PushNotifications.open(intent)
    }
}
