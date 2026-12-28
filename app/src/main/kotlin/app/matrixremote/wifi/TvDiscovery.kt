package app.matrixremote.wifi

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import app.matrixremote.ir.TvType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URLDecoder
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

data class TvFound(val type: TvType, val host: String, val name: String)

/** يبحث على الشبكة المحلية حتى يُلغى. فشل طريقة لا يوقف الباقي. */
fun discoverTvs(context: Context): Flow<TvFound> = merge(
    nsd(context, "_androidtvremote2._tcp.", TvType.ANDROID).catch { },
    nsd(context, "_samsungmsf._tcp.", TvType.SAMSUNG).catch { },
    ssdp(context).catch { },
)

private fun nsd(context: Context, service: String, type: TvType): Flow<TvFound> = callbackFlow {
    val manager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: run { close(); return@callbackFlow }
    // النظام يرفض معرفة عنوان جهازين في نفس الوقت.
    val waiting = Channel<NsdServiceInfo>(Channel.UNLIMITED)
    launch {
        for (s in waiting) {
            val r = withTimeoutOrNull(5_000) { resolve(manager, s) } ?: continue
            @Suppress("DEPRECATION") val host = r.host?.hostAddress ?: continue
            // عنوان IPv6 محلي يحتاج اسم الشبكة معه ويتغير، فلا نحفظه.
            if (':' !in host) send(TvFound(type, host, r.serviceName.take(40)))
        }
    }
    val listener = object : NsdManager.DiscoveryListener {
        override fun onServiceFound(s: NsdServiceInfo) { waiting.trySend(s) }
        override fun onServiceLost(s: NsdServiceInfo) = Unit
        override fun onDiscoveryStarted(serviceType: String) = Unit
        override fun onDiscoveryStopped(serviceType: String) = Unit
        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) { close() }
        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
    }
    manager.discoverServices(service, NsdManager.PROTOCOL_DNS_SD, listener)
    awaitClose {
        try {
            manager.stopServiceDiscovery(listener)
        } catch (_: IllegalArgumentException) {
            // لم يبدأ البحث أصلًا.
        }
    }
}

@Suppress("DEPRECATION")
private suspend fun resolve(manager: NsdManager, s: NsdServiceInfo): NsdServiceInfo? = suspendCancellableCoroutine { c ->
    manager.resolveService(
        s,
        object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) { if (c.isActive) c.resume(null) }
            override fun onServiceResolved(info: NsdServiceInfo) { if (c.isActive) c.resume(info) }
        },
    )
}

private const val LG_SERVICE = "urn:lge-com:service:webos-second-screen:1"

/** null لو الرد ليس من تلفزيون LG. */
internal fun parseSsdp(text: String, host: String): TvFound? {
    val h = text.lines().drop(1).mapNotNull { l -> l.split(':', limit = 2).takeIf { it.size == 2 }?.let { it[0].trim().lowercase() to it[1].trim() } }.toMap()
    if (h["st"] != LG_SERVICE) return null
    val name = h["dlnadevicename.lge.com"]?.let { n -> runCatching { URLDecoder.decode(n, "UTF-8") }.getOrNull() }
    return TvFound(TvType.LG, host, (name?.ifBlank { null } ?: "LG").take(40))
}

private fun ssdp(context: Context): Flow<TvFound> = flow {
    val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    val lock = wifi?.createMulticastLock("remote-tv-discovery")
    lock?.acquire()
    try {
        DatagramSocket().use { s ->
            s.soTimeout = 500
            val ask = "M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: $LG_SERVICE\r\n\r\n".encodeToByteArray()
            val buffer = ByteArray(4096)
            var round = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                if (round++ % 6 == 0) s.send(DatagramPacket(ask, ask.size, InetAddress.getByName("239.255.255.250"), 1900))
                val p = DatagramPacket(buffer, buffer.size)
                try {
                    s.receive(p)
                } catch (_: SocketTimeoutException) {
                    continue
                }
                parseSsdp(String(p.data, 0, p.length), p.address.hostAddress ?: continue)?.let { emit(it) }
            }
        }
    } finally {
        if (lock?.isHeld == true) lock.release()
    }
}.flowOn(Dispatchers.IO)
