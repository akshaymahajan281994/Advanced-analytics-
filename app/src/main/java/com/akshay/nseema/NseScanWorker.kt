package com.akshay.nseema

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.util.Base64
import androidx.work.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlin.math.max

object TokenVault {
    private const val ALIAS = "nse_ema_upstox_token"
    private fun key(): SecretKey {
        val ks = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = ks.getKey(ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
        return gen.generateKey()
    }
    fun save(context: Context, token: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val encrypted = cipher.doFinal(token.toByteArray(Charsets.UTF_8))
        val packed = cipher.iv + encrypted
        context.getSharedPreferences("ema_preferences", Context.MODE_PRIVATE).edit()
            .putString("upstox_token_enc", Base64.encodeToString(packed, Base64.NO_WRAP)).apply()
    }
    fun read(context: Context): String? = try {
        val packed = Base64.decode(context.getSharedPreferences("ema_preferences", Context.MODE_PRIVATE)
            .getString("upstox_token_enc", null), Base64.NO_WRAP)
        val iv = packed.copyOfRange(0, 12)
        val data = packed.copyOfRange(12, packed.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        String(cipher.doFinal(data), Charsets.UTF_8)
    } catch (_: Exception) { null }
}

/**
 * Keeps one NSE cash instrument per trading symbol. If the exchange master
 * contains both EQ and BE series, prefer EQ to prevent duplicate scans.
 */
internal fun deduplicateNseIndexInstruments(all: JSONArray): JSONArray {
    val allowed = setOf(
        "NIFTY50", "NIFTYBANK", "NIFTYFINANCIALSERVICES", "NIFTYINDIAFPI150",
        "NIFTYMIDCAPSELECT", "NIFTYMIDSELECT", "NIFTYNEXT50"
    )
    fun normalize(value: String): String = value.uppercase().filter { it.isLetterOrDigit() }
    val byKey = linkedMapOf<String, JSONObject>()
    for (i in 0 until all.length()) {
        val item = all.optJSONObject(i) ?: continue
        if (item.optString("segment") != "NSE_INDEX" || item.optString("instrument_type") != "INDEX") continue
        val key = item.optString("instrument_key").trim()
        if (key.isBlank()) continue
        val candidates = listOf(
            item.optString("trading_symbol"), item.optString("short_name"),
            item.optString("name"), key.substringAfter("|", "")
        ).map(::normalize)
        if (candidates.none { it in allowed }) continue
        byKey[key] = item
    }
    return JSONArray().apply { byKey.values.forEach { put(it) } }
}

/**
 * Reject exchange-traded funds from company-equity universes. Upstox can expose
 * ETF units in the NSE cash segment, so segment/type checks alone are not enough.
 * Use descriptive instrument-master fields and common ETF naming conventions;
 * do not reject ordinary operating companies merely because their names contain
 * the letters "ETF".
 */
internal fun isNseEtfInstrument(item: JSONObject): Boolean {
    val type = item.optString("instrument_type").trim().uppercase()
    if (type == "ETF") return true
    val symbol = item.optString("trading_symbol").trim().uppercase()
    val name = listOf(item.optString("name"), item.optString("short_name"))
        .joinToString(" ").uppercase()
    val description = listOf(name, item.optString("instrument_type").uppercase()).joinToString(" ")
    if (description.contains("EXCHANGE TRADED FUND") ||
        description.contains("EXCHANGE-TRADED FUND") ||
        Regex("\\bETF\\b").containsMatchIn(description)) return true
    // Common Indian ETF unit naming convention (e.g. NIFTYBEES, GOLDBEES).
    if (Regex("^[A-Z0-9]+BEES$").matches(symbol)) return true
    return false
}

internal fun deduplicateNseEquityInstruments(all: JSONArray, wanted: Set<String>?): JSONArray {
    val bySymbol = linkedMapOf<String, JSONObject>()
    val wantedSymbols = wanted?.map { it.trim().uppercase() }?.toSet()
    for (i in 0 until all.length()) {
        val item = all.optJSONObject(i) ?: continue
        val type = item.optString("instrument_type")
        val symbol = item.optString("trading_symbol").trim().uppercase()
        if (item.optString("segment") != "NSE_EQ" || (type != "EQ" && type != "BE") ||
            isNseEtfInstrument(item) || symbol.isBlank() ||
            (wantedSymbols != null && symbol !in wantedSymbols)) continue
        val existing = bySymbol[symbol]
        if (existing == null || (existing.optString("instrument_type") == "BE" && type == "EQ")) {
            bySymbol[symbol] = item
        }
    }
    return JSONArray().apply { bySymbol.values.forEach { put(it) } }
}

class NseScanWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    private val prefs = applicationContext.getSharedPreferences("ema_preferences", Context.MODE_PRIVATE)
    private val client = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS).callTimeout(35, TimeUnit.SECONDS).retryOnConnectionFailure(true).build()
    private fun scanKey(base: String, unit: String, universe: String): String = base + "_" + universe + "_" + unit
    private fun recordLog(message: String) {
        val old = prefs.getString("app_logs", "") ?: ""
        val lines = old.lines().filter { it.isNotBlank() }
        val entry = java.time.LocalDateTime.now().toString() + " · " + message.replace("\n", " ").take(500)
        prefs.edit().putString("app_logs", (lines + entry).takeLast(100).joinToString("\n")).apply()
    }

    override fun doWork(): Result {
        val token = TokenVault.read(applicationContext) ?: run {
            recordLog("EMA scan blocked · Upstox token missing")
            prefs.edit().putString("scan_status_" + (prefs.getString("scan_universe", "NIFTY50") ?: "NIFTY50") + "_days", "Upstox token missing. Reconnect in Settings.").putString("scan_status_" + (prefs.getString("scan_universe", "NIFTY50") ?: "NIFTY50") + "_weeks", "Upstox token missing. Reconnect in Settings.").apply()
            return Result.failure()
        }
        val dailyRefresh = inputData.getBoolean("daily_refresh", false)
        val forceRefresh = inputData.getBoolean("force_refresh", false)
        val dailyQueue = if (dailyRefresh) JSONArray(prefs.getString("daily_refresh_queue", "[]") ?: "[]") else JSONArray()
        if (dailyRefresh && dailyQueue.length() == 0) {
            val universes = listOf("NIFTY50","NIFTY_NEXT50","NIFTY100","NIFTY200","NIFTY500","SECTOR_BANK","MIDCAP50","MIDCAP100","OTHER_MIDCAP","SMALLCAP50","SMALLCAP100","OTHER_SMALLCAP","MIDSMALL400","MID_SELECT","LARGEMID250","MICROCAP250","SECTOR_AUTO","SECTOR_IT","SECTOR_PSUBANK","SECTOR_PRIVATEBANK","SECTOR_FINSERVICE","SECTOR_FINSERV2550","SECTOR_PHARMA","SECTOR_FMCG","SECTOR_METAL","SECTOR_REALTY","SECTOR_MEDIA","SECTOR_ENERGY","SECTOR_INFRA","SECTOR_COMMODITIES","SECTOR_CONSUMPTION","SECTOR_PSE","SECTOR_SERVICES","SECTOR_CONSDURABLES","SECTOR_HEALTHCARE","SECTOR_OILGAS","THEME_MANUFACTURING","THEME_DEFENCE","THEME_MNC","THEME_ALPHALOWVOL","THEME_MOMENTUM","THEME_MULTICAP","THEME_M150QUALITY","THEME_CPSE","THEME_DIGITAL","ALL","FNO_INDICES")
            val units = listOf("days", "weeks", "months")
            universes.forEach { u -> units.forEach { un ->
                if (prefs.getLong(scanKey("scan_completed_at", un, u), 0L) > 0L) dailyQueue.put(JSONObject().put("universe", u).put("unit", un))
            } }
            prefs.edit().putString("daily_refresh_queue", dailyQueue.toString()).apply()
        }
        if (dailyRefresh && dailyQueue.length() == 0) {
            NseScanScheduler.scheduleDaily(applicationContext)
            return Result.success()
        }
        val universe = if (dailyRefresh) dailyQueue.getJSONObject(0).optString("universe") else inputData.getString("universe") ?: (prefs.getString("scan_universe", "NIFTY50") ?: "NIFTY50")
        val unit = if (dailyRefresh) dailyQueue.getJSONObject(0).optString("unit") else inputData.getString("unit") ?: when (prefs.getString("timeframe", "Daily") ?: "Daily") { "Weekly" -> "weeks"; "Monthly" -> "months"; else -> "days" }
        val tf = when (unit) { "weeks" -> "Weekly"; "months" -> "Monthly"; else -> "Daily" }
        if (prefs.getBoolean("auto_market_scan_active", false)) {
            prefs.edit().putString("auto_market_scan_current", universe).apply()
        }
        val today = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"))
        val from = if (unit == "months") "2000-01-01" else today.minusYears(10).toString()
        val to = today.toString()
        prefs.edit().putString(scanKey("scan_status", unit, universe), "Starting " + universeLabel(universe) + " scan · loading instruments…").apply()
        return try {
            val instruments = loadEquities(universe)
            if (instruments.length() == 0) {
                prefs.edit().putString(scanKey("scan_status", unit, universe), "Upstox returned an empty NSE instrument list. Retry the scan.").apply()
                return Result.retry()
            }
            // Persist the full resolved index universe independently of the 200-row
            // EMA batch so Chart Patterns can scan all constituents, not saved EMA rows.
            val universeSnapshot = JSONArray()
            for (n in 0 until instruments.length()) {
                val item = instruments.optJSONObject(n) ?: continue
                universeSnapshot.put(JSONObject()
                    .put("symbol", item.optString("trading_symbol").ifBlank { item.optString("short_name") })
                    .put("instrument_key", item.optString("instrument_key")))
            }
            prefs.edit()
                .putString("universe_instruments_" + universe, universeSnapshot.toString())
                .putString(scanKey("scan_status", unit, universe), "NSE list loaded · " + instruments.length() + " instruments · preparing scan…")
                .apply()
            var offset = prefs.getInt(scanKey("scan_offset", unit, universe), 0)
            if (offset >= instruments.length()) offset = 0
            val end = minOf(offset + 200, instruments.length())
            val output = JSONArray(prefs.getString(scanKey("scan_results", unit, universe), "[]") ?: "[]")
            fun saveUnavailable(symbol: String, key: String, reason: String) {
                val row = JSONObject().put("symbol", symbol).put("instrument_key", key)
                    .put("close", 0.0).put("ema20", 0.0).put("ema50", 0.0).put("ema100", 0.0).put("ema200", 0.0)
                    .put("signal", "Mixed").put("golden", false).put("death", false)
                    .put("volume", 0.0).put("average_volume_20", 0.0).put("relative_volume", 0.0)
                    .put("resistance_20", 0.0).put("support_20", 0.0).put("breakout", false)
                    .put("breakout_confirmed", false).put("breakdown", false).put("breakdown_confirmed", false)
                    .put("candle_count", 0).put("ema20_available", false).put("ema50_available", false)
                    .put("ema100_available", false).put("ema200_available", false).put("data_status", reason)
                val found = (0 until output.length()).firstOrNull { output.optJSONObject(it)?.optString("symbol") == symbol }
                if (found == null) output.put(row) else output.put(found, row)
            }
            val prior = HashMap<String, Pair<Double, Double>>()
            val sharedCacheKey = "shared_scan_results_" + unit
            val sharedCache = JSONObject(prefs.getString(sharedCacheKey, "{}") ?: "{}")
            for (i in 0 until output.length()) {
                val o = output.optJSONObject(i) ?: continue
                prior[o.optString("symbol")] = Pair(o.optDouble("ema50"), o.optDouble("ema200"))
            }
            var transientFailures = 0
            val batchRowsToPropagate = LinkedHashMap<String, JSONObject>()
            for (i in offset until end) {
                if (isStopped) return Result.retry()
                if ((i - offset) % 5 == 0) prefs.edit().putString(scanKey("scan_status", unit, universe), "Scanning NSE equities · " + (i - offset + 1) + " of " + (end - offset) + " in this batch · " + output.length() + " results saved").apply()
                val ins = instruments.getJSONObject(i)
                val symbol = ins.optString("trading_symbol").ifBlank { ins.optString("short_name") }
                val key = ins.optString("instrument_key")
                if (symbol.isBlank() || key.isBlank()) continue
                val cachedRow = sharedCache.optJSONObject(key)
                if (!forceRefresh && cachedRow != null && cachedRow.has("breakdown_confirmed") && cachedRow.optString("cache_date") == today.toString()) {
                    val cachedCopy = JSONObject(cachedRow.toString())
                    val cachedIndex = (0 until output.length()).firstOrNull { output.optJSONObject(it)?.optString("symbol") == symbol }
                    if (cachedIndex == null) output.put(cachedCopy) else output.put(cachedIndex, cachedCopy)
                    batchRowsToPropagate[key] = cachedCopy
                    continue
                }
                try {
                    val encodedKey = java.net.URLEncoder.encode(key, "UTF-8")
                    val url = "https://api.upstox.com/v3/historical-candle/" + encodedKey + "/" + unit + "/1/" + to + "/" + from
                    val request = Request.Builder().url(url).header("Accept", "application/json")
                        .header("Authorization", "Bearer " + token).build()
                    client.newCall(request).execute().use { response ->
                        if (response.code == 429) throw RateLimitException()
                        if (response.code == 401 || response.code == 403) throw AuthException(response.code)
                        if (!response.isSuccessful) throw IllegalStateException("Historical candle HTTP " + response.code + " for " + symbol + (response.body?.string()?.take(180)?.let { " · " + it } ?: ""))
                        val candles = JSONObject(response.body?.string().orEmpty()).optJSONObject("data")?.optJSONArray("candles")
                        if (candles == null || candles.length() == 0) { saveUnavailable(symbol, key, "No historical candles returned"); return@use }
                        val allRows = (0 until candles.length()).mapNotNull { candles.optJSONArray(it) }.sortedBy { it.optString(0) }
                        if (allRows.isEmpty()) { saveUnavailable(symbol, key, "No valid OHLC candles returned"); return@use }
                        // Exclude the still-forming candle for every timeframe. Weekly/monthly
                        // candle timestamps identify the period start, not the current date.
                        val currentPeriod = when (unit) {
                            "weeks" -> today.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY))
                            "months" -> today.withDayOfMonth(1)
                            else -> today
                        }
                        val afterDailyClose = java.time.LocalTime.now(java.time.ZoneId.of("Asia/Kolkata")) >= java.time.LocalTime.of(15, 45)
                        val candleRows = allRows.filter { row ->
                            val d = runCatching { java.time.LocalDate.parse(row.optString(0).take(10)) }.getOrNull()
                            d != null && when (unit) {
                                "weeks" -> d.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY)) < currentPeriod
                                "months" -> d.withDayOfMonth(1) < currentPeriod
                                else -> d < currentPeriod || (d == today && afterDailyClose)
                            }
                        }
                        val technicalCandles = TechnicalIndicators.validCandles(candleRows.mapNotNull { row ->
                            TechnicalIndicators.Candle(
                                row.optString(0), row.optDouble(1, Double.NaN), row.optDouble(2, Double.NaN),
                                row.optDouble(3, Double.NaN), row.optDouble(4, Double.NaN), row.optDouble(5, 0.0)
                            )
                        })
                        val closes = technicalCandles.map { it.close }
                        if (closes.isEmpty()) { saveUnavailable(symbol, key, "No completed candles for this timeframe"); return@use }
                        // Keep every instrument with at least one completed candle. EMA values
                        // are calculated only when that period has enough history; missing EMAs
                        // are stored as 0 and explicitly marked unavailable instead of dropping
                        // the entire stock from weekly/monthly results.
                        if (closes.isEmpty() || candleRows.isEmpty()) return@use
                        val latest = candleRows.last()
                        val latestCandle = technicalCandles.last()
                        val latestVolume = latestCandle.volume
                        val priorVolumes = technicalCandles.dropLast(1).takeLast(20).map { it.volume }
                        val averageVolume20 = if (priorVolumes.isNotEmpty()) priorVolumes.average() else 0.0
                        val relativeVolume = if (averageVolume20 > 0.0) latestVolume / averageVolume20 else 0.0
                        val previous20 = technicalCandles.dropLast(1).takeLast(20)
                        val recentHigh = previous20.maxOfOrNull { it.high } ?: 0.0
                        val recentLow = previous20.minOfOrNull { it.low } ?: 0.0
                        val breakout = previous20.size == 20 && recentHigh > 0 && latestCandle.close > recentHigh
                        val breakdown = previous20.size == 20 && recentLow > 0 && latestCandle.close < recentLow
                        val indicators = TechnicalIndicators.snapshot(technicalCandles)
                        val adr14 = technicalCandles.takeLast(14).takeIf { it.size == 14 }?.map { it.high - it.low }?.average()
                        val adrPct = adr14?.let { if (closes.last() > 0.0) it / closes.last() * 100.0 else null }
                        fun returnPct(lookback: Int): Double? {
                            if (closes.size <= lookback) return null
                            val base = closes[closes.lastIndex - lookback]
                            return if (base > 0.0) (closes.last() / base - 1.0) * 100.0 else null
                        }
                        val return20 = returnPct(20)
                        val return60 = returnPct(60)
                        val candleComplete = true
                        val breakoutConfirmed = breakout && relativeVolume >= 1.5
                        val breakdownConfirmed = breakdown && relativeVolume >= 1.5
                        fun emaAt(values: List<Double>, period: Int): Double =
                            TechnicalIndicators.emaSeries(values, period).lastOrNull() ?: 0.0
                        val e20 = emaAt(closes, 20); val e50 = emaAt(closes, 50); val e100 = emaAt(closes, 100); val e200 = emaAt(closes, 200); val price = closes.last()
                        val previousCloses = closes.dropLast(1)
                        val old50 = emaAt(previousCloses, 50)
                        val old200 = emaAt(previousCloses, 200)
                        val golden = old50 > 0 && e200 > 0 && old50 <= old200 && e50 > e200
                        val death = old50 > 0 && e200 > 0 && old50 >= old200 && e50 < e200
                        val signal = if (e200 > 0 && e50 > 0 && e20 > 0 && price > e20 && e20 > e50 && e50 > e200) "Bullish"
                            else if (e200 > 0 && e50 > 0 && e20 > 0 && price < e20 && e20 < e50 && e50 < e200) "Bearish" else "Mixed"
                        val row = JSONObject().put("symbol", symbol).put("instrument_key", key).put("cache_date", today.toString())
                            .put("close", price).put("ema20", e20).put("ema50", e50).put("ema100", e100).put("ema200", e200)
                            .put("signal", signal).put("golden", golden).put("death", death)
                            .put("open", latestCandle.open).put("high", latestCandle.high)
                            .put("low", latestCandle.low).put("volume", latestVolume)
                            .put("average_volume_20", averageVolume20).put("relative_volume", relativeVolume)
                            .put("resistance_20", recentHigh).put("support_20", recentLow).put("breakout", breakout)
                            .put("breakout_confirmed", breakoutConfirmed).put("breakdown", breakdown).put("breakdown_confirmed", breakdownConfirmed).put("breakout_developing", breakout && !candleComplete).put("candle_complete", candleComplete).put("candle_count", closes.size).put("ema20_available", e20 > 0).put("ema50_available", e50 > 0).put("ema100_available", e100 > 0).put("ema200_available", e200 > 0)
                            .put("rsi14", indicators.rsi14 ?: JSONObject.NULL)
                            .put("atr14", indicators.atr14 ?: JSONObject.NULL)
                            .put("atr_pct", indicators.atrPct ?: JSONObject.NULL)
                            .put("adx14", indicators.adx14 ?: JSONObject.NULL)
                            .put("plus_di14", indicators.plusDi14 ?: JSONObject.NULL)
                            .put("minus_di14", indicators.minusDi14 ?: JSONObject.NULL)
                            .put("macd", indicators.macd ?: JSONObject.NULL)
                            .put("macd_signal", indicators.macdSignal ?: JSONObject.NULL)
                            .put("macd_histogram", indicators.macdHistogram ?: JSONObject.NULL)
                            .put("adr14", adr14 ?: JSONObject.NULL).put("adr_pct", adrPct ?: JSONObject.NULL)
                            .put("return_20_pct", return20 ?: JSONObject.NULL)
                            .put("return_60_pct", return60 ?: JSONObject.NULL)
                            .put("ema20_slope_pct_5", indicators.ema20SlopePct5 ?: JSONObject.NULL)
                            .put("ema50_slope_pct_5", indicators.ema50SlopePct5 ?: JSONObject.NULL)
                            .put("ema200_slope_pct_5", indicators.ema200SlopePct5 ?: JSONObject.NULL)
                        val old = prior[symbol]
                        val alertTypes = buildList {
                            if (golden) add("Golden Cross")
                            if (death) add("Death Cross")
                            if (breakoutConfirmed) add("Breakout")
                            if (breakdownConfirmed) add("Breakdown")
                            if (relativeVolume >= 2.0) add("Volume Spike")
                        }
                        alertTypes.forEach { alertType ->
                            val alertKey = "last_alert_" + symbol + "_" + tf + "_" + alertType.replace(" ", "_")
                            val alertStamp = java.time.LocalDate.now().toString() + "_" + alertType
                            if (prefs.getString(alertKey, "") != alertStamp) {
                                sendAlert(symbol, alertType, tf)
                                prefs.edit().putString(alertKey, alertStamp).apply()
                            }
                        }
                        val found = (0 until output.length()).firstOrNull { output.optJSONObject(it)?.optString("symbol") == symbol }
                        if (found == null) output.put(row) else output.put(found, row)
                        // Keep the in-memory shared cache current during this batch.
                        // Persist it once after the batch rather than serialising the entire
                        // growing JSON object for every single stock (high CPU/memory pressure).
                        sharedCache.put(key, JSONObject(row.toString()))
                        batchRowsToPropagate[key] = row
                    }
                } catch (e: AuthException) {
                    prefs.edit().putString(scanKey("scan_results", unit, universe), output.toString()).putString(scanKey("scan_status", unit, universe), "Upstox authentication failed (HTTP " + e.code + "). Check token expiry and reconnect in Settings.").apply()
                    return Result.failure()
                } catch (_: RateLimitException) {
                    prefs.edit().putInt(scanKey("scan_offset", unit, universe), i).putString(scanKey("scan_results", unit, universe), output.toString()).putString(scanKey("scan_status", unit, universe), "Upstox rate limit reached · saved " + output.length() + " results · will retry").apply()
                    return Result.retry()
                } catch (e: Exception) {
                    transientFailures++
                    prefs.edit().putString(scanKey("scan_status", unit, universe), "Temporary scan issue at " + symbol + " · " + (e.message ?: "network/API error") + " · retrying this batch").apply()
                }
            }
            // Persist shared candle/EMA cache and propagate index rows once per batch.
            // Rewriting every saved index JSON for every instrument caused quadratic
            // parsing/serialization and excessive disk writes during large scans.
            prefs.edit().putString(sharedCacheKey, sharedCache.toString()).apply()
            propagateBatchToExistingUniverseCaches(batchRowsToPropagate.values, unit)
            if (transientFailures > 0) {
                recordLog("EMA scan batch · " + universe + " · " + transientFailures + " transient instrument failures; batch will retry")
                prefs.edit().putString(scanKey("scan_results", unit, universe), output.toString())
                    .putInt(scanKey("scan_offset", unit, universe), offset)
                    .putString(scanKey("scan_status", unit, universe), "Retrying batch · " + transientFailures + " temporary request failures · saved data retained").apply()
                return Result.retry()
            }
            if (end >= instruments.length()) recordLog("EMA scan completed · " + universe + " · " + output.length() + " saved rows")
            prefs.edit().putString(scanKey("scan_results", unit, universe), output.toString())
                .putInt(scanKey("scan_offset", unit, universe), if (end >= instruments.length()) 0 else end)
                .putString(scanKey("scan_status", unit, universe), if (end >= instruments.length()) "Completed · " + output.length() + " NSE equities · " + java.time.LocalDateTime.now() else "Batch saved · " + output.length() + " results · continuing scan")
                .apply()
            if (end >= instruments.length()) prefs.edit().putLong(scanKey("scan_completed_at", unit, universe), System.currentTimeMillis()).putLong(scanKey("scan_started_at", unit, universe), 0L).apply()
            if (end < instruments.length()) {
                val next = OneTimeWorkRequestBuilder<NseScanWorker>()
                    .setInputData(workInput(universe, unit, dailyRefresh, forceRefresh))
                    .setInitialDelay(3, TimeUnit.SECONDS)
                    .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES).build()
                WorkManager.getInstance(applicationContext).enqueueUniqueWork("nse_ema_scan_continue", ExistingWorkPolicy.REPLACE, next)
            } else if (dailyRefresh) {
                val remaining = JSONArray()
                for (q in 1 until dailyQueue.length()) remaining.put(dailyQueue.getJSONObject(q))
                prefs.edit().putString("daily_refresh_queue", remaining.toString()).apply()
                if (remaining.length() > 0) {
                    val next = OneTimeWorkRequestBuilder<NseScanWorker>().setInputData(Data.Builder().putBoolean("daily_refresh", true).build()).build()
                    WorkManager.getInstance(applicationContext).enqueueUniqueWork("nse_ema_scan_continue", ExistingWorkPolicy.REPLACE, next)
                } else {
                    prefs.edit().putLong("daily_scan_completed_at", System.currentTimeMillis()).apply()
                    NseScanScheduler.scheduleDaily(applicationContext)
                }
            } else if (prefs.getBoolean("auto_market_scan_active", false)) {
                val queue = JSONArray(prefs.getString("auto_market_scan_queue", "[]") ?: "[]")
                if (queue.length() > 0) {
                    val nextUniverse = queue.optString(0)
                    val remaining = JSONArray()
                    for (q in 1 until queue.length()) remaining.put(queue.get(q))
                    prefs.edit().putString("auto_market_scan_queue", remaining.toString())
                        .putString("auto_market_scan_current", nextUniverse)
                        .putString(scanKey("scan_status", unit, nextUniverse),
                            "Automatic market scan · queued after " + universeLabel(universe))
                        .putLong(scanKey("scan_started_at", unit, nextUniverse), System.currentTimeMillis())
                        .putLong(scanKey("scan_completed_at", unit, nextUniverse), 0L)
                        .putInt(scanKey("scan_offset", unit, nextUniverse), 0).apply()
                    val next = OneTimeWorkRequestBuilder<NseScanWorker>()
                        .setInputData(workInput(nextUniverse, unit, false, false))
                        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                        .setInitialDelay(2, TimeUnit.SECONDS).build()
                    WorkManager.getInstance(applicationContext).enqueueUniqueWork(
                        "nse_ema_scan_start", ExistingWorkPolicy.REPLACE, next)
                } else {
                    prefs.edit().putBoolean("auto_market_scan_active", false)
                        .putString("auto_market_scan_status", "Completed all NSE indices")
                        .putString("auto_market_scan_current", "").apply()
                    NseScanScheduler.scheduleDaily(applicationContext)
                }
            } else {
                if (universe == "NIFTY500" && !dailyRefresh) {
                    prefs.edit().putString("core_index_scan_queue",
                        JSONArray().put("NIFTY50").put("NIFTY100").put("NIFTY200").toString()).apply()
                }
                val coreQueue = JSONArray(prefs.getString("core_index_scan_queue", "[]") ?: "[]")
                if (coreQueue.length() > 0 && !dailyRefresh) {
                    val nextUniverse = coreQueue.optString(0)
                    val remaining = JSONArray()
                    for (q in 1 until coreQueue.length()) remaining.put(coreQueue.get(q))
                    prefs.edit().putString("core_index_scan_queue", remaining.toString())
                        .putString(scanKey("scan_status", unit, nextUniverse),
                            "Loading " + universeLabel(nextUniverse) + " from shared Nifty 500 candle cache…")
                        .putLong(scanKey("scan_started_at", unit, nextUniverse), System.currentTimeMillis())
                        .putLong(scanKey("scan_completed_at", unit, nextUniverse), 0L)
                        .putInt(scanKey("scan_offset", unit, nextUniverse), 0).apply()
                    val next = OneTimeWorkRequestBuilder<NseScanWorker>()
                        .setInputData(workInput(nextUniverse, unit, false, false))
                        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                        .setInitialDelay(2, TimeUnit.SECONDS).build()
                    WorkManager.getInstance(applicationContext).enqueueUniqueWork(
                        "nse_ema_scan_start", ExistingWorkPolicy.REPLACE, next)
                } else {
                    NseScanScheduler.scheduleDaily(applicationContext)
                }
            }
            Result.success()
        } catch (e: Exception) {
            val message = e.message ?: "network error"
            recordLog("EMA scan failed · " + universe + " · " + unit + " · " + message)
            val friendly = if (message.contains("Unable to resolve host", true) || message.contains("UnknownHost", true) || message.contains("failed to connect", true))
                "Network/DNS unavailable · check internet or Private DNS, then retry. " + message
            else "Scan could not start · " + message + " · saved results are retained; retry when connected"
            prefs.edit().putString(scanKey("scan_status", unit, universe), friendly).putLong(scanKey("scan_started_at", unit, universe), 0L).apply()
            Result.retry()
        }
    }
    private fun workInput(universe: String, unit: String, dailyRefresh: Boolean, forceRefresh: Boolean): Data =
        Data.Builder().putString("universe", universe).putString("unit", unit).putBoolean("daily_refresh", dailyRefresh).putBoolean("force_refresh", forceRefresh).build()

    private fun propagateBatchToExistingUniverseCaches(batchRows: Collection<JSONObject>, unit: String) {
        if (batchRows.isEmpty()) return
        val byInstrument = batchRows.associateBy { it.optString("instrument_key") }
        val universes = listOf("NIFTY50", "NIFTY100", "NIFTY200", "NIFTY500", "SECTOR_BANK", "SECTOR_IT", "SECTOR_AUTO", "SECTOR_PHARMA", "SECTOR_FMCG", "SECTOR_METAL", "SECTOR_REALTY", "OTHER_MIDCAP", "OTHER_SMALLCAP", "ALL")
        val edit = prefs.edit()
        var changed = false
        universes.forEach { universe ->
            val cacheKey = "scan_results_" + universe + "_" + unit
            val raw = prefs.getString(cacheKey, null) ?: return@forEach
            val rows = JSONArray(raw)
            var universeChanged = false
            for (i in 0 until rows.length()) {
                val existing = rows.optJSONObject(i) ?: continue
                val replacement = byInstrument[existing.optString("instrument_key")] ?: continue
                rows.put(i, JSONObject(replacement.toString()))
                universeChanged = true
            }
            if (universeChanged) {
                edit.putString(cacheKey, rows.toString())
                changed = true
            }
        }
        if (changed) edit.apply()
    }

    private fun universeLabel(value: String): String = when (value) {
 "NIFTY_NEXT50" -> "Nifty Next 50"; "NIFTY100" -> "Nifty 100"; "NIFTY200" -> "Nifty 200"; "NIFTY500" -> "Nifty 500"
 "MIDCAP50" -> "Nifty Midcap 50"; "MIDCAP100" -> "Nifty Midcap 100"
 "SECTOR_BANK" -> "Nifty Bank"; "SECTOR_PSUBANK" -> "Nifty PSU Bank"; "SECTOR_PRIVATEBANK" -> "Nifty Private Bank"
 "SECTOR_IT" -> "Nifty IT"; "SECTOR_AUTO" -> "Nifty Auto"; "SECTOR_PHARMA" -> "Nifty Pharma"
 "SECTOR_FMCG" -> "Nifty FMCG"; "SECTOR_METAL" -> "Nifty Metal"; "SECTOR_REALTY" -> "Nifty Realty"
 "SECTOR_MEDIA" -> "Nifty Media"; "SECTOR_ENERGY" -> "Nifty Energy"; "SECTOR_INFRA" -> "Nifty Infra"
 "SECTOR_COMMODITIES" -> "Nifty Commodities"; "SECTOR_CONSUMPTION" -> "Nifty Consumption"
 "SECTOR_PSE" -> "Nifty PSE"; "SECTOR_SERVICES" -> "Nifty Services"
 "SECTOR_CONSDURABLES" -> "Nifty Consumer Durables"; "SECTOR_HEALTHCARE" -> "Nifty Healthcare"
 "SECTOR_OILGAS" -> "Nifty Oil & Gas"; "SECTOR_FINSERVICE" -> "Nifty Financial Services"
 "SECTOR_FINSERV2550" -> "Nifty Financial Services 25/50"
 "OTHER_MIDCAP" -> "Nifty Midcap 150"; "SMALLCAP50" -> "Nifty Smallcap 50"; "SMALLCAP100" -> "Nifty Smallcap 100"
 "OTHER_SMALLCAP" -> "Nifty Smallcap 250"; "MIDSMALL400" -> "Nifty MidSmallcap 400"; "MID_SELECT" -> "Nifty Mid Select"
 "LARGEMID250" -> "Nifty LargeMidcap 250"; "MICROCAP250" -> "Nifty Microcap 250"
 "THEME_MANUFACTURING" -> "Nifty India Manufacturing"; "THEME_DEFENCE" -> "Nifty India Defence"
 "THEME_MNC" -> "Nifty MNC"; "THEME_ALPHALOWVOL" -> "Nifty Alpha Low Volatility 30"
 "THEME_MOMENTUM" -> "Nifty 200 Momentum 30"; "THEME_MULTICAP" -> "Nifty 500 Multicap 50:25:25"
 "THEME_M150QUALITY" -> "Nifty M150 Quality 50"; "THEME_CPSE" -> "Nifty CPSE"; "THEME_DIGITAL" -> "Nifty India Digital"
 "ALL" -> "All NSE equities"; "FNO_STOCKS" -> "F&O Stocks"; "FNO_INDICES" -> "F&O Indices"
 else -> "Nifty 50"
}
private fun cachedText(fileName: String, url: String, maxAgeMs: Long): String {
        val file = java.io.File(applicationContext.filesDir, fileName)
        if (file.exists() && System.currentTimeMillis() - file.lastModified() < maxAgeMs) return file.readText()
        val request = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 NSE-EMA-Scanner").build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                if (file.exists()) return file.readText()
                throw IllegalStateException("Download failed · HTTP " + response.code)
            }
            val body = response.body?.bytes() ?: throw IllegalStateException("Empty download")
            val text = if (fileName.endsWith(".gz")) GZIPInputStream(ByteArrayInputStream(body)).bufferedReader().use { it.readText() }
                else String(body, Charsets.UTF_8)
            file.writeText(text)
            return text
        }
    }
    private fun loadEquities(universe: String): JSONArray {
        val raw = cachedText("nse_instruments.json.gz", "https://assets.upstox.com/market-quote/instruments/exchange/NSE.json.gz", 24L * 60L * 60L * 1000L)
        val all = JSONArray(raw)
        val eq = JSONArray()
        val wanted: Set<String>? = if (universe == "ALL" || universe == "FNO_INDICES") null else if (universe == "FNO_STOCKS") {
            val fnoUnderlyings = (0 until all.length()).mapNotNull { i ->
                val item = all.optJSONObject(i) ?: return@mapNotNull null
                if (item.optString("segment") != "NSE_FO") return@mapNotNull null
                val underlying = item.optString("underlying_symbol").trim().uppercase()
                underlying.takeIf { it.isNotBlank() }
            }.toSet()
            if (fnoUnderlyings.isEmpty()) throw IllegalStateException("No F&O stock underlyings found in the NSE instrument master")
            fnoUnderlyings
        } else {
 val file = when (universe) {
  "NIFTY_NEXT50" -> "ind_niftynext50list.csv"
  "NIFTY100" -> "ind_nifty100list.csv"; "NIFTY200" -> "ind_nifty200list.csv"; "NIFTY500" -> "ind_nifty500list.csv"
  "MIDCAP50" -> "ind_niftymidcap50list.csv"; "MIDCAP100" -> "ind_niftymidcap100list.csv"
  "SECTOR_BANK" -> "ind_niftybanklist.csv"; "SECTOR_PSUBANK" -> "ind_niftypsubanklist.csv"; "SECTOR_PRIVATEBANK" -> "ind_niftyprivatebanklist.csv"
  "SECTOR_IT" -> "ind_niftyitlist.csv"; "SECTOR_AUTO" -> "ind_niftyautolist.csv"; "SECTOR_PHARMA" -> "ind_niftypharmalist.csv"
  "SECTOR_FMCG" -> "ind_niftyfmcglist.csv"; "SECTOR_METAL" -> "ind_niftymetallist.csv"; "SECTOR_REALTY" -> "ind_niftyrealtylist.csv"
  "SECTOR_MEDIA" -> "ind_niftymedialist.csv"; "SECTOR_ENERGY" -> "ind_niftyenergylist.csv"; "SECTOR_INFRA" -> "ind_niftyinfralist.csv"
  "SECTOR_COMMODITIES" -> "ind_niftycommoditieslist.csv"; "SECTOR_CONSUMPTION" -> "ind_niftyconsumptionlist.csv"
  "SECTOR_PSE" -> "ind_niftypselist.csv"; "SECTOR_SERVICES" -> "ind_niftyservicelist.csv"
  "SECTOR_CONSDURABLES" -> "ind_niftyconsdurableslist.csv"; "SECTOR_HEALTHCARE" -> "ind_niftyhealthcarelist.csv"
  "SECTOR_OILGAS" -> "ind_niftyoilgaslist.csv"; "SECTOR_FINSERVICE" -> "ind_niftyfinancelist.csv"
  "SECTOR_FINSERV2550" -> "ind_niftyfinancialservices25-50list.csv"
  "OTHER_MIDCAP" -> "ind_niftymidcap150list.csv"; "SMALLCAP50" -> "ind_niftysmallcap50list.csv"
  "SMALLCAP100" -> "ind_niftysmallcap100list.csv"; "OTHER_SMALLCAP" -> "ind_niftysmallcap250list.csv"
  "MIDSMALL400" -> "ind_niftymidsmallcap400list.csv"; "MID_SELECT" -> "ind_niftymidselectlist.csv"
  "LARGEMID250" -> "ind_niftylargemidcap250list.csv"; "MICROCAP250" -> "ind_niftymicrocap250list.csv"
  "THEME_MANUFACTURING" -> "ind_niftyindiamanufacturinglist.csv"; "THEME_DEFENCE" -> "ind_niftyindiadefencelist.csv"
  "THEME_MNC" -> "ind_niftymnclist.csv"; "THEME_ALPHALOWVOL" -> "ind_niftyalphalowvol30list.csv"
  "THEME_MOMENTUM" -> "ind_nifty200momentum30list.csv"; "THEME_MULTICAP" -> "ind_nifty500multicap502525list.csv"
  "THEME_M150QUALITY" -> "ind_niftym150quality50list.csv"; "THEME_CPSE" -> "ind_niftycpselist.csv"
  "THEME_DIGITAL" -> "ind_niftyindiadigitallist.csv"
  else -> "ind_nifty50list.csv"
 }
 val csv = cachedText(file, "https://www.niftyindices.com/IndexConstituent/" + file, 24L * 60L * 60L * 1000L)
 val lines = csv.removePrefix("\uFEFF").lines().filter { it.isNotBlank() }
 if (lines.isEmpty()) throw IllegalStateException("Empty " + universeLabel(universe) + " constituent list")
 val headers = lines.first().split(",").map { it.trim().trim('"') }
 val symbolColumn = headers.indexOfFirst { it.equals("Symbol", true) }
 if (symbolColumn < 0) throw IllegalStateException("Symbol column missing in " + universeLabel(universe) + " list")
 lines.drop(1).mapNotNull { line -> line.split(",").getOrNull(symbolColumn)?.trim()?.trim('"')?.uppercase() }.filter { it.isNotBlank() }.toSet()
}
 val unique = if (universe == "FNO_INDICES") deduplicateNseIndexInstruments(all)
            else deduplicateNseEquityInstruments(all, wanted)
        if (unique.length() == 0) throw IllegalStateException("No instruments matched " + universeLabel(universe) + ". Check the current Upstox instrument master and connectivity.")
        return unique
    }
    private fun sendAlert(symbol: String, type: String, tf: String) {
        if (!prefs.getBoolean("notifications_enabled", true)) return
        val prefKey = when (type) {
            "Golden Cross" -> "alert_golden_cross"
            "Death Cross" -> "alert_death_cross"
            "Breakout" -> "alert_breakout"
            "Breakdown" -> "alert_breakdown"
            "Volume Spike" -> "alert_volume_spike"
            else -> "notifications_enabled"
        }
        if (!prefs.getBoolean(prefKey, true)) return
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = "ema_cross_alerts"
        if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(channel) == null)
            manager.createNotificationChannel(NotificationChannel(channel, "EMA crossover alerts", NotificationManager.IMPORTANCE_DEFAULT))
        val builder = if (Build.VERSION.SDK_INT >= 26) android.app.Notification.Builder(applicationContext, channel)
            else android.app.Notification.Builder(applicationContext)
        val notification = builder.setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("$type: $symbol").setContentText(when (type) {
                "Golden Cross" -> "$tf EMA 50 crossed above EMA 200"
                "Death Cross" -> "$tf EMA 50 crossed below EMA 200"
                "Breakout" -> "$tf close broke above the previous 20-candle high"
                "Breakdown" -> "$tf close broke below the previous 20-candle low"
                "Volume Spike" -> "$tf relative volume exceeded 2.0x"
                else -> "$tf market signal detected"
            }).build()
        manager.notify((symbol + type + tf).hashCode(), notification)
    }
    private class RateLimitException : Exception()
    private class AuthException(val code: Int) : Exception("Upstox authentication failed")
}

object NseScanScheduler {
    fun start(context: Context, universe: String, unit: String, forceRefresh: Boolean = false) {
        val data = Data.Builder().putString("universe", universe).putString("unit", unit).putBoolean("force_refresh", forceRefresh).build()
        val request = OneTimeWorkRequestBuilder<NseScanWorker>()
            .setInputData(data)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("nse_ema_scan_start", ExistingWorkPolicy.REPLACE, request)
    }
    fun scheduleDaily(context: Context) {
        val zone = java.time.ZoneId.of("Asia/Kolkata")
        val now = java.time.ZonedDateTime.now(zone)
        var next = now.toLocalDate().atTime(7, 0).atZone(zone)
        if (!next.isAfter(now)) next = next.plusDays(1)
        val delay = java.time.Duration.between(now, next).toMillis().coerceAtLeast(1000L)
        val request = OneTimeWorkRequestBuilder<NseScanWorker>()
            .setInputData(Data.Builder().putBoolean("daily_refresh", true).build())
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork("nse_ema_scan_daily_7am", ExistingWorkPolicy.REPLACE, request)
    }
}
