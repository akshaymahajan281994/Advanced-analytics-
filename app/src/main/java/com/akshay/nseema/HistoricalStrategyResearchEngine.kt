package com.akshay.nseema

import java.util.Locale
import kotlin.math.abs

/**
 * Walk-forward selector for multi-leg structures.
 * Each expiry is split chronologically; strategy selection sees only the first 70%.
 * The later 30% is used solely to evaluate the training-selected structure.
 */
object HistoricalStrategyResearchEngine {
 data class ExpirySample(
  val expiry:String,val timeframe:String,
  val underlying:List<OptionCandle>,
  val contracts:List<HistoricalOptionsReplayEngine.ContractSeries>
 )
 data class Evidence(
  val strategy:String,val timeframe:String,val expiries:Int,val trades:Int,
  val wins:Int,val losses:Int,val winRate:Double,val expectancy:Double,
  val profitFactor:Double,val netPnl:Double,val maxDrawdown:Double,
  val verdict:String
 )
 data class Report(val evidence:List<Evidence>,val selectedByExpiry:List<String>,val notes:String)

 private data class Aggregate(var expiries:Int=0,val trades:MutableList<HistoricalOptionsReplayEngine.ReplayTrade> = mutableListOf())

 fun validate(samples:List<ExpirySample>):Report{
  val aggregates=linkedMapOf<String,Aggregate>()
  val selected=mutableListOf<String>()
  samples.sortedWith(compareBy<ExpirySample>{it.expiry}.thenBy{it.timeframe}).forEach{sample->
   val bars=sample.underlying.sortedBy{it.timestamp}
   if(bars.size<100||sample.contracts.size<2)return@forEach
   val split=(bars.size*0.70).toInt().coerceIn(60,bars.lastIndex-1)
   val splitTime=bars[split].timestamp
   val replay=runCatching{HistoricalOptionsReplayEngine.replay(sample.expiry,sample.timeframe,bars,sample.contracts,1)}.getOrNull()?:return@forEach
   val training=replay.trades.filter{it.entryTime<splitTime&&it.exitTime<splitTime}
   val holdout=replay.trades.filter{it.entryTime>=splitTime}
   val trainByStrategy=training.groupBy{it.strategy}.mapValues{(_,trades)->metrics(trades)}
   val best=trainByStrategy.filterValues{it.first>=3}.maxByOrNull{(_,m)->
    val expectancy=m.second
    val pf=m.third.coerceAtMost(4.0)
    expectancy*0.7+pf*0.3
   }?.key ?: return@forEach
   val tested=holdout.filter{it.strategy==best}
   if(tested.isEmpty())return@forEach
   val key=sample.timeframe+" · "+best
   val agg=aggregates.getOrPut(key){Aggregate()}
   agg.expiries++;agg.trades.addAll(tested)
   selected+="${sample.expiry} · ${sample.timeframe} → ${best} · holdout ${tested.size}"
  }
  val evidence=aggregates.map{(key,agg)->
   val split=key.indexOf(" · ");val timeframe=key.substring(0,split);val strategy=key.substring(split+3)
   val m=metrics(agg.trades)
   val verdict=when{
    agg.expiries<4->"INSUFFICIENT EXPIRY COVERAGE"
    agg.trades.size<20->"LOW SAMPLE · exploratory only"
    m.second<=0.0||m.third<=1.0->"NO DEMONSTRATED EDGE"
    else->"POSITIVE HOLDOUT EVIDENCE · not a forecast"
   }
   Evidence(strategy,timeframe,agg.expiries,m.first,m.fourth,m.fifth,m.sixth,m.second,m.third,m.seventh,m.eighth,verdict)
  }.sortedWith(compareByDescending<Evidence>{it.expectancy}.thenByDescending{it.profitFactor})
  return Report(evidence,selected,
   "Walk-forward method: within each expiry, strategy selection uses only the first 70% of underlying history and completed replay trades. The selected structure is measured on trades entered in the later 30%. Expiries with fewer than three training trades for every structure or no holdout trades are excluded. Results are multi-leg structure benchmarks, not calibrated probabilities. Execution marks are actual synchronized option OHLC closes with conservative missing-data handling and estimated friction.")
 }

 /** count, expectancy, PF, wins, losses, win rate, net, max drawdown */
 private fun metrics(trades:List<HistoricalOptionsReplayEngine.ReplayTrade>):Triple<Int,Double,Double>{
  val n=trades.size
  if(n==0)return Triple(0,0.0,0.0)
  val wins=trades.filter{it.pnl>0};val losses=trades.filter{it.pnl<0}
  val gw=wins.sumOf{it.pnl};val gl=abs(losses.sumOf{it.pnl})
  val pf=if(gl>0)gw/gl else if(gw>0)Double.POSITIVE_INFINITY else 0.0
  return Triple(n,trades.map{it.pnl}.average(),pf)
 }
 private fun fullMetrics(trades:List<HistoricalOptionsReplayEngine.ReplayTrade>):List<Double>{
  val base=metrics(trades);val wins=trades.count{it.pnl>0};val losses=trades.count{it.pnl<0}
  var equity=0.0;var peak=0.0;var dd=0.0
  trades.sortedBy{it.exitTime}.forEach{equity+=it.pnl;peak=maxOf(peak,equity);dd=maxOf(dd,peak-equity)}
  return listOf(base.first.toDouble(),base.second,base.third,wins.toDouble(),losses.toDouble(),
   if(trades.isEmpty())0.0 else wins*100.0/trades.size,trades.sumOf{it.pnl},dd)
 }
 private fun max(a:Double,b:Double)=if(a>b)a else b

 fun format(report:Report):String{
  if(report.evidence.isEmpty())return "HISTORICAL STRATEGY RESEARCH · INSUFFICIENT SYNCHRONIZED DATA\nNo strategy met the minimum training and holdout requirements. No strategy should be recommended from this sample.\n\n"+report.notes
  val rows=report.evidence.joinToString("\n\n"){e->
   e.strategy+" · "+e.timeframe+"\nExpiries "+e.expiries+" · Holdout trades "+e.trades+
    " · Win rate "+String.format(Locale.US,"%.1f",e.winRate)+"%"+
    "\nExpectancy ₹"+String.format(Locale.US,"%.2f",e.expectancy)+" · PF "+(if(e.profitFactor.isInfinite())"∞" else String.format(Locale.US,"%.2f",e.profitFactor))+
    " · Net ₹"+String.format(Locale.US,"%.2f",e.netPnl)+" · Max DD ₹"+String.format(Locale.US,"%.2f",e.maxDrawdown)+
    "\n"+e.verdict
  }
  return "WALK-FORWARD MULTI-LEG STRATEGY RESULTS\n"+rows+
   "\n\nSELECTED PER EXPIRY\n"+report.selectedByExpiry.joinToString("\n")+
   "\n\n"+report.notes
 }
}
