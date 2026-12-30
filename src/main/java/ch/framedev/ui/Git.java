package ch.framedev.ui;

import ch.framedev.config.Platform;

import java.awt.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;

import javax.swing.*;

final class Git {
    private final Editor e;
    private final Path root;
    private final JPanel panel = new JPanel(new BorderLayout());
    private final JTextArea text = new JTextArea();
    private final JLabel state = new JLabel();
    private final JButton commit;

    Git(Editor e) {
        this.e = e;
        root = e.projectDirectory();
        var bar = new JPanel(new FlowLayout(FlowLayout.LEFT));
        bar.add(state);
        bar.add(ProjectTools.button("Refresh", this::refresh));
        bar.add(
                ProjectTools.button(
                        "Stage active file",
                        () -> {
                            var d = e.current();
                            if (d == null || d.path == null || !d.path.startsWith(root)) {
                                e.error(new IOException("Open a file in this project"));
                                return;
                            }
                            if (d.dirty && !e.save(d, false)) return;
                            String path = root.relativize(d.path).toString();
                            ProjectTools.background(
                                    e, () -> git(root, "add", "--", path), out -> refresh());
                        }));
        commit = ProjectTools.button("Commit staged…", this::commit);
        bar.add(commit);
        panel.add(bar, BorderLayout.NORTH);
        text.setEditable(false);
        text.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 13));
        panel.add(new JScrollPane(text));
    }

    static String git(Path root, String... args) throws Exception {
        List<String> cmd = new ArrayList<>(List.of("git", "--no-pager", "--literal-pathspecs"));
        cmd.addAll(List.of(args));
        var process =
                Platform.process(cmd).directory(root.toFile()).redirectErrorStream(true).start();
        process.getOutputStream().close();
        try {
            var bytes = process.getInputStream().readNBytes(4_000_001);
            String output = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
            if (bytes.length > 4_000_000) return output + "\nDiff truncated";
            if (process.waitFor() != 0) throw new IOException(output);
            return output;
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }

    void show() {
        e.terminals.panel("Git", panel);
        refresh();
    }

    void refresh() {
        state.setText("Reading Git…");
        commit.setEnabled(false);
        ProjectTools.background(
                e,
                () -> {
                    String status = git(root, "status", "--short", "--branch");
                    String staged = git(root, "diff", "--no-ext-diff", "--cached");
                    return new String[] {status, staged, git(root, "diff", "--no-ext-diff")};
                },
                data -> {
                    state.setText(data[0].lines().findFirst().orElse("Git").replace("## ", ""));
                    text.setText(data[0] + "\nSTAGED\n" + data[1] + "\nWORKING TREE\n" + data[2]);
                    text.setCaretPosition(0);
                    commit.setEnabled(!data[1].isEmpty());
                });
    }

    void commit() {
        String message =
                JOptionPane.showInputDialog(
                        e, "Commit all staged changes in " + root + "\nMessage");
        if (message == null || message.isBlank()) return;
        ProjectTools.background(
                e,
                () -> git(root, "commit", "-m", message),
                result -> {
                    e.status.setText(result.lines().findFirst().orElse("Committed"));
                    refresh();
                });
    }
}
