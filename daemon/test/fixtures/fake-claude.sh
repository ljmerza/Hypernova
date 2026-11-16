#!/bin/sh
# A stand-in for Claude Code in tests (and a test daemon), so nothing ever signs the owner in or
# out: `--version`, `auth status --json` (signed in once a sign-in here has finished, as a file in
# $FAKE_CLAUDE_STATE says), and `auth login`, which prints what Claude Code 2.1.300's `auth login`
# prints (2.1.322's words are the same) and takes a pasted code ("code#state", as the sign-in page
# gives it), without echoing it, as 2.1.319 to 2.1.322 do. Anything else just
# waits, like an interactive session nobody types into.
#
# The login, as the real command behaves (a plain line prompt, not the interactive /login screen):
# each run is a sign-in with an address of its own (its own state and PKCE challenge). A line
# without both halves of a code gets "Invalid code…" and the prompt waits for another. A code the
# server refuses (a wrong or spent code, or another sign-in's: here one starting "Wrong", or with
# another state) ends the command: "Login failed: …", exit 1. A right one for an account on hold
# (here one starting "Held") ends it too, with why and no "Login failed". The right one: "Login
# successful.".
S="${FAKE_CLAUDE_STATE:-/tmp}"
case "$1 $2" in
  "--version "*)
    echo "9.9.9 (Claude Code)"
    ;;
  "--help "*)
    printf 'Usage: claude [options] [command] [prompt]\n\nCommands:\n  auth            Manage authentication\n'
    ;;
  "auth status")
    # When the stored sign-in ends, as 2.1.318 and later print it: an ISO date in UTC, or null
    # ($FAKE_CLAUDE_LOGIN_EXPIRES: a date, or "null").
    exp="${FAKE_CLAUDE_LOGIN_EXPIRES:-2027-02-14T09:30:00.000Z}"
    [ "$exp" = null ] || exp="\"$exp\""
    if [ -f "$S/signed-in" ]; then
      echo '{"loggedIn":true,"authMethod":"claude.ai","apiProvider":"firstParty","loginExpiresAt":'"$exp"',"email":"someone@example.com","orgId":"org-1","orgName":"Example Org","subscriptionType":"max"}'
    else
      echo '{"loggedIn":false,"authMethod":"none","apiProvider":"firstParty","loginExpiresAt":null}'
      exit 1
    fi
    ;;
  "auth login")
    # Each run a new sign-in: the runs are counted in $S/logins.
    n=$(( $(cat "$S/logins" 2>/dev/null || echo 0) + 1 ))
    echo "$n" > "$S/logins"
    # How it was asked to sign in: the words after "auth login", a run a line.
    shift 2
    echo "$*" >> "$S/login-args"
    state="FakeState${n}x0123456789abcdefghijklmnopqrstuvw"
    # The Console's page is on another host, as the real command's is (Claude Code 2.1.317).
    host=claude.ai
    [ "$1" = "--console" ] && host=platform.claude.com
    url="https://${host}/oauth/authorize?code=true&client_id=00000000-0000-4000-8000-000000000000&response_type=code&redirect_uri=https%3A%2F%2Fplatform.claude.com%2Foauth%2Fcode%2Fcallback&scope=user%3Ainference+user%3Aprofile+user%3Asessions%3Aclaude_code&code_challenge=FakeChallenge${n}x0123456789abcdefghijklmnopqrs&code_challenge_method=S256&state=${state}"
    printf 'Opening browser to sign in\342\200\246\n'
    printf "If the browser didn't open, visit: %s\n" "$url"
    if [ "${FAKE_CLAUDE_STYLE:-}" = 2.1.326 ]; then
      # Claude Code 2.1.326 (measured): the prompt echoes; a line it turns away gets a sentence and the prompt
      # again on a new line; a code it takes gets "Signing in…" at once, and a refused one ends the command with
      # "Couldn't log in: …", exit 1, where 2.1.325 wrote "Login failed: …"
      # (test/fixtures/login-screens/auth-login-326-*.txt).
      prompt='Paste code here if prompted > '
      printf '%s' "$prompt"
      while read -r code; do
        case "$code" in
          *http://*|*https://*)
            echo "That's a web address, not the code. If it's a sign-in link, open it in your browser. If the last page shows a code, paste it here." >&2
            printf '%s' "$prompt"
            continue
            ;;
          ?*"#"?*) ;;
          "") printf '%s' "$prompt"; continue ;;
          *)
            echo "That doesn't look like the full code. Copy all of it, including the # in the middle." >&2
            printf '%s' "$prompt"
            continue
            ;;
        esac
        printf 'Signing in\342\200\246\n'
        sleep 1
        case "$code" in
          Wrong*) ;;
          Held*)
            echo "Your account is on hold and can't sign in to Claude Code. View details or appeal: https://claude.ai/settings/account" >&2
            exit 1
            ;;
          ?*"#$state")
            touch "$S/signed-in"
            echo "Login successful."
            exit 0
            ;;
        esac
        echo "Couldn't log in: That code wasn't accepted. It may be incomplete, expired, already used, or from an earlier sign-in attempt. Sign in again to get a new code." >&2
        exit 1
      done
      exit 1
    fi
    # The real command puts its terminal in raw mode at the prompt (no echo; Claude Code 2.1.319 to 2.1.322,
    # measured): nothing typed shows, and what it answers lands on the prompt's own line
    # (test/fixtures/login-screens/auth-login-*.txt).
    [ -t 0 ] && stty -echo -icanon 2>/dev/null
    printf 'Paste code here if prompted > '
    while read -r code; do
      case "$code" in
        ?*"#"?*)
          # The server takes a moment to answer.
          sleep 1
          case "$code" in
            Wrong*) ;;
            # A right code for an account Anthropic has put on hold: not about the code at all.
            Held*)
              echo "Your account is on hold and can't sign in to Claude Code. View details or appeal: https://claude.ai/settings/account" >&2
              exit 1
              ;;
            ?*"#$state")
              touch "$S/signed-in"
              echo "Login successful."
              exit 0
              ;;
          esac
          echo "Login failed: Authentication failed: Invalid authorization code" >&2
          exit 1
          ;;
        *) echo "Invalid code. Please make sure the full code was copied." >&2 ;;
      esac
    done
    exit 1
    ;;
  *)
    # An interactive session: say how it was started (whether a provider key came, never the key), then wait.
    echo "$$ args=$* base=${ANTHROPIC_BASE_URL:-none} key=${ANTHROPIC_AUTH_TOKEN:+set}" >> "$S/runs.log"
    echo "Claude Code (stand-in) is waiting."
    sleep 3600
    ;;
esac
