package net.minecraftforge.client.extensions;

import net.minecraft.class_4587;
import net.minecraft.class_4590;
import org.joml.Vector3f;

/**
 * {@code PoseStack} 的扩展接口（对标 Forge 1.20.1 / 47.4.28 的
 * {@code net.minecraftforge.client.extensions.IForgePoseStack}）。
 *
 * <p>上游原文（{@code forge-1.20.1-47.4.28-sources.jar}）：
 * <pre>
 * default void pushTransformation(Transformation transformation) {
 *     self().m_85836_();                       // pushPose
 *     Vector3f trans = transformation.m_252829_();   // translation
 *     self().m_252880_(trans.x(), trans.y(), trans.z());
 *     self().m_252781_(transformation.m_253244_());  // leftRotation
 *     Vector3f scale = transformation.m_252900_();   // scale
 *     self().m_85841_(scale.x(), scale.y(), scale.z());
 *     self().m_252781_(transformation.m_252848_());  // rightRotation
 * }
 * </pre>
 *
 * <p><b>这里的每个名字都对着真客户端 jar 核过</b>：{@code class_4587} 的
 * {@code method_22903 pushPose}、{@code method_22904 translate(double,double,double)}、
 * {@code method_22907 mulPose(Quaternionf)}、{@code method_22905 scale(float,float,float)}；
 * {@code class_4590}（{@code Transformation}）的 {@code method_35865 translation} /
 * {@code method_22937 leftRotation} / {@code method_35866 scale} / {@code method_35867 rightRotation}。
 * 语料没调用它（{@code phase=-}），但它是纯数学、没有渲染副作用，所以按上游实现而不是骨架。
 */
public interface IForgePoseStack {

    default void pushTransformation(class_4590 transformation) {
        class_4587 self = (class_4587) this;
        self.method_22903();

        Vector3f translation = transformation.method_35865();
        self.method_22904(translation.x(), translation.y(), translation.z());

        self.method_22907(transformation.method_22937());

        Vector3f scale = transformation.method_35866();
        self.method_22905(scale.x(), scale.y(), scale.z());

        self.method_22907(transformation.method_35867());
    }
}
