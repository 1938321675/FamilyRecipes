;(() => {
// BEGIN trainer.mjs
// 与 FoodModel 共用格式：0 为确认食材，1 为误提，-1 表示同源冲突。
function clean(s) {
  return s.replace(/^[\x00-\x20]+|[\x00-\x20]+$/g, '')
}

function names(rows) {
  if (!Array.isArray(rows)) throw Error('食材行格式错误')
  return rows.map(row => {
    if (!Array.isArray(row) || row.length !== 3 || !row.every(x => typeof x === 'string'))
      throw Error('食材行格式错误')
    return clean(row[1])
  })
}

function labels(samples) {
  const result = new Map()
  for (const s of samples) {
    if (s.type === 'correct') {
      result.clear()
      for (const name of names(s.foods)) if (name) result.set(name, 0)
    } else if (s.type === 'food_correction') {
      const before = names(s.before), after = names(s.after), links = s.positions
      if (!Array.isArray(links) || links.length !== before.length || typeof s.manual !== 'boolean')
        throw Error('纠错行格式错误')
      const linked = new Set()
      for (const i of links) {
        if (i === -1) continue
        if (!Number.isInteger(i) || i < 0 || i >= after.length || linked.has(i)) throw Error('纠错位置无效')
        linked.add(i)
      }
      // 不从手动表、清空或同时增删推断误提。保留行不新增正例，回补撤销旧负例。
      const kept = new Set(after)
      for (const name of kept) if (result.get(name) === 1) result.delete(name)
      before.forEach((name, i) => {
        if (!name || kept.has(name)) return
        result.delete(name)
        if (!s.manual && links[i] === -1 && linked.size && linked.size === after.length) result.set(name, 1)
      })
    } else if (s.type !== 'step_correction') throw Error('学习类型无效')
  }
  return result
}

function features(name) {
  const chars = Array.from(name, c => c.codePointAt(0))
  return new Set(['l' + Math.min(chars.length, 12), 'p' + chars[0], 's' + chars[chars.length - 1],
    ...chars.map(c => 'c' + c)])
}

// 等先验朴素贝叶斯：两类按较小类规模折算，平滑后的对数似然比以万分之一为单位。
function fit(groups) {
  const counts = new Map(), total = [0, 0]
  for (const group of groups) for (const [name, y] of group) {
    total[y]++
    for (const k of features(name)) {
      if (!counts.has(k)) counts.set(k, [0, 0])
      counts.get(k)[y]++
    }
  }
  const weights = {}, m = Math.min(...total)
  for (const [k, [p, n]] of counts) {
    const w = Math.round(10000 * Math.log((1 + n * m / total[1]) / (1 + p * m / total[0])))
    if (w) weights[k] = w
  }
  return weights
}

function score(model, name) {
  if (!model?.weights || !name || !clean(name)) return 0
  let sum = 0
  for (const k of features(clean(name))) sum += model.weights[k] || 0
  return 1 / (1 + Math.exp(-sum / 10000))
}

function validateSplit(groups, positive, negative) {
  // 优先留出一个混合来源，否则各留一个纯来源；同类候选取最小组。
  const smallest = []
  for (const g of groups) {
    let mask = 0
    for (const y of g.values()) mask |= 1 << y
    if (!smallest[mask] || g.size < smallest[mask].size) smallest[mask] = g
  }
  for (const test of [[smallest[3]], [smallest[1], smallest[2]]]) {
    if (test.includes(undefined) || groups.length - test.length < 2) continue
    const left = [positive, negative]
    for (const g of test) for (const y of g.values()) left[y]--
    if (Math.min(...left) < 3) continue
    const model = {weights: fit(groups.filter(g => !test.includes(g)))}
    const matrix = {tp: 0, fp: 0, tn: 0, fn: 0}
    for (const g of test) for (const [name, y] of g)
      matrix[score(model, name) >= 0.8 ? (y ? 'tp' : 'fp') : (y ? 'fn' : 'tn')]++
    return matrix
  }
  return null
}

function train(dishes) {
  const sources = new Map()
  for (const {group, samples} of dishes) {
    if (!Number.isSafeInteger(group) || group < 1 || !Array.isArray(samples)) throw Error('菜品来源或样本无效')
    if (!sources.has(group)) sources.set(group, new Map())
    const source = sources.get(group)
    for (const [name, y] of labels(samples)) source.set(name, source.has(name) && source.get(name) !== y ? -1 : y)
  }
  const groups = [], totals = [0, 0]
  for (const id of [...sources.keys()].sort((a, b) => a - b)) {
    const g = sources.get(id)
    for (const [name, y] of g) if (y < 0) g.delete(name); else totals[y]++
    if (g.size) groups.push(g)
  }
  const [positive, negative] = totals
  const model = {format: 'recipe-food-v1', positive, negative, groups: groups.length, validation: null}
  if (positive < 3 || negative < 3 || groups.length < 2) model.error = '至少需要 3 条确认食材、3 条误提和 2 个有效来源'
  else {
    const weights = fit(groups)
    if (!Object.keys(weights).length) model.error = '两类样本没有可区分的特征'
    else {
      model.weights = weights
      model.validation = validateSplit(groups, positive, negative)
    }
  }
  return model
}
// END trainer.mjs

// 只读中央目录和指定 JSON；原图不进入解压流。兼容手机写出的数据描述符。
async function readPack(file, signal) {
  const MiB = 1024 * 1024
  function check(ok) { if (!ok) throw Error('invalid') }
  async function view(start, size) {
    signal.throwIfAborted()
    check(start >= 0 && start + size <= file.size)
    return new DataView(await file.slice(start, start + size).arrayBuffer())
  }
  const u16 = (v, i) => v.getUint16(i, true), u32 = (v, i) => v.getUint32(i, true)
  const end = await view(file.size - 22, 22)
  check(u32(end, 0) === 0x06054b50 && !u32(end, 4) && !u16(end, 20))
  const count = u16(end, 10), length = u32(end, 12), offset = u32(end, 16)
  check(count === u16(end, 8) && count <= 20000 && length <= 4 * MiB && offset + length === file.size - 22)
  const dir = await view(offset, length), files = new Map(), decoder = new TextDecoder('utf-8', {fatal: true})
  let i = 0, total = 0
  for (let j = 0; j < count; j++) {
    check(u32(dir, i) === 0x02014b50)
    const n = u16(dir, i + 28), name = decoder.decode(new Uint8Array(dir.buffer, i + 46, n))
    if (name === 'manifest.json' || /^dishes\/[1-9]\d*\.json$/.test(name)) {
      const size = u32(dir, i + 24), packed = u32(dir, i + 20), method = u16(dir, i + 10)
      total += size
      if (size > 4 * MiB || packed > 5 * MiB || total > 32 * MiB) throw Error('limit')
      check(size && packed && !(u16(dir, i + 8) & 1) && [0, 8].includes(method) && !files.has(name))
      files.set(name, {size, packed, method, crc: u32(dir, i + 16), pos: u32(dir, i + 42)})
    }
    i += 46 + n + u16(dir, i + 30) + u16(dir, i + 32)
  }
  check(i === length)
  async function json(name) {
    check(files.has(name))
    const {size, packed, method, crc, pos} = files.get(name)
    const header = await view(pos, 30 + name.length)
    check(u32(header, 0) === 0x04034b50 && u16(header, 8) === method && u16(header, 26) === name.length &&
      decoder.decode(new Uint8Array(header.buffer, 30)) === name)
    const start = pos + 30 + name.length + u16(header, 28)
    check(start + packed <= offset)
    let stream = file.slice(start, start + packed).stream()
    if (method) stream = stream.pipeThrough(new DecompressionStream('deflate-raw'))
    const data = new Uint8Array(size), reader = stream.getReader()
    let used = 0, sum = -1
    try {
      for (;;) {
        signal.throwIfAborted()
        const {value, done} = await reader.read()
        if (done) break
        check(used + value.length <= size)
        data.set(value, used)
        used += value.length
        for (const byte of value) {
          sum ^= byte
          for (let k = 0; k < 8; k++) sum = (sum >>> 1) ^ (sum & 1 ? 0xedb88320 : 0)
        }
      }
    } finally { await reader.cancel() }
    check(used === size && (~sum >>> 0) === crc)
    return JSON.parse(decoder.decode(data))
  }
  const manifest = await json('manifest.json'), dishes = []
  check(['recipe-training-v1', 'recipe-training-v2'].includes(manifest.format) &&
    manifest.dishes > 0 && manifest.dishes === files.size - 1)
  let samples = 0
  for (let id = 1; id <= manifest.dishes; id++) {
    const dish = await json(`dishes/${id}.json`)
    check(dish.dish === id && Array.isArray(dish.samples) && dish.samples.length)
    samples += dish.samples.length
    for (const s of dish.samples) {
      for (const rows of [s.foods, s.before, s.after]) {
        if (Array.isArray(rows) && s.type !== 'step_correction')
          for (const row of rows) if (row?.[1]?.length > 1024) throw Error('limit')
      }
    }
    dishes.push(dish)
  }
  check(samples === manifest.samples)
  signal.throwIfAborted()
  const model = train(dishes)
  if (model.error) return {samples, model, issue: model.positive < 3 || model.negative < 3 || model.groups < 2 ? 'few' : 'same'}
  if (Object.keys(model.weights).length > 30000) throw Error('oversize')
  const blob = new Blob([JSON.stringify(model)], {type: 'application/json'})
  if (blob.size > 2 * MiB) throw Error('oversize')
  return {samples, model, blob}
}

window.__ModuleLoader__.load({
  id: 'dsh-recipe-trainer',
  factory(require) {
    const {createElement: h, useState, useRef, useEffect} = require('react')
    const ns = 'recipe-trainer'
    const zh = {
      title: '菜谱训练', close: '关闭', pick: '选择训练 ZIP', busy: '正在读取和训练…',
      hint: '选择家常菜谱导出的训练包（v1 / v2）。仅在本机训练，跳过原图，不上传。',
      invalid: '训练包格式不符或数据损坏，请从手机重新导出训练 ZIP。',
      limit: '数据超限：单份 JSON 最多 4 MiB，合计 32 MiB，食材名最多 1024 个字符。',
      oversize: '模型超过手机导入上限（3 万项权重或 2 MiB），请减少样本后重试。',
      few: '样本不足。请在手机上确认食材并纠正误提，至少需要 3 条确认食材、3 条误提和 2 个有效来源。',
      same: '两类样本没有可区分的特征，请补充不同的确认食材和误提。',
      samples: '学习记录', positive: '确认食材', negative: '误提', groups: '有效来源',
      skip: '未验证：按来源留出两类样本后，训练集无法保留每类至少 3 条和 2 个来源。',
      valid: '按来源留出验证', fp: '误报（食材被标为误提）', fn: '漏报（未检出误提）',
      test: '输入食材名试判', risk: '误提分数', bad: '疑似误提', good: '未达误提阈值', save: '下载手机模型 JSON'
    }
    const en = {
      title: 'Recipe trainer', close: 'Close', pick: 'Select training ZIP', busy: 'Reading and training…',
      hint: 'Use a v1 or v2 recipe training export. Local only; images are skipped and nothing is uploaded.',
      invalid: 'Invalid or damaged training ZIP. Export again from your phone.',
      limit: 'Limit: 4 MiB per JSON, 32 MiB total, 1024 characters per ingredient name.',
      oversize: 'Model exceeds 30,000 weights or 2 MiB. Reduce the data and retry.',
      few: 'Confirm ingredients and correct mistakes on your phone. At least 3 of each from 2 sources are required.',
      same: 'No distinguishing features. Add more varied examples.',
      samples: 'Records', positive: 'Confirmed', negative: 'Mistakes', groups: 'Sources',
      skip: 'No validation: holding out both classes by source leaves fewer than 3 of each or fewer than 2 training sources.',
      valid: 'Source holdout', fp: 'False alarms', fn: 'Missed mistakes', test: 'Test ingredient name',
      risk: 'Mistake score', bad: 'Possible mistake', good: 'Below threshold', save: 'Download phone model JSON'
    }
    function Trainer({t}) {
      const dialog = useRef(null), picker = useRef(null), task = useRef(null)
      const [result, set] = useState({}), [name, rename] = useState('')
      useEffect(() => () => task.current?.abort(), [])
      function reset() {
        task.current?.abort()
        set({})
        rename('')
        picker.current.value = ''
      }
      async function select(event) {
        const file = event.target.files[0]
        if (!file) return reset()
        task.current = new AbortController()
        const {signal} = task.current
        set({busy: true})
        try {
          const data = await readPack(file, signal)
          if (!signal.aborted) set({...data, file: file.name})
        } catch (e) {
          if (!signal.aborted) set({issue: ['limit', 'oversize'].includes(e.message) ? e.message : 'invalid'})
        }
      }
      function download() {
        const link = document.createElement('a')
        link.href = URL.createObjectURL(result.blob)
        link.download = 'recipe-food-v1.json'
        link.click()
        setTimeout(() => URL.revokeObjectURL(link.href), 1000)
      }
      const {model, busy, issue, blob} = result, v = model?.validation
      const risk = blob && name.trim() ? score(model, name) : null
      const line = (key, value) => `${t(key)} ${value}`
      const button = (label, onClick, disabled) => h('button', {type: 'button', onClick, disabled, style: {
        cursor: 'pointer', color: 'inherit', background: 'transparent', border: '1px solid var(--dsw-alias-border-l1)',
        borderRadius: 8, padding: '3px 10px', whiteSpace: 'nowrap', fontSize: 13}}, t(label))
      return h('div', null, button('title', () => dialog.current.showModal()),
        h('dialog', {ref: dialog, onClose: reset, 'aria-label': t('title'), onKeyDown: e => e.stopPropagation(),
          style: {width: 'min(460px, 86vw)', margin: 'auto', padding: 22, borderRadius: 16, overflowWrap: 'anywhere',
            background: 'var(--dsw-alias-bg-base, var(--dsw-alias-interactive-bg-hover-solid))', color: 'var(--dsw-alias-label-primary)',
            border: '1px solid var(--dsw-alias-border-l1)', fontSize: 14, lineHeight: 1.7}},
          h('div', {style: {display: 'flex', justifyContent: 'space-between'}}, h('strong', null, t('title')), button('close', () => dialog.current.close())),
          h('p', null, t('hint')),
          h('input', {ref: picker, type: 'file', hidden: true, accept: '.zip', onChange: select}),
          button('pick', () => { reset(); picker.current.click() }, busy),
          h('div', {role: 'status'}, busy && h('p', null, t('busy'), h('progress', {'aria-label': t('busy')})),
            model && h('p', null, result.file, h('br'), [line('samples', result.samples), line('positive', model.positive),
              line('negative', model.negative), line('groups', model.groups)].join(' · ')),
            issue && h('p', null, t(issue)),
            blob && h('p', null, v ? `${t('valid')} · ${v.tp + v.tn + v.fp + v.fn} · ${line('fp', v.fp)} · ${line('fn', v.fn)}` : t('skip'))),
          blob && h('div', null,
            h('input', {value: name, maxLength: 1024, placeholder: t('test'), 'aria-label': t('test'),
              style: {width: '100%', padding: 8, border: '1px solid var(--dsw-alias-border-l1)', color: 'inherit', background: 'transparent'},
              onChange: e => rename(e.target.value)}),
            h('p', {role: 'status'}, risk !== null && `${t(risk >= .8 ? 'bad' : 'good')} · ${line('risk', risk.toFixed(4))} / 0.80`),
            button('save', download))))
    }
    return {
      inject: ['slots', 'locale'],
      apply(ctx) {
        ctx.effect(() => ctx.locale.register(ns, {zh, en}))
        const slot = 'conversation.composer.dock'
        ctx.slots.inject(slot, () => ctx.slots.register({name: slot, id: ns, order: 5, locale: ns}, Trainer))
      }
    }
  }
})
})()
