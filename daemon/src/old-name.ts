// Nebrio was called Hypernova until 2.0. The server's own files from then say `hypernova` where a session or a stop was its
// own doing (`origin`, `by`); they're read as the word it has now, and written with it from then on.
const OWN_WORD = new Set(['origin', 'by'])

/** [value] with the old word read as the new one, however deep; anything else as it is. */
export function withNewName<T>(value: T): T {
  if (Array.isArray(value)) return value.map(withNewName) as T
  if (typeof value !== 'object' || value === null) return value
  return Object.fromEntries(Object.entries(value).map(([k, v]) => [k, OWN_WORD.has(k) && v === 'hypernova' ? 'nebrio' : withNewName(v)])) as T
}
