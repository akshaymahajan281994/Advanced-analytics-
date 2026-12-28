package com.akshay.nseema

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.*

/**
 * Reconstructs historical implied volatility and first/second-order Greeks
 * from actual option and underlying closes. These are model estimates, not
 * exchange-published historical Greeks.
 */
object HistoricalOptionAnalytics {
 data class Point(
  val date:String,val underlyingClose:Double,val optionClose:Double,
  val impliedVolPct:Double,val delta:Double,val gamma:Double,
  val thetaPerDay:Double,val vegaPerVolPoint:Double
 )

 private const val RISK_FREE_RATE=0.065
 private const val DIVIDEND_YIELD=0.0
 private const val SQRT_2PI=2.5066282746310002

 private fun normalPdf(x:Double)=exp(-0.5*x*x)/SQRT_2PI
 private fun normalCdf(x:Double):Double{
  val z=abs(x);val t=1.0/(1.0+0.2316419*z)
  val p=1.0-normalPdf(z)*(0.319381530*t-0.356563782*t*t+1.781477937*t.pow(3)-1.821255978*t.pow(4)+1.330274429*t.pow(5))
  return if(x>=0)p else 1.0-p
 }
 private fun price(s:Double,k:Double,t:Double,sigma:Double,isCall:Boolean):Double{
  if(t<=0)return if(isCall)max(0.0,s-k) else max(0.0,k-s)
  val root=sigma*sqrt(t)
  val d1=(ln(s/k)+(RISK_FREE_RATE-DIVIDEND_YIELD+0.5*sigma*sigma)*t)/root
  val d2=d1-root
  return if(isCall)s*exp(-DIVIDEND_YIELD*t)*normalCdf(d1)-k*exp(-RISK_FREE_RATE*t)*normalCdf(d2)
   else k*exp(-RISK_FREE_RATE*t)*normalCdf(-d2)-s*exp(-DIVIDEND_YIELD*t)*normalCdf(-d1)
 }
 private fun impliedVol(s:Double,k:Double,t:Double,market:Double,isCall:Boolean):Double?{
  if(s<=0||k<=0||t<=0||market<=0)return null
  val intrinsic=if(isCall)max(0.0,s-k) else max(0.0,k-s)
  val upper=if(isCall)s else k
  if(market<intrinsic-0.05||market>=upper)return null
  var lo=0.0001;var hi=5.0
  repeat(90){
   val mid=(lo+hi)/2.0
   if(price(s,k,t,mid,isCall)>market)hi=mid else lo=mid
  }
  val result=(lo+hi)/2.0
  return result.takeIf{it.isFinite()&&it in 0.005..5.0}
 }

 fun reconstruct(
  optionCandles:List<OptionCandle>,
  underlyingCandles:List<OptionCandle>,
  strike:Double,
  right:String,
  expiry:String
 ):List<Point>{
  val spotByDate=underlyingCandles.filter{it.close>0}.associateBy{it.timestamp.take(10)}
  val expiryDate=LocalDate.parse(expiry)
  val isCall=right.equals("CE",true)
  return optionCandles.sortedBy{it.timestamp}.mapNotNull{option->
   val dateText=option.timestamp.take(10)
   val underlying=spotByDate[dateText]?:return@mapNotNull null
   val s=underlying.close;val premium=option.close
   val date=runCatching{LocalDate.parse(dateText)}.getOrNull()?:return@mapNotNull null
   val days=ChronoUnit.DAYS.between(date,expiryDate).coerceAtLeast(0)
   // A daily candle represents a close; use a half-session residual on expiry day.
   val years=(days.toDouble()+if(days==0L)0.02 else 0.5)/365.0
   val iv=impliedVol(s,strike,years,premium,isCall)?:return@mapNotNull null
   val root=iv*sqrt(years)
   val d1=(ln(s/strike)+(RISK_FREE_RATE-DIVIDEND_YIELD+0.5*iv*iv)*years)/root
   val d2=d1-root
   val discount=exp(-RISK_FREE_RATE*years)
   val delta=if(isCall)exp(-DIVIDEND_YIELD*years)*normalCdf(d1)
    else exp(-DIVIDEND_YIELD*years)*(normalCdf(d1)-1.0)
   val gamma=exp(-DIVIDEND_YIELD*years)*normalPdf(d1)/(s*root)
   val thetaAnnual=if(isCall){
    -s*exp(-DIVIDEND_YIELD*years)*normalPdf(d1)*iv/(2*sqrt(years))-
     RISK_FREE_RATE*strike*discount*normalCdf(d2)+DIVIDEND_YIELD*s*exp(-DIVIDEND_YIELD*years)*normalCdf(d1)
   }else{
    -s*exp(-DIVIDEND_YIELD*years)*normalPdf(d1)*iv/(2*sqrt(years))+
     RISK_FREE_RATE*strike*discount*normalCdf(-d2)-DIVIDEND_YIELD*s*exp(-DIVIDEND_YIELD*years)*normalCdf(-d1)
   }
   val vega=s*exp(-DIVIDEND_YIELD*years)*normalPdf(d1)*sqrt(years)/100.0
   Point(dateText,s,premium,iv*100.0,delta,gamma,thetaAnnual/365.0,vega)
  }
 }

 fun summary(points:List<Point>):String{
  if(points.isEmpty())return "Historical IV / Greeks reconstruction · unavailable: option and underlying closes could not be aligned with valid no-arbitrage prices."
  val first=points.first();val last=points.last()
  fun f(v:Double)=String.format(java.util.Locale.US,"%.2f",v)
  return "MODEL-RECONSTRUCTED HISTORICAL IV / GREEKS (not exchange-published)"+
   "\nValid matched sessions · "+points.size+" · "+first.date+" to "+last.date+
   "\nIV · "+f(first.impliedVolPct)+"% → "+f(last.impliedVolPct)+"%"+
   "\nDelta · "+f(first.delta)+" → "+f(last.delta)+
   "\nGamma · "+f(first.gamma)+" → "+f(last.gamma)+
   "\nTheta/day · ₹"+f(first.thetaPerDay)+" → ₹"+f(last.thetaPerDay)+
   "\nVega per 1 vol-point · ₹"+f(first.vegaPerVolPoint)+" → ₹"+f(last.vegaPerVolPoint)+
   "\nAssumptions · Black–Scholes European model, 6.5% annual risk-free rate, 0% dividend yield; historical daily closes used as inputs. Model estimates are sensitive to these assumptions and closing-price liquidity."
 }
}
