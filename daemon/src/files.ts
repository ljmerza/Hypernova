// Modified by Leonardo Merza, 2026. See NOTICE.
// The phone's files (docs/PROTOCOL.md, "Files") connected to this daemon, under the names its callers
// use. What may be browsed, listings, a file to view or download and its refusals are in files/, written
// from a description and kept as they came; this file only gives them the settings, the sessions, the
// attachments and the content types.
import { basename } from 'node:path'
import type { IncomingMessage, ServerResponse } from 'node:http'
import { CLAUDE_DIR, HOME, SUPPORT, log } from './util.ts'
import { saveSettings, settings } from './store.ts'
import { broadcast, listSessionRecs, view } from './hub.ts'
import { ATTACH_DIR, MAX_ATTACHMENT, attachmentFile } from './attachments.ts'
import { mimeByName, needsSniff, sniff } from './mime.ts'
import { MACHINE, ON_MAC } from './platform.ts'
import { openFiles } from './files/core.ts'
import type { FolderStanding, Listing as Page, PickerPage, PickerRow, Row } from './files/contract.ts'

export { FileRefusal as FileError, VIEWER_LIMIT as VIEW_MAX, DOWNLOAD_LIMIT as DOWNLOAD_MAX, ROW_LIMIT as MAX_ENTRIES } from './files/core.ts'
export { dispositionHeader as contentDisposition, readRangeHeader as parseByteRange } from './files/headers.ts'
export type FileEntry = Row
export type Listing = Page
export type FolderEntry = PickerRow
export type Folders = PickerPage
export type FolderView = FolderStanding

const files = openFiles({
  home: HOME,
  stateDir: SUPPORT,
  agentDir: CLAUDE_DIR,
  machine: MACHINE,
  onMac: ON_MAC,
  now: () => Date.now(),
  projectsFolder: () => settings.projectsRoot ?? '',
  setProjectsFolder: (p) => {
    settings.projectsRoot = p
    saveSettings()
  },
  browseOutside: () => settings.browseOutsideProjects === true,
  saveOutsideSetting: (on) => {
    settings.browseOutsideProjects = on
    saveSettings()
  },
  sessions: () => listSessionRecs(),
  sessionView: (s) => view(s as Parameters<typeof view>[0]),
  broadcast: (m) => broadcast(m),
  log,
  // Read when asked: attachments.ts may not have run yet while the hub loads this file.
  get attachmentsDir() {
    return ATTACH_DIR
  },
  get attachmentLimit() {
    return MAX_ATTACHMENT
  },
  attachmentFile: (p) => attachmentFile(p),
  typeByName: (p) => mimeByName(p),
  needsContent: (p) => needsSniff(p),
  typeByContent: (b) => sniff(b),
})

export const tooBroad = (real: string): boolean => files.tooWideToOffer(real)
export const macGuarded = (p: string): boolean => files.macWouldAsk(p)
export const keyPlace = (real: string): boolean => files.isKeyPlace(real)
export const reach = (real: string): 'projects' | 'home' | 'none' => files.standing(real)
export const roots = (outside?: boolean): string[] => files.browseRoots(outside)
export const browseOutside = (): boolean => files.outsideOn()

export function checkPath(p: string): { ok: true; full: string } | { ok: false; code: 'beyond_workspaces' | 'folder_shut'; setting: boolean } {
  const d = files.decide(p)
  return d.allowed ? { ok: true, full: d.real } : { ok: false, code: d.code, setting: d.settingWouldOpen }
}
export const allowedPath = (p: string): string | null => files.openable(p)

export const folderView = (cwd: string): FolderView => files.folderStanding(cwd)
export const browsable = (cwd: string): boolean => files.folderStanding(cwd).canOpenFolder
export const setBrowseOutside = (on: boolean): boolean => files.setOutside(on)
export const filesState = (): { openBeyondWorkspaces: boolean } => files.settingNow()

export const folderOpens = (full: string, ms?: number): Promise<{ code: string; message: string } | null> => files.folderReadable(full, ms)
export const listDir = (p: string): Promise<Listing> => files.folderPage(p)
export const listFolders = (p: string | null, hidden = false): Promise<Folders> => files.pickerPage(p, hidden)

/** A checked file, in the shape the routes pass to [sendChecked] (the APK's route makes one of its own). */
export type CheckedFile = { full: string; size: number; mtime: number; mime: string; attachment?: boolean; viewOnly?: boolean }

export async function fileFor(p: string, max: number | null): Promise<Required<CheckedFile>> {
  const f = await files.findFile(p, max)
  return { full: f.real, size: f.size, mtime: f.modified, mime: f.contentType, attachment: f.ownAttachment, viewOnly: f.viewOnly }
}

export function sendChecked(req: IncomingMessage, res: ServerResponse, f: CheckedFile, download: boolean, name = basename(f.full)): Promise<void> {
  return files.sendFile(req, res, { real: f.full, size: f.size, modified: f.mtime, contentType: f.mime, ownAttachment: f.attachment, viewOnly: f.viewOnly }, download, name)
}

export const ensureProjectsRoot = (): string => files.pickProjectsFolder()
