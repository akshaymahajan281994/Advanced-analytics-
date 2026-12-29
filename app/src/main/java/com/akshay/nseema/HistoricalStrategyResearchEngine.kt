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
 private data class Config(val target:Double,val stop:Double,val hold:Int)
 private data class Candidate(val strategy:String,val config:Config,val score:Double,val replay:HistoricalOptionsReplayEngine.Summary)

 fun validate(samples:List<ExpirySample>):Report{
  val aggregates=linkedMapOf<String,Aggregate>()
  val selected=mutableListOf<String>()
  samples.sortedWith(compareBy<ExpirySample>{it.expiry}.thenBy{it.timeframe}).forEach{sample->
   val bars=sample.underlying.sortedBy{it.timestamp}
   val slowPeriod=if(sample.timeframe.equals("POSITIONAL",true))20 else 50
   if(bars.size<slowPeriod+20||sample.contracts.size<4)return@forEach
   val split=(bars.size*0.70).toInt().coerceIn(slowPeriod+5,bars.lastIndex-1)
   val splitTime=bars[split].timestamp
   val configs=listOf(Config(0.75,0.50,8),Config(1.0,0.60,12),Config(1.5,0.75,16))
   val candidates=mutableListOf<Candidate>()
   configs.forEach{config->
    val replay=runCatching{HistoricalOptionsReplayEngine.replay(sample.expiry,sample.timeframe,bars,sample.contracts,1,config.target,config.stop,config.hold)}.getOrNull()?:return@forEach
    val training=replay.trades.filter{it.entryTime<splitTime&&it.exitTime<splitTime}
    val trainByStrategy=training.groupBy{it.strategy}.mapValues{(_,trades)->metrics(trades)}
    // Require a meaningful training sample before selecting any structure.
    trainByStrategy.filterValues{it.first>=3}.forEach{(strategy,m)->
     val score=m.second*0.7+m.third.coerceAtMost(4.0)*0.3
     candidates+=Candidate(strategy,config,score,replay)
    }
   }
   val best=candidates.maxByOrNull{it.score}?:return@forEach
   val tested=best.replay.trades.filter{it.strategy==best.strategy&&it.entryTime>=splitTime}
   if(tested.isEmpty())return@forEach
   val key=sample.timeframe+" · "+best.strategy
   val agg=aggregates.getOrPut(key){Aggregate()}
   agg.expiries++;agg.trades.addAll(tested)
   selected+=sample.expiry+" · "+sample.timeframe+" → "+best.strategy+" · target "+best.config.target+"R / stop "+best.config.stop+"R / hold "+best.config.hold+" bars · holdout "+tested.size
  }
  val evidence=aggregates.map{(key,agg)->
   val split=key.indexOf(" · ");val timeframe=key.substring(0,split);val strategy=key.substring(split+3)
   val m=fullMetrics(agg.trades)
   val verdict=when{
    agg.expiries<4->"INSUFFICIENT EXPIRY COVERAGE"
    agg.trades.size<20->"LOW SAMPLE · exploratory only"
    m[1]<=0.0||m[2]<=1.0->"NO DEMONSTRATED EDGE"
    else->"POSITIVE HOLDOUT EVIDENCE · not a forecast"
   }
   Evidence(strategy,timeframe,agg.expiries,m[0].toInt(),m[3].toInt(),m[4].toInt(),m[5],m[1],m[2],m[6],m[7],verdict)
  }.sortedWith(compareByDescending<Evidence>{it.expectancy}.thenByDescending{it.profitFactor})
  return Report(evidence,selected,
   "Walk-forward method: within each expiry, strategy selection uses only the first 70% of underlying history and completed replay trades. The selected structure and risk parameters are measured on trades entered in the later 30%. Intraday uses EMA20/50; positional uses EMA10/20 to respect the shorter life of expired contracts. Structures with fewer than three completed training trades or no holdout trades are excluded for both timeframes. Results are multi-leg structure benchmarks, not calibrated probabilities. Execution marks are actual synchronized option OHLC closes with conservative missing-data handling and estimated friction.")
 }

 /** count, expectancy, PF, wins, losses, win rate, net, max drawdown */
 private fun metrics(trades:List<HistoricalOptionsReplayEngine.ReplayTrade>):Triple<Int,Double,Double>{
  val n=trades.size
  if(n==0)return Triple(0,0.0,0.0)
  val wins=trades.filter{it.pnl>0};val losses=trades.filter{it.pnl<0}
  val gw=wins.sumOf{it.pnl};val gl=abs(losses.sumOf{it.pnl})
  val pf=if(gl>0)gw/gl else if(gw>0)Double.POSITIVE_INFINITY else 0.0
  return Triple(n,trades.map{it.returnOnRiskPct}.average(),pf)
 }
 private fun fullMetrics(trades:List<HistoricalOptionsReplayEngine.ReplayTrade>):List<Double>{
  val base=metrics(trades);val wins=trades.count{it.pnl>0};val losses=trades.count{it.pnl<0}
  var equity=0.0;var peak=0.0;var dd=0.0
  trades.sortedBy{it.exitTime}.forEach{equity+=it.pnl;peak=maxOf(peak,equity);dd=maxOf(dd,peak-equity)}
  val holdoutExpectancy=if(trades.isEmpty())0.0 else trades.map{it.pnl}.average()
  return listOf(base.first.toDouble(),holdoutExpectancy,base.third,wins.toDouble(),losses.toDouble(),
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
