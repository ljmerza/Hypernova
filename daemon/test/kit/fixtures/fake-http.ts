// A recording fake of the server's HTTP module: one listener on the API port answering GET /api/health.
import { createServer } from 'node:http'
import { fake } from './fake-state.ts'

fake.httpLoads++

export function openListeners(): () => Promise<void> {
  const api = Number(process.env.HYPERNOVA_API_PORT)
  const plan = fake.plans.get(api) ?? {}
  fake.opens.push(api)
  let asked = 0
  const server = createServer((req, res) => {
    if (req.url !== '/api/health') return void res.writeHead(404).end()
    fake.health.push({ port: api, method: req.method ?? '', headers: req.headers })
    res.writeHead(plan.health ? plan.health(asked++) : 200).end()
  })
  const listen = (): void => void server.listen(api, '127.0.0.1')
  const timer = plan.listenAfter ? setTimeout(listen, plan.listenAfter) : undefined
  if (!timer) listen()
  const stop = async (): Promise<void> => {
    fake.open.delete(stop)
    fake.stops.push(api)
    clearTimeout(timer)
    server.closeAllConnections()
    if (server.listening) await new Promise<void>((done) => server.close(() => done()))
  }
  fake.open.add(stop)
  return stop
}
