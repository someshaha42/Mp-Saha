package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.fonts.FontMetadata
import com.example.fonts.FontRenderEngine
import com.example.model.TextAlignOption
import com.example.model.TextLayer
import com.example.ui.theme.StudioAzure
import kotlinx.coroutines.delay

private val TYPING_QUICK_COLORS = listOf(
    0xFFFFFFFFL, // White
    0xFF000000L, // Black
    0xFF7E8494L, // Gray
    0xFFB0B8C8L, // Light Gray
    0xFFF4ECE1L, // Cream
    0xFFF8C8A0L, // Peach
    0xFFFF8A3DL, // Orange
    0xFFFF3B30L, // Red
    0xFFFF2D55L, // Pink
    0xFFAF52DEL, // Purple
    0xFF5856D6L, // Indigo
    0xFF0A84FFL, // Azure Blue
    0xFF30D158L  // Green
)

@Composable
fun TextTypingOverlay(
    text: String,
    onTextChange: (String) -> Unit,
    activeStyle: TextLayer,
    activeFont: FontMetadata?,
    fontRenderEngine: FontRenderEngine,
    onCycleAlign: () -> Unit,
    onSelectColor: (Long) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        delay(60)
        focusRequester.requestFocus()
        keyboardController?.show()
    }

    val customTypeface = remember(activeStyle.fontId) {
        fontRenderEngine.getTypeface(activeStyle.fontId)
    }
    val customFontFamily = remember(customTypeface) {
        FontFamily(customTypeface)
    }

    val textAlign = when (activeStyle.align) {
        TextAlignOption.LEFT -> TextAlign.Start
        TextAlignOption.CENTER -> TextAlign.Center
        TextAlignOption.RIGHT -> TextAlign.End
    }

    val textDecoration = when {
        activeStyle.isUnderline && activeStyle.isStrikethrough -> TextDecoration.combine(
            listOf(TextDecoration.Underline, TextDecoration.LineThrough)
        )
        activeStyle.isUnderline -> TextDecoration.Underline
        activeStyle.isStrikethrough -> TextDecoration.LineThrough
        else -> TextDecoration.None
    }

    val currentTextColor = Color(activeStyle.colorArgb.toInt())

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xE80D0F14))
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .testTag("text_typing_overlay")
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
        ) {
            // Top Action Bar: (X) Cancel | Alignment Indicator | (✓) Confirm
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(
                    onClick = {
                        keyboardController?.hide()
                        onDismiss()
                    },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("typing_cancel_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "Cancel Editing",
                        tint = Color.White,
                        modifier = Modifier.size(28.dp)
                    )
                }

                // Center Alignment Toggle Button
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onCycleAlign)
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                        .semantics { contentDescription = "Cycle Alignment" }
                        .testTag("typing_align_button"),
                    contentAlignment = Alignment.Center
                ) {
                    Canvas(modifier = Modifier.size(24.dp)) {
                        val w = size.width
                        val h = size.height
                        val strokePx = 2.dp.toPx()
                        val widths = listOf(0.85f, 0.55f, 0.85f, 0.40f)
                        val ys = listOf(0.20f, 0.40f, 0.60f, 0.80f)
                        widths.forEachIndexed { idx, wf ->
                            val lineW = w * wf
                            val startX = when (activeStyle.align) {
                                TextAlignOption.LEFT -> 0f
                                TextAlignOption.CENTER -> (w - lineW) * 0.5f
                                TextAlignOption.RIGHT -> w - lineW
                            }
                            val y = h * ys[idx]
                            drawLine(
                                color = Color.White,
                                start = Offset(startX, y),
                                end = Offset(startX + lineW, y),
                                strokeWidth = strokePx,
                                cap = StrokeCap.Round
                            )
                        }
                    }
                }

                IconButton(
                    onClick = {
                        keyboardController?.hide()
                        onConfirm()
                    },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("typing_confirm_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = "Confirm Text",
                        tint = Color.White,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }

            // Center Text Input / Live preview
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .clickable {
                        focusRequester.requestFocus()
                        keyboardController?.show()
                    },
                contentAlignment = Alignment.Center
            ) {
                // Blurred shadow / reflection in background matching user screenshot
                if (text.isNotEmpty()) {
                    Text(
                        text = text,
                        style = TextStyle(
                            fontFamily = customFontFamily,
                            fontSize = 38.sp,
                            fontWeight = if (activeStyle.isBold) FontWeight.Bold else FontWeight.Normal,
                            fontStyle = if (activeStyle.isItalic) FontStyle.Italic else FontStyle.Normal,
                            textAlign = textAlign,
                            color = currentTextColor
                        ),
                        modifier = Modifier
                            .alpha(0.28f)
                            .blur(14.dp)
                            .padding(top = 18.dp)
                    )
                }

                // Interactive focused TextField
                BasicTextField(
                    value = text,
                    onValueChange = onTextChange,
                    textStyle = TextStyle(
                        fontFamily = customFontFamily,
                        fontSize = 36.sp,
                        fontWeight = if (activeStyle.isBold) FontWeight.Bold else FontWeight.Normal,
                        fontStyle = if (activeStyle.isItalic) FontStyle.Italic else FontStyle.Normal,
                        textDecoration = textDecoration,
                        textAlign = textAlign,
                        color = currentTextColor
                    ),
                    cursorBrush = SolidColor(StudioAzure),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .testTag("typing_text_field"),
                    decorationBox = { innerTextField ->
                        Box(
                            modifier = Modifier.fillMaxWidth(),
                            contentAlignment = when (activeStyle.align) {
                                TextAlignOption.LEFT -> Alignment.CenterStart
                                TextAlignOption.CENTER -> Alignment.Center
                                TextAlignOption.RIGHT -> Alignment.CenterEnd
                            }
                        ) {
                            if (text.isEmpty()) {
                                Text(
                                    text = "Type text...",
                                    style = TextStyle(
                                        fontFamily = customFontFamily,
                                        fontSize = 36.sp,
                                        textAlign = textAlign,
                                        color = Color.White.copy(alpha = 0.38f)
                                    )
                                )
                            }
                            innerTextField()
                        }
                    }
                )
            }

            // Bottom color swatches row directly above keyboard (matching user photo)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TYPING_QUICK_COLORS.forEachIndexed { idx, argb ->
                    val isSelected = (activeStyle.colorArgb and 0xFFFFFFFFL) == (argb and 0xFFFFFFFFL)
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color(argb.toInt()))
                            .border(
                                width = if (isSelected) 3.dp else 1.dp,
                                color = if (isSelected) Color.White else Color.White.copy(alpha = 0.35f),
                                shape = CircleShape
                            )
                            .clickable { onSelectColor(argb) }
                            .testTag("typing_color_swatch_$idx")
                    )
                }
            }
        }
    }
}
