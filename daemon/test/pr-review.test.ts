import { test } from 'node:test'
import assert from 'node:assert/strict'
import { mkdtempSync, readFileSync, rmSync, writeFileSync, renameSync, mkdirSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import {
  agentsSection,
  jobOutcome,
  liveStatus,
  parsePrCache,
  prCacheReader,
  prVerdict,
  prWantsReview,
  reviewCount,
  selfDriving,
  type PrStatus,
} from '../src/pr-review.ts'

// A job's state.json and Claude Code's pull request cache, in the shapes Claude Code 2.1.332 writes them (fresh
// values): pull 41 is open with a failing check, 42 merged; two entries of the cache are malformed.
const FIX = new URL('./fixtures/pr-review/', import.meta.url)
const recorded = (): Record<string, unknown> => JSON.parse(readFileSync(new URL('state.json', FIX), 'utf8'))
const cache = () => parsePrCache(readFileSync(new URL('gh-pr-status-cache.json', FIX), 'utf8'))

const P41 = 'https://github.com/example/widgets/pull/41'
const P42 = 'https://github.com/example/widgets/pull/42'

function pr(over: Partial<Omit<PrStatus, 'checks'>> & { checks?: Partial<PrStatus['checks']> } = {}): PrStatus {
  const { checks, ...rest } = over
  return { number: 1, title: 't', state: 'OPEN', review: null, additions: 0, deletions: 0, ...rest, checks: { passed: 0, failed: 0, pending: 0, ...checks } }
}
const one = (p: PrStatus, href = P41) => new Map([[href, p]])
const job = (over: Record<string, unknown> = {}) => ({ ...recorded(), ...over })

test('the recorded cache reads its two good entries and drops the malformed ones', () => {
  const m = cache()
  assert.deepEqual([...m.keys()].sort(), [P41, P42])
  assert.equal(m.get(P41)?.checks.failed, 1)
  assert.equal(m.get(P42)?.review, 'APPROVED')
})

test('the recorded job: done, with an open pull request failing a check, is Ready for review with one', () => {
  assert.equal(agentsSection(recorded(), cache(), null), 'review')
  assert.equal(reviewCount(recorded(), cache(), null), 1)
})

test('rule 1: a busy process is Working, before anything else', () => {
  assert.equal(agentsSection(recorded(), cache(), 'busy'), 'working')
  assert.equal(reviewCount(recorded(), cache(), 'busy'), 0)
})

test('rule 2: a failed or stopped job is Completed, even with a pull request to review', () => {
  assert.equal(agentsSection(job({ state: 'failed' }), cache(), null), 'done')
  assert.equal(agentsSection(job({ state: 'stopped' }), cache(), 'waiting'), 'done')
  assert.equal(reviewCount(job({ state: 'failed' }), cache(), null), 0)
})

test('rule 3: a process waiting on the person is Needs input, before review', () => {
  assert.equal(agentsSection(recorded(), cache(), 'waiting'), 'blocked')
})

test('rule 4: the verdicts', () => {
  assert.equal(prVerdict(pr({ state: 'MERGED' })), 'merged')
  assert.equal(prVerdict(pr({ state: 'CLOSED' })), 'inactive')
  assert.equal(prVerdict(pr({ state: 'DRAFT', checks: { failed: 3 } })), 'inactive')
  assert.equal(prVerdict(pr({ checks: { failed: 1 } })), 'error')
  assert.equal(prVerdict(pr({ review: 'CHANGES_REQUESTED' })), 'error')
  assert.equal(prVerdict(pr()), 'success')
  assert.equal(prVerdict(pr({ review: 'APPROVED' })), 'success')
  assert.equal(prVerdict(pr({ review: 'REVIEW_REQUIRED' })), 'warning')
  assert.equal(prVerdict(pr({ checks: { pending: 2 } })), 'warning')
})

test('rule 4: which open pull requests put a job in Ready for review', () => {
  const cases: [PrStatus, boolean][] = [
    [pr({ checks: { failed: 1 } }), true],
    [pr({ review: 'CHANGES_REQUESTED' }), true],
    [pr({ review: 'REVIEW_REQUIRED' }), true],
    [pr({ checks: { pending: 1 } }), true],
    [pr({ checks: { pending: 1 }, review: 'APPROVED' }), false],
    [pr(), false],
    [pr({ review: 'APPROVED' }), false],
    [pr({ state: 'MERGED' }), false],
    [pr({ state: 'CLOSED', checks: { failed: 1 } }), false],
    [pr({ state: 'DRAFT', review: 'CHANGES_REQUESTED' }), false],
  ]
  for (const [p, want] of cases) {
    assert.equal(prWantsReview(p), want, JSON.stringify(p))
    assert.equal(agentsSection(job({ state: 'working' }), one(p), null) === 'review', want, JSON.stringify(p))
  }
  assert.equal(prWantsReview(undefined), false)
})

test('rule 4: a job that wakes itself never goes to review', () => {
  for (const over of [
    { routine: { id: 'r1' } },
    { selfWake: true },
    { inFlight: { tasks: 0, queued: 0, kinds: ['session_cron'], drainableMonitors: 0 } },
    { intent: '  /LOOP 5m check the build' },
    { intent: 'x', initialPrompt: '/loop tidy' },
  ]) {
    assert.equal(selfDriving(job(over)), true, JSON.stringify(over))
    assert.notEqual(agentsSection(job(over), cache(), null), 'review', JSON.stringify(over))
  }
  assert.equal(selfDriving(job({ intent: 'please /loop later' })), false)
})

test('rule 4: a child whose address has a control character is no link', () => {
  const href = 'https://github.com/example/widgets/pull/9\u0007'
  const s = job({ children: [{ id: '9', href, kind: 'pr' }] })
  assert.equal(agentsSection(s, one(pr({ checks: { failed: 1 } }), href), null), 'done')
})

test('rule 4: no children, or none in the cache, is no review', () => {
  assert.equal(agentsSection(job({ children: undefined }), cache(), null), 'done')
  assert.equal(agentsSection(recorded(), new Map(), null), 'done')
})

test('rule 5: a done job with nothing to review is Completed', () => {
  assert.equal(agentsSection(recorded(), one(pr({ state: 'MERGED' })), null), 'done')
})

test('rule 6 and 7: tempo blocked is Needs input, anything else Working', () => {
  assert.equal(agentsSection(job({ state: 'blocked', tempo: 'blocked' }), new Map(), null), 'blocked')
  assert.equal(agentsSection(job({ state: 'working', tempo: 'idle' }), new Map(), null), 'working')
  assert.equal(agentsSection(job({ state: 'working', tempo: 'blocked' }), cache(), null), 'review')
})

test('how a job ended: done, failed and stopped, unless still active or a self-driving success', () => {
  assert.equal(jobOutcome(job(), null), 'success')
  assert.equal(jobOutcome(job({ state: 'failed' }), null), 'failure')
  assert.equal(jobOutcome(job({ state: 'stopped' }), null), 'stopped')
  assert.equal(jobOutcome(job({ tempo: 'active' }), null), null)
  assert.equal(jobOutcome(job({ selfWake: true }), null), null)
  assert.equal(jobOutcome(job({ state: 'failed', selfWake: true }), null), 'failure')
  // A self-driving job that's done but still listed goes on: Working, not Completed.
  assert.equal(agentsSection(job({ selfWake: true }), new Map(), null), 'working')
  // tempo active: not ended, so the open failing pull request makes it review.
  assert.equal(agentsSection(job({ tempo: 'active' }), cache(), null), 'review')
})

test('a default-template job whose pull requests are all merged has succeeded', () => {
  const merged = new Map([[P41, pr({ state: 'MERGED' })], [P42, pr({ state: 'MERGED' })]])
  const s = job({ state: 'working', template: 'claude' })
  assert.equal(jobOutcome(s, merged), 'success')
  assert.equal(agentsSection(s, merged, null), 'done')
  assert.equal(jobOutcome(job({ state: 'working', template: 'bg' }), merged), null)
  assert.equal(jobOutcome(job({ state: 'working', template: 'claude', tempo: 'active' }), merged), null)
  assert.equal(jobOutcome(job({ state: 'working', template: 'claude', children: [] }), merged), null)
  // A frame child doesn't need merging.
  const framed = job({ state: 'working', template: 'claude', children: [...(recorded().children as object[]), { id: 'f', href: 'x', kind: 'frame' }] })
  assert.equal(jobOutcome(framed, merged), 'success')
  // One not merged: it goes on.
  assert.equal(jobOutcome(s, new Map([[P41, pr({ state: 'MERGED' })]])), null)
})

test('the live status: exec jobs and remote jobs go by their own tempo', () => {
  assert.equal(liveStatus(job({ template: 'exec', respawnFlags: [], tempo: 'active' }), null), 'busy')
  assert.equal(liveStatus(job({ template: 'exec', respawnFlags: [], tempo: 'idle' }), 'busy'), null)
  assert.equal(liveStatus(job({ template: 'exec', respawnFlags: ['-x'] }), 'waiting'), 'waiting')
  assert.equal(liveStatus(job({ backend: 'remote', tempo: 'blocked' }), null), 'waiting')
  assert.equal(liveStatus(job({ backend: 'remote', tempo: 'active' }), null), 'busy')
  assert.equal(liveStatus(job({ backend: 'remote', tempo: 'idle' }), 'busy'), null)
  assert.equal(liveStatus(recorded(), 'idle'), 'idle')
  assert.equal(agentsSection(job({ backend: 'remote', tempo: 'blocked' }), cache(), null), 'blocked')
})

test('the count is how many distinct pull requests want review', () => {
  const s = job({ children: [
    { id: '1', href: P41, kind: 'pr' },
    { id: '1b', href: P41, kind: 'pr' },
    { id: '2', href: P42, kind: 'pr' },
    { id: '3', href: 'https://github.com/example/widgets/pull/3', kind: 'pr' },
  ] })
  const prs = new Map([[P41, pr({ checks: { failed: 1 } })], [P42, pr({ review: 'REVIEW_REQUIRED' })], ['https://github.com/example/widgets/pull/3', pr()]])
  assert.equal(reviewCount(s, prs, null), 2)
  assert.equal(reviewCount(s, prs, 'idle'), 2)
})

test('parsing the cache: not an object, broken, or entries missing a field', () => {
  assert.equal(parsePrCache('').size, 0)
  assert.equal(parsePrCache('{').size, 0)
  assert.equal(parsePrCache('[1,2]').size, 0)
  assert.equal(parsePrCache('null').size, 0)
  const good = pr()
  const bad = [
    { ...good, number: '1' },
    { ...good, state: 'open' },
    { ...good, review: 'LGTM' },
    { ...good, review: undefined },
    { ...good, checks: { passed: 0, failed: 0 } },
    { ...good, additions: Infinity },
    { ...good, title: 3 },
  ]
  const text = JSON.stringify(Object.fromEntries([['g', good], ...bad.map((b, i) => [`b${i}`, b])]))
  assert.deepEqual([...parsePrCache(text).keys()], ['g'])
})

test('the reader: missing, broken and too big read as none; a change is read again, the same file is not', () => {
  const dir = mkdtempSync(join(tmpdir(), 'pr-review-'))
  try {
    const path = join(dir, 'gh-pr-status-cache.json')
    const read = prCacheReader(path, 4096)
    assert.equal(read().size, 0, 'missing')
    writeFileSync(path, '{"oops"')
    assert.equal(read().size, 0, 'broken')
    writeFileSync(path, readFileSync(new URL('gh-pr-status-cache.json', FIX)))
    const first = read()
    assert.equal(first.size, 2)
    assert.equal(read(), first, 'unchanged: the same map, not read again')
    // Claude Code writes by rename: a new file in its place is read.
    const next = join(dir, 'next.json')
    writeFileSync(next, JSON.stringify({ [P41]: pr() }))
    renameSync(next, path)
    assert.deepEqual([...read().keys()], [P41])
    writeFileSync(path, JSON.stringify({ [P41]: { ...pr(), title: 'x'.repeat(5000) } }))
    assert.equal(read().size, 0, 'over the size cap')
    rmSync(path)
    assert.equal(read().size, 0, 'gone again')
    mkdirSync(path)
    assert.equal(read().size, 0, 'a folder in its place')
  } finally {
    rmSync(dir, { recursive: true, force: true })
  }
})
