import test from 'node:test'
import assert from 'node:assert/strict'
import { splitId, groupMenus, menuLabel, fileNameOf } from '../src/menuIds.js'

test('an id is a namespace and a name, and the root has no namespace', () => {
  assert.deepEqual(splitId('hub'), { namespace: '', name: 'hub' })
  assert.deepEqual(splitId('shop:food'), { namespace: 'shop', name: 'food' })
  assert.deepEqual(splitId('shop/deeper:more'), { namespace: 'shop/deeper', name: 'more' })
  assert.deepEqual(splitId('XaliCrates/menus:history'), { namespace: 'XaliCrates/menus', name: 'history' })
})

test('the dropdown lists the root first, then each namespace as a group, in order', () => {
  const grouped = groupMenus(['xalicrates:history', 'b', 'shop:food', 'a', 'xalicrates:crates', 'shop/deeper:more'])
  assert.deepEqual(grouped.root.map((m) => m.id), ['a', 'b'])
  assert.deepEqual(grouped.groups.map((g) => g.namespace), ['shop', 'shop/deeper', 'xalicrates'])
  assert.deepEqual(grouped.groups[2].menus.map((m) => m.name), ['crates', 'history'])
})

test('a namespace that was wanted twice is shown as the folder it is, not hidden', () => {
  const grouped = groupMenus(['XaliCrates/menus:history', 'XaliMenu/menus/crates:mine'])
  assert.deepEqual(grouped.groups.map((g) => g.namespace), ['XaliCrates/menus', 'XaliMenu/menus/crates'])
  assert.equal(grouped.root.length, 0)
})

test('an option says the name, and when the menu has not been saved yet', () => {
  const grouped = groupMenus(['hub', 'xalicrates:crates'])
  assert.equal(menuLabel(grouped.groups[0].menus[0]), 'crates')
  assert.equal(menuLabel(grouped.root[0], true), 'hub (unsaved)')
})

test('a download is named by the menu and not by its namespace', () => {
  assert.equal(fileNameOf('hub'), 'hub.conf')
  assert.equal(fileNameOf('shop/deeper:more'), 'more.conf')
})
