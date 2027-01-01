package ch.framedev.editor;

import java.util.Set;

/** Shared, conservative default exclusion policy for source walks and workspace monitoring. */
public final class GeneratedDirectories {
    private GeneratedDirectories() {}
    private static final Set<String> NAMES = Set.of(".git", ".idea", "target", "node_modules",
            ".gradle", "build", "__pycache__", ".venv",
            ".next", ".nuxt", ".svelte-kit", ".parcel-cache", ".turbo",
            ".pytest_cache", ".mypy_cache", ".ruff_cache", ".kotlin", ".dart_tool");

    public static boolean contains(String name) { return NAMES.contains(name); }
}
