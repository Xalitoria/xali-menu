// Renders native Java 1.21.6+ Dialog previews and legacy Java (< 1.21.6) fallback previews inside the editor stage.

import { h } from './dom.js'
import { icon } from './icons.js'
import { services } from './services.js'
import { mcTextCanvas } from './textpreview.js'
import { viewOf } from './scale.js'
import { TEMPLATE } from './pages.js'
import { simpleFormButtons } from './bedrock.js'
import { effectiveDialog, effectiveDialogKind, hasMenuItemsOrPages, dialogCompatibilityNotes } from './dialog.js'

const mcText = (text, options = {}) => mcTextCanvas(services.text, text, options)

/** Top status & compatibility strip shown above Java Dialog and Legacy Fallback stage previews. */
export function dialogBanner(app, device, presentation) {
  const menu = app.store.value
  const notes = dialogCompatibilityNotes(menu, device)
  const label = {
    dialog: `Native Dialog (${presentation.dialogKind})`,
    'anvil-fallback': `Legacy Fallback · Anvil Prompt (${presentation.field?.id ?? 'input'})`,
    'chat-fallback': `Legacy Fallback · Chat Prompt (${presentation.field?.id ?? 'input'})`,
    'chest-fallback': `Legacy Fallback · Auto Chest (${presentation.dialogKind})`,
    redirect: `Legacy Fallback · Redirects to ${presentation.menu}`,
    inventory: 'Legacy Fallback · Menu Items Inventory',
  }[presentation.kind] ?? presentation.kind

  return h('div', { class: 'bedrock-banner dialog-banner' },
    h('div', { class: 'bedrock-banner-head' },
      h('span', { class: 'bedrock-pill' }, `${device.label} · ${label}`),
      h('div', { class: 'bedrock-banner-actions' },
        h('button', { class: 'small', onclick: () => { app.editor.popover = 'dialog'; app.draw() } }, 'Dialog settings'))),
    notes.length > 0 && h('ul', { class: 'bedrock-notes' },
      notes.map((n) => h('li', { class: n.level }, n.message))))
}

/** Interactive preview of a native Minecraft Java 1.21.6+ Dialog screen. */
export function dialogView(app, device, presentation) {
  const menu = app.store.value
  const shown = app.shownMenu()
  const cfg = effectiveDialog(menu) ?? {}
  const kind = effectiveDialogKind(menu) ?? 'NOTICE'
  const title = cfg.title || shown.title || menu.title || ''
  const view = viewOf(2)

  const titleOpts = { scale: 2, color: '#ffffff', shadow: true, maxWidth: 260 }
  const bodyOpts = { scale: 1.75, color: '#e6e6e6', shadow: true, maxWidth: 260, lineHeight: 10 }
  const labelOpts = { scale: 1.75, color: '#f0f0f0', shadow: true, maxWidth: 240 }
  const btnOpts = { scale: 1.75, color: '#ffffff', shadow: true, maxWidth: 160, align: 'center' }

  const bodyElements = (Array.isArray(cfg.body) ? cfg.body : []).map((el) => {
    const t = String(el?.type ?? '').toLowerCase()
    if (t === 'text') {
      return h('div', { class: 'dialog-body-text' }, mcText(el.text ?? '', bodyOpts))
    }
    if (t === 'item') {
      const thumb = el.item ? icon(el.item, view.device, view.ratio, { contain: true }) : null
      return h('div', { class: 'dialog-body-item' },
        h('span', { class: 'dialog-item-icon', title: el.item?.material ?? 'item' }, thumb),
        h('div', { class: 'dialog-item-desc' },
          el.item?.name && mcText(el.item.name, labelOpts),
          el.description && mcText(el.description, bodyOpts)))
    }
    return null
  }).filter(Boolean)

  const inputElements = (Array.isArray(cfg.inputs) ? cfg.inputs : []).map((field) => renderDialogInput(field, labelOpts))

  const openSettings = () => { app.editor.popover = 'dialog'; app.draw() }
  const actionSection = renderDialogActions(app, menu, shown, cfg, kind, btnOpts, openSettings)
  const footerSection = renderDialogFooter(cfg, kind, btnOpts, openSettings)

  return h('div', { class: 'dialog-frame' },
    h('div', { class: 'dialog-header' },
      h('span', { class: 'dialog-title' }, mcText(title, titleOpts)),
      h('span', {
        class: 'dialog-warn-icon',
        title: 'Mojang renders this warning button on every server-defined custom dialog (cannot be hidden server-side).',
      }, '⚠')),
    h('div', { class: 'dialog-scroll' },
      bodyElements.length > 0 && h('div', { class: 'dialog-body' }, bodyElements),
      inputElements.length > 0 && h('div', { class: 'dialog-inputs' }, inputElements),
      actionSection,
      bodyElements.length === 0 && inputElements.length === 0 && !actionSection &&
        h('p', { class: 'muted dialog-empty' }, 'No body, inputs, or buttons yet. Click Dialog settings to configure this dialog.')),
    footerSection && h('div', { class: 'dialog-footer' }, footerSection))
}

function renderDialogInput(field, labelOpts) {
  const type = String(field?.type ?? '').toLowerCase()
  const idChip = field?.id ? h('code', { class: 'bedrock-var' }, `{${field.id}}`) : null
  switch (type) {
    case 'text': {
      const multi = Boolean(field.multiline || field['max-lines'] || field.height)
      const labelVisible = field['label-visible'] !== false
      return h('div', { class: 'dialog-input' },
        h('div', { class: 'dialog-input-head' },
          labelVisible ? mcText(field.label ?? '', labelOpts) : h('span', { class: 'muted' }, `${field.label || field.id} (hidden label)`),
          field.match && h('code', { class: 'dialog-tag', title: `Regex validation: ${field.match}` }, `/${field.match}/`),
          idChip),
        multi
          ? h('textarea', { class: 'dialog-textbox multi', rows: Math.min(field['max-lines'] ?? 3, 5), readonly: true }, field.initial ?? '')
          : h('input', { type: 'text', class: 'dialog-textbox', value: field.initial ?? '', readonly: true }))
    }
    case 'boolean':
      return h('div', { class: 'dialog-input bool' },
        h('span', { class: `dialog-checkbox ${field.initial ? 'on' : ''}` }, field.initial ? '✓' : ''),
        h('span', { class: 'dialog-input-label' }, mcText(field.label ?? '', labelOpts)),
        idChip)
    case 'number-range': {
      const start = field.start ?? 0
      const end = field.end ?? 100
      const step = field.step ?? 1
      const val = field.initial ?? (start + end) / 2
      return h('div', { class: 'dialog-input' },
        h('div', { class: 'dialog-input-head' },
          mcText(field.label ?? '', labelOpts),
          h('span', { class: 'dialog-tag' }, `${val} (${start}..${end}${field.step ? `, step ${step}` : ''})`),
          idChip),
        h('input', { type: 'range', class: 'dialog-slider', min: start, max: end, step, value: val, disabled: true }))
    }
    case 'single-option': {
      const opts = Array.isArray(field.options) ? field.options : []
      const initial = opts.find((o) => Boolean(o?.initial)) ?? opts[0]
      const chosenLabel = initial ? (initial.display || initial.id || '') : '(no options)'
      const text = field['label-visible'] === false ? chosenLabel : `${field.label ?? ''}: ${chosenLabel}`
      return h('div', { class: 'dialog-input' },
        h('div', { class: 'dialog-input-head' },
          h('span', { class: 'muted' }, `Single option (${opts.length} choices)`),
          idChip),
        h('div', { class: 'mc-dialog-btn option' }, mcText(text, { scale: 1.75, color: '#ffffff', shadow: true, maxWidth: 240, align: 'center' })))
    }
    default:
      return h('div', { class: 'dialog-input muted' }, `Input (${type || 'unknown'})`)
  }
}

function renderDialogActions(app, menu, shown, cfg, kind, btnOpts, openSettings) {
  const cols = Math.max(1, Math.min(8, Number(cfg.columns ?? 2) || 2))
  if (kind === 'MULTI_ACTION') {
    const explicit = Array.isArray(cfg.buttons) && cfg.buttons.length > 0
    if (explicit) {
      return h('div', { class: 'dialog-grid', style: `--dialog-cols:${cols}` },
        cfg.buttons.map((b) => h('button', {
          class: 'mc-dialog-btn',
          title: b.tooltip ?? b.click?.value ?? '',
          onclick: openSettings,
        }, mcText(b.label ?? '', btnOpts))))
    }
    if (hasMenuItemsOrPages(menu)) {
      const { buttons } = simpleFormButtons(
        { ...menu, bedrock: { 'skip-fillers': cfg['skip-fillers'], 'prev-button': cfg['prev-button'], 'next-button': cfg['next-button'] } },
        shown,
        { page: app.page, pages: app.previewPages() },
      )
      return h('div', { class: 'dialog-grid', style: `--dialog-cols:${cols}` },
        buttons.map((b) => h('button', {
          class: `mc-dialog-btn ${b.id && b.id === app.picked.item ? 'active' : ''}`,
          title: b.sub ?? '',
          onclick: () => {
            if (b.paging) app.turnPage(b.paging)
            else if (b.id) app.pickItem(b.id)
            else if (b.paged) app.pickItem(TEMPLATE)
            else openSettings()
          },
        }, mcText(b.label ?? '', btnOpts))))
    }
    return null
  }
  if (kind === 'DIALOG_LIST') {
    const list = Array.isArray(cfg.dialogs) ? cfg.dialogs : []
    return h('div', { class: 'dialog-grid', style: `--dialog-cols:${cols}` },
      list.map((child) => h('button', {
        class: 'mc-dialog-btn',
        title: `Opens dialog menu '${child}'`,
        onclick: () => {
          if (app.server && app.menuNames?.includes(child)) app.open(child)
          else openSettings()
        },
      }, mcText(String(child), btnOpts))))
  }
  if (kind === 'SERVER_LINKS') {
    return h('div', { class: 'dialog-grid', style: `--dialog-cols:${cols}` },
      ['Website', 'Discord', 'Store', 'Support'].map((sample) => h('button', {
        class: 'mc-dialog-btn muted-sample',
        title: 'Populated automatically from the server\'s configured server-links at runtime.',
        onclick: openSettings,
      }, mcText(sample, btnOpts))))
  }
  return null
}

function renderDialogFooter(cfg, kind, btnOpts, openSettings) {
  if (kind === 'CONFIRMATION') {
    const yes = cfg.confirm ?? { label: '&aConfirm' }
    const no = cfg.cancel ?? { label: '&cCancel' }
    return h('div', { class: 'dialog-footer-pair' },
      h('button', { class: 'mc-dialog-btn', title: yes.tooltip ?? '', onclick: openSettings }, mcText(yes.label ?? '&aConfirm', btnOpts)),
      h('button', { class: 'mc-dialog-btn', title: no.tooltip ?? '', onclick: openSettings }, mcText(no.label ?? '&cCancel', btnOpts)))
  }
  if (kind === 'NOTICE') {
    const act = cfg.action ?? { label: 'Done' }
    return h('button', { class: 'mc-dialog-btn single', title: act.tooltip ?? '', onclick: openSettings }, mcText(act.label ?? 'Done', btnOpts))
  }
  if (cfg.exit) {
    return h('button', { class: 'mc-dialog-btn single', title: cfg.exit.tooltip ?? '', onclick: openSettings }, mcText(cfg.exit.label ?? 'Close', btnOpts))
  }
  return null
}

/** Preview for legacy Java (< 1.21.6) clients opening a dialog menu. */
export function legacyFallbackView(app, device, presentation) {
  const menu = app.store.value
  const cfg = presentation.dialog ?? effectiveDialog(menu) ?? {}
  const title = cfg.title || menu.title || ''
  const titleOpts = { scale: 2, color: '#3f3f3f', shadow: false, maxWidth: 220 }

  if (presentation.kind === 'redirect') {
    const canJump = Boolean(app.server && app.menuNames?.includes(presentation.menu))
    return h('div', { class: 'bedrock-frame wide' },
      h('div', { class: 'bedrock-header' }, h('span', { class: 'bedrock-title' }, 'Legacy Java Fallback Redirect')),
      h('div', { class: 'bedrock-body redirect' },
        h('p', null, 'Java < 1.21.6 clients opening this dialog menu are redirected to ', h('code', null, presentation.menu), '.'),
        canJump && h('button', { class: 'primary', onclick: () => app.open(presentation.menu) }, `Open ${presentation.menu}`)))
  }

  if (presentation.kind === 'anvil-fallback') {
    const field = presentation.field ?? {}
    return h('div', { class: 'legacy-anvil-frame' },
      h('div', { class: 'legacy-anvil-head' },
        h('span', { class: 'legacy-anvil-hammer' }, '⚒'),
        mcText(title, titleOpts)),
      h('div', { class: 'legacy-anvil-bar' },
        h('input', { type: 'text', class: 'dialog-textbox', value: field.initial ?? '', readonly: true })),
      h('div', { class: 'legacy-anvil-slots' },
        h('span', { class: 'legacy-slot' }, icon({ material: 'paper' }, 32, 1, { contain: true })),
        h('span', { class: 'legacy-plus' }, '+'),
        h('span', { class: 'legacy-slot empty' }),
        h('span', { class: 'legacy-plus' }, '→'),
        h('span', { class: 'legacy-slot result', title: 'Click result paper to submit' }, icon({ material: 'paper' }, 32, 1, { contain: true }))),
      h('p', { class: 'muted legacy-hint' }, `Binds reply to {${field.id}} (and {input}). Closing the anvil runs cancel actions.`))
  }

  if (presentation.kind === 'chat-fallback') {
    const field = presentation.field ?? {}
    return h('div', { class: 'legacy-chat-frame' },
      h('div', { class: 'legacy-chat-title' }, 'Chat Input Fallback'),
      ...(Array.isArray(cfg.body) ? cfg.body.filter((b) => b?.type === 'text').map((b) => h('div', { class: 'legacy-chat-line' }, mcText(b.text ?? '', { scale: 1.75, color: '#ffffff', shadow: true, maxWidth: 280 }))) : []),
      field.label && h('div', { class: 'legacy-chat-line' }, mcText(field.label, { scale: 1.75, color: '#e6e6e6', shadow: true, maxWidth: 280 })),
      h('div', { class: 'legacy-chat-box' }, `Type value for {${field.id}} in chat (hidden from other players)...`))
  }

  // Synthesized interactive chest fallback preview (9-column grid mirroring `DialogFallbacks.kt`)
  return renderFallbackChest(app, menu, cfg, presentation.dialogKind ?? effectiveDialogKind(menu) ?? 'NOTICE', title)
}

function centeredRow(row, count) {
  const n = Math.max(0, Math.min(9, count))
  const start = Math.floor((9 - n) / 2)
  return Array.from({ length: n }, (_, i) => row * 9 + start + i)
}

function renderFallbackChest(app, menu, cfg, kind, title) {
  const view = viewOf(2)
  const bodyItems = (Array.isArray(cfg.body) ? cfg.body : []).map((el) => {
    const t = String(el?.type ?? '').toLowerCase()
    if (t === 'item') return { item: el.item ?? { material: 'stone' }, tip: el.description || el.item?.name || el.item?.material || 'Item' }
    if (t === 'text') return { item: { material: 'paper' }, tip: el.text || 'Body text' }
    return null
  }).filter(Boolean)

  const contentItems = []
  for (const field of (Array.isArray(cfg.inputs) ? cfg.inputs : [])) {
    const t = String(field?.type ?? '').toLowerCase()
    if (t === 'text') contentItems.push({ item: { material: 'name_tag' }, tip: `${field.label || field.id} (Text · click edits in anvil)`, tag: 'TXT' })
    else if (t === 'boolean') contentItems.push({ item: { material: field.initial ? 'lime_dye' : 'gray_dye' }, tip: `${field.label || field.id} (Toggle · click flips)`, tag: field.initial ? 'ON' : 'OFF' })
    else if (t === 'number-range') contentItems.push({ item: { material: 'repeater' }, tip: `${field.label || field.id} (${field.start ?? 0}..${field.end ?? 100} · left + / right -)`, tag: 'NUM' })
    else if (t === 'single-option') contentItems.push({ item: { material: 'compass' }, tip: `${field.label || field.id} (Option · click cycles)`, tag: 'OPT' })
  }
  if (kind === 'MULTI_ACTION') {
    for (const btn of (Array.isArray(cfg.buttons) ? cfg.buttons : [])) {
      contentItems.push({ item: { material: btn.material || 'paper' }, tip: btn.label || 'Button' })
    }
  } else if (kind === 'DIALOG_LIST') {
    for (const child of (Array.isArray(cfg.dialogs) ? cfg.dialogs : [])) {
      contentItems.push({ item: { material: 'book' }, tip: `Open dialog: ${child}` })
    }
  } else if (kind === 'SERVER_LINKS') {
    contentItems.push({ item: { material: 'enchanted_book' }, tip: 'Server Links (populated at runtime)' })
  }

  const bodyRows = bodyItems.length > 0 ? 1 : 0
  const contentRows = Math.max(1, Math.ceil(contentItems.length / 9))
  const totalRows = Math.max(3, Math.min(6, bodyRows + contentRows + 1))
  const totalSlots = totalRows * 9
  const slots = new Array(totalSlots).fill(null)

  centeredRow(0, bodyItems.length).forEach((s, i) => { slots[s] = bodyItems[i] })
  const contentStart = bodyRows
  const maxContent = (totalRows - 1 - contentStart) * 9
  const shownContent = contentItems.slice(0, maxContent)
  const rowsUsed = Math.ceil(shownContent.length / 9)
  for (let r = 0; r < rowsUsed; r++) {
    const slice = shownContent.slice(r * 9, r * 9 + 9)
    centeredRow(contentStart + r, slice.length).forEach((s, i) => { slots[s] = slice[i] })
  }

  const footerBase = (totalRows - 1) * 9
  if (kind === 'CONFIRMATION') {
    slots[footerBase + 3] = { item: { material: cfg.confirm?.material || 'lime_concrete' }, tip: cfg.confirm?.label || 'Confirm', tag: 'OK' }
    slots[footerBase + 5] = { item: { material: cfg.cancel?.material || 'red_concrete' }, tip: cfg.cancel?.label || 'Cancel', tag: 'NO' }
  } else if (kind === 'NOTICE') {
    slots[footerBase + 4] = { item: { material: cfg.action?.material || 'lime_concrete' }, tip: cfg.action?.label || 'Done', tag: 'OK' }
  } else if (cfg.exit) {
    slots[footerBase + 4] = { item: { material: cfg.exit.material || 'red_concrete' }, tip: cfg.exit.label || 'Exit', tag: 'EXIT' }
  } else {
    slots[footerBase + 4] = { item: { material: 'barrier' }, tip: 'Close', tag: 'X' }
  }

  return h('div', { class: 'bedrock-frame legacy-chest-frame' },
    h('div', { class: 'bedrock-header' },
      h('span', { class: 'bedrock-title' }, mcText(title, { scale: 1.75, color: '#1f1f1f', shadow: false, maxWidth: 260 })),
      h('span', { class: 'muted' }, `${totalSlots} slots · auto fallback`)),
    h('div', { class: 'legacy-chest-grid' },
      slots.map((entry, idx) => h('button', {
        class: `pocket-slot ${entry ? 'filled' : ''}`,
        title: entry ? `Slot ${idx} · ${entry.tip}` : `Slot ${idx} · empty`,
        onclick: () => { app.editor.popover = 'dialog'; app.draw() },
      },
      entry && icon(entry.item, view.device, view.ratio, { contain: true }),
      h('span', { class: 'pocket-slot-num' }, String(idx)),
      entry?.tag && h('span', { class: 'pocket-tag' }, entry.tag)))))
}
