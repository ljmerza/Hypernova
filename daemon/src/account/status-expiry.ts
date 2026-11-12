// Reading `loginExpiresAt` from the status command's output (`claude auth status --json`, 2.1.318 on).
// Pure: no state, no I/O, nothing logged. Only that one field is looked at.

export function readLoginExpiry(out: string): number | null {
  let v: unknown
  try {
    v = JSON.parse(out)
  } catch {
    return null
  }
  if (typeof v !== 'object' || v === null || Array.isArray(v)) return null
  const e = (v as Record<string, unknown>).loginExpiresAt
  let ms: number
  if (typeof e === 'string') ms = Date.parse(e)
  else if (typeof e === 'number') ms = e
  else return null
  return Number.isFinite(ms) && ms > 0 ? ms : null
}
