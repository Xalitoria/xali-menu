// Menu document I/O workflows for XaliMenu: open, create, file import/download, link loading, sharing, and cross-server transfer.

import { isValidMenuId, isValidMenuName } from './drafts.js'
import { splitId } from './menuIds.js'
import { h } from './shared/dom.js'
import { confirmModal, promptModal } from './shared/modal.js'
import { isPlainObject, stringifySafeJson } from './shared/util.js'
import { dataLink, decodeData, defaultRelay, download, fromHash, readFile, toFile } from './source.js'

/** Normalizes an optional menu name (defaulting empty/absent to `'menu'`) and rejects invalid/reserved IDs. */
function requireValidMenuId(name) {
  const candidate = (name === undefined || name === null || name === '') ? 'menu' : String(name)
  if (!isValidMenuId(candidate)) throw new Error(`'${candidate}' is not a valid menu name.`)
  return candidate
}

/** Applies an already-decoded `#data=` payload into [app]. */
export function applyLoadedData(app, data, name, connected) {
  app.name = requireValidMenuId(name)
  app._resetMenuViewState()
  app._draftOrigin = 'external:link'
  app._draftOriginReason = 'loaded from a shared link'
  if (connected && app.server && app.menuNames?.includes(app.name)) {
    app._needsOverwriteConfirm = { server: app.server, gen: app._connectGen ?? 0, name: app.name, reason: app._draftOriginReason }
  }
  app.raw?.discard()
  app.store.load(data.menu ?? data, { dirty: Boolean(connected) })
  if (connected) {
    app.setStatus(`Loaded '${app.name}' from link while connected to the server. Click ${app.serverInfo?.shared ? 'Send for approval' : 'Save to server'} when ready.`)
    app.resolveItems()
    app.findCustomItems()
    app.loadKnownItems()
    app.fetchElements()
  } else {
    app.setStatus(`Loaded '${app.name}' from link. Paste a /xmenu edit link via "Save to another server…" to save to a server, or download .conf.`)
  }
}

/** Decodes and loads a `#data=` payload with `_openSeq` and mid-load edit protection. */
export async function loadData(app, encoded, name, connected, { confirmed = false } = {}) {
  const targetName = requireValidMenuId(name)
  if (!confirmed && app.hasUnsaved()) {
    const ok = await confirmModal({
      title: 'Discard Unsaved Changes?',
      message: 'Discard the unsaved changes to the current menu and load the shared link?',
      confirmText: 'Discard',
      danger: true,
    })
    if (!ok) return false
  }
  const seq = (app._openSeq = (app._openSeq ?? 0) + 1)
  const start = app.captureEditState()
  let data
  try {
    data = await decodeData(encoded)
  } catch (error) {
    if (seq !== app._openSeq) return false
    throw error
  }
  if (seq !== app._openSeq) return false
  if (!isPlainObject(data?.menu ?? data)) {
    throw new Error('Shared link does not contain a valid menu object.')
  }
  const ok = await app.confirmDiscardIfChanged(
    start,
    'You edited the current menu while the shared link was loading. Discard those edits and load it?',
    'Discard & Load',
  )
  if (!ok || seq !== app._openSeq) return false
  app._connectAttempt = (app._connectAttempt ?? 0) + 1
  app._applyLoadedData(data, targetName, connected)
  return true
}

/** Opens menu [name] from the currently connected server, guarding against stale responses and mid-load edits. */
export async function openMenu(app, name, { confirmed = false } = {}) {
  if (!isValidMenuId(name)) {
    if (app.menuSelect) app.menuSelect.value = app.name ?? ''
    app.setStatus(`'${name}' is not a valid menu name.`, true)
    return false
  }
  if (!confirmed && app.hasUnsaved()) {
    const ok = await confirmModal({
      title: 'Discard Unsaved Changes?',
      message: 'Discard the changes to the menu that is open?',
      confirmText: 'Discard',
      danger: true,
    })
    if (!ok) {
      if (app.menuSelect) app.menuSelect.value = app.name ?? ''
      return false
    }
  }
  const server = app.server
  if (!server) return false
  const gen = app._connectGen ?? 0
  const seq = (app._openSeq = (app._openSeq ?? 0) + 1)
  const start = app.captureEditState()
  let loaded
  try {
    loaded = await server.menu(name)
    if (!isPlainObject(loaded)) throw new Error('The server returned an invalid menu document.')
  } catch (error) {
    if (seq !== app._openSeq || !app.isSameConnection(server, gen)) return false
    if (app.menuSelect) app.menuSelect.value = app.name ?? ''
    if (error.offline) app.markOffline(error.message, { timeout: Boolean(error.timeout) })
    app.setStatus(error.message ?? `Could not open '${name}'.`, true)
    return false
  }
  if (seq !== app._openSeq || !app.isSameConnection(server, gen)) return false
  const wasOffline = app.serverOffline
  app.serverOffline = false
  app.offlineTimedOut = false
  app.offlineMessage = ''
  const ok = await app.confirmDiscardIfChanged(
    start,
    'You edited the current menu while the requested menu was loading. Discard those edits and open it?',
    'Discard & Open',
  )
  if (!ok || seq !== app._openSeq || !app.isSameConnection(server, gen)) {
    if (app.menuSelect) app.menuSelect.value = app.name ?? ''
    if (wasOffline && app.isSameConnection(server, gen)) {
      app.refreshHeader()
      app.notifyPresenceSoon()
    }
    return false
  }
  app._connectAttempt = (app._connectAttempt ?? 0) + 1
  app.name = name
  app._resetMenuViewState()
  app.raw?.discard()
  app.store.load(loaded)
  app.setStatus(`Opened ${name}.`)
  app.notifyPresenceSoon()
  app.draw()
  app.resolveItems()
  app.findCustomItems()
  app.loadKnownItems()
  app.fetchElements()
  return true
}

/** Opens a local `.conf` / `.json` / `.hocon` file with `_openSeq` and mid-read edit protection. */
export function pickFile(app) {
  const input = h('input', { type: 'file', accept: '.conf,.json,.hocon' })
  input.onchange = async () => {
    const file = input.files[0]
    if (!file) return
    if (app.hasUnsaved()) {
      const ok = await confirmModal({
        title: 'Discard Unsaved Changes?',
        message: 'Discard the unsaved changes to the current menu and open this file?',
        confirmText: 'Discard',
        danger: true,
      })
      if (!ok) return
    }
    const seq = (app._openSeq = (app._openSeq ?? 0) + 1)
    const start = app.captureEditState()
    let committed = false
    try {
      const parsed = readFile(file.name, await file.text())
      if (seq !== app._openSeq) return
      if (!isPlainObject(parsed)) throw new Error('Menu document must be an object.')
      let targetName = file.name.replace(/\.(conf|json|hocon)$/, '')
      if (!isValidMenuId(targetName)) {
        const cleaned = targetName.replace(/[^A-Za-z0-9_-]/g, '-').replace(/^-+|-+$/g, '').slice(0, 64)
        const replacement = await promptModal({
          title: 'Choose Menu Name',
          message: `'${targetName || file.name}' is not a valid menu name. Enter a valid name (letters, digits, - and _, not a reserved name):`,
          initialValue: isValidMenuName(cleaned) ? cleaned : 'imported-menu',
          confirmText: 'Open',
          validate: (v) => (isValidMenuName(v.trim()) ? null : 'Use 1–64 letters, digits, - or _ (not a reserved name).'),
        })
        if (!replacement || seq !== app._openSeq) return
        targetName = replacement.trim()
        if (!isValidMenuId(targetName)) return
      }
      const ok = await app.confirmDiscardIfChanged(
        start,
        'You edited the current menu while the file was loading. Discard those edits and open this file?',
        'Discard & Open',
      )
      if (!ok || seq !== app._openSeq) return
      committed = true
      app._connectAttempt = (app._connectAttempt ?? 0) + 1
      app.raw?.discard()
      app.name = targetName
      app._resetMenuViewState()
      app._draftOrigin = 'external:file'
      app._draftOriginReason = 'loaded from a local file'
      if (app.server && app.menuNames?.includes(app.name)) {
        app._needsOverwriteConfirm = { server: app.server, gen: app._connectGen ?? 0, name: app.name, reason: app._draftOriginReason }
      }
      app.store.load(parsed, { dirty: Boolean(app.server) })
      app.setStatus(`Opened ${file.name}.`)
      app.draw()
      if (app.server) {
        app.resolveItems()
        app.findCustomItems()
        app.loadKnownItems()
        app.fetchElements()
      }
    } catch (error) {
      if (committed || seq === app._openSeq) app.setStatus(`${file.name}: ${error.message}`, true)
    }
  }
  input.click()
}

/** Downloads the current menu as a `.conf` file and marks that snapshot clean. */
export function downloadMenu(app) {
  if (!app.prepareCurrentDocument()) return
  let snapshot
  let file
  try {
    snapshot = stringifySafeJson(app.store.value)
    file = toFile(splitId(app.name).name, app.store.value)
  } catch (error) {
    app.setStatus(`Could not export menu: ${error?.message ?? error}`, true)
    return
  }
  download(file.name, file.text)
  app.store.markSaved(snapshot)
  if (!app.store.dirty && !app.raw?.pending) app.clearOwnedDraft()
  app.setStatus(`Downloaded ${file.name}. Put it in plugins/XaliMenu/menus/ and run /xmenu reload ${app.name}.`)
}

/** Prompts to create a new menu (or open an existing one without double-confirming), scoped to the starting connection. */
export async function createMenu(app) {
  const server = app.server
  const gen = app._connectGen ?? 0
  if (app.hasUnsaved()) {
    const ok = await confirmModal({
      title: 'Discard Unsaved Changes?',
      message: 'Discard the unsaved changes to the current menu?',
      confirmText: 'Discard',
      danger: true,
    })
    if (!ok || !app.isSameConnection(server, gen)) return
  }
  const raw = (await promptModal({
    title: 'New Menu',
    message: 'New menu name (letters, digits, - and _):',
    initialValue: 'new-menu',
    confirmText: 'Create',
  }) ?? '').trim()
  if (!raw || !app.isSameConnection(server, gen)) return
  if (!isValidMenuName(raw)) { app.setStatus(`'${raw}' is not a valid menu name (use letters, digits, - and _, not a reserved name).`, true); return }
  if (app.menuNames.includes(raw)) { await app.open(raw, { confirmed: true }); return }
  app._connectAttempt = (app._connectAttempt ?? 0) + 1
  app.name = raw
  app._resetMenuViewState()
  app._draftOrigin = 'new'
  app._draftOriginReason = 'created as a new menu without loading it from the server'
  app.raw?.discard()
  app.store.load({ title: raw, size: 27, items: {} }, { dirty: true })
  app.setStatus(`Created '${raw}'. Click ${app.serverInfo?.shared ? 'Send for approval' : 'Save to server'} to write it.`)
  app.draw()
}

/** Loads a pasted `#data=...` link or connects to a server/relay link, opening its requested menu instead of keeping the old one. */
export async function promptLink(app) {
  const raw = (await promptModal({
    title: 'Load Editor Link',
    message: 'Paste a 12-character edit code, a /xmenu edit / /xmenu share link, or a #data=... menu link:',
    placeholder: 'https://menu.xali.to/#AbCdEf0123_-',
    confirmText: 'Load',
  }) ?? '').trim()
  if (!raw) return
  const hashIndex = raw.indexOf('#')
  const parsed = fromHash(hashIndex >= 0 ? raw.slice(hashIndex) : raw)
  if (parsed.code && !parsed.relay && /^https?:\/\//i.test(raw)) parsed.relay = defaultRelay(raw)
  if (!parsed.code && !parsed.data && !parsed.server && !parsed.relay) {
    app.setStatus('That does not look like a XaliMenu editor link or 12-character code.', true)
    return
  }
  const hasServer = Boolean(parsed.code || (parsed.server && parsed.token))
  let confirmed = false
  if ((parsed.data || hasServer) && app.hasUnsaved()) {
    const ok = await confirmModal({
      title: 'Discard Unsaved Changes?',
      message: parsed.data
        ? 'Discard the unsaved changes to the current menu and load the shared link?'
        : 'Discard the unsaved changes to the current menu and open the linked server?',
      confirmText: 'Discard',
      danger: true,
    })
    if (!ok) return
    confirmed = true
  }
  await app.loadHash(parsed, {
    keepMenu: false,
    confirmedData: Boolean(parsed.data && confirmed),
    confirmedDiscard: Boolean(hasServer && !parsed.data && confirmed),
  })
  app.draw()
}

/** Connects to another server via its link/code while preserving the current menu, ready to save there. */
export async function saveToAnotherServer(app) {
  if (!app.prepareCurrentDocument()) return
  const raw = (await promptModal({
    title: 'Save to Another Server',
    message: 'Paste the other server\'s 12-character /xmenu edit (or /xmenu share) code or link to save this menu there:',
    placeholder: 'https://menu.xali.to/#AbCdEf0123_-',
    confirmText: 'Connect',
  }) ?? '').trim()
  if (!raw) return
  const hashIndex = raw.indexOf('#')
  const parsed = fromHash(hashIndex >= 0 ? raw.slice(hashIndex) : raw)
  if (parsed.code && !parsed.relay && /^https?:\/\//i.test(raw)) parsed.relay = defaultRelay(raw)
  if (!parsed.code && !(parsed.server && parsed.token)) {
    app.setStatus('That does not look like a /xmenu edit or /xmenu share link/code.', true)
    return
  }
  delete parsed.data
  await app.loadHash(parsed, { keepMenu: true })
  app.draw()
}

/** Encodes the active menu into a `#data=...` fragment URL and copies it to the clipboard (or shows a read-only modal). */
export async function copyShareLink(app) {
  if (!app.prepareCurrentDocument()) return
  if (Object.keys(app.store.value).length === 0) return
  try {
    const link = await dataLink(location.href, app.name, app.store.value)
    if (navigator.clipboard?.writeText) {
      await navigator.clipboard.writeText(link)
      app.setStatus(`Copied shareable link for '${app.name}'. Another admin can open it or paste it into Load link to save to a server.`)
    } else {
      await promptModal({
        title: 'Shareable Menu Link',
        message: 'Copy this shareable menu link:',
        initialValue: link,
        confirmText: 'Done',
        readOnly: true,
        trim: false,
      })
    }
  } catch (error) {
    app.setStatus(`Could not build shareable link: ${error.message}`, true)
  }
}
