package app.matrixremote.ir

import kotlinx.serialization.Serializable

@Serializable
enum class DeviceKind { RECEIVER, TV, AC, PROJECTOR, SOUND, FAN, STREAMING, LIGHT, OTHER;

    /** أجهزة بشاشة وقائمة: المسح المنظم بأوامر MENU له معنى معها. */
    val hasMenu: Boolean get() = this == RECEIVER || this == TV
}

@Serializable
data class LibraryRemote(val kind: DeviceKind, val brand: String, val model: String, val source: String = "", val ir: String) {
    /** ثابت بين الموبايلات والسيرفر، فلا يتغير حسابه. */
    val id: String get() = "lib_" + "%08x".format((kind.name + brand + model).hashCode())
}

@Serializable
private data class LibraryFile(val version: Int, val license: String, val remotes: List<LibraryRemote>)

/** مكتبة الريموتات المضمّنة. نص كل ريموت يُحلل عند الحاجة فقط. */
class DeviceLibrary(private val remotes: List<LibraryRemote>) {
    val size: Int get() = remotes.size
    private val cache = HashMap<LibraryRemote, RemoteSet>()

    /** [added] من السيرفر: نفس النوع والماركة والموديل يحل محل الموجود. و[hidden] لا يظهر. */
    fun with(added: List<LibraryRemote>, hidden: Set<String>): DeviceLibrary {
        val ids = added.mapTo(HashSet()) { it.id }
        return if (added.isEmpty() && hidden.isEmpty()) this else DeviceLibrary(remotes.filter { it.id !in ids && it.id !in hidden } + added)
    }

    fun kinds(): Set<DeviceKind> = remotes.mapTo(sortedSetOf()) { it.kind }
    fun brands(kind: DeviceKind): List<String> = remotes.filter { it.kind == kind }.map { it.brand }.distinct().sortedBy { it.lowercase() }
    fun sets(kind: DeviceKind, brand: String? = null): List<RemoteSet> =
        remotes.filter { it.kind == kind && (brand == null || it.brand == brand) }.map(::setOf)

    @Synchronized
    fun setOf(r: LibraryRemote): RemoteSet = cache.getOrPut(r) {
        RemoteSet(
            r.id,
            if (r.model.contains(r.brand, ignoreCase = true)) r.model else "${r.brand} ${r.model}",
            r.source, if (r.source.isEmpty()) "" else LICENSE, "", CodeDatabase.entriesOf(Importers.flipperCodes(r.ir)),
        )
    }

    companion object {
        const val LICENSE = "CC0-1.0"
        fun parse(text: String): DeviceLibrary = DeviceLibrary(irJson.decodeFromString<LibraryFile>(text).remotes)
    }
}
