package app.matrixremote

import androidx.datastore.core.DataStoreFactory
import app.matrixremote.access.Access
import app.matrixremote.access.AccessApi
import app.matrixremote.access.AccessData
import app.matrixremote.access.AccessManager
import app.matrixremote.access.BuyEvent
import app.matrixremote.access.BuyNotice
import app.matrixremote.access.Owned
import app.matrixremote.data.JsonSerializer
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
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class AccessTest {
    @get:Rule val tmp = TemporaryFolder()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var now = 1_800_000_000_000L
    private val api = FakeApi { now }
    private val store = FakeStore()
    private val data by lazy { DataStoreFactory.create(JsonSerializer(AccessData.serializer(), AccessData()), scope = scope) { File(tmp.root, "a.json") } }

    @After fun stop() = scope.cancel()

    private fun manager(server: AccessApi? = api, device: String = "me", emitter: Boolean = true) =
        AccessManager(data, server, store, device, 3, emitter, scope) { now }

    private suspend fun current() = Access.of(data.data.first(), now, 3)
    private suspend fun AccessManager.started() = apply { withTimeout(5_000) { state.first { it != null } } }

    @Test fun trialNeedsTheServerOnceAndNeverStartsLocally() = runBlocking {
        api.online = false
        val m = manager().started()
        m.sync()
        assertEquals(Access.NeedsInternet, current())
        m.restore()
        withTimeout(5_000) { m.notice.first { it == BuyNotice.OFFLINE } }
        api.online = true
        m.sync()
        assertEquals(24 * HOUR, assertIs<Access.Trial>(current()).leftMs)
        // مسح بيانات التطبيق بلا إنترنت لا يعطي يومًا جديدًا، ومع الإنترنت يرجع لنفس التجربة.
        now += 25 * HOUR
        api.online = false
        data.updateData { AccessData() }
        m.sync()
        assertEquals(Access.NeedsInternet, current())
        api.online = true
        m.sync()
        assertEquals(Access.Expired, current())
    }

    @Test fun trialIsOneDayThenExpiresWithNoServer() = runBlocking {
        manager().started().sync()
        api.online = false
        assertEquals(24 * HOUR, assertIs<Access.Trial>(current()).leftMs)
        now += 24 * HOUR - 1
        assertTrue(current().canSend)
        now += 1
        assertEquals(Access.Expired, current())
    }

    @Test fun movingTheClockBackDoesNotExtendTheTrial() = runBlocking {
        val m = manager().started()
        m.sync()
        api.online = false
        now += 23 * HOUR
        m.sync()
        now -= 20 * HOUR
        assertEquals(HOUR, assertIs<Access.Trial>(current()).leftMs)
    }

    @Test fun wrongPhoneClockIsCorrectedByTheServer() = runBlocking {
        val real = now
        now += 400 * 24 * HOUR
        val m = manager(FakeApi { real }).started()
        m.sync()
        assertEquals(24 * HOUR, assertIs<Access.Trial>(current()).leftMs)
    }

    @Test fun reinstallKeepsTheOldTrial() = runBlocking {
        api.trialEnds = now - HOUR
        val m = manager().started()
        assertEquals(Access.NeedsInternet, current())
        m.sync()
        assertEquals(Access.Expired, current())
    }

    @Test fun backupFromAnotherPhoneIsNotTrusted() = runBlocking {
        data.updateData { AccessData("other", now, ownedInPlay = true) }
        val m = manager().started()
        assertEquals(Access.NeedsInternet, m.state.value)
        assertFalse(data.data.first().ownedInPlay)
    }

    @Test fun purchaseOpensAccess() = runBlocking {
        api.trialEnds = now - HOUR
        store.has = listOf(Owned("token", false))
        manager().started().sync()
        assertIs<Access.Subscribed>(current())
        assertTrue(store.acknowledged.isEmpty(), "السيرفر هو اللي بيأكد الشراء")
    }

    @Test fun paidUserIsNotLockedOutWhenServerIsDown() = runBlocking {
        api.online = false
        store.has = listOf(Owned("token", false))
        manager().started().sync()
        now += 48 * HOUR
        assertIs<Access.Subscribed>(current())
        assertEquals(listOf("token"), store.acknowledged)
    }

    @Test fun refusedTokenOpensNothing() = runBlocking {
        api.trialEnds = now - HOUR
        store.has = listOf(Owned("invented", true))
        manager().started().sync()
        assertEquals(Access.Expired, current())
        assertEquals(listOf("purchase", "session"), api.calls)
    }

    @Test fun subscriptionEndsWhenPlayNoLongerHasIt() = runBlocking {
        store.has = listOf(Owned("token", true))
        val m = manager().started()
        m.sync()
        now += 31 * 24 * HOUR
        assertIs<Access.Subscribed>(current(), "قد يكون اتجدد والموبايل بلا إنترنت")
        store.has = emptyList()
        m.sync()
        assertEquals(Access.Expired, current())
    }

    @Test fun storeNotAnsweringChangesNothing() = runBlocking {
        store.has = listOf(Owned("token", true))
        val m = manager().started()
        m.sync()
        store.has = null
        api.online = false
        m.sync()
        assertIs<Access.Subscribed>(current())
        assertTrue(data.data.first().ownedInPlay)
    }

    @Test fun restoreSaysWhy() = runBlocking {
        api.trialEnds = now - HOUR
        val m = manager().started()
        m.sync()
        now += 1
        m.restore()
        withTimeout(5_000) { m.notice.first { it == BuyNotice.NOTHING_TO_RESTORE } }
        api.online = false
        m.restore()
        withTimeout(5_000) { m.notice.first { it == BuyNotice.OFFLINE } }
        Unit
    }

    @Test fun alreadyOwnedOpensAccessInsteadOfFailing() = runBlocking {
        api.trialEnds = now - HOUR
        val m = manager().started()
        m.sync()
        store.has = listOf(Owned("token", true))
        withTimeout(5_000) { store.events.subscriptionCount.first { it > 0 } }
        store.events.emit(BuyEvent.AlreadyOwned)
        withTimeout(5_000) { m.state.first { it is Access.Subscribed } }
        assertEquals(null, m.notice.value)
    }

    @Test fun oldVersionIsAskedToUpdate() = runBlocking {
        api.minVersion = 4
        manager().started().sync()
        assertEquals(Access.UpdateNeeded, current())
    }

    @Test fun noServerOrNoEmitterMeansNothingIsSold() = runBlocking {
        for (m in listOf(manager(server = null), manager(emitter = false))) {
            assertFalse(m.enforced)
            assertEquals(Access.Open, m.state.value)
            m.onOpen()
        }
        assertTrue(api.calls.isEmpty())
    }

    /** اشتراك موقوف أو مسترد: السيرفر يقول منتهي وتاريخه لسه جاي. */
    @Test fun expiredOnTheServerIsNeverATrial() = runBlocking {
        val m = manager().started()
        m.sync()
        data.updateData { it.copy(server = it.server!!.copy(status = "expired", accessUntil = now + 20 * 24 * HOUR)) }
        assertEquals(Access.Expired, current())
    }

    @Test fun aPurchaseThePlayListDoesNotShowYetStillOpens() = runBlocking {
        api.trialEnds = now - 1
        val m = manager().started()
        store.has = emptyList()
        m.sync(Owned("token", false))
        assertIs<Access.Subscribed>(current())
        Unit
    }
}
