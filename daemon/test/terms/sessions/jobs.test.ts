import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import {
  setup, makeHost, addSession, startReal, show, rec, endAll, until, sid, writeRegistry, scenario, sleep,
  type Started, type Rig,
} from './helpers.ts'

const env = await setup('jobs')
const { dirs } = env
const started: Started[] = []
const rigs: Rig[] = []
after(async () => {
  for (const r of rigs) await endAll(r, started)
  // Holders this module started itself (attachAgentsTerm): end them too.
  for (const r of rigs) for (const id of r.holders.ids()) if (!started.some(s => s.id === id)) await r.holders.endTermAndWait(id)
  fs.rmSync(dirs.root, { recursive: true, force: true })
})

function rig(over: Record<string, any> = {}) {
  const r = makeHost(env, over)
  rigs.push(r)
  // Every holder this module starts is one this test ends.
  const real = r.holders.startHolder
  r.holders.startHolder = (o: any) => {
    const s = real(o)
    started.push(s)
    ;(r.calls.startHolder ??= []).push([o])
    return s
  }
  return r
}

let pidN = 950000
let jobN = 0x1a2b3c00
const freshJob = () => (++jobN).toString(16).padStart(8, '0')
const logs = (r: Rig, first: string) => (r.calls.log ?? []).filter(l => l[0] === first)

function jobSession(r: Rig, o: { status?: string; name?: string; state?: string } = {}) {
  const s = sid()
  const pid = ++pidN
  const job = freshJob()
  addSession(r, dirs, s, { pid, state: o.state ?? 'idle', origin: 'terminal' })
  writeRegistry(dirs, pid, { sessionId: s, kind: 'bg', jobId: job, status: o.status ?? 'busy', ...(o.name ? { name: o.name } : {}) })
  r.cfg.jobs.set(s, job)
  return { s, pid, job }
}

// ---------------------------------------------------------------------------
// attachAgentsTerm

test('attachAgentsTerm: a box → its id, a claude attach holder of 100 by 34 for the session, logged', async () => {
  const r = rig()
  const { s, job } = jobSession(r)
  scenario(dirs, `job-${job}`, { screen: 'box', title: 'Claude Code' })
  const id = await r.sessionsApi.attachAgentsTerm(s, dirs.work, job)
  assert.ok(id)
  const info = r.holders.info(id!)!
  assert.deepEqual(info.meta.args, ['attach', job])
  assert.equal(info.meta.origin, 'terminal')
  assert.equal(info.meta.sessionId, s)
  assert.equal(info.state!.cols, 100)
  assert.equal(info.state!.rows, 34)
  assert.equal(r.host.getSession(s)!.term!.id, id)
  assert.deepEqual(logs(r, 'attached shared terminal'), [['attached shared terminal', id, 'to claude agents job', job, 'for', s.slice(0, 8)]])
  const o = (r.calls.startHolder as any[]).at(-1)[0]
  assert.deepEqual({ file: o.file, args: o.args, env: o.env, cols: o.cols, rows: o.rows, origin: o.origin, sessionId: o.sessionId, autoTrust: o.autoTrust, cwd: o.cwd },
    { file: env.agent, args: ['attach', job], env: {}, cols: 100, rows: 34, origin: 'terminal', sessionId: s, autoTrust: false, cwd: dirs.work })
  // Asked again: the holder it has, nothing new started.
  const n = (r.calls.startHolder as any[]).length
  assert.equal(await r.sessionsApi.attachAgentsTerm(s, dirs.work, job), id)
  assert.equal((r.calls.startHolder as any[]).length, n)
})

test('attachAgentsTerm: a job that refuses (claude attach exits) → null at once', async () => {
  const r = rig()
  const { s, job } = jobSession(r)
  scenario(dirs, `job-${job}`, { exit: { code: 1, text: 'No such job.' } })
  const t0 = Date.now()
  assert.equal(await r.sessionsApi.attachAgentsTerm(s, dirs.work, job), null)
  assert.ok(Date.now() - t0 < 6000)
})

test('attachAgentsTerm: a dialog with the registry saying waiting → its id without waiting for a box', async () => {
  const r = rig()
  const { s, job } = jobSession(r, { status: 'waiting' })
  scenario(dirs, `job-${job}`, { screen: 'menu', menu: { title: 'Bash command', command: 'make', options: [{ label: 'Yes' }, { label: 'No' }] } })
  const t0 = Date.now()
  const id = await r.sessionsApi.attachAgentsTerm(s, dirs.work, job)
  assert.ok(id)
  assert.ok(Date.now() - t0 < 6000)
})

test('attachAgentsTerm: a screen with no box is kept at the end; one that never showed a word is not', async () => {
  const r = rig()
  const a = jobSession(r)
  scenario(dirs, `job-${a.job}`, { screen: 'lines', lines: ['Connecting to the job…'] })
  const t0 = Date.now()
  const id = await r.sessionsApi.attachAgentsTerm(a.s, dirs.work, a.job, 1500)
  assert.ok(id)
  assert.ok(Date.now() - t0 >= 1500)
  const b = jobSession(r)
  scenario(dirs, `job-${b.job}`, { screen: 'blank' })
  assert.equal(await r.sessionsApi.attachAgentsTerm(b.s, dirs.work, b.job, 1500), null)
})

test('learned rule 3: attachAgentsTerm ends a drifted holder and attaches afresh; nothing is typed into the drifted one', async () => {
  const r = rig()
  const { s, job } = jobSession(r, { name: 'Fix the parser' })
  const old = await startReal(env, r, started, { args: ['attach', job], sessionId: s, scn: { screen: 'box', title: 'Jobs · claude agents' } })
  assert.ok(await until(() => r.holders.title(old) === 'Jobs · claude agents'))
  scenario(dirs, `job-${job}`, { screen: 'box', title: 'Fix the parser' })
  const id = await r.sessionsApi.attachAgentsTerm(s, dirs.work, job)
  assert.ok(id)
  assert.notEqual(id, old)
  assert.equal(r.holders.has(old), false)
  assert.deepEqual(logs(r, 'claude attach holder'), [['claude attach holder', old, 'drifted off', s.slice(0, 8), '(shows', '"Jobs · claude agents"): attaching afresh']])
  assert.equal(rec(dirs, old)!.keys, '')
  assert.deepEqual(rec(dirs, old)!.sizes, [])
})

test('attachAgentsTerm: no Claude Code → a 409 with its words', async () => {
  const r = rig({ claude: null })
  const { s, job } = jobSession(r)
  await assert.rejects(r.sessionsApi.attachAgentsTerm(s, dirs.work, job), (e: any) => e.status === 409 && e.message === 'Claude Code isn’t installed on this computer.')
})

// ---------------------------------------------------------------------------
// watchHandedBack, attachWaitingJobs (learned rule 6)

test('learned rule 6: a handed-back ask on a job with no terminal gets one claude attach, however many asks', async () => {
  const r = rig()
  const { s, job } = jobSession(r, { name: 'Ship it' })
  scenario(dirs, `job-${job}`, { screen: 'box', title: 'Ship it' })
  await Promise.all([r.sessionsApi.watchHandedBack(s), r.sessionsApi.watchHandedBack(s), r.sessionsApi.watchHandedBack(s)])
  assert.equal(logs(r, 'attached shared terminal').length, 1)
  const id = r.host.getSession(s)!.term!.id
  assert.ok(r.holders.has(id))
  // A holder that shows the session: none.
  await r.sessionsApi.watchHandedBack(s)
  assert.equal(logs(r, 'attached shared terminal').length, 1)
  // It drifts: a fresh one replaces it.
  await show(env, r, id, { screen: 'box', title: 'Another job' }, '❯')
  assert.ok(await until(() => r.holders.title(id) === 'Another job'))
  await r.sessionsApi.watchHandedBack(s)
  assert.equal(logs(r, 'attached shared terminal').length, 2)
  assert.equal(r.holders.has(id), false)
  assert.notEqual(r.host.getSession(s)!.term!.id, id)
  assert.equal(rec(dirs, id)!.keys, '')
})

test('learned rule 6: none with the setting off, for an ended session, for one with no job', async () => {
  const r = rig()
  const a = jobSession(r)
  scenario(dirs, `job-${a.job}`, { screen: 'box' })
  r.cfg.agentsOn = false
  await r.sessionsApi.watchHandedBack(a.s)
  r.cfg.agentsOn = true
  const b = jobSession(r, { state: 'ended' })
  await r.sessionsApi.watchHandedBack(b.s)
  const c = jobSession(r)
  r.cfg.jobs.delete(c.s)
  await r.sessionsApi.watchHandedBack(c.s)
  await r.sessionsApi.watchHandedBack('no-such-session')
  assert.equal((r.calls.startHolder ?? []).length, 0)
})

test('learned rule 6: watchHandedBack logs a terminal that didn\'t open and an error, and never throws', async () => {
  const r = rig()
  const a = jobSession(r)
  scenario(dirs, `job-${a.job}`, { exit: { code: 1, text: 'gone' } })
  await r.sessionsApi.watchHandedBack(a.s)
  assert.deepEqual(logs(r, 'claude attach for a handed-back ask of'), [['claude attach for a handed-back ask of', a.s.slice(0, 8), 'didn’t open']])
  r.cfg.claude = null
  const b = jobSession(r)
  await r.sessionsApi.watchHandedBack(b.s)
  const failed = logs(r, 'claude attach for a handed-back ask failed')
  assert.equal(failed.length, 1)
  assert.equal((failed[0][1] as any).status, 409)
})

test('learned rule 6: a job left waiting by a server restart gets the same at start; not one with an approval open or ended', async () => {
  const r = rig()
  const a = jobSession(r, { status: 'waiting' })
  const b = jobSession(r, { status: 'waiting' })
  const c = jobSession(r, { status: 'waiting', state: 'ended' })
  const d = jobSession(r, { status: 'busy' })
  r.cfg.approvals.set(b.s, 1)
  for (const x of [a, b, c, d]) scenario(dirs, `job-${x.job}`, { screen: 'box' })
  r.sessionsApi.attachWaitingJobs()
  assert.ok(await until(() => logs(r, 'attached shared terminal').length >= 1))
  await sleep(500)
  const attached = logs(r, 'attached shared terminal').map(l => l[5])
  assert.deepEqual(attached, [a.s.slice(0, 8)])
  assert.ok(await until(() => !!r.host.getSession(a.s)!.term))
})

// ---------------------------------------------------------------------------
// createAgentsSession

function bg(cfg: Record<string, unknown>) {
  fs.writeFileSync(path.join(dirs.bin, 'bg.json'), JSON.stringify(cfg))
}
function bgCalls(): { argv: string[]; cwd: string }[] {
  try {
    return fs.readFileSync(path.join(dirs.bin, 'bg-calls.jsonl'), 'utf8').trim().split('\n').filter(Boolean).map(l => JSON.parse(l))
  } catch {
    return []
  }
}

test('createAgentsSession: its arguments in order, the job id from the output, the registry, a new session\'s fields', async () => {
  const r = rig()
  const job = freshJob()
  const S = sid()
  bg({ stdout: `Session backgrounded · ${job} · run claude agents to see it\n`, registry: { pid: ++pidN, sessionId: S, kind: 'bg', jobId: job, status: 'busy' } })
  const n = bgCalls().length
  const prompt = 'Refactor the parser so that it handles every kind of escaped quote we have seen in the logs this month'
  const t0 = Date.now()
  const id = await r.sessionsApi.createAgentsSession({
    cwd: dirs.work, model: 'opus', permissionMode: 'plan', effort: 'high', prompt, name: 'ignored without resume', extraArgs: ['--add-dir', '/tmp/x'],
  })
  assert.equal(id, S)
  assert.deepEqual(bgCalls().slice(n).map(c => c.argv), [['--bg', '--model', 'opus', '--permission-mode', 'plan', '--effort', 'high', '--add-dir', '/tmp/x', '--', prompt]])
  assert.equal(bgCalls().at(-1)!.cwd, fs.realpathSync(dirs.work))
  assert.deepEqual(r.calls.noteAgentJob.at(-1), [S, job])
  const s = r.host.getSession(S)!
  assert.equal(s.cwd, dirs.work)
  assert.equal(s.origin, 'terminal')
  assert.equal(s.state, 'starting')
  assert.equal(s.activity, null)
  assert.equal(s.stoppedForAway, false)
  assert.equal(s.title, prompt.slice(0, 79) + '…')
  assert.equal(s.model, 'opus')
  assert.equal(s.permissionMode, 'plan')
  assert.equal(s.effort, 'high')
  assert.ok((s.createdAt as number) >= t0 && (s.lastActivityAt as number) >= t0)
  assert.deepEqual(r.calls.ensureParsed.at(-1), [S])
  assert.deepEqual(logs(r, 'started claude agents job'), [['started claude agents job', job, 'for', S.slice(0, 8), 'in', dirs.work]])
  // Nothing typed anywhere, no terminal opened.
  assert.equal((r.calls.startHolder ?? []).length, 0)
})

test('createAgentsSession: defaults (no model, no mode, no effort, a prompt of spaces) and the registry found later', async () => {
  const r = rig()
  const job = freshJob()
  const S = sid()
  bg({ stderr: `warming up\nall good: backgrounded  ·  ${job}  · more\n` })
  const n = bgCalls().length
  setTimeout(() => writeRegistry(dirs, ++pidN, { sessionId: S, kind: 'bg', jobId: job, status: 'idle' }), 700)
  const id = await r.sessionsApi.createAgentsSession({ cwd: dirs.work, model: '', effort: '', prompt: '   ' })
  assert.equal(id, S)
  assert.deepEqual(bgCalls().slice(n).map(c => c.argv), [['--bg']])
  const s = r.host.getSession(S)!
  assert.equal(s.title, 'New session')
  assert.equal(s.model, null)
  assert.equal(s.permissionMode, 'default')
  assert.equal('effort' in s, false)
})

test('change 1: createAgentsSession passes a Bypass start mode and extraArgs as given, and adds no Bypass argument of its own', async () => {
  const r = rig()
  // A Bypass start mode the caller gives reaches the arguments and the session; extraArgs come through untouched, in order.
  const job = freshJob()
  const S = sid()
  bg({ stdout: `Session backgrounded · ${job} · run claude agents to see it\n`, registry: { pid: ++pidN, sessionId: S, kind: 'bg', jobId: job, status: 'busy' } })
  const n = bgCalls().length
  const extra = ['--dangerously-skip-permissions', '--verbose', '--allow-dangerously-skip-permissions', '--permission-mode=bypassPermissions']
  assert.equal(await r.sessionsApi.createAgentsSession({ cwd: dirs.work, permissionMode: 'bypassPermissions', prompt: 'go', extraArgs: extra }), S)
  assert.deepEqual(bgCalls().slice(n).map(c => c.argv), [['--bg', '--permission-mode', 'bypassPermissions', ...extra, '--', 'go']])
  assert.equal(r.host.getSession(S)!.permissionMode, 'bypassPermissions')
  // With no mode given, no Bypass argument appears.
  const job2 = freshJob()
  const S2 = sid()
  bg({ stdout: `Session backgrounded · ${job2} · run claude agents to see it\n`, registry: { pid: ++pidN, sessionId: S2, kind: 'bg', jobId: job2, status: 'busy' } })
  const n2 = bgCalls().length
  assert.equal(await r.sessionsApi.createAgentsSession({ cwd: dirs.work, prompt: 'go', extraArgs: ['--verbose'] }), S2)
  const argv = bgCalls().slice(n2)[0].argv
  assert.deepEqual(argv, ['--bg', '--verbose', '--', 'go'])
  assert.equal(r.holders.bypassAllowed(argv), false)
  assert.equal(r.host.getSession(S2)!.permissionMode, 'default')
})

test('createAgentsSession: resumed — --resume and --name; the same id keeps what it had; a copy is a new session', async () => {
  const r = rig()
  const R = sid()
  addSession(r, dirs, R, { title: 'The old title', model: 'sonnet', pid: 1234, state: 'ended' })
  let job = freshJob()
  bg({ stdout: `backgrounded · ${job} ·\n`, registry: { pid: ++pidN, sessionId: R, kind: 'bg', jobId: job } })
  let n = bgCalls().length
  assert.equal(await r.sessionsApi.createAgentsSession({ cwd: dirs.work, resume: R, name: 'The old title', permissionMode: 'default' }), R)
  assert.deepEqual(bgCalls().slice(n).map(c => c.argv), [['--bg', '--resume', R, '--name', 'The old title', '--permission-mode', 'default']])
  const s = r.host.getSession(R)!
  assert.equal(s.title, 'The old title')
  assert.equal(s.model, 'sonnet')
  assert.equal(s.pid, null)
  assert.equal(s.state, 'starting')
  assert.equal(s.origin, 'terminal')
  const patch = (r.calls.upsert as any[]).filter(u => u[0] === R).at(-1)[1]
  assert.deepEqual(Object.keys(patch).sort(), ['activity', 'cwd', 'lastActivityAt', 'origin', 'permissionMode', 'pid', 'state', 'stoppedForAway'])
  assert.equal(patch.permissionMode, 'default')

  // Running elsewhere already: Claude Code made a copy under a new id.
  job = freshJob()
  const C = sid()
  bg({ stdout: `backgrounded · ${job} ·\n`, registry: { pid: ++pidN, sessionId: C, kind: 'bg', jobId: job } })
  n = bgCalls().length
  assert.equal(await r.sessionsApi.createAgentsSession({ cwd: dirs.work, resume: R, prompt: 'go on' }), C)
  assert.deepEqual(bgCalls().slice(n).map(c => c.argv), [['--bg', '--resume', R, '--permission-mode', 'default', '--', 'go on']])
  assert.equal(r.host.getSession(C)!.title, 'go on')
  assert.equal(r.host.getSession(C)!.permissionMode, 'default')
})

test('createAgentsSession: no Claude Code, no job id in the output (logged, cut to 300) → 409s with their words', async () => {
  const r0 = rig({ claude: null })
  await assert.rejects(r0.sessionsApi.createAgentsSession({ cwd: dirs.work, prompt: 'x' }), (e: any) => e.status === 409 && e.message === 'Claude Code isn’t installed on this computer.')
  const r = rig()
  const out = '  ' + 'e'.repeat(400) + '  '
  bg({ stdout: out })
  await assert.rejects(r.sessionsApi.createAgentsSession({ cwd: dirs.work, prompt: 'secret prompt words' }),
    (e: any) => e.status === 409 && e.message === 'Claude Code didn’t start the session in the background.')
  const l = logs(r, 'claude --bg started nothing:')
  assert.equal(l.length, 1)
  assert.equal(l[0][1], 'e'.repeat(299) + '…')
  bg({ stdout: 'backgrounded · NOTHEX12 ·' })
  await assert.rejects(r.sessionsApi.createAgentsSession({ cwd: dirs.work }), (e: any) => e.status === 409)
  assert.equal(JSON.stringify(r.calls.log).includes('secret prompt words'), false)
})

test('createAgentsSession: a job that never registers → 409 after 15 s', async () => {
  const r = rig()
  bg({ stdout: `backgrounded · ${freshJob()} ·` })
  const t0 = Date.now()
  await assert.rejects(r.sessionsApi.createAgentsSession({ cwd: dirs.work }),
    (e: any) => e.status === 409 && e.message === 'The background session didn’t start. Look in claude agents.')
  assert.ok(Date.now() - t0 >= 15000)
})

test('learned rule 4: a job blocked on a dialog before its first prompt answers at once, attaches straight away, the dialog shows as a checklist, the prompt is never typed', async () => {
  const r = rig()
  const job = freshJob()
  const B = sid()
  bg({ stdout: `backgrounded · ${job} ·\n`, state: { job, state: 'blocked', sessionId: B, needs: 'approve 2 new project MCP servers (alpha, bravo) — attach to respond' } })
  scenario(dirs, `job-${job}`, { screen: 'checklist', checklist: { title: '2 new MCP servers found in this project', rows: [{ label: 'alpha', checked: true }, { label: 'bravo', checked: true }] } })
  const prompt = 'please do the secret thing'
  const t0 = Date.now()
  const id = await r.sessionsApi.createAgentsSession({ cwd: dirs.work, prompt })
  assert.equal(id, B)
  assert.ok(Date.now() - t0 < 3000, 'answered at once')
  assert.deepEqual(r.calls.noteAgentJob.at(-1), [B, job])
  assert.deepEqual(logs(r, 'claude agents job'), [['claude agents job', job, 'waits on a dialog before its first prompt: claude attach']])
  assert.equal(r.host.getSession(B)!.title, prompt)
  // The attach is on its way: a handed-back ask doesn't start a second.
  await r.sessionsApi.watchHandedBack(B)
  assert.ok(await until(() => logs(r, 'attached shared terminal').length === 1))
  const T = (logs(r, 'attached shared terminal')[0][1]) as string
  assert.ok(await until(() => r.host.getSession(B)?.term?.id === T))
  await r.sessionsApi.watchHandedBack(B)
  assert.equal(logs(r, 'attached shared terminal').length, 1)
  // Watching shows the dialog as a checklist, and logs it without its words.
  assert.ok(await until(async () => {
    await r.sessionsApi.watchMenus()
    return !!r.host.getSession(B)!.menu
  }))
  const m = r.host.getSession(B)!.menu!
  assert.equal(m.submit, 2)
  assert.deepEqual(logs(r, 'menu before the first prompt in').filter(l => l[1] === B.slice(0, 8)), [['menu before the first prompt in', B.slice(0, 8), '(checklist of 3, claude agents job, starting)']])
  await sleep(300)
  assert.equal(rec(dirs, T)!.keys, '')
  assert.deepEqual(rec(dirs, T)!.lines, [])
  assert.equal(JSON.stringify(r.calls.log).includes('secret thing'), false)
  assert.equal(JSON.stringify(r.calls.log).includes('alpha'), false)
})

test('learned rule 4: the attach for a blocked job that doesn\'t open is logged', async () => {
  const r = rig()
  const job = freshJob()
  const B = sid()
  bg({ stdout: `backgrounded · ${job} ·\n`, state: { job, state: 'blocked', sessionId: B } })
  scenario(dirs, `job-${job}`, { exit: { code: 1, text: 'gone' } })
  assert.equal(await r.sessionsApi.createAgentsSession({ cwd: dirs.work, prompt: 'x' }), B)
  assert.ok(await until(() => logs(r, 'claude attach for job').length === 1, 10000))
  assert.deepEqual(logs(r, 'claude attach for job'), [['claude attach for job', job, 'before its first prompt didn’t open']])
})

// ---------------------------------------------------------------------------
// Change 4: a session that comes back always gets a mode.

const CHANGE4_TABLE: [string | undefined, string][] = [
  ['default', 'default'], ['manual', 'manual'], ['acceptEdits', 'acceptEdits'], ['auto', 'auto'], ['plan', 'plan'], ['dontAsk', 'dontAsk'],
  ['bypassPermissions', 'default'], [undefined, 'default'], ['', 'default'], ['sometimesAsk', 'default'],
]

test('change 4: createAgentsSession resuming with no mode passed comes back in the session\'s own mode when it is one of the six, else default', async () => {
  const r = rig()
  const resumeOnce = async (R: string, as: string, given?: string | null) => {
    const job = freshJob()
    bg({ stdout: `backgrounded · ${job} ·\n`, registry: { pid: ++pidN, sessionId: as, kind: 'bg', jobId: job } })
    const n = bgCalls().length
    assert.equal(await r.sessionsApi.createAgentsSession({ cwd: dirs.work, resume: R, permissionMode: given as any }), as)
    return bgCalls().slice(n).map(c => c.argv)
  }
  for (const [mode, want] of CHANGE4_TABLE) {
    // The same id: its patch says the mode.
    const R = sid()
    addSession(r, dirs, R, { permissionMode: mode, state: 'ended' })
    if (mode === undefined) delete (r.host.getSession(R) as any).permissionMode
    assert.deepEqual(await resumeOnce(R, R), [['--bg', '--resume', R, '--permission-mode', want]], String(mode))
    const patch = (r.calls.upsert as any[]).filter(u => u[0] === R).at(-1)[1]
    assert.equal(patch.permissionMode, want)
    assert.equal(r.host.getSession(R)!.permissionMode, want)
  }
  // The managed record's mode when the session record has none; null and '' passed are no mode.
  for (const [mode, want] of CHANGE4_TABLE) {
    const R = sid()
    addSession(r, dirs, R, { state: 'ended' })
    delete (r.host.getSession(R) as any).permissionMode
    r.cfg.managed.set(R, { id: R, cwd: dirs.work, providerId: 'anthropic', model: null, permissionMode: mode, createdAt: 1 })
    assert.deepEqual(await resumeOnce(R, R, mode === 'plan' ? null : ''), [['--bg', '--resume', R, '--permission-mode', want]], `managed ${mode}`)
    assert.equal(r.host.getSession(R)!.permissionMode, want)
  }
  // The job runs as another session: the new session gets the mode it comes back in.
  for (const [mode, want] of [['plan', 'plan'], ['bypassPermissions', 'default']]) {
    const R = sid()
    addSession(r, dirs, R, { permissionMode: mode, state: 'idle' })
    const C = sid()
    assert.deepEqual(await resumeOnce(R, C), [['--bg', '--resume', R, '--permission-mode', want]])
    assert.equal(r.host.getSession(C)!.permissionMode, want)
    assert.equal(r.host.getSession(R)!.permissionMode, mode, 'the source is untouched')
  }
  // A mode the caller passes is used as it is.
  const G = sid()
  addSession(r, dirs, G, { permissionMode: 'plan', state: 'ended' })
  assert.deepEqual(await resumeOnce(G, G, 'bypassPermissions'), [['--bg', '--resume', G, '--permission-mode', 'bypassPermissions']])
  assert.equal(r.host.getSession(G)!.permissionMode, 'bypassPermissions')
  const C2 = sid()
  assert.deepEqual(await resumeOnce(G, C2, 'acceptEdits'), [['--bg', '--resume', G, '--permission-mode', 'acceptEdits']])
  assert.equal(r.host.getSession(C2)!.permissionMode, 'acceptEdits')
})

test('change 4: createAgentsSession for a brand-new job with no mode passed has no --permission-mode (unchanged)', async () => {
  const r = rig()
  const job = freshJob()
  const S = sid()
  bg({ stdout: `backgrounded · ${job} ·\n`, registry: { pid: ++pidN, sessionId: S, kind: 'bg', jobId: job } })
  const n = bgCalls().length
  assert.equal(await r.sessionsApi.createAgentsSession({ cwd: dirs.work, prompt: 'go', permissionMode: '' }), S)
  assert.deepEqual(bgCalls().slice(n).map(c => c.argv), [['--bg', '--', 'go']])
  assert.equal(r.host.getSession(S)!.permissionMode, 'default')
})
