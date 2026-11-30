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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Colorize
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.LayerAccentMode
import com.example.model.LayerAccentStyle
import com.example.model.LayerEffectStyle
import com.example.model.TextLayer
import com.example.ui.EyedropperTarget
import com.example.ui.theme.StudioAzure
import com.example.ui.theme.StudioEmerald
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt

private val OUTLINE_TAB_MODES = listOf(
    LayerAccentMode.NONE,
    LayerAccentMode.OUTLINE,
    LayerAccentMode.BACKGROUND,
    LayerAccentMode.SHADOW
)

@Composable
fun OutlineToolPanel(
    selectedTextLayer: TextLayer?,
    onUpdateEffectStyleTransient: ((LayerEffectStyle) -> LayerEffectStyle) -> Unit,
    onEndTransaction: () -> Unit,
    onLaunchEyedropper: (EyedropperTarget) -> Unit
) {
    if (selectedTextLayer == null) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Select a text layer to edit outline styles.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }

    val currentAccent = selectedTextLayer.accent
    val activeUiMode = when (currentAccent.mode) {
        LayerAccentMode.REVERSE_OUTLINE -> LayerAccentMode.OUTLINE
        LayerAccentMode.REVERSE_BACKGROUND -> LayerAccentMode.BACKGROUND
        else -> currentAccent.mode
    }
    var isEditingDetail by remember(selectedTextLayer.id) { mutableStateOf(false) }
    var showColorPalette by remember(selectedTextLayer.id) { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp)
            .testTag("outline_tool_panel"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (!isEditingDetail || activeUiMode == LayerAccentMode.NONE) {
            val rows = remember { OUTLINE_TAB_MODES.chunked(2) }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                rows.forEach { rowModes ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        rowModes.forEach { mode ->
                            val isSelected = activeUiMode == mode
                            OutlineModeCard(
                                mode = mode,
                                selected = isSelected,
                                onClick = {
                                    if (mode == LayerAccentMode.NONE) {
                                        isEditingDetail = false
                                        onUpdateEffectStyleTransient { prev ->
                                            prev.copy(accent = prev.accent.copy(mode = LayerAccentMode.NONE))
                                        }
                                        onEndTransaction()
                                    } else {
                                        if (!isSelected) {
                                            onUpdateEffectStyleTransient { prev ->
                                                prev.copy(accent = defaultOutlineTabAccent(mode))
                                            }
                                            onEndTransaction()
                                        }
                                        isEditingDetail = true
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        } else {
            val modeTitle = when (activeUiMode) {
                LayerAccentMode.OUTLINE -> "Outline"
                LayerAccentMode.BACKGROUND -> "Background"
                LayerAccentMode.SHADOW -> "Shadow"
                else -> "Outline"
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("outline_detail_controls"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { isEditingDetail = false },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("outline_detail_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                            contentDescription = "Back to Outline Options"
                        )
                    }
                    Text(
                        text = modeTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    IconButton(
                        onClick = {
                            onEndTransaction()
                            isEditingDetail = false
                        },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("outline_detail_done_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = "Done"
                        )
                    }
                }

                when (activeUiMode) {
                    LayerAccentMode.OUTLINE -> {
                        UnboundedValueSliderRow(
                            label = "Thickness",
                            value = currentAccent.outlineWidth.coerceAtLeast(0f),
                            defaultMaxRange = 40f,
                            minVal = 0.5f,
                            step = 1f,
                            sliderTag = "outline_thickness_slider",
                            onValueChange = { w ->
                                onUpdateEffectStyleTransient { prev ->
                                    prev.copy(
                                        accent = prev.accent.copy(
                                            mode = LayerAccentMode.OUTLINE,
                                            outlineWidth = w.coerceAtLeast(0.5f)
                                        )
                                    )
                                }
                            },
                            onCommit = onEndTransaction
                        )

                        OpacityPercentSliderRow(
                            opacity = currentAccent.accentOpacity,
                            sliderTag = "outline_opacity_slider",
                            onOpacityChange = { op ->
                                onUpdateEffectStyleTransient { prev ->
                                    prev.copy(accent = prev.accent.copy(accentOpacity = op))
                                }
                            },
                            onCommit = onEndTransaction
                        )
                    }

                    LayerAccentMode.BACKGROUND -> {
                        UnboundedValueSliderRow(
                            label = "Radius",
                            value = currentAccent.bgCornerRadius.coerceAtLeast(0f),
                            defaultMaxRange = 60f,
                            minVal = 0f,
                            step = 2f,
                            sliderTag = "outline_bg_radius_slider",
                            onValueChange = { r ->
                                onUpdateEffectStyleTransient { prev ->
                                    prev.copy(
                                        accent = prev.accent.copy(
                                            mode = LayerAccentMode.BACKGROUND,
                                            bgCornerRadius = r.coerceAtLeast(0f)
                                        )
                                    )
                                }
                            },
                            onCommit = onEndTransaction
                        )

                        UnboundedValueSliderRow(
                            label = "Left Padding",
                            value = currentAccent.effectiveBgPaddingLeft,
                            defaultMaxRange = 180f,
                            minVal = -20f,
                            step = 4f,
                            sliderTag = "outline_bg_pad_left_slider",
                            onValueChange = { p ->
                                onUpdateEffectStyleTransient { prev ->
                                    prev.copy(
                                        accent = prev.accent.copy(
                                            mode = LayerAccentMode.BACKGROUND,
                                            bgPadding = 0f,
                                            bgPaddingLeft = p,
                                            bgPaddingRight = prev.accent.effectiveBgPaddingRight,
                                            bgPaddingTop = prev.accent.effectiveBgPaddingTop,
                                            bgPaddingBottom = prev.accent.effectiveBgPaddingBottom
                                        )
                                    )
                                }
                            },
                            onCommit = onEndTransaction
                        )

                        UnboundedValueSliderRow(
                            label = "Right Padding",
                            value = currentAccent.effectiveBgPaddingRight,
                            defaultMaxRange = 180f,
                            minVal = -20f,
                            step = 4f,
                            sliderTag = "outline_bg_pad_right_slider",
                            onValueChange = { p ->
                                onUpdateEffectStyleTransient { prev ->
                                    prev.copy(
                                        accent = prev.accent.copy(
                                            mode = LayerAccentMode.BACKGROUND,
                                            bgPadding = 0f,
                                            bgPaddingLeft = prev.accent.effectiveBgPaddingLeft,
                                            bgPaddingRight = p,
                                            bgPaddingTop = prev.accent.effectiveBgPaddingTop,
                                            bgPaddingBottom = prev.accent.effectiveBgPaddingBottom
                                        )
                                    )
                                }
                            },
                            onCommit = onEndTransaction
                        )

                        UnboundedValueSliderRow(
                            label = "Up Padding",
                            value = currentAccent.effectiveBgPaddingTop,
                            defaultMaxRange = 180f,
                            minVal = -20f,
                            step = 4f,
                            sliderTag = "outline_bg_pad_top_slider",
                            onValueChange = { p ->
                                onUpdateEffectStyleTransient { prev ->
                                    prev.copy(
                                        accent = prev.accent.copy(
                                            mode = LayerAccentMode.BACKGROUND,
                                            bgPadding = 0f,
                                            bgPaddingLeft = prev.accent.effectiveBgPaddingLeft,
                                            bgPaddingRight = prev.accent.effectiveBgPaddingRight,
                                            bgPaddingTop = p,
                                            bgPaddingBottom = prev.accent.effectiveBgPaddingBottom
                                        )
                                    )
                                }
                            },
                            onCommit = onEndTransaction
                        )

                        UnboundedValueSliderRow(
                            label = "Down Padding",
                            value = currentAccent.effectiveBgPaddingBottom,
                            defaultMaxRange = 180f,
                            minVal = -20f,
                            step = 4f,
                            sliderTag = "outline_bg_pad_bottom_slider",
                            onValueChange = { p ->
                                onUpdateEffectStyleTransient { prev ->
                                    prev.copy(
                                        accent = prev.accent.copy(
                                            mode = LayerAccentMode.BACKGROUND,
                                            bgPadding = 0f,
                                            bgPaddingLeft = prev.accent.effectiveBgPaddingLeft,
                                            bgPaddingRight = prev.accent.effectiveBgPaddingRight,
                                            bgPaddingTop = prev.accent.effectiveBgPaddingTop,
                                            bgPaddingBottom = p
                                        )
                                    )
                                }
                            },
                            onCommit = onEndTransaction
                        )

                        OpacityPercentSliderRow(
                            opacity = currentAccent.accentOpacity,
                            sliderTag = "outline_bg_opacity_slider",
                            onOpacityChange = { op ->
                                onUpdateEffectStyleTransient { prev ->
                                    prev.copy(accent = prev.accent.copy(accentOpacity = op))
                                }
                            },
                            onCommit = onEndTransaction
                        )
                    }

                    LayerAccentMode.SHADOW -> {
                        UnboundedValueSliderRow(
                            label = "Spread",
                            value = currentAccent.shadowSpread.coerceAtLeast(0f),
                            defaultMaxRange = 60f,
                            minVal = 0f,
                            step = 2f,
                            sliderTag = "outline_shadow_spread_slider",
                            onValueChange = { s ->
                                onUpdateEffectStyleTransient { prev ->
                                    prev.copy(
                                        accent = prev.accent.copy(
                                            mode = LayerAccentMode.SHADOW,
                                            shadowSpread = s.coerceAtLeast(0f),
                                            shadowDistance = 0f
                                        )
                                    )
                                }
                            },
                            onCommit = onEndTransaction
                        )

                        UnboundedValueSliderRow(
                            label = "Stroke",
                            value = currentAccent.shadowBlur.coerceAtLeast(0f),
                            defaultMaxRange = 60f,
                            minVal = 0f,
                            step = 2f,
                            sliderTag = "outline_shadow_stroke_slider",
                            onValueChange = { b ->
                                onUpdateEffectStyleTransient { prev ->
                                    prev.copy(
                                        accent = prev.accent.copy(
                                            mode = LayerAccentMode.SHADOW,
                                            shadowBlur = b.coerceAtLeast(0f)
                                        )
                                    )
                                }
                            },
                            onCommit = onEndTransaction
                        )

                        OpacityPercentSliderRow(
                            opacity = currentAccent.accentOpacity,
                            sliderTag = "outline_shadow_opacity_slider",
                            onOpacityChange = { op ->
                                onUpdateEffectStyleTransient { prev ->
                                    prev.copy(accent = prev.accent.copy(accentOpacity = op))
                                }
                            },
                            onCommit = onEndTransaction
                        )
                    }

                    else -> Unit
                }

                Text(
                    text = "Color",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
                OutlineColorSwatchesRow(
                    selectedArgb = currentAccent.accentColorArgb,
                    onOpenPalette = { showColorPalette = true },
                    onLaunchEyedropper = { onLaunchEyedropper(EyedropperTarget.FILTER_ACCENT) },
                    onSelectColor = { c ->
                        onUpdateEffectStyleTransient { prev ->
                            prev.copy(accent = prev.accent.copy(accentColorArgb = c))
                        }
                        onEndTransaction()
                    }
                )

                Button(
                    onClick = {
                        onUpdateEffectStyleTransient { prev ->
                            prev.copy(accent = defaultOutlineTabAccent(activeUiMode))
                        }
                        onEndTransaction()
                    },
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .minimumInteractiveComponentSize()
                        .testTag("outline_reset_button")
                ) {
                    Text("Reset", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }

    if (showColorPalette) {
        ColorPalettePickerDialog(
            initialArgb = currentAccent.accentColorArgb,
            onColorSelected = { chosenArgb ->
                onUpdateEffectStyleTransient { prev ->
                    prev.copy(accent = prev.accent.copy(accentColorArgb = chosenArgb))
                }
                onEndTransaction()
                showColorPalette = false
            },
            onDismiss = { showColorPalette = false }
        )
    }
}

private fun defaultOutlineTabAccent(mode: LayerAccentMode): LayerAccentStyle {
    return when (mode) {
        LayerAccentMode.NONE -> LayerAccentStyle(mode = LayerAccentMode.NONE)
        LayerAccentMode.OUTLINE -> LayerAccentStyle(
            mode = LayerAccentMode.OUTLINE,
            outlineWidth = 4f,
            accentColorArgb = 0xFF000000L,
            accentOpacity = 1f
        )
        LayerAccentMode.BACKGROUND -> LayerAccentStyle(
            mode = LayerAccentMode.BACKGROUND,
            accentColorArgb = 0xFF000000L,
            accentOpacity = 1f,
            bgCornerRadius = 0f,
            bgPadding = 0f,
            bgPaddingLeft = 0f,
            bgPaddingRight = 0f,
            bgPaddingTop = 0f,
            bgPaddingBottom = 0f
        )
        LayerAccentMode.SHADOW -> LayerAccentStyle(
            mode = LayerAccentMode.SHADOW,
            accentColorArgb = 0xFF000000L,
            accentOpacity = 1f,
            shadowSpread = 10f,
            shadowBlur = 12f,
            shadowDistance = 0f
        )
        else -> LayerAccentStyle(mode = LayerAccentMode.NONE)
    }
}

@Composable
private fun UnboundedValueSliderRow(
    label: String,
    value: Float,
    defaultMaxRange: Float,
    minVal: Float,
    step: Float,
    sliderTag: String,
    onValueChange: (Float) -> Unit,
    onCommit: () -> Unit
) {
    val dynamicMax = maxOf(
        defaultMaxRange,
        (ceil((value + step * 4f) / 50f) * 50f).coerceAtLeast(defaultMaxRange)
    )
    val dynamicMin = minOf(minVal, value)

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .clickable {
                            onValueChange((value - step).coerceAtLeast(minVal))
                            onCommit()
                        }
                        .testTag("${sliderTag}_minus"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Remove,
                        contentDescription = "Decrease $label",
                        modifier = Modifier.size(16.dp)
                    )
                }
                Text(
                    text = String.format(Locale.US, "%.0f", value),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .clickable {
                            onValueChange(value + step)
                            onCommit()
                        }
                        .testTag("${sliderTag}_plus"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = "Increase $label",
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
        Slider(
            value = value.coerceIn(dynamicMin, dynamicMax),
            onValueChange = onValueChange,
            onValueChangeFinished = onCommit,
            valueRange = dynamicMin..dynamicMax,
            modifier = Modifier.testTag(sliderTag)
        )
    }
}

@Composable
private fun OpacityPercentSliderRow(
    opacity: Float,
    sliderTag: String,
    onOpacityChange: (Float) -> Unit,
    onCommit: () -> Unit
) {
    val pct = (opacity.coerceIn(0f, 1f) * 100f).roundToInt()
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Opacity",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "$pct%",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Slider(
            value = opacity.coerceIn(0f, 1f),
            onValueChange = { onOpacityChange(it.coerceIn(0f, 1f)) },
            onValueChangeFinished = onCommit,
            valueRange = 0f..1f,
            modifier = Modifier.testTag(sliderTag)
        )
    }
}

@Composable
private fun OutlineColorSwatchesRow(
    selectedArgb: Long,
    onOpenPalette: () -> Unit,
    onLaunchEyedropper: () -> Unit,
    onSelectColor: (Long) -> Unit
) {
    val swatches = remember {
        (listOf(0xFF000000L, 0xFFFFFFFFL) + LAYER_COLORS).distinct()
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(1.5.dp, StudioAzure, CircleShape)
                .clickable(onClick = onLaunchEyedropper)
                .testTag("outline_color_eyedropper"),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Colorize,
                contentDescription = "Pick Color with Pen Tool",
                tint = StudioAzure,
                modifier = Modifier.size(16.dp)
            )
        }
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(
                    Brush.sweepGradient(
                        listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)
                    )
                )
                .border(1.5.dp, Color.White, CircleShape)
                .clickable(onClick = onOpenPalette)
                .testTag("outline_color_palette"),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Palette,
                contentDescription = "Open Color Palette",
                tint = Color.White,
                modifier = Modifier.size(15.dp)
            )
        }
        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            swatches.forEachIndexed { idx, argb ->
                val selected = selectedArgb == argb
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color(argb.toInt()))
                        .border(
                            width = if (selected) 2.5.dp else 1.dp,
                            color = if (selected) StudioEmerald else MaterialTheme.colorScheme.outline,
                            shape = CircleShape
                        )
                        .clickable { onSelectColor(argb) }
                        .testTag("outline_color_swatch_$idx")
                )
            }
        }
    }
}

@Composable
private fun OutlineModeCard(
    mode: LayerAccentMode,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cardShape = RoundedCornerShape(14.dp)
    val cardBg = Color(0xFF1E2229)
    val borderColor = if (selected) Color(0xFF9AA3B2) else Color(0xFF2D323B)
    val borderW = if (selected) 1.75.dp else 1.dp

    Box(
        modifier = modifier
            .height(74.dp)
            .clip(cardShape)
            .background(cardBg)
            .border(borderW, borderColor, cardShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .semantics { contentDescription = mode.label }
            .testTag("outline_mode_card_${mode.name.lowercase()}"),
        contentAlignment = Alignment.Center
    ) {
        when (mode) {
            LayerAccentMode.NONE -> {
                Text(
                    text = "None",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFFA0A7B3)
                )
            }
            LayerAccentMode.OUTLINE -> {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = "Outline",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.Black,
                        style = MaterialTheme.typography.titleMedium.copy(
                            drawStyle = Stroke(width = 6f, join = StrokeJoin.Round)
                        )
                    )
                    Text(
                        text = "Outline",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
            }
            LayerAccentMode.BACKGROUND -> {
                val textMeasurer = rememberTextMeasurer()
                val labelStyle = TextStyle(
                    fontSize = 12.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFF14161A),
                    textAlign = TextAlign.Center
                )
                val topMeasured = remember(textMeasurer) {
                    textMeasurer.measure("Text", style = labelStyle)
                }
                val botMeasured = remember(textMeasurer) {
                    textMeasurer.measure("Background", style = labelStyle)
                }
                Box(contentAlignment = Alignment.Center) {
                    Canvas(modifier = Modifier.matchParentSize()) {
                        val cx = size.width * 0.5f
                        val cy = size.height * 0.5f
                        val padX = 9.dp.toPx()
                        val padY = 4.dp.toPx()
                        val topW = topMeasured.size.width.toFloat()
                        val topH = topMeasured.size.height.toFloat()
                        val botW = botMeasured.size.width.toFloat()
                        val botH = botMeasured.size.height.toFloat()
                        val totalH = topH + botH
                        val topY = cy - totalH * 0.5f
                        val botY = topY + topH
                        val r1 = android.graphics.RectF(
                            cx - topW * 0.5f - padX,
                            topY - padY,
                            cx + topW * 0.5f + padX,
                            botY + 2f
                        )
                        val r2 = android.graphics.RectF(
                            cx - botW * 0.5f - padX,
                            botY - 2f,
                            cx + botW * 0.5f + padX,
                            botY + botH + padY
                        )
                        val unionPath = android.graphics.Path().apply {
                            addRect(r1, android.graphics.Path.Direction.CW)
                            op(
                                android.graphics.Path().apply {
                                    addRect(r2, android.graphics.Path.Direction.CW)
                                },
                                android.graphics.Path.Op.UNION
                            )
                        }
                        val pillPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                            color = android.graphics.Color.WHITE
                            pathEffect = android.graphics.CornerPathEffect(6.dp.toPx())
                        }
                        drawIntoCanvas { canvas ->
                            canvas.nativeCanvas.drawPath(unionPath, pillPaint)
                        }
                    }
                    Text(
                        text = "Text\nBackground",
                        style = labelStyle,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
            LayerAccentMode.SHADOW -> {
                Text(
                    text = "Shadow",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        shadow = Shadow(
                            color = Color.Black.copy(alpha = 0.95f),
                            offset = Offset(0f, 0f),
                            blurRadius = 10f
                        )
                    )
                )
            }
            else -> Unit
        }

        if (selected && mode != LayerAccentMode.NONE) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f))
                    .padding(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = "Adjust ${mode.label}",
                    tint = Color.White,
                    modifier = Modifier.size(13.dp)
                )
            }
        }
    }
}
