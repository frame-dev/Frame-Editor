package ch.framedev.editor;

import ch.framedev.config.Completions.Vocabulary;

import org.eclipse.lsp4j.CompletionItem;
import org.eclipse.lsp4j.CompletionItemKind;
import org.eclipse.lsp4j.InsertTextFormat;
import org.eclipse.lsp4j.Position;
import org.fife.ui.autocomplete.*;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.fife.ui.rsyntaxtextarea.TokenTypes;

import java.awt.Component;
import java.util.*;
import java.util.regex.Pattern;

import javax.swing.*;
import javax.swing.text.*;

public final class CodeCompletion extends AutoCompletion {
    private LanguageServers.Document server;
    private SnippetNavigation snippet;
    private InlineCompletionPopup inline;
    private long requestGeneration;
    private final java.awt.event.KeyAdapter inputGuard = new java.awt.event.KeyAdapter() {
        @Override public void keyPressed(java.awt.event.KeyEvent e) {
            if (e.getKeyCode() == java.awt.event.KeyEvent.VK_ESCAPE) invalidateRequest();
        }
    };
    private final javax.swing.event.DocumentListener inputChanges = new javax.swing.event.DocumentListener() {
        public void insertUpdate(javax.swing.event.DocumentEvent event) { invalidateRequest(); }
        public void removeUpdate(javax.swing.event.DocumentEvent event) { invalidateRequest(); }
        public void changedUpdate(javax.swing.event.DocumentEvent event) {}
    };
    // Swing/RSyntax can deliver a second caret notification during layout or
    // highlighting after the editor position has already been committed. Only
    // a real dot/mark change invalidates a request; text edits still cancel.
    private int caretDot = -1, caretMark = -1;
    private final javax.swing.event.CaretListener caretGuard = event -> {
        if (caretDot == event.getDot() && caretMark == event.getMark()) return;
        caretDot = event.getDot();
        caretMark = event.getMark();
        invalidateRequest();
    };
    private final java.awt.event.FocusAdapter focusGuard = new java.awt.event.FocusAdapter() {
        @Override public void focusLost(java.awt.event.FocusEvent event) { invalidateRequest(); }
    };

    private void invalidateRequest() {
        requestGeneration++;
        if (server != null) server.cancelCompletion();
        ((Provider) getCompletionProvider()).serverItems = List.of();
    }

    public java.util.function.Consumer<CompletionItem> accepted;
    public java.util.function.Consumer<String> status = ignored -> {};

    public CodeCompletion() {
        super(new Provider());
        setAutoActivationDelay(180);
        setAutoCompleteSingleChoices(false);
        setChoicesWindowSize(330, 190);
        setListCellRenderer(
                new DefaultListCellRenderer() {
                    @Override
                    public Component getListCellRendererComponent(
                            JList<?> list,
                            Object value,
                            int index,
                            boolean selected,
                            boolean focus) {
                        if (!(value instanceof BasicCompletion c))
                            return super.getListCellRendererComponent(
                                    list, value, index, selected, focus);
                        putClientProperty("html.disable", true);
                        super.getListCellRendererComponent(
                                list,
                                rowLabel(c),
                                index,
                                selected,
                                focus);
                        setToolTipText(c.getShortDescription());
                        setBorder(BorderFactory.createEmptyBorder(4, 10, 4, 10));
                        return this;
                    }
                });
    }

    static String rowLabel(BasicCompletion completion) {
        String label = completion.getInputText();
        if (completion instanceof ServerProposal proposal && proposal.item.getLabelDetails() != null) {
            String detail = proposal.item.getLabelDetails().getDetail();
            if (detail != null && detail.startsWith("(") && !label.contains("(")) label += detail;
        }
        return label.replaceAll("[\\r\\n\\t]+", " ");
    }

    @Override
    public void install(JTextComponent component) {
        super.install(component);
        component.addKeyListener(inputGuard);
        component.getDocument().addDocumentListener(inputChanges);
        caretDot = component.getCaret().getDot();
        caretMark = component.getCaret().getMark();
        component.addCaretListener(caretGuard);
        component.addFocusListener(focusGuard);
        if (component instanceof RSyntaxTextArea area) {
            inline = new InlineCompletionPopup(area, getListCellRenderer(),
                    () -> getCompletionProvider().getCompletions(area), this::insertCompletion, this::documentation);
        }
    }

    private java.util.concurrent.CompletableFuture<String> documentation(Completion completion) {
        if (!(completion instanceof ServerProposal proposal)) {
            String summary = completion.getSummary();
            if (summary != null && summary.stripLeading().startsWith("<html")) summary = org.jsoup.Jsoup.parse(summary).text();
            return java.util.concurrent.CompletableFuture.completedFuture(summary);
        }
        String existing = documentationText(proposal.item);
        if (existing != null || server == null || proposal.epoch != server.connectionGeneration()
                || getTextComponent() == null || !proposal.snapshot.equals(getTextComponent().getText())
                || proposal.caret != getTextComponent().getCaretPosition())
            return java.util.concurrent.CompletableFuture.completedFuture(existing == null ? proposal.getShortDescription() : existing);
        var doc = server;
        return doc.query(proposal.snapshot, (service, id) -> service.resolveCompletionItem(proposal.item))
                .handle((resolved, error) -> {
                    String text = error == null && resolved != null ? documentationText(resolved) : null;
                    return text == null ? proposal.getShortDescription() : text;
                });
    }

    static String documentationText(CompletionItem item) {
        var value = item.getDocumentation();
        if (value == null) return null;
        return value.isLeft() ? value.getLeft() : value.getRight().getValue();
    }

    public void configure(
            Vocabulary vocabulary,
            Set<String> keywords,
            boolean automatic,
            LanguageServers.Document server) {
        if (snippet != null) { snippet.close(); snippet = null; }
        if (this.server != null && this.server != server) this.server.close();
        invalidateRequest();
        this.server = server;
        Provider provider = (Provider) getCompletionProvider();
        provider.vocabulary = vocabulary;
        provider.keywords = keywords;
        provider.hasServer = server != null;
        provider.currentEpoch = () -> this.server == null ? -1 : this.server.connectionGeneration();
        provider.serverItems = List.of();
        setAutoActivationEnabled(automatic);
        hideChildWindows();
    }

    // Only the timer uses this entry point. The explicit command also works in comments and
    // strings.
    @Override
    public void doCompletion() {
        if (!(getTextComponent() instanceof RSyntaxTextArea area)
                || !area.isFocusOwner()
                || !isAutoActivationEnabled()) return;
        if (area instanceof ch.framedev.syntax.CodeArea code && code.multiple()) return;
        int caret = area.getCaretPosition();
        if (caret == 0) return;
        var token = area.modelToToken(caret - 1);
        if (token != null
                && (token.isComment()
                        || token.getType() == TokenTypes.LITERAL_STRING_DOUBLE_QUOTE
                        || token.getType() == TokenTypes.LITERAL_CHAR
                        || token.getType() == TokenTypes.LITERAL_BACKQUOTE
                        || token.getType() == TokenTypes.MARKUP_TAG_ATTRIBUTE_VALUE
                        || token.getType() == TokenTypes.MARKUP_CDATA)) return;
        String prefix = getCompletionProvider().getAlreadyEnteredText(area);
        try {
            int start = caret - prefix.length();
            if (prefix.length() >= 2 || (start > 0 && area.getText(start - 1, 1).equals(".")))
                showSuggestions();
        } catch (BadLocationException ignored) {
            // The document has changed.
        }
    }

    public void showSuggestions() {
        if (!(getTextComponent() instanceof RSyntaxTextArea area) || !area.isShowing()) return;
        var provider = (Provider) getCompletionProvider();
        if (!isPopupVisible()) {
            provider.serverItems = List.of();
            if (area.isFocusOwner()) displaySuggestions(area);
        }
        if (server == null || !server.available() || area.getDocument().getLength() > 1_000_000) {
            if (server != null && !server.available()) status.accept("Language server unavailable; see Code > Language server manager");
            return;
        }
        int caret = area.getCaretPosition();
        String snapshot = area.getText();
        var position =
                new Position(
                        area.getCaretLineNumber(), caret - area.getLineStartOffsetOfCurrentLine());
        long ticket = ++requestGeneration;
        var requestedServer = server;
        status.accept("Language server: requesting suggestions...");
        requestedServer.request(
                snapshot,
                position,
                items -> {
                    if (ticket != requestGeneration || requestedServer != server || requestedServer.connectionGeneration() < 0
                            || caret != area.getCaretPosition()
                            || !snapshot.equals(area.getText())) return;
                    if (items.isEmpty()) { status.accept("Language server: no matching suggestions"); return; }
                    provider.serverItems = items;
                    provider.serverEpoch = requestedServer.connectionGeneration();
                    provider.snapshot = snapshot;
                    provider.serverCaret = caret;
                    status.accept("Language server: " + items.size() + " suggestions");
                    provider.serverStart = caret - provider.getAlreadyEnteredText(area).length();
                    provider.serverPosition = position;
                    // Cache a valid explicit response even if the OS window is
                    // inactive (e.g. menu invocation, WSLg activation changes).
                    // Actual focus loss still cancels via focusGuard; never open
                    // an overlay in an editor that doesn't own keyboard focus.
                    if (!area.isFocusOwner()) return;
                    setHideOnNoText(false);
                    try {
                        displaySuggestions(area);
                    } finally {
                        setHideOnNoText(true);
                    }
                }, error -> {
                    if (ticket == requestGeneration && area.isFocusOwner() && caret == area.getCaretPosition())
                        status.accept("Language server not ready: " + (error.getCause() == null ? error.getMessage() : error.getCause().getMessage()));
                });
    }

    private void displaySuggestions(RSyntaxTextArea area) {
        if (inline != null) {
            inline.show(getCompletionProvider().getCompletions(area));
        } else {
            super.doCompletion();
            ensurePopupBindings(area);
        }
    }

    @Override
    public boolean isPopupVisible() {
        return (inline != null && inline.visible()) || super.isPopupVisible();
    }

    @Override
    protected boolean hidePopupWindow() {
        boolean hidden = inline != null && inline.hide();
        return super.hidePopupWindow() || hidden;
    }

    // Some look-and-feel updates discard the popup's dynamic Enter/Tab mapping.
    // Only supply a fallback when the completion library has no key binding.
    private void ensurePopupBindings(RSyntaxTextArea area) {
        if (!isPopupVisible()) return;
        for (String key : List.of("ENTER", "TAB")) {
            var stroke = KeyStroke.getKeyStroke(key);
            if (area.getInputMap().get(stroke) != null) continue;
            String id = "frame.completion.fallback." + key;
            area.getInputMap().put(stroke, id);
            area.getActionMap().put(id, new AbstractAction() {
                @Override public void actionPerformed(java.awt.event.ActionEvent event) {
                    if (isPopupVisible()) {
                        var choices = getCompletionProvider().getCompletions(area);
                        if (!choices.isEmpty()) insertCompletion(choices.getFirst());
                    } else area.replaceSelection(key.equals("ENTER") ? "\n" : "\t");
                }
            });
        }
    }

    @Override
    public void uninstall() {
        if (snippet != null) { snippet.close(); snippet = null; }
        if (server != null) server.close();
        server = null;
        requestGeneration++;
        if (inline != null) { inline.dispose(); inline = null; }
        if (getTextComponent() != null) {
            getTextComponent().removeKeyListener(inputGuard);
            getTextComponent().getDocument().removeDocumentListener(inputChanges);
            getTextComponent().removeCaretListener(caretGuard);
            getTextComponent().removeFocusListener(focusGuard);
        }
        super.uninstall();
    }

    @Override
    protected void insertCompletion(Completion completion, boolean typedParamListStartChar) {
        var area = (RSyntaxTextArea) getTextComponent();
        var provider = (Provider) getCompletionProvider();
        if (snippet != null) { snippet.close(); snippet = null; }
        var proposal = completion instanceof ServerProposal value ? value : null;
        var serverItem = proposal == null ? null : proposal.item;
        if (serverItem != null) {
            String snapshot = area.getText();
            if (server == null || proposal.epoch != server.connectionGeneration()
                    || !snapshot.equals(proposal.snapshot) || area.getCaretPosition() != proposal.caret) {
                hidePopupWindow();
                status.accept("Completion expired; invoke Ctrl+Space again");
                return;
            }
            try {
                var plan = LspEdits.plan(snapshot, serverItem, proposal.start, proposal.caret);
                hidePopupWindow();
                area.beginAtomicEdit();
                try {
                    for (var edit : plan.edits()) area.replaceRange(edit.text(), edit.start(), edit.end());
                    area.select(plan.caret(), plan.selectionEnd());
                    try { snippet = new SnippetNavigation(area, plan.stops()); }
                    catch (BadLocationException ignored) {}
                } finally { area.endAtomicEdit(); }
                if ((serverItem.getAdditionalTextEdits() == null || serverItem.getAdditionalTextEdits().isEmpty())
                        && accepted != null) accepted.accept(serverItem);
            } catch (IllegalArgumentException ex) {
                status.accept("Completion rejected: " + ex.getMessage());
            }
            return;
        }
        var text = completion.getReplacementText();
        int marker = text.indexOf('|');
        int caret = area.getCaretPosition();
        if (text.endsWith("(|)") && caret < area.getDocument().getLength()) {
            try {
                if (area.getText(caret, 1).equals("(")) {
                    text = text.substring(0, marker - 1) + "|";
                    marker = text.length() - 1;
                }
            } catch (BadLocationException ignored) {
                return;
            }
        }
        var source = ((Provider) getCompletionProvider()).sources.get(completion);
        area.beginAtomicEdit();
        try {
            if (marker < 0) {
                super.insertCompletion(completion, typedParamListStartChar);
                return;
            }
            hidePopupWindow();
            int start = area.getCaretPosition() - completion.getAlreadyEntered(area).length();
            area.select(start, area.getCaretPosition());
            area.replaceSelection(text.substring(0, marker) + text.substring(marker + 1));
            area.setCaretPosition(start + marker);
        } finally {
            if (source != null && accepted != null) accepted.accept(source);
            area.endAtomicEdit();
        }
    }

    private static final class ServerProposal extends ShorthandCompletion {
        final CompletionItem item;
        final String snapshot;
        final int start, caret;
        final long epoch;
        ServerProposal(CompletionProvider provider, String label, String detail, CompletionItem item, String snapshot, int start, int caret, long epoch) {
            super(provider,label,label,detail);
            this.item=item;this.snapshot=snapshot;this.start=start;this.caret=caret;this.epoch=epoch;
        }
    }

    private static final class Provider extends DefaultCompletionProvider {
        private static final Pattern WORD = Pattern.compile("[\\p{L}_$][\\p{L}\\p{N}_$]*");
        private static final Pattern RECEIVER = Pattern.compile("([\\w$.]+)(?:\\.|::)$");
        private final Map<Completion, CompletionItem> sources = new IdentityHashMap<>();
        private List<CompletionItem> serverItems = List.of();
        private int serverStart;
        private int serverCaret;
        private long serverEpoch = -1;
        private java.util.function.LongSupplier currentEpoch = () -> -1;
        private String snapshot = "";
        private Position serverPosition;
        private Vocabulary vocabulary;
        private Set<String> keywords;
        private boolean hasServer;

        Provider() {
            setAutoActivationRules(true, "._$");
        }

        @Override
        protected boolean isValidChar(char c) {
            return Character.isJavaIdentifierPart(c);
        }

        @Override
        protected List<Completion> getCompletionsImpl(JTextComponent area) {
            String prefix = getAlreadyEnteredText(area);
            int caret = area.getCaretPosition();
            int start = caret - prefix.length();
            Map<String, Completion> results = new LinkedHashMap<>();
            try {
                String before = area.getText(Math.max(0, start - 128), Math.min(start, 128));
                if (!serverItems.isEmpty() && (currentEpoch.getAsLong() != serverEpoch
                        || !area.getText().equals(snapshot) || caret != serverCaret))
                    serverItems = List.of();
                addServerItems(results, prefix, start, before);
                var receiver = RECEIVER.matcher(before);
                if (receiver.find()) {
                    var members = vocabulary.members().get(receiver.group(1));
                    if (members != null) {
                        for (String item : members) {
                            String name = item.replace("()", "");
                            add(
                                    results,
                                    prefix,
                                    name,
                                    item.replace("()", "(|)"),
                                    receiver.group(1));
                        }
                        return new ArrayList<>(results.values());
                    }
                    // Never mix unrelated document words into a language-server member query.
                    if (hasServer || prefix.isEmpty()) return new ArrayList<>(results.values());
                } else {
                    if (hasServer && (before.endsWith(".") || before.endsWith("::")))
                        return new ArrayList<>(results.values());
                    String indent = before.substring(before.lastIndexOf('\n') + 1);
                    indent = indent.substring(0, indent.length() - indent.stripLeading().length());
                    for (var entry : vocabulary.snippets().entrySet()) {
                        String expansion = entry.getValue().replace("\n", "\n" + indent);
                        if (before.endsWith("<") && expansion.startsWith("<"))
                            expansion = expansion.substring(1);
                        add(results, prefix, entry.getKey(), expansion, "snippet");
                    }
                    for (String word : keywords) add(results, prefix, word, word, "keyword");
                    for (String word : vocabulary.words())
                        add(results, prefix, word, word, "language");
                }
                // Bound the work on the event thread, even when editing very large files.
                int from = Math.max(0, start - 16384);
                int to = Math.min(area.getDocument().getLength(), caret + 16384);
                var words = WORD.matcher(area.getText(from, to - from));
                while (words.find() && results.size() < 200) {
                    if (from + words.start() == start || words.end() - words.start() < 2) continue;
                    String word = words.group();
                    add(results, prefix, word, word, "this file");
                }
            } catch (BadLocationException e) {
                throw new IllegalStateException(e);
            }
            return new ArrayList<>(results.values());
        }

        private static boolean matchesServerPrefix(String candidate,String prefix){
            if(candidate.regionMatches(true,0,prefix,0,prefix.length()))return true;
            // JSON (and quoted YAML) servers may include quotes in the item label/filter.
            int c=!candidate.isEmpty()&&(candidate.charAt(0)=='"'||candidate.charAt(0)=='\'')?1:0;
            int p=!prefix.isEmpty()&&(prefix.charAt(0)=='"'||prefix.charAt(0)=='\'')?1:0;
            return (c!=0||p!=0)&&candidate.regionMatches(true,c,prefix,p,prefix.length()-p);
        }
        private void addServerItems(
                Map<String, Completion> results, String prefix, int start, String before) {
            sources.clear();
            if (start != serverStart) serverItems = List.of();
            // Preserve matches anywhere in a large server response, but sort only a bounded
            // number of eligible suggestions on the event thread.
            var ordered = new ArrayList<CompletionItem>();
            for (var item : serverItems) {
                if (item == null) continue;
                String label = item.getLabel();
                if (label == null || label.isBlank()) continue;
                String filter = item.getFilterText() == null ? label : item.getFilterText();
                if (!matchesServerPrefix(filter,prefix) && !matchesServerPrefix(label,prefix)) {
                    // Structured languages can replace a quoted/hyphenated value spanning
                    // more than the generic identifier prefix. Honor its explicit LSP edit range.
                    String replacedPrefix=null;
                    try {
                        var edit=item.getTextEdit();
                        if(edit!=null){
                            var range=edit.isLeft()?edit.getLeft().getRange():edit.getRight().getInsert();
                            int from=LspEdits.offset(snapshot,range.getStart()),to=LspEdits.offset(snapshot,range.getEnd());
                            if(from<=start&&serverCaret<=to&&serverCaret-from<=256)replacedPrefix=snapshot.substring(from,serverCaret);
                        }
                    }catch(RuntimeException ignored){}
                    if(replacedPrefix==null||(!matchesServerPrefix(filter,replacedPrefix)&&!matchesServerPrefix(label,replacedPrefix)))continue;
                }
                ordered.add(item);
                if (ordered.size() >= 1500) break;
            }
            ordered.sort(Comparator.comparing(item -> item.getSortText() == null ? item.getLabel() : item.getSortText(),
                    Comparator.nullsLast(Comparator.naturalOrder())));
            for (var item : ordered) {
                String label = item.getLabel();
                String kind = item.getKind() == null ? "language server" : item.getKind().toString();
                if (item.getDetail() != null && !item.getDetail().isBlank()) kind += " | " + item.getDetail();
                String key = label + " | " + Objects.toString(item.getDetail(), "");
                if (results.containsKey(key)) continue;
                var proposal = new ServerProposal(this, label, kind, item, snapshot, serverStart, serverCaret, serverEpoch);
                proposal.setRelevance(2000-results.size());
                results.put(key, proposal);
                sources.put(proposal, item);
                if (results.size() >= 300) break;
            }
        }

        private void add(
                Map<String, Completion> results,
                String prefix,
                String name,
                String text,
                String kind) {
            if (!name.regionMatches(true, 0, prefix, 0, prefix.length())
                    || text.equals(prefix)
                    || results.containsKey(name)) return;
            var item = new ShorthandCompletion(this, name, text, kind);
            int priority = name.startsWith(prefix) ? 1000 : 500;
            if (name.startsWith("__") && !prefix.startsWith("_")) priority -= 300;
            item.setRelevance(priority - results.size());
            results.put(name, item);
        }
    }
}
