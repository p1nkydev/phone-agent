package dev.phoneagent.lab

import android.net.Network
import org.json.*
import java.net.URI
import java.net.URLEncoder
import java.util.Base64
import java.util.UUID
import javax.crypto.*
import javax.crypto.spec.*
import javax.net.ssl.HttpsURLConnection

internal class LightError(val hint: String): Exception()

// Wire compatibility with tuya-device-sharing-sdk 0.2.15, CustomerApi.
internal object Sharing {
    // Scope the optional route to the current synchronous operation only.
    private val route=ThreadLocal<Network>()
    fun <T> via(network:Network,block:()->T):T {
        route.set(network)
        return try { block() } finally { route.remove() }
    }
    private const val client = "HA_3y9q4ak7g4ephrvke"
    private const val login = "https://apigw.iotbing.com/v1.0/m/life/home-assistant/qrcode/tokens"
    private fun escape(v:String)=URLEncoder.encode(v,"UTF-8")
    private fun http(url:String,post:Boolean,headers:Map<String,String> = emptyMap(),body:String?=null):JSONObject {
        val uri=URI(url)
        require(uri.scheme=="https" && uri.userInfo==null &&
            listOf(".tuyaeu.com",".tuyaus.com",".tuyacn.com",".tuyain.com",".tuya.com",".iotbing.com",".tuyaeu.eu",".tuyaz.com",".tuyaus.us").any { uri.host.endsWith(it) })
        val c=(route.get()?.openConnection(uri.toURL()) ?: uri.toURL().openConnection()) as HttpsURLConnection
        try {
            c.requestMethod=if(post) "POST" else "GET"
            c.instanceFollowRedirects=false
            c.useCaches=false
            c.connectTimeout=8000
            c.readTimeout=10000
            headers.forEach { (k,v)->c.setRequestProperty(k,v) }
            if(body!=null){
                c.doOutput=true
                c.setRequestProperty("Content-Type","application/json")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            if(c.responseCode !in 200..299) throw LightError("Smart Life · HTTP ${c.responseCode}")
            val data=JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            if(!data.optBoolean("success")) throw LightError("Smart Life · код ${data.optInt("code")}.")
            return data
        } finally { c.disconnect() }
    }
    fun qr(code:String)=http("$login?clientid=$client&usercode=${escape(code)}&schema=haauthorize",true)
        .getJSONObject("result").getString("qrcode")
    fun signIn(code:String,token:String):JSONObject {
        val data=http("$login/${escape(token)}?clientid=$client&usercode=${escape(code)}",false)
        val r=data.getJSONObject("result")
        return JSONObject().put("endpoint",r.getString("endpoint").trimEnd('/'))
            .put("access",r.getString("access_token")).put("refresh",r.getString("refresh_token"))
            .put("until",data.getLong("t")+r.getLong("expire_time")*1000)
    }
    private fun mac(key:String,value:String)=Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key.toByteArray(),"HmacSHA256"))
        doFinal(value.toByteArray()).hex()
    }
    fun secret(id:String,hash:String)=mac(id,hash).take(16)
    fun signature(hash:String,headers:Map<String,String>,data:String)=mac(hash,
        headers.filterValues { it.isNotEmpty() }.entries.joinToString("||") { it.key+"="+it.value } + data)
    fun encode(secret:String,plain:String):String {
        val alphabet="ABCDEFGHJKMNPQRSTWXYZabcdefhijkmnprstwxyz2345678"
        val nonce=ByteArray(12){ alphabet[rng.nextInt(alphabet.length)].code.toByte() }
        val c=Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE,SecretKeySpec(secret.toByteArray(),"AES"),GCMParameterSpec(128,nonce))
        return (nonce+c.doFinal(plain.toByteArray())).b64()
    }
    fun decode(secret:String,data:String):String {
        val bytes=Base64.getDecoder().decode(data)
        val c=Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE,SecretKeySpec(secret.toByteArray(),"AES"),GCMParameterSpec(128,bytes,0,12))
        return String(c.doFinal(bytes,12,bytes.size-12),Charsets.UTF_8)
    }
    private fun call(session:JSONObject,path:String,params:JSONObject?=null,post:Boolean=false):String {
        val rid=UUID.randomUUID().toString()
        val hash=md5raw(rid+session.getString("refresh")).hex()
        val key=secret(rid,hash)
        val enc=params?.let { encode(key,it.toString()) }.orEmpty()
        val headers=linkedMapOf("X-appKey" to client,"X-requestId" to rid,"X-sid" to "",
            "X-time" to System.currentTimeMillis().toString(),"X-token" to session.getString("access"))
        headers["X-sign"]=signature(hash,headers,enc)
        val query=if(!post && enc.isNotEmpty()) "?encdata="+escape(enc) else ""
        val result=http(session.getString("endpoint")+path+query,post,headers,
            if(post) JSONObject().put("encdata",enc).toString() else null)
        if(result.isNull("result") || result.optString("result").isEmpty()) return ""
        if(post && result.opt("result") is Boolean) return result.getBoolean("result").toString()
        return decode(key,result.getString("result"))
    }
    fun session(vault:RockVault):JSONObject {
        val s=vault.read()
        if(s.getLong("until")<=System.currentTimeMillis()+120000) {
            val t=JSONObject(call(s,"/v1.0/m/token/"+escape(s.getString("refresh"))))
            s.put("access",t.getString("accessToken")).put("refresh",t.getString("refreshToken"))
                .put("until",System.currentTimeMillis()+t.getLong("expireTime")*1000)
            vault.save(s)
        }
        return s
    }
    private fun JSONArray.items()=List(length()){getJSONObject(it)}
    private fun flag(v:Any?):Boolean?=when(v?.toString()?.trim()?.lowercase()){
        "true","1","online" -> true
        "false","0","offline" -> false
        else -> null
    }
    private fun available(d:JSONObject?):Boolean? {
        if(d==null) return null
        return listOf("online","is_online","isOnline").firstNotNullOfOrNull { flag(d.opt(it)) }
    }
    private fun props(d:JSONObject?):Map<String,Any?> {
        val values=d?.opt("status")
        return when(values) {
            is JSONArray -> (0 until values.length()).mapNotNull { values.optJSONObject(it) }
                .filter { it.has("code") && !it.isNull("value") }.associate { it.getString("code") to it.opt("value") }
            is JSONObject -> values.keys().asSequence().associateWith { values.opt(it) }
            else -> emptyMap()
        }
    }
    private fun label(value:Boolean?)=when(value) { true->"онлайн"; false->"офлайн"; null->"немає даних" }

    internal fun resolve(summary:JSONObject,detail:JSONObject?,failure:String?=null):Lamp {
        val id=summary.getString("id")
        val exact=detail?.takeIf { it.optString("id")==id }
        val listed=available(summary)
        val checked=available(exact)
        val conflict=listed!=null && checked!=null && listed!=checked
        val available=if(conflict) null else checked?:listed
        val values=props(summary)+props(exact)
        val power=flag(values["switch_led"])
        val unknown=available==null || (available && power==null)
        fun describe(d:JSONObject?,status:Boolean?):String {
            val p=props(d)
            return listOfNotNull(label(status),when(flag(p["switch_led"])) { true->"увімкнено"; false->"вимкнено";null->null },
                p["bright_value_v2"]?.toString()?.toIntOrNull()?.let { "${it/10.0}%" }).joinToString(", ")
        }
        val diagnostic="Список: ${describe(summary,listed)}\nДеталі: ${failure?:describe(exact,checked)}"+
            if(available==true && power==null) " · Немає switch_led" else ""
        return Lamp(id,summary.getString("name").trim(),available==true && !unknown,power==true,
            values["bright_value_v2"]?.toString()?.toIntOrNull(),values["temp_value_v2"]?.toString()?.toIntOrNull(),
            values["work_mode"] as? String,values.containsKey("colour_data_v2"),unknown,diagnostic,conflict)
    }

    private fun devices(s:JSONObject):List<JSONObject> {
        val homes=JSONArray(call(s,"/v1.0/m/life/users/homes")).items()
        return homes.flatMap { home ->
            JSONArray(call(s,"/v1.0/m/life/ha/home/devices",JSONObject().put("homeId",home.get("ownerId").toString()))).items()
        }.distinctBy { it.getString("id") }
    }

    // The home list may lag behind a device write. Query the same detail
    // endpoint as lighting and only merge the detector field for the exact id.
    private fun windowDetails(s:JSONObject,devices:List<JSONObject>):Map<String,JSONObject> =
        devices.filter { it.optString("category")=="wk" && "window_check" in props(it) }
            .chunked(10).flatMap { batch ->
                val ids=batch.joinToString(",") { it.getString("id") }
                runCatching {
                    JSONArray(call(s,"/v1.0/m/life/ha/devices/detail",JSONObject().put("devIds",ids))).items()
                }.getOrDefault(emptyList())
            }.associateBy { it.optString("id") }

    internal fun windowReport(summary:JSONObject,detail:JSONObject?):Boolean? {
        if(summary.optString("category")!="wk" || available(summary)!=true) return null
        val exact=detail?.takeIf { it.optString("id")==summary.getString("id") }
        if(available(exact)==false) return null
        val value=props(exact)["window_check"] ?: props(summary)["window_check"]
        return when(value?.toString()?.trim()?.lowercase()) {
            "1","true" -> true
            "0","false" -> false
            else -> null
        }
    }

    private fun readZone(s:JSONObject,d:JSONObject,detail:JSONObject?=null):HeatingZone {
        val id=d.getString("id")
        require(id.matches(Regex("[a-zA-Z0-9_-]+")))
        val spec=runCatching { JSONObject(call(s,"/v1.1/m/life/$id/specifications")) }.getOrDefault(JSONObject())
        return parseZone(id,d.getString("name").trim(),d.optString("category"),available(d)==true,
            props(d).let { values ->
                if("window_check" in values) values+("window_check" to windowReport(d,detail)) else values
            },spec)
    }

    // Re-read each selected device before dispatch. A partial batch is never retried.
    fun scene(s:JSONObject,changes:List<HeatChange>,progress:(String)->Unit):Floors {
        val done=mutableListOf<String>()
        val skipped=mutableListOf<String>()
        for ((zone,_,plan) in changes) {
            if (zone.target==plan.raw) continue
            progress(zone.name)
            val fresh=devices(s).singleOrNull { it.getString("id")==zone.id && it.optString("category")=="wk" }
                ?.let { readZone(s,it) }
            if(fresh==null || fresh.name!=zone.name || fresh.range!=zone.range ||
                fresh.target!=zone.target || !fresh.allows(plan.raw)) {
                skipped.add(zone.name)
                continue
            }
            val result=call(s,"/v1.1/m/thing/${zone.id}/commands",
                JSONObject().put("commands",fresh.command(plan.raw)),true)
            if(result=="false") skipped.add(zone.name) else done.add(zone.id)
        }
        if(done.isNotEmpty()) Thread.sleep(1700)
        val after=floors(s,null,null)
        val confirmed=changes.filter { change ->
            change.zone.name !in skipped && after.zones.any {
                it.id==change.zone.id && it.name==change.zone.name && it.range==change.zone.range &&
                    it.allows(change.plan.raw) && it.target==change.plan.raw
            }
        }
        val missing=changes-confirmed.toSet()
        return after.copy(failed=missing.isNotEmpty(),message="Підтверджено ${confirmed.size} із ${changes.size}"+
            if(missing.isEmpty()) "" else " · Не підтверджено — "+missing.joinToString { it.zone.name })
    }

    fun window(s:JSONObject,z:HeatingZone):Boolean {
        val desired=!requireNotNull(z.window)
        fun read()=devices(s).singleOrNull { it.getString("id")==z.id && it.optString("category")=="wk" }
            ?: throw LightError("Термостат недоступний")
        val summary=read()
        val fresh=readZone(s,summary,windowDetails(s,listOf(summary))[z.id])
        if(!fresh.online || fresh.name!=z.name || fresh.window==null)
            throw LightError("Онови дані термостата")
        if(fresh.window==desired) return desired
        val cmd=JSONArray().put(JSONObject().put("code","window_check").put("value",desired))
        if(call(s,"/v1.1/m/thing/${z.id}/commands",JSONObject().put("commands",cmd),true)=="false")
            throw LightError("Smart Life відхилив зміну")
        var reported:Boolean?=null
        for(wait in listOf(750L,1750L,3000L,5000L)) {
            Thread.sleep(wait)
            val device=read()
            val detail=windowDetails(s,listOf(device))[z.id]
            reported=windowReport(device,detail)
            if(reported==desired) return desired
        }
        throw LightError(when(reported) {
            true -> "Детектор залишається ввімкненим у Smart Life. Перевір налаштування термостата."
            false -> "Детектор залишається вимкненим у Smart Life. Перевір налаштування термостата."
            null -> "Термостат не повідомив стан детектора. Онови дані."
        })
    }

    fun floors(s:JSONObject,expected:HeatingZone?,raw:Int?):Floors {
        val all=devices(s).filter { it.optString("category")!="dj" }
        val candidates=all.filter { it.optString("category")=="wk" || "temp_set" in props(it) }
        val other=(all-candidates.toSet()).joinToString("\n") {
            it.optString("category")+" · "+props(it).keys.sorted().joinToString()
        }
        fun snapshot(zones:List<HeatingZone>,msg:String="",failed:Boolean=false) =
            Floors(zones.sortedBy { it.name },message=msg,failed=failed,at=System.currentTimeMillis(),other=other)
        fun readAll(rows:List<JSONObject>):List<HeatingZone> {
            val details=windowDetails(s,rows)
            return rows.map { readZone(s,it,details[it.getString("id")]) }
        }
        if (expected==null) return snapshot(readAll(candidates))
        val id=expected.id
        val fresh=candidates.singleOrNull { it.getString("id")==id }?.let { readZone(s,it) }
            ?: throw LightError("Термостат не знайдено. Онови список.")
        if (raw==null || fresh.target!=expected.target || fresh.range!=expected.range ||
            fresh.name!=expected.name || !fresh.allows(raw)) throw LightError("Параметри змінилися. Онови список.")
        val result=call(s,"/v1.1/m/thing/$id/commands",JSONObject().put("commands",fresh.command(raw)),true)
        if (result=="false") throw LightError("Smart Life відхилив зміну температури.")
        var after=candidates
        var confirmed=false
        for (wait in listOf(1100L,2100L)) {
            Thread.sleep(wait)
            after=devices(s).filter { d -> candidates.any { it.getString("id")==d.getString("id") } }
            val actual=after.singleOrNull { it.getString("id")==id }
            if (actual!=null && available(actual)==true && props(actual)["temp_set"]?.toString()==raw.toString()) {
                confirmed=true
                break
            }
        }
        return snapshot(readAll(after),fresh.name+if(confirmed) " · температуру підтверджено" else " · зміну не підтверджено",!confirmed)
    }

    fun list(s:JSONObject):List<Lamp> {
        val devices=devices(s).filter { it.optString("category")=="dj" }.distinctBy { it.getString("id") }
        return devices.chunked(10).flatMap { lamps ->
            val ids=lamps.joinToString(",") { it.getString("id") }
            val details=runCatching {
                JSONArray(call(s,"/v1.0/m/life/ha/devices/detail",JSONObject().put("devIds",ids))).items()
                    .associateBy { it.getString("id") }
            }
            val issue=details.exceptionOrNull()?.let { (it as? LightError)?.hint?:"запит не вдався" }
            lamps.map { resolve(it,details.getOrNull()?.get(it.getString("id")),issue) }
        }.sortedWith(compareByDescending<Lamp>{it.online}.thenBy { it.name })
    }
    fun send(s:JSONObject,lamp:Lamp,commands:JSONArray){
        require((lamp.online || lamp.conflict) && lamp.id.matches(Regex("[a-zA-Z0-9_-]+")))
        val result=call(s,"/v1.1/m/thing/${lamp.id}/commands",JSONObject().put("commands",commands),true)
        if(result=="false") throw LightError("Smart Life відхилив команду.")
    }
}
