package com.yuanbao.ledger.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Shader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.core.content.FileProvider
import com.yuanbao.ledger.data.local.TransactionType
import com.yuanbao.ledger.domain.*
import java.io.File
import java.io.OutputStream
import com.yuanbao.ledger.domain.ledgerCurrency
import kotlin.math.abs
import kotlin.math.max

internal enum class MonthlyReportRenderStage {
    BEFORE_BITMAP, BITMAP_CREATED, BEFORE_ENCODING, ENCODED, BEFORE_RECYCLE, BITMAP_RECYCLED
}

/** Renders the complete summary independently of which lazy items are on screen. */
object MonthlyReportImage {
    private val ink = Color.rgb(38, 38, 38)
    private val muted = Color.rgb(112, 112, 112)
    private val yellow = Color.rgb(255, 221, 65)
    private val colors = intArrayOf(0xFF7E78F2.toInt(), 0xFF19B989.toInt(), 0xFFFF8A1A.toInt(), 0xFFFFDA42.toInt(), 0xFF24B8E8.toInt(), 0xFFF06991.toInt())

    fun write(report: MonthlyReportSnapshot, output: OutputStream) = write(report.toSummary(), output)

    internal fun write(report: MonthlyReportSummary, output: OutputStream) =
        write(report, output, detachCanvas = true, observe = null)

    internal fun write(
        report: MonthlyReportSummary,
        output: OutputStream,
        detachCanvas: Boolean,
        observe: ((MonthlyReportRenderStage, Int) -> Unit)?
    ) {
        val expenseCategories = reportCategorySlices(report.expenseCategories)
        val incomeCategories = reportCategorySlices(report.incomeCategories)
        val income = report.incomeInFen
        val currency = ledgerCurrency(report.currencyCode)
        val statistics = report.statistics
        val changes = report.categoryChanges
        val heights = listOf(260, max(410, 110 + expenseCategories.size * 55), 440, 330, 110 + max(1, changes.size) * 70,
            max(410, 110 + incomeCategories.size * 55), 330, 240)
        observe?.invoke(MonthlyReportRenderStage.BEFORE_BITMAP, 0)
        val bitmap = Bitmap.createBitmap(1080, 200 + heights.sum() + heights.size * 24 + 90, Bitmap.Config.ARGB_8888)
        var canvasToDetach: Canvas? = null
        try {
            val bitmapBytes = if (observe == null) 0 else bitmap.allocationByteCount
            observe?.invoke(MonthlyReportRenderStage.BITMAP_CREATED, bitmapBytes)
            val canvas = Canvas(bitmap)
            if (detachCanvas) canvasToDetach = canvas
            canvas.drawColor(Color.rgb(245, 246, 248))
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
            fun text(value: String, x: Float, y: Float, size: Float = 32f, color: Int = ink, bold: Boolean = false, width: Float = 936f, align: Paint.Align = Paint.Align.LEFT) {
                paint.textSize = size
                paint.color = color
                paint.style = Paint.Style.FILL
                paint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                paint.textAlign = align
                val fitted = TextUtils.ellipsize(value, paint, width, TextUtils.TruncateAt.END)
                canvas.drawText(fitted.toString(), x, y, paint)
            }
            val money = currency::format
            var top = 200f
            var cardIndex = 0
            fun card(title: String, body: () -> Unit) {
                val height = heights[cardIndex++].toFloat()
                paint.color = Color.WHITE
                paint.style = Paint.Style.FILL
                canvas.drawRoundRect(RectF(40f, top, 1040f, top + height), 28f, 28f, paint)
                canvas.save()
                canvas.translate(40f, top)
                text(title, 32f, 54f, 38f, bold = true)
                body()
                canvas.restore()
                top += height + 24f
            }
            fun categories(items: List<ReportCategory>, total: Long) {
                if (items.isEmpty()) { text("暂无类别数据", 32f, 120f, color = muted); return }
                var start = -90f
                items.forEachIndexed { index, item ->
                    val sweep = (360.0 * item.amountInFen / total).toFloat()
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = 40f
                    paint.color = colors[index]
                    canvas.drawArc(RectF(55f, 125f, 315f, 385f), start, sweep, false, paint)
                    start += sweep
                    val y = 118f + index * 55f
                    paint.style = Paint.Style.FILL
                    canvas.drawCircle(368f, y - 11, 9f, paint)
                    text(item.name, 392f, y, width = 230f)
                    text("%.1f%%".format(item.amountInFen.toDouble() * 100 / total), 755f, y, 27f, muted, width = 120f, align = Paint.Align.RIGHT)
                    text(money(item.amountInFen), 968f, y, 29f, width = 200f, align = Paint.Align.RIGHT)
                }
            }
            fun comparison(type: TransactionType) {
                val months = report.comparison(type)
                val maximum = months.maxOf { it.second }.coerceAtLeast(1)
                paint.color = Color.rgb(233, 236, 240)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 1.5f
                paint.pathEffect = DashPathEffect(floatArrayOf(15f, 10f), 0f)
                repeat(4) { index -> canvas.drawLine(32f, 260f - index * 50f, 968f, 260f - index * 50f, paint) }
                paint.pathEffect = null
                months.forEachIndexed { index, (month, amount) ->
                    val center = 110f + index * 156f
                    val height = amount.toFloat() / maximum * 150f
                    paint.color = yellow
                    paint.style = Paint.Style.FILL
                    canvas.drawRoundRect(RectF(center - 30f, 260f - height, center + 30f, 260f), 10f, 10f, paint)
                    text(money(amount), center, 245f - height, 24f, width = 148f, align = Paint.Align.CENTER)
                    text("${month.monthValue}月", center, 304f, 28f, muted, width = 140f, align = Paint.Align.CENTER)
                }
            }
            text("${report.month.year}年${report.month.monthValue}月账单", 48f, 88f, 56f, bold = true)
            text("${report.ledgerName} · ${report.currencyCode} · 元宝记账", 48f, 145f, 30f, muted, width = 984f)
            card("本月结余  ${money(income - statistics.totalInFen)}") {
                text("上月结余  ${money(report.previousBalanceInFen)}", 32f, 112f, color = muted)
                text("收入  ${money(income)}", 32f, 194f, 38f, bold = true, width = 455f)
                text("支出  ${money(statistics.totalInFen)}", 968f, 194f, 38f, bold = true, width = 455f, align = Paint.Align.RIGHT)
            }
            card("支出类别") { categories(expenseCategories, statistics.totalInFen) }
            card("支出趋势") {
                text("单日最高 ${money(statistics.highestDayInFen)}", 32f, 110f, width = 450f)
                text("日均 ${money(statistics.dailyAverageInFen)}", 968f, 110f, width = 450f, align = Paint.Align.RIGHT)
                text("最高支出日 ${statistics.highestDay ?: "—"} · 日均按 ${report.month.lengthOfMonth()} 个自然日", 32f, 158f, 26f, muted)
                val daily = report.dailyExpenses
                val maximum = statistics.highestDayInFen.coerceAtLeast(1)
                paint.color = Color.rgb(233, 236, 240)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 1.5f
                paint.pathEffect = DashPathEffect(floatArrayOf(15f, 10f), 0f)
                repeat(4) { index -> canvas.drawLine(32f, 370f - index * 160f / 3f, 968f, 370f - index * 160f / 3f, paint) }
                paint.pathEffect = null
                val points = (1..report.month.lengthOfMonth()).map { day ->
                    (32f + (day - 1) * 936f / (report.month.lengthOfMonth() - 1)) to
                        (370f - (daily[report.month.atDay(day)] ?: 0).toFloat() / maximum * 160f)
                }
                val path = Path().apply { points.forEachIndexed { index, (x, y) -> if (index == 0) moveTo(x, y) else lineTo(x, y) } }
                val area = Path().apply {
                    moveTo(32f, 370f)
                    points.forEach { (x, y) -> lineTo(x, y) }
                    lineTo(968f, 370f)
                    close()
                }
                paint.style = Paint.Style.FILL
                paint.shader = LinearGradient(0f, 210f, 0f, 370f, 0xCCFFE36C.toInt(), 0x22FFE36C, Shader.TileMode.CLAMP)
                canvas.drawPath(area, paint)
                paint.shader = null
                paint.color = Color.rgb(240, 164, 67); paint.style = Paint.Style.STROKE; paint.strokeWidth = 4f
                canvas.drawPath(path, paint)
                points.forEach { (x, y) ->
                    paint.color = Color.WHITE; paint.style = Paint.Style.FILL
                    canvas.drawCircle(x, y, 4.5f, paint)
                    paint.color = Color.rgb(240, 164, 67); paint.style = Paint.Style.STROKE; paint.strokeWidth = 2f
                    canvas.drawCircle(x, y, 4.5f, paint)
                }
                text("1日", 32f, 413f, 26f, muted)
                text("${report.month.lengthOfMonth()}日", 968f, 413f, 26f, muted, align = Paint.Align.RIGHT)
            }
            card("月支出对比") { comparison(TransactionType.EXPENSE) }
            card("${report.month.monthValue}月对比${report.month.minusMonths(1).monthValue}月变化前三类") {
                if (changes.isEmpty()) text("分类支出无变化", 32f, 120f, color = muted)
                changes.forEachIndexed { index, change ->
                    val y = 120f + index * 70f
                    text("${index + 1}  ${change.name}", 32f, y, width = 470f)
                    text((if (change.changeInFen > 0) "上升 " else "下降 ") + money(abs(change.changeInFen)), 968f, y,
                        color = if (change.changeInFen > 0) Color.rgb(191, 63, 63) else Color.rgb(36, 129, 81), width = 450f, align = Paint.Align.RIGHT)
                }
            }
            card("收入类别 · 总收入 ${money(income)}") { categories(incomeCategories, income) }
            card("月收入对比") { comparison(TransactionType.INCOME) }
            card("记账成就") {
                val values = listOf("连续 ${report.achievements.streakDays}天", "有账单 ${report.achievements.recordedDays}天", "共 ${report.achievements.transactionCount}笔")
                values.forEachIndexed { index, value -> text(value, 32f + index * 315f, 128f, 33f, bold = true, width = 300f) }
                text("截至 ${report.achievementDate} · 连续天数以该日为终点", 32f, 196f, 27f, muted)
            }
            text("当前账本月度汇总 · 类别超过六项时合并其他 · 逐笔明细请使用 CSV 导出", 48f, top + 44f, 24f, muted, width = 984f)
            observe?.invoke(MonthlyReportRenderStage.BEFORE_ENCODING, bitmapBytes)
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) { "无法生成报告图片" }
            observe?.invoke(MonthlyReportRenderStage.ENCODED, bitmapBytes)
        } finally {
            try {
                // Release the drawing target before recycling the encoded bitmap.
                canvasToDetach?.setBitmap(null)
                observe?.invoke(MonthlyReportRenderStage.BEFORE_RECYCLE, bitmap.allocationByteCount)
            } finally {
                bitmap.recycle()
            }
        }
        observe?.invoke(MonthlyReportRenderStage.BITMAP_RECYCLED, 0)
    }

    fun createFile(context: Context, report: MonthlyReportSnapshot): File {
        val file = ExportSnapshotFile.target(context, "monthly_reports", "monthly-${report.month}-", "png")
        return ExportSnapshotFile.create(file) { write(report, it) }
    }

    fun shareIntent(context: Context, file: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.report-files", file)
        return Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(context.contentResolver, "月账单", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
