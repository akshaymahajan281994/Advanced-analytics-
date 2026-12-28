package com.akshay.nseema

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** Durable cache of actual expired-contract OHLC. No synthetic prices are stored. */
class HistoricalResearchStore(context:Context):SQLiteOpenHelper(context.applicationContext,"options_research.db",null,1){
 override fun onCreate(db:SQLiteDatabase){
  db.execSQL("CREATE TABLE expiry_runs(underlying TEXT NOT NULL,expiry TEXT NOT NULL,timeframe TEXT NOT NULL,downloaded_at INTEGER NOT NULL,underlying_count INTEGER NOT NULL,contract_count INTEGER NOT NULL,status TEXT NOT NULL,note TEXT NOT NULL,PRIMARY KEY(underlying,expiry,timeframe))")
  db.execSQL("CREATE TABLE option_candles(underlying TEXT NOT NULL,expiry TEXT NOT NULL,timeframe TEXT NOT NULL,instrument_key TEXT NOT NULL,trading_symbol TEXT NOT NULL,right_type TEXT NOT NULL,strike REAL NOT NULL,lot_size INTEGER NOT NULL,timestamp TEXT NOT NULL,open REAL NOT NULL,high REAL NOT NULL,low REAL NOT NULL,close REAL NOT NULL,volume REAL NOT NULL,open_interest REAL NOT NULL,PRIMARY KEY(underlying,expiry,timeframe,instrument_key,timestamp))")
  db.execSQL("CREATE INDEX idx_option_research_contract ON option_candles(underlying,expiry,timeframe,right_type,strike,timestamp)")
  db.execSQL("CREATE TABLE underlying_candles(underlying TEXT NOT NULL,expiry TEXT NOT NULL,timeframe TEXT NOT NULL,timestamp TEXT NOT NULL,open REAL NOT NULL,high REAL NOT NULL,low REAL NOT NULL,close REAL NOT NULL,volume REAL NOT NULL,PRIMARY KEY(underlying,expiry,timeframe,timestamp))")
  db.execSQL("CREATE TABLE strategy_evidence(underlying TEXT NOT NULL,timeframe TEXT NOT NULL,strategy TEXT NOT NULL,expiries INTEGER NOT NULL,trades INTEGER NOT NULL,wins INTEGER NOT NULL,losses INTEGER NOT NULL,win_rate REAL NOT NULL,expectancy REAL NOT NULL,profit_factor REAL NOT NULL,net_pnl REAL NOT NULL,max_drawdown REAL NOT NULL,verdict TEXT NOT NULL,updated_at INTEGER NOT NULL,PRIMARY KEY(underlying,timeframe,strategy))")
 }
 override fun onUpgrade(db:SQLiteDatabase,oldVersion:Int,newVersion:Int){}
 fun saveExpiry(underlying:String,expiry:String,timeframe:String,underlyingCount:Int,contractCount:Int,status:String,note:String=""){
  val v=ContentValues().apply{put("underlying",underlying);put("expiry",expiry);put("timeframe",timeframe);put("downloaded_at",System.currentTimeMillis());put("underlying_count",underlyingCount);put("contract_count",contractCount);put("status",status);put("note",note)}
  writableDatabase.insertWithOnConflict("expiry_runs",null,v,SQLiteDatabase.CONFLICT_REPLACE)
 }
 fun saveCandles(underlying:String,expiry:String,timeframe:String,contract:ExpiredOptionContract,candles:List<OptionCandle>){
  if(candles.isEmpty())return
  val db=writableDatabase;db.beginTransaction()
  try{
   candles.forEach{bar->
    if(bar.open<=0||bar.high<bar.low||bar.close<=0)return@forEach
    val v=ContentValues().apply{
     put("underlying",underlying);put("expiry",expiry);put("timeframe",timeframe);put("instrument_key",contract.instrumentKey)
     put("trading_symbol",contract.tradingSymbol);put("right_type",contract.type);put("strike",contract.strike);put("lot_size",contract.lotSize)
     put("timestamp",bar.timestamp);put("open",bar.open);put("high",bar.high);put("low",bar.low);put("close",bar.close);put("volume",bar.volume);put("open_interest",bar.openInterest)
    }
    db.insertWithOnConflict("option_candles",null,v,SQLiteDatabase.CONFLICT_REPLACE)
   }
   db.setTransactionSuccessful()
  }finally{db.endTransaction()}
 }

 fun saveUnderlying(underlying:String,expiry:String,timeframe:String,bars:List<OptionCandle>){
  val db=writableDatabase;db.beginTransaction()
  try{
   bars.forEach{bar->
    if(bar.open<=0||bar.close<=0||bar.high<bar.low)return@forEach
    val v=ContentValues().apply{put("underlying",underlying);put("expiry",expiry);put("timeframe",timeframe);put("timestamp",bar.timestamp);put("open",bar.open);put("high",bar.high);put("low",bar.low);put("close",bar.close);put("volume",bar.volume)}
    db.insertWithOnConflict("underlying_candles",null,v,SQLiteDatabase.CONFLICT_REPLACE)
   }
   db.setTransactionSuccessful()
  }finally{db.endTransaction()}
 }
 fun saveEvidence(underlying:String,evidence:List<HistoricalStrategyResearchEngine.Evidence>){
  val db=writableDatabase;db.beginTransaction()
  try{
   db.delete("strategy_evidence","underlying=?",arrayOf(underlying))
   evidence.forEach{e->
    val v=ContentValues().apply{
     put("underlying",underlying);put("timeframe",e.timeframe);put("strategy",e.strategy);put("expiries",e.expiries);put("trades",e.trades)
     put("wins",e.wins);put("losses",e.losses);put("win_rate",e.winRate);put("expectancy",e.expectancy);put("profit_factor",e.profitFactor)
     put("net_pnl",e.netPnl);put("max_drawdown",e.maxDrawdown);put("verdict",e.verdict);put("updated_at",System.currentTimeMillis())
    }
    db.insertWithOnConflict("strategy_evidence",null,v,SQLiteDatabase.CONFLICT_REPLACE)
   }
   db.setTransactionSuccessful()
  }finally{db.endTransaction()}
 }
 fun bestEvidence(underlying:String,timeframe:String?=null):List<HistoricalStrategyResearchEngine.Evidence>{
  val out=mutableListOf<HistoricalStrategyResearchEngine.Evidence>()
  val sql="SELECT strategy,timeframe,expiries,trades,wins,losses,win_rate,expectancy,profit_factor,net_pnl,max_drawdown,verdict FROM strategy_evidence WHERE underlying=?"+(if(timeframe==null)"" else " AND timeframe=?")+" ORDER BY expectancy DESC"
  val args=if(timeframe==null)arrayOf(underlying) else arrayOf(underlying,timeframe)
  readableDatabase.rawQuery(sql,args).use{c->while(c.moveToNext())out+=HistoricalStrategyResearchEngine.Evidence(c.getString(0),c.getString(1),c.getInt(2),c.getInt(3),c.getInt(4),c.getInt(5),c.getDouble(6),c.getDouble(7),c.getDouble(8),c.getDouble(9),c.getDouble(10),c.getString(11))}
  return out
 }
 fun savedExpiryCount(underlying:String):Int=readableDatabase.rawQuery("SELECT COUNT(DISTINCT expiry) FROM expiry_runs WHERE underlying=? AND status='SAVED'",arrayOf(underlying)).use{if(it.moveToFirst())it.getInt(0) else 0}
 fun savedCandleCount(underlying:String):Long=readableDatabase.rawQuery("SELECT COUNT(*) FROM option_candles WHERE underlying=?",arrayOf(underlying)).use{if(it.moveToFirst())it.getLong(0) else 0L}
 fun loadUnderlying(underlying:String,expiry:String,timeframe:String):List<OptionCandle>{
  val out=mutableListOf<OptionCandle>()
  readableDatabase.rawQuery("SELECT timestamp,open,high,low,close,volume FROM underlying_candles WHERE underlying=? AND expiry=? AND timeframe=? ORDER BY timestamp",arrayOf(underlying,expiry,timeframe)).use{c->
   while(c.moveToNext())out+=OptionCandle(c.getString(0),c.getDouble(1),c.getDouble(2),c.getDouble(3),c.getDouble(4),c.getDouble(5))
  }
  return out
 }
 fun savedExpiryDates(underlying:String):List<String>{
  val out=mutableListOf<String>()
  readableDatabase.rawQuery("SELECT DISTINCT expiry FROM expiry_runs WHERE underlying=? ORDER BY expiry DESC",arrayOf(underlying)).use{c->while(c.moveToNext())out+=c.getString(0)}
  return out
 }
 fun loadContracts(underlying:String,expiry:String,timeframe:String):List<HistoricalOptionsReplayEngine.ContractSeries>{
  val db=readableDatabase;val out=mutableListOf<HistoricalOptionsReplayEngine.ContractSeries>()
  db.rawQuery("SELECT instrument_key,right_type,strike,lot_size FROM option_candles WHERE underlying=? AND expiry=? AND timeframe=? GROUP BY instrument_key,right_type,strike,lot_size",arrayOf(underlying,expiry,timeframe)).use{c->
   while(c.moveToNext()){
    val key=c.getString(0);val right=c.getString(1);val strike=c.getDouble(2);val lot=c.getInt(3);val bars=mutableListOf<OptionCandle>()
    db.rawQuery("SELECT timestamp,open,high,low,close,volume,open_interest FROM option_candles WHERE underlying=? AND expiry=? AND timeframe=? AND instrument_key=? ORDER BY timestamp",arrayOf(underlying,expiry,timeframe,key)).use{b->
     while(b.moveToNext())bars+=OptionCandle(b.getString(0),b.getDouble(1),b.getDouble(2),b.getDouble(3),b.getDouble(4),b.getDouble(5),b.getDouble(6))
    }
    out+=HistoricalOptionsReplayEngine.ContractSeries(key,right,strike,lot,bars)
   }
  }
  return out
 }
}
