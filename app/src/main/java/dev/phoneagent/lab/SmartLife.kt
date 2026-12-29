package dev.phoneagent.lab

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
    private const val client = "HA_3y9q4ak7g4ephrvke"
    private const val login = "https://apigw.iotbing.com/v1.0/m/life/home-assistant/qrcode/tokens"
    private fun escape(v:String)=URLEncoder.encode(v,"UTF-8")
    private fun http(url:String,post:Boolean,headers:Map<String,String> = emptyMap(),body:String?=null):JSONObject {
        val uri=URI(url)
        require(uri.scheme=="https" && uri.userInfo==null &&
            listOf(".tuyaeu.com",".tuyaus.com",".tuyacn.com",".tuyain.com",".tuya.com",".iotbing.com",".tuyaeu.eu",".tuyaz.com",".tuyaus.us").any { uri.host.endsWith(it) })
        val c=uri.toURL().openConnection() as HttpsURLConnection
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
            if(!data.optBoolean("success")) throw LightError("Smart Life · код ${data.optInt("code")}. Перевір авторизацію.")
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
        val nonce=ByteArray(12).also(rng::nextBytes)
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
        return if(result.isNull("result") || result.optString("result").isEmpty()) "" else decode(key,result.getString("result"))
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
    fun list(s:JSONObject):List<Lamp> {
        val homes=JSONArray(call(s,"/v1.0/m/life/users/homes")).items()
        return homes.flatMap { home ->
            JSONArray(call(s,"/v1.0/m/life/ha/home/devices",JSONObject().put("homeId",home.getString("ownerId")))).items()
        }.filter { it.optString("category")=="dj" }.mapNotNull { d ->
            val props=d.optJSONArray("status")?.items()?.associate { it.getString("code") to it.opt("value") }.orEmpty()
            if("switch_led" !in props && d.optBoolean("online")) return@mapNotNull null
            Lamp(d.getString("id"),d.getString("name").trim(),d.optBoolean("online"),props["switch_led"]==true,
                (props["bright_value_v2"] as? Number)?.toInt(),(props["temp_value_v2"] as? Number)?.toInt(),
                props["work_mode"] as? String,props.containsKey("colour_data_v2"))
        }.distinctBy { it.id }.sortedWith(compareByDescending<Lamp>{it.online}.thenBy { it.name })
    }
    fun send(s:JSONObject,lamp:Lamp,commands:JSONArray){
        require(lamp.online && lamp.id.matches(Regex("[a-zA-Z0-9_-]+")))
        val result=call(s,"/v1.1/m/thing/${lamp.id}/commands",JSONObject().put("commands",commands),true)
        if(result=="false") throw LightError("Smart Life відхилив команду.")
    }
}
