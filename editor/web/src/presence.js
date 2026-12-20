// Collaborator presence polling and server-triggered pack reload detection for XaliMenu.

const PRESENCE_MS = 4000
const PEER_COLOR_RE = /^(?:#[0-9a-f]{3,8}|hsl\(\s*\d{1,3}(?:deg)?(?:\s*,\s*|\s+)\d{1,3}%(?:\s*,\s*|\s+)\d{1,3}%\s*\))$/i

/** Returns a validated hex/HSL peer badge color, falling back to `#58a6ff`. */
export const safePeerColor = (raw) => (typeof raw === 'string' && PEER_COLOR_RE.test(raw.trim()) ? raw.trim() : '#58a6ff')

/** Starts periodic collaborator presence polling for [app]. */
export function startPresence(app) {
  stopPresence(app)
  if (!app.server) return
  syncPresence(app)
  app.presenceTimer = setInterval(() => {
    if (typeof document !== 'undefined' && document.hidden) return
    if (!app.serverOffline) syncPresence(app)
  }, PRESENCE_MS)
}

/** Stops any active presence polling timer and pending debounced push for [app]. */
export function stopPresence(app) {
  if (app.presenceTimer) { clearInterval(app.presenceTimer); app.presenceTimer = null }
  if (app.presenceDebounce) { clearTimeout(app.presenceDebounce); app.presenceDebounce = null }
}

/** Debounces a presence update when the user switches menus, items, or slots. */
export function notifyPresenceSoon(app) {
  if (!app.server || app.serverOffline) return
  clearTimeout(app.presenceDebounce)
  app.presenceDebounce = setTimeout(() => syncPresence(app), 180)
}

/** Sends the user's current selection/tab to the server and merges peer, IP-verification, and pack-reload updates. */
export async function syncPresence(app, force = false) {
  const server = app.server
  if (!server || (app.presenceInFlight && !force)) return
  const reqId = (app._presenceSeq = (app._presenceSeq ?? 0) + 1)
  app.presenceInFlight = true
  try {
    const reply = await server.presence({
      clientId: app.clientId,
      name: server.from || null,
      menu: app.name || null,
      item: app.picked.item || null,
      slot: app.picked.slot ?? null,
      area: app.picked.area ?? 'items',
      tab: app.tab,
    })
    if (app.server !== server || reqId !== app._presenceSeq) return
    const wasOffline = app.serverOffline
    app.serverOffline = false
    app.offlineTimedOut = false
    app.offlineMessage = ''

    let ipChanged = false
    if (app.serverInfo && typeof reply.ipVerified === 'boolean') {
      if (app.serverInfo.ipVerified !== reply.ipVerified || app.serverInfo.ipNotice !== reply.ipNotice) {
        app.serverInfo = {
          ...app.serverInfo,
          ipVerified: reply.ipVerified,
          ipNotice: reply.ipNotice,
          clientName: reply.clientName ?? app.serverInfo.clientName,
        }
        ipChanged = true
      }
    }

    const installed = app._installedPackInfo !== undefined ? app._installedPackInfo : app.serverInfo
    const prevRev = typeof installed?.packRevision === 'number' ? installed.packRevision : 0
    const prevHash = installed?.packHash ?? null
    const prevUrl = installed?.packUrl ?? null
    const curAdv = app.serverInfo ? (app._latestPackInfo ?? app.serverInfo) : null
    const baseUrl = (u) => (typeof u === 'string' ? u.split('?')[0] : null)
    const advRev = typeof reply.packRevision === 'number' ? reply.packRevision : (typeof curAdv?.packRevision === 'number' ? curAdv.packRevision : 0)
    const advHash = reply.packHash !== undefined ? reply.packHash : (curAdv?.packHash ?? null)
    const advSize = reply.packSize !== undefined ? reply.packSize : (curAdv?.packSize ?? null)
    const advUrl = reply.packUrl !== undefined ? reply.packUrl : (curAdv?.packUrl ?? null)
    const packChanged = Boolean(curAdv) && (
      advRev > prevRev ||
      (advHash && advHash !== prevHash) ||
      (!advHash && advUrl && baseUrl(advUrl) !== baseUrl(prevUrl))
    )
    if (packChanged) {
      const advertised = { packRevision: advRev, packHash: advHash, packSize: advSize, packUrl: advUrl }
      app._latestPackInfo = advertised
      if (!app.packReloading && !app._initialPackPending) {
        const targetKey = `${advRev}|${advHash ?? ''}|${baseUrl(advUrl) ?? ''}`
        if (targetKey !== app._packRetryTarget || Date.now() >= (app._packRetryAfter ?? 0)) {
          app.reloadServerPack(advertised, targetKey)
        }
      }
    }

    const nextPeers = Array.isArray(reply.peers)
      ? reply.peers.map((p) => ({ ...p, color: safePeerColor(p?.color) }))
      : []
    const nextKey = JSON.stringify(nextPeers)
    const peersChanged = nextKey !== app.peerKey
    app.peers = nextPeers
    app.peerKey = nextKey
    if (wasOffline || ipChanged || peersChanged) {
      app.refreshHeader()
      if (app.tab === 'Editor') app.editor.refresh()
    }
  } catch (error) {
    if (app.server !== server || reqId !== app._presenceSeq) return
    if (error.offline) app.markOffline(error.message, { timeout: Boolean(error.timeout) })
  } finally {
    if (app.server === server && reqId === app._presenceSeq) app.presenceInFlight = false
  }
}
