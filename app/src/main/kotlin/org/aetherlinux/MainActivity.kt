package org.aetherlinux

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import org.aetherlinux.ui.AetherApp
import org.aetherlinux.ui.theme.AetherTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = (application as AetherApplication).container
        setContent {
            AetherTheme {
                AetherApp(container)
            }
        }
    }
}
