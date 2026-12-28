import assert from 'node:assert/strict'
import { createHash, createVerify, generateKeyPairSync } from 'node:crypto'
import { readFileSync, readdirSync } from 'node:fs'
import { after, before, beforeEach, test } from 'node:test'
import { build } from 'esbuild'
import { parseRemote } from '../src/codes.ts'
import { convertV4MiniflareOptions, Miniflare, Response as MfResponse } from 'miniflare'

const DAY = 86_400_000
const PASSWORD = 'correct horse battery'
const ORIGIN = 'https://remote.test'
const { privateKey, publicKey } = generateKeyPairSync('rsa', { modulusLength: 2048 })
const root = new URL('..', import.meta.url).pathname

/** Google وهمي: يفحص توقيع الـ JWT فعلًا، ويرجع ما نضعه في subs. */
const google = {
  subs: new Map<string, Record<string, unknown>>(),
  down: false,
  acks: [] as string[],
  calls: 0,
}
async function fakeGoogle(req: Request) {
  const url = new URL(req.url)
  google.calls++
  if (google.down) return new MfResponse('down', { status: 500 })
  if (url.hostname === 'oauth2.googleapis.com') {
    const [h, p, s] = new URLSearchParams(await req.text()).get('assertion')!.split('.') as [string, string, string]
    const ok = createVerify('RSA-SHA256').update(`${h}.${p}`).verify(publicKey, Buffer.from(s, 'base64url'))
    return ok ? MfResponse.json({ access_token: 'at', expires_in: 3600 }) : new MfResponse('bad jwt', { status: 401 })
  }
  assert.equal(req.headers.get('authorization'), 'Bearer at')
  const m = url.pathname.match(/^\/androidpublisher\/v3\/applications\/app\.irremote\.control\/purchases\/(.+)$/)!
  const ack = m[1]!.match(/^subscriptions\/premium\/tokens\/(.+):acknowledge$/)
  if (ack) {
    google.acks.push(decodeURIComponent(ack[1]!))
    google.subs.get(decodeURIComponent(ack[1]!))!.acknowledgementState = 'ACKNOWLEDGEMENT_STATE_ACKNOWLEDGED'
    return MfResponse.json({})
  }
  const sub = google.subs.get(decodeURIComponent(m[1]!.replace('subscriptionsv2/tokens/', '')))
  return sub ? MfResponse.json(sub) : new MfResponse('{}', { status: 404 })
}

const sub = (state: string, expiry: number, extra: object = {}) => ({
  subscriptionState: `SUBSCRIPTION_STATE_${state}`, acknowledgementState: 'ACKNOWLEDGEMENT_STATE_PENDING',
  lineItems: [{ productId: 'premium', expiryTime: new Date(expiry).toISOString(), autoRenewingPlan: { autoRenewEnabled: true }, offerDetails: { basePlanId: 'monthly' } }], ...extra,
})

let mf: Miniflare
let db: Awaited<ReturnType<Miniflare['getD1Database']>>
before(async () => {
  const out = await build({ entryPoints: [`${root}src/index.ts`], bundle: true, format: 'esm', write: false, target: 'es2023' })
  mf = new Miniflare(convertV4MiniflareOptions({
    modules: true, script: out.outputFiles[0]!.text, compatibilityDate: '2026-12-01', d1Databases: ['DB'],
    serviceBindings: { ASSETS: () => new MfResponse('no asset', { status: 404 }) }, outboundService: fakeGoogle as never,
    bindings: {
      PACKAGE_NAME: 'app.irremote.control', PLAY_URL: '', ADMIN_PASSWORD: PASSWORD, RTDN_KEY: 'rtdn-key',
      GOOGLE_SERVICE_ACCOUNT: JSON.stringify({ client_email: 'x@y', private_key: privateKey.export({ type: 'pkcs8', format: 'pem' }), token_uri: 'https://oauth2.googleapis.com/token' }),
    },
  }))
  db = await mf.getD1Database('DB')
  for (const f of readdirSync(`${root}migrations`).sort()) {
    const sql = readFileSync(`${root}migrations/${f}`, 'utf8').replace(/^--.*$/gm, '')
    for (const s of sql.split(';')) if (s.trim()) await db.prepare(s).run()
  }
})
after(() => mf.dispose())
beforeEach(async () => {
  for (const t of ['purchase_devices', 'purchases', 'devices', 'events', 'daily', 'config', 'login_failures', 'results', 'remotes', 'content_versions']) await db.prepare(`DELETE FROM ${t}`).run()
  google.subs.clear(); google.acks = []; google.down = false; google.calls = 0
})

const id = (n: number | string) => createHash('sha256').update(String(n)).digest('hex')
const post = async (path: string, body: unknown, headers: Record<string, string> = {}) => {
  const r = await mf.dispatchFetch(ORIGIN + path, { method: 'POST', body: JSON.stringify(body), headers: { 'content-type': 'application/json', ...headers } })
  return { status: r.status, body: (await r.json()) as any, headers: r.headers }
}
const session = async (n: number | string, extra: object = {}) => {
  const r = await post('/v1/session', { device: id(n), version: 3, ...extra })
  assert.equal(r.status, 200)
  return r.body
}
const buy = (n: number | string, token: string) => post('/v1/purchase', { device: id(n), version: 3, token })
const near = (a: number, b: number) => assert.ok(Math.abs(a - b) < 20_000, `${a} vs ${b}`)

async function adminCookie() {
  const r = await post('/admin/api/login', { password: PASSWORD }, { origin: ORIGIN })
  assert.equal(r.status, 200)
  const c = r.headers.get('set-cookie')!
  for (const flag of ['HttpOnly', 'Secure', 'SameSite=Strict']) assert.ok(c.includes(flag))
  return c.split(';')[0]!
}
const adminCall = async (cookie: string, method: string, path: string, body?: object) => {
  const r = await mf.dispatchFetch(`${ORIGIN}/admin/api/${path}`, { method, headers: { cookie, origin: ORIGIN, 'content-type': 'application/json' }, body: body && JSON.stringify(body) })
  return { status: r.status, body: (await r.json()) as any }
}

test('new device gets exactly one day, once', async () => {
  const a = await session(1)
  assert.equal(a.status, 'trial')
  near(a.accessUntil, Date.now() + DAY)
  const b = await session(1)
  assert.equal(b.trialEndsAt, a.trialEndsAt)
  assert.equal(b.supportCode, a.supportCode)
  assert.match(a.supportCode, /^[2-9A-Z]{4}-[2-9A-Z]{4}$/)
  await db.prepare('UPDATE devices SET trial_ends_at = ?').bind(Date.now() - 1).run()
  assert.equal((await session(1)).status, 'expired')
  // إعادة التثبيت لا تجدد التجربة، ولا تقدر قيمة من الموبايل تمدها.
  assert.equal((await session(1, { trialStartedAt: Date.now() })).status, 'expired')
})

test('the trial starts on the server and nothing the phone sends moves it', async () => {
  for (const [i, at] of [-10 * 3_600_000, -9 * DAY, 9 * DAY].entries()) near((await session(`t${i}`, { trialStartedAt: Date.now() + at })).accessUntil, Date.now() + DAY)
})

test('remote results are counters with nothing about the person', async () => {
  const send = (b: object) => post('/v1/feedback', { kind: 'TV', brand: 'LG', remote: 'lg1', worked: true, ...b })
  for (const b of [{}, {}, { worked: false }, { brand: 'توشيبا', worked: false }]) assert.equal((await send(b)).status, 200)
  for (const b of [{ kind: 'tv' }, { brand: '' }, { brand: 'x'.repeat(41) }, { brand: 'a\nb' }, { remote: 5 }, { worked: 1 }]) assert.equal((await send(b)).status, 400)
  assert.equal((await adminCall('', 'GET', 'results')).status, 401)
  const { results } = (await adminCall(await adminCookie(), 'GET', 'results')).body
  assert.deepEqual(results, [
    { kind: 'TV', brand: 'LG', remote: 'lg1', worked: 2, failed: 1 }, { kind: 'TV', brand: 'توشيبا', remote: 'lg1', worked: 0, failed: 1 },
  ])
  assert.equal((await db.prepare('SELECT COUNT(*) AS n FROM devices').first<{ n: number }>())!.n, 0)
  // قاعدة ممتلئة: الجديد يُهمل والموجود يستمر.
  await db.prepare("WITH RECURSIVE i(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM i WHERE n < 5000) INSERT INTO results (kind, brand, remote) SELECT 'TV', 'fill', n FROM i").run()
  await send({ remote: 'new' }); await send({})
  assert.equal(await db.prepare("SELECT 1 FROM results WHERE remote = 'new'").first(), null)
  assert.equal((await db.prepare("SELECT worked AS n FROM results WHERE brand = 'LG'").first<{ n: number }>())!.n, 3)
})

test('two first opens at the same moment make one device', async () => {
  const [a, b] = await Promise.all([session('same'), session('same')])
  assert.equal(a.supportCode, b.supportCode)
  assert.equal((await db.prepare('SELECT new_devices AS n FROM daily').first<{ n: number }>())!.n, 1)
})

test('bad requests are refused', async () => {
  for (const b of [null, [], {}, { device: 'x', version: 1 }, { device: id(1) }, { device: id(1), version: -1 }, { device: id(1), version: 1, token: 'short' }, { device: id(1).toUpperCase(), version: 1 }]) {
    assert.equal((await post('/v1/session', b)).status, 400, JSON.stringify(b))
  }
  assert.equal((await post('/v1/purchase', { device: id(1), version: 1 })).status, 400)
  assert.equal((await post('/v1/session', { device: id(1), version: 1, x: 'y'.repeat(70_000) })).status, 413)
  assert.equal((await mf.dispatchFetch(`${ORIGIN}/v1/nothing`)).status, 404)
})

test('purchase is verified, acknowledged once and opens access', async () => {
  const until = Date.now() + 30 * DAY
  google.subs.set('token-000001', sub('ACTIVE', until))
  const r = await buy(1, 'token-000001')
  assert.equal(r.status, 200)
  assert.equal(r.body.status, 'subscribed')
  near(r.body.accessUntil, until)
  assert.deepEqual(r.body.subscription.basePlan, 'monthly')
  await buy(1, 'token-000001')
  assert.deepEqual(google.acks, ['token-000001'])
  assert.ok(!JSON.stringify(r.body).includes('token-000001'))
})

test('invented token, pending and on-hold purchases open nothing', async () => {
  await db.prepare('DELETE FROM devices').run()
  assert.equal((await buy(1, 'invented-token')).body.error, 'invalid_purchase')
  await db.prepare('UPDATE devices SET trial_ends_at = 1').run()
  for (const state of ['PENDING', 'ON_HOLD', 'PAUSED', 'EXPIRED']) {
    google.subs.set(`token-${state}`, sub(state, Date.now() + DAY))
    assert.equal((await buy(1, `token-${state}`)).body.status, 'expired', state)
  }
  assert.deepEqual(google.acks, [])
})

test('Google outage asks the app to retry and keeps existing access', async () => {
  google.subs.set('token-000001', sub('ACTIVE', Date.now() + 30 * DAY))
  await buy(1, 'token-000001')
  google.down = true
  assert.equal((await buy(2, 'token-000001')).status, 503)
  assert.equal((await session(1)).status, 'subscribed')
})

test('cancelled keeps access to the end, then renewal is noticed without notifications', async () => {
  google.subs.set('token-000001', sub('CANCELED', Date.now() + DAY))
  assert.equal((await buy(1, 'token-000001')).body.status, 'subscribed')
  await db.prepare('UPDATE purchases SET expires_at = ?, checked_at = ?').bind(Date.now() - 1000, Date.now() - DAY).run()
  await db.prepare('UPDATE devices SET trial_ends_at = 1').run()
  google.subs.set('token-000001', sub('ACTIVE', Date.now() + 30 * DAY))
  assert.equal((await session(1)).status, 'subscribed')
  // بعد مراجعة قريبة لا نسأل Google مع كل فتح.
  await db.prepare("UPDATE purchases SET expires_at = ?, state = 'ACTIVE'").bind(Date.now() - 1000).run()
  const calls = google.calls
  assert.equal((await session(1)).status, 'expired')
  assert.equal(google.calls, calls)
})

test('one subscription covers at most five phones, newest kept', async () => {
  google.subs.set('token-000001', sub('ACTIVE', Date.now() + 30 * DAY))
  for (let i = 1; i <= 6; i++) {
    assert.equal((await buy(i, 'token-000001')).body.status, 'subscribed')
    await db.prepare('UPDATE purchase_devices SET linked_at = ? WHERE device_id = ?').bind(i, id(i)).run()
  }
  await db.prepare('UPDATE devices SET trial_ends_at = 1').run()
  assert.equal((await session(1)).status, 'expired')
  for (let i = 2; i <= 6; i++) assert.equal((await session(i)).status, 'subscribed')
})

const rtdn = (n: object, key = 'rtdn-key') => post(`/v1/play/rtdn?key=${key}`, { message: { data: Buffer.from(JSON.stringify({ packageName: 'app.irremote.control', ...n })).toString('base64') } })

test('notifications update from Google, not from their own content', async () => {
  google.subs.set('token-000001', sub('ACTIVE', Date.now() + 30 * DAY))
  await buy(1, 'token-000001')
  await db.prepare('UPDATE devices SET trial_ends_at = 1').run()
  assert.equal((await rtdn({ subscriptionNotification: { purchaseToken: 'token-000001' } }, 'wrong')).status, 401)
  google.subs.set('token-000001', sub('EXPIRED', Date.now() - 1))
  assert.equal((await rtdn({ subscriptionNotification: { purchaseToken: 'token-000001' } })).status, 200)
  assert.equal((await session(1)).status, 'expired')
  assert.equal((await rtdn({ subscriptionNotification: { purchaseToken: 'unknown-token' } })).status, 200)
  assert.equal((await rtdn({ testNotification: { version: '1' } })).status, 200)
  assert.equal((await post('/v1/play/rtdn?key=rtdn-key', { message: {} })).status, 400)
  google.down = true
  assert.equal((await rtdn({ subscriptionNotification: { purchaseToken: 'token-000001' } })).status, 503)
})

test('plan change moves every phone to the new token', async () => {
  google.subs.set('token-old-1', sub('ACTIVE', Date.now() + 30 * DAY))
  await buy(1, 'token-old-1')
  await buy(2, 'token-old-1')
  google.subs.set('token-new-1', sub('ACTIVE', Date.now() + 365 * DAY, { linkedPurchaseToken: 'token-old-1' }))
  await rtdn({ subscriptionNotification: { purchaseToken: 'token-new-1' } })
  for (const n of [1, 2]) near((await session(n)).accessUntil, Date.now() + 365 * DAY)
})

test('dashboard needs the password, blocks guessing and foreign origins', async () => {
  for (const p of ['overview', 'devices', 'events', 'config']) assert.equal((await adminCall('', 'GET', p)).status, 401)
  assert.equal((await adminCall(`rc_admin=${Date.now() + DAY}.${'0'.repeat(64)}`, 'GET', 'overview')).status, 401)
  const cookie = await adminCookie()
  assert.equal((await adminCall(cookie, 'GET', 'overview')).status, 200)
  const forged = cookie.replace(/=\d+/, `=${Date.now() + 900 * DAY}`)
  assert.equal((await adminCall(forged, 'GET', 'overview')).status, 401)
  assert.equal((await post('/admin/api/logout', {}, { cookie, origin: 'https://evil.test' })).status, 403)
  assert.equal((await post('/admin/api/login', { password: PASSWORD })).status, 403)
  for (let i = 0; i < 5; i++) assert.equal((await post('/admin/api/login', { password: 'x' }, { origin: ORIGIN })).status, 401)
  assert.equal((await post('/admin/api/login', { password: PASSWORD }, { origin: ORIGIN })).status, 429)
})

test('dashboard: counts, search, grant, revoke, delete', async () => {
  const code = (await session(1)).supportCode
  await session(2)
  google.subs.set('token-000001', sub('ACTIVE', Date.now() + 30 * DAY))
  await buy(3, 'token-000001')
  await db.prepare('UPDATE devices SET trial_ends_at = 1 WHERE id = ?').bind(id(2)).run()
  const c = await adminCookie()
  const o = (await adminCall(c, 'GET', 'overview?days=7')).body
  assert.deepEqual(o.counts, { trial: 1, subscribed: 1, granted: 0, expired: 1 })
  assert.equal(o.series.length, 7)
  assert.deepEqual([o.series[6].added, o.series[6].active, o.plans[0].plan], [3, 3, 'monthly'])
  assert.deepEqual((await adminCall(c, 'GET', `devices?q=${code.toLowerCase()}`)).body.devices.map((d: any) => d.id), [id(1)])
  assert.equal((await adminCall(c, 'GET', 'devices?q=%25')).body.devices.length, 0)
  assert.deepEqual((await adminCall(c, 'GET', 'devices?status=expired')).body.devices.map((d: any) => d.id), [id(2)])

  assert.equal((await adminCall(c, 'POST', `devices/${id(2)}/grant`, { days: 0 })).status, 400)
  assert.equal((await adminCall(c, 'POST', `devices/${id(2)}/grant`, { days: 10 })).status, 200)
  const g = await session(2)
  assert.equal(g.status, 'granted')
  near(g.accessUntil, Date.now() + 10 * DAY)
  await adminCall(c, 'POST', `devices/${id(2)}/revoke`, {})
  assert.equal((await session(2)).status, 'expired')

  const detail = JSON.stringify((await adminCall(c, 'GET', `devices/${id(3)}`)).body)
  assert.ok(detail.includes('premium') && !detail.includes('token-000001'))
  assert.equal((await adminCall(c, 'POST', `devices/${id(3)}/recheck`, {})).status, 200)
  assert.equal((await adminCall(c, 'DELETE', `devices/${id(1)}`)).status, 200)
  assert.equal((await adminCall(c, 'GET', `devices/${id(1)}`)).status, 404)
})

test('config changes apply to new devices and pages', async () => {
  const c = await adminCookie()
  const good = { trialHours: 48, minVersion: 5, supportEmail: 'help@example.com', freeUntil: 0, playUrl: 'https://play.google.com/store/apps/details?id=x' }
  for (const bad of [{ trialHours: -1 }, { trialHours: 1.5 }, { minVersion: 'x' }, { supportEmail: '"><script>@x.com' }, { freeUntil: -1 }, { freeUntil: Date.now() + 900 * DAY }, { playUrl: 'javascript:alert(1)' }]) assert.equal((await adminCall(c, 'PUT', 'config', { ...good, ...bad })).status, 400)
  assert.equal((await adminCall(c, 'PUT', 'config', good)).status, 200)
  const s = await session(1)
  near(s.accessUntil, Date.now() + 2 * DAY)
  assert.deepEqual([s.minVersion, s.supportEmail], [5, 'help@example.com'])
  assert.ok((await (await mf.dispatchFetch(`${ORIGIN}/privacy`)).text()).includes('mailto:help@example.com'))
  assert.ok((await (await mf.dispatchFetch(`${ORIGIN}/ar/`)).text()).includes('details?id=x'))
})

test('site pages render in both languages with a strict policy', async () => {
  for (const p of ['/', '/privacy', '/terms', '/ar/', '/ar/privacy', '/ar/terms', '/admin']) {
    const r = await mf.dispatchFetch(ORIGIN + p)
    const t = await r.text()
    assert.equal(r.status, 200, p)
    assert.ok(t.startsWith('<!doctype html>') && t.includes('</html>') && !t.includes('[object'), p)
    assert.ok(r.headers.get('content-security-policy')!.includes("script-src 'self'"))
  }
  assert.equal((await mf.dispatchFetch(`${ORIGIN}/ar`, { redirect: 'manual' })).status, 301)
  assert.equal((await mf.dispatchFetch(`${ORIGIN}/missing`)).status, 404)
})

test('an ended subscription with a future date is over now, not a trial', async () => {
  google.subs.set('token-000001', sub('ACTIVE', Date.now() + 30 * DAY))
  await buy(1, 'token-000001')
  await db.prepare('UPDATE devices SET trial_ends_at = 1').run()
  for (const state of ['ON_HOLD', 'PAUSED']) {
    google.subs.set('token-000001', sub(state, Date.now() + 20 * DAY))
    await rtdn({ subscriptionNotification: { purchaseToken: 'token-000001' } })
    const s = await session(1)
    assert.equal(s.status, 'expired', state)
    assert.ok(s.accessUntil <= s.now, state)
  }
})

test('a free period opens every phone, and ends with it', async () => {
  await session(1)
  await db.prepare('UPDATE devices SET trial_ends_at = 1').run()
  const c = await adminCookie()
  const cfg = { trialHours: 24, minVersion: 0, supportEmail: '', playUrl: '' }
  const until = Date.now() + 3 * DAY
  assert.equal((await adminCall(c, 'PUT', 'config', { ...cfg, freeUntil: until })).status, 200)
  assert.deepEqual([(await session(1)).status, (await session(1)).accessUntil], ['granted', until])
  google.subs.set('token-000001', sub('ACTIVE', Date.now() + 30 * DAY))
  assert.equal((await buy(2, 'token-000001')).body.status, 'subscribed')
  await adminCall(c, 'PUT', 'config', { ...cfg, freeUntil: 0 })
  assert.equal((await session(1)).status, 'expired')
})

const EMPTY = { messages: [], faq: [], links: [], texts: {}, hidden: [], popular: {}, ac: [], hiddenKinds: [], off: [], site: {} }
const T2 = (x: string) => ({ ar: `${x} ع`, en: x })
const MESSAGE = { id: 'm1', title: T2('Hi'), body: T2('Body'), button: T2('Open'), url: 'https://example.com/a', audience: 'all', from: 0, until: 0, minVersion: 0, maxVersion: 0 }
const get = async (path: string) => { const r = await mf.dispatchFetch(ORIGIN + path); return { status: r.status, body: r.status === 200 ? ((await r.json()) as any) : null } }

test('content: publish, conflict, restore, and the phone downloads only what changed', async () => {
  const c = await adminCookie()
  assert.deepEqual((await get('/v1/content')).body, { version: 0, library: 0, content: (({ site: _, ...x }) => x)(EMPTY) })
  assert.equal((await get('/v1/content?have=0.0')).status, 204)
  // نفس الملف يقرؤه اختبار التطبيق (ContentTest)، فالشكلان لا يفترقان.
  const forApp = JSON.parse(readFileSync(`${root}test/fixtures/content.json`, 'utf8'))
  const full = { ...forApp, site: { 'en.home.h1': 'New <b>title</b>' } }
  const first = await adminCall(c, 'PUT', 'content', { version: 0, content: full, note: 'أول نسخة' })
  assert.equal(first.status, 200)
  const live = (await get('/v1/content?have=0.0')).body
  assert.equal(live.version, first.body.version)
  assert.deepEqual(live.content, forApp)
  assert.equal((await get(`/v1/content?have=${live.version}.0`)).status, 204)
  const page = await (await mf.dispatchFetch(`${ORIGIN}/`)).text()
  assert.ok(page.includes('New &lt;b&gt;title&lt;/b&gt;') && !page.includes('New <b>'))

  assert.equal((await adminCall(c, 'PUT', 'content', { version: 0, content: EMPTY })).status, 409)
  assert.equal((await adminCall(c, 'PUT', 'content', { version: live.version, content: EMPTY })).status, 200)
  const now = (await adminCall(c, 'GET', 'content')).body
  assert.deepEqual([now.versions.length, now.content.messages.length], [2, 0])
  assert.ok(now.site['ar.home.h1'] && now.site['en.privacy.0.0'])
  assert.equal((await adminCall(c, 'POST', 'content/restore', { id: live.version, version: now.version })).status, 200)
  assert.deepEqual((await get('/v1/content')).body.content.messages, [MESSAGE])
})

test('content: anything malformed is refused with its place', async () => {
  const c = await adminCookie()
  const bad: [object, string][] = [
    [{ messages: [{ ...MESSAGE, url: 'http://example.com' }] }, 'messages.1.url'], [{ messages: [{ ...MESSAGE, url: 'javascript:x' }] }, 'messages.1.url'],
    [{ messages: [{ ...MESSAGE, title: { ar: 'x', en: '' } }] }, 'messages.1.title.en'], [{ messages: [MESSAGE, MESSAGE] }, 'messages'], [{ messages: [{ ...MESSAGE, from: 5, until: 4 }] }, 'messages.1.until'],
    [{ links: [{ title: T2('x'), url: '' }] }, 'links.1.url'], [{ texts: { 'Bad-Key': T2('x') } }, 'texts'], [{ hidden: ['x'] }, 'hidden.1'], [{ popular: { CAR: [] } }, 'popular'],
    [{ ac: [{ brand: 'X', protocols: ['NOPE'] }] }, 'ac.1.protocols.1'], [{ off: ['paywall'] }, 'off.1'], [{ hiddenKinds: 'TV' }, 'hiddenKinds'], [{ texts: { retry: T2('\u0000') } }, 'texts.retry.ar'],
  ]
  for (const [part, where] of bad) {
    const r = await adminCall(c, 'PUT', 'content', { version: 0, content: { ...EMPTY, ...part } })
    assert.deepEqual([r.status, r.body.detail], [400, where])
  }
  assert.equal((await adminCall(c, 'PUT', 'content', { version: 0 })).status, 400)
  assert.equal((await adminCall('', 'PUT', 'content', { version: 0, content: EMPTY })).status, 401)
  assert.equal((await adminCall('', 'GET', 'remotes')).status, 401)
  assert.equal((await get('/v1/content')).body.version, 0)
})

test('remotes: add, edit, switch off, delete', async () => {
  const c = await adminCookie()
  const one = { id: null, kind: 'TV', brand: 'Hisense', model: 'EN2', enabled: true, text: 'POWER 0x00FF906F\nMUTE: 0x00FF9867\nBAD 0x00FF9866' }
  assert.deepEqual((await adminCall(c, 'POST', 'remotes/check', { text: one.text })).body, { buttons: ['POWER', 'MUTE'], skipped: ['BAD'] })
  assert.deepEqual((await adminCall(c, 'POST', 'remotes', one)).body, { ok: true, buttons: 2, skipped: ['BAD'] })
  assert.equal((await adminCall(c, 'POST', 'remotes', { ...one, brand: 'hisense' })).status, 409)
  for (const x of [{ kind: 'CAR' }, { brand: ' ' }, { model: '' }, { text: 'hello' }, { text: '' }]) assert.equal((await adminCall(c, 'POST', 'remotes', { ...one, model: 'other', ...x })).status, 400)
  const rev = (await get('/v1/content')).body.library
  const lib = (await get('/v1/library?have=0')).body
  assert.deepEqual([lib.revision, lib.remotes.length, lib.remotes[0].brand], [rev, 1, 'Hisense'])
  assert.ok(lib.remotes[0].ir.startsWith('Filetype: IR signals file') && !lib.remotes[0].ir.includes('BAD'))
  assert.equal((await get(`/v1/library?have=${rev}`)).status, 204)
  const { id } = (await adminCall(c, 'GET', 'remotes')).body.remotes[0]
  const saved = (await adminCall(c, 'GET', `remotes/${id}`)).body.remote
  assert.equal((await adminCall(c, 'POST', 'remotes', { ...one, id, text: saved.ir, enabled: false })).status, 200)
  assert.deepEqual([(await get('/v1/library')).body.remotes.length, (await get('/v1/content')).body.library], [0, rev + 1])
  assert.equal((await adminCall(c, 'DELETE', `remotes/${id}`)).status, 200)
  assert.equal((await adminCall(c, 'DELETE', `remotes/${id}`)).status, 404)
  assert.equal((await adminCall(c, 'POST', 'remotes', { ...one, id, model: 'gone' })).status, 404)
})

/** profile.ir يقرؤه أيضًا اختبار التطبيق (ServerLibraryTest) ويقارنه بنفس الريموت. */
test('a remote exported from the app becomes the same codes', () => {
  const file = (n: string) => readFileSync(`${root}test/fixtures/${n}`, 'utf8')
  const r = parseRemote(file('profile.json'))
  assert.equal(r.ir, file('profile.ir'))
  assert.deepEqual([r.buttons.length, r.skipped], [14, []])
  assert.equal(parseRemote(r.ir).ir, r.ir)
  const bundled = JSON.parse(readFileSync(`${root}../app/src/main/assets/device_library.json`, 'utf8')).remotes
  for (const b of bundled) assert.ok(parseRemote(b.ir).buttons.length > 0, b.model)
  assert.throws(() => parseRemote('{"a":1}'), /unknown_format/)
  assert.deepEqual(parseRemote('Mute 0000 006D 0002 0000 0157 00AC 0015 0689').buttons, ['Mute'])
})
