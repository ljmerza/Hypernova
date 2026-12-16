// A server of its own process, for command-restart.test.ts: the same world (its environment is the parent's), the
// stand-in Docker found on PATH, and what main.ts keeps ticking that these tests need.
import * as hub from '../../src/hub.ts'
import { openListeners } from '../../src/http.ts'
import { scanTtys } from '../../src/terms.ts'

hub.discover()
scanTtys()
hub.scanRegistry()
openListeners()
setInterval(hub.scanRegistry, 300)
setInterval(hub.scanTranscripts, 200)
setInterval(scanTtys, 300)
