package app.matrixremote

import androidx.datastore.core.DataStoreFactory
import androidx.test.core.app.ApplicationProvider
import app.matrixremote.access.Access
import app.matrixremote.data.Announcement
import app.matrixremote.data.ContentCache
import app.matrixremote.data.ContentManager
import app.matrixremote.data.Fetched
import app.matrixremote.data.HttpContentApi
import app.matrixremote.data.JsonSerializer
import app.matrixremote.data.Language
import app.matrixremote.data.LibraryCache
import app.matrixremote.data.LocalText
import app.matrixremote.ir.AcProtocol
import app.matrixremote.ir.DeviceKind
import app.matrixremote.ui.edited
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class ContentTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var now = 1_800_000_000_000L
    private val served = File("../server/test/fixtures/content.json").readText()
    private val api = FakeContentApi(served, """[{"kind":"TV","brand":"Hisense","model":"X","ir":"Filetype: IR signals file\nname: POWER\ntype: parsed\nprotocol: NEC\naddress: 04 00 00 00\ncommand: 08 00 00 00\n"},{"kind":"HOLOGRAM","brand":"B","model":"M","ir":"x"},{"kind":"TV","brand":"B","model":"M","ir":"x"}]""")
    private val cache by lazy { DataStoreFactory.create(JsonSerializer(ContentCache.serializer(), ContentCache()), scope = scope) { File(tmp.root, "c.json") } }
    private val library by lazy { DataStoreFactory.create(JsonSerializer(LibraryCache.serializer(), LibraryCache()), scope = scope) { File(tmp.root, "l.json") } }
    private val m by lazy { ContentManager(cache, library, api, scope, 5) { now } }

    @After fun stop() = scope.cancel()

    @Test fun readsExactlyWhatTheServerPublishes() = runBlocking {
        m.sync()
        val c = m.current()
        assertEquals("Hi", c.messages.single().title.en)
        assertEquals("Range? ع", c.faq.single().q.ar)
        assertEquals("https://wa.me/1", c.links.single().url)
        assertEquals("Pick yours", c.texts["add_title"]!!.en)
        assertEquals(setOf("lib_0123abcd"), c.hidden)
        assertEquals(listOf("Samsung", "LG", "Apple", "Sony"), c.sorted(DeviceKind.TV, listOf("Apple", "LG", "Samsung", "Sony")))
        assertEquals(listOf(AcProtocol.MIDEA, AcProtocol.GREE), c.acProtocols("fresh"))
        assertEquals(DeviceKind.entries - DeviceKind.OTHER, c.kinds)
        assertEquals(false to true, c.wifiTv to c.shareResults)
        // نوع لا يعرفه الإصدار أو ملف تالف يُتجاهل لوحده.
        assertEquals(listOf("Hisense"), m.remotes().remotes.mapNotNull { it.toLibrary() }.map { it.brand })
    }

    @Test fun downloadsOnlyWhatChangedAndSurvivesFailures() = runBlocking {
        m.sync()
        m.sync()
        assertEquals(listOf("content 0.0", "library 0", "content 1.1"), api.calls.toList())
        // المكتبة وقعت في النص: لا شيء يُسجل كأنه وصل، والمحاولة التالية تكمل.
        api.revision = 2; api.version = 2; api.libraryOnline = false; api.remotes = "[]"
        m.sync()
        assertEquals(1 to 1, cache.data.first().version to m.remotes().revision)
        api.libraryOnline = true
        m.sync()
        assertEquals(2 to 2, cache.data.first().version to m.remotes().revision)
        api.version = 3
        for (bad in listOf("<html>login", """{"messages":5}""")) {
            api.content = bad
            m.sync()
            assertEquals(2, cache.data.first().version)
        }
        // حقول وأسماء من سيرفر أحدث لا تكسر هذا الإصدار.
        api.content = """{"future":[1],"off":["x"],"ac":[{"brand":"Z","protocols":["NEW","LG"]}],"messages":[{"id":"q","audience":"martians","color":"red"}]}"""
        m.sync()
        assertEquals(3, cache.data.first().version)
        assertEquals(listOf(AcProtocol.LG), m.current().acProtocols("Z"))
        assertNull(m.announcement(cache.data.first(), Access.Open))
    }

    @Test fun opensTheServerOnlyEveryFewHours() = runBlocking {
        m.onOpen()
        withTimeout(5_000) { cache.data.first { it.checkedAt > 0 } }
        val before = api.calls.size
        m.onOpen(); Thread.sleep(200)
        assertEquals(before, api.calls.size)
        now += 4 * HOUR
        m.onOpen()
        withTimeout(5_000) { cache.data.first { it.checkedAt == now } }
        assertTrue(api.calls.size > before)
    }

    @Test fun announcementAudienceDatesVersionsAndDismiss() = runBlocking {
        val a = Announcement("a")
        assertTrue(a.isFor(null, now, 5))
        assertEquals(listOf(true, false), listOf(Access.Expired, Access.Trial(1)).map { a.copy(audience = "expired").isFor(it, now, 5) })
        assertTrue(a.copy(audience = "trial").isFor(Access.Trial(1), now, 5) && a.copy(audience = "subscribed").isFor(Access.Subscribed(1, true), now, 5))
        assertEquals(listOf(false, false, true), listOf(a.copy(from = now + 1), a.copy(until = now), a.copy(until = now + 1)).map { it.isFor(null, now, 5) })
        assertEquals(listOf(false, false, true), listOf(a.copy(minVersion = 6), a.copy(maxVersion = 4), a.copy(maxVersion = 5)).map { it.isFor(null, now, 5) })
        m.sync()
        assertEquals("m1", m.announcement(cache.data.first(), null)?.id)
        m.dismiss("m1")
        withTimeout(5_000) { cache.data.first { "m1" in it.dismissed } }
        assertNull(m.announcement(cache.data.first(), null))
    }

    @Test fun editedTextsNeverBreakAScreen() {
        val base = ApplicationProvider.getApplicationContext<MatrixApp>().resources
        fun one(key: String, text: String) = edited(base, mapOf(key to LocalText(text, text)), Language.EN)
        assertEquals("New", one("retry", "New").getString(R.string.retry))
        assertEquals("Left: 5", one("access_trial", "Left: %1${"$"}s").getString(R.string.access_trial, "5"))
        for ((k, v) in listOf("access_trial" to "no mark", "access_trial" to "%1${"$"}d", "access_trial" to "%1${"$"}s %2${"$"}s", "access_trial" to "%1${"$"}s 50% off", "retry" to "%s", "retry" to " ", "no_such_text" to "x", "app-name" to "x")) {
            assertSame(base, one(k, v), "$k $v")
        }
    }

    @Test fun httpAnswers() = runBlocking {
        var status = 200
        val seen = mutableListOf<String>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x ->
                seen += x.requestURI.toString()
                if (status == 204) x.sendResponseHeaders(204, -1) else "hello".encodeToByteArray().let { b -> x.sendResponseHeaders(status, b.size.toLong()); x.responseBody.use { it.write(b) } }
                x.close()
            }
            start()
        }
        val http = HttpContentApi("http://127.0.0.1:${server.address.port}")
        assertEquals("hello", assertIs<Fetched.New>(http.get("content", "1.2")).text)
        assertEquals("/v1/content?have=1.2", seen.single())
        status = 204
        assertEquals(Fetched.Same, http.get("library", "3"))
        for (s in listOf(302, 429, 500)) { status = s; assertEquals(Fetched.Failed, http.get("content", "0.0")) }
        server.stop(0)
        assertEquals(Fetched.Failed, http.get("content", "0.0"))
    }

    @Test fun android70RunsWithoutTheServerItCannotReach() {
        assertEquals(null, app.matrixremote.data.serverBase("https://x.example", 24))
        assertEquals("https://x.example", app.matrixremote.data.serverBase("https://x.example", 25))
        assertEquals(null, app.matrixremote.data.serverBase("", 35))
    }
}
