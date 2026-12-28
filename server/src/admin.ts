import { type Context, Hono } from 'hono'
import { deleteCookie, getCookie, setCookie } from 'hono/cookie'
import { type Device, purchasesOf, refresh, statusOf } from './access.ts'
import { BadCodes, parseRemote } from './codes.ts'
import { AC_PROTOCOLS, BadContent, bumpLibrary, checkContent, EMPTY, FEATURES, httpsUrl, KINDS, publish, readContent } from './content.ts'
import { DAY, type Env, hex, logEvent, readConfig, sameSecret, sha256 } from './env.ts'
import { siteTexts } from './pages.ts'

type C = Context<{ Bindings: Env }>
const COOKIE = 'rc_admin'
const SESSION = 12 * 60 * 60_000
const MAX_FAILURES = 5
const WINDOW = 15 * 60_000
const MIN_PASSWORD = 12

/** توقيع الجلسة مشتق من كلمة السر، فتغييرها يخرج كل الجلسات. */
async function sign(env: Env, text: string): Promise<string> {
  const key = await crypto.subtle.importKey('raw', new TextEncoder().encode(`rc-admin-session:${env.ADMIN_PASSWORD}`), { name: 'HMAC', hash: 'SHA-256' }, false, ['sign'])
  return hex(await crypto.subtle.sign('HMAC', key, new TextEncoder().encode(text)))
}

async function isAdmin(c: C): Promise<boolean> {
  const [until, mac] = (getCookie(c, COOKIE) ?? '').split('.')
  if (!until || !mac || !c.env.ADMIN_PASSWORD || !(Number(until) > Date.now())) return false
  return sameSecret(mac, await sign(c.env, until))
}

export const admin = new Hono<{ Bindings: Env }>()

admin.use(async (c, next) => {
  c.header('cache-control', 'no-store')
  // الكوكي SameSite=Strict، وهذا فحص إضافي ضد طلب من موقع آخر.
  if (c.req.method !== 'GET' && c.req.header('origin') !== new URL(c.req.url).origin) return c.json({ error: 'bad_origin' }, 403)
  if (c.req.path.endsWith('/login') || (await isAdmin(c))) return next()
  return c.json({ error: 'unauthorized' }, 401)
})

const body = async (c: C): Promise<Record<string, unknown>> => {
  const b = await c.req.json().catch(() => null)
  return b && typeof b === 'object' ? (b as Record<string, unknown>) : {}
}

admin.post('/login', async (c) => {
  if (!c.env.ADMIN_PASSWORD || c.env.ADMIN_PASSWORD.length < MIN_PASSWORD) return c.json({ error: 'not_configured' }, 503)
  const ip = await sha256(`${c.req.header('cf-connecting-ip') ?? ''}|${c.env.ADMIN_PASSWORD}`)
  const now = Date.now()
  const failures = await c.env.DB.prepare('SELECT COUNT(*) AS n FROM login_failures WHERE ip_hash = ? AND at > ?').bind(ip, now - WINDOW).first<{ n: number }>()
  if (failures!.n >= MAX_FAILURES) return c.json({ error: 'too_many' }, 429)
  const { password } = await body(c)
  if (typeof password !== 'string' || !(await sameSecret(password, c.env.ADMIN_PASSWORD))) {
    await c.env.DB.batch([
      c.env.DB.prepare('INSERT INTO login_failures (ip_hash, at) VALUES (?, ?)').bind(ip, now),
      logEvent(c.env.DB, now, 'login_failed', null),
    ])
    return c.json({ error: 'wrong_password' }, 401)
  }
  const until = String(now + SESSION)
  setCookie(c, COOKIE, `${until}.${await sign(c.env, until)}`, { httpOnly: true, secure: true, sameSite: 'Strict', path: '/admin', maxAge: SESSION / 1000 })
  await logEvent(c.env.DB, now, 'login', null).run()
  return c.json({ ok: true })
})

admin.post('/logout', (c) => {
  deleteCookie(c, COOKIE, { path: '/admin', secure: true })
  return c.json({ ok: true })
})

/** نفس ترتيب statusOf، داخل SQL حتى يعمل العد والفلترة على كل الأجهزة. ?1 هو الوقت الحالي. */
const STATUS = `CASE
  WHEN EXISTS (SELECT 1 FROM purchase_devices l JOIN purchases p ON p.token_hash = l.token_hash
               WHERE l.device_id = d.id AND p.expires_at > ?1 AND p.state IN ('ACTIVE', 'IN_GRACE_PERIOD', 'CANCELED')) THEN 'subscribed'
  WHEN d.granted_until > ?1 THEN 'granted'
  WHEN d.trial_ends_at > ?1 THEN 'trial'
  ELSE 'expired' END`

admin.get('/overview', async (c) => {
  const now = Date.now()
  const days = Math.min(90, Math.max(7, Number(c.req.query('days')) || 30))
  const db = c.env.DB
  const first = new Date(now - (days - 1) * DAY).toISOString().slice(0, 10)
  const [statuses, series, plans] = await db.batch([
    db.prepare(`SELECT ${STATUS} AS status, COUNT(*) AS n FROM devices d GROUP BY 1`).bind(now),
    db.prepare('SELECT * FROM daily WHERE day >= ? ORDER BY day').bind(first),
    db.prepare("SELECT base_plan AS plan, SUM(auto_renew) AS renewing, COUNT(*) AS n FROM purchases WHERE expires_at > ? AND is_test = 0 AND state IN ('ACTIVE', 'IN_GRACE_PERIOD', 'CANCELED') GROUP BY 1 ORDER BY 3 DESC").bind(now),
  ])
  const byDay = new Map((series!.results as { day: string; new_devices: number; active_devices: number }[]).map((r) => [r.day, r]))
  const filled = Array.from({ length: days }, (_, i) => {
    const day = new Date(now - (days - 1 - i) * DAY).toISOString().slice(0, 10)
    return { day, added: byDay.get(day)?.new_devices ?? 0, active: byDay.get(day)?.active_devices ?? 0 }
  })
  const counts: Record<string, number> = { trial: 0, subscribed: 0, granted: 0, expired: 0 }
  for (const r of statuses!.results as { status: string; n: number }[]) counts[r.status] = r.n
  return c.json({ counts, total: Object.values(counts).reduce((a, b) => a + b, 0), series: filled, plans: plans!.results })
})

const PAGE = 50
admin.get('/devices', async (c) => {
  const q = (c.req.query('q') ?? '').trim().toUpperCase().slice(0, 20)
  const status = c.req.query('status') ?? ''
  const offset = Math.max(0, Math.floor(Number(c.req.query('offset')) || 0))
  const { results } = await c.env.DB.prepare(
    `SELECT * FROM (SELECT d.id, d.support_code, d.created_at, d.last_seen_at, d.app_version, ${STATUS} AS status FROM devices d WHERE instr(d.support_code, ?2) > 0 OR ?2 = '')
     WHERE status = ?3 OR ?3 = '' ORDER BY created_at DESC, id LIMIT ${PAGE + 1} OFFSET ?4`,
  ).bind(Date.now(), q, status, offset).all()
  return c.json({ devices: results.slice(0, PAGE), next: results.length > PAGE ? offset + PAGE : null })
})

const find = (c: C) => c.env.DB.prepare('SELECT * FROM devices WHERE id = ?').bind(c.req.param('id') ?? '').first<Device>()

admin.get('/devices/:id', async (c) => {
  const d = await find(c)
  if (!d) return c.json({ error: 'not_found' }, 404)
  const purchases = await purchasesOf(c.env.DB, d.id)
  const events = await c.env.DB.prepare('SELECT at, kind, detail FROM events WHERE device_id = ? ORDER BY id DESC LIMIT 50').bind(d.id).all()
  const { status, accessUntil } = statusOf(d, purchases, Date.now())
  // التوكن لا يخرج من السيرفر.
  return c.json({ device: d, status, accessUntil, purchases: purchases.map(({ token: _, ...p }) => p), events: events.results })
})

admin.post('/devices/:id/grant', async (c) => {
  const d = await find(c)
  if (!d) return c.json({ error: 'not_found' }, 404)
  const { days } = await body(c)
  if (typeof days !== 'number' || !Number.isInteger(days) || days < 1 || days > 3650) return c.json({ error: 'bad_days' }, 400)
  const now = Date.now()
  await c.env.DB.batch([
    c.env.DB.prepare('UPDATE devices SET granted_until = ? WHERE id = ?').bind(now + days * DAY, d.id),
    logEvent(c.env.DB, now, 'granted', d.id, `${days} days`),
  ])
  return c.json({ ok: true })
})

/** يوقف الوصول المجاني فقط. الاشتراك المدفوع يُلغى ويُرد من Play Console. */
admin.post('/devices/:id/revoke', async (c) => {
  const d = await find(c)
  if (!d) return c.json({ error: 'not_found' }, 404)
  const now = Date.now()
  await c.env.DB.batch([
    c.env.DB.prepare('UPDATE devices SET granted_until = NULL, trial_ends_at = MIN(trial_ends_at, ?) WHERE id = ?').bind(now, d.id),
    logEvent(c.env.DB, now, 'revoked', d.id),
  ])
  return c.json({ ok: true })
})

admin.post('/devices/:id/recheck', async (c) => {
  const d = await find(c)
  if (!d) return c.json({ error: 'not_found' }, 404)
  try {
    for (const p of await purchasesOf(c.env.DB, d.id)) if (p.state !== 'REPLACED') await refresh(c.env, p.token)
    return c.json({ ok: true })
  } catch (e) {
    return c.json({ error: 'google', detail: String(e) }, 502)
  }
})

/** لطلبات حذف البيانات. */
admin.delete('/devices/:id', async (c) => {
  const d = await find(c)
  if (!d) return c.json({ error: 'not_found' }, 404)
  await c.env.DB.batch([
    c.env.DB.prepare('DELETE FROM purchase_devices WHERE device_id = ?').bind(d.id),
    c.env.DB.prepare('DELETE FROM events WHERE device_id = ?').bind(d.id),
    c.env.DB.prepare('DELETE FROM devices WHERE id = ?').bind(d.id),
    c.env.DB.prepare('DELETE FROM purchases WHERE token_hash NOT IN (SELECT token_hash FROM purchase_devices) AND expires_at < ?').bind(Date.now()),
    logEvent(c.env.DB, Date.now(), 'deleted', null),
  ])
  return c.json({ ok: true })
})

admin.get('/events', async (c) => {
  const { results } = await c.env.DB.prepare(
    'SELECT e.at, e.kind, e.detail, e.device_id, d.support_code FROM events e LEFT JOIN devices d ON d.id = e.device_id ORDER BY e.id DESC LIMIT 100',
  ).all()
  return c.json({ events: results })
})

admin.get('/results', async (c) => {
  const { results } = await c.env.DB.prepare('SELECT * FROM results ORDER BY worked + failed DESC, kind, brand, remote LIMIT 500').all()
  return c.json({ results })
})

admin.get('/config', async (c) =>
  c.json({ ...(await readConfig(c.env.DB)), setup: { google: !!c.env.GOOGLE_SERVICE_ACCOUNT, rtdn: !!c.env.RTDN_KEY, playUrl: !!(c.env.PLAY_URL || (await readConfig(c.env.DB)).playUrl) } }))

admin.put('/config', async (c) => {
  const b = await body(c)
  const { trialHours, minVersion, supportEmail, freeUntil } = b
  if (typeof trialHours !== 'number' || !Number.isInteger(trialHours) || trialHours < 0 || trialHours > 720) return c.json({ error: 'bad_trial' }, 400)
  if (typeof minVersion !== 'number' || !Number.isInteger(minVersion) || minVersion < 0) return c.json({ error: 'bad_version' }, 400)
  if (typeof supportEmail !== 'string' || (supportEmail && !/^[^\s@<>"']{1,64}@[^\s@<>"']{1,190}\.[a-z]{2,}$/i.test(supportEmail))) return c.json({ error: 'bad_email' }, 400)
  if (typeof freeUntil !== 'number' || !Number.isSafeInteger(freeUntil) || freeUntil < 0 || freeUntil > Date.now() + 366 * DAY) return c.json({ error: 'bad_free' }, 400)
  let playUrl: string
  try { playUrl = httpsUrl(b.playUrl, 'playUrl') } catch { return c.json({ error: 'bad_url' }, 400) }
  const set = c.env.DB.prepare('INSERT INTO config (key, value) VALUES (?, ?) ON CONFLICT (key) DO UPDATE SET value = excluded.value')
  await c.env.DB.batch([
    set.bind('trial_hours', String(trialHours)), set.bind('min_version', String(minVersion)), set.bind('support_email', supportEmail),
    set.bind('free_until', String(freeUntil)), set.bind('play_url', playUrl),
    logEvent(c.env.DB, Date.now(), 'config', null, JSON.stringify({ trialHours, minVersion, freeUntil })),
  ])
  return c.json({ ok: true })
})

// ---------- المحتوى ----------

admin.get('/content', async (c) => {
  const versions = await c.env.DB.prepare('SELECT id, at, note FROM content_versions ORDER BY id DESC').all()
  return c.json({ ...(await readContent(c.env.DB)), versions: versions.results, options: { kinds: KINDS, ac: AC_PROTOCOLS, features: FEATURES }, site: siteTexts() })
})

const note = (v: unknown) => (typeof v === 'string' ? v.replace(/\p{C}/gu, ' ').trim().slice(0, 100) : '')

admin.put('/content', async (c) => {
  const b = await body(c)
  try {
    const content = checkContent(b.content)
    if (typeof b.version !== 'number') return c.json({ error: 'bad_request' }, 400)
    if (!(await publish(c.env.DB, b.version, content, note(b.note)))) return c.json({ error: 'conflict' }, 409)
  } catch (e) {
    if (e instanceof BadContent) return c.json({ error: 'bad_content', detail: e.message }, 400)
    throw e
  }
  await logEvent(c.env.DB, Date.now(), 'content', null, note(b.note)).run()
  return c.json({ ok: true, version: (await readContent(c.env.DB)).version })
})

admin.post('/content/restore', async (c) => {
  const { id, version } = await body(c)
  if (typeof id !== 'number' || typeof version !== 'number') return c.json({ error: 'bad_request' }, 400)
  const old = await c.env.DB.prepare('SELECT body FROM content_versions WHERE id = ?').bind(id).first<{ body: string }>()
  if (!old) return c.json({ error: 'not_found' }, 404)
  const text = `رجوع للنسخة ${id}`
  if (!(await publish(c.env.DB, version, { ...EMPTY, ...JSON.parse(old.body) }, text))) return c.json({ error: 'conflict' }, 409)
  await logEvent(c.env.DB, Date.now(), 'content', null, text).run()
  return c.json({ ok: true })
})

// ---------- مكتبة الريموتات ----------

const MAX_REMOTES = 2_000
/** ما يحمّله كل موبايل مرة مع كل تعديل في المكتبة. */
const MAX_LIBRARY_CHARS = 3_000_000

admin.get('/remotes', async (c) => {
  const { results } = await c.env.DB.prepare('SELECT id, kind, brand, model, buttons, enabled, updated_at FROM remotes ORDER BY updated_at DESC, id DESC').all()
  return c.json({ remotes: results })
})

admin.get('/remotes/:id', async (c) => {
  const r = await c.env.DB.prepare('SELECT id, kind, brand, model, ir, enabled FROM remotes WHERE id = ?').bind(c.req.param('id')).first()
  return r ? c.json({ remote: r }) : c.json({ error: 'not_found' }, 404)
})

/** يعرض ما سيفهمه التطبيق من الملف قبل النشر. */
admin.post('/remotes/check', async (c) => {
  const { text } = await body(c)
  try {
    const { buttons, skipped } = parseRemote(typeof text === 'string' ? text : '')
    return c.json({ buttons, skipped })
  } catch (e) {
    if (e instanceof BadCodes) return c.json({ error: `codes_${e.message}` }, 400)
    throw e
  }
})

admin.post('/remotes', async (c) => {
  const b = await body(c)
  const name = (v: unknown, max: number) => (typeof v === 'string' && v.trim() && v.length <= max && !/\p{C}/u.test(v) ? v.trim() : null)
  const brand = name(b.brand, 40)
  const model = name(b.model, 60)
  if (typeof b.kind !== 'string' || !KINDS.includes(b.kind) || !brand || !model) return c.json({ error: 'bad_remote' }, 400)
  if (b.id !== null && !Number.isSafeInteger(b.id)) return c.json({ error: 'bad_request' }, 400)
  let parsed
  try {
    parsed = parseRemote(typeof b.text === 'string' ? b.text : '')
  } catch (e) {
    if (e instanceof BadCodes) return c.json({ error: `codes_${e.message}` }, 400)
    throw e
  }
  const db = c.env.DB
  const id = b.id as number | null
  const [same, size] = await db.batch([
    db.prepare('SELECT id FROM remotes WHERE kind = ? AND brand = ? COLLATE NOCASE AND model = ? COLLATE NOCASE AND id IS NOT ?').bind(b.kind, brand, model, id),
    db.prepare('SELECT COUNT(*) AS n, COALESCE(SUM(LENGTH(ir)), 0) AS chars FROM remotes WHERE id IS NOT ?').bind(id),
  ])
  if (same!.results.length) return c.json({ error: 'remote_exists' }, 409)
  const { n, chars } = size!.results[0] as { n: number; chars: number }
  if (n >= MAX_REMOTES || chars + parsed.ir.length > MAX_LIBRARY_CHARS) return c.json({ error: 'library_full' }, 400)
  const now = Date.now()
  const values = [b.kind, brand, model, parsed.ir, parsed.buttons.length, b.enabled === false ? 0 : 1, now]
  const saved = id === null
    ? await db.prepare('INSERT INTO remotes (kind, brand, model, ir, buttons, enabled, updated_at) VALUES (?, ?, ?, ?, ?, ?, ?)').bind(...values).run()
    : await db.prepare('UPDATE remotes SET kind = ?, brand = ?, model = ?, ir = ?, buttons = ?, enabled = ?, updated_at = ? WHERE id = ?').bind(...values, id).run()
  if (!saved.meta.changes) return c.json({ error: 'not_found' }, 404)
  await db.batch([bumpLibrary(db), logEvent(db, now, 'remote', null, `${b.kind} ${brand} ${model}`)])
  return c.json({ ok: true, buttons: parsed.buttons.length, skipped: parsed.skipped })
})

admin.delete('/remotes/:id', async (c) => {
  const gone = await c.env.DB.prepare('DELETE FROM remotes WHERE id = ? RETURNING kind, brand, model').bind(c.req.param('id')).first<{ kind: string; brand: string; model: string }>()
  if (!gone) return c.json({ error: 'not_found' }, 404)
  await c.env.DB.batch([bumpLibrary(c.env.DB), logEvent(c.env.DB, Date.now(), 'remote_deleted', null, `${gone.kind} ${gone.brand} ${gone.model}`)])
  return c.json({ ok: true })
})
