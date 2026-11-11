// The question at the end of Claude's last words, for a session waiting on a reply in words (owner,
// 2026-11-11, "Waiting for you with nothing to answer", option 1): what the chat's panel and the Home
// card show under "Waiting for your reply" (docs/PROTOCOL.md, Session.questionText).

/** Longer than this is cut with "…": a question, not a whole reply. */
export const QUESTION_MAX = 1000

/** Markdown's marks off a line of prose: emphasis, inline code's backticks, a heading's or a list's lead, a quote's ">". */
function plain(s: string): string {
  return s
    .split('\n')
    .map((l) => l.replace(/^\s{0,3}(#{1,6}\s+|>\s?|[-*+]\s+|\d+[.)]\s+)/, ''))
    .join(' ')
    .replace(/\*\*|__|`/g, '')
    .replace(/(^|[\s(])[*_](\S(?:[^*_]*\S)?)[*_](?=[\s).,!?:;]|$)/g, '$1$2')
    .replace(/\s+/g, ' ')
    .trim()
}

/** The sentences of [p], each with its end mark: "A. B? C!" → ["A.", "B?", "C!"]; a mark inside a word ("0.28.119") ends none. */
function sentences(p: string): string[] {
  return p.split(/(?<=[.!?]["')\]]*)\s+/).map((s) => s.trim()).filter(Boolean)
}

/**
 * The question in [text], Claude's last words: in its last paragraph that asks something, the
 * sentences from the first that asks to the last that does ("Do you want it now, or later?"); with
 * none that asks, its last paragraph. Plain words, markdown's marks off; null for no words. Code
 * blocks are never the question.
 */
export function questionWords(text: string | null | undefined): string | null {
  if (!text) return null
  const prose = text.replace(/```[\s\S]*?(```|$)/g, '\n\n')
  const paragraphs = prose.split(/\n\s*\n/).map(plain).filter((p) => p !== '')
  if (paragraphs.length === 0) return null
  const asking = [...paragraphs].reverse().find((p) => p.includes('?'))
  let out = paragraphs[paragraphs.length - 1]!
  if (asking) {
    const s = sentences(asking)
    const first = s.findIndex((x) => x.includes('?'))
    let last = -1
    for (let k = s.length - 1; k >= 0; k--) if (s[k]!.includes('?')) { last = k; break }
    out = first >= 0 ? s.slice(first, last + 1).join(' ') : asking
  }
  return out.length > QUESTION_MAX ? out.slice(0, QUESTION_MAX - 1).trimEnd() + '…' : out
}
