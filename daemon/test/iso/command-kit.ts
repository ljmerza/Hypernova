// The world of the tests of `hypernova isolated run` and the rest (command*.test.ts): a server with a paired phone, its
// folders, an image and a sign-in on record, a stand-in for Docker that can't reach the real one (standin-docker.mjs),
// and the command itself run as a person would.
import { execFile, spawn } from 'node:child_process'
import { chmodSync, copyFileSync, existsSync, mkdirSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs'
import { delimiter, join } from 'node:path'
import { callDaemon, type Got } from '../helpers/e2e.ts'
import { endRecorded, standInClaude, throwaway, until, type Place } from '../helpers/kit.ts'
import type { DockerRun } from '../../src/iso/container.ts'

export const LINUX_ONLY = process.platform !== 'linux' && 'isolated sessions run on a Linux server only'
/** What the sign-in is here: it must never be seen again. */
export const TOKEN = 'standin-sign-in-value-000111222'
export const SETTINGS = { isolatedHomeAddresses: ['203.0.113.9'] }

export type World = {
  place: Place
  proj: string
  ref: string
  docker: string
  run: DockerRun
  /** Every call to the stand-in so far, as its arguments. */
  calls: () => string[][]
  /** The `docker run` of each session's container. */
  started: () => string[][]
  scenario: (steps: object[]) => void
  containers: () => string[]
  volumes: () => string[]
  /** The folders of the runs there are on the server. */
  runFolders: () => string[]
  /** Holds the stand-in's [what] (`volume`, `run`, `ready`, `firewall`) at its next call: [held] once it waits, then [go]. */
  hold: (what: string) => { held: () => Promise<unknown>; go: () => void }
  /** What the server answered the stand-in Claude Code's hooks. */
  replies: () => { tool: string; status: number; text: string; ms: number }[]
}

/** Call at the top of a test file, before any server module is loaded. */
export async function isolatedWorld(prefix: string): Promise<World> {
  const place = await throwaway(prefix, {
    clean: true, quiet: true, ports: true, make: ['support/iso', 'home/proj/src', 'home/ref', 'home/other', 'home/.ssh', 'docker'],
    env: { HYPERNOVA_ISO_FLOOR_MB: '1', HYPERNOVA_NO_DEV_APK: '1' },
  })
  const docker = place.at('docker', 'docker')
  copyFileSync(join(import.meta.dirname, 'standin-docker.mjs'), docker)
  chmodSync(docker, 0o755)
  // The stand-in is an ES module with no extension.
  writeFileSync(place.at('docker', 'package.json'), '{"type":"module"}\n')
  process.env.PATH = `${place.at('docker')}${delimiter}${process.env.PATH}`
  standInClaude(place)
  writeFileSync(join(place.support, 'settings.json'), JSON.stringify(SETTINGS))
  writeFileSync(join(place.support, 'iso', 'image.json'), JSON.stringify({ id: `sha256:${'a'.repeat(64)}`, builtTime: 1, from: '/opt/server' }))
  writeFileSync(join(place.support, 'iso', 'token'), JSON.stringify({ name: 'ANTHROPIC_AUTH_TOKEN', value: TOKEN }), { mode: 0o600 })
  const calls = (): string[][] => (existsSync(place.at('docker', 'calls.jsonl'))
    ? readFileSync(place.at('docker', 'calls.jsonl'), 'utf8').split('\n').filter(Boolean).map((l) => JSON.parse(l)) : [])
  return {
    place, docker, calls,
    proj: join(place.home, 'proj'),
    ref: join(place.home, 'ref'),
    run: (args, o = {}) => new Promise((resolve) => {
      execFile(docker, args, { timeout: o.timeoutMs ?? 60_000 }, (e, stdout, stderr) => resolve({ code: e ? (typeof e.code === 'number' ? e.code : 1) : 0, stdout, stderr }))
    }),
    started: () => calls().filter((c) => c[0] === 'run' && c.includes('-d')),
    scenario: (steps) => writeFileSync(place.at('docker', 'scenario.json'), JSON.stringify(steps)),
    volumes: () => (existsSync(place.at('docker', 'volumes')) ? readdirSync(place.at('docker', 'volumes')) : []),
    runFolders: () => (existsSync(join(place.support, 'iso', 'runs')) ? readdirSync(join(place.support, 'iso', 'runs')) : []),
    hold: (what) => {
      rmSync(place.at('docker', `held-${what}`), { force: true })
      writeFileSync(place.at('docker', `hold-${what}`), '')
      return { held: () => until(`Docker to wait at ${what}`, () => existsSync(place.at('docker', `held-${what}`))), go: () => rmSync(place.at('docker', `hold-${what}`), { force: true }) }
    },
    replies: () => (existsSync(place.at('docker', 'replies.jsonl'))
      ? readFileSync(place.at('docker', 'replies.jsonl'), 'utf8').split('\n').filter(Boolean).map((l) => JSON.parse(l)) : []),
    containers: () => (existsSync(place.at('docker', 'containers')) ? readdirSync(place.at('docker', 'containers')) : []),
  }
}

/** Ends what a test left: the terminals' holders, then the stand-in containers (their Claude Code quits with them). */
export async function clearWorld(w: World): Promise<void> {
  endRecorded([join(w.place.support, 'terms')])
  rmSync(w.place.at('docker', 'containers'), { recursive: true, force: true })
  mkdirSync(w.place.at('docker', 'containers'), { recursive: true })
  // Time for both to be gone, so nothing writes into the folder once it's removed.
  await new Promise((r) => setTimeout(r, 500))
}

export const adminToken = (w: World): string => readFileSync(join(w.place.support, 'admin-token'), 'utf8').trim()
/** A call of the local API as the command makes it. */
export const asAdmin = (w: World) => (method: string, path: string, body?: unknown): Promise<Got> => callDaemon(w.place.local!, adminToken(w), method, path, body)

const CLI = join(import.meta.dirname, '..', '..', 'src', 'cli', 'hypernova.ts')
export type Ran = { code: number | null; out: string; err: string; chunks: string[] }

/** Runs `hypernova isolated …` in a process of its own, against this world's server. */
export function hypernova(w: World, words: string[], o: { input?: string; cwd?: string; onOut?: (all: string) => void } = {}): Promise<Ran> {
  return new Promise((resolve) => {
    const child = spawn(process.execPath, ['--no-warnings', CLI, 'isolated', ...words], { cwd: o.cwd ?? w.place.home, env: process.env, stdio: ['pipe', 'pipe', 'pipe'] })
    const r: Ran = { code: null, out: '', err: '', chunks: [] }
    child.stdout.setEncoding('utf8').on('data', (d: string) => {
      r.out += d
      r.chunks.push(d)
      o.onOut?.(r.out)
    })
    child.stderr.setEncoding('utf8').on('data', (d: string) => void (r.err += d))
    child.on('close', (code) => resolve({ ...r, code }))
    child.stdin.end(o.input ?? '')
  })
}

export { until }
