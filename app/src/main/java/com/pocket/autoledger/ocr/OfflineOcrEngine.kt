package com.pocket.autoledger.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.os.Build
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.pocket.autoledger.parser.ParserUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.InputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class OcrLineBox(
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int
) {
    val height: Int get() = (bottom - top).coerceAtLeast(1)
    val centerY: Float get() = (top + bottom) / 2f
}

/**
 * High-accuracy 100% offline Chinese OCR engine backed by bundled ML Kit Chinese v2.
 *
 * Key accuracy improvements inspired by mature open-source mobile OCR pipelines:
 * 1. Width-preserving scaling (maxWidth = 1440px, ARGB_8888) instead of shrinking longest-side to 1080px,
 *    preserving 2.2x-3x sharper glyph pixels on 20:9 vertical phone screenshots.
 * 2. Overlapping vertical region tiling (BitmapRegionDecoder for URIs / crop strips for Bitmaps) so tall
 *    scrolling screenshots never collapse horizontal text into unreadable 60px-wide thumbnails or OOM.
 * 3. EXIF orientation detection for camera photos of paper receipts (zero extra dependencies).
 * 4. Geometric Y-overlap row clustering + smart currency/label-value merging (replaces brittle `top / 18` bucketing).
 * 5. Automatic dark-mode luminance inversion + contrast boost retry ONLY when pass 1 finds no monetary value.
 */
class OfflineOcrEngine {

    private val recognizerDelegate = lazy {
        TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
    }
    private val recognizer by recognizerDelegate

    // 所有识别协程结束后由持有者调用；不为关闭操作创建客户端。
    fun close() {
        if (recognizerDelegate.isInitialized()) recognizer.close()
    }

    suspend fun recognizeBitmap(bitmap: Bitmap): List<String> = withContext(Dispatchers.Default) {
        if (bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return@withContext emptyList()

        // Tall scrolling screenshot -> slice into overlapping readable strips instead of crushing width!
        if (bitmap.height > bitmap.width * TALL_ASPECT_RATIO) {
            return@withContext recognizeTallBitmapTiled(bitmap)
        }

        val working = downscaleByWidthIfNeeded(bitmap, MAX_READABLE_WIDTH)
        try {
            val primary = runSinglePass(working, rotationDegrees = 0)
            if (hasMonetarySignal(primary)) return@withContext primary

            // Retry with contrast / dark-mode inversion only if pass 1 found no monetary value
            val enhanced = buildEnhancedCopyIfNeeded(working)
            if (enhanced != null) {
                try {
                    val secondary = runSinglePass(enhanced, rotationDegrees = 0)
                    if (hasMonetarySignal(secondary) || secondary.size > primary.size + 2) {
                        return@withContext secondary
                    }
                } finally {
                    if (!enhanced.isRecycled) enhanced.recycle()
                }
            }
            primary
        } finally {
            if (working !== bitmap && !working.isRecycled) {
                working.recycle()
            }
        }
    }

    suspend fun recognizeUri(context: Context, uri: Uri): List<String> = withContext(Dispatchers.IO) {
        val rotationDegrees = readJpegExifRotation(context, uri)
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, boundsOpts)
        }
        val origW = boundsOpts.outWidth
        val origH = boundsOpts.outHeight
        if (origW <= 0 || origH <= 0) return@withContext emptyList()

        val uprightW = if (rotationDegrees == 90 || rotationDegrees == 270) origH else origW

        // Ultra-tall unrotated screenshot: use BitmapRegionDecoder to stream strips at full crisp width (zero OOM!)
        if (rotationDegrees == 0 && origH > origW * TALL_ASPECT_RATIO && origH > 3200) {
            val regionResult = recognizeTallUriWithRegionDecoder(context, uri, origW, origH)
            if (regionResult != null) return@withContext regionResult
        }

        // Compute inSampleSize by WIDTH (not longest side!) so 1080x2400 stays full 1080px wide!
        var sampleSize = 1
        while (uprightW / (sampleSize * 2) >= TARGET_MIN_WIDTH) {
            sampleSize *= 2
        }
        // Check pixel budget AFTER downsampling so normal 8000x6000 camera photos pass while 1080x100000 OOMs are blocked
        val decodedPixels = (origW.toLong() / sampleSize) * (origH.toLong() / sampleSize)
        if (decodedPixels > MAX_FULL_DECODE_PIXELS) {
            return@withContext emptyList()
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bmp = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        } ?: return@withContext emptyList()

        try {
            if (rotationDegrees == 0) {
                recognizeBitmap(bmp)
            } else {
                // Pass EXIF rotation directly to ML Kit so sideways camera photos of paper receipts read upright!
                val primary = runSinglePass(bmp, rotationDegrees)
                if (hasMonetarySignal(primary)) return@withContext primary
                val enhanced = buildEnhancedCopyIfNeeded(bmp)
                if (enhanced != null) {
                    try {
                        val secondary = runSinglePass(enhanced, rotationDegrees)
                        if (hasMonetarySignal(secondary) || secondary.size > primary.size + 2) {
                            return@withContext secondary
                        }
                    } finally {
                        if (!enhanced.isRecycled) enhanced.recycle()
                    }
                }
                primary
            }
        } finally {
            if (!bmp.isRecycled) bmp.recycle()
        }
    }

    private suspend fun recognizeTallBitmapTiled(src: Bitmap): List<String> {
        val tileH = (src.width * 2.0f).toInt().coerceAtLeast(800)
        val overlap = (tileH * 0.14f).toInt().coerceAtLeast(100)
        val step = (tileH - overlap).coerceAtLeast(400)
        val allLines = mutableListOf<String>()
        var y = 0
        var tiles = 0
        while (y < src.height && tiles < MAX_TILES) {
            val h = min(tileH, src.height - y)
            if (h < 80) break
            val strip = Bitmap.createBitmap(src, 0, y, src.width, h)
            val working = downscaleByWidthIfNeeded(strip, MAX_READABLE_WIDTH)
            try {
                val stripLines = runSinglePass(working, rotationDegrees = 0)
                appendDeduplicatedTileLines(allLines, stripLines)
            } finally {
                if (working !== strip && !working.isRecycled) working.recycle()
                if (strip !== src && !strip.isRecycled) strip.recycle()
            }
            if (y + h >= src.height) break
            y += step
            tiles++
        }
        return allLines
    }

    private suspend fun recognizeTallUriWithRegionDecoder(
        context: Context,
        uri: Uri,
        origW: Int,
        origH: Int
    ): List<String>? {
        return try {
            val stream = context.contentResolver.openInputStream(uri) ?: return null
            val decoder = stream.use { s ->
                @Suppress("DEPRECATION")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    BitmapRegionDecoder.newInstance(s)
                } else {
                    BitmapRegionDecoder.newInstance(s, false)
                }
            } ?: return null

            try {
                var sampleSize = 1
                while (origW / (sampleSize * 2) >= TARGET_MIN_WIDTH) {
                    sampleSize *= 2
                }
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val tileH = (origW * 2.0f).toInt().coerceAtLeast(1000)
                val overlap = (tileH * 0.14f).toInt().coerceAtLeast(120)
                val step = (tileH - overlap).coerceAtLeast(500)
                val allLines = mutableListOf<String>()
                var y = 0
                var tiles = 0
                while (y < origH && tiles < MAX_TILES) {
                    val bottom = min(origH.toLong(), y.toLong() + tileH).toInt()
                    if (bottom - y < 100) break
                    val strip = decoder.decodeRegion(Rect(0, y, origW, bottom), opts) ?: return null
                    val working = downscaleByWidthIfNeeded(strip, MAX_READABLE_WIDTH)
                    try {
                        val stripLines = runSinglePass(working, rotationDegrees = 0)
                        appendDeduplicatedTileLines(allLines, stripLines)
                    } finally {
                        if (working !== strip && !working.isRecycled) working.recycle()
                        if (!strip.isRecycled) strip.recycle()
                    }
                    if (bottom >= origH) break
                    y += step
                    tiles++
                }
                allLines
            } finally {
                decoder.recycle()
            }
        } catch (_: java.io.IOException) {
            null
        } catch (e: RuntimeException) {
            if (e is java.util.concurrent.CancellationException) throw e
            null
        } catch (_: com.google.mlkit.common.MlKitException) {
            null
        }
    }

    private suspend fun runSinglePass(bitmap: Bitmap, rotationDegrees: Int): List<String> {
        val task = recognizer.process(InputImage.fromBitmap(bitmap, rotationDegrees))
        return try {
            val result = task.await()
            val boxes = result.textBlocks
                .flatMap { it.lines }
                .mapNotNull { line ->
                    val txt = line.text.trim()
                    if (txt.isEmpty()) return@mapNotNull null
                    val b = line.boundingBox
                    OcrLineBox(
                        text = txt,
                        left = b?.left ?: 0,
                        top = b?.top ?: 0,
                        right = b?.right ?: 100,
                        bottom = b?.bottom ?: 24
                    )
                }
            reconstructReadingOrderLines(boxes)
        } finally {
            // Ensure ML Kit finishes reading native pixel buffers before caller can recycle the bitmap
            if (!task.isComplete) {
                withContext(NonCancellable) {
                    kotlin.coroutines.suspendCoroutine<Unit> { continuation ->
                        task.addOnCompleteListener { continuation.resumeWith(Result.success(Unit)) }
                    }
                }
            }
        }
    }

    private fun downscaleByWidthIfNeeded(src: Bitmap, maxWidth: Int): Bitmap {
        if (src.width <= maxWidth) return src
        val ratio = maxWidth.toFloat() / src.width.toFloat()
        val newW = maxWidth
        val newH = (src.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, newW, newH, true)
    }

    /**
     * Lightweight luma/contrast analysis on a 16x16 grid (<1ms).
     * For dark-mode screenshots (avgLuma < 95) or low-contrast paper receipts, builds a contrast-enhanced
     * (and for dark-mode, luminance-inverted) copy so ML Kit reads light-on-dark small digits reliably.
     */
    private fun buildEnhancedCopyIfNeeded(src: Bitmap): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && src.config == Bitmap.Config.HARDWARE) {
            return null
        }
        val w = src.width
        val h = src.height
        if (w < 32 || h < 32) return null
        var sumLuma = 0L
        var minLuma = 255
        var maxLuma = 0
        var count = 0
        val stepX = max(1, w / 16)
        val stepY = max(1, h / 16)
        var y = stepY / 2
        while (y < h) {
            var x = stepX / 2
            while (x < w) {
                val p = src.getPixel(x, y)
                val luma = (Color.red(p) * 299 + Color.green(p) * 587 + Color.blue(p) * 114) / 1000
                sumLuma += luma
                if (luma < minLuma) minLuma = luma
                if (luma > maxLuma) maxLuma = luma
                count++
                x += stepX
            }
            y += stepY
        }
        if (count == 0) return null
        val avgLuma = (sumLuma / count).toInt()
        val spread = maxLuma - minLuma

        val isDarkMode = avgLuma < 95
        val isLowContrast = spread < 110
        if (!isDarkMode && !isLowContrast) return null

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val matrix = if (isDarkMode) {
            // Invert dark-mode screenshot into crisp dark-on-light text + slight contrast boost
            ColorMatrix(
                floatArrayOf(
                    -1.25f, 0f, 0f, 0f, 285f,
                    0f, -1.25f, 0f, 0f, 285f,
                    0f, 0f, -1.25f, 0f, 285f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        } else {
            // Boost contrast on washed-out paper receipt photos
            ColorMatrix(
                floatArrayOf(
                    1.35f, 0f, 0f, 0f, -45f,
                    0f, 1.35f, 0f, 0f, -45f,
                    0f, 0f, 1.35f, 0f, -45f,
                    0f, 0f, 0f, 1f, 0f
                )
            )
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = ColorMatrixColorFilter(matrix)
        }
        canvas.drawBitmap(src, 0f, 0f, paint)
        return out
    }

    private fun hasMonetarySignal(lines: List<String>): Boolean {
        return lines.any { line ->
            val normalized = UniversalOcrBillParser.normalizeOcrAmountLine(line)
            ParserUtils.extractAmountCentsFromLine(normalized) != null
        }
    }

    /**
     * Zero-dependency JPEG EXIF orientation reader (reads first 64KB APP1 TIFF header).
     * Returns 0, 90, 180, or 270 degrees.
     */
    private fun readJpegExifRotation(context: Context, uri: Uri): Int = try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            parseJpegExifRotationFromStream(input)
        } ?: 0
    } catch (_: java.io.IOException) {
        0
    } catch (_: SecurityException) {
        0
    }

    companion object {
        private const val MAX_FULL_DECODE_PIXELS = 24_000_000L
        private const val MAX_READABLE_WIDTH = 1440
        private const val TARGET_MIN_WIDTH = 1080
        private const val TALL_ASPECT_RATIO = 2.6f
        private const val MAX_TILES = 12

        private val CURRENCY_OR_SIGN_TOKEN = Regex("""^[+-]?[¥￥]?$""")
        private val DECIMAL_FRAGMENT_TOKEN = Regex("""^(?:\.[0-9]{1,2}|[0-9]{1,12}(?:,[0-9]{3})*(?:\.[0-9]{1,2})?|元)$""")

        /**
         * Reconstructs clean visual reading-order lines from geometric OCR bounding boxes:
         * - Clusters boxes that share the same visual row via Y-overlap / center-Y tolerance relative to line height.
         * - Sorts left-to-right within each row.
         * - Glues split currency fragments ("¥" + "18" + ".50" -> "¥18.50") cleanly without spaces,
         *   while joining left-label + right-value receipt rows ("实付" + "¥18.50" -> "实付 ¥18.50").
         */
        fun reconstructReadingOrderLines(boxes: List<OcrLineBox>): List<String> {
            if (boxes.isEmpty()) return emptyList()
            val sorted = boxes.sortedWith(compareBy<OcrLineBox> { it.top }.thenBy { it.left })

            data class RowCluster(
                val items: MutableList<OcrLineBox>,
                var top: Int,
                var bottom: Int
            ) {
                val height: Int get() = (bottom - top).coerceAtLeast(1)
                val centerY: Float get() = (top + bottom) / 2f
            }

            val rows = mutableListOf<RowCluster>()
            for (box in sorted) {
                var matchedRow: RowCluster? = null
                var bestDist = Float.MAX_VALUE
                for (row in rows) {
                    val overlap = min(row.bottom, box.bottom) - max(row.top, box.top)
                    val minH = min(row.height, box.height).toFloat()
                    val maxH = max(row.height, box.height).toFloat()
                    val centerDist = abs(row.centerY - box.centerY)
                    val sameRow = (overlap > 0 && overlap / minH >= 0.45f) || (centerDist <= maxH * 0.45f)
                    if (sameRow && centerDist < bestDist) {
                        bestDist = centerDist
                        matchedRow = row
                    }
                }
                if (matchedRow != null) {
                    matchedRow.items += box
                    matchedRow.top = min(matchedRow.top, box.top)
                    matchedRow.bottom = max(matchedRow.bottom, box.bottom)
                } else {
                    rows += RowCluster(mutableListOf(box), box.top, box.bottom)
                }
            }

            rows.sortBy { it.centerY }
            val result = mutableListOf<String>()
            for (row in rows) {
                row.items.sortBy { it.left }
                if (row.items.size == 1) {
                    val t = row.items[0].text.trim()
                    if (t.isNotEmpty()) result += t
                    continue
                }
                // Merge fragments along the visual row
                val merged = StringBuilder()
                var prevText = ""
                var prevRight = 0
                var prevHeight = 24
                for (item in row.items) {
                    val cur = item.text.trim()
                    if (cur.isEmpty()) continue
                    if (merged.isEmpty()) {
                        merged.append(cur)
                    } else {
                        val gapPx = item.left - prevRight
                        val maxGlueGap = max(prevHeight, item.height) * 1.6f
                        val glueWithoutSpace = gapPx <= maxGlueGap && (
                            CURRENCY_OR_SIGN_TOKEN.matches(prevText) ||
                                cur.startsWith(".") ||
                                cur == "元" ||
                                (prevText.endsWith("¥") || prevText.endsWith("￥")) && DECIMAL_FRAGMENT_TOKEN.matches(cur)
                            )
                        if (!glueWithoutSpace) merged.append(' ')
                        merged.append(cur)
                    }
                    prevText = cur
                    prevRight = item.right
                    prevHeight = item.height
                }
                val rowText = merged.toString().trim()
                if (rowText.isNotEmpty()) result += rowText
            }
            return result
        }

        internal fun appendDeduplicatedTileLines(target: MutableList<String>, incoming: List<String>) {
            if (incoming.isEmpty()) return
            if (target.isEmpty()) {
                target.addAll(incoming)
                return
            }
            // Drop overlapping prefix of incoming tile that already appeared near the tail of target
            val tailWindow = target.takeLast(min(12, target.size))
            var skip = 0
            for (k in min(tailWindow.size, incoming.size) downTo 1) {
                if (tailWindow.takeLast(k) == incoming.take(k)) {
                    skip = k
                    break
                }
            }
            for (i in skip until incoming.size) {
                target += incoming[i]
            }
        }

        private fun parseJpegExifRotationFromStream(stream: InputStream): Int {
            val buf = ByteArray(65536)
            var total = 0
            while (total < buf.size) {
                val n = stream.read(buf, total, buf.size - total)
                if (n <= 0) break
                total += n
            }
            if (total < 12 || (buf[0].toInt() and 0xFF) != 0xFF || (buf[1].toInt() and 0xFF) != 0xD8) return 0
            var pos = 2
            while (pos + 4 < total) {
                if ((buf[pos].toInt() and 0xFF) != 0xFF) break
                val marker = buf[pos + 1].toInt() and 0xFF
                pos += 2
                if (marker == 0xDA || marker == 0xD9) break
                val segLen = ((buf[pos].toInt() and 0xFF) shl 8) or (buf[pos + 1].toInt() and 0xFF)
                if (segLen < 2 || pos + segLen > total) break
                if (marker == 0xE1 && segLen >= 14 &&
                    buf[pos + 2] == 'E'.code.toByte() &&
                    buf[pos + 3] == 'x'.code.toByte() &&
                    buf[pos + 4] == 'i'.code.toByte() &&
                    buf[pos + 5] == 'f'.code.toByte()
                ) {
                    val tiffStart = pos + 8
                    if (tiffStart + 8 > total) return 0
                    val littleEndian = buf[tiffStart] == 'I'.code.toByte() && buf[tiffStart + 1] == 'I'.code.toByte()
                    fun readU16(off: Int): Int = if (littleEndian) {
                        (buf[off].toInt() and 0xFF) or ((buf[off + 1].toInt() and 0xFF) shl 8)
                    } else {
                        ((buf[off].toInt() and 0xFF) shl 8) or (buf[off + 1].toInt() and 0xFF)
                    }
                    fun readU32(off: Int): Int = if (littleEndian) {
                        (buf[off].toInt() and 0xFF) or
                            ((buf[off + 1].toInt() and 0xFF) shl 8) or
                            ((buf[off + 2].toInt() and 0xFF) shl 16) or
                            ((buf[off + 3].toInt() and 0xFF) shl 24)
                    } else {
                        ((buf[off].toInt() and 0xFF) shl 24) or
                            ((buf[off + 1].toInt() and 0xFF) shl 16) or
                            ((buf[off + 2].toInt() and 0xFF) shl 8) or
                            (buf[off + 3].toInt() and 0xFF)
                    }
                    val ifdOffset = readU32(tiffStart + 4)
                    if (ifdOffset < 0 || ifdOffset > total - tiffStart - 2) return 0
                    val ifdStart = tiffStart + ifdOffset
                    val entryCount = readU16(ifdStart)
                    for (i in 0 until entryCount) {
                        val entry = ifdStart + 2 + i * 12
                        if (entry + 12 > total) break
                        if (readU16(entry) == 0x0112) {
                            return when (readU16(entry + 8)) {
                                3 -> 180
                                6 -> 90
                                8 -> 270
                                else -> 0
                            }
                        }
                    }
                    return 0
                }
                pos += segLen
            }
            return 0
        }
    }
}
