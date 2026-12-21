// Never lose work at the time limit (docs/PROTOCOL.md, "From the server's command", "Nothing lost at the end"): a run the server's
// command started is told when its time is nearly up (once, never after it ended), and when it ends, at its limit or stopped, the server
// keeps what its folder has that its start didn't: a patch of the uncommitted changes and the list of the commits, and says where.
// Through the real routes, terminals and command, with a stand-in for Docker and Claude Code (command-kit.ts) and a fake clock (the
// time `checkTimeLimits` is given): nothing here reaches the real ones. The "session's work" is written into its folder by the test,
// as a real session's would be, and git is the real one, on folders of the test's own.
import { after, afterEach, before, test as anyTest } from 'node:test'
import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { existsSync, mkdirSync, readFileSync, readdirSync, rmSync, statSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { pairedDaemon } from '../helpers/kit.ts'
import { sleep } from '../helpers/e2e.ts'
import { LINUX_ONLY, asAdmin, clearWorld, hypernova, isolatedWorld, until } from './command-kit.ts'

const test = (name: string, fn: () => Promise<void>) => anyTest(name, { skip: LINUX_ONLY, timeout: 120_000 }, fn)
const w = await isolatedWorld('hn-iso-keep-')
const { place, proj } = w
const { settings } = await import('../../src/store.ts')
const hub = await import('../../src/hub.ts')
const iso = await import('../../src/iso/sessions.ts')
const { KEPT_DIR } = await import('../../src/iso/paths.ts')
const { COMMAND_FILE, noteCommandEnd, noteCommandSession } = await import('../../src/iso/command-book.ts')
const { scanTtys, watchDialogs } = await import('../../src/terms.ts')
iso.useDocker(w.run)
const daemon = await pairedDaemon({ start: 'later', token: 'iso-keep-test-device-token-0123456789' })
const admin = asAdmin(w)
const S = settings as Record<string, unknown>
const timers: NodeJS.Timeout[] = []
before(async () => {
  if (LINUX_ONLY) return
  await daemon.open()
  timers.push(setInterval(hub.scanRegistry, 300), setInterval(hub.scanTranscripts, 200), setInterval(scanTtys, 300), setInterval(watchDialogs, 300))
})
after(async () => {
  for (const t of timers) clearInterval(t)
  await iso.endAll('test_over')
  await clearWorld(w)
})
afterEach(async () => {
  await iso.endAll('ended')
  w.scenario([{ says: 'Done.' }])
})

const MIN = 60_000
const RUNS = '/api/isolated/runs'
const turnOn = () => {
  S.isolated = true
  S.isolatedCommand = true
}
const steps = async (id: string) => (await admin('GET', `${RUNS}/${id}/steps?after=0`)).json
const stop = (id: string) => admin('POST', `${RUNS}/${id}/stop`, {})
/** Starts one in [folder] and waits until it rests with its scenario played; its id, and its container's ref (the folder of what is kept). */
async function started(folder: string, minutes = 30): Promise<{ id: string; run: string; endBy: number }> {
  turnOn()
  w.scenario([{ says: 'Done.' }])
  const r = await admin('POST', RUNS, { folder, task: '[Hypernova test] tidy the parser', minutes })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  await until('the turn to be done', async () => (await steps(r.json.ref)).waiting === 'message', { ms: 20_000 })
  return { id: r.json.ref, run: iso.liveRuns().find((x) => x.ids.includes(r.json.ref))!.ref, endBy: r.json.endBy }
}
/** What a session's own words say it was told: the steps that are its `asked`. */
const toldWith = async (id: string, words: RegExp): Promise<number> => (await steps(id)).steps.filter((s: any) => s.step === 'asked' && words.test(s.content)).length
const warnedSteps = async (id: string) => (await steps(id)).steps.filter((s: any) => s.step === 'warned')

const git = (cwd: string, ...args: string[]): string =>
  execFileSync('git', ['-c', 'user.name=Test', '-c', 'user.email=test@example.test', ...args], { cwd, encoding: 'utf8' }).trim()
let made = 0
/** A copy to start a session in: a repository of its own with a first commit (a.txt, b.txt, a binary, and a .gitignore that ignores `ign`). */
function copy(): string {
  const dir = join(place.home, `copy${++made}`)
  mkdirSync(dir)
  git(dir, 'init', '-q', '-b', 'main')
  writeFileSync(join(dir, 'a.txt'), 'one\n')
  writeFileSync(join(dir, 'b.txt'), 'two\n')
  writeFileSync(join(dir, 'bin.dat'), Buffer.from([1, 0, 2]))
  writeFileSync(join(dir, '.gitignore'), 'ign\n')
  git(dir, 'add', '-A')
  git(dir, 'commit', '-qm', 'start')
  return dir
}
/** What a session might do in its copy: a commit, then changes it didn't commit (a change, a removal, a binary, a new file, an ignored one). */
function work(dir: string): void {
  writeFileSync(join(dir, 'a.txt'), 'one\nchanged\n')
  git(dir, 'commit', '-qam', 'work: a')
  writeFileSync(join(dir, 'a.txt'), 'one\nchanged\nmore\n')
  rmSync(join(dir, 'b.txt'))
  writeFileSync(join(dir, 'bin.dat'), Buffer.from([9, 0, 9]))
  writeFileSync(join(dir, 'new.txt'), 'new\n')
  writeFileSync(join(dir, 'ign'), 'ignored\n')
}
const escaped = (s: string): string => s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
const clock = (t: number): string => `${new Date(t).getHours()}`.padStart(2, '0') + ':' + `${new Date(t).getMinutes()}`.padStart(2, '0')

// ── 1. The warning ──────────────────────────────────────────────────────────────────────────────

test('1: when it starts', async () => {
  // 10 minutes for a run of 30 or more, a third of its time for one shorter; a few milliseconds after its asking don't move it.
  const lead = (minutes: number, late = 0): number => iso.warnLead({ startedTime: 1_000_000 + late, endBy: 1_000_000 + minutes * MIN })
  assert.deepEqual([1, 3, 9, 29, 30, 31, 240].map((m) => lead(m)), [MIN / 3, MIN, 3 * MIN, (29 / 3) * MIN, 10 * MIN, 10 * MIN, 10 * MIN])
  assert.equal(lead(30, 40), 10 * MIN, 'a run of 30 minutes is warned 10 minutes before its end, not a few milliseconds less')
})

test('1: the warning comes once, 10 minutes before the end, typed in as a message, and watch says it', async () => {
  const { id, endBy } = await started(copy())
  iso.checkTimeLimits(endBy - 10 * MIN - 1)
  await sleep(1500)
  assert.equal(await toldWith(id, /From the server/), 0, 'not a moment before')
  assert.deepEqual(await warnedSteps(id), [])

  iso.checkTimeLimits(endBy - 10 * MIN)
  await until('the warning', async () => (await warnedSteps(id)).length === 1, { ms: 20_000 })
  await until('its answer', async () => (await steps(id)).steps.some((s: any) => s.step === 'says' && /^You said: From the server/.test(s.content)), { ms: 20_000 })
  const words = new RegExp(`^From the server: your time ends at ${clock(endBy)}, 10 minutes from now\\. Commit what is worth keeping, and write your report now\\.$`)
  assert.equal(await toldWith(id, words), 1, 'typed into its own terminal, in these words')
  const [step] = await warnedSteps(id)
  assert.equal(step.content, `of the time limit: its time ends at ${clock(endBy)}`)
  assert.equal(step.key, 'time-warning')

  // Never again, however many times it is looked at, and a message or a look doesn't move it.
  for (const left of [9 * MIN, 5 * MIN, 1]) iso.checkTimeLimits(endBy - left)
  await sleep(1500)
  assert.equal(await toldWith(id, /From the server/), 1, 'once')
  assert.equal((await warnedSteps(id)).length, 1)
  assert.equal((await steps(id)).session.endBy, endBy)
  assert.match(readdirSync(place.logs).map((f) => readFileSync(join(place.logs, f), 'utf8')).join(''), new RegExp(`isolated command: warned of the time limit, .* ${id.slice(0, 8)}`))

  // It's in the run's own record, so a server that starts again doesn't say it twice, and watch shows it as a step.
  const record = JSON.parse(readFileSync(COMMAND_FILE, 'utf8')).find((r: any) => r.ids.includes(id))
  assert.ok(Math.abs(record.warnedTime - Date.now()) < 60_000, 'when it was said')
  assert.equal((await stop(id)).status, 200)
  const watched = await hypernova(w, ['watch', id])
  assert.match(watched.out, new RegExp(`\\d warned +of the time limit: its time ends at ${clock(endBy)}\\n`))
  assert.equal(watched.out.match(/ warned /g)?.length, 1)
  const json = (await hypernova(w, ['watch', id, '--json'])).out.split('\n').filter(Boolean).map((l) => JSON.parse(l))
  assert.deepEqual(json.filter((l) => l.step === 'warned').map((l) => l.key), ['time-warning'])
})

test('1: a run shorter than 30 minutes is warned when a third of its time is left', async () => {
  const { id, endBy } = await started(copy(), 3)
  iso.checkTimeLimits(endBy - MIN - 1)
  await sleep(1500)
  assert.equal(await toldWith(id, /From the server/), 0)
  iso.checkTimeLimits(endBy - MIN)
  await until('the warning', async () => (await warnedSteps(id)).length === 1, { ms: 20_000 })
  // The session's own record of the message comes a moment after the server's step.
  await until('the words in its record', async () => (await toldWith(id, /your time ends at \d\d:\d\d, 1 minute from now\./)) === 1, { ms: 20_000 })
})

test('1: not for a run that already ended, nor for one with no time limit', async () => {
  const { id, endBy } = await started(copy())
  assert.equal((await stop(id)).status, 200)
  iso.checkTimeLimits(endBy - 10 * MIN)
  iso.checkTimeLimits(endBy - 1)
  await sleep(1500)
  assert.deepEqual(await warnedSteps(id), [])
  assert.equal(await toldWith(id, /From the server/), 0)
  assert.equal(JSON.parse(readFileSync(COMMAND_FILE, 'utf8')).find((r: any) => r.ids.includes(id)).warnedTime, undefined)

  // One that ended at its limit: looking again after it changes nothing.
  const second = await started(copy())
  iso.checkTimeLimits(second.endBy)
  await until('the end', async () => (await steps(second.id)).ended, { ms: 20_000 })
  iso.checkTimeLimits(second.endBy - 10 * MIN)
  await sleep(1000)
  assert.deepEqual(await warnedSteps(second.id), [])

  // An app's own isolated session has no limit, so no warning.
  w.scenario([{ says: 'Done.' }])
  const phone = daemon.call
  assert.equal((await phone('POST', '/api/chats', { workspacePath: proj, prompt: 'x', isIsolated: true, confirmIsolated: true })).status, 200)
  const [live] = iso.liveRuns()
  iso.checkTimeLimits(Date.now() + 24 * 60 * MIN)
  await sleep(1500)
  assert.equal(iso.liveRuns().length, 1, 'still there')
  assert.ok(!hub.postsFor(live.ids[0]).some((p: any) => /From the server/.test(String(p.text))), 'told nothing')
})

// Phones hear of the warning too (docs/PROTOCOL.md, "Isolated sessions", "Time nearly up"): one {topic:"isolated.ending"}, as it is typed in.
/** The messages of this topic that the paired devices hear from now on, and how to stop listening. */
function listening(): { heard: any[]; unlisten: () => void } {
  const heard: any[] = []
  const unlisten = hub.joinClient({ send: (s: string) => { const m = JSON.parse(s); if (m.topic === 'isolated.ending') heard.push(m) }, phone: true })
  return { heard, unlisten }
}

test('1: the paired devices hear it once, as the warning is typed in, naming the session and when its time ends', async () => {
  const { heard, unlisten } = listening()
  try {
    const { id, endBy } = await started(copy())
    iso.checkTimeLimits(endBy - 10 * MIN - 1)
    await sleep(1500)
    assert.equal(heard.length, 0, 'not a moment before')

    iso.checkTimeLimits(endBy - 10 * MIN)
    await until('the message', async () => heard.length === 1, { ms: 20_000 })
    assert.deepEqual(Object.keys(heard[0]).sort(), ['chatRef', 'endBy', 'moment', 'topic'])
    assert.equal(heard[0].chatRef, id)
    assert.equal(heard[0].endBy, endBy)
    assert.ok(Math.abs(heard[0].moment - Date.now()) < 60_000, 'when it was said')
    // The message goes out as the warning is typed; the words reach the session a moment later.
    await until('the warning typed in', async () => (await toldWith(id, /From the server/)) === 1, { ms: 20_000 })

    // Never again, however many times it is looked at.
    for (const left of [9 * MIN, 5 * MIN, 1]) iso.checkTimeLimits(endBy - left)
    await sleep(1500)
    assert.equal(heard.length, 1, 'once')
  } finally {
    unlisten()
  }
})

test('1: nothing is heard for a run that ended, nor for one with no time limit', async () => {
  const { heard, unlisten } = listening()
  try {
    const { id, endBy } = await started(copy())
    assert.equal((await stop(id)).status, 200)
    iso.checkTimeLimits(endBy - 10 * MIN)
    iso.checkTimeLimits(endBy - 1)
    await sleep(1500)
    assert.equal(heard.length, 0, 'a run that ended')

    // An app's own isolated session has no limit, so no warning and no message.
    w.scenario([{ says: 'Done.' }])
    assert.equal((await daemon.call('POST', '/api/chats', { workspacePath: proj, prompt: 'x', isIsolated: true, confirmIsolated: true })).status, 200)
    iso.checkTimeLimits(Date.now() + 24 * 60 * MIN)
    await sleep(1500)
    assert.equal(heard.length, 0, 'a session with no limit')
  } finally {
    unlisten()
  }
})

// ── 2. Nothing lost at the end ──────────────────────────────────────────────────────────────────

test('2: at its time limit the patch and the commits are kept, in the run’s record, and watch and status say where', async () => {
  const dir = copy()
  const { id, run, endBy } = await started(dir)
  work(dir)
  const before = git(dir, 'status', '--short', '--ignored')
  iso.checkTimeLimits(endBy)
  await until('the end', async () => (await steps(id)).ended, { ms: 30_000 })
  const patch = join(KEPT_DIR, run, 'uncommitted.patch')
  const ended = (await steps(id)).ended
  assert.equal(ended.cause, 'time_limit')
  assert.equal(ended.why, `stopped at its time limit; 4 files uncommitted, kept as ${patch}; 1 commit since its start`)
  // The patch is the changed and removed files and the new one: no binary (git apply takes none of a patch with one), no ignored file.
  const text = readFileSync(patch, 'utf8')
  assert.deepEqual([...text.matchAll(/^diff --git a\/(\S+) /gm)].map((m) => m[1]).sort(), ['a.txt', 'b.txt', 'new.txt'])
  assert.doesNotMatch(text, /Binary files/)
  assert.equal(statSync(patch).mode & 0o777, 0o600)
  assert.equal(statSync(join(KEPT_DIR, run)).mode & 0o777, 0o700)
  // It applies on the copy's last commit: a clone of the copy as it is.
  const clone = join(place.home, `applied${made}`)
  git(place.home, 'clone', '-q', dir, clone)
  git(clone, 'apply', '--check', patch)
  git(clone, 'apply', patch)
  assert.equal(readFileSync(join(clone, 'a.txt'), 'utf8'), 'one\nchanged\nmore\n')
  assert.ok(!existsSync(join(clone, 'b.txt')) && existsSync(join(clone, 'new.txt')))
  // What it says of the rest.
  const [k] = ended.kept
  assert.deepEqual([k.location, k.uncommitted, k.patch, k.notInPatch, k.moreCommits], [dir, 4, patch, ['bin.dat'], 0])
  assert.deepEqual(k.commits.map((c: any) => c.subject), ['work: a'])
  assert.match(k.commits[0].id, /^[0-9a-f]{12}$/, 'a whole id would be masked like a secret: 12 letters of it go out')
  // The run's own record, on the server's disk.
  const record = JSON.parse(readFileSync(COMMAND_FILE, 'utf8')).find((r: any) => r.ids.includes(id))
  assert.deepEqual([record.ended.cause, record.ended.kept[0].patch, record.ended.kept[0].commits[0].subject], ['time_limit', patch, 'work: a'])
  assert.match(record.ended.kept[0].commits[0].id, /^[0-9a-f]{40}$/, 'the whole id is in the record')
  // The copy itself is as it was: nothing was removed, changed or committed by this.
  assert.equal(git(dir, 'status', '--short', '--ignored'), before)
  assert.ok(existsSync(join(dir, 'new.txt')) && existsSync(join(dir, 'ign')))

  const watched = await hypernova(w, ['watch', id])
  assert.equal(watched.code, 11, watched.out)
  assert.match(watched.out, new RegExp(` ended +stopped at its time limit; 4 files uncommitted, kept as ${escaped(patch)}; 1 commit since its start\\n`))
  assert.match(watched.out, / kept +[0-9a-f]{7} work: a\n.* kept +not in the patch: bin\.dat\n$/)
  const status = await hypernova(w, ['status'])
  assert.match(status.out, /Ended with work left uncommitted, kept by the server:\n/)
  assert.match(status.out, new RegExp(`  ${id}  \\d{4}-\\d\\d-\\d\\d \\d\\d:\\d\\d  stopped at its time limit; 4 files uncommitted, kept as ${escaped(patch)}`))
  const json = (await hypernova(w, ['watch', id, '--json'])).out.split('\n').filter(Boolean).map((l) => JSON.parse(l))
  assert.deepEqual(json.find((l) => l.step === 'ended').kept.map((x: any) => [x.uncommitted, x.patch, x.details.length]), [[4, patch, 2]])
})

test('2: stopped, the same is kept and said', async () => {
  const dir = copy()
  const { id, run } = await started(dir)
  work(dir)
  assert.equal((await stop(id)).status, 200)
  const patch = join(KEPT_DIR, run, 'uncommitted.patch')
  const ended = (await steps(id)).ended
  assert.equal(ended.cause, 'closed')
  assert.equal(ended.why, `it was closed; 4 files uncommitted, kept as ${patch}; 1 commit since its start`)
  assert.ok(readFileSync(patch, 'utf8').includes('+++ b/new.txt'))
  assert.deepEqual(ended.kept[0].commits.map((c: any) => c.subject), ['work: a'])
  assert.ok(existsSync(join(dir, 'new.txt')), 'the copy stays')
  assert.match((await hypernova(w, ['watch', id])).out, new RegExp(` ended +it was closed; 4 files uncommitted, kept as ${escaped(patch)}; 1 commit since its start\\n`))
})

test('2: nothing uncommitted says so, and keeps no patch', async () => {
  const dir = copy()
  const { id, run } = await started(dir)
  writeFileSync(join(dir, 'ign'), 'ignored\n')
  assert.equal((await stop(id)).status, 200)
  const ended = (await steps(id)).ended
  assert.equal(ended.why, 'it was closed; nothing uncommitted; no commits since its start')
  assert.deepEqual([ended.kept[0].uncommitted, ended.kept[0].patch, ended.kept[0].commits], [0, null, []])
  assert.ok(!existsSync(join(KEPT_DIR, run)), 'no folder for nothing')
  assert.doesNotMatch((await hypernova(w, ['status'])).out, new RegExp(`${id}.*nothing uncommitted`), 'status lists only what was kept')
  assert.match((await hypernova(w, ['watch', id])).out, / ended +it was closed; nothing uncommitted; no commits since its start\n.* checks +nothing found\n$/)
})

test('2: a copy that isn’t a git repository says it can’t, and is left as it is', async () => {
  const dir = join(place.home, 'plain')
  mkdirSync(dir)
  writeFileSync(join(dir, 'f.txt'), 'x\n')
  const { id, run, endBy } = await started(dir)
  writeFileSync(join(dir, 'g.txt'), 'made in it\n')
  iso.checkTimeLimits(endBy)
  await until('the end', async () => (await steps(id)).ended, { ms: 30_000 })
  const ended = (await steps(id)).ended
  assert.equal(ended.why, 'stopped at its time limit; can’t tell what it left uncommitted: it isn’t a git repository of its own')
  assert.equal(ended.kept[0].cannot, 'it isn’t a git repository of its own')
  assert.deepEqual([ended.kept[0].uncommitted, ended.kept[0].patch, ended.kept[0].commits], [0, null, null])
  assert.ok(!existsSync(join(KEPT_DIR, run)))
  assert.deepEqual(readdirSync(dir).sort(), ['f.txt', 'g.txt'], 'the copy stays')
  const watched = await hypernova(w, ['watch', id])
  assert.equal(watched.code, 11)
  assert.match(watched.out, / ended +stopped at its time limit; can’t tell what it left uncommitted: it isn’t a git repository of its own\n/)
})

test('2: what is kept goes when the run’s record does, with the book of the last fifty', async () => {
  const at = (i: number) => ({ run: `kept${`${i}`.padStart(6, '0')}`, cwd: '/x', reads: [], startedTime: i, endBy: i + 1 })
  const keptRun = (i: number): string => at(i).run
  for (let i = 0; i < 52; i++) {
    noteCommandSession(`k${i}`, at(i))
    mkdirSync(join(KEPT_DIR, keptRun(i)), { recursive: true })
    noteCommandEnd(keptRun(i), { time: i, cause: 'ended', copied: {} })
  }
  assert.ok(!existsSync(join(KEPT_DIR, keptRun(0))), 'the oldest went with its record')
  assert.ok(!existsSync(join(KEPT_DIR, keptRun(1))))
  assert.ok(existsSync(join(KEPT_DIR, keptRun(51))), 'the newest stays')
})
