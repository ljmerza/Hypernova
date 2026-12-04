import { test, describe } from "node:test";
import assert from "node:assert/strict";
import { mkdtemp, writeFile, readFile, rm } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";

import { typeForPath, baseType, noExtension, sniff } from "../../src/mime.ts";

const UTF8 = "; charset=utf-8";
const PLAIN = "text/plain; charset=utf-8";

/** Asserts each [name, expected type] pair, naming the file on failure. */
function expectTypes(cases: ReadonlyArray<readonly [string, string | null]>): void {
  for (const [name, expected] of cases) {
    assert.equal(typeForPath(name), expected, `typeForPath(${JSON.stringify(name)})`);
  }
}

/** What the phone does with a type (SPEC: "How the rest of the server uses it"). */
function phoneShows(type: string | null): "picture" | "text" | "download" {
  if (type === null) return "download";
  const base = type.split(";")[0]!.trim();
  if (base.startsWith("image/") && base !== "image/svg+xml") return "picture";
  if ((base.startsWith("text/") && base !== "text/html") || base === "application/json" || base === "application/xml") {
    return "text";
  }
  return "download";
}

describe("Web", () => {
  test("HTML pages, both common extensions, are text/html with charset", () => {
    expectTypes([
      ["site/index.html", "text/html" + UTF8],
      ["old/Default.HTM", "text/html" + UTF8],
    ]);
  });
  test("stylesheets are text/css with charset", () => {
    expectTypes([["assets/theme.min.css", "text/css" + UTF8]]);
  });
  test("JavaScript, including the module extension, is text/javascript with charset", () => {
    expectTypes([
      ["dist/bundle.js", "text/javascript" + UTF8],
      ["src/entry.mjs", "text/javascript" + UTF8],
      ["lib/legacy.cjs", "text/javascript" + UTF8],
    ]);
  });
  test("WebAssembly is application/wasm with no parameter", () => {
    expectTypes([["pkg/engine_bg.wasm", "application/wasm"]]);
  });
});

describe("Data", () => {
  test("JSON is application/json with charset", () => {
    expectTypes([["config/settings.json", "application/json" + UTF8]]);
  });
  test("XML is application/xml with no parameter", () => {
    expectTypes([
      ["feeds/podcast.rss.xml", "application/xml"],
      ["android/app/AndroidManifest.XML", "application/xml"],
    ]);
    assert.equal(baseType("feeds/podcast.rss.xml"), "application/xml");
    assert.ok(!typeForPath("pom.xml")!.includes(";"));
    assert.ok(!typeForPath("pom.xml")!.includes("charset"));
  });
  test("comma-separated values are text/csv with charset", () => {
    expectTypes([["exports/2026-q3.CSV", "text/csv" + UTF8]]);
  });
  test("plain text is text/plain; charset=utf-8", () => {
    expectTypes([["notes/todo.txt", "text/plain; charset=utf-8"]]);
  });
  test("Markdown is text/markdown; charset=utf-8", () => {
    expectTypes([
      ["README.md", "text/markdown; charset=utf-8"],
      ["docs/guide.markdown", "text/markdown; charset=utf-8"],
    ]);
  });
});

describe("Pictures", () => {
  const pictures: ReadonlyArray<readonly [string, string]> = [
    ["camera/IMG_0042.PNG", "image/png"],
    ["camera/IMG_0043.jpg", "image/jpeg"],
    ["camera/IMG_0044.JPEG", "image/jpeg"],
    ["memes/dance.gif", "image/gif"],
    ["web/hero.webp", "image/webp"],
    ["logo/mark.svg", "image/svg+xml"],
    ["public/favicon.ico", "image/vnd.microsoft.icon"],
    ["DCIM/100APPLE/IMG_1234.HEIC", "image/heic"],
    ["DCIM/burst.heif", "image/heif"],
    ["web/photo.avif", "image/avif"],
    ["scans/old.bmp", "image/bmp"],
    ["scans/page1.tif", "image/tiff"],
    ["scans/page2.TIFF", "image/tiff"],
  ];
  test("every required picture format has its media type, with no parameter", () => {
    expectTypes(pictures);
  });
  test("what phones and cameras produce is shown as a picture; SVG is not", () => {
    for (const name of ["IMG_1.jpg", "IMG_2.JPEG", "IMG_3.HEIC", "IMG_4.heif", "Screenshot.png", "IMG_5.avif", "IMG_6.webp"]) {
      assert.equal(phoneShows(typeForPath(name)), "picture", name);
    }
    assert.equal(phoneShows(typeForPath("logo.svg")), "download");
  });
});

describe("Video", () => {
  test("MP4, Apple's M4V, QuickTime and WebM have their media types", () => {
    expectTypes([
      ["movies/trip.mp4", "video/mp4"],
      ["iTunes/episode.M4V", "video/mp4"],
      ["DCIM/IMG_0100.MOV", "video/quicktime"],
      ["clips/demo.webm", "video/webm"],
    ]);
  });
});

describe("Sound", () => {
  test("MP3, AAC, M4A, WAV, Ogg, Opus and FLAC have their media types", () => {
    expectTypes([
      ["music/song.mp3", "audio/mpeg"],
      ["music/raw.aac", "audio/aac"],
      ["Voice Memos/meeting.m4a", "audio/mp4"],
      ["samples/kick.WAV", "audio/wav"],
      ["music/track.ogg", "audio/ogg"],
      ["voice/note.opus", "audio/ogg"],
      ["music/master.flac", "audio/flac"],
    ]);
  });
});

describe("Documents", () => {
  test("PDF and Office documents, current and older formats, have their media types", () => {
    expectTypes([
      ["papers/thesis.pdf", "application/pdf"],
      ["letters/cover.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"],
      ["letters/old.DOC", "application/msword"],
      ["budget/2026.xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"],
      ["budget/1999.xls", "application/vnd.ms-excel"],
      ["talks/deck.pptx", "application/vnd.openxmlformats-officedocument.presentationml.presentation"],
      ["talks/old-deck.ppt", "application/vnd.ms-powerpoint"],
    ]);
  });
});

describe("Archives and packages", () => {
  test("ZIP, gzip, tgz, tar, 7-Zip, APK and DMG have their media types", () => {
    expectTypes([
      ["downloads/photos.zip", "application/zip"],
      ["backups/db.sql.gz", "application/gzip"],
      ["releases/tool-1.2.3.tgz", "application/gzip"],
      ["releases/src.tar", "application/x-tar"],
      ["archive/stuff.7z", "application/x-7z-compressed"],
      ["dmg/Installer.dmg", "application/x-apple-diskimage"],
    ]);
  });
  test("an Android app package is application/vnd.android.package-archive", () => {
    assert.equal(typeForPath("build/outputs/app-release.APK"), "application/vnd.android.package-archive");
    assert.equal(baseType("app-debug.apk"), "application/vnd.android.package-archive");
  });
  test("a gzipped tar with the long name is gzip by its last extension", () => {
    assert.equal(typeForPath("releases/src.tar.gz"), "application/gzip");
  });
});

describe("Fonts", () => {
  test("WOFF, WOFF2, TrueType and OpenType have font/ types", () => {
    expectTypes([
      ["fonts/Inter.woff", "font/woff"],
      ["fonts/Inter.woff2", "font/woff2"],
      ["fonts/Mono.TTF", "font/ttf"],
      ["fonts/Serif.otf", "font/otf"],
    ]);
  });
});

describe("Source code and text formats", () => {
  const sources = [
    // programming languages
    "src/server.ts", "src/App.tsx", "src/view.jsx", "tools/build.mts", "tools/cfg.cts",
    "app/main.py", "lib/util.rb", "cmd/main.go", "src/lib.rs", "src/Main.java", "src/App.kt",
    "build.gradle.kts", "ios/View.swift", "src/core.c", "include/core.h", "src/engine.cpp",
    "include/engine.hpp", "src/Program.cs", "web/index.php", "scripts/tool.pl", "game/init.lua",
    "analysis/model.r", "lib/main.dart", "lib/app.ex", "src/Main.hs", "src/core.clj", "src/Main.scala",
    "src/App.vue", "src/Card.svelte",
    // shell scripts
    "scripts/deploy.sh", "scripts/setup.bash", "dotfiles/prompt.zsh", "tools/install.ps1", "win/run.bat",
    // configuration and build files
    ".github/workflows/ci.yml", "compose.yaml", "Cargo.toml", "setup.cfg", "php.ini",
    "src/main/resources/application.properties", "app/build.gradle", "Cargo.lock", "yarn.lock",
    "deploy/production.env", "nginx/site.conf",
    // SQL, logs, diffs, data lines, tables
    "db/migrations/001_init.sql", "logs/server.log", "fix.diff", "0001-fix.patch",
    "events.jsonl", "events.ndjson", "data/table.tsv",
    // other plain-text formats
    "styles/main.scss", "docs/index.rst", "paper/main.tex", "schema.graphql", "api/v1.proto",
    "infra/main.tf", "flake.nix", "CMakeLists.cmake",
  ];
  test("all are text/plain; charset=utf-8", () => {
    for (const name of sources) assert.equal(typeForPath(name), PLAIN, name);
  });
  test("the phone shows them as text", () => {
    for (const name of sources) assert.equal(phoneShows(typeForPath(name)), "text", name);
  });
  test("a Dockerfile named with an extension is a build file, shown as text", () => {
    expectTypes([
      ["web.dockerfile", PLAIN],
      ["deploy/worker.Dockerfile", PLAIN],
      ["ci/images/build.test.DOCKERFILE", PLAIN],
    ]);
    assert.equal(baseType("web.dockerfile"), "text/plain");
    assert.equal(noExtension("web.dockerfile"), false);
    assert.equal(phoneShows(typeForPath("api.dockerfile")), "text");
  });
  test("a file named just Dockerfile has no extension and is left to sniff", () => {
    for (const name of ["Dockerfile", "services/api/Dockerfile", ".dockerfile"]) {
      assert.equal(typeForPath(name), null, name);
      assert.equal(noExtension(name), true, name);
    }
    assert.equal(sniff(Buffer.from("FROM node:24-slim\nCOPY . /app\n")), PLAIN);
  });
  test(".ts is TypeScript, never a video stream", () => {
    assert.equal(typeForPath("src/index.ts"), PLAIN);
    assert.equal(typeForPath("types/global.d.ts"), PLAIN);
    assert.equal(typeForPath("RECORDING.TS"), PLAIN);
    assert.equal(baseType("a.ts")?.startsWith("video/"), false);
  });
});

describe("Parameters", () => {
  const textNames = [
    "a.html", "a.htm", "a.css", "a.js", "a.mjs", "a.json", "a.csv", "a.txt", "a.md",
    "a.ts", "a.dockerfile", "a.py", "a.yaml", "a.sql", "a.log",
  ];
  const binaryNames = [
    "a.wasm", "a.png", "a.jpg", "a.jpeg", "a.gif", "a.webp", "a.svg", "a.ico", "a.heic", "a.heif",
    "a.avif", "a.bmp", "a.tif", "a.tiff", "a.mp4", "a.m4v", "a.mov", "a.webm", "a.mp3", "a.aac",
    "a.m4a", "a.wav", "a.ogg", "a.opus", "a.flac", "a.pdf", "a.doc", "a.docx", "a.xls", "a.xlsx",
    "a.ppt", "a.pptx", "a.zip", "a.gz", "a.tgz", "a.tar", "a.7z", "a.apk", "a.dmg", "a.woff",
    "a.woff2", "a.ttf", "a.otf", "a.xml",
  ];
  test("every text type ends with exactly '; charset=utf-8' and has no other parameter", () => {
    for (const name of textNames) {
      const type = typeForPath(name);
      assert.ok(type !== null, name);
      assert.ok(type.endsWith("; charset=utf-8"), `${name}: ${type}`);
      assert.equal(type.split(";").length, 2, `${name}: ${type}`);
      assert.match(type, /^[a-z0-9.+-]+\/[a-z0-9.+-]+; charset=utf-8$/, name);
    }
  });
  test("every text/ type carries the charset", () => {
    for (const name of [...textNames, ...binaryNames]) {
      const type = typeForPath(name)!;
      if (type.startsWith("text/")) assert.ok(type.endsWith(UTF8), `${name}: ${type}`);
    }
  });
  test("pictures, sound, video, fonts, archives, packages, documents and XML carry no parameter", () => {
    for (const name of binaryNames) {
      const type = typeForPath(name);
      assert.ok(type !== null, name);
      assert.ok(!type.includes(";"), `${name}: ${type}`);
      assert.ok(!type.includes(" "), `${name}: ${type}`);
      assert.ok(!type.startsWith("text/"), `${name}: ${type}`);
    }
  });
});

describe("typeForPath: names and extensions", () => {
  test("extensions are compared without regard to case", () => {
    for (const name of ["photo.png", "photo.PNG", "photo.Png", "photo.pNg"]) {
      assert.equal(typeForPath(name), "image/png", name);
    }
    assert.equal(typeForPath("Notes.TXT"), PLAIN);
  });
  test("only the last extension counts, with several dots", () => {
    expectTypes([
      ["backup.2026.12.04.tar", "application/x-tar"],
      ["report.final.v2.pdf", "application/pdf"],
      ["image.png.txt", PLAIN],
      ["notes.txt.png", "image/png"],
    ]);
  });
  test("only the last path segment counts, with folders", () => {
    expectTypes([
      ["/home/someone/projects/site.v2/README", null],
      ["photos.jpg/inside", null],
      ["deep/nested/folder/clip.mp4", "video/mp4"],
      ["./relative/../style.css", "text/css" + UTF8],
    ]);
  });
  test("a leading dot is not an extension: dotfiles say nothing", () => {
    expectTypes([
      [".env", null],
      [".gitignore", null],
      ["project/.bashrc", null],
      ["project/.txt", null],
      ["project/.png", null],
    ]);
  });
  test("a dotfile with a further extension says that extension", () => {
    expectTypes([
      [".eslintrc.json", "application/json" + UTF8],
      ["config/.env.local", null],
      [".config.yaml", PLAIN],
    ]);
  });
  test("names with no extension say nothing", () => {
    expectTypes([["Makefile", null], ["LICENSE", null], ["bin/server", null], ["Dockerfile", null], ["", null]]);
  });
  test("unknown extensions say nothing", () => {
    expectTypes([["data.qqq", null], ["archive.unknownext", null], ["file.", null], ["weird.x y", null]]);
  });
  test("names that match Object.prototype members say nothing", () => {
    expectTypes([["a.constructor", null], ["a.__proto__", null], ["a.toString", null], ["a.hasOwnProperty", null]]);
  });
  test("case is folded only for ASCII letters", () => {
    // U+212A KELVIN SIGN lower-cases to "k" in JavaScript; it must not make "mk" match.
    assert.equal(typeForPath("rules.mK"), null);
    // U+0130 LATIN CAPITAL LETTER I WITH DOT ABOVE must not become "ini".
    assert.equal(typeForPath("setup.İNI"), null);
  });
});

describe("baseType", () => {
  test("drops the parameters of a text type", () => {
    assert.equal(baseType("notes/todo.txt"), "text/plain");
    assert.equal(baseType("README.md"), "text/markdown");
    assert.equal(baseType("data.json"), "application/json");
    assert.equal(baseType("index.HTML"), "text/html");
    assert.equal(baseType("src/server.ts"), "text/plain");
  });
  test("leaves a type without parameters unchanged", () => {
    assert.equal(baseType("pics/IMG_1.png"), "image/png");
    assert.equal(baseType("letters/cover.docx"), "application/vnd.openxmlformats-officedocument.wordprocessingml.document");
  });
  test("is null when the name says none", () => {
    for (const name of ["Makefile", ".env", "x.unknownext", "file."]) assert.equal(baseType(name), null, name);
  });
  test("agrees with typeForPath up to the first ';' for every sample", () => {
    for (const name of ["a.css", "a.js", "a.xml", "a.csv", "a.wasm", "a.svg", "a.mp3", "a.woff2", "a.sh"]) {
      const full = typeForPath(name)!;
      const base = baseType(name)!;
      assert.equal(base, full.split(";")[0], name);
      assert.ok(!base.includes(";") && !base.includes(" "), name);
    }
  });
});

describe("noExtension", () => {
  test("is true for names with no extension at all", () => {
    for (const name of ["Makefile", "LICENSE", "bin/server", "/usr/local/bin/tool", "a.dir/README", ".env", ".gitignore", "project/.bashrc", ""]) {
      assert.equal(noExtension(name), true, JSON.stringify(name));
    }
  });
  test("is false for names with any extension, known or not", () => {
    for (const name of ["a.txt", "A.PNG", "x.unknownext", "archive.tar.gz", ".eslintrc.json", "file."]) {
      assert.equal(noExtension(name), false, name);
    }
  });
  test("an unknown extension is not 'no extension': it is neither typed nor sniffed", () => {
    assert.equal(typeForPath("data.qqq"), null);
    assert.equal(noExtension("data.qqq"), false);
  });
  test("every name with no extension also has no type by name", () => {
    for (const name of ["Makefile", "LICENSE", ".env", ".gitignore", "bin/tool"]) {
      assert.equal(typeForPath(name), null, name);
    }
  });
});

describe("sniff", () => {
  test("bytes holding a zero byte anywhere are application/octet-stream", () => {
    assert.equal(sniff(Buffer.from([0x7f, 0x45, 0x4c, 0x46, 0x02, 0x01, 0x01, 0x00])), "application/octet-stream");
    assert.equal(sniff(Buffer.from([0x00])), "application/octet-stream");
    assert.equal(sniff(Buffer.concat([Buffer.from("SQLite format 3"), Buffer.from([0])])), "application/octet-stream");
    const late = Buffer.alloc(4096, 0x61);
    late[4095] = 0;
    assert.equal(sniff(late), "application/octet-stream");
    const early = Buffer.alloc(4096, 0x61);
    early[0] = 0;
    assert.equal(sniff(early), "application/octet-stream");
  });
  test("bytes with no zero byte are text/plain; charset=utf-8", () => {
    assert.equal(sniff(Buffer.from("all:\n\tcc -o app main.c\n")), PLAIN);
    assert.equal(sniff(Buffer.from("Ünïcödé ✓ 日本語\n", "utf8")), PLAIN);
    assert.equal(sniff(Buffer.from([0xff, 0xfe, 0x01, 0x80])), PLAIN);
  });
  test("no bytes at all (an empty file) is text", () => {
    assert.equal(sniff(Buffer.alloc(0)), PLAIN);
  });
  test("its answer is a type a person reads as text, or binary with no parameter", () => {
    assert.equal(phoneShows(sniff(Buffer.from("hello"))), "text");
    assert.ok(!sniff(Buffer.from([0])).includes(";"));
  });
});

describe("the callers' rule, with real files", () => {
  /** What the viewer, downloads and listings send for a file (SPEC: "How the rest of the server uses it"). */
  async function typeToSend(file: string): Promise<string> {
    const byName = typeForPath(file);
    if (byName !== null) return byName;
    if (noExtension(file)) {
      const bytes = await readFile(file);
      return sniff(bytes.subarray(0, 8192));
    }
    return "application/octet-stream";
  }

  test("named files go by name; extensionless files by their first bytes; unknown extensions are octet-stream", async () => {
    const dir = await mkdtemp(join(tmpdir(), "mime-test-"));
    try {
      const files: Record<string, Buffer> = {
        "Makefile": Buffer.from("build:\n\techo hi\n"),
        "LICENSE": Buffer.from("MIT License\n"),
        "empty": Buffer.alloc(0),
        "program": Buffer.from([0x7f, 0x45, 0x4c, 0x46, 0x00, 0x00]),
        ".env": Buffer.from("TOKEN=example\n"),
        "notes.txt": Buffer.from([0x00, 0x01]), // name wins over bytes
        "photo.JPG": Buffer.from("not really a jpeg"),
        "blob.qqq": Buffer.from("plain words"), // unknown extension: never sniffed
      };
      for (const [name, bytes] of Object.entries(files)) await writeFile(join(dir, name), bytes);

      assert.equal(await typeToSend(join(dir, "Makefile")), PLAIN);
      assert.equal(await typeToSend(join(dir, "LICENSE")), PLAIN);
      assert.equal(await typeToSend(join(dir, "empty")), PLAIN);
      assert.equal(await typeToSend(join(dir, "program")), "application/octet-stream");
      assert.equal(await typeToSend(join(dir, ".env")), PLAIN);
      assert.equal(await typeToSend(join(dir, "notes.txt")), PLAIN);
      assert.equal(await typeToSend(join(dir, "photo.JPG")), "image/jpeg");
      assert.equal(await typeToSend(join(dir, "blob.qqq")), "application/octet-stream");
    } finally {
      await rm(dir, { recursive: true, force: true });
    }
  });
});

describe("the phone", () => {
  test("shows text types as text, HTML and SVG not, and offers documents and archives as downloads", () => {
    assert.equal(phoneShows(typeForPath("a.json")), "text");
    assert.equal(phoneShows(typeForPath("a.xml")), "text");
    assert.equal(phoneShows(typeForPath("a.md")), "text");
    assert.equal(phoneShows(typeForPath("a.csv")), "text");
    assert.equal(phoneShows(typeForPath("a.html")), "download");
    assert.equal(phoneShows(typeForPath("a.svg")), "download");
    assert.equal(phoneShows(typeForPath("a.pdf")), "download");
    assert.equal(phoneShows(typeForPath("a.apk")), "download");
  });
});
