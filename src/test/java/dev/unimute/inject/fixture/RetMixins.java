package dev.unimute.inject.fixture;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * {@code @At("RETURN")} 用例的处理器：每个处理器都先把「回调里读到的原返回值」记下来，再尝试替换它。
 *
 * <p>读到的值与宿主真实返回值相等，才说明构造回调时把原返回值压进去了；替换后宿主方法真的返回新值，
 * 才说明 {@code setReturnValue} 的语义落地了。只断「不抛异常」证明不了任何一件事。
 */
@Mixin(RetHost.class)
public final class RetMixins {

    public static boolean seenFlag;
    public static long seenLong;
    public static double seenDouble;
    public static String seenLabel;
    public static boolean voidSawCallbackInfo;

    private RetMixins() {}

    @Inject(method = "flag()Z", at = @At("RETURN"), cancellable = true)
    private static void onFlag(CallbackInfoReturnable<Boolean> ci) {
        seenFlag = ci.getReturnValueZ();
        ci.setReturnValue(Boolean.FALSE);
    }

    @Inject(method = "big()J", at = @At("RETURN"), cancellable = true)
    private static void onBig(CallbackInfoReturnable<Long> ci) {
        seenLong = ci.getReturnValueJ();
        ci.setReturnValue(Long.valueOf(7L));
    }

    @Inject(method = "ratio()D", at = @At("RETURN"), cancellable = true)
    private static void onRatio(CallbackInfoReturnable<Double> ci) {
        seenDouble = ci.getReturnValueD();
        ci.setReturnValue(Double.valueOf(9.5D));
    }

    @Inject(method = "label()Ljava/lang/String;", at = @At("RETURN"), cancellable = true)
    private static void onLabel(CallbackInfoReturnable<String> ci) {
        seenLabel = ci.getReturnValue();
        ci.setReturnValue("replaced");
    }

    @Inject(method = "nothing()V", at = @At("RETURN"))
    private static void onNothing(CallbackInfo ci) {
        voidSawCallbackInfo = true;
    }

    @Inject(method = "forbidden()Z", at = @At("RETURN"))
    private static void onForbidden(CallbackInfoReturnable<Boolean> ci) {
        ci.setReturnValue(Boolean.FALSE);
    }
}
