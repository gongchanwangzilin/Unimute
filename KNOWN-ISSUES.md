# 已知缺口（0.1.0）

这份清单是**发行件当前真实的边界**，不是免责声明。每一条都写了它挡在哪、影响谁、证据在哪。

## 一、会让游戏起不来的（最高优先，下一批必修）

### 1. 渲染路径的接口方法未落到实现类（发行基线 `e77400e1` 上必现）

用自己的类加载器启动 1.20.1 能走到**世界生成、存档与玩家进档**，随后在渲染初始化崩：

```
java.lang.AbstractMethodError: Receiver class net.minecraft.class_1059 does not define or
inherit an implementation of the resolved method 'abstract void method_4622()'
of interface net.minecraft.class_1061
  at class_1060.method_4622 <- class_310.method_1574 <- net.minecraft.client.main.Main.main
```

成因已定位：映射表里有 `fux(class_1061).e()V → method_4622` 这一行，但**没有** `fuu(class_1059).e()V` 这一行——接口名必须被传播到实现类上。修复在下一批次。

### 2. 方块注册期的成员名不一致（整合树头 `2b1ad550` 上必现，发行基线不含）

```
java.lang.NoSuchMethodError: 'com.mojang.serialization.Codec net.minecraft.class_2680.a(
    com.mojang.serialization.Codec, java.util.function.Function)'
  at class_2680.<clinit> <- class_2689.method_28484 <- class_2248.<init> <- class_2246.<clinit>
```

崩在方块注册期，**比第 1 条更早**。成因方向：继承链解析把声明处改对了名字，而调用点的 owner 是子类、没有按同一规则改，于是声明与调用各用一套名字。**所以 0.1.0 的发行件按 `e77400e1` 打包，不含带这个回归的提交。**

### 3. 启动参数缺失时给的是栈而不是码（发行件实测，观感问题）

**不带 `--gameDir` 直接跑发行件**会看到原始栈 `InvalidPathException: Illegal char '<' at index 0: <absent>`，而不是一行「缺参数 + 码」。原因是 `<absent>` 这个占位串被直接喂给 `Path.of`，而那次取值在 `try` 之外。

正常启动器一定会传 `--gameDir`，所以不影响实际使用；但首次手动试跑的人会撞上。正确形态是 `REFUSED / USAGE` 一行带码。已知，下一批修。

### 4. `scripts/entry-jar.sh` 会**静默**少打依赖，入口 jar 不是自包含的（发行前必看）

实测（`ced568c3` 上打包、当场跑）：

```
$ bash scripts/entry-jar.sh
入口 jar 依赖清单：asm.core=9.11.1 ... bundled=com.fasterxml.jackson.core:jackson-databind:2.23.0,...
$ unzip -l dist/unimute-boot-0.1.0.jar | grep -ci jackson
0
$ java -jar dist/unimute-boot-0.1.0.jar --selfCheck
Exception in thread "main" java.lang.NoClassDefFoundError: com/fasterxml/jackson/databind/ObjectMapper
	at dev.unimute.boot.ui.SplashMods.read(SplashMods.java:104)
```

**特性清单里写着 `bundled=…jackson…`，jar 里一个 jackson 类都没有。** 成因在解包那一行：`unzip -o -q "$jar" -d "$STAGE" 2>/dev/null || true` —— 解包失败被 `|| true` 吞掉，而写清单的那一步照旧把坐标写进去。于是「宣称打包了」与「真的打包了」之间没有任何判据。

规矩（下一批修）：解包那一步**不许 `|| true`**；打包完成后要**验证**清单里每个坐标在 jar 里至少有一个类，验证不过就失败退出。当前规避：把 jackson 三个包与 asm 三个包放进 `-cp` 一起启动。

## 二、模组转换/装载侧

- **45 件真实语料里 44 件转换零缺口**；剩 1 件（`touhoulittlemaid-1.5.3-forge+mc1.20.1.jar`）有 10 条缺口：1 条 `MIXIN_PLUGIN_UNSUPPORTED` + 9 条 SRG 命名空间的成员选择器。按本项目口径，缺口件记 **REFUSED（我方债）**，不算通过。
- **入口点执行未证明**：启动日志里只有 `entrypoints deferred pending=1`，没有 `entrypoints failed mod=… code=…`，也没有 `entrypoint reached`。也就是说「模组入口点被调用了」这件事在当前发行件上**没有正面证据**。
- **渲染类模组（Sodium / Iris / Embeddium / Oculus）完全未验证**，不声称可用。
- **`net.fabricmc` / `net.minecraftforge` / `org.spongepowered` 兼容垫片只覆盖到语料引用到的成员面**，未引用的上游成员按上游语义补齐但未逐一实测。

## 三、工具链与交付形态

- 发行件是**自包含入口 jar**（`dist/unimute-boot-0.1.0.jar`），**不含**客户端 jar、库清单与 Tiny v2 映射——这三样必须由启动器通过 `-Dunimute.mappings`、`-Dunimute.repoRoot` 提供。缺任意一项会带码拒绝，不会静默降级。
- `scripts/entry-jar.sh` **要求本机 Gradle 缓存存在**，缓存缺件时直接失败，不降级。
- 全量测试在发行基线 `e77400e1` 上是 **1108 tests / 91 failed**，在整合树头 `2b1ad550` 上是 **1212 / 101**。红的部分按归属层登记，不是「已修复」。

## 四、不在范围内（写清边界，不修）

需要修改我们本地 `.jar`、伪造内部构建环境、或删除校验器调用才能触发的形态，一律不在威胁模型内，只在此处登记边界。
