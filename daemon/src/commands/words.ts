// The command-word rules the rest of the daemon uses. Pure: no host, no state. The name sets are
// Claude Code's own command names, measured on the versions the daemon supports.

const freeze = (names: string[]): readonly string[] => Object.freeze(names)

/** Claude Code's own settings-like commands, which it records as local commands. */
export const LOCAL_COMMANDS = freeze([
  'add-dir', 'advisor', 'agents', 'allowed-tools', 'autocompact', 'clear', 'color', 'compact', 'config',
  'context', 'cost', 'doctor', 'effort', 'exit', 'export', 'fast', 'help', 'hooks', 'ide', 'login', 'logout',
  'mcp', 'memory', 'model', 'new', 'output-style', 'permissions', 'plugin', 'privacy-settings', 'quit',
  'rate-limit-options', 'reload-plugins', 'reload-skills', 'rename', 'reset', 'resume', 'rewind', 'settings',
  'skills', 'stats', 'status', 'theme', 'todos', 'upgrade', 'usage', 'usage-credits',
])

/** Commands Claude Code runs at once, even while Claude works. */
export const IMMEDIATE_COMMANDS = freeze([
  'artifacts', 'autocompact', 'brief', 'btw', 'bug', 'color', 'daemon', 'feedback', 'focus', 'goal', 'hooks',
  'import', 'loops', 'mcp', 'permissions', 'plugin', 'rename', 'skill-doctor', 'skills', 'status', 'stop',
  'tasks', 'usage', 'version', 'wellbeing', 'workflows',
])

/** Commands that run now rather than wait in the queue: the immediate ones and nine more. */
export const RUNS_NOW_COMMANDS = freeze(
  [...IMMEDIATE_COMMANDS, 'config', 'cost', 'effort', 'fast', 'help', 'model', 'name', 'settings', 'stats'].sort(),
)

/** Commands after which Claude Code drops the words (and the message with them). */
export const TAKES_NO_WORDS_COMMANDS = freeze([
  'clear', 'context', 'cost', 'new', 'reload-skills', 'reset', 'stats', 'usage',
])

/** Commands that only make sense in a terminal on the server, or not at all from a phone. */
export const HIDDEN_COMMANDS = freeze([
  'color', 'exit', 'focus', 'heapdump', 'ide', 'quit', 'statusline', 'terminal-setup', 'vim',
  'workflow-launch-exec',
])

/** Claude Code's own commands that open a screen of their own in the terminal. */
export const TERMINAL_COMMANDS = freeze([
  'artifacts', 'auto-mode-setup', 'background', 'bug', 'cloud-plugins', 'config', 'copy', 'daemon',
  'design-login', 'desktop', 'diff', 'export', 'feedback', 'help', 'hooks', 'import', 'install-github-app',
  'loops', 'mcp', 'memory', 'mobile', 'passes', 'permissions', 'plugin', 'powerup', 'privacy-settings',
  'rate-limit-options', 'remote-control', 'remote-env', 'resume', 'rewind', 'scroll-speed', 'session',
  'settings', 'setup-bedrock', 'setup-vertex', 'skill-doctor', 'skills', 'status', 'tasks', 'theme', 'tui',
  'upgrade', 'usage', 'usage-credits', 'web-setup', 'wellbeing', 'workflows',
])

const IN_CLI = new Set(LOCAL_COMMANDS)
const IMMEDIATE = new Set(IMMEDIATE_COMMANDS)
const RUNS_NOW = new Set(RUNS_NOW_COMMANDS)
const TAKES_NO_WORDS = new Set(TAKES_NO_WORDS_COMMANDS)
const UNLISTED = new Set(HIDDEN_COMMANDS)
const TERMINAL = new Set(TERMINAL_COMMANDS)

/** `/`, a command name (a lower-case letter, then word characters and `-`), then whitespace or the end. */
const LEADING_COMMAND = /^\s*\/([a-z][\w-]*)(?=\s|$)/
/** `/`, a word of characters that are neither whitespace nor `/`, then whitespace or the end. */
const LEADING_WORD = /^\s*\/([^\s/]+)(?=\s|$)/
/** On trimmed text: `/`, a command name, whitespace, then words starting with a non-whitespace character. */
const COMMAND_WITH_WORDS = /^\/([a-z][\w-]*)\s+(\S[\s\S]*)$/

/** True when `name` (without its `/`) is one of Claude Code's local commands. Exact match only. */
export function isBuiltinShortcut(name: string): boolean {
  return IN_CLI.has(name)
}

/** True when the text starts (after leading whitespace) with a command Claude Code runs at once. */
export function isImmediateCommand(text: string): boolean {
  const match = LEADING_COMMAND.exec(text)
  return match !== null && IMMEDIATE.has(match[1]!)
}

/** True when the text is a "/" command that waits in the queue rather than running now. */
export function waitsInQueue(text: string): boolean {
  const match = LEADING_WORD.exec(text)
  return match !== null && !RUNS_NOW.has(match[1]!)
}

/** Splits a command that takes no words from the words typed after it; null when that isn't the text. */
export function splitCommand(text: string): { command: string; words: string } | null {
  const match = COMMAND_WITH_WORDS.exec(text.trim())
  if (match === null || !TAKES_NO_WORDS.has(match[1]!)) return null
  return { command: `/${match[1]}`, words: match[2]! }
}

/** Used by the "/" list: a built-in command that a phone shouldn't be offered. */
export function isHiddenCommand(name: string): boolean {
  return UNLISTED.has(name)
}

/** Used by the "/" list: a built-in command that opens a screen of its own in the terminal. */
export function isTerminalCommand(name: string): boolean {
  return TERMINAL.has(name)
}
