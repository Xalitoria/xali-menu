// Connection-scoped server registry, known-item catalog, custom-item resolution, and paged-element fetching for XaliMenu.

import { knownItems } from './catalog.js'
import { isCustomMaterial } from './items.js'
import { mergeServerRegistries } from './registry.js'
import { catalog } from './services.js'
import { potionKey, potionSpec, settings as iconSettings } from './shared/icons.js'

/** Fetches live sound, particle, entity, and other registries from the connected server. */
export async function loadServerRegistries(app) {
  const server = app.server
  if (!server) return
  const gen = app._connectGen ?? 0
  try {
    const live = await server.registries()
    if (!app.isSameConnection(server, gen)) return
    mergeServerRegistries(live)
    if (app.tab === 'Editor') app.draw()
  } catch { /* older server without /v1/registries */ }
}

/** Loads the known-item set once per server connection for material validation. */
export async function loadKnownItems(app) {
  if (app.known) return
  const server = app.server
  const gen = app._connectGen ?? 0
  let loaded
  try { loaded = knownItems(await catalog()) } catch { return }
  if (!app.isSameConnection(server, gen)) return
  app.known = loaded
  if (app.known && app.tab === 'Editor') app.draw()
}

/** Checks whether the menu or server has custom plugin items so the glyph bar is shown when relevant. */
export async function findCustomItems(app) {
  const server = app.server
  const gen = app._connectGen ?? 0
  let found = app.allItems().some((item) => isCustomMaterial(item.material))
  if (!found && server) {
    try {
      const list = await catalog()
      if (!app.isSameConnection(server, gen)) return
      found = list.some((entry) => entry.kind === 'custom')
    } catch { /* the server cannot list them */ }
  }
  if (!app.isSameConnection(server, gen) || found === app.customItems) return
  app.customItems = found
  if (app.tab === 'Editor') app.draw()
}

/** Debounces a server lookup of live catalog elements for the open paged menu. */
export function fetchElements(app) {
  clearTimeout(app.fetching)
  const server = app.server
  const gen = app._connectGen ?? 0
  const key = app.liveKey()
  if (!server || key === null || app.serverInfo?.shared || app.serverInfo?.readOnly) {
    if (app.live) {
      app.live = null
      if (app.tab === 'Editor' && app.editor.stage?.isConnected) app.editor.drawStage()
    }
    return
  }
  if (app.live?.key === key) return
  app.fetching = setTimeout(async () => {
    if (!app.isSameConnection(server, gen) || !app.store.value.pages?.catalog) return
    app.live = { key, pending: true }
    app.page = 1
    try {
      const { elements, total } = await server.elements(app.store.value.pages.catalog, app.store.value.pages.sort, Boolean(app.store.value.pages.descending))
      if (!app.isSameConnection(server, gen) || app.live?.key !== key) return
      app.live = { key, elements, total }
    } catch (error) {
      if (!app.isSameConnection(server, gen) || app.live?.key !== key) return
      app.live = { key, error: error.message }
    }
    app.page = Math.min(app.page, app.previewPages())
    if (app.tab === 'Editor' && app.editor.stage?.isConnected) app.editor.drawStage()
  }, 300)
}

/** Resolves custom materials and potion colors on the connected server once per unique value. */
export async function resolveItems(app, quiet = false) {
  const server = app.server
  if (!server) return
  const gen = app._connectGen ?? 0
  const items = app.allItems()
  const materials = [...new Set(items.map((i) => i.material).filter((m) => typeof m === 'string' && m && !m.includes('%') && !app.asked.has(m)))]
  const potions = [...new Map(items.map(potionSpec).filter((s) => s && !app.asked.has(potionKey(s))).map((s) => [potionKey(s), s])).values()]
  if (materials.length === 0 && potions.length === 0) return
  materials.forEach((m) => app.asked.add(m))
  potions.forEach((s) => app.asked.add(potionKey(s)))
  try {
    if (materials.length) {
      const resolved = await server.resolve(materials)
      if (!app.isSameConnection(server, gen)) return
      for (const [material, data] of Object.entries(resolved ?? {})) iconSettings.resolved.set(material, data)
    }
    if (potions.length) {
      const colors = await server.colors(potions)
      if (!app.isSameConnection(server, gen)) return
      ;(colors ?? []).forEach((color, i) => { if (color !== null) iconSettings.potionColors.set(potionKey(potions[i]), color) })
    }
    if (!app.isSameConnection(server, gen)) return
    if (quiet && app.tab === 'Editor') app.editor.refresh()
    else app.draw()
  } catch { /* the server may not know; the items are then drawn from what the menu says */ }
}
