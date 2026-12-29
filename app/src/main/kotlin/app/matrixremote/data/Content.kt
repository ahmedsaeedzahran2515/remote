package app.matrixremote.data

import android.util.Log
import app.matrixremote.BuildConfig
import androidx.datastore.core.DataStore
import app.matrixremote.access.Access
import app.matrixremote.ir.AcProtocol
import app.matrixremote.ir.DeviceKind
import app.matrixremote.ir.Importers
import app.matrixremote.ir.LibraryRemote
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * محتوى يتغير من لوحة التحكم بلا تحديث للتطبيق. نفس الشكل في server/src/content.ts.
 * كل حقل له قيمة مبدئية، وأي اسم لا يعرفه هذا الإصدار يُتجاهل، فسيرفر أحدث لا يكسر تطبيقًا أقدم.
 */
@Serializable
data class LocalText(val ar: String = "", val en: String = "") {
    fun of(l: Language) = if (l == Language.AR) ar else en
}

@Serializable
data class Announcement(
    val id: String = "", val title: LocalText = LocalText(), val body: LocalText = LocalText(), val button: LocalText = LocalText(), val url: String = "",
    val audience: String = "all", val from: Long = 0, val until: Long = 0, val minVersion: Int = 0, val maxVersion: Int = 0,
) {
    fun isFor(access: Access?, now: Long, version: Int): Boolean = when (audience) {
        "all" -> true
        "trial" -> access is Access.Trial
        "expired" -> access == Access.Expired
        "subscribed" -> access is Access.Subscribed
        else -> false
    } && now >= from && (until == 0L || now < until) && version >= minVersion && (maxVersion == 0 || version <= maxVersion)
}

@Serializable
data class Question(val q: LocalText = LocalText(), val a: LocalText = LocalText())

@Serializable
data class HelpLink(val title: LocalText = LocalText(), val url: String = "")

@Serializable
data class AcBrand(val brand: String = "", val protocols: List<String> = emptyList())

@Serializable
data class AppContent(
    val messages: List<Announcement> = emptyList(),
    val faq: List<Question> = emptyList(),
    val links: List<HelpLink> = emptyList(),
    val texts: Map<String, LocalText> = emptyMap(),
    val hidden: Set<String> = emptySet(),
    val popular: Map<String, List<String>> = emptyMap(),
    val ac: List<AcBrand> = emptyList(),
    val hiddenKinds: Set<String> = emptySet(),
    val off: Set<String> = emptySet(),
) {
    val kinds: List<DeviceKind> get() = DeviceKind.entries.filter { it.name !in hiddenKinds }.ifEmpty { DeviceKind.entries }
    val wifiTv: Boolean get() = "wifiTv" !in off
    val shareResults: Boolean get() = "shareResults" !in off

    fun acProtocols(brand: String): List<AcProtocol> =
        ac.firstOrNull { it.brand.equals(brand, true) }?.protocols.orEmpty().mapNotNull { n -> AcProtocol.entries.firstOrNull { it.name == n } }

    /** الماركات المختارة أولًا بترتيبها، والباقي كما هو. */
    fun sorted(kind: DeviceKind, brands: List<String>): List<String> {
        val first = popular[kind.name].orEmpty().map { it.lowercase() }
        return brands.sortedBy { b -> first.indexOf(b.lowercase()).let { if (it < 0) first.size else it } }
    }
}

@Serializable
data class ContentCache(val version: Int = 0, val content: AppContent = AppContent(), val checkedAt: Long = 0, val dismissed: Set<String> = emptySet())

/** النوع نص، حتى لا يضيع الملف كله بسبب نوع لا يعرفه هذا الإصدار. */
@Serializable
data class ServerRemote(val kind: String = "", val brand: String = "", val model: String = "", val ir: String = "") {
    fun toLibrary(): LibraryRemote? {
        val k = DeviceKind.entries.firstOrNull { it.name == kind } ?: return null
        return LibraryRemote(k, brand, model, "", ir).takeIf { brand.isNotBlank() && model.isNotBlank() && Importers.canRead(ir) }
    }
}

@Serializable
data class LibraryCache(val revision: Int = 0, val remotes: List<ServerRemote> = emptyList())

@Serializable
private data class ContentReply(val version: Int, val library: Int, val content: AppContent)

sealed interface Fetched {
    data class New(val text: String) : Fetched
    data object Same : Fetched
    data object Failed : Fetched
}

interface ContentApi {
    /** [have] النسخة الموجودة على الموبايل. لا يُرسل أي شيء عن الجهاز. */
    suspend fun get(path: String, have: String): Fetched
}

class HttpContentApi(private val base: String) : ContentApi {
    override suspend fun get(path: String, have: String): Fetched = withContext(Dispatchers.IO) {
        val c = URL("$base/v1/$path?have=$have").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000
            c.readTimeout = 30_000
            c.instanceFollowRedirects = false
            when (c.responseCode) {
                200 -> Fetched.New(c.inputStream.use { input ->
                    val out = ByteArrayOutputStream()
                    val buffer = ByteArray(16_384)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        if (out.size() > MAX_BYTES) throw IOException("too large")
                    }
                    out.toByteArray().decodeToString()
                })
                204 -> Fetched.Same
                else -> Fetched.Failed
            }
        } catch (e: IOException) {
            if (BuildConfig.TEST_SIGNED) Log.w("RemoteContent", "$path: $e / ${e.cause}")
            Fetched.Failed
        } finally {
            c.disconnect()
        }
    }

    private companion object {
        const val MAX_BYTES = 12_000_000
    }
}

/** ينزّل الجديد ويحفظه، فالتطبيق يعمل بآخر نسخة وصلته بلا إنترنت. أي فشل يُبقي الموجود. */
class ContentManager(
    private val cache: DataStore<ContentCache>, private val library: DataStore<LibraryCache>, private val api: ContentApi?,
    private val scope: CoroutineScope, private val version: Int, private val clock: () -> Long,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val lock = Mutex()
    val hasServer = api != null

    val state: StateFlow<ContentCache> = cache.data.stateIn(scope, SharingStarted.Eagerly, ContentCache())
    val content: StateFlow<AppContent> = cache.data.map { it.content }.stateIn(scope, SharingStarted.Eagerly, AppContent())

    suspend fun current(): AppContent = cache.data.first().content
    suspend fun remotes(): LibraryCache = library.data.first()

    fun onOpen() {
        if (api == null) return
        scope.launch { if (clock() - cache.data.first().checkedAt !in 0 until CHECK_EVERY_MS) sync() }
    }

    suspend fun sync() {
        val server = api ?: return
        if (!lock.tryLock()) return
        try {
            val haveLibrary = library.data.first().revision
            when (val r = server.get("content", "${cache.data.first().version}.$haveLibrary")) {
                Fetched.Failed -> return
                Fetched.Same -> Unit
                is Fetched.New -> {
                    val reply = json.decodeFromString<ContentReply>(r.text)
                    // المكتبة أولًا: لو فشلت، المرة الجاية السيرفر يرد بنفس الجديد.
                    if (reply.library != haveLibrary) when (val l = server.get("library", "$haveLibrary")) {
                        Fetched.Failed -> return
                        Fetched.Same -> Unit
                        is Fetched.New -> json.decodeFromString<LibraryCache>(l.text).let { new -> library.updateData { new } }
                    }
                    cache.updateData { it.copy(version = reply.version, content = reply.content, dismissed = it.dismissed.filter { d -> reply.content.messages.any { m -> m.id == d } }.toSet()) }
                }
            }
            val now = clock()
            cache.updateData { it.copy(checkedAt = now) }
        } catch (_: SerializationException) {
            // صفحة دخول شبكة عامة، أو رد لا يفهمه هذا الإصدار.
        } finally {
            lock.unlock()
        }
    }

    fun announcement(c: ContentCache, access: Access?): Announcement? = c.content.messages.firstOrNull { it.id !in c.dismissed && it.isFor(access, clock(), version) }
    fun dismiss(id: String) { scope.launch { cache.updateData { it.copy(dismissed = it.dismissed + id) } } }

    private companion object {
        const val CHECK_EVERY_MS = 3 * 3_600_000L
    }
}
