package dev.unimute.host.patch;

import java.util.List;
import java.util.Optional;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * 程序化生成的 donor：字节由我们按 ASM 造，<b>仍然走既有那条解析路径</b>（标签 → 字节），只是字节的来源
 * 不是入口 jar 里的条目。
 *
 * <p><b>为什么需要一档「程序化」。</b>补丁表里绝大多数行的体是从 Forge 的补丁字节里机械搬过来的，所以那批
 * donor 由 {@code preflight/host/ForgePatchDonorMain} 在构建期派生、随入口 jar 发布，名字写在产物自己的名表
 * {@code META-INF/unimute-patch-donors.map} 里。但有一条不是这样：
 * {@code net/minecraft/class_1886}（{@code EnchantmentCategory}）在 Forge 47.4.28 的 universal jar 里
 * <b>没有字节</b>（它只存在于 Forge 的补丁段，不随 universal jar 分发），派生器无从搬。这条只能由我们按
 * 签名把体写出来。
 *
 * <p><b>为什么不在运行期另开一条只给它走的路径。</b>另开一条路的后果是「表里有一行、补丁机制却不知道它从哪
 * 取字节」——症状与「这一行本来不用补」完全一样。这里的做法是：标签照样由 {@link ForgePatchMembers} 按名字
 * 解析，名表里有就从 jar 取，名表里没有就问本类；两种来源在同一次 {@code apply} 里汇合，调用方只看见
 * 「标签 → 字节」。
 *
 * <p><b>签名从哪来（如实写，别写成按上游 javap 核实）。</b>目标类与签名来自两条：
 * <ol>
 *   <li>真机的 {@code NoSuchMethodError} 错误串
 *       {@code net.minecraft.class_1886.create(java.lang.String, java.util.function.Predicate)}；</li>
 *   <li>本仓的 {@code libs/maps/mojmap-intermediary-a577a487.tiny} 里
 *       {@code net/minecraft/world/item/enchantment/EnchantmentCategory} ↔ {@code net/minecraft/class_1886}。
 *       交接文字里把它写成 {@code net.minecraft.world.item.Tier} 是<b>错的</b>：同一份映射表里
 *       {@code Tier} 不是这个 id，而且 {@code Tier} 在 1.20.1 上没有任何 {@code create}。</li>
 * </ol>
 * 体的语义按 ForgeJavaDocs（1.20.1，{@code EnchantmentCategory} 页）的方法表推断：Forge 给这个枚举补了
 * {@code private Predicate delegate} 字段与 {@code static create(String, Predicate<Item>)}，实例走
 * {@code canEnchant} 时用那个 delegate。<b>未按上游 javap 核实</b>——universal jar 里没有这份字节，
 * 我们读到的是 javadoc 的形状；真机复跑之前这条签名都算「待补核」。
 *
 * <p><b>为什么需要三个成员而不只是 {@code create}。</b>原版 {@code class_1886} 是
 * {@code ACC_ABSTRACT} 的枚举（14 个常量各带 body），基类的 {@code method_8177}（{@code canEnchant}）是
 * {@code ACC_ABSTRACT}——只补 {@code create} 的话，拿到的实例一调 {@code canEnchant} 就是
 * {@code AbstractMethodError}，症状出现在游戏里、指向模组。所以这一份 donor 同时给出：
 * <ul>
 *   <li>{@code delegate} 字段（delegate 存哪儿）；</li>
 *   <li>{@code <init>(String,int,Predicate)}（造实例要一条能设 delegate 的构造器）；</li>
 *   <li>{@code create}（造实例）；</li>
 *   <li>{@code method_8177} 的具体实现（替换基类那条抽象方法，读 {@code delegate}）。</li>
 * </ul>
 * 常量自己 override 了 {@code method_8177}，所以这次替换对 14 个既有常量没有影响。
 *
 * <p><b>目标类必须先摘掉 {@code ACC_ABSTRACT}（类级），{@code method_8177} 必须先摘掉
 * {@code ACC_ABSTRACT}（方法级）。</b>前者见 {@code host/ClassTransforms} 的白名单第一条，后者由
 * {@code ClassPatchAppender} 在「用有体的实现替换一条抽象方法」时自动摘除。两处都摘掉之后这份字节才是
 * 可定义的具体类。
 */
public final class ProgrammaticDonors {

    /** 目标原版类内部名：{@code EnchantmentCategory}（intermediary 名）。 */
    static final String ENCHANTMENT_CATEGORY_TARGET = "net/minecraft/class_1886";

    /** 这份 donor 的标签，与 {@code ForgeVanillaPatchTable} 该行的 {@code donorClass()} 逐字一致。 */
    public static final String ENCHANTMENT_CATEGORY = "dev/unimute/patch/donor/EnchantmentCategoryPatchDonor";

    /** 成员名与描述符：与补丁表那一行共用同一组常量，不许两边各写一份。 */
    static final String CREATE = "create";
    static final String CREATE_DESCRIPTOR =
            "(Ljava/lang/String;Ljava/util/function/Predicate;)Lnet/minecraft/class_1886;";
    static final String CAN_ENCHANT = "method_8177";
    static final String CAN_ENCHANT_DESCRIPTOR = "(Lnet/minecraft/class_1792;)Z";
    static final String DELEGATE = "delegate";
    static final String DELEGATE_DESCRIPTOR = "Ljava/util/function/Predicate;";
    static final String CONSTRUCTOR_DESCRIPTOR = "(Ljava/lang/String;ILjava/util/function/Predicate;)V";

    /** 目标原版类内部名：{@code LootContext}（intermediary 名）。 */
    static final String LOOT_CONTEXT_TARGET = "net/minecraft/class_47";

    /** 这份 donor 的标签，与 {@code ForgeVanillaPatchTable} 该行的 {@code donorClass()} 逐字一致。 */
    public static final String LOOT_CONTEXT = "dev/unimute/patch/donor/LootContextPatchDonor";

    static final String QUERIED_LOOT_TABLE_ID = "queriedLootTableId";
    static final String QUERIED_LOOT_TABLE_ID_DESCRIPTOR = "Lnet/minecraft/class_2960;";
    static final String GET_QUERIED_LOOT_TABLE_ID = "getQueriedLootTableId";
    static final String GET_QUERIED_LOOT_TABLE_ID_DESCRIPTOR = "()Lnet/minecraft/class_2960;";
    static final String SET_QUERIED_LOOT_TABLE_ID = "setQueriedLootTableId";
    static final String SET_QUERIED_LOOT_TABLE_ID_DESCRIPTOR = "(Lnet/minecraft/class_2960;)V";

    /** 空值兜底的来源：{@code LootTableIdCondition.UNKNOWN_LOOT_TABLE}（由补丁面的另一族提供）。 */
    static final String UNKNOWN_LOOT_TABLE_OWNER = "net/minecraftforge/common/loot/LootTableIdCondition";
    static final String UNKNOWN_LOOT_TABLE = "UNKNOWN_LOOT_TABLE";

    /** 目标原版类内部名：{@code Item$Properties}（intermediary 名，带 {@code $} 的嵌套类）。 */
    static final String ITEM_PROPERTIES_TARGET = "net/minecraft/class_1792$class_1793";

    /** 这份 donor 的标签，与 {@code ForgeVanillaPatchTable} 该行的 {@code donorClass()} 逐字一致。 */
    public static final String ITEM_PROPERTIES = "dev/unimute/patch/donor/ItemPropertiesPatchDonor";

    static final String CAN_REPAIR = "canRepair";
    static final String CAN_REPAIR_DESCRIPTOR = "Z";
    static final String SET_NO_REPAIR = "setNoRepair";
    static final String SET_NO_REPAIR_DESCRIPTOR = "()Lnet/minecraft/class_1792$class_1793;";

    /** 全部程序化 donor 的标签，顺序稳定。 */
    /** 目标原版类内部名：{@code ArgumentTypeInfos}（intermediary 名）。 */
    static final String ARGUMENT_TYPE_INFOS_TARGET = "net/minecraft/class_2316";

    /** 这份 donor 的标签，与 {@code ForgeVanillaPatchTable} 该行的 {@code donorClass()} 逐字一致。 */
    public static final String ARGUMENT_TYPE_INFOS = "dev/unimute/patch/donor/ArgumentTypeInfosPatchDonor";

    /** 原版已有的静态表：{@code ArgumentTypeInfos.BY_CLASS}（{@code private static final Map}）。 */
    static final String BY_CLASS = "field_10921";
    static final String BY_CLASS_DESCRIPTOR = "Ljava/util/Map;";

    static final String REGISTER_BY_CLASS = "registerByClass";
    static final String REGISTER_BY_CLASS_DESCRIPTOR =
            "(Ljava/lang/Class;Lnet/minecraft/class_2314;)Lnet/minecraft/class_2314;";

    /** 全部程序化 donor 的标签，顺序稳定。 */
    private static final List<String> LABELS =
            List.of(ENCHANTMENT_CATEGORY, LOOT_CONTEXT, ITEM_PROPERTIES, ARGUMENT_TYPE_INFOS);

    private ProgrammaticDonors() {}

    /** 程序化 donor 的标签表：覆盖检查与自证行都读它，不各自写一份。 */
    public static List<String> labels() {
        return LABELS;
    }

    /**
     * 按标签取程序化字节。
     *
     * @param label 表里那一行的 {@code donorClass()}
     * @return 程序化字节；本类不认识这个标签时返回空（由调用方决定是「名表里有」还是「真的没有」）
     */
    public static Optional<byte[]> bytes(String label) {
        if (ENCHANTMENT_CATEGORY.equals(label)) {
            return Optional.of(enchantmentCategory());
        }
        if (LOOT_CONTEXT.equals(label)) {
            return Optional.of(lootContext());
        }
        if (ITEM_PROPERTIES.equals(label)) {
            return Optional.of(itemProperties());
        }
        if (ARGUMENT_TYPE_INFOS.equals(label)) {
            return Optional.of(argumentTypeInfos());
        }
        return Optional.empty();
    }

    /**
     * {@code EnchantmentCategory} 这一条 donor 的字节。
     *
     * <p>每次调用重新生成：产物是纯函数的输出（没有时间戳、没有哈希表遍历序），重复生成逐字节相同，
     * 而缓存一份可变字节数组会给调用方留下「改了一半」的机会。
     */
    static byte[] enchantmentCategory() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER | Opcodes.ACC_SYNTHETIC,
                ENCHANTMENT_CATEGORY, null, "java/lang/Enum", null);
        writer.visitField(Opcodes.ACC_PRIVATE, DELEGATE, DELEGATE_DESCRIPTOR, null, null).visitEnd();
        constructor(writer);
        create(writer);
        canEnchant(writer);
        writer.visitEnd();
        return writer.toByteArray();
    }

    /**
     * {@code <init>(String,int,Predicate)}：枚举的构造器必须先调 {@code java/lang/Enum.<init>(String,int)}，
     * 再把 delegate 存进字段。
     *
     * <p>{@code String}/{@code int} 两个参数是 {@code java.lang.Enum} 的约定（名字与序数）；被搬进目标类之后
     * 目标类自己的 {@code class_1886$N} 常量也走同一个父构造器，所以这条不需要任何额外变换。
     */
    private static void constructor(ClassWriter writer) {
        MethodVisitor ctor = writer.visitMethod(Opcodes.ACC_PRIVATE, "<init>", CONSTRUCTOR_DESCRIPTOR, null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitVarInsn(Opcodes.ALOAD, 1);
        ctor.visitVarInsn(Opcodes.ILOAD, 2);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, "java/lang/Enum", "<init>",
                "(Ljava/lang/String;I)V", false);
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitVarInsn(Opcodes.ALOAD, 3);
        ctor.visitFieldInsn(Opcodes.PUTFIELD, ENCHANTMENT_CATEGORY, DELEGATE, DELEGATE_DESCRIPTOR);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();
    }

    /**
     * {@code static create(String name, Predicate<Item> delegate)}：
     * {@code new EnchantmentCategory(name, values().length, delegate)}。
     *
     * <p>序数取 {@code values().length} 而不是另存一个计数器：枚举里新加的常量不进 {@code $VALUES}
     * （Forge 的可扩展枚举也是这样），但序数至少不与既有 14 个常量撞。名字由 {@code Enum} 的构造器设成
     * 调用方给的那个串，所以 {@code name()} 读得回来——这是这条用例要断言的取值之一。
     */
    private static void create(ClassWriter writer) {
        MethodVisitor create = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                CREATE, CREATE_DESCRIPTOR, null, null);
        create.visitCode();
        create.visitTypeInsn(Opcodes.NEW, ENCHANTMENT_CATEGORY);
        create.visitInsn(Opcodes.DUP);
        create.visitVarInsn(Opcodes.ALOAD, 0);
        create.visitMethodInsn(Opcodes.INVOKESTATIC, ENCHANTMENT_CATEGORY, "values",
                "()[Lnet/minecraft/class_1886;", false);
        create.visitInsn(Opcodes.ARRAYLENGTH);
        create.visitVarInsn(Opcodes.ALOAD, 1);
        create.visitMethodInsn(Opcodes.INVOKESPECIAL, ENCHANTMENT_CATEGORY, "<init>", CONSTRUCTOR_DESCRIPTOR, false);
        create.visitInsn(Opcodes.ARETURN);
        create.visitMaxs(0, 0);
        create.visitEnd();
    }

    /**
     * {@code method_8177(Item)}：{@code return this.delegate.test(item)}。
     *
     * <p>替换基类那条抽象方法。既有 14 个常量各自 override 了它（按 {@code instanceof} 判），所以替换只
     * 影响 {@code create} 造出来的实例。
     */
    private static void canEnchant(ClassWriter writer) {
        MethodVisitor canEnchant = writer.visitMethod(Opcodes.ACC_PUBLIC, CAN_ENCHANT,
                CAN_ENCHANT_DESCRIPTOR, null, null);
        canEnchant.visitCode();
        canEnchant.visitVarInsn(Opcodes.ALOAD, 0);
        canEnchant.visitFieldInsn(Opcodes.GETFIELD, ENCHANTMENT_CATEGORY, DELEGATE, DELEGATE_DESCRIPTOR);
        canEnchant.visitVarInsn(Opcodes.ALOAD, 1);
        canEnchant.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/function/Predicate", "test",
                "(Ljava/lang/Object;)Z", true);
        canEnchant.visitInsn(Opcodes.IRETURN);
        canEnchant.visitMaxs(0, 0);
        canEnchant.visitEnd();
    }

    /**
     * {@code LootContext} 这一条 donor 的字节：Forge 给原版类补的 {@code queriedLootTableId} 三件套。
     *
     * <p>体照抄上游 47.4.28 client jar 的字节码（{@code fcf268af…}）：
     * getter 在字段为空时返回 {@code LootTableIdCondition.UNKNOWN_LOOT_TABLE}（**不是 null**），
     * setter 是「先写者胜」——已设过不覆盖、传 null 不写。
     *
     * <p><b>两条分支的帧必须在这里显式给出</b>：{@link dev.unimute.inject.patch.ClassPatchAppender} 用的是
     * {@code COMPUTE_MAXS}，搬过去的方法体帧由来源类原样带走（见该类 javadoc 的帧策略那段）。
     * 少写一个 {@code visitFrame}，补丁后的类在第一次加载时就是 {@code VerifyError}。
     */
    static byte[] lootContext() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER | Opcodes.ACC_SYNTHETIC,
                LOOT_CONTEXT, null, "java/lang/Object", null);
        writer.visitField(Opcodes.ACC_PRIVATE, QUERIED_LOOT_TABLE_ID, QUERIED_LOOT_TABLE_ID_DESCRIPTOR,
                null, null).visitEnd();
        queriedLootTableIdGetter(writer);
        queriedLootTableIdSetter(writer);
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** {@code getQueriedLootTableId()}：{@code queriedLootTableId == null ? UNKNOWN_LOOT_TABLE : queryLootTableId}。 */
    private static void queriedLootTableIdGetter(ClassWriter writer) {
        MethodVisitor get = writer.visitMethod(Opcodes.ACC_PUBLIC, GET_QUERIED_LOOT_TABLE_ID,
                GET_QUERIED_LOOT_TABLE_ID_DESCRIPTOR, null, null);
        get.visitCode();
        Label known = new Label();
        get.visitVarInsn(Opcodes.ALOAD, 0);
        get.visitFieldInsn(Opcodes.GETFIELD, LOOT_CONTEXT_TARGET, QUERIED_LOOT_TABLE_ID,
                QUERIED_LOOT_TABLE_ID_DESCRIPTOR);
        get.visitJumpInsn(Opcodes.IFNONNULL, known);
        get.visitFieldInsn(Opcodes.GETSTATIC, UNKNOWN_LOOT_TABLE_OWNER, UNKNOWN_LOOT_TABLE,
                QUERIED_LOOT_TABLE_ID_DESCRIPTOR);
        get.visitInsn(Opcodes.ARETURN);
        get.visitLabel(known);
        get.visitFrame(Opcodes.F_SAME, 0, null, 0, null);
        get.visitVarInsn(Opcodes.ALOAD, 0);
        get.visitFieldInsn(Opcodes.GETFIELD, LOOT_CONTEXT_TARGET, QUERIED_LOOT_TABLE_ID,
                QUERIED_LOOT_TABLE_ID_DESCRIPTOR);
        get.visitInsn(Opcodes.ARETURN);
        get.visitMaxs(0, 0);
        get.visitEnd();
    }

    /** {@code setQueriedLootTableId(ResourceLocation)}：只在「还没设过」且「新值非空」时写。 */
    private static void queriedLootTableIdSetter(ClassWriter writer) {
        MethodVisitor set = writer.visitMethod(Opcodes.ACC_PUBLIC, SET_QUERIED_LOOT_TABLE_ID,
                SET_QUERIED_LOOT_TABLE_ID_DESCRIPTOR, null, null);
        set.visitCode();
        Label done = new Label();
        set.visitVarInsn(Opcodes.ALOAD, 0);
        set.visitFieldInsn(Opcodes.GETFIELD, LOOT_CONTEXT_TARGET, QUERIED_LOOT_TABLE_ID,
                QUERIED_LOOT_TABLE_ID_DESCRIPTOR);
        set.visitJumpInsn(Opcodes.IFNONNULL, done);
        set.visitVarInsn(Opcodes.ALOAD, 1);
        set.visitJumpInsn(Opcodes.IFNULL, done);
        set.visitVarInsn(Opcodes.ALOAD, 0);
        set.visitVarInsn(Opcodes.ALOAD, 1);
        set.visitFieldInsn(Opcodes.PUTFIELD, LOOT_CONTEXT_TARGET, QUERIED_LOOT_TABLE_ID,
                QUERIED_LOOT_TABLE_ID_DESCRIPTOR);
        set.visitLabel(done);
        set.visitFrame(Opcodes.F_SAME, 0, null, 0, null);
        set.visitInsn(Opcodes.RETURN);
        set.visitMaxs(0, 0);
        set.visitEnd();
    }

    /**
     * {@code Item$Properties} 这一条 donor 的字节：Forge 给原版物品属性补的 {@code canRepair} 与
     * {@code setNoRepair()}。
     *
     * <p>体照抄上游 47.4.28 client jar 的字节码（{@code fcf268af…}）：
     * {@code aload_0; iconst_0; putfield Item$Properties.canRepair:Z; aload_0; areturn}——
     * 也就是 {@code this.canRepair = false; return this;}。返回的是 {@code this} 而不是 void，
     * 模组普遍写成 {@code new Item.Properties().setNoRepair()} 这样的链式调用；写成 void 的话
     * 编译期就通不过，运行期则是 {@code NoSuchMethodError}（描述符里带着返回类型）。
     *
     * <p>字段名是 {@code canRepair}（默认 true），<b>不是</b> {@code noRepair}：上游 patched 字节里没有
     * {@code noRepair} 这个字段，写成 {@code putfield noRepair:Z} 会在补丁后类第一次加载时
     * {@code NoSuchFieldError}。
     *
     * <p>体里没有分支，所以不需要显式帧（对照 {@link #lootContext()} 那两条带 IFNULL/IFNONNULL 的体）。
     *
     * <p><b>补丁体里的成员名规则</b>：{@code canRepair} 与 {@code setNoRepair} 是 Forge 后加的成员，
     * intermediary 与 SRG 里都没有它们的名字（原版 {@code class_1792$class_1793} 的 7 个字段里没有任何
     * repair 字段），所以两个名字都保持 mojmap 原名，<b>不许</b>写成 {@code field_*} / {@code method_*}——
     * 模组字节码引用的就是原名，改了就是链接期 {@code NoSuchMethodError}，而报错指向模组。
     * 反过来：一旦补丁体要碰<b>原版已有</b>的字段或方法，那一侧必须换成 intermediary 名，不能照抄 mojmap。
     */
    static byte[] itemProperties() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER | Opcodes.ACC_SYNTHETIC,
                ITEM_PROPERTIES, null, "java/lang/Object", null);
        writer.visitField(Opcodes.ACC_PRIVATE, CAN_REPAIR, CAN_REPAIR_DESCRIPTOR, null, null).visitEnd();
        setNoRepair(writer);
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** {@code setNoRepair()}：{@code this.canRepair = false; return this;}。 */
    private static void setNoRepair(ClassWriter writer) {
        MethodVisitor set = writer.visitMethod(Opcodes.ACC_PUBLIC, SET_NO_REPAIR,
                SET_NO_REPAIR_DESCRIPTOR, null, null);
        set.visitCode();
        set.visitVarInsn(Opcodes.ALOAD, 0);
        set.visitInsn(Opcodes.ICONST_0);
        set.visitFieldInsn(Opcodes.PUTFIELD, ITEM_PROPERTIES_TARGET, CAN_REPAIR, CAN_REPAIR_DESCRIPTOR);
        set.visitVarInsn(Opcodes.ALOAD, 0);
        set.visitInsn(Opcodes.ARETURN);
        set.visitMaxs(0, 0);
        set.visitEnd();
    }

    /**
     * {@code ArgumentTypeInfos} 这一条 donor 的字节：Forge 给原版命令参数类型登记表补的
     * {@code registerByClass(Class, ArgumentTypeInfo)}。
     *
     * <p><b>体是「写进原版那张表再把自己返回」</b>，上游 47.4.28 client jar 的字节（{@code fcf268af…}）逐条是：
     * {@code getstatic ArgumentTypeInfos.BY_CLASS Ljava/util/Map;; aload_0; aload_1;
     * invokeinterface java/util/Map.put(Object,Object)Object; pop; aload_1; areturn}——
     * 也就是 {@code BY_CLASS.put(clazz, serializer); return serializer;}。返回类型是
     * {@code ArgumentTypeInfo} 而不是 {@code void}，模组普遍写成
     * {@code ArgumentTypeInfos.registerByClass(X.class, XInfo.INSTANCE)} 再把这个返回值存进字段。
     *
     * <p><b>donor 只声明这一个方法，不声明字段</b>：{@code BY_CLASS} 是原版就有的
     * {@code private static final Map}（intermediary 名 {@code field_10921}），再声明一遍就是把已有字段塞第二
     * 份。体里对它的引用用 intermediary 名，因为这是原版成员。
     *
     * <p>体里没有分支，所以不需要显式帧。
     */
    static byte[] argumentTypeInfos() {
        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER | Opcodes.ACC_SYNTHETIC,
                ARGUMENT_TYPE_INFOS, null, "java/lang/Object", null);
        registerByClass(writer);
        writer.visitEnd();
        return writer.toByteArray();
    }

    /** {@code registerByClass(Class, ArgumentTypeInfo)}：{@code BY_CLASS.put(clazz, serializer); return serializer;}。 */
    private static void registerByClass(ClassWriter writer) {
        MethodVisitor register = writer.visitMethod(Opcodes.ACC_PUBLIC | Opcodes.ACC_STATIC,
                REGISTER_BY_CLASS, REGISTER_BY_CLASS_DESCRIPTOR, null, null);
        register.visitCode();
        register.visitFieldInsn(Opcodes.GETSTATIC, ARGUMENT_TYPE_INFOS_TARGET, BY_CLASS, BY_CLASS_DESCRIPTOR);
        register.visitVarInsn(Opcodes.ALOAD, 0);
        register.visitVarInsn(Opcodes.ALOAD, 1);
        register.visitMethodInsn(Opcodes.INVOKEINTERFACE, "java/util/Map", "put",
                "(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;", true);
        register.visitInsn(Opcodes.POP);
        register.visitVarInsn(Opcodes.ALOAD, 1);
        register.visitInsn(Opcodes.ARETURN);
        register.visitMaxs(0, 0);
        register.visitEnd();
    }
}
