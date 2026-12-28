package dev.phoneagent.lab

import org.eclipse.paho.client.mqttv3.*
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.nio.ByteBuffer
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.zip.CRC32
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

// Roborock V1 cloud framing, interoperable with python-roborock 7.41.
internal object RockFrame {
    private fun cipher(time: Int, key: String, mode: Int): Cipher {
        val h = Integer.toHexString(time).padStart(8,'0')
        val stamp = listOf(5,6,3,7,1,2,0,4).map { h[it] }.joinToString("")
        val token = md5raw(stamp + key + "TXdfu\$jyZ#TZHsg4")
        return Cipher.getInstance("AES/ECB/PKCS5Padding").apply { init(mode,SecretKeySpec(token,"AES")) }
    }
    fun encode(time: Int, key: String, payload: String): ByteArray {
        val bytes = cipher(time,key,Cipher.ENCRYPT_MODE).doFinal(payload.toByteArray())
        val b = ByteBuffer.allocate(23+bytes.size)
        b.put("1.0".toByteArray()).putInt(rng.nextInt()).putInt(rng.nextInt()).putInt(time)
            .putShort(101.toShort()).putShort(bytes.size.toShort()).put(bytes)
        b.putInt(CRC32().apply { update(b.array(),0,b.position()) }.value.toInt())
        return b.array()
    }
    fun decode(bytes: ByteArray,key: String): String {
        val b = ByteBuffer.wrap(bytes)
        require(bytes.size >= 23 && b.getShort(15).toInt()==102 && (b.getShort(17).toInt() and 65535)==bytes.size-23)
        require(CRC32().apply { update(bytes,0,bytes.size-4) }.value.toInt()==b.getInt(bytes.size-4))
        return String(cipher(b.getInt(11),key,Cipher.DECRYPT_MODE).doFinal(bytes,19,bytes.size-23),Charsets.UTF_8)
    }
}

internal class RockWire(private val config: JSONObject) {
    private val k = config.getString("k")
    private val uid = config.getString("u")
    private val login = md5raw("$uid:$k").hex().substring(2,10)
    private val route = "$uid/$login/"+config.getString("duid")
    private val key = config.getString("key")
    private val replies = ArrayBlockingQueue<JSONObject>(32)
    private val uri = URI(config.getString("mqtt"))
    private val client = MqttClient("ssl://${host(uri)}:${uri.port}", "pa"+ByteArray(8).also(rng::nextBytes).hex(), MemoryPersistence())
    fun <T> connected(block: RockWire.()->T): T {
        try {
            require(uri.scheme=="ssl" && uri.port in 1..65535)
            client.setTimeToWait(14000)
            client.connect(MqttConnectOptions().apply {
                userName = login
                password = md5raw(config.getString("s")+":"+k).hex().substring(16).toCharArray()
                connectionTimeout = 9
                setHttpsHostnameVerificationEnabled(true)
                mqttVersion = MqttConnectOptions.MQTT_VERSION_3_1_1
            })
            client.subscribe("rr/m/o/$route",0,IMqttMessageListener { _,message ->
                runCatching {
                    val dps = JSONObject(RockFrame.decode(message.payload,key)).getJSONObject("dps")
                    replies.offer(JSONObject(dps.getString("102")))
                }
            })
            return block()
        } finally {
            runCatching { client.disconnectForcibly(0,500) }
            runCatching { client.close(true) }
        }
    }
    fun rpc(method: String, params: JSONArray = JSONArray()): Any {
        val id = rng.nextInt(22000)+10000
        val time = (System.currentTimeMillis()/1000).toInt()
        val security = JSONObject().put("endpoint",md5raw(k).copyOfRange(8,14).b64())
            .put("nonce",ByteArray(16).also(rng::nextBytes).hex())
        val command = JSONObject().put("id",id).put("method",method).put("params",params).put("security",security)
        val body = JSONObject().put("dps",JSONObject().put("101",command.toString())).put("t",time)
        client.publish("rr/m/i/$route",RockFrame.encode(time,key,body.toString()),0,false)
        val deadline = System.nanoTime()+TimeUnit.SECONDS.toNanos(9)
        while (true) {
            val response = replies.poll(deadline-System.nanoTime(),TimeUnit.NANOSECONDS)
                ?: throw RockIssue("Немає відповіді. Перевір стан перед повтором.")
            if (response.optInt("id")!=id) continue
            if (!response.isNull("error")) throw RockIssue("Робот відхилив команду.")
            val result = response.get("result")
            if (method.startsWith("get_")) return result
            if (result=="ok" || (result as? JSONArray)?.optString(0)=="ok") return result
            throw RockIssue("Команду не підтверджено. Онови стан.")
        }
    }
}
