package dev.phoneagent.lab

import org.json.*
import java.util.Locale

internal data class TempRange(val factor:Int,val min:Int,val max:Int,val step:Int) {
    fun valid(raw:Int) = raw in min..max && (raw-min)%step==0
    fun degrees(raw:Int) = raw.toDouble()/factor
}

internal data class HeatingZone(val id:String,val name:String,val online:Boolean,val current:Double?,
    val target:Int?,val range:TempRange?,val reason:String,val diagnostic:String,val humidity:Double?=null,val heating:Boolean?=null,val window:Boolean?=null) {
    fun allows(raw:Int) = online && reason.isEmpty() && range!=null && range.valid(raw)
    fun adjust(from:Int,direction:Int):Int? {
        val step=range?.step ?: return null
        if (!allows(from) || direction !in listOf(-1,1)) return null
        return (from+step*direction).takeIf { allows(it) }
    }
    fun command(raw:Int):JSONArray {
        require(allows(raw))
        return JSONArray().put(JSONObject().put("code","temp_set").put("value",raw))
    }
}
internal data class Floors(val zones:List<HeatingZone> = emptyList(),val busy:Boolean=false,
    val message:String="",val failed:Boolean=false,val at:Long=0,val other:String="")

internal fun degreesLabel(n:Double?) = if(n==null) "—" else String.format(Locale.UK,"%.1f",n).replace('.',',')+"°"

private fun JSONObject.field(group:String,code:String):JSONObject? {
    val entries=optJSONArray(group) ?: return null
    return (0 until entries.length()).mapNotNull { entries.optJSONObject(it) }
        .singleOrNull { it.optString("code")==code && it.optString("type").equals("Integer",true) }
        ?.let { runCatching { JSONObject(it.get("values").toString()) }.getOrNull() }
}
private fun JSONObject.factor():Int? {
    if (optString("unit").trim().lowercase() !in listOf("℃","°c","c")) return null
    return when(opt("scale")?.toString()) { "0"->1; "1"->10; else->null }
}
private fun JSONObject.range():TempRange? {
    val f=factor() ?: return null
    val min=opt("min")?.toString()?.toIntOrNull() ?: return null
    val max=opt("max")?.toString()?.toIntOrNull() ?: return null
    val step=opt("step")?.toString()?.toIntOrNull() ?: return null
    if (min !in -50*f..100*f || max !in (min+1)..100*f || step !in 1..(max-min)) return null
    return TempRange(f,min,max,step)
}

private val humidityCodes=listOf("humidity_current","humidity_value","va_humidity",
    "current_humidity","humidity_indoor","indoor_humidity","room_humidity","humidity","hum_current","hum_value")

internal fun relativeHumidity(values:Map<String,Any?>,spec:JSONObject):Double? =
    humidityCodes.firstNotNullOfOrNull { code ->
        val raw=values[code]?.toString()?.toDoubleOrNull() ?: return@firstNotNullOfOrNull null
        val field=spec.field("status",code)
        val unit=field?.optString("unit").orEmpty().lowercase().replace(" ","").replace('％','%')
        if(unit !in setOf("","%","%rh","rh%","rh")) return@firstNotNullOfOrNull null
        val factor=when(field?.opt("scale")?.toString()) {
            null,"0" -> 1
            "1" -> 10
            "2" -> 100
            else -> return@firstNotNullOfOrNull null
        }
        if(raw < (field?.optDouble("min",0.0)?:0.0) || raw > (field?.optDouble("max",100.0*factor)?:100.0*factor))
            return@firstNotNullOfOrNull null
        (raw/factor).takeIf { it in 0.0..100.0 }
    }

internal fun humidityLabel(value:Double?)=if(value==null) "—" else
    String.format(Locale.US,"%.1f",value).removeSuffix(".0").replace('.',',')+"%"

internal fun relayState(values:Map<String,Any?>):Boolean? {
    for (key in listOf("work_state","work_status","heating_state")) {
        when(values[key]?.toString()?.trim()?.lowercase()) {
            "heating","warming","heat_on" -> return true
            "idle","standby","waiting","wait","heat_off" -> return false
        }
    }
    return null
}

internal fun parseZone(id:String,name:String,category:String,online:Boolean,
    values:Map<String,Any?>,spec:JSONObject):HeatingZone {
    val currentSpec=spec.field("status","temp_current")
    val targetSpec=spec.field("status","temp_set")
    val writeSpec=spec.field("functions","temp_set")
    val range=writeSpec?.range()
    val current=values["temp_current"]?.toString()?.toIntOrNull()?.let { raw ->
        currentSpec?.factor()?.let { raw.toDouble()/it }?.takeIf { it in -40.0..80.0 }
    }
    val target=values["temp_set"]?.toString()?.toIntOrNull()
    val mode=values["mode"]?.toString()?.lowercase()
    val reason=when {
        !online -> "Немає зв’язку"
        category!="wk" -> "Перевір тип пристрою"
        values["switch"]?.toString() in listOf("false","0") -> "Вимкнено"
        values["child_lock"]?.toString() in listOf("true","1") -> "Заблоковано"
        mode!=null && mode !in listOf("manual","man","hand") -> "Режим · $mode"
        range==null || target==null || !range.valid(target) || current==null ||
            (targetSpec!=null && targetSpec.factor()!=range.factor) -> "Перевір параметри"
        else -> ""
    }
    val info=buildString {
        append("$category · "+values.keys.sorted().joinToString())
        for (code in listOf("temp_current","temp_set","mode","switch","work_state","child_lock")) {
            if (code in values) append("\n$code = ${values[code]}")
        }
        for (code in humidityCodes.filter { it in values }) {
            append("\n$code = ${values[code]} · ${spec.field("status",code)}")
        }
        append("\nДатчик $currentSpec\nЦіль $targetSpec\nЗапис $writeSpec")
    }
    val viewRange=if(reason.isEmpty()) range else targetSpec?.range() ?: range
    return HeatingZone(id,name,online,current,target?.takeIf { viewRange?.valid(it)==true },viewRange,reason,info,
        if(online) relativeHumidity(values,spec) else null,relayState(values),windowSetting(spec,values["window_check"]))
}

internal fun windowSetting(spec:JSONObject,value:Any?):Boolean? {
    val list=spec.optJSONArray("functions") ?: return null
    return (value as? Boolean)?.takeIf {
        (0 until list.length()).any { i ->
            val f=list.optJSONObject(i)
            f?.optString("code")=="window_check" && f.optString("type").equals("Boolean",true)
        }
    }
}
