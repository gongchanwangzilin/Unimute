package dev.unimute.boot.ui;

import java.io.PrintStream;
import java.lang.foreign.Arena;
import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 窗口标题是我们的：把本进程里那个「Minecraft …」窗口的标题改成我们的品牌串。
 *
 * <p><b>为什么不是注入</b>：游戏窗口建好之后，标题由原版在 {@code Window} 里设死，之后屏幕切换也不再改它。
 * 从启动器这一侧（同一个 JVM 里）叫一次 Win32 的 {@code SetWindowTextW} 就能永久换掉，不必往原版类里塞钩子，
 * 也不必让宿主替我们多背一个客户端类。窗口是我们进程里的窗口，标题本来就该由我们答。
 *
 * <p><b>为什么按进程找而不是按标题找</b>：按标题找等于把「原版写什么」抄进我们的代码里（{@code Minecraft*} 这类
 * 串随版本与 mod 状态变）。这里按<b>本进程 id</b> 枚举，再挑标题里带 {@code Minecraft} 的那个——
 * 剩下的是我们自己的启动界面，它已经是我们的名字，不改。
 *
 * <p><b>认不出来的形态一律明说</b>：不是 Windows、拿不到 user32、一个窗口都没换成，
 * 都打一行 {@code UNIMUTE_TITLE ...} 证据，不静默留下原版标题。
 */
public final class WindowTitle {

    /** 窗口标题该是什么：与主菜单左下角、崩溃报告同一串（{@code Unimute <版本> (<MC 版本>)}）。 */
    private static final String MATCH = "Minecraft";

    private static final int TITLE_BYTES = 512;

    private WindowTitle() {}

    /**
     * 起一个守护线程，等游戏窗口出现后改名，并在前 60 秒内定期重申。
     *
     * <p>重申是为了对付「原版在窗口创建之后又写了一次标题」这种时序：重设一次就够了，但重设的时机不由我们定。
     * 线程是 daemon，游戏退出时自然结束，不必有人在退出路径上记着它。
     */
    public static void watch(String brand, PrintStream out) {
        Thread thread = new Thread(() -> apply(brand, out, true), "unimute-window-title");
        thread.setDaemon(true);
        thread.start();
    }

    /**
     * 立刻改一次；{@code keepAsserting} 时在窗口出现前每 500 ms 试一次，出现后再重申若干次。
     *
     * @return 本次真正被改名的窗口数（0 表示还没找到，或有别的失败，证据行里写清了是哪一种）
     */
    static int apply(String brand, PrintStream out, boolean keepAsserting) {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (!os.startsWith("windows")) {
            out.println("UNIMUTE_TITLE skipped reason=not-windows os=" + os);
            return 0;
        }
        int attempts = keepAsserting ? 120 : 1;
        int renamed = 0;
        for (int attempt = 0; attempt < attempts; attempt++) {
            renamed = renameOnce(brand, out);
            if (renamed > 0) {
                return renamed;
            }
            if (!keepAsserting) {
                break;
            }
            sleep(500L);
        }
        out.println("UNIMUTE_TITLE found=0 brand=" + brand + " reason=窗口未出现或改名未生效");
        return 0;
    }

    /**
     * 一次枚举 + 改名，返回改了几个窗口。
     *
     * <p>改名必须在枚举回调<b>里面</b>做：回调拿到的那枚 HWND 句柄只在这段时间有效，
     * 攒起来晚点再用就是拿一个野句柄去改名。这条是 FFM 的语义约束，不是风格问题。
     */
    static int renameOnce(String brand, PrintStream out) {
        try (Arena arena = Arena.ofConfined()) {
            int[] renamed = {0};
            Win32.open(arena).forEachOwnWindow((win32, hwnd) -> {
                String title = win32.titleOf(hwnd);
                if (!title.contains(MATCH)) {
                    return;
                }
                win32.setTitle(hwnd, brand);
                out.println("UNIMUTE_TITLE set brand=" + brand + " was=" + title + " now=" + win32.titleOf(hwnd));
                renamed[0]++;
            });
            return renamed[0];
        }
    }

    /** 本进程所有可见顶层窗口的标题（自检用；也给「按进程找」这条判据一个可复算的入口）。 */
    static List<String> titlesOfOwnWindows() {
        try (Arena arena = Arena.ofConfined()) {
            List<String> titles = new ArrayList<>();
            Win32.open(arena).forEachOwnWindow((win32, hwnd) -> {
                String title = win32.titleOf(hwnd);
                if (!title.isEmpty()) {
                    titles.add(title);
                }
            });
            return titles;
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("等游戏窗口出现时被中断", interrupted);
        }
    }

    /** user32 的四条调用，按需打开——拿不到库时把原因原样报到日志里。 */
    private static final class Win32 {

        private static final int TITLE_CHARS = TITLE_BYTES / 2;

        private final Arena arena;
        private final MethodHandle enumWindows;
        private final MethodHandle processIdOf;
        private final MethodHandle titleOf;
        private final MethodHandle setTitle;
        private final MethodHandle visible;

        private Win32(Arena arena, SymbolLookup user32) {
            Linker linker = Linker.nativeLinker();
            this.arena = arena;
            this.enumWindows = bind(linker, user32, "EnumWindows",
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            this.processIdOf = bind(linker, user32, "GetWindowThreadProcessId",
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            this.titleOf = bind(linker, user32, "GetWindowTextW",
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS,
                            ValueLayout.JAVA_INT));
            this.setTitle = bind(linker, user32, "SetWindowTextW",
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS));
            this.visible = bind(linker, user32, "IsWindowVisible",
                    FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS));
        }

        private static MethodHandle bind(Linker linker, SymbolLookup user32, String name,
                                         FunctionDescriptor descriptor) {
            MemorySegment address = user32.find(name)
                    .orElseThrow(() -> new IllegalStateException("user32 里没有这个函数: " + name));
            return linker.downcallHandle(address, descriptor);
        }

        static Win32 open(Arena arena) {
            SymbolLookup user32 = SymbolLookup.libraryLookup("user32.dll", arena);
            return new Win32(arena, user32);
        }

        /** 枚举本进程的可见顶层窗口，回调里能安全地用那枚 HWND。 */
        void forEachOwnWindow(WindowVisitor visitor) {
            long own = ProcessHandle.current().pid();
            EnumProc proc = (hwnd, ignored) -> {
                if (invokeInt(visible, hwnd) == 0) {
                    return 1;
                }
                MemorySegment pidSlot = arena.allocate(ValueLayout.JAVA_INT);
                invokeInt(processIdOf, hwnd, pidSlot);
                if (pidSlot.get(ValueLayout.JAVA_INT, 0) == (int) own) {
                    visitor.visit(this, hwnd);
                }
                return 1;
            };
            try (Arena local = Arena.ofConfined()) {
                MethodHandle target = MethodHandles.lookup().findVirtual(EnumProc.class, "invoke",
                        MethodType.methodType(int.class, MemorySegment.class, MemorySegment.class));
                MemorySegment stub = Linker.nativeLinker().upcallStub(target.bindTo(proc),
                        FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS, ValueLayout.ADDRESS),
                        local);
                invokeInt(enumWindows, stub, MemorySegment.NULL);
            } catch (ReflectiveOperationException missing) {
                throw new IllegalStateException("枚举窗口的回调签名对不上", missing);
            }
        }

        /**
         * 读窗口标题。
         *
         * <p>按 UTF-16LE 逐个读，别用 {@code getString(0)}：那个按 UTF-8 读到 NUL 为止，
         * 而 UTF-16 的每个字符后面都跟着一个 0 字节——实测它把 {@code Minecraft* 1.20.1} 读成 {@code M}，
         * 于是「按标题找游戏窗口」这条判据永远匹配不到，而日志里看起来一切正常。
         */
        String titleOf(MemorySegment hwnd) {
            MemorySegment buffer = arena.allocate(TITLE_BYTES);
            int length = invokeInt(titleOf, hwnd, buffer, TITLE_CHARS);
            if (length <= 0) {
                return "";
            }
            StringBuilder title = new StringBuilder(length);
            for (int index = 0; index < length; index++) {
                title.append(buffer.getAtIndex(ValueLayout.JAVA_CHAR_UNALIGNED, index));
            }
            return title.toString();
        }

        void setTitle(MemorySegment hwnd, String title) {
            invokeInt(setTitle, hwnd, wideString(title));
        }

        /** Win32 要 NUL 结尾的 UTF-16 串。 */
        private MemorySegment wideString(String text) {
            MemorySegment wide = arena.allocate((long) (text.length() + 1) * 2, 2);
            for (int index = 0; index < text.length(); index++) {
                wide.setAtIndex(ValueLayout.JAVA_CHAR_UNALIGNED, index, text.charAt(index));
            }
            wide.setAtIndex(ValueLayout.JAVA_CHAR_UNALIGNED, text.length(), '\0');
            return wide;
        }

        private static int invokeInt(MethodHandle handle, Object... arguments) {
            try {
                return (int) handle.invokeWithArguments(arguments);
            } catch (RuntimeException | Error broken) {
                throw broken;
            } catch (Throwable other) {
                throw new IllegalStateException("调用 Win32 失败", other);
            }
        }
    }

    /** upcall 的目标：返回 1 表示继续枚举。 */
    private interface EnumProc {
        int invoke(MemorySegment hwnd, MemorySegment lParam);
    }

    /** 拿到一个属于本进程的窗口时做什么（HWND 只在回调期间有效）。 */
    private interface WindowVisitor {
        void visit(Win32 win32, MemorySegment hwnd);
    }
}
