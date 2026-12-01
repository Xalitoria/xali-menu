// Part of the live tests of XaliMenu, see ../README.md. Needs XM_ADDON=1 at setup (XmDemo registers its own menu folder) and `op Tester`.
// Menus in folders of `menus/` and in a plugin's folder are `namespace:name`; a bare name works when only one namespace has it.
const mineflayer = require('mineflayer')
const bot = mineflayer.createBot({ host: '127.0.0.1', port: Number(process.env.XM_PORT || 25599), username: 'Tester', version: '26.1', auth: 'offline', hideErrors: true })
const wait = ms => new Promise(r => setTimeout(r, ms))
let title = null
bot.on('windowOpen', w => { title = w.title ? JSON.stringify(w.title) : '?' })
const said = []
bot.on('message', m => said.push(m.toString()))
bot.once('spawn', async () => {
  await wait(3000)
  console.log('--- tab complete /xmenu open')
  try { console.log('  ', JSON.stringify((await bot.tabComplete('/xmenu open ', true)).map(m => m.match ?? m)).slice(0, 400)) } catch (e) { console.log('  error', e.message) }
  console.log('--- tab complete /xmenu open xmdemo')
  try { console.log('  ', JSON.stringify((await bot.tabComplete('/xmenu open xmdemo', true)).map(m => m.match ?? m)).slice(0, 400)) } catch (e) { console.log('  error', e.message) }
  for (const name of ['shop:food', 'shop/deeper:more', 'xmdemo:greeting', 'xmdemo/deep:inner', 'greeting', 'food', 'XMDEMO:Greeting', 'nope:food', 'inner']) {
    title = null; said.length = 0
    bot.chat('/xmenu open ' + name); await wait(1500)
    console.log(name, '->', title ? (JSON.parse(title).value?.text?.value ?? title).toString().slice(0, 60) : 'no window; ' + said.filter(s => /menu|No/i.test(s)).join(' | '))
    if (bot.currentWindow) { bot.closeWindow(bot.currentWindow); await wait(400) }
  }
  said.length = 0
  bot.chat('/xmenu list'); await wait(1200)
  console.log('--- list'); said.filter(s => /Menus|menus/.test(s)).forEach(s => console.log('  ', s.slice(0, 300)))
  process.exit(0)
})
setTimeout(() => process.exit(0), 40000)
