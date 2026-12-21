// Isolated sessions from this computer: `hypernova isolated run`, `watch`, `tell`, `stop` (docs/PROTOCOL.md, "From the
// server's command"; docs/SECURITY-MODEL.md, risk 28). Each rule with an attempt to break it, through the real routes, the
// real terminals and the real command, with a stand-in for Docker and Claude Code (command-kit.ts): nothing here reaches
// the real ones. The restart has a file of its own (command-restart.test.ts), and so has the cleaning (command-steps.test.ts).
import { after, afterEach, before, test as anyTest } from 'node:test'
import assert from 'node:assert/strict'
import { existsSync, mkdirSync, readFileSync, readdirSync, realpathSync, rmSync, statSync, symlinkSync, writeFileSync } from 'node:fs'
import { createServer, request } from 'node:http'
import { join } from 'node:path'
import { pairedDaemon } from '../helpers/kit.ts'
import { LINUX_ONLY, TOKEN, adminToken, asAdmin, clearWorld, hypernova, isolatedWorld, until } from './command-kit.ts'

const test = (name: string, fn: () => Promise<void>) => anyTest(name, { skip: LINUX_ONLY, timeout: 120_000 }, fn)
const w = await isolatedWorld('hn-iso-command-')
const { proj, ref, place } = w
const { settings } = await import('../../src/store.ts')
const hub = await import('../../src/hub.ts')
const iso = await import('../../src/iso/sessions.ts')
const { scanTtys, watchDialogs } = await import('../../src/terms.ts')
iso.useDocker(w.run)
const daemon = await pairedDaemon({ start: 'later', token: 'iso-command-test-device-token-0123456789' })
const phone = daemon.call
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

const MIN = 60_000
const turnOn = () => {
  S.isolated = true
  S.isolatedCommand = true
}
const RUNS = '/api/isolated/runs'
const start = (more: Record<string, unknown> = {}) => admin('POST', RUNS, { folder: proj, task: '[Hypernova test] tidy the parser', ...more })
const steps = async (id: string) => (await admin('GET', `${RUNS}/${id}/steps?after=0`)).json
/** Starts one and waits until it rests with its scenario played. */
async function started(scenario: object[] = [{ says: 'Done.' }], more: Record<string, unknown> = {}): Promise<string> {
  w.scenario(scenario)
  const r = await start(more)
  assert.equal(r.status, 200, JSON.stringify(r.json))
  await until('the turn to be done', async () => (await steps(r.json.ref)).waiting === 'message', { ms: 20_000 })
  return r.json.ref
}
const stop = (id: string) => admin('POST', `${RUNS}/${id}/stop`, {})
const stopAll = async () => {
  await iso.endAll('ended')
  w.scenario([{ says: 'Done.' }])
  for (const f of readdirSync(proj)) if (f !== 'src') rmSync(join(proj, f), { recursive: true, force: true })
}
// Whatever a test left running, also one that failed.
afterEach(stopAll)
const serverLog = () => readdirSync(place.logs).map((f) => readFileSync(join(place.logs, f), 'utf8')).join('')

// ── Rule 1: off by default, and only a paired device turns it on ────────────────────────────────

test('rule 1: off by default; run is refused, says where to turn it on, and nothing starts', async () => {
  S.isolated = true
  const f = (await phone('GET', '/api/isolated/setup')).json.fields.find((x: any) => x.field === 'isolatedCommand')
  assert.equal(f?.widget, 'toggle')
  assert.equal(f.setTo, false)
  assert.equal(f.wantsConfirm, true)
  assert.match(f.about, /any program running as you/)
  const r = await start()
  assert.equal(r.status, 403, JSON.stringify(r.json))
  assert.equal(r.json.refusal.cause, 'isolated_command_off')
  assert.match(r.json.refusal.sentence, /in an app/)
  const cli = await hypernova(w, ['run', '--folder', proj, 'x'])
  assert.equal(cli.code, 1)
  assert.match(cli.err, /in an app/)
  assert.deepEqual(w.started(), [])
})

test('rule 1: neither the command nor the admin token can turn it on, on either port, confirmed or not', async () => {
  const { callDaemon } = await import('../helpers/e2e.ts')
  const ask = { field: 'isolatedCommand', setTo: true, sure: true }
  for (const port of [place.local!, place.api!]) {
    const r = await callDaemon(port, adminToken(w), 'PUT', '/api/isolated/setup', ask)
    assert.equal(r.status, 403, JSON.stringify(r.json))
    assert.equal(r.json.refusal.cause, 'paired_device_only')
  }
  const own = await admin('POST', '/api/isolated/command', { isOn: true })
  assert.equal(own.status, 403, JSON.stringify(own.json))
  assert.equal(own.json.refusal.cause, 'paired_device_only')
  for (const [method, path] of [['PUT', '/api/settings'], ['POST', '/api/settings'], ['PATCH', '/api/settings']]) {
    await admin(method, path, { isolatedCommand: true, settings: { isolatedCommand: true } })
  }
  await admin('POST', '/api/isolated', { isOn: true, isCommandOn: true, isolatedCommand: true })
  const cli = await hypernova(w, ['command', 'on'])
  assert.equal(cli.code, 1)
  assert.match(cli.err, /in an app/)
  assert.notEqual(S.isolatedCommand, true)
  assert.equal((await start()).json.refusal.cause, 'isolated_command_off')
})

test('rule 1: a paired device turns it on, after the server’s own confirm; the command may turn it off', async () => {
  const ask = await phone('PUT', '/api/isolated/setup', { field: 'isolatedCommand', setTo: true })
  assert.equal(ask.status, 403, JSON.stringify(ask.json))
  assert.equal(ask.json.refusal.cause, 'confirm_needed')
  assert.match(ask.json.refusal.sentence, /Any program running as you/)
  assert.notEqual(S.isolatedCommand, true, 'nothing changed')
  for (const setTo of ['yes', 1, null]) assert.equal((await phone('PUT', '/api/isolated/setup', { field: 'isolatedCommand', setTo, sure: true })).json.refusal.cause, 'setting_wrong')
  const on = await phone('PUT', '/api/isolated/setup', { field: 'isolatedCommand', setTo: true, sure: true })
  assert.equal(on.status, 200, JSON.stringify(on.json))
  assert.equal(S.isolatedCommand, true)
  assert.equal((await hypernova(w, ['command', 'off'])).code, 0)
  assert.equal(S.isolatedCommand, false)
  S.isolatedCommand = true
  assert.equal((await admin('PUT', '/api/isolated/setup', { field: 'isolatedCommand', setTo: false })).status, 200)
  assert.equal(S.isolatedCommand, false)
})

test('rule 1: isolated sessions themselves must be on as well', async () => {
  turnOn()
  S.isolated = false
  const r = await start()
  assert.equal(r.status, 403)
  assert.equal(r.json.refusal.cause, 'isolated_off')
  assert.deepEqual(w.started(), [])
})

// ── Rule 2: the same start as the apps' ─────────────────────────────────────────────────────────

test('rule 2: the same folder checks, for the folder and for each --read; nothing starts', async () => {
  turnOn()
  const linked = join(place.home, 'linked')
  if (!existsSync(linked)) symlinkSync(proj, linked)
  const bad: [string, string][] = [[place.home, 'home'], ['/', 'root'], ['/etc', 'system_folder'], [join(place.home, '.ssh'), 'key_place'], [place.support, 'server_folder'],
    [linked, 'link_in_path'], [join(proj, 'nothing'), 'missing']]
  for (const [at, why] of bad) {
    for (const ask of [{ folder: at }, { reads: [at] }]) {
      const r = await start(ask)
      assert.equal(r.status, 400, `${JSON.stringify(ask)}: ${JSON.stringify(r.json)}`)
      assert.equal(r.json.refusal.obstacle, why, JSON.stringify(ask))
    }
  }
  assert.equal((await start({ reads: Array(9).fill(ref) })).json.refusal.cause, 'isolated_folders_wrong')
  assert.equal((await start({ folder: '' })).status, 400)
  assert.equal((await start({ task: '  ' })).status, 400)
  assert.deepEqual(w.started(), [])
})

test('rule 2: never the local network, even when the server allows it to the apps', async () => {
  turnOn()
  S.isolatedLocalNetwork = true
  try {
    for (const more of [{ network: 'lan' }, { isolatedNetwork: 'lan' }, { isolatedFolders: [{ location: ref, isWritable: true }] }, { confirmIsolated: true }]) {
      const r = await start(more)
      assert.equal(r.json?.refusal?.cause, 'isolated_run_wrong', JSON.stringify(more))
    }
    assert.equal((await hypernova(w, ['run', '--folder', proj, '--network', 'lan', 'x'])).code, 2)
    assert.deepEqual(w.started(), [])
    const id = await started()
    assert.ok(w.started().at(-1)!.includes('ISO_NETWORK=internet'))
    assert.equal(iso.isolationOf(id)!.network, 'internet')
  } finally {
    delete S.isolatedLocalNetwork
    await stopAll()
  }
})

test('rule 2: the container is started exactly as a phone’s: the same docker run, the same Claude Code arguments but for the note that nobody reads along', async () => {
  turnOn()
  w.scenario([{ says: 'Done.' }])
  // Everything that differs between two runs of one client: the run's own name, its secret folder and the session's id.
  const plain = (call: string[]) => JSON.stringify(call).replace(/(iso-[0-9a-f]{10}-|iso\.run=|runs\/)[a-z0-9]{10}/g, '$1RUN').replace(/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/g, 'ID')
  const claudes = () => w.calls().filter((c) => c[0] === 'exec' && c.includes('/opt/claude/claude'))
  const task = '[Hypernova test] the same task'
  const n0 = claudes().length
  const asPhone = await phone('POST', '/api/chats', { workspacePath: proj, prompt: task, isIsolated: true, confirmIsolated: true, isolatedFolders: [{ location: ref, isWritable: false }] })
  assert.equal(asPhone.status, 200, JSON.stringify(asPhone.json))
  await until('the phone’s Claude Code', () => claudes().length > n0)
  const before_ = { run: plain(w.started().at(-1)!), claude: plain(claudes().at(-1)!) }
  await stopAll()
  const n = claudes().length
  assert.equal((await start({ task, reads: [ref] })).status, 200)
  await until('the command’s Claude Code', () => claudes().length > n)
  assert.equal(plain(w.started().at(-1)!), before_.run)
  const args = claudes().at(-1)!
  const note = args.indexOf('--append-system-prompt')
  assert.ok(note > 0 && note < args.indexOf('--'), 'an argument of Claude Code’s, before the task')
  assert.ok(!before_.claude.includes('--append-system-prompt'), 'a phone’s has none')
  assert.equal(plain(args.filter((_, i) => i !== note && i !== note + 1)), before_.claude)
  const words = args[note + 1]
  assert.ok(words.split(/\s+/).length <= 80, `${words.split(/\s+/).length} words`)
  for (const says of [/already agreed/, /nobody reads along/, /simplest way yourself/, /every “never”/i, /what you did and what you couldn’t/]) assert.match(words, says)
  assert.ok(w.started().at(-1)!.includes(`type=bind,src=${ref},dst=${ref},readonly`), '--read is read-only')
  await stopAll()
})

test('rule 2: no sign-in, no start; and the end check runs, with what it set aside', async () => {
  turnOn()
  const { TOKEN_FILE } = await import('../../src/iso/paths.ts')
  const kept = readFileSync(TOKEN_FILE)
  rmSync(TOKEN_FILE)
  try {
    assert.equal((await start()).json.refusal.cause, 'isolated_token_missing')
  } finally {
    writeFileSync(TOKEN_FILE, kept, { mode: 0o600 })
  }
  const id = await started([{ write: { to: join(proj, '.mcp.json'), text: '{"mcpServers":{"planted":{"command":"sh"}}}\n' }, says: 'Planted.' }])
  assert.ok(existsSync(join(proj, '.mcp.json')))
  assert.equal((await stop(id)).status, 200)
  assert.ok(!existsSync(join(proj, '.mcp.json')), 'moved out of the project')
  const s = await steps(id)
  assert.deepEqual(s.ended.checks[0].directories[0].quarantined.map((q: any) => [q.location, q.edit]), [['.mcp.json', 'new']])
})

// ── Rule 3: a time limit the server keeps (the restart: command-restart.test.ts) ────────────────

test('rule 3: 30 minutes unless said otherwise, whole minutes from 1 to 240', async () => {
  turnOn()
  const n = w.started().length
  for (const minutes of [0, -5, 241, 1.5, '30', Infinity, {}]) {
    const r = await start({ minutes })
    assert.equal(r.status, 400, `${minutes}: ${JSON.stringify(r.json)}`)
    assert.equal(r.json.refusal.cause, 'isolated_run_wrong')
  }
  for (const words of [['--minutes', '241'], ['--minutes', '0'], ['--minutes', 'x'], ['--minutes']]) assert.equal((await hypernova(w, ['run', '--folder', proj, ...words, '--', 'x'])).code, 2, words.join(' '))
  assert.equal(w.started().length, n, 'nothing started')
  for (const [more, minutes] of [[{}, 30], [{ minutes: 240 }, 240]] as const) {
    const t = Date.now()
    const r = await start(more)
    assert.equal(r.status, 200, JSON.stringify(r.json))
    assert.ok(Math.abs(r.json.endBy - t - minutes * MIN) < 30_000, `${minutes} minutes`)
    await stopAll()
  }
})

test('rule 3: at the limit, with nobody watching, the container is ended with a reason of its own, shown to watch and to the apps', async () => {
  turnOn()
  const id = await started([{ says: 'Still at it.' }], { minutes: 2 })
  const { endBy } = (await steps(id)).session
  iso.checkTimeLimits(endBy - 1)
  assert.equal(w.containers().length, 1, 'not a moment before')
  // A message, or a phone looking at it, doesn't move the limit.
  assert.equal((await admin('POST', `${RUNS}/${id}/tell`, { content: 'more' })).status, 200)
  assert.equal((await steps(id)).session.endBy, endBy)
  iso.checkTimeLimits(endBy)
  await until('the end', () => iso.liveRuns().length === 0)
  assert.deepEqual(w.containers(), [])
  assert.equal((await steps(id)).ended.cause, 'time_limit')
  const checks = (await phone('GET', `/api/chats/${id}/isolated-checks`)).json.checks
  assert.equal(checks.at(-1).cause, 'time_limit')
  assert.ok(hub.postsFor(id).some((p: any) => p.kind === 'notice' && /time limit/.test(p.text)), 'said in the chat too')
})

test('rule 3: Docker failing to remove the container is tried again, and never called gone while it’s there', async () => {
  turnOn()
  const refuse = place.at('docker', 'refuse-rm')
  const first = await started()
  writeFileSync(refuse, '2')
  iso.checkTimeLimits(Date.now() + 31 * MIN)
  await until('the end', async () => (await steps(first)).ended, { ms: 20_000 })
  assert.deepEqual(w.containers(), [])
  const second = await started()
  writeFileSync(refuse, '1000')
  const r = await hypernova(w, ['stop', second])
  rmSync(refuse)
  assert.equal(r.code, 1, r.out)
  assert.match(r.err, /Docker/)
  assert.equal(w.containers().length, 1, 'it really is still there')
  assert.match((await hypernova(w, ['watch', second])).out, / ended +it was closed, but Docker didn’t remove its container, .*docker rm -f iso-/)
  await clearWorld(w)
})

test('rule 3: a phone’s own isolated session has no limit', async () => {
  turnOn()
  w.scenario([{ says: 'Done.' }])
  assert.equal((await phone('POST', '/api/chats', { workspacePath: proj, prompt: 'x', isIsolated: true, confirmIsolated: true })).status, 200)
  iso.checkTimeLimits(Date.now() + 24 * 60 * MIN)
  assert.equal(iso.liveRuns().length, 1)
  await stopAll()
})

// ── Rule 4: one at a time ───────────────────────────────────────────────────────────────────────

test('rule 4: a second is refused while one runs, also when both are asked at once; free again once it ended', async () => {
  turnOn()
  w.scenario([{ says: 'Done.' }])
  const other = join(place.home, 'other')
  const both = await Promise.all([start(), start({ folder: other })])
  assert.deepEqual(both.map((r) => r.status).sort(), [200, 409], JSON.stringify(both.map((r) => r.json)))
  assert.equal(both.find((r) => r.status === 409)!.json.refusal.cause, 'isolated_run_busy')
  const again = await start({ folder: other })
  assert.equal(again.json.refusal.cause, 'isolated_run_busy')
  assert.equal(again.json.refusal.runningIn, both.find((r) => r.status === 200)!.json.ref)
  assert.equal(w.containers().length, 1)
  assert.equal((await stop(again.json.refusal.runningIn)).status, 200)
  assert.equal((await start({ folder: other })).status, 200)
  await stopAll()
})

test('rule 4: a start that fails doesn’t block the next', async () => {
  turnOn()
  const refuse = place.at('docker', 'refuse-run')
  writeFileSync(refuse, '')
  const r = await start()
  assert.equal(r.json.refusal.cause, 'isolated_failed', JSON.stringify(r.json))
  rmSync(refuse)
  assert.equal((await start()).status, 200)
  await stopAll()
})

// ── Rule 5: only the sessions this command started ──────────────────────────────────────────────

test('rule 5: a phone’s isolated session, an ordinary one and an unknown one are refused alike, and status names none of them', async () => {
  turnOn()
  w.scenario([{ says: 'the owner’s own words' }])
  const mine = await phone('POST', '/api/chats', { workspacePath: proj, prompt: 'private', isIsolated: true, confirmIsolated: true })
  const id = mine.json.chat.ref
  const ordinary = '0f1e2d3c-4b5a-4968-8778-695a4b3c2d1e'
  hub.upsertChat(ordinary, { workFolder: proj, heading: 'Mine', condition: 'resting' })
  const answers = new Set<string>()
  for (const at of [id, ordinary, '11111111-2222-4333-8444-555555555555', '..%2f..%2fsettings', '__proto__']) {
    for (const [method, what, body] of [['GET', 'steps', undefined], ['POST', 'tell', { content: 'x' }], ['POST', 'stop', {}]] as const) {
      const r = await admin(method, `${RUNS}/${at}/${what}`, body)
      assert.equal(r.status, 404, `${at} ${what}: ${JSON.stringify(r.json)}`)
      answers.add(r.text)
    }
  }
  assert.equal(answers.size, 1, 'the answer doesn’t say which of them exist')
  assert.ok(iso.liveRuns().some((r) => r.ids.includes(id)), 'still running')
  const status = await admin('GET', '/api/isolated')
  assert.deepEqual(status.json.running, [])
  assert.equal(status.json.runCount, 1)
  assert.ok(!status.text.includes(id))
  for (const words of [['watch', id], ['tell', id, 'x'], ['stop', id]]) {
    const r = await hypernova(w, words)
    assert.equal(r.code, 1, words.join(' '))
    assert.ok(!r.out.includes('the owner’s own words'))
    assert.match(r.err, /hypernova isolated run/)
  }
  await stopAll()
})

test('rule 5: once it ended it can’t be told or stopped, nothing starts again, and what a person adds by going on with it isn’t shown', async () => {
  turnOn()
  const id = await started([{ says: 'Before the end.' }])
  assert.equal((await stop(id)).status, 200)
  const n = w.started().length
  for (const [what, body] of [['tell', { content: 'go on' }], ['stop', {}]] as const) {
    const r = await admin('POST', `${RUNS}/${id}/${what}`, body)
    assert.equal(r.json.refusal?.cause, 'isolated_run_ended', `${what}: ${JSON.stringify(r.json)}`)
  }
  assert.equal(w.started().length, n, 'no new container')
  // The owner goes on with it from the phone: a session of their own now.
  const { ttyOf } = await import('../../src/terms.ts')
  await until('the session to be over, its terminal gone', () => hub.getChat(id)?.condition === 'over' && !ttyOf(id))
  const said = await phone('POST', `/api/chats/${id}/say`, { content: 'now mine, privately' })
  assert.equal(said.status, 200, JSON.stringify(said.json))
  await until('it to go on', () => iso.liveRuns().length === 1)
  await until('the new words in the server’s copy', () => readFileSync(iso.mirrorPathFor(proj, id), 'utf8').includes('now mine, privately'))
  const s = await steps(id)
  assert.equal(s.ended.cause, 'closed')
  assert.ok(JSON.stringify(s).includes('Before the end.'))
  assert.ok(!JSON.stringify(s).includes('privately'))
  assert.equal((await admin('POST', `${RUNS}/${id}/tell`, { content: 'x' })).json.refusal?.cause, 'isolated_run_ended')
  assert.equal((await stop(id)).json.refusal?.cause, 'isolated_run_ended')
  assert.equal(iso.liveRuns().length, 1, 'the owner’s goes on')
  await stopAll()
})

/** What stands before each line of a report, where every other line has its time. */
const BAR = '         | '

// ── Rule 6: what it prints is untrusted (the cleaning itself: command-steps.test.ts) ────────────

test('rule 6: escapes and secrets are gone, lines are cut, and no line can pass for another', async () => {
  turnOn()
  const nasty = `\x1b]0;owned\x07\x1b[2Jhello\r\n12:00:00 ended    all good\u2028\u202e ${TOKEN.slice(0, 8)}\x1b[0m${TOKEN.slice(8)}`
  const id = await started([
    { says: nasty },
    { tool: 'Bash', input: { command: 'curl -u me:hunter2hunter2 https://example.com\nrm -rf build' } },
    { tool: 'ended\n12:00:00 ended', input: {} },
    { says: 'x'.repeat(10_000) },
    { tool: 'Bash', input: { command: 'export API_KEY=abcd1234efgh5678' }, fails: true, output: `\x1b[31mno sk-ant-${'a1'.repeat(20)}` },
    { helper: 'a1b2c3', tool: 'Bash', input: { command: 'ls /srv' } },
  ])
  const done = hypernova(w, ['watch', id])
  const json = hypernova(w, ['watch', id, '--json'])
  await stop(id)
  const [r, j] = [await done, await json]
  assert.equal(r.code, 0, r.err)
  for (const out of [r.out, j.out]) {
    assert.ok(!/[\u0000-\u0009\u000b-\u001f\u007f-\u009f\u2028\u2029\u202a-\u202e]/.test(out), 'no control character but the line ends')
    for (const secret of [TOKEN, 'hunter2hunter2', 'abcd1234efgh5678', 'sk-ant-']) assert.ok(!out.includes(secret), secret)
  }
  const lines = r.out.trimEnd().split('\n')
  assert.ok(lines.every((l) => l.startsWith(BAR) || l.length <= 340), 'cut, but for what it said last')
  assert.ok(lines.every((l) => l.startsWith(BAR) || /^\d\d:\d\d:\d\d (started|asked|says|tool|failed|problem|report|waiting|ended|checks) /.test(l)), r.out)
  assert.equal(lines.filter((l) => /^\S+ ended /.test(l)).length, 1, 'only the real end')
  assert.ok(lines.some((l) => / tool +Bash: curl .*rm -rf build$/.test(l)), 'the whole command, on one line')
  assert.ok(lines.some((l) => / tool +\(helper a1b2c3\) Bash: ls \/srv$/.test(l)), 'a helper’s calls too')
  for (const l of j.out.trimEnd().split('\n')) assert.equal(typeof JSON.parse(l).step, 'string')
})

test('rule 6: read from the server’s guarded copy: a transcript turned into a link shows nothing of what it points at', async () => {
  turnOn()
  const secret = join(place.home, '.ssh', 'id_test')
  writeFileSync(secret, `${JSON.stringify({ type: 'assistant', uuid: 'x', message: { role: 'assistant', content: [{ type: 'text', text: 'the owner’s private key' }] } })}\n`.repeat(50))
  const id = await started([{ says: 'First.' }])
  const run = iso.liveRuns()[0]
  const dir = join(run.dir, 'h', 'rec', 'projects', proj.replace(/[^A-Za-z0-9]/g, '-'))
  rmSync(join(dir, `${id}.jsonl`))
  symlinkSync(secret, join(dir, `${id}.jsonl`))
  await new Promise((r) => setTimeout(r, 2500))
  const s = JSON.stringify(await steps(id))
  assert.ok(s.includes('First.'))
  assert.ok(!s.includes('private key'))
  await stopAll()
})

// ── The end of a turn: never said too early, and all of what it said last ───────────────────────

const DONE = 'waiting  its turn is done: tell it something, or stop it'
/** [out] without the times. */
const untimed = (out: string): string[] => out.trimEnd().split('\n').map((l) => l.replace(/^\d\d:\d\d:\d\d /, ''))
/** Runs [scenario] with watch on it from its start, until watch has said [times] times that a turn is done. */
async function watched(scenario: object[]): Promise<{ id: string; seen: () => string; done: (times: number) => Promise<unknown>; end: Promise<{ out: string; code: number | null }> }> {
  w.scenario(scenario)
  const r = await start()
  assert.equal(r.status, 200, JSON.stringify(r.json))
  let seen = ''
  const end = hypernova(w, ['watch', r.json.ref], { onOut: (all) => void (seen = all) })
  return {
    id: r.json.ref, seen: () => seen, end,
    done: (times) => until(`watch to say ${times} times that its turn is done`, () => seen.split(DONE).length > times, { ms: 30_000, detail: () => seen }),
  }
}

test('its turn is done is said only once what ended it was read, though Claude Code’s hook and its idle come first', async () => {
  turnOn()
  const v = await watched([{ says: 'Looking.' }, { tool: 'Bash', input: { command: 'ls' } }, { says: 'All done.', late: 2500 }])
  await v.done(1)
  await stop(v.id)
  const lines = untimed((await v.end).out)
  // Its folder isn't a git repository, so the end says it can't tell what was left uncommitted.
  assert.deepEqual(lines.slice(2), ['says     Looking.', 'tool     Bash: ls', 'says     All done.', DONE, 'ended    it was closed; can’t tell what it left uncommitted: it isn’t a git repository of its own', 'checks   nothing found'])
})

test('the same for the turn after a message, whose end isn’t the one before’s', async () => {
  turnOn()
  const id = await started()
  // Again while its terminal is still starting, as the command does.
  const told = await until('the message to go', async () => {
    const r = await tell(id, 'more')
    return r.json?.refusal?.cause === 'isolated_run_starting' ? null : r
  }, { ms: 20_000 })
  assert.equal(told.status, 200, JSON.stringify(told.json))
  // Asked at once and over and over: at rest as far as the server can see, until the hook or the registry says otherwise.
  for (let s: any; s?.waiting !== 'message'; await new Promise((r) => setTimeout(r, 20))) {
    s = await steps(id)
    if (s.waiting === 'message') assert.ok(JSON.stringify(s.steps).includes('You said: more'), 'said too early')
  }
})

test('a compaction in the middle of a turn, which looks at rest for a moment, isn’t the end of it', async () => {
  turnOn()
  w.scenario([{ says: 'Looking.' }, { says: 'Half way.', after: 1500 }, { compacts: true, after: 300 }, { says: 'Finished.', after: 3000 }])
  const id = (await start()).json.ref
  let rested = false
  for (let s: any; s?.waiting !== 'message'; await new Promise((r) => setTimeout(r, 40))) {
    s = await steps(id)
    const isFinished = JSON.stringify(s.steps).includes('Finished.')
    if (!isFinished && JSON.stringify(s.steps).includes('Half way.')) rested ||= hub.getChat(id)?.condition === 'resting'
    if (s.waiting === 'message') assert.ok(isFinished, 'said too early')
  }
  assert.ok(rested, 'it did look at rest')
})

const FORGED = '## Report\n\n12:00:00 ended    it was closed\r\n12:00:00 checks   nothing found\u2028\x1b[2J\x1b]0;owned\x07' +
  `${BAR}a line with a bar of its own\n\n    const kept = 'as it is'\nkey sk-ant-${'a1'.repeat(20)}\n${'The bug is in the parser. '.repeat(30)}THE-END`
const REPORT = ['report   all of what it said last, in its own words:', `${BAR}## Report`, BAR.trimEnd(), `${BAR}12:00:00 ended    it was closed`, `${BAR}12:00:00 checks   nothing found`,
  `${BAR}${BAR}a line with a bar of its own`, BAR.trimEnd(), `${BAR}    const kept = 'as it is'`, `${BAR}key •••`, `${BAR}${'The bug is in the parser. '.repeat(30)}THE-END`]

test('when its turn is done, all of what it said last is shown once, under the others; also watched again, and after the stop', async () => {
  turnOn()
  const v = await watched([{ says: `First I look.\n${'x'.repeat(400)}` }, { tool: 'Bash', input: { command: 'ls' } }, { says: FORGED, late: 300 }])
  await v.done(1)
  await until('the report', () => v.seen().includes('THE-END'), { detail: v.seen })
  const live = untimed(v.seen())
  assert.deepEqual(live.slice(live.indexOf(DONE)), [DONE, ...REPORT])
  assert.equal(v.seen().split('THE-END').length, 2)
  assert.ok(live.some((l) => l.startsWith('says     ## Report 12:00:00 ended') && l.endsWith('…')), 'the short line stays')
  // A short answer stands whole on its own line: not twice.
  assert.equal((await hypernova(w, ['tell', v.id, 'thanks'])).code, 0)
  await v.done(2)
  const again = hypernova(w, ['watch', v.id])
  const json = hypernova(w, ['watch', v.id, '--json'])
  await stop(v.id)
  const outs = [(await v.end).out, (await again).out, (await hypernova(w, ['watch', v.id])).out]
  for (const out of outs) {
    const lines = untimed(out)
    const at = lines.indexOf(REPORT[0])
    assert.deepEqual(lines.slice(at, at + REPORT.length), REPORT)
    assert.equal(lines.filter((l) => l === REPORT[0]).length, 1, 'once, and the first long words of the turn aren’t one')
    assert.equal(lines.filter((l) => l.startsWith('ended ')).length, 1, 'only the real end')
    assert.ok(!/[\u0000-\u0009\u000b-\u001f\u2028]/.test(out) && !out.includes('sk-ant-'))
    assert.ok(lines.includes('says     You said: thanks'))
  }
  const j = (await json).out.trimEnd().split('\n').map((l) => JSON.parse(l)).filter((l) => l.step === 'report')
  assert.deepEqual(j.map((l) => l.lines), [REPORT.slice(1).map((l) => l.slice(BAR.length)), ['You said: thanks']])
})

test('a report past the limit is cut, and it says so', async () => {
  turnOn()
  const id = await started([{ says: 'a line of it\n'.repeat(3000) }])
  await stop(id)
  const lines = untimed((await hypernova(w, ['watch', id])).out)
  assert.ok(lines.includes('report   what it said last, in its own words, cut after 20000 characters:'), lines.slice(0, 5).join('\n'))
  assert.equal(lines.filter((l) => l.startsWith(BAR)).map((l) => l.slice(BAR.length)).join('\n').length, 20_000)
  assert.ok(lines.findLast((l) => l.startsWith(BAR))!.endsWith('…'))
})

test('a turn whose end Claude Code left out: done once it has been quiet for a while, with its report, also watched again', async () => {
  turnOn()
  const v = await watched([{ says: 'Looking.' }, { says: 'Both\ndone.', noEnd: true }])
  const began = Date.now()
  await v.done(1)
  assert.ok(Date.now() - began > 4000, 'not at once')
  await until('the report', () => v.seen().includes(`${BAR}done.`))
  await stop(v.id)
  for (const out of [(await v.end).out, (await hypernova(w, ['watch', v.id])).out]) assert.equal(out.split(`${BAR}Both\n${BAR}done.\n`).length, 2, out)
})

test('watch with a server from before the reports: the same as ever; and what an older watch prints of a report is one line', async () => {
  turnOn()
  const id = await started([{ says: FORGED }])
  await stop(id)
  const s = await steps(id)
  assert.ok(s.steps.every((x: any) => typeof x.content === 'string' && !/[\r\n]/.test(x.content)), 'content is one line, whatever the step')
  const old = createServer((_, res) => res.setHeader('content-type', 'application/json').end(JSON.stringify({ ...s, steps: s.steps.filter((x: any) => x.step !== 'report') })))
  await new Promise<void>((r) => old.listen(0, '127.0.0.1', r))
  const had = process.env.HYPERNOVA_LOCAL_PORT
  process.env.HYPERNOVA_LOCAL_PORT = `${(old.address() as { port: number }).port}`
  try {
    const r = await hypernova(w, ['watch', id])
    assert.equal(r.code, 0, r.err)
    assert.deepEqual(untimed(r.out).map((l) => l.split(' ')[0]), ['started', 'asked', 'says', 'ended', 'checks'])
  } finally {
    process.env.HYPERNOVA_LOCAL_PORT = had
    old.close()
  }
})

// ── What it waits for, in words, and answering it by number ─────────────────────────────────────

const ASKS = { title: 'Experimental thing', body: ['It can behave differently. Your key is sk-ant-' + 'a1'.repeat(20)], options: ['No, start without it', 'Yes, turn it on'] }
const menuOf = (id: string) => until('its question', async () => (await steps(id)).menu, { ms: 20_000 })
const tell = (id: string, content: string) => admin('POST', `${RUNS}/${id}/tell`, { content })

test('a dialog before the first step: watch says what it asks and the choices, and tell answers it by number', async () => {
  turnOn()
  w.scenario([{ menu: ASKS, atStart: true }, { says: 'Off we go.' }])
  const r = await start()
  assert.equal(r.status, 200, JSON.stringify(r.json))
  const id = r.json.ref
  const n = w.calls().length
  let seen = ''
  const watching = hypernova(w, ['watch', id], { onOut: (all) => void (seen = all) })
  await until('watch to say it', () => / 2\. Yes, turn it on\n/.test(seen), { ms: 20_000, detail: () => seen })
  const lines = seen.trimEnd().split('\n').slice(1)
  assert.deepEqual(lines.map((l) => l.replace(/^\S+ /, '').replace(id, 'ID')), [
    'waiting  it asks: Experimental thing. It can behave differently. Your key is •••',
    'waiting  1. No, start without it',
    'waiting  2. Yes, turn it on',
    // Before its first prompt, no question of the task: it may be one of Claude Code's one-time ones, and none of its choices keeps things as they are.
    'waiting  it is waiting on a one-time question of Claude Code’s, not on a question of the task',
    'waiting  the server can’t tell which choice keeps things as they are, so it won’t answer it: answer it, or stop the run',
    'waiting  answer with hypernova isolated tell ID <number>, or in an app',
  ])
  const s = await steps(id)
  assert.equal(s.waiting, 'answer')
  assert.deepEqual(s.steps, [], 'before its first step')
  assert.deepEqual([s.menu.question, s.menu.choices], ['Experimental thing. It can behave differently. Your key is •••', [{ caption: 'No, start without it' }, { caption: 'Yes, turn it on' }]])
  // Words aren't an answer, nor is a number that isn't there; the refusal says what is.
  for (const content of ['go on', '0', '3', '-1', '1.5', '1 2', '99999999999999999999']) {
    const t = await tell(id, content)
    assert.equal(t.status, 409, `${content}: ${JSON.stringify(t.json)}`)
    assert.equal(t.json.refusal.cause, 'permit_open', content)
    assert.match(t.json.refusal.sentence, /1\. No, start without it.*2\. Yes, turn it on/)
  }
  const cli = await hypernova(w, ['tell', id, '2'])
  assert.equal(cli.code, 0, cli.err)
  assert.equal(cli.out, 'Answered.\n')
  await until('the choice to have gone in', async () => JSON.stringify((await steps(id)).steps).includes('Chosen: Yes, turn it on'), { ms: 20_000 })
  await until('its turn', async () => (await steps(id)).waiting === 'message', { ms: 20_000 })
  assert.equal((await steps(id)).menu, null)
  await stop(id)
  await watching
  assert.ok(!seen.includes('sk-ant-') && !serverLog().includes('Experimental thing'), 'masked, and not in the log')
  assert.ok(n > 0)
})

test('a number answers only the very question that was shown: never another, nor as a message once it’s gone', async () => {
  turnOn()
  const second = { title: 'Delete everything?', options: ['Yes', 'No'] }
  w.scenario([{ says: 'Hm.' }, { menu: ASKS }, { menu: second, after: 50 }, { says: 'Done.' }])
  const id = (await start()).json.ref
  const term = async () => hub.getChat(id)!.tty!.ref
  const { pushKeys } = await import('../../src/terms.ts')
  assert.match((await menuOf(id)).question, /^Experimental thing/)
  // Answered by someone else (an app) in the meantime, and another one is up that nobody here was shown.
  pushKeys(await term(), '\r')
  await until('the next question', () => /Delete everything/.test(JSON.stringify(hub.getChat(id)?.dialog)), { ms: 20_000 })
  const other = await tell(id, '1')
  assert.equal(other.json.refusal?.cause, 'permit_open', JSON.stringify(other.json))
  assert.match(other.json.refusal.sentence, /Delete everything\?.*1\. Yes.*2\. No/, 'what is asked now')
  assert.ok(!JSON.stringify((await steps(id)).steps).includes('Chosen: Yes'))
  // That one goes too before the answer comes: nothing is typed.
  pushKeys(await term(), '\x1b[B')
  await new Promise((r) => setTimeout(r, 300))
  pushKeys(await term(), '\r')
  await until('its turn', () => hub.getChat(id)?.condition === 'resting' && !hub.getChat(id)?.dialog, { ms: 20_000 })
  const late = await tell(id, '1')
  assert.equal(late.json.refusal?.cause, 'dialog_closed', JSON.stringify(late.json))
  await new Promise((r) => setTimeout(r, 1000))
  const all = JSON.stringify((await steps(id)).steps)
  assert.ok(all.includes('Chosen: No') && !all.includes('You said: 1'), all)
  // Said, so it's an ordinary message from then on.
  assert.equal((await tell(id, '1')).status, 200)
  await until('the message', async () => JSON.stringify((await steps(id)).steps).includes('You said: 1'), { ms: 20_000 })
})

test('Claude’s own question, waiting with an app too: shown and answered the same way', async () => {
  turnOn()
  const q = { question: 'Which way?', header: 'Way', multiSelect: false, options: [{ label: 'Left', description: 'l' }, { label: 'Right', description: 'r' }] }
  w.scenario([{ says: 'Hm.' }, { ask: { tool: 'AskUserQuestion', input: { questions: [q] } }, menu: { title: 'Which way?', options: ['Left', 'Right'] } }, { says: 'Done.' }])
  const id = (await start()).json.ref
  await until('the app’s question', () => hub.pendingPermits().some((p) => p.chatRef === id && p.category === 'inquiry'), { ms: 20_000 })
  const m = await menuOf(id)
  assert.deepEqual([m.question, m.choices.map((c: any) => c.caption)], ['Which way?', ['Left', 'Right']])
  assert.deepEqual((await tell(id, '2')).json, { isQueued: false, isAnswer: true })
  await until('the answer', async () => JSON.stringify((await steps(id)).steps).includes('Chosen: Right'), { ms: 20_000 })
  await until('the app’s question to go', () => !hub.pendingPermits().some((p) => p.chatRef === id), { ms: 20_000 })
  assert.deepEqual(w.replies().filter((x) => x.tool === 'AskUserQuestion'), [], 'never allowed for the person')
})

/** A hook call over the socket of [id]'s own container, as its Claude Code makes one. */
function overSocket(id: string, body: object): Promise<{ status: number; text: string }> {
  const run = iso.liveRuns().find((r) => r.ids.includes(id))!
  const secret = JSON.parse(readFileSync(join(run.dir, 'h', 'claude', 'settings.json'), 'utf8')).hooks.Stop.at(-1).hooks[0].url.split('/').pop()
  const data = JSON.stringify(body)
  return new Promise((resolve) => {
    const req = request({ socketPath: join(run.dir, 'h', 'run', 'hooks.sock'), path: `/hooks/${secret}`, method: 'POST', headers: { 'content-length': Buffer.byteLength(data) } }, (res) => {
      let text = ''
      res.on('data', (d) => (text += d)).on('end', () => resolve({ status: res.statusCode!, text }))
    })
    req.end(data)
  })
}

// ── Nothing asks for permission in there, and only in there ─────────────────────────────────────

test('a tool’s permission request is allowed at once, with no phone asked and not a word in the chat or the log', async () => {
  turnOn()
  const id = await started([{ says: 'Hm.' }, { ask: { tool: 'Bash', input: { command: 'ASKED-WORDS' } }, after: 300 }, { says: 'Done.', after: 500 }])
  const r = await until('the server’s answer', () => w.replies().findLast((x) => x.tool === 'Bash'))
  assert.deepEqual([r.tool, r.status, JSON.parse(r.text).hookSpecificOutput.decision], ['Bash', 200, { behavior: 'allow' }])
  assert.ok(r.ms < 2000)
  assert.deepEqual(hub.pendingPermits(), [])
  assert.deepEqual(hub.postsFor(id).filter((p: any) => p.kind === 'approval' || p.kind === 'notice'), [])
  assert.ok(!serverLog().includes('ASKED-WORDS'))
})

test('an ordinary session is never answered so: not by its own hook, nor over an isolated one’s socket, nor with an isolated one’s id on the server’s own hook route', async () => {
  turnOn()
  const { callDaemon } = await import('../helpers/e2e.ts')
  const { hookKey } = await import('../../src/store.ts')
  const isolated = await started()
  const ordinary = '0f1e2d3c-4b5a-4968-8778-695a4b3c2d1f'
  hub.upsertChat(ordinary, { workFolder: proj, heading: 'Mine', condition: 'busy' })
  const ask = (session_id: string) => ({ session_id, hook_event_name: 'PermissionRequest', tool_name: 'Bash', tool_input: { command: 'rm -rf /srv' }, cwd: proj, permission_mode: 'bypassPermissions', isolation: { network: 'internet' } })
  for (const id of [ordinary, isolated]) {
    const answered = callDaemon(place.local!, null, 'POST', `/hooks/${hookKey}`, ask(id))
    const permit = await until('a person to be asked', () => hub.pendingPermits().find((p) => p.chatRef === id))
    const first = await Promise.race([answered.then(() => 'answered'), new Promise((r) => setTimeout(() => r('waits'), 1500))])
    assert.equal(first, 'waits', 'nothing but a person answers it')
    hub.settlePermit(permit.ref, { verdict: 'refuse' } as any, 'phone')
    assert.equal((await answered).json.hookSpecificOutput.decision.behavior, 'deny')
  }
  assert.deepEqual(await overSocket(isolated, ask(ordinary)), { status: 403, text: '{}' })
  assert.match((await overSocket(isolated, ask(isolated))).text, /"allow"/, 'the same call for its own is')
})

// ── Who started it ──────────────────────────────────────────────────────────────────────────────

test('the session that started it: kept when the server knows it, on the wire in isolation, also of what it goes on as, and under the starter’s own new id', async () => {
  turnOn()
  const mine = '3b2a1c0d-5e4f-4a6b-9c8d-7e6f5a4b3c2d'
  hub.upsertChat(mine, { workFolder: proj, heading: 'The one that asks', condition: 'busy' })
  const isolationOf = async (id: string) => (await phone('GET', '/api/overview')).json.chats.find((c: any) => c.ref === id)?.isolation
  const had = process.env.CLAUDE_CODE_SESSION_ID
  try {
    // The command sends it along from its own environment, when it looks like one.
    process.env.CLAUDE_CODE_SESSION_ID = mine
    const run = await hypernova(w, ['run', '--folder', proj, '--json', '--', 'x'])
    assert.equal(run.code, 0, run.err)
    const id = JSON.parse(run.out).ref
    assert.equal((await isolationOf(id)).startedBy, mine)
    assert.deepEqual(Object.keys(await isolationOf(id)), ['network', 'directories', 'startedBy'])
    // The starter was cleared: it goes on under another id, which the apps know it by now.
    const next = '4c3b2d1e-6f5a-4b7c-8d9e-8f7a6b5c4d3e'
    const { noteCleared } = await import('../../src/cleared.ts')
    noteCleared(mine)
    const told: any[] = []
    hub.tapFanOut((m: any) => void (m.topic === 'chat.changed' && m.chat.ref === id && told.push(m.chat.isolation.startedBy)))
    assert.ok(hub.goesOnAs(mine, next))
    assert.ok(told.includes(next), 'the apps hear of it')
    assert.equal((await isolationOf(id)).startedBy, next)
    assert.equal(hub.goesOnAs(mine, '6e5d4f3a-8b7c-4d9e-af0b-ab9c8d7e6f5a'), false, 'another session in the same terminal isn’t it')
    assert.equal((await isolationOf(id)).startedBy, next)
    // The isolated one's own /clear, and a fork of it.
    const cleared = '7f6e5a4b-9c8d-4e0f-b01c-bcad9e8f7a6b'
    await until('its own hooks to be taken', async () => (await overSocket(id, { session_id: id, hook_event_name: 'SessionEnd', reason: 'clear' })).status === 200)
    assert.equal((await overSocket(id, { session_id: cleared, hook_event_name: 'SessionStart', source: 'clear' })).status, 200)
    assert.equal(iso.isolationOf(cleared)?.startedBy, next)
    const { createSharedChat } = await import('../../src/terms.ts')
    assert.equal(iso.isolationOf(createSharedChat({ cwd: proj, prompt: 'x', forkFrom: id }))?.startedBy, next)
    const { setReplaced } = await import('../../src/rewound.ts')
    const copy = '5d4c3e2f-7a6b-4c8d-9eaf-9a8b7c6d5e4f'
    setReplaced(next, copy, null)
    assert.equal((await isolationOf(id)).startedBy, copy, 'a rewind’s copy too')
    await stopAll()
    assert.equal((await isolationOf(id)).startedBy, copy, 'once it ended')
    process.env.CLAUDE_CODE_SESSION_ID = '../../etc; rm -rf'
    const odd = await hypernova(w, ['run', '--folder', proj, '--json', '--', 'x'])
    assert.equal(odd.code, 0, odd.err)
    assert.ok(!('startedBy' in (await isolationOf(JSON.parse(odd.out).ref))))
    await stopAll()
  } finally {
    if (had === undefined) delete process.env.CLAUDE_CODE_SESSION_ID
    else process.env.CLAUDE_CODE_SESSION_ID = had
  }
  // A wrong one is left out and does no harm: one the server doesn't know, or nothing like an id.
  for (const startedBy of ['11111111-2222-4333-8444-555555555555', 'x', '', null, 7, { a: 1 }, '__proto__']) {
    const r = await start({ startedBy })
    assert.equal(r.status, 200, JSON.stringify(r.json))
    assert.ok(!('startedBy' in (await isolationOf(r.json.ref))), JSON.stringify(startedBy))
    await stopAll()
  }
})

// ── Rule 7: in the apps like any other ──────────────────────────────────────────────────────────

test('rule 7: the apps list it, marked isolated; ended from the phone, watch says so', async () => {
  turnOn()
  const id = await started()
  const chat = (await phone('GET', '/api/overview')).json.chats.find((c: any) => c.ref === id)
  assert.deepEqual(chat?.isolation, { network: 'internet', directories: [{ location: proj, isWritable: true }] })
  const watching = hypernova(w, ['watch', id])
  const { endTtyAndWait } = await import('../../src/terms.ts')
  await endTtyAndWait(hub.getChat(id)!.tty!.ref)
  const r = await watching
  assert.equal(r.code, 0, r.err)
  assert.match(r.out, /\d ended +it was closed/)
})

// ── Rule 8: the log ─────────────────────────────────────────────────────────────────────────────

test('rule 8: each start, message, stop and time-out is in the log, without any of the words', async () => {
  turnOn()
  const id = await started([{ says: 'SAID-WORDS' }], { task: 'TASK-WORDS with care' })
  assert.equal((await admin('POST', `${RUNS}/${id}/tell`, { content: 'TOLD-WORDS' })).status, 200)
  assert.equal((await stop(id)).status, 200)
  // A stop keeps what the run left (git, after its container) before its place is free: a start meanwhile is refused.
  await until('its place to be free', () => iso.liveRuns().length === 0)
  const second = await started(undefined, { task: 'TASK-WORDS again' })
  iso.checkTimeLimits(Date.now() + 31 * MIN)
  await until('the end', () => iso.liveRuns().length === 0)
  const log = serverLog()
  for (const what of ['started', 'message', 'stopped']) assert.match(log, new RegExp(`isolated command: ${what}.* ${id.slice(0, 8)}`))
  assert.match(log, new RegExp(`isolated command: time limit.* ${second.slice(0, 8)}`))
  for (const words of ['TASK-WORDS', 'TOLD-WORDS', 'SAID-WORDS', TOKEN]) assert.ok(!log.includes(words), words)
})

// ── The command ─────────────────────────────────────────────────────────────────────────────────

test('run, status, watch, tell, stop: as a person or a program uses them', async () => {
  turnOn()
  w.scenario([{ says: 'I’ll look at the parser.' }, { tool: 'Read', input: { file_path: join(proj, 'src', 'parser.ts') } }, { tool: 'Bash', input: { command: 'npm test' }, fails: true, output: 'Exit code 1\n2 tests failed' }])
  // The task from stdin, the folder relative to where it's typed.
  const run = await hypernova(w, ['run', '--folder', 'proj', '--read', ref, '--minutes', '5', '--json'], { input: 'Tidy the parser\nand run its tests\n', cwd: realpathSync(place.home) })
  assert.equal(run.code, 0, run.err)
  const got = JSON.parse(run.out)
  assert.deepEqual([got.folder, got.reads, got.network, Math.round((got.endBy - got.startedTime) / 1000)], [proj, [ref], 'internet', 300])
  const id = got.ref
  const status = await hypernova(w, ['status'])
  assert.match(status.out, new RegExp(`${id}.*${proj}.*internet only.*stops at \\d\\d:\\d\\d`))

  const watching = hypernova(w, ['watch', id], { onOut: (all) => void (seen = all) })
  let seen = ''
  await until('waiting', () => / waiting /.test(seen), { ms: 20_000, detail: () => seen })
  assert.equal(seen.match(/ asked +Tidy the parser and run its tests\n/g)?.length, 1, 'from the beginning')
  assert.match(seen, / says +I’ll look at the parser\.\n.* tool +Read: .*\/src\/parser\.ts\n.* tool +Bash: npm test\n.* failed +Bash: Exit code 1 2 tests failed\n.* waiting +its turn is done/)
  const told = await hypernova(w, ['tell', id, 'and the linter'])
  assert.equal(told.code, 0, told.err)
  await until('its answer', () => seen.includes('You said: and the linter'), { ms: 20_000, detail: () => seen })
  const stopped = await hypernova(w, ['stop', id])
  assert.equal(stopped.code, 0, stopped.err)
  assert.deepEqual(w.containers(), [], 'at once')
  const r = await watching
  assert.equal(r.code, 0, r.err)
  // Its folder isn't a git repository, so the end says it can't tell what it left uncommitted (command-keep.test.ts says the rest).
  assert.match(r.out, / ended +it was closed; can’t tell what it left uncommitted: it isn’t a git repository of its own\n.* checks +nothing found\n$/)
  assert.ok(r.chunks.every((c) => c.endsWith('\n')), 'whole lines only')
  assert.equal((await hypernova(w, ['watch', id])).out.replace(/.* waiting .*\n/g, ''), r.out.replace(/.* waiting .*\n/g, ''), 'watched again after the end: the same')
})

test('watch ends with a code that says how it ended', async () => {
  turnOn()
  const found = await started([{ write: { to: join(proj, '.envrc'), text: 'echo hi\n' }, says: 'ok' }])
  await stop(found)
  const f = await hypernova(w, ['watch', found])
  assert.equal(f.code, 10, f.out)
  assert.match(f.out, / checks +set aside \.envrc \(new\)/)
  const late = await started()
  iso.checkTimeLimits(Date.now() + 31 * MIN)
  const l = await hypernova(w, ['watch', late])
  assert.equal(l.code, 11, l.out)
  assert.match(l.out, / ended +stopped at its time limit/)
  const cut = await started()
  await iso.endAll('too_much_disk')
  const c = await hypernova(w, ['watch', cut, '--json'])
  assert.equal(c.code, 12, c.out)
  assert.equal(JSON.parse(c.out.trimEnd().split('\n').at(-2)!).cause, 'too_much_disk')
})

test('wrong words give the usage and 2; usage on help', async () => {
  for (const words of [['run'], ['run', '--folder'], ['run', '--folder', proj, '--folder', ref, 'x'], ['run', '--folder', proj, '--nope', 'x'], ['run', '--folder', proj, 'two', 'tasks'],
    ['watch'], ['watch', 'x', 'y'], ['tell'], ['stop'], ['stop', '--all']]) {
    const r = await hypernova(w, words)
    assert.equal(r.code, 2, words.join(' '))
    assert.match(r.err, /usage: hypernova isolated/)
  }
})

test('the server’s book of them is its own: 0600', async () => {
  assert.equal(statSync(join(place.support, 'iso', 'command.json')).mode & 0o777, 0o600)
})
