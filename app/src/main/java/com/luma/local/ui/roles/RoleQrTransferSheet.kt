package com.luma.local.ui.roles

import android.content.ActivityNotFoundException
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.luma.local.domain.Role
import com.luma.local.ui.components.IosIcons
import com.luma.local.ui.components.LumaAlertDialog
import com.luma.local.ui.components.LumaButton
import com.luma.local.ui.components.LumaDropdownMenu
import com.luma.local.ui.components.LumaModalBottomSheet
import com.luma.local.ui.components.LumaRow
import com.luma.local.ui.components.LumaSectionHeader
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaSpace
import com.luma.local.ui.worlds.decodeQrFromBitmap
import com.luma.local.ui.worlds.renderQrBitmap
import com.luma.local.util.AppLanguage
import com.luma.local.util.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RoleQrTransferSheet(
    roles: List<Role>,
    exportRole: suspend (Long) -> String,
    importRole: suspend (String) -> Int,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var menuOpen by remember { mutableStateOf(false) }
    var qr by remember { mutableStateOf<Bitmap?>(null) }
    var pendingImport by remember { mutableStateOf<String?>(null) }
    var report by remember { mutableStateOf<String?>(null) }
    var generating by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }

    fun inspect(payload: String?) {
        pendingImport = payload?.takeIf(::isSingleRoleQr)
        report = if (pendingImport == null) AppLanguage.tr(
            "未识别到有效的单角色二维码。", "No valid single-character QR code found.",
        ) else null
    }

    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { photo ->
        if (photo != null) scope.launch {
            inspect(withContext(Dispatchers.Default) { decodeQrFromBitmap(photo) })
        }
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            val payload = withContext(Dispatchers.IO) {
                runCatching {
                    val resolver = context.contentResolver
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                    var sample = 1
                    while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 1600) sample *= 2
                    val options = BitmapFactory.Options().apply { inSampleSize = sample }
                    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
                        ?.let { bitmap -> try { decodeQrFromBitmap(bitmap) } finally { bitmap.recycle() } }
                }.getOrNull()
            }
            inspect(payload)
        }
    }
    val saveImage = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        val image = qr
        if (uri != null && image != null) scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use {
                        image.compress(Bitmap.CompressFormat.PNG, 100, it)
                    } == true
                }.getOrDefault(false)
            }
            report = if (saved) AppLanguage.tr("已保存二维码。", "QR image saved.")
                else AppLanguage.tr("无法保存二维码。", "Could not save the QR image.")
        }
    }

    LumaModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(LumaSpace.pageH),
            verticalArrangement = Arrangement.spacedBy(LumaSpace.s),
        ) {
            LumaSectionHeader(tr("角色二维码", "Character QR code"))
            LumaRow(tr("拍照扫码导入", "Scan with camera"), icon = IosIcons.QrCode, onClick = {
                try {
                    camera.launch(null)
                } catch (_: ActivityNotFoundException) {
                    report = AppLanguage.tr("没有可用的相机，请从照片导入。", "No camera is available. Import from a photo.")
                }
            })
            LumaRow(tr("从照片导入", "Import from photo"), icon = IosIcons.Photo, onClick = { gallery.launch("image/*") })
            if (roles.isNotEmpty()) {
                LumaButton(tr("选择要分享的角色", "Choose character to share"), { menuOpen = true }, enabled = !generating)
                LumaDropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                        roles.forEach { role ->
                            DropdownMenuItem(text = { Text(role.name) }, onClick = {
                                menuOpen = false
                                generating = true
                                qr = null
                                report = null
                                scope.launch {
                                    try {
                                        val exported = JSONObject(exportRole(role.id))
                                        exported.optJSONArray("roles")?.optJSONObject(0)?.put("avatarUri", "")
                                        val compact = exported.toString()
                                        qr = withContext(Dispatchers.Default) {
                                            if (compact.toByteArray().size <= 1800 && isSingleRoleQr(compact)) {
                                                renderQrBitmap(compact, 480)
                                            } else null
                                        }
                                        if (qr == null) report = AppLanguage.tr(
                                            "角色设定超出单张二维码容量，请用 JSON 文件分享。",
                                            "This profile does not fit in one QR code. Share it as JSON.",
                                        )
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (_: Exception) {
                                        report = AppLanguage.tr("无法生成角色二维码。", "Could not generate the character QR code.")
                                    } finally {
                                        generating = false
                                    }
                                }
                            })
                        }
                    }
                }
            }
            qr?.let { image ->
                Image(image.asImageBitmap(), tr("角色二维码", "Character QR code"),
                    Modifier.size(224.dp).align(Alignment.CenterHorizontally))
                LumaButton(tr("保存二维码图片", "Save QR image"), { saveImage.launch("genn-character-qr.png") })
            }
            report?.let { Text(it, color = Luma.colors.textSecondary, style = Luma.type.caption) }
        }
    }
    pendingImport?.let { payload ->
        val name = JSONObject(payload).getJSONArray("roles").getJSONObject(0).getString("name")
        LumaAlertDialog(
            onDismissRequest = { if (!importing) pendingImport = null },
            title = { Text(tr("导入角色「$name」？", "Import character \"$name\"?")) },
            confirmButton = {
                TextButton(enabled = !importing, onClick = {
                    importing = true
                    scope.launch {
                        try {
                            val added = importRole(payload)
                            report = if (added == 1) AppLanguage.tr("已导入 1 个角色。", "Imported 1 character.")
                                else AppLanguage.tr("角色导入失败。", "Could not import the character.")
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            report = AppLanguage.tr("角色导入失败。", "Could not import the character.")
                        } finally {
                            importing = false
                            pendingImport = null
                        }
                    }
                }) { Text(tr("确认导入", "Import")) }
            },
            dismissButton = {
                TextButton(enabled = !importing, onClick = { pendingImport = null }) { Text(tr("取消", "Cancel")) }
            },
        )
    }
}

private fun isSingleRoleQr(payload: String): Boolean {
    if (payload.toByteArray().size > 8192) return false
    return runCatching {
        val root = JSONObject(payload)
        val roles = root.optJSONArray("roles")
        root.optString("schema") == "luma.roles" && root.optInt("version") == 1 &&
            roles?.length() == 1 && roles.optJSONObject(0)?.optString("name")?.isNotBlank() == true
    }.getOrDefault(false)
}
