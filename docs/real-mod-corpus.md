# 真实模组语料库

> **本表是 1.21.1 拒绝语料。** 表内制品声明的 Minecraft 版本是 1.21.1，而当前宿主索引与目标版本是 **1.20.1**。
> 所以它们在这条链上只会得到 `TARGET_VERSION_MISMATCH` 拒绝——那是**正确的拒绝**，不是缺陷，也不进通过率分子。
> 真正的通过率语料是 1.20.1 那 45 件（审查员按 Modrinth 官方 CDN 下载、登记 SHA-256，见 `~/.capy/work/corpus1201/ledger.tsv`）。

用途：给预检管道与转换器准备一份**可重复挑选**的真实制品清单，后续轮次按此表取样做端到端验证。

**与自动化测试的关系（2026-11-29 更新）**：本表最初只作文档。第四轮起，其中 8 个制品已被
`convert/RealArtifactTest` 纳入自动化：6 个 NeoForge 制品 + 1 个 Fabric（`ferritecore`）+ 1 个 Forge
（`ForgeConfigAPIPort`），测试逐个核对 SHA-256 并断言各自的结论码。其余制品仍然是**只登记、未测试**。
真实 jar 放在仓库外的 `~/.capy/work/round4/mods/`，不提交进仓库（体量与许可证）。

选取口径：Minecraft 1.21.1，按 Modrinth 下载量取前 30 名后逐个项目核对「该版本文件确实属于该加载器」，
每个加载器取 15 个，并尽量覆盖小（< 0.5 MB）/中（0.5–5 MB）/大（> 5 MB）三档。
下载源：Modrinth 官方 CDN（`https://cdn.modrinth.com/...`），表内 URL 即直链；
重新取某一行时请核对文件名与体量档，版本号变化后哈希必然变化。

## NeoForge（15 个）

| 名称 | slug | 版本 | 文件 | 大小 | 档 | 已下载核对 SHA-256 |
| --- | --- | --- | --- | --- | --- | --- |
| Sodium | `sodium` | mc1.21.1-0.8.14-beta.2-neoforge | `sodium-neoforge-0.8.14-beta.2+mc1.21.1.jar` | 1.24 MB | 中 | — |
| Iris Shaders | `iris` | 1.8.14-beta.1+1.21.1-neoforge | `iris-neoforge-1.8.14-beta.1+mc1.21.1.jar` | 2.42 MB | 中 | — |
| Entity Culling | `entityculling` | 1.12.2 | `entityculling-neoforge-1.12.2-mc1.21.1.jar` | 1.45 MB | 中 | — |
| Cloth Config API | `cloth-config` | 15.0.140+neoforge | `cloth-config-15.0.140-neoforge.jar` | 1.11 MB | 中 | 65e722e0d98431a07c45f8bdd8d529a217cc8c175fde1740248bd5c1b4f3c0d4 |
| FerriteCore | `ferrite-core` | 7.0.3-neoforge | `ferritecore-7.0.3-neoforge.jar` | 0.12 MB | 小 | — |
| Lithium | `lithium` | mc1.21.1-0.15.4-neoforge | `lithium-neoforge-0.15.4+mc1.21.1.jar` | 0.74 MB | 中 | — |
| ImmediatelyFast | `immediatelyfast` | 1.6.15+1.21.1-neoforge | `ImmediatelyFast-NeoForge-1.6.15+1.21.1.jar` | 0.35 MB | 小 | — |
| YetAnotherConfigLib (YACL) | `yacl` | 3.8.2+1.21.1-neoforge | `yet_another_config_lib_v3-3.8.2+1.21.1-neoforge.jar` | 1.07 MB | 中 | — |
| Xaero's Minimap | `xaeros-minimap` | neoforge-1.21.1-26.6.0 | `xaerominimap-neoforge-1.21.1-26.6.0.jar` | 2.09 MB | 中 | — |
| [ETF] Entity Texture Features | `entitytexturefeatures` | 7.2.7-neoforge-1.21 | `entity_texture_features-7.2.7-1.21-neoforge.jar` | 0.77 MB | 中 | — |
| Architectury API | `architectury-api` | 13.0.12+neoforge | `architectury-13.0.12-neoforge.jar` | 0.56 MB | 中 | — |
| Sodium Extra | `sodium-extra` | mc1.21.1-0.9.6-beta.1+neoforge | `sodium-extra-neoforge-0.9.6-beta.1+mc1.21.1.jar` | 0.46 MB | 小 | — |
| VeinMiner | `veinminer` | 2.14.0 | `veinminer-neoforge-2.14.0+1.21.1.jar` | 0.86 MB | 中 | — |
| [EMF] Entity Model Features | `entity-model-features` | 3.3.12-neoforge-1.21 | `entity_model_features-3.3.12-1.21-neoforge.jar` | 0.63 MB | 中 | — |
| Xaero's World Map | `xaeros-world-map` | neoforge-1.21.1-1.47.0 | `xaeroworldmap-neoforge-1.21.1-1.47.0.jar` | 1.36 MB | 中 | — |

下载直链：

- Sodium: https://cdn.modrinth.com/data/AANobbMI/versions/bTgVRS6I/sodium-neoforge-0.8.14-beta.2%2Bmc1.21.1.jar
- Iris Shaders: https://cdn.modrinth.com/data/YL57xq9U/versions/KduFYu4t/iris-neoforge-1.8.14-beta.1%2Bmc1.21.1.jar
- Entity Culling: https://cdn.modrinth.com/data/NNAgCjsB/versions/8uamSG2K/entityculling-neoforge-1.12.2-mc1.21.1.jar
- Cloth Config API: https://cdn.modrinth.com/data/9s6osm5g/versions/izKINKFg/cloth-config-15.0.140-neoforge.jar
- FerriteCore: https://cdn.modrinth.com/data/uXXizFIs/versions/x7kQWVju/ferritecore-7.0.3-neoforge.jar
- Lithium: https://cdn.modrinth.com/data/gvQqBUqZ/versions/DDUrRVCA/lithium-neoforge-0.15.4%2Bmc1.21.1.jar
- ImmediatelyFast: https://cdn.modrinth.com/data/5ZwdcRci/versions/EJzmEPZV/ImmediatelyFast-NeoForge-1.6.15%2B1.21.1.jar
- YetAnotherConfigLib (YACL): https://cdn.modrinth.com/data/1eAoo2KR/versions/7TVdVtxF/yet_another_config_lib_v3-3.8.2%2B1.21.1-neoforge.jar
- Xaero's Minimap: https://cdn.modrinth.com/data/1bokaNcj/versions/irjR7dHk/xaerominimap-neoforge-1.21.1-26.6.0.jar
- [ETF] Entity Texture Features: https://cdn.modrinth.com/data/BVzZfTc1/versions/1DVPB3a4/entity_texture_features-7.2.7-1.21-neoforge.jar
- Architectury API: https://cdn.modrinth.com/data/lhGA9TYQ/versions/xGfBrBzj/architectury-13.0.12-neoforge.jar
- Sodium Extra: https://cdn.modrinth.com/data/PtjYWJkn/versions/lNarSEh0/sodium-extra-neoforge-0.9.6-beta.1%2Bmc1.21.1.jar
- VeinMiner: https://cdn.modrinth.com/data/OhduvhIc/versions/KXXinkMl/veinminer-neoforge-2.14.0%2B1.21.1.jar
- [EMF] Entity Model Features: https://cdn.modrinth.com/data/4I1XuqiY/versions/197m3VoU/entity_model_features-3.3.12-1.21-neoforge.jar
- Xaero's World Map: https://cdn.modrinth.com/data/NcUtCpym/versions/SnQ4SoDe/xaeroworldmap-neoforge-1.21.1-1.47.0.jar

## Forge（15 个）

| 名称 | slug | 版本 | 文件 | 大小 | 档 | 已下载核对 SHA-256 |
| --- | --- | --- | --- | --- | --- | --- |
| Entity Culling | `entityculling` | 1.12.2 | `entityculling-forge-1.12.2-mc1.21.1.jar` | 1.45 MB | 中 | — |
| Cloth Config API | `cloth-config` | 15.0.140+forge | `cloth-config-15.0.140-forge.jar` | 1.11 MB | 中 | — |
| ImmediatelyFast | `immediatelyfast` | 1.6.15+1.21.1-forge | `ImmediatelyFast-Forge-1.6.15+1.21.1.jar` | 0.52 MB | 中 | — |
| Xaero's Minimap | `xaeros-minimap` | forge-1.21.1-26.6.0 | `xaerominimap-forge-1.21.1-26.6.0.jar` | 2.08 MB | 中 | — |
| [ETF] Entity Texture Features | `entitytexturefeatures` | 7.2.7-forge-1.21 | `entity_texture_features-7.2.7-1.21-forge.jar` | 0.95 MB | 中 | — |
| [EMF] Entity Model Features | `entity-model-features` | 3.3.12-forge-1.21 | `entity_model_features-3.3.12-1.21-forge.jar` | 0.80 MB | 中 | — |
| Xaero's World Map | `xaeros-world-map` | forge-1.21.1-1.47.0 | `xaeroworldmap-forge-1.21.1-1.47.0.jar` | 1.36 MB | 中 | — |
| Not Enough Animations | `not-enough-animations` | 1.12.7 | `notenoughanimations-forge-1.12.7-mc1.21.1.jar` | 1.78 MB | 中 | — |
| Just Enough Items (JEI) | `jei` | 19.76.1.483 | `jei-1.21.1-forge-19.76.1.483.jar` | 6.77 MB | 大 | — |
| 3D Skin Layers | `3dskinlayers` | 1.11.4 | `skinlayers3d-forge-1.11.4-mc1.21.1.jar` | 1.99 MB | 中 | — |
| Geckolib | `geckolib` | 4.9.5 | `geckolib-forge-1.21.1-4.9.5.jar` | 1.21 MB | 中 | — |
| Simple Voice Chat | `simple-voice-chat` | forge-1.21.1-2.6.27 | `voicechat-forge-1.21.1-2.6.27.jar` | 4.70 MB | 中 | — |
| Dynamic FPS | `dynamic-fps` | 3.11.4 | `dynamic-fps-3.11.4+minecraft-1.21.0-forge.jar` | 0.38 MB | 小 | — |
| Forge Config API Port | `forge-config-api-port` | v21.1.6-1.21.1-Forge | `ForgeConfigAPIPort-v21.1.6-1.21.1-Forge.jar` | 0.28 MB | 小 | — |
| Collective | `collective` | 1.21.1-8.88-fabric+forge+neo | `collective-1.21.1-8.88.jar` | 1.56 MB | 中 | — |

下载直链：

- Entity Culling: https://cdn.modrinth.com/data/NNAgCjsB/versions/OVcrvAda/entityculling-forge-1.12.2-mc1.21.1.jar
- Cloth Config API: https://cdn.modrinth.com/data/9s6osm5g/versions/XMYFN6Zc/cloth-config-15.0.140-forge.jar
- ImmediatelyFast: https://cdn.modrinth.com/data/5ZwdcRci/versions/WwLdDmNa/ImmediatelyFast-Forge-1.6.15%2B1.21.1.jar
- Xaero's Minimap: https://cdn.modrinth.com/data/1bokaNcj/versions/T0KItvO6/xaerominimap-forge-1.21.1-26.6.0.jar
- [ETF] Entity Texture Features: https://cdn.modrinth.com/data/BVzZfTc1/versions/UBs5bX42/entity_texture_features-7.2.7-1.21-forge.jar
- [EMF] Entity Model Features: https://cdn.modrinth.com/data/4I1XuqiY/versions/MhkC67xn/entity_model_features-3.3.12-1.21-forge.jar
- Xaero's World Map: https://cdn.modrinth.com/data/NcUtCpym/versions/AhZBnxuY/xaeroworldmap-forge-1.21.1-1.47.0.jar
- Not Enough Animations: https://cdn.modrinth.com/data/MPCX6s5C/versions/IzLYaaDA/notenoughanimations-forge-1.12.7-mc1.21.1.jar
- Just Enough Items (JEI): https://cdn.modrinth.com/data/u6dRKJwZ/versions/pVWhnCgS/jei-1.21.1-forge-19.76.1.483.jar
- 3D Skin Layers: https://cdn.modrinth.com/data/zV5r3pPn/versions/iy1HJPtp/skinlayers3d-forge-1.11.4-mc1.21.1.jar
- Geckolib: https://cdn.modrinth.com/data/8BmcQJ2H/versions/4aL0ZhTR/geckolib-forge-1.21.1-4.9.5.jar
- Simple Voice Chat: https://cdn.modrinth.com/data/9eGKb6K1/versions/GJpYKdHk/voicechat-forge-1.21.1-2.6.27.jar
- Dynamic FPS: https://cdn.modrinth.com/data/LQ3K71Q1/versions/ImqRkFSf/dynamic-fps-3.11.4%2Bminecraft-1.21.0-forge.jar
- Forge Config API Port: https://cdn.modrinth.com/data/ohNO6lps/versions/uz2Elwpw/ForgeConfigAPIPort-v21.1.6-1.21.1-Forge.jar
- Collective: https://cdn.modrinth.com/data/e0M1UDsY/versions/MOZ0Ulou/collective-1.21.1-8.88.jar

## Fabric（15 个）

| 名称 | slug | 版本 | 文件 | 大小 | 档 | 已下载核对 SHA-256 |
| --- | --- | --- | --- | --- | --- | --- |
| Fabric API | `fabric-api` | 0.116.18+1.21.1 | `fabric-api-0.116.18+1.21.1.jar` | 2.34 MB | 中 | — |
| Sodium | `sodium` | mc1.21.1-0.8.14-beta.2-fabric | `sodium-fabric-0.8.14-beta.2+mc1.21.1.jar` | 1.51 MB | 中 | — |
| Iris Shaders | `iris` | 1.8.14-beta.1+1.21.1-fabric | `iris-fabric-1.8.14-beta.1+mc1.21.1.jar` | 2.66 MB | 中 | — |
| Entity Culling | `entityculling` | 1.12.2 | `entityculling-fabric-1.12.2-mc1.21.1.jar` | 1.46 MB | 中 | — |
| Cloth Config API | `cloth-config` | 15.0.140+fabric | `cloth-config-15.0.140-fabric.jar` | 1.10 MB | 中 | — |
| FerriteCore | `ferrite-core` | 7.0.3-fabric | `ferritecore-7.0.3-fabric.jar` | 0.12 MB | 小 | — |
| Mod Menu | `modmenu` | 11.0.5 | `modmenu-11.0.5.jar` | 0.93 MB | 中 | — |
| Lithium | `lithium` | mc1.21.1-0.15.4-fabric | `lithium-fabric-0.15.4+mc1.21.1.jar` | 0.76 MB | 中 | — |
| ImmediatelyFast | `immediatelyfast` | 1.6.15+1.21.1-fabric | `ImmediatelyFast-Fabric-1.6.15+1.21.1.jar` | 0.33 MB | 小 | — |
| YetAnotherConfigLib (YACL) | `yacl` | 3.8.2+1.21.1-fabric | `yet_another_config_lib_v3-3.8.2+1.21.1-fabric.jar` | 1.08 MB | 中 | — |
| Fabric Language Kotlin | `fabric-language-kotlin` | 1.14.2+kotlin.2.4.21 | `fabric-language-kotlin-1.14.2+kotlin.2.4.21.jar` | 7.77 MB | 大 | — |
| Xaero's Minimap | `xaeros-minimap` | fabric-1.21.1-26.6.0 | `xaerominimap-fabric-1.21.1-26.6.0.jar` | 2.13 MB | 中 | — |
| [ETF] Entity Texture Features | `entitytexturefeatures` | 7.2.7-fabric-1.21 | `entity_texture_features-7.2.7-1.21-fabric.jar` | 0.77 MB | 中 | — |
| Architectury API | `architectury-api` | 13.0.12+fabric | `architectury-13.0.12-fabric.jar` | 0.57 MB | 中 | — |
| Sodium Extra | `sodium-extra` | mc1.21.1-0.9.6-beta.1+fabric | `sodium-extra-fabric-0.9.6-beta.1+mc1.21.1.jar` | 0.47 MB | 小 | — |

下载直链：

- Fabric API: https://cdn.modrinth.com/data/P7dR8mSH/versions/5SwzqWUu/fabric-api-0.116.18%2B1.21.1.jar
- Sodium: https://cdn.modrinth.com/data/AANobbMI/versions/S7r4WOXY/sodium-fabric-0.8.14-beta.2%2Bmc1.21.1.jar
- Iris Shaders: https://cdn.modrinth.com/data/YL57xq9U/versions/bAo1Qhte/iris-fabric-1.8.14-beta.1%2Bmc1.21.1.jar
- Entity Culling: https://cdn.modrinth.com/data/NNAgCjsB/versions/sbniofKw/entityculling-fabric-1.12.2-mc1.21.1.jar
- Cloth Config API: https://cdn.modrinth.com/data/9s6osm5g/versions/HpMb5wGb/cloth-config-15.0.140-fabric.jar
- FerriteCore: https://cdn.modrinth.com/data/uXXizFIs/versions/sOzRw3CG/ferritecore-7.0.3-fabric.jar
- Mod Menu: https://cdn.modrinth.com/data/mOgUt4GM/versions/6lgOkclV/modmenu-11.0.5.jar
- Lithium: https://cdn.modrinth.com/data/gvQqBUqZ/versions/N08Z8wog/lithium-fabric-0.15.4%2Bmc1.21.1.jar
- ImmediatelyFast: https://cdn.modrinth.com/data/5ZwdcRci/versions/aLnBqxFW/ImmediatelyFast-Fabric-1.6.15%2B1.21.1.jar
- YetAnotherConfigLib (YACL): https://cdn.modrinth.com/data/1eAoo2KR/versions/o3cDn8Vp/yet_another_config_lib_v3-3.8.2%2B1.21.1-fabric.jar
- Fabric Language Kotlin: https://cdn.modrinth.com/data/Ha28R6CL/versions/SKW1BTL3/fabric-language-kotlin-1.14.2%2Bkotlin.2.4.21.jar
- Xaero's Minimap: https://cdn.modrinth.com/data/1bokaNcj/versions/W4dcLcUs/xaerominimap-fabric-1.21.1-26.6.0.jar
- [ETF] Entity Texture Features: https://cdn.modrinth.com/data/BVzZfTc1/versions/AMUABkxD/entity_texture_features-7.2.7-1.21-fabric.jar
- Architectury API: https://cdn.modrinth.com/data/lhGA9TYQ/versions/WklfM1A0/architectury-13.0.12-fabric.jar
- Sodium Extra: https://cdn.modrinth.com/data/PtjYWJkn/versions/F1bh5wGE/sodium-extra-fabric-0.9.6-beta.1%2Bmc1.21.1.jar

## 判据（2026-11-29 定）

1. **45 件必须整组跑，不许抽样。** 分母是全部制品，分子只含「PASS(clean)」与四类非加载器问题
   （模组冲突 / 模组重名 / 重复模组 / 不正常依赖）；任何 `gaps > 0` 的制品记 REFUSED（加载器一侧），不进分子。
2. **转换层与执行层两个数分开报。** 「转换 + 预检出了计划」和「在真实 MC 里跑起来没崩」是两件事，
   合成一个数字会让判定正确掩盖跑不起来。对外报数一律两栏并列。
3. **1.21.1 语料只用于拒绝路径**：它的期望结论是 `TARGET_VERSION_MISMATCH`，永远不许记成通过。

## NeoForge 路径的真实覆盖面很小（2026-11-29 记）

1.20.1 时代几乎没有纯 NeoForge 制品：七件大模组（Create、Jade、balm、curios 等）的 NeoForge 构建
要么与时共用同一个 jar（`forge+neoforge` 标记），要么根本不存在 1.20.1 版本。所以 NeoForge 转换器
在 1.20.1 上的真实覆盖面就是那几件共 jar 制品，**不要按它的代码量排工作**：它能被覆盖的部分已经
被 Forge 路径挡住了大半。把预算放在 Fabric 与 Forge 两条真实路径上。

## 1.20.1 的 NeoForge 制品不带 `neoforge.mods.toml`（2026-12-12 记）

1. **结论**：1.20.1 的 NeoForge（47.x）与 Forge 共用 `META-INF/mods.toml`；
   `META-INF/neoforge.mods.toml` 是 1.20.2+ 才普及的文件名，**1.20.1 语料里不存在这种描述符**。
   任何「取一件 1.20.1 NeoForge 制品、从 `neoforge.mods.toml` 数依赖块」的做法在真实世界拿不到输入。
2. **调查方法（原样）**：Modrinth API `categories:neoforge` + `versions:1.20.1`，按下载排序取前 16 个项目
   （ferrite-core、immediatelyfast、entitytexturefeatures、collective、no-chat-reports、creativecore、
   sound-physics-remastered、modernfix、xaeros-world-map、simple-voice-chat、curios、jade、geckolib、
   kotlin-for-forge 等；另有 4 个项目 1.20.1 无 neoforge 构建），**逐件下载后解压**，检查
   `META-INF/neoforge.mods.toml` 是否在条目表里。
3. **命中数**：`META-INF/neoforge.mods.toml` = **0 / 16**；16 件全部是 `META-INF/mods.toml`。
   与本文件上一节「NeoForge 路径的真实覆盖面很小」是同一条事实的两面。
4. **候选件留档（候选，未入语料）**：
   - 制品：`geckolib-neoforge-1.20.1-4.4.9.jar`（GeckoLib 4 的 neoforge 构建，与语料里已有的
     `geckolib-fabric` / `geckolib-forge` 同族第三条）
   - SHA-256：`104bdd4a42f7c1eee791da3a3e79c1e65bd2318c1cbca38a7152795164bd13af`
   - 项目页 / 下载源：Modrinth `https://modrinth.com/mod/geckolib`（project id `8BmcQJ2H`）
   - 许可证：MIT
   - 描述符：`META-INF/mods.toml`，`modLoader="javafml"`、`loaderVersion="[47,)"`、
     `license="MIT"`、`displayName="GeckoLib 4"`；依赖块 `[[dependencies.geckolib]]` **2 块**
   - `LoaderClaims.select` 判定：`format=forge by=evidence hybrid=false`，证据级 `E3`
     （`[[mods]]` 声明 `modId=geckolib`；1 个 `@Mod` 类；56 个类引用 `net/minecraftforge`）。
     这不是误判——1.20.1 的 NeoForge 与 Forge 共用描述符与包名，`Format.inFamily()` 也把两者算同一家族。
5. **对「三类描述符各一件」那类证据任务的影响**：Fabric 与 Forge 两行可从语料直接得到真数；
   **NeoForge 那一行只能记「本语料不可得」**。若将来要真数，需要一次独立的语料扩编
   （把上面那件候选件入册并把「45 件」这个分母一起改），不要夹在证据任务里顺手做。

### 三条候选判据都分不开 1.20.1 的 Forge 与 NeoForge（同一次调查）

判据是「能不能把一件真实 1.20.1 NeoForge 件与同族 Forge 件分开」。样本用 GeckoLib 的三条同族构建
（fabric / forge / neoforge），对照语料里其余 Forge 系制品。**逐字段原文**（两份 `META-INF/mods.toml`，原样抄录）：

| 字段 | `geckolib-neoforge-1.20.1-4.4.9.jar` | `geckolib-forge-1.20.1-4.8.6.jar` |
| --- | --- | --- |
| 描述符条目 | `META-INF/mods.toml` | `META-INF/mods.toml` |
| `modLoader=` | `"javafml"` | `"javafml"` |
| `loaderVersion=` | `"[47,)"` | `"[47,)"` |
| `[[mods]] modId=` | `"geckolib"` | `"geckolib"` |
| `[[dependencies.geckolib]] modId=` | `"forge"`，`mandatory=true`，`versionRange="[47.1,)"` | `"forge"`，`mandatory=true`，`versionRange="[47.1,)"` |
| 依赖 `modId="neoforge"` | 无 | 无 |
| 条目 `net/neoforged/**` | 0 | 0 |
| 常量池引用 `net/neoforged/`（内部名）的类 | **0 / 237** | 0 |

三条候选判据的结果：

1. **依赖 modId 是 `neoforge` 还是 `forge`**：两份都是 `forge`。语料 45 件里**没有任何一件**声明依赖 `modId="neoforge"`。
2. **`loaderVersion` 区间**：两份都是 `[47,)`。语料里的取值是 `*`/`[28,)`/`[32,)`/`[41,)`/`[46,)`/`[47,)`，
   与「Forge 还是 NeoForge」无关。
3. **引用类是否落在 `net/neoforged/**`**：**内部名形式（`net/neoforged/`）在 45 件语料 + 候选件里 0 命中**
   （连条目都没有）。**更正（2026-12-12 身份笔实测）**：这个 0 只覆盖「内部名」形态——按 ASM 逐类扫常量池时，
   语料里有 **2 件以点号反射串**引用 NeoForge 面：`BadOptimizations-3.0.1-1.20.1` 的
   `PlatformMethods.class` 里有 `net.neoforged.fml.ModList`（配 `Class.forName`）、`modernfix-forge-5.28.9+mc1.20.1`。
   点号串里没有 `net/neoforged/` 这个子串，所以「按字节 grep 内部名」会漏掉它们。判据因此改成
   **内部名 + 点号反射串一起认**（`convert/NeoForgeIdentityReferences`），本节的 0 只能读作「内部名形态 0」。

结论：**1.20.1 的 NeoForge（47.x）就是 Forge 47.x 的分叉，描述符、包名、依赖 id 全部沿用 Forge 那套；
`net.neoforged` 包与 `neoforge.mods.toml` 都是 1.20.2+ 才出现。** 因此 1.20.1 上「这件是 Forge 还是 NeoForge」
**在制品自身里没有可判据**，唯一区分物是分发渠道的 loader 标签（Modrinth/CurseForge 的 tag、文件名里的
`neoforge`），那是**站外元数据**，不能当字节证据用（同一件 geckolib 的文件名写 neoforge、描述符写的还是 forge 依赖）。

身份答复的取法见 `docs/known-gaps.md`「1.20.1 的 Forge 系身份分不清 Forge 与 NeoForge」一节。

## 使用约定

1. 任何用这批制品产出的统计表都必须按 `AGENTS.md` 第 10 条标注：写明制品名、SHA-256 与下载来源，
   并且不得把样本结果写成「拒绝率」。
2. 只把 jar 放在 `~/.capy/work/round4/mods/` 一类工作目录，**不要提交进仓库**（体量与许可证）。
3. 目录不在时 `RealArtifactTest` 会跳过——这是刻意的（换机器不该无谓失败），但要让跳过变成失败，
   设置环境变量 `UNIMUTE_REAL_MODS_STRICT=1` 即可：CI 应当设置它，避免「真实制品端到端」静默变成没跑。
4. 一个制品的结论必须记录「到达阶段 + 具体码」，例如「转换阶段拒绝 / UNMAPPED_DECLARATIONS」，
   不接受「无法加载」这类笼统表述。
5. 语料库按加载器分层是有意的：Forge 制品目前没有转换器，属于已声明的能力缺口。
   2026-11-29 起这类制品按 `SOURCE_LOADER_UNSUPPORTED`（LOADER_DEFECT + 能力缺口桶）拒绝，
   不再是误导性的「找不到加载器元数据」；取样时直接记录该码，不要混进 Fabric/NeoForge 的统计里。
