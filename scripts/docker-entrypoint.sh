#!/bin/sh
# First program of the container. Puts the product's hooks and shell function
# in place with this container's own secrets, then becomes the container's
# command (by default `nebrio run`). A failure to integrate is reported
# but never stops the container.
set -u

nebrio integrate >/dev/null 2>&1 ||
	echo "nebrio: couldn't set up the hooks and the claude shell function; run 'nebrio doctor' to see why." >&2

exec "$@"
