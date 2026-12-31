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
            return new InlineCompletionPopup(area,new CodeCompletion().getListCellRenderer(),()->List.of(method,variable),accepted::set,c->docs.computeIfAbsent(c,ignored->new CompletableFuture<>()));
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
    private static JList<?> find(Container parent){
        for(Component child:parent.getComponents()){
            if(child instanceof JList<?> l&&"completionChoices".equals(l.getName()))return l;
            if(child instanceof Container c){var found=find(c);if(found!=null)return found;}
        }
        return null;
    }
}
