# 缺口诊断：`MIXIN_TARGET_MEMBER_UNRESOLVED`（Forge 官方名成员，成员级投影）

**一句话**：`architectury-9.2.14-forge` 那 9 条不是「目标不存在」，而是我们在**查表拼写**上对不上——
映射表的成员键是 **official 拼写**，`HostMemberProjection.resolve` 又固定把类名投到 **mojmap** 再去
**intermediary** 索引里查，于是「官方名 owner + 成员」这一类四条命名空间组合全部死在**类这一层**。
候选修法已经写过一版并被**回退**（有回归件），本文记录的是「已证事实」与「未证修法」，下一轮从这里接。

## 已证事实（可复核）

1. 映射表成员键是 official 拼写。`HostNameMappings.fromTinyV2` 里
   `methods.put(memberKey(owner, parts[2], parts[1]))`：owner = 混淆类 `dey`、名字 = 混淆名 `a`、
   描述符 = `Laif;Lbqz;Lclt;Lqr;)Ldes;`；表中的 `read`（mojmap 名）与 `method_12395`（intermediary 名）
   只是同一行的另外两列。
2. 投影表本身**能翻**这样的成员：同一张表下 `read` + mojmap 描述符 → `method_12395(Lnet/minecraft/class_3218;…)`。
   `join` 建出的 forward 表（mojmap 键）有 68666 条，说明数据齐。
3. 卡点在 `HostMemberProjection.resolve`：它拿 **mojmap 拼写的类名**（`net.minecraft.world.level.chunk.ChunkSerializer`）
   去 `index.facts(...)` 查，而默认路（只给 `--mappings`、不传 `--mojmap`）的索引键是 **intermediary**
   （`net.minecraft.class_2852`）。诊断行（临时加、已删）对 9 条逐条打印，四个组合全部失败：
   `intermediary->* = CLASS_NOT_MAPPED_AND_NOT_INDEXED`、`mojmap->* = CLASS_MAPPED_BUT_NOT_INDEXED`。
4. 命名空间组合的**真实分布**（`architectury-9.2.14-forge`）：
   `class_1538#tick()V`、`class_2852#read(...)`、`class_638#tickEntities()V`、`class_1540#tick()V`、
   `class_60#reload(...)`、`class_310#destroy()V` / `#run()V` —— 每一条都是「类已是 intermediary、成员写官方名」。

## 未证修法（**不许直接采用**）

- **候选 A**：在 `HostMemberProjection.resolve` 里「按索引里真实存在的拼写做声明检查，两种拼写都试一次，
  都不在仍然出原来那两枚 reason」。在锚件上量到 9 → 0，三条用例也写了（官方名命中 / 旧路不断 / 真不存在仍拒），
  但 32 件对比出现回归：**`lithium` 1 → 39**，新行形态是
  `宿主 intermediary 成员 field_27265:Lnet/minecraft/class_5573; 不在类上` —— 该回落把不属于这一格的行也带进了成员级。
  这一版**已回退**，未提交。
- **候选 B（更可能的形状）**：只在「原拼写查不到」那一格回落（即只服务官方名 owner），其余路径一字不动。
  **未实现、未验证**。
- `fabric-api` / `c2me` / `modernfix` 的「变差」数字**不可信**：那次 32 件对比的 `cls-base` 快照疑似在改动已编译的
  状态下抽取（modernfix 表里 5→126，重跑却是 157→126）。要重做。

## 下一轮必须做的事

1. **两棵树各自独立编译、各自记 `loader jar` 的 sha256**，对比表头带这两个 sha —— 否则「修前」可能已含改动。
2. 先按候选 B 收窄，再跑 32 件（本机有的那批；45 件里另外 13 件本机没有，**不许**把 32 件比例说成 45 件）。
3. 回归门槛：任何件 `MIXIN_TARGET_MEMBER_UNRESOLVED` 增加 → 不许推，除非逐行解释增加的那些**确实理应不可解析**。
4. 变好的件要留证：降到 0 的件至少各留一行「修前键 / 修后键」——否则将来没人知道它们是靠哪一处变好的，
   也没法排除「靠放宽判据变好」。
