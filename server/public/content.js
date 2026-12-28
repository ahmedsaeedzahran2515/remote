import { action, api, day, DEVICE, h, ltr, moment, num, table, toast } from './ui.js'

/** المنشور ونسخة التعديل. التعديل يفضل موجود بين التبويبات لحد النشر أو التراجع. */
let live, draft, index
const changed = () => live && JSON.stringify(draft) !== JSON.stringify(live.content)
async function load(force = false) {
  index ??= await fetch('/app-index.json').then((r) => r.json())
  if (!live || force || !changed()) {
    live = await api('content')
    draft = structuredClone(live.content)
  }
}
addEventListener('beforeunload', (e) => { if (changed()) e.preventDefault() })

let refreshBar = () => {}
const touch = () => refreshBar()

export function publishBar(show) {
  const note = h('input', { placeholder: 'ملاحظة للسجل (اختياري)', 'aria-label': 'ملاحظة للسجل', maxLength: 100 })
  const bar = h('div', { className: 'publish', role: 'region', 'aria-label': 'النشر' }, h('b', {}, 'فيه تعديلات لسه متنشرتش'), note,
    action('انشر', async () => {
      await api('content', 'PUT', { version: live.version, content: draft, note: note.value })
      await load(true); toast('اتنشر. الموبايلات بتاخد التعديل خلال ساعات من غير تحديث.'); await show()
    }, 'main'),
    action('تراجع', async () => { if (confirm('تلغي كل التعديلات اللي متنشرتش؟')) { await load(true); await show() } }))
  refreshBar = () => { bar.hidden = !changed() }
  refreshBar()
  return bar
}

// ---------- أدوات التحرير ----------

let uid = 0
/** خانة مربوطة بـ [o][k]. */
function field(o, k, label, props = {}) {
  const id = `f${++uid}`
  const { rows, options, ...rest } = props
  const set = (e) => { o[k] = rest.type === 'number' ? Number(e.target.value) : e.target.value; touch() }
  const input = options
    ? h('select', { id, onchange: set }, options.map(([v, t]) => h('option', { value: v, selected: o[k] === v }, t)))
    : h(rows ? 'textarea' : 'input', { id, value: o[k], rows, oninput: set, ...rest })
  return h('div', { className: 'field' }, h('label', { htmlFor: id }, label), input)
}
const pair = (o, label, max, rows) => h('div', { className: 'pair' },
  field(o, 'ar', `${label} بالعربي`, { dir: 'rtl', maxLength: max, rows }), field(o, 'en', `${label} بالإنجليزي`, { dir: 'ltr', maxLength: max, rows }))
const time = (o, k, label) => {
  const id = `f${++uid}`
  const local = (ms) => (ms ? new Date(ms - new Date(ms).getTimezoneOffset() * 60_000).toISOString().slice(0, 16) : '')
  return h('div', { className: 'field' }, h('label', { htmlFor: id }, label), h('input', { id, type: 'datetime-local', value: local(o[k]), oninput: (e) => { o[k] = e.target.value ? new Date(e.target.value).getTime() : 0; touch() } }))
}
const check = (label, on, change) => h('label', { className: 'check' }, h('input', { type: 'checkbox', checked: on, onchange: (e) => { change(e.target.checked); touch() } }), h('span', {}, label))
const toggle = (list, item, on) => { const i = list.indexOf(item); if (on && i < 0) list.push(item); if (!on && i >= 0) list.splice(i, 1) }

/** قائمة عناصر: إضافة وحذف وترتيب. */
function editor(title, hint, items, make, view, add) {
  const box = h('div', { className: 'items' })
  const draw = () => {
    box.replaceChildren(...items.map((x, i) => h('fieldset', {}, view(x), h('div', { className: 'line' },
      i > 0 && action('قدّمه', () => { items.splice(i - 1, 0, ...items.splice(i, 1)); touch(); draw() }),
      action('احذف', () => { items.splice(i, 1); touch(); draw() }, 'danger')))))
  }
  draw()
  return h('section', { className: 'card' }, h('h2', {}, title), h('p', { className: 'soft hint' }, hint), box,
    action(add, () => { items.push(make()); touch(); draw(); box.lastElementChild.querySelector('input, textarea')?.focus() }))
}
const empty = () => ({ ar: '', en: '' })
/** قائمة ماركات في سطر واحد بفواصل. */
const names = (label, get, set, hint) => {
  const id = `f${++uid}`
  return h('div', { className: 'field wide' }, h('label', { htmlFor: id }, label), h('input', { id, dir: 'ltr', value: get().join(', '), placeholder: hint,
    oninput: (e) => { set([...new Map(e.target.value.split(/[,،]/).map((x) => x.trim()).filter(Boolean).map((x) => [x.toLowerCase(), x])).values()]); touch() } }))
}

// ---------- المحتوى ----------

const AUDIENCE = [['all', 'كل الناس'], ['trial', 'اللي في التجربة'], ['expired', 'اللي تجربتهم خلصت'], ['subscribed', 'المشتركين']]
const FEATURE = { wifiTv: 'إضافة تلفزيون على الواي فاي', shareResults: 'مشاركة نتيجة التجربة' }

export async function content() {
  await load()
  const o = live.options
  return [
    editor('رسايل جوه التطبيق', 'بتظهر فوق الريموت في الشاشة الرئيسية، ويقدر المستخدم يقفلها. بتظهر واحدة بس في المرة، والأول له الأولوية.', draft.messages,
      () => ({ id: `m${Date.now().toString(36)}`, title: empty(), body: empty(), button: empty(), url: '', audience: 'all', from: 0, until: 0, minVersion: 0, maxVersion: 0 }),
      (m) => [pair(m.title, 'العنوان', 80), pair(m.body, 'النص', 500, 3), pair(m.button, 'الزرار (اختياري)', 30),
        h('div', { className: 'pair' }, field(m, 'url', 'رابط الزرار', { type: 'url', dir: 'ltr', placeholder: 'https://' }), field(m, 'audience', 'تظهر لمين', { options: AUDIENCE })),
        h('div', { className: 'pair' }, time(m, 'from', 'من (فاضي: من دلوقتي)'), time(m, 'until', 'لحد (فاضي: من غير نهاية)')),
        h('div', { className: 'pair' }, field(m, 'minVersion', 'من إصدار (0: الكل)', { type: 'number', min: 0 }), field(m, 'maxVersion', 'لحد إصدار (0: الكل)', { type: 'number', min: 0 }))], 'أضف رسالة'),
    editor('أسئلة شائعة', 'بتظهر في صفحة المساعدة في التطبيق.', draft.faq, () => ({ q: empty(), a: empty() }), (f) => [pair(f.q, 'السؤال', 200), pair(f.a, 'الإجابة', 2000, 4)], 'أضف سؤال'),
    editor('روابط في الإعدادات', 'واتساب الدعم، صفحة فيسبوك، قناة شرح. لحد 6 روابط.', draft.links, () => ({ title: empty(), url: '' }),
      (l) => [pair(l.title, 'الاسم', 40), field(l, 'url', 'الرابط', { type: 'url', dir: 'ltr', placeholder: 'https://' })], 'أضف رابط'),
    h('section', { className: 'card' }, h('h2', {}, 'اللي يظهر في التطبيق'), h('p', { className: 'soft hint' }, 'اللي تقفله هنا يختفي من شاشة الإضافة. الأجهزة المحفوظة عند الناس بتفضل شغالة.'),
      h('div', { className: 'checklist' }, o.kinds.map((k) => check(DEVICE[k], !draft.hiddenKinds.includes(k), (on) => toggle(draft.hiddenKinds, k, !on)))),
      h('div', { className: 'checklist' }, o.features.map((f) => check(FEATURE[f] ?? f, !draft.off.includes(f), (on) => toggle(draft.off, f, !on))))),
    h('section', { className: 'card' }, h('h2', {}, 'ماركات تظهر الأول'), h('p', { className: 'soft hint' }, 'اكتبها بالترتيب وبينها فاصلة. الباقي بيفضل بالترتيب الأبجدي.'),
      o.kinds.map((k) => names(DEVICE[k], () => draft.popular[k] ?? [], (v) => { if (v.length) draft.popular[k] = v; else delete draft.popular[k] }, 'Samsung, LG'))),
    editor('ماركات التكييف', 'ماركة جديدة، أو تغيير أنواع الإشارة اللي بتتجرّب الأول لماركة موجودة. بعدها بيتجرّب الباقي.', draft.ac, () => ({ brand: '', protocols: [] }),
      (a) => [field(a, 'brand', 'الماركة', { dir: 'ltr', maxLength: 40 }), h('div', { className: 'checklist' }, o.ac.map((p) => check(ltr(p), a.protocols.includes(p), (on) => toggle(a.protocols, p, on))))], 'أضف ماركة'),
    h('section', { className: 'card' }, h('h2', {}, 'النسخ المنشورة'), live.versions.length
      ? table(['النسخة', 'الوقت', 'ملاحظة', ''], live.versions.map((v, i) => [num.format(v.id), moment(v.at), v.note || '—', i === 0 ? 'المنشورة دلوقتي' : action('ارجع لها', async () => {
        if (!confirm(`ترجع للنسخة ${v.id}؟ هتتنشر فورًا.`)) return
        await api('content/restore', 'POST', { id: v.id, version: live.version })
        await load(true); toast('رجعت النسخة القديمة.'); dispatchEvent(new Event('hashchange'))
      })]))
      : h('p', { className: 'soft' }, 'لسه مفيش نسخ. التطبيق شغال بمحتواه الأصلي.')),
  ]
}

// ---------- النصوص ----------

const marks = (s) => (s.match(/%(?:\d+\$)?[a-z%]/g) ?? []).sort().join(' ')
let where = { from: 'app', q: '' }
export async function texts() {
  await load()
  const box = h('div', { className: 'items' })
  /** النص الأصلي والمعدّل، بنفس الشكل للتطبيق والموقع. */
  const rows = () => {
    if (where.from === 'app') return Object.entries(index.strings).map(([key, [ar, en]]) => ({
      key, original: { ar, en }, now: draft.texts[key],
      set: (v) => { if (v) draft.texts[key] = v; else delete draft.texts[key] },
    }))
    return [...new Set(Object.keys(live.site).map((p) => p.slice(3)))].map((key) => {
      const original = { ar: live.site[`ar.${key}`] ?? '', en: live.site[`en.${key}`] ?? '' }
      const both = { ar: draft.site[`ar.${key}`] ?? original.ar, en: draft.site[`en.${key}`] ?? original.en }
      return {
        key, original, now: both.ar !== original.ar || both.en !== original.en ? both : undefined,
        set: (v) => { for (const l of ['ar', 'en']) if (v && v[l] !== original[l]) draft.site[`${l}.${key}`] = v[l]; else delete draft.site[`${l}.${key}`] },
      }
    })
  }
  const row = (r) => {
    const value = { ...(r.now ?? r.original) }
    const error = h('p', { className: 'error', role: 'alert' })
    const input = (l) => h('textarea', { dir: l === 'ar' ? 'rtl' : 'ltr', value: value[l], rows: Math.min(6, 1 + Math.ceil(value[l].length / 45)), maxLength: 2000, 'aria-label': `${r.key} ${l === 'ar' ? 'بالعربي' : 'بالإنجليزي'}`, disabled: !r.original[l], oninput: (e) => {
      value[l] = e.target.value
      const wrong = ['ar', 'en'].some((x) => r.original[x] && (!value[x].trim() || (where.from === 'app' && marks(value[x]) !== marks(r.original[x]))))
      error.textContent = wrong ? `النص مش هيتحفظ كده: لازم يكون مكتوب، وفيه نفس الرموز${marks(r.original[l]) ? ` (${marks(r.original[l])})` : ''}.` : ''
      if (!wrong) { r.set(value.ar === r.original.ar && value.en === r.original.en ? null : { ...value }); el.classList.toggle('edited', value.ar !== r.original.ar || value.en !== r.original.en) }
      touch()
    } })
    const el = h('fieldset', { className: r.now ? 'edited' : '' }, h('legend', {}, ltr(r.key)), h('div', { className: 'pair' }, input('ar'), input('en')), error,
      action('رجّع الأصل', () => { r.set(null); touch(); el.replaceWith(row({ ...r, now: undefined })) }))
    return el
  }
  const draw = () => {
    const q = where.q.trim().toLowerCase()
    const all = rows().filter((r) => (q ? [r.key, r.original.ar, r.original.en, r.now?.ar, r.now?.en].some((t) => t?.toLowerCase().includes(q)) : true)).sort((a, b) => !!b.now - !!a.now)
    box.replaceChildren(...(all.length ? all.slice(0, 40).map(row) : [h('p', { className: 'soft' }, 'مفيش نص مطابق.')]), ...(all.length > 40 ? [h('p', { className: 'soft' }, `فيه ${num.format(all.length - 40)} نص كمان. ابحث عشان توصل لهم.`)] : []))
  }
  let timer
  const search = h('input', { type: 'search', value: where.q, placeholder: 'اكتب جزء من النص زي ما هو ظاهر', 'aria-label': 'ابحث في النصوص', oninput: () => { clearTimeout(timer); timer = setTimeout(() => { where.q = search.value; draw() }, 200) } })
  const seg = h('div', { className: 'seg', role: 'group', 'aria-label': 'المكان' }, [['app', 'التطبيق'], ['site', 'الموقع والخصوصية والشروط']].map(([k, t]) => h('button', { type: 'button', 'aria-pressed': String(where.from === k), onclick: (e) => {
    where.from = k
    for (const b of seg.children) b.setAttribute('aria-pressed', String(b === e.currentTarget))
    draw()
  } }, t)))
  draw()
  return [seg, h('div', { className: 'filters' }, search), h('section', { className: 'card' }, h('h2', {}, 'النصوص'), h('p', { className: 'soft hint' }, ['الرموز زي ', ltr('%1$s'), ' بتتبدل برقم أو اسم، فسيبها زي ما هي. الموقع بيتحدث خلال 5 دقايق.']), box)]
}

// ---------- الريموتات ----------

let look = { q: '', kind: '' }
export async function library() {
  await load()
  const [{ remotes }, { results }] = await Promise.all([api('remotes'), api('results')])
  const score = new Map(results.map((r) => [r.remote, r]))
  const mine = new Set(remotes.filter((r) => r.enabled).map((r) => r.kind + r.brand + r.model))
  const body = h('tbody')
  const count = h('p', { className: 'soft hint' })
  const draw = () => {
    const q = look.q.trim().toLowerCase()
    const found = index.library.filter(([, k, b, m]) => (!look.kind || k === look.kind) && `${b} ${m}`.toLowerCase().includes(q))
    count.textContent = `${num.format(found.length)} ريموت. شيل العلامة عن اللي مش شغال عشان يختفي من الاختيارات.`
    body.replaceChildren(...found.slice(0, 100).map(([id, k, b, m]) => {
      const s = score.get(id)
      return h('tr', {}, h('td', {}, check(ltr(`${b} ${m}`), !draft.hidden.includes(id), (on) => toggle(draft.hidden, id, !on))), h('td', {}, DEVICE[k]),
        h('td', {}, mine.has(k + b + m) ? 'متبدّل بنسختك' : ''), h('td', {}, s ? `${num.format(s.worked)} اشتغل، ${num.format(s.failed)} لأ` : '—'))
    }))
  }
  let timer
  const search = h('input', { type: 'search', value: look.q, placeholder: 'ماركة أو موديل', 'aria-label': 'ماركة أو موديل', oninput: () => { clearTimeout(timer); timer = setTimeout(() => { look.q = search.value; draw() }, 200) } })
  const kind = h('select', { 'aria-label': 'النوع', onchange: () => { look.kind = kind.value; draw() } }, h('option', { value: '' }, 'كل الأنواع'), Object.entries(DEVICE).map(([k, v]) => h('option', { value: k, selected: look.kind === k }, v)))
  draw()
  const go = (id) => { location.hash = `remote/${id}` }
  return [
    h('section', { className: 'card' }, h('h2', {}, 'ريموتات أضفتها'), remotes.length
      ? table(['النوع', 'الريموت', 'الأزرار', 'الحالة', 'آخر تعديل', ''], remotes.map((r) => [DEVICE[r.kind], ltr(`${r.brand} ${r.model}`), num.format(r.buttons), r.enabled ? 'منشور' : 'مقفول', day(r.updated_at), action('عدّل', () => go(r.id))]))
      : h('p', { className: 'soft hint' }, 'لسه مفيش. أضف ريموت وهيوصل لكل الموبايلات من غير تحديث.'),
    action('أضف ريموت', () => go('new'), 'main')),
    h('section', { className: 'card' }, h('h2', {}, 'المكتبة اللي جوه التطبيق'), h('div', { className: 'filters' }, search, kind), count,
      h('div', { className: 'scroll' }, h('table', {}, h('thead', {}, h('tr', {}, ['الريموت', 'النوع', '', 'تجارب الناس'].map((x) => h('th', { scope: 'col' }, x)))), body))),
  ]
}

export async function remote(id) {
  await load()
  const r = id === 'new' ? { id: null, kind: 'TV', brand: '', model: '', ir: '', enabled: 1 } : (await api(`remotes/${id}`)).remote
  const form = { kind: r.kind, brand: r.brand, model: r.model, text: r.ir, enabled: !!r.enabled }
  const out = h('div', { role: 'status' })
  const brands = h('datalist', { id: 'brands' }, [...new Set(index.library.map((x) => x[2]))].sort().map((b) => h('option', { value: b })))
  const model = field(form, 'model', 'الموديل', { dir: 'ltr', maxLength: 60, required: true })
  const code = field(form, 'text', 'الأكواد', { rows: 12, dir: 'ltr', spellcheck: false, className: 'code' })
  const list = (title, x) => x.length > 0 && h('p', {}, h('b', {}, `${title} (${num.format(x.length)}): `), ltr(x.join('، ')))
  const clean = (name) => name.replace(/\.[^.]+$/, '').replace(/_/g, ' ').trim().slice(0, 60)
  const send = (body) => api('remotes', 'POST', { id: r.id, ...form, ...body })
  let files = []
  const file = h('input', { type: 'file', id: 'file', multiple: r.id === null, accept: '.ir,.txt,.json,.csv', onchange: async () => {
    files = [...file.files]
    code.hidden = model.hidden = files.length > 1
    model.querySelector('input').required = files.length < 2
    if (files.length !== 1) { out.replaceChildren(files.length ? h('p', {}, `${num.format(files.length)} ملف. كل ملف هيبقى ريموت، واسمه هو الموديل.`) : ''); return }
    const text = await files[0].text()
    form.text = code.querySelector('textarea').value = text
    if (!form.model) form.model = model.querySelector('input').value = clean(files[0].name)
  } })
  const done = (t) => { toast(t); location.hash = 'library' }
  return [
    h('a', { href: '#library', className: 'back' }, 'رجوع للريموتات'),
    h('form', { className: 'card', onsubmit: (e) => { e.preventDefault(); save.click() } }, h('h2', {}, r.id ? ltr(`${r.brand} ${r.model}`) : 'ريموت جديد'),
      h('div', { className: 'pair' }, field(form, 'kind', 'النوع', { options: Object.entries(DEVICE) }), field(form, 'brand', 'الماركة', { dir: 'ltr', maxLength: 40, list: 'brands', required: true })), brands, model,
      h('div', { className: 'field' }, h('label', { htmlFor: 'file' }, r.id ? 'بدّل الأكواد بملف' : 'اختار ملف أو أكتر'), file,
        h('small', {}, 'ملف Flipper (‎.ir)، أو ريموت متصدّر من التطبيق، أو سطر لكل زرار: الاسم وبعده كود Pronto أو NEC. ارفع أكواد مسموح لك تنشرها بس.')),
      code, check('منشور في التطبيق', form.enabled, (on) => { form.enabled = on }), out,
      h('div', { className: 'line' }, action('افحص الأكواد', async () => {
        const c = await api('remotes/check', 'POST', { text: files.length > 1 ? await files[0].text() : form.text })
        out.replaceChildren(...[list('أزرار هتشتغل', c.buttons), list('أزرار مش مدعومة وهتتشال', c.skipped)].filter(Boolean))
      }), save()),
    ),
    r.id && h('section', { className: 'card' }, h('h2', {}, 'حذف الريموت'), h('p', { className: 'soft hint' }, 'هيختفي من الاختيارات. اللي حفظه على موبايله بيفضل عنده.'), action('احذف', async () => {
      if (!confirm(`تحذف ${r.brand} ${r.model}؟`)) return
      await api(`remotes/${r.id}`, 'DELETE'); done('اتحذف الريموت.')
    }, 'danger')),
  ].filter(Boolean)

  function save() {
    const b = action('احفظ وانشر', async () => {
      if (files.length < 2) { const s = await send({}); return done(`اتنشر بـ ${num.format(s.buttons)} زرار.`) }
      if (!form.brand.trim()) throw new Error('اكتب الماركة الأول.')
      const failed = []
      let ok = 0
      for (const f of files) {
        try { await send({ model: clean(f.name), text: await f.text() }); ok++ } catch (e) { failed.push(`${f.name}: ${e.message}`) }
      }
      if (!failed.length) return done(`اتنشر ${num.format(ok)} ريموت.`)
      out.replaceChildren(h('p', {}, `اتنشر ${num.format(ok)}، وفشل ${num.format(failed.length)}:`), h('ul', {}, failed.map((x) => h('li', {}, x))))
    }, 'main')
    save.click = () => b.click()
    return b
  }
}
