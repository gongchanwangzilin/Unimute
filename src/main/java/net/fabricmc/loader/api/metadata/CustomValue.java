package net.fabricmc.loader.api.metadata;

/**
 * 上游 {@code fabric-loader 0.20.1} 的 {@code CustomValue}：{@code fabric.mod.json} 里
 * {@code custom} 段的一格值。
 *
 * <p>嵌套类型（{@code CvObject}/{@code CvArray}/{@code CvType}）与上游同名同位置，
 * 因为模组字节码里的描述符写的就是这几个名字。
 */
public interface CustomValue {

    CvType getType();

    CvObject getAsObject();

    CvArray getAsArray();

    String getAsString();

    Number getAsNumber();

    boolean getAsBoolean();

    /** 对象形态：{@code size}/{@code containsKey}/{@code get}，顺序不保证（上游也没保证）。 */
    interface CvObject {

        int size();

        boolean containsKey(String key);

        CustomValue get(String key);
    }

    /** 数组形态：按索引取。 */
    interface CvArray {

        int size();

        CustomValue get(int index);
    }

    /** 值的六种类型，名字与上游一致（模组按它 switch）。 */
    enum CvType {
        OBJECT,
        ARRAY,
        STRING,
        NUMBER,
        BOOLEAN,
        NULL
    }
}
