import type { CommandFlags, ParsedCommand } from './contract.ts'

const VALUED = new Set(['from', 'n', 'lines', 'data', 'data-file', 'token', 'hours', 'out'])

export function parseCommandLine(argv: string[]): ParsedCommand {
  const first = argv[0]
  if (first === '--help' || first === '-h') return { command: 'help', flags: {}, words: argv.slice(1) }
  if (first === '--version' || first === '-v') return { command: 'version', flags: {}, words: argv.slice(1) }

  const flags: CommandFlags = {}
  const loose: string[] = []
  for (let i = 0; i < argv.length; i++) {
    const a = argv[i]
    const withValue = /^--?([^=-][^=]*)=(.*)$/s.exec(a)
    if (withValue) {
      flags[withValue[1]] = withValue[2]
      continue
    }
    const bare = /^--?([\w-]+)$/.exec(a)
    if (bare) {
      const name = bare[1]
      if (VALUED.has(name) && i + 1 < argv.length) {
        flags[name] = argv[i + 1]
        i++
      } else {
        flags[name] = true
      }
      continue
    }
    loose.push(a)
  }
  const at = loose.findIndex((w) => !w.startsWith('-'))
  if (at < 0) return { command: 'help', flags, words: loose }
  return { command: loose[at], flags, words: [...loose.slice(0, at), ...loose.slice(at + 1)] }
}
