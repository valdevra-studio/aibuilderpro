package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.common.StudioSettings
import com.example.core.security.configureAppCheck
import com.example.ui.StudioNavHost
import com.example.ui.theme.AppBuilderTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure Firebase App Check with launch intent before UI or ViewModels
        configureAppCheck(this, intent)

        enableEdgeToEdge()

        val container = (application as AppBuilderApplication).container

        setContent {
            val settings by container.settingsPreferences.settings.collectAsStateWithLifecycle(
                initialValue = StudioSettings()
            )
            AppBuilderTheme(themePreference = settings.themePreference) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    StudioNavHost(container = container)
                }
            }
        }
    }
}
