// Rewind's copy of an isolated session (sessions.ts, forkIsolated): the SDK's forkSession in a process of its own whose
// Claude Code folder (CLAUDE_CONFIG_DIR) is the server's mirror of isolated sessions, so it reads the mirrored
// transcript and writes the copy beside it, never in the owner's ~/.claude. Prints the result as one JSON line.
//   fork-child.ts <session id> <options as JSON>
import { loadSdk } from '../sdk.ts'

const [id, raw] = process.argv.slice(2)
const o = JSON.parse(raw ?? '{}') as Record<string, unknown>
const sdk = await loadSdk()
const r = await (sdk.forkSession as (id: string, o: Record<string, unknown>) => Promise<{ sessionId: string }>)(id, o)
process.stdout.write(`${JSON.stringify({ sessionId: r.sessionId })}\n`)
