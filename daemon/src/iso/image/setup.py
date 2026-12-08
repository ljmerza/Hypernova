"""An isolated session's ~/.claude.json, written as root at container start (entry.sh).

The owner's ~/.claude.json never enters the container: the server picks this session's MCP servers into
/host-claude/mcp.json (reachable by root only) and this writes a fresh ~/.claude.json from it, the session's
project trusted, onboarding done and updates off. Prints names and counts only, never a value."""
import json
import os
import stat
import sys
import tempfile

HOST_JSON = "/host-claude/mcp.json"


def read_json(p):
    # Never through a link, only a plain file, and capped.
    try:
        fd = os.open(p, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK | os.O_CLOEXEC)
    except OSError:
        return {}
    try:
        st = os.fstat(fd)
        if not stat.S_ISREG(st.st_mode) or st.st_size > 4 * 1024 * 1024:
            return {}
        with os.fdopen(fd, encoding="utf-8") as f:
            fd = -1
            v = json.load(f)
        return v if isinstance(v, dict) else {}
    except (OSError, ValueError):
        return {}
    finally:
        if fd >= 0:
            os.close(fd)


def main():
    home = os.environ["ISO_HOME"]
    cwd = os.environ["ISO_CWD"]
    uid = int(os.environ["ISO_UID"])
    gid = int(os.environ["ISO_GID"])
    picked = read_json(HOST_JSON)
    user = picked.get("user") if isinstance(picked.get("user"), dict) else {}
    local = picked.get("local") if isinstance(picked.get("local"), dict) else {}
    project = {"mcpServers": local, "hasTrustDialogAccepted": True, "hasCompletedProjectOnboarding": True,
               "projectOnboardingSeenCount": 1}
    projects = {}
    # The extra folders (--add-dir) are trusted too, with nothing else of theirs: no MCP servers of their own.
    try:
        extra = json.loads(os.environ.get("ISO_FOLDERS", "[]"))
    except ValueError:
        extra = []
    for p in extra if isinstance(extra, list) else []:
        if isinstance(p, str) and p.startswith("/"):
            projects[p] = {"hasTrustDialogAccepted": True, "hasCompletedProjectOnboarding": True, "projectOnboardingSeenCount": 1}
    projects[cwd] = project
    config = {"hasCompletedOnboarding": True, "installMethod": "native", "autoUpdates": False,
              "bypassPermissionsModeAccepted": True, "mcpServers": user, "projects": projects}
    fd, tmp = tempfile.mkstemp(dir=home, prefix=".iso-")
    with os.fdopen(fd, "w", encoding="utf-8") as f:
        json.dump(config, f, indent=2)
        f.write("\n")
    os.chmod(tmp, 0o600)
    os.chown(tmp, uid, gid)
    os.replace(tmp, os.path.join(home, ".claude.json"))
    print(f"iso: ~/.claude.json with {len(user)} user and {len(local)} project MCP server(s)", file=sys.stderr)


if __name__ == "__main__":
    main()
