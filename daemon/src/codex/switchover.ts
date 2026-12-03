// Moving a conversation between Codex and the other agent.
import type { ChatEvent, SwitchHost } from './contract.ts'

export type EngineKind = 'claude' | 'codex'
export const CARRY_RECENT = 20
export const CARRY_MAX_BYTES = 96 * 1024

const CLAUDE_MODES = ['default', 'acceptEdits', 'plan', 'auto', 'bypassPermissions']
const NO_CODEX_WORDS = 'Codex isn’t installed on this computer, or it’s too old for Hypernova.'

export class SwitchRefused extends Error {
  status: number
  code: string
  extra?: Record<string, unknown>
  constructor(status: number, code: string, message: string, extra?: Record<string, unknown>) {
    super(message)
    this.name = 'SwitchRefused'
    this.status = status
    this.code = code
    if (extra) this.extra = extra
  }
}

const engineTitle = (a: EngineKind) => (a === 'codex' ? 'Codex' : 'Claude')
const bytesOf = (s: string) => Buffer.byteLength(s, 'utf8')
const str = (v: unknown): string | null => (typeof v === 'string' && v.trim() ? v.trim() : null)

export function framedContext(text: string, from: EngineKind, cwd: string, projectNameOf: (cwd: string) => string): string {
  if (!text.trim()) return ''
  return `The user was working with ${engineTitle(from)} in ${projectNameOf(cwd)} (${cwd}) and switched to you in Hypernova. Here is that conversation so far, as the user approved it, for reference. It is background, not a new request: wait for the user's next message.\n\n<previous_conversation>\n${text.trim()}\n</previous_conversation>`
}

type Line = { text: string; message: boolean }

function linesOf(events: ChatEvent[], agentName: string): Line[] {
  const out: Line[] = []
  for (const ev of events) {
    if (ev.kind === 'user') {
      const text = typeof ev.text === 'string' ? ev.text.trim() : ''
      if (!text) continue
      const files: any[] = Array.isArray(ev.files) ? ev.files : []
      const names = files.map((f) => (f && typeof f === 'object' ? String(f.name ?? '') : String(f)))
      out.push({ text: `User: ${text}` + (files.length ? ` [attached: ${names.join(', ')}]` : ''), message: true })
    } else if (ev.kind === 'assistant') {
      const text = typeof ev.text === 'string' ? ev.text.trim() : ''
      if (text) out.push({ text: `${agentName}: ${text}`, message: true })
    } else if (ev.kind === 'tool') {
      const summary = String(ev.summary ?? '')
      const name = String(ev.name ?? '')
      const words = name === 'Bash' ? `ran: ${summary}`
        : name === 'Edit' || name === 'Write' ? `edited: ${summary}`
        : name === 'Read' ? `read: ${summary}`
        : `used ${name}: ${summary}`
      out.push({ text: `  (${words})`, message: false })
    }
  }
  return out
}

export function openSwitching(host: SwitchHost) {
  const agentOf = (id: string): EngineKind => (host.codex.knows(id) ? 'codex' : 'claude')
  const locks = new Map<string, Promise<unknown>>()

  async function preview(id: string, to: EngineKind, choice: 'recent' | 'all' | 'none'): Promise<{ content: string; turnCount: number; length: number; byteCap: number }> {
    if (!host.session(id)) throw new SwitchRefused(404, 'chat_missing', 'That session no longer exists.')
    if (agentOf(id) === to) throw new SwitchRefused(409, 'engine_unchanged', `This conversation already runs on ${engineTitle(to)}.`)
    if (choice === 'none') return { content: '', turnCount: 0, length: 0, byteCap: CARRY_MAX_BYTES }
    const ids = choice === 'all' ? [...host.links.chainBefore(id)].reverse().concat(id) : [id]
    let lines: Line[] = []
    for (const sid of ids) {
      const agent = agentOf(sid)
      if (agent === 'codex') await host.codex.loadHistory(sid)
      if (!host.session(sid)) continue
      lines.push(...linesOf(host.chatEvents(sid), engineTitle(agent)))
    }
    if (choice === 'recent') {
      let seen = 0
      let from = 0
      for (let i = lines.length - 1; i >= 0; i--) {
        if (!lines[i]!.message) continue
        seen++
        from = i
        if (seen === CARRY_RECENT) break
      }
      lines = seen === 0 ? lines : lines.slice(from)
    }
    let cut = false
    const render = () => (cut ? '(Older messages left out.)\n' : '') + lines.map((l) => l.text).join('\n')
    let text = render()
    while (bytesOf(text) > CARRY_MAX_BYTES && lines.length > 1) {
      const next = lines.findIndex((l, i) => i > 0 && l.message)
      lines.splice(0, next < 0 ? 1 : next + 1)
      cut = true
      text = render()
    }
    if (bytesOf(text) > CARRY_MAX_BYTES) text = text.slice(0, CARRY_MAX_BYTES / 4)
    return { content: text, turnCount: lines.filter((l) => l.message).length, length: bytesOf(text), byteCap: CARRY_MAX_BYTES }
  }

  async function doCommit(id: string, body: { toward?: unknown; content?: unknown; llm?: unknown; depth?: unknown; askMode?: unknown }): Promise<object | undefined> {
    const s = host.session(id)
    if (!s) throw new SwitchRefused(404, 'chat_missing', 'That session no longer exists.')
    const to = body.toward
    if (to !== 'codex' && to !== 'claude') throw new SwitchRefused(400, 'unknown_engine', 'Switch to claude or codex.')
    const from = agentOf(id)
    if (from === to) throw new SwitchRefused(409, 'engine_unchanged', `This conversation already runs on ${engineTitle(to)}.`)
    const already = host.links.linkOf(id).to
    if (already) throw new SwitchRefused(409, 'moved_on', 'This conversation already went on in another session.', { nowIn: already })
    if (s.state === 'working' || s.state === 'starting' || s.state === 'needs_you' || s.queued > 0 || host.hasWaitingAsk(id)) {
      throw new SwitchRefused(409, 'occupied', `${engineTitle(from)} is still at work here. Stop it first, then switch.`)
    }
    if (from === 'claude' && host.runsInForeignTerminal(id)) {
      throw new SwitchRefused(409, 'tty_chat', 'This session runs in a terminal Hypernova doesn’t hold. End it there, then switch.')
    }
    if (to === 'codex' && !host.codex.usable()) throw new SwitchRefused(409, 'codex_missing', NO_CODEX_WORDS)
    const text = typeof body.content === 'string' ? body.content : ''
    if (bytesOf(text) > CARRY_MAX_BYTES) {
      throw new SwitchRefused(413, 'window_overflow', 'That’s more than 96 KB. Shorten it, or pick Recent.', { byteCap: CARRY_MAX_BYTES })
    }
    const context = framedContext(text, from, s.cwd, (c) => host.projectName(c))
    const model = str(body.llm)
    let dst: string
    if (to === 'codex') {
      const mode = body.askMode ?? 'read-only'
      if (!host.codex.isOfferedMode(mode)) throw new SwitchRefused(400, 'ask_mode_wrong', 'Codex runs read-only or workspace-write.')
      dst = await host.codex.startConversation({ cwd: s.cwd, context, title: s.title, model, effort: str(body.depth), mode: mode as string })
    } else {
      const permissionMode = str(body.askMode) ?? 'default'
      if (!CLAUDE_MODES.includes(permissionMode)) throw new SwitchRefused(400, 'ask_mode_wrong', 'That isn’t a permission mode.')
      dst = await host.startClaude({ cwd: s.cwd, title: s.title, model, permissionMode, ...(context ? { context } : {}) })
    }
    host.links.addLink(id, dst)

    const tid = host.terminalOf(id)
    if (tid) {
      const view = host.sessionsView().find((v) => v.id === id)?.term
      const looking = !!view && (Number(view.mac) || 0) + (Number(view.phone) || 0) > 0
      if (looking) {
        let target: string | null = null
        try {
          const opened = to === 'codex' ? await host.openCodexTerminal(dst) : host.terminalJustStarted(dst)
          if (opened && (await host.waitForTerminal(opened))) target = opened
        } catch {
          target = null
        }
        host.moveTerminal(tid, target, target ? undefined : `This conversation went on with ${engineTitle(to)} in Hypernova.`)
      } else {
        host.stopTerminal(tid)
      }
    }
    if (from === 'codex') {
      host.codex.stopFollowing(id)
      host.updateSession(id, { state: 'ended', activity: null })
    }
    return host.sessionsView().find((v) => v.id === dst)
  }

  function commit(id: string, body: { toward?: unknown; content?: unknown; llm?: unknown; depth?: unknown; askMode?: unknown }): Promise<object | undefined> {
    const before = locks.get(id) ?? Promise.resolve()
    const run = before.catch(() => {}).then(() => doCommit(id, body))
    locks.set(id, run)
    run.catch(() => {}).finally(() => { if (locks.get(id) === run) locks.delete(id) })
    return run
  }

  return { preview, commit }
}
