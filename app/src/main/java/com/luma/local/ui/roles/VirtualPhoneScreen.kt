package com.luma.local.ui.roles

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AirplanemodeActive
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoStories
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BrightnessHigh
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CellTower
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.MenuBook
import androidx.compose.material.icons.rounded.Shop
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.TrendingUp
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsNone
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PhoneIphone
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.ScreenLockRotation
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luma.local.domain.VirtualMemoCategory
import com.luma.local.domain.VirtualContact
import com.luma.local.domain.VirtualPhoneAppCatalog
import com.luma.local.domain.VirtualPhoneBox
import com.luma.local.domain.VirtualPhoneSmsEligibility
import com.luma.local.domain.VirtualStocks
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class VirtualPhoneOSStyle(val key: String, val label: String) {
    ANDROID("android", "安卓"),
    IOS("ios", "iPhone"),
    ;

    companion object {
        fun fromKey(raw: String?): VirtualPhoneOSStyle =
            entries.firstOrNull { it.key == raw } ?: ANDROID
    }
}

private const val VPHONE_PREFS_NAME = "luma_voice_and_avatar_prefs"
private const val VPHONE_OS_STYLE_KEY = "virtual_phone_os_style"

private enum class WallpaperStyle(
    val swatch: Color,
    val upperWash: Color,
    val midWave: Color,
    val deepBase: Color,
    val activeTileFill: Color,
    val activeTileInk: Color,
    val widgetSurface: Color,
    val iosTop: Color,
    val iosMid: Color,
    val iosBottom: Color,
    val iosGlowA: Color,
    val iosGlowB: Color,
) {
    HORIZON_BLUE(
        swatch = Color(0xFFABC4F5),
        upperWash = Color(0xFFDBE3F5),
        midWave = Color(0xFF94B0E8),
        deepBase = Color(0xFF0D0F1C),
        activeTileFill = Color(0xFFD3E3FD),
        activeTileInk = Color(0xFF041E49),
        widgetSurface = Color(0xFFE8EFFC),
        iosTop = Color(0xFF0A2463),
        iosMid = Color(0xFF1F5EC4),
        iosBottom = Color(0xFF09132E),
        iosGlowA = Color(0xFF63C5FF),
        iosGlowB = Color(0xFF4F46E5),
    ),
    MISTY_SAGE(
        swatch = Color(0xFFB3D9C2),
        upperWash = Color(0xFFD9EBE0),
        midWave = Color(0xFF8FBAA6),
        deepBase = Color(0xFF0F1917),
        activeTileFill = Color(0xFFCCEBD6),
        activeTileInk = Color(0xFF0D3824),
        widgetSurface = Color(0xFFE3F2E8),
        iosTop = Color(0xFF0E3A2F),
        iosMid = Color(0xFF287D64),
        iosBottom = Color(0xFF0A1D18),
        iosGlowA = Color(0xFF7BE3B5),
        iosGlowB = Color(0xFF1D6B7A),
    ),
    WARM_SAND(
        swatch = Color(0xFFEDC7AD),
        upperWash = Color(0xFFF2E3D6),
        midWave = Color(0xFFD1A38C),
        deepBase = Color(0xFF1C1414),
        activeTileFill = Color(0xFFFADBC9),
        activeTileInk = Color(0xFF471C0F),
        widgetSurface = Color(0xFFF7EBE0),
        iosTop = Color(0xFF4D1E2C),
        iosMid = Color(0xFFB85B45),
        iosBottom = Color(0xFF1C1018),
        iosGlowA = Color(0xFFFFB685),
        iosGlowB = Color(0xFFD94C74),
    ),
    TWILIGHT_SLATE(
        swatch = Color(0xFFC7BDEB),
        upperWash = Color(0xFFE3DEF2),
        midWave = Color(0xFFA89CD6),
        deepBase = Color(0xFF141221),
        activeTileFill = Color(0xFFE3D9FC),
        activeTileInk = Color(0xFF291A52),
        widgetSurface = Color(0xFFEDE8FA),
        iosTop = Color(0xFF23184A),
        iosMid = Color(0xFF5D46A8),
        iosBottom = Color(0xFF100C24),
        iosGlowA = Color(0xFFC2A3FF),
        iosGlowB = Color(0xFF5A7DF2),
    ),
}

private enum class VirtualPhoneApp {
    HOME, SMS, LISTINGS, MEMOS, DIARY, WISHES, HEART, AGENT, AI, CONTACTS, STOCKS, ATTIC, MARKET
}

/** 应用 → 市场目录稳定 key（与 domain.VirtualPhoneAppCatalog 对齐）。 */
private fun VirtualPhoneApp.catalogKey(): String = when (this) {
    VirtualPhoneApp.SMS -> VirtualPhoneAppCatalog.SMS
    VirtualPhoneApp.LISTINGS -> VirtualPhoneAppCatalog.LISTINGS
    VirtualPhoneApp.MEMOS -> VirtualPhoneAppCatalog.MEMOS
    VirtualPhoneApp.DIARY -> VirtualPhoneAppCatalog.DIARY
    VirtualPhoneApp.WISHES -> VirtualPhoneAppCatalog.WISHES
    VirtualPhoneApp.HEART -> VirtualPhoneAppCatalog.HEART
    VirtualPhoneApp.AGENT -> VirtualPhoneAppCatalog.AGENT
    VirtualPhoneApp.AI -> VirtualPhoneAppCatalog.AI
    VirtualPhoneApp.CONTACTS -> VirtualPhoneAppCatalog.CONTACTS
    VirtualPhoneApp.STOCKS -> VirtualPhoneAppCatalog.STOCKS
    VirtualPhoneApp.ATTIC -> VirtualPhoneAppCatalog.ATTIC
    VirtualPhoneApp.MARKET -> VirtualPhoneAppCatalog.MARKET
    VirtualPhoneApp.HOME -> "home"
}

/** 桌面/抽屉用的短名称。 */
private fun VirtualPhoneApp.shortLabel(): String = when (this) {
    VirtualPhoneApp.SMS -> "短信"
    VirtualPhoneApp.LISTINGS -> "小店"
    VirtualPhoneApp.MEMOS -> "备忘录"
    VirtualPhoneApp.DIARY -> "日记"
    VirtualPhoneApp.WISHES -> "心愿"
    VirtualPhoneApp.HEART -> "心率"
    VirtualPhoneApp.AGENT -> "智能体"
    VirtualPhoneApp.AI -> "搜索"
    VirtualPhoneApp.CONTACTS -> "通讯录"
    VirtualPhoneApp.STOCKS -> "新仓股票"
    VirtualPhoneApp.ATTIC -> "记忆阁楼"
    VirtualPhoneApp.MARKET -> "应用市场"
    VirtualPhoneApp.HOME -> "桌面"
}

/** 应用内页标题（完整名称）。 */
private fun VirtualPhoneApp.fullTitle(): String = when (this) {
    VirtualPhoneApp.LISTINGS -> "我们的小店"
    VirtualPhoneApp.WISHES -> "心愿清单"
    VirtualPhoneApp.STOCKS -> "新仓股票"
    VirtualPhoneApp.ATTIC -> "记忆阁楼"
    VirtualPhoneApp.MARKET -> "应用市场"
    VirtualPhoneApp.AGENT -> "小智能体"
    else -> shortLabel()
}

private fun VirtualPhoneApp.icon(): ImageVector = when (this) {
    VirtualPhoneApp.SMS -> Icons.Rounded.Sms
    VirtualPhoneApp.LISTINGS -> Icons.Rounded.Storefront
    VirtualPhoneApp.MEMOS -> Icons.Rounded.EditNote
    VirtualPhoneApp.DIARY -> Icons.Rounded.MenuBook
    VirtualPhoneApp.WISHES -> Icons.Rounded.FavoriteBorder
    VirtualPhoneApp.HEART -> Icons.Rounded.Favorite
    VirtualPhoneApp.AGENT -> Icons.Rounded.Build
    VirtualPhoneApp.AI -> Icons.Rounded.Search
    VirtualPhoneApp.CONTACTS -> Icons.Rounded.Contacts
    VirtualPhoneApp.STOCKS -> Icons.Rounded.TrendingUp
    VirtualPhoneApp.ATTIC -> Icons.Rounded.AutoStories
    VirtualPhoneApp.MARKET -> Icons.Rounded.Shop
    VirtualPhoneApp.HOME -> Icons.Rounded.Home
}

private fun VirtualPhoneApp.tint(): Color = when (this) {
    VirtualPhoneApp.SMS -> Color(0xFF2473EB)
    VirtualPhoneApp.LISTINGS -> Color(0xFFE67026)
    VirtualPhoneApp.MEMOS -> Color(0xFFDB9414)
    VirtualPhoneApp.DIARY -> Color(0xFF7C7C88)
    VirtualPhoneApp.WISHES -> Color(0xFFD9435F)
    VirtualPhoneApp.HEART -> Color(0xFF1FA347)
    VirtualPhoneApp.AGENT -> Color(0xFF4B49C6)
    VirtualPhoneApp.AI -> Color(0xFF2473EB)
    VirtualPhoneApp.CONTACTS -> Color(0xFF5A6B7A)
    VirtualPhoneApp.STOCKS -> Color(0xFFC0392B)
    VirtualPhoneApp.ATTIC -> Color(0xFF8E6BB0)
    VirtualPhoneApp.MARKET -> Color(0xFF1A73E8)
    VirtualPhoneApp.HOME -> Color(0xFF2473EB)
}

/** 市场里展示的应用简介。 */
private fun VirtualPhoneApp.storeDesc(): String = when (this) {
    VirtualPhoneApp.CONTACTS -> "把世界观里的人物关系单独列成通讯录，一眼看清谁是谁。"
    VirtualPhoneApp.STOCKS -> "新仓交易所的纯虚构剧情行情，看看 TA 所在世界的涨跌。"
    VirtualPhoneApp.ATTIC -> "收藏你说过的、最让 TA 动心的一句话，手动或自动皆可。"
    VirtualPhoneApp.SMS -> "与世界观里有关系的伙伴往来虚构短信。"
    VirtualPhoneApp.LISTINGS -> "我们的小店：TA 挂出的闲置与故事。"
    VirtualPhoneApp.MEMOS -> "TA 的待办、灵感与计划。"
    VirtualPhoneApp.DIARY -> "TA 的私人日记与心情。"
    VirtualPhoneApp.WISHES -> "心愿清单：TA 想完成的小愿望。"
    VirtualPhoneApp.HEART -> "剧情模拟心率记录。"
    VirtualPhoneApp.AGENT -> "小智能体的观察记录。"
    VirtualPhoneApp.AI -> "手机里的 AI 问答助手。"
    else -> ""
}

private fun isAppInstalled(box: VirtualPhoneBox, app: VirtualPhoneApp): Boolean =
    VirtualPhoneAppCatalog.isInstalled(box.installedApps, app.catalogKey())

/**
 * 角色虚拟手机「TA 的手机」：
 * 支持 原生安卓 / iPhone 双系统造型一键切换；所有虚拟应用均在虚拟手机边框内带弹簧缩放打开与关闭，
 * 顶部常驻挖孔/灵动岛状态栏，底部手势横条支持上滑或轻点丝滑退回桌面。
 */
@Composable
fun VirtualPhoneScreen(
    vm: VirtualPhoneViewModel,
    roleName: String,
    onBack: () -> Unit,
    onOpenGroupChats: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val prefs = remember(context) {
        context.getSharedPreferences(VPHONE_PREFS_NAME, Context.MODE_PRIVATE)
    }

    val box by vm.box.collectAsState()
    val eligibility by vm.eligibility.collectAsState()
    val message by vm.message.collectAsState()

    var osStyle by remember {
        mutableStateOf(VirtualPhoneOSStyle.fromKey(prefs.getString(VPHONE_OS_STYLE_KEY, null)))
    }
    var currentApp by remember { mutableStateOf(VirtualPhoneApp.HOME) }
    var lastLaunchedApp by remember { mutableStateOf(VirtualPhoneApp.SMS) }
    var showQuickSettings by remember { mutableStateOf(false) }
    var showAppDrawer by remember { mutableStateOf(false) }
    var wifiOn by remember { mutableStateOf(true) }
    var bluetoothOn by remember { mutableStateOf(true) }
    var airplaneOn by remember { mutableStateOf(false) }
    var rotationLocked by remember { mutableStateOf(false) }
    var dndOn by remember { mutableStateOf(false) }
    var virtualBrightness by remember { mutableFloatStateOf(0.76f) }
    var virtualVolume by remember { mutableFloatStateOf(0.62f) }
    var dynamicIslandPulse by remember { mutableStateOf(false) }
    var appSwipeUpOffset by remember { mutableFloatStateOf(0f) }

    var styleIdx by remember(roleName) {
        mutableIntStateOf(abs(roleName.hashCode()) % WallpaperStyle.entries.size)
    }
    val style = WallpaperStyle.entries[styleIdx]
    val isIOS = osStyle == VirtualPhoneOSStyle.IOS

    fun switchOSStyle(next: VirtualPhoneOSStyle) {
        osStyle = next
        prefs.edit().putString(VPHONE_OS_STYLE_KEY, next.key).apply()
        showQuickSettings = false
        showAppDrawer = false
    }

    fun openVirtualApp(app: VirtualPhoneApp) {
        if (app != VirtualPhoneApp.HOME) {
            // 未安装的应用（市场除外）一律引导去市场，避免打开空壳。
            val target = if (app != VirtualPhoneApp.MARKET && !isAppInstalled(box, app)) {
                VirtualPhoneApp.MARKET
            } else {
                app
            }
            lastLaunchedApp = target
            appSwipeUpOffset = 0f
            showQuickSettings = false
            showAppDrawer = false
            currentApp = target
        }
    }

    fun closeVirtualApp() {
        appSwipeUpOffset = 0f
        currentApp = VirtualPhoneApp.HOME
    }

    LaunchedEffect(dynamicIslandPulse) {
        if (dynamicIslandPulse) {
            delay(1300)
            dynamicIslandPulse = false
        }
    }

    BackHandler(enabled = showQuickSettings || showAppDrawer || currentApp != VirtualPhoneApp.HOME) {
        when {
            showQuickSettings -> showQuickSettings = false
            showAppDrawer -> showAppDrawer = false
            currentApp != VirtualPhoneApp.HOME -> closeVirtualApp()
        }
    }

    LaunchedEffect(Unit) { /* open() 由父级调用 */ }
    LaunchedEffect(message) { if (message != null) vm.clearMessage() }

    val nowTime = remember { SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date()) }
    val nowDate = remember { SimpleDateFormat("M月d日 EEEE", Locale.CHINA).format(Date()) }
    val nowWeekday = remember { SimpleDateFormat("EEEE", Locale.CHINA).format(Date()) }
    val nowDayNumber = remember { SimpleDateFormat("d", Locale.CHINA).format(Date()) }

    val desktopScale by animateFloatAsState(
        targetValue = when {
            currentApp != VirtualPhoneApp.HOME -> 0.93f
            showQuickSettings || showAppDrawer -> 0.96f
            else -> 1f
        },
        animationSpec = spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow),
        label = "desktopScale",
    )
    val bezelRadius = if (isIOS) 46.dp else 40.dp

    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF0C0C10))
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        // 外部极简返回顶栏 + 一键切换 安卓 / iPhone 造型胶囊
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            IconButton(
                onClick = {
                    when {
                        showQuickSettings -> showQuickSettings = false
                        showAppDrawer -> showAppDrawer = false
                        currentApp != VirtualPhoneApp.HOME -> closeVirtualApp()
                        else -> onBack()
                    }
                }
            ) {
                Icon(Icons.Rounded.ArrowBack, "返回", tint = Color.White)
            }
            Text(
                text = "${roleName.ifBlank { "TA" }} 的手机",
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            // 一键切换 安卓 / iPhone 手机造型
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .height(44.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.14f))
                    .border(0.7.dp, Color.White.copy(alpha = 0.18f), CircleShape)
                    .clickable {
                        switchOSStyle(if (isIOS) VirtualPhoneOSStyle.ANDROID else VirtualPhoneOSStyle.IOS)
                    }
                    .padding(horizontal = 12.dp),
            ) {
                Icon(
                    imageVector = if (isIOS) Icons.Rounded.PhoneIphone else Icons.Rounded.PhoneAndroid,
                    contentDescription = "切换手机造型",
                    tint = Color.White,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = osStyle.label,
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Spacer(Modifier.width(2.dp))
            IconButton(onClick = { showQuickSettings = !showQuickSettings }) {
                Icon(Icons.Rounded.Tune, "快捷面板", tint = Color.White.copy(alpha = 0.85f))
            }
        }

        // 拟真手机屏幕机身
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 4.dp)
                .clip(RoundedCornerShape(bezelRadius))
                .background(if (isIOS) style.iosBottom else style.deepBase)
                .border(
                    width = if (isIOS) 2.2.dp else 2.dp,
                    color = Color.White.copy(alpha = if (isIOS) 0.24f else 0.16f),
                    shape = RoundedCornerShape(bezelRadius),
                )
                .pointerInput(currentApp, showQuickSettings, showAppDrawer) {
                    var totalDrag = 0f
                    detectVerticalDragGestures(
                        onDragStart = { totalDrag = 0f },
                        onVerticalDrag = { _, dragAmount -> totalDrag += dragAmount },
                        onDragEnd = {
                            if (currentApp == VirtualPhoneApp.HOME) {
                                when {
                                    totalDrag > 90f && !showAppDrawer -> showQuickSettings = true
                                    totalDrag < -90f && showQuickSettings -> showQuickSettings = false
                                    totalDrag < -90f && !showQuickSettings -> showAppDrawer = true
                                    totalDrag > 90f && showAppDrawer -> showAppDrawer = false
                                }
                            }
                        },
                    )
                },
        ) {
            // 壁纸底层（iOS 景深光带 vs 原生安卓柔和渐变）
            if (isIOS) {
                IosDepthWallpaper(style = style)
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(270.dp)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(style.upperWash, style.midWave, Color.Transparent)
                            )
                        )
                )
            }

            // 虚拟桌面层（打开应用时微微后退缩放，还原真实系统桌面层次）
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .scale(desktopScale),
            ) {
                if (isIOS) {
                    IosDynamicIslandStatusBar(
                        nowTime = nowTime,
                        wifiOn = wifiOn && !airplaneOn,
                        lightInk = true,
                        expanded = dynamicIslandPulse,
                        roleName = roleName,
                        onTapIsland = { dynamicIslandPulse = !dynamicIslandPulse },
                        onOpenControlCenter = { showQuickSettings = true },
                    )
                } else {
                    AndroidStatusBar(
                        nowTime = nowTime,
                        wifiOn = wifiOn,
                        darkInk = true,
                        onOpenQuickSettings = { showQuickSettings = true },
                    )
                }

                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    if (isIOS) {
                        IosPhoneHome(
                            roleName = roleName,
                            weekday = nowWeekday,
                            dayNumber = nowDayNumber,
                            box = box,
                            onOpenApp = ::openVirtualApp,
                            onOpenSpotlight = { showAppDrawer = true },
                        )
                    } else {
                        NativePhoneHome(
                            roleName = roleName,
                            nowTime = nowTime,
                            nowDate = nowDate,
                            box = box,
                            style = style,
                            onOpenApp = ::openVirtualApp,
                            onOpenDrawer = { showAppDrawer = true },
                        )
                    }
                }

                if (message != null && currentApp == VirtualPhoneApp.HOME) {
                    Text(
                        text = message.orEmpty(),
                        color = Color(0xFFFBBF24),
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )
                }

                // 桌面底部手势横条
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showAppDrawer = true }
                        .padding(top = 4.dp, bottom = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .width(if (isIOS) 118.dp else 108.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(99.dp))
                            .background(Color.White.copy(alpha = if (isIOS) 0.86f else 0.72f))
                    )
                }
            }

            // 机身内嵌应用层：带弹簧缩放打开/关闭，完全运行在虚拟手机屏幕边框内部
            val appOpen = currentApp != VirtualPhoneApp.HOME
            val activeApp = if (appOpen) currentApp else lastLaunchedApp
            val dragProgress = ((-appSwipeUpOffset) / 220f).coerceIn(0f, 1f)
            PhoneShadeVisibility(
                visible = appOpen,
                enter = scaleIn(
                    initialScale = 0.86f,
                    animationSpec = spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow),
                ) + fadeIn(),
                exit = scaleOut(
                    targetScale = 0.88f,
                    animationSpec = spring(dampingRatio = 0.88f, stiffness = Spring.StiffnessMedium),
                ) + fadeOut(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .scale(1f - dragProgress * 0.12f)
                        .offset { IntOffset(0, (appSwipeUpOffset * 0.45f).roundToInt()) }
                        .clip(RoundedCornerShape(bezelRadius))
                        .background(MaterialTheme.colorScheme.surface),
                ) {
                    // 应用内常驻虚拟状态栏（挖孔 / 灵动岛）
                    if (isIOS) {
                        IosDynamicIslandStatusBar(
                            nowTime = nowTime,
                            wifiOn = wifiOn && !airplaneOn,
                            lightInk = false,
                            expanded = dynamicIslandPulse,
                            roleName = roleName,
                            onTapIsland = { dynamicIslandPulse = !dynamicIslandPulse },
                            onOpenControlCenter = { showQuickSettings = true },
                        )
                    } else {
                        AndroidStatusBar(
                            nowTime = nowTime,
                            wifiOn = wifiOn,
                            darkInk = true,
                            onOpenQuickSettings = { showQuickSettings = true },
                        )
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        when (activeApp) {
                            VirtualPhoneApp.SMS -> PhoneInnerAppSheet(
                                title = "短信",
                                subtitle = "${box.smsThreads.size} 段往来",
                                headerBg = style.widgetSurface,
                                isIOS = isIOS,
                                onHome = ::closeVirtualApp,
                            ) { SmsTab(vm, box, eligibility) }
                            VirtualPhoneApp.LISTINGS -> PhoneInnerAppSheet(
                                title = "我们的小店",
                                subtitle = "${box.listings.size} 件闲置",
                                headerBg = style.widgetSurface,
                                isIOS = isIOS,
                                onHome = ::closeVirtualApp,
                            ) { ListingTab(vm, box) }
                            VirtualPhoneApp.MEMOS -> PhoneInnerAppSheet(
                                title = "备忘录",
                                subtitle = "${box.memos.size} 条笔记",
                                headerBg = style.widgetSurface,
                                isIOS = isIOS,
                                onHome = ::closeVirtualApp,
                            ) { MemoTab(vm, box) }
                            VirtualPhoneApp.DIARY -> PhoneInnerAppSheet(
                                title = "日记",
                                subtitle = "${box.diary.size} 篇私人记录",
                                headerBg = style.widgetSurface,
                                isIOS = isIOS,
                                onHome = ::closeVirtualApp,
                            ) { DiaryTab(vm, box) }
                            VirtualPhoneApp.WISHES -> PhoneInnerAppSheet(
                                title = "心愿清单",
                                subtitle = "${box.wishes.count { !it.isFulfilled }} 项待完成",
                                headerBg = style.widgetSurface,
                                isIOS = isIOS,
                                onHome = ::closeVirtualApp,
                            ) { WishTab(vm, box) }
                            VirtualPhoneApp.HEART -> PhoneInnerAppSheet(
                                title = "心率",
                                subtitle = "剧情模拟 · ${box.heartSamples.size} 次记录",
                                headerBg = style.widgetSurface,
                                isIOS = isIOS,
                                onHome = ::closeVirtualApp,
                            ) { HeartTab(vm, box) }
                            VirtualPhoneApp.AGENT -> PhoneInnerAppSheet(
                                title = "小智能体",
                                subtitle = "${box.agentRecords.size} 条观察",
                                headerBg = style.widgetSurface,
                                isIOS = isIOS,
                                onHome = ::closeVirtualApp,
                            ) { AgentTab(vm, box) }
                            VirtualPhoneApp.AI -> PhoneInnerAppSheet(
                                title = "搜索",
                                subtitle = "${box.aiExchanges.size} 次问答",
                                headerBg = style.widgetSurface,
                                isIOS = isIOS,
                                onHome = ::closeVirtualApp,
                            ) { PhoneAITab(vm, box) }
                            VirtualPhoneApp.CONTACTS -> PhoneInnerAppSheet(
                                title = "通讯录",
                                subtitle = "${vm.contacts.collectAsState().value.size} 位联系人",
                                headerBg = style.widgetSurface,
                                isIOS = isIOS,
                                onHome = ::closeVirtualApp,
                            ) {
                                ContactsTab(
                                    contacts = vm.contacts.collectAsState().value,
                                    onOpenSms = { openVirtualApp(VirtualPhoneApp.SMS) },
                                )
                            }
                            VirtualPhoneApp.STOCKS -> PhoneInnerAppSheet(
                                title = "新仓股票",
                                subtitle = VirtualStocks.DISCLAIMER,
                                headerBg = style.widgetSurface,
                                isIOS = isIOS,
                                onHome = ::closeVirtualApp,
                            ) {
                                StocksTab(
                                    roleId = vm.roleId.collectAsState().value,
                                    tick = vm.stockTick.collectAsState().value,
                                    onRefresh = vm::refreshStocks,
                                )
                            }
                            VirtualPhoneApp.ATTIC -> PhoneInnerAppSheet(
                                title = "记忆阁楼",
                                subtitle = "${box.atticMemories.size} 句珍藏",
                                headerBg = style.widgetSurface,
                                isIOS = isIOS,
                                onHome = ::closeVirtualApp,
                            ) {
                                AtticTab(
                                    vm = vm,
                                    box = box,
                                    autoEnabled = vm.settings.collectAsState().value.allowAutoAtticUpdate,
                                    busy = vm.busy.collectAsState().value,
                                )
                            }
                            VirtualPhoneApp.MARKET -> PhoneInnerAppSheet(
                                title = "应用市场",
                                subtitle = if (isIOS) "App Store" else "Google Play",
                                headerBg = style.widgetSurface,
                                isIOS = isIOS,
                                onHome = ::closeVirtualApp,
                            ) { MarketTab(vm = vm, box = box, isIOS = isIOS) }
                            VirtualPhoneApp.HOME -> Unit
                        }
                    }

                    if (message != null) {
                        Text(
                            text = message.orEmpty(),
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }

                    // 应用内底部手势横条（支持上滑或轻点丝滑缩放退回虚拟桌面）
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(MaterialTheme.colorScheme.surface)
                            .clickable { closeVirtualApp() }
                            .pointerInput(Unit) {
                                detectVerticalDragGestures(
                                    onDragEnd = {
                                        if (appSwipeUpOffset < -60f) {
                                            closeVirtualApp()
                                        } else {
                                            appSwipeUpOffset = 0f
                                        }
                                    },
                                    onDragCancel = { appSwipeUpOffset = 0f },
                                    onVerticalDrag = { _, dragAmount ->
                                        appSwipeUpOffset = (appSwipeUpOffset + dragAmount).coerceAtMost(0f)
                                    },
                                )
                            }
                            .padding(top = 6.dp, bottom = 10.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .width(118.dp)
                                .height(4.5.dp)
                                .clip(RoundedCornerShape(99.dp))
                                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f))
                        )
                    }
                }
            }

            // 下拉控制中心 / 快捷面板（随当前造型自动匹配 iOS 控制中心 或 原生安卓下拉栏）
            PhoneShadeVisibility(
                visible = showQuickSettings,
                enter = slideInVertically(
                    initialOffsetY = { -it },
                    animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
                ) + fadeIn(),
                exit = slideOutVertically(targetOffsetY = { -it }) + fadeOut(),
            ) {
                if (isIOS) {
                    IosControlCenterOverlay(
                        nowTime = nowTime,
                        roleName = roleName,
                        box = box,
                        style = style,
                        wifiOn = wifiOn,
                        bluetoothOn = bluetoothOn,
                        airplaneOn = airplaneOn,
                        rotationLocked = rotationLocked,
                        dndOn = dndOn,
                        brightness = virtualBrightness,
                        volume = virtualVolume,
                        onToggleWifi = { wifiOn = !wifiOn },
                        onToggleBluetooth = { bluetoothOn = !bluetoothOn },
                        onToggleAirplane = { airplaneOn = !airplaneOn },
                        onToggleRotationLock = { rotationLocked = !rotationLocked },
                        onToggleDnd = { dndOn = !dndOn },
                        onChangeBrightness = { virtualBrightness = it },
                        onChangeVolume = { virtualVolume = it },
                        onSelectStyle = { styleIdx = it },
                        onSwitchToAndroid = { switchOSStyle(VirtualPhoneOSStyle.ANDROID) },
                        onOpenApp = ::openVirtualApp,
                        onDismiss = { showQuickSettings = false },
                    )
                } else {
                    QuickSettingsShadeOverlay(
                        nowTime = nowTime,
                        nowDate = nowDate,
                        roleName = roleName,
                        box = box,
                        style = style,
                        wifiOn = wifiOn,
                        dndOn = dndOn,
                        onToggleWifi = { wifiOn = !wifiOn },
                        onToggleDnd = { dndOn = !dndOn },
                        onSelectStyle = { styleIdx = it },
                        onSwitchToIOS = { switchOSStyle(VirtualPhoneOSStyle.IOS) },
                        onOpenApp = ::openVirtualApp,
                        onDismiss = { showQuickSettings = false },
                    )
                }
            }

            // 上滑搜索 / 应用抽屉（iOS Spotlight 资源库 vs 原生安卓抽屉）
            PhoneShadeVisibility(
                visible = showAppDrawer,
                enter = slideInVertically(
                    initialOffsetY = { it },
                    animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
                ) + fadeIn(),
                exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
            ) {
                if (isIOS) {
                    IosSpotlightOverlay(
                        box = box,
                        onOpenApp = ::openVirtualApp,
                        onDismiss = { showAppDrawer = false },
                    )
                } else {
                    AppDrawerOverlay(
                        box = box,
                        onOpenApp = ::openVirtualApp,
                        onDismiss = { showAppDrawer = false },
                        onOpenGroupChats = onOpenGroupChats,
                    )
                }
            }
        }
    }
}

@Composable
private fun AndroidStatusBar(
    nowTime: String,
    wifiOn: Boolean,
    darkInk: Boolean,
    onOpenQuickSettings: () -> Unit,
) {
    val ink = if (darkInk) Color.Black.copy(alpha = 0.78f) else Color.White.copy(alpha = 0.90f)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenQuickSettings)
            .padding(horizontal = 20.dp, vertical = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(nowTime, color = ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.weight(1f))
            Text("5G", color = ink, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            if (wifiOn) {
                Spacer(Modifier.width(5.dp))
                Icon(Icons.Rounded.Wifi, null, tint = ink, modifier = Modifier.size(13.dp))
            }
            Spacer(Modifier.width(6.dp))
            Text("98%", color = ink, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        }
        Box(
            modifier = Modifier
                .size(14.dp)
                .align(Alignment.Center)
                .clip(CircleShape)
                .background(Color.Black)
        )
    }
}

@Composable
private fun IosDepthWallpaper(style: WallpaperStyle) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(style.iosTop, style.iosMid, style.iosBottom)
                )
            )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(style.iosGlowA.copy(alpha = 0.50f), Color.Transparent),
                        center = Offset(720f, 340f),
                        radius = 620f,
                    )
                )
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(style.iosGlowB.copy(alpha = 0.44f), Color.Transparent),
                        center = Offset(160f, 1120f),
                        radius = 680f,
                    )
                )
        )
    }
}

@Composable
private fun IosDynamicIslandStatusBar(
    nowTime: String,
    wifiOn: Boolean,
    lightInk: Boolean,
    expanded: Boolean,
    roleName: String,
    onTapIsland: () -> Unit,
    onOpenControlCenter: () -> Unit,
) {
    val ink = if (lightInk) Color.White.copy(alpha = 0.94f) else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.86f)
    val islandWidth by animateDpAsState(
        targetValue = if (expanded) 132.dp else 94.dp,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        label = "islandWidth",
    )
    val islandHeight by animateDpAsState(
        targetValue = if (expanded) 30.dp else 25.dp,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow),
        label = "islandHeight",
    )

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenControlCenter)
            .padding(horizontal = 20.dp, vertical = 9.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(nowTime, color = ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text("5G", color = ink, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            if (wifiOn) {
                Spacer(Modifier.width(5.dp))
                Icon(Icons.Rounded.Wifi, null, tint = ink, modifier = Modifier.size(13.dp))
            }
            Spacer(Modifier.width(5.dp))
            Text("98%", color = ink, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        }
        Row(
            modifier = Modifier
                .align(Alignment.Center)
                .width(islandWidth)
                .height(islandHeight)
                .clip(CircleShape)
                .background(Color.Black)
                .clickable(onClick = onTapIsland)
                .padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            if (expanded) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF34C759))
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "${roleName.ifBlank { "TA" }} 在线",
                    color = Color.White.copy(alpha = 0.92f),
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Spacer(Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF151C2E))
                )
            }
        }
    }
}

@Composable
private fun IosPhoneHome(
    roleName: String,
    weekday: String,
    dayNumber: String,
    box: VirtualPhoneBox,
    onOpenApp: (VirtualPhoneApp) -> Unit,
    onOpenSpotlight: () -> Unit,
) {
    val latestMemo = box.memos.firstOrNull()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(10.dp))

        // iOS 2×2 双卡片小组件（左：白色日历卡；右：磨砂深色备忘/状态卡）
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .height(132.dp)
                    .shadow(6.dp, RoundedCornerShape(22.dp))
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color.White.copy(alpha = 0.94f))
                    .clickable { onOpenApp(VirtualPhoneApp.MEMOS) }
                    .padding(14.dp),
            ) {
                Text(
                    text = weekday,
                    color = Color(0xFFFF3B30),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = dayNumber,
                    color = Color.Black.copy(alpha = 0.88f),
                    fontSize = 36.sp,
                    fontWeight = FontWeight.Light,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    text = "${roleName.ifBlank { "TA" }} 的日程",
                    color = Color.Black.copy(alpha = 0.56f),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${box.smsThreads.size} 段短信 · ${box.memos.size} 备忘",
                    color = Color.Black.copy(alpha = 0.44f),
                    fontSize = 10.sp,
                    maxLines = 1,
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .height(132.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color.Black.copy(alpha = 0.28f))
                    .border(0.8.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(22.dp))
                    .clickable { onOpenApp(VirtualPhoneApp.MEMOS) }
                    .padding(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (latestMemo != null) Icons.Rounded.EditNote else Icons.Rounded.Favorite,
                        contentDescription = null,
                        tint = if (latestMemo != null) Color(0xFFFFCC00) else Color(0xFFFF375F),
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = if (latestMemo != null) "备忘录" else "状态",
                        color = Color.White.copy(alpha = 0.88f),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                Spacer(Modifier.height(6.dp))
                if (latestMemo != null) {
                    Text(
                        text = latestMemo.title.ifBlank { "随手记" },
                        color = Color.White,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = latestMemo.body,
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 11.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Text(
                        text = "72 BPM",
                        color = Color.White,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "平静 · 今天很安静",
                        color = Color.White.copy(alpha = 0.74f),
                        fontSize = 11.5.sp,
                    )
                }
            }
        }

        Spacer(Modifier.height(24.dp))

        // iOS 圆角矩形（Squircle）应用网格
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            IosSquircleIcon(
                title = "信息",
                icon = Icons.Rounded.Sms,
                topColor = Color(0xFF34C759),
                bottomColor = Color(0xFF20A545),
                iconTint = Color.White,
                badgeCount = box.smsThreads.size,
                showLabel = true,
            ) { onOpenApp(VirtualPhoneApp.SMS) }

            IosSquircleIcon(
                title = "小店",
                icon = Icons.Rounded.Storefront,
                topColor = Color(0xFFFF9F0A),
                bottomColor = Color(0xFFFF6B00),
                iconTint = Color.White,
                badgeCount = box.listings.size,
                showLabel = true,
            ) { onOpenApp(VirtualPhoneApp.LISTINGS) }

            IosSquircleIcon(
                title = "备忘录",
                icon = Icons.Rounded.EditNote,
                topColor = Color(0xFFFFD43B),
                bottomColor = Color(0xFFF5A623),
                iconTint = Color(0xFF3B2900),
                badgeCount = box.memos.size,
                showLabel = true,
            ) { onOpenApp(VirtualPhoneApp.MEMOS) }

            IosSquircleIcon(
                title = "市场",
                icon = Icons.Rounded.Shop,
                topColor = Color(0xFF0A84FF),
                bottomColor = Color(0xFF0060DF),
                iconTint = Color.White,
                badgeCount = 0,
                showLabel = true,
            ) { onOpenApp(VirtualPhoneApp.MARKET) }
        }

        Spacer(Modifier.weight(1f))

        // iOS 标志性悬浮小「搜索」胶囊
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .height(40.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = 0.22f))
                .border(0.7.dp, Color.White.copy(alpha = 0.20f), CircleShape)
                .clickable(onClick = onOpenSpotlight)
                .padding(horizontal = 14.dp),
        ) {
            Icon(Icons.Rounded.Search, null, tint = Color.White.copy(alpha = 0.92f), modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(4.dp))
            Text("搜索", color = Color.White.copy(alpha = 0.92f), fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
        }

        Spacer(Modifier.height(12.dp))

        // iOS 半透明毛玻璃悬浮 Dock
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .background(Color.White.copy(alpha = 0.22f))
                .border(0.8.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(28.dp))
                .padding(horizontal = 14.dp, vertical = 11.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            IosSquircleIcon(
                title = "信息",
                icon = Icons.Rounded.Sms,
                topColor = Color(0xFF34C759),
                bottomColor = Color(0xFF20A545),
                iconTint = Color.White,
                badgeCount = box.smsThreads.size,
                showLabel = false,
            ) { onOpenApp(VirtualPhoneApp.SMS) }

            IosSquircleIcon(
                title = "日记",
                icon = Icons.Rounded.EditNote,
                topColor = Color(0xFF8E8E93),
                bottomColor = Color(0xFF636366),
                iconTint = Color.White,
                badgeCount = 0,
                showLabel = false,
            ) { onOpenApp(VirtualPhoneApp.DIARY) }

            IosSquircleIcon(
                title = "备忘录",
                icon = Icons.Rounded.EditNote,
                topColor = Color(0xFFFFD43B),
                bottomColor = Color(0xFFF5A623),
                iconTint = Color(0xFF3B2900),
                badgeCount = 0,
                showLabel = false,
            ) { onOpenApp(VirtualPhoneApp.MEMOS) }

            IosSquircleIcon(
                title = "搜索",
                icon = Icons.Rounded.Search,
                topColor = Color(0xFF0A84FF),
                bottomColor = Color(0xFF0060DF),
                iconTint = Color.White,
                badgeCount = 0,
                showLabel = false,
            ) { onOpenApp(VirtualPhoneApp.AI) }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun IosSquircleIcon(
    title: String,
    icon: ImageVector,
    topColor: Color,
    bottomColor: Color,
    iconTint: Color,
    badgeCount: Int,
    showLabel: Boolean,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.88f else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
        label = "iosIconBounce",
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .scale(scale)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
    ) {
        Box {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .shadow(5.dp, RoundedCornerShape(14.dp))
                    .clip(RoundedCornerShape(14.dp))
                    .background(Brush.verticalGradient(listOf(topColor, bottomColor))),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = title, tint = iconTint, modifier = Modifier.size(27.dp))
            }
            if (badgeCount > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(x = 4.dp, y = (-4).dp)
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFFF3B30)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (badgeCount > 9) "9+" else "$badgeCount",
                        color = Color.White,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        if (showLabel) {
            Spacer(Modifier.height(6.dp))
            Text(title, color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

@Composable
private fun IosControlCenterOverlay(
    nowTime: String,
    roleName: String,
    box: VirtualPhoneBox,
    style: WallpaperStyle,
    wifiOn: Boolean,
    bluetoothOn: Boolean,
    airplaneOn: Boolean,
    rotationLocked: Boolean,
    dndOn: Boolean,
    brightness: Float,
    volume: Float,
    onToggleWifi: () -> Unit,
    onToggleBluetooth: () -> Unit,
    onToggleAirplane: () -> Unit,
    onToggleRotationLock: () -> Unit,
    onToggleDnd: () -> Unit,
    onChangeBrightness: (Float) -> Unit,
    onChangeVolume: (Float) -> Unit,
    onSelectStyle: (Int) -> Unit,
    onSwitchToAndroid: () -> Unit,
    onOpenApp: (VirtualPhoneApp) -> Unit,
    onDismiss: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xE00C1018))
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(nowTime, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Text("5G  98%", color = Color.White.copy(alpha = 0.84f), fontSize = 11.sp)
        }

        // 第一行：左侧 2×2 连接卡片 + 右侧 2×2 角色状态卡
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .height(128.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color.White.copy(alpha = 0.14f))
                    .padding(12.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    CcRoundToggle(Icons.Rounded.AirplanemodeActive, airplaneOn, Color(0xFFFF9500), onToggleAirplane)
                    CcRoundToggle(Icons.Rounded.CellTower, !airplaneOn, Color(0xFF34C759), onToggleAirplane)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    CcRoundToggle(Icons.Rounded.Wifi, wifiOn && !airplaneOn, Color(0xFF0A84FF), onToggleWifi)
                    CcRoundToggle(Icons.Rounded.Bluetooth, bluetoothOn, Color(0xFF0A84FF), onToggleBluetooth)
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .height(128.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color.White.copy(alpha = 0.14f))
                    .clickable { onOpenApp(VirtualPhoneApp.SMS) }
                    .padding(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = roleName.ifBlank { "TA" },
                        color = Color.White,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(Icons.Rounded.Sms, null, tint = Color.White.copy(alpha = 0.65f), modifier = Modifier.size(14.dp))
                }
                Text("虚拟手机空间", color = Color.White.copy(alpha = 0.62f), fontSize = 11.sp)
                Spacer(Modifier.weight(1f))
                Text(
                    text = if (box.smsThreads.isNotEmpty()) "${box.smsThreads.size} 段虚构短信" else "暂无未读消息",
                    color = Color.White.copy(alpha = 0.88f),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        // 第二行：左侧旋转锁/专注模式 + 右侧两根真实可拖动 iOS 竖向亮度/音量条
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(58.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(if (rotationLocked) Color.White else Color.White.copy(alpha = 0.14f))
                            .clickable(onClick = onToggleRotationLock),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (rotationLocked) Icons.Rounded.ScreenLockRotation else Icons.Rounded.ScreenRotation,
                            contentDescription = "旋转锁",
                            tint = if (rotationLocked) Color(0xFFFF3B30) else Color.White,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(58.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(if (dndOn) Color.White else Color.White.copy(alpha = 0.14f))
                            .clickable(onClick = onToggleDnd),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DarkMode,
                            contentDescription = "勿扰",
                            tint = if (dndOn) Color(0xFF5856D6) else Color.White,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(if (dndOn) Color.White else Color.White.copy(alpha = 0.14f))
                        .clickable(onClick = onToggleDnd)
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(CircleShape)
                            .background(if (dndOn) Color(0xFF5856D6) else Color.White.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.DarkMode, null, tint = Color.White, modifier = Modifier.size(16.dp))
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (dndOn) "勿扰专注" else "专注模式",
                        color = if (dndOn) Color.Black else Color.White,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }

            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                IosVerticalSlider(
                    icon = Icons.Rounded.BrightnessHigh,
                    value = brightness,
                    onValueChange = onChangeBrightness,
                    modifier = Modifier.weight(1f),
                )
                IosVerticalSlider(
                    icon = Icons.Rounded.VolumeUp,
                    value = volume,
                    onValueChange = onChangeVolume,
                    modifier = Modifier.weight(1f),
                )
            }
        }

        // 壁纸配色圆点 + 切回安卓快捷按钮
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(Color.White.copy(alpha = 0.12f))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                WallpaperStyle.entries.forEachIndexed { idx, opt ->
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .background(opt.swatch)
                            .border(if (opt == style) 2.2.dp else 0.dp, Color.White, CircleShape)
                            .clickable { onSelectStyle(idx) }
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.16f))
                    .clickable(onClick = onSwitchToAndroid)
                    .padding(horizontal = 11.dp, vertical = 6.dp),
            ) {
                Icon(Icons.Rounded.PhoneAndroid, null, tint = Color.White, modifier = Modifier.size(13.dp))
                Spacer(Modifier.width(4.dp))
                Text("切回安卓", color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
            }
        }

        Spacer(Modifier.weight(1f))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onDismiss)
                .padding(vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .width(116.dp)
                    .height(4.5.dp)
                    .clip(RoundedCornerShape(99.dp))
                    .background(Color.White.copy(alpha = 0.65f))
            )
        }
    }
}

@Composable
private fun CcRoundToggle(
    icon: ImageVector,
    active: Boolean,
    activeColor: Color,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(if (active) activeColor else Color.White.copy(alpha = 0.16f))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun IosVerticalSlider(
    icon: ImageVector,
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    var heightPx by remember { mutableIntStateOf(1) }
    Box(
        modifier = modifier
            .height(128.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(Color.White.copy(alpha = 0.16f))
            .onSizeChanged { heightPx = it.height.coerceAtLeast(1) }
            .pointerInput(value) {
                detectVerticalDragGestures { _, dragAmount ->
                    val delta = -dragAmount / heightPx.toFloat()
                    onValueChange((value + delta).coerceIn(0.12f, 1f))
                }
            },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(value.coerceIn(0.12f, 1f))
                .background(Color.White.copy(alpha = 0.92f))
        )
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (value > 0.28f) Color.Black.copy(alpha = 0.68f) else Color.White.copy(alpha = 0.88f),
            modifier = Modifier
                .padding(bottom = 14.dp)
                .size(18.dp),
        )
    }
}

@Composable
private fun IosSpotlightOverlay(
    box: VirtualPhoneBox,
    onOpenApp: (VirtualPhoneApp) -> Unit,
    onDismiss: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xDE10141D))
            .padding(top = 24.dp, start = 18.dp, end = 18.dp, bottom = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color.White.copy(alpha = 0.16f))
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Search, null, tint = Color.White.copy(alpha = 0.78f), modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(8.dp))
            Text("搜索 App", color = Color.White.copy(alpha = 0.68f), fontSize = 14.sp, modifier = Modifier.weight(1f))
            Text(
                text = "取消",
                color = Color(0xFF64B5F6),
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.clickable(onClick = onDismiss),
            )
        }
        Spacer(Modifier.height(26.dp))
        val spotlightApps = listOf(
            VirtualPhoneApp.SMS, VirtualPhoneApp.LISTINGS, VirtualPhoneApp.MEMOS,
            VirtualPhoneApp.DIARY, VirtualPhoneApp.WISHES, VirtualPhoneApp.HEART,
            VirtualPhoneApp.AGENT, VirtualPhoneApp.AI, VirtualPhoneApp.CONTACTS,
            VirtualPhoneApp.STOCKS, VirtualPhoneApp.ATTIC,
        ).filter { isAppInstalled(box, it) } + VirtualPhoneApp.MARKET
        spotlightApps.chunked(4).forEach { rowApps ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                rowApps.forEach { app ->
                    IosSquircleIcon(app.shortLabel(), app.icon(), app.tint(), app.tint().copy(alpha = 0.7f), Color.White, 0, true) {
                        onOpenApp(app)
                    }
                }
                repeat(4 - rowApps.size) { Spacer(Modifier.width(64.dp)) }
            }
            Spacer(Modifier.height(14.dp))
        }
        Spacer(Modifier.weight(1f))
        Box(
            modifier = Modifier
                .width(116.dp)
                .height(4.5.dp)
                .clip(RoundedCornerShape(99.dp))
                .background(Color.White.copy(alpha = 0.65f))
                .clickable(onClick = onDismiss)
        )
    }
}

@Composable
private fun PhoneShadeVisibility(
    visible: Boolean,
    enter: androidx.compose.animation.EnterTransition,
    exit: androidx.compose.animation.ExitTransition,
    content: @Composable () -> Unit,
) {
    androidx.compose.animation.AnimatedVisibility(
        visible = visible,
        enter = enter,
        exit = exit,
    ) {
        content()
    }
}

@Composable
private fun NativePhoneHome(
    roleName: String,
    nowTime: String,
    nowDate: String,
    box: VirtualPhoneBox,
    style: WallpaperStyle,
    onOpenApp: (VirtualPhoneApp) -> Unit,
    onOpenDrawer: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
    ) {
        Spacer(Modifier.height(10.dp))
        // 左上角裸字日期速览（无厚重卡片框）
        Text(
            text = nowDate,
            color = Color.White,
            fontSize = 21.sp,
            fontWeight = FontWeight.Normal,
        )
        Text(
            text = roleName.ifBlank { "TA" },
            color = Color.White.copy(alpha = 0.85f),
            fontSize = 13.sp,
        )

        Spacer(Modifier.height(16.dp))

        // 单行极简悬浮小组件
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(24.dp))
                    .background(style.widgetSurface.copy(alpha = 0.93f))
                    .clickable { onOpenApp(VirtualPhoneApp.MEMOS) }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Text(
                    text = nowTime,
                    color = style.activeTileInk,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = box.memos.firstOrNull()?.title?.ifBlank { "今天没什么待办" } ?: "今天没什么待办",
                    color = style.activeTileInk.copy(alpha = 0.74f),
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Column(
                modifier = Modifier
                    .width(96.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(style.activeTileFill.copy(alpha = 0.95f))
                    .padding(horizontal = 14.dp, vertical = 11.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Favorite,
                    contentDescription = null,
                    tint = Color(0xFFD93D5C),
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.height(2.dp))
                Text("72", color = style.activeTileInk, fontSize = 23.sp, fontWeight = FontWeight.SemiBold)
                Text("平静", color = style.activeTileInk.copy(alpha = 0.72f), fontSize = 11.sp)
            }
        }

        Spacer(Modifier.weight(1f))

        // 桌面纯圆形图标行（无底框、无冗余副标题）；按安装状态显示，市场常驻。
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            if (isAppInstalled(box, VirtualPhoneApp.SMS)) {
                CircularAppIcon("短信", Icons.Rounded.Sms, Color(0xFF2473EB), box.smsThreads.size, showLabel = true) {
                    onOpenApp(VirtualPhoneApp.SMS)
                }
            }
            if (isAppInstalled(box, VirtualPhoneApp.LISTINGS)) {
                CircularAppIcon("小店", Icons.Rounded.Storefront, Color(0xFFE67026), box.listings.size, showLabel = true) {
                    onOpenApp(VirtualPhoneApp.LISTINGS)
                }
            }
            if (isAppInstalled(box, VirtualPhoneApp.MEMOS)) {
                CircularAppIcon("备忘录", Icons.Rounded.EditNote, Color(0xFFDB9414), box.memos.size, showLabel = true) {
                    onOpenApp(VirtualPhoneApp.MEMOS)
                }
            }
            CircularAppIcon("市场", Icons.Rounded.Shop, Color(0xFF1A73E8), 0, showLabel = true) {
                onOpenApp(VirtualPhoneApp.MARKET)
            }
        }

        Spacer(Modifier.height(22.dp))

        // 底部纯白搜索胶囊栏
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(46.dp)
                .shadow(4.dp, CircleShape)
                .clip(CircleShape)
                .background(Color(0xFFF3F5F7))
                .clickable(onClick = onOpenDrawer)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = "搜索",
                tint = Color(0xFF4285F4),
                modifier = Modifier.size(19.dp),
            )
            Spacer(Modifier.width(12.dp))
            Text(
                text = "搜索应用",
                color = Color.Black.copy(alpha = 0.45f),
                fontSize = 13.sp,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = Icons.Rounded.Mic,
                contentDescription = null,
                tint = Color(0xFF34A853),
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun CircularAppIcon(
    title: String,
    icon: ImageVector,
    tint: Color,
    badgeCount: Int,
    showLabel: Boolean,
    labelColor: Color = Color.White.copy(alpha = 0.94f),
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.88f else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
        label = "iconBounce",
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .scale(scale)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
    ) {
        Box {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .shadow(3.dp, CircleShape)
                    .clip(CircleShape)
                    .background(Color.White),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = title, tint = tint, modifier = Modifier.size(25.dp))
            }
            if (badgeCount > 0) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(19.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFE5433E)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (badgeCount > 9) "9+" else "$badgeCount",
                        color = Color.White,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        if (showLabel) {
            Spacer(Modifier.height(6.dp))
            Text(title, color = labelColor, fontSize = 11.5.sp, maxLines = 1)
        }
    }
}

@Composable
private fun QuickSettingsShadeOverlay(
    nowTime: String,
    nowDate: String,
    roleName: String,
    box: VirtualPhoneBox,
    style: WallpaperStyle,
    wifiOn: Boolean,
    dndOn: Boolean,
    onToggleWifi: () -> Unit,
    onToggleDnd: () -> Unit,
    onSelectStyle: (Int) -> Unit,
    onSwitchToIOS: () -> Unit,
    onOpenApp: (VirtualPhoneApp) -> Unit,
    onDismiss: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.96f))
            .padding(top = 14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("$nowTime  $nowDate", color = Color.White, fontSize = 13.sp)
            Spacer(Modifier.weight(1f))
            Text("5G  98%", color = Color.White.copy(alpha = 0.85f), fontSize = 11.sp)
        }
        Spacer(Modifier.height(14.dp))

        // 2×2 药丸形快捷磁贴 + 4色圆点 + 切换 iPhone
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                QuickTilePill("无线网络", if (wifiOn) "已连接" else "关闭", Icons.Rounded.Wifi, wifiOn, style, Modifier.weight(1f), onToggleWifi)
                QuickTilePill("勿扰模式", if (dndOn) "开启" else "关闭", Icons.Rounded.DoNotDisturbOn, dndOn, style, Modifier.weight(1f), onToggleDnd)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF28292D))
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    WallpaperStyle.entries.forEachIndexed { idx, opt ->
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(opt.swatch)
                                .border(
                                    width = if (opt == style) 2.5.dp else 0.dp,
                                    color = Color.White,
                                    shape = CircleShape,
                                )
                                .clickable { onSelectStyle(idx) }
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.14f))
                        .clickable(onClick = onSwitchToIOS)
                        .padding(horizontal = 11.dp, vertical = 6.dp),
                ) {
                    Icon(Icons.Rounded.PhoneIphone, null, tint = Color.White, modifier = Modifier.size(13.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("切换 iPhone", color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        // 浅灰圆角通知抽屉
        Column(
            modifier = Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .background(Color(0xFFE6E8EC))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val latestSms = box.smsThreads.firstOrNull()
            val latestMemo = box.memos.firstOrNull()
            if (latestSms != null) {
                NotificationTile("短信 · ${latestSms.partnerName}", latestSms.previewText.ifBlank { "新的消息" }, Icons.Rounded.Sms, Color(0xFF2473EB)) {
                    onOpenApp(VirtualPhoneApp.SMS)
                }
            }
            if (latestMemo != null) {
                NotificationTile("备忘录 · ${latestMemo.title}", latestMemo.body, Icons.Rounded.EditNote, Color(0xFFDB9414)) {
                    onOpenApp(VirtualPhoneApp.MEMOS)
                }
            }
            if (latestSms == null && latestMemo == null) {
                NotificationTile("${roleName.ifBlank { "TA" }} 的手机", "暂无新通知", Icons.Rounded.NotificationsNone, Color(0xFF5A6B8C)) {
                    onDismiss()
                }
            }
            Spacer(Modifier.weight(1f))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.85f))
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 24.dp, vertical = 9.dp)
                ) {
                    Text("收起", color = Color.Black.copy(alpha = 0.78f), fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
private fun QuickTilePill(
    title: String,
    subtitle: String,
    icon: ImageVector,
    active: Boolean,
    style: WallpaperStyle,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier = modifier
            .height(58.dp)
            .clip(CircleShape)
            .background(if (active) style.activeTileFill else Color(0xFF28292D))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = title, tint = if (active) style.activeTileInk else Color.White, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, color = if (active) style.activeTileInk else Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = if (active) style.activeTileInk.copy(alpha = 0.74f) else Color.White.copy(alpha = 0.58f), fontSize = 10.5.sp)
        }
    }
}

@Composable
private fun NotificationTile(
    title: String,
    body: String,
    icon: ImageVector,
    tint: Color,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Color.White.copy(alpha = 0.86f))
            .clickable(onClick = onClick)
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Text(title, color = Color.Black.copy(alpha = 0.88f), fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(4.dp))
        Text(body, color = Color.Black.copy(alpha = 0.65f), fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun AppDrawerOverlay(
    box: VirtualPhoneBox,
    onOpenApp: (VirtualPhoneApp) -> Unit,
    onDismiss: () -> Unit,
    onOpenGroupChats: (() -> Unit)? = null,
) {
    // 已安装的应用（市场常驻），按目录顺序排列。
    val installedApps = listOf(
        VirtualPhoneApp.SMS, VirtualPhoneApp.LISTINGS, VirtualPhoneApp.MEMOS,
        VirtualPhoneApp.DIARY, VirtualPhoneApp.WISHES, VirtualPhoneApp.HEART,
        VirtualPhoneApp.AGENT, VirtualPhoneApp.AI, VirtualPhoneApp.CONTACTS,
        VirtualPhoneApp.STOCKS, VirtualPhoneApp.ATTIC,
    ).filter { isAppInstalled(box, it) } + VirtualPhoneApp.MARKET

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFE7E8EC))
            .padding(top = 22.dp, start = 18.dp, end = 18.dp, bottom = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(46.dp)
                .clip(CircleShape)
                .background(Color.White)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Search, contentDescription = null, tint = Color(0xFF4285F4), modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Text("全部应用", color = Color.Black.copy(alpha = 0.55f), fontSize = 13.sp, modifier = Modifier.weight(1f))
            Text(
                text = "返回",
                color = Color(0xFF2473EB),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.clickable(onClick = onDismiss),
            )
        }
        Spacer(Modifier.height(22.dp))
        // 每行 4 个图标，自动换行；安装/卸载后即时增减。
        installedApps.chunked(4).forEach { rowApps ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                rowApps.forEach { app ->
                    CircularAppIcon(app.shortLabel(), app.icon(), app.tint(), 0, showLabel = true, labelColor = Color.Black.copy(alpha = 0.84f)) {
                        onOpenApp(app)
                    }
                }
                // 末行不足 4 个时用空位补齐，保持对齐。
                repeat(4 - rowApps.size) { Spacer(Modifier.width(64.dp)) }
            }
            Spacer(Modifier.height(16.dp))
        }
        if (onOpenGroupChats != null) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                CircularAppIcon("群聊", Icons.Rounded.Sms, Color(0xFF7B61C9), 0, showLabel = true, labelColor = Color.Black.copy(alpha = 0.84f)) {
                    onOpenGroupChats()
                }
                repeat(3) { Spacer(Modifier.width(64.dp)) }
            }
            Spacer(Modifier.height(16.dp))
        }
        Spacer(Modifier.weight(1f))
        Box(
            modifier = Modifier
                .width(108.dp)
                .height(4.dp)
                .clip(RoundedCornerShape(99.dp))
                .background(Color.Black.copy(alpha = 0.35f))
                .clickable(onClick = onDismiss)
        )
    }
}

@Composable
private fun PhoneInnerAppSheet(
    title: String,
    subtitle: String,
    headerBg: Color,
    isIOS: Boolean,
    onHome: () -> Unit,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(if (isIOS) MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f) else headerBg.copy(alpha = 0.55f))
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isIOS) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(onClick = onHome)
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.ArrowBack,
                        contentDescription = "返回桌面",
                        tint = Color(0xFF007AFF),
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(2.dp))
                    Text("桌面", color = Color(0xFF007AFF), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
                Spacer(Modifier.width(10.dp))
            } else {
                IconButton(onClick = onHome, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Rounded.Home, contentDescription = "回到桌面")
                }
                Spacer(Modifier.width(6.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            content()
        }
    }
}

@Composable
private fun SmsTab(vm: VirtualPhoneViewModel, box: VirtualPhoneBox, eligibility: VirtualPhoneSmsEligibility) {
    val busy by vm.busy.collectAsState()
    val settings by vm.settings.collectAsState()
    val partnerNames by vm.partnerNames.collectAsState()
    var showAddThread by remember { mutableStateOf(false) }
    var activeThread by remember { mutableStateOf<Long?>(null) }
    Column(Modifier.fillMaxSize()) {
        when (eligibility) {
            is VirtualPhoneSmsEligibility.BlockedMissingWorld ->
                Text("需要先把该角色加入一个世界观，才能生成虚构短信。", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            is VirtualPhoneSmsEligibility.BlockedMissingRelations ->
                Text("「${eligibility.worldTitle}」里还没有与该角色的关系连线，先去世界观添加关系。", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            is VirtualPhoneSmsEligibility.Ready -> {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = { showAddThread = true }) { Text("+ 新建虚构短信会话") }
                    Spacer(Modifier.weight(1f))
                    TextButton(onClick = { vm.setAutoSmsUpdate(!settings.allowAutoSmsUpdate) }) {
                        Text(if (settings.allowAutoSmsUpdate) "自动更新：开" else "自动更新：关")
                    }
                }
            }
        }
        val thread = activeThread?.let { id -> box.smsThreads.firstOrNull { it.id == id } }
        if (thread != null) {
            SmsThreadView(vm, thread, busy = busy, onBack = { activeThread = null })
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(16.dp)) {
                items(box.smsThreads, key = { it.id }) { t ->
                    Row(
                        Modifier.fillMaxWidth().clickable { activeThread = t.id }.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(t.partnerName.ifBlank { "群友" }, fontWeight = FontWeight.SemiBold)
                            Text(t.previewText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { vm.deleteSmsThread(t.id) }) { Icon(Icons.Rounded.DeleteOutline, "删除") }
                    }
                }
            }
        }
    }
    if (showAddThread && eligibility is VirtualPhoneSmsEligibility.Ready) {
        AlertDialog(
            onDismissRequest = { showAddThread = false },
            title = { Text("选择世界观关系伙伴") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        "只有与 TA 建立了世界观关系的角色才能互发虚构短信。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    eligibility.partnerRoleIds.forEach { pid ->
                        val name = partnerNames[pid] ?: "伙伴 #$pid"
                        TextButton(onClick = {
                            vm.addSmsThread(name, pid)
                            showAddThread = false
                        }) { Text(name) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { showAddThread = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun SmsThreadView(
    vm: VirtualPhoneViewModel,
    thread: com.luma.local.domain.VirtualSmsThread,
    busy: Boolean,
    onBack: () -> Unit,
) {
    var draft by remember { mutableStateOf("") }
    var incoming by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← 会话列表") }
            Text(thread.partnerName, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            TextButton(enabled = !busy, onClick = { vm.generateSms(thread.partnerRoleId) }) {
                Text(if (busy) "生成中…" else "AI 生成往来")
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(thread.messages, key = { it.id }) { msg ->
                Column(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalAlignment = if (msg.isIncoming) Alignment.Start else Alignment.End,
                ) {
                    Text(
                        text = msg.text,
                        color = if (msg.isIncoming) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (msg.isIncoming) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.primary)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            msg.senderName,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                        )
                        IconButton(onClick = { vm.writeSmsToMemory(thread.id, msg.id) }, modifier = Modifier.size(28.dp)) {
                            Icon(
                                if (msg.writtenToMemory == true) Icons.Rounded.CheckCircle else Icons.Rounded.EditNote,
                                if (msg.writtenToMemory == true) "已写入记忆" else "写入记忆",
                                tint = if (msg.writtenToMemory == true) Color(0xFF1FA347) else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                        IconButton(onClick = { vm.deleteSmsMessage(thread.id, msg.id) }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Rounded.DeleteOutline, "删除这条", modifier = Modifier.size(15.dp))
                        }
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(value = draft, onValueChange = { draft = it.take(200) }, modifier = Modifier.weight(1f), placeholder = { Text("以 TA 的身份回一句…") }, singleLine = true)
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = { incoming = !incoming }) { Text(if (incoming) "对方发" else "TA 发") }
            Button(onClick = { vm.addSmsMessage(thread.id, draft, incoming); draft = "" }, enabled = draft.isNotBlank()) { Text("发送") }
        }
    }
}

@Composable
private fun ListingTab(vm: VirtualPhoneViewModel, box: VirtualPhoneBox) {
    val busy by vm.busy.collectAsState()
    var showAdd by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { showAdd = true }) { Text("+ 新增虚构二手物品") }
            Spacer(Modifier.weight(1f))
            TextButton(enabled = !busy, onClick = { vm.generateListings() }) {
                Text(if (busy) "生成中…" else "AI 上架")
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(16.dp)) {
            items(box.listings, key = { it.id }) { item ->
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${item.title} · ${item.priceText}（${item.condition}）", fontWeight = FontWeight.SemiBold)
                        if (item.story.isNotBlank()) Text(item.story, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { vm.deleteListing(item.id) }) { Icon(Icons.Rounded.DeleteOutline, "删除") }
                }
            }
        }
    }
    if (showAdd) {
        var title by remember { mutableStateOf("") }
        var price by remember { mutableStateOf("") }
        var condition by remember { mutableStateOf("九成新") }
        var story by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("新增虚构二手") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("物品名称") })
                    OutlinedTextField(value = price, onValueChange = { price = it }, label = { Text("标价（仅供展示）") })
                    OutlinedTextField(value = condition, onValueChange = { condition = it }, label = { Text("成色") })
                    OutlinedTextField(value = story, onValueChange = { story = it }, label = { Text("背后故事") })
                }
            },
            confirmButton = { TextButton(onClick = { vm.addListing(title, price, condition, story); showAdd = false }) { Text("保存") } },
            dismissButton = { TextButton(onClick = { showAdd = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun MemoTab(vm: VirtualPhoneViewModel, box: VirtualPhoneBox) {
    val busy by vm.busy.collectAsState()
    var showAdd by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<com.luma.local.domain.VirtualMemo?>(null) }
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { showAdd = true }) { Text("+ 新建备忘") }
            Spacer(Modifier.weight(1f))
            TextButton(enabled = !busy, onClick = { vm.generateMemo() }) {
                Text(if (busy) "生成中…" else "AI 写一条")
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(16.dp)) {
            items(box.memos, key = { it.id }) { memo ->
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("[${memo.category.title}] ${memo.title}", fontWeight = FontWeight.SemiBold)
                        Text(memo.body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = { editing = memo }) { Icon(Icons.Rounded.EditNote, "编辑") }
                    IconButton(onClick = { vm.deleteMemo(memo.id) }) { Icon(Icons.Rounded.DeleteOutline, "删除") }
                }
            }
        }
    }
    editing?.let { memo ->
        var title by remember(memo.id) { mutableStateOf(memo.title) }
        var body by remember(memo.id) { mutableStateOf(memo.body) }
        var category by remember(memo.id) { mutableStateOf(memo.category) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text("编辑备忘") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        VirtualMemoCategory.entries.forEach { cat ->
                            TextButton(onClick = { category = cat }) { Text(if (category == cat) "● ${cat.title}" else cat.title) }
                        }
                    }
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("标题") })
                    OutlinedTextField(value = body, onValueChange = { body = it }, label = { Text("内容") }, minLines = 3)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.updateMemo(memo.copy(title = title.trim().take(80), body = body.trim().take(4000), category = category, updatedAt = System.currentTimeMillis()))
                    editing = null
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("取消") } },
        )
    }
    if (showAdd) {
        var title by remember { mutableStateOf("") }
        var body by remember { mutableStateOf("") }
        var category by remember { mutableStateOf(VirtualMemoCategory.MISC) }
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("新建角色备忘") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        VirtualMemoCategory.entries.forEach { cat ->
                            TextButton(onClick = { category = cat }) { Text(if (category == cat) "● ${cat.title}" else cat.title) }
                        }
                    }
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("标题") })
                    OutlinedTextField(value = body, onValueChange = { body = it }, label = { Text("内容") })
                }
            },
            confirmButton = { TextButton(onClick = { vm.addMemo(title, body, category); showAdd = false }) { Text("保存") } },
            dismissButton = { TextButton(onClick = { showAdd = false }) { Text("取消") } },
        )
    }
}

// ---- 新增四个 App：日记 / 心愿单 / 心率 / 小智能体（对齐 iOS VirtualPhoneScreens）----

@Composable
private fun DiaryTab(vm: VirtualPhoneViewModel, box: VirtualPhoneBox) {
    val busy by vm.busy.collectAsState()
    var showAdd by remember { mutableStateOf(false) }
    var editingDiary by remember { mutableStateOf<com.luma.local.domain.VirtualDiaryEntry?>(null) }
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { showAdd = true }) { Text("+ 写日记") }
            Spacer(Modifier.weight(1f))
            TextButton(enabled = !busy, onClick = { vm.generateDiary() }) {
                Text(if (busy) "生成中…" else "AI 写一篇")
            }
        }
        if (box.diary.isEmpty()) {
            VirtualEmptyHint("还没有日记。让 TA 用第一人称记下今天的心情。")
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(16.dp)) {
            items(box.diary, key = { it.id }) { entry ->
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(entry.title, fontWeight = FontWeight.SemiBold)
                        Text(
                            "${entry.mood} · ${formatVirtualTime(entry.createdAt)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(entry.body, style = MaterialTheme.typography.bodySmall)
                    }
                    IconButton(onClick = { editingDiary = entry }) {
                        Icon(Icons.Rounded.EditNote, "编辑")
                    }
                    IconButton(onClick = { vm.deleteDiaryEntry(entry.id) }) {
                        Icon(Icons.Rounded.DeleteOutline, "删除")
                    }
                }
            }
        }
    }
    editingDiary?.let { entry ->
        var title by remember(entry.id) { mutableStateOf(entry.title) }
        var mood by remember(entry.id) { mutableStateOf(entry.mood) }
        var body by remember(entry.id) { mutableStateOf(entry.body) }
        AlertDialog(
            onDismissRequest = { editingDiary = null },
            title = { Text("编辑日记") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("标题") })
                    OutlinedTextField(value = mood, onValueChange = { mood = it }, label = { Text("心情") })
                    OutlinedTextField(value = body, onValueChange = { body = it }, label = { Text("正文") }, minLines = 3)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.updateDiaryEntry(entry.copy(title = title.trim().take(40), mood = mood.trim().take(16), body = body.trim().take(1200)))
                    editingDiary = null
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { editingDiary = null }) { Text("取消") } },
        )
    }
    if (showAdd) {
        var title by remember { mutableStateOf("") }
        var mood by remember { mutableStateOf("平静") }
        var body by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("写一篇日记") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("标题") })
                    OutlinedTextField(value = mood, onValueChange = { mood = it }, label = { Text("心情") })
                    OutlinedTextField(value = body, onValueChange = { body = it }, label = { Text("正文") }, minLines = 3)
                }
            },
            confirmButton = {
                TextButton(onClick = { vm.addDiaryEntry(title, body, mood); showAdd = false }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun WishTab(vm: VirtualPhoneViewModel, box: VirtualPhoneBox) {
    val busy by vm.busy.collectAsState()
    var showAdd by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { showAdd = true }) { Text("+ 记一个心愿") }
            Spacer(Modifier.weight(1f))
            TextButton(enabled = !busy, onClick = { vm.generateWish() }) {
                Text(if (busy) "推测中…" else "AI 推测心愿")
            }
        }
        if (box.wishes.isEmpty()) {
            VirtualEmptyHint("心愿单还是空的。AI 会结合 TA 的经历推测可能的小心愿。")
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(16.dp)) {
            items(box.wishes, key = { it.id }) { wish ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { vm.toggleWishFulfilled(wish) }) {
                        Icon(
                            if (wish.isFulfilled) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                            if (wish.isFulfilled) "标记未完成" else "标记完成",
                            tint = if (wish.isFulfilled) Color(0xFF1FA347) else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            wish.title,
                            fontWeight = FontWeight.SemiBold,
                            textDecoration = if (wish.isFulfilled) androidx.compose.ui.text.style.TextDecoration.LineThrough else null,
                        )
                        if (wish.note.isNotBlank()) {
                            Text(wish.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    IconButton(onClick = { vm.deleteWish(wish.id) }) { Icon(Icons.Rounded.DeleteOutline, "删除") }
                }
            }
        }
    }
    if (showAdd) {
        var title by remember { mutableStateOf("") }
        var note by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("记一个心愿") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = title, onValueChange = { title = it }, label = { Text("心愿") })
                    OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("为什么想完成它") }, minLines = 2)
                }
            },
            confirmButton = {
                TextButton(onClick = { vm.addWish(title, note); showAdd = false }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun HeartTab(vm: VirtualPhoneViewModel, box: VirtualPhoneBox) {
    val busy by vm.busy.collectAsState()
    val latest = box.heartSamples.firstOrNull()
    var showAdd by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(12.dp))
        Text(
            text = latest?.bpm?.toString() ?: "--",
            fontSize = 56.sp,
            fontWeight = FontWeight.Light,
            color = Color(0xFFD9435F),
        )
        Text(
            text = "bpm · ${latest?.mood ?: "暂无记录"}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (latest != null && latest.note.isNotBlank()) {
            Text(
                latest.note,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
        Text(
            "虚构剧情模拟，不读取真实设备传感器",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            modifier = Modifier.padding(top = 4.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 10.dp)) {
            TextButton(enabled = !busy, onClick = { vm.generateHeart() }) {
                Text(if (busy) "感受中…" else "AI 测一次")
            }
            TextButton(onClick = { showAdd = true }) { Text("手动记录") }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            items(box.heartSamples, key = { it.id }) { sample ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${sample.bpm}", color = Color(0xFFD9435F), fontWeight = FontWeight.SemiBold, modifier = Modifier.width(48.dp))
                    Column(Modifier.weight(1f)) {
                        Text("${sample.mood} · ${formatVirtualTime(sample.recordedAt)}", style = MaterialTheme.typography.labelSmall)
                        Text(sample.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
    if (showAdd) {
        var bpm by remember { mutableStateOf("72") }
        var mood by remember { mutableStateOf("平静") }
        var note by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("记录一次心率") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = bpm, onValueChange = { bpm = it.filter { c -> c.isDigit() } }, label = { Text("bpm（40–200）") })
                    OutlinedTextField(value = mood, onValueChange = { mood = it }, label = { Text("心情") })
                    OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("备注") })
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    bpm.toIntOrNull()?.let { vm.addHeartSample(it, mood, note) }
                    showAdd = false
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun AgentTab(vm: VirtualPhoneViewModel, box: VirtualPhoneBox) {
    val busy by vm.busy.collectAsState()
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Text(
            "角色手机里的三个小智能体，只给故事内的建议与观察。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 8.dp),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            com.luma.local.domain.VirtualAgentTool.entries.forEach { tool ->
                TextButton(
                    enabled = !busy,
                    onClick = { vm.runAgent(tool) },
                    modifier = Modifier.weight(1f),
                ) { Text(tool.title, style = MaterialTheme.typography.labelLarge) }
            }
        }
        if (box.agentRecords.isEmpty()) {
            VirtualEmptyHint("还没有观察记录，选一个智能体试试。")
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(vertical = 8.dp)) {
            items(box.agentRecords, key = { it.id }) { record ->
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "${record.tool.title} · ${formatVirtualTime(record.createdAt)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(record.text, style = MaterialTheme.typography.bodySmall)
                    }
                    IconButton(onClick = { vm.deleteAgentRecord(record.id) }) {
                        Icon(Icons.Rounded.DeleteOutline, "删除")
                    }
                }
            }
        }
    }
}

// ---- 手机 AI 问答（对齐 iOS「搜索」App / askVirtualPhoneAI）----

@Composable
private fun PhoneAITab(vm: VirtualPhoneViewModel, box: VirtualPhoneBox) {
    val busy by vm.busy.collectAsState()
    var question by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Text(
            "这是 TA 手机里的 AI 助手，回答只基于 TA 的设定与已确认记忆，不操作真实设备。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 8.dp),
        )
        OutlinedTextField(
            value = question,
            onValueChange = { question = it.take(800) },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("替 TA 问一个问题（不超过 800 字）…") },
            minLines = 2,
            maxLines = 4,
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "${question.length}/800",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            Button(
                enabled = !busy && question.isNotBlank(),
                onClick = { vm.askPhoneAI(question); question = "" },
            ) { Text(if (busy) "思考中…" else "提问") }
        }
        if (box.aiExchanges.isEmpty()) {
            VirtualEmptyHint("还没有问答记录。AI 会结合 TA 的人设与记忆来回答。")
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(vertical = 8.dp)) {
            items(box.aiExchanges, key = { it.id }) { exchange ->
                Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "TA 问 · ${formatVirtualTime(exchange.createdAt)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { vm.deleteAiExchange(exchange.id) }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Rounded.DeleteOutline, "删除", modifier = Modifier.size(16.dp))
                        }
                    }
                    Text(exchange.question, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(4.dp))
                    Text(
                        exchange.answer,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                            .padding(10.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun VirtualEmptyHint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 24.dp),
    )
}

// 列表逐项高频调用；缓存格式实例避免重复分配（Compose 仅在主线程使用）。
private val virtualTimeFormat = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault())

private fun formatVirtualTime(millis: Long): String = virtualTimeFormat.format(java.util.Date(millis))

// ---- 应用市场（安卓造型 = Google Play 风格；iPhone 造型 = App Store 风格）----

@Composable
private fun MarketTab(vm: VirtualPhoneViewModel, box: VirtualPhoneBox, isIOS: Boolean) {
    val catalog = listOf(
        VirtualPhoneApp.CONTACTS, VirtualPhoneApp.STOCKS, VirtualPhoneApp.ATTIC,
        VirtualPhoneApp.SMS, VirtualPhoneApp.LISTINGS, VirtualPhoneApp.MEMOS,
        VirtualPhoneApp.DIARY, VirtualPhoneApp.WISHES, VirtualPhoneApp.HEART,
        VirtualPhoneApp.AGENT, VirtualPhoneApp.AI,
    )
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        // 顶部品牌条：两种商店造型区分。
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                if (isIOS) Icons.Rounded.Shop else Icons.Rounded.Shop,
                contentDescription = null,
                tint = if (isIOS) Color(0xFF0A84FF) else Color(0xFF1A73E8),
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                if (isIOS) "App Store" else "Google Play",
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.weight(1f))
            Text(
                "虚拟应用 · 不联网",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            if (isIOS) "为 TA 的 iPhone 挑选应用，安装后出现在桌面与聚焦搜索。"
            else "为 TA 的安卓手机挑选应用，安装后出现在桌面与应用抽屉。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(vertical = 4.dp)) {
            items(catalog, key = { it.catalogKey() }) { app ->
                val installed = isAppInstalled(box, app)
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(46.dp)
                            .clip(if (isIOS) RoundedCornerShape(11.dp) else CircleShape)
                            .background(app.tint()),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(app.icon(), contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(app.fullTitle(), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(
                            app.storeDesc(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    if (installed) {
                        // 已安装：可卸载（市场常驻不可卸，这里 catalog 不含市场）。
                        Text(
                            "卸载",
                            color = MaterialTheme.colorScheme.error,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable { vm.uninstallApp(app.catalogKey()) }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    } else {
                        val btnColor = if (isIOS) Color(0xFF0A84FF) else Color(0xFF1A73E8)
                        Text(
                            if (isIOS) "获取" else "安装",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(btnColor)
                                .clickable { vm.installApp(app.catalogKey()) }
                                .padding(horizontal = 16.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }
    }
}

// ---- 通讯录：单独列出世界观人物关系 ----

@Composable
private fun ContactsTab(contacts: List<VirtualContact>, onOpenSms: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Text(
            "来自世界观的人物关系。点按可跳到与 TA 的短信会话。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 8.dp),
        )
        if (contacts.isEmpty()) {
            VirtualEmptyHint("还没有联系人。先在世界观里为 TA 建立人物关系。")
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(vertical = 4.dp)) {
            items(contacts, key = { it.roleId }) { contact ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onOpenSms)
                        .padding(vertical = 10.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier.size(40.dp).clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            contact.name.take(1),
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(contact.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                contact.relationLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                        val sub = contact.lastSmsPreview.ifBlank { contact.note }
                        if (sub.isNotBlank()) {
                            Text(
                                sub,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Icon(
                        Icons.Rounded.Sms,
                        contentDescription = "发短信",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }
}

// ---- 新仓股票：纯虚构确定性行情 ----

@Composable
private fun StocksTab(roleId: Long, tick: Int, onRefresh: () -> Unit) {
    val day = remember(roleId) { VirtualStocks.dayIndex(System.currentTimeMillis()) }
    val quotes = remember(roleId, day, tick) { VirtualStocks.market(roleId, day, tick) }
    var selected by remember { mutableStateOf<String?>(null) }
    val detail = quotes.firstOrNull { it.symbol == selected }
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(VirtualStocks.EXCHANGE_NAME, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                Text(
                    VirtualStocks.DISCLAIMER,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                "刷新行情",
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color(0xFFC0392B))
                    .clickable(onClick = onRefresh)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
        if (detail != null) {
            StockDetail(detail = detail, onBack = { selected = null })
        } else {
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(vertical = 4.dp)) {
                items(quotes, key = { it.symbol }) { q ->
                    val upColor = if (q.isUp) Color(0xFFC0392B) else Color(0xFF1FA347)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { selected = q.symbol }
                            .padding(vertical = 9.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(q.name, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            Text(
                                "${q.symbol} · ${q.sector}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        // 迷你走势（用柱状条近似，避免额外绘图依赖）。
                        Row(
                            modifier = Modifier.width(56.dp).height(26.dp),
                            horizontalArrangement = Arrangement.spacedBy(1.dp),
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            val pts = q.history.takeLast(12)
                            val lo = pts.minOrNull() ?: 0.0
                            val hi = pts.maxOrNull() ?: 1.0
                            val span = (hi - lo).coerceAtLeast(0.01)
                            pts.forEach { v ->
                                val frac = ((v - lo) / span).toFloat().coerceIn(0.08f, 1f)
                                Box(
                                    Modifier.weight(1f).fillMaxHeight(frac).clip(RoundedCornerShape(1.dp))
                                        .background(upColor.copy(alpha = 0.7f))
                                )
                            }
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(horizontalAlignment = Alignment.End) {
                            Text(VirtualStocks.formatPrice(q.price), fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text(
                                VirtualStocks.formatChange(q.changePct),
                                color = upColor,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StockDetail(detail: VirtualStocks.Quote, onBack: () -> Unit) {
    val upColor = if (detail.isUp) Color(0xFFC0392B) else Color(0xFF1FA347)
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(
            "← 返回列表",
            color = MaterialTheme.colorScheme.primary,
            fontSize = 13.sp,
            modifier = Modifier.clickable(onClick = onBack).padding(vertical = 4.dp),
        )
        Spacer(Modifier.height(8.dp))
        Text(detail.name, fontWeight = FontWeight.Bold, fontSize = 20.sp)
        Text("${detail.symbol} · ${detail.sector}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(VirtualStocks.formatPrice(detail.price), fontWeight = FontWeight.Bold, fontSize = 30.sp, color = upColor)
            Spacer(Modifier.width(10.dp))
            Text(VirtualStocks.formatChange(detail.changePct), color = upColor, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
        }
        Spacer(Modifier.height(14.dp))
        // 走势图：柱状近似。
        Row(
            modifier = Modifier.fillMaxWidth().height(120.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            val pts = detail.history
            val lo = pts.minOrNull() ?: 0.0
            val hi = pts.maxOrNull() ?: 1.0
            val span = (hi - lo).coerceAtLeast(0.01)
            pts.forEach { v ->
                val frac = ((v - lo) / span).toFloat().coerceIn(0.05f, 1f)
                Box(
                    Modifier.weight(1f).fillMaxHeight(frac).clip(RoundedCornerShape(2.dp))
                        .background(upColor.copy(alpha = 0.65f))
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "开盘 ${VirtualStocks.formatPrice(detail.history.firstOrNull() ?: detail.price)} · " +
                "最高 ${VirtualStocks.formatPrice(detail.history.maxOrNull() ?: detail.price)} · " +
                "最低 ${VirtualStocks.formatPrice(detail.history.minOrNull() ?: detail.price)}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            VirtualStocks.DISCLAIMER,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

// ---- 记忆阁楼：收藏用户说过的动心原话 ----

@Composable
private fun AtticTab(vm: VirtualPhoneViewModel, box: VirtualPhoneBox, autoEnabled: Boolean, busy: Boolean) {
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Text(
            "TA 把你说过的、最让 TA 动心的一句话收进阁楼。可手动收藏，也可开启自动。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 8.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(enabled = !busy, onClick = { vm.generateAttic() }) {
                Text(if (busy) "珍藏中…" else "收藏一句")
            }
            Spacer(Modifier.weight(1f))
            Text("自动收藏", style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.width(6.dp))
            Switch(checked = autoEnabled, onCheckedChange = { vm.setAutoAtticUpdate(it) })
        }
        if (box.atticMemories.isEmpty()) {
            VirtualEmptyHint("阁楼还空着。和 TA 聊几句，再让 TA 挑一句最动心的话珍藏。")
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(vertical = 8.dp)) {
            items(box.atticMemories, key = { it.id }) { memory ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                        .padding(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "「${memory.quote}」",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { vm.deleteAtticMemory(memory.id) }, modifier = Modifier.size(28.dp)) {
                            Icon(Icons.Rounded.DeleteOutline, "删除", modifier = Modifier.size(16.dp))
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        memory.note,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "${if (memory.isManual) "手动珍藏" else "自动收藏"} · ${formatVirtualTime(memory.createdAt)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}
