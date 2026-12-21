// `hypernova`: Hypernova's command on a server or PC, Linux or a Mac (docs/LINUX.md). The installed command
// (~/.local/bin/hypernova), the install scripts and the packages run this file with Hypernova's own Node.js; the
// commands themselves are in core/, and what they need from the rest of the daemon is in host.ts.
// `hypernova isolated …` is isolated.ts, and `hypernova accounts …` is accounts.ts.
import { openMachine, parseCommandLine, runCommand } from './core/index.ts'
import { cliHost } from './host.ts'

const argv = process.argv.slice(2)
const ran = argv[0] === 'isolated'
  ? import('./isolated.ts').then(({ runIsolated }) => runIsolated(openMachine(cliHost), argv.slice(1)))
  : argv[0] === 'accounts'
    ? import('./accounts.ts').then(({ runAccounts, terminalIo }) => runAccounts(openMachine(cliHost), argv.slice(1), terminalIo()))
    : runCommand(openMachine(cliHost), cliHost, parseCommandLine(argv))
ran.then(
  (code) => process.exit(code),
  (e: unknown) => {
    process.stderr.write(`hypernova: ${e instanceof Error ? e.message : String(e)}\n`)
    process.exit(1)
  },
)
