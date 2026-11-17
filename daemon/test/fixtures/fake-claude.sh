#!/bin/sh
# Stand-in for Claude Code's command-line program, for tests only.
# It never touches a real account, a credentials file or the network:
# "signing in" creates the marker file `signed-in` in $FAKE_CLAUDE_STATE.
# POSIX sh (dash): no bash-only syntax.

state_dir=${FAKE_CLAUDE_STATE:-${TMPDIR:-/tmp}}
default_expiry='2028-01-01T00:00:00.000Z'
client_id='f4ce0000-c1a0-4de0-8000-00000000c0de'

saved_stty=''
bg_pid=''

# Restores the terminal (when we changed it) and stops a pending wait.
cleanup() {
	if [ -n "$bg_pid" ]; then
		kill "$bg_pid" 2>/dev/null
		bg_pid=''
	fi
	if [ -n "$saved_stty" ]; then
		stty "$saved_stty" 2>/dev/null
		saved_stty=''
	fi
}

finish() {
	cleanup
	exit "$1"
}

# Hexadecimal digits (letters and digits only) that are a fixed function
# of the seed $1: no randomness, clock or pid, so the same seed gives the
# same digits on every run and every machine. $2 of them, in $hex.
# A linear congruential generator modulo 2^31 (every product stays below
# 2^62, so plain shell arithmetic never overflows); each step gives its full
# value as 8 digits. The first step is a one-to-one function of the seed
# (modulo 2^31), so different seeds below 2^31 give different digits.
seeded_hex() {
	x=$(($1 % 2147483648))
	hex=''
	while [ "${#hex}" -lt "$2" ]; do
		x=$(((x * 1103515245 + 12345) % 2147483648))
		hex="$hex$(printf '%08x' "$x")"
	done
	hex=$(printf '%s' "$hex" | cut -c "1-$2")
}

# "About a second": the server taking a moment to answer. Run in the
# background and waited for, so that a signal ends the wait at once and
# never leaves a sleeping process behind.
pause() {
	sleep "$1" &
	bg_pid=$!
	wait "$bg_pid"
	bg_pid=''
}

err() {
	printf '%s\n' "$1" >&2
}

prompt() {
	printf '%s' 'Paste code here if prompted > '
}

status() {
	if [ -e "$state_dir/signed-in" ]; then
		expires=${FAKE_CLAUDE_LOGIN_EXPIRES-$default_expiry}
		if [ "$expires" = null ]; then
			expires_json=null
		else
			expires_json="\"$expires\""
		fi
		printf '{"loggedIn":true,"authMethod":"claude.ai","apiProvider":"firstParty","loginExpiresAt":%s,"email":"fake.user@example.com","orgId":"0f0f0f0f-fa4e-4000-8000-000000000001","orgName":"Fake Org (stand-in)","subscriptionType":"max"}\n' "$expires_json"
		exit 0
	fi
	printf '%s\n' '{"loggedIn":false,"authMethod":"none","apiProvider":"firstParty","loginExpiresAt":null}'
	exit 1
}

# Adds one to `logins` and notes the arguments in `login-args`, under a
# small lock so that runs at the same moment each get their own count.
count_login() {
	lock="$state_dir/.logins.lock"
	tries=0
	while ! mkdir "$lock" 2>/dev/null; do
		tries=$((tries + 1))
		if [ "$tries" -ge 100 ]; then
			break
		fi
		sleep 0.05
	done
	n=$(cat "$state_dir/logins" 2>/dev/null)
	case $n in
	'' | *[!0-9]*) n=0 ;;
	esac
	n=$((n + 1))
	printf '%s\n' "$n" >"$state_dir/logins.tmp.$$"
	mv -f "$state_dir/logins.tmp.$$" "$state_dir/logins"
	printf '%s\n' "$*" >>"$state_dir/login-args"
	rmdir "$lock" 2>/dev/null
}

# The answer to a whole code, after the server's moment.
# $1: the code line; $2: the failure line for this style.
answer_code() {
	pause 1
	case $1 in
	Held*)
		err "Your account is on hold and can't sign in to Claude Code. View details or appeal: https://claude.ai/settings/account"
		finish 1
		;;
	Wrong*)
		err "$2"
		finish 1
		;;
	?*"#$state")
		: >"$state_dir/signed-in"
		printf '%s\n' 'Login successful.'
		finish 0
		;;
	*)
		err "$2"
		finish 1
		;;
	esac
}

# Reads one line into $line; false at the end of input. A last line
# without a newline still counts; a trailing carriage return is dropped.
read_line() {
	line=''
	if IFS= read -r line; then
		:
	elif [ -z "$line" ]; then
		return 1
	fi
	line=${line%"$(printf '\r')"}
	return 0
}

login() {
	trap 'finish 130' INT
	trap 'finish 143' TERM
	trap 'finish 129' HUP

	style=${FAKE_CLAUDE_STYLE:-}
	# The older prompt puts the terminal in raw mode: nothing typed echoes.
	if [ "$style" != 2.1.326 ] && [ -t 0 ]; then
		saved_stty=$(stty -g 2>/dev/null)
		stty -echo -icanon 2>/dev/null
	fi

	count_login "$@"
	# The state and challenge depend on the run number n alone (CHANGE-1),
	# so the whole address depends only on n and --console. The state holds
	# n before the `x`, so different n always give different states.
	seeded_hex "$((n * 2 + 1))" 32
	state="FakeState${n}x$hex"
	seeded_hex "$((n * 2))" 43
	challenge=$hex
	host=claude.ai
	if [ "${1:-}" = --console ]; then
		host=platform.claude.com
	fi

	printf '%s\n' 'Opening browser to sign in…'
	printf '%s\n' "If the browser didn't open, visit: https://$host/oauth/authorize?code=true&client_id=$client_id&response_type=code&redirect_uri=https%3A%2F%2Fplatform.claude.com%2Foauth%2Fcode%2Fcallback&scope=user%3Ainference+user%3Aprofile+user%3Asessions%3Aclaude_code&code_challenge=$challenge&code_challenge_method=S256&state=$state"

	if [ "$style" = 2.1.326 ]; then
		prompt
		while read_line; do
			case $line in
			*http://* | *https://*)
				err "That's a web address, not the code. If it's a sign-in link, open it in your browser. If the last page shows a code, paste it here."
				prompt
				;;
			'')
				prompt
				;;
			?*'#'?*)
				printf '%s\n' 'Signing in…'
				answer_code "$line" "Couldn't log in: That code wasn't accepted. It may be incomplete, expired, already used, or from an earlier sign-in attempt. Sign in again to get a new code."
				;;
			*)
				err "That doesn't look like the full code. Copy all of it, including the # in the middle."
				prompt
				;;
			esac
		done
	else
		prompt
		while read_line; do
			case $line in
			?*'#'?*)
				answer_code "$line" 'Login failed: Authentication failed: Invalid authorization code'
				;;
			*)
				err 'Invalid code. Please make sure the full code was copied.'
				;;
			esac
		done
	fi
	finish 1
}

# Replaces every occurrence of secret $2 in $1 by [redacted]; result in $out.
redact() {
	out=''
	rest=$1
	if [ -n "$2" ]; then
		while :; do
			case $rest in
			*"$2"*)
				out="$out${rest%%"$2"*}[redacted]"
				rest=${rest#*"$2"}
				;;
			*) break ;;
			esac
		done
	fi
	out="$out$rest"
}

interactive() {
	entry="pid=$$ args=[$*] ANTHROPIC_BASE_URL=${ANTHROPIC_BASE_URL:-none} ANTHROPIC_AUTH_TOKEN=${ANTHROPIC_AUTH_TOKEN+set}"
	if [ -z "${ANTHROPIC_AUTH_TOKEN+set}" ]; then
		entry="${entry}unset"
	fi
	# The token's value is never written, even if it turns up elsewhere.
	redact "$entry" "${ANTHROPIC_AUTH_TOKEN:-}"
	printf '%s\n' "$out" >>"$state_dir/runs.log"
	printf '%s\n' 'Claude Code stand-in: interactive session started, waiting.'
	# Becomes the sleep itself, so a signal to this pid ends it all at once.
	exec sleep 3600
}

case ${1:-} in
--version)
	printf '%s\n' '9.9.9 (Claude Code)'
	exit 0
	;;
--help)
	cat <<'EOF'
Usage: claude [options] [command] [prompt]

Claude Code (test stand-in) - starts an interactive session by default.

Arguments:
  prompt                Your prompt

Options:
  --help                Display help for command
  --version             Output the version number

Commands:
  auth                  Manage authentication
EOF
	exit 0
	;;
auth)
	case ${2:-} in
	status)
		status
		;;
	login)
		shift 2
		login "$@"
		;;
	esac
	;;
esac

interactive "$@"
