package fixtures;

import java.util.Objects;
import java.util.Optional;

/** SC005 / SC006 的合规样本：守卫分支要么抛出，要么走拒绝汇；0 命中。 */
public class GapCleanSample {

    public String objectsIsNullThrows(String input) {
        if (Objects.isNull(input)) {
            throw new IllegalArgumentException("input 不得为 null");
        }
        return input.trim();
    }

    public int objectsNonNullElseRefuses(String input) {
        if (Objects.nonNull(input)) {
            return Integer.parseInt(input);
        } else {
            refuse("GAP_OBJECTS_NON_NULL", "input 不得为 null");
        }
        return 0;
    }

    public Optional<String> optionalEmptyThrows(Optional<String> value) {
        if (value.isEmpty()) {
            throw new IllegalStateException("value 必须存在");
        }
        return value;
    }

    public String optionalNotPresentRefuses(Optional<String> value) {
        if (!value.isPresent()) {
            refuseOutcome("GAP_OPTIONAL_ABSENT");
        }
        return value.get();
    }

    public void optionalFactoryGuardRefuses(String key) {
        Optional<String> found = Optional.ofNullable(lookup(key));
        if (found.isEmpty()) {
            refuseModDefect("缺少必需的键: " + key);
        }
        consume(found);
    }
}
