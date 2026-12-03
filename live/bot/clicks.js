// Part of the live tests of XaliMenu, see ../README.md. Needs XM_ADDON=1 at setup. The click matrix of DUPLICATION.md on the menu
// `dupe` (`/xdupe`, no slot that takes an item) and again on `dupea` (`/xdupea`, with some): every gesture on a button, on an own stack and
// outside, in survival and in creative. Expected: nothing moves, nothing marked is left anywhere, and an action runs only for the five
// button clicks. XM_MODES=survival,creative picks the game modes.
const { wait, con, dump, count, join, reset, open, raw, check, done } = require('./lib')

// [name, packets as [slot, button, mode] with `s` the slot aimed at, whether it is one of the five button clicks]
const gestures = (s) => [
  ['left', [[s, 0, 0]], true], ['right', [[s, 1, 0]], true], ['shift-left', [[s, 0, 1]], true], ['shift-right', [[s, 1, 1]], true],
  ['number key 1', [[s, 0, 2]], false], ['number key 6', [[s, 5, 2]], false], ['offhand swap', [[s, 40, 2]], false],
  ['middle', [[s, 2, 3]], true], ['drop', [[s, 0, 4]], false], ['ctrl-drop', [[s, 1, 4]], false], ['double-click', [[s, 0, 6]], false],
  ['left drag', [[-999, 0, 5], [s, 1, 5], [s + 1, 1, 5], [-999, 2, 5]], false],
  ['right drag', [[-999, 4, 5], [s, 5, 5], [s + 1, 5, 5], [-999, 6, 5]], false],
]

async function matrix(bot, menu, mode) {
  const give = 1, any = 0
  await reset(bot, mode)
  con('give Tester diamond 12'); con('give Tester stick 3'); await wait(600)
  const window = await open(bot, menu)
  const hot = window.slots.length - 9
  let last = await dump()
  const button = menu === 'xdupe' ? [give, 'give'] : [any, 'any']
  // Sends [packets] and compares the server before and after: [ran] runs of the button, [trades] diamonds taken for as much dirt
  // by a slot that takes them, and nothing else moved, dropped, held or marked.
  const gesture = async (label, packets, ran = 0, trades = 0, after = () => {}) => {
    const before = bot.ran(button[1])
    for (const p of packets) raw(bot, ...p)
    after()
    await wait(450)
    const d = await dump(), did = bot.ran(button[1]) - before
    const given = button[1] === 'give' ? ran : 0
    const rest = inv => inv.split(' ').filter(i => !/:(diamond|dirt)x/.test(i)).join(' ')
    const ok = did === ran && count(d, 'diamond') === count(last, 'diamond') + given - trades &&
      count(d, 'dirt') === count(last, 'dirt') + trades && rest(d.inv) === rest(last.inv) &&
      d.cursor === '' && d.ground === '' && !d.all.includes('*')
    check(`${mode} ${menu} ${label}`, ok, `ran ${did}/${ran}; ${d.all}`)
    last = d
  }
  for (const [name, packets, handled] of gestures(button[0])) await gesture(`${name} on a button`, packets, handled ? 1 : 0)
  // On the player's own stacks. A shift-click offers the stack to a slot that takes it; with such a slot a plain left or right
  // click picks up, which is hacked.js's part.
  for (const [name, packets] of gestures(hot)) {
    if (menu === 'xdupea' && (name === 'left' || name === 'right')) continue
    await gesture(`${name} on an own stack`, packets, 0, menu === 'xdupea' && name.startsWith('shift') ? 1 : 0)
  }
  for (const [name, p] of [['click outside', [-999, 0, 0]], ['right click outside', [-999, 1, 0]], ['slot 500', [500, 0, 0]], ['slot -1', [-1, 0, 0]], ['slot 32767 shift', [32767, 0, 1]]]) {
    await gesture(name, [p])
  }
  await gesture('click with a wrong window id', [[button[0], 0, 0, (window.id % 100) + 1]])
  await gesture('shift-click and close in the same tick', [[hot, 0, 1]], 0, menu === 'xdupea' ? 1 : 0, () => bot.closeWindow(window))
}

async function main() {
  const bot = await join()
  for (const mode of (process.env.XM_MODES || 'survival,creative').split(',')) {
    await matrix(bot, 'xdupe', mode)
    await matrix(bot, 'xdupea', mode)
  }
  await reset(bot)
  done()
}
main()
setTimeout(() => { console.log('TIMEOUT'); process.exit(2) }, 240000)
