package ch.framedev.ui;

import ch.framedev.config.Platform;
import ch.framedev.config.ManagedLanguageServers;
import ch.framedev.config.LanguagePacks;
import ch.framedev.config.Runners;
import ch.framedev.config.Yaml;

import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

import javax.swing.*;
import javax.swing.event.ListSelectionEvent;

/** Edits the stdio commands used by local language servers. */
final class ServerManager {
    private ServerManager() {}

    static void show(Editor editor) { show(editor,null); }
    static void show(Editor editor,String requested) {
        var dialog = new JDialog(editor, "Language Extensions", true);
        var panel = new JPanel(new BorderLayout(8, 8));
        panel.setBorder(BorderFactory.createEmptyBorder(12, 12, 12, 12));

        var commands = new LinkedHashMap<String, List<String>>();
        try {
            var yaml = Yaml.read(Yaml.HOME.resolve("servers.yml"));
            for (String language : yaml.data().keySet())
                commands.put(language, yaml.list(language));
        } catch (Exception ex) {
            editor.error(ex);
            return;
        }

        var catalog = new LinkedHashMap<String,List<String>>(commands);
        editor.config.servers.forEach(catalog::putIfAbsent);
        for(var pack:ch.framedev.config.LanguagePacks.ALL) catalog.putIfAbsent(pack.id(),pack.command());
        var list = new JList<>(catalog.keySet().toArray(String[]::new));
        var detected = new java.util.HashMap<String,Boolean>();

        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override public java.awt.Component getListCellRendererComponent(JList<?> owner,Object value,int index,boolean selected,boolean focus){
                String id=value.toString();
                String label=ch.framedev.config.LanguagePacks.forLanguage(id).map(p->p.title()+(p.core()?" (Core)":"")).orElse(id);
                return super.getListCellRendererComponent(owner,(!editor.languageExtensionEnabled(id)?"Extension required | ":detected.containsKey(id)?(detected.get(id)?"Installed | ":"Missing | "):"Checking | ")+label,index,selected,focus);
            }
        });
        var args = new JTextArea(8, 42);
        args.setLineWrap(false);
        args.setFont(new java.awt.Font(java.awt.Font.MONOSPACED, java.awt.Font.PLAIN, 13));
        var language = new JTextField(24);
        if(requested!=null&&catalog.containsKey(requested))list.setSelectedValue(requested,true);else if(!catalog.isEmpty())list.setSelectedIndex(0);
        list.addListSelectionListener(
                (ListSelectionEvent event) -> {
                    if (event.getValueIsAdjusting()) return;
                    String selected = list.getSelectedValue();
                    if (selected != null) {
                        language.setText(selected);
                        args.setText(String.join("\n", catalog.getOrDefault(selected, List.of())));
                    }
                });
        if (list.getSelectedValue() != null) {
            language.setText(list.getSelectedValue());
            args.setText(String.join("\n", catalog.get(list.getSelectedValue())));
        }

        var form = new JPanel(new BorderLayout(6, 6));
        form.add(new JLabel("Executable and arguments — one item per line"), BorderLayout.NORTH);
        form.add(new JScrollPane(args));
        panel.add(new JScrollPane(list), BorderLayout.WEST);
        var center = new JPanel(new BorderLayout(6, 6));
        center.add(language, BorderLayout.NORTH);
        center.add(form);
        panel.add(center);
        var help =
                new JLabel("Clear the command to remove this language. Changes apply after Save.");
        help.setBorder(BorderFactory.createEmptyBorder(0, 0, 6, 0));
        var generation = new int[1];
        Runnable updateHelp = () -> {
            String selected=list.getSelectedValue();
            if(selected==null) return;
            var cmd=catalog.get(selected);
            if(!editor.languageExtensionEnabled(selected)) {
                help.setText("Install and enable the language extension JAR in Extensions.");
                help.setToolTipText(null);
            } else if(!detected.containsKey(selected)) {
                help.setText("Checking executable availability...");
                help.setToolTipText(null);
            } else if(detected.get(selected)) {
                help.setText("Available - " + ManagedLanguageServers.command(selected,cmd).getFirst());
                help.setToolTipText(ManagedLanguageServers.command(selected,cmd).getFirst());
            } else {
                help.setText("Executable unavailable. Install the server or configure its path.");
                help.setToolTipText(null);
            }
        };
        Runnable refreshDetected = () -> {
            int ticket=++generation[0];
            detected.clear(); list.repaint(); updateHelp.run();
            var snapshot=new LinkedHashMap<>(catalog);
            Thread.startVirtualThread(() -> {
                var result=new java.util.HashMap<String,Boolean>();
                snapshot.forEach((id,cmd)->result.put(id, installed(id,cmd)));
                SwingUtilities.invokeLater(() -> {
                    if(ticket!=generation[0] || !dialog.isDisplayable()) return;
                    detected.putAll(result); list.repaint(); updateHelp.run();
                });
            });
        };
        var buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        var save = new JButton("Save");
        var close = new JButton("Cancel");
        var install = new JButton("Install…");
        buttons.add(install);
        var pack = new JButton("Install enabled servers");
        buttons.add(pack);
        pack.addActionListener(event -> {
            var requestedPackages = new java.util.LinkedHashSet<String>();
            for (var id : catalog.keySet()) if (editor.languageExtensionEnabled(id))
                requestedPackages.addAll(editor.languageServerPackages(id));
            if (requestedPackages.isEmpty()) { help.setText("No enabled npm language servers."); return; }
            if (JOptionPane.showConfirmDialog(dialog,
                "Install servers for enabled extensions and core languages: "+String.join(", ",requestedPackages)+"?",
                "Language server pack", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
            pack.setEnabled(false);
            install.setEnabled(false);
            help.setText("Installing language server pack...");
            Thread.startVirtualThread(() -> {
                try {
                    Path root = Yaml.HOME.resolveSibling("tools");
                    Files.createDirectories(root);
                    var command = new ArrayList<>(List.of("npm", "install", "--prefix", root.toString(), "--ignore-scripts",
                        "--no-audit", "--no-fund", "--save-exact"));
                    command.addAll(requestedPackages);
                    run(root,command);
                    SwingUtilities.invokeLater(() -> {
                        pack.setEnabled(true); install.setEnabled(true);
                        refreshDetected.run();
                        if(editor.isDisplayable()) editor.refreshLanguageSupport();
                        help.setText("Installed. Enabled servers refreshed.");
                    });
                } catch (Exception ex) {
                    SwingUtilities.invokeLater(() -> {
                        pack.setEnabled(true); install.setEnabled(true);
                        help.setText("Installation failed: " + ex.getMessage());
                    });
                }
            });
        });
        install.addActionListener(
                event -> {
                    String selectedLanguage = language.getText().strip().toLowerCase(java.util.Locale.ROOT);
                    if(!editor.languageExtensionEnabled(selectedLanguage)){
                        dialog.dispose();
                        editor.openExtensions();
                        return;
                    }
                    String executable = args.getText().lines().findFirst().orElse("").strip();
                    var packages = executable.equals("jdtls") ? List.of("Eclipse JDT LS 1.64")
                            : editor.languageServerPackages(selectedLanguage);
                    if (packages.isEmpty()) {
                        help.setText(
                                "Use your system package manager, then enter the executable path.");
                        return;
                    }
                    var root = Yaml.HOME.resolveSibling("tools");
                    if (JOptionPane.showConfirmDialog(
                                    dialog,
                                    "Install " + String.join(", ", packages) + " in " + root + "?",
                                    "Install server",
                                    JOptionPane.OK_CANCEL_OPTION)
                            != 0) return;
                    install.setEnabled(false);
                    help.setText("Installing…");
                    Thread.startVirtualThread(
                            () -> {
                                try {
                                    Files.createDirectories(root);
                                    if (executable.equals("jdtls")) { if(ch.framedev.editor.BundledJdt.available()) ch.framedev.editor.BundledJdt.ensure(); else installJava(root); }
                                    else {
                                        var cmd =
                                                new ArrayList<>(
                                                        List.of(
                                                                "npm",
                                                                "install",
                                                                "--prefix",
                                                                root.toString(),
                                                                "--ignore-scripts",
                                                                "--no-audit",
                                                                "--no-fund",
                                                                "--save-exact"));
                                        cmd.addAll(packages);
                                        run(root, cmd);
                                    }
                                    SwingUtilities.invokeLater(
                                            () -> {
                                                install.setEnabled(true);
                                                refreshDetected.run();
                                                if(editor.isDisplayable()) editor.refreshLanguageSupport();
                                                help.setText("Installed. Enabled servers refreshed.");
                                            });
                                } catch (Exception ex) {
                                    SwingUtilities.invokeLater(
                                            () -> {
                                                install.setEnabled(true);
                                                help.setText("Installation failed");
                                                JOptionPane.showMessageDialog(
                                                        dialog, ex.getMessage());
                                            });
                                }
                            });
                });
        list.addListSelectionListener(event -> { if (!event.getValueIsAdjusting()) updateHelp.run(); });
        buttons.add(close);
        buttons.add(save);
        var south = new JPanel(new BorderLayout());
        south.add(help, BorderLayout.NORTH);
        south.add(buttons, BorderLayout.SOUTH);
        panel.add(south, BorderLayout.SOUTH);

        save.addActionListener(
                event -> {
                    String id = language.getText().strip().toLowerCase(java.util.Locale.ROOT);
                    if (id.isBlank()) {
                        editor.error(new IllegalArgumentException("Enter a language id"));
                        return;
                    }
                    var command =
                            args.getText()
                                    .lines()
                                    .map(String::strip)
                                    .filter(s -> !s.isBlank())
                                    .toList();
                    if (command.isEmpty()) commands.remove(id);
                    else commands.put(id, new ArrayList<>(command));
                    var text = new Yaml(new LinkedHashMap<>(commands)).dump();
                    try {
                        var file = Yaml.HOME.resolve("servers.yml");
                        Sessions.write(file, text.toString());
                        editor.reload();
                        dialog.dispose();
                    } catch (Exception ex) {
                        editor.error(ex);
                    }
                });
        close.addActionListener(event -> dialog.dispose());
        dialog.setContentPane(panel);
        dialog.pack();
        dialog.setLocationRelativeTo(editor);
        refreshDetected.run();
        dialog.setVisible(true);
    }

    static boolean installed(String language, List<String> declared) {
        return LanguagePacks.installed(ManagedLanguageServers.command(language,declared));
    }

    private static void run(Path root, List<String> cmd) throws Exception {
        Path log=Files.createTempFile(root,"server-install-",".log");
        Process process=null;
        try {
            process=Platform.process(cmd).directory(root.toFile()).redirectErrorStream(true).redirectOutput(log.toFile()).start();
            if(!process.waitFor(180,java.util.concurrent.TimeUnit.SECONDS))
                throw new IOException(cmd.getFirst()+" installation timed out");
            if(process.exitValue()!=0) {
                try(var input=Files.newInputStream(log)){
                    throw new IOException(new String(input.readNBytes(500),java.nio.charset.StandardCharsets.UTF_8));
                }
            }
        } finally {
            if(process!=null&&process.isAlive()){
                process.descendants().forEach(ProcessHandle::destroyForcibly);
                process.destroyForcibly();
                process.waitFor(2,java.util.concurrent.TimeUnit.SECONDS);
            }
            Files.deleteIfExists(log);
        }
    }

    private static void installJava(Path root) throws Exception {
        var dest = root.resolve("jdtls");
        if (Files.exists(dest)) throw new IOException("JDT LS is already installed");
        var archive = Files.createTempFile(root, "jdtls-", ".tar.gz");
        try {
            run(
                    root,
                    List.of(
                            "curl",
                            "-fsSL",
                            "https://download.eclipse.org/jdtls/milestones/1.64.0/jdt-language-server-1.64.0-202612071418.tar.gz",
                            "-o",
                            archive.toString()));
            var digest =
                    java.security.MessageDigest.getInstance("SHA-256")
                            .digest(Files.readAllBytes(archive));
            if (!java.util.HexFormat.of()
                    .formatHex(digest)
                    .equals("3621cbc4649c676873676bfde8bcf07bf3ed08da19e04bd98ab8aff5debdf6fd"))
                throw new IOException("JDT LS checksum mismatch");
            var temp = Files.createTempDirectory(root, "java-");
            run(root, List.of("tar", "xzf", archive.toString(), "-C", temp.toString()));
            Files.move(temp, dest);
        } finally {
            Files.deleteIfExists(archive);
        }
    }
}
