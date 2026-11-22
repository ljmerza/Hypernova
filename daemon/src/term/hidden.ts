// Modified by Leonardo Merza, 2026. See NOTICE.
// The server's own hidden working folders: marks the folders the server runs
// Claude Code in for itself, recognises them, and removes the one transcript
// such a run leaves behind. This module never runs any program.
import fs from 'node:fs';
import path from 'node:path';

export const HIDDEN_MARK: string = '.hypernova-hidden';

const MARK_CONTENT = 'Hypernova starts Claude Code in this folder for its own usage check. Nothing in it belongs to you; leave it alone.\n';
const DIR_MODE = 0o700;
const MARK_MODE = 0o600;
const SESSION_ID = /^[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12}$/;

function errCode(e: unknown): string | undefined {
  return e !== null && typeof e === 'object' && 'code' in e ? String((e as { code: unknown }).code) : undefined;
}

/** Make `dir` and its missing parents (each 0700, regardless of umask); existing folders are left as they are. */
function makeDirs(dir: string): void {
  const target = path.resolve(dir);
  const missing: string[] = [];
  let cur = target;
  for (;;) {
    let st: fs.Stats | undefined;
    try {
      st = fs.statSync(cur);
    } catch (e) {
      if (errCode(e) !== 'ENOENT') throw e;
    }
    if (st) {
      if (!st.isDirectory()) {
        const err = new Error(`ENOTDIR: not a directory, mkdir '${dir}'`) as NodeJS.ErrnoException;
        err.code = 'ENOTDIR';
        err.path = cur;
        throw err;
      }
      break;
    }
    missing.push(cur);
    const parent = path.dirname(cur);
    if (parent === cur) break;
    cur = parent;
  }
  for (let i = missing.length - 1; i >= 0; i--) {
    const p = missing[i]!;
    try {
      fs.mkdirSync(p, { mode: DIR_MODE });
    } catch (e) {
      // Someone else made it meanwhile: use it as it is.
      if (errCode(e) === 'EEXIST' && fs.statSync(p).isDirectory()) continue;
      throw e;
    }
    fs.chmodSync(p, DIR_MODE); // the umask may have narrowed or (never widened) the mode
  }
}

export function hiddenDir(dir: string): string {
  makeDirs(dir);
  const marker = path.join(dir, HIDDEN_MARK);
  let fd: number;
  try {
    // O_EXCL: fails if anything (even a dangling link) is already at that name.
    fd = fs.openSync(marker, fs.constants.O_WRONLY | fs.constants.O_CREAT | fs.constants.O_EXCL, MARK_MODE);
  } catch (e) {
    if (errCode(e) === 'EEXIST') return dir;
    throw e;
  }
  try {
    fs.fchmodSync(fd, MARK_MODE);
    fs.writeFileSync(fd, MARK_CONTENT);
  } finally {
    fs.closeSync(fd);
  }
  return dir;
}

export function isHiddenCwd(cwd: string | null | undefined): boolean {
  if (typeof cwd !== 'string' || cwd === '') return false;
  try {
    return fs.statSync(path.join(cwd, HIDDEN_MARK), { throwIfNoEntry: false }) !== undefined;
  } catch {
    return false;
  }
}

export const encodeProjectDir = (cwd: string): string => cwd.replace(/[^A-Za-z0-9]/g, '-');

export function transcriptDirs(configDir: string, cwd: string): string[] {
  const dirs: string[] = [];
  try {
    const first = path.join(configDir, 'projects', encodeProjectDir(cwd));
    dirs.push(first);
    let real: string | undefined;
    try {
      real = fs.realpathSync.native(cwd);
    } catch {
      real = undefined;
    }
    if (real !== undefined) {
      const second = path.join(configDir, 'projects', encodeProjectDir(real));
      if (second !== first) dirs.push(second);
    }
  } catch {
    // never throws: return whatever could be worked out
  }
  return dirs;
}

/** Deletes `<dir>/<name>` if safe; then removes `dir` if empty and allowed. Answers whether the file was deleted. */
function cleanOne(projectsReal: string, dir: string, name: string, keepDir: boolean): boolean {
  let dirReal: string;
  try {
    // The folder itself must be a real folder (not a link) directly inside projects.
    const lst = fs.lstatSync(dir);
    if (!lst.isDirectory()) return false;
    dirReal = fs.realpathSync.native(dir);
  } catch {
    return false;
  }
  if (path.dirname(dirReal) !== projectsReal || dirReal === projectsReal) return false;

  let deleted = false;
  const file = path.join(dirReal, name);
  if (path.dirname(file) === dirReal && path.basename(file) === name) {
    try {
      if (fs.lstatSync(file).isFile()) {
        fs.unlinkSync(file);
        deleted = true;
      }
    } catch {
      // missing, no permission, or raced away: leave it
    }
  }
  if (!keepDir) {
    try {
      fs.rmdirSync(dirReal); // only succeeds when empty
    } catch {
      // not empty, gone, or no permission: it stays as it is
    }
  }
  return deleted;
}

export function deleteHiddenTranscript(
  configDir: string,
  cwd: string,
  sessionId: string,
  dirExisted: Record<string, boolean> = {},
): boolean {
  try {
    if (typeof sessionId !== 'string' || !SESSION_ID.test(sessionId)) return false;
    if (typeof configDir !== 'string' || typeof cwd !== 'string') return false;
    let projectsReal: string;
    try {
      projectsReal = fs.realpathSync.native(path.join(configDir, 'projects'));
    } catch {
      return false;
    }
    const record = dirExisted ?? {};
    const name = sessionId + '.jsonl';
    let any = false;
    for (const dir of transcriptDirs(configDir, cwd)) {
      let keep = false;
      try {
        keep = Object.prototype.hasOwnProperty.call(record, dir) && record[dir] === true;
      } catch {
        keep = true; // can't read the record: be conservative and keep the folder
      }
      try {
        if (cleanOne(projectsReal, dir, name, keep)) any = true;
      } catch {
        // go on with the next folder
      }
    }
    return any;
  } catch {
    return false;
  }
}
