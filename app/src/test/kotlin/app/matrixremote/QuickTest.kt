package app.matrixremote

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.matrixremote.access.AccessApi
import app.matrixremote.data.AppData
import app.matrixremote.data.AppGraph
import app.matrixremote.data.Language
import app.matrixremote.data.Settings
import app.matrixremote.ir.AcProtocol
import app.matrixremote.ir.AcSetup
import app.matrixremote.ir.AcState
import app.matrixremote.ir.Button
import app.matrixremote.ir.DeviceKind
import app.matrixremote.ir.FakeIrTransmitter
import app.matrixremote.ir.Profile
import app.matrixremote.ir.TvLink
import app.matrixremote.ir.TvType
import app.matrixremote.quick.QuickKey
import app.matrixremote.quick.RemoteWidget
import app.matrixremote.quick.quickPress
import app.matrixremote.wifi.TvClient
import app.matrixremote.wifi.TvState
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** الـ widget وزر الإعدادات السريعة: نفس الإرسال ونفس قفل الاشتراك. */
@RunWith(RobolectricTestRunner::class)
class QuickTest {
    private val app = ApplicationProvider.getApplicationContext<MatrixApp>()
    private val tx = FakeIrTransmitter()
    private val pressed = mutableListOf<Button>()

    private fun graph(api: AccessApi? = null) = AppGraph(
        app, tx, "quick-" + UUID.randomUUID(), api, FakeStore(),
        tvFactory = { link, _ ->
            object : TvClient {
                override val keys = setOf(Button.POWER)
                override suspend fun run(onState: (TvState) -> Unit, paired: (TvLink) -> Unit): Nothing {
                    onState(if (link.host.endsWith("9")) TvState.Approve else TvState.Ready)
                    awaitCancellation()
                }
                override suspend fun press(button: Button) { pressed += button }
            }
        },
    ).also(app::replaceGraph)

    private fun AppGraph.show(p: Profile?) = runBlocking { stores.app.updateData { AppData(Settings(Language.EN), listOfNotNull(p), p?.id, true) } }
    private val ac = Profile("ac", "Bedroom", source = "", confidence = "", kind = DeviceKind.AC, ac = AcSetup(AcProtocol.GREE, AcState(on = false, temp = 24)))
    private fun wifi(host: String, token: String) = Profile("tv", "Hall", source = "", confidence = "", kind = DeviceKind.TV, tv = TvLink(TvType.LG, host, token))

    @Test fun sendsOnTheCurrentDevice(): Unit = runBlocking {
        val g = graph()
        g.show(null)
        assertEquals(R.string.quick_empty, quickPress(g, QuickKey.POWER))
        val r = g.readyS4Plus()
        g.show(r)
        assertNull(quickPress(g, QuickKey.POWER))
        assertEquals(r.allButtons[Button.POWER], tx.sentCodes().single())

        g.show(ac)
        assertNull(quickPress(g, QuickKey.UP))
        assertEquals(1, tx.sent.size, "وهو مطفي الحرارة تتحفظ فقط")
        assertNull(quickPress(g, QuickKey.POWER))
        assertEquals(AcProtocol.GREE.encode(AcState(on = true, temp = 25), true).pattern.toList(), tx.sent.last().pattern.toList())

        g.show(wifi("10.0.0.1", "t"))
        assertNull(quickPress(g, QuickKey.POWER))
        assertEquals(listOf(Button.POWER), pressed.toList())
        // لا إقران من الخلفية.
        g.show(wifi("10.0.0.1", ""))
        assertEquals(R.string.quick_failed, quickPress(g, QuickKey.POWER))
        g.show(wifi("10.0.0.9", "t"))
        assertEquals(R.string.quick_failed, quickPress(g, QuickKey.POWER))
        assertEquals(1, pressed.size)
    }

    @Test fun nothingIsSentAfterTheTrialEnds(): Unit = runBlocking {
        val g = graph(FakeApi { System.currentTimeMillis() }.apply { trialEnds = 1 })
        g.show(g.readyS4Plus())
        g.access.sync()
        assertEquals(R.string.quick_open, quickPress(g, QuickKey.POWER))
        assertTrue(tx.sent.isEmpty())
    }

    private fun draw(d: AppData): Pair<View, String> {
        val v = RemoteWidget.views(app, d).apply(app, FrameLayout(app))
        return v to v.findViewById<TextView>(R.id.widget_name).text.toString()
    }

    @Test fun widgetShowsOnlyWhatTheDeviceHasAndItsButtonsSend() {
        val g = graph()
        assertEquals("Add a device first", draw(AppData(Settings(Language.EN))).second)
        val (v, name) = draw(g.show(ac))
        assertEquals("Bedroom · 24°", name)
        fun visible(id: Int) = v.findViewById<View>(id).visibility == View.VISIBLE
        assertTrue(visible(R.id.widget_power) && visible(R.id.widget_up) && !visible(R.id.widget_mute) && !visible(R.id.widget_ch_up))
        assertEquals("Raise temperature", v.findViewById<View>(R.id.widget_up).contentDescription)

        val (tv, _) = draw(g.show(g.readyS4Plus()))
        shot(tv)
        assertTrue(tv.findViewById<View>(R.id.widget_power).performClick())
        val intent = shadowOf(app).broadcastIntents.last()
        assertEquals(RemoteWidget.ACTION_PRESS, intent.action)
        RemoteWidget().onReceive(app, intent)
        val end = System.currentTimeMillis() + 10_000
        while (tx.sent.isEmpty() && System.currentTimeMillis() < end) Thread.sleep(20)
        assertEquals(1, tx.sent.size)
        RemoteWidget().onReceive(app, Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE))
    }

    private fun shot(v: View) {
        (v.parent as? ViewGroup)?.removeView(v)
        v.measure(View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(260, View.MeasureSpec.EXACTLY))
        v.layout(0, 0, 600, 260)
        val b = android.graphics.Bitmap.createBitmap(600, 260, android.graphics.Bitmap.Config.ARGB_8888)
        v.draw(android.graphics.Canvas(b))
        java.io.File("build/screenshots/widget.png").apply { parentFile!!.mkdirs() }.outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }
}
