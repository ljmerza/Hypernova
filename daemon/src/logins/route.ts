// Saved accounts for the apps and the command (docs/PROTOCOL.md, "Saved accounts"): the list, and save, switch, rename, main and remove,
// for a paired device or the admin token, as the other settings. The work is logins/core.ts; this reads the request and answers.
// A switch asks first: without `sure: true` it checks everything and answers 403 `confirm_needed` in its own words, writing nothing.
import { Refusal, answer, type Exchange, type Route } from '../http/kit.ts'
import type { Logins } from './core.ts'

const PATH = /^\/api\/accounts(?:\/(claude|codex)\/(save|switch|rename|main|remove))?$/
const isObj = (v: unknown): v is Record<string, unknown> => typeof v === 'object' && v !== null && !Array.isArray(v)

export const accountsRoute = (logins: Logins): Route => async (call: Exchange) => {
  const m = PATH.exec(call.path)
  if (!m) return false
  const engine = m[1] as 'claude' | 'codex' | undefined
  const what = m[2]
  if (engine === undefined) {
    if (call.method !== 'GET') return false
    answer(call.res, 200, await logins.view())
    return true
  }
  if (call.method !== 'POST') return false
  const body: unknown = await call.body()
  const b = isObj(body) ? body : {}
  const account = typeof b.account === 'string' ? b.account : ''
  const missing = () => new Refusal(400, 'account_missing', 'Which account? Give its name or id.')
  switch (what) {
    case 'save':
      answer(call.res, 200, await logins.save(engine, typeof b.name === 'string' ? b.name : ''))
      return true
    case 'switch':
      if (b.main !== true && account === '') throw missing()
      answer(call.res, 200, await logins.switchTo(engine, b.main === true ? { main: true } : { account }, b.sure === true))
      return true
    case 'rename':
      if (account === '') throw missing()
      answer(call.res, 200, await logins.rename(engine, account, typeof b.name === 'string' ? b.name : ''))
      return true
    case 'main':
      if (account === '') throw missing()
      answer(call.res, 200, await logins.makeMain(engine, account))
      return true
    default:
      if (account === '') throw missing()
      answer(call.res, 200, await logins.remove(engine, account))
      return true
  }
}
