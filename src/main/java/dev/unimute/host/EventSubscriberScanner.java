package dev.unimute.host;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Forge 事件订阅类的扫描：找出被 {@code @Mod.EventBusSubscriber} 标注的类。
 *
 * <p><b>为什么需要它</b>：这类类是「模组声明了监听器」的唯一静态证据，而我们**没有**把 Forge 的事件总线接进
 * 启动路径（{@code RegisterEvent}、{@code @SubscribeEvent} 的派发都还没有落点）。所以每找到一个这样的类，
 * 就有一条真实的能力缺口要报：玩家看到的是「这个模组装了但它的功能没出现」。这条事实此前在整条链上
 * 没有任何产出点——{@code UnmappedEventSubscription} 与 {@code UnmappedClientDeclaration} 两个类型
 * 只在测试里被构造过。扫描把「我们看见了、但我们接不上」变成可查的条目。
 *
 * <p><b>判据只有一条</b>：类级注解的描述符等于 {@link #ANNOTATION}。注解里的 {@code modid}/{@code value}
 * 等到运行期再读没有意义——我们连派发点都没有，取值不会改变结论。
 *
 * <p><b>没扫过要说没扫过</b>：顶层一个类字节都没有时返回 {@link Scan#notScanned()}，不返回「扫过、0 个」，
 * 否则「fabric-api 这类全在嵌套 jar 里的制品」会被读成「没有事件订阅」。
 */
final class EventSubscriberScanner {

    /** {@code net.minecraftforge.fml.common.Mod.EventBusSubscriber}（Fore 1.20.1 的真实位置）。 */
    static final String ANNOTATION = "Lnet/minecraftforge/fml/common/Mod$EventBusSubscriber;";

    /**
     * 一次扫描的结论。
     *
     * @param subscriberClasses 被标注的类（内部名，升序）
     * @param scannedClasses    读过的类数；0 表示没有类字节可读
     */
    record Scan(List<String> subscriberClasses, int scannedClasses) {

        Scan {
            subscriberClasses = List.copyOf(subscriberClasses);
        }

        boolean scanned() {
            return scannedClasses > 0;
        }

        static Scan notScanned() {
            return new Scan(List.of(), 0);
        }
    }

    private EventSubscriberScanner() {}

    /** 扫一整个制品的类集合；结果与输入顺序无关（类名升序）。 */
    static Scan scan(Map<String, byte[]> classBytes) {
        if (classBytes.isEmpty()) {
            return Scan.notScanned();
        }
        List<String> found = new ArrayList<>();
        for (Map.Entry<String, byte[]> entry : classBytes.entrySet()) {
            if (carriesSubscriberAnnotation(entry.getValue())) {
                found.add(entry.getKey());
            }
        }
        found.sort(Comparator.naturalOrder());
        return new Scan(found, classBytes.size());
    }

    private static boolean carriesSubscriberAnnotation(byte[] classBytes) {
        boolean[] hit = {false};
        new ClassReader(classBytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                if (ANNOTATION.equals(descriptor)) {
                    hit[0] = true;
                }
                return super.visitAnnotation(descriptor, visible);
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return hit[0];
    }
}
