package dev.unimute.boot;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.List;

/**
 * 启动见证：用<b>真实的 JVM 参数模板</b>起一个 JVM，只验证「JVM 起来了、classpath/模块路径解析了、
 * 版本 json 的 mainClass 真的可加载且带 {@code main}」，然后立刻退出，不进入游戏主循环。
 *
 * <p>它被当作 {@code mainClass} 塞进 {@link CommandPlanner} 拼出的同一份命令行（{@code -p}、{@code --add-opens}、
 * {@code -Djava.library.path}、{@code -cp} 全部来自 json），所以它验证的是那条命令本身，不是另一条打折的命令。
 *
 * <p>与 {@link UnimuteEntry} 一样，入口类在 classpath 上，被验证的 mainClass 在模块层里，两者只能经
 * {@link BootLayerClasses} 相遇。
 */
public final class MainClassProbe {

    /** 被验证的主类名，由 {@link BootMain} 追加在 game 参数之后。 */
    public static final String TARGET_FLAG = "--unimute-probe-main";

    private MainClassProbe() {}

    /**
     * 进程入口。
     *
     * @throws Exception 目标类不可加载、没有可调用的 {@code main}
     */
    public static void main(String[] args) throws Exception {
        String target = target(java.util.Arrays.asList(args));
        System.out.println("PROBE java.version=" + System.getProperty("java.version")
                + " java.home=" + System.getProperty("java.home"));
        System.out.println("PROBE classpathEntries="
                + System.getProperty("java.class.path").split(java.io.File.pathSeparator, -1).length
                + " libraryPath=" + System.getProperty("java.library.path"));
        Class<?> type = BootLayerClasses.load(target);
        Method main = entryPoint(type);
        System.out.println("PROBE_OK mainClass=" + target
                + " module=" + type.getModule().getName()
                + " loader=" + type.getClassLoader().getName()
                + " entry=" + main);
    }

    private static Method entryPoint(Class<?> type) {
        Method main;
        try {
            main = type.getDeclaredMethod("main", String[].class);
        } catch (NoSuchMethodException e) {
            throw BootRefusal.refuse(BootCode.ENTRYPOINT_UNREACHABLE,
                    type.getName() + " 没有 main(String[]) 方法");
        }
        if (!Modifier.isStatic(main.getModifiers()) || main.getReturnType() != void.class) {
            throw BootRefusal.refuse(BootCode.ENTRYPOINT_UNREACHABLE,
                    type.getName() + ".main 必须是 static void，实际是 " + main);
        }
        return main;
    }

    private static String target(List<String> arguments) {
        int index = arguments.indexOf(TARGET_FLAG);
        if (index < 0 || index + 1 >= arguments.size()) {
            throw BootRefusal.refuse(BootCode.ENTRYPOINT_UNREACHABLE,
                    "缺少 " + TARGET_FLAG + " <mainClass>（收到的参数个数 " + arguments.size() + "）");
        }
        return arguments.get(index + 1);
    }
}
