import assert from 'node:assert/strict'
import { describe, test, type TestContext } from 'node:test'
import type { AccountInfo, Query, SlashCommand } from '@anthropic-ai/claude-agent-sdk'
import { openCommandList, serverPrefix, type Command, type CommandListHost } from '../../src/commands/list.ts'
import { SdkMissingError } from '../../src/sdk.ts'
import { emptyInit, fakeSdk, untilAborted, type Script } from './fake-sdk.ts'
import { settle, track } from './helpers.ts'

/** A broken rule must fail the test, not hang the suite. */
const LIMIT = { timeout: 5_000 }

const PROGRAM = '/made-up/never-run/cc-standin'
const FOLDER = '/made-up/projects/lexer'
const OTHER = '/made-up/projects/parser'
const FIVE_MINUTES = 5 * 60_000

type HostOptions = Partial<CommandListHost> & { script?: Script }

/** A stand-in host with a stand-in SDK; records everything it is asked. */
function fakeHost(options: HostOptions = {}) {
  const fake = fakeSdk(options.script)
  const record = {
    loadSdk: 0,
    guardArgs: [] as string[],
    serversSettled: [] as Array<{ q: Query; ms: number }>,
    notePlan: [] as unknown[],
    log: [] as unknown[][],
    clock: 1_000_000,
  }
  const flags = { '--made-up-hooks-off': null, '--made-up-mcp-config': '{"mcpServers":{}}' }
  const env = { PATH: '/made-up/bin', HN_TEST: '1' }
  const host: CommandListHost = {
    findClaude: () => PROGRAM,
    machine: 'server',
    loadSdk: () => {
      record.loadSdk++
      return fake.load()
    },
    guardArgs: async (folder) => {
      record.guardArgs.push(folder)
      return flags
    },
    processEnv: () => env,
    serversSettled: async (q, ms) => {
      record.serversSettled.push({ q, ms })
      return []
    },
    notePlan: (plan) => record.notePlan.push(plan),
    log: (...parts) => record.log.push(parts),
    now: () => record.clock,
    ...options,
  }
  return { host, fake, record, flags, env, list: openCommandList(host) }
}

const cmd = (name: string, more: Partial<SlashCommand> = {}): SlashCommand => ({
  name,
  description: `What ${name} does`,
  argumentHint: '',
  ...more,
})

const names = (list: Command[]) => list.map((c) => c.handle)

async function rejection(promise: Promise<unknown>): Promise<Error & { status?: number; code?: string }> {
  return promise.then(
    () => assert.fail('expected a rejection'),
    (e: unknown) => e as Error & { status?: number; code?: string },
  )
}

async function waitFor(condition: () => boolean, what: string): Promise<void> {
  for (let i = 0; i < 200; i++) {
    if (condition()) return
    await settle()
  }
  assert.fail(`never happened: ${what}`)
}

describe('rules 1 and 2: refusals before anything starts', () => {
  test('no Claude Code: the message, status 409, nothing loaded or started', LIMIT, async () => {
    for (const machine of ['server', 'Mac']) {
      const { list, record, fake } = fakeHost({ findClaude: () => null, machine })
      const error = await rejection(list.refreshCommands(FOLDER))
      assert.ok(error instanceof Error)
      assert.equal(error.message, `Claude Code isn’t installed on this ${machine}.`)
      assert.equal(error.status, 409)
      assert.equal('code' in error, false)
      assert.equal(record.loadSdk, 0)
      assert.deepEqual(record.guardArgs, [])
      assert.equal(fake.started.length, 0)
      assert.deepEqual(record.log, [])
    }
  })

  test('a missing SDK’s error is passed through untouched, and nothing is started', LIMIT, async () => {
    const missing = new SdkMissingError()
    const { list, record, fake } = fakeHost({ loadSdk: () => Promise.reject(missing) })
    const error = await rejection(list.refreshCommands(FOLDER))
    assert.equal(error, missing)
    assert.equal(error.status, 409)
    assert.equal(error.code, 'agent_kit_absent')
    assert.equal(fake.started.length, 0)
    assert.deepEqual(record.log, [])
    // Also through listCommands, with nothing cached.
    assert.equal(await rejection(list.listCommands(FOLDER)), missing)
    assert.equal(fake.started.length, 0)
  })

  test('a guardArgs rejection is passed through untouched, and nothing is started', LIMIT, async () => {
    const failure = new Error('could not read the project settings')
    const { list, fake, record } = fakeHost({
      guardArgs: () => Promise.reject(failure),
    })
    assert.equal(await rejection(list.refreshCommands(FOLDER)), failure)
    assert.equal(fake.started.length, 0)
    assert.deepEqual(record.log, [])
  })
})

describe('rule 3: the quiet process', () => {
  test('exactly these options, the SDK the host gave, never a prompt, and the process ended', LIMIT, async () => {
    const { list, fake, flags, env, record } = fakeHost({ script: { init: emptyInit([cmd('review')]) } })
    await list.refreshCommands(FOLDER)
    assert.equal(record.loadSdk, 1)
    assert.deepEqual(record.guardArgs, [FOLDER])
    assert.equal(fake.started.length, 1)
    const run = fake.started[0]!
    const { abortController, ...options } = run.params.options!
    assert.ok(abortController instanceof AbortController)
    assert.deepEqual(options, {
      cwd: FOLDER,
      settingSources: ['user', 'project', 'local'],
      extraArgs: flags,
      persistSession: false,
      env,
      pathToClaudeCodeExecutable: PROGRAM,
    })
    assert.equal(options.extraArgs, flags, 'the flags untouched')
    assert.notEqual(typeof run.params.prompt, 'string')
    await settle()
    assert.deepEqual(run.yielded, [])
    assert.equal(run.signal.aborted, true, 'ended after a success')
    assert.equal(run.promptEnded, true)
  })

  test('the process is ended after a failure', LIMIT, async () => {
    const { list, fake } = fakeHost({ script: { init: () => Promise.reject(new Error('exited with code 1')) } })
    await rejection(list.refreshCommands(FOLDER))
    await settle()
    assert.equal(fake.started[0]!.signal.aborted, true)
    assert.equal(fake.started[0]!.promptEnded, true)
  })

  test('the time limit is 20 seconds', LIMIT, async (t: TestContext) => {
    t.mock.timers.enable({ apis: ['setTimeout'] })
    const { list, fake, record } = fakeHost({ script: { init: (signal) => untilAborted(signal) } })
    const asking = list.refreshCommands(FOLDER)
    const state = track(asking)
    await waitFor(() => fake.started.length === 1, 'the process started')
    t.mock.timers.tick(19_999)
    await settle()
    assert.equal(fake.started[0]!.signal.aborted, false, 'not yet')
    assert.equal(state.settled, false)
    t.mock.timers.tick(1)
    assert.equal(fake.started[0]!.signal.aborted, true, 'aborted at 20 s')
    const error = await rejection(asking)
    assert.equal(error.status, 502)
    assert.equal(record.log.length, 1)
  })
})

describe('rules 4 to 8: the list', () => {
  test('starts as init.commands in their order; MCP prompts appended only when servers were listed, only new names', LIMIT, async () => {
    const { list, record, fake } = fakeHost({
      serversSettled: async (q, ms) => {
        record.serversSettled.push({ q, ms })
        return [{ name: 'tracker', status: 'connected' }]
      },
      script: {
        init: emptyInit([cmd('zeta'), cmd('alpha'), cmd('mid')]),
        supportedCommands: async () => [
          cmd('alpha', { description: 'a second alpha' }),
          cmd('mcp__tracker__open-issue'),
          cmd('tracker:triage'),
          cmd('tracker:triage', { description: 'twice in one answer' }),
          cmd('zeta'),
        ],
      },
    })
    const result = await list.refreshCommands(FOLDER)
    assert.deepEqual(names(result), ['zeta', 'alpha', 'mid', 'mcp__tracker__open-issue', 'tracker:triage'])
    assert.equal(result[1]!.about, 'What alpha does', 'the first one is kept')
    assert.equal(result[4]!.about, 'What tracker:triage does')
    assert.equal(record.serversSettled.length, 1)
    assert.equal(record.serversSettled[0]!.ms, 3000)
    assert.equal(record.serversSettled[0]!.q, fake.started[0]!.q)
  })

  test('no servers listed: supportedCommands is not asked', LIMIT, async () => {
    const { list, fake } = fakeHost({
      script: { init: emptyInit([cmd('one')]), supportedCommands: async () => [cmd('extra')] },
    })
    assert.deepEqual(names(await list.refreshCommands(FOLDER)), ['one'])
    assert.equal(fake.started[0]!.calls.includes('supportedCommands'), false)
  })

  test('a failure while asking for MCP prompts leaves the list as it was, and the ask goes on', LIMIT, async () => {
    const failures: Array<Partial<CommandListHost> & { script?: Script }> = [
      { serversSettled: () => Promise.reject(new Error('servers broke')) },
      {
        serversSettled: async () => [{ name: 'x' }],
        script: { init: emptyInit([cmd('one')]), supportedCommands: () => Promise.reject(new Error('no answer')) },
      },
      { serversSettled: async () => 'not a list' as unknown as unknown[] },
    ]
    for (const failure of failures) {
      const { list, record } = fakeHost({ script: { init: emptyInit([cmd('one')]) }, ...failure })
      assert.deepEqual(names(await list.refreshCommands(FOLDER)), ['one'])
      assert.deepEqual(record.log, [])
    }
  })

  test('each field of Command', LIMIT, async () => {
    const { list } = fakeHost({
      script: {
        init: emptyInit([
          { name: 'review', description: '  Review a pull request \n', argumentHint: ' <pr number> ', aliases: ['rv', 'pr'] },
          { name: 'plain' } as SlashCommand,
          { name: 'model', description: 'Set the model', argumentHint: '[model]', builtin: true },
          { name: 'mcp', description: 'Manage MCP servers', argumentHint: '', builtin: true, aliases: [] },
          { name: 'skills', description: 'A skill of a plugin', argumentHint: '' },
        ]),
      },
    })
    const result = await list.refreshCommands(FOLDER)
    assert.deepEqual(result, [
      { handle: 'review', about: 'Review a pull request', argHint: '<pr number>', otherNames: ['rv', 'pr'], stock: false, inTty: false },
      { handle: 'plain', about: '', argHint: '', otherNames: [], stock: false, inTty: false },
      { handle: 'model', about: 'Set the model', argHint: '[model]', otherNames: [], stock: true, inTty: false },
      { handle: 'mcp', about: 'Manage MCP servers', argHint: '', otherNames: [], stock: true, inTty: true },
      { handle: 'skills', about: 'A skill of a plugin', argHint: '', otherNames: [], stock: false, inTty: false },
    ])
  })

  test('a command that is no MCP skill has exactly the keys handle, about, argHint, otherNames, stock, inTty, in that order (no connector key)', LIMIT, async () => {
    const { list } = fakeHost({
      script: {
        init: emptyInit([
          { name: 'review', description: 'Review', argumentHint: '<pr>', aliases: ['rv'], builtin: false },
          { name: 'plain' } as SlashCommand,
          { name: 'mcp', description: 'Manage MCP servers', argumentHint: '', builtin: true },
        ]),
      },
    })
    const result = await list.refreshCommands(FOLDER)
    assert.equal(result.length, 3)
    for (const command of result) {
      assert.deepEqual(Object.keys(command), ['handle', 'about', 'argHint', 'otherNames', 'stock', 'inTty'])
      assert.equal('connector' in command, false)
      assert.equal('connectorPrompt' in command, false)
    }
  })

  test('inTty only for built-in commands in the terminal set', LIMIT, async () => {
    const terminalNames = ['config', 'resume', 'theme', 'usage', 'workflows']
    const { list } = fakeHost({
      script: {
        init: emptyInit([
          ...terminalNames.map((name) => cmd(name, { builtin: true })),
          ...terminalNames.map((name) => cmd(`${name}-x`, { builtin: true })),
          cmd('help', { builtin: false }),
        ]),
      },
    })
    const result = await list.refreshCommands(FOLDER)
    for (const command of result) {
      assert.equal(command.inTty, terminalNames.includes(command.handle), command.handle)
    }
  })

  test('every leave-out rule; the hidden set only for built-in commands', LIMIT, async () => {
    const hidden = ['color', 'exit', 'focus', 'heapdump', 'ide', 'quit', 'statusline', 'terminal-setup', 'vim', 'workflow-launch-exec']
    const { list } = fakeHost({
      script: {
        init: emptyInit([
          cmd('__internal'),
          cmd('__x', { builtin: true }),
          cmd('_single-underscore'),
          ...hidden.map((name) => cmd(name, { builtin: true })),
          ...hidden.map((name) => cmd(name)), // a plugin's or the person's own: kept
          cmd('gone', { description: '(removed) use /other' }),
          cmd('gone2', { description: '  (REMOVED)' }),
          cmd('old', { description: '(deprecated) still works' }),
          cmd('old2', { description: '(Deprecated)' }),
          cmd('moved', { description: 'renamed to /newer' }),
          cmd('moved2', { description: '  Renamed To /newer' }),
          cmd('moved3', { description: 'RENAMED\tTO newer' }),
          cmd('kept1', { description: 'renamed tomorrow' }),
          cmd('kept2', { description: 'Shows what was (removed) lately' }),
          cmd('kept3', { description: 'unrenamed to x' }),
          cmd('kept4', { description: '(removedx) hm' }),
        ]),
      },
    })
    const result = await list.refreshCommands(FOLDER)
    assert.deepEqual(names(result), ['_single-underscore', ...hidden, 'kept1', 'kept2', 'kept3', 'kept4'])
    assert.ok(result.slice(1, 1 + hidden.length).every((c) => !c.stock))
  })
})

describe('rule 5: listeners', () => {
  test('hear the init answer in order, before the list is built; one that throws stops nothing', LIMIT, async () => {
    const init = emptyInit([cmd('one'), cmd('two')])
    const heard: string[] = []
    let listAtFirstListener: unknown = 'unset'
    const { list, record } = fakeHost({ script: { init } })
    list.onClaudeInit((answer) => {
      assert.equal(answer, init)
      heard.push('first')
      listAtFirstListener = record.serversSettled.length
    })
    list.onClaudeInit(() => {
      heard.push('second')
      throw new Error('a listener that breaks')
    })
    list.onClaudeInit(async () => {
      heard.push('third')
      throw new Error('a listener that rejects')
    })
    list.onClaudeInit((answer) => {
      assert.equal(answer, init)
      heard.push('fourth')
    })
    assert.deepEqual(names(await list.refreshCommands(FOLDER)), ['one', 'two'])
    assert.deepEqual(heard, ['first', 'second', 'third', 'fourth'])
    assert.equal(listAtFirstListener, 0, 'heard before the MCP step')
    assert.deepEqual(record.log, [])
    await settle()
  })

  test('each list has its own listeners', LIMIT, async () => {
    const a = fakeHost()
    const b = fakeHost()
    let heardA = 0
    a.list.onClaudeInit(() => heardA++)
    await b.list.refreshCommands(FOLDER)
    assert.equal(heardA, 0)
    await a.list.refreshCommands(FOLDER)
    assert.equal(heardA, 1)
  })
})

describe('rule 10: the plan', () => {
  const plans: Array<{ info: AccountInfo; noted: unknown[] }> = [
    { info: { subscriptionType: 'max', apiProvider: 'firstParty', email: 'x@example.invalid' }, noted: ['max'] },
    { info: { subscriptionType: 'pro' }, noted: ['pro'] },
    { info: {}, noted: [undefined] },
    { info: { subscriptionType: 'enterprise', apiProvider: 'bedrock' }, noted: [] },
    { info: { subscriptionType: 'team', apiProvider: 'vertex' }, noted: [] },
  ]
  for (const { info, noted } of plans) {
    test(`account ${JSON.stringify(info)} notes ${JSON.stringify(noted)}`, LIMIT, async () => {
      const { list, record } = fakeHost({ script: { init: emptyInit([cmd('a')]), accountInfo: async () => info } })
      assert.deepEqual(names(await list.refreshCommands(FOLDER)), ['a'])
      assert.deepEqual(record.notePlan, noted)
    })
  }

  test('the plan is asked after the list is cached, before answering', LIMIT, async () => {
    let cachedWhenAsked: Command[] | undefined
    const holder: { list?: ReturnType<typeof openCommandList> } = {}
    const { list } = fakeHost({
      script: {
        init: emptyInit([cmd('a')]),
        accountInfo: async () => {
          cachedWhenAsked = await holder.list!.listCommands(FOLDER)
          return { subscriptionType: 'pro' }
        },
      },
    })
    holder.list = list
    const result = await list.refreshCommands(FOLDER)
    assert.equal(cachedWhenAsked, result)
  })

  test('a slow account answer holds the list no longer than 3 s, and notes nothing', LIMIT, async (t: TestContext) => {
    t.mock.timers.enable({ apis: ['setTimeout'] })
    const { list, record, fake } = fakeHost({
      script: { init: emptyInit([cmd('a')]), accountInfo: () => new Promise<AccountInfo>(() => {}) },
    })
    const asking = list.refreshCommands(FOLDER)
    const state = track(asking)
    await waitFor(() => fake.started[0]?.calls.includes('accountInfo') ?? false, 'the account asked')
    t.mock.timers.tick(2_999)
    await settle()
    assert.equal(state.settled, false)
    t.mock.timers.tick(1)
    assert.deepEqual(names(await asking), ['a'])
    assert.deepEqual(record.notePlan, [])
    assert.equal(fake.started[0]!.signal.aborted, true)
  })

  test('the 20-second limit firing during the plan step still answers the cached list', LIMIT, async (t: TestContext) => {
    t.mock.timers.enable({ apis: ['setTimeout'] })
    const { list, record, fake } = fakeHost({
      script: {
        init: () => new Promise((resolve) => setTimeout(() => resolve(emptyInit([cmd('late')])), 18_000)),
        accountInfo: () => new Promise<AccountInfo>(() => {}),
      },
    })
    const asking = list.refreshCommands(FOLDER)
    await waitFor(() => fake.started.length === 1, 'the process started')
    t.mock.timers.tick(18_000)
    await waitFor(() => fake.started[0]!.calls.includes('accountInfo'), 'the account asked')
    t.mock.timers.tick(2_000)
    assert.equal(fake.started[0]!.signal.aborted, true, 'the limit aborted the process')
    assert.deepEqual(names(await asking), ['late'])
    assert.deepEqual(record.log, [])
    assert.deepEqual(names(await list.listCommands(FOLDER)), ['late'])
  })

  test('a failing account answer, or a notePlan that throws, changes nothing', LIMIT, async () => {
    for (const variant of ['rejects', 'throws', 'notePlan throws'] as const) {
      const { list, record } = fakeHost({
        notePlan: () => {
          throw new Error('cannot note')
        },
        script: {
          init: emptyInit([cmd('a')]),
          accountInfo:
            variant === 'rejects'
              ? () => Promise.reject(new Error('no account'))
              : variant === 'throws'
                ? () => {
                    throw new Error('sync throw')
                  }
                : async () => ({ subscriptionType: 'pro' }),
        },
      })
      assert.deepEqual(names(await list.refreshCommands(FOLDER)), ['a'], variant)
      assert.deepEqual(record.log, [])
      assert.deepEqual(names(await list.listCommands(FOLDER)), ['a'], 'cached')
    }
  })
})

describe('rule 11: a failure after the start', () => {
  const failures: Array<{ name: string; script: Script }> = [
    { name: 'the process never initialised', script: { init: () => Promise.reject(new Error('exited early')) } },
    { name: 'the SDK throws', script: { queryThrows: new TypeError('spawn ENOENT') } },
  ]
  for (const { name, script } of failures) {
    test(`${name}: logged, 502, the cache left as it was`, LIMIT, async () => {
      let mode: 'good' | 'bad' = 'good'
      const goodInit = emptyInit([cmd('cached-one')])
      const { list, record, fake } = fakeHost({
        script: {
          get init() {
            return mode === 'good' ? goodInit : script.init
          },
          get queryThrows() {
            return mode === 'good' ? undefined : script.queryThrows
          },
        } as Script,
      })
      await list.refreshCommands(FOLDER)
      mode = 'bad'
      const error = await rejection(list.refreshCommands(FOLDER))
      assert.equal(error.message, 'Couldn’t get the commands from Claude Code. Try again in a moment.')
      assert.equal(error.status, 502)
      assert.equal(record.log.length, 1)
      const line = record.log[0]!
      assert.equal(line[0], 'listing commands failed in')
      assert.equal(line[1], FOLDER)
      assert.ok(line[2] instanceof Error)
      assert.deepEqual(names(await list.listCommands(FOLDER)), ['cached-one'], 'the cache untouched')
      assert.equal(fake.started.length, 2)
      assert.equal(fake.started[1]!.signal.aborted, true)
    })
  }
})

describe('the cache', () => {
  test('within 5 minutes listCommands asks nothing', LIMIT, async () => {
    const { list, fake, record } = fakeHost({ script: { init: emptyInit([cmd('a')]) } })
    const first = await list.listCommands(FOLDER)
    assert.equal(fake.started.length, 1)
    record.clock += FIVE_MINUTES - 1
    assert.equal(await list.listCommands(FOLDER), first)
    assert.equal(fake.started.length, 1)
    assert.equal(record.loadSdk, 1)
  })

  test('stale: answers the older list at once and refreshes in the background', LIMIT, async () => {
    let commands = [cmd('old')]
    const { list, fake, record } = fakeHost({ script: { init: (() => Promise.resolve(emptyInit(commands))) as Script['init'] } })
    const older = await list.listCommands(FOLDER)
    record.clock += FIVE_MINUTES
    commands = [cmd('new')]
    assert.equal(await list.listCommands(FOLDER), older, 'the older list, at once')
    await waitFor(() => fake.started.length === 2, 'a background refresh')
    await waitFor(() => fake.started[1]!.signal.aborted, 'the background refresh finished')
    await settle()
    assert.deepEqual(names(await list.listCommands(FOLDER)), ['new'])
    assert.equal(fake.started.length, 2, 'fresh again: nothing asked')
  })

  test('a failing background refresh is swallowed and the older list stays', LIMIT, async () => {
    const unhandled: unknown[] = []
    const onUnhandled = (reason: unknown) => unhandled.push(reason)
    process.on('unhandledRejection', onUnhandled)
    try {
      let fail = false
      const { list, fake, record } = fakeHost({
        script: {
          init: (() => (fail ? Promise.reject(new Error('busy')) : Promise.resolve(emptyInit([cmd('kept')])))) as Script['init'],
        },
      })
      const older = await list.listCommands(FOLDER)
      record.clock += FIVE_MINUTES + 1
      fail = true
      assert.equal(await list.listCommands(FOLDER), older)
      await waitFor(() => record.log.length === 1, 'the failure logged')
      for (let i = 0; i < 5; i++) await settle()
      assert.deepEqual(unhandled, [])
      assert.equal(fake.started.length, 2)
      assert.equal(await list.listCommands(FOLDER), older, 'the older list stays')
    } finally {
      process.off('unhandledRejection', onUnhandled)
    }
  })

  test('concurrent refreshCommands share one ask; after it settles the next call asks again', LIMIT, async () => {
    let release!: () => void
    const gate = new Promise<void>((resolve) => (release = resolve))
    const { list, fake } = fakeHost({
      script: { init: (async () => (await gate, emptyInit([cmd('a')]))) as Script['init'] },
    })
    const one = list.refreshCommands(FOLDER)
    const two = list.refreshCommands(FOLDER)
    const three = list.listCommands(FOLDER)
    assert.equal(one, two)
    release()
    const [a, b, c] = await Promise.all([one, two, three])
    assert.equal(a, b)
    assert.equal(b, c)
    assert.equal(fake.started.length, 1)
    const again = await list.refreshCommands(FOLDER)
    assert.notEqual(again, a)
    assert.equal(fake.started.length, 2)
  })

  test('a failed ask is not shared with the next call', LIMIT, async () => {
    let fail = true
    const { list, fake } = fakeHost({
      script: { init: (() => (fail ? Promise.reject(new Error('x')) : Promise.resolve(emptyInit([cmd('b')])))) as Script['init'] },
    })
    await rejection(list.refreshCommands(FOLDER))
    fail = false
    assert.deepEqual(names(await list.refreshCommands(FOLDER)), ['b'])
    assert.equal(fake.started.length, 2)
  })

  test('folders are separate', LIMIT, async () => {
    let release!: () => void
    const gate = new Promise<void>((resolve) => (release = resolve))
    const { list, fake } = fakeHost({
      script: { init: (async () => (await gate, emptyInit([cmd('x')]))) as Script['init'] },
    })
    const a = list.refreshCommands(FOLDER)
    const b = list.refreshCommands(OTHER)
    assert.notEqual(a, b)
    release()
    await Promise.all([a, b])
    assert.equal(fake.started.length, 2)
    assert.deepEqual(
      fake.started.map((s) => s.params.options!.cwd),
      [FOLDER, OTHER],
    )
    await list.listCommands(FOLDER)
    await list.listCommands(OTHER)
    assert.equal(fake.started.length, 2, 'each cached on its own')
    await list.listCommands('/made-up/projects/third')
    assert.equal(fake.started.length, 3)
  })

  test('each list has its own cache', LIMIT, async () => {
    const shared = fakeSdk({ init: emptyInit([cmd('a')]) })
    const host = fakeHost().host
    const withShared: CommandListHost = { ...host, loadSdk: shared.load }
    await openCommandList(withShared).listCommands(FOLDER)
    await openCommandList(withShared).listCommands(FOLDER)
    assert.equal(shared.started.length, 2)
  })

  test('the clock defaults to Date.now', LIMIT, async () => {
    const { host, fake } = fakeHost()
    const { now: _unused, ...withoutClock } = host
    const list = openCommandList(withoutClock)
    await list.listCommands(FOLDER)
    await list.listCommands(FOLDER)
    assert.equal(fake.started.length, 1)
  })
})

describe('Change 3: skills from MCP servers carry their server', () => {
  const KEYS = ['handle', 'about', 'argHint', 'otherNames', 'stock', 'inTty']

  /** A host whose servers settle as [servers] and whose process lists [first], then [later] on asking again. */
  function withServers(servers: unknown | (() => Promise<unknown>), first: SlashCommand[], later: SlashCommand[] = []) {
    return fakeHost({
      serversSettled:
        typeof servers === 'function'
          ? (servers as () => Promise<unknown[]>)
          : async () => servers as unknown[],
      script: { init: emptyInit(first), supportedCommands: async () => later },
    })
  }

  const connected = (name: string) => ({ name, status: 'connected' })
  const byHandle = (list: Command[], handle: string): Command => {
    const found = list.find((c) => c.handle === handle)
    assert.ok(found, `no ${handle} in the list`)
    return found
  }

  test('the prefix is made as Claude Code makes it', () => {
    assert.equal(serverPrefix('tracker'), 'tracker')
    assert.equal(serverPrefix('issue tracker'), 'issue_tracker')
    assert.equal(serverPrefix('docs.v2'), 'docs_v2')
    assert.equal(serverPrefix('claude.ai Team Drive'), 'claude_ai_Team_Drive')
    assert.equal(serverPrefix('my_server-2'), 'my_server-2')
    assert.equal(serverPrefix('a  b..c'), 'a__b__c', 'runs are kept for other servers')
    assert.equal(serverPrefix('claude.ai  Two  Spaces! '), 'claude_ai_Two_Spaces', 'runs collapse, the end is trimmed')
    assert.equal(serverPrefix('claude.ai'), 'claude_ai', 'no space after it: not the claude.ai rule')
    assert.equal(serverPrefix('ünï'), '_n_', 'non-ASCII letters become _')
  })

  test('an MCP skill has connector after inTty (and no connectorPrompt); every other non-prompt command has no connector key', LIMIT, async () => {
    const { list } = withServers(
      [{ name: 'notebook', status: 'connected', serverInfo: {}, config: {}, transport: 'stdio', scope: 'user', source: 'user', tools: [] }],
      [
        { name: 'mcp', description: 'Manage MCP servers', argumentHint: '[reconnect|enable|disable [<server>|all]]', builtin: true },
        cmd('review'),
        cmd('someplugin:lint'),
      ],
      [
        { name: 'notebook:outline (MCP)', description: 'Outlines a notebook', argumentHint: '' },
        { name: 'notebook:tidy-cells', description: 'Tidies a notebook’s cells', argumentHint: '' },
      ],
    )
    const result = await list.refreshCommands(FOLDER)
    assert.deepEqual(names(result), ['mcp', 'review', 'someplugin:lint', 'notebook:outline (MCP)', 'notebook:tidy-cells'])
    const skill = byHandle(result, 'notebook:tidy-cells')
    assert.deepEqual(Object.keys(skill), [...KEYS, 'connector'])
    assert.deepEqual(skill, {
      handle: 'notebook:tidy-cells',
      about: 'Tidies a notebook’s cells',
      argHint: '',
      otherNames: [],
      stock: false,
      inTty: false,
      connector: 'notebook',
    })
    // Change 4: the server's prompt carries its server and its own name.
    const prompt = byHandle(result, 'notebook:outline (MCP)')
    assert.deepEqual(Object.keys(prompt), [...KEYS, 'connector', 'connectorPrompt'])
    assert.equal(prompt.connector, 'notebook')
    assert.equal(prompt.connectorPrompt, 'outline')
    for (const command of result.filter((c) => c !== skill && c !== prompt)) {
      assert.deepEqual(Object.keys(command), KEYS, command.handle)
      assert.equal('connector' in command, false, command.handle)
    }
  })

  test('the connector is the server’s own name, not its prefix', LIMIT, async () => {
    const servers = [connected('issue tracker'), connected('docs.v2'), connected('claude.ai Team Drive'), connected('tracker')]
    const { list } = withServers(servers, [
      cmd('issue_tracker:triage'),
      cmd('docs_v2:summarise'),
      cmd('claude_ai_Team_Drive:find-file'),
      cmd('tracker:open'),
    ])
    const result = await list.refreshCommands(FOLDER)
    assert.deepEqual(
      result.map((c) => c.connector),
      ['issue tracker', 'docs.v2', 'claude.ai Team Drive', 'tracker'],
    )
  })

  test('a built-in with the prefix and a plugin skill of no listed server have none; a prompt (MCP) is no skill', LIMIT, async () => {
    const { list } = withServers(
      [connected('tracker')],
      [
        cmd('tracker:status', { builtin: true }),
        cmd('otherplugin:triage'),
        cmd('tracker:open'),
        cmd('Tracker:open'),
        cmd('trackerx:open'),
      ],
      [cmd('tracker:summary (MCP)'), cmd('tracker:summary(MCP)')],
    )
    const result = await list.refreshCommands(FOLDER)
    const withConnector = Object.fromEntries(result.map((c) => [c.handle, 'connector' in c ? c.connector : null]))
    // Change 4: the prompt now names its server too, as a prompt (with connectorPrompt), not as a skill.
    assert.equal(byHandle(result, 'tracker:summary (MCP)').connectorPrompt, 'summary')
    assert.equal('connectorPrompt' in byHandle(result, 'tracker:summary(MCP)'), false)
    assert.deepEqual(withConnector, {
      'tracker:status': null,
      'otherplugin:triage': null,
      'tracker:open': 'tracker',
      'Tracker:open': null,
      'trackerx:open': null,
      'tracker:summary (MCP)': 'tracker',
      'tracker:summary(MCP)': 'tracker',
    })
  })

  test('only connected servers name skills; entries that are not objects or have no string name are skipped', LIMIT, async () => {
    const servers = [
      null,
      'tracker',
      42,
      { status: 'connected' },
      { name: 7, status: 'connected' },
      { name: 'pending', status: 'pending' },
      { name: 'failed', status: 'failed' },
      { name: 'needs', status: 'needs-auth' },
      { name: 'cased', status: 'Connected' },
      { name: 'none' },
      connected('ok'),
    ]
    const { list } = withServers(servers, [
      cmd('pending:a'),
      cmd('failed:a'),
      cmd('needs:a'),
      cmd('cased:a'),
      cmd('none:a'),
      cmd('7:a'),
      cmd('ok:a'),
    ])
    const result = await list.refreshCommands(FOLDER)
    assert.deepEqual(
      result.filter((c) => 'connector' in c).map((c) => [c.handle, c.connector]),
      [['ok:a', 'ok']],
    )
  })

  test('two servers with the same prefix: the first one names the skill', LIMIT, async () => {
    const { list } = withServers(
      [{ name: 'docs v2', status: 'failed' }, connected('docs.v2'), connected('docs v2'), connected('docs_v2')],
      [cmd('docs_v2:search')],
    )
    const [only] = await list.refreshCommands(FOLDER)
    assert.equal(only!.connector, 'docs.v2')
  })

  test('a skill in the first list gets its connector, as does one appended later', LIMIT, async () => {
    const { list } = withServers([connected('tracker')], [cmd('tracker:early')], [cmd('tracker:late')])
    const result = await list.refreshCommands(FOLDER)
    assert.deepEqual(result.map((c) => [c.handle, c.connector]), [
      ['tracker:early', 'tracker'],
      ['tracker:late', 'tracker'],
    ])
  })

  test('a name that is only the prefix and ":" has none', LIMIT, async () => {
    const { list } = withServers([connected('tracker')], [cmd('tracker:'), cmd('tracker'), cmd('tracker:x')])
    const result = await list.refreshCommands(FOLDER)
    assert.equal('connector' in byHandle(result, 'tracker:'), false)
    assert.equal('connector' in byHandle(result, 'tracker'), false)
    assert.equal(byHandle(result, 'tracker:x').connector, 'tracker')
  })

  test('serversSettled rejecting, answering a non-list or an empty list: no connector, the list as before', LIMIT, async () => {
    const first = [cmd('tracker:open'), cmd('review')]
    const expected = [
      { handle: 'tracker:open', about: 'What tracker:open does', argHint: '', otherNames: [], stock: false, inTty: false },
      { handle: 'review', about: 'What review does', argHint: '', otherNames: [], stock: false, inTty: false },
    ]
    const answers: Array<unknown | (() => Promise<unknown>)> = [
      () => Promise.reject(new Error('servers broke')),
      () => Promise.resolve({ 0: connected('tracker'), length: 1 }),
      () => Promise.resolve('tracker'),
      [],
      [{ name: 'tracker', status: 'pending' }],
    ]
    for (const answer of answers) {
      const { list, record } = withServers(answer, first, [cmd('tracker:late')])
      const result = await list.refreshCommands(FOLDER)
      const appended = Array.isArray(answer) && answer.length > 0
      assert.deepEqual(result, appended ? [...expected, { handle: 'tracker:late', about: 'What tracker:late does', argHint: '', otherNames: [], stock: false, inTty: false }] : expected)
      for (const command of result) assert.deepEqual(Object.keys(command), KEYS)
      assert.deepEqual(record.log, [])
    }
  })

  test('supportedCommands failing after the servers settled: the first list still gets its connectors', LIMIT, async () => {
    const { list } = fakeHost({
      serversSettled: async () => [connected('tracker')],
      script: { init: emptyInit([cmd('tracker:open')]), supportedCommands: () => Promise.reject(new Error('no answer')) },
    })
    const result = await list.refreshCommands(FOLDER)
    assert.deepEqual(result.map((c) => c.connector), ['tracker'])
  })

  test('the connector is cached with the list', LIMIT, async () => {
    const { list, fake } = withServers([connected('tracker')], [cmd('tracker:open')])
    await list.listCommands(FOLDER)
    const again = await list.listCommands(FOLDER)
    assert.equal(fake.started.length, 1)
    assert.equal(again[0]!.connector, 'tracker')
  })
})

describe('Change 4: an MCP server’s prompts carry their server too', () => {
  const KEYS = ['handle', 'about', 'argHint', 'otherNames', 'stock', 'inTty']

  function withServers(servers: unknown | (() => Promise<unknown>), first: SlashCommand[], later: SlashCommand[] = []) {
    return fakeHost({
      serversSettled:
        typeof servers === 'function'
          ? (servers as () => Promise<unknown[]>)
          : async () => servers as unknown[],
      script: { init: emptyInit(first), supportedCommands: async () => later },
    })
  }

  const connected = (name: string) => ({ name, status: 'connected' })
  /** What a command says of its server: [connector, connectorPrompt], null for an absent key. */
  const origin = (c: Command): [string | null, string | null] => [
    'connector' in c ? c.connector! : null,
    'connectorPrompt' in c ? c.connectorPrompt! : null,
  ]

  const EXAMPLES: Array<{ servers: unknown[]; name: string; connector: string | null; prompt: string | null }> = [
    { servers: [connected('notebook')], name: 'notebook:outline (MCP)', connector: 'notebook', prompt: 'outline' },
    { servers: [connected('team notes')], name: 'team notes:outline (MCP)', connector: 'team notes', prompt: 'outline' },
    { servers: [connected('team notes')], name: 'mcp__team_notes__outline', connector: 'team notes', prompt: 'outline' },
    { servers: [connected('team notes')], name: 'mcp__team_notes__weekly outline', connector: 'team notes', prompt: 'weekly outline' },
    { servers: [connected('claude.ai Shared Folder')], name: 'mcp__claude_ai_Shared_Folder__find', connector: 'claude.ai Shared Folder', prompt: 'find' },
    { servers: [connected('x__y')], name: 'mcp__x__y__go', connector: 'x__y', prompt: 'go' },
    { servers: [connected('x'), connected('x__y')], name: 'mcp__x__y__go', connector: null, prompt: null },
    { servers: [connected('team notes'), connected('team.notes')], name: 'mcp__team_notes__outline', connector: null, prompt: null },
    { servers: [connected('ns'), connected('ns:x')], name: 'ns:x:go (MCP)', connector: null, prompt: null },
    { servers: [connected('notebook')], name: 'Notebook:outline (MCP)', connector: null, prompt: null },
    { servers: [connected('notebook')], name: 'notebook: (MCP)', connector: null, prompt: null },
    { servers: [connected('notebook')], name: 'mcp__notebook__', connector: null, prompt: null },
    { servers: [{ name: 'notebook', status: 'failed' }], name: 'mcp__notebook__outline', connector: null, prompt: null },
    { servers: [connected('notebook')], name: 'notebook:tidy-cells', connector: 'notebook', prompt: null },
  ]

  for (const example of EXAMPLES) {
    const servers = example.servers.map((s) => (s as { name: string }).name).join(', ')
    test(`example: [${servers}] ${example.name} → ${example.connector ?? 'none'} / ${example.prompt ?? 'none'}`, LIMIT, async () => {
      const { list } = withServers(example.servers, [cmd(example.name)])
      const [only] = await list.refreshCommands(FOLDER)
      assert.ok(only)
      assert.deepEqual(origin(only), [example.connector, example.prompt])
      const keys = [...KEYS]
      if (example.connector !== null) keys.push('connector')
      if (example.prompt !== null) keys.push('connectorPrompt')
      assert.deepEqual(Object.keys(only), keys)
    })
  }

  test('a server name listed twice is one server', LIMIT, async () => {
    const { list } = withServers(
      [connected('team notes'), connected('team notes'), { name: 'team.notes', status: 'pending' }],
      [cmd('mcp__team_notes__outline'), cmd('team notes:outline (MCP)')],
    )
    const result = await list.refreshCommands(FOLDER)
    assert.deepEqual(result.map(origin), [
      ['team notes', 'outline'],
      ['team notes', 'outline'],
    ])
  })

  test('the fields’ places: connector after inTty, connectorPrompt after connector; absent as keys elsewhere, a skill included', LIMIT, async () => {
    const { list } = withServers(
      [connected('notebook'), connected('team notes')],
      [
        { name: 'mcp', description: 'Manage MCP servers', argumentHint: '', builtin: true },
        cmd('review', { aliases: ['rv'] }),
        cmd('someplugin:lint'),
        cmd('notebook:tidy-cells'),
      ],
      [cmd('mcp__team_notes__outline', { argumentHint: ' <week> ' }), cmd('notebook:outline (MCP)')],
    )
    const result = await list.refreshCommands(FOLDER)
    assert.deepEqual(result, [
      { handle: 'mcp', about: 'Manage MCP servers', argHint: '', otherNames: [], stock: true, inTty: true },
      { handle: 'review', about: 'What review does', argHint: '', otherNames: ['rv'], stock: false, inTty: false },
      { handle: 'someplugin:lint', about: 'What someplugin:lint does', argHint: '', otherNames: [], stock: false, inTty: false },
      { handle: 'notebook:tidy-cells', about: 'What notebook:tidy-cells does', argHint: '', otherNames: [], stock: false, inTty: false, connector: 'notebook' },
      { handle: 'mcp__team_notes__outline', about: 'What mcp__team_notes__outline does', argHint: '<week>', otherNames: [], stock: false, inTty: false, connector: 'team notes', connectorPrompt: 'outline' },
      { handle: 'notebook:outline (MCP)', about: 'What notebook:outline (MCP) does', argHint: '', otherNames: [], stock: false, inTty: false, connector: 'notebook', connectorPrompt: 'outline' },
    ])
    const keys = result.map((c) => Object.keys(c))
    assert.deepEqual(keys, [
      KEYS,
      KEYS,
      KEYS,
      [...KEYS, 'connector'],
      [...KEYS, 'connector', 'connectorPrompt'],
      [...KEYS, 'connector', 'connectorPrompt'],
    ])
  })

  const SERVERS = [
    { name: 'team notes', status: 'connected', serverInfo: {}, config: {}, transport: 'stdio', scope: 'user', source: 'user', tools: [] },
    { name: 'notebook', status: 'connected', serverInfo: {}, config: {}, transport: 'stdio', scope: 'user', source: 'user', tools: [] },
    { name: 'x__y', status: 'connected', serverInfo: {}, config: {}, transport: 'stdio', scope: 'user', source: 'user', tools: [] },
  ]
  const RECORDED: Record<string, SlashCommand[]> = {
    '2.1.333': [
      { name: 'team notes:outline (MCP)', description: 'Outlines the notes', argumentHint: '' },
      { name: 'notebook:outline (MCP)', description: 'Outlines the notes', argumentHint: '' },
      { name: 'x__y:outline (MCP)', description: 'Outlines the notes', argumentHint: '' },
    ],
    '2.1.334': [
      { name: 'mcp__team_notes__outline', description: 'Outlines the notes', argumentHint: '' },
      { name: 'notebook:outline (MCP)', description: 'Outlines the notes', argumentHint: '' },
      { name: 'x__y:outline (MCP)', description: 'Outlines the notes', argumentHint: '' },
    ],
  }
  for (const [version, prompts] of Object.entries(RECORDED)) {
    test(`the recorded ${version} list: all three prompts get their server and prompt name`, LIMIT, async () => {
      const { list } = withServers(SERVERS, [cmd('review')], prompts)
      const result = await list.refreshCommands(FOLDER)
      assert.deepEqual(names(result), ['review', ...prompts.map((p) => p.name)])
      assert.deepEqual(result.map(origin), [
        [null, null],
        ['team notes', 'outline'],
        ['notebook', 'outline'],
        ['x__y', 'outline'],
      ])
      // Order is not something to rely on: reversed, each keeps its own server.
      const reversed = withServers(SERVERS, [], [...prompts].reverse())
      const back = await reversed.list.refreshCommands(FOLDER)
      assert.deepEqual(back.map(origin), [
        ['x__y', 'outline'],
        ['notebook', 'outline'],
        ['team notes', 'outline'],
      ])
    })
  }

  test('a built-in command with either form of name gets neither field', LIMIT, async () => {
    const { list } = withServers(
      [connected('notebook')],
      [cmd('notebook:outline (MCP)', { builtin: true }), cmd('mcp__notebook__outline', { builtin: true })],
    )
    const result = await list.refreshCommands(FOLDER)
    for (const command of result) {
      assert.deepEqual(Object.keys(command), KEYS, command.handle)
      assert.equal(command.stock, true)
    }
  })

  test('an mcp__ name that matches no server falls to the skill rule', LIMIT, async () => {
    const { list } = withServers(
      [connected('mcp__notes'), connected('notebook')],
      [cmd('mcp__notes:tidy'), cmd('mcp__other__outline'), cmd('mcp__notebook_outline')],
    )
    const result = await list.refreshCommands(FOLDER)
    assert.deepEqual(result.map(origin), [
      ['mcp__notes', null],
      [null, null],
      [null, null],
    ])
    assert.deepEqual(Object.keys(result[0]!), [...KEYS, 'connector'])
  })

  test('an mcp__ name that matches a server is only a prompt, even if a skill prefix also matches', LIMIT, async () => {
    // `mcp__a__b:c` starts with server a's mcp__ form, and the part before ':' is server `mcp__a__b`'s prefix.
    const { list } = withServers([connected('mcp__a__b'), connected('a')], [cmd('mcp__a__b:c')])
    const [only] = await list.refreshCommands(FOLDER)
    assert.deepEqual(origin(only!), ['a', 'b:c'])
    // Two prompt matches: neither field, and no fall-back to the skill rule.
    // `mcp__a__b__c:d` matches servers a and a__b as a prompt, and `mcp__a__b__c` as a skill prefix.
    const two = withServers(
      [connected('mcp__a__b__c'), connected('a'), connected('a__b')],
      [cmd('mcp__a__b__c:d')],
    )
    const result = await two.list.refreshCommands(FOLDER)
    assert.deepEqual(result.map(origin), [[null, null]])
    // `mcp__a___x` matches a (prompt `_x`) and a. (prefix `a_`, prompt `x`): neither.
    const dotted = withServers([connected('a'), connected('a.')], [cmd('mcp__a___x')])
    assert.deepEqual((await dotted.list.refreshCommands(FOLDER)).map(origin), [[null, null]])
    // With only a. connected, the longer lead-in is the one server.
    const one = withServers([connected('a.')], [cmd('mcp__a___x')])
    assert.deepEqual((await one.list.refreshCommands(FOLDER)).map(origin), [['a.', 'x']])
  })

  test('an (MCP) name that finds no single server is never a skill', LIMIT, async () => {
    const { list } = withServers([connected('notebook')], [cmd('notebook:outline:x (MCP)'), cmd('notebook (MCP)'), cmd('other:notebook:x (MCP)')])
    const result = await list.refreshCommands(FOLDER)
    assert.deepEqual(result.map(origin), [
      ['notebook', 'outline:x'],
      [null, null],
      [null, null],
    ])
  })

  test('server names with ":" and spaces, prompt names with spaces and "__"', LIMIT, async () => {
    const { list } = withServers(
      [connected('a:b c')],
      [cmd('a:b c:say hi__there (MCP)'), cmd('mcp__a_b_c__say hi__there')],
    )
    const result = await list.refreshCommands(FOLDER)
    assert.deepEqual(result.map(origin), [
      ['a:b c', 'say hi__there'],
      ['a:b c', 'say hi__there'],
    ])
  })

  test('serversSettled rejecting, answering a non-list, or no connected server: neither field, the list as before', LIMIT, async () => {
    const first = [cmd('notebook:outline (MCP)'), cmd('mcp__notebook__outline'), cmd('review')]
    const plain = (name: string) => ({ handle: name, about: `What ${name} does`, argHint: '', otherNames: [], stock: false, inTty: false })
    const expected = first.map((c) => plain(c.name))
    const answers: Array<unknown | (() => Promise<unknown>)> = [
      () => Promise.reject(new Error('servers broke')),
      () => Promise.resolve({ 0: connected('notebook'), length: 1 }),
      () => Promise.resolve(null),
      [],
      [{ name: 'notebook', status: 'pending' }, 'notebook', { name: 'notebook' }],
    ]
    for (const answer of answers) {
      const { list, record } = withServers(answer, first, [cmd('mcp__notebook__late')])
      const result = await list.refreshCommands(FOLDER)
      const appended = Array.isArray(answer) && answer.length > 0
      assert.deepEqual(result, appended ? [...expected, plain('mcp__notebook__late')] : expected)
      for (const command of result) assert.deepEqual(Object.keys(command), KEYS)
      assert.deepEqual(record.log, [])
    }
  })

  test('a prompt in the first list gets its fields, as does one appended later, and the cache keeps them', LIMIT, async () => {
    const { list, fake } = withServers(
      [connected('team notes')],
      [cmd('mcp__team_notes__early')],
      [cmd('team notes:late (MCP)')],
    )
    const first = await list.listCommands(FOLDER)
    assert.deepEqual(first.map(origin), [
      ['team notes', 'early'],
      ['team notes', 'late'],
    ])
    const again = await list.listCommands(FOLDER)
    assert.equal(fake.started.length, 1)
    assert.deepEqual(again.map(origin), [
      ['team notes', 'early'],
      ['team notes', 'late'],
    ])
  })

  test('a name starting with "__" is still left out; mcp__ is not', LIMIT, async () => {
    const { list } = withServers([connected('notebook')], [cmd('__notebook__outline'), cmd('mcp__notebook__outline')])
    const result = await list.refreshCommands(FOLDER)
    assert.deepEqual(names(result), ['mcp__notebook__outline'])
  })
})
