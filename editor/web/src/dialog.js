// Pure Java 1.21.6+ dialog planning, automatic Bedrock form mapping, legacy Java fallback resolution,
// and compatibility notes for the web editor. Mirrors `DialogPlanner.kt` and `DialogFallbacks.kt`.

import { presentationFor, simpleFormButtons, stripPrivateUse, humanMaterial } from './bedrock.js'

/** Whether [menu] is configured as a dialog menu (via `dialog` block or `type = dialog`). */
export function isDialogMenu(menu) {
  if (!menu || typeof menu !== 'object') return false
  return Boolean(menu.dialog && typeof menu.dialog === 'object') || String(menu.type ?? '').trim().toLowerCase() === 'dialog'
}

/** Effective dialog config for [menu], synthesizing a default object when `type = dialog` omits `dialog`. */
export function effectiveDialog(menu) {
  if (!isDialogMenu(menu)) return null
  if (menu.dialog && typeof menu.dialog === 'object') return menu.dialog
  const hasItemsOrPages = hasMenuItemsOrPages(menu)
  return { kind: hasItemsOrPages ? 'MULTI_ACTION' : 'NOTICE' }
}

export function hasMenuItemsOrPages(menu) {
  return Object.keys(menu?.items ?? {}).length > 0 || Boolean(menu?.pages)
}

/** Resolves `AUTO` to the concrete dialog kind (`NOTICE`, `CONFIRMATION`, `MULTI_ACTION`, `DIALOG_LIST`, `SERVER_LINKS`). */
export function effectiveDialogKind(menu) {
  const cfg = effectiveDialog(menu)
  if (!cfg) return null
  const kind = String(cfg.kind ?? 'AUTO').toUpperCase()
  if (kind !== 'AUTO') return kind
  if (cfg.confirm || cfg.cancel) return 'CONFIRMATION'
  if (Array.isArray(cfg.dialogs) && cfg.dialogs.length) return 'DIALOG_LIST'
  if (Array.isArray(cfg.buttons) && cfg.buttons.length) return 'MULTI_ACTION'
  if (Array.isArray(cfg.inputs) && cfg.inputs.length) return 'CONFIRMATION'
  if (cfg.action) return 'NOTICE'
  return hasMenuItemsOrPages(menu) ? 'MULTI_ACTION' : 'NOTICE'
}

/** Returns the sole text input when [menu]'s dialog maps cleanly to a legacy anvil or chat prompt, or null otherwise. */
export function singleTextInput(menu) {
  const cfg = effectiveDialog(menu)
  if (!cfg) return null
  const inputs = Array.isArray(cfg.inputs) ? cfg.inputs : []
  if (inputs.length !== 1) return null
  const only = inputs[0]
  if (!only || String(only.type ?? '').toLowerCase() !== 'text') return null
  const kind = effectiveDialogKind(menu)
  const buttons = Array.isArray(cfg.buttons) ? cfg.buttons : []
  if (kind === 'CONFIRMATION' || kind === 'NOTICE') return only
  if (kind === 'MULTI_ACTION' && buttons.length <= 1 && !hasMenuItemsOrPages(menu)) return only
  return null
}

/** Which Bedrock Cumulus form kind best represents [menu]'s dialog (`custom`, `modal`, or `simple`). */
export function bedrockKindForDialog(menu) {
  const cfg = effectiveDialog(menu)
  if (!cfg) return 'simple'
  if (Array.isArray(cfg.inputs) && cfg.inputs.length) return 'custom'
  return effectiveDialogKind(menu) === 'CONFIRMATION' ? 'modal' : 'simple'
}

/**
 * Decides how [menu] will be presented on [device] across Java 1.21.6+, Java Legacy (< 1.21.6),
 * and Bedrock (PC, Mobile, Console), combining `DialogPlanner` and `BedrockPlanner`.
 */
export function stagePresentationFor(menu, device, defaultBedrockMode = 'inventory') {
  if (!isDialogMenu(menu)) {
    return presentationFor(menu, device, defaultBedrockMode)
  }
  const cfg = effectiveDialog(menu)
  const dialogKind = effectiveDialogKind(menu)

  if (device?.edition === 'BEDROCK') {
    if (menu.bedrock && typeof menu.bedrock === 'object') {
      return presentationFor(menu, device, defaultBedrockMode)
    }
    if (cfg['bedrock-mapping'] !== false) {
      return { kind: bedrockKindForDialog(menu), fromDialog: true, dialogKind, dialog: cfg }
    }
    return planLegacyFallback(menu, cfg, dialogKind)
  }

  if (!device?.legacy) {
    return { kind: 'dialog', dialogKind, dialog: cfg }
  }

  return planLegacyFallback(menu, cfg, dialogKind)
}

function planLegacyFallback(menu, cfg, dialogKind) {
  const hasItems = hasMenuItemsOrPages(menu)
  const mode = String(cfg.fallback ?? 'AUTO').toUpperCase()
  const redirect = typeof cfg['fallback-menu'] === 'string' && cfg['fallback-menu'].trim() ? cfg['fallback-menu'].trim() : null

  const autoFallback = (redir) => {
    if (redir) return { kind: 'redirect', menu: redir, fromDialog: true }
    if (hasItems) return { kind: 'inventory', fromDialog: true }
    const single = singleTextInput(menu)
    if (single) return { kind: 'anvil-fallback', field: single, dialog: cfg, dialogKind }
    return { kind: 'chest-fallback', dialog: cfg, dialogKind }
  }

  if (mode === 'MENU') return redirect ? { kind: 'redirect', menu: redirect, fromDialog: true } : autoFallback(null)
  if (mode === 'INVENTORY') return hasItems ? { kind: 'inventory', fromDialog: true } : { kind: 'chest-fallback', dialog: cfg, dialogKind }
  if (mode === 'ANVIL') {
    const single = singleTextInput(menu)
    if (single) return { kind: 'anvil-fallback', field: single, dialog: cfg, dialogKind }
    return hasItems ? { kind: 'inventory', fromDialog: true } : { kind: 'chest-fallback', dialog: cfg, dialogKind }
  }
  if (mode === 'CHAT') {
    const single = singleTextInput(menu)
    if (single) return { kind: 'chat-fallback', field: single, dialog: cfg, dialogKind }
    return hasItems ? { kind: 'inventory', fromDialog: true } : { kind: 'chest-fallback', dialog: cfg, dialogKind }
  }
  return autoFallback(redirect)
}

/**
 * Converts a [DialogMenu] into the Bedrock preview data structure consumed by `bedrockPreview.js`.
 */
export function dialogToBedrockForm(menu, shownMenu = menu, paging = { page: 1, pages: 1 }) {
  const cfg = effectiveDialog(menu) ?? {}
  const dialogKind = effectiveDialogKind(menu)
  const title = stripPrivateUse(cfg.title || shownMenu?.title || menu?.title || '')
  const bodyLines = (Array.isArray(cfg.body) ? cfg.body : []).map((el) => {
    if (!el || typeof el !== 'object') return ''
    const t = String(el.type ?? '').toLowerCase()
    if (t === 'text') return String(el.text ?? '')
    if (t === 'item') {
      const name = el.item?.name?.trim() || humanMaterial(el.item?.material)
      return el.description ? `${name}\n${el.description}` : name
    }
    return ''
  }).filter(Boolean)
  const content = bodyLines.join('\n\n')

  const inputs = Array.isArray(cfg.inputs) ? cfg.inputs : []
  if (inputs.length > 0) {
    const fields = [
      ...bodyLines.map((text) => ({ type: 'label', text })),
      ...inputs.map((inp) => {
        const type = String(inp?.type ?? '').toLowerCase()
        if (type === 'text') return { type: 'input', id: inp.id, text: inp.label ?? '', placeholder: inp.placeholder ?? '', default: inp.initial ?? '' }
        if (type === 'boolean') return { type: 'toggle', id: inp.id, text: inp.label ?? '', default: Boolean(inp.initial) }
        if (type === 'number-range') return { type: 'slider', id: inp.id, text: inp.label ?? '', min: inp.start ?? 0, max: inp.end ?? 100, step: inp.step ?? 1, default: inp.initial ?? ((inp.start ?? 0) + (inp.end ?? 100)) / 2 }
        if (type === 'single-option') {
          const opts = Array.isArray(inp.options) ? inp.options : []
          const defIdx = Math.max(0, opts.findIndex((o) => Boolean(o?.initial)))
          return { type: 'dropdown', id: inp.id, text: inp.label ?? '', options: opts.map((o) => o?.display || o?.id || ''), default: defIdx }
        }
        return { type: 'label', text: '' }
      }),
    ]
    const multiButtons = dialogKind === 'MULTI_ACTION' && Array.isArray(cfg.buttons) ? cfg.buttons : []
    if (multiButtons.length > 1) {
      fields.push({ type: 'dropdown', id: 'action', text: 'Action', options: multiButtons.map((b) => b?.label ?? ''), default: 0 })
    }
    return { kind: 'custom', title, content: '', fields }
  }

  if (dialogKind === 'CONFIRMATION') {
    return {
      kind: 'modal',
      title,
      content,
      confirm: { text: cfg.confirm?.label || '&aConfirm' },
      cancel: { text: cfg.cancel?.label || '&cCancel' },
    }
  }

  // SimpleForm mapping (NOTICE, MULTI_ACTION, DIALOG_LIST, SERVER_LINKS)
  const buttons = []
  if (dialogKind === 'NOTICE') {
    const b = cfg.action ?? { label: 'Done' }
    buttons.push({ id: null, label: b.label ?? 'Done', sub: b.tooltip ?? '', item: b.material ? { material: b.material } : null, image: b.image ?? null, choices: [] })
  } else if (dialogKind === 'DIALOG_LIST') {
    for (const child of (Array.isArray(cfg.dialogs) ? cfg.dialogs : [])) {
      buttons.push({ id: null, label: String(child), sub: 'Opens dialog menu', item: { material: 'book' }, image: null, choices: [] })
    }
    if (cfg.exit) buttons.push({ id: null, label: cfg.exit.label ?? 'Back', sub: cfg.exit.tooltip ?? '', item: cfg.exit.material ? { material: cfg.exit.material } : null, image: cfg.exit.image ?? null, choices: [] })
  } else if (dialogKind === 'SERVER_LINKS') {
    buttons.push({ id: null, label: 'Server Links', sub: 'Populated from server-links at runtime', item: { material: 'paper' }, image: null, choices: [] })
    if (cfg.exit) buttons.push({ id: null, label: cfg.exit.label ?? 'Close', sub: cfg.exit.tooltip ?? '', item: null, image: cfg.exit.image ?? null, choices: [] })
  } else if (Array.isArray(cfg.buttons) && cfg.buttons.length) {
    for (const b of cfg.buttons) {
      buttons.push({ id: null, label: b.label ?? '', sub: b.tooltip ?? '', item: b.material ? { material: b.material } : null, image: b.image ?? null, choices: [] })
    }
    if (cfg.exit) buttons.push({ id: null, label: cfg.exit.label ?? 'Close', sub: cfg.exit.tooltip ?? '', item: cfg.exit.material ? { material: cfg.exit.material } : null, image: cfg.exit.image ?? null, choices: [] })
  } else if (hasMenuItemsOrPages(menu)) {
    const auto = simpleFormButtons({ ...menu, bedrock: { 'skip-fillers': cfg['skip-fillers'], 'prev-button': cfg['prev-button'], 'next-button': cfg['next-button'] } }, shownMenu, paging)
    buttons.push(...auto.buttons)
    if (cfg.exit) buttons.push({ id: null, label: cfg.exit.label ?? 'Close', sub: cfg.exit.tooltip ?? '', item: null, image: cfg.exit.image ?? null, choices: [] })
  }

  return { kind: 'simple', title, content, buttons }
}

/**
 * Compatibility notes for a dialog menu when previewed on [device].
 * Each note has `{ level: 'info' | 'warn', message: string }`.
 */
export function dialogCompatibilityNotes(menu, device) {
  if (!isDialogMenu(menu)) return []
  const notes = []
  const cfg = effectiveDialog(menu) ?? {}
  const inputs = Array.isArray(cfg.inputs) ? cfg.inputs : []
  const kind = effectiveDialogKind(menu)

  if (!device?.legacy && device?.edition === 'JAVA') {
    const cancelHasActions = (Array.isArray(cfg.cancel?.actions) && cfg.cancel.actions.length > 0)
      || (Array.isArray(cfg.exit?.actions) && cfg.exit.actions.length > 0)
    if (cfg['can-close-with-escape'] !== false && cancelHasActions) {
      notes.push({ level: 'warn', message: 'Pressing Escape closes Java dialogs client-side without notifying the server; cancel/exit actions only run when clicking the button (or set can-close-with-escape = false).' })
    }
    if (inputs.some((f) => String(f?.type ?? '').toLowerCase() === 'text' && f?.placeholder)) {
      notes.push({ level: 'info', message: 'Java dialogs do not display placeholder hints inside text inputs; placeholder text is shown on auto-mapped Bedrock CustomForms.' })
    }
    const longOptions = inputs.filter((f) => String(f?.type ?? '').toLowerCase() === 'single-option' && Array.isArray(f.options) && f.options.length > 8)
    if (longOptions.length > 0) {
      notes.push({ level: 'info', message: `${longOptions.length} single-option input(s) have more than 8 choices; Java renders single-option as a click-to-cycle button.` })
    }
    if (cfg['after-action'] === 'WAIT_FOR_RESPONSE' || cfg['after-action'] === 'wait_for_response') {
      notes.push({ level: 'info', message: 'WAIT_FOR_RESPONSE holds a transition screen until actions open a new dialog/menu or the server closes it.' })
    }
  }

  if (device?.legacy) {
    const pres = planLegacyFallback(menu, cfg, kind)
    if (pres.kind === 'anvil-fallback') {
      notes.push({ level: 'info', message: `Java < 1.21.6 clients will get an Anvil rename prompt for '${pres.field.id}'.` })
    } else if (pres.kind === 'chat-fallback') {
      notes.push({ level: 'info', message: `Java < 1.21.6 clients will answer '${pres.field.id}' in chat.` })
    } else if (pres.kind === 'chest-fallback') {
      notes.push({ level: 'info', message: 'Java < 1.21.6 clients will get an auto-generated interactive chest GUI matching this dialog.' })
    } else if (pres.kind === 'inventory') {
      notes.push({ level: 'info', message: 'Java < 1.21.6 clients will open this menu\'s own items inventory.' })
    } else if (pres.kind === 'redirect') {
      notes.push({ level: 'info', message: `Java < 1.21.6 clients will be redirected to '${pres.menu}'.` })
    }
  }

  if (device?.edition === 'BEDROCK') {
    if (menu.bedrock && typeof menu.bedrock === 'object') {
      notes.push({ level: 'info', message: 'Explicit bedrock settings are present and override automatic dialog-to-Bedrock form mapping.' })
    } else if (cfg['bedrock-mapping'] === false) {
      notes.push({ level: 'warn', message: 'dialog.bedrock-mapping is false; Bedrock players will receive the legacy Java fallback instead of a native Bedrock form.' })
    } else {
      notes.push({ level: 'info', message: `Automatically mapped from dialog to a native Bedrock ${bedrockKindForDialog(menu).toUpperCase()} form.` })
    }
  }

  return notes
}
