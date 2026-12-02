package net.minecraftforge.registries;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * 垫片公开面的机器判据：{@code ForgeRegistries} 声明的字段集必须**恰好是上游字段集减白名单、加额外名单**。
 *
 * <p>上游客体：{@code forge-1.20.1-47.4.28-universal.jar}，sha256
 * {@code 9a6e4341cb5fc92ac6efdea4a9bc7e83cdec75c0f996f9af376c58af7ea7bf97}，字段名与类型取自
 * {@code javap -p -s}（44 个字段）。
 *
 * <p><b>键是「名字 + 类型」</b>，与 {@code CapabilitySurfaceTest} 同一个形状：只按名字判会把
 * 「同名不同类型」当成同一件事，等于判据上留个洞。
 *
 * <p>两个方向都要判：
 * <ul>
 *   <li><b>多出来</b>：我们声明了上游没有的字段。模组是照 Forge 的 API 编译的，上游没有的字段模组字节码
 *       不可能引用，所以「多一个入口」不成立——它只是把垫片公开面和上游拉开，而这条对齐是我们唯一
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

    private static final String REGISTRY = ":net.minecraftforge.registries.IForgeRegistry";
    private static final String SUPPLIER = ":java.util.function.Supplier";

    /**
     * 上游 37 个 {@code public static final} 字段，按**擦除后的类型**分两族：
     * 31 个 {@code IForgeRegistry<...>} 与 7 个 {@code Supplier<IForgeRegistry<...>>}。
     *
     * <p>判据来源是 sha 钉死的那份 jar 上 `javap -p` 的原文（不是印象）：上游**没有任何**
     * {@code DEFERRED_*} 字段——此前白名单里那 7 个 {@code DEFERRED_*} 名字在上游一次都没出现过，
     * 它们只是「我们以为上游该有」的名字，凭印象写进来、又因为白名单从没跟 jar 对过而一直躺着。
     */
    private static final Set<String> UPSTREAM_REGISTRY_FIELDS = withType(REGISTRY,
            "ACTIVITIES ATTRIBUTES BIOMES BLOCKS BLOCK_ENTITY_TYPES BLOCK_STATE_PROVIDER_TYPES"
                    + " CHUNK_STATUS COMMAND_ARGUMENT_TYPES ENCHANTMENTS ENTITY_TYPES FEATURES FLUIDS"
                    + " FOLIAGE_PLACER_TYPES ITEMS MEMORY_MODULE_TYPES MENU_TYPES MOB_EFFECTS"
                    + " PAINTING_VARIANTS PARTICLE_TYPES POI_TYPES POTIONS RECIPE_SERIALIZERS"
                    + " RECIPE_TYPES SCHEDULES SENSOR_TYPES SOUND_EVENTS STAT_TYPES"
                    + " TREE_DECORATOR_TYPES VILLAGER_PROFESSIONS WORLD_CARVERS");

    /** 上游这 7 个是 {@code Supplier<IForgeRegistry<...>>}（迟建：注册表在 {@code init()} 里才建出来）。 */
    private static final Set<String> UPSTREAM_SUPPLIER_FIELDS = withType(SUPPLIER,
            "BIOME_MODIFIER_SERIALIZERS DISPLAY_CONTEXTS ENTITY_DATA_SERIALIZERS"
                    + " FLUID_TYPES GLOBAL_LOOT_MODIFIER_SERIALIZERS HOLDER_SET_TYPES"
                    + " STRUCTURE_MODIFIER_SERIALIZERS");

    private static final Set<String> UPSTREAM_FIELDS =
            union(UPSTREAM_REGISTRY_FIELDS, UPSTREAM_SUPPLIER_FIELDS);

    /**
     * 已知缺口：上游确有、我们还没有的 7 条，全部来自同一个能力缺口。
     *
     * <p>缺什么：这 7 个字段在上游是 {@code Supplier<IForgeRegistry<...>>}，它们在 {@code ForgeRegistries.init()}
     * 里由 {@code DeferredRegister.create(ResourceKey, "forge")} 建出来；而我们的 {@code DeferredRegister}
     * 只有 {@code create(IForgeRegistry, String)} 一种构造形态，造不出这种「先给键、后建表」的注册表。
     *
     * <p>为什么现在不补：声明成 {@code Supplier} 而背后没有真注册表，等于把链接期的 {@code NoSuchFieldError}
     * 换成「表永远空」——模组的 {@code BiomeModifier} 会被判成未知类型、世界生成静默丢失，后者更糟。
     * 这一族落地（{@code DeferredRegister.create(ResourceKey, ns)}）之后，这 7 条全部移出。
     */
    private static final Set<String> KNOWN_ABSENT = UPSTREAM_SUPPLIER_FIELDS;

    @Test
    void declaredFieldsAreSubsetOfUpstream() {
        Set<String> extra = difference(declaredFields(), union(UPSTREAM_FIELDS, KNOWN_ABSENT));
        assertEquals(Set.of(), extra,
                "ForgeRegistries 声明了上游 " + UPSTREAM_JAR + " 没有的字段：" + extra
                        + "。模组按上游 API 编译，不会引用这些名字；垫片公开面必须与上游一致。");
    }

    @Test
    void everyGapIsNamedInTheWhitelist() {
        assertEquals(Set.of(), whitelistMismatch(KNOWN_ABSENT),
                "缺口与白名单不一致（白名单 " + KNOWN_ABSENT.size() + " 条，实际缺 "
                        + difference(UPSTREAM_FIELDS, declaredFields()).size() + " 条）："
                        + "既不许有没点名的缺口（等于悄悄删掉上游字段），也不许留下已经补上的白名单条目。"
                        + "依据：" + UPSTREAM_JAR);
    }

    /**
     * 反向判据：白名单里塞一个**我们其实已经声明**的成员，上面那条必须红。
     *
     * <p>没有这一条，「白名单是对的」这件事就只靠「看起来对」：删掉过期条目之后没人能证明
     * 「过期条目会被抓到」。这里的输入正是这次删掉的那一族的形状——上游有、我们也有，却还被写在白名单里。
     */
    @Test
    void whitelistEntryWeAlreadyDeclareIsCaught() {
        Set<String> stale = new TreeSet<>(KNOWN_ABSENT);
        stale.add("ITEMS" + REGISTRY);
        assertEquals(Set.of("ITEMS" + REGISTRY), whitelistMismatch(stale),
                "白名单里装着我们已声明的成员时，这条判据必须红");
        assertEquals(Set.of(), whitelistMismatch(KNOWN_ABSENT), "当前白名单必须是准的，否则本用例没有意义");
    }

    /** 白名单与实际缺口对不上的部分（两个方向）：没点名的缺口 + 已经不缺的条目。 */
    private static Set<String> whitelistMismatch(Set<String> whitelist) {
        Set<String> missing = difference(UPSTREAM_FIELDS, declaredFields());
        Set<String> unnamed = difference(missing, whitelist);
        Set<String> stale = difference(whitelist, missing);
        return union(unnamed, stale);
    }

    @Test
    void whitelistOnlyNamesUpstreamFields() {
        assertEquals(Set.of(), difference(KNOWN_ABSENT, UPSTREAM_FIELDS),
                "白名单里出现了上游根本没有的名字");
    }

    /** 只看我们自己声明的静态字段，键为「名字 + 擦除后的类型」（与 CapabilitySurfaceTest 同一形状）。 */
    private static Set<String> declaredFields() {
        Set<String> declared = new TreeSet<>();
        for (Field field : ForgeRegistries.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())) {
                declared.add(field.getName() + ":" + field.getType().getName());
            }
        }
        return declared;
    }

    private static Set<String> withType(String suffix, String spaceSeparated) {
        Set<String> keys = new TreeSet<>();
        for (String name : spaceSeparated.trim().split("\\s+")) {
            if (!name.isEmpty()) {
                keys.add(name + suffix);
            }
        }
        return keys;
    }

    private static Set<String> union(Set<String> left, Set<String> right) {
        Set<String> both = new TreeSet<>(left);
        both.addAll(right);
        return both;
    }

    private static Set<String> difference(Set<String> left, Set<String> right) {
        Set<String> only = new TreeSet<>(left);
        only.removeAll(right);
        return only;
    }
}
