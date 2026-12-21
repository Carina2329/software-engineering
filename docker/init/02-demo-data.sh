#!/bin/bash
set -Eeuo pipefail

if [[ "${INIT_DEMO_DATA:-true}" != "true" ]]; then
    echo "[init] demo data disabled by INIT_DEMO_DATA=${INIT_DEMO_DATA:-}"
    return 0 2>/dev/null || exit 0
fi

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
MANIFEST="${SCRIPT_DIR}/demo-data-files.txt"
SQL_ROOT="${CONTEST_SQL_ROOT:-/opt/contest-sql}"
DATABASE="${MYSQL_DATABASE:-contest_db}"

if [[ ! -r "${MANIFEST}" ]]; then
    echo "[init] demo manifest is not readable: ${MANIFEST}" >&2
    exit 1
fi

mapfile -t files < <(sed -e 's/#.*$//' -e 's/[[:space:]]//g' "${MANIFEST}" | sed '/^$/d')
if [[ ${#files[@]} -eq 0 ]]; then
    echo "[init] demo manifest is empty" >&2
    exit 1
fi

for file in "${files[@]}"; do
    if [[ ! "${file}" =~ ^[A-Za-z0-9._-]+\.sql$ ]]; then
        echo "[init] invalid demo SQL file name in manifest: ${file}" >&2
        exit 1
    fi
    if [[ ! -r "${SQL_ROOT}/${file}" ]]; then
        echo "[init] required demo seed is missing: ${file}" >&2
        exit 1
    fi

    echo "[init] applying demo seed: ${file}"
    MYSQL_PWD="${MYSQL_ROOT_PASSWORD}" mysql \
        --protocol=socket \
        --default-character-set=utf8mb4 \
        -uroot \
        "${DATABASE}" < "${SQL_ROOT}/${file}"
done

echo "[init] demo data completed"
