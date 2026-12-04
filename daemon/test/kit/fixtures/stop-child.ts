// Runs stopAgentDaemon(bin, cwd) from argv and says when it settled, so ending.test.ts can see that the stand-in's
// own output never reached this process's output.
import { stopAgentDaemon } from '../../helpers/kit.ts'

const settled = await stopAgentDaemon(process.argv[2], process.argv[3])
console.log(`KIT settled ${String(settled)}`)
