// A session's working word on the wire (`Session.verb`; spinner-link.ts, docs/PROTOCOL.md, "Working words"),
// through the real hub: the word a shared terminal's spinner shows, read from a recorded 2.1.327 screen; nothing
// from a terminal that drifted, a session not working, or Codex; a word picked once per turn for a session with
// nothing to read; the owner's spinnerVerbs (fixture settings in a throwaway Claude folder); and the word gone when
// the turn ends, in the same message.
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { scratchDir, sleep } from './helpers/e2e.ts'

const scratch = scratchDir('hn-spin-link-', false)
const claudeDir = join(scratch, 'claude')
const proj = join(scratch, 'proj')
const plain = join(scratch, 'plain')
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = claudeDir
process.env.HOME = join(scratch, 'home')
for (const d of [process.env.HOME, claudeDir, join(proj, '.claude'), plain]) mkdirSync(d, { recursive: true })
after(() => rmSync(scratch, { recursive: true, force: true }))

const hub = await import('../src/hub.ts')
const link = await import('../src/spinner-link.ts')
const store = await import('../src/store.ts')
// Its tap on the hub's messages is set once every module has run.
await new Promise((done) => setImmediate(done))
const FIX = join(dirname(fileURLToPath(import.meta.url)), 'fixtures', 'spinner-screens')
const SCREEN = readFileSync(join(FIX, 'verb-2.1.327-time-tool.txt'), 'utf8') // "✻ Ruminating… (5s · ↓ 1.5k tokens)"
const OWN = readFileSync(join(FIX, 'verb-2.1.327-own-words.txt'), 'utf8') // "✻ Odd's verb 9… (5s · …)"

const heard: any[] = []
hub.joinClient({ send: (s: string) => void heard.push(JSON.parse(s)) } as never)
const sessionMsgs = (id: string) => heard.filter((m) => m.topic === 'chat.changed' && m.chat.ref === id).map((m) => m.chat)
const view = (id: string) => hub.view(hub.getChat(id)!)
const term = (id: string) => ({ ref: id, computerCols: 0, handsetCols: 0 }) as never
let n = 0
function freshLearned(): string {
  const f = join(scratch, `learned-${++n}.json`)
  link.useLearnedFile(f)
  return f
}
const noDrift = () => false
/** A run in the server's own SDK (no terminal to read), out of a turn. */
function sdk(id: string, cwd: string): void {
  store.storeManaged({ id, cwd, providerId: 'anthropic', model: null, permissionMode: 'default', createdAt: Date.now(), engine: 'sdk' })
  hub.upsertChat(id, { workFolder: cwd, condition: 'resting' })
}

test('a terminal’s spinner: its word goes on the session, is learned, and goes when the turn ends, in that one message', async () => {
  const file = freshLearned()
  hub.upsertChat('s-term', { workFolder: plain, startedIn: 'tty', condition: 'busy', busyWith: 'Thinking', tty: term('t-term') })
  link.noteScreen('t-term', SCREEN, noDrift)
  assert.equal(view('s-term').verb, 'Ruminating')
  assert.deepEqual(link.learnedWords(), ['Ruminating'])
  assert.deepEqual(JSON.parse(readFileSync(file, 'utf8')), { words: ['Ruminating'] })
  const before = sessionMsgs('s-term').length
  link.noteScreen('t-term', SCREEN, noDrift)
  assert.equal(sessionMsgs('s-term').length, before, 'the same word again: nothing sent')
  // The screen's time and tokens never reach the session as words.
  assert.ok(!JSON.stringify(view('s-term')).includes('1.5k'), 'only the word')
  await sleep(link.PICK_WAIT_MS + 300)
  assert.equal(view('s-term').verb, 'Ruminating', 'no pick over a word the screen gave')
  const sent = sessionMsgs('s-term').length
  hub.setCondition('s-term', 'resting')
  const msgs = sessionMsgs('s-term').slice(sent)
  assert.equal(msgs.length, 1, 'one message for the end of the turn')
  assert.equal('verb' in msgs[0], false)
})

test('nothing is read from a terminal that drifted, a session not working, or Codex', () => {
  freshLearned()
  hub.upsertChat('s-drift', { workFolder: plain, startedIn: 'tty', condition: 'busy', tty: term('t-drift') })
  link.noteScreen('t-drift', SCREEN, (sid) => sid === 's-drift')
  assert.equal('verb' in view('s-drift'), false, 'a `claude attach` showing another job')
  hub.upsertChat('s-wait', { workFolder: plain, startedIn: 'tty', condition: 'your_turn', tty: term('t-wait') })
  link.noteScreen('t-wait', SCREEN, noDrift)
  assert.equal('verb' in view('s-wait'), false)
  hub.upsertChat('s-codex', { workFolder: plain, startedIn: 'tty', condition: 'busy', engine: 'codex', tty: term('t-codex') })
  link.noteScreen('t-codex', SCREEN, noDrift)
  assert.equal('verb' in view('s-codex'), false)
  link.noteScreen('t-nobody', SCREEN, noDrift)
  assert.deepEqual(link.learnedWords(), [], 'nothing learned from any of them')
  for (const id of ['s-drift', 's-wait', 's-codex']) hub.setCondition(id, 'resting')
})

test('a session with nothing to read: one word from the learned list per turn, the same through the turn', async () => {
  freshLearned()
  hub.upsertChat('s-learn', { workFolder: plain, startedIn: 'tty', condition: 'busy', tty: term('t-learn') })
  for (const w of ['Alphaing', 'Betaing', 'Gammaing']) {
    hub.setCondition('s-learn', 'busy')
    link.noteScreen('t-learn', SCREEN.replace('Ruminating', w), noDrift)
  }
  hub.setCondition('s-learn', 'resting')
  assert.deepEqual(link.learnedWords(), ['Alphaing', 'Betaing', 'Gammaing'])

  sdk('s-sdk', plain)
  hub.setCondition('s-sdk', 'busy', 'Thinking')
  await sleep(50)
  const first = view('s-sdk').verb
  assert.ok(['Alphaing', 'Betaing', 'Gammaing'].includes(first!), `a learned word: ${first}`)
  const sent = sessionMsgs('s-sdk').length
  hub.setCondition('s-sdk', 'busy', 'Bash: npm test')
  hub.setCondition('s-sdk', 'your_turn', 'wants to run git push')
  hub.setCondition('s-sdk', 'busy', 'Thinking')
  await sleep(50)
  assert.equal(view('s-sdk').verb, first, 'the same word all turn')
  assert.ok(sessionMsgs('s-sdk').slice(sent).every((s) => s.verb === first), 'never another word mid-turn')
  hub.setCondition('s-sdk', 'resting')
  assert.equal('verb' in view('s-sdk'), false)
})

test('nothing learned and no spinnerVerbs: no word, and the clients say Thinking as before', async () => {
  freshLearned()
  sdk('s-none', plain)
  hub.setCondition('s-none', 'busy', 'Thinking')
  await sleep(50)
  assert.equal('verb' in view('s-none'), false)
  hub.setCondition('s-none', 'resting')
})

test('the owner’s spinnerVerbs: replace picks only from them and learns none; append adds them to the learned', async () => {
  freshLearned()
  writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ env: { ANTHROPIC_AUTH_TOKEN: 'sk-fixture-secret' }, spinnerVerbs: { mode: 'append', verbs: ['Userverbing'] } }))
  writeFileSync(join(proj, '.claude', 'settings.local.json'), JSON.stringify({ spinnerVerbs: { mode: 'replace', verbs: ["Odd's verb 9"] } }))
  // A terminal in the project shows one of the owner's words: shown, never learned.
  hub.upsertChat('s-own', { workFolder: proj, startedIn: 'tty', condition: 'busy', tty: term('t-own') })
  link.noteScreen('t-own', OWN, noDrift)
  assert.equal(view('s-own').verb, "Odd's verb 9")
  link.noteScreen('t-own', SCREEN, noDrift)
  assert.equal(view('s-own').verb, 'Ruminating', 'the screen’s word wins, whatever the list says')
  assert.deepEqual(link.learnedWords(), [], 'replace: what the terminal shows is the owner’s list, nothing to learn')
  hub.setCondition('s-own', 'resting')
  // An SDK run in the project: replace, so only the two files' words (user's and local's, measured on 2.1.327).
  const seen = new Set<string>()
  sdk('s-own-sdk', proj)
  for (let i = 0; i < 12; i++) {
    hub.upsertChat('s-own-sdk', { condition: 'busy', roundLaunchTime: Date.now() - 1000 + i })
    await sleep(20)
    seen.add(view('s-own-sdk').verb!)
    hub.setCondition('s-own-sdk', 'resting')
  }
  assert.deepEqual([...seen].sort(), ["Odd's verb 9", 'Userverbing'])
  // Elsewhere only the user's append applies: the learned words and the owner's.
  hub.upsertChat('s-plain', { workFolder: plain, startedIn: 'tty', condition: 'busy', tty: term('t-plain') })
  link.noteScreen('t-plain', SCREEN, noDrift)
  hub.setCondition('s-plain', 'resting')
  assert.deepEqual(link.learnedWords(), ['Ruminating'])
  const plainSeen = new Set<string>()
  sdk('s-plain-sdk', plain)
  for (let i = 0; i < 12; i++) {
    hub.upsertChat('s-plain-sdk', { condition: 'busy', roundLaunchTime: Date.now() - 1000 + i })
    await sleep(20)
    plainSeen.add(view('s-plain-sdk').verb!)
    hub.setCondition('s-plain-sdk', 'resting')
  }
  assert.deepEqual([...plainSeen].sort(), ['Ruminating', 'Userverbing'])
  for (const m of heard) assert.ok(!JSON.stringify(m).includes('sk-fixture-secret'), 'no other setting reaches a client')
  rmSync(join(claudeDir, 'settings.json'))
  rmSync(join(proj, '.claude', 'settings.local.json'))
})

test('a terminal whose spinner can’t be read gets a pick after the wait; its screen still wins later', async () => {
  freshLearned()
  writeFileSync(join(claudeDir, 'settings.json'), JSON.stringify({ spinnerVerbs: { mode: 'replace', verbs: ['Picking'] } }))
  hub.upsertChat('s-unread', { workFolder: plain, startedIn: 'tty', condition: 'busy', tty: term('t-unread') })
  // A session a client started whose terminal isn't up yet waits the same (found by the e2e: it got a pick, then the screen's word).
  hub.upsertChat('s-coming', { workFolder: plain, startedIn: 'this_app', condition: 'launching' })
  link.noteScreen('t-unread', 'no box here\n', noDrift)
  await sleep(link.PICK_WAIT_MS / 2)
  assert.equal('verb' in view('s-unread'), false, 'its screen is given time first')
  assert.equal('verb' in view('s-coming'), false)
  await sleep(link.PICK_WAIT_MS / 2 + 400)
  assert.equal(view('s-unread').verb, 'Picking')
  assert.equal(view('s-coming').verb, 'Picking')
  hub.setCondition('s-coming', 'resting')
  link.noteScreen('t-unread', SCREEN, noDrift)
  assert.equal(view('s-unread').verb, 'Ruminating')
  hub.setCondition('s-unread', 'resting')
  rmSync(join(claudeDir, 'settings.json'))
})
