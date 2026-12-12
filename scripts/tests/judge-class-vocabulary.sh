#!/usr/bin/env bash
# scripts/lib/judge-vocabulary.sh 的反例用例：**表外类别必须红，而且必须点名那一行**。
#
# 为什么需要它：闸门本身没有反例就等于没验过——一条「只认 PLAN_*」的正则如果写错成
# 「只认表内某几个」，表外值会被当成已知类别计数过去，报表上看起来一切正常。
# 本用例喂四种合成输入（不起 JVM、不碰语料）：
#   good    表内四类（PLAN_OK / NOT_MEASURED / REFUSED_MOD_CONFLICT / NOT_RUN） → 放行
#   legacy  旧的装载面词 `PASS`                                                  → 拒，点名 a.jar=PASS
#   unknown 记错的类别 `FROBNICATED`                                             → 拒，点名 a.jar=FROBNICATED
#   empty   类别为空                                                             → 拒，点名 a.jar=
#
# 用法：bash scripts/tests/judge-class-vocabulary.sh
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../.." && pwd)
LIB="$REPO/scripts/lib/judge-vocabulary.sh"
FAILED=0

pass() { echo "PASS  $1"; }
fail() { echo "FAIL  $1"; FAILED=$((FAILED + 1)); }

[ -f "$LIB" ] || { echo "FAIL  lib 不存在：$LIB"; exit 1; }
# shellcheck source=../lib/judge-vocabulary.sh
. "$LIB"

TMP=$(mktemp -d) || { echo "FAIL  mktemp 失败"; exit 1; }
trap 'rm -rf "$TMP"' EXIT

printf 'artifact\tclass\n' > "$TMP/good.tsv"
printf 'a.jar\tPLAN_OK\nb.jar\tNOT_MEASURED\nc.jar\tREFUSED_MOD_CONFLICT\nd.jar\tNOT_RUN\n' >> "$TMP/good.tsv"
printf 'artifact\tclass\n' > "$TMP/legacy.tsv"
printf 'a.jar\tPASS\n' >> "$TMP/legacy.tsv"
printf 'artifact\tclass\n' > "$TMP/unknown.tsv"
printf 'a.jar\tFROBNICATED\n' >> "$TMP/unknown.tsv"
printf 'artifact\tclass\n' > "$TMP/empty.tsv"
printf 'a.jar\t\n' >> "$TMP/empty.tsv"

if judge_corpus_vocabulary_check "$TMP/good.tsv"; then
  pass "表内四类放行"
else
  fail "表内四类被误拒"
fi

for case in "legacy:a.jar=PASS" "unknown:a.jar=FROBNICATED" "empty:a.jar="; do
  file=${case%%:*}
  want=${case#*:}
  out=$(judge_corpus_vocabulary_check "$TMP/$file.tsv" 2>&1)
  rc=$?
  if [ "$rc" -eq 0 ]; then
    fail "$file：表外类别被当成已知类别放过去了"
    continue
  fi
  if ! printf '%s' "$out" | grep -q 'JUDGE_VOCABULARY_VIOLATION'; then
    fail "$file：报错了但没说清是词表违规（out=$out）"
    continue
  fi
  if ! printf '%s' "$out" | grep -qF "$want"; then
    fail "$file：没有点名违规行（want=$want out=$out）"
    continue
  fi
  pass "$file：表外类别被点名拒绝（$want）"
done

if [ "$FAILED" -eq 0 ]; then
  echo "JUDGE_CLASS_VOCABULARY ok cases=4"
  exit 0
fi
echo "JUDGE_CLASS_VOCABULARY failed=$FAILED"
exit 1
