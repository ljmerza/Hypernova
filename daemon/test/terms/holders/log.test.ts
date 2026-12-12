import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'
import { setup, makeHost, writeAgent, endAll, until, FakePhone, screenShows } from './helpers.ts'

const { dirs, mod } = await setup('log')
const started: { id: string; pid: number | null }[] = []
const made: any[] = []
after(async () => {
  for (const h of made) {
    // A holder put on the list before its pid was noted (the test failed while waiting for it):
    // take its pid from what this object knows of it now, so it's still killed if it doesn't end.
    // One the object hasn't found at all yet gets a short waitFor first, so it can be ended too.
    for (const s of started) {
      if (s.pid) continue
      if (!h.has(s.id)) { try { await h.waitFor(s.id, 2000) } catch {} }
      s.pid = h.info(s.id)?.meta?.pid ?? null
    }
    await endAll(h, started)
  }
  fs.rmSync(dirs.root, { recursive: true, force: true })
})

const ALLOWED = [
  'started shared terminal',
  'started a sign-in terminal',
  'started a codex terminal',
  'shared terminals unavailable: node-pty failed to load',
  'after a terminal ended',
]

const SECRET = 'sk-secret-env-value-5f1c'
const PROMPT = 'please refactor the payment module 8d2e'
const SCREEN_MARK = 'screen-only-marker-77aa'

test('the log gets only its lines: never an environment, a screen or a prompt', async () => {
  const agent = writeAgent(dirs.work, 'logged')
  const h = makeHost(dirs, {
    claude: agent.file, codexBinary: agent.file, codexSocket: path.join(dirs.root, 'cx.sock'),
    providerEnv: { PROVIDER_KEY: SECRET }, ptyFails: true,
  })
  const holders = mod.openHolders(h.host as any)
  made.push(holders)
  process.env.SOME_TOKEN = SECRET
  try {
    // Each holder goes on the cleanup list as soon as it's started, before anything waits for it.
    const id = holders.startTermSession({ sessionId: 'abcdef0123456789', cwd: dirs.work, args: ['--append', PROMPT], env: { API_KEY: SECRET }, origin: 'hypernova' })
    started.push({ id, pid: null })
    const login = holders.startLoginTerm('console')
    started.push({ id: login.termId, pid: login.pid })
    const cx = holders.startCodexTerm({ sessionId: null, cwd: dirs.work, args: [PROMPT], origin: 'hypernova', autoTrust: false, env: { CX_KEY: SECRET } })
    started.push({ id: cx, pid: null })
    for (const x of [id, login.termId, cx]) {
      assert.equal(await holders.waitFor(x), true)
      started.find(s => s.id === x)!.pid = holders.info(x)!.meta.pid
    }
    assert.ok(await until(() => holders.info(id)?.state?.started === true))
    assert.ok(await screenShows(holders, id, /READY logged/))
    holders.pressKeys(id, SCREEN_MARK)
    assert.ok(await until(async () => ((await holders.screen(id)) ?? '').includes(SCREEN_MARK)))
    await holders.request(id, { t: 'paste', text: PROMPT })
    await holders.sharedTerminalsAvailable()
    const phone = new FakePhone()
    holders.relayPhone(id, phone, 80, 24)
    phone.type(JSON.stringify({ t: 'paste', text: PROMPT }), false)
    holders.onExit(id, () => { throw new Error('a waiter failed') })
    holders.pressKeys(id, 'x')
    assert.ok(await until(() => !holders.has(id)))
    holders.link()
    holders.scan()
  } finally {
    delete process.env.SOME_TOKEN
  }

  assert.ok(h.calls.log.length >= 5)
  for (const parts of h.calls.log) {
    assert.equal(typeof parts[0], 'string')
    assert.ok(ALLOWED.includes(parts[0] as string), `unexpected log line ${String(parts[0])}`)
    const line = parts.map(p => (p instanceof Error ? p.stack : String(p))).join(' ')
    assert.ok(!line.includes(SECRET), line)
    assert.ok(!line.includes(PROMPT), line)
    assert.ok(!line.includes(SCREEN_MARK), line)
    assert.ok(!line.includes('bye logged'), line) // the last screen
    assert.ok(!line.includes(process.env.PATH ?? '\0'), line)
  }
  const firsts = h.calls.log.map(p => p[0])
  for (const w of ALLOWED) assert.ok(firsts.includes(w), `missing ${w}`)
})

test('in the source, every log call starts with one of the lines, as a string literal on the call’s first line', () => {
  const here = path.dirname(fileURLToPath(import.meta.url))
  const root = path.join(here, '..', '..', '..', 'src', 'terms', 'holders')
  const files = fs.readdirSync(root).filter(f => f.endsWith('.ts') && f !== 'contract.ts').map(f => path.join(root, f))
  let calls = 0
  for (const f of files) {
    const src = fs.readFileSync(f, 'utf8')
    for (const m of src.matchAll(/\blog\(([^\n]*)/g)) {
      calls++
      const first = /^\s*(['"])(.*?)\1/.exec(m[1])
      assert.ok(first, `${path.basename(f)}: log( without a literal first: ${m[0]}`)
      assert.ok(ALLOWED.includes(first![2]), `${path.basename(f)}: ${first![2]}`)
    }
  }
  assert.equal(calls, 5)
})
