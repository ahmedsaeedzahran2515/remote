export interface Env {
  DB: D1Database
  ASSETS: Fetcher
  LIMIT?: { limit(o: { key: string }): Promise<{ success: boolean }> }
  PACKAGE_NAME: string
  PLAY_URL: string
  /** أسرار، تُضبط بـ wrangler secret فقط. */
  ADMIN_PASSWORD?: string
  RTDN_KEY?: string
  GOOGLE_SERVICE_ACCOUNT?: string
}

export const HOUR = 3_600_000
export const DAY = 24 * HOUR

export const hex = (b: ArrayBuffer) => [...new Uint8Array(b)].map((x) => x.toString(16).padStart(2, '0')).join('')
export const sha256 = async (s: string) => hex(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(s)))

/** مقارنة لا يكشف وقتها عدد الحروف الصحيحة. */
export async function sameSecret(a: string, b: string): Promise<boolean> {
  const [x, y] = await Promise.all([sha256(a), sha256(b)])
  let diff = 0
  for (let i = 0; i < x.length; i++) diff |= x.charCodeAt(i) ^ y.charCodeAt(i)
  return diff === 0
}

export interface Config {
  trialHours: number; minVersion: number; supportEmail: string
  /** مفتوح للكل مجانًا لحد الوقت ده. 0 يعني لأ. */
  freeUntil: number
  playUrl: string
}

export async function readConfig(db: D1Database): Promise<Config> {
  const { results } = await db.prepare('SELECT key, value FROM config').all<{ key: string; value: string }>()
  const m = new Map(results.map((r) => [r.key, r.value]))
  return {
    trialHours: Number(m.get('trial_hours') ?? 24), minVersion: Number(m.get('min_version') ?? 0), supportEmail: m.get('support_email') ?? '',
    freeUntil: Number(m.get('free_until') ?? 0), playUrl: m.get('play_url') ?? '',
  }
}

export const logEvent = (db: D1Database, at: number, kind: string, deviceId: string | null, detail = '') =>
  db.prepare('INSERT INTO events (at, kind, device_id, detail) VALUES (?, ?, ?, ?)').bind(at, kind, deviceId, detail)
