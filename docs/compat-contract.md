# 版本契约（`contracts/compat.json`）

IDE 用它判「这个 jar 太旧/太新」；启动器的 `--version` 也读同一份。**字段名是接口**，改名等于改协议。

## 字段

顶层：

| 字段 | 值 |
| --- | --- |
| `schema` | 固定 `unimute-compat/1`（不认就拒绝，不猜） |
| `note` | 人读的说明（含 digest 算法的一句话，机器不读） |
| `items` | 五项，顺序固定 |

每一项：

| 字段 | 含义 |
| --- | --- |
| `id` | `loader` / `umir` / `cli` / `exitCodes` / `tsvColumns`，**五项缺一不可，顺序固定** |
| `version` | 该契约的版本串；`loader` 与 `umir` 从源码取，其余是手写整数 |
| `sources` | 定义它的文件（相对仓库根，`/` 分隔，有序） |
| `sha256` | 对 `sources` 按下面算法算出的内容哈希 |

## digest 算法（唯一实现：`dev.unimute.compat.CompatContract#digest`）

```
sha256(
  "unimute-compat/1\n"
  对 sources 里每一项按顺序：相对路径 + "\n" + 字节数(十进制) + "\n" + 文件原始字节 + "\n"
)
```

不含绝对路径、不含时间戳：同一棵树在任何机器上算出同一个值。

## 入口

```bash
java -cp <classpath> dev.unimute.compat.CompatContract --check    # 一致 → COMPAT ok items=5；否则逐条 drift + exit 1
java -cp <classpath> dev.unimute.compat.CompatContract --write    # 就地重算（version 也按源码重取）
java -cp <classpath> dev.unimute.compat.CompatContract --fields   # loader=… umir=… cli=… exitCodes=… tsvColumns=…
```

`--fields` 的输出就是启动器 `--version` 要读的三项（`loader` / `umir` / `cli`）的来源。

## 判据

`CompatContractTest`：

- `checkedInManifestMatchesTheTree` —— 仓库里这份清单必须与当前树一致；
- `changingACoveredFileWithoutBumpingTheVersionIsDrift` —— **改被覆盖文件的内容而不 bump 版本 → 必须报 drift**；
- `writeRecomputesDigestsAndRestoresConsistency` —— `--write` 既重算 digest 也重取可推导的 version；
- `fieldsAreTheNamesTheLauncherVersionFlagReads` —— 五项 id 与顺序固定。
