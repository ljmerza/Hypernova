// What may go into a log line when something fails. An error's message usually quotes what was
// read (JSON.parse) or a path (fs), so only our own two refusals, whose words name no content,
// are logged by message; anything else is logged by its `code` or `name`, and only when that is a
// short plain word.

const REFUSAL = Symbol('hypernova refusal')

/** One of our own 409 refusals. Its message is ours and safe to log. */
export function refusal(message: string): Error & { status: number } {
  const e = new Error(message) as Error & { status: number; [REFUSAL]?: true }
  e.status = 409
  Object.defineProperty(e, REFUSAL, { value: true })
  return e
}

const PLAIN_WORD = /^[A-Za-z0-9_.-]{1,64}$/

export function errorWord(e: unknown): string {
  if (e instanceof Error && (e as { [REFUSAL]?: true })[REFUSAL] === true) return e.message
  if (typeof e === 'object' && e !== null) {
    let code: unknown
    let name: unknown
    try {
      code = (e as { code?: unknown }).code
      name = (e as { name?: unknown }).name
    } catch {
      return 'Error'
    }
    if (typeof code === 'string' && PLAIN_WORD.test(code)) return code
    if (typeof name === 'string' && PLAIN_WORD.test(name)) return name
  }
  return 'Error'
}
