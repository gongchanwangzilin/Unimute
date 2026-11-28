package fixtures;

/** 合规样本：失败要么抛出，要么经拒绝汇上报；null 守卫分支不静默退出。 */
public class CleanSample {

    public String requireText(String input) {
        if (input == null) {
            throw new IllegalArgumentException("input 不得为 null");
        }
        return input.trim();
    }

    public int parse(String input) {
        try {
            return Integer.parseInt(input);
        } catch (NumberFormatException e) {
            throw new IllegalStateException("无法解析数字: " + input, e);
        }
    }
}
