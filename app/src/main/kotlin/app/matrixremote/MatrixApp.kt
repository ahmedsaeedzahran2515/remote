package app.matrixremote

import android.app.Application
import androidx.annotation.VisibleForTesting
import app.matrixremote.data.AppGraph
import app.matrixremote.quick.followQuickControls

class MatrixApp : Application() {
    private var replaced: AppGraph? = null
    private val default by lazy { AppGraph(this, AndroidIrTransmitter(this), paid = !BuildConfig.TEST_SIGNED).also { followQuickControls(it) } }

    val graph: AppGraph get() = replaced ?: default

    /** لاختبارات الواجهة فقط: جهاز إرسال وهمي وتخزين منفصل. */
    @VisibleForTesting
    fun replaceGraph(graph: AppGraph) {
        replaced = graph
    }
}
