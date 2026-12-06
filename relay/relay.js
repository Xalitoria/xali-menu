// The relay for the web editor of XaliMenu: a mailbox that lets a browser talk to a server that only makes outbound connections.
//
// The server (the plugin) opens a session, then asks the relay for work (`poll`) and posts the answers. A browser puts a request in
// the session's mailbox (`call`) and waits for the answer. Everything in a request or an answer is encrypted by the two ends with a key
// that is only in the link's fragment, which the relay never sees; the relay moves bytes, keeps nothing after a call is answered, and
// forgets a session when the server stops asking for work or its time is up. Nothing is written to a disk.
//
//   POST   /s                     (Authorization: Bearer <create token>, when one is set)  ->  201 {id, secret}      body {ttl: seconds}
//   GET    /s/<id>/poll?wait=25   (Bearer <secret>)  ->  200 [{id, data}] with data as base64url, 204 when nothing came, 404 when gone
//   POST   /s/<id>/answer/<call>  (Bearer <secret>)  body: the encrypted answer  ->  204
//   POST   /s/<id>/call           body: the encrypted request  ->  200 the encrypted answer, 504 if the server did not answer, 404 if gone
//   DELETE /s/<id>                (Bearer <secret>)  ->  204
//
// Run it with `node relay.js`; PORT, HOST, XM_RELAY_TOKEN (to restrict who may open sessions) and XM_RELAY_ORIGINS (comma separated sites
// that may call it from a browser; default any, as the contents are encrypted) are read from the environment.

import { createServer } from 'node:http'
import { randomBytes, timingSafeEqual } from 'node:crypto'

const url64 = (bytes) => bytes.toString('base64url')

/**
 * @param {object} [options]
 * @param {string} [options.token] only a request with this token may open a session
 * @param {number} [options.maxBody] the largest message, in bytes
 * @param {number} [options.maxSessions]
 * @param {number} [options.maxTtl] the longest a session may live, in seconds
 * @param {number} [options.idle] seconds without a poll after which a session is forgotten
 * @param {number} [options.callTimeout] seconds a call waits for its answer
 * @param {number} [options.pollWait] the longest a poll waits, in seconds
 * @param {string[]|null} [options.origins] sites allowed to call from a browser, or null for any
 */
export function createRelay(options = {}) {
  const {
    token = '', maxBody = 8 * 1024 * 1024, maxSessions = 1000, maxTtl = 4 * 3600, idle = 120, callTimeout = 30, pollWait = 25, origins = null, trustProxy = false, trustCloudflare = false,
    maxBufferedBytes = Math.max(maxBody * 3, 24 * 1024 * 1024),
    maxCreatesPerMinute = 120,
  } = options
  /** @type {Map<string, {secret: Buffer, expires: number, seen: number, queue: object[], waiting: Map<string, object>, poller: object|null, inFlight: number, bufferedBytes: number}>} */
  const sessions = new Map()
  /** @type {Map<string, {count: number, resetAt: number}>} */
  const createLimits = new Map()

  const isLoopback = (ip) => ip === '127.0.0.1' || ip === '::1' || ip === '::ffff:127.0.0.1'
  const isInternalHop = (ip) => {
    const clean = ip.replace(/^::ffff:/i, '')
    return isLoopback(ip) || /^10\./.test(clean) || /^192\.168\./.test(clean) || /^172\.(1[6-9]|2\d|3[01])\./.test(clean) || /^169\.254\./.test(clean) || /^(fc|fd|fe80)/i.test(clean)
  }
  function clientIpOf(req) {
    const remote = req.socket?.remoteAddress ?? null
    if (trustProxy && isLoopback(remote)) {
      if (trustCloudflare) {
        const cf = req.headers['cf-connecting-ip']
        if (typeof cf === 'string' && cf.trim()) return cf.trim()
      }
      const xff = req.headers['x-forwarded-for']
      const raw = Array.isArray(xff) ? xff.join(',') : xff
      if (typeof raw === 'string' && raw.trim()) {
        const parts = raw.split(',').map((s) => s.trim()).filter(Boolean)
        let rightmost = null
        for (let i = parts.length - 1; i >= 0; i--) {
          if (rightmost === null) rightmost = parts[i]
          if (!isInternalHop(parts[i])) return parts[i]
        }
        if (rightmost) return rightmost
      }
    }
    return remote
  }

  function allowCreate(ip) {
    if (!ip || maxCreatesPerMinute <= 0) return true
    const now = Date.now()
    const bucket = createLimits.get(ip)
    if (!bucket || bucket.resetAt <= now) {
      if (createLimits.size >= 4096) {
        for (const [k, v] of createLimits) if (v.resetAt <= now) createLimits.delete(k)
      }
      createLimits.set(ip, { count: 1, resetAt: now + 60_000 })
      return true
    }
    if (bucket.count >= maxCreatesPerMinute) return false
    bucket.count++
    return true
  }

  const sweep = () => {
    const now = Date.now()
    for (const [id, session] of sessions) {
      if (session.expires < now || session.seen + idle * 1000 < now) end(id)
    }
  }
  const timer = setInterval(sweep, 5000)
  timer.unref()

  function end(id) {
    const session = sessions.get(id)
    if (!session) return
    sessions.delete(id)
    for (const call of session.waiting.values()) { clearTimeout(call.timer); call.answer(404, { error: 'The session has ended' }) }
    if (session.poller) { clearTimeout(session.poller.timer); send(session.poller.res, 404, { error: 'The session has ended' }) }
  }

  function send(res, status, body, headers = {}) {
    if (res.writableEnded) return
    const base = { 'Cache-Control': 'no-store', ...headers }
    if (body === undefined || body === null) { res.writeHead(status, base); res.end(); return }
    if (Buffer.isBuffer(body)) { res.writeHead(status, { 'Content-Type': 'application/octet-stream', ...base }); res.end(body); return }
    res.writeHead(status, { 'Content-Type': 'application/json', ...base })
    res.end(JSON.stringify(body))
  }

  function readBody(req, res, reply = (status, body) => send(res, status, body), limit = maxBody) {
    const cl = Number(req.headers['content-length'])
    if (Number.isFinite(cl) && cl > limit) {
      reply(413, { error: 'The message is too big' })
      req.resume()
      return Promise.resolve(null)
    }
    return new Promise((resolve) => {
      const chunks = []
      let size = 0
      let settled = false
      const done = (value) => { if (!settled) { settled = true; resolve(value) } }
      req.on('data', (chunk) => {
        if (settled) return
        size += chunk.length
        if (size > limit) { reply(413, { error: 'The message is too big' }); req.destroy(); done(null) } else chunks.push(chunk)
      })
      req.on('end', () => done(Buffer.concat(chunks)))
      req.on('error', () => done(null))
      req.on('close', () => { if (!req.complete) done(null) })
    })
  }

  function bearerOf(req) {
    const header = req.headers.authorization ?? ''
    return header.startsWith('Bearer ') ? header.slice(7) : ''
  }

  function authorized(session, req) {
    const given = Buffer.from(bearerOf(req))
    return given.length === session.secret.length && timingSafeEqual(given, session.secret)
  }

  /** Hands waiting calls to a waiting poll, staying within the plugin's 4 MB poll body budget. */
  const MAX_POLL_BYTES = 3_500_000
  function deliver(session) {
    if (!session.poller || session.queue.length === 0) return
    const { res, timer } = session.poller
    clearTimeout(timer)
    session.poller = null
    const batch = []
    let estimated = 2
    while (session.queue.length > 0 && batch.length < 16) {
      const next = session.queue[0]
      const encodedSize = Math.ceil(next.data.length * 4 / 3) + 128
      if (batch.length > 0 && estimated + encodedSize > MAX_POLL_BYTES) break
      batch.push(session.queue.shift())
      estimated += encodedSize
    }
    send(res, 200, batch.map((call) => ({ id: call.id, data: url64(call.data), ...(call.ip ? { ip: call.ip } : {}) })))
  }

  async function handle(req, res) {
    const origin = req.headers.origin
    const allowed = origin && (origins === null || origins.includes(origin))
    const cors = allowed ? { 'Access-Control-Allow-Origin': origins === null ? '*' : origin, Vary: 'Origin' } : {}
    const reply = (status, body, headers = {}) => send(res, status, body, { 'Cache-Control': 'no-store', ...cors, ...headers })
    if (origin && !allowed) return reply(403, { error: 'This site may not use the relay' })
    if (req.method === 'OPTIONS') {
      return reply(204, null, { 'Access-Control-Allow-Methods': 'GET, POST, DELETE, OPTIONS', 'Access-Control-Allow-Headers': 'Authorization, Content-Type', 'Access-Control-Max-Age': '600' })
    }
    const rawParts = new URL(req.url, 'http://relay').pathname.split('/').filter(Boolean)
    const parts = rawParts[0] === 'relay' ? rawParts.slice(1) : rawParts
    const query = new URL(req.url, 'http://relay').searchParams
    if (parts.length === 1 && parts[0] === 'health' && req.method === 'GET') return reply(200, { ok: true })
    if (parts[0] !== 's') return reply(404, { error: 'Unknown request' })

    if (parts.length === 1 && req.method === 'POST') {
      const given = Buffer.from(bearerOf(req))
      const wanted = Buffer.from(token)
      if (token && !(given.length === wanted.length && timingSafeEqual(given, wanted))) return reply(401, { error: 'A token is needed to open a session' })
      if (!allowCreate(clientIpOf(req))) return reply(429, { error: 'Too many sessions opened recently' })
      sweep()
      if (sessions.size >= maxSessions) return reply(503, { error: 'The relay is full' })
      const body = await readBody(req, res, reply, Math.min(maxBody, 16 * 1024))
      if (body === null) return
      if (sessions.size >= maxSessions) return reply(503, { error: 'The relay is full' })
      let parsed = {}
      try { parsed = JSON.parse(body.toString() || '{}') } catch { /* the default */ }
      if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) parsed = {}
      let ttl = Number(parsed.ttl) || 3600
      ttl = Math.min(Math.max(ttl, 60), maxTtl)
      let id
      if (parsed.id !== undefined && parsed.id !== null) {
        if (typeof parsed.id !== 'string' || !/^[A-Za-z0-9_-]{16,43}$/.test(parsed.id)) return reply(400, { error: 'Invalid session id' })
        if (sessions.has(parsed.id)) return reply(409, { error: 'That session id is already in use' })
        id = parsed.id
      } else {
        id = url64(randomBytes(16))
      }
      const secret = url64(randomBytes(24))
      sessions.set(id, { secret: Buffer.from(secret), expires: Date.now() + ttl * 1000, seen: Date.now(), queue: [], waiting: new Map(), poller: null, inFlight: 0, bufferedBytes: 0 })
      return reply(201, { id, secret, ttl })
    }

    const id = parts[1]
    const session = sessions.get(id)
    if (!session) return reply(404, { error: 'There is no such session, or it has ended' })

    if (parts.length === 2 && req.method === 'DELETE') {
      if (!authorized(session, req)) return reply(401, { error: 'Not the secret of this session' })
      end(id)
      return reply(204, null)
    }
    if (parts.length === 3 && parts[2] === 'poll' && req.method === 'GET') {
      if (!authorized(session, req)) return reply(401, { error: 'Not the secret of this session' })
      session.seen = Date.now()
      if (session.poller) { clearTimeout(session.poller.timer); send(session.poller.res, 204, null) }
      const wait = Math.min(Math.max(Number(query.get('wait')) || 0, 0), pollWait)
      if (session.queue.length === 0 && wait === 0) return reply(204, null)
      if (session.queue.length > 0) {
        session.poller = { res, timer: null }
        return deliver(session)
      }
      const timer = setTimeout(() => { if (session.poller?.res === res) { session.poller = null; session.seen = Date.now(); reply(204, null) } }, wait * 1000)
      session.poller = { res, timer }
      res.on('close', () => { if (session.poller?.res === res) { clearTimeout(timer); session.poller = null } })
      return
    }
    if (parts.length === 3 && parts[2] === 'call' && req.method === 'POST') {
      if (session.queue.length + session.waiting.size + session.inFlight >= 64) return reply(429, { error: 'Too many requests are waiting' })
      const cl = Number(req.headers['content-length'])
      if (Number.isFinite(cl) && cl > maxBody) return reply(413, { error: 'The message is too big' })
      if (session.bufferedBytes + (Number.isFinite(cl) && cl > 0 ? cl : 0) > maxBufferedBytes) {
        return reply(429, { error: 'Too many requests are waiting' })
      }
      session.inFlight++
      let data
      try {
        data = await readBody(req, res, reply, Math.min(maxBody, Math.max(0, maxBufferedBytes - session.bufferedBytes)))
      } finally {
        session.inFlight = Math.max(0, session.inFlight - 1)
      }
      if (data === null) return
      if (sessions.get(id) !== session) return reply(404, { error: 'There is no such session, or it has ended' })
      if (session.queue.length + session.waiting.size >= 64 || session.bufferedBytes + data.length > maxBufferedBytes) {
        return reply(429, { error: 'Too many requests are waiting' })
      }
      if (res.destroyed || res.writableEnded) return
      const call = { id: url64(randomBytes(9)), data, ip: clientIpOf(req), timer: null, answer: (status, body) => reply(status, body) }
      session.bufferedBytes += data.length
      const drop = () => {
        clearTimeout(call.timer)
        if (session.waiting.delete(call.id)) session.bufferedBytes = Math.max(0, session.bufferedBytes - call.data.length)
        const at = session.queue.indexOf(call)
        if (at >= 0) session.queue.splice(at, 1)
      }
      call.timer = setTimeout(() => { drop(); reply(504, { error: 'The server did not answer' }) }, callTimeout * 1000)
      session.waiting.set(call.id, call)
      res.on('close', drop)
      session.queue.push(call)
      return deliver(session)
    }
    if (parts.length === 4 && parts[2] === 'answer' && req.method === 'POST') {
      if (!authorized(session, req)) return reply(401, { error: 'Not the secret of this session' })
      const data = await readBody(req, res, reply)
      if (data === null) return
      if (sessions.get(id) !== session) return reply(404, { error: 'There is no such session, or it has ended' })
      const call = session.waiting.get(parts[3])
      if (call) {
        clearTimeout(call.timer)
        session.waiting.delete(call.id)
        session.bufferedBytes = Math.max(0, session.bufferedBytes - call.data.length)
        call.answer(200, data)
      }
      return reply(204, null)
    }
    return reply(404, { error: 'Unknown request' })
  }

  const server = createServer((req, res) => { handle(req, res).catch(() => send(res, 500, { error: 'Internal relay error' })) })
  server.headersTimeout = 15_000
  server.requestTimeout = Math.max(45_000, (Math.max(pollWait, callTimeout) + 15) * 1000)
  server.on('close', () => { clearInterval(timer); for (const id of [...sessions.keys()]) end(id) })
  server.sessions = sessions
  return server
}

if (import.meta.url === `file://${process.argv[1]}`) {
  const rawOrigins = (process.env.XM_RELAY_ORIGINS ?? '').trim()
  const origins = !rawOrigins || rawOrigins === '*' ? null : rawOrigins.split(',').map((s) => s.trim()).filter(Boolean)
  const trustProxy = process.env.XM_RELAY_TRUST_PROXY === '1' || process.env.XM_RELAY_TRUST_PROXY === 'true'
  const trustCloudflare = process.env.XM_RELAY_TRUST_CF === '1' || process.env.XM_RELAY_TRUST_CF === 'true'
  const server = createRelay({ token: process.env.XM_RELAY_TOKEN ?? '', origins, trustProxy, trustCloudflare })
  const port = Number(process.env.PORT ?? 8787)
  server.listen(port, process.env.HOST ?? '127.0.0.1', () => console.log(`XaliMenu relay on port ${port}`))
}
