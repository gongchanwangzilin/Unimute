package dev.unimute.adapt.client;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * 一个已规范化的简单模型声明。
 *
 * <p>「简单模型」指 Fabric 客户端资源里只由 {@code parent} 与字符串 {@code textures} 构成的
 * {@code assets/<namespace>/models/<path>.json}：没有 {@code elements}、{@code display}、
 * {@code overrides} 之类需要运行时几何或状态机的字段。规范化后的标识符来自文件路径
 * （{@code namespace:path}），{@code parent} 与被引用的纹理补全默认命名空间 {@code minecraft}，
 * 纹理映射按键排序，保证描述逐字节确定。
 *
 * @param identifier 规范化的模型标识符，例如 {@code example:item/ruby}
 * @param parent 规范化的父模型标识符，例如 {@code minecraft:block/cube_all}
 * @param textures 纹理槽位 → 规范化纹理引用，按键排序；{@code #ref} 引用原样保留
 * @param sourceRef 来源引用，形如 {@code assets/example/models/item/ruby.json}
 */
public record ModelDeclaration(String identifier, String parent, Map<String, String> textures, String sourceRef) {

    private static final Pattern IDENTIFIER = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    private static final Pattern TEXTURE_REFERENCE = Pattern.compile("#[a-z0-9_./-]+");

    public ModelDeclaration {
        requireText(identifier, "model.identifier");
        requireText(parent, "model.parent");
        requireText(sourceRef, "model.sourceRef");
        if (!IDENTIFIER.matcher(identifier).matches()) {
            throw new IllegalArgumentException("model.identifier 必须是小写 namespace:path: " + identifier);
        }
        if (!IDENTIFIER.matcher(parent).matches()) {
            throw new IllegalArgumentException("model.parent 必须是小写 namespace:path: " + parent);
        }
        TreeMap<String, String> sorted = new TreeMap<>(Objects.requireNonNull(textures, "model.textures"));
        for (Map.Entry<String, String> entry : sorted.entrySet()) {
            requireText(entry.getKey(), "model.textures.key");
            String value = entry.getValue();
            requireText(value, "model.textures[" + entry.getKey() + "]");
            if (!value.startsWith("#") && !IDENTIFIER.matcher(value).matches()) {
                throw new IllegalArgumentException(
                        "model.textures[" + entry.getKey() + "] 必须是纹理引用 #name 或小写 namespace:path: " + value);
            }
            if (value.startsWith("#") && !TEXTURE_REFERENCE.matcher(value).matches()) {
                throw new IllegalArgumentException(
                        "model.textures[" + entry.getKey() + "] 的纹理引用必须是小写 #name: " + value);
            }
        }
        textures = Collections.unmodifiableMap(sorted);
    }

    /** 规范化描述：{@code model <id> parent=<parent> textures={k=v,...}}，键按字典序。 */
    public String description() {
        StringBuilder builder = new StringBuilder("model ")
                .append(identifier)
                .append(" parent=")
                .append(parent)
                .append(" textures={");
        String separator = "";
        for (Map.Entry<String, String> entry : textures.entrySet()) {
            builder.append(separator).append(entry.getKey()).append('=').append(entry.getValue());
            separator = ",";
        }
        return builder.append('}').toString();
    }

    private static void requireText(String value, String field) {
        Objects.requireNonNull(value, field);
        if (value.isBlank()) {
            throw new IllegalArgumentException(field + " 不能为空白");
        }
    }
}
