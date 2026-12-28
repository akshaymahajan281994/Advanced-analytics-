package com.akshay.nseema

import org.json.JSONArray
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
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

data class OptionsRecommendation(val name:String,val bias:String,val rationale:String,val riskNote:String,val strategy:OptionsStrategy)

 fun buildStrategy(name:String,chain:JSONArray,spot:Double,lotSize:Int,lots:Int):OptionsStrategy?{
  if(spot<=0||lotSize<=0||lots<=0)return null
  val rows=(0 until chain.length()).mapNotNull{chain.optJSONObject(it)}.map{Triple(it.optDouble("strike_price"),it.optJSONObject("call_options"),it.optJSONObject("put_options"))}.filter{it.first>0}.sortedBy{it.first}
  if(rows.isEmpty())return null
  val atm=rows.indices.minByOrNull{abs(rows[it].first-spot)}?:return null
  fun leg(i:Int,right:String,action:String):OptionsLeg?{
   val row=rows.getOrNull(i)?:return null
   val option=if(right=="CE")row.second else row.third
   val premium=option?.optJSONObject("market_data")?.optDouble("ltp",0.0)?:0.0
   if(premium<=0||!premium.isFinite())return null
   return OptionsLeg(right,action,row.first,premium,lots,lotSize)
  }
  val legs:List<OptionsLeg> = when(name){
   "Long Call"->listOfNotNull(leg(atm,"CE","BUY"))
   "Long Put"->listOfNotNull(leg(atm,"PE","BUY"))
   "Bull Call Spread"->listOfNotNull(leg(atm,"CE","BUY"),leg(atm+1,"CE","SELL")).takeIf{it.size==2}?:return null
   "Bear Put Spread"->listOfNotNull(leg(atm,"PE","BUY"),leg(atm-1,"PE","SELL")).takeIf{it.size==2}?:return null
   "Long Straddle"->listOfNotNull(leg(atm,"CE","BUY"),leg(atm,"PE","BUY")).takeIf{it.size==2}?:return null
   "Long Strangle"->listOfNotNull(leg(atm-1,"PE","BUY"),leg(atm+1,"CE","BUY")).takeIf{it.size==2}?:return null
   "Iron Condor"->listOfNotNull(leg(atm-2,"PE","BUY"),leg(atm-1,"PE","SELL"),leg(atm+1,"CE","SELL"),leg(atm+2,"CE","BUY")).takeIf{it.size==4}?:return null
   else->return null
  }
  if(legs.map{it.strike}.distinct().size!=legs.size&&legs.size>1)return null
  return OptionsStrategy(name,legs,spot)
 }
 fun describe(s:OptionsStrategy,spot:Double):String{
  val points=(0..600).map{spot*(0.55+it*0.0015)}
  val pnls=points.map{s.pnl(it)}
  val best=pnls.maxOrNull()?:0.0;val worst=pnls.minOrNull()?:0.0
  val be=points.indices.filter{it>0&&pnls[it-1]*pnls[it]<=0}.map{points[it]}
  val legs=s.legs.joinToString("\n"){it.action+" "+it.right+" "+String.format(Locale.US,"%.0f",it.strike)+" · premium "+String.format(Locale.US,"%.2f",it.premium)+" · "+it.lots+" lot(s)"}
  fun rupee(v:Double)=String.format(Locale.US,"₹%,.2f",v)
  return "Spot · "+rupee(spot)+"\nLot size · "+s.legs.first().lotSize+"\n\nLEGS\n"+legs+"\n\nMax profit in displayed range · "+rupee(best)+"\nMax loss in displayed range · "+rupee(worst)+"\nBreakeven estimate · "+(if(be.isEmpty())"Not found" else be.joinToString(" / "){rupee(it)})+"\n\nExpiry payoff estimate before brokerage, taxes and slippage. Range-based max profit/loss is not a broker margin estimate."
 }

 fun recommend(chain:JSONArray,spot:Double,lotSize:Int):List<OptionsRecommendation>{
  if(chain.length()==0||spot<=0||lotSize<=0)return emptyList()
  val rows=(0 until chain.length()).mapNotNull{chain.optJSONObject(it)}.sortedBy{it.optDouble("strike_price")}
  val callWriting=rows.sumOf{r->val m=r.optJSONObject("call_options")?.optJSONObject("market_data");val oi=m?.optDouble("oi",0.0)?:0.0;val prev=m?.optDouble("prev_oi",oi)?:oi;val ltp=m?.optDouble("ltp",0.0)?:0.0;val close=m?.optDouble("close_price",0.0)?:0.0;if(oi>prev&&close>0&&ltp<close)oi-prev else 0.0}
  val putWriting=rows.sumOf{r->val m=r.optJSONObject("put_options")?.optJSONObject("market_data");val oi=m?.optDouble("oi",0.0)?:0.0;val prev=m?.optDouble("prev_oi",oi)?:oi;val ltp=m?.optDouble("ltp",0.0)?:0.0;val close=m?.optDouble("close_price",0.0)?:0.0;if(oi>prev&&close>0&&ltp<close)oi-prev else 0.0}
  val callUnwind=rows.sumOf{r->val m=r.optJSONObject("call_options")?.optJSONObject("market_data");val oi=m?.optDouble("oi",0.0)?:0.0;val prev=m?.optDouble("prev_oi",oi)?:oi;if(oi<prev)prev-oi else 0.0}
  val putUnwind=rows.sumOf{r->val m=r.optJSONObject("put_options")?.optJSONObject("market_data");val oi=m?.optDouble("oi",0.0)?:0.0;val prev=m?.optDouble("prev_oi",oi)?:oi;if(oi<prev)prev-oi else 0.0}
  val callOi=rows.sumOf{it.optJSONObject("call_options")?.optJSONObject("market_data")?.optDouble("oi",0.0)?:0.0}
  val putOi=rows.sumOf{it.optJSONObject("put_options")?.optJSONObject("market_data")?.optDouble("oi",0.0)?:0.0}
  val pcr=if(callOi>0)putOi/callOi else 1.0
  val bullScore=(putWriting+callUnwind)*(if(pcr>1.0)1.15 else 1.0)
  val bearScore=(callWriting+putUnwind)*(if(pcr<1.0)1.15 else 1.0)
  val bias=when{bullScore>bearScore*1.2->"Bullish";bearScore>bullScore*1.2->"Bearish";else->"Neutral / mixed"}
  val picks=when(bias){
   "Bullish"->listOf("Bull Call Spread" to "Put-side writing / call unwinding and PCR support a bullish positioning bias.","Long Call" to "Directional bullish alternative; premium paid is at risk.")
   "Bearish"->listOf("Bear Put Spread" to "Call-side writing / put unwinding and PCR support a bearish positioning bias.","Long Put" to "Directional bearish alternative; premium paid is at risk.")
   else->listOf("Iron Condor" to "Mixed positioning suggests a range setup; defined wings cap expiry payoff risk.","Long Straddle" to "Alternative volatility expansion setup if the underlying makes a sufficiently large move.")
  }
  return picks.mapNotNull{(name,why)->
   val strategy=buildStrategy(name,chain,spot,lotSize,1)?:return@mapNotNull null
   val confidence=when{abs(bullScore-bearScore)>max(100.0,(bullScore+bearScore)*0.25)->"Stronger chain alignment";else->"Moderate / mixed chain alignment"}
   OptionsRecommendation(name,bias,why+" PCR "+String.format(Locale.US,"%.2f",pcr)+". "+confidence+".", "Defined-risk payoff at expiry; premiums, liquidity, gap risk and slippage still matter.",strategy)
  }
 }
 fun backtest(candles:List<OptionCandle>,interval:String,contract:String,expiry:String):String{
  val bars=candles.sortedBy{it.timestamp}.filter{it.open>0&&it.close>0}
  if(bars.size<60)throw IllegalStateException("At least 60 valid option candles are required; received "+bars.size+".")
  val closes=bars.map{it.close}
  fun ema(end:Int,n:Int):Double{if(end+1<n)return 0.0;var v=closes[end+1-n];val a=2.0/(n+1);for(i in end+2-n..end)v=a*closes[i]+(1-a)*v;return v}
  data class Trade(val pct:Double)
  val trades=mutableListOf<Trade>();var entry:Double?=null;val friction=0.0015
  for(i in 50 until bars.lastIndex){
   val f=ema(i,20);val s=ema(i,50);val pf=ema(i-1,20);val ps=ema(i-1,50)
   if(entry==null&&pf<=ps&&f>s)entry=bars[i+1].open*(1+friction)
   else if(entry!=null&&pf>=ps&&f<s){val exit=bars[i+1].open*(1-friction);trades.add(Trade((exit/entry-1)*100));entry=null}
  }
  if(entry!=null)trades.add(Trade((bars.last().close*(1-friction)/entry-1)*100))
  if(trades.isEmpty())throw IllegalStateException("No completed EMA 20/50 crossover trades in the returned option history.")
  fun stats(list:List<Trade>):String{
   if(list.isEmpty())return "Insufficient out-of-sample trades"
   val win=list.filter{it.pct>0};val loss=list.filter{it.pct<=0};val gw=win.sumOf{it.pct};val gl=kotlin.math.abs(loss.sumOf{it.pct})
   val pf=if(gl>0)gw/gl else Double.POSITIVE_INFINITY
   var eq=1.0;var peak=1.0;var dd=0.0
   list.forEach{eq*=1+it.pct/100;peak=max(peak,eq);dd=max(dd,(peak-eq)/peak)}
   return "Trades "+list.size+" · Win rate "+String.format(Locale.US,"%.1f%%",win.size*100.0/list.size)+"\nNet compounded "+String.format(Locale.US,"%+.2f%%",(eq-1)*100)+" · Profit factor "+(if(pf.isInfinite())"∞" else String.format(Locale.US,"%.2f",pf))+" · Max drawdown "+String.format(Locale.US,"%.2f%%",dd*100)
  }
  val split=max(1,(trades.size*0.7).toInt());val train=trades.take(split);val test=trades.drop(split)
  val random=Random(227);val sims=10000;val samples=DoubleArray(sims)
  repeat(sims){i->var eq=1.0;repeat(trades.size){eq*=1+trades[random.nextInt(trades.size)].pct/100};samples[i]=(eq-1)*100}
  samples.sort()
  return "Contract · "+contract+"\nExpiry · "+expiry+" · Interval · "+interval+"\nCandles · "+bars.size+" · "+bars.first().timestamp+" to "+bars.last().timestamp+"\n\nWALK-FORWARD TRAIN (first 70%)\n"+stats(train)+"\n\nOUT-OF-SAMPLE TEST (last 30%)\n"+stats(test)+"\n\nMONTE CARLO · 10,000 bootstrap paths\n5th percentile "+String.format(Locale.US,"%+.2f%%",samples[499])+" · Median "+String.format(Locale.US,"%+.2f%%",samples[5000])+" · 95th percentile "+String.format(Locale.US,"%+.2f%%",samples[9499])+"\n\nLong-option premium only · EMA 20/50 on completed candles · next-candle open execution · estimated 0.15% friction per side. Bootstrap resamples trade returns, not option-price paths. Historical results are not predictive."
 }
}
