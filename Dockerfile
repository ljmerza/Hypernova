# Nebrio in a container: the server, with Claude Code, on Ubuntu 24.04.
#
# Build it from the top of a checkout of the repository, then run it:
#
#   docker build -t nebrio .
#   docker run -d --name nebrio --hostname my-nebrio --restart unless-stopped --log-opt max-size=10m -v nebrio-home:/home/nebrio nebrio
#   docker exec -it nebrio claude            (sign in to Claude once)
#   docker exec -it nebrio nebrio pair    (the pairing code)
#
# Add --build-arg CLAUDE=no to the build to leave Claude Code out.
#
# Nothing is published by default. A phone comes in on port 47323 on the
# local network (after `docker exec -it nebrio nebrio lan on`), and on a
# Linux host it can only reach the container if it runs with --network host.
#
# The program lives in /opt/nebrio, inside the image; the volume holds only
# state, at /home/nebrio (settings, paired phones, sign-ins). So updating is:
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

RUN useradd --create-home --home-dir /home/nebrio --shell /bin/bash nebrio \
 && mkdir -p /opt/nebrio/bin \
 && chown -R nebrio:nebrio /opt/nebrio

# Written out in full: an image imported from a base tarball may have no PATH.
ENV NEBRIO_APP=/opt/nebrio/app \
    NEBRIO_NODE_ROOT=/opt/nebrio/node \
    NEBRIO_NODE_PATH=/opt/nebrio/node-path \
    NEBRIO_LAUNCHER=/opt/nebrio/bin/nebrio \
    NEBRIO_CONTAINER=1 \
    PATH=/opt/nebrio/bin:/home/nebrio/.local/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin

USER nebrio
WORKDIR /home/nebrio

COPY --chown=nebrio:nebrio daemon/package.json daemon/package-lock.json /tmp/nebrio/daemon/
COPY --chown=nebrio:nebrio daemon/src /tmp/nebrio/daemon/src
COPY --chown=nebrio:nebrio android/app/src/main/res/font/jetbrains_mono.ttf /tmp/nebrio/Fonts/JetBrainsMono.ttf
COPY --chown=nebrio:nebrio scripts/install-linux.sh /tmp/nebrio/scripts/install-linux.sh
COPY --chown=nebrio:nebrio scripts/docker-entrypoint.sh /opt/nebrio/entrypoint.sh

# yes: include Claude Code; no: leave it out.
ARG CLAUDE=yes

# Install from the copied sources, then drop them, and drop the identity and
# secrets the install made: each container's volume makes its own at first
# start, and the entry point puts the hooks in then.
RUN set -eu; \
    no_claude=''; \
    if [ "$CLAUDE" = no ]; then no_claude=--no-claude; fi; \
    bash /tmp/nebrio/scripts/install-linux.sh --from /tmp/nebrio --yes --no-integration $no_claude; \
    rm -rf /tmp/nebrio; \
    rm -f /home/nebrio/.local/share/nebrio/daemon.json \
          /home/nebrio/.local/share/nebrio/admin-token \
          /home/nebrio/.local/share/nebrio/hook-secret; \
    chmod 755 /opt/nebrio/entrypoint.sh

# tini reaps orphaned processes, which the terminal holders become.
ENTRYPOINT ["/usr/bin/tini", "--", "/opt/nebrio/entrypoint.sh"]
CMD ["nebrio", "run"]

HEALTHCHECK --interval=30s --timeout=5s --start-period=20s CMD curl -fsS --max-time 4 http://127.0.0.1:47321/v1/health >/dev/null || exit 1
