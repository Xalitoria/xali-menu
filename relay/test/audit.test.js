import { test } from 'node:test'
import assert from 'node:assert/strict'
import worker, { RelaySession } from '../worker.js'
import { createRelay } from '../relay.js'

test('RelaySession does not expire a live WebSocket session on idle, and webSocketError closes socket for 503 failover', async () => {
  const sockets = []
  const state = {
    getWebSockets: () => sockets,
    acceptWebSocket: (ws) => sockets.push(ws),
  }
  const sessionDo = new RelaySession(state, { XM_RELAY_IDLE: '1', XM_RELAY_RECONNECT_GRACE: '0' })
  const createRes = await sessionDo.fetch(new Request('https://relay.test/create', {
    method: 'POST',
    body: JSON.stringify({ id: 'session1234567890', ttl: 3600 }),
  }))
  assert.equal(createRes.status, 201)

  // Attach a mock live plugin socket and simulate > idle seconds passing with auto-responded pings.
  let closed = false
  const ws = {
    readyState: 1,
    close() { closed = true; this.readyState = 3 },
    send() {},
    deserializeAttachment: () => ({ id: 'session1234567890', secret: sessionDo.session.secret, expires: sessionDo.session.expires, seen: Date.now() - 10_000 }),
  }
  sockets.push(ws)
  sessionDo.session.seen = Date.now() - 10_000
  sessionDo.checkExpiry()
  assert.ok(sessionDo.session, 'live connected WebSocket must not be killed by idle timeout')

  // On webSocketError, broken socket is closed and subsequent call gets 503 after reconnectGrace.
  await sessionDo.webSocketError(ws)
  assert.equal(closed, true)
  const callRes = await sessionDo.fetch(new Request('https://relay.test/call', { method: 'POST', body: new Uint8Array([1, 2, 3]) }))
  assert.equal(callRes.status, 503)

  // Once disconnected for longer than idle, checkExpiry ends the session.
  sessionDo.session.disconnectedAt = Date.now() - 10_000
  sessionDo.checkExpiry()
  assert.equal(sessionDo.session, null)
})

test('relay.js picks rightmost non-internal X-Forwarded-For IP and includes CORS headers on 413', async () => {
  const relay = createRelay({ trustProxy: true, maxBody: 16, origins: ['https://menu.xali.to'] })
  await new Promise((resolve) => relay.listen(0, '127.0.0.1', resolve))
  const { port } = relay.address()
  const base = `http://127.0.0.1:${port}`
  try {
    const created = await (await fetch(`${base}/s`, { method: 'POST', body: '{}' })).json()

    // Oversized call returns 413 WITH CORS header.
    const big = await fetch(`${base}/s/${created.id}/call`, {
      method: 'POST',
      headers: { Origin: 'https://menu.xali.to' },
      body: 'x'.repeat(64),
    })
    assert.equal(big.status, 413)
    assert.equal(big.headers.get('access-control-allow-origin'), 'https://menu.xali.to')

    // Client-spoofed leftmost XFF entry is ignored in favor of the rightmost non-internal IP.
    const pollPromise = fetch(`${base}/s/${created.id}/poll?wait=2`, {
      headers: { Authorization: `Bearer ${created.secret}` },
    }).then((r) => r.json())
    const callPromise = fetch(`${base}/s/${created.id}/call`, {
      method: 'POST',
      headers: { 'X-Forwarded-For': '1.2.3.4, 198.51.100.77, 10.0.0.5' },
      body: 'hi',
    })
    const calls = await pollPromise
    assert.equal(calls.length, 1)
    assert.equal(calls[0].ip, '198.51.100.77')
    await fetch(`${base}/s/${created.id}/answer/${calls[0].id}`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${created.secret}` },
      body: 'ok',
    })
    assert.equal((await callPromise).status, 200)
  } finally {
    await new Promise((resolve) => relay.close(resolve))
  }
})

test('worker blocks direct /s/<id>/create bypass, handles JSON null on POST /s, and expires on alarm()', async () => {
  const objects = new Map()
  let alarmAt = null
  const env = {
    XM_RELAY_TOKEN: 'secret-token',
    XM_RELAY_MAX_TTL: '600',
    SESSIONS: {
      idFromName: (name) => name,
      get(id) {
        if (!objects.has(id)) {
          objects.set(id, new RelaySession({
            storage: { setAlarm: async (ts) => { alarmAt = ts } },
          }, env))
        }
        const instance = objects.get(id)
        return { fetch: (input, init) => instance.fetch(input instanceof Request ? input : new Request(input, init)) }
      },
    },
  }

  // External /s/<id>/create MUST be blocked (cannot bypass XM_RELAY_TOKEN or maxTtl).
  const bypass = await worker.fetch(new Request('https://menu.xali.to/relay/s/MDOBu5MeKKxKUvcD8VhhAA/create', {
    method: 'POST',
    body: JSON.stringify({ id: 'MDOBu5MeKKxKUvcD8VhhAA', ttl: 999999 }),
  }), env)
  assert.equal(bypass.status, 404)
  assert.equal(objects.size, 0)

  // Valid token + JSON null body must not 500.
  const created = await worker.fetch(new Request('https://menu.xali.to/relay/s', {
    method: 'POST',
    headers: { Authorization: 'Bearer secret-token' },
    body: 'null',
  }), env)
  assert.equal(created.status, 201)
  const info = await created.json()
  assert.equal(info.ttl, 600)
  assert.ok(typeof alarmAt === 'number' && alarmAt > Date.now())

  // Alarm fires after expiry and tears down the session.
  const inst = objects.get(info.id)
  inst.session.expires = Date.now() - 1
  await inst.alarm()
  assert.equal(inst.session, null)
})

test('relay.js ignores spoofed CF-Connecting-IP unless trustCloudflare is enabled and handles JSON null', async () => {
  const relay = createRelay({ trustProxy: true, origins: null })
  await new Promise((resolve) => relay.listen(0, '127.0.0.1', resolve))
  const { port } = relay.address()
  const base = `http://127.0.0.1:${port}`
  try {
    const res = await fetch(`${base}/s`, { method: 'POST', body: 'null' })
    assert.equal(res.status, 201)
    const created = await res.json()

    const pollPromise = fetch(`${base}/s/${created.id}/poll?wait=2`, {
      headers: { Authorization: `Bearer ${created.secret}` },
    }).then((r) => r.json())
    const callPromise = fetch(`${base}/s/${created.id}/call`, {
      method: 'POST',
      headers: { 'CF-Connecting-IP': '203.0.113.99', 'X-Forwarded-For': '198.51.100.42' },
      body: 'hi',
    })
    const calls = await pollPromise
    assert.equal(calls[0].ip, '198.51.100.42')
    await fetch(`${base}/s/${created.id}/answer/${calls[0].id}`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${created.secret}` },
      body: 'ok',
    })
    assert.equal((await callPromise).status, 200)
  } finally {
    await new Promise((resolve) => relay.close(resolve))
  }
})
