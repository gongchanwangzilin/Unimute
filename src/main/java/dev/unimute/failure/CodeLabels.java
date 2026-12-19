package dev.unimute.failure;

import dev.unimute.report.Buckets;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 码标签表：<b>一条码对应一段归属、一句人话、一条指路</b>。
 *
 * <p>存在理由：今天「谁的锅」写在 {@link AttributionTable}、「怎么说人话」写在 {@code HostCodes}、
 * 「怎么修」写在 295 个产出点各自的散文里，三处互不相认。后果是同一个码在拒绝行里印一种归因、
 * 在统计里进另一个桶（见 {@code handoffs/refusal-message-contract.md} 的 M3），而玩家读到的永远是码。
 *
 * <p>三条硬规矩：
 *
 * <ol>
 *   <li><b>表里没有的码不许产出</b>：{@link #require(String)} 取不到就抛，让「新码忘了写人话」
 *       在第一次产出时炸掉，而不是印一个玩家看不懂的字符串；</li>
 *   <li><b>人话里不许出现码与类名</b>：玩家要回答的是「我少了什么功能、要不要做点什么」，
 *       不是「加载器内部哪个枚举值成立」；</li>
 *   <li><b>归属决定指路的形状</b>：我方债写台账编号 + 模组作者无需改动；模组缺陷写要改哪个声明；
 *       冲突写两边制品；环境写装/升级哪一个。四种形状由 {@link RefusalLine} 校验。</li>
 * </ol>
 *
 * <p><b>本类只有一张表，没有按包的第二份。</b>新增码时的顺序是：先在这里登记，再加产出点——
 * 「登记一个码就要有产出点」的反向一半是「新增产出点就要登记」，两边必须对上。
 */
public final class CodeLabels {

    /** 一条码算谁的。与 {@link AttributionTable.Debt} 同义，但多一档「环境」：那不是谁的债，是条件不满足。 */
    public enum Owner {
        /** 我们没做到：能力缺口、判据错、索引不全、接线错。玩家不需要做任何事。 */
        LOADER_DEBT,
        /** 模组自己写坏了：声明不成形、自相矛盾、同一制品重复注册。 */
        MOD_DEFECT,
        /** 两件制品撞车：模组 id 重名、注册项 id 重名、provides 冒充。 */
        MOD_CONFLICT,
        /** 环境不满足：MC 版本、加载器版本区间、缺依赖、缺 java / 资源。 */
        ENVIRONMENT,
        /**
         * 我们坏了（不是我们没做）：加载器自身的记录或前提不成立，本次启动停止。
         *
         * <p>与 {@link #LOADER_DEBT} 的区别是行为：债是「继续加载、把放弃的列出来」，缺陷是「停下并请玩家交报告」。
         * 混用会让玩家以为「少个功能还能玩」，而我们其实已经停了。
         */
        LOADER_DEFECT,
        /**
         * 观察类：既不是谁的债，也不影响加载（例如「模组没声明它面向哪个版本」）。
         *
         * <p>它只出现在报告的一行里，不参与拒绝、不进缺口桶、不进 {@link AttributionTable}。
         * 硬塞进上面四档都会说谎：「我方债」要求我们欠了什么，「环境」要求条件不满足，而这里两者都不是。
         */
        OBSERVATION
    }

    /** 玩家那句话的长度上限：屏幕上三行以内读完。 */
    public static final int PLAYER_LIMIT = 120;

    /** 码形态：大写字母 + 下划线。人话里出现它，说明作者在跟开发者说话。 */
    private static final Pattern CODE_SHAPE = Pattern.compile("[A-Z][A-Z0-9]*_[A-Z0-9_]+");

    /** 人话里不该出现的词：「未知」既不说谁的锅、也不说影响什么，读了等于没读。 */
    private static final List<String> BANNED_PLAYER_WORDS =
            List.of("class_", "exception", "null", "未知错误", "未知");

    /**
     * 一条标签。
     *
     * @param code   稳定码名，必须与产出点引用的常量逐字一致
     * @param owner  归属，决定指路的形状；{@link Optional#empty()} 表示这个码<b>按定义</b>算不出归属
     *               （同一个码会在两档之间落），此时真归属只由产出点的
     *               {@link FailureClassifier#ownerOf(Attribution)} 给出，本表不折第二份
     * @param player 给玩家的一句话（≤ {@value #PLAYER_LIMIT} 字，不含码、不含类名）
     * @param fix    给对方的下一步；按 {@code owner} 有固定形状，见 {@link RefusalLine}
     * @param clause 条款号；环境类与事件类没有条款时写 {@code "-"}
     */
    public record Label(String code, Optional<Owner> owner, String player, String fix, String clause) {
        public Label {
            requireText(code, "label.code");
            if (owner == null) {
                throw new IllegalArgumentException("标签必须带归属槽位，算不出归属时写 Optional.empty(): " + code);
            }
            requireText(player, "label.player");
            if (player.length() > PLAYER_LIMIT) {
                throw new IllegalArgumentException(
                        "人话超过 " + PLAYER_LIMIT + " 字，屏幕上读不完: " + code + " (" + player.length() + ")");
            }
            requireSpeakable(player, code);
            requireText(fix, "label.fix");
            requireText(clause, "label.clause");
        }

        /**
         * 收 {@link Owner} 的次构造：表里绝大多数码的归属是确定的，登记时不必为它包一层
         * {@link Optional}。算不出归属的那几条用 {@link Optional#empty()} 的那个构造。
         */
        public Label(String code, Owner owner, String player, String fix, String clause) {
            this(code, Optional.of(owner), player, fix, clause);
        }
    }

    /** 取表时码不在册。继承 {@link IllegalArgumentException} 是为了落在既有的失败汇上，不另起体系。 */
    public static final class CodeLabelMissing extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;

        CodeLabelMissing(String code) {
            super("码 " + code + " 没有标签：新码必须先在 CodeLabels 登记归属/人话/指路，"
                    + "否则玩家只会看到一个字符串");
        }
    }

    private static final Map<String, Label> TABLE = table();

    private CodeLabels() {}

    private static Map<String, Label> table() {
        Map<String, Label> map = new LinkedHashMap<>();

        // ── 冲突类：两边都在，玩家该去掉一件 ───────────────────────────────────
        register(map, new Label(
                Refusals.MOD_ID_DUPLICATE, Owner.MOD_CONFLICT,
                "有两个模组用了同一个名字，游戏没办法同时装上它们。去掉其中一个再启动。",
                "去掉其中一个制品，或换成不重名的版本；两件制品见证据段。",
                "CLS-001"));
                register(map, new Label(
                Refusals.MIXIN_SLOT_EXCLUSIVE_CONFLICT, Owner.MOD_CONFLICT,
                "有两个模组要改写宿主里同一处代码，而且都要求独占，游戏没办法同时装上它们。去掉其中一个再启动。",
                "去掉其中一个制品，或换成不抢同一插槽的版本；抢同一个插槽的两个制品见证据段。",
                "CLS-001"));
        register(map, new Label(
                Refusals.PROVIDES_IMPERSONATES, Owner.MOD_CONFLICT,
                "这个模组声称自己是另一个模组，会和真正的那个冲突。去掉其中一个再启动。",
                "去掉声称方或被冒充方其中之一；两边 id 见证据段。",
                "CLS-001"));
        // 「两边撞在同一格」三兄弟：注册项 / 事件订阅 / 客户端钩子各一条。
        // 三者同族同出口（都从 Refusals.refuse 出去、都带 CLAUSE 记 CLS-022），所以文案同一形状：
        // 撞在哪一格、后果是互相顶掉、玩家去掉重复的那一处。
        register(map, new Label(
                Refusals.REGISTRY_DUPLICATE, Owner.MOD_CONFLICT,
                "这个模组把同一个注册项声明了两遍，两处互相顶掉，这次装载停在这里。",
                "去掉重复的那一处注册声明；注册表、完整 id 与两处位置见证据段。",
                "CLS-022"));
        register(map, new Label(
                Refusals.EVENT_DUPLICATE_SUBSCRIPTION, Owner.MOD_CONFLICT,
                "这个模组把同一个监听器订阅了同一类事件两遍，那回调会跑两次，这次装载停在这里。",
                "去掉重复的那一条订阅；事件类型、监听器与两处声明位置见证据段。",
                "CLS-022"));
        register(map, new Label(
                Refusals.CLIENT_DUPLICATE_HOOK, Owner.MOD_CONFLICT,
                "这个模组在同一个客户端钩子上挂了两条监听器，两条互相盖掉，这次装载停在这里。",
                "去掉重复的那一条钩子登记；钩子点与两处来源见证据段。",
                "CLS-022"));

        // ── 模组缺陷：作者要改，玩家只能等或换版本 ──────────────────────────────
        register(map, new Label(
                Refusals.REGISTRY_IDENTIFIER_REDECLARED, Owner.MOD_DEFECT,
                "这个模组把同一个注册项写了两遍，属于模组自身的问题；这件模组这次没有加载，需要作者修。",
                "删掉重复的那一处注册声明；同一个制品内同一 id 只允许声明一次。",
                "CLS-001"));
        register(map, new Label(
                Refusals.MOD_ID_DECLARED_TWICE, Owner.MOD_DEFECT,
                "这个模组文件把自己的名字写了两遍，属于模组自身的问题；这件这次没有加载。",
                "这一条是给作者看的：同一个制品里同一个模组标识只允许声明一次，"
                        + "外层与内嵌 jar 各写一份也算两遍。",
                "CLS-001"));
        register(map, new Label(
                Refusals.MOD_METADATA_AMBIGUOUS, Owner.MOD_DEFECT,
                "这个模组同时带了两套加载器描述，加载器不确定该按哪一套装，所以没有加载它；这是模组本身的问题，请向该模组作者报告。",
                "只保留与目标加载器对应的那一份描述文件，删掉另一份。",
                "CLS-006"));
        register(map, new Label(
                Refusals.MOD_METADATA_MISSING, Owner.MOD_DEFECT,
                "这个模组没有加载器能读懂的描述文件，因此装不上；这是模组本身的问题，请向该模组作者报告。",
                "补一份 fabric.mod.json / mods.toml / neoforge.mods.toml；加载器查过的三份与条目数见证据段。",
                "CLS-006"));
        register(map, new Label(
                Refusals.MOD_METADATA_UNREADABLE, Owner.MOD_DEFECT,
                "这个模组的描述文件读不出来（文件坏了），因此装不上。",
                "重新下载该制品；描述文件本身没坏的话不该出现这一条。",
                "CLS-006"));
        register(map, new Label(
                Refusals.TARGET_VERSION_MISMATCH, Owner.MOD_DEFECT,
                "这件模组是为另一个游戏版本做的，现在这版装不上；换成对应 1.20.1 的版本再启动。",
                "把制品描述里的游戏版本声明改成本加载器答的那一版（1.20.1），"
                        + "或换一件为 1.20.1 编译的制品；制品自己写的范围与加载器答的版本见证据段。",
                "CLS-028"));
        register(map, new Label(
                Refusals.TARGET_VERSION_UNKNOWN_LINE, Owner.LOADER_DEFECT,
                "这件模组要的加载器编号属于一代加载器还不认识的版本线，这次没有装载；"
                        + "它不是模组写错了，是加载器的编号表还没补到那一代。",
                "把 reports 目录里这次的启动报告交给加载器开发者，附上制品文件名；"
                        + "补上那一代编号后同一个制品就能直接再试。",
                "CLS-028"));
        register(map, new Label(
                Refusals.MAPPING_PROFILE_ABSENT, Owner.LOADER_DEFECT,
                "这个游戏版本还没有对应的版本档案，这次没有装载；它不是模组的问题，是加载器的档案还没做到这一版。",
                "把游戏目录里的启动报告与本次答的版本一并交给加载器维护者；补上这一版的档案后可以直接再试。",
                "CLS-028"));
        register(map, new Label(
                Refusals.VERSION_IDENTITY_ABSENT, Owner.LOADER_DEFECT,
                "加载器没有读到自己的版本声明文件，或里面没有要问的那一项，这次没有启动；"
                        + "这不是模组的问题，是加载器安装不完整或这张表缺了一行。",
                "重新安装完整的加载器发行包（版本声明文件跟着发行包走）；若刚补过身份，确认表里那一行在。",
                "CLS-028"));
        register(map, new Label(
                Refusals.COMPAT_MANIFEST_ABSENT, Owner.LOADER_DEFECT,
                "加载器没有读到自己的版本身份文件，这次没有启动；这不是模组的问题，是加载器安装不完整。",
                "重新安装完整的加载器发行包（版本身份文件跟着发行包走）；不要只替换单个 jar。",
                "CLS-028"));
        register(map, new Label(
                Refusals.NOT_A_FORGE_MOD_ARTIFACT, Owner.MOD_DEFECT,
                "这个包按 Forge 装载，但里面没有能读的 Forge 描述，因此装不上。",
                "确认发布的是 Forge 版本的包（mods.toml 在 META-INF 下）。",
                "CLS-006"));
        register(map, new Label(
                Refusals.NOT_A_NEOFORGE_MOD_ARTIFACT, Owner.MOD_DEFECT,
                "这个包按 NeoForge 装载，但里面没有能读的 NeoForge 描述，因此装不上。",
                "确认发布的是 NeoForge 版本的包。",
                "CLS-006"));
        register(map, new Label(
                Refusals.STAGE_OUTCOME_UNKNOWN, Owner.LOADER_DEBT,
                "加载流程走到最后没给出结论，这次装载停住了。",
                "这是加载器自己的漏档，模组作者不用改；请把日志里的阶段名报给加载器开发者。",
                "CLS-004"));
        register(map, new Label(
                Refusals.MOD_ARCHIVE_UNREADABLE, Owner.MOD_DEFECT,
                "这个模组文件损坏或下载不完整，读不出来；这件模组这次没有加载。重新下载一次再试。",
                "重新下载该制品；还失败就是包本身坏了，不是加载环境的问题。",
                "CLS-006"));
        register(map, new Label(
                Refusals.AT_SLICE_ID_UNKNOWN, Owner.MOD_DEFECT,
                "这个模组指向一个不存在的注入片段，属于模组自身的问题；这件模组这次没有加载。",
                "把 @At(id=…) 改成该目标方法上真实存在的 slice id，或删掉这一条注入。",
                "CLS-005"));
                        register(map, new Label(
                Refusals.MIXIN_REQUIRE_COUNT_UNMET, Owner.MOD_DEFECT,
                "这个模组要求的注入处数没有全部找到，差的那几处不会生效；这件模组这次没有加载。",
                "把 require=… 改成该目标方法上真实存在的匹配数，或删掉这条注入声明。",
                "CLS-005"));
        register(map, new Label(
                Refusals.DEPENDENCY_CYCLE, Owner.MOD_DEFECT,
                "这些模组互相依赖成环，排不出加载顺序，装不上。",
                "去掉环上的一个依赖声明（环上的 id 序列见证据段）。",
                "CLS-002"));

        // ── 两档之间的码：owner 为空 ─────────────────────────────────────────────
        // 同一个码按定义会在两档之间落，表里填哪一档都有一半是假话，所以这里留 Optional.empty()：
        //   素材不全（DependencyGraph.java:626 tiersInvisible）= 我们没看清夹带清单 = 算我们；
        //   六档真落空（DependencyGraph.java:651 unresolvable）= 包里确实缺这个依赖 = 模组缺陷。
        // 真归属只由产出点的 FailureClassifier.ownerOf(Attribution) 算，本表不折第二份。
        // 「算我们」那一档落的是 LOADER_DEFECT（tiersInvisible 传 reproducibleWithoutAnyMod=true），
        // 不是 LOADER_DEBT —— 债是「没做、继续加载」，这条是「我们的判据前提不成立」，两件事；
        // 文案因此不许写死「我方债」，只写「归我们」。
        // 空 owner 的码必须进 empty 白名单（CodeLabelRequireTest 断言白名单恰等于这一条）：
        // 白名单是「按定义算不出归属」的登记处，不是「懒得填」的口袋。
        register(map, new Label(
                Refusals.DEPENDENCY_UNRESOLVABLE, Optional.empty(),
                "这个模组声明的某个必需依赖没有装上：可能加载器没看清它自带的夹带清单，也可能包里真的缺它。",
                "素材不全时算加载器侧：debt=<待分配>，模组作者无需改动，把游戏目录里的报告交给维护者，"
                        + "先看装配层点名的 missingBundled 是哪几件；六档真落空时算模组那边："
                        + "核对这个依赖是否装好，或换成声明了兼容范围的版本。"
                        + "两处判定见 DependencyGraph.java:626（素材不全）与 DependencyGraph.java:651（真落空）。",
                "CLS-006"));

        // ── 我方债：玩家什么都不用做 ───────────────────────────────────────────
        register(map, new Label(
                Refusals.ENTRYPOINT_METHOD_REFERENCE_UNSUPPORTED, Owner.LOADER_DEBT,
                "这个模组用了 Fabric 支持的一种入口写法，加载器还没支持；游戏可以继续，这个模组的初始化不会执行。",
                "模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-004"));
        register(map, new Label(
                Refusals.MIXIN_SLICE_MALFORMED, Owner.MOD_DEFECT,
                "这个模组写的一段注入范围自相矛盾（端点指不到一条指令，或起止方向反了），游戏没有启动。",
                "改成端点能对上一条真实指令的范围，或换成修好这个范围的版本；矛盾的端点见证据段。",
                "CLS-005"));
        register(map, new Label(
                Refusals.UNMAPPED_DECLARATIONS, Owner.LOADER_DEBT,
                "这个模组有一些声明，加载器还没能承接；游戏可以继续，那几项声明不会生效。",
                "模组作者无需改动。逐条缺口的清单见 --dump-unmapped 输出。",
                "CLS-006"));
        register(map, new Label(
                Refusals.ENTRYPOINT_NOT_REACHED, Owner.LOADER_DEBT,
                "这个模组声明了自己的入口，但这次启动没有执行到，游戏可以继续；原因见同一条的下一行。",
                "模组作者无需改动。原因由同一制品上更具体的那条明细给出。",
                "CLS-004"));
                // 归属=我方缺陷（主导者 2026-11-30 裁定）：trace 自身不合法，走 INTERNAL_DEFECT 那条路，整件停下。
        // 不记「我方债」——债是「没做、继续加载」，这条是「我们坏了、停机请人交报告」，两件事。
        // 归属=冲突（主导者 2026-11-30 裁定）：注册项重名，整件拒绝是对的，改的是归因不是行为。
        // 待 L1 把 AttributionTable 那一栏同步改成 MOD_CONFLICT；该码目前还没有产出点（附录 D）。
        
        // ── 能力缺口家族（69 条，逐条人话；族别决定「整件拒」还是「带缺口继续」）──

        // evidence: 声明原文 + 位置指针 + 我们的解析失败点
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_MALFORMED.code(), Owner.MOD_DEFECT,
                "这个模组有一条注入声明写得不完整，读不出它要改哪里；这件模组这次没有加载。",
                "补上完整的成员名与括号里的签名；改完会过注入目标解析这一关。",
                "CLS-005"));

        // evidence: 目标成员原文（构造器/静态初始化）+ 该类的字节码入口
        
        // evidence: 处理器返回类型原文 + 目标类型 + 我们判不了宽度的那一步
        register(map, new Label(
                CapabilityGapCodes.Code.HANDLER_COERCION_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组的注入处理器要求把返回值转成另一种类型，加载器判断不了该转多宽；游戏可以继续，那一处注入不会生效。",
                "模组作者无需改动。",
                "CLS-005"));

        // evidence: 重映射表条目原文 + 我们索引里该类型的键
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_TARGET_TYPE_REFERENCE_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组的重映射表里有一条类型引用，加载器解析不出；游戏可以继续，依赖它的那处注入不会生效。",
                "模组作者无需改动。",
                "CLS-005"));

        // evidence: 目标类名 + 索引类数 + 覆盖来源与指纹
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_TARGET_CLASS_UNRESOLVED.code(), Owner.LOADER_DEBT,
                "这个模组要改的类不在加载器这次看到的游戏类里；游戏可以继续，相关功能不会生效。",
                "模组作者无需改动。",
                "CLS-005"));

        // evidence: 签名原文 + 换算失败的那个类型
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_TARGET_DESCRIPTOR_UNTRANSLATED.code(), Owner.LOADER_DEBT,
                "这个模组写的成员签名，加载器没能换算到游戏那一侧的名字，所以对不上；游戏可以继续，那处注入不会生效。",
                "模组作者无需改动。",
                "CLS-005"));

        // evidence: 模组声明的签名 + 宿主同名成员的签名
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_TARGET_SIGNATURE_MISMATCH.code(), Owner.MOD_DEFECT,
                "这个模组声明的方法签名在游戏里不存在；这件模组这次没有加载。",
                "把声明的方法签名改成宿主里真实存在的那一条。",
                "CLS-005"));
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_TARGET_SIGNATURE_NOT_PROVEN.code(), Owner.LOADER_DEBT,
                "有个注入目标的名字和参数对不上，但这次加载器没把宿主的类看全，还不能断定是模组写错了。",
                "这是加载器自己的视野问题：把宿主那份完整索引（含全部库）带上再跑一次，看这一条还在不在。",
                "CLS-005"));
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_NOT_PROVEN.code(), Owner.LOADER_DEBT,
                "有个注入目标的方法没找到，但这次加载器没把宿主的类看全，查不到不等于不存在。",
                "这是加载器自己的视野问题：把宿主那份完整索引（含全部库）带上再跑一次。",
                "CLS-005"));

        // evidence: 候选重载列表 + 选择器原文
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_AMBIGUOUS.code(), Owner.LOADER_DEBT,
                "这个模组的目标方法有多个同名重载而它没写签名，加载器不能替它挑；游戏可以继续，那处注入不会生效。",
                "模组作者无需改动。",
                "CLS-005"));

        // evidence: 成员的 access 标记 + 放宽规则是否命中
        
        // evidence: 通配原文 + 我们算出的命中数
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_TARGET_WILDCARD_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组用带通配符的目标写法，加载器还没有一次打多处的通道；游戏可以继续，那些目标不会生效。",
                "模组作者无需改动。",
                "CLS-005"));

        // evidence: 正则原文 + 我们试过的匹配方式
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_TARGET_SELECTOR_REGEX_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组用正则表达式挑注入目标，加载器还不解释正则；游戏可以继续，那处注入不会生效。",
                "模组作者无需改动。",
                "CLS-005"));

        // evidence: 成员名与签名 + 索引覆盖类数 + 查过的父类层数
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_UNRESOLVED.code(), Owner.LOADER_DEBT,
                "这个模组要改的成员，在加载器这次看到的游戏类里找不到；游戏可以继续，相关功能不会生效。",
                "模组作者无需改动。",
                "CLS-005"));

        // evidence: 已探查的层级 + 父链
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_TARGET_INHERITED_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组的目标成员在更上层的父类里，而加载器只查到一层；游戏可以继续，那处注入不会生效。",
                "模组作者无需改动。",
                "CLS-005"));

        // evidence: 目标原文 + 覆盖结论 + 索引类数
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_REQUIRED_TARGET_NOT_PROVEN_ABSENT.code(), Owner.MOD_DEFECT,
                "这个模组声明为必须的目标，加载器没找到，视野也没法证明它一定不在；这件模组这次没有加载，这是模组本身的问题，请向该模组作者报告。",
                "核对并改成宿主里真实存在的目标，或把它标成可选。",
                "CLS-005"));

        // evidence: 目标成员原文 + 宿主成员表查询结果
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_REQUIRED_TARGET_UNRESOLVED.code(), Owner.MOD_DEFECT,
                "这个模组要求必须注入的目标解析不到，位置写错了；这件模组这次没有加载。",
                "改成宿主成员表里真实存在的目标。",
                "CLS-005"));

        // evidence: 条款表路径 + 本次读到多少条
        register(map, new Label(
                CapabilityGapCodes.Code.CLAUSE_REGISTRY_UNAVAILABLE.code(), Owner.LOADER_DEBT,
                "加载器自己的条款表没读到，拒绝理由里的条款号可能查不到；游戏可以继续，这是加载器的问题，请向加载器开发者报告。",
                "模组作者无需改动。",
                "CLS-010"));

        // evidence: 身份三栏里哪几栏缺 + 元数据入口位置
        register(map, new Label(
                CapabilityGapCodes.Code.MOD_IDENTITY_UNKNOWN.code(), Owner.LOADER_DEBT,
                "这份制品的身份没读全，游戏可以继续，只是模组列表里那几栏会留空。",
                "模组作者无需改动。",
                "CLS-006"));

        // evidence: 待补证据
        register(map, new Label(
                CapabilityGapCodes.Code.UI_BRAND_TITLE_FAILED.code(), Owner.LOADER_DEBT,
                "窗口标题没能换成加载器的标题，游戏可以继续，你会看到游戏原来的标题。",
                "模组作者无需改动。",
                "-"));

        // evidence: 待补证据
        register(map, new Label(
                CapabilityGapCodes.Code.UI_BRAND_TITLE_THREAD_UNPROVEN.code(), Owner.LOADER_DEBT,
                "窗口标题的改动没有可验证的证据，游戏可以继续，只是标题可能还是原来的。",
                "模组作者无需改动。",
                "-"));

        // evidence: 描述符路径 + 我们查过的三份描述符
        
        // evidence: 入口声明原文 + 参数形态
        register(map, new Label(
                CapabilityGapCodes.Code.ENTRYPOINT_ARGUMENT_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组的入口需要一种启动参数，加载器还不支持；游戏可以继续，它的初始化可能拿不到这些参数。",
                "模组作者无需改动。",
                "CLS-004"));

        // evidence: 注解原文 + 出现次数
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_INJECTOR_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组用了加载器还不支持的注入注解；游戏可以继续，那几处注入不会生效。",
                "模组作者无需改动。",
                "CLS-005"));

        // evidence: 配置里要求的次数 + 配置文件路径
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_REQUIRE_COUNT_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组要求每处注入至少命中若干次，加载器还没有这个计数能力；游戏可以继续，那处注入不会生效。",
                "模组作者无需改动。",
                "CLS-005"));

        // evidence: 注入点原文 + 我们的词表
        register(map, new Label(
                CapabilityGapCodes.Code.AT_KIND_UNKNOWN.code(), Owner.LOADER_DEBT,
                "这个模组用的注入点种类，加载器还不认识；游戏可以继续，那处注入不会生效。",
                "模组作者无需改动。",
                "CLS-005"));

        // evidence: 平移写法的原文
        register(map, new Label(
                CapabilityGapCodes.Code.AT_SHIFT_BY_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组要求注入点按指令条数平移，加载器只支持向前和向后两个方向；游戏可以继续，那处注入不会生效。",
                "模组作者无需改动。",
                "CLS-005"));

        // evidence: 元素原文与它所在的注入点
        register(map, new Label(
                CapabilityGapCodes.Code.AT_ELEMENT_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组在注入点上写了加载器还不支持的元素；游戏可以继续，那处注入不会生效。",
                "模组作者无需改动。",
                "CLS-005"));

        // evidence: 区间原文与元素名
        register(map, new Label(
                CapabilityGapCodes.Code.SLICE_ELEMENT_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组在注入区间上写了加载器还不支持的元素；游戏可以继续，那处注入不会生效。",
                "模组作者无需改动。",
                "CLS-005"));

        // evidence: 端点原文
        register(map, new Label(
                CapabilityGapCodes.Code.SLICE_SPECIFIER_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组要求把一整段区间都算进去，加载器只支持收敛到一条指令；游戏可以继续，那处注入不会生效。",
                "模组作者无需改动。",
                "CLS-005"));

        // evidence: 注解原文 + 元素名
        register(map, new Label(
                CapabilityGapCodes.Code.ELEMENT_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组用了加载器还不支持的注解元素；游戏可以继续，那处注入不会生效。",
                "模组作者无需改动。",
                "CLS-005"));

        // evidence: 数组原文 + 目标个数
        register(map, new Label(
                CapabilityGapCodes.Code.SELECTOR_TARGET_ARRAY_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组用数组形式列出了多个注入目标，加载器还没支持；游戏可以继续，那些目标不会生效。",
                "模组作者无需改动。",
                "CLS-005"));

        // evidence: 放宽文件的条目数 + 包内路径
        register(map, new Label(
                CapabilityGapCodes.Code.ACCESS_WIDENER_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组用放宽文件开放了私有成员，加载器还不处理这种文件；游戏可以继续，依赖它的功能可能出错。",
                "模组作者无需改动。",
                "CLS-006"));

        // evidence: 插件配置原文 + 类名
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_PLUGIN_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组带了会改注入集合的插件，加载器不在流程里执行它；游戏可以继续，实际生效的注入可能和它预期不同。",
                "模组作者无需改动。",
                "CLS-005"));

        // evidence: 嵌套条目名 + 内层描述符
        register(map, new Label(
                CapabilityGapCodes.Code.NESTED_JAR_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组把依赖打在自己的包里，加载器还没展开这一层；游戏可以继续，内层声明不会生效。",
                "模组作者无需改动。",
                "CLS-006"));

        // evidence: 适配器声明原文
        register(map, new Label(
                CapabilityGapCodes.Code.LANGUAGE_ADAPTER_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组用一种非 Java 语言写的入口，加载器还没有对应的适配层；游戏可以继续，它的初始化不会执行。",
                "模组作者无需改动。",
                "CLS-006"));

        // evidence: 声明条目数 + 包内路径
        register(map, new Label(
                CapabilityGapCodes.Code.ACCESS_TRANSFORMER_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组用访问转换声明开放成员，加载器还不处理这种声明；游戏可以继续，依赖它的功能可能出错。",
                "模组作者无需改动。",
                "CLS-006"));

        // evidence: 规则原文 + 断在哪一跳（找类/找成员/认修饰符）
        register(map, new Label(
                CapabilityGapCodes.Code.ACCESS_TRANSFORMER_UNRESOLVED.code(), Owner.LOADER_DEBT,
                "这个模组的一条访问转换规则，加载器解析不到目标；游戏可以继续，那条放宽不会生效。",
                "模组作者无需改动。",
                "CLS-006"));

        // evidence: 期望的规则条数 vs 实际读到的条数 + 数据路径
        register(map, new Label(
                CapabilityGapCodes.Code.ACCESS_TRANSFORMER_SOURCE_MISSING.code(), Owner.LOADER_DEBT,
                "加载器自带的那份访问放宽数据没读到，本次只有模组自己的那几条生效；游戏可以继续，部分功能可能出错。",
                "模组作者无需改动。",
                "CLS-006"));

        // evidence: 规则原文 + 查过的来源（索引 / 别名表 / 本批制品自有类）与各自的命中数
        register(map, new Label(
                CapabilityGapCodes.Code.ACCESS_TRANSFORMER_TARGET_ABSENT.code(), Owner.LOADER_DEBT,
                "这个模组的一条访问放宽规则指向的类或成员在游戏里找不到，加载器跳过了那一条；游戏可以继续，依赖这条放宽的功能可能出错。",
                "模组作者无需改动。",
                "CLS-006"));

        // evidence: 声明的配置数 + 实际接到的注入类数
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_TARGETS_UNDECLARED.code(), Owner.MOD_DEFECT,
                "这个模组的注入类没有写清楚要改哪个类（缺 @Mixin(targets=…)）；这件模组这次没有加载。",
                "补上 @Mixin(targets = \"<目标类全名>\")，或删掉这个注入类。",
                "CLS-032"));
        // 归属从 LOADER_DEBT 改成 MOD_DEFECT：这是「声明与承载对账不上」，模组侧的事。
        // 文案也改成让玩家能据以找模组作者，而不是等我们「分配债」。
        
        // evidence: 重映射表路径 + 包内条目数
        register(map, new Label(
                CapabilityGapCodes.Code.REFMAP_DECLARED_BUT_ABSENT.code(), Owner.LOADER_DEBT,
                "这个模组的重映射表在包里但读不到，加载器按原名继续；游戏可以继续，部分注入可能落空。",
                "模组作者无需改动。",
                "CLS-005"));

        // evidence: 官方类名 + 我们已有的投影来源
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_TARGET_NAME_NOT_PROJECTED.code(), Owner.LOADER_DEBT,
                "这个模组按官方名写了目标类，加载器没有那张类级对照表；游戏可以继续，那处注入不会生效。",
                "模组作者无需改动。",
                "CLS-005"));

        // evidence: 声明出现的位置与注解原文
        register(map, new Label(
                CapabilityGapCodes.Code.UNIQUE_CLASS_LEVEL_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组在类级别上声明了唯一成员，加载器还不支持这种写法；游戏可以继续，那条声明不会生效。",
                "模组作者无需改动。",
                "CLS-005"));

        // evidence: 字段或方法级别的私有成员声明（与类级那枚分开记，两条债的修法不同）
        register(map, new Label(
                CapabilityGapCodes.Code.UNIQUE_MEMBER_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组用了 Mixin 私有成员，加载器暂时不会把它和游戏里的同名成员隔开；模组其余功能照常加载。",
                "模组作者无需改动。",
                "CLS-005"));

        // evidence: 内层库名 + 跳过原因
        register(map, new Label(
                CapabilityGapCodes.Code.NESTED_LIBRARY_SKIPPED.code(), Owner.LOADER_DEBT,
                "这个模组内嵌的依赖库被加载器跳过了；游戏可以继续，依赖它的那部分可能有缺失。",
                "模组作者无需改动。",
                "CLS-006"));

        // evidence: 订阅声明原文
        register(map, new Label(
                CapabilityGapCodes.Code.EVENT_LISTENER_UNRESOLVED.code(), Owner.LOADER_DEBT,
                "这个模组订阅的事件，加载器认不出落点，回调不会派发；游戏可以继续，相关行为不会发生。",
                "模组作者无需改动。",
                "CLS-006"));

        // evidence: 钩子声明原文
        register(map, new Label(
                CapabilityGapCodes.Code.CLIENT_HOOK_UNRESOLVED.code(), Owner.LOADER_DEBT,
                "这个模组的客户端钩子，加载器没找到落点；游戏可以继续，相关画面或输入不会生效。",
                "模组作者无需改动。",
                "CLS-006"));

        // evidence: 配置条目 + 包内查过的条目数
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_CLASS_BYTES_ABSENT.code(), Owner.LOADER_DEBT,
                "这个模组的注入配置点名的类在包里不存在；游戏可以继续，那条注入不会生效。",
                "模组作者无需改动。",
                "CLS-005"));

        // evidence: 注册值类型 + 注册表名
        register(map, new Label(
                CapabilityGapCodes.Code.REGISTRY_VALUE_CLASS_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组注册的东西类型，加载器还不支持；游戏可以继续，那个注册项不会出现。",
                "模组作者无需改动。",
                "CLS-006"));

        // evidence: 注册表标识
        register(map, new Label(
                CapabilityGapCodes.Code.REGISTRY_SLOT_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组往一个加载器还不认识的注册表里注册东西；游戏可以继续，那个注册项不会出现。",
                "模组作者无需改动。",
                "CLS-006"));

        // evidence: 注册调用原文
        register(map, new Label(
                CapabilityGapCodes.Code.REGISTRY_UNMAPPED.code(), Owner.LOADER_DEBT,
                "这个模组注册东西的写法，加载器认得出但没办法映射；游戏可以继续，那个注册项不会出现。",
                "模组作者无需改动。",
                "CLS-006"));

        // evidence: 订阅形态原文 + 条数
        register(map, new Label(
                CapabilityGapCodes.Code.EVENT_UNMAPPED.code(), Owner.LOADER_DEBT,
                "这个模组订阅事件的方式，加载器认得出但没办法映射；游戏可以继续，那些回调不会发生。",
                "模组作者无需改动。",
                "CLS-006"));

        // evidence: 调用形态原文
        register(map, new Label(
                CapabilityGapCodes.Code.CLIENT_UNMAPPED.code(), Owner.LOADER_DEBT,
                "这个模组用客户端接口的方式，加载器认得出但没办法映射；游戏可以继续，相关画面功能不会生效。",
                "模组作者无需改动。",
                "CLS-006"));

        // evidence: 入口类名 + 包内条目
        register(map, new Label(
                CapabilityGapCodes.Code.MOD_CLASS_UNRESOLVED.code(), Owner.LOADER_DEBT,
                "这个模组描述里点名的入口类在包里不存在；游戏可以继续，它的初始化不会执行。",
                "模组作者无需改动。",
                "CLS-006"));
        register(map, new Label(
                CapabilityGapCodes.Code.MOD_SHIM_MEMBER_ABSENT.code(), Owner.LOADER_DEBT,
                "这个模组要用的一个加载器接口，加载器这一版还没提供；游戏可以继续，用到它的功能会没有。",
                "等加载器补上这个成员；缺的是哪个接口的哪个成员见证据段。",
                "CLS-006"));
        register(map, new Label(
                CapabilityGapCodes.Code.ITEMSTACK_CAPABILITY_UNSUPPORTED_ITEM.code(), Owner.LOADER_DEBT,
                "加载器还没实现潜影盒物品的容器能力：箱子照常能用，靠这项能力的部分（例如 Forge 的库存接口）不会生效。",
                "等加载器补上潜影盒的容器能力；是哪种潜影盒见证据段。",
                "CLS-006"));
        register(map, new Label(
                CapabilityGapCodes.Code.SHIM_MEMBER_UNIMPLEMENTED.code(), Owner.LOADER_DEBT,
                "这个模组调用的加载器接口加载器声明了、但还实现不了；游戏可以继续，那部分功能不会生效。",
                "等加载器落地它背后的机制（事件总线 / 标签 / 网络握手这类）；被调用的是哪个成员见证据段。",
                "CLS-006"));
        register(map, new Label(
                CapabilityGapCodes.Code.MOD_MAPPINGS_ABSENT.code(), Owner.LOADER_DEBT,
                "这批模组的字节，加载器没有可用的映射表做投影，一部分名字对不上；游戏可以继续，但对不上的部分不会生效。",
                "装好映射表再启动即可；模组作者不用改。",
                "CLS-006"));
        // evidence: 表的 sha + 头部原文 + 我们要的那一列
        register(map, new Label(
                CapabilityGapCodes.Code.MAPPING_NAMESPACE_COLUMN_ABSENT.code(), Owner.LOADER_DEBT,
                "这张映射表里没有需要的那一列名字，这次名字换不过来；游戏可以继续，但换不过去的部分不会生效。",
                "模组作者无需改动。",
                "CLS-006"));

        // evidence: 制品名 + SrgMapping.shared() 为空 + 待投影的 SRG 值个数
        register(map, new Label(
                CapabilityGapCodes.Code.SRG_PROJECTION_UNAVAILABLE.code(), Owner.LOADER_DEBT,
                "这个模组用的是 SRG 名字，而这次 SRG 映射表没带上，名字换不过来；游戏可以继续，换不过去的部分不会生效。",
                "模组作者无需改动。",
                "CLS-006"));

        // evidence: 键名 + 描述符路径
        register(map, new Label(
                CapabilityGapCodes.Code.METADATA_KEY_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组的描述里有加载器还不处理的键；游戏可以继续，只是那几项设置不生效。",
                "模组作者无需改动。",
                "CLS-006"));

        // evidence: 描述符路径 + 我们找过的键
        register(map, new Label(
                CapabilityGapCodes.Code.MC_VERSION_UNDECLARED.code(), Owner.OBSERVATION,
                "这个模组没有写它是给哪个游戏版本做的，加载器无从核对；不影响加载。",
                "模组作者可以补上对游戏版本的声明；玩家不需要做任何事。",
                "CLS-028"));

        // evidence: 区间原文 + 我们支持的语法表
        register(map, new Label(
                CapabilityGapCodes.Code.DEPENDENCY_RANGE_UNPARSEABLE.code(), Owner.LOADER_DEBT,
                "这个模组写的版本区间是合法写法，但加载器的求值器还读不了；游戏可以继续，这条依赖没有被核对。",
                "模组作者无需改动。",
                "CLS-002"));

        // evidence: 扫描类数 + 格式判定依据（format=… by=…）
        register(map, new Label(
                CapabilityGapCodes.Code.FORGE_ENTRYPOINT_ABSENT.code(), Owner.MOD_DEFECT,
                "这个包里没有找到 Forge 的模组入口类；这件模组这次没有加载。",
                "补上带 @Mod 的入口类，或核对它是否本质上不是 Forge 制品。",
                "CLS-006"));

        // evidence: 扫描类数 + 格式判定依据（format=… by=…）
        register(map, new Label(
                CapabilityGapCodes.Code.NEOFORGE_ENTRYPOINT_ABSENT.code(), Owner.MOD_DEFECT,
                "这个包里没有找到 NeoForge 的模组入口类；这件模组这次没有加载。",
                "补上带 @Mod 的入口类，或核对它是否本质上不是 NeoForge 制品。",
                "CLS-006"));

        // evidence: TOML 路径 + 坏在哪一行
        register(map, new Label(
                CapabilityGapCodes.Code.DEPENDENCY_METADATA_INVALID.code(), Owner.MOD_DEFECT,
                "这个模组的依赖描述读不懂；这件模组这次没有加载。",
                "修正依赖描述的语法与必填键。",
                "CLS-002"));

        // evidence: 引用方配置 + 父配置 id + 父配置所属制品
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_CONFIG_PARENT_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组的注入配置继承自另一个配置，加载器还不合并它；游戏可以继续，继承来的那部分注入不会生效。",
                "模组作者无需改动。",
                "CLS-005"));

        // evidence: 索引类数 + 被查的名字 + 覆盖来源
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_TARGET_COVERAGE_UNPROVEN.code(), Owner.LOADER_DEBT,
                "这个模组要改的名字不在加载器索引覆盖的范围内；游戏可以继续，那处注入不会生效。",
                "模组作者无需改动。",
                "CLS-005"));

        // evidence: 名字原文 + 我们试过的几套拼写
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_TARGET_SELECTOR_NAMESPACE_UNKNOWN.code(), Owner.LOADER_DEBT,
                "这个模组写的名字认得出，但加载器判断不了它属于哪套命名；游戏可以继续，那处注入不会生效。",
                "模组作者无需改动。",
                "CLS-005"));

        // evidence: 声明的服务文件路径 + 我们缺的那个阶段名
        
        // evidence: 期望与实际指纹 + 索引路径 + 类数
        register(map, new Label(
                CapabilityGapCodes.Code.HOST_INDEX_PROVENANCE_MISMATCH.code(), Owner.LOADER_DEBT,
                "加载器读到的类索引和当前版本对不上，判断可能基于旧索引；游戏可以继续，但结论可能不准。",
                "模组作者无需改动。",
                "CLS-006"));

        // evidence: referrer 类 + 引用点（refSite）+ 我们查过的库清单与嵌套层
        register(map, new Label(
                CapabilityGapCodes.Code.CLASS_REFERENCE_UNRESOLVED.code(), Owner.LOADER_DEBT,
                "某个类在本加载器里找不到，用到它的那部分功能不会生效。",
                "无需操作，已记录；缺的是哪个类与哪处引用见证据段。",
                "CLS-006"));

        // evidence: 期望的映射表目录 + 实际存在的条目
        register(map, new Label(
                CapabilityGapCodes.Code.COMPILE_VIEW_MAPPINGS_ABSENT.code(), Owner.LOADER_DEBT,
                "加载器的映射表快照缺失，部分名字对不上；游戏可以继续，对不上的那部分改动不会生效。",
                "无需操作，已记录。",
                "CLS-006"));

        // evidence: 那个类的内部名 + 索引里的查询键
        register(map, new Label(
                CapabilityGapCodes.Code.HOST_INDEX_TARGET_ABSENT.code(), Owner.LOADER_DEBT,
                "加载器改写后的代码引用了一个游戏里的类，而加载器手上的类索引里没有它；游戏可以继续，涉及这个类的改动可能不生效。",
                "模组作者无需改动。",
                "CLS-006"));

        // evidence: 仲裁入口处的计划数 + 仍然为空的选择器
        register(map, new Label(
                CapabilityGapCodes.Code.INJECT_PLAN_UNRESOLVED_AT_ARBITRATION.code(), Owner.LOADER_DEBT,
                "加载器自己的流水线漏回填了一步，这处注入没法继续；游戏可以继续。",
                "模组作者无需改动。",
                "CLS-005"));

        // evidence: 候选列表 + 选择器原文
        
        // evidence: 模组 id + 复合名（外层包!/内层包）
        register(map, new Label(
                CapabilityGapCodes.Code.MOD_ARTIFACT_UNRESOLVED.code(), Owner.LOADER_DEBT,
                "这个模组的字节，加载器没能定位到（可能在嵌套层里）；游戏可以继续，它的注入不会生效。",
                "模组作者无需改动。",
                "CLS-006"));

        // evidence: 该注入源的类数与扫描条数
        register(map, new Label(
                CapabilityGapCodes.Code.INJECTION_NO_PLAN.code(), Owner.LOADER_DEBT,
                "这个模组的一个注入源一条计划都没生成，加载器没算出原因；游戏可以继续，那段注入不会生效。",
                "模组作者无需改动。",
                "CLS-005"));

        register(map, new Label(
                Refusals.CRITICAL_DEPENDENCY_CONFLICT, Owner.MOD_CONFLICT,
                "两个模组都想独占同一类功能的实现，两件互相冲突，无法同时加载；去掉其中一个再启动。",
                "去掉其中一个模组，或换成不再各自独占同一领域的版本；两件制品与领域名见证据段。",
                "CLS-001"));
        register(map, new Label(
                CapabilityGapCodes.Code.ENTRYPOINT_SLOT_UNKNOWN.code(), Owner.LOADER_DEBT,
                "这件模组给一个加载器不认识的入口点插槽注册了东西；游戏可以继续，但那个插槽里的入口不会执行。",
                "debt=<待分配>；模组作者无需改动。插槽名与那一行的原文见证据段。",
                "CLS-004"));
        register(map, new Label(
                CapabilityGapCodes.Code.LOADER_FAMILY_AMBIGUOUS.code(), Owner.LOADER_DEBT,
                "这件模组会自己去探 NeoForge 有没有，而 1.20.1 上加载器分不出它装的是 Forge 还是 NeoForge；"
                        + "游戏可以继续，它按 Forge 那条路走。",
                "模组作者无需改动。1.20.1 的 Forge 与 NeoForge 共用同一套描述符与包名。",
                "CLS-001"));
        register(map, new Label(
                Refusals.CROSS_PLATFORM_API_CONFLICT, Owner.MOD_CONFLICT,
                "这个模组同时带了两套互相排斥的平台底层调用，两套互相冲突，无法同时加载；只留其中一套再启动。",
                "换成只面向一种加载器编译的版本，或去掉其中一族调用；两族代表类见证据段。",
                "CLS-001"));
        register(map, new Label(
                Refusals.EVENT_DISPATCH_FAILED, Owner.MOD_DEFECT,
                "这个模组的事件处理代码抛了异常，那一次事件没能走完，游戏没有启动。",
                "改掉抛出异常的那处监听器，或换成已经修好的版本；模组与事件类型见证据段。",
                "CLS-001"));
        register(map, new Label(
                Refusals.MOD_ARCHIVE_PATH_TRAVERSAL, Owner.MOD_DEFECT,
                "这个模组包里有文件想写到游戏目录之外，加载器按规则拒绝加载，游戏没有启动；这是模组本身的问题，请向该模组作者报告。",
                "删掉那个越出包根的路径，或换成正常打包的版本；违规条目见证据段。",
                "CLS-004"));
        register(map, new Label(
                Refusals.REGISTRY_NAMESPACE_RESERVED, Owner.MOD_CONFLICT,
                "这个模组往原版保留的命名空间里注册内容，那一片 id 属于原版，游戏没有启动。",
                "换成自己的命名空间再注册，或换成不占用保留名的版本；占用的条目 id 见证据段。",
                "CLS-001"));
        register(map, new Label(
                CapabilityGapCodes.Code.ARG_TRANSFORM_UNIMPLEMENTED.code(), Owner.LOADER_DEBT,
                "这个模组要求改写一处调用参数，加载器还没实现这种改写；游戏可以继续，那处参数保持原样。",
                "模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-005"));
        register(map, new Label(
                CapabilityGapCodes.Code.BLOCK_EVENT_GROW_ALLOW_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "有模组要求阻止一次作物生长，原版那一处给不了这个结果；游戏可以继续，作物照常生长。",
                "模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-006"));
        register(map, new Label(
                CapabilityGapCodes.Code.CAPABILITY_DATA_NOT_PERSISTED.code(), Owner.LOADER_DEBT,
                "挂在物品或方块上的能力数据不会被存档保存，重新读档之后这些数据会归零；游戏可以继续。",
                "模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-006"));
        register(map, new Label(
                CapabilityGapCodes.Code.CLIENT_GUI_CUSTOMIZE_UNDISPATCHED.code(), Owner.LOADER_DEBT,
                "这个模组订阅了自定义界面外观的事件，加载器按裁定不派发这一类；游戏可以继续，外观保持原样。",
                "模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-006"));
        register(map, new Label(
                CapabilityGapCodes.Code.ENTRYPOINT_METHOD_REFERENCE_UNRESOLVED.code(), Owner.LOADER_DEBT,
                "这个模组的入口指向一个方法，类在、写法加载器不认识；游戏可以继续，它的初始化不会执行。",
                "模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-004"));
        register(map, new Label(
                CapabilityGapCodes.Code.EVENT_DISPATCH_INCOMPLETE.code(), Owner.LOADER_DEBT,
                "有一类事件，加载器派发到一半停下了，没有走完；游戏可以继续，订阅它的模组会少收到一部分。",
                "模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-006"));
                register(map, new Label(
                CapabilityGapCodes.Code.EVENT_TYPE_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组订阅的事件类型，加载器这边没有对应物，那一条订阅收不到事件；游戏可以继续。",
                "模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-006"));
        register(map, new Label(
                CapabilityGapCodes.Code.INTERFACE_INJECTION_REFERENCE_UNREACHED.code(), Owner.LOADER_DEBT,
                "这个模组引用了原版类上的一个接口，加载器没把那条接口补上；游戏可以继续，相关调用会失败。",
                "模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-005"));
        register(map, new Label(
                CapabilityGapCodes.Code.INTERFACE_INJECTION_SUPER_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "有一段注入要把父类换成另一种实体类，字节层面加载器做不到；游戏可以继续，那段代码仍按原版跑。",
                "模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-005"));
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_SLICE_FORM_UNIMPLEMENTED.code(), Owner.LOADER_DEBT,
                "这个模组用了合法但加载器还没实现的一种注入范围写法；游戏可以继续，那处注入不会生效。",
                "模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-005"));
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_SLICE_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组用了一种加载器不解释的注入端点写法；游戏可以继续，依赖那个端点的那段注入不会生效。",
                "模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-005"));
        register(map, new Label(
                CapabilityGapCodes.Code.NESTED_LIBRARY_UNISOLATED.code(), Owner.LOADER_DEBT,
                "两个模组各自内嵌了同一个库，加载器识别出来了但运行期隔不开，两份都装了进去；游戏可以继续。",
                "模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-006"));
        register(map, new Label(
                CapabilityGapCodes.Code.REGISTRY_VALUE_ABSENT.code(), Owner.LOADER_DEBT,
                "这个模组要往一个注册槽里取值，而加载器没有那个注册表的实现；游戏可以继续，那一处取不到值。",
                "模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-006"));
        register(map, new Label(
                CapabilityGapCodes.Code.RESOURCE_PACK_FORMAT_INCOMPATIBLE.code(), Owner.LOADER_DEBT,
                "这个模组自带的资源包声明的格式版本，加载器不认；游戏可以继续，只是那几张贴图和声音可能不显示。",
                "模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-006"));
        register(map, new Label(
                CapabilityGapCodes.Code.STATIC_MEMBER_PATCH_UNAVAILABLE.code(), Owner.LOADER_DEBT,
                "这个模组要求往原版类上补一个静态成员，加载器还没做这一步；游戏可以继续，依赖它的那处功能可能不生效。",
                "模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-006"));
                register(map, new Label(
                Refusals.MAPPING_TABLE_SHA_MISMATCH, Owner.MOD_DEFECT,
                "发行包里的映射表与清单登记的校验和对不上，加载器按规则拒绝加载，游戏没有启动（疑似损坏或被替换）；请重新下载完整发行包。",
                "换成发行包里自带的那份映射表，或重新下载完整发行包；清单声明的与实测的校验和见证据段。",
                "CLS-004"));
        register(map, new Label(
                Refusals.MAPPING_TABLE_UNPINNED, Owner.MOD_DEFECT,
                "发行包里的映射表没有在发行清单里登记，加载器按规则拒绝加载，游戏没有启动；请重新下载完整发行包。",
                "换成清单里登记过的那份映射表，或重新下载完整发行包；表名与清单已登记的键见证据段。",
                "CLS-004"));
        register(map, new Label(
                Refusals.MOD_CONFIG_PARSE_BROKEN, Owner.MOD_DEFECT,
                "这个模组的配置文件写法坏了，加载器读不了它，这件模组这次没有加载。配置文件不是模组自带的，改它的是玩家或整合包。",
                "把那一行改回合法写法（证据段里有行号与原文），或删掉这个文件让模组按默认值运行。",
                "CLS-004"));
        register(map, new Label(
                Refusals.MOD_CONFIG_LOAD_FAILED, Owner.MOD_DEFECT,
                "这个模组的配置文件读不动（权限或编码），这件模组这次没有加载。配置文件不是模组自带的，改它的是玩家或整合包。",
                "检查文件权限与编码（证据段里有原始异常），或删掉这个文件让模组按默认值运行。",
                "CLS-004"));
        register(map, new Label(
                Refusals.ENTRYPOINT_ARGUMENT_SOURCE_MISSING, Owner.LOADER_DEFECT,
                "加载器没能给这个模组的入口方法准备实参，这件模组这次没有加载；不是模组写错了。",
                "模组作者无需改动。把游戏目录里的启动报告连同这一行码交给加载器维护者。",
                "CLS-004"));
        register(map, new Label(
                Refusals.ENTRYPOINT_ARGUMENT_SHAPE_MISMATCH, Owner.LOADER_DEFECT,
                "加载器给入口方法准备的实参类型与方法的形参对不上，这件模组这次没有加载；不是模组写错了。",
                "模组作者无需改动。把游戏目录里的启动报告连同这一行码交给加载器维护者（报告里会写明是第几个实参）。",
                "CLS-004"));
        register(map, new Label(
                Refusals.ENTRYPOINT_DESCRIPTOR_MALFORMED, Owner.MOD_DEFECT,
                "这个模组入口方法的签名写得不对，加载器没法按它调用，这件模组这次没有加载。",
                "把入口方法的签名改成与声明逐字一致（名字与参数类型都对齐）后重新打包。",
                "CLS-022"));
        register(map, new Label(
                Refusals.ENTRYPOINT_INVOCATION_FAILED, Owner.MOD_DEFECT,
                "这个模组的入口方法执行时抛出了异常，这件模组这次没有加载；其余模组不受影响。",
                "改掉入口方法里抛异常的那一处后重新打包。",
                "CLS-022"));
        register(map, new Label(
                Refusals.ENTRYPOINT_METHOD_ABSENT, Owner.MOD_DEFECT,
                "这个模组声明的入口方法在它的代码里不存在，这件模组这次没有加载。",
                "补上声明里那个入口方法，或把声明改成实际存在的方法。",
                "CLS-022"));
        register(map, new Label(
                Refusals.ENTRYPOINT_UNEXPECTED_FAILURE, Owner.LOADER_DEFECT,
                "这个模组的入口方法执行时出现了加载器认不出的一类失败，只有这件模组停了。",
                "模组作者无需改动。把游戏目录里的启动报告交给加载器维护者。",
                "CLS-022"));
        register(map, new Label(
                Refusals.HOOK_MEMBER_NOT_PUBLIC, Owner.LOADER_DEFECT,
                "加载器生成的注入代码访问了一个访问不到的成员，这次注入没有生效。",
                "模组作者无需改动。把游戏目录里的启动报告交给加载器维护者。",
                "CLS-004"));
        register(map, new Label(
                Refusals.MOD_CLASS_BYTES_UNREADABLE, Owner.LOADER_DEFECT,
                "加载器自己的两张类清单对不上，这个模组的类读不出来，这件模组这次没有加载。",
                "模组作者无需改动。把游戏目录里的启动报告交给加载器维护者。",
                "CLS-004"));
        register(map, new Label(
                Refusals.MOD_CLASS_INIT_FAILED, Owner.MOD_DEFECT,
                "这个模组的类在初始化时抛出了异常，这件模组这次没有加载。",
                "改掉类初始化里抛异常的那一处后重新打包。",
                "CLS-022"));
        register(map, new Label(
                Refusals.MOD_CLASS_LINK_FAILED, Owner.MOD_DEFECT,
                "这个模组的类没能被装载（校验失败或缺了父类成员），这件模组这次没有加载。",
                "改成与它依赖的类一致（补齐继承的成员或修正字节码）后重新打包。",
                "CLS-022"));
        register(map, new Label(
                Refusals.REGISTRY_NOT_BOOTSTRAPPED, Owner.LOADER_DEFECT,
                "入口方法在游戏还没准备好之前就要用注册表，这件模组这次没有加载；原因在加载器的启动顺序。",
                "模组作者无需改动。把游戏目录里的启动报告交给加载器维护者。",
                "CLS-022"));
        register(map, new Label(
                Refusals.PACKAGE_LOCK_MISMATCH, Owner.MOD_DEFECT,
                "这个模组自带的原生包与它自己的校验记录对不上，这件模组这次没有加载。",
                "用打包工具重新生成一份带校验记录的完整原生包后重新打包。",
                "CLS-006"));
        register(map, new Label(
                Refusals.DECLARE_SCHEMA_UNSUPPORTED, Owner.LOADER_DEFECT,
                "这个模组的原生包声明了一份加载器还不认识的格式版本，这件模组这次没有加载。",
                "模组作者无需改动。把游戏目录里的启动报告交给加载器维护者。",
                "CLS-006"));
        register(map, new Label(
                Refusals.MAPPING_TABLE_ABSENT, Owner.LOADER_DEFECT,
                "加载器要用的映射表在本次安装里一张都没找到，这次没有装载；这不是模组的问题，是加载器自带的数据不齐。",
                "模组作者无需改动。把游戏目录里的启动报告连同查过的位置交给加载器维护者，补齐这一份数据后可以直接再试。",
                "CLS-004"));

        register(map, new Label(
                Refusals.MOD_METADATA_INVALID, Owner.MOD_DEFECT,
                "这个模组的描述文件里有字段写错了类型或格式；这件模组这次没有加载。",
                "按描述文件的字段类型改过来，或删掉重复声明的那一项；出错的字段与期望类型见证据段。",
                "CLS-006"));
        register(map, new Label(
                Refusals.MOD_METADATA_MISSING_FIELD, Owner.MOD_DEFECT,
                "这个模组的描述文件少写了必填的一项，加载器没有它没法装；这件模组这次没有加载。",
                "补上缺的那一项；缺的键、它在文件里的位置与读到的值见证据段。",
                "CLS-006"));
        register(map, new Label(
                Refusals.MOD_METADATA_ROOT_NOT_OBJECT, Owner.MOD_DEFECT,
                "这个模组的描述文件整体写成了另一种格式，加载器读不出其中的声明；这件模组这次没有加载。",
                "把描述文件的根节点写成对象（花括号包起来的那份）；实际类型与期望类型见证据段。",
                "CLS-006"));
        register(map, new Label(
                Refusals.MIXIN_CONFIG_INVALID, Owner.MOD_DEFECT,
                "这个模组的注入配置文件写得不合法，读不出该注入什么；这件模组这次没有加载。",
                "把注入配置那一项改成合法取值；坏掉的键路径与原文见证据段。",
                "CLS-005"));
        register(map, new Label(
                Refusals.MIXIN_CONFIG_UNREADABLE, Owner.MOD_DEFECT,
                "这个模组的注入配置文件打不开或读不出来（文件可能坏了）；这件模组这次没有加载。",
                "重新下载该制品；还失败就是包里的配置文件本身坏了，需要作者重新发布。",
                "CLS-005"));
        register(map, new Label(
                Refusals.MIXIN_CONFIG_MISSING_FIELD, Owner.MOD_DEFECT,
                "这个模组的注入配置缺了必填的一项；这件模组这次没有加载。",
                "补上缺的那一项；缺的键名与所在表见证据段。",
                "CLS-005"));
        register(map, new Label(
                Refusals.MIXIN_CONFIG_ABSENT, Owner.MOD_DEFECT,
                "这个模组的描述里点了一份注入配置，但包里没有那个文件；这件模组这次没有加载。",
                "补一份被点名的注入配置文件，或删掉那条指向它的声明。",
                "CLS-005"));
        register(map, new Label(
                Refusals.MIXIN_CONFIG_ROOT_NOT_OBJECT, Owner.MOD_DEFECT,
                "这个模组的注入配置最外层不是对象结构，读不出该注入哪些类；这件模组这次没有加载。",
                "把注入配置的最外层改成对象结构（带 package 与 mixins 两项）。",
                "CLS-005"));
        register(map, new Label(
                Refusals.ACCESS_WIDENER_INVALID, Owner.MOD_DEFECT,
                "这个模组的访问放宽文件写坏了，读不出要放开哪些成员；这件模组这次没有加载。",
                "按访问放宽文件的语法改正那一行，或删掉这条声明；出错行见证据段。",
                "CLS-006"));
        register(map, new Label(
                Refusals.FORGE_MOD_METADATA_INVALID, Owner.MOD_DEFECT,
                "这个 Forge 模组的描述文件里有写坏的字段，或者同一个名字声明了两遍；这件模组这次没有加载。",
                "改掉写坏的那个字段，或删掉重复声明的那一项；两处位置见证据段。",
                "CLS-006"));
        register(map, new Label(
                Refusals.FORGE_MOD_METADATA_MISSING_FIELD, Owner.MOD_DEFECT,
                "这个 Forge 模组的描述缺了必填的一项；这件模组这次没有加载。",
                "补上缺的那一项；键名与所在表见证据段。",
                "CLS-006"));
        register(map, new Label(
                Refusals.FORGE_MOD_VERSION_PLACEHOLDER_UNRESOLVED, Owner.MOD_DEFECT,
                "这个 Forge 模组把版本号写成占位符，而包里没有可代入的版本信息；这件模组这次没有加载。",
                "把 version 换成真实版本号，或在清单里补上实现版本；缺的是哪一项见证据段。",
                "CLS-006"));
        register(map, new Label(
                Refusals.FORGE_MOD_VERSION_PLACEHOLDER_UNSUPPORTED, Owner.MOD_DEFECT,
                "这个 Forge 模组的版本号用了未定义的占位符，加载器判不出它要什么版本；这件模组这次没有加载。",
                "把 version 换成真实版本号，或删掉那个未定义的占位符。",
                "CLS-006"));
        register(map, new Label(
                Refusals.FORGE_MOD_CLASS_UNREADABLE, Owner.MOD_DEFECT,
                "这个 Forge 模组的入口类字节读不出来；这件模组这次没有加载。",
                "重新下载该制品；入口类字节本身坏了的话需要作者重新发布。",
                "CLS-006"));
        register(map, new Label(
                Refusals.FORGE_MANIFEST_MALFORMED, Owner.MOD_DEFECT,
                "这个 Forge 模组的清单文件字节坏了（续行接不上任何一项）；这件模组这次没有加载。",
                "重新打包并修好清单里的续行；坏在第几行见证据段。",
                "CLS-006"));
        register(map, new Label(
                Refusals.FORGE_MANIFEST_MIXIN_CONFIGS_INVALID, Owner.MOD_DEFECT,
                "这个 Forge 模组的清单里那份注入配置列表写坏了；这件模组这次没有加载。",
                "改对清单里的注入配置列表；原文见证据段。",
                "CLS-005"));
        register(map, new Label(
                Refusals.FORGE_ENTRYPOINT_AMBIGUOUS, Owner.MOD_DEFECT,
                "这个 Forge 包里有不止一个可能的主类，加载器定不了该用哪个；这件模组这次没有加载。",
                "删掉多余的主类，或在描述里明确指定一个；候选见证据段。",
                "CLS-006"));
        register(map, new Label(
                Refusals.FORGE_ENTRYPOINT_MOD_ID_MISMATCH, Owner.MOD_DEFECT,
                "这个 Forge 主类声明的名字和描述文件里的名字对不上；这件模组这次没有加载。",
                "把主类里的名字改成与描述文件一致，或反过来改描述；两个名字见证据段。",
                "CLS-006"));
        register(map, new Label(
                Refusals.FORGE_ENTRYPOINT_CONSTRUCTOR_NOT_UNIQUE, Owner.MOD_DEFECT,
                "这个 Forge 主类有不止一个可用的构造器，加载器定不了该调哪个；这件模组这次没有加载。",
                "只保留一个 public 无参构造器；实测的构造器清单见证据段。",
                "CLS-006"));
        register(map, new Label(
                Refusals.NEOFORGE_MOD_METADATA_INVALID, Owner.MOD_DEFECT,
                "这个 NeoForge 模组的描述文件里有写坏的字段，或者同一个名字声明了两遍；这件模组这次没有加载。",
                "改掉写坏的那个字段，或删掉重复声明的那一项；两处位置见证据段。",
                "CLS-006"));
        register(map, new Label(
                Refusals.NEOFORGE_MOD_METADATA_MISSING_FIELD, Owner.MOD_DEFECT,
                "这个 NeoForge 模组的描述缺了必填的一项；这件模组这次没有加载。",
                "补上缺的那一项；键名与所在表见证据段。",
                "CLS-006"));
        register(map, new Label(
                Refusals.NEOFORGE_MOD_VERSION_PLACEHOLDER_UNRESOLVED, Owner.MOD_DEFECT,
                "这个 NeoForge 模组把版本号写成占位符，而包里没有可代入的版本信息；这件模组这次没有加载。",
                "把 version 换成真实版本号，或在清单里补上实现版本；缺的是哪一项见证据段。",
                "CLS-006"));
        register(map, new Label(
                Refusals.NEOFORGE_MOD_VERSION_PLACEHOLDER_UNSUPPORTED, Owner.MOD_DEFECT,
                "这个 NeoForge 模组的版本号用了未定义的占位符，加载器判不出它要什么版本；这件模组这次没有加载。",
                "把 version 换成真实版本号，或删掉那个未定义的占位符。",
                "CLS-006"));
        register(map, new Label(
                Refusals.NEOFORGE_MANIFEST_INVALID, Owner.MOD_DEFECT,
                "这个 NeoForge 模组的清单文件字节坏了；这件模组这次没有加载。",
                "重新打包并修好清单里的那一行；原因与位置见证据段。",
                "CLS-006"));
        register(map, new Label(
                Refusals.NEOFORGE_ENTRYPOINT_AMBIGUOUS, Owner.MOD_DEFECT,
                "这个 NeoForge 包里有不止一个可能的主类，加载器定不了该用哪个；这件模组这次没有加载。",
                "删掉多余的主类，或在描述里明确指定一个；候选见证据段。",
                "CLS-006"));
        register(map, new Label(
                Refusals.NEOFORGE_ENTRYPOINT_MOD_ID_MISMATCH, Owner.MOD_DEFECT,
                "这个 NeoForge 主类声明的名字和描述文件里的名字对不上；这件模组这次没有加载。",
                "把主类里的名字改成与描述文件一致，或反过来改描述；两个名字见证据段。",
                "CLS-006"));
        register(map, new Label(
                Refusals.NEOFORGE_ENTRYPOINT_CONSTRUCTOR_NOT_UNIQUE, Owner.MOD_DEFECT,
                "这个 NeoForge 主类有不止一个可用的构造器，加载器定不了该调哪个；这件模组这次没有加载。",
                "只保留一个 public 无参构造器；实测的构造器清单见证据段。",
                "CLS-006"));

        register(map, new Label(
                Refusals.LAUNCH_CHOICES_UNREADABLE, Owner.LOADER_DEFECT,
                "加载器读不出上次保存的注入落点选择，为了不替你猜，这次停下了；你的选择文件没有被改写。",
                "模组作者无需改动；把这次报告交给加载器开发者——文件格式由加载器负责。",
                "CLS-005"));
        register(map, new Label(
                Refusals.INJECT_LANDING_COMPARISON_FAILED, Owner.LOADER_DEFECT,
                "两处注入打在同一条指令上，加载器这一版还判不出它们是不是同一段代码，按「判不准就不加载」停下了。",
                "模组作者无需改动；把这次报告交给加载器开发者——判据在加载器这边。",
                "CLS-005"));
        register(map, new Label(
                Refusals.ARTIFACT_ENTRY_COUNT_EXCEEDED, Owner.LOADER_DEFECT,
                "这个模组包里的文件数量超出了加载器的展开限额，加载器按限额拒绝了它；限额是加载器设的，不是模组坏了。",
                "模组作者无需改动；把这次报告交给加载器开发者——限额是加载器设的，需要时可以调大。",
                "CLS-006"));
        register(map, new Label(
                Refusals.LOADER_OUT_OF_MEMORY, Owner.LOADER_DEFECT,
                "装载时内存不够用，这次装载停了；这不是模组坏了，是给加载器的堆太小。",
                "把 -Xmx 调大（本次需要约 512m 起），或在启动器里给这个实例更多内存；"
                        + "同一件模组在足够大的堆下能正常装载。",
                "CLS-006"));
        register(map, new Label(
                Refusals.ARTIFACT_ENTRY_TOO_LARGE, Owner.LOADER_DEFECT,
                "这个模组包里有单个文件超出加载器的展开限额，加载器按限额拒绝了它；限额是加载器设的，不是模组坏了。",
                "模组作者无需改动；把这次报告交给加载器开发者——限额是加载器设的，需要时可以调大。",
                "CLS-006"));
        register(map, new Label(
                Refusals.ARTIFACT_ARCHIVE_LIMIT_EXCEEDED, Owner.LOADER_DEFECT,
                "这个模组包解压后的总量超出加载器的展开限额，加载器按限额拒绝了它；限额是加载器设的，不是模组坏了。",
                "模组作者无需改动；把这次报告交给加载器开发者——限额是加载器设的，需要时可以调大。",
                "CLS-006"));
        register(map, new Label(
                Refusals.ARTIFACT_COMPRESSION_RATIO_EXCEEDED, Owner.LOADER_DEFECT,
                "这个模组包里有文件压缩得过狠、解压后会膨胀很多，超出加载器的限额，加载器拒绝了它；这不是模组坏了。",
                "模组作者无需改动；把这次报告交给加载器开发者——限额是加载器设的，压缩炸弹形态本来就该拦。",
                "CLS-006"));
        register(map, new Label(
                Refusals.ARTIFACT_NESTED_TOO_DEEP, Owner.LOADER_DEFECT,
                "这个模组包的内嵌分层超出了加载器的展开限额，加载器按限额停下了；限额是加载器设的，不是模组坏了。",
                "模组作者无需改动；把这次报告交给加载器开发者——层数限额是加载器设的，需要时可以调大。",
                "CLS-006"));

        register(map, new Label(
                Refusals.MEMBER_NAMESPACE_REFERENCE_STALE, Owner.LOADER_DEFECT,
                "加载器给两个模组的新成员改名之后，还有一处代码在用旧名字调用它，因此停下了这次启动；"
                        + "漏改的是加载器这一步，不是模组写错了。",
                "模组作者无需改动；把这份报告交给加载器开发者——引用重定向漏了一条，属于加载器的计划缺陷。",
                "CLS-004"));
        register(map, new Label(
                Refusals.MEMBER_NAMESPACE_DECLARATION_ABSENT, Owner.LOADER_DEFECT,
                "加载器计划给某个新成员改名，但改完之后在目标类里找不到那个新名字，因此停下了这次启动；"
                        + "计划与执行对不上是加载器自己的问题。",
                "模组作者无需改动；把这份报告交给加载器开发者——改名计划与改写结果不一致。",
                "CLS-004"));
        register(map, new Label(
                CapabilityGapCodes.Code.MEMBER_NAMESPACE_UNRESOLVABLE.code(), Owner.LOADER_DEBT,
                "两个模组在同一个类上撞了同名成员，而这一条属于「改名会改坏」的形态（覆写、接口实现等），"
                        + "加载器还没有别的解，只能先在摘要里说明。",
                "无需操作；加载器会在后续版本里给出可选处置。这条不影响这次启动。",
                "CLS-004"));
        register(map, new Label(
                CapabilityGapCodes.Code.MEMBER_NAMESPACE_AMBIGUOUS_REFERENCE.code(), Owner.LOADER_DEBT,
                "加载器在改名后看到一处引用的归属判不出来（同一类上还有同名但签名不同的成员），"
                        + "只能把它记下来而不是猜。",
                "无需操作；这条是加载器视野的边界，不影响正常加载。",
                "CLS-004"));
        register(map, new Label(
                CapabilityGapCodes.Code.RENDER_THREAD_AFFINITY_UNPROVEN.code(), Owner.LOADER_DEBT,
                "这个模组改的是渲染目标，而加载器无法证明它只在渲染线程被调用；功能照常加载，风险记在这里。",
                "无需操作；若出现渲染线程相关的崩溃，把这份报告交给加载器开发者。",
                "CLS-004"));
        register(map, new Label(
                CapabilityGapCodes.Code.RENDER_INIT_ORDER_UNPROVEN.code(), Owner.LOADER_DEBT,
                "这个模组往渲染目标上加了成员，而这些成员可能在渲染管线建立之前就被初始化；"
                        + "加载器没有可证明的时序证据，只能把它记下来。",
                "无需操作；若出现渲染初始化阶段的崩溃，把这份报告交给加载器开发者。",
                "CLS-004"));
        register(map, new Label(
                CapabilityGapCodes.Code.RENDER_HOOK_ORDER_UNDECIDED.code(), Owner.LOADER_DEBT,
                "两处注入落在同一个渲染点上，而它们都没有声明先后顺序；加载器无法定序，只能记下来。",
                "无需操作；若渲染结果与预期不符，把这份报告交给加载器开发者。",
                "CLS-004"));
        register(map, new Label(
                Refusals.PLAN_REGISTRATION_ID_TWICE, Owner.LOADER_DEFECT,
                "加载器在装载前编排模组功能时，把同一个注册项算了两遍，因此停下了这次启动；这一处重复出在加载器自己排计划这一步，不是模组写错了。",
                "模组作者无需改动；把这次报告交给加载器开发者——计划期的唯一性没算出来，属于加载器的计划缺陷。",
                "CLS-004"));
        register(map, new Label(
                Refusals.PLAN_INJECTION_INCOMPARABLE, Owner.LOADER_DEFECT,
                "加载器判断两处注入是不是同一处时没能算出结果，因此停下了这次启动；比较能力不足的是加载器，不是模组写错了。",
                "模组作者无需改动；把这次报告交给加载器开发者——注入比较器缺可比数据，属于加载器这一侧的能力不足。",
                "CLS-004"));

        register(map, new Label(
                Refusals.WRITTEN_BYTECODE_INVALID, Owner.LOADER_DEFECT,
                "加载器改写游戏字节时写坏了，这句话没法替加载器掩饰：这次启动停在这里，和你的模组无关。",
                "模组作者无需改动；请把这次报告交给加载器开发者，证据里有出错的类与方法。",
                "CLS-022"));
        register(map, new Label(
                CapabilityGapCodes.Code.MOD_CLASS_NOT_PROJECTED.code(), Owner.LOADER_DEBT,
                "这个模组的类里还有没换到游戏命名空间的名字，那块功能可能对不上；游戏可以继续。",
                "模组作者无需改动。原因是加载器的映射表有类级行、却没把成员换掉。",
                "CLS-006"));

        register(map, new Label(
                Refusals.DEPENDENCY_CONFLICT, Owner.MOD_CONFLICT,
                "有两个模组对同一个依赖提出了互相矛盾的版本要求，加载器没法同时满足；游戏没有启动。",
                "去掉其中一个模组，或换成对同一版本都满足的版本；两个制品与冲突的最小集见证据段。",
                "CLS-006"));
        register(map, new Label(
                CapabilityGapCodes.Code.UI_BUTTON_FIXED_BAND.code(), Owner.LOADER_DEBT,
                "这次没读到屏幕尺寸，模组按钮放的位置与平时不同；游戏可以继续。",
                "不需要你做什么；若按钮挡到别的东西，把这一行发给整合包作者。",
                "CLS-006"));
        register(map, new Label(
                CapabilityGapCodes.Code.UI_MODS_FIELD_UNREADABLE.code(), Owner.LOADER_DEBT,
                "模组列表里有一格信息没读出来，那里会显示成问号；游戏可以继续。",
                "不需要你做什么；缺的是哪一格见同名的证据行。",
                "CLS-006"));
        register(map, new Label(
                CapabilityGapCodes.Code.MOD_MAPPINGS_WALK_MISS.code(), Owner.LOADER_DEBT,
                "这个模组自带的一套接口没能对上游戏里的成员，它的配置与注册可能整条不生效；游戏可以继续。",
                "先把证据段那行日志发给整合包作者；模组作者无需改动，等维护者补映射。",
                "CLS-006"));
        register(map, new Label(
                Refusals.DEPENDENCY_MISSING, Owner.MOD_DEFECT,
                "这个模组要求另一个模组必须存在，而这次没有装上；这件模组这次没有加载。",
                "把被要求的模组装上，或去掉这条必需依赖；缺的是哪一个见证据段。",
                "CLS-006"));
        register(map, new Label(
                Refusals.ENTRYPOINT_CLASS_ABSENT, Owner.MOD_DEFECT,
                "这个模组的描述里写了一个入口类，但包里没有这个类；这件模组这次没有加载。",
                "把入口类打进包里，或把描述里的类名改成真实存在的那一个。",
                "CLS-006"));
        register(map, new Label(
                Refusals.MIXIN_CLASS_ABSENT, Owner.MOD_DEFECT,
                "这个模组的注入配置点了一个包里没有的类；这件模组这次没有加载。",
                "把那个注入类打进包里，或从配置里删掉它。",
                "CLS-005"));

        register(map, new Label(
                Refusals.ENTRYPOINT_CONSTRUCTOR_ABSENT, Owner.MOD_DEFECT,
                "这个模组的入口类里没有可用的构造器，宿主没法实例化它；这件模组这次没有加载。",
                "给入口类补一个无参构造器（或与描述符一致的构造器）；缺的是哪一个见证据段。",
                "CLS-022"));
        register(map, new Label(
                Refusals.ENTRYPOINT_INACCESSIBLE, Owner.LOADER_DEBT,
                "这个模组的入口构造器或方法存在但不可访问，加载器没能开放它；游戏可以继续，这个入口不会执行。",
                "debt=<待分配>；模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-022"));

        // 启动失败页上的两枚真实产品码：它们不走 Refusals.refuse，而是直接印在失败窗口上
        // （`HostCodes.GAME_MAIN_THREW` 由 GameCrashReport 呈现，`BootCode.MAPPINGS_UNREADABLE` 由 BootRefusal 拒）。
        // 之前没登记 → 玩家看到的是「未登记」降级。归属都是加载器侧：
        //   GAME_MAIN_THREW —— 我们没把游戏拉起来，首帧还没归因到具体模组之前，责任在我们这边的启动链；
        //   MAPPINGS_UNREADABLE —— 指定了映射文件却读不到，是我们自己的素材问题（玩家没提供它）。
        register(map, new Label(
                HostCodes.GAME_MAIN_THREW, Owner.LOADER_DEFECT,
                "游戏主类的第一步抛了异常，这次启动停在这里；报告里带着首帧与崩溃记录。",
                "先把游戏目录里的崩溃报告与启动报告交给加载器维护者；首帧如果指向某个模组，再去核对那件模组。",
                "CLS-002"));
        register(map, new Label(
                dev.unimute.boot.BootCode.MAPPINGS_UNREADABLE.name(), Owner.LOADER_DEFECT,
                "命令行指定的映射表读不到，这次没有启动；这不是模组的问题，是这次安装里的映射素材不齐或指错了位置。",
                "模组作者无需改动。核对命令行给的映射文件路径是否指向存在且可读的文件，或换回随发行包自带的那一份。",
                "CLS-004"));


        // ── 第六批（H11 / UNIM-228）：Forge 垫片登记期的冲突与用法错 ─────────────────────
        register(map, new Label(
                Refusals.CLIENT_KEYMAPPING_DUPLICATE, Owner.MOD_CONFLICT,
                "模组把一个按键绑定登记了两遍，两处互相顶掉，这次装载停在这里。",
                "去掉重复的那一处按键登记；按键名与两处位置见证据段。",
                "CLS-022"));
        register(map, new Label(
                Refusals.CLIENT_LAYER_DEFINITION_DUPLICATE, Owner.MOD_CONFLICT,
                "模组给同一个模型层定义了两份，先后登记的那份占位，这次装载停在这里。",
                "去掉重复的那一份模型层定义；层名与两处位置见证据段。",
                "CLS-022"));
        register(map, new Label(
                Refusals.CLIENT_OVERLAY_DUPLICATE, Owner.MOD_CONFLICT,
                "模组给同一个名字的界面叠加层登记了两遍，两处互相顶掉，这次装载停在这里。",
                "去掉重复的那一处叠加层登记，或给其中一个换名字；名字与两处位置见证据段。",
                "CLS-022"));
        register(map, new Label(
                Refusals.CLIENT_PARTICLE_PROVIDER_DUPLICATE, Owner.MOD_CONFLICT,
                "模组给同一种粒子登记了两份来源，后登记的那份不生效，这次装载停在这里。",
                "去掉重复的那一处粒子来源登记；粒子类型与两处位置见证据段。",
                "CLS-022"));
        register(map, new Label(
                Refusals.CLIENT_RENDERER_DUPLICATE, Owner.MOD_CONFLICT,
                "模组给同一种实体登记了两份渲染器，后登记的那份不生效，这次装载停在这里。",
                "去掉重复的那一处渲染器登记；实体类型与两处位置见证据段。",
                "CLS-022"));
        register(map, new Label(
                Refusals.CLIENT_TOOLTIP_FACTORY_DUPLICATE, Owner.MOD_CONFLICT,
                "模组给同一种提示框内容登记了两份工厂，后登记的那份不生效，这次装载停在这里。",
                "去掉重复的那一处提示框工厂登记；内容类型与两处位置见证据段。",
                "CLS-022"));
        register(map, new Label(
                Refusals.CONFIG_FILE_CONFLICT, Owner.MOD_CONFLICT,
                "两个模组（或两处声明）登记了同一个配置文件名，后者会盖掉前者，这次装载停在这里。",
                "去掉其中一个模组，或等作者改配置文件名；文件名与两个来源见证据段。",
                "CLS-022"));
        register(map, new Label(
                Refusals.FORGE_COMMAND_ALREADY_REGISTERED, Owner.MOD_CONFLICT,
                "有人把同一个命令根节点登记了两遍，第二遍会顶掉第一遍，这次装载停在这里。",
                "去掉重复的那一处命令登记；命令名与两处位置见证据段。",
                "CLS-022"));
        register(map, new Label(
                Refusals.NETWORK_CHANNEL_DUPLICATE, Owner.MOD_CONFLICT,
                "两个模组用了同一个网络通道名，后登记的那个会顶掉前者，这次装载停在这里。",
                "去掉其中一个模组，或等作者改通道名；通道名与两个来源见证据段。",
                "CLS-022"));
        register(map, new Label(
                Refusals.NETWORK_MESSAGE_INDEX_DUPLICATE, Owner.MOD_CONFLICT,
                "同一个网络通道里，两条消息用了同一个编号，收包时会解成另一条，这次装载停在这里。",
                "改掉其中一条消息的编号；通道名、编号与两条消息见证据段。",
                "CLS-022"));
        register(map, new Label(
                Refusals.NETWORK_MESSAGE_TYPE_DUPLICATE, Owner.MOD_CONFLICT,
                "同一个网络通道里，一种消息登记了两个编号，发包时只会用一个，这次装载停在这里。",
                "去掉重复的那一处消息登记；通道名、消息类型与两个编号见证据段。",
                "CLS-022"));
        register(map, new Label(
                Refusals.NETWORK_BUILDER_INCOMPLETE, Owner.MOD_DEFECT,
                "模组建网络通道时漏了一步，通道没建出来，属于模组自身的问题；这件这次没有加载。",
                "这一条是给作者看的：链式调用要把通道名、版本、两端收发都配齐再调构建。",
                "CLS-001"));
        register(map, new Label(
                Refusals.NETWORK_MESSAGE_INDEX_INVALID, Owner.MOD_DEFECT,
                "模组给网络消息用了负数编号，属于模组自身的问题；这件这次没有加载。",
                "这一条是给作者看的：消息编号必须是非负整数，上游同样拒负数。",
                "CLS-001"));
        register(map, new Label(
                Refusals.SPAWN_EGG_TYPE_UNAVAILABLE, Owner.MOD_DEFECT,
                "模组在实体还没注册好时就用刷怪蛋去问实体类型，属于模组自身的问题；这件这次没有加载。",
                "这一条是给作者看的：刷怪蛋要在注册完成之后再用，别在静态初始化里取实体类型。",
                "CLS-001"));
        // ---- 界面门面这一族（HostCodes.UI_*）：此前 17 个码全都没有标签，玩家面上一个字都没有。
        // 一条界面缺口对玩家意味着「少了个什么」——按钮、列表的一栏、设置页、启动画面的状态字——
        // 所以每条都写成「少了哪个东西、还能不能玩」，而不是一句「未知错误」。
        // 归属一律 LOADER_DEBT：这些都是加载器自己的门面没建起来，玩家不需要做任何事。
        register(map, new Label(
                HostCodes.UI_BUTTON_BUILD_FAILED, Owner.LOADER_DEBT,
                "标题画面上的模组按钮没能建起来，游戏可以继续，只是那扇入口打不开。",
                "先照常进游戏；模组列表的内容仍写在游戏目录的报告文件里。模组作者无需改动。",
                "CLS-002"));
        register(map, new Label(
                HostCodes.UI_BUTTON_DIMENSIONS_UNRESOLVED, Owner.LOADER_DEBT,
                "模组按钮的尺寸与位置算不出来，按钮可能错位或点不到，游戏可以继续。",
                "把窗口换成别的分辨率再试一次。模组作者无需改动。",
                "CLS-002"));
        register(map, new Label(
                HostCodes.UI_MODS_SCREEN_UNRESOLVED, Owner.LOADER_DEBT,
                "游戏起来了，但模组列表这一页没能建起来，看到的是游戏原本的那一页。",
                "游戏可以继续玩；装了哪些模组、哪一项没生效，写在游戏目录的报告文件里。",
                "CLS-002"));
        register(map, new Label(
                HostCodes.UI_MODS_FIELD_UNKNOWN, Owner.LOADER_DEBT,
                "模组列表里有一栏的内容读不懂，那一格会留空，其余照常显示。",
                "模组作者无需改动；缺的是哪一栏见同名证据行。",
                "CLS-002"));
        register(map, new Label(
                HostCodes.UI_MODS_SEARCH_UNSUPPORTED, Owner.LOADER_DEBT,
                "模组列表上方的搜索框能用，但筛选还没实现，输入之后列表不会变。",
                "先用滚动查找需要的模组；模组作者无需改动。",
                "CLS-002"));
        register(map, new Label(
                HostCodes.UI_MODS_DETAIL_OVERFLOW, Owner.LOADER_DEBT,
                "有一件模组的说明太长，列表里只显示了前面一段。",
                "模组作者无需改动；完整说明在模组自己的文件里。",
                "CLS-002"));
        register(map, new Label(
                HostCodes.UI_MODS_LIST_OVERFLOW, Owner.LOADER_DEBT,
                "装的模组太多，列表一页放不下，最后几件没有显示出来。",
                "卸掉暂时不用的模组，或看游戏目录的报告文件里完整的那份清单。",
                "CLS-002"));
        register(map, new Label(
                HostCodes.UI_MODS_OPEN_FOLDER_UNAVAILABLE, Owner.LOADER_DEBT,
                "模组列表上的「打开文件夹」按不动：这个系统上没有可用的打开方式。",
                "按旁边给出的路径自己打开那个文件夹。模组作者无需改动。",
                "CLS-002"));
        register(map, new Label(
                HostCodes.UI_MODS_CONFIG_UNAVAILABLE, Owner.LOADER_DEBT,
                "这件模组自带的设置界面打不开，游戏可以继续，只是它那一页设置这次改不了。",
                "模组作者无需改动；等维护者接上设置界面。",
                "CLS-002"));
        register(map, new Label(
                HostCodes.UI_ARBITRATION_SUMMARY_UNREADABLE, Owner.LOADER_DEBT,
                "启动前那份「这次装了什么、有没有冲突」的说明没能读出来。",
                "游戏仍可继续；那份说明文件在游戏目录里，可以自己打开看。",
                "CLS-002"));
        register(map, new Label(
                HostCodes.UI_ARBITRATION_SUMMARY_EMPTY, Owner.LOADER_DEBT,
                "启动前的冲突说明写出来了，但是空的。",
                "多半是这次没有发现冲突；若确实撞了车，请把这一行连同报告一起反馈。",
                "CLS-002"));
        register(map, new Label(
                HostCodes.UI_LOAD_REPORT_UNAVAILABLE, Owner.LOADER_DEBT,
                "这次的加载报告没能生成，界面里那份「本次启动说明」会是空的。",
                "重启一次再试；若仍是空的，请把这一行连同日志一起反馈。",
                "CLS-002"));
        register(map, new Label(
                HostCodes.UI_LOAD_REPORT_UNREADABLE, Owner.LOADER_DEBT,
                "加载报告的文件在，但读不出来（内容损坏、权限或文件被改动）。",
                "重启一次让报告重写；若仍读不出，请把那一份文件一起反馈。",
                "CLS-002"));
        register(map, new Label(
                HostCodes.UI_EARLY_TEXT_NOT_ASCII, Owner.LOADER_DEBT,
                "启动最早那几屏的字里有非 ASCII 字符，那一屏可能显示成方块。",
                "不影响进入游戏；模组作者无需改动。",
                "CLS-002"));
        register(map, new Label(
                HostCodes.UI_SPLASH_STATUS_FAILED, Owner.LOADER_DEBT,
                "启动画面上的状态字没画出来，你会看到游戏原版那张画面。",
                "不影响进入游戏；模组作者无需改动。",
                "CLS-002"));
        register(map, new Label(
                HostCodes.UI_SPLASH_VERSION_UNKNOWN, Owner.LOADER_DEBT,
                "启动画面上游戏版本那一格没能写出来，会显示成一串占位字。",
                "只影响这一行的显示；模组作者无需改动。",
                "CLS-002"));
        register(map, new Label(
                HostCodes.UI_LAUNCH_CHOICE_UNAVAILABLE, Owner.LOADER_DEBT,
                "这次启动需要在一对互斥的模组里挑一个，但没有可用的选择界面。",
                "在有界面的环境里启动一次完成选择，或手动把其中一个模组移出 mods 目录。",
                "CLS-002"));
        return Collections.unmodifiableMap(map);
    }

    private static void register(Map<String, Label> map, Label label) {
        if (map.put(label.code(), label) != null) {
            throw new IllegalStateException("标签重复登记，一个码只许有一条标签: " + label.code());
        }
    }

    /**
     * 人话必须真的像人话：没有码名、没有类名、没有「未知」。
     *
     * <p>校验放在标签构造里，而不是只在渲染时：一条写坏的人话应当在我们登记它的那一刻就炸，
     * 而不是等到某件制品真的被拒、玩家已经读到了它。
     */
    static void requireSpeakable(String player, String code) {
        if (CODE_SHAPE.matcher(player).find()) {
            throw new IllegalArgumentException("人话里出现了码名，玩家读不懂: " + code + " → " + player);
        }
        String lower = player.toLowerCase(Locale.ROOT);
        for (String banned : BANNED_PLAYER_WORDS) {
            if (lower.contains(banned)) {
                throw new IllegalArgumentException("人话里出现了不该给玩家看的词（" + banned + "）: " + code);
            }
        }
    }

    private static void requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("标签字段不得为空: " + field);
        }
    }

    /** 取标签；未登记返回空（供报表侧区分「没登记」与「登记为空」）。 */
    public static Optional<Label> of(String code) {
        return code == null ? Optional.empty() : Optional.ofNullable(TABLE.get(code));
    }

    /**
     * 取标签；未登记直接抛。
     *
     * <p>产出点应当用它而不是 {@link #of(String)}：一条没写人话的码打到玩家脸上，
     * 比在产出那一刻就炸掉更贵——前者玩家读不懂，后者我们当场知道。
     */
    public static Label require(String code) {
        Label label = code == null ? null : TABLE.get(code);
        if (label == null) {
            throw new CodeLabelMissing(String.valueOf(code));
        }
        return label;
    }

    /**
     * 取标签，并与产出点算出的归属对账：<b>归属的唯一来源是产出点的 {@link Attribution}</b>，
     * 本表里那一栏只用来交叉校验，不一致就以错记，不许拿表值当真。
     *
     * <p>三抛，各自对应一种记账错误：
     *
     * <ol>
     *   <li>没拿到 {@code attribution}：产出点漏传，不是「没有归属」；</li>
     *   <li>产出点算不出归属：{@code attribution} 本身不完整，责任人算不出来；</li>
     *   <li>表值与产出点值不同：同一件事在两处各说一套，读的人会按错的那一套去修。</li>
     * </ol>
     *
     * <p>表里 {@code owner} 为空的那一档不校验——那些码按定义会在两档之间落，标签正文已经把两档都写出来了。
     *
     * @throws IllegalArgumentException 上面三种情形之一
     */
    public static Label require(String code, Attribution attribution) {
        Label label = require(code);
        if (attribution == null) {
            throw new IllegalArgumentException(
                    "码 " + code + " 的产出点没有传 attribution：归属不许由码表折，必须由产出点算");
        }
        Optional<Owner> derived = FailureClassifier.ownerOf(attribution);
        if (derived.isEmpty()) {
            throw new IllegalArgumentException(
                    "码 " + code + " 的产出点算不出归属：attribution 本身不完整（" + attribution + "）");
        }
        if (label.owner().isPresent() && label.owner().get() != derived.get()) {
            Owner registered = label.owner().get();
            Owner computed = derived.get();
            throw new IllegalArgumentException("码 " + code + " 的归属两处不一致：表里写 " + registered
                    + "（" + Buckets.zoneOf(registered).name() + "）、产出点算出 " + computed
                    + "（" + Buckets.zoneOf(computed).name() + "）；归属只认产出点，表值留着只会让读的人按错的那一套修");
        }
        return label;
    }

    /** 已登记的码（顺序固定）；供用例核对「码表 = 标签表」的差集，缺的逐条列出来。 */
    public static Set<String> all() {
        return TABLE.keySet();
    }

    /**
     * owner 按定义为空的那几个码（「在两档之间落，填哪一档都有一半是假话」）。
     *
     * <p><b>为什么是一个派生访问器，而不是第二份名单</b>：这条事实的唯一来源是标签自己
     * （{@code owner().isEmpty()}），谁在表里留了空谁就在这个集合里；{@code CodeLabelRequireTest}
     * 另外把集合**钉成恰好一条**，于是「多留一个空就是洗归属」。消费方（导出面的字段判据）读这里，
     * 而不是自己写死一个码名——写死一个，白名单就有两处定义，迟早分叉。
     */
    public static Set<String> emptyOwnerCodes() {
        Set<String> codes = new java.util.LinkedHashSet<>();
        for (Label label : TABLE.values()) {
            if (label.owner().isEmpty()) {
                codes.add(label.code());
            }
        }
        return java.util.Collections.unmodifiableSet(codes);
    }
}
