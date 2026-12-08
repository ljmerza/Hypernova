// The wire's names (Change 2): see NOTES.md "Change 2" for the old name of each field.
export type ChangedDocument = {
  location: string             // relative to the session's folder, with "/"
  standing: 'M' | 'A' | 'D'
  newFile: boolean             // not tracked by git yet
  plusLines: number | null     // lines added and removed; null for a binary or a file too big to count
  minusLines: number | null
  nonText: boolean
  editedHere: boolean          // this session's own edit tools wrote it
}

export type Edits = {
  isRepo: boolean              // false: the folder isn't in a git repository
  headName: string | null
  reach: 'chat' | 'whole_folder'
  documents: ChangedDocument[]
  elsewhereCount: number       // changed files this session didn't touch, left out of a 'chat' list
  notShown: number             // credential files that changed: counted, never listed
  beyondShown: boolean         // more files than the list holds
  plusTotal: number
  minusTotal: number
  upstream: string | null      // "origin/main"
  ahead: number | null
  trailing: number | null      // commits behind the upstream
  worktree: string | null      // the linked worktree's name when the folder is in one; null in the main checkout
  uncommitted: number          // files with uncommitted changes in the folder, whatever the reach (untracked and credential files too)
}

export type DocumentDiff = { location: string; patch: string; cutShort: boolean; nonText: boolean }

export type ChangesHost = {
  /** True for a file that holds credentials (a project's .env and the like), by its absolute path. */
  isSecretFile(absolutePath: string): boolean
  /** The word for this computer in messages: "Mac", "server". */
  machine: string
  /**
   * Change 5: where to run git for a session's folder (given as the module was given it). Nothing (undefined or
   * null): git runs on this machine. Else `program` is started instead of `git`, with `args` before git's own.
   */
  gitPlace?(folder: string): GitPlace | null | undefined
}

/** A place to run git: a program and the arguments that come before git's own. */
export type GitPlace = { program: string; args: readonly string[] }
