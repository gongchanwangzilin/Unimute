package net.fabricmc.loader.api;

/**
 * 上游 {@code fabric-loader 0.20.1} 的版本解析异常（类型由我们提供，签名与上游一致）。
 *
 * <p>四条构造与上游同形：模组侧可能只看类型，也可能读 message；两者都在。
 */
public class VersionParsingException extends Exception {

    private static final long serialVersionUID = 1L;

    public VersionParsingException() {
        super();
    }

    public VersionParsingException(Throwable cause) {
        super(cause);
    }

    public VersionParsingException(String message) {
        super(message);
    }

    public VersionParsingException(String message, Throwable cause) {
        super(message, cause);
    }
}
