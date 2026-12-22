// The note at a session's start (iso/note.ts, hooks/integration.ts) with the real Claude Code, in a throwaway home with the
// server's own hooks, against the scripted model: what is looked at is each request as the model gets it. In a file of its own,
// and skipped where Claude Code isn't installed (CI). No Docker: nothing isolated is started here (isolated-e2e.test.ts does).
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { spawn } from 'node:child_process'
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs'
import { createServer, type Server } from 'node:net'
import { join } from 'node:path'
import { CLAUDE_MISSING, locateClaude, sleep } from '../helpers/e2e.ts'
import { endRecorded, pairedDaemon, throwaway, trustFolders, until as waitFor, useProvider } from '../helpers/kit.ts'

const realClaude = locateClaude()
const skip = process.platform !== 'linux' ? 'isolated sessions run on a Linux server only' : realClaude ? false : CLAUDE_MISSING
const place = await throwaway('hn-note-e2e-', { clean: true, quiet: true, ports: true, make: ['proj', 'support/iso'], env: { HYPERNOVA_NO_DEV_APK: '1', ...(realClaude ? { CLAUDE_BIN: realClaude } : {}) } })
const proj = place.at('proj')
const claudeDir = place.claude!
const T = '[Hypernova test]'

type Asked = { sid: string; text: string; hasTools: boolean; isMain: boolean }
const asked: Asked[] = []
const { launchStub } = await import('../fake-provider/server.ts')
const fake = await launchStub({
  dir: place.at('fake'),
  script: (sid, body) => {
    const text = JSON.stringify(body)
    const users = (body.messages ?? []).filter((m: any) => m.role === 'user')
    const last = JSON.stringify(users.at(-1)?.content ?? '')
    const isMain = !text.includes('helper words')
    if (body.stream === true && body.tools?.length) asked.push({ sid, text, hasTools: true, isMain })
    else asked.push({ sid, text, hasTools: false, isMain })
    if (!(body.tools?.length && body.stream === true)) return null
    if (last.includes(`${T} send a helper`)) return { blocks: [{ tool: 'Agent', input: { description: 'a helper', prompt: 'helper words', subagent_type: 'general-purpose' } }], outputTokens: 20 }
    return { blocks: [{ text: 'Noted by the stand-in.' }], outputTokens: 10 }
  },
})
useProvider(claudeDir, fake.url)
trustFolders(claudeDir, [proj])
// Everything a start needs is on record, so the note is given; nothing here starts one.
writeFileSync(join(place.support, 'iso', 'image.json'), JSON.stringify({ id: `sha256:${'a'.repeat(64)}`, builtTime: 1, from: '/opt/server' }))
writeFileSync(join(place.support, 'iso', 'token'), JSON.stringify({ name: 'ANTHROPIC_AUTH_TOKEN', value: 'standin-000111222' }), { mode: 0o600 })

const { settings, hookKey } = await import('../../src/store.ts')
const hub = await import('../../src/hub.ts')
const hooks = await import('../../src/hooks.ts')
const { ALWAYS_NOTE, NOTE } = await import('../../src/iso/note.ts')
const { createSharedChat, scanTtys, ttyOf, ttyScreen, watchDialogs } = await import('../../src/terms.ts')
const { listShortcuts } = await import('../../src/commands.ts')
const daemon = await pairedDaemon({ start: 'later', token: 'note-e2e-test-device-token-0123456789' })
const S = settings as Record<string, unknown>
const until = (what: string, check: () => unknown, ms = 60_000) => waitFor(what, check, { ms, every: 150 })
const times = (text: string): number => text.split(NOTE).length - 1
/** The request that brought [words] to the model, with Claude Code's tools. */
const requestWith = (words: string): Asked | undefined => asked.find((a) => a.hasTools && a.isMain && a.text.includes(words))
const log = () => readFileSync(join(place.logs, 'daemon.log'), 'utf8')
const toldCount = () => log().split('isolated note: told').length - 1

const timers: NodeJS.Timeout[] = []
before(async () => {
  if (skip) return
  Object.assign(S, { isolated: true, isolatedCommand: true, isolatedNote: true })
  hooks.setupIntegration()
  await daemon.open()
  timers.push(setInterval(hub.scanRegistry, 300), setInterval(hub.scanTranscripts, 200), setInterval(scanTtys, 300), setInterval(watchDialogs, 600))
})
let hung: Server | null = null
after(async () => {
  for (const t of timers) clearInterval(t)
  hung?.close()
  await daemon.close()
  endRecorded([join(place.support, 'terms'), join(claudeDir, 'sessions')])
  fake.server.closeAllConnections?.()
  await fake.close()
  await sleep(1500)
})

const settingsFile = join(claudeDir, 'settings.json')
const hooksNow = () => JSON.parse(readFileSync(settingsFile, 'utf8')).hooks
const say = async (id: string, content: string) => {
  const r = await daemon.call('POST', `/api/chats/${id}/say`, { content, park: true })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  return r.json.chat.ref as string
}
const rests = (id: string) => until(`${id.slice(0, 8)} to rest`, () => hub.getChat(id)?.condition === 'resting' && ttyOf(id) != null)
const screen = async (id: string) => (await ttyScreen(ttyOf(id)!))?.text ?? ''
async function session(words: string, extraArgs: string[] = []): Promise<string> {
  const id = createSharedChat({ cwd: proj, prompt: `${T} ${words}`, permissionMode: 'default', extraArgs })
  await until(`“${words}” to reach the model`, () => requestWith(words))
  await rests(id)
  return id
}
const quit = async (id: string) => {
  const pid = JSON.parse(readFileSync(join(place.support, 'terms', `${ttyOf(id)}.json`), 'utf8')).pid
  process.kill(pid, 'SIGTERM')
  await until('it to end', () => hub.getChat(id)?.condition === 'over')
}

test('an install from before: the http hook there is never called, so no note; brought up to date by itself, the note is given', { skip, timeout: 120_000 }, async () => {
  const s = JSON.parse(readFileSync(settingsFile, 'utf8'))
  s.hooks.SessionStart = [{ hooks: [{ type: 'http', url: `http://127.0.0.1:${daemon.local}/hooks/${hookKey}`, timeout: 10 }] }]
  writeFileSync(settingsFile, JSON.stringify(s))
  await session('alpha before')
  assert.equal(times(requestWith('alpha before')!.text), 0)
  assert.equal(toldCount(), 0, 'the server was never asked')
  assert.equal(hooks.hookSetupStatus().hooks.installed, true)
  assert.equal(hooks.fillHookGaps(), true, 'what a started server does')
  const [group, ...more] = hooksNow().SessionStart
  assert.deepEqual([more.length, group.hooks.length, group.hooks[0].type], [0, 1, 'command'])
  assert.ok(!JSON.stringify(hooksNow().SessionStart).includes(hookKey), 'the secret isn’t in it')
})

let first = ''
test('a new session: the note is in what the model gets, once, and nothing of it on the screen; its next turn still has the one', { skip, timeout: 120_000 }, async () => {
  first = await session('bravo start')
  assert.equal(times(requestWith('bravo start')!.text), 1)
  const shown = await screen(first)
  assert.doesNotMatch(shown, /hook|isolated guide/i, shown)
  await say(first, `${T} bravo again`)
  await until('the next turn', () => requestWith('bravo again'))
  assert.equal(times(requestWith('bravo again')!.text), 1)
})

test('after a compaction: once, in the new context', { skip, timeout: 120_000 }, async () => {
  await rests(first)
  const told = toldCount()
  await say(first, '/compact')
  await until('the hook after it', () => toldCount() === told + 1)
  assert.match(log(), /isolated note: told \S+ compact/)
  await rests(first)
  await say(first, `${T} charlie after compact`)
  await until('the turn after it', () => requestWith('charlie after compact'))
  const r = requestWith('charlie after compact')!
  assert.match(r.text, /continued from a previous conversation/, 'the compacted context')
  assert.equal(times(r.text), 1)
})

let cleared = ''
test('after a /clear: once, in the new session', { skip, timeout: 120_000 }, async () => {
  await rests(first)
  cleared = await say(first, '/clear')
  assert.notEqual(cleared, first)
  await until('the hook after it', () => /isolated note: told \S+ clear/.test(log()))
  await rests(cleared)
  await say(cleared, `${T} delta after clear`)
  await until('the turn after it', () => requestWith('delta after clear'))
  const r = requestWith('delta after clear')!
  assert.ok(!r.text.includes('bravo'), 'nothing of the old context')
  assert.equal(times(r.text), 1)
})

test('a resume: the server gives none, and the context still has the one', { skip, timeout: 120_000 }, async () => {
  await rests(cleared)
  await quit(cleared)
  const told = toldCount()
  const r = await daemon.call('POST', `/api/chats/${cleared}/say`, { content: `${T} echo after resume` })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  await until('the resumed turn', () => requestWith('echo after resume'))
  const got = requestWith('echo after resume')!
  assert.ok(got.text.includes('delta after clear'), 'the old context')
  assert.equal(times(got.text), 1)
  assert.equal(toldCount(), told)
})

test('a helper’s own context has no note', { skip, timeout: 120_000 }, async () => {
  const told = toldCount()
  await session('send a helper')
  await until('the helper’s request', () => asked.find((a) => !a.isMain && a.text.includes('helper words') && !a.text.includes('send a helper')))
  const helper = asked.find((a) => !a.isMain && a.text.includes('helper words') && !a.text.includes('send a helper'))!
  assert.equal(times(helper.text), 0)
  assert.equal(toldCount(), told + 1, 'the main session’s alone')
})

test('a `claude -p` nobody reads, and the server’s own look-up, get none', { skip, timeout: 120_000 }, async () => {
  const told = toldCount()
  await new Promise<void>((done, no) => {
    const c = spawn(realClaude!, ['-p', `${T} foxtrot headless`], { cwd: proj, stdio: 'ignore' })
    c.on('error', no)
    c.on('close', () => done())
  })
  assert.equal(times(requestWith('foxtrot headless')!.text), 0)
  assert.ok((await listShortcuts(proj)).length > 0)
  assert.equal(toldCount(), told)
})

test('a session the server runs through the Agent SDK for a person is told as any other, once, also at its second turn', { skip, timeout: 120_000 }, async () => {
  const { createChat, deliverPrompt } = await import('../../src/runner.ts')
  const id = createChat({ cwd: proj, title: `${T} sdk note` } as never) as unknown as string
  await deliverPrompt(id, `${T} kilo sdk`)
  await until('its turn', () => requestWith('kilo sdk'))
  assert.equal(times(requestWith('kilo sdk')!.text), 1)
  await until('it to rest', () => hub.getChat(id)?.condition === 'resting')
  await deliverPrompt(id, `${T} lima sdk again`)
  await until('its next turn', () => requestWith('lima sdk again'))
  assert.equal(times(requestWith('lima sdk again')!.text), 1)
  await until('it to rest', () => hub.getChat(id)?.condition === 'resting')
})

test('“Always use isolated agents”: a new session gets the owner’s yes instead, once, and not today’s words', { skip, timeout: 120_000 }, async () => {
  const { createChat, deliverPrompt } = await import('../../src/runner.ts')
  S.isolatedNoteMode = 'always'
  try {
    const id = createChat({ cwd: proj, title: `${T} always note` } as never) as unknown as string
    await deliverPrompt(id, `${T} mike always`)
    await until('its turn', () => requestWith('mike always'))
    const text = requestWith('mike always')!.text
    assert.equal(text.split(ALWAYS_NOTE).length - 1, 1)
    assert.equal(times(text), 0)
    await until('it to rest', () => hub.getChat(id)?.condition === 'resting')
  } finally {
    delete S.isolatedNoteMode
  }
})

test('turned off: a new session has none', { skip, timeout: 120_000 }, async () => {
  S.isolatedNote = false
  await session('golf off')
  assert.equal(times(requestWith('golf off')!.text), 0)
  S.isolatedNote = true
})

test('the server gone, then hanging: a session starts as ever, with no note and no word of it on the screen', { skip, timeout: 180_000 }, async () => {
  const port = daemon.local
  // How long each takes from its start to the model, beside one with no hooks at all.
  const took = async (words: string, args: string[] = []): Promise<{ ms: number; id: string }> => {
    const from = Date.now()
    const id = createSharedChat({ cwd: proj, prompt: `${T} ${words}`, permissionMode: 'default', extraArgs: args })
    await until(`“${words}” to reach the model`, () => requestWith(words))
    return { ms: Date.now() - from, id }
  }
  const look = async (id: string, words: string) => {
    await until('its terminal', () => {
      scanTtys()
      return ttyOf(id) != null
    })
    await until('its answer on the screen', async () => (await screen(id)).includes('Noted by the stand-in'))
    assert.equal(times(requestWith(words)!.text), 0)
    const shown = await screen(id)
    assert.doesNotMatch(shown.replaceAll(T, ''), /SessionStart|hook error|curl|isolated guide/i, shown)
  }
  const plain = await took('hotel plain', ['--settings', '{"disableAllHooks":true}'])
  await daemon.close()
  // Only SessionStart's hook, so what's timed is it and not the others waiting for a server.
  const all = JSON.parse(readFileSync(settingsFile, 'utf8'))
  writeFileSync(settingsFile, JSON.stringify({ ...all, hooks: { SessionStart: all.hooks.SessionStart } }))
  const gone = await took('india gone')
  await look(gone.id, 'india gone')
  hung = createServer(() => {})
  await new Promise<void>((r) => hung!.listen(port, '127.0.0.1', r))
  const hanging = await took('juliet hanging')
  await look(hanging.id, 'juliet hanging')
  console.log('start to model, ms', JSON.stringify({ plain: plain.ms, gone: gone.ms, hanging: hanging.ms }))
  assert.ok(gone.ms - plain.ms < 1500, `gone ${gone.ms}, plain ${plain.ms}`)
  assert.ok(hanging.ms - plain.ms < 2500, `hanging ${hanging.ms}, plain ${plain.ms}`)
})
