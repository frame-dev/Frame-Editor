package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;

import ch.framedev.config.Platform;
import ch.framedev.config.PythonInterpreters;
import ch.framedev.config.ManagedPython;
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
        var dialog=createDialog(editor,requested);
        if(dialog!=null)dialog.setVisible(true);
    }
    // Build the actual dialog separately so the status/provisioning controls
    // can be inspected in an offline, non-showing native test peer.
    static JDialog createDialog(Editor editor,String requested) {
        var dialog = new JDialog(editor, "Language Extensions", true);
        var panel = new JPanel(new BorderLayout(8, 8));
        panel.setBorder(BorderFactory.createEmptyBorder(px(12), px(12), px(12), px(12)));

        var commands = new LinkedHashMap<String, List<String>>();
        try {
            var yaml = Yaml.read(Yaml.HOME.resolve("servers.yml"));
            for (String language : yaml.data().keySet())
                commands.put(language, yaml.list(language));
        } catch (Exception ex) {
            editor.error(ex);
            return null;
        }

        var catalog = new LinkedHashMap<String,List<String>>(commands);
        editor.config.servers.forEach(catalog::putIfAbsent);
        for(var pack:ch.framedev.config.LanguagePacks.ALL) catalog.putIfAbsent(pack.id(),pack.command());
        var list = new JList<>(catalog.keySet().toArray(String[]::new));
        list.setName("languageServerList");list.getAccessibleContext().setAccessibleName("Language server status");list.setFixedCellHeight(px(27));
        var detected = new java.util.HashMap<String,LanguageSupportAudit.Detection>();

        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override public java.awt.Component getListCellRendererComponent(JList<?> owner,Object value,int index,boolean selected,boolean focus){
                String id=value.toString();
                String label=ch.framedev.config.LanguagePacks.forLanguage(id).map(p->p.title()+(p.core()?" (Core)":"")).orElse(id);
                return super.getListCellRendererComponent(owner,(!editor.languageExtensionEnabled(id)?"Extension required | ":detected.containsKey(id)?(detected.get(id).executableFound()?"Executable found | ":"Missing executable | "):"Checking | ")+label,index,selected,focus);
            }
        });
        var args = new JTextArea(8, 42);
        args.setLineWrap(false);
        args.setFont(new java.awt.Font(java.awt.Font.MONOSPACED, java.awt.Font.PLAIN, 13));
        var language = new JTextField(24);language.setName("languageServerId");language.getAccessibleContext().setAccessibleName("Language identifier");args.setName("languageServerCommand");args.getAccessibleContext().setAccessibleName("Language server executable and arguments");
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
        var capabilityReport=new JTextArea(6,42);capabilityReport.setName("languageCapabilityReport");capabilityReport.setEditable(false);capabilityReport.setLineWrap(true);capabilityReport.setWrapStyleWord(true);capabilityReport.getAccessibleContext().setAccessibleName("Language capabilities and runtime availability");
        var capabilityScroll=new JScrollPane(capabilityReport);capabilityScroll.setBorder(BorderFactory.createTitledBorder("Capability and runtime audit"));
        var languageSplit=new JSplitPane(JSplitPane.VERTICAL_SPLIT,new JScrollPane(args),capabilityScroll);languageSplit.setResizeWeight(.42);form.add(languageSplit);
        panel.add(new JScrollPane(list), BorderLayout.WEST);
        var center = new JPanel(new BorderLayout(6, 6));
        center.add(language, BorderLayout.NORTH);
        center.add(form);
        var pythonPanel = pythonInterpreterPanel(editor, dialog);
        center.add(pythonPanel, BorderLayout.SOUTH);
        pythonPanel.setVisible("python".equals(list.getSelectedValue()));
        list.addListSelectionListener(event -> {
            if (!event.getValueIsAdjusting()) {
                pythonPanel.setVisible("python".equals(list.getSelectedValue()));
                dialog.pack();
            }
        });
        panel.add(center);
        var help =
                new JLabel("Clear the command to remove this language. Changes apply after Save.");
        help.setBorder(BorderFactory.createEmptyBorder(px(0), px(0), px(6), px(0)));help.setName("languageServerStatus");
        var generation = new int[1];
        Runnable updateHelp = () -> {
            String selected=list.getSelectedValue();
            if(selected==null) return;
            String report=LanguageSupportAudit.report(editor,selected,detected.get(selected));if(!report.equals(capabilityReport.getText())){capabilityReport.setText(report);capabilityReport.setCaretPosition(0);}
            if(!editor.languageExtensionEnabled(selected)) {
                help.setText("Install and enable the language extension JAR in Extensions.");
                help.setToolTipText(null);
            } else if(!detected.containsKey(selected)) {
                help.setText("Checking executable availability...");
                help.setToolTipText(null);
            } else if(detected.get(selected).executableFound()) {
                help.setText("Available executable - "+detected.get(selected).executableLabel()+" (protocol status above)");
                help.setToolTipText("Executable found; opening a matching document establishes actual server capabilities.");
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
                var result=new java.util.HashMap<String,LanguageSupportAudit.Detection>();
                snapshot.forEach((id,cmd)->result.put(id,LanguageSupportAudit.detect(id,cmd)));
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
        java.util.function.Function<String,InstallRequest> request=id->new InstallRequest(id,
                List.copyOf(catalog.getOrDefault(id,List.of())),editor.languageServerPackages(id),editor.languageServerArtifacts(id));
        java.util.function.Consumer<List<InstallRequest>> installRequests=requests->{
            if(requests.isEmpty()){help.setText("No trusted enabled servers.");return;}
            boolean installSwift = requests.stream().anyMatch(r->r.id().equals("swift")&&r.command().equals(List.of("sourcekit-lsp"))) && ch.framedev.config.WindowsSwiftSetup.needsInstall();
            if(JOptionPane.showConfirmDialog(dialog,
                    "Provision Frame-local language servers?\n"+String.join(", ",requests.stream().map(InstallRequest::id).toList())
                    +"\nExisting explicit or system executables are preserved."+(installSwift?ch.framedev.config.WindowsSwiftSetup.NOTICE:""),
                    "Install language servers",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION)return;
            pack.setEnabled(false);install.setEnabled(false);
            help.setText("Provisioning "+requests.size()+" language server(s)...");
            Thread.startVirtualThread(()->{
                var results=new ArrayList<String>();
                int failures=0;
                for(var item:requests){
                    try {
                        var allowed=new java.util.concurrent.atomic.AtomicBoolean();
                        SwingUtilities.invokeAndWait(()->allowed.set(editor.isDisplayable()&&editor.languageExtensionEnabled(item.id())
                                &&editor.languageServerPackages(item.id()).equals(item.packages())
                                &&editor.languageServerArtifacts(item.id()).equals(item.artifacts())));
                        if(!allowed.get()){results.add(item.id()+": skipped (extension disabled or changed)");continue;}
                        if(item.command().isEmpty())throw new IOException("No configured command");
                        String status;
                        try (var progress=ch.framedev.config.DownloadProgress.observe(detail -> SwingUtilities.invokeLater(() -> {
                            if(dialog.isDisplayable()) help.setText(item.id()+": "+detail);
                        }))) { if(installSwift&&item.id().equals("swift")&&item.command().equals(List.of("sourcekit-lsp")))ch.framedev.config.WindowsSwiftSetup.installApproved(); status=provision(item); }
                        results.add(item.id()+": "+status);
                    } catch(Exception error) {
                        failures++;
                        results.add(item.id()+": "+RecoveryMessage.describe(error));
                    }
                }
                int failed=failures;
                SwingUtilities.invokeLater(()->{
                    pack.setEnabled(true);install.setEnabled(true);
                    refreshDetected.run();
                    if(editor.isDisplayable()){
                        editor.refreshLanguageSupport();
                        editor.notifyUser("Language server provisioning",String.join("\n",results),failed>0);
                    }
                    help.setText(failed==0?"Provisioning finished. Enabled servers refreshed.":failed+" server(s) need attention; see Notifications.");
                    help.setToolTipText(String.join(" | ",results));
                });
            });
        };
        pack.addActionListener(event->installRequests.accept(catalog.keySet().stream()
                .filter(editor::languageExtensionEnabled).map(request).toList()));
        install.addActionListener(event->{
            String id=language.getText().strip().toLowerCase(java.util.Locale.ROOT);
            if(!editor.languageExtensionEnabled(id)){
                dialog.dispose();editor.openExtensions();return;
            }
            var item=request.apply(id);
            var edited=args.getText().lines().map(String::strip).filter(v->!v.isBlank()).toList();
            if(!edited.equals(item.command())){
                help.setText("Save the edited command before provisioning this server.");return;
            }
            installRequests.accept(List.of(item));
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
        var capabilityTimer=new javax.swing.Timer(700,event->{String selected=list.getSelectedValue();if(selected!=null){String report=LanguageSupportAudit.report(editor,selected,detected.get(selected));if(!report.equals(capabilityReport.getText())){capabilityReport.setText(report);capabilityReport.setCaretPosition(0);}}});
        dialog.addWindowListener(new java.awt.event.WindowAdapter(){
            @Override public void windowOpened(java.awt.event.WindowEvent e){capabilityTimer.start();}
            @Override public void windowClosed(java.awt.event.WindowEvent e){capabilityTimer.stop();}
        });
        return dialog;
    }

    private static JPanel pythonInterpreterPanel(Editor editor, JDialog dialog) {
        var panel = new JPanel(new BorderLayout(5,5));
        panel.setBorder(BorderFactory.createTitledBorder("Python interpreter for this project"));
        var current = editor.current();
        var project = PythonInterpreters.workspace(editor.projectDirectory(), current == null ? null : current.path);
        var detail = new JTextArea(3, 38);
        detail.setEditable(false);
        detail.setLineWrap(true); detail.setWrapStyleWord(true);
        detail.setName("pythonInterpreterStatus");
        panel.add(new JScrollPane(detail));
        var controls = new JPanel(new FlowLayout(FlowLayout.LEFT));
        var choose = new JButton("Select interpreter…");
        var auto = new JButton("Detect automatically");
        var installPython = new JButton("Install Python");
        var createEnvironment = new JButton("Create Virtual Environment");
        controls.add(choose); controls.add(auto); controls.add(installPython); controls.add(createEnvironment);
        panel.add(controls, BorderLayout.SOUTH);
        java.util.function.Consumer<Boolean> enable = value -> {
            choose.setEnabled(value); auto.setEnabled(value); installPython.setEnabled(value); createEnvironment.setEnabled(value);
        };
        var generation = new java.util.concurrent.atomic.AtomicInteger();
        java.util.function.Consumer<Path> change = path -> {
            int id = generation.incrementAndGet();
            enable.accept(false);
            detail.setText("Validating Python interpreter for " + project + "…");
            Thread.startVirtualThread(() -> {
                try {
                    if (project == null) throw new IOException("Open a Python project first.");
                    if (path != null) {
                        var probe = PythonInterpreters.validate(project,path,"Selected");
                        if (!probe.usable()) throw new IOException(probe.problem());
                    }
                    PythonInterpreters.select(project,path);
                    var selected = PythonInterpreters.resolve(project,null);
                    SwingUtilities.invokeLater(() -> {
                        if (generation.get()!=id || !dialog.isDisplayable()) return;
                        detail.setText(selected.usable() ? selected.source() + ": " + selected.executable() : selected.problem());
                        enable.accept(true);
                        editor.reload();
                        if (!selected.usable()) editor.notifyUser("Python interpreter",selected.problem(),true);
                    });
                } catch (Exception error) {
                    SwingUtilities.invokeLater(() -> {
                        if (generation.get()!=id || !dialog.isDisplayable()) return;
                        detail.setText(error.getMessage());
                        enable.accept(true);
                    });
                }
            });
        };
        choose.addActionListener(e -> {
            var chooser = new JFileChooser();
            chooser.setFileSelectionMode(JFileChooser.FILES_ONLY);
            if (project != null) chooser.setCurrentDirectory(project.toFile());
            if (chooser.showOpenDialog(dialog) == JFileChooser.APPROVE_OPTION)
                change.accept(chooser.getSelectedFile().toPath());
        });
        auto.addActionListener(e -> change.accept(null));
        installPython.addActionListener(e -> {
            if (project == null) { detail.setText("Open a project folder first."); return; }
            if (JOptionPane.showConfirmDialog(dialog, "Install pinned CPython " + ManagedPython.VERSION
                    + " from Astral python-build-standalone in Frame Tools and select it for this project?\n"
                    + "No global PATH, existing Python environments or packages will be changed.",
                    "Install Python", JOptionPane.OK_CANCEL_OPTION) != JOptionPane.OK_OPTION) return;
            int id=generation.incrementAndGet(); enable.accept(false);
            detail.setText("Downloading and verifying managed Python " + ManagedPython.VERSION + "…");
            Thread.startVirtualThread(() -> {
                try {
                    Path interpreter=ManagedPython.install();
                    SwingUtilities.invokeLater(() -> {
                        if(generation.get()!=id || !dialog.isDisplayable())return;
                        detail.setText("Python installed. Selecting interpreter…");
                        change.accept(interpreter);
                    });
                } catch(Exception failure) {
                    SwingUtilities.invokeLater(() -> {
                        if(generation.get()!=id || !dialog.isDisplayable())return;
                        detail.setText("Python installation failed: " + failure.getMessage()); enable.accept(true);
                    });
                }
            });
        });
        createEnvironment.addActionListener(e -> {
            if(project==null){detail.setText("Open a project folder first.");return;}
            String suggested=".venv";
            if(Files.exists(project.resolve(suggested),java.nio.file.LinkOption.NOFOLLOW_LINKS))suggested=".venv-frame";
            String name=JOptionPane.showInputDialog(dialog,"New environment folder in "+project+"\nExisting environments and packages are never replaced.",suggested);
            if(name==null)return;
            int id=generation.incrementAndGet();enable.accept(false);
            detail.setText("Validating base interpreter and creating a new virtual environment…");
            Thread.startVirtualThread(()->{
                try {
                    var selected=PythonInterpreters.resolve(project,null);
                    Path base=selected.usable()?selected.executable():ManagedPython.available();
                    if(base==null)throw new IOException("Select or install a working Python interpreter first. "+selected.problem());
                    Path created=ManagedPython.createEnvironment(project,name.strip(),base);
                    var requirements=ch.framedev.config.PythonPackageFixes.requirements(project);
                    if(requirements!=null) {
                        var approved=new java.util.concurrent.FutureTask<Boolean>(()->dialog.isDisplayable() &&
                            JOptionPane.showConfirmDialog(dialog,"Install the project requirements.txt in the newly created environment?\n"+created+"\nOnly proceed if you trust this project's requirements.","Install Python requirements",JOptionPane.OK_CANCEL_OPTION)==JOptionPane.OK_OPTION);
                        SwingUtilities.invokeLater(approved);
                        if(approved.get()) {
                            SwingUtilities.invokeLater(()->detail.setText("Installing project requirements into "+created));
                            try { ch.framedev.config.PythonPackageFixes.install(PythonInterpreters.validate(project,created,"New environment"),requirements); }
                            catch(Exception failure) { SwingUtilities.invokeLater(()->editor.notifyUser("Environment created; package installation failed",failure.getMessage(),true)); }
                        }
                    }
                    SwingUtilities.invokeLater(()->{
                        if(generation.get()!=id || !dialog.isDisplayable())return;
                        detail.setText("Virtual environment created. Selecting project interpreter…");
                        change.accept(created);
                    });
                }catch(Exception failure){
                    SwingUtilities.invokeLater(()->{
                        if(generation.get()!=id || !dialog.isDisplayable())return;
                        detail.setText("Could not create environment: "+failure.getMessage());enable.accept(true);
                    });
                }
            });
        });
        detail.setText("Checking Python interpreter…");
        Thread.startVirtualThread(() -> {
            var selection = PythonInterpreters.resolve(project,null);
            SwingUtilities.invokeLater(() -> {
                if (!dialog.isDisplayable() || generation.get()!=0) return;
                detail.setText(selection.usable() ? selection.source() + ": " + selection.executable() : selection.problem());
            });
        });
        return panel;
    }
    private record InstallRequest(String id,List<String> command,List<String> packages,
                                  List<ch.framedev.extensions.ExtensionContext.ManagedArtifact> artifacts) {}

    private static String provision(InstallRequest request) throws Exception {
        var declared=request.command();
        if(Yaml.read(Yaml.HOME.resolve("executables.yml")).data().containsKey(declared.getFirst())) {
            Runners.executable(declared.getFirst());
            return "using configured executable";
        }
        if(declared.getFirst().equals("jdtls")) {
            // The bundled Java server remains the canonical Java installation.
            if(ch.framedev.editor.BundledJdt.available())ch.framedev.editor.BundledJdt.ensure();
            else if(!installed(request.id(),declared)){
                Path root=Yaml.HOME.resolveSibling("tools");Files.createDirectories(root);installJava(root);
            }
        } else {
            // Explicit user retry intentionally bypasses due()'s automatic update throttle.
            ManagedLanguageServers.update(request.id(),declared,request.packages(),request.artifacts());
        }
        if(!installed(request.id(),declared))
            throw new IOException("No compatible managed server could be installed. Configure an existing executable for your platform.");
        return "executable available; open source to initialize";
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
