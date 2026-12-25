package com.akshay.nseema

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Read-only OHLC chart for an independent candlestick observation.
 * Highlights the exact completed candle(s) that formed the observation;
 * it deliberately draws no chart-formation neckline or trade levels.
 */
internal class CandlestickObservationChartView(
    context: Context,
    private val candles: List<ChartPatternEngine.Candle>,
    private val highlightStartIndex: Int,
    private val highlightEndIndex: Int,
    private val patternName: String,
    private val backgroundColor: Int,
    private val panelColor: Int,
    private val textColor: Int,
    private val mutedColor: Int,
    private val bullishColor: Int,
    private val bearishColor: Int,
    private val accentColor: Int,
    private val dividerColor: Int
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val visibleStart = (candles.size - 70).coerceAtLeast(0)
    private val visibleEnd = candles.lastIndex
    private val formatter = SimpleDateFormat("dd MMM yyyy", Locale.US)

    fun informationText(): String {
        val start = candles.getOrNull(highlightStartIndex)?.timestamp
        val end = candles.getOrNull(highlightEndIndex)?.timestamp
        val date = end?.let { formatter.format(Date(it)) } ?: "Unavailable"
        val range = if (start != null && end != null && start != end)
            "Formation candles: " + formatter.format(Date(start)) + " to " + formatter.format(Date(end))
        else "Formation candle: " + date
        return patternName + "\nDetected on " + date + "\n" + range +
            "\n\nThe highlighted candle(s) are completed OHLC data. This is a descriptive candlestick observation, not a chart formation or a trade entry."
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(backgroundColor)
        if (candles.isEmpty() || width <= 0 || height <= 0) return

        val left = dp(48f)
        val right = width - dp(12f)
        val top = dp(28f)
        val bottom = height - dp(48f)
        val chartWidth = (right - left).coerceAtLeast(1f)
        val chartHeight = (bottom - top).coerceAtLeast(1f)
        val visible = candles.subList(visibleStart, visibleEnd + 1)
        val low = visible.minOf { it.low }
        val high = visible.maxOf { it.high }
        val span = (high - low).takeIf { it > 0.0 } ?: max(high * 0.01, 1.0)
        val candleWidth = (chartWidth / visible.size * 0.58f).coerceIn(dp(2f), dp(10f))
        val step = chartWidth / visible.size

        paint.color = panelColor
        canvas.drawRoundRect(RectF(left, top, right, bottom), dp(10f), dp(10f), paint)

        paint.strokeWidth = dp(0.7f)
        paint.color = dividerColor
        for (i in 0..4) {
            val y = top + chartHeight * i / 4f
            canvas.drawLine(left, y, right, y, paint)
            val value = high - span * i / 4.0
            paint.color = mutedColor
            paint.textSize = dp(9f)
            paint.textAlign = Paint.Align.RIGHT
            canvas.drawText(String.format(Locale.US, "%.2f", value), left - dp(5f), y + dp(3f), paint)
            paint.color = dividerColor
        }

        val firstHighlight = max(highlightStartIndex, visibleStart)
        val lastHighlight = min(highlightEndIndex, visibleEnd)
        if (firstHighlight <= lastHighlight) {
            val x1 = left + (firstHighlight - visibleStart) * step
            val x2 = left + (lastHighlight - visibleStart + 1) * step
            paint.color = accentColor
            paint.alpha = 48
            canvas.drawRoundRect(RectF(x1, top, x2, bottom), dp(5f), dp(5f), paint)
            paint.alpha = 255
        }

        visible.forEachIndexed { index, candle ->
            val x = left + (index + 0.5f) * step
            val yHigh = priceY(candle.high, high, low, span, top, chartHeight)
            val yLow = priceY(candle.low, high, low, span, top, chartHeight)
            val yOpen = priceY(candle.open, high, low, span, top, chartHeight)
            val yClose = priceY(candle.close, high, low, span, top, chartHeight)
            val globalIndex = visibleStart + index
            val highlighted = globalIndex in highlightStartIndex..highlightEndIndex
            val color = if (candle.close >= candle.open) bullishColor else bearishColor
            paint.color = if (highlighted) accentColor else color
            paint.strokeWidth = if (highlighted) dp(2f) else dp(1.2f)
            canvas.drawLine(x, yHigh, x, yLow, paint)
            val bodyTop = min(yOpen, yClose)
            val bodyBottom = max(yOpen, yClose).coerceAtLeast(bodyTop + dp(1.5f))
            val half = if (highlighted) candleWidth * 0.62f else candleWidth / 2f
            paint.style = Paint.Style.FILL
            canvas.drawRect(x - half, bodyTop, x + half, bodyBottom, paint)
        }

        paint.color = textColor
        paint.textSize = dp(12f)
        paint.typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.BOLD)
        paint.textAlign = Paint.Align.LEFT
        canvas.drawText(patternName, left, dp(18f), paint)
        paint.typeface = android.graphics.Typeface.DEFAULT
        paint.color = mutedColor
        paint.textSize = dp(9f)
        val startDate = candles.getOrNull(highlightStartIndex)?.timestamp
        val endDate = candles.getOrNull(highlightEndIndex)?.timestamp
        val dateLabel = endDate?.let { "Detected " + formatter.format(Date(it)) } ?: "Detection date unavailable"
        canvas.drawText(dateLabel, left, height - dp(22f), paint)
        paint.textAlign = Paint.Align.RIGHT
        canvas.drawText("Highlighted candle(s)", right, height - dp(22f), paint)
        paint.textAlign = Paint.Align.LEFT
        paint.color = mutedColor
        paint.textSize = dp(8f)
        canvas.drawText("Older", left, bottom + dp(18f), paint)
        paint.textAlign = Paint.Align.RIGHT
        canvas.drawText("Latest", right, bottom + dp(18f), paint)
    }

    private fun priceY(value: Double, high: Double, low: Double, span: Double, top: Float, chartHeight: Float): Float =
        top + ((high - value) / span).toFloat() * chartHeight

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
}
