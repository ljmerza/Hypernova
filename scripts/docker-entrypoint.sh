#!/bin/sh
# Modified by Leonardo Merza, 2026. See NOTICE.
# First program of the container. Puts the product's hooks and shell function
# in place with this container's own secrets, then becomes the container's
# command (by default `hypernova run`). A failure to integrate is reported
# but never stops the container.
set -u

if ! hypernova integrate >/dev/null 2>&1; then
	echo "hypernova: couldn't set up the hooks and the claude shell function; run 'hypernova doctor' to see why." >&2
fi

exec "$@"
