package com.akshay.nseema

// Options Intelligence summary: concise first-pass report with expandable diagnostics.

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.PixelFormat
import android.graphics.ColorFilter
import android.graphics.drawable.Drawable
import android.animation.ValueAnimator
import android.view.animation.LinearInterpolator
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.*
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.time.LocalDate
import java.util.Locale
import java.io.IOException
import kotlin.concurrent.thread

data class Candle(val date:String,val close:Double)
data class Stock(val symbol:String,val close:Double,val e20:Double,val e50:Double,val e200:Double,val signal:String,val golden:Boolean=false,val death:Boolean=false,val volume:Double=0.0,val averageVolume20:Double=0.0,val relativeVolume:Double=0.0,val candleCount:Int=0,val ema20Available:Boolean=true,val ema50Available:Boolean=true,val ema200Available:Boolean=true,val open:Double=0.0,val high:Double=0.0,val low:Double=0.0,val resistance20:Double=0.0,val breakout:Boolean=false,val breakoutConfirmed:Boolean=false,val instrumentKey:String="",val ltp:Double=0.0,val changePct:Double=0.0,val breakdownConfirmed:Boolean=false)

private class AmbientGlowDrawable(
 private val baseColor:Int,
 private val accentColor:Int
):Drawable(){
 private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
 private var phase=0f
 private val animator=ValueAnimator.ofFloat(0f,1f).apply{
  duration=18000L
  repeatCount=ValueAnimator.INFINITE
  interpolator=LinearInterpolator()
  addUpdateListener{phase=it.animatedValue as Float;invalidateSelf()}
  start()
 }
 override fun draw(canvas:Canvas){
  val b=bounds
  if(b.isEmpty)return
  canvas.drawColor(baseColor)
  val w=b.width().toFloat();val h=b.height().toFloat()
  val x1=w*(0.18f+0.10f*kotlin.math.sin(phase*6.28318f).toFloat())
  val y1=h*(0.18f+0.08f*kotlin.math.cos(phase*6.28318f).toFloat())
  val x2=w*(0.84f-0.09f*kotlin.math.sin(phase*6.28318f).toFloat())
  val y2=h*(0.68f+0.07f*kotlin.math.cos(phase*6.28318f).toFloat())
  val radius=maxOf(w,h)*0.72f
  val glow=Color.argb(58,Color.red(accentColor),Color.green(accentColor),Color.blue(accentColor))
  paint.shader=RadialGradient(x1,y1,radius,intArrayOf(glow,Color.TRANSPARENT),floatArrayOf(0f,1f),Shader.TileMode.CLAMP)
  canvas.drawRect(b,paint)
  val secondary=Color.argb(32,Color.red(accentColor),Color.green(accentColor),Color.blue(accentColor))
  paint.shader=RadialGradient(x2,y2,radius*0.72f,intArrayOf(secondary,Color.TRANSPARENT),floatArrayOf(0f,1f),Shader.TileMode.CLAMP)
  canvas.drawRect(b,paint)
  paint.shader=null
 }
 fun stop(){animator.cancel()}
 override fun setAlpha(alpha:Int){}
 override fun setColorFilter(colorFilter:ColorFilter?){paint.colorFilter=colorFilter}
 override fun getOpacity()=PixelFormat.TRANSLUCENT
}

class MainActivity:Activity(){
 private val prefs by lazy{getSharedPreferences("ema_preferences",MODE_PRIVATE)}
 private val http=OkHttpClient.Builder().connectTimeout(12,java.util.concurrent.TimeUnit.SECONDS).readTimeout(20,java.util.concurrent.TimeUnit.SECONDS).writeTimeout(15,java.util.concurrent.TimeUnit.SECONDS).callTimeout(30,java.util.concurrent.TimeUnit.SECONDS).retryOnConnectionFailure(true).build()
 private var accent=AppPalettes.default.light.primary
 private var historicalSimulationExpanded=true
 private var monteCarloSimulationExpanded=true
 private var dark=false
 private var timeframe="Daily"
 private val stockInsightsTimeframes=listOf("Monthly","Weekly","Daily","4 Hour","2 Hour","1 Hour","30 Min")
 private var patternLoading=false
 private var patternProgressView:TextView?=null
 private var patternStatus="Choose a stock to scan for chart patterns."
 private var patternDataUpdatedAt=0L
 private var analysisReportText=""
 private var analysisReportTitle="Stock Analysis"
 private var analysisReportSymbol=""
 private var analysisReportPattern=""
 private var analysisBullish=true
 private var analysisChartView:View?=null
 private var analysisChartIsProvisional=false
 private var analysisSelectedSetup:PatternTradeSetup?=null
 private var analysisInstrumentKey=""
 private var patternSetups:List<PatternTradeSetup> = emptyList()
  @Volatile private var patternQuoteRefreshRunning=false
 @Volatile private var lastPatternCandleRefreshKey=0L
 private var patternCandidates:List<Pair<String,String>> = emptyList()
 private var patternTimeframe="Daily"
 private var patternUniverse="NIFTY50"
 private var trendBiasUniverse="NIFTY50"
 private var patternSignalFilter="All signals"
 private var insightsUniverse="NIFTY50"
 private var insightsStock:Stock?=null
 private var seasonalityStock:Stock?=null
 private var seasonalityRows:Map<String,Map<Int,Double>> = emptyMap()
 private var seasonalityLoading=false
 private var seasonalityStatus="Select an NSE stock and analyse its monthly history."
 private var insightsQuoteUpdatedAt=0L
 private var insightsFrames:List<StockInsightsFrame> = emptyList()
 private var insightsLoading=false
 private var insightsRefreshTask:Runnable?=null
 private var insightsStatus="Search for an NSE stock to begin."
 private var insightsBiasFilter="All"
  private var insightsSort="Symbol A–Z"
  private var insightsUniverseScanRunning=false
  private var insightsUniverseScanStocks:List<Stock> = emptyList()
  private var insightsUniverseScanIndex=0
  @Volatile private var insightsUniverseScanDone:java.util.concurrent.CountDownLatch?=null
 private var insightsReturnPage="Stock Insights"
 private var source="Upstox API"
 private var page="Home"
 private var previousPage="Home"
 private var navCursorIndex=0
 private var tokenValue=""
 private var instrumentValue=""
 private var selected:Stock?=null
 private var filter="All"
 private var trendBiasFilter="All"
 private var trendBiasSort="Trend strength"
 private var prototypeSection="Overview"
 private var paperCash=500000.0
 private val stocks=mutableListOf<Stock>()
 private val watch=linkedSetOf<String>()
 private val quoteHandler=android.os.Handler(android.os.Looper.getMainLooper())
 private fun quoteRefreshDelayMs():Long { val now=java.time.ZonedDateTime.now(java.time.ZoneId.of("Asia/Kolkata"));val open=now.dayOfWeek.value in 1..5&&now.toLocalTime()>=java.time.LocalTime.of(9,15)&&now.toLocalTime()<=java.time.LocalTime.of(15,30);return if(open)10_000L else 60_000L }
 private val autoQuoteRefresh=object:Runnable{override fun run(){if(!isFinishing&&TokenVault.read(this@MainActivity)!=null){when(page){"Patterns"->refreshPatternLiveQuotes();"Pattern Analysis"->refreshPatternAnalysisLiveQuote();"Stock Insights"->refreshStockInsightsQuote();"Home","Scanner","Trend Bias","Details"->{val symbol=if(page=="Details")selected?.symbol else null;refreshLiveQuotes(false,symbol,false);if(page=="Home")refreshIndexQuotes(false)}}};quoteHandler.postDelayed(this,quoteRefreshDelayMs())}}
 override fun onResume(){super.onResume();pulseAnimator?.start();quoteHandler.removeCallbacks(autoQuoteRefresh);quoteHandler.postDelayed(autoQuoteRefresh,quoteRefreshDelayMs())}
 override fun onPause(){quoteHandler.removeCallbacks(autoQuoteRefresh);ambientGlow?.stop();super.onPause()}
 @Volatile private var quoteRefreshRunning=false
 @Volatile private var indexQuoteRefreshRunning=false
 private var indexWatchExpanded=false
 private val expandedWatchIndices=mutableSetOf<String>()
 @Volatile private var detailFetchRunning=false
 @Volatile private var horizonDataFetchRunning=false
 private var homeTimeframeFetchRunning=false
 @Volatile private var lastQuoteRefreshAt=0L
 private lateinit var root:LinearLayout
 private var ambientGlow:AmbientGlowDrawable?=null
 private var preserveHomeScrollY=0
 private var suppressRenderFade=false
 private var pulseAnimator:android.animation.ValueAnimator?=null
 private var homeScrollView:ScrollView?=null
 private var activeScrollView:ScrollView?=null
 private var pendingScrollRestore=0
 private var detailsReturnScrollY=0
 private var patternAnalysisReturnScrollY=0
 private val indexQuoteValueViews=mutableMapOf<String,TextView>()
 private val indexQuoteChangeViews=mutableMapOf<String,TextView>()
 private var indexQuoteStatusView:TextView?=null
 private lateinit var content:LinearLayout
 private fun dp(v:Int)=(v*resources.displayMetrics.density).toInt()
 private fun scanKey(base:String,unit:String,universe:String?=null):String=base+"_"+(universe?:if(page=="Trend Bias")prefs.getString("trend_bias_universe","NIFTY50")?:"NIFTY50" else prefs.getString("scan_universe","NIFTY50")?:"NIFTY50")+"_"+unit
 private val premiumPalettes = AppPalettes.all.map { it.name to (it.light.primary to it.light.accentTint) }
 private fun paletteSpec(name:String)=AppPalettes.find(name) ?: AppPalettes.default
 private fun palettePair(name:String)=paletteSpec(name).let{it.light.primary to it.light.accentTint}
 private fun paletteSurface(name:String,darkMode:Boolean):Pair<Int,Int>{
  val colors=paletteSpec(name).colors(darkMode)
  return colors.background to colors.card
 }
 private fun paletteColors(name:String = prefs.getString("palette","Slate & ink blue") ?: "Slate & ink blue")=paletteSpec(name).colors(dark)
  private fun paletteAccent(name:String)=paletteSpec(name).colors(dark).primary
 private fun paletteSecondary(name:String)=paletteSpec(name).colors(dark).muted
 private fun applyPalette(name:String,darkMode:Boolean){
  val selected=paletteSpec(name);val ds=selected.dark;val ls=selected.light
  accent=selected.colors(darkMode).primary
  ambientGlow?.stop();ambientGlow=null;dark=darkMode
  prefs.edit().putString("palette",selected.name).putBoolean("dark",darkMode)
   .putInt("accent",accent).putInt("themeBg",ds.background).putInt("themeCard",ds.card)
   .putInt("customBg",ls.background).putInt("lightThemeCard",ls.card).apply()
 }
 private fun bg()=paletteColors().background
 private fun panel()=paletteColors().card
 private fun softPanel()=if(dark)Color.argb(164,Color.red(blend(panel(),accent,0.16f)),Color.green(blend(panel(),accent,0.16f)),Color.blue(blend(panel(),accent,0.16f))) else Color.argb(150,255,255,255)
 private fun ink()=paletteSpec((prefs.getString("palette","Slate & ink blue") ?: "Slate & ink blue")).colors(dark).text
 private fun muted()=paletteSpec((prefs.getString("palette","Slate & ink blue") ?: "Slate & ink blue")).colors(dark).muted
 private fun contrastOn(c:Int):Int{val lum=(0.2126*Color.red(c)+0.7152*Color.green(c)+0.0722*Color.blue(c))/255.0;return if(lum>0.58)Color.rgb(20,24,29) else Color.WHITE}
 private fun positive()=paletteSpec((prefs.getString("palette","Slate & ink blue") ?: "Slate & ink blue")).colors(dark).gain
 private fun negative()=paletteSpec((prefs.getString("palette","Slate & ink blue") ?: "Slate & ink blue")).colors(dark).loss
 private fun blend(base:Int,overlay:Int,amount:Float):Int=Color.rgb((Color.red(base)*(1-amount)+Color.red(overlay)*amount).toInt(),(Color.green(base)*(1-amount)+Color.green(overlay)*amount).toInt(),(Color.blue(base)*(1-amount)+Color.blue(overlay)*amount).toInt())
  private fun shape(c:Int)=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,intArrayOf(
   Color.argb(if(dark)190 else 228,Color.red(blend(c,Color.WHITE,if(dark)0.10f else 0.30f)),Color.green(blend(c,Color.WHITE,if(dark)0.10f else 0.30f)),Color.blue(blend(c,Color.WHITE,if(dark)0.10f else 0.30f))),
   Color.argb(if(dark)184 else 216,Color.red(c),Color.green(c),Color.blue(c))
  )).apply{cornerRadius=dp(17).toFloat();setStroke(dp(1),paletteSpec((prefs.getString("palette","Slate & ink blue") ?: "Slate & ink blue")).colors(dark).divider)}
 private fun txt(s:String,size:Float=14f,color:Int=ink(),bold:Boolean=false)=TextView(this).apply{text=s;textSize=size;setTextColor(color);typeface=Typeface.create("sans-serif",if(bold)Typeface.BOLD else Typeface.NORMAL);includeFontPadding=false}
 // Keep list rows stable; replaying entrance animations after every render creates flashes.
 private fun animateEntry(view:View,delay:Long=0L){view.animate().cancel();view.alpha=1f;view.translationY=0f}
 private fun animateProgress(view:View){view.animate().cancel();view.pivotX=0f;view.scaleX=1f}
 private fun compactSpinnerAdapter(items:List<String>):ArrayAdapter<String> = object:ArrayAdapter<String>(this,android.R.layout.simple_spinner_item,items){
  init{setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)}
  override fun getView(position:Int,convertView:View?,parent:android.view.ViewGroup):View=super.getView(position,convertView,parent).apply{if(this is TextView){textSize=10f;setTextColor(ink());typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL);includeFontPadding=false;setPadding(dp(9),dp(5),dp(9),dp(5))}}
  override fun getDropDownView(position:Int,convertView:View?,parent:android.view.ViewGroup):View=super.getDropDownView(position,convertView,parent).apply{
   if(this is TextView){textSize=12f;setTextColor(ink());typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL);setPadding(dp(14),dp(12),dp(14),dp(12));minimumHeight=dp(44);includeFontPadding=false;background=GradientDrawable().apply{setColor(panel());cornerRadius=dp(5).toFloat()}}
  }
 }
 private fun stylePaletteSpinner(spinner:Spinner){
  spinner.background=shape(panel())
  spinner.setPopupBackgroundDrawable(GradientDrawable().apply{setColor(panel());cornerRadius=dp(12).toFloat();setStroke(dp(1),paletteColors().divider)})
  spinner.setDropDownVerticalOffset(dp(3))
 }
 private fun btn(s:String,primary:Boolean=false,click:()->Unit)=Button(this).apply{text=s;isAllCaps=false;textSize=12f;letterSpacing=0.01f;setTypeface(null,Typeface.BOLD);setTextColor(if(primary)contrastOn(accent) else ink());background=shape(if(primary)accent else panel());elevation=dp(if(primary)2 else 0).toFloat();minHeight=dp(40);minimumHeight=dp(40);stateListAnimator=null;setPadding(dp(10),0,dp(10),0);setOnClickListener{click()}}
 override fun onCreate(savedInstanceState:Bundle?){
  super.onCreate(savedInstanceState)
   runCatching {
    if(!prefs.getBoolean("palette_pack_v3",false)){
     val savedPalette=prefs.getString("palette",null)
     val migratedPalette=when(savedPalette){"Forest Ivory","Oat & forest","Oat & Forest"->"Slate & ink blue";else->AppPalettes.find(savedPalette)?.name?:AppPalettes.default.name}
     prefs.edit().putString("palette",migratedPalette).putBoolean("palette_pack_v3",true).apply()
    }
   val launchPalette=(prefs.getString("palette","Slate & ink blue") ?: "Slate & ink blue")?:"Slate & ink blue"
   val launchDark=prefs.getBoolean("dark",prefs.getBoolean("default_dark",true))
   applyPalette(launchPalette,launchDark)
   accent=paletteSpec(launchPalette).colors(launchDark).primary;dark=launchDark
   window.statusBarColor=bg();window.navigationBarColor=bg()
   if(Build.VERSION.SDK_INT>=26)window.decorView.systemUiVisibility=if(dark)0 else (View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR)
   timeframe=if(prefs.getString("home_timeframe",prefs.getString("timeframe","Daily"))=="60 Min")"1 Hour" else prefs.getString("home_timeframe",prefs.getString("timeframe","Daily"))?:"Daily"
   trendBiasTimeframe=prefs.getString("trend_bias_timeframe","Daily")?:"Daily"
  trendBiasSort=prefs.getString("trend_bias_sort","Trend strength")?:"Trend strength"
   trendBiasUniverse=prefs.getString("trend_bias_universe","NIFTY50")?:"NIFTY50"
   patternUniverse=prefs.getString("pattern_universe","NIFTY50")?:"NIFTY50"
    patternTimeframe=prefs.getString("pattern_timeframe","Daily")?:"Daily"
   source=prefs.getString("source","Upstox API")?:"Upstox API"
   insightsUniverse=prefs.getString("insights_universe","NIFTY50")?:"NIFTY50"
   watch.addAll(prefs.getStringSet("watch",emptySet())?:emptySet())
   render("Home")
  }.onFailure { error ->
   android.util.Log.e("NsePulse","Startup UI failed",error)
   showStartupError(error)
  }
  // Background scheduling must never prevent the dashboard from launching.
  runCatching { ensureFreshScan() }.onFailure { android.util.Log.e("NsePulse","Initial scan scheduling failed",it) }
  runCatching { NseScanScheduler.scheduleDaily(this) }.onFailure { android.util.Log.e("NsePulse","Daily scheduling failed",it) }
 }
 private fun showStartupError(error:Throwable){
  runCatching {
   val message=error.message?:error.javaClass.simpleName
   val panel=LinearLayout(this).apply{orientation=1;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(24),dp(24),dp(24),dp(24));setBackgroundColor(bg())}
   panel.addView(TextView(this).apply{text="NSE Pulse";textSize=25f;setTextColor(paletteColors().primary);setTypeface(null,Typeface.BOLD)})
   panel.addView(TextView(this).apply{text="The dashboard hit a startup issue. Your saved settings and scan data have not been deleted.";textSize=15f;setTextColor(ink());setPadding(0,dp(12),0,dp(12))})
   panel.addView(TextView(this).apply{text=error.javaClass.simpleName+": "+message; textSize=12f;setTextColor(negative())})
   panel.addView(Button(this).apply{text="Retry";isAllCaps=false;setOnClickListener{recreate()}})
   setContentView(panel)
  }.onFailure { android.util.Log.e("NsePulse","Could not render startup fallback",it) }
 }
 private fun render(p:String){
  val pageChanged=page!=p
  if(p=="Details"&&page!="Details"){
   previousPage=page
   // Remember the exact list position before opening a stock. The list is rebuilt
   // when navigating back, so its ScrollView position must be restored explicitly.
   detailsReturnScrollY=activeScrollView?.scrollY?:0
  }
  if(page=="Details"&&p==previousPage)pendingScrollRestore=detailsReturnScrollY
  if(p=="Pattern Analysis"&&page=="Patterns")patternAnalysisReturnScrollY=activeScrollView?.scrollY?:0
  if(page=="Pattern Analysis"&&p=="Patterns")pendingScrollRestore=patternAnalysisReturnScrollY
  if(page==p)pendingScrollRestore=activeScrollView?.scrollY?:pendingScrollRestore
  page=p
  // Home, Scanner and Trend Bias load their own data in their page builders.
  // Loading here as well duplicated JSON parsing on every tab transition.
  if(p=="Alerts")loadScanResults()
  // Keep the Activity window the same colour while the tab hierarchy is
  // rebuilt; otherwise Android can briefly expose the default white window.
  window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(bg()))
  root=LinearLayout(this).apply{
   orientation=1
   setPadding(dp(14),dp(6),dp(14),dp(6))
   if(prefs.getBoolean("ambient_glow",true)){
    val glow=ambientGlow?:AmbientGlowDrawable(bg(),accent).also{ambientGlow=it}
    background=glow
   }else{
    ambientGlow?.stop();ambientGlow=null
    setBackgroundColor(bg())
   }
  }
  val top=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL;setPadding(0,dp(4),0,dp(8))}
  val brand=LinearLayout(this).apply{orientation=1}
  val brandTitle=txt("MARKET ANALYSER",19f,paletteColors().primary,true).apply{letterSpacing=0.075f}
  brand.addView(brandTitle)
  // Keep the brand mark static; avoid recreating an infinite animator on each render.
  brandTitle.alpha=1f
  top.addView(brand,LinearLayout.LayoutParams(0,-2,1f))
  root.addView(top)
  val scroll=ScrollView(this).apply{clipToPadding=false;setFillViewport(false);isSmoothScrollingEnabled=true}
  activeScrollView=scroll
  if(p=="Home"){homeScrollView=scroll;indexQuoteValueViews.clear();indexQuoteChangeViews.clear();indexQuoteStatusView=null}
  content=LinearLayout(this).apply{orientation=1;setPadding(0,dp(12),0,dp(52))}
  scroll.clipToPadding=false
  scroll.isVerticalScrollBarEnabled=false
  scroll.addView(content);root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f))
  if(pendingScrollRestore>0){
   val restore=pendingScrollRestore
   val layoutListener=object:android.view.ViewTreeObserver.OnGlobalLayoutListener{
    override fun onGlobalLayout(){
     if(scroll.viewTreeObserver.isAlive)scroll.viewTreeObserver.removeOnGlobalLayoutListener(this)
     if(activeScrollView===scroll){
      val maxScroll=(content.height-scroll.height).coerceAtLeast(0)
      scroll.scrollTo(0,restore.coerceAtMost(maxScroll))
      pendingScrollRestore=0
     }
    }
   }
   scroll.viewTreeObserver.addOnGlobalLayoutListener(layoutListener)
  }
  if(p=="Home" && preserveHomeScrollY>0){scroll.post{scroll.scrollTo(0,preserveHomeScrollY);preserveHomeScrollY=0}}
  // Floating iOS-inspired glass navigation: high-opacity material keeps labels legible.
  val navSurface=blend(bg(),paletteColors().primary,if(dark)0.10f else 0.035f)
  val navTop=blend(navSurface,paletteColors().card,if(dark)0.12f else 0.08f)
  val nav=LinearLayout(this).apply{
   gravity=Gravity.CENTER
   setPadding(dp(5),dp(7),dp(5),dp(6))
   background=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,intArrayOf(navTop,navSurface)).apply{
    cornerRadius=dp(20).toFloat()
    setStroke(dp(1),paletteColors().divider)
   }
   elevation=dp(5).toFloat()
  }
  val navIcons=listOf("⌂","↗","◇","⌕","▱","⚙")
  val navLabels=listOf("Home","Trend Bias","Patterns","Stock Insights","F&O","Settings")
  navLabels.forEachIndexed{index,label->
   val target=label
   val selectedTab=page==target
   val item=LinearLayout(this).apply{
    orientation=1;gravity=Gravity.CENTER
    setPadding(dp(1),dp(4),dp(1),dp(4))
    background=if(selectedTab)GradientDrawable().apply{
     setColor(if(dark)blend(navSurface,accent,0.30f) else blend(Color.WHITE,accent,0.12f))
     cornerRadius=dp(14).toFloat()
     setStroke(dp(1),blend(accent,if(dark)Color.WHITE else Color.BLACK,if(dark)0.30f else 0.12f))
    }else null
    setOnClickListener{render(target)}
   }
   val themedIcon=paletteSpec(prefs.getString("palette","Slate & ink blue") ?: "Slate & ink blue").colors(dark).primary
   val iconColor=if(selectedTab)if(dark)themedIcon else blend(themedIcon,Color.BLACK,0.10f) else if(dark)blend(themedIcon,Color.WHITE,0.32f) else blend(themedIcon,Color.BLACK,0.48f)
   val labelColor=if(selectedTab)if(dark)blend(themedIcon,Color.WHITE,0.20f) else blend(themedIcon,Color.BLACK,0.12f) else paletteColors().muted
   item.addView(txt(navIcons[index],17f,iconColor,true).apply{gravity=Gravity.CENTER})
   item.addView(txt(label,9f,labelColor,selectedTab).apply{gravity=Gravity.CENTER;maxLines=1;includeFontPadding=false})
   nav.addView(item,LinearLayout.LayoutParams(0,-2,1f))
  }
  val navShell=FrameLayout(this).apply{clipChildren=false;clipToPadding=false}
  navShell.addView(nav,FrameLayout.LayoutParams(-1,-2))
  val navLp=LinearLayout.LayoutParams(-1,-2);navLp.topMargin=dp(8);root.addView(navShell,navLp)
  // Keep the window fully opaque during tab changes; avoid full-screen fade/scale.
  // Avoid animating/recompositing the entire screen during tab changes.
  root.alpha=1f;root.translationY=0f;root.scaleX=1f;root.scaleY=1f
  content.animate().cancel()
  content.alpha=1f
  setContentView(root)
  root.setOnApplyWindowInsetsListener{v,ins->val top=if(android.os.Build.VERSION.SDK_INT>=30)ins.getInsets(android.view.WindowInsets.Type.statusBars()).top else ins.systemWindowInsetTop;val bottom=if(android.os.Build.VERSION.SDK_INT>=30)ins.getInsets(android.view.WindowInsets.Type.navigationBars()).bottom else ins.systemWindowInsetBottom;v.setPadding(dp(16),top+dp(14),dp(16),bottom+dp(12));if(Build.VERSION.SDK_INT>=26){window.statusBarColor=bg();window.navigationBarColor=bg();window.decorView.systemUiVisibility=if(dark)0 else (View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR)};ins}
  when(p){"Home"->home();"Scanner"->scanner();"Settings"->settings();"Details"->runCatching{details()}.onFailure{error->
   android.util.Log.e("NsePulse","Stock details rendering failed for "+(selected?.symbol?:"unknown"),error)
   content.removeAllViews()
   heading(selected?.symbol?:"Stock details","A screen rendering issue was caught instead of closing the app.")
   card("Unable to render full stock analysis",error.javaClass.simpleName+": "+(error.message?:"Unknown UI error"))
   selected?.let{s->
    card("EMA 20",if(s.ema20Available&&s.e20>0)money(s.e20) else "Not available")
    card("EMA 50",if(s.ema50Available&&s.e50>0)money(s.e50) else "Not available")
    card("EMA 200",if(s.ema200Available&&s.e200>0)money(s.e200) else "Not available")
   }
   content.addView(btn("Retry stock details",true){render("Details")})
  };"Trend Bias"->trendBiasPage();"Patterns"->chartPatternsPage();"Pattern Analysis"->patternAnalysisPage();"Stock Insights"->stockInsightsPage();"Seasonality Analysis"->seasonalityAnalysisPage();"F&O"->fnoStocksPage();"F&O Stock"->fnoStockDetailPage();"Options Research Lab"->optionsResearchLabPage();"Paper Trading"->paperTradingPage();"Logs"->logsPage();"Alerts"->alerts();"Theme"->theme();"ThemePalette"->theme();"Prototype"->prototypeHub();"PrototypePage"->prototypePage()}
  suppressRenderFade=false
 }
 private inner class MarketMoodGaugeView(context:android.content.Context,private val score:Int,private val mood:String,private val bullish:Int,private val bearish:Int,private val neutral:Int):View(context){
  private val p=Paint(Paint.ANTI_ALIAS_FLAG)
  override fun onDraw(canvas:Canvas){
   super.onDraw(canvas);val w=width.toFloat();val h=height.toFloat();val cx=w/2f;val cy=h*0.88f;val radius=minOf(w*0.39f,h*0.78f)
   p.style=Paint.Style.STROKE;p.strokeWidth=dp(13).toFloat();p.strokeCap=Paint.Cap.ROUND;p.color=paletteColors().divider;canvas.drawArc(cx-radius,cy-radius,cx+radius,cy+radius,180f,180f,false,p)
   p.color=if(score>=65)bullish else if(score<=35)bearish else neutral;canvas.drawArc(cx-radius,cy-radius,cx+radius,cy+radius,180f,180f*score.coerceIn(0,100)/100f,false,p)
   val angle=Math.toRadians(180.0+score.coerceIn(0,100)*1.8);val nx=cx+((radius-dp(7))*kotlin.math.cos(angle)).toFloat();val ny=cy+((radius-dp(7))*kotlin.math.sin(angle)).toFloat()
   p.style=Paint.Style.STROKE;p.strokeWidth=dp(3).toFloat();p.color=ink();canvas.drawLine(cx,cy,nx,ny,p);p.style=Paint.Style.FILL;p.color=ink();canvas.drawCircle(cx,cy,dp(5).toFloat(),p)
   p.textAlign=Paint.Align.CENTER;p.textSize=dp(21).toFloat();p.typeface=Typeface.create("sans-serif",Typeface.BOLD);canvas.drawText(score.toString(),cx,cy-dp(27),p)
   p.textSize=dp(9).toFloat();p.color=muted();p.typeface=Typeface.DEFAULT_BOLD;canvas.drawText("BEARISH",cx-radius,cy+dp(15),p);canvas.drawText("BULLISH",cx+radius,cy+dp(15),p)
  }
 }
 private fun pulseSurface(surface:View,radiusDp:Int):FrameLayout{
  val palette=prefs.getString("palette","Slate & ink blue")?:"Slate & ink blue"
  val accentColor=paletteAccent(palette)
  val beamColor=blend(accentColor,Color.WHITE,if(dark)0.88f else 0.80f)
  val beam=View(this).apply{
   background=GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,intArrayOf(
    Color.TRANSPARENT,
    Color.argb(24,Color.red(beamColor),Color.green(beamColor),Color.blue(beamColor)),
    Color.argb(92,Color.red(beamColor),Color.green(beamColor),Color.blue(beamColor)),
    Color.argb(38,Color.red(beamColor),Color.green(beamColor),Color.blue(beamColor)),
    Color.TRANSPARENT
   ))
   rotation=12f
   isClickable=false
   importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
  }
  return object:FrameLayout(this){
   private var sweepAnimator:ValueAnimator?=null
   init{
    clipChildren=true;clipToPadding=true
    background=GradientDrawable().apply{setColor(Color.TRANSPARENT);cornerRadius=dp(radiusDp).toFloat()}
    clipToOutline=true
    addView(surface,FrameLayout.LayoutParams(-1,-2))
    addView(beam,FrameLayout.LayoutParams(dp(64),-1))
   }
   override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int){
    super.onSizeChanged(w,h,oldw,oldh)
    val lp=beam.layoutParams as FrameLayout.LayoutParams
    lp.width=maxOf(dp(72), (w*0.34f).toInt())
    lp.height=(h*1.65f).toInt()
    beam.layoutParams=lp
   }
   override fun onAttachedToWindow(){
    super.onAttachedToWindow()
    if(sweepAnimator?.isRunning==true)return
    sweepAnimator=ValueAnimator.ofFloat(0f,1f).apply{
     duration=3200L
     repeatCount=ValueAnimator.INFINITE
     interpolator=LinearInterpolator()
     addUpdateListener{
      val fraction=it.animatedValue as Float
      beam.translationX= -beam.width + fraction*(width+beam.width)
     }
     start()
    }
   }
   override fun onDetachedFromWindow(){
    sweepAnimator?.cancel();sweepAnimator=null
    super.onDetachedFromWindow()
   }
  }
 }
 private fun dashboardIcon(glyph:String,size:Int=24):TextView=txt(glyph,if(size>=30)17f else 13f,paletteColors().primary,true).apply{
  gravity=Gravity.CENTER;includeFontPadding=false
  background=GradientDrawable().apply{shape=GradientDrawable.OVAL;setColor(paletteColors().accentTint);setStroke(dp(1),paletteColors().divider)}
  layoutParams=LinearLayout.LayoutParams(dp(size),dp(size))
 }
 private inner class DistributionRingView(context:android.content.Context,private val slices:List<Triple<String,Int,Int>>,private val centerValue:String,private val centerLabel:String):View(context){
  private val ringPaint=Paint(Paint.ANTI_ALIAS_FLAG).apply{style=Paint.Style.STROKE;strokeCap=Paint.Cap.ROUND}
  private val textPaint=Paint(Paint.ANTI_ALIAS_FLAG).apply{textAlign=Paint.Align.CENTER;typeface=Typeface.create("sans-serif",Typeface.BOLD)}
  override fun onDraw(canvas:Canvas){
   super.onDraw(canvas)
   val side=minOf(width,height).toFloat();val stroke=dp(9).toFloat();val radius=side/2f-stroke
   val rect=android.graphics.RectF(width/2f-radius,height/2f-radius,width/2f+radius,height/2f+radius)
   ringPaint.strokeWidth=stroke;ringPaint.color=paletteColors().divider;canvas.drawArc(rect,-90f,360f,false,ringPaint)
   val total=slices.sumOf{it.second}.coerceAtLeast(1);var start=-90f
   slices.filter{it.second>0}.forEach{slice->
    val sweep=360f*slice.second/total;ringPaint.color=slice.third
    canvas.drawArc(rect,start+1f,(sweep-2f).coerceAtLeast(0.5f),false,ringPaint);start+=sweep
   }
   textPaint.color=ink();textPaint.textSize=dp(20).toFloat();canvas.drawText(centerValue,width/2f,height/2f-dp(1).toFloat(),textPaint)
   textPaint.color=muted();textPaint.textSize=dp(7).toFloat();canvas.drawText(centerLabel.uppercase(Locale.US),width/2f,height/2f+dp(12).toFloat(),textPaint)
  }
 }
 private fun distributionCard(title:String,total:Int,slices:List<Triple<String,Int,Int>>){
  val card=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(10),dp(8),dp(10),dp(8));background=glassPanel(panel(),16)}
  card.addView(DistributionRingView(this,slices,total.toString(),"TOTAL"),LinearLayout.LayoutParams(dp(116),dp(116)).apply{marginEnd=dp(10)})
  val legend=LinearLayout(this).apply{orientation=1}
  legend.addView(txt(title,10f,muted(),true).apply{setPadding(0,0,0,dp(5))})
  slices.forEach{slice->
   val row=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
   row.addView(View(this@MainActivity).apply{background=GradientDrawable().apply{shape=GradientDrawable.OVAL;setColor(slice.third)}},LinearLayout.LayoutParams(dp(7),dp(7)).apply{marginEnd=dp(7)})
   row.addView(txt(slice.first,9f,ink(),true),LinearLayout.LayoutParams(0,-2,1f))
   row.addView(txt(slice.second.toString(),10f,ink(),true))
   legend.addView(row,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(4)})
  }
  card.addView(legend,LinearLayout.LayoutParams(0,-2,1f))
  content.addView(card,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(9)})
 }
 private fun premiumHero(title:String,subtitle:String,primary:String,secondary:String){
  val activePalette=prefs.getString("palette","Slate & ink blue")?:"Slate & ink blue"
  val themePrimary=paletteAccent(activePalette)
  val themeSecondary=paletteSecondary(activePalette)
  val heroStart=blend(themePrimary,themeSecondary,0.18f)
  val heroEnd=blend(themePrimary,Color.BLACK,0.30f)
  val hero=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(13),dp(11),dp(12),dp(11));background=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(heroStart,themePrimary,heroEnd)).apply{cornerRadius=dp(18).toFloat()}}
  val left=LinearLayout(this).apply{orientation=1}
  val heroRow=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
  if(!title.equals("Live market pulse",true)&&!title.equals("Market trend bias",true))heroRow.addView(dashboardIcon(if(title.contains("market",true))"◉" else "▦",30),LinearLayout.LayoutParams(dp(30),dp(30)).apply{marginEnd=dp(8)})
  val heroTextColor=contrastOn(themePrimary)
  heroRow.addView(txt(title,14f,heroTextColor,true))
  left.addView(heroRow)
  left.addView(txt(subtitle,10f,heroTextColor).apply{setPadding(0,dp(4),0,0)})
  hero.addView(left,LinearLayout.LayoutParams(0,-2,1f))
  val right=LinearLayout(this).apply{orientation=1;gravity=Gravity.END}
  right.addView(txt(primary,20f,heroTextColor,true))
  right.addView(txt("▦  "+secondary,9f,heroTextColor,true))
  hero.addView(right)
  content.addView(pulseSurface(hero,22),LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(10)})
 }
 private fun heading(t:String,sub:String=""){val title=txt(t,18f,ink(),true).apply{letterSpacing=-0.02f};content.addView(title);if(sub.isNotEmpty())content.addView(txt(sub,10f,muted()).apply{setPadding(0,dp(2),0,0)});content.addView(View(this),LinearLayout.LayoutParams(1,dp(7)))}
 private fun card(t:String,d:String="",click:(()->Unit)?=null){
  val box=LinearLayout(this).apply{orientation=1;setPadding(dp(12),dp(10),dp(12),dp(10));background=glassPanel(panel(),16);elevation=0f;if(click!=null)setOnClickListener{click()}}
  box.addView(txt(t,13f,ink(),true));if(d.isNotEmpty())box.addView(txt(d,11f,muted()).apply{setPadding(0,dp(4),0,0);setLineSpacing(dp(1).toFloat(),1.02f)})
  val lp=LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(10);content.addView(box,lp)
 }
 private fun settingSwitchRow(label:String,checked:Boolean,icon:String="◉",onChanged:(Boolean)->Unit){
  val row=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(11),dp(7),dp(11),dp(7));background=glassPanel(panel(),13)}
  row.addView(dashboardIcon(icon,28),LinearLayout.LayoutParams(dp(28),dp(28)).apply{marginEnd=dp(9)})
  row.addView(txt(label,12f,ink(),true),LinearLayout.LayoutParams(0,-2,1f))
  val switchTrack=if(checked)accent else blend(if(dark)panel() else bg(),muted(),0.34f)
  val track=FrameLayout(this).apply{background=GradientDrawable().apply{setColor(switchTrack);cornerRadius=dp(18).toFloat();setStroke(dp(1),Color.argb(if(dark)65 else 45,Color.red(muted()),Color.green(muted()),Color.blue(muted())))};setPadding(dp(3),dp(3),dp(3),dp(3))}
  val thumb=View(this).apply{background=GradientDrawable().apply{setColor(Color.WHITE);shape=GradientDrawable.OVAL}}
  track.addView(thumb,FrameLayout.LayoutParams(dp(20),dp(20),if(checked)Gravity.RIGHT or Gravity.CENTER_VERTICAL else Gravity.LEFT or Gravity.CENTER_VERTICAL))
  row.addView(track,LinearLayout.LayoutParams(dp(46),dp(26)));row.setOnClickListener{onChanged(!checked)}
  content.addView(row,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(5)})
 }
 private fun settingsRow(label:String,value:String,icon:String="⚙",onClick:()->Unit){
  val row=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(11),dp(8),dp(11),dp(8));background=glassPanel(panel(),13);setOnClickListener{onClick()}}
  row.addView(dashboardIcon(icon,28),LinearLayout.LayoutParams(dp(28),dp(28)).apply{marginEnd=dp(9)})
  row.addView(txt(label,12f,ink(),true),LinearLayout.LayoutParams(0,-2,1f));row.addView(txt(value,11f,muted(),false));row.addView(txt("›",20f,muted(),true).apply{setPadding(dp(8),0,dp(2),0)})
  content.addView(row,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(5)})
 }
private fun patternCacheKey(universe:String=patternUniverse,tf:String=patternTimeframe)="pattern_results_v4_"+universe+"_"+tf.lowercase(Locale.US).replace(" ","_")
 private fun deduplicatePatternSetups(items:List<PatternTradeSetup>):List<PatternTradeSetup>{
  // One latest chart formation per stock in this universe/timeframe. Independent
  // candlestick observations remain separate by pattern name.
  return items.groupBy{setup->
   val symbol=setup.symbol.trim().uppercase(Locale.US)
   if(setup.pattern.startsWith("Candlestick ·",true))
    "CANDLE|"+symbol+"|"+setup.pattern.trim().lowercase(Locale.US)
   else "FORMATION|"+symbol
  }.values.mapNotNull{group->
   group.maxWithOrNull(compareBy<PatternTradeSetup>{it.stateTimestamp}
    .thenBy{if(it.status.equals("DEVELOPING · PROVISIONAL",true))0 else 1}
    .thenBy{it.signalTimestamp}
    .thenBy{it.qualityScore})
  }.sortedWith(compareByDescending<PatternTradeSetup>{it.stateTimestamp}
   .thenByDescending{it.signalTimestamp}.thenByDescending{it.qualityScore})
 }
 private fun countedPatternSetups(items:List<PatternTradeSetup>):List<PatternTradeSetup> =
  deduplicatePatternSetups(items).filter{PatternScanAdapter.isCountedSetupStatus(it.status)&&it.targetLifecycleStatus!="ACHIEVED"}
 private fun patternEventLedgerKey(universe:String,tf:String,patternId:String):String{
  val digest=java.security.MessageDigest.getInstance("SHA-256")
   .digest(patternId.toByteArray(Charsets.UTF_8))
   .joinToString(""){"%02x".format(it)}
  return "pattern_event_ledger_"+universe+"_"+tf.lowercase(Locale.US).replace(" ","_")+"_"+digest
 }
 private fun loadPatternEventLedger(universe:String,tf:String,patternId:String):List<PatternEventLedger.Event>{
  val raw=getSharedPreferences("pattern_event_ledger",MODE_PRIVATE).getString(patternEventLedgerKey(universe,tf,patternId),"[]")?: "[]"
  return runCatching{
   val array=org.json.JSONArray(raw)
   (0 until array.length()).mapNotNull{i->
    val item=array.optJSONObject(i)?:return@mapNotNull null
    val type=runCatching{PatternEventLedger.EventType.valueOf(item.getString("type"))}.getOrNull()?:return@mapNotNull null
    PatternEventLedger.Event(patternId,type,item.optLong("timestamp"),item.optDouble("close"),
     item.optDouble("upper"),item.optDouble("lower"),item.optInt("detector_version",1))
   }.filter{it.timestamp>0L&&it.close.isFinite()&&it.close>0.0}
  }.getOrDefault(emptyList())
 }
 private fun savePatternEventLedger(universe:String,tf:String,patternId:String,events:List<PatternEventLedger.Event>){
  val array=org.json.JSONArray()
  events.forEach{event->array.put(JSONObject().put("type",event.type.name).put("timestamp",event.timestamp)
   .put("close",event.close).put("upper",event.upperBoundary).put("lower",event.lowerBoundary)
   .put("detector_version",event.detectorVersion))}
  getSharedPreferences("pattern_event_ledger",MODE_PRIVATE).edit().putString(patternEventLedgerKey(universe,tf,patternId),array.toString()).apply()
 }
 private fun recordPatternLifecycleHistory(
  universe:String,tf:String,symbol:String,detection:ChartPatternEngine.Detection,
  candles:List<ChartPatternEngine.Candle>,targetPrice:Double
 ):List<PatternEventLedger.Event>{
  if(candles.isEmpty()||detection.endIndex !in candles.indices)return emptyList()
  val patternId=listOf(symbol.uppercase(Locale.US),tf,detection.pattern.name,detection.direction.name,
   detection.startTimestamp.toString()).joinToString("|")
  var history=loadPatternEventLedger(universe,tf,patternId)
  val from=if(history.isEmpty())detection.endIndex else candles.indexOfFirst{it.timestamp>history.last().timestamp}
   .takeIf{it>=0}?:candles.size
  for(index in from until candles.size){
   val bar=candles[index]
   val offset=index-detection.endIndex
   val upper=detection.upperBoundary+detection.upperSlope*offset
   val lower=detection.lowerBoundary+detection.lowerSlope*offset
   if(!upper.isFinite()||!lower.isFinite()||upper<=lower||lower<=0.0)continue
   val valid=when(detection.direction){
    ChartPatternEngine.Direction.BULLISH->bar.close>=lower
    ChartPatternEngine.Direction.BEARISH->bar.close<=upper
    ChartPatternEngine.Direction.NEUTRAL->true
   }
   history=PatternEventLedger.append(history,PatternEventLedger.Snapshot(
    patternId,ChartPatternEngine.DETECTOR_VERSION,bar.timestamp,bar.close,upper,lower,
    bar.high,bar.low,valid,targetPrice=targetPrice.takeIf{it.isFinite()&&it>0.0}
   ))
  }
  val latest=candles.last()
  val hasTerminal=history.any{it.type in setOf(PatternEventLedger.EventType.CONFIRMED_BREAKOUT,
   PatternEventLedger.EventType.CONFIRMED_BREAKDOWN,PatternEventLedger.EventType.FAILED_BREAKOUT,
   PatternEventLedger.EventType.FAILED_BREAKDOWN,PatternEventLedger.EventType.TARGET_ACHIEVED,
   PatternEventLedger.EventType.INVALIDATED)}
  if(!hasTerminal&&candles.lastIndex-detection.endIndex>ChartPatternEngine.maxActiveSetupAgeBars(tf)){
   history=PatternEventLedger.expire(history,latest.timestamp,latest.close)
  }
  savePatternEventLedger(universe,tf,patternId,history)
  return history
 }
 private fun recordPatternDevelopingLifecycleSnapshot(
  universe:String,tf:String,symbol:String,detection:ChartPatternEngine.Detection,
  candle:ChartPatternEngine.Candle,candleIndex:Int,targetPrice:Double
 ){
  val patternId=listOf(symbol.uppercase(Locale.US),tf,detection.pattern.name,detection.direction.name,
   detection.startTimestamp.toString()).joinToString("|")
  val history=loadPatternEventLedger(universe,tf,patternId)
  val offset=candleIndex-detection.endIndex
  val upper=detection.upperBoundary+detection.upperSlope*offset
  val lower=detection.lowerBoundary+detection.lowerSlope*offset
  if(!upper.isFinite()||!lower.isFinite()||upper<=lower||lower<=0.0)return
  val updated=PatternEventLedger.append(history,PatternEventLedger.Snapshot(
   patternId,ChartPatternEngine.DETECTOR_VERSION,candle.timestamp,candle.close,upper,lower,
   candle.high,candle.low,valid=true,completedCandle=false,
   targetPrice=targetPrice.takeIf{it.isFinite()&&it>0.0}
  ))
  savePatternEventLedger(universe,tf,patternId,updated)
 }
 private fun savePatternResults(){savePatternResultsFor(patternUniverse,patternTimeframe,patternSetups,patternCandidates,patternStatus)}
 private fun savePatternResultsFor(universe:String,tf:String,setupsList:List<PatternTradeSetup>,candidateList:List<Pair<String,String>>,status:String){
  val setups=org.json.JSONArray()
  deduplicatePatternSetups(setupsList).forEach{p->setups.put(JSONObject().put("symbol",p.symbol).put("pattern",p.pattern).put("direction",p.direction).put("status",p.status).put("entry",p.entry?:JSONObject.NULL).put("stop",p.stop).put("target",p.target).put("upside_pct",p.upsidePct?:JSONObject.NULL).put("risk_reward",p.riskReward?:JSONObject.NULL).put("note",p.note).put("quality_score",p.qualityScore).put("neckline",p.neckline).put("ltp",p.ltp?:JSONObject.NULL).put("atr",p.atr).put("invalidation_level",p.invalidationLevel).put("candle_confirmed_status",p.candleConfirmedStatus?:JSONObject.NULL).put("tentative_target",p.tentativeTarget).put("confirmation_volume",p.confirmationVolume).put("confirmation_average_volume_20",p.confirmationAverageVolume20).put("confirmation_relative_volume",p.confirmationRelativeVolume).put("target_lifecycle_status",p.targetLifecycleStatus).put("saved_geometry",p.savedGeometry).put("signal_timestamp",p.signalTimestamp).put("state_timestamp",p.stateTimestamp).put("signal_age_candles",p.signalAgeCandles).put("confirmation_timestamp",p.confirmationTimestamp))}
  val candidates=org.json.JSONArray()
  candidateList.forEach{item->candidates.put(org.json.JSONArray().put(item.first).put(item.second))}
  patternDataUpdatedAt=System.currentTimeMillis()
  prefs.edit().putString(patternCacheKey(universe,tf),JSONObject().put("setups",setups).put("candidates",candidates).put("status",status).put("scanned_at",patternDataUpdatedAt).toString()).apply()
 }
 private fun loadPatternResults(){
  patternSetups=emptyList()
  patternCandidates=emptyList()
  patternStatus="No saved pattern scan for "+universeLabelFor(patternUniverse)+" · "+patternTimeframe+". Run a scan to generate results."
  val raw=prefs.getString(patternCacheKey(),"")?:return
  if(raw.isBlank())return
  runCatching{
   val saved=JSONObject(raw)
   val setups=saved.optJSONArray("setups")?:org.json.JSONArray()
   patternSetups=deduplicatePatternSetups((0 until setups.length()).mapNotNull{i->
    val o=setups.optJSONObject(i)?:return@mapNotNull null
    val savedDirection=o.optString("direction")
    val savedStatus=o.optString("status")
    val migratedDirection=when(savedDirection){"Bearish"->"Bearish";"Neutral"->"Neutral";else->"Bullish"}
    val migratedStatus=savedStatus
    PatternTradeSetup(o.optString("symbol"),o.optString("pattern"),migratedDirection,migratedStatus,
     if(o.isNull("entry"))null else o.optDouble("entry"),o.optDouble("stop"),o.optDouble("target"),
     if(o.isNull("upside_pct"))null else o.optDouble("upside_pct"),
     if(o.isNull("risk_reward"))null else o.optDouble("risk_reward"),o.optString("note"),o.optInt("quality_score",0),o.optDouble("neckline",0.0),if(o.isNull("ltp"))null else o.optDouble("ltp"),o.optDouble("atr",0.0),o.optDouble("invalidation_level",0.0),o.optString("candle_confirmed_status").takeIf{it=="Breakout"||it=="Breakdown"}?:savedStatus.takeIf{it=="Breakout"||it=="Breakdown"},o.optDouble("tentative_target",0.0),o.optDouble("confirmation_volume",0.0),o.optDouble("confirmation_average_volume_20",0.0),o.optDouble("confirmation_relative_volume",0.0),o.optString("target_lifecycle_status").takeIf{it in setOf("ACHIEVED","ACTIVE","TENTATIVE")}?:if(savedStatus=="Breakout"||savedStatus=="Breakdown")"ACTIVE" else "TENTATIVE",o.optString("saved_geometry",""),o.optLong("signal_timestamp",0L),o.optLong("state_timestamp",o.optLong("signal_timestamp",0L)),o.optInt("signal_age_candles",-1),o.optLong("confirmation_timestamp",0L))
   })
   val candidates=saved.optJSONArray("candidates")?:org.json.JSONArray()
   patternCandidates=(0 until candidates.length()).mapNotNull{i->candidates.optJSONArray(i)?.let{it.optString(0) to it.optString(1)}}
   patternStatus=saved.optString("status",patternStatus)
   patternDataUpdatedAt=saved.optLong("scanned_at",0L)
  }
 }
 private fun loadScanResults(universeOverride:String?=null){
   val activeTimeframe=if(page=="Trend Bias")trendBiasTimeframe else timeframe
   val unit=when(activeTimeframe){"Weekly"->"weeks";"Monthly"->"months";else->"days"}
   val intraday=activeTimeframe in listOf("30 Min","1 Hour","2 Hour","4 Hour")
   val selectedUniverse=universeOverride?:if(page=="Trend Bias")trendBiasUniverse else prefs.getString("scan_universe","NIFTY50")?:"NIFTY50"
   val savedKey="home_timeframe_results_"+selectedUniverse+"_"+activeTimeframe.lowercase(Locale.US).replace(" ","_")
   val cachedRaw=if(intraday)prefs.getString(savedKey,"[]")?:"[]" else prefs.getString(scanKey("scan_results",unit,selectedUniverse),"[]")?:"[]"
   val raw=if(intraday&&cachedRaw=="[]")prefs.getString(scanKey("scan_results","days",selectedUniverse),"[]")?:"[]" else cachedRaw
   try{val arr=org.json.JSONArray(raw);stocks.clear();for(i in 0 until arr.length()){val o=arr.getJSONObject(i);stocks.add(Stock(o.optString("symbol"),o.optDouble("close"),o.optDouble("ema20"),o.optDouble("ema50"),o.optDouble("ema200"),o.optString("signal"),o.optBoolean("golden"),o.optBoolean("death"),o.optDouble("volume"),o.optDouble("average_volume_20"),o.optDouble("relative_volume"),o.optInt("candle_count"),o.optBoolean("ema20_available",o.optDouble("ema20")>0),o.optBoolean("ema50_available",o.optDouble("ema50")>0),o.optBoolean("ema200_available",o.optDouble("ema200")>0),o.optDouble("open"),o.optDouble("high"),o.optDouble("low"),o.optDouble("resistance_20"),o.optBoolean("breakout"),o.optBoolean("breakout_confirmed"),o.optString("instrument_key"),o.optDouble("ltp"),o.optDouble("change_pct"),o.optBoolean("breakdown_confirmed")))}}catch(_:Exception){}
  }
private val scanUniverses=listOf(
  "Nifty 50" to "NIFTY50", "Nifty Next 50" to "NIFTY_NEXT50",
  "Nifty 100" to "NIFTY100", "Nifty 200" to "NIFTY200", "Nifty 500" to "NIFTY500",
  "Nifty Bank" to "SECTOR_BANK", "Nifty Midcap 50" to "MIDCAP50", "Nifty Midcap 100" to "MIDCAP100",
  "Nifty Midcap 150" to "OTHER_MIDCAP", "Nifty Smallcap 50" to "SMALLCAP50",
  "Nifty Smallcap 100" to "SMALLCAP100", "Nifty Smallcap 250" to "OTHER_SMALLCAP",
  "Nifty MidSmallcap 400" to "MIDSMALL400", "Nifty Mid Select" to "MID_SELECT",
  "Nifty LargeMidcap 250" to "LARGEMID250", "Nifty Microcap 250" to "MICROCAP250",
  "Nifty Auto" to "SECTOR_AUTO", "Nifty IT" to "SECTOR_IT", "Nifty PSU Bank" to "SECTOR_PSUBANK",
  "Nifty Private Bank" to "SECTOR_PRIVATEBANK", "Nifty Financial Services" to "SECTOR_FINSERVICE",
  "Nifty Financial Services 25/50" to "SECTOR_FINSERV2550", "Nifty Pharma" to "SECTOR_PHARMA",
  "Nifty FMCG" to "SECTOR_FMCG", "Nifty Metal" to "SECTOR_METAL", "Nifty Realty" to "SECTOR_REALTY",
  "Nifty Media" to "SECTOR_MEDIA", "Nifty Energy" to "SECTOR_ENERGY", "Nifty Infra" to "SECTOR_INFRA",
  "Nifty Commodities" to "SECTOR_COMMODITIES", "Nifty Consumption" to "SECTOR_CONSUMPTION",
  "Nifty PSE" to "SECTOR_PSE", "Nifty Services" to "SECTOR_SERVICES",
  "Nifty Consumer Durables" to "SECTOR_CONSDURABLES", "Nifty Healthcare" to "SECTOR_HEALTHCARE",
  "Nifty Oil & Gas" to "SECTOR_OILGAS", "Nifty India Manufacturing" to "THEME_MANUFACTURING",
  "Nifty India Defence" to "THEME_DEFENCE", "Nifty MNC" to "THEME_MNC",
  "Nifty Alpha Low Volatility 30" to "THEME_ALPHALOWVOL", "Nifty 200 Momentum 30" to "THEME_MOMENTUM",
  "Nifty 500 Multicap 50:25:25" to "THEME_MULTICAP", "Nifty M150 Quality 50" to "THEME_M150QUALITY",
  "Nifty CPSE" to "THEME_CPSE", "Nifty India Digital" to "THEME_DIGITAL",
  "All NSE Equities" to "ALL", "F&O Indices" to "FNO_INDICES",
 )
private fun universeLabel():String=scanUniverses.firstOrNull{it.second==(prefs.getString("scan_universe","NIFTY50")?:"NIFTY50")}?.first?:"Nifty 50"
private fun universeSelector(){
 val current=prefs.getString("scan_universe","NIFTY50")?:"NIFTY50"
 val row=LinearLayout(this).apply{orientation=1}
 row.addView(txt("Select NSE index / universe",12f,muted(),true))
 val options=scanUniverses.map{it.first}
 val styledAdapter=object:ArrayAdapter<String>(this,android.R.layout.simple_spinner_item,options){
  var selectedIndex=scanUniverses.indexOfFirst{it.second==current}.coerceAtLeast(0)
  private fun optionView(position:Int,selected:Boolean):TextView=TextView(this@MainActivity).apply{
   text=if(selected)options[position]+"   ▾" else options[position]
   textSize=if(selected)15f else 14f
   typeface=android.graphics.Typeface.create("sans-serif-medium",android.graphics.Typeface.NORMAL)
   setTextColor(ink())
   setPadding(dp(14),dp(13),dp(14),dp(13))
   background=if(selected)shape(panel()) else GradientDrawable().apply{
    setColor(if(position==selectedIndex)blend(panel(),accent,if(dark)0.30f else 0.12f) else panel())
   }
  }
  override fun getView(position:Int,convertView:View?,parent:android.view.ViewGroup):View=optionView(position,true)
  override fun getDropDownView(position:Int,convertView:View?,parent:android.view.ViewGroup):View=optionView(position,false)
 }
 val spinner=Spinner(this,Spinner.MODE_DROPDOWN).apply{
  adapter=styledAdapter
  background=shape(panel())
  setPopupBackgroundDrawable(GradientDrawable().apply{setColor(panel());cornerRadius=dp(12).toFloat();setStroke(dp(1),paletteColors().divider)})
  setDropDownVerticalOffset(dp(3))
  setDropDownWidth(android.view.ViewGroup.LayoutParams.MATCH_PARENT)
  setPadding(dp(4),dp(2),dp(4),dp(2))
  setSelection(scanUniverses.indexOfFirst{it.second==current}.coerceAtLeast(0))
  onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
   override fun onNothingSelected(parent:AdapterView<*>?){}
   override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long){
    styledAdapter.selectedIndex=position
    val value=scanUniverses[position].second
    val old=prefs.getString("scan_universe","NIFTY50")?:"NIFTY50"
    if(value!=old){
     prefs.edit().putString("scan_universe",value).apply()
     filter="All"
     loadScanResults()
     render(page)
     ensureFreshScan()
    }
   }
  }
 }
 row.addView(spinner)
 val lp=LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(12);content.addView(row,lp)
}
private fun startFullMarketScan(){
  val token=TokenVault.read(this).orEmpty()
  if(token.isBlank()){toast("Add your Upstox access token in Settings first.");render("Settings");return}
  val unit=when(timeframe){"Weekly"->"weeks";"Monthly"->"months";else->"days"}
  val sequence=scanUniverses.map{it.second}
  val queue=org.json.JSONArray()
  sequence.drop(1).forEach{queue.put(it)}
  val first=sequence.first()
  prefs.edit().putString("scan_universe",first).putString("auto_market_scan_current",first).apply()
  prefs.edit().putBoolean("auto_market_scan_active",true)
   .putString("auto_market_scan_queue",queue.toString())
   .putString("auto_market_scan_status","Starting "+universeLabelFor(first))
   .putString("core_index_scan_queue","[]")
   .putLong(scanKey("scan_started_at",unit),System.currentTimeMillis())
   .putLong(scanKey("scan_completed_at",unit),0L)
   .putInt(scanKey("scan_offset",unit),0)
   .putString(scanKey("scan_status",unit),"Automatic scan · starting first index")
   .apply()
  NseScanScheduler.start(this,first,unit,false)
  toast("Automatic NSE scan started · "+sequence.size+" indices will run one by one.")
  // Full-market scanning runs in the background; keep the user on the current screen.
}
private val patternUniverses=listOf("F&O Stocks" to "FNO_STOCKS")+scanUniverses
 private fun universeLabelFor(value:String):String=patternUniverses.firstOrNull{it.second==value}?.first?:value
private fun startFullScan(token:String?=null){
  val value=token?.trim().orEmpty().ifBlank{TokenVault.read(this).orEmpty()}
  if(value.isBlank()){toast("Add your Upstox access token in Settings first.");render("Settings");return}
  TokenVault.save(this,value)
  val unit=when(timeframe){"Weekly"->"weeks";"Monthly"->"months";else->"days"}
  if(prefs.getLong(scanKey("scan_completed_at",unit),0L)>0L){
   toast(universeLabel()+" · "+timeframe+" already has saved scan data. Use Complete refresh in Settings to refresh it.")
   return
  }
  prefs.edit().putLong(scanKey("scan_started_at",unit),System.currentTimeMillis()).putString(scanKey("scan_status",unit),"Scan queued · "+timeframe).apply()
  NseScanScheduler.start(this, prefs.getString("scan_universe","NIFTY50")?:"NIFTY50", unit)
  toast(universeLabel()+" "+timeframe+" scan queued. Results will appear as batches complete.")
  render(if(page=="Settings")"Scanner" else page)
 }
 private fun ensureFreshScan(){
  val unit=when(timeframe){"Weekly"->"weeks";"Monthly"->"months";else->"days"}
  val universe=prefs.getString("scan_universe","NIFTY50")?:"NIFTY50"
  val resultsRaw=prefs.getString(scanKey("scan_results",unit),"[]")?:"[]"
  val resultCount=runCatching{org.json.JSONArray(resultsRaw).length()}.getOrDefault(0)
  val completed=prefs.getLong(scanKey("scan_completed_at",unit),0L)
  if(completed>0L&&resultCount>0)return
  val status=prefs.getString(scanKey("scan_status",unit),"")?:""
  val started=prefs.getLong(scanKey("scan_started_at",unit),0L)
  val looksBusy=status.contains("queued",true)||status.contains("starting",true)||status.contains("scanning",true)||status.contains("preparing",true)||status.contains("batch saved",true)||status.contains("loading instruments",true)
  // Recover scans whose WorkManager worker was killed while the saved status still says "scanning".
  val age=if(started>0L)System.currentTimeMillis()-started else Long.MAX_VALUE
  if(looksBusy&&age<3L*60L*1000L)return
  if(TokenVault.read(this).isNullOrBlank())return
  val edit=prefs.edit()
  if(resultCount==0){edit.putInt(scanKey("scan_offset",unit),0);edit.putLong(scanKey("scan_completed_at",unit),0L)}
  edit.putLong(scanKey("scan_started_at",unit),System.currentTimeMillis())
   .putString(scanKey("scan_status",unit),"Initial scan queued · "+timeframe).apply()
  NseScanScheduler.start(this,universe,unit)
 }
 private fun showInitialScanAction(){
  val unit=when(timeframe){"Weekly"->"weeks";"Monthly"->"months";else->"days"}
  if(prefs.getLong(scanKey("scan_completed_at",unit),0L)==0L)content.addView(btn("Run / resume initial NSE scan",true){startFullScan()})
  else card("Next full scan","Saved EMA, signal, volume and breakout data stays unchanged during the day. Full technical refresh is scheduled for 7:00 AM IST.")
 }
 private fun scanStatus():String{
  val unit=when(timeframe){"Weekly"->"weeks";"Monthly"->"months";else->"days"}
  if(prefs.getBoolean("auto_market_scan_active",false)){
   val active=prefs.getString("auto_market_scan_current","")?.takeIf{it.isNotBlank()}
      ?: prefs.getString("scan_universe","NIFTY50") ?: "NIFTY50"
   val label=universeLabelFor(active)
   val status=prefs.getString("scan_status_"+active+"_"+unit,"Automatic scan queued") ?: "Automatic scan queued"
   val queue=org.json.JSONArray(prefs.getString("auto_market_scan_queue","[]")?:"[]")
   return "Automatic scan · $label · $status · "+(queue.length()+1)+" indices remaining in sequence"
  }
  return prefs.getString(scanKey("scan_status",unit),"No scan started for this timeframe yet.")?: "No scan started for this timeframe yet."
 }
 private fun stockTableHeader(){
  val row=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(10),dp(7),dp(10),dp(7))}
  fun cell(label:String,weight:Float,align:Int=Gravity.RIGHT){row.addView(txt(label,9f,muted(),true).apply{gravity=align},LinearLayout.LayoutParams(0,-2,weight))}
  cell("SYMBOL",1.15f,Gravity.LEFT);cell("LTP",1f);cell("CHANGE",0.85f);cell("%",0.65f)
  val lp=LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(3);content.addView(row,lp)
 }
 private fun marketPulseGauge(score:Double):View{
  val target=score.coerceIn(0.0,100.0).toFloat()
  return object:View(this){
   private var shown=0f
   private var glow=0f
   private val gaugeAnimator=android.animation.ValueAnimator.ofFloat(0f,target).apply{duration=1250L;interpolator=android.view.animation.DecelerateInterpolator();addUpdateListener{shown=it.animatedValue as Float;invalidate()}}
   private val pulseAnimator=android.animation.ValueAnimator.ofFloat(0.18f,0.72f).apply{duration=1600L;repeatCount=android.animation.ValueAnimator.INFINITE;repeatMode=android.animation.ValueAnimator.REVERSE;addUpdateListener{glow=it.animatedValue as Float;invalidate()}}
   private val paint=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
   private val arc=android.graphics.RectF()
   init{contentDescription="Market breadth speedometer, score "+target.toInt()+" out of 100";gaugeAnimator.start();pulseAnimator.start()}
   override fun onDetachedFromWindow(){gaugeAnimator.cancel();pulseAnimator.cancel();super.onDetachedFromWindow()}
   override fun onDraw(canvas:android.graphics.Canvas){
    super.onDraw(canvas)
    val cx=width/2f;val cy=height*0.79f;val radius=minOf(width*0.36f,dp(112).toFloat())
    arc.set(cx-radius,cy-radius,cx+radius,cy+radius)
    paint.style=android.graphics.Paint.Style.STROKE;paint.strokeWidth=dp(17).toFloat();paint.strokeCap=android.graphics.Paint.Cap.ROUND
    val selectedPalette=prefs.getString("palette","Slate & ink blue") ?: "Slate & ink blue"
    val gaugeColors=paletteSpec(selectedPalette).colors(dark)
    val dialFill=gaugeColors.primary
    val dialTrack=gaugeColors.accentTint
    paint.color=dialTrack;paint.alpha=255;canvas.drawArc(arc,150f,240f,false,paint)
    paint.color=dialFill;paint.alpha=255;canvas.drawArc(arc,150f,240f*shown/100f,false,paint)
    val angle=Math.toRadians(150.0+240.0*shown/100.0)
    val ex=cx+radius*kotlin.math.cos(angle).toFloat();val ey=cy+radius*kotlin.math.sin(angle).toFloat()
    paint.style=android.graphics.Paint.Style.FILL;paint.color=dialFill;paint.alpha=(glow*75).toInt();canvas.drawCircle(ex,ey,dp(14).toFloat(),paint)
    paint.alpha=255;canvas.drawCircle(ex,ey,dp(5).toFloat(),paint)
    paint.color=dialFill;paint.strokeWidth=dp(2).toFloat();paint.strokeCap=android.graphics.Paint.Cap.ROUND
    canvas.drawLine(cx,cy,cx+(radius-dp(20))*kotlin.math.cos(angle).toFloat(),cy+(radius-dp(20))*kotlin.math.sin(angle).toFloat(),paint)
    paint.style=android.graphics.Paint.Style.FILL;paint.color=dialFill;canvas.drawCircle(cx,cy,dp(9).toFloat(),paint)
    paint.color=ink();paint.textAlign=android.graphics.Paint.Align.CENTER;paint.typeface=android.graphics.Typeface.create("sans-serif",android.graphics.Typeface.BOLD);paint.textSize=dp(35).toFloat()
    canvas.drawText(String.format(Locale.US,"%.0f",shown),cx,cy-dp(18).toFloat(),paint)
    paint.textSize=dp(10).toFloat();paint.typeface=android.graphics.Typeface.create("sans-serif-medium",android.graphics.Typeface.NORMAL);paint.color=muted()
    canvas.drawText("MARKET BREADTH",cx,cy+dp(5).toFloat(),paint)
    paint.textSize=dp(9).toFloat();paint.color=muted();paint.textAlign=android.graphics.Paint.Align.LEFT;canvas.drawText("BEARISH",dp(12).toFloat(),height-dp(4).toFloat(),paint)
    paint.textAlign=android.graphics.Paint.Align.CENTER;canvas.drawText("NEUTRAL",cx,height-dp(4).toFloat(),paint)
    paint.textAlign=android.graphics.Paint.Align.RIGHT;canvas.drawText("BULLISH",width-dp(12).toFloat(),height-dp(4).toFloat(),paint)
   }
  }.apply{layoutParams=LinearLayout.LayoutParams(-1,dp(205))}
 }
 private fun glassPanel(color:Int=panel(),radius:Int=26):GradientDrawable=GradientDrawable().apply{
  val base=if(dark)blend(color,bg(),0.12f) else blend(color,bg(),0.045f)
  setColor(base)
  cornerRadius=dp(radius).toFloat()
  setStroke(dp(1),paletteColors().divider)
 }
 private var homeVisibleLimit=50
 private var homeSearchQuery=""
 private fun home(){
  timeframe="Daily"
  loadScanResults()
  val current=prefs.getString("scan_universe","NIFTY50")?:"NIFTY50"
  fun indexCard(title:String,key:String){
   val q=runCatching{JSONObject(prefs.getString("index_quote_"+key,"")?:"")}.getOrNull();val ltp=q?.optDouble("ltp",0.0)?:0.0;val pct=q?.optDouble("change_pct",0.0)?:0.0;val pts=q?.optDouble("change_points",0.0)?:0.0;val tone=if(pct>=0)positive() else negative()
   val box=LinearLayout(this).apply{orientation=1;setPadding(dp(9),dp(6),dp(8),dp(6));background=glassPanel(panel(),14)}
   val top=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
   top.addView(dashboardIcon(if(title.contains("BANK",true))"B" else "N",22),LinearLayout.LayoutParams(dp(22),dp(22)).apply{marginEnd=dp(6)})
   top.addView(txt(title,10f,muted(),true),LinearLayout.LayoutParams(0,-2,1f))
   top.addView(txt(if(ltp>0)String.format(Locale.US,"%+.2f%%",pct) else "LIVE",9f,tone,true));box.addView(top)
   val values=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL};values.addView(txt(if(ltp>0)money(ltp) else "—",14f,ink(),true),LinearLayout.LayoutParams(0,-2,1f));values.addView(txt(if(ltp>0)String.format(Locale.US,"%+.2f",pts) else "—",9f,tone,true));box.addView(values)
   val lp=LinearLayout.LayoutParams(0,-2,1f);lp.marginEnd=dp(7);homeIndexCards.addView(box,lp)
  }
  val dashboardPanel=LinearLayout(this).apply{
   orientation=1;setPadding(dp(11),dp(9),dp(11),dp(8))
   background=glassPanel(panel(),17)
   elevation=0f
  }
  val brand=LinearLayout(this).apply{orientation=1}
  val brandRow=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
  brandRow.addView(dashboardIcon("▥",22),LinearLayout.LayoutParams(dp(22),dp(22)).apply{marginEnd=dp(7)})
  brandRow.addView(txt("NSE MARKET DASHBOARD",11f,accent,true).apply{letterSpacing=0.10f})
  brand.addView(brandRow)
  // Keep the dashboard title clean; index cards carry the live information.
  dashboardPanel.addView(brand)
  homeIndexCards=LinearLayout(this).apply{orientation=0;setPadding(0,dp(7),0,dp(1))}
  indexCard("NIFTY 50","NSE_INDEX|Nifty 50");indexCard("BANK NIFTY","NSE_INDEX|Nifty Bank")
  dashboardPanel.addView(homeIndexCards)
  content.addView(dashboardPanel,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(8)})
  premiumHero("Live market pulse",universeLabel()+" · Daily scan",stocks.size.toString(),"STOCKS TRACKED")
  if(TokenVault.read(this).orEmpty().isNotBlank()&&System.currentTimeMillis()-prefs.getLong("index_quotes_updated_at",0L)>20000L)refreshIndexQuotes(false)
  val filterRow=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(0,dp(4),0,dp(5))}
  val indexSpinner=Spinner(this,Spinner.MODE_DROPDOWN).apply{
   adapter=compactSpinnerAdapter(scanUniverses.map{it.first})
   stylePaletteSpinner(this);setPadding(dp(4),0,dp(4),0);minimumHeight=dp(36)
   setSelection(scanUniverses.indexOfFirst{it.second==current}.coerceAtLeast(0))
   onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
    override fun onNothingSelected(parent:AdapterView<*>?){}
    override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long){
     val value=scanUniverses[position].second
     if(value!=prefs.getString("scan_universe","NIFTY50"))selectHomeUniverse(value)
    }
   }
  }
  filterRow.addView(indexSpinner,LinearLayout.LayoutParams(0,dp(38),1f).apply{marginEnd=dp(5)})
  val biasOptions=listOf("All stocks","Bullish","Bearish","Mixed")
  filterRow.addView(btn((if(filter=="All")"All" else filter)+"  ▾",false){
   themedDialog().setTitle("Show stocks").setSingleChoiceItems(biasOptions.toTypedArray(),biasOptions.indexOf(if(filter=="All")"All stocks" else filter).coerceAtLeast(0)){d,w->filter=if(w==0)"All" else biasOptions[w];homeVisibleLimit=50;d.dismiss();render("Home")}.setNegativeButton("Cancel",null).show()
  }.apply{minHeight=dp(36);minimumHeight=dp(36);textSize=10f;setPadding(dp(3),0,dp(3),0);background=shape(panel());setTextColor(ink())},LinearLayout.LayoutParams(0,dp(38),1f))
  content.addView(filterRow,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(5)})
   val section=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL;setPadding(0,dp(13),0,dp(7))}
   section.addView(txt(universeLabel().uppercase(Locale.US)+" STOCKS",13f,ink(),true),LinearLayout.LayoutParams(0,-2,1f))
   val homeSearch=EditText(this).apply{
    hint="⌕ Search";setSingleLine(true);textSize=10f;setTextColor(ink());setHintTextColor(muted())
    background=glassPanel(panel(),12)
    setPadding(dp(7),dp(4),dp(7),dp(4));minimumHeight=dp(30)
    imeOptions=android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
    setText(homeSearchQuery)
    layoutParams=LinearLayout.LayoutParams(dp(112),dp(32)).apply{marginEnd=dp(7)}
   }
   section.addView(homeSearch)
   section.addView(txt("↻",19f,accent,true).apply{contentDescription="Refresh live stock data";setOnClickListener{
    loadScanResults()
    if(stocks.isEmpty())ensureFreshScan() else refreshLiveQuotes(true,null,false)
    refreshIndexQuotes(true)
   }})
   content.addView(section)
  val biasRows=stocks.filter{when(filter){"Bullish"->it.signal=="Bullish";"Bearish"->it.signal=="Bearish";"Mixed"->it.signal=="Mixed";else->true}}
  val ordered=biasRows.sortedWith(compareByDescending<Stock>{it.ltp>0}.thenByDescending{it.changePct})
  val visible=ordered.take(homeVisibleLimit)
  if(visible.isEmpty()){
   val empty=LinearLayout(this).apply{orientation=1;setPadding(dp(16),dp(18),dp(16),dp(18));background=glassPanel(panel(),22)}
   empty.addView(txt("No saved scan results",14f,ink(),true))
   empty.addView(txt("Select an index and the scan will start automatically when needed.",11f,muted()).apply{setPadding(0,dp(5),0,0)})
   content.addView(empty)
  }
  val homeSearchCards=mutableListOf<Pair<View,String>>()
  val homeSize=prefs.getString("home_stock_size","Medium")?:"Medium"
  val homeRowHeight=when(homeSize){"Small"->36;"Large"->49;else->43}
  val homeNameSize=when(homeSize){"Small"->10f;"Large"->13f;else->12f}
  val homeLabelSize=when(homeSize){"Small"->7f;"Large"->9f;else->8f}
  val homeValueSize=when(homeSize){"Small"->9f;"Large"->12f;else->11f}
  val homeCellHeight=when(homeSize){"Small"->27;"Large"->36;else->32}
  visible.forEachIndexed{idx,stock->
   val tone=if(stock.changePct<0)negative() else positive()
   val box=LinearLayout(this).apply{
    orientation=0
    gravity=Gravity.CENTER_VERTICAL
    setPadding(dp(6),dp(2),dp(5),dp(2))
    background=glassPanel(panel(),11)
    elevation=0f
    isClickable=true;isFocusable=true
    setOnClickListener{selected=stock;timeframe="Daily";render("Details")}
   }
   val movementColor=if(stock.ltp<=0)muted() else if(stock.changePct>=0)positive() else negative()
   box.addView(View(this).apply{background=GradientDrawable().apply{setColor(movementColor);cornerRadius=dp(3).toFloat()}},LinearLayout.LayoutParams(dp(3),dp(24)).apply{marginEnd=dp(5)})
   val symbolFont=when{stock.symbol.length>=10->(homeNameSize-2f).coerceAtLeast(8f);stock.symbol.length>=9->(homeNameSize-1f).coerceAtLeast(8.5f);else->homeNameSize}
   box.addView(txt(stock.symbol,symbolFont,ink(),true).apply{
    maxLines=1;isSingleLine=true
    ellipsize=android.text.TextUtils.TruncateAt.END
    includeFontPadding=false
    minWidth=dp(0)
    setHorizontallyScrolling(false)
   },LinearLayout.LayoutParams(dp(104),-2))
   fun metric(label:String,value:String,color:Int,weight:Float){
    val cell=LinearLayout(this@MainActivity).apply{
     orientation=1
     gravity=Gravity.CENTER_VERTICAL
     setPadding(dp(3),dp(2),dp(2),dp(2))
     background=glassPanel(blend(panel(),accent,if(dark)0.14f else 0.045f),7)
    }
    cell.addView(txt(label,homeLabelSize,muted(),true).apply{maxLines=1})
    cell.addView(txt(value,homeValueSize,color,true).apply{maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END})
    box.addView(cell,LinearLayout.LayoutParams(0,dp(homeCellHeight),weight).apply{marginStart=dp(2)})
   }
   metric("LTP",if(stock.ltp>0)money(stock.ltp) else if(stock.close>0)money(stock.close) else "—",ink(),0.82f)
   metric("CHG",if(stock.ltp>0)String.format(Locale.US,"%+.2f%%",stock.changePct) else "—",if(stock.ltp>0)tone else muted(),0.88f)
   metric("VOL",if(stock.relativeVolume>0)String.format(Locale.US,"%.2f×",stock.relativeVolume) else "—",if(stock.relativeVolume>=1.5)positive() else muted(),0.72f)
   content.addView(box,LinearLayout.LayoutParams(-1,dp(homeRowHeight)).apply{bottomMargin=dp(4)})
   homeSearchCards.add(box to stock.symbol)
  }
  homeSearch.addTextChangedListener(object:TextWatcher{
   override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
   override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){
    homeSearchQuery=s?.toString().orEmpty()
    val q=homeSearchQuery.trim()
    homeSearchCards.forEach{(view,symbol)->view.visibility=if(q.isBlank()||symbol.contains(q,true))View.VISIBLE else View.GONE}
   }
   override fun afterTextChanged(s:Editable?){}
  })
  val universeCount=runCatching{org.json.JSONArray(prefs.getString("universe_instruments_"+current,"[]")?:"[]").length()}.getOrDefault(0)
  val coverage=if(universeCount>0)" · constituent list "+universeCount else ""
  content.addView(txt("Showing "+visible.size+" of "+ordered.size+" stocks · "+universeLabel()+coverage,9f,muted()).apply{setPadding(dp(4),dp(7),0,dp(4))})
  if(universeCount>0&&ordered.size<universeCount)content.addView(txt("Scan coverage: "+ordered.size+" of "+universeCount+" constituents have saved rows. Missing candle history is shown as unavailable after the next complete scan.",9f,muted()).apply{setPadding(dp(4),dp(2),0,dp(6))})
  if(visible.size<ordered.size)content.addView(btn("Load next 50 stocks"){homeVisibleLimit=(homeVisibleLimit+50).coerceAtMost(ordered.size);render("Home")})
 }
 private lateinit var homeIndexCards:LinearLayout
 private fun showHomeIndexPicker(){val names=scanUniverses.map{it.first}.toTypedArray();val current=prefs.getString("scan_universe","NIFTY50")?:"NIFTY50";val at=scanUniverses.indexOfFirst{it.second==current}.coerceAtLeast(0);themedDialog().setTitle("Choose NSE index").setSingleChoiceItems(names,at){dialog,which->dialog.dismiss();selectHomeUniverse(scanUniverses[which].second)}.setNegativeButton("Cancel",null).show()}
 private fun selectHomeUniverse(value:String){val old=prefs.getString("scan_universe","NIFTY50")?:"NIFTY50";if(value==old)return;prefs.edit().putString("scan_universe",value).apply();filter="All";homeVisibleLimit=50;loadScanResults();render("Home");ensureFreshScan()}
 private val liveNseIndices=listOf(
  "NIFTY 50" to "NSE_INDEX|Nifty 50",
  "NIFTY NEXT 50" to "NSE_INDEX|Nifty Next 50",
  "NIFTY 100" to "NSE_INDEX|Nifty 100",
  "NIFTY 200" to "NSE_INDEX|Nifty 200",
  "NIFTY 500" to "NSE_INDEX|Nifty 500",
  "NIFTY BANK" to "NSE_INDEX|Nifty Bank",
  "NIFTY MIDCAP 100" to "NSE_INDEX|Nifty Midcap 100",
  "NIFTY MIDCAP 150" to "NSE_INDEX|Nifty Midcap 150",
  "NIFTY MIDCAP 50" to "NSE_INDEX|Nifty Midcap 50",
  "NIFTY SMALLCAP 50" to "NSE_INDEX|Nifty Smallcap 50",
  "NIFTY SMALLCAP 100" to "NSE_INDEX|Nifty Smallcap 100",
  "NIFTY SMALLCAP 250" to "NSE_INDEX|Nifty Smallcap 250",
  "NIFTY MIDSMALLCAP 400" to "NSE_INDEX|Nifty MidSml 400",
  "NIFTY MID SELECT" to "NSE_INDEX|Nifty Mid Select",
  "NIFTY LARGEMID 250" to "NSE_INDEX|Nifty LargeMid250",
  "NIFTY TOTAL MARKET" to "NSE_INDEX|Nifty Total Mkt",
  "NIFTY MICROCAP 250" to "NSE_INDEX|Nifty Microcap 250",
  "NIFTY AUTO" to "NSE_INDEX|Nifty Auto",
  "NIFTY IT" to "NSE_INDEX|Nifty IT",
  "NIFTY PSU BANK" to "NSE_INDEX|Nifty PSU Bank",
  "NIFTY PRIVATE BANK" to "NSE_INDEX|Nifty Pvt Bank",
  "NIFTY FINANCIAL SERVICES" to "NSE_INDEX|Nifty Fin Service",
  "NIFTY FIN SERVICE 25/50" to "NSE_INDEX|Nifty FinSer25/50",
  "NIFTY PHARMA" to "NSE_INDEX|Nifty Pharma",
  "NIFTY FMCG" to "NSE_INDEX|Nifty FMCG",
  "NIFTY METAL" to "NSE_INDEX|Nifty Metal",
  "NIFTY REALTY" to "NSE_INDEX|Nifty Realty",
  "NIFTY MEDIA" to "NSE_INDEX|Nifty Media",
  "NIFTY ENERGY" to "NSE_INDEX|Nifty Energy",
  "NIFTY INFRA" to "NSE_INDEX|Nifty Infra",
  "NIFTY COMMODITIES" to "NSE_INDEX|Nifty Commodities",
  "NIFTY CONSUMPTION" to "NSE_INDEX|Nifty Consumption",
  "NIFTY PSE" to "NSE_INDEX|Nifty PSE",
  "NIFTY SERVICES" to "NSE_INDEX|Nifty Serv Sector",
  "NIFTY CONSUMER DURABLES" to "NSE_INDEX|Nifty Cons Durbl",
  "NIFTY HEALTHCARE" to "NSE_INDEX|Nifty Healthcare",
  "NIFTY OIL & GAS" to "NSE_INDEX|Nifty Oil and Gas",
  "NIFTY INDIA MFG" to "NSE_INDEX|Nifty India Mfg",
  "NIFTY INDIA DEFENCE" to "NSE_INDEX|Nifty Ind Defence",
  "NIFTY MNC" to "NSE_INDEX|Nifty MNC",
  "NIFTY ALPHALOWVOL 30" to "NSE_INDEX|Nifty AlphaLowVol",
  "NIFTY 200 MOMENTUM 30" to "NSE_INDEX|Nifty200Momentm30",
  "NIFTY 500 MULTICAP 50:25:25" to "NSE_INDEX|Nifty500 Multicap",
  "NIFTY M150 QUALITY 50" to "NSE_INDEX|Nifty M150 QLTY50",
  "NIFTY CPSE" to "NSE_INDEX|Nifty CPSE",
  "NIFTY INDIA DIGITAL" to "NSE_INDEX|Nifty Ind Digital",
 )
 private fun indexMarketTicker(){
  val box=LinearLayout(this).apply{orientation=1;setPadding(dp(14),dp(12),dp(14),dp(12));background=shape(panel())}
  val header=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
  header.addView(txt("INDEX WATCH",10f,accent,true),LinearLayout.LayoutParams(0,-2,1f))
  header.addView(txt("LIVE · UPSTOX",9f,muted(),true))
  header.addView(btn("↻"){refreshIndexQuotes(true)},LinearLayout.LayoutParams(dp(42),dp(34)))
  header.addView(btn(if(indexWatchExpanded)"⌃" else "⌄"){
   indexWatchExpanded=!indexWatchExpanded
   render(page)
  },LinearLayout.LayoutParams(dp(42),dp(34)))
  box.addView(header)
  val primary=liveNseIndices.filter{it.first=="NIFTY 50"||it.first=="NIFTY BANK"}
  val remaining=liveNseIndices.filterNot{it.first=="NIFTY 50"||it.first=="NIFTY BANK"}
  val visible=primary+(if(indexWatchExpanded)remaining else emptyList())
  visible.chunked(2).forEach{pair->
   val row=LinearLayout(this).apply{orientation=0}
   pair.forEachIndexed{idx,item->
    val raw=prefs.getString("index_quote_"+item.second,"")?:""
    val q=runCatching{JSONObject(raw)}.getOrNull()
    val ltp=q?.optDouble("ltp",0.0)?:0.0
    val pct=q?.optDouble("change_pct",0.0)?:0.0
    val absolute=q?.optDouble("change_points",if(ltp>0&&pct>-99.0)ltp*pct/(100.0+pct) else 0.0)?:0.0
    val tone=if(pct>=0)positive() else negative()
    val cell=LinearLayout(this@MainActivity).apply{orientation=1;setPadding(dp(8),dp(9),dp(8),dp(9))}
    cell.addView(txt(item.first,11f,muted(),true))
    val valueView=txt(if(ltp>0)money(ltp) else "—",18f,ink(),true)
    val changeView=txt(if(ltp>0)String.format(Locale.US,"%+.2f  (%+.2f%%)",absolute,pct) else "Waiting for quote",10f,tone,true)
    indexQuoteValueViews[item.second]=valueView;indexQuoteChangeViews[item.second]=changeView
    cell.addView(valueView);cell.addView(changeView)
    row.addView(cell,LinearLayout.LayoutParams(0,-2,1f))
    if(idx==0&&pair.size==2)row.addView(View(this).apply{setBackgroundColor(paletteColors().divider)},LinearLayout.LayoutParams(dp(1),dp(54)))
   }
   if(pair.size==1)row.addView(View(this),LinearLayout.LayoutParams(0,dp(1),1f))
   box.addView(row)
  }
  val stamp=prefs.getLong("index_quotes_updated_at",0L)
  val quoteError=prefs.getString("index_quotes_error","")?:""
  indexQuoteStatusView=txt(if(quoteError.isNotBlank())"Quote error · "+quoteError else if(stamp>0)"Updated "+java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(stamp)) else "Connect Upstox to load live index prices",9f,if(quoteError.isNotBlank())negative() else muted())
  box.addView(indexQuoteStatusView)
  val lp=LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(14);content.addView(box,lp)
  if(TokenVault.read(this).orEmpty().isNotBlank() && System.currentTimeMillis()-stamp>10_000L)refreshIndexQuotes(false)
 }
private fun updateIndexTickerViews(){
  liveNseIndices.forEach{item->
   val q=runCatching{JSONObject(prefs.getString("index_quote_"+item.second,"")?:"")}.getOrNull()
   val ltp=q?.optDouble("ltp",0.0)?:0.0;val pct=q?.optDouble("change_pct",0.0)?:0.0
   val absolute=q?.optDouble("change_points",if(ltp>0&&pct>-99.0)ltp*pct/(100.0+pct) else 0.0)?:0.0
   indexQuoteValueViews[item.second]?.text=if(ltp>0)money(ltp) else "—"
   indexQuoteChangeViews[item.second]?.apply{text=if(ltp>0)String.format(Locale.US,"%+.2f  (%+.2f%%)",absolute,pct) else "Waiting for quote";setTextColor(if(pct>=0)positive() else negative())}
  }
  val stamp=prefs.getLong("index_quotes_updated_at",0L);val error=prefs.getString("index_quotes_error","")?:""
  indexQuoteStatusView?.apply{text=if(error.isNotBlank())"Quote error · "+error else if(stamp>0)"Updated "+java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(stamp)) else "Connect Upstox to load live index prices";setTextColor(if(error.isNotBlank())negative() else muted())}
 }
 private fun refreshIndexQuotes(showToast:Boolean){
  val token=TokenVault.read(this).orEmpty()
  if(token.isBlank()){if(showToast)toast("Save a valid Upstox access token in Settings first.");return}
  if(indexQuoteRefreshRunning){if(showToast)toast("Index quotes are already refreshing.");return}
  indexQuoteRefreshRunning=true
  thread{
   try{
    val editor=prefs.edit()
    val updatedKeys=mutableSetOf<String>()
    fun normalise(v:String)=java.net.URLDecoder.decode(v.trim().replace(':','|'),"UTF-8").replace("+"," ").replace(Regex("\\s+")," ").lowercase(Locale.US)
    fun saveQuote(key:String,obj:JSONObject):Unit{
     val ltp=obj.optDouble("last_price",0.0)
     if(ltp<=0)return
     val ohlc=obj.optJSONObject("ohlc")
     val cp=obj.optDouble("cp",ohlc?.optDouble("close",0.0)?:0.0)
     val pct=if(cp>0)(ltp-cp)/cp*100.0 else 0.0
     editor.putString("index_quote_"+key,JSONObject().put("ltp",ltp).put("change_points",ltp-cp).put("change_pct",pct).toString())
     updatedKeys.add(key)
    }
    fun fetch(keys:List<String>):JSONObject{
     val url="https://api.upstox.com/v3/market-quote/ltp?instrument_key="+java.net.URLEncoder.encode(keys.joinToString(","),"UTF-8")
     val req=Request.Builder().url(url).header("Accept","application/json").header("Authorization","Bearer "+token).build()
     return http.newCall(req).execute().use{response->
      val body=response.body?.string().orEmpty()
      if(response.code==401||response.code==403)throw IllegalStateException("Upstox HTTP "+response.code+" · access token rejected or expired. Save a fresh Upstox access token in Settings.")
      if(!response.isSuccessful)throw IllegalStateException("Upstox HTTP "+response.code+" · "+body.take(120))
      JSONObject(body).optJSONObject("data")?:JSONObject()
     }
    }
    // Fetch each index independently. One invalid instrument key must not reject
    // the entire batch and suppress valid NIFTY 50 / NIFTY BANK quotes.
    val failures=mutableListOf<String>()
    liveNseIndices.forEach{item->
     try{
      val one=fetch(listOf(item.second))
      val responseKey=one.keys().asSequence().firstOrNull()
      val obj=responseKey?.let{one.optJSONObject(it)}
      if(obj==null){failures.add(item.first+": empty response")}
      else{
       val returnedInstrument=obj.optString("instrument_token")
       val exact=(normalise(responseKey)==normalise(item.second))||
        (returnedInstrument.isNotBlank()&&normalise(returnedInstrument)==normalise(item.second))
       if(exact){
        saveQuote(item.second,obj)
        if(item.second !in updatedKeys)failures.add(item.first+": no usable LTP")
       }else failures.add(item.first+": response instrument mismatch")
      }
     }catch(e:Exception){
      failures.add(item.first+": "+(e.message?: "quote request failed").take(100))
     }
    }
    if(updatedKeys.isEmpty())throw IllegalStateException("No usable index quotes. "+failures.take(3).joinToString(" · "))
    val missing=liveNseIndices.filter{it.second !in updatedKeys}.map{it.first}
    editor.putInt("last_index_quote_count",updatedKeys.size).putLong("index_quotes_updated_at",System.currentTimeMillis())
    if(missing.isEmpty())editor.remove("index_quotes_error") else editor.putString("index_quotes_error","Unavailable: "+failures.take(4).joinToString(" · "))
    editor.apply()
    runOnUiThread{
     indexQuoteRefreshRunning=false
     if(page=="Home")updateIndexTickerViews()
     if(showToast)toast("Updated "+updatedKeys.size+" of "+liveNseIndices.size+" NSE index quotes."+if(missing.isNotEmpty())" Missing: "+missing.joinToString(", ") else "")
    }
   }catch(e:Exception){
    val message=e.message?:"Network/API error"
    prefs.edit().putString("index_quotes_error",message).apply()
    runOnUiThread{
     indexQuoteRefreshRunning=false
     if(page=="Home")updateIndexTickerViews()
     if(showToast)toast("Index quote refresh failed: "+message)
    }
   }
  }
 }
private fun homeStockSearch(){
  heading("Search stocks","Find a symbol in the selected index's saved scan.")
  val search=EditText(this).apply{
   hint="Search stock symbol (e.g. RELIANCE)"
   isSingleLine=true
   textSize=14f
   setTextColor(ink())
   setHintTextColor(muted())
   inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
   setPadding(dp(14),dp(11),dp(14),dp(11))
   background=shape(panel())
  }
  content.addView(search,LinearLayout.LayoutParams(-1,dp(50)))
  val results=LinearLayout(this).apply{orientation=1}
  val resultLp=LinearLayout.LayoutParams(-1,-2);resultLp.topMargin=dp(8);resultLp.bottomMargin=dp(12);content.addView(results,resultLp)
  search.addTextChangedListener(object:TextWatcher{
   override fun beforeTextChanged(c:CharSequence?,start:Int,count:Int,after:Int){}
   override fun onTextChanged(c:CharSequence?,start:Int,before:Int,count:Int){
    results.removeAllViews()
    val q=c?.toString()?.trim()?.uppercase(Locale.US).orEmpty()
    if(q.isEmpty())return
    val matches=stocks.filter{it.symbol.contains(q)}.take(8)
    if(matches.isEmpty()){
     results.addView(txt("No matching stock in the current scan. Check the selected index or run its scan.",12f,muted()))
    }else{
     matches.forEach{stock->
      val row=LinearLayout(this@MainActivity).apply{orientation=1;setPadding(dp(12),dp(9),dp(12),dp(9));background=shape(panel());setOnClickListener{selected=stock;render("Details")}}
      row.addView(txt(stock.symbol,14f,ink(),true))
      val price=if(stock.ltp>0)"LTP "+money(stock.ltp) else "Close "+money(stock.close)
      row.addView(txt(price+"  ·  "+stock.signal,11f,muted()))
      val lp=LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(6);results.addView(row,lp)
     }
    }
   }
   override fun afterTextChanged(c:Editable?){}
  })
 }
 private fun filtered(f:String):List<Stock>{return when(f){"Bullish"->stocks.filter{it.signal=="Bullish"};"Bearish"->stocks.filter{it.signal=="Bearish"};"Mixed / Recovery"->stocks.filter{it.signal=="Mixed"};"Golden Cross"->stocks.filter{it.golden};"Death Cross"->stocks.filter{it.death};else->stocks}}
 private fun trendBias(s:Stock):Pair<String,Int>{
  if(!s.ema20Available||!s.ema50Available||!s.ema200Available||s.e20<=0||s.e50<=0||s.e200<=0||s.close<=0)return "BIAS UNAVAILABLE" to muted()
  // Crossover events remain independent Trend Bias categories, not EMA alignment labels.
  if(s.golden)return "GOLDEN CROSS" to positive()
  if(s.death)return "DEATH CROSS" to negative()
  val bullish=s.e20>s.e50&&s.e50>s.e200
  val bearish=s.e20<s.e50&&s.e50<s.e200
  if(!bullish&&!bearish)return "MIXED" to muted()
  val aligned=(bullish&&s.close>s.e20)||(bearish&&s.close<s.e20)
  val gap=kotlin.math.abs(s.e20-s.e200)/s.close*100.0
  val strength=when{gap>=3.0->"STRONG";gap>=1.0->"MODERATE";else->"DEVELOPING"}
  val direction=if(bullish)"BULLISH" else "BEARISH"
  return (direction+" · "+if(aligned)strength else "PULLBACK") to if(bullish)positive() else negative()
 }
 private fun emaStrengthSide(s:Stock):String{
   val args=arrayOf(s.close,s.e20.takeIf{s.ema20Available},s.e50.takeIf{s.ema50Available},s.e200.takeIf{s.ema200Available},s.golden,s.death,s.breakoutConfirmed,s.breakdownConfirmed,s.relativeVolume)
   val bull=StockIntelligence.emaTrendScore(s.close,s.e20.takeIf{s.ema20Available},s.e50.takeIf{s.ema50Available},s.e200.takeIf{s.ema200Available},s.golden,s.death,s.breakoutConfirmed,s.breakdownConfirmed,s.relativeVolume,true).total
   val bear=StockIntelligence.emaTrendScore(s.close,s.e20.takeIf{s.ema20Available},s.e50.takeIf{s.ema50Available},s.e200.takeIf{s.ema200Available},s.golden,s.death,s.breakoutConfirmed,s.breakdownConfirmed,s.relativeVolume,false).total
   return when { bull>bear -> "BULL "+bull; bear>bull -> "BEAR "+bear; else -> "MIXED" }
  }
  private fun emaStrengthScore(s:Stock):Int{
  val e20=s.e20.takeIf{s.ema20Available};val e50=s.e50.takeIf{s.ema50Available};val e200=s.e200.takeIf{s.ema200Available}
  val bull=StockIntelligence.emaTrendScore(s.close,e20,e50,e200,s.golden,s.death,s.breakoutConfirmed,s.breakdownConfirmed,s.relativeVolume,true)
  val bear=StockIntelligence.emaTrendScore(s.close,e20,e50,e200,s.golden,s.death,s.breakoutConfirmed,s.breakdownConfirmed,s.relativeVolume,false)
  val bias=trendBias(s).first
  return when{bias.startsWith("BULLISH")->bull.total;bias.startsWith("BEARISH")->bear.total;else->maxOf(bull.total,bear.total)}
 }
 private var trendBiasTimeframe="Daily"
 private fun refreshTrendBiasTimeframe(){
  val token=TokenVault.read(this)
  if(token.isNullOrBlank()){toast("Connect Upstox first to refresh Trend Bias.");return}
  timeframe=trendBiasTimeframe
  val unit=when(trendBiasTimeframe){"Weekly"->"weeks";"Monthly"->"months";else->"days"}
  val universe=trendBiasUniverse
  prefs.edit().putLong(scanKey("scan_started_at",unit,universe),System.currentTimeMillis()).putLong(scanKey("scan_completed_at",unit,universe),0L).putInt(scanKey("scan_offset",unit,universe),0).putString(scanKey("scan_status",unit,universe),"Trend Bias "+trendBiasTimeframe+" refresh queued").apply()
  loadScanResults(universe)
  render("Trend Bias")
  NseScanScheduler.start(this,universe,unit)
  toast(universeLabelFor(universe)+" · "+trendBiasTimeframe+" Trend Bias refresh queued.")
 }
 private fun trendBiasPage(){
  timeframe=trendBiasTimeframe
  loadScanResults()
  heading("Trend Bias","EMA 20 / 50 / 200 alignment · "+trendBiasTimeframe+" scan data")
  val selectedUniverse=trendBiasUniverse
  val indexRow=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
  val indexSpinner=Spinner(this,Spinner.MODE_DROPDOWN).apply{
   adapter=compactSpinnerAdapter(scanUniverses.map{it.first})
   stylePaletteSpinner(this);setPadding(dp(7),0,dp(7),0);minimumHeight=dp(36)
   setSelection(scanUniverses.indexOfFirst{it.second==selectedUniverse}.coerceAtLeast(0))
   onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
    override fun onNothingSelected(parent:AdapterView<*>?){}
    override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long){
     val value=scanUniverses[position].second
     if(value!=trendBiasUniverse){
      trendBiasUniverse=value
      prefs.edit().putString("trend_bias_universe",value).apply()
      timeframe=trendBiasTimeframe
      loadScanResults(value)
      render("Trend Bias")
      val unit=when(trendBiasTimeframe){"Weekly"->"weeks";"Monthly"->"months";else->"days"}
      if(prefs.getLong(scanKey("scan_completed_at",unit,value),0L)==0L)NseScanScheduler.start(this@MainActivity,value,unit)
     }
    }
   }
  }
  indexRow.addView(indexSpinner,LinearLayout.LayoutParams(0,dp(38),1f))
  content.addView(indexRow,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(6)})
  val timeframeRow=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
  listOf("Daily","Weekly","Monthly").forEach{period->
   val chip=outlinedFilterChip(period,trendBiasTimeframe){trendBiasTimeframe=period;prefs.edit().putString("trend_bias_timeframe",period).apply();loadScanResults();render("Trend Bias");ensureFreshScan()}
   timeframeRow.addView(chip,LinearLayout.LayoutParams(0,dp(36),1f).apply{marginEnd=dp(5)})
  }
  timeframeRow.addView(btn("↻"){refreshTrendBiasTimeframe()},LinearLayout.LayoutParams(dp(48),dp(36)))
  content.addView(timeframeRow,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(6)})
  val biasCounts=stocks.groupingBy{trendBias(it).first.substringBefore(" ·")}.eachCount()
  premiumHero("Market trend bias","EMA 20 · 50 · 200 alignment",biasCounts.values.sum().toString(),"CLASSIFIED")
  val eligible=stocks.filter{it.ema20Available&&it.ema50Available&&it.ema200Available&&it.close>0&&it.e20>0&&it.e50>0&&it.e200>0}
  val classified=eligible.map{it to trendBias(it).first}
  val bullish=classified.filter{it.second.startsWith("BULLISH")}
  val bearish=classified.filter{it.second.startsWith("BEARISH")}
  val mixed=classified.filter{it.second=="MIXED"}
  val golden=classified.filter{it.second=="GOLDEN CROSS"}
  val death=classified.filter{it.second=="DEATH CROSS"}
  val unavailable=stocks.size-eligible.size
  distributionCard("TREND DISTRIBUTION",classified.size,listOf(
   Triple("Bullish",bullish.size,positive()),Triple("Bearish",bearish.size,negative()),Triple("Mixed",mixed.size,muted()),
   Triple("Golden Cross",golden.size,paletteAccent(prefs.getString("palette","Slate & ink blue")?:"Slate & ink blue")),
   Triple("Death Cross",death.size,blend(negative(),muted(),0.38f))
  ))

  content.addView(txt("ⓘ",18f,accent,true).apply{gravity=Gravity.END;setOnClickListener{themedDialog().setTitle("Trend Bias").setMessage("Bullish: EMA 20 > EMA 50 > EMA 200. Bearish: EMA 20 < EMA 50 < EMA 200. Price on the opposite side of EMA 20 is labelled PULLBACK. Golden Cross and Death Cross are separate crossover-event categories. Other EMA arrangements are MIXED. Incomplete EMA history is excluded.").setPositiveButton("Got it",null).show()}},LinearLayout.LayoutParams(-1,dp(26)))
  val filterOptions=listOf("All","Bullish","Bearish","Mixed","Golden Cross","Death Cross")
  val selectedBias=trendBiasFilter
  val filterRow=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
  filterOptions.forEach{choice->
   val b=outlinedFilterChip(choice,selectedBias){trendBiasFilter=choice;render("Trend Bias")}
   b.minWidth=dp(76)
   filterRow.addView(b,LinearLayout.LayoutParams(-2,dp(36)).apply{marginEnd=dp(6)})
  }
  val filterScroll=HorizontalScrollView(this).apply{isHorizontalScrollBarEnabled=false;clipToPadding=false;addView(filterRow)}
  content.addView(filterScroll,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(6)})
  val sortOptions=listOf("EMA strength score","Trend strength","Relative volume","Symbol A–Z")
  val sortRow=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
  sortRow.addView(txt("SORT BY",8f,muted(),true),LinearLayout.LayoutParams(0,-2,1f))
  sortRow.addView(btn("↕  "+trendBiasSort,false){
   themedDialog().setTitle("Sort Trend Bias stocks").setSingleChoiceItems(sortOptions.toTypedArray(),sortOptions.indexOf(trendBiasSort).coerceAtLeast(0)){d,w->
    trendBiasSort=sortOptions[w];prefs.edit().putString("trend_bias_sort",trendBiasSort).apply();d.dismiss();render("Trend Bias")
   }.setNegativeButton("Cancel",null).show()
  }.apply{minHeight=dp(32);minimumHeight=dp(32);textSize=9f;setPadding(dp(8),0,dp(8),0)},LinearLayout.LayoutParams(-2,dp(32)))
  content.addView(sortRow,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(6)})
  val stockSearch=EditText(this).apply{
   hint="Search stock symbol"
   isSingleLine=true
   textSize=12f
   setTextColor(ink())
   setHintTextColor(muted())
   inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
   setPadding(dp(12),dp(7),dp(12),dp(7))
   background=shape(panel())
  }
  content.addView(stockSearch,LinearLayout.LayoutParams(-1,dp(42)).apply{bottomMargin=dp(8)})
  val rows=when(selectedBias){"Bullish"->bullish;"Bearish"->bearish;"Mixed"->mixed;"Golden Cross"->golden;"Death Cross"->death;else->classified}
  val sorted=when(trendBiasSort){
   "EMA strength score"->rows.sortedWith(compareByDescending<Pair<Stock,String>>{emaStrengthScore(it.first)}.thenByDescending{it.first.relativeVolume}.thenBy{it.first.symbol})
   "Relative volume"->rows.sortedWith(compareByDescending<Pair<Stock,String>>{it.first.relativeVolume}.thenBy{it.first.symbol})
   "Symbol A–Z"->rows.sortedBy{it.first.symbol}
   else->rows.sortedWith(compareByDescending<Pair<Stock,String>>{pair->
    val bias=pair.second
    when{bias.contains("STRONG")->3;bias.contains("MODERATE")->2;bias.contains("DEVELOPING")->1;else->0}
   }.thenByDescending{it.first.relativeVolume}.thenBy{it.first.symbol})
  }
  if(sorted.isEmpty())card("No stocks in this category","Run or refresh the selected index scan. Trend Bias is calculated only where EMA 20, 50 and 200 are all available.")
  val trendBiasSearchRows=mutableListOf<Pair<View,String>>()
  val noSearchMatches=txt("No matching stocks",12f,muted()).apply{visibility=View.GONE}
  content.addView(noSearchMatches)
  sorted.forEach{pair->
   val stock=pair.first;val bias=pair.second
   val box=LinearLayout(this).apply{
    orientation=0;gravity=Gravity.CENTER_VERTICAL
    setPadding(dp(11),dp(10),dp(10),dp(10))
    background=glassPanel(panel(),15)
    elevation=0f
    isClickable=true;isFocusable=true
    setOnClickListener{selected=stock;render("Details")}
   }
   val left=LinearLayout(this).apply{orientation=1}
   left.addView(txt(stock.symbol,15f,ink(),true))
   left.addView(txt("EMA20 "+money(stock.e20)+" · EMA50 "+money(stock.e50)+" · EMA200 "+money(stock.e200),10f,muted()).apply{setPadding(0,dp(4),0,0);maxLines=2})
   box.addView(left,LinearLayout.LayoutParams(0,-2,1f).apply{marginEnd=dp(8)})
   val right=LinearLayout(this).apply{orientation=1;gravity=Gravity.END}
   right.addView(txt(bias,11f,if(bias.startsWith("BULLISH"))positive() else if(bias.startsWith("BEARISH"))negative() else muted(),true).apply{gravity=Gravity.RIGHT})
   right.addView(txt("EMA SCORE "+emaStrengthScore(stock)+"/100 · "+emaStrengthSide(stock),11f,accent,true).apply{gravity=Gravity.RIGHT;setPadding(0,dp(4),0,0)})
   right.addView(txt("RVOL "+if(stock.relativeVolume>0)String.format(Locale.US,"%.2f×",stock.relativeVolume) else "—",10f,muted()).apply{gravity=Gravity.RIGHT;setPadding(0,dp(3),0,0)})
   box.addView(right)
   content.addView(box,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(9)})
   trendBiasSearchRows.add(box to stock.symbol.uppercase(Locale.US))
  }
  stockSearch.addTextChangedListener(object:TextWatcher{
   override fun beforeTextChanged(c:CharSequence?,start:Int,count:Int,after:Int){}
   override fun onTextChanged(c:CharSequence?,start:Int,before:Int,count:Int){
    val query=c?.toString()?.trim()?.uppercase(Locale.US).orEmpty()
    var visible=0
    trendBiasSearchRows.forEach{(view,symbol)->val match=query.isEmpty()||symbol.contains(query);view.visibility=if(match)View.VISIBLE else View.GONE;if(match)visible++}
    noSearchMatches.visibility=if(query.isNotEmpty()&&visible==0)View.VISIBLE else View.GONE
   }
   override fun afterTextChanged(editable:android.text.Editable?){}
  })
 }
 private fun stockCard(s:Stock){
  val hasLive=s.ltp>0
  val prev=if(hasLive&&s.changePct>-99.0)s.ltp/(1.0+s.changePct/100.0) else 0.0
  val absolute=if(hasLive&&prev>0)s.ltp-prev else 0.0
  val tone=if(hasLive&&s.changePct>=0)positive() else if(hasLive)negative() else muted()
  val box=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(9),dp(8),dp(8),dp(8));background=glassPanel(panel(),13);setOnClickListener{selected=s;render("Details")}}
  val left=LinearLayout(this).apply{orientation=1;addView(txt(s.symbol,13f,ink(),true));addView(txt(s.signal+" · EMA20 "+(if(s.ema20Available)money(s.e20) else "N/A"),9f,muted()))}
  box.addView(left,LinearLayout.LayoutParams(0,-2,1.15f))
  fun value(text:String,weight:Float,color:Int){box.addView(txt(text,10f,color,true).apply{gravity=Gravity.RIGHT},LinearLayout.LayoutParams(0,-2,weight))}
  value(if(hasLive)money(s.ltp) else "—",1f,ink())
  value(if(hasLive)String.format(Locale.US,"%+.2f",absolute) else "—",0.85f,tone)
  value(if(hasLive)String.format(Locale.US,"%+.2f%%",s.changePct) else "—",0.65f,tone)
  val lp=LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(5);content.addView(box,lp);animateEntry(box,(content.childCount%6)*28L)
 }
 private fun volumeBreakoutCard(s:Stock,parent:LinearLayout=content){
  val bias=trendBias(s)
  val price=if(s.ltp>0)s.ltp else s.close
  val rel=if(s.relativeVolume>0)String.format(Locale.US,"%.2fx",s.relativeVolume) else "N/A"
  val relTone=if(s.relativeVolume>=2.0)positive() else if(s.relativeVolume>=1.5)accent else muted()
  val box=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(10),dp(9),dp(9),dp(9));background=glassPanel(panel(),14);setOnClickListener{selected=s;render("Details")}}
  val left=LinearLayout(this).apply{orientation=1;addView(txt(s.symbol,13f,ink(),true));addView(txt(if(price>0)money(price) else "Price unavailable",10f,muted()))}
  box.addView(left,LinearLayout.LayoutParams(0,-2,1.0f))
  val volume=LinearLayout(this).apply{orientation=1;gravity=Gravity.END;addView(txt(rel,13f,relTone,true).apply{gravity=Gravity.RIGHT});addView(txt(if(s.breakoutConfirmed)"CONFIRMED" else if(s.breakout)"BREAKOUT" else if(s.volume>0)"VOL "+String.format(Locale.US,"%.0f",s.volume) else "NO VOL DATA",8f,muted(),true).apply{gravity=Gravity.RIGHT})}
  box.addView(volume,LinearLayout.LayoutParams(0,-2,0.78f))
  val biasView=LinearLayout(this).apply{orientation=1;gravity=Gravity.END;addView(txt(bias.first,9f,bias.second,true).apply{gravity=Gravity.RIGHT});addView(txt("EMA SCORE "+emaStrengthScore(s)+"/100 · "+emaStrengthSide(s),9f,accent,true).apply{gravity=Gravity.RIGHT});addView(txt(if(s.ema20Available&&s.ema50Available&&s.ema200Available)"EMA 20/50/200" else "EMA DATA SHORT",8f,muted()).apply{gravity=Gravity.RIGHT})}
  box.addView(biasView,LinearLayout.LayoutParams(0,-2,1.15f))
  val lp=LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(8);parent.addView(box,lp)
 }
 private fun scanner(){
  timeframe="Daily"
  prefs.edit().putString("home_timeframe","Daily").apply()
  loadScanResults()
  patternUniverse=prefs.getString("scan_universe","NIFTY50")?:"NIFTY50"

  loadPatternResults()
  heading("Stock Selection","Live NSE universe · EMA and volume intelligence")
  premiumHero("Market scanner",universeLabel()+" · Daily timeframe",stocks.size.toString(),"SAVED STOCKS")
  universeSelector()
  card("Scan progress",scanStatus())
  content.addView(btn("Start automatic scan · all NSE indices",true){startFullMarketScan()})
  val statusRow=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
  statusRow.addView(txt("Saved daily volume & EMA data",12f,muted(),true),LinearLayout.LayoutParams(0,-2,1f))
  statusRow.addView(btn("↻"){loadScanResults();render("Scanner")},LinearLayout.LayoutParams(dp(48),dp(42)))
  content.addView(statusRow)
  
  val total=stocks.size
  val highVolume=stocks.count{it.relativeVolume>=1.5}
  val confirmed=stocks.count{it.breakoutConfirmed}
  val summary=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
  fun metric(label:String,value:String,weight:Float){
   val tile=LinearLayout(this).apply{orientation=1;setPadding(dp(10),dp(11),dp(6),dp(11));background=shape(panel());addView(txt(value,18f,ink(),true));addView(txt(label,9f,muted(),true))}
   summary.addView(tile,LinearLayout.LayoutParams(0,-2,weight).apply{marginEnd=dp(6)})
  }
  metric("SCANNED",total.toString(),1f);metric("REL VOL ≥ 1.5x",highVolume.toString(),1.15f);metric("CONFIRMED",confirmed.toString(),1f)
  val summaryLp=LinearLayout.LayoutParams(-1,-2);summaryLp.bottomMargin=dp(12);content.addView(summary,summaryLp)

  val filterOptions=listOf(
   "Bullish signal","Bearish signal","Mixed signal",
   "Bullish trend bias","Bearish trend bias",
   "High relative volume (≥1.5x)","Confirmed breakout (20-candle)","Confirmed breakdown (20-candle)",
   "Golden Cross","Death Cross",
   "Price above EMA 20","Price below EMA 20",
   "Price above EMA 50","Price below EMA 50",
   "Price above EMA 200","Price below EMA 200",
   "Within 1% of EMA 20","Within 2% of EMA 20",
   "Within 1% of EMA 50","Within 2% of EMA 50",
   "Within 1% of EMA 200","Within 2% of EMA 200",
   "Low RR (<1:1)","Moderate RR (1:1–1:2)","High RR (>1:2)"
  )
  val selectedFilters=linkedSetOf<String>()
  when(filter){
   "Bullish"->selectedFilters.add("Bullish signal")
   "Bearish"->selectedFilters.add("Bearish signal")
   "Mixed / Recovery"->selectedFilters.add("Mixed signal")
  }
  val sortOptions=listOf("Relative volume · highest first","Risk–reward · highest first","Symbol · A to Z","Daily change · highest first","EMA strength score · highest first")
  var sortChoice=0
  val search=EditText(this).apply{hint="Search symbol";setSingleLine(true);setTextColor(ink());setHintTextColor(muted());background=shape(panel());setPadding(dp(12),dp(10),dp(12),dp(10))}
  val resultList=LinearLayout(this).apply{orientation=1}
  val resultCount=txt("",11f,muted(),true)
  lateinit var renderRows:(String)->Unit
  val filterButton=btn(if(selectedFilters.isEmpty())"Choose filters" else "Filters · "+selectedFilters.size+" selected"){
   val checked=BooleanArray(filterOptions.size){selectedFilters.contains(filterOptions[it])}
   themedDialog().setTitle("Filter scanned stocks")
    .setMultiChoiceItems(filterOptions.toTypedArray(),checked){_,which,isChecked->
     if(isChecked)selectedFilters.add(filterOptions[which]) else selectedFilters.remove(filterOptions[which])
    }
    .setPositiveButton("Apply"){_,_->renderRows(search.text.toString())}
    .setNeutralButton("Clear all"){_,_->selectedFilters.clear();renderRows(search.text.toString())}
    .setNegativeButton("Cancel",null).show()
  }
  val sortSpinner=Spinner(this).apply{
   adapter=ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,sortOptions)
   background=shape(panel())
   onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
    override fun onNothingSelected(parent:AdapterView<*>?){}
    override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long){sortChoice=position;renderRows(search.text.toString())}
   }
  }
  content.addView(filterButton,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(8)})
  content.addView(search,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(8)})
  content.addView(txt("SORT RESULTS",9f,muted(),true))
  content.addView(sortSpinner,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(9)})
  content.addView(resultCount)
  content.addView(resultList)

  fun rrFor(s:Stock):Double?=patternSetups.firstOrNull{it.symbol.equals(s.symbol,true)}?.riskReward?.takeIf{it.isFinite()&&it>0}
  fun nearEma(s:Stock,ema:Double,available:Boolean,pct:Double):Boolean{
   val price=if(s.ltp>0)s.ltp else s.close
   return available&&ema>0&&price>0&&kotlin.math.abs(price-ema)/ema*100.0<=pct
  }
  fun matchesFilters(s:Stock):Boolean{
   val bias=trendBias(s).first
   val rr=rrFor(s)
   return selectedFilters.all{f->
    when(f){
     "Bullish signal"->s.signal=="Bullish"
     "Bearish signal"->s.signal=="Bearish"
     "Mixed signal"->s.signal=="Mixed"
     "Bullish trend bias"->bias.startsWith("BULLISH")
     "Bearish trend bias"->bias.startsWith("BEARISH")
     "High relative volume (≥1.5x)"->s.relativeVolume>=1.5
     "Confirmed breakout (20-candle)"->s.breakoutConfirmed
     "Confirmed breakdown (20-candle)"->s.breakdownConfirmed
     "Golden Cross"->s.golden
     "Death Cross"->s.death
     "Price above EMA 20"->s.ema20Available&&s.e20>0&&s.close>s.e20
     "Price below EMA 20"->s.ema20Available&&s.e20>0&&s.close<s.e20
     "Price above EMA 50"->s.ema50Available&&s.e50>0&&s.close>s.e50
     "Price below EMA 50"->s.ema50Available&&s.e50>0&&s.close<s.e50
     "Price above EMA 200"->s.ema200Available&&s.e200>0&&s.close>s.e200
     "Price below EMA 200"->s.ema200Available&&s.e200>0&&s.close<s.e200
     "Within 1% of EMA 20"->nearEma(s,s.e20,s.ema20Available,1.0)
     "Within 2% of EMA 20"->nearEma(s,s.e20,s.ema20Available,2.0)
     "Within 1% of EMA 50"->nearEma(s,s.e50,s.ema50Available,1.0)
     "Within 2% of EMA 50"->nearEma(s,s.e50,s.ema50Available,2.0)
     "Within 1% of EMA 200"->nearEma(s,s.e200,s.ema200Available,1.0)
     "Within 2% of EMA 200"->nearEma(s,s.e200,s.ema200Available,2.0)
     "Low RR (<1:1)"->rr!=null&&rr<1.0
     "Moderate RR (1:1–1:2)"->rr!=null&&rr>=1.0&&rr<=2.0
     "High RR (>1:2)"->rr!=null&&rr>2.0
     else->true
    }
   }
  }
  renderRows={query->
   resultList.removeAllViews()
   val q=query.trim().uppercase(Locale.US)
   val filtered=stocks.filter{s->(q.isBlank()||s.symbol.uppercase(Locale.US).contains(q))&&matchesFilters(s)}
   val matches=when(sortChoice){
    1->filtered.sortedByDescending{rrFor(it)?:-1.0}
    2->filtered.sortedBy{it.symbol}
    3->filtered.sortedByDescending{it.changePct}
    4->filtered.sortedWith(compareByDescending<Stock>{emaStrengthScore(it)}.thenByDescending{it.relativeVolume}.thenBy{it.symbol})
    else->filtered.sortedByDescending{it.relativeVolume}
   }
   resultCount.text="SHOWING "+matches.size+" OF "+total+" STOCKS"+(if(selectedFilters.isEmpty())" · NO FILTERS" else " · "+selectedFilters.size+" CONDITIONS")
   val header=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(10),dp(8),dp(10),dp(8))}
   header.addView(txt("STOCK",9f,muted(),true),LinearLayout.LayoutParams(0,-2,1f))
   header.addView(txt("REL VOL",9f,muted(),true).apply{gravity=Gravity.RIGHT},LinearLayout.LayoutParams(0,-2,0.78f))
   header.addView(txt("TREND BIAS",9f,muted(),true).apply{gravity=Gravity.RIGHT},LinearLayout.LayoutParams(0,-2,1.15f))
   resultList.addView(header)
   if(matches.isEmpty()){
    val empty=LinearLayout(this).apply{orientation=1;setPadding(dp(16),dp(16),dp(16),dp(16));background=shape(panel())}
    empty.addView(txt(if(stocks.isEmpty())"Waiting for scan data" else "No matching stocks",15f,ink(),true))
    empty.addView(txt(if(stocks.isEmpty())"Connect Upstox and run the NSE scan to populate the results." else "Try removing one or more filter conditions.",12f,muted()).apply{setPadding(0,dp(5),0,0)})
    resultList.addView(empty)
   }else{
    matches.forEach{s->
     volumeBreakoutCard(s,resultList)
     val rr=rrFor(s)
     val meta=txt("RR: "+(rr?.let{String.format(Locale.US,"1:%.2f",it)}?:"N/A · no valid setup data"),9f,muted())
     resultList.addView(meta,LinearLayout.LayoutParams(-1,-2).apply{leftMargin=dp(13);bottomMargin=dp(6)})
    }
   }
  }
  renderRows("")
  search.addTextChangedListener(object:TextWatcher{
   override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
   override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){renderRows(s?.toString().orEmpty())}
   override fun afterTextChanged(s:Editable?){}
  })
  content.post{refreshLiveQuotes(false)}
 }

 private fun refreshLiveQuotes(showToast:Boolean,onlySymbol:String?=null,allCachedUniverses:Boolean=false){
  val token=TokenVault.read(this)?:run{if(showToast)toast("Connect Upstox first to refresh LTP.");return}
  val now=System.currentTimeMillis()
  if(quoteRefreshRunning){if(showToast)toast("Live quote refresh is already running.");return}
  val cooldown=10_000L-(now-lastQuoteRefreshAt)
  if(cooldown>0){if(showToast)toast("Please wait "+((cooldown+999)/1000)+"s before refreshing again.");return}
  loadScanResults()
  val unit=when(timeframe){"Weekly"->"weeks";"Monthly"->"months";else->"days"}
  val refreshAll=allCachedUniverses||onlySymbol!=null
  val cacheRows=if(refreshAll)scanUniverses.associate{it.second to stocksForUniverse(it.second,unit)} else mapOf((prefs.getString("scan_universe","NIFTY50")?:"NIFTY50") to stocks.toList())
  val targets=cacheRows.values.flatten().filter{it.instrumentKey.isNotBlank()&&(onlySymbol==null||it.symbol.equals(onlySymbol,true))}.distinctBy{it.instrumentKey}
  if(targets.isEmpty()){
   ensureFreshScan()
   if(showToast)toast("Stock scan data is not ready. Starting or recovering the NSE scan; stock rows will appear as batches are saved.")
   return
  }
  quoteRefreshRunning=true
  lastQuoteRefreshAt=now
  thread(name="NsePulse-LiveQuotes"){
   try{
    val updated=HashMap<String,Pair<Double,Double>>()
    for(batch in targets.chunked(500)){
     val keys=batch.joinToString(","){it.instrumentKey}
     val url="https://api.upstox.com/v3/market-quote/ltp?instrument_key="+java.net.URLEncoder.encode(keys,"UTF-8")
     var success=false
     var lastError="Quote request failed"
     for(attempt in 0..3){
      val req=Request.Builder().url(url).header("Accept","application/json").header("Authorization","Bearer "+token).build()
      http.newCall(req).execute().use{response->
       val body=response.body?.string().orEmpty()
       if(response.code==429){lastError="Upstox rate limit reached (429)"}
       else if(!response.isSuccessful){throw IllegalStateException("Upstox quote HTTP "+response.code)}
       else{
        val data=JSONObject(body).optJSONObject("data")?:JSONObject()
        val iterator=data.keys()
        while(iterator.hasNext()){
         val obj=data.optJSONObject(iterator.next())?:continue
         val instrument=obj.optString("instrument_token")
         val ltp=obj.optDouble("last_price",0.0)
         val cp=obj.optDouble("cp",0.0)
         if(instrument.isNotBlank()&&ltp>0&&cp>0)updated[instrument]=Pair(ltp,(ltp-cp)/cp*100.0)
        }
        success=true
       }
      }
      if(success)break
      if(attempt<3)Thread.sleep(1000L shl attempt)
     }
     if(!success)throw IllegalStateException(lastError+"; wait a minute and try again.")
    }
    runOnUiThread{
     if(refreshAll){
      cacheRows.forEach{(universe,rows)->
       val raw=prefs.getString("scan_results_"+universe+"_"+unit,"[]")?:"[]"
       runCatching{
        val arr=org.json.JSONArray(raw)
        for(i in 0 until arr.length()){
         val obj=arr.optJSONObject(i)?:continue
         val q=updated[obj.optString("instrument_key")]?:continue
         obj.put("ltp",q.first).put("change_pct",q.second)
        }
        prefs.edit().putString("scan_results_"+universe+"_"+unit,arr.toString()).apply()
       }
      }
      loadScanResults()
     }else{
      for(i in stocks.indices){
       val stock=stocks[i]
       val q=updated[stock.instrumentKey]?:continue
       stocks[i]=stock.copy(ltp=q.first,changePct=q.second)
      }
      val arr=org.json.JSONArray()
      val priorRows=runCatching{org.json.JSONArray(prefs.getString(scanKey("scan_results",unit),"[]")?:"[]")}.getOrNull()
      stocks.forEach{stock->
       val prior=priorRows?.let{rows->(0 until rows.length()).mapNotNull{rows.optJSONObject(it)}.firstOrNull{it.optString("symbol").equals(stock.symbol,true)}}
       val row=prior?:JSONObject()
       row.put("symbol",stock.symbol).put("instrument_key",stock.instrumentKey).put("close",stock.close).put("ema20",stock.e20).put("ema50",stock.e50).put("ema200",stock.e200).put("signal",stock.signal).put("golden",stock.golden).put("death",stock.death).put("volume",stock.volume).put("average_volume_20",stock.averageVolume20).put("relative_volume",stock.relativeVolume).put("candle_count",stock.candleCount).put("ema20_available",stock.ema20Available).put("ema50_available",stock.ema50Available).put("ema200_available",stock.ema200Available).put("open",stock.open).put("high",stock.high).put("low",stock.low).put("resistance_20",stock.resistance20).put("breakout",stock.breakout).put("breakout_confirmed",stock.breakoutConfirmed).put("ltp",stock.ltp).put("change_pct",stock.changePct).put("breakdown_confirmed",stock.breakdownConfirmed)
       arr.put(row)
      }
      prefs.edit().putString(scanKey("scan_results",unit),arr.toString()).apply()
     }
     prefs.edit().putLong("quotes_updated_at",System.currentTimeMillis()).apply()
     if(page=="Details"){selected=stocks.firstOrNull{it.symbol.equals(selected?.symbol,true)}?:selected;suppressRenderFade=true;render("Details")}else if(page=="Home"||page=="Scanner"){suppressRenderFade=true;render(page)}
     if(showToast)toast("Live quotes updated for "+updated.size+" instruments across "+(if(refreshAll)cacheRows.size else 1)+" cached universe(s).")
     quoteRefreshRunning=false
    }
   }catch(e:Throwable){
    android.util.Log.e("NsePulse","Live quote refresh crashed",e)
    runOnUiThread{
     if(showToast)toast(if(e.message?.contains("429")==true)"Upstox rate limit reached. Wait a minute before retrying." else "Live quote refresh failed safely: "+(e.message?:e.javaClass.simpleName))
     quoteRefreshRunning=false
    }
   }
  }
 }
  private data class Strength(val total:Int,val volume:Int,val ema:Int,val candle:Int,val breakout:Int,val alignment:Int,val direction:String,val rv:Double,val buying:String,val selling:String,val buyPressurePct:Int,val sellPressurePct:Int,val breakoutLabel:String)
 private fun strengthFor(o:JSONObject,signals:List<String>):Strength{
  val close=o.optDouble("close");val e20=o.optDouble("ema20");val e50=o.optDouble("ema50");val e200=o.optDouble("ema200");val rv=o.optDouble("relative_volume")
  val vol=when{rv<0.75->0;rv<1.0->5;rv<1.5->10;rv<2.0->15;rv<3.0->20;else->25}
  val sig=o.optString("signal","Mixed")
  // EMA alignment score rewards ordered structure and meaningful separation;
  // a valid but very tight EMA stack must not automatically receive 25/25.
  val ema=if(close<=0||e20<=0||e50<=0||e200<=0)0 else{
   val bullishStack=e20>e50&&e50>e200
   val bearishStack=e20<e50&&e50<e200
   val bullishPrice=close>e20
   val bearishPrice=close<e20
   val spread=(kotlin.math.abs(e20-e50)+kotlin.math.abs(e50-e200))/close*100.0
   when{
    bullishStack&&bullishPrice||bearishStack&&bearishPrice->when{
     spread>=2.0->25
     spread>=1.0->22
     spread>=0.4->18
     else->15
    }
    bullishStack||bearishStack->when{
     spread>=2.0->17
     spread>=1.0->15
     else->12
    }
    (e20>e50&&e50<e200)||(e20<e50&&e50>e200)->8
    (e20>e50)||(e50>e200)->5
    else->2
   }
  }
  val hi=o.optDouble("high");val lo=o.optDouble("low");val range=(hi-lo).coerceAtLeast(0.0)
  val pos=if(range>0)((close-lo)/range).coerceIn(0.0,1.0) else 0.5
  val buyPct=((pos*100.0)+0.5).toInt().coerceIn(0,100)
  val sellPct=100-buyPct
  val candle=when{range<=0->5;pos>=0.75||pos<=0.25->15;pos in 0.4..0.6->7;else->10}
  val breakout=if(o.optBoolean("breakout_confirmed"))20 else if(o.optBoolean("breakout"))10 else 0
  val dir=if(sig=="Bullish")"Bullish" else if(sig=="Bearish")"Bearish" else "Mixed"
  val aligned=signals.count{it==dir&&it!="Mixed"};val mtf=when{signals.size>=3&&aligned==3->15;aligned==2->10;aligned==1->5;else->0}
  val buy=when{buyPct>=70->"Strong";buyPct>=55->"Moderate";else->"Weak"}
  val sell=when{sellPct>=70->"Strong";sellPct>=55->"Moderate";else->"Low"}
  return Strength((vol+ema+candle+breakout+mtf).coerceIn(0,100),vol,ema,candle,breakout,mtf,dir,rv,buy,sell,buyPct,sellPct,if(breakout==20)"Confirmed" else if(breakout==10)"Developing" else "Not confirmed")
 }
 private fun strengthBandColor(score:Int):Int=when{
  score>=70->positive()
  score>=45->blend(positive(),negative(),0.48f)
  else->negative()
 }
 private fun scoreRow(label:String,value:Int,max:Int){
  val box=LinearLayout(this).apply{orientation=1;setPadding(dp(11),dp(8),dp(11),dp(8));background=shape(panel())}
  val row=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL};row.addView(txt(label,12f,ink(),true),LinearLayout.LayoutParams(0,-2,1f));row.addView(txt("$value / $max",12f,strengthBandColor(if(max>0)value*100/max else 0),true));box.addView(row)
  val ratio=if(max>0)(value.toFloat()/max).coerceIn(0f,1f) else 0f
  val barColor=when{ratio>=0.70f->positive();ratio>=0.40f->blend(positive(),negative(),0.48f);else->negative()}
  val track=LinearLayout(this).apply{orientation=0;background=shape(if(dark)blend(panel(),Color.WHITE,0.12f) else blend(panel(),Color.BLACK,0.08f))}
  track.addView(View(this).apply{setBackgroundColor(barColor)},LinearLayout.LayoutParams(0,dp(7),ratio.coerceAtLeast(0.001f)))
  track.addView(View(this),LinearLayout.LayoutParams(0,dp(7),(1f-ratio).coerceAtLeast(0.001f)))
  box.addView(track,LinearLayout.LayoutParams(-1,dp(7)));val lp=LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(6);content.addView(box,lp);animateEntry(box,45L);animateProgress(track)
 }
 private fun stockDetailCacheKey(instrumentKey:String,unit:String)="stock_detail_v2_"+java.net.URLEncoder.encode(instrumentKey,"UTF-8")+"_"+unit
 private fun stockFromDetailJson(o:JSONObject,base:Stock):Stock=Stock(
  o.optString("symbol",base.symbol),o.optDouble("close",base.close),o.optDouble("ema20"),o.optDouble("ema50"),o.optDouble("ema200"),o.optString("signal","Mixed"),
  o.optBoolean("golden"),o.optBoolean("death"),o.optDouble("volume"),o.optDouble("average_volume_20"),o.optDouble("relative_volume"),o.optInt("candle_count"),
  o.optBoolean("ema20_available",o.optDouble("ema20")>0),o.optBoolean("ema50_available",o.optDouble("ema50")>0),o.optBoolean("ema200_available",o.optDouble("ema200")>0),
  o.optDouble("open"),o.optDouble("high"),o.optDouble("low"),o.optDouble("resistance_20"),o.optBoolean("breakout"),o.optBoolean("breakout_confirmed"),base.instrumentKey,base.ltp,base.changePct,o.optBoolean("breakdown_confirmed",base.breakdownConfirmed)
 )
 private fun timeframeCacheUnit(label:String)=PatternTimeframeRules.cacheUnit(label)
 private fun timeframeSpec(label:String):Pair<String,Int> = PatternTimeframeRules.spec(label).let{it.unit to it.interval}
 private fun fetchIndividualTimeframe(token:String,base:Stock,label:String):JSONObject{
  val (unit,interval)=timeframeSpec(label)
  val today=LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"))
  val from=when(label){"Weekly"->today.minusYears(10);"Monthly"->LocalDate.of(2000,1,1);"30 Min","1 Hour","2 Hour","4 Hour"->today.minusDays(89);else->today.minusYears(10)}.toString()
  val to=today.toString()
  val url="https://api.upstox.com/v3/historical-candle/"+java.net.URLEncoder.encode(base.instrumentKey,"UTF-8")+"/"+unit+"/"+interval+"/"+to+"/"+from
  val request=Request.Builder().url(url).header("Accept","application/json").header("Authorization","Bearer "+token).build()
  http.newCall(request).execute().use{response->
   val body=response.body?.string().orEmpty()
   if(!response.isSuccessful)throw IllegalStateException("Upstox historical API HTTP "+response.code+" · "+body.take(160))
   val candles=JSONObject(body).optJSONObject("data")?.optJSONArray("candles")?:throw IllegalStateException("No "+label+" candles returned for "+base.symbol)
   val now=java.time.OffsetDateTime.now(java.time.ZoneId.of("Asia/Kolkata"))
   val rows=(0 until candles.length()).mapNotNull{candles.optJSONArray(it)}.sortedBy{it.optString(0)}.filter{row->
    if(unit=="days"||unit=="weeks"||unit=="months"){
     val d=runCatching{LocalDate.parse(row.optString(0).take(10))}.getOrNull()
     d!=null&&when(unit){"weeks"->d.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY))<today.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY));"months"->d.withDayOfMonth(1)<today.withDayOfMonth(1);else->d<today}
    }else{
     PatternTimeframeRules.isCompletedRow(row.optString(0),label,now)
    }
   }
   val technicalCandles=TechnicalIndicators.validCandles(rows.map{row->TechnicalIndicators.Candle(
     row.optString(0),row.optDouble(1,Double.NaN),row.optDouble(2,Double.NaN),row.optDouble(3,Double.NaN),row.optDouble(4,Double.NaN),row.optDouble(5,0.0)
    )})
    val closes=technicalCandles.map{it.close}
    if(closes.isEmpty())throw IllegalStateException("No completed "+label+" candles available for "+base.symbol)
    val technical=TechnicalIndicators.snapshot(technicalCandles)
    val adr14=technicalCandles.takeLast(14).takeIf{it.size==14}?.map{it.high-it.low}?.average()
    val adrPct=adr14?.let{if(closes.last()>0)it/closes.last()*100.0 else null}
    fun ema(period:Int):Double{
    if(closes.size<period)return 0.0
    var value=closes.take(period).average();val alpha=2.0/(period+1)
    for(i in period until closes.size)value=alpha*closes[i]+(1-alpha)*value
    return value
   }
   val e20=ema(20);val e50=ema(50);val e100=ema(100);val e200=ema(200);val close=closes.last()
   val return20=closes.takeIf{it.size>20}?.let{(it.last()/it[it.size-21]-1.0)*100.0}
   val return60=closes.takeIf{it.size>60}?.let{(it.last()/it[it.size-61]-1.0)*100.0}
   val latest=rows.last();val averageVolume=rows.dropLast(1).takeLast(20).map{it.optDouble(5,0.0)}.average().takeIf{it.isFinite()}?:0.0
   val volume=latest.optDouble(5,0.0);val rv=if(averageVolume>0)volume/averageVolume else 0.0
   val high=latest.optDouble(2);val low=latest.optDouble(3);val open=latest.optDouble(1)
   val resistance=rows.dropLast(1).takeLast(20).maxOfOrNull{it.optDouble(2)}?:0.0
   val support=rows.dropLast(1).takeLast(20).minOfOrNull{it.optDouble(3)}?:0.0
   val breakout=resistance>0&&close>resistance
   val breakdown=support>0&&close<support
   val signal=if(e20>0&&e50>0&&e200>0&&close>e20&&e20>e50&&e50>e200)"Bullish" else if(e20>0&&e50>0&&e200>0&&close<e20&&e20<e50&&e50<e200)"Bearish" else "Mixed"
   return JSONObject().put("symbol",base.symbol).put("instrument_key",base.instrumentKey).put("timeframe_label",label).put("timeframe_unit",unit).put("timeframe_interval",interval).put("fetched_at",System.currentTimeMillis())
    .put("close",close).put("ema20",e20).put("ema50",e50).put("ema100",e100).put("ema200",e200).put("ema20_available",e20>0).put("ema50_available",e50>0).put("ema100_available",e100>0).put("ema200_available",e200>0)
    .put("signal",signal).put("golden",false).put("death",false).put("open",open).put("high",high).put("low",low)
    .put("volume",volume).put("average_volume_20",averageVolume).put("relative_volume",rv).put("resistance_20",resistance)
    .put("breakout",breakout).put("breakout_confirmed",breakout&&rv>=1.5).put("support_20",support).put("breakdown",breakdown).put("breakdown_confirmed",breakdown&&rv>=1.5).put("candle_count",closes.size)
     .put("return_20_pct",return20?:JSONObject.NULL).put("return_60_pct",return60?:JSONObject.NULL)
     .put("rsi14",technical.rsi14?:JSONObject.NULL).put("atr14",technical.atr14?:JSONObject.NULL).put("atr_pct",technical.atrPct?:JSONObject.NULL)
     .put("adx14",technical.adx14?:JSONObject.NULL).put("plus_di14",technical.plusDi14?:JSONObject.NULL).put("minus_di14",technical.minusDi14?:JSONObject.NULL)
     .put("macd",technical.macd?:JSONObject.NULL).put("macd_signal",technical.macdSignal?:JSONObject.NULL).put("macd_histogram",technical.macdHistogram?:JSONObject.NULL)
     .put("adr14",adr14?:JSONObject.NULL).put("adr_pct",adrPct?:JSONObject.NULL)
  }
 }
 private fun loadHomeIntradayTimeframe(label:String){
  if(homeTimeframeFetchRunning){toast("A timeframe scan is already running.");return}
  val token=TokenVault.read(this)
  if(token.isNullOrBlank()){toast("Connect Upstox to calculate "+label+" EMA values.");return}
  val existingRows=stocks.toList()
  val universe=prefs.getString("scan_universe","NIFTY50")?:"NIFTY50"
  val instrumentRaw=prefs.getString("universe_instruments_"+universe,"[]")?:"[]"
  val constituentRows=runCatching{val a=org.json.JSONArray(instrumentRaw);(0 until a.length()).mapNotNull{i->a.optJSONObject(i)?.let{o->val symbol=o.optString("symbol");val key=o.optString("instrument_key");if(symbol.isBlank()||key.isBlank())null else existingRows.firstOrNull{it.symbol.equals(symbol,true)}?:Stock(symbol,0.0,0.0,0.0,0.0,"Mixed",instrumentKey=key)}}}.getOrDefault(emptyList())
  val baseRows=(existingRows+constituentRows).distinctBy{it.symbol}
  if(baseRows.isEmpty()){toast("Load the selected index constituents first.");return}
  homeTimeframeFetchRunning=true
  toast("Calculating "+label+" EMA values for "+baseRows.size+" stocks…")
  thread(name="NsePulse-HomeTimeframe"){
   runCatching{ensureBenchmarkTimeframe(token,label)}.onFailure{recordAppLog("Benchmark "+label+" · "+(it.message?:it.javaClass.simpleName))}
   val output=mutableListOf<Stock>()
   var failed=0
   baseRows.forEachIndexed{index,base->
    try{
     val key=stockDetailCacheKey(base.instrumentKey,timeframeCacheUnit(label))
     val cached=runCatching{prefs.getString(key,null)?.let{JSONObject(it)}}.getOrNull()
     val row=if(cached!=null&&System.currentTimeMillis()-cached.optLong("fetched_at",0L)<6L*60L*60L*1000L)cached else fetchIndividualTimeframe(token,base,label).also{prefs.edit().putString(key,it.toString()).apply()}
     output.add(stockFromDetailJson(row,base))
    }catch(e:Exception){
     failed++;recordAppLog("Home "+label+" EMA · "+base.symbol+" · "+(e.message?:e.javaClass.simpleName))
     output.add(base)
    }
    if(index%5==4)Thread.sleep(350L)
    if(index%5==4||index==baseRows.lastIndex){
     val snapshot=output.toList()
     runOnUiThread{
      if(page=="Home"&&timeframe==label){
       stocks.clear();stocks.addAll(snapshot+baseRows.drop(snapshot.size))
       if(index==baseRows.lastIndex)render("Home")
      }
     }
    }
   }
   val arr=org.json.JSONArray();output.forEach{row->arr.put(JSONObject().put("symbol",row.symbol).put("close",row.close).put("ema20",row.e20).put("ema50",row.e50).put("ema200",row.e200).put("signal",row.signal).put("golden",row.golden).put("death",row.death).put("volume",row.volume).put("average_volume_20",row.averageVolume20).put("relative_volume",row.relativeVolume).put("candle_count",row.candleCount).put("ema20_available",row.ema20Available).put("ema50_available",row.ema50Available).put("ema200_available",row.ema200Available).put("open",row.open).put("high",row.high).put("low",row.low).put("resistance_20",row.resistance20).put("breakout",row.breakout).put("breakout_confirmed",row.breakoutConfirmed).put("instrument_key",row.instrumentKey).put("ltp",row.ltp).put("change_pct",row.changePct).put("breakdown_confirmed",row.breakdownConfirmed))};prefs.edit().putString("home_timeframe_results_"+universe+"_"+label.lowercase(Locale.US).replace(" ","_"),arr.toString()).apply()
   runOnUiThread{
    homeTimeframeFetchRunning=false
    if(page=="Home"&&timeframe==label&&prefs.getString("scan_universe","NIFTY50")==universe){stocks.clear();stocks.addAll(output);render("Home");toast(label+" calculations complete · "+output.size+" stocks · "+failed+" unavailable")}
   }
  }
 }
 private fun ensureBenchmarkTimeframe(token:String,label:String){
  if(label !in listOf("30 Min","1 Hour","2 Hour","4 Hour"))return
  val key=stockDetailCacheKey("NSE_INDEX|Nifty 50",timeframeCacheUnit(label))
  val cached=runCatching{prefs.getString(key,null)?.let{JSONObject(it)}}.getOrNull()
  if(cached!=null&&System.currentTimeMillis()-cached.optLong("fetched_at",0L)<6L*60L*60L*1000L)return
  val benchmarkStock=Stock("NIFTY 50",0.0,0.0,0.0,0.0,"Mixed",instrumentKey="NSE_INDEX|Nifty 50")
  val benchmark=fetchIndividualTimeframe(token,benchmarkStock,label)
  prefs.edit().putString(key,benchmark.toString()).apply()
 }
 private fun selectStockTimeframe(label:String,base:Stock){
  timeframe=label;prefs.edit().putString("home_timeframe",label).apply()
  val key=stockDetailCacheKey(base.instrumentKey,timeframeCacheUnit(label))
  val cached=runCatching{prefs.getString(key,null)?.let{JSONObject(it)}}.getOrNull()
  val fresh=cached!=null&&cached.optBoolean("ema100_available",false)&&System.currentTimeMillis()-cached.optLong("fetched_at",0L)<6L*60L*60L*1000L
  if(fresh){
   selected=stockFromDetailJson(cached!!,base);render("Details")
   if(label in listOf("30 Min","1 Hour","2 Hour","4 Hour")){
    val token=TokenVault.read(this)
    if(!token.isNullOrBlank())thread(name="NsePulse-Benchmark"){runCatching{ensureBenchmarkTimeframe(token,label)}.onSuccess{runOnUiThread{if(page=="Details"&&timeframe==label)render("Details")}}.onFailure{recordAppLog("Benchmark "+label+" · "+(it.message?:it.javaClass.simpleName))}}
   }
   return
  }
  val token=TokenVault.read(this)
  if(token.isNullOrBlank()){toast("Connect Upstox to load "+label+" candles.");render("Details");return}
  if(detailFetchRunning){toast("A stock timeframe request is already running.");return}
  detailFetchRunning=true
  toast("Loading "+base.symbol+" · "+label+" candles from Upstox…")
  thread{
   try{
    val row=fetchIndividualTimeframe(token,base,label)
    prefs.edit().putString(key,row.toString()).apply()
    runCatching{ensureBenchmarkTimeframe(token,label)}.onFailure{recordAppLog("Benchmark "+label+" · "+(it.message?:it.javaClass.simpleName))}
    runOnUiThread{selected=stockFromDetailJson(row,base);detailFetchRunning=false;render("Details")}
   }catch(e:Exception){
    runOnUiThread{detailFetchRunning=false;toast("Could not load "+label+" data: "+(e.message?:"network/API error"));render("Details")}
   }
  }
 }
 private fun reloadSelectedStockTimeframe(base:Stock){
  val token=TokenVault.read(this)
  if(token.isNullOrBlank()){toast("Connect Upstox before reloading timeframe data.");return}
  if(detailFetchRunning){toast("A timeframe request is already running.");return}
  val requested=timeframe
  detailFetchRunning=true
  toast("Reloading "+base.symbol+" · "+requested+"…")
  thread(name="NsePulse-ReloadTimeframe"){
   try{
    val row=fetchIndividualTimeframe(token,base,requested)
    prefs.edit().putString(stockDetailCacheKey(base.instrumentKey,timeframeCacheUnit(requested)),row.toString()).apply()
    runCatching{ensureBenchmarkTimeframe(token,requested)}.onFailure{recordAppLog("Benchmark "+requested+" · "+(it.message?:it.javaClass.simpleName))}
    runOnUiThread{
     detailFetchRunning=false
     if(page=="Details"&&timeframe==requested&&selected?.instrumentKey==base.instrumentKey){
      selected=stockFromDetailJson(row,base)
      render("Details")
      toast(requested+" data reloaded · other timeframe history preserved")
     }
    }
   }catch(e:Exception){
    runOnUiThread{
     detailFetchRunning=false
     toast("Could not reload "+requested+": "+(e.message?:"network/API error"))
     if(page=="Details"&&timeframe==requested)render("Details")
    }
   }
  }
 }
 private fun runHistoricalBacktest(stock:Stock){
  val token=TokenVault.read(this)
  if(token.isNullOrBlank()){toast("Connect Upstox before running a backtest.");return}
  toast("Downloading historical candles for "+stock.symbol+"…")
  thread(name="NsePulse-Backtest"){
   try{
    val today=LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"))
    val from=today.minusYears(5)
    val url="https://api.upstox.com/v3/historical-candle/"+java.net.URLEncoder.encode(stock.instrumentKey,"UTF-8")+"/days/1/"+today+"/"+from
    val req=Request.Builder().url(url).header("Accept","application/json").header("Authorization","Bearer "+token).build()
    val candles=http.newCall(req).execute().use{res->val body=res.body?.string().orEmpty();if(!res.isSuccessful)throw IOException("Historical data HTTP "+res.code+" · "+body.take(120));JSONObject(body).optJSONObject("data")?.optJSONArray("candles")?:throw IOException("No historical candle data returned")}
    val bars=(0 until candles.length()).mapNotNull{candles.optJSONArray(it)?.let{row->val stamp=row.optString(0);val open=row.optDouble(1);val close=row.optDouble(4);if(open>0&&close>0)Triple(stamp,open,close)else null}}.sortedBy{it.first}
    if(bars.size<220)throw IllegalStateException("At least 220 daily candles are required; received "+bars.size)
    val closes=bars.map{it.third}
    fun emaAt(end:Int,period:Int):Double{if(end+1<period)return 0.0;var value=closes.subList(end+1-period,end+1).average();val alpha=2.0/(period+1);for(k in end+1-period+1..end)value=alpha*closes[k]+(1-alpha)*value;return value}
    data class Trade(val entry:Double,val exit:Double,val entryDate:String,val exitDate:String,val netPct:Double)
    val trades=mutableListOf<Trade>();var entry:Double?=null;var entryDate="";var equity=1.0;var peak=1.0;var maxDrawdown=0.0
    val feeAndSlippage=0.0015 // 0.10% estimated costs + 0.05% slippage per side.
    for(i in 201 until bars.lastIndex){
     val fast=emaAt(i,20);val slow=emaAt(i,50);val trend=emaAt(i,200)
     val prevFast=emaAt(i-1,20);val prevSlow=emaAt(i-1,50)
     val nextOpen=bars[i+1].second
     if(entry==null&&prevFast<=prevSlow&&fast>slow&&closes[i]>trend){
      entry=nextOpen*(1+feeAndSlippage);entryDate=bars[i+1].first
     }else if(entry!=null&&((prevFast>=prevSlow&&fast<slow)||closes[i]<trend)){
      val exit=nextOpen*(1-feeAndSlippage);val net=exit/entry-1.0
      equity*=1.0+net;peak=maxOf(peak,equity);maxDrawdown=maxOf(maxDrawdown,(peak-equity)/peak)
      trades.add(Trade(entry,exit,entryDate,bars[i+1].first,net*100));entry=null
     }
    }
    if(entry!=null){val exit=closes.last()*(1-feeAndSlippage);val net=exit/entry-1.0;equity*=1.0+net;peak=maxOf(peak,equity);maxDrawdown=maxOf(maxDrawdown,(peak-equity)/peak);trades.add(Trade(entry,exit,entryDate,bars.last().first,net*100))}
    val wins=trades.count{it.netPct>0};val grossWin=trades.filter{it.netPct>0}.sumOf{it.netPct};val grossLoss=kotlin.math.abs(trades.filter{it.netPct<=0}.sumOf{it.netPct})
    val profitFactor=if(grossLoss>0)grossWin/grossLoss else if(grossWin>0)Double.POSITIVE_INFINITY else 0.0
    val total=(equity-1)*100;val winRate=if(trades.isEmpty())0.0 else wins*100.0/trades.size
    val result="Strategy: Daily EMA 20/50 crossover with EMA 200 trend filter\nPeriod: "+bars.first().first+" to "+bars.last().first+" · "+bars.size+" candles\nTrades: "+trades.size+" · Win rate: "+String.format(Locale.US,"%.1f%%",winRate)+"\nNet compounded return: "+String.format(Locale.US,"%+.2f%%",total)+"\nMax drawdown: "+String.format(Locale.US,"%.2f%%",maxDrawdown*100)+"\nProfit factor: "+(if(profitFactor.isInfinite())"∞" else String.format(Locale.US,"%.2f",profitFactor))+"\n\nCosts assumed: 0.10% charges + 0.05% slippage per side. Entries/exits use next candle open. No taxes/impact model; past performance is not predictive."
    runOnUiThread{themedDialog().setTitle(stock.symbol+" · Historical Backtest").setMessage(result).setPositiveButton("OK",null).show()}
   }catch(e:Exception){recordAppLog("Backtest "+stock.symbol+" · "+(e.message?:e.javaClass.simpleName));runOnUiThread{themedDialog().setTitle("Backtest unavailable").setMessage(e.message?: "Historical data error").setPositiveButton("OK",null).show()}}
  }
 }
 private fun ensureHorizonData(base:Stock){
  val token=TokenVault.read(this)?:return
  if(horizonDataFetchRunning)return
  // Only fetch the selected timeframe on Details; other horizon frames use cache.
  val required=listOf(timeframe)
  val now=System.currentTimeMillis()
  fun retryKey(label:String)="horizon_retry_"+base.instrumentKey.hashCode()+"_"+timeframeCacheUnit(label)
  val missing=required.filter{label->
   val key=stockDetailCacheKey(base.instrumentKey,timeframeCacheUnit(label))
   val cached=runCatching{prefs.getString(key,null)?.let{JSONObject(it)}}.getOrNull()
   val fetchedAt=cached?.optLong("fetched_at",0L)?:0L
   val candleCount=cached?.optInt("candle_count",0)?:0
   val cacheFresh=cached!=null&&fetchedAt>0L&&candleCount>0&&now-fetchedAt<6L*60L*60L*1000L
   val retryDeferred=now-prefs.getLong(retryKey(label),0L)<15L*60L*1000L
   !cacheFresh&&!retryDeferred
  }
  if(missing.isEmpty())return
  horizonDataFetchRunning=true
  thread(name="NsePulse-HorizonData"){
   var fetched=0
   val failures=mutableListOf<String>()
   try{
    missing.forEach{label->
     try{
      val row=fetchIndividualTimeframe(token,base,label)
      prefs.edit().putString(stockDetailCacheKey(base.instrumentKey,timeframeCacheUnit(label)),row.toString())
       .remove(retryKey(label)).apply()
      fetched++
     }catch(e:Exception){
      prefs.edit().putLong(retryKey(label),System.currentTimeMillis()).apply()
      failures.add(label+": "+(e.message?:e.javaClass.simpleName))
      recordAppLog("Horizon data · "+base.symbol+" · "+label+" · "+(e.message?:e.javaClass.simpleName))
     }
     Thread.sleep(250L)
    }
   }finally{
    horizonDataFetchRunning=false
   }
   runOnUiThread{
    if(page=="Details"&&selected?.instrumentKey==base.instrumentKey){
     render("Details")
     if(fetched>0)toast("Horizon data loaded · "+fetched+"/"+missing.size+" timeframes")
     else if(failures.isNotEmpty())toast("Some horizon data unavailable. Retry in 15 minutes or check Settings → Logs.")
    }
   }
  }
 }
 private fun details(){
  val base=selected?:return
  ensureHorizonData(base)
  val unit=timeframeCacheUnit(timeframe)
  val cachedDetail=runCatching{prefs.getString(stockDetailCacheKey(base.instrumentKey,unit),null)?.let{JSONObject(it)}}.getOrNull()
  val s=if(cachedDetail!=null)stockFromDetailJson(cachedDetail,base) else if(unit=="days")base else base
  val back=txt("← Back",13f,ink(),true).apply{gravity=Gravity.CENTER;setPadding(dp(12),dp(7),dp(12),dp(7));background=glassPanel(panel(),20);elevation=0f;setOnClickListener{render(previousPage)}}
  content.addView(back,LinearLayout.LayoutParams(-2,-2));premiumHero("Stock overview",s.symbol+" · NSE",money(if(s.ltp>0)s.ltp else s.close),if(s.ltp>0)String.format(Locale.US,"%+.2f%% TODAY",s.changePct) else "LATEST CLOSE")
  val quote=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(13),dp(10),dp(9),dp(10));background=glassPanel(panel(),20);elevation=dp(2).toFloat()}
  quote.addView(LinearLayout(this).apply{orientation=1;addView(txt(if(s.ltp>0)"Live LTP" else "Latest completed close",15f,ink(),true));addView(txt(money(if(s.ltp>0)s.ltp else s.close)+(if(s.ltp>0)" · "+String.format(Locale.US,"%+.2f%%",s.changePct)+" today" else " · quote unavailable"),12f,muted()))},LinearLayout.LayoutParams(0,-2,1f))
  quote.addView(txt("↻",24f,accent,true).apply{gravity=Gravity.CENTER;setOnClickListener{refreshLiveQuotes(true,s.symbol)}},LinearLayout.LayoutParams(dp(42),dp(42)))
  content.addView(pulseSurface(quote,20),LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(7)})
  heading("Timeframe")
  val scanUnit=when(timeframe){"Weekly"->"weeks";"Monthly"->"months";"30 Min"->"minutes_30";"1 Hour"->"hours_1";"2 Hour"->"hours_2";"4 Hour"->"hours_4";else->"days"}
  val scanRows=runCatching{org.json.JSONArray(prefs.getString(scanKey("scan_results",scanUnit),"[]")?:"[]")}.getOrNull()
  val scanRow=scanRows?.let{arr->(0 until arr.length()).mapNotNull{arr.optJSONObject(it)}.firstOrNull{it.optString("symbol").equals(s.symbol,true)}}
  val emaSource=cachedDetail?.takeIf{it.optBoolean("ema100_available",false)}?:scanRow?:cachedDetail
  val detailTimeframes=listOf("30 Min","1 Hour","2 Hour","4 Hour","Daily","Weekly","Monthly")
  val detailTf=Spinner(this,Spinner.MODE_DROPDOWN).apply{
    adapter=compactSpinnerAdapter(detailTimeframes)
    background=glassPanel(panel(),20);elevation=dp(2).toFloat()
    setPopupBackgroundDrawable(GradientDrawable().apply{
     setColor(panel());cornerRadius=dp(12).toFloat();setStroke(dp(1),paletteColors().divider)
    })
    setDropDownVerticalOffset(dp(3))
   setSelection(detailTimeframes.indexOf(timeframe).coerceAtLeast(0))
   onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
    override fun onNothingSelected(parent:AdapterView<*>?){}
    override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long){
     val next=detailTimeframes[position]
     if(next!=timeframe)selectStockTimeframe(next,base)
    }
   }
  }
  detailTf.background=glassPanel(panel(),16)
  val timeframeControls=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}
  timeframeControls.addView(detailTf,LinearLayout.LayoutParams(0,dp(44),1f).apply{rightMargin=dp(7)})
  val reload=txt("↻ Reload",12f,ink(),true).apply{
   gravity=Gravity.CENTER
   setPadding(dp(12),0,dp(12),0)
   background=glassPanel(panel(),16)
   setOnClickListener{reloadSelectedStockTimeframe(base)}
  }
  timeframeControls.addView(reload,LinearLayout.LayoutParams(dp(104),dp(44)))
  content.addView(timeframeControls,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(7)})
  val indicatorSource=cachedDetail?:scanRow
   fun indicatorNumber(key:String):Double?{
   val source=indicatorSource?:return null
   if(!source.has(key)||source.isNull(key))return null
   val value=source.optDouble(key,Double.NaN)
   return value.takeIf{it.isFinite()}
  }
  val indicatorCard=LinearLayout(this).apply{
   orientation=LinearLayout.VERTICAL
   setPadding(dp(12),dp(7),dp(12),dp(7))
   background=shape(panel())
  }
  fun indicatorRow(label:String,value:String,detail:String="",info:String){
    val row=LinearLayout(this).apply{orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL;setPadding(0,dp(4),0,dp(4))}
    row.addView(txt(label,12f,muted(),true),LinearLayout.LayoutParams(0,-2,1f))
    val valueColumn=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;gravity=Gravity.END
     addView(txt(value,13f,ink(),true));if(detail.isNotBlank())addView(txt(detail,10f,muted()))}
    row.addView(valueColumn,LinearLayout.LayoutParams(0,-2,1f))
    row.addView(txt("ⓘ",17f,accent,true).apply{gravity=Gravity.CENTER;contentDescription="Explain "+label;setPadding(dp(8),dp(2),dp(2),dp(2))
     setOnClickListener{themedDialog().setTitle(label).setMessage(info).setPositiveButton("Got it",null).show()}
    },LinearLayout.LayoutParams(dp(34),dp(36)))
    indicatorCard.addView(row)
   }
   val ema100=emaSource?.optDouble("ema100",Double.NaN)?.takeIf{it.isFinite()&&it>0}?:0.0
  indicatorRow("EMA 20",if(s.e20>0)money(s.e20) else "—",info="EMA 20 is the exponential moving average of the last 20 completed candles. It reacts relatively quickly to recent price changes. Price above it can indicate short-term strength or potential support; price below it can indicate weakness or potential resistance. It is a lagging reference, not a guaranteed support level.")
  indicatorRow("EMA 50",if(s.e50>0)money(s.e50) else "—",info="EMA 50 is the exponential moving average of the last 50 completed candles. It is commonly used to assess the intermediate trend. Price above it can indicate strength; price below it can indicate weakness. It may act as dynamic support or resistance, but can fail.")
  indicatorRow("EMA 100",if(ema100>0)money(ema100) else "—",info="EMA 100 is the exponential moving average of the last 100 completed candles. It gives a slower view of the trend than EMA 20 or EMA 50. Compare price and shorter EMAs with it to judge whether the broader selected-timeframe trend is aligned.")
  indicatorRow("EMA 200",if(s.e200>0)money(s.e200) else "—",info="EMA 200 is the exponential moving average of the last 200 completed candles. It is commonly used as a long-term trend reference. Price above it may indicate a stronger longer-term structure; price below it may indicate weakness. It is lagging and is not a guaranteed support or resistance level.")
  val rsi=indicatorNumber("rsi14")
  indicatorRow("RSI (14)",rsi?.let{String.format(Locale.US,"%.2f",it)}?:"—",info="Relative Strength Index measures momentum on a scale from 0 to 100 using the last 14 completed candles. Above 70 is commonly considered overbought and below 30 oversold, but these are context-dependent zones, not automatic reversal signals. RSI can remain high or low during strong trends.")
  val atr=indicatorNumber("atr14");val atrPct=indicatorNumber("atr_pct")
  indicatorRow("ATR (14)",atr?.let{money(it)}?:"—",atrPct?.let{String.format(Locale.US,"%.2f%% of price",it)}?:"",info="Average True Range measures volatility over 14 completed candles, including gaps from the previous close. The rupee value is ATR in price units. Percentage of price = ATR ÷ latest completed close × 100. For example, 2.5% means the recent average true range is about 2.5% of the stock price per selected candle. Higher values mean wider typical movement, not bullish or bearish direction.")
  val adr=indicatorNumber("adr14");val adrPct=indicatorNumber("adr_pct")
  indicatorRow("ADR (14)",adr?.let{money(it)}?:"—",adrPct?.let{String.format(Locale.US,"%.2f%% of price",it)}?:"",info="Average Range is the average High minus Low over the last 14 completed candles in the selected timeframe. Percentage of price = ADR ÷ latest completed close × 100. For example, 2.0% means the average candle high-to-low range is about 2.0% of the stock price. Unlike ATR, this calculation does not include the previous-close gap component. It measures range, not direction.")
  val adx=indicatorNumber("adx14")
  indicatorRow("ADX (14)",adx?.let{String.format(Locale.US,"%.2f",it)}?:"—",info="Average Directional Index measures trend strength, not direction. Readings around 20–25 and above are often used as evidence that a trend may be strengthening, but thresholds vary by market. Use +DI and -DI to assess directional pressure: +DI above -DI suggests bullish pressure; -DI above +DI suggests bearish pressure. ADX alone is not a buy or sell signal.")
  val macd=indicatorNumber("macd");val macdSignal=indicatorNumber("macd_signal");val macdHist=indicatorNumber("macd_histogram")
  indicatorRow("MACD (12, 26, 9)",if(macd!=null&&macdSignal!=null)String.format(Locale.US,"%.2f / %.2f",macd,macdSignal) else "—",
    macdHist?.let{String.format(Locale.US,"Histogram %+.2f",it)}?:"",info="MACD compares the 12-period EMA with the 26-period EMA. The 9-period signal line smooths the MACD line. The displayed pair is MACD / signal. A MACD line above its signal suggests positive momentum; below suggests negative momentum. The histogram is MACD minus signal: positive means MACD is above signal, negative means it is below. Interpret crossovers with price action and timeframe context.")
  val periods=listOf("Daily" to "days","Weekly" to "weeks","Monthly" to "months")
  val records=periods.mapNotNull{p->
   val unit=p.second
   val detail=runCatching{prefs.getString(stockDetailCacheKey(base.instrumentKey,unit),null)?.let{JSONObject(it)}}.getOrNull()
   val raw=prefs.getString(scanKey("scan_results",unit),"[]")?:"[]"
   val indexed=runCatching{val a=org.json.JSONArray(raw);(0 until a.length()).map{a.getJSONObject(it)}.firstOrNull{it.optString("symbol").equals(s.symbol,true)}}.getOrNull()
   val o=detail?:indexed
   o?.let{p.first to it}
  }
  val signals=records.map{it.second.optString("signal","Mixed")}
  val ema20=s.e20;val ema50=s.e50;val ema200=s.e200
  // Factor values measure alignment with the stock's own direction, so bearish
  // setups are ranked on the same 0..100 scale as bullish setups.
  val bullishDirection=s.signal.equals("Bullish",true)
  val bearishDirection=s.signal.equals("Bearish",true)
  val directionalKnown=bullishDirection||bearishDirection
  val trendFactor=if(ema20>0&&ema50>0&&ema200>0&&directionalKnown)when{
   bullishDirection&&ema20>ema50&&ema50>ema200&&s.close>ema20->95.0
   bearishDirection&&ema20<ema50&&ema50<ema200&&s.close<ema20->95.0
   bullishDirection&&ema20>ema50&&ema50>ema200->75.0
   bearishDirection&&ema20<ema50&&ema50<ema200->75.0
   else->25.0
  }else if(ema20>0&&ema50>0&&ema200>0)50.0 else null
  val candleRange=(s.high-s.low).coerceAtLeast(0.0)
  val candlePosition=if(candleRange>0.0)((s.close-s.low)/candleRange*100.0).coerceIn(0.0,100.0) else null
  val structureFactor=candlePosition?.takeIf{directionalKnown}?.let{if(bearishDirection)100.0-it else it}
  val volumeFactor=s.relativeVolume.takeIf{it.isFinite()&&it>0.0}?.let{(it/2.5*100.0).coerceIn(0.0,100.0)}
  val momentumFactor=indicatorNumber("rsi14")?.let{rsi->
   val aligned=if(bearishDirection)100.0-rsi else rsi
   ((aligned-30.0)/40.0*100.0).coerceIn(0.0,100.0)
  }?:indicatorNumber("macd_histogram")?.let{hist->
   val aligned=if(bearishDirection)-hist else hist
   when{aligned>0->65.0;aligned<0->35.0;else->50.0}
  }
  val niftyRows=runCatching{org.json.JSONArray(prefs.getString(scanKey("scan_results",scanUnit,"NIFTY50"),"[]")?:"[]")}.getOrNull()
  val benchmarkReturns=niftyRows?.let{rows->(0 until rows.length()).mapNotNull{rows.optJSONObject(it)?.let{row->
   if(row.has("return_20_pct")&&!row.isNull("return_20_pct"))row.optDouble("return_20_pct",Double.NaN).takeIf{it.isFinite()} else null
  }}}?:emptyList()
  val benchmarkDetail=if(scanUnit in setOf("minutes_30","hours_1","hours_2","hours_4"))runCatching{
   prefs.getString(stockDetailCacheKey("NSE_INDEX|Nifty 50",scanUnit),null)?.let{JSONObject(it)}
  }.getOrNull() else null
  val directBenchmarkReturn=benchmarkDetail?.optDouble("return_20_pct",Double.NaN)?.takeIf{it.isFinite()}
  val benchmarkReturn=directBenchmarkReturn?:benchmarkReturns.takeIf{it.size>=10}?.average()
  val benchmarkSource=if(directBenchmarkReturn!=null)"Nifty 50 index" else if(benchmarkReturn!=null)"Nifty 50 constituent average proxy" else "Unavailable"
  val stockReturn=indicatorNumber("return_20_pct")
  val relativeStrengthPct=if(stockReturn!=null&&benchmarkReturn!=null)stockReturn-benchmarkReturn else null
  val relativeStrengthFactor=relativeStrengthPct?.takeIf{directionalKnown}?.let{delta->val aligned=if(bearishDirection)-delta else delta;((aligned+5.0)/10.0*100.0).coerceIn(0.0,100.0)}
  val breakdownCandidate=indicatorSource?.optBoolean("breakdown",false)==true
  val directionalBreakout=if(bullishDirection)s.breakoutConfirmed else if(bearishDirection)s.breakdownConfirmed else false
  val directionalCandidate=if(bullishDirection)s.breakout else if(bearishDirection)breakdownCandidate else false
  val patternFactor=when{
   directionalBreakout->95.0
   directionalCandidate->70.0
   s.close>0.0&&s.candleCount>=20->50.0
   else->null
  }
  val intelligence=StockIntelligence.score(StockIntelligence.Factors(
   trend=trendFactor,relativeStrength=relativeStrengthFactor,structure=structureFactor,volume=volumeFactor,
   pattern=patternFactor,momentum=momentumFactor
  ))
  val breadthTotal=scanRows?.length()?:0
  val breadthRows=scanRows?.let{rows->(0 until rows.length()).mapNotNull{rows.optJSONObject(it)}.mapNotNull{row->
   val close=row.optDouble("close",Double.NaN);val ema50=row.optDouble("ema50",Double.NaN)
   if(close.isFinite()&&ema50.isFinite()&&close>0.0&&ema50>0.0)close to ema50 else null
  }}?:emptyList()
  val regime=StockIntelligence.marketRegime(breadthRows)
  val breadthUniverse=if(page=="Trend Bias")trendBiasUniverse else prefs.getString("scan_universe","NIFTY50")?:"NIFTY50"
  val breadthComplete=prefs.getLong(scanKey("scan_completed_at",scanUnit,breadthUniverse),0L)>0L
  val breadthStatus=prefs.getString(scanKey("scan_status",scanUnit,breadthUniverse),"No scan status")?:"No scan status"
  val breadthCoverage=if(breadthTotal>0)breadthRows.size*100/breadthTotal else 0
  heading("Market context")
  val marketCard=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(14),dp(11),dp(14),dp(11));background=glassPanel(panel(),18)}
  val regimeLabel=when(regime.regime){StockIntelligence.Regime.BULLISH->"BULLISH";StockIntelligence.Regime.BEARISH->"BEARISH";StockIntelligence.Regime.MIXED->"MIXED"}
  val regimeColor=when(regime.regime){StockIntelligence.Regime.BULLISH->positive();StockIntelligence.Regime.BEARISH->negative();StockIntelligence.Regime.MIXED->muted()}
  marketCard.addView(txt("MARKET BREADTH · "+regimeLabel,13f,regimeColor,true))
  marketCard.addView(txt(if(regime.sampleSize==0)"Breadth data unavailable" else String.format(Locale.US,"%.1f%% above EMA 50 · %.1f%% below EMA 50",regime.bullishBreadthPct,regime.bearishBreadthPct),11f,muted()).apply{setPadding(0,dp(3),0,0)})
  marketCard.addView(txt("$breadthUniverse · $timeframe · ${regime.sampleSize}/$breadthTotal valid stocks · $breadthCoverage% EMA coverage",10f,muted()).apply{setPadding(0,dp(3),0,0)})
  marketCard.addView(txt(if(breadthComplete)"Scan complete · $breadthStatus" else "Partial / stale universe · $breadthStatus",10f,if(breadthComplete)positive() else negative()).apply{setPadding(0,dp(2),0,0)})
  marketCard.addView(txt("Relative-strength benchmark: $benchmarkSource",10f,muted()).apply{setPadding(0,dp(2),0,0)})
  content.addView(marketCard,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(5);bottomMargin=dp(8)})
  val combined=intelligence.total
  val strengthColor=strengthBandColor(combined)
  val hero=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(15),dp(14),dp(15),dp(14));background=glassPanel(panel(),22);elevation=dp(2).toFloat()}
  val top=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
  top.addView(LinearLayout(this).apply{orientation=1
   addView(txt("Stock strength",15f,ink(),true))
   addView(txt("$combined / 100",30f,strengthColor,true))
  },LinearLayout.LayoutParams(0,-2,1f))
  top.addView(txt("ⓘ",20f,accent,true).apply{
   contentDescription="Stock strength scoring guide"
   setPadding(dp(10),dp(6),dp(4),dp(6))
   setOnClickListener{themedDialog().setTitle("Stock Strength · Scoring guide").setMessage(
    "One unified score out of 100 ranks the stock's current setup; it is not a probability of profit.\n\nWEIGHTS\n• Trend and EMA structure: 22\n• Relative strength vs Nifty: 18\n• Price action and candle structure: 17\n• Volume: 16\n• Breakout / pattern quality: 17\n• Momentum (RSI / MACD): 10\n\nTimeframe alignment is contextual information when multiple timeframes are available; it is not a score factor, so missing weekly or monthly data cannot reduce score coverage.\n\nINTERPRETATION\n0–39 Weak\n40–54 Developing\n55–69 Moderate\n70–84 Strong\n85–100 Very strong\n\nMissing factors are excluded and remaining weights are normalized. Coverage shows how much of the 100-point model has usable data. A low coverage score means the displayed score is based on fewer available factors. Pattern quality is only a provisional breakout-status proxy until the pattern dataset is validated. Always review the factor breakdown and market context; this score is not a buy/sell recommendation."
   ).setPositiveButton("Got it",null).show()}
  })
  hero.addView(top)
  hero.addView(txt("Coverage "+intelligence.coveragePct+"% · "+when{combined>=85->"Very strong";combined>=70->"Strong";combined>=55->"Moderate";combined>=40->"Developing";else->"Weak"},11f,muted(),true).apply{setPadding(0,dp(3),0,0)})
  val ratio=combined.coerceIn(0,100)/100f
  val track=LinearLayout(this).apply{orientation=0;background=glassPanel(if(dark)blend(panel(),Color.WHITE,0.12f) else blend(panel(),Color.BLACK,0.08f),8)}
  track.addView(View(this).apply{setBackgroundColor(strengthColor)},LinearLayout.LayoutParams(0,dp(9),ratio.coerceAtLeast(0.001f)))
  track.addView(View(this),LinearLayout.LayoutParams(0,dp(9),(1f-ratio).coerceAtLeast(0.001f)))
  hero.addView(track,LinearLayout.LayoutParams(-1,dp(9)).apply{topMargin=dp(9)})
  content.addView(hero,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(10);bottomMargin=dp(10)})
  heading("Score breakdown")
  val factorWeights=linkedMapOf("Trend" to 22,"Relative strength" to 18,"Price action" to 17,"Volume" to 16,"Breakout / pattern" to 17,"Momentum" to 10)
  val factorLabels=linkedMapOf("Trend" to "Trend and EMA structure","Relative strength" to "Relative strength vs Nifty","Price action" to "Price action and candle structure","Volume" to "Volume","Breakout / pattern" to "Breakout and pattern quality","Momentum" to "Momentum (RSI / MACD)")
  factorWeights.forEach{(name,weight)->
   val factorScore=intelligence.breakdown[name]
   if(factorScore==null){
    val missing=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL;setPadding(dp(11),dp(8),dp(11),dp(8));background=glassPanel(panel(),14)
     addView(txt(factorLabels[name] ?: name,12f,muted(),true),LinearLayout.LayoutParams(0,-2,1f))
     addView(txt("N/A",11f,muted(),true))
    }
    content.addView(missing,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(5)})
   }else{
    scoreRow(factorLabels[name] ?: name,factorScore,100)
   }
  }
  heading("Trading horizon suitability")

  fun loadHorizonFrame(label:String,unit:String):StockIntelligence.HorizonFrame{
   val detail=runCatching{prefs.getString(stockDetailCacheKey(base.instrumentKey,unit),null)?.let{JSONObject(it)}}.getOrNull()
    ?:if(unit=="days"||unit=="weeks"||unit=="months"){
     val raw=prefs.getString(scanKey("scan_results",unit),"[]")?:"[]"
     runCatching{val arr=org.json.JSONArray(raw);(0 until arr.length()).mapNotNull{arr.optJSONObject(it)}.firstOrNull{it.optString("symbol").equals(s.symbol,true)}}.getOrNull()
    }else null
   fun number(key:String)=detail?.optDouble(key,Double.NaN)?.takeIf{it.isFinite()}
   return StockIntelligence.HorizonFrame(label,detail?.optString("signal","Mixed")?:"Mixed",detail?.optInt("candle_count",0)?:0,
    number("close"),number("ema20"),number("ema50"),number("ema200"),number("adx14"),number("relative_volume"),
    detail?.optBoolean("breakout_confirmed",false)==true,detail?.optBoolean("breakdown_confirmed",false)==true)
  }
  val f30=loadHorizonFrame("30 Min","minutes_30")
  val f1h=loadHorizonFrame("1 Hour","hours_1")
  val f2h=loadHorizonFrame("2 Hour","hours_2")
  val f4h=loadHorizonFrame("4 Hour","hours_4")
  val dailyFrame=loadHorizonFrame("Daily","days")
  val weeklyFrame=loadHorizonFrame("Weekly","weeks")
  val monthlyFrame=loadHorizonFrame("Monthly","months")
  val horizonRows=listOf(StockIntelligence.assessIntraday(f30,f1h,f2h,f4h),StockIntelligence.assessSwing(dailyFrame,weeklyFrame),StockIntelligence.assessPositional(weeklyFrame,monthlyFrame))
  horizonRows.forEach{assessment->
   val box=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(12),dp(9),dp(12),dp(9));background=glassPanel(panel(),14)}
   val row=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
   row.addView(txt(assessment.horizon.name,12f,ink(),true),LinearLayout.LayoutParams(0,-2,1f))
   val horizonSignal=if(assessment.eligible)assessment.direction else "NO TRADE"
   row.addView(txt(horizonSignal,10f,if(assessment.eligible)positive() else negative(),true))
   val primary=assessment.primary;val confirm=assessment.confirmation
   assessment.warnings.forEach{warning->box.addView(txt("WARNING · "+warning,9f,accent).apply{setPadding(0,dp(5),0,dp(2))})}
   val info=txt("ⓘ",18f,accent,true).apply{
    gravity=Gravity.CENTER;contentDescription="Explain ${assessment.horizon.name.lowercase(Locale.US)} suitability criteria"
    setPadding(dp(9),0,dp(2),0);isClickable=true;isFocusable=true
    setOnClickListener{
     val direction=assessment.direction
     val setup=when(direction){"BULLISH"->primary.breakoutConfirmed;"BEARISH"->primary.breakdownConfirmed;else->false}
     val adxText=primary.adx?.takeIf{it.isFinite()&&it>=0}?.let{"%.1f".format(Locale.US,it)}?:"Unavailable"
     val rvText=primary.relativeVolume?.takeIf{it.isFinite()&&it>0}?.let{"%.2f×".format(Locale.US,it)}?:"Unavailable"
     val threshold=when(assessment.horizon){StockIntelligence.Horizon.INTRADAY->"ADX ≥ 18; relative volume ≥ 1.2×";StockIntelligence.Horizon.SWING->"ADX ≥ 20; relative volume ≥ 1.3×";StockIntelligence.Horizon.POSITIONAL->"ADX ≥ 22; no separate relative-volume gate"}
     val logic=when(assessment.horizon){
      StockIntelligence.Horizon.INTRADAY->"For same-day trades: 30 Min is the entry/setup chart and 1 Hour must confirm direction. 2 Hour and 4 Hour are context only; a conflict reduces quality but missing context does not disqualify the setup."
      StockIntelligence.Horizon.SWING->"For trades held for several days to a few weeks: Daily is the setup chart and Weekly confirms the broader direction."
      StockIntelligence.Horizon.POSITIONAL->"For multi-week to multi-month trades: Weekly is the setup chart and Monthly confirms the long-term direction."
     }
     val minimum=when(assessment.horizon){StockIntelligence.Horizon.INTRADAY->65;StockIntelligence.Horizon.SWING->70;StockIntelligence.Horizon.POSITIONAL->75}
     val adxMinimum=when(assessment.horizon){StockIntelligence.Horizon.INTRADAY->18;StockIntelligence.Horizon.SWING->20;StockIntelligence.Horizon.POSITIONAL->22}
     val confirmationDirection=when(assessment.horizon){
      StockIntelligence.Horizon.INTRADAY,StockIntelligence.Horizon.SWING->when{
       confirm.close!=null&&confirm.ema20!=null&&confirm.ema50!=null&&confirm.ema200!=null&&confirm.close>confirm.ema20&&confirm.ema20>confirm.ema50&&confirm.ema50>confirm.ema200->"BULLISH"
       confirm.close!=null&&confirm.ema20!=null&&confirm.ema50!=null&&confirm.ema200!=null&&confirm.close<confirm.ema20&&confirm.ema20<confirm.ema50&&confirm.ema50<confirm.ema200->"BEARISH"
       else->"MIXED / UNAVAILABLE"
      }
      StockIntelligence.Horizon.POSITIONAL->when{
       confirm.close!=null&&confirm.ema20!=null&&confirm.close>confirm.ema20->"BULLISH"
       confirm.close!=null&&confirm.ema20!=null&&confirm.close<confirm.ema20->"BEARISH"
       else->"MIXED / UNAVAILABLE"
      }
     }
     val actionText=when{
      !assessment.eligible->"DO NOT TAKE A TRADE FROM THIS HORIZON YET. Wait until the failed conditions are satisfied, then refresh the data and reassess."
      direction=="BULLISH"->"BULLISH SETUP: Look for a BUY entry only when price breaks above the confirmed setup trigger. Place a stop-loss below the setup invalidation level. Avoid chasing a price that has already moved far above the trigger."
      direction=="BEARISH"->when(assessment.horizon){StockIntelligence.Horizon.INTRADAY->"BEARISH SETUP: For intraday trading, consider a SELL only after price breaks below the confirmed trigger. Place a stop-loss above the setup invalidation level. Close the short position before the trading session ends.";else->"BEARISH SETUP: Avoid fresh delivery-based BUY positions. A short trade is possible only through eligible F&O or another permitted instrument; do not assume you can carry an equity cash-market short overnight. Enter only after price breaks below the confirmed trigger, with a defined stop-loss."}
      else->"NO TRADE: The direction is mixed or unavailable. Wait for a clear bullish or bearish signal."
     }
     val message=buildString{
      append("WHAT THIS MEANS\n").append(logic).append("\n\n")
      append("HOW THE APP CHECKS THE STOCK\n")
      val primaryHistory=when(assessment.horizon){StockIntelligence.Horizon.INTRADAY->200;StockIntelligence.Horizon.SWING->200;StockIntelligence.Horizon.POSITIONAL->104}
      val confirmationHistory=when(assessment.horizon){StockIntelligence.Horizon.INTRADAY->200;StockIntelligence.Horizon.SWING->52;StockIntelligence.Horizon.POSITIONAL->24}
      append("1. Trend: ").append(if(assessment.horizon==StockIntelligence.Horizon.POSITIONAL)"Weekly requires price/EMA 20/EMA 50 alignment; Monthly confirmation uses price versus EMA 20." else "Bullish requires price > EMA 20 > EMA 50 > EMA 200; bearish requires the reverse.").append("\n")
      append("2. Confirmation: primary direction is ").append(direction).append("; confirmation direction is ").append(confirmationDirection).append(". They must agree.\n")
      append("3. History: ").append(primary.label).append(" has ").append(primary.candles).append(" completed candles (").append(primaryHistory).append(" required); ").append(confirm.label).append(" has ").append(confirm.candles).append(" (").append(confirmationHistory).append(" required). Confirmation history is horizon-specific; it does not always require EMA 200.\n")
      append("4. Trend strength: ADX is ").append(adxText).append("; minimum is ").append(adxMinimum).append(". ADX measures trend strength, not whether the trend is bullish or bearish.\n")
      if(assessment.horizon!=StockIntelligence.Horizon.POSITIONAL){
       val rvMinimum=if(assessment.horizon==StockIntelligence.Horizon.INTRADAY)"1.2×" else "1.3×"
       append("5. Trading activity: relative volume is ").append(rvText).append("; minimum is ").append(rvMinimum).append(".\n")
      }
      append("6. Setup: ").append(if(setup)"Confirmed for the current direction." else "Not confirmed. Bullish needs a confirmed breakout; bearish needs a confirmed breakdown.").append("\n\n")
      append("WHAT SHOULD YOU DO?\n").append(actionText).append("\n\n")
      if(assessment.reasons.isNotEmpty())append("WHY THIS SHOWS NO TRADE\n").append(assessment.reasons.joinToString("\n"){"• "+it}).append("\n\n")
      append("Qualification is a screening result, not an automatic order or a guarantee. Check the live price, entry trigger, stop-loss, target, liquidity and risk before placing any trade.")
     }
     themedDialog().setTitle("${assessment.horizon.name} suitability logic").setMessage(message).setPositiveButton("Got it",null).show()
    }
   }
   row.addView(info,LinearLayout.LayoutParams(dp(34),dp(30)))
   box.addView(row)
   if(!assessment.eligible){
    val reason=assessment.reasons.take(2).joinToString(" · ")
    box.addView(txt(reason,9f,muted()).apply{setPadding(0,dp(5),0,0);maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END})
   }
   content.addView(box,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(5)})
  }
  heading("Technical indicators")
  content.addView(indicatorCard,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(14)})
  content.addView(btn("Run 5-year EMA backtest"){runHistoricalBacktest(s)}.apply{layoutParams=LinearLayout.LayoutParams(-1,dp(42)).also{it.topMargin=dp(2);it.bottomMargin=dp(14)}})
  // Saved-stock watchlist removed; market scanning feeds the main tabs.
 }
 private fun patternSignalAgeCandles(setup:PatternTradeSetup):Int? =
  setup.signalAgeCandles.takeIf{it>=0}
 private fun completedCandleAge(signalTimestamp:Long,candles:List<ChartPatternEngine.Candle>):Int{
  if(signalTimestamp<=0L||candles.isEmpty())return -1
  val signalIndex=candles.indexOfFirst{it.timestamp>=signalTimestamp}
  if(signalIndex<0)return -1
  return (candles.lastIndex-signalIndex).coerceAtLeast(0)
 }
 private data class PatternTradeSetup(val symbol:String,val pattern:String,val direction:String,val status:String,val entry:Double?,val stop:Double,val target:Double,val upsidePct:Double?,val riskReward:Double?,val note:String,val qualityScore:Int=0,val neckline:Double=0.0,val ltp:Double?=null,val atr:Double=0.0,val invalidationLevel:Double=0.0,val candleConfirmedStatus:String?=null,val tentativeTarget:Double=0.0,val confirmationVolume:Double=0.0,val confirmationAverageVolume20:Double=0.0,val confirmationRelativeVolume:Double=0.0,val targetLifecycleStatus:String="TENTATIVE",val savedGeometry:String="",val signalTimestamp:Long=0L,val stateTimestamp:Long=signalTimestamp,val signalAgeCandles:Int=-1,val confirmationTimestamp:Long=0L)
 private data class StockInsightsFrame(val timeframe:String,val close:Double,val trend:String,val setups:List<PatternTradeSetup>,val error:String?=null,val asOfTimestamp:Long=0L)
 private data class InsightsVerdict(val bias:String,val action:String,val title:String,val explanation:String,val entryPlan:String,val higherScore:Double,val lowerScore:Double)
 private fun stockInsightsVerdict(frames:List<StockInsightsFrame>):InsightsVerdict{
  val weights=mapOf("Monthly" to 4.0,"Weekly" to 3.0,"Daily" to 3.0,"4 Hour" to 2.0,"2 Hour" to 1.5,"1 Hour" to 1.0,"30 Min" to 0.75)
  fun frameScore(frame:StockInsightsFrame):Double?{
   if(frame.error!=null)return null
   val scores=frame.setups.mapNotNull{setup->
    if(setup.status=="Negated")return@mapNotNull null
    val direction=when(setup.direction){"Bullish"->1.0;"Bearish"->-1.0;else->return@mapNotNull null}
    // Neutral candlesticks and non-directional observations do not vote.
    val statusWeight=when{setup.status=="Breakout"||setup.status=="Breakdown"->1.0;setup.status.startsWith("Ready")->0.55;setup.status=="Detected"->0.30;setup.status=="Pattern detected"->0.20;else->0.15}
    val quality=0.5+setup.qualityScore.coerceIn(0,100)/200.0
    direction*statusWeight*quality
   }
   return if(scores.isEmpty())null else scores.average().coerceIn(-1.0,1.0)
  }
  val byName=frames.associateBy{it.timeframe}
  fun weighted(names:List<String>):Double{
   var total=0.0;var totalWeight=0.0
   names.forEach{name->
    val frame=byName[name]?:return@forEach
    val score=frameScore(frame)?:return@forEach
    val weight=weights[name]?:1.0
    total+=score*weight;totalWeight+=weight
   }
   return if(totalWeight==0.0)0.0 else total/totalWeight
  }
  val higher=weighted(listOf("Monthly","Weekly","Daily"))
  val lower=weighted(listOf("4 Hour","2 Hour","1 Hour","30 Min"))
  val all=weighted(stockInsightsTimeframes)
  val bias=when{all>=0.12->"BULLISH";all<=-0.12->"BEARISH";else->"NEUTRAL"}
  val dailyScore=byName["Daily"]?.let{frameScore(it)}
  val weeklyScore=byName["Weekly"]?.let{frameScore(it)}
  val oneHour=byName["1 Hour"]?.let{frameScore(it)}
  val fourHour=byName["4 Hour"]?.let{frameScore(it)}
  val lowerConfirmedBull=listOf("1 Hour","4 Hour").any{name->byName[name]?.setups?.any{it.direction=="Bullish"&&it.status=="Breakout"}==true}
  val lowerConfirmedBear=listOf("1 Hour","4 Hour").any{name->byName[name]?.setups?.any{it.direction=="Bearish"&&it.status=="Breakdown"}==true}
  val higherNotBearish=(dailyScore==null||dailyScore>=0.0)&&(weeklyScore==null||weeklyScore>=0.0)
  val higherNotBullish=(dailyScore==null||dailyScore<=0.0)&&(weeklyScore==null||weeklyScore<=0.0)
  // A directional bias is descriptive. BUY/SELL requires a completed 1H/4H
  // breakout/breakdown in the same direction; otherwise the action remains WAIT.
  val action=when{
   bias=="BULLISH"&&lowerConfirmedBull&&higherNotBearish->"BUY"
   bias=="BEARISH"&&lowerConfirmedBear&&higherNotBullish->"SELL"
   else->"WAIT"
  }
  val title=when(bias){"BULLISH"->"Bullish market bias";"BEARISH"->"Bearish market bias";else->"Neutral / mixed market bias"}
  val explanation=when{
   bias=="BULLISH"->"Directional patterns across the available timeframes lean bullish. Timeframes without directional patterns and neutral candlesticks are excluded from this assessment."
   bias=="BEARISH"->"Directional patterns across the available timeframes lean bearish. Timeframes without directional patterns and neutral candlesticks are excluded from this assessment."
   else->"The populated directional signals are balanced or too weak to establish a reliable market bias. Neutral observations and empty timeframes are not counted as votes."
  }
  val entryPlan=when{
   action=="BUY"->"TRADE ACTION: BUY setup confirmed by a completed 1H / 4H bullish breakout, with higher-timeframe bias not opposing it. Check the indicative entry zone, invalidation and reward-to-risk before entry."
   action=="SELL"->"TRADE ACTION: SELL setup confirmed by a completed 1H / 4H bearish breakdown, with higher-timeframe bias not opposing it. Check the indicative entry zone, invalidation and reward-to-risk before entry."
   bias=="BEARISH"->"TRADE ACTION: WAIT FOR ENTRY. The broader pattern bias is bearish, but there is no completed 1H / 4H bearish breakdown confirmation yet. Prefer a resistance retest followed by a completed bearish candle; do not short solely because most timeframes are bearish."
   bias=="BULLISH"->"TRADE ACTION: WAIT FOR ENTRY. The broader pattern bias is bullish, but there is no completed 1H / 4H bullish breakout confirmation yet. Prefer a support / breakout retest followed by a completed bullish candle; do not buy solely because most timeframes are bullish."
   else->"TRADE ACTION: WAIT. Signals are mixed or weak. Wait for a clear directional structure and a completed 1H / 4H candle confirmation; define invalidation before considering a trade."
  }
  return InsightsVerdict(bias,action,title,explanation,entryPlan,higher,lower)
 }
 private data class AtrSwingPoint(val index:Int,val price:Double,val isHigh:Boolean,val atr:Double)
 private fun atrBasedPatternSwings(rows:List<org.json.JSONArray>,lookback:Int=80):List<AtrSwingPoint>{
  data class Bar(val high:Double,val low:Double,val close:Double)
  val bars=rows.mapNotNull{r->
   val h=r.optDouble(2);val l=r.optDouble(3);val c=r.optDouble(4)
   if(h.isFinite()&&l.isFinite()&&c.isFinite()&&h>0&&l>0&&c>0&&h>=l)Bar(h,l,c)else null
  }
  if(bars.size<20)return emptyList()
  val trueRanges=bars.indices.map{i->
   val b=bars[i]
   if(i==0)b.high-b.low else maxOf(b.high-b.low,kotlin.math.abs(b.high-bars[i-1].close),kotlin.math.abs(b.low-bars[i-1].close))
  }
  val atr=DoubleArray(bars.size){i->
   val from=(i-13).coerceAtLeast(0)
   trueRanges.subList(from,i+1).average()
  }
  // Confirm a pivot only after a close reverses by at least one ATR (or 0.40%).
  // The active leg's extreme is deliberately not returned, preventing repainting.
  val pivots=mutableListOf<AtrSwingPoint>()
  var direction=0 // 1 = rising leg, -1 = falling leg, 0 = not established
  var highIndex=0;var highPrice=bars[0].high
  var lowIndex=0;var lowPrice=bars[0].low
  for(i in 1 until bars.size){
   val b=bars[i]
   if(direction==0){
    if(b.high>highPrice){highPrice=b.high;highIndex=i}
    if(b.low<lowPrice){lowPrice=b.low;lowIndex=i}
    val down=highPrice-b.close
    val up=b.close-lowPrice
    val downThreshold=maxOf(atr[highIndex]*1.0,highPrice*0.004)
    val upThreshold=maxOf(atr[lowIndex]*1.0,lowPrice*0.004)
    if(down>=downThreshold&&down>=up){
     pivots.add(AtrSwingPoint(highIndex,highPrice,true,atr[highIndex]))
     direction=-1;lowIndex=i;lowPrice=b.low
    }else if(up>=upThreshold){
     pivots.add(AtrSwingPoint(lowIndex,lowPrice,false,atr[lowIndex]))
     direction=1;highIndex=i;highPrice=b.high
    }
   }else if(direction==1){
    if(b.high>highPrice){highPrice=b.high;highIndex=i}
    val reversal=highPrice-b.close
    if(reversal>=maxOf(atr[highIndex]*1.0,highPrice*0.004)){
     pivots.add(AtrSwingPoint(highIndex,highPrice,true,atr[highIndex]))
     direction=-1;lowIndex=i;lowPrice=b.low
    }
   }else{
    if(b.low<lowPrice){lowPrice=b.low;lowIndex=i}
    val reversal=b.close-lowPrice
    if(reversal>=maxOf(atr[lowIndex]*1.0,lowPrice*0.004)){
     pivots.add(AtrSwingPoint(lowIndex,lowPrice,false,atr[lowIndex]))
     direction=1;highIndex=i;highPrice=b.high
    }
   }
  }
  val minIndex=(bars.size-lookback).coerceAtLeast(0)
  return pivots.filter{it.index>=minIndex}.takeLast(12)
 }
 private companion object PatternRules {
  const val MIN_PATTERN_RR=2.0
  const val PATTERN_ENTRY_BUFFER=0.001
  const val NEAR_TRIGGER_DISTANCE_PCT=2.0
  const val DOUBLE_TOP_BOTTOM_TOLERANCE=0.03
  const val SHOULDER_TOLERANCE=0.05
  const val HEAD_PROMINENCE=0.01
  const val ESTIMATED_ROUND_TRIP_FRICTION=0.002
 }
 private fun patternNetRiskReward(entry:Double,stop:Double,target:Double,bullish:Boolean):Double?{
  if(!entry.isFinite()||!stop.isFinite()||!target.isFinite()||entry<=0||stop<=0||target<=0)return null
  val rawRisk=if(bullish)entry-stop else stop-entry
  val rawReward=if(bullish)target-entry else entry-target
  if(rawRisk<=0||rawReward<=0)return null
  val friction=entry*ESTIMATED_ROUND_TRIP_FRICTION
  val netReward=rawReward-friction
  val effectiveRisk=rawRisk+friction
  if(netReward<=0||effectiveRisk<=0)return null
  return netReward/effectiveRisk
 }
 private fun patternQualityScore(rows:List<org.json.JSONArray>,pattern:String,confirmIndex:Int,neckline:Double):Int{
  val bars=rows.mapNotNull{r->
   val h=r.optDouble(2);val l=r.optDouble(3);val c=r.optDouble(4);val v=r.optDouble(5)
   if(h>0&&l>0&&c>0&&h.isFinite()&&l.isFinite()&&c.isFinite())listOf(h,l,c,v.coerceAtLeast(0.0))else null
  }
  if(bars.size<35||confirmIndex !in bars.indices)return 35
  val highs=bars.map{it[0]};val lows=bars.map{it[1]};val closes=bars.map{it[2]}
  val start=(bars.size-80).coerceAtLeast(0)
  val swings=atrBasedPatternSwings(rows,80)
  val peaks=swings.filter{it.isHigh&&it.index>=start}.map{it.index}
  val troughs=swings.filter{!it.isHigh&&it.index>=start}.map{it.index}
  var score=45
  when(pattern){
   "Possible double top"->if(peaks.size>=2){
    val a=peaks[peaks.size-2];val b=peaks.last()
    val similarity=kotlin.math.abs(highs[a]-highs[b])/maxOf(highs[a],highs[b])
    score+=((1.0-similarity/0.04).coerceIn(0.0,1.0)*20).toInt()
    if(b-a in 8..40)score+=10
   }
   "Possible double bottom"->if(troughs.size>=2){
    val a=troughs[troughs.size-2];val b=troughs.last()
    val similarity=kotlin.math.abs(lows[a]-lows[b])/maxOf(lows[a],lows[b])
    score+=((1.0-similarity/0.04).coerceIn(0.0,1.0)*20).toInt()
    if(b-a in 8..40)score+=10
   }
   "Possible head and shoulders"->if(peaks.size>=3){
    val a=peaks[peaks.size-3];val b=peaks[peaks.size-2];val d=peaks.last()
    val shoulderDiff=kotlin.math.abs(highs[a]-highs[d])/maxOf(highs[a],highs[d])
    score+=((1.0-shoulderDiff/0.06).coerceIn(0.0,1.0)*20).toInt()
    if(highs[b]>highs[a]*1.02&&highs[b]>highs[d]*1.02)score+=10
    if(b-a>=3&&d-b>=3)score+=5
   }
   "Possible inverse head and shoulders"->if(troughs.size>=3){
    val a=troughs[troughs.size-3];val b=troughs[troughs.size-2];val d=troughs.last()
    val shoulderDiff=kotlin.math.abs(lows[a]-lows[d])/maxOf(lows[a],lows[d])
    score+=((1.0-shoulderDiff/0.06).coerceIn(0.0,1.0)*20).toInt()
    if(lows[b]<lows[a]*0.98&&lows[b]<lows[d]*0.98)score+=10
    if(b-a>=3&&d-b>=3)score+=5
   }
   else->score+=5
  }
  val breakoutDistance=kotlin.math.abs(closes[confirmIndex]-neckline)/neckline
  score+=(breakoutDistance/0.02).coerceIn(0.0,1.0).times(10).toInt()
  val currentVolume=bars[confirmIndex][3]
  val priorVolumes=bars.subList((confirmIndex-20).coerceAtLeast(0),confirmIndex).map{it[3]}.filter{it>0}
  if(currentVolume>0&&priorVolumes.isNotEmpty()){
   val average=priorVolumes.average()
   if(average>0&&currentVolume/average>=1.5)score+=5
  }
  val age=bars.lastIndex-confirmIndex
  score+=when{age<=2->10;age<=5->6;age<=10->3;else->0}
  return score.coerceIn(35,95)
 }
 private fun evaluatePatternSetup(symbol:String,rows:List<org.json.JSONArray>,pattern:String,livePrice:Double):PatternTradeSetup?{
  val bars=rows.mapNotNull{r->val o=r.optDouble(1);val h=r.optDouble(2);val l=r.optDouble(3);val c=r.optDouble(4);if(listOf(o,h,l,c).all{it.isFinite()&&it>0})listOf(o,h,l,c)else null}
  if(bars.size<35)return null
  val highs=bars.map{it[1]};val lows=bars.map{it[2]};val closes=bars.map{it[3]};val n=bars.size;val start=(n-80).coerceAtLeast(0)
  val swings=atrBasedPatternSwings(rows,80)
  val peaks=swings.filter{it.isHigh&&it.index>=start}.map{it.index}
  val troughs=swings.filter{!it.isHigh&&it.index>=start}.map{it.index}
  var neckline=0.0;var invalidation=0.0;var height=0.0;var bullish=true;var formationEnd=0
  when(pattern){
   "Possible double bottom"->{if(troughs.size<2)return null;val a=troughs[troughs.size-2];val b=troughs.last();if(b-a<5||kotlin.math.abs(lows[a]-lows[b])/maxOf(lows[a],lows[b])>DOUBLE_TOP_BOTTOM_TOLERANCE)return null;neckline=(a+1 until b).maxOfOrNull{highs[it]}?:return null;invalidation=minOf(lows[a],lows[b]);height=neckline-invalidation;formationEnd=b}
   "Possible double top"->{if(peaks.size<2)return null;val a=peaks[peaks.size-2];val b=peaks.last();if(b-a<5||kotlin.math.abs(highs[a]-highs[b])/maxOf(highs[a],highs[b])>DOUBLE_TOP_BOTTOM_TOLERANCE)return null;neckline=(a+1 until b).minOfOrNull{lows[it]}?:return null;invalidation=maxOf(highs[a],highs[b]);height=invalidation-neckline;bullish=false;formationEnd=b}
   "Possible inverse head and shoulders"->{if(troughs.size<3)return null;val a=troughs[troughs.size-3];val b=troughs[troughs.size-2];val d=troughs.last();if(!(lows[b]<lows[a]&&lows[b]<lows[d]))return null;val x=(a+1 until b).maxOfOrNull{highs[it]}?:return null;val y=(b+1 until d).maxOfOrNull{highs[it]}?:return null;neckline=(x+y)/2;invalidation=lows[b];height=neckline-invalidation;formationEnd=d}
   "Possible head and shoulders"->{if(peaks.size<3)return null;val a=peaks[peaks.size-3];val b=peaks[peaks.size-2];val d=peaks.last();if(!(highs[b]>highs[a]&&highs[b]>highs[d]))return null;val x=(a+1 until b).minOfOrNull{lows[it]}?:return null;val y=(b+1 until d).minOfOrNull{lows[it]}?:return null;neckline=(x+y)/2;invalidation=highs[b];height=invalidation-neckline;bullish=false;formationEnd=d}
   "Ascending triangle","Descending triangle","Symmetrical triangle","Consolidation range"->{
    val recentPeaks=peaks.takeLast(5);val recentTroughs=troughs.takeLast(5)
    if(recentPeaks.size<2||recentTroughs.size<2)return null
    val rangeStart=minOf(recentPeaks.first(),recentTroughs.first())
    val rangeEnd=maxOf(recentPeaks.last(),recentTroughs.last())
    if(rangeEnd-rangeStart<8)return null
    val resistance=recentPeaks.map{highs[it]}.average()
    val support=recentTroughs.map{lows[it]}.average()
    val firstPeak=recentPeaks.first();val lastPeak=recentPeaks.last()
    val firstTrough=recentTroughs.first();val lastTrough=recentTroughs.last()
    val upperSlope=(highs[lastPeak]-highs[firstPeak])/maxOf(1,lastPeak-firstPeak)
    val lowerSlope=(lows[lastTrough]-lows[firstTrough])/maxOf(1,lastTrough-firstTrough)
    val rangeHeight=(highs.subList(rangeStart,rangeEnd+1).maxOrNull()?:resistance)-(lows.subList(rangeStart,rangeEnd+1).minOrNull()?:support)
    when(pattern){
     "Ascending triangle"->{if(kotlin.math.abs(upperSlope)/resistance>0.0015||lowerSlope<=0)return null;neckline=resistance;invalidation=lows[recentTroughs.last()];height=rangeHeight;bullish=true}
     "Descending triangle"->{if(kotlin.math.abs(lowerSlope)/support>0.0015||upperSlope>=0)return null;neckline=support;invalidation=highs[recentPeaks.last()];height=rangeHeight;bullish=false}
     "Symmetrical triangle"->{if(upperSlope>=0||lowerSlope<=0)return null;val projectedUpper=highs[lastPeak]+upperSlope*(n-1-lastPeak);val projectedLower=lows[lastTrough]+lowerSlope*(n-1-lastTrough);if(projectedUpper<=projectedLower)return null;val latestClose=closes.last();bullish=latestClose>=(projectedUpper+projectedLower)/2;neckline=if(bullish)projectedUpper else projectedLower;invalidation=if(bullish)lows[recentTroughs.last()] else highs[recentPeaks.last()];height=rangeHeight}
     else->{neckline=if(closes.last()>=closes[rangeStart])resistance else support;bullish=closes.last()>=closes[rangeStart];invalidation=if(bullish)support else resistance;height=rangeHeight}
    }
    formationEnd=rangeEnd
   }
   else->return null
  }
  if(height<=0||neckline<=0||formationEnd>=n-1)return null
  val confirm=(formationEnd+1 until n).firstOrNull{i->if(bullish)closes[i]>neckline&&closes[i-1]<=neckline else closes[i]<neckline&&closes[i-1]>=neckline}?:return null
  // ATR-aware buffer beyond structural invalidation; ATR uses completed candles through confirmation.
  val atrStart=(confirm-13).coerceAtLeast(1)
  val trueRanges=(atrStart..confirm).map{i->
   maxOf(highs[i]-lows[i],kotlin.math.abs(highs[i]-closes[i-1]),kotlin.math.abs(lows[i]-closes[i-1]))
  }.filter{it.isFinite()&&it>0}
  if(trueRanges.isEmpty())return null
  val atr=trueRanges.average()
  val stopBuffer=maxOf(invalidation*0.003,atr*0.25)
  val stop=if(bullish)invalidation-stopBuffer else invalidation+stopBuffer
  val target=if(bullish)neckline+height else neckline-height
  if(!stop.isFinite()||!target.isFinite()||stop<=0||target<=0)return null
  // Use a fresh Upstox LTP for the proposed entry; historical next-candle opens are never actionable.
  val rawEntry=livePrice.takeIf{it.isFinite()&&it>0}
  val gapRejected=rawEntry!=null&&kotlin.math.abs(rawEntry-neckline)/neckline>0.005
  val validEntry=rawEntry?.takeIf{entry->
   entry.isFinite()&&entry>0&&!gapRejected&&if(bullish)entry>neckline&&entry>stop&&entry<target else entry<neckline&&entry<stop&&entry>target
  }
  val upside=validEntry?.let{if(bullish)(target-it)/it*100 else (it-target)/it*100}
  val risk=validEntry?.let{if(bullish)(it-stop)/it*100 else (stop-it)/it*100}
  val rr=validEntry?.let{patternNetRiskReward(it,stop,target,bullish)}
  val targetHit=PatternTargetLifecycle.firstHit(
   bars.mapIndexed{index,bar->PatternTargetLifecycle.Bar(index.toLong()+1L,bar[1],bar[2])},
   target,bullish,confirm
  )
  val status=when{
   targetHit!=null->"TARGET ACHIEVED"
   gapRejected->"CONFIRMED · EXTENDED"
   rawEntry==null->"CONFIRMED · LIVE QUOTE UNAVAILABLE"
   validEntry==null->"CONFIRMED · ENTRY INVALID"
   rr==null->"CONFIRMED · LEVELS NOT VALID"
   rr>=MIN_PATTERN_RR->"CONFIRMED · FRESH ENTRY"
   else->"CONFIRMED · LOW REWARD"
  }
  val confirmationLabel=if(bullish)"upside breakout" else "downside breakdown"
  val targetFormula=if(bullish)"neckline + pattern height" else "neckline - pattern height"
  val stopFormula="invalidation ± max(0.30% of invalidation, 0.25 × ATR(14))"
  val note=when{
   targetHit!=null->"Measured-move target was already traded through after confirmation. First target-hit candle index: "+targetHit.index+". Do not treat this historical setup as a fresh entry."
   gapRejected->"Historical breakout confirmed. Current price is extended from the neckline; wait for a pullback."
   rawEntry==null->"Historical breakout confirmed. Live quote unavailable; entry eligibility will be checked when a quote arrives."
   validEntry==null->"Historical breakout confirmed, but current price does not satisfy fresh-entry levels."
   rr==null->"Historical breakout confirmed, but risk/reward could not be validated for a fresh entry."
   else->"Entry = latest Upstox live quote after completed "+confirmationLabel+" close. Target = "+targetFormula+". Stop = "+stopFormula+". ATR buffer is 0.25 ATR or 0.30%, whichever is larger. Eligibility uses net R:R after a 0.20% estimated round-trip friction allowance; actual charges and slippage may differ."
  }
  return PatternTradeSetup(symbol,pattern,if(bullish)"Bullish"else"Bearish",status,validEntry,stop,target,upside,rr,note,patternQualityScore(rows,pattern,confirm,neckline),neckline,rawEntry)
 }
 private fun patternStructureLevels(rows:List<org.json.JSONArray>,pattern:String):String{
  val bars=rows.mapNotNull{r->val h=r.optDouble(2);val l=r.optDouble(3);val close=r.optDouble(4);if(h>0&&l>0&&close>0)listOf(h,l,close)else null}
  if(bars.size<35)return "Levels unavailable · insufficient completed candles"
  val highs=bars.map{it[0]};val lows=bars.map{it[1]};val n=bars.size;val start=(n-80).coerceAtLeast(0)
  val swings=atrBasedPatternSwings(rows,80)
  val peaks=swings.filter{it.isHigh&&it.index>=start}.map{it.index}
  val troughs=swings.filter{!it.isHigh&&it.index>=start}.map{it.index}
  var neckline=0.0;var invalidation=0.0;var height=0.0;var bullish=true
  when(pattern){
   "Possible double bottom"->{if(troughs.size<2)return "Levels unavailable";val a=troughs[troughs.size-2];val b=troughs.last();neckline=(a+1 until b).maxOfOrNull{highs[it]}?:return "Levels unavailable";invalidation=minOf(lows[a],lows[b]);height=neckline-invalidation}
   "Possible double top"->{if(peaks.size<2)return "Levels unavailable";val a=peaks[peaks.size-2];val b=peaks.last();neckline=(a+1 until b).minOfOrNull{lows[it]}?:return "Levels unavailable";invalidation=maxOf(highs[a],highs[b]);height=invalidation-neckline;bullish=false}
   "Possible inverse head and shoulders"->{if(troughs.size<3)return "Levels unavailable";val a=troughs[troughs.size-3];val b=troughs[troughs.size-2];val d=troughs.last();val x=(a+1 until b).maxOfOrNull{highs[it]}?:return "Levels unavailable";val y=(b+1 until d).maxOfOrNull{highs[it]}?:return "Levels unavailable";neckline=(x+y)/2;invalidation=lows[b];height=neckline-invalidation}
   "Possible head and shoulders"->{if(peaks.size<3)return "Levels unavailable";val a=peaks[peaks.size-3];val b=peaks[peaks.size-2];val d=peaks.last();val x=(a+1 until b).minOfOrNull{lows[it]}?:return "Levels unavailable";val y=(b+1 until d).minOfOrNull{lows[it]}?:return "Levels unavailable";neckline=(x+y)/2;invalidation=highs[b];height=invalidation-neckline;bullish=false}
   else->{
    val rangeHigh=highs.takeLast(60).maxOrNull()?:return "Levels unavailable"
    val rangeLow=lows.takeLast(60).minOrNull()?:return "Levels unavailable"
    return "Range "+money(rangeLow)+"–"+money(rangeHigh)+" · invalid below "+money(rangeLow)+" / above "+money(rangeHigh)
   }
  }
  if(neckline<=0||invalidation<=0||height<=0)return "Levels unavailable"
  val target=if(bullish)neckline+height else neckline-height
  val invalidBuffer=maxOf(invalidation*0.003,((highs.last()-lows.last())*0.25))
  val invalid=if(bullish)invalidation-invalidBuffer else invalidation+invalidBuffer
  return "Neckline "+money(neckline)+" · measured target "+money(target)+" · invalidation "+money(invalid)
 }
 private fun patternCandidatePlan(rows:List<org.json.JSONArray>,pattern:String,livePrice:Double):String{
  if(!livePrice.isFinite()||livePrice<=0)return ""
  val name=pattern.lowercase(Locale.US)
  // Assign a direction only where the formation has an unambiguous directional trigger.
  // Symmetrical triangles and generic consolidations remain neutral until a boundary breaks.
  val bullish=when{
   name.contains("double bottom")||name.contains("inverse head")||name.contains("ascending triangle")->true
   name.contains("double top")||name.contains("head and shoulders")||name.contains("descending triangle")->false
   else->return ""
  }
  val raw=patternStructureLevels(rows,pattern)
  val values=Regex("₹([0-9,]+(?:\\.[0-9]+)?)").findAll(raw).mapNotNull{it.groupValues.getOrNull(1)?.replace(",","")?.toDoubleOrNull()}.toList()
  if(values.size<2)return ""
  val trigger:Double
  val target:Double
  val stop:Double
  if(raw.startsWith("Range ")&&values.size>=2){
   val low=values[0];val high=values[1];val height=high-low
   if(low<=0||high<=low||height<=0)return ""
   trigger=if(bullish)high else low
   target=if(bullish)high+height else low-height
   val buffer=maxOf(trigger*0.003,height*0.02)
   stop=if(bullish)low-buffer else high+buffer
  }else{
   if(values.size<3)return ""
   trigger=values[0];target=values[1];stop=values[2]
  }
  if(trigger<=0||target<=0||stop<=0)return ""
  // Discard a formation once price has already violated its structural invalidation.
  if(if(bullish)livePrice<=stop else livePrice>=stop)return ""
  val distance=if(bullish)(trigger-livePrice)/trigger*100.0 else (livePrice-trigger)/trigger*100.0
  // Only pre-breakout candidates belong here; already-crossed levels go through confirmation.
  if(distance<0.0||distance>NEAR_TRIGGER_DISTANCE_PCT)return ""
  val entry=if(bullish)trigger*(1.0+PATTERN_ENTRY_BUFFER) else trigger*(1.0-PATTERN_ENTRY_BUFFER)
  val rr=patternNetRiskReward(entry,stop,target,bullish)?:return ""
  if(rr<MIN_PATTERN_RR)return ""
  val move=if(bullish)(target-entry)/entry*100.0 else (entry-target)/entry*100.0
  if(move<=0||!move.isFinite())return ""
  val entryRule=if(bullish)"ENTRY ABOVE" else "ENTRY BELOW"
  val direction=if(bullish)"BULLISH BREAKOUT" else "BEARISH BREAKDOWN"
  val proximity="NEAR TRIGGER · "+String.format(Locale.US,"%.2f%%",distance)+" away"
  return direction+" · LTP "+money(livePrice)+" · "+entryRule+" "+money(entry)+" · TARGET "+money(target)+" · INVALIDATION "+money(stop)+" · POTENTIAL MOVE "+String.format(Locale.US,"%.2f%%",move)+" · R:R "+String.format(Locale.US,"%.2f",rr)+":1 · "+proximity
 }
 private fun detectChartPatterns(rows:List<org.json.JSONArray>):List<Pair<String,String>>{
  if(rows.size<35)return listOf("Insufficient history" to "At least 35 completed candles are needed for reliable pattern checks.")
  val bars=rows.mapNotNull{r->val o=r.optDouble(1);val h=r.optDouble(2);val l=r.optDouble(3);val c=r.optDouble(4);if(listOf(o,h,l,c).all{it.isFinite()&&it>0})listOf(o,h,l,c) else null}
  if(bars.size<35)return listOf("Insufficient history" to "Not enough valid OHLC candles.")
  val highs=bars.map{it[1]};val lows=bars.map{it[2]};val closes=bars.map{it[3]}
  val n=bars.size;val recentStart=(n-60).coerceAtLeast(0);val recentHighs=highs.subList(recentStart,n);val recentLows=lows.subList(recentStart,n)
  val patterns=mutableListOf<Pair<String,String>>()
  fun near(a:Double,b:Double,tol:Double=0.025)=kotlin.math.abs(a-b)/maxOf(a,b)>0.0&&kotlin.math.abs(a-b)/maxOf(a,b)<=tol
  val swings=atrBasedPatternSwings(rows,80)
  val peaks=swings.filter{it.isHigh&&it.index>=recentStart}.map{it.index}
  val troughs=swings.filter{!it.isHigh&&it.index>=recentStart}.map{it.index}
  if(peaks.size>=2){val a=peaks[peaks.size-2];val b=peaks.last();if(b-a>=5&&near(highs[a],highs[b],DOUBLE_TOP_BOTTOM_TOLERANCE))patterns.add("Possible double top" to "Two swing highs are within 3%; neckline break is not yet confirmed.")}
  if(troughs.size>=2){val a=troughs[troughs.size-2];val b=troughs.last();if(b-a>=5&&near(lows[a],lows[b],DOUBLE_TOP_BOTTOM_TOLERANCE))patterns.add("Possible double bottom" to "Two swing lows are within 3%; neckline breakout is not yet confirmed.")}
  if(peaks.size>=3){val a=peaks[peaks.size-3];val b=peaks[peaks.size-2];val c=peaks.last();if(b-a>=3&&c-b>=3&&highs[b]>highs[a]*(1.0+HEAD_PROMINENCE)&&highs[b]>highs[c]*(1.0+HEAD_PROMINENCE)&&near(highs[a],highs[c],SHOULDER_TOLERANCE))patterns.add("Possible head and shoulders" to "Three swing highs detected; neckline confirmation is still required.")}
  if(troughs.size>=3){val a=troughs[troughs.size-3];val b=troughs[troughs.size-2];val c=troughs.last();if(b-a>=3&&c-b>=3&&lows[b]<lows[a]*(1.0-HEAD_PROMINENCE)&&lows[b]<lows[c]*(1.0-HEAD_PROMINENCE)&&near(lows[a],lows[c],SHOULDER_TOLERANCE))patterns.add("Possible inverse head and shoulders" to "Three swing lows detected; neckline confirmation is still required.")}
  val recentPeakPoints=peaks.takeLast(5)
  val recentTroughPoints=troughs.takeLast(5)
  val highSlope=if(recentPeakPoints.size>=2){val a=recentPeakPoints.first();val b=recentPeakPoints.last();(highs[b]-highs[a])/highs[a]}else 0.0
  val lowSlope=if(recentTroughPoints.size>=2){val a=recentTroughPoints.first();val b=recentTroughPoints.last();(lows[b]-lows[a])/lows[a]}else 0.0
  if(recentPeakPoints.size>=2&&recentTroughPoints.size>=2&&highSlope< -0.025&&lowSlope>0.025)patterns.add("Symmetrical triangle" to "ATR-confirmed swing highs are descending while swing lows are rising.")
  else if(recentPeakPoints.size>=2&&recentTroughPoints.size>=2&&kotlin.math.abs(highSlope)<0.02&&lowSlope>0.04)patterns.add("Ascending triangle" to "ATR-confirmed resistance swings are relatively flat while swing lows rise.")
  else if(recentPeakPoints.size>=2&&recentTroughPoints.size>=2&&kotlin.math.abs(lowSlope)<0.02&&highSlope< -0.04)patterns.add("Descending triangle" to "ATR-confirmed support swings are relatively flat while swing highs fall.")
  val first=closes[recentStart];val last=closes.last()
  val range=(recentHighs.maxOrNull()?:last)-(recentLows.minOrNull()?:last)
  if(range>0&&kotlin.math.abs(last-first)/first<0.035&&patterns.isEmpty())patterns.add("Consolidation range" to "Price is moving sideways; no confirmed directional breakout.")
  if(patterns.isEmpty())patterns.add("No clear pattern" to "No high-confidence textbook structure detected in the latest completed candles.")
  return patterns.distinctBy{it.first}
 }
 private fun fetchDevelopingPatternRows(token:String,instrumentKey:String,timeframe:String,now:java.time.OffsetDateTime):List<org.json.JSONArray>{
  val encoded=java.net.URLEncoder.encode(instrumentKey,"UTF-8")
  fun fetch(url:String):List<org.json.JSONArray>{
   val request=Request.Builder().url(url).header("Accept","application/json").header("Authorization","Bearer "+token).build()
   val rows=fetchPatternCandlesWithRetry(request)
   return (0 until rows.length()).mapNotNull{rows.optJSONArray(it)}
  }
  if(timeframe=="Weekly"||timeframe=="Monthly"||timeframe=="Daily"){
   val today=now.toLocalDate()
   val periodStart=when(timeframe){
    "Weekly"->today.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY))
    "Monthly"->today.withDayOfMonth(1)
    else->today
   }
   val intradayToday=fetch("https://api.upstox.com/v3/historical-candle/intraday/"+encoded+"/minutes/1")
   val source=if(timeframe=="Daily") intradayToday else {
    val historical=fetch("https://api.upstox.com/v3/historical-candle/"+encoded+"/days/1/"+today+"/"+periodStart)
    historical.filter{row->runCatching{java.time.LocalDate.parse(row.optString(0).take(10))}.getOrNull()?.isBefore(today)==true}+intradayToday
   }
   val relevant=source.filter{row->
    val date=runCatching{java.time.LocalDate.parse(row.optString(0).take(10))}.getOrNull()
    date!=null && if(timeframe=="Daily") date==today else !date.isBefore(periodStart) && !date.isAfter(today)
   }
   if(relevant.isEmpty())return emptyList()
   val first=relevant.minByOrNull{it.optString(0)}?:return emptyList()
   val last=relevant.maxByOrNull{it.optString(0)}?:return emptyList()
   val stamp=if(timeframe=="Daily")today.toString() else periodStart.toString()
   return listOf(org.json.JSONArray().put(stamp).put(first.optDouble(1,Double.NaN))
    .put(relevant.maxOf{it.optDouble(2,Double.NaN)}).put(relevant.minOf{it.optDouble(3,Double.NaN)})
    .put(last.optDouble(4,Double.NaN)).put(relevant.sumOf{it.optDouble(5,0.0)}).put(0))
  }
  val unit=if(timeframe=="30 Min")"minutes" else "hours"
  val interval=when(timeframe){"30 Min"->30;"2 Hour"->2;"4 Hour"->4;else->1}
  return fetch("https://api.upstox.com/v3/historical-candle/intraday/"+encoded+"/"+unit+"/"+interval)
 }
 private val upstoxPatternRequestLock=Any()
 @Volatile private var upstoxPatternNextRequestAt=0L
 @Volatile private var upstoxPatternCooldownUntil=0L
 private fun parseUpstoxRetryAfter(value:String?):Long?{
  if(value.isNullOrBlank())return null
  value.trim().toLongOrNull()?.let{return it.coerceAtLeast(1L)*1000L}
  return runCatching{
   val instant=java.time.ZonedDateTime.parse(value,java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant()
   (instant.toEpochMilli()-System.currentTimeMillis()).coerceAtLeast(1000L)
  }.getOrNull()
 }
 private fun fetchPatternCandlesWithRetry(request:Request):org.json.JSONArray=synchronized(upstoxPatternRequestLock){
  var lastError:Exception?=null
  var retryDelayMs=1000L
  var retryAfterMs:Long?=null
  var attempt=0
  while(attempt<4){
   val now=System.currentTimeMillis()
   val waitUntil=maxOf(upstoxPatternCooldownUntil,upstoxPatternNextRequestAt)
   if(waitUntil>now)Thread.sleep(waitUntil-now)
   upstoxPatternNextRequestAt=System.currentTimeMillis()+350L
   try{
    http.newCall(request).execute().use{response->
     val body=response.body?.string().orEmpty()
     if(response.isSuccessful){
      return@synchronized JSONObject(body).optJSONObject("data")?.optJSONArray("candles")
       ?:throw IllegalStateException("NO_DATA: Upstox returned no candle array")
     }
     if(response.code==429||response.code>=500){
      retryAfterMs=parseUpstoxRetryAfter(response.header("Retry-After"))
      if(response.code==429&&retryAfterMs!=null)upstoxPatternCooldownUntil=System.currentTimeMillis()+retryAfterMs!!
      throw IOException("RETRYABLE_HTTP_"+response.code+(retryAfterMs?.let{" Retry-After "+kotlin.math.ceil(it/1000.0).toLong()}?: ""))
     }
     throw IllegalStateException("HTTP "+response.code+" · "+body.take(180))
    }
   }catch(e:IOException){
    lastError=e
    attempt++
    if(attempt>=4)break
    val message=e.message.orEmpty()
    val isDns=message.contains("Unable to resolve host",true)||message.contains("UnknownHostException",true)
    val serverWait=retryAfterMs
    val delay=when{
     serverWait!=null->serverWait
     isDns->(10000L shl (attempt-1)).coerceAtMost(60000L)
     else->retryDelayMs.also{retryDelayMs=(retryDelayMs*2).coerceAtMost(15000L)}
    }
    if(isDns)attempt=3
    if(message.contains("RETRYABLE_HTTP_429"))upstoxPatternCooldownUntil=maxOf(upstoxPatternCooldownUntil,System.currentTimeMillis()+delay)
    Thread.sleep(delay)
   }
  }
  throw IOException("Upstox request failed after "+(attempt+1)+" attempts: "+(lastError?.message?:"network error"),lastError)
 }

 private fun refreshDevelopingPatternSetups(token:String, provisionalSetups:List<PatternTradeSetup>, instrumentBySymbol:Map<String,String>):Map<String,PatternTradeSetup?> {
  val refreshed=linkedMapOf<String,PatternTradeSetup?>()
  val (unit,interval)=timeframeSpec(patternTimeframe)
  val today=LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"))
  val from=PatternTimeframeRules.lookbackStart(patternTimeframe,today).toString()
  val now=java.time.OffsetDateTime.now(java.time.ZoneId.of("Asia/Kolkata"))
  provisionalSetups.forEach { setup ->
   val key=setup.symbol.uppercase(Locale.US)+"|"+setup.pattern.lowercase(Locale.US)+"|"+setup.direction.lowercase(Locale.US)
   val instrument=instrumentBySymbol[setup.symbol.uppercase(Locale.US)]
   if(instrument.isNullOrBlank()){refreshed[key]=setup;return@forEach}
   try {
    val url="https://api.upstox.com/v3/historical-candle/"+java.net.URLEncoder.encode(instrument,"UTF-8")+"/"+unit+"/"+interval+"/"+today+"/"+from
    val request=Request.Builder().url(url).header("Accept","application/json").header("Authorization","Bearer "+token).build()
    val response=fetchPatternCandlesWithRetry(request)
    val historicalRows=(0 until response.length()).mapNotNull{response.optJSONArray(it)}
    val intradayRows=if(patternTimeframe in listOf("30 Min","1 Hour","2 Hour","4 Hour")){
     val intradayUrl="https://api.upstox.com/v3/historical-candle/intraday/"+
      java.net.URLEncoder.encode(instrument,"UTF-8")+"/"+unit+"/"+interval
     val intradayRequest=Request.Builder().url(intradayUrl).header("Accept","application/json")
      .header("Authorization","Bearer "+token).build()
     val intradayResponse=fetchPatternCandlesWithRetry(intradayRequest)
     (0 until intradayResponse.length()).mapNotNull{intradayResponse.optJSONArray(it)}
    }else emptyList()
    val developingRows=fetchDevelopingPatternRows(token,instrument,patternTimeframe,now)
    val (completedRows,openRows)=PatternScanAdapter.splitCompletedAndDevelopingRows(
     historicalRows,intradayRows+developingRows,patternTimeframe,now
    )
    val completed=PatternScanAdapter.parseCompletedRows(completedRows,System.currentTimeMillis())
    fun samePattern(result:PatternScanAdapter.StockDetection):Boolean {
     val d=result.detection
     val name=d.pattern.name.lowercase(Locale.US).split('_').joinToString(" "){it.replaceFirstChar{c->c.uppercase()}}
     val direction=when(d.direction){ChartPatternEngine.Direction.BULLISH->"Bullish";ChartPatternEngine.Direction.BEARISH->"Bearish";ChartPatternEngine.Direction.NEUTRAL->if(d.upperDistanceAtr<=d.lowerDistanceAtr)"Bullish" else "Bearish"}
     return name.equals(setup.pattern,true)&&direction.equals(setup.direction,true)
    }
    val isProvisional=setup.status=="DEVELOPING · PROVISIONAL"
    val developing=PatternScanAdapter.detectDeveloping(
     setup.symbol,patternTimeframe,completed,openRows,now,0.0
    ).firstOrNull(::samePattern)
    val confirmed=PatternScanAdapter.detect(setup.symbol,patternTimeframe,completed,0.0).firstOrNull(::samePattern)
    val lifecycleDetection=restorePatternGeometry(setup,completed.candles,patternTimeframe)?:confirmed?.detection
    val lifecycleEvents=if(lifecycleDetection!=null&&completed.candles.isNotEmpty()){
      recordPatternLifecycleHistory(patternUniverse,
      patternTimeframe,setup.symbol,lifecycleDetection,completed.candles,setup.tentativeTarget)
    }else emptyList()
    // Apply durable target-hit events to the cached setup as well as recording
    // them, so a rediscovered confirmed pattern cannot remain active after target.
    val lifecycleTargetAchieved=lifecycleEvents.any{
     it.type==PatternEventLedger.EventType.TARGET_ACHIEVED
    }
    if(developing!=null) {
     val activeDetection=developing.detection
     val developingBatch=PatternScanAdapter.parseDevelopingRows(completed,openRows,patternTimeframe,now)
     developingBatch?.candles?.lastOrNull()?.let{activeBar->
      val lifecycleGeometry=restorePatternGeometry(setup,developingBatch.candles,patternTimeframe)?:activeDetection
      recordPatternDevelopingLifecycleSnapshot(patternUniverse,patternTimeframe,setup.symbol,lifecycleGeometry,
       activeBar,developingBatch.candles.lastIndex,setup.tentativeTarget)
     }
    }
    if(developing!=null && isProvisional) {
     val d=developing.detection
     val boundary=when(d.direction){ChartPatternEngine.Direction.BULLISH->d.upperBoundary;ChartPatternEngine.Direction.BEARISH->d.lowerBoundary;else->if(d.upperDistanceAtr<=d.lowerDistanceAtr)d.upperBoundary else d.lowerBoundary}
     val invalidation=when(d.direction){ChartPatternEngine.Direction.BULLISH->d.lowerBoundary;ChartPatternEngine.Direction.BEARISH->d.upperBoundary;else->0.0}
     refreshed[key]=setup.copy(neckline=boundary,ltp=d.latestClose,atr=d.atr,invalidationLevel=invalidation,qualityScore=d.qualityScore,
      note="PROVISIONAL - Developing OHLC refreshed at "+now.toLocalTime().toString().take(8)+". Confirmation waits for candle close.")
    } else {
     if(confirmed==null) {
      // Keep the original setup alive even when the detector no longer
      // rediscovers its geometry. A confirmed lifecycle is evaluated against
      // the latest completed close and the original stored neckline.
      val lastCompletedClose=completed.candles.lastOrNull()?.close
      val failedStatus=when {
       setup.status.equals("Breakout",true) && lastCompletedClose!=null && lastCompletedClose<=setup.neckline -> "Failed Breakout"
       setup.status.equals("Breakdown",true) && lastCompletedClose!=null && lastCompletedClose>=setup.neckline -> "Failed Breakdown"
       else -> null
      }
      refreshed[key]=if(failedStatus!=null) setup.copy(
       status="Negated",
       candleConfirmedStatus=null,
       note=if(failedStatus=="Failed Breakout")
        "PATTERN NEGATED - a completed candle closed back below the original neckline."
       else "PATTERN NEGATED - a completed candle closed back above the original neckline."
      ) else if(lifecycleTargetAchieved) setup.copy(targetLifecycleStatus="ACHIEVED") else setup
     } else {
      val d=confirmed.detection
      val status=when(d.status){ChartPatternEngine.Status.BREAKOUT->"Breakout";ChartPatternEngine.Status.BREAKDOWN->"Breakdown";ChartPatternEngine.Status.READY_TO_BREAK_OUT->"Ready to Break Out";ChartPatternEngine.Status.READY_TO_BREAK_DOWN->"Ready to Break Down";ChartPatternEngine.Status.FAILED_BREAKOUT,ChartPatternEngine.Status.FAILED_BREAKDOWN->"Negated"
         ChartPatternEngine.Status.INVALIDATED->"Negated";else->"Detected"}
      val boundary=when(d.direction){ChartPatternEngine.Direction.BULLISH->d.upperBoundary;ChartPatternEngine.Direction.BEARISH->d.lowerBoundary;else->if(d.upperDistanceAtr<=d.lowerDistanceAtr)d.upperBoundary else d.lowerBoundary}
      val invalidation=when(d.direction){ChartPatternEngine.Direction.BULLISH->d.lowerBoundary;ChartPatternEngine.Direction.BEARISH->d.upperBoundary;else->0.0}
      refreshed[key]=setup.copy(status=status,neckline=boundary,ltp=d.latestClose,atr=d.atr,invalidationLevel=invalidation,
       candleConfirmedStatus=status.takeIf{it=="Breakout"||it=="Breakdown"},
       targetLifecycleStatus=if(lifecycleTargetAchieved)"ACHIEVED" else setup.targetLifecycleStatus,
       note=if(status=="Negated") "PATTERN NEGATED - completed candle closed back through the breakout/breakdown neckline."
        else "COMPLETED CANDLE VALIDATED - lifecycle refreshed from completed OHLC data.")
     }
    }
   } catch(error:Exception) {
    android.util.Log.w("NsePulse","Developing OHLC refresh failed for "+setup.symbol,error)
    refreshed[key]=setup
   }
  }
  return refreshed
 }
 private fun refreshPatternLiveQuotes(manual:Boolean=false){
  if(patternQuoteRefreshRunning||patternLoading||patternSetups.isEmpty())return
  val token=TokenVault.read(this)?:return
  val raw=prefs.getString("universe_instruments_"+patternUniverse,"[]")?:"[]"
  val keyBySymbol=runCatching{
   val a=org.json.JSONArray(raw);(0 until a.length()).mapNotNull{i->a.optJSONObject(i)?.let{o->o.optString("symbol").uppercase(Locale.US) to o.optString("instrument_key")}}.filter{it.first.isNotBlank()&&it.second.isNotBlank()}.toMap()
  }.getOrDefault(emptyMap())
  val targets=patternSetups.mapNotNull{p->keyBySymbol[p.symbol.uppercase(Locale.US)]?.let{p.symbol to it}}.distinctBy{it.second}
  if(targets.isEmpty())return
  patternQuoteRefreshRunning=true
  thread(name="NsePulse-PatternQuotes"){
   try{
    val quotes=HashMap<String,Double>()
    for(batch in targets.chunked(500)){
     val keys=batch.joinToString(","){it.second}
     val url="https://api.upstox.com/v3/market-quote/ltp?instrument_key="+java.net.URLEncoder.encode(keys,"UTF-8")
     val req=Request.Builder().url(url).header("Accept","application/json").header("Authorization","Bearer "+token).build()
     http.newCall(req).execute().use{response->
      val body=response.body?.string().orEmpty()
      if(!response.isSuccessful)throw IOException("Pattern quote HTTP "+response.code)
      val data=JSONObject(body).optJSONObject("data")?:JSONObject()
      val iterator=data.keys()
      while(iterator.hasNext()){
       // Read the map key and its quote object from the same iterator entry.
       val key=iterator.next()
       val obj=data.optJSONObject(key)?:continue
       val price=obj.optDouble("last_price",0.0)
       val returnedInstrument=obj.optString("instrument_token")
       if(price>0&&price.isFinite()){
        if(key.isNotBlank())quotes[key]=price
        if(returnedInstrument.isNotBlank())quotes[returnedInstrument]=price
       }
      }
     }
    }
    fun normaliseQuoteKey(value:String)=value.trim().replace(':','|').uppercase(Locale.US)
    // Re-download OHLC only when the timeframe rolls into a new candle.
    // The 10-second quote loop remains LTP-only between candle boundaries.
    val candleRefreshKey=PatternTimeframeRules.activeCandleStartMillis(
     patternTimeframe,java.time.OffsetDateTime.now(java.time.ZoneId.of("Asia/Kolkata"))
    )?:0L
    val shouldRefreshCandles=candleRefreshKey>0L&&candleRefreshKey!=lastPatternCandleRefreshKey
    if(shouldRefreshCandles)lastPatternCandleRefreshKey=candleRefreshKey
    val lifecycleSetups=if(shouldRefreshCandles)patternSetups.filter{it.status!="Negated"} else emptyList()
    val developingRefresh=if(lifecycleSetups.isNotEmpty())refreshDevelopingPatternSetups(token,lifecycleSetups,keyBySymbol) else emptyMap()
    val quoteBySymbol=targets.mapNotNull{(symbol,key)->
     val price=quotes[key]?:quotes.entries.firstOrNull{normaliseQuoteKey(it.key)==normaliseQuoteKey(key)}?.value
     price?.let{symbol to it}
    }.toMap()
    runOnUiThread{
     patternSetups=patternSetups.mapNotNull{p->
      val live=quoteBySymbol[p.symbol]
      val refreshKey=p.symbol.uppercase(Locale.US)+"|"+p.pattern.lowercase(Locale.US)+"|"+p.direction.lowercase(Locale.US)
      val refreshed=if(developingRefresh.containsKey(refreshKey))developingRefresh[refreshKey] else p
      if(refreshed==null)return@mapNotNull null
      val targetAlreadyAchieved=refreshed.targetLifecycleStatus=="ACHIEVED"
      val liveTargetAchieved=refreshed.tentativeTarget>0.0&&live!=null&&
       if(refreshed.direction=="Bullish")live>=refreshed.tentativeTarget else if(refreshed.direction=="Bearish")live<=refreshed.tentativeTarget else false
      val targetLifecycle=if(targetAlreadyAchieved||liveTargetAchieved)"ACHIEVED" else refreshed.targetLifecycleStatus
      val targetUpdated=refreshed.copy(targetLifecycleStatus=targetLifecycle,ltp=live?:refreshed.ltp)
      if(p.status=="DEVELOPING · PROVISIONAL"){
       return@mapNotNull targetUpdated.copy(entry=null,upsidePct=null,riskReward=null)
      }
      // Completed-candle lifecycle outranks live quotes. A live quote cannot
      // undo a confirmed/negated event or change its completed-candle status.
      if(targetUpdated.status=="Negated")return@mapNotNull targetUpdated
      if(targetUpdated.status=="Breakout"||targetUpdated.status=="Breakdown")
       return@mapNotNull targetUpdated
      if(live==null)return@mapNotNull targetUpdated.copy(status=if(targetUpdated.status=="Ready to Break Out"||targetUpdated.status=="Ready to Break Down")"Detected" else targetUpdated.status,note=if(targetUpdated.ltp!=null)"No fresh LTP returned. Unconfirmed readiness removed; completed-candle lifecycle is unchanged." else "Live quote unavailable. Unconfirmed setup remains Detected until a valid LTP confirms it.")
      val gap=if(p.neckline>0.0&&p.neckline.isFinite()&&live>0.0&&live.isFinite())kotlin.math.abs(live-p.neckline)/p.neckline else Double.POSITIVE_INFINITY
      val gapPct=gap*100.0
      val gapAtr=if(p.atr>0.0&&p.atr.isFinite())kotlin.math.abs(live-p.neckline)/p.atr else Double.POSITIVE_INFINITY
      val readyPct=ChartPatternEngine.maxReadyDistancePct(patternTimeframe)
      val bullish=p.direction=="Bullish"
      val intrabarInvalidation = p.invalidationLevel>0.0 && if(bullish) live<p.invalidationLevel else if(p.direction=="Bearish") live>p.invalidationLevel else false
      val liveStatus=when{
       p.status=="Negated"->"Negated"
       live<=0.0||p.neckline<=0.0->"Detected"
       intrabarInvalidation->"Detected"
       (p.candleConfirmedStatus?:p.status)=="Breakout"&&bullish->"Breakout"
       (p.candleConfirmedStatus?:p.status)=="Breakdown"&&!bullish->"Breakdown"
       bullish&&live>=p.neckline->"Detected"
       !bullish&&live<=p.neckline->"Detected"
       gapPct<=1.0->if(bullish)"Ready to Break Out" else "Ready to Break Down"
       else->"Detected"
      }
      val valid=live>0&&p.neckline>0&&gapPct<=1.0&&if(bullish)live>p.neckline&&live>p.stop&&live<p.target else live<p.neckline&&live<p.stop&&live>p.target
      val reward=if(valid){if(bullish)(p.target-live)/live else (live-p.target)/live}else null
      val rr=if(valid)patternNetRiskReward(live,p.stop,p.target,bullish)else null
      val event=when(liveStatus){"Breakout"->"Bullish breakout";"Breakdown"->"Bearish breakdown";"Ready to Break Out"->"Bullish formation";"Ready to Break Down"->"Bearish formation";else->if(bullish)"Bullish formation" else "Bearish formation"}
      val note=when{
       intrabarInvalidation->"INTRABAR INVALIDATION BREACH · Live price crossed the opposite-side boundary. This is provisional; wait for the completed "+patternTimeframe+" candle before treating the formation as negated."
       liveStatus=="Negated"->"PATTERN NEGATED · Completed-candle scan breached the opposite-side invalidation level."
       (p.candleConfirmedStatus?:p.status)=="Breakout"&&bullish->"BREAKOUT CONFIRMED · Status remains valid until a completed "+patternTimeframe+" candle closes back below the neckline."
       (p.candleConfirmedStatus?:p.status)=="Breakdown"&&!bullish->"BREAKDOWN CONFIRMED · Status remains valid until a completed "+patternTimeframe+" candle closes back above the neckline."
       liveStatus=="Detected"&&live>0.0&&p.neckline>0.0&&((bullish&&live>=p.neckline)||(!bullish&&live<=p.neckline))->"Intrabar trigger crossed · awaiting completed "+patternTimeframe+" candle confirmation."
       liveStatus=="Detected"->"$event detected; live price is outside the 1% neckline window or awaits completed-candle confirmation."
       liveStatus=="Ready to Break Out"->"$event is within 1% below the neckline; breakout is not yet confirmed."
       liveStatus=="Ready to Break Down"->"$event is within 1% above the neckline; breakdown is not yet confirmed."
       p.status=="Breakout"&&gap>0.005->"Historical bullish breakout remains confirmed. Current price is extended from the upper boundary; wait for a pullback."
       p.status=="Breakdown"&&gap>0.005->"Historical bearish breakdown remains confirmed. Current price is extended from the lower boundary; wait for a pullback."
       !valid->"$event remains historically confirmed, but current price does not satisfy fresh-entry levels."
       rr==null->"$event remains historically confirmed; fresh-entry risk/reward could not be validated."
       rr<MIN_PATTERN_RR->"$event remains historically confirmed; fresh-entry reward is below the 1:2 minimum."
       else->"$event remains confirmed and fresh entry currently meets the 1:2 minimum."
      }
      val volumeDetails=p.note.substringAfter("Pattern quality ","").takeIf{it.isNotBlank()}?.let{"Pattern quality "+it.substringBefore(" · LIVE CANDLE VOLUME")}
      val liveVolumeDetails=p.note.substringAfter("LIVE CANDLE VOLUME","").takeIf{it.isNotBlank()}?.let{"LIVE CANDLE VOLUME"+it}
      val preservedNote=listOfNotNull(note,volumeDetails,liveVolumeDetails).joinToString(" · ").take(1400)
      p.copy(status=liveStatus,entry=if(valid&&rr!=null&&rr>=MIN_PATTERN_RR)live else null,upsidePct=if(valid&&rr!=null&&rr>=MIN_PATTERN_RR)reward?.times(100) else null,riskReward=rr,note=preservedNote,ltp=live)
     }
     val qualifyingCount=countedPatternSetups(patternSetups).size
     patternStatus="Live quotes refreshed · "+quoteBySymbol.size+" stocks · "+qualifyingCount+" qualifying setups · "+java.time.LocalTime.now(java.time.ZoneId.of("Asia/Kolkata")).toString().take(8)
     savePatternResults()
     if(page=="Patterns"){suppressRenderFade=true;render("Patterns")}
     patternQuoteRefreshRunning=false
    }
   }catch(e:Throwable){
    android.util.Log.e("NsePulse","Pattern live quote refresh failed",e)
    runOnUiThread{patternQuoteRefreshRunning=false}
   }
  }
 }
 private val selectionNavy:Int get()=blend(accent,if(dark)Color.WHITE else Color.BLACK,if(dark)0.16f else 0.08f)
 private fun selectedControlBackground(active:Boolean):GradientDrawable=GradientDrawable().apply{
  setColor(if(active)paletteColors().accentTint else blend(panel(),accent,if(dark)0.10f else 0.035f))
  cornerRadius=dp(22).toFloat()
  setStroke(dp(if(active)2 else 1),if(active)blend(accent,if(dark)Color.WHITE else Color.BLACK,0.12f) else paletteColors().divider)
 }
 private fun outlinedFilterChip(label:String,selected:String,onClick:()->Unit):TextView{
  val active=label.equals(selected,true)
  return txt(label,10f,if(active)paletteColors().primary else ink(),true).apply{
   gravity=Gravity.CENTER;maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END
   background=GradientDrawable().apply{
    setColor(if(active)paletteColors().accentTint else blend(panel(),accent,if(dark)0.045f else 0.018f))
    cornerRadius=dp(22).toFloat()
    setStroke(dp(if(active)2 else 1),if(active)accent else paletteColors().divider)
   }
   elevation=if(active)dp(3).toFloat() else dp(1).toFloat()
   setPadding(dp(3),0,dp(3),0);minHeight=dp(38);setOnClickListener{onClick()}
  }
 }
 private fun patternFilterChip(label:String,selected:String,showDropdown:Boolean=true,onClick:()->Unit):TextView{
  val active=label.equals(selected,true)
  return txt(label+(if(showDropdown)"  ▾" else ""),10f,if(active)paletteColors().primary else ink(),true).apply{
   gravity=Gravity.CENTER;maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END
   background=GradientDrawable().apply{
    setColor(if(active)paletteColors().accentTint else blend(panel(),accent,if(dark)0.045f else 0.018f))
    cornerRadius=dp(22).toFloat()
    setStroke(dp(if(active)2 else 1),if(active)accent else paletteColors().divider)
   }
   setPadding(dp(3),0,dp(3),0);minHeight=dp(38);setOnClickListener{onClick()}
  }
 }
 private fun openPatternBacktest(symbol:String,pattern:String,bullish:Boolean,simulationMode:String){
  val token=TokenVault.read(this)
  if(token.isNullOrBlank()){simulationRunning=false;simulationWorker=null;toast("Connect Upstox to run the simulation.");if(page=="Pattern Analysis")render("Pattern Analysis");return}
  val tf=patternTimeframe
  val universe=patternUniverse
  // Capture the exact structural levels shown on the selected card before
  // background work begins, so the projection and card cannot diverge.
  val cardSetup=analysisSelectedSetup?.takeIf{it.symbol.equals(symbol,true)&&it.pattern.equals(pattern,true)}
   ?:patternSetups.firstOrNull{it.symbol.equals(symbol,true)&&it.pattern.equals(pattern,true)}
  val raw=prefs.getString("universe_instruments_"+universe,"[]")?:"[]"
  val instrumentKey=runCatching{
   val arr=org.json.JSONArray(raw)
   (0 until arr.length()).mapNotNull{arr.optJSONObject(it)}.firstOrNull{it.optString("symbol").equals(symbol,true)}?.optString("instrument_key")
  }.getOrNull().orEmpty()
  if(instrumentKey.isBlank()){simulationRunning=false;simulationWorker=null;toast("Instrument key unavailable for "+symbol);if(page=="Pattern Analysis")render("Pattern Analysis");return}
  toast("Backtesting "+symbol+" · "+pattern+" · "+tf+"…")
  if(simulationWorker?.isAlive==true)return
  thread(name="NsePulse-PatternBacktest"){
   simulationWorker=Thread.currentThread()
   try{
    updateSimulationStage("Downloading historical candles…")
    val (unit,interval)=timeframeSpec(tf)
    val today=LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"))
    // Upstox V3 imposes a maximum retrieval window per request:
    // daily = 1 decade; intraday minutes/hours = 1 quarter. Split requests
    // into compliant chunks and merge them to build the longest available history.
    val requestedFrom=when(tf){
     "30 Min","1 Hour","2 Hour","4 Hour"->today.minusYears(5)
     else->today.minusYears(20)
    }
    val chunkMonths=if(unit=="minutes"||unit=="hours")3 else 0
    val chunkYears=if(unit=="days"||unit=="weeks"||unit=="months")9 else 0
    val candleRows=mutableListOf<org.json.JSONArray>()
    var chunkFrom=requestedFrom
    while(!chunkFrom.isAfter(today)){
     if(Thread.currentThread().isInterrupted)throw InterruptedException("Simulation cancelled while downloading candles")
     val proposedEnd=when{
      chunkMonths>0->chunkFrom.plusMonths(chunkMonths.toLong()).minusDays(1)
      chunkYears>0->chunkFrom.plusYears(chunkYears.toLong()).minusDays(1)
      else->today
     }
     val chunkTo=if(proposedEnd.isBefore(today))proposedEnd else today
     val url="https://api.upstox.com/v3/historical-candle/"+java.net.URLEncoder.encode(instrumentKey,"UTF-8")+"/"+unit+"/"+interval+"/"+chunkTo+"/"+chunkFrom
     val request=Request.Builder().url(url).header("Accept","application/json").header("Authorization","Bearer "+token).build()
     val chunk=fetchPatternCandlesWithRetry(request)
     for(i in 0 until chunk.length())chunk.optJSONArray(i)?.let{candleRows.add(it)}
     chunkFrom=chunkTo.plusDays(1)
     if(chunkTo==today)break
    }
    val now=java.time.OffsetDateTime.now(java.time.ZoneId.of("Asia/Kolkata"))
    val uniqueCandleRows=candleRows.distinctBy{it.optString(0)}.sortedBy{it.optString(0)}
    val rows=uniqueCandleRows.filter{row->
     if(unit=="minutes"||unit=="hours"){
      val stamp=runCatching{java.time.OffsetDateTime.parse(row.optString(0))}.getOrNull()
      stamp!=null&&stamp.plusMinutes(if(unit=="minutes")interval.toLong() else interval*60L).isBefore(now)
     }else{
      val date=runCatching{LocalDate.parse(row.optString(0).take(10))}.getOrNull()
      date!=null&&when(unit){"weeks"->!date.plusWeeks(1).isAfter(today);"months"->date.withDayOfMonth(1)<today.withDayOfMonth(1);else->date<today}
     }
    }.filter{row->(1..4).all{row.optDouble(it).isFinite()&&row.optDouble(it)>0}}
    val bars=rows.map{row->PatternBacktestEngine.Bar(row.optString(0),row.optDouble(1),row.optDouble(2),row.optDouble(3),row.optDouble(4))}
    val horizon=when(tf){"30 Min"->40;"1 Hour"->30;"2 Hour"->24;"4 Hour"->20;"Weekly"->12;"Monthly"->8;else->20}
    // Reserve a substantial indicator warm-up before evaluating historical signals.
    // Keep the complete history; only the first warm-up candles are excluded from signal scoring.
    val simulationWarmupBars=200
    val simulationBars=bars
    updateSimulationStage("Preparing candle history…")
    val analyticalCandles=simulationBars.map{bar->
     val stamp=runCatching{java.time.OffsetDateTime.parse(bar.timestamp).toInstant().toEpochMilli()}
      .getOrElse{LocalDate.parse(bar.timestamp.take(10)).atStartOfDay(java.time.ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli()}
     ChartPatternEngine.Candle(stamp,bar.open,bar.high,bar.low,bar.close)
    }
    // Validate the complete chronological history. The engine uses prefix-only detections
    // and excludes right-edge signals without a complete forward outcome horizon.
    val validationCandles = analyticalCandles
    updateSimulationStage("Validating pattern history…")
    val historicalValidation = if (validationCandles.size >= simulationWarmupBars + 80) runCatching {
     PatternHistoricalValidationEngine.replay(
      candles = validationCandles,
      horizonBars = horizon.coerceAtMost(30),
      trainingFraction = 0.70,
      minimumHoldoutEvents = 30,
      timeframe = tf,
      warmupBars = simulationWarmupBars,
      detectorWindowBars = 300,
      onProgress = { done, total -> if (done % 512 == 0 || done == total) updateSimulationStage("Validating history · $done / $total bars…") }
     )
    }.onFailure{if(it is InterruptedException)throw it}.getOrNull() else null
    val requestedPattern=pattern.replace('_',' ').trim()
    fun matchingDetection(candles:List<ChartPatternEngine.Candle>):ChartPatternEngine.Detection?{
     if(candles.size<30)return null
     val window=candles.takeLast(300)
     val latestTimestamp=window.lastOrNull()?.timestamp?:return null
     return ChartPatternEngine.detect(window, timeframe=tf).firstOrNull{d->
      // A historical occurrence must be newly confirmed on this exact candle.
      // A formation detected several bars earlier must never be replayed as a
      // fresh signal simply because it remains in the detector's output list.
      d.detectedTimestamp==latestTimestamp&&
       d.pattern.name.replace('_',' ').equals(requestedPattern,true)&&
       (if(bullish)d.status==ChartPatternEngine.Status.BREAKOUT
        else d.status==ChartPatternEngine.Status.BREAKDOWN)
     }
    }
    val detectionCache=HashMap<Int,ChartPatternEngine.Detection?>()
    fun detectionAt(signalIndex:Int):ChartPatternEngine.Detection? {
     if(detectionCache.containsKey(signalIndex))return detectionCache[signalIndex]
     val found=if(signalIndex<29)null else {
      val end=(signalIndex+1).coerceAtMost(analyticalCandles.size)
      val start=(end-300).coerceAtLeast(0)
      matchingDetection(analyticalCandles.subList(start,end))
     }
     detectionCache[signalIndex]=found
     return found
    }
    fun isFreshHistoricalSignal(signalIndex:Int):Boolean{
     val current=detectionAt(signalIndex)?:return false
     if(if(bullish)current.direction==ChartPatternEngine.Direction.BEARISH
        else current.direction==ChartPatternEngine.Direction.BULLISH)return false
     // The detector is evaluated on the immediately preceding prefix, not
     // rescanned over the full historical prefix for every candidate bar.
     val previous=detectionAt(signalIndex-1)?:return true
     fun formationStart(index:Int,d:ChartPatternEngine.Detection):Long?{
      val windowStart=(index+1-300).coerceAtLeast(0)
      return analyticalCandles.getOrNull(windowStart+d.startIndex)?.timestamp
     }
     fun formationEnd(index:Int,d:ChartPatternEngine.Detection):Long?{
      val windowStart=(index+1-300).coerceAtLeast(0)
      return analyticalCandles.getOrNull(windowStart+d.endIndex)?.timestamp
     }
     return current.pattern!=previous.pattern||
      current.direction!=previous.direction||
      formationStart(signalIndex,current)!=formationStart(signalIndex-1,previous)||
      formationEnd(signalIndex,current)!=formationEnd(signalIndex-1,previous)
    }
    // Fetch today's live price, then use the same pattern-measured target
    // methodology as the indicative target displayed on the pattern card.
    val livePrice=runCatching{fetchLtp(token,instrumentKey)}.getOrNull()
     ?.takeIf{it.isFinite()&&it>0}?:bars.lastOrNull()?.close?:0.0
    val simulationPatternCandles=analyticalCandles.takeLast(300)
    val latestDetection=simulationPatternCandles.let{candles->
     val matches=ChartPatternEngine.detect(candles,timeframe=tf).filter{d->
      d.pattern.name.replace('_',' ').equals(requestedPattern,true)&&
       (when(d.direction){ChartPatternEngine.Direction.BULLISH->bullish;ChartPatternEngine.Direction.BEARISH->!bullish;ChartPatternEngine.Direction.NEUTRAL->(d.upperDistanceAtr<=d.lowerDistanceAtr)==bullish})
     }
     val selectedLevel=cardSetup?.neckline?.takeIf{it.isFinite()&&it>0.0}
     if(selectedLevel==null)matches.firstOrNull() else matches.minByOrNull{d->
      val isBullish=when(d.direction){ChartPatternEngine.Direction.BULLISH->true;ChartPatternEngine.Direction.BEARISH->false;ChartPatternEngine.Direction.NEUTRAL->d.upperDistanceAtr<=d.lowerDistanceAtr}
      val level=d.neckline?:if(isBullish)d.upperBoundary else d.lowerBoundary
      kotlin.math.abs(level-selectedLevel)
     }
    }
    // One source of truth: pattern measured-move target from the same trigger
    // convention used by the card; opposing structural boundary is invalidation.
    val simulationBullish=latestDetection?.let{PatternMeasuredMoveTargets.isBullishProjection(it)}?:bullish
    val simulationTrigger=latestDetection?.let{d->
     val boundary=when(d.pattern){
      ChartPatternEngine.PatternType.BEARISH_RESISTANCE_RETEST->d.upperBoundary
      ChartPatternEngine.PatternType.BULLISH_SUPPORT_RETEST->d.lowerBoundary
      ChartPatternEngine.PatternType.BULLISH_TRENDLINE_RETEST,
      ChartPatternEngine.PatternType.BEARISH_TRENDLINE_RETEST->
       d.neckline?.takeIf{it.isFinite()&&it>0.0}?:if(simulationBullish)d.upperBoundary else d.lowerBoundary
      ChartPatternEngine.PatternType.RISING_WEDGE->d.lowerBoundary
      ChartPatternEngine.PatternType.FALLING_WEDGE->d.upperBoundary
      else->when(d.direction){
       ChartPatternEngine.Direction.BULLISH->d.upperBoundary
       ChartPatternEngine.Direction.BEARISH->d.lowerBoundary
       ChartPatternEngine.Direction.NEUTRAL->if(simulationBullish)d.upperBoundary else d.lowerBoundary
      }
     }
     d.neckline?.takeIf{it.isFinite()&&it>0.0}?:boundary
    }
    val cardTarget=if(latestDetection!=null&&simulationTrigger!=null)
     PatternMeasuredMoveTargets.calculate(latestDetection,simulationPatternCandles,simulationTrigger)?:0.0 else 0.0
    val cardStop=latestDetection?.let{d->if(simulationBullish)d.lowerBoundary else d.upperBoundary}?:0.0
    val levelsValid=livePrice>0&&cardTarget>0&&cardStop>0&&
     if(bullish)cardStop<livePrice&&cardTarget>livePrice else cardTarget<livePrice&&cardStop>livePrice
    // Pattern occurrence counts govern confidence, not whether a price-path
    // scenario can be explored. With enough candle history, run exploratory
    // paths even when the pattern-specific walk-forward sample is small.
    if(simulationMode=="monte_carlo"){
    val mcCacheId=(symbol+"_"+pattern+"_"+tf).replace(Regex("[^A-Za-z0-9_]"),"_")
    getSharedPreferences("pattern_simulation_cache",MODE_PRIVATE).edit().remove(mcCacheId+"_mc").apply()
    updateSimulationStage("Running 40,000 Monte Carlo paths · 20,000 per model…")
    val monteCarlo=if(levelsValid&&simulationBars.size>=60){
     PatternBacktestEngine.runMonteCarlo(
      bars=simulationBars,bullish=bullish,horizonBars=horizon,
      entryPrice=livePrice,targetPrice=cardTarget,stopPrice=cardStop,
      pathCountPerModel=20_000,seed=(symbol+tf+pattern).hashCode(),
      onProgress={done->if(done%512==0)updateSimulationStage("Running Monte Carlo · "+done+" / 40,000 paths…")},
       periodsPerYear=when(tf){"Daily"->252.0;"Weekly"->52.0;"Monthly"->12.0;"30 Min"->3276.0;"1 Hour"->1750.0;"2 Hour"->1000.0;"4 Hour"->500.0;else->252.0}
     )
    }else null
    updateSimulationStage("Stress-testing low and high volatility regimes…")
    val lowVolatility=if(monteCarlo!=null&&levelsValid)PatternBacktestEngine.runMonteCarlo(
      bars=simulationBars,bullish=bullish,horizonBars=horizon,entryPrice=livePrice,
      targetPrice=cardTarget,stopPrice=cardStop,pathCountPerModel=10_000,
      seed=(symbol+tf+pattern+"_LOW_VOL").hashCode(),volatilityMultiplier=0.75,
      periodsPerYear=when(tf){"Daily"->252.0;"Weekly"->52.0;"Monthly"->12.0;"30 Min"->3276.0;"1 Hour"->1750.0;"2 Hour"->1000.0;"4 Hour"->500.0;else->252.0}
    )else null
    val highVolatility=if(monteCarlo!=null&&levelsValid)PatternBacktestEngine.runMonteCarlo(
      bars=simulationBars,bullish=bullish,horizonBars=horizon,entryPrice=livePrice,
      targetPrice=cardTarget,stopPrice=cardStop,pathCountPerModel=10_000,
      seed=(symbol+tf+pattern+"_HIGH_VOL").hashCode(),volatilityMultiplier=1.25,
      periodsPerYear=when(tf){"Daily"->252.0;"Weekly"->52.0;"Monthly"->12.0;"30 Min"->3276.0;"1 Hour"->1750.0;"2 Hour"->1000.0;"4 Hour"->500.0;else->252.0}
    )else null
    runOnUiThread{
      val report=buildString{
       append(symbol).append(" · ").append(pattern).append("\n")
       append(tf).append(" timeframe · ").append(simulationBars.size).append(" completed candles analysed · ")
        .append(rows.firstOrNull()?.optString(0)?.take(10) ?: "—").append(" to ")
        .append(rows.lastOrNull()?.optString(0)?.take(10) ?: "—").append("\n")
       append("DATA COVERAGE · requested ").append(requestedFrom).append(" to ").append(today)
        .append(" · fetched ").append(candleRows.size).append(" · unique ").append(uniqueCandleRows.size)
        .append(" · analysed ").append(rows.size).append(" · duplicates removed ").append(candleRows.size-uniqueCandleRows.size)
        .append(" · excluded ").append(uniqueCandleRows.size-rows.size).append("\n")
       append("Indicator warm-up excluded from signal evaluation: ").append(simulationWarmupBars).append(" candles\n")
       append("Simulation horizon: ").append(horizon).append(" ").append(if(tf=="Weekly")"weeks" else if(tf=="Monthly")"months" else "timeframe candles").append(" · timeframe-specific candle data and ATR\n")
       append("SIMULATION: MONTE CARLO · 40,000 PATHS\n")
       append("Projection starts from latest LTP: ").append(money(livePrice)).append("\n")
       append("Card target / invalidation: ").append(if(cardTarget>0)money(cardTarget) else "Unavailable")
        .append(" / ").append(if(cardStop>0)money(cardStop) else "Unavailable").append("\n")
       if(monteCarlo!=null){
        append("Historical block-resampled paths: ").append(monteCarlo.historicalPaths).append("\n")
        append("GARCH(1,1) filtered block-bootstrap paths: ").append(monteCarlo.statisticalPaths).append("\n")
        append("Two models: historical block bootstrap + GARCH(1,1) filtered block bootstrap.\n")
        append("MODEL COMPARISON · INDEPENDENT RESULTS\n")
        append("Historical Bootstrap · ").append(monteCarlo.historicalModel.paths).append(" paths\n")
        append("  Target / stop / unresolved: ").append(String.format(Locale.US,"%.2f%% / %.2f%% / %.2f%%",monteCarlo.historicalModel.targetProbabilityPct,monteCarlo.historicalModel.stopProbabilityPct,monteCarlo.historicalModel.unresolvedProbabilityPct)).append("\n")
        append("  Expected return (all paths): ").append(String.format(Locale.US,"%.2f%%",monteCarlo.historicalModel.expectedReturnPct)).append("\n")
        append("  Target / stop conditional return: ").append(monteCarlo.historicalModel.targetConditionalReturnPct?.let{String.format(Locale.US,"%.2f%%",it)}?:"—").append(" / ").append(monteCarlo.historicalModel.stopConditionalReturnPct?.let{String.format(Locale.US,"%.2f%%",it)}?:"—").append("\n")
        append("  Unresolved paths · average / median: ").append(monteCarlo.historicalModel.unresolvedAverageReturnPct?.let{String.format(Locale.US,"%.2f%%",it)}?:"—").append(" / ").append(monteCarlo.historicalModel.unresolvedMedianReturnPct?.let{String.format(Locale.US,"%.2f%%",it)}?:"—").append("\n")
        append("  Unresolved P5 / P95 / profitable: ").append(monteCarlo.historicalModel.unresolvedP5ReturnPct?.let{String.format(Locale.US,"%.2f%%",it)}?:"—").append(" / ").append(monteCarlo.historicalModel.unresolvedP95ReturnPct?.let{String.format(Locale.US,"%.2f%%",it)}?:"—").append(" / ").append(monteCarlo.historicalModel.unresolvedProfitablePct?.let{String.format(Locale.US,"%.1f%%",it)}?:"—").append("\n")
        append("  Terminal P1 / P5 / P50 / P95 / P99: ").append(String.format(Locale.US,"%.2f%% / %.2f%% / %.2f%% / %.2f%% / %.2f%%",monteCarlo.historicalModel.p1TerminalReturnPct,monteCarlo.historicalModel.p5TerminalReturnPct,monteCarlo.historicalModel.p50TerminalReturnPct,monteCarlo.historicalModel.p95TerminalReturnPct,monteCarlo.historicalModel.p99TerminalReturnPct)).append("\n")
        append("  CVaR 5% (worst-tail average): ").append(String.format(Locale.US,"%.2f%%",monteCarlo.historicalModel.cvar5TerminalReturnPct)).append("\n")
        append("  CVaR 1% (worst 1% average): ").append(String.format(Locale.US,"%.2f%%",monteCarlo.historicalModel.cvar1TerminalReturnPct)).append("\n")
        append("  Target probability 95% sampling interval: ").append(String.format(Locale.US,"%.2f%%–%.2f%%",monteCarlo.historicalModel.targetProbabilityLower95Pct,monteCarlo.historicalModel.targetProbabilityUpper95Pct)).append("\n")
        append("GARCH(1,1) Bootstrap · ").append(monteCarlo.garchModel.paths).append(" paths\n")
        append("  Target / stop / unresolved: ").append(String.format(Locale.US,"%.2f%% / %.2f%% / %.2f%%",monteCarlo.garchModel.targetProbabilityPct,monteCarlo.garchModel.stopProbabilityPct,monteCarlo.garchModel.unresolvedProbabilityPct)).append("\n")
        append("  Expected return (all paths): ").append(String.format(Locale.US,"%.2f%%",monteCarlo.garchModel.expectedReturnPct)).append("\n")
        append("  Target / stop conditional return: ").append(monteCarlo.garchModel.targetConditionalReturnPct?.let{String.format(Locale.US,"%.2f%%",it)}?:"—").append(" / ").append(monteCarlo.garchModel.stopConditionalReturnPct?.let{String.format(Locale.US,"%.2f%%",it)}?:"—").append("\n")
        append("  Unresolved paths · average / median: ").append(monteCarlo.garchModel.unresolvedAverageReturnPct?.let{String.format(Locale.US,"%.2f%%",it)}?:"—").append(" / ").append(monteCarlo.garchModel.unresolvedMedianReturnPct?.let{String.format(Locale.US,"%.2f%%",it)}?:"—").append("\n")
        append("  Unresolved P5 / P95 / profitable: ").append(monteCarlo.garchModel.unresolvedP5ReturnPct?.let{String.format(Locale.US,"%.2f%%",it)}?:"—").append(" / ").append(monteCarlo.garchModel.unresolvedP95ReturnPct?.let{String.format(Locale.US,"%.2f%%",it)}?:"—").append(" / ").append(monteCarlo.garchModel.unresolvedProfitablePct?.let{String.format(Locale.US,"%.1f%%",it)}?:"—").append("\n")
        append("  Terminal P1 / P5 / P50 / P95 / P99: ").append(String.format(Locale.US,"%.2f%% / %.2f%% / %.2f%% / %.2f%% / %.2f%%",monteCarlo.garchModel.p1TerminalReturnPct,monteCarlo.garchModel.p5TerminalReturnPct,monteCarlo.garchModel.p50TerminalReturnPct,monteCarlo.garchModel.p95TerminalReturnPct,monteCarlo.garchModel.p99TerminalReturnPct)).append("\n")
        append("  CVaR 5% (worst-tail average): ").append(String.format(Locale.US,"%.2f%%",monteCarlo.garchModel.cvar5TerminalReturnPct)).append("\n")
        append("  CVaR 1% (worst 1% average): ").append(String.format(Locale.US,"%.2f%%",monteCarlo.garchModel.cvar1TerminalReturnPct)).append("\n")
        append("  Target probability 95% sampling interval: ").append(String.format(Locale.US,"%.2f%%–%.2f%%",monteCarlo.garchModel.targetProbabilityLower95Pct,monteCarlo.garchModel.targetProbabilityUpper95Pct)).append("\n")
        val probabilityGap=maxOf(
         kotlin.math.abs(monteCarlo.historicalModel.targetProbabilityPct-monteCarlo.garchModel.targetProbabilityPct),
         kotlin.math.abs(monteCarlo.historicalModel.stopProbabilityPct-monteCarlo.garchModel.stopProbabilityPct),
         kotlin.math.abs(monteCarlo.historicalModel.unresolvedProbabilityPct-monteCarlo.garchModel.unresolvedProbabilityPct))
        val returnSignsAgree=(monteCarlo.historicalModel.expectedReturnPct>=0)==(monteCarlo.garchModel.expectedReturnPct>=0)
        val tailRiskGap=kotlin.math.abs(monteCarlo.historicalModel.cvar5TerminalReturnPct-monteCarlo.garchModel.cvar5TerminalReturnPct)
        val agreement=when{probabilityGap<=3.0&&tailRiskGap<=3.0&&returnSignsAgree->"Strong agreement";probabilityGap<=8.0&&tailRiskGap<=8.0&&returnSignsAgree->"Broad agreement";else->"Material model disagreement"}
        append("MODEL AGREEMENT: ").append(agreement).append(" · max outcome-probability gap ").append(String.format(Locale.US,"%.1f pp",probabilityGap)).append(" · CVaR gap ").append(String.format(Locale.US,"%.1f pp",tailRiskGap)).append("\n")
        append("Combined expected return (equal-weight models): ").append(String.format(Locale.US,"%.2f%%",(monteCarlo.historicalModel.expectedReturnPct+monteCarlo.garchModel.expectedReturnPct)/2.0)).append("\n")
        append("Combined diagnostics · target / stop / unresolved: ").append(String.format(Locale.US,"%.2f%% / %.2f%% / %.2f%%",monteCarlo.targetProbabilityPct,monteCarlo.stopProbabilityPct,monteCarlo.unresolvedProbabilityPct)).append("\n")
        append("Combined outcome counts · target / stop / unresolved: ").append(monteCarlo.targetFirst).append(" / ").append(monteCarlo.stopFirst).append(" / ").append(monteCarlo.unresolved).append(" of ").append(monteCarlo.totalPaths).append(" paths\n")
        append("Combined terminal P1 / P50 / P99: ").append(String.format(Locale.US,"%.2f%% / %.2f%% / %.2f%%",monteCarlo.p1TerminalReturnPct,monteCarlo.medianTerminalReturnPct,monteCarlo.p99TerminalReturnPct)).append("\n")
        val combinedTargetPayoff=listOfNotNull(monteCarlo.historicalModel.targetConditionalReturnPct,monteCarlo.garchModel.targetConditionalReturnPct).takeIf{it.size==2}?.average()
        val p99AtTargetPayoff=combinedTargetPayoff?.let { targetPayoff -> kotlin.math.abs(monteCarlo.p99TerminalReturnPct-targetPayoff)<0.01 }==true
        val p50AtTargetPayoff=combinedTargetPayoff?.let { targetPayoff -> kotlin.math.abs(monteCarlo.medianTerminalReturnPct-targetPayoff)<0.01 }==true
        append("PERCENTILE CONCENTRATION: ")
        if(p99AtTargetPayoff&&p50AtTargetPayoff&&monteCarlo.targetProbabilityPct>=50.0){
         append("P50 and P99 coincide with the fixed target-first payoff (").append(String.format(Locale.US,"%.2f%%",combinedTargetPayoff)).append("). At least half the simulated paths reached the target; target outcomes create a repeated payoff value, so the upper percentile is capped at that payoff rather than representing an uncapped upside tail.\n")
        }else if(p99AtTargetPayoff){
         append("P99 is at the fixed target-first payoff (").append(String.format(Locale.US,"%.2f%%",combinedTargetPayoff)).append("); target outcomes create a payoff concentration at this level.\n")
        }else{
         append("P50/P99 are calculated from all terminal path returns, including target, stop and unresolved outcomes.\n")
        }
        append("GARCH alpha / beta / persistence: ").append(String.format(Locale.US,"%.3f / %.3f / %.3f",monteCarlo.garchAlpha,monteCarlo.garchBeta,monteCarlo.garchPersistence)).append("\n")
        append("GARCH fit: ").append(if(monteCarlo.garchConverged)"parameter grid fit completed" else "not fitted").append("\n")
        append("Historical bootstrap block length (estimated): ").append(String.format(Locale.US,"%.1f",monteCarlo.averageBlockLength)).append(" candles\n")
        append("UNRESOLVED EXTENDED-HORIZON DIAGNOSTIC · original unresolved paths only\n")
        append("Historical model · after additional ").append(monteCarlo.historicalModel.extendedHorizonBars).append(" candles: later target / later stop / still unresolved ")
         .append(monteCarlo.historicalModel.extendedTargetFirst).append(" / ").append(monteCarlo.historicalModel.extendedStopFirst).append(" / ").append(monteCarlo.historicalModel.extendedStillUnresolved).append("\n")
        append("  Median additional candles to target / stop / either resolution: ")
         .append(monteCarlo.historicalModel.medianAdditionalBarsToTarget?.let{String.format(Locale.US,"%.1f",it)}?:"—").append(" / ")
         .append(monteCarlo.historicalModel.medianAdditionalBarsToStop?.let{String.format(Locale.US,"%.1f",it)}?:"—").append(" / ")
         .append(monteCarlo.historicalModel.medianAdditionalBarsToResolution?.let{String.format(Locale.US,"%.1f",it)}?:"—").append("\n")
        append("GARCH model · after additional ").append(monteCarlo.garchModel.extendedHorizonBars).append(" candles: later target / later stop / still unresolved ")
         .append(monteCarlo.garchModel.extendedTargetFirst).append(" / ").append(monteCarlo.garchModel.extendedStopFirst).append(" / ").append(monteCarlo.garchModel.extendedStillUnresolved).append("\n")
        append("  Median additional candles to target / stop / either resolution: ")
         .append(monteCarlo.garchModel.medianAdditionalBarsToTarget?.let{String.format(Locale.US,"%.1f",it)}?:"—").append(" / ")
         .append(monteCarlo.garchModel.medianAdditionalBarsToStop?.let{String.format(Locale.US,"%.1f",it)}?:"—").append(" / ")
         .append(monteCarlo.garchModel.medianAdditionalBarsToResolution?.let{String.format(Locale.US,"%.1f",it)}?:"—").append("\n")
        append("Extended outcomes are conditional on paths unresolved at the primary horizon; they do not alter primary-horizon probabilities.\n")
        append("OUT-OF-SAMPLE VOLATILITY CHECK · chronological 70% calibration / 30% holdout\n")
        append("Training / holdout return observations: ").append(monteCarlo.calibrationTrainingBars).append(" / ").append(monteCarlo.calibrationHoldoutBars).append("\n")
        append("Annualised realised volatility · training / holdout: ").append(String.format(Locale.US,"%.2f%% / %.2f%%",monteCarlo.trainingVolatilityPct,monteCarlo.holdoutVolatilityPct)).append("\n")
        append("Holdout / training volatility ratio: ").append(String.format(Locale.US,"%.2fx",monteCarlo.holdoutVolatilityRatio))
         .append(if(monteCarlo.holdoutVolatilityRatio in 0.80..1.25)" · reasonably stable" else " · volatility regime shifted; interpret forecasts cautiously").append("\n")
        append("Empirical holdout coverage of training return bands · P5–P95 / P1–P99: ")
         .append(String.format(Locale.US,"%.1f%% / %.1f%%",monteCarlo.holdoutWithinP5P95Pct,monteCarlo.holdoutWithinP1P99Pct)).append("\n")
        append("Median return · training / holdout: ").append(String.format(Locale.US,"%.3f%% / %.3f%%",monteCarlo.trainingMedianReturnPct*100.0,monteCarlo.holdoutMedianReturnPct*100.0)).append("\n")
        append("Positive holdout candles: ").append(String.format(Locale.US,"%.1f%%",monteCarlo.holdoutPositiveReturnPct)).append("\n")
        append("VOLATILITY REGIME SENSITIVITY · independent 10,000-path runs per model and regime\n")
        if(lowVolatility!=null)append("Lower volatility (0.75x) · target / stop / unresolved: ").append(String.format(Locale.US,"%.2f%% / %.2f%% / %.2f%%",lowVolatility.targetProbabilityPct,lowVolatility.stopProbabilityPct,lowVolatility.unresolvedProbabilityPct)).append("\n")
        if(highVolatility!=null)append("Higher volatility (1.25x) · target / stop / unresolved: ").append(String.format(Locale.US,"%.2f%% / %.2f%% / %.2f%%",highVolatility.targetProbabilityPct,highVolatility.stopProbabilityPct,highVolatility.unresolvedProbabilityPct)).append("\n")
        append("Volatility regimes are sensitivity scenarios, not forecasts of future volatility.\n")
        append("Unresolved paths are retained at horizon-end mark-to-market; they are not counted as target or stop hits. Overall expected return includes all three outcomes.\n")
        append("P1/P50/P99 are the 1st, 50th and 99th percentiles (central 98% percentile span, not a confidence interval).\n")
        if(!monteCarlo.sufficientlySampled)append("CAUTION: limited candle depth; treat estimates as exploratory.\n")
       }else{
        append("STATUS: NOT RUN\n")
        append(if(!levelsValid)"A valid live-price-to-target/stop setup is unavailable." else "At least 40 completed candles are required.")
       }
       append("\nThese are hypothetical scenarios, not forecasts or guaranteed probabilities. Results depend on historical data, selected barriers and model assumptions.")
      }
      simulationRunning=false
      simulationWorker=null
      selectedSimulation="Monte Carlo Simulation"
     analysisReportText=report
      val mcCacheId=(symbol+"_"+pattern+"_"+tf).replace(Regex("[^A-Za-z0-9_]"),"_")
      getSharedPreferences("pattern_simulation_cache",MODE_PRIVATE).edit().putString(mcCacheId+"_mc",report).apply()
      analysisReportTitle=symbol+" · "+pattern
      analysisReportSymbol=symbol
      analysisReportPattern=pattern
      analysisBullish=bullish
      simulationRunning=false
            if(page=="Pattern Analysis")render("Pattern Analysis")
     }
    } else {
     updateSimulationStage("Running historical walk-forward replay…")
     var patternSpecificSignals=0
    var validStructuralSetups=0
    val result=PatternBacktestEngine.run(simulationBars,horizon,minimumSignalGapBars=horizon,warmupBars=simulationWarmupBars){signalIndex->
     if(!isFreshHistoricalSignal(signalIndex))null else{
      patternSpecificSignals++
      val detection=detectionAt(signalIndex)?:return@run null
      val historicalPrefix=simulationBars.take(signalIndex+1).takeLast(300).mapIndexed{index,bar->
       ChartPatternEngine.Candle(index+1L,bar.open,bar.high,bar.low,bar.close)
      }
      val historicalBullish=PatternMeasuredMoveTargets.isBullishProjection(detection)
      val historicalTrigger=detection.neckline?.takeIf{it.isFinite()&&it>0.0}?:when(detection.pattern){
       ChartPatternEngine.PatternType.BEARISH_RESISTANCE_RETEST->detection.upperBoundary
       ChartPatternEngine.PatternType.BULLISH_SUPPORT_RETEST->detection.lowerBoundary
       ChartPatternEngine.PatternType.BULLISH_TRENDLINE_RETEST,
       ChartPatternEngine.PatternType.BEARISH_TRENDLINE_RETEST->if(historicalBullish)detection.upperBoundary else detection.lowerBoundary
       ChartPatternEngine.PatternType.RISING_WEDGE->detection.lowerBoundary
       ChartPatternEngine.PatternType.FALLING_WEDGE->detection.upperBoundary
       else->if(historicalBullish)detection.upperBoundary else detection.lowerBoundary
      }
      val historicalTarget=PatternMeasuredMoveTargets.calculate(detection,historicalPrefix,historicalTrigger)
      val historicalInvalidation=if(historicalBullish)detection.lowerBoundary else detection.upperBoundary
      val historicalEntry=simulationBars[signalIndex].close
      val levels=historicalTarget?.takeIf{it.isFinite()&&it>0.0}?.let{target->
       if(historicalBullish&&historicalInvalidation<historicalEntry&&target>historicalEntry)
        PatternBacktestEngine.Levels(historicalEntry,historicalInvalidation,target,true)
       else if(!historicalBullish&&target<historicalEntry&&historicalInvalidation>historicalEntry)
        PatternBacktestEngine.Levels(historicalEntry,historicalInvalidation,target,false)
       else null
      }
      if(levels!=null)validStructuralSetups++
      levels
     }
    }
    // AdvancedValidationEngine is the single source of truth for walk-forward evidence.
    updateSimulationStage("Running purged walk-forward, regime and robustness validation…")
    val advancedValidation=AdvancedValidationEngine.evaluate(
     trades=result.trades,bars=simulationBars,horizonBars=horizon,
     baseRoundTripCostPct=0.20,bootstrapIterations=2_000,
     candidateConfigurations=1,seed=(symbol+pattern+tf+"_VALIDATION").hashCode()
    )
    val monteCarlo=null
    runOnUiThread{
     // Persist every unseen holdout sample so evidence pools automatically across stocks.
     // Keep stock-level evidence separate; cards display every available sample, including small samples.
     if(historicalValidation!=null){
      historicalValidation.holdoutByPattern.forEach{(type,metrics)->
       val favourable=metrics.favourableFirst
       val adverse=metrics.adverseFirst
       val sameBar=metrics.sameBar
       val resolved=favourable+adverse+sameBar
       val precision=if(resolved>0)favourable.toDouble()/resolved*100.0 else null
       val key="pattern_hist_rel_"+symbol.lowercase(Locale.US)+"_"+tf.lowercase(Locale.US).replace(" ","_")+"_"+type.name.lowercase(Locale.US)
       if(resolved>0 && precision!=null && precision.isFinite()){
        prefs.edit().putString(key,org.json.JSONObject()
         .put("precision",precision).put("resolved",resolved).put("favourable",favourable)
         .put("adverse",adverse).put("sameBar",sameBar).put("signals",metrics.detections).toString()).apply()
       }else{
        prefs.edit().remove(key).apply()
       }
      }
     }
     val pct= {v:Double?->v?.let{String.format(Locale.US,"%.2f%%",it)}?:"—"}
     val targetPrice=result.suggestedTargetPct?.let{livePrice*(if(bullish)1+it/100.0 else 1-it/100.0)}
     val stopPrice=result.suggestedStopPct?.let{livePrice*(if(bullish)1-it/100.0 else 1+it/100.0)}
     val report=buildString{
      append(symbol).append(" · ").append(pattern).append("\n")
      append(tf).append(" timeframe · ").append(simulationBars.size).append(" completed candles analysed · ")
       .append(rows.firstOrNull()?.optString(0)?.take(10)?: "—").append(" to ")
       .append(rows.lastOrNull()?.optString(0)?.take(10)?: "—").append("\n")
      append("DATA COVERAGE · requested ").append(requestedFrom).append(" to ").append(today)
       .append(" · fetched ").append(candleRows.size).append(" · unique ").append(uniqueCandleRows.size)
       .append(" · analysed ").append(rows.size).append(" · duplicates removed ").append(candleRows.size-uniqueCandleRows.size)
       .append(" · excluded ").append(uniqueCandleRows.size-rows.size).append("\n")
       append("Historical confirmed pattern occurrences: ").append(result.sampleCount).append("\n")
      append("Backtest trades: ").append(result.sampleCount).append("\n")
      append("\nHOW TO READ THIS REPORT")
      append("\nHistorical occurrences = past dates when this same pattern produced a confirmed breakout or breakdown.")
      append("\nWins / losses / time exits = how often the historical setup reached its target first, hit its stop first, or reached the end of the test period without either.")
      append("\nWin rate = wins divided by all resolved trades (wins + losses); time exits are excluded.")
      append("\nFavourable move (MFE) = the largest move in the pattern's direction after the signal. Adverse move (MAE) = the largest move against it before exit.")
      append("\nAverage shows the arithmetic mean; median shows the middle observation and is less affected by unusually large moves.")
      append("\nATR = Average True Range, a measure of typical price movement. ATR-normalised excursions compare moves with volatility rather than raw rupees.")
      append("\nWalk-forward = older occurrences calibrate target/stop distances; later, unseen occurrences test those levels.")
      append("\nMonte Carlo = hybrid 200,000-path simulation: 100,000 paths per model; contiguous historical block resampling preserves short-run return/range clustering, while a separate volatility-scaled statistical model explores additional paths. Both use current ATR regime and identical structural barriers.")
      append("\nRead sample counts first. If the report says insufficient sample, do not treat the percentages or suggested levels as reliable.")
      append("Winning trades: ").append(result.wins).append("\n")
      append("Losing trades: ").append(result.losses).append("\n")
      append("Neutral trades (time exits): ").append(result.unresolved).append("\n")
      append("Total trades: ").append(result.wins+result.losses+result.unresolved).append("\n")
      append("Win rate: ").append(pct(result.winRatePct)).append("\n")
      append("Failure rate (resolved setups): ").append(if(result.wins+result.losses>0)String.format(Locale.US,"%.2f%%",result.losses.toDouble()/(result.wins+result.losses)*100.0) else "—").append("\n")
      append("Average favourable move: ").append(pct(result.averageFavourablePct)).append("\n")
      append("Median favourable move: ").append(pct(result.medianFavourablePct)).append("\n")
      append("Average adverse move: ").append(pct(result.averageAdversePct)).append("\n")
      append("Median adverse move: ").append(pct(result.medianAdversePct)).append("\n")
      append("Average adverse move on failures: ").append(pct(result.averageFailureAdversePct)).append("\n")
      append("Median adverse move on failures: ").append(pct(result.medianFailureAdversePct)).append("\n")
      append("Average historical ATR: ").append(pct(result.averageAtrPct)).append("\n")
      append("Current ATR regime: ").append(pct(result.currentAtrPct)).append("\n")
      append("Median favourable excursion / ATR: ").append(result.medianFavourableAtr?.let{String.format(Locale.US,"%.2f ATR",it)}?:"—").append("\n")
      append("Median adverse excursion / ATR: ").append(result.medianAdverseAtr?.let{String.format(Locale.US,"%.2f ATR",it)}?:"—").append("\n")
      append("Average bars to exit: ").append(result.averageBarsToExit?.let{String.format(Locale.US,"%.1f",it)}?:"—").append("\n\n")
      if(result.sufficientSample && advancedValidation.status != "DATA QUALITY WARNING" && advancedValidation.status != "INSUFFICIENT EVIDENCE"){
       append("Historical favourable-move calibration (diagnostic only): ").append(pct(result.suggestedTargetPct))
       if(targetPrice!=null)append(" (").append(money(targetPrice)).append(")")
       append("\nHistorical adverse-move calibration (diagnostic only; not a stop recommendation or card invalidation): ").append(pct(result.suggestedStopPct))
       if(stopPrice!=null)append(" (").append(money(stopPrice)).append(")")
      }else append("INSUFFICIENT SAMPLE: at least ").append(PatternBacktestEngine.MIN_RELIABLE_SAMPLES).append(" non-overlapping historical occurrences are required before suggesting target / stop distances.")
      append("\n\n════════ PATTERN DETECTOR VALIDATION ════════")
      if (historicalValidation == null) {
       append("\nSTATUS: INSUFFICIENT DATA · At least ").append(simulationWarmupBars+80).append(" completed candles are required, including warm-up.")
      } else {
       append("\nDetector version: ").append(historicalValidation.detectorVersion)
       append("\nValidation window: ").append(validationCandles.size).append(" completed candles · ").append(simulationWarmupBars).append(" warm-up candles excluded · chronological 70/30 split")
       append("\nHoldout events: ").append(historicalValidation.holdout.detections)
       append("\nHoldout sample: ").append(if(historicalValidation.holdoutSufficient) "SUFFICIENT BY EVENT COUNT" else "INSUFFICIENT · exploratory only")
       append("\nPer-pattern unseen holdout results:")
       ChartPatternEngine.PatternType.values().forEach { type ->
        val m = historicalValidation.holdoutByPattern[type] ?: return@forEach
        append("\n").append(type.name.replace('_',' ')).append(" · signals ").append(m.detections)
         .append(" · favourable first ").append(m.favourableFirst)
         .append(" · adverse first ").append(m.adverseFirst)
         .append(" · same-bar ").append(m.sameBar)
         .append(" · unresolved ").append(m.unresolved)
         .append(" · directional precision ")
         .append(m.directionalPrecisionPct?.let { String.format(Locale.US,"%.1f%%",it) } ?: "—")
       }

       append("\n\nQUALITY SCORE CALIBRATION · TRAINING ONLY")
       append("\nStructural Quality Score is unchanged. Reliability is separate and uses the 95% Wilson lower bound.")
       historicalValidation.trainingByScoreBucket.values.forEach { row ->
        append("\n").append(row.bucket).append(" · signals ").append(row.signals)
         .append(" · resolved ").append(row.resolved).append(" · favourable ").append(row.favourable)
         .append(" · adverse ").append(row.adverse).append(" · same-bar ").append(row.ambiguousSameBar)
         .append(" · reliability ").append(row.calibratedReliabilityScore?.toString() ?: "NOT CALIBRATED")
         .append(" · ").append(row.status)
       }
       append("\nUNSEEN HOLDOUT · evaluation only; never refitted")
       historicalValidation.holdoutByScoreBucket.values.forEach { row ->
        append("\n").append(row.bucket).append(" · resolved ").append(row.resolved)
         .append(" · observed precision ").append(row.observedPrecisionPct?.let { String.format(Locale.US, "%.1f%%", it) } ?: "—")
         .append(" · ").append(row.status)
       }
       append("\nA score bucket needs at least 30 resolved TRAINING events before a reliability score is assigned. Same-bar collisions count as failures.")
       append("\nATR-matched baseline holdout precision: ").append(historicalValidation.baselineHoldoutPrecisionPct?.let { String.format(Locale.US, "%.1f%%", it) } ?: "—")
       append("\nPrecision excludes same-bar and unresolved outcomes; results are historical diagnostics, not forecasts.")
       if (!historicalValidation.holdoutSufficient) append("\nWARNING: overall holdout sample is below the minimum; do not treat precision as reliable.")
      }
      append("\n\n════════ UNIFIED WALK-FORWARD VALIDATION ════════")
      append("\nADVANCED VALIDATION STATUS: ").append(advancedValidation.status)
      append("\nEligible / resolved trades: ").append(advancedValidation.eligibleTrades).append(" / ").append(advancedValidation.resolvedTrades)
      append("\nChronological test folds: ").append(advancedValidation.folds.size)
      append("\nThis is the primary validation framework; no separate 20 + 20 calibration gate is applied.")
     append("\nMonte Carlo paths are scenarios, not forecasts or guaranteed probabilities; estimates depend on the historical sample and model assumptions.")
     append("\n\nVolatility adjustment: historical excursions are normalized by ATR at each signal and rescaled to the current ATR regime.")
      append("\nExecution assumptions: next candle open; same-candle target/stop collision counted as stop first; 0.20% estimated round-trip friction.")
      append("\nHistorical data is not a guarantee of future results.")
      if(result.trades.isNotEmpty()){
       append("\n\nRecent simulated occurrences:")
       result.trades.takeLast(8).asReversed().forEach{t->
        append("\n").append(t.signalTimestamp.take(16)).append(" · ").append(t.outcome)
         .append(" · MFE ").append(pct(t.favourablePct)).append(" · MAE ").append(pct(t.adversePct))
          .append(" · Net ").append(pct(t.netReturnPct))
       }
      }
     }
     // Keep the user-facing result focused on decisions and evidence.
     val compactReport=buildString{
      append(symbol).append(" · ").append(pattern).append("\n")
      append(tf).append(" · ").append(simulationBars.size).append(" completed candles · ")
       .append(rows.firstOrNull()?.optString(0)?.take(10)?: "—").append(" to ")
       .append(rows.lastOrNull()?.optString(0)?.take(10)?: "—").append("\n")
      append("DATA COVERAGE · requested ").append(requestedFrom).append(" to ").append(today)
       .append(" · fetched ").append(candleRows.size).append(" · unique ").append(uniqueCandleRows.size)
       .append(" · analysed ").append(rows.size).append(" · duplicates removed ").append(candleRows.size-uniqueCandleRows.size)
       .append(" · excluded ").append(uniqueCandleRows.size-rows.size).append("\n\n")
      append("HISTORICAL PERFORMANCE\n")
      append("Trades: ").append(result.sampleCount).append(" · Wins: ").append(result.wins)
       .append(" · Losses: ").append(result.losses).append(" · Time exits: ").append(result.unresolved).append("\n")
      append("Win rate: ").append(pct(result.winRatePct)).append("\n")
      append("Net expectancy per trade: ").append(pct(result.expectancyPct)).append("\n")
      append("Profit factor: ").append(result.profitFactor?.let{String.format(Locale.US,"%.2f",it)}?:"—").append("\n")
      append("Maximum drawdown: ").append(pct(result.maxDrawdownPct)).append("\n")
      append("Median favourable move: ").append(pct(result.medianFavourablePct))
       .append(" · Median adverse move: ").append(pct(result.medianAdversePct)).append("\n")
      append("Average holding period: ").append(result.averageBarsToExit?.let{String.format(Locale.US,"%.1f candles",it)}?:"—").append("\n\n")
       append("UNIFIED WALK-FORWARD VALIDATION\n")
       append("ADVANCED VALIDATION STATUS: ").append(advancedValidation.status).append("\n")
       append("Eligible / resolved trades: ").append(advancedValidation.eligibleTrades).append(" / ").append(advancedValidation.resolvedTrades).append("\n")
       append("Chronological unseen folds: ").append(advancedValidation.folds.size).append("\n")
       advancedValidation.folds.forEach { fold ->
        append("Fold ").append(fold.number).append(" · train ").append(fold.trainingSamples)
         .append(" · purged ").append(fold.purgedTrainingSamples)
         .append(" · unseen ").append(fold.testSamples)
         .append(" · expectancy ").append(fold.expectancyPct?.let{String.format(Locale.US,"%.3f%%",it)}?:"—").append("\n")
       }
      append("\n\nADVANCED QUANTITATIVE VALIDATION")
      append("\nStatus: ").append(advancedValidation.status)
      append("\nEligible / resolved historical trades: ").append(advancedValidation.eligibleTrades).append(" / ").append(advancedValidation.resolvedTrades)
      append("\nData integrity · duplicate timestamps ").append(advancedValidation.duplicateTimestamps)
       .append(" · invalid candles ").append(advancedValidation.invalidCandles)
       .append(" · chronology ").append(if(advancedValidation.chronologyValid)"valid" else "INVALID")
      append("\nPurged expanding walk-forward · ").append(advancedValidation.folds.size).append(" chronological test folds · embargo ").append(horizon).append(" candles")
      advancedValidation.folds.forEach { fold ->
       append("\nFold ").append(fold.number).append(" · train ").append(fold.trainingSamples)
        .append(" · purged ").append(fold.purgedTrainingSamples)
        .append(" · unseen ").append(fold.testSamples)
        .append(" · win rate ").append(fold.winRatePct?.let{String.format(Locale.US,"%.1f%%",it)}?:"—")
        .append(" · expectancy ").append(fold.expectancyPct?.let{String.format(Locale.US,"%.3f%%",it)}?:"—")
      }
      append("\nResolved win-rate Wilson 95% interval: ")
       .append(advancedValidation.wilsonLowerPct?.let{String.format(Locale.US,"%.1f%%",it)}?:"—")
       .append("–").append(advancedValidation.wilsonUpperPct?.let{String.format(Locale.US,"%.1f%%",it)}?:"—")
      append("\nNet expectancy bootstrap 95% interval (2,000 resamples): ")
       .append(advancedValidation.expectancyBootstrapLowerPct?.let{String.format(Locale.US,"%.3f%%",it)}?:"—")
       .append("–").append(advancedValidation.expectancyBootstrapUpperPct?.let{String.format(Locale.US,"%.3f%%",it)}?:"—")
      append("\nSharpe significance probability (single configuration; no trial deflation): ")
       .append(advancedValidation.deflatedSharpeProbability?.let{String.format(Locale.US,"%.3f",it)}?:"—")
       .append(" · observed per-trade Sharpe ").append(advancedValidation.deflatedSharpe?.let{String.format(Locale.US,"%.3f",it)}?:"—")
      append("\nPBO: ").append(if(advancedValidation.pboAvailable)"candidate matrix supplied" else "NOT ESTIMABLE · one fixed strategy configuration; requires multiple candidate return streams")
      append("\nMARKET REGIME BREAKDOWN")
      advancedValidation.regimes.forEach { regime ->
       append("\n").append(regime.name).append(" · n=").append(regime.samples)
        .append(" · resolved wins/losses ").append(regime.wins).append("/").append(regime.losses)
        .append(" · win rate ").append(regime.winRatePct?.let{String.format(Locale.US,"%.1f%%",it)}?:"—")
        .append(" · expectancy ").append(regime.expectancyPct?.let{String.format(Locale.US,"%.3f%%",it)}?:"—")
      }
      append("\nEXECUTION FRICTION STRESS · assumed round-trip costs")
      advancedValidation.stress.forEach { stress ->
       append("\n").append(String.format(Locale.US,"%.2f%%",stress.roundTripFrictionPct))
        .append(" friction · expectancy ").append(stress.expectancyPct?.let{String.format(Locale.US,"%.3f%%",it)}?:"—")
        .append(" · profit factor ").append(stress.profitFactor?.let{String.format(Locale.US,"%.2f",it)}?:"—")
        .append(" · profitable trades ").append(stress.profitableTrades).append("/").append(advancedValidation.eligibleTrades)
      }
      append("\nInterpretation: bootstrap intervals quantify sampling uncertainty; purging removes training trades whose outcome windows overlap the unseen boundary. Regime and friction results are diagnostics, not forecasts.")
      append("\nPBO remains unavailable until the engine evaluates a genuine multi-configuration return matrix; no proxy score is fabricated.")
      append("\nExecution: next-candle open · gap-aware stop/target fills · stop-first on same-candle collision · 0.20% estimated round-trip costs.")
      if(!result.sufficientSample)append("\nTrade sample below ").append(PatternBacktestEngine.MIN_RELIABLE_SAMPLES).append("; treat results as exploratory.")
      append("\nHistorical results are analytical evidence, not forecasts or trade recommendations.")
     }
     analysisReportText=compactReport
      val historicalCacheId=(symbol+"_"+pattern+"_"+tf).replace(Regex("[^A-Za-z0-9_]"),"_")
      getSharedPreferences("pattern_simulation_cache",MODE_PRIVATE).edit().putString(historicalCacheId+"_historical",compactReport).apply()
      analysisReportTitle=symbol+" · "+pattern
      analysisReportSymbol=symbol
      analysisReportPattern=pattern
      analysisBullish=bullish
      simulationRunning=false
      simulationWorker=null
      selectedSimulation="Historical Simulation"
      render("Pattern Analysis")
    }
    }
   }catch(e:InterruptedException){
    recordAppLog("Pattern simulation cancelled · "+symbol)
    runOnUiThread{simulationRunning=false;simulationWorker=null;simulationProgressMessage="Simulation cancelled";if(page=="Pattern Analysis")render("Pattern Analysis")}
   }catch(e:Exception){
    recordAppLog("Pattern backtest · "+symbol+" · "+(e.message?:e.javaClass.simpleName))
    runOnUiThread{simulationRunning=false;simulationWorker=null;simulationProgressMessage="Simulation failed";toast("Simulation failed safely: "+(e.message?:e.javaClass.simpleName));if(page=="Pattern Analysis")render("Pattern Analysis")}
   }
  }
 }
 private var selectedSimulation="Choose a simulation below."
 @Volatile private var simulationRunning=false
 @Volatile private var simulationWorker:Thread?=null
 private var simulationProgressLabel:TextView?=null
 @Volatile private var simulationProgressMessage="Preparing simulation…"
 private fun updateSimulationStage(message:String){
  simulationProgressMessage=message
  runOnUiThread{simulationProgressLabel?.text=message}
 }
 private fun patternAnalysisPage(){
  heading(analysisReportTitle,"Stock analysis · "+patternTimeframe)
  content.addView(btn("‹  Back",false){render(insightsReturnPage)},LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(10)})
  card("SELECTED STOCK",analysisReportSymbol+" · "+analysisReportPattern)
  analysisChartView?.let{chart->
   val chartHeader=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
   chartHeader.addView(txt(if(analysisChartIsProvisional)"LIVE CANDLE · INTRABAR VIEW" else "COMPLETED-CANDLE CHART",10f,accent,true),LinearLayout.LayoutParams(0,-2,1f).apply{topMargin=dp(10);bottomMargin=dp(6)})
   chartHeader.addView(btn("ⓘ  Status & negation",false){
    val information=when(chart){
     is PatternChartOverlayView->chart.informationText()
     is CandlestickObservationChartView->chart.informationText()
     else->"Pattern lifecycle information is unavailable."
    }
    themedDialog().setTitle(analysisReportSymbol+" · "+analysisReportPattern+" · Details")
     .setMessage(information)
     .setPositiveButton("Got it",null).show()
   })
   content.addView(chartHeader)
   (chart.parent as? android.view.ViewGroup)?.removeView(chart)
   content.addView(chart,LinearLayout.LayoutParams(-1,dp(460)).apply{bottomMargin=dp(12)})
  }
  val cacheId=(analysisReportSymbol+"_"+analysisReportPattern+"_"+patternTimeframe).replace(Regex("[^A-Za-z0-9_]"),"_")
  val store=getSharedPreferences("pattern_simulation_cache",MODE_PRIVATE)
  fun resultPanel(title:String,key:String){
   val report=store.getString(cacheId+"_"+key,null)?:return
   val lines=report.lines()
   fun line(prefix:String)=lines.firstOrNull{it.trimStart().startsWith(prefix)}?.trim().orEmpty()
   fun value(prefix:String)=line(prefix).substringAfter(":","").trim().ifBlank{"—"}
   fun info(){
    val body=android.widget.TextView(this).apply{
     text=report
     textSize=12f
     setTextColor(ink())
     setPadding(dp(14),dp(10),dp(14),dp(10))
     setLineSpacing(dp(2).toFloat(),1f)
     setTextIsSelectable(true)
    }
    val scroll=android.widget.ScrollView(this).apply{
     addView(body)
     isFillViewport=true
    }
    themedDialog()
     .setTitle(title+" · Detailed report")
     .setView(scroll)
     .setPositiveButton("Close",null)
     .show()
   }
   val panel=LinearLayout(this).apply{
    orientation=1
    setPadding(dp(13),dp(11),dp(13),dp(11))
    background=glassPanel(panel(),12)
   }
   val header=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
   header.addView(txt(title+" · SAVED RESULT",11f,accent,true),LinearLayout.LayoutParams(0,-2,1f))
   header.addView(btn("ⓘ  Details",false){info()})
   panel.addView(header)
   panel.addView(txt(analysisReportSymbol+" · "+analysisReportPattern+" · "+patternTimeframe,9f,muted()).apply{setPadding(0,dp(4),0,dp(9))})
   fun metric(label:String,valueText:String,emphasis:Boolean=false){
    val row=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
    row.addView(txt(label,10f,muted()),LinearLayout.LayoutParams(0,-2,1f))
    row.addView(txt(valueText,11f,if(emphasis)accent else ink(),true))
    panel.addView(row,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(5)})
   }
   if(key=="historical"){
    val trades=value("Trades")
    val win=value("Win rate")
    val expectancy=value("Net expectancy per trade")
    val factor=value("Profit factor")
    val drawdown=value("Maximum drawdown")
    val holding=value("Average holding period")
    val grid=LinearLayout(this).apply{orientation=0}
    fun metricCell(label:String,v:String){
     val cell=LinearLayout(this@MainActivity).apply{orientation=1}
     cell.addView(txt(label,9f,muted()))
     cell.addView(txt(v,19f,ink(),true).apply{setPadding(0,dp(2),0,0)})
     grid.addView(cell,LinearLayout.LayoutParams(0,-2,1f))
    }
    metricCell("WIN RATE",win)
    metricCell("NET EXPECTANCY",expectancy)
    panel.addView(grid,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(8)})
    val second=LinearLayout(this).apply{orientation=0}
    fun smallCell(label:String,v:String){
     val cell=LinearLayout(this@MainActivity).apply{orientation=1}
     cell.addView(txt(label,9f,muted()))
     cell.addView(txt(v,12f,ink(),true).apply{setPadding(0,dp(2),0,0)})
     second.addView(cell,LinearLayout.LayoutParams(0,-2,1f))
    }
    smallCell("PROFIT FACTOR",factor)
    smallCell("MAX DRAWDOWN",drawdown)
    panel.addView(second)
    metric("Completed trades",trades.substringBefore(" ·"))
    if(holding!="—")metric("Average holding period",holding)
     val validationStatus=line("ADVANCED VALIDATION STATUS:")
     if(validationStatus.isNotBlank())metric("Advanced validation",validationStatus.substringAfter(":").trim())
     val warning=lines.firstOrNull{it.contains("Trade sample below")||it.contains("ADVANCED VALIDATION STATUS: INSUFFICIENT EVIDENCE")||it.contains("ADVANCED VALIDATION STATUS: DATA QUALITY WARNING")}
    if(warning!=null){
     panel.addView(txt("⚠  "+warning,9f,negative(),true).apply{setPadding(0,dp(9),0,dp(2))})
    }
   }else{
    val outcomes=value("Combined diagnostics · target / stop / unresolved")
    val pcts=outcomes.split("/")
    val terminal=value("Combined terminal P1 / P50 / P99")
    val percentiles=terminal.split("/")
    val agreement=line("MODEL AGREEMENT:").ifBlank{line("MODEL AGREEMENT")}
    val grid=LinearLayout(this).apply{orientation=0}
    fun outcome(label:String,v:String,color:Int){
     val cell=LinearLayout(this@MainActivity).apply{orientation=1}
     cell.addView(txt(label,9f,muted()))
     cell.addView(txt(v.trim(),19f,color,true).apply{setPadding(0,dp(2),0,0)})
     grid.addView(cell,LinearLayout.LayoutParams(0,-2,1f))
    }
    outcome("TARGET",pcts.getOrNull(0)?: "—",positive())
    outcome("STOP",pcts.getOrNull(1)?: "—",negative())
    outcome("UNRESOLVED",pcts.getOrNull(2)?: "—",ink())
    panel.addView(grid,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(8)})
    metric("Expected return (combined models)",value("Combined expected return (equal-weight models)"))
    metric("Median simulated return (P50)",percentiles.getOrNull(1)?: "—")
    metric("P1 / P99 terminal range",(percentiles.getOrNull(0)?: "—")+" / "+(percentiles.getOrNull(2)?: "—"))
    metric("Path counts · target / stop / unresolved",value("Combined outcome counts"))
    val concentration=line("PERCENTILE CONCENTRATION:")
    if(concentration.isNotBlank())panel.addView(txt(concentration,9f,accent,true).apply{setPadding(0,dp(8),0,dp(1))})
    if(agreement.isNotBlank()){
     panel.addView(txt(agreement,10f,accent,true).apply{setPadding(0,dp(9),0,dp(1))})
    }
    panel.addView(txt("Unresolved paths are marked to market at the horizon; they are not target or stop hits.",9f,muted()).apply{setPadding(0,dp(7),0,0)})
   }
   content.addView(panel,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(7);bottomMargin=dp(5)})
  }
  content.addView(txt("SIMULATIONS",12f,accent,true).apply{setPadding(0,dp(12),0,dp(8))})
  if(simulationRunning){
   val runningPanel=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(14),dp(10),dp(14),dp(10));background=glassPanel(panel(),12)}
   runningPanel.addView(android.widget.ProgressBar(this).apply{isIndeterminate=true},LinearLayout.LayoutParams(dp(34),dp(34)).apply{rightMargin=dp(12)})
   val status=LinearLayout(this).apply{orientation=1}
   simulationProgressLabel=txt(simulationProgressMessage,10f,ink(),true)
   status.addView(simulationProgressLabel)
   status.addView(txt("Simulation runs in the background. You can cancel it safely.",9f,muted()))
   runningPanel.addView(status,LinearLayout.LayoutParams(0,-2,1f))
   runningPanel.addView(btn("Cancel",false){simulationWorker?.interrupt();simulationProgressMessage="Cancelling…";simulationProgressLabel?.text=simulationProgressMessage})
   content.addView(runningPanel,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(8)})
  }else simulationProgressLabel=null
  val historical=LinearLayout(this).apply{orientation=1;setPadding(dp(14),dp(12),dp(14),dp(12));background=glassPanel(panel(),14)}
  val historicalHeader=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
  historicalHeader.addView(txt("1. HISTORICAL SIMULATION",13f,ink(),true),LinearLayout.LayoutParams(0,-2,1f))
  historicalHeader.addView(txt(if(historicalSimulationExpanded)"⌃" else "⌄",22f,muted(),true))
  historical.addView(historicalHeader)
  historicalHeader.setOnClickListener{historicalSimulationExpanded=!historicalSimulationExpanded;render("Pattern Analysis")}
  if(historicalSimulationExpanded){
   historical.addView(txt("Past confirmed setups · win rate · MFE/MAE · holding period · walk-forward test.",10f,muted()).apply{setPadding(0,dp(8),0,dp(9))})
   historical.addView(btn(if(simulationRunning&&selectedSimulation=="Historical Simulation")"Running…" else "▶  Run Historical Simulation",true){if(!simulationRunning){selectedSimulation="Historical Simulation";simulationRunning=true;simulationProgressMessage="Starting Historical Simulation…";render("Pattern Analysis");openPatternBacktest(analysisReportSymbol,analysisReportPattern,analysisBullish,"historical")}},LinearLayout.LayoutParams(-1,-2))
  }
  content.addView(historical,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(5)})
  if(historicalSimulationExpanded)resultPanel("Historical Simulation","historical")
  val monte=LinearLayout(this).apply{orientation=1;setPadding(dp(14),dp(12),dp(14),dp(12));background=glassPanel(panel(),14)}
  val monteHeader=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
  monteHeader.addView(txt("2. MONTE CARLO SIMULATION",13f,ink(),true),LinearLayout.LayoutParams(0,-2,1f))
  monteHeader.addView(txt(if(monteCarloSimulationExpanded)"⌃" else "⌄",22f,muted(),true))
  monte.addView(monteHeader)
  monteHeader.setOnClickListener{monteCarloSimulationExpanded=!monteCarloSimulationExpanded;render("Pattern Analysis")}
  if(monteCarloSimulationExpanded){
   monte.addView(txt("40,000 hypothetical paths · 20,000 per model · P1/P5/P50/P95/P99 · CVaR 5%/1%.",10f,muted()).apply{setPadding(0,dp(8),0,dp(9))})
   monte.addView(btn(if(simulationRunning&&selectedSimulation=="Monte Carlo Simulation")"Running…" else "▶  Run Monte Carlo Simulation",true){if(!simulationRunning){selectedSimulation="Monte Carlo Simulation";simulationRunning=true;simulationProgressMessage="Starting Monte Carlo Simulation…";render("Pattern Analysis");openPatternBacktest(analysisReportSymbol,analysisReportPattern,analysisBullish,"monte_carlo")}},LinearLayout.LayoutParams(-1,-2))
  }
  content.addView(monte,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(5)})
  if(monteCarloSimulationExpanded)resultPanel("Monte Carlo Simulation","mc")
  content.addView(txt("Results are saved separately for this stock, pattern and timeframe. Run again only when you want to refresh them. Scenarios are not forecasts.",10f,muted()).apply{setPadding(0,dp(10),0,dp(8))})
 }
 private fun fetchPatternLiveLtp(token:String,instrumentKey:String):Double?{
  val url="https://api.upstox.com/v3/market-quote/ltp?instrument_key="+java.net.URLEncoder.encode(instrumentKey,"UTF-8")
  val request=Request.Builder().url(url).header("Accept","application/json").header("Authorization","Bearer "+token).build()
  http.newCall(request).execute().use{response->
   val body=response.body?.string().orEmpty()
   if(!response.isSuccessful)throw IOException("Pattern chart LTP HTTP "+response.code)
   val data=JSONObject(body).optJSONObject("data")?:return null
   val iterator=data.keys()
   while(iterator.hasNext()){
    val obj=data.optJSONObject(iterator.next())?:continue
    val price=obj.optDouble("last_price",0.0)
    if(price>0.0&&price.isFinite())return price
   }
  }
  return null
 }
 private fun refreshPatternAnalysisLiveQuote(){
  if(page!="Pattern Analysis"||analysisInstrumentKey.isBlank())return
  val token=TokenVault.read(this)?:return
  val key=analysisInstrumentKey
  thread(name="NsePulse-PatternChartQuote"){
   try{
    val price=fetchPatternLiveLtp(token,key)?:return@thread
    runOnUiThread{
     if(page=="Pattern Analysis"&&analysisInstrumentKey==key){
      (analysisChartView as? PatternChartOverlayView)?.updateLatestPrice(price)
     }
    }
   }catch(e:Exception){recordAppLog("Pattern chart live quote · "+(e.message?:e.javaClass.simpleName))}
  }
 }
 private fun encodePatternGeometry(d:ChartPatternEngine.Detection,candles:List<ChartPatternEngine.Candle>):String{
  val points=org.json.JSONArray()
  d.swingPoints.forEach{p->val candle=candles.getOrNull(p.index)?:return@forEach
   points.put(JSONObject().put("timestamp",candle.timestamp).put("price",p.price).put("high",p.isHigh).put("confirmed_timestamp",candles.getOrNull(p.confirmedIndex)?.timestamp?:candle.timestamp))}
  return JSONObject().put("pattern",d.pattern.name).put("direction",d.direction.name).put("status",d.status.name).put("start_timestamp",d.startTimestamp).put("detected_timestamp",d.detectedTimestamp).put("end_timestamp",d.endTimestamp.takeIf{it>0L}?:d.detectedTimestamp).put("upper",d.upperBoundary).put("lower",d.lowerBoundary).put("upper_slope",d.upperSlope).put("lower_slope",d.lowerSlope).put("neckline",d.neckline?:JSONObject.NULL).put("atr",d.atr).put("points",points).toString()
 }
 private fun restorePatternGeometry(setup:PatternTradeSetup,candles:List<ChartPatternEngine.Candle>,tf:String):ChartPatternEngine.Detection?{
  if(setup.savedGeometry.isBlank()||candles.size<2)return null
  return runCatching{
   val g=JSONObject(setup.savedGeometry);val startTs=g.optLong("start_timestamp",0L);val endTs=g.optLong("end_timestamp",g.optLong("detected_timestamp",0L))
   fun idx(ts:Long)=candles.indices.minByOrNull{kotlin.math.abs(candles[it].timestamp-ts)}?:0
   val a=g.optJSONArray("points")?:org.json.JSONArray()
   val points=(0 until a.length()).mapNotNull{i->val p=a.optJSONObject(i)?:return@mapNotNull null;val ts=p.optLong("timestamp",0L);val price=p.optDouble("price",0.0);if(ts<=0||price<=0)return@mapNotNull null;ChartPatternEngine.SwingPoint(idx(ts),price,p.optBoolean("high"),idx(p.optLong("confirmed_timestamp",ts)))}
   if(points.size<2)return@runCatching null
   val type=ChartPatternEngine.PatternType.valueOf(g.getString("pattern"));val direction=ChartPatternEngine.Direction.valueOf(g.getString("direction"))
   val status=when(setup.status){"Breakout"->ChartPatternEngine.Status.BREAKOUT;"Breakdown"->ChartPatternEngine.Status.BREAKDOWN;"Negated"->if(direction==ChartPatternEngine.Direction.BULLISH)ChartPatternEngine.Status.FAILED_BREAKOUT else ChartPatternEngine.Status.FAILED_BREAKDOWN;"Ready to Break Out"->ChartPatternEngine.Status.READY_TO_BREAK_OUT;"Ready to Break Down"->ChartPatternEngine.Status.READY_TO_BREAK_DOWN;else->runCatching{ChartPatternEngine.Status.valueOf(g.optString("status"))}.getOrDefault(ChartPatternEngine.Status.DETECTED)}
   val upper=g.optDouble("upper",0.0);val lower=g.optDouble("lower",0.0);val last=candles.last()
   ChartPatternEngine.Detection(type,direction,status,idx(startTs),idx(endTs),startTs,endTs,upper,lower,if(g.isNull("neckline"))null else g.optDouble("neckline"),last.close,g.optDouble("atr",setup.atr),if(last.close>0)(upper-last.close)/last.close*100 else 0.0,if(last.close>0)(last.close-lower)/last.close*100 else 0.0,if(setup.atr>0)(upper-last.close)/setup.atr else 0.0,if(setup.atr>0)(last.close-lower)/setup.atr else 0.0,"Saved scan-time formation",null,points,qualityScore=setup.qualityScore,timeframe=tf,upperSlope=g.optDouble("upper_slope",0.0),lowerSlope=g.optDouble("lower_slope",0.0),endTimestamp=endTs)
  }.getOrNull()
 }
 private fun openPatternChart(symbol:String,pattern:String,selectedSetup:PatternTradeSetup?=null){
  val token=TokenVault.read(this)
  if(token.isNullOrBlank()){toast("Connect Upstox to view the pattern chart.");return}
  val universe=if(insightsStock?.symbol.equals(symbol,true))"ALL" else patternUniverse
  val tf=patternTimeframe
  val instrumentKey=runCatching{var found:String?=null;prefs.all.keys.filter{it.startsWith("universe_instruments_")}.forEach{key->if(found==null){val a=org.json.JSONArray(prefs.getString(key,"[]")?:"[]");for(i in 0 until a.length()){val o=a.optJSONObject(i)?:continue;if(o.optString("symbol").equals(symbol,true)){found=o.optString("instrument_key");break}}}};found?:insightsStock?.takeIf{it.symbol.equals(symbol,true)}?.instrumentKey}.getOrNull().orEmpty()
  if(instrumentKey.isBlank()){toast("Instrument key unavailable for "+symbol);return}
  toast("Loading completed candles for "+symbol+"…")
  thread(name="NsePulse-PatternChart"){
   try{
    val (unit,interval)=timeframeSpec(tf)
    val today=LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"))
    val from=when(tf){
     "30 Min","1 Hour","2 Hour","4 Hour"->today.minusDays(89)
     "Weekly"->today.minusYears(3)
     "Monthly"->today.minusYears(10)
     else->today.minusYears(3)
    }
    val url="https://api.upstox.com/v3/historical-candle/"+java.net.URLEncoder.encode(instrumentKey,"UTF-8")+"/"+unit+"/"+interval+"/"+today+"/"+from
    val request=Request.Builder().url(url).header("Accept","application/json").header("Authorization","Bearer "+token).build()
    val historicalRows=fetchPatternCandlesWithRetry(request).let{rows->
     (0 until rows.length()).mapNotNull{rows.optJSONArray(it)}
    }
    val now=java.time.OffsetDateTime.now(java.time.ZoneId.of("Asia/Kolkata"))
    // Upstox historical endpoints can lag the current session. Intraday
    // endpoints contain BOTH today's completed bars and the still-forming bar.
    // Merge both feeds first, then split by exact timeframe close boundary.
    val intradayRows=if(tf in listOf("30 Min","1 Hour","2 Hour","4 Hour")){
     val intradayUrl="https://api.upstox.com/v3/historical-candle/intraday/"+
      java.net.URLEncoder.encode(instrumentKey,"UTF-8")+"/"+unit+"/"+interval
     val intradayRequest=Request.Builder().url(intradayUrl).header("Accept","application/json")
      .header("Authorization","Bearer "+token).build()
     val rows=fetchPatternCandlesWithRetry(intradayRequest)
     (0 until rows.length()).mapNotNull{rows.optJSONArray(it)}
    }else emptyList()
    val developingRows=fetchDevelopingPatternRows(token,instrumentKey,tf,now)
    val (completed,openRows)=PatternScanAdapter.splitCompletedAndDevelopingRows(
     historicalRows,intradayRows+developingRows,tf,now
    )
    val batch=PatternScanAdapter.parseCompletedRows(completed,System.currentTimeMillis())
    val provisionalBatch=PatternScanAdapter.parseDevelopingRows(batch,openRows,tf,now)
    val liveLtp=runCatching{fetchPatternLiveLtp(token,instrumentKey)}.getOrNull()
    // Build the active OHLC candle even when the selected pattern does not re-detect intrabar.
    val liveBatch=PatternScanAdapter.applyLivePrice(batch,provisionalBatch,tf,now,liveLtp)
    if(pattern.startsWith("Candlestick ·",true)){
     val observationName=pattern.removePrefix("Candlestick ·").trim()
     val detectedAt=selectedSetup?.signalTimestamp?.takeIf{it>0L}?:batch.candles.lastOrNull()?.timestamp
     val detectedIndex=detectedAt?.let{stamp->batch.candles.indices.minByOrNull{i->kotlin.math.abs(batch.candles[i].timestamp-stamp)}}?:batch.candles.lastIndex
     val multiCandle=observationName.lowercase(Locale.US).let{name->
      when{
       name.contains("morning star")||name.contains("evening star")||name.contains("three white soldiers")||name.contains("three black crows")->3
       name.contains("engulfing")||name.contains("harami")||name.contains("tweezer")||name.contains("inside bar")||name.contains("piercing")||name.contains("dark cloud")->2
       else->1
      }
     }
     val startIndex=(detectedIndex-multiCandle+1).coerceAtLeast(0)
     val chart=CandlestickObservationChartView(
      this,batch.candles,startIndex,detectedIndex,observationName,
      paletteColors().background,paletteColors().card,ink(),muted(),positive(),negative(),accent,paletteColors().divider
     )
     runOnUiThread{
      if(isFinishing)return@runOnUiThread
      analysisReportSymbol=symbol
      analysisReportPattern=observationName
      analysisSelectedSetup=selectedSetup
      analysisBullish=selectedSetup?.direction?.equals("Bullish",true)?:true
      analysisReportTitle=symbol+" · "+observationName
      analysisChartView=chart
      analysisInstrumentKey=instrumentKey
      analysisChartIsProvisional=false
      analysisReportText=chart.informationText()
      render("Pattern Analysis")
     }
     return@thread
    }
    fun matchingDetection(source:PatternScanAdapter.CandleBatch):ChartPatternEngine.Detection?{
     // Resolve the selected scanner formation against the full detector output.
     // PatternScanAdapter.detect() applies the scanner's proximity/display gate;
     // a card that was valid at scan time must still open its chart after price
     // moves farther away from the trigger before the user taps Chart.
     val matches=ChartPatternEngine.detect(source.candles,timeframe=tf,includeAwayFromTrigger=true).filter{d->
      val detectedDirection=when(d.direction){ChartPatternEngine.Direction.BULLISH->"Bullish";ChartPatternEngine.Direction.BEARISH->"Bearish";ChartPatternEngine.Direction.NEUTRAL->if(d.upperDistanceAtr<=d.lowerDistanceAtr)"Bullish" else "Bearish"}
      d.pattern.name.replace('_',' ').equals(pattern,true)&&
       (selectedSetup==null||detectedDirection.equals(selectedSetup.direction,true))
     }
     val target=selectedSetup?.neckline?.takeIf{it.isFinite()&&it>0.0}
     return if(target==null)matches.firstOrNull() else matches.minByOrNull{d->
      val direction=when(d.direction){ChartPatternEngine.Direction.BULLISH->"Bullish";ChartPatternEngine.Direction.BEARISH->"Bearish";ChartPatternEngine.Direction.NEUTRAL->if(d.upperDistanceAtr<=d.lowerDistanceAtr)"Bullish" else "Bearish"}
      val level=d.neckline?:if(direction=="Bullish")d.upperBoundary else d.lowerBoundary
      kotlin.math.abs(level-target)
     }
    }
    // Candle rendering is independent of pattern matching; saved scan-time
    // geometry is authoritative and must not be replaced by a fresh detector pass.
    val showProvisional=liveBatch!=null
    val displayBatch=liveBatch?:provisionalBatch?:batch
    val savedDetection=selectedSetup?.let{restorePatternGeometry(it,displayBatch.candles,tf)}
    val confirmedDetection=if(savedDetection==null)matchingDetection(batch) else null
    val provisionalDetection=if(savedDetection==null&&provisionalBatch!=null)matchingDetection(liveBatch?:provisionalBatch) else null
    val detection=savedDetection?:provisionalDetection?:confirmedDetection?:throw IllegalStateException("Saved formation geometry is unavailable for this older scan. Run a fresh scan once to save chart geometry.")
    runOnUiThread{
     if(isFinishing)return@runOnUiThread
     val lifecyclePatternId=listOf(symbol.uppercase(Locale.US),tf,detection.pattern.name,detection.direction.name,
      detection.startTimestamp.toString()).joinToString("|")
     val lifecycleEvents=loadPatternEventLedger(universe,tf,lifecyclePatternId)
     val chart=PatternChartOverlayView(
      this,displayBatch.candles,detection,dark,
      palette=paletteColors(),
      provisionalCandle=showProvisional,
      completedCandleStatus=savedDetection?.status?:confirmedDetection?.status,
      lifecycleEvents=lifecycleEvents
     ).apply{
      setBackgroundColor(paletteColors().card)
      contentDescription=if(showProvisional)"Live intrabar candle chart; completed-candle pattern status shown separately" else "Confirmed completed OHLC candles with pattern overlays"
     }
     insightsReturnPage=if(insightsStock?.symbol.equals(symbol,true))"Stock Insights" else "Patterns"
     analysisReportSymbol=symbol
     analysisReportPattern=pattern
     analysisSelectedSetup=selectedSetup
     analysisBullish=selectedSetup?.direction?.equals("Bullish",true)?:true
     analysisReportTitle=symbol+" · "+pattern
     analysisChartView=chart
     analysisInstrumentKey=instrumentKey
     analysisChartIsProvisional=showProvisional
     if(analysisReportText.isBlank())analysisReportText="Chart uses completed Upstox candles. Overlays describe detected structure; they are not entry, stop-loss or target recommendations.\n\nRun historical backtest and forward simulation to populate the full report."
     render("Pattern Analysis")
    }
   }catch(e:Exception){
    recordAppLog("Pattern chart · "+symbol+" · "+(e.message?:e.javaClass.simpleName))
    runOnUiThread{toast("Chart unavailable: "+(e.message?:e.javaClass.simpleName).take(130))}
   }
  }
 }

  private var fnoSearchQuery=""
  private var fnoSelectedStock:FnoEquity?=null
  private var fnoLoading=false
  private var fnoStatus="Refresh the NSE F&O universe to load eligible equity derivatives."
  private var fnoExpiries:List<String> = emptyList()
  private var fnoSelectedExpiry=""
  private var fnoChainLoading=false
  private var fnoChainStatus=""
  private var fnoChainRows:org.json.JSONArray=org.json.JSONArray()
  private var fnoPreviousChainRows:org.json.JSONArray?=null
  private var fnoChainLoadedFor=""
  private val fnoKeys=java.util.concurrent.ConcurrentHashMap<String,String>()
  private var fnoLoadedSymbol=""
  private val chainStoreDelegate=lazy {
   FnoChainStore(
    fetchExpiries={symbol->FnoUniverseRepository.fetchOptionExpiries(fnoToken(),fnoKeys.getValue(symbol))},
    fetchChain={symbol,expiry->FnoUniverseRepository.fetchOptionChain(fnoToken(),fnoKeys.getValue(symbol),expiry)},
    snapshotDir=java.io.File(filesDir,"fno_snapshots"),
    onChange={symbol->
     val stock=fnoSelectedStock
     if(stock!=null&&stock.symbol==symbol){
      applyFnoState(stock)
      if(page=="F&O Stock")window.decorView.post{
       if(!isDestroyed&&page=="F&O Stock"&&fnoSelectedStock?.symbol==symbol)render(page)
      }
     }
    }
   )
  }
  private val chainStore:FnoChainStore by chainStoreDelegate
  private fun fnoToken():String=TokenVault.read(this)?.takeIf{it.isNotBlank()}
   ?:error("Connect Upstox in Settings to load live option data.")
  private var fnoUnderlyingContext:OptionsIntelligenceEngine.UnderlyingContext?=null
  private var fnoUnderlyingContextFor=""
  private var fnoUnderlyingContextLoading=false
  private var fnoUnderlyingContextError=""

  private fun loadFnoUnderlyingContext(stock:FnoEquity){
   if(fnoUnderlyingContextFor==stock.symbol||fnoUnderlyingContextLoading)return
   val token=TokenVault.read(this)
   if(token.isNullOrBlank()){fnoUnderlyingContextError="Connect Upstox to load completed multi-timeframe candles.";return}
   fnoUnderlyingContextLoading=true;fnoUnderlyingContextError=""
   thread(name="Fno-Multi-Timeframe-Context"){
    try{
     val today=LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"))
     val key=java.net.URLEncoder.encode(stock.underlyingKey,"UTF-8")
     val now=java.time.OffsetDateTime.now(java.time.ZoneId.of("Asia/Kolkata"))
     data class Frame(val label:String,val unit:String,val interval:Int,val from:LocalDate,val minimum:Int)
     val frames=listOf(
      Frame("Weekly","weeks",1,today.minusYears(3),80),
      Frame("Daily","days",1,today.minusYears(3),200),
      Frame("1 Hour","hours",1,today.minusDays(89),80),
      Frame("30 Min","minutes",30,today.minusDays(89),80)
     )
     val readings=mutableListOf<OptionsIntelligenceEngine.TimeframeReading>()
     var dailySnapshot:TechnicalIndicators.Snapshot?=null
     var selectedPattern:Triple<String,String,String>?=null
     var selectedQuality:Int?=null
     var selectedAsOf=""
     frames.forEach{frame->
      val url="https://api.upstox.com/v3/historical-candle/"+key+"/"+frame.unit+"/"+frame.interval+"/"+today+"/"+frame.from
      val rows=fetchPatternCandlesWithRetry(Request.Builder().url(url).header("Accept","application/json").header("Authorization","Bearer "+token).build())
      val raw=(0 until rows.length()).mapNotNull{rows.optJSONArray(it)}
       .filter{row->PatternTimeframeRules.isCompletedRow(row.optString(0),frame.label,now)}
      val batch=PatternScanAdapter.parseCompletedRows(raw,System.currentTimeMillis())
      if(batch.candles.size<frame.minimum)throw IllegalStateException(frame.label+" returned only "+batch.candles.size+" completed candles; "+frame.minimum+" required.")
      val candles=batch.candles.map{TechnicalIndicators.Candle(it.timestamp.toString(),it.open,it.high,it.low,it.close,it.volume)}
      val closes=candles.map{it.close}
      val e20=TechnicalIndicators.emaSeries(closes,20).lastOrNull()
      val e50=TechnicalIndicators.emaSeries(closes,50).lastOrNull()
      val e200=if(closes.size>=200)TechnicalIndicators.emaSeries(closes,200).lastOrNull() else null
      val close=closes.last()
      val score=when{
       e20!=null&&e50!=null&&e200!=null&&close>e20&&e20>e50&&e50>e200->90
       e20!=null&&e50!=null&&e200!=null&&close<e20&&e20<e50&&e50<e200->10
       e20!=null&&e50!=null&&close>e20&&e20>e50->75
       e20!=null&&e50!=null&&close<e20&&e20<e50->25
       e20!=null&&close>e20->60
       e20!=null&&close<e20->40
       else->50
      }
      val bias=when{score>=60->"Bullish";score<=40->"Bearish";else->"Neutral"}
      readings+=OptionsIntelligenceEngine.TimeframeReading(frame.label,bias,score,batch.candles.last().timestamp.toString(),candles.size)
      if(frame.label=="Daily"){
       dailySnapshot=TechnicalIndicators.snapshot(candles)
       val detections=PatternScanAdapter.detect(stock.symbol,"Daily",batch,close,includeAwayFromTrigger=true)
       val chosen=detections.maxWithOrNull(compareBy<PatternScanAdapter.StockDetection>{
        when(it.detection.status){
         ChartPatternEngine.Status.BREAKOUT,ChartPatternEngine.Status.BREAKDOWN->4
         ChartPatternEngine.Status.READY_TO_BREAK_OUT,ChartPatternEngine.Status.READY_TO_BREAK_DOWN->3
         ChartPatternEngine.Status.DETECTED->2
         else->0
        }
       }.thenBy{it.detection.qualityScore})
       if(chosen!=null){
        val d=chosen.detection
        selectedPattern=Triple(d.pattern.name.lowercase(Locale.US).split('_').joinToString(" "){it.replaceFirstChar{c->c.uppercase()}},
         when(d.direction){ChartPatternEngine.Direction.BULLISH->"Bullish";ChartPatternEngine.Direction.BEARISH->"Bearish";else->"Neutral"},
         PatternScanAdapter.statusLabel(d.status))
        selectedQuality=d.qualityScore;selectedAsOf=batch.candles.last().timestamp.toString()
       }
      }
     }
     val weights=mapOf("Weekly" to 0.25,"Daily" to 0.35,"1 Hour" to 0.20,"30 Min" to 0.20)
     val aggregate=readings.sumOf{it.score* (weights[it.timeframe]?:0.0)}.toInt().coerceIn(0,100)
     val bullish=readings.count{it.bias=="Bullish"};val bearish=readings.count{it.bias=="Bearish"}
     val conflicts=bullish>0&&bearish>0
     val trendLabel=when{
      conflicts->"Mixed multi-timeframe structure · "+bullish+" bullish / "+bearish+" bearish"
      aggregate>=65->"Bullish multi-timeframe alignment"
      aggregate<=35->"Bearish multi-timeframe alignment"
      else->"Neutral / mixed multi-timeframe structure"
     }
     val alignment=when{
      conflicts->"Timeframes conflict · reduce directional conviction"
      bullish==4->"All four timeframes bullish"
      bearish==4->"All four timeframes bearish"
      else->bullish.toString()+" bullish · "+bearish+" bearish · "+(4-bullish-bearish)+" neutral"
     }
     val snap=dailySnapshot?:throw IllegalStateException("Daily indicator snapshot unavailable.")
     val p=selectedPattern
     val context=OptionsIntelligenceEngine.UnderlyingContext(trendLabel,aggregate,snap.rsi14,snap.adx14,snap.macdHistogram,
      p?.first,p?.second,p?.third,selectedQuality,selectedAsOf.ifBlank{today.toString()},"Daily",readings,alignment)
     runOnUiThread{
      fnoUnderlyingContext=context;fnoUnderlyingContextFor=stock.symbol;fnoUnderlyingContextLoading=false
      if(page=="F&O Stock"&&fnoSelectedStock?.symbol==stock.symbol)render("F&O Stock")
     }
    }catch(e:Exception){
     runOnUiThread{
      fnoUnderlyingContextLoading=false;fnoUnderlyingContextFor=stock.symbol
      fnoUnderlyingContextError=e.message?:e.javaClass.simpleName
      if(page=="F&O Stock"&&fnoSelectedStock?.symbol==stock.symbol)render("F&O Stock")
     }
    }
   }
  }

  private fun fnoStocksPage(){
   heading("F&O Stocks","NSE equity derivatives · Options analysis & paper strategies")
   val cached=FnoUniverseRepository.readCache(this)
   val updated=prefs.getLong("nse_fno_universe_updated_at",0L)
   premiumHero("NSE F&O universe","Equity derivatives only · CE + PE contracts",cached.size.toString(),"F&O STOCKS")
   val summary=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
   val liveChainLabel=when{
    fnoChainLoading->"Loading"
    fnoChainRows.length()>0->"Connected"
    fnoChainStatus.startsWith("Option chain unavailable",true)->"Unavailable"
    TokenVault.read(this).isNullOrBlank()->"Connect Upstox"
    else->"Not checked"
   }
   val liveChainColor=when(liveChainLabel){"Connected"->positive();"Unavailable"->negative();else->muted()}
   listOf(Triple("F&O stocks",cached.size.toString(),accent),Triple("Live chain",liveChainLabel,liveChainColor),Triple("Paper only","Enabled",positive())).forEach{item->
    val box=LinearLayout(this).apply{orientation=1;setPadding(dp(10),dp(10),dp(8),dp(10));background=glassPanel(panel(),12)}
    box.addView(txt(item.first.uppercase(Locale.US),8f,muted(),true))
    box.addView(txt(item.second,14f,item.third,true))
    summary.addView(box,LinearLayout.LayoutParams(0,-2,1f).apply{marginEnd=dp(5)})
   }
   content.addView(summary,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(8)})
   content.addView(btn("Paper Trading Portfolio  ›",false){render("Paper Trading")},LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(7)})
   val refresh=btn(if(fnoLoading)"Refreshing F&O universe…" else "↻  Refresh F&O universe",true){
    if(!fnoLoading){
     fnoLoading=true;fnoStatus="Downloading latest NSE instrument master…";render("F&O")
     thread(name="fno-universe-refresh"){
      try{
       val rows=FnoUniverseRepository.fetchCurrentNseFnoUniverse()
       FnoUniverseRepository.cache(this,rows)
       prefs.edit().putLong("nse_fno_universe_updated_at",System.currentTimeMillis()).apply()
       runOnUiThread{fnoLoading=false;fnoStatus=if(rows.isEmpty())"No eligible NSE equity option contracts were found. Check instrument-master schema." else "Updated successfully · "+rows.size+" F&O equities";render("F&O")}
      }catch(e:Exception){
       runOnUiThread{fnoLoading=false;fnoStatus="Refresh failed: "+(e.message?:e.javaClass.simpleName).take(150);render("F&O")}
      }
     }
    }
   }
   refresh.isEnabled=!fnoLoading
   content.addView(refresh,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(6)})
   card("UNIVERSE STATUS",fnoStatus)
   if(updated>0L){
    val stamp=java.time.Instant.ofEpochMilli(updated).atZone(java.time.ZoneId.of("Asia/Kolkata")).format(java.time.format.DateTimeFormatter.ofPattern("dd MMM yyyy · HH:mm"))
    txt("Last updated · "+stamp,9f,muted()).also{content.addView(it)}
   }
   val search=EditText(this).apply{
    hint="Search F&O stock (e.g. SBIN, RELIANCE)";isSingleLine=true;textSize=12f
    setTextColor(ink());setHintTextColor(muted());background=glassPanel(panel(),14)
    setPadding(dp(13),dp(11),dp(13),dp(11));setText(fnoSearchQuery)
    addTextChangedListener(object:android.text.TextWatcher{
     override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
     override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){fnoSearchQuery=s?.toString().orEmpty();renderFnoRows(FnoUniverseRepository.readCache(this@MainActivity))}
     override fun afterTextChanged(s:android.text.Editable?){}
    })
   }
   content.addView(search,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(8);bottomMargin=dp(8)})
   fnoRowsContainer=LinearLayout(this).apply{orientation=1}
   content.addView(fnoRowsContainer)
   renderFnoRows(cached)
  }

  private var fnoRowsContainer:LinearLayout?=null
  private fun openFnoStock(stock:FnoEquity){
   if(fnoSelectedStock?.symbol!=stock.symbol){
    fnoChainRows=org.json.JSONArray()
    fnoPreviousChainRows=null
    fnoExpiries=emptyList()
    fnoSelectedExpiry=""
    fnoChainLoadedFor=""
    fnoChainStatus=""
   }
   fnoSelectedStock=stock
   render("F&O Stock")
  }

  private fun renderFnoRows(stocks:List<FnoEquity>){
   val target=fnoRowsContainer?:return
   target.removeAllViews()
   val filtered=stocks.filter{it.symbol.contains(fnoSearchQuery,true)||it.name.contains(fnoSearchQuery,true)}
   target.addView(txt("F&O STOCK UNIVERSE · "+filtered.size,9f,muted(),true).apply{setPadding(dp(2),dp(5),dp(2),dp(7))})
   if(filtered.isEmpty()){
    target.addView(txt(if(stocks.isEmpty())"No F&O list loaded yet. Tap Refresh F&O universe." else "No matching F&O stocks.",11f,muted()).apply{setPadding(dp(4),dp(12),dp(4),dp(12))})
    return
   }
   filtered.take(250).forEach{stock->
    val item=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(12),dp(11),dp(10),dp(11));background=glassPanel(panel(),12);isClickable=true;isFocusable=true}
    val info=LinearLayout(this).apply{orientation=1}
    info.addView(txt(stock.symbol,12f,ink(),true))
    info.addView(txt("Lot size "+stock.lotSize+" · "+stock.expiries.size+" active expiries",9f,muted()))
    item.addView(info,LinearLayout.LayoutParams(0,-2,1f))
    item.addView(btn("Options  ›",false){openFnoStock(stock)})
    item.setOnClickListener{openFnoStock(stock)}
    target.addView(item,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(6)})
   }
   if(filtered.size>250)target.addView(txt("Showing first 250 results. Use search to find another stock.",9f,muted()))
  }


  /** Pass force=true only from a Refresh or Retry tap. */
  private fun loadFnoChain(stock:FnoEquity,expiry:String?=null,force:Boolean=false){
   fnoKeys[stock.symbol]=stock.underlyingKey
   if(fnoLoadedSymbol!=stock.symbol){
    fnoLoadedSymbol=stock.symbol
    fnoExpiries=emptyList()
    fnoSelectedExpiry=""
    fnoChainRows=org.json.JSONArray()
    fnoPreviousChainRows=null
    fnoChainLoadedFor=""
    fnoChainStatus=""
   }
   if(expiry!=null)fnoSelectedExpiry=expiry
   val requestedExpiry=fnoSelectedExpiry
   val before=chainStore.state(stock.symbol,requestedExpiry)
   val loadedBefore=fnoChainLoadedFor
   chainStore.load(stock.symbol,requestedExpiry,force)
   applyFnoState(stock)
   if(before !is FnoChainStore.State.Loading || fnoChainLoadedFor!=loadedBefore){
    val requestedSymbol=stock.symbol
    window.decorView.post{
     if(!isDestroyed&&page=="F&O Stock"&&fnoSelectedStock?.symbol==requestedSymbol)render(page)
    }
   }
  }

  /** Copies store state into the variables the existing screens already read. */
  private fun applyFnoState(stock:FnoEquity){
   val state=chainStore.state(stock.symbol,fnoSelectedExpiry)
   val chain=(state as? FnoChainStore.State.Ready)?.chain
   val stale=when(state){
    is FnoChainStore.State.Loading->state.last
    is FnoChainStore.State.Failed->state.last
    else->null
   }
   fnoChainLoading=state is FnoChainStore.State.Loading
   fnoChainRows=chain?.rows?:stale?.rows?:org.json.JSONArray()
   fnoPreviousChainRows=chain?.previousRows?:stale?.previousRows
   if(chain!=null){
    fnoExpiries=chain.expiries
    fnoSelectedExpiry=chain.expiry
   }
   fnoChainLoadedFor=when{
    chain!=null->stock.symbol+"|"+chain.expiry
    state is FnoChainStore.State.Failed->stock.symbol+"|"+fnoSelectedExpiry
    else->""
   }
   fnoChainStatus=when(state){
    is FnoChainStore.State.Ready->"Chain loaded · "+state.chain.rows.length()+" strikes"
    is FnoChainStore.State.Loading->if(stale!=null)"Refreshing option chain · showing last snapshot" else "Loading option chain…"
    is FnoChainStore.State.Failed->"Option chain unavailable: "+state.message
    else->""
   }
  }

  private fun fnoCompact(value:Double):String=when{
   value>=10000000->String.format(Locale.US,"%.2fCr",value/10000000.0)
   value>=100000->String.format(Locale.US,"%.2fL",value/100000.0)
   value>=1000->String.format(Locale.US,"%.1fK",value/1000.0)
   else->String.format(Locale.US,"%.0f",value)
  }

  private fun fnoStockDetailPage(){
   val stock=fnoSelectedStock
   if(stock==null){render("F&O");return}
   if(fnoUnderlyingContextFor!=stock.symbol&&!fnoUnderlyingContextLoading)loadFnoUnderlyingContext(stock)
   content.addView(btn("←  F&O Stocks",false){render("F&O")})
   heading(stock.symbol,"NSE equity options · Lot size "+stock.lotSize)
   val expectedKey=stock.symbol+"|"+fnoSelectedExpiry
   if(fnoChainLoadedFor!=expectedKey&&!fnoChainLoading)loadFnoChain(stock)
   val chain=fnoChainRows
   PaperTradingRepository.updateMarks(this,stock.symbol,chain)
   val spot=chain.optJSONObject(0)?.optDouble("underlying_spot_price",0.0)?:0.0
   premiumHero(stock.symbol+" Options Analysis","Live Upstox option chain · "+(if(spot>0)money(spot) else "spot loading"),chain.length().toString(),"STRIKES")
   val chainStateText=when{
    fnoChainLoading->"Loading option chain from Upstox…"
    chain.length()>0->"Connected · "+chain.length()+" strikes · "+fnoSelectedExpiry
    fnoChainStatus.isNotBlank()->fnoChainStatus
    else->"Waiting for option-chain data."
   }
   card("LIVE OPTION CHAIN",chainStateText)

   val expiryPanel=LinearLayout(this).apply{orientation=1;setPadding(dp(11),dp(8),dp(11),dp(8));background=glassPanel(panel(),12)}
   expiryPanel.addView(txt("EXPIRY DATE",9f,muted(),true))
   val expiryLabels=if(fnoExpiries.isEmpty())listOf(if(fnoChainLoading)"Loading expiries…" else "No expiry dates") else fnoExpiries
   val expirySpinner=Spinner(this,Spinner.MODE_DROPDOWN).apply{
    stylePaletteSpinner(this);adapter=compactSpinnerAdapter(expiryLabels)
    isEnabled=fnoExpiries.isNotEmpty()&&!fnoChainLoading
    setSelection(fnoExpiries.indexOf(fnoSelectedExpiry).coerceAtLeast(0))
    onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
     override fun onNothingSelected(parent:AdapterView<*>?){}
     override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long){
      val value=fnoExpiries.getOrNull(position)?:return
      if(value!=fnoSelectedExpiry){fnoSelectedExpiry=value;fnoChainLoadedFor="";loadFnoChain(stock,value)}
     }
    }
   }
   expiryPanel.addView(expirySpinner)
   content.addView(expiryPanel,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(7)})
   content.addView(btn(if(fnoChainLoading)"Refreshing option chain…" else "↻  Refresh option chain",true){
    if(!fnoChainLoading){fnoChainLoadedFor="";loadFnoChain(stock,fnoSelectedExpiry.ifBlank{null},force=true)}
   },LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(6)})
   card("LIVE DATA STATUS",fnoChainStatus.ifBlank{"Waiting for Upstox option-chain data."})

   if(chain.length()>0){
    var totalCallOi=0.0;var totalPutOi=0.0
    var maxCallOi=0.0;var maxPutOi=0.0;var maxCallStrike=0.0;var maxPutStrike=0.0
    val sorted=(0 until chain.length()).mapNotNull{chain.optJSONObject(it)}.sortedBy{it.optDouble("strike_price")}
    sorted.forEach{row->
     val strike=row.optDouble("strike_price",0.0)
     val callOi=row.optJSONObject("call_options")?.optJSONObject("market_data")?.optDouble("oi",0.0)?:0.0
     val putOi=row.optJSONObject("put_options")?.optJSONObject("market_data")?.optDouble("oi",0.0)?:0.0
     totalCallOi+=callOi;totalPutOi+=putOi
     if(callOi>maxCallOi){maxCallOi=callOi;maxCallStrike=strike}
     if(putOi>maxPutOi){maxPutOi=putOi;maxPutStrike=strike}
    }
    val pcr=if(totalCallOi>0)totalPutOi/totalCallOi else 0.0
    val metricRow=LinearLayout(this).apply{orientation=0}
    listOf(Triple("PCR",if(pcr>0)String.format(Locale.US,"%.2f",pcr) else "—",accent),Triple("CALL OI",fnoCompact(totalCallOi),negative()),Triple("PUT OI",fnoCompact(totalPutOi),positive())).forEach{metric->
     val box=LinearLayout(this).apply{orientation=1;setPadding(dp(9),dp(9),dp(6),dp(9));background=glassPanel(panel(),11)}
     box.addView(txt(metric.first,8f,muted(),true));box.addView(txt(metric.second,13f,metric.third,true))
     metricRow.addView(box,LinearLayout.LayoutParams(0,-2,1f).apply{marginEnd=dp(5)})
    }
    content.addView(metricRow,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(7)})
    card("OPEN INTEREST LEVELS","Highest Call OI · "+money(maxCallStrike)+" ("+fnoCompact(maxCallOi)+")\nHighest Put OI · "+money(maxPutStrike)+" ("+fnoCompact(maxPutOi)+")")
    val insightReport=OptionChainAnalysisEngine.analyse(chain,fnoPreviousChainRows,spot,fnoSelectedExpiry)
    heading("OPTIONS INTELLIGENCE","Quick read first · full calculations available on demand")
    val insightSummary=LinearLayout(this).apply{
     orientation=1;setPadding(dp(12),dp(10),dp(12),dp(10));background=glassPanel(panel(),15)
    }
    insightSummary.addView(txt("OPTION POSITIONING · "+insightReport.bias,13f,ink(),true))
    insightSummary.addView(txt("PCR "+String.format(Locale.US,"%.2f",pcr)+" · Call OI "+fnoCompact(totalCallOi)+" · Put OI "+fnoCompact(totalPutOi),10f,muted()).apply{setPadding(0,dp(4),0,dp(4))})
    insightSummary.addView(txt(insightReport.expectedRange.lineSequence().firstOrNull().orEmpty(),9f,accent,true))
    insightSummary.addView(btn("View detailed OI, levels & scenarios",false){
     themedDialog().setTitle(stock.symbol+" · Options positioning")
      .setMessage("QUICK INTERPRETATION\n"+insightReport.marketView+
       "\n\nOI BUILD-UP & UNWINDING\n"+insightReport.positioning+
       "\n\nSUPPORT & RESISTANCE\n"+insightReport.levels+
       "\n\nSCENARIO ANALYSIS\n"+insightReport.scenarios+
       "\n\nLIMITATIONS\n"+insightReport.caveats)
      .setPositiveButton("Close",null).show()
    },LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(6)})
    content.addView(insightSummary,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(8)})
    val underlyingContext=fnoUnderlyingContext.takeIf{fnoUnderlyingContextFor==stock.symbol}
    val underlyingCard=LinearLayout(this).apply{
     orientation=1;setPadding(dp(12),dp(10),dp(12),dp(10));background=glassPanel(panel(),14)
    }
    underlyingCard.addView(txt("MULTI-TIMEFRAME UNDERLYING CONTEXT",11f,ink(),true))
    val trendSummary=when{
     fnoUnderlyingContextLoading->"Loading completed Weekly, Daily, 1H and 30M candles…"
     underlyingContext!=null->underlyingContext.trendLabel
     fnoUnderlyingContextError.isNotBlank()->"Analysis unavailable: "+fnoUnderlyingContextError
     else->"Underlying technical context is not available yet."
    }
    underlyingCard.addView(txt(trendSummary,10f,muted()).apply{setPadding(0,dp(4),0,dp(5))})
    if(underlyingContext!=null){
     underlyingContext.timeframeReadings.forEach{frame->
      val color=when(frame.bias){"Bullish"->positive();"Bearish"->negative();else->muted()}
      underlyingCard.addView(txt(frame.timeframe+"  ·  "+frame.bias+"  ·  "+frame.score+"/100  ·  "+frame.candleCount+" candles",9f,color,true).apply{setPadding(0,dp(3),0,dp(1))})
     }
     underlyingCard.addView(txt(underlyingContext.alignmentLabel,9f,accent,true).apply{setPadding(0,dp(5),0,dp(2))})
    }
    if(underlyingContext!=null){
     underlyingCard.addView(txt("Momentum · RSI "+(underlyingContext.rsi14?.let{String.format(Locale.US,"%.1f",it)}?:"—")+" · ADX "+(underlyingContext.adx14?.let{String.format(Locale.US,"%.1f",it)}?:"—"),9f,muted()))
     underlyingCard.addView(txt("Chart pattern · "+(underlyingContext.patternName?: "None detected")+" · "+(underlyingContext.patternDirection?: "No directional bias")+" · "+(underlyingContext.patternStatus?: "—")+" · "+underlyingContext.patternTimeframe,9f,accent,true).apply{setPadding(0,dp(4),0,0)})
     underlyingCard.addView(btn("Why this pattern label?",false){
      themedDialog().setTitle("Daily chart-pattern interpretation")
       .setMessage(buildString{
        val direction=underlyingContext.patternDirection?: "Neutral"
        val status=underlyingContext.patternStatus?: "Unavailable"
        append("Pattern: ").append(underlyingContext.patternName?: "None")
        append("\nDirection: ").append(direction)
        append("\nStatus: ").append(status)
        append("\nTimeframe: ").append(underlyingContext.patternTimeframe)
        append("\n\nThe timeframe scores measure EMA/price trend alignment. Pattern direction is a separate price-structure test.")
        if(direction.equals("Bearish",true)&&status.contains("detected",true)){
         append("\n\nINTERPRETATION · Bullish EMA trend, but a bearish reversal structure is detected. This is not a confirmed breakdown. Confirmation requires a completed Daily candle to close below the pattern neckline.")
         append("\n\nTRADE DECISION · Trend and pattern conflict. The system should withhold a high-conviction bullish recommendation until price resolves this conflict.")
        }else{
         append("\n\nA detected pattern is a structural observation. It becomes a confirmed breakout/breakdown only after the selected timeframe candle closes beyond its trigger.")
        }
       })       .setPositiveButton("Close",null).show()
     })
    }
    content.addView(underlyingCard,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(8)})
    if(fnoUnderlyingContextError.isNotBlank())content.addView(btn("Retry underlying analysis",false){fnoUnderlyingContextFor="";fnoUnderlyingContextError="";loadFnoUnderlyingContext(stock)})
    // New explainable F&O decision layer. Evidence score is not a win probability.
    val decisionHorizon=runCatching{FnoDecisionEngine.Horizon.valueOf(prefs.getString("fno_decision_horizon","INTRADAY")?: "INTRADAY")}.getOrDefault(FnoDecisionEngine.Horizon.INTRADAY)
    val decisionContext=FnoDecisionEngine.CandleContext(
     trendScore=underlyingContext?.trendScore?.toDouble(),
     momentumScore=underlyingContext?.rsi14?.let{(50.0+(it-50.0)*1.15).coerceIn(0.0,100.0)},
     volumeConfirmation=null,
     sectorScore=null,
     indexScore=null
    )
    val decisionReport=runCatching{
     FnoDecisionEngine.analyse(chain,spot,decisionHorizon,decisionContext,fnoPreviousChainRows)
    }.getOrNull()
    heading("F&O DECISION INTELLIGENCE","Explainable evidence · separate intraday and positional views")
    val horizonRow=LinearLayout(this).apply{orientation=0}
    listOf(FnoDecisionEngine.Horizon.INTRADAY,FnoDecisionEngine.Horizon.POSITIONAL).forEach{h->
     val active=h==decisionHorizon
     horizonRow.addView(btn(if(active)"✓ "+h.name else h.name.replace("_"," "),active){
      prefs.edit().putString("fno_decision_horizon",h.name).apply()
      render("F&O Stock")
     },LinearLayout.LayoutParams(0,-2,1f).apply{marginEnd=dp(5)})
    }
    content.addView(horizonRow,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(6)})
    if(decisionReport==null){
     card("DECISION ENGINE","Unable to calculate the report from the current chain. Refresh the option chain and retry.")
    }else{
     val directionColor=when(decisionReport.direction){
      FnoDecisionEngine.Direction.BULLISH->positive()
      FnoDecisionEngine.Direction.BEARISH->negative()
      else->accent
     }
     val decisionCard=LinearLayout(this).apply{orientation=1;setPadding(dp(12),dp(11),dp(12),dp(11));background=glassPanel(panel(),14)}
     decisionCard.addView(txt(decisionReport.direction.name.replace("_"," "),15f,directionColor,true))
     decisionCard.addView(txt("Evidence score · "+(decisionReport.evidenceScore?.let{"$it/100"}?:"Unavailable")+"   ·   Coverage "+decisionReport.dataCoverage+"/6",10f,muted(),true).apply{setPadding(0,dp(4),0,dp(6))})
     decisionCard.addView(txt("Support · "+(decisionReport.support?.let{money(it)}?:"—")+"    Resistance · "+(decisionReport.resistance?.let{money(it)}?:"—"),10f,ink(),true))
     decisionCard.addView(txt("Evidence score is not probability of profit. Direction is withheld when independent evidence is insufficient or conflicting.",9f,muted()).apply{setPadding(0,dp(5),0,dp(5))})
     decisionReport.explanation.forEach{decisionCard.addView(txt("• "+it,9f,muted()).apply{setPadding(0,dp(2),0,dp(1))})}
     if(decisionReport.scenarios.isNotEmpty()){
      decisionCard.addView(txt("VOLATILITY SCENARIOS",10f,ink(),true).apply{setPadding(0,dp(7),0,dp(3))})
      decisionReport.scenarios.forEach{scenario->
       decisionCard.addView(txt(scenario.label+" · "+money(scenario.low)+" – "+money(scenario.high),9f,accent,true))
      }
     }else decisionCard.addView(txt("Price scenarios unavailable · ATR / realised volatility not yet supplied by the current candle adapter.",9f,muted()).apply{setPadding(0,dp(5),0,dp(2))})
     if(decisionReport.contracts.isNotEmpty()){
      decisionCard.addView(txt("LIQUID CONTRACT SHORTLIST",10f,ink(),true).apply{setPadding(0,dp(7),0,dp(3))})
      decisionReport.contracts.forEach{contract->
       decisionCard.addView(txt(contract.strike.toInt().toString()+" "+contract.right+" · "+contract.moneyness+" · LTP "+money(contract.ltp)+" · score "+contract.score+"/100",9f,ink(),true))
       decisionCard.addView(txt("IV "+String.format(Locale.US,"%.1f",contract.iv)+" · Vol "+fnoCompact(contract.volume)+" · OI "+fnoCompact(contract.oi)+" · spread "+(contract.spreadPct?.let{String.format(Locale.US,"%.1f%%",it)}?:"unavailable"),8f,muted()))
      }
     }else decisionCard.addView(txt("No directional contract shortlist · neutral, conflicted or insufficient evidence.",9f,muted()).apply{setPadding(0,dp(5),0,dp(2))})
     if(decisionReport.positioning.isNotEmpty()){
      decisionCard.addView(btn("Inspect strike-level OI and price evidence",false){
       val detail=decisionReport.positioning.joinToString("\n"){e->
        String.format(Locale.US,"%.0f %s · %s · OI %.0f → %.0f · premium %.2f → %.2f · confidence %.0f%%",e.strike,e.right,e.signal.name.replace("_"," "),e.previousOi,e.oi,e.previousPremium,e.premium,e.confidence*100)
       }
       themedDialog().setTitle("Strike positioning · "+stock.symbol).setMessage(detail).setPositiveButton("Close",null).show()
      })
     }
     if(decisionReport.warnings.isNotEmpty()){
      decisionCard.addView(txt("DATA QUALITY & LIMITATIONS",9f,ink(),true).apply{setPadding(0,dp(7),0,dp(3))})
      decisionReport.warnings.forEach{decisionCard.addView(txt("• "+it,8f,muted()).apply{setPadding(0,dp(1),0,dp(1))})}
     }
     content.addView(decisionCard,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(8)})
    }
    val recommendations=OptionsIntelligenceEngine.recommend(chain,spot,stock.lotSize,underlyingContext)
    heading("SYSTEM-GENERATED STRATEGIES","Strategy bias reflects alignment; underlying trend and option flow are shown separately")
    if(recommendations.isEmpty()){
     val patternBearish=underlyingContext?.patternDirection.equals("Bearish",true)
     val patternDetected=underlyingContext?.patternStatus?.contains("detected",true)==true
     val trendBullish=(underlyingContext?.trendScore?:50)>=60
     val message=when{
      trendBullish&&patternBearish&&patternDetected->
       "Bullish EMA alignment and bullish OI positioning are supportive, but the Daily chart has a bearish pattern warning. It is detected, not confirmed. The engine is withholding a directional bullish trade until price resolves this conflict. No alternative structure passed current premium, liquidity and payoff checks."
      trendBullish&&patternBearish->
       "Underlying trend and bearish chart structure disagree. The system is withholding a directional trade. Current option quotes also failed strategy construction or payoff checks."
      else->
       "No strategy passed current quote, strike-availability and expiry-payoff checks. This is not a bullish trade signal; review premiums and refresh the option chain."
     }
     card("NO TRADE · SETUP FILTERED",message)
    }
    recommendations.forEach{rec->
     val panel=LinearLayout(this).apply{orientation=1;setPadding(dp(12),dp(10),dp(12),dp(10));background=glassPanel(panel(),13)}
     panel.addView(txt(rec.name+" · "+rec.bias,12f,ink(),true))
     panel.addView(txt(if(rec.bias.contains("conflicting",true))"Underlying trend and option flow disagree. Wait for confirmation." else rec.rationale.lineSequence().firstOrNull().orEmpty(),10f,muted()))
     panel.addView(txt("Evidence score "+rec.score+"/100",9f,accent,true))
     panel.addView(btn("Review & paper trade",true){
      themedDialog().setTitle(rec.name+" · "+stock.symbol)
       .setMessage(OptionsIntelligenceEngine.describe(rec.strategy,spot)+"\n\n"+rec.rationale+"\n\nLiquidity · "+rec.liquidityNote+"\n"+rec.payoffNote+"\n\n"+rec.riskNote+"\n\nSystem-generated scenario, not a guaranteed signal.")
       .setPositiveButton("Add to paper trading"){_,_-> 
        val position=PaperTradingRepository.open(this,stock.symbol,fnoSelectedExpiry,rec.name,rec.strategy)
        if(position==null)toast("Insufficient virtual capital for estimated risk reserve.")
        else{toast("Paper position opened · "+position.id.take(8));render("Paper Trading")}
       }.setNegativeButton("Cancel",null).show()
     })
     content.addView(panel,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(7)})
    }
    content.addView(btn("Select my own option · strike / CE-PE / buy-sell",false){openCustomOptionTradeDialog(stock,chain,spot)})
    heading("Option Chain","Call and put quotes · "+fnoSelectedExpiry)
    val header=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(5),dp(7),dp(5),dp(7));background=glassPanel(panel(),9)}
    header.addView(txt("CALL · LTP / OI / IV",8f,negative(),true),LinearLayout.LayoutParams(0,-2,1f))
    header.addView(txt("STRIKE",9f,ink(),true),LinearLayout.LayoutParams(dp(62),-2))
    header.addView(txt("PUT · LTP / OI / IV",8f,positive(),true),LinearLayout.LayoutParams(0,-2,1f))
    content.addView(header)
    sorted.forEach{row->
     val strike=row.optDouble("strike_price",0.0)
     val call=row.optJSONObject("call_options")
     val put=row.optJSONObject("put_options")
     val callMarket=call?.optJSONObject("market_data")
     val putMarket=put?.optJSONObject("market_data")
     val callGreek=call?.optJSONObject("option_greeks")
     val putGreek=put?.optJSONObject("option_greeks")
     fun side(m:org.json.JSONObject?,g:org.json.JSONObject?):String{
      if(m==null)return "—"
      val ltp=m.optDouble("ltp",0.0);val oi=m.optDouble("oi",0.0);val iv=g?.optDouble("iv",0.0)?:0.0
      return String.format(Locale.US,"%.2f\n%s / %.1f%%",ltp,fnoCompact(oi),iv)
     }
     val rowView=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(5),dp(8),dp(5),dp(8));background=glassPanel(panel(),8)}
     rowView.addView(txt(side(callMarket,callGreek),8f,ink()),LinearLayout.LayoutParams(0,-2,1f))
     rowView.addView(txt(String.format(Locale.US,"%.0f",strike),10f,if(spot>0&&kotlin.math.abs(strike-spot)<0.01)accent else ink(),true).apply{gravity=Gravity.CENTER},LinearLayout.LayoutParams(dp(62),-2))
     rowView.addView(txt(side(putMarket,putGreek),8f,ink()),LinearLayout.LayoutParams(0,-2,1f))
     content.addView(rowView,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(3)})
    }
    card("GREEKS & DATA NOTES","Upstox option-chain response includes IV, Delta, Gamma, Theta and Vega per contract where supplied. Values are displayed from the selected live expiry; missing provider fields are shown as unavailable.")
   }else if(!fnoChainLoading){
    card("OPTION CHAIN","No live chain is available. Check the Upstox token, F&O subscription permissions and selected expiry, then refresh.")
   }
   heading("OPTIONS INTELLIGENCE","Defined-risk strategy analysis · Historical expired-option validation")
   content.addView(btn("Strategy Lab  ›",true){openOptionsStrategyLab(stock,chain,spot)})
   content.addView(btn("Options Research Lab  ›",false){openOptionsHistoricalBacktest(stock,chain,spot)})
   content.addView(btn("Select CE / PE · Buy or Sell  ›",true){openCustomOptionTradeDialog(stock,chain,spot)})
   content.addView(btn("View Paper Trading Portfolio  ›",false){render("Paper Trading")})
   card("DATA ACCESS","Expired option contracts and candles require Upstox Plus API access. No synthetic option prices are used. Paper analysis only · no orders placed.")
  }



  private fun openPaperTradeDialog(stock:FnoEquity,chain:org.json.JSONArray,spot:Double){
   if(chain.length()==0||spot<=0){toast("Load a live option chain before placing a paper trade.");return}
   val names=listOf("Long Call","Long Put","Bull Call Spread","Bear Put Spread","Long Straddle","Long Strangle","Iron Condor")
   val strategySpinner=Spinner(this,Spinner.MODE_DROPDOWN).apply{stylePaletteSpinner(this);adapter=compactSpinnerAdapter(names)}
   val lots=EditText(this).apply{hint="Lots";inputType=InputType.TYPE_CLASS_NUMBER;setText("1");setTextColor(ink());setSingleLine(true)}
   val box=LinearLayout(this).apply{orientation=1;setPadding(dp(14),dp(8),dp(14),dp(4));addView(txt("STRATEGY",9f,muted(),true));addView(strategySpinner);addView(txt("LOTS",9f,muted(),true));addView(lots);addView(txt("Paper fill uses current option LTP. No broker order is sent.",10f,muted()))}
   val dialog=themedDialog().setTitle(stock.symbol+" · Paper Trade").setView(box).setPositiveButton("Place paper trade",null).setNegativeButton("Cancel",null).create()
   dialog.setOnShowListener{dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
    val count=(lots.text.toString().toIntOrNull()?:1).coerceIn(1,100);val name=names[strategySpinner.selectedItemPosition]
    val strategy=OptionsIntelligenceEngine.buildStrategy(name,chain,spot,stock.lotSize,count)
    if(strategy==null){toast("Live premiums or required strikes are unavailable.");return@setOnClickListener}
    if(!OptionsIntelligenceEngine.isEconomicallyViable(strategy)){
     themedDialog().setTitle("Strategy rejected").setMessage(OptionsIntelligenceEngine.describe(strategy,spot))
      .setPositiveButton("OK",null).show()
     return@setOnClickListener
    }
    val position=PaperTradingRepository.open(this,stock.symbol,fnoSelectedExpiry,name,strategy)
    if(position==null){toast("Insufficient virtual capital for the estimated risk reserve.");return@setOnClickListener}
    dialog.dismiss();toast("Paper position opened · "+position.id.take(8));render("Paper Trading")
   }}
   dialog.show()
  }

  private fun openCustomOptionTradeDialog(stock:FnoEquity,chain:org.json.JSONArray,spot:Double){
   if(chain.length()==0||spot<=0){toast("Load a live option chain first.");return}
   val rows=(0 until chain.length()).mapNotNull{chain.optJSONObject(it)}.sortedBy{it.optDouble("strike_price")}
   val strikes=rows.map{it.optDouble("strike_price")}
   val strikeSpinner=Spinner(this,Spinner.MODE_DROPDOWN).apply{stylePaletteSpinner(this);adapter=compactSpinnerAdapter(strikes.map{"₹"+String.format(Locale.US,"%.2f",it)})}
   val rightSpinner=Spinner(this,Spinner.MODE_DROPDOWN).apply{stylePaletteSpinner(this);adapter=compactSpinnerAdapter(listOf("CE · Call","PE · Put"))}
   val actionSpinner=Spinner(this,Spinner.MODE_DROPDOWN).apply{stylePaletteSpinner(this);adapter=compactSpinnerAdapter(listOf("BUY","SELL"))}
   val lots=EditText(this).apply{hint="Number of lots";inputType=InputType.TYPE_CLASS_NUMBER;setText("1");setTextColor(ink())}
   val box=LinearLayout(this).apply{orientation=1;setPadding(dp(14),dp(8),dp(14),dp(4))
    addView(txt("STRIKE",9f,muted(),true));addView(strikeSpinner)
    addView(txt("OPTION TYPE",9f,muted(),true));addView(rightSpinner)
    addView(txt("ACTION",9f,muted(),true));addView(actionSpinner)
    addView(txt("LOTS",9f,muted(),true));addView(lots)
    addView(txt("Paper execution uses the current displayed LTP. SELL risk reserve is an estimate, not exchange/broker margin. No live orders are sent.",10f,muted()))
   }
   val dialog=themedDialog().setTitle(stock.symbol+" · Custom option paper trade").setView(box).setPositiveButton("Review trade",null).setNegativeButton("Cancel",null).create()
   dialog.setOnShowListener{dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
    val row=rows.getOrNull(strikeSpinner.selectedItemPosition)?:return@setOnClickListener
    val strike=row.optDouble("strike_price")
    val right=if(rightSpinner.selectedItemPosition==0)"CE" else "PE"
    val action=actionSpinner.selectedItem.toString()
    val count=(lots.text.toString().toIntOrNull()?:1).coerceIn(1,100)
    val side=if(right=="CE")"call_options" else "put_options"
    val market=row.optJSONObject(side)?.optJSONObject("market_data")
    val ltp=market?.optDouble("ltp",0.0)?:0.0
    val quote=if(action=="BUY")market?.optDouble("ask_price",0.0)?:0.0 else market?.optDouble("bid_price",0.0)?:0.0
    val premium=quote.takeIf{it>0&&it.isFinite()}?:ltp
    if(premium<=0||!premium.isFinite()){toast("Selected contract has no valid live premium.");return@setOnClickListener}
    val strategy=OptionsStrategy("Custom "+action+" "+right+" "+String.format(Locale.US,"%.0f",strike),
     listOf(OptionsLeg(right,action,strike,premium,count,stock.lotSize)),spot)
    themedDialog().setTitle("Confirm paper trade")
     .setMessage(OptionsIntelligenceEngine.describe(strategy,spot)+"\n\nPaper-only. SELL risk is approximated using a finite scenario range and is not broker margin.")
     .setPositiveButton("Place paper trade"){_,_->
      val p=PaperTradingRepository.open(this,stock.symbol,fnoSelectedExpiry,strategy.name,strategy)
      if(p==null)toast("Insufficient virtual capital for estimated risk reserve.")
      else{toast("Paper "+action+" "+right+" opened · "+p.id.take(8));render("Paper Trading")}
     }.setNegativeButton("Back",null).show()
   }}
   dialog.show()
  }

  private fun openPaperCapitalDialog(){
   val input=EditText(this).apply{hint="Capital in rupees e.g. 10000000";inputType=InputType.TYPE_CLASS_NUMBER;setText(PaperTradingRepository.capital(this@MainActivity).toLong().toString());setTextColor(ink())}
   themedDialog().setTitle("Virtual trading capital")
    .setMessage("Set the paper account size. Default is ₹1 crore. This changes only simulated buying power.")
    .setView(input)
    .setPositiveButton("Save"){_,_->
     val amount=input.text.toString().toDoubleOrNull()
     if(amount==null||amount<100000.0||amount>1000000000.0)toast("Enter an amount between ₹1 lakh and ₹100 crore.")
     else{PaperTradingRepository.setCapital(this,amount);render("Paper Trading")}
    }.setNegativeButton("Cancel",null).show()
  }

  private fun paperTradingPage(){
   val rows=PaperTradingRepository.read(this);val open=rows.filter{it.status=="OPEN"};val closed=rows.filter{it.status=="CLOSED"}
   val reserved=open.sumOf{it.reservedCapital};val unrealised=open.sumOf{it.unrealisedPnl};val realised=closed.sumOf{it.realisedPnl}
   heading("Paper Trading","Simulated options execution · no broker orders")
   val capital=PaperTradingRepository.capital(this)
   premiumHero("Virtual portfolio",money(capital)+" virtual capital",open.size.toString(),"OPEN POSITIONS")
   content.addView(btn("Change virtual capital",false){openPaperCapitalDialog()})
   val metrics=LinearLayout(this).apply{orientation=0}
   listOf(Triple("AVAILABLE",capital-reserved,accent),Triple("RESERVED",reserved,muted()),Triple("UNREALISED",unrealised,if(unrealised>=0)positive() else negative()),Triple("REALISED",realised,if(realised>=0)positive() else negative())).forEach{m->
    val panel=LinearLayout(this).apply{orientation=1;setPadding(dp(7),dp(8),dp(5),dp(8));background=glassPanel(panel(),10)}
    panel.addView(txt(m.first,7f,muted(),true));panel.addView(txt(money(m.second),10f,m.third,true))
    metrics.addView(panel,LinearLayout.LayoutParams(0,-2,1f).apply{marginEnd=dp(4)})
   }
   content.addView(metrics,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(9)})
   content.addView(btn("←  F&O Stocks",false){render("F&O")})
   heading("OPEN POSITIONS",open.size.toString()+" active trades")
   if(open.isEmpty())card("NO OPEN POSITIONS","Start a paper trade from an F&O stock's Options Analysis page.")
   open.forEach{trade->
    val panel=LinearLayout(this).apply{orientation=1;setPadding(dp(12),dp(11),dp(12),dp(11));background=glassPanel(panel(),13)}
    panel.addView(txt(trade.symbol+" · "+trade.strategy,12f,ink(),true))
    panel.addView(txt("Expiry "+trade.expiry+" · "+trade.lots+" lot(s) · "+trade.openedAt,9f,muted()))
    panel.addView(txt("Entry net debit / credit · "+money(trade.entryNet)+" · Risk reserve "+money(trade.reservedCapital),9f,muted()))
    panel.addView(txt("Last marked P&L · "+money(trade.unrealisedPnl),13f,if(trade.unrealisedPnl>=0)positive() else negative(),true))
    panel.addView(btn("Close at last available marks",true){
     val done=PaperTradingRepository.close(this,trade.id)
     if(done!=null){toast("Paper trade closed · "+money(done.realisedPnl));render("Paper Trading")}
    })
    content.addView(panel,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(7)})
   }
   heading("TRADE JOURNAL",closed.size.toString()+" completed trades")
   if(closed.isEmpty())card("JOURNAL EMPTY","Closed trades and realised P&L will appear here.")
   closed.sortedByDescending{it.closedAt}.take(100).forEach{t->card(t.symbol+" · "+t.strategy,(if(t.realisedPnl>=0)"Profit " else "Loss ")+money(t.realisedPnl)+"\n"+t.openedAt+" → "+t.closedAt+" · "+t.expiry)}
   card("MARK-TO-MARKET","Open P&L uses the last option-chain LTP observed for each leg. Refresh that stock's option chain to update marks. Closing uses saved marks, not a broker execution.")
   content.addView(btn("Refresh portfolio",false){render("Paper Trading")})
  }

  private fun openOptionsStrategyLab(stock:FnoEquity, chain:org.json.JSONArray, spot:Double){
   if(chain.length()==0||spot<=0.0){toast("Load a live option chain before opening Strategy Lab.");return}
   val names=listOf("Long Call","Long Put","Bull Call Spread","Bear Put Spread","Long Straddle","Long Strangle","Iron Condor")
   val spinner=Spinner(this,Spinner.MODE_DROPDOWN).apply{stylePaletteSpinner(this);adapter=compactSpinnerAdapter(names)}
   val lots=EditText(this).apply{hint="Lots";inputType=InputType.TYPE_CLASS_NUMBER;setText("1");setSingleLine(true);setTextColor(ink())}
   val box=LinearLayout(this).apply{orientation=1;setPadding(dp(14),dp(8),dp(14),dp(4));addView(txt("STRATEGY",9f,muted(),true));addView(spinner);addView(txt("LOTS",9f,muted(),true));addView(lots);addView(txt("Uses live option-chain LTP and the stock's exchange lot size.",10f,muted()))}
   val dialog=themedDialog().setTitle(stock.symbol+" · Strategy Lab").setView(box).setPositiveButton("Analyse",null).setNegativeButton("Close",null).create()
   dialog.setOnShowListener{dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{
    val count=(lots.text.toString().toIntOrNull()?:1).coerceIn(1,100)
    val strategy=OptionsIntelligenceEngine.buildStrategy(names[spinner.selectedItemPosition],chain,spot,stock.lotSize,count)
    if(strategy==null){toast("Missing premiums or insufficient strikes for this strategy.");return@setOnClickListener}
    themedDialog().setTitle(names[spinner.selectedItemPosition]+" · "+stock.symbol)
     .setMessage(OptionsIntelligenceEngine.describe(strategy,spot))
     .setPositiveButton("OK",null).show()
   }}
   dialog.show()
  }

  private var researchStock:FnoEquity?=null
  private var researchChain:org.json.JSONArray=org.json.JSONArray()
  private var researchSpot=0.0
  private var researchTab=0
  private var researchSelected:OptionsIntelligenceEngine.OptionsRecommendation?=null
  private var researchLots=1
  private val researchEvidence=mutableMapOf<String,HistoricalStrategyValidator.ComparableEvidence>()
  private fun openOptionsHistoricalBacktest(stock:FnoEquity,chain:org.json.JSONArray,spot:Double){
   if(TokenVault.read(this).isNullOrBlank()){toast("Connect Upstox before opening Options Research Lab.");return}
   if(chain.length()==0){toast("Load the live option chain first.");return}
   researchStock=stock;researchChain=chain;researchSpot=spot;researchTab=0;researchSelected=null;researchLots=1
   render("Options Research Lab")
  }

  private fun optionsResearchLabPage(){
   val stock=researchStock?:run{render("F&O");return}
   val chain=researchChain
   val context=fnoUnderlyingContext?.takeIf{fnoUnderlyingContextFor==stock.symbol}
   val researchStore=HistoricalResearchStore(this)
   val storedEvidence=runCatching{researchStore.bestEvidence(stock.symbol)}.getOrDefault(emptyList())
   val researchTimeframe=if((prefs.getString("fno_decision_horizon","INTRADAY")?: "INTRADAY")=="POSITIONAL")"POSITIONAL" else "INTRADAY"
   val validatedKeys=storedEvidence.filter{it.expiries>=4&&it.trades>=20&&it.expectancy>0.0&&it.profitFactor>1.0&&it.verdict.startsWith("POSITIVE")}.map{it.timeframe+"|"+it.strategy}.toSet()
   val liveCandidates=OptionsIntelligenceEngine.recommend(chain,researchSpot,stock.lotSize,context)
   val opportunities=liveCandidates.filter{it.name in validatedKeys.mapNotNull{key->key.substringAfter("|", "").takeIf{key.startsWith(researchTimeframe+"|")}}}
   heading(stock.symbol+" · Options Research Lab","Automated market scan · Evidence-ranked opportunities")
   content.addView(btn("‹ Back to "+stock.symbol,true){render("F&O Stock")})
   val tabs=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER}
   listOf("Opportunities","History","Trade Plan").forEachIndexed{index,label->
    tabs.addView(btn(label,index==researchTab){researchTab=index;render("Options Research Lab")},
     LinearLayout.LayoutParams(0,dp(42),1f).apply{marginEnd=dp(4)})
   }
   content.addView(tabs)
   when(researchTab){
    0->{
     if(opportunities.isEmpty()){
      card("TRADE DECISION","NO · No "+researchTimeframe.toLowerCase(Locale.US)+" strategy passed historical validation.")
      card("VALIDATION",""+storedEvidence.count{it.timeframe==researchTimeframe}+" "+researchTimeframe.toLowerCase(Locale.US)+" strategy records · "+researchStore.savedExpiryCount(stock.symbol)+" saved expiries.")
     }else{
      card("TRADE DECISION","YES · "+opportunities.size+" historically qualified "+researchTimeframe.toLowerCase(Locale.US)+" setup(s).")
      opportunities.forEach{op->
       val legs=op.strategy.legs.joinToString(" · "){it.action+" "+it.right+" "+String.format(Locale.US,"%.0f",it.strike)}
       content.addView(btn(op.name+" · "+op.bias+"  ›",true){
        researchSelected=op;researchTab=2;render("Options Research Lab")
       })
       card("QUALIFIED SETUP",legs+"\n"+op.payoffNote)
      }
     }
     content.addView(btn("View validation details",false){
      val details=storedEvidence.filter{it.timeframe==researchTimeframe}.joinToString("\n\n"){e->
       e.strategy+"\n"+e.expiries+" expiries · "+e.trades+" holdout trades · win "+String.format(Locale.US,"%.1f",e.winRate)+"%"+
       "\nExpectancy ₹"+money(e.expectancy)+" · PF "+(if(e.profitFactor.isInfinite())"∞" else String.format(Locale.US,"%.2f",e.profitFactor))+
       "\n"+e.verdict
      }
      themedDialog().setTitle(researchTimeframe+" historical validation")
       .setMessage(details.ifBlank{"No validation records are available. Download historical expiries first."})
       .setPositiveButton("Close",null).show()
     },LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(5)})
    }
    1->{
     val saved=researchStore.savedExpiryCount(stock.symbol)
     val tested=storedEvidence.count{it.timeframe==researchTimeframe}
     val pass=storedEvidence.any{it.timeframe==researchTimeframe&&it.expiries>=4&&it.trades>=20&&it.expectancy>0.0&&it.profitFactor>1.0&&it.verdict.startsWith("POSITIVE")}
     card("HISTORICAL VALIDATION",if(pass)"YES · At least one "+researchTimeframe.toLowerCase(Locale.US)+" strategy passed." else "NO · No "+researchTimeframe.toLowerCase(Locale.US)+" strategy passed all rules.")
     card("DATA STATUS",saved.toString()+" saved expiries · "+researchStore.savedCandleCount(stock.symbol)+" option candles · "+tested+" "+researchTimeframe.toLowerCase(Locale.US)+" strategy records.")
     content.addView(btn("Download + analyse historical expiries  ›",true){runOptionsHistoricalReview(stock,researchSpot)})
     if(saved>0)content.addView(btn("Reanalyse saved historical data  ›",false){runSavedOptionsResearch(stock)})
     content.addView(btn("View validation details",false){
      val details=storedEvidence.filter{it.timeframe==researchTimeframe}.joinToString("\n\n"){e->
       e.strategy+"\n"+e.expiries+" expiries · "+e.trades+" holdout trades · "+e.wins+" wins / "+e.losses+" losses"+
       "\nExpectancy ₹"+money(e.expectancy)+" · PF "+(if(e.profitFactor.isInfinite())"∞" else String.format(Locale.US,"%.2f",e.profitFactor))+
       "\n"+e.verdict
      }
      themedDialog().setTitle("Historical validation details").setMessage(details.ifBlank{"No results available yet."}).setPositiveButton("Close",null).show()
     })
    }
    else->{
     val selected=researchSelected
      if(selected==null){
       card("NO OPPORTUNITY SELECTED","Return to Opportunities and select one of the automatically generated candidates.")
      }else{
       val s=selected.strategy
       val (maxProfit,maxLoss)=OptionsIntelligenceEngine.expiryExtrema(s)
       val be=OptionsIntelligenceEngine.breakevens(s)
       card("SELECTED OPPORTUNITY",selected.name+" · "+selected.bias+" · Evidence rank "+selected.score+"/100")
       card("AUTOMATIC TRADE STRUCTURE",OptionsIntelligenceEngine.describe(s,researchSpot))
       val sideKey=s.legs.map{it.right}.distinct().singleOrNull()
       val evidenceLines=storedEvidence.filter{it.strategy==selected.name}.map{e->
        e.timeframe+" · "+e.expiries+" expiries · "+e.trades+" holdout trades · win "+String.format(Locale.US,"%.1f",e.winRate)+"% · expectancy ₹"+money(e.expectancy)+" · PF "+String.format(Locale.US,"%.2f",e.profitFactor)+" · "+e.verdict
       }
       card("OUT-OF-SAMPLE MULTI-LEG EVIDENCE",if(evidenceLines.isEmpty())"No saved multi-leg validation for this structure." else evidenceLines.joinToString("\n"))
       card("RISK & REWARD","Maximum expiry profit · "+money(maxProfit)+
        "\nMaximum expiry loss · "+money(maxLoss)+
        "\nBreakeven(s) · "+(if(be.isEmpty())"Not available" else be.joinToString(" / "){money(it)})+
        "\nLots · "+researchLots+" (one lot per leg by default)")
       val lotInput=EditText(this).apply{
        hint="Lots";inputType=InputType.TYPE_CLASS_NUMBER;setText(researchLots.toString());setTextColor(ink())
       }
       content.addView(lotInput)
       content.addView(btn("Update lot quantity",false){
        researchLots=(lotInput.text.toString().toIntOrNull()?:1).coerceIn(1,100)
        val scaled=OptionsStrategy(s.name,s.legs.map{it.copy(lots=researchLots)},s.spot)
        researchSelected=selected.copy(strategy=scaled)
        render("Options Research Lab")
       })
       card("AUTOMATIC TRADE PLAN",
        "Entry references use live ask for BUY legs and bid for SELL legs where available, with LTP fallback. The payoff and breakeven are calculated from the selected legs."+
        "\n\n"+selected.rationale+
        "\n\nRisk note · "+selected.riskNote+
        "\n\nNo manual target/stop is requested. A statistically optimised target/stop will only be shown after comparable historical setups have been validated out of sample. Until then, use the exact expiry payoff and breakeven as the risk framework.")
       content.addView(btn("Open paper trading portfolio  ›",true){render("Paper Trading")})
      }
    }
   }
  }

  private fun runOptionsHistoricalReview(stock:FnoEquity,spot:Double){
   val token=TokenVault.read(this)
   if(token.isNullOrBlank()){toast("Connect Upstox before historical options analysis.");return}
   val info=LinearLayout(this).apply{
    orientation=1;setPadding(dp(14),dp(8),dp(14),dp(4))
    addView(txt("12-EXPIRY HISTORICAL VALIDATION",10f,accent,true))
    addView(txt("Automatically discovers up to 12 completed monthly expiries. For each expiry it selects CE and PE contracts using historical underlying prices, then tests actual option candles separately for intraday and positional strategies. Results include expiry-wise performance and pooled out-of-sample validation.",11f,muted()))
    addView(txt("Actual expired-contract OHLC only · no synthetic premiums · Upstox expired-history entitlement may be required. Missing expiry data is skipped and reported.",10f,muted()).apply{setPadding(0,dp(8),0,0)})
   }
   themedDialog().setTitle(stock.symbol+" · 12-Expiry Historical Analysis").setView(info)
    .setPositiveButton("Analyse 12 expiries"){_,_->
     val progress=android.app.ProgressDialog(this).apply{
      setTitle(stock.symbol+" · Historical options analysis")
      setProgressStyle(android.app.ProgressDialog.STYLE_HORIZONTAL)
      setMessage("Starting expiry discovery…")
      setMax(100);setProgress(0);setProgressNumberFormat("%1d%%")
      setCancelable(false);setCanceledOnTouchOutside(false);show()
     }
     fun updateProgress(value:Int,message:String){
      runOnUiThread{if(!isFinishing&&progress.isShowing){progress.setMessage(message);progress.progress=value.coerceIn(0,100)}}
     }
     thread(name="Options-12-Expiry-Historical-Analysis"){
      try{
       val reference=LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"))
       updateProgress(2,"Discovering completed monthly expiries…")
       val expiryBatch=ExpiredOptionsRepository.findLatestAvailableExpiries(token,stock.underlyingKey,reference,12){pct,message->
        updateProgress(2+pct*18/100,message)
       }
       updateProgress(22,"Found "+expiryBatch.size+" completed expiries · preparing historical downloads…")
       val expiryReports=mutableListOf<String>()
       val oiReports=mutableListOf<String>()
       val validationSamples=linkedMapOf<String,MutableList<Pair<String,List<OptionCandle>>>>()
       val researchStore=HistoricalResearchStore(this)
       val multiLegSamples=mutableListOf<HistoricalStrategyResearchEngine.ExpirySample>()
       var totalContracts=0
       var successfulContracts=0
       expiryBatch.forEachIndexed{expiryIndex,pair->
        val (expiry,contracts)=pair
        val base=22+(expiryIndex*73/expiryBatch.size.coerceAtLeast(1))
        fun expiryProgress(stage:Int)=22+(((expiryIndex+stage/100.0)*73.0/expiryBatch.size.coerceAtLeast(1)).toInt())
        updateProgress(expiryProgress(5),"Expiry "+(expiryIndex+1)+" / "+expiryBatch.size+" · "+expiry+" · "+contracts.size+" contracts · Underlying history")
        totalContracts+=contracts.size
        val expiryDate=LocalDate.parse(expiry)
        val fromDate=expiryDate.minusDays(90).toString()
        val underlyingBars=try{ExpiredOptionsRepository.fetchUnderlyingCandles(token,stock.underlyingKey,"day",expiry,fromDate)}catch(e:Exception){emptyList()}
        // Strike selection must use information available near the research entry window,
        // never the final pre-expiry spot (which would leak future price into earlier replay).
        val strikeReferenceDate=expiryDate.minusDays(30)
        val historicalReference=underlyingBars.filter{it.close>0}.minByOrNull{bar->
         kotlin.math.abs(java.time.temporal.ChronoUnit.DAYS.between(LocalDate.parse(bar.timestamp.take(10)),strikeReferenceDate))
        }
        if(historicalReference==null){
         expiryReports.add("EXPIRY · "+expiry+"\nSkipped · historical underlying candles unavailable; no strike was selected using today's spot.")
         return@forEachIndexed
        }
        updateProgress(expiryProgress(20),"Expiry "+(expiryIndex+1)+" / "+expiryBatch.size+" · "+expiry+" · "+contracts.size+" contracts · Historical OI snapshots")
        val historicalOiSnapshots=listOf(30L,10L,1L).mapNotNull{daysBack->
         ExpiredOptionsRepository.fetchLatestHistoricalOi(token,stock.underlyingKey,expiry,expiryDate.minusDays(daysBack))
        }.distinctBy{it.date}.sortedBy{it.date}
        val referenceOi=historicalOiSnapshots.minByOrNull{kotlin.math.abs(java.time.temporal.ChronoUnit.DAYS.between(LocalDate.parse(it.date),expiryDate.minusDays(30)).toDouble())}
        val historicalSpot=referenceOi?.spotClose?.takeIf{it>0}?:historicalReference.close
        val referenceDate=referenceOi?.date?:historicalReference.timestamp.take(10)
        // Build a real expired-contract universe around the historical reference spot.
        val lo=underlyingBars.minOf{it.low}
        val hi=underlyingBars.maxOf{it.high}
        val all=contracts.map{it.strike}.filter{it>0}.distinct().sorted()
        val first=(all.indexOfLast{it<=lo}-2).coerceAtLeast(0)
        val last=all.indexOfFirst{it>=hi}.let{if(it<0)all.lastIndex else (it+2).coerceAtMost(all.lastIndex)}
        val replayStrikes=if(all.isEmpty())emptyList() else all.subList(first,last+1)
        val replayReports=mutableListOf<String>()
        for((interval,label) in listOf("30minute" to "INTRADAY","day" to "POSITIONAL")){ 
         updateProgress(expiryProgress(if(label=="INTRADAY")35 else 55),"Expiry "+(expiryIndex+1)+" / "+expiryBatch.size+" · "+expiry+" · "+contracts.size+" contracts · "+label+" replay")
         val underlyingReplay=if(interval=="day")underlyingBars else try{
          ExpiredOptionsRepository.fetchUnderlyingCandles(token,stock.underlyingKey,interval,expiry,fromDate)
         }catch(e:Exception){emptyList()}
         val series=mutableListOf<HistoricalOptionsReplayEngine.ContractSeries>()
         replayStrikes.forEach{strike->
          listOf("CE","PE").forEach{right->
           val contract=contracts.firstOrNull{it.type==right&&kotlin.math.abs(it.strike-strike)<0.01}?:return@forEach
           try{
            val bars=ExpiredOptionsRepository.fetchExpiredCandles(token,contract.instrumentKey,interval,expiry,fromDate)
            if(bars.isNotEmpty())series.add(HistoricalOptionsReplayEngine.ContractSeries(contract.instrumentKey,right,contract.strike,contract.lotSize,bars))
           }catch(e:Exception){/* Missing contract history is reflected in replay coverage. */}
           try{Thread.sleep(120)}catch(_:InterruptedException){Thread.currentThread().interrupt()}
          }
         }
         if(underlyingReplay.size>=(if(label=="POSITIONAL")45 else 100)&&series.size>=4){
          researchStore.saveUnderlying(stock.symbol,expiry,label,underlyingReplay)
          series.forEach{seriesItem->
           val meta=contracts.firstOrNull{it.instrumentKey==seriesItem.key}
           if(meta!=null)researchStore.saveCandles(stock.symbol,expiry,label,meta,seriesItem.candles)
          }
          multiLegSamples+=HistoricalStrategyResearchEngine.ExpirySample(expiry,label,underlyingReplay,series)
          val replay=runCatching{HistoricalOptionsReplayEngine.replay(expiry,label,underlyingReplay,series,1)}.getOrNull()
          if(replay!=null)replayReports.add(HistoricalOptionsReplayEngine.format(replay))
           else replayReports.add("EVENT-DRIVEN REPLAY · "+label+" · replay failed validation.")
          researchStore.saveExpiry(stock.symbol,expiry,label,underlyingReplay.size,series.size,"SAVED","Actual underlying and option OHLC cached locally.")
         }else{
          researchStore.saveExpiry(stock.symbol,expiry,label,underlyingReplay.size,series.size,"INCOMPLETE","Insufficient synchronized actual history; excluded from strategy validation.")
          replayReports.add("EVENT-DRIVEN REPLAY · "+label+" · Insufficient synchronized history. Underlying candles "+underlyingReplay.size+" · contracts "+series.size+".")
         }
        }
        val call=contracts.filter{it.type=="CE"&&it.strike>0}.minByOrNull{kotlin.math.abs(it.strike-historicalSpot)}
        val put=contracts.filter{it.type=="PE"&&it.strike>0}.minByOrNull{kotlin.math.abs(it.strike-historicalSpot)}
        val contractReports=mutableListOf<String>()
        listOfNotNull(call,put).forEachIndexed{contractIndex,contract->
         updateProgress(expiryProgress(70+contractIndex*12),"Expiry "+(expiryIndex+1)+" / "+expiryBatch.size+" · "+expiry+" · "+(contractIndex+1)+" / 2 · "+contract.tradingSymbol)
         successfulContracts++
         val side=if(contract.type=="CE")"CALL" else "PUT"
         var usable=false
         for((interval,label) in listOf("30minute" to "INTRADAY","day" to "POSITIONAL")){
          try{
           val bars=ExpiredOptionsRepository.fetchExpiredCandles(token,contract.instrumentKey,interval,expiry,fromDate)
           if(bars.size>=2){
            validationSamples.getOrPut(side+" · "+label){mutableListOf()}.add(expiry to bars)
            val report=OptionsIntelligenceEngine.backtest(bars,interval,contract.tradingSymbol,expiry)
            val reconstructed=if(interval=="day"){
             val points=HistoricalOptionAnalytics.reconstruct(bars,underlyingBars,contract.strike,contract.type,expiry)
             "\n"+HistoricalOptionAnalytics.summary(points)
            }else "\nHistorical IV/Greeks are not fabricated for intraday candles."
            contractReports.add("$side · $label\n"+contract.tradingSymbol+" · Strike ₹"+String.format(Locale.US,"%.0f",contract.strike)+
             " · Lot "+contract.lotSize+" · "+bars.size+" actual candles\n"+report+reconstructed)
            usable=true
           }else contractReports.add("$side · $label\n"+contract.tradingSymbol+" · Only "+bars.size+" valid candles; insufficient.")
          }catch(e:Exception){
           contractReports.add("$side · $label\n"+contract.tradingSymbol+" · Data unavailable: "+(e.message?:e.javaClass.simpleName))
          }
         }
         if(!usable)contractReports.add("$side · "+contract.tradingSymbol+" · No usable historical premium candles.")
        }
        val oiReport=if(historicalOiSnapshots.isEmpty())"Historical strike-wise OI snapshots unavailable for this expiry."
         else historicalOiSnapshots.joinToString("\n"){snapshot->
          val pcr=if(snapshot.totalCalls>0)snapshot.totalPuts/snapshot.totalCalls else 0.0
          val callWall=snapshot.strikes.maxByOrNull{it.callOi}
          val putWall=snapshot.strikes.maxByOrNull{it.putOi}
          snapshot.date+" · Spot ₹"+money(snapshot.spotClose)+" · PCR "+String.format(Locale.US,"%.2f",pcr)+
           " · CE wall ₹"+(callWall?.strike?.let{String.format(Locale.US,"%.0f",it)}?:"—")+
           " · PE wall ₹"+(putWall?.strike?.let{String.format(Locale.US,"%.0f",it)}?:"—")
         }
        oiReports.add("EXPIRY "+expiry+"\n"+oiReport)
        val callName=call?.tradingSymbol?:"CE unavailable"
        val putName=put?.tradingSymbol?:"PE unavailable"
        val replayShort=replayReports.map{raw->
         val lines=raw.lines()
         lines.take(3).joinToString(" · ").take(220)
        }
        expiryReports.add(
         expiry+"  |  "+contracts.size+" contracts"+
         "\nReference spot ₹"+money(historicalSpot)+" · "+referenceDate+
         "\nCE "+callName+" · PE "+putName+
         "\n"+(if(replayShort.isEmpty())"Replay unavailable" else replayShort.joinToString("\n"))
        )
       }
       researchEvidence.clear()
       researchEvidence.putAll(validationSamples.mapValues{(_,samples)->HistoricalStrategyValidator.comparableEvidence(samples)})
       val multiLegReport=HistoricalStrategyResearchEngine.validate(multiLegSamples)
       researchStore.saveEvidence(stock.symbol,multiLegReport.evidence)
       val savedExpiries=researchStore.savedExpiryCount(stock.symbol)
       val savedCandles=researchStore.savedCandleCount(stock.symbol)
       val validationReport=validationSamples.entries.joinToString("\n\n"){(label,samples)->
        label+"\n"+HistoricalStrategyValidator.analyseAcrossExpiries(samples)
       }
       updateProgress(97,"Calculating out-of-sample statistics and preparing the report…")
       val report="SYSTEM-GENERATED 12-EXPIRY HISTORICAL OPTIONS REVIEW\nUnderlying · "+stock.symbol+
        "\nCompleted expiries discovered · "+expiryBatch.size+" / 12 · Contracts discovered · "+totalContracts+
        "\nCE/PE contracts analysed · "+successfulContracts+
        "\n\n"+(if(validationReport.isBlank())"No single-premium benchmark samples were available." else validationReport)+
        "\n\n"+HistoricalStrategyResearchEngine.format(multiLegReport)+
        "\n\nLOCAL RESEARCH STORE\nSaved expiries · "+savedExpiries+" · Actual option candles · "+savedCandles+
        "\nData is retained on this device for future analysis."+
        "\n\nEXPIRY-WISE SUMMARY\n"+expiryReports.joinToString("\n\n")+
        "\n\nHISTORICAL OI SNAPSHOTS\n"+oiReports.joinToString("\n")+
        "\n\nMETHOD\nActual expired-option OHLC. Each expiry uses historical spot for strike selection. Intraday and positional results are separate. Holdout metrics are chronological; historical OI/IV gaps are not fabricated. Daily Greeks are model-reconstructed, not exchange snapshots."
       runOnUiThread{progress.progress=100;progress.setMessage("Analysis complete · all available expiry data processed.");progress.dismiss();if(!isFinishing)themedDialog().setTitle(stock.symbol+" · 12-Expiry Review").setMessage(report).setPositiveButton("Close",null).show()}
      }catch(e:Exception){
       val message=when(e){
        is ExpiredOptionsApiException->when(e.httpStatus){
         401->"Upstox rejected the access token (HTTP 401). Reconnect Upstox and retry."
         403->"Upstox denied expired-history access (HTTP 403). Check your API entitlement."
         429->"Upstox rate limit reached. Wait briefly and retry."
         else->"Expired-history API failed (HTTP "+e.httpStatus+"): "+e.apiMessage
        }
        else->e.message?:e.javaClass.simpleName
       }
       runOnUiThread{progress.dismiss();if(!isFinishing)themedDialog().setTitle("Historical analysis unavailable").setMessage(message+"\n\nNo underlying-price proxy or estimated option premiums are substituted.").setPositiveButton("OK",null).show()}
      }
     }
    }.setNegativeButton("Cancel",null).show()
  }


  private fun runSavedOptionsResearch(stock:FnoEquity){
   val store=HistoricalResearchStore(this)
   val expiries=store.savedExpiryDates(stock.symbol)
   if(expiries.isEmpty()){toast("No saved historical option data for "+stock.symbol);return}
   val progress=android.app.ProgressDialog(this).apply{
    setTitle(stock.symbol+" · Saved research")
    setProgressStyle(android.app.ProgressDialog.STYLE_HORIZONTAL);setMax(expiries.size*2);setProgress(0)
    setMessage("Loading saved historical candles…");setCancelable(false);show()
   }
   thread(name="Options-Saved-Research"){
    try{
     val samples=mutableListOf<HistoricalStrategyResearchEngine.ExpirySample>()
     var done=0
     expiries.forEach{expiry->
      listOf("INTRADAY","POSITIONAL").forEach{timeframe->
       val underlying=store.loadUnderlying(stock.symbol,expiry,timeframe)
       val contracts=store.loadContracts(stock.symbol,expiry,timeframe)
       if(underlying.size>=(if(timeframe=="POSITIONAL")40 else 100)&&contracts.size>=4)
        samples+=HistoricalStrategyResearchEngine.ExpirySample(expiry,timeframe,underlying,contracts)
       done++
       runOnUiThread{if(progress.isShowing){progress.progress=done;progress.setMessage("Replaying saved data · "+expiry+" · "+timeframe)}}
      }
     }
     val report=HistoricalStrategyResearchEngine.validate(samples)
     store.saveEvidence(stock.symbol,report.evidence)
     runOnUiThread{
      progress.dismiss()
      if(!isFinishing){
       themedDialog().setTitle(stock.symbol+" · Saved multi-leg research")
        .setMessage("Loaded "+samples.size+" expiry/timeframe datasets from local storage.\n\n"+HistoricalStrategyResearchEngine.format(report))
        .setPositiveButton("Done"){_,_->render("Options Research Lab")}.show()
      }
     }
    }catch(e:Exception){
     runOnUiThread{progress.dismiss();if(!isFinishing)themedDialog().setTitle("Saved research failed").setMessage(e.message?:e.javaClass.simpleName).setPositiveButton("OK",null).show()}
    }
   }
  }

  private fun stockInsightsUniverse(universe:String=insightsUniverse):List<Stock>{
   val map=linkedMapOf<String,Stock>()
   val raw=prefs.getString("universe_instruments_"+universe,null)
   if(!raw.isNullOrBlank())runCatching{
    val arr=org.json.JSONArray(raw)
    for(i in 0 until arr.length()){
     val o=arr.optJSONObject(i)?:continue
     val symbol=o.optString("symbol").trim();val key=o.optString("instrument_key").trim()
     if(symbol.isNotBlank()&&key.isNotBlank()&&!symbol.contains("ETF",true)&&!symbol.endsWith("BEES",true))
      map.putIfAbsent(symbol.uppercase(Locale.US),Stock(symbol,0.0,0.0,0.0,0.0,"Mixed",instrumentKey=key))
    }
   }
   return map.values.sortedBy{it.symbol}
  }
  private fun chooseInsightsUniverse(){
   val options=patternUniverses
   val labels=options.map{it.first}.toTypedArray()
   val selected=options.indexOfFirst{it.second==insightsUniverse}.coerceAtLeast(0)
   themedDialog().setTitle("Choose NSE index / stock universe")
    .setSingleChoiceItems(labels,selected){dialog,which->
     val code=options[which].second
     insightsUniverse=code;prefs.edit().putString("insights_universe",code).apply()
     insightsStock=null;insightsFrames=emptyList()
     val count=runCatching{org.json.JSONArray(prefs.getString("universe_instruments_"+code,"[]")?:"[]").length()}.getOrDefault(0)
     insightsStatus=if(count>0)options[which].first+" selected · "+count+" instruments available." else options[which].first+" selected · use Load stocks to download this universe."
     dialog.dismiss();render("Stock Insights")
    }.setNegativeButton("Cancel",null).show()
  }
  private fun stockInsightsCoverage():Triple<Int,Int,Boolean>{
   val raw=prefs.getString("universe_instruments_"+insightsUniverse,null)
   if(raw.isNullOrBlank())return Triple(0,0,false)
   val count=runCatching{
    val arr=org.json.JSONArray(raw)
    (0 until arr.length()).mapNotNull{i->arr.optJSONObject(i)?.let{o->
     val symbol=o.optString("symbol").trim();val key=o.optString("instrument_key").trim()
     if(symbol.isNotBlank()&&key.isNotBlank()&&!symbol.contains("ETF",true)&&!symbol.endsWith("BEES",true))symbol.uppercase(Locale.US) else null
    }}.distinct().size
   }.getOrDefault(0)
   return Triple(count,count,true)
  }
  private fun stockInsightsCoverageView(){
   val (loaded,total,available)=stockInsightsCoverage()
   val pct=if(total>0)(loaded*100/total).coerceIn(0,100) else 0
   val complete=available&&loaded>=total&&total>0
   val coverageCard=LinearLayout(this).apply{orientation=1;setPadding(dp(12),dp(9),dp(12),dp(9));background=glassPanel(panel(),12)}
   val row=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
   row.addView(txt("STOCKS LOADED",9f,muted(),true),LinearLayout.LayoutParams(0,-2,1f))
   row.addView(txt(if(!available)"Not loaded" else if(complete)"Complete" else "Incomplete",10f,if(complete)positive() else if(available)accent else muted(),true))
   coverageCard.addView(row)
   coverageCard.addView(txt(if(!available)"0 / — stocks" else "$loaded / $total stocks",14f,ink(),true).apply{setPadding(0,dp(3),0,dp(1))})
   coverageCard.addView(txt(if(!available)"Instrument list not downloaded" else "$pct% of expected stocks loaded",9f,muted()))
   val track=View(this).apply{background=GradientDrawable().apply{setColor(paletteColors().divider);cornerRadius=dp(5).toFloat()}}
   val fill=View(this).apply{background=GradientDrawable().apply{setColor(if(complete)positive() else accent);cornerRadius=dp(5).toFloat()}}
   val frame=FrameLayout(this).apply{addView(track,FrameLayout.LayoutParams(-1,dp(6)));addView(fill,FrameLayout.LayoutParams(0,dp(6)))}
   frame.post{val width=(frame.width*pct/100f).toInt();fill.layoutParams=FrameLayout.LayoutParams(width,dp(6))}
   coverageCard.addView(frame,LinearLayout.LayoutParams(-1,dp(6)).apply{topMargin=dp(9);bottomMargin=dp(8)})
   val status=prefs.getString("scan_status_"+insightsUniverse+"_days","")?:""
   val busy=!available&&(status.contains("queued",true)||status.contains("loading",true)||status.contains("preparing",true)||status.startsWith("Starting",true))
   coverageCard.addView(btn(if(busy)"Loading stocks…" else if(available)"Refresh stock list" else "Load stocks",true){
    if(!busy){
     if(TokenVault.read(this).isNullOrBlank()){toast("Connect Upstox first to load NSE stocks.");render("Settings")}
     else{
      val unit="days"
      prefs.edit().putLong(scanKey("scan_started_at",unit,insightsUniverse),System.currentTimeMillis()).putLong(scanKey("scan_completed_at",unit,insightsUniverse),0L).putInt(scanKey("scan_offset",unit,insightsUniverse),0).putString(scanKey("scan_status",unit,insightsUniverse),"Loading instrument list…").apply()
      NseScanScheduler.start(this,insightsUniverse,unit,true)
      toast("Loading "+universeLabelFor(insightsUniverse)+" stock list…");render("Stock Insights")
     }
    }
   })
   content.addView(coverageCard,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(8)})
  }
  private fun stockInsightsSearchField():AutoCompleteTextView{
   val all=stockInsightsUniverse(insightsUniverse)
   val input=AutoCompleteTextView(this).apply{
    hint="Type stock name or symbol";threshold=1;isSingleLine=true;textSize=15f
    setTextColor(ink());setHintTextColor(muted());setDropDownBackgroundDrawable(GradientDrawable().apply{setColor(panel());cornerRadius=dp(12).toFloat();setStroke(dp(1),paletteColors().divider)})
    background=GradientDrawable().apply{setColor(panel());cornerRadius=dp(14).toFloat();setStroke(dp(1),paletteColors().divider)}
    setPadding(dp(14),dp(12),dp(14),dp(12));dropDownHeight=dp(280);setDropDownVerticalOffset(dp(5))
   }
   val names=all.map{it.symbol}.distinct().sorted()
   input.setAdapter(object: ArrayAdapter<String>(this,android.R.layout.simple_dropdown_item_1line,names){
    override fun getView(position:Int,convertView:View?,parent:android.view.ViewGroup):View=super.getView(position,convertView,parent).apply{
     if(this is TextView){setTextColor(ink());textSize=14f;setPadding(dp(14),dp(12),dp(10),dp(12));setBackgroundColor(panel())}
    }
   })
   input.setOnItemClickListener{_,_,position,_->
    val symbol=input.adapter.getItem(position).toString()
    val chosen=all.firstOrNull{it.symbol.equals(symbol,true)}?:return@setOnItemClickListener
    insightsStock=chosen;insightsFrames=emptyList();insightsQuoteUpdatedAt=0L;insightsStatus="Selected "+chosen.symbol
    input.setText(chosen.symbol,false);render("Stock Insights")
   }
   return input
  }
  private fun stockInsightsListView(){
   val all=stockInsightsUniverse(insightsUniverse)
   if(all.isEmpty())return
   val title=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(2),dp(7),dp(2),dp(6))}
   title.addView(txt("AVAILABLE STOCKS",9f,muted(),true),LinearLayout.LayoutParams(0,-2,1f))
   title.addView(txt(all.size.toString()+" stocks",9f,muted(),true))
   content.addView(title)
   val shown=all.take(60)
   shown.forEach{stock->
    val item=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(12),dp(10),dp(10),dp(10));background=glassPanel(panel(),10)}
    item.addView(txt(stock.symbol,12f,ink(),true),LinearLayout.LayoutParams(0,-2,1f))
    item.addView(txt("Select  ›",10f,muted(),true))
    item.setOnClickListener{insightsStock=stock;insightsFrames=emptyList();insightsQuoteUpdatedAt=0L;insightsStatus="Selected "+stock.symbol;render("Stock Insights")}
    content.addView(item,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(5)})
   }
   if(all.size>shown.size)content.addView(txt("Showing first "+shown.size+" stocks. Use search above to find any of the "+all.size+".",9f,muted()).apply{setPadding(dp(2),dp(4),dp(2),dp(8))})
  }
    private fun startStockInsightsUniverseScan(){
 if(insightsUniverseScanRunning||PatternScanForegroundService.isRunning())return
 if(TokenVault.read(this).isNullOrBlank()){toast("Connect Upstox first.");render("Settings");return}
 val stocks=stockInsightsUniverse(insightsUniverse)
 if(stocks.isEmpty()){toast("Load the selected stock universe first.");return}
 insightsUniverseScanStocks=stocks
 val savedOffset=prefs.getInt("pattern_insights_offset_"+insightsUniverse,0).coerceIn(0,stocks.size)
 insightsUniverseScanIndex=if(savedOffset>=stocks.size)0 else savedOffset
 insightsUniverseScanRunning=true
 val done=java.util.concurrent.CountDownLatch(1)
 insightsUniverseScanDone=done
 prefs.edit().putBoolean("pattern_insights_running_"+insightsUniverse,true).putLong("pattern_insights_completed_"+insightsUniverse,0L).apply()
 PatternScanForegroundService.start(this){
  try{scanNextStockInsights();done.await(4,java.util.concurrent.TimeUnit.HOURS)}
  catch(e:InterruptedException){Thread.currentThread().interrupt();recordAppLog("Stock Insights background scan interrupted · "+insightsUniverse)}
  finally{insightsUniverseScanDone=null}
 }
}
private fun scanNextStockInsights(){
 if(!insightsUniverseScanRunning)return
 if(insightsUniverseScanIndex>=insightsUniverseScanStocks.size){
  insightsUniverseScanRunning=false
  prefs.edit().putBoolean("pattern_insights_running_"+insightsUniverse,false).putInt("pattern_insights_offset_"+insightsUniverse,0).putLong("pattern_insights_completed_"+insightsUniverse,System.currentTimeMillis()).apply()
  insightsUniverseScanDone?.countDown()
  PatternScanForegroundService.updateProgress(this,"Seven-timeframe analysis complete · "+insightsUniverseScanStocks.size+" stocks")
  if(page=="Stock Insights")render("Stock Insights")
  return
 }
 val stock=insightsUniverseScanStocks[insightsUniverseScanIndex]
 val progressText="Analysing "+stock.symbol+" · "+(insightsUniverseScanIndex+1)+" / "+insightsUniverseScanStocks.size
 insightsStatus=progressText
 PatternScanForegroundService.updateProgress(this,progressText)
 startStockInsightsScan(stock,false){frames->
  val verdict=stockInsightsVerdict(frames);val successful=frames.count{it.error==null}
  val label=if(successful<5)"PENDING" else when(verdict.bias){"BULLISH"->"BULLISH";"BEARISH"->"BEARISH";else->"MIXED / NEUTRAL"}
  val key="pattern_insights_results_"+insightsUniverse
  val results=runCatching{org.json.JSONObject(prefs.getString(key,"{}")?:"{}")}.getOrDefault(org.json.JSONObject())
  results.put(stock.symbol.uppercase(Locale.US),org.json.JSONObject().put("bias",label).put("higher_score",verdict.higherScore).put("lower_score",verdict.lowerScore).put("successful_timeframes",successful).put("updated_at",System.currentTimeMillis()))
  insightsUniverseScanIndex++
  prefs.edit().putString(key,results.toString()).putInt("pattern_insights_offset_"+insightsUniverse,insightsUniverseScanIndex).apply()
  if(page=="Stock Insights")render("Stock Insights")
  scanNextStockInsights()
 }
}
private fun stockInsightsDashboard(){
   val universe=stockInsightsUniverse(insightsUniverse)
   val result=runCatching{org.json.JSONArray(prefs.getString("scan_results_"+insightsUniverse+"_days","[]")?:"[]")}.getOrDefault(org.json.JSONArray())
   val scanned=linkedMapOf<String,Stock>()
   for(i in 0 until result.length()){val o=result.optJSONObject(i)?:continue;val symbol=o.optString("symbol").uppercase(Locale.US);if(symbol.isBlank())continue
    scanned[symbol]=Stock(symbol,o.optDouble("close"),o.optDouble("ema20"),o.optDouble("ema50"),o.optDouble("ema200"),o.optString("signal","Mixed"),o.optBoolean("golden"),o.optBoolean("death"),o.optDouble("volume"),o.optDouble("average_volume_20"),o.optDouble("relative_volume"),o.optInt("candle_count"),o.optBoolean("ema20_available",o.optDouble("ema20")>0),o.optBoolean("ema50_available",o.optDouble("ema50")>0),o.optBoolean("ema200_available",o.optDouble("ema200")>0),o.optDouble("open"),o.optDouble("high"),o.optDouble("low"),o.optDouble("resistance_20"),o.optBoolean("breakout"),o.optBoolean("breakout_confirmed"),o.optString("instrument_key"),o.optDouble("ltp"),o.optDouble("change_pct"),o.optBoolean("breakdown_confirmed"))
   }
   val all=universe.map{scanned[it.symbol.uppercase(Locale.US)]?:it}
   val patternResults=runCatching{org.json.JSONObject(prefs.getString("pattern_insights_results_"+insightsUniverse,"{}")?:"{}")}.getOrDefault(org.json.JSONObject())
   val data=all.map{stock->val saved=patternResults.optJSONObject(stock.symbol.uppercase(Locale.US));stock to (saved?.optString("bias")?.takeIf{it in setOf("BULLISH","BEARISH","MIXED / NEUTRAL")}?:"PENDING")}
   val bull=data.count{it.second=="BULLISH"};val bear=data.count{it.second=="BEARISH"};val mixed=data.count{it.second=="MIXED / NEUTRAL"};val pending=data.count{it.second=="PENDING"};val analysed=all.size-pending
   val completed=prefs.getLong("pattern_insights_completed_"+insightsUniverse,0L)
   val serviceRunning=PatternScanForegroundService.isRunning()
    val savedRunning=prefs.getBoolean("pattern_insights_running_"+insightsUniverse,false)
    val active=insightsUniverseScanRunning||serviceRunning
   premiumHero("Market-wide pattern bias","Seven-timeframe chart pattern analysis",analysed.toString(),"ANALYSED")
   distributionCard("PATTERN BIAS DISTRIBUTION",all.size,listOf(Triple("Bullish",bull,positive()),Triple("Bearish",bear,negative()),Triple("Mixed / Neutral",mixed,muted()),Triple("Pending",pending,accent)))
   val progress=LinearLayout(this).apply{orientation=1;setPadding(dp(11),dp(7),dp(11),dp(7));background=glassPanel(panel(),12)}
   val ph=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL};ph.addView(txt("ANALYSIS STATUS",9f,muted(),true),LinearLayout.LayoutParams(0,-2,1f));ph.addView(txt(if(active)"RUNNING" else if(completed>0)"COMPLETE" else "NOT STARTED",9f,if(active)accent else if(completed>0)positive() else muted(),true));progress.addView(ph)
   progress.addView(txt("$analysed / ${all.size} stocks analysed",11f,ink(),true).apply{setPadding(0,dp(2),0,dp(3))})
   val track=View(this).apply{background=shape(paletteColors().divider)};val fill=View(this).apply{background=shape(positive())};val bar=FrameLayout(this).apply{addView(track,FrameLayout.LayoutParams(-1,dp(5)));addView(fill,FrameLayout.LayoutParams(0,dp(5)))}
   bar.post{fill.layoutParams=FrameLayout.LayoutParams((bar.width*(if(all.isEmpty())0 else analysed*100/all.size)/100f).toInt(),dp(5))};progress.addView(bar);content.addView(progress,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(7)})
   val actionLabel=when{active->"Pattern analysis running…";savedRunning->"Resume analysis · 7 timeframes";completed>0->"↻  Analyse all stocks · 7 timeframes";else->"Analyse all stocks · 7 timeframes"}
    val action=btn(actionLabel,true){
     if(!active){
      if(!savedRunning){
       insightsUniverseScanIndex=0
       prefs.edit().putInt("pattern_insights_offset_"+insightsUniverse,0).putString("pattern_insights_results_"+insightsUniverse,"{}").apply()
      }
      startStockInsightsUniverseScan()
     }
    }
   action.isEnabled=!active;content.addView(action,LinearLayout.LayoutParams(-1,dp(40)).apply{bottomMargin=dp(7)})
   val search=EditText(this).apply{hint="Search stock symbol";isSingleLine=true;textSize=12f;setTextColor(ink());setHintTextColor(muted());inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS;setPadding(dp(12),dp(7),dp(12),dp(7));background=shape(panel())}
   content.addView(search,LinearLayout.LayoutParams(-1,dp(42)).apply{bottomMargin=dp(6)})
   val filters=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL};listOf("All","Bullish","Bearish","Mixed / Neutral","Pending").forEach{v->val chip=outlinedFilterChip(v,insightsBiasFilter){insightsBiasFilter=v;render("Stock Insights")};chip.minWidth=dp(70);filters.addView(chip,LinearLayout.LayoutParams(-2,dp(34)).apply{marginEnd=dp(5)})}
   content.addView(HorizontalScrollView(this).apply{isHorizontalScrollBarEnabled=false;clipToPadding=false;addView(filters)},LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(4)})
   val sortRow=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL};sortRow.addView(txt("SORT BY",8f,muted(),true),LinearLayout.LayoutParams(0,-2,1f))
   val options=listOf("Symbol A–Z","Bullish first","Bearish first")
   sortRow.addView(btn("↕  "+insightsSort,false){themedDialog().setTitle("Sort Stock Insights").setSingleChoiceItems(options.toTypedArray(),options.indexOf(insightsSort).coerceAtLeast(0)){d,w->insightsSort=options[w];prefs.edit().putString("stock_insights_sort",insightsSort).apply();d.dismiss();render("Stock Insights")}.setNegativeButton("Cancel",null).show()}.apply{minHeight=dp(32);minimumHeight=dp(32);textSize=9f;setPadding(dp(8),0,dp(8),0)},LinearLayout.LayoutParams(-2,dp(32)))
   content.addView(sortRow,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(5)});content.addView(txt("STOCK UNIVERSE",9f,muted(),true).apply{setPadding(dp(1),0,0,dp(5))})
   val list=LinearLayout(this).apply{orientation=1};content.addView(list)
   fun showRows(q:String){list.removeAllViews();val found=data.filter{(s,b)->(insightsBiasFilter=="All"||when(insightsBiasFilter){"Bullish"->b=="BULLISH";"Bearish"->b=="BEARISH";"Mixed / Neutral"->b=="MIXED / NEUTRAL";else->b=="PENDING"})&&(q.isBlank()||s.symbol.contains(q,true))}
    val sorted=when(insightsSort){"Bullish first"->found.sortedWith(compareBy<Pair<Stock,String>>{if(it.second=="BULLISH")0 else 1}.thenBy{it.first.symbol});"Bearish first"->found.sortedWith(compareBy<Pair<Stock,String>>{if(it.second=="BEARISH")0 else 1}.thenBy{it.first.symbol});else->found.sortedBy{it.first.symbol}}
    if(sorted.isEmpty()){card(if(all.isEmpty())"No stocks loaded" else "No stocks in this category",if(all.isEmpty())"Load the selected universe to populate Stock Insights." else "Try another bias filter or search term.");return}
    sorted.take(500).forEach{(s,b)->val row=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(11),dp(9),dp(10),dp(9));background=glassPanel(panel(),15);isClickable=true;isFocusable=true}
     val left=LinearLayout(this).apply{orientation=1};left.addView(txt(s.symbol,14f,ink(),true));left.addView(txt(if(s.ltp>0)"LTP "+money(s.ltp)+" · "+String.format(Locale.US,"%+.2f%%",s.changePct) else if(s.close>0)"Close "+money(s.close) else "Price pending",9f,muted()).apply{setPadding(0,dp(3),0,0)})
     row.addView(left,LinearLayout.LayoutParams(0,-2,1f).apply{marginEnd=dp(7)});val color=when(b){"BULLISH"->positive();"BEARISH"->negative();"MIXED / NEUTRAL"->muted();else->accent}
     val right=LinearLayout(this).apply{orientation=1;gravity=Gravity.END};right.addView(txt(b,10f,color,true).apply{gravity=Gravity.END});
     row.addView(right);row.setOnClickListener{insightsStock=s;insightsFrames=emptyList();insightsQuoteUpdatedAt=0L;insightsStatus="Selected "+s.symbol;render("Stock Insights");startStockInsightsScan(s)};list.addView(row,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(7)})
    }
   }
   showRows("");search.addTextChangedListener(object:TextWatcher{override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){};override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int){showRows(s?.toString()?.trim().orEmpty())};override fun afterTextChanged(s:android.text.Editable?){}})
  }
private fun seasonalityAnalysisPage(){
    heading("Seasonality Analysis","Historical monthly performance · inside Stock Insights")
    content.addView(btn("‹  Back to Stock Insights",false){render("Stock Insights")})
    val all=stockInsightsUniverse(insightsUniverse).distinctBy{it.symbol}.sortedBy{it.symbol}
    val search=AutoCompleteTextView(this).apply{
        hint="Search NSE stock or symbol";threshold=1;isSingleLine=true;textSize=14f
        setTextColor(ink());setHintTextColor(muted())
        background=GradientDrawable().apply{setColor(panel());cornerRadius=dp(12).toFloat();setStroke(dp(1),paletteColors().divider)}
        setPadding(dp(13),dp(12),dp(13),dp(12))
        setAdapter(object:ArrayAdapter<String>(this@MainActivity,android.R.layout.simple_dropdown_item_1line,all.map{it.symbol}){
            override fun getView(position:Int,convertView:View?,parent:android.view.ViewGroup):View=super.getView(position,convertView,parent).apply{if(this is TextView){setTextColor(ink());setBackgroundColor(panel());setPadding(dp(12),dp(10),dp(8),dp(10))}}
        })
        setOnItemClickListener{_,_,position,_->seasonalityStock=all.firstOrNull{it.symbol.equals(adapter.getItem(position).toString(),true)};seasonalityRows=emptyMap();seasonalityStatus="Selected "+(seasonalityStock?.symbol?: "stock")+". Tap Analyse." ;render("Seasonality Analysis")}
    }
    seasonalityStock?.let{search.setText(it.symbol,false)}
    content.addView(search,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(8)})
    val chosen=seasonalityStock
    if(chosen==null){
        card("Choose a stock","Search the NSE stock list above. Seasonality is calculated from completed daily candles.")
        return
    }
    card("Selected stock",chosen.symbol+" · "+(chosen.instrumentKey.ifBlank{"Instrument key unavailable"}))
    content.addView(btn(if(seasonalityLoading)"Analysing…" else "↻  Analyse monthly seasonality",true){
        if(!seasonalityLoading)startSeasonalityAnalysis(chosen)
    })
    card("Analysis status",seasonalityStatus)
    if(seasonalityRows.isEmpty())return
    val years=seasonalityRows.keys.mapNotNull{it.toIntOrNull()}.distinct().sortedDescending()
    val months=(1..12).toList()
    val averages=months.associateWith{m->seasonalityRows.values.mapNotNull{it[m]}.takeIf{it.isNotEmpty()}?.average()}
    val positive=months.associateWith{m->seasonalityRows.values.mapNotNull{it[m]}.let{v->if(v.isEmpty())0.0 else v.count{it>0}.toDouble()/v.size*100.0}}
    val negative=months.associateWith{m->seasonalityRows.values.mapNotNull{it[m]}.let{v->if(v.isEmpty())0.0 else v.count{it<0}.toDouble()/v.size*100.0}}
    heading("Monthly performance heatmap","Returns are close-to-close monthly returns. Current incomplete month is excluded.")
    val scroll=HorizontalScrollView(this).apply{isHorizontalScrollBarEnabled=true}
    val table=LinearLayout(this).apply{orientation=1}
    fun cell(text:String,bg:Int=panel(),width:Int=dp(66),bold:Boolean=false,color:Int=ink()):TextView=txt(text,9f,color,bold).apply{gravity=Gravity.CENTER;setPadding(dp(3),dp(10),dp(3),dp(10));background=GradientDrawable().apply{setColor(bg);setStroke(dp(1),paletteColors().divider)};layoutParams=LinearLayout.LayoutParams(width,dp(42))}
    fun heat(v:Double?):Int{if(v==null)return panel();return when{v<=-10->Color.rgb(190,48,66);v<0->blend(Color.rgb(190,48,66),panel(),0.35f);v<5->Color.rgb(34,145,91);v<10->Color.rgb(20,177,103);else->Color.rgb(0,190,92)}}
    val header=LinearLayout(this).apply{orientation=0}
    header.addView(cell("Year",paletteColors().accentTint,dp(72),true))
    months.forEach{m->header.addView(cell(java.time.Month.of(m).getDisplayName(java.time.format.TextStyle.SHORT,Locale.US),paletteColors().accentTint,dp(65),true))}
    table.addView(header)
    val avgRow=LinearLayout(this).apply{orientation=0}
    avgRow.addView(cell("Avg.",paletteColors().accentTint,dp(72),true))
    months.forEach{m->val v=averages[m];avgRow.addView(cell(v?.let{String.format(Locale.US,"%.1f%%",it)}?:"—",heat(v),dp(65),true,if(v!=null&&v>=0)Color.WHITE else ink()))}
    table.addView(avgRow)
    years.forEach{year->
        val row=LinearLayout(this).apply{orientation=0}
        row.addView(cell(year.toString(),panel(),dp(72),true))
        months.forEach{m->val v=seasonalityRows[year.toString()]?.get(m);row.addView(cell(v?.let{String.format(Locale.US,"%.1f%%",it)}?:"—",heat(v),dp(65),true,if(v!=null&&v>=0)Color.WHITE else ink()))}
        table.addView(row)
    }
    fun summaryRow(label:String,values:Map<Int,Double>){
        val row=LinearLayout(this).apply{orientation=0}
        row.addView(cell(label,paletteColors().accentTint,dp(72),true))
        months.forEach{m->row.addView(cell(String.format(Locale.US,"%.0f%%",values[m]?:0.0),panel(),dp(65),true))}
        table.addView(row)
    }
    summaryRow("Positive",positive);summaryRow("Negative",negative)
    scroll.addView(table);content.addView(scroll,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(10)})
    heading("Seasonality summary","Historical tendency by calendar month")
    val best=averages.filterValues{it!=null}.maxByOrNull{it.value?:-999.0}
    val worst=averages.filterValues{it!=null}.minByOrNull{it.value?:999.0}
    card("Best average month",best?.let{java.time.Month.of(it.key).getDisplayName(java.time.format.TextStyle.FULL,Locale.US)+" · "+String.format(Locale.US,"%+.2f%%",it.value)}?:"Not available")
    card("Weakest average month",worst?.let{java.time.Month.of(it.key).getDisplayName(java.time.format.TextStyle.FULL,Locale.US)+" · "+String.format(Locale.US,"%+.2f%%",it.value)}?:"Not available")
    card("History coverage",years.size.toString()+" years · "+seasonalityRows.values.sumOf{it.size}+" monthly observations")
    card("Interpretation","Seasonality describes historical tendencies, not a forecast or standalone trade signal. Results depend on available price history.")
}
private fun startSeasonalityAnalysis(stock:Stock){
    val token=TokenVault.read(this)
    if(token.isNullOrBlank()){toast("Connect Upstox first to load historical candles.");return}
    if(stock.instrumentKey.isBlank()){toast("Instrument key is missing for "+stock.symbol);return}
    seasonalityLoading=true;seasonalityStatus="Fetching up to 10 years of completed daily candles…";render("Seasonality Analysis")
    thread(name="NsePulse-Seasonality"){
        val result=runCatching{
            val today=LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"))
            val from=today.minusYears(10).toString();val to=today.toString()
            val url="https://api.upstox.com/v3/historical-candle/"+java.net.URLEncoder.encode(stock.instrumentKey,"UTF-8")+"/days/1/"+to+"/"+from
            val request=Request.Builder().url(url).header("Accept","application/json").header("Authorization","Bearer "+token).build()
            http.newCall(request).execute().use{response->
                val body=response.body?.string().orEmpty()
                if(!response.isSuccessful)throw IllegalStateException("Upstox HTTP "+response.code+" · "+body.take(140))
                val rows=JSONObject(body).optJSONObject("data")?.optJSONArray("candles")?:throw IllegalStateException("No daily candle history returned")
                val daily=(0 until rows.length()).mapNotNull{rows.optJSONArray(it)}.mapNotNull{row->
                    val date=runCatching{LocalDate.parse(row.optString(0).take(10))}.getOrNull()
                    val close=row.optDouble(4,Double.NaN)
                    if(date==null||!close.isFinite()||close<=0) null else date to close
                }.sortedBy{it.first}
                if(daily.size<30)throw IllegalStateException("Insufficient daily history for seasonality")
                val monthly= daily.groupBy{java.time.YearMonth.from(it.first)}.toSortedMap()
                    .filterKeys{it< java.time.YearMonth.from(today)}
                    .mapValues{(_,bars)->bars.last().second}
                val months=monthly.keys.toList()
                val returns=linkedMapOf<String,MutableMap<Int,Double>>()
                for(i in 1 until months.size){
                    val ym=months[i];val prev=months[i-1]
                    if(ym.year==prev.year&&ym.monthValue==prev.monthValue+1 || (prev.monthValue==12&&ym.year==prev.year+1&&ym.monthValue==1)){
                        val pct=(monthly.getValue(ym)/monthly.getValue(prev)-1.0)*100.0
                        returns.getOrPut(ym.year.toString()){linkedMapOf()}[ym.monthValue]=pct
                    }
                }
                returns.mapValues{it.value.toMap()}
            }
        }
        runOnUiThread{
            seasonalityLoading=false
            result.onSuccess{seasonalityRows=it;seasonalityStatus="Analysis complete · "+it.values.sumOf{row->row.size}+" monthly observations"}
                .onFailure{seasonalityRows=emptyMap();seasonalityStatus="Analysis failed: "+(it.message?:it.javaClass.simpleName).take(180)}
            if(page=="Seasonality Analysis")render("Seasonality Analysis")
        }
    }
}
private fun stockInsightsPage(){
   heading("Stock Insights","Market-wide seven-timeframe pattern intelligence")
   content.addView(btn("▦  Seasonality Analysis",false){seasonalityStock=insightsStock;seasonalityRows=emptyMap();seasonalityStatus="Select an NSE stock and analyse its monthly history.";render("Seasonality Analysis")})
    val universeRow=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
    val universeSpinner=Spinner(this,Spinner.MODE_DROPDOWN).apply{
     adapter=compactSpinnerAdapter(patternUniverses.map{it.first});stylePaletteSpinner(this);setPadding(dp(7),0,dp(7),0);minimumHeight=dp(36)
     setSelection(patternUniverses.indexOfFirst{it.second==insightsUniverse}.coerceAtLeast(0))
     onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
      override fun onNothingSelected(parent:AdapterView<*>?){}
      override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long){val value=patternUniverses[position].second;if(value!=insightsUniverse){insightsUniverse=value;prefs.edit().putString("insights_universe",value).apply();insightsStock=null;insightsFrames=emptyList();insightsBiasFilter="All";render("Stock Insights")}}
     }
    }
    universeRow.addView(universeSpinner,LinearLayout.LayoutParams(0,dp(38),1f))
    content.addView(universeRow,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(6)})
    stockInsightsCoverageView()
   val stock=insightsStock
   if(stock==null){
    stockInsightsDashboard()
    val st=prefs.getString("scan_status_"+insightsUniverse+"_days","")?:""
    val done=prefs.getLong(scanKey("scan_completed_at","days",insightsUniverse),0L)
    val running=done==0L&&(st.contains("queued",true)||st.contains("loading",true)||st.contains("preparing",true)||st.contains("scanning",true)||st.contains("batch",true)||st.startsWith("Starting",true)||prefs.getLong(scanKey("scan_started_at","days",insightsUniverse),0L)>0L)
    insightsRefreshTask?.let{content.removeCallbacks(it)};insightsRefreshTask=null
    if(running){val task=Runnable{insightsRefreshTask=null;if(page=="Stock Insights"&&insightsStock==null&&content.findFocus() !is EditText)render("Stock Insights")};insightsRefreshTask=task;content.postDelayed(task,2500L)}
    return
   }
   val selectedBar=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(12),dp(11),dp(9),dp(11));background=glassPanel(panel(),13)}
   selectedBar.addView(txt(stock.symbol,15f,ink(),true),LinearLayout.LayoutParams(0,-2,1f))
   selectedBar.addView(btn("Change",false){insightsStock=null;insightsFrames=emptyList();render("Stock Insights")})
   content.addView(selectedBar,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(8)})
   content.addView(btn(if(insightsLoading)"Scanning…" else "↻  Analyse all timeframes",true){if(!insightsLoading)startStockInsightsScan(stock)})
   card("Analysis status",insightsStatus)
   val quoteTime=if(insightsQuoteUpdatedAt>0L)java.time.Instant.ofEpochMilli(insightsQuoteUpdatedAt).atZone(java.time.ZoneId.of("Asia/Kolkata")).format(java.time.format.DateTimeFormatter.ofPattern("dd MMM, HH:mm:ss")) else "not refreshed yet"
   content.addView(txt(if(stock.ltp>0.0)"Live LTP "+money(stock.ltp)+" · quote "+quoteTime else "Latest completed close "+money(stock.close)+" · quote "+quoteTime,9f,muted()).apply{setPadding(0,dp(2),0,dp(6))})
   if(insightsFrames.isEmpty())return
   val bull=insightsFrames.sumOf{it.setups.count{s->s.direction=="Bullish"&&s.status!="Negated"}}
   val bear=insightsFrames.sumOf{it.setups.count{s->s.direction=="Bearish"&&s.status!="Negated"}}
   val verdict=stockInsightsVerdict(insightsFrames)
   val verdictColor=when(verdict.bias){"BULLISH"->positive();"BEARISH"->negative();else->accent}
   val verdictCard=LinearLayout(this).apply{orientation=1;setPadding(dp(13),dp(12),dp(13),dp(12));background=glassPanel(panel(),14)}
   verdictCard.addView(txt("OVERALL MARKET BIAS",9f,muted(),true))
   verdictCard.addView(txt(verdict.title,17f,verdictColor,true).apply{setPadding(0,dp(4),0,dp(5))})
   verdictCard.addView(txt(verdict.explanation,10f,ink()))
   verdictCard.addView(txt(verdict.entryPlan,10f,ink()).apply{setPadding(0,dp(9),0,dp(2))})
   val entryDirection=if(verdict.bias=="BULLISH")"Bullish" else if(verdict.bias=="BEARISH")"Bearish" else ""
   val entryCandidate=if(entryDirection.isNotBlank())insightsFrames.filter{it.timeframe=="1 Hour"||it.timeframe=="4 Hour"}.flatMap{frame->
    frame.setups.filter{it.direction==entryDirection&&it.status!="Negated"&&it.neckline>0.0&&it.atr>0.0&&it.invalidationLevel>0.0&&it.target>0.0}
   }.maxByOrNull{it.qualityScore} else null
   if(entryCandidate!=null){
    val mid=entryCandidate.neckline
    val halfZone=entryCandidate.atr*0.20
    val zoneLow=mid-halfZone;val zoneHigh=mid+halfZone
    val stop=entryCandidate.invalidationLevel;val target=entryCandidate.target
    val risk=if(entryDirection=="Bullish")mid-stop else stop-mid
    val reward=if(entryDirection=="Bullish")target-mid else mid-target
    if(zoneLow>0&&risk>0&&reward>0&&target>0){
     val rr=reward/risk
     verdictCard.addView(txt("POTENTIAL ENTRY ZONE · "+entryCandidate.pattern,9f,muted(),true).apply{setPadding(0,dp(10),0,dp(3))})
     verdictCard.addView(txt(money(zoneLow)+" – "+money(zoneHigh),15f,verdictColor,true))
     verdictCard.addView(txt("Trigger: wait for completed "+(if(entryDirection=="Bullish")"bullish" else "bearish")+" 1H / 4H confirmation"+" · Stop: "+money(stop)+" · Indicative target: "+money(target)+" · R:R "+String.format(Locale.US,"%.2f",rr)+"R",9f,ink()))
     verdictCard.addView(txt("Estimated from the selected pattern boundary and ATR; this is a watch zone, not an active signal or live order price. Wait for the confirmation stated above.",8f,muted()).apply{setPadding(0,dp(3),0,0)})
    }else verdictCard.addView(txt("INDICATIVE ENTRY: No reliable price zone from the current 1H / 4H patterns. Wait for confirmation.",9f,muted()).apply{setPadding(0,dp(9),0,0)})
   }else if(entryDirection.isNotBlank()){
    verdictCard.addView(txt("INDICATIVE ENTRY: No reliable 1H / 4H pattern level is available. Wait for confirmation; no price will be guessed.",9f,muted()).apply{setPadding(0,dp(9),0,0)})
   }
   verdictCard.addView(txt("Higher-timeframe bias: "+String.format(Locale.US,"%+.2f",verdict.higherScore)+" · Entry-timeframe momentum: "+String.format(Locale.US,"%+.2f",verdict.lowerScore),9f,muted()).apply{setPadding(0,dp(7),0,dp(2))})
   verdictCard.addView(txt("Pattern observations · Bullish "+bull+" · Bearish "+bear+" · "+insightsFrames.count{it.error==null}+"/7 timeframes analysed",9f,muted()))
   content.addView(verdictCard,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(8);bottomMargin=dp(12)})
   heading("Patterns by timeframe","Tap a pattern to open its chart and simulations.")
   insightsFrames.forEach{f->
    val section=LinearLayout(this).apply{orientation=1;setPadding(dp(11),dp(9),dp(11),dp(9));background=glassPanel(panel(),12)}
    section.addView(txt(f.timeframe+" · "+(f.error?:f.trend),12f,if(f.trend=="Bullish")positive() else if(f.trend=="Bearish")negative() else ink(),true))
    if(f.error!=null)section.addView(txt(f.error,9f,negative()).apply{setPadding(0,dp(5),0,0)})
    else{
     val candleAsOf=if(f.asOfTimestamp>0L)java.time.Instant.ofEpochMilli(f.asOfTimestamp).atZone(java.time.ZoneId.of("Asia/Kolkata")).format(java.time.format.DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm")) else "date unavailable"
      section.addView(txt("Completed-candle close "+money(f.close)+" · As of "+candleAsOf+" · "+f.setups.size+" patterns",9f,muted()).apply{setPadding(0,dp(4),0,dp(5))})
     f.setups.forEach{p->
      val item=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(8),dp(7),dp(6),dp(7));background=shape(panel());isClickable=true;setOnClickListener{patternTimeframe=f.timeframe;openPatternChart(stock.symbol,p.pattern,p)}}
      val col=LinearLayout(this).apply{orientation=1}
      col.addView(txt(p.pattern,10f,ink(),true));col.addView(txt(p.direction+" · "+p.status+" · Quality "+p.qualityScore+"/100",9f,muted()))
      if(p.target>0)col.addView(txt("Indicative target "+money(p.target)+" · Invalidation "+money(p.invalidationLevel),9f,accent))
      item.addView(col,LinearLayout.LayoutParams(0,-2,1f));item.addView(txt("CHART ›",8f,accent,true));section.addView(item,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(4)})
     }
     if(f.setups.isEmpty())section.addView(txt("No patterns detected in completed candles.",9f,muted()))
    }
    content.addView(section,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(7)})
   }
  }
  private fun refreshStockInsightsQuote(){
  if(page!="Stock Insights"||insightsLoading)return
  val current=insightsStock?:return
  val token=TokenVault.read(this)?:return
  thread(name="NsePulse-InsightsQuote"){
   try{
    val price=fetchPatternLiveLtp(token,current.instrumentKey)?:return@thread
    runOnUiThread{if(page=="Stock Insights"&&insightsStock?.instrumentKey==current.instrumentKey){insightsStock=insightsStock?.copy(ltp=price);insightsQuoteUpdatedAt=System.currentTimeMillis();render("Stock Insights")}}
   }catch(e:Exception){recordAppLog("Stock Insights quote · "+current.symbol+" · "+(e.message?:e.javaClass.simpleName))}
  }
 }
 private fun startStockInsightsScan(stock:Stock,renderOnComplete:Boolean=true,onComplete:((List<StockInsightsFrame>)->Unit)?=null){
   if(insightsLoading)return
   val token=TokenVault.read(this);if(token.isNullOrBlank()){toast("Connect Upstox first.");return}
   insightsLoading=true;if(renderOnComplete){insightsFrames=emptyList();insightsStatus="Starting "+stock.symbol+" analysis…";render("Stock Insights")}
   thread(name="NsePulse-StockInsights"){
    val out=mutableListOf<StockInsightsFrame>()
    stockInsightsTimeframes.forEachIndexed{index,tf->
     try{
      // Avoid rebuilding the complete Stock Insights view for each timeframe.
      val (unit,interval)=timeframeSpec(tf);val today=LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"));val from=PatternTimeframeRules.lookbackStart(tf,today).toString();val key=java.net.URLEncoder.encode(stock.instrumentKey,"UTF-8")
      val url="https://api.upstox.com/v3/historical-candle/"+key+"/"+unit+"/"+interval+"/"+today+"/"+from
      val h=fetchPatternCandlesWithRetry(Request.Builder().url(url).header("Accept","application/json").header("Authorization","Bearer "+token).build())
      val history=(0 until h.length()).mapNotNull{h.optJSONArray(it)}
      val intra=if(tf in listOf("30 Min","1 Hour","2 Hour","4 Hour")){val u="https://api.upstox.com/v3/historical-candle/intraday/"+key+"/"+unit+"/"+interval;val a=fetchPatternCandlesWithRetry(Request.Builder().url(u).header("Accept","application/json").header("Authorization","Bearer "+token).build());(0 until a.length()).mapNotNull{a.optJSONArray(it)}}else emptyList()
      val now=java.time.OffsetDateTime.now(java.time.ZoneId.of("Asia/Kolkata"));val developing=runCatching{fetchDevelopingPatternRows(token,stock.instrumentKey,tf,now)}.getOrDefault(emptyList())
      val (completed,openRows)=PatternScanAdapter.splitCompletedAndDevelopingRows(history,intra+developing,tf,now)
      val batch=PatternScanAdapter.parseCompletedRows(completed,System.currentTimeMillis())
      if(batch.candles.size<ChartPatternEngine.MIN_HISTORY_BARS)throw IllegalStateException("Insufficient completed candles ("+batch.candles.size+")")
      val setups=mutableListOf<PatternTradeSetup>()
      PatternScanAdapter.detect(stock.symbol,tf,batch,0.0,includeAwayFromTrigger=true).forEach{r->
       val d=r.detection
       val dir=when(d.direction){ChartPatternEngine.Direction.BULLISH->"Bullish";ChartPatternEngine.Direction.BEARISH->"Bearish";ChartPatternEngine.Direction.NEUTRAL->if(d.upperDistanceAtr<=d.lowerDistanceAtr)"Bullish" else "Bearish"}
       val status=when(d.status){ChartPatternEngine.Status.BREAKOUT->"Breakout";ChartPatternEngine.Status.BREAKDOWN->"Breakdown";ChartPatternEngine.Status.READY_TO_BREAK_OUT->"Ready to Break Out";ChartPatternEngine.Status.READY_TO_BREAK_DOWN->"Ready to Break Down";ChartPatternEngine.Status.FAILED_BREAKOUT,ChartPatternEngine.Status.FAILED_BREAKDOWN,ChartPatternEngine.Status.INVALIDATED->"Negated";else->"Detected"}
       val boundary=when(d.pattern){ChartPatternEngine.PatternType.BEARISH_RESISTANCE_RETEST->d.upperBoundary;ChartPatternEngine.PatternType.BULLISH_SUPPORT_RETEST->d.lowerBoundary;ChartPatternEngine.PatternType.RISING_WEDGE->d.lowerBoundary;ChartPatternEngine.PatternType.FALLING_WEDGE->d.upperBoundary;else->if(dir=="Bullish")d.upperBoundary else d.lowerBoundary}
       val trigger=d.neckline?.takeIf{it>0&&it.isFinite()}?:boundary;val target=PatternMeasuredMoveTargets.calculate(d,batch.candles,trigger)?:0.0
       val name=d.pattern.name.lowercase(Locale.US).split('_').joinToString(" "){it.replaceFirstChar{c->c.uppercase()}}
       setups.add(PatternTradeSetup(stock.symbol,name,dir,status,null,0.0,0.0,null,null,"Pattern quality "+d.qualityScore+"/100 · ATR "+String.format(Locale.US,"%.2f",d.atr),d.qualityScore,boundary,r.ltp,d.atr,if(dir=="Bullish")d.lowerBoundary else d.upperBoundary,null,target,savedGeometry=encodePatternGeometry(d,batch.candles),signalTimestamp=d.detectedTimestamp,stateTimestamp=d.detectedTimestamp))
      }
      runCatching{PatternScanAdapter.detectDeveloping(stock.symbol,tf,batch,openRows,now,0.0)}.getOrDefault(emptyList()).forEach{r->
       val d=r.detection;val dir=when(d.direction){ChartPatternEngine.Direction.BULLISH->"Bullish";ChartPatternEngine.Direction.BEARISH->"Bearish";else->"Neutral"};val name=d.pattern.name.lowercase(Locale.US).split('_').joinToString(" "){it.replaceFirstChar{c->c.uppercase()}}
       if(!setups.any{it.pattern.equals(name,true)&&it.direction==dir}){val boundary=if(dir=="Bullish")d.upperBoundary else d.lowerBoundary;val target=PatternMeasuredMoveTargets.calculate(d,batch.candles,d.neckline?:boundary)?:0.0;setups.add(PatternTradeSetup(stock.symbol,name,dir,if(dir=="Bearish")"Ready to Break Down" else "Ready to Break Out",null,0.0,0.0,null,null,"Developing pattern · provisional until candle close.",d.qualityScore,boundary,r.ltp,d.atr,if(dir=="Bullish")d.lowerBoundary else d.upperBoundary,null,target,savedGeometry=encodePatternGeometry(d,batch.candles),signalTimestamp=d.detectedTimestamp,stateTimestamp=d.detectedTimestamp))}
      }
      PatternScanAdapter.detectCandlestick(batch).forEach{c->val name=c.type.name.lowercase(Locale.US).split('_').joinToString(" "){it.replaceFirstChar{ch->ch.uppercase()}};val dir=when(c.direction){CandlestickPatternEngine.Direction.BULLISH->"Bullish";CandlestickPatternEngine.Direction.BEARISH->"Bearish";else->"Neutral"};setups.add(PatternTradeSetup(stock.symbol,"Candlestick · "+name,dir,"Pattern detected",null,0.0,0.0,null,null,"Candlestick observation · "+c.context,c.confidence,0.0,batch.candles.last().close,0.0,signalTimestamp=c.detectedTimestamp,stateTimestamp=c.detectedTimestamp))}
      val up=setups.count{it.direction=="Bullish"&&it.status!="Negated"};val dn=setups.count{it.direction=="Bearish"&&it.status!="Negated"}
      out.add(StockInsightsFrame(tf,batch.candles.last().close,if(up>dn)"Bullish" else if(dn>up)"Bearish" else "Mixed",deduplicatePatternSetups(setups).sortedByDescending{it.qualityScore},asOfTimestamp=batch.candles.last().timestamp))
     }catch(e:Exception){out.add(StockInsightsFrame(tf,0.0,"Unavailable",emptyList(),(e.message?:e.javaClass.simpleName).take(140)));recordAppLog("Stock Insights "+stock.symbol+" "+tf+" · "+(e.message?:e.javaClass.simpleName))}
     // Publish the accumulated result once, after all seven timeframes finish.
     Thread.sleep(180L)
    }
    runOnUiThread{
     if(renderOnComplete&&insightsStock?.instrumentKey==stock.instrumentKey){insightsFrames=out.toList();insightsStatus="Analysis complete · "+out.count{it.error==null}+"/7 timeframes successful."}
     insightsLoading=false
     onComplete?.invoke(out)
     if(renderOnComplete&&page=="Stock Insights")render("Stock Insights")
    }
   }
  }
private fun chartPatternsPage(){
  loadPatternResults()
  val titleRow=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
  val titleCol=LinearLayout(this).apply{orientation=1}
  titleCol.addView(txt("Chart Patterns",17f,ink(),true))
  titleCol.addView(txt("Full pattern discovery · confirmed signals and developing structures",10f,muted()))
  titleRow.addView(titleCol,LinearLayout.LayoutParams(0,-2,1f))
  titleRow.addView(txt("ⓘ",19f,accent,true).apply{gravity=Gravity.CENTER;setPadding(dp(8),dp(5),dp(8),dp(5));setOnClickListener{themedDialog().setTitle("Pattern discovery").setMessage("The scanner discovers structurally valid chart formations independently of trigger distance. Ready and confirmed tabs remain trading-signal views; Detected · Not Yet Classified contains valid formations that are not currently near a trigger. Stale or structurally invalidated formations are still excluded.").setPositiveButton("Got it",null).show()}},LinearLayout.LayoutParams(dp(38),dp(34)))
  content.addView(titleRow)
  val timeframeOptions=listOf("30 Min","1 Hour","2 Hour","4 Hour","Daily","Weekly","Monthly")
  var patternScanButton:TextView?=null
  val toolbar=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(0,dp(8),0,dp(8))}
  fun addTool(view:View,weight:Float,margin:Int=dp(4)){toolbar.addView(view,LinearLayout.LayoutParams(0,dp(38),weight).apply{marginEnd=margin})}
  addTool(patternFilterChip(universeLabelFor(patternUniverse).replace("Nifty ","").take(8),universeLabelFor(patternUniverse).replace("Nifty ","").take(8)){
   val labels=patternUniverses.map{it.first}.toTypedArray()
   themedDialog().setTitle("Choose NSE index or F&O stocks").setItems(labels){_,which->patternUniverse=patternUniverses[which].second;prefs.edit().putString("pattern_universe",patternUniverse).apply();patternStatus="Selected "+patternUniverses[which].first+" · "+patternTimeframe;loadPatternResults();render("Patterns")}.show()
  },1.15f)
  addTool(patternFilterChip(patternTimeframe,patternTimeframe){
   themedDialog().setTitle("Timeframe").setSingleChoiceItems(timeframeOptions.toTypedArray(),timeframeOptions.indexOf(patternTimeframe).coerceAtLeast(0)){d,w->patternTimeframe=timeframeOptions[w];prefs.edit().putString("pattern_timeframe",patternTimeframe).apply();patternStatus="Ready to scan "+universeLabelFor(patternUniverse)+" · "+patternTimeframe;loadPatternResults();d.dismiss();render("Patterns")}.setNegativeButton("Cancel",null).show()
  },1.05f)
  val scanAction=txt(if(patternLoading)"…" else "↻",21f,accent,true).apply{
   gravity=Gravity.CENTER;background=GradientDrawable().apply{setColor(blend(panel(),accent,if(dark)0.08f else 0.025f));cornerRadius=dp(22).toFloat();setStroke(dp(1),paletteColors().divider)}
   contentDescription="Scan or resume chart-pattern scan";setOnClickListener{patternScanButton?.performClick()}
  }
  addTool(scanAction,0.62f,dp(4))
  val refreshSignalsAction=txt("⟳",21f,accent,true).apply{
   gravity=Gravity.CENTER;background=GradientDrawable().apply{setColor(blend(panel(),accent,if(dark)0.08f else 0.025f));cornerRadius=dp(22).toFloat();setStroke(dp(1),paletteColors().divider)}
   contentDescription="Refresh identified patterns using latest candles and live prices"
   setOnClickListener{
    if(patternLoading){toast("Full scan is running. Refresh identified signals after it completes.");return@setOnClickListener}
    if(patternSetups.isEmpty()){toast("No identified patterns to refresh. Run Full Scan first.");return@setOnClickListener}
    if(TokenVault.read(this@MainActivity).isNullOrBlank()){toast("Connect Upstox first.");return@setOnClickListener}
    if(patternQuoteRefreshRunning){toast("Signal refresh is already running.");return@setOnClickListener}
    toast("Refreshing identified patterns · latest candles and live prices…")
    refreshPatternLiveQuotes(manual=true)
   }
  }
  addTool(refreshSignalsAction,0.62f,0)
  content.addView(toolbar)
  // If Android reclaimed the app process during a pattern scan, its in-memory
  // task cannot be restored by the Service. The durable per-symbol checkpoint
  // remains in SharedPreferences; when the user returns to Patterns, rebuild the
  // task from the current Activity and resume automatically from that checkpoint.
  if(prefs.getBoolean("pattern_scan_active",false) && !PatternScanForegroundService.isRunning()){
   toolbar.postDelayed({
    if(!isFinishing && !patternLoading &&
       prefs.getBoolean("pattern_scan_active",false) &&
       !PatternScanForegroundService.isRunning()){
     patternScanButton?.performClick()
    }
   },350L)
  }
  val universeRaw=prefs.getString("universe_instruments_"+patternUniverse,null)
  val constituents=runCatching{
   val arr=org.json.JSONArray(universeRaw?: "[]")
   (0 until arr.length()).mapNotNull{i->arr.optJSONObject(i)?.let{o->
    val symbol=o.optString("symbol");val key=o.optString("instrument_key")
    if(symbol.isBlank()||key.isBlank())null else Stock(symbol,0.0,0.0,0.0,0.0,"Mixed",instrumentKey=key)
   }}.distinctBy{it.symbol.uppercase(Locale.US)}
  }.getOrDefault(emptyList())
  // Universe coverage is displayed in the compact scan banner below.
  if(constituents.isEmpty()&&TokenVault.read(this).orEmpty().isNotBlank()){
   val status=prefs.getString("scan_status_"+patternUniverse+"_days","")?: ""
   val started=prefs.getLong("scan_started_at_"+patternUniverse+"_days",0L)
   val completed=prefs.getLong("scan_completed_at_"+patternUniverse+"_days",0L)
   if(completed==0L&&!(started>0L&&System.currentTimeMillis()-started<2L*60L*60L*1000L&&status.contains("scan",true))){
    prefs.edit().putLong("scan_started_at_"+patternUniverse+"_days",System.currentTimeMillis()).putString("scan_status_"+patternUniverse+"_days","Loading index constituents for pattern scan").apply()
    NseScanScheduler.start(this,patternUniverse,"days",false)
   }
  }
  val checkpointKey="pattern_completed_"+patternUniverse+"_"+patternTimeframe.lowercase(Locale.US).replace(" ","_")
  val checkpointCount=prefs.getStringSet(checkpointKey,emptySet())?.size?:0
  patternScanButton=txt(if(patternLoading)"…" else "↻",24f,accent,true).apply{gravity=Gravity.CENTER;background=shape(panel());setPadding(dp(8),dp(2),dp(8),dp(2));contentDescription="Scan or resume chart-pattern scan";setOnClickListener{
   if(patternLoading){toast("Pattern scan already running.");return@setOnClickListener}
   if(constituents.isEmpty()){
    NseScanScheduler.start(this@MainActivity,patternUniverse,"days",false)
    toast("Loading "+universeLabelFor(patternUniverse)+" constituents. Tap scan again when the universe is ready.")
    return@setOnClickListener
   }
   val token=TokenVault.read(this@MainActivity)
   if(token.isNullOrBlank()){toast("Connect Upstox first.");return@setOnClickListener}
   val scanUniverse=patternUniverse
   val scanTimeframe=patternTimeframe
   val priorPatternSetups=patternSetups
   // One-time v4 migration: discard old completion checkpoints so every
   // constituent is rescanned with the current detector and geometry schema.
   if(prefs.getInt("pattern_scan_cache_version",0)<4){
    val migration=prefs.edit()
    prefs.all.keys.filter{it.startsWith("pattern_completed_")}.forEach{migration.remove(it)}
    migration.putInt("pattern_scan_cache_version",4).apply()
   }
   val scanCheckpointKey="pattern_completed_"+scanUniverse+"_"+scanTimeframe.lowercase(Locale.US).replace(" ","_")
   val completedSymbols=mutableSetOf<String>().apply{addAll(prefs.getStringSet(scanCheckpointKey,emptySet())?:emptySet())}
   val resuming=completedSymbols.isNotEmpty()
   if(!resuming){patternSetups=emptyList();patternCandidates=emptyList();savePatternResultsFor(patternUniverse,patternTimeframe,emptyList(),emptyList(),patternStatus)}
   else toast("Resuming scan: "+completedSymbols.size+" of "+constituents.size+" already completed.")
   patternLoading=true
   patternStatus=(if(resuming)"Resuming" else "Starting")+" "+scanTimeframe+" scan across "+constituents.size+" constituents…"
   var scanStatus=patternStatus
   render("Patterns")
   prefs.edit().putBoolean("pattern_scan_active",true).apply()
   PatternScanForegroundService.start(this@MainActivity) {
    val setups=patternSetups.toMutableList()
    val candidates=patternCandidates.toMutableList()
    var scanned=0;var failed=0;var noData=0;var invalid=0;var apiErrors=0;var shortHistory=0;var rejectedCandleRows=0;var duplicateCandleRows=0
    var consecutiveTransportFailures=0
    val failureSamples=mutableListOf<String>()
    try{
     val (unit,interval)=timeframeSpec(scanTimeframe)
     val today=LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"))
     val from=PatternTimeframeRules.lookbackStart(scanTimeframe,today).toString()
     // Load the official NSE trading calendar before classifying candle completion.
     // Upstox publishes the current-year holiday list; retain the last good response
     // for offline scans and refresh it at least daily.
     val calendarCacheKey="nse_market_calendar_"+today.year
     val cachedCalendar=prefs.getString(calendarCacheKey,null)
     if(!cachedCalendar.isNullOrBlank()){
      runCatching{PatternTimeframeRules.installMarketCalendar(JSONObject(cachedCalendar))}
     }
     val calendarFetchedAt=prefs.getLong("nse_market_calendar_fetched_at_"+today.year,0L)
     if(cachedCalendar.isNullOrBlank()||System.currentTimeMillis()-calendarFetchedAt>12L*60L*60L*1000L){
      try{
       val calendarRequest=Request.Builder().url("https://api.upstox.com/v2/market/holidays")
        .header("Accept","application/json").header("Authorization","Bearer "+token).build()
       http.newCall(calendarRequest).execute().use{response->
        val body=response.body?.string().orEmpty()
        if(response.isSuccessful){
         val calendar=JSONObject(body)
         if(PatternTimeframeRules.installMarketCalendar(calendar)){
          prefs.edit().putString(calendarCacheKey,calendar.toString())
           .putLong("nse_market_calendar_fetched_at_"+today.year,System.currentTimeMillis()).apply()
         }else if(cachedCalendar.isNullOrBlank()){
          scanStatus="NSE holiday calendar unavailable; weekday fallback is active"
         }
        }else if(cachedCalendar.isNullOrBlank()){
         scanStatus="NSE holiday calendar request failed (HTTP "+response.code+"); weekday fallback is active"
        }
       }
      }catch(calendarError:Exception){
       if(cachedCalendar.isNullOrBlank())scanStatus="NSE holiday calendar unavailable; weekday fallback is active"
      }
     }
     constituents.forEachIndexed{index,stock->
      if(stock.symbol in completedSymbols)return@forEachIndexed
      try{
       val url="https://api.upstox.com/v3/historical-candle/"+java.net.URLEncoder.encode(stock.instrumentKey,"UTF-8")+"/"+unit+"/"+interval+"/"+today+"/"+from
       val request=Request.Builder().url(url).header("Accept","application/json").header("Authorization","Bearer "+token).build()
       val arr=fetchPatternCandlesWithRetry(request)
       if(arr.length()==0)throw IllegalStateException("NO_DATA: zero candles")
       val historyRows=(0 until arr.length()).mapNotNull{arr.optJSONArray(it)}
       val now=java.time.OffsetDateTime.now(java.time.ZoneId.of("Asia/Kolkata"))
       // Match Stock Analysis candle construction exactly: merge historical and
       // current-session timeframe candles, then separate completed from the
       // developing candle using the shared NSE session/calendar rules.
       val intradayRows=if(scanTimeframe in listOf("30 Min","1 Hour","2 Hour","4 Hour")){
        val encodedKey=java.net.URLEncoder.encode(stock.instrumentKey,"UTF-8")
        val intradayUrl="https://api.upstox.com/v3/historical-candle/intraday/"+encodedKey+"/"+unit+"/"+interval
        val intraday=fetchPatternCandlesWithRetry(Request.Builder().url(intradayUrl)
         .header("Accept","application/json").header("Authorization","Bearer "+token).build())
        (0 until intraday.length()).mapNotNull{intraday.optJSONArray(it)}
       }else emptyList()
       val developingCandleRows=runCatching{
        fetchDevelopingPatternRows(token,stock.instrumentKey,scanTimeframe,now)
       }.getOrDefault(emptyList())
       val (completedRows,openRows)=PatternScanAdapter.splitCompletedAndDevelopingRows(
        historyRows,intradayRows+developingCandleRows,scanTimeframe,now
       )
       val candleBatch=PatternScanAdapter.parseCompletedRows(completedRows,System.currentTimeMillis())
       // Historical reliability is intentionally excluded from the normal scan.\n       rejectedCandleRows+=candleBatch.rejectedRows
       duplicateCandleRows+=candleBatch.duplicateRows
       if(candleBatch.candles.size<ChartPatternEngine.MIN_HISTORY_BARS)shortHistory++
       // Discover valid structures independently of the active signal distance band.
       val analytical=PatternScanAdapter.detect(
        stock.symbol,scanTimeframe,candleBatch,0.0,includeAwayFromTrigger=true
       )
       // Register latest-bar candlestick patterns independently. They remain
       // descriptive observations, never trade triggers or simulation entries.
       PatternScanAdapter.detectCandlestick(candleBatch).forEach{candlePattern->
        val label=candlePattern.type.name.lowercase(Locale.US).split('_').joinToString(" "){it.replaceFirstChar{ch->ch.uppercase()}}
        val direction=when(candlePattern.direction){
         CandlestickPatternEngine.Direction.BULLISH->"Bullish"
         CandlestickPatternEngine.Direction.BEARISH->"Bearish"
         CandlestickPatternEngine.Direction.NEUTRAL->"Neutral"
        }
        val confirmationLabel=if(candlePattern.confirmation==CandlestickPatternEngine.Confirmation.CONFIRMED)"Confirmed reversal" else "Pattern detected · Awaiting confirmation"
        setups.add(PatternTradeSetup(stock.symbol,"Candlestick · "+label,direction,confirmationLabel,
         null,0.0,0.0,null,null,
         "Candlestick intelligence · "+candlePattern.context+" · Confidence "+candlePattern.confidence+"/100. This is descriptive analysis, not an automatic trade recommendation.",
         candlePattern.confidence,0.0,candleBatch.candles.lastOrNull()?.close,0.0,0.0,
         signalTimestamp=candlePattern.detectedTimestamp,stateTimestamp=candlePattern.detectedTimestamp,
         signalAgeCandles=completedCandleAge(candlePattern.detectedTimestamp,candleBatch.candles)))
       }
       analytical.forEach{result->
        val d=result.detection
        // Keep every confirmed formation in one of four directional states.
        // Neutral formations are assigned to whichever boundary is nearer.
        val nearestBoundaryBullish=d.upperDistanceAtr<=d.lowerDistanceAtr
        val direction=when(d.status){
         ChartPatternEngine.Status.BREAKOUT,ChartPatternEngine.Status.READY_TO_BREAK_OUT,ChartPatternEngine.Status.FAILED_BREAKOUT->"Bullish"
         ChartPatternEngine.Status.BREAKDOWN,ChartPatternEngine.Status.READY_TO_BREAK_DOWN,ChartPatternEngine.Status.FAILED_BREAKDOWN->"Bearish"
         else->when(d.direction){
          ChartPatternEngine.Direction.BULLISH->"Bullish"
          ChartPatternEngine.Direction.BEARISH->"Bearish"
          ChartPatternEngine.Direction.NEUTRAL->"Neutral"
         }
        }
        val status=when(d.status){
         ChartPatternEngine.Status.BREAKOUT->"Breakout"
         ChartPatternEngine.Status.BREAKDOWN->"Breakdown"
         ChartPatternEngine.Status.READY_TO_BREAK_OUT->"Ready to Break Out"
         ChartPatternEngine.Status.READY_TO_BREAK_DOWN->"Ready to Break Down"
         ChartPatternEngine.Status.FAILED_BREAKOUT,ChartPatternEngine.Status.FAILED_BREAKDOWN,ChartPatternEngine.Status.INVALIDATED->"Negated"
         else->"Detected"
        }
        val patternName=d.pattern.name.lowercase(Locale.US).split('_').joinToString(" "){it.replaceFirstChar{ch->ch.uppercase()}}
        val boundary=when(d.pattern){
         ChartPatternEngine.PatternType.BEARISH_RESISTANCE_RETEST->d.upperBoundary
         ChartPatternEngine.PatternType.BULLISH_SUPPORT_RETEST->d.lowerBoundary
         ChartPatternEngine.PatternType.BULLISH_TRENDLINE_RETEST,ChartPatternEngine.PatternType.BEARISH_TRENDLINE_RETEST->d.neckline?.takeIf{it.isFinite()&&it>0.0}?:if(d.direction==ChartPatternEngine.Direction.BULLISH)d.upperBoundary else d.lowerBoundary
         ChartPatternEngine.PatternType.RISING_WEDGE->d.lowerBoundary
         ChartPatternEngine.PatternType.FALLING_WEDGE->d.upperBoundary
         else->when(d.direction){
          ChartPatternEngine.Direction.BULLISH->d.upperBoundary
          ChartPatternEngine.Direction.BEARISH->d.lowerBoundary
          ChartPatternEngine.Direction.NEUTRAL->if(d.upperDistanceAtr<=d.lowerDistanceAtr)d.upperBoundary else d.lowerBoundary
         }
        }
        val triggerLevel=d.neckline?.takeIf{it.isFinite()&&it>0.0}?:boundary
        val context="Pattern quality %d/100 · Volume score %d/100 (%s) · RVOL %s · Formation volume %s · Buy/sell pressure %s · ATR(14) %.2f · Upper %.2f · Lower %.2f · %d confirmed swings".format(
         Locale.US,d.qualityScore,d.volumeScore,d.volumeLabel,
         d.volumeRatio?.let{String.format(Locale.US,"%.2fx",it)}?:"unavailable",
         d.volumeTrendRatio?.let{String.format(Locale.US,"%.2fx",it)}?:"unavailable",
         d.volumePressurePct?.let{String.format(Locale.US,"%+.0f%%",it)}?:"unavailable",
         d.atr,d.upperBoundary,d.lowerBoundary,d.swingPoints.size)
        // Restore the chart-formation registration present in the last known-good APK 870.
        // Without this, the detector computes results but the scanner never receives the cards.
        val confirmedBreak=status=="Breakout"||status=="Breakdown"
        // Use the actual first completed candle that crossed the trigger after
        // this formation ended, not whichever candle happens to be latest now.
        val volumeStats=if(confirmedBreak)PatternScanAdapter.confirmationVolumeStats(
         candleBatch.candles,d
        ) else PatternScanAdapter.ConfirmationVolumeStats()
        val confirmationVolume=volumeStats.volume
        val averageConfirmationVolume=volumeStats.averageVolume20
        val confirmationRvol=volumeStats.relativeVolume
        val measuredMoveTarget=PatternMeasuredMoveTargets.calculate(
         detection=d,candles=candleBatch.candles,
         triggerLevel=triggerLevel
        )?:0.0
        val targetIsBullish=PatternMeasuredMoveTargets.isBullishProjection(d)
        // A target is achieved only by a traded high/low on or after the first
        // completed candle that confirmed this exact formation's trigger.
        val confirmationIndex=if(confirmedBreak) (d.endIndex+1 until candleBatch.candles.size).firstOrNull{index->
         val slopedBoundary=when{
          d.direction==ChartPatternEngine.Direction.BULLISH->d.upperBoundary+d.upperSlope*(index-d.endIndex)
          d.direction==ChartPatternEngine.Direction.BEARISH->d.lowerBoundary+d.lowerSlope*(index-d.endIndex)
          targetIsBullish->d.upperBoundary
          else->d.lowerBoundary
         }
         slopedBoundary>0.0&&if(targetIsBullish)candleBatch.candles[index].close>slopedBoundary
         else candleBatch.candles[index].close<slopedBoundary
        } else null
        val targetHit=if(measuredMoveTarget>0.0&&confirmationIndex!=null) PatternTargetLifecycle.firstHit(
         candleBatch.candles.map{bar->PatternTargetLifecycle.Bar(bar.timestamp,bar.high,bar.low)},
         measuredMoveTarget,targetIsBullish,confirmationIndex
        ) else null
        val liveTargetHit=measuredMoveTarget>0.0&&result.ltp?.let{price->
         if(targetIsBullish)price>=measuredMoveTarget else price<=measuredMoveTarget
        }==true
        val targetLifecycleStatus=when{
         targetHit!=null||liveTargetHit->"ACHIEVED"
         confirmedBreak->"ACTIVE"
         else->"TENTATIVE"
        }
        // Append every completed-candle lifecycle transition to durable history.
        // This preserves wick attempts, close confirmation, failed recrosses,
        // invalidation and target achievement across scans and app restarts.
        recordPatternLifecycleHistory(scanUniverse,scanTimeframe,stock.symbol,d,
         candleBatch.candles,measuredMoveTarget)
        setups.add(PatternTradeSetup(stock.symbol,patternName,direction,status,null,0.0,0.0,null,null,context,d.qualityScore,boundary,result.ltp,d.atr,
         if(d.direction==ChartPatternEngine.Direction.BULLISH)d.lowerBoundary else if(d.direction==ChartPatternEngine.Direction.BEARISH)d.upperBoundary else 0.0,if(confirmedBreak)status else null,
         measuredMoveTarget,confirmationVolume,if(confirmedBreak)averageConfirmationVolume else 0.0,confirmationRvol,targetLifecycleStatus,encodePatternGeometry(d,candleBatch.candles),priorPatternSetups.firstOrNull{old->old.symbol.equals(stock.symbol,true)&&old.pattern.equals(patternName,true)&&runCatching{JSONObject(old.savedGeometry).optLong("start_timestamp",0L)}.getOrDefault(0L)==d.startTimestamp}?.signalTimestamp?.takeIf{it>0L}?:d.detectedTimestamp,stateTimestamp=d.detectedTimestamp,
         signalAgeCandles=completedCandleAge(priorPatternSetups.firstOrNull{old->old.symbol.equals(stock.symbol,true)&&old.pattern.equals(patternName,true)&&runCatching{JSONObject(old.savedGeometry).optLong("start_timestamp",0L)}.getOrDefault(0L)==d.startTimestamp}?.signalTimestamp?.takeIf{it>0L}?:d.detectedTimestamp,candleBatch.candles),confirmationTimestamp=confirmationIndex?.let{candleBatch.candles[it].timestamp}?:if(confirmedBreak)d.detectedTimestamp else 0L))
       }
       // Run a second, isolated detector pass on the still-forming candle.
       // Provisional results are explicitly labelled and never enter simulation
       // eligibility, which continues to require BREAKOUT / BREAKDOWN statuses.
       // Upstox V3 intraday endpoint supplies the evolving current-session
       // candle. Weekly/monthly use the current unfinished period row from
       // their corresponding historical response.
       // Reuse the exact developing rows already separated from the merged candle feed.
       val developingRows=openRows
       val provisional = PatternScanAdapter.detectDeveloping(
        stock.symbol,scanTimeframe,candleBatch,developingRows,now,0.0
       )
       provisional.forEach{result->
        val d=result.detection
        val patternName=d.pattern.name.lowercase(Locale.US).split('_').joinToString(" "){it.replaceFirstChar{ch->ch.uppercase()}}
        val direction=when(d.direction){
         ChartPatternEngine.Direction.BULLISH->"Bullish"
         ChartPatternEngine.Direction.BEARISH->"Bearish"
         ChartPatternEngine.Direction.NEUTRAL->"Neutral"
        }
        val alreadyConfirmed=analytical.any{it.detection.pattern==d.pattern && it.detection.direction==d.direction}
        val liveTrigger=d.neckline?.takeIf{it.isFinite()&&it>0.0}?:if(d.direction==ChartPatternEngine.Direction.BULLISH)d.upperBoundary else d.lowerBoundary
        val liveCrossed=liveTrigger>0.0&&when(d.direction){
         ChartPatternEngine.Direction.BULLISH->d.latestClose>=liveTrigger&&((d.latestClose-liveTrigger)/liveTrigger*100.0)<=1.0
         ChartPatternEngine.Direction.BEARISH->d.latestClose<=liveTrigger&&((liveTrigger-d.latestClose)/liveTrigger*100.0)<=1.0
         ChartPatternEngine.Direction.NEUTRAL->false
        }
        val attemptText=if(liveCrossed)if(d.direction==ChartPatternEngine.Direction.BULLISH)"LIVE BREAKOUT ATTEMPT" else "LIVE BREAKDOWN ATTEMPT" else "DEVELOPING PATTERN"
        val liveVolumeText="$attemptText · LIVE CANDLE VOLUME · %s · RVOL %s (provisional until candle close)".format(
         Locale.US,d.volumeLabel,d.volumeRatio?.let{String.format(Locale.US,"%.2fx",it)}?:"unavailable")
        if(alreadyConfirmed){
         val setupIndex=setups.indexOfFirst{it.symbol==stock.symbol&&it.pattern==patternName&&it.direction==direction}
         if(setupIndex>=0){val existing=setups[setupIndex];setups[setupIndex]=existing.copy(note=(existing.note+" · "+liveVolumeText).take(1400))}
        }else{
         val boundary=when(d.direction){
          ChartPatternEngine.Direction.BULLISH->d.upperBoundary
          ChartPatternEngine.Direction.BEARISH->d.lowerBoundary
          ChartPatternEngine.Direction.NEUTRAL->if(d.upperDistanceAtr<=d.lowerDistanceAtr)d.upperBoundary else d.lowerBoundary
         }
         val context="PROVISIONAL · Developing candle · May change before candle close · Pattern quality %d/100 · %d confirmed swings · %s".format(Locale.US,d.qualityScore,d.swingPoints.size,liveVolumeText)
         setups.add(PatternTradeSetup(stock.symbol,patternName,direction,"DEVELOPING · PROVISIONAL",null,0.0,0.0,null,null,context,d.qualityScore,boundary,result.ltp,d.atr,
          if(d.direction==ChartPatternEngine.Direction.BULLISH)d.lowerBoundary else if(d.direction==ChartPatternEngine.Direction.BEARISH)d.upperBoundary else 0.0,
          signalTimestamp=d.swingPoints.maxOfOrNull{p->candleBatch.candles.getOrNull(p.confirmedIndex)?.timestamp?:0L}?:d.startTimestamp,
          stateTimestamp=d.detectedTimestamp))
        }
       }
       scanned++
       consecutiveTransportFailures=0
       completedSymbols.add(stock.symbol)
      }catch(e:Exception){
       failed++
       val message=(e.message?:e.javaClass.simpleName).take(160)
       val upper=message.uppercase(Locale.US)
       when{
        upper.contains("NO_DATA")||upper.contains("NO CANDLE")||upper.contains("EMPTY RESPONSE")-> {noData++;completedSymbols.add(stock.symbol)}
        upper.contains("HTTP 400")||upper.contains("HTTP 404")||upper.contains("INSTRUMENT")||upper.contains("INVALID")-> {invalid++;completedSymbols.add(stock.symbol)}
        else->{
         apiErrors++
         if(e is IOException||upper.contains("SOCKET")||upper.contains("CONNECTION ABORT")||upper.contains("UNABLE TO RESOLVE HOST")||upper.contains("UNKNOWNHOSTEXCEPTION")||upper.contains("TIMEOUT"))consecutiveTransportFailures++ else consecutiveTransportFailures=0
        }
       }
       if(failureSamples.size<8)failureSamples.add(stock.symbol+": "+message)
       recordAppLog("Pattern scan · "+stock.symbol+" · "+message)
       if(upper.contains("HTTP 401")||upper.contains("HTTP 403"))throw IllegalStateException("Upstox rejected the access token (HTTP "+(if(upper.contains("HTTP 401"))"401" else "403")+"). Reconnect Upstox in Settings.")
       if(consecutiveTransportFailures>=3)
        throw IllegalStateException("Network connection is unstable after automatic retries. Scan checkpoint saved; tap Resume after connectivity recovers.")
      }
      if(index%10==9){
       scanStatus="Processed "+completedSymbols.size+" / "+constituents.size+" · Data OK this run "+scanned+" · Short history "+shortHistory+" · No data "+noData+" · Invalid "+invalid+" · Network retries/errors "+apiErrors
       PatternScanForegroundService.updateProgress(this@MainActivity,scanStatus)
       savePatternResultsFor(scanUniverse,scanTimeframe,setups.toList(),candidates.toList(),scanStatus)
       prefs.edit().putStringSet(scanCheckpointKey,HashSet(completedSymbols)).apply()
       runOnUiThread{if(page=="Patterns"&&patternUniverse==scanUniverse&&patternTimeframe==scanTimeframe){patternSetups=deduplicatePatternSetups(setups);patternCandidates=candidates.toList();patternStatus=scanStatus;patternProgressView?.text=patternStatus}}
      }
      if(index%25==24)savePatternResultsFor(scanUniverse,scanTimeframe,setups.toList(),candidates.toList(),scanStatus)
      Thread.sleep(350L)
     }
     val finalSetups=deduplicatePatternSetups(setups)
     scanStatus="Timeframe: "+scanTimeframe+" · Index: "+universeLabelFor(scanUniverse)+"\nProcessed: "+completedSymbols.size+" / "+constituents.size+" · Data OK this run: "+scanned+"\nTotal Setups: "+countedPatternSetups(finalSetups).size+" · Other detections: "+(finalSetups.size-countedPatternSetups(finalSetups).size)+" · Additional candidates: "+candidates.distinct().size+"\nShort history: "+shortHistory+" · Rejected candle rows: "+rejectedCandleRows+" · Duplicate timestamps: "+duplicateCandleRows+"\nNo data: "+noData+" · Invalid instruments: "+invalid+" · API/network errors: "+apiErrors+(if(failureSamples.isNotEmpty())"\nExamples: "+failureSamples.joinToString(" | ") else "")
     if(completedSymbols.size<constituents.size)scanStatus+="\n"+(constituents.size-completedSymbols.size)+" instruments remain; tap Resume after the network is stable."
     savePatternResultsFor(scanUniverse,scanTimeframe,finalSetups,candidates,scanStatus)
     recordAppLog("Pattern scan completed · "+scanUniverse+" · "+scanTimeframe+" · processed "+completedSymbols.size+"/"+constituents.size+" · errors "+(noData+invalid+apiErrors))
     if(completedSymbols.size>=constituents.size)prefs.edit().remove(scanCheckpointKey).apply() else prefs.edit().putStringSet(scanCheckpointKey,HashSet(completedSymbols)).apply()
     runOnUiThread{
      patternLoading=false
      if(patternUniverse==scanUniverse&&patternTimeframe==scanTimeframe){
       patternSetups=finalSetups;patternCandidates=candidates;patternStatus=scanStatus
       if(page=="Patterns"){patternProgressView=null;render("Patterns")}
       // One batched quote refresh replaces per-stock quote calls.
       refreshPatternLiveQuotes()
      }
     }
     prefs.edit().putBoolean("pattern_scan_active",false).apply()
     PatternScanForegroundService.stop(this@MainActivity)
    }catch(e:Exception){scanStatus="Scan stopped: "+(e.message?:"API error")+"\nProcessed "+completedSymbols.size+" / "+constituents.size+" · Data OK this run "+scanned+" · No data "+noData+" · Invalid "+invalid+" · API/network "+apiErrors+(if(failureSamples.isNotEmpty())"\nExamples: "+failureSamples.joinToString(" | ") else "");recordAppLog("Pattern scan stopped · "+scanUniverse+" · "+scanTimeframe+" · "+(e.message?:e.javaClass.simpleName));savePatternResultsFor(scanUniverse,scanTimeframe,setups,candidates,scanStatus);prefs.edit().putStringSet(scanCheckpointKey,HashSet(completedSymbols)).apply();prefs.edit().putBoolean("pattern_scan_active",false).apply();PatternScanForegroundService.stop(this@MainActivity);runOnUiThread{patternLoading=false;if(patternUniverse==scanUniverse&&patternTimeframe==scanTimeframe){patternStatus=scanStatus;patternSetups=deduplicatePatternSetups(setups);patternCandidates=candidates;if(page=="Patterns"){patternProgressView=null;render("Patterns")}}}}

   }
  }}
  toolbar.post{
   val cached=prefs.getString(patternCacheKey(),"")?.isNotBlank()==true
   val resumeKey="pattern_completed_"+patternUniverse+"_"+patternTimeframe.lowercase(Locale.US).replace(" ","_")
   val hasPendingCheckpoint=prefs.getStringSet(resumeKey,emptySet())?.isNotEmpty()==true
   if(!patternLoading&&constituents.isNotEmpty()&&TokenVault.read(this).orEmpty().isNotBlank()&&(!cached||hasPendingCheckpoint)){patternScanButton?.performClick()}
  }
  val patternPalette=prefs.getString("palette","Slate & ink blue")?:"Slate & ink blue"
  val patternPrimary=paletteAccent(patternPalette)
  val patternSecondary=paletteSecondary(patternPalette)
  val patternGradientStart=blend(patternPrimary,patternSecondary,0.18f)
  val patternGradientEnd=blend(patternPrimary,Color.BLACK,0.30f)
  val progressBox=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(13),dp(11),dp(11),dp(11));background=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(patternGradientStart,patternPrimary,patternGradientEnd)).apply{cornerRadius=dp(20).toFloat();setStroke(dp(1),Color.argb(110,Color.red(patternSecondary),Color.green(patternSecondary),Color.blue(patternSecondary)))}}
  val pulseAccent=contrastOn(patternPrimary)
  val pulse=TextView(this).apply{text="◎";textSize=24f;gravity=Gravity.CENTER;setTextColor(pulseAccent);background=GradientDrawable().apply{shape=GradientDrawable.OVAL;setColor(Color.argb(65,Color.red(pulseAccent),Color.green(pulseAccent),Color.blue(pulseAccent)));setStroke(dp(1),Color.argb(185,Color.red(pulseAccent),Color.green(pulseAccent),Color.blue(pulseAccent)))}}
  val scanPulse=ValueAnimator.ofFloat(0.48f,1f).apply{duration=900L;repeatCount=ValueAnimator.INFINITE;repeatMode=ValueAnimator.REVERSE;addUpdateListener{val v=it.animatedValue as Float;pulse.alpha=v;pulse.scaleX=0.94f+0.08f*v;pulse.scaleY=0.94f+0.08f*v}}
  pulse.addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener{
   override fun onViewAttachedToWindow(v:View){if(!scanPulse.isStarted)scanPulse.start()}
   override fun onViewDetachedFromWindow(v:View){scanPulse.cancel()}
  })
  progressBox.addView(pulse,LinearLayout.LayoutParams(dp(40),dp(40)))
  val scanCopy=LinearLayout(this).apply{orientation=1;setPadding(dp(9),0,dp(5),0)}
  scanCopy.addView(txt(if(patternLoading)"Scanning Market" else "Latest Scan",14f,contrastOn(patternPrimary),true))
  patternProgressView=txt((if(patternStatus.startsWith("Live quotes refreshed"))patternStatus else patternStatus.lineSequence().firstOrNull().orEmpty())+(if(patternDataUpdatedAt>0L)" · Data as of "+java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(patternDataUpdatedAt)) else ""),9f,pulseAccent).apply{setPadding(0,dp(4),0,0);maxLines=2}
  scanCopy.addView(patternProgressView)
  progressBox.addView(scanCopy,LinearLayout.LayoutParams(0,-2,1f))
  val metrics=LinearLayout(this).apply{orientation=1;gravity=Gravity.CENTER}
  val countedSetups=countedPatternSetups(patternSetups)
  val totalSetups=countedSetups.size
  metrics.addView(txt(constituents.size.toString(),17f,contrastOn(patternPrimary),true).apply{gravity=Gravity.CENTER})
  metrics.addView(txt("Stocks",8f,pulseAccent))
  metrics.addView(txt(totalSetups.toString(),17f,contrastOn(patternPrimary),true).apply{gravity=Gravity.CENTER;setPadding(0,dp(5),0,0)})
  metrics.addView(txt("Setups",8f,pulseAccent))
  val liveBadge=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER;background=GradientDrawable().apply{setColor(Color.argb(if(dark)42 else 28,Color.red(patternPrimary),Color.green(patternPrimary),Color.blue(patternPrimary)));cornerRadius=dp(18).toFloat();setStroke(dp(1),paletteColors().divider)};setPadding(dp(7),0,dp(7),0)}
  val liveDot=txt("●",8f,pulseAccent,true)
  liveBadge.addView(liveDot)
  liveBadge.addView(txt(" LIVE",8f,contrastOn(patternPrimary),true))
  val liveBlink=ValueAnimator.ofFloat(0.18f,1f).apply{duration=620L;repeatCount=ValueAnimator.INFINITE;repeatMode=ValueAnimator.REVERSE;addUpdateListener{val v=it.animatedValue as Float;liveDot.alpha=v;liveDot.scaleX=0.9f+0.18f*v;liveDot.scaleY=0.9f+0.18f*v}}
  liveBadge.addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener{
   override fun onViewAttachedToWindow(v:View){if(!liveBlink.isStarted)liveBlink.start()}
   override fun onViewDetachedFromWindow(v:View){liveBlink.cancel();liveDot.alpha=1f;liveDot.scaleX=1f;liveDot.scaleY=1f}
  })
  progressBox.addView(liveBadge,LinearLayout.LayoutParams(dp(55),dp(30)))
  val progressLp=LinearLayout.LayoutParams(-1,-2);progressLp.bottomMargin=dp(12);content.addView(pulseSurface(progressBox,20),progressLp)
  val patternStatusSlices=listOf(
   Triple("Breakouts",countedSetups.count{it.status.equals("Breakout",true)},positive()),
   Triple("Ready up",countedSetups.count{it.status.equals("Ready to Break Out",true)},blend(positive(),accent,0.35f)),
   Triple("Breakdowns",countedSetups.count{it.status.equals("Breakdown",true)},negative()),
   Triple("Ready down",countedSetups.count{it.status.equals("Ready to Break Down",true)},blend(negative(),accent,0.35f))
  )
  distributionCard("PATTERN STATUS",patternStatusSlices.sumOf{it.second},patternStatusSlices)
  // User-selectable quality range; persisted independently of status/timeframe tabs.
  val qualityPrefs=prefs
  val qualityMin=qualityPrefs.getInt("pattern_quality_min",70).coerceIn(0,100)
  val qualityMax=qualityPrefs.getInt("pattern_quality_max",100).coerceIn(qualityMin,100)
  val qualityBox=LinearLayout(this).apply{orientation=1;setPadding(dp(12),dp(10),dp(12),dp(10));background=glassPanel(panel(),16)}
  val qualityHeader=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
  qualityHeader.addView(txt("STRUCTURE QUALITY RANGE",10f,ink(),true),LinearLayout.LayoutParams(0,-2,1f))
  val qualityValue=txt("$qualityMin–$qualityMax",12f,accent,true)
  qualityHeader.addView(qualityValue)
  qualityBox.addView(qualityHeader)
  qualityBox.addView(txt("Filter patterns by their current quality score",9f,muted()).apply{setPadding(0,dp(3),0,dp(5))})
  fun qualitySeek(initial:Int,onValue:(Int)->Unit,onDone:()->Unit):android.widget.SeekBar{
   return android.widget.SeekBar(this).apply{
    max=100;progress=initial
    setOnSeekBarChangeListener(object:android.widget.SeekBar.OnSeekBarChangeListener{
     override fun onProgressChanged(bar:android.widget.SeekBar?,value:Int,fromUser:Boolean){if(fromUser)onValue(value)}
     override fun onStartTrackingTouch(bar:android.widget.SeekBar?){}
     override fun onStopTrackingTouch(bar:android.widget.SeekBar?){onDone()}
    })
   }
  }
  var selectedQualityMin=qualityMin
  var selectedQualityMax=qualityMax
  val minLabel=txt("Minimum · $selectedQualityMin",9f,muted(),true)
  val maxLabel=txt("Maximum · $selectedQualityMax",9f,muted(),true)
  qualityBox.addView(minLabel)
  qualityBox.addView(qualitySeek(selectedQualityMin,{v->
   selectedQualityMin=v.coerceAtMost(selectedQualityMax)
   qualityPrefs.edit().putInt("pattern_quality_min",selectedQualityMin).apply()
   minLabel.text="Minimum · $selectedQualityMin";qualityValue.text="$selectedQualityMin–$selectedQualityMax"
  },{render("Patterns")}))
  qualityBox.addView(maxLabel)
  qualityBox.addView(qualitySeek(selectedQualityMax,{v->
   selectedQualityMax=v.coerceAtLeast(selectedQualityMin)
   qualityPrefs.edit().putInt("pattern_quality_max",selectedQualityMax).apply()
   maxLabel.text="Maximum · $selectedQualityMax";qualityValue.text="$selectedQualityMin–$selectedQualityMax"
  },{render("Patterns")}))
  val qualityPresets=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
  listOf(Triple("All",0,100),Triple("Moderate+",55,100),Triple("Strong+",70,100),Triple("Very strong",85,100)).forEach{(label,low,high)->
   val chip=txt(label,8f,accent,true).apply{setPadding(dp(7),dp(6),dp(7),dp(6));background=glassPanel(paletteColors().accentTint,10);setOnClickListener{
    qualityPrefs.edit().putInt("pattern_quality_min",low).putInt("pattern_quality_max",high).apply();render("Patterns")
   }}
   qualityPresets.addView(chip,LinearLayout.LayoutParams(0,-2,1f).apply{marginEnd=dp(3)})
  }
  qualityBox.addView(qualityPresets)
  val qualityLp=LinearLayout.LayoutParams(-1,-2);qualityLp.bottomMargin=dp(9);content.addView(qualityBox,qualityLp)
  // Confirmation-age is a display-only filter. It never changes scanning or stored pattern results.
  val agePrefs=prefs
  val ageLimit=agePrefs.getInt("pattern_confirmation_age_days",30).coerceIn(1,120)
  val ageBox=LinearLayout(this).apply{orientation=1;setPadding(dp(12),dp(10),dp(12),dp(10));background=glassPanel(panel(),16)}
  val ageHeader=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
  ageHeader.addView(txt("CONFIRMATION AGE",10f,ink(),true),LinearLayout.LayoutParams(0,-2,1f))
  val ageValue=txt("Last $ageLimit days",12f,accent,true)
  ageHeader.addView(ageValue);ageBox.addView(ageHeader)
  ageBox.addView(txt("Show confirmed patterns within the selected number of days.",9f,muted()).apply{setPadding(0,dp(3),0,dp(5))})
  val ageSeek=android.widget.SeekBar(this).apply{
   max=119;progress=ageLimit-1
   setOnSeekBarChangeListener(object:android.widget.SeekBar.OnSeekBarChangeListener{
    override fun onProgressChanged(bar:android.widget.SeekBar?,value:Int,fromUser:Boolean){if(fromUser){val v=(value+1).coerceIn(1,120);ageValue.text="Last $v days";agePrefs.edit().putInt("pattern_confirmation_age_days",v).apply()}}
    override fun onStartTrackingTouch(bar:android.widget.SeekBar?){}
    override fun onStopTrackingTouch(bar:android.widget.SeekBar?){render("Patterns")}
   })
  }
  ageBox.addView(ageSeek)
  val ageLp=LinearLayout.LayoutParams(-1,-2);ageLp.bottomMargin=dp(9);content.addView(ageBox,ageLp)
  val qualityFilteredSetups=patternSetups.filter{it.qualityScore in qualityMin..qualityMax}
  val nowMillis=System.currentTimeMillis()
  // Confirmation age applies only to completed, confirmed breakouts/breakdowns.
  // Ready, detected, negated, achieved and candlestick categories remain visible
  // regardless of confirmation timestamp or selected age window.
  val qualityAndAgeFilteredSetups=qualityFilteredSetups.filter{setup->
   if(setup.status.equals("Breakout",true)||setup.status.equals("Breakdown",true)){
    val confirmedAt=setup.confirmationTimestamp
    confirmedAt>0L && nowMillis-confirmedAt<=ageLimit*24L*60L*60L*1000L
   }else true
  };
  val signalTabs=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
  val signalLabels=listOf("Confirmed\nBreakouts","Ready to\nBreak Out","Confirmed\nBreakdowns","Ready to\nBreak Down")
  val signalKeys=listOf("Breakout","Ready to Break Out","Breakdown","Ready to Break Down")
  val signalCounts=signalKeys.map{status->qualityAndAgeFilteredSetups.count{PatternScanAdapter.isCountedSetupStatus(it.status)&&it.targetLifecycleStatus!="ACHIEVED"&&it.status.equals(status,true)}}
  val signalIcons=listOf("↗","⌃","↘","⌄")
  signalKeys.forEachIndexed{idx,key->
   val selected=patternSignalFilter.equals(key,true)
   val tile=LinearLayout(this).apply{orientation=1;gravity=Gravity.CENTER;setPadding(dp(1),dp(5),dp(1),dp(5));background=GradientDrawable().apply{cornerRadius=dp(11).toFloat();setColor(if(selected)paletteColors().accentTint else panel());setStroke(dp(if(selected)2 else 1),if(selected)paletteColors().primary else paletteColors().divider)};elevation=if(selected)dp(2).toFloat() else dp(1).toFloat();setOnClickListener{patternSignalFilter=if(selected)"All signals" else key;render("Patterns")}}
   val top=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER}
   top.addView(txt(signalIcons[idx],12f,ink(),true))
   top.addView(txt(signalCounts[idx].toString(),9f,muted(),true).apply{setPadding(dp(2),0,0,0)})
   tile.addView(top)
   tile.addView(txt(signalLabels[idx],7f,ink(),true).apply{gravity=Gravity.CENTER;textAlignment=View.TEXT_ALIGNMENT_CENTER;setPadding(0,dp(3),0,0);maxLines=2;minLines=2;includeFontPadding=false})
   val lp=LinearLayout.LayoutParams(0,dp(56),1f);lp.marginEnd=dp(3);signalTabs.addView(tile,lp)
  }
  val tabsLp=LinearLayout.LayoutParams(-1,-2);tabsLp.bottomMargin=dp(10);content.addView(signalTabs,tabsLp)
  fun patternEmpty(title:String,description:String){
   val box=LinearLayout(this).apply{orientation=1;setPadding(dp(12),dp(10),dp(12),dp(10));background=glassPanel(panel(),16)}
   box.addView(txt(title,12f,ink(),true))
   box.addView(txt(description,10f,muted()).apply{setPadding(0,dp(3),0,0);maxLines=2})
   content.addView(box,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(8)})
  }
  fun addSignalCard(symbol:String,pattern:String,bullish:Boolean,confirmed:Boolean,ltp:Double,trigger:Double,target:Double,invalidation:Double,potential:Double,distance:Double,statusLabel:String?=null,selectedSetup:PatternTradeSetup?=null){
   val matchingSetup=selectedSetup?:patternSetups.firstOrNull{it.symbol.equals(symbol,true)&&it.pattern.equals(pattern,true)&&it.status.equals(statusLabel?:it.status,true)}
   val signalColor=when(matchingSetup?.direction?.lowercase(Locale.US)){"bullish"->positive();"bearish"->negative();else->accent}
   val box=LinearLayout(this).apply{
    orientation=0;background=glassPanel(panel(),22);elevation=dp(3).toFloat();isClickable=true;isFocusable=true
    setOnClickListener{openPatternChart(symbol,pattern,matchingSetup)}
   }
   box.addView(View(this).apply{setBackgroundColor(signalColor)},LinearLayout.LayoutParams(dp(3),-1))
   val body=LinearLayout(this).apply{orientation=1;setPadding(dp(13),dp(12),dp(13),dp(12))}
   val top=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
   top.addView(TextView(this).apply{text=symbol.take(1);textSize=17f;typeface=Typeface.DEFAULT_BOLD;gravity=Gravity.CENTER;setTextColor(accent);background=GradientDrawable().apply{shape=GradientDrawable.OVAL;setColor(paletteColors().accentTint)}},LinearLayout.LayoutParams(dp(38),dp(38)))
   val name=LinearLayout(this).apply{orientation=1;setPadding(dp(9),0,dp(5),0)}
   name.addView(txt(symbol,15f,ink(),true))
   name.addView(txt(pattern,11f,muted()).apply{maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END})
   matchingSetup?.let{setup->
    val dateFormat=java.text.SimpleDateFormat("dd MMM yyyy",Locale.US)
    val confirmedDate=setup.confirmationTimestamp.takeIf{it>0L}?.let{dateFormat.format(java.util.Date(it))}?: "Not confirmed"
    val confirmationLabel=if(setup.direction.equals("Bearish",true)) "Breakdown Confirmed" else "Breakout Confirmed"
    name.addView(txt("$confirmationLabel · $confirmedDate",8f,muted()))
   }
   top.addView(name,LinearLayout.LayoutParams(0,-2,1f))
   top.addView(txt("CHART",8f,accent,true).apply{
    setPadding(dp(5),dp(7),dp(7),dp(7));contentDescription="Open completed-candle chart with pattern overlays"
    setOnClickListener{openPatternChart(symbol,pattern,matchingSetup)}
   })
   top.addView(txt("SIMULATE  ›",8f,accent,true).apply{
    setPadding(dp(5),dp(7),0,dp(7));setOnClickListener{openPatternChart(symbol,pattern,matchingSetup)}
   })
   body.addView(top)
   // Keep cards focused on stock, formation, timeframe and direction.
   // Lifecycle explanations and simulation metrics belong on the detail page.
   body.addView(txt(patternTimeframe+" · "+(matchingSetup?.direction?:if(bullish)"Bullish" else "Bearish"),9f,muted(),true)
    .apply{setPadding(dp(47),dp(7),0,0);maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END})
   val effectiveStatus=matchingSetup?.status?:statusLabel.orEmpty()
   if(effectiveStatus=="Ready to Break Out"||effectiveStatus=="Ready to Break Down"){
    val neckline=trigger.takeIf{it.isFinite()&&it>0.0}?:matchingSetup?.neckline?.takeIf{it.isFinite()&&it>0.0}
    val marketPrice=ltp.takeIf{it.isFinite()&&it>0.0}
    if(neckline!=null&&marketPrice!=null){
     val distancePct=(kotlin.math.abs(neckline-marketPrice)/neckline)*100.0
     val directionText=if(effectiveStatus=="Ready to Break Out")"below neckline" else "above neckline"
     val distanceText=String.format(Locale.US,"%.2f%% %s · LTP ₹%.2f / Neckline ₹%.2f",distancePct,directionText,marketPrice,neckline)
     body.addView(txt("NECKLINE DISTANCE  "+distanceText,9f,accent,true)
      .apply{setPadding(dp(47),dp(5),0,0);maxLines=2})
    }else{
     body.addView(txt("NECKLINE DISTANCE  Unavailable",9f,muted(),true)
      .apply{setPadding(dp(47),dp(5),0,0)})
    }
   }
   matchingSetup?.let{setup->
    val score=setup.qualityScore.coerceIn(0,100)
    val grade=when{
     score>=85->"EXCELLENT"
     score>=75->"STRONG"
     score>=65->"GOOD"
     score>=50->"FAIR"
     else->"WEAK"
    }
    val gradeColor=when{
     score>=85->positive()
     score>=75->blend(positive(),accent,0.25f)
     score>=65->accent
     score>=50->muted()
     else->negative()
    }
    val qualityRow=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(47),dp(6),0,0)}
    qualityRow.addView(txt("QUALITY",8f,muted(),true))
    qualityRow.addView(txt("$score/100",11f,gradeColor,true).apply{setPadding(dp(7),0,dp(5),0)})
    val gradeBadgeBackground=blend(gradeColor,panel(),if(dark)0.28f else 0.16f)
    qualityRow.addView(txt(grade,8f,contrastOn(gradeBadgeBackground),true).apply{
     setPadding(dp(7),dp(4),dp(7),dp(4))
     background=GradientDrawable().apply{cornerRadius=dp(8).toFloat();setColor(gradeBadgeBackground);setStroke(dp(1),gradeColor)}
    })
    body.addView(qualityRow)
    val reliabilitySuffix=patternTimeframe.lowercase(Locale.US).replace(" ","_")+"_"+setup.pattern.lowercase(Locale.US).replace(" ","_")
    val historicalKey="pattern_hist_rel_"+setup.symbol.lowercase(Locale.US)+"_"+reliabilitySuffix
    val ownHistorical=runCatching{prefs.getString(historicalKey,null)?.let{org.json.JSONObject(it)}}.getOrNull()
    val ownFavourable=ownHistorical?.optInt("favourable",0)?:0
    val ownAdverse=ownHistorical?.optInt("adverse",0)?:0
    val ownSameBar=ownHistorical?.optInt("sameBar",0)?:0
    val ownResolved=ownFavourable+ownAdverse+ownSameBar
    var pooledFavourable=0
    var pooledAdverse=0
    var pooledSameBar=0
    prefs.all.forEach{(key,value)->
     if(key.startsWith("pattern_hist_rel_")&&key.endsWith("_"+reliabilitySuffix)&&value is String){
      val sample=runCatching{org.json.JSONObject(value)}.getOrNull()
      if(sample!=null){
       pooledFavourable+=sample.optInt("favourable",0)
       pooledAdverse+=sample.optInt("adverse",0)
       pooledSameBar+=sample.optInt("sameBar",0)
      }
     }
    }
    val pooledResolved=pooledFavourable+pooledAdverse+pooledSameBar
    val ownReliability=if(ownResolved>0)ownFavourable.toDouble()/ownResolved*100.0 else Double.NaN
    val pooledReliability=if(pooledResolved>0)pooledFavourable.toDouble()/pooledResolved*100.0 else Double.NaN
    fun evidenceLabel(count:Int)=when{
     count==0->"No historical sample"
     count<10->"Very limited evidence"
     count<20->"Limited evidence"
     count<30->"Moderate evidence"
     count<50->"Better sample"
     else->"Larger sample"
    }
    // Historical reliability typography follows the active palette in both light and dark mode.
    // Keep labels and evidence notes muted, primary figures on the theme text colour,
    // and use the palette accent only to distinguish the percentage itself.
    val historicalBlock=LinearLayout(this).apply{orientation=1;setPadding(dp(47),dp(7),0,0)}
    val reliabilityHeader=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
    reliabilityHeader.addView(txt("HISTORICAL RELIABILITY",8f,muted(),true),LinearLayout.LayoutParams(0,-2,1f))
    val checkingKey="pattern_reliability_checking_"+historicalKey
    lateinit var checkButton:Button
    checkButton=btn(if(prefs.getBoolean(checkingKey,false))"Checking…" else if(ownResolved>0)"Refresh" else "Check",ownResolved==0){
     if(prefs.getBoolean(checkingKey,false))return@btn
     val token=TokenVault.read(this@MainActivity)
     if(token.isNullOrBlank()){toast("Connect Upstox to check historical reliability.");return@btn}
     val selectedUniverse=patternUniverse
     val selectedTimeframe=patternTimeframe
     val selectedSymbol=setup.symbol
     val selectedPattern=setup.pattern
     val selectedKey=historicalKey
     val universeRows=runCatching{org.json.JSONArray(prefs.getString("universe_instruments_"+selectedUniverse,"[]")?:"[]")}.getOrNull()
     var instrumentKey=""
     if(universeRows!=null)for(i in 0 until universeRows.length()){
      val row=universeRows.optJSONObject(i)?:continue
      if(row.optString("symbol").equals(selectedSymbol,true)){instrumentKey=row.optString("instrument_key");break}
     }
     if(instrumentKey.isBlank()){toast("Instrument key not found. Run a full scan for this index first.");return@btn}
     prefs.edit().putBoolean(checkingKey,true).apply()
     checkButton.text="Checking…";checkButton.isEnabled=false
     thread(name="PatternReliability-"+selectedSymbol){
      try{
       val (unit,interval)=timeframeSpec(selectedTimeframe)
       val today=LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"))
       val from=PatternTimeframeRules.lookbackStart(selectedTimeframe,today).toString()
       val encoded=java.net.URLEncoder.encode(instrumentKey,"UTF-8")
       val url="https://api.upstox.com/v3/historical-candle/"+encoded+"/"+unit+"/"+interval+"/"+today+"/"+from
       val request=Request.Builder().url(url).header("Accept","application/json").header("Authorization","Bearer "+token).build()
       val historyRows=http.newCall(request).execute().use{response->
        val responseBody=response.body?.string().orEmpty()
        if(!response.isSuccessful)throw IllegalStateException("Historical data HTTP "+response.code)
        val rows=JSONObject(responseBody).getJSONObject("data").getJSONArray("candles")
        (0 until rows.length()).mapNotNull{rows.optJSONArray(it)}
       }
       if(historyRows.isEmpty())throw IllegalStateException("No historical candles returned")
       val intradayRows=if(selectedTimeframe in listOf("30 Min","1 Hour","2 Hour","4 Hour")){
        val intradayUrl="https://api.upstox.com/v3/historical-candle/intraday/"+encoded+"/"+unit+"/"+interval
        http.newCall(Request.Builder().url(intradayUrl).header("Accept","application/json").header("Authorization","Bearer "+token).build()).execute().use{response->
         val responseBody=response.body?.string().orEmpty()
         if(!response.isSuccessful)throw IllegalStateException("Intraday data HTTP "+response.code)
         val rows=JSONObject(responseBody).getJSONObject("data").getJSONArray("candles")
         (0 until rows.length()).mapNotNull{rows.optJSONArray(it)}
        }
       }else emptyList()
       val now=java.time.OffsetDateTime.now(java.time.ZoneId.of("Asia/Kolkata"))
       val (completedRows,_)=PatternScanAdapter.splitCompletedAndDevelopingRows(historyRows,intradayRows,selectedTimeframe,now)
       val batch=PatternScanAdapter.parseCompletedRows(completedRows,System.currentTimeMillis())
       if(batch.candles.size<ChartPatternEngine.MIN_HISTORY_BARS)throw IllegalStateException("Insufficient completed candle history")
       val type=ChartPatternEngine.PatternType.values().firstOrNull{it.name.replace('_',' ').equals(selectedPattern,true)}
        ?:throw IllegalStateException("Pattern type mapping unavailable")
       val replay=PatternHistoricalValidationEngine.replay(candles=batch.candles,timeframe=selectedTimeframe,horizonBars=20,trainingFraction=0.70,minimumHoldoutEvents=30)
       val metrics=replay.holdoutByPattern[type]?:throw IllegalStateException("No historical occurrences found for this pattern")
       val favourable=metrics.favourableFirst;val adverse=metrics.adverseFirst;val sameBar=metrics.sameBar
       val resolved=favourable+adverse+sameBar
       if(resolved==0)throw IllegalStateException("No resolved historical outcomes found")
       val precision=favourable.toDouble()/resolved*100.0
       prefs.edit().putString(selectedKey,JSONObject().put("precision",precision).put("resolved",resolved)
        .put("favourable",favourable).put("adverse",adverse).put("sameBar",sameBar)
        .put("signals",metrics.detections).put("source","ON_DEMAND_CARD")
        .put("updatedAt",System.currentTimeMillis()).toString()).apply()
       runOnUiThread{prefs.edit().putBoolean(checkingKey,false).apply();if(page=="Patterns")render("Patterns");toast("Historical reliability updated · "+selectedSymbol+" · "+selectedPattern)}
      }catch(error:Exception){
       runOnUiThread{prefs.edit().putBoolean(checkingKey,false).apply();if(page=="Patterns")render("Patterns");toast("Reliability check failed: "+(error.message?:error.javaClass.simpleName))}
      }
     }
    }
    reliabilityHeader.addView(checkButton)
    historicalBlock.addView(reliabilityHeader)
    if(ownResolved>0){
     val ownLine=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(0,dp(3),0,0)}
     ownLine.addView(txt("STOCK · ",9f,ink(),true))
     ownLine.addView(txt(String.format(Locale.US,"%.1f%%",ownReliability),9f,accent,true))
     ownLine.addView(txt(" · "+ownFavourable+" success / "+ownResolved+" resolved",9f,ink(),true))
     historicalBlock.addView(ownLine)
     historicalBlock.addView(txt((ownAdverse+ownSameBar).toString()+" unsuccessful · "+evidenceLabel(ownResolved),8f,muted()))
    }else{
     historicalBlock.addView(txt("STOCK · Not checked yet · no reliability claim",8f,muted()).apply{setPadding(0,dp(3),0,0)})
    }
    if(pooledResolved>0){
     val pooledLine=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(0,dp(3),0,0)}
     pooledLine.addView(txt("POOLED NSE · ",9f,ink(),true))
     pooledLine.addView(txt(String.format(Locale.US,"%.1f%%",pooledReliability),9f,accent,true))
     pooledLine.addView(txt(" · "+pooledFavourable+" success / "+pooledResolved+" resolved",9f,ink(),true))
     historicalBlock.addView(pooledLine)
     historicalBlock.addView(txt((pooledAdverse+pooledSameBar).toString()+" unsuccessful · "+evidenceLabel(pooledResolved),8f,muted()))
    }else{
     historicalBlock.addView(txt("POOLED NSE · No checked historical examples",8f,muted()).apply{setPadding(0,dp(3),0,0)})
    }
    body.addView(historicalBlock)
   }
   if((statusLabel=="Breakout"||statusLabel=="Breakdown")&&matchingSetup!=null){
    val p=matchingSetup
    val volumeText=if(p.confirmationVolume>0.0)String.format(Locale.US,"%,.0f",p.confirmationVolume) else "Unavailable"
    val averageText=if(p.confirmationAverageVolume20>0.0)String.format(Locale.US,"%,.0f",p.confirmationAverageVolume20) else "Unavailable"
    val rvolText=if(p.confirmationRelativeVolume>0.0)String.format(Locale.US,"%.2fx",p.confirmationRelativeVolume) else "Unavailable"
    val strength=when{
     p.confirmationRelativeVolume<=0.0->"Unavailable"
     p.confirmationRelativeVolume<0.8->"Weak"
     p.confirmationRelativeVolume<1.2->"Normal"
     p.confirmationRelativeVolume<1.5->"Above average"
     p.confirmationRelativeVolume<2.0->"Strong"
     else->"Very strong"
    }
    val details=LinearLayout(this).apply{orientation=1;setPadding(dp(47),dp(8),0,0)}
    if(p.tentativeTarget>0.0){
     val targetLabel=when(p.targetLifecycleStatus){
      "ACHIEVED"->"TARGET ACHIEVED"
      "ACTIVE"->"Indicative target"
      else->"Tentative target"
     }
     val targetColor=if(p.targetLifecycleStatus=="ACHIEVED")muted() else positive()
     details.addView(txt(targetLabel+" · "+money(p.tentativeTarget),10f,targetColor,true))
    }
    details.addView(txt("Confirmation candle volume · "+volumeText,9f,ink()))
    details.addView(txt("Previous 20-candle average · "+averageText,9f,muted()))
    details.addView(txt("Relative volume · "+rvolText+" · "+strength,9f,muted(),true))
    body.addView(details)
   }
   box.addView(body,LinearLayout.LayoutParams(0,-2,1f))
   val lp=LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(9);content.addView(box,lp)
  }
  val statusDescriptions=mapOf(
   "Ready to Break Out" to "Bullish formation approaching its upper boundary, measured in ATR.",
   "Breakout" to "Completed candle close is beyond the formation's upper boundary.",
   "Ready to Break Down" to "Bearish formation approaching its lower boundary, measured in ATR.",
   "Breakdown" to "Completed candle close is below the formation's lower boundary.",
   "DEVELOPING · PROVISIONAL" to "A possible formation from the unfinished candle. Required swing points or geometry are not yet confirmed; it can change or disappear at candle close.",
   "Detected" to "A fully formed pattern: required swing pivots and pattern geometry are confirmed. Its trigger has not yet met the Ready or Breakout/Breakdown rules.",
   "Negated" to "A previously identified formation whose structural invalidation boundary was breached on a completed candle. Kept visible for audit, not treated as active."
  )
  signalKeys.forEach{status->
   if(patternSignalFilter!="All signals"&&!patternSignalFilter.equals(status,true))return@forEach
   heading(status,statusDescriptions[status]?: "Analytical chart-pattern status.")
   val matches=qualityAndAgeFilteredSetups.filter{!it.pattern.startsWith("Candlestick ·",true)&&it.status.equals(status,true)&&(!(status=="Breakout"||status=="Breakdown")||it.targetLifecycleStatus!="ACHIEVED")}.sortedWith(compareByDescending<PatternTradeSetup>{it.signalTimestamp}.thenByDescending{it.qualityScore})
   if(matches.isEmpty())patternEmpty("No stocks in this status","No detections currently match this status for the selected index and timeframe.")
   else matches.take(100).forEach{setup->
    val bullish=setup.direction.equals("Bullish",true)
    addSignalCard(setup.symbol,setup.pattern,bullish,status=="Breakout"||status=="Breakdown",setup.ltp?:0.0,setup.neckline,0.0,0.0,Double.NaN,0.0,setup.status,setup)
   }
  }
  if(patternSignalFilter=="All signals"){
   val achieved=qualityAndAgeFilteredSetups.filter{!it.pattern.startsWith("Candlestick ·",true)&&(it.status=="Breakout"||it.status=="Breakdown")&&it.targetLifecycleStatus=="ACHIEVED"}.sortedWith(compareByDescending<PatternTradeSetup>{it.signalTimestamp}.thenByDescending{it.qualityScore})
   if(achieved.isNotEmpty()){
    heading("Achieved Targets","Completed measured-move targets · retained for historical review, excluded from active breakout/breakdown lists and active signal counts.")
    achieved.take(200).forEach{setup->
     addSignalCard(setup.symbol,setup.pattern,setup.direction.equals("Bullish",true),false,
      setup.ltp?:0.0,setup.neckline,0.0,setup.invalidationLevel,Double.NaN,Double.NaN,setup.status,setup)
    }
   }
   val negated=qualityAndAgeFilteredSetups.filter{!it.pattern.startsWith("Candlestick ·",true)&&it.status=="Negated"}.sortedWith(compareByDescending<PatternTradeSetup>{it.signalTimestamp}.thenByDescending{it.qualityScore})
   if(negated.isNotEmpty()){
    heading("Failed / Negated Patterns","A previously confirmed breakout or breakdown that a later completed candle closed back through its neckline. Retained for review, excluded from active signal counts.")
    negated.take(100).forEach{setup->
     addSignalCard(setup.symbol,setup.pattern,setup.direction.equals("Bullish",true),false,
      setup.ltp?:0.0,setup.neckline,0.0,setup.invalidationLevel,Double.NaN,Double.NaN,"Negated",setup)
    }
   }
   val detected=qualityAndAgeFilteredSetups.filter{!it.pattern.startsWith("Candlestick ·",true)&&it.status=="Detected"}.sortedWith(compareByDescending<PatternTradeSetup>{it.signalTimestamp}.thenByDescending{it.qualityScore})
   if(detected.isNotEmpty()||patternCandidates.isNotEmpty()){
    heading("Detected · Not Yet Classified","All currently valid formations, including those outside the 1% readiness band. Ready and confirmed signals remain separate. Quality is a structure score, not breakout probability.")
    detected.take(200).forEach{setup->
     val bullish=setup.direction.equals("Bullish",true)
     val price=setup.ltp?.takeIf{it.isFinite()&&it>0.0}
     val trigger=setup.neckline.takeIf{it.isFinite()&&it>0.0}
     val distancePct=if(price!=null&&trigger!=null)kotlin.math.abs(price-trigger)/trigger*100.0 else null
     val explanation=when{
      trigger==null->"Neckline unavailable · open chart to inspect trigger levels"
      price==null->"Neckline "+money(trigger)+" · latest price unavailable"
      distancePct==null->"Distance to neckline unavailable"
      distancePct<=1.0 && ((bullish&&price<trigger)||(!bullish&&price>trigger))->
       String.format(Locale.US,"%.2f%% from %s neckline · within 1%% readiness band; status needs review",distancePct,if(bullish)"breakout" else "breakdown")
      distancePct<=1.0->
       String.format(Locale.US,"Price has crossed the %s neckline by %.2f%% · check breakout/breakdown confirmation",if(bullish)"breakout" else "breakdown",distancePct)
      else->
       String.format(Locale.US,"%.2f%% away from %s neckline · outside 1%% readiness band",distancePct,if(bullish)"breakout" else "breakdown")
     }
     val row=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(12),dp(10),dp(8),dp(10));background=glassPanel(panel(),12);isClickable=true;isFocusable=true;setOnClickListener{openPatternChart(setup.symbol,setup.pattern,setup)}}
     val copy=LinearLayout(this).apply{orientation=1}
     copy.addView(txt(setup.symbol,12f,ink(),true))
     copy.addView(txt(setup.pattern+" · "+setup.direction+" · Quality "+setup.qualityScore+"/100",9f,muted()))
     copy.addView(txt("Price "+(price?.let{money(it)}?: "—")+" · Neckline "+(trigger?.let{money(it)}?: "—"),9f,ink(),true).apply{setPadding(0,dp(4),0,0)})
     copy.addView(txt(explanation,9f,muted()).apply{setPadding(0,dp(2),0,0);maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END})
     row.addView(copy,LinearLayout.LayoutParams(0,-2,1f))
     row.addView(txt("CHART  ›",8f,accent,true))
     content.addView(row,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(6)})
    }
    patternCandidates.distinct().sortedBy{it.first}.take(200).forEach{candidate->
     val row=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(12),dp(9),dp(8),dp(9));background=glassPanel(panel(),12);isClickable=true;isFocusable=true;setOnClickListener{openPatternChart(candidate.first,candidate.second)}}
     val copy=LinearLayout(this).apply{orientation=1}
     copy.addView(txt(candidate.first,12f,ink(),true))
     copy.addView(txt(candidate.second+" · Additional candidate",9f,muted()))
     row.addView(copy,LinearLayout.LayoutParams(0,-2,1f))
     row.addView(txt("CHART  ›",8f,accent,true))
     content.addView(row,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(6)})
    }
   }
  }
  val candleObservations=qualityAndAgeFilteredSetups.filter{it.pattern.startsWith("Candlestick ·",true)}
   .sortedWith(compareByDescending<PatternTradeSetup>{it.signalTimestamp}.thenByDescending{it.qualityScore})
  if(candleObservations.isNotEmpty()){
   heading("Candlestick Observations","Independent latest-completed-candle signals; descriptive only, not chart formations or trade entries.")
   candleObservations.take(200).forEach{setup->
    val row=LinearLayout(this).apply{
     orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(12),dp(10),dp(10),dp(10))
     background=glassPanel(panel(),12);isClickable=true;isFocusable=true
     contentDescription="Open "+setup.symbol+" "+setup.pattern.removePrefix("Candlestick ·").trim()+" candlestick chart"
     setOnClickListener{openPatternChart(setup.symbol,setup.pattern,setup)}
    }
    val copy=LinearLayout(this).apply{orientation=1}
    copy.addView(txt(setup.symbol+" · "+setup.pattern.removePrefix("Candlestick ·").trim(),12f,ink(),true))
    val date=setup.signalTimestamp.takeIf{it>0L}?.let{java.text.SimpleDateFormat("dd MMM yyyy",Locale.US).format(java.util.Date(it))}?: "Unavailable"
    copy.addView(txt(setup.direction+" · Detected "+date,9f,muted()))
    row.addView(copy,LinearLayout.LayoutParams(0,-2,1f))
    row.addView(txt("CHART  ›",8f,accent,true))
    content.addView(row,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(6)})
   }
  }

  }
 private fun stocksForUniverse(universe:String,unit:String):List<Stock>{
  val raw=prefs.getString("scan_results_"+universe+"_"+unit,"[]")?:"[]"
  val result=mutableListOf<Stock>()
  try{
   val arr=org.json.JSONArray(raw)
   for(i in 0 until arr.length()){
    val o=arr.getJSONObject(i)
    result.add(Stock(o.optString("symbol"),o.optDouble("close"),o.optDouble("ema20"),o.optDouble("ema50"),o.optDouble("ema200"),o.optString("signal"),o.optBoolean("golden"),o.optBoolean("death"),o.optDouble("volume"),o.optDouble("average_volume_20"),o.optDouble("relative_volume"),o.optInt("candle_count"),o.optBoolean("ema20_available",o.optDouble("ema20")>0),o.optBoolean("ema50_available",o.optDouble("ema50")>0),o.optBoolean("ema200_available",o.optDouble("ema200")>0),o.optDouble("open"),o.optDouble("high"),o.optDouble("low"),o.optDouble("resistance_20"),o.optBoolean("breakout"),o.optBoolean("breakout_confirmed"),o.optString("instrument_key"),o.optDouble("ltp"),o.optDouble("change_pct")))
   }
  }catch(_:Exception){}
  return result
 }

 private fun indexConstituentRow(s:Stock):View{
  val row=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(0,dp(8),0,dp(8));setOnClickListener{selected=s;render("Details")}}
  row.addView(txt(s.symbol,13f,ink(),true),LinearLayout.LayoutParams(0,-2,1f))
  row.addView(txt(if(s.ltp>0.0)money(s.ltp) else "—",12f,muted()))
  val pct=if(s.ltp>0.0)String.format(Locale.US,"%+.2f%%",s.changePct) else "—"
  row.addView(txt(pct,12f,if(s.ltp>0.0&&s.changePct>=0)positive() else if(s.ltp>0.0)negative() else muted(),true).apply{gravity=Gravity.RIGHT},LinearLayout.LayoutParams(dp(78),-2))
  return row
 }
 private fun moverRow(rank:Int,s:Stock,gainer:Boolean):View{
  val row=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(0,dp(5),0,dp(5));setOnClickListener{selected=s;render("Details")}}
  row.addView(txt(String.format(Locale.US,"%02d",rank),11f,muted(),true),LinearLayout.LayoutParams(dp(28),-2))
  row.addView(txt(s.symbol,13f,ink(),true),LinearLayout.LayoutParams(0,-2,1f))
  row.addView(txt(money(s.ltp),11f,muted()))
  row.addView(txt(String.format(Locale.US,"%+.2f%%",s.changePct),12f,if(gainer)positive() else negative(),true).apply{gravity=Gravity.RIGHT},LinearLayout.LayoutParams(dp(76),-2))
  return row
 }
 private fun logsPage(){
  heading("Logs","Recent application errors and diagnostic events stored on this device.")
  val entries=prefs.getString("app_logs","")?.lines()?.filter{it.isNotBlank()}?:emptyList()
  if(entries.isEmpty())card("No recorded errors","Errors and scan failures will appear here when captured.")
  else entries.asReversed().forEach{card(it)}
  content.addView(btn("Clear logs"){prefs.edit().remove("app_logs").apply();render("Logs")})
 }
 private fun recordAppLog(message:String){
  val old=prefs.getString("app_logs","")?.lines()?.filter{it.isNotBlank()}?:emptyList()
  val entry=java.time.LocalDateTime.now().toString()+" · "+message.replace("\n"," ").take(500)
  prefs.edit().putString("app_logs",(old+entry).takeLast(100).joinToString("\n")).apply()
 }
 private fun recordBackgroundLog(message:String){
  val p=getSharedPreferences("ema_preferences",MODE_PRIVATE)
  val old=p.getString("app_logs","")?.lines()?.filter{it.isNotBlank()}?:emptyList()
  val entry=java.time.LocalDateTime.now().toString()+" · "+message.replace("\n"," ").take(500)
  p.edit().putString("app_logs",(old+entry).takeLast(100).joinToString("\n")).apply()
 }
 private fun testLiveQuoteConnection(statusView:TextView){
  val token=TokenVault.read(this).orEmpty()
  if(token.isBlank()){statusView.text="No saved Upstox token. Save your token above first.";return}
  val stockKey=stocks.firstOrNull{it.instrumentKey.isNotBlank()}?.instrumentKey ?: "NSE_EQ|INE002A01018"
  val indexKey=liveNseIndices.first().second
  statusView.text="Testing one stock and one index quote securely…"
  thread(name="NsePulse-QuoteDiagnostics"){
   fun probe(key:String):String{
    return try{
     val url="https://api.upstox.com/v3/market-quote/ltp?instrument_key="+java.net.URLEncoder.encode(key,"UTF-8")
     val request=Request.Builder().url(url).header("Accept","application/json").header("Authorization","Bearer "+token).get().build()
     http.newCall(request).execute().use{response->
      val body=response.body?.string().orEmpty()
      if(response.code==401||response.code==403) "HTTP "+response.code+" · Upstox rejected this token; it may be expired or invalid. Generate a fresh access token and save it in Settings."
      else if(!response.isSuccessful) "HTTP "+response.code+" · "+body.take(100)
      else{
       val data=JSONObject(body).optJSONObject("data")
       if(data==null||data.length()==0) "HTTP "+response.code+" · no quote returned (check instrument key)"
       else "HTTP "+response.code+" · quote received"
      }
     }
    }catch(e:Exception){"Request error · "+(e.message?: "network error").take(100)}
   }
   val stockResult=probe(stockKey)
   val indexResult=probe(indexKey)
   runOnUiThread{statusView.text="Stock: "+stockResult+"\nNIFTY 50: "+indexResult+"\nToken is never displayed."}
  }
 }
 private fun settings(){
  heading("Settings","Personalise your market workspace")
  val savedToken=TokenVault.read(this).orEmpty()
  card("Upstox API",if(savedToken.isNotBlank())"Access token saved securely on this device" else "Connect your Upstox access token")
  val token=EditText(this).apply{hint="Upstox access token";inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD;setText(savedToken);textSize=12f;typeface=Typeface.create("sans-serif",Typeface.NORMAL);setTextColor(ink());setHintTextColor(muted());background=shape(panel());setPadding(dp(11),dp(9),dp(11),dp(9))}
  content.addView(token,LinearLayout.LayoutParams(-1,dp(44)))
  content.addView(btn("Save Upstox access token",true){
   val tok=token.text.toString().trim();if(tok.isBlank()){toast("Enter your Upstox access token first.");return@btn}
   TokenVault.save(this,tok);source="Upstox API";prefs.edit().putString("source",source).apply();toast("Token saved securely.");render("Settings")
  }.apply{layoutParams=LinearLayout.LayoutParams(-1,dp(42)).also{it.topMargin=dp(8);it.bottomMargin=dp(7)}})
  val diagnostic=txt("Not tested yet",10f,muted());content.addView(diagnostic)
  val scanActionRow=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL}
  val testButton=btn("Test API token",true){testLiveQuoteConnection(diagnostic)}.apply{minHeight=dp(40);minimumHeight=dp(40);textSize=10f}
  scanActionRow.addView(testButton,LinearLayout.LayoutParams(0,dp(42),1f).apply{marginEnd=dp(7)})
  val fullScanButton=btn("Run full scan",true){
   val tok=token.text.toString().trim().ifBlank{TokenVault.read(this).orEmpty()}
   if(tok.isBlank()){toast("Enter your Upstox access token first.");return@btn}
   TokenVault.save(this,tok);startFullMarketScan()
  }.apply{minHeight=dp(40);minimumHeight=dp(40);textSize=10f}
  scanActionRow.addView(fullScanButton,LinearLayout.LayoutParams(0,dp(42),1f))
  content.addView(scanActionRow,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(12)})
  heading("Preferences")
  settingsRow("Theme",prefs.getString("palette","Midnight Sapphire")?:"Midnight Sapphire","◐"){render("Theme")}
  val refreshOptions=listOf(10,20,30,60)
  val homeSizes=listOf("Small","Medium","Large")
  settingsRow("Home stock size",prefs.getString("home_stock_size","Medium")?:"Medium","▤"){
   val currentSize=prefs.getString("home_stock_size","Medium")?:"Medium"
   themedDialog().setTitle("Home stock size").setSingleChoiceItems(homeSizes.toTypedArray(),homeSizes.indexOf(currentSize).coerceAtLeast(0)){d,w->
    prefs.edit().putString("home_stock_size",homeSizes[w]).apply();d.dismiss();render("Settings")
   }.setNegativeButton("Cancel",null).show()
  }
  settingsRow("Refresh Interval",prefs.getInt("refresh_interval",20).toString()+" sec","◷"){
   themedDialog().setTitle("Refresh interval").setSingleChoiceItems(refreshOptions.map{"$it sec"}.toTypedArray(),refreshOptions.indexOf(prefs.getInt("refresh_interval",20)).coerceAtLeast(0)){d,w->prefs.edit().putInt("refresh_interval",refreshOptions[w]).apply();d.dismiss();render("Settings")}.setNegativeButton("Cancel",null).show()
  }
  settingsRow("Data Source",source,"⇄"){toast("Upstox is the active live data integration.")}
  settingsRow("Alert Rules","EMA crosses · Breakouts · Volume spikes","⚑"){render("Alerts")}
  settingSwitchRow("Notifications",prefs.getBoolean("notifications_enabled",true),"♧"){v->prefs.edit().putBoolean("notifications_enabled",v).apply();if(v&&Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),7101);render("Settings")}
  settingSwitchRow("Auto Scan (07:00 AM)",prefs.getBoolean("auto_scan_enabled",true),"◴"){v->prefs.edit().putBoolean("auto_scan_enabled",v).apply();if(v)NseScanScheduler.scheduleDaily(this);toast(if(v)"Daily scan enabled." else "Daily scan preference disabled.");render("Settings")}
settingsRow("Broker connections","Upstox","⌁"){toast("Upstox is the active live integration.")}
  heading("Diagnostics")
  settingsRow("Logs","View recorded errors and scan events","≡"){render("Logs")}
 }
private fun fetch(tok:String,key:String):Stock{
  val to=LocalDate.now().toString();val from=LocalDate.now().minusDays(500).toString()
  val url="https://api.upstox.com/v3/historical-candle/"+java.net.URLEncoder.encode(key,"UTF-8")+"/days/1/"+to+"/"+from
  val req=Request.Builder().url(url).addHeader("Accept","application/json").addHeader("Authorization","Bearer "+tok).get().build()
  http.newCall(req).execute().use{r->val b=r.body?.string().orEmpty();if(!r.isSuccessful)throw IllegalStateException("HTTP "+r.code+" "+b.take(150));val a=JSONObject(b).getJSONObject("data").getJSONArray("candles");val vals=(0 until a.length()).map{a.getJSONArray(it).getDouble(4)}.reversed();return calculate(key,vals)}
 }
 private fun calculate(sym:String,v:List<Double>):Stock{
  if(v.size<200)throw IllegalArgumentException("Received fewer than 200 candles; EMA 200 unavailable.")
  fun calc(n:Int):Double{var x=v.take(n).average();val alpha=2.0/(n+1);for(i in n until v.size)x=alpha*v[i]+(1-alpha)*x;return x}
  val a=calc(20);val b=calc(50);val c=calc(200);val p=v.last()
  val signal=if(p>a&&a>b&&b>c)"Bullish" else if(p<a&&a<b&&b<c)"Bearish" else "Mixed"
  val prev=if(v.size>200)v.dropLast(1) else v
  fun priorEma(n:Int):Double{var x=prev.take(n).average();val alpha=2.0/(n+1);for(i in n until prev.size)x=alpha*prev[i]+(1-alpha)*x;return x}
  val old50=priorEma(50);val old200=priorEma(200)
  return Stock(sym,p,a,b,c,signal,old50<=old200&&b>c,old50>=old200&&b<c)
 }
 private fun money(v:Double)=String.format(Locale.US,"₹%,.2f",v)
 private fun alerts(){
  heading("Alert Rules","Choose which completed-candle signals can notify you.")
  val rules=listOf(
   "alert_golden_cross" to ("Golden Cross" to "EMA 50 crosses above EMA 200"),
   "alert_death_cross" to ("Death Cross" to "EMA 50 crosses below EMA 200"),
   "alert_breakout" to ("Confirmed Breakout" to "Close above the prior 20-candle high with relative volume ≥ 1.5×"),
   "alert_breakdown" to ("Confirmed Breakdown" to "Close below the prior 20-candle low with relative volume ≥ 1.5×"),
   "alert_volume_spike" to ("Volume Spike" to "Relative volume reaches 2.0× or higher")
  )
  rules.forEach{(key,item)->
   val row=LinearLayout(this).apply{orientation=0;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(10),dp(8),dp(8),dp(8));background=shape(panel())}
   val textCol=LinearLayout(this).apply{orientation=1}
   textCol.addView(txt(item.first,12f,ink(),true));textCol.addView(txt(item.second,10f,muted()))
   row.addView(textCol,LinearLayout.LayoutParams(0,-2,1f))
   val toggle=Switch(this).apply{isChecked=prefs.getBoolean(key,true);setOnCheckedChangeListener{_,v->prefs.edit().putBoolean(key,v).apply()}}
   row.addView(toggle)
   val lp=LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(6);content.addView(row,lp)
  }
  settingSwitchRow("All notifications",prefs.getBoolean("notifications_enabled",true)){v->
   prefs.edit().putBoolean("notifications_enabled",v).apply()
   if(v&&Build.VERSION.SDK_INT>=33&&checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),7101)
   render("Alerts")
  }
  card("How alerts work","Alerts are evaluated by the background EMA scan using completed candles. Duplicate alerts for the same stock, timeframe and signal are suppressed for the day. Upstox token, internet access and Android notification permission are required.")
 }
 private fun themedDialog():AlertDialog.Builder = AlertDialog.Builder(this,if(dark)android.R.style.Theme_Material_Dialog_Alert else android.R.style.Theme_Material_Light_Dialog_Alert)
 private fun refreshSystemBars(){
  window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(bg()))
  window.statusBarColor=bg();window.navigationBarColor=bg()
  if(Build.VERSION.SDK_INT>=26)window.decorView.systemUiVisibility=if(dark)0 else (View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR)
 }
 private fun theme(){
  heading("Appearance")
  val current=prefs.getString("palette",AppPalettes.default.name)?:AppPalettes.default.name
  val paletteNames=AppPalettes.all.map{it.name}
  settingsRow("Colour Theme",current){
   themedDialog().setTitle("Choose colour palette")
    .setSingleChoiceItems(paletteNames.toTypedArray(),paletteNames.indexOf(current).coerceAtLeast(0)){d,w->
     applyPalette(paletteNames[w],dark);refreshSystemBars();d.dismiss();render("Theme")
    }.setNegativeButton("Cancel",null).show()
  }
  settingSwitchRow("Dark Mode",dark){v->
   applyPalette(current,v);refreshSystemBars();render("Theme")
  }
 }

private fun cardButton(title:String,detail:String,click:()->Unit){
  val box=LinearLayout(this).apply{orientation=1;setPadding(dp(14),dp(12),dp(14),dp(12));background=shape(panel());setOnClickListener{click()}}
  box.addView(txt(title,15f,ink(),true));box.addView(txt(detail,12f,muted()))
  val lp=LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(10);content.addView(box,lp)
 }
 private fun demoStocks():List<Stock> = listOf(
  Stock("RELIANCE",1482.6,1468.2,1435.7,1388.4,"Bullish",true,false),
  Stock("HDFCBANK",978.4,982.1,991.3,1004.8,"Bearish",false,true),
  Stock("ICICIBANK",1368.2,1351.8,1324.5,1298.2,"Bullish",true,false),
  Stock("INFY",1642.5,1638.4,1650.2,1608.7,"Mixed",false,false),
  Stock("TCS",3288.0,3310.4,3348.1,3402.6,"Bearish",false,true),
  Stock("BHARTIARTL",1864.2,1842.0,1818.5,1765.2,"Bullish",false,false),
  Stock("SBIN",842.7,836.4,819.8,790.1,"Bullish",true,false),
  Stock("ITC",412.8,414.2,416.0,420.5,"Bearish",false,false)
 )
 private fun prototypeHub(){
  heading("Demo Lab","Explore the full product vision · All figures below are illustrative")
  card("DEMO MODE · NOT LIVE MARKET DATA","Sample prices, indicators, scores, alerts and trades are for interface demonstration only. No orders are placed.")
  val groups=listOf(
   "Market breadth" to "NSE market distribution, stocks above EMA 20/50/200 and breadth history",
   "Advanced scanner" to "EMA alignment, near-EMA setups, volume and percentage-move filters",
   "Stock intelligence" to "Candles, EMA overlays, RSI, MACD, ATR and crossover history",
   "Sector rotation" to "Sector strength, leaders, laggards and relative performance",
   "Smart alerts" to "EMA crosses, price levels, volume breakouts and confirmations",
   "Indicator suite" to "Relative strength, relative volume, ATR, ADX, VWAP and 52-week levels",
   "Trend strength score" to "Transparent 0–100 score with factor-by-factor contribution",
   "Breakout intelligence" to "Resistance levels, OHLCV, relative volume and confirmation status",
   "Backtesting" to "Illustrative strategy test with costs, slippage and drawdown",
   "Paper trading" to "Simulated entries, exits, open positions and P&L",
   "Trade journal" to "Record setup, thesis, entry, exit and lessons",
   "Portfolio monitor" to "Holdings, allocation, exposure and watchlist tracking",
   "Events calendar" to "Earnings, corporate actions and event watch",
   "Market regime" to "Trend, volatility and breadth-based market context",
   "Broker connections" to "Broker-independent connection cards and per-user account setup"
  )
  groups.forEachIndexed{index,item->
   val box=LinearLayout(this).apply{orientation=1;setPadding(dp(14),dp(13),dp(14),dp(13));background=shape(panel());setOnClickListener{prototypeSection=item.first;render("PrototypePage")}}
   box.addView(txt((index+1).toString().padStart(2,'0')+"  "+item.first,15f,ink(),true))
   box.addView(txt(item.second,12f,muted()))
   box.addView(txt("Open interactive preview  →",11f,accent,true))
   val lp=LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(10);content.addView(box,lp)
  }
  content.addView(btn("← Back to live scanner"){render("Home")})
 }
 private fun demoMetric(label:String,value:String,detail:String){
  val box=LinearLayout(this).apply{orientation=1;setPadding(dp(13),dp(12),dp(13),dp(12));background=shape(panel())}
  box.addView(txt(label,12f,muted(),true));box.addView(txt(value,23f,ink(),true));box.addView(txt(detail,11f,muted()))
  val lp=LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(9);content.addView(box,lp)
 }
 private fun demoBar(label:String,pct:Int,caption:String){
  val wrap=LinearLayout(this).apply{orientation=1;setPadding(0,dp(5),0,dp(9))}
  val row=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
  row.addView(txt(label,13f,ink(),true),LinearLayout.LayoutParams(0,-2,1f));row.addView(txt(pct.toString()+"%",13f,accent,true));wrap.addView(row)
  val track=View(this).apply{background=shape(if(dark)blend(panel(),Color.WHITE,0.12f) else blend(panel(),Color.BLACK,0.08f))}
  wrap.addView(track,LinearLayout.LayoutParams(-1,dp(8)))
  val fill=View(this).apply{background=shape(accent)}
  val lp=LinearLayout.LayoutParams(0,dp(8));lp.topMargin=dp(-8);lp.width=(resources.displayMetrics.widthPixels*resources.displayMetrics.density*0.78f*pct/100f).toInt().coerceAtLeast(dp(2));wrap.addView(fill,lp)
  wrap.addView(txt(caption,10f,muted()))
  content.addView(wrap)
 }
 private fun prototypePage(){
  content.addView(btn("← Demo Lab"){render("Prototype")})
  heading(prototypeSection,"Interactive concept preview · DEMO DATA")
  card("Illustrative only","This screen demonstrates the proposed experience. It does not represent current NSE prices, validated backtest performance or executable trading advice.")
  when(prototypeSection){
   "Market breadth"->{
    demoMetric("Stocks scanned","2,450","Illustrative NSE universe")
    demoMetric("Above EMA 20 / 50 / 200","58% / 52% / 46%","Breadth snapshot")
    demoBar("Bullish",58,"1,421 sample stocks");demoBar("Bearish",27,"662 sample stocks");demoBar("Mixed / recovery",15,"367 sample stocks")
    card("Breadth history","Mon  48%   Tue  51%   Wed  55%   Thu  53%   Fri  58%")
    content.addView(btn("Open bullish stock list"){prototypeSection="Advanced scanner";render("PrototypePage")})
   }
   "Advanced scanner"->{
    val filters=listOf("All setups","Bullish alignment","Bearish alignment","Near EMA 20","High relative volume","Golden Cross","Death Cross")
    filters.forEach{f->content.addView(btn(f){toast("Demo filter applied: "+f);prototypeSection=f;render("PrototypePage")})}
    demoStocks().forEach{stockCard(it)}
    card("Sort controls","Trend strength · % change · Volume · Distance from EMA")
   }
   "Stock intelligence"->{
    val s=demoStocks()[0];card("RELIANCE · ₹1,482.60","DEMO · Daily timeframe")
    card("Price chart","Illustrative candle-and-volume chart area with EMA 20 / 50 / 200 overlays.")
    demoMetric("EMA 20 / 50 / 200","1,468 / 1,436 / 1,388","Bullish stack · Price above all three")
    demoBar("RSI (14)",64,"Momentum in illustrative neutral-to-positive zone")
    demoMetric("MACD","+8.42","MACD above signal line · illustrative")
    demoMetric("ATR (14)","₹32.60","Illustrative daily volatility")
    card("Crossover history","12 Sep · EMA 20 crossed above EMA 50\n04 Nov · EMA 50 crossed above EMA 200")
    content.addView(btn("Add to watchlist"){watch.add(s.symbol);prefs.edit().putStringSet("watch",watch.toSet()).apply();toast("RELIANCE added to watchlist")})
   }
   "Sector rotation"->{
    listOf("Nifty Auto" to 82,"Nifty Financial Services" to 74,"Nifty IT" to 61,"Nifty FMCG" to 43,"Nifty Pharma" to 35,"Nifty Realty" to 22).forEach{demoBar(it.first,it.second,"Relative strength score · demo")}
    card("Leaders","Auto · Financial Services · IT");card("Laggards","Realty · Pharma")
    card("Rotation view","A quadrant chart can classify sectors as leading, weakening, improving or lagging.")
   }
   "Smart alerts"->{
    listOf("Golden Cross detected","Price crossed above EMA 200","Relative volume above 1.5×","RSI crossed above 50","Daily + weekly trend aligned").forEach{item->
     val cb=CheckBox(this).apply{text=item;setTextColor(ink());isChecked=true}
     content.addView(cb)
    }
    card("Recent demo alert","RELIANCE · Golden Cross · Daily · 10:35 AM")
    card("Confirmation rule","Choose intraday preview or wait for completed candle confirmation.")
   }
   "Indicator suite"->{
    listOf("Relative strength vs Nifty" to "+4.8%","Relative volume" to "1.7×","ATR (14)" to "2.4%","ADX (14)" to "28.6","VWAP" to "₹1,476.20","52-week range position" to "78%").forEach{demoMetric(it.first,it.second,"Illustrative technical reading")}
    card("Support / resistance","Support ₹1,442 · Resistance ₹1,510 · Gap-up watch enabled")
   }
   "Trend strength score"->{
    demoMetric("RELIANCE trend score","85 / 100","Strong bullish · illustrative score model")
    listOf("Price above EMA 20" to 15,"Price above EMA 50" to 15,"Price above EMA 200" to 20,"EMA 20 above EMA 50" to 15,"EMA 50 above EMA 200" to 15,"RSI between 50 and 70" to 10,"Relative volume above 1.5×" to 10).forEach{demoBar(it.first,it.second*100/20,"Contribution: "+it.second+" points")}
    card("Scoring note","This is a proposed heuristic, not a validated predictive model. We should backtest and calibrate it before using it for decisions.")
   }
   "Breakout intelligence"->{
    demoMetric("Latest candle volume","82.5 L","Illustrative OHLCV data")
    demoMetric("20-candle average volume","42.0 L","Illustrative average")
    demoMetric("Relative volume","1.96×","Latest volume divided by 20-candle average")
    demoMetric("Prior 20-candle resistance","₹3,100","Illustrative high before latest candle")
    card("Confirmed breakout","Latest completed candle closed above prior resistance and relative volume is at least 1.5×.")
    card("Developing / weak setup","If price moves above resistance before candle close, show developing. If it closes above on low volume, show weak / volume unconfirmed.")
    card("Data note","Volume confirmation is based on completed candles. Intraday RVOL requires time-of-day adjusted volume baselines and will be added separately.")
   }
   "Backtesting"->{
    heading("Historical backtest","Uses Upstox historical daily candles for the entered instrument. Results are calculated from actual returned candles.")
    val key=EditText(this).apply{hint="Instrument key e.g. NSE_EQ|INE002A01018";setTextColor(ink());setHintTextColor(muted());background=shape(panel());setPadding(dp(12),dp(10),dp(12),dp(10))}
    content.addView(key)
    val capital=EditText(this).apply{hint="Starting capital";inputType=InputType.TYPE_CLASS_NUMBER;setText("100000");setTextColor(ink());background=shape(panel());setPadding(dp(12),dp(10),dp(12),dp(10))}
    content.addView(capital)
    val strategy=Spinner(this).apply{adapter=ArrayAdapter(this@MainActivity,android.R.layout.simple_spinner_dropdown_item,listOf("EMA 20/50 crossover","EMA 20/50/200 trend"))}
    content.addView(strategy)
    content.addView(btn("Run real-data backtest",true){
     val k=key.text.toString().trim();val token=TokenVault.read(this).orEmpty();val cash=capital.text.toString().toDoubleOrNull()?:0.0
     if(token.isBlank()||k.isBlank()||cash<=0){toast("Connect Upstox and enter an instrument key and valid capital.");return@btn}
     thread{try{
      val candles=downloadCloses(token,k,LocalDate.now().minusYears(5).toString(),LocalDate.now().toString())
      val result=runBacktest(candles,cash,strategy.selectedItemPosition)
      runOnUiThread{
       heading("Backtest results","Actual historical candles · "+candles.size+" observations")
       demoMetric("Ending equity",money(result.first),"Net of configured costs and slippage")
       demoMetric("Total return",String.format(Locale.US,"%.2f%%",result.second["return"]?:0.0),"Historical simulation; not a forecast")
       demoMetric("Win rate",String.format(Locale.US,"%.1f%%",result.second["win"]?:0.0),"Closed trades")
       demoMetric("Maximum drawdown",String.format(Locale.US,"%.2f%%",result.second["drawdown"]?:0.0),"Peak-to-trough")
       demoMetric("Profit factor",String.format(Locale.US,"%.2f",result.second["pf"]?:0.0),"Gross profit / gross loss")
       card("Execution assumptions","1 bp slippage each side and ₹20 brokerage per executed order. Taxes and exchange levies are not included; adjust before relying on results.")
      }
     }catch(e:Exception){runOnUiThread{toast("Backtest failed: "+(e.message?:"No data"))}}}
    })
   }
   "Paper trading"->{
    heading("Paper trading","Virtual account · no real orders are ever placed")
    val token=TokenVault.read(this).orEmpty()
    val ledger=paperLedger()
    var invested=0.0;for(i in 0 until ledger.length()){val row=ledger.getJSONObject(i);invested+=row.optDouble("qty")*row.optDouble("entry")}
    demoMetric("Virtual cash",money(paperCash),"Persistent on this device")
    demoMetric("Open positions",ledger.length().toString(),"Simulated only")
    card("Quote source","Upstox market quote API · fetches a fresh quote when you refresh or submit a paper order.")
    val key=EditText(this).apply{hint="Instrument key e.g. NSE_EQ|INE002A01018";setTextColor(ink());background=shape(panel());setPadding(dp(12),dp(10),dp(12),dp(10))}
    content.addView(key)
    val qty=EditText(this).apply{hint="Quantity";inputType=InputType.TYPE_CLASS_NUMBER;setTextColor(ink());background=shape(panel());setPadding(dp(12),dp(10),dp(12),dp(10))}
    content.addView(qty)
    content.addView(btn("Paper buy at latest quote",true){
     val k=key.text.toString().trim();val q=qty.text.toString().toIntOrNull()?:0
     if(token.isBlank()||k.isBlank()||q<=0){toast("Connect Upstox and enter a valid instrument key and quantity.");return@btn}
     thread{try{val price=fetchLtp(token,k);val cost=price*q+20.0
      if(cost>paperCash)throw IllegalStateException("Insufficient virtual cash")
      val rows=paperLedger();rows.put(JSONObject().put("key",k).put("qty",q).put("entry",price).put("time",System.currentTimeMillis()))
      paperCash-=cost;prefs.edit().putString("paper_ledger",rows.toString()).putString("paper_cash",paperCash.toString()).apply()
      runOnUiThread{toast("Paper buy filled at "+money(price));render("PrototypePage")}
     }catch(e:Exception){runOnUiThread{toast("Paper order failed: "+(e.message?:"Quote unavailable"))}}}
    })
    content.addView(btn("Paper sell at latest quote",true){
     val k=key.text.toString().trim();val q=qty.text.toString().toIntOrNull()?:0
     if(token.isBlank()||k.isBlank()||q<=0){toast("Enter the instrument key and quantity.");return@btn}
     thread{try{
      val price=fetchLtp(token,k);val rows=paperLedger();var remaining=q;var costBasis=0.0
      for(i in 0 until rows.length()){
       val row=rows.getJSONObject(i)
       if(row.optString("key")==k&&remaining>0){
        val held=row.optInt("qty");val take=minOf(held,remaining)
        costBasis+=take*row.optDouble("entry");remaining-=take;row.put("qty",held-take)
       }
      }
      if(remaining>0)throw IllegalStateException("Not enough virtual shares to sell")
      val cleaned=org.json.JSONArray()
      for(i in 0 until rows.length()){val row=rows.getJSONObject(i);if(row.optInt("qty")>0)cleaned.put(row)}
      val proceeds=price*q-20.0;val pnl=proceeds-costBasis
      paperCash+=proceeds
      val trades=org.json.JSONArray(prefs.getString("paper_trades","[]")?:"[]")
      trades.put(JSONObject().put("key",k).put("side","SELL").put("qty",q).put("price",price).put("pnl",pnl).put("time",System.currentTimeMillis()))
      prefs.edit().putString("paper_ledger",cleaned.toString()).putString("paper_cash",paperCash.toString()).putString("paper_trades",trades.toString()).apply()
      runOnUiThread{toast("Paper sell filled · realised P&L "+money(pnl));render("PrototypePage")}
     }catch(e:Exception){runOnUiThread{toast("Paper sell failed: "+(e.message?:"Quote unavailable"))}}}
    })
    content.addView(btn("Refresh positions at latest quotes",true){
     if(token.isBlank()){toast("Connect Upstox first.");return@btn}
     thread{try{val rows=paperLedger();var value=0.0
      for(i in 0 until rows.length()){val row=rows.getJSONObject(i);value+=fetchLtp(token,row.getString("key"))*row.getDouble("qty")}
      runOnUiThread{card("Live-marked position value",money(value)+" · Upstox quote snapshot fetched just now")}
     }catch(e:Exception){runOnUiThread{toast("Quote refresh failed: "+(e.message?:""))}}}
    })
    for(i in 0 until ledger.length()){val row=ledger.getJSONObject(i);card(row.optString("key"),row.optInt("qty").toString()+" shares · Entry "+money(row.optDouble("entry"))+" · "+java.text.DateFormat.getDateTimeInstance().format(java.util.Date(row.optLong("time"))))}
    val history=org.json.JSONArray(prefs.getString("paper_trades","[]")?:"[]");var realised=0.0
    for(i in 0 until history.length()){realised+=history.getJSONObject(i).optDouble("pnl")}
    demoMetric("Realised paper P&L",money(realised),"After simulated brokerage")
    for(i in (history.length()-1).downTo(maxOf(0,history.length()-10))){val trade=history.getJSONObject(i);card(trade.optString("side")+" · "+trade.optString("key"),trade.optInt("qty").toString()+" shares @ "+money(trade.optDouble("price"))+" · P&L "+money(trade.optDouble("pnl")))}

    content.addView(btn("Reset virtual account"){paperCash=500000.0;prefs.edit().putString("paper_cash",paperCash.toString()).putString("paper_ledger","[]").apply();render("PrototypePage")})
   }
   "Historical replay"->{
    heading("Candle replay","Step through historical daily closes retrieved from Upstox.")
    val key=EditText(this).apply{hint="Instrument key e.g. NSE_EQ|INE002A01018";setTextColor(ink());background=shape(panel());setPadding(dp(12),dp(10),dp(12),dp(10))}
    content.addView(key)
    content.addView(btn("Load 1-year candle replay",true){
     val k=key.text.toString().trim();val token=TokenVault.read(this).orEmpty()
     if(token.isBlank()||k.isBlank()){toast("Connect Upstox and enter an instrument key.");return@btn}
     thread{try{val rows=downloadCloses(token,k,LocalDate.now().minusYears(1).toString(),LocalDate.now().toString())
      prefs.edit().putString("replay_closes",org.json.JSONArray(rows).toString()).putInt("replay_index",0).putString("replay_key",k).apply()
      runOnUiThread{prototypeSection="Historical replay";render("PrototypePage")}
     }catch(e:Exception){runOnUiThread{toast("Replay load failed: "+(e.message?:""))}}}
    })
    val replay=org.json.JSONArray(prefs.getString("replay_closes","[]"))
    var index=prefs.getInt("replay_index",0).coerceIn(0,(replay.length()-1).coerceAtLeast(0))
    demoMetric("Replay instrument",prefs.getString("replay_key","Not loaded")?:"Not loaded","Historical close sequence")
    demoMetric("Candle",if(replay.length()>0)"${index+1} / ${replay.length()}" else "Not loaded","Use step controls below")
    if(replay.length()>0)demoMetric("Historical close",money(replay.optDouble(index)),"Not a live quote")
    content.addView(btn("Previous candle"){if(replay.length()>0){index=(index-1).coerceAtLeast(0);prefs.edit().putInt("replay_index",index).apply();render("PrototypePage")}})
    content.addView(btn("Next candle"){if(replay.length()>0){index=(index+1).coerceAtMost(replay.length()-1);prefs.edit().putInt("replay_index",index).apply();render("PrototypePage")}})
   }
   "Trade journal"->{
    val sym=EditText(this).apply{hint="Stock symbol";setTextColor(ink());background=shape(panel());setPadding(dp(12),dp(10),dp(12),dp(10))};content.addView(sym)
    val thesis=EditText(this).apply{hint="Why did you take this setup?";setTextColor(ink());background=shape(panel());setPadding(dp(12),dp(10),dp(12),dp(10))};content.addView(thesis)
    val notes=EditText(this).apply{hint="Exit notes / lessons learned";setTextColor(ink());background=shape(panel());setPadding(dp(12),dp(10),dp(12),dp(10))};content.addView(notes)
    content.addView(btn("Save demo journal entry",true){card("Saved in this preview",sym.text.toString()+" · "+thesis.text.toString())})
    card("Recent entry","SBIN · EMA pullback · Planned 2R exit · Review pending")
   }
   "Portfolio monitor"->{
    demoMetric("Portfolio value","₹12,84,500","Illustrative holdings")
    demoMetric("Day P&L","+₹8,420","+0.66%")
    demoMetric("Invested value","₹11,20,000","Cash and exposure view")
    listOf("Banks" to 34,"IT" to 24,"Energy" to 18,"FMCG" to 14,"Others" to 10).forEach{demoBar(it.first,it.second,"Allocation · demo")}
    card("Risk checks","Single-stock concentration · Sector concentration · Cash allocation")
   }
   "Events calendar"->{
    listOf("16 Dec · TCS · Earnings (sample)","18 Dec · ABC Ltd · Board meeting (sample)","22 Dec · XYZ Ltd · Dividend ex-date (sample)","29 Dec · RBI policy watch (sample)").forEach{card(it,"Illustrative calendar entry · Verify official exchange filings")}
    card("Event filters","Earnings · Results · Dividends · Splits · Bonuses · Board meetings")
   }
   "Market regime"->{
    demoMetric("Current sample regime","Trending up","Illustrative classification")
    demoBar("Trend strength",72,"Index above long-term average")
    demoBar("Volatility",38,"Illustrative volatility percentile")
    demoBar("Market breadth",58,"Stocks above EMA 50")
    card("Regime playbook","Trending: favour aligned setups. Sideways: reduce false breakouts. High volatility: tighten risk limits.")
   }
   "Broker connections"->{
    listOf("Upstox","Zerodha Kite Connect","Angel One SmartAPI","Dhan","FYERS","Groww").forEach{b->
     card(b,if(b=="Upstox")"Existing integration · Read-only market data" else "Planned integration · Not connected")
     content.addView(btn(if(b=="Upstox")"Manage Upstox connection" else "Preview "+b+" connection"){toast(b+" integration is a roadmap item; no credentials requested in demo.")})
    }
    card("Security model","Each user connects their own broker account. Store credentials securely on-device or through an approved secure backend. Never share access tokens.")
   }
   else->{card("Preview","Choose a feature from the Demo Lab menu.")}
  }
  content.addView(btn("Back to all demo features"){render("Prototype")})
 }


 private fun paperLedger():org.json.JSONArray=try{org.json.JSONArray(prefs.getString("paper_ledger","[]")?:"[]")}catch(_:Exception){org.json.JSONArray()}
 private fun fetchLtp(token:String,key:String):Double{
  val url="https://api.upstox.com/v2/market-quote/ltp?instrument_key="+java.net.URLEncoder.encode(key,"UTF-8")
  val req=Request.Builder().url(url).header("Accept","application/json").header("Authorization","Bearer "+token).build()
  http.newCall(req).execute().use{r->val body=r.body?.string().orEmpty();if(!r.isSuccessful)throw IllegalStateException("Quote HTTP "+r.code);val data=JSONObject(body).getJSONObject("data");val obj=data.optJSONObject(key.replace("|",":"))?:data.keys().asSequence().mapNotNull{data.optJSONObject(it)}.firstOrNull()?:throw IllegalStateException("Quote missing");return obj.getDouble("last_price")}
 }
 private fun downloadCloses(token:String,key:String,from:String,to:String):List<Double>{
  val url="https://api.upstox.com/v3/historical-candle/"+java.net.URLEncoder.encode(key,"UTF-8")+"/days/1/"+to+"/"+from
  val req=Request.Builder().url(url).header("Accept","application/json").header("Authorization","Bearer "+token).build()
  http.newCall(req).execute().use{r->val body=r.body?.string().orEmpty();if(!r.isSuccessful)throw IllegalStateException("Historical HTTP "+r.code);val a=JSONObject(body).getJSONObject("data").getJSONArray("candles");return (0 until a.length()).map{a.getJSONArray(it).getDouble(4)}.reversed()}
 }
 private fun runBacktest(prices:List<Double>,capital:Double,mode:Int):Pair<Double,Map<String,Double>>{
  if(prices.size<205)throw IllegalArgumentException("At least 205 daily candles are required")
  fun ema(values:List<Double>,period:Int):Double{var e=values.take(period).average();val alpha=2.0/(period+1);for(i in period until values.size)e=alpha*values[i]+(1-alpha)*e;return e}
  var cash=capital;var qty=0.0;var entry=0.0;var wins=0;var trades=0;var grossWin=0.0;var grossLoss=0.0;var peak=capital;var maxDd=0.0
  for(i in 201 until prices.size){
   val hist=prices.take(i);val prev=prices.take(i+1)
   val e20=ema(prev,20);val e50=ema(prev,50);val e200=ema(prev,200)
   val p=prices[i];val p20=ema(hist,20);val p50=ema(hist,50);val p200=ema(hist,200)
   val buy=if(mode==0)p20<=ema(hist,50)&&e20>e50 else p>e20&&e20>e50&&e50>e200
   val sell=if(mode==0)p20>=ema(hist,50)&&e20<e50 else p<e20||e20<e50||e50<e200
   if(qty==0.0&&buy){val fill=p*1.0001;val q=((cash-20.0)/fill).toInt();if(q>0){qty=q.toDouble();entry=fill;cash-=q*fill+20}}
   else if(qty>0&&sell){val proceeds=qty*p*0.9999-20;val pnl=proceeds-qty*entry-20;cash+=proceeds;trades++;if(pnl>0){wins++;grossWin+=pnl}else grossLoss+=-pnl;qty=0.0}
   val equity=cash+qty*p;peak=maxOf(peak,equity);if(peak>0)maxDd=maxOf(maxDd,(peak-equity)/peak*100)
  }
  if(qty>0){val proceeds=qty*prices.last()*0.9999-20;val pnl=proceeds-qty*entry-20;cash+=proceeds;trades++;if(pnl>0){wins++;grossWin+=pnl}else grossLoss+=-pnl}
  val ret=(cash/capital-1)*100
  return Pair(cash,mapOf("return" to ret,"win" to if(trades>0)wins*100.0/trades else 0.0,"drawdown" to -maxDd,"pf" to if(grossLoss>0)grossWin/grossLoss else if(grossWin>0)999.0 else 0.0))
 }
 private fun toast(s:String)=Toast.makeText(this,s,Toast.LENGTH_LONG).show()
 override fun onDestroy(){
  simulationWorker?.interrupt()
  if(chainStoreDelegate.isInitialized())chainStore.close()
  super.onDestroy()
 }
 override fun onBackPressed(){
  when(page){
   "Details"->{render(previousPage)}
   "Theme","ThemePalette"->render("Settings")
   "PrototypePage"->render("Prototype")
   "Prototype"->render("Home")
   "Home"->super.onBackPressed()
   else->render("Home")
  }
 }
}