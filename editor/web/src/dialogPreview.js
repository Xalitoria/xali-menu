// Renders native Java 1.21.6+ Dialog previews and legacy Java (< 1.21.6) fallback previews inside the editor stage.

import { h } from './shared/dom.js'
import { isPlainObject, safeText } from './shared/util.js'
import { icon } from './shared/icons.js'
import { services } from './services.js'
import { mcTextCanvas } from './shared/textpreview.js'
import { viewOf } from './shared/scale.js'
import { TEMPLATE } from './pages.js'
import { simpleFormButtons } from './bedrock.js'
import { effectiveDialog, effectiveDialogKind, hasMenuItemsOrPages, dialogCompatibilityNotes } from './dialog.js'

const mcText = (text, options = {}) => mcTextCanvas(services.text, text, options)

/** Top status & compatibility strip shown above Java Dialog and Legacy Fallback stage previews. */
export function dialogBanner(app, device, presentation) {
  const menu = app.store.value
  const notes = dialogCompatibilityNotes(menu, device)
  const label = {
    dialog: `Native Dialog (${safeText(presentation.dialogKind)})`,
    'anvil-fallback': `Legacy Fallback · Anvil Prompt (${safeText(presentation.field?.id, 'input')})`,
    'chat-fallback': `Legacy Fallback · Chat Prompt (${safeText(presentation.field?.id, 'input')})`,
    'chest-fallback': `Legacy Fallback · Auto Chest (${safeText(presentation.dialogKind)})`,
    redirect: `Legacy Fallback · Redirects to ${safeText(presentation.menu)}`,
    inventory: 'Legacy Fallback · Menu Items Inventory',
  }[presentation.kind] ?? safeText(presentation.kind)

  return h('div', { class: 'bedrock-banner dialog-banner' },
    h('div', { class: 'bedrock-banner-head' },
      h('span', { class: 'bedrock-pill' }, `${safeText(device.label)} · ${label}`),
      h('div', { class: 'bedrock-banner-actions' },
        h('button', { class: 'small', onclick: () => { if (app.editor.popover !== 'dialog' && !app.commitActiveField()) return; app.editor.popover = 'dialog'; app.draw() } }, 'Dialog settings'))),
    notes.length > 0 && h('ul', { class: 'bedrock-notes' },
      notes.map((n) => h('li', { class: n.level }, safeText(n.message)))))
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
    if (!isPlainObject(el)) return null
    const t = safeText(el.type).toLowerCase()
    if (t === 'text') {
      return h('div', { class: 'dialog-body-text' }, mcText(el.text ?? '', bodyOpts))
    }
    if (t === 'item') {
      const thumb = el.item ? icon(el.item, view.device, view.ratio, { contain: true }) : null
      return h('div', { class: 'dialog-body-item' },
        h('span', { class: 'dialog-item-icon', title: safeText(el.item?.material, 'item') }, thumb),
        h('div', { class: 'dialog-item-desc' },
          el.item?.name && mcText(el.item.name, labelOpts),
          el.description && mcText(el.description, bodyOpts)))
    }
    return null
  }).filter(Boolean)

  const inputElements = (Array.isArray(cfg.inputs) ? cfg.inputs : []).map((field) => renderDialogInput(field, labelOpts))

  const openSettings = () => { if (app.editor.popover !== 'dialog' && !app.commitActiveField()) return; app.editor.popover = 'dialog'; app.draw() }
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
  if (!isPlainObject(field)) return null
  const type = safeText(field.type).toLowerCase()
  const idChip = safeText(field.id) ? h('code', { class: 'bedrock-var' }, `{${safeText(field.id)}}`) : null
  switch (type) {
    case 'text': {
      const multi = Boolean(field.multiline || field['max-lines'] || field.height)
      const labelVisible = field['label-visible'] !== false
      return h('div', { class: 'dialog-input' },
        h('div', { class: 'dialog-input-head' },
          labelVisible ? mcText(safeText(field.label), labelOpts) : h('span', { class: 'muted' }, `${safeText(field.label) || safeText(field.id)} (hidden label)`),
          safeText(field.match) && h('code', { class: 'dialog-tag', title: `Regex validation: ${safeText(field.match)}` }, `/${safeText(field.match)}/`),
          idChip),
        multi
          ? h('textarea', { class: 'dialog-textbox multi', rows: Math.min(typeof field['max-lines'] === 'number' && Number.isFinite(field['max-lines']) ? field['max-lines'] : 3, 5), readonly: true }, safeText(field.initial))
          : h('input', { type: 'text', class: 'dialog-textbox', value: safeText(field.initial), readonly: true }))
    }
    case 'boolean':
      return h('div', { class: 'dialog-input bool' },
        h('span', { class: `dialog-checkbox ${field.initial ? 'on' : ''}` }, field.initial ? '✓' : ''),
        h('span', { class: 'dialog-input-label' }, mcText(field.label ?? '', labelOpts)),
        idChip)
    case 'number-range': {
      const start = typeof field.start === 'number' && Number.isFinite(field.start) ? field.start : 0
      const end = typeof field.end === 'number' && Number.isFinite(field.end) ? field.end : 100
      const step = typeof field.step === 'number' && Number.isFinite(field.step) ? field.step : 1
      const val = typeof field.initial === 'number' && Number.isFinite(field.initial) ? field.initial : (start + end) / 2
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
      const chosenLabel = initial ? (safeText(initial.display) || safeText(initial.id)) : '(no options)'
      const text = field['label-visible'] === false ? chosenLabel : `${safeText(field.label)}: ${chosenLabel}`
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
  const rawCols = typeof cfg.columns === 'number' ? cfg.columns : (typeof cfg.columns === 'string' ? Number(cfg.columns) : 2)
  const cols = Math.max(1, Math.min(8, Number.isFinite(rawCols) && rawCols > 0 ? Math.trunc(rawCols) : 2))
  if (kind === 'MULTI_ACTION') {
    const explicit = Array.isArray(cfg.buttons) && cfg.buttons.length > 0
    if (explicit) {
      return h('div', { class: 'dialog-grid', style: `--dialog-cols:${cols}` },
        cfg.buttons.filter(isPlainObject).map((b) => h('button', {
          class: 'mc-dialog-btn',
          title: safeText(b.tooltip) || safeText(b.click?.value),
          onclick: openSettings,
        }, mcText(safeText(b.label), btnOpts))))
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
      list.map((child) => {
        const label = safeText(child)
        return h('button', {
          class: 'mc-dialog-btn',
          title: `Opens dialog menu '${label}'`,
          onclick: () => {
            if (app.server && label && app.menuNames?.includes(label)) app.open(label)
            else openSettings()
          },
        }, mcText(label, btnOpts))
      }))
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
    const yes = isPlainObject(cfg.confirm) ? cfg.confirm : { label: '&aConfirm' }
    const no = isPlainObject(cfg.cancel) ? cfg.cancel : { label: '&cCancel' }
    return h('div', { class: 'dialog-footer-pair' },
      h('button', { class: 'mc-dialog-btn', title: safeText(yes.tooltip), onclick: openSettings }, mcText(safeText(yes.label, '&aConfirm'), btnOpts)),
      h('button', { class: 'mc-dialog-btn', title: safeText(no.tooltip), onclick: openSettings }, mcText(safeText(no.label, '&cCancel'), btnOpts)))
  }
  if (kind === 'NOTICE') {
    const act = isPlainObject(cfg.action) ? cfg.action : { label: 'Done' }
    return h('button', { class: 'mc-dialog-btn single', title: safeText(act.tooltip), onclick: openSettings }, mcText(safeText(act.label, 'Done'), btnOpts))
  }
  if (isPlainObject(cfg.exit)) {
    return h('button', { class: 'mc-dialog-btn single', title: safeText(cfg.exit.tooltip), onclick: openSettings }, mcText(safeText(cfg.exit.label, 'Close'), btnOpts))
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
    const targetMenu = safeText(presentation.menu)
    const canJump = Boolean(app.server && targetMenu && app.menuNames?.includes(targetMenu))
    return h('div', { class: 'bedrock-frame wide' },
      h('div', { class: 'bedrock-header' }, h('span', { class: 'bedrock-title' }, 'Legacy Java Fallback Redirect')),
      h('div', { class: 'bedrock-body redirect' },
        h('p', null, 'Java < 1.21.6 clients opening this dialog menu are redirected to ', h('code', null, targetMenu), '.'),
        canJump && h('button', { class: 'primary', onclick: () => app.open(targetMenu) }, `Open ${targetMenu}`)))
  }

  if (presentation.kind === 'anvil-fallback') {
    const field = isPlainObject(presentation.field) ? presentation.field : {}
    const view = viewOf(2)
    return h('div', { class: 'legacy-anvil-frame' },
      h('div', { class: 'legacy-anvil-head' },
        h('span', { class: 'legacy-anvil-hammer' }, '⚒'),
        mcText(title, titleOpts)),
      h('div', { class: 'legacy-anvil-bar' },
        h('input', { type: 'text', class: 'dialog-textbox', value: safeText(field.initial), readonly: true })),
      h('div', { class: 'legacy-anvil-slots' },
        h('span', { class: 'legacy-slot' }, icon({ material: 'paper' }, view.device, view.ratio, { contain: true })),
        h('span', { class: 'legacy-plus' }, '+'),
        h('span', { class: 'legacy-slot empty' }),
        h('span', { class: 'legacy-plus' }, '→'),
        h('span', { class: 'legacy-slot result', title: 'Click result paper to submit' }, icon({ material: 'paper' }, view.device, view.ratio, { contain: true }))),
      h('p', { class: 'muted legacy-hint' }, `Binds reply to {${safeText(field.id, 'input')}} (and {input}). Closing the anvil runs cancel actions.`))
  }

  if (presentation.kind === 'chat-fallback') {
    const field = isPlainObject(presentation.field) ? presentation.field : {}
    return h('div', { class: 'legacy-chat-frame' },
      h('div', { class: 'legacy-chat-title' }, 'Chat Input Fallback'),
      ...(Array.isArray(cfg.body) ? cfg.body.filter((b) => b?.type === 'text').map((b) => h('div', { class: 'legacy-chat-line' }, mcText(b.text ?? '', { scale: 1.75, color: '#ffffff', shadow: true, maxWidth: 280 }))) : []),
      field.label && h('div', { class: 'legacy-chat-line' }, mcText(field.label, { scale: 1.75, color: '#e6e6e6', shadow: true, maxWidth: 280 })),
      h('div', { class: 'legacy-chat-box' }, `Type value for {${safeText(field.id, 'input')}} in chat (hidden from other players)...`))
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
    if (!isPlainObject(el)) return null
    const t = safeText(el.type).toLowerCase()
    if (t === 'item') return { item: isPlainObject(el.item) ? el.item : { material: 'stone' }, tip: safeText(el.description) || safeText(el.item?.name) || safeText(el.item?.material) || 'Item' }
    if (t === 'text') return { item: { material: 'paper' }, tip: safeText(el.text) || 'Body text' }
    return null
  }).filter(Boolean)

  const contentItems = []
  for (const field of (Array.isArray(cfg.inputs) ? cfg.inputs : [])) {
    if (!isPlainObject(field)) continue
    const t = safeText(field.type).toLowerCase()
    const fLabel = safeText(field.label) || safeText(field.id)
    if (t === 'text') contentItems.push({ item: { material: 'name_tag' }, tip: `${fLabel} (Text · click edits in anvil)`, tag: 'TXT' })
    else if (t === 'boolean') contentItems.push({ item: { material: field.initial ? 'lime_dye' : 'gray_dye' }, tip: `${fLabel} (Toggle · click flips)`, tag: field.initial ? 'ON' : 'OFF' })
    else if (t === 'number-range') contentItems.push({ item: { material: 'repeater' }, tip: `${fLabel} (${safeText(field.start, '0')}..${safeText(field.end, '100')} · left + / right -)`, tag: 'NUM' })
    else if (t === 'single-option') contentItems.push({ item: { material: 'compass' }, tip: `${fLabel} (Option · click cycles)`, tag: 'OPT' })
  }
  if (kind === 'MULTI_ACTION') {
    for (const btn of (Array.isArray(cfg.buttons) ? cfg.buttons : [])) {
      if (!isPlainObject(btn)) continue
      contentItems.push({ item: { material: safeText(btn.material) || 'paper' }, tip: safeText(btn.label) || 'Button' })
    }
  } else if (kind === 'DIALOG_LIST') {
    for (const child of (Array.isArray(cfg.dialogs) ? cfg.dialogs : [])) {
      contentItems.push({ item: { material: 'book' }, tip: `Open dialog: ${safeText(child)}` })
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
    const confirm = isPlainObject(cfg.confirm) ? cfg.confirm : {}
    const cancel = isPlainObject(cfg.cancel) ? cfg.cancel : {}
    slots[footerBase + 3] = { item: { material: safeText(confirm.material) || 'lime_concrete' }, tip: safeText(confirm.label) || 'Confirm', tag: 'OK' }
    slots[footerBase + 5] = { item: { material: safeText(cancel.material) || 'red_concrete' }, tip: safeText(cancel.label) || 'Cancel', tag: 'NO' }
  } else if (kind === 'NOTICE') {
    const action = isPlainObject(cfg.action) ? cfg.action : {}
    slots[footerBase + 4] = { item: { material: safeText(action.material) || 'lime_concrete' }, tip: safeText(action.label) || 'Done', tag: 'OK' }
  } else if (isPlainObject(cfg.exit)) {
    slots[footerBase + 4] = { item: { material: safeText(cfg.exit.material) || 'red_concrete' }, tip: safeText(cfg.exit.label) || 'Exit', tag: 'EXIT' }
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
        title: entry ? `Slot ${idx} · ${safeText(entry.tip)}` : `Slot ${idx} · empty`,
        onclick: () => { if (app.editor.popover !== 'dialog' && !app.commitActiveField()) return; app.editor.popover = 'dialog'; app.draw() },
      },
      entry && icon(entry.item, view.device, view.ratio, { contain: true }),
      h('span', { class: 'pocket-slot-num' }, String(idx)),
      entry?.tag && h('span', { class: 'pocket-tag' }, entry.tag)))))
}
