// The page: loads a menu from the server, a link or a file, shows it in tabs, and puts it back.

import { fetchElements as runFetchElements, findCustomItems as runFindCustomItems, loadKnownItems as runLoadKnownItems, loadServerRegistries as runLoadServerRegistries, resolveItems as runResolveItems } from './catalogSync.js'
import { check, slotCount } from './check.js'
import { acknowledgePackInfo as runAcknowledgePackInfo, loadHash as runLoadHash, reloadServerPack as runReloadServerPack, retryConnection as runRetryConnection } from './connection.js'
import { applyLoadedData, copyShareLink as runCopyShareLink, createMenu as runCreateMenu, downloadMenu, loadData as runLoadData, openMenu, pickFile as runPickFile, promptLink as runPromptLink, saveToAnotherServer as runSaveToAnotherServer } from './documents.js'
import { clearDraftMatching, dismissDraft, draftKeyFor, isValidMenuId, readDraft, sourceFingerprint, writeDraft } from './drafts.js'
import { EditorTab, SIZES, TYPES } from './editorTab.js'
import { Form } from './form.js'
import { buildShell, refreshBanners as runRefreshBanners, refreshHeader as runRefreshHeader, refreshPeers as runRefreshPeers } from './header.js'
import { Inventory } from './inventory.js'
import { normalize } from './normalize.js'
import { EMPTY, isPaged, listedSlots, previewMenu, previewPages, TEMPLATE, toggleSlot } from './pages.js'
import { PackPanel } from './panel.js'
import { materialPicker } from './picker.js'
import { addClaim, claimsOf, moveClaim, placesOf, removeClaim } from './placement.js'
import { notifyPresenceSoon as runNotifyPresenceSoon, startPresence as runStartPresence, stopPresence as runStopPresence, syncPresence as runSyncPresence } from './presence.js'
import { RawTab } from './rawTab.js'
import { registryChoices } from './registry.js'
import { createMenuSaveQueue } from './saveQueue.js'
import { Schema } from './schema.js'
import { services } from './services.js'
import { fill, h } from './shared/dom.js'
import { bindDirtyFieldTracking, captureFields, commitActiveFields, findDirtyFields, findInvalidFields, isFieldDirty, restoreFields } from './shared/fields.js'
import { installHexColorPicker } from './shared/hexPicker.js'
import { choiceModal, confirmModal, isModalOpen } from './shared/modal.js'
import { createPrefsStore } from './shared/prefs.js'
import { openCookieConsentModal } from './shared/prefsPanel.js'
import { draftToken, isPlainObject, makeClientId, ownPlain, safeText } from './shared/util.js'
import { geometry } from './shared/window.js'
import { fromHash } from './source.js'
import { Store } from './store.js'

const FIELD_OPTS = { includeInvalid: true }

export class App {
  constructor(root, schema, prefs = createPrefsStore()) {
    this.root = root
    this.schema = schema
    this.prefs = prefs
    this.store = new Store({})
    this.store.normalizer = (menu) => normalize(schema, menu)
    this.form = new Form(schema, this.store, {
      material: (path, value) => materialPicker({
        value: value ?? '', placeholder: 'stone, diamond_sword, itemsadder:ns:id, nexo:ruby, head:Steve',
        commit: (text, final) => (final ? this.store.set(path, text) : this.store.set(path, text, true)),
      }),
      choices: (path) => {
        if (path.length === 1 && path[0] === 'type') return TYPES
        if (path.length === 1 && path[0] === 'size') return SIZES
        if (path.length === 3 && path[0] === 'matrix' && path[1] === 'map') return Object.keys(isPlainObject(this.store.value.items) ? this.store.value.items : {}).map((id) => [id, id])
        if (path.length === 2 && path[0] === 'pages' && path[1] === 'sort') return this.catalogValues().map((name) => [name, name])
        return null
      },
      registry: (field) => {
        if (this.menuNames.length > 0 && (
          (field?.owner === 'Action:open' && field?.key === 'menu')
          || (field?.owner === 'BedrockMenu' && field?.key === 'menu')
          || (field?.owner === 'DialogMenu' && (field?.key === 'fallback-menu' || field?.key === 'dialogs'))
        )) {
          return this.menuNames.map((id) => [id, id])
        }
        return registryChoices(field)
      },
      extraVariants: (base) => {
        if (base === 'Catalog') return Object.keys(this.serverInfo?.catalogs ?? {})
        if (base === 'Action') return this.serverInfo?.actions ?? []
        if (base === 'Condition') return this.serverInfo?.conditions ?? []
        if (base === 'Activator') return this.serverInfo?.activators ?? []
        return []
      },
      extraFields: (typeName) => {
        if (typeName !== 'Item') return []
        const props = this.serverInfo?.itemProperties ?? {}
        return Object.keys(props).sort().map((key) => ({
          key,
          type: { kind: 'custom-property', settings: props[key] ?? {} },
          required: false,
          doc: `Custom item property provided by ${key.split(':')[0]}.`,
        }))
      },
    })
    this.tab = 'Editor'
    /** @type {import('./source.js').Server|null} */
    this.server = null
    this.name = 'menu'
    this.menuNames = []
    this.serverProblems = []
    this.picked = { slot: null, item: null, area: 'items' }
    this.page = 1
    this.live = null
    this.status = ''
    this.customItems = false
    this.showProblems = false
    this.painting = false
    this.placing = false
    this.inventory = new Inventory(this.store, {
      select: (slot, entries, area) => this.pickSlot(slot, entries, area),
      drop: (source, target, copy) => this.drop(source, target, copy),
    })
    this.pack = new PackPanel(this)
    this.editor = new EditorTab(this)
    this.raw = new RawTab(this)
    this.asked = new Set()
    this.clientId = makeClientId()
    this.peers = []
    this.peerKey = ''
    this.presenceTimer = null
    this.presenceInFlight = false
    this.packReloading = false
    this._initialPackPending = false
    this._installedPackInfo = undefined
    this._packRetryTarget = null
    this._packRetryCount = 0
    this._packRetryAfter = 0
    this.serverOffline = false
    this.offlineTimedOut = false
    this.offlineMessage = ''
    this.savedDraft = readDraft()
    this.draftRev = 0
    this.lastWrittenDraft = null
    this.draftSaveError = false
    this._connectGen = 0
    this._saveQueue = createMenuSaveQueue()
    this._needsOverwriteConfirm = null
    this._confirmingSave = null
    this._draftOrigin = null
    this._draftOriginReason = null
    services.onRegistries = () => { if (this.tab === 'Editor') this.draw() }
    bindDirtyFieldTracking(document, () => this.view)
    this.store.onChange((quiet, meta) => this._onStoreChange(quiet, meta))
    window.addEventListener('keydown', (e) => this.keys(e))
    document.addEventListener('click', (e) => {
      const inside = (selector) => e.target.closest?.(selector)
      if (this.editor.popover && !inside('.pop-wrap')) {
        if (!this.commitActiveField()) return
        this.editor.popover = null
        this.draw()
      } else if (this.showProblems && !inside('.problems-wrap')) {
        this.showProblems = false
        this.drawProblems()
      } else if (this.fileMenuOpen && !inside('.menu-drop-wrap')) {
        this.fileMenuOpen = false
        this.refreshHeader()
      }
    })
    document.addEventListener('visibilitychange', () => {
      if (!document.hidden && this.server && !this.serverOffline) this.syncPresence()
    })
    window.addEventListener('beforeunload', (e) => {
      this.flushDraft()
      if (this.server) this.server.leavePresence(this.clientId)
      if (this.hasUnsaved()) e.preventDefault()
    })
    this.build()
  }

  _onStoreChange(quiet, meta) {
    const hasRaw = typeof this.raw?.draft === 'string'
    if ((this.store.dirty && Object.keys(this.store.value).length > 0) || hasRaw || this.lastWrittenDraft) {
      this.scheduleDraft()
    } else if (this.draftSaveError) {
      this._setDraftSaveError(false)
    }
    this.refreshHeader()
    if (quiet) { if (this.tab === 'Editor') this.editor.refresh(); this.fetchElements(); this.resolveSoon(); return }
    if (!this.raw.applying && !meta?.saved) this.raw.discard()
    this.draw()
    this.resolveItems()
    this.findCustomItems()
    this.fetchElements()
  }

  _setDraftSaveError(failed) {
    if (this.draftSaveError === failed) return
    this.draftSaveError = failed
    this.refreshBanners?.()
  }

  _persistDraft() {
    if (!this.clientId && this.savedDraft) return false
    const hasRaw = typeof this.raw?.draft === 'string'
    const hasMenu = Object.keys(this.store.value).length > 0
    if (!hasRaw && (!this.store.dirty || !hasMenu)) {
      if (this.lastWrittenDraft) this.clearOwnedDraft()
      this._setDraftSaveError(false)
      return true
    }
    const prev = this.lastWrittenDraft
    const expected = prev && prev.writer === this.clientId ? prev : null
    const rev = (this.draftRev = (this.draftRev ?? 0) + 1)
    const key = draftKeyFor(this.clientId, rev)
    const origin = this._draftOrigin ?? sourceFingerprint(this.server)
    if (writeDraft(this.name, this.store.value, this.clientId, rev, hasRaw ? this.raw.draft : null, expected, origin)) {
      this.lastWrittenDraft = { key, writer: this.clientId, rev }
      if (prev && prev.key !== key) clearDraftMatching(prev, this.clientId)
      this._setDraftSaveError(false)
      return true
    }
    this._setDraftSaveError(true)
    return false
  }

  isSameConnection(server, gen) {
    return this.server === server && (this._connectGen ?? 0) === gen
  }

  clearOwnedDraft() {
    if (this.draftTimer) { clearTimeout(this.draftTimer); this.draftTimer = null }
    this._setDraftSaveError(false)
    if (!this.lastWrittenDraft) return
    clearDraftMatching(this.lastWrittenDraft, this.clientId ?? null)
    this.lastWrittenDraft = null
  }

  scheduleDraft() {
    clearTimeout(this.draftTimer)
    this.draftTimer = setTimeout(() => {
      this.draftTimer = null
      this._persistDraft()
    }, 500)
  }

  flushDraft() {
    if (this.draftTimer) { clearTimeout(this.draftTimer); this.draftTimer = null }
    this.commitActiveField()
    this._persistDraft()
  }

  /** Reads the address and loads what it points at, then clears secret session credentials from the URL bar once connected. */
  async start() {
    const hash = fromHash(location.hash)
    await this.loadHash(hash)
    if ((hash.code || hash.token) && this.serverInfo && !this.serverOffline && typeof history?.replaceState === 'function') {
      history.replaceState(null, '', location.pathname + location.search)
    }
    this.refreshHeader()
    this.draw()
  }

  loadHash(hash, opts) { return runLoadHash(this, hash, opts) }
  reloadServerPack(advertised = null, targetKey = null) { return runReloadServerPack(this, advertised, targetKey) }
  acknowledgePackInfo() { runAcknowledgePackInfo(this) }
  retryConnection() { return runRetryConnection(this) }
  startPresence() { return runStartPresence(this) }
  stopPresence() { return runStopPresence(this) }
  notifyPresenceSoon() { return runNotifyPresenceSoon(this) }
  syncPresence(force = false) { return runSyncPresence(this, force) }

  _resetMenuViewState() {
    this._openSeq = (this._openSeq ?? 0) + 1
    this._needsOverwriteConfirm = null
    this._confirmingSave = null
    this._draftOrigin = null
    this._draftOriginReason = null
    this.centerStage = true
    this.page = 1
    this.picked = { slot: null, item: null, area: 'items' }
    if (this.inventory) {
      this.inventory.slot = null
      this.inventory.area = 'items'
    }
    if (this.editor) this.editor.popover = null
    this.placing = false
    this.painting = false
    this.serverProblems = []
  }

  _applyLoadedData(data, name, connected) { applyLoadedData(this, data, name, connected) }
  loadData(encoded, name, connected, opts) { return runLoadData(this, encoded, name, connected, opts) }
  open(name, opts) { return openMenu(this, name, opts) }
  loadServerRegistries() { return runLoadServerRegistries(this) }
  loadKnownItems() { return runLoadKnownItems(this) }
  findCustomItems() { return runFindCustomItems(this) }

  allItems() {
    const items = isPlainObject(this.store.value.items) ? this.store.value.items : {}
    return Object.values(items).filter(isPlainObject)
  }

  peersForMenu(menuName) {
    return this.peers.filter((p) => !p.self && p.menu === menuName)
  }

  peersForItem(menuName, itemId) {
    return this.peers.filter((p) => !p.self && p.menu === menuName && p.item === itemId)
  }

  markOffline(message, { timeout = false } = {}) {
    this.flushDraft()
    this.serverOffline = true
    this.offlineTimedOut = Boolean(timeout)
    this.offlineMessage = message || 'The Minecraft server is unreachable.'
    this.peers = []
    this.peerKey = ''
    this.refreshHeader()
  }

  async jumpToPeer(peer) {
    if (!peer || peer.self) return
    if (!this.commitActiveField()) return
    if (peer.menu && peer.menu !== this.name && this.server && this.menuNames.includes(peer.menu)) {
      if (!(await this.open(peer.menu))) return
    }
    if (peer.item && ownPlain(this.store.value.items, peer.item)) {
      this.pickItem(peer.item)
    } else if (peer.slot !== null && peer.slot !== undefined) {
      this.picked = { slot: peer.slot, item: null, area: peer.area ?? 'items' }
      this.inventory.slot = peer.slot
      this.inventory.area = peer.area ?? 'items'
      this.draw()
    }
  }

  saveToAnotherServer() { return runSaveToAnotherServer(this) }

  async restoreSavedDraft() {
    const draft = this.savedDraft
    if (!draft) return
    const startServer = this.server
    const startGen = this._connectGen ?? 0
    const curFp = sourceFingerprint(this.server)
    const draftOrigin = typeof draft.source === 'string' && draft.source ? draft.source : null
    const sourceMismatch = Boolean(this.server && draftOrigin !== curFp)
    if (sourceMismatch || this.hasUnsaved()) {
      const originLabel = draftOrigin === 'new' ? 'a new unsaved menu' : (draftOrigin ? `'${draftOrigin}'` : 'an unknown or older source')
      const message = sourceMismatch
        ? `This draft was saved for ${originLabel}, while you are connected to '${curFp}'. Restore it anyway?${this.hasUnsaved() ? ' This will also replace your current unsaved changes.' : ''}`
        : 'Replace your current unsaved changes with the recovered browser draft?'
      const ok = await confirmModal({
        title: sourceMismatch ? 'Restore Draft from Different Source?' : 'Replace Unsaved Changes?',
        message,
        confirmText: sourceMismatch ? 'Restore Draft' : 'Replace',
        danger: true,
      })
      if (!ok || this.savedDraft !== draft || this.server !== startServer || (this._connectGen ?? 0) !== startGen) return
    }
    this._connectAttempt = (this._connectAttempt ?? 0) + 1
    this.name = draft.name || 'menu'
    this._resetMenuViewState()
    this.raw?.discard()
    this.store.load(draft.menu)
    this.store.dirty = Object.keys(this.store.value).length > 0
    if (typeof draft.rawDraft === 'string' && this.raw) {
      this.raw.draft = draft.rawDraft
      this.tab = 'Raw'
    }
    if (sourceMismatch) {
      this._draftOrigin = draftOrigin ?? 'unknown'
      this._draftOriginReason = draftOrigin === 'new'
        ? 'created as a new menu without loading it from the server'
        : 'restored from a draft saved for another source'
      if (this.menuNames.includes(this.name)) {
        this._needsOverwriteConfirm = {
          server: this.server,
          gen: this._connectGen ?? 0,
          name: this.name,
          reason: this._draftOriginReason,
        }
      }
    } else if (draftOrigin && draftOrigin !== curFp) {
      this._draftOrigin = draftOrigin
      this._draftOriginReason = draftOrigin === 'new'
        ? 'created as a new menu without loading it from the server'
        : 'restored from a draft saved for another source'
    }
    const recoveredToken = draftToken(draft)
    if (this.clientId) {
      this.savedDraft = null
      const persisted = this._persistDraft()
      if (persisted) {
        if (recoveredToken && recoveredToken.key !== this.lastWrittenDraft?.key) {
          dismissDraft(recoveredToken)
        }
        this.setStatus(`Recovered unsaved draft '${this.name}'. Save to a server or download .conf.`)
      } else {
        this.savedDraft = draft
        this.setStatus(`Recovered '${this.name}', but browser storage could not keep a copy. Save to a server or download .conf now.`, true)
      }
    } else {
      this.savedDraft = null
      this.lastWrittenDraft = recoveredToken
      this.setStatus(`Recovered unsaved draft '${this.name}'. Save to a server or download .conf.`)
    }
    this.draw()
  }

  dismissSavedDraft() {
    const draft = this.savedDraft
    this.savedDraft = null
    const token = draftToken(draft)
    if (token) {
      if (this.clientId && token.writer === this.clientId && token.key === this.lastWrittenDraft?.key) {
        clearDraftMatching(token, this.clientId)
        this.lastWrittenDraft = null
      } else {
        dismissDraft(token)
      }
    }
    if (this.store.dirty || typeof this.raw?.draft === 'string') this.scheduleDraft()
    this.refreshHeader()
  }

  pickSlot(slot, names, area = 'items') {
    const menu = this.store.value
    if (this.painting) {
      if (area === 'items' && menu.pages && slot < slotCount(menu)) this.store.set(['pages'], toggleSlot(menu.pages, slot, geometry(menu).columns))
      return
    }
    if (this.placing) { this.togglePlace(slot, area); return }
    if (!this.commitActiveField()) return
    const name = names[0] ?? null
    const rawItem = name === EMPTY ? EMPTY : isPaged(name) ? TEMPLATE : name
    const item = rawItem && !isPaged(rawItem) && rawItem !== EMPTY && !ownPlain(this.store.value?.items, rawItem)
      ? this.picked.item
      : rawItem
    this.picked = { slot, item, area }
    this.notifyPresenceSoon()
    this.draw()
  }

  togglePlace(slot, area) {
    const { item: id } = this.picked
    const menu = this.store.value
    const target = id && !isPaged(id) ? ownPlain(menu.items, id) : null
    if (!target) return
    if (area === 'items' && slot >= slotCount(menu)) return
    const here = claimsOf(target, area).includes(slot)
    this.store.change((draft) => (here ? removeClaim(draft, id, area, slot) : addClaim(draft, id, area, slot)))
    this.draw()
  }

  place(on) {
    if (this.editor.popover && !this.commitActiveField()) return
    this.placing = on && Boolean(this.picked.item) && !isPaged(this.picked.item)
    this.painting = false
    this.editor.popover = null
    this.draw()
  }

  drop(source, target, copy = false) {
    const id = source.name
    if ((this.picked.item !== id || this.editor.popover) && !this.commitActiveField()) return
    const menu = this.store.value
    if (!ownPlain(menu.items, id)) return
    if (target.area === 'items' && target.slot >= slotCount(menu)) return
    this.store.change((draft) => (source.kind === 'slot'
      ? moveClaim(draft, id, { area: source.area, slot: source.slot }, target, copy)
      : addClaim(draft, id, target.area, target.slot)))
    this.picked = { slot: target.slot, item: id, area: target.area }
    this.inventory.slot = target.slot
    this.inventory.area = target.area
    this.draw()
  }

  catalogFields(type = this.store.value.pages?.catalog?.type) {
    return { ...(this.schema.data.catalogs?.[type] ?? {}), ...(this.serverInfo?.catalogs?.[type]?.values ?? {}) }
  }

  catalogSettings(type = this.store.value.pages?.catalog?.type) {
    return this.serverInfo?.catalogs?.[type]?.settings ?? {}
  }

  catalogValues() { return [...Object.keys(this.catalogFields()), 'index'] }

  catalogTypes() {
    return [...new Set([...this.schema.variants('Catalog'), ...Object.keys(this.serverInfo?.catalogs ?? {})])].sort()
  }

  shownMenu() { return previewMenu(this.store.value, this.catalogFields(), { page: this.page, empty: this.picked.item === EMPTY, elements: this.liveElements() }) }

  liveElements() {
    const live = this.live
    return live && live.key === this.liveKey() && live.elements?.length ? live.elements : null
  }

  liveKey() {
    const pages = this.store.value.pages
    return pages?.catalog?.type ? JSON.stringify([pages.catalog, pages.sort ?? null, Boolean(pages.descending)]) : null
  }

  previewPages() { return previewPages(Math.max(1, listedSlots(this.store.value.pages).length), this.liveElements()) }

  turnPage(delta) {
    this.page = Math.min(Math.max(1, this.page + delta), this.previewPages())
    this.editor.drawStage()
  }

  fetchElements() { runFetchElements(this) }

  paint(on) {
    if (this.editor.popover && !this.commitActiveField()) return
    this.painting = on
    if (on) this.placing = false
    this.editor.popover = null
    this.draw()
  }

  pickItem(id) {
    if (!this.commitActiveField()) return
    const menu = this.store.value
    if (id && !isPaged(id) && !ownPlain(menu?.items, id)) return
    let slots
    let area = 'items'
    if (isPaged(id)) slots = listedSlots(menu.pages).slice(0, 1)
    else {
      const places = placesOf(menu, id)
      slots = [...new Set([...places.items, ...places.matrix])].sort((a, b) => a - b)
      if (slots.length === 0) { slots = [...places.inventory].sort((a, b) => a - b); area = 'inventory' }
    }
    this.picked = { slot: slots[0] ?? null, item: id, area }
    this.placing = false
    this.inventory.slot = this.picked.slot
    this.inventory.area = area
    this.editor.drawerOpen = false
    if (typeof window !== 'undefined' && window.innerWidth <= 820) this.editor.mobilePane = 'props'
    this.notifyPresenceSoon()
    this.draw()
  }

  resolveSoon() {
    clearTimeout(this.resolving)
    this.resolving = setTimeout(() => this.resolveItems(true), 500)
  }

  resolveItems(quiet = false) { return runResolveItems(this, quiet) }

  setStatus(text, bad = false) {
    this.status = text
    this.statusBad = bad
    this.refreshHeader()
  }

  build() { buildShell(this) }
  refreshHeader() { runRefreshHeader(this) }
  refreshPeers() { runRefreshPeers(this) }
  refreshBanners() { runRefreshBanners(this) }

  isFieldDirty(node) { return isFieldDirty(this.view, node, FIELD_OPTS) }
  findInvalidFields() { return findInvalidFields(this.view) }
  findDirtyOrInvalidFields() { return findDirtyFields(this.view, FIELD_OPTS) }
  commitActiveField() { return commitActiveFields(this.view, FIELD_OPTS) }

  captureEditState() {
    const dirtyFields = this.findDirtyOrInvalidFields()
      .map((n) => `${n.getAttribute?.('data-field-key') ?? '__active__'}=${safeText(n.value ?? '')}`)
      .sort()
      .join('\0')
    return {
      name: this.name,
      docGeneration: this.store.docGeneration,
      editRevision: this.store.editRevision,
      rawDraft: this.raw?.draft ?? null,
      dirtyFields,
    }
  }

  hasEditStateChanged(start) {
    if (!start) return false
    const cur = this.captureEditState()
    return cur.name !== start.name
      || cur.docGeneration !== start.docGeneration
      || cur.editRevision !== start.editRevision
      || cur.rawDraft !== start.rawDraft
      || cur.dirtyFields !== start.dirtyFields
  }

  async confirmDiscardIfChanged(start, message, confirmText = 'Discard & Open') {
    if (!this.hasEditStateChanged(start) || !this.hasUnsaved()) return true
    return confirmModal({ title: 'Discard Unsaved Changes?', message, confirmText, danger: true })
  }

  hasUnsaved() {
    return Boolean(this.store.dirty || this.raw?.pending || this.findDirtyOrInvalidFields().length > 0)
  }

  async runHistory(direction) {
    if (!this.commitActiveField()) return
    const available = direction === 'undo' ? this.store.undoStack.length > 0 : this.store.redoStack.length > 0
    if (!available) return
    if (this.raw?.pending) {
      const ok = await confirmModal({
        title: 'Discard Unapplied Raw Text?',
        message: `You have unapplied edits in the Raw tab. Discard them to ${direction}?`,
        confirmText: `Discard & ${direction === 'undo' ? 'Undo' : 'Redo'}`,
        danger: true,
      })
      if (!ok) return
      this.raw.discard()
    }
    if (direction === 'undo') this.store.undo()
    else this.store.redo()
  }

  prepareCurrentDocument() {
    if (!this.commitActiveField()) {
      this.setStatus('Fix invalid field values before continuing.', true)
      return false
    }
    if (this.raw?.pending && !this.applyRaw()) {
      if (this.tab !== 'Raw') {
        this.tab = 'Raw'
        this.draw()
      }
      this.setStatus('Fix syntax errors in the Raw tab first.', true)
      return false
    }
    return true
  }

  async confirmLeaveRaw() {
    if (this.tab !== 'Raw' || !this.raw.pending) return true
    const choice = await choiceModal({
      title: 'Unapplied Raw Text Changes',
      message: 'The raw text has changes that were not applied. What would you like to do before leaving?',
      choices: [
        { label: 'Stay', value: 'cancel' },
        { label: 'Discard & Switch', value: 'discard', variant: 'danger' },
        { label: 'Apply & Switch', value: 'apply', variant: 'primary', autofocus: true },
      ],
      cancelValue: 'cancel',
    })
    if (choice === 'apply') return Boolean(this.applyRaw())
    if (choice === 'discard') { this.raw.discard(); this.scheduleDraft(); return true }
    return false
  }

  async goTo(tab) {
    if (tab === this.tab) return
    if (!this.commitActiveField()) {
      this.setStatus('Fix invalid field values before switching tabs.', true)
      return
    }
    if (!(await this.confirmLeaveRaw())) return
    this.inventory.hideTip()
    this.raw.note = null
    this.tab = tab
    this.draw()
  }

  applyRaw() {
    this.raw.applying = true
    try { return this.raw.apply() } finally { this.raw.applying = false; this.draw() }
  }

  draw() {
    if (!this.store.value.pages) this.painting = false
    if (this.placing && !ownPlain(this.store.value.items, this.picked.item)) this.placing = false
    for (const button of this.tabs.querySelectorAll('button[data-tab]')) {
      const isCurrent = button.dataset.tab === this.tab
      button.classList.toggle('active', isCurrent)
      button.setAttribute('aria-selected', String(isCurrent))
    }
    const kept = this.scrolls()
    const rawArea = this.raw._editor?.textarea
    const rawFocused = Boolean(this.tab === 'Raw' && rawArea && document.activeElement === rawArea)
    const rawSel = rawFocused ? { start: rawArea.selectionStart, end: rawArea.selectionEnd } : null
    const activeEl = typeof document !== 'undefined' ? document.activeElement : null
    const drawIdentity = { name: this.name, docGen: this.store.docGeneration, tab: this.tab }
    const drawSurface = `${this.name ?? ''}|${this.store.docGeneration}|${this.tab}`
    const savedFields = !rawFocused && drawSurface === this._lastDrawnSurface
      ? captureFields(this.view, activeEl, FIELD_OPTS)
      : []
    const content = { Editor: () => this.editorTab(), Raw: () => this.raw.view(), Pack: () => this.pack.view() }[this.tab]()
    this.view.classList.toggle('fixed', this.tab === 'Editor' && Object.keys(this.store.value).length > 0)
    fill(this.view, content)
    this._lastDrawnSurface = `${this.name ?? ''}|${this.store.docGeneration}|${this.tab}`
    this.restoreScrolls(kept)
    if (rawFocused && this.raw._editor?.textarea) {
      const nextArea = this.raw._editor.textarea
      nextArea.focus({ preventScroll: true })
      if (rawSel) {
        try { nextArea.setSelectionRange(rawSel.start, rawSel.end) } catch { /* ignore */ }
      }
    } else if (savedFields.length > 0 && drawIdentity.name === this.name && drawIdentity.docGen === this.store.docGeneration && drawIdentity.tab === this.tab) {
      restoreFields(this.view, savedFields, FIELD_OPTS)
    }
    if (this.tab === 'Editor') this.editor.attached()
    this.drawProblems()
    this.refreshHeader()
  }

  static SCROLLERS = ['.sidebar.props', '.sidebar.items .item-rows', '.popover', '.code-editor-input']

  scrolls() {
    return App.SCROLLERS.map((selector) => {
      const el = this.view.querySelector(selector)
      return el ? { top: el.scrollTop, left: el.scrollLeft } : { top: 0, left: 0 }
    })
  }

  restoreScrolls(positions) {
    const place = `${this.tab}|${this.picked.item}|${this.editor.popover}`
    if (place === this.drawnPlace) {
      App.SCROLLERS.forEach((selector, i) => {
        const element = this.view.querySelector(selector)
        const pos = positions[i]
        if (element && pos) {
          if (pos.top) element.scrollTop = pos.top
          if (pos.left) element.scrollLeft = pos.left
          if (selector === '.code-editor-input') this.raw._editor?.syncScroll()
        }
      })
    }
    this.drawnPlace = place
  }

  editorTab() {
    return Object.keys(this.store.value).length === 0 ? this.welcome() : this.editor.view()
  }

  welcome() {
    return h('div', { class: 'welcome' },
      h('h1', null, 'Edit XaliMenu menus'),
      h('p', null, 'Run ', h('code', null, '/xmenu edit'), ' in the game and open the link it prints, or open a menu file from ', h('code', null, 'plugins/XaliMenu/menus/'), '.'),
      h('div', { class: 'row-buttons' },
        h('button', { class: 'primary', onclick: () => this.pickFile() }, 'Open a menu file'),
        h('button', { onclick: () => this.promptLink() }, 'Paste an editor link'),
        h('button', { onclick: () => {
          if (this.server && !this.serverInfo?.readOnly) { this.createMenu(); return }
          this._connectAttempt = (this._connectAttempt ?? 0) + 1
          this.name = 'new'
          this._resetMenuViewState()
          this._draftOrigin = 'new'
          this._draftOriginReason = 'created as a new menu without loading it from the server'
          this.raw?.discard()
          this.store.load({ title: 'New menu', size: 27, items: {} }, { dirty: Boolean(this.server) })
          if (this.status === 'Connecting to server…' && !this.statusBad) this.setStatus('')
          this.draw()
        } }, 'Start a new menu')),
      h('p', { class: 'muted' }, 'The file stays in your browser; nothing is uploaded unless you save to a server.'))
  }

  allProblems() {
    const value = this.store.value
    const known = this.known ?? null
    const serverProblems = this.serverProblems ?? []
    const cached = this._problemsCache
    if (cached && cached.value === value && cached.known === known && cached.serverProblems === serverProblems) {
      return cached.result
    }
    const own = check(this.schema, value, known, { normalized: true }).map((p) => ({
      path: p.path,
      where: p.path.join('.'),
      message: p.message,
      ...(p.blocking ? { blocking: true } : {}),
      ...(p.code ? { code: p.code } : {}),
    }))
    const server = serverProblems.map((m) => ({ path: null, where: 'server', message: m }))
    const result = [...own, ...server]
    this._problemsCache = { value, known, serverProblems, result }
    return result
  }

  async showProblem(problem) {
    if (!this.commitActiveField()) return
    if (!(await this.confirmLeaveRaw())) return
    const [first, second] = problem.path ?? []
    this.showProblems = false
    this.tab = 'Editor'
    if (first === 'items' && second && ownPlain(this.store.value.items, second)) this.pickItem(second)
    else if (first === 'pages' && second === 'item') this.pickItem(TEMPLATE)
    else if (first === 'pages' && second === 'empty' && ownPlain(this.store.value.pages, 'empty')) this.pickItem(EMPTY)
    else {
      this.editor.popover = this.editor.groupOf(first)
      this.draw()
    }
  }

  drawProblems() {
    const problems = Object.keys(this.store.value).length ? this.allProblems() : []
    this.problemsButton.textContent = problems.length ? `⚠ ${problems.length} problem${problems.length === 1 ? '' : 's'}` : '✓ No problems'
    this.problemsButton.className = `problems-button ${problems.length ? 'has' : ''}`
    this.problemsPanel.hidden = !this.showProblems || problems.length === 0
    fill(this.problemsPanel,
      h('ul', null, problems.slice(0, 200).map((p) => h('li', null,
        h('button', { class: 'problem', onclick: () => this.showProblem(p) }, h('code', null, p.where), ' ', p.message)))))
  }

  pickFile() { runPickFile(this) }
  download() { downloadMenu(this) }
  createMenu() { return runCreateMenu(this) }
  promptLink() { return runPromptLink(this) }
  copyShareLink() { return runCopyShareLink(this) }

  _validateForSave() {
    if (!isValidMenuId(this.name)) {
      this.setStatus(`Cannot save '${this.name}': not a valid menu name.`, true)
      return false
    }
    const blocking = this.schema ? this.allProblems().filter((p) => p.blocking) : []
    if (blocking.length > 0) {
      this.showProblems = true
      this.setStatus(`Cannot save '${this.name}': ${blocking.length} blocking problem${blocking.length === 1 ? '' : 's'} (${blocking[0].message}).`, true)
      if (this.problemsButton && this.problemsPanel) this.drawProblems()
      return false
    }
    return true
  }

  async _confirmOverwriteAndSave(pending) {
    const active = this._confirmingSave
    if (active && this.isSameConnection(active.server, active.gen) && active.name === pending.name && active.docGen === pending.docGen) {
      return false
    }
    const token = { server: pending.server, gen: pending.gen, name: pending.name, docGen: pending.docGen }
    this._confirmingSave = token
    const sameDoc = () => this.isSameConnection(pending.server, pending.gen)
      && this.name === pending.name
      && this.store.docGeneration === pending.docGen
    let ok = false
    try {
      let existsState = this.menuNames.includes(pending.name) ? 'exists' : 'unknown'
      if (existsState !== 'exists' && typeof pending.server.info === 'function') {
        try {
          const info = await pending.server.info()
          if (!sameDoc()) return false
          if (Array.isArray(info?.menus)) {
            this.menuNames = info.menus
            this.refreshHeader?.()
            existsState = info.menus.includes(pending.name) ? 'exists' : 'absent'
          }
        } catch {
          if (!sameDoc()) return false
          existsState = 'unknown'
        }
      }
      if (!sameDoc()) return false
      const origin = pending.reason ?? 'transferred from another server'
      const title = existsState === 'exists'
        ? `Overwrite '${pending.name}'?`
        : `Save '${pending.name}' to this server?`
      const message = existsState === 'exists'
        ? `This menu was ${origin} and '${pending.name}' already exists on this server. Overwrite it?`
        : existsState === 'absent'
          ? `This menu was ${origin}. '${pending.name}' was not in the server's latest menu list, so saving will create it—or overwrite it if another admin creates it concurrently. Continue?`
          : `This menu was ${origin}, and the editor could not verify whether '${pending.name}' already exists on this server. Saving will overwrite it if it does. Continue?`
      ok = await confirmModal({
        title,
        message,
        confirmText: existsState === 'exists' ? 'Overwrite' : 'Save',
        danger: true,
      })
    } finally {
      if (this._confirmingSave === token) this._confirmingSave = null
    }
    if (!ok || !sameDoc()) return false
    if (!this.prepareCurrentDocument() || !this._validateForSave()) return false
    return this._enqueueSave()
  }

  save() {
    if (this.serverInfo?.readOnly) { this.setStatus('This link is read-only: download the menu instead.', true); return Promise.resolve(false) }
    if (!this.server) return Promise.resolve(false)
    if (!this.prepareCurrentDocument() || !this._validateForSave()) return Promise.resolve(false)
    const pending = this._needsOverwriteConfirm
    const matchesPending = Boolean(pending && this.isSameConnection(pending.server, pending.gen) && pending.name === this.name)
    const originMismatch = Boolean(this._draftOrigin && this._draftOrigin !== sourceFingerprint(this.server))
    if (matchesPending || originMismatch) {
      const guard = matchesPending
        ? { ...pending, docGen: this.store.docGeneration }
        : { server: this.server, gen: this._connectGen ?? 0, name: this.name, reason: this._draftOriginReason ?? 'transferred from another server', docGen: this.store.docGeneration }
      return this._confirmOverwriteAndSave(guard)
    }
    return this._enqueueSave()
  }

  _enqueueSave() {
    const targetServer = this.server
    const targetName = this.name
    const docGen = this.store.docGeneration
    const submittedValue = structuredClone(this.store.value)
    const submittedSnapshot = JSON.stringify(submittedValue)
    const isSameTarget = () => this.server === targetServer && this.name === targetName && this.store.docGeneration === docGen
    this._saveQueue ??= createMenuSaveQueue()
    return this._saveQueue.enqueue(isSameTarget, async () => {
      try {
        const problems = await targetServer.save(targetName, submittedValue)
        if (this.server === targetServer && !targetServer.held && !this.menuNames.includes(targetName)) {
          this.menuNames = [...this.menuNames, targetName].sort()
        }
        if (!isSameTarget()) {
          if (this.server === targetServer) this.refreshHeader()
          return false
        }
        if (!targetServer.held) {
          this._needsOverwriteConfirm = null
          this._draftOrigin = null
          this._draftOriginReason = null
        }
        this.serverProblems = problems
        this.commitActiveField()
        this.store.markSaved(submittedSnapshot)
        if (!this.store.dirty && !this.raw?.pending) this.clearOwnedDraft()
        else this.flushDraft()
        this.serverOffline = false
        this.offlineTimedOut = false
        this.offlineMessage = ''
        const heldId = targetServer.heldId ? ` #${targetServer.heldId}` : ''
        const heldReason = targetServer.heldReason && targetServer.heldReason !== 'shared link' ? ` (${targetServer.heldReason})` : ''
        const note = targetServer.held
          ? `Held ${targetName} as pending edit${heldId}${heldReason}. Approve in game with /xmenu edits apply${heldId || ' <id>'}.`
          : targetServer.reloaded
            ? `Saved and reloaded ${targetName}.`
            : `Saved ${targetName}. Run /xmenu reload ${targetName} (or /xmenu reload) to apply.`
        this.setStatus(this.serverProblems.length ? note.replace(/\.$/, ', with problems.') : note)
        return true
      } catch (error) {
        if (!isSameTarget()) return false
        if (error.offline) this.markOffline(error.message, { timeout: Boolean(error.timeout) })
        this.setStatus(error.message, true)
        return false
      } finally {
        if (isSameTarget()) this.draw()
      }
    })
  }

  keys(event) {
    if (event.defaultPrevented || isModalOpen()) return
    if (event.key === 'Escape' && (this.editor.popover || this.showProblems || this.painting || this.placing || this.fileMenuOpen || this.editor.drawerOpen)) {
      if (this.editor.popover && !this.commitActiveField()) return
      this.editor.popover = null
      this.editor.drawerOpen = false
      this.showProblems = false
      this.fileMenuOpen = false
      this.painting = false
      this.placing = false
      this.draw()
      return
    }
    if (!(event.ctrlKey || event.metaKey)) return
    const key = event.key.toLowerCase()
    const tag = event.target?.tagName
    const inText = tag === 'TEXTAREA' || tag === 'INPUT' || Boolean(event.target?.isContentEditable)
    if (key === 's') {
      event.preventDefault()
      this.server ? this.save() : this.download()
    } else if (inText) return
    else if (key === 'z' && !event.shiftKey) { event.preventDefault(); this.runHistory('undo') }
    else if (key === 'y' || (key === 'z' && event.shiftKey)) { event.preventDefault(); this.runHistory('redo') }
  }
}

export async function boot() {
  const prefs = createPrefsStore()
  installHexColorPicker()
  const root = document.getElementById('app')
  const schema = await Schema.load()
  const app = new App(root, schema, prefs)
  window.editor = app
  await app.start()
  if (prefs.needsConsent) {
    openCookieConsentModal(prefs, { onNotice: (msg) => app.setStatus(msg) })
  }
}
