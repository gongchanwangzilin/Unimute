package net.minecraftforge.fml;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * 上游 fmlcore 1.20.1-47.4.28 的 {@code CrashReportCallables}（{@code javap -p} 原文）：
 * {@code registerCrashCallable(ISystemReportExtender)}、
 * {@code registerCrashCallable(String, Supplier<String>)}、
 * {@code registerCrashCallable(String, Supplier<String>, BooleanSupplier)}、
 * {@code allCrashCallables()}。
 *
 * <p><b>已实现</b>：三条登记与 {@link #allCrashCallables()} 都真的进表，顺序就是登记顺序。
 * <b>未实现</b>：还没有人读这张表——崩溃报告的组装在我们这边没接。给的是真表而不是空表，
 * 将来接上的人读到的就是模组登记过的内容。
 */
public final class CrashReportCallables {

    private static final List<ISystemReportExtender> CALLABLES = new ArrayList<>();

    private CrashReportCallables() {
    }

    public static void registerCrashCallable(ISystemReportExtender extender) {
        CALLABLES.add(extender);
    }

    public static void registerCrashCallable(String label, Supplier<String> supplier) {
        registerCrashCallable(new Labeled(label, supplier, () -> true));
    }

    public static void registerCrashCallable(String label, Supplier<String> supplier, BooleanSupplier active) {
        registerCrashCallable(new Labeled(label, supplier, active));
    }

    public static List<ISystemReportExtender> allCrashCallables() {
        return List.copyOf(CALLABLES);
    }

    private record Labeled(String label, Supplier<String> supplier, BooleanSupplier active)
            implements ISystemReportExtender {

        @Override
        public String getLabel() {
            return label;
        }

        @Override
        public String get() {
            return supplier.get();
        }

        @Override
        public boolean isActive() {
            return active.getAsBoolean();
        }
    }
}
