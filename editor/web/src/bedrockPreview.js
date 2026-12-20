// Renders the Bedrock Edition preview inside the editor's stage: native SimpleForm, ModalForm, CustomForm,
// redirect cards, and compatibility banners when viewing a menu as Bedrock PC, Mobile or Console.

import { h } from './shared/dom.js'
import { isPlainObject, ownPlain, safeText } from './shared/util.js'
import { icon } from './shared/icons.js'
import { services } from './services.js'
import { mcTextCanvas } from './shared/textpreview.js'
import { viewOf } from './shared/scale.js'
import { TEMPLATE } from './pages.js'
import { titleForDevice, simpleFormButtons, pocketGrid, compatibilityNotes } from './bedrock.js'
import { dialogToBedrockForm, dialogCompatibilityNotes } from './dialog.js'
import { inventoryEntries } from './placement.js'

const DEFAULT_MODES = [
  ['touch-form', 'Default: Touch → Form'],
  ['inventory', 'Default: Inventory'],
  ['always-form', 'Default: Always Form'],
]

const mcText = (text, options = {}) => mcTextCanvas(services.text, text, options)

/**
 * Compatibility strip shown above the stage whenever the editor previews a Bedrock device.
 * Lists the resolved presentation mode and any compatibility notes, with a default-mode toggle and Bedrock settings button.
 */
export function bedrockBanner(app, device, presentation, defaultMode) {
  const menu = app.store.value
  const notes = presentation.fromDialog
    ? dialogCompatibilityNotes(menu, device)
    : [...compatibilityNotes(menu, device, defaultMode), ...dialogCompatibilityNotes(menu, device)]
  const suffix = presentation.fromDialog ? ' (auto-mapped from dialog)' : ''
  const label = {
    inventory: `Inventory (${device.ui === 'POCKET' ? 'Pocket UI · 6-col' : 'Classic UI · 9-col'})`,
    redirect: `Redirects to ${safeText(presentation.menu)}`,
    simple: presentation.fromDialog
      ? `Bedrock SimpleForm${suffix}`
      : (menu.bedrock?.buttons?.length ? 'Bedrock SimpleForm (custom buttons)' : 'Bedrock SimpleForm (auto-converted)'),
    modal: `Bedrock ModalForm${suffix}`,
    custom: `Bedrock CustomForm${suffix}`,
  }[presentation.kind] ?? safeText(presentation.kind)
  const modeSelect = !presentation.fromDialog && h('select', {
    class: 'small bedrock-mode-select',
    title: 'Simulated config.yml bedrock.default-mode',
    onchange: () => { app.editor.bedrockDefault = modeSelect.value; app.editor.drawStage() },
  }, DEFAULT_MODES.map(([value, text]) => h('option', { value, selected: value === defaultMode }, text)))
  return h('div', { class: 'bedrock-banner' },
    h('div', { class: 'bedrock-banner-head' },
      h('span', { class: 'bedrock-pill' }, `${safeText(device.label)} · ${label}`),
      h('div', { class: 'bedrock-banner-actions' },
        modeSelect,
        presentation.fromDialog && h('button', { class: 'small', onclick: () => { if (app.editor.popover !== 'dialog' && !app.commitActiveField()) return; app.editor.popover = 'dialog'; app.draw() } }, 'Dialog settings'),
        h('button', { class: 'small', onclick: () => { if (app.editor.popover !== 'bedrock' && !app.commitActiveField()) return; app.editor.popover = 'bedrock'; app.draw() } }, 'Bedrock settings'))),
    notes.length > 0 && h('ul', { class: 'bedrock-notes' },
      notes.map((n) => h('li', { class: n.level }, safeText(n.message)))))
}

/**
 * Interactive preview of Minecraft: Bedrock Edition's Pocket UI (mobile) split inventory screen:
 * a 6-column player inventory on the left and a 6-column scrollable chest grid on the right.
 */
export function pocketInventoryView(app, device) {
  const menu = app.store.value
  const shown = app.shownMenu()
  const title = titleForDevice(shown, device)
  const grid = pocketGrid(menu, shown)
  const view = viewOf(2)
  const drawOverlay = Boolean(menu?.bedrock?.['inventory-overlay'])
  const invMap = drawOverlay ? inventoryEntries(shown) : new Map()
  const titleOpts = { scale: 1.5, color: '#1f1f1f', shadow: false, maxWidth: 168 }

  const slotButton = (entry, area) => {
    const picked = entry.id && entry.id === app.picked.item
    const thumb = entry.item ? icon(entry.item, view.device, view.ratio, { contain: true }) : null
    const tipParts = [`Slot ${entry.slot}`]
    if (entry.id) tipParts.push(safeText(entry.id))
    if (entry.accept) tipParts.push('accepts deposits (no cursor on Pocket UI)')
    if (entry.choices?.length > 1) tipParts.push(`${entry.choices.length} actions (opens choice form)`)
    return h('button', {
      class: `pocket-slot ${picked ? 'active' : ''} ${entry.accept ? 'accept' : ''} ${entry.item ? 'filled' : ''}`,
      title: tipParts.join(' · '),
      onclick: () => {
        if (entry.id) app.pickItem(entry.id)
        else if (entry.paged) app.pickItem(TEMPLATE)
        else app.pickSlot(entry.slot, [], area)
      },
    },
    thumb,
    h('span', { class: 'pocket-slot-num' }, String(entry.slot)),
    entry.accept && h('span', { class: 'pocket-tag' }, 'IN'))
  }

  const playerSlots = Array.from({ length: 36 }, (_, slot) => {
    const id = invMap.get(slot)?.[0] ?? null
    const item = id ? ownPlain(shown?.items, id) : null
    return { slot, id, paged: false, item, accept: false, choices: [] }
  })

  return h('div', { class: 'bedrock-frame pocket-frame' },
    h('div', { class: 'bedrock-header' },
      h('span', { class: 'bedrock-title' }, mcText(title, titleOpts)),
      h('span', { class: 'bedrock-x' }, '×')),
    h('div', { class: 'pocket-panes' },
      h('div', { class: 'pocket-pane' },
        h('div', { class: 'pocket-pane-head' },
          h('b', null, 'Inventory'),
          h('small', { class: 'muted' }, drawOverlay ? '6-col · overlay ON' : '6-col · overlay hidden')),
        h('div', { class: 'pocket-grid', style: '--pocket-cols:6' }, playerSlots.map((s) => slotButton(s, 'inventory')))),
      h('div', { class: 'pocket-pane' },
        h('div', { class: 'pocket-pane-head' },
          h('b', null, 'Container'),
          h('small', { class: 'muted' }, `${grid.columns}-col · ${grid.total} slots${grid.wrapsNineCol ? ' (wraps 9-col)' : ''}`)),
        h('div', { class: 'pocket-grid', style: `--pocket-cols:${grid.columns}` }, grid.slots.map((s) => slotButton(s, 'items'))))))
}

/**
 * Interactive preview of a Bedrock form (`simple`, `modal`, `custom`) or redirect (`redirect`), styled like
 * Minecraft: Bedrock Edition's native form dialogs.
 */
export function bedrockFormView(app, device, presentation) {
  const menu = app.store.value
  const shown = app.shownMenu()
  const mapped = presentation.fromDialog ? dialogToBedrockForm(menu, shown, { page: app.page, pages: app.previewPages() }) : null
  const cfg = mapped ?? (isPlainObject(menu.bedrock) ? menu.bedrock : {})
  const title = mapped ? mapped.title : titleForDevice(shown, device)
  const targetPopover = mapped ? 'dialog' : 'bedrock'
  const narrow = device.device === 'MOBILE'

  if (presentation.kind === 'redirect') {
    const targetMenu = safeText(presentation.menu)
    const canJump = Boolean(app.server && targetMenu && app.menuNames?.includes(targetMenu))
    return h('div', { class: `bedrock-frame ${narrow ? 'mobile' : 'wide'}` },
      h('div', { class: 'bedrock-header' }, h('span', { class: 'bedrock-title' }, 'Bedrock Redirect')),
      h('div', { class: 'bedrock-body redirect' },
        h('p', null, `${safeText(device.label)} players opening this menu are redirected to `, h('code', null, targetMenu), '.'),
        canJump && h('button', { class: 'primary', onclick: () => app.open(targetMenu) }, `Open ${targetMenu}`)))
  }

  const titleOpts = { scale: 2, color: '#1f1f1f', shadow: false, maxWidth: narrow ? 148 : 196 }
  const contentOpts = { scale: 2, color: '#ffffff', shadow: true, maxWidth: narrow ? 152 : 204, lineHeight: 10 }
  const btnMainOpts = { scale: 2, color: '#1e1e1f', shadow: false, maxWidth: narrow ? 124 : 176 }
  const btnSubOpts = { scale: 1.5, color: '#4a4a4e', shadow: false, maxWidth: narrow ? 164 : 232 }
  const fieldOpts = { scale: 2, color: '#f2f2f2', shadow: true, maxWidth: narrow ? 152 : 204 }

  if (presentation.kind === 'modal') {
    const confirmText = safeText(cfg.confirm?.text) || '&aConfirm'
    const cancelText = safeText(cfg.cancel?.text) || '&cCancel'
    const modalBtnOpts = { scale: 2, color: '#1e1e1f', shadow: false, maxWidth: narrow ? 72 : 96, align: 'center' }
    return h('div', { class: `bedrock-frame ${narrow ? 'mobile' : 'wide'}` },
      h('div', { class: 'bedrock-header' }, h('span', { class: 'bedrock-title' }, mcText(title, titleOpts)), h('span', { class: 'bedrock-x' }, '×')),
      h('div', { class: 'bedrock-body' },
        cfg.content && h('div', { class: 'bedrock-content' }, mcText(cfg.content, contentOpts)),
        h('div', { class: 'bedrock-modal-actions' },
          h('button', { class: 'bedrock-btn', onclick: () => { if (app.editor.popover !== targetPopover && !app.commitActiveField()) return; app.editor.popover = targetPopover; app.draw() } }, mcText(confirmText, modalBtnOpts)),
          h('button', { class: 'bedrock-btn', onclick: () => { if (app.editor.popover !== targetPopover && !app.commitActiveField()) return; app.editor.popover = targetPopover; app.draw() } }, mcText(cancelText, modalBtnOpts)))))
  }

  if (presentation.kind === 'custom') {
    const fields = Array.isArray(cfg.fields) ? cfg.fields : []
    return h('div', { class: `bedrock-frame ${narrow ? 'mobile' : 'wide'}` },
      h('div', { class: 'bedrock-header' }, h('span', { class: 'bedrock-title' }, mcText(title, titleOpts)), h('span', { class: 'bedrock-x' }, '×')),
      h('div', { class: 'bedrock-body' },
        fields.length === 0 && h('p', { class: 'muted' }, 'No custom form fields yet. Open settings to add inputs, toggles, dropdowns or sliders.'),
        h('div', { class: 'bedrock-fields' }, fields.map((field) => renderField(field, fieldOpts))),
        h('button', { class: 'bedrock-btn submit', onclick: () => { if (app.editor.popover !== targetPopover && !app.commitActiveField()) return; app.editor.popover = targetPopover; app.draw() } }, mcText('Submit', { scale: 2, color: '#1e1e1f', shadow: false }))))
  }

  // SimpleForm (explicit buttons, auto-mapped from dialog, or auto-converted from menu items + pages)
  const { buttons } = mapped ? { buttons: mapped.buttons } : simpleFormButtons(menu, shown, { page: app.page, pages: app.previewPages() })
  const view = viewOf(2)
  return h('div', { class: `bedrock-frame ${narrow ? 'mobile' : 'wide'}` },
    h('div', { class: 'bedrock-header' }, h('span', { class: 'bedrock-title' }, mcText(title, titleOpts)), h('span', { class: 'bedrock-x' }, '×')),
    h('div', { class: 'bedrock-body' },
      cfg.content && h('div', { class: 'bedrock-content' }, mcText(cfg.content, contentOpts)),
      buttons.length === 0 && h('p', { class: 'muted' }, 'No visible buttons on this form. Add menu items with click actions, or define buttons.'),
      h('div', { class: 'bedrock-buttons' }, buttons.filter(isPlainObject).map((btn) => {
        const picked = btn.id && btn.id === app.picked.item
        const thumb = buttonIcon(btn, view)
        const choices = Array.isArray(btn.choices) ? btn.choices : []
        return h('button', {
          class: `bedrock-btn simple ${picked ? 'active' : ''}`,
          onclick: () => {
            if (btn.paging) app.turnPage(btn.paging)
            else if (btn.id) app.pickItem(btn.id)
            else if (btn.paged) app.pickItem(TEMPLATE)
            else { if (app.editor.popover !== targetPopover && !app.commitActiveField()) return; app.editor.popover = targetPopover; app.draw() }
          },
        },
        thumb && h('span', { class: 'bedrock-btn-icon' }, thumb),
        h('span', { class: 'bedrock-btn-text' },
          h('span', { class: 'bedrock-btn-main' }, mcText(btn.label, btnMainOpts)),
          btn.sub && h('span', { class: 'bedrock-btn-sub' }, mcText(btn.sub, btnSubOpts))),
        choices.length > 1 && h('span', { class: 'bedrock-badge', title: `Tapping opens an action picker: ${choices.map((c) => safeText(c?.label)).join(' / ')}` }, `${choices.length} actions`))
      }))))
}

const TRUSTED_IMAGE_HOSTS = new Set([
  'textures.minecraft.net',
  'mc-heads.net',
  'crafatar.com',
  'minotar.net',
])

export function safeExternalImageUrl(raw, origin = globalThis.location?.origin ?? '') {
  if (typeof raw !== 'string') return null
  const trimmed = raw.trim()
  if (!/^https?:\/\//i.test(trimmed)) return null
  try {
    const url = new URL(trimmed)
    if (origin && url.origin === origin) return url.toString()
    if (url.protocol !== 'https:') return null
    const host = url.hostname.toLowerCase()
    if (TRUSTED_IMAGE_HOSTS.has(host) || host === 'minecraft.net' || host.endsWith('.minecraft.net')) {
      return url.toString()
    }
    return null
  } catch {
    return null
  }
}

function buttonIcon(btn, view) {
  const safeUrl = safeExternalImageUrl(btn.image)
  if (safeUrl) {
    return h('img', { src: safeUrl, alt: '', class: 'bedrock-img', referrerpolicy: 'no-referrer' })
  }
  if (btn.item) return icon(btn.item, view.device, view.ratio)
  if (typeof btn.image === 'string' && btn.image && !btn.image.includes('/') && !/^https?:/i.test(btn.image)) return icon({ material: btn.image }, view.device, view.ratio)
  return null
}

function renderField(field, textOpts) {
  if (!isPlainObject(field)) return null
  const type = safeText(field.type).toLowerCase()
  const fieldId = safeText(field.id)
  const chip = type !== 'label' && fieldId ? h('code', { class: 'bedrock-var' }, `{${fieldId}}`) : null
  switch (type) {
    case 'label':
      return h('div', { class: 'bedrock-field label' }, mcText(safeText(field.text), textOpts))
    case 'input':
      return h('div', { class: 'bedrock-field' },
        h('div', { class: 'bedrock-field-head' }, mcText(safeText(field.text), textOpts), chip),
        h('input', { type: 'text', value: safeText(field.default), placeholder: safeText(field.placeholder), readonly: true }))
    case 'toggle':
      return h('div', { class: 'bedrock-field toggle' },
        h('div', { class: 'bedrock-field-head' }, mcText(safeText(field.text), textOpts), chip),
        h('input', { type: 'checkbox', checked: Boolean(field.default), disabled: true }))
    case 'dropdown': {
      const opts = Array.isArray(field.options) ? field.options : []
      return h('div', { class: 'bedrock-field' },
        h('div', { class: 'bedrock-field-head' }, mcText(safeText(field.text), textOpts), chip),
        h('select', { disabled: true }, opts.map((o, i) => h('option', { selected: i === (field.default ?? 0) }, safeText(o)))))
    }
    case 'slider': {
      const min = typeof field.min === 'number' && Number.isFinite(field.min) ? field.min : 0
      const max = typeof field.max === 'number' && Number.isFinite(field.max) ? field.max : 100
      const step = typeof field.step === 'number' && Number.isFinite(field.step) ? field.step : 1
      const val = typeof field.default === 'number' && Number.isFinite(field.default) ? field.default : min
      return h('div', { class: 'bedrock-field' },
        h('div', { class: 'bedrock-field-head' }, mcText(safeText(field.text), textOpts), h('span', { class: 'muted' }, `${val} (${min}–${max})`), chip),
        h('input', { type: 'range', min, max, step, value: val, disabled: true }))
    }
    case 'step-slider': {
      const steps = Array.isArray(field.steps) ? field.steps : []
      const rawIdx = typeof field.default === 'number' && Number.isFinite(field.default) ? field.default : 0
      const idx = Math.min(Math.max(0, rawIdx), Math.max(0, steps.length - 1))
      return h('div', { class: 'bedrock-field' },
        h('div', { class: 'bedrock-field-head' }, mcText(safeText(field.text), textOpts), h('span', { class: 'muted' }, safeText(steps[idx])), chip),
        h('input', { type: 'range', min: 0, max: Math.max(0, steps.length - 1), step: 1, value: idx, disabled: true }))
    }
    default:
      return h('div', { class: 'bedrock-field muted' }, `Field (${type || 'unknown'})`)
  }
}
