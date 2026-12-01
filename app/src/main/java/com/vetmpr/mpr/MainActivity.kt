package com.vetmpr.mpr

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vetmpr.mpr.data.GeminiApiKeyStore
import com.vetmpr.mpr.data.RegisterAiExtractor
import com.vetmpr.mpr.ui.screens.VetMprHomeScreen
import com.vetmpr.mpr.ui.theme.VetMprTheme
import com.vetmpr.mpr.viewmodel.VetMprViewModel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            VetMprTheme {
                VetMprRootApp()
            }
        }
    }
}

@Composable
private fun VetMprRootApp() {
    val appContext = LocalContext.current.applicationContext
    val viewModel: VetMprViewModel = viewModel(
        factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
                return VetMprViewModel(
                    appContext = appContext,
                    aiExtractor = RegisterAiExtractor(
                        apiKeyProvider = { GeminiApiKeyStore.get(appContext) }
                    )
                ) as T
            }
        }
    )
    VetMprHomeScreen(viewModel = viewModel)
}
