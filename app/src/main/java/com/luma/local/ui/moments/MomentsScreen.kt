package com.luma.local.ui.moments

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MoreHoriz
import com.luma.local.ui.components.LumaAlertDialog
import androidx.compose.material3.CircularProgressIndicator
import com.luma.local.ui.components.LumaDropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.luma.local.R
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.luma.local.data.db.MomentEntity
import com.luma.local.domain.Role
import com.luma.local.ui.components.IosIcons
import com.luma.local.ui.components.LumaButton
import com.luma.local.ui.components.LumaButtonStyle
import com.luma.local.ui.components.RoleAvatar
import com.luma.local.ui.components.glassSurface
import com.luma.local.util.formatRelativeTime
import com.luma.local.util.tr
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaRadius
import com.luma.local.ui.components.lumaGlass
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.derivedStateOf
import com.luma.local.ui.components.LumaHeaderAction
import com.luma.local.ui.components.LumaHeaderBar
import com.luma.local.ui.components.LumaListGroup
import com.luma.local.ui.theme.LumaSpace
import androidx.compose.ui.draw.alpha
import com.luma.local.ui.components.LumaEmptyState
import com.luma.local.ui.components.LumaChip
import com.luma.local.ui.components.LumaDivider
import com.luma.local.ui.components.LumaTextField
import com.luma.local.ui.components.GlassPageContent
import com.luma.local.ui.components.LiquidGlassScene

/**
 * 本地朋友圈：动态、点赞、评论全部写在本机数据库。
 * AI 角色发布的内容带「虚构」标识，用户自己发布的内容带「我」标识，二者明确区分。
 */
@Composable
fun MomentsScreen(
    vm: MomentsViewModel,
    onBack: () -> Unit,
    embedded: Boolean = false,
    onOpenGenerator: (Long?) -> Unit,
    onOpenBackup: () -> Unit = {},
    onOpenDivination: () -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
) {
    val identity by vm.activeIdentity.collectAsStateWithLifecycle()
    val feed by vm.feed.collectAsStateWithLifecycle()
    val roles by vm.roles.collectAsStateWithLifecycle()
    val generating by vm.generating.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    var composing by remember { mutableStateOf(false) }
    var showMore by remember { mutableStateOf(false) }
    var commentingOn by remember { mutableStateOf<Long?>(null) }

    // 路由与顶层返回均由 LumaRoot 统一管理（含预测性侧滑返回与固定起始页规则）。

    LaunchedEffect(message) {
        val text = message ?: return@LaunchedEffect
        snackbar.showSnackbar(text)
        vm.clearMessage()
    }

    val scrolled by remember {
        derivedStateOf {
            listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 4
        }
    }
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    LiquidGlassScene {
        GlassPageContent(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().widthIn(max = 720.dp),
                    state = listState,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        top = statusBarTop + LumaSpace.largeHeaderH + LumaSpace.m,
                        bottom = (if (embedded) LumaSpace.dockClearance else LumaSpace.pageBottom) + navBarBottom,
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                item(key = "moments-intro") {
                    Column {
                        LumaListGroup(
                            modifier = Modifier.padding(horizontal = LumaSpace.pageH),
                            padding = androidx.compose.foundation.layout.PaddingValues(14.dp),
                        ) {
                            val displayIdentityName = if (identity.name == "我" || identity.name == "Me") {
                                stringResource(R.string.my_default_name)
                            } else {
                                identity.name
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(IosIcons.PersonCircle, contentDescription = null, tint = Luma.colors.accent,
                                    modifier = Modifier.size(19.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = stringResource(R.string.moments_current_identity, displayIdentityName),
                                    style = Luma.type.rowLabel,
                                    color = Luma.colors.textPrimary,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            Text(
                                text = stringResource(R.string.identity_notice),
                                style = Luma.type.overline,
                                color = Luma.colors.textSecondary,
                                lineHeight = 17.sp,
                                modifier = Modifier.padding(top = LumaSpace.xs),
                            )
                        }

                        if (generating) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 20.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = stringResource(R.string.moments_generating),
                                    style = Luma.type.overline,
                                    color = Luma.colors.textSecondary,
                                )
                            }
                        }
                    }
                }
                if (feed.isEmpty()) {
                    item(key = "moments-empty") {
                        LumaEmptyState(
                            icon = IosIcons.Photo,
                            title = stringResource(R.string.moments_empty_title),
                            modifier = Modifier.fillMaxWidth(),
                            body = if (roles.isEmpty()) {
                                stringResource(R.string.moments_empty_need_role)
                            } else {
                                stringResource(R.string.moments_empty_hint)
                            },
                        )
                    }
                } else {
                    items(feed, key = { it.moment.id }) { item ->
                        MomentCard(
                            item = item,
                            modifier = Modifier.padding(horizontal = LumaSpace.pageH),
                            canGenerateComment = roles.isNotEmpty() && !generating,
                            onLike = { vm.toggleLike(item.moment.id, !item.likedByMe) },
                            onComment = { commentingOn = item.moment.id },
                            onGenerateComment = {
                                onOpenGenerator(item.moment.id)
                            },
                            onDelete = { vm.deleteMoment(item.moment.id) },
                        )
                    }
                }
            }
            }
        }

        LumaHeaderBar(
            title = stringResource(R.string.dock_moments),
            onBack = if(embedded) null else onBack,
            largeTitle = true,
            scrolled = scrolled,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .widthIn(max = 720.dp)
                .statusBarsPadding()
                .padding(top = LumaSpace.xs),
            actions = {
                Box {
                    LumaHeaderAction(IosIcons.More, stringResource(R.string.more)) { showMore = true }
                    LumaDropdownMenu(expanded = showMore, onDismissRequest = { showMore = false }) {
                        DropdownMenuItem(
                            text = { Text(tr("备份与恢复", "Backup & restore")) },
                            leadingIcon = { Icon(IosIcons.Folder, contentDescription = null) },
                            onClick = {
                                showMore = false
                                onOpenBackup()
                            },
                        )
                    }
                }
                Box(modifier = Modifier.alpha(if (generating) 0.4f else 1f)) {
                    LumaHeaderAction(
                        icon = IosIcons.Sparkle,
                        contentDescription = stringResource(R.string.moments_generate),
                    ) {
                        if (!generating) onOpenGenerator(null)
                    }
                }
                LumaHeaderAction(
                    icon = IosIcons.Plus,
                    contentDescription = stringResource(R.string.moments_post),
                ) { composing = true }
            },
        )
        if (roles.isNotEmpty() && !embedded) {
            LumaButton(
                text = stringResource(R.string.moments_generate),
                onClick = { onOpenGenerator(null) },
                leadingIcon = IosIcons.Sparkle,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(end = 18.dp, bottom = 26.dp),
            )
        }

        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = if(embedded) 128.dp else 24.dp, start = 24.dp, end = 24.dp),
        )
    }

    if (composing) {
        val displayIdentityName = if (identity.name == "我" || identity.name == "Me") {
            stringResource(R.string.my_default_name)
        } else {
            identity.name
        }
        PostMomentDialog(
            onDismiss = { composing = false },
            identityName = displayIdentityName,
            roles = roles,
            onPublish = { content, images, location, visibility, visibleRoleIds, mentionedRoleIds ->
                vm.post(
                    content = content,
                    imageUris = images,
                    locationName = location,
                    visibility = visibility,
                    visibleRoleIds = visibleRoleIds,
                    mentionedRoleIds = mentionedRoleIds,
                )
                composing = false
            },
        )
    }



    // 关键：每次重组都从 feed 里取最新数据，避免弹窗持有打开时的旧快照（删除评论后不刷新的 bug）
    commentingOn?.let { momentId -> feed.firstOrNull { it.moment.id == momentId } }?.let { item ->
        CommentDialog(
            item = item,
            canGenerate = roles.isNotEmpty() && !generating,
            onDismiss = { commentingOn = null },
            onSend = { text ->
                vm.addComment(item.moment.id, text)
                commentingOn = null
            },
            onDeleteComment = vm::deleteComment,
            onGenerateComment = {
                onOpenGenerator(item.moment.id)
                commentingOn = null
            },
        )
    }
}

@Composable
private fun MomentCard(
    item: MomentUi,
    modifier: Modifier = Modifier,
    canGenerateComment: Boolean,
    onLike: () -> Unit,
    onComment: () -> Unit,
    onGenerateComment: () -> Unit,
    onDelete: () -> Unit,
) {
    val ai = item.moment.authorType == MomentEntity.AUTHOR_AI
    var menuOpen by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val images = remember(item.moment.imageUris) {
        item.moment.imageUris.split("\n").filter { it.isNotBlank() }
    }

    LumaListGroup(modifier, padding = androidx.compose.foundation.layout.PaddingValues(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RoleAvatar(avatarUri = item.avatarUri, name = item.authorName, size = 34.dp)
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = item.authorName,
                        style = Luma.type.rowLabel,
                        fontWeight = FontWeight.SemiBold,
                        color = Luma.colors.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (ai) {
                        Spacer(Modifier.width(6.dp))
                        Badge(text = stringResource(R.string.moments_fictional_ai), color = Luma.colors.warning)
                    }
                }
                Text(
                    text = item.interactionLabel + " · " + formatRelativeTime(item.moment.createdAt),
                    style = Luma.type.overline,
                    color = Luma.colors.textSecondary.copy(alpha = 0.7f),
                )
            }
            Box {
                IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(48.dp)) {
                    Icon(
                        IosIcons.More,
                        contentDescription = stringResource(R.string.more),
                        tint = Luma.colors.textSecondary,
                    )
                }
                LumaDropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    if (canGenerateComment) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.moments_role_comment)) },
                            onClick = {
                                menuOpen = false
                                onGenerateComment()
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.moments_delete_moment), color = Luma.colors.danger) },
                        onClick = {
                            menuOpen = false
                            confirmDelete = true
                        },
                    )
                }
            }
        }

        if (item.moment.content.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = item.moment.content,
                style = Luma.type.body,
                color = Luma.colors.textPrimary,
                lineHeight = 22.sp,
            )
        }

        if (images.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            if (images.size == 1) {
                LocalImage(
                    uri = images.first(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(4f / 3f)
                        .clip(LumaRadius.row),
                )
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    images.take(3).forEach { uri ->
                        LocalImage(
                            uri = uri,
                            modifier = Modifier
                                .weight(1f)
                                .aspectRatio(1f)
                                .clip(LumaRadius.row),
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                modifier = Modifier
                    .heightIn(min = 44.dp)
                    .clip(LumaRadius.chip)
                    .clickable(onClick = onLike)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = IosIcons.Heart,
                    contentDescription = stringResource(R.string.moments_like),
                    tint = if (item.likedByMe) Luma.colors.danger else Luma.colors.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = if (item.likeCount > 0) "${item.likeCount}" else stringResource(R.string.moments_like),
                    style = Luma.type.overline,
                    color = Luma.colors.textSecondary,
                )
            }
            Row(
                modifier = Modifier
                    .heightIn(min = 44.dp)
                    .clip(LumaRadius.chip)
                    .clickable(onClick = onComment)
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    IosIcons.Chat,
                    contentDescription = stringResource(R.string.moments_comment),
                    tint = Luma.colors.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = if (item.comments.isEmpty()) stringResource(R.string.moments_comment) else "${item.comments.size}",
                    style = Luma.type.overline,
                    color = Luma.colors.textSecondary,
                )
            }
        }

        if (item.comments.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(LumaRadius.row)
                    .background(Luma.colors.readingSurface.copy(alpha = 0.35f))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                item.comments.takeLast(4).forEach { comment ->
                    Row {
                        Text(
                            text = com.luma.local.util.tr("${comment.authorName}：", "${comment.authorName}: "),
                            style = Luma.type.overline,
                            color = Luma.colors.accent,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = comment.comment.content,
                            style = Luma.type.caption,
                            color = Luma.colors.textPrimary,
                        )
                    }
                }
                if (item.comments.size > 4) {
                    Text(
                        text = stringResource(R.string.moments_view_all_comments, item.comments.size),
                        style = Luma.type.overline,
                        color = Luma.colors.accent,
                        modifier = Modifier.clickable(onClick = onComment),
                    )
                }
            }
        }
    }

    if (confirmDelete) {
        LumaAlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.moments_delete_confirm_title)) },
            text = { Text(stringResource(R.string.moments_delete_confirm_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDelete()
                }) { Text(stringResource(R.string.delete), color = Luma.colors.danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun Badge(text: String, color: Color) {
    Text(
        text = text,
        style = Luma.type.overline,
        color = color,
        modifier = Modifier
            .background(color.copy(alpha = 0.14f), LumaRadius.chip)
            .padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

@Composable
private fun PostMomentDialog(
    onDismiss: () -> Unit,
    identityName: String,
    roles: List<com.luma.local.domain.Role>,
    onPublish: (String, List<String>, String, String, List<Long>, List<Long>) -> Unit,
) {
    val context = LocalContext.current
    var text by remember { mutableStateOf("") }
    var images by remember { mutableStateOf(listOf<String>()) }
    var location by remember { mutableStateOf("") }
    var visibility by remember {
        mutableStateOf(com.luma.local.data.db.MomentEntity.VISIBILITY_EVERYONE)
    }
    var allowedIds by remember { mutableStateOf(setOf<Long>()) }
    var mentionedIds by remember { mutableStateOf(setOf<Long>()) }
    var showLocation by remember { mutableStateOf(false) }
    var showMentions by remember { mutableStateOf(false) }
    var showAudience by remember { mutableStateOf(false) }
    var showAllowedPicker by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        uris.forEach { uri ->
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        images = (images + uris.map { it.toString() }).take(3)
    }

    LumaAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.moments_post)) },
        text = {
            Column(modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.moments_publish_as,identityName),fontWeight=FontWeight.SemiBold)
                Text(
                    stringResource(R.string.moments_all_roles_visible),
                    style = Luma.type.caption,
                    color = Luma.colors.textSecondary,
                    modifier = Modifier.padding(top = 8.dp),
                )
                Spacer(Modifier.height(8.dp))
                LumaTextField(
                    value = text,
                    onValueChange = { text = it },
                    placeholder = stringResource(R.string.moments_thought_hint),
                    singleLine = false,
                    minLines = 4,
                    maxLines = 10,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    images.forEach { uri ->
                        Box {
                            LocalImage(
                                uri = uri,
                                modifier = Modifier
                                    .size(72.dp)
                                    .clip(LumaRadius.row),
                            )
                            Icon(
                                IosIcons.Close,
                                contentDescription = stringResource(R.string.remove_image),
                                tint = Color.White,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .size(18.dp)
                                    .background(Luma.colors.scrim, CircleShape)
                                    .clickable { images = images - uri }
                                    .padding(2.dp),
                            )
                        }
                    }
                    if (images.size < 3) {
                        Box(
                            modifier = Modifier
                                .size(72.dp)
                                .clip(LumaRadius.row)
                                .background(Luma.colors.readingSurface.copy(alpha = 0.5f))
                                .clickable { picker.launch(arrayOf("image/*")) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                IosIcons.Photo,
                                contentDescription = stringResource(R.string.moments_add_image),
                                tint = Luma.colors.textSecondary,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.moments_local_note),
                    style = Luma.type.overline,
                    color = Luma.colors.textSecondary.copy(alpha = 0.7f),
                )
                Spacer(Modifier.height(10.dp))
                MomentSettingRow(
                    label = com.luma.local.util.tr("所在位置", "Location"),
                    value = location.ifBlank { null },
                ) { showLocation = true }
                MomentSettingRow(
                    label = com.luma.local.util.tr("提醒谁看", "Notify"),
                    value = if (mentionedIds.isEmpty()) null else com.luma.local.util.tr("${mentionedIds.size} 个角色", "${mentionedIds.size} characters"),
                ) { showMentions = true }
                MomentSettingRow(
                    label = com.luma.local.util.tr("谁可以看", "Who can see"),
                    value = when (visibility) {
                        com.luma.local.data.db.MomentEntity.VISIBILITY_ONLY_ME -> com.luma.local.util.tr("仅自己可见", "Only me")
                        com.luma.local.data.db.MomentEntity.VISIBILITY_SELECTED ->
                            if (allowedIds.isEmpty()) com.luma.local.util.tr("部分角色可见", "Selected characters")
                            else com.luma.local.util.tr("${allowedIds.size} 个角色", "${allowedIds.size} characters")
                        else -> com.luma.local.util.tr("公开", "Everyone")
                    },
                ) { showAudience = true }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onPublish(
                        text,
                        images,
                        location,
                        visibility,
                        allowedIds.toList(),
                        mentionedIds.toList(),
                    )
                },
                enabled = (text.isNotBlank() || images.isNotEmpty()) &&
                    (visibility != com.luma.local.data.db.MomentEntity.VISIBILITY_SELECTED || allowedIds.isNotEmpty()),
            ) { Text(stringResource(R.string.moments_publish_action)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )

    if (showLocation) {
        var draft by remember { mutableStateOf(location) }
        LumaAlertDialog(
            onDismissRequest = { showLocation = false },
            title = { Text(com.luma.local.util.tr("所在位置", "Location")) },
            text = {
                Column {
                    LumaTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        placeholder = com.luma.local.util.tr("输入位置名称（可留空）", "Location name (optional)"),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        com.luma.local.util.tr("位置只作为本机动态信息保存，不读取 GPS。", "Location is stored locally only; GPS is never read."),
                        style = Luma.type.overline,
                        color = Luma.colors.textSecondary,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { location = draft.trim(); showLocation = false }) {
                    Text(com.luma.local.util.tr("完成", "Done"))
                }
            },
            dismissButton = { TextButton(onClick = { showLocation = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    if (showMentions) {
        RoleSelectionDialog(
            title = com.luma.local.util.tr("提醒谁看", "Notify"),
            roles = roles,
            selected = mentionedIds,
            onToggle = { id -> mentionedIds = if (id in mentionedIds) mentionedIds - id else mentionedIds + id },
            onDismiss = { showMentions = false },
        )
    }

    if (showAllowedPicker) {
        RoleSelectionDialog(
            title = com.luma.local.util.tr("选择可以查看的角色", "Choose who can see"),
            roles = roles,
            selected = allowedIds,
            onToggle = { id -> allowedIds = if (id in allowedIds) allowedIds - id else allowedIds + id },
            onDismiss = { showAllowedPicker = false },
        )
    }

    if (showAudience) {
        LumaAlertDialog(
            onDismissRequest = { showAudience = false },
            title = { Text(com.luma.local.util.tr("谁可以看", "Who can see")) },
            text = {
                Column {
                    listOf(
                        com.luma.local.data.db.MomentEntity.VISIBILITY_EVERYONE to com.luma.local.util.tr("公开", "Everyone"),
                        com.luma.local.data.db.MomentEntity.VISIBILITY_ONLY_ME to com.luma.local.util.tr("仅自己可见", "Only me"),
                        com.luma.local.data.db.MomentEntity.VISIBILITY_SELECTED to com.luma.local.util.tr("部分角色可见", "Selected characters"),
                    ).forEach { (value, label) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    visibility = value
                                    showAudience = false
                                    if (value == com.luma.local.data.db.MomentEntity.VISIBILITY_SELECTED) {
                                        showAllowedPicker = true
                                    }
                                }
                                .padding(vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (visibility == value) "●" else "○",
                                color = if (visibility == value) Luma.colors.accent else Luma.colors.textSecondary,
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(label)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showAudience = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** 发布页底部设置行：左标签 + 右侧当前值 + 箭头。 */
@Composable
private fun MomentSettingRow(label: String, value: String?, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = LumaSpace.touch)
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = Luma.type.rowLabel, color = Luma.colors.textPrimary)
        Spacer(Modifier.weight(1f))
        if (value != null) {
            Text(
                value,
                style = Luma.type.caption,
                color = Luma.colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(4.dp))
        Icon(
            IosIcons.Chevron,
            contentDescription = null,
            tint = Luma.colors.textTertiary,
            modifier = Modifier.size(12.dp),
        )
    }
}

/** 角色多选弹窗（提醒谁看 / 部分角色可见共用）。 */
@Composable
private fun RoleSelectionDialog(
    title: String,
    roles: List<com.luma.local.domain.Role>,
    selected: Set<Long>,
    onToggle: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    LumaAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                if (roles.isEmpty()) {
                    Text(
                        com.luma.local.util.tr("还没有角色", "No characters yet"),
                        color = Luma.colors.textSecondary,
                    )
                }
                roles.forEach { role ->
                    val isSelected = role.id in selected
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .clip(LumaRadius.row)
                            .clickable { onToggle(role.id) }
                            .padding(horizontal = 4.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RoleAvatar(
                            avatarUri = role.avatarUri,
                            name = role.name,
                            size = 34.dp,
                            iosStyle = true,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = role.name.ifBlank { com.luma.local.util.tr("未命名", "Unnamed") },
                            style = Luma.type.rowLabel,
                            color = Luma.colors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Box(
                            Modifier
                                .size(22.dp)
                                .clip(LumaRadius.circle)
                                .background(
                                    if (isSelected) Luma.colors.accent else Luma.colors.controlTrack,
                                )
                                .then(
                                    if (isSelected) Modifier
                                    else Modifier.border(1.2.dp, Luma.colors.cardStroke, LumaRadius.circle),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (isSelected) {
                                Icon(
                                    IosIcons.Check,
                                    contentDescription = null,
                                    tint = Luma.colors.onAccent,
                                    modifier = Modifier.size(13.dp),
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(com.luma.local.util.tr("完成", "Done")) } },
    )
}

@Composable
private fun CommentDialog(
    item: MomentUi,
    canGenerate: Boolean,
    onDismiss: () -> Unit,
    onSend: (String) -> Unit,
    onDeleteComment: (Long) -> Unit,
    onGenerateComment: () -> Unit,
) {
    var draft by remember { mutableStateOf("") }

    LumaAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.moments_comment)) },
        text = {
            Column(modifier = Modifier.heightIn(max = 480.dp)) {
                Text(
                    text = com.luma.local.util.tr("${item.authorName}：${item.moment.content}", "${item.authorName}: ${item.moment.content}"),
                    style = Luma.type.caption,
                    color = Luma.colors.textSecondary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(10.dp))
                LumaDivider(startInset = 0.dp)
                Spacer(Modifier.height(8.dp))
                Column(
                    modifier = Modifier
                        .heightIn(max = 240.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (item.comments.isEmpty()) {
                        Text(
                            text = stringResource(R.string.comments_empty),
                            style = Luma.type.overline,
                            color = Luma.colors.textSecondary.copy(alpha = 0.7f),
                        )
                    }
                    item.comments.forEach { comment ->
                        Row(verticalAlignment = Alignment.Top) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = comment.authorName,
                                    style = Luma.type.overline,
                                    color = if (comment.comment.authorType == MomentEntity.AUTHOR_USER) {
                                        Luma.colors.accent
                                    } else {
                                        Luma.colors.warning
                                    },
                                    fontWeight = FontWeight.Medium,
                                )
                                Text(
                                    text = comment.comment.content,
                                    style = Luma.type.caption,
                                    color = Luma.colors.textPrimary,
                                )
                            }
                            if (comment.comment.authorType == MomentEntity.AUTHOR_USER) {
                                IconButton(
                                    onClick = { onDeleteComment(comment.comment.id) },
                                    modifier = Modifier.size(48.dp),
                                ) {
                                    Icon(
                                        IosIcons.Trash,
                                        contentDescription = stringResource(R.string.comments_delete_cd),
                                        tint = Luma.colors.textSecondary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                if (canGenerate) {
                    com.luma.local.ui.components.LumaButton(
                        text = stringResource(R.string.moments_role_comment),
                        onClick = onGenerateComment,
                        modifier = Modifier.fillMaxWidth(),
                        style = com.luma.local.ui.components.LumaButtonStyle.Secondary,
                        leadingIcon = IosIcons.Sparkle,
                    )
                }
                LumaTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = stringResource(R.string.comments_hint),
                    singleLine = false,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth().imePadding(),
                )
            }
        },
        confirmButton = {
            IconButton(onClick = { onSend(draft) }, enabled = draft.isNotBlank()) {
                Icon(IosIcons.Send, contentDescription = stringResource(R.string.comments_send_cd))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        },
    )
}

/**
 * 从本地 Uri 解码图片并显示。只读取本机相册，不做任何网络请求。
 */
@Composable
private fun LocalImage(
    uri: String,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val bitmap by produceState<Bitmap?>(initialValue = null, uri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                // 键带文件修改标识；同键并发只解码一次（滚动时同一张图不会重复解码）。
                val key = com.luma.local.ui.components.ImageCacheKey.of(uri, 1080)
                com.luma.local.ui.components.DecodedImageCache.contentOrDecode(key) {
                    decodeMomentImage(context, uri)
                }
            }.getOrNull()
        }
    }

    Box(
        modifier = modifier.background(Luma.colors.readingSurface.copy(alpha = 0.4f)),
        contentAlignment = Alignment.Center,
    ) {
        val image = bitmap
        if (image != null) {
            Image(
                bitmap = image.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(
                IosIcons.Photo,
                contentDescription = null,
                tint = Luma.colors.textSecondary.copy(alpha = 0.5f),
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** 朋友圈/相册图解码（1080 上限降采样；仅在同键去重锁内执行一次）。 */
private fun decodeMomentImage(context: android.content.Context, uri: String): android.graphics.Bitmap? = runCatching {
    val parsed = Uri.parse(uri)
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(parsed)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    var sample = 1
    while (bounds.outWidth / sample > 1080 || bounds.outHeight / sample > 1080) {
        sample *= 2
    }
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    context.contentResolver.openInputStream(parsed)?.use { BitmapFactory.decodeStream(it, null, options) }
}.getOrNull()
