package com.luma.local

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import com.luma.local.di.AppContainer
import com.luma.local.ui.components.DecodedImageCache
import com.luma.local.util.AppLanguage

class LumaApplication : Application() {

    lateinit var container: AppContainer
        private set

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(AppLanguage.wrapBaseContext(base))
    }

    override fun onCreate() {
        super.onCreate()
        AppLanguage.applyToApplication(this)
        container = AppContainer(this)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        AppLanguage.applyToApplication(this)
    }

    /**
     * 响应系统内存告警：释放解码位图缓存（对应 Apple 性能规范“响应内存警告”要求）。
     * 只清缓存、不动任何持久化数据；图片重新进入可视区时按需再解码。
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            DecodedImageCache.trimAll()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        DecodedImageCache.trimAll()
    }
}
