// A session's card follows the conversation its own terminal is in after Claude Code's own /rewind, /clear
// and /resume, typed there (docs/PROTOCOL.md, "A rewind in the terminal"; docs/DECISIONS.md, "A rewind
// typed in the terminal"). The real Claude Code in a throwaway home against the fake provider, two
// sessions in one folder, the other one written last. Nothing reaches a model or the owner's own Claude
// Code. Skipped where Claude Code isn't installed (CI).
import { after, before, test } from 'node:test'
import assert from 'node:assert/strict'
import { existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, realpathSync, rmSync, writeFileSync } from 'node:fs'
import { request } from 'node:http'
import { createServer } from 'node:net'
import { homedir, tmpdir } from 'node:os'
import { join } from 'node:path'

const realClaude = [process.env.HN_E2E_CLAUDE, join(homedir(), '.local/bin/claude')].find((p) => p && existsSync(p))
/** HN_REWIND_DUMP=<folder> records the rewind's screens, as they are, to compare Claude Code versions. */
const dump = process.env.HN_REWIND_DUMP
const scratch = realpathSync(mkdtempSync(join(tmpdir(), 'hn-rwfollow-')))
for (const k of Object.keys(process.env)) if (/^(CLAUDE|ANTHROPIC|HYPERNOVA|HN_)/.test(k)) delete process.env[k]
const claudeDir = join(scratch, 'claude')
const proj = join(scratch, 'proj')
for (const d of ['home', 'zdot', 'tmp', 'claude', 'proj']) mkdirSync(join(scratch, d), { recursive: true })
Object.assign(process.env, {
  HYPERNOVA_SUPPORT: join(scratch, 'support'),
  HYPERNOVA_LOGS: join(scratch, 'logs'),
  CLAUDE_CONFIG_DIR: claudeDir,
  HOME: join(scratch, 'home'),
  ZDOTDIR: join(scratch, 'zdot'),
  TMPDIR: join(scratch, 'tmp'),
  DISABLE_AUTOUPDATER: '1',
  CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC: '1',
  ...(realClaude ? { CLAUDE_BIN: realClaude } : {}),
})
const freePort = () =>
  new Promise<number>((resolve) => {
    const s = createServer()
    s.listen(0, '127.0.0.1', () => {
      const port = (s.address() as { port: number }).port
      s.close(() => resolve(port))
    })
  })
const API = await freePort()
process.env.HYPERNOVA_API_PORT = String(API)
process.env.HYPERNOVA_LOCAL_PORT = String(await freePort())
process.env.HYPERNOVA_LAN_PORT = '0'

const T = '[Hypernova test]'
const { startFake } = await import('./fake-provider/server.ts')
const fake = await startFake({
  dir: join(scratch, 'fake'),
  // Each reply names the message it answers, so a chat shows whose conversation it is.
  script: (_sid, body) => {
    if (!(body.tools?.length && body.stream === true)) return null
    const users = (body.messages ?? []).filter((m: any) => m.role === 'user')
    const last = users[users.length - 1]
    const text = typeof last?.content === 'string' ? last.content : (last?.content ?? []).map((b: any) => b.text ?? '').join('\n')
    const asked = text.lastIndexOf(T)
    return { blocks: [{ text: `Answer to: ${asked >= 0 ? text.slice(asked).trim() : 'something else'}` }], outputTokens: 30 }
  },
})
writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ env: { ANTHROPIC_BASE_URL: fake.url, ANTHROPIC_AUTH_TOKEN: 'sk-fake' } }))
writeFileSync(join(claudeDir, '.claude.json'), JSON.stringify({ hasCompletedOnboarding: true, projects: { [proj]: { hasTrustDialogAccepted: true, hasCompletedProjectOnboarding: true } } }))

const hub = await import('../src/hub.ts')
const { addDevice } = await import('../src/store.ts')
const { pressKeys, scanTerms, termOf, termScreen, typeInto, watchMenus } = await import('../src/terms.ts')
const { parseTranscript } = await import('../src/normalize.ts')
const { startServers } = await import('../src/http.ts')
const hooks = await import('../src/hooks.ts')
const TOKEN = 'test-device-token-rwfollow-01234567'
addDevice({ id: 'phone', name: 'Phone', model: 'P', createdAt: Date.now(), lastSeenAt: Date.now() }, TOKEN)

const sleep = (ms: number) => new Promise((ok) => setTimeout(ok, ms))
async function until(what: string, check: () => boolean | Promise<boolean>, ms = 60_000): Promise<void> {
  const t0 = Date.now()
  while (!(await check())) {
    if (Date.now() - t0 > ms) throw new Error(`waited ${ms} ms for ${what}`)
    await sleep(150)
  }
}
function call(method: string, path: string, body?: object): Promise<{ status: number; json: any }> {
  return new Promise((resolve, reject) => {
    const req = request({ host: '127.0.0.1', port: API, method, path, headers: { host: `127.0.0.1:${API}`, authorization: `Bearer ${TOKEN}`, 'content-type': 'application/json' } }, (res) => {
      let data = ''
      res.setEncoding('utf8')
      res.on('data', (c) => (data += c))
      res.on('end', () => resolve({ status: res.statusCode ?? 0, json: data ? JSON.parse(data) : null }))
    })
    req.on('error', reject)
    req.end(body ? JSON.stringify(body) : undefined)
  })
}

const timers: NodeJS.Timeout[] = []
let closeServers: (() => Promise<void>) | null = null
const feed: any[] = []
before(() => {
  if (!realClaude) return
  hooks.installIntegration()
  closeServers = startServers()
  hub.addClient({ send: (s) => feed.push(JSON.parse(s)) })
  timers.push(setInterval(hub.pollRegistry, 400), setInterval(hub.pollTranscripts, 300), setInterval(scanTerms, 500), setInterval(watchMenus, 800))
})
after(async () => {
  for (const t of timers) clearInterval(t)
  await closeServers?.()
  // Only what this test started: the holders and their claudes, by the pids their own files name.
  for (const dir of [join(process.env.HYPERNOVA_SUPPORT!, 'terms'), join(claudeDir, 'sessions')]) {
    for (const f of existsSync(dir) ? readdirSync(dir) : []) {
      if (!f.endsWith('.json')) continue
      try {
        process.kill(JSON.parse(readFileSync(join(dir, f), 'utf8')).pid, 'SIGKILL')
      } catch {}
    }
  }
  fake.server.closeAllConnections?.()
  await fake.close()
  rmSync(scratch, { recursive: true, force: true })
})

const view = (id: string) => hub.listSessions().find((s: any) => s.id === id) as any
const events = async (id: string) => ((await call('GET', `/v1/sessions/${id}/events`)).json?.events ?? []) as any[]
const said = async (id: string) => (await events(id)).filter((e) => e.kind === 'user' || e.kind === 'assistant').map((e) => `${e.kind}: ${e.text}`)
const fileOf = (id: string) => hub.transcriptPathFor(hub.getSession(id)!.cwd, id)
const replied = (id: string, words: string) => existsSync(fileOf(id)) && readFileSync(fileOf(id), 'utf8').includes(`Answer to: ${T} ${words}`)
const screen = async (term: string) => (await termScreen(term))?.text ?? ''
async function onScreen(term: string, what: string | RegExp, ms = 20_000): Promise<string> {
  let s = ''
  try {
    await until(`the terminal to show ${what}`, async () => {
      s = await screen(term)
      return typeof what === 'string' ? s.includes(what) : what.test(s)
    }, ms)
  } catch (e) {
    throw new Error(`${(e as Error).message}; it shows:\n${s}`)
  }
  return s
}
async function idle(id: string): Promise<void> {
  await until(`${id.slice(0, 8)} at rest`, () => {
    scanTerms()
    return termOf(id) != null && view(id)?.state === 'idle'
  })
  await sleep(600)
}
/** A session with these messages, each answered, typed into its shared terminal. */
async function session(words: string[]): Promise<{ id: string; term: string }> {
  const r = await call('POST', '/v1/sessions', { projectPath: proj, prompt: `${T} ${words[0]}`, permissionMode: 'default' })
  assert.equal(r.status, 200, JSON.stringify(r.json))
  const id = r.json.session.id as string
  await until(`${words[0]}: its reply`, () => replied(id, words[0]))
  await idle(id)
  for (const w of words.slice(1)) {
    assert.equal((await typeInto(termOf(id)!, `${T} ${w}`)).ok, true)
    await until(`${w}: its reply`, () => replied(id, w))
    await idle(id)
  }
  return { id, term: termOf(id)! }
}
/** Types a command in the terminal, as the owner would. */
async function command(term: string, name: string): Promise<void> {
  pressKeys(term, '\u0015')
  await sleep(300)
  pressKeys(term, name)
  await onScreen(term, `❯ ${name}`)
  await sleep(400)
  pressKeys(term, '\r')
}
const UP = '\u001b[A'
function record(name: string, text: string): void {
  if (!dump) return
  mkdirSync(dump, { recursive: true })
  writeFileSync(join(dump, `${name}.txt`), text)
}

const skip = realClaude ? false : 'Claude Code isn’t installed here'
let a = { id: '', term: '' }
let b = { id: '', term: '' }

test('/rewind in the terminal: the card shows the conversation the terminal is in, never the other session’s', { skip, timeout: 240_000 }, async () => {
  a = await session(['alpha one', 'alpha two', 'alpha three'])
  b = await session(['bravo one', 'bravo two'])
  const title = view(a.id).title
  const before = (await events(a.id)).map((e) => e.id)

  // Claude Code's own rewind: back to before "alpha two", the conversation only.
  await command(a.term, '/rewind')
  record('rewind-list', await onScreen(a.term, 'Restore the code and/or conversation to the point before'))
  pressKeys(a.term, UP)
  await sleep(300)
  pressKeys(a.term, UP)
  // The menu's pick is indented; the conversation's own messages start the line.
  record('rewind-picked', await onScreen(a.term, /^ +❯ \[Hypernova test\] alpha two/m))
  pressKeys(a.term, '\r')
  // The confirm's heading: "Confirm you want to restore …" up to 2.1.325, a "Rewind" title over "Restore to
  // the point before you sent this message:" from 2.1.326. The choices are the same.
  record('rewind-confirm', await onScreen(a.term, /(?:Confirm you want to restore|Restore to the point before you sent this message)[\s\S]*❯ 1\. Restore conversation/))
  pressKeys(a.term, '\r')
  // The message rewound to is back in the input box, under its rule.
  record('rewind-restored', await onScreen(a.term, /─\s*\n❯\s\[Hypernova test\] alpha two/, 10_000))
  assert.equal(termOf(a.id), a.term, 'the same session id: Claude Code keeps it')
  pressKeys(a.term, '\u0015')
  await sleep(400)
  assert.equal((await typeInto(a.term, `${T} alpha after rewind`)).ok, true)
  await until('its reply', () => replied(a.id, 'alpha after rewind'))
  await until('the reply on the card', async () => (await said(a.id)).includes(`assistant: Answer to: ${T} alpha after rewind`), 10_000)

  assert.deepEqual(await said(a.id), [`user: ${T} alpha one`, `assistant: Answer to: ${T} alpha one`, `user: ${T} alpha after rewind`, `assistant: Answer to: ${T} alpha after rewind`])
  const gone = before.slice(2)
  assert.equal(gone.length, 4, 'alpha two and three, and their replies')
  for (const id of gone) assert.ok(feed.some((m) => m.t === 'event.removed' && m.sessionId === a.id && m.id === id), `${id} taken back from clients`)
  assert.equal(view(a.id).title, title, 'the title stays')
  assert.equal(view(a.id).lastText, `Answer to: ${T} alpha after rewind`)
  assert.ok(!JSON.stringify(await events(a.id)).includes('bravo'), 'nothing of the other session')
  assert.deepEqual(await said(b.id), [`user: ${T} bravo one`, `assistant: Answer to: ${T} bravo one`, `user: ${T} bravo two`, `assistant: Answer to: ${T} bravo two`], 'the other session as it was')
  // A restarted server reads the file the same way.
  const again = parseTranscript(readFileSync(fileOf(a.id), 'utf8'))
  assert.deepEqual(again.events.filter((e) => e.kind === 'user').map((e: any) => e.text), [`${T} alpha one`, `${T} alpha after rewind`])
})

test('/clear, then /resume of the rewound session: the card goes to each conversation the terminal is in', { skip, timeout: 240_000 }, async () => {
  assert.ok(a.id, 'needs the rewound session')
  await command(a.term, '/clear')
  let cleared = ''
  await until('the terminal runs a new session', () => {
    scanTerms()
    cleared = hub.listSessions().find((s: any) => s.term?.id === a.term)?.id ?? ''
    return !!cleared && cleared !== a.id
  })
  await idle(cleared)
  assert.equal((await typeInto(a.term, `${T} after the clear`)).ok, true)
  await until('its reply', () => replied(cleared, 'after the clear'))
  await until('the reply on the card', async () => (await said(cleared)).includes(`assistant: Answer to: ${T} after the clear`), 10_000)
  assert.deepEqual((await said(cleared)).filter((s) => s.includes(T)), [`user: ${T} after the clear`, `assistant: Answer to: ${T} after the clear`])

  await command(a.term, '/resume')
  await onScreen(a.term, 'Resume session')
  // Down the list to the rewound session (its title is its first message, "alpha one").
  await onScreen(a.term, /^ +❯ \[Hypernova test\]/m)
  for (let i = 0; i < 4 && !/^ +❯ \[Hypernova test\] alpha/m.test(await screen(a.term)); i++) {
    pressKeys(a.term, '\u001b[B')
    await sleep(500)
  }
  await onScreen(a.term, /^ +❯ \[Hypernova test\] alpha/m, 3000)
  pressKeys(a.term, '\r')
  await until('the terminal runs the rewound session again', () => {
    scanTerms()
    return termOf(a.id) === a.term
  })
  await idle(a.id)
  assert.equal((await typeInto(a.term, `${T} alpha resumed`)).ok, true)
  await until('its reply', () => replied(a.id, 'alpha resumed'))
  await until('the reply on the card', async () => (await said(a.id)).includes(`assistant: Answer to: ${T} alpha resumed`), 10_000)
  assert.deepEqual(await said(a.id), [
    `user: ${T} alpha one`,
    `assistant: Answer to: ${T} alpha one`,
    `user: ${T} alpha after rewind`,
    `assistant: Answer to: ${T} alpha after rewind`,
    `user: ${T} alpha resumed`,
    `assistant: Answer to: ${T} alpha resumed`,
  ])
  assert.ok(!JSON.stringify(await events(a.id)).includes('bravo'))
  assert.equal(view(cleared).term, null, 'the cleared session has no terminal now')
})
