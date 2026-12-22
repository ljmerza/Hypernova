// `hypernova isolated run`, `watch`, `tell`, `stop`, `unqueue` and `limit` (docs/LINUX.md; docs/PROTOCOL.md, "From the server's command"): start one
// isolated session from this computer, follow it, send it a message, end it. They only ask the server's local API
// (iso/command.ts), which holds every rule; `watch` writes one whole line per step, for a person or a program.
import { resolve } from 'node:path'
import { daemonCall, type Machine } from './core/index.ts'
import { ALWAYS_GUIDE, GUIDE, guideTop } from './isolated-guide.ts'

/** The most of a step's words on a plain line; --json has more (the server's own cut). */
const LINE_WORDS = 300
/** The same for what a dialog asks, which has to be read to be answered. */
const QUESTION_WORDS = 1200
/** What stands before each line of what it said last, where `watch`'s own lines have their time: it's the session's text, and may try to look like one. */
const BAR = '         | '
/** A start waits for its container: Docker's own limits, and some more. */
const START_MS = 5 * 60_000
const STOP_MS = 3 * 60_000
/** How long `tell` and `stop` wait for a session or a server that's still starting, and `watch` for a server that doesn't answer (a restart). */
const STARTING_MS = 60_000
const AWAY_MS = 90_000
const LOOK_MS = 1000

/** `watch`'s exit codes: how the session ended. */
export const EXIT = { closed: 0, found: 10, timeLimit: 11, byServer: 12 } as const

/** Words that don't fit a command: the caller prints the usage and exits 2. */
export class UsageError extends Error {}

const sleep = (ms: number): Promise<void> => new Promise((r) => setTimeout(r, ms))
const out = (line: string): void => void process.stdout.write(`${line}\n`)
const two = (n: number): string => `${n}`.padStart(2, '0')
const clock = (t: number): string => {
  const d = new Date(t)
  return `${two(d.getHours())}:${two(d.getMinutes())}`
}
const second = (t: number): string => `${clock(t)}:${two(new Date(t).getSeconds())}`
/** A day and a time, local: for what happened days ago. */
export const stamp = (t: number): string => `${new Date(t).getFullYear()}-${two(new Date(t).getMonth() + 1)}-${two(new Date(t).getDate())} ${clock(t)}`
const cut = (s: string, max = LINE_WORDS): string => {
  const chars = [...s]
  return chars.length > max ? `${chars.slice(0, max - 1).join('')}…` : s
}
const SESSION_ID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/
const codeOf = (e: unknown): unknown => (e as { code?: unknown } | null)?.code

async function stdinText(): Promise<string> {
  if (process.stdin.isTTY) process.stderr.write('Type it, then press Ctrl+D: ')
  let text = ''
  process.stdin.setEncoding('utf8')
  for await (const chunk of process.stdin) text += chunk
  return text
}

type Words = { flags: Map<string, string[]>; rest: string[] }
/** [known]: each flag and whether a value follows it. Everything after `--` is plain. */
function read(words: string[], known: Record<string, boolean>): Words {
  const flags = new Map<string, string[]>()
  const rest: string[] = []
  for (let i = 0; i < words.length; i++) {
    const w = words[i]
    if (w === '--') {
      rest.push(...words.slice(i + 1))
      break
    }
    if (!w.startsWith('-') || w === '-') {
      rest.push(w)
      continue
    }
    if (!Object.hasOwn(known, w)) throw new UsageError(`unknown option ${w}`)
    const had = flags.get(w) ?? []
    if (known[w]) {
      const v = words[++i]
      if (v === undefined || v === '--') throw new UsageError(`${w} needs a value`)
      flags.set(w, [...had, v])
    } else flags.set(w, had)
  }
  return { flags, rest }
}
const only = (w: Words, n: number): string[] => {
  if (w.rest.length !== n) throw new UsageError(w.rest.length < n ? 'something is missing' : 'too many words: put a task or a message in quotes')
  return w.rest
}

/** 1 as "1st", 2 as "2nd", 12 as "12th". */
export const ordinal = (n: number): string => `${n}${n % 100 >= 11 && n % 100 <= 13 ? 'th' : ({ 1: 'st', 2: 'nd', 3: 'rd' } as Record<number, string>)[n % 10] ?? 'th'}`

/** The one line that says what a session has: `status` and `run` print it. */
export const runLine = (r: any): string =>
  `${r.ref}  ${r.folder}${r.reads.length > 0 ? ` (reads ${r.reads.join(', ')})` : ''}, internet only, stops at ${clock(r.endBy)} at the latest`

/** The line that says what a start waiting in the queue has: it counts its minutes from when it starts. */
export const queuedLine = (r: any): string =>
  `${r.id}  ${r.folder}${r.reads.length > 0 ? ` (reads ${r.reads.join(', ')})` : ''}, internet only, ${r.minutes} minutes from when it starts`

async function run(m: Machine, words: string[]): Promise<number> {
  const w = read(words, { '--folder': true, '--read': true, '--minutes': true, '--json': false, '--queue': false })
  const folders = w.flags.get('--folder') ?? []
  if (folders.length !== 1) throw new UsageError('run needs one --folder')
  const given = w.flags.get('--minutes') ?? []
  if (given.length > 1 || given.some((v) => !/^\d{1,3}$/.test(v) || Number(v) < 1 || Number(v) > 240)) throw new UsageError('--minutes is a whole number from 1 to 240')
  if (w.rest.length > 1) only(w, 1)
  const task = w.rest[0] ?? (await stdinText())
  // Typed by a Claude Code session, whose shell says which: the server keeps it beside the new one, as a label.
  const startedBy = process.env.CLAUDE_CODE_SESSION_ID ?? ''
  const r = await daemonCall(m, 'POST', '/api/isolated/runs', {
    ...(SESSION_ID.test(startedBy) ? { startedBy } : {}),
    folder: resolve(folders[0]), reads: (w.flags.get('--read') ?? []).map((p) => resolve(p)), task, ...(given[0] ? { minutes: Number(given[0]) } : {}),
    ...(w.flags.has('--queue') ? { queue: true } : {}),
  }, START_MS)
  if (w.flags.has('--json')) out(JSON.stringify(r))
  else if (r.isQueued) {
    out(`Queued, ${ordinal(r.place)}: ${queuedLine(r)}`)
    out(`It starts by itself when a place is free. Follow it with: hypernova isolated watch ${r.id}`)
    out(`Take it out of the queue with: hypernova isolated unqueue ${r.id}`)
  } else {
    out(`Started ${runLine(r)}`)
    out(`Follow it with: hypernova isolated watch ${r.ref}`)
  }
  return 0
}

/** Every thing an end check found, one line each. */
function findings(checks: any[]): string[] {
  const list: string[] = []
  for (const d of checks.flatMap((c) => c.directories ?? [])) {
    for (const q of d.quarantined) list.push(`set aside ${q.location} (${q.edit})`)
    for (const p of d.stripped) list.push(`setuid bit taken off ${p}`)
    for (const c of d.claudeMdChanges) list.push(`${c.location} ${c.edit}`)
    for (const c of d.watchedChanges) list.push(`look at ${c.location} (${c.edit})`)
    for (const p of d.outsideLinks) list.push(`look at ${p} (a link leading outside)`)
    for (const p of d.specials) list.push(`look at ${p} (not an ordinary file)`)
    if (d.isCut) list.push('the folder was too big to check whole')
  }
  return list
}

/** What `watch` says it waits for; the guide (isolated-guide.ts) says what to do at each. */
export const WAITING: Record<string, string> = {
  message: 'its turn is done: tell it something, or stop it',
  answer: 'it has a question that only an app can answer',
}

async function watch(m: Machine, words: string[]): Promise<number> {
  const w = read(words, { '--json': false })
  let id = only(w, 1)[0]
  const json = w.flags.has('--json')
  // A reader that went away (a pipe closed) ends the watching, not the session.
  process.stdout.on('error', () => process.exit(0))
  const say = (step: string, time: number, text: string, more: Record<string, unknown>, max?: number): void =>
    out(json ? JSON.stringify({ step, time, ...more }) : `${second(time)} ${step.padEnd(8)} ${cut(text, max)}`)
  /** What it waits for: a dialog's question, then a line per choice. */
  const sayWaiting = (r: any): void => {
    const now = Date.now()
    if (json || !r.menu) return say('waiting', now, WAITING[r.waiting] ?? r.waiting, { for: r.waiting, ...(r.menu ? { menu: r.menu } : {}) })
    say('waiting', now, `it asks: ${r.menu.question}`, {}, QUESTION_WORDS)
    r.menu.choices.forEach((c: any, i: number) =>
      say('waiting', now, `${i + 1}. ${c.isTicked === undefined ? '' : c.isTicked ? '[x] ' : '[ ] '}${c.caption}${c.detail ? ` (${c.detail})` : ''}`, {}))
    // One of Claude Code's own one-time questions (iso/notice.ts): not the task's, and what the server does about it.
    if (r.menu.isOneTime) {
      say('waiting', now, 'it is waiting on a one-time question of Claude Code’s, not on a question of the task', {})
      say('waiting', now, r.menu.answer && typeof r.menu.answersAt === 'number'
        ? `if nobody answers by ${clock(r.menu.answersAt)} the server answers it: ${r.menu.answer.number}. ${r.menu.answer.caption}, the choice that keeps things as they are`
        : 'the server can’t tell which choice keeps things as they are, so it won’t answer it: answer it, or stop the run', {})
    }
    say('waiting', now, `answer with hypernova isolated tell ${id} <number>, or in an app`, {})
  }
  /** All of what it said last in a turn that's done, held until that was said (or something came after it). */
  let report: any = null
  const sayReport = (): void => {
    const s = report
    report = null
    // One that its own line showed whole isn't said twice.
    if (!s || (!json && s.lines.length === 1 && [...s.lines[0]].length <= LINE_WORDS)) return
    const { key, step, time, ...more } = s
    const length = [...s.lines.join('\n')].length
    say(step, time, s.isCut ? `what it said last, in its own words, cut after ${length} characters:` : 'all of what it said last, in its own words:', json ? { key, ...more } : more)
    if (!json) out(s.lines.map((l: string) => `${BAR}${l}`.trimEnd()).join('\n'))
  }
  const seen = new Set<string>()
  let after = 0
  let journal = ''
  let first = true
  let waiting: string | null = null
  let awaySince: number | null = null
  let place = 0
  for (;;) {
    let r: any
    try {
      r = await daemonCall(m, 'GET', `/api/isolated/runs/${encodeURIComponent(id)}/steps?after=${after}&journal=${encodeURIComponent(journal)}`, undefined, 30_000)
    } catch (e) {
      if (codeOf(e) !== 'not_running' || first) throw e
      awaySince ??= Date.now()
      if (Date.now() - awaySince > AWAY_MS) throw e
      await sleep(LOOK_MS)
      continue
    }
    awaySince = null
    // One that waits in the queue (iso/queue.ts): its place, then the session it becomes, or why it never began.
    if (r.queued !== undefined) {
      if (r.queued) {
        if (r.queued.place !== place) {
          place = r.queued.place
          say('queued', Date.now(), `waiting for a place: ${ordinal(place)} in the queue, in ${r.queued.folder}; it starts by itself`, { place })
        }
        await sleep(LOOK_MS)
        continue
      }
      if (r.startedAs) {
        say('queued', Date.now(), `it left the queue and started as ${r.startedAs}`, { ref: r.startedAs })
        id = r.startedAs
        after = 0
        journal = ''
        continue
      }
      say('ended', r.dropped.time, r.dropped.why, { cause: 'dropped', why: r.dropped.why })
      await new Promise((r) => process.stdout.write('', r))
      return EXIT.byServer
    }
    if (first) say('started', r.session.startedTime, runLine(r.session), r.session)
    first = false
    for (const s of r.steps) {
      if (seen.has(s.key)) continue
      seen.add(s.key)
      waiting = null
      sayReport()
      if (s.step === 'report') {
        report = s
        continue
      }
      const { key, step, time, ...more } = s
      const who = `${s.helper ? `(helper ${s.helper}) ` : ''}${s.tool ?? ''}`
      say(step, time, s.tool === undefined ? `${who}${s.content}` : s.content ? `${who}: ${s.content}` : who, json ? { key, ...more } : more)
    }
    journal = r.journal
    after = r.next
    const now = r.waiting && JSON.stringify([r.waiting, r.menu])
    if (now !== waiting && !r.isMore) {
      if (now) {
        sayWaiting(r)
        sayReport()
      }
      waiting = now
    }
    if (r.ended) {
      sayReport()
      const { time, cause, why, checks } = r.ended
      const kept: any[] = r.ended.kept ?? []
      const found = findings(checks)
      say('ended', time, why, { cause, why, ...(json ? { kept } : {}) })
      if (json) say('checks', time, '', { found, checks })
      else {
        for (const f of found.length > 0 ? found : [checks.length > 0 ? 'nothing found' : 'none ran']) say('checks', time, f, {})
        // What the server kept is in the "ended" line; each commit, and what the patch lacks, follow it.
        for (const line of kept.flatMap((k) => k.details ?? [])) say('kept', time, line, {})
      }
      // The process exits after this: what a slow reader hasn't taken yet would be lost with it.
      await new Promise((r) => process.stdout.write('', r))
      return cause === 'time_limit' ? EXIT.timeLimit : cause !== 'closed' ? EXIT.byServer : found.length > 0 ? EXIT.found : EXIT.closed
    }
    if (!r.isMore) await sleep(LOOK_MS)
  }
}

/** [call], again each second while the session, or the server, is still starting. */
async function onceStarted(call: () => Promise<any>): Promise<any> {
  const until = Date.now() + STARTING_MS
  for (;;) {
    try {
      return await call()
    } catch (e) {
      if (codeOf(e) !== 'isolated_run_starting' || Date.now() > until) throw e
      await sleep(LOOK_MS)
    }
  }
}

async function tell(m: Machine, words: string[]): Promise<number> {
  const w = read(words, {})
  if (w.rest.length !== 1) only(w, 2)
  const [id, given] = w.rest
  const content = given ?? (await stdinText())
  const r = await onceStarted(() => daemonCall(m, 'POST', `/api/isolated/runs/${encodeURIComponent(id)}/tell`, { content }, 60_000))
  out(r.isAnswer ? 'Answered.' : r.isQueued ? 'Sent. It’s still working, and takes it at its next step.' : 'Sent.')
  return 0
}

/** `hypernova isolated unqueue <id>`: takes a start out of the queue, before it begins. */
async function unqueue(m: Machine, words: string[]): Promise<number> {
  const id = only(read(words, {}), 1)[0]
  await daemonCall(m, 'POST', `/api/isolated/runs/${encodeURIComponent(id)}/unqueue`, {}, 30_000)
  out('Removed from the queue.')
  return 0
}

async function stop(m: Machine, words: string[]): Promise<number> {
  const id = only(read(words, {}), 1)[0]
  await onceStarted(() => daemonCall(m, 'POST', `/api/isolated/runs/${encodeURIComponent(id)}/stop`, {}, STOP_MS))
  out('Stopped. Its container is gone.')
  return 0
}

/** `hypernova isolated command off`: from here it can only be turned off; the server refuses `on` and says where. */
async function command(m: Machine, words: string[]): Promise<number> {
  const what = only(read(words, {}), 1)[0]
  if (what !== 'on' && what !== 'off') throw new UsageError('command is on or off')
  await daemonCall(m, 'POST', '/api/isolated/command', { isOn: what === 'on' })
  out('Starting isolated sessions from the server’s own command is off.')
  return 0
}

/** What the limit and how many run now are, in a line or two for a person: `limit` says it. */
export function limitLines(status: any): string[] {
  const limit = status?.commandLimit ?? 1
  const lines = [`Isolated sessions at once from this command: ${limit}`]
  const running = (status?.running ?? []).length
  if (limit !== 'unlimited' && running > limit) {
    lines.push(`${running} run now, more than that: none is stopped, and no new start goes until fewer than ${limit} run.`)
  }
  return lines
}

const LIMITS = ['1', '3', '5', '10', 'unlimited']

/** `hypernova isolated limit [1|3|5|10|unlimited]`: how many `run` may have going at once; says it when given nothing. */
async function limit(m: Machine, words: string[]): Promise<number> {
  const w = read(words, {}).rest
  if (w.length > 1) throw new UsageError('too many words: the limit is one of 1, 3, 5, 10 or unlimited')
  if (w[0] !== undefined && !LIMITS.includes(w[0])) throw new UsageError('the limit is 1, 3, 5, 10 or unlimited')
  const status = w[0] === undefined ? await daemonCall(m, 'GET', '/api/isolated') : await daemonCall(m, 'POST', '/api/isolated/limit', { limit: w[0] === 'unlimited' ? 'unlimited' : Number(w[0]) })
  for (const line of limitLines(status)) out(line)
  return 0
}

/** `hypernova isolated guide`: the whole way, for an agent to read. It's there whatever the settings say, and says at its top whether a start would go. */
async function guide(m: Machine, words: string[]): Promise<number> {
  only(read(words, {}), 0)
  const status = await daemonCall(m, 'GET', '/api/isolated', undefined, 5000).catch(() => null)
  // The owner's yes only while it is in force: with starting from the server off, or no answer, the guide asks.
  const always = status?.noteMode === 'always' && status.isCommandOn === true
  out(`${guideTop(status)}\n\n${always ? ALWAYS_GUIDE : GUIDE}`)
  return 0
}

export const COMMANDS: Record<string, (m: Machine, words: string[]) => Promise<number>> = { run, watch, tell, stop, unqueue, command, limit, guide }
