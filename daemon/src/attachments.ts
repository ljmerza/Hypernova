// Files attached on the phone (docs/PROTOCOL.md, "Attachments"), under the names their callers use.
// Saving uploads, the @"path" mentions, reading attached PDFs and removing old ones is attachments/,
// written from a description and kept as it came; this file gives it the folder, the types and the log.
import { join } from 'node:path'
import { STATE_DIR, log } from './util.ts'
import { baseType } from './mime.ts'
import { openAttachments } from './attachments/attachments.ts'

export { MAX_ENCLOSURE as MAX_ATTACHMENT } from './attachments/attachments.ts'
export type { Enclosure as Attachment } from './attachments/contract.ts'

export const ENCLOSURE_DIR = join(STATE_DIR, 'attachments')

const files = openAttachments({
  dir: ENCLOSURE_DIR,
  mimeOf: (p) => baseType(p),
  extraProgramDirs: ['/opt/homebrew/bin', '/usr/local/bin'],
  log,
})

export const saveEnclosure = files.saveAttachment
export const enclosurePath = files.attachmentFile
export const readsEnclosure = files.readsAttachment
export const enclosureReadInput = files.attachmentReadInput
export const withEnclosures = files.withAttachments
export const splitEnclosures = files.splitAttachments
export const reapEnclosures = files.reapAttachments
