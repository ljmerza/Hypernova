// Claude Code's own plugins (2.1.332 on, from its reserved `builtin` marketplace): listed and marked, never changed from
// a client. The list is what the real 2.1.332 printed in a throwaway HOME with one plugin of ours installed and
// cc-plugin-privacy turned off (fixtures/plugin-lists/claude-2.1.332.json, the scratch path shortened to /scratch).
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, readFileSync, rmSync } from 'node:fs'
import { join } from 'node:path'
import { scratchDir } from './helpers/e2e.ts'

const scratch = scratchDir('hn-builtin-plugins-')
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'claude')
process.env.HOME = join(scratch, 'home')
mkdirSync(process.env.HOME, { recursive: true })
mkdirSync(process.env.CLAUDE_CONFIG_DIR, { recursive: true })

const { extrasRoute, useExtrasCli } = await import('../src/agent-extras.ts')

const RECORDED = readFileSync(new URL('./fixtures/plugin-lists/claude-2.1.332.json', import.meta.url), 'utf8')
const ran: string[][] = []
useExtrasCli(async (_agent, args) => {
  ran.push(args)
  if (args[1] === 'marketplace') return { code: 0, stderr: '', stdout: '[]' }
  if (args[1] === 'list') return { code: 0, stderr: '', stdout: RECORDED }
  return { code: 0, stderr: '', stdout: JSON.stringify({ outcome: 'ok', message: 'done' }) }
})
after(() => {
  useExtrasCli(null)
  rmSync(scratch, { recursive: true, force: true })
})

/** One call to the plugin routes, as the HTTP layer makes it: the answer, or the refusal it threw. */
async function call(method: string, target: string, body?: unknown): Promise<{ status: number; body: any }> {
  let got: { status: number; body: any } | null = null
  const deps = { folders: () => [], body: async () => body, changed: () => {} }
  const url = new URL(`http://x${target}`)
  let answered = false
  try {
    answered = await extrasRoute(url.pathname, method, url, {} as never, (_res, status, b) => { got = { status, body: b } }, deps)
  } catch (e: any) {
    if (typeof e?.status !== 'number') throw e
    return { status: e.status, body: { code: e.code, message: e.message } }
  }
  assert.ok(answered, `${method} ${target} answered`)
  return got!
}

test('the list marks Claude Code’s own plugins as shipped, and only them', async () => {
  const r = await call('GET', '/api/engines/extensions?engine=claude')
  assert.equal(r.status, 200)
  const rows = r.body.extensions.map((p: any) => [p.ref, p.shipped === true, p.isOn])
  assert.deepEqual(rows, [
    ['hello@testmp', false, true],
    ['cc-plugin-agents-md@builtin', true, true],
    ['cc-plugin-plugin-authoring@builtin', true, true],
    ['cc-plugin-privacy@builtin', true, false],
  ])
  assert.equal('shipped' in r.body.extensions[0], false, 'an ordinary plugin has no shipped key')
  assert.equal(r.body.extensions[1].marketplace, 'builtin')
  assert.ok(!JSON.stringify(r.body).includes('/scratch'), 'no install path reaches a client')
})

test('every change to a built-in plugin is refused with a sentence, and Claude Code is never asked', async () => {
  const changes: Array<[string, Record<string, unknown>]> = [
    ['/api/engines/extensions/drop', { reach: 'user' }],
    ['/api/engines/extensions/upgrade', { reach: 'user', confirmRun: true }],
    ['/api/engines/extensions/switch-on-off', { reach: 'user', isOn: false }],
    ['/api/engines/extensions/options', { readings: { instructionFiles: 'claude-md' } }],
    ['/api/engines/extensions/add', { reach: 'user', confirmRun: true }],
  ]
  for (const [path, more] of changes) {
    ran.length = 0
    const r = await call('POST', path, { engine: 'claude', extension: 'cc-plugin-agents-md@builtin', ...more })
    assert.equal(r.status, 400, path)
    assert.equal(r.body.code, 'built_in_stays', path)
    assert.equal(r.body.message, 'That plugin comes with Claude Code, so it can’t be changed here.', path)
    assert.deepEqual(ran, [], `${path} ran nothing`)
  }
})

test('the same changes to an ordinary plugin still reach Claude Code', async () => {
  ran.length = 0
  const r = await call('POST', '/api/engines/extensions/switch-on-off', { engine: 'claude', extension: 'hello@testmp', reach: 'user', isOn: false })
  assert.equal(r.status, 200)
  assert.deepEqual(ran.at(-1), ['plugin', 'disable', '--json', '--scope', 'user', 'hello@testmp'])
})

test('a built-in plugin’s details can still be read', async () => {
  const r = await call('GET', '/api/engines/extensions/one?engine=claude&extension=cc-plugin-privacy@builtin')
  assert.equal(r.status, 200)
  assert.equal(r.body.ref, 'cc-plugin-privacy@builtin')
})
