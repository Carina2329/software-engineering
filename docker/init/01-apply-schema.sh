#!/bin/bash
set -Eeuo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
MANIFEST="${SCRIPT_DIR}/fresh-install-files.txt"
SQL_ROOT="${CONTEST_SQL_ROOT:-/opt/contest-sql}"
DATABASE="${MYSQL_DATABASE:-contest_db}"

if [[ ! -r "${MANIFEST}" ]]; then
    echo "[init] manifest is not readable: ${MANIFEST}" >&2
    exit 1
fi

mapfile -t files < <(sed -e 's/#.*$//' -e 's/[[:space:]]//g' "${MANIFEST}" | sed '/^$/d')
if [[ ${#files[@]} -eq 0 ]]; then
    echo "[init] fresh-install manifest is empty" >&2
    exit 1
fi

for file in "${files[@]}"; do
    if [[ "${file}" == demo:* ]]; then
        if [[ "${INIT_DEMO_DATA:-true}" != "true" ]]; then
            echo "[init] skipping conditional demo SQL: ${file#demo:}"
            continue
        fi
        file="${file#demo:}"
    fi

    if [[ ! "${file}" =~ ^[A-Za-z0-9._-]+\.sql$ ]]; then
        echo "[init] invalid SQL file name in manifest: ${file}" >&2
        exit 1
    fi
    if [[ ! -r "${SQL_ROOT}/${file}" ]]; then
        echo "[init] required public SQL file is missing: ${file}" >&2
        exit 1
    fi

    echo "[init] applying schema/public SQL: ${file}"
    MYSQL_PWD="${MYSQL_ROOT_PASSWORD}" mysql \
        --protocol=socket \
        --default-character-set=utf8mb4 \
        -uroot \
        "${DATABASE}" < "${SQL_ROOT}/${file}"
done

echo "[init] schema and public reference data completed"
