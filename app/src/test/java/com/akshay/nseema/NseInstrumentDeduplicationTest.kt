package com.akshay.nseema

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NseInstrumentDeduplicationTest {
    @Test fun keepsOneInstrumentPerSymbolAndPrefersEqOverBe() {
        val all = JSONArray()
            .put(JSONObject().put("segment", "NSE_EQ").put("instrument_type", "BE")
                .put("trading_symbol", "ABC").put("instrument_key", "NSE_EQ|ABC_BE"))
            .put(JSONObject().put("segment", "NSE_EQ").put("instrument_type", "EQ")
                .put("trading_symbol", "ABC").put("instrument_key", "NSE_EQ|ABC"))
            .put(JSONObject().put("segment", "NSE_EQ").put("instrument_type", "EQ")
                .put("trading_symbol", "abc").put("instrument_key", "NSE_EQ|ABC_DUP"))
            .put(JSONObject().put("segment", "NSE_FO").put("instrument_type", "EQ")
                .put("trading_symbol", "ABC").put("instrument_key", "NSE_FO|ABC"))

        val result = deduplicateNseEquityInstruments(all, null)
        assertEquals(1, result.length())
        assertEquals("EQ", result.getJSONObject(0).getString("instrument_type"))
        assertEquals("NSE_EQ|ABC", result.getJSONObject(0).getString("instrument_key"))
    }

    @Test fun excludesEtfUnitsButKeepsOrdinaryListedCompanies() {
        val all = JSONArray()
            .put(JSONObject().put("segment", "NSE_EQ").put("instrument_type", "EQ")
                .put("trading_symbol", "NIFTYBEES").put("name", "Nippon India ETF Nifty 50 BeES")
                .put("instrument_key", "NSE_EQ|NIFTYBEES"))
            .put(JSONObject().put("segment", "NSE_EQ").put("instrument_type", "EQ")
                .put("trading_symbol", "GOLDBEES").put("name", "Gold BeES")
                .put("instrument_key", "NSE_EQ|GOLDBEES"))
            .put(JSONObject().put("segment", "NSE_EQ").put("instrument_type", "EQ")
                .put("trading_symbol", "ABC").put("name", "ABC Industries Limited")
                .put("instrument_key", "NSE_EQ|ABC"))

        val result = deduplicateNseEquityInstruments(all, null)
        assertEquals(1, result.length())
        assertEquals("ABC", result.getJSONObject(0).getString("trading_symbol"))
    }

    @Test fun appliesConstituentFilterCaseInsensitively() {
        val all = JSONArray()
            .put(JSONObject().put("segment", "NSE_EQ").put("instrument_type", "EQ")
                .put("trading_symbol", "ABC").put("instrument_key", "NSE_EQ|ABC"))
            .put(JSONObject().put("segment", "NSE_EQ").put("instrument_type", "EQ")
                .put("trading_symbol", "XYZ").put("instrument_key", "NSE_EQ|XYZ"))
        val result = deduplicateNseEquityInstruments(all, setOf("abc"))
        assertEquals(1, result.length())
        assertTrue(result.getJSONObject(0).getString("trading_symbol") == "ABC")
    }
}
