package com.luma.local.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.luma.local.R
import com.luma.local.ui.theme.Luma
import com.luma.local.ui.theme.LumaRadius
import com.luma.local.ui.theme.LumaSpace
import com.luma.local.ui.theme.LumaTypeDefaults
import com.luma.local.ui.theme.rememberReducedMotion

@Composable
fun MarkdownContent(
    text: String,
    modifier: Modifier = Modifier,
    textColor: Color = Luma.colors.textPrimary,
    baseStyle: TextStyle = Luma.type.body,
    streaming: Boolean = false,
) {
    val blocks = remember(text) { MarkdownParser.parse(text) }
    val colors = Luma.colors

    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Paragraph -> InlineMarkdownText(
                    text = block.text,
                    style = baseStyle,
                    color = textColor,
                )

                is MdBlock.Heading -> {
                    val size = when (block.level) {
                        1 -> LumaTypeDefaults.nameTitle.fontSize
                        2 -> LumaTypeDefaults.sectionTitle.fontSize
                        else -> LumaTypeDefaults.rowLabel.fontSize
                    }
                    Text(
                        text = inlineMarkdown(block.text, textColor, colors.accent, colors.codeBackground),
                        style = baseStyle.copy(
                            fontSize = size,
                            lineHeight = size * 1.4f,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }

                is MdBlock.Bullet -> Row(
                    modifier = Modifier.padding(start = (block.depth * 14).dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(
                        modifier = Modifier
                            .padding(top = 10.dp, end = 10.dp)
                            .size(5.dp)
                            .clip(LumaRadius.chip)
                            .background(colors.accentSoft),
                    )
                    InlineMarkdownText(block.text, baseStyle, textColor, Modifier.weight(1f))
                }

                is MdBlock.Ordered -> Row(
                    modifier = Modifier.padding(start = (block.depth * 14).dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Text(
                        text = "${block.number}.",
                        style = baseStyle.copy(fontWeight = FontWeight.Medium, fontSize = 14.sp),
                        color = colors.accentSoft,
                        modifier = Modifier.width(22.dp).padding(top = 2.dp),
                    )
                    InlineMarkdownText(block.text, baseStyle, textColor, Modifier.weight(1f))
                }

                is MdBlock.Quote -> Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(
                        modifier = Modifier
                            .padding(top = 2.dp, bottom = 2.dp)
                            .width(3.dp)
                            .height(18.dp)
                            .clip(LumaRadius.hairline)
                            .background(colors.accentSoft.copy(alpha = 0.7f)),
                    )
                    Spacer(Modifier.width(10.dp))
                    InlineMarkdownText(
                        text = block.text,
                        style = baseStyle.copy(fontStyle = FontStyle.Italic),
                        color = textColor.copy(alpha = 0.75f),
                        modifier = Modifier.weight(1f),
                    )
                }

                MdBlock.Divider -> HorizontalDivider(
                    color = colors.cardStroke,
                    modifier = Modifier.padding(vertical = 4.dp),
                )

                is MdBlock.Code -> CodeBlock(
                    language = block.language,
                    code = block.code,
                    closed = block.closed,
                )
            }
        }

        if (streaming) {
            val reduced = rememberReducedMotion()
            val alpha = if (reduced) {
                0.8f
            } else {
                val transition = rememberInfiniteTransition(label = "caret")
                val animated by transition.animateFloat(
                    initialValue = 0.2f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
                    label = "caretAlpha",
                )
                animated
            }
            Box(
                modifier = Modifier
                    .padding(top = 2.dp)
                    .width(2.dp)
                    .height(16.dp)
                    .alpha(alpha)
                    .clip(LumaRadius.hairline)
                    .background(colors.accentSoft),
            )
        }
    }
}

@Composable
private fun InlineMarkdownText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val colors = Luma.colors
    val annotated = remember(text, color, colors.accent, colors.codeBackground) {
        inlineMarkdown(text, color, colors.accent, colors.codeBackground)
    }
    Text(
        text = annotated,
        style = style.copy(color = color),
        modifier = modifier,
    )
}

private fun inlineMarkdown(
    text: String,
    baseColor: Color,
    accent: Color,
    codeBackground: Color,
): AnnotatedString = buildAnnotatedString {
    var index = 0
    while (index < text.length) {
        when {
            text.startsWith("**", index) -> {
                val end = text.indexOf("**", index + 2)
                if (end > index + 1) {
                    pushStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = baseColor))
                    append(text.substring(index + 2, end))
                    pop()
                    index = end + 2
                } else {
                    append("**")
                    index += 2
                }
            }

            text.startsWith("~~", index) -> {
                val end = text.indexOf("~~", index + 2)
                if (end > index + 1) {
                    pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough))
                    append(text.substring(index + 2, end))
                    pop()
                    index = end + 2
                } else {
                    append("~~")
                    index += 2
                }
            }

            text[index] == '`' -> {
                val end = text.indexOf('`', index + 1)
                if (end > index) {
                    pushStyle(
                        SpanStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 13.sp,
                            background = codeBackground,
                            color = accent,
                        ),
                    )
                    append(text.substring(index + 1, end))
                    pop()
                    index = end + 1
                } else {
                    append('`')
                    index++
                }
            }

            text[index] == '[' -> {
                val labelEnd = text.indexOf("](", index)
                val urlEnd = if (labelEnd > 0) text.indexOf(')', labelEnd + 2) else -1
                if (labelEnd > 0 && urlEnd > 0) {
                    pushStyle(
                        SpanStyle(
                            color = accent,
                            textDecoration = TextDecoration.Underline,
                        ),
                    )
                    append(text.substring(index + 1, labelEnd))
                    pop()
                    index = urlEnd + 1
                } else {
                    append('[')
                    index++
                }
            }

            text[index] == '*' && index + 1 < text.length &&
                text[index + 1] != ' ' && text[index + 1] != '*' -> {
                val end = text.indexOf('*', index + 1)
                if (end > index + 1) {
                    pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                    append(text.substring(index + 1, end))
                    pop()
                    index = end + 1
                } else {
                    append('*')
                    index++
                }
            }

            else -> {
                append(text[index])
                index++
            }
        }
    }
}

@Composable
private fun CodeBlock(language: String, code: String, closed: Boolean) {
    val colors = Luma.colors
    val context = LocalContext.current
    val shape = LumaRadius.row

    SelectionContainer {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(shape)
                .background(colors.codeBackground)
                .border(1.dp, colors.cardStroke, shape),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.codeHeader)
                    .padding(start = 14.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = language.ifBlank { com.luma.local.util.tr("代码", "code") }.lowercase(),
                    style = Luma.type.overline,
                    color = colors.textSecondary,
                    modifier = Modifier.weight(1f),
                )
                if (!closed) {
                    Text(
                        text = stringResource(R.string.code_generating),
                        style = Luma.type.overline,
                        color = colors.accent,
                    )
                }
                IconButton(onClick = { copyText(context, code) }) {
                    Icon(
                        imageVector = IosIcons.Copy,
                        contentDescription = stringResource(R.string.copy_code),
                        tint = colors.textSecondary,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(14.dp),
            ) {
                Text(
                    text = code,
                    style = Luma.type.mono,
                    color = colors.textPrimary.copy(alpha = 0.92f),
                    softWrap = false,
                )
            }
        }
    }
}

fun copyText(context: Context, text: String, feedback: String = context.getString(com.luma.local.R.string.copied)) {
    runCatching {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("Luma Local", text))
        Toast.makeText(context, feedback, Toast.LENGTH_SHORT).show()
    }
}
