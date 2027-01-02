package ch.framedev.ui;

import ch.framedev.extensions.ExtensionCapabilities;
import java.util.Map;
import static java.util.Map.entry;

/** Capabilities actually implemented by ExtensionHost, independent of installed tools or account state. */
final class ExtensionHostCapabilities {
    private ExtensionHostCapabilities() {}

    static final ExtensionCapabilities CURRENT = new ExtensionCapabilities(1, ExtensionMetadata.API, Map.ofEntries(
            entry("commands.palette", 1), entry("commands.workbench", 1), entry("commands.metadata", 1),
            entry("commands.context", 1), entry("editor.snippets", 1), entry("editor.templates", 1), entry("tasks.project-contributions", 1),
            entry("documents.workspace", 1), entry("documents.snapshots", 1),
            entry("documents.selection", 1), entry("documents.edit-revision", 1),
            entry("documents.refresh-confirmed-files", 1),
            entry("events.workspace", 1), entry("events.document", 1),
            entry("tasks.scoped", 1), entry("documents.bounded-project", 1), entry("documents.reviewed-workspace-edits", 1), entry("profile.active", 1),
            entry("settings.private", 1), entry("settings.typed", 1), entry("settings.versioned-private", 1), entry("metadata.prerequisites", 1), entry("settings.configuration-page", 1),
            entry("views.tool-panel", 1), entry("views.console", 1),
            entry("views.tree", 1), entry("status.items", 1), entry("editor.markers", 1), entry("diagnostics.extension", 1),
            entry("notifications.actions", 1), entry("notifications.rich", 1),
            entry("themes.import", 1), entry("editor.syntax", 1),
            entry("languages.project-packages", 1), entry("languages.features", 1), entry("languages.dispatch", 1), entry("runners.tests", 1), entry("languages.stdio", 1), entry("languages.npm", 1), entry("languages.managed", 1),
            entry("tools.provisioner", 1), entry("tools.managed", 1),
            entry("runners.project", 1), entry("runners.diagnostics", 1), entry("formatters.text", 1),
            entry("inline.preview", 1), entry("inline.cancel-reason", 1),
            entry("inline.typing", 1), entry("inline.typing-retry", 1),
            entry("lifecycle.explicit-enable", 1), entry("lifecycle.ui-dispatch", 1)));
}
