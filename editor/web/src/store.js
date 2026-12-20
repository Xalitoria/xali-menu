// Holds the menu being edited as plain JSON, with undo and redo. Every change goes through here so the views only have to
// listen and redraw.

import { isPlainObject, UNSAFE_KEYS } from './shared/util.js'

const LIMIT = 100
const COALESCE_MS = 1000
const CANONICAL_INDEX = /^(?:0|[1-9]\d*)$/

function arrayIndex(key, maxExclusive) {
  const idx = typeof key === 'number' ? key : (typeof key === 'string' && CANONICAL_INDEX.test(key) ? Number(key) : -1)
  return Number.isInteger(idx) && idx >= 0 && idx < maxExclusive ? (idx === 0 ? 0 : idx) : -1
}

export class Store {
  constructor(value = {}) {
    this.value = value
    this.undoStack = []
    this.redoStack = []
    this.listeners = new Set()
    /** Writes a menu that comes in with its easy forms the one way: set by the page, which has the schema. */
    this.normalizer = null
    this.saved = JSON.stringify(value)
    this._dirty = false
    this._dirtyStale = false
    this._hadQuietEdit = false
    this._lastQuietPath = null
    this._lastQuietAt = 0
    this.docGeneration = 0
    this.editRevision = 0
  }

  get dirty() {
    if (this._dirtyStale) {
      this._dirty = this.saved === null || JSON.stringify(this.value) !== this.saved
      this._dirtyStale = false
    }
    return this._dirty
  }

  set dirty(flag) {
    this._dirty = Boolean(flag)
    this._dirtyStale = false
    this.saved = this._dirty ? null : JSON.stringify(this.value)
  }

  markSaved(expectedSnapshot = null) {
    this.saved = expectedSnapshot !== null && expectedSnapshot !== undefined
      ? expectedSnapshot
      : JSON.stringify(this.value)
    this._dirty = this.saved === null || JSON.stringify(this.value) !== this.saved
    this._dirtyStale = false
    this._lastQuietPath = null
    this.emit(false, { saved: true })
  }

  onChange(listener) { this.listeners.add(listener); return () => this.listeners.delete(listener) }

  /** Tells the views. [quiet] is true for a change the view that made it has already shown (typing in a field). */
  emit(quiet = false, meta = null) {
    this._hadQuietEdit = Boolean(quiet)
    for (const listener of this.listeners) listener(quiet, meta)
  }

  /** Replaces the whole menu without making it an undo step (loading another menu). */
  load(value, { dirty = false } = {}) {
    if (!isPlainObject(value)) throw new Error('Menu document must be an object.')
    value = this.normalizer ? this.normalizer(value) : value
    this.value = value
    this.undoStack = []
    this.redoStack = []
    this._dirty = Boolean(dirty)
    this.saved = this._dirty ? null : JSON.stringify(value)
    this._dirtyStale = false
    this._lastQuietPath = null
    this.docGeneration++
    this.editRevision++
    this.emit(false, { loaded: true })
  }

  /** Reads the value at [path], a list of own keys and in-bounds array indexes. */
  get(path, from = this.value) {
    return path.reduce((node, key) => {
      if (node === null || node === undefined || typeof node !== 'object') return undefined
      if (Array.isArray(node)) {
        const idx = arrayIndex(key, node.length)
        return idx === -1 ? undefined : node[idx]
      }
      return Object.hasOwn(node, key) ? node[key] : undefined
    }, from)
  }

  /** Sets the value at [path]. The same value again is not a change (unless flushing a prior quiet edit). */
  set(path, value, quiet = false) {
    const pathKey = path.map(String).join('\u0000')
    if (path.length === 0) {
      if (!isPlainObject(value)) throw new Error('Menu document must be an object.')
      return this.change((draft) => value, quiet, pathKey)
    }
    let unchanged = false
    this.change((draft) => {
      let parent = draft
      for (let i = 0; i < path.length - 1; i++) {
        const seg = path[i]
        if (UNSAFE_KEYS.has(String(seg))) return null
        if (Array.isArray(parent)) {
          const idx = arrayIndex(seg, parent.length + 1)
          if (idx === -1) return null
          if (idx === parent.length || parent[idx] === null || parent[idx] === undefined) {
            parent[idx] = typeof path[i + 1] === 'number' ? [] : {}
          } else if (typeof parent[idx] !== 'object') {
            return null
          }
          parent = parent[idx]
        } else {
          const cur = Object.hasOwn(parent, seg) ? parent[seg] : undefined
          if (cur === null || cur === undefined) {
            parent[seg] = typeof path[i + 1] === 'number' ? [] : {}
          } else if (typeof cur !== 'object') {
            return null
          }
          parent = parent[seg]
        }
      }
      const key = path[path.length - 1]
      if (UNSAFE_KEYS.has(String(key))) return null
      if (Array.isArray(parent)) {
        const idx = arrayIndex(key, parent.length + 1)
        if (idx === -1) return null
        const prev = idx < parent.length ? parent[idx] : undefined
        if (JSON.stringify(prev) === JSON.stringify(value)) {
          unchanged = true
          return null
        }
        parent[idx] = value
        return draft
      }
      const prev = Object.hasOwn(parent, key) ? parent[key] : undefined
      if (JSON.stringify(prev) === JSON.stringify(value)) {
        unchanged = true
        return null
      }
      parent[key] = value
      return draft
    }, quiet, pathKey)
    if (unchanged && !quiet && this._hadQuietEdit) {
      this._lastQuietPath = null
      this.emit(false)
    }
  }

  remove(path, quiet = false) {
    if (path.length === 0) return
    const pathKey = path.map(String).join('\u0000')
    let unchanged = false
    this.change((draft) => {
      const parent = this.get(path.slice(0, -1), draft)
      if (!parent || typeof parent !== 'object') return null
      const key = path[path.length - 1]
      if (Array.isArray(parent)) {
        const idx = arrayIndex(key, parent.length)
        if (idx === -1) { unchanged = true; return null }
        parent.splice(idx, 1)
      } else {
        if (!Object.hasOwn(parent, key)) { unchanged = true; return null }
        delete parent[key]
      }
      return draft
    }, quiet, pathKey)
    if (unchanged && !quiet && this._hadQuietEdit) {
      this._lastQuietPath = null
      this.emit(false)
    }
  }

  /** Moves the entry at [index] of the list at [path] by [delta] places. */
  move(path, index, delta) {
    this.change((draft) => {
      const list = this.get(path, draft)
      if (!Array.isArray(list)) return null
      const to = index + delta
      if (!Number.isInteger(index) || index < 0 || index >= list.length || !Number.isInteger(to) || to < 0 || to >= list.length || to === index) return null
      list.splice(to, 0, list.splice(index, 1)[0])
      return draft
    })
  }

  /** Renames the key [from] of the object at [path], keeping the order of the keys. */
  rename(path, from, to) {
    this.change((draft) => {
      const object = this.get(path, draft)
      if (!isPlainObject(object)) return null
      if (from === to || !Object.hasOwn(object, from) || Object.hasOwn(object, to) || UNSAFE_KEYS.has(String(to))) return null
      const entries = Object.entries(object).map(([k, v]) => [k === from ? to : k, v])
      for (const k of Object.keys(object)) delete object[k]
      for (const [k, v] of entries) {
        Object.defineProperty(object, k, { value: v, enumerable: true, writable: true, configurable: true })
      }
      return draft
    })
  }

  /**
   * Runs [edit] on a copy; it returns the new value, or null for no change.
   * Consecutive `quiet` edits on the same [pathKey] within `COALESCE_MS` merge into one undo entry
   * so typing or dragging a color picker does not flood and evict earlier undo history.
   */
  change(edit, quiet = false, pathKey = null) {
    const draft = structuredClone(this.value)
    const result = edit(draft)
    if (result === null || result === undefined) return
    const now = Date.now()
    const coalesce = Boolean(
      quiet && pathKey !== null && this.undoStack.length > 0 &&
      this._lastQuietPath === pathKey && (now - this._lastQuietAt) <= COALESCE_MS,
    )
    if (!coalesce) {
      this.undoStack.push(this.value)
      if (this.undoStack.length > LIMIT) this.undoStack.shift()
    }
    this._lastQuietPath = quiet && pathKey !== null ? pathKey : null
    this._lastQuietAt = now
    this.redoStack = []
    this.value = this.normalizer ? this.normalizer(result) : result
    this.editRevision++
    this._dirtyStale = true
    this.emit(quiet)
  }

  undo() {
    if (this.undoStack.length === 0) return
    this._lastQuietPath = null
    this.redoStack.push(this.value)
    this.value = this.undoStack.pop()
    this.editRevision++
    this._dirtyStale = true
    this.emit()
  }

  redo() {
    if (this.redoStack.length === 0) return
    this._lastQuietPath = null
    this.undoStack.push(this.value)
    this.value = this.redoStack.pop()
    this.editRevision++
    this._dirtyStale = true
    this.emit()
  }
}
