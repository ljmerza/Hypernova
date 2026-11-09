import { openResumeTracker } from '../../src/resume/tracker.ts'
import { makeWorld } from './fakes.ts'

export function setup(opts: { stored?: unknown; noStart?: boolean } = {}) {
  const W = makeWorld(opts)
  const t = openResumeTracker(W.host)
  if (!opts.noStart) t.start()
  return { ...W, t, entry: (sid: string) => W.lastSaved().find((e) => e.sid === sid) }
}
