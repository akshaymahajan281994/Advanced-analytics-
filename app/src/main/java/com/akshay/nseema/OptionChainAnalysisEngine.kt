package com.akshay.nseema

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class OptionChainInsightReport(
    val bias:String,
    val marketView:String,
    val positioning:String,
    val levels:String,
    val expectedRange:String,
    val scenarios:String,
    val caveats:String
)

object OptionChainAnalysisEngine {
    private data class SideData(
        val ltp:Double,val close:Double,val oi:Double,val prevOi:Double,
        val volume:Double,val iv:Double
    )
    private data class StrikeData(
        val strike:Double,val call:SideData,val put:SideData,
        val callDeltaOi:Double,val putDeltaOi:Double,
        val callPremiumChange:Double,val putPremiumChange:Double
    )

    private fun side(row:JSONObject?,name:String):SideData {
        val option=row?.optJSONObject(name)
        val market=option?.optJSONObject("market_data")
        val greek=option?.optJSONObject("option_greeks")
        return SideData(
            market?.optDouble("ltp",0.0)?:0.0,
            market?.optDouble("close_price",0.0)?:0.0,
            market?.optDouble("oi",0.0)?:0.0,
            market?.optDouble("prev_oi",0.0)?:0.0,
            market?.optDouble("volume",0.0)?:0.0,
            greek?.optDouble("iv",0.0)?:0.0
        )
    }
    private fun fmt(value:Double)=String.format(Locale.US,"%.0f",value)
    private fun pct(value:Double)=String.format(Locale.US,"%+.1f%%",value)
    private fun compact(value:Double):String=when {
        abs(value)>=10_000_000->String.format(Locale.US,"%.2fCr",value/10_000_000.0)
        abs(value)>=100_000->String.format(Locale.US,"%.2fL",value/100_000.0)
        abs(value)>=1_000->String.format(Locale.US,"%.1fK",value/1_000.0)
        else->fmt(value)
    }
    private fun classify(premiumChange:Double,oiChange:Double):String {
        if(abs(oiChange)<1.0)return "No material OI change"
        return when {
            premiumChange>0.15&&oiChange>0->"Premium ↑ + OI ↑ · long build-up"
            premiumChange< -0.15&&oiChange>0->"Premium ↓ + OI ↑ · short build-up / writing"
            premiumChange>0.15&&oiChange<0->"Premium ↑ + OI ↓ · short covering"
            premiumChange< -0.15&&oiChange<0->"Premium ↓ + OI ↓ · long unwinding"
            else->"Mixed price/OI movement"
        }
    }

    fun analyse(chain:JSONArray,previous:JSONArray?,spot:Double,expiry:String):OptionChainInsightReport {
        if(chain.length()==0||spot<=0)return OptionChainInsightReport(
            "Unavailable","Live option-chain data is required before analysis can be generated.",
            "No positioning data available.","Support and resistance unavailable.",
            "Expected range unavailable.","No scenarios available.","Connect Upstox and refresh the selected expiry."
        )
        val prior=mutableMapOf<Double,JSONObject>()
        if(previous!=null)for(i in 0 until previous.length()){
            val row=previous.optJSONObject(i)?:continue
            prior[row.optDouble("strike_price")]=row
        }
        val strikes=(0 until chain.length()).mapNotNull{chain.optJSONObject(it)}.map{row->
            val strike=row.optDouble("strike_price")
            val c=side(row,"call_options");val p=side(row,"put_options")
            val old=prior[strike]
            val oldC=if(old!=null)side(old,"call_options") else null
            val oldP=if(old!=null)side(old,"put_options") else null
            val cOi=if(oldC!=null)c.oi-oldC.oi else c.oi-c.prevOi
            val pOi=if(oldP!=null)p.oi-oldP.oi else p.oi-p.prevOi
            val cMove=if(oldC!=null&&oldC.ltp>0)(c.ltp/oldC.ltp-1)*100 else if(c.close>0)(c.ltp/c.close-1)*100 else 0.0
            val pMove=if(oldP!=null&&oldP.ltp>0)(p.ltp/oldP.ltp-1)*100 else if(p.close>0)(p.ltp/p.close-1)*100 else 0.0
            StrikeData(strike,c,p,cOi,pOi,cMove,pMove)
        }.sortedBy{it.strike}
        val totalCall=strikes.sumOf{it.call.oi};val totalPut=strikes.sumOf{it.put.oi}
        val pcr=if(totalCall>0)totalPut/totalCall else 0.0
        val atm=strikes.minByOrNull{abs(it.strike-spot)}
        val callWall=strikes.filter{it.strike>=spot}.maxByOrNull{it.call.oi}
        val putWall=strikes.filter{it.strike<=spot}.maxByOrNull{it.put.oi}
        val nextCallWall=strikes.filter{it.strike>=(atm?.strike?:spot)&&it.call.oi>0}.sortedByDescending{it.call.oi}.getOrNull(1)
        val nextPutWall=strikes.filter{it.strike<=(atm?.strike?:spot)&&it.put.oi>0}.sortedByDescending{it.put.oi}.getOrNull(1)
        val atmStraddle=(atm?.call?.ltp?:0.0)+(atm?.put?.ltp?:0.0)
        val dte=runCatching{max(0L,ChronoUnit.DAYS.between(LocalDate.now(),LocalDate.parse(expiry)))}.getOrDefault(0L)
        val atmIv=atm?.let{listOf(it.call.iv,it.put.iv).filter{v->v>0}.average()}?:0.0
        val ivMove=if(atmIv>0&&dte>0)spot*(atmIv/100.0)*sqrt(dte/365.0) else 0.0
        val straddleLow=if(atmStraddle>0)max(0.0,spot-atmStraddle) else 0.0
        val straddleHigh=if(atmStraddle>0)spot+atmStraddle else 0.0
        val ivLow=if(ivMove>0)max(0.0,spot-ivMove) else 0.0
        val ivHigh=if(ivMove>0)spot+ivMove else 0.0
        val maxPain=strikes.minByOrNull{settle->
            strikes.sumOf{s->s.call.oi*max(0.0,settle.strike-s.strike)+s.put.oi*max(0.0,s.strike-settle.strike)}
        }
        val callWriting=strikes.filter{it.callDeltaOi>0&&it.callPremiumChange<0}.maxByOrNull{it.callDeltaOi}
        val putWriting=strikes.filter{it.putDeltaOi>0&&it.putPremiumChange<0}.maxByOrNull{it.putDeltaOi}
        val callUnwind=strikes.filter{it.callDeltaOi<0}.maxByOrNull{abs(it.callDeltaOi)}
        val putUnwind=strikes.filter{it.putDeltaOi<0}.maxByOrNull{abs(it.putDeltaOi)}
        val callSignals=strikes.filter{abs(it.callDeltaOi)>0}.sortedByDescending{abs(it.callDeltaOi)}.take(3)
        val putSignals=strikes.filter{abs(it.putDeltaOi)>0}.sortedByDescending{abs(it.putDeltaOi)}.take(3)
        val near=strikes.filter{abs(it.strike-spot)<=max(spot*0.05,1.0)}
        val callAdded=near.sumOf{max(0.0,it.callDeltaOi)}
        val putAdded=near.sumOf{max(0.0,it.putDeltaOi)}
        val callRemoved=near.sumOf{max(0.0,-it.callDeltaOi)}
        val putRemoved=near.sumOf{max(0.0,-it.putDeltaOi)}
        val bullish=(putAdded+callRemoved)-(callAdded+putRemoved)
        val bias=when{
            bullish>max(100.0,(callAdded+putAdded+callRemoved+putRemoved)*0.12)->"Bullish positioning"
            bullish< -max(100.0,(callAdded+putAdded+callRemoved+putRemoved)*0.12)->"Bearish positioning"
            else->"Mixed / range-bound positioning"
        }
        val view="Spot ₹"+fmt(spot)+" · OI PCR "+String.format(Locale.US,"%.2f",pcr)+
            " · ATM "+(atm?.strike?.let{fmt(it)}?:"—")+
            ". "+when{pcr>1.15->"Put OI exceeds Call OI across this chain; this can indicate put-side positioning, not a guaranteed bullish signal."
                pcr<0.85->"Call OI exceeds Put OI across this chain; this can indicate call-side positioning, not a guaranteed bearish signal."
                else->"Aggregate put and call OI are relatively balanced."}
        val baseline=if(previous!=null)"change since the previous in-app chain snapshot" else "change versus Upstox previous OI / previous close (daily baseline)"
        val positioning=buildString {
            append("OI comparison: ").append(baseline).append(".\n")
            append("Call writing candidate: ").append(callWriting?.let{"₹"+fmt(it.strike)+" · OI +"+compact(it.callDeltaOi)+" · premium "+pct(it.callPremiumChange)}?:"No clear call-writing candidate").append(".\n")
            append("Put writing candidate: ").append(putWriting?.let{"₹"+fmt(it.strike)+" · OI +"+compact(it.putDeltaOi)+" · premium "+pct(it.putPremiumChange)}?:"No clear put-writing candidate").append(".\n")
            append("Call OI reduction: ").append(callUnwind?.let{"₹"+fmt(it.strike)+" · OI "+compact(it.callDeltaOi)}?:"No material call OI reduction").append(".\n")
            append("Put OI reduction: ").append(putUnwind?.let{"₹"+fmt(it.strike)+" · OI "+compact(it.putDeltaOi)}?:"No material put OI reduction").append(".\n")
            append("Near-spot additions · CE ").append(compact(callAdded)).append(" / PE ").append(compact(putAdded))
            append(" · reductions · CE ").append(compact(callRemoved)).append(" / PE ").append(compact(putRemoved)).append(".\n")
            append("Largest CE strike signals: ").append(callSignals.joinToString("; "){ "₹"+fmt(it.strike)+" "+classify(it.callPremiumChange,it.callDeltaOi)+" (ΔOI "+compact(it.callDeltaOi)+")" }.ifBlank{"No material CE OI change"}).append(".\n")
            append("Largest PE strike signals: ").append(putSignals.joinToString("; "){ "₹"+fmt(it.strike)+" "+classify(it.putPremiumChange,it.putDeltaOi)+" (ΔOI "+compact(it.putDeltaOi)+")" }.ifBlank{"No material PE OI change"}).append(".")
        }
        val levels="Highest Call OI: ₹"+(callWall?.strike?.let{fmt(it)}?:"—")+" ("+(callWall?.let{compact(it.call.oi)}?:"—")+") · possible resistance.\n"+
            "Highest Put OI: ₹"+(putWall?.strike?.let{fmt(it)}?:"—")+" ("+(putWall?.let{compact(it.put.oi)}?:"—")+") · possible support.\n"+
            "Calculated max-pain reference: ₹"+(maxPain?.strike?.let{fmt(it)}?:"—")+". These are positioning references, not guaranteed price barriers."
        val range=buildString{
            if(atmStraddle>0)append("ATM straddle-implied expiry zone: ₹").append(fmt(straddleLow)).append("–₹").append(fmt(straddleHigh))
                .append(" (ATM CE + PE premium ₹").append(String.format(Locale.US,"%.2f",atmStraddle)).append(").\n")
            else append("ATM straddle range unavailable because one or both ATM premiums are missing.\n")
            if(ivMove>0)append("ATM IV one-standard-deviation estimate: ₹").append(fmt(ivLow)).append("–₹").append(fmt(ivHigh))
                .append(" (").append(String.format(Locale.US,"%.1f",atmIv)).append("% IV, ").append(dte).append(" days).")
            else append("IV-based range unavailable: valid ATM IV or time to expiry is missing.")
        }
        val scenarios=buildString{
            append("Bullish: sustained move above ₹").append(callWall?.strike?.let{fmt(it)}?:"the nearby call-OI zone")
            append(" with call OI easing and/or put writing strengthening; next visible call-OI reference ₹").append(nextCallWall?.strike?.let{fmt(it)}?:"not available").append(".\n")
            append("Bearish: sustained move below ₹").append(putWall?.strike?.let{fmt(it)}?:"the nearby put-OI zone")
            append(" with put OI unwinding and/or call writing strengthening; next visible put-OI reference ₹").append(nextPutWall?.strike?.let{fmt(it)}?:"not available").append(".\n")
            append("Sideways: spot remains between the major put- and call-OI concentrations and net OI changes remain mixed.")
        }
        val caveats="OI alone cannot identify whether a buyer or seller initiated a position; the labels are price/OI heuristics. "+
            "The first comparison after installing this version uses the provider's daily prev_oi and close_price. Later refreshes compare with the previous in-app snapshot. "+
            "Refresh the chain periodically during market hours to build intraday change history. Expected ranges are estimates, not price targets or guarantees. "+
            "This analysis is informational and does not place orders."
        return OptionChainInsightReport(bias,view,positioning,levels,range,scenarios,caveats)
    }
}
