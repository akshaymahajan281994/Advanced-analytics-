package com.akshay.nseema

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.Executors

/** Throw this from fetch functions for any non-2xx response. */
class FnoHttpException(val code:Int,message:String):Exception(message)

/**
 * Serial option-chain loader with per-symbol/expiry state, one-minute freshness,
 * explicit retry after failures, and append-only local snapshots.
 *
 * All public methods except close() are expected to be called on the main thread.
 */
class FnoChainStore(
    private val fetchExpiries:(String)->List<String>,
    private val fetchChain:(String,String)->JSONArray,
    private val snapshotDir:File,
    private val onChange:(String)->Unit
) {
    data class Chain(
        val symbol:String,val expiry:String,val expiries:List<String>,
        val rows:JSONArray,val previousRows:JSONArray?,val fetchedAtMs:Long,
        val previousAtMs:Long?=null
    )
    sealed class State {
        object Idle:State()
        data class Loading(val last:Chain?):State()
        data class Ready(val chain:Chain):State()
        data class Failed(val message:String,val last:Chain?):State()
    }

    private val main=Handler(Looper.getMainLooper())
    private val worker=Executors.newSingleThreadExecutor()
    private val states=HashMap<String,State>() // main thread only
    private val expiryCache=HashMap<String,Pair<LocalDate,List<String>>>() // worker only
    @Volatile private var blockedUntilMs=0L
    private var rateLimitHits=0
    @Volatile private var closed=false
    @Volatile private var wanted=""
    private val zone=ZoneId.of("Asia/Kolkata")
    private val maxAgeMs=60_000L

    private fun key(symbol:String,expiry:String)="$symbol|$expiry"
    fun state(symbol:String,expiry:String):State=states[key(symbol,expiry)]?:State.Idle

    fun load(symbol:String,expiry:String,force:Boolean=false){
        if(closed)return
        val requestKey=key(symbol,expiry)
        wanted=requestKey
        val current=states[requestKey]?:State.Idle
        val last=when(current){
            is State.Ready->current.chain
            is State.Failed->current.last
            is State.Loading->return
            State.Idle->lastSaved(symbol,expiry)?.let{(rows,time)->
                Chain(symbol,expiry,emptyList(),copyRows(rows)?:JSONArray(),null,time)
            }
        }
        if(!force&&current is State.Failed)return
        val now=System.currentTimeMillis()
        if(!force&&current is State.Ready&&now-current.chain.fetchedAtMs<maxAgeMs)return
        if(now<blockedUntilMs){
            states[requestKey]=State.Failed("Rate limited. Retry in ${(blockedUntilMs-now)/1000+1}s.",last)
            onChange(symbol)
            return
        }
        states[requestKey]=State.Loading(last)

        try{
            worker.execute {
                if(closed)return@execute
                if(requestKey!=wanted){
                    main.post{
                        if(!closed&&states[requestKey] is State.Loading){
                            if(last!=null)states[requestKey]=State.Ready(last) else states.remove(requestKey)
                        }
                    }
                    return@execute
                }
                val result=runCatching{
                    val wait=blockedUntilMs-System.currentTimeMillis()
                    if(wait>0)throw FnoHttpException(429,"Rate limited")
                    val today=LocalDate.now(zone)
                    val cached=expiryCache[symbol]?.takeIf{it.first==today}?.second
                    val expiries=cached?:fetchExpiries(symbol)
                        .filter{!LocalDate.parse(it).isBefore(today)}
                        .distinct().sorted()
                        .also{if(it.isNotEmpty())expiryCache[symbol]=today to it}
                    val chosen=expiry.ifBlank{expiries.firstOrNull().orEmpty()}
                    check(chosen in expiries){"No active expiry for $symbol"}
                    val rows=fetchChain(symbol,chosen)
                    check(rows.length()>0){"Empty option chain"}
                    val fetchedAt=System.currentTimeMillis()
                    val previous=last?.takeIf{it.expiry==chosen}?.let{copyRows(it.rows) to it.fetchedAtMs}
                        ?:lastSaved(symbol,chosen)
                    Chain(symbol,chosen,expiries,copyRows(rows)?:JSONArray(),previous?.first,
                        fetchedAt,previous?.second).also(::saveSnapshot)
                }
                main.post{
                    if(closed)return@post
                    // A request for a selection the user has left may be retained
                    // as a disk snapshot, but must never replace the visible state.
                    if(requestKey!=wanted)return@post
                    result.onSuccess{chain->
                        rateLimitHits=0
                        states[requestKey]=State.Ready(chain)
                        states[key(symbol,chain.expiry)]=State.Ready(chain)
                    }.onFailure{e->
                        if(e is FnoHttpException&&e.code==429&&System.currentTimeMillis()>=blockedUntilMs){
                            rateLimitHits=(rateLimitHits+1).coerceAtMost(5)
                            blockedUntilMs=System.currentTimeMillis()+(2000L shl rateLimitHits)
                        }
                        states[requestKey]=State.Failed((e.message?:e.javaClass.simpleName).take(160),last)
                    }
                    onChange(symbol)
                }
            }
        }catch(e:java.util.concurrent.RejectedExecutionException){
            states[requestKey]=State.Failed("Option-chain worker is unavailable.",last)
            onChange(symbol)
        }
    }

    private fun copyRows(rows:JSONArray?):JSONArray?=rows?.let{JSONArray(it.toString())}
    private fun safeName(value:String)=value.replace(Regex("[^A-Za-z0-9._-]"),"_")

    private fun lastSaved(symbol:String,expiry:String):Pair<JSONArray,Long>?=runCatching{
        val prefix=safeName("${symbol}_${expiry}_")
        val file=snapshotDir.listFiles()?.filter{it.isFile&&it.name.startsWith(prefix)}?.maxByOrNull{it.name}
        val line=file?.useLines{it.lastOrNull{row->row.isNotBlank()}}
        line?.let{JSONObject(it)}?.let{copyRows(it.getJSONArray("rows"))!! to it.getLong("t")}
    }.getOrNull()

    private fun saveSnapshot(chain:Chain){
        runCatching{
            snapshotDir.mkdirs()
            val name=safeName("${chain.symbol}_${chain.expiry}_${LocalDate.now(zone)}.jsonl")
            val line=JSONObject().put("t",chain.fetchedAtMs).put("rows",copyRows(chain.rows)).toString()
            File(snapshotDir,name).appendText(line+"\n")
        }
    }

    fun close(){
        closed=true
        worker.shutdownNow()
    }
}
