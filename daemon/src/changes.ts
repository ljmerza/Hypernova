// "What changed" (docs/PROTOCOL.md, "What changed"), under the names its callers use. Reading a folder's
// changes and one file's diff through git is changes/, written from a description and kept as it came;
// this file gives it the credentials check and the word for this computer.
import { isSecretFile } from './secretfiles.ts'
import { MACHINE } from './platform.ts'
import { openChanges } from './changes/changes.ts'

export { EditsError as ChangeError, PATCH_CAP as MAX_DIFF, gitLineTimeout } from './changes/changes.ts'
export type { ChangedDocument as ChangedFile, Edits as Changes, DocumentDiff as FileDiff } from './changes/contract.ts'

const changes = openChanges({ isSecretFile: (p) => isSecretFile(p), machine: MACHINE })

export const editsOf = changes.changesOf
export const patchOf = changes.diffOf
