package ch.framedev.editor;

import org.eclipse.lsp4j.CompletionItem;
import org.eclipse.lsp4j.CompletionItemKind;
import org.eclipse.lsp4j.CompletionItemLabelDetails;
import org.fife.ui.autocomplete.*;
import org.fife.ui.rsyntaxtextarea.RSyntaxTextArea;
import org.junit.jupiter.api.*;
import javax.swing.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.awt.event.ActionEvent;
import java.util.List;
import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.jupiter.api.Assertions.*;

class CompletionPresentationTest {
    private static CodeCompletion.ServerProposal proposal(CompletionItemKind kind,String label,String signature,String detail,String description){
        var provider=new DefaultCompletionProvider();
        var item=new CompletionItem(label);item.setKind(kind);item.setDetail(detail);
        var labels=new CompletionItemLabelDetails();labels.setDetail(signature);labels.setDescription(description);item.setLabelDetails(labels);
        return new CodeCompletion.ServerProposal(provider,label,"fixture",item,"",0,0,1);
    }
    @Test void serverMetadataPreservesActualTypeLabelsAndNeverGuesses(){
        var method=proposal(CompletionItemKind.Method,"calculate","(double price, String label)","double","PriceService");
        var row=CodeCompletion.presentation(method);
        assertEquals("calculate(double price, String label)",row.label());
        assertEquals("Method",row.kind());assertTrue(row.detail().contains("double"));assertTrue(row.detail().contains("PriceService"));
        assertEquals("calculate",method.getReplacementText());
        assertEquals("Field",CodeCompletion.presentation(proposal(CompletionItemKind.Field,"name",null,"String",null)).kind());
        assertEquals("Class",CodeCompletion.presentation(proposal(CompletionItemKind.Class,"Customer",null,null,null)).kind());
        assertEquals("Variable",CodeCompletion.presentation(proposal(CompletionItemKind.Variable,"count",null,"int",null)).kind());
        assertEquals("Property",CodeCompletion.presentation(proposal(CompletionItemKind.Property,"title",null,"string",null)).kind());
        assertEquals("Keyword",CodeCompletion.presentation(proposal(CompletionItemKind.Keyword,"return",null,null,null)).kind());
        assertEquals("Suggestion",CodeCompletion.presentation(proposal(null,"unknown",null,null,null)).kind());
        assertEquals("",CodeCompletion.presentation(proposal(null,"unknown",null,null,null)).detail());
        assertEquals("Method",CodeCompletion.presentation(proposal(CompletionItemKind.Method,"run(int n)", "(int n)", "run(int n)",null)).kind());
        assertEquals("run(int n)",CodeCompletion.presentation(proposal(CompletionItemKind.Method,"run(int n)", "(int n)", "run(int n)",null)).label());
    }
    private static <T>T edt(Callable<T> task)throws Exception{
        var f=new FutureTask<>(task);SwingUtilities.invokeAndWait(f);return f.get();
    }
    @Test void themedRendererPaintsReadableSingleRow()throws Exception{
        edt(()->{
            var list=new JList<>();list.setFont(new Font(Font.MONOSPACED,Font.PLAIN,14));
            var method=proposal(CompletionItemKind.Method,"calculate","(double price, String label)","double","PriceService");
            var renderer=new CompletionCell();
            for(Color bg:List.of(new Color(0x20232A),Color.WHITE)){
                list.setBackground(bg);list.setForeground(bg==Color.WHITE?Color.BLACK:Color.WHITE);
                list.setSelectionBackground(new Color(0x7355BB));list.setSelectionForeground(Color.WHITE);
                for(boolean selected:new boolean[]{false,true}){
                    var cell=(JComponent)renderer.getListCellRendererComponent(list,method,0,selected,false);
                    assertEquals(selected?list.getSelectionBackground():bg,cell.getBackground());
                    assertTrue(cell.getAccessibleContext().getAccessibleName().contains("double price, String label"));
                    assertTrue(cell.getAccessibleContext().getAccessibleName().contains("Method"));
                    cell.setSize(320,cell.getPreferredSize().height);
                    var image=new BufferedImage(320,cell.getHeight(),BufferedImage.TYPE_INT_ARGB);Graphics2D g=image.createGraphics();
                    try{cell.paint(g);}finally{g.dispose();}
                    assertEquals(cell.getBackground().getRGB(),image.getRGB(1,1));
                    assertTrue(java.util.stream.IntStream.range(0,image.getWidth()).anyMatch(x->image.getRGB(x,15)!=cell.getBackground().getRGB()));
                }
            }
            return null;
        });
    }
    @Test void documentationFutureCancellationReachesWireRequest(){
        var wire=new CompletableFuture<CompletionItem>();
        var mapped=CodeCompletion.cancellableDocumentation(wire,"fallback");
        assertTrue(mapped.cancel(false));
        assertTrue(wire.isCancelled());
        var normal=new CompletionItem("method"); normal.setDocumentation("details");
        assertEquals("details",CodeCompletion.cancellableDocumentation(CompletableFuture.completedFuture(normal),"fallback").join());
    }
    @Test void realInlinePopupDisplaysMetadataAndAcceptsOriginalSelection()throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var method=proposal(CompletionItemKind.Method,"calculate","(double price, String label)","double","PriceService");
        var variable=proposal(CompletionItemKind.Variable,"result",null,"double",null);
        var accepted=new AtomicReference<Completion>();
        var docs=new ConcurrentHashMap<Completion,CompletableFuture<String>>();
        var area=new RSyntaxTextArea();var frame=new JFrame("Completion renderer test");
        var popup=edt(()->{
            frame.add(new JScrollPane(area));frame.setSize(720,450);frame.setVisible(true);frame.toFront();area.requestFocusInWindow();
            return new InlineCompletionPopup(area,new CodeCompletion().rendererForCompletion(),()->List.of(method,variable),accepted::set,c->docs.computeIfAbsent(c,ignored->new CompletableFuture<>()));
        });
        try{
            long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
            while(!edt(area::isFocusOwner)&&System.nanoTime()<deadline)Thread.sleep(50);
            edt(()->{
                assertTrue(area.isFocusOwner());popup.show(List.of(method,variable));assertTrue(popup.visible());assertTrue(area.isFocusOwner());
                JList<?> list=find(frame.getLayeredPane());
                assertNotNull(list);assertEquals(JList.VERTICAL,list.getLayoutOrientation());assertEquals(2,list.getModel().getSize());
                @SuppressWarnings("unchecked") ListCellRenderer<Object> renderer=(ListCellRenderer<Object>)list.getCellRenderer();
                @SuppressWarnings("unchecked") JList<Object> items=(JList<Object>)list;
                var cell=(JComponent)renderer.getListCellRendererComponent(items,method,0,true,false);
                assertTrue(cell.getAccessibleContext().getAccessibleName().contains("String label"));
                area.getActionMap().get("frame.inlineCompletion.RIGHT").actionPerformed(new ActionEvent(area,0,"right"));
                assertNotNull(docs.get(method));
                area.getActionMap().get("frame.inlineCompletion.DOWN").actionPerformed(new ActionEvent(area,0,"down"));
                assertTrue(docs.get(method).isCancelled(),"changing selection cancels obsolete documentation");
                assertNotNull(docs.get(variable));
                area.getActionMap().get("frame.inlineCompletion.LEFT").actionPerformed(new ActionEvent(area,0,"left"));
                assertTrue(docs.get(variable).isCancelled(),"closing documentation cancels request");
                area.getActionMap().get("frame.inlineCompletion.ENTER").actionPerformed(new ActionEvent(area,0,"enter"));
                assertSame(variable,accepted.get());assertFalse(popup.visible());
                return null;
            });
        }finally{edt(()->{popup.dispose();frame.dispose();return null;});}
    }
    @Test void completionContextAndIncompleteReplyTravelOnActualProtocol(@org.junit.jupiter.api.io.TempDir java.nio.file.Path root)throws Exception{
        var file=java.nio.file.Files.writeString(root.resolve("test.txt"),"value.");
        var log=root.resolve("launch.log");
        String javaExe=java.nio.file.Path.of(System.getProperty("java.home"),"bin",
                System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
        var command=java.util.Map.of("test",List.of(javaExe,"-cp",System.getProperty("surefire.test.class.path",
                System.getProperty("java.class.path")),CrashLspFixture.class.getName(),log.toString(),"smartCompletion"));
        try(var servers=new LanguageServers();var doc=servers.connect(file,root,"test",command)){
            var requested=new CompletableFuture<LanguageServers.CompletionReply>();
            var trigger=CodeCompletion.context(false,Set.of("."),null,"value.",6,6,-1);
            doc.requestDetailed("value.",new org.eclipse.lsp4j.Position(0,6),trigger,requested::complete,requested::completeExceptionally);
            var first=requested.get(20,TimeUnit.SECONDS);
            assertTrue(first.incomplete());assertEquals("actualMember",first.items().getFirst().getLabel());
            long epoch=doc.connectionGeneration();
            var second=new CompletableFuture<LanguageServers.CompletionReply>();
            var context=CodeCompletion.context(false,Set.of("."),new CodeCompletion.IncompleteSnapshot("value.",6,6,epoch),"value.a",7,6,epoch);
            doc.requestDetailed("value.a",new org.eclipse.lsp4j.Position(0,7),context,second::complete,second::completeExceptionally);
            assertFalse(second.get(20,TimeUnit.SECONDS).incomplete());
            var manual=new CompletableFuture<LanguageServers.CompletionReply>();
            doc.requestDetailed("value.a",new org.eclipse.lsp4j.Position(0,7),CodeCompletion.context(true,Set.of("."),null,"value.a",7,6,epoch),manual::complete,manual::completeExceptionally);
            assertTrue(manual.get(20,TimeUnit.SECONDS).incomplete());
            assertEquals(List.of("TriggerCharacter:.","TriggerForIncompleteCompletions:","Invoked:"),
                    java.nio.file.Files.readAllLines(root.resolve("launch.log.events")));
        }
        LanguageServers.awaitShutdowns();
    }
    @Test void queuedAutomaticCompletionCannotCancelExplicitRequest(@org.junit.jupiter.api.io.TempDir java.nio.file.Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        var file=java.nio.file.Files.writeString(root.resolve("test.txt"),"foo");
        var log=root.resolve("launch.log");
        String javaExe=java.nio.file.Path.of(System.getProperty("java.home"),"bin",
                System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
        var command=java.util.Map.of("test",List.of(javaExe,"-cp",System.getProperty("surefire.test.class.path",
                System.getProperty("java.class.path")),CrashLspFixture.class.getName(),log.toString(),"completionPriority"));
        try(var servers=new LanguageServers();var doc=servers.connect(file,root,"test",command)){
            var area=edt(()->new RSyntaxTextArea("foo"));
            var frame=edt(()->new JFrame("Explicit completion fixture"));
            var completion=edt(()->{
                var value=new CodeCompletion();value.install(area);
                value.configure(new ch.framedev.config.Completions.Vocabulary(java.util.Set.of(),java.util.Map.of(),java.util.Map.of()),java.util.Set.of(),true,doc);
                value.setAutoActivationDelay(10000);
                frame.add(new JScrollPane(area));frame.setSize(640,400);frame.setVisible(true);frame.toFront();
                area.setCaretPosition(3);area.requestFocusInWindow();return value;
            });
            try{
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(15);
                while(!edt(area::isFocusOwner)&&System.nanoTime()<deadline)Thread.sleep(25);
                assertTrue(edt(area::isFocusOwner),"Editor must have focus");
                // Establish a healthy server without starting an automatic completion.
                doc.query("foo",(service,id)->service.hover(new org.eclipse.lsp4j.HoverParams(id,new org.eclipse.lsp4j.Position(0,1)))).get(15,TimeUnit.SECONDS);
                for(int iteration=0;iteration<3;iteration++){
                    String prefix="foo"+iteration, expected=prefix+"Explicit";
                    edt(()->{
                        completion.hidePopupWindow();area.setText(prefix);area.setCaretPosition(prefix.length());
                        completion.showSuggestions();
                        // This is the timer entry point that could fire after Ctrl+Space.
                        completion.doCompletion();
                        return null;
                    });
                    long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
                    while(!edt(()->completion.isPopupVisible()&&completion.getCompletionProvider().getCompletions(area).stream()
                            .anyMatch(c->c.getInputText().equals(expected)))&&System.nanoTime()<until)Thread.sleep(25);
                    assertTrue(edt(()->completion.isPopupVisible()&&completion.getCompletionProvider().getCompletions(area).stream()
                            .anyMatch(c->c.getInputText().equals(expected))),"Explicit completion must win iteration "+iteration
                            +"; focus="+edt(area::isFocusOwner)+" events="+java.nio.file.Files.readAllLines(log.resolveSibling(log.getFileName()+".events")));
                    assertTrue(edt(area::isFocusOwner));
                    // Even a timer arriving after the explicit answer must not replace it.
                    edt(()->{completion.doCompletion();return null;});
                }
                var events=java.nio.file.Files.readAllLines(log.resolveSibling(log.getFileName()+".events"));
                assertEquals(List.of("explicit","explicit","explicit"),events,"No queued automatic request may supersede an explicit request");
            }finally{edt(()->{completion.uninstall();frame.dispose();return null;});}
        }
        LanguageServers.awaitShutdowns();
    }

    @Test void smartCompletionContextUsesOnlyAdvertisedTriggersAndExactIncompletePrefix(){
        var old=new CodeCompletion.IncompleteSnapshot("value.ab",8,6,9L);
        assertEquals(org.eclipse.lsp4j.CompletionTriggerKind.Invoked,
                CodeCompletion.context(true,Set.of("."),old,"value.ab",8,6,9L).getTriggerKind());
        var dot=CodeCompletion.context(false,Set.of("."),null,"value.",6,6,9L);
        assertEquals(org.eclipse.lsp4j.CompletionTriggerKind.TriggerCharacter,dot.getTriggerKind());assertEquals(".",dot.getTriggerCharacter());
        assertNull(CodeCompletion.context(false,Set.of(":"),null,"value.",6,6,9L));
        assertEquals(org.eclipse.lsp4j.CompletionTriggerKind.TriggerForIncompleteCompletions,
                CodeCompletion.context(false,Set.of("."),old,"value.abc",9,6,9L).getTriggerKind());
        assertNull(CodeCompletion.context(false,Set.of("."),old,"other.abc",9,6,9L));
        assertNull(CodeCompletion.context(false,Set.of("."),old,"value.abc",9,6,10L));
        assertNull(CodeCompletion.context(false,Set.of("."),old,"value.ab!",9,6,9L));
    }

    @Test void structuredRangesKeepExactEligibleLabelsAndRejectObsoleteSnapshot()throws Exception{
        edt(()->{
            String text="field: value\n".repeat(10000)+"key: foo-bar";
            var area=new RSyntaxTextArea(text);area.setCaretPosition(text.length());
            var completion=new CodeCompletion();
            completion.configure(new ch.framedev.config.Completions.Vocabulary(java.util.Set.of(),java.util.Map.of(),java.util.Map.of()),java.util.Set.of(),false,null);
            var provider=completion.getCompletionProvider();
            var items=new java.util.ArrayList<CompletionItem>();
            for(int i=0;i<400;i++){
                String label=String.format(java.util.Locale.ROOT,"foo-bar%04d",i);var item=new CompletionItem(label);
                item.setSortText(String.format(java.util.Locale.ROOT,"%04d",399-i));
                var range=new org.eclipse.lsp4j.Range(new org.eclipse.lsp4j.Position(10000,5),new org.eclipse.lsp4j.Position(10000,12));
                if(i==399)item.setTextEdit(org.eclipse.lsp4j.jsonrpc.messages.Either.forRight(new org.eclipse.lsp4j.InsertReplaceEdit(label,range,range)));
                else item.setTextEdit(org.eclipse.lsp4j.jsonrpc.messages.Either.forLeft(new org.eclipse.lsp4j.TextEdit(range,label)));
                items.add(item);
            }
            var invalid=new CompletionItem("foo-bar-invalid");invalid.setSortText("0000");
            invalid.setTextEdit(org.eclipse.lsp4j.jsonrpc.messages.Either.forLeft(new org.eclipse.lsp4j.TextEdit(new org.eclipse.lsp4j.Range(new org.eclipse.lsp4j.Position(10000,5),new org.eclipse.lsp4j.Position(10000,Integer.MAX_VALUE)),"invalid")));
            items.add(invalid);
            inject(provider,"serverItems",List.copyOf(items));inject(provider,"serverStart",text.length()-3);
            inject(provider,"serverCaret",text.length());inject(provider,"serverEpoch",1L);
            inject(provider,"currentEpoch",(java.util.function.LongSupplier)()->1L);inject(provider,"snapshot",text);inject(provider,"hasServer",true);
            var rows=provider.getCompletions(area);
            var labels=rows.stream().map(Completion::getInputText).collect(java.util.stream.Collectors.toSet());
            assertEquals(300,rows.size());assertEquals(300,labels.size());assertTrue(labels.contains("foo-bar0399"));
            assertTrue(labels.contains("foo-bar0100"));assertFalse(labels.contains("foo-bar0099"));assertFalse(labels.contains("foo-bar-invalid"));
            area.setText(text.replaceFirst("field", "other"));area.setCaretPosition(text.length());
            assertTrue(provider.getCompletions(area).stream().noneMatch(c->c.getInputText().startsWith("foo-bar")),"Obsolete snapshot must not be reused even at identical caret");
            return null;
        });
    }
    private static void inject(Object target,String name,Object value)throws Exception{
        var field=target.getClass().getDeclaredField(name);field.setAccessible(true);field.set(target,value);
    }

    private static JList<?> find(Container parent){
        for(Component child:parent.getComponents()){
            if(child instanceof JList<?> l&&"completionChoices".equals(l.getName()))return l;
            if(child instanceof Container c){var found=find(c);if(found!=null)return found;}
        }
        return null;
    }
}
