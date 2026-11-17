// Part 3: what the person typed.
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { makeReader, J } from './ports.ts'

const { r } = makeReader()
const P = (x: string) => `<pasted_content id="abcd">\n${x}\n</pasted_content id="abcd">`

test('command records: local and prompt kinds', () => {
  assert.equal(J(r.readUserContent('<command-name>/clear</command-name>\n<command-message>clear</command-message>\n<command-args></command-args>')),
    J({ kind: 'command', command: { name: '/clear', args: '', kind: 'local' } }))
  assert.equal(J(r.readUserContent('<command-message>review</command-message>\n<command-name> /review </command-name>\n<command-args> the PR </command-args>')),
    J({ kind: 'command', command: { name: '/review', args: 'the PR', kind: 'prompt' } }))
})

test('command records: args holding tags, which run to the last closing tag', () => {
  const t = '<command-name>/x</command-name><command-args><command-name>inner</command-name> and </command-args> more</command-args>  '
  assert.equal(J(r.readUserContent(t)), J({ kind: 'command', command: { name: '/x', args: '<command-name>inner</command-name> and </command-args> more', kind: 'local' } }))
  // args not last: up to their first closing tag
  const u = '<command-message>m</command-message><command-args>a <b></command-args><command-name>/y</command-name>'
  assert.equal(J(r.readUserContent(u)), J({ kind: 'command', command: { name: '/y', args: 'a <b>', kind: 'prompt' } }))
})

test('command records: not a record, look further back; hidden names; skill-format', () => {
  // the last block isn't a run of tags: the one before is read
  const c = [{ type: 'text', text: '<command-name>/early</command-name>' }, { type: 'text', text: '<command-name>/late</command-name> trailing words' }]
  assert.equal(J(r.readUserContent(c)), J({ kind: 'command', command: { name: '/early', args: '', kind: 'local' } }))
  // a record after another block, pictures before and after
  const d = [{ type: 'image' }, { type: 'text', text: 'context first' }, { type: 'text', text: '<command-message>s</command-message><command-name>/s</command-name><command-args>go</command-args>' }, { type: 'image' }]
  assert.equal(J(r.readUserContent(d)), J({ kind: 'command', command: { name: '/s', args: 'go', kind: 'prompt' } }))
  // a tag used twice isn't a record
  assert.equal(J(r.readUserContent('<command-name>/a</command-name><command-name>/b</command-name>')), J({ kind: 'prompt', text: '<command-name>/a</command-name><command-name>/b</command-name>' }))
  // no command-name with text: not a record
  assert.equal(J(r.readUserContent('<command-message>m</command-message><command-name>  </command-name>')), J({ kind: 'prompt', text: '<command-message>m</command-message><command-name>  </command-name>' }))
  // a name without a slash: hidden
  assert.equal(r.readUserContent('<command-name>internal</command-name>'), null)
  // skill-format exactly true
  assert.equal(J(r.readUserContent('<command-message>sk</command-message><command-name>/sk</command-name><skill-format>true</skill-format><command-args>line one\nline two\nline three</command-args>')),
    J({ kind: 'command', command: { name: '/sk', args: 'line one\nline two\nline three', kind: 'prompt' } }))
  assert.equal(r.readUserContent('<command-name>/sk</command-name><skill-format>yes</skill-format>')!.kind, 'prompt')
  // contents tag allowed
  assert.equal(J(r.readUserContent('<command-contents>body</command-contents><command-name>/c</command-name>')), J({ kind: 'command', command: { name: '/c', args: '', kind: 'prompt' } }))
  // an unclosed tag isn't a record
  assert.equal(r.readUserContent('<command-name>/open')!.kind, 'prompt')
})

test('built-in command output', () => {
  assert.equal(J(r.readUserContent('<local-command-stdout>\x1b[1mSet model to x\x1b[0m</local-command-stdout>')), J({ kind: 'output', text: 'Set model to x', tone: 'info' }))
  assert.equal(J(r.readUserContent('<local-command-stdout>Command failed: x</local-command-stdout>')), J({ kind: 'output', text: 'Command failed: x', tone: 'error' }))
  assert.equal(J(r.readUserContent('<local-command-stderr>bad</local-command-stderr><local-command-stdout>ok</local-command-stdout>')), J({ kind: 'output', text: 'ok\nbad', tone: 'error' }))
  assert.equal(r.readUserContent('<local-command-stdout>  </local-command-stdout>'), null)
  assert.equal(r.readUserContent('<local-command-stdout>no close'), null)
  assert.equal(r.readUserContent('<local-command-stderr></local-command-stdout>x<local-command-stdout>'), null) // wrong way round, stderr unclosed
  const long = r.readUserContent(`<local-command-stdout>${'x'.repeat(9000)}</local-command-stdout>`)!
  assert.equal((long as any).text.length, 8000)
  // the stdout runs to the last closing tag
  assert.equal((r.readUserContent('<local-command-stdout>a</local-command-stdout>b</local-command-stdout>') as any).text, 'a</local-command-stdout>b')
})

test('shell command and its output', () => {
  assert.equal(J(r.readUserContent('<bash-input> ls -la </bash-input>')), J({ kind: 'command', command: { name: '!', args: 'ls -la', kind: 'bash' } }))
  assert.equal(J(r.readUserContent(`<bash-input>echo ${P('a b')}</bash-input>`)), J({ kind: 'command', command: { name: '!', args: 'echo a b', kind: 'bash' } }))
  assert.equal(r.readUserContent('<bash-input>  </bash-input>'), null)
  assert.equal(J(r.readUserContent('<bash-stdout>a &amp; b</bash-stdout><bash-stderr></bash-stderr>')), J({ kind: 'output', text: 'a & b', tone: 'info' }))
  assert.equal(J(r.readUserContent('<bash-stdout><persisted-output>big &amp; saved</persisted-output></bash-stdout><bash-stderr>\x1b[31mCommand failed\x1b[0m</bash-stderr>')), J({ kind: 'output', text: 'big &amp; saved\nCommand failed', tone: 'error' }))
  assert.equal(J(r.readUserContent('<bash-stdout>out</bash-stdout><bash-stderr>warn</bash-stderr><bash-exit-code> -2 </bash-exit-code>')), J({ kind: 'output', text: 'out\nwarn\nexit -2', tone: 'error' }))
  assert.equal(J(r.readUserContent('<bash-stderr>note</bash-stderr><bash-exit-code>0</bash-exit-code>')), J({ kind: 'output', text: 'note', tone: 'info' }))
  assert.equal(J(r.readUserContent('<bash-stdout></bash-stdout><bash-exit-code>1</bash-exit-code>')), J({ kind: 'output', text: 'exit 1', tone: 'error' }))
  assert.equal(r.readUserContent('<bash-stdout></bash-stdout><bash-stderr></bash-stderr>'), null)
  assert.equal((r.readUserContent(`<bash-stdout>${'y'.repeat(5000)}</bash-stdout>`) as any).text.length, 4000)
})

test('hidden and prompts', () => {
  for (const h of ['', '   ', '<system-reminder>x</system-reminder>', '<local-command-caveat>c', '<task-notification>t', 'Caveat: x', '[Request interrupted by user]']) assert.equal(r.readUserContent(h), null)
  assert.equal(r.readUserContent([{ type: 'text', text: '  ' }]), null)
  assert.equal(J(r.readUserContent(['  hello  '])), J({ kind: 'prompt', text: 'hello' }))
  assert.equal(J(r.readUserContent([{ type: 'text', text: 'look' }, { type: 'image' }])), J({ kind: 'prompt', text: 'look\n[image]' }))
  assert.equal(J(r.readUserContent(`fix ${P('a\nb')} please`)), J({ kind: 'prompt', text: 'fix\na\nb\nplease' }))
  assert.equal(r.readUserContent(`${P('   ')}`), null)
  assert.equal(r.readUserContent(null), null)
  assert.equal(r.readUserContent(5), null)
  assert.equal(r.readUserContent({ text: 'x' }), null)
})

test('commandAsTyped and commandInPrompt', () => {
  assert.equal(r.commandAsTyped({ name: '!', args: 'ls', kind: 'bash' }), '!ls')
  assert.equal(r.commandAsTyped({ name: '/clear', args: '', kind: 'local' }), '/clear')
  assert.equal(r.commandAsTyped({ name: '/review', args: 'pr 5', kind: 'prompt' }), '/review pr 5')
  assert.equal(r.commandAsTyped(null as any), '')
  const builtin = (n: string) => n === 'clear'
  assert.equal(J(r.commandInPrompt('  ! git status ', builtin)), J({ name: '!', args: 'git status', kind: 'bash' }))
  assert.equal(r.commandInPrompt('!   ', builtin), null)
  assert.equal(J(r.commandInPrompt('/clear', builtin)), J({ name: '/clear', args: '', kind: 'local' }))
  assert.equal(J(r.commandInPrompt('/review  the\nPR ', builtin)), J({ name: '/review', args: 'the\nPR', kind: 'prompt' }))
  assert.equal(r.commandInPrompt('/usr/bin/x', builtin), null)
  assert.equal(r.commandInPrompt('/ x', builtin), null)
  assert.equal(r.commandInPrompt('hello', builtin), null)
  assert.equal(r.commandInPrompt(null as any, builtin), null)
  assert.equal(r.commandInPrompt('/x', null as any)!.kind, 'prompt')
  assert.equal(r.commandInPrompt('/x', () => { throw new Error('no') })!.kind, 'prompt')
})

test('promptEvent: each carry-on kind, files', () => {
  const words: Record<string, string> = {
    limit: 'Continued by itself after the limit',
    manual: 'Continued after the limit',
    login: 'Continued by itself after signing in again',
    login_manual: 'Continued after signing in again',
  }
  for (const [k, w] of Object.entries(words)) assert.equal(J(r.promptEvent('p1', 5, `CARRY ON (${k})`)), J({ id: 'p1', kind: 'notice', ts: 5, text: w, tone: 'info' }))
  assert.equal(J(r.promptEvent('p2', 5, 'hi there')), J({ id: 'p2', kind: 'user', ts: 5, text: 'hi there' }))
  assert.equal(J(r.promptEvent('p3', 5, 'see this\n[file: /up/shot.png]')), J({ id: 'p3', kind: 'user', ts: 5, text: 'see this', files: [{ path: '/up/shot.png', name: 'shot.png', mime: null, size: 1 }] }))
  assert.equal(J(r.promptEvent('p4', 5, `x${P('y')}z`)), J({ id: 'p4', kind: 'user', ts: 5, text: 'x\ny\nz' }))
})

test('titleOfPrompt', () => {
  assert.equal(r.titleOfPrompt('fix the bug'), 'fix the bug')
  assert.equal(r.titleOfPrompt('[file: /up/shot.png]'), 'shot.png')
  assert.equal(r.titleOfPrompt('my key is sk-abcdefghijklmnopqrstuvwxyz'), 'my key is •••')
  assert.equal(r.titleOfPrompt(`a${P('b')}`), 'a\nb')
  assert.equal(r.titleOfPrompt('   '), '   ')
})

test('compareKey', () => {
  assert.equal(r.compareKey(' ! git  status\n'), 'gitstatus')
  assert.equal(r.compareKey('!!x'), '!x')
  assert.equal(r.compareKey('a b'), 'ab')
})

test('modelNamedIn: every row', () => {
  assert.equal(r.modelNamedIn('Set model to Haiku 9 (claude-haiku-9)'), 'claude-haiku-9')
  assert.equal(r.modelNamedIn('Set model to Default (recommended)'), 'Default')
  assert.equal(r.modelNamedIn('Set model to `Sonnet 7` and saved as your default for new sessions'), 'Sonnet 7')
  assert.equal(r.modelNamedIn('Set model to `Sonnet 7 (claude-sonnet-7)` and saved as your default'), 'claude-sonnet-7')
  assert.equal(r.modelNamedIn('Set model to **Sonnet 7** for now'), 'Sonnet 7')
  assert.equal(r.modelNamedIn('Set model to Sonnet 7 and saved as your default for new sessions'), 'Sonnet 7')
  assert.equal(r.modelNamedIn('Set model to m (p-q) then (r/s) (t u-v)'), 'r/s')
  assert.equal(r.modelNamedIn('Set model to ``'), null)
})

test('modelNamedIn: other cases', () => {
  assert.equal(r.modelNamedIn('  \nother line\nSet model to Opus 6 AND SAVED AS YOUR DEFAULT \n'), 'Opus 6')
  assert.equal(r.modelNamedIn('Nothing set'), null)
  assert.equal(r.modelNamedIn('Set model to `open quote'), '`open quote')
  assert.equal(r.modelNamedIn('Set model to **bold'), '**bold')
  assert.equal(r.modelNamedIn('Set model to `x` (a-b)'), 'x') // after the closing mark ignored
  assert.equal(r.modelNamedIn('Set model to `Name (has space-x)`'), 'Name (has space-x)')
  assert.equal(r.modelNamedIn('Set model to ' + 'm'.repeat(81)), null)
  assert.equal(r.modelNamedIn('Set model to ' + 'm'.repeat(80)), 'm'.repeat(80))
  assert.equal(r.modelNamedIn('Set model to (only)'), null)
  assert.equal(r.modelNamedIn('Set model to ' + '`' + 'q'.repeat(81) + '`'), null)
  assert.equal(r.modelNamedIn(null as any), null)
})
