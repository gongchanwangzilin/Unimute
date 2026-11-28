/**
 * {@code @Redirect} 的字节码落地：把某一个方法调用原地换成处理器调用。
 *
 * <p>入口是 {@link dev.unimute.inject.redirect.RedirectTransform#apply(byte[], java.util.List,
 * dev.unimute.inject.injectAt.HandlerLookup)}。与 {@code @Inject} 的变换共用
 * {@code dev.unimute.inject.injectAt} 的拒绝码、处理器核对与结果类型：两个变换器的失败口径必须是同一套，
 * 否则调用方要在两种结果类型之间做映射，映射处就是新的静默丢错点。
 *
 * <h2>为什么目标不按包名过滤</h2>
 *
 * <p>迁移语料里重定向频率最高的目标往往不在 Minecraft 自己的包里：渲染组里最典型的是
 * {@code Lcom/mojang/blaze3d/systems/RenderSystem;isOnRenderThread()Z}——非 MC 包、无参、返回
 * {@code boolean}，一份渲染类里出现 10 次。变换器只按 {@code at.target} 字面量匹配 owner / name /
 * descriptor，不加"必须是 net/minecraft"之类的白名单：白名单会让这类目标被判成"不支持"，而它们恰恰是
 * 需要重定向的主力。
 *
 * <h2>栈形状等价是硬条件</h2>
 *
 * <p>就地替换不允许改变栈上形状，所以处理器描述符必须与被替换调用等价（实例调用的接收者成为第一个参数）。
 * 不等价按 {@code REDIRECT_HANDLER_DESCRIPTOR_MISMATCH} 拒绝，理由里同时给出期望与实际描述符。
 * {@code FIELD}、{@code NEW} 注入点与构造器替换各有独立拒绝码，不做近似处理。
 */
package dev.unimute.inject.redirect;
