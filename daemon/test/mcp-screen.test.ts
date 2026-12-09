// /mcp's screens as they are, each a real one from Claude Code 2.1.317 (fixtures/mcp-screens), 2.1.326 (v326-*) or 2.1.327 (v327-*).
import assert from 'node:assert/strict'
import { test } from 'node:test'
import { screenFile as screen } from './played-mcp-term.ts'
const { mcpHits, noMcpServers, noMcpServersCount, readMcpList, readMcpPage, readMcpTools, showsMcpDialog, wholeName } = await import('../src/mcp-screen.ts')

const SECRET = 'PLANTEDsecret0123456789abcdef'

test('the list: each server with its status, where it comes from and its tools', () => {
  const l = readMcpList(screen('list-needs-auth'))!
  assert.equal(l.total, 6)
  assert.deepEqual(
    l.rows.map((r) => [r.name, r.status, r.source, r.toolCount]),
    [
      ['projsrv', 'connected', 'project', 1],
      ['many', 'connected', 'local', 30],
      ['slowstart', 'pending', 'local', null],
      ['two words', 'connected', 'local', 1],
      ['webauth', 'needs-auth', 'local', null],
      ['usertiny', 'connected', 'user', 1],
    ],
  )
  assert.equal(l.rows[0]!.cursor, true)
  assert.equal(l.rows[1]!.cursor, false)
})

test('the list: failed, off, and off with a notice laid over the rule while Claude works', () => {
  const failed = readMcpList(screen('list-mixed'))!
  assert.equal(failed.rows.find((r) => r.name === 'broken')!.status, 'failed')
  assert.equal(failed.rows.find((r) => r.name === 'broken')!.toolCount, null)
  const off = readMcpList(screen('busy-list-disabled'))!
  assert.equal(off.rows.find((r) => r.name === 'tiny')!.status, 'disabled')
  assert.equal(off.total, 3)
})

test('a narrow screen cuts names and pages the list', () => {
  const l = readMcpList(screen('list-narrow-cut'))!
  assert.equal(l.total, 41)
  assert.equal(l.moreBelow, 17)
  assert.equal(l.rows[0]!.cut, true)
  assert.equal(l.rows[0]!.toolCount, 1)
  assert.equal(wholeName(l.rows[0]!.name, ['srv-00-with-a-rather-long-name-indeed', 'srv-01-with-a-rather-long-name-indeed']), 'srv-00-with-a-rather-long-name-indeed')
  assert.equal(wholeName(l.rows[0]!.name, ['other']), null)
  assert.equal(wholeName('srv-…', ['srv-00', 'srv-01']), null, 'two it could be is none')
})

test('a server’s page: only its status and its options, never its command, URL or file', () => {
  const c = readMcpPage(screen('page-connected'))!
  assert.equal(c.status, 'connected')
  assert.deepEqual(c.options, ['View tools', 'Reconnect', 'Disable'])
  assert.equal(c.cursor, 0)
  assert.deepEqual(readMcpPage(screen('page-failed'))!.options, ['Reconnect', 'Disable'])
  assert.equal(readMcpPage(screen('page-failed'))!.status, 'failed')
  const auth = readMcpPage(screen('page-needs-auth'))!
  assert.equal(auth.status, 'needs-auth')
  assert.deepEqual(auth.options, ['Authenticate', 'Disable'])
  assert.deepEqual(readMcpPage(screen('page-authed'))!.options, ['View tools', 'Re-authenticate', 'Clear authentication', 'Reconnect', 'Disable'])
  // A secret on the command line, as the page would print it, goes nowhere.
  const planted = screen('page-connected').replace(/Command: .*/, `Command:   mytool --token ${SECRET} https://user:${SECRET}@example.com`)
  assert.ok(planted.includes(SECRET))
  assert.ok(!JSON.stringify(readMcpPage(planted)).includes(SECRET))
  assert.ok(!JSON.stringify(readMcpList(planted)).includes(SECRET))
  assert.equal(readMcpTools(planted), null)
})

test('the tools: names and hints, paged', () => {
  const t = readMcpTools(screen('tools-paged'))!
  assert.equal(t.total, 30)
  assert.equal(t.moreBelow, 5)
  assert.deepEqual(t.tools[0], { name: 'tool_00', cut: false, cursor: true, readOnly: true })
  assert.deepEqual(t.tools[1], { name: 'tool_01', cut: false, cursor: false, destructive: true })
  assert.deepEqual(t.tools[2], { name: 'tool_02', cut: false, cursor: false })
  const mid = readMcpTools(screen('tools-paged-mid'))!
  assert.equal(mid.moreAbove, 3)
  assert.equal(mid.moreBelow, 3)
  assert.equal(mid.tools[0]!.name, 'tool_03')
})

test('which screen it is', () => {
  for (const s of ['list-mixed', 'list-needs-auth', 'page-connected', 'page-failed', 'tools-paged', 'busy-list-disabled']) assert.equal(showsMcpDialog(screen(s)), true, s)
  for (const s of ['dismissed-idle', 'result-reconnected', 'result-no-servers', 'busy-result', 'busy-dismissed']) assert.equal(showsMcpDialog(screen(s)), false, s)
  assert.equal(readMcpList(screen('dismissed-idle')), null)
  assert.equal(noMcpServers(screen('result-no-servers')), true)
  assert.equal(noMcpServers(screen('dismissed-idle')), false)
})

test('what /mcp answers, under the command or beside a turn', () => {
  const one = (file: string, action: 'reconnect' | 'enable' | 'disable', name: string) => mcpHits(screen(file), action, name).at(-1)
  assert.equal(one('result-reconnected', 'reconnect', 'many')!.said, 'ok')
  assert.equal(one('busy-result', 'reconnect', 'many')!.said, 'ok')
  assert.equal(one('result-reconnect-failed', 'reconnect', 'broken')!.said, 'failed')
  assert.equal(one('result-disabled', 'disable', 'many')!.said, 'ok')
  assert.equal(one('result-enabled', 'enable', 'many')!.said, 'ok')
  assert.equal(one('result-not-found', 'reconnect', 'nosuch')!.said, 'not_found')
  assert.equal(one('result-other-session', 'enable', 'many')!.said, 'other_session')
  // The same words about another server aren't this one's.
  assert.equal(mcpHits(screen('result-reconnected'), 'reconnect', 'man').length, 0)
  // A name with a regular expression's characters in it is only a name.
  assert.equal(mcpHits(screen('result-reconnected'), 'reconnect', 'm.ny').length, 0)
  assert.equal(mcpHits(`  ⎿  "two words" is disabled — enable it in /mcp first`, 'reconnect', 'two words')[0]!.said, 'turned_off')
  assert.equal(mcpHits(`  ⎿  two words requires authentication. Use /mcp to authenticate.`, 'reconnect', 'two words')[0]!.said, 'needs_auth')
  assert.equal(mcpHits(`  ⎿  MCP server "x" is already disabled`, 'disable', 'x')[0]!.said, 'already')
  assert.equal(mcpHits(`  ⎿  x was disabled in another session — disable and re-enable it in /mcp, or restart, to reconnect`, 'reconnect', 'x')[0]!.said, 'other_session')
  // What an error quotes is masked.
  const secret = mcpHits(`  ⎿  Failed to reconnect to x: bad --token ${SECRET}`, 'reconnect', 'x')[0]!
  assert.equal(secret.said, 'failed')
  assert.ok(!secret.words.includes(SECRET))
})

// ── Claude Code 2.1.327 (fixtures v327-*, recorded in a throwaway home against the stand-in provider) ──

// The stand-in server's token as the fixtures have it (made-up characters, the recorded one's length).
const V327_TOKEN = 'Xq7RmZp2LwT9cVb4NkHs8DjF1gYa6oUe3iEt5Qn0rWx'

test('2.1.327’s list: titled “MCP servers”, the same rows', () => {
  const l = readMcpList(screen('v327-list'))!
  assert.ok(l, 'read as the list')
  assert.equal(l.total, 2)
  assert.deepEqual(
    l.rows.map((r) => [r.name, r.status, r.source, r.toolCount, r.cursor]),
    [
      ['broken', 'failed', 'local', null, true],
      ['tiny', 'connected', 'local', 2, false],
    ],
  )
  assert.equal(readMcpList(screen('v327-list-off'))!.rows.find((r) => r.name === 'tiny')!.status, 'disabled')
  assert.equal(readMcpList(screen('v327-list-busy'))!.rows.find((r) => r.name === 'tiny')!.status, 'disabled')
  const paged = readMcpList(screen('v327-list-paged'))!
  assert.equal(paged.total, 32)
  assert.equal(paged.moreBelow, 9)
  assert.equal(paged.rows.length, 23)
})

test('2.1.327’s server page: unnumbered options with Back, “Esc to go back”, and still nothing of its command', () => {
  const c = readMcpPage(screen('v327-page-connected'))!
  assert.ok(c, 'read as a page')
  assert.equal(c.status, 'connected')
  assert.deepEqual(c.options, ['View tools', 'Reconnect', 'Disable in this project', 'Back'])
  assert.equal(c.cursor, 0)
  const f = readMcpPage(screen('v327-page-failed'))!
  assert.equal(f.status, 'failed')
  assert.deepEqual(f.options, ['Reconnect', 'Disable in this project', 'Back'])
  assert.equal(readMcpPage(screen('v327-page-failed-back'))!.cursor, 2)
  const off = readMcpPage(screen('v327-page-disabled'))!
  assert.equal(off.status, 'disabled')
  assert.deepEqual(off.options, ['Enable', 'Back'])
  for (const s of ['v327-page-connected', 'v327-page-failed', 'v327-page-disabled']) {
    assert.ok(screen(s).includes(V327_TOKEN), `${s} prints the command`)
    const read = JSON.stringify(readMcpPage(screen(s)))
    assert.ok(!read.includes(V327_TOKEN) && !read.includes('tiny.mjs') && !read.includes('.claude.json'), read)
    assert.equal(readMcpList(screen(s)), null)
    assert.equal(readMcpTools(screen(s)), null)
  }
})

test('2.1.327’s tools, and its tool detail counts as its dialog', () => {
  const t = readMcpTools(screen('v327-tools'))!
  assert.ok(t, 'read as the tools')
  assert.equal(t.total, 2)
  assert.deepEqual(t.tools, [
    { name: 'echo', cut: false, cursor: true, readOnly: true },
    { name: 'wipe', cut: false, cursor: false, destructive: true },
  ])
  assert.equal(showsMcpDialog(screen('v327-tool-detail')), true)
})

test('2.1.327: which screen it is, and its “No MCP servers loaded”', () => {
  for (const s of ['v327-list', 'v327-list-off', 'v327-list-busy', 'v327-list-paged', 'v327-page-connected', 'v327-page-failed', 'v327-page-disabled', 'v327-tools']) assert.equal(showsMcpDialog(screen(s)), true, s)
  for (const s of ['v327-idle', 'v327-result-typed', 'v327-result-more', 'v327-busy-reconnected', 'v327-busy-dismissed', 'v327-no-servers']) assert.equal(showsMcpDialog(screen(s)), false, s)
  assert.equal(noMcpServers(screen('v327-no-servers')), true)
  assert.equal(noMcpServers(screen('v327-idle')), false)
  assert.equal(noMcpServersCount(screen('v327-no-servers')), 1)
  assert.equal(noMcpServersCount(screen('result-no-servers')), 1)
})

test('2.1.327’s typed answers: “Reconnected to”, “Couldn’t reconnect to”, “Turned on/off”, “is already on/off”', () => {
  const one = (file: string, action: 'reconnect' | 'enable' | 'disable', name: string) => mcpHits(screen(file), action, name).at(-1)
  assert.deepEqual(one('v327-result-typed', 'reconnect', 'tiny'), { said: 'ok', words: 'Reconnected to tiny' })
  assert.deepEqual(one('v327-result-typed', 'reconnect', 'broken'), { said: 'failed', words: 'Couldn\'t reconnect to broken' })
  assert.equal(one('v327-result-typed', 'disable', 'tiny')!.said, 'ok')
  assert.equal(one('v327-result-typed', 'enable', 'tiny')!.said, 'ok')
  assert.equal(mcpHits(screen('v327-result-more'), 'disable', 'tiny').at(-1)!.said, 'already')
  assert.deepEqual(mcpHits(screen('v327-result-more'), 'enable', 'tiny').map((h) => h.said), ['ok', 'already'])
  assert.equal(one('v327-result-more', 'reconnect', 'tiny')!.said, 'turned_off')
  assert.equal(one('v327-result-more', 'reconnect', 'nosuch')!.said, 'not_found')
  // Beside a turn, right-aligned over the rule.
  assert.equal(one('v327-busy-reconnected', 'reconnect', 'tiny')!.said, 'ok')
  assert.equal(one('v327-busy-disabled', 'disable', 'tiny')!.said, 'ok')
  assert.equal(one('v327-busy-enabled', 'enable', 'tiny')!.said, 'ok')
  // The words of an on aren't an off's, and another server's aren't this one's.
  assert.equal(mcpHits(screen('v327-busy-enabled'), 'disable', 'tiny').length, 0)
  assert.equal(mcpHits(screen('v327-result-typed'), 'reconnect', 'tin').length, 0)
  // A sign-in, the menu's reconnect that loaded no tools, and a quoted name of another session's off.
  assert.equal(mcpHits('  ⎿  two words needs sign-in. Use /mcp to sign in.', 'reconnect', 'two words')[0]!.said, 'needs_auth')
  assert.equal(mcpHits('  ⎿  Reconnected to x, but couldn\'t load its tools: nope', 'reconnect', 'x').length, 0)
  assert.equal(mcpHits('  ⎿  "x" was disabled in another session — disable and re-enable it in /mcp, or restart, to reconnect', 'reconnect', 'x')[0]!.said, 'other_session')
  assert.equal(mcpHits('  ⎿  "ax" was disabled in another session — disable and re-enable it in /mcp, or restart, to reconnect', 'reconnect', 'x').length, 0)
})

test('2.1.326’s typed answers, its failed reconnect too', () => {
  const one = (file: string, action: 'reconnect' | 'enable' | 'disable', name: string) => mcpHits(screen(file), action, name).at(-1)
  assert.equal(one('v326-result-typed', 'reconnect', 'tiny')!.said, 'ok')
  assert.deepEqual(one('v326-result-typed', 'reconnect', 'broken'), { said: 'failed', words: 'Couldn\'t reconnect to broken' })
  assert.equal(one('v326-result-typed', 'disable', 'tiny')!.said, 'ok')
  assert.equal(one('v326-result-typed', 'enable', 'tiny')!.said, 'ok')
  assert.deepEqual(mcpHits(screen('v326-result-more'), 'enable', 'tiny').map((h) => h.said), ['ok', 'already'])
})

test('2.1.327’s list of one server: no “to navigate” in its keys, still the list', () => {
  const l = readMcpList(screen('v327-list-one'))!
  assert.ok(l, 'read as the list')
  assert.equal(l.total, 1)
  assert.deepEqual(l.rows.map((r) => [r.name, r.status, r.source, r.toolCount, r.cursor]), [['tiny', 'connected', 'local', 1, true]])
  assert.ok(showsMcpDialog(screen('v327-list-one')))
})

// A person's own /mcp is never offered to the phones as a question.
test('mcpOwnMenu: /mcp’s own list, page and tools, never a permission dialog, a checklist or another menu', async () => {
  const { mcpOwnMenu } = await import('../src/mcp-screen.ts')
  const { dialogOf: menuOf } = await import('../src/term-link.ts')
  const { readFileSync, readdirSync } = await import('node:fs')
  const { join } = await import('node:path')
  const own = (text: string) => mcpOwnMenu(menuOf(text.split('\n')), text.split('\n'))
  for (const f of ['v327-list', 'v327-list-one', 'v327-list-paged', 'v327-page-connected', 'v327-page-disabled', 'v327-page-failed', 'v327-tools', 'list-needs-auth', 'page-connected', 'page-authed', 'tools-paged']) {
    assert.ok(own(screen(f)), `${f} is /mcp’s own`)
  }
  // No menu at all: nothing to leave out.
  assert.equal(own(screen('v327-idle')), false)
  // Every other menu the fixtures hold is still offered.
  const dir = join(import.meta.dirname, 'fixtures')
  for (const sub of ['permission-screens', 'question-screens', 'limit-screens', 'checklist-screens', 'login-screens', 'model-screens']) {
    for (const f of readdirSync(join(dir, sub))) {
      const text = readFileSync(join(dir, sub, f), 'utf8')
      assert.equal(own(text), false, `${sub}/${f}`)
    }
  }
  // A permission dialog or a checklist counts as itself, whatever /mcp left above it.
  const above = screen('v327-page-connected') + '\n' + readFileSync(join(dir, 'permission-screens', 'subagent-ask.txt'), 'utf8')
  const read = menuOf(above.split('\n'))
  assert.ok(read?.permission, 'read as the permission dialog')
  assert.equal(mcpOwnMenu(read, above.split('\n')), false)
})

// 2.1.329 (v329-*): a remote server on 127.0.0.1 that answered `initialize` with a JSON-RPC error. With HTTP 403 its page
// needs sign-in and says "Server message:"; with 200, 400, 404 or 500 it failed and says "Issue:" instead, which isn't read.
const V329_SECRET = 'RECsecretValue7f3a9c2e1b8d4f6a0c5e9b2d7f1a3c8e'
const LONG =
  'This server only accepts connections from approved clients. Your client was refused because its token expired on 2026-11-01; ' +
  'sign in again at https://auth.example.test/login?api_key [redacted] and then reconnect. Token presented: --token •••'

test('2.1.329’s page of a server that refused: its “Server message”, the status and options as before', () => {
  const p = readMcpPage(screen('v329-page-message'))!
  assert.equal(p.status, 'needs-auth')
  assert.deepEqual(p.options, ['Authenticate', 'Disable in this project', 'Back'])
  assert.equal(p.cursor, 0)
  assert.equal(p.message, 'Access denied for this client')
  // Its list says only "needs sign-in": the message is on the page alone.
  const l = readMcpList(screen('v329-list-refused'))!
  assert.deepEqual(
    l.rows.map((r) => [r.name, r.status]),
    [['gate', 'failed'], ['gate403', 'needs-auth'], ['gatelong', 'failed'], ['tiny', 'connected']],
  )
  assert.ok(!JSON.stringify(l).includes('Access denied'))
  // A message sent on two lines is drawn on one.
  assert.equal(readMcpPage(screen('v329-page-message-lines'))!.message, 'Refused. Second line of the refusal.')
})

test('2.1.329’s pages without the row read exactly as before, with no message', () => {
  const failed = readMcpPage(screen('v329-page-issue'))!
  assert.deepEqual(failed, { status: 'failed', options: ['Authenticate', 'Reconnect', 'Disable in this project', 'Back'], cursor: 0 })
  assert.ok(screen('v329-page-issue').includes('Issue:'), 'a failed page has its own row, not read')
  assert.deepEqual(readMcpPage(screen('v329-page-connected')), { status: 'connected', options: ['View tools', 'Reconnect', 'Disable in this project', 'Back'], cursor: 0 })
  for (const s of ['v327-page-connected', 'v327-page-failed', 'v327-page-disabled', 'page-connected', 'page-failed', 'page-needs-auth', 'page-authed']) {
    assert.ok(!('message' in readMcpPage(screen(s))!), s)
  }
})

test('2.1.329’s long message, wrapped at 60, 100 and 160 columns, reads back the same and whole', () => {
  for (const s of ['v329-page-message-narrow', 'v329-page-message-long', 'v329-page-message-wide']) {
    const p = readMcpPage(screen(s))!
    assert.equal(p.message, LONG, s)
    assert.deepEqual(p.options, ['Authenticate', 'Disable in this project', 'Back'], s)
  }
  // At 60 columns the address and the token are each broken mid-word over two lines.
  assert.ok(screen('v329-page-message-narrow').includes('sign in again at https://a\n'))
  assert.ok(screen('v329-page-message-narrow').includes('RECsecretValue7f3a9\n'))
  // Claude Code cuts a very long one with "…" itself: all it drew is read, to that mark.
  const cut = readMcpPage(screen('v329-page-message-cut'))!.message!
  assert.match(cut, /^Sentence 1 of a refusal that keeps going\. Sentence 2 .* Sentence 12 of a refusal that keeps …$/)
  assert.equal(cut.match(/Sentence \d+/g)!.length, 12)
})

test('2.1.329’s message is masked: a token Claude Code left in it, at any width, and a key in an address', () => {
  for (const s of ['v329-page-message-narrow', 'v329-page-message-long', 'v329-page-message-wide']) {
    assert.ok(screen(s).replace(/\s+/g, '').includes(V329_SECRET), `${s} shows the token`)
    const read = JSON.stringify(readMcpPage(screen(s)))
    // No piece of it either: at 60 columns a reading that put a space at each line's end would leave the token's tail.
    for (let i = 0; i + 8 <= V329_SECRET.length; i++) assert.ok(!read.includes(V329_SECRET.slice(i, i + 8)), `${s}: ${read}`)
    assert.ok(!read.includes('127.0.0.1') && !read.includes('.claude.json'), 'the URL and file lines aren’t read')
  }
  // A key Claude Code doesn't redact: the same screen with the address's value in place of its "[redacted]", the width kept.
  const key = 'Zq81Lm40Wx'
  const planted = screen('v329-page-message-long').replace('api_key [redacted]', `api_key=${key}`)
  assert.ok(planted.includes(`api_key=${key}`))
  assert.match(readMcpPage(planted)!.message!, /login\?api_key=••• and then reconnect/)
  assert.ok(!JSON.stringify(readMcpPage(planted)).includes(key))
  // Claude Code's own "[redacted]" for a bearer stays as it drew it.
  assert.equal(readMcpPage(screen('v329-page-message-bearer'))!.message, 'Bad header Authorization: Bearer [redacted]')
})

// 2.1.341 (v341-*): the same screens with their key hints in lower case, "enter to view · esc to close" and "esc to go back".
const V341 = ['v341-list', 'v341-list-one', 'v341-page-connected', 'v341-page-failed', 'v341-page-message', 'v341-page-one', 'v341-tools', 'v341-tool-detail']

test('2.1.341’s list in lower case: its rows, and a list of one server, which has no “to navigate”', () => {
  const l = readMcpList(screen('v341-list'))!
  assert.ok(l, 'read as the list')
  assert.equal(l.total, 3)
  assert.deepEqual(
    l.rows.map((r) => [r.name, r.status, r.source, r.toolCount, r.cursor]),
    [
      ['broken', 'failed', 'local', null, true],
      ['gate', 'needs-auth', 'local', null, false],
      ['tiny', 'connected', 'local', 2, false],
    ],
  )
  assert.ok(!screen('v341-list-one').includes('to navigate'))
  const one = readMcpList(screen('v341-list-one'))!
  assert.ok(one, 'a list of one read as the list')
  assert.equal(one.total, 1)
  assert.deepEqual(one.rows.map((r) => [r.name, r.status, r.toolCount, r.cursor]), [['tiny', 'connected', 2, true]])
})

test('2.1.341’s pages in lower case: status, options and the server’s message, still nothing of its command, URL or file', () => {
  assert.deepEqual(readMcpPage(screen('v341-page-connected')), { status: 'connected', options: ['View tools', 'Reconnect', 'Disable in this project', 'Back'], cursor: 0 })
  assert.deepEqual(readMcpPage(screen('v341-page-one')), { status: 'connected', options: ['View tools', 'Reconnect', 'Disable in this project', 'Back'], cursor: 0 })
  assert.deepEqual(readMcpPage(screen('v341-page-failed')), { status: 'failed', options: ['Reconnect', 'Disable in this project', 'Back'], cursor: 0 })
  assert.deepEqual(readMcpPage(screen('v341-page-message')), {
    status: 'needs-auth',
    options: ['Authenticate', 'Disable in this project', 'Back'],
    cursor: 0,
    message: 'Access denied for this client',
  })
  for (const s of ['v341-page-connected', 'v341-page-one', 'v341-page-failed', 'v341-page-message']) {
    const read = JSON.stringify(readMcpPage(screen(s)))
    for (const never of ['tiny.mjs', '.claude.json', '127.0.0.1', 'testrig', 'mcp-logs']) assert.ok(!read.includes(never), `${s}: ${read}`)
    assert.equal(readMcpList(screen(s)), null, s)
    assert.equal(readMcpTools(screen(s)), null, s)
  }
})

test('2.1.341’s tools and tool detail in lower case', () => {
  const t = readMcpTools(screen('v341-tools'))!
  assert.ok(t, 'read as the tools')
  assert.equal(t.total, 2)
  assert.deepEqual(t.tools, [
    { name: 'echo', cut: false, cursor: true, readOnly: true },
    { name: 'wipe', cut: false, cursor: false, destructive: true },
  ])
  assert.ok(screen('v341-tool-detail').includes('esc to go back'))
  for (const s of V341) assert.equal(showsMcpDialog(screen(s)), true, s)
  assert.equal(showsMcpDialog(screen('v341-idle')), false)
})

test('mcpOwnMenu: 2.1.341’s list, pages and tools aren’t offered to the phones', async () => {
  const { mcpOwnMenu } = await import('../src/mcp-screen.ts')
  const { dialogOf: menuOf } = await import('../src/term-link.ts')
  for (const s of V341.filter((s) => s !== 'v341-tool-detail')) {
    const lines = screen(s).split('\n')
    assert.ok(menuOf(lines), `${s} is read as a menu`)
    assert.ok(mcpOwnMenu(menuOf(lines), lines), `${s} is /mcp’s own`)
  }
})

// The net: a menu with /mcp's own page, tools or list shape is held back by its words alone, so a future change to the key
// hints shows as an MCP tab that can't read the terminal, never as a server's command line on the phones.
const OTHER_FOOTERS = ['  enter to select · esc to leave', '  ↑/↓ to navigate · enter to select']
const reworded = (s: string, footer: string) => screen(s).replace(/^.*\b(?:[Ee]nter|[Ee]sc) to\b.*$/m, footer)

test('mcpOwnMenu’s net: /mcp’s pages, tools and list are held back whatever their key hints say', async () => {
  const { mcpOwnMenu } = await import('../src/mcp-screen.ts')
  const { dialogOf: menuOf } = await import('../src/term-link.ts')
  const pages = ['v341-page-connected', 'v341-page-failed', 'v341-page-message', 'v341-page-one', 'v329-page-connected', 'v329-page-message', 'v327-page-connected', 'v327-page-disabled']
  for (const footer of OTHER_FOOTERS) {
    for (const s of [...pages, 'v341-tools', 'v327-tools', 'v341-list-one']) {
      const text = reworded(s, footer)
      assert.notEqual(text, screen(s), `${s}: its hint line was replaced`)
      const lines = text.split('\n')
      const menu = menuOf(lines)
      assert.ok(menu, `${s} with “${footer.trim()}” is still a menu, which would reach the phones`)
      assert.ok(mcpOwnMenu(menu, lines), `${s} with “${footer.trim()}” is held back`)
    }
    // The readers don't know these footers: only the net holds the pages and the tools back.
    for (const s of [...pages, 'v341-tools', 'v327-tools']) assert.equal(showsMcpDialog(reworded(s, footer)), false, `${s} with “${footer.trim()}”`)
  }
  assert.equal(showsMcpDialog(reworded('v341-list-one', OTHER_FOOTERS[0]!)), false)
})

test('mcpOwnMenu’s net catches nothing else: every other recorded screen, and menus that say “Status:” or “MCP server”', async () => {
  const { mcpOwnMenu } = await import('../src/mcp-screen.ts')
  const { dialogOf: menuOf } = await import('../src/term-link.ts')
  const { readFileSync, readdirSync } = await import('node:fs')
  const { join } = await import('node:path')
  const dir = join(import.meta.dirname, 'fixtures')
  let menus = 0
  for (const sub of readdirSync(dir).filter((d) => d.endsWith('-screens') && d !== 'mcp-screens')) {
    for (const f of readdirSync(join(dir, sub)).filter((f) => f.endsWith('.txt'))) {
      const lines = readFileSync(join(dir, sub, f), 'utf8').split('\n')
      const menu = menuOf(lines)
      if (menu) menus++
      assert.equal(mcpOwnMenu(menu, lines), false, `${sub}/${f}`)
    }
  }
  assert.ok(menus > 20, `only ${menus} menus among the other screens`)
  // A question whose words say "Status:", "Command:", "MCP server" or "Tools for", in the wrong place for /mcp's own.
  const menu = (heading: string | null, mainText: string[], o: object = {}) => ({ permission: null, submit: null, heading, mainText, ...o })
  const own = (m: ReturnType<typeof menu>) => mcpOwnMenu(m, [])
  assert.equal(own(menu('Deploy', ['Which server should get it?', 'Status: green', 'Command: make deploy', 'Config location: /etc/app.json'])), false)
  assert.equal(own(menu('MCP server', ['Which one should I add?', 'Status: none yet'])), false)
  assert.equal(own(menu('Setup', ['MCP server', 'Which should I add?'])), false, 'no labelled row')
  assert.equal(own(menu('Tools for the job', ['Which should I use?'])), false, 'no tool count')
  assert.equal(own(menu('MCP servers', ['Which should I add?'])), false, 'no server count')
  // A permission dialog or a checklist is never /mcp's own, whatever its words.
  assert.equal(own(menu('tiny', ['MCP server', 'Status: ✔ connected'], { permission: { function: 'Bash' } })), false)
  assert.equal(own(menu('Tools for tiny', ['2 tools'], { submit: 2 })), false)
  // The page's own shape is held back on its words alone.
  assert.equal(own(menu('tiny', ['MCP server', 'Status: ✔ connected', 'Command: /usr/bin/node /srv/tiny.mjs --token •••'])), true)
  assert.equal(own(menu('gate', ['MCP server', 'Status: ⚠ needs sign-in', 'URL: http://127.0.0.1:1/mcp'])), true)
  assert.equal(own(menu('Tools for two words', ['1 tool'])), true)
  assert.equal(own(menu('MCP servers', ['1 server'])), true)
})
