// A long-sleeping child for ending.test.ts (K1): it waits a minute unless something ends it first.
setTimeout(() => {}, 60_000)
console.log('KIT sleeping')
