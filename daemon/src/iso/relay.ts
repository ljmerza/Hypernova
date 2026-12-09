// What a holder runs for an isolated session, as `claude` (the run's bin/claude): waits until the run's container
// is ready, then runs Claude Code in it with `docker exec -it` as the session's user, in a terminal of its own.
// Everything typed is passed on but the NUL byte, Docker's detach key here (so nothing typed can leave Claude
// Code running detached); the window's size follows. The sign-in token is read here, from the server's 0600 file,
// and handed to docker by its variable's name only, never on a command line.
//   relay.ts <run folder> <Claude Code's arguments...>
import { readFileSync, existsSync } from 'node:fs'
import { createRequire } from 'node:module'
import { join } from 'node:path'
import { execArgs, withoutDetach } from './container.ts'
import { readToken } from './token.ts'

type Pty = { onData(f: (d: string) => void): void; onExit(f: (e: { exitCode: number }) => void): void; write(d: string | Buffer): void; resize(c: number, r: number): void }
type PtyModule = { spawn(file: string, args: string[], o: Record<string, unknown>): Pty }

const [runDir, ...args] = process.argv.slice(2)
const say = (s: string): void => void process.stderr.write(`${s}\r\n`)

async function waitReady(): Promise<boolean> {
  const until = Date.now() + 180_000
  let told = false
  while (Date.now() < until) {
    if (existsSync(join(runDir, 'ready'))) return true
    if (existsSync(join(runDir, 'failed'))) {
      say(`The isolated session couldn’t start: ${readFileSync(join(runDir, 'failed'), 'utf8').trim()}`)
      return false
    }
    if (!told && Date.now() > until - 175_000) {
      say('Starting the isolated session…')
      told = true
    }
    await new Promise((r) => setTimeout(r, 100))
  }
  say('The isolated session didn’t start in time.')
  return false
}

async function main(): Promise<void> {
  if (!runDir) process.exit(2)
  if (!(await waitReady())) process.exit(1)
  const r = JSON.parse(readFileSync(join(runDir, 'relay.json'), 'utf8')) as { name: string; uid: number; gid: number; cwd: string; home: string; program: string; tokenFile: string }
  const env: Record<string, string> = {}
  for (const [k, v] of Object.entries(process.env)) if (typeof v === 'string') env[k] = v
  const names = (process.env.HN_ISO_ENV_NAMES ?? '').split(',').filter((n) => /^[A-Z_][A-Z0-9_]*$/.test(n))
  const token = typeof r.tokenFile === 'string' ? readToken(r.tokenFile) : null
  if (!token) say('No sign-in token is stored for isolated sessions: hypernova isolated token --setup.')
  if (token) {
    env[token.name] = token.value
    names.push(token.name)
  }
  delete env.HN_ISO_ENV_NAMES
  const pty = createRequire(import.meta.url)('node-pty') as PtyModule
  const cols = process.stdout.columns || 100
  const rows = process.stdout.rows || 34
  const child = pty.spawn('docker', execArgs({ name: r.name, uid: r.uid, gid: r.gid, cwd: r.cwd, home: r.home, envNames: [...new Set(names)], program: r.program, args }), {
    name: process.env.TERM || 'xterm-256color', cols, rows, cwd: '/', env,
  })
  if (process.stdin.isTTY) process.stdin.setRawMode(true)
  process.stdin.on('data', (d: Buffer) => {
    const clean = withoutDetach(d)
    if (clean.length > 0) child.write(clean)
  })
  process.stdout.on('resize', () => child.resize(process.stdout.columns || cols, process.stdout.rows || rows))
  child.onData((d) => process.stdout.write(d))
  child.onExit(({ exitCode }) => {
    if (process.stdin.isTTY) process.stdin.setRawMode(false)
    process.exit(exitCode)
  })
}

void main()
