# 跨版本符号表（version-table v1，数据）

某个 Minecraft 版本在**某个命名空间**里有哪些类、哪些成员（名字 + 描述符）。判定的代码里没有一行
`if (version == ...)`：加一个版本、换一套名字，都是加一份表。

## 覆盖：扁平化之后的全部 Java 正式版（45 个，用户 2026-12-02 定）

谱系（旧 → 新，`manifest.json` 的 `lineage` 原样照录，**不解析版本号**）：

```
1.13 1.13.1 1.13.2
1.14 1.14.1 1.14.2 1.14.3 1.14.4
1.15 1.15.1 1.15.2
1.16 1.16.1 1.16.2 1.16.3 1.16.4 1.16.5
1.17 1.17.1
1.18 1.18.1 1.18.2
1.19 1.19.1 1.19.2 1.19.3 1.19.4
1.20 1.20.1 1.20.2 1.20.3 1.20.4 1.20.5 1.20.6
1.21 1.21.1 1.21.2 1.21.3 1.21.4 1.21.5 1.21.6 1.21.7 1.21.8 1.21.9 1.21.10 1.21.11
26.1 26.1.1 26.1.2 26.2 26.3
```

`26.3-snapshot-2` 也在这份 lineage 里（排在 `26.3` 之前）：它是 26.3 的快照构建，表早就存在，
不在官方的「正式版」清单里，所以它没有 `sources.json` 的下载记录，只沿用既有产物。

## 三档名字来源：每档的判据是量出来的，不是传闻

| 档 | 版本 | 判据（可复核） | 命名空间 | 成员级可判 |
| --- | --- | --- | --- | --- |
| 官方 ProGuard | 1.14.4 … 1.21.11（33 个） | version json 里有 `downloads.client_mappings` | `mojmap` | 是 |
| jar 自带官方名 | 26.1、26.1.1、26.1.2、26.2、26.3（5 个） | 没有映射，但 jar 里**全部**类都在 `net/minecraft/` 下 | `mojmap` | 是 |
| 只有混淆名 | 1.13、1.13.1、1.13.2、1.14、1.14.1、1.14.2、1.14.3（7 个） | 没有映射，jar 里 `net/minecraft/` 类为 **0** | `obf` | **否** |

第三档没有别的选择：Mojang 的官方映射从 **1.14.4** 才开始提供（`1.14.3` 及更早的 version json 里
根本没有 `client_mappings` 这个下载项），社区映射（MCP / yarn）给的是另一套名字，把它们的名字写进
`mojmap` 表会让每一条跨版本判定都指向模组——那是把命名空间差异说成「模组引用了不存在的东西」。

所以第三档的表如实记两件事，并且**只做得到这两件事**：

- 命名空间是 `obf`，不是 `mojmap`；判定侧要 `mojmap`/`intermediary` 表，拿到 `obf` 表按
  `XV_NOT_COMPARABLE_NAMESPACE` 拒——不会有人把混淆名当官方名查；
- 表里**只有类行**（`member.judgeable=false`，`coverage` 是「空前缀 + 成员 false」），
  自述的 `source.names.authority=obfuscated`。

一句话：**这 7 个版本只有混淆名，成员级不可判。** 想要成员级，得先有一份官方映射——那不存在。

## 别名

`26.1` 就是「本来会叫 1.22」的那个版本（Mojang 2025-12-02 公告改用日历年编号；
<https://www.minecraft.net/en-us/article/minecraft-new-version-numbering-system>）。
以 `26.x` 为准，别名记在 manifest 的 `aliases` 键里（规范名 → 旧名数组），消费方 `VersionTables`
查询前先折成规范名；`lineage` 与 `versions()` 只报规范名——别名是同一个版本的第二种写法，不是第二个版本。
别名不许指向 `lineage` 之外的版本、不许与任何真实版本同名、同一个旧名不许挂在两个规范名下，三条都带码拒。

## 格式

`version-table v1`，制表符分隔，第一行 `# version-table v1`，八列：

```
CLASS    <owner>  -    -            <super>  <interfaces,>  <access>  <coverage>
METHOD   <owner>  <名> <描述符>      -        -               <access>  <coverage>
FIELD    <owner>  <名> <描述符>      -        -               <access>  <coverage>
```

- **super / interfaces 是记了的**（`hierarchy: true`），继承来的成员由消费方沿链解析；表本身只记
  「这个类自己声明了什么」。
- `coverage` 只声明 `net/minecraft/` 成员完整。库类（guava、fastutil、brigadier……）只收类名——
  它们的成员查询得到「未核」，不是「不存在」。`com/mojang/blaze3d` 的类与成员都在客户端 jar 里，
  照实收全。
- **同名是 identity，不是 absent**：官方映射没给名字的成员保留原名进表（1.20.1 有 1194 条，
  主要是 `<init>`/`<clinit>` 与私有助手）。

## 自述（每条产物旁边一份 `.properties`，manifest 的 `source` 里再写一遍）

版本号、客户端 jar 的 **sha256**（自算）与 **sha1**（官方公布）与下载地址、映射表名与 sha256/sha1/
格式/下载地址、`classes.mapped`、`classes.identity`、`members.mapped`、`members.identity`、
生成者与生成者 sha256、生成日期（UTC）。自述里**不写本机绝对路径**，只写文件名与 sha256——
「哪一份字节」这件事由内容决定，不由路径决定。

## 内容寻址

文件名带内容指纹（`<version>-<namespace>-<sha8>.tsv.gz`；指纹与 manifest 的 `sha256` 都是**解压后**那份内容的 sha256），manifest 里记完整 sha256，消费方读到不符
按 `XV_TABLE_FINGERPRINT_MISMATCH` 拒。所以「最新版」这种语义在这里不合法：只有内容。

## 重新生成（官方来源，任何人可复算）

```bash
# 0) 输入清单：官方版本元数据（URL + 官方 sha1 + jar 的命名形态）
python tools/version-table/inventory.py --artifacts ~/.capy/work/vt/artifacts

# 1) 下载 jar 与映射（下载物不进仓库，见下节）
python tools/version-table/download.py 1.20.1,1.21.1 ...

# 2) 生成表 + 组装 manifest（三档由 sources.json 的判定规则自动分派）
python tools/version-table/build-all.py \
  --artifacts ~/.capy/work/vt/artifacts --libraries-root ~/.capy/work/vt/libs \
  --out-dir libs/version-tables
# 只重做一批：
python tools/version-table/build-all.py ... --versions 1.20,1.20.1,1.21,1.21.1

# 3) 抽样核对：100 个符号对真实 jar 字节（34 类 / 33 方法 / 33 字段），另加变异对照
python tools/version-table/verify-symbols.py --table libs/version-tables/<表>.tsv \
  --jar <客户端 jar> --mapping <映射表> --sample 100 --mutation-check
```

`inventory.py` 会把「这个 jar 里 `net/minecraft/` 类有多少个」一起记进 `sources.json`——
它既是分档判据，也是「这版到底有没有去混淆」的证据；`build-all.py` 每次都会重新量一遍并与清单比对，
不一致就停。

## 磁盘

- **提交进仓库的只有表与自述**：45 张表合计约 0.8GB（1.13 最小约 13MB，26.3 最大约 23MB）。
- **不提交的输入**：客户端 jar（1.22GB）、官方映射（0.31GB）、库 jar。全部落在
  `~/.capy/work/vt/`（`artifacts/<version>/`、`libs/`），仓库里只留 URL 与校验和。
- 删除 `~/.capy/work/vt/artifacts` 不会损坏仓库：任何一张表都能用 `sources.json` 里的 URL 重新取回
  同一份字节再生成。

## 加载器版本 → Minecraft 版本（`loader-versions.json`）

模组的依赖声明里给的经常是**加载器**版本区间（`[47,)`、`[21.1,)`），而相容性判定要拿 MC 版本比。
`loader-versions.json` 是这两套编号之间唯一的对照，规则是**只收官方发布物能直接证明的行**：

| 加载器 | 依据 | 收不收 |
| --- | --- | --- |
| Forge | 官方 Maven 的版本串本身就是 `<MC>-<Forge>`（`1.20.1-47.4.29`），区间由已发布端点算出 | 收，每行带一条 metadata 原文 |
| NeoForge | 官方发布物（`maven.neoforged.net`）取不到时**不写这一档**，把「取不到什么」记在 `sources.neoforge` | 取不到就不收 |
| fabricloader | 编号与 MC 版本无关（0.15.x 既能带 1.20.1 也能带 1.21.1） | **一条都不收** |

生成：`python tools/version-table/loader-versions.py --out libs/version-tables/loader-versions.json`。
没有 Forge 发布物的版本（例如 1.13、1.17、1.20.5）在表里是 `forge: null` 加一句原因——
「Forge 没发布过」与「我们没查」是两件事，表里分开写。

## 存储形态

- 表存成 `.tsv.gz`：53 张表从 768MB 降到 **53.9MB**（一张 21.6MB 的表解压 0.075 秒）。文件名与 `sha256` 始终是
  **未压缩内容**的指纹——内容寻址讲的是内容，不是压缩产物。读的一方按扩展名（或 gzip 头）解压后再算哈希。
- **内容相同的两张表只存一份**：`1.16`/`1.16.1`、`1.20.3`/`1.20.4`、`26.1`/`26.1.1` 的符号面一字不差，
  manifest 里两条自述指向同一个文件，但各自保留自己的 provenance（客户端 jar 的 sha1 不同）。这不是合并版本。
