package com.longipinnatus.screentrans

import android.graphics.Color
import android.graphics.Rect
import android.util.Log
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

object OcrPostProcessor {
    private const val TAG = "OcrPostProcessor"

    // Thresholds for merging elements into lines
    private const val ELEMENTS_OVERLAP_RATIO = 0.6f
    private const val ELEMENTS_GAP_RATIO = 1.2f
    private const val ELEMENTS_MAX_SIZE_RATIO = 2.0f
    private const val ELEMENTS_MAX_COLOR_DIST = 180

    // Thresholds for merging lines into blocks
    private const val LINES_OVERLAP_RATIO = 0.5f
    private const val LINES_MAX_GAP_RATIO = 1.3f
    private const val LINES_MAX_SIZE_RATIO = 1.8f
    private const val LINES_MAX_SAME_ROW_OVERLAP_RATIO = 0.4f

    // Thresholds for inserting line breaks within a block
    private const val HARD_BREAK_PUNCTUATION_RATIO = 2.0f
    private const val HARD_BREAK_PLAIN_RATIO = 4.5f
    private const val INDENT_RATIO = 2.5f

    private val SENTENCE_END_CHARS = setOf(
        '。', '！', '？', '!', '?', '.', '…', '）', ')', '」', '』', '】', ']', '”', '"', '’'
    )

    fun process(elements: List<TextElement>, settings: AppSettings.SettingsData): List<TextBlock> {
        val copiedElements = elements.map { it.copy() }
        val (ignoredElements, filteredElements) = copiedElements.partition { shouldIgnore(it, settings) }

        val merged = if (settings.mergeTextBoxes) {
            mergeToBlocks(mergeToLines(filteredElements))
        } else {
            filteredElements.map { it.toTextBlock() }
        }

        val (ignoredMerged, filteredMerged) = merged.partition { shouldIgnore(it, settings) }

        val logEntries = buildList {
            if (ignoredElements.isNotEmpty()) {
                add(LogEntry("Ignored Elements (${ignoredElements.size})", ignoredElements.toLogJson()))
            }
            if (filteredElements.isNotEmpty()) {
                add(LogEntry("Filtered Elements (${filteredElements.size})", filteredElements.toLogJson()))
            }

            if (settings.mergeTextBoxes) {
                if (ignoredMerged.isNotEmpty()) {
                    add(LogEntry("Ignored Blocks (${ignoredMerged.size})", ignoredMerged.toLogJson()))
                }
                if (filteredMerged.isNotEmpty()) {
                    add(LogEntry("Filtered Blocks (${filteredMerged.size})", filteredMerged.toLogJson()))
                }
            }
        }

        if (logEntries.isNotEmpty()) LogManager.log(LogType.DEBUG, TAG, logEntries)

        return filteredMerged
    }

    private fun <T : OcrEntity> shouldIgnore(item: T, settings: AppSettings.SettingsData): Boolean {
        val text = item.text
        val width = item.bounds.width()
        val height = item.bounds.height()
        val isMerged = item !is TextElement
        Log.d(TAG, "Checking Text: $text, Size: $width * $height, Merged: $isMerged")

        return settings.filterRules.asSequence()
            .filter { it.enabled }
            .filter { if (isMerged) it.applyToMerged else it.applyToRaw }
            .any { rule ->
                val sizeMatch = (rule.minWidth == 0 || width < rule.minWidth) &&
                        (rule.minHeight == 0 || height < rule.minHeight)
                if (!sizeMatch) return@any false
                if (rule.regex.isEmpty()) return@any true
                rule.pattern?.containsMatchIn(text) ?: false
            }
    }

    private fun mergeToLines(elements: List<TextElement>): List<TextLine> {
        if (elements.isEmpty()) return emptyList()

        val sorted = elements.sortedWith(
            compareBy<TextElement> { it.isVertical }
                .thenBy { if (it.isVertical) -it.bounds.right else it.bounds.top }
                .thenBy { if (it.isVertical) it.bounds.top else it.bounds.left }
        )

        return sorted.groupAndMerge(::shouldMergeElements, ::mergeElements)
    }

    private fun isColorCompatible(c1: Int?, c2: Int?): Boolean {
        if (c1 == null || c2 == null) return true
        val dist = abs(Color.red(c1) - Color.red(c2)) +
            abs(Color.green(c1) - Color.green(c2)) +
            abs(Color.blue(c1) - Color.blue(c2))
        return dist <= ELEMENTS_MAX_COLOR_DIST
    }

    private fun shouldMergeElements(a: TextElement, b: TextElement): Boolean {
        if (a.isVertical != b.isVertical) return false
        if (!isColorCompatible(a.textColor, b.textColor)) return false
        val r1 = a.bounds
        val r2 = b.bounds

        if (a.isVertical) {
            val minW = min(r1.width(), r2.width()).toFloat()
            val maxW = max(r1.width(), r2.width()).toFloat()
            if (minW <= 0f || maxW / minW > ELEMENTS_MAX_SIZE_RATIO) return false

            val avgColW = (r1.width() + r2.width()) / 2f
            val hOverlap = max(0, min(r1.right, r2.right) - max(r1.left, r2.left))
            val vGap = if (r1.top < r2.top) r2.top - r1.bottom else r1.top - r2.bottom
            return hOverlap > minW * ELEMENTS_OVERLAP_RATIO && vGap < avgColW * ELEMENTS_GAP_RATIO
        } else {
            val minH = min(r1.height(), r2.height()).toFloat()
            val maxH = max(r1.height(), r2.height()).toFloat()
            if (minH <= 0f || maxH / minH > ELEMENTS_MAX_SIZE_RATIO) return false

            val avgRowH = (r1.height() + r2.height()) / 2f
            val vOverlap = max(0, min(r1.bottom, r2.bottom) - max(r1.top, r2.top))
            val hGap = if (r1.left < r2.left) r2.left - r1.right else r1.left - r2.right
            return vOverlap > minH * ELEMENTS_OVERLAP_RATIO && hGap < avgRowH * ELEMENTS_GAP_RATIO
        }
    }

    private fun mergeElements(elements: List<TextElement>): TextLine {
        if (elements.size == 1) return elements[0].toTextLine()
        val first = elements[0]
        val isVertical = first.isVertical
        val bounds = Rect()
        elements.forEach { bounds.union(it.bounds) }

        val sortedElements = elements.sortedBy {
            if (isVertical) it.bounds.top else it.bounds.left
        }

        val text = sortedElements.joinToString(if (isCJK(sortedElements.first().text)) "" else " ") { it.text }
        val (textColor, bgColor, colorWeight) = resolveDominantColor(elements.map {
            ColorInfo(it.textColor, it.backgroundColor, it.colorWeight)
        })

        val validGlyphSizes = sortedElements.map { it.tightGlyphSize }.filter { it > 0f }.sorted()
        val lineGlyphSize = if (validGlyphSizes.isNotEmpty()) {
            val mid = validGlyphSizes.size / 2
            if (validGlyphSizes.size % 2 == 0) {
                (validGlyphSizes[mid - 1] + validGlyphSizes[mid]) / 2f
            } else {
                validGlyphSizes[mid]
            }
        } else 0f

        return TextLine(
            sortedElements,
            text,
            bounds,
            isVertical,
            textColor,
            bgColor,
            colorWeight,
            lineGlyphSize
        )
    }

    private fun mergeToBlocks(lines: List<TextLine>): List<TextBlock> {
        if (lines.isEmpty()) return emptyList()
        return lines.groupAndMerge(::shouldMergeLines, ::mergeLines)
    }

    private fun shouldMergeLines(a: TextLine, b: TextLine): Boolean {
        if (a.isVertical != b.isVertical) return false
        val r1 = a.bounds
        val r2 = b.bounds

        if (a.isVertical) {
            val minW = min(r1.width(), r2.width()).toFloat()
            val maxW = max(r1.width(), r2.width()).toFloat()
            if (minW <= 0f || maxW / minW > LINES_MAX_SIZE_RATIO) return false

            val hOverlap = max(0, min(r1.right, r2.right) - max(r1.left, r2.left))
            if (hOverlap > minW * LINES_MAX_SAME_ROW_OVERLAP_RATIO) return false

            val avgColW = (r1.width() + r2.width()) / 2f
            val vOverlap = max(0, min(r1.bottom, r2.bottom) - max(r1.top, r2.top))
            val hGap = if (r1.left < r2.left) r2.left - r1.right else r1.left - r2.right
            return vOverlap > min(r1.height(), r2.height()) * LINES_OVERLAP_RATIO && hGap < avgColW * LINES_MAX_GAP_RATIO
        } else {
            val minH = min(r1.height(), r2.height()).toFloat()
            val maxH = max(r1.height(), r2.height()).toFloat()
            if (minH <= 0f || maxH / minH > LINES_MAX_SIZE_RATIO) return false

            val vOverlap = max(0, min(r1.bottom, r2.bottom) - max(r1.top, r2.top))
            if (vOverlap > minH * LINES_MAX_SAME_ROW_OVERLAP_RATIO) return false

            val avgRowH = (r1.height() + r2.height()) / 2f
            val hOverlap = max(0, min(r1.right, r2.right) - max(r1.left, r2.left))
            val vGap = if (r1.top < r2.top) r2.top - r1.bottom else r1.top - r2.bottom
            return hOverlap > min(r1.width(), r2.width()) * LINES_OVERLAP_RATIO && vGap < avgRowH * LINES_MAX_GAP_RATIO
        }
    }

    private fun consolidateSameRowLines(lines: List<TextLine>, isVertical: Boolean): List<TextLine> {
        val ordered = lines.sortedWith(
            if (isVertical) {
                compareByDescending<TextLine> { it.bounds.left }.thenBy { it.bounds.top }
            } else {
                compareBy<TextLine> { it.bounds.top }.thenBy { it.bounds.left }
            }
        )

        val rows = mutableListOf<MutableList<TextLine>>()
        for (line in ordered) {
            val matchingRow = rows.lastOrNull()?.takeIf { row ->
                val refBounds = Rect().apply { row.forEach { union(it.bounds) } }
                if (isVertical) {
                    val minW = min(refBounds.width(), line.bounds.width()).toFloat()
                    val hOverlap = max(0, min(refBounds.right, line.bounds.right) - max(refBounds.left, line.bounds.left))
                    minW > 0f && hOverlap > minW * LINES_MAX_SAME_ROW_OVERLAP_RATIO
                } else {
                    val minH = min(refBounds.height(), line.bounds.height()).toFloat()
                    val vOverlap = max(0, min(refBounds.bottom, line.bounds.bottom) - max(refBounds.top, line.bounds.top))
                    minH > 0f && vOverlap > minH * LINES_MAX_SAME_ROW_OVERLAP_RATIO
                }
            }
            if (matchingRow != null) {
                matchingRow.add(line)
            } else {
                rows.add(mutableListOf(line))
            }
        }

        return rows.map { row ->
            if (row.size == 1) row[0] else mergeElements(row.flatMap { it.elements })
        }
    }

    private fun mergeLines(lines: List<TextLine>): TextBlock {
        if (lines.size == 1) return lines[0].toTextBlock()
        val first = lines[0]
        val isVertical = first.isVertical
        val sortedLines = consolidateSameRowLines(lines, isVertical)
        if (sortedLines.size == 1) return sortedLines[0].toTextBlock()

        val bounds = Rect()
        sortedLines.forEach { bounds.union(it.bounds) }

        val textBuilder = StringBuilder()
        for (i in 0 until sortedLines.size - 1) {
            val current = sortedLines[i]
            val next = sortedLines[i + 1]
            textBuilder.append(current.text)

            val endsWithSentencePunct = current.text.trimEnd().lastOrNull() in SENTENCE_END_CHARS
            val hardBreakRatio = if (endsWithSentencePunct) HARD_BREAK_PUNCTUATION_RATIO else HARD_BREAK_PLAIN_RATIO

            val sep = if (isVertical) {
                val avgW = (current.bounds.width() + next.bounds.width()) / 2f
                val isHardBreak = current.bounds.bottom < bounds.bottom - avgW * hardBreakRatio
                val isIndent = next.bounds.top > current.bounds.top + avgW * INDENT_RATIO
                when {
                    isHardBreak || isIndent -> "\n"
                    isCJK(current.text) && isCJK(next.text) -> ""
                    else -> " "
                }
            } else {
                val avgH = (current.bounds.height() + next.bounds.height()) / 2f
                val isHardBreak = current.bounds.right < bounds.right - avgH * hardBreakRatio
                val isIndent = next.bounds.left > current.bounds.left + avgH * INDENT_RATIO
                when {
                    isHardBreak || isIndent -> "\n"
                    isCJK(current.text) && isCJK(next.text) -> ""
                    else -> " "
                }
            }
            textBuilder.append(sep)
        }
        textBuilder.append(sortedLines.last().text)

        val (textColor, bgColor, colorWeight) = resolveDominantColor(sortedLines.map {
            ColorInfo(it.textColor, it.backgroundColor, it.colorWeight)
        })

        return TextBlock(
            sortedLines,
            textBuilder.toString(),
            bounds,
            isVertical,
            null,
            textColor,
            bgColor,
            colorWeight
        )
    }

    private fun <T, R> List<T>.groupAndMerge(
        shouldMerge: (T, T) -> Boolean,
        merge: (List<T>) -> R
    ): List<R> {
        val size = this.size
        if (size == 0) return emptyList()
        if (size == 1) return listOf(merge(this))

        val parent = IntArray(size) { it }
        fun find(i: Int): Int {
            var curr = i
            while (parent[curr] != curr) {
                parent[curr] = parent[parent[curr]]
                curr = parent[curr]
            }
            return curr
        }

        fun union(i: Int, j: Int) {
            val rootI = find(i)
            val rootJ = find(j)
            if (rootI != rootJ) parent[rootI] = rootJ
        }

        for (i in 0 until size) {
            for (j in i + 1 until size) {
                if (shouldMerge(this[i], this[j])) {
                    union(i, j)
                }
            }
        }

        return indices.groupBy { find(it) }
            .map { (_, indices) -> merge(indices.map { this[it] }) }
    }


    private fun resolveDominantColor(items: List<ColorInfo>): ColorInfo {
        if (items.isEmpty()) return ColorInfo(null, null, 0)
        return items.reduce { acc, next ->
            if (acc.textColor == next.textColor) {
                ColorInfo(acc.textColor, acc.bgColor, acc.weight + next.weight)
            } else {
                when {
                    acc.weight > next.weight -> ColorInfo(acc.textColor, acc.bgColor, acc.weight - next.weight)
                    next.weight > acc.weight -> ColorInfo(next.textColor, next.bgColor, next.weight - acc.weight)
                    else -> ColorInfo(acc.textColor, acc.bgColor, 0)
                }
            }
        }
    }

    private fun isCJK(text: String): Boolean {
        return text.any { c ->
            val block = Character.UnicodeBlock.of(c)
            val sc = Character.UnicodeScript.of(c.code)

            sc == Character.UnicodeScript.HAN ||
            sc == Character.UnicodeScript.HIRAGANA ||
            sc == Character.UnicodeScript.KATAKANA ||
            sc == Character.UnicodeScript.HANGUL ||

            block == Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION ||
            block == Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS
        }
    }

    private data class ColorInfo(
        val textColor: Int?,
        val bgColor: Int?,
        val weight: Int
    )
}
