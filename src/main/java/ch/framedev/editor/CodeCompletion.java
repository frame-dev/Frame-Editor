package ch.framedev.editor;

import ch.framedev.config.Completions.Vocabulary;

import org.eclipse.lsp4j.CompletionItem;
import org.eclipse.lsp4j.CompletionContext;
import org.eclipse.lsp4j.CompletionTriggerKind;
import org.eclipse.lsp4j.Position;
import org.fife.ui.autocomplete.*;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.fife.ui.rsyntaxtextarea.TokenTypes;

import java.util.*;
import java.util.regex.Pattern;

import javax.swing.*;
import javax.swing.text.*;

public final class CodeCompletion extends AutoCompletion {
    private LanguageServers.Document server;
    private SnippetNavigation snippet;
    private InlineCompletionPopup inline;
    private long requestGeneration;
    private boolean priorityPopup;
    private long explicitRequestTicket = -1;
    record IncompleteSnapshot(String text,int caret,int start,long epoch) {}
    private IncompleteSnapshot lastIncomplete;

    static CompletionContext context(boolean explicit,Set<String> triggers,IncompleteSnapshot incomplete,
                                     String snapshot,int caret,int start,long epoch){
        if(explicit)return new CompletionContext(CompletionTriggerKind.Invoked);
        if(incomplete!=null&&incomplete.epoch()==epoch&&epoch>=0&&incomplete.start()==start&&caret>incomplete.caret()
                &&caret<=snapshot.length()&&incomplete.caret()<=incomplete.text().length()
                &&snapshot.regionMatches(0,incomplete.text(),0,incomplete.caret())
                &&snapshot.substring(caret).equals(incomplete.text().substring(incomplete.caret()))
                &&snapshot.substring(incomplete.caret(),caret).codePoints().allMatch(Character::isJavaIdentifierPart))
            return new CompletionContext(CompletionTriggerKind.TriggerForIncompleteCompletions);
        if(caret>0&&caret==start&&caret<=snapshot.length()){
            String last=snapshot.substring(caret-1,caret);
            if(triggers.contains(last))return new CompletionContext(CompletionTriggerKind.TriggerCharacter,last);
        }
        return null;
    }
    private final java.awt.event.KeyAdapter inputGuard = new java.awt.event.KeyAdapter() {
        @Override public void keyPressed(java.awt.event.KeyEvent e) {
            int key=e.getKeyCode();
            if (key == java.awt.event.KeyEvent.VK_ESCAPE){lastIncomplete=null;invalidateRequest();}
            if(isPopupVisible()&&(key==java.awt.event.KeyEvent.VK_UP||key==java.awt.event.KeyEvent.VK_DOWN
                    ||key==java.awt.event.KeyEvent.VK_PAGE_UP||key==java.awt.event.KeyEvent.VK_PAGE_DOWN
                    ||key==java.awt.event.KeyEvent.VK_LEFT||key==java.awt.event.KeyEvent.VK_RIGHT
                    ||key==java.awt.event.KeyEvent.VK_TAB||key==java.awt.event.KeyEvent.VK_ENTER))priorityPopup=true;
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
        @Override public void focusLost(java.awt.event.FocusEvent event) { lastIncomplete=null;invalidateRequest(); }
    };

    private void invalidateRequest() {
        requestGeneration++;
        explicitRequestTicket=-1;
        if (server != null) server.cancelCompletion();
        if (inline != null) inline.invalidateDocumentation();
        ((Provider) getCompletionProvider()).serverItems = List.of();
    }

    public java.util.function.Consumer<CompletionItem> accepted;
    public java.util.function.Consumer<String> status = ignored -> {};

    public CodeCompletion() {
        super(new Provider());
        setAutoActivationDelay(180);
        setAutoCompleteSingleChoices(false);
        setChoicesWindowSize(ch.framedev.config.InterfaceScale.px(520), ch.framedev.config.InterfaceScale.px(240));
        setListCellRenderer(new CompletionCell());
    }

    record Presentation(String label,String detail,String kind,String badge) {}
    static Presentation presentation(BasicCompletion completion){
        String label=rowLabel(completion),detail="",kind="Suggestion",badge="?";
        if(completion instanceof ServerProposal proposal){
            var item=proposal.item;
            var actual=item.getKind();
            if(actual!=null){
                String name=actual.name().replaceAll("([a-z])([A-Z])","$1 $2");
                kind=name;
                badge=switch(actual){
                    case Method -> "m";case Function -> "f";case Constructor -> "C";
                    case Field -> "#";case Variable -> "v";case Class -> "C";case Interface -> "I";
                    case Property -> "p";case Keyword -> "k";case Snippet -> "{}";
                    case Module -> "M";case Enum -> "E";case EnumMember -> "e";
                    case Constant -> "c";case TypeParameter -> "T";case Struct -> "S";
                    default -> name.substring(0,1);
                };
            }
            var parts=new LinkedHashSet<String>();
            String reported=clean(item.getDetail());
            if(label.contains("(")&&reported.contains(label))reported=reported.replace(label,"").strip();
            if(!reported.isBlank()&&!reported.equals(label)&&!reported.equals(clean(item.getLabel())))parts.add(reported);
            var labels=item.getLabelDetails();
            if(labels!=null){
                String suffix=clean(labels.getDetail()),description=clean(labels.getDescription());
                if(!suffix.isBlank()&&!label.endsWith(suffix)&&!reported.contains(suffix))parts.add(suffix);
                if(!description.isBlank()&&!description.equals(label)&&!reported.contains(description))parts.add(description);
            }
            detail=String.join("  |  ",parts);
        }else if(completion instanceof LocalProposal local){
            switch(local.kind){
                case "keyword" -> {kind="Keyword";badge="k";}
                case "snippet" -> {kind="Snippet";badge="{}";}
                case "this file" -> {kind="Local word";badge="w";}
                case "language" -> {kind="Suggestion";badge="~";}
                default -> detail=clean(local.kind);
            }
        }
        return new Presentation(label,detail,kind,badge);
    }
    private static String clean(String value){return value==null?"":value.replaceAll("[\\p{Cntrl}]+"," ").strip();}

    static String rowLabel(BasicCompletion completion) {
        String label = completion.getInputText();
        if (completion instanceof ServerProposal proposal && proposal.item.getLabelDetails() != null) {
            String detail = clean(proposal.item.getLabelDetails().getDetail());
            if (detail.startsWith("(") && !label.contains("(")) label += detail;
        }
        return clean(label);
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
            inline = new InlineCompletionPopup(area, rendererForCompletion(),
                    () -> getCompletionProvider().getCompletions(area), this::insertCompletion, this::documentation);
            inline.onInteraction(()->priorityPopup=true);
        }
    }

    // AutoCompletion exposes a raw renderer; its documented list values are Completion objects.
    // Retain custom renderers supplied through the inherited setter as well as the default.
    @SuppressWarnings("unchecked")
    ListCellRenderer<? super Completion> rendererForCompletion() {
        return (ListCellRenderer<? super Completion>) getListCellRenderer();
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
        var request = doc.query(proposal.snapshot, (service, id) -> service.resolveCompletionItem(proposal.item));
        return cancellableDocumentation(request, proposal.getShortDescription());
    }

    static java.util.concurrent.CompletableFuture<String> cancellableDocumentation(
            java.util.concurrent.CompletableFuture<CompletionItem> request, String fallback) {
        var mapped = request.handle((resolved, error) -> {
            String text = error == null && resolved != null ? documentationText(resolved) : null;
            return text == null ? fallback : text;
        });
        mapped.whenComplete((value,error) -> { if (mapped.isCancelled()) request.cancel(false); });
        return mapped;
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
        lastIncomplete=null;invalidateRequest();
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

    /** Explicit insertion uses the same numbered tab stops as completion proposals. */
    public boolean insertSnippet(String body,ch.framedev.config.Completions.SnippetOptions options){
        if(!(getTextComponent() instanceof RSyntaxTextArea area)||!area.isEditable())return false;
        if(area instanceof ch.framedev.syntax.CodeArea code && code.multiple())return false;
        int start=area.getSelectionStart(),end=area.getSelectionEnd();
        try{
            int lineStart=area.getLineStartOffset(area.getLineOfOffset(start));
            String indent=area.getText(lineStart,Math.min(256,start-lineStart));
            indent=indent.substring(0,indent.length()-indent.stripLeading().length());
            var prepared=LocalSnippets.prepare(body,options,indent,Math.clamp(area.getTabSize(),1,16),area.getTabsEmulated(),false);
            if(snippet!=null){snippet.close();snippet=null;}
            hideChildWindows();
            area.beginAtomicEdit();
            try{
                area.replaceRange(prepared.text(),start,end);
                var stops=prepared.stops().stream().map(stop->new LspEdits.Stop(stop.number(),start+stop.start(),start+stop.end())).toList();
                if(stops.isEmpty())area.setCaretPosition(start+prepared.text().length());
                else{area.select(stops.getFirst().start(),stops.getFirst().end());snippet=new SnippetNavigation(area,stops);}
            }finally{area.endAtomicEdit();}
            return true;
        }catch(BadLocationException ex){status.accept("Snippet insertion unavailable");return false;}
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
                showSuggestions(false);
        } catch (BadLocationException ignored) {
            // The document has changed.
        }
    }

    public void showSuggestions() { showSuggestions(true); }
    private void showSuggestions(boolean explicit) {
        if (!(getTextComponent() instanceof RSyntaxTextArea area) || !area.isShowing()) return;
        // A timer already queued by typing must not cancel or replace the
        // explicit result for this unchanged snapshot, even if no popup
        // exists yet. A real edit/caret change invalidates the ticket.
        if (!explicit && explicitRequestTicket == requestGeneration) return;
        if(explicit)priorityPopup=true;
        else if(!isPopupVisible())priorityPopup=false;
        if(!explicit&&!priorityPopup&&area instanceof ch.framedev.syntax.CodeArea code&&code.inlinePreviewVisible())return;
        var provider = (Provider) getCompletionProvider();
        provider.hasServer=server!=null&&server.available()&&(server.connectionGeneration()<0||server.supports(LanguageServers.SemanticOperation.COMPLETION));
        if (!isPopupVisible()) {
            provider.serverItems = List.of();
            if (area.isFocusOwner()) displaySuggestions(area);
        }
        if (!provider.hasServer || area.getDocument().getLength() > 1_000_000) {
            if (server != null && !server.available()) status.accept("Language server unavailable; see Code > Language server manager");
            return;
        }
        int caret = area.getCaretPosition();
        String snapshot = area.getText();
        var position =
                new Position(
                        area.getCaretLineNumber(), caret - area.getLineStartOffsetOfCurrentLine());
        long ticket = ++requestGeneration;
        explicitRequestTicket = explicit ? ticket : -1;
        var requestedServer = server;
        status.accept("Language server: requesting suggestions...");
        int requestStart=caret-provider.getAlreadyEnteredText(area).length();
        CompletionContext trigger=context(explicit,requestedServer.completionTriggers(),requestedServer.smartCompletionContexts()?lastIncomplete:null,snapshot,caret,requestStart,requestedServer.connectionGeneration());
        requestedServer.requestDetailed(
                snapshot,
                position,
                trigger,
                reply -> {
                    var items=reply.items();
                    if (ticket != requestGeneration || requestedServer != server || requestedServer.connectionGeneration() < 0
                            || caret != area.getCaretPosition()
                            || !snapshot.equals(area.getText())) {
                        if (ticket == requestGeneration) explicitRequestTicket = -1;
                        return;
                    }
                    lastIncomplete=requestedServer.smartCompletionContexts()&&reply.incomplete()?new IncompleteSnapshot(snapshot,caret,requestStart,requestedServer.connectionGeneration()):null;
                    if (items.isEmpty()) { explicitRequestTicket = -1; status.accept("Language server: no matching suggestions"); return; }
                    if (explicit) priorityPopup = true;
                    provider.serverItems = items;
                    provider.serverEpoch = requestedServer.connectionGeneration();
                    provider.snapshot = snapshot;
                    provider.serverCaret = caret;
                    status.accept("Language server: " + items.size() + " suggestions" + (reply.incomplete()?" (type to narrow)":""));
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
                    if (ticket == requestGeneration) explicitRequestTicket = -1;
                    if (ticket == requestGeneration && area.isFocusOwner() && caret == area.getCaretPosition())
                        status.accept("Language server not ready: " + (error.getCause() == null ? error.getMessage() : error.getCause().getMessage()));
                });
    }

    private void displaySuggestions(RSyntaxTextArea area) {
        if(!priorityPopup&&area instanceof ch.framedev.syntax.CodeArea code&&code.inlinePreviewVisible())return;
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

    /** A ready inline insertion may replace an untouched automatic popup only.
     * Explicit invocation or navigation/selection keeps normal completion priority. */
    public boolean yieldPassivePopupForInline(){
        if(!isPopupVisible())return true;
        if(priorityPopup)return false;
        invalidateRequest();hidePopupWindow();return !isPopupVisible();
    }
    @Override
    protected boolean hidePopupWindow() {
        boolean hidden = inline != null && inline.hide();
        boolean closed=super.hidePopupWindow() || hidden;
        if(!isPopupVisible())priorityPopup=false;
        return closed;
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
        if(completion instanceof LocalProposal local && local.snippet!=null){
            var prepared=local.snippet;
            int caret=area.getCaretPosition(),start=caret-completion.getAlreadyEntered(area).length();
            // Preserve the old legacy snippet behavior when an opening parenthesis already follows the trigger.
            if(prepared.text().endsWith("()")&&prepared.stops().size()==1
                    &&prepared.stops().getFirst().number()==0&&prepared.stops().getFirst().start()==prepared.text().length()-1
                    &&caret<area.getDocument().getLength()){
                try{
                    if(area.getText(caret,1).equals("(")){
                        String trimmed=prepared.text().substring(0,prepared.text().length()-2);
                        prepared=new LspEdits.Snippet(trimmed,List.of(new LspEdits.Stop(0,trimmed.length(),trimmed.length())));
                    }
                }catch(BadLocationException ignored){return;}
            }
            if(start<0)return;
            hidePopupWindow();
            area.beginAtomicEdit();
            try{
                area.replaceRange(prepared.text(),start,caret);
                var stops=prepared.stops().stream().map(stop->new LspEdits.Stop(stop.number(),start+stop.start(),start+stop.end())).toList();
                if(stops.isEmpty())area.setCaretPosition(start+prepared.text().length());
                else{
                    area.select(stops.getFirst().start(),stops.getFirst().end());
                    try{snippet=new SnippetNavigation(area,stops);}catch(BadLocationException ignored){}
                }
            }finally{area.endAtomicEdit();}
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

    static final class ServerProposal extends ShorthandCompletion {
        final CompletionItem item;
        final String snapshot;
        final int start, caret;
        final long epoch;
        ServerProposal(CompletionProvider provider, String label, String detail, CompletionItem item, String snapshot, int start, int caret, long epoch) {
            super(provider,label,label,detail);
            this.item=item;this.snapshot=snapshot;this.start=start;this.caret=caret;this.epoch=epoch;
        }
    }

    private static final class LocalProposal extends ShorthandCompletion {
        final String kind;
        final LspEdits.Snippet snippet;
        LocalProposal(CompletionProvider provider,String label,String text,String kind){this(provider,label,text,kind,null);}
        LocalProposal(CompletionProvider provider,String label,String text,String kind,LspEdits.Snippet snippet){
            super(provider,label,text,kind);this.kind=kind;this.snippet=snippet;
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
                    var line=area.getDocument().getDefaultRootElement().getElement(area.getDocument().getDefaultRootElement().getElementIndex(start));
                    int lineStart=line.getStartOffset();
                    String indent=area.getText(lineStart,Math.min(256,start-lineStart));
                    indent=indent.substring(0,indent.length()-indent.stripLeading().length());
                    int width=area instanceof RSyntaxTextArea syntax?Math.clamp(syntax.getTabSize(),1,16):4;
                    boolean spaces=!(area instanceof RSyntaxTextArea syntax)||syntax.getTabsEmulated();
                    for (var entry : vocabulary.snippets().entrySet()) {
                        String name=entry.getKey();
                        if(!name.regionMatches(true,0,prefix,0,prefix.length())||results.containsKey(name))continue;
                        var snippet=LocalSnippets.prepare(entry.getValue(),vocabulary.options(name),indent,width,spaces,before.endsWith("<"));
                        if(snippet.text().equals(prefix))continue;
                        var item=new LocalProposal(this,name,snippet.text(),"snippet",snippet);
                        item.setRelevance((name.startsWith(prefix)?1000:500)-results.size());
                        results.put(name,item);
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
            // Reuse line offsets for structured-language edit ranges within this exact response.
            // Direct label matches need no index, and nothing survives a popup refresh.
            LspEdits.LineIndex lineIndex=null;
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
                            if(lineIndex==null)lineIndex=new LspEdits.LineIndex(snapshot);
                            int from=lineIndex.offset(range.getStart()),to=lineIndex.offset(range.getEnd());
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
            var item = new LocalProposal(this, name, text, kind);
            int priority = name.startsWith(prefix) ? 1000 : 500;
            if (name.startsWith("__") && !prefix.startsWith("_")) priority -= 300;
            item.setRelevance(priority - results.size());
            results.put(name, item);
        }
    }
}
