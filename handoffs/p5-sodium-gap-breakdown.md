# sodium 的 mixin 缺口逐条清单（构造自真实制品实跑日志）

来源：`sodium-fabric-0.5.13+mc1.20.1.jar`（含内嵌 fabric-api 子件）一次 `LoaderMain --run`，
日志 `~/.capy/work/logs/sodium-keys-20261213T013558.log`；
判决原文 `mod sodium registeredMixins=302 carriedMixins=222 gaps=80`。

## 缺口码 × 覆盖率状态

| 码 | coverage | 次数 |
| --- | --- | --- |
| MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT | INCOMPLETE | 58 |

## 按目标类聚类

| 码 | 目标类 | 次数 | 在索引里吗 | 日志给出的成员 | 下一个人要改什么 |
| --- | --- | --- | --- | --- | --- |
| MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT | `net.minecraft.class_775` | 18 | 逐类未取证（本轮只留存 indexed=7436 总数） | `method_3345()V`、`method_3347(Lnet/minecraft/class_1920;Lnet/minecraft/class_2338;Lnet/minecraft/class_4588;Lnet/minecraft/class_2680;Lnet/minecraft/class_3610;)V` | 目标名是 intermediary 名、宿主 jar 无此类 → 先判「索引投影缺失」，不是「类不存在」 |
| MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT | `net.minecraft.class_525` | 6 | 逐类未取证（本轮只留存 indexed=7436 总数） | `method_30296(Lnet/minecraft/class_7712;)Lcom/mojang/datafixers/util/Pair;`、`method_31130(Lnet/minecraft/class_310;Lnet/minecraft/class_437;)V` | 目标名是 intermediary 名、宿主 jar 无此类 → 先判「索引投影缺失」，不是「类不存在」 |
| MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT | `net.minecraft.class_4014` | 6 | 逐类未取证（本轮只留存 indexed=7436 总数） | `method_40087(Lnet/minecraft/class_3300;Ljava/util/List;Ljava/util/concurrent/Executor;Ljava/util/concurrent/Executor;Ljava/util/concurrent/CompletableFuture;Z)Lnet/minecraft/class_4011;` | 目标名是 intermediary 名、宿主 jar 无此类 → 先判「索引投影缺失」，不是「类不存在」 |
| MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT | `net.minecraft.class_3294` | 4 | 逐类未取证（本轮只留存 indexed=7436 总数） | `method_14489(Lnet/minecraft/class_2960;)Ljava/util/List;` | 目标名是 intermediary 名、宿主 jar 无此类 → 先判「索引投影缺失」，不是「类不存在」 |
| MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT | `net.minecraft.class_2477` | 4 | 逐类未取证（本轮只留存 indexed=7436 总数） | `method_29429()Lnet/minecraft/class_2477;`、`method_51465(Ljava/util/function/BiConsumer;Ljava/lang/String;)V` | 目标名是 intermediary 名、宿主 jar 无此类 → 先判「索引投影缺失」，不是「类不存在」 |
| MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT | `net.minecraft.class_6850` | 2 | 逐类未取证（本轮只留存 indexed=7436 总数） | `method_39969(Lnet/minecraft/class_1937;Lnet/minecraft/class_2338;Lnet/minecraft/class_2338;I)Lnet/minecraft/class_853;` | 目标名是 intermediary 名、宿主 jar 无此类 → 先判「索引投影缺失」，不是「类不存在」 |
| MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT | `net.minecraft.class_1065` | 2 | 逐类未取证（本轮只留存 indexed=7436 总数） | `method_45260(Ljava/lang/String;Lnet/minecraft/class_3288$class_7680;Lnet/minecraft/class_2561;)Lnet/minecraft/class_3288;` | 目标名是 intermediary 名、宿主 jar 无此类 → 先判「索引投影缺失」，不是「类不存在」 |
| MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT | `net.minecraft.class_315` | 2 | 逐类未取证（本轮只留存 indexed=7436 总数） | `method_1636()V` | 目标名是 intermediary 名、宿主 jar 无此类 → 先判「索引投影缺失」，不是「类不存在」 |
| MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT | `net.minecraft.class_7678` | 2 | 逐类未取证（本轮只留存 indexed=7436 总数） | `method_14453(Ljava/util/function/Consumer;)V` | 目标名是 intermediary 名、宿主 jar 无此类 → 先判「索引投影缺失」，不是「类不存在」 |
| MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT | `net.minecraft.class_6861` | 2 | 逐类未取证（本轮只留存 indexed=7436 总数） | （日志未给成员） | 目标名是 intermediary 名、宿主 jar 无此类 → 先判「索引投影缺失」，不是「类不存在」 |
| MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT | `net.minecraft.class_3304` | 2 | 逐类未取证（本轮只留存 indexed=7436 总数） | `method_29491(Ljava/util/List;)Ljava/lang/Object;` | 目标名是 intermediary 名、宿主 jar 无此类 → 先判「索引投影缺失」，不是「类不存在」 |
| MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT | `net.minecraft.class_3283` | 2 | 逐类未取证（本轮只留存 indexed=7436 总数） | （日志未给成员） | 目标名是 intermediary 名、宿主 jar 无此类 → 先判「索引投影缺失」，不是「类不存在」 |
| MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT | `net.minecraft.class_3288` | 2 | 逐类未取证（本轮只留存 indexed=7436 总数） | `method_14458()Lnet/minecraft/class_3262;` | 目标名是 intermediary 名、宿主 jar 无此类 → 先判「索引投影缺失」，不是「类不存在」 |
| MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT | `net.minecraft.class_3806` | 2 | 逐类未取证（本轮只留存 indexed=7436 总数） | （日志未给成员） | 目标名是 intermediary 名、宿主 jar 无此类 → 先判「索引投影缺失」，不是「类不存在」 |
| MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT | `net.minecraft.class_6306` | 2 | 逐类未取证（本轮只留存 indexed=7436 总数） | `method_40378(Ljava/lang/Thread;Lnet/minecraft/class_32$class_5143;Lnet/minecraft/class_3283;Ljava/util/Collection;Lnet/minecraft/class_2338;)Lnet/minecraft/class_6306;` | 目标名是 intermediary 名、宿主 jar 无此类 → 先判「索引投影缺失」，不是「类不存在」 |

## 机制（日志原文那一段）

每条 DEBT 行都带 `coverage=INCOMPLETE libs=? source=host-jar provenance=none`：本次索引只用宿主 jar（`indexed=7436`），
没并库，于是「找不到」无法与「我们没取到」区分，按既定判据只能落到 `MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT`（`Attribution.LoaderInternal`）。

**第一刀不是逐成员补映射，而是让 `coverage` 变 COMPLETE**：并库 + 成员级 mojmap↔intermediary 投影；
做完再跑同一件，才分得出「真不存在」与「我们索引缺」。
