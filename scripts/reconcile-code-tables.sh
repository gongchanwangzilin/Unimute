#!/usr/bin/env bash
# 码表对账：docs/refusal-codes.json（登记）↔ failure/Refusals.java + failure/CapabilityGapCodes.java（常量）
# ↔ src/main/java 的产出点；EventCodes 另表，只查它有没有被混进拒绝码表。
#
# 用法（仓库根或任何目录都可以）：
#   bash scripts/reconcile-code-tables.sh            # 对账本仓库
#   bash scripts/reconcile-code-tables.sh --repo DIR # 对账指定仓库根
#
# 退出码：0 = 三处对上；1 = 有差异或形态违规（明细打在 stdout，一条一行：码 / 来源 / 问题 / 处置）；
#         2 = 用法或环境错（找不到 java）。
#
# 判据与三类差异的口径写在 CodeTableReconciliation 的类注释里；这里只负责启动，不另写一套判据。
set -u

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
root="$(cd "${here}/.." && pwd)"

if [ -n "${JAVA_HOME:-}" ] && [ -x "${JAVA_HOME}/bin/java" ]; then
    java_bin="${JAVA_HOME}/bin/java"
elif command -v java >/dev/null 2>&1; then
    java_bin="java"
else
    echo "找不到 java：装一个 JDK 21+，或用 JAVA_HOME 指过去" >&2
    exit 2
fi

# Windows 上的 git-bash 给出的是 /c/Users/...，原生 java 会把它当相对路径；有 cygpath 就换成原生形态。
native_path() {
    if command -v cygpath >/dev/null 2>&1; then
        cygpath -w "$1"
    else
        printf '%s' "$1"
    fi
}

source_file="${root}/src/main/java/dev/unimute/failure/CodeTableReconciliation.java"
if [ ! -f "${source_file}" ]; then
    echo "找不到对账器源码：${source_file}" >&2
    exit 2
fi

exec "${java_bin}" --source 21 "$(native_path "${source_file}")" --repo "$(native_path "${root}")" "$@"
