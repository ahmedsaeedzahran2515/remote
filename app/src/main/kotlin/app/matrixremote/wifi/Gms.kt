package app.matrixremote.wifi

import app.matrixremote.ir.Button
import app.matrixremote.ir.WifiSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

data class GmsInfo(val model: String, val platform: Int, val full: Boolean, val json: Boolean)

/** ترميز رسائل G-MScreen. مكتوب من وصف البروتوكول، وليس منسوخًا من أي تطبيق. */
object GmsProtocol {
    const val INFO_SIZE = 108
    private const val MAGIC = "39WwijOog54a"
    private const val XOR = 0x5B
    private const val LOGIN = 998
    private const val KEEP_ALIVE = 26

    /** المنصة 30 لها أرقام أزرار مختلفة. ما ليس هنا غير معروف لها ولا نخمنه. */
    private val platform30 = mapOf(
        Button.POWER to 44, Button.MENU to 20, Button.BACK to 48, Button.EXIT to 21, Button.OK to 27,
        Button.UP to 24, Button.DOWN to 25, Button.LEFT to 22, Button.RIGHT to 23,
        Button.VOL_UP to 56, Button.VOL_DOWN to 57, Button.CH_UP to 90, Button.CH_DOWN to 89,
        Button.MUTE to 12, Button.EPG to 29,
    )

    fun keys(spec: WifiSpec, platform: Int): Map<Button, Int> =
        if (platform == 30) platform30
        else spec.keys.mapNotNull { (k, v) -> Button.fromKey(k)?.let { it to v } }.toMap()

    fun frame(payload: String): ByteArray {
        val body = payload.encodeToByteArray()
        return "Start%07dEnd".format(java.util.Locale.ROOT, body.size).encodeToByteArray() + body
    }

    /** عكس ترتيب البايتات مع XOR. العملية عكس نفسها. */
    fun scramble(data: ByteArray): ByteArray = ByteArray(data.size) { (data[data.size - 1 - it].toInt() xor XOR).toByte() }

    /** null لو الرسالة ليست من ريسيفر G-MScreen. */
    fun parseInfo(packet: ByteArray): GmsInfo? {
        if (packet.size != INFO_SIZE) return null
        val b = scramble(packet)
        if (b.decodeToString(0, MAGIC.length) != MAGIC) return null
        val name = b.copyOfRange(20, 52).takeWhile { it != 0.toByte() }.toByteArray().decodeToString().trim()
        val flags = b[84].toInt()
        return GmsInfo(name, b[72].toInt() and 0xFF, full = flags and 0x01 != 0, json = flags and 0x40 != 0)
    }

    private fun xml(request: Int, inner: String = "") =
        "<?xml version='1.0' encoding='UTF-8' standalone='yes' ?><Command request=\"$request\">$inner</Command>"

    fun login(id: String) = xml(LOGIN, "<data>Android</data><uuid>$id</uuid>")

    fun keepAlive(json: Boolean) = if (json) "{\"request\":\"$KEEP_ALIVE\"}" else xml(KEEP_ALIVE)

    fun key(request: Int, key: Int, json: Boolean) =
        if (json) "{\"request\":\"$request\",\"array\":[{\"KeyValue\":\"$key\"}]}"
        else xml(request, "<KeyValue>$key</KeyValue>")
}

enum class GmsError { UNREACHABLE, NOT_GMS, FULL, LOST }

class GmsException(val error: GmsError, cause: Throwable? = null) : IOException(error.name, cause)

private fun Socket.closeQuietly() {
    try {
        close()
    } catch (_: IOException) {
        // الـ socket انتهى على أي حال.
    }
}

/** اتصال واحد. ينتهي [run] عند الانقطاع أو الإلغاء. */
class GmsClient(private val spec: WifiSpec, private val io: CoroutineDispatcher = Dispatchers.IO) {
    private val writeLock = Mutex()
    @Volatile private var socket: Socket? = null
    @Volatile private var info: GmsInfo? = null

    suspend fun run(host: String, port: Int = spec.controlTcp, onConnected: (GmsInfo) -> Unit): Nothing = coroutineScope {
        val s = Socket()
        // إغلاق الـ socket هو الطريقة الوحيدة لإيقاف قراءة معلقة عند الإلغاء.
        val cancelled = AtomicBoolean()
        // UNDISPATCHED: لو وصل الإلغاء قبل أن يبدأ، لن يُغلق الـ socket أبدًا.
        val closer = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                cancelled.set(true)
                s.closeQuietly()
            }
        }
        try {
            withContext(io) {
                try {
                    s.connect(InetSocketAddress(host, port), CONNECT_MS)
                } catch (e: IOException) {
                    throw GmsException(GmsError.UNREACHABLE, e)
                }
                s.tcpNoDelay = true
                s.soTimeout = CONNECT_MS
                val input = DataInputStream(s.getInputStream())
                val packet = ByteArray(GmsProtocol.INFO_SIZE)
                try {
                    s.getOutputStream().write(GmsProtocol.frame(GmsProtocol.login(UUID.randomUUID().toString())))
                    input.readFully(packet)
                } catch (e: IOException) {
                    throw GmsException(GmsError.NOT_GMS, e)
                }
                val i = GmsProtocol.parseInfo(packet) ?: throw GmsException(GmsError.NOT_GMS)
                if (i.full) throw GmsException(GmsError.FULL)
                info = i
                socket = s
                onConnected(i)
                s.soTimeout = 0
                val heartbeat = this@coroutineScope.launch(io) {
                    while (isActive) {
                        delay(KEEP_ALIVE_MS)
                        runCatching { write(GmsProtocol.keepAlive(i.json)) }.onFailure { s.close() }
                    }
                }
                try {
                    // الردود لا نحتاجها، لكن قراءتها تكشف الانقطاع وتمنع امتلاء المخزن.
                    val sink = ByteArray(4096)
                    do {
                        val n = input.read(sink)
                    } while (n >= 0)
                } catch (e: IOException) {
                    throw GmsException(GmsError.LOST, e)
                } finally {
                    heartbeat.cancel()
                }
                throw GmsException(GmsError.LOST)
            }
        } catch (e: IOException) {
            // الإلغاء يغلق الـ socket، وقد يظهر ذلك كخطأ (ومنه GmsException) قبل أن يصل الإلغاء لكود الاتصال.
            throw if (cancelled.get()) CancellationException("closed by user") else e
        } finally {
            socket = null
            info = null
            s.closeQuietly()
            closer.cancel()
        }
    }

    private suspend fun write(payload: String) = writeLock.withLock {
        val s = socket ?: throw GmsException(GmsError.LOST)
        withContext(io) {
            s.getOutputStream().apply {
                write(GmsProtocol.frame(payload))
                flush()
            }
        }
    }

    suspend fun press(button: Button) {
        val i = info ?: throw GmsException(GmsError.LOST)
        val key = GmsProtocol.keys(spec, i.platform)[button] ?: return
        try {
            write(GmsProtocol.key(spec.keyRequest, key, i.json))
        } catch (e: GmsException) {
            throw e
        } catch (e: IOException) {
            throw GmsException(GmsError.LOST, e)
        }
    }

    companion object {
        private const val CONNECT_MS = 5000
        private const val KEEP_ALIVE_MS = 20_000L

        /** يستمع لإعلانات الريسيفرات على الشبكة المحلية لمدة محددة. */
        suspend fun discover(port: Int, durationMs: Long, onFound: (String, GmsInfo) -> Unit) = withContext(Dispatchers.IO) {
            DatagramSocket(null).use { s ->
                s.reuseAddress = true
                s.broadcast = true
                s.bind(InetSocketAddress(port))
                s.soTimeout = 500
                val end = System.nanoTime() + durationMs * 1_000_000
                val buffer = ByteArray(2048)
                while (isActive && System.nanoTime() < end) {
                    val p = DatagramPacket(buffer, buffer.size)
                    try {
                        s.receive(p)
                    } catch (_: SocketTimeoutException) {
                        continue
                    }
                    GmsProtocol.parseInfo(buffer.copyOf(p.length))?.let { onFound(p.address.hostAddress.orEmpty(), it) }
                }
            }
        }
    }
}
