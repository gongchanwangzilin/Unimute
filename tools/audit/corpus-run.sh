#!/usr/bin/env bash
# 45 件语料一次跑完，出一张「每件一行」的判决表。
#
#   bash tools/audit/corpus-run.sh                    # 整组一次装载（真实通过率口径）
#   bash tools/audit/corpus-run.sh --each             # 逐件单独装载（只用于定位，不用于通过率）
#   bash tools/audit/corpus-run.sh --only apple       # 只跑名字里含 apple 的件（两种模式都支持）
#   bash tools/audit/corpus-run.sh --dry-run          # 只打印将要执行的命令，不起 JVM
#   bash tools/audit/corpus-run.sh --force            # 跳过「机器必须是空的」前置检查
#   bash tools/audit/corpus-run.sh --repo <dir>       # 指定另一棵树（默认就是本脚本所在的仓库）
#
# 判据（不是格式）：
#   1. 没有判决行 = 没跑起来，记 NOT_STARTED，绝不许记成「被拒绝」；
#   2. 每件的码按性质分栏：能力缺口(我方债) / 模组缺陷 / 加载器缺陷 / 冲突 / 可疑误报；
#   3. 结果落 <out>/corpus-<sha>-<mode>.tsv，同一 sha 可复跑对比；跨树比较时两棵树的 sha 都要写；
#   4. 同一时段只许一个装载在跑（本脚本跑前自检 java 进程数与沙箱目录）。
#
# 只读：本脚本不构建、不写仓库、不改任何 jar。它只需要一份**已编译好的** build/classes，
# 编译是主导者那边的批次做的——本脚本发现自己没编译产物时只报错，不自己编。
#
# 机器相关的输入一律**没有默认值**（映射表/version-json/库清单/语料台账都在各人自己的
# ~/.capy/work 下，猜一个默认路径等于拿别人的旧数据当基准）。用环境变量或在命令行给：
#   CORPUS_MAPPINGS  CORPUS_VERSION_JSON  CORPUS_LIBS  CORPUS_LEDGER  CORPUS_JAVA
#   CORPUS_HOST_JAR  CORPUS_OUT
set -uo pipefail

here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="${CORPUS_REPO:-$(cd "$here/../.." && pwd)}"
BASE=""
CP_FILE=""
JAVA="${CORPUS_JAVA:-D:/Minecraft/meta/java_versions/mojang-java-runtime-epsilon-windows-x64-b374544c680d/bin/java}"
MAPPINGS="${CORPUS_MAPPINGS:-}"
VERSION_JSON="${CORPUS_VERSION_JSON:-}"
HOST_JAR="${CORPUS_HOST_JAR:-D:/Minecraft/meta/versions/1.20.1-47.4.28/1.20.1-47.4.28.jar}"
LIBS="${CORPUS_LIBS:-}"
LEDGER="${CORPUS_LEDGER:-}"
OUTROOT="${CORPUS_OUT:-$HOME/.capy/work/corpus-runs}"
SANDBOX="$HOME/.capy/work/mc-sandbox"

# classpath 缓存与 <repo> 同级：<repo>/../cp.txt，也可用 CORPUS_CP 直接给文件。
setbase() { BASE="$(dirname "$1")"; CP_FILE="${CORPUS_CP:-$BASE/cp.txt}"; }
setbase "$REPO"

MODE=set
ONLY=""
DRY=0
FORCE=0
while [ $# -gt 0 ]; do
  case "$1" in
    --each) MODE=each ;;
    --set) MODE=set ;;
    --only) ONLY="${2:?--only 需要参数}"; shift ;;
    --dry-run) DRY=1 ;;
    --force) FORCE=1 ;;
    --repo) REPO="${2:?--repo 需要参数}"; setbase "$REPO"; shift ;;
    *) echo "未知参数: $1" >&2; exit 2 ;;
  esac
  shift
done

die() { echo "错误: $*" >&2; exit 2; }
W() { cygpath -m "$1" 2>/dev/null || printf '%s' "$1"; }

[ -d "$REPO/build/classes/java/main" ] || die "没有编译产物: $REPO/build/classes/java/main（编译是主导者的批次，本脚本不构建）"
[ -n "$MAPPINGS" ] || die "缺少映射表：设 CORPUS_MAPPINGS=<intermediary-1.20.1.tiny>"
[ -n "$VERSION_JSON" ] || die "缺少 version-json：设 CORPUS_VERSION_JSON=<1.20.1.json>"
[ -n "$LIBS" ] || die "缺少库清单：设 CORPUS_LIBS=<libraries.txt>（每行一个库 jar 路径）"
[ -n "$LEDGER" ] || die "缺少语料台账：设 CORPUS_LEDGER=<ledger.tsv>（列见下方 artifacts.tsv）"
[ -f "$CP_FILE" ] || die "缺少 classpath 缓存: $CP_FILE（可用 CORPUS_CP 指定）"
[ -f "$MAPPINGS" ] || die "缺少映射表: $MAPPINGS"
[ -f "$VERSION_JSON" ] || die "缺少 version-json: $VERSION_JSON"
[ -f "$HOST_JAR" ] || die "缺少宿主 jar: $HOST_JAR"
[ -f "$LEDGER" ] || die "缺少语料台账: $LEDGER"
[ -x "$JAVA" ] || die "找不到 java: $JAVA"

SHA="$(git -C "$(W "$REPO")" rev-parse --short=9 HEAD 2>/dev/null || echo unknown-dirty)"
OUT="$OUTROOT/$SHA-$MODE"
RAW="$OUT/raw"
mkdir -p "$RAW"

# ---- 前置检查：同一时段只许一个装载 ----------------------------------------
if [ "$FORCE" -eq 0 ] && [ "$DRY" -eq 0 ]; then
  running=$(tasklist 2>/dev/null | grep -ci 'java\.exe' || true)
  [ "${running:-0}" -eq 0 ] || die "机器上有 ${running} 个 java.exe 在跑，先确认没有别人的构建/沙箱（确实要跑加 --force）"
  if [ -d "$SANDBOX" ] && pgrep -f 'mc-sandbox' >/dev/null 2>&1; then
    die "沙箱里已有装载在跑（$SANDBOX），等它结束"
  fi
fi

CP="$(cat "$CP_FILE")"
LIBARGS=()
while IFS= read -r line; do
  [ -n "$line" ] && LIBARGS+=("--libraries" "$(cygpath -m "$line" 2>/dev/null || printf '%s' "$line")")
done < "$LIBS"

# ---- 语料清单：台账 + 本地是否存在 -----------------------------------------
python - "$(W "$LEDGER")" "$(W "$OUT/artifacts.tsv")" "$ONLY" <<'PY'
import csv, os, sys
ledger, out, only = sys.argv[1], sys.argv[2], sys.argv[3]
rows = list(csv.DictReader(open(ledger, encoding='utf-8'), delimiter='\t'))
with open(out, 'w', encoding='utf-8') as f:
    for r in rows:
        p = (r.get('local_path') or '').strip().replace('\\', '/')
        name = r.get('filename', '')
        if only and only.lower() not in name.lower():
            continue
        ok = bool(p) and os.path.isfile(p)
        f.write('\t'.join([r.get('group', ''), name, p, '1' if ok else '0',
                           r.get('modrinth_loaders', ''), r.get('descriptors', '')]) + '\n')
PY
[ -s "$OUT/artifacts.tsv" ] || die "语料清单为空（--only 没命中？）"

TOTAL=$(wc -l < "$OUT/artifacts.tsv")
MISSING=$(awk -F'\t' '$4==0' "$OUT/artifacts.tsv" | wc -l)

# ---- 执行 -------------------------------------------------------------------
runset() { # runset <outfile> <jar...>
  local out="$1"; shift
  "$JAVA" -Xmx3g -Dfile.encoding=UTF-8 -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 \
    -Dunimute.repoRoot="$(cygpath -m "$REPO")" -cp "$CP" dev.unimute.host.LoaderMain --run \
    --mappings "$(cygpath -m "$MAPPINGS")" \
    --version-json "$VERSION_JSON" \
    "${LIBARGS[@]}" \
    "$(cygpath -m "$HOST_JAR")" "$@" > "$out" 2>&1
  echo "EXIT=$?" >> "$out"
}

if [ "$MODE" = each ]; then
  while IFS=$'\t' read -r group name path present loaders descriptors; do
    [ "$present" = "1" ] || continue
    tag="$(printf '%s' "$name" | tr -c 'A-Za-z0-9._-' '_')"
    out="$RAW/$tag.txt"
    if [ "$DRY" -eq 1 ]; then
      echo "[dry] $JAVA … --run … $HOST_JAR $(cygpath -m "$path")  > $out"
      continue
    fi
    runset "$out" "$(cygpath -m "$path")"
    echo "  $name -> $(grep -m1 -E '^(PASS|REFUSED)' "$out" || echo '(无判决行)') $(grep -o 'EXIT=[0-9]*' "$out" | tail -1)"
  done < "$OUT/artifacts.tsv"
else
  JARS=()
  while IFS=$'\t' read -r group name path present loaders descriptors; do
    [ "$present" = "1" ] && JARS+=("$(cygpath -m "$path")")
  done < "$OUT/artifacts.tsv"
  [ "${#JARS[@]}" -gt 0 ] || die "没有本地存在的制品可跑"
  if [ "$DRY" -eq 1 ]; then
    echo "[dry] 整组一次装载 ${#JARS[@]} 件 -> $RAW/set.txt"
  else
    runset "$RAW/set.txt" "${JARS[@]}"
    echo "  整组 ${#JARS[@]} 件 -> $(grep -m1 -E '^(PASS|REFUSED)' "$RAW/set.txt" || echo '(无判决行)') $(grep -o 'EXIT=[0-9]*' "$RAW/set.txt" | tail -1)"
  fi
fi

[ "$DRY" -eq 1 ] && { echo; echo "[dry] 语料 $TOTAL 件，本地缺失 $MISSING 件；未执行"; exit 0; }

# ---- 汇总 -------------------------------------------------------------------
python "$(W "$here")/corpus_analyze.py" "$(W "$OUT")" "$(W "$RAW")" "$SHA" "$MODE" "$TOTAL" "$MISSING"
echo "原始日志: $RAW"
