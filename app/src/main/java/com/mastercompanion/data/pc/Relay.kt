package com.mastercompanion.data.pc

import com.mastercompanion.data.Prefs
import com.mastercompanion.data.Settings
import com.mastercompanion.data.await
import com.mastercompanion.di.AppJson
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Wakes the PC from any network.
 *
 * A wake packet only works inside the home network, so something at home has to send it: the docked
 * phone or `pc/relay/wake_relay.py`. Both keep an outgoing connection to an ntfy server, which
 * passes messages along. No port forwarding, account or shared Wi-Fi is needed.
 *
 * The server is not trusted. Every message is signed with the pairing key, expires after two
 * minutes and is accepted once. Nothing about the PC (name, MAC, address) is ever sent.
 */
@Serializable
data class RelayMessage(
    /** wake, sent, then one of online, unverified, timeout or error. */
    val type: String,
    val id: String,
    val ts: Long,
    /** Milliseconds the PC took to come up. */
    val ms: Long? = null,
)

object RelayCodec {
    const val MAX_AGE_SECONDS = 120L

    fun topic(key: String) = "mc-" + sha256("topic:$key").take(40)

    fun encode(message: RelayMessage, key: String): String {
        val payload = Base64.getUrlEncoder().withoutPadding().encodeToString(AppJson.encodeToString(message).toByteArray())
        return "$payload.${sign(payload, key)}"
    }

    /** Null unless the signature is right and the message is recent. */
    fun decode(text: String, key: String, nowSeconds: Long): RelayMessage? {
        val payload = text.substringBefore('.', "")
        val signature = text.substringAfter('.', "")
        if (payload.isEmpty() || !MessageDigest.isEqual(signature.toByteArray(), sign(payload, key).toByteArray())) return null
        val message = runCatching {
            AppJson.decodeFromString<RelayMessage>(String(Base64.getUrlDecoder().decode(payload)))
        }.getOrNull() ?: return null
        return message.takeIf { kotlin.math.abs(nowSeconds - it.ts) <= MAX_AGE_SECONDS }
    }

    private fun sign(payload: String, key: String): String = Mac.getInstance("HmacSHA256")
        .apply { init(SecretKeySpec(key.toByteArray(), "HmacSHA256")) }.doFinal(payload.toByteArray()).hex()

    private fun sha256(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).hex()
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
}

/** The text inside the pairing QR code. */
data class Pairing(val server: String, val key: String) {
    override fun toString() = "mcwake1|$server|$key"

    companion object {
        fun create(server: String = Settings.DEFAULT_RELAY) = Pairing(server, Prefs.randomToken(24))
        fun parse(text: String): Pairing? {
            val parts = text.trim().split("|")
            if (parts.size != 3 || parts[0] != "mcwake1" || !parts[2].matches(Regex("[0-9a-f]{48}"))) return null
            val url = parts[1].toHttpUrlOrNull() ?: return null
            return Pairing(url.toString().trimEnd('/'), parts[2])
        }
    }
}

@Serializable
private data class NtfyEvent(val event: String = "", val message: String = "")

@Singleton
class RelayClient @Inject constructor(http: OkHttpClient) {
    private val sender = http
    // ntfy sends a keepalive every 45 seconds, so silence for longer means the connection died.
    private val listener = http.newBuilder().readTimeout(100, TimeUnit.SECONDS).build()

    /** Throws [IOException] if the message could not be handed to the server. */
    suspend fun publish(pairing: Pairing, type: String, id: String = UUID.randomUUID().toString(), ms: Long? = null): String {
        val message = RelayMessage(type, id, System.currentTimeMillis() / 1000, ms)
        val request = Request.Builder().url("${pairing.server}/${RelayCodec.topic(pairing.key)}")
            .post(RelayCodec.encode(message, pairing.key).toRequestBody()).build()
        sender.newCall(request).await().use {
            if (!it.isSuccessful) throw IOException("The relay server answered ${it.code}")
        }
        return id
    }

    /** Emits verified messages until the connection drops, then throws [IOException]. */
    fun listen(pairing: Pairing, since: String, onConnected: () -> Unit = {}): Flow<RelayMessage> = flow {
        val request = Request.Builder().url("${pairing.server}/${RelayCodec.topic(pairing.key)}/json?since=$since").build()
        val call = listener.newCall(request)
        val onCancel = currentCoroutineContext().job.invokeOnCompletion { call.cancel() }
        try {
            call.await().use { response ->
                if (!response.isSuccessful) throw IOException("The relay server answered ${response.code}")
                val source = response.body!!.source()
                while (true) {
                    val event = runCatching { AppJson.decodeFromString<NtfyEvent>(source.readUtf8LineStrict(16_384)) }
                        .getOrElse { if (it is IOException) throw it else null } ?: continue
                    if (event.event == "open") onConnected()
                    if (event.event != "message") continue
                    RelayCodec.decode(event.message, pairing.key, System.currentTimeMillis() / 1000)?.let { emit(it) }
                }
            }
        } finally {
            onCancel.dispose()
        }
    }.flowOn(Dispatchers.IO)
}
