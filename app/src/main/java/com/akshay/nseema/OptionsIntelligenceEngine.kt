package com.akshay.nseema

import org.json.JSONArray
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

data class OptionsLeg(val right:String,val action:String,val strike:Double,val premium:Double,val lots:Int,val lotSize:Int)
data class OptionsStrategy(val name:String,val legs:List<OptionsLeg>,val spot:Double){
 fun pnl(price:Double):Double=legs.sumOf{leg->
  val intrinsic=if(leg.right=="CE")max(0.0,price-leg.strike) else max(0.0,leg.strike-price)
  (if(leg.action=="BUY")1.0 else -1.0)*(intrinsic-leg.premium)*leg.lots*leg.lotSize
 }
}
data class OptionCandle(val timestamp:String,val open:Double,val high:Double,val low:Double,val close:Double,val volume:Double=0.0,val openInterest:Double=0.0)

object OptionsIntelligenceEngine{

data class UnderlyingContext(
 val trendLabel:String,
 val trendScore:Int?,
 val rsi14:Double?,
 val adx14:Double?,
 val macdHistogram:Double?,
 val patternName:String?,
 val patternDirection:String?,
 val patternStatus:String?,
 val patternQuality:Int?,
 val asOf:String,
 val patternTimeframe:String="Daily",
 val timeframeReadings:List<TimeframeReading> = emptyList(),
 val alignmentLabel:String="Daily-only context"
)
data class TimeframeReading(val timeframe:String,val bias:String,val score:Int,val asOf:String,val candleCount:Int)

data class OptionsRecommendation(
 val name:String,val bias:String,val rationale:String,val riskNote:String,val strategy:OptionsStrategy,
 val score:Int,val coveragePct:Int,val liquidityNote:String,val payoffNote:String
)

 fun buildStrategy(name:String,chain:JSONArray,spot:Double,lotSize:Int,lots:Int):OptionsStrategy?{
  if(spot<=0||lotSize<=0||lots<=0)return null
  val rows=(0 until chain.length()).mapNotNull{chain.optJSONObject(it)}.map{Triple(it.optDouble("strike_price"),it.optJSONObject("call_options"),it.optJSONObject("put_options"))}.filter{it.first>0}.sortedBy{it.first}
  if(rows.isEmpty())return null
  val atm=rows.indices.minByOrNull{abs(rows[it].first-spot)}?:return null
  fun leg(i:Int,right:String,action:String):OptionsLeg?{
   val row=rows.getOrNull(i)?:return null
   val option=if(right=="CE")row.second else row.third
   val market=option?.optJSONObject("market_data")
   val ltp=market?.optDouble("ltp",0.0)?:0.0
   val executable=if(action=="BUY")market?.optDouble("ask_price",0.0)?:0.0 else market?.optDouble("bid_price",0.0)?:0.0
   val premium=executable.takeIf{it>0&&it.isFinite()}?:ltp
   if(premium<=0||!premium.isFinite())return null
   return OptionsLeg(right,action,row.first,premium,lots,lotSize)
  }
  val legs:List<OptionsLeg> = when(name){
   "Long Call"->listOfNotNull(leg(atm,"CE","BUY"))
   "Long Put"->listOfNotNull(leg(atm,"PE","BUY"))
   "Bull Call Debit Spread"->listOfNotNull(leg(atm,"CE","BUY"),leg(atm+1,"CE","SELL"))
   "Bull Put Credit Spread"->listOfNotNull(leg(atm-1,"PE","BUY"),leg(atm,"PE","SELL")).takeIf{it.size==2}?:return null
   "Bear Put Debit Spread"->listOfNotNull(leg(atm,"PE","BUY"),leg(atm-1,"PE","SELL"))
   "Bear Call Credit Spread"->listOfNotNull(leg(atm+1,"CE","BUY"),leg(atm,"CE","SELL")).takeIf{it.size==2}?:return null
   "Long Straddle"->listOfNotNull(leg(atm,"CE","BUY"),leg(atm,"PE","BUY")).takeIf{it.size==2}?:return null
   "Long Strangle"->listOfNotNull(leg(atm-1,"PE","BUY"),leg(atm+1,"CE","BUY")).takeIf{it.size==2}?:return null
   "Iron Condor"->listOfNotNull(leg(atm-2,"PE","BUY"),leg(atm-1,"PE","SELL"),leg(atm+1,"CE","SELL"),leg(atm+2,"CE","BUY")).takeIf{it.size==4}?:return null
   "Iron Butterfly"->listOfNotNull(leg(atm-1,"PE","BUY"),leg(atm,"PE","SELL"),leg(atm,"CE","SELL"),leg(atm+1,"CE","BUY")).takeIf{it.size==4}?:return null
   else->return null
  }
  if(legs.map{it.right+":"+it.strike}.distinct().size!=legs.size&&legs.size>1)return null
  return OptionsStrategy(name,legs,spot)
 }
 fun breakevens(strategy:OptionsStrategy):List<Double>{
  val strikes=(listOf(0.0)+strategy.legs.map{it.strike}.filter{it>0&&it.isFinite()}).distinct().sorted()
  val roots=mutableListOf<Double>()
  fun inspect(a:Double,b:Double){
   val pa=strategy.pnl(a);val pb=strategy.pnl(b)
   if(kotlin.math.abs(pa)<1e-7)roots+=a
   if(pa*pb<0.0&&b>a)roots+=a+(b-a)*(-pa)/(pb-pa)
   if(kotlin.math.abs(pb)<1e-7)roots+=b
  }
  for(i in 0 until strikes.lastIndex)inspect(strikes[i],strikes[i+1])
  val last=strikes.lastOrNull()?:0.0
  inspect(last,last+max(1.0,last*0.5))
  return roots.filter{it>=0&&it.isFinite()}.distinctBy{(it*100).toLong()}.sorted()
 }
 fun expiryExtrema(strategy:OptionsStrategy):Pair<Double,Double>{
  val strikes=strategy.legs.map{it.strike}.filter{it>=0&&it.isFinite()}
  val high=max((strikes.maxOrNull()?:strategy.spot)*2.0,strategy.spot*2.0)
  val values=(listOf(0.0,high)+strikes).distinct().map{strategy.pnl(it)}
  return (values.maxOrNull()?:0.0) to (values.minOrNull()?:0.0)
 }
 fun hasUnlimitedUpside(strategy:OptionsStrategy):Boolean =
  strategy.legs.filter{it.right=="CE"}.sumOf{(if(it.action=="BUY")1 else -1)*it.lots*it.lotSize}>0
 fun hasUnlimitedLoss(strategy:OptionsStrategy):Boolean =
  strategy.legs.filter{it.right=="CE"}.sumOf{(if(it.action=="BUY")1 else -1)*it.lots*it.lotSize}<0
 fun isEconomicallyViable(strategy:OptionsStrategy):Boolean=expiryExtrema(strategy).first>0.0

 fun describe(s:OptionsStrategy,spot:Double):String{
  val (best,worst)=expiryExtrema(s)
  val be=breakevens(s)
  fun rupee(v:Double)=String.format(Locale.US,"₹%,.2f",v)
  val bestText=if(hasUnlimitedUpside(s))"Unlimited (net long call exposure)" else rupee(best)
  val worstText=if(hasUnlimitedLoss(s))"Unlimited (net short call exposure)" else rupee(worst)
  val legs=s.legs.joinToString("\n"){it.action+" "+it.right+" "+String.format(Locale.US,"%.0f",it.strike)+" · premium "+String.format(Locale.US,"%.2f",it.premium)+" · "+it.lots+" lot(s)"}
  val beText=when{be.isNotEmpty()->be.joinToString(" / "){rupee(it)};best<=0.0->"None — maximum expiry payoff is below the net debit";else->"No breakeven within evaluated payoff domain"}
  val rejection=if(best<=0.0)"\n\nSTRATEGY REJECTED · This structure cannot produce a positive expiry profit at the quoted premiums." else ""
  return "Spot · "+rupee(spot)+"\nLot size · "+s.legs.first().lotSize+"\n\nLEGS\n"+legs+
   "\n\nMaximum expiry profit · "+bestText+"\nMaximum expiry loss · "+worstText+
   "\nBreakeven price(s) · "+beText+
   "\n\nExact payoff at strike boundaries; before brokerage, taxes and slippage. Risk reserve is not broker margin."+rejection
 }

 fun recommend(chain:JSONArray,spot:Double,lotSize:Int,context:UnderlyingContext?=null):List<OptionsRecommendation>{
  if(chain.length()==0||spot<=0||lotSize<=0)return emptyList()
  data class Side(val oi:Double,val prevOi:Double,val ltp:Double,val close:Double,val volume:Double,val bid:Double,val ask:Double,val iv:Double)
  data class Row(val strike:Double,val call:Side,val put:Side)
  fun side(row:org.json.JSONObject?,key:String):Side{
   val option=row?.optJSONObject(key);val market=option?.optJSONObject("market_data");val greek=option?.optJSONObject("option_greeks")
   return Side(market?.optDouble("oi",0.0)?:0.0,market?.optDouble("prev_oi",0.0)?:0.0,
    market?.optDouble("ltp",0.0)?:0.0,market?.optDouble("close_price",0.0)?:0.0,
    market?.optDouble("volume",0.0)?:0.0,market?.optDouble("bid_price",0.0)?:0.0,
    market?.optDouble("ask_price",0.0)?:0.0,greek?.optDouble("iv",0.0)?:0.0)
  }
  val rows=(0 until chain.length()).mapNotNull{chain.optJSONObject(it)}.map{Row(it.optDouble("strike_price"),side(it,"call_options"),side(it,"put_options"))}
   .filter{it.strike>0}.sortedBy{it.strike}
  if(rows.isEmpty())return emptyList()
  val near=rows.filter{abs(it.strike-spot)<=max(spot*0.05,1.0)}
  if(near.isEmpty())return emptyList()
  val callOi=rows.sumOf{it.call.oi};val putOi=rows.sumOf{it.put.oi}
  val pcr=if(callOi>0)putOi/callOi else 0.0
  var callWriting=0.0;var putWriting=0.0;var callUnwind=0.0;var putUnwind=0.0
  var bullishFlow=0.0;var bearishFlow=0.0;var flowCoverage=0
  near.forEach{r->
   fun accumulate(x:Side,isCall:Boolean){
    val delta=x.oi-x.prevOi
    if(x.prevOi>0&&x.ltp>0&&x.close>0){
     flowCoverage++
     val premiumMove=(x.ltp/x.close-1.0)*100.0
     when{
      delta>0&&premiumMove>0.15->{if(isCall)bullishFlow+=delta else bearishFlow+=delta}
      delta>0&&premiumMove< -0.15->{if(isCall){bearishFlow+=delta;callWriting+=delta}else{bullishFlow+=delta;putWriting+=delta}}
      delta<0&&premiumMove>0.15->{if(isCall)bullishFlow+=abs(delta) else bearishFlow+=abs(delta);if(isCall)callUnwind+=abs(delta) else putUnwind+=abs(delta)}
      delta<0&&premiumMove< -0.15->{if(isCall)bearishFlow+=abs(delta) else bullishFlow+=abs(delta);if(isCall)callUnwind+=abs(delta) else putUnwind+=abs(delta)}
     }
    }
   }
   accumulate(r.call,true);accumulate(r.put,false)
  }
  val flowTotal=bullishFlow+bearishFlow
  val flowScore=if(flowTotal>0)(50.0+50.0*(bullishFlow-bearishFlow)/flowTotal).coerceIn(0.0,100.0) else null
  val pcrScore=((pcr-0.70)/0.60*100.0).coerceIn(0.0,100.0)
  // PCR is aggregate positioning context, not a directional flow signal by itself.
  // Only price-confirmed OI build-up/unwinding determines the directional option-flow score.
  val chainScore=flowScore?:50.0
  val technicalScore=context?.trendScore?.toDouble()?.takeIf{it in 0.0..100.0}
  val rsiScore=context?.rsi14?.takeIf{it.isFinite()}?.let{(50.0+(it-50.0)*1.15).coerceIn(0.0,100.0)}
  val macdScore=context?.macdHistogram?.takeIf{it.isFinite()}?.let{if(it>0)65.0 else if(it<0)35.0 else 50.0}
  val momentumScore=when{rsiScore!=null&&macdScore!=null->rsiScore*0.65+macdScore*0.35;rsiScore!=null->rsiScore;else->macdScore}
  val patternScore=context?.let{c->
   val direction=c.patternDirection?.lowercase(Locale.US)
   val status=c.patternStatus?.lowercase(Locale.US).orEmpty()
   val base=when{status.contains("breakout")||status.contains("breakdown")->88.0;status.contains("ready")->70.0;status.contains("detected")->55.0;status.contains("negated")||status.contains("invalidated")->15.0;else->null}
   if(base==null||direction==null)null else if(direction=="bullish")base else if(direction=="bearish")100.0-base else 50.0
  }
  val factors=listOf(40 to flowScore,25 to technicalScore,15 to momentumScore,20 to patternScore).filter{it.second!=null}
  val availableWeight=factors.sumOf{it.first}
  if(availableWeight==0)return emptyList()
  val directionalScore=factors.sumOf{it.first*it.second!!}/availableWeight
  val chainBias=when{flowScore==null->"Neutral";chainScore>=58.0->"Bullish";chainScore<=42.0->"Bearish";else->"Neutral"}
  val technicalBias=when{technicalScore==null->"Unavailable";technicalScore>=58.0->"Bullish";technicalScore<=42.0->"Bearish";else->"Neutral"}
  val patternBias=context?.patternDirection?.lowercase(Locale.US)?.let{when(it){"bullish"->"Bullish";"bearish"->"Bearish";else->"Neutral"}}?:"Unavailable"
  val directionalVotes=listOf(chainBias,technicalBias,patternBias).filter{it=="Bullish"||it=="Bearish"}.distinct()
  val hasConflict=directionalVotes.size>1
  val bias=when{hasConflict->"Neutral / conflicting signals";directionalScore>=58.0->"Bullish";directionalScore<=42.0->"Bearish";else->"Neutral / mixed"}
  val picks=when(bias){
   "Bullish"->listOf("Bull Call Debit Spread" to "Bullish directional structure with defined debit risk.","Bull Put Credit Spread" to "Bullish-to-neutral defined-risk credit structure.","Long Call" to "Directional bullish alternative; the full premium paid is at risk.")
   "Bearish"->listOf("Bear Put Debit Spread" to "Bearish directional structure with defined debit risk.","Bear Call Credit Spread" to "Bearish-to-neutral defined-risk credit structure.","Long Put" to "Directional bearish alternative; the full premium paid is at risk.")
   else->listOf(
    "Iron Condor" to "Range-bound defined-risk structure; Not checked against historical evidence here; review separately.",
    "Iron Butterfly" to "Tighter range-bound defined-risk structure; Not checked against historical evidence here; review separately.",
    "Long Straddle" to "Volatility-expansion structure; Not checked against historical evidence here; review separately.",
    "Long Strangle" to "Lower-debit volatility-expansion structure; Not checked against historical evidence here; review separately."
   )
  }
  fun marketRow(strike:Double,right:String):Side?{
   val row=rows.minByOrNull{abs(it.strike-strike)}?:return null
   return if(right=="CE")row.call else row.put
  }
  fun liquidity(strategy:OptionsStrategy):Pair<Double,String>{
   val spreads=mutableListOf<Double>();val notes=mutableListOf<String>()
   strategy.legs.forEach{leg->
    val m=marketRow(leg.strike,leg.right)
    if(m!=null&&m.bid>0&&m.ask>=m.bid){
     val mid=(m.bid+m.ask)/2.0
     if(mid>0)spreads+=((m.ask-m.bid)/mid*100.0)
    }
    if(m==null||m.volume<=0)notes+="₹"+String.format(Locale.US,"%.0f",leg.strike)+" "+leg.right+" has no reported volume"
   }
   val avg=spreads.average().takeIf{spreads.isNotEmpty()}?:Double.NaN
   val penalty=if(avg.isFinite())when{avg<=2.0->0.0;avg<=5.0->5.0;avg<=10.0->12.0;else->22.0}else 12.0
   val note=(if(avg.isFinite())"Average bid–ask spread "+String.format(Locale.US,"%.1f%%",avg) else "Bid–ask spread unavailable")+
    (if(notes.isNotEmpty())" · "+notes.distinct().joinToString("; ") else "")
   return penalty to note
  }
  return picks.mapNotNull{(name,why)->
   val strategy=buildStrategy(name,chain,spot,lotSize,1)?:return@mapNotNull null
   if(!isEconomicallyViable(strategy))return@mapNotNull null
   val (liquidityPenalty,liquidityNote)=liquidity(strategy)
   val conviction=when{
    hasConflict->min(30.0,100.0-2*abs(directionalScore-50.0))
    bias=="Bullish"->directionalScore
    bias=="Bearish"->100.0-directionalScore
    else->100.0-2*abs(directionalScore-50.0)
   }
   val score=(conviction-liquidityPenalty).toInt().coerceIn(0,100)
   val (maxProfit,maxLoss)=expiryExtrema(strategy)
   val rr=if(maxLoss<0&&maxProfit>0)maxProfit/abs(maxLoss) else 0.0
   val payoffNote="Expiry payoff · max profit "+(if(hasUnlimitedUpside(strategy))"unlimited" else String.format(Locale.US,"₹%,.0f",maxProfit))+
    " · max loss "+(if(hasUnlimitedLoss(strategy))"unlimited" else String.format(Locale.US,"₹%,.0f",maxLoss))+
    (if(rr>0)" · range-based reward/risk "+String.format(Locale.US,"%.2f",rr)+"x" else "")
   val evidence=buildString{
    append("Multi-factor score ").append(score).append("/100 · data coverage ").append(availableWeight).append("/100 weight. ")
    append("Option-chain score ").append(String.format(Locale.US,"%.0f",chainScore)).append("/100")
    if(technicalScore!=null)append(" · underlying trend ").append(String.format(Locale.US,"%.0f",technicalScore)).append("/100")
    if(momentumScore!=null)append(" · momentum ").append(String.format(Locale.US,"%.0f",momentumScore)).append("/100")
    if(context?.patternName!=null)append(" · chart pattern ").append(context.patternName).append(" (").append(context.patternStatus).append(", quality ").append(context.patternQuality?:0).append("/100)")
   }
   val rationale=(if(hasConflict)"Underlying and option-flow signals disagree. Wait for confirmation before taking a directional view. " else why+" ")+ "Option-flow bias "+chainBias+" · Full-chain PCR "+String.format(Locale.US,"%.2f",pcr)+" (context only; not a standalone bearish signal)"+
    (context?.let{" · Underlying "+it.trendLabel+(it.rsi14?.let{" · RSI "+String.format(Locale.US,"%.1f",it)}?:"")+(it.adx14?.let{" · ADX "+String.format(Locale.US,"%.1f",it)}?:"")}?: " · Underlying technical context unavailable")+
    (context?.patternName?.let{" · Pattern: "+it+" "+(context.patternDirection?: "")+" "+(context.patternStatus?: "")}?: " · No fresh chart-pattern signal available")
   val risk="Score ranks evidence, not probability. SELL legs use bid and BUY legs use ask where available; missing quotes fall back to LTP. Slippage, taxes and exchange margin are not modelled."
   OptionsRecommendation(name,bias,rationale+"\n"+evidence,risk,strategy,score,(availableWeight).coerceIn(0,100),liquidityNote,payoffNote)
  }.sortedByDescending{it.score}
 }
 fun backtest(candles:List<OptionCandle>,interval:String,contract:String,expiry:String):String{
  val bars=candles.sortedBy{it.timestamp}.filter{it.open>0&&it.close>0&&it.high>0&&it.low>0&&it.high>=it.low}
  if(bars.size<2)throw IllegalStateException("At least two valid option candles are required; received "+bars.size+".")
  val first=bars.first();val last=bars.last()
  val move=(last.close/first.open-1.0)*100.0
  var peak=first.high;var drawdown=0.0
  bars.forEach{bar->peak=max(peak,bar.high);if(peak>0)drawdown=max(drawdown,(peak-bar.low)/peak)}
  val returns=bars.map{it.close}.zipWithNext().mapNotNull{(a,b)->if(a>0&&b>0)b/a-1 else null}
  val mean=returns.average().takeIf{it.isFinite()}?:0.0
  val volatility=if(returns.size>1)kotlin.math.sqrt(returns.sumOf{(it-mean)*(it-mean)}/(returns.size-1))*100 else 0.0
  val averageVolume=bars.map{it.volume}.filter{it>0}.average().takeIf{it.isFinite()}?:0.0
  val oi=bars.filter{it.openInterest>0}
  val takeaway=when{
   move>0->"Premium appreciated over this sample; this alone does not prove a repeatable edge."
   move<0->"Premium depreciated over this sample; a long-premium position faced adverse direction."
   else->"Premium was broadly unchanged over this sample."
  }
  return "CONTRACT REVIEW · "+contract+" · "+expiry+" · "+interval+
   "\n"+bars.size+" actual candles · "+first.timestamp+" to "+last.timestamp+
   "\nPremium change "+String.format(Locale.US,"%+.1f%%",move)+" · Range ₹"+
   String.format(Locale.US,"%.2f",bars.minOf{it.low})+"–₹"+String.format(Locale.US,"%.2f",bars.maxOf{it.high})+
   "\nIntrabar drawdown "+String.format(Locale.US,"%.1f%%",drawdown*100)+" · Candle volatility "+String.format(Locale.US,"%.1f%%",volatility)+
   "\n"+takeaway+
   "\nVolume "+(if(averageVolume>0)String.format(Locale.US,"%.0f avg",averageVolume) else "not reported")+
   " · OI "+(if(oi.isNotEmpty())String.format(Locale.US,"%.0f → %.0f",oi.first().openInterest,oi.last().openInterest) else "not supplied")+
   "\nHistorical IV/Greeks · not supplied by this candle endpoint."+
   "\n\n"+HistoricalStrategyValidator.analyse(bars)+
   "\n\nDATA LIMITATION · Actual expired-contract OHLC; estimated 0.15% execution friction. This is a single-contract premium-trend validation, not a full replay of historical option-chain recommendations."
 }
}
