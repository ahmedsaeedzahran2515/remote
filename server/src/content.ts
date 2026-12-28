import type { Env } from './env.ts'

/** محتوى التطبيق والموقع الذي يتغير من اللوحة. بيانات فقط: لا كود ولا HTML. نفس الشكل في app/.../data/Content.kt. */
export interface Text { ar: string; en: string }
export interface Message {
  id: string; title: Text; body: Text; button: Text; url: string; audience: string; from: number; until: number; minVersion: number; maxVersion: number
}
export interface Content {
  messages: Message[]
  faq: { q: Text; a: Text }[]
  links: { title: Text; url: string }[]
  /** نصوص التطبيق بمفتاحها في strings.xml. */
  texts: Record<string, Text>
  /** ريموتات من مكتبة التطبيق لا تُعرض. */
  hidden: string[]
  /** ماركات تظهر أولًا في كل نوع. */
  popular: Record<string, string[]>
  /** أنواع التكييف التي تُجرَّب أولًا لكل ماركة. */
  ac: { brand: string; protocols: string[] }[]
  hiddenKinds: string[]
  off: string[]
  /** نصوص الموقع بمسارها في pages.ts. لا تُرسل للتطبيق. */
  site: Record<string, string>
}

export const KINDS = ['RECEIVER', 'TV', 'AC', 'PROJECTOR', 'SOUND', 'FAN', 'STREAMING', 'LIGHT', 'OTHER']
export const AC_PROTOCOLS = [
  'COOLIX', 'MIDEA', 'SHARP', 'GREE', 'LG', 'LG2', 'SAMSUNG', 'HAIER', 'TCL', 'HISENSE', 'TOSHIBA', 'ELECTRA', 'DAIKIN', 'DAIKIN152', 'DAIKIN216', 'PANASONIC',
  'FUJITSU', 'MITSUBISHI', 'MITSUBISHI_HEAVY',
]
export const FEATURES = ['wifiTv', 'shareResults']
const AUDIENCES = ['all', 'trial', 'expired', 'subscribed']
export const EMPTY: Content = { messages: [], faq: [], links: [], texts: {}, hidden: [], popular: {}, ac: [], hiddenKinds: [], off: [], site: {} }

/** أول خطأ يوقف الحفظ، ومعه مكانه حتى تعرضه اللوحة. */
export class BadContent extends Error {}

const LONG = 2_000
const fail = (where: string): never => { throw new BadContent(where) }
const text = (v: unknown, where: string, max: number, required = false): string => {
  // السطر الجديد مسموح، وباقي أحرف التحكم لا.
  if (typeof v !== 'string' || v.length > max || /[^\P{C}\n\u200c-\u200f]/u.test(v) || (required && !v.trim())) return fail(where)
  return v.trim()
}
const both = (v: unknown, where: string, max: number, required = false): Text => {
  const o = object(v, where)
  const t = { ar: text(o.ar, `${where}.ar`, max, required), en: text(o.en, `${where}.en`, max, required) }
  if (!t.ar !== !t.en) fail(where)
  return t
}
const object = (v: unknown, where: string): Record<string, unknown> => (v && typeof v === 'object' && !Array.isArray(v) ? (v as Record<string, unknown>) : fail(where))
const list = <T>(v: unknown, where: string, max: number, each: (x: unknown, w: string) => T): T[] => {
  if (!Array.isArray(v) || v.length > max) return fail(where)
  return v.map((x, i) => each(x, `${where}.${i + 1}`))
}
const oneOf = (all: string[]) => (v: unknown, where: string): string => (typeof v === 'string' && all.includes(v) ? v : fail(where))
const whole = (v: unknown, where: string): number => (typeof v === 'number' && Number.isSafeInteger(v) && v >= 0 ? v : fail(where))
export function httpsUrl(v: unknown, where: string, required = false): string {
  const s = text(v, where, 500, required)
  if (s && !(/^https:\/\/[^\s"'<>]+$/.test(s) && URL.canParse(s) && !new URL(s).username)) fail(where)
  return s
}
const entries = <T>(v: unknown, where: string, max: number, key: RegExp, each: (x: unknown, w: string) => T): Record<string, T> => {
  const all = Object.entries(object(v, where))
  if (all.length > max) fail(where)
  return Object.fromEntries(all.map(([k, x]) => (key.test(k) ? [k, each(x, `${where}.${k}`)] : fail(where))))
}
const unique = (v: string[], where: string) => (new Set(v.map((x) => x.toLowerCase())).size === v.length ? v : fail(where))
const brand = (v: unknown, where: string) => text(v, where, 40, true)

export function checkContent(input: unknown): Content {
  const c = object(input, 'content')
  const messages = list(c.messages, 'messages', 10, (x, w): Message => {
    const m = object(x, w)
    const r = {
      id: text(m.id, `${w}.id`, 40, true), title: both(m.title, `${w}.title`, 80, true), body: both(m.body, `${w}.body`, 500), button: both(m.button, `${w}.button`, 30),
      url: httpsUrl(m.url, `${w}.url`), audience: oneOf(AUDIENCES)(m.audience, `${w}.audience`), from: whole(m.from, `${w}.from`), until: whole(m.until, `${w}.until`),
      minVersion: whole(m.minVersion, `${w}.minVersion`), maxVersion: whole(m.maxVersion, `${w}.maxVersion`),
    }
    if (!r.url !== !r.button.ar) fail(`${w}.url`)
    if (r.until && r.until <= r.from) fail(`${w}.until`)
    return r
  })
  unique(messages.map((m) => m.id), 'messages')
  return {
    messages,
    faq: list(c.faq, 'faq', 30, (x, w) => { const f = object(x, w); return { q: both(f.q, `${w}.q`, 200, true), a: both(f.a, `${w}.a`, LONG, true) } }),
    links: list(c.links, 'links', 6, (x, w) => { const l = object(x, w); return { title: both(l.title, `${w}.title`, 40, true), url: httpsUrl(l.url, `${w}.url`, true) } }),
    texts: entries(c.texts, 'texts', 500, /^[a-z][a-z0-9_]{0,60}$/, (x, w) => both(x, w, LONG, true)),
    hidden: unique(list(c.hidden, 'hidden', 500, (x, w) => (typeof x === 'string' && /^lib_[0-9a-f]{8}$/.test(x) ? x : fail(w))), 'hidden'),
    popular: entries(c.popular, 'popular', KINDS.length, new RegExp(`^(${KINDS.join('|')})$`), (x, w) => unique(list(x, w, 40, brand), w)),
    ac: list(c.ac, 'ac', 80, (x, w) => { const a = object(x, w); return { brand: brand(a.brand, `${w}.brand`), protocols: unique(list(a.protocols, `${w}.protocols`, AC_PROTOCOLS.length, oneOf(AC_PROTOCOLS)), w) } }),
    hiddenKinds: unique(list(c.hiddenKinds, 'hiddenKinds', KINDS.length - 1, oneOf(KINDS)), 'hiddenKinds'),
    off: unique(list(c.off, 'off', FEATURES.length, oneOf(FEATURES)), 'off'),
    site: entries(c.site, 'site', 400, /^(en|ar)\.[a-zA-Z0-9.]{1,60}$/, (x, w) => text(x, w, LONG, true)),
  }
}

export interface Published { version: number; at: number; content: Content }

export async function readContent(db: D1Database): Promise<Published> {
  const r = await db.prepare('SELECT id, at, body FROM content_versions ORDER BY id DESC LIMIT 1').first<{ id: number; at: number; body: string }>()
  return r ? { version: r.id, at: r.at, content: { ...EMPTY, ...(JSON.parse(r.body) as Partial<Content>) } } : { version: 0, at: 0, content: EMPTY }
}

const KEEP = 50
/** يحفظ نسخة جديدة فوق [base] فقط. false لو حد نشر نسخة أحدث، فلا يمسح تابٌ شغلَ تابٍ آخر. */
export async function publish(db: D1Database, base: number, content: Content, note: string): Promise<boolean> {
  const added = await db.prepare(
    'INSERT INTO content_versions (at, note, body) SELECT ?1, ?2, ?3 WHERE (SELECT COALESCE(MAX(id), 0) FROM content_versions) = ?4',
  ).bind(Date.now(), note, JSON.stringify(content), base).run()
  if (!added.meta.changes) return false
  await db.prepare('DELETE FROM content_versions WHERE id NOT IN (SELECT id FROM content_versions ORDER BY id DESC LIMIT ?)').bind(KEEP).run()
  return true
}

export const libraryRevision = async (db: D1Database) =>
  Number((await db.prepare("SELECT value FROM config WHERE key = 'library_rev'").first<{ value: string }>())?.value ?? 0)
export const bumpLibrary = (db: D1Database) =>
  db.prepare("INSERT INTO config (key, value) VALUES ('library_rev', '1') ON CONFLICT (key) DO UPDATE SET value = CAST(CAST(value AS INTEGER) + 1 AS TEXT)")

/** ما يحمّله التطبيق. لا يحمل نصوص الموقع. */
export async function appContent(env: Env) {
  const [{ version, content: { site: _, ...content } }, library] = await Promise.all([readContent(env.DB), libraryRevision(env.DB)])
  return { version, library, content }
}
export const appLibrary = async (env: Env) => {
  const [rev, rows] = await env.DB.batch([
    env.DB.prepare("SELECT value FROM config WHERE key = 'library_rev'"),
    env.DB.prepare('SELECT kind, brand, model, ir FROM remotes WHERE enabled = 1 ORDER BY kind, brand, model'),
  ])
  return { revision: Number((rev!.results[0] as { value: string } | undefined)?.value ?? 0), remotes: rows!.results }
}
