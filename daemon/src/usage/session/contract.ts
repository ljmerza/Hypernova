/** Shapes shared with the host and with phones. Types only. */

/** A session's tokens, as a phone sees them (keys in this order). */
export type SessionTokens = { promptUnits: number; replyUnits: number; reusedUnits: number; storedUnits: number }
/** One of the subscription's spending windows (keys in this order). */
export type Window = { percentUsed: number; refillTime: number }

/** What a phone sees. Exactly these fields, in this order. */
export type SessionUsage = {
  llm: string | null
  modelCaption: string | null
  windowTokens: { consumed: number; bucket: number; percentUsed: number; precise: boolean } | null
  units: SessionTokens
  workerUnits: number
  dollars: number | null
  preciseCost: boolean
  shortWindow: Window | null
  weeklyWindow: Window | null
  allowanceFrom: 'from_anthropic' | 'nothing' | 'outdated'
  revisedTime: number
}

/** The session asked about. */
export type SessionRef = {
  id: string
  transcriptPath: string
  providerId: string
  model: string | null
}

export type UsageHost = {
  /** The folder of status line files: `<folder>/<session id>.json`. */
  statusLineFolder: string
  /** The subscription's windows now. */
  usage(): { shortWindow: Window | null; weeklyWindow: Window | null; comesFrom: 'from_anthropic' | 'nothing' | 'outdated' }
  /** True for the subscription (Claude's own plan); false for any other provider. */
  isSubscription(providerId: string): boolean
  /** The file the module keeps its learned windows in. The only file it ever writes. */
  windowsFile: string
}

/** US dollars per million tokens; `search` is dollars per web search. */
export type Price = {
  input: number; output: number; write5m: number; write1h: number; read: number; search: number
  long?: { above: number; input: number; output: number; write5m: number; write1h: number; read: number }
}

/** `price` is null for a model whose prices aren't known (its name and window are). */
export type ModelInfo = { name: string; price: Price | null; window: number }

/** A session's context figure, worked out by the window rule. */
export type ContextFigure = { window: number; pct: number; exact: boolean }

/** A session known from elsewhere: its id, its model, its prompt size and the model it asked for. */
export type ContextQuery = { id: string; model: string | null; used: number; asked: string | null }
