package dev.unimute.failure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * 缺口码表的两个读法必须指同一个桶。
 *
 * <p>{@link RefusalTally} 按码归统计桶，判据是 {@link CapabilityGapCodes}；两处各有一份判断时，
 * 同一个码可以在一边算缺口、在另一边算缺陷——报表与屏幕各说一套而两边都「正确」。
 * 这条用例逐码走一遍登记表，把两个读法拉在一起：登记为缺口的码，桶必须是 CAPABILITY_GAP。
 *
 * <p>反方向那条同样必要：没登记的码不许落进缺口桶，否则未来的缺陷会被提前记成我们的债。
 */
class CapabilityGapOwnershipTest {

    @Test
    void everyGapCodeIsCountedInTheCapabilityGapBucket() {
        List<String> disagreements = new ArrayList<>();
        for (String code : CapabilityGapCodes.all()) {
            RefusalTally.Bucket bucket = RefusalTally.bucketOf(refusal(code));
            if (bucket != RefusalTally.Bucket.CAPABILITY_GAP) {
                disagreements.add(code + " 的统计桶是 " + bucket + "，不是 CAPABILITY_GAP");
            }
        }
        assertEquals(List.of(), disagreements, "缺口码必须在统计桶里记成我们的债");
    }

    @Test
    void aCodeOutsideTheGapTableDoesNotFallIntoTheGapBucket() {
        String unregistered = "MIXIN_TARGET_FUTURE_CODE";
        assertFalse(CapabilityGapCodes.isCapabilityGap(unregistered), "这个码本来就不在缺口表里");
        assertNotEquals(
                RefusalTally.Bucket.CAPABILITY_GAP,
                RefusalTally.bucketOf(refusal(unregistered)),
                "没登记的码落进缺口桶，等于把未来的缺陷提前记成我们的债");
        assertNotEquals(
                RefusalTally.Bucket.CAPABILITY_GAP,
                RefusalTally.bucketOf(refusal(FailureClassifier.CODE_ATTRIBUTION_UNPROVEN)),
                "归因未证是「我们判不出来」，不是「我们还没实现」");
    }

    private static LoadRefusal refusal(String code) {
        return new LoadRefusal(
                code,
                "probe",
                "CLS-004",
                "缺口码表的桶与标签归属自证：同一个码不许两处说法不同",
                new Attribution.LoaderInternal("host", "缺口码表与桶归属必须一致", true),
                false);
    }
}
