package com.example.fonts

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Typeface
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.MetricAffectingSpan
import android.util.LruCache
import com.example.model.EmojiSourceMode
import com.example.model.LayerAccentMode
import com.example.model.TextAlignOption
import com.example.model.TextLayer
import com.example.model.TextStylePreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ceil
import kotlin.math.roundToInt

data class GlyphCacheKey(
    val fontId: String,
    val text: String,
    val targetBucketPx: Int,
    val colorArgb: Long,
    val strokeColorArgb: Long,
    val strokeWidth: Float,
    val isBold: Boolean,
    val isItalic: Boolean,
    val glowEnabled: Boolean
)

data class CachedGlyph(
    val bitmap: Bitmap,
    val renderedPx: Int,
    val byteCount: Int
)

class EmojiSpanSegment(
    val start: Int,
    val end: Int,
    val isEmoji: Boolean
)

private class CustomEmojiFontSpan(
    private val emojiTypeface: Typeface,
    private val preserveOriginalColor: Boolean,
    private val transparentForStrokePass: Boolean,
    private val layerAlpha: Int
) : MetricAffectingSpan() {
    override fun updateDrawState(tp: TextPaint) {
        tp.typeface = emojiTypeface
        if (transparentForStrokePass) {
            tp.color = android.graphics.Color.TRANSPARENT
            tp.clearShadowLayer()
        } else if (preserveOriginalColor) {
            tp.color = android.graphics.Color.WHITE
            tp.alpha = layerAlpha
        }
    }

    override fun updateMeasureState(tp: TextPaint) {
        tp.typeface = emojiTypeface
    }
}

data class MeasuredTextBounds(
    val widthPx: Float,
    val heightPx: Float
)

/**
 * Vector-first font & Color Emoji rendering engine:
 * - Bounded LRU Typeface cache (plus pinned active-document typefaces) so browsing thousands of fonts never leaks memory.
 * - Async IO Typeface loading (`loadTypefaceAsync`) + O(1) non-blocking memory lookup (`getCachedTypefaceOrNull`)
 *   so font browser scrolling never performs synchronous disk I/O or font parsing on the UI thread.
 * - Resolution-independent vector rendering directly from TTF/OTF/SFNT outlines at any zoom level.
 * - Preserves custom TTF/OTF Typeface identity even when Bold/Italic toggles are used (via isFakeBoldText & textSkewX),
 *   and accurately isolates emoji runs for System vs Application emoji source mode.
 */
class FontRenderEngine(private val context: Context) {

    private val typefaceLru = object : LruCache<String, Typeface>(96) {}
    private val pinnedTypefaces = ConcurrentHashMap<String, Typeface>()
    private val metadataIndex = ConcurrentHashMap<String, FontMetadata>()
    private val loadLocks = ConcurrentHashMap<String, Mutex>()

    private val maxCacheBytes = 32 * 1024 * 1024 // 32 MB bounded memory for optional glyph bitmaps
    private val glyphCache = object : LruCache<GlyphCacheKey, CachedGlyph>(maxCacheBytes) {
        override fun sizeOf(key: GlyphCacheKey, value: CachedGlyph): Int = value.byteCount
    }

    private data class TightInkCacheKey(
        val text: String,
        val fontId: String,
        val fontSizeQuarterPx: Int,
        val isBold: Boolean,
        val isItalic: Boolean,
        val isUnderline: Boolean,
        val isStrikethrough: Boolean,
        val letterSpacing: Float,
        val wordSpacing: Float,
        val lineSpacingMultiplier: Float,
        val alignOrdinal: Int,
        val layoutWidth: Int,
        val emojiSourceModeOrdinal: Int,
        val appEmojiFontId: String?
    )

    private val tightInkCache = object : LruCache<TightInkCacheKey, TightInkBounds>(192) {}

    @Volatile private var cacheHits = 0L
    @Volatile private var cacheMisses = 0L
    @Volatile private var lastRasterMs = 0.0
    @Volatile private var totalRasterMs = 0.0
    @Volatile private var rasterCount = 0L
    @Volatile private var lastRequestedPx = 0
    @Volatile private var lastRenderedPx = 0

    fun registerFonts(fonts: List<FontMetadata>) {
        fonts.forEach { meta ->
            metadataIndex[meta.id] = meta
        }
    }

    fun getMetadata(fontId: String): FontMetadata? = metadataIndex[fontId]

    fun getCachedTypefaceOrNull(fontId: String): Typeface? {
        pinnedTypefaces[fontId]?.let { return it }
        return typefaceLru.get(fontId)
    }

    fun pinFonts(fontIds: Set<String>) {
        val currentKeys = pinnedTypefaces.keys.toList()
        currentKeys.forEach { id ->
            if (id !in fontIds) {
                pinnedTypefaces.remove(id)
            }
        }
        fontIds.forEach { id ->
            if (!pinnedTypefaces.containsKey(id)) {
                typefaceLru.get(id)?.let { pinnedTypefaces[id] = it }
            }
        }
    }

    suspend fun loadTypefaceAsync(fontId: String): Typeface {
        getCachedTypefaceOrNull(fontId)?.let { return it }
        val lock = loadLocks.computeIfAbsent(fontId) { Mutex() }
        return lock.withLock {
            getCachedTypefaceOrNull(fontId)?.let { return it }
            val loaded = withContext(Dispatchers.IO) {
                loadTypefaceInternal(metadataIndex[fontId])
            }
            typefaceLru.put(fontId, loaded)
            loaded
        }
    }

    fun getTypeface(fontId: String): Typeface {
        getCachedTypefaceOrNull(fontId)?.let { return it }
        val meta = metadataIndex[fontId]
        val loaded = loadTypefaceInternal(meta)
        typefaceLru.put(fontId, loaded)
        return loaded
    }

    fun evictFont(fontId: String) {
        pinnedTypefaces.remove(fontId)
        typefaceLru.remove(fontId)
        metadataIndex.remove(fontId)
        loadLocks.remove(fontId)
        tightInkCache.evictAll()
        glyphCache.snapshot().keys.filter { it.fontId == fontId }.forEach { glyphCache.remove(it) }
    }

    private fun loadTypefaceInternal(meta: FontMetadata?): Typeface {
        if (meta == null) return Typeface.DEFAULT
        return runCatching {
            when (meta.source) {
                FontSource.BUNDLED -> {
                    Typeface.createFromAsset(context.assets, meta.storagePath)
                }
                FontSource.IMPORTED -> {
                    val path = meta.renderablePath ?: meta.storagePath
                    val file = File(path)
                    if (file.exists()) Typeface.createFromFile(file) else Typeface.DEFAULT
                }
            }
        }.getOrElse { Typeface.DEFAULT }
    }

    private fun createTextPaint(
        layer: TextLayer,
        effectiveFontSizePx: Float,
        isPureColorEmojiFont: Boolean
    ): TextPaint {
        val baseTypeface = getTypeface(layer.fontId)
        val layerAlpha = (layer.opacity * 255f).roundToInt().coerceIn(0, 255)
        return TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
            // Keep exact custom Typeface untouched so Android never reverts single-weight TTFs back to Roboto!
            this.typeface = baseTypeface
            this.isFakeBoldText = layer.isBold
            this.textSkewX = if (layer.isItalic) -0.22f else 0f
            this.isUnderlineText = layer.isUnderline
            this.isStrikeThruText = layer.isStrikethrough
            this.textSize = effectiveFontSizePx.coerceAtLeast(8f)
            this.letterSpacing = layer.letterSpacing
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                this.wordSpacing = layer.wordSpacing
            }
            // Keep vector outlines geometrically pure across all zoom/renderScale factors
            this.hinting = Paint.HINTING_OFF
            if (!isPureColorEmojiFont) {
                val colorInt = layer.colorArgb.toInt()
                this.color = colorInt
                this.alpha = ((android.graphics.Color.alpha(colorInt) / 255f) * layer.opacity * 255f)
                    .roundToInt().coerceIn(0, 255)
            } else {
                this.color = android.graphics.Color.WHITE
                this.alpha = layerAlpha
            }
        }
    }

    private data class TightInkBounds(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val lineRects: List<RectF> = emptyList()
    ) {
        val width: Float get() = (right - left).coerceAtLeast(4f)
        val height: Float get() = (bottom - top).coerceAtLeast(4f)
        val centerX: Float get() = (left + right) * 0.5f
        val centerY: Float get() = (top + bottom) * 0.5f
    }

    private data class CombinedTextBounds(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
        val bgLineRects: List<RectF> = emptyList()
    ) {
        val width: Float get() = (right - left).coerceAtLeast(4f)
        val height: Float get() = (bottom - top).coerceAtLeast(4f)
        val centerX: Float get() = (left + right) * 0.5f
        val centerY: Float get() = (top + bottom) * 0.5f
    }

    private fun computeTightLayoutInkBounds(
        layer: TextLayer,
        layout: StaticLayout,
        paint: TextPaint,
        rawText: String,
        effectiveFontSizePx: Float,
        alignment: Layout.Alignment,
        layoutWidth: Int,
        emojiSourceMode: EmojiSourceMode,
        appEmojiFontId: String?
    ): TightInkBounds {
        val cacheKey = TightInkCacheKey(
            text = rawText,
            fontId = layer.fontId,
            fontSizeQuarterPx = (effectiveFontSizePx * 4f).roundToInt(),
            isBold = layer.isBold,
            isItalic = layer.isItalic,
            isUnderline = layer.isUnderline,
            isStrikethrough = layer.isStrikethrough,
            letterSpacing = layer.letterSpacing,
            wordSpacing = layer.wordSpacing,
            lineSpacingMultiplier = layer.lineSpacingMultiplier,
            alignOrdinal = alignment.ordinal,
            layoutWidth = layoutWidth,
            emojiSourceModeOrdinal = emojiSourceMode.ordinal,
            appEmojiFontId = appEmojiFontId
        )
        tightInkCache.get(cacheKey)?.let { return it }

        val lineCount = layout.lineCount.coerceAtLeast(1)
        val trailingGap = if (layer.letterSpacing > 0f) layer.letterSpacing * effectiveFontSizePx else 0f
        var minLeft = Float.POSITIVE_INFINITY
        var maxRight = Float.NEGATIVE_INFINITY
        var firstNonEmptyLine: Int? = null
        var lastNonEmptyLine: Int? = null

        var approxMinX = Float.POSITIVE_INFINITY
        var approxMaxX = Float.NEGATIVE_INFINITY
        for (i in 0 until layout.lineCount) {
            val start = layout.getLineStart(i).coerceIn(0, rawText.length)
            val visEnd = layout.getLineVisibleEnd(i).coerceIn(start, rawText.length)
            if (visEnd > start) {
                val lLeft = layout.getLineLeft(i)
                val lMax = layout.getLineMax(i)
                val lRight = (lLeft + lMax - trailingGap).coerceAtLeast(lLeft + 2f)
                if (lLeft < minLeft) minLeft = lLeft
                if (lRight > maxRight) maxRight = lRight
                if (lLeft < approxMinX) approxMinX = lLeft
                if (lRight > approxMaxX) approxMaxX = maxOf(lRight, layout.getLineRight(i))
                if (firstNonEmptyLine == null) firstNonEmptyLine = i
                lastNonEmptyLine = i
            }
        }

        if (!minLeft.isFinite() || !maxRight.isFinite()) {
            val fallbackW = (0 until layout.lineCount).maxOfOrNull { layout.getLineWidth(it) } ?: 20f
            minLeft = 0f
            maxRight = fallbackW.coerceAtLeast(4f)
            approxMinX = minLeft
            approxMaxX = maxRight
        }

        val fm = paint.fontMetrics
        val topIdx = (firstNonEmptyLine ?: 0).coerceIn(0, lineCount - 1)
        val botIdx = (lastNonEmptyLine ?: (lineCount - 1)).coerceIn(topIdx, lineCount - 1)
        val fallbackTop = layout.getLineBaseline(topIdx) + fm.ascent
        val fallbackBottom = (layout.getLineBaseline(botIdx) + fm.descent).coerceAtLeast(fallbackTop + 4f)

        val measuredInk = if (rawText.isNotBlank()) {
            runCatching {
                val probeMargin = (effectiveFontSizePx * 0.55f).coerceIn(16f, 180f)
                val worldLeft = approxMinX - probeMargin
                val worldTop = minOf(fallbackTop, 0f) - probeMargin
                val worldRight = approxMaxX + probeMargin
                val worldBottom = maxOf(fallbackBottom, layout.height.toFloat()) + probeMargin
                val worldW = (worldRight - worldLeft).coerceAtLeast(16f)
                val worldH = (worldBottom - worldTop).coerceAtLeast(16f)
                val maxProbeDim = 640f
                val probeScale = minOf(1f, maxProbeDim / maxOf(worldW, worldH)).coerceAtLeast(0.15f)
                val bmpW = (worldW * probeScale).roundToInt().coerceIn(8, 640)
                val bmpH = (worldH * probeScale).roundToInt().coerceIn(8, 640)

                val probePaint = TextPaint(paint).apply {
                    alpha = 255
                    if (android.graphics.Color.alpha(color) == 0) {
                        color = android.graphics.Color.WHITE
                    }
                    clearShadowLayer()
                }
                val probeStyled = buildStyledSpannable(
                    text = rawText,
                    layerFontId = layer.fontId,
                    layerAlpha = 255,
                    emojiSourceMode = emojiSourceMode,
                    appEmojiFontId = appEmojiFontId,
                    forStrokePass = false
                )
                val probeLayout = StaticLayout.Builder
                    .obtain(probeStyled, 0, probeStyled.length, probePaint, layoutWidth)
                    .setAlignment(alignment)
                    .setLineSpacing(0f, layer.lineSpacingMultiplier)
                    .setIncludePad(false)
                    .build()

                val probeBmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
                try {
                    val pc = Canvas(probeBmp)
                    pc.scale(probeScale, probeScale)
                    pc.translate(-worldLeft, -worldTop)
                    probeLayout.draw(pc)

                    val pixels = IntArray(bmpW * bmpH)
                    probeBmp.getPixels(pixels, 0, bmpW, 0, 0, bmpW, bmpH)
                    var minPxX = bmpW
                    var minPxY = bmpH
                    var maxPxX = -1
                    var maxPxY = -1
                    for (py in 0 until bmpH) {
                        val rowOffset = py * bmpW
                        for (px in 0 until bmpW) {
                            val a = (pixels[rowOffset + px] ushr 24) and 0xFF
                            if (a > 10) {
                                if (px < minPxX) minPxX = px
                                if (px > maxPxX) maxPxX = px
                                if (py < minPxY) minPxY = py
                                if (py > maxPxY) maxPxY = py
                            }
                        }
                    }
                    if (maxPxX >= minPxX && maxPxY >= minPxY) {
                        val tightL = worldLeft + minPxX / probeScale
                        val tightT = worldTop + minPxY / probeScale
                        val tightR = (worldLeft + (maxPxX + 1) / probeScale).coerceAtLeast(tightL + 2f)
                        val tightB = (worldTop + (maxPxY + 1) / probeScale).coerceAtLeast(tightT + 2f)

                        val perLineRects = mutableListOf<RectF>()
                        if (probeLayout.lineCount <= 1) {
                            perLineRects.add(RectF(tightL, tightT, tightR, tightB))
                        } else {
                            val totalLines = probeLayout.lineCount
                            for (lineIdx in 0 until totalLines) {
                                val lStart = probeLayout.getLineStart(lineIdx).coerceIn(0, rawText.length)
                                val lEnd = probeLayout.getLineEnd(lineIdx).coerceIn(lStart, rawText.length)
                                if (rawText.substring(lStart, lEnd).isBlank()) continue

                                val bandWorldTop = if (lineIdx == 0) {
                                    worldTop
                                } else {
                                    (probeLayout.getLineBottom(lineIdx - 1) + probeLayout.getLineTop(lineIdx)) * 0.5f
                                }
                                val bandWorldBottom = if (lineIdx == totalLines - 1) {
                                    worldBottom
                                } else {
                                    (probeLayout.getLineBottom(lineIdx) + probeLayout.getLineTop(lineIdx + 1)) * 0.5f
                                }
                                val pyStart = ((bandWorldTop - worldTop) * probeScale).toInt().coerceIn(0, bmpH - 1)
                                val pyEnd = ((bandWorldBottom - worldTop) * probeScale).roundToInt().coerceIn(pyStart, bmpH - 1)

                                var lMinX = bmpW
                                var lMaxX = -1
                                var lMinY = bmpH
                                var lMaxY = -1
                                for (py in pyStart..pyEnd) {
                                    val rowOff = py * bmpW
                                    for (px in 0 until bmpW) {
                                        val a = (pixels[rowOff + px] ushr 24) and 0xFF
                                        if (a > 10) {
                                            if (px < lMinX) lMinX = px
                                            if (px > lMaxX) lMaxX = px
                                            if (py < lMinY) lMinY = py
                                            if (py > lMaxY) lMaxY = py
                                        }
                                    }
                                }
                                if (lMaxX >= lMinX && lMaxY >= lMinY) {
                                    val rl = worldLeft + lMinX / probeScale
                                    val rt = worldTop + lMinY / probeScale
                                    val rr = (worldLeft + (lMaxX + 1) / probeScale).coerceAtLeast(rl + 2f)
                                    val rb = (worldTop + (lMaxY + 1) / probeScale).coerceAtLeast(rt + 2f)
                                    perLineRects.add(RectF(rl, rt, rr, rb))
                                }
                            }
                            if (perLineRects.isEmpty()) {
                                perLineRects.add(RectF(tightL, tightT, tightR, tightB))
                            }
                        }

                        TightInkBounds(
                            left = tightL,
                            top = tightT,
                            right = tightR,
                            bottom = tightB,
                            lineRects = perLineRects
                        )
                    } else null
                } finally {
                    if (!probeBmp.isRecycled) probeBmp.recycle()
                }
            }.getOrNull()
        } else null

        val result = measuredInk ?: TightInkBounds(
            left = minLeft,
            top = fallbackTop,
            right = maxRight,
            bottom = fallbackBottom,
            lineRects = listOf(RectF(minLeft, fallbackTop, maxRight, fallbackBottom))
        )
        tightInkCache.put(cacheKey, result)
        return result
    }

    private fun computeCombinedTextBounds(
        layer: TextLayer,
        ink: TightInkBounds,
        effectiveFontSizePx: Float
    ): CombinedTextBounds {
        val scaleRatio = (effectiveFontSizePx / 36f).coerceAtLeast(0.25f)
        var totalL = ink.left
        var totalT = ink.top
        var totalR = ink.right
        var totalB = ink.bottom

        if (layer.bgPillEnabled) {
            val padX = effectiveFontSizePx * 0.25f
            val padY = effectiveFontSizePx * 0.15f
            totalL = minOf(totalL, ink.left - padX)
            totalT = minOf(totalT, ink.top - padY)
            totalR = maxOf(totalR, ink.right + padX)
            totalB = maxOf(totalB, ink.bottom + padY)
        }

        if (layer.strokeWidth > 0f) {
            val halfStroke = (layer.strokeWidth * scaleRatio * 0.5f).coerceAtMost(24f)
            totalL = minOf(totalL, ink.left - halfStroke)
            totalT = minOf(totalT, ink.top - halfStroke)
            totalR = maxOf(totalR, ink.right + halfStroke)
            totalB = maxOf(totalB, ink.bottom + halfStroke)
        }

        if (layer.glowEnabled && android.graphics.Color.alpha(layer.glowColorArgb.toInt()) > 0) {
            val spreadRatio = layer.glowSpread.coerceIn(0f, 100f) / 100f
            val glowSpreadHalf = spreadRatio * 11f * scaleRatio
            val glowBlurRad = (layer.glowSize.coerceIn(0f, 100f) * 0.55f * scaleRatio + 2f * scaleRatio)
                .coerceIn(1.5f, 110f)
            val glowReach = glowSpreadHalf + glowBlurRad
            totalL = minOf(totalL, ink.left - glowReach)
            totalT = minOf(totalT, ink.top - glowReach)
            totalR = maxOf(totalR, ink.right + glowReach)
            totalB = maxOf(totalB, ink.bottom + glowReach)
        }

        val bgLineRects = mutableListOf<RectF>()
        val accent = layer.accent
        if (accent.isEnabled()) {
            when (accent.mode) {
                LayerAccentMode.OUTLINE, LayerAccentMode.REVERSE_OUTLINE -> {
                    val halfOutline = accent.outlineWidth.coerceAtLeast(0f) * scaleRatio
                    totalL = minOf(totalL, ink.left - halfOutline)
                    totalT = minOf(totalT, ink.top - halfOutline)
                    totalR = maxOf(totalR, ink.right + halfOutline)
                    totalB = maxOf(totalB, ink.bottom + halfOutline)
                }
                LayerAccentMode.BACKGROUND, LayerAccentMode.REVERSE_BACKGROUND -> {
                    val padL = accent.effectiveBgPaddingLeft * scaleRatio
                    val padR = accent.effectiveBgPaddingRight * scaleRatio
                    val padT = accent.effectiveBgPaddingTop * scaleRatio
                    val padB = accent.effectiveBgPaddingBottom * scaleRatio
                    val sourceLines = if (ink.lineRects.isNotEmpty()) {
                        ink.lineRects
                    } else {
                        listOf(RectF(ink.left, ink.top, ink.right, ink.bottom))
                    }
                    for (r in sourceLines) {
                        var rl = r.left - padL
                        var rr = r.right + padR
                        if (rr < rl + 2f) {
                            val mx = (rl + rr) * 0.5f
                            rl = mx - 1f
                            rr = mx + 1f
                        }
                        var rt = r.top - padT
                        var rb = r.bottom + padB
                        if (rb < rt + 2f) {
                            val my = (rt + rb) * 0.5f
                            rt = my - 1f
                            rb = my + 1f
                        }
                        bgLineRects.add(RectF(rl, rt, rr, rb))
                    }
                    for (idx in 0 until bgLineRects.size - 1) {
                        val cur = bgLineRects[idx]
                        val nxt = bgLineRects[idx + 1]
                        val horizOverlap = cur.right > nxt.left && nxt.right > cur.left
                        val gap = nxt.top - cur.bottom
                        if (horizOverlap && gap > -1f && gap <= effectiveFontSizePx * 0.65f && padT >= -1f && padB >= -1f) {
                            val midY = (cur.bottom + nxt.top) * 0.5f
                            cur.bottom = maxOf(cur.bottom, midY + 1f)
                            nxt.top = minOf(nxt.top, midY - 1f)
                        }
                        if (kotlin.math.abs(cur.left - nxt.left) < 3f * scaleRatio) {
                            val minL = kotlin.math.min(cur.left, nxt.left)
                            cur.left = minL
                            nxt.left = minL
                        }
                        if (kotlin.math.abs(cur.right - nxt.right) < 3f * scaleRatio) {
                            val maxR = kotlin.math.max(cur.right, nxt.right)
                            cur.right = maxR
                            nxt.right = maxR
                        }
                    }
                    for (br in bgLineRects) {
                        totalL = minOf(totalL, br.left)
                        totalT = minOf(totalT, br.top)
                        totalR = maxOf(totalR, br.right)
                        totalB = maxOf(totalB, br.bottom)
                    }
                }
                LayerAccentMode.SHADOW -> {
                    val spreadPx = accent.shadowSpread.coerceAtLeast(0f) * scaleRatio
                    val blurPx = accent.shadowBlur.coerceAtLeast(0f) * scaleRatio
                    val distPx = accent.shadowDistance.coerceAtLeast(0f) * scaleRatio
                    val dx = distPx * 0.55f
                    val dy = distPx * 0.75f
                    val reach = spreadPx + blurPx
                    totalL = minOf(totalL, ink.left + dx - reach)
                    totalT = minOf(totalT, ink.top + dy - reach)
                    totalR = maxOf(totalR, ink.right + dx + reach)
                    totalB = maxOf(totalB, ink.bottom + dy + reach)
                }
                LayerAccentMode.NONE -> Unit
            }
        }

        val presetPadHalf = PresetStyleRenderer.measureExtraPadPx(layer.preset, scaleRatio) * 0.5f
        if (presetPadHalf > 0f) {
            totalL -= presetPadHalf
            totalT -= presetPadHalf
            totalR += presetPadHalf
            totalB += presetPadHalf
        }

        return CombinedTextBounds(
            left = totalL,
            top = totalT,
            right = totalR,
            bottom = totalB,
            bgLineRects = bgLineRects
        )
    }

    fun measureTextLayerBounds(
        layer: TextLayer,
        effectiveFontSizePx: Float,
        maxWidthPx: Float,
        emojiSourceMode: EmojiSourceMode = EmojiSourceMode.SYSTEM,
        appEmojiFontId: String? = null,
        exactWrapWidthPx: Float? = null
    ): MeasuredTextBounds {
        val meta = metadataIndex[layer.fontId]
        val isPureColorEmojiFont = meta?.classification == FontClassification.COLOR_EMOJI
        val layerAlpha = (layer.opacity * 255f).roundToInt().coerceIn(0, 255)
        val paint = createTextPaint(layer, effectiveFontSizePx, isPureColorEmojiFont)
        val rawSample = layer.text.ifEmpty { " " }
        val styled = buildStyledSpannable(
            text = rawSample,
            layerFontId = layer.fontId,
            layerAlpha = layerAlpha,
            emojiSourceMode = emojiSourceMode,
            appEmojiFontId = appEmojiFontId,
            forStrokePass = false
        )
        val clampedExactW = exactWrapWidthPx?.coerceIn(24f, maxWidthPx.coerceAtLeast(24f))
        val layoutWidth = (clampedExactW ?: maxWidthPx).roundToInt().coerceAtLeast(24)
        val alignment = when (layer.align) {
            TextAlignOption.LEFT -> Layout.Alignment.ALIGN_NORMAL
            TextAlignOption.CENTER -> Layout.Alignment.ALIGN_CENTER
            TextAlignOption.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
        }
        val layout = StaticLayout.Builder
            .obtain(styled, 0, styled.length, paint, layoutWidth)
            .setAlignment(alignment)
            .setLineSpacing(0f, layer.lineSpacingMultiplier)
            .setIncludePad(false)
            .build()
        val ink = computeTightLayoutInkBounds(
            layer = layer,
            layout = layout,
            paint = paint,
            rawText = rawSample,
            effectiveFontSizePx = effectiveFontSizePx,
            alignment = alignment,
            layoutWidth = layoutWidth,
            emojiSourceMode = emojiSourceMode,
            appEmojiFontId = appEmojiFontId
        )
        val combined = computeCombinedTextBounds(
            layer = layer,
            ink = ink,
            effectiveFontSizePx = effectiveFontSizePx
        )
        return MeasuredTextBounds(
            widthPx = combined.width.coerceAtLeast(4f),
            heightPx = combined.height.coerceAtLeast(4f)
        )
    }

    fun drawTextLayerOnCanvas(
        canvas: Canvas,
        layer: TextLayer,
        effectiveFontSizePx: Float,
        maxWidthPx: Float,
        emojiSourceMode: EmojiSourceMode = EmojiSourceMode.SYSTEM,
        appEmojiFontId: String? = null,
        exactWrapWidthPx: Float? = null
    ) {
        val startNs = System.nanoTime()
        val meta = metadataIndex[layer.fontId]
        val isPureColorEmojiFont = meta?.classification == FontClassification.COLOR_EMOJI
        val layerAlpha = (layer.opacity * 255f).roundToInt().coerceIn(0, 255)
        val textPaint = createTextPaint(layer, effectiveFontSizePx, isPureColorEmojiFont)

        val styledText = buildStyledSpannable(
            text = layer.text,
            layerFontId = layer.fontId,
            layerAlpha = layerAlpha,
            emojiSourceMode = emojiSourceMode,
            appEmojiFontId = appEmojiFontId,
            forStrokePass = false
        )

        val layoutWidth = (exactWrapWidthPx?.coerceIn(24f, maxWidthPx.coerceAtLeast(24f)) ?: maxWidthPx)
            .roundToInt().coerceAtLeast(24)
        val alignment = when (layer.align) {
            TextAlignOption.LEFT -> Layout.Alignment.ALIGN_NORMAL
            TextAlignOption.CENTER -> Layout.Alignment.ALIGN_CENTER
            TextAlignOption.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE
        }

        val staticLayout = StaticLayout.Builder
            .obtain(styledText, 0, styledText.length, textPaint, layoutWidth)
            .setAlignment(alignment)
            .setLineSpacing(0f, layer.lineSpacingMultiplier)
            .setIncludePad(false)
            .build()

        val ink = computeTightLayoutInkBounds(
            layer = layer,
            layout = staticLayout,
            paint = textPaint,
            rawText = layer.text,
            effectiveFontSizePx = effectiveFontSizePx,
            alignment = alignment,
            layoutWidth = layoutWidth,
            emojiSourceMode = emojiSourceMode,
            appEmojiFontId = appEmojiFontId
        )

        val combined = computeCombinedTextBounds(
            layer = layer,
            ink = ink,
            effectiveFontSizePx = effectiveFontSizePx
        )

        canvas.save()
        canvas.translate(-combined.centerX, -combined.centerY)

        if (layer.bgPillEnabled) {
            val padX = effectiveFontSizePx * 0.25f
            val padY = effectiveFontSizePx * 0.15f
            val pillRect = android.graphics.RectF(
                ink.left - padX,
                ink.top - padY,
                ink.right + padX,
                ink.bottom + padY
            )
            val pillColorInt = layer.bgPillColorArgb.toInt()
            val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = pillColorInt
                alpha = ((android.graphics.Color.alpha(pillColorInt) / 255f) * layer.opacity * 255f)
                    .roundToInt().coerceIn(0, 255)
            }
            canvas.drawRoundRect(pillRect, effectiveFontSizePx * 0.35f, effectiveFontSizePx * 0.35f, pillPaint)
        }

        if (layer.glowEnabled && android.graphics.Color.alpha(layer.glowColorArgb.toInt()) > 0) {
            val scaleRatio = (effectiveFontSizePx / 36f).coerceAtLeast(0.25f)
            val spreadRatio = layer.glowSpread.coerceIn(0f, 100f) / 100f
            val glowColorInt = layer.glowColorArgb.toInt()
            val glowAlpha = ((android.graphics.Color.alpha(glowColorInt) / 255f) * layer.opacity * 255f)
                .roundToInt().coerceIn(0, 255)
            val glowSpreadW = spreadRatio * 22f * scaleRatio
            val glowBlurRad = (layer.glowSize.coerceIn(0f, 100f) * 0.55f * scaleRatio + 2f * scaleRatio)
                .coerceIn(1.5f, 110f)
            val glowPaint = TextPaint(textPaint).apply {
                if (!isPureColorEmojiFont) {
                    color = glowColorInt
                    alpha = glowAlpha
                    if (glowSpreadW > 0.5f) {
                        style = Paint.Style.FILL_AND_STROKE
                        strokeWidth = glowSpreadW
                        strokeJoin = Paint.Join.ROUND
                        strokeCap = Paint.Cap.ROUND
                    } else {
                        style = Paint.Style.FILL
                    }
                } else {
                    alpha = glowAlpha
                }
                maskFilter = BlurMaskFilter(glowBlurRad, BlurMaskFilter.Blur.NORMAL)
            }
            val glowLayout = StaticLayout.Builder
                .obtain(styledText, 0, styledText.length, glowPaint, layoutWidth)
                .setAlignment(alignment)
                .setLineSpacing(0f, layer.lineSpacingMultiplier)
                .setIncludePad(false)
                .build()
            glowLayout.draw(canvas)
        }

        if (layer.strokeWidth > 0f && !isPureColorEmojiFont) {
            val strokePaint = TextPaint(textPaint).apply {
                style = Paint.Style.STROKE
                color = layer.strokeColorArgb.toInt()
                alpha = ((android.graphics.Color.alpha(layer.strokeColorArgb.toInt()) / 255f) * layer.opacity * 255f)
                    .roundToInt().coerceIn(0, 255)
                strokeWidth = layer.strokeWidth * (effectiveFontSizePx / 36f)
                strokeJoin = Paint.Join.ROUND
                clearShadowLayer()
            }
            val strokeText = buildStyledSpannable(
                text = layer.text,
                layerFontId = layer.fontId,
                layerAlpha = layerAlpha,
                emojiSourceMode = emojiSourceMode,
                appEmojiFontId = appEmojiFontId,
                forStrokePass = true
            )
            val strokeLayout = StaticLayout.Builder
                .obtain(strokeText, 0, strokeText.length, strokePaint, layoutWidth)
                .setAlignment(alignment)
                .setLineSpacing(0f, layer.lineSpacingMultiplier)
                .setIncludePad(false)
                .build()
            strokeLayout.draw(canvas)
        }

        val accent = layer.accent
        val scaleRatio = (effectiveFontSizePx / 36f).coerceAtLeast(0.25f)
        val accentColorInt = accent.accentColorArgb.toInt()
        val accentAlpha = ((android.graphics.Color.alpha(accentColorInt) / 255f) *
            accent.accentOpacity.coerceIn(0f, 1f) *
            layer.opacity * 255f)
            .roundToInt().coerceIn(0, 255)
        var drawNormalForeground = true

        if (accent.isEnabled()) {
            when (accent.mode) {
                LayerAccentMode.OUTLINE -> if (!isPureColorEmojiFont && accent.outlineWidth > 0.05f && accentAlpha > 0) {
                    val outPaint = TextPaint(textPaint).apply {
                        style = Paint.Style.STROKE
                        color = accentColorInt
                        alpha = accentAlpha
                        strokeWidth = (accent.outlineWidth.coerceAtLeast(0f) * scaleRatio * 2f)
                        strokeJoin = Paint.Join.ROUND
                        strokeCap = Paint.Cap.ROUND
                        clearShadowLayer()
                    }
                    val outText = buildStyledSpannable(
                        text = layer.text,
                        layerFontId = layer.fontId,
                        layerAlpha = layerAlpha,
                        emojiSourceMode = emojiSourceMode,
                        appEmojiFontId = appEmojiFontId,
                        forStrokePass = true
                    )
                    StaticLayout.Builder
                        .obtain(outText, 0, outText.length, outPaint, layoutWidth)
                        .setAlignment(alignment)
                        .setLineSpacing(0f, layer.lineSpacingMultiplier)
                        .setIncludePad(false)
                        .build()
                        .draw(canvas)
                }
                LayerAccentMode.REVERSE_OUTLINE -> if (!isPureColorEmojiFont && accent.outlineWidth > 0.05f && accentAlpha > 0) {
                    drawNormalForeground = false
                    val outPaint = TextPaint(textPaint).apply {
                        style = Paint.Style.STROKE
                        color = accentColorInt
                        alpha = accentAlpha
                        strokeWidth = (accent.outlineWidth.coerceAtLeast(0f) * scaleRatio * 2f)
                        strokeJoin = Paint.Join.ROUND
                        strokeCap = Paint.Cap.ROUND
                        clearShadowLayer()
                    }
                    val revStrokeText = buildStyledSpannable(
                        text = layer.text,
                        layerFontId = layer.fontId,
                        layerAlpha = layerAlpha,
                        emojiSourceMode = emojiSourceMode,
                        appEmojiFontId = appEmojiFontId,
                        forStrokePass = true
                    )
                    StaticLayout.Builder
                        .obtain(revStrokeText, 0, revStrokeText.length, outPaint, layoutWidth)
                        .setAlignment(alignment)
                        .setLineSpacing(0f, layer.lineSpacingMultiplier)
                        .setIncludePad(false)
                        .build()
                        .draw(canvas)

                    val revFillPaint = TextPaint(textPaint).apply {
                        style = Paint.Style.FILL
                        color = contrastingFillColor(accentColorInt)
                        alpha = layerAlpha
                        clearShadowLayer()
                    }
                    StaticLayout.Builder
                        .obtain(styledText, 0, styledText.length, revFillPaint, layoutWidth)
                        .setAlignment(alignment)
                        .setLineSpacing(0f, layer.lineSpacingMultiplier)
                        .setIncludePad(false)
                        .build()
                        .draw(canvas)
                }
                LayerAccentMode.BACKGROUND -> if (accentAlpha > 0) {
                    val cornerPx = (accent.bgCornerRadius.coerceAtLeast(0f) * scaleRatio)
                    val unionPath = android.graphics.Path()
                    for (rect in combined.bgLineRects) {
                        val rectPath = android.graphics.Path().apply {
                            addRect(rect, android.graphics.Path.Direction.CW)
                        }
                        if (unionPath.isEmpty) {
                            unionPath.set(rectPath)
                        } else {
                            unionPath.op(rectPath, android.graphics.Path.Op.UNION)
                        }
                    }
                    if (unionPath.isEmpty) {
                        unionPath.addRect(
                            RectF(ink.left, ink.top, ink.right, ink.bottom),
                            android.graphics.Path.Direction.CW
                        )
                    }
                    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = accentColorInt
                        alpha = accentAlpha
                        if (cornerPx > 0.5f) {
                            pathEffect = android.graphics.CornerPathEffect(cornerPx)
                        }
                    }
                    canvas.drawPath(unionPath, bgPaint)
                }
                LayerAccentMode.REVERSE_BACKGROUND -> if (accentAlpha > 0) {
                    drawNormalForeground = false
                    val cornerPx = (accent.bgCornerRadius.coerceAtLeast(0f) * scaleRatio)
                    val unionPath = android.graphics.Path()
                    for (rect in combined.bgLineRects) {
                        val rectPath = android.graphics.Path().apply {
                            addRect(rect, android.graphics.Path.Direction.CW)
                        }
                        if (unionPath.isEmpty) {
                            unionPath.set(rectPath)
                        } else {
                            unionPath.op(rectPath, android.graphics.Path.Op.UNION)
                        }
                    }
                    if (unionPath.isEmpty) {
                        unionPath.addRect(
                            RectF(ink.left, ink.top, ink.right, ink.bottom),
                            android.graphics.Path.Direction.CW
                        )
                    }
                    val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = accentColorInt
                        alpha = accentAlpha
                        if (cornerPx > 0.5f) {
                            pathEffect = android.graphics.CornerPathEffect(cornerPx)
                        }
                    }
                    canvas.drawPath(unionPath, bgPaint)

                    val fgPaint = TextPaint(textPaint).apply {
                        style = Paint.Style.FILL
                        color = contrastingFillColor(accentColorInt)
                        alpha = layerAlpha
                        clearShadowLayer()
                    }
                    StaticLayout.Builder
                        .obtain(styledText, 0, styledText.length, fgPaint, layoutWidth)
                        .setAlignment(alignment)
                        .setLineSpacing(0f, layer.lineSpacingMultiplier)
                        .setIncludePad(false)
                        .build()
                        .draw(canvas)
                }
                LayerAccentMode.SHADOW -> if (accentAlpha > 0) {
                    val spreadPx = (accent.shadowSpread.coerceAtLeast(0f) * scaleRatio)
                    val blurPx = (accent.shadowBlur.coerceAtLeast(0f) * scaleRatio).coerceIn(0f, 120f)
                    val distPx = (accent.shadowDistance.coerceAtLeast(0f) * scaleRatio)
                    val shPaint = TextPaint(textPaint).apply {
                        if (!isPureColorEmojiFont) {
                            color = accentColorInt
                        }
                        alpha = accentAlpha
                        if (spreadPx > 0.2f && !isPureColorEmojiFont) {
                            style = Paint.Style.FILL_AND_STROKE
                            strokeWidth = spreadPx * 2f
                            strokeJoin = Paint.Join.ROUND
                            strokeCap = Paint.Cap.ROUND
                        } else {
                            style = Paint.Style.FILL
                        }
                        maskFilter = if (blurPx > 0.4f) {
                            BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
                        } else {
                            null
                        }
                    }
                    val shLayout = StaticLayout.Builder
                        .obtain(styledText, 0, styledText.length, shPaint, layoutWidth)
                        .setAlignment(alignment)
                        .setLineSpacing(0f, layer.lineSpacingMultiplier)
                        .setIncludePad(false)
                        .build()
                    canvas.save()
                    if (distPx > 0.05f) {
                        canvas.translate(distPx * 0.55f, distPx * 0.75f)
                    }
                    shLayout.draw(canvas)
                    canvas.restore()
                }
                LayerAccentMode.NONE -> Unit
            }
        }

        if (drawNormalForeground) {
            if (layer.preset != TextStylePreset.NONE && !isPureColorEmojiFont) {
                PresetStyleRenderer.drawStyledText(
                    canvas = canvas,
                    rawText = layer.text,
                    styledText = styledText,
                    basePaint = textPaint,
                    layoutWidth = layoutWidth,
                    alignment = alignment,
                    fontSizePx = effectiveFontSizePx,
                    layerAlpha = layerAlpha,
                    preset = layer.preset
                )
            } else {
                staticLayout.draw(canvas)
            }
        }
        canvas.restore()

        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
        lastRasterMs = elapsedMs
        totalRasterMs += elapsedMs
        rasterCount++
        lastRequestedPx = effectiveFontSizePx.roundToInt()
        lastRenderedPx = effectiveFontSizePx.roundToInt()
    }

    private fun contrastingFillColor(accentColorInt: Int): Int {
        val r = android.graphics.Color.red(accentColorInt)
        val g = android.graphics.Color.green(accentColorInt)
        val b = android.graphics.Color.blue(accentColorInt)
        val luma = 0.299 * r + 0.587 * g + 0.114 * b
        return if (luma >= 128.0) android.graphics.Color.BLACK else android.graphics.Color.WHITE
    }

    /**
     * Draws a crisp resolution-independent vector specimen centered on the given Canvas.
     * Used by the interactive font inspector zoom dialog so magnification never relies on a low-res bitmap.
     */
    fun drawSampleTextVector(
        canvas: Canvas,
        typeface: Typeface,
        isPureColorEmojiFont: Boolean,
        text: String,
        fontSizePx: Float,
        maxWidthPx: Float,
        colorArgb: Int
    ) {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
            this.typeface = typeface
            this.textSize = fontSizePx.coerceAtLeast(8f)
            this.color = if (isPureColorEmojiFont) android.graphics.Color.WHITE else colorArgb
            if (fontSizePx > 96f) {
                this.hinting = Paint.HINTING_OFF
            }
        }
        val layoutWidth = maxWidthPx.roundToInt().coerceAtLeast(64)
        val layout = StaticLayout.Builder
            .obtain(text, 0, text.length, paint, layoutWidth)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setIncludePad(true)
            .build()
        canvas.save()
        canvas.translate(-layoutWidth / 2f, -layout.height / 2f)
        layout.draw(canvas)
        canvas.restore()
    }

    fun buildStyledSpannable(
        text: String,
        layerFontId: String,
        layerAlpha: Int = 255,
        emojiSourceMode: EmojiSourceMode = EmojiSourceMode.SYSTEM,
        appEmojiFontId: String? = null,
        forStrokePass: Boolean = false
    ): SpannableStringBuilder {
        val builder = SpannableStringBuilder(text)
        if (text.isEmpty()) return builder

        val segments = segmentEmojiRuns(text)
        val useAppFont = emojiSourceMode == EmojiSourceMode.APPLICATION && !appEmojiFontId.isNullOrBlank()
        val resolvedEmojiFontId = if (useAppFont) appEmojiFontId else null
        val emojiTypeface = if (resolvedEmojiFontId != null) getTypeface(resolvedEmojiFontId) else Typeface.DEFAULT
        val emojiMeta = resolvedEmojiFontId?.let { metadataIndex[it] }
        val preserveColor = if (!useAppFont) {
            true
        } else {
            emojiMeta?.classification == FontClassification.COLOR_EMOJI ||
                (emojiMeta?.colorTableType != null && emojiMeta.colorTableType != ColorTableType.NONE)
        }

        for (seg in segments) {
            if (!seg.isEmoji) continue
            if (useAppFont && resolvedEmojiFontId == layerFontId) continue
            builder.setSpan(
                CustomEmojiFontSpan(
                    emojiTypeface = emojiTypeface,
                    preserveOriginalColor = preserveColor,
                    transparentForStrokePass = forStrokePass,
                    layerAlpha = layerAlpha
                ),
                seg.start,
                seg.end,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        return builder
    }

    fun getOrRenderGlyphBitmap(
        fontId: String,
        text: String,
        targetFontPx: Int,
        colorArgb: Long = 0xFFFFFFFF,
        strokeColorArgb: Long = 0xFF000000,
        strokeWidth: Float = 0f,
        isBold: Boolean = false,
        isItalic: Boolean = false,
        glowEnabled: Boolean = false
    ): Bitmap {
        val clampedPx = targetFontPx.coerceIn(16, 1024)
        val bucketPx = ((clampedPx + 15) / 16) * 16
        val key = GlyphCacheKey(
            fontId = fontId,
            text = text,
            targetBucketPx = bucketPx,
            colorArgb = colorArgb,
            strokeColorArgb = strokeColorArgb,
            strokeWidth = strokeWidth,
            isBold = isBold,
            isItalic = isItalic,
            glowEnabled = glowEnabled
        )

        lastRequestedPx = clampedPx
        val existing = glyphCache.get(key)
        if (existing != null && existing.renderedPx >= clampedPx) {
            cacheHits++
            lastRenderedPx = existing.renderedPx
            return existing.bitmap
        }

        cacheMisses++
        val startNs = System.nanoTime()
        val meta = metadataIndex[fontId]
        val isColorEmoji = meta?.classification == FontClassification.COLOR_EMOJI
        val baseTypeface = getTypeface(fontId)

        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
            this.typeface = baseTypeface
            this.isFakeBoldText = isBold
            this.textSkewX = if (isItalic) -0.22f else 0f
            this.textSize = bucketPx.toFloat()
            this.color = if (isColorEmoji) android.graphics.Color.WHITE else colorArgb.toInt()
        }

        val fm = paint.fontMetrics
        val lineHeight = ceil((fm.descent - fm.ascent).toDouble()).toInt().coerceAtLeast(bucketPx)
        val lines = text.split("\n").ifEmpty { listOf(" ") }
        val maxLineW = lines.maxOfOrNull { ceil(paint.measureText(it).toDouble()).toInt() }
            ?.coerceAtLeast(bucketPx) ?: bucketPx
        val pad = (bucketPx * 0.25f).roundToInt().coerceAtLeast(12)
        val bmpW = (maxLineW + pad * 2).coerceIn(32, 2048)
        val bmpH = (lineHeight * lines.size + pad * 2).coerceIn(32, 2048)

        val bitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        var y = pad - fm.ascent
        for (line in lines) {
            if (strokeWidth > 0f && !isColorEmoji) {
                val sp = Paint(paint).apply {
                    style = Paint.Style.STROKE
                    color = strokeColorArgb.toInt()
                    this.strokeWidth = strokeWidth * (bucketPx / 36f)
                    strokeJoin = Paint.Join.ROUND
                }
                canvas.drawText(line, pad.toFloat(), y, sp)
            }
            canvas.drawText(line, pad.toFloat(), y, paint)
            y += lineHeight
        }

        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
        lastRasterMs = elapsedMs
        totalRasterMs += elapsedMs
        rasterCount++
        lastRenderedPx = bucketPx

        val entry = CachedGlyph(bitmap, bucketPx, bitmap.allocationByteCount)
        glyphCache.put(key, entry)
        return bitmap
    }

    fun getDiagnosticsSnapshot(includePerFontDetails: Boolean = true): FontDiagnosticsSnapshot {
        val all = metadataIndex.values
        var bundled = 0
        var imported = 0
        var emoji = 0
        for (f in all) {
            if (f.source == FontSource.BUNDLED) bundled++ else imported++
            if (f.classification == FontClassification.COLOR_EMOJI ||
                f.classification == FontClassification.MIXED_TEXT_COLOR_EMOJI
            ) {
                emoji++
            }
        }
        val details = if (includePerFontDetails) {
            all.take(150).map { f ->
                val strikes = if (f.bitmapStrikePpem.isNotEmpty()) " • strikes=${f.bitmapStrikePpem.joinToString("/")}px" else ""
                "${f.displayName}: ${f.classification.badgeName} (${f.colorTableType.label}, ${f.glyphCount} glyphs$strikes)"
            }
        } else {
            emptyList()
        }
        return FontDiagnosticsSnapshot(
            totalFonts = all.size,
            bundledCount = bundled,
            importedCount = imported,
            colorEmojiCount = emoji,
            cacheHitCount = cacheHits,
            cacheMissCount = cacheMisses,
            cacheMemoryBytes = glyphCache.size(),
            cacheMaxBytes = maxCacheBytes,
            cacheEntryCount = glyphCache.snapshot().size,
            lastRasterizationMs = lastRasterMs,
            avgRasterizationMs = if (rasterCount > 0) totalRasterMs / rasterCount else 0.0,
            lastRequestedPx = lastRequestedPx,
            lastRenderedPx = lastRenderedPx,
            activeFontDiagnostics = details
        )
    }

    companion object {
        fun segmentEmojiRuns(text: String): List<EmojiSpanSegment> {
            if (text.isEmpty()) return emptyList()
            val segments = mutableListOf<EmojiSpanSegment>()
            var idx = 0
            var currentStart = 0
            var currentEmoji: Boolean? = null

            while (idx < text.length) {
                val cp = text.codePointAt(idx)
                val charCount = Character.charCount(cp)
                val isModOrJoin = cp == 0x200D || cp == 0xFE0F || cp == 0xFE0E ||
                    cp in 0x1F3FB..0x1F3FF || cp == 0x20E3
                val isEmojiCp = isEmojiCodePoint(cp) || (isModOrJoin && currentEmoji == true)

                if (currentEmoji == null) {
                    currentEmoji = isEmojiCp
                    currentStart = idx
                } else if (currentEmoji != isEmojiCp) {
                    segments.add(EmojiSpanSegment(currentStart, idx, currentEmoji))
                    currentEmoji = isEmojiCp
                    currentStart = idx
                }
                idx += charCount
            }
            if (currentEmoji != null && currentStart < text.length) {
                segments.add(EmojiSpanSegment(currentStart, text.length, currentEmoji))
            }
            return segments
        }

        private fun isEmojiCodePoint(cp: Int): Boolean {
            return cp in 0x1F000..0x1FAFF ||
                cp in 0x2600..0x27BF ||
                cp in 0x2300..0x23FF ||
                cp in 0x2B00..0x2BFF ||
                cp in 0x1F1E6..0x1F1FF ||
                cp == 0x00A9 || cp == 0x00AE || cp == 0x203C || cp == 0x2049 ||
                cp == 0x2122 || cp == 0x2139 || cp in 0x2194..0x21AA ||
                cp in 0x25AA..0x25FE || cp in 0x2934..0x2935 || cp in 0x3030..0x3299
        }
    }
}
