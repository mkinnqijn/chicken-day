#!/usr/bin/env bash
set -euo pipefail

url="${CHICKEN_SUPABASE_URL:-}"
key="${CHICKEN_SUPABASE_PUBLISHABLE_KEY:-}"
if [[ -z "$url" && -z "$key" ]]; then
  exit 0
fi

if [[ ! "$url" =~ ^https://[A-Za-z0-9.-]+(:[0-9]+)?(/[-A-Za-z0-9._~/]*)?$ ||
      ! "$key" =~ ^sb_publishable_[A-Za-z0-9_-]+$ ]]; then
  echo "Set both the HTTPS Supabase endpoint and the client publishable key, or leave both unset." >&2
  exit 1
fi
