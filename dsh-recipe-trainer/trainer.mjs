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

export function train(dishes) {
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
