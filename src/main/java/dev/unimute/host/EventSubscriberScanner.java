package dev.unimute.host;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

/**
 * Forge 事件订阅面的扫描：找出被 {@code @Mod.EventBusSubscriber} 标注的类，以及这些类里被
 * {@code @SubscribeEvent} 标注的回调方法。
 *
 * <p><b>为什么需要它</b>：这两样是「模组声明了监听器」的唯一静态证据，而我们**没有**把 Forge 的事件总线接进
 * 启动路径。所以每找到一个这样的事实，就有一条真实的能力缺口要报：玩家看到的是「这个模组装了但它的功能没出现」。
 *
 * <p><b>为什么类级与方法级要分开</b>：类级订阅者（{@code @Mod.EventBusSubscriber}）说明「这里有监听器」，
 * 方法级 {@code @SubscribeEvent} 说明「订阅的是哪个回调」。只有类级能认的时候我们报
 * {@code EVENT_TYPE}（我们连订阅什么都说不准）；认出方法就报 {@code CALLBACK_METHOD}（能点名到方法）。
 * 两条不许同时报同一个类——那会把同一件事数两遍。
 *
 * <p><b>没扫过要说没扫过</b>：顶层一个类字节都没有时返回 {@link Scan#notScanned()}，不返回「扫过、0 个」，
 * 否则「fabric-api 这类全在嵌套 jar 里的制品」会被读成「没有事件订阅」。
 */
final class EventSubscriberScanner {

    /** {@code net.minecraftforge.fml.common.Mod.EventBusSubscriber}（Forge 1.20.1 的真实位置）。 */
    static final String ANNOTATION = "Lnet/minecraftforge/fml/common/Mod$EventBusSubscriber;";

    /** {@code net.minecraftforge.eventbus.api.SubscribeEvent}。 */
    static final String SUBSCRIBE_EVENT = "Lnet/minecraftforge/eventbus/api/SubscribeEvent;";

    /**
     * 一条方法级订阅证据。
     *
     * @param className 订阅者类（内部名）
     * @param method    被标注的方法名
     * @param descriptor 方法描述符
     */
    record Callback(String className, String method, String descriptor) {

        Callback {
            if (className == null || className.isBlank() || method == null || method.isBlank()
                    || descriptor == null || descriptor.isBlank()) {
                throw new IllegalArgumentException(
                        "订阅回调的三个字段都不能为空: " + className + "#" + method + descriptor);
            }
        }
    }

    /**
     * 一次扫描的结论。
     *
     * @param subscriberClasses 被 {@code @Mod.EventBusSubscriber} 标注的类（内部名，升序）
     * @param callbacks         这些类里被 {@code @SubscribeEvent} 标注的方法（按类名+方法名升序）
     * @param scannedClasses    读过的类数；0 表示没有类字节可读
     */
    record Scan(List<String> subscriberClasses, List<Callback> callbacks, int scannedClasses) {

        Scan {
            subscriberClasses = List.copyOf(subscriberClasses);
            callbacks = List.copyOf(callbacks);
        }

        boolean scanned() {
            return scannedClasses > 0;
        }

        static Scan notScanned() {
            return new Scan(List.of(), List.of(), 0);
        }
    }

    private EventSubscriberScanner() {
    }

    /** 扫一整个制品的类集合；结果与输入顺序无关（类名与回调都升序）。 */
    static Scan scan(Map<String, byte[]> classBytes) {
        if (classBytes.isEmpty()) {
            return Scan.notScanned();
        }
        List<String> subscribers = new ArrayList<>();
        List<Callback> callbacks = new ArrayList<>();
        List<String> names = new ArrayList<>(classBytes.keySet());
        names.sort(Comparator.naturalOrder());
        for (String binaryName : names) {
            Read result = read(classBytes.get(binaryName), binaryName);
            if (result.subscriber()) {
                subscribers.add(binaryName);
            }
            callbacks.addAll(result.callbacks());
        }
        callbacks.sort(Comparator.comparing(Callback::className).thenComparing(Callback::method));
        return new Scan(subscribers, callbacks, classBytes.size());
    }

    private static Read read(byte[] classBytes, String binaryName) {
        boolean[] subscriber = {false};
        List<Callback> callbacks = new ArrayList<>();
        new ClassReader(classBytes).accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public AnnotationVisitor visitAnnotation(String descriptor, boolean visible) {
                if (ANNOTATION.equals(descriptor)) {
                    subscriber[0] = true;
                }
                return super.visitAnnotation(descriptor, visible);
            }

            @Override
            public MethodVisitor visitMethod(
                    int access, String name, String descriptor, String signature, String[] exceptions) {
                String internalName = binaryName.replace('.', '/');
                return new MethodVisitor(Opcodes.ASM9) {
                    @Override
                    public AnnotationVisitor visitAnnotation(String annotation, boolean visible) {
                        if (SUBSCRIBE_EVENT.equals(annotation)) {
                            callbacks.add(new Callback(internalName, name, descriptor));
                        }
                        return null;
                    }
                };
            }
        }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return new Read(subscriber[0], callbacks);
    }

    private record Read(boolean subscriber, List<Callback> callbacks) {
    }
}
