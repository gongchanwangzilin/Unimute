# 验收线跑法（runner + 口径）

这份文档是**发布长杆**的执行手册：怎么把 45 件真实制品喂给我们的加载器、产物落在哪、按什么判、五组怎么分组。
可执行的入口只有一个：`scripts/acceptance-run.sh`（选择 + 固定产物路径 + 三项判决行），
**判定本身不在这里重写**——它委托给 `scripts/judge-corpus.sh`（产品路径：`LoaderMain` 转换 + 预检 + 静态计划）
与 `scripts/consecutive-starts.sh`（沙箱连续启动）。这是「单一入口、不留镜像实现」那条规矩的直接结果。

判据分两条轴，本文只谈第一轴：**判定面**（转换/预检/计划，未注入、未进世界、未启动 MC）。
第二轴（运行分：我们的 `boot/**`/`host/**` 真的把 1.20.1 拉起来、有 atlas/spawn 证据）由沙箱线单独出，两栏并列，不许合成一个数。

---

## 1. 命令

### 1.1 单件（链路自检 / 复现某一件）

```bash
bash scripts/acceptance-run.sh \
  --artifact ~/.capy/work/refm-jars/appleskin-fabric-mc1.20.1-2.5.2/appleskin-fabric-mc1.20.1-2.5.2.jar \
  --dist dist --libraries /d/Minecraft/meta/libraries \
  --host /d/Minecraft/meta/versions/1.20.1/1.20.1.jar \
  --mappings dist/official-mojmap-intermediary-<sha8>.tiny \
  --out build/acceptance
```

判据落在 `<out>/<时间戳>/single/`：`verdict-lines.txt` 就是这一件的三项证据。

### 1.2 分组（发布验收用）

```bash
bash scripts/acceptance-run.sh --group all \
  --corpus ~/.capy/work/corpus1201 \
  --dist dist --libraries /d/Minecraft/meta/libraries \
  --host /d/Minecraft/meta/versions/1.20.1/1.20.1.jar \
  --mappings dist/official-mojmap-intermediary-<sha8>.tiny \
  --out build/acceptance
```

`--group` 取 `all | overall | maid | create | render`，件清单来自 `scripts/corpus-1201.tsv` 的 `group` 列
（`overall` 34 + `render` 4 + `create` 4 + `maid` 3 = 45；`all` 是四组合并，`overall` 只取 34 那一组）。
**不读文件名猜分组。** 语料根可以是扁平目录（CI `mc-inputs` 落盘形态）或「一件一个子目录」（本机 `refm-jars` 形态），
两种都只按文件名定位；找不到的件记 `NOT STAGED`（输入缺），**不记判决**。

### 1.3 稳定性（连续 3 次启动）

```bash
bash scripts/acceptance-run.sh --group stability \
  --entry-jar dist/unimute-boot-<ver>.jar --sandbox ~/.capy/work/mc-sandbox --out build/acceptance
```

委托给 `scripts/consecutive-starts.sh`：3 次都必须 `verdict=RAN`、`atlas=12`、出生区 ≥ 阈值、零 `main_exceptions`。
**同一时刻只允许一个沙箱启动测试**（跨线程共用的 `~/.capy/work/mc-run.lock`）。

### 1.4 底层命令（调试时直接用）

```bash
bash scripts/judge-corpus.sh --corpus <dir> --dist dist --libraries <libs> \
  --host <client.jar> --mappings <tiny> --out <dir> --mode single|batch|both
```

`single` 逐件独立进程（回答「这一件单独装时判成什么」）；`batch` 全部一次装载（回答「整批装在一起判成什么」，
**通过率只认 batch**，因为必需依赖缺失在 single 下是结构性的）。

---

## 2. 环境

| 输入 | 是什么 | 从哪来 |
| --- | --- | --- |
| `--dist` | 加载器发行目录：`unimute-loader.jar` + `classpath.txt` + `lib/` | `bash scripts/loader-dist.sh`（CI 造；本地没有就**不要**自己拼 classpath） |
| `--libraries` | MC 库根 | `D:/Minecraft/meta/libraries`（只读） |
| `--host` | 1.20.1 客户端 jar | `D:/Minecraft/meta/versions/1.20.1/1.20.1.jar`（CI 从 mojang 拉；只读） |
| `--mappings` | official→intermediary Tiny v2 | `dist/official-mojmap-intermediary-<sha8>.tiny`（随 dist 产出，带 sha256 自证） |
| JAVA | Mojang 运行时 | `D:/Minecraft/meta/java_versions/mojang-java-runtime-epsilon-windows-x64-b374544c680d` |
| 语料 | 45 件真实 1.20.1 制品 | `~/.capy/work/corpus1201/`（CI 由 `.github/actions/mc-inputs` 落盘；清单与校验和见 `scripts/corpus-1201.tsv`） |
| 沙箱 | 启动测试隔离目录 | `~/.capy/work/mc-sandbox/`，自带 `run/` 作为 gameDir，**绝不指向用户的 `.minecraft`** |

并发限制（两条，都是硬约束）：

1. **同一时刻只允许一个沙箱启动测试**（`mc-run.lock`）；撞了就等，不许另起。
2. 判定面跑批可以并行多件进程（`judge-corpus.sh --mode single` 是串行逐件），但**不要与构建/启动测试抢同一台机器**：
   16 GB 机器上同时起 gradle 与沙箱 JVM 会把 JVM 打成 native OOM。

自证：`judge-corpus.sh` 起跑前会先 `java -cp <CP> dev.unimute.host.LoaderMain`（无参数），**必须 exit=2（参数错）**；
不是 2 就说明这条 classpath 根本找不到主类（实测形态：45 件全 `NOT_RUN`、stdout 0 行），直接
`ACCEPTANCE_FAILED kind=classpath-unresolved` 停，不许把它读成「全部被拒」。

### 2.1 `--libraries` 必须是**这一版**的库集，不是整个 `meta/libraries`

实测（2026-12-12，本机）：拿 `D:/Minecraft/meta/libraries` 整棵树当 `--libraries`，宿主索引里会同时出现
`com.llamalad7.mixinextras...` 的 forge 版与 fabric-loader 带的同名类，加载器按
`LOADER_DEFECT/HOST_CLASS_CONFLICT clause=CLS-022` 拒绝——**判据是对的，输入是错的**：
那棵树里躺着多个加载器、多个版本的库。验收一律用 CI `mc-inputs` 落盘的那套（单版本、单加载器族）。

### 2.2 Windows 上的两个必踩坑（都已在 `judge-corpus.sh` 里修掉，别再退回去）

1. **classpath 长度**：整棵库根拼出的 `-cp` 超过 Windows argv 上限（约 32 KB），报
   `Argument list too long`、自检 exit=126——**读起来像「主类找不到」**。修法：classpath 走 JVM 的
   `@argfile`（`<out>/logs/classpath.args`），Linux 上行为一致。
2. **路径形态**：`java` 是原生程序，`/c/...` 这种 MSYS 形态它认不出来，唯一的症状是
   「模组 jar 不存在或不是普通文件」——同样像制品坏了。修法：`abspath()` 与 argfile 路径一律经
   `cygpath -m`（**混合形态、正斜杠**）；`cygpath -w` 的反斜杠会被 JVM 在 argfile 里当转义符吃掉。

### 2.3 `single` 模式下「依赖找不到」是结构性结果，不是回归

单件跑法只看这一件，`depends` 里要求的其它模组（如 `fabric-api`）不在这一件的集合里，
判决会是 `MOD_DEFECT/DEPENDENCY_UNRESOLVABLE`（`CLS-006`）。**通过率只认 batch**；single 只用来定位
「哪一件单独就不行」。本条实测过一次（appleskin 单件 → `subject=appleskin -> fabric-api`）。

**由此得一段禁令（比"不能当证据"更严）**：single 模式下的**一切判决只用于验证产线**（分组、产物路径、
每批一行这三件事通不通），**不进任何对外数字，连内部趋势都不拿它比较**——single 与 batch 的分母、同伴集合、
模式全不同，两种读数放一起看只会得出反向结论（实测：同一批 34 件，本机 single 替身输入是
`REFUSED_OURS=12`，CI batch 是 `REFUSED_OURS=0 / PARTIAL=26`）。

**正式数只有一个来源**：CI 的 batch 读数（当次 `loader-dist` + `mc-inputs` 单版本库集）。其中
`PASS(clean)` 是唯一进分子的东西；`PARTIAL` 是债；`REFUSED_MOD_*` 只有在写明「哪个制品、和谁冲突」时才算非我方问题。

**码分布是判「瓶颈」的唯一依据**：拿 `codes-batch.tsv`（拒绝码）与每件日志里的 `DEBT <码> …`（缺口码）按
`码 → 件数` 聚合，看是不是集中在 2–3 类。**只报总数（如「12 件我方债」）不足以支撑「瓶颈在能力缺口」这种结论**——
总数既可能是某一类集中，也可能是十几类零散。

---

## 3. 产物路径

一次运行落在 `<out>/<YYYYmmdd-HHMMSS>/<group>/`（`<out>` 默认 `build/acceptance`）：

| 文件 | 内容 |
| --- | --- |
| `README.txt` | 输入指纹：loader jar / host jar / mappings 的 sha256、staged 件数、**实际执行的完整命令**、判据口径 |
| `corpus/` | 这一次真正喂进去的制品集合（硬链接；缺的件不在里面，缺名字写进 README 的 `NOT STAGED`） |
| `judge/summary.tsv` | 逐件一行：`artifact / class / bucket / code / gaps`（机读） |
| `judge/codes.tsv` | 逐件逐码：`artifact / code / count`（按码聚合，含「其它」桶） |
| `judge/table.txt` | 人读表（件数 + 性质两栏 + PASS 件名单） |
| `judge/logs/<制品>.stdout` | **每件的判决行原文**（`PASS`/`REFUSED`/`refusal 类别/码 clause= subject= detail=`、`DEBT`、`artifact … gaps=`） |
| `judge/logs/<制品>.stderr` | 每件的 stderr 原文（JVM 未捕获异常在这里） |
| `verdict-lines.txt` | 逐件三项证据块：`judgement=` / `crash=` / 各条 `refusal`，无判决行时 `note=DID_NOT_RUN` |
| `judge/README.txt` | judge 自己的口径抬头（与本文同源，防止两个入口各说一套） |

命名规则：`logs/<制品文件名去掉 .jar>.stdout`；表按**制品名**排序（不按遍历顺序），同一批输入重跑得到同一张表。

---

## 4. 判定口径（三项同看）

单看退出码永远分不清「带码拒绝」与「我们崩了」——`EXIT_REFUSED=1` 与 JVM 未捕获崩溃的默认码相同。
所以每件制品必须三项一起看：

1. **退出码**：`0` 计划 / `1` 拒绝 / `2` 参数错 / `3` 加载器崩溃；
2. **stdout 判决行**：`PASS` 或 `REFUSED` 首行，其下逐条 `refusal <类别>/<码> clause=… subject=… detail=…`；
3. **有没有 `Exception in thread "main"`**：有就是崩了，无论退出码几。

**没有判决行 = 没跑起来（`DID_NOT_RUN`），不是「被拒绝」。** 真实教训：classpath 写成相对路径时 13 件全部
`exit=1` 且零 `refusal` 行，那个分布与「13 件全部被拒」一模一样。任何报表见到 `exit=1` 必须先找判决行。

判定分类（`judge-corpus.sh` 的 `classify()`，本节只复述，不另立一套）。

> **同词两义（2026-12-12 起分开写）**：`judge-corpus.sh` **只判不装载**（转换 + 预检 + 静态计划），
> 它给的 `PLAN_OK` 说的是「计划算得出来且零欠账」，**不是**「装上了」。验收侧（真装载）的 `PASS` 是另一件事，
> 两个词不许互相比较、也不许合成一个通过率。脚本自身有一条封闭词表断言：判定面出现 `PASS` / `PARTIAL`
> 直接 `JUDGE_CORPUS_FAILED kind=class-vocabulary`。

| 分类（判定面） | 含义 | 通过率 |
| --- | --- | --- |
| `PLAN_OK` | 判决 PASS 且全量欠账 `gaps=0` | 进分子 |
| `PLAN_PARTIAL` | 判决 PASS 但 `gaps>0`：计划算得出来、却缺东西 | **记 REFUSED（我方债），不进分子** |
| `REFUSED_OURS` | 拒绝，归因在我方（能力缺口 / 加载器缺陷） | 不进分子 |
| `REFUSED_MOD_DEFECT` / `REFUSED_MOD_DEPENDENCY` / `REFUSED_MOD_CONFLICT` | 四类非我方问题（模组缺陷 / 不正常依赖 / 冲突 / 重名） | 进分子，但必须写明「哪个制品、和谁冲突、冲突的 id 或依赖」 |
| `NOT_RUN` | stdout 里没有判决行 | 既不进分子也不是拒绝：**记「没跑起来」并查命令行** |
| `NOT_MEASURED` | 判决 PASS 但注入面没评估（批内更早阶段被拒） | 全量欠账没算过：**不进分子，也不并进 `NOT_RUN`** |

报表必须**数量与性质两栏并列**：条数下降但性质变坏（我方债 → 制品级误拒）一律记回归。

### 4.1 计划面与装载面：两列永远同时出现

**同一个制品在两个面上的判决可以不同，而且不同才是常态。** 实据：`cloth-config-11.1.136-forge.jar`
在计划面是 `PLAN_OK gaps=0`（转换 + 预检 + 静态计划算得出来），在装载面是 `PARTIAL_LOAD`
（`LoadReport` 里带一条 `INSTANCE_NONE`——进了宿主但有一项没生效）。

规矩：

1. 报任何一批读数时，**计划面与装载面两列同时给**（各有自己的判据与类别词表，见上表与
   `scripts/load-side-acceptance.sh`）；
2. 只给一面时，**表格标题必须写明是哪一面**（例：「计划面读数（judge-corpus，只判不装载）」）；
3. 两个面的数**不许相减、不许合成一个通过率**：它们回答的是「算得出来吗」与「进了宿主且零缺口吗」；
4. 装载面的 `PASS(load)` 判 `LoadReport.summary().gaps == 0`（有缺口的**件数**），明细条数是另一个数，
   两个名字分开写（`gap-artifacts` / `gap-lines`）；
5. 装配走的路与游戏走的路必须是同一段（`HostLauncher.assemble` = `launch` 起游戏之前那一段）；
   结构上不许分叉由 `scripts/tests/load-side-assembly-single-path.sh` 钉住。

---

## 5. 五组（每组独立结论表头，禁止合成一个总通过率）

每组一张表，表头固定，不得把五组加成一个数：

### 放批节奏与「每批一行」

一次只跑一组，顺序固定：`maid` → `render` → `create` → `overall`（→ 需要时 `all`）。每批只出一行：

```
ACCEPTANCE_BATCH group=<组> total=<N> PASS=<n> PARTIAL=<n> REFUSED_OURS=<n> REFUSED_MOD=<n> DID_NOT_RUN=<n> pass_rate=<x|NOT_APPLICABLE>
```

两条硬规则：

1. **`DID_NOT_RUN` 永远单独一栏**（judge 的 `NOT_RUN`）：没跑起来既不是通过也不是拒绝，不许并进任何桶。
2. **`DID_NOT_RUN > 0` 时不出通过率**——连分母都不成立。此时那一栏必须是
   `pass_rate=NOT_APPLICABLE(denominator-invalid: DID_NOT_RUN=n)`，并去查命令行/classpath（§2 的三个已知坑）。
   `PARTIAL`（gaps>0）按既定口径记「我方债」，不进分子。

### 组 1 · 45 件真实制品整体
```
group=all artifacts=45 staged=<n> missing=<n>
PASS=<n> PARTIAL=<n> REFUSED_OURS=<n> REFUSED_MOD_DEFECT=<n> REFUSED_MOD_DEPENDENCY=<n> REFUSED_MOD_CONFLICT=<n> NOT_RUN=<n>
pass_rate = PASS / (PASS + PARTIAL + REFUSED_OURS + REFUSED_MOD_*)   # PARTIAL 不进分子
pass_names = <逐件列出，不许只给数>
```

### 组 2 · 车万女仆 + 附属 ≤ 2
```
group=maid artifacts=<n>
逐件：artifact / class / code / gaps / 一句人话（哪条声明没承载）
结论：这一组能不能进世界（组内结论，不与其它组加权）
```

### 组 3 · 机械动力 Create 6.0.8 + 附属 ≤ 2
```
group=create artifacts=<n>
逐件：artifact / class / code / gaps / 一句人话
结论：组内结论（Create 单独 + 附属 ≤ 2 件）
```

### 组 4 · 渲染类（Sodium / Iris）单独成组
```
group=render artifacts=<n>
逐件：artifact / class / code / gaps
结论：**最容易崩的一组**，只报这一组的结论；任何崩溃（`Exception in thread "main"`）单列，不许并进其它组
```

### 组 5 · 稳定性（连续 3 次启动）
```
group=stability runs=3
run=1 verdict=RAN|CRASHED|TIMED_OUT|... atlas=<n> spawn_last=<n>% main_exceptions=<n>
run=2 ...
run=3 ...
结论：3/3 必须 RAN 且 atlas=12、spawn 达标；任何一次非 RAN 即判本组不通过
```

距离表仍然两栏并列：判定分取组 1-4，运行分取组 5 与沙箱线（atlas/spawn/入口点 token 的真实日志）。

---

## 6. 已知坑（跑批前先看这三条，全都被实测踩过）

| 坑 | 症状（看起来像什么） | 真因 | 修法 |
| --- | --- | --- | --- |
| classpath 超 Windows argv 上限 | 自检 `exit=126`、`Argument list too long`，**像「主类找不到」** | 整棵库根几千个 jar 拼进 `-cp` | 走 JVM `@argfile`（已在 `judge-corpus.sh` 内） |
| MSYS 路径形态 | 「模组 jar 不存在或不是普通文件」、`Error: could not open ...args`，**像制品坏了** | `java` 是原生程序，不认 `/c/...`；`cygpath -w` 的反斜杠在 `@argfile` 里被当转义 | 一律 `cygpath -m`（正斜杠混合形态） |
| `--libraries` 给了整棵树 | `LOADER_DEFECT/HOST_CLASS_CONFLICT clause=CLS-022`，**最容易被当成产品缺陷** | 树里躺着多个加载器族的同名类（如 mixinextras 的 forge 版与 fabric-loader 自带版） | 用 CI `mc-inputs` 的单版本库集；**判据对、输入错** |

**本机 `:classInitProbe` 缺省跳过**（缺 `PacketByteBufs` / `ForgeMod` / `LootTableIdCondition` 依赖）；云端的 `probe` job 是 skipping、`build` 不受它影响——**本机这三条红不是环境坏了，也不是产品红。**

## 7. 最近一次正式读数（CI batch，作范例；不是本机替身输入）

来源：main 的 `build` 作业产物 `judge-reports`（run `48958299930` / head `1ece6617`），取 `summary-batch.tsv` 与 `codes-batch.tsv`。

> **这两行是 2026-12-12 判据改之前的读数，只作历史范例**：当时的 `gaps=` 不含注入面欠账，`PASS=2` 里有一件
> （`balm-forge-1.20.1-7.3.44.jar`）按现在的定义是 `gaps=27/32`、不成立。新判据下的读法见 `docs/known-gaps.md` 顶部。

**两版分母各自一栏，不许合并**（同一次 CI batch，同一份 `summary-batch.tsv`）：

```
ACCEPTANCE_BATCH group=overall              total=34 PASS=2 PARTIAL=26 REFUSED_OURS=0 REFUSED_MOD=6 DID_NOT_RUN=0 pass_rate=0.0588
ACCEPTANCE_BATCH group=overall-family-dedup total=31 PASS=2 PARTIAL=26 REFUSED_OURS=0 REFUSED_MOD=3 DID_NOT_RUN=0 pass_rate=0.0645
```

- **① `overall`（原样 34 件，含同族两份）**：玩家的真实形态——forge 与 fabric 两份变体同时装进去。
- **② `overall-family-dedup`（31 件）**：**按制品族去重**，用来回答「我们的能力缺口在哪」。
  去重规则写死：**族 = 文件名去扩展名、截到第一个 `-<数字>` 之前的词、再剥掉尾部 `-fabric/-forge/-neoforge`**
  （例：`Patchouli-1.20.1-85-FABRIC` → `Patchouli`；`create-fabric-6.0.8.1+build.1744` → `create`）；
  **代表按加载器优先级取 forge > neoforge > fabric > 无加载器标记**，同优先级取清单里的先出现者。
  **只改分母的组成，不改任何判决。** 选了谁逐件落在 `<group>/family-keepers.tsv`。
- **残留冲突是已知限制，不是 bug**：family-dedup 后仍有 **3 件** `MOD_ID_DUPLICATE`
  （`Patchouli-1.20.1-85-FORGE`、`architectury-9.2.14-forge`、`geckolib-forge-1.20.1-4.8.6`）——
  说明与它们同 modId 的另一份**不叫同一个文件名族**（另一件把同族 jar 夹带进来，或命名不成族）。
  **文件名族 ≠ modId 族**；要真正按 modId 去重必须读描述符里的 id（后续工作），当前口径以本节写死的文件名为准。

- 6 件 `REFUSED_MOD_CONFLICT` 全部是 `MOD_ID_DUPLICATE`：语料里同一模组的 forge 与 fabric 两个变体被**同时**装进一批，
  id 撞车是**批的组成**造成的（属于「重复模组」那一类非我方问题），不是单个制品写坏。
- 26 件 `PARTIAL` 的缺口码分布（`码 → 件数`，同一件可命中多码）：

| 码 | 件数 | 出现条数 |
| --- | --- | --- |
| `UNIQUE_MEMBER_UNSUPPORTED` | 20 | 386 |
| `METADATA_KEY_UNSUPPORTED` | 19 | 170 |
| `MIXIN_INJECTOR_UNSUPPORTED` | 16 | 193 |
| `MIXIN_PLUGIN_UNSUPPORTED` | 13 | 40 |
| `MIXIN_TARGET_MEMBER_UNRESOLVED` | 11 | 52 |
| `MIXIN_REQUIRE_COUNT_UNSUPPORTED` | 8 | 51 |
| `MIXIN_TARGET_WILDCARD_UNSUPPORTED` | 5 | 59 |
| `MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT` | 4 | 130 |
| `MIXIN_TARGET_SELECTOR_NAMESPACE_UNKNOWN` | 3 | 14 |
| `ACCESS_WIDENER_UNSUPPORTED` | 2 | 828 |
| 其余 5 个码各 1 件 | 1 each | — |

读法（**两个数判据不同，别合并**）：

- `PASS=2`（判据：判决 PASS 且汇总行 `artifact … gaps=0`）：`balm-forge-1.20.1-7.3.44.jar`、`cloth-config-11.1.136-forge.jar`。
- **日志零 `DEBT` 行的只有 1 件**（`cloth-config-11.1.136-forge.jar`）：`balm-forge` 汇总写 `gaps=0`，日志里却有 32 条
  `DEBT 放弃：…`。**这是汇总 `gaps` 只计转换期缺口、没把注入面欠账并进去的判据缺陷**（待修），不是同一批次的转述混用，
  也不是模组的问题。修好之前对外只并列这两个数、各带定义。
- 上表的**码分布来自 single 逐件日志（诊断用途，不进对外数字）**：batch 只给逐件拒绝码（`codes-batch.tsv`）与逐件转换缺口数，
  注入面欠账在 batch 的汇总列里没有归属。要用它支撑「瓶颈在能力缺口」，必须把这条数据来源写清。

## 8. 不碰的东西

- `D:/Minecraft/profiles/**`（用户 79 个 Forge 模组 + 存档）：**一字节不读写、不启动、不当语料**。
- `D:/Minecraft/meta/**`：只读引用（client jar、libraries、java、assets）。
- 用户的 `.minecraft`：从不作为 gameDir。启动测试只用 `~/.capy/work/mc-sandbox/run/`。
- 别人的 worktree / 分支：本脚本只读 `scripts/corpus-1201.tsv` 与 `--corpus` 指向的目录，不写仓库里的任何制品。

---

## 附：本文档的“未验证”边界

- 单件链路在本机用 `dist-*`（历史构建产物）+ `refm-jars` 里的一件真实制品验证过，**loader jar 的 sha256 记在产物 README**；
  CI 上要用当次 `scripts/loader-dist.sh` 的产物重跑一遍才算发布证据。
- 组 1-4 的全量跑批**必须在 CI**（本机 16 GB，跑批与沙箱/构建不能同机并行）；本机只做单件自检。

## 7. 两面读数与「比率不许单独出现」（2026-12-12 项目经理定）

**一面一个判据，两面不许合成一个通过率。**

| 面 | 由谁判 | 类别 | PASS 的判据 |
| --- | --- | --- | --- |
| 计划面（转换 + 预检，不装载） | `scripts/judge-corpus.sh`（`acceptance-run.sh` 是薄驱动） | `PLAN_OK` / `PLAN_PARTIAL` / `REFUSED_OURS` / `REFUSED_MOD_*` / `DID_NOT_RUN` / `NOT_MEASURED` | `gaps==0` 的干净件 |
| 装载面（真装配，不启动游戏） | `scripts/load-side-acceptance.sh`（`HostLauncher.assemble` + `LoadReport`） | `LOAD_OK` / `PARTIAL_LOAD` / `REFUSED` / `DID_NOT_RUN` / `NOT_MEASURED` | `LoadReport.summary().gaps==0` |

`scripts/acceptance-ci-report.sh --run <plan> --load <summary-load.tsv>` 把两面并进同一张表（逐件 `plan` /
`load` 两列 + 两个分组汇总），CI 作业 `load-side-acceptance` 跑它。

### 7.1 `plan_rate` / `load_rate` 不许单独出现

任何引用比率的行，**同屏必须给出该面的分码分布**（`PLAN_OK / PLAN_PARTIAL / REFUSED_* / DID_NOT_RUN / NOT_MEASURED`）。
理由：现在的计划面 `plan_rate` 是 **0.0222**，单看会读成「我们只能跑 2%」；真实含义是 45 件里只有 1 件
`gaps==0`、25 件是**我方债**（`PLAN_PARTIAL`）、17 件是模组侧拒绝。**比率是结果，分布才是内容。**

### 7.2 `RECONCILE_FAILED`：这张表可信的唯一理由

每份报告都带一行对账：

```
对账：分组 measured 合计=45，整体 measured=45，清单件数=45 -> RECONCILED
```

等式是 **分组 measured 合计 = 整体 measured**，且 **整体 measured + NOT_MEASURED = 清单件数**。
对不上时打印 `RECONCILE_FAILED` 并让脚本 exit 3、**作业随之红**——与「表出不来就红」同一条原则：
**宁可红，不许给一份自相矛盾的读数。**

> 读表时注意：`overall` 是 `scripts/corpus-1201.tsv` 里的**分组名**（不属于 maid/create/render 的那批件，
> 34 件），不是「全部」；全部件数看「整体」那行。45 = 3(maid) + 4(create) + 4(render) + 34(overall)。

### 7.3 装载面的输入从哪来（2026-12-12 实测定论，别再按报错补库）

装载面探针要的是**客户端整套库**，不是 `scripts/fetch-mc-libraries.sh` 那 3 条 pin（后者是库类归属门禁的契约，不动它）。
作业里由 `scripts/fetch-mc-client-libraries.sh` 按版本 json 的 `libraries[]` 展开（按平台 `rules` 过滤、带 `features` 的规则视为不匹配）、
逐件核 sha1 与字节数、**扁平**落到一个目录，`declared != resolved` 即 `MC_CLIENT_LIBS_FAILED` + `CI_CLIENT_LIBS_FAILED`，作业红。
缓存键 = 版本 json 的内容 sha256 + 平台（换版本就是换一批，别拿「最新」当键）。

实测（run 49019862645，head `2628b0e24`，linux）：

```
MC_CLIENT_LIBS_OK declared=114 resolved=114 into=…/_temp/mc-client-libs version_json_sha256=a3bf0326…
client_libs_exit=0 jars=113
```

> `declared=114` 与 `jars=113` 的差是 **1 件 zip**（`de.oceanlabs.mcp:mcp_config:1.20.1-20230612.114412`，`…mcp_config-…zip`），
> 不是丢件。classpath 拼的是 `*.jar`，那件 zip 本来就不该进去。

补库前 45 件里有 **26 件** `DID_NOT_RUN`，具名原因统一是 `NoClassDefFoundError: joptsimple/OptionSpec`（输入缺件，不是产品缺陷）；
补库后同一批 **DID_NOT_RUN=2**，且两条都不再是缺件：

| 制品 | 具名原因 | 性质 |
| --- | --- | --- |
| `modernfix-forge-5.28.9+mc1.20.1.jar` | `WrittenBytecodeInvalid: net.minecraft.class_2966 <member-namespace> MEMBER_NAMESPACE_DECLARATION_ABSENT`——计划要把 `class_2966#f_135868_Lorg/slf4j/Logger;` 改名为 `modernfix$f_135868_`，但改写后的类里没有这条声明 | 我方（改写目标与拿到字节不是同一份） |
| `sodium-fabric-0.5.13+mc1.20.1.jar` | `IllegalStateException: LOCAL 形态的处理器还没实现接收者形参：modifyThreadPoolSize(I)I` | 我方（处理器的接收者形参未实现） |

装载面本次读数（同屏给分布，比率不单独出现）：

```
LOAD_SIDE group=load total=45 PASS(load)=0 PARTIAL_LOAD=24 REFUSED=19 DID_NOT_RUN=2
          load_rate=NOT_APPLICABLE(denominator-invalid: DID_NOT_RUN=2)
gap-artifacts=24 件（债），gap-lines=89 行（对照）   load_exit=0  elapsed_s=883
对账：分组 measured 合计=45，整体 measured=45，清单件数=45 -> RECONCILED
```

耗时口径：`load-side` 这一**步** 883s（≈14.7 分钟，未过 20 分钟线）；整个作业从 checkout 到上传约 27 分钟（含计划面、诊断步、取库）。
作业只挂 `workflow_dispatch` + `push main`，不进必需检查集。
