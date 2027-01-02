package ch.framedev.ui;

import ch.framedev.editor.DocumentTab;
import ch.framedev.extensions.ExtensionContext;
import ch.framedev.extensions.ExtensionContext.InlineSuggestionCancelReason;
import static ch.framedev.extensions.ExtensionContext.InlineSuggestionCancelReason.*;
import ch.framedev.syntax.CodeArea;
import javax.swing.*;
import javax.swing.event.*;
import java.awt.event.KeyEvent;
import java.awt.event.FocusAdapter;
import java.awt.event.FocusEvent;
import java.awt.Component;
import java.awt.Dialog;
import java.awt.Window;
import java.nio.file.Path;
import java.util.*;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.logging.*;
import java.util.concurrent.TimeUnit;

/** One extension-owned suggestion and one source-free typing debounce at a time. The host never performs network requests. EDT only. */
final class InlineSuggestions {
    private static final Logger LOG=Logger.getLogger(InlineSuggestions.class.getName());
    private static final int MAX_INSERTION=1200,MAX_LINES=12,MAX_SOURCE=1_000_000;
    private static final int TYPING_MILLIS=250,RETRY_MILLIS=100,MAX_TYPING_WAIT_MILLIS=10000,HOLD_MILLIS=6000;
    private final Editor editor;
    private Pending active;
    private boolean clearing,dispatchingTyping;
    private final Map<String,List<BooleanSupplier>> triggers=new LinkedHashMap<>();
    private final javax.swing.Timer typingTimer=new javax.swing.Timer(TYPING_MILLIS,event->fireTyping());
    private final javax.swing.Timer holdTimer=new javax.swing.Timer(150,event->checkHeld());
    private Typing pendingTyping;

    private final class Typing {
        final DocumentTab tab;final CodeArea area;final int revision,offset;final Path project,path;
        final long deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(MAX_TYPING_WAIT_MILLIS);
        List<BooleanSupplier> callbacks;
        final CaretListener caret=event->{if(pendingTyping==this&&!valid())cancelTyping();};
        final FocusAdapter focus=new FocusAdapter(){@Override public void focusLost(FocusEvent e){if(pendingTyping==Typing.this)cancelTyping();}};
        final DocumentListener edits=new DocumentListener(){
            public void insertUpdate(DocumentEvent e){changed();}
            public void removeUpdate(DocumentEvent e){changed();}
            public void changedUpdate(DocumentEvent e){}
            private void changed(){if(pendingTyping==Typing.this)cancelTyping();}
        };
        Typing(DocumentTab tab){
            this.tab=tab;this.area=(CodeArea)tab.area;revision=tab.revision;offset=area.getCaretPosition();project=editor.selectedProjectDirectory();path=tab.path;
            callbacks=triggers.values().stream().flatMap(List::stream).toList();
        }
        boolean valid(){return eligible(tab)&&revision==tab.revision&&offset==area.getCaretPosition()
                &&Objects.equals(project,editor.selectedProjectDirectory())&&Objects.equals(path,tab.path);}
        void attach(){area.addCaretListener(caret);area.addFocusListener(focus);area.getDocument().addDocumentListener(edits);}
        void detach(){area.removeCaretListener(caret);area.removeFocusListener(focus);area.getDocument().removeDocumentListener(edits);}
    }
    private final class Pending {
        final String jar;final Object owner;final DocumentTab tab;final CodeArea area;
        final ExtensionContext.InlineSuggestionRequest request;
        final Path project,path;final Consumer<InlineSuggestionCancelReason> onCancel;
        final boolean automatic;
        String insertion;
        long holdUntil;
        final CaretListener caret=event->{if(active==this){var reason=invalidReason();if(reason!=null)clear(reason);}};
        final FocusAdapter focus=new FocusAdapter(){@Override public void focusLost(FocusEvent event){pendingFocusLost(Pending.this,event);}};
        final DocumentListener edits=new DocumentListener(){
            public void insertUpdate(DocumentEvent e){changed();}
            public void removeUpdate(DocumentEvent e){changed();}
            public void changedUpdate(DocumentEvent e){}
            private void changed(){if(active==Pending.this)clear(DOCUMENT_EDITED);}
        };
        Pending(String jar,Object owner,DocumentTab tab,ExtensionContext.InlineSuggestionRequest request,Consumer<InlineSuggestionCancelReason> onCancel){
            this.jar=jar;this.owner=owner;this.tab=tab;this.area=(CodeArea)tab.area;this.request=request;
            this.project=editor.selectedProjectDirectory();this.path=tab.path;this.onCancel=onCancel;this.automatic=dispatchingTyping;
        }
        InlineSuggestionCancelReason invalidReason(){
            if(editor.current()!=tab||!editor.documents.containsValue(tab)||!Objects.equals(project,editor.selectedProjectDirectory())
                    ||!Objects.equals(path,tab.path))return WORKSPACE_CHANGED;
            if(tab.readOnly()||!area.isEditable())return STALE_CONTEXT;
            if(tab.revision!=request.document().revision())return DOCUMENT_EDITED;
            if(area.getCaretPosition()!=request.caretOffset()||area.getSelectionStart()!=area.getSelectionEnd()||area.multiple())return CARET_OR_SELECTION_CHANGED;
            return null;
        }
        boolean valid(){return invalidReason()==null;}
        void attach(){
            area.addCaretListener(caret);area.addFocusListener(focus);area.getDocument().addDocumentListener(edits);
            area.inlineSuggestionInteraction(event->key(this,event),()->{if(active==this)clear(CARET_OR_SELECTION_CHANGED);},
                    ()->active==this&&valid()&&!tab.completion.isPopupVisible()&&!snippetOwnsTab(tab));
        }
        void detach(){
            area.removeCaretListener(caret);area.removeFocusListener(focus);area.getDocument().removeDocumentListener(edits);area.clearInlineSuggestion();
        }
    }
    private boolean ownedModal(Window window){
        if(!(window instanceof Dialog modal)||!modal.isModal()||!modal.isShowing())return false;
        for(Window owner=window.getOwner();owner!=null;owner=owner.getOwner())if(owner==editor)return true;
        return false;
    }
    private boolean ownedModalShowing(){for(Window window:Window.getWindows())if(ownedModal(window))return true;return false;}
    private void pendingFocusLost(Pending pending,FocusEvent event){
        if(active!=pending)return;
        // Manual providers may open an owned consent dialog before sending source.
        // Automatic requests and visible previews always cancel on real focus loss.
        if(pending.automatic||pending.insertion!=null){clear(FOCUS_LOST);return;}
        Component opposite=event.getOppositeComponent();
        Window destination=opposite instanceof Window window?window:opposite==null?null:SwingUtilities.getWindowAncestor(opposite);
        if(ownedModal(destination)||ownedModalShowing())return;
        if(opposite!=null){clear(FOCUS_LOST);return;}
        SwingUtilities.invokeLater(()->{if(active==pending&&!pending.area.isFocusOwner()&&!ownedModalShowing())clear(FOCUS_LOST);});
    }

    InlineSuggestions(Editor editor){this.editor=editor;typingTimer.setRepeats(false);holdTimer.setRepeats(true);}
    void registerTriggers(String jar,List<BooleanSupplier> callbacks){
        if(callbacks.isEmpty())triggers.remove(jar);else triggers.put(jar,List.copyOf(callbacks));
    }
    void attachTyping(DocumentTab tab){
        if(tab.area instanceof CodeArea area)area.inlineTypingInteraction(()->typed(tab),this::cancelTyping,
                event->!snippetOwnsTab(tab)&&(event.getKeyCode()!=KeyEvent.VK_ENTER||!tab.completion.isPopupVisible()));
    }
    void detachTyping(DocumentTab tab){
        if(pendingTyping!=null&&pendingTyping.tab==tab)cancelTyping();
        if(active!=null&&active.tab==tab)clear(WORKSPACE_CHANGED);
        if(tab.area instanceof CodeArea area)area.inlineTypingInteraction(null,null,null);
    }
    private boolean eligible(DocumentTab tab){
        return tab==editor.current()&&editor.documents.containsValue(tab)&&!tab.readOnly()
                &&tab.area instanceof CodeArea area&&area.isEditable()&&area.isFocusOwner()&&area.isShowing()
                &&editor.isActive()&&area.getDocument().getLength()<=MAX_SOURCE
                &&area.getSelectionStart()==area.getSelectionEnd()&&!area.multiple()&&!snippetOwnsTab(tab);
    }
    private static boolean snippetOwnsTab(DocumentTab tab){
        Object action=tab.area.getInputMap().get(KeyStroke.getKeyStroke("TAB"));
        return action instanceof String id&&id.startsWith("frame.snippet.");
    }
    private void typed(DocumentTab tab){
        cancelTyping();
        if(triggers.isEmpty()||!eligible(tab))return;
        pendingTyping=new Typing(tab);pendingTyping.attach();typingTimer.setInitialDelay(TYPING_MILLIS);typingTimer.restart();
    }
    private void cancelTyping(){
        typingTimer.stop();var pending=pendingTyping;pendingTyping=null;if(pending!=null)pending.detach();
    }
    private void fireTyping(){
        var pending=pendingTyping;if(pending==null)return;
        if(!pending.valid()||System.nanoTime()>=pending.deadline||active!=null){cancelTyping();return;}
        // A passive completion popup must not starve the opted-in provider.
        // Stable idle retries happen without snapshots or network calls in the host.
        var retry=new ArrayList<BooleanSupplier>();
        for(var callback:pending.callbacks){
            if(pendingTyping!=pending||!pending.valid()||active!=null)break;
            dispatchingTyping=true;
            try{if(!callback.getAsBoolean())retry.add(callback);}
            catch(RuntimeException|LinkageError|ServiceConfigurationError|AssertionError ex){LOG.log(Level.WARNING,"Inline typing callback failed",ex);}
            finally{dispatchingTyping=false;}
        }
        if(pendingTyping!=pending)return; // begin() consumed the exact typing anchor
        if(retry.isEmpty()||!pending.valid()||active!=null){cancelTyping();return;}
        pending.callbacks=List.copyOf(retry);typingTimer.setInitialDelay(RETRY_MILLIS);typingTimer.restart();
    }
    void close(){cancelTyping();clear(EXTENSION_CLOSED);triggers.clear();}
    Optional<ExtensionContext.InlineSuggestionRequest> begin(String jar,Object owner,DocumentTab tab,
                       ExtensionContext.DocumentSnapshot snapshot,Consumer<InlineSuggestionCancelReason> onCancel){
        requireUi();Objects.requireNonNull(onCancel);
        if(clearing)return Optional.empty();
        cancelTyping();clear(PROVIDER_REPLACED);
        if(tab==null||tab!=editor.current()||tab.readOnly()||!tab.area.isEditable()||snapshot.readOnly()
                ||snapshot.revision()!=tab.revision||!snapshot.path().equals(Optional.ofNullable(tab.path))
                ||snapshot.text().length()>MAX_SOURCE||tab.area.getSelectionStart()!=tab.area.getSelectionEnd()
                ||!(tab.area instanceof CodeArea area)||area.multiple()||snippetOwnsTab(tab)
                ||!dispatchingTyping&&tab.completion.isPopupVisible())return Optional.empty();
        var request=new ExtensionContext.InlineSuggestionRequest(snapshot,tab.area.getCaretPosition(),UUID.randomUUID().toString());
        var pending=new Pending(jar,owner,tab,request,onCancel);
        active=pending;pending.attach();return Optional.of(request);
    }
    boolean show(Object owner,ExtensionContext.InlineSuggestionRequest request,String value){
        requireUi();var pending=active;
        if(pending==null||pending.owner!=owner||pending.request!=request)return false;
        var reason=pending.invalidReason();if(reason!=null){clear(reason);return false;}
        if(snippetOwnsTab(pending.tab)){clear(COMPLETION_INTERACTION);return false;}
        if(ownedModalShowing()){clear(FOCUS_LOST);return false;}
        if(value==null){clear(PREVIEW_UNAVAILABLE);return false;}
        String insertion=value.replace("\r\n","\n").replace('\r','\n');
        if(insertion.isEmpty()||insertion.length()>MAX_INSERTION||insertion.lines().count()>MAX_LINES
                ||insertion.codePoints().anyMatch(c->(Character.isISOControl(c)&&c!='\n'&&c!='\t')
                    ||Character.getType(c)==Character.FORMAT)){
            clear(PREVIEW_UNAVAILABLE);return false;
        }
        String id=OfficialExtensionUpdates.identity(pending.jar);
        String provider="frame-codex".equals(id)?"Codex":"frame-copilot".equals(id)?"Copilot":"Inline suggestion";
        if(!pending.area.showInlinePreview(request.caretOffset(),insertion,provider)){clear(PREVIEW_UNAVAILABLE);return false;}
        pending.insertion=insertion;
        // An untouched automatic popup may yield to the ready ghost. Explicit
        // or navigated suggestions keep priority; hold the ghost briefly, hidden.
        if(!pending.tab.completion.yieldPassivePopupForInline()){
            pending.holdUntil=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(HOLD_MILLIS);holdTimer.restart();
        }else pending.area.repaint();
        return true;
    }
    private void checkHeld(){
        var pending=active;if(pending==null||pending.insertion==null){holdTimer.stop();return;}
        var reason=pending.invalidReason();if(reason!=null){clear(reason);return;}
        if(!pending.tab.completion.isPopupVisible()){holdTimer.stop();pending.area.repaint();return;}
        if(System.nanoTime()>=pending.holdUntil)clear(PREVIEW_UNAVAILABLE);
    }
    void cancel(Object owner,ExtensionContext.InlineSuggestionRequest request){
        requireUi();if(active!=null&&active.owner==owner&&active.request==request)clear(PROVIDER_CANCELLED);
    }
    void cancelJar(String jar){triggers.remove(jar);if(triggers.isEmpty())cancelTyping();if(active!=null&&active.jar.equals(jar))clear(EXTENSION_CLOSED);}
    void workspaceChanged(){if(pendingTyping!=null&&!pendingTyping.valid())cancelTyping();if(active!=null){var reason=active.invalidReason();if(reason!=null)clear(reason);}}
    private boolean key(Pending pending,KeyEvent event){
        if(active!=pending)return false;
        var reason=pending.invalidReason();if(reason!=null){clear(reason);return false;}
        boolean popup=pending.tab.completion.isPopupVisible(),snippet=snippetOwnsTab(pending.tab);
        int key=event.getKeyCode();
        if(key==KeyEvent.VK_ESCAPE){clear(ESCAPE);return !popup&&!snippet;}
        if(key==KeyEvent.VK_SPACE&&event.isControlDown()){clear(COMPLETION_INTERACTION);return false;}
        if(popup||snippet){
            // Mere visibility or an unrelated modifier is not cancellation.
            // Explicit navigation/selection of the competing completion owns the key.
            if(key==KeyEvent.VK_TAB||key==KeyEvent.VK_ENTER||key==KeyEvent.VK_UP||key==KeyEvent.VK_DOWN
                    ||key==KeyEvent.VK_PAGE_UP||key==KeyEvent.VK_PAGE_DOWN||key==KeyEvent.VK_LEFT||key==KeyEvent.VK_RIGHT)
                clear(COMPLETION_INTERACTION);
            return false;
        }
        boolean plainTab=key==KeyEvent.VK_TAB&&event.getModifiersEx()==0;
        boolean explicit=key==KeyEvent.VK_ENTER&&event.isControlDown()&&event.isAltDown()
                &&!event.isShiftDown()&&!event.isMetaDown();
        if((!plainTab&&!explicit)||pending.insertion==null)return false;
        if(!pending.area.inlinePreviewVisible()){clear(PREVIEW_UNAVAILABLE);return false;}
        String insertion=pending.insertion;int offset=pending.request.caretOffset();
        clear(null); // A successful explicit accept is not cancellation.
        pending.area.beginAtomicEdit();
        try{
            pending.area.replaceRange(insertion,offset,offset);
            pending.area.setCaretPosition(offset+insertion.length());
        }finally{pending.area.endAtomicEdit();}
        return true;
    }
    private void clear(InlineSuggestionCancelReason reason){
        holdTimer.stop();var pending=active;if(pending==null)return;active=null;pending.detach();
        if(reason!=null){
            clearing=true;
            try{pending.onCancel.accept(reason);}
            catch(RuntimeException|LinkageError|ServiceConfigurationError|AssertionError error){
                LOG.log(Level.WARNING,"Inline suggestion cancellation callback failed",error);
            }finally{clearing=false;}
        }
    }
    private static void requireUi(){
        if(!SwingUtilities.isEventDispatchThread())throw new IllegalStateException("Inline suggestions require the Swing event thread");
    }
}
