// Modified by Leonardo Merza, 2026. See NOTICE.
// Claude's to-do list, worked out from a session's events. Pure: no host, no files, no clock.

export type TodoStatus = 'pending' | 'in_progress' | 'completed'
/** One item, as clients receive it (Change 1's names); fields in this order. ref: its id;
 *  content: what it is ("Write the report"); ongoing: how it reads while under way
 *  ("Writing the report"), or null; standing: its status. */
export type Todo = { ref: string; content: string; ongoing: string | null; standing: TodoStatus }
/** The list in short for a session's card (`Session.todo`): the words of the item under way,
 *  how many are completed, and how many there are. */
export type TodoNow = { ongoing: string | null; finishedCount: number; count: number }
/** The event fields this module reads. The daemon passes its own, much wider event list: every
 *  other field, and every other kind of event, must be accepted by the types and ignored. */
export type TodoEvent = { kind: string; ts: number; name?: string; status?: string; input?: Record<string, unknown>; output?: string | null }

/** The names of the tools that change the list: an event of one of them is news for todoNow. */
export const TODO_TOOLS: ReadonlySet<string> = new Set(['TodoWrite', 'TaskCreate', 'TaskUpdate'])

const STATUSES: ReadonlySet<string> = new Set(['pending', 'in_progress', 'completed'])
const ACTIVE_MAX = 120

/** A string that isn't empty after trimming, trimmed; anything else is null. */
function textOf(v: unknown): string | null {
  if (typeof v !== 'string') return null
  const t = v.trim()
  return t === '' ? null : t
}

function statusOf(v: unknown): TodoStatus | null {
  return typeof v === 'string' && STATUSES.has(v) ? (v as TodoStatus) : null
}

function isObject(v: unknown): v is Record<string, unknown> {
  return typeof v === 'object' && v !== null && !Array.isArray(v)
}

function item(ref: string, content: string, ongoing: string | null, standing: TodoStatus): Todo {
  return { ref, content, ongoing, standing }
}

function fromTodoWrite(todos: unknown[]): Todo[] {
  const out: Todo[] = []
  todos.forEach((raw, i) => {
    if (!isObject(raw)) return
    const text = textOf(raw.content) ?? textOf(raw.subject)
    if (text === null) return
    const id = textOf(raw.id) ?? String(i + 1)
    out.push(item(id, text, textOf(raw.activeForm), statusOf(raw.status) ?? 'pending'))
  })
  return out
}

const CREATED = /Task #(\S+) created successfully/

export function todosOf(events: readonly TodoEvent[]): { checklist: Todo[]; revisedTime: number } | null {
  let list: Todo[] | null = null
  let updatedAt = 0
  for (const ev of events) {
    if (ev.kind !== 'tool' || ev.status === 'error') continue
    const input: Record<string, unknown> = isObject(ev.input) ? ev.input : {}
    switch (ev.name) {
      case 'TodoWrite': {
        if (!Array.isArray(input.todos)) break
        list = fromTodoWrite(input.todos)
        updatedAt = ev.ts
        break
      }
      case 'TaskCreate': {
        const m = typeof ev.output === 'string' ? CREATED.exec(ev.output) : null
        const id = m ? m[1] : null
        const text = textOf(input.subject)
        if (id === null || text === null) break
        const prev: Todo[] = list ?? []
        list = prev.filter((t) => t.ref !== id)
        list.push(item(id, text, textOf(input.activeForm), 'pending'))
        updatedAt = ev.ts
        break
      }
      case 'TaskUpdate': {
        if (ev.status !== 'done' || list === null) break
        const id = textOf(input.taskId)
        if (id === null) break
        if (input.status === 'deleted') {
          list = list.filter((t) => t.ref !== id)
        } else {
          list = list.map((t) =>
            t.ref !== id
              ? t
              : item(t.ref, textOf(input.subject) ?? t.content, textOf(input.activeForm) ?? t.ongoing, statusOf(input.status) ?? t.standing),
          )
        }
        updatedAt = ev.ts
        break
      }
    }
  }
  if (list === null || list.length === 0) return null
  return { checklist: list, revisedTime: updatedAt }
}

function cut(s: string): string {
  const chars = Array.from(s)
  return chars.length > ACTIVE_MAX ? chars.slice(0, ACTIVE_MAX - 1).join('') + '…' : s
}

export function todoNow(events: readonly TodoEvent[]): TodoNow | null {
  const got = todosOf(events)
  if (got === null) return null
  const under = got.checklist.find((t) => t.standing === 'in_progress')
  return {
    ongoing: under ? cut(under.ongoing ?? under.content) : null,
    finishedCount: got.checklist.filter((t) => t.standing === 'completed').length,
    count: got.checklist.length,
  }
}
