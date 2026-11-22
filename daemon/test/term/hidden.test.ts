import { test, after } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {
  HIDDEN_MARK,
  hiddenDir,
  isHiddenCwd,
  encodeProjectDir,
  transcriptDirs,
  deleteHiddenTranscript,
} from '../../src/term/hidden.ts';

const MARK_CONTENT = 'Hypernova starts Claude Code in this folder for its own usage check. Nothing in it belongs to you; leave it alone.\n';
const IS_ROOT = typeof process.getuid === 'function' && process.getuid() === 0;
const UUID = '0123abcd-4567-89ef-0123-456789abcdef';
const UUID2 = 'fedcba98-7654-3210-fedc-ba9876543210';

const roots: string[] = [];
function tmp(): string {
  const d = fs.mkdtempSync(path.join(os.tmpdir(), 'hidden-test-'));
  roots.push(d);
  return d;
}
after(() => {
  for (const r of roots) {
    // restore permissions that tests may have removed, then clean up
    const fix = (p: string): void => {
      try { fs.chmodSync(p, 0o700); } catch {}
      let entries: fs.Dirent[] = [];
      try { entries = fs.readdirSync(p, { withFileTypes: true }); } catch {}
      for (const e of entries) if (e.isDirectory()) fix(path.join(p, e.name));
    };
    fix(r);
    fs.rmSync(r, { recursive: true, force: true });
  }
});

const mode = (p: string): number => fs.statSync(p).mode & 0o777;

/** Snapshot of every entry under a folder (path -> kind + content) to prove nothing changed. */
function snapshot(root: string): Record<string, string> {
  const out: Record<string, string> = {};
  const walk = (p: string): void => {
    const st = fs.lstatSync(p);
    const rel = path.relative(root, p) || '.';
    if (st.isSymbolicLink()) out[rel] = 'link:' + fs.readlinkSync(p);
    else if (st.isDirectory()) {
      out[rel] = 'dir:' + (st.mode & 0o777).toString(8);
      for (const n of fs.readdirSync(p)) walk(path.join(p, n));
    } else out[rel] = 'file:' + fs.readFileSync(p, 'utf8');
  };
  walk(root);
  return out;
}

test('HIDDEN_MARK is .hypernova-hidden', () => {
  assert.equal(HIDDEN_MARK, '.hypernova-hidden');
});

test('hiddenDir makes folders 0700, writes the marker 0600, is idempotent and leaves existing markers alone', () => {
  const base = tmp();
  const dir = path.join(base, 'a', 'b', 'c');
  const ret = hiddenDir(dir);
  assert.equal(ret, dir);
  for (const p of [path.join(base, 'a'), path.join(base, 'a', 'b'), dir]) assert.equal(mode(p), 0o700, p);
  const marker = path.join(dir, HIDDEN_MARK);
  assert.equal(fs.readFileSync(marker, 'utf8'), MARK_CONTENT);
  assert.equal(mode(marker), 0o600);

  // run twice: marker not rewritten
  fs.writeFileSync(marker, 'changed');
  assert.equal(hiddenDir(dir), dir);
  assert.equal(fs.readFileSync(marker, 'utf8'), 'changed');

  // existing folder keeps its mode
  const existing = path.join(base, 'existing');
  fs.mkdirSync(existing);
  fs.chmodSync(existing, 0o755);
  assert.equal(hiddenDir(existing), existing);
  assert.equal(mode(existing), 0o755);
  assert.equal(fs.readFileSync(path.join(existing, HIDDEN_MARK), 'utf8'), MARK_CONTENT);

  // pre-existing marker with other content and mode is untouched
  const pre = path.join(base, 'pre');
  fs.mkdirSync(pre);
  fs.writeFileSync(path.join(pre, HIDDEN_MARK), 'other');
  fs.chmodSync(path.join(pre, HIDDEN_MARK), 0o644);
  hiddenDir(pre);
  assert.equal(fs.readFileSync(path.join(pre, HIDDEN_MARK), 'utf8'), 'other');
  assert.equal(mode(path.join(pre, HIDDEN_MARK)), 0o644);

  // a trailing slash still returns the exact same string
  const slash = path.join(base, 'slash') + '/';
  assert.equal(hiddenDir(slash), slash);

  // a path under a regular file throws
  const file = path.join(base, 'file');
  fs.writeFileSync(file, 'x');
  assert.throws(() => hiddenDir(path.join(file, 'sub')));
});

test('isHiddenCwd recognises marked folders and never throws', () => {
  const base = tmp();
  assert.equal(isHiddenCwd(null), false);
  assert.equal(isHiddenCwd(undefined), false);
  assert.equal(isHiddenCwd(''), false);
  assert.equal(isHiddenCwd(path.join(base, 'missing')), false);
  const file = path.join(base, 'file');
  fs.writeFileSync(file, 'x');
  assert.equal(isHiddenCwd(file), false);
  const plain = path.join(base, 'plain');
  fs.mkdirSync(plain);
  assert.equal(isHiddenCwd(plain), false);
  hiddenDir(plain);
  assert.equal(isHiddenCwd(plain), true);

  const linked = path.join(base, 'linked');
  fs.mkdirSync(linked);
  fs.symlinkSync(file, path.join(linked, HIDDEN_MARK));
  assert.equal(isHiddenCwd(linked), true);

  const dangling = path.join(base, 'dangling');
  fs.mkdirSync(dangling);
  fs.symlinkSync(path.join(base, 'nowhere'), path.join(dangling, HIDDEN_MARK));
  assert.equal(isHiddenCwd(dangling), false);

  assert.equal(isHiddenCwd('/x'.repeat(5000)), false);
  assert.equal(isHiddenCwd('bad\0path'), false);

  if (!IS_ROOT) {
    const locked = path.join(base, 'locked');
    const inner = path.join(locked, 'inner');
    hiddenDir(inner);
    fs.chmodSync(locked, 0o000);
    try {
      assert.equal(isHiddenCwd(inner), false);
    } finally {
      fs.chmodSync(locked, 0o700);
    }
  }
});

test('encodeProjectDir replaces every non-alphanumeric code unit with -', () => {
  assert.equal(encodeProjectDir('/srv/my app.v2'), '-srv-my-app-v2');
  assert.equal(encodeProjectDir('/home/ada/Café'), '-home-ada-Caf-');
  assert.equal(encodeProjectDir('a😀b'), 'a--b');
  assert.equal(encodeProjectDir(''), '');
  assert.equal(encodeProjectDir('abcXYZ0129'), 'abcXYZ0129');
  for (const p of ['/tmp/some folder/x.y.z', '/Ünïcödé/naïve', '/emoji/🚀 launch', '_-~!@#$%^&*()']) {
    const e = encodeProjectDir(p);
    assert.equal(e.length, p.length, p);
    assert.match(e, /^[A-Za-z0-9-]*$/);
  }
});

test('transcriptDirs lists the cwd folder and its real-path folder', () => {
  const base = tmp();
  const config = path.join(base, 'config');
  const real = path.join(base, 'real');
  fs.mkdirSync(real);
  const realResolved = fs.realpathSync(real);
  const first = path.join(config, 'projects', encodeProjectDir(realResolved));
  assert.deepEqual(transcriptDirs(config, realResolved), [first]);

  const link = path.join(realResolved + '-link');
  fs.symlinkSync(realResolved, link);
  roots.push(link);
  assert.deepEqual(transcriptDirs(config, link), [
    path.join(config, 'projects', encodeProjectDir(link)),
    first,
  ]);

  const missing = path.join(base, 'missing');
  assert.deepEqual(transcriptDirs(config, missing), [path.join(config, 'projects', encodeProjectDir(missing))]);

  const dirs = transcriptDirs(config + '/', realResolved);
  assert.deepEqual(dirs, [first]);
  for (const d of dirs) assert.ok(!d.includes('//'));

  assert.doesNotThrow(() => transcriptDirs(config, ''));
  const file = path.join(base, 'f');
  fs.writeFileSync(file, '');
  assert.doesNotThrow(() => transcriptDirs(config, path.join(file, 'x')));
  assert.equal(transcriptDirs(config, path.join(file, 'x')).length, 1);
  assert.doesNotThrow(() => transcriptDirs(config, 'nul\0'));
});

interface Setup { base: string; config: string; projects: string; cwd: string; dir: string; }
function setup(): Setup {
  const base = tmp();
  const config = path.join(base, 'config');
  const projects = path.join(config, 'projects');
  fs.mkdirSync(path.join(base, 'work', 'proj'), { recursive: true });
  const cwd = fs.realpathSync(path.join(base, 'work', 'proj'));
  const dir = path.join(projects, encodeProjectDir(cwd));
  fs.mkdirSync(dir, { recursive: true });
  return { base, config, projects, cwd, dir };
}

test('deleteHiddenTranscript deletes exactly the transcript', () => {
  const s = setup();
  fs.writeFileSync(path.join(s.dir, UUID + '.jsonl'), 't');
  fs.writeFileSync(path.join(s.dir, UUID2 + '.jsonl'), 'other');
  fs.writeFileSync(path.join(s.projects, UUID + '.jsonl'), 'same name');
  assert.equal(deleteHiddenTranscript(s.config, s.cwd, UUID), true);
  assert.equal(fs.existsSync(path.join(s.dir, UUID + '.jsonl')), false);
  assert.equal(fs.readFileSync(path.join(s.dir, UUID2 + '.jsonl'), 'utf8'), 'other');
  assert.equal(fs.readFileSync(path.join(s.projects, UUID + '.jsonl'), 'utf8'), 'same name');
  assert.ok(fs.existsSync(s.dir));
});

test('deleteHiddenTranscript removes the folder only when empty and not recorded as existing', () => {
  // recorded as existing: stays even when empty
  let s = setup();
  fs.writeFileSync(path.join(s.dir, UUID + '.jsonl'), 't');
  assert.equal(deleteHiddenTranscript(s.config, s.cwd, UUID, { [s.dir]: true }), true);
  assert.ok(fs.statSync(s.dir).isDirectory());
  assert.deepEqual(fs.readdirSync(s.dir), []);

  // recorded as not existing: empty folder goes
  s = setup();
  fs.writeFileSync(path.join(s.dir, UUID + '.jsonl'), 't');
  assert.equal(deleteHiddenTranscript(s.config, s.cwd, UUID, { [s.dir]: false }), true);
  assert.equal(fs.existsSync(s.dir), false);
  assert.ok(fs.existsSync(s.projects));

  // missing from the record: empty folder goes
  s = setup();
  fs.writeFileSync(path.join(s.dir, UUID + '.jsonl'), 't');
  assert.equal(deleteHiddenTranscript(s.config, s.cwd, UUID), true);
  assert.equal(fs.existsSync(s.dir), false);

  // folder with something else in it stays
  s = setup();
  fs.writeFileSync(path.join(s.dir, UUID + '.jsonl'), 't');
  fs.mkdirSync(path.join(s.dir, 'sub'));
  fs.writeFileSync(path.join(s.dir, 'sub', 'x'), 'x');
  assert.equal(deleteHiddenTranscript(s.config, s.cwd, UUID, {}), true);
  assert.ok(fs.existsSync(path.join(s.dir, 'sub', 'x')));
});

test('deleteHiddenTranscript rejects anything that is not a session id', () => {
  const s = setup();
  fs.writeFileSync(path.join(s.dir, UUID + '.jsonl'), 't');
  fs.writeFileSync(path.join(s.projects, UUID + '.jsonl'), 't');
  fs.writeFileSync(path.join(s.dir, 'notes.jsonl'), 'n');
  fs.writeFileSync(path.join(s.dir, UUID.slice(1) + '.jsonl'), 'n');
  const before = snapshot(s.base);
  const bad = [
    '../' + UUID,
    UUID + '/../' + UUID,
    UUID + 'x',
    UUID.slice(1),
    'notes',
    '',
    UUID.slice(0, 8) + ' ' + UUID.slice(9),
    ' ' + UUID,
    UUID + '\n',
    UUID.replace(/-/g, ''),
    'g123abcd-4567-89ef-0123-456789abcdef',
  ];
  for (const id of bad) {
    assert.equal(deleteHiddenTranscript(s.config, s.cwd, id), false, JSON.stringify(id));
  }
  assert.deepEqual(snapshot(s.base), before);

  const upper = UUID.toUpperCase();
  fs.writeFileSync(path.join(s.dir, upper + '.jsonl'), 'u');
  assert.equal(deleteHiddenTranscript(s.config, s.cwd, upper, { [s.dir]: true }), true);
  assert.equal(fs.existsSync(path.join(s.dir, upper + '.jsonl')), false);
});

test('deleteHiddenTranscript never follows or deletes a symbolic link at the transcript name', () => {
  const s = setup();
  const outside = path.join(s.base, 'outside.jsonl');
  fs.writeFileSync(outside, 'outside');
  fs.symlinkSync(outside, path.join(s.dir, UUID + '.jsonl'));
  const before = snapshot(s.base);
  assert.equal(deleteHiddenTranscript(s.config, s.cwd, UUID), false);
  assert.deepEqual(snapshot(s.base), before);

  const s2 = setup();
  const inside = path.join(s2.dir, 'inside.jsonl');
  fs.writeFileSync(inside, 'inside');
  fs.symlinkSync(inside, path.join(s2.dir, UUID + '.jsonl'));
  const before2 = snapshot(s2.base);
  assert.equal(deleteHiddenTranscript(s2.config, s2.cwd, UUID), false);
  assert.deepEqual(snapshot(s2.base), before2);
});

test('deleteHiddenTranscript leaves a folder at the transcript name', () => {
  const s = setup();
  fs.mkdirSync(path.join(s.dir, UUID + '.jsonl'));
  const before = snapshot(s.base);
  assert.equal(deleteHiddenTranscript(s.config, s.cwd, UUID), false);
  assert.deepEqual(snapshot(s.base), before);
});

test('deleteHiddenTranscript with no transcript or no folder answers false and changes nothing', () => {
  const s = setup();
  fs.writeFileSync(path.join(s.dir, 'other.jsonl'), 'o');
  const before = snapshot(s.base);
  assert.equal(deleteHiddenTranscript(s.config, s.cwd, UUID), false);
  assert.deepEqual(snapshot(s.base), before);

  const base = tmp();
  const before2 = snapshot(base);
  assert.doesNotThrow(() => {
    assert.equal(deleteHiddenTranscript(path.join(base, 'noconfig'), path.join(base, 'nocwd'), UUID), false);
    assert.equal(deleteHiddenTranscript(base, base, UUID), false);
    assert.equal(deleteHiddenTranscript(base, '', UUID), false);
  });
  assert.deepEqual(snapshot(base), before2);
});

test('deleteHiddenTranscript does not touch projects itself when cwd encodes to nothing', () => {
  const s = setup();
  fs.writeFileSync(path.join(s.projects, UUID + '.jsonl'), 'p');
  const before = snapshot(s.base);
  assert.equal(deleteHiddenTranscript(s.config, '', UUID), false);
  assert.deepEqual(snapshot(s.base), before);
});

test('deleteHiddenTranscript through a symbolic-link cwd finds the real-path folder', () => {
  const s = setup();
  const link = path.join(s.base, 'linkcwd');
  fs.symlinkSync(s.cwd, link);
  const linkDir = path.join(s.projects, encodeProjectDir(link));
  assert.deepEqual(transcriptDirs(s.config, link), [linkDir, s.dir]);

  fs.writeFileSync(path.join(s.dir, UUID + '.jsonl'), 'real');
  assert.equal(deleteHiddenTranscript(s.config, link, UUID, { [s.dir]: true }), true);
  assert.equal(fs.existsSync(path.join(s.dir, UUID + '.jsonl')), false);

  fs.mkdirSync(linkDir);
  fs.writeFileSync(path.join(s.dir, UUID + '.jsonl'), 'real');
  fs.writeFileSync(path.join(linkDir, UUID + '.jsonl'), 'link');
  assert.equal(deleteHiddenTranscript(s.config, link, UUID), true);
  assert.equal(fs.existsSync(linkDir), false);
  assert.equal(fs.existsSync(s.dir), false);
});

test('deleteHiddenTranscript skips a project folder that resolves outside projects', () => {
  const s = setup();
  const elsewhere = path.join(s.base, 'elsewhere');
  fs.mkdirSync(elsewhere);
  fs.writeFileSync(path.join(elsewhere, UUID + '.jsonl'), 'e');
  fs.rmdirSync(s.dir);
  fs.symlinkSync(elsewhere, s.dir);
  const before = snapshot(s.base);
  assert.equal(deleteHiddenTranscript(s.config, s.cwd, UUID), false);
  assert.deepEqual(snapshot(s.base), before);
});

test('deleteHiddenTranscript in a read-only folder does not throw and keeps the file', { skip: IS_ROOT }, () => {
  const s = setup();
  const f = path.join(s.dir, UUID + '.jsonl');
  fs.writeFileSync(f, 't');
  fs.chmodSync(s.dir, 0o500);
  try {
    let r: boolean | undefined;
    assert.doesNotThrow(() => { r = deleteHiddenTranscript(s.config, s.cwd, UUID); });
    assert.equal(r, false);
    assert.equal(fs.readFileSync(f, 'utf8'), 't');
  } finally {
    fs.chmodSync(s.dir, 0o700);
  }
});

test('CHANGE-1 and CHANGE-2: marker content is the new one-line sentence, at most 120 characters plus one newline', () => {
  const base = tmp();
  const dir = path.join(base, 'm');
  hiddenDir(dir);
  const content = fs.readFileSync(path.join(dir, HIDDEN_MARK), 'utf8');
  assert.equal(content, 'Hypernova starts Claude Code in this folder for its own usage check. Nothing in it belongs to you; leave it alone.\n');
  assert.ok(content.endsWith('\n') && !content.endsWith('\n\n'));
  const line = content.slice(0, -1);
  assert.ok(!line.includes('\n') && !line.includes('\r'));
  assert.ok(line.length <= 120, `length ${line.length}`);
  const OLD = 'Hypernova runs Claude Code here for itself (the usage probe). Nothing here is yours.';
  assert.notEqual(content, OLD + '\n');
  // CHANGE-2: apart from the names, no run of three or more words is shared with the SPEC's old sentence.
  // The names are kept as single tokens, so a run that includes a name also counts (stricter than required).
  const words = (t: string): string[] =>
    t.replace(/Claude Code/g, 'CLAUDECODE').toLowerCase().split(/[^a-z0-9]+/).filter(Boolean);
  const trigrams = (w: string[]): Set<string> => {
    const out = new Set<string>();
    for (let i = 0; i + 3 <= w.length; i++) out.add(w.slice(i, i + 3).join(' '));
    return out;
  };
  const oldTri = trigrams(words(OLD));
  for (const t of trigrams(words(line))) assert.ok(!oldTri.has(t), `shares "${t}" with the old sentence`);
  // Same again with the names removed entirely, so words on either side of a name can't form a run either.
  const noNames = (t: string): string[] => words(t).filter((w) => w !== 'hypernova' && w !== 'claudecode');
  const oldTri2 = trigrams(noNames(OLD));
  for (const t of trigrams(noNames(line))) assert.ok(!oldTri2.has(t), `shares "${t}" with the old sentence`);
  assert.equal(mode(path.join(dir, HIDDEN_MARK)), 0o600);
  assert.equal(mode(dir), 0o700);
});
