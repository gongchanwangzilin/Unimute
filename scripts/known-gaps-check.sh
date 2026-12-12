#!/usr/bin/env bash
# known-gaps-check.sh -- mechanical check for the gap index in docs/known-gaps.md.
#
# NOT part of the required check set on purpose: it guards a document, not the
# product. Run it before touching docs/known-gaps.md, or by hand after a review.
#
# Rules (one violated row = red):
#   1. the index table has exactly 26 rows, ids G-01..G-26, no duplicates;
#   2. status is one of three: open | fixed(...) | 无入口 (no fuzzy values);
#   3. status 无入口  -> the entry cell says 无入口 and the row is listed in the
#      「## 无入口」 summary section;
#   4. status open/fixed -> the entry cell names at least one existing path
#      (src/**, scripts/**, .github/workflows/**; a CI job is written
#      `<workflow.yml>#<job>`) and the falsification cell is not empty;
#   5. every id has an explicit `<a id="g-NN"></a>` anchor in the document.
#
# Usage: bash scripts/known-gaps-check.sh [doc]
# Exit:  0 ok | 1 violations | 2 doc missing (did not run, which is not a pass)

set -uo pipefail

here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/.." && pwd)
doc=${1:-$root/docs/known-gaps.md}
expected=26

if [ ! -f "$doc" ]; then
  printf 'usage: %s [doc]\n  doc not found: %s\n' "$0" "$doc" >&2
  exit 2
fi

violations=0
fail() {
  printf 'FAIL %s\n' "$1"
  violations=$((violations + 1))
}

# Index table only: from the index heading up to the no-entry summary heading.
index_part=$(awk '/^## 缺口索引/{on=1} on && /^## 无入口/{exit} on' "$doc")
summary_part=$(awk '/^## 无入口/{on=1; next} on && /^## /{on=0} on' "$doc")

rows=$(printf '%s\n' "$index_part" | grep -c '^| G-[0-9][0-9] |')
rows=${rows:-0}
if [ "$rows" -ne "$expected" ]; then
  fail "index rows=$rows expected=$expected"
fi

for n in $(seq -w 1 "$expected"); do
  if ! grep -Fq "<a id=\"g-$n\"></a>" "$doc"; then
    fail "G-$n missing anchor <a id=\"g-$n\"></a>"
  fi
done

open_count=0
fixed_count=0
none_count=0
seen=" "

while IFS= read -r line; do
  id=$(printf '%s\n' "$line" | awk -F'|' '{gsub(/[ \t]/, "", $2); print $2}')
  falsify=$(printf '%s\n' "$line" | awk -F'|' '{print $5}')
  entry=$(printf '%s\n' "$line" | awk -F'|' '{print $6}')
  status=$(printf '%s\n' "$line" | awk -F'|' '{s = $7; gsub(/^[ \t]+|[ \t]+$/, "", s); print s}')

  case "$seen" in
    *" $id "*) fail "$id duplicate id" ;;
  esac
  seen="$seen$id "

  case "$status" in
    open) open_count=$((open_count + 1)) ;;
    fixed\(*\)) fixed_count=$((fixed_count + 1)) ;;
    无入口) none_count=$((none_count + 1)) ;;
    *)
      fail "$id status='$status' is not one of open | fixed(...) | 无入口"
      continue
      ;;
  esac

  if [ "$status" = "无入口" ]; then
    case "$entry" in
      *无入口*) ;;
      *) fail "$id status=无入口 but the entry cell is not 无入口" ;;
    esac
    if ! printf '%s\n' "$summary_part" | grep -q "| $id |"; then
      fail "$id status=无入口 but it is not listed in the 无入口 summary"
    fi
    continue
  fi

  if [ -z "$(printf '%s' "$falsify" | tr -d ' \t')" ]; then
    fail "$id falsification cell is empty"
  fi

  found=0
  tokens=$(printf '%s\n' "$entry" | grep -o '`[^`]*`' | tr -d '`')
  for tok in $tokens; do
    case "$tok" in
      src/* | scripts/* | .github/workflows/*)
        path=${tok%%#*}
        if [ ! -f "$root/$path" ]; then
          fail "$id entry path not found: $path"
          continue
        fi
        found=1
        if [ "$path" != "$tok" ]; then
          job=${tok#*#}
          if ! grep -qE "^  $job:" "$root/$path"; then
            fail "$id CI job '$job' not found in $path"
          fi
        fi
        ;;
    esac
  done

  if [ "$found" -ne 1 ]; then
    fail "$id entry cell names no existing file under src/, scripts/ or .github/workflows/"
  fi
done < <(printf '%s\n' "$index_part" | grep '^| G-[0-9][0-9] |')

printf 'rows=%s open=%s fixed=%s no-entry=%s\n' "$rows" "$open_count" "$fixed_count" "$none_count"

if [ "$violations" -ne 0 ]; then
  printf 'FAILED %s violation(s)\n' "$violations"
  exit 1
fi

printf 'OK %s rows: every open/fixed row points at an existing test, script or CI job; every no-entry row is summarised\n' "$rows"
exit 0
