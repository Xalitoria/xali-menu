import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { Schema } from '../src/schema.js'
import { check } from '../src/check.js'
import { deviceById } from '../src/bedrock.js'
import {
  isDialogMenu, effectiveDialogKind, singleTextInput, stagePresentationFor,
  dialogToBedrockForm, dialogCompatibilityNotes,
} from '../src/dialog.js'

const schema = new Schema(JSON.parse(readFileSync(new URL('../schema.json', import.meta.url))))
const java = deviceById('java')
const javaLegacy = deviceById('java-legacy')
const bedrockPc = deviceById('bedrock-pc')
const bedrockMobile = deviceById('bedrock-mobile')

const statusDialog = {
  title: '&dChange Status',
  type: 'dialog',
  dialog: {
    body: [{ type: 'text', text: '&7Enter your new status.' }],
    inputs: [{ type: 'text', id: 'status', label: '&fStatus', initial: 'meow', placeholder: 'Type here...', 'max-length': 120 }],
    confirm: { label: '&aSave', actions: [{ type: 'message', text: '{status}' }] },
    cancel: { label: '&cCancel', actions: [{ type: 'message', text: 'Cancelled' }] },
  },
}

test('stagePresentationFor maps Java 1.21.6+, Java Legacy and Bedrock automatically', () => {
  assert.equal(isDialogMenu(statusDialog), true)
  assert.equal(effectiveDialogKind(statusDialog), 'CONFIRMATION')
  assert.equal(singleTextInput(statusDialog)?.id, 'status')

  const javaPres = stagePresentationFor(statusDialog, java)
  assert.equal(javaPres.kind, 'dialog')
  assert.equal(javaPres.dialogKind, 'CONFIRMATION')

  const legacyPres = stagePresentationFor(statusDialog, javaLegacy)
  assert.equal(legacyPres.kind, 'anvil-fallback')
  assert.equal(legacyPres.field.id, 'status')

  const bedrockPres = stagePresentationFor(statusDialog, bedrockMobile)
  assert.equal(bedrockPres.kind, 'custom')
  assert.equal(bedrockPres.fromDialog, true)

  // Explicit bedrock section overrides automatic dialog mapping
  const overridden = { ...statusDialog, bedrock: { mode: 'SIMPLE', buttons: [{ text: 'Custom' }] } }
  const overPres = stagePresentationFor(overridden, bedrockMobile)
  assert.equal(overPres.kind, 'simple')
  assert.equal(overPres.fromDialog, undefined)

  // Multi-field form falls back to interactive chest on legacy Java
  const multiForm = {
    title: 'Settings',
    type: 'dialog',
    dialog: {
      inputs: [
        { type: 'text', id: 'nick', label: 'Nickname' },
        { type: 'boolean', id: 'pvp', label: 'PvP', initial: true },
        { type: 'number-range', id: 'vol', label: 'Volume', start: 0, end: 10, step: 1 },
        { type: 'single-option', id: 'mode', label: 'Mode', options: [{ id: 'a', display: 'A', initial: true }, { id: 'b', display: 'B' }] },
      ],
      confirm: { label: 'Save' },
    },
  }
  assert.equal(stagePresentationFor(multiForm, javaLegacy).kind, 'chest-fallback')
  assert.equal(stagePresentationFor(multiForm, bedrockPc).kind, 'custom')

  // Confirmation without inputs -> ModalForm on Bedrock
  const confirmOnly = {
    title: 'Confirm',
    type: 'dialog',
    dialog: { confirm: { label: 'Yes' }, cancel: { label: 'No' } },
  }
  const modalPres = stagePresentationFor(confirmOnly, bedrockMobile)
  assert.equal(modalPres.kind, 'modal')
  assert.equal(modalPres.fromDialog, true)

  // Explicit fallback-menu redirects legacy Java clients
  const redirected = { ...statusDialog, dialog: { ...statusDialog.dialog, 'fallback-menu': 'old_status' } }
  const redirPres = stagePresentationFor(redirected, javaLegacy)
  assert.equal(redirPres.kind, 'redirect')
  assert.equal(redirPres.menu, 'old_status')
})

test('dialogToBedrockForm converts all 4 dialog inputs and multi-action picker', () => {
  const formMenu = {
    title: 'Profile',
    type: 'dialog',
    dialog: {
      kind: 'MULTI_ACTION',
      body: [
        { type: 'text', text: '&7Edit profile' },
        { type: 'item', item: { material: 'diamond', name: '&bBadge' }, description: '&7Preview' },
      ],
      inputs: [
        { type: 'text', id: 'bio', label: 'Bio', placeholder: 'About you', initial: 'hi' },
        { type: 'boolean', id: 'pub', label: 'Public', initial: true },
        { type: 'number-range', id: 'lvl', label: 'Level', start: 1, end: 5, step: 1, initial: 3 },
        { type: 'single-option', id: 'color', label: 'Color', options: [{ id: 'red', display: 'Red' }, { id: 'blue', display: 'Blue', initial: true }] },
      ],
      buttons: [{ label: 'Save' }, { label: 'Reset' }],
    },
  }
  const mapped = dialogToBedrockForm(formMenu)
  assert.equal(mapped.kind, 'custom')
  assert.equal(mapped.fields.length, 7) // 2 body labels + 4 inputs + 1 multi-button Action dropdown
  assert.equal(mapped.fields[0].type, 'label')
  assert.equal(mapped.fields[2].type, 'input')
  assert.equal(mapped.fields[2].placeholder, 'About you')
  assert.equal(mapped.fields[3].type, 'toggle')
  assert.equal(mapped.fields[4].type, 'slider')
  assert.equal(mapped.fields[5].type, 'dropdown')
  assert.equal(mapped.fields[5].default, 1)
  assert.equal(mapped.fields[6].id, 'action')
})

test('dialogCompatibilityNotes flags Escape caveat, placeholder hint and fallback channel', () => {
  const javaNotes = dialogCompatibilityNotes(statusDialog, java)
  assert.ok(javaNotes.some((n) => n.level === 'warn' && n.message.includes('Escape')))
  assert.ok(javaNotes.some((n) => n.level === 'info' && n.message.includes('placeholder')))

  const legacyNotes = dialogCompatibilityNotes(statusDialog, javaLegacy)
  assert.ok(legacyNotes.some((n) => n.message.includes('Anvil')))

  const bedrockNotes = dialogCompatibilityNotes(statusDialog, bedrockMobile)
  assert.ok(bedrockNotes.some((n) => n.message.includes('CUSTOM')))
})

test('check.js validates dialog menus cleanly without false inventory errors', () => {
  assert.deepEqual(check(schema, statusDialog), [])

  const badDialog = {
    title: 'Broken',
    type: 'dialog',
    dialog: {
      kind: 'DIALOG_LIST',
      fallback: 'MENU',
      inputs: [
        { type: 'text', id: 'bad-id', label: 'Bad', match: '[oops' },
        { type: 'text', id: 'dup', label: 'One' },
        { type: 'text', id: 'dup', label: 'Two' },
        { type: 'number-range', id: 'r', label: 'R', start: 10, end: 5, step: 0 },
        { type: 'single-option', id: 's', label: 'S', options: [{ id: 'a', initial: true }, { id: 'a', initial: true }] },
      ],
    },
  }
  const problems = check(schema, badDialog)
  assert.ok(problems.some((p) => p.message.includes('fallback-menu')))
  assert.ok(problems.some((p) => p.message.includes('DIALOG_LIST')))
  assert.ok(problems.some((p) => p.message.includes('letters, digits and underscores')))
  assert.ok(problems.some((p) => p.message.includes("duplicate input id 'dup'")))
  assert.ok(problems.some((p) => p.message.includes('invalid regex')))
  assert.ok(problems.some((p) => p.message.includes('must be greater than start')))
  assert.ok(problems.some((p) => p.message.includes('at most one initial')))
  assert.ok(problems.some((p) => p.message.includes("duplicate option id 'a'")))
})
