package dev.phoneagent.lab

import java.time.LocalDateTime
import kotlin.math.*

internal data class NightTiming(val cool:Int=0,val warm:Int=0) {
    fun start(n:Night)=(n.start-cool+1440)%1440
    fun end(n:Night)=(n.end-warm+1440)%1440
    // Identify the night by the requested bedtime, even if preparation starts yesterday.
    fun cycle(n:Night,time:LocalDateTime):String? =
        n.copy(end=(n.end-warm+cool+1440)%1440).cycle(time.plusMinutes(cool.toLong()))
}

// Median net rate across sustained periods in one relay state. Ignore gaps,
// sudden drafts and short readings. Normalize heating to the current water temperature.
private fun rate(points:List<HeatSample>,on:Boolean,supply:Double):Double? {
    val estimates=points.windowed(4).mapNotNull { group ->
        if(group.any { it.demand()!=on } || group.zipWithNext().any { (a,b) ->
            b.time-a.time !in 1L..MAX_GAP || abs(b.actual-a.actual)>10
        }) return@mapNotNull null
        val first=group.first()
        val last=group.last()
        val hours=(last.time-first.time)/3600000.0
        if(hours<1) return@mapNotNull null
        val delta=(last.actual-first.actual)/10.0*(if(on) 1 else -1)
        val head=if(on) ((supply-first.actual/10.0).coerceAtLeast(5.0)/
            ((first.water-first.actual)/10.0).coerceAtLeast(5.0)).coerceIn(.65,1.5) else 1.0
        (delta/hours*head).takeIf { it in .05..1.5 }
    }.sorted()
    return if(estimates.size>=3) estimates[estimates.size/2] else null
}

internal fun timing(n:Night,room:Climate,supply:Double,base:Double,
    points:List<HeatSample>,outside:Double?):NightTiming {
    if(!n.adaptive || n.start==n.end) return NightTiming()
    val duration=(n.end-n.start+1440)%1440
    val lag=horizon(room,supply,base).toDouble()
    val loss=outside?.let { ((base-it)/20.0).coerceIn(.7,1.4) } ?: 1.0
    val cooling=rate(points,false,supply) ?: (0.5*sqrt(4.0/room.lag.coerceIn(1.0,12.0)))
    val heating=rate(points,true,supply)
    val down=n.drop/cooling/loss
    val up=(if(heating!=null) lag+max(0.0,n.drop-.2)/heating else lag*(.6+.4*n.drop)) * sqrt(loss)
    fun lead(hours:Double,available:Int)=minOf(240,available/30*15,(hours*4).roundToInt()*15)
    return NightTiming(lead(down,1440-duration),lead(up,duration))
}

internal fun HeatStore.nightTiming(n:Night,z:HeatingZone,base:Int,now:Long):NightTiming {
    if(!n.adaptive || z.range==null) return NightTiming()
    val forecast=weather.value?.takeIf { it.fresh(now) }?.next?.take(4)?.average()
    val points=history.logs.value[z.id]?.points.orEmpty().filter { now-it.time in 0L..MAX_SAMPLES*HALF_HOUR }
    return timing(n,climate(z.id),supply.value,z.range.degrees(base),points,forecast)
}
