package app.matrixremote.data

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import app.matrixremote.access.AccessData
import app.matrixremote.ir.DeviceKind
import app.matrixremote.ir.Profile
import app.matrixremote.ir.RemoteSet
import app.matrixremote.ir.ScanRunner
import app.matrixremote.ir.ScanState
import app.matrixremote.ir.Scene
import app.matrixremote.wifi.TvIdentity
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.io.OutputStream

@Serializable
enum class Language { AR, EN }

/** لغة الموبايل حتى يختار المستخدم. القيمة المبدئية لا تُكتب في الملف، فتتبع الموبايل لو اتغير. */
fun phoneLanguage(): Language =
    if (android.content.res.Resources.getSystem().configuration.locales[0].language == "ar") Language.AR else Language.EN

@Serializable
enum class ThemeMode { SYSTEM, LIGHT, DARK }

@Serializable
data class Settings(
    val language: Language = phoneLanguage(),
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val haptics: Boolean = true,
    val fullFrameRepeat: Boolean = false,
    val wifiExperimental: Boolean = false,
    /** إرسال نتيجة تجربة الريموتات، بموافقة صريحة. */
    val shareResults: Boolean = false,
)

@Serializable
data class AppData(
    val settings: Settings = Settings(),
    val profiles: List<Profile> = emptyList(),
    val activeId: String? = null,
    val onboarded: Boolean = false,
    val model: String? = null,
    val scenes: List<Scene> = emptyList(),
) {
    val active: Profile? get() = profiles.firstOrNull { it.id == activeId } ?: profiles.firstOrNull()
}

/** ملخص بحث سابق، يدخل في تقرير التشخيص. */
@Serializable
data class ScanSummary(val atMs: Long, val carrierHz: Int, val level: Int, val position: Int, val outcome: String)

@Serializable
data class ScanData(
    val state: ScanState? = null,
    val msPerCode: Double = ScanRunner.DEFAULT_MS_PER_CODE,
    val history: List<ScanSummary> = emptyList(),
    /** [state] للريسيفر كما كان دائمًا، وهنا مكان البحث لكل نوع آخر. */
    val others: Map<DeviceKind, ScanState> = emptyMap(),
) {
    fun stateOf(kind: DeviceKind): ScanState? = if (kind == DeviceKind.RECEIVER) state else others[kind]
    fun with(kind: DeviceKind, s: ScanState): ScanData = if (kind == DeviceKind.RECEIVER) copy(state = s) else copy(others = others + (kind to s))
}

internal class JsonSerializer<T>(private val serializer: KSerializer<T>, override val defaultValue: T) : Serializer<T> {
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun readFrom(input: InputStream): T = try {
        json.decodeFromString(serializer, input.readBytes().decodeToString())
    } catch (e: SerializationException) {
        throw CorruptionException("bad data file", e)
    }

    override suspend fun writeTo(t: T, output: OutputStream) =
        output.write(json.encodeToString(serializer, t).encodeToByteArray())
}

/** ملفات منفصلة حتى لا تعيد كل دفعة بحث كتابة البروفايلات والأكواد المستوردة. */
class Stores(context: Context, scope: CoroutineScope, dirName: String) {
    private val dir = File(context.filesDir, dirName)

    /** خارج مجلد النسخ الاحتياطي: مفتاح هذا الموبايل لا ينتقل لغيره. */
    private val private = File(context.noBackupFilesDir, dirName)

    private fun <T> store(scope: CoroutineScope, name: String, serializer: KSerializer<T>, default: T, dir: File = this.dir): DataStore<T> =
        DataStoreFactory.create(
            serializer = JsonSerializer(serializer, default),
            corruptionHandler = ReplaceFileCorruptionHandler { default },
            scope = scope,
            produceFile = { File(dir, "$name.json") },
        )

    val app = store(scope, "app", AppData.serializer(), AppData())
    val scan = store(scope, "scan", ScanData.serializer(), ScanData())
    val tvIdentity = store(scope, "tv", TvIdentity.serializer(), TvIdentity(), private)
    /** خارج النسخة الاحتياطية: يُنزَّل من جديد. */
    val content = store(scope, "content", ContentCache.serializer(), ContentCache(), private)
    val library = store(scope, "library", LibraryCache.serializer(), LibraryCache(), private)
    val access = store(scope, "access", AccessData.serializer(), AccessData())
    val imports = store(scope, "imports", kotlinx.serialization.builtins.ListSerializer(RemoteSet.serializer()), emptyList())
}
