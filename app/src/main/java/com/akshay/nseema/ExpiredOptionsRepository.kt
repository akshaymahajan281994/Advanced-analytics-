package com.akshay.nseema

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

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
