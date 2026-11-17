// Where Claude Code is started for a session that comes back (terms/sessions/sessions.ts), it's always
// told a mode, whoever asked for the start: the session's own, else `default`; Bypass, no mode, an empty
// one or an unknown word come back as `default` (docs/DECISIONS.md, "The turn clock and modes when a
// session comes back"). Covered through the starts themselves, and through the automatic carrying-on
// after a limit (resume/delivery.ts), which asks for a start with no mode. A stand-in records the
// arguments; nothing real runs.
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { setup, makeHost, addSession, endAll, sid, type Started, type Rig } from './terms/sessions/helpers.ts'

const env = await setup('modes')
const { dirs } = env
const { makeDelivery } = await import('../src/resume/delivery.ts')
const started: Started[] = []
const rigs: Rig[] = []
after(async () => {
  for (const r of rigs) await endAll(r, started)
  fs.rmSync(dirs.root, { recursive: true, force: true })
})

function rig() {
  const r = makeHost(env)
  rigs.push(r)
  const starts: any[] = []
  let n = 0
  r.holders.startTermSession = (o: any) => { starts.push(o); return `term${++n}` }
  return { r, starts }
}
const modeOf = (args: string[]): string | null => {
  const i = args.indexOf('--permission-mode')
  return i >= 0 ? args[i + 1]! : null
}

const CASES: [string, unknown, string][] = [
  ['Accept edits', 'acceptEdits', 'acceptEdits'],
  ['Auto', 'auto', 'auto'],
  ['Bypass', 'bypassPermissions', 'default'],
  ['no mode', undefined, 'default'],
  ['an empty mode', '', 'default'],
  ['an unknown word', 'yolo', 'default'],
]

let pidN = 960000
let jobN = 0x2b3c4d00
function bg(cfg: Record<string, unknown>) {
  fs.writeFileSync(path.join(dirs.bin, 'bg.json'), JSON.stringify(cfg))
}
function bgCalls(): { argv: string[] }[] {
  try {
    return fs.readFileSync(path.join(dirs.bin, 'bg-calls.jsonl'), 'utf8').trim().split('\n').filter(Boolean).map((l) => JSON.parse(l))
  } catch {
    return []
  }
}

for (const [what, had, named] of CASES) {
  test(`a session in ${what}, resumed in a shared terminal with no mode asked for, starts in ${named}`, () => {
    const { r, starts } = rig()
    const R = sid()
    addSession(r, dirs, R, { state: 'ended', permissionMode: had })
    r.sessionsApi.createSharedSession({ cwd: dirs.work, resume: R })
    assert.equal(modeOf(starts[0].args), named)
    assert.equal(r.host.getSession(R)!.permissionMode, named, 'its record says the mode it started in')
  })

  test(`a session in ${what}, copied (a fork) with no mode asked for, starts in ${named}`, () => {
    const { r, starts } = rig()
    const F = sid()
    addSession(r, dirs, F, { permissionMode: had })
    const id = r.sessionsApi.createSharedSession({ cwd: dirs.work, forkFrom: F })
    assert.equal(modeOf(starts[0].args), named)
    assert.equal(r.host.getSession(id)!.permissionMode, named)
  })

  test(`a session in ${what}, resumed as a claude agents job with no mode asked for, starts in ${named}`, async () => {
    const { r } = rig()
    const R = sid()
    addSession(r, dirs, R, { state: 'ended', permissionMode: had })
    const job = (++jobN).toString(16)
    bg({ stdout: `backgrounded · ${job} ·\n`, registry: { pid: ++pidN, sessionId: R, kind: 'bg', jobId: job } })
    const n = bgCalls().length
    assert.equal(await r.sessionsApi.createAgentsSession({ cwd: dirs.work, resume: R }), R)
    assert.equal(modeOf(bgCalls()[n]!.argv), named)
    assert.equal(r.host.getSession(R)!.permissionMode, named)
  })

  test(`a session in ${what}, ended at a limit and carried on automatically, starts in ${named}`, async () => {
    const { r, starts } = rig()
    const R = sid()
    const s = addSession(r, dirs, R, { state: 'ended', permissionMode: had })
    const deliver = makeDelivery({
      terminalOf: () => null,
      claudeAgentsOn: () => false,
      agentJobOf: () => null,
      attachDrifted: () => false,
      attachAgentsTerminal: async () => null,
      typeInto: async () => ({ ok: false }),
      isSdkSession: () => false,
      sendToSdk: () => {},
      sharedTerminalsAvailable: async () => true,
      startNewTerminal: (o) => void r.sessionsApi.createSharedSession(o),
    })
    assert.equal(await deliver({ ...s, id: R, cwd: dirs.work, providerId: 'anthropic', state: 'ended' } as never, 'continue'), 'sent')
    assert.deepEqual(starts[0].args.slice(0, 2), ['--resume', R])
    assert.equal(modeOf(starts[0].args), named)
  })
}

test('a mode the caller names is the one used, on a resume and on a fork', () => {
  const { r, starts } = rig()
  const R = sid()
  addSession(r, dirs, R, { state: 'ended', permissionMode: 'bypassPermissions' })
  r.sessionsApi.createSharedSession({ cwd: dirs.work, resume: R, permissionMode: 'plan' })
  assert.equal(modeOf(starts[0].args), 'plan')
  r.sessionsApi.createSharedSession({ cwd: dirs.work, forkFrom: R, permissionMode: 'acceptEdits' })
  assert.equal(modeOf(starts[1].args), 'acceptEdits')
})

test('a brand-new session with no mode asked for is unchanged: no mode named (the agent’s own setting)', () => {
  const { r, starts } = rig()
  r.sessionsApi.createSharedSession({ cwd: dirs.work, prompt: 'hello' })
  assert.equal(modeOf(starts[0].args), null)
})
