#!/bin/sh
set -eu

state_file="${SEARCH_CANAL_CHECKPOINT_FILE:-/state/search-sync-state.json}"

read_phase() {
    sed -n 's/.*"phase"[[:space:]]*:[[:space:]]*"\([A-Z_][A-Z_]*\)".*/\1/p' "$state_file" | head -n 1
}

if [ ! -e "$state_file" ]; then
    mode="bootstrap-then-incremental"
    echo "[search-sync] checkpoint not found; mode=${mode}"
else
    if [ ! -f "$state_file" ] || [ ! -r "$state_file" ]; then
        echo "[search-sync] checkpoint is not a readable file: ${state_file}" >&2
        exit 1
    fi

    phase="$(read_phase)"
    case "$phase" in
        READY|INCREMENTAL)
            mode="incremental"
            ;;
        FULL_LOADING)
            mode="bootstrap-then-incremental"
            ;;
        "")
            echo "[search-sync] checkpoint has no valid phase: ${state_file}" >&2
            exit 1
            ;;
        *)
            echo "[search-sync] unsupported checkpoint phase: ${phase}" >&2
            exit 1
            ;;
    esac

    echo "[search-sync] checkpoint phase=${phase}; mode=${mode}"
fi

# JAVA_OPTS is intentionally word-split so operators can provide normal JVM flags.
# shellcheck disable=SC2086
exec java ${JAVA_OPTS:-} -Duser.timezone="${TZ:-Asia/Shanghai}" -jar /app/search-sync.jar --mode="$mode"
