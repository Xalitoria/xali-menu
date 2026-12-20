// The panel of the "Pages" group: turning a menu into a paged one, choosing its catalog, the slots of its elements (picked in the window), and the
// values the item template can use. The template itself is an entry of the list of items, edited like any item.

import { h, doc } from './shared/dom.js'
import { isPlainObject, safeText } from './shared/util.js'
import { slotCount } from './check.js'
import { tryParseSettingInput } from './form.js'
import { defaultPages, interiorSlots, listedSlots, TEMPLATE } from './pages.js'
import { geometry } from './shared/window.js'

/** The first sentence of a text of the schema, for a line of help. */
const firstSentence = (text) => (text ?? '').split(/(?<=\.)\s/)[0]

/** The values that the template of a paged menu can use, as chips that copy `{name}`: those of the catalog, `index`, and the numbers of the page. */
export function valuesBar(app) {
  const own = Object.entries(app.catalogFields())
  const chip = (name, example, extra = '') => h('button', { class: `chip ${extra}`, title: example !== undefined ? `For example ${example}. Click to copy {${name}}.` : `Click to copy {${name}}.`,
    onclick: () => navigator.clipboard?.writeText(`{${name}}`) }, `{${name}}`, example !== undefined && h('small', null, example))
  return h('div', { class: 'values-bar' },
    h('div', { class: 'values-head' }, h('b', null, 'Values of an element'), h('small', { class: 'muted' }, 'Write these in the name, lore, material and actions.')),
    h('div', { class: 'chips' },
      own.map(([name, example]) => chip(name, example)),
      chip('index', '1'),
      own.length === 0 && h('small', { class: 'muted' }, 'This catalog does not say what its elements hold.')),
    h('div', { class: 'chips weak' }, ['page', 'pages', 'total', 'page_next', 'page_prev'].map((name) => chip(name, undefined, 'weak'))))
}

/**
 * The settings of a catalog of another plugin: a text field for each key the plugin described (its example as the placeholder), and the keys
 * it did not describe as JSON, so nothing is lost. A field left blank takes the key out.
 */
function settingsFields(app, catalog) {
  const described = app.catalogSettings(catalog.type)
  const keys = Object.keys(described)
  const others = Object.keys(catalog).filter((k) => k !== 'type' && !keys.includes(k))
  if (keys.length === 0) return app.form.json(['pages', 'catalog'], catalog, ['type'])
  return h('div', { class: 'catalog-settings' },
    keys.map((key) => {
      const value = catalog[key]
      const example = described[key]
      const input = h('input', {
        type: 'text',
        'data-field-key': `catalog-setting:${key}`,
        value: value === undefined ? '' : typeof value === 'string' ? value : JSON.stringify(value),
        placeholder: example,
        oninput: () => {
          if (input.value === '') {
            input.classList.remove('bad')
            input.removeAttribute?.('aria-invalid')
            input._xaliDirty = false
            app.store.remove(['pages', 'catalog', key], true)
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
          app.store.set(['pages', 'catalog', key], res.value, true)
        },
      })
      return h('div', { class: 'field', 'data-key': key }, h('label', { title: `For example ${described[key]}` }, key), h('div', { class: 'control' }, input))
    }),
    others.length > 0 && h('div', { class: 'field unknown' }, h('label', { title: 'Keys the plugin did not describe' }, 'other keys'),
      h('div', { class: 'control' }, app.form.json(['pages', 'catalog'], catalog, ['type', ...keys]))))
}

/** The content of the panel. */
export function pagesView(app) {
  const menu = app.store.value
  const pages = isPlainObject(menu.pages) ? menu.pages : null
  if (!pages) {
    const count = slotCount(menu)
    return h('div', { class: 'pages-panel' },
      h('p', null, 'A paged menu lists the elements of a catalog (the players online, the worlds, a list of your own) a page at a time, drawing the same item for each.'),
      h('div', { class: 'row-buttons' },
        h('button', { class: 'primary', onclick: () => { if (!app.commitActiveField()) return; app.store.set(['pages'], defaultPages(count, geometry(menu).columns)); app.picked.item = TEMPLATE; } }, 'Make this a paged menu')),
      h('p', { class: 'muted' }, 'It starts with the players online in the slots between the border. Change the catalog and the slots here, then edit the item in the list.'))
  }
  const { schema, form } = app
  const rawType = pages.catalog?.type
  const type = typeof rawType === 'string' ? rawType : undefined
  const typeName = type !== undefined ? schema.variantType('Catalog', type) : null
  const known = app.catalogTypes()
  const select = h('select', { 'aria-label': 'Catalog', onchange: () => app.store.set(['pages', 'catalog'], schema.blankVariant('Catalog', select.value)) },
    rawType === undefined && h('option', { value: '' }, 'choose…'),
    rawType !== undefined && (type === undefined || !known.includes(type)) && h('option', { value: safeText(rawType), selected: true }, `${safeText(rawType)} (unknown)`),
    known.map((n) => h('option', { value: n, selected: n === type }, n)))
  const help = typeName ? firstSentence(schema.type(typeName).doc) : null
  const slots = listedSlots(pages)
  const usesLayout = Boolean(pages.layout?.length)
  const usesMatrix = Boolean(pages.matrix)
  const columns = geometry(menu).columns
  const pagesType = schema.field(schema.root, 'pages').type.type
  return h('div', { class: 'pages-panel' },
    h('section', null,
      h('h4', null, 'Catalog'),
      h('p', { class: 'muted' }, 'Where the elements come from.'),
      select,
      help && h('div', { class: 'hint' }, doc(help)),
      typeName && form.object(typeName, ['pages', 'catalog'], { variant: true }),
      !typeName && type !== undefined && settingsFields(app, pages.catalog)),
    h('section', null,
      h('h4', null, 'Slots'),
      h('p', { class: 'muted' }, usesMatrix
        ? `The elements go into the ${slots.length} cells of pages.matrix (each character uses its own template).`
        : usesLayout
          ? `The elements go into the ${slots.length} cells of the layout of the pages. Pick the slots in the window to change them.`
          : `The elements go into ${slots.length} ${slots.length === 1 ? 'slot' : 'slots'}, in this order.`),
      h('div', { class: 'row-buttons' },
        !usesMatrix && h('button', { class: 'primary', onclick: () => app.paint(true) }, 'Pick the slots in the window'),
        h('button', { title: 'All the slots between the border', onclick: () => app.store.change((draft) => { delete draft.pages.layout; delete draft.pages.matrix; draft.pages.item ??= { material: 'paper', name: '&e{name}' }; draft.pages.slots = interiorSlots(slotCount(draft), columns); return draft }) }, 'Between the border'),
        !usesLayout && h('button', { title: 'Mark element slots with a text grid', onclick: () => app.store.change((draft) => { delete draft.pages.slots; delete draft.pages.matrix; draft.pages.item ??= { material: 'paper', name: '&e{name}' }; draft.pages.cell ??= 'x'; draft.pages.layout = ['         ', ' xxxxxxx ', '         ']; return draft }) }, 'Use layout'),
        !usesMatrix && h('button', { title: 'Give each character of a grid its own item template', onclick: () => { if (!app.commitActiveField()) return; app.store.change((draft) => { const tpl = draft.pages.item ?? { material: 'paper', name: '&e{name}' }; delete draft.pages.slots; delete draft.pages.layout; delete draft.pages.item; draft.pages.matrix = { cells: ['         ', ' xxxxxxx ', '         '], templates: { x: tpl } }; if (app.picked.item === TEMPLATE) app.picked.item = null; return draft }) } }, 'Use matrix'),
        h('button', { class: 'danger', onclick: () => app.store.change((draft) => { draft.pages.slots = []; delete draft.pages.layout; delete draft.pages.matrix; return draft }) }, 'Clear'))),
    h('section', null,
      h('h4', null, 'Order and layout'),
      form.object(pagesType, ['pages'], { only: usesMatrix ? ['sort', 'descending', 'matrix'] : usesLayout ? ['sort', 'descending', 'layout', 'cell'] : ['sort', 'descending'] })),
    h('section', null,
      h('h4', null, 'Items'),
      h('div', { class: 'row-buttons' },
        !usesMatrix && h('button', { onclick: () => { if (!app.commitActiveField()) return; app.editor.popover = null; app.pickItem(TEMPLATE) } }, 'Edit the item of each element'),
        h('button', { onclick: () => {
          if (!app.commitActiveField()) return
          if (!app.store.value.pages?.empty) app.store.set(['pages', 'empty'], { material: 'barrier', name: '&cNothing to show' })
          app.editor.popover = null
          app.pickItem('@pages.empty')
        } }, pages.empty ? 'Edit the item for no elements' : 'Add an item for no elements'))),
    h('section', null,
      h('div', { class: 'row-buttons' },
        h('button', { class: 'danger', onclick: () => { if (!app.commitActiveField()) return; app.store.remove(['pages']); app.picked.item = null; app.editor.popover = null; app.draw() } }, 'Make it a normal menu'))))
}
