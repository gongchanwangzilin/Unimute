# 版本符号表（跨版本数据，不是代码分支）

「某个 Minecraft 版本里有哪些符号」做成了**数据**：加一个版本 = 加一份表 + 在谱系里加一行，判定代码一行都不用动。

产物在 `src/main/resources/symtab/`，随入口 jar 发布；只读查询入口是
`dev.unimute.symtab.SymbolLookup`（命令行 `dev.unimute.symtab.SymbolQueryMain`）。

## 现在有几份

| 版本 | 命名空间 | 类 | 成员 | 别名 | 来源 |
| --- | --- | --- | --- | --- | --- |
| `1.20.1` | `intermediary` | 7413 | 95946 | 0 | `D:/Minecraft/meta/versions/1.20.1-47.4.28/1.20.1-47.4.28.jar` + Fabric `intermediary-1.20.1`（tiny v2） |
| `1.21.1` | `intermediary` | 8246 | 110746 | 0 | `D:/Minecraft/meta/versions/1.21.1-0.20.1/1.21.1-0.20.1.jar` + Fabric `intermediary-1.21.1`（tiny v1） |
| `26.3-snapshot-2` | `official` | 10445 | 138161 | 0 | `D:/Minecraft/meta/versions/26.3-snapshot-2/26.3-snapshot-2.jar`（去混淆，identity） |

两点读表的约定：

1. **「成员」列是作用域内的数**（只数 `net/minecraft/` 下的类）。整只 jar 的成员数写在 provenance 的
   `scope.scannedMembers` 里，1.20.1 是 96612、表里是 95946，差的那 666 条属于被排除的 23 个
   `com/mojang/**` 类——两个数都写出来，是为了让「表里怎么比 jar 少了」能自己解释，不用去猜。
2. **来源列是生成这台机器上的语料路径**，jar 本身没有入库（23–41 MB）。所以「重新生成」在别的机器上
   需要把对应 jar 放到同一路径，或者改 spec 里的 `source.path`；表本身不依赖这些路径。

每份表旁边有一份 `*.provenance.json`：**参数集**（spec 的原文与 sha256，只凭它加仓库里的生成器就能重跑）、
来源 jar 与映射表的路径和 sha256、生成时间、生成器自身的 sha256、作用域内外各多少类、
成员名「显式登记 / 沿继承传播 / 保留原名 / 别名 / 冲突」各多少条、内容指纹。

## 数据格式

规范文本（先 gzip 再落盘），行尾 `\n`，UTF-8：

```
unimute-symtab/1
version=<不透明版本标识>
namespace=<这张表的命名空间>
classes=<n>
members=<n>
aliases=<n>
C<TAB><owner>
M<TAB><owner><TAB><name><TAB><descriptor>
F<TAB><owner><TAB><name><TAB><descriptor>
A<TAB><kind><TAB><owner><TAB><name><TAB><descriptor>
```

- **按内容寻址**：文件名 `<version>--<sha12>.symtab.gz`，`sha12` 是**解压后**字节的 sha256 前 12 位。
  消费方读到指纹不符带码拒绝（`SYMTAB_CONTENT_FINGERPRINT_MISMATCH`）。「最新版」这种语义在这里不合法。
- **成员必须「名字 + 描述符」**：同名不同描述符的重载遍地都是，只按名字查会命中另一条。
- **别名**（`A` 行）：上游映射表偶尔在同一成员上登记两个名字（记录组件的 `comp_NNNN` 与方法名 `method_NNNN`，
  或多条接口各登记一个）。主名一份、另一个记别名，查哪个都算「有这个成员」。
  格式与读端都支持，但**现在这三份表的别名数都是 0**——把传播收窄到「可覆写的声明」之后，就不再有
  一个成员拿到两个名字的情形。保留这一格是因为它证明过的形态真实存在过（第一版 1.20.1 表有 132 条），
  换个映射来源就可能再出现；表头里 `aliases=0` 是明确的数，不是「没写」。
- **不做继承查找**：表里是**这个类自己声明的**成员。「类存在」推不出「成员存在」。

## 版本谱系

`lineage.json` 的 `versions` 数组是**唯一**的先后顺序来源。版本号是不透明标识——26.x 起换了编号方式，
任何按点号切分或按字典序比较的代码都会在那之前失效。`tables` 给出每个版本对应的表文件名。

## 查询的四种结局（不许混）

| 结局 | 码 | 含义 |
| --- | --- | --- |
| `PRESENT` | — | 表里有 |
| `ABSENT_IN_VERSION` | `SYMTAB_SYMBOL_ABSENT` | 表覆盖了这个版本，但确实没有这个符号 |
| `VERSION_NOT_COVERED` | `SYMTAB_VERSION_NOT_COVERED` | **没有这个版本的表**，没查 |
| `NOT_COMPARABLE_NAMESPACE` | `SYMTAB_NOT_COMPARABLE_NAMESPACE` | 有更早的表，但命名空间不同，硬比会把每个符号都算成新增 |
| `EARLIEST_KNOWN` | — | 谱系里它就是最早一版，没有更早的表可比，不下「新增」结论 |

「新增还是既有」只跟**命名空间相同**的、**紧邻**的更早版本比，并在 `baseline` 里点名是哪一版。

## 重新生成

```bash
python tools/symtab/gen_symtab.py --spec tools/symtab/specs/1.20.1.json --out src/main/resources/symtab
python tools/symtab/gen_symtab.py --spec tools/symtab/specs/1.21.1.json --out src/main/resources/symtab
python tools/symtab/gen_symtab.py --spec tools/symtab/specs/26.3-snapshot-2.json --out src/main/resources/symtab
```

生成器只读 jar 的类结构（常量池 + 字段表 + 方法表），不读代码段；**不重写也不改** `preflight/host` 那套宿主索引生成器。
为什么用 Python：这台机器不许编译（16 GB，一次 gradle 会让所有人的构建一起 native OOM），而这是纯数据产物。

重映射器的正确性靠一条自检，不靠「看起来对」：

```bash
python tools/symtab/gen_symtab.py --self-check-remap tools/symtab/specs/1.20.1-remap-check.json
```

它用同一份映射表把 1.20.1 的混淆 jar 重映射一遍，与仓里已有的
`libs/minecraft-1.20.1-intermediary.jar`（L3 的投影产物）逐个类、逐个成员比覆盖：
**96612 个成员单元，缺 0 个**（比的是「对照产物里的每个名字在我这里都能按主名或别名命中」，
不是逐字节相等——两个名字都登记在表里时，挑哪个都不算缺席）。

## 证据边界

- 26.3 那份只证明「去混淆版本可以被表达成一份普通数据（identity）」，**不证明**我们实现了 26.x 的垫片面。
- 成员名**只向上**传播，而且只沿「可覆写的声明」（实例的、非 private 的方法）：私有方法不是覆写关系，
  把它的名字搬到子类的公开同名方法上会造出假 PRESENT（实测 `class_1044.e()V` 是 private → `method_22604`，
  子类 `class_1059.e()V` 正确是 `method_4622`）。字段一律不传播——字段没有覆写。
- 表只覆盖客户端 jar 里 `net/minecraft/` 下的类。库提供的类型（brigadier / joml / guava）本来就不在 jar 里，
  不在统计内——把它们也算进来会冒出「26.3 新增了 com/mojang/math」这种假结论。
