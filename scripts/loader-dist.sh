#!/usr/bin/env bash
# 打一份**可分发但不装载**的加载器：IDE 那边要「对一件制品拿到判决」，却不想先装一遍。
#
# 产出（`build/loader-dist/`，CI 里作为 artifact `loader-dist` 上传）：
#   unimute-loader.jar     可执行，主类 `dev.unimute.host.LoaderMain`
#   classpath.txt          一条命令能直接用的完整 classpath，**每行一个路径**（数据，不是脚本）
#   lib/*.jar              宿主运行时依赖（jackson / asm / tiny-remapper / mapping-io 等）
#   mojmap-intermediary-<sha8>.tiny   `--mappings` 用的映射表（官方名 → intermediary）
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
MAPS=$(ls "$REPO"/libs/maps/mojmap-intermediary-*.tiny 2>/dev/null | head -n1)

fail() { echo "LOADER_DIST_FAILED kind=$1 $2" >&2; exit 3; }

[ -d "$CLASSES/dev/unimute" ] || fail "no-classes" "先编译：$CLASSES 下没有 dev/unimute"
[ -n "$MAPS" ] || fail "no-mappings" "libs/maps 下没有 mojmap-intermediary-*.tiny（先跑 scripts/fetch-mojang-inputs.sh 或确认它仍被跟踪）"

rm -rf "$OUT"
mkdir -p "$OUT/lib"

# 1. 我们的类 + 资源，主类固定 LoaderMain。`jar` 是 JDK 自带工具，不引入任何插件。
JAR_ARGS=(--create --file "$OUT/unimute-loader.jar" --main-class dev.unimute.host.LoaderMain)
JAR_ARGS+=(-C "$CLASSES" .)
if [ -d "$RESOURCES" ]; then
  JAR_ARGS+=(-C "$RESOURCES" .)
fi
jar "${JAR_ARGS[@]}" || fail "jar" "jar 打包失败"

# 2. 运行时依赖：拿 gradle 已经解析好的那条 classpath，逐个拷进 lib/。
#    不猜构件集合（写死一定漏，漏了的表现是运行期 NoClassDefFoundError）。
RAW_CP=$(./gradlew -q --no-daemon printRuntimeClasspath 2>/dev/null | tail -n1)
[ -n "$RAW_CP" ] || fail "classpath" "printRuntimeClasspath 没给出任何东西"
copied=0
skipped_dirs=0
while IFS= read -r entry; do
  [ -n "$entry" ] || continue
  # `printRuntimeClasspath` 的头一项是我们自己的 `build/classes/java/main`（目录）——那些类已经在
  # `unimute-loader.jar` 里了，目录不进 `lib/`。这里只许跳过**目录**：真正缺文件仍按 classpath-entry 失败。
  if [ -d "$entry" ]; then
    skipped_dirs=$((skipped_dirs + 1))
    continue
  fi
  [ -f "$entry" ] || fail "classpath-entry" "classpath 里的 $entry 既不是文件也不是目录"
  cp "$entry" "$OUT/lib/" || fail "copy" "拷 $entry 失败"
  copied=$((copied + 1))
done < <(printf '%s' "$RAW_CP" | tr ';' ':' | tr ':' '\n')
[ "$copied" -gt 0 ] || fail "classpath" "从 printRuntimeClasspath 里一个依赖都没拷到"

# 3. classpath.txt：每行一个路径，第一行是 jar 自己。路径相对 dist 目录，粘到哪儿都一致。
{
  echo "unimute-loader.jar"
  for lib in "$OUT"/lib/*.jar; do
    echo "lib/$(basename "$lib")"
  done
} > "$OUT/classpath.txt"

# 4. 映射表按**内容**寻址：文件名自带 sha8，清单里再写一遍完整 sha256。
cp "$MAPS" "$OUT/" || fail "copy-mappings" "拷 $MAPS 失败"
MAP_NAME=$(basename "$MAPS")
MAP_SHA=$(sha256sum "$OUT/$MAP_NAME" | cut -d' ' -f1)
printf '%s  %s\n' "$MAP_SHA" "$MAP_NAME" > "$OUT/mappings-sha256.txt"

# 与 `scripts/mojang-inputs.tsv` 里钉的那一行对齐：两处说的不是同一份，就别发出去。
PINNED=$(awk -F'\t' -v want="libs/maps/$MAP_NAME" '$1 == want {print $2}' "$REPO/scripts/mojang-inputs.tsv")
[ -n "$PINNED" ] || fail "not-pinned" "scripts/mojang-inputs.tsv 里没有 libs/maps/$MAP_NAME 这一行"
[ "$PINNED" = "$MAP_SHA" ] || fail "pin-mismatch" "$MAP_NAME 的实际 sha256=$MAP_SHA，清单钉的是 $PINNED"

# 5. README：三行，第一行是「先取数」。
cat > "$OUT/README.txt" <<'README'
先用 `bash scripts/fetch-mojang-inputs.sh --require 1.20.1/mojmap` 取 Mojang 输入：版本表与客户端字节都已移出版本控制，不先取数会红在「找不到表」，那个红看起来像加载器坏了，其实只是缺输入。
判一件制品：`java -cp "unimute-loader.jar:lib/*" dev.unimute.host.LoaderMain --mappings mojmap-intermediary-<sha8>.tiny <1.20.1 的 client.jar> <模组 jar>…`（默认只判不装载；`--run` 才真执行；`--dump-unmapped` 落逐条未承载声明）。
判决与退出码：stdout 首行 `PASS` 或 `REFUSED`，其下逐条 `kind/code/clause/subject/detail`，末行是四桶与 `total`；退出码 0 = 计划通过、1 = 拒绝加载、2 = 参数错、3 = 加载器自身崩溃（stderr 有 `ERROR` 行）——**stdout 里没有判决行就是没跑起来，不是被拒绝**。
README

echo "LOADER_DIST ok out=$OUT jar=$(sha256sum "$OUT/unimute-loader.jar" | cut -d' ' -f1) deps=$copied skipped_dirs=$skipped_dirs mappings=$MAP_NAME mappings.sha256=$MAP_SHA classpath.entries=$((copied + 1))"
