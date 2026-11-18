// The checklist page's inline style and script (qa.ts puts them into the one HTML document).
// The script is plain browser JavaScript with no libraries. It is kept in String.raw so its backslashes stay as written;
// it must not contain a backtick, a dollar sign followed by a brace, or a closing script tag.

export const QA_CSS = String.raw`
:root {
  color-scheme: dark;
  --bg: #14110E;
  --raised: #1B1814;
  --raised2: #221F1B;
  --hair: #2C2823;
  --text: #F5F2EB;
  --text2: #B5B0A6;
  --dim: #7A7468;
  --accent: #7FFFA0;
  --problem: #FF7878;
  --amber: #E8B341;
  --sans: 'Plus Jakarta Sans', system-ui, -apple-system, 'Segoe UI', Roboto, sans-serif;
  --mono: 'JetBrains Mono', ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
}
* { box-sizing: border-box; }
html { -webkit-text-size-adjust: 100%; text-size-adjust: 100%; }
body {
  margin: 0;
  background: var(--bg);
  color: var(--text);
  font-family: var(--sans);
  font-size: 15px;
  font-weight: 500;
  line-height: 1.5;
  -webkit-font-smoothing: antialiased;
}
.page {
  max-width: 760px;
  margin: 0 auto;
  padding: calc(env(safe-area-inset-top) + 28px) 16px calc(env(safe-area-inset-bottom) + 96px);
}
.wordmark { font-weight: 200; font-size: 22px; letter-spacing: 0.01em; color: var(--text); }
.wordmark .slash { color: var(--accent); }
h1 { font-size: 28px; font-weight: 700; line-height: 1.2; margin: 28px 0 8px; letter-spacing: -0.01em; }
.lead { color: var(--text2); margin: 0 0 8px; }
h2 {
  display: flex;
  align-items: center;
  gap: 10px;
  margin: 40px 0 14px;
  font-size: 10px;
  font-weight: 600;
  text-transform: uppercase;
  letter-spacing: 0.16em;
  color: var(--text2);
}
h2 .rule { flex: 1; height: 1px; background: var(--hair); min-width: 16px; }
h2 .count { font-family: var(--mono); font-weight: 400; font-size: 10px; letter-spacing: 0.04em; text-transform: none; color: var(--dim); white-space: nowrap; }
.card {
  background: var(--raised);
  border: 1px solid var(--hair);
  border-radius: 16px;
  padding: 16px;
  margin: 0 0 12px;
  transition: opacity 0.15s, border-color 0.15s;
}
.card.target { box-shadow: 0 0 0 1px rgba(127, 255, 160, 0.18); }
.card.pass { border-color: var(--accent); }
.card.fail { border-color: var(--problem); }
.card.skip { opacity: 0.5; }
.card h3 { margin: 0 0 6px; font-size: 15px; font-weight: 700; line-height: 1.35; }
.card .how { margin: 0 0 14px; color: var(--text2); white-space: pre-line; overflow-wrap: anywhere; }
.obs .buttons { margin: 12px 0 0; }
.buttons { display: flex; flex-wrap: wrap; gap: 8px; margin: 0 0 12px; }
button { font: inherit; color: inherit; cursor: pointer; -webkit-tap-highlight-color: transparent; }
.pill {
  height: 36px;
  padding: 0 16px;
  border-radius: 999px;
  border: 1px solid var(--hair);
  background: transparent;
  color: var(--text);
  font-weight: 600;
  font-size: 14px;
}
.pill:hover { background: var(--raised2); }
.pill:focus-visible { outline: 1px solid var(--accent); outline-offset: 2px; }
.pill.on.pass { background: var(--accent); border-color: var(--accent); color: var(--bg); }
.pill.on.fail { background: var(--problem); border-color: var(--problem); color: var(--bg); }
.pill.on.skip { background: var(--dim); border-color: var(--dim); color: var(--bg); }
.pill.quiet { color: var(--text2); }
.pill.danger { color: var(--problem); }
.pill.add { display: block; width: 100%; margin-top: 12px; color: var(--text2); border-style: dashed; }
textarea {
  display: block;
  width: 100%;
  min-height: 72px;
  resize: vertical;
  field-sizing: content;
  padding: 10px 12px;
  border-radius: 12px;
  border: 1px solid var(--hair);
  background: var(--bg);
  color: var(--text);
  font: inherit;
  line-height: 1.45;
}
textarea::placeholder { color: var(--dim); }
textarea:focus { outline: none; border-color: var(--accent); }
.shots { display: flex; flex-wrap: wrap; gap: 8px; }
.shots:not(:empty) { margin-top: 12px; }
.shot { position: relative; display: inline-block; }
.shot a { display: block; }
.shot img { display: block; height: 96px; width: auto; max-width: 220px; object-fit: cover; border-radius: 10px; border: 1px solid var(--hair); background: var(--raised2); }
.shot .x {
  position: absolute;
  top: -6px;
  right: -6px;
  width: 24px;
  height: 24px;
  padding: 0;
  border-radius: 999px;
  border: 1px solid var(--hair);
  background: var(--raised2);
  color: var(--text2);
  font-size: 12px;
  line-height: 22px;
  text-align: center;
}
.shot .x:hover { color: var(--problem); }
.empty, .error { color: var(--dim); font-family: var(--mono); font-size: 12px; margin: 40px 0; }
.error { color: var(--amber); }
#bar {
  position: fixed;
  left: 0;
  right: 0;
  bottom: 0;
  display: flex;
  justify-content: center;
  align-items: center;
  gap: 18px;
  padding: 12px 16px calc(env(safe-area-inset-bottom) + 12px);
  background: rgba(20, 17, 14, 0.78);
  -webkit-backdrop-filter: blur(14px);
  backdrop-filter: blur(14px);
  border-top: 1px solid var(--hair);
  font-family: var(--mono);
  font-size: 12px;
  color: var(--text2);
  z-index: 10;
}
#bar .pass { color: var(--accent); }
#bar .fail { color: var(--problem); }
#bar .saved { color: var(--dim); opacity: 0; transition: opacity 0.3s; min-width: 5em; }
#bar .saved.show { opacity: 1; }
#bar .saved.bad { color: var(--amber); }
`

// The pieces the script draws with, copied for each section, card and screenshot. Text from the checklist or
// the results is only ever put into them as text.
export const QA_TEMPLATES = `<template id="t-section"><section class="section"><h2><span class="title"></span><span class="rule"></span><span class="count"></span></h2></section></template>
<template id="t-item"><div class="card item"><h3></h3><p class="how"></p><div class="buttons"><button type="button" class="pill pass" data-status="pass" aria-pressed="false">Works</button><button type="button" class="pill fail" data-status="fail" aria-pressed="false">Problem</button><button type="button" class="pill skip" data-status="skip" aria-pressed="false">Skip</button><button type="button" class="pill quiet shot-add">Add screenshot</button></div><textarea rows="2" placeholder="What did you see? (optional)"></textarea><div class="shots"></div></div></template>
<template id="t-observations"><section class="section observations"><h2><span class="title">Your own observations</span><span class="rule"></span><span class="count">anything else</span></h2><button type="button" class="pill add">Add an observation</button></section></template>
<template id="t-obs"><div class="card obs"><textarea rows="2" placeholder="What did you notice?"></textarea><div class="buttons"><button type="button" class="pill quiet shot-add">Add screenshot</button><button type="button" class="pill danger delete">Delete</button></div><div class="shots"></div></div></template>
<template id="t-shot"><span class="shot"><a target="_blank" rel="noopener"><img alt="screenshot" loading="lazy"></a><button type="button" class="x" title="Remove" aria-label="Remove">✕</button></span></template>`

export const QA_SCRIPT = String.raw`
'use strict';

// Every request goes to a path relative to the page (/qa?k=...) and carries the page's own query (the key).
function withKey(path) {
  var query = String(location.search || '').replace(/^\?/, '');
  if (!query) return path;
  return path + (path.indexOf('?') >= 0 ? '&' : '?') + query;
}

var TYPE_PAUSE_MS = 600;

var state = null;          // { checklist, results } as last answered by the server
var pasteTarget = null;    // 'item id' or 'obs:<observation id>': where a pasted image goes
var pickerTarget = null;   // the same, for the open file picker
var drafts = {};           // text box key -> text typed but not yet saved
var timers = {};           // text box key -> pending save timer
var boxes = {};            // text box key -> its element in the last drawing
var flashTimer = null;

function own(obj, key) {
  return obj !== null && typeof obj === 'object' && Object.prototype.hasOwnProperty.call(obj, key);
}

function el(tag, className, text) {
  var e = document.createElement(tag);
  if (className) e.className = className;
  if (text !== undefined && text !== null) e.textContent = String(text);
  return e;
}

function itemResult(id) {
  var items = state && state.results && state.results.items;
  var r = own(items, id) ? items[id] : null;
  return r && typeof r === 'object' ? r : { status: null, note: '', shots: [] };
}

function observations() {
  var list = state && state.results && state.results.observations;
  return Array.isArray(list) ? list.filter(function (o) { return o && typeof o === 'object' && typeof o.id === 'string'; }) : [];
}

function shotsOf(r) {
  return Array.isArray(r.shots) ? r.shots.filter(function (s) { return typeof s === 'string'; }) : [];
}

// ---- talking to the server

function flash(text, bad) {
  var s = document.getElementById('saved');
  s.textContent = text;
  s.classList.toggle('bad', !!bad);
  s.classList.add('show');
  clearTimeout(flashTimer);
  flashTimer = setTimeout(function () { s.classList.remove('show'); }, bad ? 4000 : 1400);
}

function request(path, init) {
  return fetch(withKey(path), Object.assign({ credentials: 'same-origin', cache: 'no-store' }, init || {})).then(function (res) {
    if (!res.ok) throw new Error('HTTP ' + res.status);
    return res;
  });
}

function load() {
  return request('qa/state').then(function (res) { return res.json(); }).then(function (answer) {
    state = answer;
    draw();
  }).catch(function () {
    if (!state) {
      var list = document.getElementById('list');
      list.replaceChildren(el('p', 'error', 'Could not load the checklist. Reload the page to try again.'));
    }
    flash('not loaded', true);
  });
}

// Saves a change; the answer is the whole results, drawn again. Resolves to true when it saved.
function save(body) {
  return request('qa/save', {
    method: 'POST',
    headers: { 'content-type': 'application/json' },
    body: JSON.stringify(body)
  }).then(function (res) { return res.json(); }).then(function (results) {
    if (state) state.results = results;
    draw();
    flash('saved');
    return true;
  }).catch(function () {
    flash('not saved', true);
    return false;
  });
}

// Uploads images one after another, then loads the state again.
function upload(files, target) {
  if (!files.length || !target) return Promise.resolve();
  var path = 'qa/shot?target=' + encodeURIComponent(target);
  var failed = false;
  var chain = Promise.resolve();
  files.forEach(function (file) {
    chain = chain.then(function () {
      flash('uploading');
      return request(path, {
        method: 'POST',
        headers: { 'content-type': file.type || 'image/png' },
        body: file
      }).catch(function () { failed = true; });
    });
  });
  return chain.then(load).then(function () {
    if (failed) flash('not saved', true); else flash('saved');
  });
}

// A text box saves 600 ms after typing stops; what's typed meanwhile is kept across drawings.
function typed(key, text, bodyFor) {
  drafts[key] = text;
  clearTimeout(timers[key]);
  timers[key] = setTimeout(function () {
    delete timers[key];
    var sent = drafts[key];
    save(bodyFor(sent)).then(function (ok) {
      if (ok && drafts[key] === sent && !timers[key]) {
        delete drafts[key];
      }
    });
  }, TYPE_PAUSE_MS);
}

// ---- drawing

function setTarget(target) {
  pasteTarget = target;
  var cards = document.querySelectorAll('.card');
  for (var i = 0; i < cards.length; i++) {
    cards[i].classList.toggle('target', cards[i].__target === target);
  }
}

// A fresh copy of one of the page's <template>s.
function clone(id) {
  return document.getElementById(id).content.firstElementChild.cloneNode(true);
}

function makeCard(templateId, target) {
  var card = clone(templateId);
  card.__target = target;
  if (pasteTarget === target) card.classList.add('target');
  card.addEventListener('click', function () { setTarget(target); });
  card.addEventListener('focusin', function () { setTarget(target); });
  card.querySelector('.shot-add').addEventListener('click', function () {
    pickerTarget = target;
    setTarget(target);
    var picker = document.getElementById('picker');
    picker.value = '';
    picker.click();
  });
  return card;
}

function textBox(box, key, saved, bodyFor) {
  box.value = own(drafts, key) ? drafts[key] : (typeof saved === 'string' ? saved : '');
  box.addEventListener('input', function () { typed(key, box.value, bodyFor); });
  boxes[key] = box;
}

function fillShots(row, names, itemId) {
  names.forEach(function (name) {
    var shot = clone('t-shot');
    var href = withKey('qa/shot/' + encodeURIComponent(name));
    shot.querySelector('a').href = href;
    shot.querySelector('img').src = href;
    var x = shot.querySelector('.x');
    if (itemId === null) {
      x.remove();
    } else {
      x.addEventListener('click', function (e) {
        e.preventDefault();
        save({ item: itemId, removeShot: name });
      });
    }
    row.appendChild(shot);
  });
}

function itemCard(item) {
  var id = String(item.id);
  var r = itemResult(id);
  var card = makeCard('t-item', id);
  if (r.status === 'pass' || r.status === 'fail' || r.status === 'skip') card.classList.add(r.status);
  card.querySelector('h3').textContent = String(item.title);
  var how = card.querySelector('.how');
  if (item.how) how.textContent = String(item.how); else how.remove();
  var buttons = card.querySelectorAll('[data-status]');
  for (var i = 0; i < buttons.length; i++) {
    (function (b) {
      var status = b.getAttribute('data-status');
      var on = r.status === status;
      b.classList.toggle('on', on);
      b.setAttribute('aria-pressed', on ? 'true' : 'false');
      b.addEventListener('click', function () {
        save({ item: id, status: on ? null : status });
      });
    })(buttons[i]);
  }
  textBox(card.querySelector('textarea'), 'note:' + id, r.note, function (text) {
    return { item: id, note: text };
  });
  fillShots(card.querySelector('.shots'), shotsOf(r), id);
  return card;
}

function observationCard(o) {
  var id = o.id;
  var target = 'obs:' + id;
  var card = makeCard('t-obs', target);
  textBox(card.querySelector('textarea'), target, o.text, function (text) {
    return { observation: { id: id, text: text } };
  });
  card.querySelector('.delete').addEventListener('click', function (e) {
    e.stopPropagation();
    clearTimeout(timers[target]);
    delete timers[target];
    delete drafts[target];
    if (pasteTarget === target) pasteTarget = null;
    save({ observation: { id: id, delete: true } });
  });
  fillShots(card.querySelector('.shots'), shotsOf(o), null);
  return card;
}

function randomId() {
  var chars = 'abcdefghijklmnopqrstuvwxyz0123456789';
  var bytes = new Uint8Array(8);
  crypto.getRandomValues(bytes);
  var out = '';
  for (var i = 0; i < bytes.length; i++) out += chars[bytes[i] % chars.length];
  return out;
}

function addObservation() {
  var id = randomId();
  pasteTarget = 'obs:' + id;
  save({ observation: { id: id, text: '' } }).then(function (ok) {
    if (!ok) return;
    var box = boxes['obs:' + id];
    if (box) {
      box.focus({ preventScroll: true });
      box.scrollIntoView({ block: 'nearest' });
    }
  });
}

function drawCounts() {
  var pass = 0, fail = 0, left = 0;
  var sections = state && Array.isArray(state.checklist) ? state.checklist : [];
  sections.forEach(function (s) {
    (s.items || []).forEach(function (item) {
      var status = itemResult(String(item.id)).status;
      if (status === 'pass') pass++;
      else if (status === 'fail') fail++;
      if (status !== 'pass' && status !== 'fail' && status !== 'skip') left++;
    });
  });
  document.getElementById('count-pass').textContent = pass + ' pass';
  document.getElementById('count-fail').textContent = fail + ' fail';
  document.getElementById('count-left').textContent = left + ' left';
}

// Draws everything from the state, keeping the reading position and the text box being typed in.
function draw() {
  if (!state) return;
  var active = document.activeElement;
  var activeKey = null, selStart = 0, selEnd = 0;
  Object.keys(boxes).forEach(function (k) { if (boxes[k] === active) activeKey = k; });
  if (activeKey !== null) { selStart = active.selectionStart; selEnd = active.selectionEnd; }
  var x = window.scrollX, y = window.scrollY;

  boxes = {};
  var list = document.getElementById('list');
  var parts = [];
  var sections = Array.isArray(state.checklist) ? state.checklist : [];
  sections.forEach(function (s) {
    var items = Array.isArray(s.items) ? s.items : [];
    var section = clone('t-section');
    section.querySelector('.title').textContent = String(s.title);
    section.querySelector('.count').textContent = items.length + ' checks';
    items.forEach(function (item) { section.appendChild(itemCard(item)); });
    parts.push(section);
  });
  var mine = clone('t-observations');
  var obs = observations();
  if (pasteTarget && pasteTarget.indexOf('obs:') === 0 && !obs.some(function (o) { return 'obs:' + o.id === pasteTarget; })) {
    pasteTarget = null;
  }
  var addButton = mine.querySelector('.add');
  obs.forEach(function (o) { mine.insertBefore(observationCard(o), addButton); });
  addButton.addEventListener('click', addObservation);
  parts.push(mine);
  list.replaceChildren.apply(list, parts);
  drawCounts();

  if (activeKey !== null && boxes[activeKey]) {
    var box = boxes[activeKey];
    box.focus({ preventScroll: true });
    try { box.setSelectionRange(selStart, selEnd); } catch (e) { /* not a text box any more */ }
  }
  window.scrollTo(x, y);
}

// ---- start

function imagesFrom(data) {
  var files = [];
  if (!data) return files;
  var items = data.items || [];
  for (var i = 0; i < items.length; i++) {
    if (items[i].kind === 'file' && /^image\//.test(items[i].type)) {
      var f = items[i].getAsFile();
      if (f) files.push(f);
    }
  }
  if (!files.length && data.files) {
    for (var j = 0; j < data.files.length; j++) {
      if (/^image\//.test(data.files[j].type)) files.push(data.files[j]);
    }
  }
  return files;
}

function start() {
  var picker = document.getElementById('picker');
  picker.addEventListener('change', function () {
    var files = Array.prototype.slice.call(picker.files || []);
    var target = pickerTarget;
    pickerTarget = null;
    upload(files, target);
  });
  document.addEventListener('paste', function (e) {
    var files = imagesFrom(e.clipboardData);
    if (!files.length || !pasteTarget) return;
    e.preventDefault();
    upload(files, pasteTarget);
  });
  load();
}

if (typeof document !== 'undefined' && typeof document.getElementById === 'function') start();
`
