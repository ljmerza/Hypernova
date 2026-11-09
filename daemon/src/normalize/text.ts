// Text helpers shared by the reader: content blocks, colour codes, entities and pastes.

// All the text of a content value (Part D).
export function allText(content: unknown): string {
  if (typeof content === 'string') return content
  if (!Array.isArray(content)) return ''
  const parts: string[] = []
  for (const b of content) {
    let t: unknown
    if (typeof b === 'string') t = b
    else if (b?.type === 'text') t = b.text
    else if (b?.type === 'image') t = '[image]'
    if (t) parts.push(t as string)
  }
  return parts.join('\n')
}

// The text blocks alone (Part D).
export function textBlocks(content: unknown): string[] {
  if (typeof content === 'string') return [content]
  if (!Array.isArray(content)) return []
  const out: string[] = []
  for (const b of content) {
    if (typeof b === 'string') out.push(b)
    else if (b?.type === 'text' && typeof b.text === 'string') out.push(b.text)
  }
  return out
}

const COLOUR = /\x1b\[[\x30-\x3f]*[\x20-\x2f]*[\x40-\x7e]|\x1b\][^\x07\x1b]*(?:\x07|\x1b\\)?|\x1b[\x40-\x5a\x5c-\x5f]/g

export function stripColour(s: string): string {
  return s.includes('\x1b') ? s.replace(COLOUR, '') : s
}

const ENTITIES: Record<string, string> = { '&amp;': '&', '&lt;': '<', '&gt;': '>', '&quot;': '"', '&#39;': "'" }

export function unescapeOutput(s: string): string {
  return s.replace(/&(?:amp|lt|gt|quot|#39);/g, (e) => ENTITIES[e])
}

type Piece = { paste: boolean; text: string }

const PASTE_OPEN = /<pasted_content id="([0-9a-f]{4,16})">\n/g
const OPENERS = '([{"\'`'

// Whether `out` ends in whitespace or its start, then any number of ( [ { " ' `.
function opensPlace(out: string): boolean {
  let i = out.length
  while (i > 0 && OPENERS.includes(out[i - 1])) i--
  return i === 0 || /\s/.test(out[i - 1])
}

export function unwrapPasted(s: string): string {
  if (typeof s !== 'string' || !s.includes('<pasted_content id="')) return s
  const pieces: Piece[] = []
  let done = 0
  let found = false
  for (;;) {
    PASTE_OPEN.lastIndex = done
    const m = PASTE_OPEN.exec(s)
    if (!m) break
    const from = m.index + m[0].length
    const close = `\n</pasted_content id="${m[1]}">`
    const ci = s.indexOf(close, from - 1)
    if (ci < 0) break
    const paste = ci >= from ? s.slice(from, ci) : ''
    let start = m.index
    for (let k = 0; k < 2 && start > done && s[start - 1] === '\n'; k++) start--
    if (start > done) pieces.push({ paste: false, text: s.slice(done, start) })
    pieces.push({ paste: true, text: paste })
    let end = ci + close.length
    for (let k = 0; k < 2 && s[end] === '\n'; k++) end++
    done = end
    found = true
  }
  if (!found) return s
  if (done < s.length) pieces.push({ paste: false, text: s.slice(done) })

  let out = ''
  let ownLine = false
  for (let i = 0; i < pieces.length; i++) {
    const p = pieces[i]
    const next = pieces[i + 1]
    if (!p.paste) {
      let t = p.text
      if (ownLine) t = t.trimStart()
      if (next?.paste && next.text.includes('\n')) t = t.trimEnd()
      if (!t) continue
      if (ownLine && out) out += '\n'
      out += t
      ownLine = false
    } else {
      const lines = p.text.includes('\n')
      if (out && (lines || ownLine || !opensPlace(out))) out += '\n'
      out += p.text
      const after = next ? next.text : ''
      ownLine = lines || !!next?.paste || /^\s\s/.test(after) || !/^[)\]}"'`.,;:!?]*(?:\s|$)/.test(after)
    }
  }
  return out
}
