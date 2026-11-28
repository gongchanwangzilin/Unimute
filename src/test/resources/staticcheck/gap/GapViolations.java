package fixtures;

import java.util.Objects;
import java.util.Optional;

/**
 * SC005 / SC006 的命中样本。本文件只被解析、不被编译，因此可以引用不存在的类型。
 *
 * <p>每一行末尾的 {@code // expect: SC00N} 标记是测试的唯一事实来源：GapRulesTest 用标记推出
 * 期望的（行号, 规则）集合，与实际发现集合逐项比较，少报与多报都会失败。
 */
public class GapViolations {

    public String objectsIsNullReturnNull(String input) {
        if (Objects.isNull(input)) { // expect: SC005
            return null;
        }
        return input.trim();
    }

    public int objectsNonNullElseDefault(String input) {
        if (Objects.nonNull(input)) { // expect: SC005
            return Integer.parseInt(input);
        } else {
            return 0;
        }
    }

    public void objectsNonNullNegatedContinue(String input) {
        for (String candidate : split(input)) {
            if (!Objects.nonNull(candidate)) { // expect: SC005
                continue;
            }
            consume(candidate);
        }
    }

    public Optional<String> optionalEmptyReturnEmpty(Optional<String> value) {
        if (value.isEmpty()) { // expect: SC006
            return Optional.empty();
        }
        return value;
    }

    public String optionalPresentElseBareReturn(Optional<String> value) {
        if (value.isPresent()) { // expect: SC006
            return value.get();
        } else {
            return;
        }
    }

    public String optionalNotPresentReturnEmptyText(Optional<String> value) {
        if (!value.isPresent()) { // expect: SC006
            return "";
        }
        return value.get();
    }

    public void optionalFactoryGuardBareReturn(String key) {
        if (Optional.ofNullable(lookup(key)).isEmpty()) { // expect: SC006
            return;
        }
        consume(key);
    }
}
