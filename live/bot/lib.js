// Shared by the bots that send packets by hand (bot/clicks.js, bot/hacked.js). What they assert on is what the server holds
// (`/xmdump`, of addon/XmDemo.java, so set up with XM_ADDON=1), never what the bot believes.
const mineflayer = require('mineflayer'); const fs = require('fs'); const path = require('path')
const SERVER = (process.env.XM_DIR || path.join(__dirname, '..')) + '/server'
const PORT = Number(process.env.XM_PORT || 25599)
const wait = ms => new Promise(r => setTimeout(r, ms))
const con = c => fs.writeFileSync(SERVER + '/in', c + '\n')
const logText = () => fs.readFileSync(SERVER + '/server.log', 'utf8').replace(/\x1b\[[0-9;]*m/g, '')

let dumps = 0
/** The server's view of [name]: `inv`, `cursor`, `ender`, `ground`, each the text `/xmdump` logs. */
async function dump(name = 'Tester') {
  const label = `d${process.pid}n${++dumps}`
  con(`xmdump ${name} ${label}`)
  for (let i = 0; i < 100; i++) {
    await wait(100)
    const m = logText().match(new RegExp(`DUMP ${label} (inv=\\[(.*?)\\] cursor=\\[(.*?)\\] ender=\\[(.*?)\\] ground=\\[(.*?)\\])`))
    if (m) return { all: m[1], inv: m[2], cursor: m[3], ender: m[4], ground: m[5] }
    if (logText().includes(`DUMP ${label} offline`)) return null
  }
  throw new Error('no dump: is XmDemo installed (XM_ADDON=1)?')
}
/** How many of [material] the server holds for the player, over every place a dump lists. */
function count(d, material) {
  let n = 0
  for (const m of d.all.matchAll(new RegExp(`(?:^|[\\[ :])${material}x(\\d+)`, 'g'))) n += Number(m[1])
  return n
}

async function join(name = 'Tester') {
  const bot = mineflayer.createBot({ host: '127.0.0.1', port: PORT, username: name, version: '26.1', auth: 'offline', hideErrors: true })
  bot.chats = []
  bot.on('message', m => bot.chats.push(m.toString()))
  bot.on('kicked', r => console.log('KICKED', JSON.stringify(r)))
  bot.on('error', e => console.log('ERR', e.message))
  bot.ran = tag => bot.chats.filter(c => c.includes('RAN:' + tag)).length
  await new Promise(r => bot.once('spawn', r))
  await wait(2500)
  return bot
}
/** Closes whatever is open, empties the player and puts them in [mode]. */
async function reset(bot, mode = 'survival') {
  if (bot.currentWindow) bot.closeWindow(bot.currentWindow)
  await wait(400)
  con(`op ${bot.username}`); con(`gamemode ${mode} ${bot.username}`); con(`clear ${bot.username}`)
  con(`kill @e[type=!player]`); con(`xvarp ${bot.username} rem dupe_claimed`)
  await wait(700); bot.chats.length = 0
}
async function open(bot, command) {
  const opened = new Promise((resolve, reject) => {
    const t = setTimeout(() => reject(new Error('menu did not open: /' + command)), 5000)
    bot.once('windowOpen', w => { clearTimeout(t); resolve(w) })
  })
  bot.chat('/' + command)
  const window = await opened
  await wait(500)
  return window
}
/** A click packet as any client can write it: no predicted slots, no cursor, and a state id the server never gave. */
function raw(bot, slot, button = 0, mode = 0, windowId = bot.currentWindow ? bot.currentWindow.id : 0) {
  bot._client.write('window_click', { windowId, stateId: -1, slot, mouseButton: button, mode, changedSlots: [], cursorItem: undefined })
}

let failures = 0
function check(label, ok, detail = '') {
  if (!ok) failures++
  console.log(`${ok ? 'PASS' : 'FAIL'} ${label}${detail ? '  — ' + detail : ''}`)
}
const done = () => { console.log(failures ? `${failures} FAILED` : 'ALL PASSED'); process.exit(failures ? 1 : 0) }

module.exports = { SERVER, wait, con, dump, count, join, reset, open, raw, check, done, logText }
