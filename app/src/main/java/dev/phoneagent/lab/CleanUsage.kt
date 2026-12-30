package dev.phoneagent.lab

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.*

internal data class CleanRun(val start:Long,val seconds:Long,val area:Double,val complete:Boolean)
internal data class RobotTotals(val seconds:Long,val area:Double,val count:Long,val ids:List<Long>)
internal data class RobotHistory(val totals:RobotTotals?=null,val runs:List<CleanRun> = emptyList(),val missing:Int=0,val updated:Long=0)

private fun fields(raw:Any,keys:List<String>):JSONArray {
    val v=if(raw is JSONArray && raw.length()==1) raw.get(0) else raw
    if(v is JSONObject) return JSONArray().also { a -> keys.forEach { a.put(v.opt(it) ?: JSONObject.NULL) } }
    return v as JSONArray
}

internal fun robotTotals(raw:Any):RobotTotals {
    val a=fields(raw,listOf("clean_time","clean_area","clean_count","records"))
    val records=a.optJSONArray(3) ?: JSONArray()
    return RobotTotals(a.getLong(0),a.getLong(1)/1e6,a.getLong(2),
        List(records.length()) { records.optLong(it) }.filter { it>0 }.distinct().sortedDescending()
    ).also { require(it.seconds>=0 && it.area>=0 && it.count>=0) }
}

internal fun cleanRun(raw:Any):CleanRun {
    val a=fields(raw,listOf("begin","end","duration","area","error","complete"))
    return CleanRun(a.getLong(0),a.getLong(2),a.getLong(3)/1e6,a.optInt(5)==1 || a.optBoolean(5))
        .also { require(it.start>0 && it.seconds>=0 && it.area>=0) }
}

internal class CleanUsage(context:Context) {
    private val prefs=context.getSharedPreferences("robot_usage",Context.MODE_PRIVATE)
    val data=MutableStateFlow(RobotHistory())
    fun clear() {
        prefs.edit().clear().apply()
        data.value=RobotHistory()
    }
    fun sync(call:(String,JSONArray)->Any) {
        val since=firstDay(365).atStartOfDay(homeZone).toEpochSecond()
        val now=System.currentTimeMillis()
        val runs=linkedMapOf<Long,CleanRun>()
        val saved=JSONArray(prefs.getString("runs","[]")!!)
        for(i in 0 until saved.length()) {
            val a=saved.getJSONArray(i)
            val r=CleanRun(a.getLong(0),a.getLong(1),a.getDouble(2),a.getBoolean(3))
            if(r.start in since..now/1000) runs[r.start]=r
        }
        val previous=prefs.getString("totals",null)?.let { robotTotals(JSONArray(it)) }
        data.value=RobotHistory(previous,runs.values.sortedByDescending { it.start },updated=prefs.getLong("at",0))
        val totals=robotTotals(call("get_clean_summary",JSONArray()))
        val ids=totals.ids.filter { it in since..now/1000 }
        fun publish() {
            data.value=RobotHistory(totals,runs.values.sortedByDescending { it.start }.take(2048),
                ids.count { it !in runs },now)
        }
        publish()
        val started=System.nanoTime()
        for(id in ids.filterNot { it in runs }.take(12)) {
            if(System.nanoTime()-started>6000000000L) break
            val run=runCatching { cleanRun(call("get_clean_record",JSONArray().put(id))) }.getOrNull() ?: break
            if(run.start==id) runs[id]=run
            publish()
        }
        val rows=JSONArray()
        data.value.runs.forEach { rows.put(JSONArray(listOf(it.start,it.seconds,it.area,it.complete))) }
        prefs.edit().putString("runs",rows.toString()).putLong("at",now)
            .putString("totals",JSONArray(listOf(totals.seconds,(totals.area*1e6).toLong(),totals.count)).toString()).apply()
    }
}
