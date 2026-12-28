package app.matrixremote

import app.matrixremote.access.ApiResult
import app.matrixremote.access.HttpAccessApi
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import java.net.InetSocketAddress
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class HttpAccessApiTest {
    private var status = 200
    private var body = """{"now":5,"status":"subscribed","accessUntil":9,"trialEndsAt":7,"supportCode":"ABCD-2345","minVersion":0,"supportEmail":"","subscription":{"productId":"premium","basePlan":"yearly","state":"ACTIVE","expiresAt":9,"autoRenew":true}}"""
    private val requests = mutableListOf<String>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { x ->
            requests += x.requestURI.path + " " + x.requestBody.readBytes().decodeToString()
            val b = body.encodeToByteArray()
            x.sendResponseHeaders(status, b.size.toLong())
            x.responseBody.use { it.write(b) }
        }
        start()
    }
    private val api = HttpAccessApi("http://127.0.0.1:${server.address.port}")

    @After fun stop() = server.stop(0)

    @Test fun readsTheServerReply() = runBlocking {
        val r = assertIs<ApiResult.Ok>(api.purchase("d", 3, "tok")).reply
        assertEquals("yearly", r.subscription!!.basePlan)
        assertTrue(r.subscription.autoRenew)
        assertEquals("""/v1/purchase {"device":"d","version":3,"token":"tok"}""", requests.single())
    }

    @Test fun feedbackCarriesNoDevice() = runBlocking {
        api.feedback("TV", "LG", "lg1", true)
        assertEquals("""/v1/feedback {"kind":"TV","brand":"LG","remote":"lg1","worked":true}""", requests.single())
        server.stop(0)
        api.feedback("TV", "LG", "lg1", true)
    }

    @Test fun errorsNeverLookLikeAnAnswer() = runBlocking {
        for (code in listOf(302, 429, 500, 503)) {
            status = code
            assertEquals(ApiResult.Unreachable, api.session("d", 3))
            assertEquals(ApiResult.Unreachable, api.purchase("d", 3, "tok"))
        }
        status = 400
        assertEquals(ApiResult.InvalidPurchase, api.purchase("d", 3, "tok"))
        assertEquals(ApiResult.Unreachable, api.session("d", 3))
        status = 200
        body = "<html>login</html>"
        assertEquals(ApiResult.Unreachable, api.session("d", 3))
        server.stop(0)
        assertEquals(ApiResult.Unreachable, api.session("d", 3))
    }
}
