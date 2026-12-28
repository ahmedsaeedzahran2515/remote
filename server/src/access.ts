import { type Config, DAY, type Env, HOUR, logEvent, sha256 } from './env.ts'
import { GIVES_ACCESS, InvalidPurchase, type Subscription, verify } from './google.ts'

export interface Device {
  id: string; support_code: string; created_at: number; last_seen_at: number; trial_ends_at: number; granted_until: number | null; app_version: number
}
export interface Purchase {
  token_hash: string; token: string; product_id: string; base_plan: string; state: string; expires_at: number; auto_renew: number; is_test: number
  created_at: number; checked_at: number
}
export type Status = 'trial' | 'subscribed' | 'granted' | 'expired'

const MAX_DEVICES_PER_PURCHASE = 5
/** بدون إشعارات Google نسألها بأنفسنا عند انتهاء المدة، لكن ليس مع كل فتح للتطبيق. */
const RECHECK_AFTER = 10 * 60_000

const ALPHABET = '23456789ABCDEFGHJKMNPQRSTVWXYZ'
const supportCode = () => {
  const s = [...crypto.getRandomValues(new Uint8Array(8))].map((b) => ALPHABET[b % ALPHABET.length]).join('')
  return `${s.slice(0, 4)}-${s.slice(4)}`
}

const dayOf = (ms: number) => new Date(ms).toISOString().slice(0, 10)

/** يسجل فتح التطبيق، ويبدأ التجربة لو الجهاز جديد. */
export async function touchDevice(db: D1Database, cfg: Config, id: string, version: number, trialStartedAt: number | null): Promise<Device> {
  const now = Date.now()
  const old = await db.prepare('SELECT * FROM devices WHERE id = ?').bind(id).first<Device>()
  if (old) {
    const statements = [db.prepare('UPDATE devices SET last_seen_at = ?, app_version = ? WHERE id = ?').bind(now, version, id)]
    if (dayOf(old.last_seen_at) !== dayOf(now)) {
      statements.push(db.prepare('INSERT INTO daily (day, active_devices) VALUES (?, 1) ON CONFLICT (day) DO UPDATE SET active_devices = active_devices + 1').bind(dayOf(now)))
    }
    await db.batch(statements)
    return { ...old, last_seen_at: now, app_version: version }
  }
  // تجربة بدأت بدون نت على الموبايل تُحسب من وقتها. القيمة تقدر تقصّر المدة فقط.
  const length = cfg.trialHours * HOUR
  const start = trialStartedAt === null ? now : Math.min(now, Math.max(trialStartedAt, now - length))
  const added = await db.prepare(
    'INSERT INTO devices (id, support_code, created_at, last_seen_at, trial_ends_at, app_version) VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (id) DO NOTHING',
  ).bind(id, supportCode(), now, now, start + length, version).run()
  if (added.meta.changes > 0) {
    await db.batch([
      db.prepare('INSERT INTO daily (day, new_devices, active_devices) VALUES (?, 1, 1) ON CONFLICT (day) DO UPDATE SET new_devices = new_devices + 1, active_devices = active_devices + 1').bind(dayOf(now)),
      logEvent(db, now, 'trial_started', id),
    ])
  }
  return (await db.prepare('SELECT * FROM devices WHERE id = ?').bind(id).first<Device>())!
}

export const purchasesOf = async (db: D1Database, deviceId: string) =>
  (await db.prepare(
    'SELECT p.* FROM purchases p JOIN purchase_devices d ON d.token_hash = p.token_hash WHERE d.device_id = ? ORDER BY p.expires_at DESC',
  ).bind(deviceId).all<Purchase>()).results

const isLive = (p: Purchase, now: number) => GIVES_ACCESS.has(p.state) && p.expires_at > now

export function statusOf(d: Device, purchases: Purchase[], now: number): { status: Status; accessUntil: number; purchase: Purchase | null } {
  const purchase = purchases.find((p) => isLive(p, now)) ?? null
  if (purchase) return { status: 'subscribed', accessUntil: purchase.expires_at, purchase }
  if ((d.granted_until ?? 0) > now) return { status: 'granted', accessUntil: d.granted_until!, purchase: null }
  if (d.trial_ends_at > now) return { status: 'trial', accessUntil: d.trial_ends_at, purchase: null }
  return { status: 'expired', accessUntil: Math.max(d.trial_ends_at, d.granted_until ?? 0, purchases[0]?.expires_at ?? 0), purchase: purchases[0] ?? null }
}

/** حالة الجهاز بعد مراجعة Google لو اشتراك كان ساريًا وانتهت مدته المسجلة عندنا. */
export async function currentStatus(env: Env, d: Device) {
  const now = Date.now()
  let purchases = await purchasesOf(env.DB, d.id)
  const stale = purchases.find((p) => p.state !== 'EXPIRED' && p.state !== 'REPLACED' && p.state !== 'INVALID' && p.expires_at <= now && p.checked_at < now - RECHECK_AFTER)
  if (stale && !purchases.some((p) => isLive(p, now))) {
    try {
      await refresh(env, stale.token)
      purchases = await purchasesOf(env.DB, d.id)
    } catch (e) {
      console.warn('recheck failed', String(e))
    }
  }
  return statusOf(d, purchases, now)
}

/** يجلب الحالة من Google ويحفظها. آمن للتكرار. */
export async function refresh(env: Env, token: string): Promise<Subscription> {
  const db = env.DB
  const hash = await sha256(token)
  const now = Date.now()
  let s: Subscription
  try {
    s = await verify(env, token)
  } catch (e) {
    // التوكن المحفوظ اختفى من عند Google (بعد 60 يوم من الانتهاء مثلًا).
    if (e instanceof InvalidPurchase) await db.prepare("UPDATE purchases SET state = 'INVALID', checked_at = ? WHERE token_hash = ?").bind(now, hash).run()
    throw e
  }
  const before = await db.prepare('SELECT state FROM purchases WHERE token_hash = ?').bind(hash).first<{ state: string }>()
  const statements = [
    db.prepare(
      `INSERT INTO purchases (token_hash, token, product_id, base_plan, state, expires_at, auto_renew, is_test, created_at, checked_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
       ON CONFLICT (token_hash) DO UPDATE SET product_id = excluded.product_id, base_plan = excluded.base_plan, state = excluded.state,
       expires_at = excluded.expires_at, auto_renew = excluded.auto_renew, is_test = excluded.is_test, checked_at = excluded.checked_at`,
    ).bind(hash, token, s.productId, s.basePlan, s.state, s.expiresAt, Number(s.autoRenew), Number(s.isTest), now, now),
  ]
  if (s.linkedToken) {
    // تغيير الخطة أو إعادة الاشتراك: التوكن الجديد يحل محل القديم على نفس الأجهزة.
    const old = await sha256(s.linkedToken)
    statements.push(
      db.prepare('INSERT OR IGNORE INTO purchase_devices (token_hash, device_id, linked_at) SELECT ?, device_id, linked_at FROM purchase_devices WHERE token_hash = ?').bind(hash, old),
      db.prepare("UPDATE purchases SET state = 'REPLACED' WHERE token_hash = ?").bind(old),
    )
  }
  if (before?.state !== s.state) {
    statements.push(logEvent(db, now, 'subscription', null, `${s.state} ${s.productId}/${s.basePlan} ${hash.slice(0, 12)}${s.isTest ? ' (test)' : ''}`))
  }
  await db.batch(statements)
  return s
}

export async function claimPurchase(env: Env, d: Device, token: string): Promise<void> {
  await refresh(env, token)
  const hash = await sha256(token)
  const now = Date.now()
  await env.DB.batch([
    env.DB.prepare('INSERT INTO purchase_devices (token_hash, device_id, linked_at) VALUES (?, ?, ?) ON CONFLICT DO UPDATE SET linked_at = excluded.linked_at').bind(hash, d.id, now),
    env.DB.prepare(
      'DELETE FROM purchase_devices WHERE token_hash = ?1 AND device_id NOT IN (SELECT device_id FROM purchase_devices WHERE token_hash = ?1 ORDER BY linked_at DESC, device_id LIMIT ?2)',
    ).bind(hash, MAX_DEVICES_PER_PURCHASE),
  ])
}

/** حذف ما لم يعد له استخدام. */
export async function cleanup(db: D1Database) {
  const now = Date.now()
  await db.batch([
    db.prepare('DELETE FROM login_failures WHERE at < ?').bind(now - DAY),
    db.prepare('DELETE FROM events WHERE at < ?').bind(now - 400 * DAY),
    db.prepare('DELETE FROM devices WHERE last_seen_at < ? AND id NOT IN (SELECT device_id FROM purchase_devices)').bind(now - 730 * DAY),
  ])
}
