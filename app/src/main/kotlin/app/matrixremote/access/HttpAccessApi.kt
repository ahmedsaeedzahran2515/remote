package app.matrixremote.access

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class HttpAccessApi(private val base: String) : AccessApi {
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun session(device: String, version: Int) = call("session", device, version, null)
    override suspend fun purchase(device: String, version: Int, token: String) = call("purchase", device, version, token)

    override suspend fun feedback(kind: String, brand: String, remote: String, worked: Boolean) {
        val body = buildJsonObject {
            put("kind", kind)
            put("brand", brand)
            put("remote", remote)
            put("worked", worked)
        }
        withContext(Dispatchers.IO) { runCatching { post("feedback", body) { responseCode } } }
    }

    private suspend fun call(path: String, device: String, version: Int, token: String?): ApiResult = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("device", device)
            put("version", version)
            if (token != null) put("token", token)
        }
        try {
            post(path, body) {
                when (responseCode) {
                    200 -> ApiResult.Ok(json.decodeFromString(inputStream.use { it.readBytes().decodeToString() }))
                    400 -> if (token != null) ApiResult.InvalidPurchase else ApiResult.Unreachable
                    else -> ApiResult.Unreachable
                }
            }
        } catch (_: IOException) {
            ApiResult.Unreachable
        } catch (_: SerializationException) {
            // شبكة فندق أو كافيه ترد بصفحة دخول بدل السيرفر.
            ApiResult.Unreachable
        }
    }

    private fun <T> post(path: String, body: JsonObject, read: HttpURLConnection.() -> T): T {
        val c = URL("$base/v1/$path").openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 10_000
            c.readTimeout = 20_000
            c.instanceFollowRedirects = false
            c.doOutput = true
            c.setRequestProperty("content-type", "application/json")
            c.outputStream.use { it.write(body.toString().encodeToByteArray()) }
            return c.read()
        } finally {
            c.disconnect()
        }
    }
}

/** بصمة باتجاه واحد. ANDROID_ID خاص بالتطبيق والموبايل، ويبقى بعد إعادة التثبيت، فالتجربة مرة واحدة. */
@SuppressLint("HardwareIds")
fun deviceId(context: Context): String {
    val id = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID).orEmpty()
    return MessageDigest.getInstance("SHA-256").digest("remote-control:$id".encodeToByteArray()).joinToString("") { "%02x".format(it) }
}
