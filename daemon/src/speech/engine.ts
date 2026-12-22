// The built-in recogniser, run when it's wanted (docs/PROTOCOL.md, "Speech"): its process starts with a take and ends when
// none has needed it for a while, so its memory is only taken while the owner dictates.
import { fork, type ChildProcess } from 'node:child_process'
import { cpus } from 'node:os'
import { join } from 'node:path'

export const engineLimits = {
  /** The model stays this long after its last reading: 1 to 2 GB. */
  restMs: 10 * 60_000,
  /** Loading it, on a slow disk. */
  loadMs: 60_000,
  readMs: 30_000,
}

export type EngineOptions = { home: string; script?: string; threads?: number; log(...parts: unknown[]): void }
type Job = { pcm: Buffer; signal?: AbortSignal; resolve(words: string): void; reject(e: Error): void }

export function speechEngine(o: EngineOptions) {
  const script = o.script ?? join(import.meta.dirname, 'reader.ts')
  // Half the machine at most: whatever else it does goes on.
  const threads = o.threads ?? Math.max(1, Math.min(4, Math.floor(cpus().length / 2)))
  let child: ChildProcess | null = null
  let loaded = false
  let now: { id: number; job: Job } | null = null
  let queue: Job[] = []
  let nth = 0
  let clock: ReturnType<typeof setTimeout> | null = null

  /** Ends the process if [ms] pass before the next call of this. */
  function within(ms: number, why: string | null): void {
    if (clock) clearTimeout(clock)
    clock = setTimeout(() => stop(why), ms)
    clock.unref()
  }

  function stop(why: string | null): void {
    const c = child
    child = null
    loaded = false
    if (clock) clearTimeout(clock)
    clock = null
    c?.removeAllListeners()
    c?.on('error', () => {})
    c?.kill('SIGKILL')
    const left = [...(now ? [now.job] : []), ...queue]
    now = null
    queue = []
    for (const j of left) j.reject(new Error(why ?? 'it was stopped'))
    if (why) o.log('speech: the built-in recogniser ended:', why)
  }

  function next(): void {
    if (!loaded || now) return
    let job = queue.shift()
    while (job?.signal?.aborted) {
      job.reject(new Error('stopped'))
      job = queue.shift()
    }
    if (!job) return within(engineLimits.restMs, null)
    now = { id: ++nth, job }
    within(engineLimits.readMs, 'a reading took too long')
    child!.send({ id: nth, pcm: job.pcm })
  }

  /** Starts it, if it isn't running: the model takes a couple of seconds to load, so a take asks for it before there's sound to read. */
  function warm(): void {
    if (child) return
    const c = fork(script, [o.home, String(threads)], { serialization: 'advanced', stdio: ['ignore', 'ignore', 'ignore', 'ipc'], execArgv: ['--disable-warning=ExperimentalWarning'] })
    child = c
    within(engineLimits.loadMs, 'it took too long to load')
    c.on('error', (e) => { if (child === c) stop(e.message) })
    c.on('exit', (code, signal) => { if (child === c) stop(`it exited (${signal ?? code})`) })
    c.on('message', (m: { ready?: true; id?: number; words?: unknown }) => {
      if (m.ready) loaded = true
      else if (now && m.id === now.id) {
        const { job } = now
        now = null
        job.resolve(String(m.words ?? ''))
      }
      next()
    })
  }

  return {
    warm,
    /** The words in [pcm] (16 kHz, 16-bit, one channel). One at a time: others wait their turn. */
    read(pcm: Buffer, signal?: AbortSignal): Promise<string> {
      return new Promise((resolve, reject) => {
        queue.push({ pcm, signal, resolve: (w) => resolve(w.replace(/\s+/g, ' ').trim()), reject })
        warm()
        next()
      })
    },
    stop: () => stop(null),
    running: () => child !== null,
  }
}
export type SpeechEngine = ReturnType<typeof speechEngine>
