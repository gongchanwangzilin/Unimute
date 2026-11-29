#!/usr/bin/env bash
# 一条命令跑完隐藏错误审计：自证（反证 + 闸门自证）+ 扫描 + 与基线比对。
#
#   bash tools/audit/run.sh                      # 扫当前仓库，报告写到 build/audit/
#   bash tools/audit/run.sh <仓库根>             # 扫别的 worktree（层线程的树）
#   bash tools/audit/run.sh <仓库根> <输出目录>
#   SKIP_SELFCHECK=1 bash tools/audit/run.sh     # 跳过反证（不建议）
#   NO_BASELINE=1   bash tools/audit/run.sh      # 不比对基线
#
# 只读仓库：不写、不改、不生成任何仓库内文件（报告只写到输出目录）。
# 退出码：0 正常 / 1 反证失败 / 3 有文件没解析 / 4 命中指错行 / 6 相对基线新增 HIGH。
set -uo pipefail

# Git-Bash 的 /c/Users/... 交给 Windows 的 python.exe 会被当成相对路径，
# 所以凡是交给 python 的路径都先转成原生形式。
native() {
  if command -v cygpath >/dev/null 2>&1; then cygpath -w "$1"; else printf '%s' "$1"; fi
}

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
root="$(native "${1:-$here/../..}")"
out="$(native "${2:-$here/../../build/audit}")"
selfcheck="$(native "$here/selfcheck.py")"
scanner="$(native "$here/hidden_audit.py")"
baseline_file="$here/baseline/hidden-audit-baseline.json"
PY="${PYTHON:-python}"

export PYTHONIOENCODING=utf-8
export PYTHONDONTWRITEBYTECODE=1

if [ "${SKIP_SELFCHECK:-0}" != "1" ]; then
  echo "== 反证：已知隐藏错误必须抓到，正确写法必须不报 =="
  if ! "$PY" "$selfcheck"; then
    echo "反证失败：扫描器本身的判据有问题，先修扫描器，不要采信它的报告。" >&2
    exit 1
  fi
  echo
fi

echo "== 扫描：$root =="
args=(--root "$root" --out "$out" --shape 1,2,4,5,8)
if [ -f "$baseline_file" ] && [ "${NO_BASELINE:-0}" != "1" ]; then
  args+=(--baseline "$(native "$baseline_file")")
  echo "（与 tools/audit/baseline/hidden-audit-baseline.json 比对：新增 HIGH = 回归）"
fi
"$PY" "$scanner" "${args[@]}"
rc=$?
echo
echo "报告：$out\\hidden-audit.md（人类可读）、$out\\hidden-audit.json（机器可读）"
exit $rc
