# Unimute

把 **Fabric / Forge / NeoForge** 三类模组转换到同一种中间表示（UMIR），再由我们自己的宿主加载器执行。
目标版本先做 **Minecraft 1.20.1**。

三种上游加载器的 jar 只做**参考数据**（读描述符、读 API 签名、读映射表），不进运行期 classpath、
不当启动入口、不承担加载职责。启动动画、窗口标题、模组列表、日志品牌、以及
`Platform.isForge()` / `FabricLoader.getModContainer()` 这类身份查询，都由我们作答。

## 构建

需要 JDK 17+（本机实测用 `D:/Minecraft/meta/java_versions/mojang-java-runtime-epsilon-windows-x64-b374544c680d`）。

```bash
./gradlew staticCheck      # 静态检查（SC001–SC007），闸门在测试之前
./gradlew check            # 静态检查 + 全部契约测试
./gradlew entryJar         # 产出可分发入口 jar（见 scripts/entry-jar.sh）
```

本机内存只有 16 GB，**构建必须串行**：跑 `bash ~/.capy/work/unimute-build.sh <worktree>` 会抢共享锁
并带 `--max-workers=1`；同机并行多个 gradle 会以 native OOM 崩掉。

## 发行件

- 入口 jar：`bash scripts/entry-jar.sh` 产出，manifest 带 `bundled=` 与完整 `Main-Class`。
  **不要**用手工拼 `build/classes` 的 jar 代替它——那份没有 manifest 里的 `bundled` 字段，
  宿主会按「报告来源没有登记」拒绝装配。
- 启动一次（沙箱）：在隔离目录里用入口 jar + 真实客户端 jar + 库清单 + 映射表跑
  `dev.unimute.boot.UnimuteEntry`，命令与配方见 `scripts/`。
- 在 PCL2 / 官方启动器里用：把入口 jar 放进 `mods/`，并把 `bundled` 依赖一起放进去
  （PCL2 的版本 json 别名由 `boot/launcher` 产出，见 `src/main/java/dev/unimute/boot/launcher`）。

**永不指向用户的 `.minecraft`**：任何启动测试都在 `~/.capy/work/mc-sandbox/` 这类隔离目录里，
自带 `run` / `--gameDir`。

## 目录

| 路径 | 内容 |
| --- | --- |
| `contracts/clauses.json` | 契约条款登记表（每条必须挂接执行器） |
| `contracts/frozen-files.json` | 契约冻结清单（内容哈希，只有主 AI 维护） |
| `schema/umir-v1.schema.json` | 中间表示规范（唯一权威载体） |
| `src/main/java/dev/unimute/failure` | 失败三分法、拒绝码、台账码、拒绝记录 |
| `src/main/java/dev/unimute/convert` | 源加载器 → UMIR 转换器 |
| `src/main/java/dev/unimute/preflight` | 插槽解析、冲突预检、宿主索引 |
| `src/main/java/dev/unimute/inject` | 五类 Mixin 注解的真字节码变换 |
| `src/main/java/dev/unimute/host` | 类加载、注册、事件、入口点执行 |
| `src/main/java/dev/unimute/boot` | 引导链与启动器 |
| `records/` | 真实的决策记录（按轮次） |
| `docs/` | 规范、规则说明、每轮交付清单 |

## 已知缺口

**当前轮的缺口清单在 [`docs/known-gaps.md`](docs/known-gaps.md)**：哪一条是我们没实现（记我方债）、
哪一条是模组自己的问题、以及每条的恢复条件。看通过率之前先看这份——缺口件不计入通过率分子。

判据一句话：**缺口是债，不是通过。** `gaps>0` 的制品判决记 `REFUSED（我方债）`，
只有「模组冲突 / 模组重名 / 重复模组 / 不正常依赖」四类才算非我方问题。

## 验证口径

拒绝与崩溃必须三项同看，缺一不可：

1. 退出码（0 计划 / 1 拒绝 / 2 参数错 / 3 加载器崩溃）；
2. **stdout 里的判决行**（首行 `PASS` 或 `REFUSED`，其下逐条 `refusal 类别/码 clause=… subject=… detail=…`）；
3. 有没有 `Exception in thread "main"`——有就是崩了，无论退出码几。

**没有判决行 = 没跑起来，不是被拒绝。**
