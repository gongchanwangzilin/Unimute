package dev.unimute.convert.classification;

/**
 * 一份加载器版本 json 里判出来的安装信息。
 *
 * @param family     加载器家族
 * @param loader     写进判定行的版本标识（例如 {@code net.fabricmc:fabric-loader:0.15.11}），空串表示只知道家族
 * @param marker     命中的那一条标记原文，供人核对
 */
public record Install(LoaderFamily family, String loader, String marker) {}
