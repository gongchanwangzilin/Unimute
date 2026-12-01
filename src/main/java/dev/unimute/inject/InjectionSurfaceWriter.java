package dev.unimute.inject;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * 把这次注入规划算出来的<b>改写面</b>写成宿主仲裁要读的 {@code injection-surface.json}。
 *
 * <p><b>为什么由注入层写、而不是宿主层顺手写</b>：改写面的唯一真相是「哪件制品的哪条计划打在哪个
 * {@code 类#成员} 上」，这个信息只有规划阶段有。宿主仲裁（{@code host/arbitration/InjectionSurface}）
 * 是读者，它按目录读、按制品聚合，读不到就把全局影响判成 {@code unchecked}——那正是此前
 * {@code LoaderMain:532} 写死一个没人生产过的路径时的状态。
 *
 * <p><b>只写改写面，不写引用面</b>：引用面（别的制品调用了谁）不是注入层能算出来的，
 * 硬编一份空数组会让读者把 {@code basis} 当成 {@code rewrites+references}，分子就虚了。
 * 所以文件里<b>不出现</b> {@code references} 键，读者据此把结论标成 {@code rewrites-only}，
 * 这个区别是它自己判的，不靠我们声明。
 *
 * <p><b>没有目录就不写，且必须留一行理由</b>：静默不写与「写了但是空的」在报表上是两件事。
 */
public final class InjectionSurfaceWriter {

    /** 一件制品的改写面。 */
    public record ArtifactSurface(String artifact, List<String> mods, List<PlanRef> rewrites) {

        public ArtifactSurface {
            artifact = Objects.requireNonNull(artifact, "surface.artifact");
            if (artifact.isBlank()) {
                throw new IllegalArgumentException("surface.artifact 为空：读的人按它聚合，空串会让所有制品并成一件");
            }
            mods = List.copyOf(mods);
            rewrites = List.copyOf(rewrites);
        }
    }

    /** 一条改写：{@code target} 形如 {@code net/minecraft/class_761#method_3252(…)V}。 */
    public record PlanRef(String target, String kind) {

        public PlanRef {
            target = Objects.requireNonNull(target, "surface.ref.target");
            kind = Objects.requireNonNull(kind, "surface.ref.kind");
            if (target.isBlank()) {
                throw new IllegalArgumentException("surface.ref.target 为空：没有落点的改写无法参与重叠计算");
            }
        }
    }

    /**
     * 一次写盘的结果：写了带路径，没写带理由。
     *
     * @param file   写出的文件（一件制品一个文件）；没写时为 {@code null}
     * @param reason 没写的理由，或写出时的计数说明
     */
    public record Result(Path file, String reason, int surfaces, int rewrites) {

        public boolean written() {
            return file != null;
        }
    }

    private static final ObjectMapper JSON = new ObjectMapper();

    private static final Comparator<PlanRef> REF_ORDER =
            Comparator.comparing(PlanRef::target).thenComparing(PlanRef::kind);

    private InjectionSurfaceWriter() {}

    /**
     * 按制品把改写面写进目录。
     *
     * @param directory 调用方给的目录；{@code null} 表示没给——那时不写并返回理由
     * @param surfaces  这次规划算出来的改写面
     * @return 写盘结果
     */
    public static Result write(Path directory, List<ArtifactSurface> surfaces) {
        Objects.requireNonNull(surfaces, "surface.surfaces");
        if (directory == null) {
            return new Result(null,
                    "injection-surface 未写出：调用方没有给目录；宿主据此会把全局影响判成 unchecked，"
                            + "这一条是「没算」不是「没重叠」", 0, 0);
        }
        if (surfaces.isEmpty()) {
            return new Result(null,
                    "injection-surface 未写出：本次规划没有任何改写面（0 件制品），"
                            + "空目录与「写了 0 条」在读者侧是同一件事，但这里如实记下是前者", 0, 0);
        }
        List<ArtifactSurface> ordered = new ArrayList<>(surfaces);
        ordered.sort(Comparator.comparing(ArtifactSurface::artifact));
        Path last = null;
        int rewrites = 0;
        for (ArtifactSurface surface : ordered) {
            try {
                Files.createDirectories(directory);
                Path file = directory.resolve(fileNameOf(surface.artifact()));
                Files.writeString(file, jsonOf(surface), StandardCharsets.UTF_8);
                last = file;
                rewrites += surface.rewrites().size();
            } catch (IOException failure) {
                throw new IllegalStateException("injection-surface 写不出来（" + directory + " 下 "
                        + surface.artifact() + "）：" + failure.getMessage(), failure);
            }
        }
        return new Result(last, "injection-surface 写出 " + ordered.size() + " 件制品、" + rewrites + " 条改写面",
                ordered.size(), rewrites);
    }

    /**
     * 从计划里抽出改写面。
     *
     * @param plans 已经定下落点的计划
     * @return 按 {@code 类#成员} 去重、排序确定的改写面
     */
    public static List<PlanRef> rewritesOf(List<InjectionPlan> plans) {
        Set<PlanRef> refs = new LinkedHashSet<>();
        for (InjectionPlan plan : plans) {
            refs.add(new PlanRef(plan.targetClass() + "#" + plan.targetSelector(), kindOf(plan.kind())));
        }
        List<PlanRef> sorted = new ArrayList<>(refs);
        sorted.sort(REF_ORDER);
        return List.copyOf(sorted);
    }

    /** 上游注解种类照原样报；读者认不出的那档会自己记一行，不是我们在这里猜。 */
    private static String kindOf(InjectionKind kind) {
        return switch (kind) {
            case OVERWRITE -> "OVERWRITE";
            case REDIRECT -> "REDIRECT";
            case INJECT -> "INJECT";
            case MODIFY_ARG -> "MODIFY_ARG";
            case MODIFY_VARIABLE -> "MODIFY_VARIABLE";
            case MODIFY_CONSTANT -> "MODIFY_CONSTANT";
            // @Accessor/@Invoker 不往既有方法里写调用，它们生成新的成员；对「改写面撞引用面」这件事
            // 它们的位置由生成的成员本身表达，不在这里重复一档——读者侧因此只会看到它认识的种类。
            case ACCESSOR, INVOKER -> "GENERATED_MEMBER";
        };
    }

    /** 制品名当文件名用：只保留字母数字与 {@code .-_}，其余换下划线，避免路径穿越。 */
    private static String fileNameOf(String artifact) {
        StringBuilder name = new StringBuilder();
        for (char character : artifact.toCharArray()) {
            name.append(Character.isLetterOrDigit(character) || character == '.' || character == '-'
                            || character == '_'
                    ? character
                    : '_');
        }
        return name + ".json";
    }

    private static String jsonOf(ArtifactSurface surface) {
        ObjectNode root = JSON.createObjectNode();
        root.put("artifact", surface.artifact());
        ArrayNode mods = root.putArray("mods");
        surface.mods().forEach(mods::add);
        ArrayNode rewrites = root.putArray("rewrites");
        List<PlanRef> ordered = new ArrayList<>(surface.rewrites());
        ordered.sort(REF_ORDER);
        for (PlanRef ref : ordered) {
            ObjectNode node = rewrites.addObject();
            node.put("target", ref.target());
            node.put("kind", ref.kind());
        }
        try {
            return JSON.writerWithDefaultPrettyPrinter().writeValueAsString(root) + "\n";
        } catch (com.fasterxml.jackson.core.JsonProcessingException failure) {
            throw new IllegalStateException("injection-surface 序列化失败（" + surface.artifact() + "）", failure);
        }
    }
}
