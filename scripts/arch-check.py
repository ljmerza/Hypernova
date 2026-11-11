#!/usr/bin/env python3
"""The architecture's rules (CLAUDE.md, "Architecture"; docs/PLATFORMS.md, "The rules' checks").

    scripts/arch-check.py              exit 1 and one line per broken rule: the file, the rule, what to do

Reads the Kotlin as text and compiles nothing, so it takes about a second. Python's standard library
only: every machine with this repo has it, and a shell script can't tell a comment or a string from code.
Checked by scripts/test-arch-check.py. `--root` is for that test.

ALLOWED, below, is every known breach. An entry that's no longer needed fails, so the list shrinks; a new
breach fails, so it can't grow without a line here and a row in docs/LATER.md.
"""
import argparse
import re
import sys
import time
from collections import defaultdict
from pathlib import Path
from typing import Dict, List, NamedTuple, Optional, Tuple

UI = "com.prudnikweb.hypernova.ui"
A = "android/"
PHONE_UI = A + "app/src/main/java/com/prudnikweb/hypernova/ui/"
DESK_UI = A + "desktop/src/main/kotlin/com/prudnikweb/hypernova/desktop/ui/"
SHAREDUI_UI = A + "sharedui/src/commonMain/kotlin/com/prudnikweb/hypernova/ui/"


class Allowed(NamedTuple):
    rule: str
    file: str
    names: Tuple[str, ...]
    later: str  # its row in docs/LATER.md, which has to name each of `names`
    why: str


ALLOWED = [
    Allowed("phone-desktop-same-name", DESK_UI + "AtlasPlate.kt", ("AtlasChart", "AtlasBackground"), "L128",
            "The chart, the one part of Atlas still copied: the phone's fx/Atlas.kt draws on android.graphics."),
    Allowed("phone-desktop-same-name", DESK_UI + "SessionsScreen.kt", ("OfflineCard",), "L129",
            "Written after HomeScreen's private ones, which still take the phone's HomeGroup and strings."),
    Allowed("phone-desktop-same-name", DESK_UI + "NewSessionPane.kt", ("ProjectLine", "NewProjectForm", "FolderBrowser"), "L129",
            "New session's pickers, after NewSessionPickers.kt, which is still the phone's."),
    Allowed("phone-desktop-same-name", DESK_UI + "HistoryList.kt", ("HistoryList",), "L129",
            "History's list, after the phone's History.kt: the rows came down to :shared, the drawing hasn't."),
    Allowed("phone-desktop-same-name", DESK_UI + "SettingsScreen.kt", ("SendState",), "L129",
            "The debug log's send state, after the phone's DebugLogSection.kt, which is still the phone's."),
]

# :shared may hold state for the screens to read, but not draw them (docs/PLATFORMS.md, "The shared module": JetBrains'
# runtime is what it depends on). This is what's in use; a new name of the same kind is a line here.
SHARED_RUNTIME_STATE = {
    "Immutable", "Stable", "State", "MutableState", "getValue", "setValue", "mutableStateOf", "mutableIntStateOf",
    "mutableLongStateOf", "mutableStateListOf", "mutableStateMapOf", "snapshots.Snapshot",
}
# The one composable in :shared: rememberFullText holds History's search results and draws nothing.
SHARED_COMPOSABLES = {"FullTextSearch.kt": {"Composable", "LaunchedEffect", "remember"}}
# A window's root and a screen are each system's own layout (CLAUDE.md: "each system may lay them out its own way").
OWN_LAYOUT = re.compile(r"App$|.*Screen$")
# animation-core is under the same group and stays allowed: Haze brings it (`:app:dependencyInsight`), whatever sharedui does.
JETBRAINS_POINTERS = re.compile(r"^org\.jetbrains\.compose\.((?:foundation:[\w-]+)|(?:animation:animation(?:-android)?)):", re.M)
CLASSPATH_FILES = ("android/app/classpath-debug.txt", "android/app/classpath-release.txt")
PREVIEW_IGNORE = ".*-preview/"
# CLAUDE.md, "No fingerprints or screen locks". In code; a comment or a string may name them.
BIOMETRIC_CODE = re.compile(
    r"\b(?:BiometricPrompt|BiometricManager|FingerprintManager|OwnerCheck|createConfirmDeviceCredentialIntent"
    r"|setDeviceCredentialAllowed|setUserAuthenticationRequired)\b|\bandroid\.hardware\.(?:biometrics|fingerprint)\b|\bandroidx\.biometric\b"
)
# In what declares a permission or a dependency, as plain text: a Gradle dependency is a string.
BIOMETRIC_BUILD = re.compile(r"androidx\.biometric|USE_BIOMETRIC|USE_FINGERPRINT")
BIOMETRIC_BUILD_FILES = (
    "android/app/src/main/AndroidManifest.xml", "android/app/build.gradle.kts", "android/shared/build.gradle.kts",
    "android/sharedui/build.gradle.kts", "android/desktop/build.gradle.kts", "android/gradle/libs.versions.toml",
    *CLASSPATH_FILES,
)

TOKEN = re.compile(r'"""|"|//|/\*|`[^`\n]*`|\'(?:\\.|[^\\\'\n])[^\'\n]*\'|\{|\}')
IN_STRING = re.compile(r'\\.|\$\{|"|\n')
IN_RAW = re.compile(r'\$\{|"""')
BRACKET = re.compile(r"[{}()\[\]]")
PACKAGE = re.compile(r"^\s*package\s+([\w.]+)", re.M)
DECLARATION = re.compile(
    r"""(?<![:.\w@])
    (?P<mods>(?:(?:@[\w.:]+(?:\(\s*\))?|private|internal|public|protected|data|sealed|abstract|open|enum|annotation|value
        |inline|tailrec|operator|infix|suspend|external|const|lateinit|expect|actual|override)\s+)*)
    (?:(?:fun\s+)?(?:class|interface|object|typealias)\s+(?P<type>\w+)
      |fun\s+(?:<[^(=]*?>\s*)?(?:[\w.<>?,\s*]+?\.)?(?P<fun>\w+)\s*\(
      |(?:val|var)\s+(?:<[^=:]*?>\s*)?(?:[\w<>?,\s*]+?\.)?(?P<val>\w+)\s*(?::|=|\bby\b))""",
    re.X,
)


def code_of(text: str) -> str:
    """The text with comments and strings blanked, and every line where it was. What's in a string's ${} stays code."""
    out = list(text)
    end = len(text)

    def blank(a: int, b: int) -> None:
        for k in range(a, b):
            if out[k] != "\n":
                out[k] = " "

    i = start = depth = 0
    mode = "code"
    templates: List[Tuple[int, str]] = []
    while True:
        if mode == "code":
            m = TOKEN.search(text, i)
            if not m:
                break
            t, i = m.group(), m.end()
            if t == "//":
                nl = text.find("\n", i)
                i = end if nl < 0 else nl
                blank(m.start(), i)
            elif t == "/*":  # Kotlin's nest
                level, j = 1, i
                while level and j < end:
                    opens, closes = text.find("/*", j), text.find("*/", j)
                    if closes < 0:
                        j = end
                    elif 0 <= opens < closes:
                        level, j = level + 1, opens + 2
                    else:
                        level, j = level - 1, closes + 2
                blank(m.start(), j)
                i = j
            elif t == '"':
                mode, start = "string", i
            elif t == '"""':
                mode, start = "raw", i
            elif t[0] in "'`":
                blank(m.start(), i)
            elif t == "{":
                depth += 1
            elif templates and depth == templates[-1][0]:
                mode = templates.pop()[1]
                start = i
            else:
                depth -= 1
        else:
            m = (IN_STRING if mode == "string" else IN_RAW).search(text, i)
            if not m:
                blank(start, end)
                break
            t = m.group()
            if t == "${":
                blank(start, m.start())
                i = m.end()
                templates.append((depth, mode))
                mode = "code"
            elif t in ('"', "\n", '"""'):
                blank(start, m.start())
                i = m.end()
                while t == '"""' and i < end and text[i] == '"':  # """a"""" ends on its last three
                    i += 1
                mode = "code"
            else:
                i = m.end()
    return "".join(out)


def top_level_of(code: str) -> str:
    """The code with whatever's inside any bracket blanked: what's left is the file's top level."""
    out = list(code)
    depth = opened = 0
    for m in BRACKET.finditer(code):
        if m.group() in "{([":
            depth += 1
            if depth == 1:
                opened = m.end()
        else:
            depth -= 1
            if depth == 0:
                for k in range(opened, m.start()):
                    if out[k] != "\n":
                        out[k] = " "
    return "".join(out)


class Decl(NamedTuple):
    name: str
    kind: str  # composable, type, fun or val
    private: bool
    line: int


class Source:
    def __init__(self, root: Path, path: Path):
        self.rel = path.relative_to(root).as_posix()
        self.name = path.name
        self.code = code_of(path.read_text(encoding="utf-8"))
        self.lines = self.code.split("\n")
        found = PACKAGE.search(self.code)
        self.package = found.group(1) if found else ""
        self.decls = []
        top = top_level_of(self.code)
        for m in DECLARATION.finditer(top):
            group = "type" if m.group("type") else "fun" if m.group("fun") else "val"
            mods = m.group("mods")
            kind = "composable" if group == "fun" and "Composable" in mods else group
            line = top.count("\n", 0, m.start(group)) + 1
            self.decls.append(Decl(m.group(group), kind, bool(re.search(r"\bprivate\b", mods)), line))


class Breach(NamedTuple):
    file: str
    line: int
    rule: str
    name: str  # what an allowlist entry matches on
    what: str
    todo: str


def check_sharedui_common(root: Path, sharedui: List[Source], out: List[Breach]) -> None:
    rule = "sharedui-common-only"
    src = root / (A + "sharedui/src")
    if src.is_dir():
        for d in sorted(p for p in src.iterdir() if p.name != "commonMain"):
            out.append(Breach(d.relative_to(root).as_posix(), 0, rule, d.name, f"a source set other than commonMain: {d.name}",
                              "Move it to commonMain. What differs by system goes behind UiPlatform.kt."))
    banned = [
        (re.compile(r"(?<![\w.])(android\.[a-z]\w*(?:\.\w+)*)"), "Put what it needs behind UiPlatform.kt, implemented in each shell."),
        (re.compile(r"(?<![\w.])(androidx\.activity(?:\.\w+)*)"), "Put what it needs behind UiPlatform.kt, implemented in each shell."),
        (re.compile(r"(?<![\w.])(java\.awt(?:\.\w+)*|javax\.swing(?:\.\w+)*)"), "Put what it needs behind UiPlatform.kt, implemented in each shell."),
        (re.compile(r"(?<![\w.])(R\.[a-z]\w*)"), "Use a Str key (Str.kt and StringIds.kt) through stringResource, or a UiPlatform seam."),
        (re.compile(r"^\s*import\s+([\w.]*\.R)(?:\.\w+)*\s*$"), "Use a Str key (Str.kt and StringIds.kt) through stringResource, or a UiPlatform seam."),
        (re.compile(r"\b(expect|actual)\s+(?:@\w+\s+)*(?:private\s+|internal\s+|public\s+)?(?:data\s+|enum\s+|sealed\s+|abstract\s+|open\s+|value\s+|annotation\s+|inline\s+|suspend\s+|const\s+)*(?:fun|class|object|interface|typealias|val|var)\b"),
         "Use an interface in UiPlatform.kt: the module has only commonMain, by choice."),
    ]
    for s in sharedui:
        for number, line in enumerate(s.lines, 1):
            for pattern, todo in banned:
                m = pattern.search(line)
                if m:
                    out.append(Breach(s.rel, number, rule, m.group(1), f"uses {m.group(1)}", todo))


def check_sharedui_layers(sharedui: List[Source], out: List[Breach]) -> None:
    # ui.console is a kit (the Console look's sealed pieces), knowing nothing of the app: the kit below it can draw with it.
    base = ("theme", "fx", "components", "platform", "console")
    feature = re.compile(rf"(?<![\w.]){re.escape(UI)}\.(?!(?:{'|'.join(base)})\b)(\w+)")
    for s in sharedui:
        if not re.fullmatch(rf"{re.escape(UI)}\.(?:{'|'.join(base)})(?:\.\w+)*", s.package):
            continue
        for number, line in enumerate(s.lines, 1):
            m = feature.search(line)
            if m:
                out.append(Breach(s.rel, number, "sharedui-layers", m.group(1), f"{s.package} uses the feature package ui.{m.group(1)}",
                                  "ui.theme, ui.fx, ui.components, ui.platform and ui.console never know a feature: move what both need down into one of them."))


def check_shared(root: Path, shared: List[Source], out: List[Breach]) -> None:
    rule = "shared-no-ui"
    seam = "What it needs from the system goes through Seams.kt, implemented in AndroidPlatform.kt and DesktopPlatform.kt."
    banned = [
        (re.compile(r"(?<![\w.])(android\.[a-z]\w*(?:\.\w+)*)"), seam),
        (re.compile(r"(?<![\w.])(java\.awt(?:\.\w+)*|javax\.swing(?:\.\w+)*)"), seam),
        (re.compile(r"(?<![\w.])(R\.[a-z]\w*)"), "Add a Str key: a line in Str.kt and in StringIds.kt."),
        (re.compile(r"^\s*import\s+([\w.]*\.R)(?:\.\w+)*\s*$"), "Add a Str key: a line in Str.kt and in StringIds.kt."),
        (re.compile(r"(?<![\w.])(com\.prudnikweb\.hypernova\.(?:ui|desktop)(?:\.\w+)*)"), "Data and logic don't know the screens. Move what both need into :shared, or the drawing into :sharedui."),
        (re.compile(r"(?<![\w.])(org\.jetbrains\.(?:compose|skia)(?:\.\w+)*)"), "Drawing goes in :sharedui."),
    ]
    compose = re.compile(r"(?<![\w.])androidx\.compose\.([\w.*]+)")
    for s in shared:
        allowed = SHARED_COMPOSABLES.get(s.name, set())
        for number, line in enumerate(s.lines, 1):
            for pattern, todo in banned:
                m = pattern.search(line)
                if m:
                    out.append(Breach(s.rel, number, rule, m.group(1), f"uses {m.group(1)}", todo))
            m = compose.search(line)
            if m:
                ref = m.group(1)
                tail = ref[len("runtime."):] if ref.startswith("runtime.") else None
                if tail is None:
                    out.append(Breach(s.rel, number, rule, ref, f"uses androidx.compose.{ref}", "Compose drawing goes in :sharedui. :shared only holds state."))
                elif tail not in SHARED_RUNTIME_STATE and tail not in allowed:
                    out.append(Breach(s.rel, number, rule, ref, f"uses androidx.compose.{ref}, which isn't state",
                                      "A composable goes in :sharedui. If it really is state, add it to SHARED_RUNTIME_STATE in scripts/arch-check.py and say why in the commit."))


def kit_of(sharedui: List[Source]) -> Dict[str, Tuple[str, str]]:
    """Every name :app and :desktop can see of :sharedui: public, and internal too, as they're its Kotlin friends."""
    kit: Dict[str, Tuple[str, str]] = {}
    for s in sharedui:
        for d in s.decls:
            if not d.private:
                kit.setdefault(d.name, (s.name, d.kind))
    return kit


def check_desktop_kit(desktop: List[Source], kit: Dict[str, Tuple[str, str]], out: List[Breach]) -> None:
    for s in desktop:
        for d in s.decls:
            if d.name in kit:
                out.append(Breach(s.rel, d.line, "desktop-no-kit", d.name, f"defines {d.name}, which is the kit's (sharedui's {kit[d.name][0]})",
                                  "Use sharedui's. If it's really another thing, give it another name."))


def check_one_hn(others: List[Source], out: List[Breach]) -> None:
    pattern = re.compile(r"\b(?:object|class|interface|typealias)\s+HN\b")
    for s in others:
        for number, line in enumerate(s.lines, 1):
            if pattern.search(line):
                out.append(Breach(s.rel, number, "one-hn", "HN", "defines HN outside sharedui", "Use sharedui's: ui.theme.HN."))


def named(sources: List[Source], kinds: Tuple[str, ...]) -> Dict[str, Tuple[Source, Decl]]:
    found: Dict[str, Tuple[Source, Decl]] = {}
    for s in sources:
        for d in s.decls:
            if d.kind in kinds:
                found.setdefault(d.name, (s, d))
    return found


def check_same_names(rule: str, shell: List[Source], other: List[Source], todo: str, skip: Optional[re.Pattern], out: List[Breach]) -> None:
    for kinds, word in ((("composable",), "composable"), (("type",), "class")):
        theirs = named(other, kinds)
        for s in shell:
            for d in s.decls:
                if d.kind in kinds and d.name in theirs and not (skip and skip.fullmatch(d.name)):
                    there = theirs[d.name][0].rel
                    out.append(Breach(s.rel, d.line, rule, d.name, f"the {word} {d.name} is also in {there}", todo))


def check_same_file(modules: Dict[str, List[Source]], out: List[Breach]) -> None:
    where = defaultdict(list)
    for module, sources in modules.items():
        for s in sources:
            where[(s.package, s.name)].append((module, s))
    for (package, name), found in sorted(where.items()):
        if len({module for module, _ in found}) > 1:
            first = found[0][1].rel
            for _, s in found[1:]:
                out.append(Breach(s.rel, 0, "same-file-same-package", name, f"{package}.{name} is also {first}: they clash as the same {name[:-3]}Kt",
                                  "Rename one of the files."))


def check_classpath(root: Path, out: List[Breach]) -> None:
    rule = "app-classpath"
    for rel in CLASSPATH_FILES:
        f = root / rel
        if not f.is_file():
            out.append(Breach(rel, 0, rule, rel, "the checked-in classpath is missing", "From android/: ./gradlew :app:writeRuntimeClasspath"))
            continue
        for m in JETBRAINS_POINTERS.finditer(f.read_text(encoding="utf-8")):
            out.append(Breach(rel, 0, rule, m.group(1), f"JetBrains' {m.group(1)} is on :app's runtime classpath",
                              "It's only a pointer to AndroidX's, and it stays off: compileOnly in sharedui's commonMain (docs/PLATFORMS.md, \"The shared drawing\")."))


def check_no_biometric(root: Path, sources: List[Source], out: List[Breach]) -> None:
    rule = "no-biometric"
    todo = "The owner said no: CLAUDE.md, \"No fingerprints or screen locks\". What loosens permissions or runs code gets a one-tap confirm saying what it does."
    for s in sources:
        for i, line in enumerate(s.lines, 1):
            for m in BIOMETRIC_CODE.finditer(line):
                out.append(Breach(s.rel, i, rule, m.group(0), f"{m.group(0)} is a fingerprint or screen-lock check", todo))
    for rel in BIOMETRIC_BUILD_FILES:
        f = root / rel
        if f.is_file():
            for m in BIOMETRIC_BUILD.finditer(f.read_text(encoding="utf-8")):
                out.append(Breach(rel, 0, rule, m.group(0), f"{m.group(0)} is there for a fingerprint or screen-lock check", todo))


def check_preview_ignore(root: Path, out: List[Breach]) -> None:
    f = root / ".gitignore"
    lines = f.read_text(encoding="utf-8").splitlines() if f.is_file() else []
    if PREVIEW_IGNORE not in lines:
        out.append(Breach(".gitignore", 0, "previews-ignored", PREVIEW_IGNORE, f"{PREVIEW_IGNORE} isn't there", f"Add the line {PREVIEW_IGNORE}"))


class MarginException(NamedTuple):
    file: str
    name: str  # the part and its padding, as the breach names it: "Column:padding(horizontal = 16.dp)"
    why: str


# Where a number at the sides is right, though it looks like a screen's edge to screen-side-margin. Each with why.
MARGIN_ALLOWED = [
    MarginException(SHAREDUI_UI + "session/StatusBar.kt", "LazyColumn:PaddingValues(start = 14.dp, end = 14.dp)",
                    "The working panel's own list of agents and to-dos, inside its card above the message box: the card's padding."),
    MarginException(SHAREDUI_UI + "session/TodoPanel.kt", "LazyColumn:PaddingValues(start = 14.dp, end = 14.dp)",
                    "The to-do list inside its glass card: the card's padding, not the screen's."),
    MarginException(PHONE_UI + "session/AsideCard.kt", "Column:padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 14.dp)",
                    "The /btw answer's own scrolling text, inside its card: the card's padding, not the screen's."),
]

# A screen's outermost edges, on the one side margin (docs/DESIGN.md, "Spacing"; owner, 2026-11-09): through the pieces in
# sharedui's components/ScreenEdges.kt, never a number. A padding with a number at its sides breaks it where it's a screen's
# edge: a list's content padding, a list's item (animateItem), a column that scrolls (verticalScroll), a screen's content
# (fillMaxSize, hazeSource, then(source)), a bar under the status bar (top = top or status), a section's label (Seam) or a
# card's outer edge (a call named ...Card). Padding inside a card, a sheet or a row has none of these, and stays a number.
# The phone's ui/ and sharedui's ui/; not the desktop's, whose window is its own layout with no status bar to line up with.
MARGIN_SIDE = re.compile(r"\b(?:horizontal|start|end)\s*=\s*(\d+(?:\.\d+)?)\.dp")
MARGIN_ALL = re.compile(r"^\s*(\d+(?:\.\d+)?)\.dp\s*$")
MARGIN_CALL = re.compile(r"(?:(\.padding)|(?<![\w.])(PaddingValues))\(")
# A padding after the chain has drawn a surface (a fill, a clip, a ring, glass, a touch target) is that surface's own.
MARGIN_SURFACE = re.compile(r"\.(?:background|clip|border|clickable|combinedClickable|toggleable|selectable|drawBehind|drawWithContent|drawWithCache|sheetBlur|\w*[Gg]lass\w*)\(")
MARGIN_MARKS = re.compile(r"\banimateItem\(|\bverticalScroll\(|\bfillMaxSize\(|\bhazeSource\(|\bthen\(\s*source\s*\)|\btop\s*=\s*(?:top|status|statusTop)\b")


def _close(code: str, open_at: int) -> int:
    depth = 0
    for k in range(open_at, len(code)):
        c = code[k]
        if c in "([{":
            depth += 1
        elif c in ")]}":
            depth -= 1
            if depth == 0:
                return k
    return len(code) - 1


def _chain(code: str, start: int, end: int) -> Tuple[int, int, str]:
    """The argument or the value a modifier chain is part of, from [start, end): its span, and what it's handed to."""
    depth, k = 0, start - 1
    while k >= 0:
        c = code[k]
        if c in ")]}":
            depth += 1
        elif c in "([{":
            if depth == 0:
                break
            depth -= 1
        elif depth == 0 and (c == "," or (c == "=" and code[k - 1] not in "=!<>" and code[k + 1] != "=")):
            break
        k -= 1
    first = k + 1
    depth, j = 0, end
    while j < len(code):
        c = code[j]
        if c in "([":
            depth += 1
        elif c in ")]":
            if depth == 0:
                break
            depth -= 1
        elif depth == 0 and (c in ",{}" or (c == "\n" and not code[j + 1:].lstrip().startswith((".", "?.")))):
            break
        j += 1
    # What it's handed to: the call whose bracket holds it.
    depth, k = 0, first - 1
    while k >= 0:
        c = code[k]
        if c in ")]}":
            depth += 1
        elif c in "([{":
            if depth == 0:
                break
            depth -= 1
        k -= 1
    callee = re.search(r"(\w+)\s*$", code[:max(k, 0)]) if k >= 0 and code[k] == "(" else None
    return first, j, callee.group(1) if callee else ""


def check_screen_margin(screens: List[Source], out: List[Breach]) -> None:
    rule = "screen-side-margin"
    todo = ("Take the side margin from sharedui's components/ScreenEdges.kt: screenPadding() for a list or a scrolling column, "
            "screenSides() for a card, a section's label or a line in a list, barSides() for a top bar (docs/DESIGN.md, \"Spacing\"). "
            "Padding inside a card or a sheet is its own: if that's what this is, add it to MARGIN_ALLOWED in scripts/arch-check.py with why.")
    for s in screens:
        code = s.code
        for m in MARGIN_CALL.finditer(code):
            close = _close(code, m.end() - 1)
            args = code[m.end():close]
            sides = [float(v) for v in MARGIN_SIDE.findall(args)]
            whole = MARGIN_ALL.match(args)
            if whole:
                sides.append(float(whole.group(1)))
            if not any(v > 0 for v in sides):
                continue
            first, last, callee = _chain(code, m.start(), close + 1)
            chain = code[first:last]
            if m.group(2):
                before = code[max(0, m.start() - 40):m.start()]
                edge = re.search(r"contentPadding\s*=\s*$", before) is not None
            elif MARGIN_SURFACE.search(code, first, m.start()):
                edge = False
            else:
                edge = callee == "Seam" or callee.endswith("Card") or MARGIN_MARKS.search(chain) is not None
            if edge:
                said = re.sub(r"\s+", " ", f"{'padding' if m.group(1) else 'PaddingValues'}({args.strip()})")
                line = code.count("\n", 0, m.start()) + 1
                out.append(Breach(s.rel, line, rule, f"{callee}:{said}", f"{said} puts a number at a screen's edge", todo))


def apply_margin_allowlist(found: List[Breach]) -> Tuple[List[Breach], int]:
    left = list(found)
    used = 0
    for entry in MARGIN_ALLOWED:
        hits = [b for b in left if (b.rule, b.file, b.name) == ("screen-side-margin", entry.file, entry.name)]
        if hits:
            used += len(hits)
            left = [b for b in left if b not in hits]
        else:
            left.append(Breach(entry.file, 0, "allowlist", entry.name, f"MARGIN_ALLOWED has {entry.name} here, and it's no longer a breach",
                               "Good: take it out of MARGIN_ALLOWED in scripts/arch-check.py."))
    return left, used


# The kit (docs/DESIGN.md, "The kit"; owner, 2026-11-10: "a full kit, enforced, moved over batch by batch"): a screen in the
# phone's ui/ or sharedui's ui/ draws its buttons, inputs and containers with the kit's pieces, never by hand. The kit's own
# files may: sharedui's components/, console/, theme/, fx/ and platform/, and the phone's components/ (the windows, the blur).
KIT_OWN = tuple(SHAREDUI_UI + p + "/" for p in ("components", "console", "theme", "fx", "platform")) + (PHONE_UI + "components/",)
# Parts written in the sealed sandbox from a description (nebrio-clean), each with a look of its own from its host: they can't
# know the kit and change only through their own CHANGE files (docs/PLATFORMS.md, "The shared drawing").
KIT_SEALED = tuple(SHAREDUI_UI + p + "/" for p in ("activity", "changes", "files", "later", "message", "nav", "providers", "reply", "term", "usage", "voice", "web"))
# What's hand-built, and the kit's piece for it.
KIT_CALLS = [
    ("Pill", "Button (ButtonKind) or IconKey"),
    ("GlassCard", "Card or Panel"),
    ("GlassSheet", "PopupSheet"),
    ("GlassDialog", "PopupDialog or ConfirmDialog"),
    ("GlassWindow", "PopupSheet or PopupDialog"),
    ("Field", "TextInput, MultiLineInput, SearchInput or NumberInput"),
    ("BasicTextField", "TextInput, MultiLineInput, SearchInput or NumberInput"),
]
KIT_TOUCH = re.compile(r"\.(?:clickable|combinedClickable|selectable|toggleable)\s*[({]")
KIT_GLASS = re.compile(r"\.(?:glassChoice|frostedGlass|popupGlass)\s*\(")
HAND_BOX = "clickable box"
HAND_BOX_KIT = "Card, ListRow, Button or IconKey"

# Each file's hand-built parts today, by kind: a count that may only shrink. A file using one more fails; a file using fewer
# fails until its count here comes down (scripts/arch-check.py --kit-counts prints today's). Each batch of screens moved to the
# kit (LATER L152) lowers these; a file that reaches none leaves the list.
KIT_ALLOWED: Dict[str, Dict[str, int]] = {
    PHONE_UI + "AndroidUiPlatform.kt": {"GlassWindow": 1},
    PHONE_UI + "home/History.kt": {"GlassCard": 1, "clickable box": 1},
    PHONE_UI + "home/HomeFilterSheet.kt": {"GlassSheet": 1, "Pill": 2},
    PHONE_UI + "home/HomeScreen.kt": {"Field": 1, "GlassCard": 1, "GlassSheet": 2, "Pill": 10, "clickable box": 1},
    PHONE_UI + "home/HomeSortSheet.kt": {"GlassSheet": 1},
    PHONE_UI + "home/NewSessionPickers.kt": {"BasicTextField": 1, "Field": 1, "Pill": 3, "clickable box": 1},
    PHONE_UI + "home/NewSessionSheet.kt": {"BasicTextField": 1, "Pill": 2},
    PHONE_UI + "home/ServerSwitcher.kt": {"GlassSheet": 2, "clickable box": 1},
    PHONE_UI + "home/SignInSheet.kt": {"GlassSheet": 1},
    PHONE_UI + "onboarding/Onboarding.kt": {"Field": 1, "GlassCard": 2, "Pill": 13},
    PHONE_UI + "onboarding/Scan.kt": {"Pill": 2},
    PHONE_UI + "session/AgentScreen.kt": {"GlassCard": 1, "Pill": 1},
    PHONE_UI + "session/AgentSwitchSheet.kt": {"Field": 1, "Pill": 2},
    PHONE_UI + "session/AsideCard.kt": {"GlassCard": 1, "Pill": 1},
    PHONE_UI + "session/Attach.kt": {"Pill": 3},
    PHONE_UI + "session/AutoContinue.kt": {"GlassCard": 1, "Pill": 9},
    PHONE_UI + "session/QuickPrompts.kt": {"Field": 1, "Pill": 3},
    PHONE_UI + "session/SessionScreen.kt": {"BasicTextField": 1, "GlassCard": 4, "Pill": 14, "clickable box": 2},
    PHONE_UI + "session/TerminalAskCard.kt": {"GlassCard": 1, "Pill": 6},
    PHONE_UI + "settings/AgentSettings.kt": {"GlassCard": 11, "GlassSheet": 1, "Pill": 1},
    PHONE_UI + "settings/AgentVersionSection.kt": {"GlassCard": 1, "Pill": 3},
    PHONE_UI + "settings/CardSwipeSection.kt": {"GlassCard": 1, "GlassSheet": 1},
    PHONE_UI + "settings/ConnectionLog.kt": {"GlassCard": 2, "Pill": 1},
    PHONE_UI + "settings/DebugLogSection.kt": {"GlassCard": 1, "Pill": 6},
    PHONE_UI + "settings/EnvScreens.kt": {"Field": 3, "GlassCard": 2, "GlassSheet": 1, "Pill": 3},
    PHONE_UI + "settings/McpScreens.kt": {"Field": 10, "GlassCard": 10, "GlassSheet": 2, "Pill": 18},
    PHONE_UI + "settings/PluginScreens.kt": {"Field": 3, "GlassCard": 6, "GlassSheet": 2, "Pill": 12},
    PHONE_UI + "settings/RawScreens.kt": {"GlassCard": 2, "Pill": 7},
    PHONE_UI + "settings/Settings.kt": {"GlassCard": 14, "Pill": 4},
    PHONE_UI + "settings/SettingsFormScreen.kt": {"GlassCard": 1},
    PHONE_UI + "settings/SkillScreens.kt": {"GlassCard": 1, "GlassSheet": 1},
    PHONE_UI + "settings/TerminalEngineSection.kt": {"GlassCard": 1},
    PHONE_UI + "settings/VoiceSection.kt": {"GlassCard": 1},
    PHONE_UI + "share/ShareActivity.kt": {"GlassCard": 4, "Pill": 2},
    PHONE_UI + "update/UpdateUi.kt": {"Pill": 7},
    SHAREDUI_UI + "chat/ChatFollow.kt": {"Pill": 1},
    SHAREDUI_UI + "chat/ChatRender.kt": {"Pill": 1},
    SHAREDUI_UI + "chat/LinkAsk.kt": {"GlassDialog": 1, "Pill": 1},
    SHAREDUI_UI + "chat/Transcript.kt": {"Field": 1, "Pill": 12, "clickable box": 1},
    SHAREDUI_UI + "chat/WaitingEditBody.kt": {"Field": 1, "Pill": 2},
    SHAREDUI_UI + "home/CodexPickers.kt": {"Pill": 1},
    SHAREDUI_UI + "home/PickRows.kt": {"clickable box": 1},
    SHAREDUI_UI + "home/PickerParts.kt": {"BasicTextField": 1},
    SHAREDUI_UI + "home/SessionMcp.kt": {"GlassSheet": 1, "Pill": 2},
    SHAREDUI_UI + "home/SessionMenuSheet.kt": {"Field": 1, "GlassDialog": 2, "GlassSheet": 2, "Pill": 2},
    SHAREDUI_UI + "mcp/McpParts.kt": {"Field": 1, "GlassSheet": 2, "Pill": 4},
    SHAREDUI_UI + "session/AgentLine.kt": {"clickable box": 1},
    SHAREDUI_UI + "session/AllowSeveral.kt": {"Pill": 1},
    SHAREDUI_UI + "session/AlwaysSheet.kt": {"Field": 1, "GlassSheet": 1, "Pill": 2, "clickable box": 1},
    SHAREDUI_UI + "session/BlockedTab.kt": {"GlassCard": 1, "Pill": 3},
    SHAREDUI_UI + "session/ChatList.kt": {"Pill": 1},
    SHAREDUI_UI + "session/Commands.kt": {"GlassCard": 1},
    SHAREDUI_UI + "session/CommandsTab.kt": {"Field": 3, "Pill": 7},
    SHAREDUI_UI + "session/McpTab.kt": {"Pill": 6},
    SHAREDUI_UI + "session/MessageMenu.kt": {"Pill": 3},
    SHAREDUI_UI + "session/ModelSwitch.kt": {"clickable box": 1},
    SHAREDUI_UI + "session/RulesPart.kt": {"Pill": 1},
    SHAREDUI_UI + "session/SessionInfo.kt": {"clickable box": 1},
    SHAREDUI_UI + "session/SessionSheet.kt": {"Pill": 1, "clickable box": 2},
    SHAREDUI_UI + "session/StatusBar.kt": {"GlassCard": 1},
    SHAREDUI_UI + "session/TerminalTextCard.kt": {"GlassCard": 1, "Pill": 2},
    SHAREDUI_UI + "session/UsageStrip.kt": {"clickable box": 1},
    SHAREDUI_UI + "settings/AgentRulesParts.kt": {"Field": 3, "GlassCard": 4, "Pill": 11},
    SHAREDUI_UI + "settings/JsonFoldRows.kt": {"BasicTextField": 1},
    SHAREDUI_UI + "settings/SettingsFormList.kt": {"Field": 4, "GlassCard": 2, "Pill": 7},
    SHAREDUI_UI + "settings/TopBarSection.kt": {"GlassCard": 1, "Pill": 1},
}


def kit_scope(s: "Source") -> bool:
    return s.rel.startswith((PHONE_UI, SHAREDUI_UI)) and not s.rel.startswith(KIT_OWN + KIT_SEALED)


def hand_built(s: "Source") -> Dict[str, List[int]]:
    """Where [s] builds a button, an input or a container by hand: each kind and the lines it's on."""
    found: Dict[str, List[int]] = defaultdict(list)
    code = s.code
    for name, _ in KIT_CALLS:
        for m in re.finditer(rf"(?<![\w.])(?<!fun ){name}\s*\(", code):
            found[name].append(code.count("\n", 0, m.start()) + 1)
    for m in KIT_TOUCH.finditer(code):
        close = _close(code, m.end() - 1)
        first, last, _ = _chain(code, m.start(), close + 1)
        chain = code[first:last]
        if (".border(" in chain and ".background(" in chain) or KIT_GLASS.search(chain):
            found[HAND_BOX].append(code.count("\n", 0, m.start()) + 1)
    return found


def check_kit(sources: List["Source"], out: List[Breach]) -> int:
    """The kit-only rule against KIT_ALLOWED. Returns how many known uses the allowlist held."""
    rule = "kit-only"
    kits = dict(KIT_CALLS)
    kits[HAND_BOX] = HAND_BOX_KIT
    seen = set()
    held = 0
    for s in sources:
        if not kit_scope(s):
            continue
        seen.add(s.rel)
        allowed = KIT_ALLOWED.get(s.rel, {})
        found = hand_built(s)
        for kind in sorted(set(found) | set(allowed)):
            n, may = len(found.get(kind, [])), allowed.get(kind, 0)
            held += min(n, may)
            if n > may:
                lines = ", ".join(str(x) for x in found[kind])
                what = (f"a hand-built {kind} (lines {lines})" if kind == HAND_BOX else f"{kind}( (lines {lines})")
                out.append(Breach(s.rel, found[kind][-1], rule, kind, f"{n} of {what}, and KIT_ALLOWED lets it have {may}",
                                  f"Use the kit's {kits[kind]} (docs/DESIGN.md, \"The kit\"). A count never grows."))
            elif n < may:
                out.append(Breach(s.rel, 0, "allowlist", kind, f"KIT_ALLOWED lets it have {may} {kind}, and it has {n}",
                                  f"Good: lower it to {n} in KIT_ALLOWED in scripts/arch-check.py (or take the line out at 0)."))
    for rel, kinds in KIT_ALLOWED.items():
        if rel not in seen:
            for kind in kinds:
                out.append(Breach(rel, 0, "allowlist", kind, f"KIT_ALLOWED has {kind} in {rel}, which isn't a screen there any more",
                                  "Good: take its line out of KIT_ALLOWED in scripts/arch-check.py."))
    return held


def kit_counts(sources: List["Source"]) -> str:
    """Today's KIT_ALLOWED, to paste in after a batch."""
    lines = ["KIT_ALLOWED: Dict[str, Dict[str, int]] = {"]
    for s in sorted((s for s in sources if kit_scope(s)), key=lambda s: s.rel):
        found = hand_built(s)
        if found:
            counts = ", ".join(f'"{k}": {len(v)}' for k, v in sorted(found.items()))
            folder = "PHONE_UI" if s.rel.startswith(PHONE_UI) else "SHAREDUI_UI"
            rest = s.rel[len(PHONE_UI if folder == "PHONE_UI" else SHAREDUI_UI):]
            lines.append(f'    {folder} + "{rest}": {{{counts}}},')
    lines.append("}")
    return "\n".join(lines)


def sources_in(root: Path, *folders: str) -> List[Source]:
    found = []
    for folder in folders:
        found += [Source(root, p) for p in sorted((root / folder).rglob("*.kt"))]
    return found


def apply_allowlist(root: Path, found: List[Breach]) -> Tuple[List[Breach], int]:
    later = root / "docs/LATER.md"
    rows = later.read_text(encoding="utf-8").splitlines() if later.is_file() else []
    left = list(found)
    used = 0
    for entry in ALLOWED:
        row = next((r for r in rows if re.match(rf"\|\s*{entry.later}\s*\|", r)), None)
        for name in entry.names:
            hits = [b for b in left if (b.rule, b.file, b.name) == (entry.rule, entry.file, name)]
            if hits:
                used += len(hits)
                left = [b for b in left if b not in hits]
                if row is None or name not in row:
                    left.append(Breach(entry.file, 0, "allowlist", name, f"its allowlist entry points at {entry.later} in docs/LATER.md, and that row doesn't name it",
                                       f"Fix the row or the entry in scripts/arch-check.py. Why it's allowed: {entry.why}"))
            else:
                left.append(Breach(entry.file, 0, "allowlist", name, f"the allowlist has {name} here, and it's no longer a breach",
                                   f"Good: take it out of ALLOWED in scripts/arch-check.py, and out of {entry.later} in docs/LATER.md."))
    return left, used


def check(root: Path) -> Tuple[List[Breach], int, int]:
    sharedui = sources_in(root, A + "sharedui/src")
    shared = sources_in(root, A + "shared/src")
    app_all = sources_in(root, A + "app/src")
    desktop_all = sources_in(root, A + "desktop/src")
    app = [s for s in app_all if s.rel.startswith((A + "app/src/main/", A + "app/src/debug/"))]
    desktop = [s for s in desktop_all if s.rel.startswith(A + "desktop/src/main/")]
    phone_ui = [s for s in app if s.rel.startswith(PHONE_UI)]
    desk_ui = [s for s in desktop if s.rel.startswith(DESK_UI)]

    out: List[Breach] = []
    check_sharedui_common(root, sharedui, out)
    check_sharedui_layers(sharedui, out)
    check_shared(root, shared, out)
    check_desktop_kit(desktop_all, kit_of(sharedui), out)
    check_one_hn(app_all + shared + desktop_all, out)
    move = "Move it into sharedui and use it from both. If it's really another thing, give it another name."
    check_same_names("phone-sharedui-same-name", phone_ui, sharedui, move, None, out)
    check_same_names("desktop-sharedui-same-name", desk_ui, sharedui, move, None, out)
    check_same_names("phone-desktop-same-name", desk_ui, phone_ui, "Don't copy: move the phone's into sharedui and use it from both (CLAUDE.md, \"The rules\"). If it's really another thing, give it another name.", OWN_LAYOUT, out)
    check_same_file({"app": app, "shared": [s for s in shared if "/src/commonMain/" in s.rel], "sharedui": sharedui, "desktop": desktop}, out)
    check_classpath(root, out)
    check_no_biometric(root, sharedui + shared + app_all + desktop_all, out)
    check_preview_ignore(root, out)
    margin: List[Breach] = []
    check_screen_margin(phone_ui + [s for s in sharedui if s.rel.startswith(SHAREDUI_UI)], margin)
    margin, margin_allowed = apply_margin_allowlist(margin)
    kit: List[Breach] = []
    kit_held = check_kit(phone_ui + sharedui, kit)
    left, allowed = apply_allowlist(root, out)
    return left + margin + kit, allowed + margin_allowed + kit_held, len(sharedui) + len(shared) + len(app_all) + len(desktop_all)


def main() -> int:
    parser = argparse.ArgumentParser(description="Hypernova's architecture rules, without compiling.")
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parent.parent, help="the repository (default: this one)")
    parser.add_argument("--kit-counts", action="store_true", help="print today's KIT_ALLOWED, to paste in after a batch moves to the kit")
    args = parser.parse_args()
    root = args.root.resolve()
    if not (root / A).is_dir():
        print(f"arch-check: no android/ in {root}", file=sys.stderr)
        return 2
    if args.kit_counts:
        print(kit_counts(sources_in(root, A + "app/src/main", A + "sharedui/src")))
        return 0
    began = time.monotonic()
    left, allowed, files = check(root)
    took = time.monotonic() - began
    for b in sorted(left, key=lambda b: (b.rule, b.file, b.line)):
        print(f"{b.file}{f':{b.line}' if b.line else ''}: [{b.rule}] {b.what}. {b.todo}")
    if left:
        print(f"arch-check: {len(left)} broken in {files} Kotlin files, {took:.1f}s. See docs/PLATFORMS.md, \"The rules' checks\".")
        return 1
    print(f"arch-check: ok, {files} Kotlin files, {allowed} known breaches on the allowlist, {took:.1f}s")
    return 0


if __name__ == "__main__":
    sys.exit(main())
