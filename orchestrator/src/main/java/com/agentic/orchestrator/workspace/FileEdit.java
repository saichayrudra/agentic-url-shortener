package com.agentic.orchestrator.workspace;

/**
 * A change an agent proposes. Agents never touch files themselves: the engine applies edits
 * only after policy checks and any required approval.
 *
 * <ul>
 *   <li>{@code create}: new file with {@code content}; fails if it exists</li>
 *   <li>{@code replace}: whole-file content for an existing file</li>
 *   <li>{@code edit}: replace exactly one occurrence of {@code find} with {@code replace}</li>
 *   <li>{@code delete}: remove an existing file</li>
 * </ul>
 */
public record FileEdit(String path, String op, String content, String find, String replace) {

    public static FileEdit create(String path, String content) {
        return new FileEdit(path, "create", content, null, null);
    }

    public static FileEdit edit(String path, String find, String replace) {
        return new FileEdit(path, "edit", null, find, replace);
    }

    /** The text this edit introduces, which is what policy rules scan. */
    public String introducedText() {
        return switch (op) {
            case "create", "replace" -> content == null ? "" : content;
            case "edit" -> replace == null ? "" : replace;
            default -> "";
        };
    }
}
