# `tools/refmatrix` — 引用面 → 提供方矩阵

回答一个问题：**45 件真实制品对着我们（和游戏本体）的字节，究竟点名了哪些类/字段/方法，其中哪些我们其实没有？**

它只读字节：语料里每个 `.class` 的常量池（含 `META-INF/jars/**` 下的嵌套 jar），我们自己的产物 jar，
原版 1.20.1 intermediary jar，以及 `libs/maps/**` 的映射表。不读源码，不跑 gradle，不启动 JVM。

## 跑法

```bash
python tools/refmatrix/refmatrix.py --repo . --out handoffs
# 可选：
#   --corpus ~/.capy/work/corpus-scan
#   --shim-jar ~/.capy/work/dist-out/4647b884/unimute-loader.jar
#   --library-root D:/Minecraft/meta/libraries
#   --group maid            # 只扫一组（可重复）
#   --tree-sha <sha>        # 默认取 git rev-parse HEAD
```

产出：

| 文件 | 内容 |
| --- | --- |
| `handoffs/refmatrix.tsv` | `kind(class\|field\|method) owner name descriptor artifacts count`，只收 `net/minecraft/**`、`net/minecraftforge/**`、`net/fabricmc/**`、`org/spongepowered/**`、`com/electronwill/**`、`org/apache/logging/**` 的引用 |
| `handoffs/refmatrix-verdict.tsv` | `owner name descriptor provider artifacts count evidence`，按 `absent` 优先、件数降序排 |
| `handoffs/refmatrix-meta.txt` | 输入身份（树 sha、语料件数、映射/原版/产物 sha、各桶计数、缺失的语料条目） |

运行约 20~40 秒（45 件、23461 个 class、161 个嵌套 jar）。

## 提供方七档（为什么不止三档）

任务要求 `patch|shim|absent` 三档。三档不够，因为「原版 jar 里就有」既不是补丁面也不是垫片面，更不是根因；
把 1.5 万条原版引用记成 `absent` 会让根因清单彻底失效。所以实际是：

| provider | 含义 | 判据 |
| --- | --- | --- |
| `patch` | 我们在 `ForgeVanillaPatchTable` 里登记了这条成员 | 逐行解析那张表（不猜），目标类 + 成员名 + 描述符全等 |
| `shim` | 我们自己的产物里有这个类/成员 | `javap` 可复核的字节（从入口 jar 读，不读源码），含继承链 |
| `vanilla` | 原版 1.20.1 jar 里有 | `libs/minecraft-1.20.1-intermediary.jar`，含继承与接口 default |
| `corpus` | 同批另一件制品自己声明了它 | 语料 45 件互相提供（fabric-api、mixin 扩展、JiJ 库） |
| `library` | 随启动库清单发布 | `libs/*.jar` + `--library-root` 里版本清单解析到的 jar |
| `jdk` | `java.lang`/`java.util` 的成员 | 仅在类层级真的走到 `java/**` 时才认 |
| `unresolved` | 名字没映射出来，**证不了缺席** | 既不进 `absent`，也不进任何提供方；见下 |

## 名字空间

模组字节里三套名字混着来（Forge 用 mojmap 类名 + SRG 成员名，Fabric 用 intermediary，注入目标偶尔是字符串）。
工具把它们统一切到 **intermediary** 再比：

```
mojmap/SRG 类名  --mojmap-intermediary / mojmap-srg-->  中间名
SRG 成员名       --srg-intermediary-->                  中间名（含按描述符、按全局唯一名、按祖先类三种回退）
描述符里的类型   --同一张类表逐个 L...; 重写-->          中间名
```

`libs/maps/**` 的成员表跨了多个 MC 版本（`method_47307` 这种 1.20.5 的名字也在里面），所以任何一次映射结果都要
再用 1.20.1 的类层级验一遍：**映出来的名字在 1.20.1 里真存在**才用它。验不过就退回原名并标 `unresolved`。

## `unresolved` 为什么必须单列

「查不到」不等于「不存在」（项目规则里的老坑）。凡是名字映射不出来的引用，工具不把它记成 `absent`——
那会把我们的映射债算成补丁面工作量。当前 284 条 `unresolved` 全是这条路：SRG/mojmap 名在表里找不到，
且 Forge 补丁面表里也没有同名的行。它们要单独查（补映射表），不是派活的依据。

## 语料路径

本机语料是**解包目录**（原始 jar 已解压），路径 `~/.capy/work/corpus-scan/{create,maid,overall,render}/<制品名>/`，
45 件齐（`scripts/corpus-1201.tsv` 里 45 行，`manifest.missing=0`）。`libs/` 下没有这 45 件。

## 已知边界

1. `corpus` 档优先于 `shim`：同批制品自己声明了某个类时，记「提供方=该制品」，不记成我们的垫片缺口。
2. 补丁面的证据是**登记表**，不是 donor 字节：程序化 donor（`ProgrammaticDonors`）的字节运行期才生成，
   `javap` 只能验另外 5 个 materialized donor。两条证据分开写在 `evidence` 里。
3. 继承链只在单一索引内走（原版 / 垫片 / 语料 / 库各自成表），跨索引的继承（模组类继承原版类再引用成员）不追。
4. 只收常量池里的引用，不收注解字符串、`Signature` 泛型属性里的类型。
