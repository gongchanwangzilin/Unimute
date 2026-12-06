package net.minecraftforge.registries;

import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 最小 class 文件读取器（只读常量池、字段表、方法表；属性整段跳过）。
 *
 * <p>为什么垫片面的机器判据要读字节而不是反射：这些类的签名里带着 {@code net.minecraft.class_5321} 一类
 * <b>运行期才有</b>的原版类型（编译期来自 {@code libs/minecraft-1.20.1-intermediary.jar}，测试运行期没有），
 * {@code getDeclaredMethods()} 在解析参数类型时就会抛 {@code NoClassDefFoundError}。而模组的链接恰恰按
 * <b>名字 + 描述符</b>精确匹配——字节就是唯一可判的对象。
 */
final class ClassBytes {

    private final int access;
    private final String[] utf8;
    private final int[] tags;
    private final int[][] refs;
    private final Map<String, String> fieldDescriptors = new LinkedHashMap<>();
    private final Map<String, Integer> fieldAccess = new LinkedHashMap<>();
    private final Set<String> methods = new LinkedHashSet<>();

    private ClassBytes(byte[] raw) {
        Reader reader = new Reader(raw);
        int poolCount = reader.u2();
        this.utf8 = new String[poolCount];
        this.tags = new int[poolCount];
        this.refs = new int[poolCount][];
        int index = 1;
        while (index < poolCount) {
            int tag = raw[reader.position] & 0xFF;
            reader.position++;
            this.tags[index] = tag;
            switch (tag) {
                case 1 -> {
                    int length = reader.u2();
                    this.utf8[index] = new String(raw, reader.position, length, StandardCharsets.UTF_8);
                    reader.position += length;
                }
                case 7, 8, 16, 19, 20 -> this.refs[index] = new int[] {reader.u2()};
                case 15 -> reader.position += 3;
                case 3, 4 -> reader.position += 4;
                case 9, 10, 11, 12, 17, 18 -> this.refs[index] = new int[] {reader.u2(), reader.u2()};
                case 5, 6 -> {
                    reader.position += 8;
                    index++;
                }
                default -> throw new IllegalStateException("未知常量池 tag " + tag + " @" + index);
            }
            index++;
        }
        this.access = reader.u2();
        reader.u2();
        reader.u2();
        int interfaces = reader.u2();
        reader.position += interfaces * 2;

        int fieldCount = reader.u2();
        for (int field = 0; field < fieldCount; field++) {
            int fieldAccessFlags = reader.u2();
            String name = this.utf8[reader.u2()];
            String descriptor = this.utf8[reader.u2()];
            this.fieldAccess.put(name, fieldAccessFlags);
            this.fieldDescriptors.put(name, descriptor);
            skipAttributes(reader);
        }

        int methodCount = reader.u2();
        for (int method = 0; method < methodCount; method++) {
            reader.u2();
            String name = this.utf8[reader.u2()];
            String descriptor = this.utf8[reader.u2()];
            this.methods.add(name + descriptor);
            skipAttributes(reader);
        }
    }

    static ClassBytes read(String internalName) throws IOException {
        String resource = "/" + internalName + ".class";
        try (InputStream stream = ClassBytes.class.getResourceAsStream(resource)) {
            assertNotNull(stream, "读不到编译产物: " + resource);
            return new ClassBytes(stream.readAllBytes());
        }
    }

    private static void skipAttributes(Reader reader) {
        int count = reader.u2();
        for (int attribute = 0; attribute < count; attribute++) {
            reader.u2();
            int length = reader.u4();
            reader.position += length;
        }
    }

    boolean isInterface() {
        return (this.access & 0x0200) != 0;
    }

    /** {@code name + descriptor} 是否在方法表里。 */
    boolean hasMethod(String nameAndDescriptor) {
        return this.methods.contains(nameAndDescriptor);
    }

    Set<String> methods() {
        return Set.copyOf(this.methods);
    }

    /** 字段的擦除后描述符；没有这个字段时给 {@code null}。 */
    String fieldDescriptor(String name) {
        return this.fieldDescriptors.get(name);
    }

    /** 字段的 access_flags；没有这个字段时给 {@code -1}。 */
    int fieldAccess(String name) {
        return this.fieldAccess.getOrDefault(name, -1);
    }

    /** 常量池里所有 {@code CONSTANT_String} 的字面值。 */
    Set<String> stringConstants() {
        Set<String> strings = new TreeSet<>();
        for (int index = 1; index < this.tags.length; index++) {
            if (this.tags[index] == 8) {
                strings.add(this.utf8[this.refs[index][0]]);
            }
        }
        return strings;
    }

    /** 常量池里有没有指向 {@code owner.name+descriptor} 的方法引用（含 {@code invokestatic} 那条）。 */
    boolean methodRefs(String owner, String name, String descriptor) {
        for (int index = 1; index < this.tags.length; index++) {
            if (this.tags[index] != 10) {
                continue;
            }
            int nameAndType = this.refs[index][1];
            if (owner.equals(this.utf8[this.refs[this.refs[index][0]][0]])
                    && name.equals(this.utf8[this.refs[nameAndType][0]])
                    && descriptor.equals(this.utf8[this.refs[nameAndType][1]])) {
                return true;
            }
        }
        return false;
    }

    /** 常量池里有没有指向 {@code owner.name+descriptor} 的字段引用（{@code getstatic/getfield} 都算）。 */
    boolean fieldRefs(String owner, String name, String descriptor) {
        for (int index = 1; index < this.tags.length; index++) {
            if (this.tags[index] != 9) {
                continue;
            }
            int nameAndType = this.refs[index][1];
            if (owner.equals(this.utf8[this.refs[this.refs[index][0]][0]])
                    && name.equals(this.utf8[this.refs[nameAndType][0]])
                    && descriptor.equals(this.utf8[this.refs[nameAndType][1]])) {
                return true;
            }
        }
        return false;
    }

    private static final class Reader {

        private int position;

        private final byte[] raw;

        private Reader(byte[] raw) {
            this.raw = raw;
            // 常量池计数在 class 文件偏移 8（magic 4 + minor 2 + major 2）。
            this.position = 8;
        }

        int u2() {
            int value = ((this.raw[this.position] & 0xFF) << 8) | (this.raw[this.position + 1] & 0xFF);
            this.position += 2;
            return value;
        }

        int u4() {
            int value = ((this.raw[this.position] & 0xFF) << 24)
                    | ((this.raw[this.position + 1] & 0xFF) << 16)
                    | ((this.raw[this.position + 2] & 0xFF) << 8)
                    | (this.raw[this.position + 3] & 0xFF);
            this.position += 4;
            return value;
        }
    }
}
