package com.qingning.hdmusic

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.content.res.Configuration
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import com.qingning.hdmusic.data.LibraryRepository
import com.qingning.hdmusic.keys.HdKeyRouter
import com.qingning.hdmusic.ui.AppRoot
import com.qingning.hdmusic.ui.theme.FnMusicTheme
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {

    /**
     * 平板固定逻辑画布：把 density 反算成「屏幕物理宽 / 1280dp」。
     * 1920×1080 → 1.5（240dpi），逻辑画布正好 1280×720dp，76dp 触控 = 114px ≈ 8mm。
     * 不依赖系统上报的 dpi，否则同一份 UI 在 160dpi 平板上会缩成 2/3。
     */
    override fun attachBaseContext(newBase: Context) {
        val base = newBase.resources.configuration
        val pxWidth = base.screenWidthDp * base.densityDpi / 160f
        val targetDensity = if (pxWidth > 0f) pxWidth / 1280f else 1.5f

        val config = Configuration(base)
        config.densityDpi = (targetDensity * 160f).roundToInt().coerceIn(120, 320)
        config.fontScale = 1f
        super.attachBaseContext(newBase.createConfigurationContext(config))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 始终非全屏：系统状态栏 / 导航栏常驻（右上角不再画时间胶囊，避免重复显示时间）。
        // 透明系统栏 + 固定浅色图标：深色界面下系统浅色模式也不会把状态栏图标变黑。
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )

        val dm = resources.displayMetrics
        android.util.Log.i(
            "FnHd",
            "densityDpi=${dm.densityDpi} density=${dm.density} px=${dm.widthPixels}x${dm.heightPixels} " +
                "dp=${resources.configuration.screenWidthDp}x${resources.configuration.screenHeightDp} " +
                "canvasDp=${(dm.widthPixels / dm.density).toInt()}x${(dm.heightPixels / dm.density).toInt()}",
        )

        // Android 13+ 媒体通知需要运行时权限：没有它 MediaStyle 通知不显示，
        // 系统媒体控件若从通知取曲目信息就会拿不到。
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
        }

        setContent {
            FnMusicTheme {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    // 非全屏：内容让出系统状态栏 / 导航栏，不压在系统栏底下
                    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars)) {
                        AppRoot()
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // 回前台：青柠服务端重新发现/选路（在家 ↔ 外出切换后自动走最快路线；后台进行不阻塞）
        LibraryRepository.onNetworkChanged()
    }

    /**
     * 媒体按键入口：标准媒体键经 HdKeyRouter 交给 MediaKeyHandler；
     * 音量键等未命中的键原样交回系统（绝不拦截）。
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val handled = when (event.action) {
            KeyEvent.ACTION_DOWN -> HdKeyRouter.dispatchDown(event.keyCode, event)
            KeyEvent.ACTION_UP -> HdKeyRouter.dispatchUp(event.keyCode, event)
            else -> false
        }
        if (handled) return true
        return super.dispatchKeyEvent(event)
    }
}
