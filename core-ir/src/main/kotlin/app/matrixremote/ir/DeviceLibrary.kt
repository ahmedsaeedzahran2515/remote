package app.matrixremote.ir

import kotlinx.serialization.Serializable

@Serializable
enum class DeviceKind { RECEIVER, TV, AC, PROJECTOR, SOUND, FAN, STREAMING, LIGHT, OTHER;

    /** أجهزة بشاشة وقائمة: المسح المنظم بأوامر MENU له معنى معها. */
    val hasMenu: Boolean get() = this == RECEIVER || this == TV
}

@Serializable
data class LibraryRemote(val kind: DeviceKind, val brand: String, val model: String, val source: String, val ir: String)

@Serializable
private data class LibraryFile(val version: Int, val license: String, val remotes: List<LibraryRemote>)

/** مكتبة الريموتات المضمّنة. نص كل ريموت يُحلل عند الحاجة فقط. */
class DeviceLibrary(private val remotes: List<LibraryRemote>) {
    val size: Int get() = remotes.size
    private val cache = HashMap<LibraryRemote, RemoteSet>()

    fun kinds(): Set<DeviceKind> = remotes.mapTo(sortedSetOf()) { it.kind }
    fun brands(kind: DeviceKind): List<String> = remotes.filter { it.kind == kind }.map { it.brand }.distinct().sortedBy { it.lowercase() }
    fun sets(kind: DeviceKind, brand: String? = null): List<RemoteSet> =
        remotes.filter { it.kind == kind && (brand == null || it.brand == brand) }.map(::toSet)

    @Synchronized
    private fun toSet(r: LibraryRemote): RemoteSet = cache.getOrPut(r) {
        RemoteSet(
            "lib_" + "%08x".format((r.kind.name + r.brand + r.model).hashCode()),
            if (r.model.contains(r.brand, ignoreCase = true)) r.model else "${r.brand} ${r.model}",
            r.source, LICENSE, "", CodeDatabase.entriesOf(Importers.flipperCodes(r.ir)),
        )
    }

    companion object {
        const val LICENSE = "CC0-1.0"
        fun parse(text: String): DeviceLibrary = DeviceLibrary(irJson.decodeFromString<LibraryFile>(text).remotes)
    }
}
