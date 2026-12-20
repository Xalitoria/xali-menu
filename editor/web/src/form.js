// Draws the form for any value of the menu format from the schema: text boxes, switches, lists, nested objects, and a choice
// of type for actions, conditions and the like. The form changes the store and nothing else.

import { h, doc, linkLabel } from './shared/dom.js'
import { createCombobox } from './shared/combobox.js'
import { isPlainObject, isSafeKey, parseSafeJson, parseSafeNumber, safeText, stringifySafeJson } from './shared/util.js'
import { summary } from './schema.js'
import { services } from './services.js'
import { renderMcTextCanvas } from './shared/textpreview.js'
import { reorderable } from './reorder.js'
import { flagOf, parseDynamic, isDynamic } from './shared/dynamic.js'
import { editorFor } from './editors.js'
import { closest } from './shared/suggest.js'
import { sentence } from './sentences.js'
import { templateOf, tokens, keysOf } from './inline.js'

/** Keys whose text is shown in the game with colors, so the form previews it. */
const FORMATTED = new Set([
  'title', 'external-title', 'name', 'item-name', 'lore', 'text', 'subtitle', 'prompt', 'pages', 'invalid', 'message',
  'content', 'label', 'tooltip', 'description', 'display',
  'prev-button', 'next-button', 'left-label', 'right-label', 'shift-left-label', 'shift-right-label', 'middle-label',
])

/** The first sentence of a comment, for the line under a label. */
const firstSentence = (text) => (text ?? '').split(/(?<=\.)\s/)[0]

/** Whether a control of [type] holds other controls (an object, a map, a list of objects), and so is given the whole width. */
function isBlock(type) {
  return ['object', 'map', 'poly', 'custom-property'].includes(type.kind) || (type.kind === 'list' && ['object', 'poly', 'map', 'list'].includes(type.of?.kind))
}

export class Form {
  /**
   * @param {import('./schema.js').Schema} schema
   * @param {import('./store.js').Store} store
   * @param {{material?: Function, choices?: (path: Array, field: object) => Array<[string, string]>|null, extraVariants?: (base: string) => string[]}} [hooks] extras the page can provide:
   *   `material` makes the control of an item's material, `choices` gives a text key a fixed set of `[value, label]` to choose from,
   *   `extraVariants` names the types of a base that the schema lacks (a catalog of another plugin)
   */
  constructor(schema, store, hooks = {}) {
    this.schema = schema
    this.store = store
    this.hooks = hooks
    /** The rows that are open, by path, so a redraw keeps them open. */
    this.open = new Set()
    /** The nested objects the user folded: they start open, since what is inside is what is being edited. */
    this.shut = new Set()
    /** The lines that say an action or a condition in words, by path: they are brought up to date as it is typed in, which does not draw the form again. */
    this.sentences = new Map()
    store.onChange(() => this.updateSentences())
  }

  updateSentences() {
    for (const [element, { base, path }] of this.sentences) {
      if (!element.isConnected) { this.sentences.delete(element); continue }
      element.textContent = sentence(base, this.store.get(path)) ?? ''
    }
  }

  /** The form for an object of the named type at [path]. */
  object(typeName, path, options = {}) {
    const rawValue = this.store.get(path)
    const value = isPlainObject(rawValue) ? rawValue : {}
    const known = [...this.schema.fields(typeName), ...(this.hooks.extraFields?.(typeName) ?? [])]
    const hidden = new Set(options.hide ?? [])
    // `only` limits the form to some keys, for a form that is split over several places.
    const shown = (f) => !hidden.has(f.key) && (!options.only || options.only.includes(f.key))
    const present = known.filter((f) => shown(f) && (f.required || Object.hasOwn(value, f.key)))
    const absent = this.ordered(known.filter((f) => shown(f) && !f.required && !Object.hasOwn(value, f.key)), options.first)
    const extra = options.only ? [] : Object.keys(value).filter((k) => !known.some((f) => f.key === k) && !(k === 'type' && options.variant))

    const root = h('div', { class: 'object' })
    for (const field of this.ordered(present, options.first)) {
      const fieldPath = [...path, field.key]
      const chain = this.chain(field, fieldPath, value[field.key])
      root.append(this.field(field, fieldPath, value[field.key], chain))
      // The keys that could still be added at the levels the row passes through: they have no row of their own to put an adder in.
      const inner = chain.levels.flatMap((level) => level.absent.map((f) => ({ label: [...level.labels, f.key].join(' › '), path: [...level.path, f.key], field: f })))
      if (inner.length) root.append(this.adder(inner))
    }
    for (const key of extra) root.append(this.unknown(key, [...path, key], value[key], key.includes(':') ? null : closest(key, known.map((f) => f.key).filter((k) => !Object.hasOwn(value, k)))))
    if (absent.length) root.append(this.adder(absent.map((f) => ({ label: f.key, path: [...path, f.key], field: f })), options.group, options.groupOrder))
    return root
  }

  /**
   * An object whose one key holds another object (`click` holds only `left`, which holds only `actions`) is shown as one row, `click › left › actions`, not
   * as a staircase of indents; the keys that could be added at the levels in between go into an adder under it.
   * @returns {{labels: string[], levels: {labels: string[], path: Array, absent: object[]}[], field: object, path: Array, value: *}} the row to draw: the field
   *   at the end of the chain, with its own path and value, and the levels passed through (none when the field is not the start of a chain)
   */
  chain(field, path, value) {
    const labels = [field.key]
    const levels = []
    let at = { field, path, value }
    while (at.field.type.kind === 'object' && !editorFor(at.field)) {
      const known = this.schema.fields(at.field.type.type)
      const object = isPlainObject(at.value) ? at.value : {}
      const present = known.filter((f) => f.required || Object.hasOwn(object, f.key))
      const stray = Object.keys(object).some((k) => !known.some((f) => f.key === k))
      if (present.length !== 1 || stray || !isBlock(present[0].type)) break
      levels.push({ labels: labels.slice(), path: at.path, absent: known.filter((f) => !f.required && !Object.hasOwn(object, f.key)) })
      labels.push(present[0].key)
      at = { field: present[0], path: [...at.path, present[0].key], value: object[present[0].key] }
    }
    return { labels, levels, ...at }
  }

  ordered(fields, first = []) {
    const rank = (f) => { const i = first.indexOf(f.key); return i < 0 ? first.length : i }
    return [...fields].sort((a, b) => rank(a) - rank(b))
  }

  /** One row: a label, the control, and a button to take the key away again. [chain] is what [chain] made of it: the row may be several keys deep. */
  field(field, path, value, chain = this.chain(field, path, value)) {
    const end = chain.field
    const control = this.control(end.type, chain.path, chain.value, end)
    const missing = end.required && chain.value === undefined
    // A control that holds other controls (an object, a map, a list of objects) gets the whole width, with its label above it.
    const block = isBlock(end.type) || Boolean(editorFor(end)?.block)
    const toggle = end.type.kind === 'boolean' && !editorFor(end)
    const deep = chain.levels.length > 0
    // `require › require` (a gate holds a list of the same name) is one name to read.
    const label = chain.labels.filter((l, i, all) => l !== all[i - 1]).join(' › ')
    const labelEl = linkLabel(
      h('label', { title: (deep ? end.doc : field.doc) ?? '' },
        label, end.required && h('span', { class: 'req', title: 'required' }, '*')),
      control?.classList?.contains?.('text') ? control.firstElementChild : control,
    )
    return h('div', { class: `field ${missing ? 'missing' : ''} ${block ? 'block' : ''} ${toggle ? 'toggle' : ''} ${deep ? 'chained' : ''}`, 'data-key': field.key },
      labelEl,
      h('div', { class: 'control' }, control),
      !field.required && h('button', { class: 'icon remove', title: deep ? `Remove ${label}` : 'Remove this property', 'aria-label': `Remove ${label}`, onclick: () => this.store.remove(path) }, '×'),
      (deep ? end.doc : field.doc) && h('div', { class: 'hint', title: (deep ? end.doc : field.doc) }, doc(firstSentence(deep ? end.doc : field.doc))),
    )
  }

  /** A key the schema does not know (an addon's, or a typo): shown as JSON so nothing is lost. */
  unknown(key, path, value, suggestion = null) {
    return h('div', { class: 'field unknown' },
      h('label', { title: 'Not part of the format that this editor knows' }, key),
      h('div', { class: 'control' },
        suggestion && h('div', { class: 'did-you-mean' }, 'Not a key of this, so it is ignored. ',
          h('button', { class: 'small', title: `Rename ${key} to ${suggestion}`, onclick: () => this.store.rename(path.slice(0, -1), key, suggestion) }, `Rename to ${suggestion}`)),
        this.json(path, value)),
      h('button', { class: 'icon remove', title: `Remove ${key}`, 'aria-label': `Remove ${key}`, onclick: () => this.store.remove(path) }, '×'),
    )
  }

  /** A choice of the keys that are not set yet: [options] are `{label, path, field}`, the path being where the key goes. */
  adder(options, groupOf = null, groupOrder = null) {
    const select = h('select', { class: 'adder', onchange: () => {
      const option = options[Number(select.value)]
      if (option) this.store.set(option.path, option.field.default !== undefined ? structuredClone(option.field.default) : this.schema.blank(option.field.type))
    } },
    h('option', { value: '' }, '+ Add property'))
    if (groupOf) {
      const buckets = new Map()
      options.forEach((o, i) => {
        const name = groupOf(o.field.key) ?? 'Other'
        if (!buckets.has(name)) buckets.set(name, [])
        buckets.get(name).push([o, i])
      })
      const names = [...buckets.keys()].sort((a, b) => {
        if (!groupOrder) return a.localeCompare(b)
        const ia = groupOrder.indexOf(a); const ib = groupOrder.indexOf(b)
        return (ia < 0 ? groupOrder.length : ia) - (ib < 0 ? groupOrder.length : ib) || a.localeCompare(b)
      })
      for (const name of names) {
        select.append(h('optgroup', { label: name }, buckets.get(name).map(([o, i]) => h('option', { value: String(i), title: o.field.doc ?? '' }, o.label))))
      }
    } else {
      select.append(...options.map((o, i) => h('option', { value: String(i), title: o.field.doc ?? '' }, o.label)))
    }
    return h('div', { class: 'field add' }, select)
  }

  /** The control for a value of [type]. */
  control(type, path, value, field = {}) {
    // A value that has a control made for it (the patterns of a banner, the bursts of a firework, a color).
    const editor = editorFor(field)
    if (editor) return editor(this.store, path, value, this.store.get(path.slice(0, -1)))
    const choices = type.kind === 'int' || type.kind === 'string' ? this.hooks.choices?.(path, field) : null
    if (choices) return this.choice(path, value, choices, type.kind === 'int')
    const listed = type.kind === 'string' ? this.hooks.registry?.(field) : null
    if (listed) return this.registry(path, value, listed, field)
    switch (type.kind) {
      case 'string': return this.text(path, value, field)
      case 'duration': return this.text(path, value, { ...field, placeholder: '5s, 500ms, 2m' })
      case 'int': case 'number': return this.number(type, path, value, field)
      case 'boolean': return this.checkbox(path, value, field)
      case 'dynamic': return this.dynamic(type.of, path, value, field)
      case 'enum': return this.select(type, path, value, field)
      case 'list': return this.list(type.of, path, Array.isArray(value) ? value : [], field)
      case 'map': return this.map(type.of, path, isPlainObject(value) ? value : {}, field)
      case 'object': return this.nested(type.type, path)
      case 'poly': return this.poly(type.base, path, value, field)
      case 'custom-property': return this.customProperty(path, value, type.settings)
      default: return this.json(path, value)
    }
  }

  text(path, value, field) {
    // The material of an item is picked from a search of every item.
    if (field.key === 'material' && this.hooks.material) return this.hooks.material(path, value, field)
    const key = field.key
    let preview = null
    const input = h('input', { type: 'text', value: safeText(value), placeholder: field.placeholder ?? (field.default !== undefined ? safeText(field.default) : ''),
      oninput: () => {
        if (field.compact && !field.required && input.value === '') this.store.remove(path, true)
        else this.store.set(path, input.value, true)
        if (preview) this.preview(preview, key, input.value)
      } })
    if (field.compact) return input
    preview = h('div', { class: 'preview' })
    this.preview(preview, key, value ?? '')
    return h('div', { class: 'text' }, input, preview)
  }

  /** A text value that is one of a few [choices] (`[value, label]`); a value that is not among them stays as an extra choice so it is not lost. */
  choice(path, value, choices, numeric = false) {
    const valText = value === undefined || value === null ? '' : safeText(value)
    const known = choices.some(([v]) => v === valText)
    const select = h('select', { onchange: () => this.store.set(path, numeric ? Number(select.value) : select.value) },
      value !== undefined && !known && h('option', { value: valText, selected: true }, `${valText} (not in the list)`),
      choices.map(([v, label]) => h('option', { value: v, selected: v === valText }, label)))
    return select
  }

  /**
   * A text value that is one of the [choices] of a registry of the game (`[value, label]`): a searchable tab-completion
   * combobox that still accepts any custom key (another plugin's, a datapack's, or a placeholder) as typed.
   */
  registry(path, value, choices, field = {}) {
    return createCombobox({
      value: safeText(value),
      placeholder: field.placeholder ?? (field.default !== undefined ? safeText(field.default) : 'choose or type…'),
      compact: Boolean(field.compact),
      ariaLabel: field.key ?? '',
      options: () => (this.hooks.registry?.(field) ?? choices).map(([v, label]) => ({
        value: v,
        label: label && label !== v ? label : '',
      })),
      onInput: (text) => {
        if (field.compact && !field.required && text === '') this.store.remove(path, true)
        else this.store.set(path, text, true)
      },
      onCommit: (text) => {
        const clean = text.trim()
        if (!field.required && clean === '') this.store.remove(path)
        else this.store.set(path, clean)
      },
    })
  }

  preview(element, key, text) {
    renderMcTextCanvas(element, services.text, FORMATTED.has(key) ? text : '', {
      scale: 2,
      color: key === 'lore' ? '#aa00aa' : '#ffffff',
      shadow: true,
    })
  }

  number(type, path, value, field) {
    const input = h('input', { type: 'number', 'data-field-key': `num:${path.join('/')}`, value: typeof value === 'number' ? value : '', step: type.kind === 'int' ? 1 : 'any', min: field.min, max: field.max,
      placeholder: field.default !== undefined ? safeText(field.default) : '',
      oninput: () => {
        if (input.validity?.badInput) {
          input.classList.add('bad')
          input.setAttribute?.('aria-invalid', 'true')
          input._xaliDirty = true
          return
        }
        if (input.value === '') {
          if (field.required) {
            input.classList.add('bad')
            input.setAttribute?.('aria-invalid', 'true')
            input._xaliDirty = true
            return
          }
          input.classList.remove('bad')
          input.removeAttribute?.('aria-invalid')
          input._xaliDirty = false
          this.store.remove(path, true)
          return
        }
        const n = parseSafeNumber(input.value, type.kind === 'int')
        if (n !== null) {
          input.classList.remove('bad')
          input.removeAttribute?.('aria-invalid')
          input._xaliDirty = false
          this.store.set(path, n, true)
        } else {
          input.classList.add('bad')
          input.setAttribute?.('aria-invalid', 'true')
          input._xaliDirty = true
        }
      } })
    return input
  }

  /**
   * A number or a switch that may also be text with placeholders, which the plugin works out when it draws the item. A number is a box that takes a number
   * or a `%placeholder%` and keeps a number a number, so the file reads `amount = 3` until a placeholder is typed. A switch is a checkbox with a `%` button
   * that turns it into a box for the placeholder, and a button that turns it back.
   */
  dynamic(kind, path, value, field) {
    const typed = (input) => () => {
      if (input.value.trim() === '') { if (!field.required) this.store.remove(path, true); return }
      this.store.set(path, parseDynamic(input.value, kind), true)
    }
    if (kind !== 'boolean') {
      const input = h('input', { type: 'text', class: isDynamic(value, kind) ? 'dynamic text-mode' : 'dynamic', value: value === undefined ? '' : safeText(value), spellcheck: false,
        placeholder: field.default !== undefined ? safeText(field.default) : 'a number or a %placeholder%',
        title: `A number${field.min !== undefined || field.max !== undefined ? ` from ${field.min ?? 'any'} to ${field.max ?? 'any'}` : ''}, or a placeholder that works out to one when the item is drawn` })
      input.oninput = () => { input.classList.toggle('text-mode', isDynamic(parseDynamic(input.value, kind), kind)); typed(input)() }
      return input
    }
    const wrap = h('div', { class: 'dynamic-switch' })
    const box = h('input', { type: 'text', class: 'dynamic text-mode', value: typeof value === 'string' ? value : '', spellcheck: false, placeholder: '%placeholder% that gives true or false',
      title: 'A placeholder that works out to true or false when the item is drawn' })
    box.oninput = typed(box)
    const toText = () => { wrap.replaceChildren(box, h('button', { class: 'small', title: 'Use a switch again', onclick: () => this.store.set(path, false) }, 'Switch')); box.focus() }
    const toSwitch = () => wrap.replaceChildren(
      h('input', { type: 'checkbox', checked: flagOf(value, field.default ?? false), onchange: (e) => this.store.set(path, e.target.checked) }),
      h('button', { class: 'small', title: 'Decide with a placeholder instead', onclick: toText }, '%'))
    if (typeof value === 'string') wrap.append(box, h('button', { class: 'small', title: 'Use a switch again', onclick: () => this.store.set(path, false) }, 'Switch'))
    else toSwitch()
    return wrap
  }

  checkbox(path, value, field) {
    return h('input', { type: 'checkbox', checked: value ?? field.default ?? false, onchange: (e) => this.store.set(path, e.target.checked) })
  }

  select(type, path, value, field) {
    // Condition:held-item.hand only accepts HAND or OFF_HAND at runtime.
    const values = field.key === 'hand' && type.values.includes('HAND') && type.values.includes('OFF_HAND') && type.values.length > 2
      ? ['HAND', 'OFF_HAND']
      : type.values
    const allowClear = !field.required && (value === undefined || field.compact)
    const select = h('select', { onchange: () => {
      if (select.value === '') { if (!field.required) this.store.remove(path); return }
      this.store.set(path, select.value)
    } },
      allowClear && h('option', { value: '', selected: value === undefined }, field.default ? `${safeText(field.default)} (default)` : 'any'),
      value !== undefined && !values.includes(value) && h('option', { value: safeText(value), selected: true }, `${safeText(value)} (invalid)`),
      values.map((v) => h('option', { value: v, selected: v === value }, v)))
    return select
  }

  nested(typeName, path) {
    const body = this.object(typeName, path)
    // Not folded: it is what is being edited, and a line at its left shows how deep it is.
    return h('div', { class: 'group nested' }, body)
  }

  /** An object of an open base such as Action: pick the type, then fill in its keys. */
  poly(base, path, value, field) {
    const names = [...new Set([...this.schema.variants(base), ...(this.hooks.extraVariants?.(base) ?? [])])].sort()
    const rawType = value?.type
    const current = typeof rawType === 'string' ? rawType : undefined
    const currentText = rawType === undefined ? '' : safeText(rawType)
    const typeName = current !== undefined ? this.schema.variantType(base, current) : null
    const select = h('select', { class: 'variant', onchange: () => this.store.set(path, this.schema.blankVariant(base, select.value)) },
      rawType === undefined && h('option', { value: '' }, 'choose…'),
      rawType !== undefined && (current === undefined || !names.includes(current)) && h('option', { value: currentText, selected: true }, `${currentText} (unknown)`),
      names.map((n) => h('option', { value: n, selected: n === current }, n)))
    const variantDoc = typeName ? this.schema.type(typeName).doc : null
    // What the type says as a sentence with boxes in it, when it has one: the keys in the sentence are edited there, the others in the form below it.
    const template = typeName ? templateOf(base, current) : null
    const says = template ? this.inlineSentence(template, typeName, path) : h('div', { class: 'sentence' }, sentence(base, value))
    if (!template && ['Action', 'Condition'].includes(base)) this.sentences.set(says, { base, path })
    return h('div', { class: 'poly' },
      select,
      says,
      variantDoc && h('div', { class: 'hint' }, doc(firstSentence(variantDoc))),
      typeName ? this.object(typeName, path, { variant: true, hide: template ? keysOf(template) : [] }) : rawType !== undefined && this.json(path, value, ['type']),
    )
  }

  /** A sentence ([template], see inline.js) of the object of [typeName] at [path], with the controls of its keys where they are written. */
  inlineSentence(template, typeName, path) {
    const parts = tokens(template).map((token) => {
      if (token.text !== undefined) return h('span', { class: 'words' }, token.text)
      const field = this.schema.field(typeName, token.key)
      if (!field) return h('span', { class: 'words' }, `{${token.key}}`)
      const fieldPath = [...path, token.key]
      const value = this.store.get(fieldPath)
      if (token.on !== undefined && field.type.kind === 'boolean') {
        // The default is not written: a file says only what differs.
        const choose = () => { const on = select.value === 'on'; if (!field.required && on === (field.default ?? false)) this.store.remove(fieldPath); else this.store.set(fieldPath, on) }
        const select = h('select', { class: 'inline-control', onchange: choose },
          h('option', { value: 'off', selected: value !== true }, token.off), h('option', { value: 'on', selected: value === true }, token.on))
        return select
      }
      return h('span', { class: `inline-control ${field.type.kind}` }, this.control(field.type, fieldPath, value, { ...field, compact: true }))
    })
    return h('div', { class: 'inline-sentence' }, parts)
  }

  list(of, path, items, field) {
    const entries = Array.isArray(items) ? items : []
    const rows = h('div', { class: 'list' })
    if (of.kind === 'int') {
      const input = h('input', { type: 'text', 'data-field-key': `intlist:${path.join('/')}`, value: entries.map((x) => safeText(x)).join(', '), placeholder: 'numbers, separated by commas', title: field.min !== undefined || field.max !== undefined ? `Each from ${field.min ?? 'any'} to ${field.max ?? 'any'}` : '',
        oninput: () => {
          const parts = input.value.split(/[\s,]+/).filter(Boolean)
          const parsed = []
          for (const part of parts) {
            const n = parseSafeNumber(part, true)
            if (n === null) {
              input.classList.add('bad')
              input.setAttribute?.('aria-invalid', 'true')
              return
            }
            parsed.push(n)
          }
          input.classList.remove('bad')
          input.removeAttribute?.('aria-invalid')
          input._xaliDirty = false
          this.store.set(path, parsed, true)
        } })
      return input
    }
    entries.forEach((item, index) => rows.append(this.row(of, path, index, item, entries.length, field)))
    reorderable(rows, (from, to) => this.store.move(path, from, to - from))
    rows.append(h('button', { class: 'add', onclick: () => this.add(of, path, entries) }, '+ Add'))
    return rows
  }

  /** Adds a blank entry to the list at [path]; an entry that is an object opens, since it is to be filled in. */
  add(of, path, items) {
    if (['object', 'poly', 'map', 'list'].includes(of.kind)) this.open.add([...path, items.length].join('/'))
    this.store.set(path, [...items, this.schema.blank(of)])
  }

  /** What a collapsed row says: an action or condition as a sentence, and a check of a gate as the sentence of its condition. */
  rowSummary(of, item) {
    if (of.kind === 'poly') return sentence(of.base, item)
    if (of.kind === 'object' && of.type === 'Check') return `${item?.optional ? 'Optional: ' : ''}${sentence('Condition', item?.condition)}`.replace(/: $/, '')
    return ''
  }

  /** One entry of a list: a grip to drag it by, the control, and a button to remove it. */
  row(of, path, index, item, length, field) {
    const rowPath = [...path, index]
    const complex = of.kind === 'object' || of.kind === 'poly' || of.kind === 'map' || of.kind === 'list'
    const id = rowPath.join('/')
    const control = complex
      ? h('details', { class: 'card', open: this.open.has(id), ontoggle: (e) => (e.target.open ? this.open.add(id) : this.open.delete(id)) },
          h('summary', null, this.rowSummary(of, item) || summary(item) || 'empty'),
          this.control(of, rowPath, item, field))
      : this.control(of, rowPath, item, { ...field, key: field.key })
    return h('div', { class: 'row' },
      length > 1 && h('button', { class: 'grip', title: 'Drag to move (Alt + Up or Down on the keyboard)', 'aria-label': 'Move' }, '⠿'),
      control,
      h('div', { class: 'buttons' },
        h('button', { class: 'icon remove', title: 'Remove this entry', 'aria-label': 'Remove this entry', onclick: () => this.store.remove(rowPath) }, '×')))
  }

  /** An object of free names to values (the items of a menu, or the enchantments of an item, whose names are chosen from the registry). */
  map(of, path, entries, field = {}) {
    const root = h('div', { class: 'map' })
    const mapEntries = isPlainObject(entries) ? entries : {}
    const choices = this.hooks.registry?.(field) ?? null
    for (const key of Object.keys(mapEntries)) {
      const entryPath = [...path, key]
      const id = entryPath.join('/')
      const isBadKey = (raw) => {
        const clean = raw.trim()
        return !clean || !isSafeKey(clean) || (clean !== key && Object.hasOwn(mapEntries, clean))
      }
      const rename = (to, inputEl = null) => {
        const clean = to.trim()
        const invalid = isBadKey(to)
        if (invalid) {
          if (inputEl) {
            inputEl.classList?.add('bad')
            inputEl.setAttribute?.('aria-invalid', 'true')
            inputEl._xaliDirty = true
          }
          return false
        }
        if (inputEl) {
          inputEl.classList?.remove('bad')
          inputEl.removeAttribute?.('aria-invalid')
          inputEl.value = clean
          inputEl.defaultValue = clean
          inputEl.setAttribute?.('data-initial-value', clean)
          inputEl._xaliDirty = false
        }
        if (clean !== key) this.store.rename(path, key, clean)
        return true
      }
      // A name from a registry uses a searchable combobox (still allowing custom/plugin keys by hand).
      const name = choices
        ? createCombobox({
            value: key,
            compact: true,
            boxClass: 'key',
            ariaLabel: 'Name',
            options: () => (this.hooks.registry?.(field) ?? choices).filter(([v]) => isSafeKey(v) && (v === key || !Object.hasOwn(mapEntries, v))).map(([v, label]) => ({
              value: v,
              label: label && label !== v ? label : '',
            })),
            onInput: (val) => {
              const bad = isBadKey(val)
              name.input?.classList?.toggle('bad', bad)
              if (bad) name.input?.setAttribute?.('aria-invalid', 'true')
              else name.input?.removeAttribute?.('aria-invalid')
            },
            onCommit: (to) => rename(to, name.input),
          })
        : h('input', {
            type: 'text',
            class: 'key',
            value: key,
            'data-field-key': `map-key:${id}`,
            'data-dirty-track': 'true',
            title: 'Name',
            oninput: () => {
              const bad = isBadKey(name.value)
              name.classList.toggle('bad', bad)
              if (bad) name.setAttribute('aria-invalid', 'true')
              else name.removeAttribute('aria-invalid')
            },
            onchange: () => rename(name.value, name),
            onkeydown: (e) => {
              if (e.key === 'Escape') {
                e.preventDefault?.()
                name.value = key
                name.defaultValue = key
                name.setAttribute('data-initial-value', key)
                name._xaliDirty = false
                name.classList.remove('bad')
                name.removeAttribute('aria-invalid')
                name.blur?.()
              }
            },
          })
      if (choices && name.input) {
        name.input.setAttribute?.('data-field-key', `map-key:${id}`)
        name.input.setAttribute?.('data-dirty-track', 'true')
        name.input.addEventListener?.('keydown', (e) => {
          if (e.key === 'Escape' && !e.defaultPrevented && name.input.getAttribute?.('aria-expanded') !== 'true') {
            e.preventDefault?.()
            name.input.value = key
            name.input.defaultValue = key
            name.input.setAttribute?.('data-initial-value', key)
            name.input._xaliDirty = false
            name.input.classList?.remove('bad')
            name.input.removeAttribute?.('aria-invalid')
            name.input.blur?.()
          }
        })
      }
      root.append(h('details', { class: 'card entry', open: !this.shut.has(id), ontoggle: (e) => (e.target.open ? this.shut.delete(id) : this.shut.add(id)) },
        h('summary', null, h('b', null, key), h('span', { class: 'sub' }, ` ${summary(mapEntries[key])}`)),
        h('div', { class: 'entry-name' }, name, h('button', { class: 'icon remove', title: `Remove ${key}`, 'aria-label': `Remove ${key}`, onclick: () => this.store.remove(entryPath) }, '×')),
        this.control(of, entryPath, mapEntries[key])))
    }
    root.append(h('button', { class: 'add', onclick: () => {
      let n = 1
      let name = choices?.map(([v]) => v).find((v) => isSafeKey(v) && !Object.hasOwn(mapEntries, v))
      while (!name) { if (!Object.hasOwn(mapEntries, `new${n}`)) name = `new${n}`; n++ }
      this.store.set([...path, name], this.schema.blank(of))
    } }, '+ Add'))
    return root
  }

  /** Settings of a custom item property added by a plugin or extension: fields for described keys, JSON for the rest. */
  customProperty(path, value, settings = {}) {
    const described = settings ?? {}
    const keys = Object.keys(described)
    const obj = value && typeof value === 'object' && !Array.isArray(value) ? value : null
    if (keys.length === 0 || (value !== undefined && !obj)) return this.json(path, value)
    const current = obj ?? {}
    const others = Object.keys(current).filter((k) => !keys.includes(k))
    return h('div', { class: 'group nested catalog-settings' },
      keys.map((key) => {
        const v = current[key]
        const example = described[key]
        const keyPath = [...path, key]
        const control = this.settingControl(keyPath, key, v, example)
        return h('div', { class: 'field', 'data-key': key }, h('label', { title: `For example ${example}` }, key), h('div', { class: 'control' }, control))
      }),
      others.length > 0 && h('div', { class: 'field unknown' },
        h('label', { title: 'Keys the plugin did not describe' }, 'other keys'),
        h('div', { class: 'control' }, this.json(path, current, keys))))
  }

  /** Renders an appropriate control for a described extension setting: string list, JSON value, or typed scalar input. */
  settingControl(path, key, value, example) {
    const hint = typeof example === 'string' ? example.trim() : ''
    if (Array.isArray(value) && value.every((item) => typeof item === 'string')) {
      return this.list({ kind: 'string' }, path, value, { key })
    }
    if (value === undefined && /^\[(?:\s*"|\s*\])/.test(hint)) {
      return this.list({ kind: 'string' }, path, [], { key })
    }
    if ((value && typeof value === 'object') || hint.startsWith('{') || hint.startsWith('[')) {
      return this.json(path, value, [], { allowEmptyRemove: true })
    }
    const input = h('input', {
      type: 'text',
      'data-field-key': `setting:${path.join('/')}`,
      value: value === undefined ? '' : typeof value === 'string' ? value : JSON.stringify(value),
      placeholder: example,
      oninput: () => {
        if (input.value === '') {
          input.classList.remove('bad')
          input.removeAttribute?.('aria-invalid')
          input._xaliDirty = false
          this.store.remove(path, true)
          return
        }
        const res = tryParseSettingInput(input.value, value, example)
        if (!res.ok) {
          input.classList.add('bad')
          input.setAttribute?.('aria-invalid', 'true')
          return
        }
        input.classList.remove('bad')
        input.removeAttribute?.('aria-invalid')
        input._xaliDirty = false
        this.store.set(path, res.value, true)
      },
    })
    return input
  }

  /** Any value as JSON text, for what the schema cannot describe. */
  json(path, value, without = [], { allowEmptyRemove = false } = {}) {
    const shown = isPlainObject(value) ? Object.fromEntries(Object.entries(value).filter(([k]) => !without.includes(k))) : value
    const initial = JSON.stringify(shown, null, 2) ?? ''
    const area = h('textarea', {
      class: 'json',
      rows: 3,
      value: initial,
      'data-field-key': `json:${path.join('/')}`,
      'data-dirty-track': 'true',
      oninput: () => {
        area.classList.remove('bad')
        area.removeAttribute?.('aria-invalid')
      },
      onchange: () => {
        if (allowEmptyRemove && without.length === 0 && area.value.trim() === '') {
          area.value = ''
          area.classList.remove('bad')
          area.removeAttribute?.('aria-invalid')
          area.defaultValue = ''
          area.setAttribute?.('data-initial-value', '')
          area._xaliDirty = false
          if (this.store.get(path) !== undefined) this.store.remove(path)
          return
        }
        try {
          const parsed = parseSafeJson(area.value)
          let next
          if (without.length) {
            if (!isPlainObject(parsed)) throw new TypeError('Expected a JSON object.')
            for (const k of without) {
              if (Object.hasOwn(parsed, k)) throw new Error(`Cannot override protected key '${k}'.`)
            }
            const live = this.store.get(path)
            next = {}
            const define = (k, v) => Object.defineProperty(next, k, { value: v, enumerable: true, writable: true, configurable: true })
            if (isPlainObject(live)) {
              for (const k of without) {
                if (Object.hasOwn(live, k) && live[k] !== undefined) define(k, live[k])
              }
            }
            for (const [k, v] of Object.entries(parsed)) define(k, v)
          } else {
            next = parsed
          }
          stringifySafeJson(next)
          area.classList.remove('bad')
          area.removeAttribute?.('aria-invalid')
          area.defaultValue = area.value
          area.setAttribute?.('data-initial-value', area.value)
          area._xaliDirty = false
          this.store.set(path, next)
        } catch {
          area.classList.add('bad')
          area.setAttribute?.('aria-invalid', 'true')
          area._xaliDirty = true
        }
      },
    })
    return area
  }
}

const SETTING_NUM_RE = /^[+-]?(?:\d+(?:\.\d*)?|\.\d+)(?:[eE][+-]?\d+)?$/

/**
 * Parses a typed value edited in an extension or catalog settings field when [current] or [example]
 * indicates a boolean, number, or JSON structure. Returns `{ ok: true, value }` or `{ ok: false, error }`.
 */
export function tryParseSettingInput(raw, current, example) {
  const trimmed = safeText(raw).trim()
  const hint = typeof example === 'string' ? example.trim() : ''
  const expectsJson = Array.isArray(current) || (current !== null && typeof current === 'object') || hint.startsWith('[') || hint.startsWith('{')
  if (expectsJson && (trimmed.startsWith('[') || trimmed.startsWith('{'))) {
    try { return { ok: true, value: parseSafeJson(trimmed) } } catch (error) { return { ok: false, error } }
  }
  const expectsBool = typeof current === 'boolean' || hint === 'true' || hint === 'false'
  if (expectsBool && (trimmed === 'true' || trimmed === 'false')) return { ok: true, value: trimmed === 'true' }
  const expectsNum = typeof current === 'number' || (hint !== '' && SETTING_NUM_RE.test(hint))
  if (expectsNum && trimmed !== '' && !trimmed.includes('%') && !trimmed.includes('{') && SETTING_NUM_RE.test(trimmed)) {
    const parsed = parseSafeNumber(trimmed)
    if (parsed === null) return { ok: false, error: new RangeError(`Unsupported number: ${trimmed}`) }
    return { ok: true, value: parsed }
  }
  return { ok: true, value: raw }
}

/** Parses a typed value edited in an extension settings field, returning [raw] unchanged when invalid. */
export function parseSettingInput(raw, current, example) {
  const res = tryParseSettingInput(raw, current, example)
  return res.ok ? res.value : raw
}
