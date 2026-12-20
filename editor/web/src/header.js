// Top bar, collaborator peer chips, contextual banners, and app shell layout for XaliMenu.

import { groupMenus, menuLabel } from './menuIds.js'
import { safePeerColor } from './presence.js'
import { fill, h } from './shared/dom.js'
import { t } from './shared/i18n.js'
import { openPrefsDialog } from './shared/prefsPanel.js'

const TABS = ['Editor', 'Raw', 'Pack']

/** Builds the persistent XaliMenu app shell inside `app.root`. */
export function buildShell(app) {
  app.lastMenuSelectKey = null
  app.menuSelect = h('select', { class: 'menu-select', title: 'Menu', onchange: () => app.open(app.menuSelect.value) })
  app.statusLine = h('span', { class: 'status' })
  app.peersWrap = h('div', { class: 'peers-bar', hidden: true })
  app.bannersWrap = h('div', { class: 'top-banners', hidden: true })
  app.fileMenuOpen = false
  app.buttons = {
    undo: h('button', { class: 'icon-btn', onclick: () => app.runHistory('undo'), title: 'Undo (Ctrl+Z)', 'aria-label': 'Undo' }, '↶'),
    redo: h('button', { class: 'icon-btn', onclick: () => app.runHistory('redo'), title: 'Redo (Ctrl+Y)', 'aria-label': 'Redo' }, '↷'),
    newMenu: h('button', { class: 'small', onclick: () => app.createMenu(), title: 'Create a new menu to edit and save to the server' }, '+ New'),
    loadLink: h('button', { onclick: () => { app.fileMenuOpen = false; app.promptLink() }, title: 'Paste a shared menu link (#data=...) or a /xmenu edit / /xmenu share server link' }, 'Load link'),
    saveOther: h('button', { onclick: () => { app.fileMenuOpen = false; app.saveToAnotherServer() }, title: 'Switch to another server using its /xmenu edit or /xmenu share link while keeping your current menu' }, 'Save to another server…'),
    share: h('button', { onclick: () => { app.fileMenuOpen = false; app.copyShareLink() }, title: 'Copy a shareable link carrying this menu so another admin can open and save it' }, 'Share link'),
    open: h('button', { onclick: () => { app.fileMenuOpen = false; app.pickFile() } }, 'Open file'),
    download: h('button', { onclick: () => { app.fileMenuOpen = false; app.download() } }, 'Download .conf'),
    save: h('button', { class: 'primary', onclick: () => app.save() }, 'Save to server'),
    prefs: h('button', {
      class: 'icon-btn prefs-trigger',
      title: t('prefs.buttonTitle'),
      'aria-label': t('prefs.button'),
      onclick: () => openPrefsDialog(app.prefs, { onNotice: (msg) => app.setStatus(msg) }),
    }, '⚙'),
  }
  app.fileMenuBtn = h('button', { class: 'menu-drop-btn', title: 'File & link actions', onclick: () => { app.fileMenuOpen = !app.fileMenuOpen; refreshHeader(app) } }, 'File ▾')
  app.fileMenuPop = h('div', { class: 'menu-drop', hidden: true },
    app.buttons.loadLink, app.buttons.saveOther, app.buttons.share, app.buttons.open, app.buttons.download)
  app.tabs = h('nav', { class: 'tabs', role: 'tablist', 'aria-label': 'Editor sections' },
    TABS.map((tab) => h('button', { role: 'tab', 'data-tab': tab, 'aria-selected': String(tab === app.tab), onclick: () => app.goTo(tab) }, tab)))
  app.problemsButton = h('button', { class: 'problems-button', onclick: () => { app.showProblems = !app.showProblems; app.drawProblems() } })
  app.problemsPanel = h('div', { class: 'problems-pop', hidden: true })
  app.tabs.append(h('span', { class: 'spacer' }), h('div', { class: 'problems-wrap' }, app.problemsButton, app.problemsPanel))
  app.view = h('section', { class: 'view' })
  fill(app.root,
    h('header', { class: 'app-header' },
      h('div', { class: 'header-left' },
        h('span', { class: 'brand' }, 'XaliMenu'),
        app.menuSelect,
        app.buttons.newMenu),
      app.statusLine,
      app.peersWrap,
      h('div', { class: 'header-actions' },
        h('div', { class: 'btn-group' }, app.buttons.undo, app.buttons.redo),
        h('div', { class: 'menu-drop-wrap' }, app.fileMenuBtn, app.fileMenuPop),
        app.buttons.save,
        app.buttons.prefs)),
    app.bannersWrap,
    app.tabs,
    h('main', null, app.view))
  refreshHeader(app)
}

/** Updates header dropdown, buttons, status indicator, peers, and contextual banners for [app]. */
export function refreshHeader(app) {
  const unsaved = Boolean(app.server && app.name && Object.keys(app.store.value).length > 0 && !app.menuNames.includes(app.name))
  const names = unsaved ? [...app.menuNames, app.name] : app.menuNames
  const selectKey = `${app.name}|${unsaved}|${names.join('\0')}`
  if (selectKey !== app.lastMenuSelectKey) {
    app.lastMenuSelectKey = selectKey
    const grouped = groupMenus(names)
    const option = (entry) => h('option', { value: entry.id, selected: entry.id === app.name }, menuLabel(entry, unsaved && entry.id === app.name))
    fill(app.menuSelect, [
      ...grouped.root.map(option),
      ...grouped.groups.map((group) => h('optgroup', { label: group.namespace }, ...group.menus.map(option))),
    ])
  }
  app.menuSelect.hidden = names.length === 0
  app.buttons.newMenu.hidden = !app.server || app.serverInfo?.readOnly === true
  app.buttons.share.hidden = Object.keys(app.store.value).length === 0
  app.buttons.saveOther.hidden = Object.keys(app.store.value).length === 0
  app.statusLine.textContent = `${app.hasUnsaved() ? '● ' : ''}${app.status}`
  app.statusLine.className = `status ${app.statusBad ? 'bad' : ''}`
  app.buttons.save.hidden = !app.server || app.serverInfo?.readOnly === true
  const needsApproval = app.serverInfo?.shared || app.serverInfo?.ipVerified === false
  app.buttons.save.textContent = needsApproval ? 'Send for approval' : 'Save to server'
  app.buttons.undo.disabled = app.store.undoStack.length === 0
  app.buttons.redo.disabled = app.store.redoStack.length === 0
  if (app.fileMenuPop) app.fileMenuPop.hidden = !app.fileMenuOpen
  if (app.fileMenuBtn) app.fileMenuBtn.classList.toggle('active', app.fileMenuOpen)
  refreshPeers(app)
  refreshBanners(app)
}

/** Updates collaborator peer chips in the header. */
export function refreshPeers(app) {
  if (!app.peersWrap) return
  if (!app.server || app.peers.length === 0) {
    app.peersWrap.hidden = true
    return
  }
  app.peersWrap.hidden = false
  fill(app.peersWrap, app.peers.map((p) => {
    const role = p.inGame ? (p.admin ? 'in-game admin' : 'in-game') : 'anonymous'
    const where = p.menu ? ` · ${p.menu}${p.item ? `/${p.item}` : ''}` : ''
    const color = safePeerColor(p.color)
    return h('button', {
      class: `peer-chip ${p.self ? 'self' : ''} ${p.inGame ? 'ingame' : 'anon'}`,
      style: `--peer-color:${color}`,
      title: `${p.name} (${role})${where}${p.self ? ' — you' : ' — click to jump'}`,
      onclick: () => !p.self && app.jumpToPeer(p),
    },
    h('span', { class: 'peer-dot', style: `background:${color}` }),
    h('span', { class: 'peer-name' }, p.name),
    h('span', { class: 'peer-kind' }, p.self ? 'you' : (p.inGame ? 'in-game' : 'anon')))
  }))
}

/** Updates offline, IP-verification, autosave-warning, and recovered-draft banners (keeping the draft banner until restored or dismissed). */
export function refreshBanners(app) {
  if (!app.bannersWrap) return
  const items = []
  if (app.serverOffline) {
    const backupNote = app.draftSaveError
      ? ` Browser storage could not save your latest edits to '${app.name}' — download .conf or copy a #data= link before closing this tab.`
      : ` Your edits to '${app.name}' are safe in this browser.`
    items.push(h('div', { class: 'notice-banner danger' },
      h('span', null, h('b', null, app.offlineTimedOut ? 'Server timed out: ' : 'Server disconnected: '), `${app.offlineMessage}${backupNote}`),
      h('div', { class: 'notice-actions' },
        h('button', { class: 'primary small', onclick: () => app.saveToAnotherServer() }, 'Reconnect / Save to another server'),
        h('button', { class: 'small', onclick: () => app.retryConnection() }, 'Retry'),
        h('button', { class: 'small', onclick: () => app.download() }, 'Download .conf'),
        h('button', { class: 'small', onclick: () => app.copyShareLink() }, 'Copy #data= link'))))
  } else if (app.serverInfo && !app.serverInfo.readOnly && !app.serverInfo.shared && app.serverInfo.ipVerified === false) {
    items.push(h('div', { class: 'notice-banner warn' },
      h('span', null, h('b', null, 'IP check: '), app.serverInfo.ipNotice ?? 'Your browser IP does not match an online admin in-game. Saves will be held in /xmenu edits for approval.'),
      h('div', { class: 'notice-actions' },
        h('button', { class: 'small', onclick: () => app.syncPresence(true) }, 'Re-check IP'))))
  }
  if (app.draftSaveError) {
    items.push(h('div', { class: 'notice-banner warn' },
      h('span', null, h('b', null, 'Autosave paused: '), 'Browser storage could not save your latest local backup (quota full or unsupported number). Save to a server or download .conf to avoid losing edits.')))
  }
  if (app.savedDraft) {
    items.push(h('div', { class: 'notice-banner info' },
      h('span', null, h('b', null, 'Recovered local draft: '), `Unsaved edits to '${app.savedDraft.name}' were kept in this browser.`),
      h('div', { class: 'notice-actions' },
        h('button', { class: 'primary small', onclick: () => app.restoreSavedDraft() }, 'Restore draft'),
        h('button', { class: 'small', onclick: () => app.dismissSavedDraft() }, 'Dismiss'))))
  }
  app.bannersWrap.hidden = items.length === 0
  fill(app.bannersWrap, items)
}
