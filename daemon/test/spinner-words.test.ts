// Claude Code's own working words (spinner-words.ts; docs/PROTOCOL.md, "Working words"): the word read off real
// 2.1.326 and 2.1.327 screens recorded in a throwaway home (test/fixtures/spinner-screens/verb-*.txt) and the
// 2.1.317 lines kept from before; the learned file's bounds; `spinnerVerbs` as Claude Code 2.1.327 merges it
// (measured: the highest file's mode, every file's words); and nothing else of a settings file leaving the reader.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { mkdirSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'
import { scratchDir } from './helpers/e2e.ts'
import {
  LEARNED_MAX, VERB_MAX, cleanVerb, fallbackWords, learnable, openLearned, ownVerbsFor, ownVerbsIn, ownVerbsInEffect, pickWord, verbOnScreen,
} from '../src/spinner-words.ts'

const FIX = join(dirname(fileURLToPath(import.meta.url)), 'fixtures', 'spinner-screens')
const screen = (name: string): string[] => readFileSync(join(FIX, name), 'utf8').split('\n')
const RULE = '─'.repeat(100)
/** A screen with [line] just above an empty input box, as Claude Code draws it. */
const above = (...lines: string[]): string[] => ['❯ [Hypernova test] a prompt', ...lines, RULE, '❯ ', RULE, '  ⏸ manual mode on · esc to interrupt']

// ── Reading the screen ───────────────────────────────────────────────────────────────────────────────

const RECORDED: Record<string, string> = {
  'verb-2.1.327-bare.txt': 'Ruminating',
  'verb-2.1.327-bare-tip.txt': 'Spinning',
  'verb-2.1.327-hook.txt': 'Ruminating',
  'verb-2.1.327-hook-tip-tool.txt': 'Spinning',
  'verb-2.1.327-time-tool.txt': 'Ruminating',
  'verb-2.1.327-time-tip-tool.txt': 'Spinning',
  'verb-2.1.327-own-words.txt': "Odd's verb 9",
  'verb-2.1.327-own-words-tip.txt': "Odd's verb 9",
  'verb-2.1.326-bare.txt': 'Waddling',
  'verb-2.1.326-bare-tip.txt': 'Transmogrifying',
  'verb-2.1.326-hook.txt': 'Waddling',
  'verb-2.1.326-hook-tip-tool.txt': 'Transmogrifying',
  'verb-2.1.326-time-tool.txt': 'Waddling',
  'verb-2.1.326-time-tip-tool.txt': 'Transmogrifying',
}

test('every recorded 2.1.326 and 2.1.327 screen gives the word its spinner shows, and nothing else', () => {
  const names = readdirSync(FIX).filter((f) => f.startsWith('verb-'))
  assert.deepEqual(names.sort(), Object.keys(RECORDED).sort(), 'every recorded screen has its word here')
  for (const [name, word] of Object.entries(RECORDED)) {
    const lines = screen(name)
    const spinner = lines.find((l) => l.includes(`${word}…`))
    assert.ok(spinner, `${name}: the word is on the screen as drawn`)
    assert.equal(verbOnScreen(lines), word, name)
  }
})

test('the 2.1.317 lines kept from before: the word of each spinner line, none from anything else', () => {
  const rows = JSON.parse(readFileSync(join(FIX, 'lines-2.1.317.json'), 'utf8')) as Array<{ line: string; none?: boolean }>
  const words: Array<string | null> = rows.map((r) => verbOnScreen(above(r.line)))
  assert.deepEqual(words, ['Moonwalking', 'Flambéing', 'Brewing', 'Brewing', 'Brewing', 'Proofing', 'Roosting', 'Herding', 'Composing', null, null, null, null, null])
})

test('a tool row with an ellipsis is never the spinner, and the line nearest the box wins', () => {
  assert.equal(verbOnScreen(above('  Running 1 shell command…')), null, 'an indented tool row')
  assert.equal(verbOnScreen(above('● Reading 2 files…')), null, 'a tool row’s bullet isn’t a spinner glyph')
  assert.equal(verbOnScreen(above('  ⎿  Running…')), null)
  assert.equal(verbOnScreen(above('✻ Worked for 13s · done 10:36 PM')), null, 'a finished turn')
  assert.equal(verbOnScreen(above('✢ Pondering… (3s)', '✶ Musing… ')), 'Musing')
  assert.equal(verbOnScreen(above('✢ Pondering')), null, 'cut before its ellipsis')
  assert.equal(verbOnScreen(['✢ Pondering… ']), null, 'no input box: nothing is read')
  // The hook and time part, cut at the screen's edge, doesn't matter.
  assert.equal(verbOnScreen(above('· Pondering… (running UserPromptSubmit hook · 0s')), 'Pondering')
})

test('a word is at most 60 characters with a letter and no control characters or ellipsis', () => {
  assert.equal(cleanVerb('  Pondering  '), 'Pondering')
  assert.equal(cleanVerb('x'.repeat(VERB_MAX)), 'x'.repeat(VERB_MAX))
  assert.equal(cleanVerb('x'.repeat(VERB_MAX + 1)), null)
  for (const bad of ['', '   ', '123', 'a\nb', 'a\tb', 'a…b', 'a\u007fb', 7, null, ['a']]) assert.equal(cleanVerb(bad), null, JSON.stringify(bad))
  assert.equal(verbOnScreen(above(`✢ ${'y'.repeat(VERB_MAX + 1)}… `)), null)
})

// ── The learned words ────────────────────────────────────────────────────────────────────────────────

test('what may be learned: one word, a capital first, letters, hyphens and apostrophes', () => {
  for (const w of ['Flambéing', 'Topsy-turvying', 'Waddling', "Beboppin'"]) assert.ok(learnable(w), w)
  for (const w of ['Two words here', "Odd's verb 9", 'pondering', 'Ab', 'Compacting conversation', 'X'.repeat(40), 'Ponder1ng']) assert.ok(!learnable(w), w)
})

test('the learned file: each word once, at most its bound, the oldest dropped first, kept across a restart', () => {
  const dir = scratchDir('hn-learned-')
  try {
    const file = join(dir, 'support', 'spinner-words.json')
    const l = openLearned(file, 3)
    assert.deepEqual(l.words(), [], 'no file: no words')
    assert.equal(l.learn('Alphaing'), true)
    assert.equal(l.learn('alphaing'), false, 'letter case aside, it’s the same word')
    assert.equal(l.learn('Two words'), false, 'not a word of Claude Code’s own')
    assert.equal(l.learn('Betaing'), true)
    assert.equal(l.learn('Gammaing'), true)
    assert.equal(l.learn('Deltaing'), true)
    assert.deepEqual(l.words(), ['Betaing', 'Gammaing', 'Deltaing'])
    assert.deepEqual(JSON.parse(readFileSync(file, 'utf8')), { words: ['Betaing', 'Gammaing', 'Deltaing'] }, 'the file holds the words and nothing else')
    assert.deepEqual(openLearned(file, 3).words(), ['Betaing', 'Gammaing', 'Deltaing'], 'read back')
    assert.deepEqual(openLearned(file, 2).words(), ['Gammaing', 'Deltaing'], 'a smaller bound keeps the newest')
    writeFileSync(file, JSON.stringify({ words: ['Fine', 'Fine', 'not one', 42, 'Okaying'] }))
    assert.deepEqual(openLearned(file, 3).words(), ['Fine', 'Okaying'], 'a file changed by hand: only words, each once')
    writeFileSync(file, '{not json')
    assert.deepEqual(openLearned(file, 3).words(), [], 'a broken file starts empty')
    assert.equal(LEARNED_MAX, 200)
    const big = openLearned(join(dir, 'big.json'))
    for (let i = 0; i < 250; i++) big.learn(`Word${String.fromCharCode(97 + (i % 26))}${String.fromCharCode(97 + Math.floor(i / 26))}ing`)
    assert.equal(big.words().length, 200)
  } finally {
    rmSync(dir, { recursive: true, force: true })
  }
})

// ── spinnerVerbs ─────────────────────────────────────────────────────────────────────────────────────

test('one file’s spinnerVerbs: Claude Code’s rules, measured on 2.1.327 (mode required, one word or more, no other key)', () => {
  assert.deepEqual(ownVerbsIn({ spinnerVerbs: { mode: 'replace', verbs: ['Baking', ' Two words here '] } }), { mode: 'replace', verbs: ['Baking', 'Two words here'] })
  assert.deepEqual(ownVerbsIn({ spinnerVerbs: { mode: 'append', verbs: ['Baking'] } }), { mode: 'append', verbs: ['Baking'] })
  for (const bad of [
    { spinnerVerbs: { verbs: ['Baking'] } }, // no mode: 2.1.327 refuses the file
    { spinnerVerbs: { mode: 'mix', verbs: ['Baking'] } },
    { spinnerVerbs: { mode: 'append', verbs: [] } },
    { spinnerVerbs: { mode: 'append', verbs: ['Baking', ''] } },
    { spinnerVerbs: { mode: 'append', verbs: ['Baking', 3] } },
    { spinnerVerbs: { mode: 'append', verbs: ['Baking'], extra: 1 } },
    { spinnerVerbs: ['Baking'] },
    { spinnerVerbs: null },
    {},
    null,
    ['spinnerVerbs'],
  ]) assert.equal(ownVerbsIn(bad), null, JSON.stringify(bad))
})

test('precedence across user, project and local: the highest file’s mode, every file’s words', () => {
  const user = { spinnerVerbs: { mode: 'replace', verbs: ['Userverbing'] } }
  const project = { spinnerVerbs: { mode: 'replace', verbs: ['Projverbing'] } }
  const local = { spinnerVerbs: { mode: 'replace', verbs: ['Localverbing'] } }
  // Measured: all three words came up in eight turns.
  assert.deepEqual(ownVerbsInEffect([user, project, local]), { mode: 'replace', verbs: ['Userverbing', 'Projverbing', 'Localverbing'] })
  // Measured: the local file's append over the user's replace brought Claude Code's own words back.
  assert.deepEqual(ownVerbsInEffect([user, {}, { spinnerVerbs: { mode: 'append', verbs: ['Localverbing'] } }]), { mode: 'append', verbs: ['Userverbing', 'Localverbing'] })
  // Measured: the project's replace over the user's append: only the two files' words.
  assert.deepEqual(ownVerbsInEffect([{ spinnerVerbs: { mode: 'append', verbs: ['Two words here'] } }, project, null]), { mode: 'replace', verbs: ['Two words here', 'Projverbing'] })
  // A file whose spinnerVerbs Claude Code refuses gives nothing, mode included.
  assert.deepEqual(ownVerbsInEffect([user, { spinnerVerbs: { verbs: ['Nomode'] } }]), { mode: 'replace', verbs: ['Userverbing'] })
  assert.deepEqual(ownVerbsInEffect([user, user]), { mode: 'replace', verbs: ['Userverbing'] }, 'each word once')
  assert.equal(ownVerbsInEffect([{}, null, { permissions: {} }]), null)
})

test('the files: user, project and local read for the session’s folder; only spinnerVerbs leaves the reader', () => {
  const dir = scratchDir('hn-ownverbs-')
  const logged: unknown[] = []
  const saved = { log: console.log, error: console.error, warn: console.warn, info: console.info }
  try {
    const claude = join(dir, 'claude')
    const proj = join(dir, 'proj')
    mkdirSync(join(proj, '.claude'), { recursive: true })
    mkdirSync(claude, { recursive: true })
    const SECRET = 'sk-ant-api03-SECRET-should-never-leave'
    writeFileSync(join(claude, 'settings.json'), JSON.stringify({
      env: { ANTHROPIC_AUTH_TOKEN: SECRET }, apiKeyHelper: `echo ${SECRET}`, hooks: { Stop: [] },
      spinnerVerbs: { mode: 'append', verbs: ['Userverbing'] },
    }))
    writeFileSync(join(proj, '.claude', 'settings.json'), JSON.stringify({ mcpServers: { x: { env: { KEY: SECRET } } }, spinnerVerbs: { mode: 'append', verbs: ['Projverbing'] } }))
    writeFileSync(join(proj, '.claude', 'settings.local.json'), JSON.stringify({ spinnerVerbs: { mode: 'replace', verbs: ['Localverbing'] }, permissions: { allow: [SECRET] } }))
    for (const k of ['log', 'error', 'warn', 'info'] as const) console[k] = (...a: unknown[]) => void logged.push(a)
    const got = ownVerbsFor(proj, claude)
    assert.deepEqual(got, { mode: 'replace', verbs: ['Userverbing', 'Projverbing', 'Localverbing'] })
    assert.ok(!JSON.stringify(got).includes('SECRET'), 'nothing else of the files')
    // No project folder: the user's file alone.
    assert.deepEqual(ownVerbsFor(null, claude), { mode: 'append', verbs: ['Userverbing'] })
    // A broken file and a folder where a file should be: nothing from them, and nothing said.
    writeFileSync(join(proj, '.claude', 'settings.local.json'), `{"env": {"T": "${SECRET}"}, broken`)
    rmSync(join(proj, '.claude', 'settings.json'))
    mkdirSync(join(proj, '.claude', 'settings.json'))
    assert.deepEqual(ownVerbsFor(proj, claude), { mode: 'append', verbs: ['Userverbing'] })
    assert.deepEqual(logged, [], 'nothing logged, not even a parse error')
  } finally {
    Object.assign(console, saved)
    rmSync(dir, { recursive: true, force: true })
  }
})

// ── The fallback list and its pick ───────────────────────────────────────────────────────────────────

test('the fallback list: learned words with the owner’s for append, the owner’s alone for replace, empty with neither', () => {
  assert.deepEqual(fallbackWords(['Alphaing', 'Betaing'], null), ['Alphaing', 'Betaing'])
  assert.deepEqual(fallbackWords(['Alphaing'], { mode: 'append', verbs: ['Baking', 'Alphaing'] }), ['Alphaing', 'Baking'])
  assert.deepEqual(fallbackWords(['Alphaing'], { mode: 'replace', verbs: ['Baking'] }), ['Baking'])
  assert.deepEqual(fallbackWords([], null), [])
})

test('a pick is the same for the same session and turn, and spreads over the list', () => {
  const words = ['Alphaing', 'Betaing', 'Gammaing', 'Deltaing']
  assert.equal(pickWord([], 's:1'), null)
  assert.equal(pickWord(words, 'sess-a:1800000000000'), pickWord([...words], 'sess-a:1800000000000'))
  const seen = new Set<string | null>()
  for (let i = 0; i < 40; i++) seen.add(pickWord(words, `sess-a:${1800000000000 + i * 1000}`))
  assert.equal(seen.size, 4, 'turns get different words')
})
