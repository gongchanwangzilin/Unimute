package dev.unimute.semantic;

import dev.unimute.ir.semantic.RegistrationIntent;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

/**
 * 按形状档案从一个类的字节码里认出注册意图。
 *
 * <p>它做的不是"字符串匹配"，是**槽位绑定**：沿方法内的数据流跟住每个实参是怎么来的——是字面量、
 * 是静态常量字段、还是 {@code NEW ResourceLocation(...)} 构造出来的。跨调用点的那一档
 * （Forge 的 namespace 在创建点、path 在注册点）靠**载体字段**把两边接起来：
 * {@code DeferredRegister.create(ForgeRegistries.BLOCKS, "modid")} 的结果被 {@code putstatic BLOCKS} 收下，
 * 之后 {@code BLOCKS.register("name", ...)} 的接收者就是那条载体，两个槽位合成同一条意图的 id。
 *
 * <p>三条判定纪律：
 * <ul>
 *   <li><b>不猜</b>：栈上推不出值的实参一律 {@link Value.Unknown}，绑定失败记
 *       {@link GapKind#UNBOUND_SLOT}，绝不拿默认值凑一条意图；</li>
 *   <li><b>不确定就清栈</b>：遇到没有逐条建模的字节码（数组、算术、跳转），整条栈清空——
 *       清空只会让后面的绑定失败并记缺口，猜一个值会造出一条假意图；</li>
 *   <li><b>顺序无关</b>：结论按 {@code (类名, 指令序号)} 固定排序，同一份字节换个访问顺序产出同一份结果。</li>
 * </ul>
 *
 * <p>位置记法 {@code 内部名#insn<N>}：N 是该类方法里第几条被访问到的指令（确定性计数，不是代码偏移）。
 * 复核的人按 N 逐条数过去就能落到那一处；写成偏移反而会因为我们跳过了 label/frame 而对不上。
 */
public final class RegistrationRecognizer {

    private final ShapeProfile profile;

    public RegistrationRecognizer(ShapeProfile profile) {
        this.profile = Objects.requireNonNull(profile, "profile");
    }

    /** 认一个类里的全部注册点，按 {@code (类名, 指令序号)} 升序。 */
    public List<Recognition> recognize(byte[] classBytes) {
        Collector collector = new Collector(profile);
        new ClassReader(classBytes).accept(collector, ClassReader.SKIP_FRAMES);
        return collector.recognitions();
    }

    // ---------------------------------------------------------------- 值模型

    /** 栈上的一个值：它从哪来，以及我们知不知道自己读得懂。 */
    sealed interface Value {
        /** {@code LDC "字面量"}。 */
        record Text(String value) implements Value {}

        /** {@code GETSTATIC owner.name}；同类 {@code static final String} 会被解析成常量。 */
        record StaticField(String owner, String name, String descriptor, String constant) implements Value {}

        /** {@code NEW T; ...; <init>(args)}：构造出来的实例，参数是我们跟到的那些值。 */
        final class Constructed implements Value {
            private final String type;
            private List<Value> constructorArgs = List.of();

            Constructed(String type) {
                this.type = type;
            }

            String type() {
                return type;
            }

            List<Value> constructorArgs() {
                return constructorArgs;
            }

            void initialized(List<Value> args) {
                this.constructorArgs = List.copyOf(args);
            }
        }

        /** 载体创建调用的结果，等着随后的 {@code putstatic} 把它挂到字段上。 */
        record CarrierResult(Carrier carrier) implements Value {}

        /** {@code invokedynamic}：lambda 或方法引用；只留 SAM 描述符，够判它产出什么类型。 */
        record Lambda(String samDescriptor) implements Value {}

        /** 我们推不出来（局部变量、方法调用结果、或一段没有逐条建模的字节码）。 */
        record Unknown(String why) implements Value {}
    }

    /** 载体：创建点上拿到的实参，挂在 {@code putstatic} 的字段上。 */
    record Carrier(ShapeProfile.RegistrationShape shape, List<Value> arguments, String site) {}

    // ---------------------------------------------------------------- 扫描

    private static final class Collector extends ClassVisitor {

        private final ShapeProfile profile;
        private final Map<String, String> stringConstants = new LinkedHashMap<>();
        private final Map<String, Carrier> carriers = new LinkedHashMap<>();
        private final List<EntryCall> entries = new ArrayList<>();
        private String className = "";

        Collector(ShapeProfile profile) {
            super(Opcodes.ASM9);
            this.profile = profile;
        }

        @Override
        public void visit(int version, int access, String name, String signature, String superName, String[] interfaces) {
            this.className = name;
        }

        @Override
        public org.objectweb.asm.FieldVisitor visitField(
                int access, String name, String descriptor, String signature, Object value) {
            if (value instanceof String text) {
                stringConstants.put(name, text);
            }
            return null;
        }

        @Override
        public MethodVisitor visitMethod(
                int access, String name, String descriptor, String signature, String[] exceptions) {
            return new Frame();
        }

        /** 一次 entry 调用：命中哪条形状、实参是什么、接收者是谁。 */
        private record EntryCall(ShapeProfile.RegistrationShape shape, List<Value> arguments, Value receiver, String site) {}

        List<Recognition> recognitions() {
            List<Recognition> results = new ArrayList<>();
            for (EntryCall entry : entries) {
                results.add(bind(entry));
            }
            results.sort(Comparator
                    .comparing(RegistrationRecognizer::siteOf)
                    .thenComparing(RegistrationRecognizer::describe));
            return List.copyOf(results);
        }

        private Recognition bind(EntryCall entry) {
            ShapeProfile.RegistrationShape shape = entry.shape();
            String site = entry.site();
            Map<RegistrationIntent.Slot, RegistrationIntent.Binding> bound = new LinkedHashMap<>();
            for (Map.Entry<RegistrationIntent.Slot, Integer> slot : shape.entry().orderedSlots().entrySet()) {
                argument(entry.arguments(), slot.getValue())
                        .flatMap(value -> bindValue(slot.getKey(), value, site))
                        .ifPresent(binding -> bound.put(slot.getKey(), binding));
            }
            List<Value> carrierArguments = List.of();
            if (hasCarrier(shape)) {
                Optional<Carrier> found = carrierFor(shape, entry.receiver());
                if (found.isEmpty()) {
                    return new Recognition.Unrecognized(
                            GapKind.UNBOUND_SLOT,
                            "注册点 " + shape.entry().owner() + "#" + shape.entry().name()
                                    + " 的接收者不是本档案认得的载体字段（" + describeValue(entry.receiver())
                                    + "），namespace 无处可取，注册表 " + shape.registryKey(),
                            site);
                }
                Carrier carrier = found.get();
                carrierArguments = carrier.arguments();
                for (Map.Entry<RegistrationIntent.Slot, Integer> slot : shape.carrier().orderedSlots().entrySet()) {
                    argument(carrierArguments, slot.getValue())
                            .flatMap(value -> bindValue(slot.getKey(), value, site))
                            .ifPresent(binding -> bound.put(slot.getKey(), binding));
                }
            }
            // 形状声明了几个槽，就必须绑上几个：漏一个（哪怕不是 idFrom 里的）也是我们读不出，
            // 不许"少绑一格照样算认出来"——那会把「注册表是哪个」这种关键事实丢在静默里。
            for (RegistrationIntent.Slot slot : declaredSlots(shape)) {
                if (!bound.containsKey(slot)) {
                    List<Value> source = carrierSlots(shape).contains(slot) ? carrierArguments : entry.arguments();
                    return new Recognition.Unrecognized(
                            GapKind.UNBOUND_SLOT,
                            "槽位 " + slot + " 绑不到静态常量；这一格看见的是 "
                                    + argument(source, indexOf(shape, slot))
                                            .map(RegistrationRecognizer::describeValue)
                                            .orElse("没有实参")
                                    + "，注册表 " + shape.registryKey(),
                            site);
                }
            }
            Optional<String> valueClass = valueClass(bound);
            if (valueClass.isEmpty()) {
                return new Recognition.Unrecognized(
                        GapKind.UNBOUND_SLOT,
                        "注册值类解析不出（既没有内联构造，也没有可读的工厂载体），注册表 " + shape.registryKey(),
                        site);
            }
            RegistrationIntent.Binding id = bound.get(RegistrationIntent.Slot.ID);
            String identifier = Optional.ofNullable(id)
                    .map(RegistrationIntent.Binding::value)
                    .orElseGet(() -> bound.get(RegistrationIntent.Slot.NAMESPACE).value()
                            + ":" + bound.get(RegistrationIntent.Slot.PATH).value());
            return new Recognition.Recognized(new RegistrationIntent(
                    shape.registryKey(),
                    identifier,
                    valueClass.get(),
                    shape.phase().name(),
                    new ArrayList<>(bound.values()),
                    site));
        }

        /** 这条形状是不是「载体 + 注册点」两段式。 */
        private boolean hasCarrier(ShapeProfile.RegistrationShape shape) {
            return Optional.ofNullable(shape.carrier()).isPresent();
        }

        private Optional<Carrier> carrierFor(ShapeProfile.RegistrationShape shape, Value receiver) {
            if (!(receiver instanceof Value.StaticField field)) {
                return Optional.empty();
            }
            return Optional.ofNullable(carriers.get(field.owner() + "." + field.name()))
                    .filter(carrier -> carrier.shape().carrier().owner().equals(shape.carrier().owner())
                            && carrier.shape().carrier().name().equals(shape.carrier().name()));
        }

        private Collection<RegistrationIntent.Slot> carrierSlots(ShapeProfile.RegistrationShape shape) {
            return Optional.ofNullable(shape.carrier())
                    .map(call -> (Collection<RegistrationIntent.Slot>) call.slots().keySet())
                    .orElseGet(java.util.Set::of);
        }

        /** 形状声明过的全部槽位（载体 + 入口），按槽位声明顺序去重。 */
        private List<RegistrationIntent.Slot> declaredSlots(ShapeProfile.RegistrationShape shape) {
            java.util.LinkedHashSet<RegistrationIntent.Slot> slots = new java.util.LinkedHashSet<>();
            for (RegistrationIntent.Slot slot : RegistrationIntent.Slot.values()) {
                boolean onEntry = shape.entry().slots().containsKey(slot);
                boolean onCarrier = shape.carrier() != null && shape.carrier().slots().containsKey(slot);
                if (onEntry || onCarrier) {
                    slots.add(slot);
                }
            }
            return List.copyOf(slots);
        }

        private int indexOf(ShapeProfile.RegistrationShape shape, RegistrationIntent.Slot slot) {
            Integer onEntry = shape.entry().slots().get(slot);
            if (onEntry != null) {
                return onEntry;
            }
            Integer onCarrier = shape.carrier() == null ? null : shape.carrier().slots().get(slot);
            return onCarrier == null ? -1 : onCarrier;
        }

        private Optional<String> valueClass(Map<RegistrationIntent.Slot, RegistrationIntent.Binding> bound) {
            Optional<String> fromValue = classNameOf(bound.get(RegistrationIntent.Slot.VALUE));
            Optional<String> fromFactory = classNameOf(bound.get(RegistrationIntent.Slot.FACTORY));
            if (fromValue.isPresent() && fromFactory.isPresent() && !fromValue.equals(fromFactory)) {
                return Optional.empty();
            }
            return fromValue.isPresent() ? fromValue : fromFactory;
        }

        private Optional<RegistrationIntent.Binding> bindValue(
                RegistrationIntent.Slot slot, Value value, String site) {
            return switch (slot) {
                case REGISTRY -> registryConstant(value, site);
                case ID -> identifierValue(value, site);
                case NAMESPACE, PATH -> textValue(value, slot, site);
                case VALUE, FACTORY -> internalNameOf(value)
                        .flatMap(profile::valueClassName)
                        .map(mapped -> new RegistrationIntent.Binding(
                                slot, mapped, provenanceOf(value), site));
            };
        }

        private Optional<RegistrationIntent.Binding> registryConstant(Value value, String site) {
            if (!(value instanceof Value.StaticField field)) {
                return Optional.empty();
            }
            return profile.registryKeyOf(field.owner(), field.name())
                    .map(key -> new RegistrationIntent.Binding(
                            RegistrationIntent.Slot.REGISTRY, key, RegistrationIntent.Provenance.CONSTANT_FIELD, site));
        }

        private Optional<RegistrationIntent.Binding> identifierValue(Value value, String site) {
            if (value instanceof Value.Text text) {
                return Optional.of(new RegistrationIntent.Binding(
                        RegistrationIntent.Slot.ID, text.value(), RegistrationIntent.Provenance.LITERAL, site));
            }
            if (value instanceof Value.StaticField field) {
                return Optional.ofNullable(field.constant())
                        .map(constant -> new RegistrationIntent.Binding(
                                RegistrationIntent.Slot.ID, constant,
                                RegistrationIntent.Provenance.CONSTANT_FIELD, site));
            }
            if (value instanceof Value.Constructed constructed) {
                return identifierOfConstants(constructed.constructorArgs(), site);
            }
            return Optional.empty();
        }

        /**
         * 构造实参全是常量时，id 的合成规则：一个常量是现成 id，两个常量是 {@code namespace:path}。
         *
         * <p>写成「先求全部常量、有一个不是常量就整条放弃」，**不用守卫分支**：
         * 这里既不存在"部分成功"，也不需要一条独立出口——{@code allMatch} 就是这条判据本身。
         */
        private Optional<RegistrationIntent.Binding> identifierOfConstants(List<Value> arguments, String site) {
            List<Optional<String>> constants = arguments.stream()
                    .map(argument -> Optional.ofNullable(constantOf(argument)))
                    .toList();
            return constants.stream().allMatch(Optional::isPresent)
                    ? idBinding(constants.stream().map(Optional::get).toList(), site)
                    : Optional.empty();
        }

        /** 现成 id 与 {@code namespace:path} 合成两档；其余常量组合不成 id，返回空由调用方记缺口。 */
        private static Optional<RegistrationIntent.Binding> idBinding(List<String> parts, String site) {
            return switch (parts.size()) {
                case 1 -> Optional.of(new RegistrationIntent.Binding(
                        RegistrationIntent.Slot.ID, parts.get(0), RegistrationIntent.Provenance.LITERAL, site));
                case 2 -> Optional.of(new RegistrationIntent.Binding(
                        RegistrationIntent.Slot.ID, parts.get(0) + ":" + parts.get(1),
                        RegistrationIntent.Provenance.SYNTHESIZED, site));
                default -> Optional.empty();
            };
        }

        private Optional<RegistrationIntent.Binding> textValue(
                Value value, RegistrationIntent.Slot slot, String site) {
            if (value instanceof Value.Text text) {
                return Optional.of(new RegistrationIntent.Binding(
                        slot, text.value(), RegistrationIntent.Provenance.LITERAL, site));
            }
            if (value instanceof Value.StaticField field && field.constant() != null) {
                return Optional.of(new RegistrationIntent.Binding(
                        slot, field.constant(), RegistrationIntent.Provenance.CONSTANT_FIELD, site));
            }
            return Optional.empty();
        }

        /** 常量值：字面量或 {@code static final String} 字段，其余为 null。 */
        private static String constantOf(Value value) {
            if (value instanceof Value.Text text) {
                return text.value();
            }
            if (value instanceof Value.StaticField field) {
                return field.constant();
            }
            return null;
        }

        private static RegistrationIntent.Provenance provenanceOf(Value value) {
            return value instanceof Value.StaticField field && field.constant() != null
                    ? RegistrationIntent.Provenance.CONSTANT_FIELD
                    : RegistrationIntent.Provenance.LITERAL;
        }

        // ------------------------------------------------------------ 栈机

        /**
         * 一条方法内的符号栈：只跟"实参从哪来"，不做类型校验，也不解释控制流。
         * 遇到没有逐条建模的字节码就清空——清空只会让绑定失败并记缺口，猜值会造出假意图。
         */
        private final class Frame extends MethodVisitor {

            private final Deque<Value> stack = new ArrayDeque<>();
            private int instructions;

            Frame() {
                super(Opcodes.ASM9);
            }

            /** 当前指令序号；每条指令 visit 一次，编号稳定。 */
            private String site() {
                return className + "#insn" + (instructions++);
            }

            @Override
            public void visitLdcInsn(Object value) {
                String site = site();
                stack.push(value instanceof String text ? new Value.Text(text) : new Value.Unknown("非字符串常量 " + site));
            }

            @Override
            public void visitIntInsn(int opcode, int operand) {
                site();
                stack.push(new Value.Unknown("int 常量"));
            }

            @Override
            public void visitVarInsn(int opcode, int varIndex) {
                site();
                switch (opcode) {
                    case Opcodes.ALOAD, Opcodes.ILOAD, Opcodes.LLOAD, Opcodes.FLOAD, Opcodes.DLOAD ->
                            stack.push(new Value.Unknown("局部变量 " + varIndex));
                    default -> popSafely(1);
                }
            }

            @Override
            public void visitTypeInsn(int opcode, String type) {
                site();
                if (opcode == Opcodes.NEW) {
                    stack.push(new Value.Constructed(type));
                } else if (opcode == Opcodes.ANEWARRAY || opcode == Opcodes.CHECKCAST || opcode == Opcodes.INSTANCEOF) {
                    stack.clear();
                } else {
                    popSafely(1);
                }
            }

            @Override
            public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
                site();
                if (opcode == Opcodes.GETSTATIC) {
                    String constant = owner.equals(className) ? stringConstants.get(name) : null;
                    stack.push(new Value.StaticField(owner, name, descriptor, constant));
                } else if (opcode == Opcodes.PUTSTATIC) {
                    Value value = popSafely(1);
                    if (value instanceof Value.CarrierResult result) {
                        carriers.put(owner + "." + name, result.carrier());
                    }
                } else if (opcode == Opcodes.GETFIELD) {
                    popSafely(1);
                    stack.push(new Value.Unknown("实例字段 " + owner + "." + name));
                } else {
                    popSafely(1);
                }
            }

            @Override
            public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
                String site = site();
                List<Value> arguments = popArguments(Type.getArgumentTypes(descriptor).length);
                Value receiver = opcode == Opcodes.INVOKESTATIC ? null : popSafely(1);
                if (opcode == Opcodes.INVOKESPECIAL && name.equals("<init>")) {
                    if (receiver instanceof Value.Constructed constructed) {
                        constructed.initialized(arguments);
                    }
                    return;
                }
                List<ShapeProfile.RegistrationShape> carrierShapes = new ArrayList<>();
                List<ShapeProfile.RegistrationShape> entryShapes = new ArrayList<>();
                for (ShapeProfile.RegistrationShape shape : profile.shapes()) {
                    if (shape.carrier() != null && opcode == Opcodes.INVOKESTATIC
                            && shape.carrier().owner().equals(owner) && shape.carrier().name().equals(name)
                            && shape.carrier().matches(descriptor)) {
                        carrierShapes.add(shape);
                    }
                    if (shape.entry().owner().equals(owner) && shape.entry().name().equals(name)
                            && shape.entry().matches(descriptor)) {
                        entryShapes.add(shape);
                    }
                }
                if (!carrierShapes.isEmpty()) {
                    stack.push(new Value.CarrierResult(new Carrier(carrierShapes.get(0), arguments, site)));
                    return;
                }
                for (ShapeProfile.RegistrationShape shape : entryShapes) {
                    entries.add(new EntryCall(shape, arguments, receiver, site));
                }
                stack.push(new Value.Unknown("调用 " + owner + "#" + name));
            }

            @Override
            public void visitInvokeDynamicInsn(String name, String descriptor, Handle bootstrap, Object... args) {
                site();
                // lambda 的调用点描述符是 **SAM 的签名**，不是"抓取了多少个值"。
                // LambdaMetafactory 的 bootstrap 参数固定前三个（SAM 类型、实现句柄、实例化类型），
                // 之后的每一个才是被捕获的值；按参数个数弹栈会把已入栈的实参当捕获值吃掉。
                int captured = bootstrap.getOwner().equals("java/lang/invoke/LambdaMetafactory")
                        ? Math.max(0, args.length - 3)
                        : Type.getArgumentTypes(descriptor).length;
                popArguments(captured);
                stack.push(new Value.Lambda(descriptor));
            }

            @Override
            public void visitJumpInsn(int opcode, Label label) {
                site();
                stack.clear();
            }

            @Override
            public void visitInsn(int opcode) {
                site();
                switch (opcode) {
                    case Opcodes.DUP -> stack.push(stack.isEmpty() ? new Value.Unknown("空栈 DUP") : stack.peek());
                    case Opcodes.POP -> popSafely(1);
                    case Opcodes.POP2 -> popSafely(2);
                    case Opcodes.ACONST_NULL, Opcodes.ICONST_M1, Opcodes.ICONST_0, Opcodes.ICONST_1,
                            Opcodes.ICONST_2, Opcodes.ICONST_3, Opcodes.ICONST_4, Opcodes.ICONST_5 ->
                            stack.push(new Value.Unknown("常量"));
                    default -> stack.clear();
                }
            }

            private List<Value> popArguments(int count) {
                List<Value> arguments = new ArrayList<>();
                for (int i = 0; i < count; i++) {
                    arguments.add(0, popSafely(1));
                }
                return arguments;
            }

            private Value popSafely(int count) {
                Value last = new Value.Unknown("栈下溢");
                for (int i = 0; i < count; i++) {
                    last = stack.isEmpty() ? new Value.Unknown("栈下溢") : stack.pop();
                }
                return last;
            }
        }
    }

    // ---------------------------------------------------------------- 渲染

    private static String siteOf(Recognition recognition) {
        return recognition instanceof Recognition.Unrecognized unrecognized
                ? unrecognized.site()
                : ((Recognition.Recognized) recognition).intent().sourceRef();
    }

    private static String describe(Recognition recognition) {
        return recognition instanceof Recognition.Recognized recognized
                ? recognized.intent().identifier()
                : ((Recognition.Unrecognized) recognition).detail();
    }

    private static String describeValue(Value value) {
        if (value == null) {
            return "没有实参";
        }
        if (value instanceof Value.Text text) {
            return "字面量 \"" + text.value() + "\"";
        }
        if (value instanceof Value.StaticField field) {
            return "静态字段 " + field.owner() + "." + field.name();
        }
        if (value instanceof Value.Constructed constructed) {
            return "内联构造 " + constructed.type();
        }
        if (value instanceof Value.Lambda) {
            return "lambda/方法引用";
        }
        if (value instanceof Value.CarrierResult) {
            return "注册载体创建结果";
        }
        return "推不出值（" + ((Value.Unknown) value).why() + "）";
    }

    private static Optional<Value> argument(List<Value> arguments, int index) {
        return index < 0 || index >= arguments.size() ? Optional.empty() : Optional.of(arguments.get(index));
    }

    /** 一个绑定"是什么类的"：值类名已经过投影表，落成我们的规范名。 */
    private static Optional<String> classNameOf(RegistrationIntent.Binding binding) {
        return Optional.ofNullable(binding).map(RegistrationIntent.Binding::value);
    }

    private static Optional<String> internalNameOf(Value value) {
        if (value instanceof Value.Constructed constructed) {
            return Optional.of(constructed.type());
        }
        if (value instanceof Value.StaticField field) {
            return internalNameOf(Type.getType(field.descriptor()));
        }
        if (value instanceof Value.Lambda lambda) {
            return internalNameOf(Type.getReturnType(lambda.samDescriptor()));
        }
        return Optional.empty();
    }

    private static Optional<String> internalNameOf(Type type) {
        if (type.getSort() == Type.OBJECT) {
            return Optional.of(type.getInternalName());
        }
        if (type.getSort() == Type.ARRAY) {
            return internalNameOf(type.getElementType());
        }
        return Optional.empty();
    }
}
