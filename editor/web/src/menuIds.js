// The ids of menus, as the server lists them: `name` for a menu in the root of the menus folder, `namespace:name` for one in a folder of it
// (`shop:food`, `shop/deeper:more`) or kept by a plugin (`xalicrates:history`). A namespace that two places wanted is the path of its folder
// instead (`XaliCrates/menus:history`). The dropdown shows the namespace as a group and the name in it, never a file path of its own making.

/** The namespace and the name in [id]; the namespace is '' in the root. */
export function splitId(id) {
  const at = id.lastIndexOf(':')
  return at < 0 ? { namespace: '', name: id } : { namespace: id.slice(0, at), name: id.slice(at + 1) }
}

/**
 * The menus [ids] grouped for a dropdown: the ones in the root first, then one group per namespace, each in order.
 * [readOnly] are the ids of the menus a plugin keeps, which can be opened and not saved.
 */
export function groupMenus(ids, readOnly = []) {
  const kept = new Set(readOnly)
  const byName = (a, b) => a.name.localeCompare(b.name) || a.id.localeCompare(b.id)
  const entries = ids.map((id) => ({ id, ...splitId(id), readOnly: kept.has(id) }))
  const groups = new Map()
  for (const entry of entries) {
    if (entry.namespace === '') continue
    if (!groups.has(entry.namespace)) groups.set(entry.namespace, [])
    groups.get(entry.namespace).push(entry)
  }
  return {
    root: entries.filter((entry) => entry.namespace === '').sort(byName),
    groups: [...groups.entries()].sort((a, b) => a[0].localeCompare(b[0])).map(([namespace, menus]) => ({ namespace, menus: menus.sort(byName) })),
  }
}

/** What an option of the dropdown says: the name, and what is special about the menu. */
export function menuLabel(entry, unsaved = false) {
  if (unsaved) return `${entry.name} (unsaved)`
  return entry.readOnly ? `${entry.name} (kept by a plugin)` : entry.name
}

/** The file a menu is downloaded as: the name, without the namespace, which is a folder or a plugin and not part of a file's name. */
export function fileNameOf(id) {
  return `${splitId(id).name}.conf`
}
