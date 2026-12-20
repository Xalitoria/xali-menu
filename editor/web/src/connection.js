// Server/relay connection staging, `#data=` link loading, retry, and server pack reloads for XaliMenu.

import { isValidMenuId, isValidMenuName, sourceFingerprint } from './drafts.js'
import { RelayServer } from './relay.js'
import { clearServerRegistries } from './registry.js'
import { configure, forgetCatalog, services } from './services.js'
import { settings as assetSettings } from './shared/assets.js'
import { settings as iconSettings } from './shared/icons.js'
import { confirmModal, promptModal } from './shared/modal.js'
import { isPlainObject, safeSessionGet, safeSessionSet } from './shared/util.js'
import { decodeData, defaultRelay, isSafeEndpoint, Server } from './source.js'

/** Prompts once per tab for the display name attached to shared-link edits (tolerates blocked `sessionStorage`). */
export async function askName() {
  let name = safeSessionGet('xm-name', '')
  if (!name) {
    const entered = await promptModal({
      title: 'Shared Editor Session',
      message: 'Your name, for the admin who approves your edits:',
      placeholder: 'Your name',
      confirmText: 'Continue',
    })
    name = (entered ?? '').trim().slice(0, 32) || 'guest'
    safeSessionSet('xm-name', name)
  }
  return name
}

/**
 * Connects [app] to a server/relay and/or loads a `#data=...` menu from parsed fragment parameters [hash].
 * Stages handshake, bundled `#data=` decoding, and initial menu reads before publishing the new server so failures
 * never leave the previous server's document attached to the replacement server.
 * When [keepMenu] is true, the current menu remains loaded and is flagged for overwrite confirmation if it exists on the target server.
 */
export async function loadHash(app, hash, { keepMenu = false, confirmedData = false, confirmedDiscard = false } = {}) {
  let attempt = null
  try {
    const hasServer = Boolean(hash.code || (hash.server && hash.token))
    if (hasServer) {
      const endpointUrl = hash.code ? (hash.relay || defaultRelay()) : hash.server
      if (!isSafeEndpoint(endpointUrl)) {
        app.setStatus('Refused to connect: editor endpoints must use https:// (or http://localhost) with no embedded credentials.', true)
        app.draw()
        return
      }
      attempt = (app._connectAttempt = (app._connectAttempt ?? 0) + 1)
      const startEdit = (hash.data || !keepMenu) ? app.captureEditState() : null
      const nextServer = hash.code
        ? RelayServer.fromCode(endpointUrl, hash.code, '')
        : new Server(endpointUrl, hash.token)
      let decodedData = null
      let decodedName = null
      if (hash.data) {
        decodedName = (hash.name === undefined || hash.name === null || hash.name === '') ? 'menu' : String(hash.name)
        if (!isValidMenuId(decodedName)) {
          throw new Error(`'${decodedName}' is not a valid menu name.`)
        }
      }
      const prevStatus = app.status ?? ''
      const prevStatusBad = Boolean(app.statusBad)
      const restoreStatus = () => {
        if (attempt === app._connectAttempt && app.status === 'Connecting to server…' && !app.statusBad) {
          app.setStatus(prevStatus, prevStatusBad)
        }
      }
      app.setStatus('Connecting to server…')
      const info = await nextServer.info()
      if (attempt !== app._connectAttempt) return
      if (hash.data) {
        decodedData = await decodeData(hash.data)
        if (attempt !== app._connectAttempt) return
        if (!isPlainObject(decodedData?.menu ?? decodedData)) {
          throw new Error('Shared link does not contain a valid menu object.')
        }
      }
      if (info.shared && !info.readOnly && !nextServer.from) {
        nextServer.from = await askName()
        if (attempt !== app._connectAttempt) return
      }

      const menus = Array.isArray(info.menus) ? info.menus : []
      const requested = hash.menu || info.initialMenu
      const keepingCurrent = Boolean(!decodedData && keepMenu && Object.keys(app.store.value).length > 0)
      let initialMenuName = null
      let stagedMenu = null
      let createRequested = false
      if (!decodedData && !keepingCurrent) {
        if (requested && menus.includes(requested)) {
          initialMenuName = requested
        } else if (requested) {
          if (!isValidMenuName(requested)) {
            throw new Error(`'${requested}' is not a valid menu name.`)
          }
          createRequested = true
        } else if (menus.length > 0) {
          initialMenuName = menus[0]
        }
        if (initialMenuName !== null) {
          if (!isValidMenuId(initialMenuName)) {
            throw new Error(`Server returned invalid menu name '${initialMenuName}'.`)
          }
          stagedMenu = await nextServer.menu(initialMenuName)
          if (attempt !== app._connectAttempt) return
          if (!isPlainObject(stagedMenu)) {
            throw new Error('The server returned an invalid menu document.')
          }
        }
      }

      if (decodedData) {
        const needsInitialConfirm = !confirmedData && app.hasUnsaved() && !app.hasEditStateChanged(startEdit)
        const ok = needsInitialConfirm
          ? await confirmModal({
              title: 'Discard Unsaved Changes?',
              message: 'Discard the unsaved changes to the current menu and load the shared link?',
              confirmText: 'Discard',
              danger: true,
            })
          : await app.confirmDiscardIfChanged(
              startEdit,
              'You edited the current menu while the shared link was loading. Discard those edits and load it?',
              'Discard & Load',
            )
        if (attempt !== app._connectAttempt) return
        if (!ok) { restoreStatus(); return }
      } else if (!keepingCurrent && (Object.keys(app.store.value).length > 0 || app.hasUnsaved())) {
        const needsInitialConfirm = !confirmedDiscard && app.hasUnsaved() && !app.hasEditStateChanged(startEdit)
        const ok = needsInitialConfirm
          ? await confirmModal({
              title: 'Discard Unsaved Changes?',
              message: 'Discard the unsaved changes to the current menu and open the new server?',
              confirmText: 'Discard',
              danger: true,
            })
          : await app.confirmDiscardIfChanged(
              startEdit,
              'You edited the current menu while connecting to the server. Discard those edits and switch?',
              'Discard & Switch',
            )
        if (attempt !== app._connectAttempt) return
        if (!ok) { restoreStatus(); return }
        confirmedDiscard = true
      }

      const prevServer = app.server
      const prevOrigin = app._draftOrigin ?? (prevServer ? sourceFingerprint(prevServer) : null)
      if (prevServer && prevServer !== nextServer) prevServer.leavePresence(app.clientId)
      app.stopPresence()
      app._connectGen = (app._connectGen ?? 0) + 1
      app.presenceInFlight = false
      app.packReloading = false
      app._packReloadSeq = (app._packReloadSeq ?? 0) + 1
      app._initialPackPending = false
      app._installedPackInfo = { packRevision: -1, packHash: null, packSize: null, packUrl: null }
      app._latestPackInfo = packInfoOf(info)
      app._packRollbackInfo = null
      resetPackRetry(app)
      app._presenceSeq = (app._presenceSeq ?? 0) + 1
      app._needsOverwriteConfirm = null
      app._draftOrigin = null
      app._draftOriginReason = null
      clearTimeout(app.fetching)
      clearTimeout(app.resolving)
      app.live = null
      app.peers = []
      app.peerKey = ''
      app.serverOffline = false
      app.offlineTimedOut = false
      app.offlineMessage = ''
      iconSettings.resolved.clear()
      iconSettings.potionColors.clear()
      clearServerRegistries()
      app.pack.clear()
      app.server = nextServer
      assetSettings.skinProxy = (url) => app.server.skin(url)
      assetSettings.playerSkinProxy = (name) => app.server.playerSkin(name)
      assetSettings.gameFile = (file) => app.server.gameFile(file)
      services.server = app.server
      forgetCatalog(); app.known = null
      app.asked.clear()
      if (info.serverVersion || info.packFormat) {
        configure(app.pack.pack, info.serverVersion ?? info.packFormat)
      }
      services.text.preprocess = (text) => app.pack.expand(text)
      if (info.config?.bedrock?.defaultMode) app.editor.bedrockDefault = info.config.bedrock.defaultMode
      app.menuNames = menus
      app.serverInfo = info
      if (decodedData) {
        app._applyLoadedData(decodedData, decodedName, true)
      } else if (keepingCurrent) {
        app.store.dirty = true
        const nextFp = sourceFingerprint(nextServer)
        const transferOrigin = prevOrigin ?? 'local'
        if ((prevServer !== nextServer || transferOrigin === 'new') && transferOrigin !== nextFp) {
          app._draftOrigin = transferOrigin
          app._draftOriginReason = transferOrigin === 'new'
            ? 'created as a new menu without loading it from the server'
            : 'transferred from another server'
          if (menus.includes(app.name)) {
            app._needsOverwriteConfirm = { server: nextServer, gen: app._connectGen, name: app.name, reason: app._draftOriginReason }
          }
        }
        app.scheduleDraft()
        const action = (info.shared || info.ipVerified === false) ? 'send for approval' : 'save'
        app.setStatus(`Connected to server (${info.owner}). Ready to ${action} '${app.name}'.`)
        app.resolveItems()
        app.findCustomItems()
        app.loadKnownItems()
        app.fetchElements()
      } else if (stagedMenu !== null) {
        app.name = initialMenuName
        app._resetMenuViewState()
        app.raw?.discard()
        app.store.load(stagedMenu)
        if (!(requested && menus.includes(requested)) && !info.shared && !info.readOnly) {
          const syncNote = info.ipVerified === false
            ? 'IP check requires approval in /xmenu edits'
            : info.autoReload ? 'auto-reload on' : 'run /xmenu reload after saving'
          app.setStatus(`Opened ${initialMenuName} (${menus.length} menus available; ${syncNote}).`)
        } else {
          app.setStatus(`Opened ${initialMenuName}.`)
        }
        app.notifyPresenceSoon()
        app.draw()
        app.resolveItems()
        app.findCustomItems()
        app.loadKnownItems()
        app.fetchElements()
      } else if (createRequested) {
        app.name = requested
        app._resetMenuViewState()
        app._draftOrigin = 'new'
        app._draftOriginReason = 'created as a new menu without loading it from the server'
        app.raw?.discard()
        app.store.load({ title: requested, size: 27, items: {} }, { dirty: true })
        app.setStatus(`New menu '${requested}' (${menus.length} existing menus available in the dropdown).`)
      } else {
        if ((prevServer && prevServer !== nextServer && Object.keys(app.store.value).length > 0) || app.raw?.pending) {
          app.name = 'menu'
          app._resetMenuViewState()
          app.raw?.discard()
          app.store.load({})
        }
        app.setStatus(`Connected to server (${info.owner}). Click "+ New" to create a menu.`)
      }
      runInitialPackDiscover(app, nextServer, app._connectGen, info)
      app.loadServerRegistries()
      app.startPresence()
    } else if (hash.data) {
      await app.loadData(hash.data, hash.name, Boolean(app.server), { confirmed: confirmedData })
    }
  } catch (error) {
    if (attempt !== null && attempt !== app._connectAttempt) return
    if (error.offline && !app.server) app.markOffline(error.message, { timeout: Boolean(error.timeout) })
    app.setStatus(error.message, true)
  }
}

const baseUrlOf = (u) => (typeof u === 'string' ? u.split('?')[0] : null)

function packInfoOf(info) {
  return {
    packRevision: typeof info?.packRevision === 'number' ? info.packRevision : 0,
    packHash: info?.packHash ?? null,
    packSize: info?.packSize ?? null,
    packUrl: info?.packUrl ?? null,
  }
}

function packTargetKey(info) {
  const p = packInfoOf(info)
  return `${p.packRevision}|${p.packHash ?? ''}|${baseUrlOf(p.packUrl) ?? ''}`
}

function resetPackRetry(app) {
  app._packRetryTarget = null
  app._packRetryCount = 0
  app._packRetryAfter = 0
}

/** Records the latest advertised server pack metadata as acknowledged (e.g. after a manual pack load). */
export function acknowledgePackInfo(app) {
  const latest = app?._latestPackInfo ?? app?.serverInfo
  if (!latest) return
  app._installedPackInfo = packInfoOf(latest)
  resetPackRetry(app)
}

function recordPackBackoff(app, targetKey) {
  if (!targetKey) return
  if (app._packRetryTarget === targetKey) app._packRetryCount = (app._packRetryCount ?? 0) + 1
  else { app._packRetryTarget = targetKey; app._packRetryCount = 1 }
  const delay = Math.min(60_000, 4_000 * (2 ** (app._packRetryCount - 1)))
  app._packRetryAfter = Date.now() + delay
}

function runInitialPackDiscover(app, server, gen, info) {
  const initialInfo = packInfoOf(info)
  const initialTarget = packTargetKey(initialInfo)
  const reloadSeq = app._packReloadSeq ?? 0
  app._initialPackPending = true
  if (app.pack) app.pack.lastDiscoverOutcome = null
  const isCurrent = () => app.isSameConnection(server, gen) && (app._packReloadSeq ?? 0) === reloadSeq
  Promise.resolve(app.pack?.discover?.()).then((updated) => {
    if (!isCurrent()) return
    const outcome = app.pack?.lastDiscoverOutcome
    if (updated || outcome === 'empty') {
      app._installedPackInfo = initialInfo
      resetPackRetry(app)
    } else if (outcome !== 'aborted') {
      recordPackBackoff(app, initialTarget)
    }
  }).catch(() => {
    if (isCurrent()) recordPackBackoff(app, initialTarget)
  }).finally(() => {
    if (app.isSameConnection(server, gen)) app._initialPackPending = false
  })
}

/** Reloads the resource pack, glyphs, custom item catalog, and item resolutions after a server pack reload or manual request. */
export async function reloadServerPack(app, advertised = null, targetKey = null) {
  const server = app.server
  const isAuto = advertised !== null
  if (!server || (isAuto && app.packReloading)) return false
  const gen = app._connectGen ?? 0
  const reloadSeq = (app._packReloadSeq = (app._packReloadSeq ?? 0) + 1)
  if (!isAuto) app._initialPackPending = false
  const isCurrentReload = () => app.isSameConnection(server, gen) && app._packReloadSeq === reloadSeq
  app.packReloading = true
  const nextPackInfo = advertised
    ? packInfoOf(advertised)
    : (app._latestPackInfo ? packInfoOf(app._latestPackInfo) : null)
  const effectiveTargetKey = targetKey ?? (nextPackInfo ? packTargetKey(nextPackInfo) : (app.serverInfo ? packTargetKey(app.serverInfo) : null))
  if (nextPackInfo && app.serverInfo && !app._packRollbackInfo) {
    app._packRollbackInfo = packInfoOf(app.serverInfo)
  }
  if (advertised) app._latestPackInfo = nextPackInfo
  if (nextPackInfo && app.serverInfo) app.serverInfo = { ...app.serverInfo, ...nextPackInfo }
  const restorePackInfo = () => {
    if (app._packRollbackInfo && app.serverInfo) {
      app.serverInfo = { ...app.serverInfo, ...app._packRollbackInfo }
    }
    app._packRollbackInfo = null
  }
  let updated = false
  let settled = false
  try {
    app.setStatus(isAuto
      ? 'Nexo / ItemsAdder reloaded — updating resource pack in the editor…'
      : 'Loading resource pack from server…')
    iconSettings.resolved.clear()
    app.asked.clear()
    forgetCatalog()
    app.known = null
    if (app.pack) app.pack.lastDiscoverOutcome = null
    updated = Boolean(await app.pack.discover())
    if (!isCurrentReload()) return false
    const packLoadSeq = app.pack?._loadSeq
    const outcome = app.pack?.lastDiscoverOutcome
    if (updated || outcome === 'empty') {
      app._installedPackInfo = nextPackInfo ?? packInfoOf(app.serverInfo)
      app._packRollbackInfo = null
      resetPackRetry(app)
      settled = true
    } else if (outcome === 'aborted') {
      restorePackInfo()
      settled = true
      return false
    } else {
      restorePackInfo()
      recordPackBackoff(app, effectiveTargetKey)
      settled = true
    }
    await Promise.all([app.resolveItems(), app.loadKnownItems(), app.findCustomItems()])
    if (!isCurrentReload() || app.pack?._loadSeq !== packLoadSeq) return updated
    const detail = app.pack.message
    if (updated) {
      app.setStatus(detail || 'Resource pack updated from server.', Boolean(detail))
    } else {
      app.setStatus(detail || 'No replacement resource pack was installed.', Boolean(detail))
    }
    app.draw()
    return updated
  } catch {
    if (isCurrentReload() && !updated && !settled) {
      restorePackInfo()
      recordPackBackoff(app, effectiveTargetKey)
    }
    return updated
  } finally {
    if (isCurrentReload()) app.packReloading = false
  }
}

/** Retries `/v1/info` against the currently attached server after an offline error, ignoring stale responses. */
export async function retryConnection(app) {
  const server = app.server
  if (!server) return
  const gen = app._connectGen ?? 0
  const attempt = (app._retryAttempt = (app._retryAttempt ?? 0) + 1)
  app.setStatus('Reconnecting to server…')
  try {
    const info = await server.info()
    if (!app.isSameConnection(server, gen) || app._retryAttempt !== attempt) return
    if (app._installedPackInfo === undefined && app.serverInfo) {
      app._installedPackInfo = packInfoOf(app.serverInfo)
    }
    app.serverInfo = info
    app._latestPackInfo = packInfoOf(info)
    app._packRollbackInfo = null
    app._packRetryAfter = 0
    app.menuNames = info.menus
    app.serverOffline = false
    app.offlineTimedOut = false
    app.offlineMessage = ''
    app.setStatus(`Reconnected to server (${info.owner}).`)
    app.refreshHeader()
    app.startPresence()
  } catch (error) {
    if (!app.isSameConnection(server, gen) || app._retryAttempt !== attempt) return
    app.markOffline(error.message, { timeout: Boolean(error.timeout) })
    app.setStatus(error.message, true)
  }
}
