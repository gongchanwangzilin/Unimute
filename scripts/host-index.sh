#!/usr/bin/env bash
# 宿主索引：**由 CI 产出**，产物按内容寻址，pin 由 job 打出来。
#
# 为什么必须进 CI：索引这类产物只有内容，没有版本。拿「我记得当时怎么跑的」那份去验真实语料，
# 等于让「我验的是哪一份」永远说不清——这个仓里已经为它付过一次代价（同一路径被多处重写，
# 结论集体指向模组，而模组是对的）。所以：输入按 pin 取、产物按内容寻址、指纹当场打印。
#
# 两种索引都要（真实语料两条路径各读一份）：
#   intermediary：Fabric 侧制品的目标名写在 intermediary
#   mojmap      ：Forge / NeoForge 侧制品的目标名写在 mojmap
#
# 用法：
#   bash scripts/host-index.sh --out build/host-index
# 输入默认值全部落在这个仓里现成的位置（见下方 resolve_*），也可逐个覆盖：
#   --dist <loader-dist 目录>   loader jar + lib/
#   --client <client.jar>       fetch-mojang-inputs.sh --require 1.20.1/mojmap 取回的那份
#   --maps <tiny>               official-mojmap-intermediary-<sha8>.tiny（3 列）
#   --mojmap-text <client.txt>  fetch 回来的 ProGuard 文本（mojmap 命名的索引读它）
#   --alias <tiny>              mojmap-intermediary-<sha8>.tiny（两列别名表）
#
# 退出码：0 两份都产出且自证通过 / 2 用法或输入缺失 / 3 生成失败或自证不成立。
# 产物抬头（stdout）逐行：
#   HOST_INDEX ok namespace=<ns> jar=<名> sha256=<产物 sha> format=<…> generator.class.sha256=<…>
#                source.jar.sha256=<…> source.classes=<…> shim.classes=<…> member-coverage=<present|absent>
# 并写 <out>/index-pins.txt：一行一份产物，列依次为
#   namespace  jar  path  sha256  bytes  format  generator.class.sha256  source.jar.sha256  mapping.sha256
# 用途只有一个：让报告能回答「这一次索引是哪份输入、哪个生成器产物」，而不必回头翻日志。
set -uo pipefail

DIST="build/loader-dist"
CLIENT="build/mojang-inputs/artifacts/1.20.1/client.jar"
MAPS=""
MOJMAP_TEXT="build/mojang-inputs/artifacts/1.20.1/client-mappings.txt"
ALIAS=""
OUT="build/host-index"
LIBRARY_VERSION_JSON=""
LIBRARY_ROOTS=()
EXPECT_FORMAT="unimute-host-index/2"

usage() {
  echo "用法: host-index.sh [--dist <dir>] [--client <client.jar>] [--maps <tiny>] [--mojmap-text <client.txt>] [--alias <tiny>] [--out <dir>]" >&2
  exit 2
}

fail() { echo "HOST_INDEX_FAILED kind=$1 $2" >&2; exit "${3:-3}"; }

while [ $# -gt 0 ]; do
  case "$1" in
    --dist) [ $# -ge 2 ] || usage; DIST=$2; shift 2 ;;
    --client) [ $# -ge 2 ] || usage; CLIENT=$2; shift 2 ;;
    --maps) [ $# -ge 2 ] || usage; MAPS=$2; shift 2 ;;
    --mojmap-text) [ $# -ge 2 ] || usage; MOJMAP_TEXT=$2; shift 2 ;;
    --alias) [ $# -ge 2 ] || usage; ALIAS=$2; shift 2 ;;
    --out) [ $# -ge 2 ] || usage; OUT=$2; shift 2 ;;
    --library-version-json) [ $# -ge 2 ] || usage; LIBRARY_VERSION_JSON=$2; shift 2 ;;
    --library-root) [ $# -ge 2 ] || usage; LIBRARY_ROOTS+=("$2"); shift 2 ;;
    -h|--help) usage ;;
    *) echo "不认识的参数: $1" >&2; usage ;;
  esac
done

# 唯一性判据：glob 命中多份时**不许挑一份**——挑哪一份都说不清理由，而索引只有内容。
resolve_unique() { # $1 角色 $2 glob
  local role=$1 pattern=$2 hits
  hits=$(ls $pattern 2>/dev/null || true)
  case "$(printf '%s' "$hits" | grep -c . || true)" in
    1) printf '%s' "$hits" ;;
    0) fail "meta-absent" "$role 取不到（模式 $pattern）：先跑 scripts/fetch-mojang-inputs.sh" 2 ;;
    *) fail "meta-ambiguous" "$role 命中多份（模式 $pattern）：$hits" 2 ;;
  esac
}

[ -n "$MAPS" ] || MAPS=$(resolve_unique "official-mojmap-intermediary tiny" "libs/maps/official-mojmap-intermediary-*.tiny")
[ -n "$ALIAS" ] || ALIAS=$(resolve_unique "mojmap-intermediary tiny" "libs/maps/mojmap-intermediary-*.tiny")

for pair in "loader-dist:$DIST" "client.jar:$CLIENT" "tiny:$MAPS" "proguard:$MOJMAP_TEXT" "alias:$ALIAS"; do
  role=${pair%%:*}; path=${pair#*:}
  [ -e "$path" ] || fail "meta-absent" "$role 不存在：$path（索引输入缺一件就不许产出，缺的那件会让「类不存在」算在模组头上）" 2
done
[ -f "$DIST/unimute-loader.jar" ] || fail "meta-absent" "loader jar 不在 $DIST/unimute-loader.jar（先跑 scripts/loader-dist.sh）" 2

mkdir -p "$OUT/logs" || fail "out-unwritable" "建不出输出目录：$OUT"
PINS="$OUT/index-pins.txt"
printf 'namespace\tjar\tpath\tsha256\tbytes\tformat\tgenerator.class.sha256\tsource.jar.sha256\tmapping.sha256\n' > "$PINS"

CP="$DIST/unimute-loader.jar:$DIST/lib/*"

# 读产物里的一个 provenance 键；产物没这个键时回空串（由调用方判「该有而没有」）。
provenance() { # $1 jar $2 key
  unzip -p "$1" META-INF/unimute-host-index.properties 2>/dev/null | sed -n "s/^$2=//p" | head -n1
}

# 并库：清单只来自版本 json 的 libraries[]（规则求值在 Java 侧，唯一实现 LibraryApplicability），
# 库根只用来 resolve 路径。不给就不并库（产物 coverage 会停在 INCOMPLETE，这是有意的保守）。
LIBRARY_ARGS=()
if [ -n "$LIBRARY_VERSION_JSON" ]; then
  [ -f "$LIBRARY_VERSION_JSON" ] || fail "meta-absent" "library version json absent: $LIBRARY_VERSION_JSON" 2
  [ ${#LIBRARY_ROOTS[@]} -gt 0 ] || fail "meta-absent" "--library-version-json needs at least one --library-root" 2
  LIBRARY_ARGS=(--library-version-json "$LIBRARY_VERSION_JSON")
  for root in "${LIBRARY_ROOTS[@]}"; do
    [ -d "$root" ] || fail "meta-absent" "library root is not a directory: $root" 2
    LIBRARY_ARGS+=(--library-root "$root")
  done
fi

generate() { # $1 intermediary|mojmap
  local ns=$1 table log jar sha8
  local -a extra=()
  case "$ns" in
    intermediary) table=$MAPS ;;
    mojmap) table=$MOJMAP_TEXT ;;
    *) fail "namespace" "只支持 intermediary / mojmap，收到 $ns" 2 ;;
  esac
  # --shim：把 loader jar 里那几个上游前缀包（net/minecraftforge、net/fabricmc、org/spongepowered、
  # org/apache、cpw/mods、net/neoforged）的垫片类并进索引，并写 META-INF/unimute-shim-classes.tsv。
  # --alias-table：同一类型的两个名字（mojmap<TAB>intermediary），产物据此写类型别名表。
  log="$OUT/logs/$ns.log"
  java -Xmx2g -Dstdout.encoding=UTF-8 -cp "$CP" \
    dev.unimute.preflight.host.HostIndexJarMain \
    "$CLIENT" "$ns" "$table" "$OUT" \
    --shim "$DIST/unimute-loader.jar" \
    --alias-table "$ALIAS" ${LIBRARY_ARGS[@]+"${LIBRARY_ARGS[@]}"} > "$log" 2>&1
  local rc=$?
  # 生成器自己的自证行（`source.classes`、`source.shim.jars`、`mapped.member.ratio`、
  # `classes.with.zero.mapped.members` …）原样进 CI 日志：这些数是「这一次索引覆盖到哪」的唯一基准，
  # 只留在 artifact 里，读的人要先把产物下下来才看得见——等于默认没人看见。
  echo "--- generator stdout namespace=$ns ($log)"
  cat "$log"
  if [ "$rc" != 0 ]; then
    tail -n 12 "$log" >&2
    fail "generate" "namespace=$ns exit=$rc（完整输出见 $log）"
  fi

  jar=$(sed -n 's/^jar=//p' "$log" | tail -n1)
  [ -n "$jar" ] || fail "no-product" "namespace=$ns 的 stdout 里没有 jar= 行（见 $log）"
  [ -f "$jar" ] || fail "no-product" "namespace=$ns 说产出了 $jar，文件不存在"

  local format generator source_sha source_classes shim_classes
  format=$(provenance "$jar" "format")
  generator=$(provenance "$jar" "generator.class.sha256")
  source_sha=$(provenance "$jar" "source.jar.sha256")
  source_classes=$(provenance "$jar" "source.classes")
  shim_classes=$(provenance "$jar" "source.shim.classes")

  # 自证：消费方（JarInjectionTargetRegistry）读到不认识的 format 是带码拒的，所以这里必须先对上，
  # 否则「我们产了一份自己也读不了的索引」，而它看起来像个成功。
  [ "$format" = "$EXPECT_FORMAT" ] || fail "format" "namespace=$ns 的产物 format=${format:-<缺>}，期望 $EXPECT_FORMAT"
  [ -n "$generator" ] || fail "provenance" "namespace=$ns 的产物没有 generator.class.sha256"
  local client_sha; client_sha=$(sha256sum "$CLIENT" | cut -d' ' -f1)
  [ "$source_sha" = "$client_sha" ] || fail "provenance" "namespace=$ns 的 source.jar.sha256=${source_sha:-<缺>} 与本次 client.jar=$client_sha 不一致"
  [ -n "$source_classes" ] || fail "provenance" "namespace=$ns 的产物没有 source.classes"

  # 垫片清单与计数必须对得上：只写数字不写清单，读的人没法分辨「垫片本来就这么少」与「我们漏记了」。
  local shim_rows=0
  if unzip -Z1 "$jar" 2>/dev/null | grep -qx 'META-INF/unimute-shim-classes.tsv'; then
    shim_rows=$(unzip -p "$jar" META-INF/unimute-shim-classes.tsv | grep -c . || true)
  fi
  [ -n "$shim_classes" ] || fail "provenance" "namespace=$ns 的产物没有 source.shim.classes（垫片面在这份索引里不可见）"
  [ "$shim_classes" = "$shim_rows" ] || fail "shim-rows" "namespace=$ns 的 source.shim.classes=$shim_classes，但垫片清单 $shim_rows 行"

  # 垫片面**按包前缀拆开**。`shim.classes` 这一个数会被当成「垫片面有多大」的刻度（L3 的 `cov(shim)`
  # 就靠它算），而它把 `org/spongepowered` 的 mixin 桩和 `net/minecraftforge` 的 Forge 垫片算在一起时，
  # 将来补了 29 个 `IForge*`、这个刻度几乎不动——失灵的那一栏恰好是唯一能证明「垫片族在推进」的证据。
  # 所以这里给分组表，不替读的人把 847 当一件事。
  local shim_list="$OUT/logs/shim-$ns.tsv"
  if unzip -p "$jar" META-INF/unimute-shim-classes.tsv > "$shim_list" 2>/dev/null; then
    echo "SHIM_GROUP namespace=$ns shim.classes=$shim_classes"
    awk -F'\t' '
      {
        internal = $1
        gsub(/[.]/, "/", internal)
        if (internal ~ /^net\/minecraftforge\//) bucket = "net/minecraftforge/**"
        else if (internal ~ /^net\/fabricmc\//) bucket = "net/fabricmc/**"
        else if (internal ~ /^org\/spongepowered\//) bucket = "org/spongepowered/**"
        else if (internal ~ /^org\/apache\/logging\//) bucket = "org/apache/logging/**"
        else {
          bucket = "其它"
          package = internal
          sub(/\/[^\/]*$/, "", package)
          other[package]++
        }
        count[bucket]++
        total++
      }
      END {
        split("net/minecraftforge/** net/fabricmc/** org/spongepowered/** org/apache/logging/** 其它", order, " ")
        for (i = 1; i <= 5; i++) printf "  %-24s %d\n", order[i], count[order[i]]
        nk = 0
        for (package in other) nk++
        printf "  其它分布：%d 个包", nk
        split("", shown)
        for (round = 0; round < 3; round++) {
          best = ""; bestn = -1
          for (package in other) if (!(package in shown) && other[package] > bestn) { best = package; bestn = other[package] }
          if (best == "") break
          printf "，%s=%d", best, bestn
          shown[best] = 1
        }
        printf "\n"
      }' "$shim_list"
  else
    echo "SHIM_GROUP namespace=$ns shim.classes=$shim_classes detail=产物里没有 META-INF/unimute-shim-classes.tsv"
  fi

  # member-coverage 这一族键是「每类成员覆盖率」的自证。现在只**报告在场与否**，不在这里断言：
  # 断言一个还没定型的键名，会把「产物少写了键」和「我写错了键名」混成同一种红。
  local coverage=absent
  if unzip -p "$jar" META-INF/unimute-host-index.properties 2>/dev/null | grep -q '^member-coverage'; then
    coverage=present
  fi

  # 输入那一侧也进 pin：映射表的 sha 从生成器自己的启动自证行里取（`mapping.sha256=`），
  # 不从命令行参数反推——反推出来的只是「我以为传了哪份」。
  local mapping_sha
  mapping_sha=$(sed -n 's/.*mapping\.sha256=\([0-9a-f]*\).*/\1/p' "$log" | head -n1)
  printf '%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\n' \
    "$ns" "$(basename "$jar")" "$jar" "$(sha256sum "$jar" | cut -d' ' -f1)" \
    "$(wc -c < "$jar" | tr -d ' ')" "$format" "$generator" "$source_sha" "${mapping_sha:-<none>}" >> "$PINS"
  echo "HOST_INDEX ok namespace=$ns jar=$(basename "$jar") sha256=$(sha256sum "$jar" | cut -d' ' -f1) format=$format generator.class.sha256=$generator source.jar.sha256=$source_sha source.classes=$source_classes shim.classes=$shim_classes member-coverage=$coverage"
}

generate intermediary
generate mojmap

echo "HOST_INDEX pins=$PINS"
cat "$PINS"
