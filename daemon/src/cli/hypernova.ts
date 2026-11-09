// Modified by Leonardo Merza, 2026. See NOTICE.
// `hypernova`: Hypernova's command on a server or PC, Linux or a Mac (docs/LINUX.md). The installed command
// (~/.local/bin/hypernova), the install scripts and the packages run this file with Hypernova's own Node.js; the
// commands themselves are in core/, and what they need from the rest of the daemon is in host.ts.
import { openMachine, parseCommandLine, runCommand } from './core/index.ts'
import { cliHost } from './host.ts'

runCommand(openMachine(cliHost), cliHost, parseCommandLine(process.argv.slice(2))).then(
  (code) => process.exit(code),
  (e: unknown) => {
    process.stderr.write(`hypernova: ${e instanceof Error ? e.message : String(e)}\n`)
    process.exit(1)
  },
)
