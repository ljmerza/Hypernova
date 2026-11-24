import { test } from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

// The module's own source files (everything next to sessions.ts that isn't a test or given).
const HERE = path.dirname(fileURLToPath(import.meta.url))
const ROOT = path.join(HERE, '..', '..', '..', 'src', 'terms', 'sessions')
const files = fs.readdirSync(ROOT).filter(f => f.endsWith('.ts')).map(f => path.join(ROOT, f))

/** The table of "The log": each line's fixed words, in order. */
const TABLE: string[][] = [
  ['drew', 'for its own size, then typed again'],
  ['menu before the first prompt in'],
  ['claude attach holder', 'drifted off', '(shows', '): attaching afresh'],
  ['attached shared terminal', 'to claude agents job', 'for'],
  ['claude attach for a handed-back ask of', 'didn’t open'],
  ['claude attach for a handed-back ask failed'],
  ['claude --bg started nothing:'],
  ['started claude agents job', 'for', 'in'],
  ['claude agents job', 'waits on a dialog before its first prompt: claude attach'],
  ['claude attach for job', 'before its first prompt didn’t open'],
  ['claude attach before a first prompt failed'],
]

function logCalls(): { file: string; line: string; words: string[] }[] {
  const out: { file: string; line: string; words: string[] }[] = []
  for (const file of files) {
    for (const line of fs.readFileSync(file, 'utf8').split('\n')) {
      if (!/\.log\(/.test(line) || /^\s*(\/\/|\*)/.test(line)) continue
      const call = line.slice(line.search(/\blog\(/))
      const words = [...call.matchAll(/'((?:[^'\\]|\\.)*)'/g)].map(m => m[1])
      out.push({ file: path.basename(file), line: line.trim(), words })
    }
  }
  return out
}

test('job rule 4, the log: only the lines of the table, each one call with its fixed words as literals on its first line', () => {
  const calls = logCalls()
  assert.ok(calls.length >= TABLE.length)
  for (const c of calls) {
    assert.ok(TABLE.some(t => JSON.stringify(t) === JSON.stringify(c.words)), `a log line not in the table: ${c.line}`)
    // The fixed words start on the call's first line (the call is whole on it).
    assert.match(c.line, /\.log\('[^']+'(, [^;]*)?\)/)
  }
  for (const t of TABLE) assert.ok(calls.some(c => JSON.stringify(c.words) === JSON.stringify(t)), `missing: ${t[0]}`)
})

test('job rule 4, the log: never a menu, a prompt or a screen as a value (only ids, jobs, folders, counts, errors and the --bg output)', () => {
  const allowed = /^(termId|have|id|job|first8\(.*\)|o\.cwd|e|cut\(out\.trim\(\), BG_OUTPUT_MAX\)|JSON\.stringify\(H\(\)\.title\(have\)\) \+ '\): attaching afresh'|`\(\$\{kind\} of \$\{menu\.alternatives\.length\}, \$\{terminal\}, \$\{s\.condition\}\)`)$/
  for (const c of logCalls()) {
    const inner = c.line.slice(c.line.indexOf('log(') + 4, c.line.lastIndexOf(')'))
    const parts = inner.split(/,(?![^(]*\))(?=(?:[^'`]*['`][^'`]*['`])*[^'`]*$)/).map(p => p.trim())
    for (const p of parts) {
      if (/^'.*'$/.test(p)) continue
      assert.match(p, allowed, `a value in the log: ${p} (${c.line})`)
    }
  }
})
