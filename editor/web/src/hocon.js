// Reads the subset of HOCON that menu files use, into plain objects, arrays, strings, numbers, booleans and null.
//
// Supported: `key = value`, `key: value`, `key { ... }`, dotted keys (`click.left.actions = [...]`), `+=` on lists,
// quoted and """multi-line""" strings, unquoted strings and numbers, lists and objects separated by commas or lines,
// and `#` and `//` comments. Objects with the same key are merged, as HOCON does.
// Not supported: substitutions (`${x}`), `include`, and value concatenation across lines. These raise an error.

import { ParseError, underflowsToZero, UNSAFE_KEYS } from './shared/util.js'

export class HoconError extends ParseError {
  constructor(message, line, column) {
    super(message, line, column)
    this.name = 'HoconError'
  }
}

const INT_LITERAL = /^-?\d+$/
const NUMBER = /^-?\d+(\.\d+)?([eE][+-]?\d+)?$/
const MAX_SAFE_BIG = BigInt(Number.MAX_SAFE_INTEGER)
const MIN_SAFE_BIG = BigInt(Number.MIN_SAFE_INTEGER)

/** @param {string} text @returns {any} */
export function parse(text) {
  return new Reader(text).root()
}

class Reader {
  constructor(text) {
    this.text = text.replace(/^﻿/, '')
    this.at = 0
  }

  fail(message) {
    const before = this.text.slice(0, this.at)
    const line = before.split('\n').length
    throw new HoconError(message, line, this.at - before.lastIndexOf('\n'))
  }

  peek(offset = 0) { return this.text[this.at + offset] }

  /** Skips horizontal spaces and comments; allows at most one comma when [commas] is true, returning `{ comma, newline }`. */
  skip(commas, newlines = commas) {
    let comma = false
    let newline = false
    for (;;) {
      const c = this.peek()
      if (c === ' ' || c === '\t' || c === '\r') this.at++
      else if (newlines && c === '\n') { this.at++; newline = true }
      else if (commas && c === ',') {
        if (comma) this.fail("unexpected ','")
        this.at++
        comma = true
      } else if (c === '#' || (c === '/' && this.peek(1) === '/')) {
        while (this.at < this.text.length && this.peek() !== '\n') this.at++
      } else return { comma, newline }
    }
  }

  root() {
    this.skip(false, true)
    let result
    if (this.peek() === '{') {
      result = this.object()
      this.skip(false, true)
    } else {
      result = this.members(null)
    }
    if (this.at < this.text.length) this.fail(`unexpected '${this.peek()}'`)
    return result
  }

  /** The members of an object up to [close] (null for the end of the text). */
  members(close) {
    const result = {}
    let needSep = false
    for (;;) {
      const skipped = this.skip(needSep, true)
      const c = this.peek()
      if (c === undefined) { if (close) this.fail("missing '}'"); return result }
      if (c === close) return result
      if (needSep && !skipped.comma && !skipped.newline) this.fail(`expected ',' or newline before '${c}'`)
      const path = this.path()
      this.skip(false)
      let append = false
      const sep = this.peek()
      if (sep === '+' && this.peek(1) === '=') { append = true; this.at += 2 }
      else if (sep === '=' || sep === ':') this.at++
      else if (sep !== '{') this.fail(`expected '=' or '{' after '${path.join('.')}'`)
      const afterSep = this.skip(false, true)
      const value = this.value(afterSep.newline)
      assign(result, path, value, append, (m) => this.fail(m))
      needSep = true
    }
  }

  /** A key: unquoted and quoted parts joined by dots. */
  path() {
    const parts = []
    let current = ''
    let quoted = false
    for (;;) {
      const c = this.peek()
      if (c === '"') { current += this.string(); quoted = true }
      else if (c === '.') { parts.push(current); current = ''; quoted = false; this.at++ }
      else if (c === undefined || /[\s=:{}\[\],+#]/.test(c) || (c === '/' && this.peek(1) === '/')) break
      else { current += c; this.at++ }
    }
    if (current === '' && !quoted && parts.length === 0) this.fail('expected a key')
    parts.push(current)
    return parts
  }

  value(afterNewline = false) {
    const c = this.peek()
    if (c === '{') return this.object()
    if (c === '[') return this.list()
    if (c === '"') {
      if (this.text.startsWith('"""', this.at)) return this.multiline()
      return this.string()
    }
    if (c === '$') this.fail('substitutions (${...}) are not supported')
    if (c === undefined || c === '\n' || c === ',' || c === '}' || c === ']') this.fail('expected a value')
    const start = this.at
    let end = this.at
    while (end < this.text.length) {
      const d = this.text[end]
      if (d === '\n' || d === ',' || d === '}' || d === ']' || d === '#' || (d === '/' && this.text[end + 1] === '/')) break
      if (d === '$') { this.at = end; this.fail('substitutions (${...}) are not supported') }
      if (d === '=' || d === '{' || d === '[' || d === '"' || (d === ':' && (afterNewline || end + 1 === this.text.length || /\s/.test(this.text[end + 1])))) {
        this.at = end
        this.fail(afterNewline && d === ':'
          ? "unexpected ':' in unquoted value after newline; quote it as a string or write it on the same line"
          : `unexpected '${d}' in unquoted value; quote it as a string`)
      }
      end++
    }
    const word = this.text.slice(start, end).trim()
    this.at = end
    if (word === 'true') return true
    if (word === 'false') return false
    if (word === 'null') return null
    if (NUMBER.test(word)) {
      if (INT_LITERAL.test(word)) {
        const big = BigInt(word)
        if (big > MAX_SAFE_BIG || big < MIN_SAFE_BIG) {
          this.at = start
          this.fail(`integer '${word}' exceeds safe precision (±2^53 - 1); quote it as a string`)
        }
        return Number(big)
      }
      const n = Number(word)
      if (!Number.isFinite(n)) {
        this.at = start
        this.fail(`non-finite number '${word}'`)
      }
      if (underflowsToZero(word, n)) {
        this.at = start
        this.fail(`number '${word}' underflows to zero; quote it as a string`)
      }
      if (Number.isInteger(n) && !Number.isSafeInteger(n)) {
        this.at = start
        this.fail(`number '${word}' exceeds safe integer precision (±2^53 - 1); quote it as a string`)
      }
      return n
    }
    return word
  }

  object() {
    this.at++ // {
    const result = this.members('}')
    this.at++ // }
    return result
  }

  list() {
    this.at++ // [
    const items = []
    let needSep = false
    for (;;) {
      const skipped = this.skip(needSep, true)
      const c = this.peek()
      if (c === undefined) this.fail("missing ']'")
      if (c === ']') { this.at++; return items }
      if (needSep && !skipped.comma && !skipped.newline) this.fail(`expected ',' or newline before '${c}'`)
      items.push(this.value())
      needSep = true
    }
  }

  string() {
    this.at++ // opening quote
    let out = ''
    for (;;) {
      const c = this.peek()
      if (c === undefined || c === '\n') this.fail('unclosed string')
      this.at++
      if (c === '"') return out
      if (c !== '\\') { out += c; continue }
      const e = this.peek()
      this.at++
      switch (e) {
        case 'n': out += '\n'; break
        case 't': out += '\t'; break
        case 'r': out += '\r'; break
        case 'b': out += '\b'; break
        case 'f': out += '\f'; break
        case 'u': {
          const hex = this.text.slice(this.at, this.at + 4)
          if (!/^[0-9a-fA-F]{4}$/.test(hex)) this.fail('bad \\u escape')
          out += String.fromCharCode(parseInt(hex, 16))
          this.at += 4
          break
        }
        case '"': case '\\': case '/': out += e; break
        default: this.fail(`unknown escape '\\${e}'`)
      }
    }
  }

  multiline() {
    this.at += 3
    const end = this.text.indexOf('"""', this.at)
    if (end < 0) this.fail('unclosed """ string')
    let stop = end
    while (this.text[stop + 3] === '"') stop++ // a run of quotes at the end belongs to the string
    const value = this.text.slice(this.at, stop)
    this.at = stop + 3
    return value
  }
}

function isUnsafeKey(key) {
  return UNSAFE_KEYS.has(key)
}

/** Sets [path] in [target] to [value], merging objects that meet, and appending to a list for `+=`. */
function assign(target, path, value, append, fail) {
  let node = target
  for (let i = 0; i < path.length - 1; i++) {
    const key = path[i]
    if (isUnsafeKey(key)) fail(`unsafe key '${key}'`)
    if (!Object.hasOwn(node, key) || typeof node[key] !== 'object' || node[key] === null || Array.isArray(node[key])) node[key] = {}
    node = node[key]
  }
  const last = path[path.length - 1]
  if (isUnsafeKey(last)) fail(`unsafe key '${last}'`)
  if (append) {
    if (!Object.hasOwn(node, last)) node[last] = []
    if (!Array.isArray(node[last])) fail(`'${path.join('.')}' is not a list, so += cannot add to it`)
    node[last].push(value)
  } else if (Object.hasOwn(node, last) && isObject(node[last]) && isObject(value)) {
    merge(node[last], value)
  } else {
    node[last] = value
  }
}

function isObject(value) { return typeof value === 'object' && value !== null && !Array.isArray(value) }

function merge(into, from) {
  for (const key of Object.keys(from)) {
    if (UNSAFE_KEYS.has(key)) continue
    if (Object.hasOwn(into, key) && isObject(into[key]) && isObject(from[key])) merge(into[key], from[key])
    else into[key] = from[key]
  }
}
