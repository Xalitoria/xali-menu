// Local draft persistence and validation for XaliMenu (menu document and optional unapplied raw HOCON).

import { splitId } from './menuIds.js'
import { clearMatchingStorageDraft, dismissStorageDraft, draftStorageKey, endpointFingerprint, isPlainObject, isSafeKey, readLatestStorageDraft, writeStorageDraft } from './shared/util.js'

export const MENU_NAME = /^[A-Za-z0-9_-]{1,64}$/
const NAMESPACE_SEGMENT = /^[A-Za-z0-9_-][A-Za-z0-9_.-]{0,63}$/
export const DRAFT_KEY = 'xm-editor-draft'

/** Returns a stable non-secret fingerprint identifying the connected backend (including normalized path), or `'local'`. */
export function sourceFingerprint(server) {
  if (!server) return 'local'
  const endpoint = endpointFingerprint(server.url)
  if (Object.hasOwn(server, 'credsPromise') || Object.hasOwn(server, 'session')) {
    return `relay:${endpoint}:${server.session ?? 'pending'}`
  }
  return `direct:${endpoint}`
}

/** Returns the per-writer (or immutable revision-scoped when [rev] is provided) `localStorage` key for [writer]. */
export function draftKeyFor(writer, rev = undefined) {
  return draftStorageKey(DRAFT_KEY, writer, rev)
}

/** Returns true when [name] is a valid, non-reserved root menu name (no namespace colon). */
export function isValidMenuName(name) {
  return typeof name === 'string' && MENU_NAME.test(name) && isSafeKey(name)
}

/** Returns true when [id] is a valid root menu name (`MENU_NAME`) or namespaced menu ID (`ns:name`). */
export function isValidMenuId(id) {
  if (typeof id !== 'string' || id.length === 0 || id.length > 256 || id.startsWith(':')) return false
  const { namespace, name } = splitId(id)
  if (!isValidMenuName(name)) return false
  if (namespace === '') return true
  const segments = namespace.split('/')
  return segments.every((seg) => NAMESPACE_SEGMENT.test(seg) && isSafeKey(seg))
}

/** Reads and validates the newest persisted menu draft from `localStorage`, returning `null` if absent or invalid. */
export function readDraft() {
  return readLatestStorageDraft(DRAFT_KEY, (parsed) => {
    if (!isPlainObject(parsed) || !isValidMenuId(parsed.name) || !isPlainObject(parsed.menu)) return null
    const hasRaw = typeof parsed.rawDraft === 'string'
    const hasMenu = Object.keys(parsed.menu).length > 0
    if (!hasMenu && !hasRaw) return null
    const out = { ...parsed }
    if (!hasRaw) delete out.rawDraft
    return out
  })
}

/** Persists the current menu (and optional unapplied raw text) under a per-writer `(writer, rev)` slot. Returns true if written. */
export function writeDraft(name, menu, writer, rev, rawDraft = null, expected = null, source = null) {
  const hasRaw = typeof rawDraft === 'string'
  const hasMenu = isPlainObject(menu) && Object.keys(menu).length > 0
  if (!isPlainObject(menu) || (!hasMenu && !hasRaw) || !isValidMenuId(name)) return false
  const payload = { name, menu, writer, rev, at: Date.now() }
  if (typeof source === 'string' && source) payload.source = source
  if (hasRaw) payload.rawDraft = rawDraft
  return Boolean(writeStorageDraft(DRAFT_KEY, payload, expected))
}

/** Removes the stored draft matching [expected] when owned by [ownerWriter], or records a revision-specific dismissal otherwise. */
export function clearDraftMatching(expected, ownerWriter = null) {
  clearMatchingStorageDraft(DRAFT_KEY, expected, ownerWriter)
}

/**
 * Dismisses a recovered draft: removes an immutable revision-scoped slot directly (`${DRAFT_KEY}:${writer}:${rev}`),
 * or writes an independent tombstone key for a legacy mutable slot without deleting another writer's payload slot.
 */
export function dismissDraft(expected) {
  dismissStorageDraft(DRAFT_KEY, expected)
}
