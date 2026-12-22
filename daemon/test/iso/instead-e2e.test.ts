// "Always use isolated agents" (iso/instead.ts) with the real Claude Code, run through the Agent SDK as the server runs a
// session for a person, with the server's own hooks, against the scripted model: what is looked at is what the model gets back
// for its sub-agent call, and whether a helper ran. No terminal and no Docker. Skipped where Claude Code isn't installed (CI).
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { writeFileSync } from 'node:fs'
import { join } from 'node:path'
import { CLAUDE_MISSING, locateClaude, sleep } from '../helpers/e2e.ts'
import { endRecorded, pairedDaemon, throwaway, trustFolders, until as waitFor, useProvider } from '../helpers/kit.ts'

const realClaude = locateClaude()
const skip = process.platform !== 'linux' ? 'isolated sessions run on a Linux server only' : realClaude ? false : CLAUDE_MISSING
const place = await throwaway('hn-instead-e2e-', { clean: true, quiet: true, ports: true, make: ['proj', 'support/iso'], env: { HYPERNOVA_NO_DEV_APK: '1', ...(realClaude ? { CLAUDE_BIN: realClaude } : {}) } })
const proj = place.at('proj')
const claudeDir = place.claude!
const T = '[Hypernova test]'
const MARK = 'chose “Always use isolated agents”'

/** Each main request's last user content, and each helper's request, by the words of the turn. */
const results: string[] = []
const helpers: string[] = []
const { launchStub } = await import('../fake-provider/server.ts')
const fake = await launchStub({
  dir: place.at('fake'),
  script: (_sid, body) => {
    if (!(body.tools?.length && body.stream === true)) return null
    const users = (body.messages ?? []).filter((m: any) => m.role === 'user')
    const first = JSON.stringify(users[0]?.content ?? '')
    const last = JSON.stringify(users.at(-1)?.content ?? '')
    const helper = /helper words \w+/.exec(first)?.[0]
    if (helper) {
      helpers.push(helper)
      return { blocks: [{ text: 'Helped.' }], outputTokens: 5 }
    }
    const asked = /please send (\w+) twice/.exec(last)
    const call = (name: string) => ({ blocks: [{ tool: 'Agent', input: { description: 'a helper', prompt: `helper words ${name}`, subagent_type: 'general-purpose' } }], outputTokens: 20 })
    if (asked) return call(asked[1]!)
    if (last.includes('tool_result')) {
      results.push(last)
      const name = /please send (\w+) twice/.exec(JSON.stringify(users))?.[1]
      if (last.includes(MARK)) return call(name!)
    }
    return { blocks: [{ text: 'Noted by the stand-in.' }], outputTokens: 10 }
  },
})
useProvider(claudeDir, fake.url)
trustFolders(claudeDir, [proj])
writeFileSync(join(place.support, 'iso', 'image.json'), JSON.stringify({ id: `sha256:${'a'.repeat(64)}`, builtTime: 1, from: '/opt/server' }))
writeFileSync(join(place.support, 'iso', 'token'), JSON.stringify({ name: 'ANTHROPIC_AUTH_TOKEN', value: 'standin-000111222' }), { mode: 0o600 })

const { settings } = await import('../../src/store.ts')
const hub = await import('../../src/hub.ts')
const hooks = await import('../../src/hooks.ts')
const { createChat, deliverPrompt } = await import('../../src/runner.ts')
const daemon = await pairedDaemon({ start: 'later', token: 'instead-e2e-test-device-token-012345678' })
const S = settings as Record<string, unknown>

before(async () => {
  if (skip) return
  Object.assign(S, { isolated: true, isolatedCommand: true, isolatedNote: true, isolatedNoteMode: 'always' })
  hooks.setupIntegration()
  await daemon.open()
})
after(async () => {
  await daemon.close()
  endRecorded([join(claudeDir, 'sessions')])
  fake.server.closeAllConnections?.()
  await fake.close()
  await sleep(1500)
})

async function turn(name: string): Promise<void> {
  const id = createChat({ cwd: proj, title: `${T} ${name}` } as never) as unknown as string
  await deliverPrompt(id, `${T} please send ${name} twice`)
  await waitFor('its turn to end', () => hub.getChat(id)?.condition === 'resting' && results.some((r) => r.length > 0), { ms: 60_000, every: 150 })
  await sleep(1500)
}

test('a sub-agent is sent back to the model with where to go, and the same one asked again runs', { skip, timeout: 120_000 }, async () => {
  results.length = 0
  await turn('alpha')
  assert.ok(results[0]?.includes(MARK), results[0])
  assert.ok(results[0]!.includes('"is_error":true'), results[0])
  assert.ok(helpers.includes('helper words alpha'), 'the second ask ran')
  assert.equal(results.filter((r) => r.includes(MARK)).length, 1, 'sent back once')
})

test('in “Tell them they can” the sub-agent runs as ever', { skip, timeout: 120_000 }, async () => {
  results.length = 0
  delete S.isolatedNoteMode
  await turn('bravo')
  assert.equal(results.filter((r) => r.includes(MARK)).length, 0)
  assert.ok(helpers.includes('helper words bravo'))
})
