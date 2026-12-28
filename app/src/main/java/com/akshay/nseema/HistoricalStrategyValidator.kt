package com.akshay.nseema

import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.random.Random

/** Tests a transparent EMA20/50 long-premium rule on actual expired option OHLC.
 * This is not a replay of the full live multi-leg engine: historical chain snapshots are unavailable. */
object HistoricalStrategyValidator {
 data class Trade(val entryIndex:Int,val exitIndex:Int,val entry:Double,val exit:Double,val pct:Double,val mfe:Double,val mae:Double,val exitReason:String="OTHER")
 data class ComparableEvidence(val expiries:Int,val trades:Int,val targetFirst:Int,val stopFirst:Int,val otherExits:Int,val targetPct:Double,val stopPct:Double,val expectancyPct:Double,val profitFactor:Double,val verdict:String)
 data class Result(val target:Double,val stop:Double,val trades:List<Trade>,val win:Double,val expectancy:Double,val pf:Double,val dd:Double,val hold:Double,val mfe:Double,val mae:Double,val net:Double)

 private fun ema(v:List<Double>,end:Int,n:Int):Double {
  if(end+1<n)return Double.NaN
  var x=v[end+1-n];val a=2.0/(n+1.0)
  for(i in end+2-n..end)x=a*v[i]+(1-a)*x
  return x
 }
 private fun run(b:List<OptionCandle>,target:Double,stop:Double,start:Int=50,end:Int=b.lastIndex):List<Trade>{
  val c=b.map{it.close};val out=mutableListOf<Trade>();var entry:Double?=null;var ei=-1;var hi=0.0;var lo=Double.POSITIVE_INFINITY
  val friction=0.0015
  fun close(i:Int,raw:Double,reason:String){val e=entry?:return;val x=raw*(1-friction);out+=Trade(ei,i,e,x,(x/e-1)*100,(hi/e-1)*100,(lo/e-1)*100,reason);entry=null;ei=-1;hi=0.0;lo=Double.POSITIVE_INFINITY}
  for(i in max(50,start)..end){
   val pf=ema(c,i-1,20);val ps=ema(c,i-1,50);val f=ema(c,i,20);val s=ema(c,i,50);val bar=b[i]
   if(entry==null){
    if(i<end&&pf.isFinite()&&ps.isFinite()&&f.isFinite()&&s.isFinite()&&pf<=ps&&f>s){
     val fill=b[i+1].open*(1+friction)
     if(fill>0&&fill.isFinite()){entry=fill;ei=i+1;hi=b[i+1].high;lo=b[i+1].low}
    }
   }else{
    val e=entry!!;hi=max(hi,bar.high);lo=minOf(lo,bar.low)
    val stopPrice=e*(1-stop);val targetPrice=e*(1+target)
    // Conservative fill: if both target and stop are touched in one candle, assume stop first.
    when{bar.low<=stopPrice->close(i,minOf(bar.open,stopPrice),"STOP");bar.high>=targetPrice->close(i,max(bar.open,targetPrice),"TARGET");i<end&&pf>=ps&&f<s->close(i+1,b[i+1].open,"SIGNAL EXIT")}
   }
  }
  if(entry!=null)close(end,b[end].close,"END OF SAMPLE")
  return out
 }
 private fun stats(t:Double,s:Double,trades:List<Trade>):Result{
  val wins=trades.filter{it.pct>0};val losses=trades.filter{it.pct<=0}
  val gw=wins.sumOf{it.pct};val gl=abs(losses.sumOf{it.pct})
  val pf=if(gl>0)gw/gl else if(gw>0)Double.POSITIVE_INFINITY else 0.0
  var eq=1.0;var peak=1.0;var dd=0.0
  trades.forEach{eq*=1+it.pct/100;peak=max(peak,eq);dd=max(dd,(peak-eq)/peak)}
  return Result(t*100,s*100,trades,wins.size*100.0/trades.size,trades.map{it.pct}.average(),pf,dd*100,
   trades.map{(it.exitIndex-it.entryIndex+1).toDouble()}.average(),trades.map{it.mfe}.average(),trades.map{it.mae}.average(),(eq-1)*100)
 }
 private fun f(v:Double)=String.format(Locale.US,"%.2f",v)
 private fun metrics(r:Result):String =
  "Trades "+r.trades.size+" · Win "+f(r.win)+"% · Expectancy "+(if(r.expectancy>=0) "+" else "")+f(r.expectancy)+"%/trade · PF "+(if(r.pf.isInfinite())"∞" else f(r.pf))+
  "\nNet "+(if(r.net>=0)"+" else "")+f(r.net)+"% · Max drawdown "+f(r.dd)+"% · Avg hold "+f(r.hold)+" bars"+
  "\nAvg favourable move "+f(r.mfe)+"% · Avg adverse move "+f(r.mae)+"%"

 fun analyse(input:List<OptionCandle>):String{
  val b=input.sortedBy{it.timestamp}.filter{it.open>0&&it.high>0&&it.low>0&&it.close>0&&it.high>=it.low&&it.high>=max(it.open,it.close)&&it.low<=minOf(it.open,it.close)}
  if(b.size<100)return "STRATEGY VALIDATION · INSUFFICIENT DATA\n"+b.size+" valid candles; at least 100 are required for EMA20/EMA50 warm-up plus a meaningful 70/30 chronological train/test split. No historical edge can be claimed."
  val configs=listOf(0.05 to 0.03,0.08 to 0.05,0.12 to 0.08)
  val split=(b.size*0.70).toInt().coerceIn(51,b.lastIndex-1)
  val train=configs.mapNotNull{(t,s)->run(b,t,s,50,split-1).takeIf{it.isNotEmpty()}?.let{stats(t,s,it)}}
  val test=configs.mapNotNull{(t,s)->run(b,t,s,split,b.lastIndex).takeIf{it.isNotEmpty()}?.let{stats(t,s,it)}}
  val selected=train.maxWithOrNull(compareBy<Result>{it.expectancy}.thenBy{it.pf})
  val held=selected?.let{best->test.firstOrNull{it.target==best.target&&it.stop==best.stop}}
  val verdict=when{
   held==null->"OUT-OF-SAMPLE INCONCLUSIVE · No holdout trades for the training-selected target/stop."
   held.trades.size<10->"LOW SAMPLE · Only "+held.trades.size+" holdout trades; results are exploratory, not reliable evidence."
   held.expectancy>0&&held.pf>1->"POSITIVE HISTORICAL RESULT · Holdout expectancy and profit factor were positive. Validate on more expiries."
   else->"NO DEMONSTRATED EDGE · Holdout results did not show positive expectancy and profit factor together."
  }
  val mc=if(held==null||held.trades.size<10)"Bootstrap skipped · at least 10 holdout trades required." else{
   val rng=Random(227);val samples=DoubleArray(5000){var eq=1.0;repeat(held.trades.size){eq*=1+held.trades[rng.nextInt(held.trades.size)].pct/100};(eq-1)*100}.sorted()
   "5,000 trade-resampling paths · 5th percentile "+f(samples[249])+"% · Median "+f(samples[2500])+"% · 95th percentile "+f(samples[4749])+"%"
  }
  return buildString{
   append("STRATEGY VALIDATION · ACTUAL OPTION PREMIUMS\n").append(verdict).append("\n\n")
   if(selected!=null)append("TRAINING SAMPLE · 70% · TARGET/STOP ").append(f(selected.target)).append("% / ").append(f(selected.stop)).append("%\n").append(metrics(selected)).append("\n\n")
   if(held!=null)append("OUT-OF-SAMPLE · 30%\n").append(metrics(held)).append("\n\n")
   append("RISK DISTRIBUTION\n").append(mc).append("\n\n")
   append("Method · EMA20/EMA50 bullish crossover on completed option candles; entry next candle open; target/stop checked against actual OHLC; stop assumed first if both touched; estimated 0.15% friction per side. Target/stop selected on training data, evaluated on later holdout. This tests a single long-premium rule, NOT every multi-leg Options Intelligence recommendation; historical option-chain snapshots are unavailable.")
  }
 }
 /**
  * Side/timeframe comparable premium evidence. Each expiry selects target/stop
  * on its first 70% only; the later 30% supplies all displayed outcomes.
  * This is an ATM long-premium EMA benchmark, not an exact multi-leg strategy match.
  */
 fun comparableEvidence(samples:List<Pair<String,List<OptionCandle>>>):ComparableEvidence{
  val configs=listOf(0.05 to 0.03,0.08 to 0.05,0.12 to 0.08)
  var expiries=0;val holdout=mutableListOf<Trade>()
  samples.sortedBy{it.first}.forEach{(_,input)->
   val b=input.sortedBy{it.timestamp}.filter{it.open>0&&it.high>0&&it.low>0&&it.close>0&&it.high>=it.low&&it.high>=max(it.open,it.close)&&it.low<=minOf(it.open,it.close)}
   if(b.size<100)return@forEach
   val split=(b.size*0.70).toInt().coerceIn(51,b.lastIndex-1)
   val train=configs.mapNotNull{(t,s)->run(b,t,s,50,split-1).takeIf{it.isNotEmpty()}?.let{stats(t,s,it)}}
   val best=train.maxWithOrNull(compareBy<Result>{it.expectancy}.thenBy{it.pf})?:return@forEach
   val tested=run(b,best.target/100.0,best.stop/100.0,split,b.lastIndex)
   if(tested.isNotEmpty()){expiries++;holdout.addAll(tested)}
  }
  val target=holdout.count{it.exitReason=="TARGET"}
  val stop=holdout.count{it.exitReason=="STOP"}
  val other=holdout.size-target-stop
  val wins=holdout.filter{it.pct>0};val losses=holdout.filter{it.pct<=0}
  val grossWin=wins.sumOf{it.pct};val grossLoss=abs(losses.sumOf{it.pct})
  val pf=if(grossLoss>0)grossWin/grossLoss else if(grossWin>0)Double.POSITIVE_INFINITY else 0.0
  val expectancy=holdout.map{it.pct}.average().takeIf{it.isFinite()}?:0.0
  val targetPct=if(holdout.isEmpty())0.0 else target*100.0/holdout.size
  val stopPct=if(holdout.isEmpty())0.0 else stop*100.0/holdout.size
  val verdict=when{
   expiries<6->"INSUFFICIENT EXPIRY COVERAGE"
   holdout.size<30->"LOW SAMPLE · exploratory only"
   expectancy>0&&pf>1.0->"POSITIVE BENCHMARK · not a forecast"
   else->"NO DEMONSTRATED EDGE"
  }
  return ComparableEvidence(expiries,holdout.size,target,stop,other,targetPct,stopPct,expectancy,pf,verdict)
 }

 /** Validate each expiry independently, then pool only its later holdout trades. */
 fun analyseAcrossExpiries(samples:List<Pair<String,List<OptionCandle>>>):String{
  if(samples.isEmpty())return "12-EXPIRY VALIDATION · No expiry data was available."
  val configs=listOf(0.05 to 0.03,0.08 to 0.05,0.12 to 0.08)
  val rows=mutableListOf<String>()
  val pooled=mutableListOf<Trade>()
  var tested=0
  samples.sortedBy{it.first}.forEach{(expiry,input)->
   val b=input.sortedBy{it.timestamp}.filter{it.open>0&&it.high>0&&it.low>0&&it.close>0&&it.high>=it.low&&it.high>=max(it.open,it.close)&&it.low<=minOf(it.open,it.close)}
   if(b.size<100){rows.add(expiry+" · INSUFFICIENT · "+b.size+" candles (100 required)");return@forEach}
   val split=(b.size*0.70).toInt().coerceIn(51,b.lastIndex-1)
   val train=configs.mapNotNull{(t,st)->run(b,t,st,50,split-1).takeIf{it.isNotEmpty()}?.let{stats(t,st,it)}}
   val selected=train.maxWithOrNull(compareBy<Result>{it.expectancy}.thenBy{it.pf})
   if(selected==null){rows.add(expiry+" · No training trades");return@forEach}
   val hold=run(b,selected.target/100.0,selected.stop/100.0,split,b.lastIndex)
   if(hold.isEmpty()){rows.add(expiry+" · No holdout trades · selected "+f(selected.target)+"/"+f(selected.stop)+"%");return@forEach}
   tested++;pooled.addAll(hold)
   val hr=stats(selected.target/100.0,selected.stop/100.0,hold)
   rows.add(expiry+" · "+hold.size+" holdout trades · target/SL "+f(selected.target)+"/"+f(selected.stop)+"% · expectancy "+(if(hr.expectancy>=0)"+" else "")+f(hr.expectancy)+"% · PF "+(if(hr.pf.isInfinite())"∞" else f(hr.pf)))
  }
  if(pooled.isEmpty())return "12-EXPIRY VALIDATION · INSUFFICIENT EVIDENCE\nNo expiry produced a usable out-of-sample trade set. Intraday 30-minute history is more likely to meet the sample requirement than daily history.\n\n"+rows.joinToString("\n")
  val combined=stats(0.0,0.0,pooled)
  val verdict=when{
   tested<6->"LIMITED COVERAGE · Only "+tested+" expiries produced holdout trades; do not infer a stable edge."
   pooled.size<30->"LOW TRADE COUNT · "+pooled.size+" pooled holdout trades across "+tested+" expiries; more evidence is required."
   combined.expectancy>0&&combined.pf>1->"POSITIVE AGGREGATE RESULT · Positive pooled holdout expectancy and profit factor; validate on unseen future expiries."
   else->"NO DEMONSTRATED EDGE · Aggregate holdout results do not show positive expectancy and profit factor together."
  }
  val mc=if(pooled.size<10)"Bootstrap skipped · fewer than 10 pooled holdout trades." else{
   val rng=Random(227);val samplesMc=DoubleArray(5000){var eq=1.0;repeat(pooled.size){eq*=1+pooled[rng.nextInt(pooled.size)].pct/100};(eq-1)*100}.sorted()
   "5,000 resampling paths · 5th percentile "+f(samplesMc[249])+"% · Median "+f(samplesMc[2500])+"% · 95th percentile "+f(samplesMc[4749])+"%"
  }
  return "12-EXPIRY STRATEGY VALIDATION · ACTUAL OPTION PREMIUMS\n"+verdict+
   "\nExpiries with holdout trades · "+tested+"/"+samples.size+" · Pooled holdout trades · "+pooled.size+
   "\n\nAGGREGATE OUT-OF-SAMPLE PERFORMANCE\n"+metrics(combined)+
   "\n\nEXPIRY-WISE RESULTS\n"+rows.joinToString("\n")+
   "\n\nRISK DISTRIBUTION\n"+mc+
   "\n\nEach expiry is split chronologically; target/stop is selected only on that expiry's earlier 70%, then tested on its later 30%. Actual OHLC, next-candle entry, stop-first assumption when both levels touch, and estimated 0.15% friction per side. This validates a single-contract EMA20/50 long-premium rule, not historical multi-leg recommendations."
 }

}
