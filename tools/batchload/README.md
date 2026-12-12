# `tools/batchload` — 不启动游戏的整组装载

用我们自己的装载入口（`dev.unimute.host.LoaderMain`，**不带 `--run`**）把一组制品一次性过一遍
转换 + 预检 + 补丁/垫片计划，输出每件一行判决。**不装载类、不跑入口点、不派发事件、不建 world**——
这是它与真机探针的分界。真机只用来验「进世界」那一跳。

## 跑法

```bash
python tools/batchload/batchload.py --group A --out handoffs     # 3 件（maid 组）
python tools/batchload/batchload.py --group B --out handoffs     # 45 件（全语料）
```

产出 `handoffs/batchload-<group>.txt`：

```
# batchload group=B (LoaderMain, no --run: no game, no world, no entrypoint)
# artifacts=45 loader.jar=… build.sha=4647b884
# host.jar=1.20.1-47.4.28.jar
# mappings=official-mojmap-intermediary-d725f882.tiny sha256=…
# corpus=corpus-scan (extracted trees, repacked per entry; jar sha256 != published artifact sha256)
# host-index coverage=… libs=… indexed=…
artifact=<名> verdict=<PASS|REFUSED|PARTIAL> refusal=<码|-> unmapped=<n> gaps=<n>
batch group=B artifacts=45 pass=… refused=… partial=… topcodes=<码:次数 …>
```

- `PASS`：计划产出、零缺口；`PARTIAL`：计划产出但 `gaps>0`（我们的债，照项目口径不算通过）；
  `REFUSED`：带码拒绝；`NO-VERDICT`：没跑起来（先查命令行，不许记成拒绝）。
- 每行的 `refusal=` 取产品自己打的 `REFUSED <file> code=…` 行，`topcodes` 只做计数，不产生新码。
- `unmapped=` 来自 `--dump-unmapped` 的台账行按件计数。

## 为什么语料要重打包

本机语料是解包目录（原始 jar 已解压），而 `LoaderMain` 收的是 jar。工具把目录按条目原样压回
`~/.capy/work/refm-jars/<名>.jar`（条目字节不变，时间戳固定 1980-01-01 以便复跑一致）。
因此**重打包 jar 的 sha256 与发布制品的 sha256 不同**，输出头部已写明；判决内容不受影响。

## 它不做什么

- 不启动游戏、不带 GL、不建 world、不跑入口点（没有 `--run`）。
- 不跑 gradle，不重打包我们的产物：用现成的 `~/.capy/work/dist-out/4647b884/unimute-loader.jar`。
- 不改变码表：拒绝码全部来自产品 stdout 的 `code=` 字段。

## B'（发布组合）

```bash
python tools/batchload/dedup_corpus.py                      # 生成 handoffs/batchload-B-dedup.txt + handoffs/batch-Bprime.list
python tools/batchload/batchload.py --group Bprime --list handoffs/batch-Bprime.list --out handoffs
```

规则：同一个 mod id 有 fabric 与 forge 两件时留 forge（补丁面按 Forge 47.4.28 建），只有 fabric 版就留它；
每一条丢弃都带「id 与归属制品」写进 dedup 文件，不静默。
