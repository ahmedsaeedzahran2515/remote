import { type Context, Hono } from 'hono'
import { html, raw } from 'hono/html'
import { readContent } from './content.ts'
import { type Env, readConfig } from './env.ts'

type Lang = 'en' | 'ar'
type Page = '' | 'privacy' | 'terms'
const UPDATED = '2026-12-28'

const T = {
  en: {
    name: 'Remote Control', other: 'العربية', privacy: 'Privacy', terms: 'Terms', home: 'Home',
    title: 'Remote Control: the remote for the devices you own',
    description: 'Turn an Android phone with an IR blaster into a remote for TVs, receivers, air conditioners, projectors and more.',
    h1: 'Lost the remote? Use your phone.',
    lead: 'Remote Control uses the infrared blaster in your Android phone to run TVs, receivers, air conditioners, projectors, soundbars, fans and lights.',
    get: 'Get it on Google Play', soon: 'Coming soon to Google Play', trial: 'Free for the first day, then a subscription. No account needed.',
    shots: ['The remote for a saved device', 'Choosing the type of device to add', 'Trying a remote before saving it'],
    how: 'From box to working remote',
    steps: [
      ['Pick the device', 'Choose what it is and its brand. The library is built into the app, so this works without internet.'],
      ['Try before you save', 'Point the phone and press a few buttons. If nothing happens, move to the next remote for that brand.'],
      ['No match? Search for the code', 'The app sends codes one after another. Tap the button when your device reacts, and it narrows down to the exact code.'],
    ],
    more: 'Make it yours',
    features: [
      ['Move any button', 'Swap two buttons, rename them, or give a button a different code.'],
      ['Bring your own codes', 'Import Flipper, LIRC and Pronto files, or a remote a friend shared.'],
      ['Every device in one place', 'Switch between the TV, the receiver and the air conditioner with one tap.'],
      ['Arabic and English', 'The number keys and arrows stay where your fingers expect them in both.'],
    ],
    faq: 'Before you install',
    qa: [
      ['Does my phone have an IR blaster?', 'Many Xiaomi, Redmi, POCO, HONOR and Huawei phones have one, usually a small dark dot on the top edge. Most Samsung and Pixel phones do not. The app checks your phone when it opens, before you pay for anything.'],
      ['Will it work with my device?', 'It works with devices that came with an infrared remote and use a code the app knows or can find. Devices with Bluetooth-only remotes will not respond. Try yours during the free day.'],
      ['How do the free day and subscription work?', 'You get every feature for one day from the first time you open the app, and nothing is charged. After that, choose a plan in the app. Google Play shows the price in your currency and handles payment and cancellation.'],
      ['What happens to my remotes if I stop paying?', 'They stay saved on your phone, and you can still export them. Sending commands resumes when you subscribe again.'],
    ],
  },
  ar: {
    name: 'Remote Control', other: 'English', privacy: 'الخصوصية', terms: 'الشروط', home: 'الرئيسية',
    title: 'Remote Control: ريموت لكل الأجهزة اللي عندك',
    description: 'حوّل موبايل أندرويد فيه IR Blaster لريموت للتلفزيون والريسيفر والتكييف والبروجكتور وأكتر.',
    h1: 'الريموت ضاع؟ استخدم موبايلك.',
    lead: 'Remote Control بيستخدم الأشعة تحت الحمراء في موبايلك الأندرويد عشان يشغّل التلفزيون والريسيفر والتكييف والبروجكتور والسماعات والمراوح والإضاءة.',
    get: 'نزّله من Google Play', soon: 'قريبًا على Google Play', trial: 'أول يوم مجاني، وبعده اشتراك. من غير حساب.',
    shots: ['ريموت جهاز محفوظ', 'اختيار نوع الجهاز', 'تجربة الريموت قبل حفظه'],
    how: 'من أول فتح لريموت شغّال',
    steps: [
      ['اختار الجهاز', 'حدد نوعه وماركته. المكتبة جوه التطبيق، فالخطوة دي شغالة من غير نت.'],
      ['جرّب قبل ما تحفظ', 'وجّه الموبايل واضغط كام زر. لو مفيش استجابة، انتقل للريموت اللي بعده لنفس الماركة.'],
      ['مفيش واحد مناسب؟ ابحث عن الكود', 'التطبيق بيبعت الأكواد ورا بعض. اضغط لما الجهاز يستجيب، وهو يوصل للكود بالظبط.'],
    ],
    more: 'ظبّطه على مزاجك',
    features: [
      ['غيّر مكان أي زر', 'بدّل زرين، أو غيّر اسمهم، أو خلّي زر يبعت كود تاني.'],
      ['هات أكوادك معاك', 'استورد ملفات Flipper وLIRC وPronto، أو ريموت حد شاركه معاك.'],
      ['كل أجهزتك في مكان واحد', 'اتنقل بين التلفزيون والريسيفر والتكييف بضغطة.'],
      ['عربي وإنجليزي', 'الأرقام والأسهم في مكانها المعتاد في اللغتين.'],
    ],
    faq: 'قبل ما تنزّله',
    qa: [
      ['موبايلي فيه IR Blaster؟', 'موبايلات كتير من Xiaomi وRedmi وPOCO وHONOR وHuawei فيها، وغالبًا نقطة غامقة صغيرة في الحافة العلوية. أغلب موبايلات Samsung وPixel مفيهاش. التطبيق بيفحص موبايلك أول ما تفتحه وقبل ما تدفع أي حاجة.'],
      ['هيشتغل مع جهازي؟', 'بيشتغل مع الأجهزة اللي ريموتها الأصلي بالأشعة وكودها معروف للتطبيق أو يقدر يلاقيه. الأجهزة اللي ريموتها بلوتوث بس مش هتستجيب. جرّب جهازك في اليوم المجاني.'],
      ['اليوم المجاني والاشتراك بيشتغلوا إزاي؟', 'كل المميزات مفتوحة يوم كامل من أول مرة تفتح التطبيق، ومن غير أي خصم. بعدها اختار خطة من جوه التطبيق. Google Play بيعرض السعر بعملتك، وهو المسؤول عن الدفع والإلغاء.'],
      ['لو وقفت الاشتراك، ريموتاتي هتروح؟', 'لا، بتفضل محفوظة على موبايلك وتقدر تصدّرها. الإرسال بيرجع لما تشترك تاني.'],
    ],
  },
} as const

type Section = [title: string, ...paragraphs: string[]]

/** يطابق ما يفعله الكود فعلًا: راجعه مع كل تغيير في access.ts أو في التطبيق. */
const PRIVACY: Record<Lang, Section[]> = {
  en: [
    ['The short version', 'Your remotes, codes and settings stay on your phone. There are no accounts, ads or analytics. Our server stores only what it needs to run the free day and check subscriptions.'],
    ['What our server stores', 'A device identifier: a one-way hash made on your phone from its Android ID. We cannot turn it back into the Android ID.', 'A random support code, the date you first opened the app, the last time the app checked in, the app version, and when your free day ends.', 'If you subscribe: the purchase token from Google Play, the plan, its status and its end date. We do not receive your name, email or card details.'],
    ['Your IP address', 'Our hosting provider, Cloudflare, processes your IP address to deliver the service and block abuse. We do not store it with your device record.'],
    ['Who else is involved', 'Google Play handles payment. Cloudflare hosts the server and its database. We do not sell data or share it with anyone else.'],
    ['Optional test results', 'If you turn on "Share test results", the app sends the device type, brand, remote number and whether it worked. We only keep totals. Nothing links a result to you or your phone. It is off until you turn it on.'],
    ['Permissions in the app', 'The infrared and vibration permissions run the remote. Internet access is used for the subscription check, new remotes and messages from us, optional test results and the Wi-Fi TV remote. Downloading new remotes and messages sends nothing about you or your phone. Local network access is requested only when you add a TV over Wi-Fi.'],
    ['Backups', 'Android may include your saved remotes in your own Google backup. You control that in your phone settings.'],
    ['How long we keep it', 'Records of devices that never subscribed are deleted two years after their last check-in. Our activity log is deleted after 400 days.'],
    ['Deleting your data', 'Send us the support code shown in the app under Settings, and we will delete the record linked to it. Deleting the app removes the remotes stored on your phone.'],
    ['Children', 'The app is not directed at children under 13.'],
    ['Changes', 'If this policy changes, the new version and its date will appear on this page.'],
  ],
  ar: [
    ['باختصار', 'ريموتاتك وأكوادك وإعداداتك بتفضل على موبايلك. مفيش حسابات ولا إعلانات ولا تحليلات. السيرفر بيخزن بس اللي محتاجه لليوم المجاني وفحص الاشتراك.'],
    ['السيرفر بيخزن إيه', 'معرّف للجهاز: بصمة باتجاه واحد بتتعمل على موبايلك من Android ID، ومنقدرش نرجعها لأصلها.', 'كود دعم عشوائي، وتاريخ أول فتح للتطبيق، وآخر مرة التطبيق اتصل فيها بالسيرفر، وإصدار التطبيق، وميعاد انتهاء اليوم المجاني.', 'لو اشتركت: رمز الشراء من Google Play، والخطة، وحالتها، وتاريخ انتهائها. مبيوصلناش اسمك ولا إيميلك ولا بيانات الكارت.'],
    ['عنوان IP', 'شركة الاستضافة Cloudflare بتعالج عنوان IP عشان توصّل الخدمة وتمنع إساءة الاستخدام. إحنا مش بنخزنه مع سجل جهازك.'],
    ['مين تاني بيشارك', 'Google Play مسؤول عن الدفع. Cloudflare بتستضيف السيرفر وقاعدة البيانات. مش بنبيع البيانات ولا بنشاركها مع حد تاني.'],
    ['نتايج التجربة (اختياري)', 'لو شغّلت "ابعت نتيجة التجربة"، التطبيق بيبعت نوع الجهاز والماركة ورقم الريموت واشتغل ولا لأ. بنحتفظ بالمجموع بس، ومفيش حاجة تربط النتيجة بيك أو بموبايلك. الاختيار ده مقفول لحد ما تشغّله.'],
    ['أذونات التطبيق', 'إذن الأشعة والاهتزاز لتشغيل الريموت. الإنترنت لفحص الاشتراك، وتنزيل الريموتات الجديدة ورسايلنا، ونتايج التجربة الاختيارية وريموت التلفزيون على الواي فاي. تنزيل الريموتات والرسايل مش بيبعت أي حاجة عنك أو عن موبايلك. إذن الشبكة المحلية بيتطلب بس لما تضيف تلفزيون على الواي فاي.'],
    ['النسخ الاحتياطي', 'أندرويد ممكن يضم ريموتاتك لنسختك الاحتياطية على حسابك في Google. تقدر تتحكم في ده من إعدادات الموبايل.'],
    ['بنحتفظ بالبيانات قد إيه', 'سجلات الأجهزة اللي عمرها ما اشتركت بتتمسح بعد سنتين من آخر اتصال. سجل النشاط بيتمسح بعد 400 يوم.'],
    ['حذف بياناتك', 'ابعت لنا كود الدعم الموجود في إعدادات التطبيق، وهنحذف السجل المرتبط بيه. وحذف التطبيق بيمسح الريموتات المحفوظة على موبايلك.'],
    ['الأطفال', 'التطبيق مش موجه للأطفال تحت 13 سنة.'],
    ['التعديلات', 'لو السياسة اتغيرت، النسخة الجديدة وتاريخها هيظهروا في الصفحة دي.'],
  ],
}

const TERMS: Record<Lang, Section[]> = {
  en: [
    ['Using the app', 'You may use Remote Control on devices you own or are allowed to operate. Do not use it to interfere with other people’s devices.'],
    ['Free day', 'Every feature is free for 24 hours from the first time you open the app on a phone. The free day is available once per phone and starts without payment details.'],
    ['Subscription', 'After the free day you need a subscription to send commands. Google Play shows the price and billing period before you confirm. It renews automatically until you cancel.'],
    ['Cancelling and refunds', 'Cancel any time in Google Play under Payments & subscriptions. You keep access until the end of the period you paid for. Refunds follow Google Play’s policy and the law where you live.'],
    ['What we cannot promise', 'Infrared is one-way: the app can send a command but cannot know whether a device received it. Some devices will not respond. Some codes, especially during a search, may change a setting or switch off a nearby device.', 'Do not use the app for anything where a missed or unexpected command could cause harm, such as heaters or medical equipment.'],
    ['Liability', 'The app is provided as it is. As far as the law allows, we are not responsible for indirect losses from using it. Nothing here limits rights you have by law.'],
    ['Brands', 'Brand names identify compatible devices and belong to their owners, who do not make or endorse this app.'],
    ['Changes', 'We may update these terms. The current version and its date are always on this page.'],
  ],
  ar: [
    ['استخدام التطبيق', 'استخدم Remote Control مع الأجهزة بتاعتك أو المسموح لك تشغّلها. متستخدمهوش لإزعاج الناس أو التحكم في أجهزتهم.'],
    ['اليوم المجاني', 'كل المميزات مجانية لمدة 24 ساعة من أول مرة تفتح فيها التطبيق على الموبايل. اليوم المجاني مرة واحدة لكل موبايل، ومن غير بيانات دفع.'],
    ['الاشتراك', 'بعد اليوم المجاني لازم اشتراك عشان ترسل أوامر. Google Play بيعرض السعر ومدة الدفع قبل ما تأكد، والاشتراك بيتجدد تلقائيًا لحد ما تلغيه.'],
    ['الإلغاء والاسترداد', 'تقدر تلغي في أي وقت من Google Play في «الدفعات والاشتراكات»، وتفضل تستخدم التطبيق لآخر المدة المدفوعة. الاسترداد حسب سياسة Google Play والقانون في بلدك.'],
    ['اللي منقدرش نضمنه', 'الأشعة اتجاه واحد: التطبيق بيبعت الأمر ومش بيعرف الجهاز استلمه ولا لأ. فيه أجهزة مش هتستجيب، وفيه أكواد، خصوصًا وقت البحث، ممكن تغيّر إعداد أو تقفل جهاز قريب.', 'متستخدمش التطبيق في حاجة ممكن أمر ضايع أو غير متوقع فيها يسبب ضرر، زي الدفايات أو الأجهزة الطبية.'],
    ['المسؤولية', 'التطبيق مقدَّم كما هو. في الحدود اللي يسمح بيها القانون، إحنا مش مسؤولين عن الخسائر غير المباشرة من استخدامه. ومفيش حاجة هنا بتقلل حقوقك القانونية.'],
    ['الماركات', 'أسماء الماركات للتعريف بالأجهزة المتوافقة بس، وهي ملك لأصحابها، وهم مش مشاركين في التطبيق.'],
    ['التعديلات', 'ممكن نحدّث الشروط. النسخة الحالية وتاريخها دايمًا في الصفحة دي.'],
  ],
}

/** كل نصوص الموقع في مكان واحد. مسار النص (مثل en.home.h1 أو ar.privacy.2.1) هو مفتاح تعديله من اللوحة. */
const DEFAULTS = {
  en: { home: T.en, privacy: PRIVACY.en, terms: TERMS.en },
  ar: { home: T.ar, privacy: PRIVACY.ar, terms: TERMS.ar },
}
type Texts = { home: (typeof T)[Lang]; privacy: Section[]; terms: Section[] }

/** نسخة من [v] بعد تطبيق [change] على كل نص، ومعه مساره. */
function mapTexts(v: unknown, at: string, change: (path: string, text: string) => string): unknown {
  if (typeof v === 'string') return change(at, v)
  if (Array.isArray(v)) return v.map((x, i) => mapTexts(x, `${at}.${i}`, change))
  return Object.fromEntries(Object.entries(v as object).map(([k, x]) => [k, mapTexts(x, `${at}.${k}`, change)]))
}

export function siteTexts(): Record<string, string> {
  const all: Record<string, string> = {}
  for (const lang of ['ar', 'en'] as const) mapTexts(DEFAULTS[lang], lang, (path, text) => (all[path] = text))
  return all
}

interface Site { t: Texts; playUrl: string; email: string; updated: string }

/** النصوص الأصلية وفوقها تعديلات اللوحة. لو القاعدة وقعت، الموقع يفضل شغال بنصوصه الأصلية. */
async function site(env: Env, lang: Lang, page: Page): Promise<Site> {
  try {
    const [cfg, { at, content }] = await Promise.all([readConfig(env.DB), readContent(env.DB)])
    const changed = Object.keys(content.site).some((k) => k.startsWith(`${lang}.${page}.`))
    const t = mapTexts(DEFAULTS[lang], lang, (path, text) => content.site[path] ?? text) as Texts
    return { t, playUrl: cfg.playUrl || env.PLAY_URL, email: cfg.supportEmail, updated: changed ? new Date(at).toISOString().slice(0, 10) : UPDATED }
  } catch (e) {
    console.error(e)
    return { t: DEFAULTS[lang], playUrl: env.PLAY_URL, email: '', updated: UPDATED }
  }
}

const path = (lang: Lang, page: Page) => `${lang === 'ar' ? '/ar' : ''}/${page}`

function layout(t: (typeof T)[Lang], lang: Lang, page: Page, title: string, body: unknown) {
  const to: Lang = lang === 'ar' ? 'en' : 'ar'
  return html`<!doctype html>
<html lang="${lang}" dir="${lang === 'ar' ? 'rtl' : 'ltr'}">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>${title}</title>
<meta name="description" content="${t.description}">
<meta property="og:title" content="${title}">
<meta property="og:description" content="${t.description}">
<meta name="color-scheme" content="light dark">
<link rel="icon" href="/icon.svg" type="image/svg+xml">
<link rel="alternate" hreflang="en" href="${path('en', page)}">
<link rel="alternate" hreflang="ar" href="${path('ar', page)}">
<link rel="stylesheet" href="/site.css">
</head>
<body>
<header class="bar wrap">
  <a class="brand" href="${path(lang, '')}"><img src="/icon.svg" alt="" width="36" height="36"><span dir="ltr">${t.name}</span></a>
  <a class="lang" href="${path(to, page)}" lang="${to}" hreflang="${to}">${t.other}</a>
</header>
<main>${body}</main>
<footer class="wrap foot">
  <span dir="ltr">${t.name}</span>
  <nav><a href="${path(lang, 'privacy')}">${t.privacy}</a><a href="${path(lang, 'terms')}">${t.terms}</a></nav>
</footer>
</body>
</html>`
}

const landing = (t: (typeof T)[Lang], lang: Lang, playUrl: string) => {
  const shot = (n: string, alt: string) => html`<img src="/shot-${lang}-${n}.webp" alt="${alt}" width="720" height="1402">`
  return html`
<section class="hero wrap">
  <div>
    <h1>${t.h1}</h1>
    <p class="lead">${t.lead}</p>
    ${playUrl ? html`<a class="cta" href="${playUrl}">${t.get}</a>` : html`<p class="cta soon">${t.soon}</p>`}
    <p class="small">${t.trial}</p>
  </div>
  <div class="phones">${shot('remote', t.shots[0])}${shot('add', t.shots[1])}</div>
</section>
<section class="wrap how">
  <h2>${t.how}</h2>
  <div class="split">
    <ol>${t.steps.map(([h, p]) => html`<li><h3>${h}</h3><p>${p}</p></li>`)}</ol>
    <div class="phone">${shot('try', t.shots[2])}</div>
  </div>
</section>
<section class="wrap">
  <h2>${t.more}</h2>
  <dl class="features">${t.features.map(([h, p]) => html`<div><dt>${h}</dt><dd>${p}</dd></div>`)}</dl>
</section>
<section class="wrap faq">
  <h2>${t.faq}</h2>
  ${t.qa.map(([q, a]) => html`<details><summary>${q}</summary><p>${a}</p></details>`)}
</section>`
}

const legal = (lang: Lang, title: string, sections: Section[], email: string, updated: string) => {
  const contact: Section = lang === 'ar' ? ['التواصل'] : ['Contact']
  const via = lang === 'ar' ? 'راسلنا من بيانات التواصل في صفحة التطبيق على Google Play.' : 'Use the contact details on the app’s Google Play page.'
  return html`<article class="wrap legal">
  <h1>${title}</h1>
  <p class="small">${lang === 'ar' ? 'آخر تحديث' : 'Last updated'}: <time datetime="${updated}">${updated}</time></p>
  ${sections.map(([h, ...ps]) => html`<h2>${h}</h2>${ps.map((p) => html`<p>${p}</p>`)}`)}
  <h2>${contact[0]}</h2>
  <p>${email ? html`<a href="mailto:${email}">${email}</a>` : via}</p>
</article>`
}

export const pages = new Hono<{ Bindings: Env }>()

for (const lang of ['en', 'ar'] as const) {
  const cache = (c: Context) => c.header('cache-control', 'public, max-age=300')
  pages.get(path(lang, ''), async (c) => {
    cache(c)
    const { t: { home: t }, playUrl } = await site(c.env, lang, '')
    return c.html(layout(t, lang, '', t.title, landing(t, lang, playUrl)))
  })
  if (lang === 'ar') pages.get('/ar', (c) => c.redirect('/ar/', 301))
  for (const [page, title] of [
    ['privacy', lang === 'ar' ? 'سياسة الخصوصية' : 'Privacy policy'],
    ['terms', lang === 'ar' ? 'شروط الاستخدام' : 'Terms of use'],
  ] as const) {
    pages.get(path(lang, page), async (c) => {
      cache(c)
      const { t, email, updated } = await site(c.env, lang, page)
      return c.html(layout(t.home, lang, page, `${title} · ${t.home.name}`, legal(lang, title, t[page], email, updated)))
    })
  }
}

pages.get('/admin', (c) => {
  c.header('cache-control', 'no-store')
  c.header('x-robots-tag', 'noindex')
  return c.html(html`<!doctype html>
<html lang="ar" dir="rtl">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>لوحة تحكم Remote Control</title>
<meta name="color-scheme" content="light dark">
<link rel="icon" href="/icon.svg" type="image/svg+xml">
<link rel="stylesheet" href="/admin.css">
</head>
<body><div id="app"></div><noscript>اللوحة محتاجة JavaScript.</noscript>${raw('<script type="module" src="/admin.js"></script>')}</body>
</html>`)
})
