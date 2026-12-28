package app.matrixremote.wifi

import app.matrixremote.ir.Button
import app.matrixremote.ir.TvLink
import app.matrixremote.ir.TvType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket

enum class TvError { UNREACHABLE, DENIED, CERTIFICATE, LOST }

class TvException(val error: TvError, cause: Throwable? = null) : IOException(error.name, cause)

sealed interface TvState {
    data object Connecting : TvState

    /** رسالة على شاشة التلفزيون تنتظر "سماح". */
    data object Approve : TvState

    /** التلفزيون يعرض كودًا من 6 خانات. */
    data class EnterCode(val wrong: Boolean) : TvState
    data object Ready : TvState
    data class Failed(val error: TvError) : TvState
}

/** اتصال واحد بتلفزيون. [run] لا يرجع: ينتهي بالإلغاء أو بـ [TvException]. */
interface TvClient {
    val keys: Set<Button>

    /** [paired] يُستدعى كلما تغيّر سر الإقران ليُحفظ. */
    suspend fun run(onState: (TvState) -> Unit, paired: (TvLink) -> Unit): Nothing
    suspend fun press(button: Button)
    fun code(text: String) = Unit

    companion object {
        fun of(link: TvLink, identity: TvIdentity): TvClient = when (link.type) {
            TvType.SAMSUNG -> SamsungTv(link)
            TvType.LG -> LgTv(link)
            TvType.ANDROID -> AndroidTv(link, identity)
        }
    }
}

/** ينفذ [block] ويغلق [close] لو أُلغي، لأن قراءة الشبكة المعلقة لا تتوقف إلا بإغلاقها. */
private suspend fun <T> closing(close: () -> Unit, block: suspend () -> T): T = coroutineScope {
    val closer = launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            awaitCancellation()
        } finally {
            try {
                close()
            } catch (_: IOException) {
                // مغلق من قبل.
            }
        }
    }
    try {
        block()
    } finally {
        closer.cancel()
    }
}

// ---------- WebSocket: Samsung وLG ----------

private const val CONNECT_MS = 5_000L

private class TvSocket(private val link: TvLink) {
    private val trust = PinTrust(link.pin)
    val pin: String get() = trust.seen?.let(::fingerprint).orEmpty()
    private val client = OkHttpClient.Builder()
        .sslSocketFactory(
            javax.net.ssl.SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }.socketFactory, trust,
        )
        // الشهادة لا تحمل عنوان الجهاز. نتأكد أنها نفس الشهادة التي مرت من PinTrust.
        .hostnameVerifier { _, session -> (session.peerCertificates.firstOrNull() as? X509Certificate) == trust.seen }
        .connectTimeout(CONNECT_MS, TimeUnit.MILLISECONDS).readTimeout(0, TimeUnit.MILLISECONDS).pingInterval(20, TimeUnit.SECONDS)
        .followRedirects(false).build()

    fun url(port: Int, path: String, query: Map<String, String> = emptyMap()): HttpUrl =
        HttpUrl.Builder().scheme("https").host(link.host).port(port).encodedPath(path)
            .apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()

    /** [incoming] يحمل الرسائل، ويُغلق بسبب واضح عند الانقطاع. */
    class Open(val socket: WebSocket, val incoming: Channel<JsonObject>) {
        suspend fun next(): JsonObject = incoming.receiveCatching().let { it.getOrNull() ?: throw (it.exceptionOrNull() ?: TvException(TvError.LOST)) }
    }

    suspend fun open(url: HttpUrl): Open {
        val incoming = Channel<JsonObject>(Channel.UNLIMITED)
        val opened = CompletableDeferred<Unit>()
        val ws = client.newWebSocket(
            Request.Builder().url(url).build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) { opened.complete(Unit) }
                override fun onMessage(webSocket: WebSocket, text: String) {
                    try {
                        incoming.trySend(Json.parseToJsonElement(text).jsonObject)
                    } catch (_: SerializationException) {
                        // رسالة لا نفهمها ولا نحتاجها.
                    } catch (_: IllegalArgumentException) {
                    }
                }
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, null)
                    end(TvException(TvError.LOST))
                }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    val pin = generateSequence(t) { it.cause }.any { it is PinMismatch }
                    end(TvException(if (pin) TvError.CERTIFICATE else if (opened.isCompleted) TvError.LOST else TvError.UNREACHABLE, t))
                }
                private fun end(e: TvException) {
                    opened.completeExceptionally(e)
                    incoming.close(e)
                }
            },
        )
        try {
            opened.await()
        } catch (e: Exception) {
            ws.cancel()
            throw e
        }
        return Open(ws, incoming)
    }

    fun shutdown() {
        client.dispatcher.cancelAll()
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }
}

private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
private fun WebSocket.sendOrLost(text: String) { if (!send(text)) throw TvException(TvError.LOST) }

/** Samsung Tizen (من 2016 تقريبًا). الموافقة على شاشة التلفزيون أول مرة، وبعدها token محفوظ. */
class SamsungTv(private val link: TvLink, private val port: Int = 8002) : TvClient {
    private val map = buildMap {
        for ((b, k) in listOf(
            Button.POWER to "POWER", Button.HOME to "HOME", Button.MENU to "MENU", Button.SOURCE to "SOURCE", Button.EPG to "GUIDE", Button.INFO to "INFO",
            Button.UP to "UP", Button.DOWN to "DOWN", Button.LEFT to "LEFT", Button.RIGHT to "RIGHT", Button.OK to "ENTER", Button.BACK to "RETURN", Button.EXIT to "EXIT",
            Button.CH_UP to "CHUP", Button.CH_DOWN to "CHDOWN", Button.VOL_UP to "VOLUP", Button.VOL_DOWN to "VOLDOWN", Button.MUTE to "MUTE",
            Button.RED to "RED", Button.GREEN to "GREEN", Button.YELLOW to "YELLOW", Button.BLUE to "BLUE",
            Button.PLAY to "PLAY", Button.PAUSE to "PAUSE", Button.STOP to "STOP", Button.REWIND to "REWIND", Button.FORWARD to "FF",
        )) put(b, "KEY_$k")
        Button.digits.forEachIndexed { i, b -> put(b, "KEY_$i") }
    }
    override val keys get() = map.keys
    @Volatile private var ws: WebSocket? = null

    override suspend fun run(onState: (TvState) -> Unit, paired: (TvLink) -> Unit): Nothing {
        onState(TvState.Connecting)
        val tls = TvSocket(link)
        closing(tls::shutdown) {
            val name = android.util.Base64.encodeToString("Remote Control".encodeToByteArray(), android.util.Base64.NO_WRAP)
            val query = mapOf("name" to name) + if (link.token.isEmpty()) emptyMap() else mapOf("token" to link.token)
            val c = tls.open(tls.url(port, "/api/v2/channels/samsung.remote.control", query))
            if (link.token.isEmpty()) onState(TvState.Approve)
            while (true) {
                val m = c.next()
                when (m.text("event")) {
                    "ms.channel.connect" -> {
                        paired(link.copy(token = m.obj("data")?.text("token") ?: link.token, pin = tls.pin))
                        ws = c.socket
                        onState(TvState.Ready)
                    }
                    "ms.channel.unauthorized", "ms.channel.timeOut" -> throw TvException(TvError.DENIED)
                }
            }
        }
        @Suppress("UNREACHABLE_CODE")
        throw TvException(TvError.LOST)
    }

    override suspend fun press(button: Button) {
        val key = map[button] ?: return
        ws?.sendOrLost(
            buildJsonObject {
                put("method", "ms.remote.control")
                putJsonObject("params") {
                    put("Cmd", "Click")
                    put("DataOfCmd", key)
                    put("Option", "false")
                    put("TypeOfRemote", "SendRemoteKey")
                }
            }.toString(),
        )
    }
}

/** LG webOS. الأزرار تمر على اتصال ثانٍ يعطي التلفزيون مساره بعد الإقران. */
class LgTv(private val link: TvLink, private val port: Int = 3001) : TvClient {
    private val map = buildMap {
        for ((b, k) in listOf(
            Button.POWER to "POWER", Button.HOME to "HOME", Button.MENU to "MENU", Button.SOURCE to "INPUT_HUB", Button.EPG to "GUIDE", Button.INFO to "INFO",
            Button.UP to "UP", Button.DOWN to "DOWN", Button.LEFT to "LEFT", Button.RIGHT to "RIGHT", Button.OK to "ENTER", Button.BACK to "BACK", Button.EXIT to "EXIT",
            Button.CH_UP to "CHANNELUP", Button.CH_DOWN to "CHANNELDOWN", Button.VOL_UP to "VOLUMEUP", Button.VOL_DOWN to "VOLUMEDOWN", Button.MUTE to "MUTE",
            Button.RED to "RED", Button.GREEN to "GREEN", Button.YELLOW to "YELLOW", Button.BLUE to "BLUE", Button.RECORD to "RECORD",
            Button.PLAY to "PLAY", Button.PAUSE to "PAUSE", Button.STOP to "STOP", Button.REWIND to "REWIND", Button.FORWARD to "FASTFORWARD",
        )) put(b, k)
        Button.digits.forEachIndexed { i, b -> put(b, "$i") }
    }
    override val keys get() = map.keys
    @Volatile private var main: WebSocket? = null
    @Volatile private var input: WebSocket? = null

    override suspend fun run(onState: (TvState) -> Unit, paired: (TvLink) -> Unit): Nothing {
        onState(TvState.Connecting)
        val tls = TvSocket(link)
        closing(tls::shutdown) {
            val c = tls.open(tls.url(port, "/"))
            c.socket.sendOrLost(register())
            while (true) {
                val m = c.next()
                val payload = m.obj("payload")
                when {
                    m.text("type") == "error" && m.text("id") == REGISTER -> throw TvException(TvError.DENIED)
                    m.text("type") == "registered" -> {
                        paired(link.copy(token = payload?.text("client-key") ?: link.token, pin = tls.pin))
                        c.socket.sendOrLost(request(INPUT, "com.webos.service.networkinput/getPointerInputSocket"))
                    }
                    m.text("id") == INPUT -> {
                        // المسار فقط من رد التلفزيون. العنوان والمنفذ يبقيان على نفس الجهاز.
                        val path = payload?.text("socketPath")?.substringAfter("://")?.substringAfter('/', "") ?: throw TvException(TvError.DENIED)
                        input = tls.open(tls.url(port, "/$path")).socket
                        main = c.socket
                        onState(TvState.Ready)
                    }
                    payload?.text("pairingType") == "PROMPT" -> onState(TvState.Approve)
                }
            }
        }
        @Suppress("UNREACHABLE_CODE")
        throw TvException(TvError.LOST)
    }

    override suspend fun press(button: Button) {
        if (button == Button.POWER) main?.sendOrLost(request("off", "system/turnOff"))
        else map[button]?.let { input?.sendOrLost("type:button\nname:$it\n\n") }
    }

    private fun request(id: String, uri: String) = buildJsonObject {
        put("type", "request")
        put("id", id)
        put("uri", "ssap://$uri")
    }.toString()

    private fun register() = buildJsonObject {
        put("type", "register")
        put("id", REGISTER)
        putJsonObject("payload") {
            put("forcePairing", false)
            put("pairingType", "PROMPT")
            if (link.token.isNotEmpty()) put("client-key", link.token)
            putJsonObject("manifest") {
                put("manifestVersion", 1)
                put("appVersion", "1.0")
                putJsonArray("permissions") {
                    for (p in listOf("CONTROL_AUDIO", "CONTROL_POWER", "CONTROL_INPUT_JOYSTICK", "CONTROL_INPUT_MEDIA_PLAYBACK", "CONTROL_INPUT_TV", "CONTROL_MOUSE_AND_KEYBOARD")) add(p)
                }
            }
        }
    }.toString()

    private companion object {
        const val REGISTER = "register_0"
        const val INPUT = "input_0"
    }
}

// ---------- Android TV / Google TV ----------

/** أقل قدر من protobuf يحتاجه البروتوكول: varint وحقول بطول. */
internal class Proto {
    private val out = ByteArrayOutputStream()

    fun int(field: Int, v: Int): Proto {
        varint(field shl 3)
        varint(v)
        return this
    }

    fun bytes(field: Int, v: ByteArray): Proto {
        varint(field shl 3 or 2)
        varint(v.size)
        out.write(v)
        return this
    }

    fun text(field: Int, v: String) = bytes(field, v.encodeToByteArray())
    fun msg(field: Int, v: Proto) = bytes(field, v.toByteArray())
    fun toByteArray(): ByteArray = out.toByteArray()

    fun framed(): ByteArray {
        val body = toByteArray()
        val head = Proto().apply { varint(body.size) }
        return head.toByteArray() + body
    }

    private fun varint(value: Int) {
        var v = value
        while (v and 0x7F.inv() != 0) {
            out.write(v and 0x7F or 0x80)
            v = v ushr 7
        }
        out.write(v)
    }

    companion object {
        private const val MAX = 1 shl 20

        private fun InputStream.varint(): Long {
            var r = 0L
            for (shift in 0 until 64 step 7) {
                val b = read()
                if (b < 0) throw EOFException()
                r = r or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return r
            }
            throw IOException("bad varint")
        }

        private fun InputStream.exactly(n: Long): ByteArray {
            if (n !in 0..MAX) throw IOException("bad length")
            val b = ByteArray(n.toInt())
            var at = 0
            while (at < b.size) {
                val r = read(b, at, b.size - at)
                if (r < 0) throw EOFException()
                at += r
            }
            return b
        }

        fun readFrame(i: InputStream): Map<Int, Any> = parse(i.exactly(i.varint()))

        /** آخر قيمة لكل حقل: Long أو ByteArray. */
        fun parse(data: ByteArray): Map<Int, Any> {
            val i = data.inputStream()
            val r = mutableMapOf<Int, Any>()
            while (i.available() > 0) {
                val tag = i.varint().toInt()
                val value: Any = when (tag and 7) {
                    0 -> i.varint()
                    1 -> i.exactly(8)
                    2 -> i.exactly(i.varint())
                    5 -> i.exactly(4)
                    else -> throw IOException("bad wire type")
                }
                r[tag ushr 3] = value
            }
            return r
        }
    }
}

private fun Map<Int, Any>.int(field: Int) = (this[field] as? Long)?.toInt()
private fun Map<Int, Any>.sub(field: Int) = (this[field] as? ByteArray)?.let(Proto::parse)

/** Android TV وGoogle TV: كود من التلفزيون مرة، وبعدها شهادة هذا الموبايل تكفي. */
class AndroidTv(
    private val link: TvLink, private val identity: TvIdentity, private val port: Int = 6466, private val pairPort: Int = 6467,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : TvClient {
    private val map = mapOf(
        Button.POWER to 26, Button.HOME to 3, Button.BACK to 4, Button.MENU to 82, Button.SOURCE to 178, Button.EPG to 172, Button.INFO to 165,
        Button.UP to 19, Button.DOWN to 20, Button.LEFT to 21, Button.RIGHT to 22, Button.OK to 23,
        Button.VOL_UP to 24, Button.VOL_DOWN to 25, Button.MUTE to 164, Button.CH_UP to 166, Button.CH_DOWN to 167,
        Button.PLAY to 126, Button.PAUSE to 127, Button.STOP to 86, Button.REWIND to 89, Button.FORWARD to 90, Button.RECORD to 130,
        Button.RED to 183, Button.GREEN to 184, Button.YELLOW to 185, Button.BLUE to 186,
    ) + Button.digits.mapIndexed { i, b -> b to 7 + i }
    override val keys get() = map.keys

    private val codes = Channel<String>(Channel.CONFLATED)
    @Volatile private var socket: SSLSocket? = null
    private val writing = Any()

    override fun code(text: String) { codes.trySend(text) }

    override suspend fun run(onState: (TvState) -> Unit, paired: (TvLink) -> Unit): Nothing {
        onState(TvState.Connecting)
        if (link.token == PAIRED) {
            try {
                control(link.pin, onState, paired)
            } catch (e: TvException) {
                // رفض الشهادة يعني أن التلفزيون نسي الموبايل، فنعيد الإقران.
                if (e.error != TvError.DENIED) throw e
            }
        }
        pair(onState)
        onState(TvState.Connecting)
        control("", onState, paired)
    }

    private suspend fun <T> connected(port: Int, pin: String, block: suspend (SSLSocket, X509Certificate) -> T): T = withContext(io) {
        val trust = PinTrust(pin)
        val plain = Socket()
        closing(plain::close) {
            try {
                plain.connect(InetSocketAddress(link.host, port), CONNECT_MS.toInt())
            } catch (e: IOException) {
                throw TvException(TvError.UNREACHABLE, e)
            }
            plain.tcpNoDelay = true
            plain.soTimeout = 15_000
            val s = identity.sslContext(trust).socketFactory.createSocket(plain, link.host, port, true) as SSLSocket
            try {
                s.startHandshake()
                block(s, trust.seen ?: throw TvException(TvError.CERTIFICATE))
            } catch (e: TvException) {
                throw e
            } catch (e: SSLException) {
                val pinned = generateSequence<Throwable>(e) { it.cause }.any { it is PinMismatch }
                throw TvException(if (pinned) TvError.CERTIFICATE else TvError.DENIED, e)
            } catch (e: IOException) {
                throw TvException(TvError.LOST, e)
            } finally {
                plain.close()
            }
        }
    }

    private suspend fun pair(onState: (TvState) -> Unit) = connected(pairPort, "") { s, server ->
        val input = s.inputStream
        fun send(m: Proto) = write(s, m)
        fun message() = Proto().int(1, 2).int(2, OK)
        fun receive(): Map<Int, Any> = Proto.readFrame(input).also { if (it.int(2) != OK) throw TvException(TvError.DENIED) }
        val hex = Proto().int(1, HEXADECIMAL).int(2, CODE_LENGTH)

        send(message().msg(10, Proto().text(1, "atvremote").text(2, "Remote Control")))
        receive()
        send(message().msg(20, Proto().msg(1, hex).int(3, ROLE_INPUT)))
        receive()
        send(message().msg(30, Proto().msg(1, hex).int(2, ROLE_INPUT)))
        receive()
        var secret: ByteArray? = null
        var wrong = false
        while (secret == null) {
            onState(TvState.EnterCode(wrong))
            secret = secret(codes.receive(), identity.certificate(), server)
            wrong = true
        }
        send(message().msg(40, Proto().bytes(1, secret)))
        receive()
    }

    private suspend fun control(pin: String, onState: (TvState) -> Unit, paired: (TvLink) -> Unit): Nothing {
        connected(port, pin) { s, server ->
            val input = s.inputStream
            var features = FEATURES
            var ready = false
            while (true) {
                val m = Proto.readFrame(input)
                m.sub(1)?.let { c ->
                    features = features and (c.int(1) ?: FEATURES)
                    write(s, Proto().msg(1, Proto().int(1, features).msg(2, Proto().int(3, 1).text(4, "1").text(5, "atvremote").text(6, "1.0.0"))))
                }
                if (2 in m) write(s, Proto().msg(2, Proto().int(1, features)))
                m.sub(8)?.let { write(s, Proto().msg(9, Proto().int(1, it.int(1) ?: 0))) }
                if (40 in m && !ready) {
                    ready = true
                    socket = s
                    // التلفزيون يرسل نبضة كل عدة ثوانٍ، فالصمت الطويل انقطاع.
                    s.soTimeout = 30_000
                    paired(link.copy(token = PAIRED, pin = fingerprint(server)))
                    onState(TvState.Ready)
                }
            }
        }
        throw TvException(TvError.LOST)
    }

    override suspend fun press(button: Button) {
        val key = map[button] ?: return
        val s = socket ?: return
        withContext(io) {
            try {
                write(s, Proto().msg(10, Proto().int(1, key).int(2, SHORT)))
            } catch (e: IOException) {
                throw TvException(TvError.LOST, e)
            }
        }
    }

    private fun write(s: SSLSocket, m: Proto) = synchronized(writing) {
        s.outputStream.write(m.framed())
        s.outputStream.flush()
    }

    companion object {
        private const val PAIRED = "paired"
        private const val OK = 200
        private const val HEXADECIMAL = 3
        private const val CODE_LENGTH = 6
        private const val ROLE_INPUT = 1
        private const val SHORT = 3

        /** PING وKEY وPOWER وVOLUME فقط. */
        private const val FEATURES = 1 or 2 or 32 or 64

        /** null لو الكود غلط: أول بايت منه هو أول بايت من البصمة، فنكشفه قبل الإرسال. */
        internal fun secret(code: String, client: X509Certificate, server: X509Certificate): ByteArray? {
            if (code.length != CODE_LENGTH || code.any { it.digitToIntOrNull(16) == null }) return null
            val bytes = code.chunked(2).map { it.toInt(16).toByte() }
            val hash = MessageDigest.getInstance("SHA-256")
            for (c in listOf(client, server)) {
                val k = c.publicKey as? RSAPublicKey ?: return null
                for (n in listOf(k.modulus, k.publicExponent)) hash.update(n.toByteArray().let { if (it[0] == 0.toByte()) it.copyOfRange(1, it.size) else it })
            }
            hash.update(bytes[1])
            hash.update(bytes[2])
            return hash.digest().takeIf { it[0] == bytes[0] }
        }
    }
}
