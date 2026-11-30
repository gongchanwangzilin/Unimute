package net.minecraftforge.common.util;

import com.google.gson.JsonArray;
import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import net.minecraft.class_7833;
import net.minecraft.class_4590;
import java.lang.reflect.Type;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.class_3532;
import net.minecraft.class_3542;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Quaternionfc;
import org.joml.Vector3f;
import org.joml.Vector4f;

/**
 * 对标 Forge 1.20.1 / 47.4.28 的 {@code net.minecraftforge.common.util.TransformationHelper}
 * （上游 {@code forge-1.20.1-47.4.28-sources.jar}，LGPL-2.1-only，逐行移植，成员与 public 面一致）。
 *
 * <p>上游名 → 实测 intermediary 名（依据 {@code libs/maps/mojmap-intermediary-*.tiny} 与对
 * {@code libs/minecraft-1.20.1-intermediary.jar} 的 {@code javap}）：
 * <ul>
 *   <li>{@code net.minecraft.util.Mth} → {@code net.minecraft.class_3532}</li>
 *   <li>{@code net.minecraft.util.StringRepresentable} → {@code net.minecraft.class_3542}</li>
 *   <li>{@code Mth.lerp(float, float, float)} → {@code class_3532.method_16439}</li>
 *   <li>{@code Mth.sin(float)} → {@code class_3532.method_15374}</li>
 *   <li>{@code Mth.abs(float)} → {@code class_3532.method_15379}</li>
 *   <li>{@code StringRepresentable#getSerializedName()} → {@code class_3542#method_15434()}</li>
 * </ul>
 * {@code com.mojang.math.class_7833} / {@code com.mojang.math.class_4590} 不在重映射范围内，保持原名。
 *
 * <p>未实现项：无。上游唯一一处「不是本类成员」的调用是 {@code class_4590#applyOrigin(Vector3f)}，
 * 它由 Forge 的 {@code net.minecraftforge.common.extensions.IForgeTransformation} 默认方法提供，
 * 并非 {@code com.mojang.math.class_4590} 自身的方法（vanilla 类里没有这个方法）。本仓尚无该补丁接口，
 * 所以在唯一调用点（{@link Deserializer#deserialize}）内联了同一份算式的等价实现，行为与上游一致。
 *
 * <p>编译期依赖说明：{@code com.mojang.math} 不在 {@code libs/minecraft-1.20.1-intermediary.jar} 里
 * （那份索引 jar 只含 {@code net/minecraft/**} 与部分 {@code com/mojang/blaze3d}），需要一个含客户端库类的
 * 编译期 jar；运行期由版本 json 的客户端 jar 提供。
 */
public final class TransformationHelper
{
    public static Quaternionf quatFromXYZ(Vector3f xyz, boolean degrees)
    {
        return quatFromXYZ(xyz.x, xyz.y, xyz.z, degrees);
    }

    public static Quaternionf quatFromXYZ(float[] xyz, boolean degrees)
    {
        return quatFromXYZ(xyz[0], xyz[1], xyz[2], degrees);
    }

    public static Quaternionf quatFromXYZ(float x, float y, float z, boolean degrees)
    {
        float conversionFactor = degrees ? (float) Math.PI / 180 : 1;
        return new Quaternionf().rotationXYZ(x * conversionFactor, y * conversionFactor, z * conversionFactor);
    }

    public static Quaternionf makeQuaternion(float[] values)
    {
        return new Quaternionf(values[0], values[1], values[2], values[3]);
    }

    public static Vector3f lerp(Vector3f from, Vector3f to, float progress)
    {
        Vector3f res = new Vector3f(from);
        res.lerp(to, progress);
        return res;
    }

    private static final double THRESHOLD = 0.9995;
    public static Quaternionf slerp(Quaternionfc v0, Quaternionfc v1, float t)
    {
        // From https://en.wikipedia.org/w/index.php?title=Slerp&oldid=928959428
        // License: CC BY-SA 3.0 https://creativecommons.org/licenses/by-sa/3.0/

        // Compute the cosine of the angle between the two vectors.
        // If the dot product is negative, slerp won't take
        // the shorter path. Note that v1 and -v1 are equivalent when
        // the negation is applied to all four components. Fix by
        // reversing one quaternion.
        float dot = v0.x() * v1.x() + v0.y() * v1.y() + v0.z() * v1.z() + v0.w() * v1.w();
        if (dot < 0.0f) {
            v1 = new Quaternionf(-v1.x(), -v1.y(), -v1.z(), -v1.w());
            dot = -dot;
        }

        // If the inputs are too close for comfort, linearly interpolate
        // and normalize the result.
        if (dot > THRESHOLD) {
            float x = class_3532.method_16439(t, v0.x(), v1.x());
            float y = class_3532.method_16439(t, v0.y(), v1.y());
            float z = class_3532.method_16439(t, v0.z(), v1.z());
            float w = class_3532.method_16439(t, v0.w(), v1.w());
            return new Quaternionf(x,y,z,w);
        }

        // Since dot is in range [0, DOT_THRESHOLD], acos is safe
        float angle01 = (float)Math.acos(dot);
        float angle0t = angle01*t;
        float sin0t = class_3532.method_15374(angle0t);
        float sin01 = class_3532.method_15374(angle01);
        float sin1t = class_3532.method_15374(angle01 - angle0t);

        float s1 = sin0t / sin01;
        float s0 = sin1t / sin01;

        return new Quaternionf(
                s0 * v0.x() + s1 * v1.x(),
                s0 * v0.y() + s1 * v1.y(),
                s0 * v0.z() + s1 * v1.z(),
                s0 * v0.w() + s1 * v1.w()
        );
    }

    public static class_4590 slerp(class_4590 one, class_4590 that, float progress)
    {
        return new class_4590(
            lerp(one.method_35865(), that.method_35865(), progress),
            slerp(one.method_22937(), that.method_22937(), progress),
            lerp(one.method_35866(), that.method_35866(), progress),
            slerp(one.method_35867(), that.method_35867(), progress)
        );
    }

    public static boolean epsilonEquals(Vector4f v1, Vector4f v2, float epsilon)
    {
        return class_3532.method_15379(v1.x()-v2.x()) < epsilon &&
               class_3532.method_15379(v1.y()-v2.y()) < epsilon &&
               class_3532.method_15379(v1.z()-v2.z()) < epsilon &&
               class_3532.method_15379(v1.w()-v2.w()) < epsilon;
    }

    public static class Deserializer implements JsonDeserializer<class_4590>
    {
        @Override
        public class_4590 deserialize(JsonElement json, Type typeOfT, JsonDeserializationContext context) throws JsonParseException
        {
            if (json.isJsonPrimitive() && json.getAsJsonPrimitive().isString())
            {
                String transform = json.getAsString();
                if(transform.equals("identity"))
                {
                    return class_4590.method_22931();
                }
                else
                {
                    throw new JsonParseException("TRSR: unknown default string: " + transform);
                }
            }
            if (json.isJsonArray())
            {
                // direct matrix array
                return new class_4590(parseMatrix(json));
            }
            if (!json.isJsonObject()) throw new JsonParseException("TRSR: expected array or object, got: " + json);
            JsonObject obj = json.getAsJsonObject();
            class_4590 ret;
            if (obj.has("matrix"))
            {
                // matrix as a sole key
                ret = new class_4590(parseMatrix(obj.get("matrix")));
                if (obj.entrySet().size() > 1)
                {
                    throw new JsonParseException("TRSR: can't combine matrix and other keys");
                }
                return ret;
            }
            Vector3f translation = null;
            Quaternionf leftRot = null;
            Vector3f scale = null;
            Quaternionf rightRot = null;
            // TODO: Default origin is opposing corner, due to a mistake.
            // This should probably be replaced with center in future versions.
            Vector3f origin = TransformOrigin.OPPOSING_CORNER.getVector(); // TODO: Changing this to ORIGIN_CENTER breaks models, function content needs changing too -C
            Set<String> elements = new HashSet<>(obj.keySet());
            if (obj.has("translation"))
            {
                translation = new Vector3f(parseFloatArray(obj.get("translation"), 3, "Translation"));
                elements.remove("translation");
            }
            if (obj.has("rotation"))
            {
                leftRot = parseRotation(obj.get("rotation"));
                elements.remove("rotation");
            }
            else if (obj.has("left_rotation"))
            {
                leftRot = parseRotation(obj.get("left_rotation"));
                elements.remove("left_rotation");
            }
            if (obj.has("scale"))
            {
                if(!obj.get("scale").isJsonArray())
                {
                    try
                    {
                        float s = obj.get("scale").getAsNumber().floatValue();
                        scale = new Vector3f(s, s, s);
                    }
                    catch (ClassCastException ex)
                    {
                        throw new JsonParseException("TRSR scale: expected number or array, got: " + obj.get("scale"));
                    }
                }
                else
                {
                    scale = new Vector3f(parseFloatArray(obj.get("scale"), 3, "Scale"));
                }
                elements.remove("scale");
            }
            if (obj.has("right_rotation"))
            {
                rightRot = parseRotation(obj.get("right_rotation"));
                elements.remove("right_rotation");
            }
            else if (obj.has("post-rotation"))
            {
                rightRot = parseRotation(obj.get("post-rotation"));
                elements.remove("post-rotation");
            }
            if (obj.has("origin"))
            {
                origin = parseOrigin(obj);
                elements.remove("origin");
            }
            if (!elements.isEmpty()) throw new JsonParseException("TRSR: can either have single 'matrix' key, or a combination of 'translation', 'rotation' OR 'left_rotation', 'scale', 'post-rotation' (legacy) OR 'right_rotation', 'origin'. Found: " + String.join(", ", elements));

            class_4590 matrix = new class_4590(translation, leftRot, scale, rightRot);
            // 上游此处是 matrix.applyOrigin(new Vector3f(origin))。applyOrigin 是 Forge 在
            // IForgeTransformation 里加的默认方法，不是 com.mojang.math.class_4590 自身的方法，
            // 本仓没有那份补丁接口，故内联同一算式（写法逐行取自 IForgeTransformation#applyOrigin）。
            if (matrix.equals(class_4590.method_22931())) return class_4590.method_22931();
            Matrix4f applyTo = matrix.method_22936();
            Matrix4f originTranslation = new Matrix4f().translation(origin.x(), origin.y(), origin.z());
            originTranslation.mul(applyTo, applyTo);
            originTranslation.translation(-origin.x(), -origin.y(), -origin.z());
            applyTo.mul(originTranslation);
            return new class_4590(applyTo);
        }

        private static Vector3f parseOrigin(JsonObject obj) {
            Vector3f origin = null;

            // Two types supported: string ("center", "corner", "opposing-corner") and array ([x, y, z])
            JsonElement originElement = obj.get("origin");
            if (originElement.isJsonArray())
            {
                origin = new Vector3f(parseFloatArray(originElement, 3, "Origin"));
            }
            else if (originElement.isJsonPrimitive())
            {
                String originString = originElement.getAsString();
                TransformOrigin originEnum = TransformOrigin.fromString(originString);
                if (originEnum == null)
                {
                    throw new JsonParseException("Origin: expected one of 'center', 'corner', 'opposing-corner'");
                }
                origin = originEnum.getVector();
            }
            else
            {
                throw new JsonParseException("Origin: expected an array or one of 'center', 'corner', 'opposing-corner'");
            }
            return origin;
        }

        public static Matrix4f parseMatrix(JsonElement e)
        {
            if (!e.isJsonArray()) throw new JsonParseException("Matrix: expected an array, got: " + e);
            JsonArray m = e.getAsJsonArray();
            if (m.size() != 3) throw new JsonParseException("Matrix: expected an array of length 3, got: " + m.size());
            Matrix4f matrix = new Matrix4f();
            for (int rowIdx = 0; rowIdx < 3; rowIdx++)
            {
                if (!m.get(rowIdx).isJsonArray()) throw new JsonParseException("Matrix row: expected an array, got: " + m.get(rowIdx));
                JsonArray r = m.get(rowIdx).getAsJsonArray();
                if (r.size() != 4) throw new JsonParseException("Matrix row: expected an array of length 4, got: " + r.size());
                for (int columnIdx = 0; columnIdx < 4; columnIdx++)
                {
                    try
                    {
                        matrix.set(columnIdx, rowIdx, r.get(columnIdx).getAsNumber().floatValue());
                    }
                    catch (ClassCastException ex)
                    {
                        throw new JsonParseException("Matrix element: expected number, got: " + r.get(columnIdx));
                    }
                }
            }
            // JOML's unsafe matrix component setter does not recalculate these properties, so the matrix would stay marked as identity
            matrix.determineProperties();
            return matrix;
        }

        public static float[] parseFloatArray(JsonElement e, int length, String prefix)
        {
            if (!e.isJsonArray()) throw new JsonParseException(prefix + ": expected an array, got: " + e);
            JsonArray t = e.getAsJsonArray();
            if (t.size() != length) throw new JsonParseException(prefix + ": expected an array of length " + length + ", got: " + t.size());
            float[] ret = new float[length];
            for (int i = 0; i < length; i++)
            {
                try
                {
                    ret[i] = t.get(i).getAsNumber().floatValue();
                }
                catch (ClassCastException ex)
                {
                    throw new JsonParseException(prefix + " element: expected number, got: " + t.get(i));
                }
            }
            return ret;
        }

        public static Quaternionf parseAxisRotation(JsonElement e)
        {
            if (!e.isJsonObject()) throw new JsonParseException("class_7833 rotation: object expected, got: " + e);
            JsonObject obj  = e.getAsJsonObject();
            if (obj.entrySet().size() != 1) throw new JsonParseException("class_7833 rotation: expected single axis object, got: " + e);
            Map.Entry<String, JsonElement> entry = obj.entrySet().iterator().next();
            Quaternionf ret;
            try
            {
                if (entry.getKey().equals("x"))
                {
                    ret = class_7833.field_40714.rotationDegrees(entry.getValue().getAsNumber().floatValue());
                }
                else if (entry.getKey().equals("y"))
                {
                    ret = class_7833.field_40716.rotationDegrees(entry.getValue().getAsNumber().floatValue());
                }
                else if (entry.getKey().equals("z"))
                {
                    ret = class_7833.field_40718.rotationDegrees(entry.getValue().getAsNumber().floatValue());
                }
                else throw new JsonParseException("class_7833 rotation: expected single axis key, got: " + entry.getKey());
            }
            catch(ClassCastException ex)
            {
                throw new JsonParseException("class_7833 rotation value: expected number, got: " + entry.getValue());
            }
            return ret;
        }

        public static Quaternionf parseRotation(JsonElement e)
        {
            if (e.isJsonArray())
            {
                if (e.getAsJsonArray().get(0).isJsonObject())
                {
                    Quaternionf ret = new Quaternionf();
                    for (JsonElement a : e.getAsJsonArray())
                    {
                        ret.mul(parseAxisRotation(a));
                    }
                    return ret;
                }
                else if (e.isJsonArray())
                {
                    JsonArray array = e.getAsJsonArray();
                    if (array.size() == 3) //Vanilla rotation
                        return quatFromXYZ(parseFloatArray(e, 3, "Rotation"), true);
                    else // quaternion
                        return makeQuaternion(parseFloatArray(e, 4, "Rotation"));
                }
                else throw new JsonParseException("Rotation: expected array or object, got: " + e);
            }
            else if (e.isJsonObject())
            {
                return parseAxisRotation(e);
            }
            else throw new JsonParseException("Rotation: expected array or object, got: " + e);
        }
    }

    public enum TransformOrigin implements class_3542
    {
        CENTER(new Vector3f(.5f, .5f, .5f), "center"),
        CORNER(new Vector3f(), "corner"),
        OPPOSING_CORNER(new Vector3f(1, 1, 1), "opposing-corner");

        private final Vector3f vec;
        private final String name;

        TransformOrigin(Vector3f vec, String name)
        {
            this.vec = vec;
            this.name = name;
        }

        public Vector3f getVector()
        {
            return vec;
        }

        @Override
        public String method_15434()
        {
            return name;
        }

        public static TransformOrigin fromString(String originName)
        {
            if (CENTER.method_15434().equals(originName))
            {
                return CENTER;
            }
            if (CORNER.method_15434().equals(originName))
            {
                return CORNER;
            }
            if (OPPOSING_CORNER.method_15434().equals(originName))
            {
                return OPPOSING_CORNER;
            }
            return null;
        }
    }
}
