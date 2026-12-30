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

export function score(model, name) {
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

export function train(dishes) {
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

export function learnRules(dishes, tips, {cloud = false} = {}) {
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

export function validateBundle(data) {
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

export function compareBundle(prev, curr) {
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

export const isHex = (s, n) => typeof s === 'string' && s.length === n && /^[0-9a-f]+$/.test(s)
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

export function mergePacks(packs, {cloud = false, devices = 0} = {}) {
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
