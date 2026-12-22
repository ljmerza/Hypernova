// The built-in speech recogniser's files (docs/PROTOCOL.md, "Speech"): the sherpa-onnx engine (Apache-2.0) and NVIDIA's
// Parakeet TDT 0.6b v2 (CC BY 4.0). Not in the server's package: a server fetches them when the owner asks for it, from
// the two places below and nowhere else, and uses nothing whose checksum isn't the one written here.
import { createHash } from 'node:crypto'
import { createWriteStream, existsSync, mkdirSync, readdirSync, renameSync, rmSync, statfsSync, writeFileSync } from 'node:fs'
import { execFile } from 'node:child_process'
import { once } from 'node:events'
import { totalmem } from 'node:os'
import { join } from 'node:path'

const NPM = 'https://registry.npmjs.org'
const ENGINE = '2.0.4'
const MODEL = 'sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8'

/** One download: what it's checked by, and where its folder's contents go under the recogniser's own folder. */
export type Piece = { url: string; bytes: number; algorithm: 'sha256' | 'sha512'; digest: string; into: string }

const engine = (name: string, bytes: number, digest: string): Piece =>
  ({ url: `${NPM}/${name}/-/${name}-${ENGINE}.tgz`, bytes, algorithm: 'sha512', digest, into: `node_modules/${name}` })

/** The engine's own build for each system it's tried on here or its makers publish for a server's: anything else has no built-in recogniser. */
const BUILDS: Record<string, Piece> = {
  'linux-x64': engine('sherpa-onnx-linux-x64', 11_957_555, 'jN2ZD8zg7WNLJtE9+qBytyQ6okyppEEfnjOZYE2dRQL1fLlfCwpA94y2W1RoF99dI6KxYHanvWILIqs0jsRSBQ=='),
  'linux-arm64': engine('sherpa-onnx-linux-arm64', 14_753_238, 'iou2bxfwlEhQ+mx5D44dBL3RtpkZGdPmpFUrNEy2wORZRVJHZKSI4o+GyafWw/IkCpRF9eCGGZtFM0K1Nx6eMA=='),
  'darwin-arm64': engine('sherpa-onnx-darwin-arm64', 10_822_267, 's4NckU2HXB+cdWVELMnSGcTEzPUXB4lHGipESIuCWnUdsLWE68YmGuxczykgaWqci5uHFp2Szd19YRcjsSAv4Q=='),
  'darwin-x64': engine('sherpa-onnx-darwin-x64', 12_045_255, '5xy7EAeHETMxumpvH9XVNCu6ObK9SuSdqgYUoU73Ov3POAh7VM0axUGjPrfenRrdfkoomcs2jaTg48NvHama1Q=='),
}
const COMMON: Piece[] = [
  engine('sherpa-onnx-node', 15_399, 'VAwp1vsgjFH7k9OyLiAldKujzEGW7fUqXxBLgYfxIA4nQoJL5sHbpuMA+xfT0bo6XIIlOMPQUMTHaVR96++BhA=='),
  {
    url: `https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/${MODEL}.tar.bz2`,
    bytes: 482_440_461, algorithm: 'sha256', digest: '6fc4426b54aa549a0019b8a75b8dea59164e71790a37ac56a045ad57f915f714', into: 'model',
  },
]

export const piecesFor = (system: string): Piece[] | null => (BUILDS[system] ? [BUILDS[system], ...COMMON] : null)

/** What it takes: under this much memory in all, or room on the disk, it isn't offered. */
export const NEEDS = { memory: 3.5 * 2 ** 30, disk: 2 * 2 ** 30 }

export type ModelState = {
  /** `absent`, `fetching` or `ready`. */
  condition: 'absent' | 'fetching' | 'ready'
  /** Bytes come so far, and in all. */
  got: number
  bytes: number
  /** Why this server can't have it; null when it can. */
  cannot: string | null
  /** Why the last try failed. */
  trouble: string | null
}

export type FilesOptions = {
  dir: string
  pieces?: Piece[] | null
  memory?: () => number
  freeDisk?: () => number
  fetch?: typeof fetch
  /** The tar to unpack with (a test's that can't). */
  tar?: string
  log(...parts: unknown[]): void
}

const thisSystem = (): string => `${process.platform}-${process.arch}`
/** The engine is built against glibc: Alpine's musl can't run it. */
const hasGlibc = (): boolean => process.platform !== 'linux' || !!(process.report.getReport() as { header?: { glibcVersionRuntime?: string } }).header?.glibcVersionRuntime

/** What tar's --strip-components=1 does, for any Python 3: plain files alone, and none outside the folder. */
const UNPACK = `
import os, shutil, sys, tarfile
with tarfile.open(sys.argv[1]) as archive:
    for m in archive:
        parts = m.name.split('/')[1:]
        if not m.isfile() or not parts or '..' in parts or '' in parts: continue
        to = os.path.join(sys.argv[2], *parts)
        os.makedirs(os.path.dirname(to), exist_ok=True)
        with archive.extractfile(m) as src, open(to, 'wb') as out: shutil.copyfileobj(src, out)
`

const run = (file: string, args: string[], signal: AbortSignal): Promise<void> => new Promise((resolve, reject) => {
  execFile(file, args, { signal, timeout: 10 * 60_000, maxBuffer: 1 << 20 }, (e, _out, err) => (e ? reject(new Error(String(err).trim().split('\n').pop() || e.message)) : resolve()))
})

export function speechFiles(o: FilesOptions) {
  const pieces = o.pieces !== undefined ? o.pieces : hasGlibc() ? piecesFor(thisSystem()) : null
  const memory = o.memory ?? totalmem
  const freeDisk = o.freeDisk ?? (() => { const s = statfsSync(o.dir); return s.bavail * s.bsize })
  const get = o.fetch ?? fetch
  // Named by what's in it: another version of either is another folder, and the old one goes when it's there.
  const mark = createHash('sha256').update((pieces ?? []).map((p) => p.digest).join('\n')).digest('hex').slice(0, 12)
  const home = join(o.dir, mark)
  const done = join(home, 'complete')
  const bytes = (pieces ?? []).reduce((n, p) => n + p.bytes, 0)
  let got = 0
  let trouble: string | null = null
  let running: { stop: AbortController; end: Promise<void> } | null = null

  const ready = (): boolean => pieces !== null && existsSync(done)

  function cannot(): string | null {
    if (!pieces) return 'The speech recognizer isn’t made for this kind of system.'
    if (memory() < NEEDS.memory) return 'This server has too little memory for it: it takes 4 GB.'
    return null
  }

  const state = (): ModelState => ({ condition: running ? 'fetching' : ready() ? 'ready' : 'absent', got, bytes, cannot: ready() ? null : cannot(), trouble })

  /** [piece]'s archive into [file], counted and checked on the way. */
  async function download(piece: Piece, file: string, signal: AbortSignal): Promise<void> {
    const res = await get(piece.url, { signal, headers: { accept: 'application/octet-stream' } })
    if (!res.ok || !res.body) {
      await res.body?.cancel()
      throw new Error(`${new URL(piece.url).host} answered ${res.status}`)
    }
    const hash = createHash(piece.algorithm)
    const out = createWriteStream(file, { mode: 0o600 })
    let size = 0
    try {
      for await (const chunk of res.body as unknown as AsyncIterable<Uint8Array>) {
        size += chunk.length
        got += chunk.length
        if (size > piece.bytes) throw new Error('it’s bigger than it should be')
        hash.update(chunk)
        if (!out.write(chunk)) await once(out, 'drain')
      }
    } finally {
      out.end()
      await once(out, 'close').catch(() => {})
    }
    if (size !== piece.bytes) throw new Error('the download was cut off')
    if (hash.digest(piece.algorithm === 'sha256' ? 'hex' : 'base64') !== piece.digest) throw new Error('what came isn’t the file it should be, so it was thrown away')
  }

  /** Every archive holds one folder: its contents go to [into]. A tar without bzip2 beside it can't read the model's, and Python, which the server needs anyway, can. */
  async function unpack(file: string, into: string, signal: AbortSignal): Promise<void> {
    mkdirSync(into, { recursive: true, mode: 0o700 })
    try {
      await run(o.tar ?? 'tar', ['-xf', file, '-C', into, '--strip-components=1'], signal)
    } catch (e) {
      if (signal.aborted) throw e
      rmSync(into, { recursive: true, force: true })
      mkdirSync(into, { recursive: true, mode: 0o700 })
      await run('python3', ['-I', '-c', UNPACK, file, into], signal).catch(() => { throw new Error(`it couldn’t be unpacked (${(e as Error).message})`) })
    }
  }

  async function fetchAll(signal: AbortSignal): Promise<void> {
    const work = join(o.dir, `${mark}.new`)
    mkdirSync(o.dir, { recursive: true, mode: 0o700 })
    // What an earlier try, or another version, left.
    for (const f of readdirSync(o.dir)) rmSync(join(o.dir, f), { recursive: true, force: true })
    if (freeDisk() < NEEDS.disk) throw new Error('there’s too little room on the disk: it takes 2 GB while it’s put in place')
    mkdirSync(work, { mode: 0o700 })
    try {
      for (const p of pieces!) {
        const file = join(work, 'download')
        await download(p, file, signal)
        await unpack(file, join(work, p.into), signal)
        rmSync(file)
      }
      writeFileSync(join(work, 'complete'), '')
      renameSync(work, home)
    } finally {
      rmSync(work, { recursive: true, force: true })
    }
  }

  return {
    home, ready, state,
    /** Starts the download, if it isn't there or on its way. */
    start(): void {
      if (running || ready() || cannot()) return
      got = 0
      trouble = null
      const stop = new AbortController()
      o.log('speech: fetching the recogniser,', Math.round(bytes / 1e6), 'MB')
      const end = fetchAll(stop.signal).then(() => o.log('speech: the recogniser is in place'), (e) => {
        if (stop.signal.aborted) return
        trouble = String((e as Error)?.message ?? e)
        o.log('speech: the recogniser couldn’t be fetched:', trouble)
      }).finally(() => { running = null })
      running = { stop, end }
    },
    /** Stops a download, and takes what's there away. */
    async remove(): Promise<void> {
      running?.stop.abort()
      await running?.end
      trouble = null
      got = 0
      rmSync(o.dir, { recursive: true, force: true })
    },
    /** Tests: when the download under way has ended. */
    settled: () => running?.end ?? Promise.resolve(),
  }
}
export type SpeechFiles = ReturnType<typeof speechFiles>
