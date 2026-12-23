package com.qingning.tvmusic

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkRequest
import coil.Coil
import coil.ImageLoader
import coil.memory.MemoryCache
import com.qingning.tvmusic.data.AudioCache
import com.qingning.tvmusic.data.LibraryRepository
import com.qingning.tvmusic.data.Net
import com.qingning.tvmusic.data.OnlineAssets
import com.qingning.tvmusic.update.AppUpdater

class FnTvApp : Application() {
    override fun onCreate() {
        super.onCreate()
        LibraryRepository.init(this)
        AudioCache.init(this)
        OnlineAssets.init(this)
        // 启动静默检查一次更新（24h 节流、失败无感），结果进设置页「应用更新」行
        AppUpdater.autoCheck(this)
        // 网络变化（Wi-Fi ↔ 蜂窝 / 无网 → 有网）：青柠后端自动重探选路
        runCatching {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            cm.registerNetworkCallback(
                NetworkRequest.Builder().build(),
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        LibraryRepository.onNetworkChanged()
                    }
                },
            )
        }
        // 封面走同一个自签容忍的 client，否则 NAS 的 https 封面会全部加载失败。
        // 内存：封面没有透明通道，RGB_565 比默认 ARGB_8888 少占一半位图内存；
        // 位图缓存从默认「堆的 25%」压到 8%，车机小内存上不会因为一堆封面把进程撑大/被系统杀掉。
        Coil.setImageLoader(
            ImageLoader.Builder(this)
                .okHttpClient(Net.insecureClient)
                // 电视端关闭封面淡入动画：换封面直接替换（已有旧图占位，不会闪），少一层每帧 alpha 混合，弱盒子上更跟手
                .crossfade(false)
                .bitmapConfig(Bitmap.Config.RGB_565)
                .allowRgb565(true)
                .memoryCache {
                    MemoryCache.Builder(this)
                        .maxSizePercent(0.08)
                        .build()
                }
                .build()
        )
    }
}
