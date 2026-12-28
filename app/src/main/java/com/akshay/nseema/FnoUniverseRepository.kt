package com.akshay.nseema

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream

data class FnoEquity(
    val symbol: String,
    val name: String,
    val underlyingKey: String,
    val lotSize: Int,
    val expiries: List<Long>,
    val callContracts: Int,
    val putContracts: Int
) {
    fun toJson(): JSONObject = JSONObject()
        .put("symbol", symbol)
        .put("name", name)
        .put("underlying_key", underlyingKey)
        .put("lot_size", lotSize)
        .put("expiries", JSONArray(expiries))
        .put("call_contracts", callContracts)
        .put("put_contracts", putContracts)

    companion object {
        fun fromJson(o: JSONObject) = FnoEquity(
            o.optString("symbol"), o.optString("name"), o.optString("underlying_key"),
            o.optInt("lot_size"), (0 until o.optJSONArray("expiries").let { it?.length() ?: 0 })
                .mapNotNull { i -> o.optJSONArray("expiries")?.optLong(i)?.takeIf { it > 0L } },
            o.optInt("call_contracts"), o.optInt("put_contracts")
        )
    }
}

object FnoUniverseRepository {
    private const val MASTER_URL = "https://assets.upstox.com/market-quote/instruments/exchange/NSE.json.gz"

    fun fetchCurrentNseFnoUniverse(): List<FnoEquity> {
        val connection = (URL(MASTER_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 20000
            readTimeout = 45000
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
        }
        try {
            val bytes = connection.inputStream.use { input ->
                GZIPInputStream(input).use { it.readBytes() }
            }
            return parseCurrentNseFnoUniverse(String(bytes, Charsets.UTF_8), System.currentTimeMillis())
        } finally {
            connection.disconnect()
        }
    }

    fun parseCurrentNseFnoUniverse(json: String, nowMillis: Long = System.currentTimeMillis()): List<FnoEquity> {
        val rows = JSONArray(json)
        data class MutableRow(
            val symbol: String, var name: String, var key: String, var lot: Int,
            val expiries: MutableSet<Long> = linkedSetOf(), var calls: Int = 0, var puts: Int = 0
        )
        val grouped = linkedMapOf<String, MutableRow>()
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            if (!row.optString("exchange").equals("NSE", true)) continue
            if (!row.optString("segment").equals("NSE_FO", true)) continue
            if (!row.optString("underlying_type").equals("EQUITY", true)) continue
            val type = row.optString("instrument_type").uppercase()
            if (type != "CE" && type != "PE") continue
            val symbol = (row.optString("underlying_symbol").ifBlank {
                row.optString("underlying_name").ifBlank { row.optString("name") }
            }).trim().uppercase()
            if (symbol.isBlank() || symbol.contains("ETF") || symbol.endsWith("BEES")) continue
            val underlyingKey = row.optString("underlying_key").trim()
            if (underlyingKey.isBlank()) continue
            val expiry = row.optLong("expiry", 0L)
            if (expiry > 0L && expiry < nowMillis) continue
            val item = grouped.getOrPut(symbol) {
                MutableRow(symbol, row.optString("underlying_name").ifBlank { symbol },
                    underlyingKey, row.optInt("lot_size", 0))
            }
            if (item.key.isBlank()) item.key = underlyingKey
            if (item.lot == 0) item.lot = row.optInt("lot_size", 0)
            if (expiry > 0L) item.expiries.add(expiry)
            if (type == "CE") item.calls++ else item.puts++
        }
        return grouped.values.filter { it.calls > 0 && it.puts > 0 && it.key.isNotBlank() }
            .map { FnoEquity(it.symbol, it.name, it.key, it.lot, it.expiries.sorted(), it.calls, it.puts) }
            .sortedBy { it.symbol }
    }


    private fun getJson(url: String, token: String): JSONObject {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15000
            readTimeout = 20000
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Authorization", "Bearer $token")
        }
        try {
            val body = connection.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(body)
            if (!json.optString("status").equals("success", true)) {
                throw IllegalStateException(json.optString("message").ifBlank { "Upstox request failed" })
            }
            return json
        } catch (e: java.io.IOException) {
            val error = runCatching { connection.errorStream?.bufferedReader()?.use { it.readText() } }.getOrNull()
            throw IllegalStateException("Upstox HTTP ${connection.responseCode}: ${error?.take(180) ?: e.message}", e)
        } finally {
            connection.disconnect()
        }
    }

    fun fetchOptionExpiries(token: String, underlyingKey: String): List<String> {
        val key = java.net.URLEncoder.encode(underlyingKey, "UTF-8")
        val data = getJson("https://api.upstox.com/v2/option/contract?instrument_key=$key", token)
            .optJSONArray("data") ?: JSONArray()
        return (0 until data.length()).mapNotNull { i ->
            data.optJSONObject(i)?.optString("expiry")?.takeIf { it.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) }
        }.distinct().sorted()
    }

    fun fetchOptionChain(token: String, underlyingKey: String, expiry: String): JSONArray {
        val key = java.net.URLEncoder.encode(underlyingKey, "UTF-8")
        val date = java.net.URLEncoder.encode(expiry, "UTF-8")
        return getJson("https://api.upstox.com/v2/option/chain?instrument_key=$key&expiry_date=$date", token)
            .optJSONArray("data") ?: JSONArray()
    }

    fun cache(context: Context, stocks: List<FnoEquity>) {
        val array = JSONArray()
        stocks.forEach { array.put(it.toJson()) }
        context.getSharedPreferences("ema_preferences", Context.MODE_PRIVATE).edit()
            .putString("nse_fno_universe_v1", array.toString())
            .putLong("nse_fno_universe_updated_at", System.currentTimeMillis())
            .apply()
    }

    fun readCache(context: Context): List<FnoEquity> = runCatching {
        val raw = context.getSharedPreferences("ema_preferences", Context.MODE_PRIVATE)
            .getString("nse_fno_universe_v1", null) ?: return emptyList()
        val array = JSONArray(raw)
        (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let(FnoEquity::fromJson) }
    }.getOrDefault(emptyList())
}
