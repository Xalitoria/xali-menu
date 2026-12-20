import test from 'node:test'
import assert from 'node:assert/strict'
import { Store } from '../src/store.js'
import { RawTab } from '../src/rawTab.js'
import { Form } from '../src/form.js'
import { editorFor } from '../src/editors.js'
import { toolEditor } from '../src/itemeditors.js'
import { pagesView } from '../src/pagesPanel.js'
import { App } from '../src/app.js'
import { EditorTab } from '../src/editorTab.js'
import { Schema } from '../src/schema.js'
import { check, slotCount } from '../src/check.js'
import { clearServerRegistries, registries } from '../src/registry.js'
import { settings as iconSettings } from '../src/shared/icons.js'
import { ItemRenderer } from '../src/shared/itemrender.js'
import { dataLink, fromHash, readFile } from '../src/source.js'
import { compatibilityNotes, simpleFormButtons, stripPrivateUse } from '../src/bedrock.js'
import { bedrockBanner, bedrockFormView } from '../src/bedrockPreview.js'
import { dialogToBedrockForm } from '../src/dialog.js'
import { dialogBanner, dialogView, legacyFallbackView } from '../src/dialogPreview.js'
import { materialPicker } from '../src/picker.js'
import { action as actionSentence, condition as conditionSentence } from '../src/sentences.js'
import { counts as layoutCounts, grid as layoutGrid, paint as layoutPaint } from '../src/layout.js'
import { fillText, previewMenu } from '../src/pages.js'
import { PackPanel } from '../src/panel.js'
import { GlyphBar } from '../src/glyphbar.js'
import { templateOf } from '../src/inline.js'
import { itemPropertyGroup } from '../src/itemMeta.js'
import { services } from '../src/services.js'

test('Store coalesces consecutive quiet edits on the same path into one undo entry', () => {
  const store = new Store({ title: '', size: 27 })
  for (const ch of ['H', 'He', 'Hel', 'Hell', 'Hello']) {
    store.set(['title'], ch, true)
  }
  assert.equal(store.value.title, 'Hello')
  assert.equal(store.undoStack.length, 1)

  // Editing a different path starts a new undo entry
  store.set(['size'], 45, true)
  assert.equal(store.undoStack.length, 2)

  // Non-quiet edit breaks coalescing
  store.set(['title'], 'Hello!', false)
  assert.equal(store.undoStack.length, 3)

  store.undo()
  assert.equal(store.value.title, 'Hello')
  store.undo()
  assert.equal(store.value.size, 27)
  store.undo()
  assert.equal(store.value.title, '')
})

test('Store.remove(path, true) removes quietly without breaking callers', () => {
  const store = new Store({ items: { a: { name: 'x' } } })
  const seen = []
  store.onChange((quiet) => seen.push(quiet))
  store.remove(['items', 'a', 'name'], true)
  assert.equal(store.value.items.a.name, undefined)
  assert.deepEqual(seen, [true])
})

test('RawTab.discard cancels a pending debounced parse timer', () => {
  const store = new Store({ title: 'Ok' })
  const raw = new RawTab({ store, draw() {}, applyRaw() {} })
  let cleared = 0
  const prevClear = globalThis.clearTimeout
  globalThis.clearTimeout = (id) => { if (id) cleared++; prevClear(id) }
  try {
    raw.draft = 'broken = {'
    raw._timer = 42
    raw.discard()
    assert.equal(raw.pending, false)
    assert.equal(raw.note, null)
    assert.equal(raw._timer, 0)
    assert.equal(cleared, 1)
  } finally {
    globalThis.clearTimeout = prevClear
  }
})

function withMiniDom(fn) {
  const docListeners = new Map()
  class El {
    constructor(tag) {
      this.tagName = tag.toUpperCase()
      this.children = []
      this.attrs = new Map()
      this.listeners = new Map()
      this.style = {}
      this.className = ''
      this.value = ''
      this.id = ''
      this.type = ''
      this.hidden = false
      this.disabled = false
      this.readOnly = false
      this.placeholder = ''
      this.title = ''
      this.isConnected = false
      this.parentNode = null
      this._classes = new Set()
      this.classList = {
        add: (...cs) => cs.forEach((c) => this._classes.add(c)),
        remove: (...cs) => cs.forEach((c) => this._classes.delete(c)),
        toggle: (c, f) => (f === undefined ? (this._classes.has(c) ? (this._classes.delete(c), false) : (this._classes.add(c), true)) : (f ? this._classes.add(c) : this._classes.delete(c), Boolean(f))),
        contains: (c) => this._classes.has(c),
      }
    }
    set className(v) { this._className = String(v ?? ''); this._classes = new Set(this._className.split(/\s+/).filter(Boolean)) }
    get className() { return [...this._classes].join(' ') }
    setAttribute(k, v) { this.attrs.set(k, String(v)); if (k === 'class') this.className = v; if (k === 'id') this.id = String(v) }
    getAttribute(k) { return this.attrs.get(k) ?? null }
    removeAttribute(k) { this.attrs.delete(k) }
    hasAttribute(k) { return this.attrs.has(k) }
    append(...nodes) { for (const n of nodes) { if (n && typeof n === 'object') n.parentNode = this; this.children.push(n) } }
    appendChild(n) { this.append(n); return n }
    replaceChildren(...nodes) { this.children = []; this.append(...nodes) }
    remove() { if (this.parentNode) this.parentNode.children = this.parentNode.children.filter((c) => c !== this); this.parentNode = null }
    addEventListener(type, h) { (this.listeners.get(type) ?? this.listeners.set(type, []).get(type)).push(h) }
    removeEventListener(type, h) { const list = this.listeners.get(type); if (list) this.listeners.set(type, list.filter((x) => x !== h)) }
    contains(n) { return n === this || this.children.some((c) => c instanceof El && c.contains(n)) }
    focus() {
      if (doc.activeElement === this) return
      doc.activeElement = this
      this.dispatchEvent?.({ type: 'focus', target: this, preventDefault() {}, stopPropagation() {} })
    }
    getBoundingClientRect() { return { top: 0, left: 0, bottom: 32, right: 120, width: 120, height: 32 } }
    find(pred) {
      for (const c of this.children) {
        if (!(c instanceof El)) continue
        if (pred(c)) return c
        const hit = c.find(pred)
        if (hit) return hit
      }
      return null
    }
    fire(type, evt = {}) {
      const e = { target: this, defaultPrevented: false, preventDefault() { this.defaultPrevented = true }, stopPropagation() {}, ...evt }
      if (type === 'input' && typeof this.oninput === 'function') this.oninput(e)
      for (const h of [...(this.listeners.get(type) ?? [])]) h(e)
      return e
    }
    dispatchEvent(evt) {
      const e = evt && typeof evt === 'object' ? evt : { type: String(evt) }
      if (!e.target) Object.defineProperty(e, 'target', { value: this, configurable: true })
      for (const h of [...(this.listeners.get(e.type) ?? [])]) h(e)
      return !e.defaultPrevented
    }
    matchesPart(part) {
      if (part === '[data-field-key]') return this.attrs.has('data-field-key')
      if (part === '[data-dirty-track="true"]') return this.attrs.get('data-dirty-track') === 'true'
      if (part === 'input.bad') return this.tagName === 'INPUT' && this._classes.has('bad')
      if (part === 'textarea.bad') return this.tagName === 'TEXTAREA' && this._classes.has('bad')
      if (part === 'input[aria-invalid="true"]') return this.tagName === 'INPUT' && this.attrs.get('aria-invalid') === 'true'
      if (part === 'textarea[aria-invalid="true"]') return this.tagName === 'TEXTAREA' && this.attrs.get('aria-invalid') === 'true'
      return false
    }
    querySelectorAll(sel) {
      const parts = String(sel).split(',').map((s) => s.trim()).filter(Boolean)
      const out = []
      const walk = (n) => {
        for (const c of n.children) {
          if (!(c instanceof El)) continue
          if (parts.some((p) => c.matchesPart(p))) out.push(c)
          walk(c)
        }
      }
      walk(this)
      return out
    }
  }
  const body = new El('body')
  body.isConnected = true
  const doc = {
    body,
    activeElement: null,
    createElement: (tag) => new El(tag),
    createTextNode: (text) => String(text),
    addEventListener: (t, h) => (docListeners.get(t) ?? docListeners.set(t, []).get(t)).push(h),
    removeEventListener: (t, h) => { const l = docListeners.get(t); if (l) docListeners.set(t, l.filter((x) => x !== h)) },
  }
  const prevDoc = globalThis.document
  const prevWin = globalThis.window
  const prevNode = globalThis.Node
  globalThis.document = doc
  globalThis.window = { innerHeight: 800, innerWidth: 1200, addEventListener() {}, removeEventListener() {} }
  globalThis.Node = El
  const restore = () => {
    globalThis.document = prevDoc
    globalThis.window = prevWin
    globalThis.Node = prevNode
  }
  try {
    const out = fn(doc)
    if (out && typeof out.then === 'function') return out.finally(restore)
    restore()
    return out
  } catch (err) {
    restore()
    throw err
  }
}

test('Clearing editable form controls removes quietly without triggering a redraw', () => {
  withMiniDom(() => {
    const store = new Store({
      size: 27,
      priority: 5,
      items: { a: { material: 'stone', amount: 3, color: '#ff0000' } },
      setting: 'tools',
      pages: { catalog: { type: 'ext', filter: 'vip' } },
    })
    const quietFlags = []
    store.onChange((quiet) => quietFlags.push(quiet))
    const schema = {
      root: 'Menu',
      variantType: () => null,
      field: () => ({ type: { type: 'Pages' } }),
      fields: () => [],
      type: () => ({}),
    }
    const form = new Form(schema, store)

    const combo = form.registry(['items', 'a', 'material'], 'stone', [['stone', 'Stone']], { key: 'material', compact: true })
    combo.input.value = ''
    combo.input.fire('input')

    const num = form.number({ kind: 'int' }, ['priority'], 5, { key: 'priority' })
    num.value = ''
    num.fire('input')

    const dyn = form.dynamic('int', ['items', 'a', 'amount'], 3, { key: 'amount' })
    dyn.value = ''
    dyn.fire('input')

    const setting = form.settingControl(['setting'], 'setting', 'tools', 'starter')
    setting.value = ''
    setting.fire('input')

    const colorWrap = editorFor({ owner: 'Item', key: 'color' })(store, ['items', 'a', 'color'], '#ff0000')
    const colorText = colorWrap.find((el) => el.tagName === 'INPUT' && el.type === 'text')
    colorText.value = ''
    colorText.fire('input')

    const pagesEl = pagesView({
      store,
      schema,
      form,
      picked: { item: null },
      editor: { popover: null },
      catalogTypes: () => ['ext'],
      catalogSettings: () => ({ filter: 'vip' }),
      draw() {},
    })
    const catInput = pagesEl.find((el) => el.tagName === 'INPUT' && el.placeholder === 'vip')
    catInput.value = ''
    catInput.fire('input')

    assert.deepEqual(quietFlags, [true, true, true, true, true, true])
    assert.equal(store.value.items.a.material, undefined)
    assert.equal(store.value.priority, undefined)
    assert.equal(store.value.items.a.amount, undefined)
    assert.equal(store.value.setting, undefined)
    assert.equal(store.value.items.a.color, undefined)
    assert.equal(store.value.pages.catalog.filter, undefined)
  })
})

test('App.keys ignores already-defaultPrevented Escape so closing a widget does not close a popover', () => {
  let draws = 0
  const fakeApp = Object.assign(Object.create(App.prototype), {
    editor: { popover: { kind: 'dialog' }, drawerOpen: false },
    showProblems: false,
    painting: false,
    placing: false,
    fileMenuOpen: false,
    draw() { draws++ },
  })
  App.prototype.keys.call(fakeApp, { key: 'Escape', defaultPrevented: true })
  assert.deepEqual(fakeApp.editor.popover, { kind: 'dialog' })
  assert.equal(draws, 0)

  App.prototype.keys.call(fakeApp, { key: 'Escape', defaultPrevented: false })
  assert.equal(fakeApp.editor.popover, null)
  assert.equal(draws, 1)
})

test('Schema.load defaults to ./schema.json, allows ?v= cache-busters, and rejects invalid paths', async () => {
  const seen = []
  const prevFetch = globalThis.fetch
  globalThis.fetch = async (url) => {
    seen.push(url)
    return { ok: true, json: async () => ({ root: 'Menu', version: '1.0', types: {}, poly: {} }) }
  }
  try {
    await Schema.load()
    await Schema.load('./schema.json?v=3a07698f')
    await Schema.load('schema.json?v=1.2.3-rc_1')
    assert.deepEqual(seen, ['./schema.json', './schema.json?v=3a07698f', './schema.json?v=1.2.3-rc_1'])
    await assert.rejects(() => Schema.load('../secret.json'), /Invalid schema path/)
    await assert.rejects(() => Schema.load('./schema.json?foo=bar'), /Invalid schema path/)
  } finally {
    globalThis.fetch = prevFetch
  }
})

test('App.save keeps newer edits dirty, ignores stale completions, and serializes saves', async () => {
  const storage = new Map()
  const prevDesc = Object.getOwnPropertyDescriptor(globalThis, 'localStorage')
  Object.defineProperty(globalThis, 'localStorage', {
    configurable: true,
    value: {
      get length() { return storage.size },
      key: (i) => [...storage.keys()][i] ?? null,
      getItem: (k) => storage.get(k) ?? null,
      setItem: (k, v) => storage.set(k, String(v)),
      removeItem: (k) => storage.delete(k),
    },
  })
  try {
    const store = new Store({ title: 'a', size: 27 })
    store.set(['title'], 'b', true)
    const sent = []
    let resolveFirst
    const server = {
      held: false,
      reloaded: false,
      save(name, value) {
        sent.push({ name, title: value.title })
        if (sent.length === 1) return new Promise((r) => { resolveFirst = () => r([]) })
        return Promise.resolve([])
      },
    }
    const fakeApp = Object.assign(Object.create(App.prototype), {
      server,
      serverInfo: { readOnly: false },
      name: 'main',
      tab: 'Editor',
      raw: { pending: false, applying: false, apply: () => true, discard() { this.discarded = true } },
      store,
      menuNames: ['main'],
      serverProblems: [],
      status: '',
      statusBad: false,
      setStatus(text, bad = false) { this.status = text; this.statusBad = bad },
      flushDraft() { storage.set('xm-draft-test', JSON.stringify(this.store.value)) },
      refreshHeader() {},
      draw() {},
    })
    store.onChange((quiet, meta) => {
      if (!quiet && !meta?.saved) fakeApp.raw.discard()
    })

    const p1 = App.prototype.save.call(fakeApp)
    await Promise.resolve()
    store.set(['title'], 'c', true)
    fakeApp.raw.pending = true
    const p2 = App.prototype.save.call(fakeApp)
    await Promise.resolve()
    // Second save waits in the queue until the first finishes.
    assert.equal(sent.length, 1)
    assert.equal(sent[0].title, 'b')

    resolveFirst()
    await p1
    // First completion only acknowledges 'b', leaving 'c' dirty and preserving the pending raw draft.
    assert.equal(store.dirty, true)
    assert.equal(fakeApp.raw.discarded, undefined)

    await p2
    assert.equal(sent.length, 2)
    assert.equal(sent[1].title, 'c')
    assert.equal(store.dirty, false)

    // Switching menus while a save is in flight ignores the stale completion.
    let resolveStale
    let markStaleStarted
    const staleStarted = new Promise((r) => { markStaleStarted = r })
    fakeApp.server = {
      held: false,
      reloaded: false,
      save: () => {
        markStaleStarted()
        return new Promise((r) => { resolveStale = () => r([{ where: 'stale', message: 'old' }]) })
      },
    }
    store.set(['title'], 'd', true)
    const p3 = App.prototype.save.call(fakeApp)
    await staleStarted
    fakeApp.name = 'other'
    store.load({ title: 'other', size: 27 })
    store.set(['title'], 'other-dirty', true)
    resolveStale()
    assert.equal(await p3, false)
    assert.equal(store.dirty, true)
    assert.deepEqual(fakeApp.serverProblems, [])

    // Download applies Raw text and aborts without calling markSaved when apply fails.
    const badDownloadApp = Object.assign(Object.create(App.prototype), {
      name: 'other',
      tab: 'Raw',
      raw: { pending: true },
      store,
      applyRaw: () => false,
      setStatus() {},
    })
    App.prototype.download.call(badDownloadApp)
    assert.equal(store.dirty, true)
  } finally {
    if (prevDesc) Object.defineProperty(globalThis, 'localStorage', prevDesc)
    else delete globalThis.localStorage
  }
})

test('App.goTo keeps pending Raw draft on Escape and App.build resets lastMenuSelectKey', async () => {
  await withMiniDom(async (doc) => {
    const docListeners = []
    const origAdd = doc.addEventListener
    doc.addEventListener = (t, h, ...r) => { docListeners.push([t, h]); return origAdd.call(doc, t, h, ...r) }
    doc.removeEventListener = (t, h) => {
      const idx = docListeners.findIndex(([et, eh]) => et === t && eh === h)
      if (idx >= 0) docListeners.splice(idx, 1)
    }
    doc.getElementById = () => null

    let discarded = false
    const fakeApp = Object.assign(Object.create(App.prototype), {
      tab: 'Raw',
      raw: { pending: true, discard() { discarded = true; this.pending = false }, note: null },
      inventory: { hideTip() {} },
      applyRaw() { return true },
      draw() {},
    })
    const p = App.prototype.goTo.call(fakeApp, 'Editor')
    const evt = { key: 'Escape', defaultPrevented: false, preventDefault() { this.defaultPrevented = true } }
    for (const [t, h] of [...docListeners]) if (t === 'keydown') h(evt)
    await p
    assert.equal(fakeApp.tab, 'Raw')
    assert.equal(discarded, false)
    assert.equal(fakeApp.raw.pending, true)

    // Verify App.build clears lastMenuSelectKey before populating the recreated select.
    const app = Object.assign(Object.create(App.prototype), {
      root: doc.createElement('div'),
      store: new Store({ title: 'Hi', size: 27 }),
      server: {},
      serverInfo: {},
      name: 'a',
      menuNames: ['a', 'b', 'shop:c'],
      tab: 'Editor',
      raw: { pending: false },
      status: '',
      statusBad: false,
      peers: [],
      lastMenuSelectKey: 'a|false|a\0b\0shop:c',
      refreshPeers() {},
      refreshBanners() {},
    })
    App.prototype.build.call(app)
    assert.ok(app.menuSelect.children.length > 0, 'rebuilt menuSelect must be populated')

    // Save in Raw tab applies raw text and aborts without sending when parsing fails.
    let savedCalls = 0
    const badRawApp = Object.assign(Object.create(App.prototype), {
      server: { save: async () => { savedCalls++; return [] } },
      serverInfo: {},
      name: 'main',
      tab: 'Raw',
      raw: { pending: true, discard() { throw new Error('must not discard on failed apply') } },
      store: new Store({ title: 'c' }),
      applyRaw: () => false,
      setStatus() {},
    })
    assert.equal(await App.prototype.save.call(badRawApp), false)
    assert.equal(savedCalls, 0)

    // runHistory('undo') preserves pending Raw text when dismissed with Escape.
    const histStore = new Store({ title: 'v1' })
    histStore.set(['title'], 'v2')
    let histDiscarded = false
    const histApp = Object.assign(Object.create(App.prototype), {
      raw: { pending: true, discard() { histDiscarded = true; this.pending = false } },
      store: histStore,
    })
    const hp = App.prototype.runHistory.call(histApp, 'undo')
    for (const [t, h] of [...docListeners]) if (t === 'keydown') h({ key: 'Escape', defaultPrevented: false, preventDefault() {} })
    await hp
    assert.equal(histDiscarded, false)
    assert.equal(histStore.value.title, 'v2')
    assert.equal(histApp.raw.pending, true)
  })
})

test('Menu check handles items=false and RawTab.apply rolls back on subscriber throw', () => {
  const schema = new Schema({ root: 'Menu', version: '1', types: { Menu: { fields: [] } }, poly: {} })
  const problems = check(schema, { items: false, matrix: { map: { a: 'b' } } })
  assert.ok(problems.some((p) => p.message.includes('not in items')))

  const store = new Store({ title: 'keep', size: 27 })
  store.onChange(() => { throw new Error('checker boom') })
  const raw = new RawTab({ store, draw() {}, applyRaw() {} })
  raw.draft = 'title = "broken"'
  assert.equal(raw.apply(), false)
  assert.equal(store.value.title, 'keep')
  assert.equal(raw.draft, 'title = "broken"')
  assert.equal(raw.note?.bad, true)
})

test('App.loadHash keeps previous server on failed reconnect and clearOwnedDraft preserves other tabs drafts', async () => {
  const storage = new Map()
  const prevStorage = Object.getOwnPropertyDescriptor(globalThis, 'localStorage')
  const prevFetch = globalThis.fetch
  const prevLoc = Object.getOwnPropertyDescriptor(globalThis, 'location')
  Object.defineProperty(globalThis, 'localStorage', {
    configurable: true,
    value: {
      get length() { return storage.size },
      key: (i) => [...storage.keys()][i] ?? null,
      getItem: (k) => storage.get(k) ?? null,
      setItem: (k, v) => storage.set(k, String(v)),
      removeItem: (k) => storage.delete(k),
    },
  })
  Object.defineProperty(globalThis, 'location', {
    configurable: true,
    value: { protocol: 'https:', hostname: 'menu.xali.to', href: 'https://menu.xali.to/' },
  })
  globalThis.fetch = async () => ({ ok: false, status: 500, text: async () => '{"error":"boom"}' })
  try {
    const serverA = { id: 'A', leavePresence() {} }
    const infoA = { owner: 'ownerA', menus: ['a'] }
    const app = {
      server: serverA,
      serverInfo: infoA,
      serverOffline: false,
      clientId: 'tab-a',
      presenceInFlight: false,
      savedDraft: { name: 'other', menu: { title: 'Other' }, writer: 'tab-old', rev: 1 },
      lastWrittenDraft: null,
      store: new Store({ title: 'A', size: 27 }),
      raw: { pending: false },
      setStatus() {},
      markOffline() { this.serverOffline = true },
      stopPresence() {},
      draw() {},
      clearOwnedDraft: App.prototype.clearOwnedDraft,
      _setDraftSaveError: App.prototype._setDraftSaveError,
    }
    await App.prototype.loadHash.call(app, { server: 'https://srv-b.example.com', token: 'tok' })
    assert.equal(app.server, serverA, 'failed reconnect must keep server A installed')
    assert.equal(app.serverInfo, infoA)
    assert.equal(app.serverOffline, false)

    // Untouched or another tab's recovery draft is NOT deleted by clearOwnedDraft.
    storage.set('xm-editor-draft', JSON.stringify({ name: 'other', menu: { title: 'Other' }, writer: 'tab-b', rev: 1 }))
    app.clearOwnedDraft()
    assert.ok(storage.has('xm-editor-draft'))
    app.lastWrittenDraft = { writer: 'tab-a', rev: 1 }
    app.clearOwnedDraft()
    assert.ok(storage.has('xm-editor-draft'), 'tab A must not delete tab B draft')

    // Matching writer + rev IS deleted.
    storage.set('xm-editor-draft', JSON.stringify({ name: 'a', menu: { title: 'A' }, writer: 'tab-a', rev: 2 }))
    app.lastWrittenDraft = { writer: 'tab-a', rev: 2 }
    app.clearOwnedDraft()
    assert.equal(storage.has('xm-editor-draft'), false)
  } finally {
    globalThis.fetch = prevFetch
    if (prevStorage) Object.defineProperty(globalThis, 'localStorage', prevStorage)
    else delete globalThis.localStorage
    if (prevLoc) Object.defineProperty(globalThis, 'location', prevLoc)
    else delete globalThis.location
  }
})

test('App.open re-confirms if user edited while menu GET was pending, and syncPresence recovers after server switch', async () => {
  await withMiniDom(async (doc) => {
    const docListeners = []
    const origAdd = doc.addEventListener
    doc.addEventListener = (t, h, ...r) => { docListeners.push([t, h]); return origAdd.call(doc, t, h, ...r) }
    doc.removeEventListener = (t, h) => {
      const idx = docListeners.findIndex(([et, eh]) => et === t && eh === h)
      if (idx >= 0) docListeners.splice(idx, 1)
    }
    doc.getElementById = () => null

    const store = new Store({ title: 'a', size: 27 })
    let resolveMenu
    let menuStarted
    const menuStartedP = new Promise((r) => { menuStarted = r })
    const server = {
      menu: () => { menuStarted(); return new Promise((r) => { resolveMenu = () => r({ title: 'b', size: 27 }) }) },
      presence: () => Promise.resolve({ peers: [] }),
    }
    const app = Object.assign(Object.create(App.prototype), {
      server,
      name: 'a',
      menuSelect: { value: 'a' },
      store,
      raw: { pending: false, draft: null, discard() { this.pending = false; this.draft = null } },
      setStatus() {},
      notifyPresenceSoon() {},
      draw() {},
      resolveItems() {},
      findCustomItems() {},
      fetchElements() {},
      picked: {},
      tab: 'Editor',
      clientId: 'c1',
      presenceInFlight: false,
    })
    const openP = App.prototype.open.call(app, 'b')
    await menuStartedP
    // Edit while GET is pending.
    store.set(['title'], 'edited-a', true)
    resolveMenu()
    await Promise.resolve()
    // Dismiss the re-confirmation modal with Escape -> keeps 'a' and its edit.
    for (const [t, h] of [...docListeners]) if (t === 'keydown') h({ key: 'Escape', defaultPrevented: false, preventDefault() {} })
    await openP
    assert.equal(app.name, 'a')
    assert.equal(store.value.title, 'edited-a')
    assert.equal(app.menuSelect.value, 'a')

    // Presence in-flight resets on server switch and stale finally does not block next heartbeat.
    let resolveP1
    let p1Started
    const p1StartedP = new Promise((r) => { p1Started = r })
    let p2Calls = 0
    app.server = { presence: () => { p1Started(); return new Promise((r) => { resolveP1 = () => r({ peers: [] }) }) } }
    const sp1 = App.prototype.syncPresence.call(app)
    await p1StartedP
    app.server = { presence: () => { p2Calls++; return Promise.resolve({ peers: [] }) } }
    app.presenceInFlight = false
    app._presenceSeq++
    await App.prototype.syncPresence.call(app)
    assert.equal(p2Calls, 1)
    resolveP1()
    await sp1
    assert.equal(app.presenceInFlight, false)
  })
})

test('Menu failed combined link preserves server A, and stale retry/resolve/registries are ignored', async () => {
  const prevFetch = globalThis.fetch
  const prevLoc = Object.getOwnPropertyDescriptor(globalThis, 'location')
  Object.defineProperty(globalThis, 'location', {
    configurable: true,
    value: { protocol: 'https:', hostname: 'menu.xali.to', href: 'https://menu.xali.to/' },
  })
  globalThis.fetch = async (url) => {
    if (String(url).includes('/v1/info')) return { ok: true, status: 200, text: async () => JSON.stringify({ owner: 'B', menus: ['b'] }) }
    return { ok: false, status: 404, text: async () => '{}' }
  }
  try {
    const serverA = { id: 'A', leavePresence() {} }
    const infoA = { owner: 'A', menus: ['vip'] }
    const app = Object.assign(Object.create(App.prototype), {
      server: serverA,
      serverInfo: infoA,
      menuNames: ['vip'],
      name: 'vip',
      _connectGen: 1,
      store: new Store({ title: 'VIP', size: 27 }),
      raw: { pending: false, draft: null, discard() {} },
      setStatus() {},
      draw() {},
      markOffline() {},
      refreshHeader() {},
      startPresence() {},
    })
    await app.loadHash({ server: 'https://srv-b.example.com', token: 'tok', data: '!!!not-valid-data!!!' })
    assert.equal(app.server, serverA, 'invalid combined #data= must keep server A active')
    assert.equal(app.serverInfo, infoA)

    // Stale retryConnection from server A must not overwrite server B's metadata.
    let resolveRetry
    const retryServerA = { info: () => new Promise((r) => { resolveRetry = () => r({ owner: 'A-stale', menus: ['stale'] }) }) }
    app.server = retryServerA
    const rp = app.retryConnection()
    const serverB = { id: 'B' }
    app.server = serverB
    app._connectGen = 2
    app.serverInfo = { owner: 'B-live', menus: ['live'] }
    app.menuNames = ['live']
    resolveRetry()
    await rp
    assert.equal(app.serverInfo.owner, 'B-live')
    assert.deepEqual(app.menuNames, ['live'])

    // Stale resolveItems and loadServerRegistries must not pollute server B caches.
    iconSettings.resolved.clear()
    let resolveItemsA
    let resolveRegsA
    app.server = {
      resolve: () => new Promise((r) => { resolveItemsA = () => r({ 'nexo:ruby': { material: 'emerald' } }) }),
      colors: async () => [],
      registries: () => new Promise((r) => { resolveRegsA = () => r({ sound: ['stale.sound'] }) }),
    }
    app.asked = new Set()
    app.store.load({ title: 'x', size: 27, items: { r: { material: 'nexo:ruby', slot: 0 } } })
    const ip = app.resolveItems()
    const regp = app.loadServerRegistries()
    app.server = serverB
    app._connectGen = 3
    app.asked.clear()
    iconSettings.resolved.clear()
    clearServerRegistries()
    resolveItemsA()
    resolveRegsA()
    await Promise.all([ip, regp])
    assert.equal(iconSettings.resolved.has('nexo:ruby'), false)
    assert.equal(Boolean(registries.get('sound')?.some(([v]) => v === 'stale.sound')), false)
  } finally {
    globalThis.fetch = prevFetch
    if (prevLoc) Object.defineProperty(globalThis, 'location', prevLoc)
    else delete globalThis.location
  }
})

test('Menu invalid JSON blocks save/goTo, open/loadData return boolean, empty undo keeps raw, and drafts match owner', async () => {
  const storage = new Map()
  const prevStorage = Object.getOwnPropertyDescriptor(globalThis, 'localStorage')
  Object.defineProperty(globalThis, 'localStorage', {
    configurable: true,
    value: {
      get length() { return storage.size },
      key: (i) => [...storage.keys()][i] ?? null,
      getItem: (k) => storage.get(k) ?? null,
      setItem: (k, v) => storage.set(k, String(v)),
      removeItem: (k) => storage.delete(k),
    },
  })
  try {
    await withMiniDom(async (doc) => {
      const docListeners = []
      const origAdd = doc.addEventListener
      doc.addEventListener = (t, h, ...r) => { docListeners.push([t, h]); return origAdd.call(doc, t, h, ...r) }
      doc.removeEventListener = (t, h) => {
        const idx = docListeners.findIndex(([et, eh]) => et === t && eh === h)
        if (idx >= 0) docListeners.splice(idx, 1)
      }
      doc.getElementById = () => null

      const schema = new Schema({
        root: 'Menu',
        version: '1',
        types: {
          Menu: { fields: [{ key: 'title', type: { kind: 'string' }, required: true }, { key: 'items', type: { kind: 'map', of: { kind: 'object', type: 'Item' } } }] },
          Item: { fields: [{ key: 'material', type: { kind: 'string' } }] },
        },
        poly: {},
      })
      const store = new Store({ title: 'ok', size: 27, items: { a: { material: 'stone', slot: 0 } } })
      const form = new Form(schema, store)
      const area = form.json(['items', 'a', 'extra'], { ok: true })
      const view = doc.createElement('section')
      view.append(area)
      let saves = 0
      const app = Object.assign(Object.create(App.prototype), {
        schema,
        store,
        view,
        tab: 'Editor',
        name: 'main',
        server: { url: 'https://srv.example.com', save: async () => { saves++; return [] }, menu: async () => ({ title: 'other', size: 27 }) },
        serverInfo: {},
        menuNames: ['main', 'other'],
        raw: { pending: false, draft: null, discard() { this.pending = false; this.draft = null } },
        picked: { slot: null, item: null, area: 'items' },
        inventory: { hideTip() {} },
        setStatus() {},
        refreshHeader() {},
        draw() {},
        notifyPresenceSoon() {},
        resolveItems() {},
        findCustomItems() {},
        loadKnownItems() {},
        fetchElements() {},
        allProblems() { return [] },
        peersForItem() { return [] },
        pickItem() {},
      })
      area.focus()
      // Untouched non-empty JSON textarea must NOT be flagged dirty.
      assert.equal(app.isFieldDirty(area), false)
      assert.equal(app.hasUnsaved(), false)
      // Invalid JSON marks dirty, blocks save and goTo, and preserves textarea content.
      area.value = '{broken'
      assert.equal(app.isFieldDirty(area), true)
      assert.equal(app.hasUnsaved(), true)
      assert.equal(await app.save(), false)
      assert.equal(saves, 0)
      assert.equal(area.classList.contains('bad'), true)
      await app.goTo('Raw')
      assert.equal(app.tab, 'Editor')

      // open() returns false when canceled, and jumpToPeer does not switch selection.
      const openP = app.open('other')
      for (const [t, h] of [...docListeners]) if (t === 'keydown') h({ key: 'Escape', defaultPrevented: false, preventDefault() {} })
      assert.equal(await openP, false)
      let pickedCalled = false
      app.pickItem = () => { pickedCalled = true }
      const jumpP = app.jumpToPeer({ menu: 'other', item: 'a', self: false })
      for (const [t, h] of [...docListeners]) if (t === 'keydown') h({ key: 'Escape', defaultPrevented: false, preventDefault() {} })
      await jumpP
      assert.equal(pickedCalled, false)

      // Empty undo stack must not discard pending Raw text.
      area.value = area.getAttribute('data-initial-value')
      area.classList.remove('bad')
      area.removeAttribute('aria-invalid')
      area._xaliDirty = false
      app.raw.pending = true
      await app.runHistory('undo')
      assert.equal(app.raw.pending, true)
      app.raw.pending = false

      // Null item in menu.items produces a validation problem and renders safely in EditorTab.itemRow.
      const brokenMenu = { title: 'ok', size: 9, items: { oops: null }, matrix: { map: { x: { toString: 1 } } } }
      const probs = check(schema, brokenMenu)
      assert.ok(probs.some((p) => p.path[0] === 'items' && p.path[1] === 'oops'))
      assert.ok(probs.some((p) => p.path[0] === 'matrix' && p.path[1] === 'map'))
      store.load(brokenMenu)
      assert.deepEqual(app.allItems(), [])
      const editorTab = new EditorTab(app)
      const prevImage = globalThis.Image
      globalThis.Image = class { constructor() { this.style = {} } }
      try {
        assert.doesNotThrow(() => editorTab.itemRow('oops', { device: 2, ratio: 1 }, new Set(['oops'])))
      } finally {
        await Promise.resolve()
        await Promise.resolve()
        globalThis.Image = prevImage
      }

      // dismissSavedDraft preserves another tab's newer draft; restoreSavedDraft adopts the recovered revision.
      storage.set('xm-editor-draft', JSON.stringify({ name: 'new', menu: { title: 'New' }, writer: 'tab-b', rev: 9 }))
      app.savedDraft = { name: 'old', menu: { title: 'Old' }, writer: 'tab-a', rev: 1 }
      app.dismissSavedDraft()
      assert.equal(JSON.parse(storage.get('xm-editor-draft')).writer, 'tab-b')

      storage.set('xm-editor-draft', JSON.stringify({ name: 'rec', menu: { title: 'Rec', size: 27 }, writer: 'tab-old', rev: 3, source: 'direct:https://srv.example.com' }))
      app.savedDraft = { name: 'rec', menu: { title: 'Rec', size: 27 }, writer: 'tab-old', rev: 3, source: 'direct:https://srv.example.com' }
      await app.restoreSavedDraft()
      assert.equal(app.name, 'rec')
      assert.deepEqual(app.lastWrittenDraft, { writer: 'tab-old', rev: 3 })
      app.clearOwnedDraft()
      assert.equal(storage.has('xm-editor-draft'), false)

      // loadData protects edits made while decoding is pending (and returns false on cancel).
      const link = await dataLink('https://menu.xali.to/', 'shared', { title: 'Shared', size: 27 })
      const encoded = fromHash(`#${link.split('#')[1]}`).data
      store.load({ title: 'clean', size: 27 })
      app.raw.pending = false
      assert.equal(await app.loadData(encoded, 'shared', false), true)
      assert.equal(app.name, 'shared')

      // pickFile() confirms when user edits while file.text() is pending, and keeps current menu on cancel.
      store.load({ title: 'keep-local', size: 27 })
      app.name = 'keep-local'
      app.raw.pending = false
      let releaseFile
      let fileInput
      const origCreate = doc.createElement
      doc.createElement = (tag) => {
        const el = origCreate(tag)
        if (tag === 'input') {
          el.click = () => { fileInput = el }
        }
        return el
      }
      app.pickFile()
      doc.createElement = origCreate
      fileInput.files = [{ name: 'incoming.conf', text: () => new Promise((r) => { releaseFile = () => r('title = "Incoming"\nsize = 9\n') }) }]
      const pickP = fileInput.onchange()
      app.raw.pending = true
      app.raw.draft = 'title = "Typed while reading"'
      releaseFile()
      await Promise.resolve()
      await Promise.resolve()
      for (const [t, h] of [...docListeners]) if (t === 'keydown') h({ key: 'Escape', defaultPrevented: false, preventDefault() {} })
      await pickP
      assert.equal(app.name, 'keep-local')
      assert.equal(app.raw.draft, 'title = "Typed while reading"')

      // Blurred invalid Form.json blocks save/goTo; invalid sidebar .item-row.bad button does NOT block.
      app.raw.pending = false
      app.raw.draft = null
      store.load({ title: 'ok', size: 27, items: { a: { material: 'stone', slot: 0 } } })
      const badRowBtn = doc.createElement('button')
      badRowBtn.className = 'item-row bad'
      view.append(badRowBtn)
      area.value = area.getAttribute('data-initial-value')
      area.classList.remove('bad')
      area.removeAttribute('aria-invalid')
      area._xaliDirty = false
      assert.equal(app.hasUnsaved(), false, '.item-row.bad button must not trigger hasUnsaved')
      assert.equal(app.commitActiveField(), true, '.item-row.bad button must not block commitActiveField')

      area.value = '{broken'
      area.dispatchEvent(new Event('change', { bubbles: true }))
      doc.activeElement = doc.body // blurred, like after clicking Save with a mouse
      assert.equal(app.hasUnsaved(), true, 'blurred invalid textarea must keep hasUnsaved true')
      assert.equal(await app.save(), false, 'blurred invalid textarea must block save')
      await app.goTo('Raw')
      assert.equal(app.tab, 'Editor', 'blurred invalid textarea must block tab switch')

      // Blurred dirty Form.json whose .bad was stripped on input still gets committed & blocked by commitActiveField().
      area.classList.remove('bad')
      area.removeAttribute('aria-invalid')
      area._xaliDirty = true
      doc.activeElement = doc.body
      assert.equal(await app.save(), false, 'blurred dirty Form.json with .bad stripped must still block save')
      assert.equal(area.classList.contains('bad'), true)

      // Form.map combobox key rejects duplicate without latching lastCommitted and reverts on closed-dropdown Escape.
      const prevFrag = doc.createDocumentFragment
      doc.createDocumentFragment = () => doc.createElement('fragment')
      try {
        store.load({ title: 'ok', size: 27, items: { a: { material: 'diamond_sword', slot: 0, enchants: { sharpness: 5, unbreaking: 3 } } } })
        const mapForm = new Form(schema, store, { registry: () => [['sharpness', 'Sharpness'], ['unbreaking', 'Unbreaking']] })
        const mapEl = mapForm.map(
          { key: 'enchants', type: { kind: 'map', of: { kind: 'int' } } },
          ['items', 'a', 'enchants'],
          store.value.items.a.enchants,
        )
        const keyInputs = mapEl.querySelectorAll('[data-dirty-track="true"]')
        const sharpInput = keyInputs.find((n) => n.value === 'sharpness')
        assert.ok(sharpInput, 'expected combobox input for sharpness key')
        view.append(mapEl)
        sharpInput.value = 'unbreaking'
        sharpInput.dispatchEvent(new Event('blur'))
        assert.equal(sharpInput.classList.contains('bad'), true)
        sharpInput.classList.remove('bad')
        sharpInput.removeAttribute('aria-invalid')
        sharpInput.dispatchEvent(new Event('change', { bubbles: true }))
        assert.equal(sharpInput.classList.contains('bad'), true, 'rejected combobox map key must not latch lastCommitted')
        const escEvt = new Event('keydown', { cancelable: true })
        escEvt.key = 'Escape'
        sharpInput.dispatchEvent(escEvt)
        assert.equal(escEvt.defaultPrevented, true, 'Escape revert should preventDefault inside popovers')
        assert.equal(sharpInput.value, 'sharpness')
        assert.equal(sharpInput.classList.contains('bad'), false)
        // Whitespace-padded unchanged map key normalizes input.value so isFieldDirty stays false.
        sharpInput.value = '  sharpness  '
        sharpInput._xaliDirty = true
        sharpInput.dispatchEvent(new Event('change', { bubbles: true }))
        assert.equal(sharpInput.value, 'sharpness')
        assert.equal(app.isFieldDirty(sharpInput), false)
        mapEl.remove()
        store.load({ title: 'ok', size: 27, items: { a: { material: 'stone', slot: 0 } } })
      } finally {
        doc.createDocumentFragment = prevFrag
      }

      // Invalid Item ID rename stays flagged .bad instead of silently reverting and proceeding.
      const idInput = doc.createElement('input')
      idInput.value = 'bad id'
      editorTab.rename('a', 'bad id', idInput)
      assert.equal(idInput.value, 'bad id')
      assert.equal(idInput.classList.contains('bad'), true)
      assert.equal(idInput.getAttribute('aria-invalid'), 'true')
      // Whitespace-padded unchanged Item ID normalizes input.value so isFieldDirty clears.
      idInput.setAttribute('data-dirty-track', 'true')
      view.append(idInput)
      idInput.value = '  a  '
      editorTab.rename('a', 'a', idInput)
      assert.equal(idInput.value, 'a')
      assert.equal(app.isFieldDirty(idInput), false)
      idInput.remove()

      // Untracked / transient inputs do not trip hasUnsaved.
      area.value = area.getAttribute('data-initial-value')
      area.classList.remove('bad')
      area.removeAttribute('aria-invalid')
      area._xaliDirty = false
      const search = doc.createElement('input')
      search.setAttribute('data-transient', 'true')
      search.value = 'foo'
      search._xaliDirty = true
      view.append(search)
      assert.equal(app.hasUnsaved(), false)

      // Bedrock & dialog helpers stay total on null items, null buttons, and hostile objects.
      const hostile = { toString: 1 }
      const badMenu = {
        title: hostile,
        type: 'dialog',
        items: { oops: null },
        bedrock: { buttons: [null, { text: hostile }] },
        dialog: { kind: 'MULTI_ACTION', buttons: [null, { label: hostile }], body: [null], inputs: [null] },
      }
      assert.equal(stripPrivateUse(hostile), '')
      assert.doesNotThrow(() => compatibilityNotes(badMenu, { edition: 'BEDROCK', ui: 'POCKET', input: 'TOUCH', label: 'Mobile' }))
      assert.doesNotThrow(() => simpleFormButtons(badMenu))
      assert.doesNotThrow(() => dialogToBedrockForm(badMenu))
      assert.doesNotThrow(() => dialogToBedrockForm({ type: 'dialog', dialog: { inputs: [{ type: 'number-range', id: 'qty', start: hostile }] } }))
      store.load(badMenu)
      app.shownMenu = () => badMenu
      app.previewPages = () => 1
      const prevRenderer = iconSettings.renderer
      const prevText = services.text
      const prevImage2 = globalThis.Image
      iconSettings.renderer = new ItemRenderer({ versionInfo: { hasItemDefinitions: true }, json: async () => null })
      services.text = null
      globalThis.Image = class { constructor() { this.style = {} } }
      try {
        assert.doesNotThrow(() => dialogView(app, { edition: 'JAVA', legacy: false, label: 'Java' }, { kind: 'dialog', dialogKind: 'MULTI_ACTION', dialog: badMenu.dialog }))
        assert.doesNotThrow(() => legacyFallbackView(app, { edition: 'JAVA', legacy: true, label: 'Legacy' }, { kind: 'chest-fallback', dialogKind: 'MULTI_ACTION', dialog: badMenu.dialog }))
        const hostileBedrock = {
          title: hostile,
          type: 'dialog',
          bedrock: {
            mode: 'SIMPLE',
            buttons: [{ text: 'Go', image: 123, choices: [{ label: hostile }, { label: 'b' }] }],
            fields: [null, { type: hostile, id: hostile }, { type: 'slider', id: hostile, min: hostile, max: hostile, default: hostile }],
            confirm: { text: hostile },
            cancel: { text: hostile },
          },
          dialog: {
            kind: 'CONFIRMATION',
            columns: hostile,
            confirm: { label: hostile, material: hostile },
            cancel: { label: hostile, material: hostile },
            inputs: [{ type: hostile, id: hostile }, { type: 'number-range', id: hostile, start: hostile, end: hostile, step: hostile, initial: hostile }],
          },
        }
        store.load(hostileBedrock)
        app.shownMenu = () => hostileBedrock
        const mobile = { edition: 'BEDROCK', device: 'MOBILE', ui: 'POCKET', input: 'TOUCH', label: 'Mobile' }
        assert.doesNotThrow(() => bedrockBanner(app, mobile, { kind: 'simple' }, 'touch-form'))
        assert.doesNotThrow(() => bedrockFormView(app, mobile, { kind: 'simple' }))
        assert.doesNotThrow(() => bedrockFormView(app, mobile, { kind: 'custom' }))
        assert.doesNotThrow(() => bedrockFormView(app, mobile, { kind: 'modal' }))
        assert.doesNotThrow(() => dialogBanner(app, { edition: 'JAVA', legacy: true, label: 'Legacy' }, { kind: 'anvil-fallback', field: { id: hostile } }))
        assert.doesNotThrow(() => legacyFallbackView(app, { edition: 'JAVA', legacy: true, label: 'Legacy' }, { kind: 'chest-fallback', dialogKind: 'CONFIRMATION', dialog: hostileBedrock.dialog }))
        assert.doesNotThrow(() => legacyFallbackView(app, { edition: 'JAVA', legacy: true, label: 'Legacy' }, { kind: 'anvil-fallback', field: { id: hostile, initial: hostile } }))
        assert.doesNotThrow(() => dialogView(app, { edition: 'JAVA', legacy: false, label: 'Java' }, { kind: 'dialog', dialogKind: 'CONFIRMATION', dialog: hostileBedrock.dialog }))

        // Specialized item sub-editors stay total on [null] entries and hostile non-primitives.
        const hostileItem = {
          material: hostile,
          color: hostile,
          banner: [null, { pattern: hostile, color: hostile }],
          firework: { power: hostile, effects: [null, { colors: [hostile], fade: [hostile] }] },
          potion: [null, { type: hostile, duration: hostile, amplifier: hostile }],
          attributes: [null, { attribute: hostile, operation: hostile, amount: hostile, slot: hostile }],
          food: { nutrition: hostile, saturation: hostile },
          tool: { 'mining-speed': hostile, 'damage-per-block': hostile, rules: [null, { blocks: [hostile], speed: hostile }] },
          fish: { pattern: hostile, 'body-color': hostile, 'pattern-color': hostile },
          trim: { material: hostile, pattern: hostile },
        }
        store.load({ title: 'ok', size: 27, items: { h: hostileItem } })
        for (const key of ['banner', 'firework', 'potion', 'attributes', 'food', 'tool', 'fish', 'trim', 'color']) {
          const ed = editorFor({ owner: 'Item', key })
          assert.ok(ed, `expected editorFor Item.${key}`)
          assert.doesNotThrow(() => ed(store, ['items', 'h', key], hostileItem[key], hostileItem), `Item.${key} must not throw on hostile input`)
        }
        // toolEditor "Add a block" input is dirty-tracked and committed by commitActiveField().
        store.load({ title: 'ok', size: 27, items: { t: { material: 'diamond_pickaxe', tool: { rules: [{ blocks: [] }] } }, other: { material: 'stone' } } })
        const toolEl = toolEditor(store, ['items', 't', 'tool'], store.value.items.t.tool)
        const addBlock = toolEl.querySelectorAll('[data-dirty-track="true"]')[0]
        assert.ok(addBlock, 'toolEditor Add a block input must be dirty-tracked')
        view.replaceChildren(toolEl)
        addBlock.value = 'stone'
        addBlock._xaliDirty = true
        assert.equal(app.hasUnsaved(), true)
        assert.equal(app.commitActiveField(), true)
        assert.deepEqual(store.value.items.t.tool.rules[0].blocks, ['stone'])
        assert.equal(addBlock._xaliDirty, false)

        // pickItem and selection-changing pickSlot are blocked when commitActiveField() fails on invalid JSON.
        app.picked = { slot: 0, item: 't', area: 'items' }
        app.editor = { popover: 'general', drawerOpen: false }
        view.replaceChildren(area)
        area.value = '{broken'
        area.dispatchEvent(new Event('change', { bubbles: true }))
        app.pickItem('other')
        assert.equal(app.picked.item, 't', 'pickItem must not switch away from invalid deferred input')
        app.pickSlot(1, ['other'], 'items')
        assert.equal(app.picked.item, 't', 'pickSlot must not switch away from invalid deferred input')
        app.keys({ key: 'Escape', defaultPrevented: false })
        assert.equal(app.editor.popover, 'general', 'Escape must not close popover with invalid deferred input')
        app.place(true)
        assert.equal(app.editor.popover, 'general', 'place() must not close popover with invalid deferred input')
        editorTab.add()
        assert.equal(app.picked.item, 't', 'EditorTab.add must not switch away from invalid deferred input')
        editorTab.duplicate('t')
        assert.equal(app.picked.item, 't', 'EditorTab.duplicate must not switch away from invalid deferred input')
        app.drop({ kind: 'list', name: 'other' }, { area: 'items', slot: 2 })
        assert.equal(app.picked.item, 't', 'App.drop must not switch away from invalid deferred input')
        await app.jumpToPeer({ menu: 'main', slot: 3, area: 'items', self: false })
        assert.equal(app.picked.item, 't', 'jumpToPeer slot branch must not switch away from invalid deferred input')
        await app.showProblem({ path: ['title'], message: 'bad' })
        assert.equal(app.editor.popover, 'general', 'showProblem must not overwrite popover with invalid deferred input')
        store.set(['title'], 'v2')
        await app.runHistory('undo')
        assert.equal(store.value.title, 'v2', 'runHistory must not undo while invalid deferred input blocks commit')
        area.value = area.getAttribute('data-initial-value')
        area.classList.remove('bad')
        area.removeAttribute('aria-invalid')
        area._xaliDirty = false

        // materialPicker Escape prevents default only when its dropdown list is open.
        const prevIO = globalThis.IntersectionObserver
        globalThis.IntersectionObserver = class { observe() {} unobserve() {} disconnect() {} }
        try {
          const mp = materialPicker({ value: 'stone', commit: () => {} })
          const mpInput = mp.children[0]
          const mpList = mp.children[1]
          mpList.hidden = false
          const mpEscOpen = new Event('keydown', { cancelable: true })
          mpEscOpen.key = 'Escape'
          mpInput.dispatchEvent(mpEscOpen)
          assert.equal(mpEscOpen.defaultPrevented, true, 'materialPicker Escape must preventDefault while open')
          assert.equal(mpList.hidden, true)
          const mpEscClosed = new Event('keydown', { cancelable: true })
          mpEscClosed.key = 'Escape'
          mpInput.dispatchEvent(mpEscClosed)
          assert.equal(mpEscClosed.defaultPrevented, false, 'materialPicker Escape must not preventDefault while closed')
        } finally {
          if (prevIO === undefined) delete globalThis.IntersectionObserver
          else globalThis.IntersectionObserver = prevIO
        }

        // Form, sentences, layout, and pages stay total on hostile non-primitive values.
        const f = new Form(schema, store, {})
        assert.doesNotThrow(() => f.choice(['type'], hostile, [['chest', 'Chest']]))
        assert.doesNotThrow(() => f.dynamic('int', ['items', 't', 'amount'], hostile, { key: 'amount' }))
        assert.doesNotThrow(() => f.select({ values: ['A'] }, ['x'], hostile, { key: 'x' }))
        assert.doesNotThrow(() => f.poly('Action', ['x'], { type: hostile }, { key: 'x' }))
        assert.doesNotThrow(() => f.list({ kind: 'int' }, ['slots'], [hostile], { key: 'slots' }))
        assert.doesNotThrow(() => f.list({ kind: 'int' }, ['slots'], 'not-array', { key: 'slots' }))
        assert.doesNotThrow(() => actionSentence({ type: 'console', command: hostile }))
        assert.doesNotThrow(() => actionSentence({ type: 'page', by: hostile }))
        assert.doesNotThrow(() => actionSentence({ type: 'teleport', x: hostile, y: hostile, z: hostile, world: hostile }))
        assert.doesNotThrow(() => actionSentence({ type: hostile }))
        assert.doesNotThrow(() => conditionSentence({ type: 'compare', left: hostile, op: hostile, right: hostile }))
        assert.doesNotThrow(() => conditionSentence({ type: 'gamemode', modes: [hostile] }))
        assert.doesNotThrow(() => layoutGrid([hostile], 1))
        assert.doesNotThrow(() => layoutPaint([hostile], 1, 0, 0, hostile))
        assert.doesNotThrow(() => layoutCounts([hostile]))
        assert.equal(fillText('Hi {name}', { name: hostile }), 'Hi ')
        assert.doesNotThrow(() => previewMenu({ title: hostile, pages: { slots: [0], item: { material: 'paper', name: '{name}' } }, items: {} }, { name: hostile }))

        // Non-plain-object JSON roots are rejected without corrupting Store or throwing in refreshHeader.
        for (const badJson of ['null', '[1, 2]', '"hello"', '42']) {
          assert.throws(() => readFile('bad.json', badJson), /must be an object/i)
        }
        assert.throws(() => store.load(null), /must be an object/i)
        assert.throws(() => store.load([1, 2]), /must be an object/i)
        assert.throws(() => store.set([], null), /must be an object/i)
        assert.throws(() => store.set([], [1, 2]), /must be an object/i)
        assert.equal(templateOf('Action', 'constructor'), null)
        assert.equal(templateOf('constructor', 'toString'), null)
        assert.equal(itemPropertyGroup('toString'), 'Other')
        assert.equal(slotCount({ type: 'constructor', size: 27 }), 27)
        assert.doesNotThrow(() => conditionSentence({ type: 'compare', left: 'a', op: 'constructor', right: 'b' }))

        // _resetMenuViewState clears inventory.slot, painting, placing, page, and popover on menu switch.
        app.inventory = { slot: 5, area: 'inventory', hideTip() {} }
        app.painting = true
        app.placing = true
        app.page = 3
        app.editor = { popover: 'pages', drawerOpen: false }
        app.picked = { slot: 5, item: 't', area: 'inventory' }
        app.serverProblems = ['old']
        app._resetMenuViewState()
        assert.deepEqual(app.picked, { slot: null, item: null, area: 'items' })
        assert.equal(app.inventory.slot, null)
        assert.equal(app.inventory.area, 'items')
        assert.equal(app.painting, false)
        assert.equal(app.placing, false)
        assert.equal(app.page, 1)
        assert.equal(app.editor.popover, null)
        assert.deepEqual(app.serverProblems, [])

        // GlyphBar "Load the pack" delegates to app.goTo('Pack') so commitActiveField() runs.
        const goToCalls = []
        const gb = new GlyphBar({ pack: { pack: null, catalog: [] }, customItems: true, server: null, goTo: (t) => goToCalls.push(t) })
        const gbView = gb.view()
        gbView.find((el) => el.tagName === 'BUTTON').dispatchEvent(new Event('click'))
        assert.deepEqual(goToCalls, ['Pack'])
        await new Promise((r) => setTimeout(r, 10))
      } finally {
        iconSettings.renderer = prevRenderer
        services.text = prevText
        globalThis.Image = prevImage2
      }

      // PackPanel.discover aborts if _loadSeq advances mid-fetch, and resets hostNote on clear/discover.
      let releasePackFile
      const panel = new PackPanel({
        server: {
          glyphs: async () => [],
          packFile: () => new Promise((r) => { releasePackFile = () => r(new Blob([new Uint8Array(4)])) }),
        },
        serverInfo: {},
        draw() {},
        loadKnownItems() {},
      })
      panel.hostNote = 'stale note from A'
      let setPackCalls = 0
      panel.setPack = async () => { setPackCalls++ }
      const dp = panel.discover()
      await Promise.resolve()
      await Promise.resolve()
      assert.equal(panel.hostNote, '')
      panel._loadSeq++
      releasePackFile()
      await dp
      assert.equal(setPackCalls, 0, 'superseded discover must not call setPack')
      panel.hostNote = 'again'
      panel.clear()
      assert.equal(panel.hostNote, '')

      // discover() bumps _loadSeq (superseding earlier URL downloads), while applyVersion() does not abort in-flight discover().
      const seqBeforeDiscover = panel._loadSeq
      let releasePackFile2
      panel.app.server.packFile = () => new Promise((r) => { releasePackFile2 = () => r(new Blob([new Uint8Array(4)])) })
      const dp2 = panel.discover()
      assert.ok(panel._loadSeq > seqBeforeDiscover, 'discover() must increment _loadSeq')
      await Promise.resolve()
      await Promise.resolve()
      await panel.applyVersion('1.21.4')
      releasePackFile2()
      await dp2
      assert.equal(setPackCalls, 1, 'applyVersion() must not abort an in-flight discover()')
    })
  } finally {
    if (prevStorage) Object.defineProperty(globalThis, 'localStorage', prevStorage)
    else delete globalThis.localStorage
  }
})
