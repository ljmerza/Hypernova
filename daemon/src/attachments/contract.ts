/** On the wire (the upload's answer, a message's files): new names per wire/mapping.tsv, rows `Attachment`. */
export type Attachment = { location: string; handle: string; mediaType: string | null; byteCount: number }

export type AttachmentsHost = {
  /** The attachments folder (`<state>/attachments`); it may not exist yet. Given as an absolute path, not necessarily a real one. */
  dir: string
  /** The content type for a file name, without parameters ("image/png", "text/plain"), or null. */
  mimeOf(path: string): string | null
  /** The program folders to look in, besides PATH, for poppler's `pdftoppm`. The server passes ['/opt/homebrew/bin', '/usr/local/bin']. */
  extraProgramDirs: string[]
  log(...parts: unknown[]): void
}

export type Attachments = {
  saveAttachment(name: string, body: AsyncIterable<Buffer>): Promise<Attachment>
  attachmentFile(p: string): string | null
  readsAttachment(tool: unknown, input: any): boolean
  attachmentReadInput(session: string, input: any): Record<string, unknown> | null
  withAttachments(text: string, files: string[]): string
  splitAttachments(text: string): { text: string; files: Attachment[] }
  reapAttachments(keep?: readonly string[]): void
}
