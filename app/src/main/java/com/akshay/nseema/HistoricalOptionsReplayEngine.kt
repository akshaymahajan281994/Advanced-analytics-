package com.akshay.nseema

import java.time.LocalDate
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Event-driven historical replay over synchronized underlying and expired-option OHLC.
 * Premiums are always read from actual expired-contract candles. No synthetic chain rows,
 * historical bid/ask, or invented OI are created.
 */
object HistoricalOptionsReplayEngine {
    data class ContractSeries(val key:String,val right:String,val strike:Double,val lotSize:Int,val candles:List<OptionCandle>)
    data class LegFill(val right:String,val action:String,val strike:Double,val entry:Double,val exit:Double,val quantity:Int)
    data class ReplayTrade(
        val expiry:String,val timeframe:String,val strategy:String,val signal:String,
        val entryTime:String,val exitTime:String,val entrySpot:Double,val exitSpot:Double,
        val legs:List<LegFill>,val pnl:Double,val returnOnRiskPct:Double,val exitReason:String
    )
    data class Summary(
        val expiry:String,val timeframe:String,val trades:List<ReplayTrade>,
        val totalPnl:Double,val winRate:Double,val profitFactor:Double,val maxDrawdown:Double,
        val strategyBreakdown:Map<String,Pair<Int,Double>>,val coverageNote:String
    )
    private data class Quote(val open:Double,val high:Double,val low:Double,val close:Double)
    private data class PositionLeg(val right:String,val action:String,val strike:Double,val entry:Double,val quantity:Int,val lotSize:Int)
    private data class Position(
        val name:String,val signal:String,val entryIndex:Int,val entrySpot:Double,
        val legs:List<PositionLeg>,val maxLoss:Double,
        val lastMarks:MutableMap<String,Double> = legs.associate{(it.right+":"+it.strike) to it.entry}.toMutableMap()
    )

    private fun ema(values:List<Double>,end:Int,period:Int):Double {
        if(end+1<period)return Double.NaN
        var value=values[end+1-period]
        val alpha=2.0/(period+1.0)
        for(i in end+2-period..end)value=alpha*values[i]+(1-alpha)*value
        return value
    }
    private fun valid(c:OptionCandle)=c.open>0&&c.high>=c.low&&c.high>=max(c.open,c.close)&&c.low<=min(c.open,c.close)&&c.close>0
    private fun quote(series:ContractSeries,time:String):Quote? {
        val c=series.candles.firstOrNull{it.timestamp==time}?:return null
        if(!valid(c))return null
        return Quote(c.open,c.high,c.low,c.close)
    }
    private fun intrinsic(right:String,spot:Double,strike:Double)=if(right=="CE")max(0.0,spot-strike) else max(0.0,strike-spot)
    private fun pnl(legs:List<PositionLeg>,marks:Map<String,Double>):Double=legs.sumOf{leg->
        val mark=marks[leg.right+":"+leg.strike]?:leg.entry
        (if(leg.action=="BUY")1.0 else -1.0)*(mark-leg.entry)*leg.quantity*leg.lotSize
    }
    private fun expiryPayoff(legs:List<PositionLeg>,spot:Double):Double=legs.sumOf{leg->
        (if(leg.action=="BUY")1.0 else -1.0)*(intrinsic(leg.right,spot,leg.strike)-leg.entry)*leg.quantity*leg.lotSize
    }

    /**
     * Replays directional cross events and evaluates all supported structures on
     * the same timestamp using actual synchronized contract premiums.
     * Stops/targets are measured against defined max risk; intrabar stop wins ties.
     */
    fun replay(
        expiry:String,
        timeframe:String,
        underlyingInput:List<OptionCandle>,
        contractInput:List<ContractSeries>,
        quantityLots:Int=1,
        targetRiskMultiple:Double=1.0,
        stopRiskMultiple:Double=0.6,
        maxHoldBars:Int=12
    ):Summary {
        require(quantityLots in 1..100)
        require(targetRiskMultiple>0&&stopRiskMultiple>0&&maxHoldBars>0)
        val underlying=underlyingInput.filter(::valid).sortedBy{it.timestamp}
        val contracts=contractInput.filter{it.strike>0&&it.lotSize>0}.associateBy{it.right.uppercase(Locale.US)+":"+it.strike}
        val byTime=contracts.values.flatMap{it.candles}.filter(::valid).groupBy{it.timestamp}
        val spotByTime=underlying.associate{it.timestamp to it.close}
        val spot=underlying.map{it.close}
        val completed=mutableListOf<ReplayTrade>()
        var open=mutableListOf<Position>()
        var equity=0.0;var peak=0.0;var maxDd=0.0
        val breakdown=linkedMapOf<String,Pair<Int,Double>>()
        fun markAt(time:String):Map<String,Double> = contracts.mapNotNull{(key,series)->
            quote(series,time)?.close?.let{key to it}
        }.toMap()
        var unpricedExits=0
        var missingSynchronizedBars=0
        fun closePosition(position:Position,index:Int,reason:String,marks:Map<String,Double>,spotClose:Double){
            val exitMarks=position.legs.associate{leg->
                val key=leg.right+":"+leg.strike
                key to (marks[key]?:position.lastMarks[key]?:leg.entry)
            }
            if(position.legs.any{!marks.containsKey(it.right+":"+it.strike)})unpricedExits++
            val gross=pnl(position.legs,exitMarks)
            val exitLegs=position.legs.map{leg->LegFill(leg.right,leg.action,leg.strike,leg.entry,exitMarks.getValue(leg.right+":"+leg.strike),leg.quantity)}
            // Estimated turnover friction is charged on both entry and actual exit premium.
            val friction=position.legs.sumOf{leg->
                (leg.entry+exitMarks.getValue(leg.right+":"+leg.strike))*leg.quantity*leg.lotSize
            }*0.0015
            val net=gross-friction
            val risk=position.maxLoss.coerceAtLeast(1.0)
            val trade=ReplayTrade(expiry,timeframe,position.name,position.signal,underlying[position.entryIndex].timestamp,
                underlying[index].timestamp,position.entrySpot,spotClose,exitLegs,net,net/risk*100.0,reason)
            completed+=trade
            equity+=net;peak=max(peak,equity);maxDd=max(maxDd,peak-equity)
            val old=breakdown[position.name]?: (0 to 0.0)
            breakdown[position.name]=(old.first+1) to (old.second+net)
        }
        fun makeLeg(right:String,action:String,strike:Double,time:String):PositionLeg? {
            val series=contracts[right+":"+strike]?:return null
            val candle=series.candles.firstOrNull{it.timestamp==time}?.takeIf(::valid)?:return null
            val price=candle.open.takeIf{it>0}?:return null
            return PositionLeg(right,action,strike,price,quantityLots,series.lotSize)
        }
        val fastPeriod=if(timeframe.equals("POSITIONAL",true))10 else 20
        val slowPeriod=if(timeframe.equals("POSITIONAL",true))20 else 50
        val expiryDate=runCatching{LocalDate.parse(expiry)}.getOrNull()
        for(i in (slowPeriod+1) until (underlying.lastIndex-1)){
            val bar=underlying[i];val time=bar.timestamp
            val marks=markAt(time)
            // Do not carry an expired option beyond its expiry date. Settle every leg
            // against the underlying close's intrinsic value and stop opening new trades.
            val barDate=runCatching{LocalDate.parse(time.take(10))}.getOrNull()
            if(expiryDate!=null&&barDate!=null&&!barDate.isBefore(expiryDate)){
                open.toList().forEach{position->
                    val settlement=position.legs.associate{leg->
                        (leg.right+":"+leg.strike) to intrinsic(leg.right,bar.close,leg.strike)
                    }
                    closePosition(position,i,"EXPIRY SETTLEMENT · intrinsic value",settlement,bar.close)
                }
                open.clear()
                break
            }
            val stillOpen=mutableListOf<Position>()
            open.forEach{position->
                val complete=position.legs.all{marks.containsKey(it.right+":"+it.strike)}
                if(!complete){
                    missingSynchronizedBars++
                    val age=i-position.entryIndex
                    if(i==underlying.lastIndex-1||age>=maxHoldBars){
                        closePosition(position,i,"NO SYNCHRONIZED QUOTE · last available marks",emptyMap(),bar.close)
                    }else stillOpen+=position
                    return@forEach
                }
                position.lastMarks.putAll(marks.filterKeys{key->position.legs.any{it.right+":"+it.strike==key}})
                val current=pnl(position.legs,marks)
                val age=i-position.entryIndex
                val adverse=mutableMapOf<String,Double>()
                position.legs.forEach{leg->
                    val q=quote(contracts[leg.right+":"+leg.strike]!!,time)!!
                    val key=leg.right+":"+leg.strike
                    adverse[key]=if(leg.action=="BUY")q.low else q.high
                }
                // Intrabar stop is evaluated at adverse leg extremes; target requires
                // synchronized closing marks so different legs' highs are not combined.
                val stopTouched=pnl(position.legs,adverse)<=-position.maxLoss*stopRiskMultiple
                val targetTouched=current>=position.maxLoss*targetRiskMultiple
                val reason=when{stopTouched->"STOP · adverse OHLC";targetTouched->"TARGET · synchronized close";age>=maxHoldBars->"TIME EXIT";i==underlying.lastIndex-1->"END OF SAMPLE";else->null}
                if(reason==null)stillOpen+=position else closePosition(position,i,reason,if(stopTouched)adverse else marks,bar.close)
            }
            open=stillOpen
            val prevFast=ema(spot,i-1,fastPeriod);val prevSlow=ema(spot,i-1,slowPeriod)
            val fast=ema(spot,i,fastPeriod);val slow=ema(spot,i,slowPeriod)
            val signal=when{
                prevFast<=prevSlow&&fast>slow->"BULLISH"
                prevFast>=prevSlow&&fast<slow->"BEARISH"
                else->null
            }?:continue
            val entryTime=underlying[i+1].timestamp
            val strikes=contracts.values.map{it.strike}.distinct().sorted()
            val atm=strikes.minByOrNull{abs(it-bar.close)}?:continue
            val atmIndex=strikes.indexOf(atm)
            val lower=strikes.getOrNull(atmIndex-1);val upper=strikes.getOrNull(atmIndex+1)
            val lower2=strikes.getOrNull(atmIndex-2);val upper2=strikes.getOrNull(atmIndex+2)
            val candidates=mutableListOf<Pair<String,List<PositionLeg>>>()
            fun add(name:String,vararg legs:PositionLeg?){if(legs.all{it!=null})candidates+=name to legs.filterNotNull()}
            val recent=underlying.subList(max(0,i-19),i+1)
            val recentRange=(recent.maxOf{it.high}-recent.minOf{it.low})/bar.close
            val trendGap=abs(fast-slow)/bar.close
            val rangeRegime=trendGap<0.004&&recentRange<0.045
            val expansionRegime=recentRange>=0.025
            if(signal=="BULLISH"){
                add("Long Call",makeLeg("CE","BUY",atm,entryTime))
                if(upper!=null)add("Bull Call Debit Spread",makeLeg("CE","BUY",atm,entryTime),makeLeg("CE","SELL",upper,entryTime))
                if(lower!=null)add("Bull Put Credit Spread",makeLeg("PE","BUY",lower,entryTime),makeLeg("PE","SELL",atm,entryTime))
            }else{
                add("Long Put",makeLeg("PE","BUY",atm,entryTime))
                if(lower!=null)add("Bear Put Debit Spread",makeLeg("PE","BUY",atm,entryTime),makeLeg("PE","SELL",lower,entryTime))
                if(upper!=null)add("Bear Call Credit Spread",makeLeg("CE","BUY",upper,entryTime),makeLeg("CE","SELL",atm,entryTime))
            }
            if(expansionRegime){
                add("Long Straddle",makeLeg("CE","BUY",atm,entryTime),makeLeg("PE","BUY",atm,entryTime))
                if(lower!=null&&upper!=null)add("Long Strangle",makeLeg("PE","BUY",lower,entryTime),makeLeg("CE","BUY",upper,entryTime))
            }
            if(rangeRegime&&lower!=null&&upper!=null&&lower2!=null&&upper2!=null){
                add("Iron Condor",makeLeg("PE","BUY",lower2,entryTime),makeLeg("PE","SELL",lower,entryTime),makeLeg("CE","SELL",upper,entryTime),makeLeg("CE","BUY",upper2,entryTime))
                add("Iron Butterfly",makeLeg("PE","BUY",lower,entryTime),makeLeg("PE","SELL",atm,entryTime),makeLeg("CE","SELL",atm,entryTime),makeLeg("CE","BUY",upper,entryTime))
            }
            candidates.forEach{(name,legs)->
                val debit=legs.filter{it.action=="BUY"}.sumOf{it.entry*it.quantity*it.lotSize}
                val credit=legs.filter{it.action=="SELL"}.sumOf{it.entry*it.quantity*it.lotSize}
                val width=(legs.map{it.strike}.maxOrNull()?:atm)-(legs.map{it.strike}.minOrNull()?:atm)
                val maxLoss=when(name){
                    "Bull Call Debit Spread","Bear Put Debit Spread"->max(1.0,debit-credit)
                    "Bull Put Credit Spread","Bear Call Credit Spread"->max(1.0,width*legs.first().lotSize*quantityLots-(credit-debit))
                    "Iron Condor"->{
                        val putWidth=abs(legs[1].strike-legs[0].strike);val callWidth=abs(legs[3].strike-legs[2].strike)
                        max(1.0,max(putWidth,callWidth)*legs.first().lotSize*quantityLots-(credit-debit))
                    }
                    "Iron Butterfly"->{
                        val wing=max(abs(legs[1].strike-legs[0].strike),abs(legs[3].strike-legs[2].strike))
                        max(1.0,wing*legs.first().lotSize*quantityLots-(credit-debit))
                    }
                    else->max(1.0,debit-credit)
                }
                open+=Position(name,signal,i+1,underlying[i+1].open,legs,maxLoss)
            }
        }
        if(underlying.isNotEmpty()&&open.isNotEmpty()){
            val last=underlying.last()
            val marks=markAt(last.timestamp)
            val lastDate=runCatching{LocalDate.parse(last.timestamp.take(10))}.getOrNull()
            val settleAtExpiry=expiryDate!=null&&lastDate!=null&&!lastDate.isBefore(expiryDate)
            open.toList().forEach{position->
                val exitMarks=if(settleAtExpiry)position.legs.associate{leg->
                    (leg.right+":"+leg.strike) to intrinsic(leg.right,last.close,leg.strike)
                } else marks
                closePosition(position,underlying.lastIndex,
                    if(settleAtExpiry)"EXPIRY SETTLEMENT · intrinsic value"
                    else if(position.legs.all{marks.containsKey(it.right+":"+it.strike)})"END OF SAMPLE"
                    else "NO SYNCHRONIZED QUOTE · last available marks",
                    exitMarks,last.close)
            }
        }
        val wins=completed.filter{it.pnl>0};val losses=completed.filter{it.pnl<0}
        val grossWin=wins.sumOf{it.pnl};val grossLoss=abs(losses.sumOf{it.pnl})
        val pf=if(grossLoss>0)grossWin/grossLoss else if(grossWin>0)Double.POSITIVE_INFINITY else 0.0
        val net=completed.sumOf{it.pnl}
        val totalContractBars=contracts.values.sumOf{it.candles.count(::valid)}
        val synchronizedBars=underlying.count{bar->contracts.values.count{quote(it,bar.timestamp)!=null}>=2}
        val coverage=buildString{
            append("Actual option candle coverage: ").append(contracts.size).append(" contracts · ")
            append(totalContractBars).append(" valid option candles · ").append(byTime.size)
                .append(" timestamps with at least one option observation · ")
            append(synchronizedBars).append(" underlying timestamps with at least two synchronized contracts · missing synchronized position-bars ").append(missingSynchronizedBars).append(" · exits using last available marks ").append(unpricedExits).append(". ")
            if(completed.isEmpty())append("No complete synchronized signal/contract observations; no performance conclusion.")
            else append("Strategy signals use completed underlying timeframe-specific EMA cross events (20/50 intraday; 10/20 positional); OI/IV/Greeks are not backfilled.")
        }
        return Summary(expiry,timeframe,completed,net,if(completed.isEmpty())0.0 else wins.size*100.0/completed.size,pf,maxDd,breakdown,coverage)
    }

    fun format(summary:Summary):String {
        fun f(v:Double)=String.format(Locale.US,"%.2f",v)
        val lines=summary.strategyBreakdown.entries.joinToString("\n"){it.key+" · "+it.value.first+" trades · "+(if(it.value.second>=0)"+" else "")+"₹"+f(it.value.second)}
        return "EVENT-DRIVEN MULTI-LEG REPLAY · "+summary.timeframe+" · "+summary.expiry+
            "\nTrades · "+summary.trades.size+" · Win rate · "+f(summary.winRate)+"% · Net P&L · ₹"+f(summary.totalPnl)+
            "\nProfit factor · "+(if(summary.profitFactor.isInfinite())"∞" else f(summary.profitFactor))+" · Max drawdown · ₹"+f(summary.maxDrawdown)+
            "\n\nSTRATEGY BREAKDOWN\n"+(lines.ifBlank{"No strategies generated"})+
            "\n\n"+summary.coverageNote+
            "\n\nMethod · actual synchronized expired-option OHLC; signal on completed underlying candle, entry at the next available option candle open; exits use synchronized OHLC with adverse stop-first handling; estimated 0.15% friction per side. This is a rules-based replay of strategy structures, not a replay of historical live option-chain recommendations. Historical OI snapshots and reconstructed Greeks are not treated as intraday inputs."
    }
}
