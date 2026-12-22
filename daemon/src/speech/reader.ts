// The built-in recogniser's own process (engine.ts starts and ends it): it holds the model, so the server doesn't, and
// what goes wrong in it ends it alone. `node reader.ts <folder> <threads>`; asked {id, pcm} and answers {id, words}, one at a time.
import { createRequire } from 'node:module'
import { readdirSync } from 'node:fs'
import { join } from 'node:path'

const [home, threads] = process.argv.slice(2) as [string, string]
const model = join(home, 'model')
const part = (name: string): string => join(model, readdirSync(model).find((f) => f.startsWith(name) && f.endsWith('.onnx'))!)

const sherpa = createRequire(join(home, 'index.js'))('sherpa-onnx-node')
const recognizer = new sherpa.OfflineRecognizer({
  featConfig: { sampleRate: 16_000, featureDim: 80 },
  modelConfig: {
    transducer: { encoder: part('encoder'), decoder: part('decoder'), joiner: part('joiner') },
    tokens: join(model, 'tokens.txt'), numThreads: Number(threads), provider: 'cpu', modelType: 'nemo_transducer',
  },
})

process.on('message', ({ id, pcm }: { id: number; pcm: Uint8Array }) => {
  const b = Buffer.from(pcm.buffer, pcm.byteOffset, pcm.byteLength)
  const samples = new Float32Array(b.length >> 1)
  for (let i = 0; i < samples.length; i++) samples[i] = b.readInt16LE(2 * i) / 32_768
  const stream = recognizer.createStream()
  stream.acceptWaveform({ sampleRate: 16_000, samples })
  recognizer.decode(stream)
  process.send!({ id, words: recognizer.getResult(stream).text })
})
// The server went away.
process.on('disconnect', () => process.exit(0))
process.send!({ ready: true })
