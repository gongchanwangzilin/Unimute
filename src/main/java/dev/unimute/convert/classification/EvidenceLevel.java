package dev.unimute.convert.classification;

/**
 * 一份加载器声明被代码实现到多深。<b>只用「有无」，不比「多少」</b>。
 *
 * <p>为什么不能比个数：跨格式的实体个数不可比。Fabric 侧能数出入口点类、mixin 类、语言适配器、accessWidener
 * 四类实体，Forge 侧只有 {@code @Mod} 一类；按个数排序，赢的会是「能数的东西多」而不是「证据更强」。
 * 实测反例：{@code BadOptimizations-3.0.1-1.20.1.jar} 是多加载器制品，台账标 Forge 侧实质化，
 * 第一版按个数排把它判成了 FABRIC（Fabric 侧能数出 25，Forge 侧只数出 1）。
 *
 * <p>所以每一级都是一个布尔事实，级与级之间是<b>证据类型</b>的顺序（钩子 &gt; 调用 &gt; 资产 &gt; 只有元数据），
 * 不是计数的顺序。
 */
public enum EvidenceLevel {

    /** 只有描述符，jar 里找不到任何对应物：能证明「文件在」，不能证明「这套格式是它的家」。 */
    E0,

    /** 描述符声明的非代码资产在制品里（mixin 配置列出的类、语言适配器、accessWidener）。 */
    E1,

    /** 制品里有类真的调用这套加载器的 API 包。 */
    E2,

    /** 描述符声明的启动钩子真的存在：Fabric 的入口点类，或 {@code @Mod} 注解类。 */
    E3;

    /** 有没有落到代码这一层（E0 之外都算）。 */
    public boolean landed() {
        return this != E0;
    }
}
