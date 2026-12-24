package dev.garminhealthsync

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.garminhealthsync.ui.FlexokiTheme
import dev.garminhealthsync.ui.SyncScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        setContent {
            FlexokiTheme {
                SyncScreen(
                    privacyOnly = intent.action == "androidx.health.ACTION_SHOW_PERMISSIONS_RATIONALE" ||
                        intent.action == "android.intent.action.VIEW_PERMISSION_USAGE",
                )
            }
        }
    }
}
