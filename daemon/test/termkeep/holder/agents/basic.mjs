#!/usr/bin/env node
// A stand-in agent for the holder's tests. Reads its terminal in raw mode, reports every input chunk as
// `IN<json>`, and obeys commands written to it as `{{name:arg}}`.
import fs from 'node:fs'
import { spawnSync } from 'node:child_process'

const out = s => process.stdout.write(s)
const opts = new Set(process.argv.slice(2))
const hupFile = process.env.HUP_FILE

if (opts.has('--ignore-hup')) {
  process.on('SIGHUP', () => { if (hupFile) fs.appendFileSync(hupFile, 'HUP\n') })
} else if (hupFile) {
  process.on('SIGHUP', () => { fs.appendFileSync(hupFile, 'HUP\n'); process.kill(process.pid, 'SIGTERM') })
}
process.on('SIGCONT', () => out('CONTINUED\r\n'))
if (process.env.PRINT_AT_START) out(process.env.PRINT_AT_START)
if (process.env.EXIT_AT_ONCE) process.exit(Number(process.env.EXIT_AT_ONCE))

process.stdin.setRawMode(true)
process.stdin.resume()
out(`READY ${process.pid}\r\n`)

let pend = ''
process.stdin.on('data', d => {
  const s = d.toString('utf8')
  if (!opts.has('--quiet')) out(`IN<${JSON.stringify(s)}>\r\n`)
  if (s.includes('\x1a') || s.includes('122;5u')) {
    out('STOPPING\r\n')
    setTimeout(() => process.kill(process.pid, 'SIGSTOP'), Number(process.env.STOP_DELAY || 20))
  }
  pend += s
  let m
  while ((m = /\{\{(\w+)(?::([\s\S]*?))?\}\}/.exec(pend))) {
    pend = pend.slice(m.index + m[0].length)
    command(m[1], m[2] ?? '')
  }
  if (pend.length > 1000) pend = pend.slice(-100)
})

function command(name, arg) {
  switch (name) {
    case 'size': {
      const r = spawnSync('/bin/stty', ['size'], { stdio: ['inherit', 'pipe', 'ignore'] })
      out(`SIZE ${String(r.stdout).trim()} #${arg}\r\n`)
      break
    }
    case 'exit': setTimeout(() => process.exit(Number(arg)), 20); break
    case 'sig': process.kill(process.pid, arg); break
    case 'title': out(`\x1b]0;${arg}\x07`); break
    case 'print': out(arg.replace(/\\n/g, '\r\n').replace(/\\x([0-9a-f]{2})/g, (_, h) => String.fromCharCode(parseInt(h, 16)))); break
    case 'burst': {
      // Numbered lines in many small writes, then DONE.
      const n = Number(arg)
      let i = 1
      const step = () => {
        let chunk = ''
        for (let k = 0; k < 50 && i <= n; k++, i++) chunk += `L${String(i).padStart(7, '0')}\r\n`
        out(chunk)
        if (i <= n) setImmediate(step)
        else out('DONE\r\n')
      }
      step()
      break
    }
    case 'flood': {
      // Lots of output, for the slow reader test: arg megabytes, about 10 MB a second (no real agent is faster).
      const block = ('x'.repeat(1023) + '\n').repeat(1024)
      let left = Number(arg)
      const step = () => {
        if (left-- > 0) {
          process.stdout.write(block)
          setTimeout(step, 100)
        } else out('\r\nFLOODED\r\n')
      }
      step()
      break
    }
    case 'ask': {
      // Asks the terminal for its device attributes and reports the answer.
      out('\x1b[c')
      break
    }
    case 'wrapexit': {
      // A long line the terminal wraps, then exit with the given code.
      out('\x1b[2J\x1b[H' + 'answer: ' + 'w'.repeat(150) + ' end\r\nlast line\r\n')
      setTimeout(() => process.exit(Number(arg || 0)), 50)
      break
    }
  }
}
