// The Agent SDK loader: finds `@anthropic-ai/claude-agent-sdk` in a daemon folder, loads it once when
// first needed, says whether it is there, and holds the one refusal everything uses while it isn't.
//
// The daemon doesn't ship the SDK: an install step fetches it into the daemon's own node_modules. So
// nothing here imports it statically; the package is found on disk and imported by its entry file's
// `file:` URL, and a missing package is looked for again on every load.

import { readFileSync, statSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { ON_COMPUTER } from './platform.ts'

export type AgentSdk = typeof import('@anthropic-ai/claude-agent-sdk')

export const SDK_NPM_NAME = '@anthropic-ai/claude-agent-sdk'
export const SDK_PIN_NAME = 'sdk-version'

/** This daemon's own folder: the folder above the one this file sits in. */
export const SERVER_ROOT: string = dirname(dirname(fileURLToPath(import.meta.url)))

export type SdkPresence = { installed: boolean; version: string | null; wanted: string | null }

export const SDK_MISSING_COMPUTER =
  'Claude Code’s SDK isn’t installed on this Mac yet. Run hypernova setup again: it installs the daemon’s packages with npm.'
export const SDK_ABSENT_LINUX =
  'Claude Code’s SDK isn’t installed on this server. Run hypernova setup again: it installs the daemon’s packages with npm.'

/** The one coded refusal for everything that needs the SDK while it isn't there. */
export class SdkAbsentError extends Error {
  readonly status = 409 as const
  readonly code = 'agent_kit_absent' as const

  constructor(message?: string, options?: { cause?: unknown }) {
    const text = message ?? (ON_COMPUTER ? SDK_MISSING_COMPUTER : SDK_ABSENT_LINUX)
    if (options !== undefined && 'cause' in options) super(text, { cause: options.cause })
    else super(text)
    this.name = 'SdkMissingError'
  }
}

export type SdkOpener = { load(): Promise<AgentSdk>; state(now?: number): SdkPresence }

/** At most one look at the folder every this many milliseconds (by the `now` given to `state`). */
const LOOK_EVERY_MS = 5_000

type Look = { entry: string | null; version: string | null }

function isObject(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

function loadJson(path: string): unknown {
  try {
    return JSON.parse(readFileSync(path, 'utf8'))
  } catch {
    return undefined
  }
}

function isFile(path: string): boolean {
  try {
    return statSync(path).isFile()
  } catch {
    return false
  }
}

/** The entry file a package.json names, relative to the package's folder (see the rules in SPEC §1). */
function lineFor(manifest: Record<string, unknown>): string {
  const exp = manifest.exports
  if (typeof exp === 'string') return exp
  if (isObject(exp)) {
    const dot = exp['.']
    if (typeof dot === 'string') return dot
    if (isObject(dot)) {
      for (const condition of ['import', 'node', 'default']) {
        const target = dot[condition]
        if (typeof target === 'string') return target
      }
    }
  }
  if (typeof manifest.main === 'string') return manifest.main
  return 'index.js'
}

function packageDir(root: string, pkg: string): string {
  return join(root, 'node_modules', ...pkg.split('/'))
}

function lookAt(root: string, pkg: string): Look {
  const dir = packageDir(root, pkg)
  const manifest = loadJson(join(dir, 'package.json'))
  if (!isObject(manifest)) return { entry: null, version: null }
  const entry = resolve(dir, lineFor(manifest))
  if (!isFile(entry)) return { entry: null, version: null }
  return { entry, version: typeof manifest.version === 'string' ? manifest.version : null }
}

function wantedIn(root: string, pkg: string): string | null {
  try {
    const pinned = readFileSync(join(root, SDK_PIN_NAME), 'utf8').trim()
    if (pinned !== '') return pinned
  } catch {
    // No sdk-version file: fall back to the lockfile.
  }
  const lock = loadJson(join(root, 'package-lock.json'))
  if (isObject(lock) && isObject(lock.packages)) {
    const entry = lock.packages[`node_modules/${pkg}`]
    if (isObject(entry) && typeof entry.version === 'string' && entry.version !== '') return entry.version
  }
  return null
}

// Node remembers a module that failed to load as failed, for its URL. Once an entry file has failed to
// import (in any loader of this process), every later import of it goes under a URL Node hasn't seen.
const failedImports = new Map<string, number>()
let freshUrls = 0

async function importEntry(entry: string): Promise<AgentSdk> {
  const href = pathToFileURL(entry).href
  const url = failedImports.has(href) ? `${href}?fresh=${++freshUrls}` : href
  try {
    return (await import(url)) as AgentSdk
  } catch (cause) {
    failedImports.set(href, (failedImports.get(href) ?? 0) + 1)
    throw new SdkAbsentError(undefined, { cause })
  }
}

export function sdkOpener(root: string = SERVER_ROOT, pkg: string = SDK_NPM_NAME): SdkOpener {
  let loaded: Promise<AgentSdk> | null = null
  let pending: Promise<AgentSdk> | null = null
  let everLoaded = false
  let kept: { at: number; state: SdkPresence } | null = null
  let wanted: { value: string | null } | null = null

  function load(): Promise<AgentSdk> {
    if (loaded) return loaded
    if (pending) return pending
    const { entry } = lookAt(root, pkg)
    // Not there: nothing to join and nothing remembered; the next call looks again.
    if (entry === null) return Promise.reject(new SdkAbsentError())
    let attempt: Promise<AgentSdk> | null = null
    attempt = (async () => {
      try {
        const mod = await importEntry(entry)
        loaded = attempt
        everLoaded = true
        kept = null
        return mod
      } finally {
        // Runs before anyone awaiting `attempt` resumes, so a retry after a failure imports afresh.
        if (pending === attempt) pending = null
      }
    })()
    // The body above suspends at its first `await` before anything else, so `pending` is set (and
    // `attempt` initialised) before its `finally` can run.
    pending = attempt
    return attempt
  }

  function state(now: number = Date.now()): SdkPresence {
    if (kept && now >= kept.at && now - kept.at < LOOK_EVERY_MS) return { ...kept.state }
    wanted ??= { value: wantedIn(root, pkg) }
    const found = lookAt(root, pkg)
    const fresh: SdkPresence = {
      installed: everLoaded || found.entry !== null,
      version: found.version,
      wanted: wanted.value,
    }
    kept = { at: now, state: fresh }
    return { ...fresh }
  }

  return { load, state }
}

const daemonSdk = sdkOpener()

/** This daemon's SDK (one loader for DAEMON_DIR). Rejects with SdkMissingError while it isn't there. */
export function loadSdk(): Promise<AgentSdk> {
  return daemonSdk.load()
}

/** This daemon's SDK state. */
export function sdkPresence(): SdkPresence {
  return daemonSdk.state()
}

/** The SDK state in another daemon folder (a new loader each call). */
export function sdkIn(dir: string): SdkPresence {
  return sdkOpener(dir).state()
}
