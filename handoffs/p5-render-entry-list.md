> **仓内这份是唯一来源**（`handoffs/p5-render-entry-list.md`）：改动只改这里，Drive 里的同名件只是历史交付物、不再更新；`plan/RenderTier#RENDER_PREFIXES` 与它的一致性由 `RenderTierDocSourceTest` 断言。

# P5 渲染入口清单（第一版，实测）

> 用途：`handoffs/p5-member-namespace-design.md` §4 的「渲染入口方法」与「渲染目标」两份名单。
> 状态：**先给规模与假阴性，再决定「全量接入」还是「已知名单 + 标注覆盖不足」**。本文件不含代码。
> 数据源：`libs/maps/mojmap-intermediary-a577a487.tiny`（mojmap → intermediary，7423 类行）、
> `D:/Minecraft/meta/versions/1.20.1-47.4.28/1.20.1-47.4.28.jar`（真实客户端 jar，7436 个 `.class`）、
> `mojang-java-runtime-epsilon…/bin/javap`（成员面）、`scripts/corpus-1201.tsv`（45 件语料 pin）。

## 1. 为什么必须按 mojmap 判（实测，不是推测）

```
$ awk -F'\t' '$1=="c" && index($2,"com/mojang/blaze3d/")==1 {n++} END {print n}' libs/maps/mojmap-intermediary-a577a487.tiny
128
$ awk -F'\t' '$1=="c" && index($2,"net/minecraft/client/renderer/")==1 {n++} END {print n}' …tiny
462
$ awk -F'\t' '$1=="c" && index($2,"net/minecraft/client/render/")==1 {n++} END {print n}' …tiny
0
$ grep -c $'^c\tcom/mojang/blaze3d/systems/RenderSystem\t' …tiny
0
```

| 项 | 值 |
| --- | --- |
| 映射表类行总数 | 7423 |
| mojmap `net/minecraft/client/render/**` | **0**（1.20.1 没有这个包；写它就是零覆盖） |
| mojmap `net/minecraft/client/renderer/**` | 462 |
| mojmap `com/mojang/blaze3d/**` | 128 |
| 上面 590 个类的 intermediary 名**仍带** `client/renderer` 或 `blaze3d` 标记 | **18** |
| 按 intermediary 前缀判 → **漏判** | **572 / 590 = 97%** |

原文样例（表里原样）：

```
c	com/mojang/blaze3d/Blaze3D	net/minecraft/class_3673
c	com/mojang/blaze3d/audio/Channel	net/minecraft/class_4224
c	com/mojang/blaze3d/systems/TimerQuery	net/minecraft/class_7168
c	com/mojang/blaze3d/platform/GlStateManager$BlendState	com/mojang/blaze3d/platform/GlStateManager$class_1017
```

前三条的 intermediary 名里**看不出任何渲染标记**；第四条是那 18 个「部分保留」的形态之一（外层明文、内层 `class_`）。

## 2. `RenderSystem` 不在映射表里——只从表生成 allowlist 会丢掉中心类

```
$ grep -c $'^c\tcom/mojang/blaze3d/systems/RenderSystem\t' …tiny
0
$ grep $'^c\t.*RenderSystem' …tiny | head -2
c	com/mojang/blaze3d/systems/RenderSystem$1	com/mojang/blaze3d/systems/RenderSystem$1
c	com/mojang/blaze3d/systems/RenderSystem$AutoStorageIndexBuffer	com/mojang/blaze3d/systems/RenderSystem$class_5590
```

`RenderSystem` 本体没有类行（表里只有两个嵌套）。它在真实 jar 里是**明文**存在的：

```
$ unzip -l 1.20.1-47.4.28.jar | grep "blaze3d/systems/RenderSystem.class"
   34751  … com/mojang/blaze3d/systems/RenderSystem.class
```

→ 结论：allowlist = 「映射表按 mojmap 前缀的 590 行」∪「客户端 jar 里实际存在的明文渲染类」
（jar 里 `com/mojang/blaze3d/**` 共 **23** 个条目，含 `RenderSystem`、`GlStateManager` 及 12 个嵌套、`TextureUtil`、`GlConst`、`GLX`）。
**jar 这一侧才是主来源**，映射表是补充。

## 3. 强判据层：RenderSystem 的线程判定与断言（实测成员面）

```
$ javap -p -cp 1.20.1-47.4.28.jar com.mojang.blaze3d.systems.RenderSystem | grep -cE "public |private static"
255
```

可在计划期当判据的一小组（原文）：

```
public static void initRenderThread();
public static void initRenderer(int, boolean);
public static boolean isInInitPhase();
public static boolean isOnRenderThread();
public static boolean isOnRenderThreadOrInit();
public static boolean isOnGameThread();
public static void assertInInitPhase();
public static void assertOnRenderThread();
public static void assertOnRenderThreadOrInit();
public static void assertOnGameThread();
public static void assertOnGameThreadOrInit();
```

- 这 6 个「入口/断言」义的方法才是判据，不是全部 255 个成员：`initRenderThread` / `initRenderer` 定「管线建立」这一点，
  `isOnRenderThread*` / `assertOnRenderThread*` 定「只在渲染线程」。
- **那一组的选择也要落进清单文件**（`entry-members=6`），不许在代码里数第二遍。

## 4. 弱判据层：包前缀（590 类）

`net/minecraft/client/renderer/**`（462）+ `com/mojang/blaze3d/**`（128）。用途：判「这个 owner 属于渲染目标」，
**不用来判「线程亲和」**——包归属不等于线程归属。

## 5. 假阴性风险（明写，别当成已覆盖）

| 风险 | 后果 | 处置 |
| --- | --- | --- |
| Sodium / Iris 替换整条渲染管线，大量调用**不经** `RenderSystem`（自有线程/队列） | 入口名单对它们基本无效 | 对它们只认「管线替换声明」这一条（`provides`/`depends` 命中已知 modid），**不许**用入口名单证明安全 |
| 包前缀只覆盖「名字里还看得出渲染」的类；590 个里 97% 在 intermediary 名上不可见 | 按 intermediary 判会漏 572 类 | 判据固定在 mojmap 侧 + jar 明文清单 |
| 渲染线程之外还有「渲染准备线程」（如 Sodium 的 chunk 构建线程） | 名单外的线程同样安全/不安全都无法判 | 该形态记 `RENDER_THREAD_AFFINITY_UNPROVEN`，不假装证明 |
| `RenderSystem` 的 255 个成员里绝大多数不是判据 | 误把「引用过 RenderSystem 就安全」当结论 | 只认 §3 的 6 个入口/断言方法 |

## 6. 决定（按项目经理要求，先看规模再定）

- 规模：**590 类 + 6 个入口成员**；清单由 `HostClassIndex`（jar 侧）+ 映射表（前缀侧）合成，仓里不写死字符串表。
- 本笔落地方式：**先接已知名单 + 明确标注覆盖不足**。摘要固定一行
  `render-entry-list coverage=known-only classes=590 entry-members=6 source=HostClassIndex+mapping-table`。
- 转「全量接入」的前置：① 上表第 1、3 条风险各有一份实测（Sodium/Iris 真实制品的调用面）；② §3 的 6 个入口成员在
  45 件语料上各被引用过至少一次（证明清单不是空转）；③ 第 4 条的误判率有数。三条都拿不出来就维持 known-only。
