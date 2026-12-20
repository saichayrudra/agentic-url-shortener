package com.agentic.orchestrator.workspace;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Stream;

/**
 * An isolated copy of the target codebase with its own git history. Every applied node gets
 * a commit, so rollback can revert exactly that node's change, and a safe stop can reset to
 * the run's baseline without ever touching the real project.
 */
public class Workspace {

    private static final Set<String> SKIP_DIRS = Set.of("target", "data", ".git", ".idea", "node_modules");

    private final Path root;
    private final Git git;
    /** Serializes edits and builds: agents think in parallel, but the workspace changes one at a time. */
    private final ReentrantLock lock = new ReentrantLock(true);

    private Workspace(Path root) {
        this.root = root.toAbsolutePath().normalize();
        this.git = new Git(this.root);
    }

    public static Workspace create(Path source, Path target) {
        copyTree(source, target);
        Workspace ws = new Workspace(target);
        ws.writeString(".gitignore", "target/\ndata/\n");
        ws.git.run("init", "-q", "-b", "main");
        ws.git.run("add", "-A");
        ws.git.run("commit", "-q", "-m", "baseline: copy of " + source.getFileName());
        ws.git.run("tag", "baseline");
        return ws;
    }

    public static Workspace open(Path root) {
        return new Workspace(root);
    }

    public Path root() {
        return root;
    }

    public ReentrantLock lock() {
        return lock;
    }

    public String head() {
        return git.run("rev-parse", "HEAD");
    }

    /** Applies all edits or none: on any failure the files are restored before rethrowing. */
    public List<String> apply(List<FileEdit> edits) {
        Map<Path, byte[]> before = new LinkedHashMap<>();
        List<String> changed = new ArrayList<>();
        try {
            for (FileEdit edit : edits) {
                Path file = resolveSafe(edit.path());
                before.putIfAbsent(file, Files.exists(file) ? Files.readAllBytes(file) : null);
                switch (edit.op()) {
                    case "create" -> {
                        if (Files.exists(file)) {
                            throw new PatchConflictException(edit.path() + ": create but the file already exists");
                        }
                        write(file, edit.content());
                    }
                    case "replace" -> {
                        if (!Files.exists(file)) {
                            throw new PatchConflictException(edit.path() + ": replace but the file does not exist");
                        }
                        write(file, edit.content());
                    }
                    case "edit" -> {
                        if (!Files.exists(file)) {
                            throw new PatchConflictException(edit.path() + ": edit but the file does not exist");
                        }
                        String text = Files.readString(file, StandardCharsets.UTF_8);
                        if (text.contains("\r\n") && edit.find() != null && !edit.find().contains("\r\n")) {
                            // a file with Windows line endings: match and write in its own style
                            edit = new FileEdit(edit.path(), edit.op(), edit.content(),
                                    edit.find().replace("\n", "\r\n"),
                                    edit.replace() == null ? null : edit.replace().replace("\n", "\r\n"));
                        }
                        int first = edit.find() == null || edit.find().isEmpty() ? -1 : text.indexOf(edit.find());
                        if (first < 0) {
                            throw new PatchConflictException(edit.path() + ": text to replace was not found");
                        }
                        if (text.indexOf(edit.find(), first + 1) >= 0) {
                            throw new PatchConflictException(edit.path() + ": text to replace occurs more than once");
                        }
                        write(file, text.substring(0, first) + edit.replace() + text.substring(first + edit.find().length()));
                    }
                    case "delete" -> {
                        if (!Files.exists(file)) {
                            throw new PatchConflictException(edit.path() + ": delete but the file does not exist");
                        }
                        Files.delete(file);
                    }
                    default -> throw new PatchConflictException(edit.path() + ": unknown op '" + edit.op() + "'");
                }
                if (!changed.contains(edit.path())) {
                    changed.add(edit.path());
                }
            }
            return changed;
        } catch (IOException | RuntimeException e) {
            restore(before);
            if (e instanceof PatchConflictException pce) {
                throw pce;
            }
            throw new PatchConflictException("could not apply edits: " + e.getMessage());
        }
    }

    private void restore(Map<Path, byte[]> before) {
        before.forEach((file, bytes) -> {
            try {
                if (bytes == null) {
                    Files.deleteIfExists(file);
                } else {
                    Files.write(file, bytes);
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    /** Commits all pending changes; returns the commit id, or null when nothing changed. */
    public String commit(String message) {
        git.run("add", "-A");
        if (git.run("status", "--porcelain").isEmpty()) {
            return null;
        }
        git.run("commit", "-q", "-m", message);
        return head();
    }

    /** Compensating rollback: a new commit that undoes exactly the given commit. */
    public String revert(String commit, String message) {
        try {
            git.run("revert", "--no-edit", "--no-commit", commit);
        } catch (Git.GitException e) {
            git.run("revert", "--abort");
            throw new PatchConflictException("cannot revert " + commit + ": " + e.getMessage());
        }
        String result = commit(message);
        return result == null ? head() : result;
    }

    /** Discards uncommitted changes (used when a gate fails after edits were written). */
    public void discardUncommitted() {
        git.run("reset", "-q", "--hard", "HEAD");
        git.run("clean", "-q", "-fd", "-e", "target/");
    }

    public void tag(String name) {
        git.run("tag", "-f", name);
    }

    public void resetHard(String ref) {
        git.run("reset", "-q", "--hard", ref);
        git.run("clean", "-q", "-fd", "-e", "target/");
    }

    public String diff(String from, String to) {
        return git.run("diff", from, to);
    }

    public String diffNames(String from, String to) {
        return git.run("diff", "--name-only", from, to);
    }

    public String parentOf(String commit) {
        return git.run("rev-parse", commit + "^");
    }

    public String diffStat(String from, String to) {
        return git.run("diff", "--stat", from, to);
    }

    /**
     * Whether the file existed in the run's baseline. Designs describe changes against the baseline, so
     * a re-planned design must not be judged against files that downstream nodes have since created.
     */
    public boolean existsAtBaseline(String relative) {
        resolveSafe(relative);
        try {
            git.run("cat-file", "-e", "baseline:" + relative.replace('\\', '/'));
            return true;
        } catch (Git.GitException e) {
            return false;
        }
    }

    public boolean exists(String relative) {
        return Files.exists(resolveSafe(relative));
    }

    public String read(String relative) {
        try {
            return Files.readString(resolveSafe(relative), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public void writeString(String relative, String content) {
        try {
            write(resolveSafe(relative), content);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** All tracked-looking files, relative and with forward slashes, skipping build output. */
    public List<String> listFiles() {
        List<String> files = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(root)) {
            walk.filter(Files::isRegularFile)
                    .map(root::relativize)
                    .filter(p -> SKIP_DIRS.stream().noneMatch(s -> p.startsWith(s)))
                    .map(p -> p.toString().replace('\\', '/'))
                    .sorted()
                    .forEach(files::add);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return files;
    }

    /** Rejects absolute paths, '..' escapes and the git directory. */
    public Path resolveSafe(String relative) {
        if (relative == null || relative.isBlank()) {
            throw new PatchConflictException("empty path");
        }
        Path p = root.resolve(relative).normalize();
        if (!p.startsWith(root) || Path.of(relative).isAbsolute() || root.relativize(p).startsWith(".git")) {
            throw new PatchConflictException("path escapes the workspace: " + relative);
        }
        return p;
    }

    private static void write(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content == null ? "" : content, StandardCharsets.UTF_8);
    }

    private static void copyTree(Path source, Path target) {
        try {
            Files.createDirectories(target);
            Files.walkFileTree(source, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                    if (!dir.equals(source) && SKIP_DIRS.contains(dir.getFileName().toString())) {
                        return FileVisitResult.SKIP_SUBTREE;
                    }
                    Files.createDirectories(target.resolve(source.relativize(dir).toString()));
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    Files.copy(file, target.resolve(source.relativize(file).toString()));
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            throw new UncheckedIOException("cannot copy " + source + " to " + target, e);
        }
    }
}
