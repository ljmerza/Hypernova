process.env.TZ = 'UTC'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { rmSync, statSync } from 'node:fs'
import { replyLine, L, ledger, MIN, prompt, sessionPath, tmp, writeLines } from './helpers.ts'

const NOW = L(2026, 3, 10, 20, 0)
const S = L(2026, 3, 10, 9, 0)

test('change 6: a transcript removed and made again with its old inode number is read again from the start', async (t) => {
  const dir = tmp()
  const f = sessionPath(dir.home, 'p', 's')
  writeLines(f, [prompt(S, 'go'), replyLine(S + MIN, 'a1', { usage: { output: 10 } })])
  const oldIno = statSync(f).ino
  const l = ledger({ home: dir.home, store: dir.store, now: () => NOW })
  assert.equal((await l.report('today')).unitTotals.outUnits, 10)

  // Removed and made again, larger and with other lines, until it gets the old inode number back.
  const newLines = [
    prompt(S + 30 * MIN, 'again'),
    replyLine(S + 31 * MIN, 'n1', { usage: { output: 4 } }),
    replyLine(S + 32 * MIN, 'n2', { usage: { output: 4 } }),
    replyLine(S + 33 * MIN, 'n3', { usage: { output: 4 } }),
  ]
  let reused = false
  for (let i = 0; i < 50 && !reused; i++) {
    rmSync(f)
    writeLines(f, newLines)
    reused = statSync(f).ino === oldIno
  }
  if (!reused) {
    t.skip('this disk did not hand the old inode number back in 50 tries, so the case cannot be made here')
    return
  }

  const r = await l.report('today', { fresh: true })
  assert.equal(r.unitTotals.outUnits, 12, 'exactly the new file’s three replies')
  assert.equal(r.prompted.overall, 1, 'only the new file’s prompt')
  assert.equal(r.timeUse.summedMs, 3 * MIN, 'only the new file’s turn')
})
