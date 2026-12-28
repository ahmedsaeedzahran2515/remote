import type { Env } from './env.ts'

const API = 'https://androidpublisher.googleapis.com/androidpublisher/v3/applications'
const SCOPE = 'https://www.googleapis.com/auth/androidpublisher'

export interface Subscription {
  state: string
  productId: string
  basePlan: string
  expiresAt: number
  autoRenew: boolean
  isTest: boolean
  linkedToken: string | null
}

/** التوكن غير صالح أو ليس لهذا التطبيق. إعادة المحاولة لا تفيد. */
export class InvalidPurchase extends Error {}
/** Google لا ترد أو الإعداد ناقص. إعادة المحاولة لاحقًا قد تفيد. */
export class GoogleUnavailable extends Error {}

const b64url = (b: ArrayBuffer | string) => {
  const bytes = typeof b === 'string' ? new TextEncoder().encode(b) : new Uint8Array(b)
  return btoa(String.fromCharCode(...bytes)).replaceAll('+', '-').replaceAll('/', '_').replaceAll('=', '')
}

let cached: { account: string; token: string; until: number } | null = null

async function accessToken(env: Env): Promise<string> {
  if (!env.GOOGLE_SERVICE_ACCOUNT) throw new GoogleUnavailable('GOOGLE_SERVICE_ACCOUNT is not set')
  const account = JSON.parse(env.GOOGLE_SERVICE_ACCOUNT) as { client_email: string; private_key: string; token_uri: string }
  if (cached && cached.account === account.client_email && cached.until > Date.now()) return cached.token
  const pem = account.private_key.replace(/-----[^-]+-----/g, '').replace(/\s/g, '')
  const key = await crypto.subtle.importKey(
    'pkcs8', Uint8Array.from(atob(pem), (c) => c.charCodeAt(0)), { name: 'RSASSA-PKCS1-v1_5', hash: 'SHA-256' }, false, ['sign'],
  )
  const now = Math.floor(Date.now() / 1000)
  const body = [
    b64url(JSON.stringify({ alg: 'RS256', typ: 'JWT' })),
    b64url(JSON.stringify({ iss: account.client_email, scope: SCOPE, aud: account.token_uri, iat: now, exp: now + 3600 })),
  ].join('.')
  const jwt = `${body}.${b64url(await crypto.subtle.sign('RSASSA-PKCS1-v1_5', key, new TextEncoder().encode(body)))}`
  const r = await call(account.token_uri, {
    method: 'POST', body: new URLSearchParams({ grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer', assertion: jwt }),
  })
  if (!r.ok) throw new GoogleUnavailable(`token endpoint ${r.status}`)
  const t = (await r.json()) as { access_token: string; expires_in: number }
  cached = { account: account.client_email, token: t.access_token, until: Date.now() + (t.expires_in - 120) * 1000 }
  return t.access_token
}

async function call(url: string, init: RequestInit): Promise<Response> {
  try {
    return await fetch(url, { ...init, signal: AbortSignal.timeout(10_000) })
  } catch (e) {
    throw new GoogleUnavailable(String(e))
  }
}

interface SubscriptionV2 {
  subscriptionState?: string
  linkedPurchaseToken?: string
  acknowledgementState?: string
  testPurchase?: object
  lineItems?: { productId?: string; expiryTime?: string; autoRenewingPlan?: { autoRenewEnabled?: boolean }; offerDetails?: { basePlanId?: string } }[]
}

/** يسأل Google عن حالة الاشتراك، ويؤكد الشراء الجديد (بدون تأكيد خلال 3 أيام ترجع Google الفلوس). */
export async function verify(env: Env, token: string): Promise<Subscription> {
  const headers = { authorization: `Bearer ${await accessToken(env)}` }
  const base = `${API}/${env.PACKAGE_NAME}/purchases`
  const r = await call(`${base}/subscriptionsv2/tokens/${encodeURIComponent(token)}`, { headers })
  if (r.status === 400 || r.status === 404 || r.status === 410) throw new InvalidPurchase(`google ${r.status}`)
  if (!r.ok) throw new GoogleUnavailable(`google ${r.status}`)
  const s = (await r.json()) as SubscriptionV2
  // مع تغيير الخطة قد يكون هناك أكثر من عنصر، والأبعد انتهاءً هو الساري.
  const item = [...(s.lineItems ?? [])].sort((a, b) => time(b.expiryTime) - time(a.expiryTime))[0]
  if (!item?.productId) throw new InvalidPurchase('no line items')
  const state = (s.subscriptionState ?? '').replace('SUBSCRIPTION_STATE_', '')
  if (s.acknowledgementState === 'ACKNOWLEDGEMENT_STATE_PENDING' && GIVES_ACCESS.has(state)) {
    const ack = await call(`${base}/subscriptions/${encodeURIComponent(item.productId)}/tokens/${encodeURIComponent(token)}:acknowledge`, {
      method: 'POST', headers: { ...headers, 'content-type': 'application/json' }, body: '{}',
    })
    if (!ack.ok) throw new GoogleUnavailable(`acknowledge ${ack.status}`)
  }
  return {
    state, productId: item.productId, basePlan: item.offerDetails?.basePlanId ?? '', expiresAt: time(item.expiryTime),
    autoRenew: item.autoRenewingPlan?.autoRenewEnabled === true, isTest: s.testPurchase !== undefined, linkedToken: s.linkedPurchaseToken ?? null,
  }
}

const time = (s?: string) => (s ? Date.parse(s) || 0 : 0)

/** الملغي يفضل شغال لحد آخر المدة المدفوعة. */
export const GIVES_ACCESS = new Set(['ACTIVE', 'IN_GRACE_PERIOD', 'CANCELED'])
