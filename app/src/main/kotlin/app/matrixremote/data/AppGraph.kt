package app.matrixremote.data

import android.content.Context
import android.os.SystemClock
import app.matrixremote.ir.CodeDatabase
import app.matrixremote.ir.ImportResult
import app.matrixremote.ir.Importers
import app.matrixremote.ir.IrSender
import app.matrixremote.ir.IrTransmitter
import app.matrixremote.ir.MatrixFile
import app.matrixremote.ir.Profile
import app.matrixremote.ir.SatelliteFile
import app.matrixremote.ir.ScanPlan
import app.matrixremote.ir.SentRecord
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

class LoadedCodes(val db: CodeDatabase, val plan: ScanPlan)

class AppGraph(val context: Context, val transmitter: IrTransmitter, storeDir: String = "datastore") {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val stores = Stores(context, scope, storeDir)

    private val _log = MutableStateFlow<List<SentRecord>>(emptyList())

    /** آخر ما أُرسل، للتشخيص فقط. يبقى في الذاكرة. */
    val log: StateFlow<List<SentRecord>> = _log.asStateFlow()

    val sender = IrSender(
        transmitter,
        Dispatchers.IO.limitedParallelism(1),
        SystemClock::elapsedRealtime,
        onSent = { r -> _log.update { (it + r).takeLast(LOG_SIZE) } },
    )

    private val bundled by lazy {
        MatrixFile.parse(asset("matrix_ir_codes.json")) to SatelliteFile.parse(asset("satellite_db.json"))
    }

    /** null حتى يكتمل التحميل. يعاد بناؤه عند استيراد أكواد جديدة. */
    val codes: StateFlow<LoadedCodes?> = stores.imports.data
        .map { imported ->
            val db = CodeDatabase(bundled.first, bundled.second, imported)
            LoadedCodes(db, ScanPlan.build(db))
        }
        .stateIn(scope, SharingStarted.Eagerly, null)

    /** الريموت الجاهز لـ S4+. يُقرأ بنفس كود الاستيراد وفحوصاته. */
    fun readyS4Plus(): Profile =
        (Importers.import(asset("s4plus_remote.json"), "s4plus_remote.json") as ImportResult.ProfileSuccess).profile

    private fun asset(name: String) = context.assets.open(name).bufferedReader().use { it.readText() }

    private companion object {
        const val LOG_SIZE = 50
    }
}
