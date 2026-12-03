// The phone's files (docs/PROTOCOL.md, "Files") connected to this daemon, under the names its callers
// use. What may be browsed, listings, a file to view or download and its refusals are in files/, written
// from a description and kept as they came; this file only gives them the settings, the sessions, the
// attachments and the content types.
import { basename } from 'node:path'
import type { IncomingMessage, ServerResponse } from 'node:http'
import { CLAUDE_DIR, HOME, STATE_DIR, log } from './util.ts'
import { storeSettings, settings } from './store.ts'
import { fanOut, listChatRecs, view } from './hub.ts'
import { ENCLOSURE_DIR, MAX_ATTACHMENT, enclosurePath } from './attachments.ts'
import { typeForPath, noExtension, sniff } from './mime.ts'
import { MACHINE, ON_COMPUTER } from './platform.ts'
import { openFiles } from './files/core.ts'
import type { FolderStanding, DirPage as Page, PickerPage, PickerRow, DirItem } from './files/contract.ts'

export { FileRefusal as FileError, VIEWER_LIMIT as VIEW_MAX, DOWNLOAD_LIMIT as DOWNLOAD_MAX, ROW_LIMIT as MAX_ENTRIES } from './files/core.ts'
export { dispositionHeader as contentDisposition, readRangeHeader as parseByteRange } from './files/headers.ts'
export type DocumentEntry = DirItem
export type DirPage = Page
export type FolderEntry = PickerRow
export type Folders = PickerPage
export type FolderAccess = FolderStanding

const files = openFiles({
  home: HOME,
  stateDir: STATE_DIR,
  agentDir: CLAUDE_DIR,
  machine: MACHINE,
  onMac: ON_COMPUTER,
  now: () => Date.now(),
  projectsFolder: () => settings.projectsRoot ?? '',
  setProjectsFolder: (p) => {
    settings.projectsRoot = p
    storeSettings()
  },
  browseOutside: () => settings.browseOutsideProjects === true,
  saveOutsideSetting: (on) => {
    settings.browseOutsideProjects = on
    storeSettings()
  },
  sessions: () => listChatRecs(),
  sessionView: (s) => view(s as Parameters<typeof view>[0]),
  broadcast: (m) => fanOut(m),
  log,
  // Read when asked: attachments.ts may not have run yet while the hub loads this file.
  get attachmentsDir() {
    return ENCLOSURE_DIR
  },
  get attachmentLimit() {
    return MAX_ATTACHMENT
  },
  attachmentFile: (p) => enclosurePath(p),
  typeByName: (p) => typeForPath(p),
  needsContent: (p) => noExtension(p),
  typeByContent: (b) => sniff(b),
})

export const tooWide = (real: string): boolean => files.tooWideToOffer(real)
export const computerGuarded = (p: string): boolean => files.macWouldAsk(p)
export const isSecretPlace = (real: string): boolean => files.isKeyPlace(real)
export const reach = (real: string): 'projects' | 'home' | 'none' => files.standing(real)
export const roots = (outside?: boolean): string[] => files.browseRoots(outside)
export const beyondAllowed = (): boolean => files.outsideOn()

export function vetPath(p: string): { ok: true; full: string } | { ok: false; code: 'beyond_workspaces' | 'folder_shut'; setting: boolean } {
  const d = files.decide(p)
  return d.allowed ? { ok: true, full: d.real } : { ok: false, code: d.code, setting: d.settingWouldOpen }
}
export const openablePath = (p: string): string | null => files.openable(p)

export const folderAccess = (cwd: string): FolderAccess => files.folderStanding(cwd)
export const folderPickable = (cwd: string): boolean => files.folderStanding(cwd).canOpenFolder
export const setBeyondAllowed = (on: boolean): boolean => files.setOutside(on)
export const browseSetting = (): { openBeyondWorkspaces: boolean } => files.settingNow()

export const folderReachable = (full: string, ms?: number): Promise<{ code: string; message: string } | null> => files.folderReadable(full, ms)
export const readFolder = (p: string): Promise<DirPage> => files.folderPage(p)
export const listFolders = (p: string | null, hidden = false): Promise<Folders> => files.pickerPage(p, hidden)

/** A checked file, in the shape the routes pass to [sendChecked] (the APK's route makes one of its own). */
export type CheckedFile = { full: string; size: number; mtime: number; mime: string; attachment?: boolean; viewOnly?: boolean }

export async function documentFor(p: string, max: number | null): Promise<Required<CheckedFile>> {
  const f = await files.findFile(p, max)
  return { full: f.real, size: f.size, mtime: f.modified, mime: f.contentType, attachment: f.ownAttachment, viewOnly: f.viewOnly }
}

export function serveChecked(req: IncomingMessage, res: ServerResponse, f: CheckedFile, download: boolean, name = basename(f.full)): Promise<void> {
  return files.sendFile(req, res, { real: f.full, size: f.size, modified: f.mtime, contentType: f.mime, ownAttachment: f.attachment, viewOnly: f.viewOnly }, download, name)
}

export const ensureWorkspacesRoot = (): string => files.pickProjectsFolder()
