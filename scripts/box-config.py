"""The box's Claude Code configuration, carried over from the host at each start (docs/LINUX.md, "The box").

    config.py stage <mounts> <stage>   as root: the allowed items from the read-only mounts (<mounts>/claude, the
                                       host's ~/.claude or some of its items, and <mounts>/claude.json), into a new folder
    config.py apply <stage> <home>     as the user: that folder into the box's own ~/.claude and ~/.claude.json
    config.py autonomy on|off <home>   as the user: bypass permissions in the box's own settings, or not

What's carried over: settings.json, CLAUDE.md, skills/, agents/, commands/ and plugins/, each replacing the box's
copy, and the `mcpServers` of the host's ~/.claude.json, merged into the box's own (a host's server replaces the
box's of the same name). Nothing else: never projects/, history, todos, shell snapshots, jobs, logs,
.credentials.json or the rest of ~/.claude.json. An item the host doesn't have is skipped, and the box's copy stays.
Nothing here prints what a file holds: only names and counts.
"""
import json
import os
import shutil
import sys
import tempfile

ITEMS = ["settings.json", "CLAUDE.md", "skills", "agents", "commands", "plugins"]
WORK = "/work"


def say(text):
    print("box: " + text, flush=True)


def read_json(path, default):
    try:
        with open(path, encoding="utf-8") as f:
            value = json.load(f)
        return value if isinstance(value, dict) else default
    except (OSError, ValueError):
        return default


def write_json(path, value, mode=0o600):
    """Atomically, as the user's own file."""
    folder = os.path.dirname(path)
    fd, tmp = tempfile.mkstemp(dir=folder, prefix=".box-")
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as f:
            json.dump(value, f, indent=2)
            f.write("\n")
        os.chmod(tmp, mode)
        os.replace(tmp, path)
    except BaseException:
        if os.path.exists(tmp):
            os.unlink(tmp)
        raise


def count_files(path):
    if os.path.isfile(path):
        return 1
    return sum(len(files) for _, _, files in os.walk(path))


def stage(mounts, out):
    """Root: copies only what's allowed. Links are followed (the host's may point anywhere in its home), and a
    link to nothing is skipped."""
    got, missing = [], []
    for item in ITEMS:
        src = os.path.join(mounts, "claude", item)
        if not os.path.exists(src):
            missing.append(item)
            continue
        dst = os.path.join(out, item)
        if os.path.isdir(src):
            shutil.copytree(src, dst, symlinks=False, ignore_dangling_symlinks=True)
        else:
            shutil.copyfile(src, dst)
        got.append("%s (%d file%s)" % (item, count_files(dst), "" if count_files(dst) == 1 else "s") if os.path.isdir(dst) else item)
    # Taken out here, as root, so the host daemon's hook secret never reaches anything the user can read.
    settings_file = os.path.join(out, "settings.json")
    if os.path.isfile(settings_file):
        settings = read_json(settings_file, None)
        if settings is None:
            os.unlink(settings_file)
            say("the host's settings.json isn't a JSON object, so it isn't carried over")
        elif strip_loopback_hooks(settings):
            write_json(settings_file, settings)
    host_json = os.path.join(mounts, "claude.json")
    servers = None
    if os.path.isfile(host_json):
        servers = read_json(host_json, {}).get("mcpServers")
        if isinstance(servers, dict):
            write_json(os.path.join(out, "mcpServers.json"), servers)
            got.append("%d MCP server%s from ~/.claude.json" % (len(servers), "" if len(servers) == 1 else "s"))
        else:
            got.append("no MCP servers in ~/.claude.json")
    else:
        missing.append("~/.claude.json")
    say("config from the host: " + (", ".join(got) if got else "nothing"))
    if missing:
        say("not on the host, skipped: " + ", ".join(missing))


def remove(path):
    if os.path.islink(path) or os.path.isfile(path):
        os.unlink(path)
    elif os.path.isdir(path):
        shutil.rmtree(path)


def strip_loopback_hooks(settings):
    """The host's Hypernova hooks carry the host daemon's secret: they never land here (the box's own go in at
    `hypernova integrate`)."""
    hooks = settings.get("hooks")
    if not isinstance(hooks, dict):
        return 0
    gone = 0
    for event, groups in list(hooks.items()):
        if not isinstance(groups, list):
            continue
        kept = []
        for g in groups:
            entries = g.get("hooks") if isinstance(g, dict) else None
            if not isinstance(entries, list):
                kept.append(g)
                continue
            left = [h for h in entries if not (isinstance(h, dict) and isinstance(h.get("url"), str) and h["url"].startswith("http://127.0.0.1:") and "/hooks/" in h["url"])]
            gone += len(entries) - len(left)
            if left:
                kept.append(dict(g, hooks=left))
        if kept:
            hooks[event] = kept
        else:
            del hooks[event]
    return gone


def rehome_plugins(folder, home):
    """Plugins' own lists name where they're installed, by the host's path: the same place in this home."""
    target = os.path.join(home, ".claude", "plugins") + "/"

    def fix(v):
        if isinstance(v, str):
            i = v.find("/.claude/plugins/")
            return target + v[i + len("/.claude/plugins/"):] if v.startswith("/") and i >= 0 else v
        if isinstance(v, list):
            return [fix(x) for x in v]
        if isinstance(v, dict):
            return {k: fix(x) for k, x in v.items()}
        return v

    changed = 0
    for name in os.listdir(folder):
        path = os.path.join(folder, name)
        if not name.endswith(".json") or not os.path.isfile(path):
            continue
        try:
            with open(path, encoding="utf-8") as f:
                value = json.load(f)
        except (OSError, ValueError):
            continue
        fixed = fix(value)
        if fixed != value:
            write_json(path, fixed, 0o644)
            changed += 1
    return changed


def apply(staged, home):
    claude = os.path.join(home, ".claude")
    os.makedirs(claude, mode=0o700, exist_ok=True)
    for item in ITEMS:
        src = os.path.join(staged, item)
        if not os.path.exists(src):
            continue
        dst = os.path.join(claude, item)
        remove(dst)
        shutil.move(src, dst)
    plugins = os.path.join(claude, "plugins")
    if os.path.isdir(plugins):
        rehome_plugins(plugins, home)
    servers_file = os.path.join(staged, "mcpServers.json")
    if os.path.isfile(servers_file):
        servers = read_json(servers_file, {})
        state_file = os.path.join(home, ".claude.json")
        state = read_json(state_file, {})
        mine = state.get("mcpServers") if isinstance(state.get("mcpServers"), dict) else {}
        state["mcpServers"] = dict(mine, **servers)
        write_json(state_file, state)
    shutil.rmtree(staged, ignore_errors=True)


def autonomy(on, home):
    """On: every Claude Code session in the box skips permission prompts (bypass permissions), with Claude Code's
    own warning screen accepted. Off: a bypass default the host's settings carried is taken out, so the box asks.
    Either way the box's first-run screens are done, and /work, the box's one repository, is trusted."""
    settings_file = os.path.join(home, ".claude", "settings.json")
    settings = read_json(settings_file, {})
    perms = settings.get("permissions") if isinstance(settings.get("permissions"), dict) else {}
    if on:
        perms["defaultMode"] = "bypassPermissions"
        settings["skipDangerousModePermissionPrompt"] = True
    elif perms.get("defaultMode") == "bypassPermissions":
        del perms["defaultMode"]
    if perms:
        settings["permissions"] = perms
    else:
        settings.pop("permissions", None)
    os.makedirs(os.path.dirname(settings_file), mode=0o700, exist_ok=True)
    write_json(settings_file, settings)
    state_file = os.path.join(home, ".claude.json")
    state = read_json(state_file, {})
    state["hasCompletedOnboarding"] = True
    projects = state.get("projects") if isinstance(state.get("projects"), dict) else {}
    work = projects.get(WORK) if isinstance(projects.get(WORK), dict) else {}
    work.update({"hasTrustDialogAccepted": True, "hasCompletedProjectOnboarding": True})
    projects[WORK] = work
    state["projects"] = projects
    write_json(state_file, state)
    say("autonomy: " + ("ON: Claude Code in this box runs without asking (bypass permissions)" if on else "off: Claude Code asks, and the phone answers"))


def main(argv):
    if len(argv) == 3 and argv[0] == "stage":
        return stage(argv[1], argv[2])
    if len(argv) == 3 and argv[0] == "apply":
        return apply(argv[1], argv[2])
    if len(argv) == 3 and argv[0] == "autonomy" and argv[1] in ("on", "off"):
        return autonomy(argv[1] == "on", argv[2])
    print(__doc__, file=sys.stderr)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]) or 0)
