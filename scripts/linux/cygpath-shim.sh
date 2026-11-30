#!/usr/bin/env bash
# Linux 上的 cygpath 垫片：本仓脚本里 `cygpath -w` / `cygpath -u` / `cygpath -w -p` 三种用法
# 在 Linux 上都是恒等变换（本来就没有盘符与 MSYS 路径之分），于是给一个原样回显的最小实现，
# 让 scripts/** 不必为了跨平台再写第二份路径处理——同一个判断不许有两份实现。
#
# 用法（放在 PATH 最前面）：
#     install -m 0755 scripts/linux/cygpath-shim.sh /usr/local/bin/cygpath
# 判据：`cygpath -w /tmp/a:/tmp/b` 必须原样打印 `/tmp/a:/tmp/b`。
set -uo pipefail

paths=()
for arg in "$@"; do
    case "$arg" in
        -*) ;;
        *) paths+=("$arg") ;;
    esac
done
if [ "${#paths[@]}" -eq 0 ]; then
    exit 0
fi
printf '%s\n' "${paths[${#paths[@]}-1]}"
