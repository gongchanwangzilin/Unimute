# WP6 归档路径穿越闸门：设计与核实（只读，不含实现）

> 结论先说三句：
> 1. **闸门已经存在**，在 `convert/SourceJar` 里，覆盖路径逃逸、条目数、单条大小、整包总量、压缩比，**连嵌套 jar 一起管**；
> 2. **`MOD_ARCHIVE_PATH_TRAVERSAL` 零产出点属实**——但原因不是「没接线」，而是**接线处用了另一个名字**：
>    产品产出 `ARTIFACT_ENTRY_PATH_ESCAPES` 等五个裸字面量，**这五个码都不在 `Refusals.declaredCodes()` 里**；
> 3. 因此这条真实缺口是**码身份分叉**（同一件事两个名字，其中一个还是未登记码），不是判据缺失。修的是名字，不是再加一层扫描。

## 1. 核实到的现状（可复核的事实）

| 事实 | 证据 |
| --- | --- |
| 路径卫生闸门存在，位置在读任何字节之前（中央目录） | `convert/SourceJar.java:461`（`escapesArtifactRoot`）→ 判定器 `SourceJar.java:520` |
| 判定覆盖 `..` 段 / 绝对路径（`/`）/ 任意反斜杠（含 UNC `\\host\share`）/ 盘符（`C:`） | `SourceJar.java:520-538`：`startsWith("/")`、`indexOf('\\')>=0`、`name[1]==':'`、逐段 `equals("..")` |
| 嵌套 jar 的条目同样过这一闸 | `SourceJar.java:339`（`unpackNestedJar` 内），location 带 `<外层>!/<内层>` 前缀 |
| 四项配额：条目数 40000 / 单条 32 MiB / 整包 256 MiB / 压缩比 200（仅对 ≥8 MiB 生效） | `SourceJar.java:452/472/492/480`；常量见 `SourceJar.java:65-74` |
| 嵌套与外层共用同一份预算（「外层小、内层大」也拦得住） | `unpackNestedJar` 的 `OpenBudget`，`SourceJar.java:375-420` |
| 所有制品读取都走这一个入口 | `SourceJar.read/open` 的调用点：`convert/FabricConverter.java:176`、`convert/forge/ForgeConverter.java:303`、`convert/NeoForgeConverter.java:236`、`convert/NestedModules.java:292`、`host/LoaderPipeline.java:886-888`、`host/LoadClassSet.java:95` |
| zipfs 只可能在闸门之后被打开 | `host/ModClassLoader.java:98` 先 `LoadClassSet.ofJar`（→ `SourceJar.read`），构造函数末尾才 `ModJarFileSystems.acquire`（`:83`） |
| 另一处自己开 `ZipFile` 的消费方（**不在闸门内**） | `host/AccessTransformers.java:304`、`host/ModClassLoader.java:478`：今天分别只吃自带 AT 资产与已放行制品的类条目，因此没有绕过；新增调用点必须先过 `SourceJar` |
| 登记的码有归因、有玩家文案，却从不产出 | `failure/AttributionTable.java:69`、`failure/CodeLabels.java:800`、`failure/Refusals.java:144/399` |
| 实际产出的五个码没有登记、没有文案 | `convert/SourceJar.java:76-80` 的五个 `static final String`，全仓除 `SourceJar` 与 `T1TailsProductionTest` 外无引用；不在 `Refusals.declaredCodes()` 中 |

`Refusals.refuse()` 不校验码是否登记（`failure/Refusals.java:423` → `FailureClassifier.classify`），所以这些拒绝**功能上是好的**，
只是在按码聚合的报表里会落进「未登记码」那一栏——而 `MOD_ARCHIVE_PATH_TRAVERSAL` 那一栏恒为 0。

## 2. 三类威胁：码与判据

### 2.1 路径穿越（已实现，缺的是码身份）

| 形态 | 判据 | 归属 | 码 |
| --- | --- | --- | --- |
| `../x`、`a/../../x` | 逐段 `equals("..")` | MOD_DEFECT | 应统一为 `MOD_ARCHIVE_PATH_TRAVERSAL` |
| 绝对路径 `/etc/x`、`/x` | `startsWith("/")` | 同上 | 同上 |
| 盘符 `C:\x`、`C:x` | `name[0]` 是字母且 `name[1]==':'` | 同上 | 同上 |
| UNC `\\host\share\x` | 已被「任意反斜杠」覆盖（`indexOf('\\')>=0`） | 同上 | 同上 |
| 反斜杠变体 `a\..\b` | 同上（一律拒，不做平台分支） | 同上 | 同上 |
| URL 编码 `%2e%2e%2f` | **不解码即放行**（见 §4） | — | 不新增 |

**唯一的改动建议**：把 `SourceJar.CODE_ENTRY_PATH_ESCAPES` 的值改成 `Refusals.MOD_ARCHIVE_PATH_TRAVERSAL`
（与 `CODE_ARTIFACT_UNREADABLE = Refusals.MOD_ARCHIVE_UNREADABLE` 同一手法：名字保留、值只有一个）。
理由：`AttributionTable` 已经给这枚码判了 MOD_DEFECT，`CodeLabels` 也已经写了玩家文案「这个模组包里有文件想写到游戏目录之外」——
今天玩家看到的那条拒绝**没有文案**，因为产出的是未登记码。这是「码表是唯一入口」那条规矩最标准的违例形态。

配额那一族（`ARTIFACT_ENTRY_COUNT_EXCEEDED` / `ARTIFACT_ENTRY_TOO_LARGE` / `ARTIFACT_ARCHIVE_LIMIT_EXCEEDED` /
`ARTIFACT_COMPRESSION_RATIO_EXCEEDED`）建议**登记为独立码**而不是并进穿越那一枚：它们的归因是 `LOADER_DEFECT`
（`SourceJar.refuseQuota`：上限是我们定的，JAR 规范不设上限），与穿越的 `MOD_DEFECT` 是两种债，合并会把「我们的策略太紧」
记成「模组写坏了」。登记落点：`Refusals.DECLARED_CODES` + `AttributionTable`（OUR_DEBT）+ `CodeLabels`。
**不许在 `SourceJar` 里写裸串**——那正是今天这五个码的状态。

### 2.2 符号链接 entry（判为**不需要新闸门**，理由要给足）

- `java.util.zip.ZipEntry` **不暴露 unix mode / external attributes**，因此用现有 API 根本看不见「这是 symlink」。
  要判它得像 tar 那样解析中央目录的 external attr（需自写或引入 commons-compress）。
- 但这条威胁的**成立前提是「用条目名去拼落盘路径」**，而我们不这么做：条目字节进内存（`SourceJar` 的
  `Map<String, byte[]> contents`），zipfs（`ModJarFileSystems`）只读、不创建符号链接。
  全仓只有**一处**把 mod 条目内容落盘：`host/AccessTransformers.java:325` 把嵌套 jar 的字节写到
  `Files.createTempFile("unimute-at-", ".jar")`——**文件名是生成的，与条目名无关**，落盘后也只按 `ZipFile` 打开，
  因此不构成逃逸；且该路径今天只吃我们自带的 AT 资产（`host/CompileView.java:301` 传的是空制品清单）。
- 所以 symlink entry 在我们这里等价于「一个内容是指向别处的字符串的普通文件」，不产生逃逸。
  **结论：不新增码；在闸门 javadoc 里写明「本加载器不落盘，故不判 unix mode」**，避免下一个人以为漏了。

若将来引入「解包到磁盘」（例如资源包落盘、ASM 调试 dump），这条结论立即失效，那时必须先补 unix mode 判定——
把这个前置条件写在闸门旁边，比补一条现在永远为假的检查有用。

### 2.3 压缩炸弹（已实现，缺的同样是码身份）

| 形态 | 判据 | 归属 |
| --- | --- | --- |
| 条目数爆炸（中央目录 40000 条） | `stored.size() > MAX_ENTRY_COUNT` | LOADER_DEFECT（策略上限） |
| 单条巨大（>32 MiB） | 声明尺寸与实际解压双重判 | 同上 |
| 整包超大（累计 >256 MiB） | 外层 + 嵌套共用同一预算 | 同上 |
| 压缩比炸弹（>200，仅 ≥8 MiB 条目） | 声明值判；`compressed<=0` 视为超限 | 同上 |
| 小条目高压缩比（图标等） | **必须放行**（`COMPRESSION_RATIO_FLOOR_BYTES` 的作用） | — |

## 3. 落点：一处判定，所有消费方共用

- **唯一判定点**：`SourceJar.metadataRefusal`（中央目录，`SourceJar.java:452-500`）+ `unpackNestedJar`（嵌套，`:339-420`）。
  两处都在 `SourceJar.read` 之内，**读字节之前**——这一点很重要：先判后读，炸弹连一个字节都没被解压。
- **不做每处判定**：`zipfs` 的打开口（`ModJarFileSystems.acquire`）不加第二份扫描——那会变成「同一判据两份实现」，
  迟早分叉。它靠**构造顺序**保证只在已过闸的制品上被调用（`ModClassLoader.open` → `LoadClassSet.ofJar` → `acquire`）。
- **这条顺序目前只是隐式约定**，建议落地成一条断言或用例（不是注释）：对一件带穿越条目的制品调 `ModClassLoader.open`，
  必须得到拒绝且 `ModJarFileSystems.openCount()` 不增。否则将来有人新增一个「先开 zipfs 再判」的路径，闸门就被绕过去了，
  而所有用例仍会是绿的。

## 4. 不误判：判据边界

必须放行的正常形态：

- **JiJ**：`META-INF/jars/*.jar`、`META-INF/jarjar/*.jar`（`SourceJar.NESTED_JAR_ROOTS`），名字里没有 `..`、没有反斜杠 → 放行；
  嵌套**内部**的条目各自过闸，前缀 `外层!/` 只出现在 `location`，不参与 `escapesArtifactRoot` 的判定。
- **深层 `assets/**` / `data/**`**：任意深度、任意合法段名一律放行；闸门只看「逃出制品根」的四类形态，不看深度、不看长度。
- **以点开头的段**（`.gitignore` 之类）与非 ASCII 文件名：不在判据里，放行。
- **不做 percent-decoding**：`%2e%2e%2f` 在我们眼里就是一个普通文件名，落不到任何文件系统上，**解码反而是引入漏洞**
  （把不逃逸的名字解成逃逸的）。同理不做 Unicode 归一化比较。
- **不做段名白名单**：那会把「模组用了我们没见过的名字」判成恶意，正是「把正常模组判死」的老路。

## 5. 正反用例（每条威胁一拒一放）

| # | 该拒 | 构造 | 该放（同一判据的正例） |
| --- | --- | --- | --- |
| 1 | `../evil.class` | `ZipOutputStream` 直接 `putNextEntry(new ZipEntry("../evil.class"))` | `META-INF/jars/lib.jar`（真实 JiJ）+ `assets/mod/lang/zh_cn.json` |
| 2 | `C:/evil.class`、`\\\\host\\share\\x` | 同上，名字里带盘符 / UNC | `assets/a/b/c/d/e/f.json`（7 层深） |
| 3 | 嵌套 jar 内 `..\\x` | 外层正常、`META-INF/jars/lib.jar` 内含逃逸条目 | 嵌套 jar 内正常类条目 |
| 4 | 40001 条中央目录 | 循环写空条目 | 条数正好 40000 |
| 5 | 单条声明 >32 MiB | 写 33 MiB 全零条目 | 3.88 MiB（真实语料最大条目） |
| 6 | 压缩比 >200 的 ≥8 MiB 条目 | 写 9 MiB 全零（压缩后极小） | 8 MiB 以下的图标类小条目（压缩比可远超 200） |
| 7 | 整包累计 >256 MiB | 多层嵌套各自逼近上限 | 52.4 MiB（真实语料最大整包） |

**不要另造第二套夹具**：`src/test/java/dev/unimute/host/T1TailsProductionTest.java:97/121/140/157/356` 已经覆盖了
单条过大、路径逃逸、压缩比、条目数、嵌套逃逸五种形态（走产品路径 `LoaderPipeline#load`）。
新用例只补缺的：UNC/盘符、正例（JiJ 与深层 assets 必须放行）、以及 §3 那条「闸门之前不许开 zipfs」。

## 6. 拒绝形态

- 走 `Refusals.refuse(FailureClassifier.Draft)`，字段固定为 **码 / 制品名 / 条款 / detail（含具体 entry）/ 归因**；
  `detail` 里必须原样出现那个 entry 名（今天已经如此：`SourceJar.java:461-467`）。
- 归因：穿越 = `SingleModArtifact(fileName, "JAR (ZIP) 容器规范", List.of(entry))`；配额 = `LoaderInternal(QUOTA_COMPONENT, QUOTA_INVARIANT, true)`。
- **不许在拒绝路径上新增崩溃点**：`List.of(location)` 里的 `location` 必须是已非空的 entry 名（`ZipEntry#getName` 在 JDK 里不为 null，
  但嵌套前缀拼接后要确认）；不许为了「顺手判一下」把 `Refusals` 之外的 `Optional`/`Map` 查询包进来。

## 7. 落地顺序（给接这条 ticket 的人）

1. 改码身份（`SourceJar.java:80` 一处 + 四个配额码登记）——**最小改动、最大收益**，报表立刻能按码聚合。
2. 补 `CodeLabels` 文案（四个配额码各一句玩家能读懂的话）+ `AttributionTable` 归因（OUR_DEBT）。
3. 补 §5 里缺的正反用例，以及 §3 的「闸门之前不开 zipfs」用例。
4. 在上述完成前，**不要**新增第二层扫描，也不要在 `convert/**` 之外复制 `escapesArtifactRoot`。

## 8. 不做（连同理由，避免下一个人重开这两条）

1. **不建 symlink entry 闸门。** 理由：我们不拿条目名拼落盘路径——条目字节进内存，全仓唯一把 mod 条目落到磁盘的是
   `host/AccessTransformers.java:325` 的 `Files.createTempFile("unimute-at-", ".jar")`，文件名是生成的、与条目名无关，
   落盘后也只按 `ZipFile` 打开；`java.util.zip` 又根本看不到 unix mode。
   **前置条件（会立刻失效）**：一旦引入「按条目名解包到磁盘」（资源包落盘、调试 dump 等），这条结论立即作废，
   那时必须先补 unix mode 判定，再谈放行。
2. **不对条目名做 URL 解码，`%2e%2e%2f` 一类原样放行。** 理由：解码会把本来不逃逸的名字解成逃逸的（`%2e%2e%2f` → `../`），
   等于我们自己引入一个洞；而名字在我们这里从不映射到文件系统路径，编码形态落不到任何目录上。
   同理不做 Unicode 归一化比较。
