package com.gatemarshal.context;

import java.util.List;
import java.util.Locale;

/**
 * Which changed files Claude sees. Business code only: lockfiles, generated and build output,
 * tests, CI files, docs and binaries are left out, as the drift-check prompt says.
 */
public final class ContextFileFilter {

    private static final List<String> LOCKFILES = List.of("package-lock.json", "yarn.lock", "pnpm-lock.yaml",
            "npm-shrinkwrap.json", "composer.lock", "gemfile.lock", "cargo.lock", "poetry.lock", "pipfile.lock",
            "go.sum", "gradle.lockfile", "mix.lock", "pubspec.lock", "packages.lock.json");
    private static final List<String> SKIPPED_DIRS = List.of("target/", "build/", "dist/", "out/", "node_modules/",
            ".github/", ".idea/", ".vscode/", ".mvn/", "generated/", "generated-sources/", "src/test/", "test/", "tests/",
            "__tests__/", "docs/", "vendor/");
    private static final List<String> SKIPPED_SUFFIXES = List.of(".lock", ".min.js", ".min.css", ".map", ".md", ".txt",
            ".png", ".jpg", ".jpeg", ".gif", ".svg", ".ico", ".pdf", ".jar", ".zip", ".gz", ".class", ".woff", ".woff2",
            ".ttf", ".xlsx", ".docx", ".pptx", "mvnw", "mvnw.cmd", "gradlew", "gradlew.bat", ".gitignore", ".gitattributes",
            ".editorconfig");
    private static final List<String> TEST_SUFFIXES = List.of("test.java", "tests.java", "it.java", "test.kt",
            "tests.kt", ".spec.ts", ".test.ts", ".spec.js", ".test.js", ".spec.tsx", ".test.tsx", "_test.go", "_test.py");

    private ContextFileFilter() {
    }

    /** Null when the file is business code to show; otherwise why it is left out, e.g. "test". */
    public static String skipReason(String path) {
        String p = path.toLowerCase(Locale.ROOT);
        String name = p.substring(p.lastIndexOf('/') + 1);
        if (LOCKFILES.contains(name)) {
            return "lockfile";
        }
        for (String dir : SKIPPED_DIRS) {
            if (p.startsWith(dir) || p.contains("/" + dir)) {
                return dir.contains("test") ? "test" : dir.equals("docs/") ? "docs" : dir.equals(".github/") ? "CI" : "generated or tooling";
            }
        }
        if (name.startsWith("test_")) {
            return "test";
        }
        for (String suffix : TEST_SUFFIXES) {
            if (name.endsWith(suffix)) {
                return "test";
            }
        }
        for (String suffix : SKIPPED_SUFFIXES) {
            if (name.endsWith(suffix)) {
                return suffix.equals(".lock") ? "lockfile" : "not code";
            }
        }
        return null;
    }
}
