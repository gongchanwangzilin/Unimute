package net.minecraftforge.fml.loading;

import java.util.List;
import net.minecraftforge.forgespi.language.IModInfo;

/**
 * FML 在扫描阶段收集到的「这个文件读不下去」的错误（对标 Forge 1.20.1-47.4.28 的
 * {@code net.minecraftforge.fml.loading.EarlyLoadingException}）。
 *
 * <p>上游 {@code javap -p} 原文：{@code public class EarlyLoadingException extends RuntimeException}，
 * 字段 {@code private final List<ExceptionData> errorMessages}，两个公开成员：
 * {@code getAllData()} 与构造器 {@code (String, Throwable, List<ExceptionData>)}；嵌套类
 * {@code ExceptionData} 是「一条可本地化的错误 + 它所属的模组」。
 *
 * <p><b>本宿主什么时候会有实例</b>：{@code LoadingModList#getErrors()} 交出的是这个类型的列表，而那张表
 * 在我们这里<b>结构性为空</b>——描述符读不动、元数据缺失、依赖不满足的制品在**进入装载之前**就被拒绝
 * （{@code REFUSED} + 拒绝码），根本不会进到 {@code LoadingModList}；能走到这里的模组都是已经通过检查的。
 * 所以这个类今天只被声明与构造，不作为「有问题但继续加载」的通道。
 */
public class EarlyLoadingException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final List<ExceptionData> errorMessages;

    public EarlyLoadingException(String message, Throwable cause, List<ExceptionData> errorMessages) {
        super(message, cause);
        this.errorMessages = List.copyOf(errorMessages);
    }

    /** 逐条错误（上游就是把这个字段原样交出去）。 */
    public List<ExceptionData> getAllData() {
        return errorMessages;
    }

    /**
     * 一条错误：可本地化的消息键、它所属的模组、消息参数。
     *
     * <p>上游两个构造器都在（{@code (String, Object...)} 与 {@code (String, IModInfo, Object...)}），
     * 这里同样都声明：模组与加载器工具会按「有没有模组上下文」挑一个。
     */
    public static class ExceptionData {

        private final IModInfo modInfo;
        private final String i18message;
        private final Object[] args;

        public ExceptionData(String i18message, Object... args) {
            this(i18message, null, args);
        }

        public ExceptionData(String i18message, IModInfo modInfo, Object... args) {
            this.i18message = i18message;
            this.modInfo = modInfo;
            this.args = args == null ? new Object[0] : args.clone();
        }

        public String getI18message() {
            return i18message;
        }

        public Object[] getArgs() {
            return args.clone();
        }

        public IModInfo getModInfo() {
            return modInfo;
        }
    }
}
