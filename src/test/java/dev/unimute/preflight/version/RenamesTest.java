package dev.unimute.preflight.version;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 改名候选：两档证据、一对一、方向固定、候选不唯一就不判。
 *
 * <p>每一条用例的唯一变量都是**表**——判定代码只有一份，改的只是两张表里有什么。
 */
class RenamesTest {

    @TempDir
    Path temp;

    private static List<TestTables.Row> base() {
        return List.of(
                TestTables.Row.type("net/minecraft/class_OLD"),
                TestTables.Row.method("net/minecraft/class_OLD", "method_1", "()V", 9),
                TestTables.Row.method("net/minecraft/class_OLD", "method_2", "(I)V", 9),
                TestTables.Row.method("net/minecraft/class_OLD", "method_3", "(J)Z", 9),
                TestTables.Row.method("net/minecraft/class_OLD", "method_4", "(Ljava/lang/String;)V", 9),
                TestTables.Row.type("net/minecraft/stays/class_SAME"));
    }

    private SymbolTable table(Path directory, String version, List<TestTables.Row> rows) throws IOException {
        Path root = TestTables.single(directory, version, rows, "net/minecraft/");
        return VersionTables.load(root).table(version, "intermediary").table();
    }

    @Test
    void aRelocatedClassIsOneCandidateWithThePackageAsEvidence() throws IOException {
        SymbolTable before = table(temp.resolve("a"), "1.20.1", base());
        SymbolTable after = table(temp.resolve("b"), "1.21.1", List.of(
                TestTables.Row.type("net/minecraft/moved/class_OLD"),
                TestTables.Row.method("net/minecraft/moved/class_OLD", "method_9", "()V", 9),
                TestTables.Row.type("net/minecraft/stays/class_SAME")));

        List<Renames.Candidate> candidates = Renames.between(before, after);

        assertEquals(1, candidates.size());
        assertEquals("net/minecraft/class_OLD", candidates.get(0).from());
        assertEquals("net/minecraft/moved/class_OLD", candidates.get(0).to());
        assertEquals(Renames.Evidence.MOVED_SIMPLE_NAME, candidates.get(0).evidence());
        assertTrue(Renames.proven(candidates.get(0).evidence()));
    }

    @Test
    void aFullyRenamedClassIsMatchedByItsMemberSurface() throws IOException {
        SymbolTable before = table(temp.resolve("a"), "1.20.1", base());
        SymbolTable after = table(temp.resolve("b"), "1.21.1", List.of(
                TestTables.Row.type("net/minecraft/class_NEW"),
                TestTables.Row.method("net/minecraft/class_NEW", "method_11", "()V", 9),
                TestTables.Row.method("net/minecraft/class_NEW", "method_12", "(I)V", 9),
                TestTables.Row.method("net/minecraft/class_NEW", "method_13", "(J)Z", 9),
                TestTables.Row.method("net/minecraft/class_NEW", "method_14", "(Ljava/lang/String;)V", 9),
                TestTables.Row.type("net/minecraft/stays/class_SAME")));

        List<Renames.Candidate> candidates = Renames.between(before, after);

        assertEquals(1, candidates.size());
        assertEquals("net/minecraft/class_NEW", candidates.get(0).to());
        assertEquals(Renames.Evidence.SAME_MEMBER_SURFACE, candidates.get(0).evidence());
    }

    @Test
    void twoCandidatesLeaveThePairUnprovenInsteadOfPickingOne() throws IOException {
        SymbolTable before = table(temp.resolve("a"), "1.20.1", base());
        SymbolTable after = table(temp.resolve("b"), "1.21.1", List.of(
                TestTables.Row.type("net/minecraft/moved/class_OLD"),
                TestTables.Row.type("net/minecraft/deeper/moved/class_OLD"),
                TestTables.Row.type("net/minecraft/stays/class_SAME")));

        List<Renames.Candidate> candidates = Renames.between(before, after);

        assertEquals(1, candidates.size());
        assertEquals(Renames.Evidence.AMBIGUOUS, candidates.get(0).evidence());
        assertTrue(!Renames.proven(candidates.get(0).evidence()),
                "候选不唯一时不许被当成已证改名");
    }

    @Test
    void aSmallSurfaceIsNotEnoughEvidence() throws IOException {
        List<TestTables.Row> small = List.of(
                TestTables.Row.type("net/minecraft/class_TINY"),
                TestTables.Row.method("net/minecraft/class_TINY", "method_1", "()V", 9));
        SymbolTable before = table(temp.resolve("a"), "1.20.1", small);
        SymbolTable after = table(temp.resolve("b"), "1.21.1", List.of(
                TestTables.Row.type("net/minecraft/class_OTHER"),
                TestTables.Row.method("net/minecraft/class_OTHER", "method_7", "()V", 9)));

        assertTrue(Renames.between(before, after).isEmpty(),
                "成员太少时形状相同不构成证据");
    }

    @Test
    void libraryClassesOutsideMemberCoverageAreNotCandidates() throws IOException {
        List<TestTables.Row> before = List.of(
                TestTables.Row.namesOnly("com/google/common/collect/ImmutableEntry"),
                TestTables.Row.type("net/minecraft/class_OLD"),
                TestTables.Row.method("net/minecraft/class_OLD", "method_1", "()V", 9));
        SymbolTable from = table(temp.resolve("a"), "1.20.1", before);
        SymbolTable to = table(temp.resolve("b"), "1.21.1", List.of(
                TestTables.Row.namesOnly("com/ibm/icu/impl/ImmutableEntry"),
                TestTables.Row.type("net/minecraft/class_OLD"),
                TestTables.Row.method("net/minecraft/class_OLD", "method_1", "()V", 9)));

        assertTrue(Renames.between(from, to).isEmpty(),
                "库类只收了名字，两家不同的库撞上同一个简单名不是改名");
    }

    @Test
    void theRelationHasADirection() throws IOException {
        SymbolTable before = table(temp.resolve("a"), "1.20.1", base());
        SymbolTable after = table(temp.resolve("b"), "1.21.1", List.of(
                TestTables.Row.type("net/minecraft/moved/class_OLD"),
                TestTables.Row.type("net/minecraft/stays/class_SAME")));

        List<Renames.Candidate> forward = Renames.between(before, after);
        List<Renames.Candidate> backward = Renames.between(after, before);

        assertEquals(1, forward.size());
        assertEquals("net/minecraft/class_OLD", forward.get(0).from());
        assertEquals("net/minecraft/moved/class_OLD", backward.get(0).from());
        assertEquals("net/minecraft/class_OLD", backward.get(0).to());
        assertEquals(forward.get(0).evidence(), backward.get(0).evidence());
        assertTrue(!backward.stream().anyMatch(candidate -> candidate.from().equals("net/minecraft/class_OLD")),
                "反方向问的是另一个问题：挪走的那个类在原表里有没有对应的新名字");
    }
}
