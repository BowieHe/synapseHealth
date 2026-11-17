package dev.garminhealthsync

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import dev.garminhealthsync.ui.SyncScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                SyncScreen(
                    privacyOnly = intent.action == "androidx.health.ACTION_SHOW_PERMISSIONS_RATIONALE" ||
                        intent.action == "android.intent.action.VIEW_PERMISSION_USAGE",
                )
            }
        }
    }
}