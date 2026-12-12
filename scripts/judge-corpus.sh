#!/usr/bin/env bash
# 对一批真实制品跑 `LoaderMain`（**只判不装载**），产出机器可读 + 人可读两份读数。
#
# 两种跑法，读数分开出（它们回答的是两个不同的问题）：
#   single  逐件独立进程、独立 run 目录 —— 「这一件单独装时判成什么」
#   batch   全部制品一次装载 —— 「整批装在一起时判成什么」。必需依赖的缺失在单件跑法里是**结构性的**
#           （依赖就在语料里、只是不在这一件的集合里），所以通过率只认 batch 那一份；single 那份用来
#           定位「哪一件单独就不行」。
#
# 口径（写进产物抬头，不许混）：
#   这是「**判定面**」——转换 + 预检 + 静态计划，**未注入、未进世界、未启动 MC**。它不是运行分。
#   **本脚本只判不装载：这里的 PLAN_OK 不可与验收（装载 + 零缺口）的 PASS 比较，两个词不许混用。**
#   PLAN_OK       判决 PASS 且全量欠账 gaps=0（计划算得出来，进分子）
#   PLAN_PARTIAL  判决 PASS 但 gaps>0 —— 计划算得出来、却缺东西：按既定规矩记 **REFUSED（我方债）**，不进分子
#   REFUSED_*     判决 REFUSED：按拒绝桶分「我方债 / 非我方（冲突、不正常依赖）」
#   NOT_RUN       stdout 里没有判决行 —— 记「**没跑起来**」，绝不许记成「被拒绝」
#   NOT_MEASURED  判决 PASS 但注入面没评估（整批更早阶段被拒）：全量欠账没算过，不进分子
#
# 用法：
#   bash scripts/judge-corpus.sh --corpus <语料目录> --dist <dist 目录> --libraries <库根>
#        [--version-json <json>] [--host <client.jar>] [--mappings <tiny>] [--out <产物目录>]
#        [--timeout 180] [--batch-timeout 1800] [--mode single|batch|both]
#
# 输出（<out> 下）：summary.tsv / codes.tsv / table.txt（single），summary-batch.tsv /
#   codes-batch.tsv / table-batch.txt（batch），README.txt（口径 + 输入指纹），logs/（每份 stdout / stderr）
set -uo pipefail

USAGE="用法: judge-corpus.sh --corpus <dir> --dist <dir> --libraries <dir> [--version-json <json>] [--host <client.jar>] [--mappings <tiny>] [--out <dir>] [--timeout <秒>] [--batch-timeout <秒>] [--mode single|batch|both]"
CORPUS=""; DIST=""; LIBRARIES=""; VERSION_JSON=""; HOST=""; MAPPINGS=""
OUT="build/judge-reports"; LIMIT=180; BATCH_LIMIT=1800; MODE=both

fail() { echo "JUDGE_CORPUS_FAILED kind=$1 $2" >&2; exit 3; }

# 逐件跑的时候会 `cd` 进各自的 run 目录：所有输入路径必须先变成绝对路径，否则相对路径在那里解析不到，
# 症状是 `Could not find or load main class dev.unimute.host.LoaderMain` —— 那读起来像「jar 坏了」，
# 实际是命令行写错了。这一条踩过一次（45 件全 NOT_RUN、stdout 0 行）。
abspath() {
  local result
  case "$1" in
    /*) result=$1 ;;
    [A-Za-z]:*) result=$1 ;;
    *) base=$(cd "$(dirname "$1")" 2>/dev/null && pwd) || return 1
       result="$base/$(basename "$1")" ;;
  esac
  # java 是原生程序：MSYS 形态的 /c/... 它认不出来（实测报成「模组 jar 不存在或不是普通文件」，
  # 读起来像制品坏了，实际是命令行写错了）。有 cygpath 就换成平台原生形态。
  if command -v cygpath >/dev/null 2>&1; then
    cygpath -m "$result"
  else
    printf '%s' "$result"
  fi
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
    --batch-timeout) [ $# -ge 2 ] || { echo "$USAGE" >&2; exit 2; }; BATCH_LIMIT=$2; shift 2 ;;
    --mode) [ $# -ge 2 ] || { echo "$USAGE" >&2; exit 2; }; MODE=$2; shift 2 ;;
    -h|--help) echo "$USAGE"; exit 2 ;;
    *) echo "$USAGE"; exit 2 ;;
  esac
done

case "$MODE" in single|batch|both) : ;; *) echo "$USAGE" >&2; exit 2 ;; esac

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
if [ -z "$MAPPINGS" ] || [ ! -f "$MAPPINGS" ]; then fail "meta-absent" "映射表取不到：${MAPPINGS:-<未给>}"; fi
if [ -n "$VERSION_JSON" ] && [ ! -f "$VERSION_JSON" ]; then
  fail "meta-absent" "版本 json 取不到：$VERSION_JSON"
fi

# classpath：dist 的 classpath.txt 是**相对 dist 目录**的一行一路径，逐条接成绝对路径；
# 分隔符跟平台走（Windows 用 ';'）。
CP_SEP=':'
case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) CP_SEP=';' ;; esac
CP=""
while IFS= read -r entry; do
  [ -n "$entry" ] || continue
  case "$entry" in /*|[A-Za-z]:*) resolved=$entry ;; *) resolved="$DIST/$entry" ;; esac
  CP=${CP:+$CP$CP_SEP}$resolved
done < "$DIST/classpath.txt"
CP="$CP$CP_SEP$(find "$LIBRARIES" -name '*.jar' | sort | paste -sd"$CP_SEP" -)"

ARGS=(--mappings "$MAPPINGS" --libraries "$LIBRARIES")
[ -n "$VERSION_JSON" ] && ARGS+=(--version-json "$VERSION_JSON")

rm -rf "$OUT"; mkdir -p "$OUT/logs" "$OUT/runs"
# Windows 的 argv 上限约 32 KB，而一个真实库根（meta/libraries 几千个 jar）拼出来的 classpath
# 轻松超过它：实测 `Argument list too long`、自检 exit=126，而那个形态读起来像「主类找不到」。
# JVM 的 @argfile 不受这个上限约束，Linux 上行为完全一致，所以 classpath 一律走参数文件。
CP_ARG_FILE_ABS="$(cd "$OUT/logs" && pwd)/classpath.args"
# java 是**原生程序**：MSYS 形态的 /c/... 它打不开（`Error: could not open ...classpath.args`，
# 与「主类找不到」同样是环境错而不是判决）。有 cygpath 就换成平台原生形态。
if command -v cygpath >/dev/null 2>&1; then
    CP_ARG_FILE="$(cygpath -m "$CP_ARG_FILE_ABS")"
else
    CP_ARG_FILE="$CP_ARG_FILE_ABS"
fi
{
    printf -- '-cp\n'
    printf '"%s"\n' "$CP"
} > "$CP_ARG_FILE"
NSTRACE="$OUT/logs/namespace.log"; : > "$NSTRACE"

ARTIFACTS=$(find "$CORPUS" -type f -name '*.jar' | sort)
COUNT=$(printf '%s\n' "$ARTIFACTS" | grep -c . || true)
[ "$COUNT" -gt 0 ] || fail "corpus-empty" "$CORPUS 下没有 jar"

# 先自证这条 classpath 起得来：无参数跑 LoaderMain 必须**退出 2（参数错）**。不是 2 就说明这条
# classpath 压根找不到主类（实测形态：45 件全 NOT_RUN、每份 stdout 0 行、stderr 只有
# `Could not find or load main class`）——那是环境错，不是「全部被拒」。
java "@$CP_ARG_FILE" dev.unimute.host.LoaderMain > "$OUT/logs/selfcheck.stdout" 2> "$OUT/logs/selfcheck.stderr"
selfcheck_rc=$?
echo "classpath-selfcheck exit=$selfcheck_rc (期望 2 = 参数错)"
if [ "$selfcheck_rc" != "2" ]; then
  echo "JUDGE_CORPUS_FAILED kind=classpath-unresolved exit=$selfcheck_rc detail=$(head -n1 "$OUT/logs/selfcheck.stderr")"
  exit 3
fi

# 这件制品的目标名按哪个命名空间写：**按制品自己的描述符判**，不按文件名、不按默认。
#   Forge / NeoForge 料的目标名按 mojmap 写（META-INF/mods.toml 或 neoforge.mods.toml 在）；
#   Fabric 料按 intermediary 写（只有 fabric.mod.json）。
#   两种描述符都在的跨平台制品并存时按 Mojang 面走，理由打进日志（不静默选一个）。
# 输出三个字段：<格式> <mojmap|intermediary> <理由>
#
# 判据与喂法分开：这里只回答「这件制品的目标名是哪个空间」，逐件一行 `target-namespace=` 打进
# `logs/namespace.log` 并进产物抬头。谁把它交给加载器是另一件事（`LoaderMain --target-namespace`），
# 判据不该因为喂法还没接就不出声——看不到判据，就分不清「判成 intermediary」与「从没判过」。
artifact_namespace() { # $1 jar
  local entries forge=0 neo=0 fabric=0
  entries=$(unzip -Z1 "$1" 2>/dev/null || true)
  grep -qx 'META-INF/mods.toml' <<< "$entries" && forge=1
  grep -qx 'META-INF/neoforge.mods.toml' <<< "$entries" && neo=1
  grep -qx 'fabric.mod.json' <<< "$entries" && fabric=1
  if [ "$fabric" = 1 ] && { [ "$forge" = 1 ] || [ "$neo" = 1 ]; }; then printf 'multi mojmap 跨平台描述符并存，按 Mojang 面走'; return; fi
  if [ "$neo" = 1 ]; then printf 'neoforge mojmap neoforge.mods.toml 在'; return; fi
  if [ "$forge" = 1 ]; then printf 'forge mojmap mods.toml 在'; return; fi
  if [ "$fabric" = 1 ]; then printf 'fabric intermediary 只有 fabric.mod.json'; return; fi
  printf 'none intermediary 没有描述符，按 intermediary 目标名处理'
}

# 拒绝桶与码：`refusal BUCKET/CODE …` 优先，其次判决行上的 `code=…`；空码按 class 单列，不并格。
#
# 第五个入参是逐件行上的 `surface=`：整批在依赖/转换阶段就被拒时预检一次都没跑，注入面欠账一条都没记，
# 那一行的 `gaps=0` 说的是「我们没评过」而不是「它没有债」。判 PASS 的口径是**全量欠账 = 0**，
# 全量没算过就不成立，所以这种行记 `NOT_MEASURED`（既不进分子，也不并进 NOT_RUN——那是「没判决行」）。
classify() { # $1 verdict-line(或空) $2 bucket $3 code $4 gaps $5 surface
  local verdict=$1 bucket=$2 code=$3 gaps=$4 surface=${5:-evaluated}
  case "$verdict" in
    "") printf 'NOT_RUN' ;;
    PASS*)
      if [ "${gaps:-0}" -gt 0 ] 2>/dev/null; then printf 'PLAN_PARTIAL'
      elif [ "$surface" = "skipped" ]; then printf 'NOT_MEASURED'
      else printf 'PLAN_OK'; fi ;;
    *)
      case "$bucket" in
        MOD_CONFLICT) printf 'REFUSED_MOD_CONFLICT' ;;
        MOD_DEFECT)
          case "$code" in
            DEPENDENCY_MISSING|DEPENDENCY_UNRESOLVABLE|DEPENDENCY_CYCLE|MOD_VERSION_UNSATISFIED|DEPENDENCY_RANGE_BAD)
              printf 'REFUSED_MOD_DEPENDENCY' ;;
            *) printf 'REFUSED_MOD_DEFECT' ;;
          esac ;;
        *) printf 'REFUSED_OURS' ;;
      esac ;;
  esac
}

# 一件制品的缺口条数：**只读产品自己那行 `artifact … gaps=N`**。
#
# 那一个数是产品按制品从同一份欠账记录求并出来的（`LoaderPipeline.recordDebt` + `artifactOutcomes()`），
# 脚本不再数 `DEBT` 行：两种数法就是两条事实。2026-12-12 之前 batch 侧按 `模组=` 字段把 DEBT 行归件，
# 而注入面那几轮的欠账行没有这个字段，于是带 32 条债的制品在逐件行上写 `gaps=0` 被判成 PASS。
# 没有 `artifact` 行时返回空（判决行也没有的话由 classify 记 NOT_RUN，不许拿 0 冒充「干净」）。
gaps_of_log() {
  grep -m1 '^artifact ' "$1" 2>/dev/null | sed -n 's/.*gaps=\([0-9]\+\).*/\1/p' | head -1
}

# 同一行的 `surface=evaluated|skipped`：本次加载有没有真正评估过注入面。
surface_of_log() {
  local value
  value=$(grep -m1 '^artifact ' "$1" 2>/dev/null | sed -n 's/.*surface=\([a-z]*\).*/\1/p' | head -1)
  printf '%s' "${value:-evaluated}"
}

first_code_of_log() {
  local file=$1 value
  value=$(grep -m1 -E '^refusal ' "$file" 2>/dev/null | sed -n 's/^refusal [A-Z_]*\/\([A-Za-z0-9_]*\).*/\1/p')
  printf '%s' "$value"
}

first_bucket_of_log() {
  local file=$1 value
  value=$(grep -m1 -E '^refusal ' "$file" 2>/dev/null | sed -n 's/^refusal \([A-Z_]*\)\/.*/\1/p')
  printf '%s' "$value"
}

summarize() { # $1 summary.tsv $2 标题
  local summary=$1 title=$2
  awk -F'\t' -v title="$title" 'NR>1 { total++; klass[$2]++ }
    END {
      printf "%s\n", title
      printf "口径：**只判不装载**（plan 阶段），PLAN_OK 不可与验收（装载）的 PASS 比较；\n"
      printf "      PLAN_OK 只给全量欠账 gaps=0 的干净件（注入面没评估过的行记 NOT_MEASURED）；\n"
      printf "      PLAN_PARTIAL（gaps>0）记 REFUSED（我方债），不进分子；\n"
      printf "      REFUSED_MOD_* = 四类非我方问题（模组冲突 / 重名 / 重复模组 / 不正常依赖）；\n"
      printf "      NOT_RUN = stdout 里没有判决行，记「没跑起来」，不是「被拒绝」；\n"
      printf "      NOT_MEASURED = 判决 PASS 但注入面没评估（整批更早阶段被拒）：全量欠账没算过，不进分子。\n"
      printf "total=%d\n", total
      split("PLAN_OK PLAN_PARTIAL REFUSED_OURS REFUSED_MOD_CONFLICT REFUSED_MOD_DEPENDENCY REFUSED_MOD_DEFECT NOT_RUN NOT_MEASURED", order, " ")
      for (i in order) printf "  %-24s %d\n", order[i], klass[order[i]]
    }' "$summary"
}

# 干净件的**名字**要单列：只看「PLAN_OK 3」，没人能回答「哪三件」。判据是 gaps=0，
# 而 gaps 是会随喂表口径变化的（喂了目标命名空间之后，有的件才第一次被看出带债），
# 所以名单必须逐发可见，别让「件数」替人做判断。
plan_ok_names() { # $1 summary.tsv $2 标签
  local summary=$1 label=$2 count
  count=$(awk -F'\t' 'NR>1 && $2=="PLAN_OK"' "$summary" | wc -l | tr -d ' ')
  echo "PLAN_OK 件（$label，$count 件，判据 gaps=0，仅计划阶段）："
  if [ "$count" = 0 ]; then
    echo "  （0 件：本次这一栏没有零缺口件）"
  else
    awk -F'\t' 'NR>1 && $2=="PLAN_OK" { printf "  %s\n", $1 }' "$summary"
  fi
}

aggregate_codes() { # $1 summary.tsv $2 codes.tsv
  awk -F'\t' 'NR>1 { key=$5; if (key=="") key="(none:" $2 ")"; bucket=$4; if (bucket=="") bucket="-"; c[key"\t"bucket]++; files[key"\t"bucket]=files[key"\t"bucket]","$1 }
    END { print "code\tbucket\tcount\tartifacts"; for (k in c) { n=split(k,parts,"\t"); printf "%s\t%s\t%d\t%s\n", parts[1], parts[2], c[k], substr(files[k],2) } }' \
    "$1" | { read -r header; echo "$header"; sort -t$'\t' -k3,3nr; } > "$2"
}

# ---------- single：逐件独立进程 ----------
if [ "$MODE" = single ] || [ "$MODE" = both ]; then
  SUMMARY="$OUT/summary.tsv"
  printf 'artifact\tclass\tverdict\tbucket\tfirst-code\tgaps\texit\tseconds\n' > "$SUMMARY"
  judged=0
  while IFS= read -r jar; do
    [ -n "$jar" ] || continue
    name=$(basename "$jar")
    rundir="$OUT/runs/$name"
    mkdir -p "$rundir"
    started=$(date +%s)
    read -r art_format art_ns art_reason <<< "$(artifact_namespace "$jar")"
    echo "target-namespace=$art_ns artifact=$name format=$art_format reason=$art_reason" | tee -a "$NSTRACE"
    per_args=("${ARGS[@]}" --target-namespace "$art_ns")
    ( cd "$rundir" || exit 3; timeout "$LIMIT" java "@$CP_ARG_FILE" dev.unimute.host.LoaderMain "${per_args[@]}" "$HOST" "$jar" ) \
      > "$OUT/logs/$name.stdout" 2> "$OUT/logs/$name.stderr"
    rc=$?
    seconds=$(( $(date +%s) - started ))
    judged=$((judged + 1))
    log="$OUT/logs/$name.stdout"
    verdict=$(grep -m1 -E '^(PASS|REFUSED)' "$log" || true)
    gaps=$(gaps_of_log "$log")
    bucket=""; code=""
    if [ -n "$verdict" ]; then
      bucket=$(first_bucket_of_log "$log"); code=$(first_code_of_log "$log")
      if [ -z "$code" ]; then code=$(printf '%s' "$verdict" | sed -n 's/.*code=\([A-Za-z0-9_]*\).*/\1/p'); fi
    fi
    klass=$(classify "$verdict" "$bucket" "$code" "$gaps" "$(surface_of_log "$log")")
    printf '%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\n' \
      "$name" "$klass" "${verdict:-<none>}" "${bucket:-}" "${code:-}" "$gaps" "$rc" "$seconds" >> "$SUMMARY"
    echo "[single $judged/$COUNT] artifact=$name class=$klass gaps=$gaps rc=$rc first=${code:-none}"
  done <<< "$ARTIFACTS"

  summarize "$SUMMARY" "判定面读数（single：逐件独立进程；转化 + 预检 + 静态计划，未注入、未进世界）" > "$OUT/table.txt"
  awk -F'\t' 'NR>1 { printf "%-58s %-24s %-34s gaps=%s exit=%s\n", $1, $2, $5, $6, $7 }' "$SUMMARY" >> "$OUT/table.txt"
  aggregate_codes "$SUMMARY" "$OUT/codes.tsv"
  plan_ok_names "$SUMMARY" single >> "$OUT/table.txt"
fi

# ---------- batch：整批一次装载（依赖闭包也在集合里，通过率只认这一份） ----------
if [ "$MODE" = batch ] || [ "$MODE" = both ]; then
  BSUMMARY="$OUT/summary-batch.tsv"
  printf 'artifact\tclass\tverdict\tbucket\tfirst-code\tgaps\texit\tseconds\n' > "$BSUMMARY"
  mkdir -p "$OUT/runs/batch"
  started=$(date +%s)
  # shellcheck disable=SC2086
  # 整批只给一次命名空间：只要集合里有 Forge/NeoForge 面制品就走 mojmap，理由打进日志。
  # 这条是**取舍**不是判据：混合集合里必然有一面拿不到自己的空间，所以把「为什么选这一面、
  # 是哪一件让它选的」写出来，读的人才判得出 batch 那个数该信到什么程度。
  batch_ns=intermediary; batch_reason="整批没有 Forge/NeoForge 面制品"
  while IFS= read -r any_jar; do
    [ -n "$any_jar" ] || continue
    read -r any_format any_ns _rest <<< "$(artifact_namespace "$any_jar")"
    if [ "$any_ns" = mojmap ]; then
      batch_ns=mojmap; batch_reason="整批里有 $any_format 面制品（$(basename "$any_jar")）"
      break
    fi
  done <<< "$ARTIFACTS"
  echo "target-namespace=$batch_ns scope=batch reason=$batch_reason" | tee -a "$NSTRACE"
  batch_args=("${ARGS[@]}" --target-namespace "$batch_ns")
  ( cd "$OUT/runs/batch" || exit 3; timeout "$BATCH_LIMIT" java "@$CP_ARG_FILE" dev.unimute.host.LoaderMain "${batch_args[@]}" "$HOST" $ARTIFACTS ) \
    > "$OUT/logs/batch.stdout" 2> "$OUT/logs/batch.stderr"
  brc=$?
  bseconds=$(( $(date +%s) - started ))
  echo "batch exit=$brc seconds=$bseconds"
  blog="$OUT/logs/batch.stdout"

  # 码 → 桶：**从同一份日志的 `refusal BUCKET/CODE` 原文里取**，不自己编映射表
  # （编一张就会漏掉 `MOD_ID_DUPLICATE` 这种，把它算成我方债——它明明属于四类非我方里的「模组重名」）。
  CODE2BUCKET="$OUT/logs/batch.codes"
  sed -n 's/^refusal \([A-Z_]*\)\/\([A-Za-z0-9_]*\).*/\2	\1/p' "$blog" | sort -u > "$CODE2BUCKET"
  # 每件的缺口条数只读产品那行 `artifact … gaps=N`（`LoaderPipeline.recordDebt` 一处记账、按 modId 求并）。
  # 这里**不再**从 `DEBT` 行按 `模组=` 归件重算一遍：两种数法就是两条事实，而注入面那几轮的欠账行没有
  # `模组=` 字段，重算的那一份会把带 32 条债的制品数成 0（2026-12-12 之前的 PASS 判据缺陷）。
  ARTIFACT_GAPS="$OUT/logs/batch.artifact-gaps"
  awk '/^artifact /{ f=""; g=""; s="evaluated"; for (i=1;i<=NF;i++) { if ($i ~ /^gaps=/) { sub(/^gaps=/,"",$i); g=$i } if ($i ~ /^surface=/) { sub(/^surface=/,"",$i); s=$i } if ($i ~ /^file=/) { sub(/^file=/,"",$i); f=$i } } if (f!="" && g!="") printf "%s\t%s\t%s\n", f, g, s }' \
    "$blog" | sort > "$ARTIFACT_GAPS"
  # 观测行：`DEBT` 行数与逐件 gaps 之和的差额。差额非零说明有一批欠账没归到任何一件上（组级事实），
  # 它在启动摘要里逐条可见，但**不参与判 PASS**——判据只有逐件那一列。
  debts_total=$(grep -c '^DEBT ' "$blog" 2>/dev/null || true)
  [ -n "${debts_total:-}" ] || debts_total=0
  gaps_sum=$(awk -F'\t' '{ s+=$2 } END { print s+0 }' "$ARTIFACT_GAPS")
  surface_state=$(awk -F'\t' '{ st[$3]=1 } END { if (st["skipped"] && st["evaluated"]) print "mixed"; else if (st["skipped"]) print "skipped"; else print "evaluated" }' "$ARTIFACT_GAPS")
  echo "batch debts total=$debts_total attributed=$gaps_sum unattributed=$((debts_total - gaps_sum)) surface=$surface_state" | tee -a "$OUT/logs/batch.gaps"

  while IFS= read -r file; do
    [ -n "$file" ] || continue
    # 制品名里有 `+`、`.`、`(` 这类字符：用**固定串**匹配，不能用正则（`+` 在 ERE 里是量词，
    # 名字里带 `+` 的制品会全部匹配不到，于是被记成 NOT_RUN —— 那是「没跑起来」的假象）。
    verdict=$(grep -m1 -F "PASS $file " "$blog" || true)
    [ -n "$verdict" ] || verdict=$(grep -m1 -F "REFUSED $file " "$blog" || true)
    code=""
    [ -n "$verdict" ] && code=$(printf '%s' "$verdict" | sed -n 's/.*code=\([A-Za-z0-9_]*\).*/\1/p')
    bucket=""
    if [ -n "$code" ]; then bucket=$(awk -F'\t' -v want="$code" '$1==want {print $2; exit}' "$CODE2BUCKET"); fi
    gaps=$(awk -F'\t' -v want="$file" '$1==want {print $2; exit}' "$ARTIFACT_GAPS")
    [ -n "${gaps:-}" ] || gaps=0
    surface=$(awk -F'\t' -v want="$file" '$1==want {print $3; exit}' "$ARTIFACT_GAPS")
    [ -n "${surface:-}" ] || surface=evaluated
    klass=$(classify "$verdict" "$bucket" "$code" "$gaps" "$surface")
    printf '%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\n' \
      "$file" "$klass" "${verdict:-<none>}" "${bucket:-}" "${code:-}" "$gaps" "$brc" "$bseconds" >> "$BSUMMARY"
  done < <(awk '/^PASS /{print $2} /^REFUSED [^ ]+ /{ if ($2 !~ /^code=/) print $2 }' "$blog" | sort -u)

  # 整批级拒绝（**没有点名制品**的那些）才单列一行；已经按制品记过的，不再补一行假的。
  if grep -qE '^REFUSED$' "$blog" && ! grep -qE '^REFUSED [^ ]+ ' "$blog"; then
    printf '(batch)\tREFUSED_OURS\tREFUSED\t\t\t%s\t%s\n' 0 "$brc" >> "$BSUMMARY"
  fi
  if [ "$(wc -l < "$BSUMMARY")" -le 1 ]; then
    echo "JUDGE_CORPUS_FAILED kind=batch-no-verdict exit=$brc"
    tail -n 20 "$blog"
    exit 3
  fi
  summarize "$BSUMMARY" "判定面读数（batch：整批一次装载，依赖闭包在集合里；未注入、未进世界）" > "$OUT/table-batch.txt"
  awk -F'\t' 'NR>1 { printf "%-58s %-24s %-34s gaps=%s\n", $1, $2, $5, $6 }' "$BSUMMARY" >> "$OUT/table-batch.txt"
  aggregate_codes "$BSUMMARY" "$OUT/codes-batch.tsv"
  plan_ok_names "$BSUMMARY" batch >> "$OUT/table-batch.txt"
fi

# 两栏并列：同一件制品在两种跑法下的判决并排放。单看一栏都不够——batch 是通过率的口径，
# single 是「这件单独装时漏了什么」的放大镜；只报一栏时，另一栏的债就没人看得见。
if [ -f "$OUT/summary.tsv" ] && [ -f "$OUT/summary-batch.tsv" ]; then
  {
    echo "两栏并列（single=逐件独立集合；batch=整批一次装载。同一件并排，任一栏 ABSENT 表示该栏没有这件）"
    printf "%-52s %-22s %-8s %-22s %s\n" artifact single-class gaps batch-class batch-first
    awk -F'\t' '
      FNR==NR { if (FNR>1) { sc[$1]=$2; sg[$1]=$6 } next }
      FNR>1 { printf "%-52s %-22s %-8s %-22s %s\n", $1, (($1 in sc)?sc[$1]:"ABSENT"), (($1 in sg)?sg[$1]:"-"), $2, ($5==""?"-":$5) }
    ' "$OUT/summary.tsv" "$OUT/summary-batch.tsv"
  } > "$OUT/table-side-by-side.txt"
fi

# 全部没有判决行 = 这一批**一件都没跑起来**（不是「全部被拒」）。分布与真结论一模一样，必须响亮失败。
for summary in "$OUT/summary.tsv" "$OUT/summary-batch.tsv"; do
  [ -f "$summary" ] || continue
  total_rows=$(( $(wc -l < "$summary") - 1 ))
  not_run=$(awk -F'\t' 'NR>1 && $2=="NOT_RUN"' "$summary" | wc -l | tr -d ' ')
  if [ "$total_rows" -gt 0 ] && [ "$not_run" = "$total_rows" ]; then
    echo "JUDGE_CORPUS_FAILED kind=all-not-run summary=$(basename "$summary") rows=$total_rows"
    exit 3
  fi
done

{
  echo "判定面读数：对真实制品跑 LoaderMain（只判不装载）。这不是运行分。"
  echo "口径：本脚本**只判不装载**——PLAN_OK 不可与验收（装载 + 零缺口）的 PASS 比较，两个词不许混用；"
  echo "      PLAN_OK = 判决 PASS 且全量欠账 gaps=0；PLAN_PARTIAL（gaps>0）记 REFUSED（我方债）不进分子；"
  echo "      REFUSED_MOD_* = 四类非我方问题（模组冲突 / 重名 / 重复模组 / 不正常依赖）；"
  echo "      NOT_RUN = stdout 里没有判决行，记「没跑起来」，不是「被拒绝」；"
  echo "      NOT_MEASURED = 判决 PASS 但注入面没评估（批内更早阶段被拒），全量欠账没算过，不进分子。"
  echo "single = 逐件独立集合；batch = 整批一次装载（依赖闭包在内，通过率只认这一份）。"
  echo "corpus=$CORPUS"
  echo "dist.jar=$(sha256sum "$DIST/unimute-loader.jar" | cut -d' ' -f1)"
  echo "host=$(sha256sum "$HOST" | cut -d' ' -f1)"
  echo "mappings=$(sha256sum "$MAPPINGS" | cut -d' ' -f1)"
  if [ -n "$VERSION_JSON" ]; then echo "version-json=$(sha256sum "$VERSION_JSON" | cut -d' ' -f1)"; fi
  # 命名空间判据要能自证：几件判成 mojmap、几件判成 intermediary、batch 那一份选了哪面。
  # 没有这几行，「判成 intermediary」与「从没判过」在读数上分不出来。
  echo "target-namespace.mojmap.artifacts=$(grep -c '^target-namespace=mojmap artifact=' "$NSTRACE" || true)"
  echo "target-namespace.intermediary.artifacts=$(grep -c '^target-namespace=intermediary artifact=' "$NSTRACE" || true)"
  echo "target-namespace.batch=$(sed -n 's/^target-namespace=\([a-z]*\) scope=batch.*/\1/p' "$NSTRACE" | head -n1)"
  echo "namespace-fed=$(grep -c '^target-namespace=.* artifact=' "$NSTRACE")/$COUNT"
  echo "libraries.jar=$(find "$LIBRARIES" -name '*.jar' | wc -l | tr -d ' ')"
  echo "artifacts=$COUNT"
  # 两栏并列：通过率只认 batch，但 single 是我方债的放大镜，两个数不许合成一个。
  for pair in "single:$OUT/summary.tsv" "batch:$OUT/summary-batch.tsv"; do
    label=${pair%%:*}; file=${pair#*:}
    [ -f "$file" ] || continue
    echo "plan.ok.$label=$(awk -F'	' 'NR>1 && $2=="PLAN_OK"' "$file" | wc -l | tr -d ' ')/$(( $(wc -l < "$file") - 1 ))"
  done
  # 垫片需求面：加载器自己印的那一行，**原样抄**，不重算、不折算、也不预留空格子。
  # 分母是「本次加载被点名过的 distinct 垫片类」，不是库存总量——库存另印（`shim.face.classes`），
  # 两者不进同一个比值。没有这一行时一个字都不写：空着比填个假的更糟，读表的人会把上限当结论。
  #
  # `shim.demand.single.artifacts` 的分母是 `COUNT`（第 98-99 行）：`--corpus` 目录下 `*.jar` 的件数，
  # 与抬头 `artifacts=` 是同一个数。**刻意不用 summary 行数**：某件读不到时不进 summary，分母会跟着变小，
  # 于是「45 件全产出这一行」与「只有 40 件可读」在读数上长得一模一样——那是这一格唯一会静默骗人的地方。
  # 语料增删时这个分母自动跟着变，无需改脚本；改的是 `--corpus` 指向哪份清单。
  shim_batch=$(grep -m1 -E '^shim\.demand ' "$OUT/logs/batch.stdout" 2>/dev/null || true)
  if [ -n "$shim_batch" ]; then echo "$shim_batch"; fi
  echo "shim.demand.single.artifacts=$(grep -lE '^shim\.demand ' "$OUT"/logs/*.stdout 2>/dev/null | grep -vc 'batch\.stdout$' || true)/$COUNT"
} > "$OUT/README.txt"

# 自查：判定面的类别词表是**封闭**的。`PASS` / `PARTIAL` 是验收（装载 + 零缺口）那一侧的词，
# 本脚本只判不装载，出现这两个词就说明两套语义又被混在一起了（实测过：同一批生态在
# judge 侧报 PASS 30、在验收侧报 PASS 1，读者以为都是「通过了」）。这条断言不是判据，是防同词两义再长回来。
for file in "$OUT/summary.tsv" "$OUT/summary-batch.tsv"; do
  [ -f "$file" ] || continue
  bad=$(awk -F'\t' 'NR>1 && $2 !~ /^(PLAN_OK|PLAN_PARTIAL|REFUSED_OURS|REFUSED_MOD_CONFLICT|REFUSED_MOD_DEPENDENCY|REFUSED_MOD_DEFECT|NOT_RUN|NOT_MEASURED)$/ { printf "%s=%s ", $1, $2 }' "$file")
  if [ -n "$bad" ]; then
    echo "JUDGE_CORPUS_FAILED kind=class-vocabulary file=$(basename "$file") bad=$bad" >&2
    echo "  判定面只许出现 PLAN_OK / PLAN_PARTIAL / REFUSED_* / NOT_RUN / NOT_MEASURED；PASS/PARTIAL 属装载阶段。" >&2
    exit 3
  fi
done

echo "JUDGE_CORPUS ok artifacts=$COUNT mode=$MODE out=$OUT"
