// Holds the menu being edited as plain JSON, with undo and redo. Every change goes through here so the views only have to
// listen and redraw.

const LIMIT = 100
const UNSAFE_KEYS = new Set(['__proto__', 'constructor', 'prototype'])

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

  markSaved() {
    this.saved = JSON.stringify(this.value)
    this._dirty = false
    this._dirtyStale = false
    this.emit()
  }

  onChange(listener) { this.listeners.add(listener); return () => this.listeners.delete(listener) }

  /** Tells the views. [quiet] is true for a change the view that made it has already shown (typing in a field). */
  emit(quiet = false) {
    this._hadQuietEdit = Boolean(quiet)
    for (const listener of this.listeners) listener(quiet)
  }

  /** Replaces the whole menu without making it an undo step (loading another menu). */
  load(value) {
    value = this.normalizer ? this.normalizer(value) : value
    this.value = value
    this.undoStack = []
    this.redoStack = []
    this.saved = JSON.stringify(value)
    this._dirty = false
    this._dirtyStale = false
    this.emit()
  }

  /** Reads the value at [path], a list of keys and indexes. */
  get(path, from = this.value) {
    return path.reduce((node, key) => (node === null || node === undefined ? undefined : node[key]), from)
  }

  /** Sets the value at [path]. The same value again is not a change (unless flushing a prior quiet edit). */
  set(path, value, quiet = false) {
    if (path.length === 0) return this.change((draft) => value, quiet)
    let unchanged = false
    this.change((draft) => {
      let parent = draft
      for (let i = 0; i < path.length - 1; i++) {
        const seg = path[i]
        if (UNSAFE_KEYS.has(String(seg))) return null
        if (parent[seg] === null || parent[seg] === undefined) {
          parent[seg] = typeof path[i + 1] === 'number' ? [] : {}
        } else if (typeof parent[seg] !== 'object') {
          return null
        }
        parent = parent[seg]
      }
      const key = path[path.length - 1]
      if (UNSAFE_KEYS.has(String(key))) return null
      if (JSON.stringify(parent[key]) === JSON.stringify(value)) {
        unchanged = true
        return null
      }
      parent[key] = value
      return draft
    }, quiet)
    if (unchanged && !quiet && this._hadQuietEdit) this.emit(false)
  }

  remove(path) {
    if (path.length === 0) return
    this.change((draft) => {
      const parent = this.get(path.slice(0, -1), draft)
      if (!parent || typeof parent !== 'object') return null
      const key = path[path.length - 1]
      if (Array.isArray(parent)) parent.splice(key, 1)
      else delete parent[key]
      return draft
    })
  }

  /** Moves the entry at [index] of the list at [path] by [delta] places. */
  move(path, index, delta) {
    this.change((draft) => {
      const list = this.get(path, draft)
      if (!Array.isArray(list)) return null
      const to = index + delta
      if (to < 0 || to >= list.length) return null
      list.splice(to, 0, list.splice(index, 1)[0])
      return draft
    })
  }

  /** Renames the key [from] of the object at [path], keeping the order of the keys. */
  rename(path, from, to) {
    this.change((draft) => {
      const object = this.get(path, draft)
      if (!object || typeof object !== 'object' || Array.isArray(object)) return null
      if (from === to || to in object || UNSAFE_KEYS.has(String(to))) return null
      const entries = Object.entries(object).map(([k, v]) => [k === from ? to : k, v])
      for (const k of Object.keys(object)) delete object[k]
      for (const [k, v] of entries) object[k] = v
      return draft
    })
  }

  /** Runs [edit] on a copy; it returns the new value, or null for no change. */
  change(edit, quiet = false) {
    const draft = structuredClone(this.value)
    const result = edit(draft)
    if (result === null || result === undefined) return
    this.undoStack.push(this.value)
    if (this.undoStack.length > LIMIT) this.undoStack.shift()
    this.redoStack = []
    this.value = this.normalizer ? this.normalizer(result) : result
    this._dirtyStale = true
    this.emit(quiet)
  }

  undo() {
    if (this.undoStack.length === 0) return
    this.redoStack.push(this.value)
    this.value = this.undoStack.pop()
    this._dirtyStale = true
    this.emit()
  }

  redo() {
    if (this.redoStack.length === 0) return
    this.undoStack.push(this.value)
    this.value = this.redoStack.pop()
    this._dirtyStale = true
    this.emit()
  }
}
