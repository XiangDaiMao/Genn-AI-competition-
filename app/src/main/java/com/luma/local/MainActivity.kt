package com.luma.local

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.luma.local.ui.LumaRoot
import com.luma.local.util.AppLanguage
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {

    /** 外部通过「打开 / 分享」传进来的模型文件，交给 Compose 侧消费后清空。 */
    private val incomingModels = MutableStateFlow<List<Uri>>(emptyList())

    override fun attachBaseContext(newBase: android.content.Context) {
        // API < 33 由这里按用户选择包一层语言；33+ 由系统 LocaleManager 自动生效。
        super.attachBaseContext(AppLanguage.wrapBaseContext(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 用户改过语言后，把选择同步到系统按应用语言接口（33+，幂等）。
        AppLanguage.applyOnApi33(this)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        incomingModels.value = modelUrisFrom(intent)
        val container = (application as LumaApplication).container
        setContent {
            LumaRoot(
                container = container,
                incomingModels = incomingModels,
                onIncomingConsumed = { incomingModels.value = emptyList() },
            )
        }
    }

    override fun onStart() {
        super.onStart()
        (application as LumaApplication).container.inForeground.value = true
    }

    override fun onStop() {
        super.onStop()
        (application as LumaApplication).container.inForeground.value = false
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        incomingModels.value = modelUrisFrom(intent)
    }

    private fun modelUrisFrom(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        val uris = when (intent.action) {
            Intent.ACTION_VIEW -> listOfNotNull(intent.data)
            Intent.ACTION_SEND -> listOfNotNull(streamOf(intent))
            Intent.ACTION_SEND_MULTIPLE -> streamsOf(intent)
            else -> emptyList()
        }
        return uris.distinct()
    }

    private fun streamOf(intent: Intent): Uri? {
        @Suppress("DEPRECATION")
        val extra = intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
        return extra ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
    }

    private fun streamsOf(intent: Intent): List<Uri> {
        @Suppress("DEPRECATION")
        val extra = intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
        val clipped = intent.clipData?.let { data ->
            (0 until data.itemCount).map { data.getItemAt(it).uri }
        }.orEmpty()
        return extra + clipped
    }
}
