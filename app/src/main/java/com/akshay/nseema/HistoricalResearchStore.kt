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
 fun savedExpiryCount(underlying:String):Int=readableDatabase.rawQuery("SELECT COUNT(DISTINCT expiry) FROM expiry_runs WHERE underlying=?",arrayOf(underlying)).use{if(it.moveToFirst())it.getInt(0) else 0}
 fun savedCandleCount(underlying:String):Long=readableDatabase.rawQuery("SELECT COUNT(*) FROM option_candles WHERE underlying=?",arrayOf(underlying)).use{if(it.moveToFirst())it.getLong(0) else 0L}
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
