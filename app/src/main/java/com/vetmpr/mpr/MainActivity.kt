package com.vetmpr.mpr

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.vetmpr.mpr.data.AuditCategory
import com.vetmpr.mpr.data.AuditLogStore
import com.vetmpr.mpr.data.RegisterAiExtractor
import com.vetmpr.mpr.security.AppLockManager
import com.vetmpr.mpr.security.GlobalCrashGuard
import com.vetmpr.mpr.ui.components.PinLockScreen
import com.vetmpr.mpr.ui.screens.VetMprHomeScreen
import com.vetmpr.mpr.ui.theme.ThemeMode
import com.vetmpr.mpr.ui.theme.ThemePrefs
import com.vetmpr.mpr.ui.theme.VetMprTheme
import com.vetmpr.mpr.viewmodel.VetMprViewModel

class MainActivity : ComponentActivity() {

    private var lockedState = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        GlobalCrashGuard.install(applicationContext)
        AuditLogStore.log(applicationContext, AuditCategory.SYSTEM, "App started", "v${BuildConfig.VERSION_NAME}")
        if (AppLockManager.isEnabled(applicationContext)) {
            lockedState.value = true
        }
        enableEdgeToEdge()
        setContent {
            val ctx = LocalContext.current
            var themeMode by remember { mutableStateOf(ThemePrefs.load(ctx)) }
            val useDark = when (themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            VetMprTheme(darkTheme = useDark) {
                if (lockedState.value) {
                    PinLockScreen(onUnlocked = { lockedState.value = false })
                } else {
                    VetMprRootApp(
                        themeMode = themeMode,
                        onThemeModeChange = { next ->
                            themeMode = next
                            ThemePrefs.save(ctx, next)
                        }
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (AppLockManager.shouldAutoLockOnResume(applicationContext)) {
            lockedState.value = true
        } else {
            AppLockManager.recordActivity(applicationContext)
        }
    }

    override fun onPause() {
        super.onPause()
        if (!lockedState.value) {
            AppLockManager.recordActivity(applicationContext)
        }
    }
}

@Composable
private fun VetMprRootApp(
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit
) {
    val appContext = LocalContext.current.applicationContext
    val viewModel: VetMprViewModel = viewModel(
        factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
                return VetMprViewModel(
                    appContext = appContext,
                    aiExtractor = RegisterAiExtractor()
                ) as T
            }
        }
    )
    VetMprHomeScreen(
        viewModel = viewModel,
        themeMode = themeMode,
        onThemeModeChange = onThemeModeChange
    )
}
