import { action, api, badge, day, DEVICE, h, KIND, ltr, moment, num, session, STATE, STATUS, table, toast } from './ui.js'
import { content, library, publishBar, remote, texts } from './content.js'

const root = document.getElementById('app')

// ---------- الدخول ----------

function login() {
  const pass = h('input', { type: 'password', id: 'pass', autocomplete: 'current-password', required: true })
  const error = h('p', { className: 'error', role: 'alert' })
  const go = h('button', { className: 'main' }, 'دخول')
  root.replaceChildren(h('form', { className: 'login card', onsubmit: async (e) => {
    e.preventDefault()
    go.disabled = true
    error.textContent = ''
    try { await api('login', 'POST', { password: pass.value }); show() } catch (x) { error.textContent = x.message; pass.select() } finally { go.disabled = false }
  } }, h('img', { src: '/icon.svg', alt: '', width: 52, height: 52 }), h('h1', {}, 'لوحة التحكم'), h('label', { htmlFor: 'pass' }, 'كلمة السر'), pass, error, go))
  pass.focus()
}

// ---------- الرسم ----------

/** أعمدة يومية لسلسلة واحدة. الوقت من الشمال لليمين حتى في الواجهة العربية. */
function columns(title, series, key) {
  const W = 640, H = 200, L = 34, B = 24, T = 14
  const max = Math.max(4, ...series.map((s) => s[key]))
  const step = [1, 2, 5].flatMap((m) => [1, 10, 100, 1e3, 1e4, 1e5, 1e6].map((p) => m * p)).sort((a, b) => a - b).find((s) => max / s <= 4)
  const top = Math.ceil(max / step) * step
  const y = (v) => T + (H - T - B) * (1 - v / top)
  const slot = (W - L) / series.length
  const w = Math.min(24, slot - 2)
  const tip = h('div', { className: 'tip', hidden: true })
  const label = (iso) => new Date(iso).toLocaleDateString('ar-EG-u-nu-latn', { day: 'numeric', month: 'short', timeZone: 'UTC' })
  const svg = h('svg', { viewBox: `0 0 ${W} ${H}`, role: 'img', 'aria-label': `${title}: ${num.format(series.reduce((a, s) => a + s[key], 0))} في ${series.length} يوم` })
  for (let v = 0; v <= top; v += step) {
    svg.append(h('line', { x1: L, x2: W, y1: y(v), y2: y(v), class: 'grid' }), h('text', { x: L - 8, y: y(v) + 4, class: 'tick', 'text-anchor': 'end' }, num.format(v)))
  }
  const every = Math.ceil(series.length / (innerWidth < 700 ? 4 : 6))
  series.forEach((s, i) => {
    const x = L + i * slot + (slot - w) / 2, v = s[key], r = Math.min(4, w / 2, H - B - y(v))
    if (v > 0) svg.append(h('path', { class: 'col', d: `M${x} ${H - B}V${y(v) + r}q0 ${-r} ${r} ${-r}h${w - 2 * r}q${r} 0 ${r} ${r}V${H - B}z` }))
    if (i % every === 0) svg.append(h('text', { x: x + w / 2, y: H - 6, class: 'tick', 'text-anchor': 'middle' }, label(s.day)))
    // منطقة اللمس بطول الرسم كله، أوسع من العمود.
    const show = () => {
      tip.hidden = false
      tip.replaceChildren(h('b', {}, num.format(v)), ` ${label(s.day)}`)
      tip.style.left = `${Math.min(88, Math.max(12, ((x + w / 2) / W) * 100))}%`
    }
    svg.append(h('rect', { x: L + i * slot, y: 0, width: slot, height: H - B, class: 'hit', onpointerenter: show, onpointerdown: show }))
  })
  const plot = h('div', { className: 'plot', dir: 'ltr', onpointerleave: () => { tip.hidden = true } }, svg, tip)
  return h('section', { className: 'card' }, h('h2', {}, title), plot, h('details', {}, h('summary', {}, 'اعرضها كجدول'),
    table(['اليوم', title], [...series].reverse().map((s) => [label(s.day), num.format(s[key])]))))
}

// ---------- الصفحات ----------

let days = 30
async function overview() {
  const d = await api(`overview?days=${days}`)
  const tile = (label, value, note) => h('div', { className: 'card tile' }, h('span', {}, label), h('strong', {}, num.format(value)), note && h('small', {}, note))
  const tried = d.total ? `${Math.round((d.counts.subscribed / d.total) * 100)}% من كل الأجهزة` : ''
  return [
    h('div', { className: 'tiles' }, tile('مشتركين', d.counts.subscribed, tried), tile('في التجربة دلوقتي', d.counts.trial), tile('التجربة خلصت من غير اشتراك', d.counts.expired),
      tile('مجاني منك', d.counts.granted), tile('كل الأجهزة', d.total)),
    h('div', { className: 'seg', role: 'group', 'aria-label': 'المدة' }, [7, 30, 90].map((n) => h('button', { 'aria-pressed': String(days === n), onclick: () => { days = n; show() } }, n === 7 ? '7 أيام' : `${n} يوم`))),
    h('div', { className: 'two' }, columns('أجهزة جديدة', d.series, 'added'), columns('أجهزة فتحت التطبيق', d.series, 'active')),
    h('section', { className: 'card' }, h('h2', {}, 'الاشتراكات السارية حسب الخطة'), d.plans.length
      ? table(['الخطة', 'سارية', 'هتتجدد'], d.plans.map((p) => [ltr(p.plan || '—'), num.format(p.n), num.format(p.renewing)]))
      : h('p', { className: 'soft' }, 'لسه مفيش اشتراكات. الأرقام المالية نفسها في Play Console.')),
  ]
}

let filter = { q: '', status: '' }
async function devices() {
  const body = h('tbody')
  const more = h('div')
  const row = (d) => h('tr', { className: 'link', tabIndex: 0, onclick: () => { location.hash = `device/${d.id}` }, onkeydown: (e) => { if (e.key === 'Enter') location.hash = `device/${d.id}` } },
    h('td', {}, ltr(d.support_code)), h('td', {}, badge(d.status)), h('td', {}, day(d.created_at)), h('td', {}, moment(d.last_seen_at)))
  let run = 0
  async function load(offset = 0) {
    const mine = ++run
    const r = await api(`devices?${new URLSearchParams({ ...filter, offset })}`)
    if (mine !== run) return
    if (offset === 0) body.replaceChildren()
    body.append(...r.devices.map(row))
    if (!body.children.length) body.append(h('tr', {}, h('td', { colSpan: 4, className: 'soft' }, filter.q || filter.status ? 'مفيش جهاز مطابق.' : 'لسه مفيش أجهزة. أول ما حد يفتح التطبيق هيظهر هنا.')))
    more.replaceChildren(...(r.next === null ? [] : [action('اعرض أكتر', () => load(r.next))]))
  }
  let timer
  const search = h('input', { type: 'search', value: filter.q, placeholder: 'كود الدعم', 'aria-label': 'كود الدعم', oninput: () => {
    clearTimeout(timer)
    timer = setTimeout(() => { filter.q = search.value; load().catch((e) => toast(e.message, true)) }, 250)
  } })
  const status = h('select', { 'aria-label': 'الحالة', onchange: () => { filter.status = status.value; load().catch((e) => toast(e.message, true)) } },
    h('option', { value: '' }, 'كل الحالات'), Object.entries(STATUS).map(([k, v]) => h('option', { value: k, selected: filter.status === k }, v)))
  await load()
  return [h('div', { className: 'filters' }, search, status), h('section', { className: 'card' }, h('div', { className: 'scroll' }, h('table', {},
    h('thead', {}, h('tr', {}, ['كود الدعم', 'الحالة', 'أول فتح', 'آخر ظهور'].map((x) => h('th', { scope: 'col' }, x)))), body)), more)]
}

const eventRows = (events, code) => events.map((e) => [moment(e.at), KIND[e.kind] ?? e.kind, ...(code ? [e.support_code ? ltr(e.support_code) : ''] : []), ltr(e.detail)])

async function device(id) {
  const { device: d, status, accessUntil, purchases, events } = await api(`devices/${id}`)
  const n = h('input', { type: 'number', min: 1, max: 3650, value: 30, id: 'days' })
  const done = (t) => { toast(t); return show() }
  const fact = (k, v) => h('div', {}, h('dt', {}, k), h('dd', {}, v))
  return [
    h('a', { href: '#devices', className: 'back' }, 'رجوع للأجهزة'),
    h('section', { className: 'card' }, h('h2', {}, ltr(d.support_code), ' ', badge(status)), h('dl', { className: 'facts' },
      fact(status === 'expired' ? 'انتهى في' : 'شغال لحد', moment(accessUntil)), fact('أول فتح', moment(d.created_at)), fact('آخر ظهور', moment(d.last_seen_at)),
      fact('انتهاء التجربة', moment(d.trial_ends_at)), fact('إصدار التطبيق', num.format(d.app_version)))),
    h('section', { className: 'card' }, h('h2', {}, 'وصول مجاني'), h('div', { className: 'line' }, h('label', { htmlFor: 'days' }, 'عدد الأيام'), n,
      action('فعّل', async () => { await api(`devices/${id}/grant`, 'POST', { days: Number(n.value) }); await done('اتفعّل الوصول المجاني.') }, 'main'),
      (status === 'granted' || status === 'trial') && action('أوقف المجاني', async () => {
        if (!confirm('توقف الوصول المجاني للجهاز ده دلوقتي؟')) return
        await api(`devices/${id}/revoke`, 'POST', {}); await done('اتوقف الوصول المجاني.')
      }))),
    h('section', { className: 'card' }, h('h2', {}, 'الاشتراكات'), purchases.length
      ? [table(['الخطة', 'الحالة', 'لحد', 'تجديد'], purchases.map((p) => [ltr(`${p.product_id} ${p.base_plan}${p.is_test ? ' (test)' : ''}`), STATE[p.state] ?? p.state, moment(p.expires_at), p.auto_renew ? 'أيوه' : 'لأ'])),
        action('راجع الحالة مع Google', async () => { await api(`devices/${id}/recheck`, 'POST', {}); await done('اتحدّثت الحالة.') })]
      : h('p', { className: 'soft' }, 'مفيش اشتراك على الجهاز ده.')),
    h('section', { className: 'card' }, h('h2', {}, 'السجل'), table(['الوقت', 'الحدث', 'تفاصيل'], eventRows(events))),
    h('section', { className: 'card' }, h('h2', {}, 'حذف بيانات الجهاز'), h('p', { className: 'soft' }, 'لطلبات الخصوصية. لو الجهاز فتح التطبيق تاني هيتسجل من جديد.'),
      action('احذف البيانات', async () => {
        if (!confirm(`تحذف بيانات ${d.support_code}؟ مفيش رجوع بعد الحذف.`)) return
        await api(`devices/${id}`, 'DELETE'); toast('اتحذفت البيانات.'); location.hash = 'devices'
      }, 'danger')),
  ]
}

async function log() {
  const { events } = await api('events')
  return [h('section', { className: 'card' }, h('h2', {}, 'آخر 100 حدث'), events.length ? table(['الوقت', 'الحدث', 'الجهاز', 'تفاصيل'], eventRows(events, true)) : h('p', { className: 'soft' }, 'لسه مفيش أحداث.'))]
}

async function results() {
  const { results: all } = await api('results')
  if (!all.length) return [h('section', { className: 'card' }, h('h2', {}, 'نتائج الريموتات'), h('p', { className: 'soft' }, 'لسه مفيش نتائج. بتيجي من الناس اللي وافقت تبعت نتيجة التجربة.'))]
  const brands = new Map()
  for (const r of all) {
    const k = `${r.kind}|${r.brand}`
    const b = brands.get(k) ?? { kind: r.kind, brand: r.brand, worked: 0, failed: 0 }
    b.worked += r.worked
    b.failed += r.failed
    brands.set(k, b)
  }
  const missing = [...brands.values()].filter((b) => !b.worked).sort((a, b) => b.failed - a.failed)
  const name = (r) => [DEVICE[r.kind] ?? r.kind, ltr(r.brand)]
  return [
    h('section', { className: 'card' }, h('h2', {}, 'ماركات اتجرّبت ومفيش ريموت اشتغل'), missing.length
      ? table(['النوع', 'الماركة', 'تجارب فاشلة'], missing.slice(0, 50).map((b) => [...name(b), num.format(b.failed)]))
      : h('p', { className: 'soft' }, 'كل ماركة اتجرّبت لقت ريموت شغال.')),
    h('section', { className: 'card' }, h('h2', {}, 'كل الريموتات'),
      table(['النوع', 'الماركة', 'الريموت', 'اشتغل', 'مشتغلش'], all.map((r) => [...name(r), ltr(r.remote), num.format(r.worked), num.format(r.failed)]))),
  ]
}

async function settings() {
  const c = await api('config')
  const field = (id, label, hint, props) => {
    const input = h('input', { id, ...props })
    return [input, h('div', { className: 'field' }, h('label', { htmlFor: id }, label), input, h('small', {}, hint))]
  }
  const [trial, trialRow] = field('trial', 'مدة التجربة بالساعات', 'بتتطبق على الأجهزة الجديدة بس. لو غيّرتها، عدّل "يوم مجاني" في نصوص الموقع كمان.', { type: 'number', min: 0, max: 720, value: c.trialHours, required: true })
  const [version, versionRow] = field('version', 'أقل إصدار مسموح', 'رقم versionCode. الأقدم منه هيتطلب منه يحدّث. 0 يعني كله مسموح.', { type: 'number', min: 0, value: c.minVersion, required: true })
  const [email, emailRow] = field('email', 'إيميل الدعم', 'بيظهر في الموقع وفي التطبيق لكل الناس.', { type: 'email', value: c.supportEmail, dir: 'ltr' })
  const iso = (ms) => new Date(ms - new Date(ms).getTimezoneOffset() * 60_000).toISOString().slice(0, 16)
  const [free, freeRow] = field('free', 'التطبيق مجاني للكل لحد', 'لعرض أو مناسبة. سيبها فاضية لو مفيش. المشتركين مش بيتأثروا.', { type: 'datetime-local', value: c.freeUntil > Date.now() ? iso(c.freeUntil) : '' })
  const [play, playRow] = field('play', 'رابط التطبيق في المتجر', 'بيظهر كزرار التحميل في الموقع. فاضي يعني "قريبًا".', { type: 'url', value: c.playUrl, dir: 'ltr', placeholder: 'https://play.google.com/store/apps/details?id=app.irremote.control' })
  const save = h('button', { className: 'main' }, 'احفظ')
  const check = (ok, text) => h('li', { className: ok ? 'ok' : 'no' }, h('b', {}, ok ? 'جاهز: ' : 'ناقص: '), text)
  return [
    h('form', { className: 'card', onsubmit: async (e) => {
      e.preventDefault()
      save.disabled = true
      try {
        await api('config', 'PUT', { trialHours: Number(trial.value), minVersion: Number(version.value), supportEmail: email.value.trim(), playUrl: play.value.trim(), freeUntil: free.value ? new Date(free.value).getTime() : 0 })
        toast('اتحفظ.')
      } catch (x) { toast(x.message, true) } finally { save.disabled = false }
    } }, h('h2', {}, 'إعدادات التطبيق'), trialRow, freeRow, versionRow, emailRow, playRow, save),
    h('section', { className: 'card' }, h('h2', {}, 'ربط Google Play'), h('ul', { className: 'checks' },
      check(c.setup.google, 'حساب خدمة Google لفحص الاشتراكات (GOOGLE_SERVICE_ACCOUNT)'), check(c.setup.rtdn, 'مفتاح إشعارات الاشتراكات (RTDN_KEY)'),
      check(c.setup.playUrl, 'رابط التطبيق في المتجر '), check(!!c.supportEmail, 'إيميل الدعم'))),
    action('خروج', async () => { await api('logout', 'POST', {}); login() }),
  ]
}

const TABS = [['overview', 'نظرة عامة', overview], ['devices', 'الأجهزة', devices], ['library', 'الريموتات', library], ['content', 'المحتوى', content], ['texts', 'النصوص', texts], ['results', 'النتايج', results], ['events', 'السجل', log], ['settings', 'الإعدادات', settings]]
let current = 0
async function show() {
  const [name, id] = location.hash.slice(1).split('/')
  const tab = name === 'device' ? 'devices' : name === 'remote' ? 'library' : TABS.some((t) => t[0] === name) ? name : 'overview'
  const mine = ++current
  let page
  try {
    page = await (name === 'device' && id ? device(id) : name === 'remote' && id ? remote(id) : TABS.find((t) => t[0] === tab)[2]())
  } catch (e) {
    if (document.querySelector('.login')) return
    page = [h('div', { className: 'card' }, h('p', { className: 'error' }, e.message), action('جرّب تاني', show))]
  }
  if (mine !== current) return
  root.replaceChildren(...[h('header', {}, h('div', { className: 'brand' }, h('img', { src: '/icon.svg', alt: '', width: 32, height: 32 }), ltr('Remote Control')),
    h('nav', {}, TABS.map(([k, label]) => h('a', { href: `#${k}`, 'aria-current': k === tab ? 'page' : null }, label)))), h('main', {}, page), ['content', 'texts', 'library'].includes(name) && publishBar(show)].filter(Boolean))
  document.querySelector('nav [aria-current]')?.scrollIntoView({ block: 'nearest', inline: 'center' })
}
session.expired = login
addEventListener('hashchange', () => { scrollTo(0, 0); show() })
show()
