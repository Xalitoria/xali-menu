// Part of the live tests of XaliMenu, see ../README.md. Needs XM_ADDON=1 at setup. What a modified client can do that the vanilla one
// does not (see DUPLICATION.md, "Modified clients"): clicks held back and sent at once, a click packet right before leaving, a window
// kept open and clicked again, hand-made packets for windows with buttons of their own. And what the server does when an action in a
// slot that takes an item fails. XM_ONLY=<part,...> runs some of them.
const fs = require('fs')
const { wait, con, dump, count, join, reset, open, raw, check, done, logText } = require('./lib')
const HOT = 54 // the first hotbar slot in a window of three rows

const parts = {
  async burst(bot) {
    await reset(bot); await open(bot, 'xdupe')
    for (let i = 0; i < 300; i++) raw(bot, 1, i % 2, i % 3 === 0 ? 1 : 0)
    await wait(1500)
    const d = await dump()
    check('300 clicks sent at once give one reward', count(d, 'diamond') === 1, `diamonds ${count(d, 'diamond')}`)
  },
  async leave(bot) {
    await reset(bot); await open(bot, 'xdupe')
    for (let i = 0; i < 100; i++) raw(bot, 1)
    bot.quit(); await wait(6000)
    const again = await join()
    const d = await dump()
    check('100 clicks and leaving give at most one reward', count(d, 'diamond') <= 1 && d.ground === '', d.all)
    return again
  },
  async stale(bot) {
    await reset(bot); await open(bot, 'xdupe')
    for (let i = 0; i < 4; i++) { raw(bot, 8); await wait(500) }
    const d = await dump()
    check('a button its view gate has hidden since gives nothing more', count(d, 'gold_ingot') === 1, `gold ${count(d, 'gold_ingot')}, ran ${bot.ran('once')}`)
  },
  // An element of a paged menu whose template has a `view` gate: it runs while the gate holds, and not once it no longer does,
  // though the menu has not been drawn again.
  async paged(bot) {
    await reset(bot); await open(bot, 'xdupepages')
    raw(bot, 0); await wait(500)
    check('an element of a paged menu runs its click', bot.ran('element') === 1, `ran ${bot.ran('element')}`)
    con('gamemode adventure Tester'); await wait(700)
    raw(bot, 0); await wait(500)
    check('and no longer once its view gate fails', bot.ran('element') === 1, `ran ${bot.ran('element')}`)
    await reset(bot)
  },
  async keptOpen(bot) {
    await reset(bot); const window = await open(bot, 'xdupe')
    // The client forgets its window without telling the server ("close without packet"), and clicks it again much later.
    bot.currentWindow = null; await wait(3000)
    raw(bot, 0, 0, 0, window.id); await wait(500)
    console.log(`INFO a window the client dropped silently is still clickable after 3s: ${bot.ran('any') === 1}`)
    raw(bot, 0, 0, 0, window.id); bot._client.write('close_window', { windowId: window.id }); await wait(400); raw(bot, 0, 0, 0, window.id); await wait(400)
    check('after the close packet the old window is dead', bot.ran('any') <= 2, `ran ${bot.ran('any')}`)
  },
  async reload(bot) {
    const file = require('./lib').SERVER + '/plugins/XaliMenu/menus/dupe.conf', original = fs.readFileSync(file, 'utf8')
    try {
      await reset(bot); const window = await open(bot, 'xdupe')
      // The admin takes the reward off the button and reloads, while a client still has the window (it need never close it).
      fs.writeFileSync(file, original.replace('{ type = give-item, item = { material = diamond } }, ', '')); con('xmenu reload dupe'); await wait(1500)
      raw(bot, 1, 0, 0, window.id); await wait(600)
      const d = await dump()
      check('a window opened before a reload cannot run what the reload removed', count(d, 'diamond') === 0, d.all)
    } finally { fs.writeFileSync(file, original); con('xmenu reload dupe'); await wait(800) }
  },
  async broken(bot) {
    await reset(bot); con('give Tester stone 4'); await wait(500); await open(bot, 'xdupea')
    for (let i = 0; i < 3; i++) { raw(bot, HOT, 0, 1); await wait(500) }
    const d = await dump()
    check('shift-click: a failing action does not leave the reward given and the item returned', count(d, 'stone') + count(d, 'emerald') <= 4, d.inv)
    await reset(bot); con('give Tester stone 4'); await wait(500); await open(bot, 'xdupea')
    raw(bot, HOT); await wait(300)
    for (let i = 0; i < 3; i++) { raw(bot, 6); await wait(500) }
    raw(bot, HOT); await wait(500)
    const e = await dump()
    check('cursor: a failing action does not leave the reward given and the item returned', count(e, 'stone') + count(e, 'emerald') <= 4, e.all)
  },
  async depositAbort(bot) {
    // Full inventory + overflow=ABORT after give-item must not refund the offered gold_ingot while keeping the emerald.
    await reset(bot); con('give Tester gold_ingot 1'); await wait(300); con(`give Tester dirt ${35 * 64}`); await wait(800)
    await open(bot, 'xdupea'); raw(bot, HOT); await wait(300); raw(bot, 8); await wait(600); bot.closeWindow(bot.currentWindow); await wait(600)
    let d = await dump()
    check('deposit: overflow=ABORT after give-item does not dupe', !(count(d, 'gold_ingot') >= 1 && count(d, 'emerald') >= 1), `gold=${count(d, 'gold_ingot')} emerald=${count(d, 'emerald')} ground=[${d.ground}]`)
    // give-item followed by stop must keep the offered iron_ingot.
    await reset(bot); con('give Tester iron_ingot 1'); await wait(500); await open(bot, 'xdupea')
    raw(bot, HOT); await wait(300); raw(bot, 10); await wait(600); bot.closeWindow(bot.currentWindow); await wait(600)
    d = await dump()
    check('deposit: stop after give-item does not dupe', !(count(d, 'iron_ingot') >= 1 && count(d, 'emerald') >= 1), d.all)
    // delay(give-item) before an abort must keep the offered coal.
    await reset(bot); con('give Tester coal 1'); await wait(500); await open(bot, 'xdupea')
    raw(bot, HOT); await wait(300); raw(bot, 12); await wait(800); bot.closeWindow(bot.currentWindow); await wait(600)
    d = await dump()
    check('deposit: delay(give-item) before abort does not dupe', !(count(d, 'coal') >= 1 && count(d, 'emerald') >= 1), d.all)
    // Legitimate abort before any reward (message -> take-item stick) must still refund the offered copper_ingot.
    await reset(bot); con('give Tester copper_ingot 1'); await wait(500); await open(bot, 'xdupea')
    raw(bot, HOT); await wait(300); raw(bot, 14); await wait(600); bot.closeWindow(bot.currentWindow); await wait(600)
    d = await dump()
    check('deposit: legitimate abort before any reward refunds the item', count(d, 'copper_ingot') === 1 && count(d, 'emerald') === 0, d.all)
  },
  async offhandClear(bot) {
    await reset(bot); con('give Tester diamond 1'); await wait(500)
    bot._client.write('held_item_slot', { slotId: 0 })
    bot._client.write('block_dig', { status: 6, location: { x: 0, y: 0, z: 0 }, face: 0, sequence: 0 }) // move to offhand
    await wait(500); await open(bot, 'xdupe')
    for (let i = 0; i < 3; i++) { raw(bot, 14); await wait(400) }
    bot.closeWindow(bot.currentWindow); await wait(500)
    const d = await dump()
    check('offhand diamond cannot dupe through item-condition + clear-items', count(d, 'diamond') === 0 && count(d, 'emerald') === 1, d.all)
  },
  async chanceSibling(bot) {
    await reset(bot); await open(bot, 'xdupe')
    for (let i = 0; i < 3; i++) { raw(bot, 12); await wait(400) }
    const d = await dump()
    check('a chance sibling in the same slot does not disable view recheck', count(d, 'gold_ingot') === 1, `gold ${count(d, 'gold_ingot')}, ran ${bot.ran('once_chance')}`)
  },
  async inputPrompt(bot) {
    // Creative client placing a marked xalimenu:anvil_input paper while the anvil is open must be blocked.
    await reset(bot, 'creative'); await open(bot, 'xdupe')
    const openedAnvil = new Promise((r, j) => { bot.once('windowOpen', r); setTimeout(() => j(new Error('anvil did not open')), 5000) })
    raw(bot, 16)
    const aw = await openedAnvil; await wait(400)
    bot._client.write('set_creative_slot', { slot: 36, item: {
      itemCount: 1, itemId: aw.slots[0].type, addedComponentCount: 1, removedComponentCount: 0,
      components: [{ type: 'custom_data', data: markNbt('xalimenu:anvil_input') }], removeComponents: [] } })
    await wait(500)
    const dOpen = await dump()
    bot.closeWindow(aw); await wait(500)
    check('creative client cannot put a marked anvil paper into its inventory while open', count(dOpen, 'paper') === 0, dOpen.all)
    // Reload removing a reward while a chat input prompt is waiting must stop the old prompt from giving it.
    const file = require('./lib').SERVER + '/plugins/XaliMenu/menus/dupe.conf', original = fs.readFileSync(file, 'utf8')
    try {
      await reset(bot, 'survival'); await open(bot, 'xdupe')
      raw(bot, 17); await wait(500)
      fs.writeFileSync(file, original.replace('{ type = give-item, item = { material = emerald } }, { type = message, text = "RAN:ask_chat" }', '{ type = message, text = "REMOVED" }'))
      con('xmenu reload dupe'); await wait(1200)
      bot.chat('reply'); await wait(600)
      const dRel = await dump()
      check('an input prompt opened before a reload cannot run what the reload removed', count(dRel, 'emerald') === 0, dRel.all)
    } finally { fs.writeFileSync(file, original); con('xmenu reload dupe'); await wait(800) }
  },
  async deposits(bot) {
    await reset(bot); con('give Tester diamond 64'); await wait(500); await open(bot, 'xdupea')
    raw(bot, HOT); await wait(400)
    for (let i = 0; i < 100; i++) raw(bot, 4)
    await wait(1000)
    let d = await dump()
    check('100 offers at once take one diamond for one reward', count(d, 'diamond') === 63 && count(d, 'dirt') === 1, d.all)
    // Offer, drop the cursor outside, put it back, shift-offer, close: all in one go.
    await wait(300)
    raw(bot, 4); raw(bot, -999); raw(bot, HOT + 1); raw(bot, HOT + 1, 0, 1); bot.closeWindow(bot.currentWindow); await wait(800)
    d = await dump()
    check('offers mixed with other clicks and a close keep diamonds + rewards at 64', count(d, 'diamond') + count(d, 'dirt') === 64, d.all)
    // Leaving right after an offer.
    await reset(bot); con('give Tester diamond 10'); await wait(500); await open(bot, 'xdupea')
    raw(bot, HOT, 0, 1); bot.quit(); await wait(6000)
    const again = await join()
    d = await dump()
    check('an offer and leaving keeps diamonds + rewards at 10', count(d, 'diamond') + count(d, 'dirt') === 10, d.all)
    return again
  },
  // Needs PacketEvents or ProtocolLib. The menu `p` draws over the player's rows: their real items are still there, under it,
  // and the packets for dropping and for swapping hands are not window clicks, so the server takes them with a window open.
  async overlay(bot) {
    await reset(bot); con('give Tester diamond 8'); con('give Tester stick 5'); await wait(600); await open(bot, 'xp')
    const dig = status => bot._client.write('block_dig', { status, location: { x: 0, y: 0, z: 0 }, face: 0, sequence: 0 })
    for (const slot of [0, 1, 2]) {
      bot._client.write('held_item_slot', { slotId: slot })
      dig(6); dig(4); raw(bot, 40, 0, 1); raw(bot, 40, 40, 2); dig(6); dig(3); raw(bot, 41, 0, 0); raw(bot, -999, 0, 0)
    }
    bot.closeWindow(bot.currentWindow); await wait(1500)
    const d = await dump()
    check('drops and hand swaps under a drawn-over inventory move only real items',
      count(d, 'diamond') <= 8 && count(d, 'stick') <= 5 && !d.all.includes('*'), d.all)
  },
  async lectern(bot) {
    await reset(bot); const window = await open(bot, 'xlec')
    // The "Take Book" button of a lectern is not a click: it is its own packet.
    bot._client.write('enchant_item', { windowId: window.id, enchantment: 3 }); await wait(30)
    let d = await dump()
    check('the book of a lectern menu cannot be taken', count(d, 'written_book') === 0, d.all)
    bot.closeWindow(window); await wait(800); d = await dump()
    check('nothing of a lectern menu is left after closing', count(d, 'written_book') === 0, d.all)
    // The same, thrown away in the same breath.
    await reset(bot); const w2 = await open(bot, 'xlec')
    bot._client.write('enchant_item', { windowId: w2.id, enchantment: 3 })
    bot._client.write('close_window', { windowId: w2.id })
    bot._client.write('block_dig', { status: 6, location: { x: 0, y: 0, z: 0 }, face: 0, sequence: 0 }) // to the offhand
    await wait(800); d = await dump()
    check('taking the book, closing and swapping hands in one go keeps nothing', count(d, 'written_book') === 0, d.all)
  },
  async creative(bot) {
    await reset(bot, 'creative'); const window = await open(bot, 'xdupe')
    raw(bot, 0, 2, 3); await wait(400)
    bot.closeWindow(window); await wait(500)
    // A creative client keeps what it cloned and tells the server to put it in a slot: here a stone with the menu's mark on it,
    // and one without as the control (a creative player may make that one; it shows that the packet arrives).
    const put = (slot, components) => bot._client.write('set_creative_slot', { slot, item: {
      itemCount: 1, itemId: bot.registry.itemsByName.stone.id, addedComponentCount: components.length, removedComponentCount: 0, components, removeComponents: [] } })
    put(36, [{ type: 'custom_data', data: markNbt() }]); put(37, []); await wait(600)
    const d = await dump()
    check('a creative client cannot put a menu item back into its inventory', !d.all.includes('*') && count(d, 'stone') === 1, d.all)
    await reset(bot)
  },
}

/** The bytes of the custom data that XaliMenu marks a shown item with: {PublicBukkitValues: {<key>: 1b}}. */
function markNbt(key = 'xalimenu:menu_item') {
  const name = text => Buffer.concat([Buffer.from([0, text.length]), Buffer.from(text)])
  return Buffer.concat([Buffer.from([10, 10]), name('PublicBukkitValues'), Buffer.from([1]), name(key), Buffer.from([1, 0, 0])])
}

async function main() {
  let bot = await join()
  const only = process.env.XM_ONLY?.split(',')
  for (const [name, part] of Object.entries(parts)) {
    if (only && !only.includes(name)) continue
    console.log(`=== ${name}`)
    try { bot = (await part(bot)) || bot } catch (e) { check(name + ' ran', false, e.stack) }
  }
  const trouble = logText().split('\n').filter(l => /Exception|ERROR/.test(l))
  console.log(`server log: ${trouble.length} lines with an exception or error`)
  trouble.slice(0, 8).forEach(l => console.log('  ' + l))
  done()
}
main()
setTimeout(() => { console.log('TIMEOUT'); process.exit(2) }, 180000)
