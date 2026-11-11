// A session waiting on a reply in words says Claude's question (owner, 2026-11-11, option 1;
// docs/DECISIONS.md, "Waiting for you with nothing to answer"): the question part of Claude's last
// words, and the session's `questionText` only while it waits on that and nothing else.
import { test, after } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, mkdtempSync, rmSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'

const scratch = mkdtempSync(join(tmpdir(), 'hn-question-words-'))
process.env.HYPERNOVA_SUPPORT = join(scratch, 'support')
process.env.HYPERNOVA_LOGS = join(scratch, 'logs')
process.env.CLAUDE_CONFIG_DIR = join(scratch, 'claude')
process.env.HOME = join(scratch, 'home')
for (const d of [process.env.HOME, process.env.CLAUDE_CONFIG_DIR]) mkdirSync(d, { recursive: true })

const { questionWords, QUESTION_MAX } = await import('../src/question-words.ts')
const hub = await import('../src/hub.ts')
after(() => {
  for (const a of hub.pendingApprovals()) hub.resolveSession(a.sessionId)
  rmSync(scratch, { recursive: true, force: true })
})

/** The owner's own case, 2026-11-11, word for word but for the version. */
const OWNERS = `The group heading is one of the sealed Console pieces, so the change is going through its writer now: the name stays on the left, and the count and fold arrow move to the right edge. A long name still wraps, and TalkBack is unchanged.

**0.28.118 still installs first,** as soon as its tests pass, since its build was already under way. The heading change will be ready shortly after. **Do you want it installed as 0.28.119 once it's tested, or held for the next batch?**`

test('the question part of the last paragraph that asks, markdown off, a version number left whole', () => {
  assert.equal(questionWords(OWNERS), "Do you want it installed as 0.28.119 once it's tested, or held for the next batch?")
})

test('several questions in a row are one; an ask before a closing remark still found; none: the last paragraph', () => {
  assert.equal(questionWords('Done. Shall I push it? Or open a pull request first?'), 'Shall I push it? Or open a pull request first?')
  assert.equal(questionWords('Which one should I keep, `a` or `b`?\n\nEither way the tests pass.'), 'Which one should I keep, a or b?')
  assert.equal(questionWords('I stopped here.\n\n- the build fails on `npm ci`\n- reply go to retry'), 'the build fails on npm ci reply go to retry')
  assert.equal(questionWords('# Plan\n\nAll set. Reply go to merge.'), 'All set. Reply go to merge.')
})

test('a code block is never the question; nothing to say is null; a long one is cut', () => {
  assert.equal(questionWords('Run this?\n\n```sh\nrm -rf build?\n```'), 'Run this?')
  assert.equal(questionWords(''), null)
  assert.equal(questionWords(null), null)
  assert.equal(questionWords('```\nonly code\n```'), null)
  const long = questionWords(`${'word '.repeat(400)}?`)!
  assert.equal(long.length, QUESTION_MAX)
  assert.ok(long.endsWith('…'))
})

let n = 0
function waiting(o: { last?: string; question?: string | null } = {}) {
  const id = `qw-${++n}`
  hub.upsertSession(id, { cwd: join(scratch, 'p'), origin: 'terminal', state: 'needs_you', question: o.question === undefined ? 'install it now or hold it?' : o.question, activity: 'install it now or hold it?' })
  if (o.last !== undefined) hub.loadHistory(id, [{ id: 'u1', kind: 'user', ts: 1, text: '[Hypernova test] go' } as never, { id: 'a1', kind: 'assistant', ts: 2, text: o.last, streaming: false }])
  return id
}
const view = (id: string) => hub.view(hub.getSession(id)!)

test('the session says Claude’s question while it waits on a reply in words, else the job list’s words', () => {
  assert.equal(view(waiting({ last: OWNERS })).questionText, "Do you want it installed as 0.28.119 once it's tested, or held for the next batch?")
  // Nothing of Claude's read (a stopped job never opened): what `claude agents` says it waits for.
  assert.equal(view(waiting()).questionText, 'install it now or hold it?')
})

test('no questionText for a session not waiting on words, a login, an approval or a dialog', () => {
  assert.equal(view(waiting({ last: OWNERS, question: null })).questionText, undefined)
  assert.equal(view(waiting({ last: OWNERS, question: 'login required — run /login · API Error: 401' })).questionText, undefined)
  const asked = waiting({ last: OWNERS })
  void hub.requestApproval({ sessionId: asked, kind: 'tool', toolName: 'Bash', summary: 'Bash: ls', input: { command: 'ls' }, reason: null, canAlways: false, questions: null, plan: null }, null)
  assert.equal(view(asked).questionText, undefined)
  const dialog = waiting({ last: OWNERS })
  hub.upsertSession(dialog, { menu: { id: 'm', title: 'Bash command', body: [], options: [], cursor: 0, more: false, cancel: true, alt: null, permission: { tool: 'Bash command', command: 'ls', question: 'Do you want to proceed?', why: null }, steps: null, submit: null } as never })
  assert.equal(view(dialog).questionText, undefined)
})
