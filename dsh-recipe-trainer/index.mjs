import { randomUUID as nodeRandomUUID } from 'node:crypto'

const MiB = 1024 * 1024, MAX_PACK = 12 * MiB, MAX_CLOUD = 64 * MiB, MAX_PACKS = 32, MAX_BUNDLE = 4 * MiB, MAX_REQ = 5 * MiB
const GH_REPO = '1938321675/FamilyRecipes-Learning', GH_API = `https://api.github.com/repos/${GH_REPO}`
const GH_USER_API = 'https://api.github.com/user', GH_DEVICE_URL = 'https://github.com/login/device/code'
const GH_TOKEN_URL = 'https://github.com/login/oauth/access_token', GH_VERIFY_URL = 'https://github.com/login/device'
const API_PATH = '/api/recipe-trainer', CRED_KEY = 'dsh-recipe-trainer/github-app', GH_VERSION = '2022-11-28'
const CLIENT_ID_RE = /^Iv[1-9][0-9]*(?:\.[0-9a-fA-F]{16}|[A-Za-z0-9]{10,48})$/
const HEX_40_RE = /^[0-9a-f]{40}$/, PACK_NAME_RE = /^[0-9a-f]{32}\.zip$/
const VALID_ACTIONS = new Set(['status', 'device-start', 'device-poll', 'device-cancel', 'unbind', 'pull', 'publish'])
const KNOWN_ERR = new Set(['notBound', 'bindingInvalid', 'auth', 'forbidden', 'repo', 'redirect', 'path', 'limit',
  'oversize', 'invalid', 'network', 'oldInvalid', 'verRollback', 'conflictPub', 'pubFail', 'deviceFail'])
const isValidClientId = v => typeof v === 'string' && v.length <= 64 && CLIENT_ID_RE.test(v)
const isValidToken = v => typeof v === 'string' && v.length > 0 && v.length <= 512 && !/[\s\r\n]/.test(v)
const safeJson = (data, status = 200) => Response.json(data, { status, headers: { 'cache-control': 'no-store' } })
const fail = (issue, status = 400) => safeJson({ ok: false, issue }, status)
const hasBadName = i => !i || typeof i.name !== 'string' || typeof i.path !== 'string' || /[/\\]|\.\./.test(i.name)
const isLoopback = h => h === 'localhost' || h === '[::1]' || (/^127\.\d{1,3}\.\d{1,3}\.\d{1,3}$/.test(h) && h.split('.').every(p => +p <= 255))

function isLocalTrustedRequest(req) {
  const host = req.headers.get('host'), origin = req.headers.get('origin')
  if (!host || req.headers.get('sec-fetch-site') === 'cross-site') return false
  try {
    if (!isLoopback(new URL(`http://${host}`).hostname)) return false
    if (!origin) return true
    const o = new URL(origin), h = new URL(`${o.protocol}//${host}`)
    return (o.protocol === 'http:' || o.protocol === 'https:') && o.host === h.host
  } catch { return false }
}

function isSafeVerifyUri(v) {
  try { const u = new URL(v); return u.protocol === 'https:' && u.hostname === 'github.com' && u.pathname === '/login/device' && !u.username && !u.password }
  catch { return false }
}

function toBindingView(rec) {
  const p = rec?.kind === 'grant' && rec.payload && typeof rec.payload === 'object' ? rec.payload : null
  if (!p || !isValidToken(p.accessToken) || !isValidClientId(p.clientId)) return { bound: false }
  return { bound: true, clientId: p.clientId, login: typeof p.login === 'string' ? p.login : '',
    boundAt: Number.isSafeInteger(p.boundAt) ? p.boundAt : 0, invalidated: Boolean(p.invalidated),
    invalidReason: typeof p.invalidReason === 'string' ? p.invalidReason : '' }
}

function cleanBundle(b) {
  if (!b || typeof b !== 'object' || b.format !== 'recipe-model-v1' || !Number.isSafeInteger(b.version) || b.version < 1) throw Error('invalid')
  if (!Array.isArray(b.rules) || b.rules.length > 2000) throw Error('oversize')
  for (const r of b.rules) if (!r || typeof r !== 'object' || !['step', 'tip'].includes(r.kind) || typeof r.from !== 'string' || typeof r.to !== 'string' ||
    r.from.length > 1024 || r.to.length > 1024 || (r.heading !== undefined && (typeof r.heading !== 'string' || r.heading.length > 1024)) ||
    (r.toHeading !== undefined && (typeof r.toHeading !== 'string' || r.toHeading.length > 1024))) throw Error('invalid')
  if (b.food !== undefined && (!b.food || typeof b.food !== 'object' || Array.isArray(b.food) || !b.food.weights || typeof b.food.weights !== 'object')) throw Error('invalid')
  const clean = { format: b.format, version: b.version, ...(b.food ? { food: b.food } : {}), rules: b.rules }, bytes = Buffer.from(JSON.stringify(clean), 'utf8')
  if (!bytes.byteLength || bytes.byteLength > MAX_BUNDLE) throw Error('oversize')
  return { clean, bytes }
}

export function createRecipeTrainerHost({ credentials, fetchFn = fetch, now = () => Date.now(), randomUUID = nodeRandomUUID }) {
  let pendingFlow = null
  const lifetime = new AbortController()
  const abortPending = () => { if (pendingFlow) { pendingFlow.ac.abort(); pendingFlow = null } }
  const postHeaders = { Accept: 'application/json', 'Content-Type': 'application/json', 'User-Agent': 'dsh-recipe-trainer' }
  const safeFetch = async (url, init) => {
    const res = await fetchFn(url, { ...init, redirect: 'error', cache: 'no-store' })
    if (res.redirected || (res.status >= 300 && res.status < 400)) throw Error('redirect')
    return res
  }

  async function ghApi(token, path, accept, signal, opts = {}) {
    if (!isValidToken(token)) throw Error('auth')
    const method = opts.method || 'GET', isUser = path === '@user'
    const okPath = method === 'PUT' ? path === '/contents/models/latest.json'
      : isUser || /^(|\/contents\/(datasets(\/[0-9a-f]{32}\.zip)?|models(\/latest\.json)?)\?ref=main)$/.test(path)
    if (!okPath) throw Error('path')
    const headers = { Accept: accept, Authorization: `Bearer ${token}`, 'X-GitHub-Api-Version': GH_VERSION, 'User-Agent': 'dsh-recipe-trainer',
      ...(method === 'PUT' ? { 'Content-Type': 'application/json' } : {}) }
    const res = await safeFetch(isUser ? GH_USER_API : GH_API + path, { method, signal, headers, ...(opts.body ? { body: opts.body } : {}) })
    if (res.status === 401) throw Error('auth')
    if (res.status === 403) throw Error('forbidden')
    return res
  }

  const markInvalid = reason => credentials.modifyRecord(CRED_KEY, async cur => cur?.kind === 'grant' && cur.payload && typeof cur.payload === 'object'
    ? { kind: 'grant', payload: { ...cur.payload, invalidated: true, invalidReason: reason } } : undefined)

  async function readBoundToken() {
    const rec = await credentials.readRecord(CRED_KEY), p = rec?.kind === 'grant' && rec.payload && typeof rec.payload === 'object' ? rec.payload : null
    if (!p || !isValidToken(p.accessToken) || !isValidClientId(p.clientId)) throw Error('notBound')
    if (p.invalidated) throw Error('bindingInvalid')
    return p.accessToken
  }

  async function withAuth(fn) {
    const token = await readBoundToken()
    try { return await fn(token) } catch (e) { if (e.message === 'auth') await markInvalid('auth'); throw e }
  }

  const checkRepo = async (token, signal) => {
    const res = await ghApi(token, '', 'application/vnd.github+json', signal), repo = res.ok ? await res.json() : null
    if (!repo || repo.private !== true || repo.full_name !== GH_REPO) throw Error('repo')
  }
  const readUser = async (token, signal) => {
    const res = await ghApi(token, '@user', 'application/vnd.github+json', signal), u = res.ok ? await res.json() : null
    if (!u || typeof u.login !== 'string' || !u.login || !Number.isSafeInteger(u.id)) throw Error('auth')
    return { login: u.login, userId: u.id }
  }
  async function readBody(res, signal, maxOne, state, maxTotal) {
    const len = Number(res.headers?.get?.('content-length'))
    if (Number.isFinite(len) && (len > maxOne || state.total + len > maxTotal)) throw Error('limit')
    const chunks = []; let used = 0
    if (res.body?.getReader) {
      const reader = res.body.getReader()
      try {
        for (let r; !(r = await reader.read()).done;) {
          signal.throwIfAborted()
          const n = r.value.byteLength
          if ((used += n) > maxOne || (state.total += n) > maxTotal) throw Error('limit')
          chunks.push(Buffer.from(r.value.buffer, r.value.byteOffset, n))
        }
      } finally { await reader.cancel().catch(() => {}) }
    } else {
      const buf = Buffer.from(await res.arrayBuffer())
      if ((used = buf.byteLength) > maxOne || (state.total += used) > maxTotal) throw Error('limit')
      chunks.push(buf)
    }
    return { buf: Buffer.concat(chunks), used }
  }

  async function handleStatus(body, signal) {
    const rec = await credentials.readRecord(CRED_KEY), view = toBindingView(rec)
    if (!body?.verify || !view.bound || view.invalidated) return safeJson({ ok: true, binding: view })
    try { await readUser(rec.payload.accessToken, signal); await checkRepo(rec.payload.accessToken, signal); return safeJson({ ok: true, binding: view }) }
    catch (e) {
      if (e.message === 'auth') { await markInvalid('auth'); return safeJson({ ok: true, binding: { ...view, invalidated: true, invalidReason: 'auth' } }) }
      return safeJson({ ok: true, binding: view, verifyIssue: e.message })
    }
  }

  async function handleDeviceStart(body, signal) {
    const clientId = body?.clientId
    if (!isValidClientId(clientId)) return fail('clientId')
    abortPending()
    const ac = new AbortController(), merged = AbortSignal.any([signal, ac.signal, lifetime.signal])
    const res = await safeFetch(GH_DEVICE_URL, { method: 'POST', signal: merged, headers: postHeaders, body: JSON.stringify({ client_id: clientId }) })
    if (!res.ok) return fail('deviceFail', 502)
    const d = await res.json()
    if (typeof d?.device_code !== 'string' || !d.device_code || typeof d?.user_code !== 'string' || !d.user_code) return fail('deviceFail', 502)
    const verificationUri = isSafeVerifyUri(d.verification_uri) ? d.verification_uri : GH_VERIFY_URL
    const expiresIn = Number.isSafeInteger(d.expires_in) && d.expires_in > 0 ? Math.min(d.expires_in, 1800) : 900
    const intervalSec = Number.isSafeInteger(d.interval) && d.interval >= 5 ? Math.min(d.interval, 60) : 5
    if (merged.aborted) return safeJson({ ok: true, status: 'cancelled' })
    const ts = now(), flowId = randomUUID()
    pendingFlow = { flowId, clientId, deviceCode: d.device_code, userCode: d.user_code, verificationUri,
      intervalMs: intervalSec * 1000, expiresAt: ts + expiresIn * 1000, nextPollAt: ts + intervalSec * 1000, polling: false, ac }
    return safeJson({ ok: true, flowId, clientId, userCode: d.user_code, verificationUri, expiresAt: pendingFlow.expiresAt, intervalSec })
  }

  async function handleDevicePoll(body, signal) {
    const flow = pendingFlow
    if (!flow || body?.flowId !== flow.flowId) return safeJson({ ok: true, status: 'cancelled' })
    const ts = now()
    if (ts >= flow.expiresAt) { abortPending(); return safeJson({ ok: true, status: 'expired' }) }
    if (flow.polling || ts < flow.nextPollAt) return safeJson({ ok: true, status: 'pending', retryAfterMs: Math.max(flow.nextPollAt - ts, 1000), expiresAt: flow.expiresAt })
    flow.polling = true
    const merged = AbortSignal.any([signal, flow.ac.signal, lifetime.signal])
    try {
      const res = await safeFetch(GH_TOKEN_URL, { method: 'POST', signal: merged, headers: postHeaders,
        body: JSON.stringify({ client_id: flow.clientId, device_code: flow.deviceCode, grant_type: 'urn:ietf:params:oauth:grant-type:device_code' }) })
      if (!res.ok) { abortPending(); return fail('deviceFail', 502) }
      const d = await res.json()
      if (pendingFlow !== flow) return safeJson({ ok: true, status: 'cancelled' })
      if (d?.error) {
        if (d.error === 'authorization_pending' || d.error === 'slow_down') {
          if (d.error === 'slow_down') flow.intervalMs = Math.max(flow.intervalMs + 5000, Number.isSafeInteger(d.interval) && d.interval > 0 ? d.interval * 1000 : 0)
          flow.nextPollAt = now() + flow.intervalMs
          return safeJson({ ok: true, status: 'pending', ...(d.error === 'slow_down' ? { slowDown: true } : {}), retryAfterMs: flow.intervalMs, expiresAt: flow.expiresAt })
        }
        abortPending()
        return d.error === 'expired_token' ? safeJson({ ok: true, status: 'expired' }) : d.error === 'access_denied' ? safeJson({ ok: true, status: 'denied' }) : fail('deviceFail', 502)
      }
      if (!isValidToken(d?.access_token)) { abortPending(); return fail('deviceFail', 502) }
      try {
        const user = await readUser(d.access_token, merged)
        await checkRepo(d.access_token, merged)
        const saved = await credentials.modifyRecord(CRED_KEY, async () => ({ kind: 'grant',
          payload: { clientId: flow.clientId, accessToken: d.access_token, login: user.login, userId: user.userId, boundAt: now(), invalidated: false, invalidReason: '' } }))
        abortPending()
        return safeJson({ ok: true, status: 'authorized', binding: toBindingView(saved) })
      } catch (e) {
        abortPending()
        const known = ['auth', 'forbidden', 'repo', 'redirect'].includes(e.message) ? e.message : 'deviceFail'
        return fail(known, known === 'repo' ? 403 : 502)
      }
    } finally { if (pendingFlow === flow) flow.polling = false }
  }

  const handlePull = signal => withAuth(async token => {
    await checkRepo(token, signal)
    const listRes = await ghApi(token, '/contents/datasets?ref=main', 'application/vnd.github+json', signal)
    if (listRes.status === 404) return safeJson({ ok: true, packs: [] })
    const list = listRes.ok ? await listRes.json() : (() => { throw Error('network') })()
    if (!Array.isArray(list)) throw Error('invalid')
    const names = []; let planned = 0
    for (const item of list) {
      if (hasBadName(item) || item.path !== 'datasets/' + item.name) throw Error('path')
      if (item.type !== 'file' || !PACK_NAME_RE.test(item.name)) continue
      if (!Number.isSafeInteger(item.size) || item.size < 1 || item.size > MAX_PACK || (planned += item.size) > MAX_CLOUD || names.length >= MAX_PACKS) throw Error('limit')
      names.push(item.name)
    }
    const dl = { total: 0 }, packs = []
    for (const name of names.sort()) {
      signal.throwIfAborted()
      const res = await ghApi(token, `/contents/datasets/${name}?ref=main`, 'application/vnd.github.raw', signal)
      if (!res.ok) throw Error('network')
      const { buf, used } = await readBody(res, signal, MAX_PACK, dl, MAX_CLOUD)
      if (!used) throw Error('invalid')
      packs.push({ name, dataBase64: buf.toString('base64') })
    }
    return safeJson({ ok: true, packs })
  })
  const handlePublish = (body, signal) => withAuth(async token => {
    const { clean, bytes } = cleanBundle(body?.bundle)
    await checkRepo(token, signal)
    let oldSha = null
    const dirRes = await ghApi(token, '/contents/models?ref=main', 'application/vnd.github+json', signal)
    if (dirRes.status !== 404) {
      if (!dirRes.ok) throw Error('network')
      const list = await dirRes.json()
      if (!Array.isArray(list)) throw Error('invalid')
      let entry = null
      for (const item of list) {
        if (hasBadName(item) || item.path !== 'models/' + item.name) throw Error('path')
        if (item.name === 'latest.json') entry = item
      }
      if (entry) {
        if (entry.type !== 'file' || !HEX_40_RE.test(entry.sha || '') || !Number.isSafeInteger(entry.size) || entry.size < 0 || entry.size > MAX_BUNDLE) throw Error('oldInvalid')
        oldSha = entry.sha
        const rawRes = await ghApi(token, '/contents/models/latest.json?ref=main', 'application/vnd.github.raw', signal)
        if (!rawRes.ok) throw Error('network')
        const { buf, used } = await readBody(rawRes, signal, MAX_BUNDLE, { total: 0 }, MAX_BUNDLE)
        if (!used) throw Error('oldInvalid')
        let oldVer
        try { oldVer = JSON.parse(buf.toString('utf8'))?.version } catch { throw Error('oldInvalid') }
        if (!Number.isSafeInteger(oldVer) || oldVer < 1) throw Error('oldInvalid')
        if (clean.version <= oldVer) throw Error('verRollback')
      }
    }
    signal.throwIfAborted()
    const putRes = await ghApi(token, '/contents/models/latest.json', 'application/vnd.github+json', signal, {
      method: 'PUT', body: JSON.stringify({ message: `更新菜谱模型 v${clean.version}`, branch: 'main', content: bytes.toString('base64'), ...(oldSha ? { sha: oldSha } : {}) }),
    })
    if (putRes.status === 409 || putRes.status === 422) throw Error('conflictPub')
    const out = putRes.ok ? await putRes.json() : null
    if (out?.content?.path !== 'models/latest.json' || !HEX_40_RE.test(out?.content?.sha || '')) throw Error('pubFail')
    return safeJson({ ok: true, result: { version: clean.version, sha: out.content.sha, replaced: Boolean(oldSha) } })
  })

  async function handleRequest(request) {
    if (!isLocalTrustedRequest(request)) return fail('loopbackOnly', 403)
    if (request.headers.get('content-type')?.split(';', 1)[0]?.trim().toLowerCase() !== 'application/json') return fail('invalid', 415)
    if (Number(request.headers.get('content-length')) > MAX_REQ) return fail('oversize', 413)
    let body
    try {
      const raw = await request.text()
      if (Buffer.byteLength(raw, 'utf8') > MAX_REQ) return fail('oversize', 413)
      body = raw ? JSON.parse(raw) : {}
    } catch { return fail('invalid', 400) }
    const action = body?.action
    if (typeof action !== 'string' || !VALID_ACTIONS.has(action)) return fail('invalid', 400)
    const signal = AbortSignal.any([request.signal, lifetime.signal])
    try {
      if (action === 'status') return await handleStatus(body, signal)
      if (action === 'device-start') return await handleDeviceStart(body, signal)
      if (action === 'device-poll') return await handleDevicePoll(body, signal)
      if (action === 'device-cancel') { if (pendingFlow && body?.flowId === pendingFlow.flowId) abortPending(); return safeJson({ ok: true }) }
      if (action === 'unbind') { abortPending(); await credentials.deleteRecord(CRED_KEY); return safeJson({ ok: true, binding: { bound: false } }) }
      return action === 'pull' ? await handlePull(signal) : await handlePublish(body, signal)
    } catch (e) {
      if (request.signal.aborted || lifetime.signal.aborted) return fail('cancelled', 499)
      const issue = KNOWN_ERR.has(e?.message) ? e.message : (action === 'publish' ? 'pubFail' : 'network')
      return fail(issue, ['auth', 'notBound', 'bindingInvalid'].includes(issue) ? 401 : ['forbidden', 'repo'].includes(issue) ? 403 : 502)
    }
  }
  return { handleRequest, dispose() { abortPending(); lifetime.abort() } }
}

export function apply(ctx) {
  ctx.inject(['connection', 'credentials'], scope => {
    const service = createRecipeTrainerHost({ credentials: scope.credentials })
    scope.effect(() => {
      const unregister = scope.connection.fetch.register({ path: API_PATH, methods: ['POST'], requestBody: 'buffered', fetch: req => service.handleRequest(req) })
      return async () => { service.dispose(); await unregister() }
    }, 'dsh-recipe-trainer: GitHub device flow API')
  })
}
