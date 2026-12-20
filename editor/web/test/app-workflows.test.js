import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { App } from '../src/app.js'
import { acknowledgePackInfo, reloadServerPack, retryConnection } from '../src/connection.js'
import { downloadMenu } from '../src/documents.js'
import { isValidMenuId, readDraft, draftKeyFor, sourceFingerprint, writeDraft } from '../src/drafts.js'
import { GlyphBar } from '../src/glyphbar.js'
import { foodEditor, toolEditor } from '../src/itemeditors.js'
import { potionEffects } from '../src/listeditors.js'
import { normalize } from '../src/normalize.js'
import { PackPanel } from '../src/panel.js'
import { syncPresence } from '../src/presence.js'
import { RelayServer } from '../src/relay.js'
import { services, configure } from '../src/services.js'
import { settings as iconSettings } from '../src/shared/icons.js'
import { Pack } from '../src/shared/pack.js'
import { Form, parseSettingInput, tryParseSettingInput } from '../src/form.js'
import { pagesView } from '../src/pagesPanel.js'
import { RawTab } from '../src/rawTab.js'
import { createMenuSaveQueue } from '../src/saveQueue.js'
import { Schema } from '../src/schema.js'
import { openModal } from '../src/shared/modal.js'
import { createRelayTransport } from '../src/shared/net.js'
import { dataLink, decodeData, fromHash, readFile, Server } from '../src/source.js'
import { Store } from '../src/store.js'

const writerKeys = (storage, writer) => {
  const prefix = `${draftKeyFor(writer)}:`
  return [...storage.keys()].filter((k) => k.startsWith(prefix))
}
const hasWriterDraft = (storage, writer) => writerKeys(storage, writer).length > 0
const readWriterDraft = (storage, writer) => {
  const keys = writerKeys(storage, writer)
  return keys.length ? JSON.parse(storage.get(keys.at(-1))) : null
}

const SCHEMA = new Schema(JSON.parse(readFileSync(new URL('../schema.json', import.meta.url), 'utf8')))

function withMenuEnv({ initialDraft = null, blockSession = false, fetchHandler = null } = {}, fn) {
  const storage = new Map()
  if (initialDraft !== null) storage.set('xm-editor-draft', typeof initialDraft === 'string' ? initialDraft : JSON.stringify(initialDraft))
  const session = new Map()
  const winListeners = new Map()
  const docListeners = new Map()

  class El {
    constructor(tag) {
      this.tagName = tag.toUpperCase()
      this.children = []
      this.attrs = new Map()
      this.listeners = new Map()
      this.style = {}
      this.dataset = {}
      this.value = ''
      this.defaultValue = ''
      this.id = ''
      this.type = ''
      this.hidden = false
      this.disabled = false
      this.readOnly = false
      this.inert = false
      this.scrollTop = 0
      this.scrollLeft = 0
      this.textContent = ''
      this.title = ''
      this.parentNode = null
      this._classes = new Set()
      this.classList = {
        add: (...cs) => cs.forEach((c) => this._classes.add(c)),
        remove: (...cs) => cs.forEach((c) => this._classes.delete(c)),
        toggle: (c, f) => (f === undefined ? (this._classes.has(c) ? (this._classes.delete(c), false) : (this._classes.add(c), true)) : (f ? this._classes.add(c) : this._classes.delete(c), Boolean(f))),
        contains: (c) => this._classes.has(c),
      }
    }
    get childNodes() { return this.children }
    get firstElementChild() { return this.children.find((c) => c instanceof El) ?? null }
    get isConnected() { let p = this; while (p) { if (p === body) return true; p = p.parentNode } return false }
    set className(v) { this._classes = new Set(String(v ?? '').split(/\s+/).filter(Boolean)) }
    get className() { return [...this._classes].join(' ') }
    setAttribute(k, v) {
      this.attrs.set(k, String(v))
      if (k === 'id') this.id = String(v)
      if (k === 'class') this.className = v
      if (k.startsWith('data-')) this.dataset[k.slice(5).replace(/-([a-z])/g, (_, c) => c.toUpperCase())] = String(v)
    }
    getAttribute(k) { return this.attrs.get(k) ?? null }
    removeAttribute(k) { this.attrs.delete(k) }
    append(...nodes) { for (const n of nodes.flat(Infinity)) { if (n === null || n === undefined || n === false) continue; if (n instanceof El) n.parentNode = this; this.children.push(n) } }
    appendChild(n) { this.append(n); return n }
    replaceChildren(...nodes) { this.children = []; this.append(...nodes) }
    remove() { if (this.parentNode) this.parentNode.children = this.parentNode.children.filter((c) => c !== this); this.parentNode = null }
    addEventListener(t, h) { (this.listeners.get(t) ?? this.listeners.set(t, []).get(t)).push(h) }
    removeEventListener(t, h) { const l = this.listeners.get(t); if (l) this.listeners.set(t, l.filter((x) => x !== h)) }
    dispatchEvent(evt) {
      const e = evt && typeof evt === 'object' ? evt : { type: String(evt) }
      if (!e.target) Object.defineProperty(e, 'target', { value: this, configurable: true })
      for (const h of [...(this.listeners.get(e.type) ?? [])]) h(e)
      return !e.defaultPrevented
    }
    contains(n) { return n === this || this.children.some((c) => c instanceof El && c.contains(n)) }
    closest() { return null }
    focus() { doc.activeElement = this }
    click() { this.dispatchEvent({ type: 'click', target: this, preventDefault() {}, stopPropagation() {} }) }
    getContext() { return null }
    querySelectorAll(sel) {
      const out = []
      const parts = sel.split(',').map((s) => s.trim())
      const match = (el, s) => {
        if (s === 'button[data-tab]') return el.tagName === 'BUTTON' && el.attrs.has('data-tab')
        if (s === 'input.bad') return el.tagName === 'INPUT' && el.classList.contains('bad')
        if (s === 'textarea.bad') return el.tagName === 'TEXTAREA' && el.classList.contains('bad')
        if (s === 'input[aria-invalid="true"]') return el.tagName === 'INPUT' && el.getAttribute('aria-invalid') === 'true'
        if (s === 'textarea[aria-invalid="true"]') return el.tagName === 'TEXTAREA' && el.getAttribute('aria-invalid') === 'true'
        if (s === '[data-dirty-track="true"]') return el.getAttribute('data-dirty-track') === 'true'
        if (s === '[data-field-key]') return el.attrs.has('data-field-key')
        if (s.startsWith('.')) return el.classList.contains(s.slice(1))
        return el.tagName.toLowerCase() === s
      }
      const walk = (n) => {
        for (const c of n.children) {
          if (!(c instanceof El)) continue
          if (parts.some((p) => match(c, p))) out.push(c)
          walk(c)
        }
      }
      walk(this)
      return out
    }
    querySelector(sel) { return this.querySelectorAll(sel)[0] ?? null }
    find(pred) {
      for (const c of this.children) {
        if (!(c instanceof El)) continue
        if (pred(c)) return c
        const hit = c.find(pred)
        if (hit) return hit
      }
      return null
    }
    allText() {
      let s = this.textContent || ''
      for (const c of this.children) s += c instanceof El ? c.allText() : String(c ?? '')
      return s
    }
  }

  const body = new El('body')
  const root = new El('div')
  root.id = 'app'
  body.append(root)
  const doc = {
    body,
    documentElement: new El('html'),
    hidden: false,
    activeElement: null,
    createElement: (t) => new El(t),
    createTextNode: (s) => String(s),
    createDocumentFragment: () => new El('fragment'),
    getElementById: (id) => (id === 'app' ? root : null),
    addEventListener: (t, h) => (docListeners.get(t) ?? docListeners.set(t, []).get(t)).push(h),
    removeEventListener: (t, h) => { const l = docListeners.get(t); if (l) docListeners.set(t, l.filter((x) => x !== h)) },
    dispatch(t, evt = {}) {
      const e = { type: t, defaultPrevented: false, preventDefault() { this.defaultPrevented = true }, stopPropagation() {}, ...evt }
      for (const h of [...(docListeners.get(t) ?? [])]) h(e)
      return e
    },
  }
  const win = {
    location: { hash: '', protocol: 'https:', hostname: 'menu.xali.to', pathname: '/', search: '', href: 'https://menu.xali.to/' },
    innerWidth: 1280,
    innerHeight: 800,
    devicePixelRatio: 1,
    addEventListener: (t, h) => (winListeners.get(t) ?? winListeners.set(t, []).get(t)).push(h),
    removeEventListener: (t, h) => { const l = winListeners.get(t); if (l) winListeners.set(t, l.filter((x) => x !== h)) },
  }
  const saved = new Map()
  const swap = (k, v) => {
    saved.set(k, Object.getOwnPropertyDescriptor(globalThis, k))
    Object.defineProperty(globalThis, k, { configurable: true, writable: true, value: v })
  }
  swap('document', doc)
  swap('window', win)
  swap('location', win.location)
  swap('Node', El)
  swap('localStorage', {
    get length() { return storage.size },
    key: (i) => [...storage.keys()][i] ?? null,
    getItem: (k) => storage.get(k) ?? null,
    setItem: (k, v) => storage.set(k, String(v)),
    removeItem: (k) => storage.delete(k),
  })
  swap('sessionStorage', blockSession
    ? { getItem() { throw new DOMException('blocked', 'SecurityError') }, setItem() { throw new DOMException('blocked', 'SecurityError') } }
    : { getItem: (k) => session.get(k) ?? null, setItem: (k, v) => session.set(k, String(v)), removeItem: (k) => session.delete(k) })
  if (fetchHandler) swap('fetch', fetchHandler)

  const restore = () => {
    doc.dispatch('keydown', { key: 'Escape' })
    for (const [k, desc] of saved) {
      if (desc) Object.defineProperty(globalThis, k, desc)
      else delete globalThis[k]
    }
  }
  try {
    const out = fn({ root, doc, body, storage })
    return out && typeof out.then === 'function' ? out.finally(restore) : (restore(), out)
  } catch (err) {
    restore()
    throw err
  }
}

test('createMenuSaveQueue runs tasks strictly in order and skips invalidated targets', async () => {
  const queue = createMenuSaveQueue()
  const log = []
  let release
  const gate = new Promise((r) => { release = r })
  let validSecond = false
  const p1 = queue.enqueue(() => true, async () => { log.push('1-start'); await gate; log.push('1-end'); return true })
  const p2 = queue.enqueue(() => validSecond, async () => { log.push('2-ran'); return true })
  const p3 = queue.enqueue(() => true, async () => { log.push('3-ran'); return 'ok' })
  assert.equal(queue.pending, 3)
  await new Promise((r) => setTimeout(r, 0))
  assert.deepEqual(log, ['1-start'])
  release()
  assert.deepEqual(await Promise.all([p1, p2, p3]), [true, false, 'ok'])
  assert.equal(queue.pending, 0)
  assert.deepEqual(log, ['1-start', '1-end', '3-ran'])
})

test('isValidMenuId and readDraft accept root/namespaced IDs and reject invalid names', () => {
  assert.equal(isValidMenuId('shop'), true)
  assert.equal(isValidMenuId('xalicrates:history'), true)
  assert.equal(isValidMenuId('XaliCrates/menus:keys'), true)
  for (const bad of ['', '../escape', 'has space', '__proto__', 'constructor', 'a:b:c', 'a/../b:c', 'x'.repeat(65)]) {
    assert.equal(isValidMenuId(bad), false, `expected ${JSON.stringify(bad)} to be rejected`)
  }
  withMenuEnv({ initialDraft: { name: '../bad', menu: { title: 'x' }, writer: 'w', rev: 1 } }, () => {
    assert.equal(readDraft(), null)
  })
  withMenuEnv({ initialDraft: { name: 'shop', menu: { title: 'x' }, writer: 'w', rev: 1 } }, () => {
    assert.equal(readDraft()?.name, 'shop')
  })
})

test('Menu promptLink opens linked server menu, saveToAnotherServer confirms overwrite, and recovery draft/shortcuts/sessionStorage stay safe', async () => {
  const saves = []
  const jsonRes = (body) => ({ ok: true, status: 200, json: async () => body, text: async () => JSON.stringify(body) })
  const fetchHandler = async (url, opts) => {
    if (url.startsWith('https://srv-b.example.com/v1/info')) {
      return jsonRes({ owner: 'adminB', shared: true, menus: ['shop', 'kits'], initialMenu: 'shop' })
    }
    if (url.startsWith('https://srv-b.example.com/v1/menus/kits')) return jsonRes({ menu: { title: 'Kits B', size: 27, items: {} } })
    if (url.startsWith('https://srv-b.example.com/v1/menus/shop') && (!opts?.method || opts.method === 'GET')) return jsonRes({ menu: { title: 'Shop B', size: 27, items: {} } })
    if (url.startsWith('https://srv-b.example.com/v1/menus/shop') && opts?.method === 'PUT') {
      saves.push(JSON.parse(opts.body))
      return jsonRes({ problems: [] })
    }
    return jsonRes({})
  }

  await withMenuEnv({
    blockSession: true,
    initialDraft: { name: 'recovered', menu: { title: 'Recovered', size: 27, items: {} }, writer: 'old', rev: 4 },
    fetchHandler,
  }, async ({ doc, body, storage }) => {
    const initialRaw = storage.get('xm-editor-draft')
    const store = new Store({ title: 'Shop A', size: 27, items: { sword: { material: 'diamond_sword' } } })
    let drawCount = 0
    const app = Object.assign(Object.create(App.prototype), {
      schema: SCHEMA,
      store,
      name: 'shop',
      tab: 'Editor',
      server: new Server('https://srv-a.example.com', 'ta'),
      serverInfo: { owner: 'adminA' },
      menuNames: ['shop'],
      clientId: 'tab-new',
      savedDraft: readDraft(),
      draftRev: 0,
      lastWrittenDraft: null,
      _connectGen: 1,
      _openSeq: 1,
      picked: { slot: null, item: null, area: 'items' },
      editor: { popover: null, groupOf: () => 'general', bedrockDefault: null, refresh() {} },
      inventory: { slot: null, area: 'items' },
      raw: { pending: false, draft: null, discard() { this.draft = null } },
      pack: { clear() {}, discover() {}, expand: (s) => s, pack: null },
      asked: new Set(),
      peers: [],
      peerKey: '',
      bannersWrap: doc.createElement('div'),
      setStatus() {},
      refreshHeader() {},
      draw() { drawCount++ },
      resolveItems() {},
      findCustomItems() {},
      loadKnownItems() {},
      fetchElements() {},
      loadServerRegistries() {},
      startPresence() {},
      stopPresence() {},
      notifyPresenceSoon() {},
    })
    app.server.leavePresence = () => {}

    // M-A: editing with an unresolved recovery draft preserves the legacy slot, keeps the banner visible, and autosaves to this tab's own slot.
    store.set(['title'], 'Shop A edited')
    app._persistDraft()
    assert.equal(storage.get('xm-editor-draft'), initialRaw)
    assert.equal(readWriterDraft(storage, 'tab-new')?.menu.title, 'Shop A edited')
    app.refreshBanners()
    assert.ok(app.bannersWrap.allText().includes('Restore draft'))
    store.markSaved()
    app.clearOwnedDraft()

    // M-B: keys() ignores Ctrl+Z / Ctrl+S while a modal is open.
    const modal = openModal(doc.createElement('div'))
    app.keys({ key: 'z', ctrlKey: true, defaultPrevented: false, preventDefault() { throw new Error('must not fire') } })
    app.keys({ key: 's', ctrlKey: true, defaultPrevented: false, preventDefault() { throw new Error('must not fire') } })
    modal.close()

    // M-C + M2: promptLink() opens server B's requested `kits` menu (not A's `shop`) even when sessionStorage throws.
    const linkP = app.promptLink()
    await Promise.resolve()
    body.find((el) => el.tagName === 'INPUT' && el.classList.contains('modal-input')).value = 'https://menu.xali.to/#server=https://srv-b.example.com&token=tb&menu=kits'
    body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Load').click()
    await new Promise((r) => setTimeout(r, 10))
    const nameInput = body.find((el) => el.tagName === 'INPUT' && el.classList.contains('modal-input'))
    assert.ok(nameInput, 'shared server should prompt for name when sessionStorage throws')
    nameInput.value = 'Guest1'
    body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Continue').click()
    await linkP
    assert.equal(app.name, 'kits')
    assert.equal(app.store.value.title, 'Kits B')

    // M-C: saveToAnotherServer keeps current menu and confirms before overwriting an existing name on the target server.
    app.server = new Server('https://srv-a.example.com', 'ta')
    app.server.leavePresence = () => {}
    app.name = 'shop'
    app.store.load({ title: 'Shop A', size: 27, items: {} })
    await app.loadHash({ server: 'https://srv-b.example.com', token: 'tb' }, { keepMenu: true })
    assert.equal(app.name, 'shop')
    const saveCancelP = app.save()
    await Promise.resolve()
    const overwriteBtn = body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Overwrite')
    assert.ok(overwriteBtn, 'saving transferred menu over existing name must ask for confirmation')
    body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Cancel').click()
    assert.equal(await saveCancelP, false)
    assert.equal(saves.length, 0)

    const saveOkP = app.save()
    await Promise.resolve()
    body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Overwrite').click()
    assert.equal(await saveOkP, true)
    assert.equal(saves.length, 1)

    // L1: Store.rename aligns with Object.hasOwn so renaming to 'toString' succeeds, while showProblem/jumpToPeer ignore inherited 'constructor'.
    const mapStore = new Store({ items: { a: { enchants: { sharpness: 1 } } } })
    mapStore.rename(['items', 'a', 'enchants'], 'sharpness', 'toString')
    assert.equal(Object.hasOwn(mapStore.value.items.a.enchants, 'toString'), true)
    const form = new Form(SCHEMA, mapStore)
    assert.ok(form.map({ kind: 'int' }, ['items', 'a', 'enchants'], mapStore.value.items.a.enchants))

    const drawsBefore = drawCount
    app.tab = 'Raw'
    await app.showProblem({ path: ['items', 'constructor'], message: 'bad' })
    assert.equal(app.tab, 'Editor')
    assert.equal(drawCount, drawsBefore + 1, 'showProblem must redraw when inherited item key is skipped')

    await app.jumpToPeer({ self: false, item: 'constructor', slot: 5, area: 'items' })
    assert.equal(app.picked.slot, 5, 'jumpToPeer must fall through to slot when item is an inherited prototype key')

    // L2: _resetMenuViewState bumps _openSeq; createMenu aborts on connection change and opens existing menu without double confirm.
    const seqBefore = app._openSeq
    app._resetMenuViewState()
    assert.equal(app._openSeq, seqBefore + 1)

    const openCalls = []
    app.open = async (name, opts) => { openCalls.push({ name, opts }); return true }
    app.store.dirty = true
    app.menuNames = ['existing']
    const createP = app.createMenu()
    await Promise.resolve()
    body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Discard').click()
    await Promise.resolve()
    body.find((el) => el.tagName === 'INPUT' && el.classList.contains('modal-input')).value = 'existing'
    body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Create').click()
    await createP
    assert.deepEqual(openCalls, [{ name: 'existing', opts: { confirmed: true } }])

    const createStaleP = app.createMenu()
    await Promise.resolve()
    body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Discard').click()
    await Promise.resolve()
    app._connectGen++
    body.find((el) => el.tagName === 'INPUT' && el.classList.contains('modal-input')).value = 'brand-new'
    body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Create').click()
    await createStaleP
    assert.notEqual(app.name, 'brand-new', 'createMenu must abort if connection changed while prompt was open')
  })
})

test('Menu restoreSavedDraft with rawDraft switches to Raw, flushes raw text on save/download, and preserves draft if raw stays pending', async () => {
  const saves = []
  const downloaded = []
  const prevCreate = URL.createObjectURL
  const prevRevoke = URL.revokeObjectURL
  const prevSetTimeout = globalThis.setTimeout
  URL.createObjectURL = (blob) => { downloaded.push(blob); return 'blob:test' }
  URL.revokeObjectURL = () => {}
  globalThis.setTimeout = (cb, ms, ...args) => {
    const id = prevSetTimeout(cb, ms, ...args)
    id?.unref?.()
    return id
  }
  const jsonRes = (body) => ({ ok: true, status: 200, json: async () => body, text: async () => JSON.stringify(body) })
  try {
    await withMenuEnv({
      initialDraft: {
        name: 'shop',
        menu: { title: 'OLD', size: 27, items: {} },
        rawDraft: 'title = "NEW RAW"\nsize = 27\nitems = {}\n',
        writer: 'prev-tab',
        rev: 3,
        source: 'direct:https://srv-a.example.com',
      },
      fetchHandler: async (url, opts) => {
        if (url.endsWith('/v1/menus/shop') && opts?.method === 'PUT') {
          saves.push(JSON.parse(opts.body))
          return jsonRes({ problems: [] })
        }
        return jsonRes({})
      },
    }, async ({ doc, storage }) => {
      const store = new Store({ title: 'OLD', size: 27, items: {} })
      const app = Object.assign(Object.create(App.prototype), {
        schema: SCHEMA,
        store,
        name: 'shop',
        tab: 'Editor',
        server: new Server('https://srv-a.example.com', 'ta'),
        serverInfo: { owner: 'adminA' },
        menuNames: ['shop'],
        clientId: 'tab-2',
        savedDraft: readDraft(),
        draftRev: 0,
        lastWrittenDraft: null,
        _connectGen: 1,
        _openSeq: 1,
        picked: { slot: null, item: null, area: 'items' },
        editor: { popover: null, groupOf: () => 'general', bedrockDefault: null, refresh() {} },
        inventory: { slot: null, area: 'items' },
        view: doc.createElement('div'),
        bannersWrap: doc.createElement('div'),
        setStatus() {},
        refreshHeader() {},
        draw() {},
      })
      app.raw = new RawTab(app)
      app.server.leavePresence = () => {}

      await app.restoreSavedDraft()
      assert.equal(app.tab, 'Raw', 'restoring a draft with rawDraft must switch to Raw tab')
      assert.equal(app.raw.pending, true)

      // Even if tab is switched away without clearing raw.draft, invalid raw text fails closed and returns to Raw.
      app.raw.draft = 'title = "BROKEN'
      app.tab = 'Editor'
      assert.equal(app.prepareCurrentDocument(), false)
      assert.equal(app.tab, 'Raw')
      assert.equal(app.raw.pending, true)

      // Valid raw text is flushed on save() even if tab is programmatically set to Editor.
      app.raw.draft = 'title = "NEW RAW"\nsize = 27\nitems = {}\n'
      app.tab = 'Editor'
      assert.equal(await app.save(), true)
      assert.equal(saves.length, 1)
      assert.equal(saves[0].menu.title, 'NEW RAW')
      assert.equal(app.raw.pending, false)
      assert.equal(hasWriterDraft(storage, 'tab-2'), false)
      assert.equal(readDraft(), null)

      // downloadMenu() does not erase the owned draft while raw.pending remains true, and clears it once applied.
      storage.set('xm-editor-draft', JSON.stringify({ name: 'shop', menu: { title: 'OLD' }, writer: 'tab-2', rev: 9 }))
      app.lastWrittenDraft = { writer: 'tab-2', rev: 9 }
      app.store.dirty = false
      app.raw.draft = 'title = "DL RAW"\nsize = 27\nitems = {}\n'
      const origPrepare = app.prepareCurrentDocument.bind(app)
      app.prepareCurrentDocument = () => true
      downloadMenu(app)
      assert.equal(storage.has('xm-editor-draft'), true, 'downloadMenu must keep owned draft while raw.pending is true')
      app.prepareCurrentDocument = origPrepare
      downloadMenu(app)
      assert.equal(app.raw.pending, false)
      assert.equal(storage.has('xm-editor-draft'), false)
      const lastText = await downloaded.at(-1).text()
      assert.match(lastText, /DL RAW/)
    })
  } finally {
    URL.createObjectURL = prevCreate
    URL.revokeObjectURL = prevRevoke
    globalThis.setTimeout = prevSetTimeout
  }
})

test('Menu cleans owned draft after undo/no-op raw apply/discard, updates header when raw pending flips, and Form.map skips unsafe registry keys', async () => {
  const scheduled = []
  let nextTimerId = 1
  const prevSetTimeout = globalThis.setTimeout
  const prevClearTimeout = globalThis.clearTimeout
  globalThis.setTimeout = (cb, ms) => {
    const entry = { id: nextTimerId++, cb, ms, cleared: false }
    scheduled.push(entry)
    return entry
  }
  globalThis.clearTimeout = (entry) => { if (entry && typeof entry === 'object') entry.cleared = true }
  const flushTimers = (minMs = 0) => {
    while (true) {
      const idx = scheduled.findIndex((t) => !t.cleared && t.ms >= minMs)
      if (idx === -1) break
      const [entry] = scheduled.splice(idx, 1)
      entry.cb()
    }
  }
  try {
    await withMenuEnv({}, async ({ body, doc, storage }) => {
      const store = new Store({ title: 'Clean', size: 27, items: {} })
      let headerRefreshes = 0
      const statusHistory = []
      const app = Object.assign(Object.create(App.prototype), {
        schema: SCHEMA,
        store,
        name: 'shop',
        tab: 'Raw',
        server: null,
        serverInfo: null,
        menuNames: [],
        clientId: 'tab-3',
        savedDraft: null,
        draftRev: 0,
        lastWrittenDraft: null,
        draftTimer: null,
        picked: { slot: null, item: null, area: 'items' },
        editor: { popover: null, refresh() {} },
        inventory: { slot: null, area: 'items' },
        view: doc.createElement('div'),
        bannersWrap: doc.createElement('div'),
        setStatus() {},
        refreshHeader() { headerRefreshes++; statusHistory.push(app.hasUnsaved()) },
        draw() {},
        resolveItems() {},
        findCustomItems() {},
        fetchElements() {},
        resolveSoon() {},
      })
      app.raw = new RawTab(app)
      store.onChange((quiet, meta) => app._onStoreChange(quiet, meta))

      // Undo back to clean schedules draft cleanup and clears localStorage.
      store.set(['title'], 'Edited')
      flushTimers(500)
      assert.equal(hasWriterDraft(storage, 'tab-3'), true)
      assert.ok(app.lastWrittenDraft)
      store.undo()
      assert.equal(store.dirty, false)
      assert.ok(app.draftTimer, 'undo back to clean must schedule draft cleanup')
      flushTimers(500)
      assert.equal(hasWriterDraft(storage, 'tab-3'), false)
      assert.equal(app.lastWrittenDraft, null)

      // Loading a clean menu while lastWrittenDraft is set also clears localStorage.
      store.set(['title'], 'Edited 2')
      flushTimers(500)
      assert.equal(hasWriterDraft(storage, 'tab-3'), true)
      store.load({ title: 'Fresh', size: 27, items: {} })
      flushTimers(500)
      assert.equal(hasWriterDraft(storage, 'tab-3'), false)

      // Typing in RawTab refreshes header once when pending flips false -> true, not on subsequent keystrokes.
      const rawView = app.raw.view()
      const textarea = rawView.find((el) => el.tagName === 'TEXTAREA')
      headerRefreshes = 0
      statusHistory.length = 0
      textarea.value = 'title = "Fresh" # comment\nsize = 27\nitems = {}\n'
      textarea.dispatchEvent({ type: 'input' })
      assert.equal(app.raw.pending, true)
      assert.equal(headerRefreshes, 1)
      assert.deepEqual(statusHistory, [true])
      textarea.value = 'title = "Fresh" # comment 2\nsize = 27\nitems = {}\n'
      textarea.dispatchEvent({ type: 'input' })
      assert.equal(headerRefreshes, 1)
      flushTimers(400)
      assert.equal(hasWriterDraft(storage, 'tab-3'), true)

      // No-op rawTab.apply() clears pending draft, refreshes header, and schedules draft cleanup.
      assert.equal(app.raw.apply(), true)
      assert.equal(app.raw.pending, false)
      assert.equal(headerRefreshes, 2)
      assert.equal(statusHistory.at(-1), false)
      flushTimers(500)
      assert.equal(hasWriterDraft(storage, 'tab-3'), false)

      // confirmLeaveRaw() 'Discard & Switch' refreshes header and schedules draft cleanup.
      textarea.value = 'title = "Temp"\nsize = 27\nitems = {}\n'
      textarea.dispatchEvent({ type: 'input' })
      flushTimers(400)
      assert.equal(hasWriterDraft(storage, 'tab-3'), true)
      const leaveP = app.confirmLeaveRaw()
      await Promise.resolve()
      body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Discard & Switch').click()
      assert.equal(await leaveP, true)
      assert.equal(app.raw.pending, false)
      assert.equal(statusHistory.at(-1), false)
      flushTimers(500)
      assert.equal(hasWriterDraft(storage, 'tab-3'), false)

      // clearOwnedDraft() cancels any pending draft timer.
      app.scheduleDraft()
      const timer = app.draftTimer
      app.clearOwnedDraft()
      assert.equal(timer.cleared, true)
      assert.equal(app.draftTimer, null)

      // Form.map filters unsafe registry keys from combobox options and + Add (falling back to new1 when only unsafe remain).
      const mapStore = new Store({ items: { a: { enchantments: { existing: 1 } } } })
      const form = new Form(SCHEMA, mapStore, {
        registry: () => [['constructor', 'Bad'], ['__proto__', 'Bad2'], ['sharpness', 'Sharpness']],
      })
      const mapEl = form.map({ kind: 'int' }, ['items', 'a', 'enchantments'], mapStore.value.items.a.enchantments, { key: 'enchantments' })
      const comboInput = mapEl.find((el) => el.tagName === 'INPUT')
      comboInput.dispatchEvent({ type: 'focus' })
      const optionTexts = mapEl.querySelectorAll('[role="option"]').map((el) => el.allText())
      assert.equal(optionTexts.some((t) => /constructor|__proto__/.test(t)), false, `unsafe combobox option: ${optionTexts.join(', ')}`)
      mapEl.find((el) => el.tagName === 'BUTTON' && el.allText() === '+ Add').click()
      assert.equal(Object.hasOwn(mapStore.value.items.a.enchantments, 'constructor'), false)
      assert.equal(Object.hasOwn(mapStore.value.items.a.enchantments, 'sharpness'), true)

      const mapStore2 = new Store({ items: { a: { enchantments: {} } } })
      const form2 = new Form(SCHEMA, mapStore2, { registry: () => [['constructor', 'Bad'], ['prototype', 'Bad2']] })
      const mapEl2 = form2.map({ kind: 'int' }, ['items', 'a', 'enchantments'], mapStore2.value.items.a.enchantments, { key: 'enchantments' })
      mapEl2.find((el) => el.tagName === 'BUTTON' && el.allText() === '+ Add').click()
      assert.deepEqual(Object.keys(mapStore2.value.items.a.enchantments), ['new1'])
    })
  } finally {
    globalThis.setTimeout = prevSetTimeout
    globalThis.clearTimeout = prevClearTimeout
  }
})

test('Store.rename allows renaming out of own unsafe keys without mutating prototype, and dirty loads schedule draft persistence', async () => {
  // L1: rename away from own constructor/__proto__, keep sibling own __proto__ object without mutating [[Prototype]].
  const raw = JSON.parse('{"title":"T","size":9,"items":{"a":{"material":"diamond_sword","slot":0,"enchantments":{"constructor":1,"__proto__":{"polluted":true},"unbreaking":3}}}}')
  const renameStore = new Store(raw)
  renameStore.rename(['items', 'a', 'enchantments'], 'constructor', 'sharpness')
  renameStore.rename(['items', 'a', 'enchantments'], 'unbreaking', 'mending')
  const ench = renameStore.value.items.a.enchantments
  assert.deepEqual(Object.keys(ench), ['sharpness', '__proto__', 'mending'])
  assert.equal(Object.hasOwn(ench, 'constructor'), false)
  assert.equal(Object.hasOwn(ench, '__proto__'), true)
  assert.equal(Object.getPrototypeOf(ench), Object.prototype)
  assert.equal(ench.polluted, undefined)

  // Still allows renaming own __proto__ out, and blocks renaming from inherited/non-own key or to unsafe key.
  renameStore.rename(['items', 'a', 'enchantments'], '__proto__', 'fortune')
  assert.equal(Object.hasOwn(renameStore.value.items.a.enchantments, '__proto__'), false)
  assert.deepEqual(Object.keys(renameStore.value.items.a.enchantments), ['sharpness', 'fortune', 'mending'])
  renameStore.rename(['items', 'a', 'enchantments'], 'constructor', 'nope')
  renameStore.rename(['items', 'a', 'enchantments'], 'sharpness', 'constructor')
  renameStore.rename(['items', 'a', 'enchantments'], 'sharpness', '__proto__')
  assert.deepEqual(Object.keys(renameStore.value.items.a.enchantments), ['sharpness', 'fortune', 'mending'])

  // R18-L2: Store.get skips prototype keys and out-of-bounds/non-index array lookups; Store.remove ignores absent keys/indices and flushes quiet edits without duplicate undo steps.
  const emptyStore = new Store({ list: ['a', 'b'], sound: 'ui.button.click' })
  assert.equal(emptyStore.get(['__proto__']), undefined)
  assert.equal(emptyStore.get(['toString']), undefined)
  assert.equal(emptyStore.get(['list', 'length']), undefined)
  assert.equal(emptyStore.get(['list', 'map']), undefined)
  assert.equal(emptyStore.get(['list', -1]), undefined)
  assert.equal(emptyStore.get(['list', 2]), undefined)
  assert.equal(emptyStore.get(['list', '1']), 'b')
  const origToString = Object.prototype.toString
  emptyStore.remove(['__proto__', 'toString'])
  assert.equal(Object.prototype.toString, origToString)
  const removeEvents = []
  emptyStore.onChange((quiet) => removeEvents.push(quiet))
  emptyStore.remove(['sound'], true)
  emptyStore.remove(['sound'], false)
  assert.deepEqual(removeEvents, [true, false], 'non-quiet remove of already-removed key must flush preceding quiet edit')
  assert.equal(emptyStore.undoStack.length, 1, 'clearing and committing must not push a duplicate no-op undo entry')
  emptyStore.undo()
  assert.equal(emptyStore.value.sound, 'ui.button.click')
  assert.equal(emptyStore.redoStack.length, 1)
  removeEvents.length = 0
  emptyStore.remove(['missing'])
  emptyStore.remove(['list', -1])
  emptyStore.remove(['list', 9])
  emptyStore.remove(['list', 'length'])
  emptyStore.move(['list'], -1, 1)
  emptyStore.move(['list'], 0, 0)
  assert.deepEqual(removeEvents, [])
  assert.equal(emptyStore.undoStack.length, 0)
  assert.equal(emptyStore.redoStack.length, 1)
  assert.deepEqual(emptyStore.value.list, ['a', 'b'])

  // R19-L1: Store.set uses Object.hasOwn on objects and canonical arrayIndex bounds across get/set/remove.
  assert.equal(emptyStore.get(['list', '01']), undefined)
  emptyStore.set(['list', -1], 'x')
  emptyStore.set(['list', 'length'], 0)
  emptyStore.set(['list', 5], 'x')
  emptyStore.set(['list', '01'], 'x')
  emptyStore.set(['list', 5, 'nested'], 'x')
  emptyStore.set(['list', 2], undefined)
  emptyStore.set(['missing'], undefined)
  emptyStore.remove(['list', '01'])
  assert.deepEqual(removeEvents, [])
  assert.equal(emptyStore.undoStack.length, 0)
  assert.equal(emptyStore.redoStack.length, 1)
  assert.deepEqual(emptyStore.value.list, ['a', 'b'])
  assert.equal(Object.hasOwn(emptyStore.value.list, '-1'), false)

  emptyStore.set(['properties', 'toString', 'foo'], 'bar')
  assert.equal(Object.prototype.toString, origToString)
  assert.equal(Object.hasOwn(emptyStore.value.properties, 'toString'), true)
  assert.equal(emptyStore.get(['properties', 'toString', 'foo']), 'bar')
  emptyStore.set(['list', 2], 'c')
  assert.deepEqual(emptyStore.value.list, ['a', 'b', 'c'])
  emptyStore.remove(['list', '1'])
  assert.deepEqual(emptyStore.value.list, ['a', 'c'])

  // L2: dirty store.load, applyLoadedData(connected), createMenu, loadHash(keepMenu), and loadHash(new menu) schedule draft persistence.
  const scheduled = []
  const prevSetTimeout = globalThis.setTimeout
  const prevClearTimeout = globalThis.clearTimeout
  globalThis.setTimeout = (cb, ms) => {
    const entry = { cb, ms, cleared: false }
    scheduled.push(entry)
    return entry
  }
  globalThis.clearTimeout = (entry) => { if (entry && typeof entry === 'object') entry.cleared = true }
  const flushTimers = (minMs = 0) => {
    while (true) {
      const idx = scheduled.findIndex((t) => !t.cleared && t.ms >= minMs)
      if (idx === -1) break
      scheduled.splice(idx, 1)[0].cb()
    }
  }
  const jsonRes = (body) => ({ ok: true, status: 200, json: async () => body, text: async () => JSON.stringify(body) })
  try {
    await withMenuEnv({
      fetchHandler: async (url) => {
        if (url.endsWith('/v1/info')) return jsonRes({ owner: 'adminB', menus: ['existing'], initialMenu: 'existing' })
        return jsonRes({})
      },
    }, async ({ body, doc, storage }) => {
      const store = new Store({ title: 'Clean', size: 27, items: {} })
      const app = Object.assign(Object.create(App.prototype), {
        schema: SCHEMA,
        store,
        name: 'shop',
        tab: 'Editor',
        server: new Server('https://srv-a.example.com', 'ta'),
        serverInfo: { owner: 'adminA' },
        menuNames: ['existing'],
        clientId: 'tab-l2',
        savedDraft: null,
        draftRev: 0,
        lastWrittenDraft: null,
        draftTimer: null,
        _connectGen: 1,
        _openSeq: 1,
        picked: { slot: null, item: null, area: 'items' },
        editor: { popover: null, bedrockDefault: null, refresh() {} },
        inventory: { slot: null, area: 'items' },
        pack: { clear() {}, discover() {}, expand: (s) => s, pack: null },
        asked: new Set(),
        peers: [],
        peerKey: '',
        view: doc.createElement('div'),
        bannersWrap: doc.createElement('div'),
        setStatus() {},
        refreshHeader() {},
        draw() {},
        resolveItems() {},
        findCustomItems() {},
        loadKnownItems() {},
        fetchElements() {},
        loadServerRegistries() {},
        startPresence() {},
        stopPresence() {},
        notifyPresenceSoon() {},
        resolveSoon() {},
      })
      app.raw = new RawTab(app)
      app.server.leavePresence = () => {}
      store.onChange((quiet, meta) => app._onStoreChange(quiet, meta))

      const resetDraftState = () => {
        app.clearOwnedDraft()
        for (const k of writerKeys(storage, 'tab-l2')) storage.delete(k)
        scheduled.length = 0
      }

      // Direct load(..., { dirty: true })
      resetDraftState()
      store.load({ title: 'DirtyLoad', size: 9, items: {} }, { dirty: true })
      assert.equal(store.dirty, true)
      assert.equal(store.saved, null)
      flushTimers(500)
      assert.equal(readWriterDraft(storage, 'tab-l2')?.menu.title, 'DirtyLoad')

      // applyLoadedData while connected
      resetDraftState()
      app._applyLoadedData({ menu: { title: 'FromLink', size: 9, items: {} } }, 'shared', true)
      flushTimers(500)
      assert.equal(readWriterDraft(storage, 'tab-l2')?.menu.title, 'FromLink')

      // createMenu
      resetDraftState()
      store.load({ title: 'Clean', size: 9, items: {} })
      resetDraftState()
      const createP = app.createMenu()
      await Promise.resolve()
      body.find((el) => el.tagName === 'INPUT' && el.classList.contains('modal-input')).value = 'brand-new'
      body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Create').click()
      await createP
      flushTimers(500)
      assert.equal(readWriterDraft(storage, 'tab-l2')?.name, 'brand-new')

      // loadHash with keepMenu: true from a clean workspace
      store.load({ title: 'TransferMe', size: 9, items: {} })
      app.name = 'transfer'
      resetDraftState()
      await app.loadHash({ server: 'https://srv-b.example.com', token: 'tb' }, { keepMenu: true })
      flushTimers(500)
      assert.equal(readWriterDraft(storage, 'tab-l2')?.menu.title, 'TransferMe')

      // loadHash requesting a non-existent menu creates it dirty and schedules draft
      store.load({ title: 'Clean2', size: 9, items: {} })
      resetDraftState()
      await app.loadHash({ server: 'https://srv-b.example.com', token: 'tb', menu: 'fresh-remote' })
      flushTimers(500)
      assert.equal(readWriterDraft(storage, 'tab-l2')?.name, 'fresh-remote')
    })
  } finally {
    globalThis.setTimeout = prevSetTimeout
    globalThis.clearTimeout = prevClearTimeout
  }
})

function makeMenuTestApp(doc, { server = null, name = 'shop', menu = { title: 'Shop', size: 27, items: {} }, clientId = 'tab-alpha', menuNames = ['shop'] } = {}) {
  const store = new Store(menu)
  const statuses = []
  const app = Object.assign(Object.create(App.prototype), {
    schema: SCHEMA,
    store,
    name,
    tab: 'Editor',
    server,
    serverInfo: server ? { owner: 'A' } : null,
    menuNames: [...menuNames],
    clientId,
    savedDraft: null,
    draftRev: 0,
    lastWrittenDraft: null,
    draftSaveError: false,
    draftTimer: null,
    _connectGen: 1,
    _openSeq: 1,
    status: '',
    statusBad: false,
    picked: { slot: null, item: null, area: 'items' },
    editor: { popover: null, bedrockDefault: null, refresh() {} },
    inventory: { slot: null, area: 'items' },
    view: doc.createElement('div'),
    pack: { clear() {}, discover() {}, expand: (s) => s, pack: null },
    asked: new Set(),
    peers: [],
    peerKey: '',
    setStatus(text, bad = false) { this.status = text; this.statusBad = bad; statuses.push({ text, bad }) },
    refreshHeader() {},
    draw() {},
    drawProblems() {},
    resolveItems() {},
    findCustomItems() {},
    loadKnownItems() {},
    fetchElements() {},
    loadServerRegistries() {},
    startPresence() {},
    stopPresence() {},
    notifyPresenceSoon() {},
    resolveSoon() {},
  })
  app.raw = new RawTab(app)
  return { app, store, statuses }
}

test('Menu loadHash stages initial menu before switching servers and suppresses superseded errors', async () => {
  const puts = []
  let failStaleA
  await withMenuEnv({
    fetchHandler: async (url, opts) => {
      if (opts?.method === 'PUT') {
        puts.push({ url, body: JSON.parse(opts.body) })
        return { ok: true, status: 200, json: async () => ({ problems: [] }) }
      }
      if (url === 'https://srv-b.example.com/v1/info') return { ok: true, status: 200, json: async () => ({ owner: 'B', menus: ['shop'], initialMenu: 'shop' }) }
      if (url === 'https://srv-b.example.com/v1/menus/shop') return { ok: false, status: 500, json: async () => ({ error: 'boom 500' }) }
      if (url === 'https://srv-slow.example.com/v1/info') return new Promise((_res, rej) => { failStaleA = () => rej(new Error('stale A failed')) })
      if (url === 'https://srv-c.example.com/v1/info') return { ok: true, status: 200, json: async () => ({ owner: 'C', menus: ['home'] }) }
      if (url === 'https://srv-c.example.com/v1/menus/home') return { ok: true, status: 200, json: async () => ({ menu: { title: 'Home C', size: 27, items: {} } }) }
      return { ok: true, status: 200, json: async () => ({}) }
    },
  }, async ({ doc }) => {
    const serverA = new Server('https://srv-a.example.com', 'ta')
    serverA.leavePresence = () => {}
    const { app, statuses } = makeMenuTestApp(doc, { server: serverA, menu: { title: 'Shop A', size: 27, items: {} } })

    await app.loadHash({ server: 'https://srv-b.example.com', token: 'tb' })
    assert.equal(app.server, serverA)
    assert.equal(app.name, 'shop')
    assert.equal(app.store.value.title, 'Shop A')
    assert.equal(await app.save(), true)
    assert.equal(puts.length, 1)
    assert.equal(puts[0].url, 'https://srv-a.example.com/v1/menus/shop')

    const slowP = app.loadHash({ server: 'https://srv-slow.example.com', token: 'ts' })
    await Promise.resolve()
    await app.loadHash({ server: 'https://srv-c.example.com', token: 'tc' })
    assert.equal(app.store.value.title, 'Home C')
    const statusBefore = statuses.at(-1)
    failStaleA()
    await slowP
    assert.deepEqual(statuses.at(-1), statusBefore)
  })
})

test('Menu slow in-flight loadHash is canceled by local opens and restores status when post-stage discard is canceled', async () => {
  let resolveSlow
  await withMenuEnv({
    fetchHandler: async (url) => {
      if (url === 'https://slow.example.com/v1/info') return new Promise((r) => { resolveSlow = () => r({ ok: true, status: 200, json: async () => ({ owner: 'Slow', menus: ['remote'] }) }) })
      if (url === 'https://slow.example.com/v1/menus/remote') return { ok: true, status: 200, json: async () => ({ menu: { title: 'Remote', size: 27, items: {} } }) }
      return { ok: true, status: 200, json: async () => ({}) }
    },
  }, async ({ body, doc }) => {
    const { app, store } = makeMenuTestApp(doc, { server: null, name: 'menu', menu: {}, menuNames: [] })
    const slowP = app.loadHash({ server: 'https://slow.example.com', token: 'ts' })
    await Promise.resolve()
    const link = await dataLink('https://menu.xali.to/', 'local-one', { title: 'Local', size: 9, items: {} })
    const encoded = fromHash(`#${link.split('#')[1]}`).data
    await app.loadData(encoded, 'local-one', false)
    assert.equal(app.name, 'local-one')
    resolveSlow()
    await slowP
    assert.equal(app.server, null)
    assert.equal(app.name, 'local-one')
    assert.equal(store.value.title, 'Local')

    // Welcome "Start a new menu" also cancels a pending loadHash.
    resolveSlow = null
    store.load({})
    const slowP2 = app.loadHash({ server: 'https://slow.example.com', token: 'ts' })
    await Promise.resolve()
    const welcomeEl = app.welcome()
    welcomeEl.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Start a new menu').click()
    assert.equal(app.status, '')
    resolveSlow()
    await slowP2
    assert.equal(app.server, null)
    assert.equal(app.name, 'new')

    // Canceling post-stage discard confirmation restores prior status text.
    resolveSlow = null
    store.load({ title: 'Edited', size: 9, items: {} }, { dirty: true })
    app.setStatus('Opened local.')
    const slowP3 = app.loadHash({ server: 'https://slow.example.com', token: 'ts' })
    await Promise.resolve()
    assert.equal(app.status, 'Connecting to server…')
    resolveSlow()
    await new Promise((r) => setTimeout(r, 10))
    body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Cancel').click()
    await slowP3
    assert.equal(app.server, null)
    assert.equal(app.status, 'Opened local.')
  })
})

test('Menu check flags unsafe keys and unsupported numbers independently of schema validity and blocks save', async () => {
  const puts = []
  await withMenuEnv({
    fetchHandler: async (url, opts) => {
      if (opts?.method === 'PUT') puts.push({ url, body: JSON.parse(opts.body) })
      return { ok: true, status: 200, json: async () => ({ problems: [] }) }
    },
  }, async ({ doc }) => {
    const server = new Server('https://srv-a.example.com', 'ta')
    const { app, store } = makeMenuTestApp(doc, { server, name: 'home', menuNames: ['home'] })

    const unsafePayloads = [
      [JSON.parse('{"title":"Bad","size":9,"items":{"constructor":{"material":"stone","slot":0},"ok":{"material":"dirt","slot":1,"plug:extra":{"__proto__":{"polluted":true}}}}}'), 'items.ok.plug:extra.__proto__'],
      [JSON.parse('{"title":{"constructor":1},"size":9,"items":{}}'), 'title.constructor'],
      [JSON.parse('{"title":"T","size":9,"items":[{"prototype":1}]}'), 'items.0.prototype'],
      [JSON.parse('{"title":"T","size":9,"on-open":[{"__proto__":{"polluted":true}}],"items":{}}'), 'on-open.0.__proto__'],
    ]
    for (const [payload, expectedPath] of unsafePayloads) {
      store.load(payload)
      const blocking = app.allProblems().filter((p) => p.blocking && p.code === 'unsafe-key')
      assert.ok(blocking.some((p) => p.where === expectedPath), `expected blocking unsafe-key at ${expectedPath}`)
      assert.equal(await app.save(), false)
    }

    for (const badMenu of [{ title: 'T', size: 1e18, items: {} }, { title: 'T', size: 9, pitch: Infinity, items: {} }]) {
      store.load(badMenu)
      assert.ok(app.allProblems().some((p) => p.blocking && p.code === 'unsafe-number'))
      assert.equal(await app.save(), false)
    }
    assert.equal(puts.length, 0)
  })
})

test('Menu direct/relay saves, normalize, form inputs, RawTab, and downloadMenu handle unsupported numbers safely', async () => {
  await withMenuEnv({}, async ({ doc }) => {
    let directCalls = 0
    const srv = new Server('https://srv-a.example.com', 'ta')
    srv.request = async () => { directCalls++; return new Response(JSON.stringify({ problems: [] })) }
    await assert.rejects(() => srv.save('home', { title: 'x', size: Infinity }), RangeError)
    await assert.rejects(() => srv.save('home', { title: 'x', size: 9007199254740992 }), RangeError)
    assert.equal(directCalls, 0)

    let relayCalls = 0
    const relay = new RelayServer('https://relay.example.com', Promise.resolve({ session: 's1', key: null }))
    relay.request = async () => { relayCalls++; return new Response(JSON.stringify({ problems: [] })) }
    assert.equal(RelayServer.prototype.save, Server.prototype.save)
    await assert.rejects(() => relay.save('home', { title: 'x', size: 9007199254740992 }), RangeError)
    await assert.rejects(() => relay.save('home', { title: 'x', inf: Infinity }), RangeError)
    assert.equal(relayCalls, 0)
    await assert.rejects(() => dataLink('https://menu.xali.to/', 'home', { title: 'x', inf: Infinity }), RangeError)

    const norm = normalize(SCHEMA, { title: 'T', size: '9007199254740993', items: {} })
    assert.equal(norm.size, '9007199254740993')

    const { app, store, statuses } = makeMenuTestApp(doc, { menu: { title: 'T', size: 9, items: {} } })
    const form = new Form(SCHEMA, store)
    const numInput = form.number({ kind: 'int' }, ['size'], 9, { required: false })
    numInput.value = '9007199254740993'
    numInput.dispatchEvent({ type: 'input', target: numInput })
    assert.equal(store.value.size, 9)
    assert.equal(numInput.getAttribute('aria-invalid'), 'true')

    const listInput = form.list({ kind: 'int' }, ['slots'], [0], {})
    store.set(['slots'], [0])
    listInput.value = '1, 1e309, 9007199254740993, 2'
    listInput.dispatchEvent({ type: 'input', target: listInput })
    assert.deepEqual(store.value.slots, [0], 'invalid integer-list entry must not silently drop tokens')
    assert.equal(listInput.getAttribute('aria-invalid'), 'true')
    listInput.value = '1, 2'
    listInput.dispatchEvent({ type: 'input', target: listInput })
    assert.deepEqual(store.value.slots, [1, 2])
    assert.equal(listInput.getAttribute('aria-invalid'), null)

    assert.equal(parseSettingInput('9007199254740993', 1, '1'), '9007199254740993')
    assert.equal(parseSettingInput('{"n":1e-999}', {}, '{}'), '{"n":1e-999}')
    assert.equal(parseSettingInput('{"n":9007199254740993}', {}, '{}'), '{"n":9007199254740993}')
    assert.equal(parseSettingInput('42', 1, '1'), 42)
    assert.throws(() => readFile('shop.json', '{"size":1e-400}'), RangeError)
    assert.deepEqual(readFile('shop.json', '{"size":0e-999}'), { size: 0 })
    const gzStream = new Blob(['{"menu":{"size":1e-400}}']).stream().pipeThrough(new CompressionStream('gzip'))
    const gzBytes = new Uint8Array(await new Response(gzStream).arrayBuffer())
    const gzB64 = btoa(String.fromCharCode(...gzBytes)).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')
    await assert.rejects(() => decodeData(gzB64), RangeError)

    const jsonArea = form.json(['extra'], {})
    jsonArea.value = '{"n": 1e-999}'
    jsonArea.dispatchEvent({ type: 'change', target: jsonArea })
    assert.equal(jsonArea.getAttribute('aria-invalid'), 'true')
    assert.equal(store.value.extra, undefined)

    store.load({ title: 'T', size: 9, bad: Infinity, items: {} })
    assert.doesNotThrow(() => app.raw.view())
    assert.match(app.raw.note?.text ?? '', /Could not format menu/)
    assert.doesNotThrow(() => downloadMenu(app))
    assert.match(statuses.at(-1)?.text ?? '', /Could not export menu/)
  })
})

test('Menu ID validation accepts dotted namespaces and rejects empty/reserved namespaces across entry points', async () => {
  await withMenuEnv({}, async ({ body, doc }) => {
    for (const valid of ['shop', 'foo.bar:shop', 'v1.2:shop', 'MyPlugin-1.0/menus:history', 'xalicrates:keys']) {
      assert.equal(isValidMenuId(valid), true, `expected ${valid} to be valid`)
    }
    for (const bad of ['', ':foo', ':shop', 'foo:', 'a:b:c', '.:shop', '..:shop', '.hidden:shop', 'a/..:shop', 'constructor', 'constructor:shop', 'a/prototype:shop', 'a//b:shop']) {
      assert.equal(isValidMenuId(bad), false, `expected ${bad} to be invalid`)
    }

    const server = new Server('https://srv-a.example.com', 'ta')
    const { app, store } = makeMenuTestApp(doc, { server, name: 'home', menu: { title: 'Safe', size: 9, items: {} }, menuNames: ['home'] })
    const link = await dataLink('https://menu.xali.to/', 'constructor', { title: 'X', size: 9, items: {} })
    const encoded = fromHash(`#${link.split('#')[1]}`).data
    await assert.rejects(() => app.loadData(encoded, 'constructor', false), /not a valid menu name/)
    assert.throws(() => app._applyLoadedData({ menu: { title: 'X' } }, 'prototype', false), /not a valid menu name/)
    assert.equal(await app.open('constructor'), false)
    assert.equal(await app.open(':shop'), false)

    const badCreate = app.createMenu()
    await Promise.resolve()
    body.find((el) => el.tagName === 'INPUT' && el.classList.contains('modal-input')).value = 'constructor'
    body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Create').click()
    await badCreate
    assert.equal(app.name, 'home')
    app.name = 'constructor'
    assert.equal(await app.save(), false)
    app.name = 'home'

    let fileInput
    const origCreate = doc.createElement.bind(doc)
    doc.createElement = (tag, ...rest) => {
      const el = origCreate(tag, ...rest)
      if (tag === 'input') { el.click = () => {}; fileInput = el }
      return el
    }
    try {
      app.pickFile()
      fileInput.files = [{ name: 'constructor.conf', text: async () => 'title = "Picked"\nsize = 9\n' }]
      const changeP = fileInput.onchange()
      await new Promise((r) => setTimeout(r, 10))
      const nameInput = body.find((el) => el.tagName === 'INPUT' && el.classList.contains('modal-input'))
      nameInput.value = 'prototype'
      body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Open').click()
      await Promise.resolve()
      assert.equal(app.name, 'home')
      nameInput.value = 'renamed-menu'
      body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Open').click()
      await changeP
      assert.equal(app.name, 'renamed-menu')
      assert.equal(store.value.title, 'Picked')
    } finally {
      doc.createElement = origCreate
    }
  })
})

test('Menu draft recovery enforces backend fingerprint, overwrite confirmation, empty-base dirty state, and non-destructive foreign dismissal', async () => {
  const puts = []
  await withMenuEnv({
    fetchHandler: async (url, opts) => {
      if (opts?.method === 'PUT') puts.push({ url, body: JSON.parse(opts.body) })
      return { ok: true, status: 200, json: async () => ({ problems: [] }) }
    },
  }, async ({ body, doc, storage }) => {
    const serverA = new Server('https://srv-a.example.com', 'ta')
    const serverB = new Server('https://srv-b.example.com', 'tb')
    const relay = new RelayServer('https://relay.example.com', Promise.resolve({ session: 'sess1', key: null }))
    relay.session = 'sess1'
    assert.equal(sourceFingerprint(serverA), 'direct:https://srv-a.example.com')
    assert.equal(sourceFingerprint(relay), 'relay:https://relay.example.com:sess1')
    assert.equal(sourceFingerprint(null), 'local')

    // Persist A's shop draft, open B's clean shop, restore -> prompts on source mismatch, sets overwrite guard, and preserves A's source on flush.
    const { app, store } = makeMenuTestApp(doc, { server: serverB, name: 'shop', menu: { title: 'Shop B', size: 27, items: {} }, menuNames: ['shop'] })
    writeDraft('shop', { title: 'Shop A Draft', size: 27, items: {} }, 'tab-a', 1, null, null, sourceFingerprint(serverA))
    app.savedDraft = readDraft()
    const restoreP = app.restoreSavedDraft()
    await Promise.resolve()
    assert.match(body.allText(), /Restore Draft from Different Source/)
    body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Restore Draft').click()
    await restoreP
    assert.equal(store.value.title, 'Shop A Draft')
    assert.equal(readWriterDraft(storage, 'tab-alpha')?.source, 'direct:https://srv-a.example.com')
    assert.equal(storage.has(draftKeyFor('tab-a', 1)), false, 'immutable migrated slot is reclaimed immediately')
    const saveP = app.save()
    await Promise.resolve()
    assert.match(body.allText(), /Overwrite 'shop'\?/)
    assert.equal(puts.length, 0)
    body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Overwrite').click()
    assert.equal(await saveP, true)
    assert.equal(puts.length, 1)

    // Empty-base raw-only draft: store.dirty is false, immediately migrated to own slot, and reverting leaves hasUnsaved() false.
    storage.clear()
    app.clearOwnedDraft()
    app.server = null
    app.name = 'home'
    store.load({})
    writeDraft('home', {}, 'tab-prev', 1, 'title = "WIP"\n', null, 'local')
    assert.equal(writeDraft('home', {}, 'other', 1, null), false)
    app.savedDraft = readDraft()
    await app.restoreSavedDraft()
    assert.equal(store.dirty, false)
    assert.equal(app.raw.pending, true)
    assert.equal(hasWriterDraft(storage, 'tab-alpha'), true, 'restoreSavedDraft must migrate immediately to own slot')
    app.raw.discard()
    app._persistDraft()
    assert.equal(app.hasUnsaved(), false)
    assert.equal(readDraft(), null)
  })
})

test('Menu PackPanel converges on rapid format changes and ignores stale summary rejections after version change', async () => {
  const prevLoad = Pack.load
  const prevAssets = services.assets
  const prevVersion = services.version
  const prevTextPre = services.text.preprocess
  const prevIconPack = iconSettings.pack
  try {
    let releaseLoad
    let releaseFmt
    let rejectSummary
    let summaryCalls = 0
    const fakePack = {
      packFormat: 75,
      disposed: false,
      dispose() { this.disposed = true },
      fontKeys: () => ['minecraft:default'],
      glyphFontIndex: () => new Map([['G', 'minecraft:default']]),
      summary: () => {
        summaryCalls++
        if (summaryCalls === 1) return new Promise((_res, rej) => { rejectSummary = rej })
        return Promise.resolve({ namespaces: ['minecraft'], fonts: 1, bitmaps: 1, packFormat: 104, overlays: 0 })
      },
      setPackFormat: async (fmt) => {
        if (!releaseFmt) await new Promise((r) => { releaseFmt = r })
        fakePack.packFormat = fmt
        return true
      },
    }
    Pack.load = () => new Promise((r) => { releaseLoad = () => r(fakePack) })
    const fakeApp = { known: null, server: null, draw() {}, loadKnownItems() {} }
    const panel = new PackPanel(fakeApp)
    configure(null, '1.21.11')
    services.assets = { packFormat: 75 }
    const loadP = panel.setPack(new Blob([]), 'test.zip')
    services.assets = { packFormat: 97 }
    panel._versionSeq++
    releaseLoad()
    await new Promise((r) => setTimeout(r, 10))
    services.assets = { packFormat: 104 }
    panel._versionSeq++
    releaseFmt()
    await new Promise((r) => setTimeout(r, 10))
    assert.equal(panel.pack, null, 'candidate pack must stay unstaged until metadata succeeds')
    // Simulate a version bump while summary() is pending, then reject the stale summary(); retry installs the pack.
    panel._versionSeq++
    rejectSummary(new Error('stale summary boom'))
    await loadP
    assert.equal(panel.pack, fakePack, 'stale summary rejection during version change retries and installs pack')
    assert.equal(panel.pack.packFormat, 104)
    assert.equal(fakePack.disposed, false, 'stale summary rejection must not dispose installed pack')

    // Failed replacement metadata reads (glyphFontIndex and summary) dispose candidate and keep existing pack intact.
    for (const which of ['glyphFontIndex', 'summary']) {
      const badMeta = {
        packFormat: 104,
        disposed: false,
        dispose() { this.disposed = true },
        fontKeys: () => ['minecraft:default'],
        glyphFontIndex: () => { if (which === 'glyphFontIndex') throw new TypeError('bad chars'); return new Map() },
        summary: async () => { if (which === 'summary') throw new Error('bad summary'); return { namespaces: [], fonts: 0, bitmaps: 0, packFormat: 104, overlays: 0 } },
      }
      Pack.load = async () => badMeta
      await panel.setPack(new Blob([]), `bad-${which}.zip`)
      assert.equal(panel.pack, fakePack, `failed ${which} must preserve existing active pack`)
      assert.equal(fakePack.disposed, false, `failed ${which} must not dispose existing active pack`)
      assert.equal(badMeta.disposed, true, `failed ${which} candidate must be disposed`)
    }

    // Failed replacement Pack.load before installation preserves the previously active pack.
    Pack.load = async () => { throw new Error('corrupt replacement') }
    await panel.setPack(new Blob([]), 'bad.zip')
    assert.equal(panel.pack, fakePack, 'failed replacement must keep existing active pack')
    assert.equal(fakePack.disposed, false, 'failed replacement must not dispose existing active pack')
    assert.match(panel.message, /corrupt replacement/)
  } finally {
    Pack.load = prevLoad
    services.assets = prevAssets
    services.version = prevVersion
    services.text.preprocess = prevTextPre
    iconSettings.pack = prevIconPack
  }
})

test('Menu preserves transfer provenance across path-scoped backends, failed saves, offline restores, and menuNames updates', async () => {
  let failPut = false
  const puts = []
  await withMenuEnv({
    fetchHandler: async (url, opts) => {
      if (opts?.method === 'PUT') {
        puts.push(url)
        if (failPut) return { ok: false, status: 500, json: async () => ({ error: 'save failed' }) }
        return { ok: true, status: 200, json: async () => ({ problems: [] }) }
      }
      return { ok: true, status: 200, json: async () => ({}) }
    },
  }, async ({ body, doc, storage }) => {
    const survival = new Server('https://host.example/survival', 't1')
    const creative = new Server('https://host.example/creative', 't2')
    assert.notEqual(sourceFingerprint(survival), sourceFingerprint(creative))

    // Restore Survival's shop onto Creative while menuNames is empty; add 'shop' later -> save still prompts.
    const { app, store } = makeMenuTestApp(doc, { server: creative, name: 'home', menu: { title: 'Home', size: 9, items: {} }, menuNames: [] })
    writeDraft('shop', { title: 'Survival Shop', size: 27, items: {} }, 'tab-surv', 1, null, null, sourceFingerprint(survival))
    app.savedDraft = readDraft()
    const rp = app.restoreSavedDraft()
    await Promise.resolve()
    assert.match(body.allText(), /Restore Draft from Different Source/)
    body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Restore Draft').click()
    await rp
    app.menuNames = ['shop']
    failPut = true
    const sp1 = app.save()
    await Promise.resolve()
    assert.match(body.allText(), /Overwrite 'shop'\?/)
    body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Overwrite').click()
    assert.equal(await sp1, false)
    // Failed PUT retains _draftOrigin and overwrite guard.
    store.set(['title'], 'Survival Shop 2')
    app._persistDraft()
    assert.equal(readWriterDraft(storage, 'tab-alpha')?.source, 'direct:https://host.example/survival')
    failPut = false
    const sp2 = app.save()
    await Promise.resolve()
    assert.match(body.allText(), /Overwrite 'shop'\?/)
    body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Overwrite').click()
    assert.equal(await sp2, true)
    assert.equal(puts.length, 2)

    // Offline restore preserves original server source instead of overwriting with 'local'.
    storage.clear()
    app.clearOwnedDraft()
    app.server = null
    writeDraft('shop', { title: 'Offline', size: 27, items: {} }, 'tab-surv2', 1, null, null, 'direct:https://host.example/survival')
    app.savedDraft = readDraft()
    await app.restoreSavedDraft()
    assert.equal(readWriterDraft(storage, 'tab-alpha')?.source, 'direct:https://host.example/survival')
  })
})

test('Menu keeps foreign draft when quota blocks restore migration, guards openMenu/potionEffects/GlyphBar', async () => {
  let resolveSlow
  await withMenuEnv({
    fetchHandler: async (url) => {
      if (url === 'https://srv-a.example.com/v1/menus/warps') return { ok: true, status: 200, json: async () => ({ menu: { title: 'Warps', size: 27, items: {} } }) }
      if (url === 'https://slow.example.com/v1/info') return new Promise((r) => { resolveSlow = () => r({ ok: true, status: 200, json: async () => ({ owner: 'Slow', menus: ['remote'] }) }) })
      if (url === 'https://slow.example.com/v1/menus/remote') return { ok: true, status: 200, json: async () => ({ menu: { title: 'Remote', size: 27, items: {} } }) }
      return { ok: true, status: 200, json: async () => ({}) }
    },
  }, async ({ doc, statuses: _s }) => {
    const serverA = new Server('https://srv-a.example.com', 'ta')
    const { app, store, statuses } = makeMenuTestApp(doc, { server: serverA, name: 'shop', menu: { title: 'Shop', size: 27, items: {} }, menuNames: ['shop', 'warps'] })
    writeDraft('shop', { title: 'Recovered', size: 27, items: {} }, 'tab-prev', 1, null, null, sourceFingerprint(serverA))
    app.savedDraft = readDraft()
    const origSet = globalThis.localStorage.setItem
    globalThis.localStorage.setItem = (k, v) => {
      if (k.startsWith('xm-editor-draft:tab-alpha:')) throw new DOMException('quota', 'QuotaExceededError')
      return origSet.call(globalThis.localStorage, k, v)
    }
    try {
      await app.restoreSavedDraft()
    } finally {
      globalThis.localStorage.setItem = origSet
    }
    assert.ok(app.savedDraft, 'failed migration must keep savedDraft banner')
    assert.equal(readDraft()?.writer, 'tab-prev', 'failed migration must not dismiss original draft')
    assert.equal(statuses.at(-1)?.bad, true)

    // openMenu bumps _connectAttempt so pending slow loadHash does not overwrite newly opened clean menu.
    store.load({ title: 'Clean', size: 27, items: {} })
    const slowP = app.loadHash({ server: 'https://slow.example.com', token: 'ts' })
    await Promise.resolve()
    assert.equal(await app.open('warps'), true)
    assert.equal(app.name, 'warps')
    resolveSlow()
    await slowP
    assert.equal(app.server, serverA)
    assert.equal(app.name, 'warps')

    // potionEffects ignores 1e15 seconds whose ticksOf overflows MAX_SAFE_INTEGER.
    const prevImage = globalThis.Image
    globalThis.Image = class { constructor() { this.style = {}; this.className = '' } set src(_) { queueMicrotask(() => this.onerror?.()) } }
    try {
      store.set(['effects'], [{ type: 'speed', duration: 200, amplifier: 0 }])
      const effEl = potionEffects(store, ['effects'], store.value.effects, { material: 'potion' })
      const secInput = effEl.find((el) => el.tagName === 'INPUT' && el.getAttribute('aria-label') === 'Seconds')
      secInput.value = '1e15'
      secInput.dispatchEvent({ type: 'input', target: secInput })
      assert.equal(store.value.effects[0].duration, 200)
      await new Promise((r) => setTimeout(r, 10))
    } finally {
      if (prevImage) globalThis.Image = prevImage
      else delete globalThis.Image
    }

    // GlyphBar ignores 1e309 offset without hanging/throwing and clamps large offsets.
    store.load({ title: 'Hello', size: 27, items: {} })
    const bar = new GlyphBar(app)
    const spaces = new Map([[' ', 4], ['\u200a', 1]])
    app.pack = { glyph: 'G', glyphFont: 'minecraft:default', fontKey: 'minecraft:default', catalog: [], pack: {}, expand: (s) => s }
    const card = bar.card(null, new Map([['minecraft:default', { glyphs: new Map([['G', { advance: 8 }]]) }]]), spaces, () => 8, 'Hello')
    const offsetInput = card.find((el) => el.tagName === 'INPUT' && el.classList.contains('offset'))
    offsetInput.value = '1e309'
    assert.doesNotThrow(() => offsetInput.dispatchEvent({ type: 'keydown', key: 'Enter' }))
    assert.equal(store.value.title, 'Hello')
  })
})

test('Menu Form.json reads live sibling edits, rejects non-object/protected-key overrides, and stays prototype-safe', async () => {
  await withMenuEnv({}, async () => {
    const store = new Store({ title: 'T', pages: { catalog: { type: 'ext:shop', limit: 10, extra: 1 } } })
    const form = new Form(SCHEMA, store)
    const initial = store.value.pages.catalog
    const area = form.json(['pages', 'catalog'], initial, ['type', 'limit'])
    // Quiet sibling edit updates `limit` in the store after the textarea was rendered.
    store.set(['pages', 'catalog', 'limit'], 25, true)
    assert.equal(initial.limit, 10)

    // Non-object JSON is rejected when `without` is non-empty.
    area.value = '[]'
    area.dispatchEvent({ type: 'change', target: area })
    assert.equal(area.classList.contains('bad'), true)
    assert.equal(store.value.pages.catalog.limit, 25)

    // Overriding a protected key is rejected.
    area.value = '{"type":"other","extra":2}'
    area.dispatchEvent({ type: 'change', target: area })
    assert.equal(area.classList.contains('bad'), true)
    assert.equal(store.value.pages.catalog.type, 'ext:shop')

    // Valid edit preserves live `limit: 25` and keeps `__proto__` as an own data property without polluting Object.prototype.
    area.value = '{"extra":3,"__proto__":{"polluted":true}}'
    area.dispatchEvent({ type: 'change', target: area })
    assert.equal(area.classList.contains('bad'), false)
    assert.equal(store.value.pages.catalog.limit, 25)
    assert.equal(store.value.pages.catalog.extra, 3)
    assert.equal(Object.hasOwn(store.value.pages.catalog, '__proto__'), true)
    assert.equal(({}).polluted, undefined)
  })
})

test('Menu external link and file imports require overwrite confirmation for known destination menus', async () => {
  const puts = []
  await withMenuEnv({
    fetchHandler: async (url, opts) => {
      if (opts?.method === 'PUT') {
        puts.push(JSON.parse(opts.body))
        return { ok: true, status: 200, json: async () => ({ problems: [] }) }
      }
      return { ok: true, status: 200, json: async () => ({}) }
    },
  }, async ({ doc, body }) => {
    const server = new Server('https://srv.example.com', 'tok')
    const { app, store } = makeMenuTestApp(doc, { server, name: 'home', menu: { title: 'Home', size: 27, items: {} }, menuNames: ['home', 'shop'] })

    // Shared #data= link targeting existing 'shop'.
    app._applyLoadedData({ menu: { title: 'From Link', size: 27, items: {} } }, 'shop', true)
    assert.equal(app._draftOrigin, 'external:link')
    const p1 = app.save()
    await Promise.resolve()
    assert.match(body.allText(), /Overwrite 'shop'\?/)
    assert.match(body.allText(), /loaded from a shared link/)
    body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Cancel').click()
    assert.equal(await p1, false)
    assert.equal(puts.length, 0)

    // Local file import via pickFile targeting existing 'shop'.
    store.markSaved()
    let createdInput = null
    const origCreate = doc.createElement.bind(doc)
    doc.createElement = (tag) => {
      const node = origCreate(tag)
      if (tag === 'input') {
        createdInput = node
        node.click = () => {}
      }
      return node
    }
    try {
      app.pickFile()
      assert.ok(createdInput)
      createdInput.files = [{ name: 'shop.json', text: async () => '{"title":"From File","size":27,"items":{}}' }]
      await createdInput.onchange()
    } finally {
      doc.createElement = origCreate
    }
    assert.equal(app.name, 'shop')
    assert.equal(app._draftOrigin, 'external:file')
    const p2 = app.save()
    await Promise.resolve()
    assert.match(body.allText(), /loaded from a local file/)
    body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Overwrite').click()
    assert.equal(await p2, true)
    assert.equal(puts.length, 1)
    assert.equal(app._draftOrigin, null)
  })
})

test('Menu surfaces deduplicated autosave-paused banner on quota failure and clears on recovery', async () => {
  await withMenuEnv({}, async ({ doc }) => {
    const server = new Server('https://srv.example.com', 'tok')
    const { app, store } = makeMenuTestApp(doc, { server, name: 'shop', menu: { title: 'V0', size: 27, items: {} } })
    app.bannersWrap = doc.createElement('div')
    store.set(['title'], 'V1')
    assert.equal(app._persistDraft(), true)
    const rev1 = readDraft()
    assert.equal(rev1.menu.title, 'V1')

    const origSet = globalThis.localStorage.setItem
    globalThis.localStorage.setItem = () => { throw new DOMException('quota', 'QuotaExceededError') }
    try {
      store.set(['title'], 'V2')
      assert.equal(app._persistDraft(), false)
      assert.equal(app._persistDraft(), false)
      assert.equal(app.draftSaveError, true)
      const warnBanners = app.bannersWrap.querySelectorAll('.notice-banner').filter((n) => n.allText().includes('Autosave paused'))
      assert.equal(warnBanners.length, 1, 'autosave warning must be deduplicated')
      assert.equal(readDraft().menu.title, 'V1', 'older draft revision must remain intact')
      app.serverOffline = true
      app.offlineMessage = 'Down.'
      app.refreshBanners()
      assert.doesNotMatch(app.bannersWrap.allText(), /are safe in this browser/)
    } finally {
      globalThis.localStorage.setItem = origSet
    }
    assert.equal(app._persistDraft(), true)
    assert.equal(app.draftSaveError, false)
    assert.doesNotMatch(app.bannersWrap.allText(), /Autosave paused/)
  })
})

test('Menu Server.menu rejects unsafe JSON numbers, typed settings reject unsupported literals, and int-list survives redraws', async () => {
  await withMenuEnv({
    fetchHandler: async (url) => {
      if (url.endsWith('/menus/badnum')) return { ok: true, status: 200, text: async () => '{"menu":{"title":"X","size":1e-400}}' }
      return { ok: true, status: 200, text: async () => '{}' }
    },
  }, async ({ doc }) => {
    const server = new Server('https://srv.example.com', 'tok')
    await assert.rejects(() => server.menu('badnum'), RangeError)

    assert.equal(tryParseSettingInput('[1e-400]', ['x'], '[1, 2]').ok, false)
    assert.equal(tryParseSettingInput('1e-400', 5, '10').ok, false)
    assert.deepEqual(tryParseSettingInput('{delay}', 5, '10'), { ok: true, value: '{delay}' })
    assert.deepEqual(tryParseSettingInput('%x_count%', 5, '10'), { ok: true, value: '%x_count%' })

    const store = new Store({ title: 'T', pages: { catalog: { type: 'ext:list', tags: ['a'], limit: 5 }, slots: [0] } })
    const form = new Form(SCHEMA, store)
    const numCtrl = form.settingControl(['pages', 'catalog', 'limit'], 'limit', 5, '10')
    numCtrl.value = '1e-400'
    numCtrl.dispatchEvent({ type: 'input', target: numCtrl })
    assert.equal(numCtrl.getAttribute('aria-invalid'), 'true')
    assert.equal(store.value.pages.catalog.limit, 5)
    numCtrl.value = '12'
    numCtrl.dispatchEvent({ type: 'input', target: numCtrl })
    assert.equal(numCtrl.getAttribute('aria-invalid'), null)
    assert.equal(store.value.pages.catalog.limit, 12)

    const { app } = makeMenuTestApp(doc, { menu: store.value })
    app.store = store
    app.form = form
    app.catalogSettings = () => ({ tags: '[1, 2]', limit: '10' })
    app.catalogTypes = () => ['ext:list']
    app.catalogFields = () => ({})
    app.paint = () => {}
    app.picked = { slot: null, item: null, area: 'items' }
    const pv = pagesView(app)
    const tagsInput = pv.find((el) => el.getAttribute?.('data-field-key') === 'catalog-setting:tags')
    assert.ok(tagsInput)
    tagsInput.value = '[1e-400]'
    tagsInput.dispatchEvent({ type: 'input', target: tagsInput })
    assert.equal(tagsInput.getAttribute('aria-invalid'), 'true')
    assert.deepEqual(store.value.pages.catalog.tags, ['a'])

    // Integer-list input preserves invalid text across same-document redraw and blocks commitActiveField().
    app.editor = { popover: null, bedrockDefault: null, refresh() {}, attached() {}, view: () => form.list({ kind: 'int' }, ['pages', 'slots'], store.value.pages.slots, { key: 'slots' }) }
    app.statusLine = doc.createElement('span')
    app.menuSelect = doc.createElement('select')
    app.tabs = doc.createElement('nav')
    app.buttons = { undo: doc.createElement('button'), redo: doc.createElement('button'), newMenu: doc.createElement('button'), share: doc.createElement('button'), saveOther: doc.createElement('button'), save: doc.createElement('button') }
    app.draw = App.prototype.draw.bind(app)
    app.draw()
    const slotInput = app.view.find((el) => el.getAttribute?.('data-field-key') === 'intlist:pages/slots')
    assert.ok(slotInput)
    slotInput.value = '1, invalid, 2'
    slotInput.dispatchEvent({ type: 'input', target: slotInput })
    assert.equal(slotInput.getAttribute('aria-invalid'), 'true')
    assert.deepEqual(store.value.pages.slots, [0])
    // Unrelated same-document redraw retains the invalid text and aria-invalid marker.
    app.draw()
    const restored = app.view.find((el) => el.getAttribute?.('data-field-key') === 'intlist:pages/slots')
    assert.equal(restored.value, '1, invalid, 2')
    assert.equal(restored.getAttribute('aria-invalid'), 'true')
    assert.equal(app.commitActiveField(), false)
    restored.value = '1, 2'
    restored.dispatchEvent({ type: 'input', target: restored })
    assert.equal(restored.getAttribute('aria-invalid'), null)
    assert.deepEqual(store.value.pages.slots, [1, 2])
    assert.equal(app.commitActiveField(), true)
  })
})

test('Menu external-origin save refreshes menuNames and fails closed when absent or unreachable', async () => {
  let infoMode = 'exists'
  let resolveInfo = null
  let infoCalls = 0
  const puts = []
  await withMenuEnv({
    fetchHandler: async (url, opts) => {
      if (url.endsWith('/v1/info')) {
        infoCalls++
        if (infoMode === 'defer') return new Promise((r) => { resolveInfo = r })
        if (infoMode === 'fail') return { ok: false, status: 500, json: async () => ({ error: 'boom' }) }
        if (infoMode === 'exists') return { ok: true, status: 200, json: async () => ({ menus: ['home', 'shop'] }) }
        return { ok: true, status: 200, json: async () => ({ menus: ['home'] }) }
      }
      if (opts?.method === 'PUT') {
        puts.push(url)
        return { ok: true, status: 200, json: async () => ({ problems: [] }) }
      }
      return { ok: true, status: 200, json: async () => ({}) }
    },
  }, async ({ doc, body }) => {
    const server = new Server('https://srv.example.com', 'tok')
    const { app } = makeMenuTestApp(doc, { server, name: 'home', menu: { title: 'Home', size: 27, items: {} }, menuNames: ['home'] })

    // 1. Stale menuNames misses 'shop', but server now has it -> refreshes & prompts Overwrite.
    app._applyLoadedData({ menu: { title: 'External', size: 27, items: {} } }, 'shop', true)
    const p1 = app.save()
    await new Promise((r) => setTimeout(r, 10))
    assert.deepEqual(app.menuNames, ['home', 'shop'])
    assert.match(body.allText(), /Overwrite 'shop'\?/)
    body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Cancel').click()
    assert.equal(await p1, false)
    assert.equal(puts.length, 0)

    // 2. Absent from refreshed info -> still prompts fail-closed and saves on confirm.
    app.menuNames = ['home']
    infoMode = 'absent'
    const p2 = app.save()
    await new Promise((r) => setTimeout(r, 10))
    assert.match(body.allText(), /Save 'shop' to this server\?/)
    assert.match(body.allText(), /not in the server's latest menu list/)
    body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Save').click()
    assert.equal(await p2, true)
    assert.equal(puts.length, 1)

    // 3. info() failure -> still prompts fail-closed stating it could not verify.
    app._applyLoadedData({ menu: { title: 'External 2', size: 27, items: {} } }, 'arena', true)
    app.menuNames = ['home']
    infoMode = 'fail'
    const p3 = app.save()
    await new Promise((r) => setTimeout(r, 10))
    assert.match(body.allText(), /Save 'arena' to this server\?/)
    assert.match(body.allText(), /could not verify/)
    body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Cancel').click()
    assert.equal(await p3, false)
    assert.equal(puts.length, 1)

    // 4. Duplicate save while info() is pending is ignored; switching doc aborts stale save without deadlocking new doc.
    infoMode = 'defer'
    const beforeCalls = infoCalls
    const p4a = app.save()
    const p4b = app.save()
    assert.equal(await p4b, false)
    assert.equal(infoCalls, beforeCalls + 1)
    app._applyLoadedData({ menu: { title: 'Other', size: 27, items: {} } }, 'other', true)
    infoMode = 'absent'
    const p5 = app.save()
    resolveInfo({ ok: true, status: 200, json: async () => ({ menus: ['home', 'arena'] }) })
    assert.equal(await p4a, false)
    await new Promise((r) => setTimeout(r, 10))
    assert.match(body.allText(), /Save 'other' to this server\?/)
    body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Save').click()
    assert.equal(await p5, true)
    assert.equal(puts.length, 2)
  })
})

test('Menu PackPanel updates summary on applyVersion, handles errors, falls through on bad hosted pack, and gates reloadServerPack status', async () => {
  const prevLoad = Pack.load
  const prevFetch = globalThis.fetch
  const prevAssets = services.assets
  const prevVersion = services.version
  const prevTextPre = services.text.preprocess
  const prevIconPack = iconSettings.pack
  await withMenuEnv({}, async () => {
    try {
      let fmt = 32
      let failMeta = false
      const makePack = (label) => ({
        label,
        get packFormat() { return fmt },
        set packFormat(v) { fmt = v },
        dispose() {},
        fontKeys: () => ['minecraft:default'],
        glyphFontIndex: () => {
          if (failMeta) throw new Error('overlay boom')
          return new Map([[fmt === 75 ? 'N' : 'O', 'minecraft:default']])
        },
        summary: async () => {
          if (failMeta) throw new Error('overlay boom')
          return { namespaces: ['minecraft'], fonts: 1, bitmaps: fmt === 75 ? 2 : 1, packFormat: fmt, overlays: 1 }
        },
        setPackFormat: async (next) => {
          if (next === fmt) return false
          fmt = next
          return true
        },
      })
      const statuses = []
      const fakeApp = {
        known: null,
        server: null,
        serverInfo: {},
        asked: new Set(),
        packReloading: false,
        draw() {},
        loadKnownItems() {},
        resolveItems: async () => {},
        findCustomItems: async () => {},
        isSameConnection: () => true,
        setStatus: (text, bad = false) => { statuses.push({ text, bad }) },
      }
      const panel = new PackPanel(fakeApp)
      fakeApp.pack = panel
      configure(null, '1.20.6')
      services.assets = { packFormat: 32 }
      Pack.load = async (_b, label) => makePack(label)
      assert.equal(await panel.setPack(new Blob([1]), 'demo.zip'), true)
      assert.equal(panel.message, '')
      assert.match(panel.describePack(), /format 32/)
      assert.match(panel.loader().allText(), /format 32/)

      // applyVersion refreshes describePack() and fontIndex when pack_format changes.
      await panel.applyVersion('1.21.11')
      assert.equal(panel.message, '')
      assert.equal(panel.fontIndex.found.get('N'), 'minecraft:default')
      assert.match(panel.describePack(), /format 75/)

      // applyVersion failure retains previous fontIndex/packSummary and sets panel.message without rejecting.
      failMeta = true
      await panel.applyVersion('1.20.6')
      assert.match(panel.message, /overlay boom/)
      assert.equal(panel.fontIndex.found.get('N'), 'minecraft:default')
      assert.equal(panel.packSummary.packFormat, 75)
      failMeta = false

      // discover() falls through to server.packFile when hosted packUrl fails setPack().
      globalThis.fetch = async () => ({
        ok: true,
        status: 200,
        url: 'https://cdn.example.com/pack.zip',
        headers: new Headers({ 'content-type': 'application/zip' }),
        body: new ReadableStream({ start(c) { c.enqueue(new Uint8Array([1, 2, 3, 4])); c.close() } }),
      })
      let serverFallbackCalled = 0
      Pack.load = async (_b, label) => {
        if (label.includes('cdn.example.com')) throw new Error('corrupt hosted zip')
        return makePack(label)
      }
      fakeApp.serverInfo = { packUrl: 'https://cdn.example.com/pack.zip' }
      fakeApp.server = {
        glyphs: async () => [],
        packFile: async () => { serverFallbackCalled++; return new Blob([5, 6]) },
      }
      assert.equal(await panel.discover(), true)
      assert.equal(serverFallbackCalled, 1)
      assert.equal(panel.packLabel, 'the server pack')

      // reloadServerPack reports non-success when discover() installs nothing.
      fakeApp.serverInfo = {}
      fakeApp.server = { glyphs: async () => [], packFile: async () => null }
      statuses.length = 0
      await reloadServerPack(fakeApp)
      assert.equal(statuses.at(-1)?.text, 'No replacement resource pack was installed.')
      assert.equal(statuses.at(-1)?.bad, false)

      // reloadServerPack reports error detail when server pack fails staging.
      Pack.load = async () => { throw new Error('bad server zip') }
      fakeApp.server = { glyphs: async () => [], packFile: async () => new Blob([9]) }
      statuses.length = 0
      await reloadServerPack(fakeApp)
      assert.match(statuses.at(-1)?.text ?? '', /bad server zip/)
      assert.equal(statuses.at(-1)?.bad, true)
    } finally {
      Pack.load = prevLoad
      globalThis.fetch = prevFetch
      services.assets = prevAssets
      services.version = prevVersion
      services.text.preprocess = prevTextPre
      iconSettings.pack = prevIconPack
    }
  })
})

test('Menu Form.number flags badInput and empty required inputs; JSON settingControl clears back to unset', async () => {
  await withMenuEnv({}, async () => {
    const store = new Store({ count: 5, opt: 3, extra: { cfg: { a: 1 } } })
    const form = new Form(SCHEMA, store)

    const req = form.number({ kind: 'int' }, ['count'], 5, { required: true })
    req.validity = { badInput: true }
    req.value = ''
    req.dispatchEvent({ type: 'input', target: req })
    assert.equal(req.classList.contains('bad'), true)
    assert.equal(req.getAttribute('aria-invalid'), 'true')
    assert.equal(req._xaliDirty, true)
    assert.equal(store.value.count, 5)

    req.validity = { badInput: false }
    req.value = ''
    req.dispatchEvent({ type: 'input', target: req })
    assert.equal(req.classList.contains('bad'), true)
    assert.equal(req.getAttribute('aria-invalid'), 'true')
    assert.equal(req._xaliDirty, true)
    assert.equal(store.value.count, 5)

    req.value = '12'
    req.dispatchEvent({ type: 'input', target: req })
    assert.equal(req.classList.contains('bad'), false)
    assert.equal(req.getAttribute('aria-invalid'), null)
    assert.equal(req._xaliDirty, false)
    assert.equal(store.value.count, 12)

    const opt = form.number({ kind: 'int' }, ['opt'], 3, { required: false })
    opt.value = ''
    opt.dispatchEvent({ type: 'input', target: opt })
    assert.equal(opt.classList.contains('bad'), false)
    assert.equal(store.value.opt, undefined)

    const jsonArea = form.settingControl(['extra', 'cfg'], 'cfg', { a: 1 }, '{"a":1}')
    jsonArea.value = '   '
    jsonArea.dispatchEvent({ type: 'change', target: jsonArea })
    assert.equal(jsonArea.value, '')
    assert.equal(jsonArea.classList.contains('bad'), false)
    assert.equal(jsonArea.getAttribute('aria-invalid'), null)
    assert.equal(jsonArea._xaliDirty, false)
    assert.equal(store.value.extra?.cfg, undefined)
  })
})

test('Menu + New and connect-time new menus require overwrite confirmation on first save and persist origin across draft restore', async () => {
  const puts = []
  let remoteMenus = ['home', 'shop']
  await withMenuEnv({
    fetchHandler: async (url, opts) => {
      if (url.endsWith('/v1/info')) return { ok: true, status: 200, json: async () => ({ owner: 'Op', menus: remoteMenus }) }
      if (opts?.method === 'PUT') {
        puts.push(url)
        return { ok: true, status: 200, json: async () => ({ problems: [] }) }
      }
      return { ok: true, status: 200, json: async () => ({}) }
    },
  }, async ({ doc, body, storage }) => {
    const server = new Server('https://srv.example.com', 'tok')
    const { app, store } = makeMenuTestApp(doc, { server, name: 'home', menu: { title: 'Home', size: 27, items: {} }, menuNames: ['home'] })

    // 1. + New 'shop' when cached list is stale -> sets _draftOrigin = 'new' and prompts Overwrite on save.
    const cp = app.createMenu()
    await Promise.resolve()
    body.find((el) => el.tagName === 'INPUT' && el.classList.contains('modal-input')).value = 'shop'
    body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Create').click()
    await cp
    assert.equal(app.name, 'shop')
    assert.equal(app._draftOrigin, 'new')
    app._persistDraft()
    assert.equal(readWriterDraft(storage, 'tab-alpha')?.source, 'new')

    const sp1 = app.save()
    await new Promise((r) => setTimeout(r, 10))
    assert.match(body.allText(), /Overwrite 'shop'\?/)
    body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Cancel').click()
    assert.equal(await sp1, false)
    assert.equal(puts.length, 0)

    // 2. Restoring the 'new' draft preserves the 'new' origin and prompts on first save; subsequent save skips prompt.
    app.savedDraft = readDraft()
    app.menuNames = ['home']
    remoteMenus = ['home']
    app.name = 'home'
    store.load({ title: 'Home', size: 27, items: {} })
    const rp = app.restoreSavedDraft()
    await Promise.resolve()
    assert.match(body.allText(), /new unsaved menu/)
    body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Restore Draft').click()
    await rp
    assert.equal(app._draftOrigin, 'new')
    const sp2 = app.save()
    await new Promise((r) => setTimeout(r, 10))
    assert.match(body.allText(), /Save 'shop' to this server\?/)
    body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Save').click()
    assert.equal(await sp2, true)
    assert.equal(puts.length, 1)
    assert.equal(app._draftOrigin, null)

    store.set(['title'], 'Shop v2')
    assert.equal(await app.save(), true)
    assert.equal(puts.length, 2)

    // 3. Connect-time creation of a missing requested menu also marks _draftOrigin = 'new'.
    remoteMenus = ['home']
    await app.loadHash({ server: 'https://srv2.example.com', token: 't2', menu: 'fresh' })
    assert.equal(app.name, 'fresh')
    assert.equal(app._draftOrigin, 'new')
  })
})

test('Menu pack lifecycle, presence backoff, reconnect, catalog staging, and Server.pack errors', async (t) => {
  await t.test('PackPanel recovers metadata on same-format version switches after failure or supersession', async () => {
    const prevLoad = Pack.load
    const prevAssets = services.assets
    const prevVersion = services.version
    const prevTextPre = services.text.preprocess
    const prevIconPack = iconSettings.pack
    await withMenuEnv({}, async () => {
      try {
        let fmt = 75
        let failIdx = false
        let deferIdx = false
        let releaseIdx = null
        const pack = {
          label: 'p.zip',
          get packFormat() { return fmt },
          dispose() {},
          fontKeys: () => ['minecraft:default'],
          glyphFontIndex: () => {
            if (failIdx) throw new Error('temp idx fail')
            if (deferIdx) return new Promise((r) => { releaseIdx = () => r(new Map([['F4', 'minecraft:default']])) })
            return new Map([[`F${fmt}`, 'minecraft:default']])
          },
          summary: async () => ({ namespaces: ['minecraft'], fonts: 1, bitmaps: 1, packFormat: fmt, overlays: 1 }),
          setPackFormat: async (next) => { if (next === fmt) return false; fmt = next; return true },
        }
        const fakeApp = { known: null, server: null, serverInfo: {}, draw() {}, loadKnownItems() {} }
        const panel = new PackPanel(fakeApp)
        configure(null, '1.21.11')
        Pack.load = async () => pack
        assert.equal(await panel.setPack(new Blob([1]), 'p.zip'), true)
        assert.equal(panel.packMetaFormat, 75)

        failIdx = true
        await panel.applyVersion('1.14.4')
        assert.equal(panel.packMetaFormat, 75)
        assert.match(panel.message, /temp idx fail/)
        failIdx = false
        await panel.applyVersion('1.13.2')
        assert.equal(panel.packMetaFormat, 4)
        assert.equal(panel.message, '')

        await panel.applyVersion('1.16.5')
        deferIdx = true
        const pFirst = panel.applyVersion('1.14.4')
        await Promise.resolve()
        await Promise.resolve()
        deferIdx = false
        await panel.applyVersion('1.13.2')
        releaseIdx?.()
        await pFirst
        assert.equal(panel.packMetaFormat, 4)
        assert.equal(panel.fontIndex.found.get('F4'), 'minecraft:default')
      } finally {
        Pack.load = prevLoad; services.assets = prevAssets; services.version = prevVersion
        services.text.preprocess = prevTextPre; iconSettings.pack = prevIconPack
      }
    })
  })

  await t.test('PackPanel.discover() stages glyphs with pack install, guards stale sequence, and emits terminal errors', async () => {
    const prevLoad = Pack.load
    const prevFetch = globalThis.fetch
    const prevIconPack = iconSettings.pack
    await withMenuEnv({}, async () => {
      try {
        const fakeApp = { known: null, server: null, serverInfo: {}, draw() {}, loadKnownItems() {} }
        const panel = new PackPanel(fakeApp)
        const basePack = { label: 'old', packFormat: 75, dispose() {}, fontKeys: () => ['minecraft:default'], glyphFontIndex: () => new Map(), summary: async () => ({ namespaces: [], fonts: 1, bitmaps: 0, packFormat: 75, overlays: 0 }) }
        panel.pack = basePack
        panel.setCatalog([{ name: 'old', char: 'O', font: 'minecraft:default', plugin: 'nexo' }])

        // Failed replacement ZIP must keep previous catalog paired with previous pack.
        Pack.load = async () => { throw new Error('corrupt new zip') }
        fakeApp.server = {
          glyphs: async () => [{ name: 'new', char: 'N', font: 'minecraft:default', plugin: 'nexo' }],
          packFile: async () => new Blob([9]),
        }
        assert.equal(await panel.discover(), false)
        assert.equal(panel.lastDiscoverOutcome, 'error')
        assert.equal(panel.catalog[0]?.name, 'old')

        // Superseded glyphs (resolved and rejected) cannot overwrite newer catalog when server has no pack.
        let resA, rejC
        let glyphCall = 0
        fakeApp.server = {
          glyphs: () => {
            glyphCall++
            if (glyphCall === 1) return new Promise((r) => { resA = r })
            if (glyphCall === 2) return Promise.resolve([{ name: 'new', char: 'N', font: 'minecraft:default', plugin: 'nexo' }])
            if (glyphCall === 3) return new Promise((_r, j) => { rejC = j })
            return Promise.resolve([{ name: 'newest', char: 'M', font: 'minecraft:default', plugin: 'nexo' }])
          },
          packFile: async () => null,
        }
        const dA = panel.discover()
        await panel.discover()
        assert.equal(panel.lastDiscoverOutcome, 'empty')
        assert.equal(panel.catalog[0]?.name, 'new')
        resA([{ name: 'stale', char: 'S', font: 'minecraft:default', plugin: 'nexo' }])
        await dA
        assert.equal(panel.catalog[0]?.name, 'new')

        const dC = panel.discover()
        await panel.discover()
        rejC(new Error('stale fail'))
        await dC
        assert.equal(panel.catalog[0]?.name, 'newest')

        // Terminal diagnostics on direct server failure and dual-source failure.
        fakeApp.serverInfo = {}
        fakeApp.server = { glyphs: async () => [], packFile: async () => { throw new Error('net down') } }
        assert.equal(await panel.discover(), false)
        assert.match(panel.message, /Could not load the server pack: net down/)

        globalThis.fetch = async () => { throw new Error('cdn 502') }
        fakeApp.serverInfo = { packUrl: 'https://cdn.example.com/p.zip' }
        fakeApp.server = { glyphs: async () => [], packFile: async () => { throw new Error('srv 503') } }
        assert.equal(await panel.discover(), false)
        assert.match(panel.message, /cdn 502/)
        assert.match(panel.message, /srv 503/)
        assert.doesNotMatch(panel.message, /trying the server instead/)
      } finally {
        Pack.load = prevLoad; globalThis.fetch = prevFetch; iconSettings.pack = prevIconPack
      }
    })
  })

  await t.test('syncPresence backoff, JSON null clearing, and retryConnection preserve installed pack identity', async () => {
    const prevNow = Date.now
    try {
      let now = 10_000
      Date.now = () => now
      let discoverResult = false
      let reloadCalls = 0
      let lastReloadPromise = Promise.resolve()
      let lastSeenServerInfo = null
      const panel = {
        message: '',
        lastDiscoverOutcome: null,
        discover: async () => {
          reloadCalls++
          lastSeenServerInfo = { ...fakeApp.serverInfo }
          return discoverResult
        },
      }
      let presenceReply = { packRevision: 2, packHash: null, packSize: null, packUrl: 'https://cdn.example.com/v2.zip', peers: [] }
      const fakeApp = {
        pack: panel, known: null, asked: new Set(), packReloading: false, _initialPackPending: false,
        serverInfo: { packRevision: 1, packHash: 'sha1', packSize: 12345, packUrl: null },
        _installedPackInfo: { packRevision: 1, packHash: 'sha1', packSize: 12345, packUrl: null },
        server: {
          presence: async () => presenceReply,
          info: async () => ({ owner: 'Op', menus: [], packRevision: 2, packHash: null, packSize: null, packUrl: 'https://cdn.example.com/v2.zip' }),
        },
        draw() {}, loadKnownItems() {}, resolveItems: async () => {}, findCustomItems: async () => {},
        isSameConnection: () => true, setStatus() {}, refreshHeader() {}, markOffline() {},
        startPresence() {}, editor: { refresh() {} }, tab: 'Pack', clientId: 'c1', name: 'm',
        picked: { item: null, slot: null, area: 'items' },
        reloadServerPack(adv, key) { lastReloadPromise = reloadServerPack(this, adv, key); return lastReloadPromise },
      }
      await syncPresence(fakeApp)
      await lastReloadPromise
      assert.equal(reloadCalls, 1)
      // Explicit JSON null cleared stale packSize/packHash during discovery.
      assert.equal(lastSeenServerInfo.packSize, null)
      assert.equal(lastSeenServerInfo.packHash, null)
      assert.equal(lastSeenServerInfo.packUrl, 'https://cdn.example.com/v2.zip')
      assert.equal(fakeApp._installedPackInfo.packRevision, 1)
      assert.equal(fakeApp.serverInfo.packRevision, 1)

      // Backoff skips retry until 4s elapsed.
      now += 1000
      await syncPresence(fakeApp)
      assert.equal(reloadCalls, 1)

      // retryConnection adopts serverInfo rev 2, keeps installed rev 1, and clears backoff so next presence retries immediately.
      await retryConnection(fakeApp)
      assert.equal(fakeApp.serverInfo.packRevision, 2)
      assert.equal(fakeApp._installedPackInfo.packRevision, 1)
      discoverResult = true
      await syncPresence(fakeApp)
      await lastReloadPromise
      assert.equal(reloadCalls, 2)
      assert.equal(fakeApp._installedPackInfo.packRevision, 2)
    } finally {
      Date.now = prevNow
    }
  })

  await t.test('failed initial loadHash discover() keeps installed pack unset, applies backoff, and retries on presence', async () => {
    const prevNow = Date.now
    let now = 50_000
    Date.now = () => now
    await withMenuEnv({
      fetchHandler: async (url) => {
        if (url.endsWith('/v1/info')) return { ok: true, status: 200, json: async () => ({ owner: 'Op', menus: [], packRevision: 1, packUrl: 'https://cdn.example.com/v1.zip' }) }
        if (url.endsWith('/v1/presence')) return { ok: true, status: 200, json: async () => ({ packRevision: 1, packUrl: 'https://cdn.example.com/v1.zip', peers: [] }) }
        return { ok: true, status: 200, json: async () => ({}) }
      },
    }, async ({ doc }) => {
      try {
        const { app } = makeMenuTestApp(doc, {})
        let discoverCalls = 0
        let lastReload = Promise.resolve()
        app.pack = {
          pack: null,
          message: '',
          lastDiscoverOutcome: null,
          clear() {},
          expand: (t) => t,
          discover: async () => {
            discoverCalls++
            if (discoverCalls === 1) { app.pack.lastDiscoverOutcome = 'error'; app.pack.message = 'boom'; return false }
            app.pack.lastDiscoverOutcome = 'installed'
            return true
          },
        }
        app.reloadServerPack = (adv, key) => { lastReload = reloadServerPack(app, adv, key); return lastReload }
        app.startPresence = () => {}
        await app.loadHash({ server: 'https://srv.example.com', token: 'tok' })
        await Promise.resolve()
        await Promise.resolve()
        assert.equal(discoverCalls, 1)
        assert.equal(app._installedPackInfo.packRevision, -1)
        assert.ok(app._packRetryAfter > now)

        now += 1000
        await syncPresence(app)
        assert.equal(discoverCalls, 1)

        now += 4000
        await syncPresence(app)
        await lastReload
        assert.equal(discoverCalls, 2)
        assert.equal(app._installedPackInfo.packRevision, 1)
      } finally {
        Date.now = prevNow
      }
    })
  })

  await t.test('Server.pack() and RelayServer.pack() return null only on 404/204 and propagate 500', async () => {
    const prevFetch = globalThis.fetch
    try {
      globalThis.fetch = async () => ({ ok: false, status: 404, json: async () => ({}) })
      const srv = new Server('https://srv.example.com', 'tok')
      assert.equal(await srv.pack(), null)

      globalThis.fetch = async () => ({ ok: false, status: 500, json: async () => ({ error: 'disk error' }) })
      await assert.rejects(() => srv.pack(), /disk error/)

      const relay = new RelayServer('https://relay.example.com', Promise.resolve({ session: 's1', key: {} }))
      relay._send = async () => ({ status: 204, type: 'application/octet-stream', body: null, nullBody: true })
      assert.equal(await relay.pack(), null)
      relay._send = async () => ({ status: 500, type: 'application/json', body: new TextEncoder().encode('{"error":"relay 500"}'), nullBody: false })
      await assert.rejects(() => relay.pack(), /relay 500/)
    } finally {
      globalThis.fetch = prevFetch
    }
  })

  await t.test('foodEditor saturationBox and toolEditor rule.speed ignore validity.badInput', async () => {
    const prevIconPack = iconSettings.pack
    const prevImage = globalThis.Image
    globalThis.Image = class { constructor() { this.style = {}; this.className = '' } set src(_) { queueMicrotask(() => this.onerror?.()) } }
    await withMenuEnv({}, async () => {
      try {
        iconSettings.pack = null
        const store = new Store({ food: { nutrition: 4, saturation: 2.5 }, tool: { rules: [{ blocks: ['stone'], speed: 6 }] } })
        const fe = foodEditor(store, ['food'], store.value.food, { material: 'apple' })
        const sat = fe.find((n) => n.getAttribute?.('aria-label') === 'Saturation')
        sat.validity = { badInput: true }
        sat.value = ''
        sat.dispatchEvent({ type: 'input', target: sat })
        assert.equal(store.value.food.saturation, 2.5)

        const te = toolEditor(store, ['tool'], store.value.tool)
        const ruleSpeed = te.find((n) => n.getAttribute?.('aria-label') === 'Speed' && String(n.value) === '6')
        ruleSpeed.validity = { badInput: true }
        ruleSpeed.value = ''
        ruleSpeed.dispatchEvent({ type: 'input', target: ruleSpeed })
        assert.equal(store.value.tool.rules[0].speed, 6)
        await new Promise((r) => setTimeout(r, 10))
      } finally {
        iconSettings.pack = prevIconPack
        if (prevImage !== undefined) globalThis.Image = prevImage
        else delete globalThis.Image
      }
    })
  })

  await t.test('held Menu saves preserve overwrite origin and welcome Start a new menu guards new docs', async () => {
    let held = true
    const puts = []
    await withMenuEnv({
      fetchHandler: async (url, opts) => {
        if (opts?.method === 'PUT') {
          puts.push(url)
          return { ok: true, status: 200, json: async () => ({ problems: [], held, id: held ? 7 : null }) }
        }
        return { ok: true, status: 200, json: async () => ({ menus: ['shop'] }) }
      },
    }, async ({ doc, body }) => {
      const server = new Server('https://srv.example.com', 'tok')
      const { app, store } = makeMenuTestApp(doc, { server, name: 'shop', menu: { title: 'New', size: 27, items: {} }, menuNames: ['shop'] })
      app._draftOrigin = 'new'
      app._draftOriginReason = 'created as a new menu without loading it from the server'
      const p1 = app.save()
      await Promise.resolve()
      body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Overwrite').click()
      assert.equal(await p1, true)
      assert.equal(app._draftOrigin, 'new', 'held save must retain _draftOrigin')

      // Once link stops returning held, second save still requires confirmation, then clears origin.
      held = false
      store.set(['title'], 'New v2')
      const p2 = app.save()
      await Promise.resolve()
      assert.match(body.allText(), /Overwrite 'shop'\?/)
      body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Overwrite').click()
      assert.equal(await p2, true)
      assert.equal(app._draftOrigin, null)

      // Welcome screen "Start a new menu" sets _draftOrigin = 'new' standalone and calls createMenu() when connected.
      let createCalls = 0
      app.createMenu = () => { createCalls++ }
      app.welcome = App.prototype.welcome.bind(app)
      app.welcome().find((el) => el.tagName === 'BUTTON' && el.allText() === 'Start a new menu').click()
      assert.equal(createCalls, 1)

      app.server = null
      app.welcome().find((el) => el.tagName === 'BUTTON' && el.allText() === 'Start a new menu').click()
      assert.equal(app.name, 'new')
      assert.equal(app._draftOrigin, 'new')
    })
  })
})

test('Menu relay 404 pack handling, omitted packRevision backoff, manual pack acknowledge, and partial glyphs failure', async (t) => {
  await t.test('RelayServer.pack() returns null on inner 404 and rethrows outer 404 expired session via createRelayTransport', async () => {
    const relay = new RelayServer('https://relay.example.com', Promise.resolve({ session: 's1', key: {} }))
    let mode = 'inner-404'
    relay._send = createRelayTransport({
      seal: async (_k, _s, _t, payload) => new TextEncoder().encode(JSON.stringify(payload)),
      open: async (_k, _s, _t, bytes) => JSON.parse(new TextDecoder().decode(bytes)),
      fetchFn: async (_url, opts) => {
        const req = JSON.parse(new TextDecoder().decode(opts.body))
        if (mode === 'outer-404') return new Response('gone', { status: 404 })
        const status = mode === 'inner-404' ? 404 : 500
        return new Response(JSON.stringify({ rid: req.rid, status, body: btoa(JSON.stringify({ error: `m${status}` })) }), { status: 200 })
      },
    })
    assert.equal(await relay.pack(), null)
    mode = 'outer-404'
    await assert.rejects(() => relay.pack(), (e) => e.offline === true)
    mode = 'inner-500'
    await assert.rejects(() => relay.pack(), (e) => e.status === 500)
  })

  await t.test('syncPresence() defaults omitted packRevision to 0 so failed initial discover respects backoff', async () => {
    const prevNow = Date.now
    let now = 20_000
    Date.now = () => now
    try {
      let calls = 0
      let lastReload = Promise.resolve()
      const fakeApp = {
        pack: { message: '', lastDiscoverOutcome: null, discover: async () => { calls++; fakeApp.pack.lastDiscoverOutcome = 'error'; return false } },
        known: null, asked: new Set(), packReloading: false, _initialPackPending: false,
        serverInfo: { packHash: 'h1' },
        _installedPackInfo: { packRevision: -1, packHash: null, packSize: null, packUrl: null },
        _packRetryTarget: '0|h1|',
        _packRetryCount: 1,
        _packRetryAfter: now + 4000,
        server: { presence: async () => ({ packHash: 'h1', peers: [] }) },
        draw() {}, loadKnownItems() {}, resolveItems: async () => {}, findCustomItems: async () => {},
        isSameConnection: () => true, setStatus() {}, refreshHeader() {},
        editor: { refresh() {} }, tab: 'Pack', clientId: 'c1', name: 'm', picked: { item: null, slot: null, area: 'items' },
        reloadServerPack(adv, key) { lastReload = reloadServerPack(this, adv, key); return lastReload },
      }
      now += 500
      await syncPresence(fakeApp)
      now += 500
      await syncPresence(fakeApp)
      assert.equal(calls, 0, 'omitted packRevision must not bypass initial 4s backoff')
      now += 3500
      await syncPresence(fakeApp)
      await lastReload
      assert.equal(calls, 1)
    } finally {
      Date.now = prevNow
    }
  })

  await t.test('manual Pack-tab file load acknowledges server pack info and Use the server pack calls reloadServerPack', async () => {
    const prevLoad = Pack.load
    const prevIconPack = iconSettings.pack
    await withMenuEnv({}, async () => {
      try {
        let reloadCalls = 0
        const srv = { glyphs: async () => [], packFile: async () => null }
        const fakeApp = {
          known: null, server: srv, _connectGen: 1, serverInfo: { packRevision: 3, packHash: 'h3' },
          _installedPackInfo: { packRevision: -1, packHash: null, packSize: null, packUrl: null },
          _packRetryTarget: '3|h3|', _packRetryCount: 2, _packRetryAfter: 999999,
          draw() {}, loadKnownItems() {},
          reloadServerPack() { reloadCalls++; return Promise.resolve(false) },
          acknowledgePackInfo() { acknowledgePackInfo(this) },
        }
        const panel = new PackPanel(fakeApp)
        Pack.load = async (_b, label) => ({
          label, packFormat: 75, dispose() {}, fontKeys: () => ['minecraft:default'],
          glyphFontIndex: () => new Map(),
          summary: async () => ({ namespaces: [], fonts: 0, bitmaps: 0, packFormat: 75, overlays: 0 }),
        })
        const loader = panel.loader()
        const fileInput = loader.find((n) => n.tagName === 'INPUT' && n.type === 'file')
        fileInput.files = [{ name: 'local.zip' }]
        fileInput.dispatchEvent({ type: 'change', target: fileInput })
        await new Promise((r) => setTimeout(r, 10))
        assert.equal(fakeApp._installedPackInfo.packRevision, 3)
        assert.equal(fakeApp._packRetryCount, 0)

        loader.find((n) => n.tagName === 'BUTTON' && n.allText() === 'Use the server pack').click()
        assert.equal(reloadCalls, 1)
      } finally {
        Pack.load = prevLoad; iconSettings.pack = prevIconPack
      }
    })
  })

  await t.test('discover() clears stale catalog and warns when glyphs() fails while a replacement pack installs', async () => {
    const prevLoad = Pack.load
    const prevIconPack = iconSettings.pack
    await withMenuEnv({}, async () => {
      try {
        const statuses = []
        const fakeApp = {
          known: null, asked: new Set(), packReloading: false, serverInfo: { packRevision: 1 },
          server: {
            glyphs: async () => { throw new Error('glyph endpoint down') },
            packFile: async () => new Blob([1, 2]),
          },
          draw() {}, loadKnownItems() {}, resolveItems: async () => {}, findCustomItems: async () => {},
          isSameConnection: () => true, setStatus: (text, bad = false) => statuses.push({ text, bad }),
        }
        const panel = new PackPanel(fakeApp)
        fakeApp.pack = panel
        panel.setCatalog([{ name: 'old', char: 'O', font: 'minecraft:default', plugin: 'nexo' }])
        Pack.load = async (_b, label) => ({
          label, packFormat: 75, dispose() {}, fontKeys: () => ['minecraft:default'],
          glyphFontIndex: () => new Map(),
          summary: async () => ({ namespaces: [], fonts: 0, bitmaps: 0, packFormat: 75, overlays: 0 }),
        })
        assert.equal(await reloadServerPack(fakeApp), true)
        assert.equal(panel.catalog.length, 0)
        assert.match(panel.message, /plugin glyph list could not be loaded/)
        assert.equal(statuses.at(-1)?.bad, true)
        assert.match(statuses.at(-1)?.text ?? '', /plugin glyph list could not be loaded/)
      } finally {
        Pack.load = prevLoad; iconSettings.pack = prevIconPack
      }
    })
  })
})

test('Menu reloadServerPack vs manual Pack-tab load and preemption', async (t) => {
  await t.test('manual file load aborting an in-flight reload preserves status, acknowledges rev 3, and stops presence re-reload', async () => {
    const prevLoad = Pack.load
    const prevIconPack = iconSettings.pack
    await withMenuEnv({}, async () => {
      try {
        let releaseGlyphs = null
        let reloadCalls = 0
        let presenceReply = { packRevision: 3, packHash: 'h3', peers: [] }
        const statuses = []
        const fakeApp = {
          known: null, asked: new Set(), packReloading: false, _initialPackPending: false, _connectGen: 1,
          serverInfo: { packRevision: 2, packHash: 'h2' },
          _installedPackInfo: { packRevision: 2, packHash: 'h2', packSize: null, packUrl: null },
          _latestPackInfo: { packRevision: 2, packHash: 'h2', packSize: null, packUrl: null },
          server: {
            glyphs: () => new Promise((r) => { releaseGlyphs = () => r([]) }),
            packFile: async () => null,
            presence: async () => presenceReply,
          },
          draw() {}, loadKnownItems() {}, resolveItems: async () => {}, findCustomItems: async () => {},
          isSameConnection: () => true, setStatus: (text, bad = false) => statuses.push({ text, bad }),
          refreshHeader() {}, editor: { refresh() {} }, tab: 'Pack', clientId: 'c1', name: 'm',
          picked: { item: null, slot: null, area: 'items' },
          acknowledgePackInfo() { acknowledgePackInfo(this) },
          reloadServerPack(adv, key) { reloadCalls++; return reloadServerPack(this, adv, key) },
        }
        const panel = new PackPanel(fakeApp)
        fakeApp.pack = panel
        let releasePackLoad = null
        Pack.load = (_b, label) => new Promise((r) => {
          releasePackLoad = () => r({
            label, packFormat: 75, dispose() {}, fontKeys: () => ['minecraft:default'],
            glyphFontIndex: () => new Map(),
            summary: async () => ({ namespaces: [], fonts: 0, bitmaps: 0, packFormat: 75, overlays: 0 }),
          })
        })

        // Start automatic reload for rev 3; while awaiting glyphs(), user picks a local .zip.
        const autoP = reloadServerPack(fakeApp, { packRevision: 3, packHash: 'h3' }, '3|h3|')
        await Promise.resolve()
        const loader = panel.loader()
        const fileInput = loader.find((n) => n.tagName === 'INPUT' && n.type === 'file')
        fileInput.files = [{ name: 'manual.zip' }]
        fileInput.dispatchEvent({ type: 'change', target: fileInput })
        await Promise.resolve()

        // Auto reload resumes and sees itself aborted; must NOT stamp an error or 'Reading the pack…'.
        releaseGlyphs()
        assert.equal(await autoP, false)
        assert.equal(statuses.some((s) => s.bad || s.text === 'Reading the pack…' || s.text.includes('No replacement')), false)

        // Manual pack finishes; must acknowledge rev 3 via _latestPackInfo (not rolled-back rev 2).
        releasePackLoad()
        await new Promise((r) => setTimeout(r, 15))
        assert.equal(fakeApp._installedPackInfo.packRevision, 3)
        assert.equal(fakeApp._installedPackInfo.packHash, 'h3')

        // Subsequent presence with rev 3 (and with omitted pack fields) must NOT re-trigger reloadServerPack.
        await syncPresence(fakeApp)
        presenceReply = { peers: [] }
        await syncPresence(fakeApp)
        assert.equal(reloadCalls, 0)
      } finally {
        Pack.load = prevLoad; iconSettings.pack = prevIconPack
      }
    })
  })

  await t.test('manual reloadServerPack preempts hung auto reload, uses manual status, and targets latest advertised packInfo', async () => {
    await withMenuEnv({}, async () => {
      const statuses = []
      const seenRevs = []
      const resolvers = []
      const fakeApp = {
        known: null, asked: new Set(), packReloading: false, _connectGen: 1,
        serverInfo: { packRevision: 2, packHash: 'h2', packUrl: 'https://cdn.example/v2.zip' },
        _installedPackInfo: { packRevision: 2, packHash: 'h2', packSize: null, packUrl: 'https://cdn.example/v2.zip' },
        _latestPackInfo: { packRevision: 2, packHash: 'h2', packSize: null, packUrl: 'https://cdn.example/v2.zip' },
        server: {},
        pack: {
          message: '',
          lastDiscoverOutcome: null,
          discover() {
            seenRevs.push(fakeApp.serverInfo.packRevision)
            return new Promise((r) => resolvers.push(r))
          },
        },
        draw() {}, loadKnownItems() {}, resolveItems: async () => {}, findCustomItems: async () => {},
        isSameConnection: () => true, setStatus: (text, bad = false) => statuses.push({ text, bad }),
      }

      // First: auto reload rev 3 fails -> serverInfo rolls back to rev 2 while _latestPackInfo stays rev 3.
      const failP = reloadServerPack(fakeApp, { packRevision: 3, packHash: 'h3', packUrl: 'https://cdn.example/v3.zip' }, '3|h3|https://cdn.example/v3.zip')
      fakeApp.pack.lastDiscoverOutcome = 'error'
      resolvers.shift()(false)
      assert.equal(await failP, false)
      assert.equal(fakeApp.serverInfo.packRevision, 2)

      // Next: auto reload rev 4 hangs; manual click preempts it with 'Loading resource pack from server…'.
      const autoP = reloadServerPack(fakeApp, { packRevision: 4, packHash: 'h4', packUrl: 'https://cdn.example/v4.zip' }, '4|h4|https://cdn.example/v4.zip')
      const resolveAuto = resolvers.shift()
      const manualP = reloadServerPack(fakeApp)
      const resolveManual = resolvers.shift()
      assert.equal(statuses.at(-1)?.text, 'Loading resource pack from server…')

      // Superseded auto reload settles early: must NOT clear packReloading or overwrite status.
      const statusCountBefore = statuses.length
      fakeApp.pack.lastDiscoverOutcome = 'aborted'
      resolveAuto(false)
      assert.equal(await autoP, false)
      assert.equal(fakeApp.packReloading, true)
      assert.equal(statuses.length, statusCountBefore)

      // Winning manual reload finishes: clears packReloading and installs rev 4.
      fakeApp.pack.lastDiscoverOutcome = 'installed'
      resolveManual(true)
      assert.equal(await manualP, true)
      assert.equal(fakeApp.packReloading, false)
      assert.equal(fakeApp._installedPackInfo.packRevision, 4)
      assert.deepEqual(seenRevs, [3, 4, 4])

      // Also verify manual reload after a failed auto-reload (idle) picks up _latestPackInfo (rev 5), not rolled-back rev 4.
      const fail5 = reloadServerPack(fakeApp, { packRevision: 5, packHash: 'h5', packUrl: 'https://cdn.example/v5.zip' }, '5|h5|https://cdn.example/v5.zip')
      fakeApp.pack.lastDiscoverOutcome = 'error'
      resolvers.shift()(false)
      await fail5
      assert.equal(fakeApp.serverInfo.packRevision, 4)
      const manual5 = reloadServerPack(fakeApp)
      fakeApp.pack.lastDiscoverOutcome = 'installed'
      resolvers.shift()(true)
      assert.equal(await manual5, true)
      assert.equal(seenRevs.at(-1), 5)
      assert.equal(fakeApp._installedPackInfo.packRevision, 5)
    })
  })
})

test('Menu failed preempting reload rollback/backoff and post-discover manual pack load', async (t) => {
  await t.test('failed preempting manual reload restores pre-auto serverInfo, records backoff, and clears _initialPackPending', async () => {
    const prevNow = Date.now
    Date.now = () => 50_000
    try {
      const resolvers = []
      let presenceReloads = 0
      const fakeApp = {
        known: null, asked: new Set(), packReloading: false, _initialPackPending: true, _connectGen: 1,
        serverInfo: { packRevision: 2, packHash: 'h2' },
        _installedPackInfo: { packRevision: 2, packHash: 'h2', packSize: null, packUrl: null },
        _latestPackInfo: { packRevision: 2, packHash: 'h2', packSize: null, packUrl: null },
        server: { presence: async () => ({ packRevision: 4, packHash: 'h4', peers: [] }) },
        pack: {
          message: '',
          lastDiscoverOutcome: null,
          discover: () => new Promise((r) => resolvers.push(r)),
        },
        draw() {}, loadKnownItems() {}, resolveItems: async () => {}, findCustomItems: async () => {},
        isSameConnection: () => true, setStatus() {}, refreshHeader() {},
        editor: { refresh() {} }, tab: 'Pack', clientId: 'c1', name: 'm',
        picked: { item: null, slot: null, area: 'items' },
        reloadServerPack(adv, key) { presenceReloads++; return reloadServerPack(this, adv, key) },
      }

      const autoP = reloadServerPack(fakeApp, { packRevision: 4, packHash: 'h4' }, '4|h4|')
      const resolveAuto = resolvers.shift()
      const manualP = reloadServerPack(fakeApp)
      const resolveManual = resolvers.shift()
      assert.equal(fakeApp._initialPackPending, false)

      fakeApp.pack.lastDiscoverOutcome = 'error'
      resolveManual(false)
      assert.equal(await manualP, false)
      assert.equal(fakeApp.serverInfo.packRevision, 2)
      assert.equal(fakeApp._packRetryTarget, '4|h4|')

      // Superseded auto reload settles afterwards without disturbing serverInfo.
      resolveAuto(false)
      await autoP
      assert.equal(fakeApp.serverInfo.packRevision, 2)

      // Immediate syncPresence must respect backoff recorded by the failed manual reload.
      await syncPresence(fakeApp)
      assert.equal(presenceReloads, 0)
    } finally {
      Date.now = prevNow
    }
  })

  await t.test('manual setPack starting after discover() during resolveItems() is not stamped as error status', async () => {
    const prevLoad = Pack.load
    const prevIconPack = iconSettings.pack
    await withMenuEnv({}, async () => {
      try {
        let releaseResolve = null
        let releaseManualPack = null
        const statuses = []
        const fakeApp = {
          known: null, asked: new Set(), packReloading: false, _connectGen: 1,
          serverInfo: { packRevision: 2, packHash: 'h2' },
          _installedPackInfo: { packRevision: 2, packHash: 'h2', packSize: null, packUrl: null },
          _latestPackInfo: { packRevision: 2, packHash: 'h2', packSize: null, packUrl: null },
          server: { glyphs: async () => [], packFile: async () => new Blob([1]) },
          draw() {}, loadKnownItems() {}, findCustomItems: async () => {},
          resolveItems: () => new Promise((r) => { releaseResolve = r }),
          isSameConnection: () => true, setStatus: (text, bad = false) => statuses.push({ text, bad }),
        }
        const panel = new PackPanel(fakeApp)
        fakeApp.pack = panel
        Pack.load = (_b, label) => {
          const fake = {
            label, packFormat: 75, dispose() {}, fontKeys: () => ['minecraft:default'],
            glyphFontIndex: () => new Map(),
            summary: async () => ({ namespaces: [], fonts: 0, bitmaps: 0, packFormat: 75, overlays: 0 }),
          }
          if (label === 'manual.zip') return new Promise((r) => { releaseManualPack = () => r(fake) })
          return Promise.resolve(fake)
        }

        const reloadP = reloadServerPack(fakeApp, { packRevision: 3, packHash: 'h3' }, '3|h3|')
        await new Promise((r) => setTimeout(r, 10))
        assert.equal(typeof releaseResolve, 'function')

        // Manual pack starts after discover() settled, while reloadServerPack awaits resolveItems().
        const manualP = panel.setPack(new Blob([2]), 'manual.zip')
        await Promise.resolve()
        releaseResolve()
        await reloadP
        releaseManualPack()
        assert.equal(await manualP, true)

        assert.equal(fakeApp.packReloading, false)
        assert.equal(statuses.some((s) => s.bad || s.text === 'Reading the pack…'), false)
      } finally {
        Pack.load = prevLoad; iconSettings.pack = prevIconPack
      }
    })
  })
})

test('Menu manual reloadServerPack stamps snapshotted nextPackInfo when presence bumps _latestPackInfo mid-download', async () => {
  const loadedRevs = []
  let releaseDiscover = null
  let autoReloads = 0
  const fakeApp = {
    known: null, asked: new Set(), packReloading: false, _initialPackPending: false, _connectGen: 1,
    serverInfo: { packRevision: 2, packHash: 'h2' },
    _installedPackInfo: { packRevision: 2, packHash: 'h2', packSize: null, packUrl: null },
    _latestPackInfo: { packRevision: 3, packHash: 'h3', packSize: null, packUrl: null },
    server: { presence: async () => ({ packRevision: 4, packHash: 'h4', peers: [] }) },
    pack: {
      message: '',
      lastDiscoverOutcome: null,
      discover() {
        loadedRevs.push(fakeApp.serverInfo.packRevision)
        return new Promise((r) => { releaseDiscover = r })
      },
    },
    draw() {}, loadKnownItems() {}, resolveItems: async () => {}, findCustomItems: async () => {},
    isSameConnection: () => true, setStatus() {}, refreshHeader() {},
    editor: { refresh() {} }, tab: 'Pack', clientId: 'c1', name: 'm',
    picked: { item: null, slot: null, area: 'items' },
    reloadServerPack(adv, key) { autoReloads++; return reloadServerPack(this, adv, key) },
  }

  const manualP = reloadServerPack(fakeApp)
  await Promise.resolve()
  assert.deepEqual(loadedRevs, [3])

  // Presence advertises rev 4 while manual reload is still downloading rev 3.
  await syncPresence(fakeApp)
  assert.equal(fakeApp._latestPackInfo.packRevision, 4)
  assert.equal(autoReloads, 0)

  fakeApp.pack.lastDiscoverOutcome = 'installed'
  releaseDiscover(true)
  assert.equal(await manualP, true)
  assert.equal(fakeApp._installedPackInfo.packRevision, 3)

  // Next presence tick must trigger auto-reload for rev 4.
  await syncPresence(fakeApp)
  assert.equal(autoReloads, 1)
  fakeApp.pack.lastDiscoverOutcome = 'installed'
  releaseDiscover(true)
  await new Promise((r) => setTimeout(r, 10))
  assert.equal(fakeApp._installedPackInfo.packRevision, 4)
})

test('Menu PackPanel.clear() aborts an in-flight hosted pack download and clears the controller on settlement', async () => {
  const realFetch = globalThis.fetch
  let aborted = false
  let mode = 'hang'
  globalThis.fetch = (_url, opts) => {
    if (mode === 'fail') {
      return Promise.resolve({ ok: false, status: 500, headers: new Headers(), body: { cancel: async () => {} } })
    }
    return new Promise((_resolve, reject) => {
      opts.signal.addEventListener('abort', () => {
        aborted = true
        reject(Object.assign(new Error('superseded'), { name: 'AbortError' }))
      })
    })
  }
  try {
    const server = { glyphs: async () => [], packFile: async () => null }
    const fakeApp = {
      server,
      serverInfo: { packUrl: 'https://cdn.example.com/pack.zip' },
      draw() {},
      loadKnownItems() {},
    }
    const panel = new PackPanel(fakeApp)
    const p = panel.discover()
    await new Promise((r) => setTimeout(r, 10))
    assert.ok(panel._downloadAbort, 'active hosted download should hold an AbortController')
    panel.clear()
    assert.equal(await p, false)
    assert.equal(aborted, true, 'PackPanel.clear() must abort the in-flight hosted pack download')
    assert.equal(panel._downloadAbort, null)

    // When a download settles on its own, _downloadAbort must be cleared rather than retained.
    mode = 'fail'
    assert.equal(await panel.discover(), false)
    assert.equal(panel._downloadAbort, null, 'settled download must release its AbortController')
  } finally {
    globalThis.fetch = realFetch
  }
})

test('Menu Server tags HTTP 504 with status, offline, and timeout, and banner distinguishes timeout from disconnect', async () => {
  const realFetch = globalThis.fetch
  globalThis.fetch = async () => ({
    ok: false,
    status: 504,
    json: async () => ({ error: 'gateway timed out' }),
  })
  try {
    const srv = new Server('https://srv.example.com', 'tok')
    await assert.rejects(
      () => srv.request('/info'),
      (err) => err.status === 504 && err.offline === true && err.timeout === true && err.message === 'gateway timed out',
    )
    // Also exercise the non-ok Response branch inside Server.pack() (used when a subclass overrides request()).
    const fakeSub = new Server('https://srv.example.com', 'tok')
    fakeSub.request = async () => ({ ok: false, status: 504, json: async () => ({ error: 'pack gateway timeout' }) })
    await assert.rejects(
      () => fakeSub.pack(),
      (err) => err.status === 504 && err.offline === true && err.timeout === true && err.message === 'pack gateway timeout',
    )
  } finally {
    globalThis.fetch = realFetch
  }

  let failPut504 = true
  await withMenuEnv({
    fetchHandler: async (url, opts) => {
      if (url.endsWith('/v1/info')) {
        return { ok: true, status: 200, json: async () => ({ owner: 'Admin', menus: ['shop'], autoReload: true }) }
      }
      if (url.endsWith('/v1/menus/shop') && (!opts?.method || opts.method === 'GET')) {
        return { ok: true, status: 200, text: async () => JSON.stringify({ menu: { title: 'Shop', size: 27, items: {} } }) }
      }
      if (url.endsWith('/v1/menus/shop') && opts?.method === 'PUT') {
        if (failPut504) return { ok: false, status: 504, json: async () => ({ error: 'gateway timed out' }) }
        return { ok: true, status: 200, json: async () => ({ problems: [], reloaded: true }) }
      }
      if (url.endsWith('/v1/glyphs')) return { ok: true, status: 200, json: async () => ({ glyphs: [] }) }
      if (url.endsWith('/v1/registries')) return { ok: true, status: 200, json: async () => ({}) }
      if (url.endsWith('/v1/presence')) return { ok: true, status: 200, json: async () => ({ peers: [] }) }
      return { ok: false, status: 404, json: async () => ({}) }
    },
  }, async ({ root }) => {
    const app = new App(root, SCHEMA)
    app.build()
    app.draw = () => app.refreshHeader()
    try {
      await app.loadHash({ server: 'https://srv.example.com', token: 'tok', menu: 'shop' })
      await app.save()
      assert.equal(app.serverOffline, true)
      assert.equal(app.offlineTimedOut, true)
      assert.ok(app.bannersWrap.allText().includes('Server timed out: gateway timed out'), '504 timeout must render Server timed out banner')

      failPut504 = false
      await app.save()
      assert.equal(app.serverOffline, false)
      assert.equal(app.offlineTimedOut, false)
      assert.ok(!app.bannersWrap.allText().includes('Server timed out:'), 'successful save must clear timeout banner')

      // Opening another menu after a timeout must also clear offline/timeout state and allow presence to resume.
      app.markOffline('gateway timed out', { timeout: true })
      assert.equal(app.serverOffline, true)
      assert.equal(app.offlineTimedOut, true)
      assert.equal(await app.open('shop'), true)
      assert.equal(app.serverOffline, false)
      assert.equal(app.offlineTimedOut, false)
      assert.ok(!app.bannersWrap.allText().includes('Server timed out:'), 'successful open must clear timeout banner')
    } finally {
      app.stopPresence?.()
    }
  })
})
