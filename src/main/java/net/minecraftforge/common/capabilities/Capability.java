package net.minecraftforge.common.capabilities;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import net.minecraftforge.common.util.LazyOptional;

/**
 * 对标 Forge 1.20.1 / 47.4.x 的 {@code net.minecraftforge.common.capabilities.Capability}。
 *
 * <p><b>它必须是唯一的身份</b>：模组按 {@code capability == ForgeCapabilities.ITEM_HANDLER} 判断「我要的是不是
 * 那个能力」，而不是按名字比字符串。所以每一族能力在整个进程里只能有一份实例——每次 {@code new} 一份，
 * 所有 {@code ==} 判断都会失败，症状是「能力明明挂上了却没人认」。
 *
 * <p>构造器在上游是包内可见的（{@code Capability(String)}），能力由 {@link CapabilityManager} 登记后
 * 才有身份；这里照抄这个可见性——外部只允许通过 {@code ForgeCapabilities} 或
 * {@link CapabilityManager#get(CapabilityToken)} 拿到实例。
 *
 * <p>公开面按 {@code javap} 原文：{@code getName} / {@code orEmpty} / {@code isRegistered} /
 * {@code addListener}，加上登记时的一次性 {@link #onRegister()}。
 */
public class Capability<T> {

    /** 上游存的是能力名字符串（如 {@code forge:item_handler} 这一族的短名）。 */
    private final String name;

    /** 登记之前挂上的监听者：登记那一刻一次性通知完就清空。 */
    private final List<Consumer<Capability<T>>> listeners = new ArrayList<>();

    private boolean registered;

    Capability(String name) {
        this.name = name;
    }

    public String getName() {
        return name;
    }

    /**
     * 「如果查的是我这个能力就给值，否则给空」——上游这一句就是能力查询的分叉点，
     * 所以它按**身份**比较，不按名字。
     */
    public <R> LazyOptional<R> orEmpty(Capability<R> toCheck, LazyOptional<T> instance) {
        return this == toCheck ? instance.cast() : LazyOptional.empty();
    }

    public boolean isRegistered() {
        return registered;
    }

    /**
     * 挂一个「登记那一刻」的监听者。
     *
     * <p>上游语义：能力**已经登记**时当场回调，而不是把监听者丢进一个永远不会再触发的表里。
     * 这两种写法在日志上长得一样，区别只在模组自己的初始化代码跑没跑——所以这里照上游语义来。
     */
    public synchronized Capability<T> addListener(Consumer<Capability<T>> listener) {
        if (registered) {
            listener.accept(this);
        } else {
            listeners.add(listener);
        }
        return this;
    }

    /** 由 {@link CapabilityManager} 在登记时调用一次：置位并通知等着的监听者。 */
    synchronized void onRegister() {
        registered = true;
        List<Consumer<Capability<T>>> pending = List.copyOf(listeners);
        listeners.clear();
        pending.forEach(listener -> listener.accept(this));
    }

    @Override
    public String toString() {
        return "Capability[" + name + (registered ? ",registered" : "") + "]";
    }
}
