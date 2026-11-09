import { test } from 'node:test'
import assert from 'node:assert/strict'
import { CONTINUE_LIMIT, CONTINUE_LOGIN, newReader } from './fakes.ts'

const { r } = newReader()
const P = (id: string, body: string) => `<pasted_content id="${id}">\n${body}\n</pasted_content id="${id}">`

test('unwrapPasted: alone, inline, own lines, several', () => {
  assert.equal(r.unwrapPasted('plain text'), 'plain text')
  assert.equal(r.unwrapPasted(P('d6ee', 'hello\nworld')), 'hello\nworld')
  assert.equal(r.unwrapPasted(`Look at this ${P('abcd', 'XYZ')} please`), 'Look at this XYZ please')
  assert.equal(r.unwrapPasted(`see:${P('abcd', 'XYZ')}`), 'see:\nXYZ')
  assert.equal(r.unwrapPasted(`(${P('abcd', 'X')}), ok`), '(X), ok')
  assert.equal(r.unwrapPasted(`say "${P('abcd', 'X')}"`), 'say "X"')
  assert.equal(r.unwrapPasted(`${P('abcd', 'X')}abc`), 'X\nabc')
  assert.equal(r.unwrapPasted(`${P('abcd', 'X')}  two spaces`), 'X\ntwo spaces')
  assert.equal(r.unwrapPasted(`Fix this:\n${P('aaaa', 'line1\nline2')}\nthanks`), 'Fix this:\nline1\nline2\nthanks')
  assert.equal(r.unwrapPasted(`Fix this:   \n\n\n${P('aaaa', 'one')}\n\n\nthanks`), 'Fix this:   \none\nthanks')
  assert.equal(r.unwrapPasted(`${P('aaaa', 'A')}${P('bbbb', 'B')}`), 'A\nB')
  assert.equal(r.unwrapPasted(`a ${P('aaaa', 'A')} b ${P('bbbb', 'B')} c`), 'a A b B c')
  assert.equal(r.unwrapPasted(`a ${P('aaaa', 'A\nA2')} b`), 'a\nA\nA2\nb')
})

test('unwrapPasted: empty and malformed', () => {
  assert.equal(r.unwrapPasted('x <pasted_content id="abcd">\n</pasted_content id="abcd"> y'), 'x  y')
  const noClose = 'a <pasted_content id="abcd">\nX'
  assert.equal(r.unwrapPasted(noClose), noClose)
  const differ = '<pasted_content id="abcd">\nX\n</pasted_content id="abce">'
  assert.equal(r.unwrapPasted(differ), differ)
  const upper = '<pasted_content id="ABCD">\nX\n</pasted_content id="ABCD">'
  assert.equal(r.unwrapPasted(upper), upper)
  const short = '<pasted_content id="abc">\nX\n</pasted_content id="abc">'
  assert.equal(r.unwrapPasted(short), short)
  const escaped = '&lt;pasted_content id="abcd"&gt;\nX\n&lt;/pasted_content id="abcd"&gt;'
  assert.equal(r.unwrapPasted(escaped), escaped)
  const noBreak = '<pasted_content id="abcd">X</pasted_content id="abcd">'
  assert.equal(r.unwrapPasted(noBreak), noBreak)
  // a good paste followed by a bad one: the rest stays as typed
  assert.equal(r.unwrapPasted(`${P('aaaa', 'A')} then <pasted_content id="bbbb">\nB`), 'A then <pasted_content id="bbbb">\nB')
})

test('readUserContent: command records', () => {
  const rec = '<command-message>foo is running…</command-message>\n<command-name>/foo</command-name>\n<command-args>bar baz</command-args>'
  assert.deepEqual(r.readUserContent(rec), { kind: 'command', command: { name: '/foo', args: 'bar baz', kind: 'prompt' } })
  const local = '<command-name>/model</command-name>\n            <command-message>model</command-message>\n            <command-args></command-args>'
  assert.deepEqual(r.readUserContent([{ type: 'text', text: local }]), { kind: 'command', command: { name: '/model', args: '', kind: 'local' } })
  assert.deepEqual(r.readUserContent('<command-args> x </command-args> </command-args>  <command-name>/a</command-name>'), { kind: 'prompt', text: '<command-args> x </command-args> </command-args>  <command-name>/a</command-name>' })
  assert.deepEqual(r.readUserContent('<command-name>/a</command-name><command-args>1 </command-args> 2</command-args>  '), { kind: 'command', command: { name: '/a', args: '1 </command-args> 2', kind: 'local' } })
  assert.deepEqual(r.readUserContent('<command-name>/a</command-name><skill-format>true</skill-format>'), { kind: 'command', command: { name: '/a', args: '', kind: 'local' } })
  // a record whose name has no slash: hidden
  assert.equal(r.readUserContent('<command-message>x</command-message><command-name>skill-x</command-name>'), null)
  // partial records are prompts
  assert.deepEqual(r.readUserContent('<command-name>/foo</command-name> and more'), { kind: 'prompt', text: '<command-name>/foo</command-name> and more' })
  assert.deepEqual(r.readUserContent('<command-name>/a</command-name><skill-format>yes</skill-format>'), { kind: 'prompt', text: '<command-name>/a</command-name><skill-format>yes</skill-format>' })
  assert.deepEqual(r.readUserContent('<command-name>/a</command-name><command-name>/b</command-name>'), { kind: 'prompt', text: '<command-name>/a</command-name><command-name>/b</command-name>' })
  assert.deepEqual(r.readUserContent('<command-name>/a</command-name><other>x</other>'), { kind: 'prompt', text: '<command-name>/a</command-name><other>x</other>' })
  assert.deepEqual(r.readUserContent('<command-message>m</command-message>'), { kind: 'prompt', text: '<command-message>m</command-message>' })
  // an earlier block holds the record
  assert.deepEqual(r.readUserContent([{ type: 'text', text: '<command-name>/x</command-name>' }, { type: 'text', text: 'extra' }]), { kind: 'command', command: { name: '/x', args: '', kind: 'local' } })
})

test('readUserContent: local command output', () => {
  assert.deepEqual(r.readUserContent('<local-command-stdout>\x1b[1mCompacted.\x1b[22m ctrl+o for more</local-command-stdout>'), { kind: 'output', text: 'Compacted. ctrl+o for more', tone: 'info' })
  assert.deepEqual(r.readUserContent('<local-command-stdout>a</local-command-stdout><local-command-stderr>b</local-command-stderr>'), { kind: 'output', text: 'a\nb', tone: 'error' })
  assert.deepEqual(r.readUserContent('<local-command-stdout>Command failed: x</local-command-stdout>'), { kind: 'output', text: 'Command failed: x', tone: 'error' })
  assert.equal(r.readUserContent('<local-command-stdout>  </local-command-stdout>'), null)
  assert.equal(r.readUserContent('<local-command-stdout>never closed'), null)
  assert.deepEqual(r.readUserContent('<local-command-stdout>x</local-command-stdout>\x1b]8;;http://x\x07link\x1b]8;;\x07'), { kind: 'output', text: 'x', tone: 'info' })
  const long = r.readUserContent(`<local-command-stdout>${'z'.repeat(9000)}</local-command-stdout>`) as any
  assert.equal(long.text, '…\n' + 'z'.repeat(8000))
})

test('readUserContent: ! input and output', () => {
  assert.deepEqual(r.readUserContent('<bash-input>ls -la</bash-input>'), { kind: 'command', command: { name: '!', args: 'ls -la', kind: 'bash' } })
  assert.deepEqual(r.readUserContent(`<bash-input>${'<pasted_content id="abcd">\ncat x\n</pasted_content id="abcd">'}</bash-input>`), { kind: 'command', command: { name: '!', args: 'cat x', kind: 'bash' } })
  assert.equal(r.readUserContent('<bash-input>  </bash-input>'), null)
  assert.deepEqual(r.readUserContent('<bash-stdout>a &amp;amp; b &lt;c&gt; &quot;d&quot; &#39;e&#39;</bash-stdout><bash-stderr></bash-stderr>'), { kind: 'output', text: 'a &amp; b <c> "d" \'e\'', tone: 'info' })
  assert.deepEqual(r.readUserContent('<bash-stdout>out</bash-stdout><bash-stderr>err</bash-stderr><bash-exit-code> -2 </bash-exit-code>'), { kind: 'output', text: 'out\nerr\nexit -2', tone: 'error' })
  assert.deepEqual(r.readUserContent('<bash-stdout></bash-stdout><bash-stderr>warn</bash-stderr>'), { kind: 'output', text: 'warn', tone: 'info' })
  assert.deepEqual(r.readUserContent('<bash-stdout></bash-stdout><bash-stderr>Command failed x</bash-stderr>'), { kind: 'output', text: 'Command failed x', tone: 'error' })
  assert.deepEqual(r.readUserContent('<bash-stdout><persisted-output>Output too large &amp; saved</persisted-output></bash-stdout><bash-stderr></bash-stderr>'), { kind: 'output', text: 'Output too large &amp; saved', tone: 'info' })
  assert.equal(r.readUserContent('<bash-stdout></bash-stdout><bash-stderr></bash-stderr>'), null)
  assert.deepEqual(r.readUserContent('<bash-stdout>\x1b[31mred\x1b[0m</bash-stdout><bash-exit-code>0</bash-exit-code>'), { kind: 'output', text: 'red', tone: 'info' })
})

test('readUserContent: prompts, hidden prefixes and images', () => {
  for (const p of ['<system-reminder>x', '<local-command-caveat>x', '<task-notification>x', 'Caveat: x', '[Request interrupted by user]']) {
    assert.equal(r.readUserContent(`  ${p}`), null)
  }
  assert.equal(r.readUserContent(''), null)
  assert.equal(r.readUserContent(42), null)
  assert.deepEqual(r.readUserContent([{ type: 'image', source: {} }, { type: 'text', text: 'what is this' }]), { kind: 'prompt', text: '[image]\nwhat is this' })
  assert.deepEqual(r.readUserContent(['a', { type: 'text', text: '' }, { type: 'other' }, 'b']), { kind: 'prompt', text: 'a\nb' })
  assert.deepEqual(r.readUserContent(`  ${P('abcd', 'pasted')}  `), { kind: 'prompt', text: 'pasted' })
})

test('commands as typed and in prompts', () => {
  assert.equal(r.commandAsTyped({ name: '!', args: 'ls', kind: 'bash' }), '!ls')
  assert.equal(r.commandAsTyped({ name: '/model', args: '', kind: 'local' }), '/model')
  assert.equal(r.commandAsTyped({ name: '/review', args: 'pr 3', kind: 'prompt' }), '/review pr 3')
  const builtin = (w: string) => w === 'model'
  assert.deepEqual(r.commandInPrompt('  ! ls -la ', builtin), { name: '!', args: 'ls -la', kind: 'bash' })
  assert.equal(r.commandInPrompt('!  ', builtin), null)
  assert.deepEqual(r.commandInPrompt('/model', builtin), { name: '/model', args: '', kind: 'local' })
  assert.deepEqual(r.commandInPrompt('/review  some\nlines ', builtin), { name: '/review', args: 'some\nlines', kind: 'prompt' })
  assert.equal(r.commandInPrompt('/Users/x', builtin), null)
  assert.equal(r.commandInPrompt('/', builtin), null)
  assert.equal(r.commandInPrompt('hello', builtin), null)
})

test('promptEvent and titleOfPrompt', () => {
  assert.deepEqual(r.promptEvent('i', 1, CONTINUE_LIMIT), { id: 'i', kind: 'notice', ts: 1, text: 'Continued by itself after the limit', tone: 'info' })
  assert.deepEqual(r.promptEvent('i', 1, CONTINUE_LOGIN), { id: 'i', kind: 'notice', ts: 1, text: 'Continued by itself after signing in again', tone: 'info' })
  assert.equal(JSON.stringify(r.promptEvent('i', 1, '@"/attach/a.png"\nlook')), JSON.stringify({ id: 'i', kind: 'user', ts: 1, text: 'look', files: [{ path: '/attach/a.png', name: 'a.png', mime: null, size: 0 }] }))
  assert.deepEqual(r.promptEvent('i', 1, P('abcd', 'pasted')), { id: 'i', kind: 'user', ts: 1, text: 'pasted' })
  assert.equal(r.titleOfPrompt('use token=abc12345 now'), 'use token=••• now')
  assert.equal(r.titleOfPrompt('@"/attach/a.png"'), 'a.png')
  assert.equal(r.titleOfPrompt(P('abcd', 'p')), 'p')
})

test('modelNamedIn and compareKey', () => {
  assert.equal(r.modelNamedIn('Set model to Opus 4.1 (claude-opus-4-1)'), 'claude-opus-4-1')
  assert.equal(r.modelNamedIn('Kept.\nSet model to \x1b[1mx\x1b[0m (a-b) and (c/d) (e f-g)\nmore'), 'c/d')
  assert.equal(r.modelNamedIn('Set model to Default (recommended)'), 'Default')
  assert.equal(r.modelNamedIn('Set model to sonnet'), 'sonnet')
  assert.equal(r.modelNamedIn('Set model to (x y)'), null)
  assert.equal(r.modelNamedIn(`Set model to ${'m'.repeat(81)}`), null)
  assert.equal(r.modelNamedIn('Model set to x'), null)
  assert.equal(r.compareKey(' ! a b\n c '), 'abc')
  assert.equal(r.compareKey('!!a'), '!a')
})
