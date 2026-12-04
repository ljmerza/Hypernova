// A stand-in program on a pipe for tty-standin.test.ts: echoes each chunk of keys as a JSON line, quits on hangup.
// With `fake-tty` it first makes standard input look like a terminal, recording each setRawMode call.
import { onKeys, quitOnHangup, rule } from '../../helpers/tty-standin.ts'

const stdin = process.stdin as NodeJS.ReadStream & { isTTY: boolean }
if (process.argv[2] === 'fake-tty') {
  stdin.isTTY = true
  stdin.setRawMode = (mode: boolean) => {
    console.log(JSON.stringify({ raw: mode }))
    return stdin
  }
}
if (process.argv[2] === 'hangup') quitOnHangup()
onKeys((keys) => console.log(JSON.stringify({ keys, type: typeof keys })))
console.log(JSON.stringify({ ready: rule(3), isRaw: stdin.isRaw ?? null }))
