package com.akshay.nseema

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlin.math.max

data class PaperTradeLeg(val right:String,val action:String,val strike:Double,val entryPremium:Double,val markPremium:Double,val quantity:Int)
data class PaperTradePosition(val id:String,val symbol:String,val expiry:String,val strategy:String,val lots:Int,val lotSize:Int,val legs:List<PaperTradeLeg>,val entryNet:Double,val reservedCapital:Double,val unrealisedPnl:Double,val realisedPnl:Double,val status:String,val openedAt:String,val closedAt:String){
 fun toJson()=JSONObject().put("id",id).put("symbol",symbol).put("expiry",expiry).put("strategy",strategy).put("lots",lots).put("lot_size",lotSize).put("legs",JSONArray().also{a->legs.forEach{a.put(JSONObject().put("right",it.right).put("action",it.action).put("strike",it.strike).put("entry",it.entryPremium).put("mark",it.markPremium).put("quantity",it.quantity))}}).put("entry_net",entryNet).put("reserved",reservedCapital).put("unrealised",unrealisedPnl).put("realised",realisedPnl).put("status",status).put("opened",openedAt).put("closed",closedAt)
 companion object{
  fun from(o:JSONObject):PaperTradePosition{
   val a=o.optJSONArray("legs")?:JSONArray()
   val legs=(0 until a.length()).mapNotNull{i->a.optJSONObject(i)?.let{l->PaperTradeLeg(l.optString("right"),l.optString("action"),l.optDouble("strike"),l.optDouble("entry"),l.optDouble("mark"),l.optInt("quantity"))}}
   return PaperTradePosition(o.optString("id"),o.optString("symbol"),o.optString("expiry"),o.optString("strategy"),o.optInt("lots"),o.optInt("lot_size"),legs,o.optDouble("entry_net"),o.optDouble("reserved"),o.optDouble("unrealised"),o.optDouble("realised"),o.optString("status","OPEN"),o.optString("opened"),o.optString("closed"))
  }
 }
}
object PaperTradingRepository{
 const val initialCapital=10000000.0
 private const val KEY="options_paper_trades_v1"
 private const val CAPITAL_KEY="options_paper_virtual_capital"
 fun capital(context:Context):Double=context.getSharedPreferences("ema_preferences",Context.MODE_PRIVATE).getString(CAPITAL_KEY,null)?.toDoubleOrNull()?:initialCapital
 fun setCapital(context:Context,value:Double){context.getSharedPreferences("ema_preferences",Context.MODE_PRIVATE).edit().putString(CAPITAL_KEY,value.toString()).apply()}
 private fun stamp()=SimpleDateFormat("dd MMM yyyy HH:mm",Locale.US).format(Date())
 fun read(context:Context):List<PaperTradePosition> = runCatching{
  val a=JSONArray(context.getSharedPreferences("ema_preferences",Context.MODE_PRIVATE).getString(KEY,"[]")?:"[]")
  (0 until a.length()).mapNotNull{a.optJSONObject(it)?.let(PaperTradePosition::from)}
 }.getOrDefault(emptyList())
 private fun write(context:Context,rows:List<PaperTradePosition>){val a=JSONArray();rows.forEach{a.put(it.toJson())};context.getSharedPreferences("ema_preferences",Context.MODE_PRIVATE).edit().putString(KEY,a.toString()).apply()}
 fun open(context:Context,symbol:String,expiry:String,name:String,s:OptionsStrategy):PaperTradePosition?{
  // Reject structures whose best possible expiry payoff cannot exceed zero.
  if(!OptionsIntelligenceEngine.isEconomicallyViable(s))return null
  val rows=read(context);val reserve=estimatedRisk(s);val available=capital(context)-rows.filter{it.status=="OPEN"}.sumOf{it.reservedCapital}
  if(reserve>available)return null
  val legs=s.legs.map{PaperTradeLeg(it.right,it.action,it.strike,it.premium,it.premium,it.lots*it.lotSize)}
  val net=s.legs.sumOf{(if(it.action=="BUY")1 else -1)*it.premium*it.lots*it.lotSize}
  val p=PaperTradePosition(UUID.randomUUID().toString(),symbol,expiry,name,s.legs.first().lots,s.legs.first().lotSize,legs,net,reserve,0.0,0.0,"OPEN",stamp(),"")
  write(context,rows+p);return p
 }
 private fun estimatedRisk(s:OptionsStrategy):Double{
  val minPnl=(-100..300).minOf{s.pnl(s.spot*(0.5+it*0.01))}
  return max(0.0,-minPnl).coerceAtLeast(s.legs.sumOf{if(it.action=="BUY")it.premium*it.lots*it.lotSize else 0.0})
 }
 fun updateMarks(context:Context,symbol:String,chain:JSONArray){
  var changed=false
  val rows=read(context).map{p->
   if(p.status!="OPEN"||!p.symbol.equals(symbol,true))p else{
    val legs=p.legs.map{leg->
     val row=(0 until chain.length()).mapNotNull{chain.optJSONObject(it)}.firstOrNull{kotlin.math.abs(it.optDouble("strike_price")-leg.strike)<0.001}
     val side=if(leg.right=="CE")"call_options" else "put_options"
     val price=row?.optJSONObject(side)?.optJSONObject("market_data")?.optDouble("ltp",0.0)?:0.0
     if(price>0&&price.isFinite()){changed=true;leg.copy(markPremium=price)}else leg
    }
    val pnl=legs.sumOf{(if(it.action=="BUY")1 else -1)*(it.markPremium-it.entryPremium)*it.quantity}
    p.copy(legs=legs,unrealisedPnl=pnl)
   }
  }
  if(changed)write(context,rows)
 }
 fun close(context:Context,id:String):PaperTradePosition?{
  var result:PaperTradePosition?=null
  val rows=read(context).map{p->
   if(p.id==id&&p.status=="OPEN"){
    val pnl=p.legs.sumOf{(if(it.action=="BUY")1 else -1)*(it.markPremium-it.entryPremium)*it.quantity}
    p.copy(status="CLOSED",realisedPnl=pnl,unrealisedPnl=0.0,closedAt=stamp()).also{result=it}
   }else p
  }
  if(result!=null)write(context,rows)
  return result
 }
}
