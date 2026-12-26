package com.longipinnatus.screentrans

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.util.AttributeSet
import android.util.Log
import android.view.View
import androidx.core.graphics.withTranslation
import kotlin.math.max

class OverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
    private var textBlocks: List<TextBlock> = emptyList(),
    private var textElements: List<TextElement> = emptyList(),
    private val settings: AppSettings.SettingsData = AppSettings.SettingsData(),
) : View(context, attrs, defStyleAttr) {

    private val locationOnScreen = IntArray(2)
    private val debugRect = RectF()
    private var autoHideRunnable: Runnable? = null
    private var streamingDeadline: Long = 0L

    private val textPaint = TextPaint().apply {
        color = Color.WHITE
        isAntiAlias = true

        val baseTypeface = settings.overlayFontPath.takeIf { it.isNotEmpty() }?.let { path ->
            try {
                Typeface.createFromFile(path)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load custom font from $path", e)
                null
            }
        } ?: Typeface.DEFAULT

        val style = when {
            settings.overlayFontBold && settings.overlayFontItalic -> Typeface.BOLD_ITALIC
            settings.overlayFontBold -> Typeface.BOLD
            settings.overlayFontItalic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }

        typeface = Typeface.create(baseTypeface, style)
    }

    private val bgPaint = Paint().apply {
        val alpha = (settings.overlayMaskRatio * 255).toInt()
        color = Color.argb(alpha, 0, 0, 0)
    }

    private val boxPaint = Paint().apply {
        color = Color.RED
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }

    private val rawBoxPaint = Paint().apply {
        color = Color.GREEN
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }

    init {
        normalizeBlockFontSizes(textBlocks)
    }

    fun updateData(newTextBlocks: List<TextBlock>) {
        normalizeBlockFontSizes(newTextBlocks)
        this.textBlocks = newTextBlocks.toList()
        invalidate()
    }

    fun startAutoHideTimer() {
        if (!settings.autoHide) return

        // Cancel/reset old tasks (defensive, ensuring no double scheduling)
        cancelPendingHide()

        val delay = calculateDelay()
        scheduleHideTask(delay)
    }

    fun updateStreamingDeadline(incrementalTextLength: Int) {
        if (incrementalTextLength <= 0) return

        val currentTime = System.currentTimeMillis()
        streamingDeadline = max(streamingDeadline, currentTime) + (incrementalTextLength.toLong() * settings.durationPerWordMs)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        // Get the current view's absolute position offset on the screen
        getLocationOnScreen(locationOnScreen)

        val screenWidth = resources.displayMetrics.widthPixels
        val screenHeight = resources.displayMetrics.heightPixels

        if (textBlocks.isEmpty()) {
            Log.d(TAG, "onDraw: mergedBlocks is empty")
        }

        textBlocks.forEach { block ->
            val text = block.translatedText
            if (text == null) {
                Log.d(TAG, "onDraw: block text is null, bounds=${block.bounds}")
                return@forEach
            }
            val bounds = block.bounds

            // Check if original coordinates are out of screen bounds
            if (bounds.left < 0 || bounds.top < 0 || bounds.right > screenWidth || bounds.bottom > screenHeight) {
                Log.e(TAG, "ERROR: Block bounds out of screen! bounds=$bounds, screen=${screenWidth}x$screenHeight")
            }

            // Convert original screen coordinates to local coordinates relative to the current View
            val localLeft = bounds.left.toFloat() - locationOnScreen[0]
            val localTop = bounds.top.toFloat() - locationOnScreen[1]

            if (block.isVertical) {
                drawVerticalBlock(canvas, block, text, localLeft, localTop)
            } else {
                drawHorizontalBlock(canvas, block, text, localLeft, localTop)
            }
        }

        if (settings.showBoxes) {
            textBlocks.forEach { block ->
                debugRect.set(
                    block.bounds.left.toFloat() - locationOnScreen[0],
                    block.bounds.top.toFloat() - locationOnScreen[1],
                    block.bounds.right.toFloat() - locationOnScreen[0],
                    block.bounds.bottom.toFloat() - locationOnScreen[1]
                )
                canvas.drawRect(debugRect, boxPaint)
            }
        }

        if (settings.showRawBoxes) {
            textElements.forEach { element ->
                debugRect.set(
                    element.bounds.left.toFloat() - locationOnScreen[0],
                    element.bounds.top.toFloat() - locationOnScreen[1],
                    element.bounds.right.toFloat() - locationOnScreen[0],
                    element.bounds.bottom.toFloat() - locationOnScreen[1]
                )
                canvas.drawRect(debugRect, rawBoxPaint)
            }
        }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        cancelPendingHide()
    }

    private fun drawHorizontalBlock(canvas: Canvas, block: TextBlock, text: String, left: Float, top: Float) {
        val bounds = block.bounds
        val targetWidth = bounds.width().toFloat()
        val targetHeight = bounds.height().toFloat()

        // Apply adaptive colors
        val originalTextColor = textPaint.color
        val originalBgColor = bgPaint.color
        if (settings.adaptiveColors) {
            block.textColor?.let { textPaint.color = it }
            block.backgroundColor?.let {
                val alpha = (settings.overlayMaskRatio * 255).toInt()
                bgPaint.color = Color.argb(alpha, Color.red(it), Color.green(it), Color.blue(it))
            }
        }

        // 1. Start from the screen-normalized base font size
        val medianBoxHeight = block.lines.map { it.bounds.height().toFloat() }.median()
        val baseFontSize = block.sourceTextFontSize.takeIf { it > 0f }
            ?: estimateBlockBaseFontSize(block)
        val fm = Paint.FontMetrics()

        // 2. Calculate original line distance (only for multi-line blocks)
        val originalLinesMedianDist = block.lines
            .zipWithNext { a, b -> (b.bounds.top - a.bounds.top).toFloat() }
            .filter { it > 0 }
            .ifEmpty { null }
            ?.median()

        fun buildLayoutForSize(size: Float): StaticLayout {
            textPaint.textSize = size
            textPaint.getFontMetrics(fm)
            val currentFontHeight = fm.descent - fm.ascent
            val spacingAdd = originalLinesMedianDist
                ?.let { (it - currentFontHeight).coerceAtLeast(0f) }
                ?: 0f

            return StaticLayout.Builder.obtain(text, 0, text.length, textPaint, targetWidth.toInt().coerceAtLeast(1))
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(spacingAdd, 1.0f)
                .setIncludePad(false)
                .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) setUseLineSpacingFromFallbacks(false) }
                .build()
        }

        fun fitsInTarget(layout: StaticLayout): Boolean {
            textPaint.getFontMetrics(fm)
            val contentHeight = layout.getLineBaseline(layout.lineCount - 1) + fm.descent
            return contentHeight <= targetHeight * HEIGHT_OVERFLOW_TOLERANCE
        }

        // 3. Fit text via binary search only when the base size overflows
        var layout = buildLayoutForSize(baseFontSize)
        if (!fitsInTarget(layout) && baseFontSize > MIN_FONT_SIZE) {
            var low = MIN_FONT_SIZE
            var high = baseFontSize
            var bestLayout = buildLayoutForSize(low)
            repeat(BINARY_SEARCH_STEPS) {
                val mid = (low + high) / 2f
                val candidate = buildLayoutForSize(mid)
                if (fitsInTarget(candidate)) {
                    bestLayout = candidate
                    low = mid
                } else {
                    high = mid
                }
            }
            textPaint.textSize = low
            layout = bestLayout
        }

        textPaint.getFontMetrics(fm)
        val finalFontHeight = fm.descent - fm.ascent

        val finalWidth = max(targetWidth, (0 until layout.lineCount).maxOfOrNull { layout.getLineWidth(it) } ?: 0f)
        val finalHeight = max(targetHeight, layout.getLineBaseline(layout.lineCount - 1) + fm.descent)

        // 4. Calculate vertical offset to center the font in the box height
        val verticalOffset = ((medianBoxHeight - finalFontHeight) / 2f).coerceAtLeast(0f)

        val drawRect = RectF(left, top, left + finalWidth, top + finalHeight)

        // Check if the drawing area exceeds the current view bounds (screen bounds)
        if (drawRect.left < 0 || drawRect.top < 0 || drawRect.right > width || drawRect.bottom > height) {
            Log.e(TAG, "ERROR: Horizontal block drawn out of screen! rect=$drawRect, viewSize=${width}x${height}")
        }

        // Use a rectangular box for a "textbox" feel and better coverage of original text
        canvas.drawRect(drawRect, bgPaint)

        // Apply translation with vertical centering offset
        canvas.withTranslation(drawRect.left, drawRect.top + verticalOffset) {
            layout.draw(this)
        }

        // Restore original colors
        textPaint.color = originalTextColor
        bgPaint.color = originalBgColor
    }

    private fun drawVerticalBlock(canvas: Canvas, block: TextBlock, text: String, left: Float, top: Float) {
        val bounds = block.bounds
        val targetWidth = bounds.width().toFloat()
        val targetHeight = bounds.height().toFloat()

        // Apply adaptive colors
        val originalTextColor = textPaint.color
        val originalBgColor = bgPaint.color
        if (settings.adaptiveColors) {
            block.textColor?.let { textPaint.color = it }
            block.backgroundColor?.let {
                val alpha = (settings.overlayMaskRatio * 255).toInt()
                bgPaint.color = Color.argb(alpha, Color.red(it), Color.green(it), Color.blue(it))
            }
        }

        // Start from the screen-normalized base font size
        val medianColWidth = block.lines.map { it.bounds.width().toFloat() }.median()
        var bestTextSize = block.sourceTextFontSize.takeIf { it > 0f }
            ?: estimateBlockBaseFontSize(block)
        textPaint.textSize = bestTextSize

        // Calculate column spacing multiplier from original lines
        val colSpacingMulti = if (block.lines.size > 1) {
            val dist = block.lines.zipWithNext { a, b -> kotlin.math.abs(b.bounds.left - a.bounds.left).toFloat() }
                .filter { it > 0 }
            if (dist.isNotEmpty()) (dist.median() / medianColWidth).coerceIn(0.8f, 2.5f) else 1.2f
        } else 1.2f

        fun layoutVertical(size: Float): List<List<String>> {
            textPaint.textSize = size
            val paragraphs = text.split("\n")
            val allCols = mutableListOf<List<String>>()
            val charHeight = size * 1.1f
            val maxCharsPerCol = (targetHeight / charHeight).toInt().coerceAtLeast(1)

            paragraphs.forEach { para ->
                if (para.isEmpty()) {
                    allCols.add(emptyList())
                    return@forEach
                }
                var i = 0
                while (i < para.length) {
                    val end = minOf(i + maxCharsPerCol, para.length)
                    allCols.add(para.substring(i, end).map { it.toString() })
                    i = end
                }
            }
            return allCols
        }

        var columnGroups = layoutVertical(bestTextSize)
        val colWidth = bestTextSize * colSpacingMulti

        // Fit vertical layout via binary search only when overflowing target width
        if (columnGroups.size * colWidth > targetWidth * VERTICAL_WIDTH_OVERFLOW_TOLERANCE && bestTextSize > MIN_FONT_SIZE) {
            var low = MIN_FONT_SIZE
            var high = bestTextSize
            var bestGroups = layoutVertical(low)
            repeat(BINARY_SEARCH_STEPS) {
                val mid = (low + high) / 2f
                val candidate = layoutVertical(mid)
                if (candidate.size * (mid * colSpacingMulti) <= targetWidth * VERTICAL_WIDTH_OVERFLOW_TOLERANCE) {
                    bestGroups = candidate
                    low = mid
                } else {
                    high = mid
                }
            }
            bestTextSize = low
            textPaint.textSize = bestTextSize
            columnGroups = bestGroups
        }

        val finalColWidth = bestTextSize * colSpacingMulti
        val totalColsWidth = columnGroups.size * finalColWidth
        val finalWidth = max(targetWidth, totalColsWidth)

        val drawRect = RectF(left, top, left + finalWidth, top + targetHeight)

        // Check if the drawing area exceeds the current view bounds (screen bounds)
        if (drawRect.left < 0 || drawRect.top < 0 || drawRect.right > width || drawRect.bottom > height) {
            Log.e(TAG, "ERROR: Vertical block drawn out of screen! rect=$drawRect, viewSize=${width}x${height}")
        }

        canvas.drawRect(drawRect, bgPaint)

        val vFm = textPaint.fontMetrics
        val vFontHeight = vFm.descent - vFm.ascent
        val vOffset = (bestTextSize - vFontHeight) / 2f

        columnGroups.forEachIndexed { colIdx, chars ->
            // Vertical text is usually right-to-left
            val colX = drawRect.right - (colIdx + 1) * finalColWidth
            var currentY = drawRect.top + vOffset

            chars.forEach { charStr ->
                val charW = textPaint.measureText(charStr)
                // Draw text using ascent for precise baseline alignment
                canvas.drawText(charStr, colX + (finalColWidth - charW) / 2, currentY - vFm.ascent, textPaint)
                currentY += bestTextSize * 1.1f
            }
        }

        // Restore original colors
        textPaint.color = originalTextColor
        bgPaint.color = originalBgColor
    }

    private fun List<Float>.median(): Float {
        if (isEmpty()) throw NoSuchElementException("Cannot calculate median of an empty list")
        val sorted = sorted()
        return if (size % 2 == 0) {
            (sorted[size / 2 - 1] + sorted[size / 2]) / 2f
        } else {
            sorted[size / 2]
        }
    }

    private fun calculateDelay(): Long {
        if (settings.autoHideMode == AppSettings.AUTO_HIDE_MODE_FIXED) {
            return settings.displayDurationSec * 1000L
        }

        val currentTime = System.currentTimeMillis()

        // Explicit check: whether in "streaming translation" mode that requires cumulative budget
        val activeProfile = settings.activeProfile
        val isStreamingFlow = activeProfile.provider == AppSettings.PROVIDER_LLM && activeProfile.enableStreaming && !settings.ocrOnly

        val deadline = if (isStreamingFlow && streamingDeadline > 0) {
            // Already have a streaming cumulative budget, use that timestamp
            streamingDeadline
        } else {
            // Non-streaming (one-shot display) or OCR-only mode: calculate deadline based on total text length
            val totalLength = textBlocks.sumOf { it.translatedText?.length ?: 0 }
            currentTime + (totalLength * settings.durationPerWordMs)
        }

        return max(0L, deadline - currentTime)
    }

    private fun cancelPendingHide() {
        autoHideRunnable?.let { removeCallbacks(it) }
        autoHideRunnable = null
    }

    private fun scheduleHideTask(delay: Long) {
        val runnable = Runnable {
            OverlayManager.dismiss(OverlayManager.DismissReason.TIMER)
        }
        autoHideRunnable = runnable
        postDelayed(runnable, delay)
    }

    companion object {
        private const val TAG = "OverlayView"
        private const val MIN_FONT_SIZE = 12f
        private const val FALLBACK_BOX_SIZE_RATIO = 0.82f
        private const val FONT_CLUSTER_TOLERANCE_RATIO = 1.22f
        private const val HEIGHT_OVERFLOW_TOLERANCE = 1.08f
        private const val VERTICAL_WIDTH_OVERFLOW_TOLERANCE = 1.1f
        private const val BINARY_SEARCH_STEPS = 8

        internal fun estimateBlockBaseFontSize(block: TextBlock): Float {
            val lineSizes = block.lines.map { line ->
                if (line.tightGlyphSize > 0f) {
                    line.tightGlyphSize
                } else {
                    val extent = if (block.isVertical) line.bounds.width() else line.bounds.height()
                    extent * FALLBACK_BOX_SIZE_RATIO
                }
            }.sorted()

            if (lineSizes.isEmpty()) return MIN_FONT_SIZE
            val mid = lineSizes.size / 2
            val median = if (lineSizes.size % 2 == 0) {
                (lineSizes[mid - 1] + lineSizes[mid]) / 2f
            } else {
                lineSizes[mid]
            }
            return median.coerceAtLeast(MIN_FONT_SIZE)
        }

        internal fun normalizeBlockFontSizes(blocks: List<TextBlock>) {
            if (blocks.isEmpty()) return

            blocks.groupBy { it.isVertical }.values.forEach { sameOrientBlocks ->
                val entries = sameOrientBlocks
                    .map { it to estimateBlockBaseFontSize(it) }
                    .sortedBy { it.second }

                val clusters = mutableListOf<MutableList<Pair<TextBlock, Float>>>()
                for (entry in entries) {
                    val lastCluster = clusters.lastOrNull()
                    if (lastCluster != null && entry.second <= lastCluster.first().second * FONT_CLUSTER_TOLERANCE_RATIO) {
                        lastCluster.add(entry)
                    } else {
                        clusters.add(mutableListOf(entry))
                    }
                }

                for (cluster in clusters) {
                    val weightedSamples = cluster.flatMap { (block, size) ->
                        List(block.lines.size.coerceAtLeast(1)) { size }
                    }.sorted()
                    val mid = weightedSamples.size / 2
                    val unifiedSize = if (weightedSamples.size % 2 == 0) {
                        (weightedSamples[mid - 1] + weightedSamples[mid]) / 2f
                    } else {
                        weightedSamples[mid]
                    }.coerceAtLeast(MIN_FONT_SIZE)

                    cluster.forEach { (block, _) ->
                        block.sourceTextFontSize = unifiedSize
                    }
                }
            }
        }
    }
}
