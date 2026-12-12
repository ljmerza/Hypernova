// Change 9: whether a scratch folder tells upper and lower case apart in names (a Mac's disk, as it comes, doesn't).
import * as fs from 'node:fs'
import * as path from 'node:path'

/**
 * Makes a file in `dir` under one name, looks for it under the same name in other case, and removes it.
 * True when the other case is another name (Linux, as a rule); false when it finds the same file.
 */
export function tellsCaseApart(dir: string): boolean {
  const lower = path.join(dir, 'case-probe-9.tmp')
  const upper = path.join(dir, 'CASE-PROBE-9.TMP')
  fs.writeFileSync(lower, '')
  try {
    return !fs.existsSync(upper)
  } finally {
    fs.rmSync(lower, { force: true })
  }
}
