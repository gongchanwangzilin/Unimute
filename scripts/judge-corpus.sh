#!/usr/bin/env bash
# 对一批真实制品**逐件**跑 `LoaderMain`（只判不装载），产出机器可读 + 人可读两份读数。
#
# 口径（写进产物抬头，不许混）：
#   这是「**判定面**」——转换 + 预检 + 静态计划，**未注入、未进世界、未启动 MC**。它不是运行分。
#   PASS        判决 PASS 且 gaps=0（干净件，进分子）
#   PARTIAL     判决 PASS 但 gaps>0 —— 进了运行期却缺东西：按既定规矩记 **REFUSED（我方债）**，不进分子
#   REFUSED_*   判决 REFUSED：按拒绝桶分「我方债 / 非我方（冲突、不正常依赖）」
#   NOT_RUN     stdout 里没有判决行 —— 记「**没跑起来**」，绝不许记成「被拒绝」
#               （45 件全 exit=1 且零 refusal 的分布，与「全部被拒」一模一样，这条踩过）
#
# 用法：
#   bash scripts/judge-corpus.sh --corpus <语料目录> --dist <dist 目录> --libraries <库根>
#        [--version-json <json>] [--host <client.jar>] [--mappings <tiny>] [--out <产物目录>] [--timeout 180]
#
# 输出（<out> 下）：
#   summary.tsv   每件一行：artifact / class / verdict / bucket / first-code / gaps / exit / seconds
#   codes.tsv     按码聚合：code / bucket / count / artifacts
#   table.txt     人可读：每件一行 + 判定面计数（PASS / PARTIAL / REFUSED 各桶 / NOT_RUN）
#   README.txt    上面那段口径原文 + 本次输入指纹
#   logs/         每件一份 stdout / stderr 原文
set -uo pipefail

USAGE="用法: judge-corpus.sh --corpus <dir> --dist <dir> --libraries <dir> [--version-json <json>] [--host <client.jar>] [--mappings <tiny>] [--out <dir>] [--timeout <秒>]"
CORPUS=""; DIST=""; LIBRARIES=""; VERSION_JSON=""; HOST=""; MAPPINGS=""; OUT="build/judge-reports"; LIMIT=180

fail() { echo "JUDGE_CORPUS_FAILED kind=$1 $2" >&2; exit 3; }

# 逐件跑的时候会 `cd` 进各自的 run 目录：所有输入路径必须先变成绝对路径，否则相对路径在那里解析不到，
# 症状是 `Could not find or load main class dev.unimute.host.LoaderMain` —— 那读起来像「jar 坏了」，
# 实际是命令行写错了。这一条踩过一次（45 件全 NOT_RUN、stdout 0 行）。
abspath() {
  case "$1" in
    /*) printf '%s' "$1" ;;
    [A-Za-z]:*) printf '%s' "$1" ;;
    *) base=$(cd "$(dirname "$1")" 2>/dev/null && pwd) || return 1
       printf '%s/%s' "$base" "$(basename "$1")" ;;
  esac
}

while [ $# -gt 0 ]; do
  case "$1" in
    --corpus) [ $# -ge 2 ] || { echo "$USAGE" >&2; exit 2; }; CORPUS=$2; shift 2 ;;
    --dist) [ $# -ge 2 ] || { echo "$USAGE" >&2; exit 2; }; DIST=$2; shift 2 ;;
    --libraries) [ $# -ge 2 ] || { echo "$USAGE" >&2; exit 2; }; LIBRARIES=$2; shift 2 ;;
    --version-json) [ $# -ge 2 ] || { echo "$USAGE" >&2; exit 2; }; VERSION_JSON=$2; shift 2 ;;
    --host) [ $# -ge 2 ] || { echo "$USAGE" >&2; exit 2; }; HOST=$2; shift 2 ;;
    --mappings) [ $# -ge 2 ] || { echo "$USAGE" >&2; exit 2; }; MAPPINGS=$2; shift 2 ;;
    --out) [ $# -ge 2 ] || { echo "$USAGE" >&2; exit 2; }; OUT=$2; shift 2 ;;
    --timeout) [ $# -ge 2 ] || { echo "$USAGE" >&2; exit 2; }; LIMIT=$2; shift 2 ;;
    -h|--help) echo "$USAGE"; exit 2 ;;
    *) echo "$USAGE"; exit 2 ;;
  esac
done

CORPUS=$(abspath "$CORPUS") || fail "path-unresolved" "corpus=$CORPUS（目录不存在，绝对化失败）"
DIST=$(abspath "$DIST") || fail "path-unresolved" "dist=$DIST"
LIBRARIES=$(abspath "$LIBRARIES") || fail "path-unresolved" "libraries=$LIBRARIES"
HOST=$(abspath "$HOST") || fail "path-unresolved" "host=$HOST"
if [ -n "$MAPPINGS" ]; then MAPPINGS=$(abspath "$MAPPINGS") || fail "path-unresolved" "mappings=$MAPPINGS"; fi
if [ -n "$VERSION_JSON" ]; then VERSION_JSON=$(abspath "$VERSION_JSON") || fail "path-unresolved" "version-json=$VERSION_JSON"; fi

[ -d "$CORPUS" ] || fail "corpus-absent" "语料目录不存在：$CORPUS"
[ -f "$DIST/unimute-loader.jar" ] || fail "dist-absent" "$DIST 下没有 unimute-loader.jar"
[ -f "$DIST/classpath.txt" ] || fail "dist-absent" "$DIST 下没有 classpath.txt"
[ -d "$LIBRARIES" ] || fail "libraries-absent" "库根不存在：$LIBRARIES"
[ -f "$HOST" ] || fail "meta-absent" "宿主 jar 取不到：$HOST"
[ -n "$MAPPINGS" ] && [ -f "$MAPPINGS" ] || fail "meta-absent" "映射表取不到：${MAPPINGS:-<未给>}"
if [ -n "$VERSION_JSON" ] && [ ! -f "$VERSION_JSON" ]; then
  fail "meta-absent" "版本 json 取不到：$VERSION_JSON"
fi

# classpath：dist 的 classpath.txt 是**相对 dist 目录**的一行一路径，逐条接成绝对路径；
# 分隔符跟平台走（Windows 用 ';'），与 `scripts/lib/platform.sh` 同一条判据。
CP_SEP=':'
case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) CP_SEP=';' ;; esac
CP=""
while IFS= read -r entry; do
  [ -n "$entry" ] || continue
  case "$entry" in /*|[A-Za-z]:*) resolved=$entry ;; *) resolved="$DIST/$entry" ;; esac
  CP=${CP:+$CP$CP_SEP}$resolved
done < "$DIST/classpath.txt"
CP="$CP$CP_SEP$(find "$LIBRARIES" -name '*.jar' | sort | paste -sd"$CP_SEP" -)"

rm -rf "$OUT"; mkdir -p "$OUT/logs" "$OUT/runs"
SUMMARY="$OUT/summary.tsv"
printf 'artifact\tclass\tverdict\tbucket\tfirst-code\tgaps\texit\tseconds\n' > "$SUMMARY"

ARTIFACTS=$(find "$CORPUS" -type f -name '*.jar' | sort)
COUNT=$(printf '%s\n' "$ARTIFACTS" | grep -c . || true)
[ "$COUNT" -gt 0 ] || fail "corpus-empty" "$CORPUS 下没有 jar"

# 先自证这条 classpath 起得来：无参数跑 LoaderMain 必须**退出 2（参数错）**。不是 2 就说明
# 这条 classpath 压根找不到主类（实测形态：45 件全 NOT_RUN、每份 stdout 0 行、stderr 只有
# `Could not find or load main class`）——那是环境错，不是「全部被拒」。
java -cp "$CP" dev.unimute.host.LoaderMain > "$OUT/logs/selfcheck.stdout" 2> "$OUT/logs/selfcheck.stderr"
selfcheck_rc=$?
echo "classpath-selfcheck exit=$selfcheck_rc (期望 2 = 参数错)"
if [ "$selfcheck_rc" != "2" ]; then
  echo "JUDGE_CORPUS_FAILED kind=classpath-unresolved exit=$selfcheck_rc detail=$(head -n1 "$OUT/logs/selfcheck.stderr")"
  exit 3
fi

judged=0
while IFS= read -r jar; do
  [ -n "$jar" ] || continue
  name=$(basename "$jar")
  rundir="$OUT/runs/$name"
  mkdir -p "$rundir"
  started=$(date +%s)
  # 每件独立 run 目录：`LoaderMain` 可能把报表/启停清单落在工作目录，逐件隔离才不会互相污染。
  (
    cd "$rundir" || exit 3
    args=(--mappings "$MAPPINGS" --libraries "$LIBRARIES")
    [ -n "$VERSION_JSON" ] && args+=(--version-json "$VERSION_JSON")
    timeout "$LIMIT" java -cp "$CP" dev.unimute.host.LoaderMain "${args[@]}" "$HOST" "$jar"
  ) > "$OUT/logs/$name.stdout" 2> "$OUT/logs/$name.stderr"
  rc=$?
  seconds=$(( $(date +%s) - started ))
  judged=$((judged + 1))

  verdict=$(grep -m1 -E '^(PASS|REFUSED)' "$OUT/logs/$name.stdout" || true)
  gaps=$(grep -m1 '^artifact ' "$OUT/logs/$name.stdout" | sed -n 's/.*gaps=\([0-9]\+\).*/\1/p' || true)
  [ -n "${gaps:-}" ] || gaps=0
  bucket=""; code=""
  if [ -n "$verdict" ]; then
    # 拒绝桶与码：优先 `refusal BUCKET/CODE …`（逐条），其次 REFUSED 行上的 `code=…`。
    refusal=$(grep -m1 -E '^refusal ' "$OUT/logs/$name.stdout" || true)
    if [ -n "$refusal" ]; then
      bucket=$(printf '%s' "$refusal" | sed -n 's/^refusal \([A-Z_]*\)\/.*/\1/p')
      code=$(printf '%s' "$refusal" | sed -n 's/^refusal [A-Z_]*\/\([A-Za-z0-9_]*\).*/\1/p')
    fi
    if [ -z "$code" ]; then
      code=$(printf '%s' "$verdict" | sed -n 's/.*code=\([A-Za-z0-9_]*\).*/\1/p')
    fi
  fi
  case "$verdict" in
    "")
      klass=NOT_RUN
      ;;
    PASS*)
      if [ "$gaps" -gt 0 ] 2>/dev/null; then klass=PARTIAL; else klass=PASS; fi
      ;;
    *)
      case "$bucket" in
        MOD_CONFLICT) klass=REFUSED_MOD_CONFLICT ;;
        MOD_DEFECT)
          case "$code" in
            DEPENDENCY_MISSING|DEPENDENCY_UNRESOLVABLE|DEPENDENCY_CYCLE|MOD_VERSION_UNSATISFIED|DEPENDENCY_RANGE_BAD)
              klass=REFUSED_MOD_DEPENDENCY ;;
            *) klass=REFUSED_MOD_DEFECT ;;
          esac
          ;;
        *) klass=REFUSED_OURS ;;
      esac
      ;;
  esac
  printf '%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\n' \
    "$name" "$klass" "${verdict:-<none>}" "${bucket:-}" "${code:-}" "$gaps" "$rc" "$seconds" >> "$SUMMARY"
  echo "[$judged/$COUNT] artifact=$name class=$klass rc=$rc first=${code:-none}"
done <<< "$ARTIFACTS"

# 按码聚合：空码（PASS / NOT_RUN）单列成 `(none)`，不吞掉它们的件数。
awk -F'\t' 'NR>1 { key=$5; if (key=="") key="(none:" $2 ")"; bucket=$4; if (bucket=="") bucket="-"; c[key"\t"bucket]++; files[key"\t"bucket]=files[key"\t"bucket]","$1 }
  END { print "code\tbucket\tcount\tartifacts"; for (k in c) { n=split(k,parts,"\t"); printf "%s\t%s\t%d\t%s\n", parts[1], parts[2], c[k], substr(files[k],2) } }' \
  "$SUMMARY" | { read -r header; echo "$header"; sort -t$'\t' -k3,3nr; } > "$OUT/codes.tsv"

awk -F'\t' 'NR>1 { total++; klass[$2]++ }
  END {
    printf "判定面读数（转换 + 预检 + 静态计划；未注入、未进世界）\n"
    printf "total=%d\n", total
    split("PASS PARTIAL REFUSED_OURS REFUSED_MOD_CONFLICT REFUSED_MOD_DEPENDENCY REFUSED_MOD_DEFECT NOT_RUN", order, " ")
    for (i in order) printf "  %-24s %d\n", order[i], klass[order[i]]
    printf "口径：PASS 只给 gaps=0 的干净件；PARTIAL（gaps>0）记 REFUSED（我方债），不进分子；\n"
    printf "      NOT_RUN 是「没跑起来」，不是「被拒绝」。\n"
  }' "$SUMMARY" > "$OUT/table.txt"
awk -F'\t' 'NR>1 { printf "%-58s %-24s %-34s %s\n", $1, $2, $5, $7 }' "$SUMMARY" >> "$OUT/table.txt"

{
  echo "判定面读数：对每件真实制品跑一次 LoaderMain（只判不装载）。这不是运行分。"
  echo "口径：PASS = 判决 PASS 且 gaps=0；PARTIAL（gaps>0）记 REFUSED（我方债）不进分子；"
  echo "      REFUSED_MOD_* = 四类非我方问题（模组冲突 / 重名 / 重复模组 / 不正常依赖）；"
  echo "      NOT_RUN = stdout 里没有判决行，记「没跑起来」，不是「被拒绝」。"
  echo "corpus=$CORPUS"
  echo "dist.jar=$(sha256sum "$DIST/unimute-loader.jar" | cut -d' ' -f1)"
  echo "host=$(sha256sum "$HOST" | cut -d' ' -f1)"
  echo "mappings=$(sha256sum "$MAPPINGS" | cut -d' ' -f1)"
  if [ -n "$VERSION_JSON" ]; then echo "version-json=$(sha256sum "$VERSION_JSON" | cut -d' ' -f1)"; fi
  echo "libraries.jar=$(find "$LIBRARIES" -name '*.jar' | wc -l | tr -d ' ')"
  echo "artifacts=$COUNT"
} > "$OUT/README.txt"

all_not_run=$(awk -F'	' 'NR>1 && $2=="NOT_RUN"' "$SUMMARY" | wc -l | tr -d ' ')
if [ "$all_not_run" = "$COUNT" ]; then
  # 全部没有判决行 = 这一批**一件都没跑起来**（不是「全部被拒」）。分布与真结论一模一样，必须响亮失败。
  echo "JUDGE_CORPUS_FAILED kind=all-not-run artifacts=$COUNT detail=$(head -n1 "$OUT/logs/$name.stderr")"
  exit 3
fi
echo "JUDGE_CORPUS ok artifacts=$COUNT out=$OUT summary=$SUMMARY codes=$OUT/codes.tsv"
