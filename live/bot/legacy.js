// Part of the live tests of XaliMenu, see ../README.md. Needs XM_ADDON=1 at setup and ViaVersion, ViaBackwards and ViaRewind in the
// server's plugins (XM_PLUGINS="ProtocolLib ViaVersion ViaBackwards ViaRewind", once their jars are in run/folia/plugins). Clients of
// older versions click through each gesture, as mineflayer predicts it, and after each the client's own view of its inventory and cursor
// is compared with what the server holds: a difference that lasts is a ghost item. XM_VERSIONS=1.8.9,... picks the clients;
// XM_MENUS=xdupe,xp the menus (`p` draws in the player's inventory, where only the server's side is compared).
const mineflayer = require('mineflayer')
const { wait, con, dump, count, check, done } = require('./lib')
const versions = (process.env.XM_VERSIONS || '1.8.9,1.12.2,1.16.5,1.17.1,1.21.4,26.1').split(',')
const menus = (process.env.XM_MENUS || 'xdupe,xdupea,xp').split(',')

function join(version) {
  return new Promise((resolve, reject) => {
    const bot = mineflayer.createBot({ host: '127.0.0.1', port: Number(process.env.XM_PORT || 25599), username: 'Tester', version, auth: 'offline', hideErrors: true })
    const timer = setTimeout(() => reject(new Error('no spawn')), 25000)
    bot.once('spawn', () => { clearTimeout(timer); setTimeout(() => resolve(bot), 2500) })
    bot.on('kicked', r => console.log('KICKED', JSON.stringify(r)))
    bot.on('error', e => console.log('ERR', e.message.slice(0, 200)))
  })
}
/**
 * How many of an item the client believes it has: its rows in the window that is open, and its cursor. The item is told by the
 * type id the client was given for it: the names of a bot at the server's own version are those of an older one.
 */
function seen(bot, type) {
  const w = bot.currentWindow || bot.inventory
  let n = 0
  for (let i = w.inventoryStart; i < w.inventoryEnd; i++) if (w.slots[i]?.type === type) n += w.slots[i].count
  if (w.selectedItem?.type === type) n += w.selectedItem.count
  return n
}
const click = (bot, slot, button, mode) => Promise.race([bot.clickWindow(slot, button, mode).catch(() => {}), wait(1500)])

async function run(version, menu) {
  let bot = await join(version)
  con('op Tester'); con('gamemode survival Tester'); con('clear Tester'); con('kill @e[type=!player]'); await wait(700)
  con('give Tester diamond 12'); con('give Tester stick 3'); await wait(900)
  const types = { diamond: bot.inventory.slots[bot.inventory.hotbarStart]?.type, stick: bot.inventory.slots[bot.inventory.hotbarStart + 1]?.type }
  if (!types.diamond || !types.stick) throw new Error('the bot did not get the items')
  const opened = new Promise((r, j) => { bot.once('windowOpen', r); setTimeout(() => j(new Error('menu did not open')), 5000) })
  bot.chat('/' + menu); await opened; await wait(800)
  const w = () => bot.currentWindow, hot = () => w().inventoryEnd - 9, button = menu === 'xp' ? 40 : 0
  // Up to 1.16.5 mineflayer applies a click it predicts only once the server confirms it, which ViaBackwards doesn't; a vanilla
  // client applies it as it sends it. So confirm it ourselves, at once: what the server corrects arrives after.
  if (bot.supportFeature('transactionPacketExists')) {
    const write = bot._client.write.bind(bot._client)
    bot._client.write = (name, data) => {
      write(name, data)
      if (name !== 'window_click') return
      setImmediate(() => {
        // It cannot predict a double-click (mode 6): that one stays unpredicted.
        try { bot._client.emit('transaction', { windowId: data.windowId, action: data.action, accepted: true }) } catch (e) { if (data.mode !== 6) throw e }
      })
    }
  }
  let corrections = 0, cursorSent = []
  const Item = require('prismarine-item')(bot.registry)
  // mineflayer predicts the cursor but ignores what a server says about it, which a vanilla client does not: take it as vanilla does
  // (a `set_slot` for window -1, or the carried item of a `window_items`), after mineflayer's own listeners.
  const carry = item => { const open = bot.currentWindow || bot.inventory; open.selectedItem = Item.fromNotch(item) ?? null; cursorSent.push(open.selectedItem?.count ?? 0) }
  bot._client.on('packet', (data, meta) => {
    if (!/^(set_slot|window_items|set_cursor_item|set_player_inventory)$/.test(meta.name)) return
    corrections++
    if (meta.name === 'set_slot' && data.windowId === -1 && data.slot === -1) carry(data.item)
    if (meta.name === 'window_items' && data.carriedItem !== undefined) carry(data.carriedItem)
  })
  const gestures = [
    ['click on a button', () => [[button, 0, 0]]],
    ['second click on it within 100ms', () => [[button, 0, 0], [button, 0, 0]]],
    ['shift-click on a button', () => [[button, 0, 1]]],
    ['click on an own stack', () => [[hot(), 0, 0]]],
    ['shift-click on an own stack', () => [[hot() + 1, 0, 1]]],
    ['number key over a button', () => [[button, 4, 2]]],
    ['drop over an own stack', () => [[hot() + 1, 0, 4]]],
    ['double-click on an own stack', () => [[hot() + 1, 0, 0], [hot() + 1, 0, 6]]],
    ['click outside', () => [[-999, 0, 0]]],
  ]
  for (const [name, packets] of gestures) {
    // With a slot that takes an item, a plain click on an own stack is a real pickup: put it back down after.
    const pickup = menu === 'xdupea' && (name === 'click on an own stack' || name.startsWith('double'))
    corrections = 0; cursorSent = []
    for (const [slot, mouse, mode] of packets()) { await click(bot, slot, mouse, mode); await wait(60) }
    if (pickup && w()?.selectedItem) await click(bot, hot() + (name.startsWith('double') ? 1 : 0), 0, 0)
    await wait(1200)
    const d = await dump()
    const held = ['diamond', 'stick'].map(i => [i, seen(bot, types[i]), count(d, i)])
    // Under a menu that draws in the player's rows the client is shown the menu's items, not its own.
    const ghost = menu !== 'xp' && held.some(([, client, server]) => client !== server)
    const kept = count(d, 'diamond') + (menu === 'xdupea' ? count(d, 'dirt') : 0) === 12 && count(d, 'stick') === 3 && !/diamond|stick|dirt/.test(d.ground) && !d.all.includes('*')
    check(`${version} ${menu} ${name}`, kept && !ghost, `corrections ${corrections}, cursor sent [${cursorSent}]; client/server ${held.map(h => h.join(' ')).join(', ')}${kept && !ghost ? '' : '; ' + d.all}`)
  }
  bot.closeWindow(w()); await wait(1500)
  const d = await dump()
  const held = ['diamond', 'stick'].map(i => [i, seen(bot, types[i]), count(d, i)])
  check(`${version} ${menu} after closing, the client sees what the server holds`, held.every(([, c, s]) => c === s) && !d.all.includes('*'), `${held.map(h => h.join(' ')).join(', ')}; ${d.all}`)
  bot.quit(); await wait(1500)
}

async function main() {
  for (const version of versions) {
    for (const menu of menus) {
      try { await run(version, menu) } catch (e) { check(`${version} ${menu} ran`, false, e.message); await wait(3000) }
    }
  }
  done()
}
main()
setTimeout(() => { console.log('TIMEOUT'); process.exit(2) }, 560000)
