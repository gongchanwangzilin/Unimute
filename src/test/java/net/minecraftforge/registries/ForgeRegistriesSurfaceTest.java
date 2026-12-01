package net.minecraftforge.registries;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * 垫片公开面的机器判据：{@code ForgeRegistries} 声明的字段集必须**恰好是上游字段集减白名单**。
 *
 * <p>上游客体：{@code forge-1.20.1-47.4.28-universal.jar}，sha256
 * {@code 9a6e4341cb5fc92ac6efdea4a9bc7e83cdec75c0f996f9af376c58af7ea7bf97}，
 * 由 {@code javap -p net.minecraftforge.registries.ForgeRegistries} 取出 44 个字段名。
 * 换上游版本时这份表必须连同 sha 一起换——只换名字不换 sha，等于用旧证据证明新事实。
 *
 * <p>两个方向都要判：
 * <ul>
 *   <li><b>多出来</b>：我们声明了上游没有的字段。模组是照 Forge 的 API 编译的，上游没有的字段模组字节码
 *       不可能引用，所以「多一个入口」是不成立的——它只是把垫片公开面和上游拉开，而这条对齐是我们唯一
 *       能用机器审的不变式。</li>
 *   <li><b>少掉的</b>：必须逐条在白名单里点名。白名单为空而仍有缺口，说明有人悄悄删了上游有的字段。</li>
 * </ul>
 *
 * <p>白名单现在只有一族：{@code DeferredRegister} 迟建的 {@code Supplier<IForgeRegistry<...>>} 字段。
 * 它们在 {@code ForgeRegistries.init()} 里由 {@code DeferredRegister.create(ResourceKey, "forge")} 建出来，
 * 而我们的 {@code DeferredRegister} 只有 {@code create(IForgeRegistry, String)} 一种构造形态。
 * 声明成 {@code Supplier} 而背后没有真注册表，等于把链接期的 {@code NoSuchFieldError} 换成「表永远空」——
 * 后者更糟：模组的 {@code BiomeModifier} 会被判成未知类型，世界生成静默丢失。
 * **这一族落地之后，白名单里的名字要全部删掉，缺口应当归零。**
 */
class ForgeRegistriesSurfaceTest {

    private static final String UPSTREAM_JAR =
            "forge-1.20.1-47.4.28-universal.jar sha256=9a6e4341cb5fc92ac6efdea4a9bc7e83cdec75c0f996f9af376c58af7ea7bf97";

    private static final Set<String> UPSTREAM_FIELDS = names(
            "ACTIVITIES ATTRIBUTES BIOMES BIOME_MODIFIER_SERIALIZERS BLOCKS BLOCK_ENTITY_TYPES"
                    + " BLOCK_STATE_PROVIDER_TYPES CHUNK_STATUS COMMAND_ARGUMENT_TYPES"
                    + " DEFERRED_BIOME_MODIFIER_SERIALIZERS DEFERRED_DISPLAY_CONTEXTS"
                    + " DEFERRED_ENTITY_DATA_SERIALIZERS DEFERRED_FLUID_TYPES"
                    + " DEFERRED_GLOBAL_LOOT_MODIFIER_SERIALIZERS DEFERRED_HOLDER_SET_TYPES"
                    + " DEFERRED_STRUCTURE_MODIFIER_SERIALIZERS DISPLAY_CONTEXTS ENCHANTMENTS"
                    + " ENTITY_DATA_SERIALIZERS ENTITY_TYPES FEATURES FLUIDS FLUID_TYPES"
                    + " FOLIAGE_PLACER_TYPES GLOBAL_LOOT_MODIFIER_SERIALIZERS HOLDER_SET_TYPES ITEMS"
                    + " MEMORY_MODULE_TYPES MENU_TYPES MOB_EFFECTS PAINTING_VARIANTS PARTICLE_TYPES"
                    + " POI_TYPES POTIONS RECIPE_SERIALIZERS RECIPE_TYPES SCHEDULES SENSOR_TYPES"
                    + " SOUND_EVENTS STAT_TYPES STRUCTURE_MODIFIER_SERIALIZERS TREE_DECORATOR_TYPES"
                    + " VILLAGER_PROFESSIONS WORLD_CARVERS");

    /** 已知缺口：{@code DeferredRegister.create(ResourceKey, ns)} 落地后应全部移出。 */
    private static final Set<String> KNOWN_ABSENT = names(
            "BIOME_MODIFIER_SERIALIZERS DEFERRED_BIOME_MODIFIER_SERIALIZERS"
                    + " DEFERRED_DISPLAY_CONTEXTS DEFERRED_ENTITY_DATA_SERIALIZERS DEFERRED_FLUID_TYPES"
                    + " DEFERRED_GLOBAL_LOOT_MODIFIER_SERIALIZERS DEFERRED_HOLDER_SET_TYPES"
                    + " DEFERRED_STRUCTURE_MODIFIER_SERIALIZERS DISPLAY_CONTEXTS ENTITY_DATA_SERIALIZERS"
                    + " FLUID_TYPES GLOBAL_LOOT_MODIFIER_SERIALIZERS HOLDER_SET_TYPES"
                    + " STRUCTURE_MODIFIER_SERIALIZERS");

    @Test
    void declaredFieldsAreSubsetOfUpstream() {
        Set<String> extra = new TreeSet<>(declaredFields());
        extra.removeAll(UPSTREAM_FIELDS);
        assertEquals(Set.of(), extra,
                "ForgeRegistries 声明了上游 " + UPSTREAM_JAR + " 没有的字段：" + extra
                        + "。模组按上游 API 编译，不会引用这些名字；垫片公开面必须与上游一致。");
    }

    @Test
    void everyGapIsNamedInTheWhitelist() {
        Set<String> missing = new TreeSet<>(UPSTREAM_FIELDS);
        missing.removeAll(declaredFields());
        assertEquals(new TreeSet<>(KNOWN_ABSENT), missing,
                "缺口与白名单不一致（白名单 " + KNOWN_ABSENT.size() + " 条，实际缺 " + missing.size() + " 条）："
                        + "既不许有没点名的缺口（等于悄悄删掉上游字段），也不许留下已经补上的白名单条目。"
                        + "依据：" + UPSTREAM_JAR);
    }

    @Test
    void whitelistOnlyNamesUpstreamFields() {
        Set<String> unknown = new TreeSet<>(KNOWN_ABSENT);
        unknown.removeAll(UPSTREAM_FIELDS);
        assertTrue(unknown.isEmpty(), "白名单里出现了上游根本没有的名字：" + unknown);
    }

    /** 只看我们自己声明的字段（{@code getDeclaredFields} 不会带进父类），按名字取值不求值。 */
    private static Set<String> declaredFields() {
        Set<String> declared = new TreeSet<>();
        for (Field field : ForgeRegistries.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) {
                declared.add(field.getName());
            }
        }
        return declared;
    }

    private static Set<String> names(String spaceSeparated) {
        return new TreeSet<>(List.of(spaceSeparated.trim().split("\\s+")));
    }
}
