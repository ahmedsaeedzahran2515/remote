package app.matrixremote.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.matrixremote.BuildConfig
import app.matrixremote.R
import app.matrixremote.access.Access
import app.matrixremote.access.AccessManager
import app.matrixremote.access.BuyNotice
import app.matrixremote.access.Offers
import app.matrixremote.access.PlayStore
import app.matrixremote.data.ContentManager
import app.matrixremote.data.Language
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
private fun periodName(iso: String): String = when (iso) {
    "P1W" -> stringResource(R.string.period_week)
    "P1M" -> stringResource(R.string.period_month)
    "P3M" -> stringResource(R.string.period_3_months)
    "P6M" -> stringResource(R.string.period_6_months)
    "P1Y" -> stringResource(R.string.period_year)
    else -> iso
}

@Composable
private fun planName(iso: String): String = when (iso) {
    "P1W" -> stringResource(R.string.plan_week)
    "P1M" -> stringResource(R.string.plan_month)
    "P1Y" -> stringResource(R.string.plan_year)
    else -> periodName(iso)
}

/** الرقم نص حتى يظهر 24 لا ٢٤ كباقي التطبيق. تقريب لفوق: في أول التجربة "24 ساعة" لا "23". */
@Composable
private fun leftText(ms: Long): String {
    val minutes = ((ms + 59_999) / 60_000).toInt()
    val hours = (minutes + 59) / 60
    return if (minutes < 60) pluralStringResource(R.plurals.minutes, minutes, minutes.toString()) else pluralStringResource(R.plurals.hours, hours, hours.toString())
}

private fun locale(language: Language) = if (language == Language.AR) Locale.forLanguageTag("ar-EG-u-nu-latn") else Locale.ENGLISH

private fun date(ms: Long, language: Language): String = DateFormat.getDateInstance(DateFormat.MEDIUM, locale(language)).format(Date(ms))

fun dateTime(ms: Long, language: Language): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale(language)).format(Date(ms))

/** سطر واحد يوصف الحالة، للإعدادات ولشاشة الاشتراك. */
@Composable
fun accessText(a: Access, language: Language): String = when (a) {
    Access.Open -> stringResource(R.string.access_open)
    is Access.Trial -> stringResource(R.string.access_trial, leftText(a.leftMs))
    is Access.Subscribed -> when {
        a.until == 0L -> stringResource(R.string.access_subscribed)
        a.autoRenew -> stringResource(R.string.access_renews, date(a.until, language))
        else -> stringResource(R.string.access_ends, date(a.until, language))
    }
    is Access.Granted -> stringResource(R.string.access_granted, date(a.until, language))
    Access.Expired -> stringResource(R.string.access_expired)
    Access.UpdateNeeded -> stringResource(R.string.update_title)
    Access.NeedsInternet -> stringResource(R.string.net_title)
}

fun openLink(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: ActivityNotFoundException) {
        android.widget.Toast.makeText(context, url, android.widget.Toast.LENGTH_LONG).show()
    }
}

fun sitePage(page: String, language: Language) = BuildConfig.API_BASE + (if (language == Language.AR) "/ar/" else "/") + page

@Composable
fun PaywallScreen(access: AccessManager, content: ContentManager, language: Language, onBack: (() -> Unit)?, onDevices: () -> Unit, onSettings: () -> Unit) {
    val state by access.state.collectAsStateWithLifecycle()
    val offers by access.store.offers.collectAsStateWithLifecycle()
    val notice by access.notice.collectAsStateWithLifecycle()
    val busy by access.busy.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(access) { if (access.enforced) access.store.loadOffers() }
    val a = state ?: return

    Page(stringResource(R.string.subscription), onBack) {
        if (a == Access.UpdateNeeded) {
            Hero(stringResource(R.string.update_title), stringResource(R.string.update_body))
            Primary(stringResource(R.string.update_action), Modifier.testTag("update")) {
                openLink(context, "https://play.google.com/store/apps/details?id=${context.packageName}")
            }
            Secondary(stringResource(R.string.profiles), onClick = onDevices)
            return@Page
        }
        if (a == Access.NeedsInternet) {
            IconTile(R.drawable.ic_wifi, active = true, size = 64.dp)
            Hero(stringResource(R.string.net_title), stringResource(R.string.net_body))
            if (notice == BuyNotice.OFFLINE && !busy) ErrorText(stringResource(R.string.pay_offline), Modifier.testTag("notice"))
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            Primary(stringResource(R.string.net_retry), Modifier.testTag("net_retry"), enabled = !busy) { access.restore() }
            if (onBack == null) Secondary(stringResource(R.string.settings), onClick = onSettings)
            return@Page
        }
        if (onBack == null) AnnouncementCard(content, access, language)
        IconTile(R.drawable.ic_remote, active = true, size = 64.dp)
        Hero(stringResource(if (a is Access.Subscribed) R.string.pay_thanks else R.string.pay_title), accessText(a, language))
        if (a is Access.Subscribed) {
            Primary(stringResource(R.string.pay_manage), Modifier.testTag("manage")) {
                openLink(context, "https://play.google.com/store/account/subscriptions?sku=${PlayStore.PRODUCT}&package=${context.packageName}")
            }
            return@Page
        }
        Block {
            for (line in listOf(R.string.pay_1, R.string.pay_2, R.string.pay_3)) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(painterResource(R.drawable.ic_check), null, tint = MaterialTheme.colorScheme.primary)
                Text(stringResource(line), style = MaterialTheme.typography.bodyLarge)
            }
        }
        if (!access.enforced) {
            Note(stringResource(R.string.pay_not_in_this_build))
            return@Page
        }
        when (val o = offers) {
            Offers.Loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
            Offers.Unavailable -> {
                ErrorText(stringResource(R.string.pay_unavailable), Modifier.testTag("store_unavailable"))
                Secondary(stringResource(R.string.retry)) { scope.launch { access.store.loadOffers() } }
            }
            is Offers.Ready -> {
                val plan = o.plans.firstOrNull { it.id == picked } ?: o.plans.first()
                Column(Modifier.selectableGroup(), Arrangement.spacedBy(10.dp)) {
                    for (p in o.plans) Surface(
                        { picked = p.id }, Modifier.fillMaxWidth().testTag("plan_${p.id}").semantics { selected = p == plan; role = Role.RadioButton },
                        shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.5.dp, if (p == plan) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Row(Modifier.heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                            RadioButton(p == plan, null)
                            Text(planName(p.period), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            Text(p.price, style = MaterialTheme.typography.titleLarge)
                        }
                    }
                }
                Primary(stringResource(R.string.pay_buy), Modifier.testTag("buy"), enabled = !busy) { activity?.let { access.buy(it, plan) } }
                Note(stringResource(R.string.pay_terms, plan.price, periodName(plan.period)))
            }
        }
        notice?.let {
            ErrorText(
                stringResource(
                    when (it) {
                        BuyNotice.PENDING -> R.string.pay_pending
                        BuyNotice.FAILED -> R.string.pay_failed
                        BuyNotice.NOTHING_TO_RESTORE -> R.string.pay_nothing
                        BuyNotice.OFFLINE -> R.string.pay_offline
                    },
                ),
                Modifier.testTag("notice"),
            )
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Secondary(stringResource(R.string.pay_restore), Modifier.testTag("restore"), enabled = !busy) { access.restore() }
        if (onBack == null) {
            // المنتهي لا يخسر ريموتاته: يقدر يشوفها ويصدّرها.
            Secondary(stringResource(R.string.pay_devices), Modifier.testTag("pay_devices"), onClick = onDevices)
            Secondary(stringResource(R.string.settings), onClick = onSettings)
        }
        Row {
            TextButton({ openLink(context, sitePage("terms", language)) }) { Text(stringResource(R.string.terms)) }
            TextButton({ openLink(context, sitePage("privacy", language)) }) { Text(stringResource(R.string.privacy)) }
        }
    }
}

/** رسالة من لوحة التحكم: عرض أو تنبيه. تختفي لما المستخدم يقفلها. */
@Composable
fun AnnouncementCard(content: ContentManager, access: AccessManager, language: Language) {
    val cache by content.state.collectAsStateWithLifecycle()
    val state by access.state.collectAsStateWithLifecycle()
    val m = content.announcement(cache, state) ?: return
    val context = LocalContext.current
    Block(Modifier.testTag("announcement")) {
        Heading(m.title.of(language))
        if (m.body.of(language).isNotEmpty()) Note(m.body.of(language))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (m.url.startsWith("https://")) TextButton({ openLink(context, m.url) }, Modifier.testTag("announcement_open")) { Text(m.button.of(language)) }
            TextButton({ content.dismiss(m.id) }, Modifier.testTag("announcement_close")) { Text(stringResource(R.string.dismiss)) }
        }
    }
}
