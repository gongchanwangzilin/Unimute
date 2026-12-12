package dev.unimute.host;

import dev.unimute.ir.UmIr;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Access Widener 的应用点：把 {@link UmIr.AccessWidener} 声明真正落到**宿主类的字节**上。
 *
 * <h2>为什么必须在这里应用，而不是在查询层</h2>
 *
 * <p>access widener 放宽的是目标类自身的 access 位，最终裁决者是 JVM 的链接检查。只在
 * {@code HostMemberAccess} 回答「WIDENED」而字节仍是 {@code private}，模组的 {@code getfield} /
 * {@code invokestatic} 照样在链接期抛 {@code IllegalAccessError}——那是「我们的报表说放行、运行期死在模组身上」。
 * 所以第一步放在定义期：与 Forge 的 access transformer 同一条类变换链（{@link HostClassLoader} 定义原版类之前、
 * {@link CompileView} 生成编译视图之前）。
 *
 * <h2>transitive 是「全局放宽」而不是「只给依赖方」</h2>
 *
 * <p>我们只有一个宿主类空间（类定义一次、所有模组共享），所以「同一成员对 A 放宽、对 B 不放宽」在字节层面
 * 无法表达。于是 {@code transitive-*} 与普通声明在应用层同效，区别只留在账上（{@link #summary()} 单独计数）。
 * 方向是**更宽松而不是更严**：不会误杀正常模组，可能让某些模组走到上游不会走的路径——这一条同时写在
 * {@code docs/known-gaps.md}。
 *
 * <h2>三态计数，不静默</h2>
 *
 * <p>{@code declared}（装进来的声明条数）/ {@code applied}（真的改了字节的条数）/ {@code missed}
 * （声明了但那份字节里没有对应目标：类没被定义过，或成员名不在这一类里）。{@code missed>0} 是可见事实——
 * 命名空间不符、目标拼错、版本差异都会落到这里，不许把它当 0。
 */
final class AccessWidenerEngine {

    private static final String COMPONENT = "access-widener";

    /** 一条要落到字节上的放宽：修饰符 + 成员名（类级条目为空串）+ 是否 transitive。 */
    private record Statement(UmIr.AccessModifier modifier, String member, boolean transitive) {}

    /** 当前生效的计划：内部名 → 该类上的放宽条目（键有序，保证输出确定）。 */
    private static volatile Map<String, List<Statement>> plan = Map.of();

    private static final java.util.concurrent.atomic.AtomicInteger applied = new java.util.concurrent.atomic.AtomicInteger();
    private static final java.util.concurrent.atomic.AtomicInteger transitiveApplied =
            new java.util.concurrent.atomic.AtomicInteger();
    private static final java.util.concurrent.atomic.AtomicInteger declared = new java.util.concurrent.atomic.AtomicInteger();
    private static volatile int transitiveDeclared;

    private AccessWidenerEngine() {}

    /**
     * 装一次装载的全部 AW 声明（替换上一次的计划，所以每次 load 都是权威结果）。
     *
     * <p>同一目标出现多条时按（成员，修饰符）合并：多条一致即幂等，不同修饰符各自生效
     * （例如 someone 既写 {@code accessible} 又写 {@code mutable}，两条都要落）。
     */
    static void install(List<UmIr.AccessWidener> wideners) {
        Objects.requireNonNull(wideners, "wideners");
        Map<String, List<Statement>> built = new TreeMap<>();
        int total = 0;
        int transitive = 0;
        for (UmIr.AccessWidener widener : wideners) {
            for (UmIr.AccessWidenerDeclaration declaration : widener.declarations()) {
                String target = declaration.target().trim();
                int hash = target.indexOf('#');
                String owner = normalize(hash < 0 ? target : target.substring(0, hash));
                String member = hash < 0 ? "" : target.substring(hash + 1).trim();
                List<Statement> statements = built.computeIfAbsent(owner, unused -> new ArrayList<>());
                Statement statement = new Statement(declaration.modifier(), member, declaration.transitive());
                if (!statements.contains(statement)) {
                    statements.add(statement);
                }
                total++;
                if (declaration.transitive()) {
                    transitive++;
                }
            }
        }
        for (List<Statement> statements : built.values()) {
            statements.sort(java.util.Comparator
                    .comparing(Statement::member)
                    .thenComparing(statement -> statement.modifier().name())
                    .thenComparing(Statement::transitive));
        }
        plan = Map.copyOf(built);
        declared.set(total);
        transitiveDeclared = transitive;
        applied.set(0);
        transitiveApplied.set(0);
    }

    /** 清空计划与计数（用例之间必须回到干净状态，否则上一件的放宽会漏到下一件）。 */
    static void reset() {
        plan = Map.of();
        declared.set(0);
        transitiveDeclared = 0;
        applied.set(0);
        transitiveApplied.set(0);
    }

    /**
     * 把声明落到一份宿主类字节上。
     *
     * <p>该类没有任何声明时**原样返回同一个数组**（不复制、不解析）：绝大多数类走这条，代价是两次 map 查找。
     */
    static byte[] apply(String internalName, byte[] bytes) {
        Objects.requireNonNull(internalName, "internalName");
        Objects.requireNonNull(bytes, "bytes");
        List<Statement> statements = plan.get(internalName);
        if (statements == null || statements.isEmpty()) {
            return bytes;
        }
        Widener widener = new Widener(internalName, statements);
        new ClassReader(bytes).accept(widener, 0);
        if (!widener.changed) {
            return bytes;
        }
        byte[] widened = widener.bytes();
        applied.addAndGet(widener.changedStatements);
        if (widener.changedTransitive) {
            transitiveApplied.incrementAndGet();
        }
        return widened;
    }

    /**
     * 一行自证：装了几条、真的改了几条、漏了几条、其中几条是 transitive。
     *
     * <p>transitive 被全局应用时额外打一行人话——「上游只对依赖方生效」这件事必须让人看得见，
     * 否则我们的行为比上游宽松而日志里没有痕迹。
     */
    static String summary() {
        int total = declared.get();
        int changed = applied.get();
        int transitive = transitiveDeclared;
        String line = COMPONENT + " declared=" + total + " applied=" + changed + " missed=" + Math.max(0, total - changed)
                + " transitive-declared=" + transitive + " transitive-applied=" + transitiveApplied.get()
                + " scope=global（上游 transitive-* 只对依赖方生效；我们共享一个类空间，故全局放宽）";
        if (transitive == 0) {
            return line;
        }
        return line + System.lineSeparator() + COMPONENT + ": " + transitive
                + " 条 transitive 已全局放宽（上游只对依赖方生效）";
    }

    private static String normalize(String className) {
        return className.replace('.', '/').trim();
    }

    /** 一个类上的字节裁剪：只改 access 位，不增删成员、不碰其它字节。 */
    private static final class Widener extends ClassVisitor {

        private final String internalName;
        private final List<Statement> statements;
        private final ClassWriter writer;
        private boolean changed;
        private int changedStatements;
        private boolean changedTransitive;

        private Widener(String internalName, List<Statement> statements) {
            super(Opcodes.ASM9, new ClassWriter(0));
            this.internalName = internalName;
            this.statements = statements;
            this.writer = (ClassWriter) cv;
        }

        @Override
        public void visit(
                int version, int access, String name, String signature, String superName, String[] interfaces) {
            int widened = access;
            for (Statement statement : statements) {
                if (statement.member().isEmpty()) {
                    widened = widenClass(widened, statement);
                }
            }
            if (widened != access) {
                record(true);
            }
            super.visit(version, widened, name, signature, superName, interfaces);
        }

        @Override
        public FieldVisitor visitField(
                int access, String name, String descriptor, String signature, Object value) {
            int widened = access;
            for (Statement statement : statements) {
                if (matchesMember(statement.member(), name, descriptor)) {
                    widened = widenMember(widened, statement);
                }
            }
            if (widened != access) {
                record(false);
            }
            return super.visitField(widened, name, descriptor, signature, value);
        }

        @Override
        public MethodVisitor visitMethod(
                int access, String name, String descriptor, String signature, String[] exceptions) {
            int widened = access;
            for (Statement statement : statements) {
                // AW 的成员目标带描述符（{@code 类#名字(L...)V}），IR 里那段是「名字 + 描述符」原样拼接；
                // 这里按「成员段以名字开头」匹配：名字后面要么空（字段/无参），要么紧跟 '('，要么是字段描述符。
                if (matchesMember(statement.member(), name, descriptor)) {
                    widened = widenMember(widened, statement);
                }
            }
            if (widened != access) {
                record(false);
            }
            return super.visitMethod(widened, name, descriptor, signature, exceptions);
        }

        private void record(boolean classLevel) {
            changed = true;
            for (Statement statement : statements) {
                if (statement.transitive()) {
                    changedTransitive = true;
                    break;
                }
            }
            changedStatements++;
        }

        private byte[] bytes() {
            return writer.toByteArray();
        }
    }

    /**
     * 成员段与字节里的成员是否同一条。
     *
     * <p>IR 的成员段是 {@code 名字 + 描述符} 原样拼接（字段 {@code bar:Ljava/lang/String;}、
     * 方法 {@code baz(I)V}），也可能只有名字（类级条目之外的老写法）。三种形态都要认。
     */
    private static boolean matchesMember(String member, String name, String descriptor) {
        if (member.isEmpty()) {
            return false;
        }
        if (member.equals(name)) {
            return true;
        }
        if (!member.startsWith(name)) {
            return false;
        }
        String tail = member.substring(name.length());
        return tail.equals(descriptor) || tail.startsWith("(") || tail.startsWith(":") || tail.startsWith("L") || tail.startsWith("[");
    }

    /** 类级放宽：{@code accessible} → public；{@code extendable} → public 且非 final。 */
    private static int widenClass(int access, Statement statement) {
        int widened = widenVisibility(access);
        if (statement.modifier() == UmIr.AccessModifier.EXTENDABLE) {
            widened &= ~Opcodes.ACC_FINAL;
        }
        return widened;
    }

    /** 成员级放宽：{@code extendable}/{@code mutable} 在 public 之外还要去掉 final。 */
    private static int widenMember(int access, Statement statement) {
        int widened = widenVisibility(access);
        if (statement.modifier() != UmIr.AccessModifier.ACCESSIBLE) {
            widened &= ~Opcodes.ACC_FINAL;
        }
        return widened;
    }

    private static int widenVisibility(int access) {
        return (access | Opcodes.ACC_PUBLIC) & ~(Opcodes.ACC_PRIVATE | Opcodes.ACC_PROTECTED);
    }

}
