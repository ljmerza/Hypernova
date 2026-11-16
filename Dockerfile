# Modified by Leonardo Merza, 2026. See NOTICE.
# Hypernova in a container: the server, with Claude Code, on Ubuntu 24.04.
#
# Build it from the top of a checkout of the repository, then run it:
#
#   docker build -t hypernova .
#   docker run -d --name hypernova --hostname my-hypernova --restart unless-stopped --log-opt max-size=10m -v hypernova-home:/home/hypernova hypernova
#   docker exec -it hypernova claude            (sign in to Claude once)
#   docker exec -it hypernova hypernova pair    (the pairing code)
#
# Add --build-arg CLAUDE=no to the build to leave Claude Code out.
#
# Nothing is published by default. A phone comes in on port 47323 on the
# local network (after `docker exec -it hypernova hypernova lan on`), and on a
# Linux host it can only reach the container if it runs with --network host.
#
# The program lives in /opt/hypernova, inside the image; the volume holds only
# state, at /home/hypernova (settings, paired phones, sign-ins). So updating is:
# build again, remove the container, run it again with the same volume. Phones
# and settings stay, and the new image's program runs, not a copy left behind
# on the volume.

FROM ubuntu:24.04

# Build time only; not part of the running container's environment.
ARG DEBIAN_FRONTEND=noninteractive

# Everything the install script needs, as root, so it never needs sudo.
RUN apt-get update \
 && apt-get install -y --no-install-recommends \
      ca-certificates curl tar gzip xz-utils openssl git build-essential python3 \
      procps lsof less nano tini \
 && rm -rf /var/lib/apt/lists/*

RUN useradd --create-home --home-dir /home/hypernova --shell /bin/bash hypernova \
 && mkdir -p /opt/hypernova/bin \
 && chown -R hypernova:hypernova /opt/hypernova

# Written out in full: an image imported from a base tarball may have no PATH.
ENV HYPERNOVA_APP=/opt/hypernova/app \
    HYPERNOVA_NODE_ROOT=/opt/hypernova/node \
    HYPERNOVA_NODE_PATH=/opt/hypernova/node-path \
    HYPERNOVA_LAUNCHER=/opt/hypernova/bin/hypernova \
    HYPERNOVA_CONTAINER=1 \
    PATH=/opt/hypernova/bin:/home/hypernova/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin

USER hypernova
WORKDIR /home/hypernova

COPY --chown=hypernova:hypernova daemon/package.json daemon/package-lock.json /tmp/hypernova/daemon/
COPY --chown=hypernova:hypernova daemon/src /tmp/hypernova/daemon/src
COPY --chown=hypernova:hypernova android/app/src/main/res/font/jetbrains_mono.ttf /tmp/hypernova/Fonts/JetBrainsMono.ttf
COPY --chown=hypernova:hypernova scripts/install-linux.sh /tmp/hypernova/scripts/install-linux.sh
COPY --chown=hypernova:hypernova scripts/docker-entrypoint.sh /opt/hypernova/entrypoint.sh

# yes: include Claude Code; no: leave it out.
ARG CLAUDE=yes

# Install from the copied sources, then drop them, and drop the identity and
# secrets the install made: each container's volume makes its own at first
# start, and the entry point puts the hooks in then.
RUN set -eu; \
    no_claude=''; \
    if [ "$CLAUDE" = no ]; then no_claude=--no-claude; fi; \
    bash /tmp/hypernova/scripts/install-linux.sh --from /tmp/hypernova --yes --no-integration $no_claude; \
    rm -rf /tmp/hypernova; \
    rm -f /home/hypernova/.local/share/hypernova/daemon.json \
          /home/hypernova/.local/share/hypernova/admin-token \
          /home/hypernova/.local/share/hypernova/hook-secret; \
    chmod 755 /opt/hypernova/entrypoint.sh

# tini reaps orphaned processes, which the terminal holders become.
ENTRYPOINT ["/usr/bin/tini", "--", "/opt/hypernova/entrypoint.sh"]
CMD ["hypernova", "run"]

HEALTHCHECK --interval=30s --timeout=5s --start-period=20s CMD curl -fsS --max-time 4 http://127.0.0.1:47321/v1/health >/dev/null || exit 1
