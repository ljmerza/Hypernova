// Which names and places hold keys. Pure: strings only, no state, no disk.
import { join, sep } from 'node:path'

const TEMPLATES = new Set(['.env.example', '.env.sample', '.env.template', '.env.dist', '.env.defaults'])

const KEY_NAMES = new Set([
  '.env', '.envrc', '.npmrc', '.pypirc', '.netrc', '.git-credentials', '.pgpass', '.my.cnf', '.s3cfg', '.boto',
  '.dockercfg', 'credentials', 'credentials.json',
  'id_rsa', 'id_dsa', 'id_ecdsa', 'id_ed25519', 'id_rsa.pub', 'id_dsa.pub', 'id_ecdsa.pub', 'id_ed25519.pub',
  '.lesshst', 'lesshst',
])

// `s` so that `.` also matches a line break: the rule holds whatever the name holds.
const ENV_VARIANT = /^\.env\..+$/s
const HISTORY = /^\.(?:zsh|bash|sh|python|node_repl|psql|mysql|sqlite|irb|lesshst)_?history$/s
const KEY_ENDING = /^.+\.(?:pem|key|p12|pfx|jks|keystore|kdbx|ovpn|ppk)$/s

const KEY_PARTS = new Set(['.ssh', '.aws', '.gnupg', '.kube', '.docker'])

function splitParts(path: string): string[] {
  // The platform separator, and on any platform `/` too.
  return sep === '/' ? path.split('/') : path.split(/[\\/]/)
}

// The last part that isn't empty: separators at the end of a path are ignored.
function lastPart(path: string): string {
  const parts = splitParts(path)
  for (let i = parts.length - 1; i >= 0; i--) if (parts[i] !== '') return parts[i]!
  return ''
}

/** Whether [path] is a file with keys, judged by its name and the folders it is in. */
export function holdsKeys(path: string): boolean {
  const name = lastPart(path).toLowerCase()
  if (TEMPLATES.has(name)) return false
  if (KEY_NAMES.has(name) || ENV_VARIANT.test(name) || HISTORY.test(name) || KEY_ENDING.test(name)) return true
  const parts = splitParts(path.toLowerCase())
  for (let i = 0; i < parts.length; i++) {
    if (KEY_PARTS.has(parts[i]!)) return true
    if (parts[i] === '.config' && parts[i + 1] === 'gcloud') return true
  }
  return false
}

/** Places under the home folder that hold keys, passwords or private data. */
export const keyPlaceList: readonly string[] = Object.freeze([
  '.ssh', '.gnupg', '.aws', '.azure', '.config/gcloud', '.config/gh', '.kube', '.docker', '.password-store',
  '.config/op', '.terraform.d', '.vault-token', '.oci', '.fly', '.config/doctl', '.wrangler', '.cargo/credentials',
  '.cargo/credentials.toml', '.gem/credentials', '.claude.json',
  '.codex', '.gemini', '.config/github-copilot', '.config/configstore', '.config/rclone', '.config/hub',
  'Library/Keychains', 'Library/Cookies', 'Library/Mail', 'Library/Messages', 'Library/Safari', 'Library/Accounts',
  'Library/Calendars', 'Library/IdentityServices', 'Library/HTTPStorages', 'Library/WebKit', 'Library/Containers',
  'Library/Group Containers', 'Library/Application Support',
  '.mozilla', '.thunderbird', '.config/google-chrome', '.config/chromium', '.config/BraveSoftware',
  '.config/microsoft-edge', '.config/vivaldi', '.config/opera', '.local/share/keyrings', '.config/Bitwarden',
])

/** The key places as full paths under [home]. */
export function keyPlacePathsUnder(home: string): string[] {
  return keyPlaceList.map(place => join(home, ...place.split('/')))
}

/** Whether [real] is a plan the phone may read: a `.md` under `<agent folder>/plans/`. */
export function isReadablePlan(real: string, agentFolders: readonly string[]): boolean {
  const name = lastPart(real)
  if (name.length < 4 || !name.toLowerCase().endsWith('.md')) return false
  // A real path never holds these; anything that does is not trusted as a plan.
  if (splitParts(real).some(part => part === '..' || part === '.')) return false
  if (holdsKeys(real)) return false
  return agentFolders.some(folder => folder !== '' && real.startsWith(folder + sep + 'plans' + sep))
}
