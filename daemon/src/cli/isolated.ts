// `hypernova isolated …` (docs/LINUX.md, "Isolated sessions"): build the image, store the sign-in token, turn the
// server setting on or off, and say how things stand.
import { spawnSync } from 'node:child_process'
import { daemonCall, type Machine } from './core/index.ts'
import { ISOLATED_WHY_NOT, isolatedHere } from '../iso/here.ts'

const USAGE = `usage: hypernova isolated <image [--from-checkout] | token [--setup] | on | off | status>
  image    build the isolated sessions' image from this installed server (Docker needed)
  token    store the sign-in token from \`claude setup-token\`, read from stdin (never shown)
           --setup: run \`claude setup-token\` here and store the token it prints, in one step
  on, off  let isolated sessions start, or not (off unless turned on)
  status   whether they're on, and whether the image and the token are there`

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
  if (['image', 'token', 'on', 'off', 'status'].includes(what ?? '') && !isolatedHere()) {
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
      return 0
    }
    default:
      process.stderr.write(`${USAGE}\n`)
      return what === undefined || what === 'help' ? 0 : 2
  }
}
