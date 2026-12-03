// Run as `node src/cli/integration.ts install|uninstall` by `hypernova setup` and `uninstall` (core/agents.ts)
// when no daemon answers: the hooks, the status line tap and the shell block, put in or taken out by the
// daemon's own code, from a daemon folder whose packages are installed. Its last line of output is the
// integration's state as JSON.
import { setupIntegration, removeIntegration } from '../hooks.ts'
import { writeHnLauncher } from '../terms.ts'

let state: unknown
try {
  if (process.argv[2] === 'uninstall') state = removeIntegration()
  else {
    // The shell function runs <support>/bin/hn: there before the daemon's first start writes it again.
    writeHnLauncher()
    state = setupIntegration()
  }
} catch (e) {
  process.stderr.write(`${e instanceof Error ? e.message : String(e)}\n`)
  process.exit(1)
}
process.stdout.write(`\n${JSON.stringify(state)}\n`)
process.exit(0)
