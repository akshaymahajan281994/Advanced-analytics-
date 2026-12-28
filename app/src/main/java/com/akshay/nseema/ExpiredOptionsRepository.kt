package com.akshay.nseema

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import java.time.LocalDate
import java.time.DayOfWeek
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters

class ExpiredOptionsApiException(val httpStatus:Int,val apiMessage:String):IllegalStateException(apiMessage)

data class ExpiredOptionContract(val instrumentKey:String,val tradingSymbol:String,val strike:Double,val type:String,val lotSize:Int)
object ExpiredOptionsRepository{
 private val client=OkHttpClient.Builder().connectTimeout(15,TimeUnit.SECONDS).readTimeout(30,TimeUnit.SECONDS).callTimeout(45,TimeUnit.SECONDS).build()
 private fun get(token:String,url:String):JSONObject{
  val request=Request.Builder().url(url).header("Accept","application/json").header("Authorization","Bearer "+token).build()
  client.newCall(request).execute().use{response->
   val body=response.body?.string().orEmpty()
   if(!response.isSuccessful){
    val apiMessage=runCatching{
     val error=JSONObject(body)
     error.optString("message").ifBlank{error.optString("errors").ifBlank{body.take(220)}}
    }.getOrDefault(body.take(220)).ifBlank{"No error details returned by Upstox."}
    throw ExpiredOptionsApiException(response.code,apiMessage)
   }
   val json=JSONObject(body)
   if(!json.optString("status").equals("success",true))throw IllegalStateException(json.optString("message").ifBlank{"Upstox expired-instrument request failed"})
   return json
  }
 }
 fun fetchExpiredContracts(token:String,underlyingKey:String,expiry:String):List<ExpiredOptionContract>{
  val url="https://api.upstox.com/v2/expired-instruments/option/contract?instrument_key="+URLEncoder.encode(underlyingKey,"UTF-8")+"&expiry_date="+URLEncoder.encode(expiry,"UTF-8")
  val data=get(token,url).optJSONArray("data")?:JSONArray()
  return (0 until data.length()).mapNotNull{i->
   val row=data.optJSONObject(i)?:return@mapNotNull null
   val key=row.optString("instrument_key");val type=row.optString("instrument_type").uppercase()
   if(key.isBlank()||type !in listOf("CE","PE"))null else ExpiredOptionContract(key,row.optString("trading_symbol"),row.optDouble("strike_price"),type,row.optInt("lot_size"))
  }
 }
 /**
  * NSE single-stock options use monthly expiries. Search the latest completed
  * monthly Tuesday expiry and the preceding Monday for an exchange-holiday
  * shift. The search is bounded to eight months to avoid API bursts.
  */
 fun findLatestAvailableExpiry(token:String,underlyingKey:String,referenceDate:LocalDate):Pair<String,List<ExpiredOptionContract>>{
  var month=YearMonth.from(referenceDate)
  var candidate=month.atEndOfMonth().with(TemporalAdjusters.previousOrSame(DayOfWeek.TUESDAY))
  if(!candidate.isBefore(referenceDate)){
   month=month.minusMonths(1)
   candidate=month.atEndOfMonth().with(TemporalAdjusters.previousOrSame(DayOfWeek.TUESDAY))
  }
  var lastError:Exception?=null
  repeat(8){
   for(date in listOf(candidate,candidate.minusDays(1))){
    try{
     val contracts=fetchExpiredContracts(token,underlyingKey,date.toString())
     if(contracts.isNotEmpty())return date.toString() to contracts
    }catch(e:Exception){lastError=e}
   }
   month=month.minusMonths(1)
   candidate=month.atEndOfMonth().with(TemporalAdjusters.previousOrSame(DayOfWeek.TUESDAY))
  }
  throw IllegalStateException("No completed monthly stock-option expiry with expired contracts was found in the last eight months."+
   (lastError?.let{" Last API response: "+it.message}?: ""))
 }

 data class HistoricalOiStrike(val strike:Double,val callOi:Double,val putOi:Double)
 data class HistoricalOiSnapshot(val date:String,val expiry:String,val spotClose:Double,val totalCalls:Double,val totalPuts:Double,val strikes:List<HistoricalOiStrike>)

 /**
  * Discover up to 12 distinct completed monthly expiries, newest first.
  * Each month checks the expected last Tuesday and the preceding day for
  * exchange-holiday shifts. Empty months are skipped; API failures are surfaced
  * if no usable expiry can be discovered.
  */
 fun findLatestAvailableExpiries(token:String,underlyingKey:String,referenceDate:LocalDate,count:Int=12,onProgress:(Int,String)->Unit = {_,_->}):List<Pair<String,List<ExpiredOptionContract>>>{
  require(count in 1..12)
  var month=YearMonth.from(referenceDate)
  val found=mutableListOf<Pair<String,List<ExpiredOptionContract>>>()
  var lastError:Exception?=null
  repeat(18){monthIndex->
   if(found.size>=count)return@repeat
   onProgress(((monthIndex+1)*100/18).coerceIn(0,100),"Searching expiry months · "+(monthIndex+1)+" / 18 · Found "+found.size+" / "+count)
   val candidate=month.atEndOfMonth().with(TemporalAdjusters.previousOrSame(DayOfWeek.TUESDAY))
   for(date in listOf(candidate,candidate.minusDays(1)).distinct()){
    if(!date.isBefore(referenceDate)||found.any{it.first==date.toString()})continue
    try{
     val contracts=fetchExpiredContracts(token,underlyingKey,date.toString())
     if(contracts.isNotEmpty()){found.add(date.toString() to contracts);break}
    }catch(e:Exception){lastError=e}
   }
   month=month.minusMonths(1)
  }
  if(found.isEmpty())throw IllegalStateException("No completed monthly expiries with expired contracts were found."+(lastError?.let{" Last API response: "+it.message}?:""))
  return found.take(count)
 }

 /**
  * Upstox exposes date-specific, strike-wise historical OI separately from
  * expired option candles. This endpoint does not provide historical Greeks.
  */
 fun fetchHistoricalOi(token:String,underlyingKey:String,expiry:String,date:String):HistoricalOiSnapshot{
  val url="https://api.upstox.com/v2/market/oi?instrument_key="+URLEncoder.encode(underlyingKey,"UTF-8")+
   "&expiry="+URLEncoder.encode(expiry,"UTF-8")+"&date="+URLEncoder.encode(date,"UTF-8")
  val data=get(url= url,token=token).optJSONObject("data")?:throw IllegalStateException("Historical OI response is empty.")
  val rows=data.optJSONArray("call_put_oi_data_list")?:JSONArray()
  val strikes=(0 until rows.length()).mapNotNull{i->
   val row=rows.optJSONObject(i)?:return@mapNotNull null
   val strike=row.optDouble("strike_price",0.0)
   if(strike<=0)null else HistoricalOiStrike(strike,row.optDouble("call_oi",0.0),row.optDouble("put_oi",0.0))
  }
  if(strikes.isEmpty())throw IllegalStateException("No historical strike-wise OI was returned for "+date)
  return HistoricalOiSnapshot(date,expiry,data.optDouble("spot_closing_price",0.0),
   data.optDouble("total_calls",0.0),data.optDouble("total_puts",0.0),strikes)
 }

 fun fetchLatestHistoricalOi(token:String,underlyingKey:String,expiry:String,targetDate:LocalDate,maxLookbackDays:Long=3):HistoricalOiSnapshot?{
  for(offset in 0..maxLookbackDays.toInt()){
   val date=targetDate.minusDays(offset.toLong()).toString()
   try{return fetchHistoricalOi(token,underlyingKey,expiry,date)}catch(_:Exception){}
  }
  return null
 }

 /**
  * Historical underlying candles are used to select the ATM strike as it was
  * at the start of the historical sample, never using today's spot.
  */
 fun fetchUnderlyingCandles(token:String,key:String,interval:String,to:String,from:String):List<OptionCandle>{
  require(interval in listOf("1minute","3minute","5minute","15minute","30minute","day"))
  val url="https://api.upstox.com/v2/historical-candle/"+URLEncoder.encode(key,"UTF-8")+"/"+interval+"/"+to+"/"+from
  val rows=get(token,url).optJSONObject("data")?.optJSONArray("candles")?:JSONArray()
  return (0 until rows.length()).mapNotNull{i->
   val row=rows.optJSONArray(i)?:return@mapNotNull null
   if(row.length()<5)null else OptionCandle(row.optString(0),row.optDouble(1),row.optDouble(2),row.optDouble(3),row.optDouble(4),row.optDouble(5),row.optDouble(6))
  }.sortedBy{it.timestamp}
 }

 fun fetchExpiredCandles(token:String,key:String,interval:String,to:String,from:String):List<OptionCandle>{
  require(interval in listOf("1minute","3minute","5minute","15minute","30minute","day"))
  val url="https://api.upstox.com/v2/expired-instruments/historical-candle/"+URLEncoder.encode(key,"UTF-8")+"/"+interval+"/"+to+"/"+from
  val rows=get(token,url).optJSONObject("data")?.optJSONArray("candles")?:JSONArray()
  return (0 until rows.length()).mapNotNull{i->
   val row=rows.optJSONArray(i)?:return@mapNotNull null
   if(row.length()<5)null else OptionCandle(row.optString(0),row.optDouble(1),row.optDouble(2),row.optDouble(3),row.optDouble(4),row.optDouble(5),row.optDouble(6))
  }.sortedBy{it.timestamp}
 }
}
