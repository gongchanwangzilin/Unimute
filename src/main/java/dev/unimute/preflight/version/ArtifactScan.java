package dev.unimute.preflight.version;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.Handle;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * 制品侧的事实：它自己声明了什么、它对外引用了什么、它要求改宿主什么。
 *
 * <p>三件事分开收集，因为它们对应三个判定，而混在一起就分不出「它调了」与「它要求改」：
 *
 * <ul>
 *   <li>{@link Ref}：字节码里的对外引用（类型、方法、字段）。判定 1 的输入；</li>
 *   <li>{@link MethodDecl} + {@link ClassDecl}：制品自己声明的方法及其直接超类型。判定 2 的「覆写」那一半；</li>
 *   <li>{@link Target}：Mixin 注解指向的类与成员。判定 2 的「Mixin 改写」与判定 3 的全部输入。</li>
 * </ul>
 *
 * <p>嵌套 jar（JiJ）按真实形态展开：Fabric 生态里模组自带库是常态，只扫顶层条目会把它们当成「宿主没有的类」。
 *
 * <p>两条不做的事，写出来而不是悄悄跳过：
 * <ol>
 *   <li>没有描述符的注入目标（<b>只写方法名</b>，Forge 侧常见）不判成员存在性——按名字猜描述符会得到假否定，
 *       它们进 {@link Unresolved}，由判定侧记成「我方未证」；</li>
 *   <li>{@code @Invoker} 的成员描述符不推导（接收者形态会改变形参表），同样进 {@link Unresolved}。</li>
 * </ol>
 */
public final class ArtifactScan {

    /** 引用种类。 */
    public static final String KIND_CLASS = "CLASS";
    public static final String KIND_METHOD = "METHOD";
    public static final String KIND_FIELD = "FIELD";

    private static final String MIXIN = "Lorg/spongepowered/asm/mixin/Mixin;";
    private static final String SHADOW = "Lorg/spongepowered/asm/mixin/Shadow;";
    private static final String OVERWRITE = "Lorg/spongepowered/asm/mixin/Overwrite;";
    private static final String ACCESSOR = "Lorg/spongepowered/asm/mixin/gen/Accessor;";
    private static final String INVOKER = "Lorg/spongepowered/asm/mixin/gen/Invoker;";
    private static final Set<String> METHOD_TARGETING = Set.of(
            "Lorg/spongepowered/asm/mixin/injection/Inject;",
            "Lorg/spongepowered/asm/mixin/injection/Redirect;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyArg;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyArgs;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyConstant;",
            "Lorg/spongepowered/asm/mixin/injection/ModifyVariable;");
    private static final int MAX_NESTED_DEPTH = 3;
    private static final int READ_FLAGS = ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES;

    /** 一个类声明：直接父类与接口，判定「覆写」时要知道它继承的是谁。 */
    public record ClassDecl(String owner, String superName, List<String> interfaces, int access) {}

    /** 一个方法声明（只有制品自己的类）。 */
    public record MethodDecl(String owner, String name, String descriptor, int access) {}

    /** 一条对外引用；{@code where} 是它在制品里的位置（{@code 类#方法+描述符}）。 */
    public record Ref(String kind, String owner, String member, String descriptor, String where) {
        /** 去重键：同一个符号在多处引用只算一条，但保留第一次出现的位置。 */
        String key() {
            return kind + '\u0000' + owner + '\u0000' + member + '\u0000' + descriptor;
        }

        public String symbol() {
            return KIND_CLASS.equals(kind) ? owner : owner + "#" + member + descriptor;
        }
    }

    /** 一个「要求改宿主」的目标：注解原文指向的类/成员。 */
    public record Target(String mixinClass, String targetClass, String kind, String member, String descriptor,
            String annotation) {
        public String symbol() {
            return KIND_CLASS.equals(kind) ? targetClass : targetClass + "#" + member + descriptor;
        }
    }

    /** 一个读到了但没能转成「可核对目标」的注解（带原因：不静默跳过）。 */
    public record Unresolved(String mixinClass, String annotation, String detail) {}

    /** 一次扫描的全部事实。 */
    public record Result(
            String artifact,
            String sha256,
            Set<String> ownClasses,
            List<ClassDecl> classes,
            List<MethodDecl> methods,
            List<Ref> refs,
            List<Target> targets,
            List<Unresolved> unresolved,
            int nestedJars) {}

    private ArtifactScan() {}

    public static Result scan(Path jar) throws IOException {
        Objects.requireNonNull(jar, "jar");
        byte[] bytes = Files.readAllBytes(jar);
        Collector collector = new Collector();
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            collect(zip, collector, 0);
        }
        return new Result(
                jar.getFileName().toString(),
                VersionTables.sha256(bytes),
                Set.copyOf(collector.ownClasses),
                List.copyOf(collector.classes),
                List.copyOf(collector.methods),
                collector.refs(),
                List.copyOf(collector.targets),
                List.copyOf(collector.unresolved),
                collector.nestedJars);
    }

    private static void collect(ZipFile zip, Collector collector, int depth) throws IOException {
        for (ZipEntry entry : java.util.Collections.list(zip.entries())) {
            if (entry.isDirectory()) {
                continue;
            }
            String name = entry.getName();
            if (name.endsWith(".class") && !name.startsWith("META-INF/")) {
                try (InputStream in = zip.getInputStream(entry)) {
                    new ClassReader(in.readAllBytes()).accept(collector.visitor(), READ_FLAGS);
                }
            } else if (name.endsWith(".jar") && depth < MAX_NESTED_DEPTH) {
                collector.nestedJars++;
                try (InputStream in = zip.getInputStream(entry)) {
                    expandNested(in.readAllBytes(), collector, depth + 1);
                }
            }
        }
    }

    private static void expandNested(byte[] jarBytes, Collector collector, int depth) throws IOException {
        try (ZipInputStream nested = new ZipInputStream(new java.io.ByteArrayInputStream(jarBytes))) {
            ZipEntry entry;
            while ((entry = nested.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                byte[] data = nested.readAllBytes();
                if (entry.getName().endsWith(".class") && !entry.getName().startsWith("META-INF/")) {
                    new ClassReader(data).accept(collector.visitor(), READ_FLAGS);
                } else if (entry.getName().endsWith(".jar") && depth < MAX_NESTED_DEPTH) {
                    collector.nestedJars++;
                    expandNested(data, collector, depth + 1);
                }
            }
        }
    }

    /** 收集器：所有访问点写这里，最后去重冻结。 */
    private static final class Collector extends ClassVisitor {
        private final Set<String> ownClasses = new LinkedHashSet<>();
        private final List<ClassDecl> classes = new ArrayList<>();
        private final List<MethodDecl> methods = new ArrayList<>();
        private final Map<String, Ref> refs = new LinkedHashMap<>();
        private final List<Target> targets = new ArrayList<>();
        private final List<Unresolved> unresolved = new ArrayList<>();
        private int nestedJars;

        /** 当前类。 */
        private String owner;

        /** 当前类的 {@code @Mixin} 目标（类注解先于成员被访问）。 */
        private final List<String> mixinTargets = new ArrayList<>();

        /** 当前方法。 */
        private String methodName;
        private String methodDescriptor;
        private int methodAccess;
        private String where;

        Collector() {
            super(Opcodes.ASM9);
        }

        List<Ref> refs() {
            return List.copyOf(refs.values());
        }

        ClassVisitor visitor() {
            return this;
        }

        /** 记一条引用。空 owner 不记：ASM 给的 owner 不会是空串，空串只可能是我们自己的归属逻辑算错。 */
        private void ref(String kind, String refOwner, String member, String descriptor) {
            if (refOwner != null && !refOwner.isEmpty()) {
                Ref ref = new Ref(kind, refOwner, member, descriptor, where);
                refs.putIfAbsent(ref.key(), ref);
            }
        }

        /** 方法描述符：形参与返回值里的类型都是引用面的一部分。 */
        private void refDescriptor(String descriptor) {
            if (descriptor != null) {
                for (Type type : Type.getArgumentTypes(descriptor)) {
                    refType(type);
                }
                refType(Type.getReturnType(descriptor));
            }
        }

        /**
         * 字段描述符：是**类型**描述符，不是方法描述符。
         *
         * <p>两者不能混着喂给 {@code Type.getArgumentTypes}——它按方法形态解析，遇到 {@code I}
         * 这种字段描述符会读越界。这正是本类第一版在 {@code @Shadow} 字段上抛
         * {@code StringIndexOutOfBoundsException} 的原因。
         */
        private void refFieldDescriptor(String descriptor) {
            if (descriptor != null) {
                refType(Type.getType(descriptor));
            }
        }

        /**
         * {@code visitTypeInsn} 的 operand 有两种形态：普通类型是内部名（{@code net/minecraft/class_310}），
         * 而 {@code ANEWARRAY} 新建多维数组时给的是**描述符**（{@code [Lnet/minecraft/class_310;}）。
         *
         * <p>不分开处理，数组就会以 {@code [L…;} 这个名字进引用面：它既不在任何覆盖前缀下（于是被记成
         * 「我们没看过」），又会被判定侧当作一个类名去查——真语料上它变成一条
         * {@code XV_CALL_CLASS_ABSENT}，符号栏里写着一个不是类名的东西。这是「我们的解析让模组看起来有罪」
         * 那一族，与 {@code @Mixin(targets)} 里内层类名被写成斜杠是同一个病。
         */
        private void refTypeOperand(String type) {
            if (type.startsWith("[")) {
                refType(Type.getType(type));
            } else {
                ref(KIND_CLASS, type, "", "");
            }
        }

        private void refType(Type type) {
            while (type.getSort() == Type.ARRAY) {
                type = type.getElementType();
            }
            if (type.getSort() == Type.OBJECT) {
                ref(KIND_CLASS, type.getInternalName(), "", "");
            }
        }

        @Override
        public void visit(int version, int access, String name, String signature, String superName, String[] interfaces) {
            owner = name;
            where = name + "#<class>";
            ownClasses.add(name);
            List<String> declaredInterfaces = interfaces == null ? List.of() : List.of(interfaces);
            classes.add(new ClassDecl(name, superName, declaredInterfaces, access));
            if (superName != null) {
                ref(KIND_CLASS, superName, "", "");
            }
            for (String iface : declaredInterfaces) {
                ref(KIND_CLASS, iface, "", "");
            }
            mixinTargets.clear();
        }

        @Override
        public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
            refType(Type.getType(descriptor));
            if (MIXIN.equals(descriptor)) {
                return new MixinAnnotation();
            }
            return new TypeValues();
        }

        @Override
        public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
            refFieldDescriptor(descriptor);
            return new FieldVisitor(Opcodes.ASM9) {
                @Override
                public AnnotationVisitor visitAnnotation(String desc, boolean visible) {
                    refType(Type.getType(desc));
                    if (SHADOW.equals(desc)) {
                        for (String target : mixinTargetsOrSelf()) {
                            targets.add(new Target(owner, target, KIND_FIELD, name, descriptor, "@Shadow"));
                        }
                    }
                    return new TypeValues();
                }
            };
        }

        @Override
        public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
            methodName = name;
            methodDescriptor = descriptor;
            methodAccess = access;
            where = owner + "#" + name + descriptor;
            methods.add(new MethodDecl(owner, name, descriptor, access));
            refDescriptor(descriptor);
            return new MethodVisitor(Opcodes.ASM9) {
                @Override
                public AnnotationVisitor visitAnnotation(String desc, boolean visible) {
                    refType(Type.getType(desc));
                    return memberAnnotation(desc);
                }

                @Override
                public void visitTypeInsn(int opcode, String type) {
                    refTypeOperand(type);
                }

                @Override
                public void visitFieldInsn(int opcode, String fieldOwner, String fieldName, String fieldDescriptor) {
                    ref(KIND_FIELD, fieldOwner, fieldName, fieldDescriptor);
                    refFieldDescriptor(fieldDescriptor);
                }

                @Override
                public void visitMethodInsn(int opcode, String callOwner, String callName, String callDescriptor,
                        boolean isInterface) {
                    ref(KIND_METHOD, callOwner, callName, callDescriptor);
                    refDescriptor(callDescriptor);
                }

                @Override
                public void visitInvokeDynamicInsn(String name, String descriptor, Handle bootstrap,
                        Object... arguments) {
                    refDescriptor(descriptor);
                    ref(KIND_METHOD, bootstrap.getOwner(), bootstrap.getName(), bootstrap.getDesc());
                    for (Object argument : arguments) {
                        if (argument instanceof Handle handle) {
                            ref(KIND_METHOD, handle.getOwner(), handle.getName(), handle.getDesc());
                        }
                    }
                }

                @Override
                public void visitLdcInsn(Object value) {
                    if (value instanceof Type type) {
                        refType(type);
                    }
                }

                @Override
                public void visitMultiANewArrayInsn(String descriptor, int dimensions) {
                    refFieldDescriptor(descriptor);
                }

                @Override
                public void visitTryCatchBlock(org.objectweb.asm.Label start, org.objectweb.asm.Label end,
                        org.objectweb.asm.Label handler, String type) {
                    if (type != null) {
                        ref(KIND_CLASS, type, "", "");
                    }
                }
            };
        }

        /** 当前类 {@code @Mixin} 声明的目标；自己就是目标时用自身（{@code @Shadow} 只可能出现在 mixin 类里）。 */
        private List<String> mixinTargetsOrSelf() {
            if (!mixinTargets.isEmpty()) {
                return List.copyOf(mixinTargets);
            }
            unresolved.add(new Unresolved(owner, "@Shadow",
                    "类上没有 @Mixin targets/value，无法确定要阴影哪个类（我方未实现 self-merge 形态）"));
            return List.of();
        }

        private AnnotationVisitor memberAnnotation(String desc) {
            if (OVERWRITE.equals(desc)) {
                for (String target : mixinTargetsOrSelf()) {
                    targets.add(new Target(owner, target, KIND_METHOD, methodName, methodDescriptor, "@Overwrite"));
                }
                return new TypeValues();
            }
            if (SHADOW.equals(desc)) {
                for (String target : mixinTargetsOrSelf()) {
                    targets.add(new Target(owner, target, KIND_METHOD, methodName, methodDescriptor, "@Shadow"));
                }
                return new TypeValues();
            }
            if (ACCESSOR.equals(desc) || INVOKER.equals(desc)) {
                return new AccessorAnnotation(desc);
            }
            if (METHOD_TARGETING.contains(desc)) {
                return new MethodTargets(desc);
            }
            return new TypeValues();
        }

        /** {@code @Mixin(value=…, targets=…)}。 */
        private final class MixinAnnotation extends AnnotationVisitor {
            MixinAnnotation() {
                super(Opcodes.ASM9);
            }

            @Override
            public void visit(String name, Object value) {
                if (value instanceof Type type) {
                    addTarget(type.getInternalName());
                }
            }

            @Override
            public AnnotationVisitor visitArray(String name) {
                return new AnnotationVisitor(Opcodes.ASM9) {
                    @Override
                    public void visit(String ignored, Object value) {
                        if (value instanceof Type type) {
                            addTarget(type.getInternalName());
                        } else if (value instanceof String text) {
                            addTargetsFromString(text);
                        }
                    }
                };
            }

            private void addTargetsFromString(String text) {
                for (String part : text.split(";")) {
                    if (!part.isBlank()) {
                        addTarget(part.trim().replace('.', '/'));
                    }
                }
            }

            /**
             * 记一个 Mixin 目标类。**不**往调用面（{@link Ref}）里塞：判定的三分法是
             * 「它调了谁」/「它改了谁」/「它瞄了谁」，同一个 {@code targets} 值进两次会把
             * 「注解目标不存在」重复计成一次调用缺失。它归 TARGETS 那一栏。
             */
            private void addTarget(String internalName) {
                if (internalName != null && !internalName.isBlank()) {
                    mixinTargets.add(internalName);
                }
            }
        }

        /** 任意注解里的 {@code Class} 值也要进引用面：注解指向的类不存在同样是一种「碰了不存在的东西」。 */
        private final class TypeValues extends AnnotationVisitor {
            TypeValues() {
                super(Opcodes.ASM9);
            }

            @Override
            public void visit(String name, Object value) {
                if (value instanceof Type type) {
                    refType(type);
                }
            }

            @Override
            public AnnotationVisitor visitArray(String name) {
                return this;
            }
        }

        /** {@code @Inject/@Redirect/@ModifyArg/@ModifyVariable(method=…)}：目标成员来自注解字符串。 */
        private final class MethodTargets extends AnnotationVisitor {
            private final String annotation;
            private final List<String> specs = new ArrayList<>();

            MethodTargets(String annotation) {
                super(Opcodes.ASM9);
                this.annotation = annotation;
            }

            @Override
            public void visit(String name, Object value) {
                if ("method".equals(name) && value instanceof String text) {
                    specs.add(text);
                }
            }

            @Override
            public AnnotationVisitor visitArray(String name) {
                return new AnnotationVisitor(Opcodes.ASM9) {
                    @Override
                    public void visit(String ignored, Object value) {
                        if ("method".equals(name) && value instanceof String text) {
                            specs.add(text);
                        }
                    }
                };
            }

            /**
             * 一条注解值可能带跨类前缀（{@code Lowner/path;name(desc)}），也可能并列多个目标（{@code a()V;b()V}）。
             *
             * <p><b>先取前缀，再按 {@code ;} 切开</b>，不能反过来：{@code L…;} 里的那个分号是「类名与成员名」的分界，
             * 不是目标之间的分界。反过来做会把 {@code Lnet/minecraft/class_310;method_1550()V} 拆成
             * 「只有类名的一段」（记成未证）与「{@code method_1550()V}」（打在 mixin 自己的目标类上）——
             * 后者一旦查不到就产出 {@code XV_TARGET_MEMBER_ABSENT}，等于**把一条合法的跨类注入判成模组写错**。
             * 这个错误归因方向最危险：模组是对的，玩家会拿着我们的报表去找模组作者。
             */
            @Override
            public void visitEnd() {
                for (String spec : specs) {
                    String rest = spec.trim();
                    String declaredOwner = null;
                    if (rest.startsWith("L")) {
                        int semicolon = rest.indexOf(';');
                        int paren = rest.indexOf('(');
                        if (semicolon > 0 && (paren < 0 || semicolon < paren)) {
                            declaredOwner = rest.substring(1, semicolon);
                            rest = rest.substring(semicolon + 1).trim();
                        }
                    }
                    for (String part : splitSelectors(rest)) {
                        resolve(declaredOwner, part);
                    }
                }
            }

            /**
             * 按「一条选择器 = {@code name(desc)}」切分，**不许按 {@code ;} 直接 split**。
             *
             * <p>描述符自己就带 {@code ;}：{@code method_1550(Lnet/minecraft/class_2561;)V} 里那个分号
             * 是对象类型的分界。按 {@code ;} 切会把一条选择器切成两半，前半截变成「只有方法名、没有描述符」，
             * 于是真语料上每一条带对象参数或对象返回值的注入都记成「未证」——iris 一行里 244 条理由全是这个形状。
             * 未证不是错，但它让一整类声明永远查不了，也就永远拿不到答案。
             */
            /** 跳过返回值类型：数组维度若干、{@code L…;} 或单字母基本类型。 */
            private int skipReturnType(String text, int start) {
                int position = start;
                while (position < text.length() && text.charAt(position) == '[') {
                    position++;
                }
                if (position < text.length() && text.charAt(position) == 'L') {
                    int semicolon = text.indexOf(';', position);
                    return semicolon < 0 ? text.length() : semicolon + 1;
                }
                return Math.min(position + 1, text.length());
            }

            private List<String> splitSelectors(String text) {
                List<String> selectors = new ArrayList<>();
                int index = 0;
                while (index < text.length()) {
                    int paren = text.indexOf('(', index);
                    if (paren < 0) {
                        String tail = text.substring(index).trim();
                        if (!tail.isEmpty()) {
                            selectors.add(tail);
                        }
                        return selectors;
                    }
                    int depth = 0;
                    int end = -1;
                    for (int position = paren; position < text.length(); position++) {
                        char character = text.charAt(position);
                        if (character == '(') {
                            depth++;
                        } else if (character == ')') {
                            depth--;
                            if (depth == 0) {
                                end = position;
                                break;
                            }
                        }
                    }
                    if (end < 0) {
                        selectors.add(text.substring(index).trim());
                        return selectors;
                    }
                    // 返回值类型也属于这条选择器：()V / ()Lnet/minecraft/class_310; / ()[B
                    int after = skipReturnType(text, end + 1);
                    selectors.add(text.substring(index, after).trim());
                    index = after;
                    while (index < text.length() && (text.charAt(index) == ';' || Character.isWhitespace(text.charAt(index)))) {
                        index++;
                    }
                }
                return selectors;
            }

            private void resolve(String declaredOwner, String spec) {
                if (spec.isEmpty()) {
                    return;
                }
                int paren = spec.indexOf('(');
                String name = paren < 0 ? spec : spec.substring(0, paren);
                String descriptor = paren < 0 ? null : spec.substring(paren);
                List<String> owners = declaredOwner == null ? mixinTargetsOrSelf() : List.of(declaredOwner);
                if (descriptor == null) {
                    unresolved.add(new Unresolved(owner, annotation,
                            "注入目标只有方法名「" + name + "」，没有描述符：按名字猜会得到假否定（我方未证）"));
                    return;
                }
                for (String target : owners) {
                    targets.add(new Target(owner, target, KIND_METHOD, name, descriptor, annotation));
                }
            }
        }

        /** {@code @Accessor/@Invoker}：目标名字可以来自注解值，也可以按命名约定推导。 */
        private final class AccessorAnnotation extends AnnotationVisitor {
            private final String annotation;
            private String declaredName;

            AccessorAnnotation(String annotation) {
                super(Opcodes.ASM9);
                this.annotation = annotation;
            }

            @Override
            public void visit(String name, Object value) {
                if ("value".equals(name) && value instanceof String text) {
                    declaredName = text;
                }
            }

            @Override
            public void visitEnd() {
                List<String> owners = mixinTargetsOrSelf();
                boolean accessor = ACCESSOR.equals(annotation);
                String name = declaredName == null || declaredName.isBlank()
                        ? derive(accessor, methodName)
                        : declaredName;
                if (name == null) {
                    unresolved.add(new Unresolved(owner, annotation,
                            "「" + methodName + methodDescriptor + "」不符合访问器命名约定且没有 value，目标名无法确定（我方未证）"));
                    return;
                }
                String descriptor = accessor ? accessorDescriptor() : null;
                if (descriptor == null) {
                    for (String target : owners) {
                        unresolved.add(new Unresolved(owner, annotation,
                                "目标成员「" + name + "」的描述符推导不了（" + (accessor ? "访问器签名不支持" : "@Invoker 接收者形态")
                                        + "），只核对目标类（我方未证）"));
                        targets.add(new Target(owner, target, KIND_CLASS, "", "", annotation));
                    }
                    return;
                }
                for (String target : owners) {
                    targets.add(new Target(owner, target, accessor ? KIND_FIELD : KIND_METHOD, name, descriptor, annotation));
                }
            }

            private String derive(boolean accessor, String name) {
                String[] prefixes = accessor
                        ? new String[] {"get_", "get", "set_", "set", "is_", "is"}
                        : new String[] {"call_", "call", "invoke_"};
                for (String prefix : prefixes) {
                    if (name.startsWith(prefix) && name.length() > prefix.length()) {
                        return name.substring(prefix.length());
                    }
                }
                return null;
            }

            /** 访问器：getter 的字段类型 = 返回类型；setter 的字段类型 = 唯一形参类型。 */
            private String accessorDescriptor() {
                Type[] arguments = Type.getArgumentTypes(methodDescriptor);
                Type result = Type.getReturnType(methodDescriptor);
                boolean isStatic = (methodAccess & Opcodes.ACC_STATIC) != 0;
                if (isStatic) {
                    return null;
                }
                if (arguments.length == 0 && result.getSort() != Type.VOID) {
                    return result.getDescriptor();
                }
                if (arguments.length == 1 && result.getSort() == Type.VOID) {
                    return arguments[0].getDescriptor();
                }
                return null;
            }
        }
    }
}
