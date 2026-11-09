// Types only: the host this piece runs against and the shapes it answers with.

export type SessionRef = { id: string; cwd: string }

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

  sessions(): readonly SessionRef[]  // every session the server knows; a cwd may be empty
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
  | { allowed: false; code: 'outside_projects' | 'locked_folder'; settingWouldOpen: boolean }

export type FolderStanding = { browsable: boolean; outsideProjects: boolean }

export type Row = {
  name: string
  path: string
  kind: 'dir' | 'file'
  size: number
  mtime: number
  mime: string | null
  locked?: 'secret' | 'outside' | 'folder'
}

export type Listing = { path: string; entries: Row[]; truncated: boolean; total: number }

export type PickerRow = { name: string; path: string }

export type PickerPage = {
  path: string
  parent: string | null
  home: string
  folders: PickerRow[]
  truncated: boolean
  total: number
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

export type Setting = { browseOutsideProjects: boolean }
