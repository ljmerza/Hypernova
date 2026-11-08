process.env.TZ = 'America/New_York'
const { periodSuite } = await import('./periods-shared.ts')
periodSuite('America/New_York spring forward', [2026, 3, 8], 23)
periodSuite('America/New_York fall back', [2026, 11, 1], 25)
