import { test } from 'node:test'
import assert from 'node:assert/strict'
import { parse, HoconError } from '../src/hocon.js'
import { write } from '../src/hoconWriter.js'

test('reads keys, dotted keys and nested objects', () => {
  const value = parse('title = "T"\nsize: 27\nitems {\n  a { material = stone, slot = 0, click.any.actions = [ { type = close } ] }\n}\n')
  assert.deepEqual(value, { title: 'T', size: 27, items: { a: { material: 'stone', slot: 0, click: { any: { actions: [{ type: 'close' }] } } } } })
})

test('reads unquoted words, numbers, booleans, null and durations', () => {
  const value = parse('a = hello\nb = 1.5\nc = true\nd = null\ne = 20s\nf = minecraft:stone\ng = -3')
  assert.deepEqual(value, { a: 'hello', b: 1.5, c: true, d: null, e: '20s', f: 'minecraft:stone', g: -3 })
})

test('reads lists split by commas or lines, with comments', () => {
  const value = parse('a = [1, 2\n 3] # three\n// full line\nb = [\n  "x"\n  "y",\n]')
  assert.deepEqual(value, { a: [1, 2, 3], b: ['x', 'y'] })
})

test('merges objects with the same key and appends with +=', () => {
  const value = parse('a { x = 1 }\na { y = 2 }\nl = [1]\nl += 2\nb.c = 1\nb.d = 2')
  assert.deepEqual(value, { a: { x: 1, y: 2 }, l: [1, 2], b: { c: 1, d: 2 } })
})

test('reads escapes, quoted keys and multi-line strings', () => {
  const value = parse('a = "x\\ny\\u0041\\"q\\""\n"b.c" = 1\nd = """two\nlines"""')
  assert.deepEqual(value, { a: 'x\nyA"q"', 'b.c': 1, d: 'two\nlines' })
})

test('keeps # inside quotes and a // inside a url-like quoted string', () => {
  assert.deepEqual(parse('a = "#ff0000"\nb = "http://x"'), { a: '#ff0000', b: 'http://x' })
})

test('reports where a mistake is, and refuses substitutions', () => {
  assert.throws(() => parse('a = {\n b = 1\n'), (e) => e instanceof HoconError && /missing '}'/.test(e.message))
  assert.throws(() => parse('a = ${b}'), /substitutions/)
  assert.throws(() => parse('a = "open\n'), /unclosed/)
  assert.throws(() => parse('a b'), /expected '='/)
})

test('writes short plain objects on one line, long ones and maps of things spread out', () => {
  const text = write({ title: 'T', items: { a: { material: 'stone', slot: 0 } }, commands: ['x', 'y'] })
  assert.equal(text, 'title = "T"\ncommands = ["x", "y"]\nitems {\n    a = { material = "stone", slot = 0 }\n}\n')
  const two = write({ title: 'New menu', size: 27, inventory: { item0: { material: 'stone', slot: 0 }, item1: { material: 'stone', slot: 2 } }, items: { item1: { material: 'stone', slot: 0 } } })
  assert.equal(two, 'title = "New menu"\nsize = 27\ninventory {\n    item0 = { material = "stone", slot = 0 }\n    item1 = { material = "stone", slot = 2 }\n}\nitems {\n    item1 = { material = "stone", slot = 0 }\n}\n')
  assert.equal(write({ catalog: { type: 'players' }, empty: {} }), 'catalog = { type = "players" }\nempty = {}\n', 'one plain thing, or nothing, stays on a line')
  const long = write({ items: { a: { material: 'stone', note: 'x'.repeat(120) } } })
  assert.match(long, /^items \{\n    a \{\n        material = "stone"\n        note = /)
})

test('a long list of numbers is filled in lines, and reads back', () => {
  const slots = Array.from({ length: 28 }, (_, i) => 10 + i)
  const text = write({ pages: { slots } })
  const lines = text.split('\n')
  assert.equal(lines[0], 'pages {')
  assert.ok(lines.length < 10, 'not a line for each number')
  assert.ok(lines.every((line) => line.length <= 100))
  assert.ok(lines[2].endsWith(','))
  assert.deepEqual(parse(text), { pages: { slots } })
  assert.equal(write({ slots: [1, 2, 3] }), 'slots = [1, 2, 3]\n', 'a short one stays on a line')
})

test('what is written reads back the same', () => {
  const original = {
    title: '&6Shop', size: 54, 'weird key': { x: [1, 2.5, true, null] },
    items: { a: { material: 'stone', slot: 0, click: { left: { actions: [{ type: 'message', text: 'a '.repeat(60) }, { type: 'close' }] } } } },
  }
  assert.deepEqual(parse(write(original)), original)
})

test('refuses prototype-polluting keys', () => {
  assert.throws(() => parse('__proto__.polluted = true'), (e) => e instanceof HoconError && /unsafe key/.test(e.message))
  assert.throws(() => parse('constructor.prototype.polluted = true'), (e) => e instanceof HoconError && /unsafe key/.test(e.message))
  assert.throws(() => parse('a { "__proto__" { polluted = true } }'), (e) => e instanceof HoconError && /unsafe key/.test(e.message))
  assert.equal(({}).polluted, undefined)
})

test('rejects non-finite and unsafe integer numbers in HOCON parse and write', () => {
  for (const bad of ['x = 1e309', 'x = -1e309', 'x = 1e999']) {
    assert.throws(() => parse(bad), (e) => e instanceof HoconError && /non-finite/.test(e.message) && e.line === 1 && e.column === 5)
  }
  for (const bad of ['x = 9007199254740993', 'x = -9007199254740993', 'x = 9007199254740993.0', 'x = 1e18']) {
    assert.throws(() => parse(bad), (e) => e instanceof HoconError && /safe/.test(e.message) && e.line === 1 && e.column === 5)
  }
  assert.deepEqual(parse('ok = 9007199254740991\ns = "9007199254740993"'), { ok: 9007199254740991, s: '9007199254740993' })
  for (const bad of [Infinity, -Infinity, Number.NaN, 9007199254740992, 1e18]) {
    assert.throws(() => write({ x: bad }), RangeError)
    assert.throws(() => write({ slots: [...Array.from({ length: 30 }, (_, i) => i + 10), bad] }), RangeError)
  }
})

test('rejects missing values and assignment syntax inside unquoted HOCON values', () => {
  assert.throws(() => parse('title = ,\nsize = 27'), (e) => e instanceof HoconError && /expected a value/.test(e.message))
  assert.throws(() => parse('title =\nsize = 27'), (e) => e instanceof HoconError && /unexpected '='/.test(e.message))
  assert.throws(() => parse('title =\nsize: 27'), (e) => e instanceof HoconError && /unexpected ':'/.test(e.message))
  assert.throws(() => parse('title =\nitems {}'), (e) => e instanceof HoconError && /unexpected '\{'/.test(e.message))
  assert.throws(() => parse('title = a = b'), (e) => e instanceof HoconError && /unexpected '='/.test(e.message))
  assert.throws(() => parse('title ='), (e) => e instanceof HoconError && /expected a value/.test(e.message))
  assert.throws(() => parse('a =\nb:42'), (e) => e instanceof HoconError && /unexpected ':'/.test(e.message))
  assert.throws(() => parse('a =\nb:true'), (e) => e instanceof HoconError && /unexpected ':'/.test(e.message))
  assert.throws(() => parse('title =\nsize:27'), (e) => e instanceof HoconError && /unexpected ':'/.test(e.message))
  assert.throws(() => parse('x = [{}{}]'), (e) => e instanceof HoconError && /expected ',' or newline/.test(e.message))
  assert.throws(() => parse('x = ["a""b"]'), (e) => e instanceof HoconError && /expected ',' or newline/.test(e.message))
  assert.throws(() => parse('{a:{}b:1}'), (e) => e instanceof HoconError && /expected ',' or newline/.test(e.message))
  assert.throws(() => parse('x = [,1,,2]'), HoconError)
  assert.throws(() => parse('x = [,]'), HoconError)
  assert.throws(() => parse('x = [1,,]'), (e) => e instanceof HoconError && /unexpected ','/.test(e.message))
  assert.throws(() => parse('{,a:1}'), HoconError)
  assert.throws(() => parse('{a:1,,b:2}'), (e) => e instanceof HoconError && /unexpected ','/.test(e.message))
  assert.deepEqual(parse('title =\n  "hello"\nmat = minecraft:stone\nlist = [{}, {},]\nobj = {a: 1,}\nc = "minecraft:diamond"'), { title: 'hello', mat: 'minecraft:stone', list: [{}, {}], obj: { a: 1 }, c: 'minecraft:diamond' })
})

test('rejects scientific underflow to zero while preserving genuine zero literals', () => {
  for (const bad of ['x = 1e-400', 'x = 1e-999', 'x = -5e-325', 'x = 0.001e-325']) {
    assert.throws(() => parse(bad), (e) => e instanceof HoconError && /underflows/.test(e.message) && e.line === 1 && e.column === 5)
  }
  assert.deepEqual(parse('a = 0\nb = -0\nc = 0.0\nd = 0e999\ne = 0.0e-999'), { a: 0, b: 0, c: 0, d: 0, e: 0 })
})
