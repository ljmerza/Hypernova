// `hypernova accounts list | save <name> | switch <name> | main <name> | rename <name> <new> | remove <name>` (docs/LINUX.md,
// "Saved accounts"): the owner's own way to the saved sign-ins of Claude Code and Codex on this server. It only asks the local API
// (logins/route.ts) with the admin token, which holds every rule; it never reads a sign-in file or shows a token. A switch is asked
// about first, in the server's words.
import { createInterface } from 'node:readline'
import { DaemonCallError, daemonCall, type Machine } from './core/index.ts'

const USAGE = `usage: hypernova accounts <list | save <name> | switch <name> | main <name> | rename <name> <new name> | remove <name>> [--engine claude|codex]
  list [--json]         the saved accounts of each agent here: its name, which is main, which is live, and the live
                        sign-in when it isn't saved yet
  save <name>           save the sign-in that is live now under that name (sign in to the other account the usual way
                        first, then save that one too). The first one saved is the main one
  switch <name>         make that account the live sign-in of the agent. It asks first, saying how many sessions run and
                        that none is stopped (--yes: don't ask). switch --main: the main one
  main <name>           mark that account as the main one
  rename <name> <new>   give it another name
  remove <name>         forget a saved account (not the live one, and not the main one while others are saved)
  --engine claude|codex Claude Code (the default) or Codex`

/** Words that don't fit the command: the caller prints the usage and exits 2. */
class Usage extends Error {}

export type AccountsIo = {
  out: (line: string) => void
  err: (line: string) => void
  /** Asks a yes or no on a terminal; null: there is no one to ask. */
  ask: ((question: string) => Promise<boolean>) | null
}

const ENGINE_WORD: Record<string, string> = { claude: 'Claude Code', codex: 'Codex' }
const word = (engine: string): string => ENGINE_WORD[engine] ?? engine

type Wire = {
  engine: string
  available: boolean
  why: string | null
  running: number
  live: { state: string; id: string | null; email: string | null }
  accounts: { id: string; name: string; email: string | null; main: boolean; live: boolean }[]
}

function lines(engines: Wire[]): string[] {
  const out: string[] = []
  for (const e of engines) {
    out.push(`${word(e.engine)}${e.running > 0 ? ` (${e.running} running)` : ''}`)
    if (!e.available) out.push(`  not available here: ${e.why ?? ''}`)
    if (e.accounts.length === 0) out.push('  none saved')
    const width = Math.max(0, ...e.accounts.map((a) => a.name.length))
    for (const a of e.accounts) {
      const marks = [a.main ? 'main' : '', a.live ? 'live' : ''].filter(Boolean).join(', ')
      out.push(`  ${a.name.padEnd(width)}  ${marks.padEnd(10)} ${a.email ?? ''}`.trimEnd())
    }
    if (e.available) {
      const l = e.live
      if (l.state === 'unsaved') out.push(`  live: not saved yet (${l.email ?? 'no email'}). Save it: hypernova accounts save <name>`)
      else if (l.state === 'none') out.push('  live: not signed in')
      else if (l.state === 'unknown') out.push('  live: signed in, but its files don’t say which account, so it can’t be saved or replaced')
      else if (l.state === 'unreadable') out.push('  live: its sign-in file can’t be read')
    }
  }
  return out
}

type Parsed = { flags: Map<string, string | true>; rest: string[] }
function parse(words: string[], known: Record<string, boolean>): Parsed {
  const flags = new Map<string, string | true>()
  const rest: string[] = []
  for (let i = 0; i < words.length; i++) {
    const w = words[i]!
    if (w === '--') {
      rest.push(...words.slice(i + 1))
      break
    }
    if (!w.startsWith('--')) {
      rest.push(w)
      continue
    }
    if (!Object.hasOwn(known, w)) throw new Usage(`unknown option ${w}`)
    if (known[w]) {
      const v = words[++i]
      if (v === undefined) throw new Usage(`${w} needs a value`)
      flags.set(w, v)
    } else flags.set(w, true)
  }
  return { flags, rest }
}

export async function runAccounts(m: Machine, words: string[], io: AccountsIo): Promise<number> {
  try {
    return await run(m, words, io)
  } catch (e) {
    if (e instanceof Usage) {
      io.err(`hypernova accounts: ${e.message}`)
      io.err(USAGE)
      return 2
    }
    if (e instanceof DaemonCallError) {
      io.err(e.message)
      return 1
    }
    throw e
  }
}

async function run(m: Machine, words: string[], io: AccountsIo): Promise<number> {
  const [what, ...tail] = words
  if (what === undefined) throw new Usage('what to do? list, save, switch, main, rename or remove')
  const known: Record<string, boolean> = what === 'list' ? { '--engine': true, '--json': false } : what === 'switch' ? { '--engine': true, '--yes': false, '--main': false } : { '--engine': true }
  if (!['list', 'save', 'switch', 'main', 'rename', 'remove'].includes(what)) throw new Usage(`unknown command ${what}`)
  const { flags, rest } = parse(tail, known)
  const given = flags.get('--engine')
  if (given !== undefined && given !== 'claude' && given !== 'codex') throw new Usage('--engine is claude or codex')
  const engine = given === undefined ? 'claude' : given
  const need = (n: number): string[] => {
    if (rest.length !== n) throw new Usage(rest.length < n ? 'something is missing' : 'too many words: put a name with spaces in quotes')
    return rest
  }
  const post = (action: string, body: object) => daemonCall(m, 'POST', `/api/accounts/${engine}/${action}`, body, 30_000)

  switch (what) {
    case 'list': {
      need(0)
      const got = await daemonCall(m, 'GET', '/api/accounts')
      if (flags.get('--json') === true) io.out(JSON.stringify(got, null, 2))
      else for (const l of lines(got.engines as Wire[])) io.out(l)
      return 0
    }
    case 'save': {
      const [name] = need(1)
      const got = await post('save', { name })
      const mine = (got.engines as Wire[]).find((e) => e.engine === engine)?.accounts.find((a) => a.name.toLowerCase() === name!.trim().toLowerCase())
      io.out(`Saved ${word(engine)}’s live sign-in as “${mine?.name ?? name}”${mine?.main ? ' (main)' : ''}.`)
      return 0
    }
    case 'switch': {
      const body: Record<string, unknown> = flags.get('--main') === true ? (need(0), { main: true }) : { account: need(1)[0] }
      let got: any
      try {
        got = await post('switch', body)
      } catch (e) {
        if (!(e instanceof DaemonCallError) || e.code !== 'confirm_needed') throw e
        // The server's own words: who, how many sessions run, and that none is stopped.
        io.out(e.message)
        if (flags.get('--yes') !== true) {
          if (io.ask === null) {
            io.err('Nothing was changed. Run it again with --yes to go ahead.')
            return 1
          }
          if (!(await io.ask('Switch? [y/N] '))) {
            io.err('Nothing was changed.')
            return 1
          }
        }
        got = await post('switch', { ...body, sure: true })
      }
      const now = (got.engines as Wire[]).find((e) => e.engine === engine)?.accounts.find((a) => a.live)
      io.out(got.did === 'already' ? `${word(engine)} is already signed in as “${now?.name ?? ''}”. Its saved copy is up to date.` : `Switched ${word(engine)} to “${now?.name ?? ''}”.`)
      return 0
    }
    case 'main': {
      const [name] = need(1)
      await post('main', { account: name })
      io.out(`“${name}” is the main ${word(engine)} account.`)
      return 0
    }
    case 'rename': {
      const [name, to] = need(2)
      await post('rename', { account: name, name: to })
      io.out(`Renamed “${name}” to “${to!.trim()}”.`)
      return 0
    }
    default: {
      const [name] = need(1)
      await post('remove', { account: name })
      io.out(`Removed “${name}”. Its saved sign-in is gone from this server.`)
      return 0
    }
  }
}

/** The command as the shell runs it: the terminal's own streams, and a question only when stdin is a terminal. */
export function terminalIo(): AccountsIo {
  return {
    out: (s) => void process.stdout.write(`${s}\n`),
    err: (s) => void process.stderr.write(`${s}\n`),
    ask: process.stdin.isTTY
      ? (q) =>
          new Promise((resolve) => {
            const rl = createInterface({ input: process.stdin, output: process.stderr })
            rl.question(q, (a) => {
              rl.close()
              resolve(/^y(es)?$/i.test(a.trim()))
            })
          })
      : null,
  }
}
