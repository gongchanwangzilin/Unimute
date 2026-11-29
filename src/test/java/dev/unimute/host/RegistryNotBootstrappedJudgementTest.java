package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 「入口点执行的前提条件不满足时归加载器缺陷」这条判据的产出点。
 *
 * <p>登记了码就要有产出点，否则它与注释没有区别：这里钉住两件事——原版引导守卫
 * （{@code IllegalStateException: Not bootstrapped}）必须被认出来（直接抛、被 {@code ExceptionInInitializerError}
 * 包一层、被更深的两层包住都要认），而模组自己抛的 {@code IllegalStateException} 不许被误认。
 */
class RegistryNotBootstrappedJudgementTest {

    private static final String GUARD = "Not bootstrapped";

    @Test
    void recognisesTheVanillaBootstrapGuard() {
        assertTrue(EntrypointInvoker.notBootstrapped(new IllegalStateException(GUARD)));
    }

    @Test
    void recognisesTheGuardWrappedInAClassInitialisationFailure() {
        Throwable wrapped = new ExceptionInInitializerError(new IllegalStateException(GUARD));
        assertTrue(EntrypointInvoker.notBootstrapped(wrapped));
    }

    @Test
    void recognisesTheGuardTwoLevelsDeep() {
        Throwable deep = new RuntimeException("入口点失败", new ExceptionInInitializerError(new IllegalStateException(GUARD)));
        assertTrue(EntrypointInvoker.notBootstrapped(deep));
    }

    @Test
    void doesNotClaimAModExceptionThatMerelySaysIllegalState() {
        assertFalse(EntrypointInvoker.notBootstrapped(new IllegalStateException("mod 自己的状态错误")));
    }

    @Test
    void doesNotClaimOtherExceptionsOrNothingAtAll() {
        assertFalse(EntrypointInvoker.notBootstrapped(new IllegalArgumentException(GUARD)));
        assertFalse(EntrypointInvoker.notBootstrapped(null));
    }

    /** 码与桶都要固定：归加载器缺陷，不许落到模组缺陷。 */
    @Test
    void theCodeLivesOnTheLoaderSide() {
        assertEquals("REGISTRY_NOT_BOOTSTRAPPED", HostFailure.REGISTRY_NOT_BOOTSTRAPPED);
    }
}
