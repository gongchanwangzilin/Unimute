package com.example.mod;

import net.fabricmc.api.ModInitializer;

/**
 * 入口点执行期间「我在哪个上下文里」的探针：把 TCCL 的身份与「用 TCCL 读自己 jar 里的资源」的结果
 * 写进系统属性，供宿主侧用例读。
 *
 * <p>为什么要它：模组读自己 jar 里的资源（语言文件、配置模板、data/）普遍走
 * {@code Thread.currentThread().getContextClassLoader().getResourceAsStream(...)}。若入口点执行期间
 * 这条线程的 TCCL 是宿主加载器，模组看见的是一个**没有自己**的世界——读取返回 null，症状是模组
 * 入口点里一个 NPE，报错指向模组自己。
 */
public class TcclProbeMod implements ModInitializer {

    /** 入口点执行期间 TCCL 的 {@code toString()}。 */
    public static final String LOADER_PROPERTY = "unimute.probe.tccl.loader";

    /** 用 TCCL 读自己 jar 里那份 {@code fabric.mod.json} 的结果（找到 / 没找到）。 */
    public static final String RESOURCE_PROPERTY = "unimute.probe.tccl.resource";

    @Override
    public void onInitialize() {
        ClassLoader context = Thread.currentThread().getContextClassLoader();
        System.setProperty(LOADER_PROPERTY, String.valueOf(context));
        System.setProperty(
                RESOURCE_PROPERTY,
                context.getResourceAsStream("fabric.mod.json") != null ? "found" : "absent");
    }
}
