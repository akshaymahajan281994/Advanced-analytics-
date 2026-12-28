package com.akshay.nseema

/*
 * F&O source audit extract from MainActivity.kt (main branch).
 * REVIEW COPY ONLY — these methods are still members of MainActivity.
 * This file is intentionally stored outside app/src and is not compiled.
 * Keep the original MainActivity.kt as the source of truth.
 */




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
