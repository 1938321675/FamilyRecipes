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

const isHex = (s, n) => typeof s === 'string' && s.length === n && /^[0-9a-f]+$/.test(s)
const canon = v => Array.isArray(v) ? '[' + v.map(canon).join(',') + ']'
  : v && typeof v === 'object' ? '{' + Object.keys(v).sort().map(k => JSON.stringify(k) + ':' + canon(v[k])).join(',') + '}'
  : JSON.stringify(v)
const prefixOf = (a, b) => a.length <= b.length && a.every((k, i) => k === b[i])

function dedupItems(items) {
  const map = new Map()
  for (const {sourceId: id, samples} of items) {
    const keys = samples.map(canon), list = map.get(id) || []
    if (list.some(x => prefixOf(keys, x.keys))) continue
    map.set(id, [...list.filter(x => !prefixOf(x.keys, keys)), {keys, samples}])
  }
  return map
}

function mergePacks(packs, {cloud = false, devices = 0} = {}) {
  const dishes = [], tips = [], stats = {devices, foods: 0, steps: 0, tips: 0, confirms: 0}
  const typeKey = {food_correction: 'foods', step_correction: 'steps', tip_correction: 'tips', correct: 'confirms'}
  const seen = new Map(), tipSeen = new Map()
  const count = (id, samples, store) => {
    let set = store.get(id)
    if (!set) store.set(id, set = new Set())
    for (const s of samples) {
      const k = canon(s)
      if (!set.has(k)) { set.add(k); if (typeKey[s.type]) stats[typeKey[s.type]]++ }
    }
  }
  for (const {dishes: ds, tips: ts} of packs) {
    for (const d of ds) {
      if (cloud && !isHex(d.sourceId, 64) || !Array.isArray(d.samples) || d.samples.some(s => !s || s.type === 'tip_correction')) throw Error('invalid')
      dishes.push(d)
    }
    for (const t of ts) {
      if (cloud && !isHex(t.sourceId, 64) || !Array.isArray(t.samples) || t.samples.some(s => !s || s.type !== 'tip_correction')) throw Error('invalid')
      tips.push(t)
    }
  }
  let trainDishes = dishes
  if (cloud) {
    const dishMap = dedupItems(dishes), tipMap = dedupItems(tips)
    trainDishes = []
    let gid = 0
    for (const id of [...dishMap.keys()].sort()) {
      gid++
      for (const {samples} of dishMap.get(id)) { count(id, samples, seen); trainDishes.push({group: gid, samples}) }
    }
    for (const id of [...tipMap.keys()].sort()) for (const {samples} of tipMap.get(id)) count(id, samples, tipSeen)
  } else {
    for (const d of dishes) count(d.sourceId || `g:${d.group}`, d.samples, seen)
    for (const t of tips) count(t.sourceId || `g:${t.group}`, t.samples, tipSeen)
  }
  if (!stats.foods && !stats.steps && !stats.confirms) return {stats, issue: stats.tips ? 'tipOnly' : 'empty'}
  const model = train(trainDishes)
  return model.error ? {stats, model, issue: model.positive < 3 || model.negative < 3 || model.groups < 2 ? 'few' : 'same'} : {stats, model}
}
// END trainer.mjs

const MiB = 1024 * 1024, MAX_PACK = 12 * MiB, MAX_CLOUD = 64 * MiB, MAX_JSON = 32 * MiB, MAX_PACKS = 32
const GH_REPO = '1938321675/FamilyRecipes-Learning', GH_API = `https://api.github.com/repos/${GH_REPO}`
const KNOWN_ISSUES = new Set(['limit', 'oversize', 'invalid', 'token', 'auth', 'forbidden', 'repo', 'redirect', 'path', 'network'])

// 只读中央目录和指定 JSON；原图不进入解压流。兼容手机写出的数据描述符。
async function readZip(file, signal, {cloud = false, budget = {json: 0, entries: 0}} = {}) {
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
  budget.entries += count
  if (budget.entries > 60000) throw Error('limit')
  const dir = await view(offset, length), files = new Map(), decoder = new TextDecoder('utf-8', {fatal: true})
  let i = 0
  for (let j = 0; j < count; j++) {
    check(u32(dir, i) === 0x02014b50)
    const n = u16(dir, i + 28), name = decoder.decode(new Uint8Array(dir.buffer, i + 46, n))
    check(!/^\/|[\\\0]|\.\./.test(name))
    const isDish = /^dishes\/[1-9]\d*\.json$/.test(name), isTip = /^tips\/[1-9]\d*\.json$/.test(name)
    if (name.startsWith('dishes/') && !isDish || name.startsWith('tips/') && !isTip) check(false)
    if (name === 'manifest.json' || isDish || isTip) {
      const size = u32(dir, i + 24), packed = u32(dir, i + 20), method = u16(dir, i + 10)
      budget.json += size
      if (size > 4 * MiB || packed > 5 * MiB || budget.json > MAX_JSON) throw Error('limit')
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
      decoder.decode(new Uint8Array(header.buffer, header.byteOffset + 30, name.length)) === name)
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
    } finally { await reader.cancel().catch(() => {}) }
    check(used === size && (~sum >>> 0) === crc)
    return JSON.parse(decoder.decode(data))
  }
  const manifest = await json('manifest.json'), dishes = [], tips = []
  const isInt = n => Number.isSafeInteger(n) && n >= 0
  const okFmt = cloud ? manifest?.format === 'recipe-training-v2' : ['recipe-training-v1', 'recipe-training-v2'].includes(manifest?.format)
  const tipCount = manifest?.tips ?? 0, tipSampleCount = manifest?.tipSamples ?? 0
  check(okFmt && isInt(manifest.dishes) && isInt(manifest.samples) && isInt(tipCount) && isInt(tipSampleCount))
  check(files.size === 1 + manifest.dishes + tipCount &&
    (manifest.dishes === 0) === (manifest.samples === 0) && (tipCount === 0) === (tipSampleCount === 0))
  let samples = 0, tipSamples = 0
  for (let id = 1; id <= manifest.dishes; id++) {
    const dish = await json(`dishes/${id}.json`)
    check(dish && dish.dish === id && Array.isArray(dish.samples) && dish.samples.length > 0 && (!cloud || isHex(dish.sourceId, 64)))
    samples += dish.samples.length
    for (const s of dish.samples) {
      check(s && typeof s === 'object' && ['correct', 'food_correction', 'step_correction'].includes(s.type))
      for (const rows of [s.foods, s.before, s.after]) {
        if (Array.isArray(rows) && s.type !== 'step_correction')
          for (const row of rows) if (row?.[1]?.length > 1024) throw Error('limit')
      }
    }
    dishes.push(dish)
  }
  for (let id = 1; id <= tipCount; id++) {
    const tip = await json(`tips/${id}.json`)
    check(tip && tip.tip === id && Array.isArray(tip.samples) && tip.samples.length > 0 && (!cloud || isHex(tip.sourceId, 64)))
    tipSamples += tip.samples.length
    for (const s of tip.samples)
      check(s && typeof s === 'object' && s.type === 'tip_correction' && Array.isArray(s.before) && Array.isArray(s.after))
    tips.push(tip)
  }
  check(samples === manifest.samples && tipSamples === tipSampleCount)
  signal.throwIfAborted()
  return {dishes, tips}
}

function finish(packs, opts) {
  const result = mergePacks(packs, opts)
  if (!result.model || result.issue) return result
  if (Object.keys(result.model.weights).length > 30000) throw Error('oversize')
  const blob = new Blob([JSON.stringify(result.model)], {type: 'application/json'})
  if (blob.size > 2 * MiB) throw Error('oversize')
  return {...result, blob}
}

async function readPack(file, signal) {
  return finish([await readZip(file, signal)], {cloud: false, devices: 0})
}

async function pullGithub(token, signal, fetchFn = fetch) {
  const tok = typeof token === 'string' ? token.trim() : ''
  if (!tok || /[\s\r\n]/.test(tok)) throw Error('token')
  const req = async (path, accept) => {
    if (!/^(|\/contents\/datasets(\/[0-9a-f]{32}\.zip)?\?ref=main)$/.test(path)) throw Error('path')
    const res = await fetchFn(GH_API + path, {method: 'GET', redirect: 'error', cache: 'no-store', credentials: 'omit', signal,
      headers: {Accept: accept, Authorization: `Bearer ${tok}`, 'X-GitHub-Api-Version': '2022-11-28'}})
    if (res.redirected || (res.status >= 300 && res.status < 400)) throw Error('redirect')
    if (res.status === 401 || res.status === 403) throw Error(res.status === 401 ? 'auth' : 'forbidden')
    return res
  }
  const repoRes = await req('', 'application/vnd.github+json')
  if (!repoRes.ok) throw Error('repo')
  const repo = await repoRes.json()
  if (!repo || repo.private !== true || repo.full_name !== GH_REPO) throw Error('repo')
  const listRes = await req('/contents/datasets?ref=main', 'application/vnd.github+json')
  if (listRes.status === 404) return finish([], {cloud: true, devices: 0})
  if (!listRes.ok) throw Error('network')
  const list = await listRes.json()
  if (!Array.isArray(list)) throw Error('invalid')
  const names = []
  let planned = 0
  for (const item of list) {
    if (!item || typeof item.name !== 'string' || typeof item.path !== 'string' ||
      /[/\\]|\.\./.test(item.name) || item.path !== 'datasets/' + item.name) throw Error('path')
    if (item.type !== 'file' || !/^[0-9a-f]{32}\.zip$/.test(item.name)) continue
    if (!Number.isSafeInteger(item.size) || item.size < 1 || item.size > MAX_PACK ||
      (planned += item.size) > MAX_CLOUD || names.length >= MAX_PACKS) throw Error('limit')
    names.push(item.name)
  }
  const budget = {json: 0, entries: 0}, packs = []
  let downloaded = 0
  for (const name of names.sort()) {
    signal.throwIfAborted()
    const res = await req(`/contents/datasets/${name}?ref=main`, 'application/vnd.github.raw')
    if (!res.ok) throw Error('network')
    const len = Number(res.headers?.get?.('content-length'))
    if (Number.isFinite(len) && (len > MAX_PACK || downloaded + len > MAX_CLOUD)) throw Error('limit')
    const chunks = []
    let used = 0
    if (res.body?.getReader) {
      const reader = res.body.getReader()
      try {
        for (let r; !(r = await reader.read()).done;) {
          signal.throwIfAborted()
          if ((used += r.value.byteLength) > MAX_PACK || (downloaded += r.value.byteLength) > MAX_CLOUD) throw Error('limit')
          chunks.push(r.value)
        }
      } finally { await reader.cancel().catch(() => {}) }
    } else {
      const buf = new Uint8Array(await res.arrayBuffer())
      if ((used = buf.byteLength) > MAX_PACK || (downloaded += used) > MAX_CLOUD) throw Error('limit')
      chunks.push(buf)
    }
    if (!used) throw Error('invalid')
    packs.push(await readZip(new Blob(chunks), signal, {cloud: true, budget}))
  }
  signal.throwIfAborted()
  return finish(packs, {cloud: true, devices: names.length})
}

window.__ModuleLoader__.load({
  id: 'dsh-recipe-trainer',
  factory(require) {
    const {createElement: h, useState, useRef, useEffect} = require('react')
    const ns = 'recipe-trainer'
    const zh = {
      title: '菜谱训练', close: '关闭', pick: '选择训练 ZIP', pull: '从 GitHub 拉取',
      busy: '正在读取和训练…', pulling: '正在从 GitHub 拉取并训练…',
      hint: '选择家常菜谱导出的训练包（v1 / v2），或从私有仓库拉取最新快照。仅在本机训练，跳过原图。',
      ghHint: `仓库：${GH_REPO}（main）。请使用仅对该仓库授予细粒度 Contents 只读权限的令牌；仅存于内存，关闭窗口即清空，不保存不记录。`,
      'token': 'GitHub 细粒度只读令牌',
      invalid: '训练包格式不符或数据损坏，请重新导出后再试。',
      limit: '数据超限：单包 12 MiB，总下载 64 MiB，单份 JSON 4 MiB，合计解压 32 MiB，食材名 1024 字符。',
      oversize: '模型超过手机导入上限（3 万项权重或 2 MiB），请减少样本后重试。',
      auth: '令牌无效或已过期，请检查后重试。',
      forbidden: '无权限读取私有仓库或触发限流，请确认该仓库细粒度 Contents 只读权限。',
      repo: '仓库校验失败：目标必须是预期的私有仓库。',
      redirect: '已拒绝重定向请求，未继续拉取。',
      path: '检测到不可信路径，已中止拉取。',
      network: 'GitHub 拉取失败，请检查网络后重试。',
      empty: '快照为空，暂无学习样本。',
      tipOnly: '仅含技巧样本，暂无食材或步骤样本，暂不训练食材模型。',
      few: '样本不足。请在手机上确认食材并纠正误提，至少需要 3 条确认食材、3 条误提和 2 个有效来源。',
      same: '两类样本没有可区分的特征，请补充不同的确认食材和误提。',
      devices: '设备', foods: '食材', steps: '步骤', tips: '技巧', confirms: '确认',
      positive: '确认食材', negative: '误提', groups: '有效来源',
      skip: '未验证：按来源留出两类样本后，训练集无法保留每类至少 3 条和 2 个来源。',
      valid: '按来源留出验证', fp: '误报（食材被标为误提）', fn: '漏报（未检出误提）',
      test: '输入食材名试判', risk: '误提分数', bad: '疑似误提', good: '未达误提阈值', save: '下载手机模型 JSON'
    }
    const en = {
      title: 'Recipe trainer', close: 'Close', pick: 'Select training ZIP', pull: 'Pull from GitHub',
      busy: 'Reading and training…', pulling: 'Pulling from GitHub and training…',
      hint: 'Use a v1 or v2 recipe training export, or pull the latest snapshot from the private repo. Local only; images are skipped.',
      ghHint: `Repo: ${GH_REPO} (main). Use a fine-grained token with Contents read-only access to this repo only; kept in memory, cleared on close, never saved or logged.`,
      'token': 'Fine-grained read-only GitHub token',
      invalid: 'Invalid or damaged training ZIP. Export again and retry.',
      limit: 'Limit: 12 MiB/pack, 64 MiB download, 4 MiB/JSON, 32 MiB extracted, 1024 chars/ingredient.',
      oversize: 'Model exceeds 30,000 weights or 2 MiB. Reduce the data and retry.',
      auth: 'Token is invalid or expired.',
      forbidden: 'Access denied or rate limited. Check fine-grained Contents read-only permission.',
      repo: 'Repository check failed: target must be the expected private repo.',
      redirect: 'Redirect refused. Pull aborted.',
      path: 'Untrusted path detected. Pull aborted.',
      network: 'GitHub pull failed. Check your network and retry.',
      empty: 'Snapshot is empty. No learning records yet.',
      tipOnly: 'Tips only. No ingredient or step records to train the food model.',
      few: 'Confirm ingredients and correct mistakes on your phone. At least 3 of each from 2 sources are required.',
      same: 'No distinguishing features. Add more varied examples.',
      devices: 'Devices', foods: 'Ingredients', steps: 'Steps', tips: 'Tips', confirms: 'Confirmed',
      positive: 'Confirmed foods', negative: 'Mistakes', groups: 'Sources',
      skip: 'No validation: holding out both classes by source leaves fewer than 3 of each or fewer than 2 training sources.',
      valid: 'Source holdout', fp: 'False alarms', fn: 'Missed mistakes', test: 'Test ingredient name',
      risk: 'Mistake score', bad: 'Possible mistake', good: 'Below threshold', save: 'Download phone model JSON'
    }
    function Trainer({t}) {
      const dialog = useRef(null), picker = useRef(null), task = useRef(null)
      const [result, set] = useState({}), [name, rename] = useState(''), [token, setToken] = useState('')
      useEffect(() => () => task.current?.abort(), [])
      function reset(clearToken = false) {
        task.current?.abort()
        task.current = null
        set({})
        rename('')
        if (picker.current) picker.current.value = ''
        if (clearToken) setToken('')
      }
      async function select(event) {
        const file = event.target.files[0]
        if (!file) return reset()
        const ac = new AbortController()
        task.current?.abort()
        task.current = ac
        rename('')
        set({busy: 'busy'})
        try {
          const data = await readPack(file, ac.signal)
          if (!ac.signal.aborted) set({...data, file: file.name})
        } catch (e) {
          if (!ac.signal.aborted) set({issue: KNOWN_ISSUES.has(e.message) ? e.message : 'invalid'})
        }
      }
      async function pull() {
        reset()
        if (!token.trim()) return set({issue: 'token'})
        const ac = new AbortController()
        task.current = ac
        set({busy: 'pulling'})
        try {
          const data = await pullGithub(token, ac.signal)
          if (!ac.signal.aborted) set({...data, file: GH_REPO, cloud: true})
        } catch (e) {
          if (!ac.signal.aborted) set({issue: KNOWN_ISSUES.has(e.message) ? e.message : 'network'})
        }
      }
      function download() {
        const link = document.createElement('a')
        link.href = URL.createObjectURL(result.blob)
        link.download = 'recipe-food-v1.json'
        link.click()
        setTimeout(() => URL.revokeObjectURL(link.href), 1000)
      }
      const {stats, model, busy, issue, blob} = result, v = model?.validation
      const risk = blob && name.trim() ? score(model, name) : null
      const line = (key, value) => `${t(key)} ${value}`
      const inputStyle = {width: '100%', boxSizing: 'border-box', padding: 8, borderRadius: 8,
        border: '1px solid var(--dsw-alias-border-l1)', color: 'inherit', background: 'transparent'}
      const button = (label, onClick, disabled) => h('button', {type: 'button', onClick, disabled, style: {
        cursor: disabled ? 'default' : 'pointer', color: 'inherit', background: 'transparent', border: '1px solid var(--dsw-alias-border-l1)',
        borderRadius: 8, padding: '3px 10px', whiteSpace: 'nowrap', fontSize: 13}}, t(label))
      const counts = stats && [...(result.cloud ? [line('devices', stats.devices)] : []),
        line('foods', stats.foods), line('steps', stats.steps), line('tips', stats.tips), line('confirms', stats.confirms)].join(' · ')
      return h('div', null, button('title', () => dialog.current.showModal()),
        h('dialog', {ref: dialog, onClose: () => reset(true), 'aria-label': t('title'), onKeyDown: e => e.stopPropagation(),
          style: {width: 'min(480px, 88vw)', margin: 'auto', padding: 22, borderRadius: 16, overflowWrap: 'anywhere',
            background: 'var(--dsw-alias-bg-base, var(--dsw-alias-interactive-bg-hover-solid))', color: 'var(--dsw-alias-label-primary)',
            border: '1px solid var(--dsw-alias-border-l1)', fontSize: 14, lineHeight: 1.7}},
          h('div', {style: {display: 'flex', justifyContent: 'space-between'}}, h('strong', null, t('title')), button('close', () => dialog.current.close())),
          h('p', null, t('hint')),
          h('p', {style: {fontSize: 12, opacity: 0.8}}, t('ghHint')),
          h('input', {type: 'password', value: token, autoComplete: 'off', spellCheck: false, maxLength: 512,
            placeholder: t('token'), 'aria-label': t('token'), disabled: Boolean(busy), style: inputStyle,
            onChange: e => setToken(e.target.value)}),
          h('input', {ref: picker, type: 'file', hidden: true, accept: '.zip', onChange: select}),
          h('div', {style: {display: 'flex', gap: 8, marginTop: 10}},
            button('pick', () => { reset(); picker.current.click() }, Boolean(busy)),
            button('pull', pull, Boolean(busy))),
          h('div', {role: 'status'}, busy && h('p', null, t(busy), h('progress', {'aria-label': t(busy)})),
            stats && h('p', null, result.file, h('br'), counts,
              model && h('br'), model && [line('positive', model.positive), line('negative', model.negative), line('groups', model.groups)].join(' · ')),
            issue && h('p', null, t(issue)),
            blob && h('p', null, v ? `${t('valid')} · ${v.tp + v.tn + v.fp + v.fn} · ${line('fp', v.fp)} · ${line('fn', v.fn)}` : t('skip'))),
          blob && h('div', null,
            h('input', {value: name, maxLength: 1024, placeholder: t('test'), 'aria-label': t('test'),
              style: inputStyle, onChange: e => rename(e.target.value)}),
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
