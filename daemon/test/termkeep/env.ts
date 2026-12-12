// Imported first by every test file: a scratch state folder for this test process, set before
// host.ts/wire.ts are evaluated. HYPERNOVA_* are set too so keepers started through startKeeper
// (which passes only those variables) find the same folders. HOME is the scratch too, so that
// nothing here finds the real home's Claude Code.
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'

// Its real path: keepers and agents see their cwd resolved (a Mac's /var is a link to /private/var).
export const scratch = fs.realpathSync(fs.mkdtempSync(path.join(os.tmpdir(), 'hn-t-')))
process.env.HYPERNOVA_SUPPORT = scratch
process.env.HYPERNOVA_LOGS = path.join(scratch, 'logs')
process.env.HOME = scratch
fs.mkdirSync(path.join(scratch, '.claude', 'sessions'), { recursive: true })
process.on('exit', () => fs.rmSync(scratch, { recursive: true, force: true }))
