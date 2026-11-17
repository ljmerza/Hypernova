import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { setup, makeHost, addSession, rec, endAll, until, sid, type Started, type Rig } from './helpers.ts'

const env = await setup('shared')
const { dirs } = env
const started: Started[] = []
const rigs: Rig[] = []
after(async () => {
  for (const r of rigs) await endAll(r, started)
  fs.rmSync(dirs.root, { recursive: true, force: true })
})

/** A rig whose startTermSession only records (one test below starts a real holder). */
function rig(real = false) {
  const r = makeHost(env)
  rigs.push(r)
  const starts: any[] = []
  if (real) {
    const orig = r.holders.startTermSession
    r.holders.startTermSession = (o: any) => {
      const id = orig(o)
      started.push({ id, pid: null })
      starts.push(o)
      return id
    }
  } else {
    let n = 0
    r.holders.startTermSession = (o: any) => { starts.push(o); return `term${++n}` }
  }
  return { r, starts }
}
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/

test('a new conversation in a real holder: its arguments in order, the provider\'s environment, the managed record, the session, startedTerm', async () => {
  const { r, starts } = rig(true)
  const t0 = Date.now()
  const id = r.sessionsApi.createSharedSession({
    cwd: dirs.work, model: 'opus', permissionMode: 'default', effort: 'high', prompt: 'Fix the flaky test in the parser', context: 'Be brief.', extraArgs: ['--add-dir', '/tmp/a'],
  })
  assert.match(id, UUID)
  const args = ['--session-id', id, '--model', 'opus', '--permission-mode', 'default', '--effort', 'high', '--append-system-prompt', 'Be brief.', '--add-dir', '/tmp/a', '--', 'Fix the flaky test in the parser']
  assert.deepEqual(starts[0].args, args)
  assert.equal(starts[0].origin, 'hypernova')
  assert.equal(starts[0].sessionId, id)
  const T = r.sessionsApi.startedTerm(id)!
  assert.ok(T)
  assert.ok(await r.holders.waitFor(T, 8000))
  assert.ok(await until(() => rec(dirs, T) !== null))
  assert.deepEqual(rec(dirs, T)!.argv, args)
  assert.equal(rec(dirs, T)!.env.PROVIDER_ONLY, 'anthropic')
  const m = r.cfg.managed.get(id)
  assert.ok(m.createdAt >= t0)
  assert.deepEqual({ ...m, createdAt: 0 }, {
    id, cwd: dirs.work, providerId: 'anthropic', model: 'opus', permissionMode: 'default', createdAt: 0, title: 'Fix the flaky test in the parser',
    engine: 'term', effort: 'high', context: 'Be brief.',
  })
  const s = r.host.getSession(id)!
  for (const [k, v] of Object.entries({ cwd: dirs.work, origin: 'hypernova', state: 'starting', activity: null, stoppedForAway: false, title: 'Fix the flaky test in the parser', providerId: 'anthropic', model: 'opus', permissionMode: 'default', effort: 'high' })) {
    assert.deepEqual(s[k], v, k)
  }
  assert.ok((s.createdAt as number) >= t0)
  assert.deepEqual(r.calls.ensureParsed.at(-1), [id])
  assert.equal(r.sessionsApi.startedTerm('nobody'), null)
})

test('defaults: no model, mode or effort; no prompt; the title "New session"; given title cut to 80; permission mode stored as default', () => {
  const { r, starts } = rig()
  const id = r.sessionsApi.createSharedSession({ cwd: dirs.work, model: '', effort: '', prompt: '  ' })
  assert.deepEqual(starts[0].args, ['--session-id', id])
  assert.equal(r.host.getSession(id)!.title, 'New session')
  assert.equal(r.host.getSession(id)!.model, null)
  assert.equal(r.host.getSession(id)!.permissionMode, 'default')
  assert.equal('effort' in r.host.getSession(id)!, false)
  assert.equal('effort' in r.cfg.managed.get(id), false)
  assert.equal('context' in r.cfg.managed.get(id), false)
  const long = 'T'.repeat(90)
  const id2 = r.sessionsApi.createSharedSession({ cwd: dirs.work, title: long, prompt: 'words' })
  assert.equal(r.host.getSession(id2)!.title, 'T'.repeat(79) + '…')
  const id3 = r.sessionsApi.createSharedSession({ cwd: dirs.work, prompt: 'p'.repeat(100) })
  assert.equal(r.cfg.managed.get(id3).title, 'p'.repeat(79) + '…')
  assert.equal(r.sessionsApi.startedTerm(id3), 'term3')
})

test('a fork: --resume <from> --fork-session --session-id <new id>', () => {
  const { r, starts } = rig()
  const F = sid()
  const id = r.sessionsApi.createSharedSession({ cwd: dirs.work, forkFrom: F, permissionMode: 'acceptEdits' })
  assert.notEqual(id, F)
  assert.deepEqual(starts[0].args, ['--resume', F, '--fork-session', '--session-id', id, '--permission-mode', 'acceptEdits'])
  assert.equal(r.cfg.managed.get(id).engine, 'term')
  assert.equal(r.host.getSession(id)!.permissionMode, 'acceptEdits')
})

test('resuming on the same provider: --resume, the effort it last had (built-in, accepted), the record\'s context, nothing saved, pid null', () => {
  const { r, starts } = rig()
  const R = sid()
  addSession(r, dirs, R, { effort: 'xhigh', origin: 'terminal', pid: 777, title: 'Kept', providerId: 'anthropic' })
  r.cfg.managed.set(R, { id: R, cwd: dirs.work, providerId: 'anthropic', model: 'opus', permissionMode: 'default', createdAt: 1, context: 'From before.' })
  const saves = (r.calls.saveManaged ?? []).length
  const id = r.sessionsApi.createSharedSession({ cwd: dirs.work, resume: R, permissionMode: 'default' })
  assert.equal(id, R)
  assert.deepEqual(r.calls.undelete.at(-1), [R])
  assert.deepEqual(starts[0].args, ['--resume', R, '--permission-mode', 'default', '--effort', 'xhigh', '--append-system-prompt', 'From before.'])
  assert.equal(starts[0].origin, 'terminal')
  assert.equal((r.calls.saveManaged ?? []).length, saves)
  const patch = (r.calls.upsert as any[]).filter(u => u[0] === R).at(-1)[1]
  assert.deepEqual(Object.keys(patch).sort(), ['activity', 'cwd', 'lastActivityAt', 'origin', 'permissionMode', 'pid', 'state', 'stoppedForAway'])
  assert.equal(patch.pid, null)
  assert.equal(patch.permissionMode, 'default')
  assert.equal(r.host.getSession(R)!.title, 'Kept')
  // The given effort wins; the managed record's effort when the session has none; none when not accepted or not built in.
  r.sessionsApi.createSharedSession({ cwd: dirs.work, resume: R, effort: 'low' })
  assert.deepEqual(starts[1].args, ['--resume', R, '--permission-mode', 'default', '--effort', 'low', '--append-system-prompt', 'From before.'])
  r.upsert(R, { effort: null })
  r.cfg.managed.set(R, { ...r.cfg.managed.get(R), effort: 'medium', context: undefined })
  r.sessionsApi.createSharedSession({ cwd: dirs.work, resume: R })
  assert.deepEqual(starts[2].args, ['--resume', R, '--permission-mode', 'default', '--effort', 'medium'])
  r.cfg.managed.set(R, { ...r.cfg.managed.get(R), effort: 'turbo' })
  r.sessionsApi.createSharedSession({ cwd: dirs.work, resume: R })
  assert.deepEqual(starts[3].args, ['--resume', R, '--permission-mode', 'default'])
  r.cfg.managed.set(R, { ...r.cfg.managed.get(R), effort: 'high', providerId: 'other' })
  r.sessionsApi.createSharedSession({ cwd: dirs.work, resume: R })
  assert.deepEqual(starts[4].args, ['--resume', R, '--permission-mode', 'default'], 'not on a provider that isn\'t built in')
  assert.equal(starts[4].env.PROVIDER_ONLY, 'other', 'the managed record\'s provider when none is given')
})

test('resuming a conversation whose transcript was never written: --session-id <it>', () => {
  const { r, starts } = rig()
  const R = sid()
  addSession(r, dirs, R, { transcriptPath: path.join(dirs.work, 'never-written.jsonl') })
  r.sessionsApi.createSharedSession({ cwd: dirs.work, resume: R, prompt: 'hello' })
  assert.deepEqual(starts[0].args, ['--session-id', R, '--permission-mode', 'default', '--', 'hello'])
})

test('resuming onto another provider: the record moves (providerAt, providerFrom), model null; with no record a new one', () => {
  const { r, starts } = rig()
  const R = sid()
  addSession(r, dirs, R, { providerId: 'anthropic', model: 'opus', blocked: { why: 'x' } })
  const rec0 = { id: R, cwd: '/old', providerId: 'anthropic', model: 'opus', permissionMode: 'plan', createdAt: 5, title: 'Old', engine: 'sdk' }
  r.cfg.managed.set(R, rec0)
  const t0 = Date.now()
  r.sessionsApi.createSharedSession({ cwd: dirs.work, resume: R, providerId: 'other' })
  const m = r.cfg.managed.get(R)
  assert.ok(m.providerAt >= t0)
  assert.deepEqual({ ...m, providerAt: 0 }, { ...rec0, providerId: 'other', model: null, engine: 'term', providerAt: 0, providerFrom: 'anthropic' })
  assert.equal(starts[0].env.PROVIDER_ONLY, 'other')
  const s = r.host.getSession(R)!
  assert.equal(s.providerId, 'other')
  assert.equal(s.model, null)
  assert.equal(s.blocked, null)
  assert.equal(s.pid, null)

  const Q = sid()
  addSession(r, dirs, Q, { providerId: 'subscription', createdAt: 42, title: 'Its title' })
  r.sessionsApi.createSharedSession({ cwd: dirs.work, resume: Q, providerId: 'anthropic' })
  const q = r.cfg.managed.get(Q)
  assert.deepEqual({ ...q, providerAt: 0 }, {
    id: Q, cwd: dirs.work, providerId: 'anthropic', model: null, permissionMode: 'default', createdAt: 42, title: 'Its title', engine: 'term', providerAt: 0, providerFrom: 'subscription',
  })
})

test('a deleted provider throws its error and starts nothing; never the default instead', () => {
  const { r, starts } = rig()
  r.cfg.deleted.add('other')
  assert.throws(() => r.sessionsApi.createSharedSession({ cwd: dirs.work, providerId: 'other' }), (e: any) => e.status === 404)
  const R = sid()
  addSession(r, dirs, R, { providerId: 'other' })
  assert.throws(() => r.sessionsApi.createSharedSession({ cwd: dirs.work, resume: R }), (e: any) => e.status === 404)
  assert.equal(starts.length, 0)
  assert.equal((r.calls.saveManaged ?? []).length, 0)
})

// ---------------------------------------------------------------------------
// Change 1

test('change 1: a Bypass start mode reaches the arguments, the session and the record; extraArgs come through untouched; none added when no mode is given', () => {
  const { r, starts } = rig()
  const extra = ['--dangerously-skip-permissions', '--verbose', '--allow-dangerously-skip-permissions', '--permission-mode', 'bypassPermissions', '--permission-mode=bypassPermissions']
  const id = r.sessionsApi.createSharedSession({ cwd: dirs.work, permissionMode: 'bypassPermissions', extraArgs: extra })
  assert.deepEqual(starts[0].args, ['--session-id', id, '--permission-mode', 'bypassPermissions', ...extra])
  assert.equal(r.host.getSession(id)!.permissionMode, 'bypassPermissions')
  assert.equal(r.cfg.managed.get(id).permissionMode, 'bypassPermissions')
  // No mode given: this module adds no argument that allows Bypass.
  const id2 = r.sessionsApi.createSharedSession({ cwd: dirs.work, prompt: 'hello', extraArgs: ['--verbose'] })
  assert.deepEqual(starts[1].args, ['--session-id', id2, '--verbose', '--', 'hello'])
  assert.equal(r.holders.bypassAllowed(starts[1].args), false)
  assert.equal(r.host.getSession(id2)!.permissionMode, 'default')
  assert.equal(r.cfg.managed.get(id2).permissionMode, 'default')
})

test('change 1: resuming a session whose transcript isn\'t known starts it under its own id; --resume only when the file exists', () => {
  const { r, starts } = rig()
  // Not known to the host.
  const U = sid()
  r.sessionsApi.createSharedSession({ cwd: dirs.work, resume: U })
  assert.deepEqual(starts[0].args, ['--session-id', U, '--permission-mode', 'default'])
  // Known, transcriptPath missing; and empty.
  const M = sid()
  addSession(r, dirs, M)
  delete (r.host.getSession(M) as any).transcriptPath
  r.sessionsApi.createSharedSession({ cwd: dirs.work, resume: M })
  assert.deepEqual(starts[1].args, ['--session-id', M, '--permission-mode', 'default'])
  r.upsert(M, { transcriptPath: '' })
  r.sessionsApi.createSharedSession({ cwd: dirs.work, resume: M })
  assert.deepEqual(starts[2].args, ['--session-id', M, '--permission-mode', 'default'])
  // Names a file that doesn't exist; one that does.
  r.upsert(M, { transcriptPath: path.join(dirs.work, 'not-there.jsonl') })
  r.sessionsApi.createSharedSession({ cwd: dirs.work, resume: M })
  assert.deepEqual(starts[3].args, ['--session-id', M, '--permission-mode', 'default'])
  const there = path.join(dirs.work, `${M}-there.jsonl`)
  fs.writeFileSync(there, '{}\n')
  r.upsert(M, { transcriptPath: there })
  r.sessionsApi.createSharedSession({ cwd: dirs.work, resume: M })
  assert.deepEqual(starts[4].args, ['--resume', M, '--permission-mode', 'default'])
})

test('change 1: a provider given when resuming is a move, the same one included; without one nothing about the provider is saved or set', () => {
  const { r, starts } = rig()
  const R = sid()
  addSession(r, dirs, R, { providerId: 'anthropic', model: 'opus', blocked: { why: 'x' } })
  const rec0 = { id: R, cwd: '/old', providerId: 'anthropic', model: 'opus', permissionMode: 'plan', createdAt: 5, title: 'Old', engine: 'sdk' }
  r.cfg.managed.set(R, rec0)
  const t0 = Date.now()
  r.sessionsApi.createSharedSession({ cwd: dirs.work, resume: R, providerId: 'anthropic' })
  const m = r.cfg.managed.get(R)
  assert.ok(m.providerAt >= t0)
  assert.deepEqual({ ...m, providerAt: 0 }, { ...rec0, providerId: 'anthropic', model: null, engine: 'term', providerAt: 0, providerFrom: 'anthropic' })
  assert.equal(starts[0].env.PROVIDER_ONLY, 'anthropic')
  const s = r.host.getSession(R)!
  assert.equal(s.providerId, 'anthropic')
  assert.equal(s.model, null)
  assert.equal(s.blocked, null)
  assert.equal(s.pid, null)
  // No record: a new one, from the session.
  const Q = sid()
  addSession(r, dirs, Q, { providerId: 'subscription', createdAt: 42, title: 'Its title' })
  r.sessionsApi.createSharedSession({ cwd: dirs.work, resume: Q, providerId: 'subscription' })
  assert.deepEqual({ ...r.cfg.managed.get(Q), providerAt: 0 }, {
    id: Q, cwd: dirs.work, providerId: 'subscription', model: null, permissionMode: 'default', createdAt: 42, title: 'Its title', engine: 'term', providerAt: 0, providerFrom: 'subscription',
  })
  // No providerId: nothing saved, nothing about the provider set.
  const P = sid()
  addSession(r, dirs, P, { providerId: 'anthropic', model: 'opus', blocked: { why: 'y' } })
  const saves = (r.calls.saveManaged ?? []).length
  r.sessionsApi.createSharedSession({ cwd: dirs.work, resume: P })
  assert.equal((r.calls.saveManaged ?? []).length, saves)
  const patch = (r.calls.upsert as any[]).filter(u => u[0] === P).at(-1)[1]
  assert.equal('providerId' in patch || 'model' in patch || 'blocked' in patch, false)
  assert.equal(r.host.getSession(P)!.model, 'opus')
})

// ---------------------------------------------------------------------------
// Change 4: a session that comes back always gets a mode.

/** The source session's mode as the table names it; `absent` deletes it from the session record. */
const CHANGE4_TABLE: [string | undefined, string][] = [
  ['default', 'default'], ['manual', 'manual'], ['acceptEdits', 'acceptEdits'], ['auto', 'auto'], ['plan', 'plan'], ['dontAsk', 'dontAsk'],
  ['bypassPermissions', 'default'], [undefined, 'default'], ['', 'default'], ['sometimesAsk', 'default'],
]
function withMode(r: Rig, id: string, mode: string | undefined) {
  addSession(r, dirs, id, { permissionMode: mode })
  if (mode === undefined) delete (r.host.getSession(id) as any).permissionMode
}

test('change 4: resuming with no mode passed comes back in the session\'s own mode when it is one of the six, else default', () => {
  const { r, starts } = rig()
  for (const [mode, want] of CHANGE4_TABLE) {
    for (const given of [undefined, null, '']) {
      const R = sid()
      withMode(r, R, mode)
      const i = starts.length
      r.sessionsApi.createSharedSession({ cwd: dirs.work, resume: R, permissionMode: given as any })
      assert.deepEqual(starts[i].args, ['--resume', R, '--permission-mode', want], `${mode} (given ${JSON.stringify(given)})`)
      const patch = (r.calls.upsert as any[]).filter(u => u[0] === R).at(-1)[1]
      assert.equal(patch.permissionMode, want)
      assert.equal(r.host.getSession(R)!.permissionMode, want)
    }
  }
  // The managed record's mode when the session record has none (not a string).
  for (const [mode, want] of CHANGE4_TABLE) {
    const R = sid()
    withMode(r, R, undefined)
    r.cfg.managed.set(R, { id: R, cwd: dirs.work, providerId: 'anthropic', model: null, permissionMode: mode, createdAt: 1 })
    const i = starts.length
    r.sessionsApi.createSharedSession({ cwd: dirs.work, resume: R })
    assert.deepEqual(starts[i].args, ['--resume', R, '--permission-mode', want], `managed ${mode}`)
    assert.equal(r.host.getSession(R)!.permissionMode, want)
  }
  // The session record's string wins over the managed record's.
  const B = sid()
  withMode(r, B, 'acceptEdits')
  r.cfg.managed.set(B, { id: B, cwd: dirs.work, providerId: 'anthropic', model: null, permissionMode: 'plan', createdAt: 1 })
  r.sessionsApi.createSharedSession({ cwd: dirs.work, resume: B })
  assert.deepEqual(starts.at(-1).args, ['--resume', B, '--permission-mode', 'acceptEdits'])
  // A session the host doesn't know, with no record: default (and --session-id, as change 1 says).
  const U = sid()
  r.sessionsApi.createSharedSession({ cwd: dirs.work, resume: U })
  assert.deepEqual(starts.at(-1).args, ['--session-id', U, '--permission-mode', 'default'])
  assert.equal(r.host.getSession(U)!.permissionMode, 'default')
  // Moving provider: the record keeps its own permissionMode; the session gets the mode it comes back in.
  const P = sid()
  withMode(r, P, 'plan')
  r.cfg.managed.set(P, { id: P, cwd: dirs.work, providerId: 'anthropic', model: 'opus', permissionMode: 'dontAsk', createdAt: 1 })
  r.sessionsApi.createSharedSession({ cwd: dirs.work, resume: P, providerId: 'subscription' })
  assert.deepEqual(starts.at(-1).args, ['--resume', P, '--permission-mode', 'plan'])
  assert.equal(r.cfg.managed.get(P).permissionMode, 'dontAsk')
  assert.equal(r.host.getSession(P)!.permissionMode, 'plan')
})

test('change 4: a fork with no mode passed comes back in its source\'s mode: the arguments, the new session and the managed record', () => {
  const { r, starts } = rig()
  for (const [mode, want] of CHANGE4_TABLE) {
    for (const given of [undefined, null, '']) {
      const F = sid()
      withMode(r, F, mode)
      const i = starts.length
      const id = r.sessionsApi.createSharedSession({ cwd: dirs.work, forkFrom: F, permissionMode: given as any })
      assert.notEqual(id, F)
      assert.deepEqual(starts[i].args, ['--resume', F, '--fork-session', '--session-id', id, '--permission-mode', want], `${mode} (given ${JSON.stringify(given)})`)
      assert.equal(r.host.getSession(id)!.permissionMode, want)
      assert.equal(r.cfg.managed.get(id).permissionMode, want)
      assert.equal(r.host.getSession(F)!.permissionMode, mode, 'the source is untouched')
    }
  }
  // The managed record's mode when the source's session record has none.
  for (const [mode, want] of CHANGE4_TABLE) {
    const F = sid()
    withMode(r, F, undefined)
    r.cfg.managed.set(F, { id: F, cwd: dirs.work, providerId: 'anthropic', model: null, permissionMode: mode, createdAt: 1 })
    const id = r.sessionsApi.createSharedSession({ cwd: dirs.work, forkFrom: F })
    assert.deepEqual(starts.at(-1).args, ['--resume', F, '--fork-session', '--session-id', id, '--permission-mode', want], `managed ${mode}`)
    assert.equal(r.host.getSession(id)!.permissionMode, want)
    assert.equal(r.cfg.managed.get(id).permissionMode, want)
  }
})

test('change 4: a mode the caller passes is used as it is, resuming and forking', () => {
  const { r, starts } = rig()
  for (const given of ['bypassPermissions', 'default', 'acceptEdits', 'somethingNew']) {
    const R = sid()
    withMode(r, R, 'plan')
    r.sessionsApi.createSharedSession({ cwd: dirs.work, resume: R, permissionMode: given })
    assert.deepEqual(starts.at(-1).args, ['--resume', R, '--permission-mode', given])
    assert.equal(r.host.getSession(R)!.permissionMode, given)
    const id = r.sessionsApi.createSharedSession({ cwd: dirs.work, forkFrom: R, permissionMode: given })
    assert.deepEqual(starts.at(-1).args, ['--resume', R, '--fork-session', '--session-id', id, '--permission-mode', given])
    assert.equal(r.host.getSession(id)!.permissionMode, given)
    assert.equal(r.cfg.managed.get(id).permissionMode, given)
  }
})

test('change 4: a brand-new conversation with no mode passed has no --permission-mode and records default (unchanged)', () => {
  const { r, starts } = rig()
  for (const given of [undefined, null, '']) {
    const id = r.sessionsApi.createSharedSession({ cwd: dirs.work, prompt: 'hi', permissionMode: given as any })
    assert.deepEqual(starts.at(-1).args, ['--session-id', id, '--', 'hi'])
    assert.equal(r.host.getSession(id)!.permissionMode, 'default')
    assert.equal(r.cfg.managed.get(id).permissionMode, 'default')
  }
})
