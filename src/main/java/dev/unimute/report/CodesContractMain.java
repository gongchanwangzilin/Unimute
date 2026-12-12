package dev.unimute.report;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 生成对外码表全文与指纹：{@code codes-contract.json} + {@code codes-contract.sha256}。
 *
 * <pre>
 *   java -cp &lt;dist jar&gt; dev.unimute.report.CodesContractMain [&lt;outDir&gt;] [&lt;version&gt;]
 * </pre>
 *
 * <p>{@code version} 是**产生这份文件的构建标识**（CI 传 commit sha；缺省读 {@code GITHUB_SHA}，再缺省 {@code dev}），
 * 只写进指纹行供人读——下游判过期只看 {@code sha256}。
 *
 * <p>仓库不跟踪这两个文件：全文是内容派生的，CI 每次构建产出并按 commit 上传 artifact，发布件里也带一份。
 */
public final class CodesContractMain {

    /** 全文文件名。 */
    public static final String FILE_NAME = "codes-contract.json";

    /** 指纹文件名。 */
    public static final String STAMP_NAME = "codes-contract.sha256";

    /** 构建标识的环境变量（CI 里由 workflow 传参，这里只是缺省回退）。 */
    public static final String VERSION_ENV = "GITHUB_SHA";

    private CodesContractMain() {}

    public static void main(String[] args) throws IOException {
        Path directory = args.length > 0 ? Path.of(args[0]) : Path.of("dist");
        String version = args.length > 1 ? args[1] : defaultVersion();
        Files.createDirectories(directory);
        Path contract = directory.resolve(FILE_NAME);
        Path stamp = directory.resolve(STAMP_NAME);
        write(contract, stamp, version);
        System.out.println("CODES_CONTRACT dir=" + directory + " version=" + version);
        System.out.println("CODES_CONTRACT " + Files.readString(stamp, StandardCharsets.UTF_8).trim());
    }

    /** 写两份产物；供 CI 与用例共用（用例拿它比对「artifact 与生成器一致」）。 */
    public static void write(Path contract, Path stamp, String version) throws IOException {
        Files.write(contract, CodesContractExport.json().getBytes(StandardCharsets.UTF_8));
        Files.write(stamp, CodesContractExport.stamp(version).getBytes(StandardCharsets.UTF_8));
    }

    private static String defaultVersion() {
        String fromEnvironment = System.getenv(VERSION_ENV);
        return fromEnvironment == null || fromEnvironment.isBlank() ? "dev" : fromEnvironment.trim();
    }
}
