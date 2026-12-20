import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { Store } from '../src/store.js'
import { loadModel } from '../src/shared/bake.js'
import { Schema } from '../src/schema.js'
import { check } from '../src/check.js'
import { normalize } from '../src/normalize.js'
import { Pack, buildFont } from '../src/shared/pack.js'
import { geometry } from '../src/shared/window.js'
import { simpleFormButtons, pocketGrid } from '../src/bedrock.js'
import { previewMenu } from '../src/pages.js'
import { placements } from '../src/inventory.js'
import { write as writeHocon } from '../src/hoconWriter.js'
import { safeSkinUrl } from '../src/shared/assets.js'
import { encodeData, decodeData } from '../src/source.js'

const schema = new Schema(JSON.parse(readFileSync(new URL('../schema.json', import.meta.url))))

test('Store.dirty lazily tracks edits, undo back to saved, redo, markSaved, and explicit dirty flag', () => {
  const store = new Store({ title: 'Initial', size: 27 })
  assert.equal(store.dirty, false)

  store.set(['title'], 'Changed')
  assert.equal(store.dirty, true)

  store.undo()
  assert.equal(store.dirty, false, 'undoing back to saved state clears dirty')

  store.redo()
  assert.equal(store.dirty, true, 'redoing marks dirty again')

  store.markSaved()
  assert.equal(store.dirty, false)

  store.dirty = true
  assert.equal(store.dirty, true)
  store.set(['title'], 'Changed')
  assert.equal(store.dirty, true, 'explicit dirty clears saved snapshot')

  store.load({ title: 'Fresh', size: 9 })
  assert.equal(store.dirty, false)
})

test('loadModel caches both resolved models and missing nulls per assets instance', async () => {
  const reads = []
  const assets = {
    async json(ns, kind, path) {
      reads.push(`${ns}:${kind}/${path}`)
      if (ns === 'minecraft' && path === 'item/generated') return { parent: 'minecraft:builtin/generated' }
      if (ns === 'minecraft' && path === 'item/stick') return { parent: 'minecraft:item/generated', textures: { layer0: 'minecraft:item/stick' } }
      return null
    },
  }

  const first = await loadModel(assets, 'minecraft:item/stick')
  const second = await loadModel(assets, 'item/stick')
  assert.equal(first, second, 'canonical key hits cache')
  assert.deepEqual(reads, ['minecraft:models/item/stick', 'minecraft:models/item/generated'])

  const missing1 = await loadModel(assets, 'minecraft:item/does_not_exist')
  const missing2 = await loadModel(assets, 'minecraft:item/does_not_exist')
  assert.equal(missing1, null)
  assert.equal(missing2, null)
  assert.equal(reads.filter((r) => r.includes('does_not_exist')).length, 1, 'missing model cached as null')
})

test('check with normalized: true matches default check on already-normalized menu', () => {
  const raw = {
    title: 'Shop',
    size: 27,
    items: {
      a: { material: 'stone', slot: 0, click: { any: { actions: [{ type: 'close' }] } } },
      bad: { material: 'stone', slot: 99 },
    },
  }
  const normalized = normalize(schema, raw)
  assert.deepEqual(check(schema, normalized, null, { normalized: true }), check(schema, normalized))
})

test('Pack.glyphFontIndex indexes bitmap characters without decoding PNGs and prioritizes minecraft:default', () => {
  const fakeZip = { list: () => ['assets/minecraft/font/default.json', 'assets/nexo/font/icons.json'], has: () => false }
  const fonts = new Map([
    ['nexo:icons', [{ type: 'bitmap', file: 'nexo:icon.png', chars: ['\uE001\uE002'] }]],
    ['minecraft:default', [{ type: 'bitmap', file: 'minecraft:def.png', chars: ['\uE001\u0000'] }]],
  ])
  const pack = new Pack(fakeZip, fonts, 'test-pack')
  const index = pack.glyphFontIndex()
  assert.equal(index.get('\uE001'), 'minecraft:default', 'minecraft:default wins when both define a char')
  assert.equal(index.get('\uE002'), 'nexo:icons')
  assert.equal(index.has('\u0000'), false, 'null placeholder chars are skipped')
  assert.equal(pack.fontCache.size, 0, 'no font PNGs decoded')
})

test('Pack.dispose closes cached glyph ImageBitmaps and clears caches', async () => {
  let closedCount = 0
  const fakeImg = { close() { closedCount++ } }
  const fakeZip = { list: () => [], has: () => false }
  const pack = new Pack(fakeZip, new Map(), 'test-pack')
  pack.fontCache.set('minecraft:default', Promise.resolve({
    glyphs: new Map([
      ['a', { image: fakeImg }],
      ['b', { image: fakeImg }], // shared spritesheet should only close once
    ]),
  }))
  pack.glyphFontIndex()
  pack.dispose()
  await new Promise((r) => setTimeout(r, 10))
  assert.equal(closedCount, 1, 'shared ImageBitmap closed once')
  assert.equal(pack.fontCache.size, 0)
  assert.equal(pack._glyphFontIndex, null)
})

test('buildFont preserves exact provider priority order under concurrent decoding', async () => {
  const delays = { 'first.png': 30, 'second.png': 5 }
  const fakeLoad = async (file) => {
    await new Promise((r) => setTimeout(r, delays[file] ?? 0))
    return {
      image: { width: 8, height: 8, source: file },
      pixels: new Uint8ClampedArray(8 * 8 * 4).fill(255),
    }
  }
  const font = await buildFont([
    { type: 'bitmap', file: 'first.png', chars: ['A'] },
    { type: 'bitmap', file: 'second.png', chars: ['AB'] },
  ], fakeLoad)
  // First provider wins for 'A' even though second.png decoded faster!
  assert.equal(font.glyphs.get('A').image.source, 'first.png')
  assert.equal(font.glyphs.get('B').image.source, 'second.png')
})

test('Store.set flushes non-quiet emit after quiet edit, materializes missing parents, and keeps dirty=false consistent', () => {
  const store = new Store({ title: 'T', pages: { catalog: { type: 'players' } } })
  const events = []
  store.onChange((quiet) => events.push(quiet))

  // Quiet edit followed by non-quiet edit with identical value must emit non-quietly without pushing a second undo step.
  store.set(['title'], 'Sword', true)
  const undoAfterQuiet = store.undoStack.length
  store.set(['title'], 'Sword', false)
  assert.deepEqual(events, [true, false])
  assert.equal(store.undoStack.length, undoAfterQuiet)

  // Missing parent container (`pages.item` absent) is materialized cleanly.
  store.set(['pages', 'item', 'material'], 'stone')
  assert.equal(store.get(['pages', 'item', 'material']), 'stone')

  // Prototype pollution keys are rejected.
  store.set(['__proto__', 'polluted'], true)
  assert.equal(({}).polluted, undefined)

  // Removing/moving/renaming on missing parents does not throw.
  store.remove(['does', 'not', 'exist'])
  store.move(['does', 'not', 'exist'], 0, 1)
  store.rename(['does', 'not', 'exist'], 'a', 'b')

  // Setting dirty = false snapshots `saved` so undo/redo stays consistent.
  store.dirty = true
  store.dirty = false
  assert.equal(store.dirty, false)
  store.set(['title'], 'Next')
  assert.equal(store.dirty, true)
  store.undo()
  assert.equal(store.dirty, false)
})

test('barrel geometry is 27 slots (3 rows), bedrock recognizes @pages.empty, and null items do not crash check/placements', () => {
  assert.equal(geometry({ type: 'barrel' }).rows, 3)

  const menu = {
    title: 'Paged',
    size: 27,
    pages: {
      catalog: { type: 'players' },
      slots: [0, 1],
      item: { material: 'stone', name: '{name}' },
      empty: { material: 'barrier', name: '&cNone' },
    },
    items: {},
  }
  const shown = previewMenu(menu, {}, { empty: true })
  const simple = simpleFormButtons(menu, shown)
  assert.equal(simple.buttons.length, 1, 'pages.empty must appear in Bedrock SimpleForm')
  assert.equal(simple.buttons[0].paged, true)
  assert.equal(simple.buttons[0].label, '&cNone')
  const pocket = pocketGrid(menu, shown)
  assert.equal(pocket.slots[0].paged, true)
  assert.equal(pocket.slots[0].id, null)

  // Null entry in menu.items must not throw in check() or placements().
  const broken = { title: 'Broken', size: 9, items: { bad: null } }
  assert.doesNotThrow(() => check(schema, broken))
  assert.doesNotThrow(() => placements(broken))
})

test('hoconWriter skips undefined values, safeSkinUrl accepts uppercase hex, buildFont closes shadowed bitmaps, and encodeData handles large payloads', async () => {
  const hocon = writeHocon({ title: 'T', missing: undefined, nested: { a: 1, b: undefined } })
  assert.equal(hocon.includes('undefined'), false)

  assert.equal(
    safeSkinUrl('https://textures.minecraft.net/texture/ABCDEF0123456789ABCDEF0123456789'),
    'https://textures.minecraft.net/texture/ABCDEF0123456789ABCDEF0123456789',
  )

  let shadowedClosed = 0
  let keptClosed = 0
  const fakeLoad = async (file) => ({
    image: { width: 8, height: 8, close() { if (file === 'shadowed.png') shadowedClosed++; else keptClosed++ } },
    width: 8,
    height: 8,
    pixels: new Uint8ClampedArray(8 * 8 * 4).fill(255),
  })
  await buildFont([
    { type: 'bitmap', file: 'winner.png', chars: ['A'] },
    { type: 'bitmap', file: 'shadowed.png', chars: ['A'] },
  ], fakeLoad)
  assert.equal(shadowedClosed, 1, 'shadowed bitmap closed immediately')
  assert.equal(keptClosed, 0, 'active bitmap stays open')

  // Large payload (would overflow String.fromCharCode(...bytes) if unchunked when compressed > 64KB).
  const big = { items: Object.fromEntries(Array.from({ length: 1500 }, (_, i) => [`i${i}`, { material: 'stone', name: `Item ${i} ${Math.sin(i)}` }])) }
  const encoded = await encodeData(big)
  const decoded = await decodeData(encoded)
  assert.equal(Object.keys(decoded.items).length, 1500)
})
