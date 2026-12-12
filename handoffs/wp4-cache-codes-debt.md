# 债：加载缓存诊断码尚未登记进码表

**记录人**：UNIM-158（WP4 加载缓存）· 2026-12-12

## 现状

`src/main/java/dev/unimute/cache/CacheCodes.java` 里有 17 个码，全部只在本包与
`host/ModByteProjection` 的装配点产出/消费，**没有登记进 `src/main/java/dev/unimute/failure/HostCodes.java`**。

原因：`failure/**` 属 L1（契约与诊断）的独占路径，本线程 brief 未授权改它，故按「登记一个码就要有产出点、
新增产出点就要登记」这条留成显式债，而不是悄悄绕过去。

## 清单

| 码 | 谁产出 | 语义 |
| --- | --- | --- |
| `CACHE_HIT` | `LoadCache#fetch` | 命中（只进计数，不逐条印） |
| `CACHE_ENTRY_ABSENT` | `LoadCache#fetch` | 查不到（正常未命中） |
| `CACHE_ENTRY_CORRUPT` | `LoadCache#read` | 记录读坏了：删该条 + 印一行 |
| `CACHE_ENTRY_UNREADABLE` | `LoadCache#read` | 记录打不开（被占用等）：删该条 + 印一行 |
| `CACHE_ENTRY_KEY_MISMATCH` | `LoadCache#fetch` | 记录里的键与请求不一致：删该条 + 印一行 |
| `CACHE_ENTRY_EXPIRED` | `LoadCache#fetch` | 超过 TTL：删该条 + 印一行 |
| `CACHE_ARTIFACT_CHANGED` | `LoadCache#fetch/store` | 制品内容与键不一致：当未命中 / 不写入 |
| `CACHE_ARTIFACT_UNREADABLE` | `LoadCache#artifactSha256` | 制品读不出来：当未命中 |
| `CACHE_WRITE_FAILED` | `LoadCache#store` | 写记录失败（加载继续） |
| `CACHE_MOVE_FALLBACK` | `LoadCache#writeAtomically` | 平台不支持原子替换，退回普通替换 |
| `CACHE_DELETE_FAILED` | `LoadCache#delete/cleanupTemp` | 说要删、没删掉 |
| `CACHE_CONFIG_INVALID` | `LoadCache#ttlDays` | TTL 配置值读不懂，用默认 30 天 |
| `CACHE_CONFIG_UNREADABLE` | `LoadCache#open` | TTL 配置文件读不出来，用默认 30 天 |
| `CACHE_SWEEP_UNREADABLE` | `LoadCache#sweep` | 清理无法遍历 / 无法判断临时文件年龄 |
| `CACHE_SWEEP_DEFERRED` | `ModByteProjection#installLoadCache` | 覆盖根不自动清理 |
| `CACHE_SWEEP` | `LoadCache#sweep` | 清理结果一行：`expired= corrupt= orphan= kept=` |
| `CACHE_DISABLED` | `ModByteProjection` 装配点 | 键的必要分量算不出来，缓存停用 |

## 需要谁做

- **主 / L1**：把上表的码按现有格式登记进 `failure/HostCodes`（或按码族给出归属结论），
  并把 `CacheCodes` 的字面量改成引用登记表里的同名常量（SC009 的形态：不能让同一码有两份字面量定义）。
- 在此之前，这些码只出现在缓存自己的 `cache <码> …` 日志行里，不参与拒绝码统计（它们不是拒绝码）。
