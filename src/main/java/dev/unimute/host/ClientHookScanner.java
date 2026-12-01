package dev.unimute.host;

import dev.unimute.adapt.client.ClientHook;
import dev.unimute.adapt.client.ClientRegistration;
import dev.unimute.adapt.client.ClientRule;
import dev.unimute.adapt.client.UnmappedClientDeclaration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Handle;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InvokeDynamicInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * 客户端钩子注册的**类文件级**扫描器：从模组的字节码里认出 {@code ClientTickEvents.<PHASE>.register(...)}
 * 与 {@code ResourceManagerHelper...registerReloadListener(...)}（{@link ClientHook} 白名单里的两类）。
 *
 * <p>为什么必须有它：{@code adapt/client/**} 里的 {@link ClientRegistration} 与
 * {@link UnmappedClientDeclaration} 此前只有测试在构造，产品路径上一个产出点都没有——报表里
 * 「客户端声明 0 条」于是有一半是**没人往里写**，不是真的没有。这个扫描器把这一半补上：
 * 认出来的交 {@link ClientRegistration}（由 {@code ClientBinder} 真的挂到宿主钩子上），
 * 认不出的按规则给 {@link ClientRule#HOOK} / {@link ClientRule#LISTENER} 的未映射条目。
 *
 * <p>判据边界（写清，免得下一个人以为是遗漏）：
 * <ul>
 *   <li>只认白名单里的两个面；其它 {@code net/fabricmc/fabric/api/client/**} 的 {@code register*} 调用落
 *       {@link ClientRule#HOOK}——那是适配面不全（我方债），不是模组写错。</li>
 *   <li>监听器只认**有静态目标**的形态（方法引用：{@code this::onTick}）。lambda 体与匿名类在字节码里
 *       没有可调用的名字，落 {@link ClientRule#LISTENER}，并在理由里说清「我们没法静态命名它」。</li>
 *   <li>类字节读不出来（ASM 抛）时落 {@link ClientRule#SOURCE_UNPARSABLE}：这是「我们看不见」，
 *       不是「模组没有声明」，两者不能混。</li>
 * </ul>
 */
final class ClientHookScanner {

    /** 扫描结果：认出来的注册、认不出的声明、读过多少类。 */
    record Scan(List<ClientRegistration> mapped, List<UnmappedClientDeclaration> unmapped, int scannedClasses) {

        Scan {
            mapped = List.copyOf(mapped);
            unmapped = List.copyOf(unmapped);
        }

        boolean scanned() {
            return scannedClasses > 0;
        }
    }

    private static final String TICK_EVENTS =
            "net/fabricmc/fabric/api/client/event/lifecycle/v1/ClientTickEvents";

    private static final String RESOURCE_HELPER = "net/fabricmc/fabric/api/resource/ResourceManagerHelper";

    private static final String FABRIC_CLIENT_PREFIX = "net/fabricmc/fabric/api/client/";

    private ClientHookScanner() {
    }

    static Scan scan(Map<String, byte[]> classes) {
        List<ClientRegistration> mapped = new ArrayList<>();
        List<UnmappedClientDeclaration> unmapped = new ArrayList<>();
        List<String> names = new ArrayList<>(classes.keySet());
        names.sort(Comparator.naturalOrder());
        int scanned = 0;
        for (String binaryName : names) {
            // 三种结局各有一格：读到了、读不出（带码）、字节缺席（同样带码）。**没有「静默跳过」那一格**——
            // 「模组没声明」与「我们看不见」在报表上必须是两个数，跳过就是把后者抹成前者。
            // 读不出那两档的声明由 parse 落进 unmapped，所以这里只消费「读到了」这一档。
            if (parse(binaryName, classes.get(binaryName), unmapped) instanceof Parsed.Opened opened) {
                scanned++;
                scanClass(opened.node(), mapped, unmapped);
            }
        }
        return new Scan(mapped, unmapped, scanned);
    }

    /** 一个类的解析结局：读到了，或读不出（带原因）。没有 null 这一态，调用方不必猜。 */
    private sealed interface Parsed {

        record Opened(ClassNode node) implements Parsed {}

        record Unreadable(String reason) implements Parsed {}
    }

    private static Parsed parse(String binaryName, byte[] bytes, List<UnmappedClientDeclaration> unmapped) {
        if (bytes == null) {
            return new Parsed.Unreadable(refuseUnreadable(
                    binaryName, "制品类表里有这个名字，但字节为空", unmapped));
        }
        try {
            ClassNode node = new ClassNode();
            new ClassReader(bytes).accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            return new Parsed.Opened(node);
        } catch (RuntimeException broken) {
            return new Parsed.Unreadable(refuseUnreadable(
                    binaryName,
                    "类字节读不出来（" + broken.getClass().getSimpleName() + "），这个类的客户端声明我们看不见",
                    unmapped));
        }
    }

    /**
     * 读不出字节的唯一出口：落一条 {@link ClientRule#SOURCE_UNPARSABLE} 的声明，并回一句原因。
     *
     * <p>为什么它叫 {@code refuse*}：闸门按名字认「提出路」的方法（{@code refuse*} 是登记过的形态），
     * 而 {@code catch} 里既没有 throw 也没有别的拒绝汇时会被记成静默吞掉。读不出字节的结局是
     * 「我们看不见这个类」，它<b>必须</b>有记录——所以这里就是那条记录的产出口，不是一个用来过闸门的空壳：
     * 返回的对象被加进 unmapped，报表按码聚合时能看到它。
     */
    private static String refuseUnreadable(
            String binaryName, String reason, List<UnmappedClientDeclaration> unmapped) {
        unmapped.add(new UnmappedClientDeclaration(
                ClientRule.SOURCE_UNPARSABLE,
                ClientRule.SOURCE_UNPARSABLE.field(),
                binaryName,
                reason,
                binaryName));
        return reason;
    }

    private static void scanClass(
            ClassNode node, List<ClientRegistration> mapped, List<UnmappedClientDeclaration> unmapped) {
        for (MethodNode method : node.methods) {
            scanMethod(node.name, method, mapped, unmapped);
        }
    }

    private static void scanMethod(
            String classInternalName,
            MethodNode method,
            List<ClientRegistration> mapped,
            List<UnmappedClientDeclaration> unmapped) {
        InsnList insns = method.instructions;
        String tickPoint = null;
        boolean resourceAnchor = false;
        for (AbstractInsnNode insn = insns.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof FieldInsnNode field && field.getOpcode() == Opcodes.GETSTATIC
                    && TICK_EVENTS.equals(field.owner)) {
                tickPoint = field.name;
                continue;
            }
            if (insn instanceof MethodInsnNode call && RESOURCE_HELPER.equals(call.owner)) {
                resourceAnchor = true;
                continue;
            }
            if (!(insn instanceof MethodInsnNode call)) {
                continue;
            }
            String ref = classInternalName.replace('/', '.') + "#" + method.name;
            if (tickPoint != null && "register".equals(call.name)) {
                String point = tickPoint;
                tickPoint = null;
                emit(ClientHook.TICK, point, ref, call, insn, mapped, unmapped);
                continue;
            }
            if (resourceAnchor && "registerReloadListener".equals(call.name)) {
                resourceAnchor = false;
                emit(ClientHook.RESOURCE_RELOAD, "CLIENT_RESOURCES", ref, call, insn, mapped, unmapped);
                continue;
            }
            if (call.owner.startsWith(FABRIC_CLIENT_PREFIX) && call.name.startsWith("register")) {
                unmapped.add(new UnmappedClientDeclaration(
                        ClientRule.HOOK,
                        ClientRule.HOOK.field(),
                        call.owner.replace('/', '.') + "#" + call.name + call.desc,
                        "这个客户端注册面不在白名单里（只认 " + ClientHook.TICK.declarationShape() + " 与 "
                                + ClientHook.RESOURCE_RELOAD.declarationShape() + "）——适配面不全，是我方债",
                        ref));
            }
        }
    }

    private static void emit(
            ClientHook hook,
            String point,
            String sourceRef,
            MethodInsnNode call,
            AbstractInsnNode callInsn,
            List<ClientRegistration> mapped,
            List<UnmappedClientDeclaration> unmapped) {
        Listener listener = listenerOf(callInsn.getPrevious());
        if (listener.name() == null) {
            unmapped.add(new UnmappedClientDeclaration(
                    ClientRule.LISTENER,
                    ClientRule.LISTENER.field(),
                    listener.shape(),
                    "监听器在字节码里没有可静态命名的目标（lambda 体 / 匿名类 / 运行期取值），"
                            + "我们无法把它登记成可调用的监听器——适配面不全，是我方债",
                    sourceRef));
            return;
        }
        if (!hook.supportsPoint(point)) {
            unmapped.add(new UnmappedClientDeclaration(
                    ClientRule.POINT,
                    ClientRule.POINT.field(),
                    point,
                    "这个锚点不在 " + hook.key() + " 的白名单里（允许 " + hook.points() + "）",
                    sourceRef));
            return;
        }
        mapped.add(new ClientRegistration(hook, point, listener.name(), sourceRef));
    }

    /** 监听器实参的可静态命名形态：{@code this::x} / {@code Some::x} 的方法引用。 */
    private static Listener listenerOf(AbstractInsnNode argument) {
        if (argument instanceof InvokeDynamicInsnNode indy && indy.bsmArgs.length >= 2
                && indy.bsmArgs[1] instanceof Handle handle) {
            return new Listener(handle.getOwner().replace('/', '.') + "#" + handle.getName(),
                    handle.getOwner().replace('/', '.') + "::" + handle.getName());
        }
        if (argument instanceof TypeInsnNode created && created.getOpcode() == Opcodes.NEW) {
            return new Listener(null, "new " + created.desc.replace('/', '.') + "(...)");
        }
        if (argument instanceof VarInsnNode local) {
            return new Listener(null, "局部变量#" + local.var);
        }
        return new Listener(null, argument == null ? "（没有实参）" : argument.getClass().getSimpleName());
    }

    private record Listener(String name, String shape) {
    }
}
