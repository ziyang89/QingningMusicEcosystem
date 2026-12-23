package com.qingning.tvmusic

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.qingning.tvmusic.data.LibraryRepository
import com.qingning.tvmusic.keys.CarKeyRouter
import com.qingning.tvmusic.ui.TvRoot
import com.qingning.tvmusic.ui.theme.FnMusicTheme
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {

    /**
     * TV 固定逻辑画布：把 density 反算成「屏幕物理宽 / 1280dp」。
     * 1920×1080 → 1.5（240dpi）画布 1280×720dp；4K → 480dpi 仍是 1280×720dp。
     * 不依赖系统上报的 dpi，保证电视/盒子/模拟器上布局一致。
     */
    override fun attachBaseContext(newBase: Context) {
        val base = newBase.resources.configuration
        val pxWidth = base.screenWidthDp * base.densityDpi / 160f
        val targetDensity = if (pxWidth > 0f) pxWidth / 1280f else 1.5f

        val config = Configuration(base)
        config.densityDpi = (targetDensity * 160f).roundToInt().coerceIn(120, 480)
        config.fontScale = 1f
        super.attachBaseContext(newBase.createConfigurationContext(config))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hideSystemBars()

        val dm = resources.displayMetrics
        android.util.Log.i(
            "FnTv",
            "densityDpi=${dm.densityDpi} density=${dm.density} px=${dm.widthPixels}x${dm.heightPixels} " +
                "canvasDp=${(dm.widthPixels / dm.density).toInt()}x${(dm.heightPixels / dm.density).toInt()}",
        )

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
        }

        setContent {
            FnMusicTheme {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    TvRoot()
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // 回前台：青柠后端重新发现/选路（在家 ↔ 外出切换后自动走最快路线；后台进行不阻塞）
        LibraryRepository.onNetworkChanged()
    }

    /** TV 全屏沉浸：隐藏状态栏/导航栏，焦点回来时重新隐藏（部分盒子会自己弹回来） */
    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val c = WindowInsetsControllerCompat(window, window.decorView)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c.hide(WindowInsetsCompat.Type.systemBars())
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    /** 遥控器/媒体键入口：标准媒体键交给 CarKeyRouter，其余（方向键/确认/返回）交回 Compose 焦点系统 */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val handled = when (event.action) {
            KeyEvent.ACTION_DOWN -> CarKeyRouter.dispatchDown(event.keyCode, event)
            KeyEvent.ACTION_UP -> CarKeyRouter.dispatchUp(event.keyCode, event)
            else -> false
        }
        if (handled) return true
        return super.dispatchKeyEvent(event)
    }
}
