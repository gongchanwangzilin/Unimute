#!/usr/bin/env bash
# 判定面的**封闭词表**：类别只用 PLAN_OK / PLAN_PARTIAL / REFUSED_* / NOT_RUN / NOT_MEASURED。
#
# 为什么要有它：`PASS` 一度同时指「计划算得出来」和「装上了且零缺口」两件事，
# 同一批生态在计划面报 PASS 30、在装载面报 PASS 1，读者以为都是「通过了」（2026-12-12）。
# 词表之外的值一律红，并把那一行点名——被当成已知类别计数过去的表外值，等于这个位置没有检查。
#
# `judge_corpus_vocabulary_check`：返回 0 表示全部在表内；否则把违规行打到 stderr 并返回 1。
# `judge_corpus_vocabulary_self_test`：反例自测（喂 PASS / FROBNICATED / 空类别），
#   不通过就返回 1。judge-corpus.sh 每次运行都会先跑它——闸门本身也要被验过。

JUDGE_VOCABULARY_ALLOWED_RE='^(PLAN_OK|PLAN_PARTIAL|REFUSED_OURS|REFUSED_MOD_CONFLICT|REFUSED_MOD_DEPENDENCY|REFUSED_MOD_DEFECT|NOT_RUN|NOT_MEASURED)$'

# $@ = summary tsv 文件（可多个）。表头以 # 开头的行不算数据行。
judge_corpus_vocabulary_check() {
  local file bad rc=0
  for file in "$@"; do
    [ -f "$file" ] || continue
    bad=$(awk -F'\t' -v re="$JUDGE_VOCABULARY_ALLOWED_RE" '
      /^#/ { next }
      NR == 1 { next }
      $2 !~ re { printf "%s=%s ", $1, $2 }' "$file")
    if [ -n "$bad" ]; then
      echo "JUDGE_VOCABULARY_VIOLATION file=$(basename "$file") rows=$bad" >&2
      rc=1
    fi
  done
  return "$rc"
}

# 反例自测：三条坏输入必须被拒（且点名那一行），一条好输入必须被放行。
judge_corpus_vocabulary_self_test() {
  local dir rc=0 out
  dir=$(mktemp -d) || { echo "VOCAB_SELFTEST failed reason=mktemp" >&2; return 1; }
  printf 'artifact\tclass\n' > "$dir/good.tsv"
  printf 'a.jar\tPLAN_OK\nb.jar\tNOT_MEASURED\nc.jar\tREFUSED_MOD_CONFLICT\n' >> "$dir/good.tsv"
  printf 'artifact\tclass\n' > "$dir/legacy.tsv"
  printf 'a.jar\tPASS\n' >> "$dir/legacy.tsv"
  printf 'artifact\tclass\n' > "$dir/unknown.tsv"
  printf 'a.jar\tFROBNICATED\n' >> "$dir/unknown.tsv"
  printf 'artifact\tclass\n' > "$dir/empty.tsv"
  printf 'a.jar\t\n' >> "$dir/empty.tsv"

  if ! judge_corpus_vocabulary_check "$dir/good.tsv"; then
    echo "VOCAB_SELFTEST failed case=good-should-pass" >&2
    rc=1
  fi
  for case in "legacy:a.jar=PASS" "unknown:a.jar=FROBNICATED" "empty:a.jar=" ; do
    file=${case%%:*}
    want=${case#*:}
    out=$(judge_corpus_vocabulary_check "$dir/$file.tsv" 2>&1)
    if [ "$?" -eq 0 ]; then
      echo "VOCAB_SELFTEST failed case=$file-should-fail detail=接受了表外类别" >&2
      rc=1
      continue
    fi
    if ! printf '%s' "$out" | grep -q 'JUDGE_VOCABULARY_VIOLATION'; then
      echo "VOCAB_SELFTEST failed case=$file-should-fail detail=没有点名违规行 out=$out" >&2
      rc=1
      continue
    fi
    if ! printf '%s' "$out" | grep -qF "$want"; then
      echo "VOCAB_SELFTEST failed case=$file-should-fail detail=点名内容不符 want=$want out=$out" >&2
      rc=1
    fi
  done
  rm -rf "$dir"
  [ "$rc" -eq 0 ] && echo "VOCAB_SELFTEST ok cases=good,legacy,unknown,empty"
  return "$rc"
}
