// Isolated sessions (docs/PROTOCOL.md, "Isolated sessions"): where their files live on the server, and the labels
// and names every Docker object they make carries. Everything here is under <support>/iso, 0700, the server's alone.
import { createHash } from 'node:crypto'
import { join } from 'node:path'
import { STATE_DIR } from '../util.ts'

/** The folder of everything isolated sessions keep on the server. */
export const ISO_DIR: string = join(STATE_DIR, 'iso')
/** One folder per container start, made fresh each time (never reused). */
export const RUNS_DIR: string = join(ISO_DIR, 'runs')
/** What an end check moved out of a project: one folder per check. */
export const QUARANTINE_DIR: string = join(ISO_DIR, 'quarantine')
/** What the server kept of a run the command started when it ended: its uncommitted work as a patch, one folder per run (iso/keep.ts). */
export const KEPT_DIR: string = join(ISO_DIR, 'kept')
/** The sign-in token from `claude setup-token`, 0600. */
export const TOKEN_FILE: string = join(ISO_DIR, 'token')
/** The built image's id and where it was built from. */
export const IMAGE_FILE: string = join(ISO_DIR, 'image.json')
/** Every isolated session id, with what it was started with (the flag is sticky). */
export const STICKY_FILE: string = join(ISO_DIR, 'sessions.json')
/** The home's public address as last looked up (iso/net.ts). */
export const HOME_ADDRESS_FILE: string = join(ISO_DIR, 'home-address.json')
/** Every end check's result, by session. */
export const CHECKS_FILE: string = join(ISO_DIR, 'checks.json')

/** This server's own tag: a test server on its own support folder never touches the real one's objects. */
export const SERVER_TAG: string = createHash('sha256').update(STATE_DIR).digest('hex').slice(0, 10)

/** The labels on every container, volume, network and image this server makes for isolated sessions. */
export const LABEL = 'iso'
export const LABEL_SERVER = 'iso.server'
export const LABEL_KIND = 'iso.kind'
export const LABEL_RUN = 'iso.run'
export const LABEL_SESSION = 'iso.session'

/** The labels, as `--label` arguments, for an object of [kind] (`session`, `helper`, `volume`, `image`). */
export function labelArgs(kind: string, run?: string, session?: string): string[] {
  const out = ['--label', `${LABEL}=1`, '--label', `${LABEL_SERVER}=${SERVER_TAG}`, '--label', `${LABEL_KIND}=${kind}`]
  if (run) out.push('--label', `${LABEL_RUN}=${run}`)
  if (session) out.push('--label', `${LABEL_SESSION}=${session}`)
  return out
}

/** The filters that find this server's objects, as `--filter` arguments. */
export function ownFilter(kind?: string): string[] {
  const out = ['--filter', `label=${LABEL}=1`, '--filter', `label=${LABEL_SERVER}=${SERVER_TAG}`]
  if (kind) out.push('--filter', `label=${LABEL_KIND}=${kind}`)
  return out
}

/** A run's container name. */
export const containerName = (run: string): string => `iso-${SERVER_TAG}-${run}`
/** A run's overlay volume for one allowed folder of ~/.claude. */
export const volumeName = (run: string, folder: string): string => `iso-${SERVER_TAG}-${run}-${folder}`
/** The image's tag (the image itself is run by its id). */
export const imageTag = (): string => `iso-${SERVER_TAG}:latest`
