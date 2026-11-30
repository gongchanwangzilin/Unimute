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
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * 给<b>原版类</b>追加静态成员：Forge 补丁形态的通用机制，不带任何渲染语义。
 *
 * <p>为什么不能靠「新建一个类」：上游 Forge 的补丁是直接打在原版类上的，模组字节里写的是
 * {@code invokestatic net/minecraft/class_4696.getRenderLayers(...)}——owner 就是原版类本身。
 * 我们把同样的能力放进自己的新类，模组那条调用永远打不到，退化成运行期的
 * {@code NoSuchMethodError}，而玩家读到的是「模组坏了」。
 *
 * <p>本类只做一件事：<b>按表把成员从「来源类」搬进「目标类」</b>。表（追加哪些成员、来源类是哪个）由宿主
 * （L5）给数据，这里不含任何「渲染类型」「液体渲染」之类的判断——那些写在 {@code inject/**} 里，将来每条
 * 补丁都要在注入层再长一份，而注入层本来只该回答「字节怎么改」。
 *
 * <p><b>帧策略：{@code COMPUTE_MAXS}，追加成员的帧由来源类原样带过来。</b>不选 {@code COMPUTE_FRAMES} 的理由
 * 是它可以算得比原版更差：重算要解析整份类里每个方法的公共父类，而我们手上的类表是「宿主 + 库 + 参评集制品」，
 * 缺一条父链就会让校验器判整个类过不去——把一份原版好字节改成验不过的字节，代价远大于收益。搬过来的方法体来自
 * 编译时就用同一套宿主命名的来源类，它的 {@code StackMapTable} 本来就在目标类的世界里成立。
 */
public final class ClassPatchAppender {

    /**
     * 追加一项成员：来源类里的 {@code name + descriptor}。
     *
     * @param name       成员名
     * @param descriptor 方法描述符或字段描述符（{@code (…)…} 或 {@code L…;/I} 这类类型描述符）
     */
    public record Member(String name, String descriptor) {

        public Member {
            name = Objects.requireNonNull(name, "patch.member.name");
            descriptor = Objects.requireNonNull(descriptor, "patch.member.descriptor");
        }

        /** 方法描述符以 {@code (} 开头；其余按字段处理（与 ASM 自己的判定一致）。 */
        public boolean isMethod() {
            return descriptor.startsWith("(");
        }

        @Override
        public String toString() {
            return name + descriptor;
        }
    }

    /**
     * 一次追加的结果：成功带字节与落点，失败带码与理由，第三种是<b>有意跳过</b>（目标类已经声明了同名同描述符的
     * 成员——接口已被满足，再来一份就是重复成员，{@code ClassFormatError}）。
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
     * @param members     要追加的成员表；空表返回「跳过」而不是静默成功
     * @return 追加后的字节，或带码的拒绝
     */
    public static Result apply(byte[] targetBytes, byte[] donorBytes, List<Member> members) {
        Objects.requireNonNull(targetBytes, "patch.targetBytes");
        Objects.requireNonNull(donorBytes, "patch.donorBytes");
        Objects.requireNonNull(members, "patch.members");
        if (members.isEmpty()) {
            return Result.skipped("", "补丁表是空的：没有要追加的成员，因此不改这份字节");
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
        Set<String> existing = new LinkedHashSet<>();
        for (MethodNode method : target.methods) {
            existing.add(method.name + method.desc);
        }
        for (FieldNode field : target.fields) {
            existing.add(field.name + field.desc);
        }

        List<Member> toAdd = new ArrayList<>();
        List<String> alreadyThere = new ArrayList<>();
        Set<String> added = new LinkedHashSet<>();
        for (Member member : members) {
            String key = member.name() + member.descriptor();
            if (existing.contains(key) || added.contains(key)) {
                alreadyThere.add(key);
                continue;
            }
            if (member.isMethod() ? !donorMethods.containsKey(key) : !donorFields.containsKey(key)) {
                return Result.refused(LedgerCodes.CLIENT_RENDER_TYPE_PATCH_ABSENT,
                        "补丁表要求追加 " + key + "，但来源类 " + donorName.replace('/', '.')
                                + " 里没有这个成员；不追加的话，模组那侧对 " + targetName.replace('/', '.')
                                + "#" + member.name() + " 的调用会在运行期变成 NoSuchMethodError，"
                                + "而日志里长得像模组的错");
            }
            toAdd.add(member);
            added.add(key);
        }
        if (toAdd.isEmpty()) {
            return Result.skipped(targetName.replace('/', '.'),
                    "目标类已经声明了补丁表要求的全部成员（" + String.join(", ", alreadyThere)
                            + "），不再追加第二份");
        }
        for (Member member : toAdd) {
            String key = member.name() + member.descriptor();
            int access = member.isMethod() ? donorMethods.get(key).access : donorFields.get(key).access;
            if ((access & Opcodes.ACC_STATIC) == 0) {
                return Result.refused(LedgerCodes.CLIENT_RENDER_TYPE_PATCH_ABSENT,
                        "补丁表里的 " + key + " 在来源类 " + donorName.replace('/', '.')
                                + " 里不是 static：追加实例成员会把 this 换成目标类的实例，"
                                + "而调用点写的是 invokestatic，两边对不上");
            }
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
        writer.visitEnd();
        return Result.applied(writer.toByteArray(), targetName.replace('/', '.') + "#"
                + String.join(",", toAdd.stream().map(Member::toString).toList()),
                "追加 " + toAdd.size() + " 项成员" + (alreadyThere.isEmpty() ? ""
                        : "（另有 " + alreadyThere.size() + " 项目标类已有，未重复追加：" + String.join(", ", alreadyThere) + "）"));
    }

    private static ClassNode read(byte[] bytes) {
        ClassNode node = new ClassNode();
        new ClassReader(bytes).accept(node, 0);
        return node;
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
