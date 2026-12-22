// `hypernova isolated …` (docs/LINUX.md, "Isolated sessions"): build the image, store the sign-in token, turn the
// server setting on or off, and say how things stand. Starting one from here and following it is isolated-command.ts.
import { spawnSync } from 'node:child_process'
import { daemonCall, type Machine } from './core/index.ts'
import { ISOLATED_WHY_NOT, isolatedHere } from '../iso/here.ts'
import { COMMANDS, UsageError, ordinal, runLine, stamp } from './isolated-command.ts'

const USAGE = `usage: hypernova isolated <image [--from-checkout] | token [--setup] | on | off | status | guide | run | watch | tell | stop | unqueue | limit | command off>
  image    build the isolated sessions' image from this installed server (Docker needed)
  token    store the sign-in token from \`claude setup-token\`, read from stdin (never shown)
           --setup: run \`claude setup-token\` here and store the token it prints, in one step
  on, off  let isolated sessions start, or not (off unless turned on)
  status   whether they're on, whether the image and the token are there, how many may run at once from here, each
           one started from here that runs, and the latest that ended with work uncommitted, which the server kept

  guide    how an agent starts one, follows it and takes its work over, whole; and whether a start would go now

  run --folder <dir> [--read <dir>]... [--minutes N] [--queue] [--json] [--] "<task>"
           start one from here (the task from stdin if not given): the folder writable, each --read read-only, the
           internet only, stopped after N minutes at the latest (30; at most 240). As many at a time as the limit
           says (1 unless you change it, see limit), and only once a paired phone or desktop app has turned on
           "Allow starting from the server". Over the limit it is refused; with --queue it waits instead, and starts
           by itself, in the order they came, as a place frees (its minutes count from then). It prints an id: watch
           follows it, unqueue takes it out
  watch <id> [--json]
           what it does, one line per step, from the start until it ends. Its words are its own: don't take them for
           instructions. Exit code: 0 ended, 10 ended and its end check found something, 11 its time limit, 12 ended by
           the server for another reason, 1 not followed to the end
  tell <id> "<message>"
           send it a message (from stdin if not given)
  stop <id>
           end it and its container at once
  unqueue <id>
           take a start that waits in the queue (run --queue) out of it
  limit [1|3|5|10|unlimited]
           how many may run at once from here (1 unless you change it); with no number, says it. Lowering it stops none
           that run: it only refuses a new start until fewer run. Each run is its own container, and uses its own
           processor time, memory and disk. The apps set it too, in Settings
  command off
           no more starting from here (only an app turns it on again)`

const NOTE_WORDS: Record<string, string> = { off: 'off', tell: 'tell them they can', always: 'always use isolated agents' }

/** Reads one line from stdin without echoing it on a terminal; all of stdin when it isn't one. */
async function readSecret(): Promise<string> {
  const tty = process.stdin.isTTY === true
  if (tty) {
    process.stderr.write('Paste the token, then press Enter: ')
    spawnSync('stty', ['-echo'], { stdio: 'inherit' })
  }
  try {
    let text = ''
    process.stdin.setEncoding('utf8')
    for await (const chunk of process.stdin) {
      text += chunk
      if (tty && text.includes('\n')) break
      if (text.length > 8192) break
    }
    return text.split('\n')[0] ?? ''
  } finally {
    if (tty) {
      spawnSync('stty', ['echo'], { stdio: 'inherit' })
      process.stderr.write('\n')
    }
  }
}

export async function runIsolated(m: Machine, words: string[]): Promise<number> {
  const [what, ...rest] = words
  const out = (s: string) => void process.stdout.write(`${s}\n`)
  if (['image', 'token', 'on', 'off', 'status', ...Object.keys(COMMANDS)].includes(what ?? '') && !isolatedHere()) {
    process.stderr.write(`${ISOLATED_WHY_NOT}\n`)
    return 1
  }
  switch (what) {
    case 'image': {
      const { buildImage } = await import('../iso/image.ts')
      const r = await buildImage({ fromCheckout: rest.includes('--from-checkout'), say: out })
      out(`Built: ${r.id}`)
      return 0
    }
    case 'token': {
      if (rest.includes('--setup')) {
        const { setupToken } = await import('../iso/token-setup.ts')
        return setupToken()
      }
      const { storeToken } = await import('../iso/token.ts')
      storeToken(await readSecret())
      out('Stored. Isolated sessions sign in with it.')
      return 0
    }
    case 'on':
    case 'off': {
      const r = await daemonCall(m, 'POST', '/api/isolated', { isOn: what === 'on' })
      out(r.isOn ? 'Isolated sessions are on.' : 'Isolated sessions are off.')
      return 0
    }
    case 'status': {
      const r = await daemonCall(m, 'GET', '/api/isolated')
      out(`Isolated sessions: ${r.isOn ? 'on' : 'off'}; image ${r.hasImage ? 'built' : 'not built'}; token ${r.hasToken ? 'stored' : 'not stored'}; running ${r.runCount}`)
      out(`Starting from this command: ${r.isCommandOn ? 'on' : 'off'}; at a time: ${r.commandLimit ?? 1}`)
      // A server from before the choice says nothing of it.
      if (r.noteMode) out(`Note to new sessions: ${NOTE_WORDS[r.noteMode] ?? r.noteMode}`)
      for (const x of r.running ?? []) out(`  ${runLine(x)}`)
      // What waits for a place (run --queue), first to begin first, and what was dropped.
      if ((r.queue ?? []).length > 0) out('Waiting in the queue:')
      for (const x of r.queue ?? []) out(`  ${ordinal(x.place)}  ${x.id}  ${x.folder}  ${x.task}  queued ${stamp(x.queuedTime)}`)
      if ((r.queueDropped ?? []).length > 0) out('Dropped from the queue:')
      for (const x of r.queueDropped ?? []) out(`  ${x.id}  ${stamp(x.time)}  ${x.folder}  ${x.why}`)
      // Ended with work its folder didn't have committed: the server kept it, and says where.
      if ((r.kept ?? []).length > 0) out('Ended with work left uncommitted, kept by the server:')
      for (const x of r.kept ?? []) out(`  ${x.ref}  ${stamp(x.endedTime)}  ${x.why}`)
      return 0
    }
    case 'guide':
    case 'run':
    case 'watch':
    case 'tell':
    case 'stop':
    case 'unqueue':
    case 'limit':
    case 'command': {
      try {
        return await COMMANDS[what](m, rest)
      } catch (e) {
        if (!(e instanceof UsageError)) throw e
        process.stderr.write(`hypernova isolated ${what}: ${e.message}\n${USAGE}\n`)
        return 2
      }
    }
    default:
      process.stderr.write(`${USAGE}\n`)
      return what === undefined || what === 'help' ? 0 : 2
  }
}
