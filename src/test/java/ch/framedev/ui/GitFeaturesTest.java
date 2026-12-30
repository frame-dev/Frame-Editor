package ch.framedev.ui;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;

class GitFeaturesTest {
    @Test void realRepositoryDiffHistoryAndConflict(@TempDir Path folder) throws Exception {
        Path root = folder.toRealPath();
        Git.git(root, "init");
        Git.git(root, "config", "user.email", "test@example.invalid");
        Git.git(root, "config", "user.name", "Frame Test");
        Git.git(root, "config", "commit.gpgsign", "false");
        Path file = root.resolve("file with spaces.txt");
        Files.writeString(file, "original\n");
        Git.git(root, "add", "--", file.getFileName().toString());
        Git.git(root, "commit", "-m", "initial");
        String branch = Git.git(root, "branch", "--show-current").strip();
        Git.git(root, "branch", "other");
        Files.writeString(file, "ours\n");
        Git.git(root, "add", "--", file.getFileName().toString());
        Git.git(root, "commit", "-m", "ours");
        var snapshot = GitData.snapshot(root);
        assertEquals(2, snapshot.history().size());
        assertEquals("ours", snapshot.history().getFirst().subject());
        assertTrue(GitData.commitDiff(root, snapshot.history().getFirst()).contains("+ours"));
        Files.writeString(file, "unstaged\n");
        var change = GitData.snapshot(root).changes().getFirst();
        assertTrue(GitData.diff(root, change).contains("+unstaged"));
        Files.writeString(root.resolve("new file.txt"), "untracked\n");
        var untracked = GitData.snapshot(root).changes().stream().filter(GitData.Change::untracked).findFirst().orElseThrow();
        assertTrue(GitData.diff(root, untracked).contains("untracked"));
        Files.writeString(file, "ours\n");
        Git.git(root, "checkout", "other");
        Files.writeString(file, "theirs\n");
        Git.git(root, "add", "--", file.getFileName().toString());
        Git.git(root, "commit", "-m", "theirs");
        Git.git(root, "checkout", branch);
        assertThrows(java.io.IOException.class, () -> Git.git(root, "merge", "--no-commit", "other"));
        var conflict = GitData.snapshot(root).changes().stream().filter(GitData.Change::conflicted).findFirst().orElseThrow();
        var versions = GitData.merge(root, conflict);
        assertEquals("original\n", GitData.normalize(versions.base()));
        assertEquals("ours\n", GitData.normalize(versions.ours()));
        assertEquals("theirs\n", GitData.normalize(versions.theirs()));
        assertTrue(GitData.conflictMarkers(versions.current()));
        assertFalse(GitData.conflictMarkers("merged\n"));
        assertThrows(java.io.IOException.class, () -> GitData.path(root, "../outside.txt"));
        assertEquals(versions.current(), Files.readString(file));
        assertTrue(GitData.snapshot(root).changes().stream().anyMatch(GitData.Change::conflicted));
    }

    @Test void dockDisplaysSelectedFileAndCommitDiff(@TempDir Path folder) throws Exception {
        org.junit.jupiter.api.Assumptions.assumeFalse(java.awt.GraphicsEnvironment.isHeadless());
        Path root = folder.toRealPath();
        Git.git(root, "init");
        Git.git(root, "config", "user.email", "test@example.invalid");
        Git.git(root, "config", "user.name", "Frame Test");
        Git.git(root, "config", "commit.gpgsign", "false");
        Path file = root.resolve("example.txt");
        Files.writeString(file, "before\n");
        Git.git(root, "add", "--", "example.txt");
        Git.git(root, "commit", "-m", "initial");
        Files.writeString(file, "after\n");
        var editor = edt(() -> {
            var value = new Editor(new String[0]);
            value.folder(root);
            value.addNotify();
            value.actions.get("git").actionPerformed(null);
            return value;
        });
        try {
            await(() -> edt(() -> {
                var pane = (javax.swing.JTextPane)find(editor, "git-diff");
                return pane != null && pane.getText().contains("+after");
            }));
            edt(() -> {
                var list = (javax.swing.JList<?>)find(editor, "git-changes");
                assertEquals(1, list.getModel().getSize());
                var history = (javax.swing.JList<?>)find(editor, "git-history");
                assertEquals(1, history.getModel().getSize());
                java.awt.Container parent = history.getParent();
                while (!(parent instanceof javax.swing.JTabbedPane)) parent=parent.getParent();
                ((javax.swing.JTabbedPane)parent).setSelectedIndex(1);
                return null;
            });
            await(() -> edt(() -> ((javax.swing.JTextPane)find(editor,"git-diff")).getText().contains("+before")));
        } finally { edt(() -> { editor.dispose(); return null; }); }
    }

    private static java.awt.Component find(java.awt.Component root, String name) {
        if (name.equals(root.getName())) return root;
        if (root instanceof java.awt.Container parent)
            for (var child : parent.getComponents()) {
                var found = find(child, name);
                if (found != null) return found;
            }
        return null;
    }
    private static <T> T edt(java.util.concurrent.Callable<T> task) throws Exception {
        var future = new java.util.concurrent.FutureTask<>(task);
        javax.swing.SwingUtilities.invokeAndWait(future);
        return future.get();
    }
    private static void await(java.util.concurrent.Callable<Boolean> condition) throws Exception {
        long end = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(15);
        while (System.nanoTime() < end) {
            if (condition.call()) return;
            Thread.sleep(100);
        }
        fail("Git dock did not present the expected diff");
    }

    @Test void parsesRenamedPathsAndConflictCodes() {
        String status = "R  new name.txt" + (char)0 + "old name.txt" + (char)0
                + "UU conflicting.txt" + (char)0;
        var changes = GitData.changes(status);
        assertEquals("old name.txt", changes.get(0).original());
        assertEquals("new name.txt", changes.get(0).path());
        assertTrue(changes.get(0).staged());
        assertTrue(changes.get(1).conflicted());
    }
}
