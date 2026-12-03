// Decides which `codex` command lines are the interactive terminal interface.
// No imports from this project: a short-lived command-line tool loads this on every `codex`.

const CODEX_VERBS = new Set([
  'exec', 'e', 'review', 'login', 'logout', 'mcp', 'plugin', 'app-server', 'remote-control', 'app',
  'completion', 'update', 'doctor', 'sandbox', 'debug', 'apply', 'a', 'agents', 'queue', 'archive',
  'delete', 'migrate-rollouts', 'unarchive', 'cloud', 'exec-server', 'features', 'help',
])

const TAKES_VALUE = new Set([
  '-m', '--model', '-s', '--sandbox', '-a', '--ask-for-approval', '-C', '--cd', '-c', '--config',
  '-p', '--profile', '--enable', '--disable', '--add-dir',
])

const BARE_SWITCHES = new Set(['--search', '--no-alt-screen', '--full-auto', '--last'])

const ID = /^[\w-]{8,80}$/

export function terminalStart(args: string[]): { resume: string | null } | null {
  const words = [...args]
  let resume: string | null = null
  if (words[0] === 'resume' || words[0] === 'fork') {
    const sub = words.shift()
    if (words.length > 0 && !words[0]!.startsWith('-')) {
      const id = words.shift()!
      if (!ID.test(id)) return null
      if (sub === 'resume') resume = id
    }
  }
  let prompt = false
  for (let i = 0; i < words.length; i++) {
    const w = words[i]!
    const eq = w.indexOf('=')
    if (eq > 0 && TAKES_VALUE.has(w.slice(0, eq))) continue
    if (TAKES_VALUE.has(w)) {
      const next = words[i + 1]
      if (next === undefined || next.startsWith('-')) return null
      i++
      continue
    }
    if (BARE_SWITCHES.has(w)) continue
    if (w.startsWith('-')) return null
    if (CODEX_VERBS.has(w)) return null
    if (prompt) return null
    prompt = true
  }
  return { resume }
}
