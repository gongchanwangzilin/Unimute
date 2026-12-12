#!/usr/bin/env bash
# 打一份**可分发但不装载**的加载器：IDE 那边要「对一件制品拿到判决」，却不想先装一遍。
#
# 产出（`build/loader-dist/`，CI 里作为 artifact `loader-dist` 上传）：
#   unimute-loader.jar     可执行，主类 `dev.unimute.host.LoaderMain`；内含 `dev/unimute/patch/donor/*.class`
#                          与 `META-INF/unimute-patch-donors.{map,properties}`（原相对路径，供
#                          `host/patch/ForgePatchMembers` 按内部名取字节）
#   classpath.txt          一条命令能直接用的完整 classpath，**每行一个路径**（数据，不是脚本）
#   lib/*.jar              宿主运行时依赖（jackson / asm / tiny-remapper / mapping-io 等）
#   official-mojmap-intermediary-<sha8>.tiny   `--mappings` 用的映射表（official → mojmap → intermediary 三列）
#   mappings-sha256.txt    上面那份映射表的**内容 sha256**（不写版本号）
#   README.txt             三行：怎么取 Mojang 输入 / 怎么跑一次判决 / 判决行与退出码含义
#
# 四条约束（用户 2026-12-04 定）：
#   1. **不动 `build.gradle`**（冻结面）：这里只用 JDK 自带的 `jar` 与已有的
#      `printRuntimeClasspath` 任务，不引入 shadow 或任何插件。
#   2. `classpath.txt` 里是**路径**，不是 `$(...)`：消费方是当数据读的，不是当脚本跑。
#   3. `mappings-sha256.txt` 写**内容 sha**：同一个版本号我们能换出不同内容的表，
#      消费方分不出「我拿的是哪一份」，所以只认内容。
#   4. `README.txt` 第一行必须写「先跑 `scripts/fetch-mojang-inputs.sh`」：版本表与客户端字节
#      都已移出版本控制，不先取数会红在「找不到表」——那个红看起来像加载器坏了，其实是缺输入。
#
# 用法：bash scripts/loader-dist.sh [--out build/loader-dist]
set -uo pipefail

REPO=$(cd "$(dirname "$0")/.." && pwd)
cd "$REPO"
OUT=${1:-$REPO/build/loader-dist}
[ "$OUT" = "--out" ] && OUT=$REPO/build/loader-dist

CLASSES=$REPO/build/classes/java/main
RESOURCES=$REPO/build/resources/main
MAPS=$(ls "$REPO"/libs/maps/official-mojmap-intermediary-*.tiny 2>/dev/null | head -n1)

fail() { echo "LOADER_DIST_FAILED kind=$1 $2" >&2; exit 3; }

[ -d "$CLASSES/dev/unimute" ] || fail "no-classes" "先编译：$CLASSES 下没有 dev/unimute"
# 只认三列表（official → mojmap → intermediary）：两列表喂给重写器是「声明 official、内容 mojmap」，
# 结果是一个类都没改名而命令看起来跑成功了。挑表这一步的判据就是它自己的表头，不吃别的信号。
[ -n "$MAPS" ] || fail "no-mappings" "libs/maps 下没有 official-mojmap-intermediary-*.tiny（先跑 scripts/fetch-mojang-inputs.sh 或确认它仍被跟踪）"

rm -rf "$OUT"
mkdir -p "$OUT/lib"

# 1. 我们的类 + 资源，主类固定 LoaderMain。`jar` 是 JDK 自带工具，不引入任何插件。
#    版本串只有一个来源：`build.gradle` 的 `version = '…'` 那一行。这里**解析**它，不另写一份——
#    两处各写一份的结果是「玩家看到的版本」与「产物里自证的版本」迟早对不上，而发行件就是要能自证。
VERSION=$(sed -n "s/^version = '\(.*\)'\s*$/\1/p" "$REPO/build.gradle" | head -n1)
[ -n "$VERSION" ] || fail "version-source" "build.gradle 里取不到 version = '…' 那一行（版本串没有来源，不许猜）"
MC_VERSION=1.20.1
MANIFEST_FILE=$(mktemp 2>/dev/null) || fail "manifest-stage" "建不出 manifest 暂存文件（mktemp 失败）"
{
  printf 'Manifest-Version: 1.0\n'
  printf 'Main-Class: dev.unimute.host.LoaderMain\n'
  printf 'Implementation-Title: unimute\n'
  printf 'Implementation-Version: %s\n' "$VERSION"
  printf 'Unimute-Loader: unimute\n'
  printf 'Unimute-Minecraft-Version: %s\n' "$MC_VERSION"
} > "$MANIFEST_FILE"
# `jar` 是 Java 工具，不认 Git Bash 的 /tmp/…（实测 `FileNotFoundException: \tmp\tmp.XXXX`）；有 cygpath 就换原生形态。
if command -v cygpath >/dev/null 2>&1; then
  manifest_native=$(cygpath -w "$MANIFEST_FILE")
else
  manifest_native=$MANIFEST_FILE
fi
JAR_ARGS=(--create --file "$OUT/unimute-loader.jar" --manifest "$manifest_native")
JAR_ARGS+=(-C "$CLASSES" .)
# 1b. 资源面里**只有仓里才有人读**的构建期资产不带进发行物。
#
#     `symtab/*.provenance.json` 是符号表的来源证明。运行期读 `/symtab/` 的只有两处：
#     `VersionLineage.fromClasspath()` 取 `lineage.json`、`SymbolLookup.fromClasspath()` 取谱系里登记的
#     `*.symtab.gz`；唯一读 `*.provenance.json` 的是仓内 `SymtabLookupTest`，读的是仓目录而不是 jar。
#     这几份跟着发行件走等于白背，而「带着但没人读」在产物里看不出来。
#
#     剔除要出声，一份都没剔到也要自己说 0：空集合不是「没这一步」。
RESOURCES_STAGE=
DROPPED_RESOURCES=0
if [ -d "$RESOURCES" ]; then
  RESOURCES_STAGE=$(mktemp -d 2>/dev/null) || fail "resources-stage" "建不出资源暂存目录（mktemp -d 失败）"
  cp -R "$RESOURCES/." "$RESOURCES_STAGE/" || fail "resources-stage" "拷 $RESOURCES 进暂存目录失败"
  for prov in "$RESOURCES_STAGE"/symtab/*.provenance.json; do
    [ -e "$prov" ] || continue
    rm -f "$prov" || fail "resources-drop" "剔不掉 $(basename "$prov")"
    DROPPED_RESOURCES=$((DROPPED_RESOURCES + 1))
    echo "LOADER_DIST_RESOURCE dropped=$(basename "$prov") reason=no-runtime-reader only-SymtabLookupTest-reads-it-from-repo-tree"
  done
  echo "LOADER_DIST_RESOURCE dropped.count=$DROPPED_RESOURCES rule=symtab-provenance"
  if command -v cygpath >/dev/null 2>&1; then
    resources_native=$(cygpath -w "$RESOURCES_STAGE")
  else
    resources_native=$RESOURCES_STAGE
  fi
  JAR_ARGS+=(-C "$resources_native" .)
fi
jar "${JAR_ARGS[@]}" || fail "jar" "jar 打包失败"
rm -f "$MANIFEST_FILE"
[ -n "$RESOURCES_STAGE" ] && rm -rf "$RESOURCES_STAGE"


# 2. donor 条目：Forge 补丁 donor 的**全部条目按原相对路径**解进上面这只 jar。
#
#    为什么必须进这只 jar：产品消费者 `host/patch/ForgePatchMembers` 用 `Class#getResourceAsStream`
#    按内部名（`dev/unimute/patch/donor/<X>PatchDonor` + `.class`）取字节，并用
#    `META-INF/unimute-patch-donors.properties` 在不在判「本次分发带没带 donor」
#    （`HostPatches#install` 那条 `donors=absent` 分支）。donor 不进 jar，补丁表里那 5 行成员
#    一个都长不出来，产品路径只能一路打 unavailable，而模组撞的是 `NoSuchMethodError`。
#
#    不重命名、不扁平化：键的形态由表定（`Entry.donorClass()`，带 `dev/unimute/patch/donor/` 前缀）。
#    换个位置放就等于换键——「donor 都在、一个都取不到」，而这种失败在 jar 里看不出来。
#
#    冲突即停、不覆盖：入口 jar 里已有同名条目时退出 3。同 FQN 两份定义谁活下来取决于 jar 内顺序，
#    症状落在第一次调用它的模组头上。宁可不发这一份，也不发一份有两个定义的分发。
#
#    哪一份：只认 `scripts/mojang-inputs.tsv` 里 `keep:derive:ForgePatchDonorMain` 那一行，并核 sha256。
#    字节必须与 pin 说的是同一份，否则 jar 里那行 provenance 描述的就不是它。
bundle_donor_entries() {
  local jarfile=$1 path want_sha sha pinned count listing entry existing existing_count index
  pinned=$(awk -F'\t' '$1 ~ /^libs\/patch-donors\/.*\.jar$/ && $4 ~ /^keep:derive:ForgePatchDonorMain$/ {printf "%s\t%s\n", $1, $2}' "$REPO/scripts/mojang-inputs.tsv")
  count=$(printf '%s' "$pinned" | grep -c . || true)
  [ "$count" = "1" ] || fail "donor-manifest" "scripts/mojang-inputs.tsv 里 donor jar 的行数=$count（期望恰好 1），定不了打哪一份"
  path=$(printf '%s' "$pinned" | cut -f1)
  want_sha=$(printf '%s' "$pinned" | cut -f2)
  local donor_jar="$REPO/$path"
  [ -f "$donor_jar" ] || fail "donor-missing" "$path 不在（先跑 scripts/fetch-mojang-inputs.sh 按清单取数）"
  sha=$(sha256sum "$donor_jar" | cut -d' ' -f1)
  [ "$sha" = "$want_sha" ] || fail "donor-pin-mismatch" "$path 实际 sha256=$sha，清单钉的是 $want_sha"

  listing=$(unzip -Z1 "$donor_jar" 2>/dev/null) || fail "donor-list" "读不出 $path 的条目表（unzip -Z1 失败）"
  local -a donor_entries=()
  while IFS= read -r entry; do
    [ -n "$entry" ] || continue
    case "$entry" in
      */) continue ;;
      /*|../*|*/../*) fail "donor-entry-unsafe" "$path 里有越界条目：$entry" ;;
    esac
    donor_entries+=("$entry")
  done <<< "$listing"
  [ "${#donor_entries[@]}" -gt 0 ] || fail "donor-empty" "$path 一个文件条目都没有"

  # provenance 必须跟着进来：它不在，`donorsBundled()` 会说「没带 donor」，装配点照样什么都不装——
  # 条目进了 jar 却没人读，比没进更难查。
  local has_provenance=0
  for entry in "${donor_entries[@]}"; do
    [ "$entry" = "META-INF/unimute-patch-donors.properties" ] && has_provenance=1
  done
  [ "$has_provenance" = 1 ] || fail "donor-no-provenance" "$path 里没有 META-INF/unimute-patch-donors.properties"

  # 解之前先把入口 jar 的条目表列出来逐条比：同名就是两份定义，不是「覆盖一下」。
  existing=$(unzip -Z1 "$jarfile" 2>/dev/null) || fail "entry-list" "读不出 $(basename "$jarfile") 的条目表（unzip -Z1 失败）"
  existing_count=$(printf '%s' "$existing" | grep -c . || true)
  local -a conflicts=()
  for entry in "${donor_entries[@]}"; do
    case $'\n'"$existing"$'\n' in
      *$'\n'"$entry"$'\n'*) conflicts+=("$entry") ;;
    esac
  done
  if [ "${#conflicts[@]}" -gt 0 ]; then
    for entry in "${conflicts[@]}"; do
      echo "  LOADER_DIST_DONOR conflict entry=$entry" >&2
    done
    fail "donor-conflict" "entry=${conflicts[0]} count=${#conflicts[@]} entry-jar-entries=$existing_count"
  fi

  local stage
  stage=$(mktemp -d 2>/dev/null) || fail "donor-stage" "建不出暂存目录（mktemp -d 失败）"
  unzip -q -o "$donor_jar" -d "$stage" >/dev/null 2>&1 \
    || { rm -rf "$stage"; fail "donor-extract" "把 $path 解开到暂存目录失败"; }
  # 每个条目成一组 `-C dir file`：`-C` 只作用在紧跟的那一个文件上，一条 `-C` 后面挂一串名字，
  # 第二个起会按当前目录解析（实测 jar 25.0.1：`-C stage a b` 报 `b: 没找到该文件或目录`、退出 1）。
  # 只加文件条目、不加目录条目：`-C stage .` 会连 `dev/`、`META-INF/` 这些目录项一起写进来，jar 的形态就变了。
  # `jar` 是 Java 工具，不认 Git Bash 的 `/c/...` 与 `/tmp/...`（实测 `IOException: 系统找不到指定的路径`，
  # 抛在 `createTempFileInSameDirectoryAs`）。有 `cygpath` 就换成原生形态，Linux/CI 上没有它，原样用。
  # unzip / sha256sum 两种形态都认，所以只转给 `jar` 的那两个参数。
  local jar_native stage_native
  if command -v cygpath >/dev/null 2>&1; then
    jar_native=$(cygpath -w "$jarfile")
    stage_native=$(cygpath -w "$stage")
  else
    jar_native=$jarfile
    stage_native=$stage
  fi
  local -a jar_args=(--update --file "$jar_native")
  for entry in "${donor_entries[@]}"; do
    jar_args+=(-C "$stage_native" "$entry")
  done
  jar "${jar_args[@]}" || { rm -rf "$stage"; fail "donor-jar" "把 ${#donor_entries[@]} 个 donor 条目写进 $(basename "$jarfile") 失败"; }
  rm -rf "$stage"

  # 回读核对：写完从 jar 里重新列一遍、并读出 provenance。「jar --update 说自己成功了」不算数——
  # 今天已经踩过两次「产物说成功、读它的那一方一个字节没变」。
  local after missing=0
  after=$(unzip -Z1 "$jarfile" 2>/dev/null) || fail "donor-readback" "写完读不回 $(basename "$jarfile") 的条目表"
  for entry in "${donor_entries[@]}"; do
    case $'\n'"$after"$'\n' in
      *$'\n'"$entry"$'\n'*) : ;;
      *) echo "  LOADER_DIST_DONOR missing entry=$entry" >&2; missing=$((missing + 1)) ;;
    esac
  done
  [ "$missing" -eq 0 ] || fail "donor-readback" "写进去之后从入口 jar 读不回 $missing 个条目"

  local prov prov_keys
  prov=$(unzip -p "$jarfile" META-INF/unimute-patch-donors.properties 2>/dev/null | tr -d '\r') \
    || fail "donor-provenance" "入口 jar 里的 provenance 读不出来"
  prov_keys=$(printf '%s\n' "$prov" | grep -E '^(rows|complete|missing)=' | paste -sd, -)
  [ -n "$prov_keys" ] || fail "donor-provenance" "入口 jar 里的 provenance 读不到 rows/complete/missing：$(printf '%s' "$prov" | tr '\n' ' ')"

  echo "LOADER_DIST_DONOR entries=${#donor_entries[@]} entry-jar-entries.before=$existing_count conflicts=0 donor=$(basename "$path") donor.sha256=$sha provenance=$prov_keys"
  index=0
  for entry in "${donor_entries[@]}"; do
    index=$((index + 1))
    echo "  LOADER_DIST_DONOR entry=$index/${#donor_entries[@]} path=$entry"
  done
}
bundle_donor_entries "$OUT/unimute-loader.jar"

# 3. 运行时依赖：拿 gradle 已经解析好的那条 classpath，逐个拷进 lib/。
#    不猜构件集合（写死一定漏，漏了的表现是运行期 NoClassDefFoundError）。
RAW_STDOUT=$(./gradlew -q --no-daemon printRuntimeClasspath 2>/dev/null)
[ -n "${RAW_STDOUT// /}" ] || fail "classpath" "printRuntimeClasspath 没给出任何东西"
# 取**最长的一行**而不是 `tail -n1`：classpath 一旦被折行，最后一行只是尾巴，前面那些条目会静默消失，
# 而少了的一件要等到运行期 NoClassDefFoundError 才暴露（实测同一 job 内两条链给出的条目数不同：
# 一条 9、一条 10，差的正是 mixin-0.8.5）。行数一并打出来，折行就不再是猜的。
RAW_LINES=$(printf '%s
' "$RAW_STDOUT" | wc -l | tr -d ' ')
RAW_CP=$(printf '%s
' "$RAW_STDOUT" | awk '{ if (length($0) > length(best)) best = $0 } END { print best }')
# classpath 的分隔符跟着**平台**走：Windows 上是 ';'（路径里的 ':' 是盘符，不是分隔符），其它平台是 ':'。
# 原来无条件 `tr ';' ':'; tr ':' '\n'`，在 Windows 上会把 `C:\…` 劈成 `C` 与 `\…` 两条不存在的条目——
# 那台机器上这个脚本从第一天起就不可能跑通，而失败会报成「classpath 里的条目既不是文件也不是目录」。
case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*) CP_SEP=';' ;;
  *) CP_SEP=':' ;;
esac
RAW_ENTRIES=()
while IFS= read -r entry; do
  [ -n "$entry" ] && RAW_ENTRIES+=("$entry")
done < <(printf '%s' "$RAW_CP" | tr "$CP_SEP" '\n')

# 把「gradle 解析出了什么」原样打出来：缺一件依赖时，第一个要回答的问题是**清单里到底有没有它**，
# 只看 `deps=9` 那个数分不清「解析结果里就没有」和「有但没拷进来」。
echo "LOADER_DIST_CP raw=${#RAW_ENTRIES[@]} stdout-lines=$RAW_LINES"
for index in "${!RAW_ENTRIES[@]}"; do
  kind=file
  [ -d "${RAW_ENTRIES[$index]}" ] && kind=dir
  echo "  LOADER_DIST_CP entry=$((index + 1))/${#RAW_ENTRIES[@]} kind=$kind value=${RAW_ENTRIES[$index]}"
done

copied=0
skipped_dirs=0
COPIED_NAMES=()
for entry in ${RAW_ENTRIES[@]+"${RAW_ENTRIES[@]}"}; do
  # `printRuntimeClasspath` 的头一项是我们自己的 `build/classes/java/main`（目录）——那些类已经在
  # `unimute-loader.jar` 里了，目录不进 `lib/`。这里只许跳过**目录**：真正缺文件仍按 classpath-entry 失败。
  if [ -d "$entry" ]; then
    skipped_dirs=$((skipped_dirs + 1))
    continue
  fi
  [ -f "$entry" ] || fail "classpath-entry" "classpath 里的 $entry 既不是文件也不是目录"
  cp "$entry" "$OUT/lib/" || fail "copy" "拷 $entry 失败"
  COPIED_NAMES+=("$(basename "$entry")")
  copied=$((copied + 1))
done
[ "$copied" -gt 0 ] || fail "classpath" "从 printRuntimeClasspath 里一个依赖都没拷到"
echo "LOADER_DIST_DEPS copied=$copied skipped_dirs=$skipped_dirs names=$(printf '%s\n' ${COPIED_NAMES[@]+"${COPIED_NAMES[@]}"} | sort | paste -sd, -)"

# 4. classpath.txt：每行一个路径，第一行是 jar 自己。路径相对 dist 目录，粘到哪儿都一致。
{
  echo "unimute-loader.jar"
  for lib in "$OUT"/lib/*.jar; do
    echo "lib/$(basename "$lib")"
  done
} > "$OUT/classpath.txt"

# 5. 映射表按**内容**寻址：文件名自带 sha8，清单里再写一遍完整 sha256。
cp "$MAPS" "$OUT/" || fail "copy-mappings" "拷 $MAPS 失败"
MAP_NAME=$(basename "$MAPS")
MAP_SHA=$(sha256sum "$OUT/$MAP_NAME" | cut -d' ' -f1)
printf '%s  %s\n' "$MAP_SHA" "$MAP_NAME" > "$OUT/mappings-sha256.txt"

# 与 `scripts/mojang-inputs.tsv` 里钉的那一行对齐：两处说的不是同一份，就别发出去。
PINNED=$(awk -F'\t' -v want="libs/maps/$MAP_NAME" '$1 == want {print $2}' "$REPO/scripts/mojang-inputs.tsv")
[ -n "$PINNED" ] || fail "not-pinned" "scripts/mojang-inputs.tsv 里没有 libs/maps/$MAP_NAME 这一行"
[ "$PINNED" = "$MAP_SHA" ] || fail "pin-mismatch" "$MAP_NAME 的实际 sha256=$MAP_SHA，清单钉的是 $PINNED"

# 6. README：三行，第一行是「先取数」。
cat > "$OUT/README.txt" <<'README'
先用 `bash scripts/fetch-mojang-inputs.sh --require 1.20.1/mojmap` 取 Mojang 输入：版本表与客户端字节都已移出版本控制，不先取数会红在「找不到表」，那个红看起来像加载器坏了，其实只是缺输入。
判一件制品：`java -cp "unimute-loader.jar:lib/*" dev.unimute.host.LoaderMain --mappings <本目录的绝对路径>/official-mojmap-intermediary-<sha8>.tiny <1.20.1 的 client.jar 绝对路径> <模组 jar 绝对路径>`（默认只判不装载；`--run` 才真执行；`--dump-unmapped` 落逐条未承载声明）。**映射表与制品的路径一律给绝对路径**：经 `BootMain` 启动时子 JVM 的工作目录是 gameDir，相对路径会在那里解析，报出来是 `MAPPINGS_UNREADABLE`——那不是缺表，是路径没解析对。
判决与退出码：stdout 首行 `PASS` 或 `REFUSED`，其下逐条 `kind/code/clause/subject/detail`，末行是四桶与 `total`；退出码 0 = 计划通过、1 = 拒绝加载、2 = 参数错、3 = 加载器自身崩溃（stderr 有 `ERROR` 行）——**stdout 里没有判决行就是没跑起来，不是被拒绝**。
README

# 7. 构建戳：写进 jar 根目录的 `unimute-build.properties`，`BuildStamp` 从那里读（与
#    `scripts/entry-jar.sh` 写的是同一个资源名与同一套键）。不写的话启动日志只能报
#    `UNIMUTE_BUILD build=unknown source=absent`——那对第三方构建是诚实的降级，但**我们自己打出来的
#    产物不该落进那一档**：两个相隔若干提交的 dist 会长得一模一样，谁都无法回答「你看的是哪一版」。
#
#    取法用子 shell 里的 `cd`，不用 `git -C "$REPO"`：REPO 是 Git Bash 的 /c/… 形态，Windows 版 git
#    接 `-C /c/…` 会直接退出（实测：戳变成 unknown），那种静默失配正是构建戳要消灭的东西。
git_field() { ( cd "$REPO" && git "$@" 2>/dev/null ); }
BUILD_SHA=$(git_field rev-parse --short=8 HEAD || true)
BUILD_TIME=$(date -u +%Y-%m-%dT%H:%M:%SZ)
BUILD_TREE=$(git_field symbolic-ref --short -q HEAD || true)
[ -n "${BUILD_SHA:-}" ] || BUILD_SHA=unknown
[ -n "${BUILD_TREE:-}" ] || BUILD_TREE=detached
# 打包集合的身份：拷进来的 jar 文件名集合的指纹（同一个 sha 两次构建，库集合不同就不同）。
LIBS_ID=$(printf '%s\n' "${COPIED_NAMES[@]}" | sort | sha256sum | cut -c1-12)
[ -n "${LIBS_ID:-}" ] || fail "build-stamp" "库集合指纹算不出来（sha256sum 没输出），戳里那一行不能空着"
STAMP_STAGE=$(mktemp -d)
trap 'rm -rf "$STAMP_STAGE"' EXIT INT TERM
{
  printf 'sha=%s\n' "$BUILD_SHA"
  printf 'time=%s\n' "$BUILD_TIME"
  printf 'tree=%s\n' "$BUILD_TREE"
  printf 'libs=%s id=%s\n' "$copied" "$LIBS_ID"
} > "$STAMP_STAGE/unimute-build.properties"
jar --update --file "$OUT/unimute-loader.jar" --date=2026-01-01T00:00:00Z \
  -C "$STAMP_STAGE" unimute-build.properties || fail "build-stamp" "把构建戳写进 unimute-loader.jar 失败"
# 回读核对：写进去的东西要从**读者那一侧**看得见，不信「jar --update 成功了」这句自述。
STAMP_BACK=$(unzip -p "$OUT/unimute-loader.jar" unimute-build.properties 2>/dev/null | tr '\n' ' ')
case "$STAMP_BACK" in
  *"sha=$BUILD_SHA"*) : ;;
  *) fail "build-stamp-readback" "jar 里读回来的戳不是刚写的那份: ${STAMP_BACK:-<空>}" ;;
esac
echo "LOADER_DIST_BUILD sha=$BUILD_SHA time=$BUILD_TIME tree=$BUILD_TREE libs=$copied libs.id=$LIBS_ID"

# 6b. 人读码表：从 `docs/refusal-codes.json` 渲染 `REFUSAL-CODES.md` 并发进发行包根目录。
#     确定性：渲染器按码排序、不写时间戳与绝对路径，同一份 json 给出同一份字节；
#     首屏那一行同时给出源 json 的 sha256 与 Implementation-Version（取不到就写「未知」，不省略）。
REFUSAL_JSON=$REPO/docs/refusal-codes.json
[ -f "$REFUSAL_JSON" ] || fail "refusal-codes" "$REFUSAL_JSON 不存在（人读码表没有来源，不许跳过）"
cp "$REFUSAL_JSON" "$OUT/refusal-codes.json" || fail "refusal-codes" "拷 refusal-codes.json 进 $OUT 失败"
PY_BIN=$(command -v python3 || command -v python || true)
[ -n "$PY_BIN" ] || fail "refusal-codes" "找不到 python3/python：渲染器跑不起来，发行包里就没有人读码表"
if command -v cygpath >/dev/null 2>&1; then
  refusal_json_native=$(cygpath -w "$OUT/refusal-codes.json")
  refusal_out_native=$(cygpath -w "$OUT/REFUSAL-CODES.md")
else
  refusal_json_native=$OUT/refusal-codes.json
  refusal_out_native=$OUT/REFUSAL-CODES.md
fi
REFUSAL_LINE=$("$PY_BIN" "$REPO/scripts/render-refusal-codes.py" --json "$refusal_json_native"     --out "$refusal_out_native" --version "$VERSION") || fail "refusal-codes" "渲染 REFUSAL-CODES.md 失败"
echo "LOADER_DIST_REFUSAL_CODES $REFUSAL_LINE"
[ -s "$OUT/REFUSAL-CODES.md" ] || fail "refusal-codes-readback" "渲染后的 REFUSAL-CODES.md 是空的"

# 7b. 自证版本：玩家拿到的 jar 必须能自己说出「我是哪一版、给哪个 MC、哪个加载器」。
#     版本串来自 build.gradle 那一行（上面已解析），这里只把它写进两处：manifest 与 jar 内
#     `META-INF/unimute-shim.json`。两处都从同一个 $VERSION 渲染，**不各写一份**。
SHIM_STAGE=$(mktemp -d 2>/dev/null) || fail "shim-stage" "建不出自证文件暂存目录（mktemp 失败）"
mkdir -p "$SHIM_STAGE/META-INF" || { rm -rf "$SHIM_STAGE"; fail "shim-stage" "建 META-INF 目录失败"; }
printf '{"loader":"unimute","version":"%s","mc_version":"%s"}\n' "$VERSION" "$MC_VERSION" \
  > "$SHIM_STAGE/META-INF/unimute-shim.json"
if command -v cygpath >/dev/null 2>&1; then
  shim_stage_native=$(cygpath -w "$SHIM_STAGE")
  shim_jar_native=$(cygpath -w "$OUT/unimute-loader.jar")
else
  shim_stage_native=$SHIM_STAGE
  shim_jar_native=$OUT/unimute-loader.jar
fi
jar --update --file "$shim_jar_native" --date=2026-01-01T00:00:00Z \
  -C "$shim_stage_native" META-INF/unimute-shim.json \
  || { rm -rf "$SHIM_STAGE"; fail "shim-write" "把 META-INF/unimute-shim.json 写进 unimute-loader.jar 失败"; }
# 回读核对：从读者那一侧把两处都读回来，manifest 与 json 说的必须是同一个版本。
SHIM_BACK=$(unzip -p "$OUT/unimute-loader.jar" META-INF/unimute-shim.json 2>/dev/null | tr -d '\r\n')
MANIFEST_BACK=$(unzip -p "$OUT/unimute-loader.jar" META-INF/MANIFEST.MF 2>/dev/null | tr -d '\r')
case "$SHIM_BACK" in
  *"\"version\":\"$VERSION\""*"\"mc_version\":\"$MC_VERSION\""*) : ;;
  *) rm -rf "$SHIM_STAGE"; fail "shim-readback" "jar 里的 unimute-shim.json 不是刚写的那份: ${SHIM_BACK:-<空>}" ;;
esac
case "$MANIFEST_BACK" in
  *"Implementation-Version: $VERSION"*) : ;;
  *) rm -rf "$SHIM_STAGE"; fail "manifest-version" "manifest 里没有 Implementation-Version: $VERSION（读回来的是: ${MANIFEST_BACK:-<空>}）" ;;
esac
rm -rf "$SHIM_STAGE"
echo "LOADER_DIST_SELF version=$VERSION mc_version=$MC_VERSION loader=unimute manifest=present shim.json=present"

# 8. 映射表进 jar：资源路径 `META-INF/unimute/maps/`（读取顺序与 L2b 对齐：classpath 资源优先 →
#    文件系统（开发期）→ 都没有则带码出声）。发行物里没有 `libs/maps` 这个目录，从 CWD 往上找的那条路
#    在那里永远空，症状是「所有 Forge 制品的 mixin 引用集体失效、日志干干净净」——那正是这一步的理由。
#    逐份记 sha256 与字节数写进 jar 内 `META-INF/unimute-maps.properties`（每份一行 `map.<文件名>=<sha256> <字节>`），
#    让消费方自证是哪一版；与 `scripts/mojang-inputs.tsv` 钉的那一行不一致就不许发出去。
MAP_RES_DIR="META-INF/unimute/maps"
MAPS_DIR=$(dirname "$MAPS")
MAP_STAGE=$(mktemp -d 2>/dev/null) || fail "maps-stage" "建不出映射表暂存目录（mktemp -d 失败）"
mkdir -p "$MAP_STAGE/$MAP_RES_DIR" || { rm -rf "$MAP_STAGE"; fail "maps-stage" "建 $MAP_RES_DIR 失败"; }
map_names=()
map_shas=()
map_total=0
map_props=()
for src in "$MAPS_DIR"/*.tiny "$MAPS_DIR"/*.tsrg; do
  [ -e "$src" ] || continue
  map_name=$(basename "$src")
  # `official-srg-*.tiny` 承载 official(obf) → srg，而 1.20.1 产品路径里没有 obf 命名空间
  # （模组字节是 mojmap 类名 + SRG 成员名），全仓零读取点：4 MB 死重量。跳过要出声，不许静默少一份。
  case "$map_name" in
    official-srg-*) echo "LOADER_DIST_MAPS skipped=unused-lane file=$map_name reason=no-obf-namespace-in-1.20.1"; continue ;;
    # `mojmap-intermediary-*` 全仓零运行期读者：成员投影走 `mojmap-srg` + `srg-intermediary` 两表合成链
    # （`convert/SrgMapping`），唯一提到它的 `host/CompileView` 是构建期 CLI 且读文件系统。6 MB 死重量。
    mojmap-intermediary-*) echo "LOADER_DIST_MAPS skipped=no-runtime-reader file=$map_name reason=projection-uses-mojmap-srg-and-srg-intermediary"; continue ;;
  esac
  cp "$src" "$MAP_STAGE/$MAP_RES_DIR/$map_name" || { rm -rf "$MAP_STAGE"; fail "maps-copy" "拷 $map_name 进暂存目录失败"; }
  map_sha=$(sha256sum "$MAP_STAGE/$MAP_RES_DIR/$map_name" | cut -d' ' -f1)
  map_bytes=$(wc -c < "$MAP_STAGE/$MAP_RES_DIR/$map_name" | tr -d ' ')
  [ -n "$map_sha" ] || { rm -rf "$MAP_STAGE"; fail "maps-sha" "$map_name 算不出 sha256"; }
  # 与 `scripts/mojang-inputs.tsv` 对齐：这两处说的不是同一份，就别发出去。
  map_pin=$(awk -F'\t' -v want="libs/maps/$map_name" '$1 == want {print $2" "$3}' "$REPO/scripts/mojang-inputs.tsv")
  [ -n "$map_pin" ] || { rm -rf "$MAP_STAGE"; fail "maps-unpinned" "scripts/mojang-inputs.tsv 里没有 libs/maps/$map_name 这一行"; }
  [ "$map_pin" = "$map_sha $map_bytes" ] || { rm -rf "$MAP_STAGE"; fail "maps-pin-mismatch" "$map_name 实际 sha256=$map_sha bytes=$map_bytes，清单钉的是 $map_pin"; }
  map_names+=("$map_name")
  map_shas+=("$map_sha")
  map_props+=("map.$map_name=$map_sha $map_bytes")
  map_total=$((map_total + map_bytes))
  echo "LOADER_DIST_MAPS file=$map_name sha256=$map_sha bytes=$map_bytes"
done
[ "${#map_names[@]}" -gt 0 ] || { rm -rf "$MAP_STAGE"; fail "maps-empty" "libs/maps 下没有任何 .tiny/.tsrg 可打"; }
{
  printf 'dir=%s/\n' "$MAP_RES_DIR"
  printf 'count=%s\n' "${#map_names[@]}"
  printf 'total.bytes=%s\n' "$map_total"
  printf '%s\n' "${map_props[@]}"
} > "$MAP_STAGE/META-INF/unimute-maps.properties"
# 条目按 `-C 目录 文件` 一组一组给：jar 25.0.1 把一条 `-C` 后面的第二个名字按当前目录解析（实测报「没找到」）。
# 交给 jar 之前换成原生路径：`jar` 是 Java 工具，不认 Git Bash 的 /c/… 与 /tmp/…（实测报「没有这个文件或目录」）。
if command -v cygpath >/dev/null 2>&1; then
  map_stage_native=$(cygpath -w "$MAP_STAGE")
  map_jar_native=$(cygpath -w "$OUT/unimute-loader.jar")
else
  map_stage_native=$MAP_STAGE
  map_jar_native=$OUT/unimute-loader.jar
fi
map_args=(-C "$map_stage_native" META-INF/unimute-maps.properties)
for map_name in "${map_names[@]}"; do
  map_args+=(-C "$map_stage_native" "$MAP_RES_DIR/$map_name")
done
jar --update --file "$map_jar_native" --date=2026-01-01T00:00:00Z "${map_args[@]}" \
  || { rm -rf "$MAP_STAGE"; fail "maps-update" "把映射表写进 unimute-loader.jar 失败"; }
# 回读核对：从读者那一侧重新解出每份、重算 sha256，不信「jar --update 成功了」这句自述。
for map_i in "${!map_names[@]}"; do
  map_back=$(unzip -p "$OUT/unimute-loader.jar" "$MAP_RES_DIR/${map_names[$map_i]}" 2>/dev/null | sha256sum | cut -d' ' -f1)
  [ "$map_back" = "${map_shas[$map_i]}" ] || { rm -rf "$MAP_STAGE"; fail "maps-readback" "${map_names[$map_i]} 从 jar 里读回来的 sha256=${map_back:-<空>}，写进去的是 ${map_shas[$map_i]}"; }
done
map_props_back=$(unzip -p "$OUT/unimute-loader.jar" META-INF/unimute-maps.properties 2>/dev/null | grep -c '^map\.')
[ "$map_props_back" = "${#map_names[@]}" ] || { rm -rf "$MAP_STAGE"; fail "maps-readback" "jar 里的 META-INF/unimute-maps.properties 有 $map_props_back 行 map. 条目，应为 ${#map_names[@]}"; }
# 收尾自证：从成品 jar 读回清单本身，把 dir / count / total.bytes 与刚才算出的对照，并印一行——
# 「表在、几份、多大」以后由 dist 自己回答，不用回看构建日志，也不用猜。
manifest_props=$(unzip -p "$OUT/unimute-loader.jar" META-INF/unimute-maps.properties 2>/dev/null)
manifest_dir=$(printf '%s\n' "$manifest_props" | awk -F= '$1 == "dir" {print $2}')
manifest_count=$(printf '%s\n' "$manifest_props" | awk -F= '$1 == "count" {print $2}')
manifest_bytes=$(printf '%s\n' "$manifest_props" | awk -F= '$1 == "total.bytes" {print $2}')
[ "$manifest_count" = "${#map_names[@]}" ] || { rm -rf "$MAP_STAGE"; fail "maps-manifest" "jar 内清单 count=${manifest_count:-<空>}，实际打进 ${#map_names[@]} 份"; }
[ "$manifest_bytes" = "$map_total" ] || { rm -rf "$MAP_STAGE"; fail "maps-manifest" "jar 内清单 total.bytes=${manifest_bytes:-<空>}，实际 $map_total"; }
[ "$manifest_dir" = "$MAP_RES_DIR/" ] || { rm -rf "$MAP_STAGE"; fail "maps-manifest" "jar 内清单 dir=${manifest_dir:-<空>}，约定是 $MAP_RES_DIR/"; }
echo "LOADER_DIST_MAPS_MANIFEST dir=$manifest_dir count=$manifest_count total.bytes=$manifest_bytes files=$(unzip -l "$OUT/unimute-loader.jar" 2>/dev/null | grep -c "$MAP_RES_DIR/")"

echo "LOADER_DIST_MAPS_BUNDLE dir=$MAP_RES_DIR/ count=${#map_names[@]} bytes=$map_total"

echo "LOADER_DIST ok out=$OUT jar=$(sha256sum "$OUT/unimute-loader.jar" | cut -d' ' -f1) deps=$copied skipped_dirs=$skipped_dirs mappings=$MAP_NAME mappings.sha256=$MAP_SHA classpath.entries=$((copied + 1))"
