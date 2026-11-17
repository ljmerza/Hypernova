// Imported first by every test file (directly, and through helpers.ts): gives this test process its own folders and
// HOME before wire.ts / host.ts read them. node --test runs each file in its own process.
//
// Tests never read these folders from here: they take them from host.ts (`supportDir`, `logDir`, `agentConfigDir`),
// so they work the same with the stand-in host and with the daemon's real one. This file only points both kinds of
// host at the test's own temporary folders.
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'

export const root: string = fs.realpathSync(fs.mkdtempSync(path.join(os.tmpdir(), 'hk-')))
export const homeDir: string = path.join(root, 'home')
export const binDir: string = path.join(root, 'bin')
export const cwdDir: string = path.join(root, 'cwd')
const support = path.join(root, 'support')
const logs = path.join(root, 'logs')
for (const d of [homeDir, support, logs, binDir, cwdDir]) fs.mkdirSync(d, { recursive: true, mode: 0o700 })

process.env.HOME = homeDir
// A real host: the state folder and the logs follow these (and startKeeper passes them on to the holder).
process.env.HYPERNOVA_SUPPORT = support
process.env.HYPERNOVA_LOGS = logs
// A real host's agent folder is CLAUDE_CONFIG_DIR, else $HOME/.claude. The holder isn't passed CLAUDE_CONFIG_DIR by
// startKeeper, so its host uses $HOME/.claude: point this process's at the same folder (under the test's root).
process.env.CLAUDE_CONFIG_DIR = path.join(homeDir, '.claude')
// The stand-in host: the same folders. Its agent folder in the holder falls back to <support>/agent: match it here.
process.env.HN_TEST_SUPPORT = support
process.env.HN_TEST_LOGS = logs
process.env.HN_TEST_AGENT = path.join(support, 'agent')
