package app.matrixremote.quick

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.view.View
import android.widget.RemoteViews
import android.widget.Toast
import app.matrixremote.MainActivity
import app.matrixremote.MatrixApp
import app.matrixremote.R
import app.matrixremote.data.AppData
import app.matrixremote.data.AppGraph
import app.matrixremote.data.Language
import app.matrixremote.ir.Button
import app.matrixremote.ir.IrException
import app.matrixremote.ir.Profile
import app.matrixremote.wifi.TvException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

/** أزرار الـ widget. مع التكييف، الصوت يصبح الحرارة. */
enum class QuickKey(val view: Int, val button: Button) {
    POWER(R.id.widget_power, Button.POWER), DOWN(R.id.widget_down, Button.VOL_DOWN), MUTE(R.id.widget_mute, Button.MUTE),
    UP(R.id.widget_up, Button.VOL_UP), CH_DOWN(R.id.widget_ch_down, Button.CH_DOWN), CH_UP(R.id.widget_ch_up, Button.CH_UP),
}

/** لغة التطبيق المختارة، لأن الـ widget خارج شاشاته. */
private fun Context.speaking(l: Language): Context =
    createConfigurationContext(Configuration(resources.configuration).apply { setLocale(Locale.forLanguageTag(if (l == Language.AR) "ar" else "en")) })

private fun Profile.quickKeys(): Set<QuickKey> = when {
    ac != null -> setOf(QuickKey.POWER, QuickKey.DOWN, QuickKey.UP)
    tv != null -> QuickKey.entries.toSet()
    else -> allButtons.keys.let { b -> QuickKey.entries.filter { it.button in b }.toSet() }
}

private fun Profile.quickTitle() = ac?.let { "$name · ${it.state.temp}°" } ?: name

/** يحدّث الـ widget مع تغيير الجهاز الحالي أو حرارته أو اللغة. */
fun followQuickControls(graph: AppGraph) {
    graph.scope.launch {
        graph.stores.app.data.map { d -> Triple(d.active?.quickTitle(), d.active?.quickKeys(), d.settings.language) }.distinctUntilChanged()
            .collect { RemoteWidget.refresh(graph.context, graph.stores.app.data.first()) }
    }
}

/** يرسل على الجهاز الحالي. يرجع رسالة للمستخدم لو الأمر لم يخرج، وإلا null. */
suspend fun quickPress(graph: AppGraph, key: QuickKey): Int? {
    val access = withTimeoutOrNull(3_000) { graph.access.state.filterNotNull().first() }
    if (access?.canSend != true) return R.string.quick_open
    val p = graph.stores.app.data.first().active ?: return R.string.quick_empty
    return try {
        if (p.ac == null) graph.press(p, key.button)
        else graph.updateAc(p.id) { s ->
            when (key) {
                QuickKey.POWER -> s.copy(on = !s.on)
                QuickKey.UP -> s.copy(temp = s.temp + 1)
                QuickKey.DOWN -> s.copy(temp = s.temp - 1)
                else -> s
            }
        }?.let { (_, new) -> if (key == QuickKey.POWER || new.state.on) graph.sendAc(new.protocol, new.state, turning = key == QuickKey.POWER) }
        null
    } catch (_: IrException) {
        R.string.quick_failed
    } catch (_: TvException) {
        R.string.quick_failed
    }
}

private suspend fun AppGraph.toast(text: Int) {
    val c = context.speaking(stores.app.data.first().settings.language)
    withContext(Dispatchers.Main) { Toast.makeText(context, c.getString(text), Toast.LENGTH_LONG).show() }
}

private fun openApp(context: Context) = PendingIntent.getActivity(
    context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
)

class RemoteWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        val key = QuickKey.entries.firstOrNull { it.name == intent.getStringExtra(KEY) }
        if (intent.action != ACTION_PRESS || key == null) return super.onReceive(context, intent)
        background(context) { graph -> quickPress(graph, key)?.let { graph.toast(it) } }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) =
        background(context) { graph -> refresh(context, graph.stores.app.data.first()) }

    private fun background(context: Context, block: suspend (AppGraph) -> Unit) {
        val graph = (context.applicationContext as MatrixApp).graph
        // null لو استُدعي مباشرة وليس من النظام.
        val pending: PendingResult? = goAsync()
        graph.scope.launch {
            try {
                // النظام يقتل العملية لو طالت عن 10 ثوانٍ.
                withTimeoutOrNull(9_000) { block(graph) }
            } finally {
                pending?.finish()
            }
        }
    }

    companion object {
        const val ACTION_PRESS = "app.matrixremote.PRESS"
        const val KEY = "key"

        fun refresh(context: Context, data: AppData) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, RemoteWidget::class.java))
            if (ids.isNotEmpty()) manager.updateAppWidget(ids, views(context, data))
        }

        fun views(context: Context, data: AppData): RemoteViews {
            val text = context.speaking(data.settings.language)
            val p = data.active
            val keys = p?.quickKeys().orEmpty()
            return RemoteViews(context.packageName, R.layout.widget).apply {
                setTextViewText(R.id.widget_name, p?.quickTitle() ?: text.getString(R.string.quick_empty))
                setOnClickPendingIntent(R.id.widget_name, openApp(context))
                for (k in QuickKey.entries) {
                    setViewVisibility(k.view, if (k in keys) View.VISIBLE else if (k == QuickKey.POWER) View.INVISIBLE else View.GONE)
                    setContentDescription(k.view, text.getString(k.description(p?.ac != null)))
                    val press = Intent(context, RemoteWidget::class.java).setAction(ACTION_PRESS).putExtra(KEY, k.name)
                    setOnClickPendingIntent(
                        k.view, PendingIntent.getBroadcast(context, k.ordinal + 1, press, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
                    )
                }
            }
        }

        private fun QuickKey.description(ac: Boolean) = when (this) {
            QuickKey.POWER -> R.string.btn_power
            QuickKey.DOWN -> if (ac) R.string.temp_down else R.string.btn_vol_down
            QuickKey.MUTE -> R.string.btn_mute
            QuickKey.UP -> if (ac) R.string.temp_up else R.string.btn_vol_up
            QuickKey.CH_DOWN -> R.string.btn_ch_down
            QuickKey.CH_UP -> R.string.btn_ch_up
        }
    }
}

/** زر في الإعدادات السريعة: تشغيل/إطفاء الجهاز الحالي. الضغط المطوّل يفتح التطبيق. */
class PowerTile : TileService() {
    private val graph get() = (application as MatrixApp).graph

    override fun onStartListening() {
        graph.scope.launch {
            val d = graph.stores.app.data.first()
            withContext(Dispatchers.Main) {
                val t = qsTile ?: return@withContext
                t.label = d.active?.name ?: speaking(d.settings.language).getString(R.string.tile_label)
                // لا نعرف حالة الجهاز، فالزر عادي وليس "مفتوح".
                t.state = Tile.STATE_INACTIVE
                t.updateTile()
            }
        }
    }

    override fun onClick() {
        graph.scope.launch {
            when (val problem = quickPress(graph, QuickKey.POWER)) {
                null -> Unit
                R.string.quick_failed -> graph.toast(problem)
                else -> withContext(Dispatchers.Main) { open() }
            }
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun open() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) startActivityAndCollapse(openApp(this))
        else @Suppress("DEPRECATION") startActivityAndCollapse(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
