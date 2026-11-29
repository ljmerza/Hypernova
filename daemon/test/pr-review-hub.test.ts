// Ready for review through the server's own pieces: a `claude agents` job's state file and Claude Code's pull request
// cache, in a throwaway Claude folder, reach the session phones see as reviewPrCount, and only as a count.
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import { copyFileSync, mkdirSync, readFileSync, renameSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { scratchDir } from './helpers/e2e.ts'

const scratch = scratchDir('hn-pr-review-')
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'claude')
process.env.HOME = join(scratch, 'home')
mkdirSync(process.env.HOME, { recursive: true })
mkdirSync(join(process.env.CLAUDE_CONFIG_DIR, 'sessions'), { recursive: true })

const hub = await import('../src/hub.ts')
const { settings } = await import('../src/store.ts')
after(() => rmSync(scratch, { recursive: true, force: true }))

const FIX = new URL('./fixtures/pr-review/', import.meta.url)
const CACHE = join(process.env.CLAUDE_CONFIG_DIR, 'gh-pr-status-cache.json')
const JOB = 'a1b2c3d4'
const ID = '3f1c2a90-0000-4000-8000-000000000001'
const P41 = 'https://github.com/example/widgets/pull/41'

function writeJob(over: Record<string, unknown> = {}): void {
  const dir = join(process.env.CLAUDE_CONFIG_DIR!, 'jobs', JOB)
  mkdirSync(dir, { recursive: true })
  const state = { ...JSON.parse(readFileSync(new URL('state.json', FIX), 'utf8')), cwd: scratch, ...over }
  writeFileSync(join(dir, 'state.json'), JSON.stringify(state))
}
/** Claude Code writes the cache by renaming a new file over it. */
function writeCache(o: object): void {
  writeFileSync(CACHE + '.tmp', JSON.stringify(o))
  renameSync(CACHE + '.tmp', CACHE)
}
const list = (state = 'done') => hub.applyAgentList([{ id: JOB, sessionId: ID, cwd: scratch, state }])
const shown = () => hub.listSessions().find((s) => s.ref === ID) as Record<string, unknown> | undefined

test('a done job with an open pull request failing its checks is sent with reviewPrCount, then without when it passes', () => {
  settings.claudeAgents = true
  writeJob()
  copyFileSync(new URL('gh-pr-status-cache.json', FIX), CACHE)
  list()
  assert.equal(shown()?.reviewPrCount, 1)
  // Nothing of the pull request reaches the phone: no title, no address.
  const sent = JSON.stringify(shown())
  assert.ok(!sent.includes('Sort the widget list') && !sent.includes('github.com'), sent)

  // The checks pass on a later fetch: the next registry poll reads the changed file and takes the field off.
  const cache = JSON.parse(readFileSync(CACHE, 'utf8'))
  cache[P41].checks = { passed: 4, failed: 0, pending: 0 }
  writeCache(cache)
  hub.pollRegistry()
  assert.equal(shown()?.reviewPrCount, undefined)
  assert.ok(!('reviewPrCount' in shown()!))
})

test('changes requested again: back in review at the next poll; the cache gone or broken: out, and nothing throws', () => {
  settings.claudeAgents = true
  writeJob()
  writeCache({ [P41]: { number: 41, title: 'x', state: 'OPEN', checks: { passed: 1, failed: 0, pending: 0 }, review: 'CHANGES_REQUESTED', additions: 1, deletions: 1 } })
  list()
  hub.pollRegistry()
  assert.equal(shown()?.reviewPrCount, 1)
  writeFileSync(CACHE, '{ not json')
  hub.pollRegistry()
  assert.equal(shown()?.reviewPrCount, undefined)
  writeCache({ [P41]: { number: 41, title: 'x', state: 'OPEN', checks: { passed: 1, failed: 0, pending: 0 }, review: 'CHANGES_REQUESTED', additions: 1, deletions: 1 } })
  hub.pollRegistry()
  assert.equal(shown()?.reviewPrCount, 1)
  rmSync(CACHE)
  hub.pollRegistry()
  assert.equal(shown()?.reviewPrCount, undefined)
})

test('a job that wakes itself is never in review; the setting off takes the field off', () => {
  settings.claudeAgents = true
  copyFileSync(new URL('gh-pr-status-cache.json', FIX), CACHE)
  writeJob({ intent: '/loop 10m watch the build' })
  list()
  assert.equal(shown()?.reviewPrCount, undefined)
  writeJob()
  hub.pollRegistry()
  assert.equal(shown()?.reviewPrCount, 1)
  settings.claudeAgents = false
  hub.pollRegistry()
  assert.equal(shown()?.reviewPrCount, undefined)
})
