import './env.ts' // first: the test's own HOME and folders, before host.ts / wire.ts load
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { launch, stop, Conn } from './helpers.ts'

// The stand-in prints: a line ending in a space it really wrote, a line followed only by cursor movement,
// and a line ending in three written spaces.
const PRINT = '{{print:\\nPaste code here if prompted > \\nabc\\x1b[5C\\nxyz   \\nEND\\n}}'

function check(lines: string[], where: string): void {
  assert.ok(lines.includes('Paste code here if prompted > '), `${where}: the written space stays: ${JSON.stringify(lines)}`)
  assert.ok(!lines.some(l => l.startsWith('Paste code here if prompted >') && l !== 'Paste code here if prompted > '))
  assert.ok(lines.includes('abc'), `${where}: cells only moved over are dropped: ${JSON.stringify(lines)}`)
  assert.ok(!lines.some(l => l.startsWith('abc') && l !== 'abc'))
  assert.ok(lines.includes('xyz   '), `${where}: three written spaces stay: ${JSON.stringify(lines)}`)
}

test("change 2: screen's plain lines keep spaces the program wrote and drop cells never written", async () => {
  const h = await launch({ args: ['--quiet'], cols: 40, rows: 12 })
  try {
    const ctl = await Conn.hello(h.id, 'control')
    await ctl.waitScreen(t => t.includes('READY'))
    ctl.send({ t: 'keys', data: PRINT })
    const s = await ctl.waitScreen(t => t.includes('END'))
    check(s.split('\n'), 'screen')
  } finally {
    await stop(h)
  }
})

test("change 2: control's exit text keeps spaces the program wrote and drops cells never written", async () => {
  const h = await launch({ args: ['--quiet'], cols: 40, rows: 12 })
  try {
    const ctl = await Conn.hello(h.id, 'control')
    await ctl.waitScreen(t => t.includes('READY'))
    ctl.send({ t: 'keys', data: PRINT })
    await ctl.waitScreen(t => t.includes('END'))
    ctl.send({ t: 'keys', data: '{{exit:0}}' })
    const exit = await ctl.waitMsg(m => m.t === 'exit')
    check(String(exit.text).split('\n'), 'exit')
  } finally {
    await stop(h)
  }
})
