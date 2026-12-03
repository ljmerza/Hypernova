// Types only: the host this piece runs against and the shapes it answers with.

// The host's session records, with the session's wire names (`ref`, `workFolder`).
export type SessionRef = { ref: string; workFolder: string }

export type FilesHost = {
  home: string                       // the home folder
  stateDir: string                   // the server's own state folder
  agentDir: string                   // Claude Code's own folder
  machine: string                    // the word for this computer in messages: "Mac" or "server"
  onMac: boolean                     // whether this computer is a Mac
  now(): number                      // milliseconds since the epoch

  projectsFolder(): string           // the configured projects folder; "" when there is none
  setProjectsFolder(path: string): void   // changes and saves it
  browseOutside(): boolean           // the setting, as it stands
  saveOutsideSetting(on: boolean): void  // changes and saves it

  sessions(): readonly SessionRef[]  // every session the server knows; a workFolder may be empty
  sessionView(session: SessionRef): object  // what a client should get for it
  broadcast(message: object): void   // to every connected client
  log(...parts: unknown[]): void     // the server's log

  attachmentsDir: string             // where uploads from the phone are kept
  attachmentLimit: number            // the largest attachment, in bytes
  attachmentFile(path: string): string | null   // its real path if [path] is one of the kept attachments, else null

  typeByName(path: string): string | null  // a content type by file name, or null when the name says none
  needsContent(path: string): boolean      // whether the file's first bytes should decide its type (no extension)
  typeByContent(firstBytes: Buffer): string   // the type those bytes say
}

export type Standing = 'projects' | 'home' | 'none'

export type Decision =
  | { allowed: true; real: string }
  | { allowed: false; code: 'beyond_workspaces' | 'folder_shut'; settingWouldOpen: boolean }

// What a session carries for its folder, by the `Session` rows' names.
export type FolderStanding = { canOpenFolder: boolean; beyondWorkspaces: boolean }

// `GET /api/listing`'s answer (was `GET /v1/files`), and one of its entries (`FileEntry`).
export type DirItem = {
  handle: string
  location: string
  category: 'directory' | 'document'
  byteCount: number
  modifiedTime: number
  mediaType: string | null
  guardedBy?: 'private' | 'beyond' | 'directory'
}

export type DirPage = { location: string; listing: DirItem[]; cutShort: boolean; count: number }

// `GET /api/directories`' answer (was `GET /v1/folders`, the app's `Folders`), and one of its rows.
export type PickerRow = { handle: string; location: string }

export type PickerPage = {
  location: string
  spawnedBy: string | null
  userDir: string
  directories: PickerRow[]
  cutShort: boolean
  count: number
}

export type FileInfo = {
  real: string
  size: number
  modified: number
  contentType: string
  ownAttachment: boolean
  viewOnly: boolean
}

export type SendInfo = {
  real: string
  size: number
  modified: number
  contentType: string
  ownAttachment?: boolean
  viewOnly?: boolean
}

// The browsing setting as the apps see it: the overview's `computer.browsing`.
export type Setting = { openBeyondWorkspaces: boolean }
