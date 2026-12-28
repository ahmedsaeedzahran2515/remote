import { type Context, Hono } from 'hono'
import { bodyLimit } from 'hono/body-limit'
import { HTTPException } from 'hono/http-exception'
import { secureHeaders } from 'hono/secure-headers'
import { claimPurchase, cleanup, currentStatus, type Device, refresh, touchDevice } from './access.ts'
import { admin } from './admin.ts'
import { appContent, appLibrary, libraryRevision } from './content.ts'
import { type Config, type Env, logEvent, readConfig, sameSecret } from './env.ts'
import { GoogleUnavailable, InvalidPurchase } from './google.ts'
import { pages } from './pages.ts'

const app = new Hono<{ Bindings: Env }>()

app.use(secureHeaders({
  contentSecurityPolicy: {
    defaultSrc: ["'none'"], scriptSrc: ["'self'"], styleSrc: ["'self'"], imgSrc: ["'self'", 'data:'], fontSrc: ["'self'"], connectSrc: ["'self'"],
    formAction: ["'self'"], baseUri: ["'none'"], frameAncestors: ["'none'"],
  },
}))
app.use('/v1/*', bodyLimit({ maxSize: 64 * 1024 }))
app.use('/admin/api/*', bodyLimit({ maxSize: 512 * 1024 }))
app.onError((e, c) => {
  if (e instanceof HTTPException) return c.json({ error: 'bad_request' }, e.status)
  console.error(e)
  return c.json({ error: 'server' }, 500)
})

async function describe(env: Env, cfg: Config, d: Device) {
  let { status, accessUntil, purchase } = await currentStatus(env, d)
  if (status !== 'subscribed' && cfg.freeUntil > Math.max(Date.now(), accessUntil)) [status, accessUntil] = ['granted', cfg.freeUntil]
  return {
    now: Date.now(), status, accessUntil, trialEndsAt: d.trial_ends_at, supportCode: d.support_code, minVersion: cfg.minVersion, supportEmail: cfg.supportEmail,
    subscription: purchase && { productId: purchase.product_id, basePlan: purchase.base_plan, state: purchase.state, expiresAt: purchase.expires_at, autoRenew: purchase.auto_renew === 1 },
  }
}

interface DeviceRequest { device: string; version: number; token: string | null }

function parse(b: unknown): DeviceRequest | null {
  if (!b || typeof b !== 'object') return null
  const { device, version, token } = b as Record<string, unknown>
  if (typeof device !== 'string' || !/^[0-9a-f]{64}$/.test(device)) return null
  if (typeof version !== 'number' || !Number.isInteger(version) || version < 0 || version > 1e9) return null
  if (token != null && (typeof token !== 'string' || token.length < 10 || token.length > 4096)) return null
  return { device, version, token: (token as string | null) ?? null }
}

const tooFast = async (c: Context<{ Bindings: Env }>, what = '') => {
  const ip = c.req.header('cf-connecting-ip')
  return !!ip && !!c.env.LIMIT && !(await c.env.LIMIT.limit({ key: what + ip })).success
}

app.on('POST', ['/v1/session', '/v1/purchase'], async (c) => {
  if (await tooFast(c)) return c.json({ error: 'slow_down' }, 429)
  const r = parse(await c.req.json().catch(() => null))
  const buying = c.req.path === '/v1/purchase'
  if (!r || (buying && !r.token)) return c.json({ error: 'bad_request' }, 400)
  const cfg = await readConfig(c.env.DB)
  const d = await touchDevice(c.env.DB, cfg, r.device, r.version)
  if (buying) {
    try {
      await claimPurchase(c.env, d, r.token!)
    } catch (e) {
      if (e instanceof InvalidPurchase) return c.json({ error: 'invalid_purchase' }, 400)
      if (e instanceof GoogleUnavailable) {
        console.error('purchase check failed', e.message)
        return c.json({ error: 'try_later' }, 503)
      }
      throw e
    }
  }
  return c.json(await describe(c.env, cfg, d))
})

/** المحتوى والمكتبة عامّان: الطلب لا يحمل أي معرّف، فقط النسخة الموجودة على الموبايل. 204 يعني لا جديد. */
app.get('/v1/content', async (c) => {
  if (await tooFast(c, 'content:')) return c.json({ error: 'slow_down' }, 429)
  const r = await appContent(c.env)
  return c.req.query('have') === `${r.version}.${r.library}` ? c.body(null, 204) : c.json(r)
})
app.get('/v1/library', async (c) => {
  if (await tooFast(c, 'content:')) return c.json({ error: 'slow_down' }, 429)
  if (c.req.query('have') === String(await libraryRevision(c.env.DB))) return c.body(null, 204)
  return c.json(await appLibrary(c.env))
})

/** نتيجة تجربة ريموت، بموافقة المستخدم. عدّادات مجمّعة فقط: لا جهاز ولا IP ولا وقت لكل نتيجة. */
app.post('/v1/feedback', async (c) => {
  if (await tooFast(c)) return c.json({ error: 'slow_down' }, 429)
  const b = await c.req.json().catch(() => null)
  const { kind, brand, remote, worked } = (b && typeof b === 'object' ? b : {}) as Record<string, unknown>
  const text = (v: unknown, max: number) => typeof v === 'string' && v.length > 0 && v.length <= max && !/\p{C}/u.test(v)
  if (typeof kind !== 'string' || !/^[A-Z]{2,12}$/.test(kind) || !text(brand, 40) || !text(remote, 120) || typeof worked !== 'boolean') return c.json({ error: 'bad_request' }, 400)
  // الحد يمنع ملء القاعدة بأسماء مخترعة. الصفوف الموجودة تستمر في العد.
  await c.env.DB.prepare(
    `INSERT INTO results (kind, brand, remote, worked, failed) SELECT ?1, ?2, ?3, ?4, 1 - ?4
     WHERE EXISTS (SELECT 1 FROM results WHERE kind = ?1 AND brand = ?2 AND remote = ?3) OR (SELECT COUNT(*) FROM results) < 5000
     ON CONFLICT (kind, brand, remote) DO UPDATE SET worked = worked + excluded.worked, failed = failed + excluded.failed`,
  ).bind(kind, brand, remote, worked ? 1 : 0).run()
  return c.json({ ok: true })
})

/** إشعارات Google Play عبر Pub/Sub push. الإشعار نفسه لا نثق فيه، نسأل Google عن الحالة. */
app.post('/v1/play/rtdn', async (c) => {
  const key = c.req.query('key') ?? ''
  if (!c.env.RTDN_KEY || !(await sameSecret(key, c.env.RTDN_KEY))) return c.json({ error: 'unauthorized' }, 401)
  let n: { packageName?: string; subscriptionNotification?: { purchaseToken?: string }; voidedPurchaseNotification?: { purchaseToken?: string }; testNotification?: object }
  try {
    const { message } = await c.req.json<{ message: { data: string } }>()
    n = JSON.parse(new TextDecoder().decode(Uint8Array.from(atob(message.data), (x) => x.charCodeAt(0))))
  } catch {
    return c.json({ error: 'bad_request' }, 400)
  }
  if (n.testNotification) await logEvent(c.env.DB, Date.now(), 'rtdn_test', null).run()
  const token = n.subscriptionNotification?.purchaseToken ?? n.voidedPurchaseNotification?.purchaseToken
  if (n.packageName === c.env.PACKAGE_NAME && token) {
    try {
      await refresh(c.env, token)
    } catch (e) {
      // 200 لتوكن غير صالح حتى لا يكرر Pub/Sub للأبد، و503 ليعيد المحاولة.
      if (e instanceof GoogleUnavailable) return c.json({ error: 'try_later' }, 503)
      if (!(e instanceof InvalidPurchase)) throw e
    }
  }
  return c.json({ ok: true })
})

app.get('/v1/health', async (c) => {
  await c.env.DB.prepare('SELECT 1').first()
  return c.json({ ok: true })
})

app.route('/admin/api', admin)
app.route('/', pages)
app.notFound(async (c) => {
  if (c.req.path.startsWith('/v1/')) return c.json({ error: 'not_found' }, 404)
  // نسخة قابلة للتعديل، لأن الـ headers الأمنية تُضاف بعدها.
  const r = await c.env.ASSETS.fetch(c.req.raw)
  return new Response(r.body, r)
})

export default {
  fetch: app.fetch,
  scheduled: (_: ScheduledController, env: Env, ctx: ExecutionContext) => ctx.waitUntil(cleanup(env.DB)),
} satisfies ExportedHandler<Env>
