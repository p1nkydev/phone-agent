package dev.phoneagent.lab

import kotlin.math.*
import org.json.JSONObject

internal enum class Scene(val title:String,val setback:Double) {
    SMART("За прогнозом",0.0), HOME("Вдома",0.0), NIGHT("Ніч",1.0), AWAY("Поза домом",2.0)
}

internal data class Climate(val area:Double?=null,val lag:Double=4.0,val learned:ResponseFit?=null,val previous:Double?=null)
internal data class Outlook(val at:Long,val now:Double,val next:List<Double>) {
    fun fresh(time:Long) = time-at in 0L..5400000L && next.size>=12
}

internal fun parseWeather(data:JSONObject,time:Long):Outlook {
    val current=data.getJSONObject("current")
    val hourly=data.getJSONObject("hourly")
    val times=hourly.getJSONArray("time")
    val values=hourly.getJSONArray("temperature_2m")
    val at=current.getLong("time")*1000
    require(time-at in -60000L..1800000L)
    val first=at/3600000L+1
    val samples=(0..11).map { h ->
        val index=(0 until times.length()).first { times.getLong(it)==(first+h)*3600 }
        values.getDouble(index)
    }
    val now=current.getDouble("temperature_2m")
    require((samples+now).all { it in -60.0..60.0 })
    return Outlook(min(at,time),now,samples)
}

internal data class Suggestion(val raw:Int,val hours:Int,val outside:Double?,val note:String)
internal data class HeatChange(val zone:HeatingZone,val base:Int,val plan:Suggestion)

// Estimate a look-ahead window, not a heat-loss calculation. Measured lag
// dominates. Area is a weak proxy when different rooms share similar flow.
internal fun horizon(room:Climate,supply:Double,base:Double):Int {
    val fit=room.learned
    if(fit?.hours!=null && fit.head!=null) {
        // The observed response already includes the room size and original supply.
        val ratio=(fit.head/(supply-base).coerceAtLeast(5.0)).coerceIn(.7,1.6)
        return (fit.hours*ratio).roundToInt().coerceIn(1,12)
    }
    val mass=sqrt((room.area?:15.0)/15.0).coerceIn(.8,1.25)
    val response=(21.0/(supply-base).coerceAtLeast(5.0)).coerceIn(.7,1.6)
    return (room.lag*mass*response).roundToInt().coerceIn(1,12)
}

internal fun scenarioTarget(zone:HeatingZone,home:Int,scene:Scene):Int {
    val r=requireNotNull(zone.range)
    val steps=(scene.setback*r.factor/r.step).roundToInt()
    return (home-steps*r.step).coerceAtLeast(r.min)
}

internal fun suggest(zone:HeatingZone,scene:Scene,base:Int,room:Climate,supply:Double,
    weather:Outlook?,time:Long):Suggestion {
    require(zone.allows(base))
    val r=requireNotNull(zone.range)
    val goal=r.degrees(base)
    val hours=horizon(room,supply,goal)
    if(scene!=Scene.SMART || weather==null || !weather.fresh(time)) return Suggestion(base,hours,null,"Без прогнозу")
    val outside=weather.next[hours-1]
    val trend=(outside+weather.next.take(hours).average())/2-weather.now
    val current=requireNotNull(zone.current)
    // Avoid adding heat near target while the room is already warming (and vice versa).
    val drift=current-(room.previous ?: current)
    val projected=current+(drift*hours.coerceAtMost(2)).coerceIn(-.4,.4)
    val step=r.degrees(r.step)
    // Always reference the saved scenario, never compound a previous correction.
    val cap=floor(.5/step).toInt()
    val direction=when {
        cap==0 || supply<=goal -> 0
        trend>=2.5 && current>=goal-.2 && projected>=goal-.2 -> -1
        trend<=-3.0 && current<=goal && projected<=goal && outside<goal-5 -> 1
        else -> 0
    }
    val candidate=base+direction*cap*r.step
    val raw=if(zone.allows(candidate) && r.degrees(candidate) in 16.0..27.0) candidate else base
    val note=when {
        raw<base -> "Потепління · менше нагріву"
        raw>base -> "Похолодання · завчасний нагрів"
        cap==0 -> "Крок більший за 0,5°"
        else -> "Без поправки"
    }
    return Suggestion(raw,hours,outside,note)
}

internal fun HeatingZone.initialOptIn() = listOf("ванн","коридор").any { name.lowercase().contains(it) }
