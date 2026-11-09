import { test } from 'node:test'
import assert from 'node:assert/strict'
import { maskSteps } from '../../src/normalize/masking.ts'
const N = `[a-z0-9_-]`
const NAME = `\\b(?:${N}{0,40}(?:token|secret|password|passwd|authorization|api[-_]?key)${N}{0,40}|${N}{0,40}[_-]auth(?:[_-]${N}{0,40})?|auth[_-]${N}{0,40})["']?\\s{0,8}[=:]\\s{0,8}[“‘]?`
const FLAG = `(?<![\\w-])--(?:token|password|api-key|secret|http-password|proxy-password)(?:=|\\s{1,8})`
// Step 4 written as one plain JavaScript regular expression, straight from the text (slow but exact).
const RE = new RegExp(`(?:(?:${NAME}|${FLAG})(?:(bearer|basic|token|bot|digest|oauth|apikey)\\s{1,8})?|(\\bbearer\\s{1,8}))(["']?)([^\\s"'“”‘’]{1,400})\\3`, 'gi')
const TOK = /^[A-Za-z0-9._~+/=-]+$/
function cred(c: string, scheme: boolean, bare: boolean) {
  const tok = c.length > 0 && TOK.test(c), mixed = /[a-z]/.test(c) && /[A-Z]/.test(c), digit = /\d/.test(c)
  if (bare) return c.length >= 16 && tok && (digit || mixed)
  if (scheme && c.length >= 8 && tok) return true
  return (c.length >= 8 && digit) || (c.length >= 16 && tok && mixed)
}
function ref(s: string, command: boolean) {
  return s.replace(RE, (all, scheme, bare, q, chars) => {
    const opening = all.slice(0, all.length - chars.length - 2 * q.length)
    const m = /[.,;:!?)\]}>]*$/.exec(chars)!
    const core = chars.slice(0, m.index), removed = m[0]
    if (!scheme && !bare && /tokens["']?\s{0,8}[=:]\s{0,8}[“‘]?$/i.test(opening) && /^\d[\d,._]*$/.test(core)) return all
    const hide = cred(core, !!scheme, !!bare) || (command && !bare && core !== '' && !core.startsWith('$'))
    return hide ? opening + '•••' + removed : all
  })
}
const frags = ['token', 'TOKEN', 'Tokens', 'api', '_key', 'api-key', 'auth', '_auth', 'AUTH-', 'x', 'my', '-', '_', '--', '--token', '--password', '--http-password', ' ', '  ', '\t', '=', ':', '"', "'", '“', '”', '‘', 'Bearer', 'bearer ', 'Basic ', 'Bot ', 'abc', 'ABC', '123', '4,5', '.', ')', ']', '$X', 'secret', 'passwd', 'authorization', 'abcDEF123ghi', 'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa', '/', '+']
let seed = 12345
const rnd = (n: number) => { seed = (seed * 1103515245 + 12345) & 0x7fffffff; return seed % n }
test('step 4 agrees with the literal regular expression of the specification', () => {
let bad = 0
for (let i = 0; i < 20000; i++) {
  let s = ''; const k = 1 + rnd(14)
  for (let j = 0; j < k; j++) s += frags[rnd(frags.length)]
  for (const cmd of [false, true]) {
    const a = maskSteps.keyValues(s, cmd), b = ref(s, cmd)
    if (a !== b) { if (bad++ < 3) assert.equal(a, b, JSON.stringify(s)) }
  }
}
assert.equal(bad, 0)
})
