package net.fabricmc.loader.launch.common;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import net.fabricmc.api.EnvType;
import net.fabricmc.loader.api.FabricLoader;

/**
 * 上游 {@code fabric-loader 0.15.11} 的 {@code net.fabricmc.loader.launch.common.FabricLauncherBase}。
 *
 * <p><b>依据</b>：{@code fabric-loader-0.15.11.jar} 的 {@code javap -p -s}——一个私有字段
 * {@code parent}、一个公开无参构造器、静态 {@code getClass(String)} 与 {@code getLauncher()}、
 * 以及实现 {@link FabricLauncher} 的八个方法；共 11 个成员。
 *
 * <p><b>上游的一条关键事实</b>（源码 {@code FabricLauncherBase.java}）：
 * {@code getLauncher()} **每次返回一个新实例**，它自己不是单例，所有能力来自它内部的
 * {@code parent} 与 {@code FabricLoader.getInstance()}。所以这里照抄「每次新实例」而不是做一个静态单例——
 * 模组若拿两次 {@code getLauncher()} 做 {@code ==} 比较，单例会让它走另一条分支。
 *
 * <h2>逐成员：做了 / 没做</h2>
 * <ul>
 *   <li>{@link #getClass(String)}：实现，等价于上游（{@code Class.forName} 走目标加载器、初始化）。</li>
 *   <li>{@link #getLauncher()}：实现，返回新实例。</li>
 *   <li>{@link #getTargetClassLoader()}：实现。答案分三步取，每一步都是可命名的事实：
 *       宿主加载器已登记就用它（{@code HostLoaderHandle}，即定义模组与游戏类的那个）；
 *       否则用线程上下文加载器（宿主跑入口点时设的就是它）；
 *       否则用本类所属加载器。<b>不返回 null</b>：{@code Class.forName} 拿到 null 会走 bootstrap，
 *       结果是「任何模组类都找不到」，而症状看起来像模组缺类。</li>
 *   <li>{@link #getEnvironmentType()}、{@link #isDevelopment()}：实现，转发
 *       {@link FabricLoader#getInstance()} 的同一答案（侧别与开发标志只能有一处来源）。</li>
 *   <li>{@link #getResourceAsStream(String)}：实现，走目标加载器——与上游「转发 parent」同一个语义。</li>
 *   <li>{@link #propose(URL)}：<b>不实现</b>，抛 {@code SHIM_MEMBER_UNIMPLEMENTED}——往加载器里加 URL
 *       只有 {@code URLClassLoader#addURL} 一条路，而它是 {@code protected}：从外部调不到，
 *       反射又要 {@code --add-opens}。装作加了会让模组以为依赖已经在类路径上。</li>
 *   <li>{@link #getLoadTimeDependencies()}：实现——同上，取目标加载器自己的 URL 列表；
 *       不是 {@code URLClassLoader} 时抛缺口码，不许返回空表（空表会被读成「没有依赖」）。</li>
 *   <li>{@link #isClassLoaded(String)}：<b>不实现</b>，抛 {@code SHIM_MEMBER_UNIMPLEMENTED}。
 *       上游能答是因为它自己记着「哪些类是我 define 的」；我们没记这张表，猜一个
 *       {@code false}/{@code true} 都会让模组按错的前提分支（这条属于「静默错」，比链接失败更贵）。</li>
 *   <li>{@link #getClassByteArray(String, boolean)}：<b>不实现</b>，抛同一个缺口码。
 *       我们的字节来源是宿主 jar + 注入变换的结果，取字节要带「过不过变换器」的语义，
 *       而现在没有一条对外暴露它的路径；返回原始字节会让调用方以为变换已经跑过。</li>
 * </ul>
 */
@Deprecated
public class FabricLauncherBase implements FabricLauncher {

    /** 上游同样是无参公开构造器：模组会 {@code new FabricLauncherBase()} 后再调成员。 */
    public FabricLauncherBase() {
    }

    /** 按名取类并初始化，走目标加载器（上游：{@code Class.forName(name, true, getLauncher().getTargetClassLoader())}）。 */
    public static Class<?> getClass(String className) throws ClassNotFoundException {
        return Class.forName(className, true, getLauncher().getTargetClassLoader());
    }

    /** 取启动器视图；上游每次返回**新实例**，这里保持一致。 */
    public static FabricLauncher getLauncher() {
        return new FabricLauncherBase();
    }

    @Override
    public void propose(URL url) {
        ClassLoader target = getTargetClassLoader();

        throw unimplemented("propose(URL)", "运行期把 URL 加进类路径",
                "把 URL 加进加载器只有 URLClassLoader#addURL 这一条路，而它是 protected——"
                        + "从外部调不到，反射又要 --add-opens；目标加载器是 "
                        + target.getClass().getName() + "，我们没有任何公开入口能加（url=" + url + "）");
    }

    @Override
    public EnvType getEnvironmentType() {
        return FabricLoader.getInstance().getEnvironmentType();
    }

    @Override
    public boolean isClassLoaded(String name) {
        throw unimplemented("isClassLoaded(String)", "一张「哪些类由启动器加载过」的登记表",
                "我们没有记这张表，答 false 或 true 都会让模组按错的前提分支（name=" + name + "）");
    }

    @Override
    public InputStream getResourceAsStream(String name) {
        return getTargetClassLoader().getResourceAsStream(name);
    }

    @Override
    public ClassLoader getTargetClassLoader() {
        if (dev.unimute.host.HostLoaderHandle.present()) {
            return dev.unimute.host.HostLoaderHandle.get();
        }

        ClassLoader context = Thread.currentThread().getContextClassLoader();

        if (context != null) {
            return context;
        }

        return FabricLauncherBase.class.getClassLoader();
    }

    @Override
    public byte[] getClassByteArray(String name, boolean runTransformers) throws IOException {
        throw unimplemented("getClassByteArray(String, boolean)", "按名取字节（含是否过注入变换器的语义）",
                "我们没有对外暴露「字节 + 变换」这条路径；返回原始字节会让调用方以为变换已经跑过（name="
                        + name + ", runTransformers=" + runTransformers + "）");
    }

    @Override
    public boolean isDevelopment() {
        return FabricLoader.getInstance().isDevelopmentEnvironment();
    }

    @Override
    public Collection<URL> getLoadTimeDependencies() {
        ClassLoader target = getTargetClassLoader();

        if (target instanceof URLClassLoader) {
            List<URL> urls = new ArrayList<>();
            java.util.Collections.addAll(urls, ((URLClassLoader) target).getURLs());
            return urls;
        }

        throw unimplemented("getLoadTimeDependencies()", "加载期依赖清单",
                "目标加载器不是 URLClassLoader（" + target.getClass().getName() + "），空表会被读成「没有依赖」");
    }

    /** 唯一的缺口出口：带码 + 说清是哪一件没做、为什么。 */
    private static UnsupportedOperationException unimplemented(String member, String capability, String why) {
        String subject = "FabricLauncherBase#" + member;
        dev.unimute.host.RegistryBridge.shimMemberUnimplemented("fabric-loader", subject, capability);
        return new UnsupportedOperationException(
                dev.unimute.host.HostFailure.SHIM_MEMBER_UNIMPLEMENTED
                        + " " + subject + " 需要" + capability + "，宿主还没有这一块：" + why + "。");
    }
}
