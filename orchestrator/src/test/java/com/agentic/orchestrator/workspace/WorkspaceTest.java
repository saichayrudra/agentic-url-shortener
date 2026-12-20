package com.agentic.orchestrator.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class WorkspaceTest {

    @TempDir
    Path tmp;

    Workspace ws;

    @BeforeEach
    void setUp() throws Exception {
        Path src = tmp.resolve("src-project");
        Files.createDirectories(src.resolve("a"));
        Files.createDirectories(src.resolve("target"));
        Files.writeString(src.resolve("a/One.java"), "class One { int x = 1; }");
        Files.writeString(src.resolve("target/junk.class"), "junk");
        ws = Workspace.create(src, tmp.resolve("ws"));
    }

    @Test
    void copiesSourceWithoutBuildOutput() {
        assertThat(ws.listFiles()).contains("a/One.java", ".gitignore").doesNotContain("target/junk.class");
    }

    @Test
    void appliesEditsAndCommits() {
        List<String> changed = ws.apply(List.of(
                FileEdit.edit("a/One.java", "int x = 1;", "int x = 2;"),
                FileEdit.create("a/Two.java", "class Two {}")));
        assertThat(changed).containsExactly("a/One.java", "a/Two.java");
        assertThat(ws.read("a/One.java")).contains("x = 2");
        assertThat(ws.commit("change")).isNotNull();
    }

    @Test
    void failedEditLeavesWorkspaceUntouched() {
        assertThatThrownBy(() -> ws.apply(List.of(
                FileEdit.create("a/Two.java", "class Two {}"),
                FileEdit.edit("a/One.java", "not there", "x"))))
                .isInstanceOf(PatchConflictException.class).hasMessageContaining("not found");
        assertThat(ws.exists("a/Two.java")).isFalse();
        assertThat(ws.commit("nothing")).isNull();
    }

    @Test
    void ambiguousFindIsRejected() {
        ws.writeString("a/Dup.java", "x x");
        assertThatThrownBy(() -> ws.apply(List.of(FileEdit.edit("a/Dup.java", "x", "y"))))
                .hasMessageContaining("more than once");
    }

    @Test
    void pathsCannotEscapeTheWorkspace() {
        assertThatThrownBy(() -> ws.apply(List.of(FileEdit.create("../evil.txt", "x"))))
                .isInstanceOf(PatchConflictException.class);
        assertThatThrownBy(() -> ws.apply(List.of(FileEdit.create(".git/hooks/pre-commit", "x"))))
                .isInstanceOf(PatchConflictException.class);
    }

    @Test
    void revertUndoesExactlyOneCommit() {
        ws.apply(List.of(FileEdit.create("a/Two.java", "class Two {}")));
        String first = ws.commit("first");
        ws.apply(List.of(FileEdit.create("a/Three.java", "class Three {}")));
        ws.commit("second");
        ws.revert(first, "rollback first");
        assertThat(ws.exists("a/Two.java")).isFalse();
        assertThat(ws.exists("a/Three.java")).isTrue();
    }
}
