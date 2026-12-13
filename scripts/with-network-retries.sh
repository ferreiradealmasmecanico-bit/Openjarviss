#!/usr/bin/env bash
set -uo pipefail

if (($# == 0)); then
  echo "Usage: $0 command [arguments...]" >&2
  exit 2
fi

max_attempts=3
for attempt in $(seq 1 "$max_attempts"); do
  log_file=$(mktemp)
  status=0
  "$@" >"$log_file" 2>&1 || status=$?
  cat "$log_file"

  if ((status == 0)); then
    rm -f "$log_file"
    exit 0
  fi

  if ! grep -Eiq 'UnknownHostException|Temporary failure in name resolution|Connection reset|Read timed out|timed out|HTTP (429|5[0-9][0-9])|HTTP response code: (429|5[0-9][0-9])|status code (429|5[0-9][0-9])|TLS handshake|Could not (GET|HEAD)' "$log_file"; then
    rm -f "$log_file"
    exit "$status"
  fi

  rm -f "$log_file"
  if ((attempt == max_attempts)); then
    echo "Network-related command failed after $max_attempts attempts." >&2
    exit "$status"
  fi
  delay=$((attempt * 10))
  echo "Transient network failure on attempt $attempt/$max_attempts; retrying in ${delay}s." >&2
  sleep "$delay"
done
