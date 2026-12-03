#!/usr/bin/env bash
set -euo pipefail

: "${CANAL_DB_PASSWORD:?CANAL_DB_PASSWORD is required}"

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

mkdir -p "${INSTANCE_DIR}"

perl -pe '
    s|__CANAL_MYSQL_ADDRESS__|$ENV{CANAL_MYSQL_HOST} . ":" . $ENV{CANAL_MYSQL_PORT}|ge;
    s|__CANAL_DB_USERNAME__|$ENV{CANAL_DB_USERNAME}|ge;
    s|__CANAL_DB_PASSWORD__|$ENV{CANAL_DB_PASSWORD}|ge;
    s|__CANAL_SLAVE_ID__|$ENV{CANAL_SLAVE_ID}|ge;
' "${TEMPLATE}" > "${TARGET}"

chown -R admin:admin "${INSTANCE_DIR}"

exec /alidata/bin/main.sh /home/admin/app.sh
