// Pure Bedrock device profiles, presentation planning, auto-form button conversion and compatibility analysis for the editor.
// Mirrors the rules in `BedrockPlanner.kt` so the editor preview matches what Bedrock players see in game.

import { bySlot } from './inventory.js'
import { EMPTY, listedSlots } from './pages.js'
import { slotCount } from './check.js'
import { inventoryEntries } from './placement.js'
import { isPlainObject, ownPlain, safeText } from './shared/util.js'

/** Simulated client devices available in the editor's "View as" selector. */
export const DEVICES = [
  { id: 'java', label: 'Java (1.21.6+)', edition: 'JAVA', legacy: false, device: 'PC', os: 'JAVA', input: 'KEYBOARD_MOUSE', ui: 'JAVA' },
  { id: 'java-legacy', label: 'Java (< 1.21.6)', edition: 'JAVA', legacy: true, device: 'PC', os: 'JAVA', input: 'KEYBOARD_MOUSE', ui: 'JAVA' },
  { id: 'bedrock-pc', label: 'Bedrock (PC)', edition: 'BEDROCK', legacy: false, device: 'PC', os: 'WINDOWS', input: 'KEYBOARD_MOUSE', ui: 'CLASSIC' },
  { id: 'bedrock-mobile', label: 'Bedrock (Mobile)', edition: 'BEDROCK', legacy: false, device: 'MOBILE', os: 'ANDROID', input: 'TOUCH', ui: 'POCKET' },
  { id: 'bedrock-console', label: 'Bedrock (Console)', edition: 'BEDROCK', legacy: false, device: 'CONSOLE', os: 'XBOX', input: 'CONTROLLER', ui: 'CLASSIC' },
]

export function deviceById(id) {
  return DEVICES.find((d) => d.id === id) ?? DEVICES[0]
}

/** Whether [device] matches the `devices`, `inputs` and `ui` filters of a menu's `bedrock` block. */
export function matchesBedrockFilter(device, cfg) {
  if (!isPlainObject(cfg)) return false
  const list = (v) => (Array.isArray(v) ? v.map((x) => safeText(x).toUpperCase()).filter(Boolean) : safeText(v) ? [safeText(v).toUpperCase()] : [])
  const devices = list(cfg.devices)
  const inputs = list(cfg.inputs)
  const ui = list(cfg.ui)
  if (devices.length && !devices.includes(device.device)) return false
  if (inputs.length && !inputs.includes(device.input)) return false
  if (ui.length && !ui.includes(device.ui)) return false
  return true
}

/** Whether [menu] has any `accept` deposit slot (on regular items, paged element template, or paged matrix templates). */
export function hasAcceptors(menu) {
  if (isPlainObject(menu?.items) && Object.values(menu.items).some((it) => Boolean(it?.accept))) return true
  if (menu?.pages?.item?.accept) return true
  if (isPlainObject(menu?.pages?.matrix?.templates) && Object.values(menu.pages.matrix.templates).some((it) => Boolean(it?.accept))) return true
  return false
}

/**
 * Decides how [menu] will be presented on [device] (`inventory`, `redirect`, `simple`, `modal`, or `custom`).
 * [defaultMode] mirrors `bedrock.default-mode` in `config.yml` (`inventory`, `touch-form`, `always-form`).
 */
export function presentationFor(menu, device, defaultMode = 'inventory') {
  if (!device || device.edition !== 'BEDROCK') return { kind: 'inventory' }
  const cfg = menu?.bedrock
  const prefersForm = device.input === 'TOUCH' || device.input === 'CONTROLLER' || device.ui === 'POCKET'
  const fallback = () => {
    // Mirrors `BedrockPlanner.defaultForm`: deposit menus stay in inventory mode unless explicitly overridden to a form.
    if (hasAcceptors(menu)) return { kind: 'inventory' }
    if (defaultMode === 'always-form') return { kind: 'simple' }
    if (defaultMode === 'touch-form' && prefersForm) return { kind: 'simple' }
    return { kind: 'inventory' }
  }
  if (isPlainObject(cfg)) {
    const filtered = Boolean((cfg.devices?.length) || (cfg.inputs?.length) || (cfg.ui?.length))
    if (!matchesBedrockFilter(device, cfg)) return filtered ? { kind: 'inventory' } : fallback()
    if (typeof cfg.menu === 'string' && cfg.menu.trim()) return { kind: 'redirect', menu: cfg.menu.trim() }
    const mode = safeText(cfg.mode, 'AUTO').toUpperCase()
    if (mode === 'INVENTORY') return { kind: 'inventory' }
    if (mode === 'SIMPLE') return { kind: 'simple' }
    if (mode === 'MODAL') return { kind: 'modal' }
    if (mode === 'CUSTOM') return { kind: 'custom' }
    if (Array.isArray(cfg.fields) && cfg.fields.length) return { kind: 'custom' }
    if (cfg.confirm || cfg.cancel) return { kind: 'modal' }
    if (Array.isArray(cfg.buttons) && cfg.buttons.length) return { kind: 'simple' }
    return fallback()
  }
  return fallback()
}

/** Removes Unicode Private Use Area characters (`\uE000-\uF8FF`) used by Java resource-pack glyphs/shifts. */
export function stripPrivateUse(text) {
  return safeText(text).replace(/[\uE000-\uF8FF]/g, '').trim()
}

/** Whether [text] contains Java-only custom glyph tags or Private Use Area characters. */
export function hasJavaGlyphs(text) {
  const s = safeText(text)
  return /[\uE000-\uF8FF]/.test(s) || /<(glyph|shift|font)[^>]*>/i.test(s)
}

/** Title shown to [device] for [menu]. */
export function titleForDevice(menu, device) {
  if (device?.edition === 'BEDROCK') {
    if (typeof menu?.bedrock?.title === 'string' && menu.bedrock.title) return menu.bedrock.title
    return stripPrivateUse(menu?.title)
  }
  return safeText(menu?.title)
}

/** Click choices of [item], mirroring `ClickChoices.choicesFor`. */
export function clickChoices(item) {
  if (!isPlainObject(item)) return []
  const c = isPlainObject(item.click) ? item.click : {}
  const b = isPlainObject(item.bedrock) ? item.bedrock : {}
  const specific = []
  if (c.left) specific.push({ kind: 'left', label: b['left-label'] || 'Left click', handler: c.left })
  if (c.right) specific.push({ kind: 'right', label: b['right-label'] || 'Right click', handler: c.right })
  if (c['shift-left']) specific.push({ kind: 'shift-left', label: b['shift-left-label'] || 'Shift + Left click', handler: c['shift-left'] })
  if (c['shift-right']) specific.push({ kind: 'shift-right', label: b['shift-right-label'] || 'Shift + Right click', handler: c['shift-right'] })
  if (c.middle) specific.push({ kind: 'middle', label: b['middle-label'] || 'Middle click', handler: c.middle })
  if (specific.length) return specific
  return c.any ? [{ kind: 'any', label: 'Select', handler: c.any }] : []
}

/** Whether [item] is treated as a decorative filler in auto-converted Bedrock forms. */
export function isFiller(item) {
  if (!isPlainObject(item)) return true
  if (item.bedrock?.hidden) return true
  if (item.accept || clickChoices(item).length > 0) return false
  const name = safeText(item.name).trim()
  const lore = Array.isArray(item.lore) ? item.lore : []
  return !name && lore.length === 0 && !safeText(item.bedrock?.text)
}

/** Turns `diamond_sword` into `Diamond Sword`. */
export function humanMaterial(spec) {
  const base = safeText(spec).split(':').pop().trim()
  if (!base) return 'Item'
  return base.split('_').filter(Boolean).map((p) => p[0].toUpperCase() + p.slice(1)).join(' ')
}

/**
 * Buttons rendered by a Bedrock `SimpleForm` for [menu] (using `shownMenu` when paged so example/live elements appear).
 * Returns `{ explicit: boolean, buttons: Array<{ id: string|null, label: string, sub: string, item: object|null, image: string|null, choices: Array, paging?: number }> }`.
 */
export function simpleFormButtons(menu, shownMenu = menu, { page = 1, pages = 1 } = {}) {
  const cfg = isPlainObject(menu?.bedrock) ? menu.bedrock : {}
  if (Array.isArray(cfg.buttons) && cfg.buttons.length) {
    return {
      explicit: true,
      buttons: cfg.buttons.map((b, i) => {
        if (!isPlainObject(b)) return null
        const lines = safeText(b.text).split('\n')
        return { id: null, buttonIndex: i, label: lines[0] ?? '', sub: lines.slice(1).join('\n'), item: null, image: b.image ?? null, choices: [] }
      }).filter(Boolean),
    }
  }
  const skipFillers = cfg['skip-fillers'] !== false
  const includeLore = cfg['include-lore'] !== false
  const slots = bySlot(shownMenu)
  const pagedSet = new Set(listedSlots(menu?.pages))
  const ordered = [...slots.keys()].sort((a, b) => a - b)
  const seen = new Set()
  const buttons = []

  for (const slot of ordered) {
    const names = slots.get(slot) ?? []
    const id = names[0]
    if (!id) continue
    const item = ownPlain(shownMenu?.items, id)
    if (!isPlainObject(item)) continue
    const isElement = id.startsWith('@element') || id === EMPTY
    if (!isElement && pagedSet.has(slot)) continue
    if (!isElement) {
      if (seen.has(id)) continue
      seen.add(id)
    }
    if (item.bedrock?.hidden) continue
    if (skipFillers && isFiller(item)) continue
    const override = typeof item.bedrock?.text === 'string' ? item.bedrock.text : ''
    let label = ''
    let sub = ''
    if (override) {
      const parts = override.split('\n')
      label = parts[0] ?? ''
      sub = parts.slice(1).join('\n')
    } else {
      label = typeof item.name === 'string' && item.name.trim() ? item.name : humanMaterial(item.material)
      const firstLore = (Array.isArray(item.lore) ? item.lore : []).find((l) => stripPrivateUse(l))
      if (includeLore && firstLore !== undefined) sub = safeText(firstLore)
    }
    buttons.push({
      id: isElement ? null : id,
      paged: isElement,
      label,
      sub,
      item,
      image: item.bedrock?.image ?? null,
      choices: clickChoices(item),
    })
  }

  // Mirrors `BedrockForms.showSimple`: also include `inventory-slots` buttons so they remain reachable on mobile forms.
  const invMap = inventoryEntries(shownMenu)
  for (const invSlot of [...invMap.keys()].sort((a, b) => a - b)) {
    const id = invMap.get(invSlot)?.[0]
    if (!id || seen.has(id)) continue
    seen.add(id)
    const item = ownPlain(shownMenu?.items, id)
    if (!isPlainObject(item) || item.bedrock?.hidden) continue
    if (skipFillers && isFiller(item)) continue
    const override = typeof item.bedrock?.text === 'string' ? item.bedrock.text : ''
    let label = ''
    let sub = ''
    if (override) {
      const parts = override.split('\n')
      label = parts[0] ?? ''
      sub = parts.slice(1).join('\n')
    } else {
      label = typeof item.name === 'string' && item.name.trim() ? item.name : humanMaterial(item.material)
      const firstLore = (Array.isArray(item.lore) ? item.lore : []).find((l) => stripPrivateUse(l))
      if (includeLore && firstLore !== undefined) sub = safeText(firstLore)
    }
    buttons.push({
      id,
      paged: false,
      label,
      sub,
      item,
      image: item.bedrock?.image ?? null,
      choices: clickChoices(item),
    })
  }

  if (menu?.pages && pages > 1) {
    if (page > 1) buttons.push({ id: null, label: cfg['prev-button'] ?? `&e« Previous (${page - 1}/${pages})`, sub: '', item: { material: 'arrow' }, image: null, choices: [], paging: -1 })
    if (page < pages) buttons.push({ id: null, label: cfg['next-button'] ?? `&eNext (${page + 1}/${pages}) »`, sub: '', item: { material: 'arrow' }, image: null, choices: [], paging: 1 })
  }
  return { explicit: false, buttons }
}

/**
 * Computes the Bedrock Pocket UI (mobile) container grid for [menu]: chests/barrels/shulkers render in a 6-column
 * scrollable grid side-by-side with the player's inventory instead of Java's 9-column stacked layout.
 */
export function pocketGrid(menu, shownMenu = menu) {
  const type = safeText(menu?.type, 'chest').toLowerCase()
  const total = slotCount(menu ?? {})
  const columns = type === 'hopper' ? 5 : (type === 'dispenser' || type === 'dropper' || type === 'crafter') ? 3 : 6
  const slotMap = bySlot(shownMenu ?? {})
  const shownItems = isPlainObject(shownMenu?.items) ? shownMenu.items : {}
  const slots = []
  for (let slot = 0; slot < total; slot++) {
    const id = slotMap.get(slot)?.[0] ?? null
    const rawItem = id && Object.hasOwn(shownItems, id) ? shownItems[id] : null
    const item = isPlainObject(rawItem) ? rawItem : null
    const paged = Boolean(id && (id.startsWith('@element') || id === EMPTY))
    slots.push({
      slot,
      id: paged ? null : id,
      paged,
      item,
      accept: Boolean(item?.accept),
      choices: item ? clickChoices(item) : [],
    })
  }
  const isNineColContainer = type === 'chest' || type === 'shulker_box' || type === 'barrel'
  const wrapsNineCol = isNineColContainer && (total >= 18 || Boolean(menu?.matrix?.cells?.length))
  return { columns, total, wrapsNineCol, slots }
}

/**
 * Compatibility notes for [menu] when viewed on [device] (Java returns none).
 * Each note has `{ level: 'info' | 'warn', message: string }`.
 */
export function compatibilityNotes(menu, device, defaultMode = 'inventory') {
  if (!device || device.edition !== 'BEDROCK') return []
  const notes = []
  const cfg = isPlainObject(menu?.bedrock) ? menu.bedrock : {}
  const pres = presentationFor(menu, device, defaultMode)

  if (hasJavaGlyphs(menu?.title) && !cfg.title) {
    notes.push({ level: 'warn', message: 'Title uses Java font/glyph tags; set bedrock.title so Bedrock players see clean text.' })
  }

  const items = Object.entries(isPlainObject(menu?.items) ? menu.items : {}).filter(([, it]) => isPlainObject(it))
  const invItems = items.filter(([, it]) => Array.isArray(it['inventory-slots']) && it['inventory-slots'].length > 0)
  if (invItems.length > 0 && device.ui === 'POCKET' && pres.kind === 'inventory' && !cfg['inventory-overlay']) {
    notes.push({ level: 'info', message: `${invItems.length} item(s) use inventory-slots, which are skipped on Pocket UI unless bedrock.inventory-overlay is on.` })
  }

  if (device.ui === 'POCKET' && pres.kind === 'inventory') {
    const grid = pocketGrid(menu)
    if (grid.wrapsNineCol) {
      notes.push({ level: 'warn', message: 'Pocket UI displays chests in a 6-column scrollable grid instead of 9 columns, so 9-column borders and centered layouts wrap on mobile.' })
    }
    const loreClickItems = items.filter(([, it]) => clickChoices(it).length === 1 && Array.isArray(it.lore) && it.lore.length > 0)
    if (loreClickItems.length > 0) {
      notes.push({ level: 'info', message: `Mobile touch players cannot hover over ${loreClickItems.length} inventory item(s) to read lore before tapping.` })
    }
  }

  const acceptorCount = items.filter(([, it]) => Boolean(it.accept)).length
    + (menu?.pages?.item?.accept ? 1 : 0)
    + (isPlainObject(menu?.pages?.matrix?.templates) ? Object.values(menu.pages.matrix.templates).filter((it) => Boolean(it?.accept)).length : 0)
  const prefersForm = device.input === 'TOUCH' || device.input === 'CONTROLLER' || device.ui === 'POCKET'
  const wouldAutoForm = defaultMode === 'always-form' || (defaultMode === 'touch-form' && prefersForm)
  if (acceptorCount > 0 && pres.kind !== 'inventory') {
    notes.push({ level: 'warn', message: `${acceptorCount} item(s) accept deposited items, which only works in INVENTORY mode.` })
  } else if (acceptorCount > 0 && pres.kind === 'inventory' && wouldAutoForm && safeText(cfg.mode, 'AUTO').toUpperCase() === 'AUTO') {
    notes.push({ level: 'info', message: `Kept in INVENTORY mode on ${device.label} because ${acceptorCount} item(s) accept deposited items.` })
  }

  const multiClick = items.filter(([, it]) => clickChoices(it).length > 1)
  if (multiClick.length > 0 && (device.input === 'TOUCH' || device.input === 'CONTROLLER' || pres.kind === 'simple')) {
    const unlabeled = multiClick.filter(([, it]) => !it.bedrock?.['left-label'] && !it.bedrock?.['right-label'])
    if (cfg['action-picker'] === false) {
      notes.push({ level: 'warn', message: `${multiClick.length} item(s) have multiple click handlers, but bedrock.action-picker is off so only the first can run on ${device.label}.` })
    } else if (unlabeled.length > 0) {
      notes.push({ level: 'info', message: `${unlabeled.length} multi-click item(s) will open a Bedrock choice form; set bedrock.left-label / right-label for clearer button names.` })
    }
  }

  return notes
}
