package net.minecraftforge.common;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * 植物「长在什么地方」的分类（对标 {@code net.minecraftforge:forge:1.20.1-47.4.28} 里同名类；
 * 七个常量名、{@code get} 的 computeIfAbsent 与名字校验的正则 {@code [^a-z_]} 按 {@code javap -p -c} 对齐）。
 *
 * <p>上游的 {@code get(String)} 是 {@code VALUES.computeIfAbsent(name, …)}——**未知名字会自动登记**，
 * 而登记函数里先拒绝含非法字符的名字（抛 {@link IllegalArgumentException}）。两条都照抄：
 * 折成「查不到给 null」会让模组自定义的植物类型静默变成 {@code null}，再在别处 NPE。
 *
 * <p>七个内建常量与上游同序：{@code plains}、{@code desert}、{@code beach}、{@code cave}、{@code water}、
 * {@code nether}、{@code crop}。
 */
public final class PlantType {

    private static final Pattern INVALID_CHARACTERS = Pattern.compile("[^a-z_]");
    private static final Map<String, PlantType> VALUES = new ConcurrentHashMap<>();

    public static final PlantType PLAINS = get("plains");
    public static final PlantType DESERT = get("desert");
    public static final PlantType BEACH = get("beach");
    public static final PlantType CAVE = get("cave");
    public static final PlantType WATER = get("water");
    public static final PlantType NETHER = get("nether");
    public static final PlantType CROP = get("crop");

    private final String name;

    private PlantType(String name) {
        this.name = name;
    }

    /**
     * 按名字取；第一次见到的名字会被登记下来（同一名字永远是同一实例，模组按 {@code ==} 比它）。
     *
     * @throws IllegalArgumentException 名字里有小写字母与下划线以外的字符
     */
    public static PlantType get(String name) {
        return VALUES.computeIfAbsent(name, key -> {
            if (INVALID_CHARACTERS.matcher(key).find()) {
                throw new IllegalArgumentException("PlantType 名字只允许小写字母与下划线，收到 " + key);
            }
            return new PlantType(key);
        });
    }

    public String getName() {
        return name;
    }
}
