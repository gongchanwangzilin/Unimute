package dev.unimute.failure;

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
     * @param owner  归属，决定指路的形状
     * @param player 给玩家的一句话（≤ {@value #PLAYER_LIMIT} 字，不含码、不含类名）
     * @param fix    给对方的下一步；按 {@code owner} 有固定形状，见 {@link RefusalLine}
     * @param clause 条款号；环境类与事件类没有条款时写 {@code "-"}
     */
    public record Label(String code, Owner owner, String player, String fix, String clause) {
        public Label {
            requireText(code, "label.code");
            if (owner == null) {
                throw new IllegalArgumentException("标签必须带归属: " + code);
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
                Refusals.REGISTRY_IDENTIFIER_DUPLICATE, Owner.MOD_CONFLICT,
                "两个模组要注册同一个物品（或方块、实体），会互相顶掉。去掉其中一个再启动。",
                "去掉其中一个制品，或换成不冲突的版本；冲突的注册表与 id 见证据段。",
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
                Refusals.AT_LITERAL_UNKNOWN, Owner.MOD_DEFECT,
                "这个模组把一个注入点写成了一个不存在的名字，可能拼错了；这件模组这次没有加载。",
                "把 @At(\"…\") 换成上游词表里的取值，或删掉这一条注入。",
                "CLS-005"));
        register(map, new Label(
                Refusals.AT_SHIFT_UNKNOWN, Owner.MOD_DEFECT,
                "这个模组把一个注入位置写成了一个不存在的取值，可能拼错了；这件模组这次没有加载。",
                "把 shift=… 换成 NONE / BEFORE / AFTER / BY 之一，或删掉这一条注入。",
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

        // ── 我方债：玩家什么都不用做 ───────────────────────────────────────────
        register(map, new Label(
                Refusals.ENTRYPOINT_METHOD_REFERENCE_UNSUPPORTED, Owner.LOADER_DEBT,
                "这个模组用了 Fabric 支持的一种入口写法，加载器还没支持；游戏可以继续，这个模组的初始化不会执行。",
                "debt=<待分配>；模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-004"));
        register(map, new Label(
                Refusals.MIXIN_SLICE_MALFORMED, Owner.MOD_DEFECT,
                "这个模组写的一段注入范围自相矛盾（端点指不到一条指令，或起止方向反了），游戏没有启动。",
                "改成端点能对上一条真实指令的范围，或换成修好这个范围的版本；矛盾的端点见证据段。",
                "CLS-005"));
        register(map, new Label(
                Refusals.UNMAPPED_DECLARATIONS, Owner.LOADER_DEBT,
                "这个模组有一些声明，加载器还没能承接；游戏可以继续，那几项声明不会生效。",
                "debt=<待分配>；模组作者无需改动。逐条缺口的清单见 --dump-unmapped 输出。",
                "CLS-006"));
        register(map, new Label(
                Refusals.ENTRYPOINT_NOT_REACHED, Owner.LOADER_DEBT,
                "这个模组声明了自己的入口，但这次启动没有执行到，游戏可以继续；原因见同一条的下一行。",
                "debt=<待分配>；模组作者无需改动。原因由同一制品上更具体的那条明细给出。",
                "CLS-004"));
        register(map, new Label(
                Refusals.MIXIN_WILDCARD_NOT_EXPANDED, Owner.LOADER_DEBT,
                "加载器把一条通配注入送进了只收单值的入口，和模组无关；游戏可以继续，那条注入不会生效。",
                "debt=<待分配>；模组作者无需改动。修法是把调用点改到多值入口。",
                "CLS-005"));
        // 归属=我方缺陷（主导者 2026-11-30 裁定）：trace 自身不合法，走 INTERNAL_DEFECT 那条路，整件停下。
        // 不记「我方债」——债是「没做、继续加载」，这条是「我们坏了、停机请人交报告」，两件事。
        // 归属=冲突（主导者 2026-11-30 裁定）：注册项重名，整件拒绝是对的，改的是归因不是行为。
        // 待 L1 把 AttributionTable 那一栏同步改成 MOD_CONFLICT；该码目前还没有产出点（附录 D）。
        register(map, new Label(
                Refusals.REGISTRY_DUPLICATE_ENTRY, Owner.MOD_CONFLICT,
                "两个模组要注册同一个东西，会互相顶掉；请去掉其中一个再启动。",
                "去掉其中一个制品，或换成不冲突的版本；两处声明的位置见证据段。",
                "CLS-001"));

        // ── 能力缺口家族（69 条，逐条人话；族别决定「整件拒」还是「带缺口继续」）──

        // evidence: 声明原文 + 位置指针 + 我们的解析失败点
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_MALFORMED.code(), Owner.MOD_DEFECT,
                "这个模组有一条注入声明写得不完整，读不出它要改哪里；这件模组这次没有加载。",
                "补上完整的成员名与括号里的签名；改完会过注入目标解析这一关。",
                "CLS-005"));

        // evidence: 目标成员原文（构造器/静态初始化）+ 该类的字节码入口
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_TARGET_SCOPE_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组把注入打在构造器或静态初始化上，加载器还不支持这种位置；游戏可以继续，那段代码不会被改写。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-005"));

        // evidence: 处理器返回类型原文 + 目标类型 + 我们判不了宽度的那一步
        register(map, new Label(
                CapabilityGapCodes.Code.HANDLER_COERCION_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组的注入处理器要求把返回值转成另一种类型，加载器判断不了该转多宽；游戏可以继续，那一处注入不会生效。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-005"));

        // evidence: 重映射表条目原文 + 我们索引里该类型的键
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_TARGET_TYPE_REFERENCE_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组的重映射表里有一条类型引用，加载器解析不出；游戏可以继续，依赖它的那处注入不会生效。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-005"));

        // evidence: 目标类名 + 索引类数 + 覆盖来源与指纹
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_TARGET_CLASS_UNRESOLVED.code(), Owner.LOADER_DEBT,
                "这个模组要改的类不在加载器这次看到的游戏类里；游戏可以继续，相关功能不会生效。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-005"));

        // evidence: 签名原文 + 换算失败的那个类型
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_TARGET_DESCRIPTOR_UNTRANSLATED.code(), Owner.LOADER_DEBT,
                "这个模组写的成员签名，加载器没能换算到游戏那一侧的名字，所以对不上；游戏可以继续，那处注入不会生效。",
                "debt=<待分配>；模组作者无需改动。",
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
                "debt=<待分配>；模组作者无需改动。",
                "CLS-005"));

        // evidence: 成员的 access 标记 + 放宽规则是否命中
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_TARGET_NOT_ACCESSIBLE.code(), Owner.LOADER_DEBT,
                "这个模组要改的成员在游戏里是私有的，加载器没能放开它；游戏可以继续，那处注入不会生效。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-005"));

        // evidence: 通配原文 + 我们算出的命中数
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_TARGET_WILDCARD_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组用带通配符的目标写法，加载器还没有一次打多处的通道；游戏可以继续，那些目标不会生效。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-005"));

        // evidence: 正则原文 + 我们试过的匹配方式
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_TARGET_SELECTOR_REGEX_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组用正则表达式挑注入目标，加载器还不解释正则；游戏可以继续，那处注入不会生效。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-005"));

        // evidence: 成员名与签名 + 索引覆盖类数 + 查过的父类层数
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_TARGET_MEMBER_UNRESOLVED.code(), Owner.LOADER_DEBT,
                "这个模组要改的成员，在加载器这次看到的游戏类里找不到；游戏可以继续，相关功能不会生效。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-005"));

        // evidence: 已探查的层级 + 父链
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_TARGET_INHERITED_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组的目标成员在更上层的父类里，而加载器只查到一层；游戏可以继续，那处注入不会生效。",
                "debt=<待分配>；模组作者无需改动。",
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
                "debt=<待分配>；模组作者无需改动。",
                "CLS-010"));

        // evidence: 身份三栏里哪几栏缺 + 元数据入口位置
        register(map, new Label(
                CapabilityGapCodes.Code.MOD_IDENTITY_UNKNOWN.code(), Owner.LOADER_DEBT,
                "这份制品的身份没读全，游戏可以继续，只是模组列表里那几栏会留空。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-006"));

        // evidence: 待补证据
        register(map, new Label(
                CapabilityGapCodes.Code.UI_BRAND_TITLE_FAILED.code(), Owner.LOADER_DEBT,
                "窗口标题没能换成加载器的标题，游戏可以继续，你会看到游戏原来的标题。",
                "debt=<待分配>；模组作者无需改动。",
                "-"));

        // evidence: 待补证据
        register(map, new Label(
                CapabilityGapCodes.Code.UI_BRAND_TITLE_THREAD_UNPROVEN.code(), Owner.LOADER_DEBT,
                "窗口标题的改动没有可验证的证据，游戏可以继续，只是标题可能还是原来的。",
                "debt=<待分配>；模组作者无需改动。",
                "-"));

        // evidence: 描述符路径 + 我们查过的三份描述符
        register(map, new Label(
                CapabilityGapCodes.Code.SOURCE_LOADER_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组用的来源格式，加载器还不认识；游戏可以继续，但它声明的功能不会生效。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-006"));

        // evidence: 入口声明原文 + 参数形态
        register(map, new Label(
                CapabilityGapCodes.Code.ENTRYPOINT_ARGUMENT_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组的入口需要一种启动参数，加载器还不支持；游戏可以继续，它的初始化可能拿不到这些参数。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-004"));

        // evidence: 注解原文 + 出现次数
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_INJECTOR_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组用了加载器还不支持的注入注解；游戏可以继续，那几处注入不会生效。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-005"));

        // evidence: 配置里要求的次数 + 配置文件路径
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_REQUIRE_COUNT_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组要求每处注入至少命中若干次，加载器还没有这个计数能力；游戏可以继续，那处注入不会生效。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-005"));

        // evidence: 注入点原文 + 我们的词表
        register(map, new Label(
                CapabilityGapCodes.Code.AT_KIND_UNKNOWN.code(), Owner.LOADER_DEBT,
                "这个模组用的注入点种类，加载器还不认识；游戏可以继续，那处注入不会生效。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-005"));

        // evidence: 平移写法的原文
        register(map, new Label(
                CapabilityGapCodes.Code.AT_SHIFT_BY_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组要求注入点按指令条数平移，加载器只支持向前和向后两个方向；游戏可以继续，那处注入不会生效。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-005"));

        // evidence: 元素原文与它所在的注入点
        register(map, new Label(
                CapabilityGapCodes.Code.AT_ELEMENT_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组在注入点上写了加载器还不支持的元素；游戏可以继续，那处注入不会生效。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-005"));

        // evidence: 区间原文与元素名
        register(map, new Label(
                CapabilityGapCodes.Code.SLICE_ELEMENT_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组在注入区间上写了加载器还不支持的元素；游戏可以继续，那处注入不会生效。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-005"));

        // evidence: 端点原文
        register(map, new Label(
                CapabilityGapCodes.Code.SLICE_SPECIFIER_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组要求把一整段区间都算进去，加载器只支持收敛到一条指令；游戏可以继续，那处注入不会生效。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-005"));

        // evidence: 注解原文 + 元素名
        register(map, new Label(
                CapabilityGapCodes.Code.ELEMENT_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组用了加载器还不支持的注解元素；游戏可以继续，那处注入不会生效。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-005"));

        // evidence: 数组原文 + 目标个数
        register(map, new Label(
                CapabilityGapCodes.Code.SELECTOR_TARGET_ARRAY_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组用数组形式列出了多个注入目标，加载器还没支持；游戏可以继续，那些目标不会生效。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-005"));

        // evidence: 放宽文件的条目数 + 包内路径
        register(map, new Label(
                CapabilityGapCodes.Code.ACCESS_WIDENER_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组用放宽文件开放了私有成员，加载器还不处理这种文件；游戏可以继续，依赖它的功能可能出错。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-006"));

        // evidence: 插件配置原文 + 类名
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_PLUGIN_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组带了会改注入集合的插件，加载器不在流程里执行它；游戏可以继续，实际生效的注入可能和它预期不同。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-005"));

        // evidence: 嵌套条目名 + 内层描述符
        register(map, new Label(
                CapabilityGapCodes.Code.NESTED_JAR_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组把依赖打在自己的包里，加载器还没展开这一层；游戏可以继续，内层声明不会生效。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-006"));

        // evidence: 适配器声明原文
        register(map, new Label(
                CapabilityGapCodes.Code.LANGUAGE_ADAPTER_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组用一种非 Java 语言写的入口，加载器还没有对应的适配层；游戏可以继续，它的初始化不会执行。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-006"));

        // evidence: 声明条目数 + 包内路径
        register(map, new Label(
                CapabilityGapCodes.Code.ACCESS_TRANSFORMER_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组用访问转换声明开放成员，加载器还不处理这种声明；游戏可以继续，依赖它的功能可能出错。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-006"));

        // evidence: 规则原文 + 断在哪一跳（找类/找成员/认修饰符）
        register(map, new Label(
                CapabilityGapCodes.Code.ACCESS_TRANSFORMER_UNRESOLVED.code(), Owner.LOADER_DEBT,
                "这个模组的一条访问转换规则，加载器解析不到目标；游戏可以继续，那条放宽不会生效。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-006"));

        // evidence: 期望的规则条数 vs 实际读到的条数 + 数据路径
        register(map, new Label(
                CapabilityGapCodes.Code.ACCESS_TRANSFORMER_SOURCE_MISSING.code(), Owner.LOADER_DEBT,
                "加载器自带的那份访问放宽数据没读到，本次只有模组自己的那几条生效；游戏可以继续，部分功能可能出错。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-006"));

        // evidence: 规则原文 + 查过的来源（索引 / 别名表 / 本批制品自有类）与各自的命中数
        register(map, new Label(
                CapabilityGapCodes.Code.ACCESS_TRANSFORMER_TARGET_ABSENT.code(), Owner.LOADER_DEBT,
                "这个模组的一条访问放宽规则指向的类或成员在游戏里找不到，加载器跳过了那一条；游戏可以继续，依赖这条放宽的功能可能出错。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-006"));

        // evidence: 声明的配置数 + 实际接到的注入类数
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_TARGETS_UNDECLARED.code(), Owner.MOD_DEFECT,
                "这个模组的注入类没有写清楚要改哪个类（缺 @Mixin(targets=…)）；这件模组这次没有加载。",
                "补上 @Mixin(targets = \"<目标类全名>\")，或删掉这个注入类。",
                "CLS-032"));
        // 归属从 LOADER_DEBT 改成 MOD_DEFECT：这是「声明与承载对账不上」，模组侧的事。
        // 文案也改成让玩家能据以找模组作者，而不是等我们「分配债」。
        register(map, new Label(
                Refusals.MIXIN_DECLARATION_MISSING, Owner.MOD_DEFECT,
                "这个模组声明了注入配置，包里却没有对应的注入类；这件模组这次没有加载。",
                "确认 jar 里带着 mixin 类与它的配置，或删掉那份配置声明。",
                "CLS-005"));

        // evidence: 重映射表路径 + 包内条目数
        register(map, new Label(
                CapabilityGapCodes.Code.REFMAP_DECLARED_BUT_ABSENT.code(), Owner.LOADER_DEBT,
                "这个模组的重映射表在包里但读不到，加载器按原名继续；游戏可以继续，部分注入可能落空。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-005"));

        // evidence: 官方类名 + 我们已有的投影来源
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_TARGET_NAME_NOT_PROJECTED.code(), Owner.LOADER_DEBT,
                "这个模组按官方名写了目标类，加载器没有那张类级对照表；游戏可以继续，那处注入不会生效。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-005"));

        // evidence: 声明出现的位置与注解原文
        register(map, new Label(
                CapabilityGapCodes.Code.UNIQUE_CLASS_LEVEL_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组在类级别上声明了唯一成员，加载器还不支持这种写法；游戏可以继续，那条声明不会生效。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-005"));

        // evidence: 字段或方法级别的私有成员声明（与类级那枚分开记，两条债的修法不同）
        register(map, new Label(
                CapabilityGapCodes.Code.UNIQUE_MEMBER_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组用了 Mixin 私有成员，加载器暂时不会把它和游戏里的同名成员隔开；模组其余功能照常加载。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-005"));

        // evidence: 内层库名 + 跳过原因
        register(map, new Label(
                CapabilityGapCodes.Code.NESTED_LIBRARY_SKIPPED.code(), Owner.LOADER_DEBT,
                "这个模组内嵌的依赖库被加载器跳过了；游戏可以继续，依赖它的那部分可能有缺失。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-006"));

        // evidence: 订阅声明原文
        register(map, new Label(
                CapabilityGapCodes.Code.EVENT_LISTENER_UNRESOLVED.code(), Owner.LOADER_DEBT,
                "这个模组订阅的事件，加载器认不出落点，回调不会派发；游戏可以继续，相关行为不会发生。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-006"));

        // evidence: 钩子声明原文
        register(map, new Label(
                CapabilityGapCodes.Code.CLIENT_HOOK_UNRESOLVED.code(), Owner.LOADER_DEBT,
                "这个模组的客户端钩子，加载器没找到落点；游戏可以继续，相关画面或输入不会生效。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-006"));

        // evidence: 配置条目 + 包内查过的条目数
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_CLASS_BYTES_ABSENT.code(), Owner.LOADER_DEBT,
                "这个模组的注入配置点名的类在包里不存在；游戏可以继续，那条注入不会生效。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-005"));

        // evidence: 注册值类型 + 注册表名
        register(map, new Label(
                CapabilityGapCodes.Code.REGISTRY_VALUE_CLASS_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组注册的东西类型，加载器还不支持；游戏可以继续，那个注册项不会出现。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-006"));

        // evidence: 注册表标识
        register(map, new Label(
                CapabilityGapCodes.Code.REGISTRY_SLOT_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组往一个加载器还不认识的注册表里注册东西；游戏可以继续，那个注册项不会出现。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-006"));

        // evidence: 注册调用原文
        register(map, new Label(
                CapabilityGapCodes.Code.REGISTRY_UNMAPPED.code(), Owner.LOADER_DEBT,
                "这个模组注册东西的写法，加载器认得出但没办法映射；游戏可以继续，那个注册项不会出现。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-006"));

        // evidence: 订阅形态原文 + 条数
        register(map, new Label(
                CapabilityGapCodes.Code.EVENT_UNMAPPED.code(), Owner.LOADER_DEBT,
                "这个模组订阅事件的方式，加载器认得出但没办法映射；游戏可以继续，那些回调不会发生。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-006"));

        // evidence: 调用形态原文
        register(map, new Label(
                CapabilityGapCodes.Code.CLIENT_UNMAPPED.code(), Owner.LOADER_DEBT,
                "这个模组用客户端接口的方式，加载器认得出但没办法映射；游戏可以继续，相关画面功能不会生效。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-006"));

        // evidence: 入口类名 + 包内条目
        register(map, new Label(
                CapabilityGapCodes.Code.MOD_CLASS_UNRESOLVED.code(), Owner.LOADER_DEBT,
                "这个模组描述里点名的入口类在包里不存在；游戏可以继续，它的初始化不会执行。",
                "debt=<待分配>；模组作者无需改动。",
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
                "debt=<待分配>；模组作者无需改动。",
                "CLS-006"));

        // evidence: 制品名 + SrgMapping.shared() 为空 + 待投影的 SRG 值个数
        register(map, new Label(
                CapabilityGapCodes.Code.SRG_PROJECTION_UNAVAILABLE.code(), Owner.LOADER_DEBT,
                "这个模组用的是 SRG 名字，而这次 SRG 映射表没带上，名字换不过来；游戏可以继续，换不过去的部分不会生效。",
                "debt=<待分配>；模组作者无需改动（声明本身是合法上游语义）。",
                "CLS-006"));

        // evidence: 键名 + 描述符路径
        register(map, new Label(
                CapabilityGapCodes.Code.METADATA_KEY_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组的描述里有加载器还不处理的键；游戏可以继续，只是那几项设置不生效。",
                "debt=<待分配>；模组作者无需改动。",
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
                "debt=<待分配>；模组作者无需改动。",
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
                "debt=<待分配>；模组作者无需改动。",
                "CLS-005"));

        // evidence: 索引类数 + 被查的名字 + 覆盖来源
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_TARGET_COVERAGE_UNPROVEN.code(), Owner.LOADER_DEBT,
                "这个模组要改的名字不在加载器索引覆盖的范围内；游戏可以继续，那处注入不会生效。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-005"));

        // evidence: 名字原文 + 我们试过的几套拼写
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_TARGET_SELECTOR_NAMESPACE_UNKNOWN.code(), Owner.LOADER_DEBT,
                "这个模组写的名字认得出，但加载器判断不了它属于哪套命名；游戏可以继续，那处注入不会生效。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-005"));

        // evidence: 声明的服务文件路径 + 我们缺的那个阶段名
        register(map, new Label(
                CapabilityGapCodes.Code.LAUNCH_PLUGIN_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组带了启动插件，加载器整段启动插件流程都还没有；游戏可以继续，插件做的改动不会发生。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-006"));

        // evidence: 期望与实际指纹 + 索引路径 + 类数
        register(map, new Label(
                CapabilityGapCodes.Code.HOST_INDEX_PROVENANCE_MISMATCH.code(), Owner.LOADER_DEBT,
                "加载器读到的类索引和当前版本对不上，判断可能基于旧索引；游戏可以继续，但结论可能不准。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-006"));

        // evidence: 仲裁入口处的计划数 + 仍然为空的选择器
        register(map, new Label(
                CapabilityGapCodes.Code.INJECT_PLAN_UNRESOLVED_AT_ARBITRATION.code(), Owner.LOADER_DEBT,
                "加载器自己的流水线漏回填了一步，这处注入没法继续；游戏可以继续。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-005"));

        // evidence: 候选列表 + 选择器原文
        register(map, new Label(
                CapabilityGapCodes.Code.INJECT_TARGET_AMBIGUOUS.code(), Owner.LOADER_DEBT,
                "这个模组的注入落点有多个同样合法的候选，加载器选不出唯一一个；游戏可以继续，那处注入不会生效。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-005"));

        // evidence: 模组 id + 复合名（外层包!/内层包）
        register(map, new Label(
                CapabilityGapCodes.Code.MOD_ARTIFACT_UNRESOLVED.code(), Owner.LOADER_DEBT,
                "这个模组的字节，加载器没能定位到（可能在嵌套层里）；游戏可以继续，它的注入不会生效。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-006"));

        // evidence: 该注入源的类数与扫描条数
        register(map, new Label(
                CapabilityGapCodes.Code.INJECTION_NO_PLAN.code(), Owner.LOADER_DEBT,
                "这个模组的一个注入源一条计划都没生成，加载器没算出原因；游戏可以继续，那段注入不会生效。",
                "debt=<待分配>；模组作者无需改动。",
                "CLS-005"));

        register(map, new Label(
                Refusals.CLIENT_DUPLICATE_HOOK, Owner.MOD_CONFLICT,
                "这个模组在同一个客户端界面上接管了两次，加载器按冲突处理拒绝加载，游戏没有启动。",
                "去掉这个模组里重复挂接的那一份，或换成没有重复挂接的版本；两处挂接点见证据段。",
                "CLS-001"));
        register(map, new Label(
                Refusals.CRITICAL_DEPENDENCY_CONFLICT, Owner.MOD_CONFLICT,
                "两个模组都想独占同一类功能的实现，两件互相冲突，无法同时加载；去掉其中一个再启动。",
                "去掉其中一个模组，或换成不再各自独占同一领域的版本；两件制品与领域名见证据段。",
                "CLS-001"));
        register(map, new Label(
                CapabilityGapCodes.Code.LOADER_FAMILY_AMBIGUOUS.code(), Owner.LOADER_DEBT,
                "这件模组会自己去探 NeoForge 有没有，而 1.20.1 上加载器分不出它装的是 Forge 还是 NeoForge；"
                        + "游戏可以继续，它按 Forge 那条路走。",
                "debt=<待分配>；模组作者无需改动。1.20.1 的 Forge 与 NeoForge 共用同一套描述符与包名。",
                "CLS-001"));
        register(map, new Label(
                Refusals.CROSS_PLATFORM_API_CONFLICT, Owner.MOD_CONFLICT,
                "这个模组同时带了两套互相排斥的平台底层调用，两套互相冲突，无法同时加载；只留其中一套再启动。",
                "换成只面向一种加载器编译的版本，或去掉其中一族调用；两族代表类见证据段。",
                "CLS-001"));
        register(map, new Label(
                Refusals.DEPENDENCY_UNRESOLVABLE, Owner.MOD_DEFECT,
                "这个模组要求的依赖版本范围解析不出来，按规则拒绝加载，游戏没有启动；这是模组本身的问题，请向该模组作者报告。",
                "把依赖范围改成简单的下限写法（例如一点零以上），或换成依赖写明白的版本；原文见证据段。",
                "CLS-028"));
        register(map, new Label(
                Refusals.EVENT_DISPATCH_FAILED, Owner.MOD_DEFECT,
                "这个模组的事件处理代码抛了异常，那一次事件没能走完，游戏没有启动。",
                "改掉抛出异常的那处监听器，或换成已经修好的版本；模组与事件类型见证据段。",
                "CLS-001"));
        register(map, new Label(
                Refusals.EVENT_DUPLICATE_SUBSCRIPTION, Owner.MOD_CONFLICT,
                "这个模组把同一个监听器在同一类事件上订了两次，重复派发会让效果跑两遍，游戏没有启动。",
                "去掉重复的那一次订阅，或换成没有重复订阅的版本；事件类型见证据段。",
                "CLS-001"));
        register(map, new Label(
                Refusals.MOD_ARCHIVE_PATH_TRAVERSAL, Owner.MOD_DEFECT,
                "这个模组包里有文件想写到游戏目录之外，加载器按规则拒绝加载，游戏没有启动；这是模组本身的问题，请向该模组作者报告。",
                "删掉那个越出包根的路径，或换成正常打包的版本；违规条目见证据段。",
                "CLS-004"));
        register(map, new Label(
                Refusals.REGISTRY_DUPLICATE, Owner.MOD_CONFLICT,
                "同一件制品把一个注册项声明了两遍，加载器按冲突处理拒绝加载，游戏没有启动。",
                "删掉重复的那一处声明，或换成不重复注册的版本；注册表与条目 id 见证据段。",
                "CLS-001"));
        register(map, new Label(
                Refusals.REGISTRY_NAMESPACE_RESERVED, Owner.MOD_CONFLICT,
                "这个模组往原版保留的命名空间里注册内容，那一片 id 属于原版，游戏没有启动。",
                "换成自己的命名空间再注册，或换成不占用保留名的版本；占用的条目 id 见证据段。",
                "CLS-001"));
        register(map, new Label(
                CapabilityGapCodes.Code.ARG_TRANSFORM_UNIMPLEMENTED.code(), Owner.LOADER_DEBT,
                "这个模组要求改写一处调用参数，加载器还没实现这种改写；游戏可以继续，那处参数保持原样。",
                "debt=<待分配>；模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-005"));
        register(map, new Label(
                CapabilityGapCodes.Code.BLOCK_EVENT_GROW_ALLOW_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "有模组要求阻止一次作物生长，原版那一处给不了这个结果；游戏可以继续，作物照常生长。",
                "debt=<待分配>；模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-006"));
        register(map, new Label(
                CapabilityGapCodes.Code.CAPABILITY_DATA_NOT_PERSISTED.code(), Owner.LOADER_DEBT,
                "挂在物品或方块上的能力数据不会被存档保存，重新读档之后这些数据会归零；游戏可以继续。",
                "debt=<待分配>；模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-006"));
        register(map, new Label(
                CapabilityGapCodes.Code.CLIENT_GUI_CUSTOMIZE_UNDISPATCHED.code(), Owner.LOADER_DEBT,
                "这个模组订阅了自定义界面外观的事件，加载器按裁定不派发这一类；游戏可以继续，外观保持原样。",
                "debt=<待分配>；模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-006"));
        register(map, new Label(
                CapabilityGapCodes.Code.ENTRYPOINT_METHOD_REFERENCE_UNRESOLVED.code(), Owner.LOADER_DEBT,
                "这个模组的入口指向一个方法，类在、写法加载器不认识；游戏可以继续，它的初始化不会执行。",
                "debt=<待分配>；模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-004"));
        register(map, new Label(
                CapabilityGapCodes.Code.EVENT_DISPATCH_INCOMPLETE.code(), Owner.LOADER_DEBT,
                "有一类事件，加载器派发到一半停下了，没有走完；游戏可以继续，订阅它的模组会少收到一部分。",
                "debt=<待分配>；模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-006"));
        register(map, new Label(
                CapabilityGapCodes.Code.EVENT_PAYLOAD_UNAVAILABLE.code(), Owner.LOADER_DEBT,
                "派发时该交给监听器的事件对象，加载器造不出来，这一次派发被跳过；游戏可以继续。",
                "debt=<待分配>；模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-006"));
        register(map, new Label(
                CapabilityGapCodes.Code.EVENT_TYPE_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组订阅的事件类型，加载器这边没有对应物，那一条订阅收不到事件；游戏可以继续。",
                "debt=<待分配>；模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-006"));
        register(map, new Label(
                CapabilityGapCodes.Code.INTERFACE_INJECTION_REFERENCE_UNREACHED.code(), Owner.LOADER_DEBT,
                "这个模组引用了原版类上的一个接口，加载器没把那条接口补上；游戏可以继续，相关调用会失败。",
                "debt=<待分配>；模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-005"));
        register(map, new Label(
                CapabilityGapCodes.Code.INTERFACE_INJECTION_SUPER_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "有一段注入要把父类换成另一种实体类，字节层面加载器做不到；游戏可以继续，那段代码仍按原版跑。",
                "debt=<待分配>；模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-005"));
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_SLICE_FORM_UNIMPLEMENTED.code(), Owner.LOADER_DEBT,
                "这个模组用了合法但加载器还没实现的一种注入范围写法；游戏可以继续，那处注入不会生效。",
                "debt=<待分配>；模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-005"));
        register(map, new Label(
                CapabilityGapCodes.Code.MIXIN_SLICE_UNSUPPORTED.code(), Owner.LOADER_DEBT,
                "这个模组用了一种加载器不解释的注入端点写法；游戏可以继续，依赖那个端点的那段注入不会生效。",
                "debt=<待分配>；模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-005"));
        register(map, new Label(
                CapabilityGapCodes.Code.NESTED_LIBRARY_UNISOLATED.code(), Owner.LOADER_DEBT,
                "两个模组各自内嵌了同一个库，加载器识别出来了但运行期隔不开，两份都装了进去；游戏可以继续。",
                "debt=<待分配>；模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-006"));
        register(map, new Label(
                CapabilityGapCodes.Code.REGISTRY_VALUE_ABSENT.code(), Owner.LOADER_DEBT,
                "这个模组要往一个注册槽里取值，而加载器没有那个注册表的实现；游戏可以继续，那一处取不到值。",
                "debt=<待分配>；模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-006"));
        register(map, new Label(
                CapabilityGapCodes.Code.RESOURCE_PACK_FORMAT_INCOMPATIBLE.code(), Owner.LOADER_DEBT,
                "这个模组自带的资源包声明的格式版本，加载器不认；游戏可以继续，只是那几张贴图和声音可能不显示。",
                "debt=<待分配>；模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-006"));
        register(map, new Label(
                CapabilityGapCodes.Code.STATIC_MEMBER_PATCH_UNAVAILABLE.code(), Owner.LOADER_DEBT,
                "这个模组要求往原版类上补一个静态成员，加载器还没做这一步；游戏可以继续，依赖它的那处功能可能不生效。",
                "debt=<待分配>；模组作者无需改动。修好后这一件会自动恢复。",
                "CLS-006"));
        register(map, new Label(
                CapabilityGapCodes.Code.UNREGISTERED_DECLARATION_FORM.code(), Owner.LOADER_DEBT,
                "这个模组有一条声明用了加载器没登记过的写法；游戏可以继续，那一条不会生效。",
                "debt=<待分配>；模组作者无需改动。修好后这一件会自动恢复。",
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
                Refusals.MOD_METADATA_INVALID, Owner.MOD_DEFECT,
                "这个模组的描述文件里有字段写错了类型或格式；这件模组这次没有加载。",
                "按描述文件的字段类型改过来，或删掉重复声明的那一项；出错的字段与期望类型见证据段。",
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
                "debt=<待分配>；模组作者无需改动。原因是加载器的映射表有类级行、却没把成员换掉。",
                "CLS-006"));

        register(map, new Label(
                Refusals.DEPENDENCY_CONFLICT, Owner.MOD_CONFLICT,
                "有两个模组对同一个依赖提出了互相矛盾的版本要求，加载器没法同时满足；游戏没有启动。",
                "去掉其中一个模组，或换成对同一版本都满足的版本；两个制品与冲突的最小集见证据段。",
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

    /** 已登记的码（顺序固定）；供用例核对「码表 = 标签表」的差集，缺的逐条列出来。 */
    public static Set<String> all() {
        return TABLE.keySet();
    }
}
