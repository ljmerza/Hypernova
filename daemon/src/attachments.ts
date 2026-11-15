// Modified by Leonardo Merza, 2026. See NOTICE.
// Files attached on the phone (docs/PROTOCOL.md, "Attachments"), under the names their callers use.
// Saving uploads, the @"path" mentions, reading attached PDFs and removing old ones is attachments/,
// written from a description and kept as it came; this file gives it the folder, the types and the log.
import { join } from 'node:path'
import { SUPPORT, log } from './util.ts'
import { bareMime } from './mime.ts'
import { openAttachments } from './attachments/attachments.ts'

export { MAX_ATTACHMENT } from './attachments/attachments.ts'
export type { Attachment } from './attachments/contract.ts'

export const ATTACH_DIR = join(SUPPORT, 'attachments')

const files = openAttachments({
  dir: ATTACH_DIR,
  mimeOf: (p) => bareMime(p),
  extraProgramDirs: ['/opt/homebrew/bin', '/usr/local/bin'],
  log,
})

export const saveAttachment = files.saveAttachment
export const attachmentFile = files.attachmentFile
export const readsAttachment = files.readsAttachment
export const attachmentReadInput = files.attachmentReadInput
export const withAttachments = files.withAttachments
export const splitAttachments = files.splitAttachments
export const reapAttachments = files.reapAttachments
