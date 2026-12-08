#!/usr/bin/env bash
# Search indexing needs the complete pipeline to stop immediately on any failure.
# Without pipefail, a failed Perl template render could still let Canal start
# with a partial instance.properties file.
set -euo pipefail

# The MySQL synchronization password is supplied by Compose and must never be
# committed into the rendered instance.properties file in Git.
: "${CANAL_DB_PASSWORD:?CANAL_DB_PASSWORD is required}"

# Container-to-container hostnames and defaults.
CANAL_MYSQL_HOST="${CANAL_MYSQL_HOST:-mysql}"
CANAL_MYSQL_PORT="${CANAL_MYSQL_PORT:-3306}"
CANAL_DB_USERNAME="${CANAL_DB_USERNAME:-canal}"
CANAL_SLAVE_ID="${CANAL_SLAVE_ID:-1234}"

export CANAL_MYSQL_HOST
export CANAL_MYSQL_PORT
export CANAL_DB_USERNAME
export CANAL_SLAVE_ID

INSTANCE_DIR="/home/admin/canal-server/conf/example"
TEMPLATE="/opt/canal/instance.properties.template"
TARGET="${INSTANCE_DIR}/instance.properties"

# Render a runtime-only instance file from the checked-in template. The target
# lives in the canal-data volume, not in Git.
mkdir -p "${INSTANCE_DIR}"

perl -pe '
    s|__CANAL_MYSQL_ADDRESS__|$ENV{CANAL_MYSQL_HOST} . ":" . $ENV{CANAL_MYSQL_PORT}|ge;
    s|__CANAL_DB_USERNAME__|$ENV{CANAL_DB_USERNAME}|ge;
    s|__CANAL_DB_PASSWORD__|$ENV{CANAL_DB_PASSWORD}|ge;
    s|__CANAL_SLAVE_ID__|$ENV{CANAL_SLAVE_ID}|ge;
' "${TEMPLATE}" > "${TARGET}"

# Canal may run as a non-root internal user; ensure it can read the rendered file.
chown -R admin:admin "${INSTANCE_DIR}"

# Hand control to the official Canal startup script.
exec /alidata/bin/main.sh /home/admin/app.sh
