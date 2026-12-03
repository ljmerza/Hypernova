import { dbg, dbgProc, exitOf } from './debug-log.ts'
import { execFile } from 'node:child_process'
import { open, type FileHandle } from 'node:fs/promises'
import { locateClaude, log, clipText } from './util.ts'
import { storeSettings, settings } from './store.ts'
import { applyAgentList, type AgentJob } from './hub.ts'
import { deaths } from './job-deaths.ts'

/**
 * Settings → Claude Code → Sessions in claude agents (`POST /v1/claude {agents}`), or `hypernova
 * setup` through `/local/settings`: saved, and taken at once, without a restart. Every poll reads
 * the setting (this list each 5 s, Claude Code's registry every 2 s), so on, the jobs are read now;
 * off, they are passed over from the registry's next look, as before it was ever on.
 */
export function setClaudeAgents(on: boolean): boolean {
  if (settings.claudeAgents === on) return on
  settings.claudeAgents = on
  storeSettings()
  log('claude agents:', on ? 'on' : 'off')
  if (on) pollClaudeAgents()
  return on
}

/**
 * `claude agents` as its own list shows it (settings.claudeAgents): `claude agents --json --all`,
 * every background job with its state there, finished ones included. About 0.2 s of one core a
 * read; one read at a time, and a list that doesn't come leaves the last one standing.
 */
let reading = false
let lastError = ''

export function pollClaudeAgents(): void {
  if (settings.claudeAgents !== true || reading) return
  const file = locateClaude()
  if (!file) return
  reading = true
  const polled = dbgProc(file, ['agents', '--json', '--all'])
  execFile(file, ['agents', '--json', '--all'], { timeout: 15_000, maxBuffer: 8 * 1024 * 1024 }, (e, out) => {
    polled(exitOf(e))
    reading = false
    const list = e ? null : parseAgentList(out)
    if (!list) {
      const why = clipText(String(e?.message ?? out), 200) ?? ''
      if (why !== lastError) log('claude agents --json --all gave no list:', why)
      lastError = why
      return
    }
    lastError = ''
    applyAgentList(list)
  })
}

/** The background jobs in `claude agents --json --all`'s answer; null when it isn't one. */
export function parseAgentList(out: string): AgentJob[] | null {
  let a: unknown
  try {
    a = JSON.parse(out)
  } catch {
    return null
  }
  if (!Array.isArray(a)) return null
  return a.filter((o) => o && o.kind === 'background' && typeof o.id === 'string' && typeof o.sessionId === 'string' && typeof o.cwd === 'string')
}

/**
 * Whether session's transcript [path] has ever run as a `claude agents` job. `agentJob` only lasts
 * while `claude agents` lists it, and this outlives `claude rm` and a restart: Claude Code stamps
 * `sessionKind: "bg"` on each message a job writes. As seen on 2.1.316, undocumented: a plain terminal
 * stamps nothing, a job resumed in one keeps its old lines' stamps, a `--fork-session` copy has none.
 * Read as JSON, so the same words in a message or a tool's input don't count. Each line until one
 * says so, from what can be megabytes of pasted pictures, so only when it's written in. A file that
 * can't be read, or a Claude Code that no longer stamps, reads as no job: a shared terminal, as ever.
 */
export async function ranAsJob(path: string): Promise<boolean> {
  let file: FileHandle | null = null
  try {
    file = await open(path)
    for await (const line of file.readLines()) {
      if (!line.includes('"sessionKind"')) continue
      try {
        if (JSON.parse(line)?.sessionKind === 'bg') return true
      } catch {}
    }
  } catch {
    // Unreadable: no job.
  } finally {
    await file?.close().catch(() => {})
  }
  return false
}

/**
 * `claude stop <job>`, `claude rm <job>` or `claude respawn <job>` (the Home card's menu; respawn
 * restarts it on the installed Claude Code): whether it worked, and Claude Code's own words either
 * way (`rm` refuses a worktree with unpushed work, and says so).
 */
export function agentJobCommand(verb: 'stop' | 'rm' | 'respawn', job: string): Promise<{ ok: boolean; said: string }> {
  const file = locateClaude()
  if (!file) return Promise.resolve({ ok: false, said: 'Claude Code isn’t installed on this computer.' })
  // The owner's doing: however the job ends now, it didn't die (job-deaths.ts).
  deaths.ownerActed(job)
  return new Promise((done) =>
    execFile(file, [verb, job], { timeout: 30_000 }, (e, out, err) => {
      dbg('proc', 'exit', { bin: 'claude', sub: verb, job, exit: exitOf(e) })
      const said = clipText(`${out}\n${err}`.trim(), 400) ?? ''
      log(`claude ${verb}`, job, e ? 'failed:' : 'done:', said)
      done({ ok: !e, said })
    }),
  )
}
