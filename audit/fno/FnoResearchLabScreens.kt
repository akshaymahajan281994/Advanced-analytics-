package com.akshay.nseema

/*
 * F&O source audit extract from MainActivity.kt (main branch).
 * REVIEW COPY ONLY — these methods are still members of MainActivity.
 * This file is intentionally stored outside app/src and is not compiled.
 * Keep the original MainActivity.kt as the source of truth.
 */


  private fun optionsResearchLabPage(){
   val stock=researchStock?:run{render("F&O");return}
   val chain=researchChain
   val context=fnoUnderlyingContext?.takeIf{fnoUnderlyingContextFor==stock.symbol}
   val researchStore=HistoricalResearchStore(this)
   val storedEvidence=runCatching{researchStore.bestEvidence(stock.symbol)}.getOrDefault(emptyList())
   val validatedNames=storedEvidence.filter{it.expiries>=4&&it.trades>=20&&it.expectancy>0.0&&it.profitFactor>1.0&&it.verdict.startsWith("POSITIVE")}.map{it.strategy}.toSet()
   val liveCandidates=OptionsIntelligenceEngine.recommend(chain,researchSpot,stock.lotSize,context)
   val opportunities=liveCandidates.filter{it.name in validatedNames}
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
     card("HISTORICAL + LIVE STRATEGY SCAN",stock.symbol+" · Spot ₹"+money(researchSpot)+" · "+opportunities.size+" historically validated candidates · "+storedEvidence.size+" stored strategy records")
     if(opportunities.isEmpty()){
      card("NO STRATEGY PASSED THE LIVE EVIDENCE GATE",
       if(storedEvidence.isEmpty())"No completed multi-leg holdout evidence is stored yet. Run the historical research first."
       else "The app has research results, but none currently meets every live qualification rule. This is not the same as having no research or no possible market setup. Review the measured results below; do not treat unqualified setups as validated trades.")
      if(storedEvidence.isNotEmpty()){
       card("RESEARCH RESULTS · NOT LIVE-QUALIFIED",
        "These are the actual stored out-of-sample results. A strategy is promoted only when it has at least 4 expiry samples, 20 holdout trades, positive expectancy and profit factor above 1.")
       storedEvidence.forEach{e->
        val qualified=e.expiries>=4&&e.trades>=20&&e.expectancy>0.0&&e.profitFactor>1.0&&e.verdict.startsWith("POSITIVE")
        card((if(qualified)"QUALIFIED · " else "NOT QUALIFIED · ")+e.strategy+" · "+e.timeframe,
         e.expiries.toString()+" expiry samples · "+e.trades+" holdout trades · "+e.wins+" wins / "+e.losses+" losses"+
         "\nWin rate "+String.format(Locale.US,"%.1f",e.winRate)+"% · Expectancy ₹"+money(e.expectancy)+
         " · Profit factor "+(if(e.profitFactor.isInfinite())"∞" else String.format(Locale.US,"%.2f",e.profitFactor))+
         "\nNet P&L ₹"+money(e.netPnl)+" · Max drawdown ₹"+money(e.maxDrawdown)+
         "\n"+e.verdict)
       }
      }
      if(liveCandidates.isNotEmpty()){
       card("CURRENT MARKET SETUPS · WATCHLIST ONLY",
        "These structures match the current chain and technical context, but have not passed the historical evidence gate. They are shown for review, not as validated recommendations.")
       liveCandidates.take(4).forEach{op->
        val legs=op.strategy.legs.joinToString(" · "){it.action+" "+it.right+" "+String.format(Locale.US,"%.0f",it.strike)}
        card(op.name+" · "+op.bias,"Current evidence rank "+op.score+"/100 · "+legs+
         "\n"+op.payoffNote+"\nNOT HISTORICALLY VALIDATED")
       }
      }
     }else{
      opportunities.forEachIndexed{index,op->
       val legs=op.strategy.legs.joinToString("  ·  "){it.action+" "+it.right+" "+String.format(Locale.US,"%.0f",it.strike)}
       val selected=researchSelected?.name==op.name
       card((index+1).toString()+". "+op.name+" · "+op.bias,
        "Evidence rank "+op.score+"/100 · Coverage "+op.coveragePct+"%"+
        "\n"+legs+
        "\n"+op.payoffNote+
        "\n"+op.liquidityNote+
        "\n"+storedEvidence.filter{it.strategy==op.name}.joinToString("\n"){e->
         e.timeframe+" · "+e.expiries+" expiries · "+e.trades+" holdout trades · win "+String.format(Locale.US,"%.1f",e.winRate)+"% · expectancy ₹"+money(e.expectancy)+" · PF "+String.format(Locale.US,"%.2f",e.profitFactor)+" · "+e.verdict
        }+
        "\n"+(if(selected)"SELECTED" else "Tap to build trade plan")) {
         researchSelected=op;researchTab=2;render("Options Research Lab")
        }
      }
     }
     card("HOW TO READ THE RANK","The score ranks current option-flow, trend, momentum and pattern evidence. It is not a success probability. Conflicting signals are deliberately downgraded.")
     card("SAVED MULTI-LEG RESEARCH",researchStore.savedExpiryCount(stock.symbol).toString()+" expiries · "+researchStore.savedCandleCount(stock.symbol)+" actual option candles stored locally. Only strategies with positive out-of-sample multi-leg evidence are eligible for live display.")
    }
    1->{
     card("HISTORICAL RESEARCH DATABASE","Download actual expired option and underlying candles across up to 12 completed expiries. Data and validated results are saved locally on this device.")
     content.addView(btn("Download + analyse historical expiries  ›",true){runOptionsHistoricalReview(stock,researchSpot)})
     if(researchStore.savedExpiryCount(stock.symbol)>0)
      content.addView(btn("Reanalyse saved historical data  ›",false){runSavedOptionsResearch(stock)})
     card("MULTI-LEG WALK-FORWARD TEST","The engine compares debit spreads, credit spreads, long premium structures, Iron Condors and Iron Butterflies. Strategy selection uses the earlier 70% of each expiry; the later 30% is held out for evaluation.")
     card("SAVED DATA",""+researchStore.savedExpiryCount(stock.symbol)+" expiries · "+researchStore.savedCandleCount(stock.symbol)+" actual option candles · "+storedEvidence.size+" strategy evidence records.")
     card("LIVE SELECTION RULE","Only a strategy with at least 4 expiry samples, 20 holdout trades, positive expectancy and profit factor above 1 can qualify. Otherwise the app displays NO TRADE. Historical results are not guarantees.")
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
        val replayStrikes=contracts.map{it.strike}.filter{it>0}.distinct().sortedBy{kotlin.math.abs(it-historicalSpot)}.take(5).sorted()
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
