// كل النصوص تدخل كـ text nodes، فلا يوجد مكان لحقن HTML.

export function h(tag, props = {}, ...children) {
  const svg = ['svg', 'g', 'rect', 'line', 'text', 'path'].includes(tag)
  const el = svg ? document.createElementNS('http://www.w3.org/2000/svg', tag) : document.createElement(tag)
  for (const [k, v] of Object.entries(props)) {
    if (k.startsWith('on')) el.addEventListener(k.slice(2), v)
    else if (k in el && !svg && k !== 'list') el[k] = v
    else if (v !== false && v != null) el.setAttribute(k, v === true ? '' : v)
  }
  el.append(...children.flat().filter((c) => c != null && c !== false))
  return el
}

export const ERRORS = {
  wrong_password: 'كلمة السر غلط.', too_many: 'محاولات كتير. استنى ربع ساعة وجرّب تاني.',
  not_configured: 'كلمة سر اللوحة مش مضبوطة على السيرفر، أو أقصر من 12 حرف (ADMIN_PASSWORD).',
  bad_days: 'اكتب عدد أيام من 1 إلى 3650.', bad_email: 'الإيميل مش صحيح.', bad_trial: 'مدة التجربة من 0 إلى 720 ساعة.', bad_version: 'رقم الإصدار مش صحيح.',
  google: 'Google Play مردّتش أو الإعداد ناقص. راجع حساب الخدمة.', not_found: 'مش موجود. حدّث الصفحة.', network: 'مفيش اتصال بالسيرفر.',
  bad_free: 'تاريخ الفترة المجانية لازم يكون خلال سنة.', bad_url: 'الرابط لازم يبدأ بـ https://', bad_remote: 'اختار النوع واكتب الماركة والموديل.',
  conflict: 'فيه نسخة أحدث اتنشرت من مكان تاني. حدّث الصفحة وعدّل تاني.', remote_exists: 'فيه ريموت بنفس النوع والماركة والموديل. عدّله أو غيّر الموديل.',
  library_full: 'المكتبة وصلت لأقصى حجم. احذف ريموتات مش مستخدمة.', codes_empty: 'مفيش أكواد. الصق الأكواد أو اختار ملف.', codes_no_codes: 'مفيش ولا كود يقدر التطبيق يبعته في الملف ده.',
  codes_too_large: 'الملف كبير أوي. الحد 200 زر.', codes_unknown_format: 'الصيغة مش معروفة. استخدم ملف Flipper أو ريموت متصدّر من التطبيق أو سطور Pronto أو NEC.',
  codes_unsupported: 'ملفات IR Plus المحوّلة مش مدعومة هنا.',
}
export class ApiError extends Error {}

/** تضبطها admin.js لتعرض شاشة الدخول. */
export const session = { expired: () => {} }

export async function api(path, method = 'GET', body) {
  let r
  try {
    r = await fetch(`/admin/api/${path}`, { method, headers: body ? { 'content-type': 'application/json' } : {}, body: body && JSON.stringify(body) })
  } catch {
    throw new ApiError(ERRORS.network)
  }
  const data = await r.json().catch(() => ({}))
  if (r.status === 401 && path !== 'login') { session.expired(); throw new ApiError('انتهت الجلسة. سجّل دخول تاني.') }
  if (!r.ok) throw new ApiError(data.error === 'bad_content' ? `فيه خانة ناقصة أو غلط: ${data.detail}` : ERRORS[data.error] ?? `حصل خطأ في السيرفر (${r.status}).`)
  return data
}

export const num = new Intl.NumberFormat('en')
export const day = (ms) => new Date(ms).toLocaleDateString('ar-EG-u-nu-latn', { day: 'numeric', month: 'short' })
export const moment = (ms) => new Date(ms).toLocaleString('ar-EG-u-nu-latn', { day: 'numeric', month: 'short', hour: 'numeric', minute: '2-digit' })
export const STATUS = { subscribed: 'مشترك', granted: 'مجاني منك', trial: 'في التجربة', expired: 'منتهي' }
export const STATE = {
  ACTIVE: 'ساري', CANCELED: 'ملغي وشغال لآخر المدة', IN_GRACE_PERIOD: 'مهلة دفع', ON_HOLD: 'الدفع فشل', PAUSED: 'متوقف مؤقتًا', EXPIRED: 'منتهي',
  PENDING: 'في انتظار الدفع', REPLACED: 'اتبدل بخطة تانية', INVALID: 'مش موجود عند Google',
}
export const KIND = {
  trial_started: 'تجربة جديدة', subscription: 'تحديث اشتراك', granted: 'وصول مجاني', revoked: 'إيقاف المجاني', deleted: 'حذف بيانات جهاز',
  login: 'دخول اللوحة', login_failed: 'محاولة دخول فاشلة', config: 'تعديل الإعدادات', content: 'نشر محتوى', remote: 'حفظ ريموت', remote_deleted: 'حذف ريموت', rtdn_test: 'إشعار تجريبي من Google',
}
export const badge = (s) => h('span', { className: `badge ${s}` }, STATUS[s])
export const ltr = (s) => h('bdi', { dir: 'ltr' }, s)

export function toast(text, bad = false) {
  document.querySelector('.toast')?.remove()
  const t = h('div', { className: `toast${bad ? ' bad' : ''}`, role: 'status' }, text)
  document.body.append(t)
  setTimeout(() => t.remove(), 4000)
}
/** زر ينفذ عملية: يتعطل أثناءها، ويعرض الخطأ. */
export function action(label, run, className = '') {
  const b = h('button', { type: 'button', className, onclick: async () => {
    b.disabled = true
    try { await run() } catch (e) { toast(e.message, true) } finally { b.disabled = false }
  } }, label)
  return b
}

export const table = (heads, rows) => h('div', { className: 'scroll' }, h('table', {}, h('thead', {}, h('tr', {}, heads.map((x) => h('th', { scope: 'col' }, x)))),
  h('tbody', {}, rows.map((r) => (r instanceof Node ? r : h('tr', {}, r.map((x) => h('td', {}, x))))))))

export const DEVICE = {
  RECEIVER: 'ريسيفر', TV: 'تلفزيون', AC: 'تكييف', PROJECTOR: 'بروجكتور', SOUND: 'صوتيات', FAN: 'مروحة', STREAMING: 'ميديا', LIGHT: 'إضاءة', OTHER: 'تاني',
}
