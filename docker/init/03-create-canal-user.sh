#!/bin/bash
set -Eeuo pipefail

DATABASE="${MYSQL_DATABASE:-contest_db}"
CANAL_USER="${CANAL_DB_USERNAME:-canal}"
CANAL_PASSWORD="${CANAL_DB_PASSWORD:-}"
APP_USER="${MYSQL_USER:-}"

if [[ ! "${CANAL_USER}" =~ ^[A-Za-z0-9_]+$ ]]; then
    echo "[init] CANAL_DB_USERNAME contains unsupported characters" >&2
    exit 1
fi
if [[ -z "${CANAL_PASSWORD}" ]] || [[ ! "${CANAL_PASSWORD}" =~ ^[A-Za-z0-9._~!@%+=:,/-]+$ ]]; then
    echo "[init] CANAL_DB_PASSWORD is missing or contains unsupported characters" >&2
    exit 1
fi
if [[ ! "${DATABASE}" =~ ^[A-Za-z0-9_]+$ ]]; then
    echo "[init] MYSQL_DATABASE contains unsupported characters" >&2
    exit 1
fi

APP_REPLICATION_GRANT=""
if [[ -n "${APP_USER}" ]]; then
    if [[ ! "${APP_USER}" =~ ^[A-Za-z0-9_]+$ ]]; then
        echo "[init] MYSQL_USER contains unsupported characters" >&2
        exit 1
    fi
    APP_REPLICATION_GRANT="GRANT REPLICATION CLIENT ON *.* TO '${APP_USER}'@'%';"
fi

echo "[init] creating Canal replication account: ${CANAL_USER}"
MYSQL_PWD="${MYSQL_ROOT_PASSWORD}" mysql \
    --protocol=socket \
    --default-character-set=utf8mb4 \
    -uroot <<SQL
CREATE USER IF NOT EXISTS '${CANAL_USER}'@'%'
    IDENTIFIED WITH mysql_native_password BY '${CANAL_PASSWORD}';
GRANT SELECT ON \`${DATABASE}\`.* TO '${CANAL_USER}'@'%';
GRANT REPLICATION SLAVE, REPLICATION CLIENT ON *.* TO '${CANAL_USER}'@'%';
${APP_REPLICATION_GRANT}
FLUSH PRIVILEGES;
SQL

echo "[init] Canal account completed"
