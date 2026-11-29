package dev.unimute.host;

import dev.unimute.inject.InjectionEngine;
import dev.unimute.ir.UmIr;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 注入接线：转换产物（UMIR 里的 Mixin 声明）→ 注入层生产入口 {@link InjectionEngine} → 逐条台账。
 *
 * <p>宿主侧只调用，不改写任何字节码逻辑——变换的正确性属于注入层。本类负责把它接进加载流程：
 * 每个模组声明的 Mixin 类字节从这里喂进去，宿主类字节递进去，三种状态
 * （{@code APPLIED} / {@code LOCATED} / {@code REFUSED}）分开计数、逐条进加载报告。
 *
 * <p>三种状态绝不合并展示：{@code LOCATED} 是「定位到了但还没改写」，算成 {@code APPLIED} 会让报告撒谎；
 * {@code REFUSED} 更不是「跳过」。
 *
 * <p>能力边界：Mixin 类字节按 UMIR 的 {@code classEntry} 从制品里读；读不到时记一条
 * {@code MIXIN_CLASS_BYTES_ABSENT} 缺口，不猜。
 */
public final class InjectionWiring {

    /** 变换后的宿主字节 + 台账 + 三态计数 + 缺口。 */
    public record Applied(
            Map<String, byte[]> transformedClasses,
            List<String> ledgerLines,
            int applied,
            int located,
            int refused,
            List<HostRunner.Gap> gaps) {

        public Applied {
            Map<String, byte[]> copy = new LinkedHashMap<>();
            for (Map.Entry<String, byte[]> entry : transformedClasses.entrySet()) {
                copy.put(entry.getKey(), entry.getValue().clone());
            }
            transformedClasses = Map.copyOf(copy);
            ledgerLines = List.copyOf(ledgerLines);
            gaps = List.copyOf(gaps);
        }

        @Override
        public Map<String, byte[]> transformedClasses() {
            Map<String, byte[]> copy = new LinkedHashMap<>();
            for (Map.Entry<String, byte[]> entry : transformedClasses.entrySet()) {
                copy.put(entry.getKey(), entry.getValue().clone());
            }
            return Map.copyOf(copy);
        }

        /** 三态分开的一行计数，直接进加载报告。 */
        public String summary() {
            return "injection applied=" + applied + " located=" + located + " refused=" + refused
                    + " classes=" + transformedClasses.size();
        }
    }

    /** 宿主自有的注入源（{@code source=BUILTIN}）：每次启动都跑，不依赖任何模组声明。 */
    private static final String BUILTIN_HOOK_CLASS = "dev.unimute.host.builtin.TitleScreenHook";

    private InjectionWiring() {}

    /**
     * 跑一遍注入。
     *
     * @param mods           已放行的 UMIR（Mixin 声明从这里来）
     * @param jarsByFileName 制品文件名 → 路径（读 Mixin 类字节）
     * @param hostClasses    宿主类字节：内部名 → 字节（{@link HostClassLoader#readClasses} 的结果）
     */
    public static Applied apply(List<UmIr.Mod> mods, Map<String, Path> jarsByFileName, Map<String, byte[]> hostClasses)
            throws IOException {
        Objects.requireNonNull(mods, "mods");
        Objects.requireNonNull(jarsByFileName, "jarsByFileName");
        Objects.requireNonNull(hostClasses, "hostClasses");
        List<InjectionEngine.MixinSource> mixins = new ArrayList<>();
        // 宿主自有的注入源排在最前：它是我们的门面（标题界面的 Mods 按钮），不依赖任何模组声明。
        mixins.add(new InjectionEngine.MixinSource(BUILTIN_HOOK_CLASS, builtinHookBytes()));
        List<HostRunner.Gap> gaps = new ArrayList<>();
        for (UmIr.Mod mod : mods) {
            Path jar = jarsByFileName.get(mod.artifact().fileName());
            if (jar == null) {
                throw new IllegalStateException("UMIR 声明的制品没有对应的 jar 路径: " + mod.artifact().fileName());
            }
            for (UmIr.MixinConfig config : mod.mixins()) {
                for (UmIr.MixinClass mixin : config.mixins()) {
                    byte[] bytes = read(jar, mixin.classEntry());
                    if (bytes == null) {
                        gaps.add(new HostRunner.Gap(
                                "MIXIN_CLASS_BYTES_ABSENT",
                                mod.mod().id(),
                                mixin.className() + " @ " + mixin.classEntry()));
                        continue;
                    }
                    mixins.add(new InjectionEngine.MixinSource(mixin.className(), bytes));
                }
            }
        }
        if (mixins.isEmpty()) {
            return new Applied(Map.of(), List.of(), 0, 0, 0, gaps);
        }
        InjectionEngine.Outcome outcome = InjectionEngine.apply(mixins, hostClasses);
        List<String> lines = new ArrayList<>();
        for (InjectionEngine.LedgerEntry entry : outcome.ledger()) {
            String described = entry.describe();
            // 归属由引擎按目标类算（owner=HOST|MOD），来源只有我们知道：宿主的自建注入标 BUILTIN。
            lines.add("injection " + described
                    + (described.contains(BUILTIN_HOOK_CLASS) ? " source=BUILTIN" : ""));
        }
        return new Applied(
                new TreeMap<>(outcome.transformedClasses()),
                lines,
                outcome.of(InjectionEngine.Status.APPLIED).size(),
                outcome.of(InjectionEngine.Status.LOCATED).size(),
                outcome.of(InjectionEngine.Status.REFUSED).size(),
                gaps);
    }

    /** 读宿主自有注入源的字节：它必须在我们自己的类路径上，缺了是构建问题而不是模组问题。 */
    private static byte[] builtinHookBytes() throws IOException {
        String resource = BUILTIN_HOOK_CLASS.replace('.', '/') + ".class";
        try (java.io.InputStream in = InjectionWiring.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException(
                        "宿主自有注入源不在类路径上: " + resource + "（构建缺文件，不是模组的问题）");
            }
            return in.readAllBytes();
        }
    }

    /** 从制品里读一个类条目的字节；条目不存在时返回 {@code null}（由调用方记缺口，不抛裸异常）。 */
    @dev.unimute.check.ExplicitAbstain(
            clause = "CLS-004",
            reason = "制品里没有这个条目是合法形态：调用方按「该类没有原始字节可注入」处理，"
                    + "并在账本里把这类情形单独计数（entry 为 null 不会变成「注入成功」）")
    private static byte[] read(Path jar, String classEntry) throws IOException {
        try (ZipFile zip = new ZipFile(jar.toFile())) {
            ZipEntry entry = zip.getEntry(classEntry);
            if (entry == null) {
                return null;
            }
            try (InputStream input = zip.getInputStream(entry)) {
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                input.transferTo(buffer);
                return buffer.toByteArray();
            }
        }
    }
}
