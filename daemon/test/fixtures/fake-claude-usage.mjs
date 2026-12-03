// Stand-in for Claude Code's interactive screen, as the daemon's /usage
// probe sees it in a hidden terminal. For tests only: it never touches a
// real account, a credentials file or the network.
//
// Switches: FAKE_USAGE_STATE (folder for run.json), FAKE_USAGE_SCREEN (the
// /usage screen's text file), CLAUDE_CONFIG_DIR (where it registers and
// writes its transcript). Imports only Node's built-in modules.

import { randomUUID } from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';

const ESC = '\x1b';
const PASTE_START = `${ESC}[200~`;
const PASTE_END = `${ESC}[201~`;
const RULE = '─'.repeat(100);
const TRUST_DELAY_MS = 300;
const LOADING_DELAY_MS = 600;

const args = process.argv.slice(2);
const cwd = process.cwd();
const pid = process.pid;
const startedAt = Date.now();
const sessionIdIndex = args.indexOf('--session-id');
const sessionId =
  sessionIdIndex >= 0 && sessionIdIndex + 1 < args.length ? args[sessionIdIndex + 1] : randomUUID();

const stateDir = process.env.FAKE_USAGE_STATE || null;
const screenFile = process.env.FAKE_USAGE_SCREEN || null;
const configDir = process.env.CLAUDE_CONFIG_DIR || null;
const registryFile = configDir ? path.join(configDir, 'sessions', `${pid}.json`) : null;

const ENV_KEYS = ['DISABLE_AUTOUPDATER', 'DISABLE_TELEMETRY', 'DISABLE_ERROR_REPORTING', 'LANG', 'LC_ALL'];

/** @type {'trust' | 'opening' | 'box' | 'usage'} */
let screen = 'trust';
let keys = '';
let typed = '';
let pending = ''; // an escape sequence cut off at the end of an input
let status = 'idle';
/** @type {NodeJS.Timeout | null} */
let timer = null;
let ended = false;

// Writes a file whole: readers never see half of it.
function writeAtomic(file, text) {
  const tmp = `${file}.${pid}.tmp`;
  fs.writeFileSync(tmp, text);
  fs.renameSync(tmp, file);
}

function writeRun() {
  if (!stateDir) return;
  /** @type {Record<string, string | null>} */
  const env = {};
  for (const key of ENV_KEYS) env[key] = process.env[key] ?? null;
  writeAtomic(path.join(stateDir, 'run.json'), `${JSON.stringify({ args, cwd, pid, env, keys })}\n`);
}

function writeRegistry() {
  if (!registryFile || ended) return;
  fs.mkdirSync(path.dirname(registryFile), { recursive: true });
  writeAtomic(
    registryFile,
    `${JSON.stringify({ pid, sessionId, cwd, startedAt, kind: 'interactive', status })}\n`,
  );
}

function setStatus(next) {
  status = next;
  writeRegistry();
}

function writeTranscript() {
  if (!configDir) return;
  const dir = path.join(configDir, 'projects', cwd.replace(/[^A-Za-z0-9]/g, '-'));
  fs.mkdirSync(dir, { recursive: true });
  const line = {
    type: 'user',
    cwd,
    sessionId,
    timestamp: new Date().toISOString(),
    message: { role: 'user', content: '<command-name>/usage</command-name>' },
  };
  fs.appendFileSync(path.join(dir, `${sessionId}.jsonl`), `${JSON.stringify(line)}\n`);
}

function out(text) {
  if (ended) return;
  try {
    process.stdout.write(text);
  } catch {
    // The terminal is gone; the hang-up will end us.
  }
}

function draw(lines) {
  out(`${ESC}[2J${ESC}[H${lines.join('\r\n')}`);
}

function drawTrust() {
  draw([
    'Do you trust the files in this folder?',
    '',
    cwd,
    '',
    '❯ Yes, I trust this folder',
    '  No, exit',
    '',
    'Enter to confirm · Esc to cancel',
  ]);
}

function drawBox() {
  const title = ' Claude Code v9.9.9 ';
  const width = title.length + 2;
  draw([
    `╭${'─'.repeat(width)}╮`,
    `│ ${title} │`,
    `╰${'─'.repeat(width)}╯`,
    '',
    RULE,
    `❯ ${typed}`,
    RULE,
    '  ? for shortcuts',
  ]);
}

function usageLines() {
  if (!screenFile) return [];
  let text;
  try {
    text = fs.readFileSync(screenFile, 'utf8');
  } catch {
    return [];
  }
  if (text.endsWith('\r\n')) text = text.slice(0, -2);
  else if (text.endsWith('\n')) text = text.slice(0, -1);
  return text.split(/\r?\n/);
}

function openUsage() {
  screen = 'usage';
  setStatus('busy');
  writeTranscript();
  draw(['Loading usage data…']);
  timer = setTimeout(() => {
    timer = null;
    if (screen === 'usage') draw(usageLines());
  }, LOADING_DELAY_MS);
}

function closeUsage() {
  if (timer) clearTimeout(timer);
  timer = null;
  screen = 'box';
  typed = '';
  setStatus('idle');
  drawBox();
}

function submit() {
  const command = typed.trim();
  typed = '';
  if (command === '/usage') openUsage();
  else drawBox();
}

// Is `text` (starting with ESC) an escape sequence not yet complete?
function incompleteEscape(text) {
  if (text === ESC) return true;
  if (text[1] !== '[') return false;
  return /^\x1b\[[0-9;?]*$/.test(text);
}

// Typing into the input box: printable text is added, paste markers and
// other escape sequences are taken out, a carriage return submits.
function enterText(data) {
  let text = pending + data;
  pending = '';
  let i = 0;
  while (i < text.length && screen === 'box') {
    const ch = text[i];
    if (ch === ESC) {
      const rest = text.slice(i);
      const match = /^\x1b\[[0-9;?]*[\x40-\x7e]/.exec(rest);
      if (match) {
        i += match[0].length; // paste markers, arrows and the like
        continue;
      }
      if (incompleteEscape(rest)) {
        pending = rest;
        break;
      }
      i += rest.startsWith(`${ESC}[`) ? 2 : 1;
      continue;
    }
    if (ch === '\r') {
      i += 1;
      submit();
      continue;
    }
    if (ch === '\x7f' || ch === '\b') {
      typed = [...typed].slice(0, -1).join('');
    } else if (ch >= ' ' || ch === '\t') {
      typed += ch;
    }
    i += 1;
  }
  if (screen === 'box') drawBox();
}

function onInput(data) {
  keys += data;
  writeRun();
  switch (screen) {
    case 'trust':
      if (data.includes('\r')) {
        screen = 'opening';
        timer = setTimeout(() => {
          timer = null;
          screen = 'box';
          drawBox();
        }, TRUST_DELAY_MS);
      }
      break;
    case 'opening':
      break;
    case 'box':
      enterText(data);
      break;
    case 'usage':
      if (data.includes(ESC) && !data.includes('[')) closeUsage();
      break;
  }
}

function end() {
  if (ended) return;
  ended = true;
  if (timer) clearTimeout(timer);
  if (registryFile) {
    try {
      fs.rmSync(registryFile, { force: true });
    } catch {
      // nothing more to do
    }
  }
  process.exit(0);
}

process.on('SIGHUP', end);
process.on('SIGTERM', end);
process.stdout.on('error', () => {});

writeRun();
writeRegistry();
if (process.stdin.isTTY) process.stdin.setRawMode(true);
process.stdin.setEncoding('utf8');
process.stdin.on('data', onInput);
process.stdin.on('end', end);
process.stdin.on('error', end);
out(`${ESC}[?2004h`);
drawTrust();
