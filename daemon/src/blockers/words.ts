// The error line as a phone shows it, the prompts that carry a session on, and dialog titles.
// Every pattern here is bounded so scanning stays linear in the length of the input.

const ID_CHARS = '[A-Za-z0-9_-]'
// "req_" plus the rest of an id; an id is at most 200 characters in all.
const ID = `req_${ID_CHARS}{1,196}`

// 1. A JSON fragment "request_id":"req_...", with an optional comma and optional spaces around it.
const JSON_ID = new RegExp(`(?: ?, ?)?"request_id" ?: ?"${ID}"`, 'g')
// 2. A phrase "request id" (separator optional, any case), an optional ":" or "=", then the id,
//    with one leading separator and the bracket that closes it.
const PHRASE_ID = new RegExp(
  `( ?[·(\\[])? ?[Rr][Ee][Qq][Uu][Ee][Ss][Tt][ _-]?[Ii][Dd] ?[:=]? ?${ID}([)\\]])?`,
  'g',
)
// 3. A bare id word.
const BARE_ID = new RegExp(`\\breq_${ID_CHARS}{6,196}`, 'g')

export function tidyLine(s: unknown, max = 200): string {
  if (typeof s !== 'string') return ''
  let t = s.replace(/\s+/g, ' ')
  if (t.includes('req_')) {
    t = t.replace(JSON_ID, '')
    t = t.replace(PHRASE_ID, (_all: string, open: string | undefined, close: string | undefined) => {
      if (!close) return ''
      const opener = open ? open.trim() : ''
      const closes = (opener === '(' && close === ')') || (opener === '[' && close === ']')
      return closes ? '' : close
    })
    t = t.replace(BARE_ID, '')
    t = t.replace(/ {2,}/g, ' ')
  }
  t = t.trim()
  while (t.endsWith('·')) t = t.slice(0, -1).trimEnd()
  if (t.length > max) t = t.slice(0, Math.max(0, max - 1)) + '…'
  return t
}

export const CONTINUE_PROMPTS = {
  limitReset: 'Your claude.ai usage limit has reset. Continue the task you were working on when the limit was reached; do not repeat work that is already complete.',
  rateLimitReset: 'The rate limit has passed. Continue the task you were working on when it was reached; do not repeat work that is already complete.',
  byHand: 'You can carry on now. Continue the task you were working on when you were stopped; do not repeat work that is already complete.',
  afterLogin: 'Your Claude Code login is back. Continue the task you were working on when the login was lost. Any agents you started that failed because of it have stopped: continue them with SendMessage, or run them again if you can\'t; do not repeat work that is already complete.',
  afterLoginByHand: 'You can carry on now: your Claude Code login is back. Continue the task you were working on when the login was lost. Any agents you started that failed because of it have stopped: continue them with SendMessage, or run them again if you can\'t; do not repeat work that is already complete.',
} as const

export function continuationKind(text: string): 'limit' | 'manual' | 'login' | 'login_manual' | null {
  if (typeof text !== 'string') return null
  const t = text.trim()
  if (t === CONTINUE_PROMPTS.afterLogin) return 'login'
  if (t === CONTINUE_PROMPTS.afterLoginByHand) return 'login_manual'
  if (t === CONTINUE_PROMPTS.limitReset || t === CONTINUE_PROMPTS.rateLimitReset) return 'limit'
  if (t === CONTINUE_PROMPTS.byHand) return 'manual'
  return null
}

export function planEndedTitle(title: string | null | undefined): boolean {
  if (!title || typeof title !== 'string') return false
  return /^your claude code trial has ended(?!\w)/i.test(title.trim())
}
