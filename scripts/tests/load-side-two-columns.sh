#!/usr/bin/env bash
# 「两面并列」那一段的自测：假计划面 + 假装载面，断言两栏都不是 ABSENT。
#
# 为什么需要它：并排块最容易出的错不是排版，而是**其中一栏永远是 ABSENT**——awk 的 `-v` 变量名与
# `getline < …` 用的名字不一致时，装载面那一列会整列打 ABSENT，看上去「两面都印了」，实际只有一面。
# 本用例做两件事：①正例——两栏都出现；②反例——把 `-v` 的名字改坏，自测必须红且点名 ABSENT。
#
# 用法：bash scripts/tests/load-side-two-columns.sh
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../.." && pwd)
SCRIPT="$REPO/scripts/load-side-acceptance.sh"

[ -f "$SCRIPT" ] || { echo "FAIL  找不到 $SCRIPT"; exit 1; }

out=$(bash "$SCRIPT" --self-test 2>&1)
rc=$?
if [ "$rc" -ne 0 ]; then
  echo "FAIL  自测失败（exit=$rc）"
  printf '%s\n' "$out"
  exit 1
fi
if ! printf '%s' "$out" | grep -q 'LOAD_SIDE_SELFTEST ok'; then
  echo "FAIL  自测没有打出 ok 行：$out"
  exit 1
fi
echo "PASS  正例：两栏同时出现（PLAN_OK / PASS），无 ABSENT"

# 反向保护：在**副本**上把 -v 那一侧的名字改坏，自测必须红。工作树不动。
WORK="$REPO/build/load-side-two-columns.$$"
rm -rf "$WORK"; mkdir -p "$WORK" || { echo "FAIL  建临时目录失败"; exit 1; }
cp "$SCRIPT" "$WORK/broken.sh"
sed -i 's/-v lsf=/-v load=/g' "$WORK/broken.sh"
if ! cmp -s "$SCRIPT" "$WORK/broken.sh"; then
  broken_out=$(bash "$WORK/broken.sh" --self-test 2>&1)
  broken_rc=$?
  rm -rf "$WORK"
  if [ "$broken_rc" -eq 0 ]; then
    echo "FAIL  把 -v 名字改坏之后自测仍然通过 —— 这条自测没有咬住 ABSENT"
    exit 1
  fi
  if ! printf '%s' "$broken_out" | grep -q 'LOAD_SIDE_SELFTEST failed'; then
    echo "FAIL  改坏之后虽然红了，但不是自测点名的那条失败"
    printf '%s\n' "$broken_out"
    exit 1
  fi
  echo "PASS  反例：改坏 -v 名字后自测红并点名 ABSENT"
else
  rm -rf "$WORK"
  echo "FAIL  sed 没能改到副本（-v lsf= 这一行不存在？），反例没有造出来"
  exit 1
fi

echo "LOAD_SIDE_TWO_COLUMNS ok cases=2"
