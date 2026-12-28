package com.akshay.nseema

/*
 * F&O source audit extract from MainActivity.kt (main branch).
 * REVIEW COPY ONLY — these methods are still members of MainActivity.
 * This file is intentionally stored outside app/src and is not compiled.
 * Keep the original MainActivity.kt as the source of truth.
 */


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
    item.addView(btn("Options  ›",false){fnoSelectedStock=stock;render("F&O Stock")})
    item.setOnClickListener{fnoSelectedStock=stock;render("F&O Stock")}
    target.addView(item,LinearLayout.LayoutParams(-1,-2).apply{bottomMargin=dp(6)})
   }
   if(filtered.size>250)target.addView(txt("Showing first 250 results. Use search to find another stock.",9f,muted()))
  }


  private fun loadFnoChain(stock:FnoEquity, expiry:String?=null){
   if(fnoChainLoading)return
   val token=TokenVault.read(this)
   if(token.isNullOrBlank()){fnoChainStatus="Connect Upstox in Settings to load live option data.";render("F&O Stock");return}
   fnoChainLoading=true;fnoChainStatus="Loading option contracts and expiry dates…";render("F&O Stock")
   thread(name="fno-option-chain"){
    try{
     val expiries=if(fnoExpiries.isEmpty())FnoUniverseRepository.fetchOptionExpiries(token,stock.underlyingKey) else fnoExpiries
     val chosen=expiry?.takeIf{it in expiries}?:fnoSelectedExpiry.takeIf{it in expiries}?:expiries.firstOrNull().orEmpty()
     val rows=if(chosen.isNotBlank())FnoUniverseRepository.fetchOptionChain(token,stock.underlyingKey,chosen) else org.json.JSONArray()
     val snapshotKey="options_chain_snapshot_"+stock.symbol+"_"+chosen
     val previousSnapshot=prefs.getString(snapshotKey,null)
     if(rows.length()>0)prefs.edit().putString(snapshotKey,rows.toString()).putLong(snapshotKey+"_time",System.currentTimeMillis()).apply()
     runOnUiThread{
      fnoPreviousChainRows=previousSnapshot?.let{runCatching{org.json.JSONArray(it)}.getOrNull()}
      fnoExpiries=expiries;fnoSelectedExpiry=chosen;fnoChainRows=rows
      fnoChainLoadedFor=stock.symbol+"|"+chosen
      fnoChainStatus=if(rows.length()>0)"Live chain updated · "+rows.length()+" strikes" else "No option-chain data returned for selected expiry."
      fnoChainLoading=false;render("F&O Stock")
     }
    }catch(e:Exception){
     runOnUiThread{fnoChainLoading=false;fnoChainStatus="Option chain unavailable: "+(e.message?:e.javaClass.simpleName).take(160);render("F&O Stock")}
    }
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
    if(!fnoChainLoading){fnoChainLoadedFor="";loadFnoChain(stock,fnoSelectedExpiry.ifBlank{null})}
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
