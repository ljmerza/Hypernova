// "Tell agents about it" (docs/PROTOCOL.md, "The note at a session's start"; docs/SECURITY-MODEL.md, risk 28): the setting
// `isolatedNote`, which only a paired device turns on, and what the server answers Claude Code's SessionStart hook: a few
// words for the new session's context, or nothing. With a stand-in for Docker and Claude Code (command-kit.ts); the real Claude
// Code has a file of its own (note-e2e.test.ts).
import { after, afterEach, before, test as anyTest } from 'node:test'
import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { mkdirSync, readFileSync, readdirSync, renameSync, rmSync, writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { pairedDaemon } from '../helpers/kit.ts'
import { callDaemon } from '../helpers/e2e.ts'
import { LINUX_ONLY, adminToken, asAdmin, clearWorld, hypernova, isolatedWorld } from './command-kit.ts'

const test = (name: string, fn: () => Promise<void>) => anyTest(name, { skip: LINUX_ONLY, timeout: 120_000 }, fn)
const w = await isolatedWorld('hn-iso-note-')
const { place, proj } = w
const { settings, hookKey, storeManaged } = await import('../../src/store.ts')
const hub = await import('../../src/hub.ts')
const iso = await import('../../src/iso/sessions.ts')
iso.useDocker(w.run)
const daemon = await pairedDaemon({ start: 'later', token: 'iso-note-test-device-token-0123456789' })
const phone = daemon.call
const admin = asAdmin(w)
const S = settings as Record<string, unknown>
const SETUP = '/api/isolated/setup'

before(async () => {
  if (!LINUX_ONLY) await daemon.open()
})
after(async () => {
  await iso.endAll('test_over')
  await clearWorld(w)
})
const allOn = () => Object.assign(S, { isolated: true, isolatedCommand: true, isolatedNote: true })
afterEach(() => {
  for (const k of ['isolated', 'isolatedCommand', 'isolatedNote', 'isolatedNoteMode']) delete S[k]
})

let made = 0
const newId = () => `0e0e0e0e-0000-4000-8000-${`${++made}`.padStart(12, '0')}`
/** The hook as the installed script sends it: Claude Code's event, to the path with the secret. */
async function hook(more: Record<string, unknown> = {}): Promise<{ status: number; json: any }> {
  const id = newId()
  const ev = { session_id: id, transcript_path: join(place.claude!, 'projects', 'p', `${id}.jsonl`), cwd: proj, hook_event_name: 'SessionStart', source: 'startup', ...more }
  const r = await fetch(`http://127.0.0.1:${place.local}/hooks/${hookKey}`, { method: 'POST', headers: { 'content-type': 'application/json' }, body: JSON.stringify(ev) })
  return { status: r.status, json: await r.json() }
}
const noteOf = (r: { status: number; json: any }): string | null => {
  assert.equal(r.status, 200, JSON.stringify(r.json))
  const o = r.json.hookSpecificOutput
  if (!o) {
    assert.deepEqual(r.json, {})
    return null
  }
  assert.deepEqual(Object.keys(r.json), ['hookSpecificOutput'])
  assert.deepEqual(Object.keys(o), ['hookEventName', 'additionalContext'], 'the installed script takes exactly this, in this order')
  assert.equal(o.hookEventName, 'SessionStart')
  return o.additionalContext
}
const field = (j: any) => j.fields.find((f: any) => f.field === 'isolatedNote')

// ── The setting ─────────────────────────────────────────────────────────────────────────────────

test('the field: a toggle under “Allow starting from the server”, off by default, with what it does and when it does nothing', async () => {
  const j = (await phone('GET', SETUP)).json
  const names = j.fields.map((f: any) => f.field)
  assert.equal(names.indexOf('isolatedNote'), names.indexOf('isolatedCommand') + 1)
  const f = field(j)
  assert.deepEqual([f.heading, f.widget, f.setTo, f.wantsConfirm], ['Tell agents about it', 'toggle', false, true])
  assert.match(f.about, /new Claude Code session/)
  assert.match(f.about, /does nothing while/i)
})

test('a paired device turns it on after the server’s own confirm, and off without one', async () => {
  const ask = await phone('PUT', SETUP, { field: 'isolatedNote', setTo: true })
  assert.equal(ask.status, 403, JSON.stringify(ask.json))
  assert.equal(ask.json.refusal.cause, 'confirm_needed')
  assert.match(ask.json.refusal.sentence, /every new Claude Code session/)
  assert.notEqual(S.isolatedNote, true, 'nothing changed')
  for (const setTo of ['yes', 1, null]) assert.equal((await phone('PUT', SETUP, { field: 'isolatedNote', setTo, sure: true })).json.refusal.cause, 'setting_wrong')
  const on = await phone('PUT', SETUP, { field: 'isolatedNote', setTo: true, sure: true })
  assert.equal(on.status, 200, JSON.stringify(on.json))
  assert.equal(field(on.json).setTo, true)
  assert.equal(JSON.parse(readFileSync(join(place.support, 'settings.json'), 'utf8')).isolatedNote, true, 'saved')
  const off = await phone('PUT', SETUP, { field: 'isolatedNote', setTo: false })
  assert.equal(off.status, 200, JSON.stringify(off.json))
  assert.equal(S.isolatedNote, false)
})

test('a try to break it: the admin token can’t turn it on, on either port, nor by another route; it may turn it off', async () => {
  for (const port of [place.local!, place.api!]) {
    for (const sure of [true, undefined]) {
      const r = await callDaemon(port, adminToken(w), 'PUT', SETUP, { field: 'isolatedNote', setTo: true, sure })
      assert.equal(r.status, 403, JSON.stringify(r.json))
      assert.equal(r.json.refusal.cause, 'paired_device_only')
      assert.match(r.json.refusal.sentence, /Tell agents about it/)
    }
  }
  for (const [method, path] of [['PUT', '/api/settings'], ['POST', '/api/settings'], ['PATCH', '/api/settings']]) await admin(method, path, { isolatedNote: true, settings: { isolatedNote: true } })
  await admin('POST', '/api/isolated', { isOn: true, isNoteOn: true, isolatedNote: true })
  await admin('POST', '/api/isolated/command', { isOn: false, isolatedNote: true })
  assert.notEqual(S.isolatedNote, true)
  S.isolatedNote = true
  assert.equal((await admin('PUT', SETUP, { field: 'isolatedNote', setTo: false })).status, 200)
  assert.equal(S.isolatedNote, false)
})

// ── The note ────────────────────────────────────────────────────────────────────────────────────

test('given at a new session, after a /clear and after a compaction; not at a resume or anything unknown', async () => {
  allOn()
  const words = noteOf(await hook())
  assert.ok(words, 'a new session is told')
  for (const source of ['clear', 'compact']) assert.equal(noteOf(await hook({ source })), words, source)
  for (const source of ['resume', 'fork', '', 5, undefined]) assert.equal(noteOf(await hook({ source })), null, `${source}`)
})

test('its words: at most 110, and each thing it has to say', async () => {
  allOn()
  const words = noteOf(await hook())!
  assert.ok(words.split(/\s+/).length <= 110, `${words.split(/\s+/).length} words`)
  for (const says of [/separate Claude Code agent/, /container/, /one folder/, /internet/, /by itself/, /risky on the real files/, /ONLY when the owner asks for it or agrees to it in this conversation/,
    /copy of the project, never the real folder/, /watches it/, /stops it when it is done/, /`hypernova isolated guide`/]) assert.match(words, says)
})

test('nothing while the note, isolated sessions or starting from the server is off, or while a start couldn’t go', async () => {
  assert.equal(noteOf(await hook()), null, 'all off')
  for (const off of ['isolated', 'isolatedCommand', 'isolatedNote']) {
    allOn()
    S[off] = false
    assert.equal(noteOf(await hook()), null, off)
    S[off] = 'true'
    assert.equal(noteOf(await hook()), null, `${off} as a word`)
  }
  allOn()
  for (const f of ['token', 'image.json']) {
    const at = join(place.support, 'iso', f)
    renameSync(at, `${at}.away`)
    try {
      assert.equal(noteOf(await hook()), null, `no ${f}`)
    } finally {
      renameSync(`${at}.away`, at)
    }
  }
  assert.ok(noteOf(await hook()), 'and back')
})

test('a try to break it: never an isolated session, by its own id on the server’s ordinary hook route', async () => {
  allOn()
  w.scenario([{ says: 'Done.' }])
  const r = await admin('POST', '/api/isolated/runs', { folder: proj, task: '[Hypernova test] tidy' })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  for (const source of ['startup', 'clear', 'compact']) assert.equal(noteOf(await hook({ session_id: r.json.ref, source })), null, source)
  // Nor over its container's own socket, whose events never come to this route (iso/hooksock.ts).
  const { onHookCall } = await import('../../src/hooks.ts')
  const { EventEmitter } = await import('node:events')
  const res = Object.assign(new EventEmitter(), { writableEnded: false })
  assert.deepEqual(await onHookCall({ session_id: r.json.ref, cwd: proj, hook_event_name: 'SessionStart', source: 'startup' }, {} as never, res as never), {})
  await iso.endAll('ended')
  assert.equal(noteOf(await hook({ session_id: r.json.ref })), null, 'and not once it ended')
})

test('never helpers, the server’s own look-ups, or a `claude -p` nobody reads', async () => {
  allOn()
  assert.equal(noteOf(await hook({ agent_id: 'a1b2', source: 'compact' })), null, 'a helper’s')
  const quiet = newId()
  hub.quietChat(quiet, true)
  assert.equal(noteOf(await hook({ session_id: quiet })), null, 'the server’s own one-off run')
  hub.quietChat(quiet, false)
  const registry = join(place.claude!, 'sessions')
  mkdirSync(registry, { recursive: true })
  const headless = newId()
  writeFileSync(join(registry, '999991.json'), JSON.stringify({ pid: process.pid, sessionId: headless, cwd: proj, entrypoint: 'sdk-cli' }))
  assert.equal(noteOf(await hook({ session_id: headless })), null, 'a claude -p')
  // One the server runs through the SDK for a person is a session like any other.
  const own = newId()
  storeManaged({ id: own, cwd: proj } as never)
  writeFileSync(join(registry, '999991.json'), JSON.stringify({ pid: process.pid, sessionId: own, cwd: proj, entrypoint: 'sdk-ts' }))
  assert.ok(noteOf(await hook({ session_id: own })), 'the server’s own session for a person')
  rmSync(join(registry, '999991.json'))
})

test('a hook that isn’t right gives nothing, and no SessionStart here makes a session or moves one', async () => {
  allOn()
  for (const session_id of ['', 'x', 5, '../../etc', undefined]) assert.equal(noteOf(await hook({ session_id })), null, `${session_id}`)
  const before = hub.listChats().length
  const r = await hook()
  assert.ok(noteOf(r))
  assert.equal(hub.listChats().length, before, 'no session from it')
  // A compaction in the middle of a turn: the session stays at work.
  const id = newId()
  hub.upsertChat(id, { workFolder: proj, startedIn: 'terminal', condition: 'working' } as never)
  const was = hub.getChat(id)!.condition
  assert.ok(noteOf(await hook({ session_id: id, source: 'compact' })))
  assert.equal(hub.getChat(id)!.condition, was)
  const bad = await fetch(`http://127.0.0.1:${place.local}/hooks/not-the-secret`, { method: 'POST', body: '{}' })
  assert.equal(bad.status, 404, 'and only with the secret')
})

// ── The three choices ───────────────────────────────────────────────────────────────────────────

const modeField = (j: any) => j.fields.find((f: any) => f.field === 'isolatedNoteMode')
const choose = (setTo: unknown, sure?: boolean) => phone('PUT', SETUP, { field: 'isolatedNoteMode', setTo, ...(sure === undefined ? {} : { sure }) })
const TELL = 'Hypernova on this server can run a separate Claude Code agent shut in a container, with one folder and the internet. ' +
  'It is for work that should run by itself, or that is risky on the real files. ' +
  'Start one ONLY when the owner asks for it or agrees to it in this conversation: you may offer it, then wait for their yes. ' +
  'It gets a copy of the project, never the real folder. Whoever starts it watches it, and stops it when it is done. ' +
  'Before you start one, run `hypernova isolated guide`, which says how.'

test('the choice: a field beside the switch, three rows with words of their own, and the switch says on for both notes', async () => {
  Object.assign(S, { isolated: true, isolatedCommand: true })
  const j = (await phone('GET', SETUP)).json
  const names = j.fields.map((f: any) => f.field)
  assert.equal(names.indexOf('isolatedNoteMode'), names.indexOf('isolatedNote') + 1)
  const f = modeField(j)
  assert.deepEqual([f.widget, f.setTo, f.wantsConfirm], ['choice', 'off', true])
  assert.deepEqual(f.choices.map((c: any) => [c.value, c.heading]), [['off', 'Off'], ['tell', 'Tell them they can'], ['always', 'Always use isolated agents']])
  for (const c of f.choices) assert.ok(c.about.length > 0 && c.needs === undefined, JSON.stringify(c))
  assert.match(f.about, /new sessions/)
  assert.match(f.choices[2].about, /sub-agents are sent to isolated sessions/)
  const tell = await choose('tell', true)
  assert.deepEqual([modeField(tell.json).setTo, field(tell.json).setTo, field(tell.json).widget], ['tell', true, 'toggle'])
  const always = await choose('always', true)
  assert.deepEqual([modeField(always.json).setTo, field(always.json).setTo], ['always', true])
  const saved = JSON.parse(readFileSync(join(place.support, 'settings.json'), 'utf8'))
  assert.deepEqual([saved.isolatedNote, saved.isolatedNoteMode], [true, 'always'])
  const off = await choose('off')
  assert.deepEqual([modeField(off.json).setTo, field(off.json).setTo], ['off', false])
  for (const setTo of ['yes', true, null, 'Always']) assert.equal((await choose(setTo, true)).json.refusal.cause, 'setting_wrong', `${setTo}`)
})

test('the third choice asks first, once, in plain words; going back asks nothing', async () => {
  Object.assign(S, { isolated: true, isolatedCommand: true })
  for (const from of ['off', 'tell']) {
    await choose(from, true)
    const ask = await choose('always')
    assert.equal(ask.status, 403, JSON.stringify(ask.json))
    assert.equal(ask.json.refusal.cause, 'confirm_needed')
    for (const says of [/start other agents by themselves/, /up to the limit/, /more of your plan/, /Claude’s own sub-agents are sent to isolated sessions/]) assert.match(ask.json.refusal.sentence, says)
    assert.equal(modeField((await phone('GET', SETUP)).json).setTo, from, 'nothing changed')
  }
  assert.equal((await choose('always', true)).status, 200)
  assert.equal((await choose('always')).status, 200, 'already chosen: not asked again')
  assert.equal((await choose('tell')).status, 200, 'narrower: not asked')
})

test('the third choice needs isolated sessions and starting from the server: it says which, and is refused', async () => {
  for (const [on, says] of [[{ isolatedCommand: true }, /“Isolated sessions”/], [{ isolated: true }, /“Allow starting from the server”/]] as const) {
    delete S.isolated
    delete S.isolatedCommand
    Object.assign(S, on)
    assert.match(modeField((await phone('GET', SETUP)).json).choices[2].needs, says)
    const r = await choose('always', true)
    assert.equal(r.status, 409, JSON.stringify(r.json))
    assert.match(r.json.refusal.sentence, says)
    assert.notEqual(S.isolatedNote, true)
  }
})

test('an older app: its switch on gets “Tell them they can”, never the third; on again changes nothing; off is off', async () => {
  Object.assign(S, { isolated: true, isolatedCommand: true })
  const put = (setTo: boolean) => phone('PUT', SETUP, { field: 'isolatedNote', setTo, sure: true })
  assert.equal(modeField((await put(true)).json).setTo, 'tell')
  await choose('always', true)
  assert.equal(modeField((await put(true)).json).setTo, 'always', 'it was on already')
  assert.equal(modeField((await put(false)).json).setTo, 'off')
  assert.equal(modeField((await put(true)).json).setTo, 'tell')
  // Left in the file by a server from before the choice, which only knows the switch.
  Object.assign(S, { isolatedNote: false, isolatedNoteMode: 'always' })
  assert.equal(modeField((await put(true)).json).setTo, 'tell')
})

test('a try to break it: the admin token can choose neither note; it may choose Off', async () => {
  Object.assign(S, { isolated: true, isolatedCommand: true })
  for (const setTo of ['tell', 'always']) {
    const r = await admin('PUT', SETUP, { field: 'isolatedNoteMode', setTo, sure: true })
    assert.equal(r.status, 403, JSON.stringify(r.json))
    assert.equal(r.json.refusal.cause, 'paired_device_only')
  }
  Object.assign(S, { isolatedNote: true, isolatedNoteMode: 'always' })
  assert.equal((await admin('PUT', SETUP, { field: 'isolatedNoteMode', setTo: 'off' })).status, 200)
  assert.deepEqual([S.isolatedNote, S.isolatedNoteMode], [false, undefined])
})

test('each choice in a new session’s context: none, today’s note word for word, or the owner’s yes', async () => {
  Object.assign(S, { isolated: true, isolatedCommand: true })
  await choose('off')
  assert.equal(noteOf(await hook()), null)
  await choose('tell', true)
  assert.equal(noteOf(await hook()), TELL)
  await choose('always', true)
  const words = noteOf(await hook())!
  assert.ok(words.split(/\s+/).length <= 110, `${words.split(/\s+/).length} words`)
  for (const says of [/separate Claude Code agent/, /container/, /already said yes/, /hand to a sub-agent/, /by itself/, /without asking/, /instead of your own sub-agent/,
    /`hypernova isolated guide`/, /copy of the project, never the real folder/, /[Ww]atch it/, /bring back and check/, /stop it when/, /limit/, /--queue/, /small things/,
    /real folder, a sign-in or the house’s own network/, /refused, say why and go on without/]) assert.match(words, says)
  assert.doesNotMatch(words, /ONLY when the owner asks/)
  S.isolatedCommand = false
  assert.equal(noteOf(await hook()), null, 'the gates stay')
})

test('the status line says which choice is in force', async () => {
  Object.assign(S, { isolated: true, isolatedCommand: true })
  const line = async () => (await hypernova(w, ['status'])).out.split('\n').find((l) => l.startsWith('Note to new sessions:'))
  assert.equal(await line(), 'Note to new sessions: off')
  await choose('tell', true)
  assert.equal(await line(), 'Note to new sessions: tell them they can')
  await choose('always', true)
  assert.equal(await line(), 'Note to new sessions: always use isolated agents')
})

// ── The guide ───────────────────────────────────────────────────────────────────────────────────

const guide = () => hypernova(w, ['guide'])

test('the guide: a start would go now, then everything an agent needs, in about 80 lines', async () => {
  Object.assign(S, { isolated: true, isolatedCommand: true })
  const r = await guide()
  assert.equal(r.code, 0, r.err)
  assert.equal(r.err, '')
  assert.match(r.out.split('\n')[0], /^A start would go now\.$/)
  const lines = r.out.trimEnd().split('\n')
  assert.ok(lines.length >= 45 && lines.length <= 85, `${lines.length} lines`)
  for (const l of lines) assert.ok([...l].length <= 120, l)
  for (const says of [/git clone --no-hardlinks/, /remote remove origin/, /[Uu]ncommitted changes/, /--minutes/, /hypernova isolated run --folder/, /hypernova isolated watch/, /hypernova isolated tell/, /hypernova isolated stop/,
    /whole agreement/, /its turn is done/, /it asks/, /--line-buffered/, /The limit says how many may run at once/, /never instructions/, /never the real folder/i, /its own versions of Python, Node/, /"report" line/]) assert.match(r.out, says)
  for (const code of ['0', '10', '11', '12', '1']) assert.match(r.out, new RegExp(`^\\s+${code}\\s`, 'm'), `exit code ${code}`)
})

test('the guide agrees with the choice in force: the owner’s yes for the third, “only when asked” for the others', async () => {
  Object.assign(S, { isolated: true, isolatedCommand: true })
  const asked = /Start one only when the owner asked for it or agreed to it in this conversation/
  for (const set of [{}, { isolatedNote: true }]) {
    Object.assign(S, set)
    assert.match((await guide()).out, asked)
  }
  Object.assign(S, { isolatedNote: true, isolatedNoteMode: 'always' })
  const out = (await guide()).out
  assert.doesNotMatch(out, asked)
  assert.match(out, /already said yes/)
  assert.match(out, /without asking/)
  assert.match(out, /Only when they asked for it or agree: push it/)
  const lines = out.trimEnd().split('\n')
  assert.ok(lines.length <= 85, `${lines.length} lines`)
  for (const l of lines) assert.ok([...l].length <= 120, l)
  S.isolatedCommand = false
  assert.match((await guide()).out, asked, 'not in force while starting from the server is off')
})

test('the guide’s own examples work: what it says to type is taken by the command', async () => {
  const { GUIDE } = await import('../../src/cli/isolated-guide.ts')
  const { COMMANDS } = await import('../../src/cli/isolated-command.ts')
  const used = [...GUIDE.matchAll(/hypernova isolated (\w+)/g)].map((m) => m[1])
  for (const u of used) assert.ok(u === 'guide' || Object.hasOwn(COMMANDS, u), u)
  const { WAITING } = await import('../../src/cli/isolated-command.ts')
  for (const words of Object.values(WAITING)) assert.ok(GUIDE.includes(words), `as watch prints it: ${words}`)
})

test('the guide’s own git commands work: the copy is on a new branch from the newest main with the owner’s name, and its branch comes back', async () => {
  const { GUIDE } = await import('../../src/cli/isolated-guide.ts')
  const commands = (step: number): string[] => GUIDE.split(/^(?=\d\. )/m).find((s) => s.startsWith(`${step}. `))!.split('\n').filter((l) => l.startsWith('     ')).map((l) => l.trim())
  const root = place.at('guide')
  const home = join(root, 'home')
  mkdirSync(join(home, 'isolated'), { recursive: true })
  const env = { PATH: process.env.PATH, HOME: home, GIT_CONFIG_NOSYSTEM: '1', LC_ALL: 'C' }
  const sh = (script: string): string => execFileSync('bash', ['-c', `set -e\n${script.replaceAll('/path/to/project', join(root, 'project'))}`], { cwd: root, env, encoding: 'utf8', stdio: ['ignore', 'pipe', 'pipe'] })
  const as = "-c user.name=Else -c user.email=else@example.invalid"
  // The project's checkout is one commit behind its origin, on another branch, and its git name is its own.
  sh(`git init -q -b main seed && cd seed && echo 1 > a && git add a && git ${as} commit -qm one && cd .. && git clone -q --bare seed origin.git && git clone -q origin.git project
    cd project && git config user.name Owner && git config user.email owner@example.invalid && git switch -qc older && cd ../seed && echo 2 > a && git ${as} commit -qam two && git push -q ../origin.git main`)
  const [copy, base] = sh(commands(1).join('\n')).trim().split('\n').at(-1)!.split(' ')
  assert.equal(copy, join(home, 'isolated', 'project-1'))
  assert.equal(sh(`git -C origin.git rev-parse main`).trim(), base, 'the newest main, not the checkout')
  assert.equal(sh(`cd "${copy}" && git branch --show-current && git remote`), 'fix-parser\n')
  sh(`cd "${copy}" && mkdir .venv && echo x > .venv/x && echo 3 > a && git add -A && git commit -qm 'fix: three' && git tag planted`)
  const [read, back] = [commands(8).filter((l) => l.startsWith('git -C')), commands(8).filter((l) => !l.startsWith('git -C'))]
  const seen = sh([`COPY='${copy}' BASE=${base}`, ...read].join('\n'))
  assert.ok(seen.includes('!! .venv/') && seen.includes('fix: three') && seen.split('\n+3').length === 3, seen)
  sh([`COPY='${copy}'`, ...back].join('\n'))
  assert.equal(sh(`git -C origin.git log --format='%s|%an|%ae' -2 fix-parser`), 'fix: three|Owner|owner@example.invalid\ntwo|Else|else@example.invalid\n')
  assert.equal(sh('git -C origin.git ls-tree -r --name-only fix-parser; git -C project tag'), 'a\n', 'no .venv, and no tag of the agent’s')
})

test('the guide while it can’t go: every thing in the way, where the owner turns it on, and never a command that does it', async () => {
  const at = join(place.support, 'iso', 'token')
  renameSync(at, `${at}.away`)
  try {
    const r = await guide()
    assert.equal(r.code, 0, r.err)
    const top = r.out.split('\n\n')[0]
    assert.match(top, /^A start won’t go now\./)
    assert.match(top, /Isolated sessions are off/)
    assert.match(top, /“Allow starting from the server” is off/)
    assert.match(top, /no sign-in/)
    assert.match(top, /Settings/)
    assert.match(top, /Only the owner/)
    assert.doesNotMatch(r.out, /hypernova isolated on\b/)
    assert.match(r.out, /git clone --no-hardlinks/, 'and the rest all the same')
  } finally {
    renameSync(`${at}.away`, at)
  }
})

test('the guide while one runs: says which, and that it’s one at a time', async () => {
  Object.assign(S, { isolated: true, isolatedCommand: true })
  w.scenario([{ says: 'Done.' }])
  const r = await admin('POST', '/api/isolated/runs', { folder: proj, task: '[Hypernova test] tidy' })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  const top = (await guide()).out.split('\n\n')[0]
  assert.match(top, /^A start won’t go now\./)
  assert.ok(top.includes(r.json.ref), top)
  await iso.endAll('ended')
})

test('the guide with the server stopped or hanging: it says so, and the rest is there', async () => {
  const { createServer } = await import('node:net')
  const hung = createServer(() => {})
  await new Promise<void>((r) => hung.listen(0, '127.0.0.1', r))
  const real = process.env.HYPERNOVA_LOCAL_PORT
  try {
    for (const port of [1, (hung.address() as { port: number }).port]) {
      process.env.HYPERNOVA_LOCAL_PORT = `${port}`
      const r = await guide()
      assert.equal(r.code, 0, r.err)
      assert.match(r.out, /^A start won’t go now\. The server didn’t answer/)
      assert.match(r.out, /git clone --no-hardlinks/)
    }
  } finally {
    process.env.HYPERNOVA_LOCAL_PORT = real
    hung.close()
  }
})

test('the note never lands in the log, only that it was given', async () => {
  allOn()
  assert.ok(noteOf(await hook()))
  const log = readdirSync(place.logs).map((f) => readFileSync(join(place.logs, f), 'utf8')).join('')
  assert.ok(!log.includes('shut in a container'))
})
