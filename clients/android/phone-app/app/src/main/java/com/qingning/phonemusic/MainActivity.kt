package com.qingning.phonemusic

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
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
import com.qingning.phonemusic.data.LibraryRepository
import com.qingning.phonemusic.ui.AppRoot
import com.qingning.phonemusic.ui.theme.FnMusicTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 始终非全屏：系统状态栏 / 导航栏常驻；透明系统栏 + 固定浅色图标。
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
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
                    // 内容让出系统状态栏 / 导航栏，不压在系统栏底下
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
}
