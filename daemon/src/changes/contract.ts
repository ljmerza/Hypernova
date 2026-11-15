export type ChangedFile = {
  path: string                 // relative to the session's folder, with "/"
  status: 'M' | 'A' | 'D'
  untracked: boolean           // not tracked by git yet
  add: number | null           // lines added and removed; null for a binary or a file too big to count
  del: number | null
  binary: boolean
  touched: boolean             // this session's own edit tools wrote it
}

export type Changes = {
  git: boolean                 // false: the folder isn't in a git repository
  branch: string | null
  scope: 'session' | 'tree'
  files: ChangedFile[]
  others: number               // changed files this session didn't touch, left out of a 'session' list
  hidden: number               // credential files that changed: counted, never listed
  more: boolean                // more files than the list holds
  totalAdd: number
  totalDel: number
  upstream: string | null      // "origin/main"
  ahead: number | null
  behind: number | null
  dirty: number                // files with uncommitted changes in the folder, whatever the scope (untracked and credential files too)
  worktree: string | null      // the linked worktree's name when the folder is in one; null in the main checkout
}

export type FileDiff = { path: string; diff: string; truncated: boolean; binary: boolean }

export type ChangesHost = {
  /** True for a file that holds credentials (a project's .env and the like), by its absolute path. */
  isSecretFile(absolutePath: string): boolean
  /** The word for this computer in messages: "Mac", "server". */
  machine: string
}
