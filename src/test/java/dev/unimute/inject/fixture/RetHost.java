package dev.unimute.inject.fixture;

/** {@code @At("RETURN")} 用例的宿主：四个非 void 方法与一个 void 方法，返回值都是可校验的具体值。 */
public final class RetHost {

    private RetHost() {}

    public static boolean flag() {
        return true;
    }

    public static long big() {
        return 1234567890123L;
    }

    public static double ratio() {
        return 2.5D;
    }

    public static String label() {
        return "original";
    }

    public static void nothing() {}

    public static boolean forbidden() {
        return true;
    }
}
