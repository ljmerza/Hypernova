// What a small stand-in program needs to pretend to be Claude Code on a terminal: take keys, quit on hangup,
// draw a line. Loaded by programs that are not tests, so only `node:` built-ins and no `node:test`.

/** Raw mode when standard input is a terminal; [handle] gets each chunk of input as UTF-8 text. */
export function onKeys(handle: (keys: string) => void): void {
  if (process.stdin.isTTY) process.stdin.setRawMode(true)
  process.stdin.setEncoding('utf8')
  process.stdin.on('data', (keys: string) => handle(keys))
}

/** Exit with code 0 on SIGHUP or SIGTERM. */
export function quitOnHangup(): void {
  process.on('SIGHUP', () => process.exit(0))
  process.on('SIGTERM', () => process.exit(0))
}

/** A horizontal line [width] characters `─` long. */
export function rule(width: number): string {
  return '─'.repeat(width)
}
