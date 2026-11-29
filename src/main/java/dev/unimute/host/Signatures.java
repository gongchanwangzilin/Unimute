package dev.unimute.host;

import org.objectweb.asm.signature.SignatureReader;
import org.objectweb.asm.signature.SignatureVisitor;
import org.objectweb.asm.signature.SignatureWriter;

/**
 * 泛型签名（{@code Signature} 属性）的改名：把签名里的每个类类型换到 intermediary 名。
 *
 * <p>为什么必须有它：改写路径此前把类、字段、方法三处 {@code signature} 一律写成 {@code null}，
 * 于是整份游戏的泛型元数据在我们手里消失——{@code getGenericSuperclass()}、{@code getGenericReturnType()}
 * 全部退化。第一个撞上的是 Gson：匿名 {@code TypeToken} 子类拿不到父类的类型参数就抛。
 * 那不是某个类碰巧坏了，是每个游戏类都过的门丢了东西。
 *
 * <p>签名里只有**类型**需要改名，成员名不出现在签名中；类型变量名（{@code T}、{@code E}）原样保留，
 * 因为它们是签名内部的作用域名，不是类名。
 *
 * <p>内部类的点式形态（{@code Outer<TT;>.Inner;}）按「原始外部名 + $ + 短名」组装出完整类名再映射：
 * 只映射短名会把内外层的映射判据混在一起，而 {@link IntermediaryNames#mapClass} 认的是完整内部名。
 */
final class Signatures {

    private Signatures() {}

    /**
     * 映射一份类签名或方法签名。
     *
     * @param signature 原签名；{@code null} 或空白原样返回（没有签名不是错误，是绝大多数类的常态）
     */
    static String mapClassOrMethodSignature(String signature, IntermediaryNames names) {
        if (signature == null || signature.isBlank()) {
            return signature;
        }
        SignatureWriter writer = new MappingVisitor(names);
        new SignatureReader(signature).accept(writer);
        return writer.toString();
    }

    /**
     * 映射一份类型签名（字段签名的形态）。
     *
     * @param signature 原签名；{@code null} 或空白原样返回
     */
    static String mapTypeSignature(String signature, IntermediaryNames names) {
        if (signature == null || signature.isBlank()) {
            return signature;
        }
        SignatureWriter writer = new MappingVisitor(names);
        new SignatureReader(signature).acceptType(writer);
        return writer.toString();
    }

    /** 把类类型回调里的名字换掉；其余回调原样透传（类型变量、基本类型、边界次序都不该动）。 */
    private static final class MappingVisitor extends SignatureWriter {

        private final IntermediaryNames names;
        private String originalOuter;

        MappingVisitor(IntermediaryNames names) {
            this.names = names;
        }

        @Override
        public void visitClassType(String name) {
            originalOuter = name;
            super.visitClassType(names.mapClass(name));
        }

        @Override
        public void visitInnerClassType(String name) {
            String fullOriginal = originalOuter + "$" + name;
            originalOuter = fullOriginal;
            String mappedFull = names.mapClass(fullOriginal);
            // 只写短名：外层已经由上一次 visitClassType/visitInnerClassType 写过，重复写会被读成两个类。
            int separator = mappedFull.lastIndexOf('$');
            String mappedShort = separator < 0 ? mappedFull : mappedFull.substring(separator + 1);
            super.visitInnerClassType(mappedShort);
        }
    }
}
