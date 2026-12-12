# A5 第 1 档证据源：接口形状与落点（设计，不含实现）

> 状态：设计稿。对应缺口见 `docs/known-gaps.md` 第三节最后一条。五档判据本体已在
> `host/LoadOrder`（PR #424）落地，这份只回答「第 1 档的三条间接证据应该从哪儿接进来」。

## 0. 今天差在哪

`LoadOrder.Evidence` 有三个方法，装配层的实现 `LoaderPipeline#loadOrderEvidence(LoadClassSet)` 只答得出第一个：

| 方法 | 今天 | 为什么 |
| --- | --- | --- |
| `Owner ownerOf(targetClass, ownArtifact)` | 真判据（`LoadClassSet.lookup`：自己 / 别的制品 / 判不出来） | 本次加载的模组类集合就在手上 |
| `Signal registersIntoVanillaRegistry(artifact)` | 恒 `UNKNOWN` | 注册点是运行期扫描（`host/RegistrySiteScanner`），排序期没人调 |
| `Signal overridesVanillaData(artifact)` | 恒 `UNKNOWN` | convert 阶段读过 `SourceJar`，但条目名没被保留下来 |

「mixin 目标在原版类」这一条也不是独立的信号：它就是 `ownerOf` 答出 `VANILLA`。今天 `ownerOf` 只会答
`OWN / OTHER_MOD / UNKNOWN`，原版那一支永远进不去——因为装配层手上没有原版类索引。

## 1. 原版类索引：从预检阶段接

**接口形状**（新增一个端口，而不是给 `InjectionTargetRegistry` 加方法）：

```java
/** 原版类索引的只读投影：只回答「这个类名在原版/库里有没有声明」。 */
public interface VanillaClasses {
    /** 内部名（斜杠分隔）。查不到返回 false——但调用方必须能区分「没有」与「没查」。 */
    boolean declares(String internalName);
}
```

**谁提供**：预检阶段的宿主类索引（`preflight/host/HostClassIndex#declaresClass`，或
`preflight/host` 里已有的、按客户端 jar + 库清单建出来的那一份）。它到 `LoaderPipeline#load` 这一步还不存在，
所以要么把 `load` 的入参加上这个端口，要么在装配层先建一次索引再传——**不许在排序期另建一份索引**，
理由与「中间产物只有一个产出方」同一条。

**落点（文件）**：
- `host/LoadOrder.java`：`Owner` 判定不需要改；`Evidence` 不需要改（`ownerOf` 已经能表达 `VANILLA`）。
- `host/LoaderPipeline.java`：`loadOrderEvidence(...)` 多一个 `VanillaClasses` 入参，`load(...)` 的签名随之上移。
- `host/LoaderMain.java` / `host/RuntimeKernel.java`：两个调用 `pipeline.load(...)` 的地方把索引递进来。

**判据边界**：`declares == false` 只能落 `UNKNOWN`，不能落「不是原版」——索引缺类（mojmap 未覆盖的 25 个类那种）
与「本版本真的没有」必须继续分开，这是 `docs/known-gaps.md` 第二节已经登记过的事实。

## 2. 注册扫描：从 `RegistrySiteScanner` 的站点表接

**接口形状**：排序期只需要三态，不需要站点明细：

```java
/** 该制品是否在原版注册表登记注册项。 */
LoadOrder.Signal registersIntoVanillaRegistry(String artifact);
```

**谁提供**：`host/RegistrySiteScanner`（现在是包私有 `final`）。它产的是**站点**不是 id，正好够回答这个问题：

| 扫描结果 | 信号 |
| --- | --- |
| 有 `VANILLA_REGISTER` / `FORGE_DEFERRED*` / `IForgeRegistry.register` 站点 | `PRESENT` |
| `matched == 0 && unmatched == 0` | `ABSENT` |
| `unmatched > 0` | `UNKNOWN`（我们的判据不够，不能当成「没注册」） |

第三行是这条设计的重点：扫描器的 `unmatched` 本身就是「我们没认出来」的计数器，把它翻成 `ABSENT` 会
把「我们的形态表不全」写成「模组没注册」，那正是仓库反复踩过的假缺口。

**落点（文件）**：`host/RegistrySiteScanner.java`（加一个只读的「按制品给三态」出口，类文件字节从
`LoadClassSet#bytesOf` 取，不重新打开 jar）、`host/LoaderPipeline.java`（evidence 实现调它）。
成本要量：扫描是逐个 `.class` 读 ASM，排序期做一次等于把 convert 的读取量翻一倍，**必须先量再决定**
是否懒到「只有存在 mixin 目标的制品才扫」。

## 3. `data/minecraft/**` 覆盖：随 convert 阶段一起带出来

**不许在排序期第二次打开 jar**：`convert` 阶段已经用 `convert/SourceJar` 读过条目名，那条读取是唯一实现
（`entryNames()`，含嵌套视图的 `nestedJars()` + `sub()`）。要的是把「这个制品带不带 `data/minecraft/**`」
一个布尔随产物带出来。

**接口形状**：`Stage.Converted` 增加一列 `Map<String, LoadOrder.Signal> vanillaDataByArtifact`，
由 `convertOne` 在已有那次读取里算出来（`entryNames().stream().anyMatch(name -> name.startsWith("data/minecraft/"))`，
嵌套视图同样要查——JiJ 里的数据包覆盖同样算这个制品的）。

**落点（文件）**：`host/LoaderPipeline.java`（`convertOne` / `Stage.Converted` / `loadOrderEvidence`）。

## 4. 接完后的验证（两条用例，缺一不可）

1. **正例**：mixin 目标类在原版类集合里 → 生产入口（`LoaderPipeline#load`）把它排在第 1 档；
2. **反例**：索引里查不到该目标类 → 仍是第 3 档 + 一行「证据不足，按普通档」。

只有第一条的判据通常是从没触发过的那个方向——第 1 档今天恒不产出，正因为它一条都没有。

## 5. 不做的事

- 不改五档的先后顺序，也不改排序键（档位、依赖层深、制品文件名、mod id）。
- 不为第 1 档引入新的依赖图或新的制品元数据读取口：五档的证据仍只从这三处来。
- 不在排序期打开 jar、不新建索引、不复制 `RegistrySiteScanner` 的形态表。
