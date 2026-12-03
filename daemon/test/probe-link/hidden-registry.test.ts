// P3. A Claude Code running in a hidden folder is not a session the server shows; one running in an
// ordinary folder is.
import { after, test } from 'node:test'
import assert from 'node:assert/strict'
import { randomUUID } from 'node:crypto'
import { mkdirSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { sleep, waiter } from '../helpers/e2e.ts'
import { realpathOr, throwawayWorld } from './world.ts'

const world = throwawayWorld('hn-hidden-registry-')

const hub = await import('../../src/hub.ts')
const { concealedDir: hiddenDir, concealedCwd: isHiddenCwd } = await import('../../src/term/hidden.ts')

after(() => world.remove())

const entry = join(world.config, 'sessions', `${process.pid}.json`)
const register = (sessionId: string, cwd: string): void =>
  writeFileSync(entry, `${JSON.stringify({ pid: process.pid, sessionId, cwd, startedAt: Date.now(), kind: 'interactive', status: 'idle' })}\n`)
const shownIn = (cwd: string): string[] => hub.listChats().filter((s) => realpathOr(s.workFolder) === realpathOr(cwd)).map((s) => s.ref)
const shownAs = (id: string): boolean => hub.listChats().some((s) => s.ref === id)

test('a registry entry in a hidden folder shows no session; one in an ordinary folder does', { timeout: 30_000 }, async () => {
  const hidden = hiddenDir(join(world.scratch, 'quiet look'))
  const hiddenId = randomUUID()
  const plain = join(world.scratch, 'garden planner')
  mkdirSync(plain)
  const plainId = randomUUID()
  assert.equal(isHiddenCwd(hidden), true, 'hiddenDir makes a hidden folder')
  assert.equal(isHiddenCwd(plain), false, 'an ordinary folder is not hidden')

  try {
    register(hiddenId, hidden)
    for (let i = 0; i < 5; i++) {
      hub.scanRegistry()
      assert.deepEqual(shownIn(hidden), [], `look ${i + 1}: no shown session has the hidden cwd`)
      assert.equal(shownAs(hiddenId), false, `look ${i + 1}: the hidden session's id is not shown`)
      await sleep(100)
    }

    register(plainId, plain)
    const until = waiter({ ms: 5_000, every: 100, detail: () => JSON.stringify(hub.listChats().map((s) => [s.ref, s.workFolder])) })
    await until('a shown session in the ordinary folder', () => {
      hub.scanRegistry()
      return shownIn(plain).length > 0
    })
    assert.deepEqual(shownIn(hidden), [], 'still no shown session in the hidden folder')
  } finally {
    rmSync(entry, { force: true })
  }
})
