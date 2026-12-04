# 装载完整性（tools/completeness）

回答一句话：**一件制品声明了多少项，进了运行期多少项，带码拒绝多少项，剩下的那些在哪儿。**

用户口径（2026-12-04）：「不允许出现少东西的情况。少东西这种情况最可恶，因为它既不报错，
进去就是少东西了。」所以这个工具不修代码，它只出**可复算的数字**：

```
declared == carried + refused
```

不成立的那部分逐条点名——那就是「少东西」的位置。

## 三条判据（写死，不许在实现里放宽）

1. **只读。** 工具不构建、不改 `src/**`、不写仓库；产物只落 `--out` 指的那个目录。
2. **两侧不同源。** `declared` 只从 jar 字节里清点（自己的 class 文件读取器 + 自己的
   描述符解析）；`carried` / `refused` 只从产品 stdout 的台账行读。两边同源的话等式永远成立，
   也就永远证明不了什么。
3. **贴不出字节记「未验证」。** 任何「这件少东西」必须同时给：制品名、类别、声明原文
   （`name + descriptor` 或注册 id）、在产品里查过哪些键。贴不出来的结论不进报表当缺口。

## 六类覆盖

| 类别 | declared 从哪儿来 | carried / refused 从哪儿来 |
| --- | --- | --- |
| `member` | mixin 类里 `@Shadow` / `@Final` / `@Mutable` / `@Unique` / `@Accessor` / `@Invoker` / `@Overwrite` 的每个注解位点（字段与方法各算一条） | `UNMAPPED_DECLARATIONS` 拒绝正文里的 `@ Final @ 类#成员` 条目、`registered` 行 |
| `entrypoint` | `fabric.mod.json#/entrypoints/*[*]` 的每个值；`mods.toml` / `neoforge.mods.toml` 的每个 `modId`；每个 `@Mod` 类 | `executed …` 行、`DEBT 位置=fabric.mod.json#/entrypoints/…` 行 |
| `registry` | 调用点：方法名 ∈ {register, registerItem, registerBlock, …} 且 owner 含 registry/registries/deferredregister/registryobject | `registered <kind>\|<id> <- <值类> @<mod>` 行 |
| `event` | `@SubscribeEvent` 方法、`@Mod.EventBusSubscriber` 类、`*Events.*.register(...)` 调用点 | `subscribed <kind> <- <类>#<方法>` 行 |
| `injection` | 每个注入注解的**每个 `@At`**（没写 `@At` 的按一处算） | 注入台账行、`DEBT 位置=*.mixins.json#/injectors` 行 |
| `resource` | jar 内 `assets/**`、`data/**`、`pack.mcmeta` 的每个条目 | 资源叠加台账行 |

`member` 只数 **mixin 声明的成员**，不数模组自有类的普通字段与方法：产品不逐个「携带」
普通成员（它们由类加载器原样定义），把它们算进分母会把「本来就不需要搬的东西」记成缺口。

## 残差分三档（不许压成一个数）

`declared - (carried + refused)` 的残差不是一回事，三档分开报：

| 分档 | 含义 | 是不是「少东西」 |
| --- | --- | --- |
| `silent` | 进了运行期，声明的条目既没携带、也没带码拒绝 | **是**，这就是用户说的那种「不报错、进去就少了」 |
| `crashed` | 加载器自己崩了（`INTERNAL_DEFECT`），六类没判 | 不是静默：它响了。但也不能算拒绝——按三分法单列 |
| `not_run` | 没有判决行，压根本次没跑起来 | 不是：不许算成被拒绝 |

另外，整件被拒时给「点名 (正文/声称)」：一条判决覆盖整件，但正文只抄前几条，剩下的用
「另有 N 条未在此列出」带过。**覆盖 ≠ 点名**，两个数都要给。

## 三层核对

* **L1 制品级**：一件只有两个结局——进运行期（`PASS`）或整件被拒（`REFUSED`，带码）。
  整件被拒时，它声明的每一项都由**那一条判决**记了账：这是显式拒绝，不是静默少做。
* **L2 类别级**：六类各自核 `declared[c] == carried[c] + refused[c]`。整件被拒时
  `carried=0 / refused=declared[c]`。
* **L3 条目级**：只有进了运行期的件才逐条比对。声明里有、台账里既没携带也没带码拒绝的条目
  就是缺口，逐条写出来。

## 三条会把人骗过去的地形（都已写进实现）

0. **映射表必须是 Tiny v2 文本，不能是 `…-v2.jar`。** 喂一个 jar 进去，产品在换名那一步以
   `invalid/unsupported mapping format` 崩掉（`GameClassRemap.apply:138 ← IntermediaryNames.remappedGameClasses:134`），
   报表上长得像「模组把加载器搞崩了」。实测踩过一次：45 件里 4 件 + 两件本地探针全部同一条
   `INTERNAL_DEFECT`，根因是命令行给错了输入形态——**先解出 `mappings/mappings.tiny` 再传**。
   工具现在读到 `PK` 头直接 `exit 2` 并说清楚该解哪一层，不许让这个形态再被读成产品缺陷。


1. **没有判决行 ≠ 被拒绝。** `rc=1` 与 JVM 未捕获崩溃的默认退出码是同一个数。判决行只在
   stdout，一条都没有就记 `NOT_STARTED`，并原样抄 rc——「没跑起来」与「被拒」在分布上长得一样。
2. **判决行可能不止一条。** 实测 `embeddium-0.3.31+mc1.20.1.jar`：先打
   `PASS embeddium-0.3.31+mc1.20.1.jar mods=embeddium,rubidium`（计划面通过），
   再打 `REFUSED code=UI_LAUNCH_CHOICE_UNAVAILABLE subject=render-backend`（仲裁关口拒绝），
   rc=1。按**首行**读会把「被拒」读成「通过」，所以这里取**最后一条**判决行，
   并把「判决行有几条」记进 `run.tsv` 的 `verdict_lines` 供人复核。

## 一条命令

```bash
export UNIMUTE_CORPUS_LEDGER=<ledger.tsv>
export UNIMUTE_BOOT_JAR=<由 CI 编好的 unimute-boot-*.jar>   # 本机不编译
export UNIMUTE_MC_MAPPINGS=<intermediary-1.20.1-v2.jar>
export UNIMUTE_MC_VERSION_JSON=<1.20.1-….json>
export UNIMUTE_MC_HOST_JAR=<1.20.1-….jar>
export UNIMUTE_JAVA=<java 可执行文件>
export UNIMUTE_REPO_ROOT=<worktree>
export UNIMUTE_OUT=<输出目录>

bash tools/completeness/run.sh
```

`run.sh` 依次做三件事，任一步失败就不往下走：

1. `run_product.py` —— 逐件跑产品路，落 `raw/<artifact>.txt` 与 `run.tsv`
   （开头四条自证：`tree.sha` / `boot.jar sha256` / `mappings sha256` / `host-jar sha256`）；
2. `inventory.py` —— 独立清点 `declared`，落 `inventory/declared.tsv` 与 `inventory/notes.txt`；
3. `ledger.py` → `join.py` —— 读产品台账、核等式，落 `product.tsv`、`claims.tsv`、
   `integrity.tsv`、`integrity.md`。

`run.sh` 里还有 `--selfcheck`：两条方向的用例（该携带的真携带了 / 该拒绝的真带码拒了且没混进
携带），跑完退出码非 0 就说明判据本身坏了。

## 判据两向各一条用例（`selfcheck.py`）

| 方向 | 用例 | 期望 |
| --- | --- | --- |
| 正 | `declared == carried + refused` 成立 | 合成台账里一条注入 `APPLIED`、一条 `REFUSED`，声明 2 条 → 缺口 0、等式成立 |
| 反 | 声明有、携带没有、也没有拒绝码 | 同一声明 2 条、台账只说 1 条携带 → 缺口 1、等式不成立，且点名是哪一条 |

第二条是**唯一真正要紧的那一向**：只做第一条的判据，从来没在「少东西」上响过。

## 机器输入没有默认值

映射表 / version json / 库 / 宿主 jar / 语料台账都在各人的 `~/.capy/work` 下。猜一个默认路径
等于拿别人的旧数据当基准；所以缺任何一条都直接退出码 2，不猜。

`D:/Minecraft/profiles/**` 一字节不读不写——这个工具只碰命令行给的 jar 与 `meta` 下的只读引用。
