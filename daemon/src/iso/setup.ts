// Isolated sessions' settings for the apps (docs/PROTOCOL.md, "Isolated sessions", "From the apps"): described as data,
// so a client draws them without knowing them (GET /api/isolated/setup), changed field by field (PUT), the image built
// from here when the server can do that from its installed copy (POST /api/isolated/image). Turning isolated sessions
// on, allowing them the local network and building the image each need the server's own
// confirm (`sure`, else 403 confirm_needed with what it does). The token is said to be there or not, never shown.
// While they're on, the image is also kept by itself ([keepImage]): whenever an app opens them, the first one is built,
// and one an update left behind is built again.
import type { Exchange, Route } from '../http/kit.ts'
import { Refusal, answer } from '../http/kit.ts'
import { settings, storeSettings } from '../store.ts'
import { locateClaude, log } from '../util.ts'
import { hasToken } from './token.ts'
import { buildImage, canBuildHere, imageIsCurrent, recordedImage } from './image.ts'
import { refuseIsolatedHere } from './here.ts'

const TOKEN_COMMAND = 'hypernova isolated token --setup'
const IMAGE_COMMAND = 'hypernova isolated image'

type Builder = { canBuild: () => boolean; isCurrent: () => boolean; build: () => Promise<unknown> }
let builder: Builder = { canBuild: () => canBuildHere(), isCurrent: () => imageIsCurrent(), build: () => buildImage() }
/** Tests: a stand-in for building the image. */
export function useImageBuilder(b: Builder): void {
  builder = b
}

let building = false
let buildFailed: string | null = null
let failedTime = 0
/** After a failed build, how long before one is tried again by itself. */
const RETRY_AFTER_MS = 60 * 60_000
/** Tests: no build behind it. */
export function forgetBuilds(): void {
  building = false
  buildFailed = null
  failedTime = 0
}

const S = (): Record<string, unknown> => settings as Record<string, unknown>
export const isolatedOn = (): boolean => S().isolated === true
/** "Allow local network": whether a session may reach this server's network, and the server like any machine on it. */
export const localNetworkOn = (): boolean => S().isolatedLocalNetwork === true

/** Whether the server's own command may start one (iso/command.ts). */
export const commandOn = (): boolean => S().isolatedCommand === true
/** Only a person at a paired device turns the command on: the admin token, which any program of the owner's can read, doesn't. */
export const COMMAND_NEEDS_DEVICE = 'Only a paired phone or desktop app can turn this on: in an app’s Settings, on this server’s Isolated sessions page, “Allow starting from the server”.'
export function turnCommandOff(): void {
  S().isolatedCommand = false
  storeSettings()
}

/** Settings an older server kept and this one doesn't read. Dropped from memory at start, so the next save leaves them out. */
const RETIRED = ['isolatedHostPorts']
export function dropRetiredSettings(): void {
  for (const k of RETIRED) delete S()[k]
}

export type Obstacle = 'isolated_off' | 'claude_missing' | 'isolated_image_missing' | 'isolated_token_missing'

/** What keeps a start from going now, first thing first; null when one can. */
export function obstacle(): Obstacle | null {
  if (!isolatedOn()) return 'isolated_off'
  if (!locateClaude()) return 'claude_missing'
  if (!recordedImage()) return 'isolated_image_missing'
  if (!hasToken()) return 'isolated_token_missing'
  return null
}

function guidance(o: Obstacle | null): string | null {
  switch (o) {
    case 'isolated_off':
      return 'Isolated sessions are off on this server. Turn them on in Settings, under Isolated sessions, or run hypernova isolated on there.'
    case 'claude_missing':
      return 'Claude Code isn’t installed on this server.'
    case 'isolated_image_missing':
      if (building) return 'The isolated sessions’ image is being built, which takes a few minutes. Open this again when it’s done.'
      if (buildFailed) return 'The isolated sessions’ image couldn’t be built. Settings, under Isolated sessions, says why, and can build it again.'
      return builder.canBuild()
        ? 'The isolated sessions’ image isn’t built yet. Build it in Settings, under Isolated sessions, or run hypernova isolated image on the server.'
        : 'The isolated sessions’ image isn’t built yet. Run hypernova isolated image on the server.'
    case 'isolated_token_missing':
      return 'Isolated sessions have no sign-in yet. Run hypernova isolated token --setup on the server.'
    default:
      return null
  }
}

/** The answer to GET /api/isolated/setup: whether a start can go, why not, and the fields. */
export function setupView(): Record<string, unknown> {
  const o = obstacle()
  const image = recordedImage()
  return {
    isReady: o === null,
    obstacle: o,
    guidance: guidance(o),
    fields: [
      {
        field: 'isolated', heading: 'Isolated sessions', widget: 'toggle', setTo: isolatedOn(), wantsConfirm: true,
        about: 'Lets a new session run Claude Code in Bypass inside its own container on this server, with only its folders.',
      },
      {
        field: 'token', heading: 'Sign-in', widget: 'status', condition: hasToken() ? 'stored' : 'absent', invocation: TOKEN_COMMAND,
        about: 'A token from claude setup-token, kept on the server. Set or change it there; its value never leaves it.',
      },
      {
        field: 'image', heading: 'Image', widget: 'status', invocation: IMAGE_COMMAND, canBuild: builder.canBuild(),
        condition: building ? 'building' : image ? 'built' : buildFailed ? 'build_failed' : 'absent',
        about: buildFailed && !image && !building ? `The last build failed: ${buildFailed}` : 'The container image isolated sessions run in, built on the server with Docker.',
      },
      {
        field: 'isolatedLocalNetwork', heading: 'Allow local network', widget: 'toggle', setTo: localNetworkOn(), wantsConfirm: true,
        about: 'Lets a session reach other machines on this server’s network, and this server like any of them. Hypernova itself and file sharing stay closed.',
      },
      {
        field: 'isolatedCommand', heading: 'Allow starting from the server', widget: 'toggle', setTo: commandOn(), wantsConfirm: true,
        about: 'Lets hypernova isolated run, and so any program running as you on this server, start and steer one isolated session at a time, with the internet only and a time limit. It shows in the apps like any other.',
      },
    ],
  }
}

function wrong(why: string): never {
  throw new Refusal(400, 'setting_wrong', why)
}

/** PUT /api/isolated/setup {field, setTo, sure?}: one field changed. */
function change(b: Record<string, unknown>, byDevice: boolean): void {
  const sure = b.sure === true
  if (b.field === 'isolated') {
    if (typeof b.setTo !== 'boolean') wrong('Isolated sessions are on (true) or off (false).')
    if (b.setTo && !isolatedOn() && !sure) {
      throw new Refusal(403, 'confirm_needed', 'Isolated sessions run Claude Code with every permission ask skipped inside a container on this server. It can change anything in the folders a session is given and reach the internet without asking. The server downloads and builds the container’s image with Docker, and builds it again after an update that changes it. Turn them on?')
    }
    S().isolated = b.setTo
  } else if (b.field === 'isolatedLocalNetwork') {
    if (typeof b.setTo !== 'boolean') wrong('Allow local network is on (true) or off (false).')
    if (b.setTo && !localNetworkOn() && !sure) {
      throw new Refusal(403, 'confirm_needed', 'With this on, an isolated session can reach every machine on this server’s network, this server included, on any port but Hypernova’s own and file sharing, without asking. Allow it?')
    }
    S().isolatedLocalNetwork = b.setTo
  } else if (b.field === 'isolatedCommand') {
    if (typeof b.setTo !== 'boolean') wrong('Allow starting from the server is on (true) or off (false).')
    if (b.setTo && !byDevice) throw new Refusal(403, 'paired_device_only', COMMAND_NEEDS_DEVICE)
    if (b.setTo && !commandOn() && !sure) {
      throw new Refusal(403, 'confirm_needed', 'Any program running as you on this server, an assistant in a terminal too, can then start an isolated session without asking you: one at a time, with the internet only, for at most four hours. It can change anything in the folder it’s given and send what it reads to any site. Allow it?')
    }
    S().isolatedCommand = b.setTo
  } else if (b.field === 'isolatedHostPorts') {
    // An older app's port list: there's none any more.
    wrong('Server ports are gone. An isolated session reaches this server like any machine on its network while Allow local network is on.')
  } else wrong('That isn’t a field that can be changed from here.')
  storeSettings()
}

/** POST /api/isolated/image {sure}: the build starts, and the answer says so. */
function startBuild(b: Record<string, unknown>): void {
  if (!builder.canBuild()) {
    throw new Refusal(409, 'isolated_image_source', 'This server runs from a git checkout, so its image is built only with hypernova isolated image there.')
  }
  if (building) return
  if (b.sure !== true) {
    throw new Refusal(403, 'confirm_needed', 'Builds the isolated sessions’ image with Docker from this server’s installed copy. It downloads its base system and takes a few minutes.')
  }
  build()
}

function build(): void {
  building = true
  buildFailed = null
  void builder.build().then(
    () => {
      building = false
    },
    (e) => {
      building = false
      buildFailed = (e instanceof Error ? e.message : String(e)).slice(0, 300)
      failedTime = Date.now()
      log('isolated image: the build failed', buildFailed)
    },
  )
}

/**
 * Starts a build by itself when one is wanted: they're on, this is an installed server, and there's no image, or an
 * update changed its recipe while automatic updates are on (`autoUpdate`, unset: on). An image already there serves
 * until the new one is done.
 */
export function keepImage(now: number = Date.now()): void {
  if (!isolatedOn() || building || !builder.canBuild()) return
  if (buildFailed && now - failedTime < RETRY_AFTER_MS) return
  if (recordedImage() && (S().autoUpdate === false || builder.isCurrent())) return
  log('isolated image: building it', recordedImage() ? '(an update changed its recipe)' : '(none yet)')
  build()
}

const isObj = (v: unknown): v is Record<string, unknown> => typeof v === 'object' && v !== null && !Array.isArray(v)

/** The routes, for a paired device. */
export const isolatedSetupRoute: Route = async (call: Exchange) => {
  if (call.path === '/api/isolated/setup' || call.path === '/api/isolated/image') refuseIsolatedHere()
  if (call.path === '/api/isolated/setup') {
    if (call.method === 'GET') {
      keepImage()
      answer(call.res, 200, setupView())
      return true
    }
    if (call.method !== 'PUT') return false
    const b = await call.body()
    change(isObj(b) ? b : {}, call.deviceId !== null && !call.admin)
    keepImage()
    answer(call.res, 200, setupView())
    return true
  }
  if (call.path === '/api/isolated/image' && call.method === 'POST') {
    const b = await call.body()
    startBuild(isObj(b) ? b : {})
    answer(call.res, 202, setupView())
    return true
  }
  return false
}
