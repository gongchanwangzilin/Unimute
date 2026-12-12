# `loader-dist` 的验证清单（一次跑通的形状）

这份文件只做一件事：把「拿到 artifact 之后怎么证明它真能判」写成可以照抄的清单。
`#104` 上那两步（`Loader distribution` / `Smoke`）目前红在一个 shell 语义上，修法两行，
等 bug 队列清空再贴；这一页保证到时候**一次就能跑通，不占额外的 CI 轮次**。

## 判据（先写死，免得事后争）

1. **一个 smoke 步骤至少要打出一行真实调用的原文**：`judge-exit=<码>` 与判决首行（`PASS` 或 `REFUSED`）。
   **只打 artifact 的 sha256 不算验过**——sha 证明「文件是这一份」，不证明「它能判」。
2. **`stdout` 里没有判决行 = 没跑起来**，不是「被拒绝」。见到统一的 `exit=1` 而没有判决行，先去查命令行。
3. 判决行落在 **stdout**（`REFUSED` 的逐条 `kind/code/clause/subject/detail` 也在 stdout），stderr 只有诊断。

## 三个「本来就该非零」的退出码

步骤 shell 是 `bash -e`，把这类调用直接写在 `run:` 里会让步骤**在预期处失败**：

| 调用 | 期望退出码 | 意思 |
| --- | --- | --- |
| `java … LoaderMain`（无参数） | `2` | 用法错——用它证明 jar 起得来 |
| `java … LoaderMain <正常制品>` 但被拒 | `1` | 拒绝加载（判决行在 stdout） |
| `java … LoaderMain <畸形制品>` | `1` 或 `3` | 拒绝 / 加载器自身崩溃（`3` 时 stderr 有 `ERROR` 行） |

写法规矩：**把退出码当数据读**，不让它当步骤结果。

```bash
set +e
java -cp "$CP" dev.unimute.host.LoaderMain > /tmp/usage.txt 2>&1
rc=$?
set -e
echo "usage-exit=$rc (期望 2 = 用法错)"
```

## 一次真实判决（照抄）

语料固定在 `scripts/corpus-1201.tsv` 里，这一件尺寸最小、跑得最快：

```
solmaid-1.1.1-1.20.1.jar  sha256=c18ab0f98595c8a5ce425f0cfe48b91091b36d99abcf1123b64c33f14d48aade  108783 字节
```

`libs/maps/mojmap-intermediary-<sha8>.tiny` 与 `classpath.txt` 都在 `loader-dist/` 里：

```bash
cd build/loader-dist
CP=$(paste -sd: classpath.txt)                       # 数据文件，不是脚本：每行一个路径
MAP=$(cut -d' ' -f3 mappings-sha256.txt)             # `sha  name` 的第二列后面那个
ARTIFACT="$UNIMUTE_MC_CORPUS_1_20_1/solmaid-1.1.1-1.20.1.jar"

set +e
java -cp "$CP" dev.unimute.host.LoaderMain \
  --mappings "$MAP" \
  ../../build/mojang-inputs/artifacts/1.20.1/client.jar \
  "$ARTIFACT" | tee /tmp/judge.txt
code=${PIPESTATUS[0]}
set -e
echo "judge-exit=$code"
echo "first-line=$(head -n1 /tmp/judge.txt)"

head -n1 /tmp/judge.txt | grep -qE '^(PASS|REFUSED)' \
  || { echo "LOADER_DIST_FAILED kind=no-verdict-line exit=$code"; exit 3; }
```

`client.jar` 来自 `scripts/fetch-mojang-inputs.sh --require 1.20.1/mojmap`（同一次取数会落到
`build/mojang-inputs/artifacts/1.20.1/`）。**不先取数会红在「找不到表」，那个红看起来像加载器坏了。**

## 路径一律给绝对路径

`--mappings`、客户端 jar、模组 jar 三处的路径都写**绝对**路径。经 `BootMain` 启动时子 JVM 的工作目录是
gameDir（不是你现在这个 shell 的 cwd），相对路径会在那边解析，于是报 `MAPPINGS_UNREADABLE`——
**那不是缺表，是路径没解析对**（实测：`Dunimute.mappings=loader-dist2\mojmap-intermediary-a577a487.tiny，但这个文件读不到`）。

## 想连 `--dump-unmapped` 一起验（判决之外的唯一用途）

```bash
java -cp "$CP" dev.unimute.host.LoaderMain --dump-unmapped /tmp/unmapped.tsv \
  --mappings "$MAP" ../../build/mojang-inputs/artifacts/1.20.1/client.jar "$ARTIFACT"
# 判据：/tmp/unmapped.tsv 存在（可以是空表：那代表这一件没有未承载声明），
# 且判决与退出码与不传 --dump-unmapped 时一致 —— 它不改变判决，只多写一份台账。
```

## 打包本身的自证（这三条要在同一行里）

```
LOADER_DIST ok … jar=<sha256> deps=N skipped_dirs=N mappings=<文件名> mappings.sha256=<内容 sha> classpath.entries=N+1
```

- `jar=` 是 `unimute-loader.jar` 的 sha256（`META-INF/MANIFEST.MF` 里 `Main-Class: dev.unimute.host.LoaderMain`）；
- `mappings.sha256=` 必须等于 `scripts/mojang-inputs.tsv` 里 `libs/maps/<文件名>` 那一行的 sha256（脚本里是硬断言，
  不等就 `LOADER_DIST_FAILED kind=pin-mismatch`）；
- `skipped_dirs=` 是 `printRuntimeClasspath` 里的目录项（我们自己的 `build/classes/java/main` 等）：
  **目录是合法的 classpath 项**，跳过它不等于「缺依赖」；真缺文件仍按 `kind=classpath-entry` 失败。

补三条自证（2026-12-04 M1 取证后加，都是「读的那一方看得见」才算数）：

```
LOADER_DIST_CP raw=N
  LOADER_DIST_CP entry=<i>/<N> kind=file|dir value=<路径>      # gradle 解析出来的原始清单，逐条
LOADER_DIST_DEPS copied=N skipped_dirs=N names=a.jar,b.jar
LOADER_DIST_BUILD sha=<短 sha> time=<UTC> tree=<分支> libs=N libs.id=<指纹>
```

- `LOADER_DIST_CP` 是**原始清单**：缺依赖时第一个要回答的是「解析结果里到底有没有那一件」。
  `deps=` 只是个和，`copied=N` 与 `raw=N` 对不上时，逐条那几行能直接指出少了谁。
  来源是 `sourceSets.main.runtimeClasspath`（反推），**不是手写清单**——手写清单一定会漏。
- `LOADER_DIST_BUILD` 是构建戳，同时写进 jar 根的 `unimute-build.properties`（脚本会回读核对）。
  启动日志里的 `UNIMUTE_BUILD source=entry-jar` 说明这一版知道自己是谁；`source=absent` 只该出现在
  第三方构建或直接跑 `classes` 目录时。
- 父进程的 classpath 由**子 JVM 照抄**（`java.class.path`；只有单一 jar 时回退读清单 `Class-Path`），
  启动日志里对应 `UNIMUTE_CHILD_CP entries=N first=… source=java.class.path inherited=N skipped=0 reasons:none`，
  其下逐条 `entry=<i>/<N> path=…`。**这一行就是「dist 里的 lib 有没有真的进到游戏 JVM」的判据**：
  `inherited=` 与 `lib/` 里的件数对不上，先看它，不要去猜。

## 「dist 里有什么」的两条决定性读数（2026-12-04，mixin 那条悬案的判据）

```
unzip -l unimute-loader.jar | grep -c 'org/spongepowered/asm/'                     # → 106
unzip -l unimute-loader.jar | grep -c 'mixin/transformer/MixinTransformer.class'   # → 0
unzip -p unimute-loader.jar META-INF/MANIFEST.MF | grep -i class-path              # → 空（没有 Class-Path）
```

读法（**两个数必须一起看**，单看第一个会得出相反的结论）：

- 第一行的 106 条是**我们自己的机械移植垫片**（`src/main/java/org/spongepowered/asm/**`：
  注解、`CallbackInfo`、`struct/**`、`transformer/ext/**`），**不是上游注入引擎**；
- 第二行是引擎专有类：**0**——`dist/unimute-loader.jar` 与 `dist/lib/` 里都没有上游 `MixinTransformer` /
  `MixinProcessor`。上游引擎只作编译期签名来源，运行期我们走自己的 ASM 变换；
- 产品代码里对 `MixinEnvironment.DEFAULT_PRIORITY` 的三处引用**全在 javadoc/注释里**，不是调用点。

所以「`unzip -l … | grep -c org/spongepowered/asm/` > 0」**不能**当作「引擎在产物里」的证据——
这正是「一个数代替一句断言」的那类坑。

## 已知不一致（留痕，不追）

`implementation('org.spongepowered:mixin:0.8.5')` 声明在 `build.gradle` 里，却**不在
`printRuntimeClasspath` 的图里**（加 `jackson-annotations:2.23` 之后消失的；同一个 job 的
`Shaded entry jar` 读同一个 task 仍看得到它）。**运行期零引用**（产品里对引擎只有 javadoc 命中），
所以现在不影响任何路径；**未定因**，暂不追。

判据留给以后：哪天真把上游 mixin 引擎当依赖用，这条会以运行期
`NoClassDefFoundError: org/spongepowered/asm/mixin/transformer/MixinTransformer` 的形状出现——
看到它先回来读这一节，不要从头查「dist 里有没有引擎」。
