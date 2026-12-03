// The runner: Claude Code sessions run through the Agent SDK, one query per prompt.

import { randomUUID } from 'node:crypto'
import type {
  Post, Managed, NewSession, Parsed, QueryFn, QueryOptions, UpcomingEntry, Runner, RunnerHost, SdkQuery,
} from './contract.ts'
import { makeCanUseTool } from './ask.ts'
import { handleMessage, type Turn } from './stream.ts'

export type * from './contract.ts'

/** Variables a parent Claude Code process sets that a child must not inherit. */
export const SCRUBBED_ENV: readonly string[] = Object.freeze([
  'CLAUDECODE',
  'CLAUDE_CODE_CHILD_SESSION',
  'CLAUDE_CODE_SESSION_ID',
  'CLAUDE_CODE_MESSAGING_SOCKET',
  'CLAUDE_CODE_MESSAGING_TOKEN',
  'CLAUDE_PID',
  'CLAUDE_CODE_ENTRYPOINT',
  'CLAUDE_CODE_SESSION_ATTENDED',
  'CLAUDE_EFFORT',
  'CLAUDE_CODE_EXECPATH',
  'ANTHROPIC_BASE_URL',
  'ANTHROPIC_AUTH_TOKEN',
  'ANTHROPIC_MODEL',
])

/** What the piece keeps per session, in memory only. */
type TurnState = {
  queue: UpcomingEntry[]
  running: boolean
  query: SdkQuery | null
  controller: AbortController | null
  stopAsked: boolean
  stopSaid: boolean
}

function errMessage(err: unknown): string {
  if (err instanceof Error) return err.message
  if (typeof err === 'object' && err !== null && typeof (err as { message?: unknown }).message === 'string') {
    return (err as { message: string }).message
  }
  return String(err)
}

export function openRunner(host: RunnerHost): Runner {
  const states = new Map<string, TurnState>()

  function state(id: string): TurnState {
    let st = states.get(id)
    if (!st) {
      st = { queue: [], running: false, query: null, controller: null, stopAsked: false, stopSaid: false }
      states.set(id, st)
    }
    return st
  }

  function publish(id: string): void {
    const v = host.queueView(states.get(id)?.queue.slice() ?? [])
    host.upsertSession(id, { queue: v, queued: v.length })
  }

  const childEnv = (extra: Record<string, string>): Record<string, string> => {
    const base = host.baseEnv()
    const out: Record<string, string> = {}
    for (const [k, v] of Object.entries(base)) {
      if (v === undefined || SCRUBBED_ENV.includes(k)) continue
      out[k] = v
    }
    for (const [k, v] of Object.entries(extra ?? {})) out[k] = v
    out.HYPERNOVA_MANAGED = '1'
    return out
  }

  const createSession = (opts: NewSession): string => {
    const provider = host.useProvider(opts.providerId)
    const id = randomUUID()
    const now = Date.now()
    const model = opts.model ? opts.model : null
    const permissionMode = opts.permissionMode ?? 'default'
    const title = host.trimText(opts.title ?? host.promptTitle(opts.prompt ?? ''), 80) || 'New session'
    const effort = opts.effort ? opts.effort : null
    const record: Managed = { id, cwd: opts.cwd, providerId: provider.id, model, permissionMode, createdAt: now, title }
    if (opts.context) record.context = opts.context
    if (effort) record.effort = effort
    if (opts.approvedMcpOnly === true) record.approvedMcpOnly = true
    host.saveManaged(record)
    host.upsertSession(id, {
      cwd: opts.cwd, origin: 'hypernova', state: 'starting', title, providerId: provider.id, model, effort,
      permissionMode, createdAt: now, lastActivityAt: now,
    })
    const s = host.getSession(id)
    if (s) host.ensureParsed(s)
    if (opts.forkFrom) host.seedFrom(id, opts.forkFrom)
    if (typeof opts.prompt === 'string' && opts.prompt.trim() !== '') sendPrompt(id, opts.prompt, opts.forkFrom)
    else host.setState(id, 'idle')
    return id
  }

  const prepareFork = (parentId: string, cwd: string, providerId: string, title?: string): string => {
    const id = randomUUID()
    const now = Date.now()
    const t = title ?? 'New session'
    host.saveManaged({ id, cwd, providerId, model: null, permissionMode: 'default', createdAt: now, title: t, forkFrom: parentId })
    host.upsertSession(id, {
      cwd, origin: 'hypernova', state: 'idle', title: t, providerId, model: null, permissionMode: 'default',
      createdAt: now, lastActivityAt: now,
    })
    const s = host.getSession(id)
    if (s) host.ensureParsed(s)
    host.seedFrom(id, parentId)
    return id
  }

  const sendPrompt = (id: string, text: string, forkFrom?: string, clientId?: string): boolean => {
    const st = state(id)
    st.queue.push({ id: 'q:' + randomUUID(), content: text, at: Date.now(), clientId: clientId ?? null })
    host.upsertSession(id, { stoppedForAway: false })
    if (st.running) {
      publish(id)
      return true
    }
    const fork = forkFrom ?? host.getManaged(id)?.forkFrom
    st.running = true
    // runQueue does everything up to the turn's first await synchronously.
    runQueue(id, fork).catch((err) => host.log('[sdk]', id, 'queue runner failed:', err))
    return false
  }

  async function runQueue(id: string, forkAtStart: string | undefined): Promise<void> {
    const st = state(id)
    let fork = forkAtStart
    try {
      while (st.queue.length > 0) {
        const entry = st.queue.shift() as UpcomingEntry
        publish(id)
        st.running = true
        try {
          await runTurn(id, entry.content, fork, entry.clientId ?? undefined)
        } catch (err) {
          try {
            host.log('[sdk]', id, 'turn failed:', err)
            host.notice(id, 'Claude Code stopped with an error: ' + errMessage(err), 'error')
            host.setState(id, 'error')
          } catch (inner) {
            host.log('[sdk]', id, 'could not report a failed turn:', inner)
          }
        }
        if (fork) {
          try {
            const s = host.getSession(id)
            if (s && host.exists(s.transcriptPath)) {
              const m = host.getManaged(id)
              if (m && m.forkFrom !== undefined) {
                const { forkFrom: _drop, ...rest } = m
                host.saveManaged(rest)
              }
              fork = undefined
            }
          } catch (err) {
            host.log('[sdk]', id, 'could not settle the fork:', err)
          }
        }
      }
    } finally {
      st.running = false
      st.query = null
      st.controller = null
      publish(id)
    }
  }

  async function runTurn(id: string, text: string, fork: string | undefined, clientId: string | undefined): Promise<void> {
    const st = state(id)
    // A Stop belongs to the turn it was asked in (see NOTES.md: a Stop while the SDK loads still counts).
    st.stopAsked = false
    st.stopSaid = false

    // 1–2
    const m = host.getManaged(id)
    const s = host.getSession(id)
    if (!m || !s) throw new Error('unknown session')
    const p = host.ensureParsed(s)
    // 3
    const program = host.findClaude()
    if (program === null || program === undefined) throw new Error(`Claude Code is not installed on this ${host.machine}`)
    // 4
    const provider = host.getProvider(m.providerId)
    const transcriptExisted = host.exists(s.transcriptPath)
    const started = Date.now()
    const ev = host.userEvent('u:' + randomUUID(), started, text)
    if (ev.kind === 'user') {
      const files = ev.files
      const noFiles = files === undefined || files === null || (Array.isArray(files) && files.length === 0)
      if (noFiles && typeof ev.text === 'string') {
        const command = host.typedCommand(ev.text)
        if (command !== null && command !== undefined) ev.command = command
      }
      if (clientId) ev.clientId = clientId
    }
    host.putEvent(id, ev)

    // 5. A deleted provider: the prompt goes nowhere.
    if (provider.removed) {
      host.putEvent(id, {
        id: 'e:' + randomUUID(), kind: 'notice', ts: started, text: 'Not sent. ' + host.removedText, tone: 'error', blocker: 'provider',
      })
      host.setBlocked(id, { kind: 'provider', text: host.removedText, resetsAt: null, autoResumeAt: null }, started)
      host.setState(id, 'idle', null)
      return
    }

    // 6. The SDK.
    let query: QueryFn
    try {
      query = await host.loadQuery()
    } catch (err) {
      if (typeof err === 'object' && err !== null && (err as { code?: unknown }).code === 'agent_kit_absent') {
        const cause = (err as { cause?: unknown }).cause
        host.log('[sdk]', id.slice(0, 8), 'prompt not sent: the Agent SDK is not installed', ...(cause !== undefined ? [cause] : []))
        host.putEvent(id, { id: 'e:' + randomUUID(), kind: 'notice', ts: started, text: 'Not sent. ' + errMessage(err), tone: 'error' })
        host.setState(id, 'idle', null)
        return
      }
      throw err
    }

    // A Stop while the SDK loaded: the turn doesn't start.
    if (st.stopAsked) {
      if (!st.stopSaid) host.notice(id, 'Stopped.', 'info')
      host.setState(id, 'idle')
      return
    }

    // 7
    host.setState(id, 'working', 'Thinking')
    const controller = new AbortController()
    st.controller = controller

    // 8
    const end = host.traceTurn(program, { via: 'sdk', session: id, mode: m.permissionMode, prompt: text })
    let ended = false
    const endTrace = (code: number): void => {
      if (ended) return
      ended = true
      try {
        end(code)
      } catch (err) {
        host.log('[sdk]', id.slice(0, 8), 'trace failed:', err)
      }
    }

    const t: Turn = {
      id, m, p, provider, builtIn: provider.kind === 'anthropic', started,
      stopAsked: () => st.stopAsked,
      streamingId: null, scripts: new Map(), lastEmit: null, ok: false, refused: null, askedAt: started, blocker: null,
    }

    const finish = (failed: boolean): void => {
      endTrace(failed ? 1 : 0)
      st.query = null
      st.controller = null
      closeEvents(id, p, started, controller.signal.aborted || st.stopAsked, controller.signal.aborted)
    }

    try {
      // 9
      let mcp: { settings: string; strict: boolean } | null = null
      if (m.approvedMcpOnly) mcp = await host.approvedMcp(m.cwd)

      if (!st.stopAsked && !controller.signal.aborted) {
        // 10
        const options: QueryOptions = {
          cwd: m.cwd,
          permissionMode: m.permissionMode,
          allowDangerouslySkipPermissions: !host.bypassBlockedByRoot(),
          settingSources: ['user', 'project', 'local'],
          includePartialMessages: true,
          env: childEnv(host.providerEnv(provider)),
          pathToClaudeCodeExecutable: program,
          abortController: controller,
          stderr: (data: string) => host.log('[claude]', id.slice(0, 8), String(data).trim().slice(0, 500)),
          canUseTool: makeCanUseTool(host, id, m, setMode),
        }
        if (fork) {
          options.resume = fork
          options.forkSession = true
          options.sessionId = id
        } else if (transcriptExisted) {
          options.resume = id
        } else {
          options.sessionId = id
        }
        if (mcp) {
          const extraArgs: Record<string, string | null> = {}
          if (mcp.settings !== '{}') extraArgs.settings = mcp.settings
          if (mcp.strict) extraArgs['strict-mcp-config'] = null
          options.extraArgs = extraArgs
        }
        options.model = m.model ? m.model : undefined
        if (m.effort) options.effort = m.effort
        if (m.context) options.systemPrompt = { type: 'preset', preset: 'claude_code', append: m.context }

        const q = query({ prompt: text, options })
        st.query = q
        for await (const msg of q) handleMessage(host, t, msg)
      }
    } catch (err) {
      if (!(controller.signal.aborted || st.stopAsked || t.blocker)) {
        finish(true)
        throw err
      }
    }

    // The ending.
    finish(false)
    const stopped = controller.signal.aborted || st.stopAsked
    if (stopped && !st.stopSaid) host.notice(id, 'Stopped.', 'info')
    host.setState(id, t.ok || stopped || t.blocker ? 'idle' : 'error')
  }

  function closeEvents(id: string, p: Parsed, started: number, stopped: boolean, aborted: boolean): void {
    for (const ev of p.events as Post[]) {
      if (ev.kind === 'assistant' && ev.streaming === true) {
        ev.streaming = false
        host.emitEvent(id, ev.id)
      } else if (ev.kind === 'tool' && ev.status === 'running' && typeof ev.ts === 'number' && ev.ts >= started) {
        if (!aborted && host.isLauncher(String(ev.name ?? ''))) continue
        ev.status = stopped ? 'error' : 'done'
        host.emitEvent(id, ev.id)
      }
    }
  }

  const takeQueued = (id: string, queueId: string, behind: boolean): UpcomingEntry[] | null => {
    const st = states.get(id)
    if (!st) return null
    const i = st.queue.findIndex((e) => e.id === queueId)
    if (i < 0) return null
    const removed = behind ? st.queue.splice(i) : st.queue.splice(i, 1)
    publish(id)
    return removed
  }

  const interrupt = async (id: string): Promise<void> => {
    const st = states.get(id)
    if (!st || !st.running) return
    st.stopAsked = true
    const dropped = st.queue.splice(0)
    if (dropped.length > 0) {
      publish(id)
      st.stopSaid = true
      const n = dropped.length
      const text = n === 1 ? 'Stopped. 1 queued message wasn’t sent.' : `Stopped. ${n} queued messages weren’t sent.`
      host.putEvent(id, {
        id: 'n:' + randomUUID(), kind: 'notice', ts: Date.now(), text, tone: 'info',
        unsent: { reason: 'dropped', prompts: host.unsentPrompts(dropped) },
      })
    }
    const q = st.query
    const controller = st.controller
    if (!q) {
      controller?.abort()
      return
    }
    try {
      await q.interrupt()
    } catch (err) {
      host.log('[sdk]', id.slice(0, 8), 'interrupt failed, aborting:', err)
      controller?.abort()
    }
  }

  async function setMode(id: string, mode: string): Promise<'now' | 'next_turn'> {
    const m = host.getManaged(id)
    if (!m) return 'now'
    host.saveManaged({ ...m, permissionMode: mode })
    host.upsertSession(id, { permissionMode: mode })
    const st = states.get(id)
    const q = st?.running ? st.query : null
    if (!q) return 'now'
    if (mode !== 'bypassPermissions') {
      try {
        await q.setPermissionMode(mode)
      } catch {
        // A single-prompt query can't change its mode; the next turn starts in it.
      }
    }
    return 'next_turn'
  }

  const setEffort = (id: string, effort: string): 'now' | 'next_turn' => {
    const m = host.getManaged(id)
    if (m && m.effort !== effort) host.saveManaged({ ...m, effort })
    host.upsertSession(id, { effort })
    return states.get(id)?.running ? 'next_turn' : 'now'
  }

  const isRunning = (id: string): boolean => states.get(id)?.running === true

  const runningQuery = (id: string): SdkQuery | null => {
    const st = states.get(id)
    return st?.running ? st.query : null
  }

  const sdkAwayRule = (): 'never' => 'never'

  const testTurn = (id: string, q: { setPermissionMode(mode: string): Promise<void> } | null): void => {
    const st = state(id)
    if (q) {
      st.running = true
      st.query = q as SdkQuery
    } else {
      st.running = false
      st.query = null
      st.controller = null
    }
  }

  return {
    childEnv, createSession, prepareFork, sendPrompt, takeQueued, interrupt,
    setMode: (id: string, mode: string) => setMode(id, mode),
    setEffort, isRunning, runningQuery, sdkAwayRule, testTurn,
  }
}
