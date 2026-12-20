// The resource pack: loading it (from the server, a file or an address), what its fonts have, and the "Pack" tab. Titles are drawn with the
// pack's glyphs through `services`; the glyph bar of the editor screen picks and moves them.

import { h, fill } from './shared/dom.js'
import { Pack } from './shared/pack.js'
import { DEFAULT_FONT } from './shared/fonts.js'
import { expandPlaceholders } from './shared/placeholders.js'
import { PACK_FORMATS } from './shared/versions.js'
import { settings as assetSettings } from './shared/assets.js'

import { fetchSafePackBlob, validatePackUrl } from './shared/net.js'
import { services, configure, forgetCatalog } from './services.js'

export { validatePackUrl }

/** Whether this page may fetch [url]: an https page cannot read plain http, except from this computer. */
export function readable(url) {
  try {
    const target = new URL(url)
    return target.protocol === 'https:' || (target.protocol === 'http:' && globalThis.location?.protocol !== 'https:')
  } catch { return false }
}

/** The file at [url] as a Blob; the host has to allow other sites to read it (CORS). */
export async function download(url, { signal = null } = {}) {
  return fetchSafePackBlob(url, { signal })
}

function formatPackSummary(label, summary) {
  const fmtNote = summary.packFormat ? `, format ${summary.packFormat}` : ''
  const ovNote = summary.overlays ? `, ${summary.overlays} overlays` : ''
  return `${label}: ${summary.namespaces.length} namespaces, ${summary.fonts} fonts, ${summary.bitmaps} picture providers${fmtNote}${ovNote}.`
}

export class PackPanel {
  /** @param {import('./app.js').App} app */
  constructor(app) {
    this.app = app
    /** @type {Pack|null} */
    this.pack = null
    this.packLabel = ''
    this.packSummary = null
    this.packMetaFormat = null
    /** Glyphs the server's plugins define: `{name, char, font, plugin}`. */
    this.catalog = []
    /** O(1) index from glyph character to its first catalog entry. */
    this.catalogByChar = new Map()
    this.fontKey = DEFAULT_FONT
    /** The glyph picked in the glyph bar, the font it is in. */
    this.glyph = null
    this.glyphFont = null
    /** Transient loading, warning, or error message (empty when idle). */
    this.message = ''
    this.hostNote = ''
    this.urlValue = ''
    this._loadSeq = 0
    this._discoverSeq = 0
    this._versionSeq = 0
    this._downloadAbort = null
    /** @type {'installed'|'empty'|'error'|'aborted'|null} */
    this.lastDiscoverOutcome = null
  }

  _abortDownload() {
    try { this._downloadAbort?.abort() } catch { /* ignore */ }
    this._downloadAbort = null
  }

  async _downloadUrl(url) {
    this._abortDownload()
    const ctrl = typeof AbortController === 'function' ? new AbortController() : null
    this._downloadAbort = ctrl
    try {
      return await download(url, { signal: ctrl?.signal ?? null })
    } finally {
      if (this._downloadAbort === ctrl) this._downloadAbort = null
    }
  }

  /** Returns a formatted summary of the currently loaded pack, or `''` when none is loaded. */
  describePack() {
    if (!this.pack) return ''
    const label = this.packLabel || this.pack.label || 'resource pack'
    return this.packSummary ? formatPackSummary(label, this.packSummary) : label
  }

  setCatalog(entries) {
    this.catalog = Array.isArray(entries) ? entries : []
    this.catalogByChar = new Map()
    for (const g of this.catalog) {
      if (g?.char && !this.catalogByChar.has(g.char)) this.catalogByChar.set(g.char, g)
    }
  }

  /** Drops the currently loaded pack and plugin glyph catalog (e.g. when switching servers). */
  clear() {
    this._abortDownload()
    this._loadSeq++
    this._versionSeq++
    const previous = this.pack
    this.pack = null
    this.packLabel = ''
    this.packSummary = null
    this.packMetaFormat = null
    this.fontsOf = null
    this.fontIndex = null
    this.glyph = null
    this.glyphFont = null
    this.message = ''
    this.hostNote = ''
    this.setCatalog([])
    configure(null, services.version)
    services.text.preprocess = (text) => this.expand(text)
    if (previous) previous.dispose()
  }

  /** Updates the active Minecraft version, re-evaluating pack overlays/fonts and refreshing vanilla item catalogs. */
  async applyVersion(version) {
    const verSeq = ++this._versionSeq
    const pack = this.pack
    configure(pack, version)
    forgetCatalog()
    this.app.known = null
    if (pack) {
      try {
        const targetFormat = services.assets?.packFormat ?? null
        let changed = false
        if (typeof pack.setPackFormat === 'function') {
          changed = Boolean(await pack.setPackFormat(targetFormat))
          if (verSeq !== this._versionSeq || this.pack !== pack) return
        }
        const activeFormat = pack.packFormat ?? targetFormat
        const formatMismatch = !this.packSummary || this.packMetaFormat !== activeFormat
        const hadMetaError = this.message.startsWith('Could not refresh pack metadata:')
        if (changed || formatMismatch || this.fontIndex?.pack !== pack || hadMetaError) {
          if (changed || formatMismatch) this.fontsOf = null
          const nextFontIndex = typeof pack.glyphFontIndex === 'function' ? await pack.glyphFontIndex() : new Map()
          if (verSeq !== this._versionSeq || this.pack !== pack) return
          const nextSummary = typeof pack.summary === 'function' ? await pack.summary() : null
          if (verSeq !== this._versionSeq || this.pack !== pack) return
          if (changed || formatMismatch) {
            const fontKeys = typeof pack.fontKeys === 'function' ? pack.fontKeys() : []
            if (fontKeys.length && !fontKeys.includes(this.fontKey)) {
              this.fontKey = fontKeys.includes(DEFAULT_FONT) ? DEFAULT_FONT : fontKeys[0]
            }
          }
          this.fontIndex = { pack, found: nextFontIndex, map: Promise.resolve(nextFontIndex) }
          if (nextSummary) this.packSummary = nextSummary
          this.packMetaFormat = activeFormat
          this.message = ''
          configure(pack, version)
        }
      } catch (error) {
        if (verSeq !== this._versionSeq || this.pack !== pack) return
        this.message = `Could not refresh pack metadata: ${error?.message ?? error}`
      }
    }
    services.text.preprocess = (text) => this.expand(text)
    this.app.loadKnownItems()
    this.app.draw()
  }

  // ---- loading

  async setPack(blob, label, { catalog } = {}) {
    this._abortDownload()
    const seq = ++this._loadSeq
    let verSeq = this._versionSeq
    let next = null
    this.message = 'Reading the pack…'
    this.app.draw()
    try {
      const targetFormat = services.assets?.packFormat ?? null
      next = await Pack.load(blob, label, targetFormat)
      if (seq !== this._loadSeq) {
        try { next.dispose?.() } catch { /* ignore */ }
        return false
      }
      const canRefresh = typeof next.setPackFormat === 'function'
      let fontIndexMap
      let summary
      for (;;) {
        verSeq = this._versionSeq
        if (canRefresh) {
          const latestFormat = services.assets?.packFormat ?? null
          if (latestFormat !== null && next.packFormat !== latestFormat) {
            await next.setPackFormat(latestFormat)
            if (seq !== this._loadSeq) {
              try { next.dispose?.() } catch { /* ignore */ }
              return false
            }
          }
        }
        try {
          fontIndexMap = typeof next.glyphFontIndex === 'function' ? await next.glyphFontIndex() : new Map()
          if (seq !== this._loadSeq) {
            try { next.dispose?.() } catch { /* ignore */ }
            return false
          }
          summary = await next.summary()
          if (seq !== this._loadSeq) {
            try { next.dispose?.() } catch { /* ignore */ }
            return false
          }
          if (this._versionSeq !== verSeq && canRefresh) continue
          break
        } catch (err) {
          if (seq !== this._loadSeq) {
            try { next.dispose?.() } catch { /* ignore */ }
            return false
          }
          if (this._versionSeq !== verSeq && canRefresh) continue
          throw err
        }
      }
      const fontKeys = next.fontKeys()
      const nextFontKey = fontKeys.includes(DEFAULT_FONT) ? DEFAULT_FONT : (fontKeys[0] ?? DEFAULT_FONT)
      const previous = this.pack
      this.pack = next
      this.packLabel = label
      this.packSummary = summary
      this.packMetaFormat = next.packFormat ?? summary?.packFormat ?? null
      this.fontsOf = null
      this.fontIndex = { pack: next, found: fontIndexMap, map: Promise.resolve(fontIndexMap) }
      this.fontKey = nextFontKey
      this.message = ''
      if (catalog !== undefined) this.setCatalog(catalog)
      configure(this.pack, services.version)
      services.text.preprocess = (text) => this.expand(text)
      if (previous && previous !== next) previous.dispose()
      this.app.draw()
      return true
    } catch (error) {
      if (next && next !== this.pack) {
        try { next.dispose?.() } catch { /* ignore */ }
      }
      if (seq !== this._loadSeq) return false
      this.message = `The pack could not be read: ${error.message}`
      this.app.draw()
      return false
    }
  }

  /**
   * Asks the server for its glyphs and its pack. A pack that is hosted for the players (Nexo's S3 or LobFile upload, `editor.pack-url`) is
   * downloaded from there when this page may; otherwise it comes from the server, in parts when the way to it is a relay.
   * @returns {Promise<boolean>} `true` when a pack was installed, `false` otherwise.
   */
  async discover() {
    const server = this.app.server
    const dSeq = ++this._discoverSeq
    const setOutcome = (outcome) => { if (this._discoverSeq === dSeq) this.lastDiscoverOutcome = outcome }
    const abort = () => { setOutcome('aborted'); return false }
    if (!server) return abort()
    this._abortDownload()
    let seq = ++this._loadSeq
    this.hostNote = ''
    this.message = ''
    let hostFailure = ''
    let nextCatalog = null
    let catalogFetched = false
    const info = this.app.serverInfo ?? {}
    try {
      const glyphs = await server.glyphs()
      if (this.app.server !== server || this._loadSeq !== seq) return abort()
      nextCatalog = glyphs
      catalogFetched = true
    } catch {
      if (this.app.server !== server || this._loadSeq !== seq) return abort()
    }
    const packOpts = { catalog: catalogFetched ? nextCatalog : [] }
    if (info.packUrl && readable(info.packUrl)) {
      try {
        const host = new URL(info.packUrl).host
        this.message = `Downloading the pack from ${host}…`
        this.app.draw()
        const blob = await this._downloadUrl(info.packUrl)
        if (this.app.server !== server || this._loadSeq !== seq) return abort()
        if (!info.packSize || blob.size === info.packSize) {
          const pending = this.setPack(blob, `the pack at ${host}`, packOpts)
          const packSeq = this._loadSeq
          if (await pending) {
            if (!catalogFetched && this.app.server === server && this._loadSeq === packSeq) {
              this.message = 'Resource pack loaded, but the plugin glyph list could not be loaded.'
              this.app.draw()
            }
            setOutcome('installed')
            return true
          }
          if (this.app.server !== server || this._loadSeq !== packSeq) return abort()
          seq = packSeq
          const detail = this.message ? ` (${this.message})` : ''
          hostFailure = `the hosted pack at ${host} could not be installed${detail}`
          this.hostNote = `The pack from ${host} could not be installed${detail}; trying the server instead.`
        } else {
          hostFailure = `the hosted pack at ${host} had an unexpected size`
          this.hostNote = `The pack at ${host} had an unexpected size; trying the server instead.`
        }
      } catch (error) {
        if (this.app.server !== server || this._loadSeq !== seq) return abort()
        hostFailure = `the hosted pack could not be downloaded (${error.message})`
        this.hostNote = `The pack could not be downloaded from its host (${error.message}); it comes from the server instead.`
      }
    }
    try {
      const file = await server.packFile(info.packSize ?? null, info.packHash ?? null)
      if (this.app.server !== server || this._loadSeq !== seq) return abort()
      if (file) {
        const pending = this.setPack(file, 'the server pack', packOpts)
        const packSeq = this._loadSeq
        const installed = Boolean(await pending)
        if (installed) {
          this.hostNote = ''
          if (!catalogFetched && this.app.server === server && this._loadSeq === packSeq) {
            this.message = 'Resource pack loaded, but the plugin glyph list could not be loaded.'
            this.app.draw()
          }
          setOutcome('installed')
          return true
        }
        if (this.app.server !== server || this._loadSeq !== packSeq) return abort()
        if (hostFailure) {
          const serverDetail = this.message ? ` (${this.message})` : ''
          this.message = `Could not load resource pack: ${hostFailure}, and the server pack failed${serverDetail}.`
          this.app.draw()
        }
        setOutcome('error')
        return false
      }
      if (hostFailure) {
        this.message = `Could not load resource pack: ${hostFailure}, and the server has no pack.`
        setOutcome('error')
        this.app.draw()
        return false
      }
      let shouldDraw = false
      if (catalogFetched) {
        this.setCatalog(nextCatalog)
        shouldDraw = this.catalog.length > 0
      } else if (!this.pack && this.catalog.length > 0) {
        this.setCatalog([])
        shouldDraw = true
      }
      if (this.message) { this.message = ''; shouldDraw = true }
      setOutcome('empty')
      if (shouldDraw) this.app.draw()
    } catch (error) {
      if (this.app.server !== server || this._loadSeq !== seq) return abort()
      const reason = error?.message ?? String(error)
      this.message = hostFailure
        ? `Could not load resource pack: ${hostFailure}, and the server pack failed (${reason}).`
        : `Could not load the server pack: ${reason}`
      setOutcome('error')
      this.app.draw()
    }
    return false
  }

  // ---- names of glyphs

  /** Every font of the pack, loaded once: key to font. @returns {Promise<Map<string, any>>} */
  fontMap() {
    if (!this.pack) return Promise.resolve(new Map())
    if (this.fontsOf?.pack !== this.pack) {
      const pack = this.pack
      this.fontsOf = { pack, map: Promise.all(pack.fontKeys().map(async (k) => [k, await pack.font(k)])).then((loaded) => new Map(loaded)) }
    }
    return this.fontsOf.map
  }

  /** Which font has each picture character, found once per pack from font JSON definitions (without decoding PNGs). @returns {Promise<Map<string, string>>} */
  glyphFonts() {
    if (!this.pack) return Promise.resolve(new Map())
    if (this.fontIndex?.pack !== this.pack) {
      const pack = this.pack
      const found = pack.glyphFontIndex()
      this.fontIndex = { pack, found, map: Promise.resolve(found) }
    }
    return this.fontIndex.map
  }

  /** Turns Nexo, Oraxen and ItemsAdder glyph & shift placeholders into characters/shifts. */
  expand(text) {
    return expandPlaceholders(text, this.catalog, this.fontIndex?.found ?? null)
  }

  // ---- the tab

  view() {
    const versionPicker = h('section', null,
      h('h2', null, 'Minecraft version'),
      h('p', { class: 'muted' }, 'Determines which vanilla textures, item models (1.21.4+ item definitions vs legacy overrides), and pack overlays are rendered.'),
      h('div', { class: 'row-buttons' },
        h('select', {
          onchange: (e) => { this.applyVersion(e.target.value) },
        }, PACK_FORMATS.map((entry) => h('option', { value: entry.version, selected: assetSettings.version === entry.branch }, `${entry.version} (pack_format ${entry.packFormat})`)))))
    return h('div', { class: 'page pack-tab' },
      this.loader(),
      versionPicker,
      this.pack ? h('p', { class: 'muted' }, 'The glyphs of the pack are in the bar under the window of the Editor tab: pick one there and move it into place.')
        : h('p', { class: 'muted' }, 'Load the resource pack of the server to see its glyphs in titles, move them into place, and see custom items.'),
      this.catalog.length > 0 && this.names())
  }

  loader() {
    const acknowledgeIfSame = (server, gen) => {
      if (server && this.app.server === server && (this.app._connectGen ?? 0) === gen) {
        this.app.acknowledgePackInfo?.()
      }
    }
    const file = h('input', {
      type: 'file',
      accept: '.zip',
      onchange: async () => {
        if (!file.files[0]) return
        const server = this.app.server
        const gen = this.app._connectGen ?? 0
        if (await this.setPack(file.files[0], file.files[0].name)) acknowledgeIfSame(server, gen)
      },
    })
    const url = h('input', {
      type: 'text',
      value: this.urlValue,
      'data-transient': 'true',
      placeholder: 'https://…/pack.zip (the host must allow other sites to read it)',
      oninput: () => { this.urlValue = url.value },
    })
    return h('section', null,
      h('h2', null, 'Resource pack'),
      h('p', { class: 'muted' }, 'The pack is read in this browser and never uploaded.'),
      h('div', { class: 'row-buttons' },
        this.app.server && h('button', { onclick: () => (typeof this.app.reloadServerPack === 'function' ? this.app.reloadServerPack() : this.discover()) }, 'Use the server pack'),
        file,
        h('span', { class: 'url' }, url, h('button', { onclick: async () => {
          const seq = ++this._loadSeq
          const server = this.app.server
          const gen = this.app._connectGen ?? 0
          const targetUrl = this.urlValue
          try {
            const blob = await this._downloadUrl(targetUrl)
            if (this._loadSeq !== seq) return
            if (await this.setPack(blob, targetUrl)) acknowledgeIfSame(server, gen)
          } catch (e) {
            if (this._loadSeq !== seq) return
            this.message = `Could not download it: ${e.message}`
            this.app.draw()
          }
        } }, 'Download'))),
      (this.message || this.describePack()) && h('p', null, this.message || this.describePack()))
  }

  /** The glyph names the server's plugins define. */
  names() {
    return h('section', null, h('h2', null, `Glyphs of the plugins (${this.catalog.length})`),
      h('table', { class: 'names' }, this.catalog.map((g) => h('tr', null,
        h('td', null, g.plugin), h('td', null, h('code', null, g.name)), h('td', { class: 'mc-char' }, g.char),
        h('td', null, h('button', { onclick: () => navigator.clipboard?.writeText(`<glyph:${g.name}>`) }, 'Copy tag'))))))
  }
}
