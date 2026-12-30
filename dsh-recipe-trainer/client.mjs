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

const PARAM = /[0-9０-９零〇一二两三四五六七八九十百千万半几℃℉°度秒分时克斤勺升杯碗火]|适量|少许|过夜|片刻|高温|低温/
const MAX_RULES = 2000, MAX_FIELD = 1024

function checkRows(rows, width) {
  if (!Array.isArray(rows)) throw Error('纠错行格式错误')
  for (const row of rows)
    if (!Array.isArray(row) || row.length !== width || !row.every(x => typeof x === 'string')) throw Error('纠错行格式错误')
}

function checkLinks(links, beforeLen, afterLen) {
  if (!Array.isArray(links) || links.length !== beforeLen) throw Error('纠错行格式错误')
  const linked = new Set()
  for (const i of links) {
    if (i === -1) continue
    if (!Number.isInteger(i) || i < 0 || i >= afterLen || linked.has(i)) throw Error('纠错位置无效')
    linked.add(i)
  }
  return linked
}

const rowsEq = (a, b) => a.length === b.length && a.every((r, i) => r.length === b[i].length && r.every((v, j) => v === b[i][j]))

function labels(samples) {
  const result = new Map()
  for (const s of samples) {
    if (s.type === 'correct') {
      result.clear()
      for (const name of names(s.foods)) if (name) result.set(name, 0)
    } else if (s.type === 'food_correction') {
      const before = names(s.before), after = names(s.after), links = s.positions
      if (typeof s.manual !== 'boolean') throw Error('纠错行格式错误')
      const linked = checkLinks(links, before.length, after.length)
      // 不从手动表、整表清空或全量改写推断误提；保留或改名旧行时，顺手补录漏提仍记录被删旧项为负例。
      const kept = new Set(after)
      for (const name of kept) if (result.get(name) === 1) result.delete(name)
      before.forEach((name, i) => {
        if (!name || kept.has(name)) return
        result.delete(name)
        if (!s.manual && links[i] === -1 && linked.size) result.set(name, 1)
      })
    } else if (s.type !== 'step_correction') throw Error('学习类型无效')
  }
  return result
}

function features(name) {
  const chars = Array.from(name, c => c.codePointAt(0))
  const keys = new Set(['l' + Math.min(chars.length, 12), 'p' + chars[0], 's' + chars[chars.length - 1]])
  for (let i = 0; i < chars.length; i++) {
    keys.add('c' + chars[i])
    if (i > 0) keys.add('b' + chars[i - 1] + '_' + chars[i])
  }
  return keys
}

// 等先验朴素贝叶斯：拉普拉斯平滑类条件对数似然比（万分之一单位），字符与 2-gram 至少出现 2 次才入表。
function fit(groups) {
  const counts = new Map(), total = [0, 0]
  for (const group of groups) for (const [name, y] of group) {
    total[y]++
    for (const k of features(name)) {
      if (!counts.has(k)) counts.set(k, [0, 0])
      counts.get(k)[y]++
    }
  }
  const weights = {}
  for (const [k, [p, n]] of counts) {
    if ((k[0] === 'c' || k[0] === 'b') && p + n < 2) continue
    const w = Math.round(10000 * Math.log(((n + 1) / (total[1] + 2)) / ((p + 1) / (total[0] + 2))))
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

function collectFoodGroups(dishes) {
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
  return {groups, totals}
}

function train(dishes) {
  const {groups, totals: [positive, negative]} = collectFoodGroups(dishes)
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

function rowChanges(s, end, kind) {
  const out = new Map(), tip = kind === 'tip', food = kind === 'food'
  for (let i = 0; i < s.positions.length; i++) {
    const old = s.before[i], idx = s.positions[i]
    const fh = tip ? old[0].trim() : food ? '' : old[0], fb = tip ? old[1].trim() : old[1]
    if (tip ? !fh && !fb : !fb) continue
    if (idx >= 0 && (tip ? fh === s.after[idx][0].trim() && fb === s.after[idx][1].trim() : fb === s.after[idx][1])) continue
    const next = idx < 0 ? null : end[idx]
    const th = next ? (tip ? next[0].trim() : food ? '' : next[0]) : '', tb = next ? (tip ? next[1].trim() : next[1]) : ''
    const changed = tip ? fh !== th || fb !== tb : fb !== tb
    const inLen = [fh, fb, th, tb].every(x => x.length <= MAX_FIELD)
    const safe = tip ? next !== null && !!(th || tb) && changed && inLen
      : next !== null && !!tb && (food ? old[0] === next[0] : fh === th) && changed && inLen && !PARAM.test(fb) && !PARAM.test(tb)
    const key = JSON.stringify([kind, fh, fb])
    const prev = out.get(key)
    if (!prev) out.set(key, {kind, heading: fh, from: fb, toHeading: th, to: tb,
      conflict: !changed, unsafe: changed && !safe})
    else {
      if (!changed || prev.toHeading !== th || prev.to !== tb) prev.conflict = true
      if (changed && !safe) prev.unsafe = true
    }
  }
  return out
}

function effective(recent, kind) {
  const latest = new Map(), w = kind === 'step' ? 2 : 3
  let newer = null, resolved = null
  for (const s of recent) {
    checkRows(s.before, w); checkRows(s.after, w)
    checkLinks(s.positions, s.before.length, s.after.length)
    if (typeof s.manual !== 'boolean') throw Error('纠错行格式错误')
    const end = newer && newer.manual && rowsEq(s.after, newer.before) ? resolved : s.after
    for (const [k, h] of rowChanges(s, end, kind)) if (!latest.has(k)) latest.set(k, h)
    resolved = s.positions.map(i => i < 0 ? null : end[i])
    newer = s
  }
  return latest
}

function voteGroup(votes, source, latest) {
  for (const [k, h] of latest) {
    let rec = votes.get(k)
    if (!rec) votes.set(k, rec = {kind: h.kind, heading: h.heading, from: h.from, perSource: new Map()})
    const prev = rec.perSource.get(source)
    if (!prev) rec.perSource.set(source, {toHeading: h.toHeading, to: h.to, conflict: h.conflict, unsafe: h.unsafe})
    else {
      if (h.conflict || prev.toHeading !== h.toHeading || prev.to !== h.to) prev.conflict = true
      if (h.unsafe) prev.unsafe = true
    }
  }
}

const consensus = list => {
  if (!list.length) return null
  const first = list[0]
  if (list.some(v => v.conflict || v.unsafe || v.toHeading !== first.toHeading || v.to !== first.to)) return null
  return {toHeading: first.toHeading, to: first.to}
}

function learnRules(dishes, tips, {cloud = false} = {}) {
  const votes = new Map(), srcSets = {food: new Set(), step: new Set(), tip: new Set()}
  for (const {sourceId, samples} of dishes) {
    let fList = [], sList = []
    for (const s of samples) {
      if (s.type === 'correct') { fList = []; sList = [] }
      else if (s.type === 'food_correction') fList.push(s)
      else if (s.type === 'step_correction') sList.push(s)
    }
    if (fList.length) {
      const latest = effective(fList.reverse(), 'food')
      if (latest.size) srcSets.food.add(sourceId)
      voteGroup(votes, sourceId, latest)
    }
    if (sList.length) {
      const latest = effective(sList.reverse(), 'step')
      if (latest.size) srcSets.step.add(sourceId)
      voteGroup(votes, sourceId, latest)
    }
  }
  for (const {sourceId, samples} of tips) {
    if (samples.length) {
      const latest = effective([...samples].reverse(), 'tip')
      if (latest.size) srcSets.tip.add(sourceId)
      voteGroup(votes, sourceId, latest)
    }
  }
  const rules = [], evalVotes = []
  let conflicts = 0, unsafe = 0, foodCount = 0, stepCount = 0, tipCount = 0
  const val = {}
  for (const kind of ['food', 'step', 'tip'])
    val[kind] = srcSets[kind].size < 2 ? null : {sources: srcSets[kind].size, tested: 0, hits: 0, correct: 0, wrong: 0}
  for (const rec of votes.values()) {
    const entries = [...rec.perSource.entries()], allVals = entries.map(([, v]) => v)
    const ok = consensus(allVals)
    if (ok) {
      if (rec.kind === 'food') foodCount++; else if (rec.kind === 'step') stepCount++; else tipCount++
      rules.push({kind: rec.kind, heading: rec.heading, from: rec.from, toHeading: ok.toHeading, to: ok.to,
        sources: cloud ? entries.map(([id]) => id).sort() : []})
    } else if (allVals.some(v => v.conflict || v.toHeading !== allVals[0].toHeading || v.to !== allVals[0].to)) conflicts++
    else unsafe++
    const bucket = val[rec.kind]
    for (const [id, v] of entries) {
      evalVotes.push({kind: rec.kind, heading: rec.heading, from: rec.from, ...v})
      if (!bucket) continue
      bucket.tested++
      const learned = consensus(entries.filter(([other]) => other !== id).map(([, ov]) => ov))
      if (!learned) continue
      bucket.hits++
      if (!v.conflict && !v.unsafe && v.toHeading === learned.toHeading && v.to === learned.to) bucket.correct++
      else bucket.wrong++
    }
  }
  const cmp = (a, b) => a < b ? -1 : a > b ? 1 : 0
  rules.sort((a, b) => cmp(a.kind, b.kind) || cmp(a.heading, b.heading) || cmp(a.from, b.from) || cmp(a.toHeading, b.toHeading) || cmp(a.to, b.to))
  return {rules, foodCount, stepCount, tipCount, conflicts, unsafe, validation: val, evalVotes}
}

function validateBundle(data) {
  const okStr = s => typeof s === 'string' && s.length <= MAX_FIELD
  if (!data || typeof data !== 'object' || data.format !== 'recipe-model-v1' ||
    !Number.isSafeInteger(data.version) || data.version < 1 || !Array.isArray(data.rules) || data.rules.length > MAX_RULES)
    throw Error('prevInvalid')
  for (const r of data.rules) {
    if (!r || !['food', 'step', 'tip'].includes(r.kind) || !okStr(r.heading) || !okStr(r.from) || !okStr(r.toHeading) || !okStr(r.to) ||
      !Array.isArray(r.sources) || new Set(r.sources).size !== r.sources.length || !r.sources.every(s => isHex(s, 64)) ||
      (r.kind === 'step' && (!r.from || !r.to || r.from === r.to || r.heading !== r.toHeading || PARAM.test(r.from) || PARAM.test(r.to))) ||
      (r.kind === 'food' && (!r.from || !r.to || r.from === r.to || r.heading || r.toHeading || PARAM.test(r.from) || PARAM.test(r.to))))
      throw Error('prevInvalid')
  }
  if (data.food !== undefined) {
    const f = data.food
    if (!f || f.format !== 'recipe-food-v1' || !f.weights || typeof f.weights !== 'object' ||
      Array.isArray(f.weights) || Object.keys(f.weights).length > 30000) throw Error('prevInvalid')
  }
  return data
}

const evalFood = (model, groups) => {
  let fp = 0, fn = 0, total = 0
  for (const g of groups) for (const [name, y] of g) {
    total++
    const bad = score(model, name) >= 0.8
    if (bad && !y) fp++; else if (!bad && y) fn++
  }
  return {fp, fn, total}
}

const evalRuleList = (rules, evalVotes) => {
  const map = new Map(rules.map(r => [JSON.stringify([r.kind, r.heading, r.from]), r]))
  let hits = 0, correct = 0, wrong = 0
  for (const v of evalVotes) {
    const r = map.get(JSON.stringify([v.kind, v.heading, v.from]))
    if (!r) continue
    hits++
    if (!v.conflict && !v.unsafe && r.toHeading === v.toHeading && r.to === v.to) correct++
    else wrong++
  }
  return {hits, correct, wrong}
}

function compareBundle(prev, curr) {
  validateBundle(prev)
  const rk = r => JSON.stringify([r.kind, r.heading, r.from])
  const pm = new Map(prev.rules.map(r => [rk(r), r])), cm = new Map(curr.rules.map(r => [rk(r), r]))
  let added = 0, removed = 0, changed = 0, same = 0
  for (const [k, r] of cm) {
    const old = pm.get(k)
    if (!old) added++
    else if (old.toHeading === r.toHeading && old.to === r.to) same++
    else changed++
  }
  for (const k of pm.keys()) if (!cm.has(k)) removed++
  const food = curr.foodGroups?.length ? {
    prev: prev.food?.weights ? evalFood(prev.food, curr.foodGroups) : null,
    curr: curr.food?.weights ? evalFood(curr.food, curr.foodGroups) : null
  } : null
  return {version: prev.version, added, removed, changed, same,
    prevEval: evalRuleList(prev.rules, curr.evalVotes), currEval: evalRuleList(curr.rules, curr.evalVotes), food}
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
  let trainDishes = [], ruleDishes = [], ruleTips = []
  if (cloud) {
    const dishMap = dedupItems(dishes), tipMap = dedupItems(tips)
    let gid = 0
    for (const id of [...dishMap.keys()].sort()) {
      gid++
      for (const {samples} of dishMap.get(id)) {
        count(id, samples, seen)
        trainDishes.push({group: gid, samples})
        ruleDishes.push({sourceId: id, samples})
      }
    }
    for (const id of [...tipMap.keys()].sort()) for (const {samples} of tipMap.get(id)) {
      count(id, samples, tipSeen)
      ruleTips.push({sourceId: id, samples})
    }
  } else {
    for (const d of dishes) {
      const key = `g:${d.group}`
      count(d.sourceId || key, d.samples, seen)
      trainDishes.push(d)
      ruleDishes.push({sourceId: key, samples: d.samples})
    }
    for (const t of tips) {
      const key = `g:${t.group}`
      count(t.sourceId || key, t.samples, tipSeen)
      ruleTips.push({sourceId: key, samples: t.samples})
    }
  }
  if (!stats.foods && !stats.steps && !stats.confirms && !stats.tips) return {stats, issue: 'empty', cloud}
  const rulesInfo = learnRules(ruleDishes, ruleTips, {cloud})
  if (!stats.foods && !stats.steps && !stats.confirms) return {stats, issue: 'tipOnly', cloud, rulesInfo}
  const model = train(trainDishes)
  const foodGroups = collectFoodGroups(trainDishes).groups
  const issue = model.error ? (model.positive < 3 || model.negative < 3 || model.groups < 2 ? 'few' : 'same') : null
  return {stats, model, issue, cloud, rulesInfo, foodGroups}
}
// END trainer.mjs

const MiB = 1024 * 1024, MAX_PACK = 12 * MiB, MAX_CLOUD = 64 * MiB, MAX_JSON = 32 * MiB, MAX_PACKS = 32
const GH_REPO = '1938321675/FamilyRecipes-Learning', GH_API = `https://api.github.com/repos/${GH_REPO}`
const KNOWN_ISSUES = new Set(['limit', 'oversize', 'invalid', 'token', 'auth', 'forbidden', 'repo', 'redirect', 'path', 'network', 'oldInvalid', 'verRollback', 'conflictPub', 'pubFail', 'delFail',
  'clientId', 'deviceFail', 'deviceDenied', 'deviceExpired', 'hostUnavailable', 'loopbackOnly', 'notBound', 'bindingInvalid'])
const CLIENT_ID_RE = /^(?:Iv1\.[0-9A-Fa-f]{16}|Iv[2-9][0-9A-Za-z]{10,48})$/, CLIENT_ID_KEY = 'dsh-recipe-trainer.clientId', HOST_API = 'api/recipe-trainer'
const GH_VERIFY_URL = 'https://github.com/login/device'
const isValidClientId = v => typeof v === 'string' && v.length <= 64 && CLIENT_ID_RE.test(v)
const readSavedClientId = () => { try { const v = localStorage.getItem(CLIENT_ID_KEY); return isValidClientId(v) ? v : '' } catch { return '' } }
const saveClientId = v => { try { if (!v) localStorage.removeItem(CLIENT_ID_KEY); else if (isValidClientId(v)) localStorage.setItem(CLIENT_ID_KEY, v) } catch {} }
const base64ToBlob = b64 => new Blob([Uint8Array.from(atob(b64), c => c.charCodeAt(0))])
async function hostReq(action, payload, signal) {
  let res
  try {
    res = await fetch(HOST_API, {method: 'POST', credentials: 'same-origin', cache: 'no-store', signal,
      headers: {'Content-Type': 'application/json'}, body: JSON.stringify({action, ...payload})})
  } catch (e) { if (signal?.aborted) throw e; throw Error('hostUnavailable') }
  if (res.status === 404 || res.status === 503) throw Error('hostUnavailable')
  let data
  try { data = await res.json() } catch { throw Error(res.status === 403 ? 'loopbackOnly' : 'hostUnavailable') }
  if (!res.ok || data?.ok === false) throw Error(KNOWN_ISSUES.has(data?.issue) ? data.issue : (res.status === 403 ? 'loopbackOnly' : 'network'))
  return data
}
async function pullViaHost(signal) {
  const data = await hostReq('pull', {}, signal)
  const list = Array.isArray(data.packs) ? data.packs : []
  if (list.length > MAX_PACKS) throw Error('limit')
  const budget = {json: 0, entries: 0}, dl = {total: 0}, packs = []
  for (const item of list) {
    signal.throwIfAborted()
    if (!item || !/^[0-9a-f]{32}\.zip$/.test(item.name) || typeof item.dataBase64 !== 'string') throw Error('invalid')
    const blob = base64ToBlob(item.dataBase64)
    if (!blob.size || blob.size > MAX_PACK || (dl.total += blob.size) > MAX_CLOUD) throw Error('limit')
    packs.push(await readZip(blob, signal, {cloud: true, budget}))
  }
  return finish(packs, {cloud: true, devices: list.length})
}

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
  const rules = result.rulesInfo?.rules || []
  let food = null, blob, bundle, bundleBlob
  if (result.model && !result.model.error) {
    if (Object.keys(result.model.weights).length > 30000) throw Error('oversize')
    blob = new Blob([JSON.stringify(result.model)], {type: 'application/json'})
    if (blob.size > 2 * MiB) throw Error('oversize')
    food = result.model
  }
  if (food || rules.length) {
    if (rules.length > 2000) throw Error('oversize')
    bundle = {format: 'recipe-model-v1', version: Date.now(), ...(food ? {food} : {}), rules}
    bundleBlob = new Blob([JSON.stringify(bundle)], {type: 'application/json'})
    if (bundleBlob.size > 4 * MiB) throw Error('oversize')
  }
  return {...result, blob, bundle, bundleBlob, canPublish: Boolean(result.cloud && bundle)}
}

async function readPack(file, signal) {
  return finish([await readZip(file, signal)], {cloud: false, devices: 0})
}

async function ghReq(token, path, accept, signal, fetchFn, opts = {}) {
  const tok = typeof token === 'string' ? token.trim() : ''
  if (!tok || /[\s\r\n]/.test(tok)) throw Error('token')
  const method = opts.method || 'GET'
  const okPath = method === 'PUT' ? path === '/contents/models/latest.json'
    : method === 'DELETE' ? /^\/contents\/datasets\/[0-9a-f]{32}\.zip$/.test(path)
    : /^(|\/contents\/(datasets(\/[0-9a-f]{32}\.zip)?|models(\/latest\.json)?)\?ref=main)$/.test(path)
  if (!okPath) throw Error('path')
  const headers = {Accept: accept, Authorization: `Bearer ${tok}`, 'X-GitHub-Api-Version': '2022-11-28'}
  if (method === 'PUT' || method === 'DELETE') headers['Content-Type'] = 'application/json'
  const res = await fetchFn(GH_API + path, {method, redirect: 'error', cache: 'no-store', credentials: 'omit', signal, headers,
    ...(opts.body ? {body: opts.body} : {})})
  if (res.redirected || (res.status >= 300 && res.status < 400)) throw Error('redirect')
  if (res.status === 401 || res.status === 403) throw Error(res.status === 401 ? 'auth' : 'forbidden')
  return res
}

async function listDatasetsGithub(token, signal, fetchFn = fetch) {
  await ghRepoCheck(token, signal, fetchFn)
  const res = await ghReq(token, '/contents/datasets?ref=main', 'application/vnd.github+json', signal, fetchFn)
  if (res.status === 404) return {datasets: [], totalBytes: 0}
  if (!res.ok) throw Error('network')
  const list = await res.json()
  if (!Array.isArray(list)) throw Error('invalid')
  const datasets = []; let totalBytes = 0
  for (const item of list) {
    if (!item || typeof item.name !== 'string' || typeof item.path !== 'string' || /[/\\]|\.\./.test(item.name) || item.path !== 'datasets/' + item.name) throw Error('path')
    if (item.type !== 'file' || !/^[0-9a-f]{32}\.zip$/.test(item.name)) continue
    if (!Number.isSafeInteger(item.size) || item.size < 0 || !isHex(item.sha, 40)) throw Error('invalid')
    totalBytes += item.size; datasets.push({name: item.name, size: item.size, sha: item.sha})
  }
  return {datasets: datasets.sort((a, b) => a.name.localeCompare(b.name)), totalBytes}
}

async function deleteDatasetGithub(name, sha, token, signal, fetchFn = fetch) {
  if (!/^[0-9a-f]{32}\.zip$/.test(name) || !isHex(sha, 40)) throw Error('invalid')
  await ghRepoCheck(token, signal, fetchFn)
  const res = await ghReq(token, `/contents/datasets/${name}`, 'application/vnd.github+json', signal, fetchFn, {
    method: 'DELETE', body: JSON.stringify({message: `清理旧设备包 ${name}`, sha, branch: 'main'})
  })
  if (res.status === 409 || res.status === 422) throw Error('conflictPub')
  if (!res.ok) throw Error('delFail')
}

async function ghRepoCheck(token, signal, fetchFn) {
  const repoRes = await ghReq(token, '', 'application/vnd.github+json', signal, fetchFn)
  if (!repoRes.ok) throw Error('repo')
  const repo = await repoRes.json()
  if (!repo || repo.private !== true || repo.full_name !== GH_REPO) throw Error('repo')
}

async function readBody(res, signal, maxOne, state, maxTotal) {
  const len = Number(res.headers?.get?.('content-length'))
  if (Number.isFinite(len) && (len > maxOne || state.total + len > maxTotal)) throw Error('limit')
  const chunks = []
  let used = 0
  if (res.body?.getReader) {
    const reader = res.body.getReader()
    try {
      for (let r; !(r = await reader.read()).done;) {
        signal.throwIfAborted()
        if ((used += r.value.byteLength) > maxOne || (state.total += r.value.byteLength) > maxTotal) throw Error('limit')
        chunks.push(r.value)
      }
    } finally { await reader.cancel().catch(() => {}) }
  } else {
    const buf = new Uint8Array(await res.arrayBuffer())
    if ((used = buf.byteLength) > maxOne || (state.total += used) > maxTotal) throw Error('limit')
    chunks.push(buf)
  }
  return {chunks, used}
}

async function pullGithub(token, signal, fetchFn = fetch) {
  await ghRepoCheck(token, signal, fetchFn)
  const listRes = await ghReq(token, '/contents/datasets?ref=main', 'application/vnd.github+json', signal, fetchFn)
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
  const budget = {json: 0, entries: 0}, dl = {total: 0}, packs = []
  for (const name of names.sort()) {
    signal.throwIfAborted()
    const res = await ghReq(token, `/contents/datasets/${name}?ref=main`, 'application/vnd.github.raw', signal, fetchFn)
    if (!res.ok) throw Error('network')
    const {chunks, used} = await readBody(res, signal, MAX_PACK, dl, MAX_CLOUD)
    if (!used) throw Error('invalid')
    packs.push(await readZip(new Blob(chunks), signal, {cloud: true, budget}))
  }
  signal.throwIfAborted()
  return finish(packs, {cloud: true, devices: names.length})
}

async function publishGithub(bundle, token, signal, fetchFn = fetch) {
  if (!bundle || typeof bundle !== 'object') throw Error('invalid')
  const clean = {format: bundle.format, version: bundle.version, ...(bundle.food ? {food: bundle.food} : {}), rules: bundle.rules}
  try { validateBundle(clean) } catch { throw Error('invalid') }
  const bytes = new TextEncoder().encode(JSON.stringify(clean))
  if (!bytes.byteLength || bytes.byteLength > 4 * MiB) throw Error('oversize')
  await ghRepoCheck(token, signal, fetchFn)
  let oldSha = null
  const dirRes = await ghReq(token, '/contents/models?ref=main', 'application/vnd.github+json', signal, fetchFn)
  if (dirRes.status !== 404) {
    if (!dirRes.ok) throw Error('network')
    const list = await dirRes.json()
    if (!Array.isArray(list)) throw Error('invalid')
    let entry = null
    for (const item of list) {
      if (!item || typeof item.name !== 'string' || typeof item.path !== 'string' ||
        /[/\\]|\.\./.test(item.name) || item.path !== 'models/' + item.name) throw Error('path')
      if (item.name === 'latest.json') entry = item
    }
    if (entry) {
      if (entry.type !== 'file' || !isHex(entry.sha, 40) || !Number.isSafeInteger(entry.size) || entry.size < 0 || entry.size > 4 * MiB)
        throw Error('oldInvalid')
      oldSha = entry.sha
      const rawRes = await ghReq(token, '/contents/models/latest.json?ref=main', 'application/vnd.github.raw', signal, fetchFn)
      if (!rawRes.ok) throw Error('network')
      const {chunks, used} = await readBody(rawRes, signal, 4 * MiB, {total: 0}, 4 * MiB)
      if (!used) throw Error('oldInvalid')
      let oldVer
      try { oldVer = JSON.parse(await new Blob(chunks).text())?.version } catch { throw Error('oldInvalid') }
      if (!Number.isSafeInteger(oldVer) || oldVer < 1) throw Error('oldInvalid')
      if (clean.version <= oldVer) throw Error('verRollback')
    }
  }
  signal.throwIfAborted()
  let bin = ''
  for (let i = 0; i < bytes.byteLength; i += 0x8000) bin += String.fromCharCode(...bytes.subarray(i, i + 0x8000))
  const putRes = await ghReq(token, '/contents/models/latest.json', 'application/vnd.github+json', signal, fetchFn, {
    method: 'PUT', body: JSON.stringify({message: `更新菜谱模型 v${clean.version}`, branch: 'main', content: btoa(bin), ...(oldSha ? {sha: oldSha} : {})})
  })
  if (putRes.status === 409 || putRes.status === 422) throw Error('conflictPub')
  if (!putRes.ok) throw Error('pubFail')
  const out = await putRes.json()
  if (out?.content?.path !== 'models/latest.json' || !isHex(out?.content?.sha, 40)) throw Error('pubFail')
  return {version: clean.version, sha: out.content.sha, replaced: Boolean(oldSha)}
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
      oversize: '模型或规则超限（食材 3 万项/2 MiB，统一包 2000 条/4 MiB），请减少样本后重试。',
      auth: '令牌无效或已过期，请检查后重试。',
      forbidden: '无权限读取私有仓库或触发限流，请确认该仓库细粒度 Contents 只读权限。',
      repo: '仓库校验失败：目标必须是预期的私有仓库。',
      redirect: '已拒绝重定向请求，未继续拉取。',
      path: '检测到不可信路径，已中止拉取。',
      network: 'GitHub 拉取失败，请检查网络后重试。',
      empty: '快照为空，暂无学习样本。',
      tipOnly: '仅含技巧样本，不训练食材模型，仍会学习技巧规则。',
      few: '食材样本不足（需 3 条确认食材、3 条误提和 2 个有效来源），仍会学习规则。',
      same: '两类食材没有可区分的特征，仍会学习规则。',
      devices: '设备', foods: '食材', steps: '步骤', tips: '技巧', confirms: '确认',
      positive: '确认食材', negative: '误提', groups: '有效来源',
      skip: '未验证：按来源留出两类样本后，训练集无法保留每类至少 3 条和 2 个来源。',
      valid: '按来源留出验证', fp: '误报（食材被标为误提）', fn: '漏报（未检出误提）',
      rules: '精确规则', conflict: '冲突过滤', unsafe: '不安全跳过', ruleFood: '食材', ruleStep: '步骤', ruleTip: '技巧',
      delFail: '删除设备包失败，请确认令牌具备读写权限或稍后重试。', dsBtn: '管理设备包', dsEmpty: '云端暂无设备包。',
      dsLoading: '正在加载设备包清单…', dsDel: '删除', dsConfirm: '确认删除', dsRefresh: '刷新',
      rVal: '规则来源验证', rSkip: '无法验证（有效来源不足 2 个）', rNone: '跨源无重复项可核对（命中 0）',
      rHit: '命中', rOk: '正确', rBad: '错误', localOnly: '本地结果不含来源 ID，仅允许本地下载。',
      cmpPick: '选择上一版对比', cmpInvalid: '上一版模型包 JSON 无效或超 4 MiB。',
      cmpRule: '规则对比', cmpAdd: '新增', cmpDel: '移除', cmpChg: '变更', cmpSame: '不变',
      cmpHit: '同批规则命中', cmpFood: '同批食材', cmpNone: '无食材模型',
      test: '输入食材名试判', risk: '误提分数', bad: '疑似误提', good: '未达误提阈值',
      save: '下载食材模型 JSON', saveAll: '下载统一模型包 JSON',
      pub: '发布到 GitHub', pubConfirm: '确认发布', pubCancel: '取消', publishing: '正在发布 models/latest.json…',
      pubHint: `发布令牌须仅对该私库授予细粒度 Contents 读写权限；仅存内存，取消或关闭即清空，不保存不记录。`,
      pubToken: 'GitHub 细粒度读写发布令牌', pubFood: '含食材模型', pubYes: '是', pubNo: '否',
      pubSummary: `目标：${GH_REPO}（main）models/latest.json。将整包覆盖线上文件，旧版本由 Git 提交历史保留。`,
      pubOk: '已发布统一模型包，版本', pubFirst: '首次发布', pubReplaced: '已覆盖旧版本', pubAbort: '已取消等待；如请求已发出，请以仓库历史为准。',
      oldInvalid: '线上已有模型无法解析或格式异常，已拒绝覆盖。', verRollback: '版本号低于或等于线上已有版本，已拒绝覆盖。',
      conflictPub: '线上文件发生并发变更或校验冲突，请重新核对后再试。', pubFail: '发布失败，未更新成功，请检查权限与网络。',
      bindTitle: 'GitHub 账号授权', boundAs: '已绑定', notBound: '未绑定（可设备授权或手动输入令牌）',
      bindingInvalid: '绑定授权已失效，请重新授权。', rebind: '换绑', unbind: '解除本机授权',
      unbindDone: '已解除本机授权；如需彻底撤销，请到 GitHub → Settings → Applications 手动撤销。',
      cidHint: '输入公开 Client ID（Iv1. / Iv23 前缀，非纯数字 App ID，记忆可换）', cidPh: 'GitHub App Client ID（Iv1. 或 Iv23…）',
      clientId: 'Client ID 格式无效：仅接受 GitHub App 的 Iv1. 或 Iv23 前缀公开 ID，切勿粘贴 App ID 或令牌。',
      devStart: '开始设备授权', devCancel: '取消授权', devWait: '等待 GitHub 授权中…', devCopy: '复制短码', devCopied: '已复制',
      devOpen: '打开官方授权页', devOk: '绑定成功。', devCancelMsg: '已取消设备授权。',
      deviceFail: '设备授权失败，请核对 Client ID 与 App 已启用 Device Flow 及私库 Contents 权限。',
      deviceDenied: '你已拒绝授权。', deviceExpired: '授权短码已过期，请重新发起。',
      hostUnavailable: '主机侧授权服务不可用，请改用手动令牌或离线 ZIP。', loopbackOnly: '仅限本机受信会话发起设备授权与绑定操作。',
      useManual: '改用手动令牌', useBound: '使用绑定账号', pubUseBound: '将使用已绑定账号发布，无需粘贴令牌。', pubUseManual: '改用手动发布令牌'
    }
    const en = {
      title: 'Recipe trainer', close: 'Close', pick: 'Select training ZIP', pull: 'Pull from GitHub',
      busy: 'Reading and training…', pulling: 'Pulling from GitHub and training…',
      hint: 'Use a v1 or v2 recipe training export, or pull the latest snapshot from the private repo. Local only; images are skipped.',
      ghHint: `Repo: ${GH_REPO} (main). Use a fine-grained token with Contents read-only access to this repo only; kept in memory, cleared on close, never saved or logged.`,
      'token': 'Fine-grained read-only GitHub token',
      invalid: 'Invalid or damaged training ZIP. Export again and retry.',
      limit: 'Limit: 12 MiB/pack, 64 MiB download, 4 MiB/JSON, 32 MiB extracted, 1024 chars/ingredient.',
      oversize: 'Limit exceeded (food 30k weights/2 MiB, bundle 2000 rules/4 MiB). Reduce data and retry.',
      auth: 'Token is invalid or expired.',
      forbidden: 'Access denied or rate limited. Check fine-grained Contents read-only permission.',
      repo: 'Repository check failed: target must be the expected private repo.',
      redirect: 'Redirect refused. Pull aborted.',
      path: 'Untrusted path detected. Pull aborted.',
      network: 'GitHub pull failed. Check your network and retry.',
      empty: 'Snapshot is empty. No learning records yet.',
      tipOnly: 'Tips only; skipping food model and learning tip rules.',
      few: 'Insufficient food samples (3 each from 2 sources). Rules are still learned.',
      same: 'No distinguishing food features. Rules are still learned.',
      devices: 'Devices', foods: 'Ingredients', steps: 'Steps', tips: 'Tips', confirms: 'Confirmed',
      positive: 'Confirmed foods', negative: 'Mistakes', groups: 'Sources',
      skip: 'No validation: holding out both classes by source leaves fewer than 3 of each or fewer than 2 training sources.',
      valid: 'Source holdout', fp: 'False alarms', fn: 'Missed mistakes',
      rules: 'Exact rules', conflict: 'Conflicts filtered', unsafe: 'Unsafe skipped', ruleFood: 'Ingredient', ruleStep: 'Step', ruleTip: 'Tip',
      delFail: 'Failed to delete dataset pack. Check write permission and retry.', dsBtn: 'Manage packs', dsEmpty: 'No remote dataset packs.',
      dsLoading: 'Loading remote packs…', dsDel: 'Delete', dsConfirm: 'Confirm delete', dsRefresh: 'Refresh',
      rVal: 'Rule holdout', rSkip: 'Not verifiable (< 2 sources)', rNone: 'No cross-source matches (0 hits)',
      rHit: 'Hits', rOk: 'Correct', rBad: 'Wrong', localOnly: 'Local export has empty sources; local download only.',
      cmpPick: 'Compare previous JSON', cmpInvalid: 'Invalid previous bundle JSON or > 4 MiB.',
      cmpRule: 'Rule diff', cmpAdd: 'Added', cmpDel: 'Removed', cmpChg: 'Changed', cmpSame: 'Same',
      cmpHit: 'Same-batch rule hits', cmpFood: 'Same-batch food', cmpNone: 'No food model',
      test: 'Test ingredient name', risk: 'Mistake score', bad: 'Possible mistake', good: 'Below threshold',
      save: 'Download food model JSON', saveAll: 'Download unified bundle JSON',
      pub: 'Publish to GitHub', pubConfirm: 'Confirm publish', pubCancel: 'Cancel', publishing: 'Publishing models/latest.json…',
      pubHint: 'Use a separate fine-grained token with Contents read/write access to this private repo only; kept in memory, cleared on cancel/close.',
      pubToken: 'Fine-grained read/write publish token', pubFood: 'Includes food model', pubYes: 'Yes', pubNo: 'No',
      pubSummary: `Target: ${GH_REPO} (main) models/latest.json. Full-file overwrite; prior versions remain in Git history.`,
      pubOk: 'Published unified bundle, version', pubFirst: 'initial release', pubReplaced: 'replaced previous', pubAbort: 'Cancelled waiting; check repo history if already sent.',
      oldInvalid: 'Existing remote model cannot be parsed; overwrite refused.', verRollback: 'Version is older than or equal to remote; overwrite refused.',
      conflictPub: 'Remote file changed concurrently or conflict occurred. Review and retry.', pubFail: 'Publish failed. Nothing marked as published.',
      bindTitle: 'GitHub account binding', boundAs: 'Bound', notBound: 'Not bound (use device flow or manual token)',
      bindingInvalid: 'Saved authorization expired or was revoked. Please re-authorize.', rebind: 'Rebind', unbind: 'Remove local binding',
      unbindDone: 'Local binding removed. To revoke on GitHub, visit Settings → Applications → Authorized GitHub Apps.',
      cidHint: 'Public Client ID (Iv1. / Iv23 prefix, not numeric App ID; remembered and editable)', cidPh: 'GitHub App Client ID (Iv1. or Iv23…)',
      clientId: 'Invalid Client ID: only GitHub App public IDs starting with Iv1. or Iv23 are accepted.',
      devStart: 'Start device auth', devCancel: 'Cancel auth', devWait: 'Waiting for GitHub authorization…', devCopy: 'Copy code', devCopied: 'Copied',
      devOpen: 'Open GitHub device page', devOk: 'Account bound.', devCancelMsg: 'Device authorization cancelled.',
      deviceFail: 'Device authorization failed. Check Client ID, Device Flow, and private repo Contents access.',
      deviceDenied: 'Authorization was denied.', deviceExpired: 'Device code expired. Start again.',
      hostUnavailable: 'Host auth bridge unavailable. Use a manual token or local ZIP.', loopbackOnly: 'Device authorization is allowed only from a trusted local session.',
      useManual: 'Use manual token', useBound: 'Use bound account', pubUseBound: 'Publishes with the bound account; no token paste needed.', pubUseManual: 'Use manual publish token'
    }
    function Trainer({t, isLocal = () => true}) {
      const dialog = useRef(null), picker = useRef(null), prevPicker = useRef(null), task = useRef(null), pubTask = useRef(null), dsTask = useRef(null)
      const devTask = useRef(null), devTimer = useRef(null), devFlowRef = useRef(null)
      const [result, set] = useState({}), [name, rename] = useState(''), [token, setToken] = useState(''), [prev, setPrev] = useState(null)
      const [pubOpen, setPubOpen] = useState(false), [pubToken, setPubToken] = useState(''), [pubState, setPubState] = useState(null)
      const [dsState, setDsState] = useState(null), [confirmDel, setConfirmDel] = useState(null)
      const [binding, setBinding] = useState({bound: false}), [clientId, setClientId] = useState(() => readSavedClientId())
      const [devFlow, setDevFlow] = useState(null), [devMsg, setDevMsg] = useState(null), [rebind, setRebind] = useState(false)
      const [manualMode, setManualMode] = useState(false), [manualPub, setManualPub] = useState(false), [copied, setCopied] = useState(false)
      const [hostReady, setHostReady] = useState(true)
      const setFlow = f => { devFlowRef.current = f; setDevFlow(f) }
      const stopDev = () => { if (devTimer.current) { clearTimeout(devTimer.current); devTimer.current = null }; devTask.current?.abort(); devTask.current = null }
      useEffect(() => () => { task.current?.abort(); pubTask.current?.abort(); dsTask.current?.abort(); stopDev(); if (devFlowRef.current) hostReq('device-cancel', {flowId: devFlowRef.current.flowId}).catch(() => {}) }, [])
      function clearPub(keepMsg) {
        pubTask.current?.abort(); pubTask.current = null
        setPubOpen(false); setPubToken(''); setPubState(keepMsg || null)
      }
      function cancelDevice(silent = false) {
        const cur = devFlowRef.current
        stopDev(); setFlow(null); setCopied(false)
        if (cur) hostReq('device-cancel', {flowId: cur.flowId}).catch(() => {})
        if (!silent) setDevMsg('devCancelMsg')
      }
      function reset(clearToken = false) {
        task.current?.abort(); task.current = null
        dsTask.current?.abort(); dsTask.current = null
        clearPub(); set({}); rename(''); setPrev(null); setDsState(null); setConfirmDel(null)
        if (picker.current) picker.current.value = ''
        if (prevPicker.current) prevPicker.current.value = ''
        if (clearToken) { setToken(''); cancelDevice(true); setDevMsg(null); setRebind(false) }
      }
      async function refreshBinding() {
        if (!isLocal()) { setHostReady(false); return }
        try {
          const d = await hostReq('status', {})
          setHostReady(true); setBinding(d.binding || {bound: false})
          if (d.binding?.clientId && isValidClientId(d.binding.clientId)) { setClientId(d.binding.clientId); saveClientId(d.binding.clientId) }
        } catch (e) { setHostReady(false); if (e.message === 'loopbackOnly') setDevMsg('loopbackOnly') }
      }
      function pollDevice(flowId, delayMs) {
        if (devTimer.current) clearTimeout(devTimer.current)
        devTimer.current = setTimeout(async () => {
          devTimer.current = null
          const ac = new AbortController()
          devTask.current = ac
          try {
            const r = await hostReq('device-poll', {flowId}, ac.signal)
            if (ac.signal.aborted || devFlowRef.current?.flowId !== flowId) return
            if (r.status === 'pending') return pollDevice(flowId, Math.max(Number(r.retryAfterMs) || 5000, 1000))
            setFlow(null)
            if (r.status === 'authorized') {
              setBinding(r.binding || {bound: false}); setRebind(false); setManualMode(false); setManualPub(false); setDevMsg('devOk')
            } else if (r.status === 'expired') setDevMsg('deviceExpired')
            else if (r.status === 'denied') setDevMsg('deviceDenied')
          } catch (e) {
            if (!ac.signal.aborted) { setFlow(null); setDevMsg(KNOWN_ISSUES.has(e.message) ? e.message : 'deviceFail') }
          }
        }, delayMs)
      }
      async function startDevice() {
        if (!isLocal()) return setDevMsg('loopbackOnly')
        if (/[\r\n]/.test(clientId)) return setDevMsg('clientId')
        const cid = clientId.trim()
        if (!isValidClientId(cid)) return setDevMsg('clientId')
        cancelDevice(true); saveClientId(cid); setDevMsg(null)
        const ac = new AbortController(); devTask.current = ac
        try {
          const r = await hostReq('device-start', {clientId: cid}, ac.signal)
          if (ac.signal.aborted || r.status === 'cancelled') return
          setHostReady(true); setFlow(r); pollDevice(r.flowId, Math.max((r.intervalSec || 5) * 1000, 5000))
        } catch (e) { if (!ac.signal.aborted) setDevMsg(KNOWN_ISSUES.has(e.message) ? e.message : 'deviceFail') }
      }
      async function unbind() {
        cancelDevice(true)
        try { await hostReq('unbind', {}); setBinding({bound: false}); setRebind(false); setDevMsg('unbindDone') }
        catch (e) { setDevMsg(KNOWN_ISSUES.has(e.message) ? e.message : 'hostUnavailable') }
      }
      async function copyCode() {
        try { await navigator.clipboard?.writeText(devFlow?.userCode || ''); setCopied(true); setTimeout(() => setCopied(false), 1500) } catch {}
      }
      async function select(event) {
        const file = event.target.files[0]
        if (!file) return reset()
        const ac = new AbortController()
        task.current?.abort(); task.current = ac
        clearPub(); rename(''); setPrev(null)
        if (prevPicker.current) prevPicker.current.value = ''
        set({busy: 'busy'})
        try {
          const data = await readPack(file, ac.signal)
          if (!ac.signal.aborted) set({...data, file: file.name})
        } catch (e) {
          if (!ac.signal.aborted) set({issue: KNOWN_ISSUES.has(e.message) ? e.message : 'invalid'})
        }
      }
      async function selectPrev(event) {
        const file = event.target.files[0]
        if (!file) return setPrev(null)
        if (file.size > 4 * MiB) return setPrev({issue: 'cmpInvalid'})
        try {
          const data = JSON.parse(await file.text())
          const diff = compareBundle(data, {rules: result.rulesInfo?.rules || [], evalVotes: result.rulesInfo?.evalVotes || [],
            food: result.blob ? result.model : null, foodGroups: result.foodGroups})
          setPrev({file: file.name, diff})
        } catch { setPrev({issue: 'cmpInvalid'}) }
      }
      async function pull() {
        reset()
        const useBound = hostReady && isLocal() && binding.bound && !binding.invalidated && !manualMode
        if (!useBound && !token.trim()) return set({issue: binding.invalidated && !manualMode ? 'bindingInvalid' : 'token'})
        const ac = new AbortController()
        task.current = ac
        set({busy: 'pulling'})
        try {
          const data = useBound ? await pullViaHost(ac.signal) : await pullGithub(token, ac.signal)
          if (!ac.signal.aborted) set({...data, file: GH_REPO, cloud: true})
        } catch (e) {
          if (useBound && (e.message === 'auth' || e.message === 'bindingInvalid')) refreshBinding()
          if (!ac.signal.aborted) set({issue: KNOWN_ISSUES.has(e.message) ? e.message : 'network'})
        }
      }
      async function publish() {
        if (!result.cloud || !result.canPublish || !result.bundle) return
        const useBound = hostReady && isLocal() && binding.bound && !binding.invalidated && !manualPub
        if (!useBound && !pubToken.trim()) return setPubState({issue: binding.invalidated && !manualPub ? 'bindingInvalid' : 'token'})
        const ac = new AbortController()
        pubTask.current?.abort(); pubTask.current = ac
        setPubState({busy: true})
        try {
          const ok = useBound ? (await hostReq('publish', {bundle: result.bundle}, ac.signal)).result : await publishGithub(result.bundle, pubToken, ac.signal)
          if (!ac.signal.aborted) { setPubToken(''); setPubOpen(false); setPubState({ok}) }
        } catch (e) {
          if (useBound && (e.message === 'auth' || e.message === 'bindingInvalid')) refreshBinding()
          if (!ac.signal.aborted) setPubState({issue: KNOWN_ISSUES.has(e.message) ? e.message : 'pubFail'})
        }
      }
      async function loadDatasets() {
        const useBound = hostReady && isLocal() && binding.bound && !binding.invalidated && !manualMode
        if (!useBound && !token.trim()) return setDsState({issue: binding.invalidated && !manualMode ? 'bindingInvalid' : 'token'})
        const ac = new AbortController()
        dsTask.current?.abort(); dsTask.current = ac
        setConfirmDel(null); setDsState({busy: true})
        try {
          const d = useBound ? await hostReq('datasets-list', {}, ac.signal) : await listDatasetsGithub(token, ac.signal)
          if (!ac.signal.aborted) setDsState({list: d.datasets || [], totalBytes: d.totalBytes || 0})
        } catch (e) {
          if (useBound && (e.message === 'auth' || e.message === 'bindingInvalid')) refreshBinding()
          if (!ac.signal.aborted) setDsState({issue: KNOWN_ISSUES.has(e.message) ? e.message : 'network'})
        }
      }
      async function deleteDataset(item) {
        const useBound = hostReady && isLocal() && binding.bound && !binding.invalidated && !manualMode
        if (!useBound && !token.trim()) return setDsState(s => ({...s, issue: binding.invalidated && !manualMode ? 'bindingInvalid' : 'token'}))
        const ac = new AbortController()
        dsTask.current?.abort(); dsTask.current = ac
        setConfirmDel(null); setDsState(s => ({...s, deleting: item.name, issue: null}))
        try {
          if (useBound) await hostReq('datasets-delete', {name: item.name, sha: item.sha}, ac.signal)
          else await deleteDatasetGithub(item.name, item.sha, token, ac.signal)
          if (!ac.signal.aborted) setDsState(s => {
            const list = (s?.list || []).filter(x => x.name !== item.name)
            return {list, totalBytes: list.reduce((a, x) => a + x.size, 0)}
          })
        } catch (e) {
          if (useBound && (e.message === 'auth' || e.message === 'bindingInvalid')) refreshBinding()
          if (!ac.signal.aborted) setDsState(s => ({...s, deleting: null, issue: KNOWN_ISSUES.has(e.message) ? e.message : 'delFail'}))
        }
      }
      function download(blob, filename) {
        const link = document.createElement('a')
        link.href = URL.createObjectURL(blob)
        link.download = filename
        link.click()
        setTimeout(() => URL.revokeObjectURL(link.href), 1000)
      }
      const {stats, model, busy, issue, blob, bundleBlob, rulesInfo: ri} = result, v = model?.validation
      const pubBusy = Boolean(pubState?.busy), locked = Boolean(busy) || pubBusy
      const boundOk = hostReady && isLocal() && binding.bound && !binding.invalidated
      const showBindForm = (!binding.bound || binding.invalidated || rebind) && !devFlow
      const showManualInput = !boundOk || manualMode, showManualPub = !boundOk || manualPub
      const risk = blob && name.trim() ? score(model, name) : null
      const line = (key, value) => `${t(key)} ${value}`
      const boxStyle = {marginTop: 10, padding: 10, borderRadius: 10, border: '1px solid var(--dsw-alias-border-l1)', fontSize: 13}
      const inputStyle = {width: '100%', boxSizing: 'border-box', padding: 8, borderRadius: 8,
        border: '1px solid var(--dsw-alias-border-l1)', color: 'inherit', background: 'transparent'}
      const button = (label, onClick, disabled) => h('button', {type: 'button', onClick, disabled, style: {
        cursor: disabled ? 'default' : 'pointer', color: 'inherit', background: 'transparent', border: '1px solid var(--dsw-alias-border-l1)',
        borderRadius: 8, padding: '3px 10px', whiteSpace: 'nowrap', fontSize: 13}}, t(label))
      const fmtSize = n => n >= MiB ? `${(n / MiB).toFixed(2)} MiB` : `${Math.max(1, Math.round(n / 1024))} KB`
      const fmtRule = r => r.kind === 'food' ? `${t('ruleFood')}：${r.from} → ${r.to}`
        : r.kind === 'step' ? `${t('ruleStep')}：${r.heading ? `[${r.heading}] ` : ''}${r.from} → ${r.to}`
        : `${t('ruleTip')}：${r.heading ? `${r.heading} · ` : ''}${r.from} → ${r.toHeading ? `${r.toHeading} · ` : ''}${r.to}`
      const fmtRVal = (kind, rv) => `${t(kind)} ${!rv ? t('rSkip') : !rv.hits ? `${rv.sources} · ${t('rNone')}`
        : `${rv.sources} · ${line('rHit', rv.hits)} · ${line('rOk', rv.correct)} · ${line('rBad', rv.wrong)}`}`
      const counts = stats && [...(result.cloud ? [line('devices', stats.devices)] : []),
        line('foods', stats.foods), line('steps', stats.steps), line('tips', stats.tips), line('confirms', stats.confirms)].join(' · ')
      const d = prev?.diff
      return h('div', null, button('title', () => { dialog.current.showModal(); refreshBinding() }),
        h('dialog', {ref: dialog, onClose: () => reset(true), 'aria-label': t('title'), onKeyDown: e => e.stopPropagation(),
          style: {width: 'min(520px, 90vw)', maxHeight: '85vh', overflowY: 'auto', margin: 'auto', padding: 22, borderRadius: 16, overflowWrap: 'anywhere',
            background: 'var(--dsw-alias-bg-base, var(--dsw-alias-interactive-bg-hover-solid))', color: 'var(--dsw-alias-label-primary)',
            border: '1px solid var(--dsw-alias-border-l1)', fontSize: 14, lineHeight: 1.7}},
          h('div', {style: {display: 'flex', justifyContent: 'space-between'}}, h('strong', null, t('title')), button('close', () => dialog.current.close())),
          h('p', null, t('hint')),
          h('div', {style: boxStyle},
            h('strong', null, t('bindTitle')),
            h('p', {style: {margin: '4px 0', fontSize: 12, opacity: 0.85}},
              binding.bound ? `${t('boundAs')}：@${binding.login || '?'} · ${binding.clientId}` : t('notBound'),
              binding.invalidated && h('span', null, h('br'), t('bindingInvalid'))),
            binding.bound && !devFlow && h('div', {style: {display: 'flex', gap: 8, flexWrap: 'wrap', marginBottom: 6}},
              button('rebind', () => { setRebind(true); setDevMsg(null) }, locked),
              button('unbind', unbind, locked)),
            showBindForm && h('div', null,
              h('p', {style: {margin: '4px 0', fontSize: 12, opacity: 0.8}}, t('cidHint')),
              h('input', {value: clientId, autoComplete: 'off', spellCheck: false, maxLength: 64,
                placeholder: t('cidPh'), 'aria-label': t('cidPh'), disabled: locked, style: inputStyle,
                onChange: e => { setClientId(e.target.value); if (isValidClientId(e.target.value.trim())) saveClientId(e.target.value.trim()) }}),
              h('div', {style: {display: 'flex', gap: 8, marginTop: 6, flexWrap: 'wrap'}},
                button('devStart', startDevice, locked),
                rebind && button('pubCancel', () => setRebind(false), locked))),
            devFlow && h('div', null,
              h('p', {style: {margin: '4px 0'}}, t('devWait'), ' ',
                h('code', {style: {fontSize: 16, fontWeight: 700, letterSpacing: 2}}, devFlow.userCode), ' ',
                h('progress', {'aria-label': t('devWait')})),
              h('div', {style: {display: 'flex', gap: 8, flexWrap: 'wrap', alignItems: 'center'}},
                button(copied ? 'devCopied' : 'devCopy', copyCode),
                devFlow.verificationUri === GH_VERIFY_URL && h('a', {href: GH_VERIFY_URL, target: '_blank', rel: 'noopener noreferrer',
                  style: {color: 'inherit', fontSize: 13}}, t('devOpen')),
                button('devCancel', () => cancelDevice(false)))),
            devMsg && h('p', {role: 'status', style: {margin: '6px 0 0', fontSize: 12}}, t(devMsg))),
          h('div', {style: {display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginTop: 10, gap: 8}},
            h('p', {style: {fontSize: 12, opacity: 0.8, margin: 0}}, t('ghHint')),
            boundOk && button(manualMode ? 'useBound' : 'useManual', () => setManualMode(x => !x), locked)),
          showManualInput && h('input', {type: 'password', value: token, autoComplete: 'off', spellCheck: false, maxLength: 512,
            placeholder: t('token'), 'aria-label': t('token'), disabled: locked, style: {...inputStyle, marginTop: 6},
            onChange: e => setToken(e.target.value)}),
          h('input', {ref: picker, type: 'file', hidden: true, accept: '.zip', onChange: select}),
          h('input', {ref: prevPicker, type: 'file', hidden: true, accept: '.json', onChange: selectPrev}),
          h('div', {style: {display: 'flex', gap: 8, marginTop: 10, flexWrap: 'wrap'}},
            button('pick', () => { reset(); picker.current.click() }, locked),
            button('pull', pull, locked),
            button('dsBtn', () => dsState ? (dsTask.current?.abort(), setDsState(null), setConfirmDel(null)) : loadDatasets(), locked)),
          dsState && h('div', {style: boxStyle},
            h('div', {style: {display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 8}},
              h('strong', null, `${t('dsBtn')}（${dsState.list ? `${dsState.list.length}/${MAX_PACKS} · ${fmtSize(dsState.totalBytes || 0)}/64 MiB` : '…'}）`),
              button('dsRefresh', loadDatasets, Boolean(dsState.busy || dsState.deleting))),
            dsState.busy && h('p', {style: {margin: '6px 0 0'}}, t('dsLoading')),
            dsState.issue && h('p', {style: {margin: '6px 0 0'}}, t(dsState.issue)),
            dsState.list && !dsState.list.length && h('p', {style: {margin: '6px 0 0', opacity: 0.8}}, t('dsEmpty')),
            dsState.list && dsState.list.map(item => h('div', {key: item.name, style: {display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: 8, marginTop: 6}},
              h('span', {style: {fontSize: 12, fontFamily: 'monospace'}}, `${item.name.slice(0, 8)}….zip · ${fmtSize(item.size)} · ${item.sha.slice(0, 7)}`),
              confirmDel === item.name
                ? h('span', {style: {display: 'flex', gap: 6}},
                    button('dsConfirm', () => deleteDataset(item), Boolean(dsState.deleting)),
                    button('pubCancel', () => setConfirmDel(null), Boolean(dsState.deleting)))
                : button('dsDel', () => setConfirmDel(item.name), Boolean(dsState.deleting))))),
          h('div', {role: 'status'}, busy && h('p', null, t(busy), h('progress', {'aria-label': t(busy)})),
            stats && h('p', null, result.file, h('br'), counts,
              model && h('br'), model && [line('positive', model.positive), line('negative', model.negative), line('groups', model.groups)].join(' · ')),
            issue && h('p', null, t(issue)),
            blob && h('p', null, v ? `${t('valid')} · ${v.tp + v.tn + v.fp + v.fn} · ${line('fp', v.fp)} · ${line('fn', v.fn)}` : t('skip')),
            ri && h('p', {style: {fontSize: 13}},
              `${line('rules', ri.rules.length)}（${line('ruleFood', ri.foodCount || 0)} · ${line('ruleStep', ri.stepCount)} · ${line('ruleTip', ri.tipCount)}）· ${line('conflict', ri.conflicts)} · ${line('unsafe', ri.unsafe)}`,
              h('br'), `${t('rVal')}：${fmtRVal('ruleFood', ri.validation.food)}；${fmtRVal('ruleStep', ri.validation.step)}；${fmtRVal('ruleTip', ri.validation.tip)}`,
              ri.rules.slice(0, 3).map((r, i) => h('span', {key: i}, h('br'), fmtRule(r))))),
          blob && h('div', null,
            h('input', {value: name, maxLength: 1024, placeholder: t('test'), 'aria-label': t('test'),
              style: inputStyle, onChange: e => rename(e.target.value)}),
            h('p', {role: 'status'}, risk !== null && `${t(risk >= .8 ? 'bad' : 'good')} · ${line('risk', risk.toFixed(4))} / 0.80`)),
          bundleBlob && h('div', {style: {display: 'flex', gap: 8, flexWrap: 'wrap', marginTop: 8}},
            blob && button('save', () => download(blob, 'recipe-food-v1.json')),
            button('saveAll', () => download(bundleBlob, 'recipe-model-v1.json')),
            button('cmpPick', () => { if (prevPicker.current) prevPicker.current.value = ''; prevPicker.current?.click() }),
            result.canPublish && button('pub', () => { setPubOpen(true); setPubState(null) }, locked)),
          bundleBlob && !result.cloud && h('p', {style: {fontSize: 12, opacity: 0.8}}, t('localOnly')),
          pubOpen && result.canPublish && result.bundle && h('div', {style: boxStyle},
            h('p', {style: {margin: 0}}, t('pubSummary'), h('br'),
              `${t('pubFood')}：${t(result.bundle.food ? 'pubYes' : 'pubNo')} · ${line('rules', result.bundle.rules.length)}（${line('ruleFood', ri?.foodCount || 0)} · ${line('ruleStep', ri?.stepCount || 0)} · ${line('ruleTip', ri?.tipCount || 0)}）· v${result.bundle.version}`),
            h('div', {style: {display: 'flex', justifyContent: 'space-between', alignItems: 'center', margin: '6px 0', gap: 8}},
              h('p', {style: {fontSize: 12, opacity: 0.8, margin: 0}}, t(showManualPub ? 'pubHint' : 'pubUseBound')),
              boundOk && button(manualPub ? 'useBound' : 'pubUseManual', () => setManualPub(x => !x), pubBusy)),
            showManualPub && h('input', {type: 'password', value: pubToken, autoComplete: 'off', spellCheck: false, maxLength: 512,
              placeholder: t('pubToken'), 'aria-label': t('pubToken'), disabled: pubBusy, style: inputStyle,
              onChange: e => setPubToken(e.target.value)}),
            h('div', {style: {display: 'flex', gap: 8, marginTop: 8}},
              button('pubConfirm', publish, pubBusy),
              button('pubCancel', () => clearPub(pubBusy ? {issue: 'pubAbort'} : null)))),
          pubState && h('p', {role: 'status', style: {fontSize: 13}}, pubState.busy ? t('publishing')
            : pubState.ok ? `${t('pubOk')} ${pubState.ok.version}（${t(pubState.ok.replaced ? 'pubReplaced' : 'pubFirst')}）` : t(pubState.issue)),
          prev && h('p', {role: 'status', style: {fontSize: 13}}, prev.issue ? t(prev.issue) : [
            prev.file, h('br'),
            `${t('cmpRule')} · ${line('cmpAdd', d.added)} · ${line('cmpDel', d.removed)} · ${line('cmpChg', d.changed)} · ${line('cmpSame', d.same)}`,
            h('br'), `${t('cmpHit')}：${d.prevEval.hits}（${d.prevEval.correct}/${d.prevEval.wrong}）→ ${d.currEval.hits}（${d.currEval.correct}/${d.currEval.wrong}）`,
            d.food && h('span', null, h('br'), `${t('cmpFood')}：${d.food.prev ? `${d.food.prev.fp}/${d.food.prev.fn}` : t('cmpNone')} → ${d.food.curr ? `${d.food.curr.fp}/${d.food.curr.fn}` : t('cmpNone')}`)
          ])))
    }
    return {
      inject: ['slots', 'locale'],
      apply(ctx) {
        ctx.effect(() => ctx.locale.register(ns, {zh, en}))
        const slot = 'conversation.composer.dock', isLocal = () => ctx.get('connection')?.isLoopback !== false
        ctx.slots.inject(slot, () => ctx.slots.register({name: slot, id: ns, order: 5, locale: ns}, props => h(Trainer, {...props, isLocal})))
      }
    }
  }
})
})()
