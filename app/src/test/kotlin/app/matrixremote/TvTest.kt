package app.matrixremote

import app.matrixremote.ir.Button
import app.matrixremote.ir.TvLink
import app.matrixremote.ir.TvType
import app.matrixremote.wifi.AndroidTv
import app.matrixremote.wifi.LgTv
import app.matrixremote.wifi.PinTrust
import app.matrixremote.wifi.Proto
import app.matrixremote.wifi.SamsungTv
import app.matrixremote.wifi.TvClient
import app.matrixremote.wifi.TvError
import app.matrixremote.wifi.TvException
import app.matrixremote.wifi.TvFound
import app.matrixremote.wifi.TvIdentity
import app.matrixremote.wifi.TvState
import app.matrixremote.wifi.fingerprint
import app.matrixremote.wifi.parseSsdp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.math.BigInteger
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** تلفزيونات وهمية ببروتوكولات Samsung وLG وAndroid TV على TLS حقيقي. لا تثبت شيئًا عن تلفزيون بعينه. */
@RunWith(RobolectricTestRunner::class)
class TvTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val closers = mutableListOf<() -> Unit>()
    private val sent = LinkedBlockingQueue<String>()

    @After fun stop() {
        scope.cancel()
        closers.forEach { it() }
    }

    private class Session(val client: TvClient, val state: MutableStateFlow<TvState?>, val link: MutableStateFlow<TvLink?>, val end: kotlinx.coroutines.Deferred<TvError>) {
        suspend fun await(s: TvState) = withTimeout(15_000) { state.first { it == s } }
        suspend fun error() = withTimeout(15_000) { end.await() }
    }

    private fun start(client: TvClient): Session {
        val state = MutableStateFlow<TvState?>(null)
        val link = MutableStateFlow<TvLink?>(null)
        val end = scope.async {
            try {
                client.run({ state.value = it }) { link.value = it }
            } catch (e: TvException) {
                e.error
            }
        }
        return Session(client, state, link, end)
    }

    private fun next() = sent.poll(10, TimeUnit.SECONDS)

    private fun web(identity: TvIdentity, handler: (RecordedRequest) -> WebSocketListener): MockWebServer = MockWebServer().apply {
        useHttps(identity.sslContext(PinTrust("")).socketFactory)
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = MockResponse.Builder().webSocketUpgrade(handler(request)).build()
        }
        start()
        closers += { close() }
    }

    @Test fun samsungAsksOnceThenReusesItsToken() = runBlocking {
        val identity = TvIdentity.create()
        var allow = true
        val tv = web(identity) { r ->
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
                    sent += r.url.encodedPath + " " + r.url.queryParameter("token")
                    webSocket.send(if (allow) """{"event":"ms.channel.connect","data":{"token":"777"}}""" else """{"event":"ms.channel.unauthorized"}""")
                }
                override fun onMessage(webSocket: WebSocket, text: String) { sent += text }
            }
        }
        val s = start(SamsungTv(TvLink(TvType.SAMSUNG, "127.0.0.1"), tv.port))
        s.await(TvState.Ready)
        assertEquals("/api/v2/channels/samsung.remote.control null", next())
        val saved = s.link.value!!
        assertEquals(TvLink(TvType.SAMSUNG, "127.0.0.1", "777", fingerprint(identity.certificate())), saved)
        s.client.press(Button.VOL_UP)
        assertEquals("""{"method":"ms.remote.control","params":{"Cmd":"Click","DataOfCmd":"KEY_VOLUP","Option":"false","TypeOfRemote":"SendRemoteKey"}}""", next())

        val again = start(SamsungTv(saved, tv.port))
        again.await(TvState.Ready)
        assertTrue(next()!!.endsWith(" 777"))
        allow = false
        assertEquals(TvError.DENIED, start(SamsungTv(saved, tv.port)).error())
    }

    @Test fun anotherDeviceAtTheSameAddressIsRefused() = runBlocking {
        val tv = web(TvIdentity.create()) { object : WebSocketListener() { override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) { sent += "open" } } }
        val other = fingerprint(TvIdentity.create().certificate())
        assertEquals(TvError.CERTIFICATE, start(SamsungTv(TvLink(TvType.SAMSUNG, "127.0.0.1", "777", other), tv.port)).error())
        assertEquals(TvError.CERTIFICATE, start(LgTv(TvLink(TvType.LG, "127.0.0.1", "777", other), tv.port)).error())
        assertTrue(sent.isEmpty(), "السر لا يصل لجهاز آخر")
        val port = tv.port
        tv.close()
        assertEquals(TvError.UNREACHABLE, start(SamsungTv(TvLink(TvType.SAMSUNG, "127.0.0.1"), port)).error())
    }

    @Test fun lgPairsAndSendsButtonsOnTheSecondSocket() = runBlocking {
        lateinit var tv: MockWebServer
        tv = web(TvIdentity.create()) { r ->
            object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (r.url.encodedPath == "/resources/abc/netinput.pointer.sock") { sent += text; return }
                    sent += text
                    when {
                        "\"register\"" in text -> {
                            if ("client-key" !in text) webSocket.send("""{"type":"response","id":"register_0","payload":{"pairingType":"PROMPT","returnValue":true}}""")
                            webSocket.send("""{"type":"registered","id":"register_0","payload":{"client-key":"k1"}}""")
                        }
                        "getPointerInputSocket" in text ->
                            webSocket.send("""{"type":"response","id":"input_0","payload":{"socketPath":"wss://evil.test:1/resources/abc/netinput.pointer.sock"}}""")
                    }
                }
            }
        }
        val s = start(LgTv(TvLink(TvType.LG, "127.0.0.1"), tv.port))
        s.await(TvState.Ready)
        assertEquals("k1", s.link.value!!.token)
        assertTrue("CONTROL_INPUT_JOYSTICK" in next()!!)
        assertTrue("getPointerInputSocket" in next()!!)
        s.client.press(Button.N5)
        assertEquals("type:button\nname:5\n\n", next())
        s.client.press(Button.POWER)
        assertTrue("ssap://system/turnOff" in next()!!)
        val again = start(LgTv(s.link.value!!, tv.port))
        again.await(TvState.Ready)
        assertTrue("\"client-key\":\"k1\"" in next()!!)
    }

    // ---------- Android TV ----------

    private class AnyClient(val allowed: () -> Set<String>) : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) {
            if (allowed().let { "*" !in it && fingerprint(chain[0]) !in it }) throw java.security.cert.CertificateException("unknown client")
        }
        override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) = Unit
        override fun getAcceptedIssuers() = emptyArray<X509Certificate>()
    }

    private fun tls(identity: TvIdentity, allowed: () -> Set<String>, serve: (SSLSocket) -> Unit): Int {
        val key = java.security.KeyFactory.getInstance("RSA").generatePrivate(java.security.spec.PKCS8EncodedKeySpec(java.util.Base64.getDecoder().decode(identity.key)))
        val store = java.security.KeyStore.getInstance("PKCS12").apply { load(null); setKeyEntry("tv", key, CharArray(0), arrayOf(identity.certificate())) }
        val keys = javax.net.ssl.KeyManagerFactory.getInstance(javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, CharArray(0)) }.keyManagers
        val c = SSLContext.getInstance("TLS").apply { init(keys, arrayOf(AnyClient(allowed)), null) }
        val server = (c.serverSocketFactory.createServerSocket(0) as SSLServerSocket).apply { needClientAuth = true }
        closers += { server.close() }
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val s = try { server.accept() as SSLSocket } catch (_: IOException) { break }
                thread(isDaemon = true) { s.use { try { it.startHandshake(); serve(it) } catch (_: IOException) { } } }
            }
        }
        return server.localPort
    }

    @Suppress("UNCHECKED_CAST")
    private fun Map<Int, Any>.sub(n: Int) = Proto.parse(this[n] as ByteArray)

    @Test fun androidTvPairsWithTheCodeOnScreenThenConnectsWithTheCertificate() = runBlocking {
        val tvId = TvIdentity.create()
        val phone = TvIdentity.create()
        val known = java.util.concurrent.CopyOnWriteArraySet<String>()
        val code = LinkedBlockingQueue<String>()
        fun modulus(c: X509Certificate) = (c.publicKey as RSAPublicKey).let { k -> listOf(k.modulus, k.publicExponent).map { hexBytes(it) } }

        val pairPort = tls(tvId, { setOf("*") }) { s ->
            val ok = { Proto().int(1, 2).int(2, 200) }
            fun reply(p: Proto) = s.outputStream.write(p.framed())
            val hello = Proto.readFrame(s.inputStream)
            sent += (hello.sub(10)[1] as ByteArray).decodeToString()
            reply(ok().msg(11, Proto().text(1, "tv")))
            val options = Proto.readFrame(s.inputStream).sub(20)
            assertEquals(listOf(3L, 6L), listOf(options.sub(1)[1], options.sub(1)[2]))
            reply(ok().msg(20, Proto()))
            Proto.readFrame(s.inputStream).sub(30)
            reply(ok().msg(31, Proto()))
            val client = s.session.peerCertificates[0] as X509Certificate
            val nonce = byteArrayOf(0x5A, 0x0F)
            val hash = MessageDigest.getInstance("SHA-256").apply { (modulus(client) + modulus(tvId.certificate())).forEach(::update); update(nonce) }.digest()
            code += "%02x5a0f".format(hash[0])
            val secret = Proto.readFrame(s.inputStream).sub(40)[1] as ByteArray
            if (secret.contentEquals(hash)) {
                known += fingerprint(client)
                reply(ok().msg(41, Proto().bytes(1, hash)))
            } else reply(Proto().int(1, 2).int(2, 402))
        }
        val port = tls(tvId, { known }) { s ->
            fun reply(p: Proto) = s.outputStream.write(p.framed())
            reply(Proto().msg(1, Proto().int(1, 639)))
            assertEquals(99L, Proto.readFrame(s.inputStream).sub(1)[1])
            reply(Proto().msg(2, Proto()))
            assertEquals(99L, Proto.readFrame(s.inputStream).sub(2)[1])
            reply(Proto().msg(40, Proto().int(1, 1)))
            reply(Proto().msg(8, Proto().int(1, 300)))
            while (true) {
                val m = Proto.readFrame(s.inputStream)
                sent += if (9 in m) "pong ${m.sub(9)[1]}" else m.sub(10).let { "key ${it[1]} ${it[2]}" }
            }
        }
        val first = TvLink(TvType.ANDROID, "127.0.0.1")
        val s = start(AndroidTv(first, phone, port, pairPort))
        s.await(TvState.EnterCode(false))
        assertEquals("atvremote", next())
        val shown = code.poll(5, TimeUnit.SECONDS)!!
        s.client.code((if (shown.startsWith("00")) "01" else "00") + shown.drop(2))
        s.await(TvState.EnterCode(true))
        s.client.code(shown)
        s.await(TvState.Ready)
        assertEquals("pong 300", next())
        s.client.press(Button.OK)
        assertEquals("key 23 3", next())

        // المرة الجاية بدون كود.
        val saved = s.link.value!!
        val again = start(AndroidTv(saved, phone, port, 1))
        again.await(TvState.Ready)
        assertEquals("pong 300", next())
        // التلفزيون نسي الموبايل: يرجع لطلب الكود لوحده.
        known.clear()
        start(AndroidTv(saved, phone, port, pairPort)).await(TvState.EnterCode(false))
        // شهادة تلفزيون مختلفة: لا إقران تلقائي.
        assertEquals(TvError.CERTIFICATE, start(AndroidTv(saved.copy(pin = "00"), phone, port, pairPort)).error())
    }

    private fun hexBytes(n: BigInteger) = n.toString(16).let { if (it.length % 2 == 1) "0$it" else it }.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test fun cancellingClosesTheConnection() = runBlocking {
        val gone = LinkedBlockingQueue<String>()
        val port = tls(TvIdentity.create(), { setOf("*") }) { s ->
            sent += "in"
            do { val n = s.inputStream.read() } while (n >= 0)
            gone += "closed"
        }
        val job = scope.launch { AndroidTv(TvLink(TvType.ANDROID, "127.0.0.1"), TvIdentity.create(), 1, port).run({}, {}) }
        assertEquals("in", next())
        withTimeout(5_000) { job.cancel(); job.join() }
        assertEquals("closed", gone.poll(5, TimeUnit.SECONDS))
    }

    @Test fun identityIsAValidUniqueCertificate() {
        val a = TvIdentity.create()
        a.certificate().run { checkValidity(); verify(publicKey) }
        assertNotEquals(a.key, TvIdentity.create().key)
    }

    @Test fun brokenMessagesAreErrorsNotCrashes() {
        for (b in listOf(byteArrayOf(5, 1), byteArrayOf(-1, -1, -1, -1, 127), byteArrayOf(1, 7), ByteArray(12) { -1 })) assertFailsWith<IOException> { Proto.readFrame(b.inputStream()) }
    }

    @Test fun onlyLgAnswersAreLg() {
        val r = "HTTP/1.1 200 OK\r\nST: urn:lge-com:service:webos-second-screen:1\r\nDLNADeviceName.lge.com: Living%20Room\r\nLOCATION: http://x\r\n\r\n"
        assertEquals(TvFound(TvType.LG, "1.2.3.4", "Living Room"), parseSsdp(r, "1.2.3.4"))
        assertNull(parseSsdp(r.replace("webos-second-screen", "other"), "1.2.3.4"))
        assertNull(parseSsdp("junk", "1.2.3.4"))
    }
}
