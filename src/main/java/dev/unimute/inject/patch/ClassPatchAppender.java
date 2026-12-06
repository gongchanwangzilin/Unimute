package dev.unimute.inject.patch;

import dev.unimute.inject.LedgerCodes;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * 给<b>原版类</b>打补丁成员：追加新成员，或替换既有成员的实现。Forge 补丁形态的通用机制，
 * 不含任何业务语义。
 *
 * <p>为什么不能靠「新建一个类」：上游 Forge 的补丁直接打在原版类上，模组字节里写的是
 * {@code invokestatic net/minecraft/class_4696.getRenderLayers(...)} 或
 * {@code invokevirtual net/minecraft/class_1735.getSlotIndex()}——owner 就是原版类本身。
 * 我们把同样的能力放进自己的新类，模组那些调用永远打不到，退化成运行期的
 * {@code NoSuchMethodError}，而玩家读到的是「模组坏了」。
 *
 * <p>本类只做一件事：<b>按表把成员从「来源类」搬进「目标类」</b>。表（补哪些成员、来源类是哪个）由宿主
 * （L5）给数据，这里不含任何「渲染类型」「槽位背景」之类的判断——那些写在 {@code inject/**} 里，
 * 将来每条补丁都要在注入层再长一份，而注入层本来只该回答「字节怎么改」。
 *
 * <p><b>帧策略：{@code COMPUTE_MAXS}，搬过来的方法体的帧由来源类原样带过来。</b>不选
 * {@code COMPUTE_FRAMES} 的理由是它可以算得比原版更差：重算要解析整份类里每个方法的公共父类，而我们手上的
 * 类表是「宿主 + 库 + 参评集制品」，缺一条父链就会让校验器判整个类过不去——把一份原版好字节改成验不过的字节，
 * 代价远大于收益。搬过来的方法体来自编译时就用同一套宿主命名的来源类，它的 {@code StackMapTable} 本来就在
 * 目标类的世界里成立。
 *
 * <p><b>成员的 static 与否照来源类的声明抄，不在这里判。</b>决定它的是模组那条调用写的是
 * {@code invokestatic} 还是 {@code invokevirtual}（Forge 补丁两种都有：{@code ItemBlockRenderTypes} 是静态，
 * {@code Slot#getSlotIndex} 是实例），而我们看不到模组。抓一种形态当判据，另一族补丁就会静默落错。
 */
public final class ClassPatchAppender {

    /** 一条成员怎么落：目标类没有就追加，或者目标类已有、把它的实现换掉。 */
    public enum Mode {
        /** 目标类里没有这个成员时追加一份。 */
        APPEND,
        /**
         * 目标类里已有这个成员、但它的实现是原版的（例如 {@code getNoItemIcon} 恒 {@code return null}），
         * 用来源类的实现把它换掉。
         *
         * <p>这一档必须单独存在：只补新方法、不改这条回读，模组设进去的值会被原版实现静默吞掉，
         * 日志里什么都没有——那是「静默少做」，比缺方法贵得多。
         */
        REPLACE
    }

    /**
     * 要落的一项成员：来源类里的 {@code name + descriptor}，以及落法。
     *
     * @param name       成员名
     * @param descriptor 方法描述符或字段描述符（{@code (…)…} 或 {@code L…;/I} 这类类型描述符）
     * @param mode       追加还是替换实现
     */
    public record Member(String name, String descriptor, Mode mode) {

        public Member {
            name = Objects.requireNonNull(name, "patch.member.name");
            descriptor = Objects.requireNonNull(descriptor, "patch.member.descriptor");
            Objects.requireNonNull(mode, "patch.member.mode");
        }

        /** 只追加的成员。 */
        public Member(String name, String descriptor) {
            this(name, descriptor, Mode.APPEND);
        }

        /** 方法描述符以 {@code (} 开头；其余按字段处理（与 ASM 自己的判定一致）。 */
        public boolean isMethod() {
            return descriptor.startsWith("(");
        }

        @Override
        public String toString() {
            return mode == Mode.APPEND ? name + descriptor : "=" + name + descriptor;
        }
    }

    /**
     * 一次补丁的结果：成功带字节与落点，失败带码与理由，第三种是<b>有意跳过</b>（表里每一项目标类都已经是
     * 补丁后的形态——接口已被满足，再来一份就是重复成员，{@code ClassFormatError}）。
     */
    public record Result(byte[] bytes, String site, String code, String detail, boolean skipped) {

        public Result {
            Objects.requireNonNull(detail, "patch.result.detail");
            code = code == null ? "" : code;
            site = site == null ? "" : site;
        }

        static Result applied(byte[] bytes, String site, String detail) {
            return new Result(bytes, site, "", detail, false);
        }

        static Result refused(String code, String detail) {
            return new Result(null, "", code, detail, false);
        }

        static Result skipped(String site, String detail) {
            return new Result(null, site, "", detail, true);
        }

        public boolean applied() {
            return bytes != null;
        }
    }

    private ClassPatchAppender() {}

    /**
     * 按表把成员从来源类搬进目标类。
     *
     * @param targetBytes 目标类（原版类）字节；调用方保证它就是宿主里那份将要被定义的字节
     * @param donorBytes  来源类字节：里面装着要搬过去的成员，编译时用的是同一套宿主命名
     * @param members     要落的成员表；空表返回「跳过」而不是静默成功
     * @return 补过之后的字节，或带码的拒绝
     */
    public static Result apply(byte[] targetBytes, byte[] donorBytes, List<Member> members) {
        Objects.requireNonNull(targetBytes, "patch.targetBytes");
        Objects.requireNonNull(donorBytes, "patch.donorBytes");
        Objects.requireNonNull(members, "patch.members");
        if (members.isEmpty()) {
            return Result.skipped("", "补丁表是空的：没有要落的成员，因此不改这份字节");
        }

        ClassNode target = read(targetBytes);
        ClassNode donor = read(donorBytes);
        String targetName = target.name;
        String donorName = donor.name;

        Map<String, MethodNode> donorMethods = new LinkedHashMap<>();
        for (MethodNode method : donor.methods) {
            donorMethods.put(method.name + method.desc, method);
        }
        Map<String, FieldNode> donorFields = new LinkedHashMap<>();
        for (FieldNode field : donor.fields) {
            donorFields.put(field.name + field.desc, field);
        }
        Map<String, MethodNode> targetMethods = new LinkedHashMap<>();
        for (MethodNode method : target.methods) {
            targetMethods.put(method.name + method.desc, method);
        }
        Set<String> targetHas = new LinkedHashSet<>(targetMethods.keySet());
        for (FieldNode field : target.fields) {
            targetHas.add(field.name + field.desc);
        }

        List<Member> toAdd = new ArrayList<>();
        List<Member> toReplace = new ArrayList<>();
        List<String> alreadyThere = new ArrayList<>();
        Set<String> planned = new LinkedHashSet<>();
        for (Member member : members) {
            String key = member.name() + member.descriptor();
            boolean donorHas = member.isMethod() ? donorMethods.containsKey(key) : donorFields.containsKey(key);
            if (!donorHas) {
                return Result.refused(LedgerCodes.CLIENT_RENDER_TYPE_PATCH_ABSENT,
                        "补丁表要求落 " + key + "，但来源类 " + donorName.replace('/', '.')
                                + " 里没有这个成员；不落的话，模组那侧对 " + targetName.replace('/', '.')
                                + "#" + member.name() + " 的调用会在运行期变成 NoSuchMethodError，"
                                + "而日志里长得像模组的错");
            }
            if (member.mode() == Mode.REPLACE) {
                MethodNode existing = member.isMethod() ? targetMethods.get(key) : null;
                if (existing == null) {
                    return Result.refused(LedgerCodes.CLIENT_RENDER_TYPE_PATCH_ABSENT,
                            "补丁表要求改 " + targetName.replace('/', '.') + "#" + key
                                    + " 的实现，但目标类里没有这个成员；改实现与新增是两件事，"
                                    + "目标没有就没有「改」可言");
                }
                if (sameInstructions(existing, donorMethods.get(key), donorName, targetName)) {
                    alreadyThere.add(key);
                    continue;
                }
                toReplace.add(member);
                planned.add(key);
                continue;
            }
            if (targetHas.contains(key) || planned.contains(key)) {
                alreadyThere.add(key);
                continue;
            }
            toAdd.add(member);
            planned.add(key);
        }
        if (toAdd.isEmpty() && toReplace.isEmpty()) {
            return Result.skipped(targetName.replace('/', '.'),
                    "目标类已经是补丁后的形态（" + String.join(", ", alreadyThere) + "），不再改这份字节");
        }
        for (Member member : toReplace) {
            target.methods.remove(targetMethods.get(member.name() + member.descriptor()));
        }

        ClassWriter writer = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        target.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature,
                    String[] exceptions) {
                MethodVisitor plain = super.visitMethod(access, name, descriptor, signature, exceptions);
                return plain == null ? null : new RebaseVisitor(plain, donorName, targetName);
            }
        });
        for (Member member : toAdd) {
            String key = member.name() + member.descriptor();
            if (member.isMethod()) {
                MethodNode method = donorMethods.get(key);
                MethodVisitor visitor = writer.visitMethod(method.access, method.name, method.desc,
                        method.signature, method.exceptions.toArray(new String[0]));
                if (visitor != null) {
                    // 注释不搬：来源类上的注解是给我们的补丁机制看的（例如标记哪些成员要搬），
                    // 原版类拿到它们只会在反射里多出一堆我们自己的标记。
                    method.accept(new RebaseVisitor(visitor, donorName, targetName));
                }
            } else {
                FieldNode field = donorFields.get(key);
                FieldVisitor visitor = writer.visitField(field.access, field.name, field.desc, field.signature,
                        field.value);
                if (visitor != null) {
                    visitor.visitEnd();
                }
            }
        }
        for (Member member : toReplace) {
            String key = member.name() + member.descriptor();
            MethodNode replacement = donorMethods.get(key);
            // 访问标志取目标类原有那条：这是原版已有的成员，可见性与 final 属于原版的约定，
            // 来源类那份只是它的实现。**唯一例外是 ACC_ABSTRACT**：抽象方法没有 Code，带 Code 的抽象方法在
            // JVM 里是非法类。用有体的实现替换一条抽象方法，结果必然退化成「抽象方法带体」的坏字节，
            // 所以这里必须把 ACC_ABSTRACT 摘掉——判据是「替换方的体非空」，不是按目标类名或成员名放行。
            int access = targetMethods.get(key).access;
            if ((access & Opcodes.ACC_ABSTRACT) != 0 && replacement.instructions.size() > 0) {
                access &= ~Opcodes.ACC_ABSTRACT;
            }
            MethodVisitor visitor = writer.visitMethod(access, replacement.name, replacement.desc,
                    replacement.signature, replacement.exceptions.toArray(new String[0]));
            if (visitor != null) {
                replacement.accept(new RebaseVisitor(visitor, donorName, targetName));
            }
        }
        writer.visitEnd();
        List<String> done = new ArrayList<>();
        toAdd.forEach(member -> done.add(member.toString()));
        toReplace.forEach(member -> done.add("=" + member.name() + member.descriptor()));
        return Result.applied(writer.toByteArray(),
                targetName.replace('/', '.') + "#" + String.join(",", done),
                "落 " + done.size() + " 项（追加 " + toAdd.size() + "、改实现 " + toReplace.size() + "）"
                        + (alreadyThere.isEmpty() ? ""
                        : "；另有 " + alreadyThere.size() + " 项早就是补丁后的形态：" + String.join(", ", alreadyThere)));
    }

    private static ClassNode read(byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        return node;
    }

    /**
     * 两段方法体是不是逐条指令相同。
     *
     * <p>只用来判<b>幂等</b>：「目标类里这份实现已经就是来源类那份」时不再重写一遍。比的是指令序列本身，
     * 不做语义上的等价判断——判断等价会让我们以为「看着一样」的实现不用换，而实际上差一条指令就是错的行为。
     */
    private static boolean sameInstructions(MethodNode left, MethodNode right, String donor, String target) {
        if (left.instructions.size() != right.instructions.size()
                || left.tryCatchBlocks.size() != right.tryCatchBlocks.size()) {
            return false;
        }
        return bodySignature(left, donor, target).equals(bodySignature(right, donor, target));
    }

    /**
     * 方法体的可比签名：逐条指令写出它的「搬过去之后长什么样」。
     *
     * <p>为什么不能直接比 {@code toString()}：ASM 的指令节点没有覆写它，输出是对象身份；
     * 而引用来源类自己的指令 owner 又会因为搬过一次而不同。两头都要处理，否则「已经落过」会被判成
     * 「还没落」，每次重试都重写一遍。
     */
    private static String bodySignature(MethodNode method, String donor, String target) {
        StringBuilder out = new StringBuilder();
        for (AbstractInsnNode node : method.instructions) {
            out.append(node.getOpcode()).append(':');
            switch (node) {
                case org.objectweb.asm.tree.VarInsnNode var -> out.append("v").append(var.var);
                case org.objectweb.asm.tree.IntInsnNode integer -> out.append("i").append(integer.operand);
                case org.objectweb.asm.tree.LdcInsnNode ldc -> out.append("c").append(ldc.cst);
                case org.objectweb.asm.tree.FieldInsnNode field -> out.append(rename(field.owner, donor, target))
                        .append('.').append(field.name).append(':').append(field.desc);
                case org.objectweb.asm.tree.MethodInsnNode call -> out.append(rename(call.owner, donor, target))
                        .append('.').append(call.name).append(call.desc).append(':').append(call.itf);
                case org.objectweb.asm.tree.TypeInsnNode type -> out.append(rename(type.desc, donor, target));
                case org.objectweb.asm.tree.JumpInsnNode jump ->
                        out.append("j").append(method.instructions.indexOf(jump.label));
                case org.objectweb.asm.tree.LabelNode label ->
                        out.append("L").append(method.instructions.indexOf(label));
                case org.objectweb.asm.tree.LineNumberNode line -> out.append("line").append(line.line);
                default -> out.append(node.getClass().getSimpleName());
            }
            out.append(';');
        }
        return out.toString();
    }

    private static String rename(String name, String donor, String target) {
        return donor.equals(name) ? target : name;
    }

    /**
     * 把「来源类自己」的引用改到目标类上：搬过去的方法体里 {@code getstatic Donor.field}、
     * {@code invokestatic Donor.helper} 这类指令的 owner 必须变成目标类，否则运行时去找的还是来源类。
     */
    private static final class RebaseVisitor extends MethodVisitor {
        private final String donor;
        private final String target;

        RebaseVisitor(MethodVisitor delegate, String donor, String target) {
            super(Opcodes.ASM9, delegate);
            this.donor = donor;
            this.target = target;
        }

        private String owner(String name) {
            return donor.equals(name) ? target : name;
        }

        @Override
        public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
            super.visitFieldInsn(opcode, owner(owner), name, descriptor);
        }

        @Override
        public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
            super.visitMethodInsn(opcode, owner(owner), name, descriptor, isInterface);
        }

        @Override
        public void visitTypeInsn(int opcode, String type) {
            super.visitTypeInsn(opcode, owner(type));
        }

        @Override
        public void visitLdcInsn(Object value) {
            if (value instanceof Type constant && constant.getSort() == Type.OBJECT) {
                super.visitLdcInsn(Type.getObjectType(owner(constant.getInternalName())));
                return;
            }
            super.visitLdcInsn(value);
        }
    }
}
