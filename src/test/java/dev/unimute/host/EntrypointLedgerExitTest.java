package dev.unimute.host;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * 入口点台账必须走到调用方给的那个出口，不许在装配点写死 {@code System.out}。
 *
 * <p>为什么这条重要：换流的调用方（夹具收行、界面重定向、启动器自己的日志通道）拿不到台账时，
 * 「我们的入口点真的执行了」这条唯一证据就断在半路——而它断掉的表现与「模组没有入口点」一模一样。
 */
class EntrypointLedgerExitTest {

    @Test
    void deferredLedgerGoesToTheSuppliedConsumer() {
        List<String> lines = new ArrayList<>();
        PendingEntrypoints pending = HostRunner.deferEntrypoints(
                List.of(), Map.of(), new EntrypointInvoker(new NoArguments()), lines::add);

        assertTrue(pending.executed().isEmpty(), "没有模组就没有执行记录");
        assertTrue(
                lines.stream().anyMatch(line -> line.contains("deferred pending=")),
                "登记行必须落进调用方给的出口（实际写法是 `entrypoints deferred pending=N`，断言只看那一段）: " + lines);
    }

    /** 一个不提供任何实参类型的来源：这条用例只用空模组列表，取参路径不会被走到。 */
    private static final class NoArguments implements EntrypointArgumentProvider {

        @Override
        public Set<String> suppliedTypes() {
            return Set.of();
        }

        @Override
        public Object[] argumentsFor(String ownerClass, String descriptor) {
            throw new IllegalStateException("这条用例不该取任何实参");
        }
    }
}
