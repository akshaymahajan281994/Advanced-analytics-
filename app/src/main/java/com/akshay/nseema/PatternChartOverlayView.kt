package com.akshay.nseema

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import android.view.View
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.GestureDetector
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Price-first pattern chart. Structure is drawn from confirmed swing points;
 * explanatory labels live in a dedicated header/price rail to avoid covering candles.
 */
internal class PatternChartOverlayView(
    context: Context,
    private var candles: List<ChartPatternEngine.Candle>,
    private var detection: ChartPatternEngine.Detection,
    private val darkMode: Boolean,
    private val palette: PaletteColors,
    private var provisionalCandle: Boolean = false,
    private val completedCandleStatus: ChartPatternEngine.Status? = null,
    private val lifecycleEvents: List<PatternEventLedger.Event> = emptyList()
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private fun mixColor(a: Int, b: Int, amount: Float): Int {
        val t = amount.coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(a) * (1f - t) + Color.red(b) * t).toInt(),
            (Color.green(a) * (1f - t) + Color.green(b) * t).toInt(),
            (Color.blue(a) * (1f - t) + Color.blue(b) * t).toInt()
        )
    }

    // Frame the entire accepted formation plus a little context on first open.
    // Otherwise old defining pivots can sit outside the default 60-candle view.
    private var windowSize = min(candles.size, max(60, detection.endIndex - detection.startIndex + 12))
        .coerceAtMost(180).coerceAtLeast(2)
    private var windowEnd = candles.lastIndex
    private val visible: List<ChartPatternEngine.Candle>
        get() {
            val end = windowEnd.coerceIn(1, candles.lastIndex)
            val start = (end - windowSize + 1).coerceAtLeast(0)
            return candles.subList(start, end + 1)
        }
    private var lastTouchX = 0f
    private var livePrice: Double = detection.latestClose
    private companion object {
        @Volatile var showEma20 = true
        @Volatile var showEma50 = true
        @Volatile var showEma100 = true
        @Volatile var showEma200 = true
    }
    private fun emaSeries(period: Int): List<Double> {
        if (candles.isEmpty()) return emptyList()
        val alpha = 2.0 / (period + 1.0)
        val values = ArrayList<Double>(candles.size)
        var previous = candles.first().close
        values += previous
        for (i in 1 until candles.size) {
            previous = alpha * candles[i].close + (1.0 - alpha) * previous
            values += previous
        }
        return values
    }

    fun currentStatus(): ChartPatternEngine.Status = ChartPatternEngine.liveStatus(detection, livePrice)

    fun informationText(): String {
        val status = currentStatus()
        val isRectangle = detection.pattern == ChartPatternEngine.PatternType.RECTANGLE
        val trigger = detection.neckline?.takeIf { it.isFinite() && it > 0.0 } ?: when (detection.direction) {
            ChartPatternEngine.Direction.BULLISH -> detection.upperBoundary
            ChartPatternEngine.Direction.BEARISH -> detection.lowerBoundary
            ChartPatternEngine.Direction.NEUTRAL -> if (abs(detection.upperBoundary-livePrice) <= abs(livePrice-detection.lowerBoundary)) detection.upperBoundary else detection.lowerBoundary
        }
        val pct = if (trigger > 0.0) abs(livePrice-trigger)/trigger*100.0 else 0.0
        val atrDistance = if (detection.atr > 0.0) abs(livePrice-trigger)/detection.atr else 0.0
        val intrabarInvalidation = detection.status != ChartPatternEngine.Status.INVALIDATED && when (detection.direction) {
            ChartPatternEngine.Direction.BULLISH -> livePrice < detection.lowerBoundary
            ChartPatternEngine.Direction.BEARISH -> livePrice > detection.upperBoundary
            ChartPatternEngine.Direction.NEUTRAL -> isRectangle && (livePrice < detection.lowerBoundary || livePrice > detection.upperBoundary)
        }
        val lifecycleLabel = when {
            detection.status == ChartPatternEngine.Status.INVALIDATED -> "PATTERN NEGATED · completed candle invalidated the formation"
            intrabarInvalidation -> "INTRABAR INVALIDATION BREACH · NOT CONFIRMED · wait for candle close"
            else -> when (status) {
                ChartPatternEngine.Status.INVALIDATED -> "PATTERN NEGATED · completed candle invalidated the formation"
                ChartPatternEngine.Status.FAILED_BREAKOUT -> if (isRectangle) "FAILED BREAKOUT · completed candle closed back inside resistance" else "FAILED BREAKOUT · completed candle closed back below neckline"
                ChartPatternEngine.Status.FAILED_BREAKDOWN -> if (isRectangle) "FAILED BREAKDOWN · completed candle closed back inside support" else "FAILED BREAKDOWN · completed candle closed back above neckline"
                ChartPatternEngine.Status.BREAKOUT -> if (provisionalCandle) "INTRABAR BREAKOUT · NOT YET CONFIRMED" else "BREAKOUT · completed candle"
                ChartPatternEngine.Status.BREAKDOWN -> if (provisionalCandle) "INTRABAR BREAKDOWN · NOT YET CONFIRMED" else "BREAKDOWN · completed candle"
                ChartPatternEngine.Status.READY_TO_BREAK_OUT -> "READY TO BREAK OUT"
                ChartPatternEngine.Status.READY_TO_BREAK_DOWN -> "READY TO BREAK DOWN"
                ChartPatternEngine.Status.DETECTED -> "DETECTED · NOT YET READY"
            }
        }
        val completedLabel = completedCandleStatus?.let { value ->
            "COMPLETED-CANDLE STATUS: " + when (value) {
                ChartPatternEngine.Status.BREAKOUT -> "BREAKOUT CONFIRMED"
                ChartPatternEngine.Status.BREAKDOWN -> "BREAKDOWN CONFIRMED"
                ChartPatternEngine.Status.INVALIDATED -> "PATTERN NEGATED"
                ChartPatternEngine.Status.FAILED_BREAKOUT -> "FAILED BREAKOUT"
                ChartPatternEngine.Status.FAILED_BREAKDOWN -> "FAILED BREAKDOWN"
                ChartPatternEngine.Status.READY_TO_BREAK_OUT -> "READY TO BREAK OUT"
                ChartPatternEngine.Status.READY_TO_BREAK_DOWN -> "READY TO BREAK DOWN"
                ChartPatternEngine.Status.DETECTED -> "DETECTED · NOT CONFIRMED"
            }
        } ?: "COMPLETED-CANDLE STATUS: NO MATCHING CONFIRMED-CANDLE FORMATION"
        return "PATTERN: " + detection.pattern.name.replace('_',' ') +
            "\nTIMEFRAME: " + detection.timeframe +
            "\nDIRECTION: " + detection.direction +
            "\nLIVE PRICE: " + String.format(Locale.US,"%.2f",livePrice) +
            (if (isRectangle) "\nRESISTANCE / BULLISH TRIGGER: " + String.format(Locale.US,"%.2f",detection.upperBoundary) + "\nSUPPORT / BEARISH TRIGGER: " + String.format(Locale.US,"%.2f",detection.lowerBoundary) else "\nTRIGGER / NECKLINE: " + String.format(Locale.US,"%.2f",trigger)) +
            "\nDISTANCE: " + String.format(Locale.US,"%.2f",pct) + "% · " +
            String.format(Locale.US,"%.2f",atrDistance) + " ATR" +
            "\nCURRENT STATUS: " + lifecycleLabel + "\n" + completedLabel + "\n\n" +
            ChartPatternEngine.invalidationDescription(detection) +
            "\n\nLIFECYCLE EVENT HISTORY" + lifecycleHistoryText() +
            "\n\nBreakout/breakdown is confirmed only by completed candles. Intrabar quote changes do not confirm a breakout."
    }
    private fun lifecycleHistoryText(): String {
        if (lifecycleEvents.isEmpty()) return "\\nNo persisted lifecycle events for this formation yet."
        val formatter = SimpleDateFormat("dd MMM yyyy HH:mm", Locale.US)
        return lifecycleEvents.takeLast(12).joinToString(separator = "", prefix = "") { event ->
            "\\n" + formatter.format(Date(event.timestamp)) + " · " + event.type.name.replace('_', ' ') +
                " · close " + String.format(Locale.US, "%.2f", event.close)
        }
    }

    private val scaleDetector = ScaleGestureDetector(context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val next = (windowSize / detector.scaleFactor).toInt().coerceIn(min(24, candles.size), min(180, candles.size))
                if (next != windowSize) {
                    windowSize = next
                    windowEnd = windowEnd.coerceIn(windowSize - 1, candles.lastIndex)
                    invalidate()
                }
                return true
            }
        })
    private val gestureDetector = GestureDetector(context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean { lastTouchX = e.x; return true }
            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
                if (scaleDetector.isInProgress) return false
                val plotWidth = (width - 66f * resources.displayMetrics.density).coerceAtLeast(1f)
                val barsPerPixel = windowSize / plotWidth
                val shift = (distanceX * barsPerPixel).toInt()
                if (shift != 0) {
                    windowEnd = (windowEnd + shift).coerceIn(windowSize - 1, candles.lastIndex)
                    invalidate()
                }
                return true
            }
            override fun onDoubleTap(e: MotionEvent): Boolean {
                windowSize = min(60, candles.size).coerceAtLeast(2)
                windowEnd = candles.lastIndex
                invalidate()
                return true
            }
        })
    private data class Level(val price: Double, val name: String, val color: Int, val solid: Boolean = false)

    init { isClickable = true }

    /**
     * Applies a quote to the active timeframe candle. When a period boundary
     * passes, the prior candle is retained unchanged and a new candle is
     * appended. Historical/completed OHLC is never rewritten.
     */
    fun updateLatestPrice(price: Double) {
        if (!price.isFinite() || price <= 0.0 || candles.isEmpty()) return
        livePrice = price
        val now = java.time.OffsetDateTime.now(java.time.ZoneId.of("Asia/Kolkata"))
        val activeStart = PatternTimeframeRules.activeCandleStartMillis(detection.timeframe, now)
        if (activeStart != null) {
            val lastIndex = candles.lastIndex
            val last = candles[lastIndex]
            val wasAtRightEdge = windowEnd >= lastIndex
            when {
                last.timestamp == activeStart -> {
                    candles = candles.toMutableList().also { rows ->
                        rows[lastIndex] = last.copy(
                            high = maxOf(last.high, price),
                            low = minOf(last.low, price),
                            close = price
                        )
                    }
                    provisionalCandle = true
                }
                last.timestamp < activeStart -> {
                    // First observed quote in a new period seeds its open. If
                    // Upstox supplied the developing OHLC at chart load, that
                    // earlier true open was already retained in the last bar.
                    val next = ChartPatternEngine.Candle(
                        timestamp = activeStart,
                        open = price,
                        high = price,
                        low = price,
                        close = price,
                        volume = 0.0
                    )
                    candles = candles + next
                    if (wasAtRightEdge) {
                        windowEnd = candles.lastIndex
                        windowSize = min(candles.size, max(60, windowSize)).coerceAtMost(180).coerceAtLeast(2)
                    }
                    provisionalCandle = true
                }
            }
        }
        // Live quotes update the candle display only. The selected detection and its
        // saved completed-candle status remain immutable until a new scan is run.
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) {
            val d = resources.displayMetrics.density
            val left = 16f*d
            val right = width-62f*d
            val chipTop = 61f*d
            val chipBottom = 84f*d
            if (event.y in chipTop..chipBottom && event.x in left..right) {
                val gap = 5f*d
                val chipWidth = (right-left-3f*gap)/4f
                val index = ((event.x-left)/(chipWidth+gap)).toInt().coerceIn(0,3)
                when(index) {
                    0 -> showEma20 = !showEma20
                    1 -> showEma50 = !showEma50
                    2 -> showEma100 = !showEma100
                    3 -> showEma200 = !showEma200
                }
                invalidate()
                performClick()
                return true
            }
        }
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (visible.size < 2 || width <= 0 || height <= 0) return
        val d = resources.displayMetrics.density
        val card = RectF(0f,0f,width.toFloat(),height.toFloat())
        paint.style = Paint.Style.FILL
        paint.color = palette.card
        canvas.drawRoundRect(card,13f*d,13f*d,paint)
        paint.color = palette.divider
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f*d
        canvas.drawRoundRect(RectF(.5f*d,.5f*d,width-.5f*d,height-.5f*d),13f*d,13f*d,paint)
        paint.style = Paint.Style.FILL
        val left = 16f * d
        val right = width - 62f * d
        val top = 96f * d
        val bottom = height - 150f * d
        if (right <= left || bottom <= top) return

        val blue = palette.primary
        val amber = mixColor(palette.primary, palette.accentTint, 0.52f)
        val violet = mixColor(palette.primary, palette.muted, 0.48f)
        val green = palette.gain
        val red = palette.loss
        val ink = palette.text
        val muted = palette.muted
        val grid = palette.divider
        val firstIndex = windowEnd - visible.size + 1
        val rawLevels = mutableListOf<Level>()
        val highs = detection.swingPoints.filter { it.isHigh }.sortedBy { it.index }
        val lows = detection.swingPoints.filter { !it.isHigh }.sortedBy { it.index }

        val patternName = detection.pattern.name.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }
        val subtitle = when (detection.pattern) {
            ChartPatternEngine.PatternType.DOUBLE_TOP -> "Two confirmed peaks · intervening trough defines neckline"
            ChartPatternEngine.PatternType.DOUBLE_BOTTOM -> "Two confirmed troughs · intervening peak defines neckline"
            ChartPatternEngine.PatternType.CUP_AND_HANDLE -> "Rounded recovery toward the rim · shallow handle"
            ChartPatternEngine.PatternType.INVERSE_CUP_AND_HANDLE -> "Rounded decline toward support · shallow handle"
            ChartPatternEngine.PatternType.HEAD_AND_SHOULDERS -> "Left shoulder · head · right shoulder"
            ChartPatternEngine.PatternType.INVERSE_HEAD_AND_SHOULDERS -> "Left shoulder · head · right shoulder"
            ChartPatternEngine.PatternType.DESCENDING_TRIANGLE -> "Lower highs pressing into horizontal support"
            ChartPatternEngine.PatternType.ASCENDING_TRIANGLE -> "Higher lows pressing into horizontal resistance"
            ChartPatternEngine.PatternType.SYMMETRICAL_TRIANGLE -> "Converging lower highs and higher lows"
            ChartPatternEngine.PatternType.RECTANGLE -> "Repeated reactions between support and resistance"
            ChartPatternEngine.PatternType.BULLISH_FLAG, ChartPatternEngine.PatternType.BEARISH_FLAG -> "Impulse leg followed by a compact counter-trend pause"
            ChartPatternEngine.PatternType.RISING_CHANNEL, ChartPatternEngine.PatternType.FALLING_CHANNEL -> "Parallel rising / falling swing boundaries"
            ChartPatternEngine.PatternType.RISING_WEDGE, ChartPatternEngine.PatternType.FALLING_WEDGE -> "Converging sloping boundaries"
            ChartPatternEngine.PatternType.BULLISH_SUPPORT_RETEST -> "Prior support tested and defended by buyers"
            ChartPatternEngine.PatternType.BEARISH_RESISTANCE_RETEST -> "Prior resistance tested and rejected by sellers"
            ChartPatternEngine.PatternType.BULLISH_BREAKOUT_RETEST -> "Former resistance retested as support"
            ChartPatternEngine.PatternType.BEARISH_BREAKDOWN_RETEST -> "Former support retested as resistance"
            else -> "Confirmed swing structure · completed candles"
        }

        when (detection.pattern) {
            ChartPatternEngine.PatternType.DOUBLE_TOP -> {
                rawLevels += Level(detection.neckline ?: detection.lowerBoundary, "Neckline", violet, true)
            }
            ChartPatternEngine.PatternType.DOUBLE_BOTTOM -> {
                rawLevels += Level(detection.neckline ?: detection.upperBoundary, "Neckline", violet, true)
            }
            ChartPatternEngine.PatternType.HEAD_AND_SHOULDERS,
            ChartPatternEngine.PatternType.INVERSE_HEAD_AND_SHOULDERS -> { /* Draw neckline through confirmed pivots below. */ }
            ChartPatternEngine.PatternType.DESCENDING_TRIANGLE,
            ChartPatternEngine.PatternType.ASCENDING_TRIANGLE,
            ChartPatternEngine.PatternType.SYMMETRICAL_TRIANGLE,
            ChartPatternEngine.PatternType.RECTANGLE -> { }
            else -> {
                if (detection.pattern.name.contains("RESISTANCE") || detection.direction == ChartPatternEngine.Direction.BEARISH)
                    rawLevels += Level(detection.upperBoundary, "Resistance / retest", blue, false)
                if (detection.pattern.name.contains("SUPPORT") || detection.direction == ChartPatternEngine.Direction.BULLISH)
                    rawLevels += Level(detection.lowerBoundary, "Support / retest", amber, false)
                detection.neckline?.let { rawLevels += Level(it, "Trigger level", violet, true) }
            }
        }

        // Include the independent live quote in the scale. Otherwise a sharp
        // move away from the historical candle range can push its price tag
        // outside the chart and make the current-price/neckline gap look hidden.
        val ema20 = emaSeries(20)
        val ema50 = emaSeries(50)
        val ema100 = emaSeries(100)
        val ema200 = emaSeries(200)
        val visibleEmaPrices = buildList {
            if (showEma20) addAll((firstIndex..windowEnd).mapNotNull { ema20.getOrNull(it) })
            if (showEma50) addAll((firstIndex..windowEnd).mapNotNull { ema50.getOrNull(it) })
            if (showEma100) addAll((firstIndex..windowEnd).mapNotNull { ema100.getOrNull(it) })
            if (showEma200) addAll((firstIndex..windowEnd).mapNotNull { ema200.getOrNull(it) })
        }
        val minPrice = min(livePrice, min(visible.minOf { it.low }, min(rawLevels.minOfOrNull { it.price } ?: visible.minOf { it.low }, visibleEmaPrices.minOrNull() ?: visible.minOf { it.low })))
        val maxPrice = max(livePrice, max(visible.maxOf { it.high }, max(rawLevels.maxOfOrNull { it.price } ?: visible.maxOf { it.high }, visibleEmaPrices.maxOrNull() ?: visible.maxOf { it.high })))
        val pad = max((maxPrice - minPrice) * 0.08, detection.atr * 0.45)
        val lo = minPrice - pad
        val hi = maxPrice + pad
        val span = (hi - lo).takeIf { it > 0.0 } ?: return
        fun y(price: Double) = bottom - ((price - lo) / span).toFloat() * (bottom - top)
        val step = (right - left) / visible.size
        val bodyWidth = (step * 0.62f).coerceAtLeast(2f * d)
        fun x(index: Int) = left + (index - firstIndex + 0.5f) * step

        // Clean header: pattern name and one concise interpretation line.
        paint.color = palette.accentTint
        canvas.drawRoundRect(RectF(left, 9f*d, right, 55f*d), 9f*d, 9f*d, paint)
        // Fit both header lines to the actual plot width. Fixed character
        // truncation is unreliable because pattern names use different glyph widths.
        fun fitHeaderText(value: String, maxWidth: Float): String {
            if (labelPaint.measureText(value) <= maxWidth) return value
            var end = value.length
            while (end > 1 && labelPaint.measureText(value.substring(0, end) + "…") > maxWidth) end--
            return value.substring(0, end) + "…"
        }
        labelPaint.color = ink; labelPaint.textSize = 12f*d; labelPaint.typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
        labelPaint.textAlign = Paint.Align.LEFT
        val headerWidth = (right - left - 18f*d).coerceAtLeast(1f*d)
        canvas.save()
        canvas.clipRect(left + 7f*d, 7f*d, right - 5f*d, 54f*d)
        canvas.drawText(fitHeaderText(patternName.uppercase(), headerWidth), left + 9f*d, 27f*d, labelPaint)
        labelPaint.color = muted; labelPaint.textSize = 9f*d; labelPaint.typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL)
        canvas.drawText(fitHeaderText(subtitle, headerWidth), left + 9f*d, 43f*d, labelPaint)
        canvas.restore()

        // Independent EMA visibility chips. Tap each chip to toggle only that line.
        val emaChipTop = 61f*d
        val emaChipBottom = 84f*d
        val chipGap = 5f*d
        val chipWidth = (right-left-3f*chipGap)/4f
        val emaChipItems = listOf(
            Triple("EMA 20", Color.rgb(190,75,245), showEma20 to ema20.lastOrNull()),
            Triple("EMA 50", Color.rgb(35,145,245), showEma50 to ema50.lastOrNull()),
            Triple("EMA 100", Color.rgb(255,150,35), showEma100 to ema100.lastOrNull()),
            Triple("EMA 200", Color.rgb(40,190,145), showEma200 to ema200.lastOrNull())
        )
        emaChipItems.forEachIndexed { index, item ->
            val chipLeft = left + index*(chipWidth+chipGap)
            val rect = RectF(chipLeft,emaChipTop,chipLeft+chipWidth,emaChipBottom)
            val enabled = item.third.first
            val latestValue = item.third.second
            paint.color = if(enabled) mixColor(item.second,palette.card,0.78f) else palette.background
            paint.style = Paint.Style.FILL
            canvas.drawRoundRect(rect,6f*d,6f*d,paint)
            paint.color = if(enabled) item.second else palette.divider
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 1.1f*d
            canvas.drawRoundRect(rect,6f*d,6f*d,paint)
            paint.style = Paint.Style.FILL
            labelPaint.color = if(enabled) item.second else muted
            labelPaint.textSize = 7.2f*d
            labelPaint.typeface = android.graphics.Typeface.create("sans-serif-medium",android.graphics.Typeface.BOLD)
            labelPaint.textAlign = Paint.Align.CENTER
            val valueText = latestValue?.let { String.format(Locale.US,"%.2f",it) } ?: "—"
            val chipText = (if(enabled) "✓ " else "○ ")+item.first+"  "+valueText
            canvas.drawText(chipText,rect.centerX(),rect.centerY()+3f*d,labelPaint)
        }

        paint.color = palette.card
        canvas.drawRoundRect(RectF(left,top-5f*d,right,height-43f*d),7f*d,7f*d,paint)
        paint.color = palette.background
        canvas.drawRoundRect(RectF(right+5f*d,top-5f*d,width-3f*d,height-43f*d),6f*d,6f*d,paint)
        // Price grid.
        paint.color = grid; paint.strokeWidth = 1f*d; paint.pathEffect = null
        labelPaint.color = muted; labelPaint.textSize = 9f*d; labelPaint.textAlign = Paint.Align.RIGHT
        for (i in 0..4) {
            val yy = top + (bottom-top)*i/4f
            canvas.drawLine(left, yy, right, yy, paint)
            val price = hi - span*i/4.0
            canvas.drawText(String.format(java.util.Locale.US, "%.2f", price), width-5f*d, yy-3f*d, labelPaint)
        }

        // No opaque formation box: candles and fitted pattern geometry remain unobstructed.
        // Candles.
        visible.forEachIndexed { i, c ->
            val cx = left + (i + 0.5f)*step
            val up = c.close >= c.open
            paint.color = if (up) green else red
            paint.strokeWidth = 1.25f*d
            canvas.drawLine(cx, y(c.high), cx, y(c.low), paint)
            val rect = RectF(cx-bodyWidth/2f, y(max(c.open,c.close)), cx+bodyWidth/2f, y(min(c.open,c.close)))
            if (rect.height() < 1.8f*d) rect.bottom = rect.top + 1.8f*d
            canvas.drawRoundRect(rect, 0.8f*d, 0.8f*d, paint)
        }

        // EMA overlays are calculated from this chart's own timeframe candles.
        // Updating the active candle's close recalculates the provisional EMA values.
        fun drawEma(values: List<Double>, color: Int) {
            if (values.isEmpty()) return
            val path = Path()
            var started = false
            for (index in firstIndex..windowEnd) {
                val value = values.getOrNull(index) ?: continue
                if (!value.isFinite() || value <= 0.0) continue
                if (!started) { path.moveTo(x(index), y(value)); started = true }
                else path.lineTo(x(index), y(value))
            }
            if (started) {
                paint.color = color
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2.1f*d
                paint.strokeCap = Paint.Cap.ROUND
                paint.strokeJoin = Paint.Join.ROUND
                paint.pathEffect = null
                canvas.drawPath(path, paint)
                paint.style = Paint.Style.FILL
            }
        }
        if (showEma20) drawEma(ema20, Color.rgb(190,75,245))
        if (showEma50) drawEma(ema50, Color.rgb(35,145,245))
        if (showEma100) drawEma(ema100, Color.rgb(255,150,35))
        if (showEma200) drawEma(ema200, Color.rgb(40,190,145))

        // Current completed close is highlighted independently from the pattern trigger.
        val lastCandle = visible.last()
        val lastY = y(livePrice)
        paint.color = if (livePrice >= lastCandle.open) green else red
        paint.strokeWidth = 1f*d
        paint.pathEffect = android.graphics.DashPathEffect(floatArrayOf(4f*d,3f*d),0f)
        canvas.drawLine(left,lastY,right,lastY,paint)
        paint.pathEffect = null
        val lastPriceText = String.format(Locale.getDefault(),"%.2f",livePrice)
        labelPaint.textSize = 8f*d
        labelPaint.typeface = android.graphics.Typeface.create("sans-serif",android.graphics.Typeface.BOLD)
        val tagRect = RectF(right+4f*d,lastY-8f*d,width-2f*d,lastY+8f*d)
        paint.color = if (lastCandle.close >= lastCandle.open) green else red
        canvas.drawRoundRect(tagRect,4f*d,4f*d,paint)
        labelPaint.color = Color.WHITE
        labelPaint.textAlign = Paint.Align.CENTER
        canvas.drawText(lastPriceText,tagRect.centerX(),tagRect.centerY()+3f*d,labelPaint)

        // Formation geometry: use chronological swing sequence, not arbitrary envelope corners.
        fun drawSwings(points: List<ChartPatternEngine.SwingPoint>, color: Int, names: List<String> = emptyList(), connect: Boolean = true) {
            // Keep only pivots belonging to the visible window. Resolve each
            // marker from its source candle's actual wick so the marker cannot
            // drift when a detector point was calculated on a different series.
            val pts = points.distinctBy { it.index to it.isHigh }
                .filter { it.index in firstIndex..windowEnd && it.index in candles.indices }
                .sortedBy { it.index }
                .map { point ->
                    val source = candles[point.index]
                    point.copy(price = if (point.isHigh) source.high else source.low)
                }
            if (pts.isEmpty()) return
            if (connect && pts.size >= 2) {
                val path = Path()
                path.moveTo(x(pts.first().index), y(pts.first().price))
                pts.drop(1).forEach { path.lineTo(x(it.index), y(it.price)) }
                paint.color = color; paint.style = Paint.Style.STROKE; paint.strokeWidth = 2.4f*d
                paint.strokeJoin = Paint.Join.ROUND; paint.strokeCap = Paint.Cap.ROUND; paint.pathEffect = null
                canvas.drawPath(path, paint); paint.style = Paint.Style.FILL
            }
            // Markers stay anchored to the exact swing; labels use compact callout
            // chips with collision avoidance so nearby pivots never print on top
            // of each other or disappear beyond the plot edges.
            val occupied = mutableListOf<RectF>()
            pts.forEachIndexed { idx, p ->
                val px=x(p.index); val py=y(p.price)
                paint.color=color
                canvas.drawCircle(px,py,4.0f*d,paint)
                paint.color=Color.WHITE
                canvas.drawCircle(px,py,1.45f*d,paint)
                // Pivot labels are deliberately suppressed on the plot. The marker and
                // pattern-specific legend identify structure without covering candles.
                val tag = ""
                if (tag.isNotEmpty()) {
                    labelPaint.textSize=8.5f*d
                    labelPaint.typeface=android.graphics.Typeface.create("sans-serif",android.graphics.Typeface.BOLD)
                    val textWidth=labelPaint.measureText(tag)
                    val chipWidth=textWidth+10f*d
                    val chipHeight=17f*d
                    val xLeft=(px-chipWidth/2f).coerceIn(left+2f*d,right-chipWidth-2f*d)
                    val preferred=if(p.isHigh) py-19f*d else py+7f*d
                    val candidates=listOf(preferred,py+if(p.isHigh)7f*d else -19f*d,
                        preferred-19f*d,preferred+19f*d,preferred-34f*d,preferred+34f*d)
                    var topY=candidates.map { it.coerceIn(top+2f*d,bottom-chipHeight-2f*d) }
                        .firstOrNull { candidate ->
                            val rect=RectF(xLeft,candidate,xLeft+chipWidth,candidate+chipHeight)
                            occupied.none { RectF.intersects(it,rect) }
                        } ?: preferred.coerceIn(top+2f*d,bottom-chipHeight-2f*d)
                    val chip=RectF(xLeft,topY,xLeft+chipWidth,topY+chipHeight)
                    occupied+=chip
                    val anchorY=if(topY+chipHeight/2f<py) chip.bottom else chip.top
                    paint.color=color
                    paint.strokeWidth=1f*d
                    canvas.drawLine(px,py,px,anchorY,paint)
                    paint.color=palette.card
                    canvas.drawRoundRect(chip,5f*d,5f*d,paint)
                    labelPaint.color=color
                    labelPaint.textAlign=Paint.Align.CENTER
                    canvas.drawText(tag,chip.centerX(),chip.centerY()+3f*d,labelPaint)
                }
            }
        }


        fun drawRegression(points: List<ChartPatternEngine.SwingPoint>, color: Int) {
            // Fit only the visible source wicks; never extrapolate a boundary
            // from pivots outside the current viewport.
            val pts = points.distinctBy { it.index to it.isHigh }
                .filter { it.index in firstIndex..windowEnd && it.index in candles.indices }
                .map { point ->
                    val source = candles[point.index]
                    point.copy(price = if (point.isHigh) source.high else source.low)
                }
            if (pts.size < 2) return
            val meanX = pts.map { it.index.toDouble() }.average()
            val meanY = pts.map { it.price }.average()
            val denom = pts.sumOf { (it.index - meanX) * (it.index - meanX) }
            if (denom <= 0.0) return
            val slope = pts.sumOf { (it.index - meanX) * (it.price - meanY) } / denom
            val intercept = meanY - slope * meanX
            val start = pts.minOf { it.index }
            val end = pts.maxOf { it.index }
            paint.color = color
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2.2f*d
            paint.strokeCap = Paint.Cap.ROUND
            canvas.drawLine(x(start), y(intercept + slope * start), x(end), y(intercept + slope * end), paint)
            paint.style = Paint.Style.FILL
        }
        fun drawWedgeBoundary(points: List<ChartPatternEngine.SwingPoint>, color: Int, upper: Boolean) {
            // Use the same least-squares swing fit as ChartPatternEngine; do not
            // create a second, shifted envelope geometry in the renderer.
            val pts = points.distinctBy { it.index }
                .filter { it.index in detection.startIndex..detection.endIndex && it.index in candles.indices }
                .sortedBy { it.index }
            if (pts.size < 3) return
            val meanX = pts.map { it.index.toDouble() }.average()
            val meanY = pts.map { it.price }.average()
            val denominator = pts.sumOf { (it.index - meanX) * (it.index - meanX) }
            if (denominator <= 0.0) return
            val slope = pts.sumOf { (it.index - meanX) * (it.price - meanY) } / denominator
            val intercept = meanY - slope * meanX
            val start = maxOf(firstIndex, detection.startIndex)
            val end = minOf(windowEnd, candles.lastIndex)
            if (end <= start) return
            paint.color = color
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2.8f*d
            paint.strokeCap = Paint.Cap.ROUND
            paint.pathEffect = null
            canvas.drawLine(x(start), y(intercept + slope * start), x(end), y(intercept + slope * end), paint)
            paint.style = Paint.Style.FILL
            drawSwings(pts, color, connect=false)
        }

        // Every overlay is derived from the exact pivots accepted by the detector.
        // Do not substitute unrelated recent chart swings: that can make the
        // displayed wedge/triangle disagree with the detected formation.
        fun drawFormation() {
            val endIdx = candles.indexOfFirst { it.timestamp == detection.endTimestamp }
            if (endIdx < 0) return
            val startIdx = candles.indexOfFirst { it.timestamp >= detection.startTimestamp }
            if (startIdx < 0 || startIdx > endIdx) return
            val shift = endIdx - detection.endIndex
            fun up(i: Int) = y(detection.upperBoundary + detection.upperSlope * (i - endIdx))
            fun low(i: Int) = y(detection.lowerBoundary + detection.lowerSlope * (i - endIdx))
            fun segment(a: Int, b: Int, upper: Boolean, dashed: Boolean) {
                paint.color = if (upper) blue else amber
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2.6f * d
                paint.pathEffect = if (dashed) android.graphics.DashPathEffect(floatArrayOf(7f * d, 4f * d), 0f) else null
                canvas.drawPath(Path().apply {
                    moveTo(x(a), if (upper) up(a) else low(a))
                    lineTo(x(b), if (upper) up(b) else low(b))
                }, paint)
                paint.pathEffect = null
                paint.style = Paint.Style.FILL
            }
            canvas.save()
            canvas.clipRect(left, top, right, bottom)
            val area = Path().apply {
                moveTo(x(startIdx), up(startIdx))
                lineTo(x(endIdx), up(endIdx))
                lineTo(x(endIdx), low(endIdx))
                lineTo(x(startIdx), low(startIdx))
                close()
            }
            paint.color = Color.argb(30, Color.red(blue), Color.green(blue), Color.blue(blue))
            canvas.drawPath(area, paint)
            for (upper in listOf(true, false)) {
                segment(startIdx, endIdx, upper, false)
                segment(endIdx, candles.lastIndex, upper, true)
            }
            canvas.restore()
            val moved = detection.swingPoints.map { it.copy(index = it.index + shift) }
            drawSwings(moved.filter { it.isHigh }, blue, connect = false)
            drawSwings(moved.filter { !it.isHigh }, amber, connect = false)
        }

        val patternHighs = detection.swingPoints.filter { it.isHigh }.sortedBy { it.index }
        val patternLows = detection.swingPoints.filter { !it.isHigh }.sortedBy { it.index }

        when (detection.pattern) {
            // Reversal formations use only their defining ordered pivots, not every auxiliary swing.
            ChartPatternEngine.PatternType.DOUBLE_TOP -> {
                val p = detection.swingPoints.sortedBy { it.index }.takeLast(3)
                drawSwings(p.filter { it.isHigh }, blue, connect=false)
                drawSwings(p.filter { !it.isHigh }, amber, connect=false)
                p.filter { it.isHigh }.takeLast(2).takeIf { it.size == 2 }?.let { drawRegression(it, blue) }
            }
            ChartPatternEngine.PatternType.CUP_AND_HANDLE,
            ChartPatternEngine.PatternType.INVERSE_CUP_AND_HANDLE -> {
                val p=detection.swingPoints.sortedBy{it.index}.takeLast(3)
                if(p.size==3) {
                    val left=p[0]; val base=p[1]; val right=p[2]
                    val curve=Path()
                    curve.moveTo(x(left.index),y(candles[left.index].let{if(left.isHigh)it.high else it.low}))
                    val basePrice=candles[base.index].let{if(base.isHigh)it.high else it.low}
                    val rightPrice=candles[right.index].let{if(right.isHigh)it.high else it.low}
                    val leftPrice=candles[left.index].let{if(left.isHigh)it.high else it.low}
                    curve.cubicTo(
                        x(left.index+(base.index-left.index)/4),y(basePrice),
                        x(base.index-(base.index-left.index)/4),y(basePrice),
                        x(base.index),y(basePrice)
                    )
                    curve.cubicTo(
                        x(base.index+(right.index-base.index)/4),y(basePrice),
                        x(right.index-(right.index-base.index)/4),y(basePrice),
                        x(right.index),y(rightPrice)
                    )
                    paint.color=if(detection.pattern==ChartPatternEngine.PatternType.CUP_AND_HANDLE)blue else amber
                    paint.style=Paint.Style.STROKE; paint.strokeWidth=3.0f*d
                    paint.strokeCap=Paint.Cap.ROUND; paint.strokeJoin=Paint.Join.ROUND
                    canvas.drawPath(curve,paint); paint.style=Paint.Style.FILL
                    drawSwings(p,if(detection.pattern==ChartPatternEngine.PatternType.CUP_AND_HANDLE)blue else amber,connect=false)
                    // Plot the actual handle pullback after the right rim separately.
                    val handleBars=candles.subList((right.index+1).coerceAtMost(candles.lastIndex), (detection.endIndex+1).coerceAtMost(candles.size))
                    if(handleBars.isNotEmpty()) {
                        val handleExtreme=if(detection.pattern==ChartPatternEngine.PatternType.CUP_AND_HANDLE)
                            handleBars.indices.minByOrNull{handleBars[it].low} else handleBars.indices.maxByOrNull{handleBars[it].high}
                        if(handleExtreme!=null) {
                            val hi=right.index+1+handleExtreme
                            val hp=if(detection.pattern==ChartPatternEngine.PatternType.CUP_AND_HANDLE)handleBars[handleExtreme].low else handleBars[handleExtreme].high
                            paint.color=amber; paint.style=Paint.Style.STROKE; paint.strokeWidth=2.4f*d
                            val handlePath=Path(); handlePath.moveTo(x(right.index),y(rightPrice))
                            handlePath.quadTo(x((right.index+hi)/2),y(hp),x(hi),y(hp))
                            canvas.drawPath(handlePath,paint); paint.style=Paint.Style.FILL
                        }
                    }
                }
            }
            ChartPatternEngine.PatternType.DOUBLE_BOTTOM -> {
                val p = detection.swingPoints.sortedBy { it.index }.takeLast(3)
                drawSwings(p.filter { it.isHigh }, blue, connect=false)
                drawSwings(p.filter { !it.isHigh }, amber, connect=false)
                p.filter { !it.isHigh }.takeLast(2).takeIf { it.size == 2 }?.let { drawRegression(it, amber) }
            }
            ChartPatternEngine.PatternType.HEAD_AND_SHOULDERS,
            ChartPatternEngine.PatternType.INVERSE_HEAD_AND_SHOULDERS -> {
                val p = detection.swingPoints.sortedBy { it.index }.takeLast(5)
                val isTop = detection.pattern == ChartPatternEngine.PatternType.HEAD_AND_SHOULDERS
                drawSwings(p, if (isTop) blue else amber)
                // The neckline is the line through the two reaction pivots,
                // not a horizontal line through their average. Draw it from
                // the exact source wicks so the chart matches the formation.
                if (p.size == 5) {
                    val firstNeck = p[1]
                    val secondNeck = p[3]
                    if (firstNeck.isHigh != secondNeck.isHigh && secondNeck.index > firstNeck.index) {
                        val firstSource = candles[firstNeck.index]
                        val secondSource = candles[secondNeck.index]
                        val firstPrice = if (isTop) firstSource.low else firstSource.high
                        val secondPrice = if (isTop) secondSource.low else secondSource.high
                        val slope = (secondPrice - firstPrice) / (secondNeck.index - firstNeck.index).toDouble()
                        val start = max(firstIndex, firstNeck.index)
                        val end = windowEnd
                        if (end > start) {
                            paint.color = violet
                            paint.style = Paint.Style.STROKE
                            paint.strokeWidth = 2.6f*d
                            paint.pathEffect = android.graphics.DashPathEffect(floatArrayOf(7f*d,4f*d),0f)
                            canvas.drawLine(x(start), y(firstPrice + slope * (start - firstNeck.index)),
                                x(end), y(firstPrice + slope * (end - firstNeck.index)), paint)
                            paint.pathEffect = null
                            paint.style = Paint.Style.FILL
                        }
                    }
                }
            }
            ChartPatternEngine.PatternType.DESCENDING_TRIANGLE,
            ChartPatternEngine.PatternType.ASCENDING_TRIANGLE,
            ChartPatternEngine.PatternType.SYMMETRICAL_TRIANGLE,
            ChartPatternEngine.PatternType.RECTANGLE -> drawFormation()
            ChartPatternEngine.PatternType.BULLISH_SUPPORT_RETEST,
            ChartPatternEngine.PatternType.BEARISH_RESISTANCE_RETEST,
            ChartPatternEngine.PatternType.BULLISH_BREAKOUT_RETEST,
            ChartPatternEngine.PatternType.BEARISH_BREAKDOWN_RETEST,
            ChartPatternEngine.PatternType.BULLISH_TRENDLINE_RETEST,
            ChartPatternEngine.PatternType.BEARISH_TRENDLINE_RETEST,
            ChartPatternEngine.PatternType.BULLISH_TRENDLINE_REVERSAL,
            ChartPatternEngine.PatternType.BEARISH_TRENDLINE_REVERSAL -> {
                // Retests show the tested pivot sequence as markers; never connect
                // unrelated highs/lows into a misleading zig-zag.
                drawSwings(detection.swingPoints.sortedBy { it.index }.takeLast(4),
                    if (detection.direction == ChartPatternEngine.Direction.BEARISH) red else green,
                    connect=false)
            }
            ChartPatternEngine.PatternType.BROADENING_TOP,
            ChartPatternEngine.PatternType.BROADENING_BOTTOM,
            ChartPatternEngine.PatternType.RISING_WEDGE,
            ChartPatternEngine.PatternType.FALLING_WEDGE,
            ChartPatternEngine.PatternType.RISING_CHANNEL,
            ChartPatternEngine.PatternType.FALLING_CHANNEL,
            ChartPatternEngine.PatternType.BULLISH_FLAG,
            ChartPatternEngine.PatternType.BEARISH_FLAG,
            ChartPatternEngine.PatternType.BULLISH_PENNANT,
            ChartPatternEngine.PatternType.BEARISH_PENNANT -> {
                // Boundary fits below carry the geometry; avoid a second zig-zag
                // that competes visually with the actual channel/wedge structure.
                drawFormation()
            }
            else -> {
                val ordered = detection.swingPoints.sortedBy { it.index }
                drawSwings(ordered, if (detection.direction == ChartPatternEngine.Direction.BEARISH) red else blue)
            }
        }

        // Fit straight boundaries through confirmed highs/lows for converging
        // formations and channels. This is more legible than joining every
        // pivot into a zig-zag that can be mistaken for the pattern boundary.

        when (detection.pattern) {
            ChartPatternEngine.PatternType.BULLISH_TRENDLINE_RETEST,
            ChartPatternEngine.PatternType.BULLISH_TRENDLINE_REVERSAL ->
                drawRegression(patternLows.takeLast(4).ifEmpty { patternHighs.takeLast(4) }, blue)
            ChartPatternEngine.PatternType.BEARISH_TRENDLINE_RETEST,
            ChartPatternEngine.PatternType.BEARISH_TRENDLINE_REVERSAL ->
                drawRegression(patternHighs.takeLast(4).ifEmpty { patternLows.takeLast(4) }, blue)

            ChartPatternEngine.PatternType.RISING_WEDGE,
            ChartPatternEngine.PatternType.FALLING_WEDGE,
            ChartPatternEngine.PatternType.BROADENING_TOP,
            ChartPatternEngine.PatternType.BROADENING_BOTTOM -> {
                drawWedgeBoundary(patternHighs, blue, upper=true)
                drawWedgeBoundary(patternLows, amber, upper=false)
            }
            ChartPatternEngine.PatternType.RISING_CHANNEL,
            ChartPatternEngine.PatternType.FALLING_CHANNEL,
            ChartPatternEngine.PatternType.BULLISH_FLAG,
            ChartPatternEngine.PatternType.BEARISH_FLAG,
            ChartPatternEngine.PatternType.BULLISH_PENNANT,
            ChartPatternEngine.PatternType.BEARISH_PENNANT -> {
                drawRegression(patternHighs.takeLast(4), blue)
                drawRegression(patternLows.takeLast(4), amber)
            }
            else -> Unit
        }

        // Draw the H&S neckline through its two actual internal pivots and project it.
        val isHs = detection.pattern == ChartPatternEngine.PatternType.HEAD_AND_SHOULDERS ||
            detection.pattern == ChartPatternEngine.PatternType.INVERSE_HEAD_AND_SHOULDERS
        val anchors = if (isHs && detection.swingPoints.size >= 5)
            detection.swingPoints.sortedBy { it.index }.let { listOf(it[1], it[3]) } else emptyList()
        var displayedNeckline = detection.neckline
        if (anchors.size == 2) {
            val a = anchors[0]
            val b = anchors[1]
            val slope = (b.price-a.price)/(b.index-a.index).toDouble()
            val projected = b.price+slope*(candles.lastIndex-b.index).coerceAtLeast(0)
            displayedNeckline = projected.takeIf { it.isFinite() && it > 0.0 } ?: detection.neckline
            val path = Path().apply {
                moveTo(x(a.index),y(a.price))
                lineTo(x(b.index),y(b.price))
                lineTo(x(candles.lastIndex),y(displayedNeckline ?: b.price))
            }
            paint.color = violet
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2.4f*d
            paint.pathEffect = android.graphics.DashPathEffect(floatArrayOf(7f*d,4f*d),0f)
            canvas.drawPath(path,paint)
            paint.pathEffect = null
            paint.style = Paint.Style.FILL
            listOf(a,b).forEach { canvas.drawCircle(x(it.index),y(it.price),3.5f*d,paint) }
        }
        displayedNeckline?.let { trigger ->
            val band = max(detection.atr * 0.16, trigger * 0.0008)
            val bandTop = y(trigger + band)
            val bandBottom = y(trigger - band)
            paint.color = Color.argb(if(darkMode)42 else 32, Color.red(palette.accentTint), Color.green(palette.accentTint), Color.blue(palette.accentTint))
            canvas.drawRect(left, bandTop, right, bandBottom, paint)
        }

        // Draw structural levels without inline labels. Their meaning is
        // explained once in the legend below; this keeps price action readable
        // when neckline, trigger and live-price levels are close together.
        rawLevels.forEach { level ->
            val yy=y(level.price)
            paint.color=level.color
            paint.strokeWidth=if(level.solid)2.2f*d else 1.7f*d
            paint.pathEffect=if(level.solid)null else android.graphics.DashPathEffect(floatArrayOf(7f*d,4f*d),0f)
            canvas.drawLine(left,yy,right,yy,paint)
            paint.pathEffect=null
        }
        // Show the exact neckline value in the right-hand price rail as well
        // as its horizontal chart line, so users can read the trigger precisely.
        displayedNeckline?.takeIf { it.isFinite() && it > 0.0 }?.let { neckline ->
            val rawY = y(neckline)
            val chipHeight = 17f*d
            val minY = top + chipHeight/2f
            val maxY = bottom - chipHeight/2f
            var chipCenterY = rawY.coerceIn(minY, maxY)
            if (kotlin.math.abs(chipCenterY - lastY) < 19f*d) {
                val above = (lastY - 19f*d).coerceAtLeast(minY)
                val below = (lastY + 19f*d).coerceAtMost(maxY)
                chipCenterY = if (kotlin.math.abs(above - rawY) <= kotlin.math.abs(below - rawY)) above else below
            }
            val chip = RectF(right + 4f*d, chipCenterY-chipHeight/2f, width-2f*d, chipCenterY+chipHeight/2f)
            // When the live-price and neckline tags are close, the neckline
            // label is stacked for legibility. A short leader connects that
            // displaced label back to the exact horizontal neckline level.
            if (kotlin.math.abs(chipCenterY - rawY) > 1f*d) {
                paint.color = violet
                paint.strokeWidth = 1.2f*d
                paint.pathEffect = android.graphics.DashPathEffect(floatArrayOf(2f*d,2f*d),0f)
                canvas.drawLine(right, rawY, right + 4f*d, chipCenterY, paint)
                paint.pathEffect = null
                paint.style = Paint.Style.FILL
                canvas.drawCircle(right, rawY, 2.2f*d, paint)
            }
            paint.color = violet
            canvas.drawRoundRect(chip, 4f*d, 4f*d, paint)
            labelPaint.color = Color.WHITE
            labelPaint.textSize = 7.5f*d
            labelPaint.typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
            labelPaint.textAlign = Paint.Align.CENTER
            val priceText = String.format(Locale.getDefault(), "%.2f", neckline)
            canvas.drawText(priceText, chip.centerX(), chip.centerY()+2.7f*d, labelPaint)
        }

        // Dedicated volume pane aligned candle-for-candle with the price chart.
        val volumeTop = bottom + 18f*d
        val volumeBottom = height - 104f*d
        paint.color = grid
        paint.strokeWidth = 1f*d
        canvas.drawLine(left,volumeTop-7f*d,right,volumeTop-7f*d,paint)
        labelPaint.color = muted
        labelPaint.textSize = 7.5f*d
        labelPaint.textAlign = Paint.Align.LEFT
        canvas.drawText("VOLUME",left+2f*d,volumeTop-12f*d,labelPaint)
        val maxVolume = visible.maxOfOrNull { it.volume }?.coerceAtLeast(1.0) ?: 1.0
        visible.forEachIndexed { i,c ->
            if(c.volume<=0.0) return@forEachIndexed
            val cx=left+(i+.5f)*step
            val barH=((c.volume/maxVolume).toFloat()*(volumeBottom-volumeTop)).coerceAtLeast(1f*d)
            paint.color=if(c.close>=c.open) Color.argb(if(darkMode)155 else 170,Color.red(green),Color.green(green),Color.blue(green))
                else Color.argb(if(darkMode)150 else 165,Color.red(red),Color.green(red),Color.blue(red))
            canvas.drawRect(cx-bodyWidth/2f,volumeBottom-barH,cx+bodyWidth/2f,volumeBottom,paint)
        }
        val dateFormat=SimpleDateFormat("dd MMM",Locale.getDefault())
        val tickIndices=listOf(0,visible.size/3,(visible.size*2)/3,visible.lastIndex).distinct()
        labelPaint.color=muted
        labelPaint.textSize=7.5f*d
        labelPaint.textAlign=Paint.Align.CENTER
        tickIndices.forEach { idx ->
            canvas.drawText(dateFormat.format(Date(visible[idx].timestamp)),left+(idx+.5f)*step,height-66f*d,labelPaint)
        }

        // Dedicated legend: each structural colour has one consistent meaning.
        val legendY = height - 39f*d
        fun legendItem(x0: Float, color: Int, label: String): Float {
            paint.color = color
            paint.strokeWidth = 2.5f*d
            canvas.drawLine(x0, legendY-3f*d, x0+13f*d, legendY-3f*d, paint)
            labelPaint.color = muted
            labelPaint.textSize = 7.5f*d
            labelPaint.textAlign = Paint.Align.LEFT
            canvas.drawText(label, x0+17f*d, legendY, labelPaint)
            return x0 + 17f*d + labelPaint.measureText(label) + 12f*d
        }
        var legendX = left
        val legend = when (detection.pattern) {
            ChartPatternEngine.PatternType.BULLISH_TRENDLINE_RETEST -> listOf(blue to "Rising support trendline", green to "Bullish reaction")
            ChartPatternEngine.PatternType.BEARISH_TRENDLINE_RETEST -> listOf(blue to "Falling resistance trendline", red to "Bearish rejection")
            ChartPatternEngine.PatternType.BULLISH_TRENDLINE_REVERSAL -> listOf(blue to "Resistance trendline", green to "Bullish reversal")
            ChartPatternEngine.PatternType.BEARISH_TRENDLINE_REVERSAL -> listOf(blue to "Support trendline", red to "Bearish reversal")
            ChartPatternEngine.PatternType.BULLISH_SUPPORT_RETEST -> listOf(amber to "Support / retest", violet to "Trigger")
            ChartPatternEngine.PatternType.BEARISH_RESISTANCE_RETEST -> listOf(blue to "Resistance / retest", violet to "Trigger")
            ChartPatternEngine.PatternType.BULLISH_BREAKOUT_RETEST -> listOf(blue to "Breakout level", green to "Bullish reaction", violet to "Trigger")
            ChartPatternEngine.PatternType.BEARISH_BREAKDOWN_RETEST -> listOf(blue to "Breakdown level", red to "Bearish rejection", violet to "Trigger")
            ChartPatternEngine.PatternType.DOUBLE_TOP,
            ChartPatternEngine.PatternType.DOUBLE_BOTTOM,
            ChartPatternEngine.PatternType.HEAD_AND_SHOULDERS,
            ChartPatternEngine.PatternType.INVERSE_HEAD_AND_SHOULDERS -> listOf(violet to "Neckline / trigger", blue to "Pattern pivots")
            ChartPatternEngine.PatternType.ASCENDING_TRIANGLE -> listOf(blue to "Flat resistance", amber to "Rising support")
            ChartPatternEngine.PatternType.DESCENDING_TRIANGLE -> listOf(blue to "Falling resistance", amber to "Flat support")
            ChartPatternEngine.PatternType.SYMMETRICAL_TRIANGLE -> listOf(blue to "Lower highs", amber to "Higher lows")
            ChartPatternEngine.PatternType.RISING_WEDGE,
            ChartPatternEngine.PatternType.FALLING_WEDGE -> listOf(blue to "Upper boundary", amber to "Lower boundary")
            ChartPatternEngine.PatternType.RISING_CHANNEL,
            ChartPatternEngine.PatternType.FALLING_CHANNEL,
            ChartPatternEngine.PatternType.BULLISH_FLAG,
            ChartPatternEngine.PatternType.BEARISH_FLAG -> listOf(blue to "Upper boundary", amber to "Lower boundary")
            ChartPatternEngine.PatternType.BULLISH_PENNANT,
            ChartPatternEngine.PatternType.BEARISH_PENNANT -> listOf(blue to "Converging upper", amber to "Converging lower")
            ChartPatternEngine.PatternType.RECTANGLE -> listOf(blue to "Resistance", amber to "Support")
            else -> listOf(blue to "Swing highs", amber to "Swing lows")
        }
        legend.forEach { (color, label) ->
            if (legendX < right - 30f*d) legendX = legendItem(legendX, color, label)
        }
        // Compact status footer and gesture hint.
        labelPaint.textAlign=Paint.Align.LEFT; labelPaint.textSize=8f*d
        labelPaint.color=muted
        val liveStatus = currentStatus()
        // On a completed-candle chart, the persisted/completed detector result
        // is authoritative. Live-price proximity must never downgrade a
        // confirmed BREAKOUT/BREAKDOWN to a READY state (or promote READY).
        val displayedStatus = if (provisionalCandle) liveStatus else completedCandleStatus ?: liveStatus
        val status = ChartPatternEngine.displayStatusLabel(
            displayedStatus, detection.direction, detection.upperDistanceAtr, detection.lowerDistanceAtr
        )
        val lifecycleStatus = if (provisionalCandle && liveStatus == ChartPatternEngine.Status.BREAKOUT) "INTRABAR BREAKOUT · UNCONFIRMED"
            else if (provisionalCandle && liveStatus == ChartPatternEngine.Status.BREAKDOWN) "INTRABAR BREAKDOWN · UNCONFIRMED"
            else status
        val completedSuffix = if (provisionalCandle) " · COMPLETED: " + (completedCandleStatus?.let {
            when (it) {
                ChartPatternEngine.Status.BREAKOUT -> "BREAKOUT"
                ChartPatternEngine.Status.BREAKDOWN -> "BREAKDOWN"
                ChartPatternEngine.Status.FAILED_BREAKOUT -> "FAILED BREAKOUT"
                ChartPatternEngine.Status.FAILED_BREAKDOWN -> "FAILED BREAKDOWN"
                ChartPatternEngine.Status.INVALIDATED -> "NEGATED"
                ChartPatternEngine.Status.READY_TO_BREAK_OUT -> "READY UP"
                ChartPatternEngine.Status.READY_TO_BREAK_DOWN -> "READY DOWN"
                ChartPatternEngine.Status.DETECTED -> "DETECTED"
            }
        } ?: "NO MATCH") else ""
        val footer = "${visible.size}/${candles.size} CANDLES · ${lifecycleStatus}${completedSuffix} · PINCH / DRAG / DOUBLE-TAP RESET"
        labelPaint.textSize = 6.8f*d
        labelPaint.typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        val footerMax = (width-left-12f*d).coerceAtLeast(1f)
        val statusLine = "${visible.size}/${candles.size} CANDLES · ${lifecycleStatus}${completedSuffix}"
        val footerLine = if (labelPaint.measureText(footer) <= footerMax) footer
            else if (labelPaint.measureText(statusLine) <= footerMax) statusLine
            else "${status}"
        // Keep the complete footer inside a dedicated bottom safe zone; clip
        // all text to the card so narrow devices cannot paint beyond its edge.
        canvas.save()
        canvas.clipRect(left, height-27f*d, width-5f*d, height-3f*d)
        canvas.drawText(footerLine, left, height-10f*d, labelPaint)
        canvas.restore()
    }
}
