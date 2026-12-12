#!/usr/bin/env bash
# 装载面验收：制品真的交给宿主装配（`HostLauncher.assemble`，与 `launch` 起游戏之前走的是同一段），
# 判定读它返回的那一份 `LoadReport`：**`gaps==0` 才叫 `PASS(load)`**。
#
# 与 `scripts/judge-corpus.sh` 的关系：那是一面镜子，不是同一件事。
#   judge-corpus  只判不装载（转换 + 预检 + 静态计划），类别是 PLAN_OK / PLAN_PARTIAL
#   本脚本        真装配（宿主类加载、注入绑定、注册扫描），类别是 PASS(load) / PARTIAL_LOAD / REFUSED / NOT_RUN
# 两面**并列输出、不许合成一个通过率**（`--plan-summary` 给了就并排两列）。
#
# 三态分明（最容易写成错数的地方）：
#   PASS(load)    装配成功且 `LoadReport.summary().gaps==0`
#   PARTIAL_LOAD  装配成功但 gaps>0：**这是债，不是通过**
#   REFUSED       加载器带码拒绝（`LOAD_REFUSED code=…`）：按码归因，不是「没跑起来」
#   DID_NOT_RUN   没跑起来（`LOAD_NOT_RUN`，含命令行/依赖缺）：**不是拒绝**；>0 时本批不出通过率
#
# 用法：
#   bash scripts/load-side-acceptance.sh --corpus <dir> --dist <dir> --host <client.jar> \
#        --mappings <tiny> --libraries <dir> [--version-json <json>] [--out <dir>] \
#        [--plan-summary <summary.tsv>] [--timeout 600] [--java <java>]
#
# `--libraries` 必须是**这一版**的库集（单版本），不是整个 meta 树：整个树里同名类有多个版本，
# 判出来是 `HOST_CLASS_CONFLICT`，那读起来像产品缺陷，实际是输入错。给了 `--version-json` 时会
# 从版本 json 解析出该版本声明的库清单并硬链接到 `<out>/libraries/` 再用——这是**输入暂存**，不是产品逻辑。
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/.." && pwd)
CORPUS=""; DIST=""; HOST=""; MAPPINGS=""; LIBRARIES=""; VERSION_JSON=""
OUT="build/load-side"; PLAN_SUMMARY=""; LIMIT=600; JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/}java"; SELF_TEST=0

while [ $# -gt 0 ]; do
  case "$1" in
    --corpus) CORPUS=$2; shift 2 ;;
    --dist) DIST=$2; shift 2 ;;
    --host) HOST=$2; shift 2 ;;
    --mappings) MAPPINGS=$2; shift 2 ;;
    --libraries) LIBRARIES=$2; shift 2 ;;
    --version-json) VERSION_JSON=$2; shift 2 ;;
    --out) OUT=$2; shift 2 ;;
    --plan-summary) PLAN_SUMMARY=$2; shift 2 ;;
    --timeout) LIMIT=$2; shift 2 ;;
    --java) JAVA_BIN=$2; shift 2 ;;
    --self-test) SELF_TEST=1; shift ;;
    -h|--help) sed -n '2,30p' "$0"; exit 0 ;;
    *) echo "LOAD_SIDE_USAGE unknown-option=$1" >&2; exit 2 ;;
  esac
done
# 两面并列的渲染抽成函数：自测与正式输出读的是同一段，不另写一份。
# awk 变量名不许叫 `load`（gawk 内建名），所以用 `lsf`；`-v` 与 `getline < …` 必须是同一个名字——
# 两处不一致时装载面整列打 ABSENT，看上去「两面都印了」，实际只有一面。
render_two_columns() { # $1 plan-summary.tsv $2 load-side.keyed
  awk -F'\t' -v lsf="$2" '
    BEGIN { while ((getline line < lsf) > 0) { split(line, p, "\t"); lc[p[1]] = p[2]; lg[p[1]] = p[3] } }
    NR > 1 { printf "%-52s 计划面=%-14s gaps=%-5s 装载面=%-14s gaps=%s\n", $1, $2, $6, (($1 in lc) ? lc[$1] : "ABSENT"), (($1 in lg) ? lg[$1] : "-") }
  ' "$1"
}

if [ "$SELF_TEST" = "1" ]; then
  selftest_dir=$(mktemp -d) || { echo "LOAD_SIDE_SELFTEST failed reason=mktemp" >&2; exit 3; }
  printf 'artifact\tclass\tverdict\tbucket\tfirst-code\tgaps\texit\tseconds\n' > "$selftest_dir/plan.tsv"
  printf 'a.jar\tPLAN_OK\tPASS a.jar\t\t\t0\t0\t1\n' >> "$selftest_dir/plan.tsv"
  printf 'a.jar\tPASS\t0\n' > "$selftest_dir/load.keyed"
  rendered=$(render_two_columns "$selftest_dir/plan.tsv" "$selftest_dir/load.keyed")
  rm -rf "$selftest_dir"
  if printf '%s' "$rendered" | grep -q 'ABSENT'; then
    echo "LOAD_SIDE_SELFTEST failed detail=两栏并排出现 ABSENT（-v 与 getline 的变量名不一致就会这样）" >&2
    printf '%s\n' "$rendered" >&2
    exit 3
  fi
  if ! printf '%s' "$rendered" | grep -q '计划面=PLAN_OK' || ! printf '%s' "$rendered" | grep -q '装载面=PASS'; then
    echo "LOAD_SIDE_SELFTEST failed detail=两栏没有同时出现（计划面=PLAN_OK / 装载面=PASS）" >&2
    printf '%s\n' "$rendered" >&2
    exit 3
  fi
  echo "LOAD_SIDE_SELFTEST ok cases=1"
  exit 0
fi

for required in CORPUS DIST HOST MAPPINGS LIBRARIES; do
  [ -n "${!required}" ] || { echo "LOAD_SIDE_USAGE missing=--$(echo "$required" | tr 'A-Z_' 'a-z-')" >&2; exit 2; }
done

mkdir -p "$OUT/logs" "$OUT/runs"
SUMMARY="$OUT/summary-load.tsv"
printf 'artifact\tclass\tgaps\texit\tseconds\n' > "$SUMMARY"

# ---- 输入暂存：按版本 json 解析出这一版的库集（给了才做） ----
LIB_SPEC=$LIBRARIES
if [ -n "$VERSION_JSON" ]; then
  STAGED_LIBS="$OUT/libraries"
  rm -rf "$STAGED_LIBS"; mkdir -p "$STAGED_LIBS"
  python - "$VERSION_JSON" "$(dirname "$(dirname "$(dirname "$(dirname "$(cd "$(dirname "$VERSION_JSON")" && pwd)")")")")" > "$OUT/logs/library-list.txt" <<'PY'
import json, os, sys
version_json = sys.argv[1]
# meta 根：<meta>/versions/<ver>/<ver>.json
meta = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(version_json))))
data = json.load(open(version_json, encoding="utf-8"))
for lib in data.get("libraries", []):
    downloads = lib.get("downloads", {})
    artifact = downloads.get("artifact", {})
    path = artifact.get("path")
    if not path:
        continue
    full = os.path.join(meta, "libraries", path)
    if os.path.isfile(full):
        print(full)
PY
  staged=0
  while IFS= read -r libjar; do
    libjar=${libjar%$'\r'}
    [ -n "$libjar" ] || continue
    ln -f "$(cygpath -m "$libjar")" "$STAGED_LIBS/" 2>/dev/null || cp "$libjar" "$STAGED_LIBS/" || true
    staged=$((staged + 1))
  done < "$OUT/logs/library-list.txt"
  echo "LOAD_SIDE libs.staged=$staged from=$VERSION_JSON"
  LIB_SPEC=$STAGED_LIBS
fi

# ---- classpath：loader dist + 依赖 jar 目录 ----
CP_FILE="$OUT/logs/classpath.txt"
: > "$CP_FILE"
DIST_NATIVE=$(cygpath -m "$DIST" 2>/dev/null || echo "$DIST")
printf '%s\n' "$DIST_NATIVE/unimute-loader.jar" >> "$CP_FILE"
for jar in "$DIST"/lib/*.jar; do
  [ -f "$jar" ] || continue
  printf '%s\n' "$(cygpath -m "$jar" 2>/dev/null || echo "$jar")" >> "$CP_FILE"
done
# 宿主加载器自己（以及被它引用到的装配代码）由 app 加载器解析，它要看见这一版的游戏库：
# 缺 joptsimple/OptionSpec 这类 MC 依赖时装配会在 System.out 的反射入口上 NoClassDefFoundError。
# 属于**输入**（与 CI 的 mc-inputs 同一角色），不是产品逻辑。
for jar in "$LIB_SPEC"/*.jar; do
  [ -f "$jar" ] || continue
  printf '%s\n' "$(cygpath -m "$jar" 2>/dev/null || echo "$jar")" >> "$CP_FILE"
done
# classpath 分隔符按平台取：Windows（msys/cygwin）是 `;`，POSIX 是 `:`。
# 上一版写死 `;`，在 Linux runner 上整条 classpath 被读成一个不存在的路径 —— 探针连编译都过不去、
# JVM 直接 exit 1，45 件全记成 NOT_MEASURED。这一行以后还会有人碰，所以不写单边硬编码。
if command -v cygpath >/dev/null 2>&1; then SEP=';'; else SEP=':'; fi
CP=$(paste -sd"$SEP" "$CP_FILE")
# 与上一行同一个道理：`cygpath` 只在 msys/cygwin 上有，Linux runner 上没有它。
# 原来这里没有 `|| echo` 兜底 -> `$PROBE` 变成空串 -> java 收到一个空参数、exit 1，
# 报出来的却是「无参数跑探针必须退出 2」，看起来像探针坏了。
PROBE=$(cygpath -m "$REPO/scripts/load-side/HostAssembleProbe.java" 2>/dev/null || printf '%s' "$REPO/scripts/load-side/HostAssembleProbe.java")

"$JAVA_BIN" --class-path "$CP" "$PROBE" >/dev/null 2>&1
usage_code=$?
if [ "$usage_code" -ne 2 ]; then
  echo "LOAD_SIDE_FAILED kind=probe-usage-exit exit=$usage_code（无参数跑探针必须退出 2）" >&2
  exit 3
fi

total=0; pass=0; partial=0; refused=0; notrun=0
: > "$OUT/not-run.txt"
while IFS= read -r jar; do
  [ -n "$jar" ] || continue
  name=$(basename "$jar")
  total=$((total + 1))
  started=$(date +%s)
  gamedir="$OUT/runs/${name%.jar}"
  mkdir -p "$gamedir"
  timeout "$LIMIT" "$JAVA_BIN" --class-path "$CP" "$PROBE" \
    --host "$(cygpath -m "$HOST" 2>/dev/null || echo "$HOST")" \
    --mappings "$(cygpath -m "$MAPPINGS" 2>/dev/null || echo "$MAPPINGS")" \
    --libraries "$(cygpath -m "$LIB_SPEC" 2>/dev/null || echo "$LIB_SPEC")" \
    --artifact "$(cygpath -m "$jar" 2>/dev/null || echo "$jar")" \
    --game-dir "$(cygpath -m "$gamedir" 2>/dev/null || echo "$gamedir")" \
    > "$OUT/logs/$name.stdout" 2> "$OUT/logs/$name.stderr"
  rc=$?
  seconds=$(( $(date +%s) - started ))
  # gap-artifacts = 有缺口的件数（产品 Summary.gaps，= PARTIALLY_EFFECTIVE 件数）；gap-lines 只作对照。
  gaps=$(grep -a -m1 -o '^LOAD artifact=.*' "$OUT/logs/$name.stdout" | sed -n 's/.*gap-artifacts=\([0-9]*\).*/\1/p')
  gaplines=$(grep -a -m1 -o '^LOAD artifact=.*' "$OUT/logs/$name.stdout" | sed -n 's/.*gap-lines=\([0-9]*\).*/\1/p')
  klass=""
  if [ "$rc" -eq 1 ]; then
    klass="REFUSED"
    refused=$((refused + 1))
  elif [ "$rc" -ne 0 ] || [ -z "$gaps" ]; then
    klass="DID_NOT_RUN"
    notrun=$((notrun + 1))
    {
      echo "artifact=$name exit=$rc"
      echo "  command=$JAVA_BIN --class-path <classpath> $PROBE --host $HOST --mappings $MAPPINGS --libraries $LIB_SPEC --artifact $jar"
      echo "  verdict=$(grep -a -m1 -E '^LOAD_NOT_RUN|^LOAD_REFUSED' "$OUT/logs/$name.stdout" 2>/dev/null)"
      echo "  stderr-first=$(head -n 1 "$OUT/logs/$name.stderr" 2>/dev/null)"
    } >> "$OUT/not-run.txt"
    gaps="${gaps:--}"
  elif [ "$gaps" -eq 0 ]; then
    klass="PASS"
    pass=$((pass + 1))
  else
    klass="PARTIAL_LOAD"
    partial=$((partial + 1))
  fi
  printf '%s\t%s\t%s\t%s\t%s\n' "$name" "$klass" "$gaps" "$rc" "$seconds" >> "$SUMMARY"
  echo "[load $total] artifact=$name class=$klass gap-artifacts=$gaps gap-lines=${gaplines:--} rc=$rc"
done < <(find "$CORPUS" -maxdepth 2 -name '*.jar' | sort)

{
  echo "装载面读数：制品交给 HostLauncher.assemble（与 launch 起游戏之前同一段装配），判定读 LoadReport.gaps。"
  echo "口径：PASS(load) = 装配成功且 gaps==0；PARTIAL_LOAD（gaps>0）= 债，不是通过；"
  echo "      REFUSED = 加载器带码拒绝；DID_NOT_RUN = 没跑起来（命令行/依赖缺），不是拒绝。"
  echo "      本表与计划面（judge-corpus 的 PLAN_OK）是两面，不许合成一个通过率。"
  echo "corpus=$CORPUS"
  echo "loader.jar=$(sha256sum "$DIST/unimute-loader.jar" | cut -d' ' -f1)"
  echo "host.jar=$(sha256sum "$HOST" | cut -d' ' -f1)"
  echo "mappings=$(sha256sum "$MAPPINGS" | cut -d' ' -f1)"
  echo "libraries=$LIB_SPEC"
  echo "total=$total PASS(load)=$pass PARTIAL_LOAD=$partial REFUSED=$refused DID_NOT_RUN=$notrun"
} > "$OUT/README.txt"

if [ "$notrun" -gt 0 ]; then
  echo "LOAD_SIDE group=load total=$total PASS(load)=$pass PARTIAL_LOAD=$partial REFUSED=$refused DID_NOT_RUN=$notrun load_rate=NOT_APPLICABLE(denominator-invalid: DID_NOT_RUN=$notrun)"
else
  echo "LOAD_SIDE group=load total=$total PASS(load)=$pass PARTIAL_LOAD=$partial REFUSED=$refused DID_NOT_RUN=$notrun load_rate=$(awk -v p="$pass" -v t="$total" 'BEGIN { if (t>0) printf "%.4f", p/t; else print "NA" }')"
fi

if [ "$notrun" -gt 0 ]; then
  echo "--- 没跑起来的清单（命令行与首行原文，$notrun 件）："
  cat "$OUT/not-run.txt"
fi

if [ -n "$PLAN_SUMMARY" ] && [ -f "$PLAN_SUMMARY" ]; then
  echo "--- 两面并列（计划面 = judge-corpus；装载面 = 本脚本；任一栏 ABSENT 表示该栏没有这件）"
  awk -F'\t' 'NR>1 { class[$1]=$2; gaps[$1]=$3 } END { for (a in class) printf "%s\t%s\t%s\n", a, class[a], gaps[a] }' \
    "$SUMMARY" | sort > "$OUT/logs/load-side.keyed"
  render_two_columns "$PLAN_SUMMARY" "$OUT/logs/load-side.keyed"
fi
