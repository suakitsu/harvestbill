package com.pocket.autoledger.export

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.pocket.autoledger.data.db.TransactionEntity
import com.pocket.autoledger.data.model.CaptureSource
import com.pocket.autoledger.data.model.MoneyFormat
import com.pocket.autoledger.data.model.PaymentChannel
import com.pocket.autoledger.data.model.TransactionType
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.Writer
import java.math.BigInteger
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

enum class ExportFormat(val label: String, val extension: String, val mimeType: String) {
    EXCEL("Excel 表格", "xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
    PDF("PDF 报表", "pdf", "application/pdf"),
    IMAGE("账单长图", "png", "image/png"),
    CSV("CSV 表格", "csv", "text/csv");

    companion object {
        fun fromName(raw: String): ExportFormat {
            val u = raw.trim().uppercase()
            return when {
                u.contains("XLS") || u.contains("EXCEL") -> EXCEL
                u.contains("PDF") -> PDF
                u.contains("PNG") || u.contains("IMG") || u.contains("IMAGE") || u.contains("图") -> IMAGE
                u.contains("CSV") -> CSV
                else -> EXCEL
            }
        }
    }
}

data class GeneratedExportFile(
    val format: ExportFormat,
    val title: String,
    val filePath: String,
    val fileName: String,
    val recordCount: Int,
    val fileSizeBytes: Long
)

/**
 * Pure-local multi-format ledger export engine (zero third-party heavy libraries):
 * - Native OOXML Excel (.xlsx) via built-in ZipOutputStream (2 sheets: 账单明细 + 分类汇总)
 * - Paginated A4 PDF report (.pdf) via Android native PdfDocument
 * - High-DPI Cobalt summary image (.png) via Bitmap + Canvas
 * - UTF-8 BOM CSV (.csv)
 */
object LedgerExportEngine {

    private val dateTimeFmt get() = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
    private val shortDateFmt get() = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)
    private val stampFmt get() = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)

    fun exportToCache(
        context: Context,
        format: ExportFormat,
        title: String,
        transactions: List<TransactionEntity>
    ): GeneratedExportFile {
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        // Keep cache clean: prune old export files beyond last 15
        exportDir.listFiles()
            ?.sortedByDescending { it.lastModified() }
            ?.drop(15)
            ?.forEach { runCatching { it.delete() } }

        val safeTitle = title.replace(Regex("""[\\/:*?"<>|\s]+"""), "_").take(24).ifBlank { "账单" }
        val uniq = UUID.randomUUID().toString().take(4)
        val fileName = "HarvestBill_${safeTitle}_${stampFmt.format(Date())}_${uniq}.${format.extension}"
        val outFile = File(exportDir, fileName)

        val tmpFile = File(exportDir, "$fileName.tmp")
        try {
            when (format) {
                ExportFormat.EXCEL -> writeXlsxFile(tmpFile, title, transactions)
                ExportFormat.CSV -> writeCsvFile(tmpFile, transactions)
                ExportFormat.PDF -> writePdfFile(tmpFile, title, transactions)
                ExportFormat.IMAGE -> writeSummaryPngFile(tmpFile, title, transactions)
            }
            if (!tmpFile.renameTo(outFile)) {
                tmpFile.copyTo(outFile, overwrite = true)
                tmpFile.delete()
            }
        } catch (t: Throwable) {
            runCatching { tmpFile.delete() }
            throw t
        }

        return GeneratedExportFile(
            format = format,
            title = title,
            filePath = outFile.absolutePath,
            fileName = fileName,
            recordCount = transactions.size,
            fileSizeBytes = outFile.length()
        )
    }

    fun shareExportFile(context: Context, filePath: String, format: ExportFormat): Boolean {
        val file = File(filePath)
        if (!file.exists()) return false
        return runCatching {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = format.mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, file.name)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val chooser = Intent.createChooser(intent, "分享${format.label}").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            true
        }.getOrDefault(false)
    }

    fun savePngToGallery(context: Context, filePath: String, displayName: String): Boolean {
        val file = File(filePath)
        if (!file.exists()) return false
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/HarvestBill")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
                try {
                    resolver.openOutputStream(uri)?.use { out ->
                        file.inputStream().use { input -> input.copyTo(out) }
                    } ?: error("无法打开相册输出流")
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    check(resolver.update(uri, values, null, null) > 0) { "相册发布失败" }
                    true
                } catch (t: Throwable) {
                    runCatching { resolver.delete(uri, null, null) }
                    throw t
                }
            } else {
                false
            }
        }.getOrDefault(false)
    }

    private fun writeCsvFile(outFile: File, transactions: List<TransactionEntity>) {
        outFile.bufferedWriter(Charsets.UTF_8).use { writeCsvTo(it, transactions) }
    }

    fun buildCsvBytes(transactions: List<TransactionEntity>): ByteArray {
        val bytes = ByteArrayOutputStream()
        bytes.bufferedWriter(Charsets.UTF_8).use { writeCsvTo(it, transactions) }
        return bytes.toByteArray()
    }

    private fun writeCsvTo(w: Writer, transactions: List<TransactionEntity>) {
        val fmt = dateTimeFmt
        w.write("\uFEFF时间,类型,分类,商户,金额(元),渠道,付款方式,备注,来源\n")
        for (tx in transactions) {
            w.write(csvEscape(fmt.format(Date(tx.timestamp))))
            w.write(",")
            w.write(csvEscape(TransactionType.fromName(tx.type).label))
            w.write(",")
            w.write(csvEscape(tx.categoryName))
            w.write(",")
            w.write(csvEscape(tx.merchant))
            w.write(",")
            w.write(MoneyFormat.centsToYuanString(tx.amountCents))
            w.write(",")
            w.write(csvEscape(PaymentChannel.fromName(tx.paymentChannel).label))
            w.write(",")
            w.write(csvEscape(tx.paymentMethod))
            w.write(",")
            w.write(csvEscape(tx.note))
            w.write(",")
            w.write(csvEscape(CaptureSource.fromName(tx.captureSource).label))
            w.write("\n")
        }
    }

    private fun writeXlsxFile(outFile: File, title: String, transactions: List<TransactionEntity>) {
        outFile.outputStream().buffered().use { fos ->
            writeXlsxToStream(fos, title, transactions)
        }
    }

    /**
     * Generates a valid OOXML Excel (.xlsx) workbook with 2 sheets:
     * - Sheet 1: 账单明细 (numeric amount column for Excel SUM/formulas)
     * - Sheet 2: 分类汇总 (totals & category breakdown)
     */
    fun buildXlsxBytes(title: String, transactions: List<TransactionEntity>): ByteArray {
        val baos = ByteArrayOutputStream()
        writeXlsxToStream(baos, title, transactions)
        return baos.toByteArray()
    }

    private fun writeXlsxToStream(out: java.io.OutputStream, title: String, transactions: List<TransactionEntity>) {
        require(transactions.size <= 1_048_575) {
            "Excel 明细最多支持 1,048,575 条记录，请改用 CSV"
        }
        ZipOutputStream(out).use { zip ->
            fun addEntry(path: String, xml: String) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(xml.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }

            addEntry(
                "[Content_Types].xml",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                |<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
                |  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
                |  <Default Extension="xml" ContentType="application/xml"/>
                |  <Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>
                |  <Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>
                |  <Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
                |  <Override PartName="/xl/worksheets/sheet2.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>
                |</Types>""".trimMargin()
            )

            addEntry(
                "_rels/.rels",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                |<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                |  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/>
                |</Relationships>""".trimMargin()
            )

            addEntry(
                "xl/workbook.xml",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                |<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
                |  <sheets>
                |    <sheet name="账单明细" sheetId="1" r:id="rId1"/>
                |    <sheet name="分类汇总" sheetId="2" r:id="rId2"/>
                |  </sheets>
                |</workbook>""".trimMargin()
            )

            addEntry(
                "xl/_rels/workbook.xml.rels",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                |<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
                |  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
                |  <Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet2.xml"/>
                |  <Relationship Id="rId3" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>
                |</Relationships>""".trimMargin()
            )

            addEntry(
                "xl/styles.xml",
                """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
                |<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
                |  <numFmts count="1"><numFmt numFmtId="164" formatCode="0.00"/></numFmts>
                |  <fonts count="2">
                |    <font><sz val="11"/><name val="Microsoft YaHei"/></font>
                |    <font><b/><sz val="11"/><color rgb="FFFFFFFF"/><name val="Microsoft YaHei"/></font>
                |  </fonts>
                |  <fills count="3">
                |    <fill><patternFill patternType="none"/></fill>
                |    <fill><patternFill patternType="gray125"/></fill>
                |    <fill><patternFill patternType="solid"><fgColor rgb="FF2563EB"/><bgColor indexed="64"/></patternFill></fill>
                |  </fills>
                |  <borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>
                |  <cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>
                |  <cellXfs count="3">
                |    <xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>
                |    <xf numFmtId="0" fontId="1" fillId="2" borderId="0" xfId="0" applyFont="1" applyFill="1"/>
                |    <xf numFmtId="164" fontId="0" fillId="0" borderId="0" xfId="0" applyNumberFormat="1"/>
                |  </cellXfs>
                |</styleSheet>""".trimMargin()
            )

            // Sheet 1: 账单明细 (streamed row-by-row directly into ZipOutputStream to avoid OOM on large ledgers!)
            val fmt = dateTimeFmt
            zip.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
            val s1Writer = java.io.OutputStreamWriter(zip, Charsets.UTF_8)
            s1Writer.write("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
            s1Writer.write("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><cols>""")
            listOf(18, 8, 12, 22, 12, 11, 16, 26, 12).forEachIndexed { idx, w ->
                s1Writer.write("""<col min="${idx + 1}" max="${idx + 1}" width="$w" customWidth="1"/>""")
            }
            s1Writer.write("""</cols><sheetData>""")
            s1Writer.write(xlsxStringRow(1, listOf("时间", "类型", "分类", "商户", "金额(元)", "渠道", "付款方式", "备注", "来源"), styleId = 1))
            transactions.forEachIndexed { idx, tx ->
                val r = idx + 2
                val type = TransactionType.fromName(tx.type)
                val channel = PaymentChannel.fromName(tx.paymentChannel)
                val source = CaptureSource.fromName(tx.captureSource)
                s1Writer.write("""<row r="$r">""")
                s1Writer.write(xlsxStrCell("A$r", fmt.format(Date(tx.timestamp)), 0))
                s1Writer.write(xlsxStrCell("B$r", type.label, 0))
                s1Writer.write(xlsxStrCell("C$r", tx.categoryName, 0))
                s1Writer.write(xlsxStrCell("D$r", tx.merchant, 0))
                s1Writer.write(xlsxNumCell("E$r", MoneyFormat.centsToYuanString(tx.amountCents), 2))
                s1Writer.write(xlsxStrCell("F$r", channel.label, 0))
                s1Writer.write(xlsxStrCell("G$r", tx.paymentMethod, 0))
                s1Writer.write(xlsxStrCell("H$r", tx.note, 0))
                s1Writer.write(xlsxStrCell("I$r", source.label, 0))
                s1Writer.write("""</row>""")
            }
            s1Writer.write("""</sheetData></worksheet>""")
            s1Writer.flush()
            zip.closeEntry()

            // Sheet 2: 分类汇总
            val expenseCents = transactions.filter { it.type == TransactionType.EXPENSE.name }.totalCents()
            val incomeCents = transactions.filter { it.type == TransactionType.INCOME.name }.totalCents()
            val otherCents = transactions.filter { it.type == TransactionType.TRANSFER.name }.totalCents()
            val byCategory = transactions
                .groupBy { it.type to it.categoryName }
                .map { (key, list) -> Triple(TransactionType.fromName(key.first).label, key.second, list.size to list.totalCents()) }
                .sortedByDescending { it.third.second }
            require(byCategory.size <= 1_048_576 - 5) {
                "Excel 分类汇总前 5 行已预留，分类最多 1,048,571 行，请改用 CSV"
            }
            val s2 = StringBuilder()
            s2.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
            s2.append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">""")
            s2.append("""<cols><col min="1" max="1" width="16" customWidth="1"/><col min="2" max="2" width="16" customWidth="1"/><col min="3" max="3" width="12" customWidth="1"/><col min="4" max="4" width="14" customWidth="1"/></cols><sheetData>""")
            s2.append(xlsxStringRow(1, listOf("报表名称", title, "总笔数", "${transactions.size}"), styleId = 1))
            s2.append("""<row r="2">${xlsxStrCell("A2", "总支出(元)", 0)}${xlsxNumCell("B2", yuan(expenseCents), 2)}${xlsxStrCell("C2", "总收入(元)", 0)}${xlsxNumCell("D2", yuan(incomeCents), 2)}</row>""")
            s2.append("""<row r="3">${xlsxStrCell("A3", "其他/转账(元)", 0)}${xlsxNumCell("B3", yuan(otherCents), 2)}${xlsxStrCell("C3", "净结余(元)", 0)}${xlsxNumCell("D3", yuan(incomeCents - expenseCents), 2)}</row>""")
            s2.append(xlsxStringRow(5, listOf("类型", "分类", "笔数", "合计金额(元)"), styleId = 1))
            byCategory.forEachIndexed { idx, (typeLabel, catName, stats) ->
                val r = idx + 6
                s2.append("""<row r="$r">${xlsxStrCell("A$r", typeLabel, 0)}${xlsxStrCell("B$r", catName, 0)}${xlsxNumCell("C$r", stats.first.toString(), 0)}${xlsxNumCell("D$r", yuan(stats.second), 2)}</row>""")
            }
            s2.append("""</sheetData></worksheet>""")
            addEntry("xl/worksheets/sheet2.xml", s2.toString())
        }
    }

    private fun writePdfFile(outFile: File, title: String, transactions: List<TransactionEntity>) {
        var openPage: PdfDocument.Page? = null
        val doc = PdfDocument()
        try {
        val pageWidth = 595
        val pageHeight = 842
        val margin = 36f
        val contentWidth = pageWidth - margin * 2

        val expenseCents = transactions.filter { it.type == TransactionType.EXPENSE.name }.totalCents()
        val incomeCents = transactions.filter { it.type == TransactionType.INCOME.name }.totalCents()
        val otherCents = transactions.filter { it.type == TransactionType.TRANSFER.name }.totalCents()
        val balanceCents = incomeCents - expenseCents

        val headerBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#2563EB") }
        val cardBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F1F5F9") }
        val barBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#E2E8F0") }
        val barFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#3B82F6") }
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E2E8F0")
            strokeWidth = 0.8f
        }
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
        }
        val subWhitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#DBEAFE")
            textSize = 10f
        }
        val sectionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F172A")
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
        }
        val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#1E293B")
            textSize = 9.5f
        }
        val mutedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#64748B")
            textSize = 8.5f
        }
        val redPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E11D48")
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.RIGHT
        }
        val greenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#059669")
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.RIGHT
        }
        val slateRightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#475569")
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.RIGHT
        }

        val fmt = shortDateFmt
        var pageNum = 1
        var page = doc.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create()).also { openPage = it }
        var canvas = page.canvas
        var y = margin

        // Header banner
        canvas.drawRoundRect(RectF(margin, y, pageWidth - margin, y + 62f), 12f, 12f, headerBgPaint)
        canvas.drawText("HarvestBill · $title", margin + 16f, y + 28f, titlePaint)
        canvas.drawText(
            "导出时间：${dateTimeFmt.format(Date())}    共 ${transactions.size} 笔账单",
            margin + 16f,
            y + 47f,
            subWhitePaint
        )
        y += 76f

        // 4-KPI Summary Strip
        val kpiItems = listOf(
            "支出" to formatYuan(expenseCents),
            "收入" to formatYuan(incomeCents),
            "其他" to formatYuan(otherCents),
            "结余" to formatYuan(balanceCents)
        )
        val cellW = (contentWidth - 24f) / 4f
        kpiItems.forEachIndexed { idx, (label, value) ->
            val left = margin + idx * (cellW + 8f)
            canvas.drawRoundRect(RectF(left, y, left + cellW, y + 48f), 8f, 8f, cardBgPaint)
            canvas.drawText(label, left + 10f, y + 18f, mutedPaint)
            canvas.drawText(value, left + 10f, y + 38f, sectionPaint)
        }
        y += 64f

        // Top 6 Expense Categories
        val topExpense = transactions
            .filter { it.type == TransactionType.EXPENSE.name }
            .groupBy { it.categoryName }
            .mapValues { (_, items) -> items.totalCents() }
            .entries
            .sortedByDescending { it.value }
            .take(6)

        if (topExpense.isNotEmpty() && expenseCents.signum() > 0) {
            canvas.drawText("主要支出分类", margin, y + 10f, sectionPaint)
            y += 20f
            topExpense.forEach { (cat, cents) ->
                val ratio = barFraction(cents, expenseCents)
                val pct = cents.multiply(BigInteger.valueOf(100L)).divide(expenseCents)
                canvas.drawText(cat, margin, y + 10f, bodyPaint)
                val barLeft = margin + 92f
                val barMaxW = contentWidth - 205f
                canvas.drawRoundRect(RectF(barLeft, y + 2f, barLeft + barMaxW, y + 10f), 4f, 4f, barBgPaint)
                canvas.drawRoundRect(RectF(barLeft, y + 2f, barLeft + (barMaxW * ratio).coerceAtLeast(4f), y + 10f), 4f, 4f, barFillPaint)
                canvas.drawText("¥${yuan(cents)} ($pct%)", pageWidth - margin, y + 10f, slateRightPaint)
                y += 19f
            }
            y += 10f
        }

        // Table Header helper
        fun drawTableHeader() {
            canvas.drawRoundRect(RectF(margin, y, pageWidth - margin, y + 22f), 5f, 5f, cardBgPaint)
            canvas.drawText("时间", margin + 8f, y + 15f, mutedPaint)
            canvas.drawText("分类", margin + 82f, y + 15f, mutedPaint)
            canvas.drawText("商户 / 备注", margin + 152f, y + 15f, mutedPaint)
            canvas.drawText("渠道", margin + 375f, y + 15f, mutedPaint)
            canvas.drawText("金额", pageWidth - margin - 8f, y + 15f, slateRightPaint)
            y += 26f
        }

        canvas.drawText("账单明细", margin, y + 10f, sectionPaint)
        y += 18f
        drawTableHeader()

        if (transactions.isEmpty()) {
            canvas.drawText("暂无符合条件的账单记录", margin + 8f, y + 16f, mutedPaint)
        } else {
            transactions.forEach { tx ->
                if (y > pageHeight - 54f) {
                    canvas.drawText("第 $pageNum 页 · HarvestBill 本地生成", margin, pageHeight - 20f, mutedPaint)
                    doc.finishPage(page)
                    openPage = null
                    pageNum++
                    page = doc.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, pageNum).create()).also { openPage = it }
                    canvas = page.canvas
                    y = margin
                    drawTableHeader()
                }

                val type = TransactionType.fromName(tx.type)
                val ch = PaymentChannel.fromName(tx.paymentChannel)
                val labelText = if (tx.note.isNotBlank() && tx.note != tx.merchant) {
                    "${tx.merchant} (${tx.note})".take(26)
                } else {
                    tx.merchant.take(26)
                }

                canvas.drawText(fmt.format(Date(tx.timestamp)), margin + 8f, y + 13f, mutedPaint)
                canvas.drawText(tx.categoryName.take(8), margin + 82f, y + 13f, bodyPaint)
                canvas.drawText(labelText, margin + 152f, y + 13f, bodyPaint)
                canvas.drawText(ch.shortLabel, margin + 375f, y + 13f, mutedPaint)
                val amtPaint = when (type) {
                    TransactionType.EXPENSE -> redPaint
                    TransactionType.INCOME -> greenPaint
                    TransactionType.TRANSFER -> slateRightPaint
                }
                canvas.drawText(MoneyFormat.centsToDisplay(tx.amountCents, type), pageWidth - margin - 8f, y + 13f, amtPaint)
                y += 20f
                canvas.drawLine(margin, y, pageWidth - margin, y, linePaint)
                y += 2f
            }
        }

        canvas.drawText("第 $pageNum 页 · HarvestBill 本地离线导出", margin, pageHeight - 20f, mutedPaint)
        doc.finishPage(page)
        openPage = null

            FileOutputStream(outFile).use { fos -> doc.writeTo(fos) }
        } finally {
            try {
                openPage?.let { doc.finishPage(it) }
            } finally {
                doc.close()
            }
        }
    }

    private fun writeSummaryPngFile(outFile: File, title: String, transactions: List<TransactionEntity>) {
        val width = 1080
        val pad = 54f
        val shownRows = transactions.take(30)
        val topExpense = transactions
            .filter { it.type == TransactionType.EXPENSE.name }
            .groupBy { it.categoryName }
            .mapValues { (_, items) -> items.totalCents() }
            .entries
            .sortedByDescending { it.value }
            .take(5)

        val headerH = 380
        val catSectionH = if (topExpense.isEmpty()) 0 else (110 + topExpense.size * 68)
        val listSectionH = 120 + shownRows.size * 92 + (if (transactions.size > shownRows.size) 60 else 0)
        val footerH = 110
        val totalHeight = (headerH + catSectionH + listSectionH + footerH).coerceIn(760, 4800)

        val bmp = Bitmap.createBitmap(width, totalHeight, Bitmap.Config.ARGB_8888)
        try {
        val canvas = Canvas(bmp)

        // Background
        canvas.drawColor(Color.parseColor("#F4F7FC"))

        val expenseCents = transactions.filter { it.type == TransactionType.EXPENSE.name }.totalCents()
        val incomeCents = transactions.filter { it.type == TransactionType.INCOME.name }.totalCents()
        val balanceCents = incomeCents - expenseCents

        // Hero Cobalt Card
        val heroRect = RectF(pad, pad, width - pad, pad + 310f)
        val heroPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                heroRect.left, heroRect.top, heroRect.right, heroRect.bottom,
                Color.parseColor("#3B82F6"), Color.parseColor("#1D4ED8"),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRoundRect(heroRect, 42f, 42f, heroPaint)

        val whiteTitle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 44f
            typeface = Typeface.DEFAULT_BOLD
        }
        val whiteSub = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#DBEAFE")
            textSize = 26f
        }
        val heroNum = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 46f
            typeface = Typeface.DEFAULT_BOLD
        }

        canvas.drawText("HarvestBill · $title", heroRect.left + 44f, heroRect.top + 76f, whiteTitle)
        canvas.drawText("共 ${transactions.size} 笔 · ${dateTimeFmt.format(Date())}", heroRect.left + 44f, heroRect.top + 120f, whiteSub)

        val colW = (heroRect.width() - 88f) / 3f
        val kpis = listOf(
            "总支出" to formatYuan(expenseCents),
            "总收入" to formatYuan(incomeCents),
            "净结余" to formatYuan(balanceCents)
        )
        kpis.forEachIndexed { idx, (k, v) ->
            val x = heroRect.left + 44f + idx * colW
            canvas.drawText(k, x, heroRect.top + 195f, whiteSub)
            canvas.drawFitted(v, x, heroRect.top + 255f, heroNum, colW - 12f)
        }

        val cardBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        val cardBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#DCE7F5")
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        val secTitle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F172A")
            textSize = 34f
            typeface = Typeface.DEFAULT_BOLD
        }
        val itemTitle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#0F172A")
            textSize = 30f
            typeface = Typeface.DEFAULT_BOLD
        }
        val itemSub = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#64748B")
            textSize = 24f
        }
        val amtRed = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E11D48")
            textSize = 32f
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.RIGHT
        }
        val amtGreen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#059669")
            textSize = 32f
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.RIGHT
        }
        val amtSlate = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#475569")
            textSize = 32f
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.RIGHT
        }
        val divider = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#EEF2F7")
            strokeWidth = 2f
        }

        var y = heroRect.bottom + 36f

        // Category Card
        if (topExpense.isNotEmpty() && expenseCents.signum() > 0) {
            val catRect = RectF(pad, y, width - pad, y + 96f + topExpense.size * 66f)
            canvas.drawRoundRect(catRect, 36f, 36f, cardBg)
            canvas.drawRoundRect(catRect, 36f, 36f, cardBorder)
            canvas.drawText("主要支出分类", catRect.left + 38f, catRect.top + 62f, secTitle)
            var cy = catRect.top + 106f
            val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#E2E8F0") }
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#2563EB") }
            topExpense.forEach { (cat, cents) ->
                val pct = cents.multiply(BigInteger.valueOf(100L)).divide(expenseCents)
                val ratio = barFraction(cents, expenseCents)
                canvas.drawFitted(cat, catRect.left + 38f, cy + 20f, itemTitle, (catRect.width() - 76f) * 0.46f)
                canvas.drawFitted("¥${yuan(cents)} · $pct%", catRect.right - 38f, cy + 20f, amtSlate, (catRect.width() - 76f) * 0.50f)
                val barLeft = catRect.left + 38f
                val barRight = catRect.right - 38f
                canvas.drawRoundRect(RectF(barLeft, cy + 34f, barRight, cy + 48f), 7f, 7f, trackPaint)
                canvas.drawRoundRect(RectF(barLeft, cy + 34f, barLeft + ((barRight - barLeft) * ratio).coerceAtLeast(16f), cy + 48f), 7f, 7f, fillPaint)
                cy += 66f
            }
            y = catRect.bottom + 32f
        }

        // Detail List Card
        val listH = 104f + (if (shownRows.isEmpty()) 80f else shownRows.size * 90f) + (if (transactions.size > shownRows.size) 54f else 0f)
        val listRect = RectF(pad, y, width - pad, y + listH)
        canvas.drawRoundRect(listRect, 36f, 36f, cardBg)
        canvas.drawRoundRect(listRect, 36f, 36f, cardBorder)
        canvas.drawText("账单明细", listRect.left + 38f, listRect.top + 62f, secTitle)

        var ly = listRect.top + 106f
        val fmt = shortDateFmt
        if (shownRows.isEmpty()) {
            canvas.drawText("暂无符合条件的账单记录", listRect.left + 38f, ly + 30f, itemSub)
        } else {
            shownRows.forEachIndexed { idx, tx ->
                val type = TransactionType.fromName(tx.type)
                val ch = PaymentChannel.fromName(tx.paymentChannel)
                canvas.drawFitted(tx.merchant.take(18), listRect.left + 38f, ly + 26f, itemTitle, (listRect.width() - 76f) * 0.56f)
                canvas.drawFitted("${tx.categoryName} · ${ch.shortLabel} · ${fmt.format(Date(tx.timestamp))}", listRect.left + 38f, ly + 60f, itemSub, (listRect.width() - 76f) * 0.56f)
                val p = when (type) {
                    TransactionType.EXPENSE -> amtRed
                    TransactionType.INCOME -> amtGreen
                    TransactionType.TRANSFER -> amtSlate
                }
                canvas.drawFitted(MoneyFormat.centsToDisplay(tx.amountCents, type), listRect.right - 38f, ly + 44f, p, (listRect.width() - 76f) * 0.40f)
                if (idx < shownRows.lastIndex) {
                    canvas.drawLine(listRect.left + 38f, ly + 82f, listRect.right - 38f, ly + 82f, divider)
                }
                ly += 90f
            }
        }
        if (transactions.size > shownRows.size) {
            canvas.drawText("… 还有 ${transactions.size - shownRows.size} 笔账单（完整记录可导出 Excel 或 PDF）", listRect.left + 38f, ly + 30f, itemSub)
        }

        val footPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#94A3B8")
            textSize = 24f
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("由 HarvestBill 本地离线生成", width / 2f, listRect.bottom + 54f, footPaint)

            val ok = FileOutputStream(outFile).use { fos ->
                bmp.compress(Bitmap.CompressFormat.PNG, 95, fos)
            }
            if (!ok) {
                runCatching { outFile.delete() }
                error("PNG 图片压缩失败")
            }
        } catch (t: Throwable) {
            runCatching { outFile.delete() }
            throw t
        } finally {
            bmp.recycle()
        }
    }

    private fun List<TransactionEntity>.totalCents(): BigInteger =
        fold(BigInteger.ZERO) { sum, tx -> sum.add(BigInteger.valueOf(tx.amountCents)) }

    private fun yuan(cents: BigInteger): String = BigDecimal(cents, 2).toPlainString()

    private fun formatYuan(cents: BigInteger): String =
        (if (cents.signum() < 0) "-¥" else "¥") + yuan(cents.abs())

    private fun barFraction(part: BigInteger, total: BigInteger): Float =
        BigDecimal(part).divide(BigDecimal(total), 8, RoundingMode.HALF_UP)
            .toFloat().coerceIn(0f, 1f)

    private fun Canvas.drawFitted(
        text: String, x: Float, baseline: Float, paint: Paint, maxWidth: Float
    ) {
        val size = paint.textSize
        val measured = paint.measureText(text)
        try {
            if (measured > maxWidth) paint.textSize = size * maxWidth / measured
            drawText(text, x, baseline, paint)
        } finally {
            paint.textSize = size
        }
    }

    private fun xlsxStringRow(rowIdx: Int, values: List<String>, styleId: Int): String = buildString {
        append("""<row r="$rowIdx">""")
        values.forEachIndexed { colIdx, text ->
            val col = ('A' + colIdx).toString()
            append(xlsxStrCell("$col$rowIdx", text, styleId))
        }
        append("""</row>""")
    }

    private val OOXML_HEX_ESCAPE_REGEX = Regex("""_x([0-9A-Fa-f]{4})_""")

    private fun xlsxStrCell(ref: String, value: String, styleId: Int): String {
        val safeLen = if (value.length > 32_767) value.take(32_767) else value
        val ooxmlSafe = safeLen.replace(OOXML_HEX_ESCAPE_REGEX, "_x005F_x$1_")
        return """<c r="$ref" t="inlineStr" s="$styleId"><is><t xml:space="preserve">${xmlEscape(ooxmlSafe)}</t></is></c>"""
    }

    private fun xlsxNumCell(ref: String, value: String, styleId: Int): String =
        """<c r="$ref" s="$styleId"><v>$value</v></c>"""

    private fun xmlEscape(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            val code = ch.code
            // Strip XML 1.0 illegal control characters & non-characters (U+FFFE/U+FFFF)
            if ((code == 0x09 || code == 0x0A || code == 0x0D || code >= 0x20) &&
                code != 0xFFFE && code != 0xFFFF
            ) {
                when (ch) {
                    '&' -> sb.append("&amp;")
                    '<' -> sb.append("&lt;")
                    '>' -> sb.append("&gt;")
                    '"' -> sb.append("&quot;")
                    '\'' -> sb.append("&apos;")
                    else -> sb.append(ch)
                }
            }
        }
        return sb.toString()
    }

    internal fun csvEscape(raw: String): String {
        val trimmedStart = raw.trimStart()
        val formulaSafe = if (trimmedStart.isNotEmpty() && trimmedStart[0] in charArrayOf('=', '+', '-', '@')) {
            "'$raw"
        } else {
            raw
        }
        val needsQuotes = formulaSafe.contains(',') || formulaSafe.contains('"') ||
            formulaSafe.contains('\n') || formulaSafe.contains('\r')
        val escaped = formulaSafe.replace("\"", "\"\"")
        return if (needsQuotes) "\"$escaped\"" else escaped
    }
}
