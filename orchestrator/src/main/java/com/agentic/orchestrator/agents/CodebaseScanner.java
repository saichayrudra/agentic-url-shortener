package com.agentic.orchestrator.agents;

import com.agentic.orchestrator.util.Json;
import com.agentic.orchestrator.workspace.Workspace;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Deterministic codebase reasoning: indexes classes, endpoints, entities, migrations and
 * tests, and computes who references a class. The architecture agent's impact analysis is
 * checked against this rather than trusted.
 */
public final class CodebaseScanner {

    private static final Pattern PACKAGE = Pattern.compile("^package\\s+([\\w.]+);", Pattern.MULTILINE);
    private static final Pattern TYPE = Pattern.compile(
            "^(?:public\\s+)?(?:abstract\\s+|final\\s+)*(class|interface|record|enum)\\s+(\\w+)", Pattern.MULTILINE);
    private static final Pattern IDENT = Pattern.compile("\\b([A-Z][A-Za-z0-9]+)\\b");
    private static final Pattern MAPPING = Pattern.compile(
            "@(Get|Post|Put|Patch|Delete|Request)Mapping\\((?:value\\s*=\\s*|path\\s*=\\s*)?\"([^\"]*)\"");
    private static final Pattern BARE_MAPPING = Pattern.compile("@(Get|Post|Put|Patch|Delete)Mapping\\s*(?!\\()");
    private static final Pattern TABLE = Pattern.compile("@Table\\(name\\s*=\\s*\"(\\w+)\"");
    private static final Pattern TEST = Pattern.compile("@(Test|ParameterizedTest)\\b");

    private CodebaseScanner() {
    }

    public static ObjectNode scan(Workspace ws) {
        ObjectNode index = Json.object();
        ArrayNode files = index.putArray("files");
        ArrayNode endpoints = index.putArray("endpoints");
        ArrayNode entities = index.putArray("entities");
        ArrayNode migrations = index.putArray("migrations");
        ArrayNode tests = index.putArray("testClasses");
        int testMethods = 0;
        for (String path : ws.listFiles()) {
            if (path.contains("db/migration/")) {
                migrations.add(path);
            }
            if (!path.endsWith(".java")) {
                if (path.endsWith(".yml") || path.endsWith(".sql") || path.endsWith("pom.xml") || path.endsWith(".md")) {
                    files.addObject().put("path", path).put("kind", kind(path));
                }
                continue;
            }
            String src = ws.read(path);
            ObjectNode f = files.addObject().put("path", path).put("kind", kind(path));
            Matcher pm = PACKAGE.matcher(src);
            if (pm.find()) {
                f.put("package", pm.group(1));
            }
            Matcher tm = TYPE.matcher(src);
            if (tm.find()) {
                f.put("type", tm.group(2)).put("typeKind", tm.group(1));
            }
            Set<String> refs = new TreeSet<>();
            Matcher im = IDENT.matcher(stripComments(src));
            while (im.find()) {
                refs.add(im.group(1));
            }
            refs.remove(f.path("type").asText());
            ArrayNode r = f.putArray("references");
            refs.forEach(r::add);

            String prefix = "";
            Matcher mm = MAPPING.matcher(src);
            List<String[]> maps = new ArrayList<>();
            while (mm.find()) {
                maps.add(new String[] {mm.group(1), mm.group(2)});
            }
            for (String[] m : maps) {
                if (m[0].equals("Request")) {
                    prefix = m[1];
                } else {
                    endpoints.addObject().put("method", m[0].toUpperCase()).put("path", prefix + m[1])
                            .put("handler", f.path("type").asText()).put("file", path);
                }
            }
            Matcher bm = BARE_MAPPING.matcher(src);
            while (bm.find()) {
                endpoints.addObject().put("method", bm.group(1).toUpperCase()).put("path", prefix)
                        .put("handler", f.path("type").asText()).put("file", path);
            }
            if (src.contains("@Entity")) {
                Matcher tbl = TABLE.matcher(src);
                entities.addObject().put("type", f.path("type").asText())
                        .put("table", tbl.find() ? tbl.group(1) : null).put("file", path);
            }
            if (path.contains("src/test/")) {
                Matcher t = TEST.matcher(src);
                int n = 0;
                while (t.find()) {
                    n++;
                }
                if (n > 0) {
                    tests.addObject().put("type", f.path("type").asText()).put("file", path).put("testMethods", n);
                    testMethods += n;
                }
            }
        }
        index.put("testMethodCount", testMethods);
        return index;
    }

    /** Files that reference the types declared in {@code changed} (excluding the changed files). */
    public static ArrayNode callers(JsonNode index, List<String> changed) {
        Set<String> types = new LinkedHashSet<>();
        for (JsonNode f : index.path("files")) {
            if (changed.contains(f.path("path").asText()) && f.hasNonNull("type")) {
                types.add(f.path("type").asText());
            }
        }
        ArrayNode out = Json.array();
        for (JsonNode f : index.path("files")) {
            String path = f.path("path").asText();
            if (changed.contains(path)) {
                continue;
            }
            List<String> uses = new ArrayList<>();
            for (JsonNode ref : f.path("references")) {
                if (types.contains(ref.asText())) {
                    uses.add(ref.asText());
                }
            }
            if (!uses.isEmpty()) {
                ObjectNode c = out.addObject().put("file", path).put("kind", f.path("kind").asText());
                ArrayNode u = c.putArray("uses");
                uses.forEach(u::add);
            }
        }
        return out;
    }

    /** A compact view for prompts: paths, types and endpoints, not whole files. */
    public static ObjectNode summary(JsonNode index) {
        ObjectNode s = Json.object();
        ArrayNode files = s.putArray("files");
        for (JsonNode f : index.path("files")) {
            files.add(f.path("path").asText() + (f.hasNonNull("type") ? " (" + f.path("type").asText() + ")" : ""));
        }
        s.set("endpoints", index.path("endpoints"));
        s.set("entities", index.path("entities"));
        s.set("migrations", index.path("migrations"));
        s.put("testMethodCount", index.path("testMethodCount").asInt());
        return s;
    }

    static String kind(String path) {
        if (path.contains("db/migration/")) {
            return "migration";
        }
        if (path.contains("src/test/")) {
            return "test";
        }
        if (path.contains("src/main/resources")) {
            return "resource";
        }
        if (path.contains("src/main/")) {
            return "main";
        }
        return "other";
    }

    private static String stripComments(String src) {
        return src.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("//[^\\n]*", "");
    }
}
