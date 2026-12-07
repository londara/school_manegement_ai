#!/usr/bin/env bash
# req: RA-1-01 (Sprint 1 retro), ADR-003 — Flyway migration rules, checked in CI:
#   1. file names are V<number>__<name>.sql and no version number is used twice (schema + seed folders)
#   2. every migration ADDED since the base ref is numbered above the highest version on the base ref
#      (Flyway refuses a lower number on a database that already has the higher one — Sprint 1: V6 vs V60)
#   3. every H2 test copy has a PostgreSQL original with the same file name
# Usage: check-migrations.sh [base-ref]   (base-ref missing or unknown → rule 2 is skipped)
set -euo pipefail

BASE_REF="${1:-}"
ROOT="$(git rev-parse --show-toplevel 2>/dev/null || pwd)"
cd "$ROOT"
PG_DIR="src/backend/src/main/resources/db/migration"
SEED_DIR="src/backend/src/main/resources/db/seed"
H2_DIR="src/backend/src/test/resources/db/h2"
fail=0

version_of() { basename "$1" | sed -E 's/^V([0-9]+)__.*/\1/'; }

# 1. names and unique versions
for f in "$PG_DIR"/* "$SEED_DIR"/*; do
  [ -e "$f" ] || continue
  if ! basename "$f" | grep -Eq '^V[0-9]+__[A-Za-z0-9_]+\.sql$'; then
    echo "::error file=$f::Migration name must be V<number>__<name>.sql"
    fail=1
  fi
done
dups=$(for f in "$PG_DIR"/*.sql "$SEED_DIR"/*.sql; do if [ -e "$f" ]; then version_of "$f"; fi; done | sort -n | uniq -d)
if [ -n "$dups" ]; then
  echo "::error::Migration version used more than once: $(echo "$dups" | tr '\n' ' ')"
  fail=1
fi

# 2. new migrations must be above the highest version on the base ref
if [ -n "$BASE_REF" ] && git rev-parse --verify -q "$BASE_REF^{commit}" > /dev/null; then
  base_max=$(git ls-tree -r --name-only "$BASE_REF" -- "$PG_DIR" "$SEED_DIR" \
    | grep -E '/V[0-9]+__' | sed -E 's#.*/V([0-9]+)__.*#\1#' | sort -n | tail -1 || true)
  base_max="${base_max:-0}"
  added=$(git diff --name-only --diff-filter=A "$BASE_REF"...HEAD -- "$PG_DIR" "$SEED_DIR" | grep -E '/V[0-9]+__' || true)
  for f in $added; do
    v=$(version_of "$f")
    if [ "$v" -le "$base_max" ]; then
      echo "::error file=$f::New migration V$v must be numbered above V$base_max (highest on $BASE_REF)"
      fail=1
    fi
  done
  echo "Highest migration on $BASE_REF: V$base_max; new: $(echo "$added" | xargs -r -n1 basename | tr '\n' ' ')"
else
  echo "No base ref to compare with — skipping the 'above the highest version' rule."
fi

# 3. H2 copies need a PostgreSQL original
for f in "$H2_DIR"/*.sql; do
  [ -e "$f" ] || continue   # empty folder
  if [ ! -f "$PG_DIR/$(basename "$f")" ]; then
    echo "::error file=$f::H2 copy has no PostgreSQL migration with the same name"
    fail=1
  fi
done

if [ "$fail" -eq 0 ]; then
  echo "Migration checks passed."
fi
exit "$fail"
