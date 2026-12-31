package ch.framedev.ui;

import static ch.framedev.config.InterfaceScale.px;

import ch.framedev.config.Platform;
import ch.framedev.editor.DocumentTab;
import ch.framedev.editor.SourceFormatter;

import com.google.gson.*;

import org.eclipse.lsp4j.*;
import org.eclipse.lsp4j.services.TextDocumentService;
import org.fife.ui.rsyntaxtextarea.RSyntaxDocument;
import org.fife.ui.rsyntaxtextarea.parser.*;

import java.awt.event.*;
import java.io.IOException;
import java.net.URI;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.*;

import javax.swing.*;
import javax.swing.Timer;

final class CodeTools {
    private final Editor e;
    private final Map<DocumentTab, Feedback> feedback = new LinkedHashMap<>();
    private final JList<ProjectTools.Item> problems = ProjectTools.list();
    private final JScrollPane panel = new JScrollPane(problems);

    CodeTools(Editor e) {
        this.e = e;
    }

    void applyTheme(ch.framedev.theme.Theme theme){theme.paintToolPanel(panel);}
    JScrollPane problemsPanel(){return panel;}
    void register() {
        var a = e.actions;
        a.register("definition", "Go to definition", this::definition);
        a.register("references", "Find All References", this::references);
        a.register("declaration", "Go to Declaration", this::declaration);
        a.register("typeDefinition", "Go to Type Definition", this::typeDefinition);
        a.register("implementation", "Go to Implementation", this::implementation);
        a.register("renameSymbol", "Rename symbol across project", this::rename);
        a.register("format", "Format document", this::format);
        a.register("formatWith", "Format document with...", () -> format(true));
        a.register("quickFix", "Quick fixes and imports…", this::fix);
        a.register(
                "problems",
                "Problems",
                () -> {
                    update();
                    e.terminals.panel("Problems", panel);
                });
    }

    private static Position position(DocumentTab d) {
        return new Position(
                d.area.getCaretLineNumber(),
                d.area.getCaretPosition() - d.area.getLineStartOffsetOfCurrentLine());
    }

    static int offset(DocumentTab d, Position p) {
        var root = d.area.getDocument().getDefaultRootElement();
        var line = root.getElement(p.getLine());
        int length = d.area.getDocument().getLength();
        if (line == null && p.getLine() == root.getElementCount() && p.getCharacter() == 0)
            return length;
        if (line == null
                || p.getCharacter() < 0
                || p.getCharacter() > line.getEndOffset() - line.getStartOffset())
            throw new IllegalArgumentException("Stale edit position");
        return Math.min(length, line.getStartOffset() + p.getCharacter());
    }

    private final class Feedback extends AbstractParser {
        final DocumentTab d;
        final Timer timer;
        final Timer hoverTimer = new Timer(350, event -> showHover());
        final Timer hideTimer = new Timer(260, event -> hideHover());
        List<Diagnostic> issues = List.of();
        Diagnostic hovered;
        JPanel hoverPanel;
        java.awt.Point hoverPoint;
        final MouseAdapter hoverMouse = new MouseAdapter() {
            @Override public void mouseMoved(MouseEvent event) {
                hoverPoint = event.getPoint();
                hoverTimer.restart();
                hideTimer.stop();
                if (hoverPanel != null && diagnosticAt(hoverPoint) != hovered) hideHover();
            }
            @Override public void mouseExited(MouseEvent event) { hoverTimer.stop(); hideTimer.restart(); }
            @Override public void mousePressed(MouseEvent event) { hideHover(); }
        };
        final KeyAdapter hoverKey = new KeyAdapter() {
            @Override public void keyPressed(KeyEvent event) { hideHover(); }
        };

        Diagnostic diagnosticAt(java.awt.Point point) {
            if (point == null || d.server == null) return null;
            int pos = d.area.viewToModel2D(point);
            for (Diagnostic diagnostic : issues) {
                try {
                    int start = offset(d, diagnostic.getRange().getStart());
                    int end = Math.max(start + 1, offset(d, diagnostic.getRange().getEnd()));
                    if (pos >= start && pos < end) {
                        var location = d.area.modelToView2D(pos);
                        if (location != null && Math.abs(location.getY() - point.y) < location.getHeight())
                            return diagnostic;
                    }
                } catch (IllegalArgumentException | javax.swing.text.BadLocationException ignored) {}
            }
            return null;
        }

        void installHover() {
            hoverTimer.setRepeats(false);
            hideTimer.setRepeats(false);
            d.area.addMouseMotionListener(hoverMouse);
            d.area.addMouseListener(hoverMouse);
            d.area.addKeyListener(hoverKey);
            ToolTipManager.sharedInstance().unregisterComponent(d.area);
        }

        void hideHover() {
            hoverTimer.stop();
            hideTimer.stop();
            if (hoverPanel != null) {
                var parent = hoverPanel.getParent();
                if (parent != null) { parent.remove(hoverPanel); parent.repaint(); }
                hoverPanel = null;
            }
            hovered = null;
        }

        void showHover() {
            if (feedback.get(d) != this || !d.area.isShowing() || d.completion.isPopupVisible()) return;
            Diagnostic diagnostic = diagnosticAt(hoverPoint);
            if (diagnostic == null) { hideHover(); return; }
            if (hoverPanel != null && diagnostic == hovered) return;
            hideHover();
            hovered = diagnostic;
            var layer = d.area.getRootPane().getLayeredPane();
            var card = new JPanel(new java.awt.BorderLayout(6, 5));
            card.setName("diagnosticHover");
            card.setFocusable(false);
            card.setBorder(BorderFactory.createCompoundBorder(
                    BorderFactory.createLineBorder(e.config.theme.color("accent")),
                    BorderFactory.createEmptyBorder(px(8), px(10), px(6), px(10))));
            String severity = diagnostic.getSeverity() == null ? "Problem" : diagnostic.getSeverity().toString();
            var message = new JTextArea(severity + ": " + diagnostic.getMessage()
                    + (diagnostic.getSource() == null ? "" : " (" + diagnostic.getSource() + ")"));
            message.setName("diagnosticMessage");
            message.setEditable(false);
            message.setFocusable(false);
            message.setLineWrap(true);
            message.setWrapStyleWord(true);
            message.setFont(d.area.getFont());
            card.add(message, java.awt.BorderLayout.CENTER);
            var buttons = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT, 4, 0));
            var view = new JButton("View Problem");
            view.setFocusable(false);
            view.addActionListener(event -> {
                hideHover();
                e.select(d);
                d.area.setCaretPosition(offset(d, diagnostic.getRange().getStart()));
                update();
                e.terminals.panel("Problems", panel);
            });
            var fix = new JButton("Quick Fix...");
            fix.setName("diagnosticQuickFix");
            fix.setFocusable(false);
            fix.addActionListener(event -> {
                hideHover();
                if (feedback.get(d) != this || !issues.contains(diagnostic)) return;
                e.select(d);
                d.area.setCaretPosition(offset(d, diagnostic.getRange().getStart()));
                fix(d, List.of(diagnostic), diagnostic.getRange());
            });
            var copy = new JButton("Copy");
            copy.setFocusable(false);
            copy.addActionListener(event -> java.awt.Toolkit.getDefaultToolkit().getSystemClipboard()
                    .setContents(new java.awt.datatransfer.StringSelection(diagnostic.getMessage()), null));
            buttons.add(view); buttons.add(fix); buttons.add(copy);
            card.add(buttons, java.awt.BorderLayout.SOUTH);
            var stay = new MouseAdapter() {
                @Override public void mouseEntered(MouseEvent event) { hideTimer.stop(); }
                @Override public void mouseExited(MouseEvent event) { hideTimer.restart(); }
            };
            card.addMouseListener(stay); message.addMouseListener(stay); buttons.addMouseListener(stay);
            view.addMouseListener(stay); fix.addMouseListener(stay); copy.addMouseListener(stay);
            e.config.theme.paintToolPanel(card);
            int width = Math.min(520, Math.max(180, layer.getWidth() - 16));
            message.setSize(width - 24, Short.MAX_VALUE);
            int height = Math.min(layer.getHeight(), Math.max(75, message.getPreferredSize().height + 49));
            var pos = SwingUtilities.convertPoint(d.area, hoverPoint, layer);
            int x = Math.clamp(pos.x, 0, Math.max(0, layer.getWidth() - width));
            int y = pos.y >= height + 12 ? pos.y - height - 9 : Math.min(pos.y + 20, Math.max(0, layer.getHeight() - height));
            hoverPanel = card;
            layer.add(card, JLayeredPane.POPUP_LAYER);
            card.setBounds(x, y, width, height);
            card.revalidate();
            layer.repaint();
        }

        void uninstallHover() {
            hideHover();
            d.area.removeMouseListener(hoverMouse);
            d.area.removeMouseMotionListener(hoverMouse);
            d.area.removeKeyListener(hoverKey);
            ToolTipManager.sharedInstance().registerComponent(d.area);
        }

        Feedback(DocumentTab d) {
            this.d = d;
            timer =
                    new Timer(
                            450,
                            a -> {
                                if (d.server != null
                                        && d.area.getDocument().getLength() <= 1_000_000)
                                    d.server.sync(d.area.getText());
                            });
            timer.setRepeats(false);
        }

        void publish(List<Diagnostic> values) {
            if (timer.isRunning() || feedback.get(d) != this) return;
            issues = values;
            d.area.forceReparsing(this);
            update();
        }

        @Override
        public ParseResult parse(RSyntaxDocument doc, String style) {
            var result = new DefaultParseResult(this);
            result.setParsedLines(0, d.area.getLineCount() - 1);
            for (var issue : issues) {
                try {
                    int start = offset(d, issue.getRange().getStart()),
                            end = offset(d, issue.getRange().getEnd());
                    if (start >= doc.getLength()) continue;
                    var notice =
                            new DefaultParserNotice(
                                    this,
                                    issue.getMessage(),
                                    issue.getRange().getStart().getLine(),
                                    start,
                                    Math.max(1, end - start));
                    notice.setLevel(
                            issue.getSeverity() == DiagnosticSeverity.Error
                                    ? ParserNotice.Level.ERROR
                                    : issue.getSeverity() == DiagnosticSeverity.Warning
                                            ? ParserNotice.Level.WARNING
                                            : ParserNotice.Level.INFO);
                    result.addNotice(notice);
                } catch (IllegalArgumentException ignored) {
                }
            }
            return result;
        }
    }

    void attach(DocumentTab d) {
        boolean first = !Boolean.TRUE.equals(d.area.getClientProperty("navigation"));
        if (first) {
            d.area.putClientProperty("navigation", true);
            installNavigationMenu(d);
            d.area.addMouseListener(
                    new MouseAdapter() {
                        public void mouseClicked(MouseEvent event) {
                            if ((Platform.MAC ? event.isMetaDown() : event.isControlDown())
                                    && SwingUtilities.isLeftMouseButton(event)) {
                                e.select(d);
                                d.area.setCaretPosition(
                                        Math.max(0, d.area.viewToModel2D(event.getPoint())));
                                definition();
                            }
                        }
                    });
        }
        detach(d);
        var f = new Feedback(d);
        feedback.put(d, f);
        if (d.server != null) {
            d.area.addParser(f);
            d.server.listen(f::publish);
            f.installHover();
            f.timer.restart();
            d.completion.accepted = item -> imports(d, item);
        }
    }

    void detach(DocumentTab d) {
        var f = feedback.remove(d);
        if (f != null) {
            f.timer.stop();
            f.uninstallHover();
            d.area.removeParser(f);
            update();
        }
        d.completion.accepted = null;
    }

    void changed(DocumentTab d) {
        var f = feedback.get(d);
        if (f != null && d.server != null) {
            f.hideHover();
            if (!f.issues.isEmpty()) {
                f.issues = List.of();
                update();
            }
            f.timer.restart();
        }
    }

    void update() {
        var hits = new ArrayList<ProjectTools.Item>();
        feedback.forEach(
                (d, f) -> {
                    for (var issue : f.issues) {
                        var p = issue.getRange().getStart();
                        hits.add(
                                e.project.hit(
                                        e.projectDirectory(),
                                        d.path,
                                        p.getLine(),
                                        p.getCharacter(),
                                        issue.getSeverity()
                                                + " · "
                                                + issue.getMessage().replace('\n', ' ')));
                    }
                });
        if (hits.isEmpty())
            hits.add(new ProjectTools.Item("No reported problems in open files", () -> {}));
        problems.setListData(hits.toArray(ProjectTools.Item[]::new));
    }

    private <T> void request(
            DocumentTab d,
            BiFunction<TextDocumentService, TextDocumentIdentifier, CompletableFuture<T>> op,
            Consumer<T> display) {
        if (d.server == null) {
            e.status.setText("No server configured for " + d.language);
            return;
        }
        var server = d.server;
        int rev = d.revision;
        e.status.setText("Waiting for " + d.language + " server…");
        var epoch = new java.util.concurrent.atomic.AtomicLong(-1);
        server.query(d.area.getText(), (service,id) -> {
                    epoch.set(server.connectionGeneration());
                    return op.apply(service,id);
                }, 45)
                .whenCompleteAsync(
                        (value, error) -> {
                            if (d.server != server || !feedback.containsKey(d)) return;
                            if (rev != d.revision) {
                                e.status.setText("Document changed · retry command");
                                return;
                            }
                            if (error != null) {
                                e.status.setText("Server unavailable or command unsupported");
                                e.status.setToolTipText(error.toString());
                                return;
                            }
                            if (epoch.get() < 0 || epoch.get() != server.connectionGeneration()) {
                                e.status.setText("Language server reconnected; retry command");
                                return;
                            }
                            e.status();
                            if (value == null) {
                                e.status.setText("No result");
                                return;
                            }
                            try {
                                display.accept(value);
                            } catch (Exception ex) {
                                e.error(ex);
                            }
                        },
                        SwingUtilities::invokeLater);
    }

    private void installNavigationMenu(DocumentTab d) {
        JPopupMenu popup = d.area.getPopupMenu();
        if (popup == null) return;
        var navigate = new JMenu("Navigate");
        for (String[] option : new String[][] {
            {"Go to Definition", "definition"}, {"Go to Declaration", "declaration"},
            {"Go to Type Definition", "typeDefinition"}, {"Go to Implementation", "implementation"},
            {"Find All References", "references"}, {"Rename Symbol...", "renameSymbol"}, {"Quick Fix...", "quickFix"}
        }) {
            var item = new JMenuItem(option[0]);
            item.addActionListener(event -> { e.select(d); e.actions.get(option[1]).actionPerformed(event); });
            navigate.add(item);
        }
        popup.addSeparator();
        popup.add(navigate);
        var contributed=new JMenu("Extension Actions");contributed.setVisible(false);popup.add(contributed);
        popup.addPopupMenuListener(new javax.swing.event.PopupMenuListener() {
            public void popupMenuWillBecomeVisible(javax.swing.event.PopupMenuEvent event) {
                navigate.setEnabled(d.server != null);contributed.removeAll();
                Workspace.addExtensionActions(contributed,e.actions.values().stream()
                        .filter(action->Boolean.TRUE.equals(action.getValue(Workspace.EXTENSION_CONTEXT))).toList(),action->{
                    var item=new JMenuItem(String.valueOf(action.getValue(Action.NAME)),(Icon)action.getValue(Action.SMALL_ICON));item.setEnabled(action.isEnabled());
                    item.addActionListener(click->{e.select(d);action.actionPerformed(click);});return item;
                });
                contributed.setVisible(contributed.getItemCount()>0);
            }
            public void popupMenuWillBecomeInvisible(javax.swing.event.PopupMenuEvent event) {}
            public void popupMenuCanceled(javax.swing.event.PopupMenuEvent event) {}
        });
        d.area.addMouseListener(new MouseAdapter() {
            private void selectAt(MouseEvent event) {
                if (event.isPopupTrigger() && d.area.getSelectionStart() == d.area.getSelectionEnd()) {
                    d.area.setCaretPosition(Math.max(0, d.area.viewToModel2D(event.getPoint())));
                }
            }
            @Override public void mousePressed(MouseEvent event) { selectAt(event); }
            @Override public void mouseReleased(MouseEvent event) { selectAt(event); }
        });
    }

    void definition() {
        var d = e.current();
        if (d == null) return;
        var p = position(d);
        request(d, (s, id) -> s.definition(new DefinitionParams(id, p)), value -> locationResult(d, "Definitions", value));
    }

    void declaration() {
        var d = e.current(); if (d == null) return;
        request(d, (s,id) -> s.declaration(new DeclarationParams(id,position(d))), value -> locationResult(d,"Declarations",value));
    }

    void typeDefinition() {
        var d = e.current(); if (d == null) return;
        request(d, (s,id) -> s.typeDefinition(new TypeDefinitionParams(id,position(d))), value -> locationResult(d,"Type definitions",value));
    }

    void implementation() {
        var d = e.current(); if (d == null) return;
        request(d, (s,id) -> s.implementation(new ImplementationParams(id,position(d))), value -> locationResult(d,"Implementations",value));
    }

    void references() {
        var d = e.current(); if (d == null) return;
        var p = position(d);
        WorkspaceRefactor.snapshots(e, d);
        request(d, (s,id) -> s.references(new ReferenceParams(id,p,new ReferenceContext(true))),
                values -> ReferenceResults.show(e, d, values, location -> openClassReference(d, location)));
    }

    private void locationResult(DocumentTab d, String title,
            org.eclipse.lsp4j.jsonrpc.messages.Either<List<? extends Location>, List<? extends LocationLink>> value) {
        if (value.isLeft()) locations(d,title,value.getLeft(),true);
        else locations(d,title,value.getRight().stream()
                .map(link -> new Location(link.getTargetUri(),link.getTargetSelectionRange())).toList(),true);
    }

    private void locations(DocumentTab source, String title, List<? extends Location> values, boolean jump) {
        var hits = new ArrayList<ProjectTools.Item>();
        for (var loc : values) {
            var uri = URI.create(loc.getUri());
            var pos = loc.getRange().getStart();
            if ("jdt".equals(uri.getScheme())) {
                hits.add(new ProjectTools.Item(uri.getPath() + ":" + (pos.getLine()+1), () -> openClassReference(source,loc)));
                continue;
            }
            if (!"file".equals(uri.getScheme())) continue;
            var hit = e.project.hit(e.projectDirectory(),Path.of(uri),pos.getLine(),pos.getCharacter(),"");
            hits.add(new ProjectTools.Item(hit.label(), () -> {
                hit.action().run();
                var target = e.current();
                if (target != null && jump) try {
                    target.area.select(offset(target,loc.getRange().getStart()),offset(target,loc.getRange().getEnd()));
                } catch (IllegalArgumentException ignored) {}
            }));
        }
        if (hits.isEmpty()) { e.status.setText("No " + title.toLowerCase(Locale.ROOT) + " available"); return; }
        if (jump && hits.size() == 1) hits.getFirst().action().run();
        else ProjectTools.results(e,title,hits);
    }

    private void openClassReference(DocumentTab source, Location location) {
        if (source.server == null) return;
        e.status.setText("Opening library source...");
        String editedText = source.area.getText();
        int point = source.area.getCaretPosition(), left = point, right = point;
        while (left > 0 && Character.isJavaIdentifierPart(editedText.charAt(left-1))) left--;
        while (right < editedText.length() && Character.isJavaIdentifierPart(editedText.charAt(right))) right++;
        final String symbol = editedText.substring(left,right);
        source.server.classFileContents(location.getUri()).whenCompleteAsync((text, error) -> {
            if (error != null || text == null || text.isBlank()) {
                e.status.setText("Library source unavailable");
                return;
            }
            String path = URI.create(location.getUri()).getPath();
            String title = path.substring(path.lastIndexOf('/')+1);
            DocumentTab target;
            try { target=e.openReadOnlySource(title,location.getUri(),text); }
            catch (IOException ex) { e.error(ex); return; }
            var area=target.area;
            try {
                int start = textOffset(area,location.getRange().getStart());
                int end = textOffset(area,location.getRange().getEnd());
                area.select(start,Math.max(start,end));
                if (!symbol.isBlank() && (area.getSelectedText()==null || !area.getSelectedText().contains(symbol))) {
                    var match=java.util.regex.Pattern.compile("\\b"+java.util.regex.Pattern.quote(symbol)+"\\s*\\(").matcher(text);
                    if (match.find()) area.select(match.start(),match.start()+symbol.length());
                }
            } catch (Exception ignored) { area.setCaretPosition(0); }
            area.requestFocusInWindow();
            try { area.scrollRectToVisible(area.modelToView2D(area.getCaretPosition()).getBounds()); } catch(Exception ignored) {}
            e.status.setText("Opened " + title);
        },SwingUtilities::invokeLater);
    }

    private static int textOffset(org.fife.ui.rsyntaxtextarea.RSyntaxTextArea area, Position position) throws javax.swing.text.BadLocationException {
        return Math.min(area.getDocument().getLength(),area.getLineStartOffset(position.getLine()) + position.getCharacter());
    }
    void rename() {
        var d = e.current();
        if (d == null || d.readOnly() || d.path == null || d.server == null) {
            e.status.setText("Open an editable source file with language-server support");
            return;
        }
        var p = position(d);
        String source = d.area.getText();
        int revision = d.revision;
        int left = d.area.getCaretPosition(), right = left;
        while (left > 0 && Character.isJavaIdentifierPart(source.charAt(left - 1))) left--;
        while (right < source.length() && Character.isJavaIdentifierPart(source.charAt(right))) right++;
        String originalName = source.substring(left, right);
        String name = (String) JOptionPane.showInputDialog(e, "New symbol name",
                "Rename Symbol", JOptionPane.PLAIN_MESSAGE, null, null, originalName);
        if (name == null || name.isBlank() || name.equals(originalName)) return;
        if (!name.equals(name.strip()) || revision != d.revision) {
            e.status.setText("Invalid symbol name or changed document; retry rename");
            return;
        }
        try {
            Path root = WorkspaceRefactor.scope(e, d);
            WorkspaceRefactor.checkedPath(root, d.path.toUri().toString(), true);
            var snapshots = WorkspaceRefactor.snapshots(e, d);
            var server = d.server;
            long startedAt = System.currentTimeMillis();
            e.status.setText("Finding semantic changes across project...");
            var epoch = new java.util.concurrent.atomic.AtomicLong(-1);
            server.rename(source, p, name, epoch::set).whenCompleteAsync((edit, error) -> {
                if (d.server != server || !feedback.containsKey(d)) return;
                if (error != null) {
                    e.status.setText("Rename unavailable: " + Objects.toString(error.getCause(), error.toString()));
                    return;
                }
                if (edit == null) { e.status.setText("No safe rename available"); return; }
                try {
                    if (epoch.get() < 0 || epoch.get() != server.connectionGeneration()
                            || !root.equals(WorkspaceRefactor.scope(e,d)) || revision != d.revision)
                        throw new IOException("Project or document changed during rename");
                    var plan = WorkspaceRefactor.plan(root, edit, snapshots, startedAt);
                    if ("java".equalsIgnoreCase(d.language))
                        plan = WorkspaceRefactor.completeJavaTypeMove(root, plan, originalName, name);
                    if (plan.targets().isEmpty()) { e.status.setText("No changes"); return; }
                    if (!WorkspaceRefactor.preview(e, root, plan, "Rename Symbol: " + name)) {
                        e.status.setText("Rename cancelled; no changes made");
                        return;
                    }
                    if (epoch.get() != server.connectionGeneration())
                        throw new IOException("Language server reconnected while preview was open; retry rename.");
                    WorkspaceRefactor.apply(e, plan, d);
                } catch (Exception ex) { e.error(ex); }
            }, SwingUtilities::invokeLater);
        } catch (Exception ex) { e.error(ex); }
    }

    void format() { format(false); }

    void format(boolean choose) {
        var d = e.current();
        if (d == null || d.readOnly()) return;
        var available = e.formatters(d.language);
        ExtensionHost.FormatterEntry selected = null;
        if (!available.isEmpty()) {
            if (choose || available.size() > 1) {
                var names = new ArrayList<String>(); names.add("Built-in / language server");
                available.forEach(f -> names.add(f.title()));
                Object pick = JOptionPane.showInputDialog(e,"Select formatter","Format document with",JOptionPane.PLAIN_MESSAGE,null,names.toArray(),names.get(1));
                if (pick == null) return;
                int index = names.indexOf(pick);
                if (index>0) selected=available.get(index-1);
            } else selected=available.getFirst();
        }
        var formatter = selected;
        var source = d.area.getText();
        int revision = d.revision;
        String language = d.language;
        int width = d.area.getTabSize();
        e.status.setText("Formatting " + language + "…");
        record FormatResult(String text, Exception failure) {}
        ProjectTools.background(
                e,
                () -> {
                    try {
                        return new FormatResult(formatter == null ? SourceFormatter.format(language, source, width) : formatter.formatter().format(source,width),null);
                    } catch (NoSuchFileException missing) {
                        return new FormatResult(null,null);
                    } catch (Exception failure) {
                        return new FormatResult(null,failure);
                    }
                },
                formatted -> {
                    if (!feedback.containsKey(d)
                            || d.revision != revision
                            || !language.equals(d.language)
                            || (formatter != null && !e.formatters(language).contains(formatter))) {
                        e.status.setText("Formatting skipped · document changed");
                        return;
                    }
                    if (formatted.failure()!=null) {
                        e.status.setText("Formatting failed: " + language);
                        e.error(new IOException("Cannot format "+language+": "+Objects.toString(formatted.failure().getMessage(),formatted.failure().toString()),formatted.failure()));
                        return;
                    }
                    String result=formatted.text();
                    if (result == null) {
                        fallback(d);
                        return;
                    }
                    if (source.equals(result)) {
                        e.status.setText("Already formatted");
                        return;
                    }
                    int line = d.area.getCaretLineNumber(),
                            col =
                                    d.area.getCaretPosition()
                                            - d.area.getLineStartOffsetOfCurrentLine();
                    d.area.beginAtomicEdit();
                    try {
                        d.area.replaceRange(result, 0, source.length());
                        var lines = d.area.getDocument().getDefaultRootElement();
                        var row = lines.getElement(Math.min(lines.getElementCount() - 1, line));
                        d.area.setCaretPosition(
                                Math.min(row.getStartOffset() + col, row.getEndOffset() - 1));
                    } finally {
                        d.area.endAtomicEdit();
                    }
                    e.status.setText("Formatted · " + d.title());
                });
    }

    private void fallback(DocumentTab d) {
        // JSON/XML/YAML always have built-in implementations; never route a failed
        // parser through a lenient fallback that could modify invalid input.
        if (Set.of("JSON","XML","YAML").contains(d.language.toUpperCase(Locale.ROOT))) {
            e.status.setText("No applicable formatter for " + d.language);
            return;
        }
        int size = d.area.getTabSize();
        request(
                d,
                (s, id) ->
                        s.formatting(
                                new DocumentFormattingParams(
                                        id, new FormattingOptions(size, true))),
                edits -> apply(d, edits));
    }

    private void imports(DocumentTab d, CompletionItem item) {
        if (item.getAdditionalTextEdits() != null && !item.getAdditionalTextEdits().isEmpty()) {
            apply(d, item.getAdditionalTextEdits());
            return;
        }
        if (item.getData() == null || d.server == null) return;
        var server = d.server;
        long epoch = server.connectionGeneration();
        if (epoch < 0) return;
        int rev = d.revision;
        server.query(d.area.getText(), (s, id) -> {
                    if (epoch != server.connectionGeneration())
                        return CompletableFuture.failedFuture(new IllegalStateException("Completion server reconnected"));
                    return s.resolveCompletionItem(item);
                })
                .thenAcceptAsync(
                        resolved -> {
                            if (rev != d.revision
                                    || server != d.server
                                    || epoch != server.connectionGeneration()
                                    || !feedback.containsKey(d)
                                    || resolved == null) return;
                            if (resolved.getAdditionalTextEdits() != null)
                                apply(d, resolved.getAdditionalTextEdits());
                        },
                        SwingUtilities::invokeLater);
    }

    void fix() {
        var d = e.current();
        if (d == null || !feedback.containsKey(d)) return;
        var p = position(d);
        var diagnostics =
                feedback.get(d).issues.stream()
                        .filter(
                                i ->
                                        i.getRange().getStart().getLine() <= p.getLine()
                                                && i.getRange().getEnd().getLine() >= p.getLine())
                        .toList();
        var range = diagnostics.isEmpty() ? new Range(p, p) : diagnostics.getFirst().getRange();
        fix(d, diagnostics, range);
    }

    void fix(DocumentTab d, List<Diagnostic> diagnostics, Range range) {
        Path root = ch.framedev.config.PythonInterpreters.workspace(e.projectDirectory(), d.path);
        var packages = new LinkedHashMap<String,ch.framedev.config.PythonPackageFixes.Fix>();
        request(
                d,
                (s, id) -> {
                    var response=s.codeAction(new CodeActionParams(id, range, new CodeActionContext(diagnostics)));
                    return "python".equalsIgnoreCase(d.language)
                        ? response.handle((result,failure)->result==null?List.of():result)
                        : response;
                },
                values -> {
                    var actions = new LinkedHashMap<String, WorkspaceEdit>();
                    if ("python".equalsIgnoreCase(d.language)) {
                        try { for (var fix : ch.framedev.config.PythonPackageFixes.fixes(root, diagnostics)) packages.put(fix.title(), fix); }
                        catch (IOException failure) { e.notifyUser("Python requirements", failure.getMessage(), true); }
                    }
                    for (var entry : values) {
                        var action = entry.getRight();
                        var command = entry.isLeft() ? entry.getLeft() : action.getCommand();
                        if (action != null && action.getEdit() != null)
                            actions.put(uniqueActionTitle(actions, action.getTitle()), action.getEdit());
                        else if (command != null
                                && "java.apply.workspaceEdit".equals(command.getCommand())
                                && !command.getArguments().isEmpty()) {
                            var gson = new Gson();
                            actions.put(
                                    uniqueActionTitle(actions, command.getTitle()),
                                    gson.fromJson(
                                            gson.toJsonTree(command.getArguments().getFirst()),
                                            WorkspaceEdit.class));
                        }
                    }
                    for (String title : packages.keySet()) actions.putIfAbsent(title,null);
                    if (actions.isEmpty()) {
                        e.status.setText("No applicable text fixes");
                        return;
                    }
                    var server = d.server;
                    long epoch = server == null ? -1 : server.connectionGeneration();
                    int revision = d.revision;
                    var pick =
                            JOptionPane.showInputDialog(
                                    e,
                                    "Apply a fix",
                                    "Quick fixes",
                                    JOptionPane.PLAIN_MESSAGE,
                                    null,
                                    actions.keySet().toArray(),
                                    actions.keySet().iterator().next());
                    if (pick != null && server != null && d.server == server && epoch >= 0
                            && epoch == server.connectionGeneration() && revision == d.revision)
                        { if (actions.get(pick)==null && packages.containsKey(pick)) installPythonPackage(d,root,packages.get(pick)); else workspace(d, actions.get(pick)); }
                    else if (pick != null) e.status.setText("Document or language server changed; retry Quick Fix");
                });
    }

    private boolean installingPython;
    private void installPythonPackage(DocumentTab d, Path root, ch.framedev.config.PythonPackageFixes.Fix fix) {
        if (installingPython) { e.status.setText("Python installation already running"); return; }
        if ("".equals(fix.packagePin())) {
            String input=JOptionPane.showInputDialog(e,"Enter the exact trusted Python distribution name (or name==version). Import and distribution names can differ.");
            if(input==null)return;
            try { installPythonPackage(d,root,ch.framedev.config.PythonPackageFixes.distribution(fix,input)); }
            catch(IOException failure) { e.notifyUser("Python package",failure.getMessage(),true); }
            return;
        }
        installingPython=true;
        e.status.setText("Checking Python interpreter...");
        Thread.startVirtualThread(() -> {
            var selected = ch.framedev.config.PythonInterpreters.resolve(root,d.path);
            SwingUtilities.invokeLater(() -> {
                if (!e.isDisplayable()) { installingPython=false; return; }
                if (!selected.usable()) { installingPython=false; e.notifyUser("Python interpreter",selected.problem(),true,"Select interpreter",()->ServerManager.show(e,"python")); return; }
                if (JOptionPane.showConfirmDialog(e,"Run pip install " + String.join(" ",fix.arguments())+"?\nInterpreter: "+selected.executable()+"\nProject: "+root+"\nA newly installed distribution may be recorded in requirements.txt. Only proceed if you trust these packages and requirements.","Install Python dependencies",JOptionPane.OK_CANCEL_OPTION)!=JOptionPane.OK_OPTION) { installingPython=false; return; }
                e.projectStatus("Installing Python dependencies...",false);
                Thread.startVirtualThread(() -> {
                    Exception error=null;
                    try {
                        var current=ch.framedev.config.PythonInterpreters.resolve(root,d.path);
                        if (!current.usable() || !selected.executable().equals(current.executable())) throw new IOException("Interpreter changed. Retry Quick Fix.");
                        ch.framedev.config.PythonPackageFixes.install(current,fix);
                    } catch(Exception failure) { error=failure; }
                    var result=error;
                    SwingUtilities.invokeLater(()->{
                        installingPython=false;
                        if(!e.isDisplayable())return;
                        if(result==null) { e.refreshLanguageSupport(); e.projectStatus("Python dependencies installed; reindexing...",true); e.notifyUser("Python dependencies","Installation complete.",false); }
                        else { e.projectStatus("Python dependency installation failed",true); e.notifyUser("Python dependency installation failed",result.getMessage(),true); }
                    });
                });
            });
        });
    }
    static String uniqueActionTitle(Map<String, WorkspaceEdit> actions, String title) {
        String result = title;
        for (int index = 2; actions.containsKey(result); index++) result = title + " (" + index + ")";
        return result;
    }

    void workspace(DocumentTab original, WorkspaceEdit edit) {
        var files = new LinkedHashMap<String, List<TextEdit>>();
        if (edit.getChanges() != null) files.putAll(edit.getChanges());
        if (edit.getDocumentChanges() != null)
            for (var change : edit.getDocumentChanges()) {
                if (change.isRight())
                    throw new IllegalArgumentException("This edit requires filesystem changes");
                var doc = change.getLeft();
                files.put(doc.getTextDocument().getUri(), doc.getEdits());
            }
        if (files.isEmpty()) {
            e.status.setText("No changes");
            return;
        }
        var changes = new LinkedHashMap<DocumentTab, List<Replacement>>();
        if (files.size() > 1
                && JOptionPane.showConfirmDialog(
                                e,
                                "Apply edits in " + files.size() + " tabs? Review before saving.",
                                "Project edits",
                                JOptionPane.OK_CANCEL_OPTION)
                        != 0) return;
        for (var entry : files.entrySet()) {
            var path = Path.of(URI.create(entry.getKey()));
            try {
                path = path.toRealPath();
            } catch (Exception ex) {
                e.error(ex);
                return;
            }
            if (!path.equals(original.path) && !path.startsWith(e.projectDirectory()))
                throw new IllegalArgumentException("Edit outside project: " + path);
            e.open(path);
            var d = e.current();
            if (!path.equals(d.path)) return;
            changes.put(d, prepare(d, entry.getValue()));
        }
        changes.forEach(CodeTools::replace);
        e.select(original);
    }

    record Replacement(int start, int end, String text) {}

    static List<Replacement> prepare(DocumentTab d, List<? extends TextEdit> edits) {
        var plan = new ArrayList<Replacement>();
        for (var edit : edits)
            plan.add(
                    new Replacement(
                            offset(d, edit.getRange().getStart()),
                            offset(d, edit.getRange().getEnd()),
                            edit.getNewText().replace("\r\n", "\n")));
        plan.sort(
                Comparator.comparingInt(Replacement::start)
                        .thenComparingInt(Replacement::end)
                        .reversed());
        int limit = d.area.getDocument().getLength();
        for (var item : plan) {
            if (item.end > limit || item.end < item.start)
                throw new IllegalArgumentException("Overlapping edits");
            limit = item.start;
        }
        return plan;
    }

    static void replace(DocumentTab d, List<Replacement> plan) {
        d.area.beginAtomicEdit();
        try {
            for (var item : plan) d.area.replaceRange(item.text, item.start, item.end);
        } finally {
            d.area.endAtomicEdit();
        }
    }

    static void apply(DocumentTab d, List<? extends TextEdit> edits) {
        replace(d, prepare(d, edits));
    }
}
