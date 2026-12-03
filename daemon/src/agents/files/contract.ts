/** One of the server's events. Their full shapes are the reader's business; this piece reads only `id` and `kind`. */
export type Post = { id: string; kind: string; ts: number; [k: string]: unknown }

/** A reading of one transcript, made and fed by the host's reader. */
export type TranscriptSlice = {
  events: Post[]                 // in transcript order; the reader appends, and may change earlier events in place
  byId: Map<string, Post>        // every event in `events`, by id
  changed: Set<string>         // ids of earlier events the reader changed while reading lines; this piece empties it
  links: unknown[]             // what the reader found that other parts of the server use; this piece empties it
}

export type ViewHost = {
  /** The main transcript's path of a session the server knows; null: no such session. */
  transcriptPath(sessionId: string): string | null
  /** What the server's board of agents knows of one agent, or null when it has none by that id. */
  agentOnBoard(sessionId: string, agentId: string): { workflowId: string | null; status: string; startedAt: number } | null
  /** A fresh reading of an agent's own transcript. */
  openReader(): TranscriptSlice
  /** Feeds one parsed line (any JSON value) to a reading. */
  readLine(reading: TranscriptSlice, line: unknown): void
  log(...parts: unknown[]): void
  now(): number
}

export type WorkerPosts = {
  posts: Post[]
  pageMark: string
  whole: boolean
  launching?: true
}

export type AgentView = {
  agentFile(sessionId: string, agentId: string): string | null
  agentEvents(sessionId: string, agentId: string, limit?: number, after?: string | null): WorkerPosts | null
  prune(now: number): void
}
