package com.luma.local.util

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.res.Configuration
import android.content.res.Resources
import android.os.LocaleList
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import java.util.Locale

/**
 * 界面语言切换（简体中文 / English / 跟随系统）。
 * - 默认使用简体中文，避免在英文系统模拟器或双语系统列表下出现中英混排；
 * - 显式构造单元素 LocaleList（仅 zh-CN 或仅 en），杜绝 Android 多语言列表回退串味。
 */
object AppLanguage {

    const val SYSTEM = "system"
    const val CHINESE = "zh"
    const val ENGLISH = "en"

    private const val PREFS = "luma_ui"
    private const val KEY = "ui_language"

    @Volatile
    private var activeLocale: Locale? = null

    fun id(context: Context): String = prefs(context).getString(KEY, CHINESE) ?: CHINESE

    fun resolvedTag(id: String): String = when (id) {
        CHINESE -> "zh-CN"
        ENGLISH -> "en"
        else -> "" // 跟随系统
    }

    fun effectiveLocale(context: Context): Locale = when (id(context)) {
        CHINESE -> Locale.SIMPLIFIED_CHINESE
        ENGLISH -> Locale.ENGLISH
        else -> {
            val sys = Resources.getSystem().configuration.locales
            val first = if (!sys.isEmpty) sys[0] else Locale.getDefault()
            if (first.language.startsWith("en", ignoreCase = true)) Locale.ENGLISH
            else Locale.SIMPLIFIED_CHINESE
        }
    }

    fun isEnglish(context: Context): Boolean =
        effectiveLocale(context).language.startsWith("en", ignoreCase = true)

    fun isEnglish(): Boolean =
        activeLocale?.language?.startsWith("en", ignoreCase = true) ?: false

    fun tr(zh: String, en: String): String = if (isEnglish()) en else zh

    /** 同步 Application 的 Resources 与 JVM 默认 Locale，确保启动初期及配置变更后语言一致。 */
    fun applyToApplication(context: Context) {
        applyToResources(context)
    }

    /** 同步当前 Activity 与 Application 的 Resources 配置。 */
    fun applyOnApi33(activity: Activity) {
        applyToResources(activity)
        applyToResources(activity.applicationContext)
    }

    /** 在所有 Android 版本上统一用单语言 LocaleList 包装 Context，避免系统次选语言串入。 */
    fun wrapBaseContext(context: Context): Context {
        val locale = effectiveLocale(context)
        activeLocale = locale
        Locale.setDefault(locale)
        val config = Configuration(context.resources.configuration)
        config.setLocale(locale)
        config.setLocales(LocaleList(locale))
        return context.createConfigurationContext(config)
    }

    @Suppress("DEPRECATION")
    private fun applyToResources(context: Context) {
        val locale = effectiveLocale(context)
        activeLocale = locale
        Locale.setDefault(locale)
        val res = context.resources
        val config = Configuration(res.configuration)
        config.setLocale(locale)
        config.setLocales(LocaleList(locale))
        res.updateConfiguration(config, res.displayMetrics)
    }

    /** 用户切换入口：持久化后立即刷新配置并重建当前 Activity。 */
    fun set(context: Context, id: String) {
        prefs(context).edit().putString(KEY, id).apply()
        applyToResources(context)
        context.applicationContext?.let { applyToResources(it) }
        val activity = context.findActivity()
        if (activity != null) {
            applyToResources(activity)
            activity.recreate()
        }
    }

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun Context.findActivity(): Activity? {
        var ctx = this
        while (ctx is ContextWrapper) {
            if (ctx is Activity) return ctx
            ctx = ctx.baseContext
        }
        return null
    }
}

/** Compose 内联双语文案：优先遵循 AppLanguage 持久化设置，跟随系统时随当前 Configuration 切换。 */
@Composable
@ReadOnlyComposable
fun tr(zh: String, en: String): String {
    val config = LocalConfiguration.current
    val context = LocalContext.current
    return when (AppLanguage.id(context)) {
        AppLanguage.CHINESE -> zh
        AppLanguage.ENGLISH -> en
        else -> {
            val locales = config.locales
            val locale = if (!locales.isEmpty) locales[0] else Locale.getDefault()
            if (locale.language.startsWith("en", ignoreCase = true)) en else zh
        }
    }
}
