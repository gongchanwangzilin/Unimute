# 跨版本符号表（version-table v1，数据）

某个 Minecraft 版本在**某个命名空间**里有哪些类、哪些成员（名字 + 描述符）。判定的代码里没有一行
`if (version == ...)`：加一个版本、换一套名字，都是加一份表。

| 表 | 类 | 成员 | 回答谁的引用 |
| --- | --- | --- | --- |
| `1.20.1-mojmap-*.tsv` | 38260（net/minecraft + com/mojang + 30824 个库类名） | 96612 | 类名是 mojmap 的制品；成员名是 mojmap 的引用 |
| `1.20.1-srg-*.tsv` | 同上 | 96612 | **Forge 1.20.1 制品**：类名 mojmap，成员名 SRG（`m_/f_`） |
| `1.21.1-mojmap-*.tsv` | 36522 | 111338 | Forge / NeoForge 1.21.1 制品（类与成员都是 mojmap） |
| `26.3-snapshot-2-mojmap-*.tsv` | 41999 | 145697 | 26.3 起的制品：客户端已去混淆，本表是 identity（名字原样取自 jar） |

为什么 1.20.1 有两份：Forge 1.20.1 的生产制品**类名是官方名、成员名是 SRG**。实测 `create-1.20.1-6.0.8`
里有 26090 处 `m_/f_` 成员引用、类引用全是 `net/minecraft/...` 官方名。拿 mojmap 表查这类制品的成员，
每条 SRG 名字都会「查不到」——那是把命名空间差异说成模组引用不存在。所以成员级判定要用 `srg` 这一份；
类级判定两份都行。

为什么 26.3 是 identity：那个版本的客户端 jar 本身就发布官方名（10445 个 `net/minecraft/` 类，无混淆名），
不需要映射表。**没有映射表是明确的一档**（`source.mappings.format=identity`），不是漏传参数；
它也让「加一个版本 = 一条命令」在去混淆版本上照样成立。注意 `26.3-66.1.9.jar` 是另一个构建
（11383 类），要与 snapshot 那份分开处理。

## 格式

`version-table v1`，制表符分隔，第一行 `# version-table v1`，八列：

```
CLASS    <owner>  -    -            <super>  <interfaces,>  <access>  <coverage>
METHOD   <owner>  <名> <描述符>      -        -               <access>  <coverage>
FIELD    <owner>  <名> <描述符>      -        -               <access>  <coverage>
```

- **super / interfaces 是记了的**（`hierarchy: true`），继承来的成员由消费方沿链解析；表本身只记
  「这个类自己声明了什么」。
- `coverage` 只声明 `net/minecraft/` 成员完整。库类（guava、fastutil、brigadier……）只收类名——
  它们的成员查询得到「未核」，不是「不存在」。`com/mojang/blaze3d` 的类与成员都在客户端 jar 里，
  照实收全。
- **同名是 identity，不是 absent**：官方映射没给名字的成员保留原名进表（1.20.1 有 1194 条，
  主要是 `<init>`/`<clinit>` 与私有助手）。

## 自述（每个产物旁边一份 `.properties`，manifest 里再写一遍）

条数（rows / classes / members）、内容指纹（`table.sha256` = 文件字节的 sha256，文件名前 8 位同源）、
来源（客户端 jar 名与 sha256、映射表名与 sha256、映射格式与映射到的类/成员数、identity 说明）、
生成者与生成日期。自述里不写绝对路径。

## 重新生成（官方来源，任何人可复算）

```bash
# 1.20.1 mojmap：Mojang 官方 client-mappings 直接扫官方客户端 jar
python tools/version-table/gen.py --version 1.20.1 --namespace mojmap \
  --jar D:/Minecraft/meta/versions/1.20.1-47.4.28/1.20.1-47.4.28.jar \
  --tiny <官方 client-mappings-1.20.1.txt> \
  --version-json D:/Minecraft/meta/versions/1.20.1-47.4.28/1.20.1-47.4.28.json \
  --libraries-root D:/Minecraft/meta/libraries --out-dir libs/version-tables

# 1.20.1 srg：先合成 official→srg（类名取官方名、成员名取 SRG），再同上换 --namespace srg
python tools/version-table/compose-mapping.py \
  --proguard <官方 client-mappings-1.20.1.txt> \
  --member-names libs/maps/mojmap-srg-780bea7c.tiny \
  --version 1.20.1 --out-dir libs/maps

# 26.3-snapshot-2：客户端已去混淆，不给 --tiny（identity）
python tools/version-table/gen.py --version 26.3-snapshot-2 --namespace mojmap \
  --jar D:/Minecraft/meta/versions/26.3-snapshot-2/26.3-snapshot-2.jar \
  --version-json D:/Minecraft/meta/versions/26.3-snapshot-2/26.3-snapshot-2.json \
  --libraries-root D:/Minecraft/meta/libraries --out-dir libs/version-tables

# 核对：抽 100 个符号，用真实客户端 jar 的字节逐个验存在性与描述符（identity 表省略 --mapping）
python tools/version-table/verify-symbols.py --table libs/version-tables/<表>.tsv \
  --jar <客户端 jar> --mapping <映射表> --sample 100
```

1.20.1 用的官方映射 sha256 是 `67bfc33e…`（与 `libs/maps/mojmap-intermediary-a577a487` 的
`source.mojmap.sha256` 同一个文件）；1.21.1 是 `140c4793…`。
