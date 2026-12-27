package app.matrixremote

import app.matrixremote.ir.Button
import app.matrixremote.ir.MatrixFile
import app.matrixremote.wifi.GmsClient
import app.matrixremote.wifi.GmsError
import app.matrixremote.wifi.GmsException
import app.matrixremote.wifi.GmsInfo
import app.matrixremote.wifi.GmsProtocol
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GmsTest {
    private val spec = MatrixFile.parse(File("src/main/assets/matrix_ir_codes.json").readText()).wifi

    private fun packet(model: String = "TEST", platform: Int = 0, flags: Int = 0): ByteArray {
        val b = ByteArray(GmsProtocol.INFO_SIZE)
        "39WwijOog54a".encodeToByteArray().copyInto(b)
        model.encodeToByteArray().copyInto(b, 20)
        b[72] = platform.toByte()
        b[84] = flags.toByte()
        return GmsProtocol.scramble(b)
    }

    private fun readFrame(input: DataInputStream): String {
        val head = ByteArray(15).also(input::readFully).decodeToString()
        assertTrue(head.startsWith("Start") && head.endsWith("End"), head)
        return ByteArray(head.substring(5, 12).toInt()).also(input::readFully).decodeToString()
    }

    private fun server(block: (Socket) -> Unit): ServerSocket {
        val s = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        thread(isDaemon = true) {
            try {
                s.accept().use(block)
            } catch (_: IOException) {
                // العميل أغلق الاتصال.
            }
        }
        return s
    }

    private suspend fun error(port: Int) = assertFailsWith<GmsException> {
        withTimeout(8_000) { GmsClient(spec).run("127.0.0.1", port) { } }
    }.error

    @Test fun framesAndInfo() {
        assertEquals("Start0000003Endabc", GmsProtocol.frame("abc").decodeToString())
        assertEquals("Start0000002End" + "ع", GmsProtocol.frame("ع").decodeToString())
        assertEquals(GmsInfo("TEST", 30, full = true, json = true), GmsProtocol.parseInfo(packet(platform = 30, flags = 0x41)))
        assertNull(GmsProtocol.parseInfo(ByteArray(GmsProtocol.INFO_SIZE)))
        assertNull(GmsProtocol.parseInfo(ByteArray(10)))
        assertEquals(42, GmsProtocol.keys(spec, 0)[Button.POWER])
        assertEquals(44, GmsProtocol.keys(spec, 30)[Button.POWER])
        assertNull(GmsProtocol.keys(spec, 30)[Button.N1])
    }

    @Test fun pressReachesTheReceiver() = runBlocking {
        for (json in listOf(false, true)) {
            val got = CompletableDeferred<String>()
            val server = server { s ->
                val input = DataInputStream(s.getInputStream())
                assertTrue("request=\"998\"" in readFrame(input))
                s.getOutputStream().write(packet(flags = if (json) 0x40 else 0))
                got.complete(readFrame(input))
                input.read()
            }
            val client = GmsClient(spec)
            val connected = CompletableDeferred<GmsInfo>()
            val job = async(Dispatchers.Default) { client.run("127.0.0.1", server.localPort) { connected.complete(it) } }
            assertEquals("TEST", withTimeout(5_000) { connected.await() }.model)
            client.press(Button.MENU)
            val text = withTimeout(5_000) { got.await() }
            assertEquals(GmsProtocol.key(1040, 6, json), text)
            withTimeout(5_000) { job.cancelAndJoin() }
        }
    }

    /** المستخدم قفل الاتصال بنفسه: لا يجوز أن يظهر كانقطاع. السباق نادر، فنكرره. */
    @Test fun cancellingIsNeverReportedAsAFailure() = runBlocking {
        repeat(400) {
            val server = server { s ->
                readFrame(DataInputStream(s.getInputStream()))
                s.getOutputStream().write(packet())
                s.getInputStream().read()
            }
            val connected = CompletableDeferred<GmsInfo>()
            var failure: GmsException? = null
            val job = launch(Dispatchers.Default) {
                try {
                    GmsClient(spec).run("127.0.0.1", server.localPort) { connected.complete(it) }
                } catch (e: GmsException) {
                    failure = e
                }
            }
            withTimeout(5_000) { connected.await() }
            withTimeout(5_000) { job.cancelAndJoin() }
            server.close()
            assertNull(failure, "round $it")
        }
    }

    @Test fun failuresAreClear() = runBlocking {
        val free = ServerSocket(0).use { it.localPort }
        assertEquals(GmsError.UNREACHABLE, error(free))
        assertEquals(GmsError.NOT_GMS, error(server { it.getOutputStream().write(ByteArray(108)) ; it.getInputStream().read(ByteArray(500)) }.localPort))
        assertEquals(GmsError.FULL, error(server { it.getOutputStream().write(packet(flags = 1)); it.getInputStream().read(ByteArray(500)) }.localPort))
        assertEquals(GmsError.LOST, error(server { s -> readFrame(DataInputStream(s.getInputStream())); s.getOutputStream().write(packet()) }.localPort))
    }
}
