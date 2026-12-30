package dev.phoneagent.lab

import java.io.*
import kotlin.math.*

internal const val HALF_HOUR=1800000L
internal const val MAX_SAMPLES=14*48
internal const val MAX_ROOMS=12
internal const val MAX_GAP=HALF_HOUR*3

// Tenths of a degree. A missing relay report stays unknown.
internal data class HeatSample(val time:Long,val actual:Int,val goal:Int,val water:Int,val relay:Boolean?,
    val comfort:Int=0,val forecast:Boolean=false) {
    fun valid()=(comfort==0 || comfort in 50..400) && actual in 50..400 && goal in 50..400 && water in 50..900
    fun demand()=relay ?: (goal-actual>=3)
}

internal fun HeatingZone.sample(time:Long,supply:Double):HeatSample? {
    if(!online || reason.isNotBlank() || current==null || target==null || range==null) return null
    return HeatSample(time,(current*10).roundToInt(),(range.degrees(target)*10).roundToInt(),
        (supply*10).roundToInt(),heating).takeIf { it.valid() }
}

internal fun window(history:List<HeatSample>,now:Long,point:HeatSample?=null):List<HeatSample> {
    val kept=history.filter { now-it.time in 0 until MAX_SAMPLES*HALF_HOUR }.toMutableList()
    if(point!=null && point.time==now && point.valid()) {
        if(kept.lastOrNull()?.time?.div(HALF_HOUR)==now/HALF_HOUR) kept.removeAt(kept.lastIndex)
        kept.add(point)
    }
    return kept.takeLast(MAX_SAMPLES)
}

internal data class ResponseFit(val cycles:Int=0,val hours:Double?=null,val head:Double?=null,val inferred:Boolean=false)
private data class Rise(val start:Long,val hours:Double,val head:Double,val inferred:Boolean)
private fun List<Double>.median():Double {
    val sorted=sorted()
    return (sorted[(size-1)/2]+sorted[size/2])/2.0
}

// Estimate time to the first sustained 0.2°C rise after demand starts.
// Never treat the start of a recording or an outage as a heating event.
internal fun fitResponse(samples:List<HeatSample>):ResponseFit {
    val rises=mutableListOf<Rise>()
    for(i in 2 until samples.lastIndex) {
        val before=samples[i-1]
        val start=samples[i]
        val prior=samples[i-2]
        if(before.demand() || prior.demand() || !start.demand()) continue
        if(start.time-before.time !in 1L..MAX_GAP || before.time-prior.time !in 1L..MAX_GAP) continue
        if(before.actual>prior.actual+1 || start.actual>before.actual+1 || start.water<=start.goal) continue
        if(before.relay!=start.relay && (before.relay==null || start.relay==null)) continue
        if(start.relay==null && start.goal-before.goal<2 && before.actual<=start.actual) continue
        for(j in i+1 until samples.size) {
            val p=samples[j]
            val prev=samples[j-1]
            val elapsed=(p.time-start.time)/3600000.0
            if(elapsed>12 || p.time-prev.time !in 1L..MAX_GAP || abs(p.actual-prev.actual)>15 ||
                abs(p.water-start.water)>5 || p.goal!=start.goal) break
            if(p.actual>=start.actual+2) {
                val next=samples.getOrNull(j+1) ?: break
                if(next.time-p.time in 1L..MAX_GAP && next.actual>=start.actual+2 &&
                    next.goal==start.goal && abs(next.actual-p.actual)<=15 && elapsed>=.25) {
                    rises.add(Rise(start.time,elapsed,(start.water-start.goal)/10.0,start.relay==null))
                }
                break
            }
            if(!p.demand()) break
        }
    }
    val n=rises.size
    if(n<4) return ResponseFit(n)
    val median=rises.map { it.hours }.median()
    val consistent=rises.filter { abs(it.hours-median)<=max(.75,median*.35) }
    if(consistent.size<4 || consistent.size*3<n*2 ||
        consistent.last().start-consistent.first().start<48*HALF_HOUR) return ResponseFit(n)
    return ResponseFit(n,consistent.map { it.hours }.median(),consistent.map { it.head }.median(),
        consistent.any { it.inferred })
}

internal data class ThermalLog(val points:List<HeatSample>) {
    val fit=fitResponse(points)
}

// One bounded file. 14 bytes per sample plus room ids and a small header.
internal fun writeLogs(out:DataOutput,logs:Map<String,ThermalLog>) {
    require(logs.size<=MAX_ROOMS)
    out.writeInt(2)
    out.writeInt(logs.size)
    for((id,log) in logs) {
        require(id.length<=128 && log.points.size<=MAX_SAMPLES)
        out.writeUTF(id)
        out.writeInt(log.points.size)
        // The entire 14-day window fits in a signed millisecond offset.
        val epoch=log.points.firstOrNull()?.time ?: 0L
        out.writeLong(epoch)
        for(p in log.points) {
            val offset=p.time-epoch
            require(offset in 0L..MAX_SAMPLES*HALF_HOUR)
            out.writeInt(offset.toInt())
            out.writeShort(p.actual)
            out.writeShort(p.goal)
            out.writeShort(p.water)
            out.writeShort(p.comfort)
            out.writeBoolean(p.forecast)
            out.writeByte(when(p.relay) { true->1; false->0; null->2 })
        }
    }
}

internal fun readLogs(input:DataInput,now:Long):Map<String,ThermalLog> {
    val version=input.readInt().also { require(it in 1..2) }
    return buildMap {
        repeat(input.readInt().also { require(it in 0..MAX_ROOMS) }) {
            val id=input.readUTF().also { require(it.length<=128) }
            val count=input.readInt().also { require(it in 0..MAX_SAMPLES) }
            val epoch=if(version==2) input.readLong() else 0L
            val raw=List(count) {
                val time=if(version==2) epoch+input.readInt() else input.readLong()
                val actual=input.readShort().toInt()
                val goal=input.readShort().toInt()
                val water=input.readShort().toInt()
                val comfort=if(version==2) input.readShort().toInt() else 0
                val forecast=version==2 && input.readBoolean()
                val relay=when(input.readByte().toInt()) { 0->false; 1->true; else->null }
                HeatSample(time,actual,goal,water,relay,comfort,forecast).also { require(it.valid()) }
            }
            val points=window(raw,now)
            if(points.isNotEmpty()) put(id,ThermalLog(points))
        }
    }
}
