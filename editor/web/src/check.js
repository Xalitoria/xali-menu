// Finds what is wrong with a menu without asking the server: a missing required key, a key the format does not have, a value of
// the wrong kind, and a slot that is outside the window. The plugin does the same and more when it reads the file, and the
// editor shows what it says too; this is for the problems that can be shown while typing.

import { numberOf, flagOf } from './shared/dynamic.js'
import { closest, hint } from './shared/suggest.js'
import { isPlainObject as isObject, isSafeKey, isSupportedNumber, safeText } from './shared/util.js'
import { normalize } from './normalize.js'

const SIZES = { hopper: 5, dispenser: 9, dropper: 9, crafter: 9, shulker_box: 27, barrel: 27 }

/** Plain storage container types without vanilla recipe, crafting or result-slot logic (mirrors `MenuClicks.SAFE_CONTAINER_TYPES`). */
const SAFE_CONTAINER_TYPES = new Set(['chest', 'hopper', 'dispenser', 'dropper', 'shulker_box', 'barrel'])

const NUMERIC_VARIABLE_OPS = new Set(['INC', 'DEC', 'MUL', 'DIV'])

/** Keys that were renamed or moved in the schema, mirroring `ConfigChecker.RENAMED`. */
const RENAMED = {
  'Menu.layout': "was replaced by 'matrix.cells' inside 'matrix { cells, map }'",
  'Menu.legend': "was replaced by 'matrix.map' inside 'matrix { cells, map }'",
  'Menu.inventory': "was replaced by 'inventory-slots' on each item",
  'Item.matrix': "was moved to the menu-level 'matrix { cells, map }'",
  'Item.dynamic-amount': "was merged into 'amount' (which accepts numbers or placeholders)",
}

/** The number of slots of a menu, from its size or its inventory type. */
export function slotCount(menu) {
  const type = safeText(menu.type, 'chest').toLowerCase()
  const size = typeof menu.size === 'number' && Number.isFinite(menu.size) ? menu.size : 54
  return type === 'chest' ? size : (Object.hasOwn(SIZES, type) ? SIZES[type] : size)
}

/**
 * @param {import('./schema.js').Schema} schema
 * @param {object} menu
 * @param {object|null} [known]
 * @param {{normalized?: boolean}} [options]
 * @returns {{path: Array, message: string}[]}
 */
export function check(schema, menu, known = null, { normalized: alreadyNormalized = false } = {}) {
  const problems = []
  const walk = new Walker(schema, problems)
  walk.object(schema.root, menu, [])
  if (known) materials(menu, known, problems)
  // The rest looks at the menu as the editor holds it, with what is written the easy way written the one way.
  const normalized = alreadyNormalized ? menu : normalize(schema, menu)
  slots(normalized, problems)
  bedrock(normalized, problems)
  dialog(normalized, problems)
  safety(normalized, problems, known)
  const seenKeys = new Set(problems.filter((p) => p.code === 'unsafe-key').map((p) => JSON.stringify(p.path)))
  const seenNums = new Set(problems.filter((p) => p.code === 'unsafe-number').map((p) => JSON.stringify(p.path)))
  scanDocumentSafety(menu, [], problems, seenKeys, seenNums)
  return problems
}

/** Schema-independent recursive scan flagging own prototype-polluting keys and unsupported numbers as blocking. */
function scanDocumentSafety(value, path, problems, seenKeys, seenNums) {
  if (typeof value === 'number') {
    if (!isSupportedNumber(value)) {
      const pk = JSON.stringify(path)
      if (!seenNums.has(pk)) {
        seenNums.add(pk)
        problems.push({ path, message: `unsupported number '${value}' (must be finite and, if an integer, within ±2^53 - 1)`, blocking: true, code: 'unsafe-number' })
      }
    }
    return
  }
  if (Array.isArray(value)) {
    for (let i = 0; i < value.length; i++) scanDocumentSafety(value[i], [...path, i], problems, seenKeys, seenNums)
  } else if (isObject(value)) {
    for (const key of Object.keys(value)) {
      const childPath = [...path, key]
      if (!isSafeKey(key)) {
        const pk = JSON.stringify(childPath)
        if (!seenKeys.has(pk)) {
          seenKeys.add(pk)
          problems.push({ path: childPath, message: `unsafe key '${key}'`, blocking: true, code: 'unsafe-key' })
        }
      }
      scanDocumentSafety(value[key], childPath, problems, seenKeys, seenNums)
    }
  }
}

class Walker {
  constructor(schema, problems) {
    this.schema = schema
    this.problems = problems
  }

  /** [fix] is the key a mistyped one probably is, which the form offers as a button. */
  add(path, message, fix = null, extra = null) {
    const entry = fix ? { path, message, fix } : { path, message }
    if (extra) Object.assign(entry, extra)
    this.problems.push(entry)
  }

  /** Reports any own prototype-polluting keys nested inside unvalidated subtrees (unknown keys, custom properties, addon variants). */
  scanUnsafe(value, path) {
    if (Array.isArray(value)) {
      value.forEach((item, i) => this.scanUnsafe(item, [...path, i]))
    } else if (isObject(value)) {
      for (const key of Object.keys(value)) {
        if (!isSafeKey(key)) this.add([...path, key], `unsafe key '${key}'`, null, { blocking: true, code: 'unsafe-key' })
        else this.scanUnsafe(value[key], [...path, key])
      }
    }
  }

  object(typeName, value, path, variant = false) {
    if (!isObject(value)) return this.add(path, 'should be an object')
    const fields = this.schema.fields(typeName)
    for (const field of fields) if (field.required && value[field.key] === undefined) this.add([...path, field.key], `'${field.key}' is required`)
    for (const key of Object.keys(value)) {
      if (!isSafeKey(key)) { this.add([...path, key], `unsafe key '${key}'`, null, { blocking: true, code: 'unsafe-key' }); continue }
      const field = fields.find((f) => f.key === key)
      if (!field) {
        if (typeName === 'Item' && key.includes(':')) { this.scanUnsafe(value[key], [...path, key]); continue }
        if (!(variant && key === 'type')) {
          const rk = `${typeName}.${key}`
          const moved = Object.hasOwn(RENAMED, rk) ? RENAMED[rk] : undefined
          if (moved) {
            this.add([...path, key], `'${key}' ${moved}`)
          } else {
            const names = fields.map((f) => f.key).filter((k) => !Object.hasOwn(value, k))
            this.add([...path, key], `'${key}' is not a key of ${what(typeName)}, so it is ignored${hint(key, names)}`, closest(key, names))
          }
          this.scanUnsafe(value[key], [...path, key])
        }
        continue
      }
      this.value(field.type, value[key], [...path, key], field)
    }
  }

  /** A number outside the limits the model gives it (of each entry, for a list): the same words as the plugin's. */
  range(field, value, path) {
    const number = numberOf(value, null)
    if (number === null || !field || (field.min === undefined && field.max === undefined)) return
    const { min, max } = field
    if ((min === undefined || number >= min) && (max === undefined || number <= max)) return
    this.add(path, `${min !== undefined && max !== undefined ? `should be from ${min} to ${max}` : min !== undefined ? `can't be below ${min}` : `can't be above ${max}`}, not ${value}`)
  }

  value(type, value, path, field = null, allowNull = true) {
    if (value === undefined) return
    if (value === null) {
      if (!allowNull) this.add(path, type.kind === 'object' ? 'should be an object' : 'cannot be null')
      return
    }
    switch (type.kind) {
      case 'string':
        if (typeof value === 'object') this.add(path, 'should be text'); break
      case 'duration':
        if (typeof value === 'object' || !DURATION.test(safeText(value).trim())) this.add(path, 'should be a time such as 5s, 500ms or 1m'); break
      case 'int': case 'number':
        if (typeof value === 'number' && !isSupportedNumber(value)) break
        if (typeof value !== 'number' && numberOf(value, null) === null && !(typeof value === 'string' && value.includes('%'))) this.add(path, 'should be a number')
        else if (type.kind === 'int' && typeof value === 'number' && !Number.isInteger(value)) this.add(path, 'should be a whole number')
        else this.range(field, value, path)
        break
      case 'boolean': if (typeof value !== 'boolean' && value !== 'true' && value !== 'false') this.add(path, 'should be true or false'); break
      case 'dynamic': {
        // A number or a switch, or text with a placeholder that the plugin works out when it draws the item.
        const text = typeof value === 'string' && /[%{]/.test(value)
        if (type.of === 'boolean') { if (typeof value !== 'boolean' && !text && flagOf(value, null) === null) this.add(path, 'should be true or false, or a placeholder that gives one') }
        else if (typeof value === 'number') { if (isSupportedNumber(value) && !Number.isInteger(value)) this.add(path, 'should be a whole number') }
        else if (!text && numberOf(value, null) === null) this.add(path, 'should be a number, or a placeholder such as %player_level% that gives one')
        if (type.of === 'int') this.range(field, value, path)
        break
      }
      // The plugin reads an enum in any case.
      case 'enum': {
        const text = typeof value === 'string' || (typeof value === 'number' && Number.isFinite(value)) || typeof value === 'boolean' ? String(value) : null
        if (text === null || !type.values.some((v) => v.toLowerCase() === text.toLowerCase())) {
          this.add(path, `'${text ?? typeof value}' is not one of ${type.values.join(', ')}${text !== null ? hint(text, type.values) : ''}`)
        }
        break
      }
      case 'list':
        // One entry may be written without the brackets (`slots = 5`).
        if (Array.isArray(value)) value.forEach((item, i) => this.value(type.of, item, [...path, i], field, false))
        else this.value(type.of, value, path, field, false)
        break
      case 'map':
        if (!isObject(value)) this.add(path, 'should be an object')
        else {
          for (const key of Object.keys(value)) {
            if (!isSafeKey(key)) { this.add([...path, key], `unsafe key '${key}'`, null, { blocking: true, code: 'unsafe-key' }); continue }
            this.value(type.of, value[key], [...path, key], null, false)
          }
        }
        break
      case 'object': this.object(type.type, value, path); break
      case 'poly': {
        if (!isObject(value)) return this.add(path, 'should be an object')
        const name = value.type
        if (typeof name !== 'string') return this.add([...path, 'type'], "'type' is required")
        const typeName = this.schema.variantType(type.base, name)
        // A name with a colon is a type another plugin added, which the editor cannot know.
        if (!typeName) {
          if (!name.includes(':')) this.add([...path, 'type'], `'${name}' is not ${/^[aeiou]/i.test(type.base) ? 'an' : 'a'} ${type.base.toLowerCase()}${hint(name, this.schema.variants(type.base)) || ' (see the list in the README)'}`, closest(name, this.schema.variants(type.base)))
          this.scanUnsafe(value, path)
          return
        }
        this.object(typeName, value, path, true)
        break
      }
    }
  }
}

/** How a type reads in a sentence. */
function what(typeName) {
  return typeName === 'Menu' ? 'a menu' : typeName === 'Item' ? 'an item' : `'${typeName.split(':').pop()}'`
}

/** The times the plugin reads: `5s`, `1m 30s`, `500ms`, or the ISO form. */
const DURATION = /^(?:(?:\d+(?:\.\d+)?(?:ns|us|ms|s|m|h|d)\s*)+|[-+]?P.+|[-+]?Infinity)$/i

/** Slots outside the window, and a menu matrix that breaks its rules or names missing items. */
function slots(menu, problems) {
  const count = slotCount(menu)
  const chest = menu.type === undefined || menu.type === 'chest'
  const matrixByItem = new Map()
  if (isObject(menu.matrix)) {
    const cells = Array.isArray(menu.matrix.cells) ? menu.matrix.cells : []
    const map = isObject(menu.matrix.map) ? menu.matrix.map : {}
    cells.forEach((row, r) => {
      const chars = typeof row === 'string' ? [...row] : []
      if (chars.length > 9) problems.push({ path: ['matrix', 'cells', r], message: 'a row of matrix.cells has more than 9 characters' })
      chars.forEach((c, column) => {
        const target = map[c]
        if (typeof target === 'string') {
          if (!matrixByItem.has(target)) matrixByItem.set(target, [])
          matrixByItem.get(target).push(r * 9 + column)
        }
      })
    })
    if (chest && cells.length * 9 > count) {
      problems.push({ path: ['matrix', 'cells'], message: `matrix.cells has ${cells.length} rows, more than the menu` })
    }
    const itemsMap = isObject(menu.items) ? menu.items : {}
    for (const [character, name] of Object.entries(map)) {
      if ([...character].length !== 1) problems.push({ path: ['matrix', 'map', character], message: `matrix.map names single characters, not '${character}'` })
      else if (typeof name !== 'string' || !Object.hasOwn(itemsMap, name)) problems.push({ path: ['matrix', 'map', character], message: `the item '${typeof name === 'string' ? name : safeText(name, typeof name)}' is not in items` })
    }
  }
  for (const [name, item] of Object.entries(isObject(menu.items) ? menu.items : {})) {
    if (!isObject(item)) continue
    const claimed = [item.slot, ...(Array.isArray(item.slots) ? item.slots : [])].filter((n) => typeof n === 'number')
    // A negative slot is told by the limits the model gives; here is what the size of this menu adds.
    for (const slot of claimed) if (slot >= count) problems.push({ path: ['items', name, 'slot'], message: `slot ${slot} is outside the menu (0 to ${count - 1}); the slots after it are the player's inventory, which an item of the menu draws only with 'inventory-slots'` })
    const rows = (Array.isArray(item['inventory-slots']) ? item['inventory-slots'] : []).filter((n) => typeof n === 'number')
    const fromMatrix = matrixByItem.get(name) ?? []
    if (claimed.length === 0 && rows.length === 0 && fromMatrix.length === 0) problems.push({ path: ['items', name], message: 'has no slot, so it is never shown' })
  }
  if (chest) {
    if (count % 9 !== 0 || count < 9 || count > 54) problems.push({ path: ['size'], message: `size ${count} is not 9, 18, … 54` })
  } else {
    const type = safeText(menu.type).trim().toLowerCase()
    if (type && type !== 'dialog' && !SAFE_CONTAINER_TYPES.has(type)) {
      problems.push({ path: ['type'], message: `inventory type '${safeText(menu.type, typeof menu.type)}' has vanilla slot/recipe logic; prefer chest, hopper, dispenser, dropper, shulker_box or barrel` })
    }
  }
}

/** Bedrock form checks: modal buttons, custom form fields, unique ids and slider/dropdown bounds. */
function bedrock(menu, problems) {
  const cfg = menu.bedrock
  if (!isObject(cfg)) return
  const mode = safeText(cfg.mode, 'AUTO').toUpperCase()
  if (mode === 'MODAL') {
    if (!isObject(cfg.confirm)) problems.push({ path: ['bedrock', 'confirm'], message: 'MODAL mode needs a confirm button' })
    if (!isObject(cfg.cancel)) problems.push({ path: ['bedrock', 'cancel'], message: 'MODAL mode needs a cancel button' })
  }
  const fields = Array.isArray(cfg.fields) ? cfg.fields : []
  if (mode === 'CUSTOM' && fields.length === 0) {
    problems.push({ path: ['bedrock', 'fields'], message: 'CUSTOM mode needs at least one field' })
  }
  const seen = new Set()
  fields.forEach((field, index) => {
    if (!isObject(field)) return
    const type = safeText(field.type).toLowerCase()
    const path = ['bedrock', 'fields', index]
    if (type !== 'label' && typeof field.id === 'string') {
      const id = field.id.trim()
      if (!id) problems.push({ path: [...path, 'id'], message: 'id cannot be empty' })
      else if (seen.has(id)) problems.push({ path: [...path, 'id'], message: `duplicate field id '${id}'` })
      else seen.add(id)
    }
    if (type === 'dropdown') {
      const options = Array.isArray(field.options) ? field.options : []
      if (options.length === 0) problems.push({ path: [...path, 'options'], message: 'dropdown needs at least one option' })
      else if (typeof field.default === 'number' && (field.default < 0 || field.default >= options.length)) {
        problems.push({ path: [...path, 'default'], message: `default ${field.default} is outside 0..${options.length - 1}` })
      }
    }
    if (type === 'step-slider') {
      const steps = Array.isArray(field.steps) ? field.steps : []
      if (steps.length === 0) problems.push({ path: [...path, 'steps'], message: 'step-slider needs at least one step' })
      else if (typeof field.default === 'number' && (field.default < 0 || field.default >= steps.length)) {
        problems.push({ path: [...path, 'default'], message: `default ${field.default} is outside 0..${steps.length - 1}` })
      }
    }
    if (type === 'slider') {
      const min = typeof field.min === 'number' ? field.min : 0
      const max = typeof field.max === 'number' ? field.max : 100
      const step = typeof field.step === 'number' ? field.step : 1
      if (max <= min) problems.push({ path: [...path, 'max'], message: `max (${max}) must be greater than min (${min})` })
      if (step <= 0) problems.push({ path: [...path, 'step'], message: `step (${step}) must be positive` })
      if (typeof field.default === 'number' && (field.default < min || field.default > max)) {
        problems.push({ path: [...path, 'default'], message: `default (${field.default}) must be between ${min} and ${max}` })
      }
    }
  })
}

const DIALOG_INPUT_ID = /^[A-Za-z0-9_]+$/

/** Dialog menu checks: input ids, option/range bounds, regex compilation and fallback/kind completeness. */
function dialog(menu, problems) {
  const cfg = menu.dialog
  const isDialogType = safeText(menu.type).trim().toLowerCase() === 'dialog'
  const hasItems = (isObject(menu.items) && Object.keys(menu.items).length > 0) || Boolean(menu.pages)
  if (!isObject(cfg)) {
    if (isDialogType && !hasItems) {
      problems.push({ path: ['type'], message: "type is 'dialog' with neither a dialog section nor items" })
    }
    return
  }
  const rawKind = safeText(cfg.kind, 'AUTO').toUpperCase()
  const kind = rawKind !== 'AUTO' ? rawKind
    : (cfg.confirm || cfg.cancel) ? 'CONFIRMATION'
      : (Array.isArray(cfg.dialogs) && cfg.dialogs.length) ? 'DIALOG_LIST'
        : (Array.isArray(cfg.buttons) && cfg.buttons.length) ? 'MULTI_ACTION'
          : (Array.isArray(cfg.inputs) && cfg.inputs.length) ? 'CONFIRMATION'
            : cfg.action ? 'NOTICE'
              : hasItems ? 'MULTI_ACTION' : 'NOTICE'

  if (safeText(cfg.fallback, 'AUTO').toUpperCase() === 'MENU' && !safeText(cfg['fallback-menu']).trim()) {
    problems.push({ path: ['dialog', 'fallback-menu'], message: 'fallback is MENU, which needs fallback-menu' })
  }
  if (kind === 'DIALOG_LIST' && (!Array.isArray(cfg.dialogs) || cfg.dialogs.length === 0)) {
    problems.push({ path: ['dialog', 'dialogs'], message: 'DIALOG_LIST needs at least one menu in dialogs' })
  }
  if (kind === 'MULTI_ACTION' && (!Array.isArray(cfg.buttons) || cfg.buttons.length === 0) && !hasItems) {
    problems.push({ path: ['dialog', 'buttons'], message: 'MULTI_ACTION needs buttons or menu items' })
  }

  const inputs = Array.isArray(cfg.inputs) ? cfg.inputs : []
  const seen = new Set()
  inputs.forEach((field, index) => {
    if (!isObject(field)) return
    const type = safeText(field.type).toLowerCase()
    const path = ['dialog', 'inputs', index]
    if (typeof field.id === 'string') {
      const id = field.id.trim()
      if (!id || !DIALOG_INPUT_ID.test(id)) {
        problems.push({ path: [...path, 'id'], message: `dialog input id '${field.id}' must use only letters, digits and underscores` })
      } else if (seen.has(id)) {
        problems.push({ path: [...path, 'id'], message: `duplicate input id '${id}'` })
      } else {
        seen.add(id)
      }
    }
    if (type === 'text' && typeof field.match === 'string' && field.match) {
      try { new RegExp(field.match) } catch (e) {
        problems.push({ path: [...path, 'match'], message: `invalid regex '${field.match}': ${e.message}` })
      }
    }
    if (type === 'number-range') {
      const start = typeof field.start === 'number' ? field.start : 0
      const end = typeof field.end === 'number' ? field.end : 100
      if (end <= start) problems.push({ path: [...path, 'end'], message: `end (${end}) must be greater than start (${start})` })
      if (typeof field.step === 'number' && field.step <= 0) problems.push({ path: [...path, 'step'], message: `step (${field.step}) must be positive` })
      if (typeof field.initial === 'number' && (field.initial < start || field.initial > end)) {
        problems.push({ path: [...path, 'initial'], message: `initial (${field.initial}) must be between ${start} and ${end}` })
      }
    }
    if (type === 'single-option') {
      const opts = Array.isArray(field.options) ? field.options : []
      if (opts.length === 0) problems.push({ path: [...path, 'options'], message: 'single-option needs at least one option' })
      let initials = 0
      const optIds = new Set()
      opts.forEach((opt, oi) => {
        if (!isObject(opt)) return
        if (opt.initial) initials++
        const oid = safeText(opt.id).trim()
        if (!oid) problems.push({ path: [...path, 'options', oi, 'id'], message: 'option id cannot be empty' })
        else if (optIds.has(oid)) problems.push({ path: [...path, 'options', oi, 'id'], message: `duplicate option id '${oid}'` })
        else optIds.add(oid)
      })
      if (initials > 1) problems.push({ path: [...path, 'options'], message: 'single-option can have at most one initial option' })
    }
  })
}

/**
 * Items whose material is not an item that [known] (see `knownItems`) lists: a key of the game that does not exist, or an item that the server's plugin of that source does not have,
 * with the one it was probably meant to be, as the plugin says it. A source the editor has no list of (heads, another plugin's items) and text with a placeholder are left alone.
 */
function checkMaterial(item, path, known, problems) {
  const text = typeof item?.material === 'string' ? item.material.trim() : ''
  if (!text || /[%{]/.test(text)) return
  const colon = text.indexOf(':')
  const prefix = colon < 0 ? '' : text.slice(0, colon).toLowerCase()
  const name = colon < 0 ? text : text.slice(colon + 1)
  if (name.includes(':')) return
  let pool, what, word
  if (prefix === '' || prefix === 'minecraft') { pool = known.vanilla; what = 'an item of the game'; word = name.toLowerCase() }
  else if (known.custom.has(prefix)) { pool = known.custom.get(prefix); what = `an item of ${prefix}`; word = name }
  else return
  if (!pool.has(word)) problems.push({ path: [...path, 'material'], message: `'${text}' isn't ${what}${hint(word, [...pool])}` })
}

function materials(menu, known, problems) {
  for (const [id, item] of Object.entries(isObject(menu.items) ? menu.items : {})) checkMaterial(item, ['items', id], known, problems)
  if (isObject(menu.pages)) {
    if (isObject(menu.pages.item)) checkMaterial(menu.pages.item, ['pages', 'item'], known, problems)
    if (isObject(menu.pages.empty)) checkMaterial(menu.pages.empty, ['pages', 'empty'], known, problems)
    if (isObject(menu.pages.matrix?.templates)) {
      for (const [ch, tmpl] of Object.entries(menu.pages.matrix.templates)) checkMaterial(tmpl, ['pages', 'matrix', 'templates', ch], known, problems)
    }
  }
  if (Array.isArray(menu.animation?.frames)) {
    menu.animation.frames.forEach((frame, fi) => {
      if (!isObject(frame?.items)) return
      for (const [id, item] of Object.entries(frame.items)) checkMaterial(item, ['animation', 'frames', fi, 'items', id], known, problems)
    })
  }
  if (isObject(menu.dialog)) {
    if (Array.isArray(menu.dialog.body)) {
      menu.dialog.body.forEach((el, bi) => {
        if (isObject(el) && safeText(el.type).toLowerCase() === 'item' && isObject(el.item)) {
          checkMaterial(el.item, ['dialog', 'body', bi, 'item'], known, problems)
        }
      })
    }
    const checkBtn = (btn, path) => { if (isObject(btn) && btn.material) checkMaterial({ material: btn.material }, path, known, problems) }
    checkBtn(menu.dialog.action, ['dialog', 'action'])
    checkBtn(menu.dialog.confirm, ['dialog', 'confirm'])
    checkBtn(menu.dialog.cancel, ['dialog', 'cancel'])
    checkBtn(menu.dialog.exit, ['dialog', 'exit'])
    if (Array.isArray(menu.dialog.buttons)) menu.dialog.buttons.forEach((b, bi) => checkBtn(b, ['dialog', 'buttons', bi]))
  }
}

/** Whether [a] can hand out a reward or cause an irreversible side effect (mirrors `ActionRunner.commitsDeposit`). */
function commitsDeposit(a) {
  if (!isObject(a)) return false
  switch (a.type) {
    case 'message': case 'broadcast': case 'actionbar': case 'json': case 'sound':
    case 'open': case 'close': case 'refresh': case 'page': case 'stop':
    case 'title': case 'boss-bar': case 'book': case 'particle':
    case 'log': case 'take-item': case 'clear-items': case 'cooldown':
      return false
    case 'money': case 'experience': case 'level': case 'permission': case 'group':
      return !a.take
    case 'chance': case 'delay':
      return commitsDeposit(a.action)
    case 'all': case 'random': case 'run-for':
      return Array.isArray(a.actions) && a.actions.some(commitsDeposit)
    default:
      return true
  }
}

/** Whether [a] is a charge, limit, or stop that can abort an action list. */
function canAbortCharge(a) {
  if (!isObject(a)) return false
  switch (a.type) {
    case 'take-item': case 'cooldown': case 'stop':
      return true
    case 'money': case 'experience': case 'level': case 'permission': case 'group':
      return Boolean(a.take)
    case 'variable':
      return a.replace === false || a.min !== undefined || a.max !== undefined
    default:
      return false
  }
}

const isPlaceholder = (v) => typeof v === 'string' && /[%{]/.test(v)

/** Checks deposit safety, action/condition/pages invariants, and positive-only amounts across the menu. */
function safety(menu, problems, known = null) {
  const hasOverlay = Object.values(isObject(menu.items) ? menu.items : {}).some((it) => Array.isArray(it?.['inventory-slots']) && it['inventory-slots'].length > 0)

  const checkCondition = (c, path) => {
    if (!isObject(c)) return
    if (c.type === 'held-item' && c.hand !== undefined) {
      const hand = safeText(c.hand).toUpperCase()
      if (hand !== 'HAND' && hand !== 'OFF_HAND') {
        problems.push({ path: [...path, 'hand'], message: `hand must be HAND or OFF_HAND, not '${safeText(c.hand, typeof c.hand)}'` })
      }
    }
    if (c.type === 'near' && c.distance !== undefined) {
      const d = numberOf(c.distance, null)
      if (d !== null && d <= 0) problems.push({ path: [...path, 'distance'], message: `distance must be above 0, not ${c.distance}` })
    }
    if (c.type === 'client') {
      const hasAny = c.edition != null || c.dialogs != null || c['min-protocol'] != null || c['max-protocol'] != null || c['min-version'] != null || c['max-version'] != null
      if (!hasAny) problems.push({ path, message: 'client condition needs at least one filter (edition, dialogs, or protocol/version bounds)' })
    }
    if (c.type === 'gamemode' && Array.isArray(c.modes) && c.modes.length === 0) {
      problems.push({ path: [...path, 'modes'], message: 'gamemode needs at least one mode' })
    }
    if (c.type === 'world' && Array.isArray(c.names) && c.names.length === 0) {
      problems.push({ path: [...path, 'names'], message: 'world needs at least one world name' })
    }
    if (c.type === 'not' && isObject(c.condition)) checkCondition(c.condition, [...path, 'condition'])
    if ((c.type === 'all' || c.type === 'any') && Array.isArray(c.conditions)) {
      c.conditions.forEach((child, i) => checkCondition(child, [...path, 'conditions', i]))
    }
  }

  const checkAction = (a, path) => {
    if (!isObject(a)) return
    if (a.type === 'give-item' && known && isObject(a.item)) checkMaterial(a.item, [...path, 'item'], known, problems)
    if (a.type === 'page') {
      const hasBy = a.by !== undefined && a.by !== null
      const hasTo = a.to !== undefined && a.to !== null && safeText(a.to) !== ''
      if (hasBy === hasTo) problems.push({ path, message: 'page needs either by or to, not both or neither' })
    }
    if (a.type === 'title') {
      const t = typeof a.title === 'string' ? a.title : ''
      const s = typeof a.subtitle === 'string' ? a.subtitle : ''
      if (!t && !s) problems.push({ path, message: 'title needs a title or a subtitle' })
    }
    if (a.type === 'random' && Array.isArray(a.actions) && a.actions.length === 0) {
      problems.push({ path: [...path, 'actions'], message: 'random needs at least one action' })
    }
    if (a.type === 'book' && Array.isArray(a.pages) && a.pages.length === 0) {
      problems.push({ path: [...path, 'pages'], message: 'book needs at least one page' })
    }
    if (a.type === 'variable') {
      const op = safeText(a.op, 'SET').toUpperCase()
      const hasMin = a.min !== undefined && a.min !== null && safeText(a.min).trim() !== ''
      const hasMax = a.max !== undefined && a.max !== null && safeText(a.max).trim() !== ''
      if ((hasMin || hasMax) && !NUMERIC_VARIABLE_OPS.has(op)) {
        problems.push({ path: [...path, hasMin ? 'min' : 'max'], message: `min and max bounds only apply to numeric variable ops (INC, DEC, MUL, DIV), not ${op}` })
      } else if (hasMin && hasMax && !isPlaceholder(a.min) && !isPlaceholder(a.max)) {
        const min = numberOf(a.min, null)
        const max = numberOf(a.max, null)
        if (min !== null && max !== null && min > max) {
          problems.push({ path: [...path, 'min'], message: `min (${safeText(a.min)}) can't be above max (${safeText(a.max)})` })
        }
      }
    }
    if (a.type === 'money' || a.type === 'experience' || a.type === 'level') {
      const raw = a.amount
      if (raw !== undefined && raw !== null && safeText(raw).trim() !== '' && !isPlaceholder(raw)) {
        const n = numberOf(raw, null)
        if (n === null || n <= 0) {
          problems.push({ path: [...path, 'amount'], message: `amount must be positive, not '${safeText(raw, typeof raw)}'` })
        } else if ((a.type === 'experience' || a.type === 'level') && !Number.isInteger(n)) {
          problems.push({ path: [...path, 'amount'], message: `amount must be a positive whole number, not '${safeText(raw, typeof raw)}'` })
        }
      }
    }
    if ((a.type === 'delay' || a.type === 'chance') && isObject(a.action)) checkAction(a.action, [...path, 'action'])
    if ((a.type === 'all' || a.type === 'random' || a.type === 'run-for') && Array.isArray(a.actions)) {
      a.actions.forEach((child, i) => checkAction(child, [...path, 'actions', i]))
    }
    if (a.type === 'input') {
      if (Array.isArray(a.then)) {
        if (a.then.length === 0) problems.push({ path: [...path, 'then'], message: 'input needs at least one action in then' })
        a.then.forEach((child, i) => checkAction(child, [...path, 'then', i]))
      }
      if (a.cancel !== undefined && safeText(a.cancel).trim() === '') {
        problems.push({ path: [...path, 'cancel'], message: 'cancel cannot be empty' })
      }
      const maxLen = typeof a['max-length'] === 'number' ? a['max-length'] : 256
      if (typeof a.initial === 'string' && !isPlaceholder(a.initial) && a.initial.length > maxLen) {
        problems.push({ path: [...path, 'initial'], message: `initial is longer than max-length (${maxLen})` })
      }
      if (typeof a.match === 'string' && a.match.length > 0) {
        try { new RegExp(a.match) } catch { problems.push({ path: [...path, 'match'], message: `'${a.match}' is not a valid regular expression` }) }
      }
      if (Array.isArray(a['on-cancel'])) a['on-cancel'].forEach((child, i) => checkAction(child, [...path, 'on-cancel', i]))
    }
  }

  const checkActionList = (list, path) => {
    if (!Array.isArray(list)) return
    list.forEach((a, i) => checkAction(a, [...path, i]))
  }

  const checkGate = (gate, path) => {
    if (!isObject(gate)) return
    checkActionList(gate.pass, [...path, 'pass'])
    checkActionList(gate.deny, [...path, 'deny'])
    if (Array.isArray(gate.require)) {
      gate.require.forEach((entry, i) => {
        if (!isObject(entry)) return
        checkCondition(entry.condition, [...path, 'require', i, 'condition'])
        checkActionList(entry.pass, [...path, 'require', i, 'pass'])
        checkActionList(entry.deny, [...path, 'require', i, 'deny'])
      })
    }
  }

  const checkItem = (item, path) => {
    if (!isObject(item)) return
    checkGate(item.view, [...path, 'view'])
    if (isObject(item.click)) {
      for (const kind of ['any', 'left', 'right', 'shift-left', 'shift-right', 'middle']) {
        const handler = item.click[kind]
        if (!isObject(handler)) continue
        checkGate(handler.require, [...path, 'click', kind, 'require'])
        checkActionList(handler.actions, [...path, 'click', kind, 'actions'])
      }
    }
    if (isObject(item.accept)) {
      if (hasOverlay) {
        problems.push({ path: [...path, 'accept'], message: "accepts items, which can't work in a menu that draws in the player's inventory" })
      }
      const thenList = Array.isArray(item.accept.then) ? item.accept.then : []
      if (thenList.length === 0) problems.push({ path: [...path, 'accept', 'then'], message: 'accept needs at least one action in then' })
      checkActionList(thenList, [...path, 'accept', 'then'])
      checkActionList(item.accept.reject, [...path, 'accept', 'reject'])
      let sawCommit = false
      for (let i = 0; i < thenList.length; i++) {
        const a = thenList[i]
        if (sawCommit && canAbortCharge(a)) {
          problems.push({
            path: [...path, 'accept', 'then', i],
            message: 'a charge or aborting check after a reward keeps the offered item if it aborts; put charges and checks before rewards',
          })
          break
        }
        if (commitsDeposit(a)) sawCommit = true
      }
    }
  }

  checkGate(menu.open, ['open'])
  checkActionList(menu['on-open'], ['on-open'])
  checkActionList(menu['on-close'], ['on-close'])
  if (Array.isArray(menu['open-with'])) {
    menu['open-with'].forEach((act, i) => { if (isObject(act)) checkGate(act.require, ['open-with', i, 'require']) })
  }
  for (const [id, item] of Object.entries(isObject(menu.items) ? menu.items : {})) checkItem(item, ['items', id])
  if (isObject(menu.pages)) {
    const p = menu.pages
    const pSlots = Array.isArray(p.slots) ? p.slots : []
    const pLayout = Array.isArray(p.layout) ? p.layout : []
    const hasMatrix = isObject(p.matrix)
    if (pSlots.length > 0 && pLayout.length > 0) {
      problems.push({ path: ['pages', 'layout'], message: 'pages take slots or a layout, not both' })
    }
    if (hasMatrix && (pSlots.length > 0 || pLayout.length > 0)) {
      problems.push({ path: ['pages', 'matrix'], message: 'pages take a matrix, or slots, or a layout, only one of them' })
    }
    if (hasMatrix && isObject(p.item)) {
      problems.push({ path: ['pages', 'item'], message: 'pages with a matrix take their items from matrix.templates, not from item' })
    }
    if (!hasMatrix && !isObject(p.item)) {
      problems.push({ path: ['pages', 'item'], message: 'pages need an item for each element, or a matrix with templates' })
    }
    const cellChar = p.cell === undefined ? 'x' : safeText(p.cell)
    if ([...cellChar].length !== 1) {
      problems.push({ path: ['pages', 'cell'], message: `pages.cell must be a single character, not '${cellChar}'` })
    }
    pLayout.forEach((row, r) => {
      if (typeof row === 'string' && [...row].length > 9) problems.push({ path: ['pages', 'layout', r], message: 'a row of pages.layout has more than 9 characters' })
    })
    if (new Set(pSlots).size !== pSlots.length) {
      problems.push({ path: ['pages', 'slots'], message: 'a slot is listed twice in pages.slots' })
    }
    if (hasMatrix) {
      const mCells = Array.isArray(p.matrix.cells) ? p.matrix.cells : []
      const mTemplates = isObject(p.matrix.templates) ? p.matrix.templates : {}
      mCells.forEach((row, r) => {
        if (typeof row === 'string' && [...row].length > 9) problems.push({ path: ['pages', 'matrix', 'cells', r], message: 'a row of pages.matrix.cells has more than 9 characters' })
      })
      for (const key of Object.keys(mTemplates)) {
        if ([...key].length !== 1) problems.push({ path: ['pages', 'matrix', 'templates', key], message: `pages.matrix.templates keys must be single characters, not '${key}'` })
      }
      const matched = mCells.some((row) => typeof row === 'string' && [...row].some((c) => Object.hasOwn(mTemplates, c)))
      if (!matched) problems.push({ path: ['pages', 'matrix'], message: 'pages.matrix needs at least one cell matching a template key' })
    } else if (pLayout.length > 0) {
      const matched = [...cellChar].length === 1 && pLayout.some((row) => typeof row === 'string' && [...row].includes(cellChar))
      if (!matched) problems.push({ path: ['pages', 'layout'], message: `pages.layout has no '${cellChar}' cells` })
    } else if (pSlots.length === 0) {
      problems.push({ path: ['pages', 'slots'], message: 'pages need at least one slot' })
    }
    if (isObject(p.item)) checkItem(p.item, ['pages', 'item'])
    if (isObject(p.empty)) checkItem(p.empty, ['pages', 'empty'])
    if (isObject(p.matrix?.templates)) {
      for (const [ch, tmpl] of Object.entries(p.matrix.templates)) checkItem(tmpl, ['pages', 'matrix', 'templates', ch])
    }
  }
  if (isObject(menu.animation)) {
    checkActionList(menu.animation['on-start'], ['animation', 'on-start'])
    checkActionList(menu.animation['on-end'], ['animation', 'on-end'])
    if (Array.isArray(menu.animation.frames)) {
      if (menu.animation.frames.length === 0) problems.push({ path: ['animation', 'frames'], message: 'animation needs at least one frame' })
      menu.animation.frames.forEach((frame, fi) => {
        if (!isObject(frame)) return
        checkGate(frame.require, ['animation', 'frames', fi, 'require'])
        checkActionList(frame['on-start'], ['animation', 'frames', fi, 'on-start'])
        checkActionList(frame['on-end'], ['animation', 'frames', fi, 'on-end'])
        for (const [id, item] of Object.entries(isObject(frame.items) ? frame.items : {})) checkItem(item, ['animation', 'frames', fi, 'items', id])
      })
    }
  }
  if (isObject(menu.bedrock)) {
    if (Array.isArray(menu.bedrock.buttons)) {
      menu.bedrock.buttons.forEach((b, i) => {
        if (!isObject(b)) return
        checkGate(b.view, ['bedrock', 'buttons', i, 'view'])
        checkGate(b.require, ['bedrock', 'buttons', i, 'require'])
        checkActionList(b.actions, ['bedrock', 'buttons', i, 'actions'])
      })
    }
    if (isObject(menu.bedrock.confirm)) {
      checkGate(menu.bedrock.confirm.require, ['bedrock', 'confirm', 'require'])
      checkActionList(menu.bedrock.confirm.actions, ['bedrock', 'confirm', 'actions'])
    }
    if (isObject(menu.bedrock.cancel)) {
      checkGate(menu.bedrock.cancel.require, ['bedrock', 'cancel', 'require'])
      checkActionList(menu.bedrock.cancel.actions, ['bedrock', 'cancel', 'actions'])
    }
    checkActionList(menu.bedrock['on-submit'], ['bedrock', 'on-submit'])
    checkActionList(menu.bedrock['on-close'], ['bedrock', 'on-close'])
  }
}
