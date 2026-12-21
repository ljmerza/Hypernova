// Sessions on Default follow the newest default model when they're restarted (docs/PROTOCOL.md, "Restarting on the newest
// default"). Claude Code resumes a conversation on the model it last used, so after an update that changes the default a
// restarted session stays on the old one. With `followDefaultLlm` on (settings.json, off unless the owner turns it on), a
// restart of a session that's on Default moves it: a shared terminal starts with `--model`, a `claude agents` job, whose
// `claude respawn` takes no model, gets `/model` typed once it's back, its "Switch model?" answered Yes.
// Measured with Claude Code 2.1.353 and 2.1.354 (test/follow-default-e2e.test.ts).
//
// Only a session known to be on Default moves. A terminal: started here without a model, and no `/model` typed in it since
// that names one. A job: no `--model` among the flags Claude Code respawns it with, where it keeps a `/model` pick too.
// Anything that can't be told stays as it is.
import { open, readFile } from 'node:fs/promises'
import { join } from 'node:path'
import { answer, Refusal, type Exchange, type Route } from './http/kit.ts'

export const FOLLOW_PATH = '/api/engines/claude/follow-default'

export type FollowDeps = {
  isOn(): boolean
  setOn(on: boolean): void
  jobsDir: string
  /** The session as the server keeps it; null: not known. */
  session(id: string): { llm: string | null; transcriptPath: string | null; backendRef: string | null } | null
  isCodex(id: string): boolean
  /** The model it was started on or last set to here: null is Default, undefined is a session not started here. */
  startedOn(id: string): string | null | undefined
  sessionOfJob(job: string): string | null
  /** What Default stands for now, asked of the installed Claude Code: what to pass, and its model id where it could be told just now. */
  target(): Promise<{ value: string | null; llm: string | null }>
  /** Types the switch into a job's terminal, answering Claude Code's question Yes; throws the route's refusals. */
  switchJob(id: string, value: string | null): Promise<void>
  sleep(ms: number): Promise<void>
  log(...parts: unknown[]): void
}

/** How long a job that's busy with a dialog or unsent words is tried again, and how often. */
export const TRY_FOR_MS = 5 * 60_000
export const TRY_EVERY_MS = 5_000

const SET = /<local-command-stdout>\s*Set model to ([^\n<]*)/

/** The last model a `/model` set in the transcript at [path]: 'default', 'named', or null when none did (or it can't be read). */
export async function lastPick(path: string | null): Promise<'default' | 'named' | null> {
  if (!path) return null
  let last: 'default' | 'named' | null = null
  let file: Awaited<ReturnType<typeof open>> | null = null
  try {
    file = await open(path)
    for await (const line of file.readLines()) {
      if (!line.includes('local-command-stdout') || !line.includes('Set model to')) continue
      let o: any
      try { o = JSON.parse(line) } catch { continue }
      // A command's own record, never the same words quoted in a message or a tool's output.
      const text = o?.type === 'system' && o.subtype === 'local_command' ? o.content : o?.type === 'user' && typeof o.message?.content === 'string' ? o.message.content : null
      const said = typeof text === 'string' && text.trimStart().startsWith('<local-command-stdout>') ? SET.exec(text) : null
      if (said) last = /\(default\)/i.test(said[1]!) ? 'default' : 'named'
    }
  } catch {
    return 'named' // Unreadable: it can't be told, so it stays.
  } finally {
    await file?.close().catch(() => {})
  }
  return last
}

const bare = (llm: string | null) => (llm ?? '').replace(/\[1m\]$/i, '').toLowerCase()

export function openFollowDefault(deps: FollowDeps) {
  /** Terminals being restarted now, and the model each is to start on. */
  const restarting = new Map<string, string>()
  let line: Promise<void> = Promise.resolve()

  const onClaude = (id: string) => {
    const s = deps.session(id)
    return s && !deps.isCodex(id) && (s.backendRef === null || s.backendRef === 'anthropic') ? s : null
  }

  async function terminalOnDefault(id: string): Promise<boolean> {
    const s = onClaude(id)
    return !!s && deps.startedOn(id) === null && (await lastPick(s.transcriptPath)) !== 'named'
  }

  async function jobOnDefault(id: string, job: string): Promise<boolean> {
    if (!onClaude(id) || !/^[0-9a-z]+$/i.test(job)) return false
    try {
      const flags = JSON.parse(await readFile(join(deps.jobsDir, job, 'state.json'), 'utf8'))?.respawnFlags
      return Array.isArray(flags) && !flags.some((f) => typeof f === 'string' && /^--model(=|$)/.test(f))
    } catch {
      return false
    }
  }

  /** Restart a shared terminal ([restart]) and, when it's on Default, on what Default is now. */
  async function restartTerminal(id: string, restart: () => Promise<void>): Promise<void> {
    if (!deps.isOn() || !(await terminalOnDefault(id))) return restart()
    restarting.set(id, (await deps.target()).value ?? 'default')
    try {
      await restart()
    } finally {
      restarting.delete(id)
    }
  }

  /** The start of a terminal as asked for, with the model where it's one being restarted on Default. */
  function start<T extends { resume?: string | null; model?: string | null }>(o: T): T {
    const model = o.resume && !o.model ? restarting.get(o.resume) : undefined
    return model ? { ...o, model } : o
  }

  /** Respawn a job ([respawn]); one on Default is moved after, on its own, one job at a time: the answer doesn't wait for it. */
  async function respawnJob(job: string, respawn: () => Promise<{ ok: boolean; said: string }>): Promise<{ ok: boolean; said: string }> {
    const id = deps.isOn() ? deps.sessionOfJob(job) : null
    const moves = id !== null && (await jobOnDefault(id, job))
    const r = await respawn()
    if (r.ok && moves) line = line.then(() => move(id)).catch((e) => deps.log('follow default:', id.slice(0, 8), 'failed:', e?.message ?? e))
    return r
  }

  async function move(id: string): Promise<void> {
    const to = await deps.target()
    if (to.llm !== null && bare(deps.session(id)?.llm ?? null) === bare(to.llm)) return
    for (let waited = 0; ; waited += TRY_EVERY_MS) {
      if (!deps.session(id)) return
      try {
        await deps.switchJob(id, to.value)
        deps.log('follow default:', id.slice(0, 8), 'moved to', to.llm ?? to.value ?? 'default')
        return
      } catch (e) {
        // A dialog, an ask or unsent words at its prompt: again in a while. Anything else won't change by waiting.
        if ((e as { code?: string })?.code !== 'occupied' || waited >= TRY_FOR_MS) throw e
      }
      await deps.sleep(TRY_EVERY_MS)
    }
  }

  const route: Route = async (call: Exchange) => {
    if (call.path !== FOLLOW_PATH) return false
    if (call.method === 'PUT') {
      const body = (await call.body()) as { isOn?: unknown } | null
      if (typeof body?.isOn !== 'boolean') throw new Refusal(400, 'setting_wrong', 'That setting is either on or off.')
      deps.setOn(body.isOn)
    } else if (call.method !== 'GET') return false
    answer(call.res, 200, { isOn: deps.isOn() })
    return true
  }

  return { restartTerminal, start, respawnJob, route, idle: () => line }
}
