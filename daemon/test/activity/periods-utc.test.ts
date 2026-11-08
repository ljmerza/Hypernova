process.env.TZ = 'UTC'
const { periodSuite } = await import('./periods-shared.ts')
periodSuite('UTC', [2026, 3, 8], 24)
