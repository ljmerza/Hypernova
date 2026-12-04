// What a file is: the media type the server sends, lists and records for a file.
//
// Every caller asks this module; nothing else in the server decides a type.
// See SPEC.md and NOTES.md for the rules and the choices made here.

import { extname } from "node:path";

/** Suffix carried by every type a person reads as text. */
const UTF8 = "; charset=utf-8";

const TEXT_PLAIN = "text/plain" + UTF8;

/** The answer for bytes that are not text, and the fallback the callers send. */
const OCTET_STREAM = "application/octet-stream";

/**
 * Types that carry `; charset=utf-8`. Kept separate from the binary types so
 * that a type can only gain the parameter by being listed here.
 */
const TEXT_TYPES: Readonly<Record<string, string>> = {
  // Web
  html: "text/html",
  htm: "text/html",
  css: "text/css",
  js: "text/javascript", // RFC 9239
  mjs: "text/javascript",
  cjs: "text/javascript",

  // Data
  json: "application/json",
  csv: "text/csv",
  txt: "text/plain",
  text: "text/plain",
  md: "text/markdown",
  markdown: "text/markdown",

  // Other registered text formats a project may hold
  vtt: "text/vtt",
  ics: "text/calendar",
  vcf: "text/vcard",
};

/**
 * Source code and plain-text formats a developer keeps in a project. All are
 * `text/plain; charset=utf-8` so the phone shows them as text. In particular
 * `.ts` is TypeScript, never an MPEG transport stream.
 */
const PLAIN_TEXT_EXTENSIONS: readonly string[] = [
  // TypeScript and JavaScript dialects
  "ts", "tsx", "mts", "cts", "jsx", "vue", "svelte", "astro",
  // Stylesheet languages (not CSS itself)
  "scss", "sass", "less", "styl",
  // Widely used programming languages
  "py", "pyi", "pyw", "rb", "go", "rs", "java", "kt", "kts", "scala", "sc", "groovy",
  "swift", "m", "mm", "c", "h", "cc", "cpp", "cxx", "c++", "hh", "hpp", "hxx", "h++", "inl",
  "cs", "fs", "fsx", "vb", "php", "pl", "pm", "lua", "r", "dart", "ex", "exs", "erl", "hrl",
  "hs", "lhs", "ml", "mli", "clj", "cljs", "cljc", "edn", "elm", "zig", "nim", "jl",
  "cr", "d", "f90", "f95", "asm", "s", "sol", "v", "sv", "vhd", "vhdl", "lisp", "el", "scm", "rkt",
  "tcl", "awk", "sed", "vim",
  // Shell scripts and command files
  "sh", "bash", "zsh", "fish", "ksh", "csh", "ps1", "psm1", "psd1", "bat", "cmd",
  // Configuration and build files
  "yaml", "yml", "toml", "ini", "cfg", "conf", "config", "properties", "env",
  "gradle", "lock", "dockerfile", "editorconfig", "gitignore", "gitattributes", "dockerignore",
  "npmrc", "nvmrc", "babelrc", "eslintrc", "prettierrc",
  "mk", "make", "cmake", "bazel", "bzl", "nix", "tf", "tfvars", "hcl",
  "xsd", "xsl", "xslt", "csproj", "sln", "pom",
  "jsonc", "json5", "jsonl", "ndjson", "webmanifest", "map",
  // Query, schema and interface languages
  "sql", "graphql", "gql", "proto", "prisma", "thrift", "avdl",
  // Logs, diffs, tables and prose
  "log", "diff", "patch", "tsv", "tab",
  "rst", "adoc", "asciidoc", "org", "tex", "bib", "sty", "cls", "srt", "pod", "rdoc", "textile",
  // Templates
  "hbs", "handlebars", "mustache", "ejs", "pug", "jade", "njk", "liquid", "erb", "jinja", "j2", "tmpl", "tpl",
];

/**
 * Types with no parameters: pictures, sound, video, fonts, archives, packages
 * and documents, plus XML, which SPEC.md does not list among the types that
 * carry the charset (the phone shows it as text by its bare type).
 */
const BINARY_TYPES: Readonly<Record<string, string>> = {
  // Web
  wasm: "application/wasm",

  // Data
  xml: "application/xml", // RFC 7303; no parameter (CHANGE-1)

  // Pictures
  png: "image/png",
  apng: "image/apng",
  jpg: "image/jpeg",
  jpeg: "image/jpeg",
  jpe: "image/jpeg",
  jfif: "image/jpeg",
  gif: "image/gif",
  webp: "image/webp",
  svg: "image/svg+xml",
  ico: "image/vnd.microsoft.icon",
  heic: "image/heic",
  heics: "image/heic-sequence",
  heif: "image/heif",
  heifs: "image/heif-sequence",
  avif: "image/avif",
  bmp: "image/bmp",
  tif: "image/tiff",
  tiff: "image/tiff",
  jxl: "image/jxl",

  // Video
  mp4: "video/mp4",
  m4v: "video/mp4", // Apple's extension for the same MP4 format
  mov: "video/quicktime",
  qt: "video/quicktime",
  webm: "video/webm",
  mkv: "video/x-matroska",
  avi: "video/x-msvideo",
  "3gp": "video/3gpp",
  "3g2": "video/3gpp2",
  mpeg: "video/mpeg",
  mpg: "video/mpeg",
  ogv: "video/ogg",

  // Sound
  mp3: "audio/mpeg",
  aac: "audio/aac",
  m4a: "audio/mp4",
  wav: "audio/wav",
  ogg: "audio/ogg",
  oga: "audio/ogg",
  opus: "audio/ogg", // Opus in an Ogg container (RFC 7845)
  flac: "audio/flac",
  amr: "audio/amr",
  mid: "audio/midi",
  midi: "audio/midi",
  weba: "audio/webm",
  aif: "audio/aiff",
  aiff: "audio/aiff",
  caf: "audio/x-caf",

  // Documents
  pdf: "application/pdf",
  doc: "application/msword",
  docx: "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
  xls: "application/vnd.ms-excel",
  xlsx: "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
  ppt: "application/vnd.ms-powerpoint",
  pptx: "application/vnd.openxmlformats-officedocument.presentationml.presentation",
  odt: "application/vnd.oasis.opendocument.text",
  ods: "application/vnd.oasis.opendocument.spreadsheet",
  odp: "application/vnd.oasis.opendocument.presentation",
  rtf: "application/rtf",
  epub: "application/epub+zip",
  pages: "application/vnd.apple.pages",
  numbers: "application/vnd.apple.numbers",

  // Archives and packages
  zip: "application/zip",
  gz: "application/gzip",
  tgz: "application/gzip",
  tar: "application/x-tar",
  "7z": "application/x-7z-compressed",
  bz2: "application/x-bzip2",
  xz: "application/x-xz",
  zst: "application/zstd",
  rar: "application/vnd.rar",
  apk: "application/vnd.android.package-archive",
  dmg: "application/x-apple-diskimage",
  jar: "application/java-archive",
  iso: "application/x-iso9660-image",

  // Fonts
  woff: "font/woff",
  woff2: "font/woff2",
  ttf: "font/ttf",
  otf: "font/otf",
  ttc: "font/collection",
};

function buildTable(): ReadonlyMap<string, string> {
  // A Map, not a plain object, so names like `x.constructor` or `x.__proto__`
  // can never find something inherited from Object.prototype.
  const table = new Map<string, string>();
  const add = (ext: string, type: string): void => {
    if (table.has(ext)) throw new Error(`mime: extension listed twice: ${ext}`);
    table.set(ext, type);
  };
  for (const [ext, type] of Object.entries(TEXT_TYPES)) add(ext, type + UTF8);
  for (const ext of PLAIN_TEXT_EXTENSIONS) add(ext, TEXT_PLAIN);
  for (const [ext, type] of Object.entries(BINARY_TYPES)) add(ext, type);
  return table;
}

const TYPES = buildTable();

/** ASCII-only lower-casing, so no non-ASCII letter (such as the Kelvin sign) can fold onto a known extension. */
function asciiLower(s: string): string {
  return s.replace(/[A-Z]/g, (c) => String.fromCharCode(c.charCodeAt(0) + 32));
}

/**
 * The media type a file's name says, or `null` when it says none.
 * Only the extension counts (as `path.extname` gives it), compared without regard to case.
 */
export function typeForPath(path: string): string | null {
  const ext = extname(path);
  if (ext.length < 2) return null; // no extension, or a bare trailing dot
  return TYPES.get(asciiLower(ext.slice(1))) ?? null;
}

/** `typeForPath`'s answer without its parameters, or `null`. */
export function baseType(path: string): string | null {
  const type = typeForPath(path);
  if (type === null) return null;
  const semi = type.indexOf(";");
  return semi === -1 ? type : type.slice(0, semi).trimEnd();
}

/** Whether the name has no extension at all, by `path.extname`'s rule. */
export function noExtension(path: string): boolean {
  return extname(path) === "";
}

/**
 * The type of a file with no extension, from its first bytes: binary when they
 * hold a zero byte anywhere, otherwise UTF-8 plain text. An empty file is text.
 */
export function sniff(firstBytes: Buffer): string {
  return firstBytes.includes(0) ? OCTET_STREAM : TEXT_PLAIN;
}
