// The terminal pages' text size (term/index.html with xterm.js, term-ghostty/index.html with
// Ghostty): a two-finger pinch makes it bigger or smaller, a two-finger double tap puts it back,
// and it's kept on this phone for every session. docs/DECISIONS.md, "Pinch to zoom the terminal".
//
// While a pinch is under way the page draws each size at once, but its new columns and rows wait:
// the page holds its resizes (holding) and hands them over once (settle) when the fingers have been
// off the glass for SETTLE_MS, so Claude Code redraws once rather than at every step.
//
// The page gives: store (get, set), quantum() (how wide a cell can grow by one step, in CSS
// pixels), advance() (a character's width per pixel of font size), begin() (a zoom starts here:
// take the terminal's size for this phone), apply(size), settle(). Optional, for tests: now,
// later(f, ms), cancel(id).
;(function (root) {
  'use strict'
  const MIN = 7
  const MAX = 24
  const DEFAULT = 11.5
  // After the last finger lifts, how long before the new size goes to the server.
  const SETTLE_MS = 300
  // A two-finger tap: both fingers down and up within TAP_MS, neither moving more than SLOP.
  const TAP_MS = 300
  // The second tap starts within DOUBLE_MS of the first one's end.
  const DOUBLE_MS = 400
  // How far the fingers' distance changes before it counts as a pinch, in CSS pixels.
  const SLOP = 12

  function TermZoom(o) {
    const now = o.now || (() => performance.now())
    const later = o.later || ((f, ms) => setTimeout(f, ms))
    const cancel = o.cancel || ((id) => clearTimeout(id))
    const clamp = (x) => Math.min(MAX, Math.max(MIN, x))
    // The kept size is used as it is (the default stays 11.5 exactly); a pinch snaps.
    let size = clamp(Number(o.store.get('fontSize')) || DEFAULT)
    let gesture = null
    let lastTap = -Infinity
    let holding = false
    let changed = false
    let timer = null
    let adv = 0

    /**
     * The nearest size whose cell is a whole number of [quantum]s wide, within the limits: on the
     * phone's pixels (xterm.js) or on whole CSS pixels (Ghostty, which rounds its cell to them), so
     * every column starts on a pixel and box-drawing lines meet without a seam.
     */
    function snap(x) {
      if (!adv) adv = o.advance() || 0.6
      const q = o.quantum()
      const lo = Math.round((MIN * adv) / q)
      const hi = Math.round((MAX * adv) / q)
      const w = Math.min(hi, Math.max(lo, Math.round((clamp(x) * adv) / q)))
      return (w * q) / adv
    }
    function hold() {
      if (timer !== null) { cancel(timer); timer = null }
      if (holding) return
      holding = true
      o.begin()
    }
    function set(next) {
      if (next === size) return
      size = next
      changed = true
      o.apply(size)
    }
    /** The new size goes out: kept, and the page's held resize sent once. */
    function done() {
      timer = null
      if (!holding) return
      holding = false
      if (changed) o.store.set('fontSize', String(size))
      changed = false
      o.settle()
    }
    function reset() {
      hold()
      set(DEFAULT)
    }

    const pts = (e) => Array.from(e.touches, (t) => ({ id: t.identifier, x: t.clientX, y: t.clientY }))
    const dist = (p) => Math.hypot(p[0].x - p[1].x, p[0].y - p[1].y)

    function start(e) {
      if (e.touches.length === 2) {
        if (timer !== null) { cancel(timer); timer = null }
        const p = pts(e)
        gesture = { from: p, d: dist(p), size, at: now(), pinch: false, moved: false, many: false }
      } else if (e.touches.length > 2 && gesture) gesture.many = true
    }
    function move(e) {
      if (!gesture || e.touches.length !== 2) return
      // Never a scroll, a selection or a click under two fingers.
      e.preventDefault()
      const p = pts(e)
      for (const t of p) {
        const f = gesture.from.find((s) => s.id === t.id)
        if (!f || Math.hypot(t.x - f.x, t.y - f.y) > SLOP) gesture.moved = true
      }
      const d = dist(p)
      if (!gesture.pinch) {
        if (Math.abs(d - gesture.d) <= SLOP) return
        // From here, so the text doesn't jump by the slop.
        gesture.pinch = true
        gesture.d = d
        hold()
      }
      if (gesture.d > 0) set(snap(gesture.size * (d / gesture.d)))
    }
    function end(e) {
      if (!gesture) return
      // No click or mouse report follows a two-finger touch (a touchcancel can't be stopped).
      if (e.cancelable) e.preventDefault()
      if (e.touches.length > 0) return
      const g = gesture
      gesture = null
      const t = now()
      if (e.type === 'touchend' && !g.pinch && !g.moved && !g.many && t - g.at < TAP_MS) {
        if (g.at - lastTap < DOUBLE_MS) { lastTap = -Infinity; reset() } else lastTap = t
      } else lastTap = -Infinity
      if (holding) timer = later(done, SETTLE_MS)
    }

    return {
      MIN, MAX, DEFAULT, SETTLE_MS,
      /** The text size now, in CSS pixels. */
      get size() { return size },
      /** A zoom is under way or settling: the page keeps its resizes to itself. */
      get holding() { return holding },
      snap,
      /** Sends a settling size at once (typing here comes after it). */
      flush() { if (holding && !gesture) { if (timer !== null) cancel(timer); done() } },
      /** Listens on [target] (the document), before the page's own finger handling. */
      attach(target) {
        target.addEventListener('touchstart', start, { passive: true, capture: true })
        target.addEventListener('touchmove', move, { passive: false, capture: true })
        target.addEventListener('touchend', end, { passive: false, capture: true })
        target.addEventListener('touchcancel', end, { passive: false, capture: true })
      },
    }
  }

  /** A character's width per pixel of font size, for [family], measured as xterm.js measures it. */
  TermZoom.advanceOf = function (family) {
    try {
      const ctx = document.createElement('canvas').getContext('2d')
      ctx.font = `100px ${family}`
      return ctx.measureText('W').width / 100
    } catch {
      return 0
    }
  }

  root.TermZoom = TermZoom
})(typeof window !== 'undefined' ? window : globalThis)
