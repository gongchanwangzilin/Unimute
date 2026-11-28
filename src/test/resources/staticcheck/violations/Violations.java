package fixtures;

/**
 * 静态检查的违规样本。本文件只被解析、不被编译，因此可以引用不存在的类型。
 * 每个方法对应一组预期发现，行号由 StaticCheckRulesTest 精确断言。
 */
public class Violations {

    public String emptyCatch(String input) {
        try {
            return String.valueOf(input.length());
        } catch (RuntimeException e) {
        }
        return "default";
    }

    public String logOnly(String input) {
        try {
            return input.trim();
        } catch (RuntimeException e) {
            LOGGER.warn("trim failed", e);
        }
        return "";
    }

    public int defaultOnFailure(String input) {
        try {
            return Integer.parseInt(input);
        } catch (RuntimeException e) {
            return 0;
        }
    }

    public String nullGuardReturnNull(String input) {
        if (input == null) {
            return null;
        }
        return input.trim();
    }

    public void nullGuardBareReturn(String input) {
        if (input == null) {
            return;
        }
        consume(input);
    }
}
