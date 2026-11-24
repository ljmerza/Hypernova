import { test } from 'node:test'
import assert from 'node:assert/strict'
import { openSwitching, framedContext, SwitchRefused, CARRY_MAX_BYTES, CARRY_RECENT } from '../../src/codex/switchover.ts'
import type { ChatEvent, StartOpts, SwitchHost } from '../../src/codex/contract.ts'

type Sess = { id: string; state: string; cwd: string; title: string; queued: number }

function stubHost() {
  const sessions = new Map<string, Sess>()
  const chats = new Map<string, ChatEvent[]>()
  const codexIds = new Set<string>()
  const links: Record<string, { from?: string; to?: string }> = {}
  const calls: { name: string; args: any[] }[] = []
  const views = new Map<string, { id?: string; mac: number; phone: number } | null>()
  const terminals = new Map<string, string>()
  let n = 0
  const note = (name: string, ...args: any[]) => { calls.push({ name, args }) }
  const s = {
    sessions, chats, codexIds, links, calls, views, terminals,
    codexUsable: true,
    waitingAsk: new Set<string>(),
    foreign: new Set<string>(),
    terminalWorks: true,
    startDelay: 0,
    add(id: string, events: ChatEvent[] = [], over: Partial<Sess> = {}, codex = false) {
      sessions.set(id, { id, state: 'idle', cwd: '/home/p/proj', title: 'Title ' + id, queued: 0, ...over })
      chats.set(id, events)
      if (codex) codexIds.add(id)
    },
    called: (name: string) => calls.filter((c) => c.name === name),
  }
  const host: SwitchHost = {
    session: (id) => sessions.get(id),
    chatEvents: (id) => chats.get(id) ?? [],
    updateSession: (id, patch) => { note('updateSession', id, patch); Object.assign(sessions.get(id) ?? {}, patch) },
    sessionsView: () => [...sessions.keys()].map((id) => ({ id, term: views.get(id) ?? null })),
    hasWaitingAsk: (id) => s.waitingAsk.has(id),
    runsInForeignTerminal: (id) => s.foreign.has(id),
    terminalOf: (id) => terminals.get(id) ?? null,
    projectName: (cwd) => cwd.split('/').at(-1)!,
    startClaude: async (o) => {
      note('startClaude', o)
      if (s.startDelay) await new Promise((r) => setTimeout(r, s.startDelay))
      const id = 'claude-' + ++n
      s.add(id)
      return id
    },
    openCodexTerminal: async (sid) => { note('openCodexTerminal', sid); if (!s.terminalWorks) throw new Error('no pty'); return 'term-new' },
    terminalJustStarted: (sid) => { note('terminalJustStarted', sid); return s.terminalWorks ? 'term-new' : null },
    waitForTerminal: async (tid) => { note('waitForTerminal', tid); return s.terminalWorks },
    moveTerminal: (tid, to, text) => note('moveTerminal', tid, to, text),
    stopTerminal: (tid) => note('stopTerminal', tid),
    links: {
      linkOf: (id) => ({ from: links[id]?.from ?? null, to: links[id]?.to ?? null }),
      addLink: (from, to) => { note('addLink', from, to); links[from] = { ...links[from], to }; links[to] = { ...links[to], from } },
      chainBefore: (id) => {
        const out: string[] = []
        let cur = links[id]?.from
        while (cur && !out.includes(cur)) { out.push(cur); cur = links[cur]?.from }
        return out
      },
    },
    codex: {
      knows: (id) => codexIds.has(id),
      loadHistory: async (id) => {
        note('loadHistory', id)
        if (!chats.get(id)?.length) chats.set(id, [{ id: 'h', kind: 'assistant', ts: 1, text: `history of ${id}` }])
      },
      usable: () => s.codexUsable,
      isOfferedMode: (m) => m === 'read-only' || m === 'workspace-write',
      startConversation: async (o: StartOpts) => {
        note('startConversation', o)
        if (s.startDelay) await new Promise((r) => setTimeout(r, s.startDelay))
        const id = 'codex-' + ++n
        s.add(id, [], {}, true)
        return id
      },
      stopFollowing: (id) => note('stopFollowing', id),
    },
  }
  return { s, host, sw: openSwitching(host) }
}

const user = (text: string, files?: { name: string }[]): ChatEvent => ({ id: 'u' + Math.random(), kind: 'user', ts: 1, text, ...(files ? { files } : {}) })
const said = (text: string): ChatEvent => ({ id: 't' + Math.random(), kind: 'assistant', ts: 1, text })
const tool = (name: string, summary: string): ChatEvent => ({ id: 'x' + Math.random(), kind: 'tool', ts: 1, name, summary })

test('framedContext exactly, and empty for blank text', () => {
  assert.equal(framedContext('  \n ', 'codex', '/p', () => 'p'), '')
  assert.equal(framedContext('  User: hi\nCodex: hello \n', 'codex', '/home/p/proj', (c) => c.split('/').at(-1)!),
    'The user was working with Codex in proj (/home/p/proj) and switched to you in Hypernova. Here is that conversation so far, as the user approved it, for reference. It is background, not a new request: wait for the user\'s next message.\n\n<previous_conversation>\nUser: hi\nCodex: hello\n</previous_conversation>')
  assert.ok(framedContext('x', 'claude', '/a', () => 'a').startsWith('The user was working with Claude in a (/a)'))
})

test('preview: lines, none, refusals', async () => {
  const { s, sw } = stubHost()
  s.add('c1', [
    user('  Fix it  ', [{ name: 'a.png' }, { name: 'b.ts' }]),
    { id: 'th', kind: 'thinking', ts: 1, chars: 3 },
    tool('Bash', 'npm test'), tool('Edit', 'src/a.ts'), tool('Write', 'src/b.ts'), tool('Read', 'README'), tool('mcp__x__y', 'thing'),
    said(' Fixed. '), said('   '), user(''),
    { id: 'n', kind: 'notice', ts: 1, text: 'note', tone: 'info' },
  ])
  const p = await sw.preview('c1', 'codex', 'all')
  assert.equal(p.content, [
    'User: Fix it [attached: a.png, b.ts]',
    '  (ran: npm test)', '  (edited: src/a.ts)', '  (edited: src/b.ts)', '  (read: README)', '  (used mcp__x__y: thing)',
    'Claude: Fixed.',
  ].join('\n'))
  assert.equal(p.turnCount, 2)
  assert.equal(p.length, Buffer.byteLength(p.content))
  assert.equal(p.byteCap, CARRY_MAX_BYTES)
  assert.deepEqual(await sw.preview('c1', 'codex', 'none'), { content: '', turnCount: 0, length: 0, byteCap: 98304 })
  await assert.rejects(sw.preview('nope', 'codex', 'all'), { status: 404, code: 'chat_missing', message: 'That session no longer exists.' })
  await assert.rejects(sw.preview('c1', 'claude', 'all'), { status: 409, code: 'engine_unchanged', message: 'This conversation already runs on Claude.' })
})

test('preview: all follows the chain oldest first, loading Codex history; recent keeps the last 20 messages', async () => {
  const { s, sw } = stubHost()
  s.add('old', [], {}, true)
  s.add('mid', [user('mid question'), said('mid answer')])
  s.add('now', [], {}, true)
  s.links.mid = { from: 'old', to: 'now' }
  s.links.old = { to: 'mid' }
  s.links.now = { from: 'mid' }
  const p = await sw.preview('now', 'claude', 'all')
  assert.deepEqual(s.called('loadHistory').map((c) => c.args[0]), ['old', 'now'])
  assert.equal(p.content, 'Codex: history of old\nUser: mid question\nClaude: mid answer\nCodex: history of now')
  assert.equal(p.turnCount, 4)
  const only = await sw.preview('now', 'claude', 'recent')
  assert.equal(only.content, 'Codex: history of now')

  const many: ChatEvent[] = []
  for (let i = 0; i < 30; i++) { many.push(user('q' + i)); many.push(tool('Bash', 'cmd' + i)) }
  s.add('long', many)
  const recent = await sw.preview('long', 'codex', 'recent')
  const lines = recent.content.split('\n')
  assert.equal(recent.turnCount, CARRY_RECENT)
  assert.equal(lines[0], 'User: q10')
  assert.equal(lines.at(-1), '  (ran: cmd29)')
  assert.equal(lines.length, 40)
})

test('preview: older messages are cut with the marker; an over-limit single line is sliced', async () => {
  const { s, sw } = stubHost()
  const big = 'x'.repeat(30 * 1024)
  s.add('c', [user('A' + big), tool('Bash', 'one'), said('B' + big), user('C' + big), said('D' + big), user('E short')])
  const p = await sw.preview('c', 'codex', 'all')
  assert.ok(p.content.startsWith('(Older messages left out.)\n'))
  assert.ok(p.length <= CARRY_MAX_BYTES)
  // dropped up to and including the next message after the first: A, the tool line, and B go
  assert.ok(p.content.split('\n')[1]!.startsWith('User: C'))
  assert.equal(p.turnCount, 3)

  s.add('huge', [said('y'.repeat(200 * 1024))])
  const h = await sw.preview('huge', 'codex', 'all')
  assert.equal(h.content.length, CARRY_MAX_BYTES / 4)
  assert.equal(h.turnCount, 1)
  assert.equal(h.length, CARRY_MAX_BYTES / 4)
})

test('commit refusals, each with its code', async () => {
  const { s, sw } = stubHost()
  s.add('c', [user('hi')])
  const refused = async (id: string, body: object, status: number, code: string, message?: string) => {
    const e = await sw.commit(id, body).catch((x) => x)
    assert.ok(e instanceof SwitchRefused, code)
    assert.equal(e.status, status, code)
    assert.equal(e.code, code)
    if (message) assert.equal(e.message, message)
    return e
  }
  await refused('nope', { toward: 'codex' }, 404, 'chat_missing', 'That session no longer exists.')
  await refused('c', { toward: 'gemini' }, 400, 'unknown_engine', 'Switch to claude or codex.')
  await refused('c', {}, 400, 'unknown_engine')
  await refused('c', { toward: 'claude' }, 409, 'engine_unchanged', 'This conversation already runs on Claude.')
  for (const over of [{ state: 'working' }, { state: 'starting' }, { state: 'needs_you' }, { queued: 1 }]) {
    Object.assign(s.sessions.get('c')!, over)
    await refused('c', { toward: 'codex' }, 409, 'occupied', 'Claude is still at work here. Stop it first, then switch.')
    Object.assign(s.sessions.get('c')!, { state: 'idle', queued: 0 })
  }
  s.waitingAsk.add('c')
  await refused('c', { toward: 'codex' }, 409, 'occupied')
  s.waitingAsk.clear()
  s.foreign.add('c')
  await refused('c', { toward: 'codex' }, 409, 'tty_chat', 'This session runs in a terminal Hypernova doesn’t hold. End it there, then switch.')
  s.foreign.clear()
  s.codexUsable = false
  await refused('c', { toward: 'codex' }, 409, 'codex_missing', 'Codex isn’t installed on this computer, or it’s too old for Hypernova.')
  s.codexUsable = true
  const tooBig = await refused('c', { toward: 'codex', content: 'é'.repeat(50 * 1024) }, 413, 'window_overflow', 'That’s more than 96 KB. Shorten it, or pick Recent.')
  assert.deepEqual(tooBig.extra, { byteCap: 98304 })
  await refused('c', { toward: 'codex', askMode: 'danger-full-access' }, 400, 'ask_mode_wrong', 'Codex runs read-only or workspace-write.')
  s.add('x', [], {}, true)
  await refused('x', { toward: 'claude', askMode: 'yolo' }, 400, 'ask_mode_wrong', 'That isn’t a permission mode.')
  s.links.c = { to: 'elsewhere' }
  const sw2 = await refused('c', { toward: 'codex' }, 409, 'moved_on', 'This conversation already went on in another session.')
  assert.deepEqual(sw2.extra, { nowIn: 'elsewhere' })
  assert.equal(s.called('startConversation').length + s.called('startClaude').length, 0)
})

test('a switch to Codex: context, link, terminal moved when someone is looking', async () => {
  const { s, sw } = stubHost()
  s.add('c', [user('hi')], { title: 'My work' })
  s.terminals.set('c', 'term-old')
  s.views.set('c', { id: 'term-old', mac: 1, phone: 0 })
  const view = await sw.commit('c', { toward: 'codex', content: 'User: hi', llm: ' gpt-test ', depth: '', askMode: 'workspace-write' })
  const start = s.called('startConversation')[0]!.args[0]
  assert.deepEqual(start, {
    cwd: '/home/p/proj', title: 'My work', model: 'gpt-test', effort: null, mode: 'workspace-write',
    context: framedContext('User: hi', 'claude', '/home/p/proj', () => 'proj'),
  })
  assert.deepEqual(view, { id: 'codex-1', term: null })
  assert.deepEqual(s.called('addLink')[0]!.args, ['c', 'codex-1'])
  assert.deepEqual(s.called('openCodexTerminal')[0]!.args, ['codex-1'])
  assert.deepEqual(s.called('moveTerminal')[0]!.args, ['term-old', 'term-new', undefined])
  assert.equal(s.called('stopFollowing').length, 0, 'the source was Claude')

  // empty text: an empty context, read-only by default
  s.add('d', [])
  await sw.commit('d', { toward: 'codex' })
  assert.equal(s.called('startConversation')[1]!.args[0].context, '')
  assert.equal(s.called('startConversation')[1]!.args[0].mode, 'read-only')
})

test('a switch from Codex to Claude: the source ends, an unwatched terminal stops, a failed terminal leaves the note', async () => {
  const { s, sw } = stubHost()
  s.add('x', [said('hello')], { title: 'Codex work' }, true)
  s.terminals.set('x', 'term-x')
  s.views.set('x', { mac: 0, phone: 0 })
  const view = await sw.commit('x', { toward: 'claude', content: 'Codex: hello', askMode: 'plan' })
  assert.deepEqual(s.called('startClaude')[0]!.args[0], {
    cwd: '/home/p/proj', title: 'Codex work', model: null, permissionMode: 'plan',
    context: framedContext('Codex: hello', 'codex', '/home/p/proj', () => 'proj'),
  })
  assert.deepEqual(view, { id: 'claude-1', term: null })
  assert.deepEqual(s.called('stopTerminal')[0]!.args, ['term-x'])
  assert.deepEqual(s.called('stopFollowing')[0]!.args, ['x'])
  assert.deepEqual(s.called('updateSession').at(-1)!.args, ['x', { state: 'ended', activity: null }])

  s.add('y', [], {}, true)
  s.terminals.set('y', 'term-y')
  s.views.set('y', { mac: 0, phone: 2 })
  s.terminalWorks = false
  await sw.commit('y', { toward: 'claude' })
  assert.equal('context' in s.called('startClaude')[1]!.args[0], false)
  assert.equal(s.called('startClaude')[1]!.args[0].permissionMode, 'default')
  assert.deepEqual(s.called('moveTerminal')[0]!.args, ['term-y', null, 'This conversation went on with Claude in Hypernova.'])

  s.add('z', [])
  s.terminals.set('z', 'term-z')
  s.views.set('z', { mac: 1, phone: 1 })
  await sw.commit('z', { toward: 'codex' })
  assert.deepEqual(s.called('moveTerminal')[1]!.args, ['term-z', null, 'This conversation went on with Codex in Hypernova.'])
})

test('two commits at once make one switch', async () => {
  const { s, sw } = stubHost()
  s.add('c', [user('hi')])
  s.startDelay = 30
  const [a, b] = await Promise.allSettled([sw.commit('c', { toward: 'codex' }), sw.commit('c', { toward: 'codex' })])
  assert.equal(a.status, 'fulfilled')
  assert.equal(b.status, 'rejected')
  assert.equal((b as PromiseRejectedResult).reason.code, 'moved_on')
  assert.deepEqual((b as PromiseRejectedResult).reason.extra, { nowIn: 'codex-1' })
  assert.equal(s.called('startConversation').length, 1)
})

test('change 4: a commit with toward, content, llm, depth and askMode starts the other agent with them (both ways)', async () => {
  const { s, sw } = stubHost()
  s.add('c', [user('hi')])
  await sw.commit('c', { toward: 'codex', content: 'User: hi', llm: 'gpt-x', depth: 'high', askMode: 'workspace-write' })
  assert.deepEqual(s.called('startConversation')[0]!.args[0], {
    cwd: '/home/p/proj', title: 'Title c', model: 'gpt-x', effort: 'high', mode: 'workspace-write',
    context: framedContext('User: hi', 'claude', '/home/p/proj', () => 'proj'),
  })
  s.add('x', [said('hello')], {}, true)
  await sw.commit('x', { toward: 'claude', content: 'Codex: hello', llm: 'opus-y', depth: 'high', askMode: 'acceptEdits' })
  assert.deepEqual(s.called('startClaude')[0]!.args[0], {
    cwd: '/home/p/proj', title: 'Title x', model: 'opus-y', permissionMode: 'acceptEdits',
    context: framedContext('Codex: hello', 'codex', '/home/p/proj', () => 'proj'),
  })
})

test('change 4: a commit body in today\'s names is refused as unknown_engine', async () => {
  const { s, sw } = stubHost()
  s.add('c', [user('hi')])
  const old: any = { to: 'codex', text: 'User: hi', model: 'gpt-x', effort: 'high', permissionMode: 'workspace-write' }
  const e = await sw.commit('c', old).catch((x) => x)
  assert.ok(e instanceof SwitchRefused)
  assert.equal(e.status, 400)
  assert.equal(e.code, 'unknown_engine')
  assert.equal(e.message, 'Switch to claude or codex.')
  assert.equal(s.called('startConversation').length, 0)
})

test('change 4: the preview\'s exact keys, in order', async () => {
  const { s, sw } = stubHost()
  s.add('c', [user('hi'), said('hello')])
  for (const choice of ['recent', 'all', 'none'] as const) {
    const p = await sw.preview('c', 'codex', choice)
    assert.deepEqual(Object.keys(p), ['content', 'turnCount', 'length', 'byteCap'], choice)
  }
})

test('change 4: window_overflow carries byteCap, moved_on carries nowIn', async () => {
  const { s, sw } = stubHost()
  s.add('c', [user('hi')])
  const big = await sw.commit('c', { toward: 'codex', content: 'x'.repeat(CARRY_MAX_BYTES + 1) }).catch((x) => x)
  assert.equal(big.code, 'window_overflow')
  assert.deepEqual(big.extra, { byteCap: CARRY_MAX_BYTES })
  assert.deepEqual(Object.keys(big.extra), ['byteCap'])
  s.links.c = { to: 'later' }
  const moved = await sw.commit('c', { toward: 'codex' }).catch((x) => x)
  assert.equal(moved.code, 'moved_on')
  assert.deepEqual(moved.extra, { nowIn: 'later' })
})
