// The "Raw" tab: the menu as text. The text is a draft of its own: what is typed in it reaches the editor when it is applied (Ctrl+S or the
// button), and what is changed in the editor is in the text the next time the tab is opened, so the two never fight over the menu.

import { h } from './shared/dom.js'
import { createCodeEditor } from './shared/highlight.js'
import { stringifySafeJson } from './shared/util.js'
import { parse } from './hocon.js'
import { write } from './hoconWriter.js'

export class RawTab {
  /** @param {import('./app.js').App} app */
  constructor(app) {
    this.app = app
    /** The text that was typed and not applied, or null when the text is what the editor has. */
    this.draft = null
    /** What the line under the buttons says, and whether it is an error. */
    this.note = null
    /** Active debounced syntax-check timer; cleared on discard/apply to prevent stale errors. */
    this._timer = 0
    /** Reused code editor instance so redraws (such as a failed Apply) keep scroll and selection. */
    this._editor = null
    this._show = null
  }

  get pending() { return this.draft !== null }

  _clearTimer() {
    if (this._timer) {
      clearTimeout(this._timer)
      this._timer = 0
    }
  }

  /** Forgets the draft: the menu was replaced (another menu opened, an undo). */
  discard() {
    this._clearTimer()
    const wasPending = this.pending
    this.draft = null
    this.note = null
    if (wasPending) this.app.refreshHeader?.()
  }

  /**
   * Reads the draft into the editor. Returns false when the text cannot be read (the line under the buttons says why and the draft stays).
   * A text that says what the editor already has changes nothing.
   */
  apply() {
    this._clearTimer()
    if (!this.pending) return true
    const raw = this.draft
    let menu
    try { menu = parse(raw) } catch (error) { this.note = { text: error.message, bad: true }; return false }
    if (!menu || typeof menu !== 'object' || Array.isArray(menu)) {
      this.note = { text: 'The root of a menu file must be an object.', bad: true }
      return false
    }
    const store = this.app.store
    let unchanged = false
    try { unchanged = stringifySafeJson(menu) === stringifySafeJson(store.value) } catch { unchanged = false }
    if (unchanged) {
      this.draft = null
      this.note = { text: 'Applied to the editor.', bad: false }
      this.app.scheduleDraft?.()
      this.app.refreshHeader?.()
      return true
    }
    const prev = {
      value: structuredClone(store.value),
      undoStack: store.undoStack.slice(),
      redoStack: store.redoStack.slice(),
      saved: store.saved,
      dirty: store._dirty,
      dirtyStale: store._dirtyStale,
      editRevision: store.editRevision,
    }
    this.draft = null
    try {
      store.set([], menu)
      this.note = { text: 'Applied to the editor.', bad: false }
      return true
    } catch (error) {
      store.value = prev.value
      store.undoStack = prev.undoStack
      store.redoStack = prev.redoStack
      store.saved = prev.saved
      store._dirty = prev.dirty
      store._dirtyStale = prev.dirtyStale
      store.editRevision = prev.editRevision
      this.draft = raw
      this.note = { text: `Could not apply menu: ${error?.message ?? error}`, bad: true }
      return false
    }
  }

  view() {
    const { app } = this
    let text = this.draft
    if (text === null) {
      try {
        text = write(app.store.value)
        if (this._serializeErr) { this.note = null; this._serializeErr = false }
      } catch (error) {
        text = ''
        this._serializeErr = true
        this.note = { text: `Could not format menu as HOCON: ${error?.message ?? error}`, bad: true }
      }
    }
    const message = h('span', { class: 'raw-note', role: 'status', 'aria-live': 'polite' })
    const state = h('span', { class: 'raw-state' })
    const revertBtn = h('button', {
      title: 'Put the text of the editor back',
      disabled: !this.pending,
      onclick: () => { this.discard(); app.scheduleDraft?.(); app.draw() },
    }, 'Revert the text')

    if (!this._editor) {
      this._editor = createCodeEditor({
        value: text,
        language: 'hocon',
        ariaLabel: 'The menu as text',
        className: 'raw',
        textareaClass: 'raw',
        bad: Boolean(this.note?.bad),
        onInput: (next) => {
          const wasPending = this.pending
          this.draft = next
          this.note = null
          this._show?.()
          if (wasPending !== this.pending) app.refreshHeader?.()
          app.scheduleDraft?.()
          this._clearTimer()
          this._timer = setTimeout(() => {
            this._timer = 0
            if (this.draft !== next) return
            try { parse(next) } catch (error) { this.note = { text: error.message, bad: true }; this._show?.() }
          }, 400)
        },
      })
    } else if (this._editor.getValue() !== text) {
      this._editor.setValue(text)
    }

    const editor = this._editor
    const show = () => {
      state.textContent = this.pending ? '● Not applied yet' : 'The same as the editor'
      state.className = `raw-state ${this.pending ? 'pending' : ''}`
      message.textContent = this.note?.text ?? ''
      message.className = `raw-note ${this.note?.bad ? 'bad' : 'muted'}`
      revertBtn.disabled = !this.pending
      editor.setBad(Boolean(this.note?.bad))
    }
    this._show = show
    show()

    return h('div', { class: 'raw-tab' },
      h('div', { class: 'raw-bar' },
        h('button', { class: 'primary', title: 'Read the text into the editor (Ctrl+S does this and saves)', onclick: () => app.applyRaw() }, 'Apply to the editor'),
        revertBtn,
        state,
        message),
      editor.element)
  }
}
