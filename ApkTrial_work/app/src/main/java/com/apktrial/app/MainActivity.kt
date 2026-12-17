package com.apktrial.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.apktrial.app.data.ThemeMode
import com.apktrial.app.ui.BgDark
import com.apktrial.app.ui.BgLight
import com.apktrial.app.ui.MainScreen
import com.apktrial.app.ui.MainViewModel

/**
 * ПОЛНОЭКРАННЫЙ IMMERSIVE РЕЖИМ.
 *
 * Статус-бар и навигационная панель полностью скрыты через
 * WindowInsetsControllerCompat с поведением BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE:
 * панели прячутся сразу при старте и при каждом возврате фокуса на Activity,
 * а свайпом от края экрана пользователь может временно их вызвать
 * (стандартное системное поведение), после чего они снова скрываются.
 */
class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    /** Прячет статус-бар и навигацию; свайп от края показывает их на короткое время. */
    private fun hideSystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    /**
     * Просит систему использовать режим экрана с максимальной частотой обновления
     * (120 или 240 Гц), сохраняя текущее разрешение. Если устройство не отдаёт режимы, остаётся системный выбор.
     */
    @Suppress("DEPRECATION")
    private fun preferHighRefreshRate() {
        try {
            val display = windowManager.defaultDisplay
            val current = display.mode
            val best = display.supportedModes
                .filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
                .maxByOrNull { it.refreshRate } ?: return
            val params = window.attributes
            params.preferredDisplayModeId = best.modeId
            window.attributes = params
        } catch (_: Exception) {
            // Режимы недоступны на этом устройстве: используем системный выбор.
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setWindowAnimations(0)
        window.enterTransition = null
        window.exitTransition = null
        window.reenterTransition = null
        window.returnTransition = null
        window.sharedElementEnterTransition = null
        window.sharedElementExitTransition = null
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        hideSystemBars()
        // Смена режима экрана и запрос разрешения — после первого кадра: иначе система
        // перестраивает окно прямо во время запуска и вход в приложение задерживается.
        window.decorView.post {
            preferHighRefreshRate()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
            }
        }
        setContent {
            val themeMode by viewModel.settings.themeMode.collectAsState(initial = ThemeMode.SYSTEM)

            val isLight = when (themeMode) {
                ThemeMode.LIGHT -> true
                ThemeMode.DARK -> false
                ThemeMode.SYSTEM -> {
                    val config = resources.configuration
                    config.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
                        android.content.res.Configuration.UI_MODE_NIGHT_NO
                }
            }

            val bgColor = if (isLight) BgLight else BgDark

            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = isLight
                    isAppearanceLightNavigationBars = isLight
                }
                window.statusBarColor = android.graphics.Color.TRANSPARENT
                window.navigationBarColor = android.graphics.Color.TRANSPARENT
            }

            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = bgColor) {
                    MainScreen(vm = viewModel)
                }
            }
        }
    }
}
