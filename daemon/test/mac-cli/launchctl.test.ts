// R7–R13: reading launchctl's answers, and loading, unloading and asking about the agent.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import * as fs from 'node:fs'
import * as path from 'node:path'
import {
  agentState, agentTarget, disabledIn, guiDomain, guiSession, installAgent, parseLaunchPrint, plistText, removeAgent,
} from '../../src/cli/launchd.ts'
import { LAUNCH_LABEL } from '../../src/platform.ts'
import {
  BOOTSTRAP_ERROR, DOMAIN, NO_DOMAIN_ERROR, RUNNING_PID, TARGET, disabledText, disposeAfter, makeWorld, runningBlock,
} from './world.ts'

const NODE = '/opt/homebrew/bin/node'

test('R7: launchctl print gives the job’s own state and pid, not a nested block’s', () => {
  const running = runningBlock(4711)
  // The nested endpoints block says "state = idle" after the job's own state line.
  assert.ok(running.indexOf('state = running') < running.indexOf('state = idle'))
  assert.deepEqual(parseLaunchPrint(running), { state: 'running', pid: 4711 })
})

test('R7: a stopped job has its state word and no pid; empty text has neither', () => {
  assert.deepEqual(parseLaunchPrint(runningBlock(null, 'waiting')), { state: 'waiting', pid: null })
  assert.deepEqual(parseLaunchPrint(''), { state: null, pid: null })
})

test('R7: a pid of zero counts as no pid', () => {
  const text = `${TARGET} = {\n\tstate = exited\n\tpid = 0\n}\n`
  assert.deepEqual(parseLaunchPrint(text), { state: 'exited', pid: null })
})

test('R8: print-disabled marks the agent disabled for “disabled” and “true” only, on its own line', () => {
  assert.equal(disabledIn(disabledText('disabled')), true)
  assert.equal(disabledIn(disabledText('true')), true)
  assert.equal(disabledIn(disabledText('enabled')), false)
  assert.equal(disabledIn(disabledText('false')), false)
  const otherOnly = disabledText('disabled', 'com.sample.another.agent')
  assert.equal(disabledIn(otherOnly), false)
  assert.equal(disabledIn(otherOnly, 'com.sample.another.agent'), true)
  assert.equal(disabledIn(''), false)
})

test('R9: guiSession is ok with someone at the screen and gives launchctl’s words without', async (t) => {
  const w = disposeAfter(t, makeWorld())
  assert.deepEqual(await guiSession(w.m), { ok: true, why: '' })
  const call = w.tools.calls.at(-1)!
  assert.equal(call.program, '/bin/launchctl')
  assert.deepEqual(call.args, ['print', DOMAIN])
  assert.equal(call.options?.timeoutMs, 30000)

  w.launchd.screen = false
  assert.deepEqual(await guiSession(w.m), { ok: false, why: NO_DOMAIN_ERROR })
})

test('R9: guiSession prefers launchctl’s first error line, then its output, then names the command and exit code', async (t) => {
  const w = disposeAfter(t, makeWorld())
  w.launchd.screen = false
  // The error output is trimmed as a whole, then its first line taken as it stands: the blank line and the
  // leading spaces go, the spaces after the first line's words (before its line break) stay.
  w.launchd.noScreen = { code: 113, stdout: 'Usage: launchctl print <domain-target>\n', stderr: `\n  ${NO_DOMAIN_ERROR}  \nsecond sample line\n` }
  assert.deepEqual(await guiSession(w.m), { ok: false, why: `${NO_DOMAIN_ERROR}  ` })

  // Error output of white space only is still the error output that's picked (only an empty string falls
  // back to standard output). Trimmed, it is empty, so `why` is the sentence naming the command and exit
  // code, with nothing taken from standard output's words.
  w.launchd.noScreen = { code: 113, stdout: `\n\t${NO_DOMAIN_ERROR}\n`, stderr: ' \n \n' }
  const blank = await guiSession(w.m)
  assert.equal(blank.ok, false)
  assert.ok(blank.why.includes('launchctl'), blank.why)
  assert.ok(blank.why.includes('113'), blank.why)
  assert.ok(!blank.why.includes(NO_DOMAIN_ERROR), blank.why)

  w.launchd.noScreen = { code: 113, stdout: '  Domain gui/517 is not booted (sample words)\nmore\n', stderr: '' }
  assert.deepEqual(await guiSession(w.m), { ok: false, why: 'Domain gui/517 is not booted (sample words)' })

  w.launchd.noScreen = { code: 125, stdout: '', stderr: '' }
  const quiet = await guiSession(w.m)
  assert.equal(quiet.ok, false)
  assert.ok(quiet.why.includes('launchctl'), quiet.why)
  assert.ok(quiet.why.includes('125'), quiet.why)
})

test('R10: installing over a loaded job writes a 0644 list, unloads, enables and bootstraps in that order', async (t) => {
  const w = disposeAfter(t, makeWorld())
  const { m } = w
  w.launchd.loaded = true
  // An older file with other modes is already there.
  fs.mkdirSync(m.serviceDir, { recursive: true })
  fs.writeFileSync(m.serviceFile, 'old', { mode: 0o600 })
  fs.chmodSync(m.serviceFile, 0o600)

  await installAgent(m, NODE, { stepMs: 0 })

  assert.equal(guiDomain(m), DOMAIN)
  assert.equal(agentTarget(m), TARGET)
  assert.equal(fs.statSync(m.serviceFile).mode & 0o777, 0o644)
  assert.equal(fs.readFileSync(m.serviceFile, 'utf8'), plistText(m, NODE))
  assert.ok(fs.statSync(m.logDir).isDirectory())
  assert.deepEqual(w.tools.launchctlCalls(), [
    ['bootout', TARGET],
    ['print', TARGET],
    ['enable', TARGET],
    ['bootstrap', DOMAIN, m.serviceFile],
  ])
  assert.ok(w.tools.calls.every((c) => c.program === '/bin/launchctl'))
  assert.equal(w.launchd.loaded, true)
})

test('R10: installing on a fresh home creates the agents folder and a 0644 list', async (t) => {
  const w = disposeAfter(t, makeWorld())
  assert.equal(fs.existsSync(w.m.serviceDir), false)
  await installAgent(w.m, NODE, { stepMs: 0 })
  assert.equal(fs.statSync(w.m.serviceFile).mode & 0o777, 0o644)
  assert.ok(fs.statSync(w.m.logDir).isDirectory())
})

test('R11: bootstrap is tried again until it works, up to four times', async (t) => {
  const w = disposeAfter(t, makeWorld())
  w.launchd.failBootstraps = 2
  await installAgent(w.m, NODE, { stepMs: 0 })
  assert.equal(w.tools.launchctlCalls().filter((a) => a[0] === 'bootstrap').length, 3)
  assert.equal(w.launchd.loaded, true)
})

test('R11: four failed bootstraps reject with launchctl’s own words', async (t) => {
  const w = disposeAfter(t, makeWorld())
  w.launchd.failBootstraps = Infinity
  await assert.rejects(installAgent(w.m, NODE, { stepMs: 0 }), (e: unknown) => {
    assert.ok(e instanceof Error)
    assert.equal(e.message, `launchctl bootstrap ${DOMAIN}: ${BOOTSTRAP_ERROR}`)
    return true
  })
  const boots = w.tools.launchctlCalls().filter((a) => a[0] === 'bootstrap')
  assert.equal(boots.length, 4)
  for (const b of boots) assert.deepEqual(b, ['bootstrap', DOMAIN, w.m.serviceFile])
})

test('R11: a bootstrap failing with no words names its exit code', async (t) => {
  const w = disposeAfter(t, makeWorld())
  w.launchd.failBootstraps = Infinity
  w.launchd.bootstrapError = ''
  await assert.rejects(installAgent(w.m, NODE, { stepMs: 0 }), { message: `launchctl bootstrap ${DOMAIN}: exit 5` })
})

test('R12: removing a loaded agent boots it out and deletes its file, with no notes', async (t) => {
  const w = disposeAfter(t, makeWorld())
  fs.mkdirSync(w.m.serviceDir, { recursive: true })
  fs.writeFileSync(w.m.serviceFile, plistText(w.m, NODE))
  w.launchd.loaded = true
  assert.deepEqual(await removeAgent(w.m, { stepMs: 0 }), [])
  assert.equal(fs.existsSync(w.m.serviceFile), false)
  assert.ok(w.tools.launchctlCalls().some((a) => a[0] === 'bootout' && a[1] === TARGET))
  assert.equal(w.launchd.loaded, false)
})

test('R12: removing an agent launchd doesn’t have runs no bootout and gives no notes', async (t) => {
  const w = disposeAfter(t, makeWorld())
  assert.deepEqual(await removeAgent(w.m, { stepMs: 0 }), [])
  assert.equal(w.tools.launchctlCalls().some((a) => a[0] === 'bootout'), false)
  assert.equal(fs.existsSync(w.m.serviceFile), false)
})

test('R12: a launchd that keeps the job gives a note with the bootout line', async (t) => {
  const w = disposeAfter(t, makeWorld())
  fs.mkdirSync(w.m.serviceDir, { recursive: true })
  fs.writeFileSync(w.m.serviceFile, plistText(w.m, NODE))
  w.launchd.loaded = true
  w.launchd.sticky = true
  const notes = await removeAgent(w.m, { stepMs: 0 })
  assert.equal(notes.length, 1)
  assert.ok(notes[0].includes(LAUNCH_LABEL), notes[0])
  assert.ok(notes[0].includes(`launchctl bootout ${TARGET}`), notes[0])
  assert.equal(notes[0], `launchd still has ${LAUNCH_LABEL}: launchctl bootout ${TARGET}`)
  assert.equal(fs.existsSync(w.m.serviceFile), false)
})

function withFile(w: ReturnType<typeof makeWorld>): void {
  fs.mkdirSync(path.dirname(w.m.serviceFile), { recursive: true })
  fs.writeFileSync(w.m.serviceFile, plistText(w.m, NODE))
}

test('R13: a loaded, running, enabled agent with its file is installed, enabled and active with its pid', async (t) => {
  const w = disposeAfter(t, makeWorld())
  withFile(w)
  w.launchd.loaded = true
  assert.deepEqual(await agentState(w.m), { installed: true, enabled: true, active: true, pid: RUNNING_PID })
})

test('R13: an agent disabled in print-disabled is not enabled', async (t) => {
  const w = disposeAfter(t, makeWorld())
  withFile(w)
  w.launchd.loaded = true
  w.launchd.disabled = disabledText('disabled')
  assert.deepEqual(await agentState(w.m), { installed: true, enabled: false, active: true, pid: RUNNING_PID })
})

test('R13: a loaded job that isn’t running, without its file, is nothing', async (t) => {
  const w = disposeAfter(t, makeWorld())
  w.launchd.loaded = true
  w.launchd.jobText = runningBlock(null, 'waiting')
  assert.deepEqual(await agentState(w.m), { installed: false, enabled: false, active: false, pid: null })
})

test('R13: a job with a pid counts as active even when its state isn’t “running”', async (t) => {
  const w = disposeAfter(t, makeWorld())
  withFile(w)
  w.launchd.loaded = true
  w.launchd.jobText = runningBlock(31337, 'exiting')
  assert.deepEqual(await agentState(w.m), { installed: true, enabled: true, active: true, pid: 31337 })
})

test('R13: a job launchd doesn’t have is nothing', async (t) => {
  const w = disposeAfter(t, makeWorld())
  assert.deepEqual(await agentState(w.m), { installed: false, enabled: false, active: false, pid: null })
})
