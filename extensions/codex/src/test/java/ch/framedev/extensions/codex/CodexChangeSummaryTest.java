package ch.framedev.extensions.codex;

import ch.framedev.assistant.ProjectEditSession;
import ch.framedev.extensions.ExtensionContext;
import com.google.gson.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.io.*;
import java.lang.reflect.Proxy;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class CodexChangeSummaryTest {
    private static final Gson JSON=new Gson();
    @Test void realStagedReviewCountsAddedDeletedAndEmptyFiles(@TempDir Path root)throws Exception{
        Files.writeString(root.resolve("Old.java"),"a\nkeep\nb\nlast\n");
        Files.writeString(root.resolve("Newline.java"),"one");
        try(var session=ProjectEditSession.create(root,List.of(Path.of("Old.java"),Path.of("Newline.java")))){
            session.stageText(Path.of("Old.java"),"A\nkeep\nB\nextra\nlast\n");
            session.stageText(Path.of("Newline.java"),"one\n");
            session.stageText(Path.of("New.java"),"first\nsecond\n");
            session.stageText(Path.of("Empty.java"),"");
            var summary=CodexChangeSummary.staged(session.review());
            assertFalse(summary.fullAccess());assertEquals(4,summary.rows().size());
            var byName=new HashMap<String,CodexChangeSummary.Counts>();summary.rows().forEach(row->byName.put(row.displayName(),row.counts()));
            assertEquals(new CodexChangeSummary.Counts(3,2),byName.get("Old.java"));
            assertEquals(new CodexChangeSummary.Counts(1,1),byName.get("Newline.java"));
            assertEquals(new CodexChangeSummary.Counts(2,0),byName.get("New.java"));
            assertEquals(new CodexChangeSummary.Counts(0,0),byName.get("Empty.java"));
            assertEquals(6,summary.added());assertEquals(3,summary.deleted());assertEquals(0,summary.unknown());
            assertEquals("a\nkeep\nb\nlast\n",Files.readString(root.resolve("Old.java")));assertFalse(Files.exists(root.resolve("New.java")));
        }
        assertEquals(List.of(),CodexChangeSummary.staged(new ProjectEditSession.Review(List.of())).rows());
    }
    @Test void shortestEditCountsMatchReferenceLcsForRepeatedLines(){
        var random=new Random(47);
        for(int trial=0;trial<300;trial++){
            var a=new ArrayList<String>();var b=new ArrayList<String>();
            for(int i=random.nextInt(15);i>0;i--)a.add("abc".charAt(random.nextInt(3))+"\n");
            for(int i=random.nextInt(15);i>0;i--)b.add("abc".charAt(random.nextInt(3))+"\n");
            int[][] lcs=new int[a.size()+1][b.size()+1];
            for(int i=1;i<=a.size();i++)for(int j=1;j<=b.size();j++)lcs[i][j]=a.get(i-1).equals(b.get(j-1))?lcs[i-1][j-1]+1:Math.max(lcs[i-1][j],lcs[i][j-1]);
            int same=lcs[a.size()][b.size()];
            assertEquals(new CodexChangeSummary.Counts(b.size()-same,a.size()-same),CodexChangeSummary.compare(String.join("",a),String.join("",b)),a+" -> "+b);
        }
    }
    private static JsonObject change(String path,String kind,String diff){return JSON.toJsonTree(Map.of("path",path,"kind",Map.of("type",kind),"diff",diff)).getAsJsonObject();}
    private static JsonObject event(String id,String turn,String status,JsonObject... changes){
        return JSON.toJsonTree(Map.of("threadId","thread","turnId",turn,"item",Map.of("id",id,"type","fileChange","status",status,"changes",List.of(changes)))).getAsJsonObject();
    }
    @Test void patchFormatValidatedAndRepeatedFileReportsDoNotInventNetCounts(@TempDir Path root){
        assertEquals(new CodexChangeSummary.Counts(2,0),CodexChangeSummary.patchCounts(change("new","add","+literal\n---plain\n")));
        assertEquals(new CodexChangeSummary.Counts(0,2),CodexChangeSummary.patchCounts(change("old","delete","one\ntwo")));
        String patch="--- old\n+++ new\n@@ -2,2 +2,3 @@\n keep\n-old\n+new\n+another\n@@ -9 +10 @@\n-old\n+replacement\n\\ No newline at end of file\n";
        assertEquals(new CodexChangeSummary.Counts(3,2),CodexChangeSummary.unified(patch));
        assertNull(CodexChangeSummary.unified("@@ -1,3 +1 @@\n-a\n+b\n"));
        assertNull(CodexChangeSummary.patchCounts(change("binary","update","Binary files old and new differ")));
        assertNull(CodexChangeSummary.patchCounts(change("binary","add","a\0b")));
        var report=new CodexChangeSummary.Live(root);
        var first=event("one","turn","completed",change("src/A.java","update",patch),change("B.java","add","line\n"));
        report.accept("thread","turn","item/started",first);assertTrue(report.report("turn",true).rows().isEmpty());
        report.accept("thread","turn","item/completed",first);
        report.accept("thread","turn","item/completed",first);
        assertEquals(2,report.report("turn",true).rows().size());assertEquals(4,report.report("turn",true).added());
        report.accept("thread","turn","item/completed",event("ignored","wrong","completed",change("C.java","add","x")));
        report.accept("thread","turn","item/completed",event("failed","turn","failed",change("D.java","add","x")));
        report.accept("thread","turn","item/completed",event("two","turn","completed",change("src/A.java","update",patch),change("image","update","GIT binary patch")));
        var result=report.report("turn",true);assertEquals(3,result.rows().size());assertEquals(2,result.unknown());assertEquals(1,result.added());assertEquals(0,result.deleted());
        assertTrue(result.fullAccess());assertTrue(report.report("wrong",true).rows().isEmpty());
        var moved=change("B.java","update",patch);moved.getAsJsonObject("kind").addProperty("movePath","C.java");
        report.accept("thread","turn","item/completed",event("move","turn","completed",moved));
        report.accept("thread","turn","item/completed",event("postmove","turn","completed",change("C.java","update",patch)));
        assertEquals(3,report.report("turn",false).rows().size());assertEquals(3,report.report("turn",false).unknown());
    }
    @Test void compactCardExpandsAndMarksUnknownAndNoReviewForLive(){
        assertDoesNotThrow(()->CodexCancellationTest.edt(()->{
            var card=new CodexChangeCard();var report=new CodexChangeSummary.Report(false,true,List.of(
                    new CodexChangeSummary.Row("src/A.java","A.java",new CodexChangeSummary.Counts(3,1),"Modified"),
                    new CodexChangeSummary.Row("B.java","B.java",null,"Unavailable"),
                    new CodexChangeSummary.Row("C.java","C.java",new CodexChangeSummary.Counts(1,1),"Modified"),
                    new CodexChangeSummary.Row("D.java","D.java",new CodexChangeSummary.Counts(2,0),"New"),
                    new CodexChangeSummary.Row("E.java","E.java",new CodexChangeSummary.Counts(0,2),"Modified")),false);
            card.update(report);assertTrue(card.isVisible());assertEquals("5 files proposed",label(card,"codexEditedFilesTitle").getText());
            assertEquals("+6",label(card,"codexEditedFilesAdded").getText());assertEquals("-4",label(card,"codexEditedFilesDeleted").getText());
            assertEquals("1 unknown",label(card,"codexEditedFilesUnknown").getText());
            var rows=(JPanel)find(card,"codexEditedFileRows");assertEquals(3,rows.getComponentCount());
            var more=(JButton)find(card,"codexEditedFilesMore");more.doClick(0);assertEquals(5,rows.getComponentCount());more.doClick(0);assertEquals(3,rows.getComponentCount());
            card.proposalStatus("Proposal discarded");assertEquals("Proposal discarded",label(card,"codexEditedFilesStatus").getText());
            card.update(new CodexChangeSummary.Report(true,true,List.of(),false));assertEquals("No completed file-change reports",label(card,"codexEditedFilesStatus").getText());
            assertFalse(label(card,"codexEditedFilesAdded").isVisible(),"do not imply zero live edits");
            card.clear();assertFalse(card.isVisible());return null;
        }));
    }
    @Test void failedChatTurnDisplaysUsefulRealFailureAndNoChangeCard(@TempDir Path root)throws Exception{
        var extension=new CodexExtension();
        ExtensionContext context=(ExtensionContext)Proxy.newProxyInstance(ExtensionContext.class.getClassLoader(),new Class<?>[]{ExtensionContext.class},(p,m,args)->switch(m.getName()){
            case "runOnUiThread"->{SwingUtilities.invokeLater((Runnable)args[0]);yield null;}
            default->throw new UnsupportedOperationException(m.getName());
        });
        String java=Path.of(System.getProperty("java.home"),"bin",CodexProcess.windows(System.getProperty("os.name"))?"java.exe":"java").toString();
        try(var server=new CodexProcess(List.of(java,"-cp",System.getProperty("java.class.path"),RejectFixture.class.getName()),root.resolve("server"),ignored->{})){
            CodexCancellationTest.edt(()->{
                CodexCancellationTest.set(extension,"context",context);CodexCancellationTest.invoke(extension,"build");
                CodexCancellationTest.set(extension,"client",server);CodexCancellationTest.set(extension,"authenticated",true);
                CodexCancellationTest.set(extension,"busy",true);CodexCancellationTest.set(extension,"runningStage",true);return null;
            });
            var turn=CodexExtension.class.getDeclaredMethod("runTurn",Path.class,List.class,String.class,boolean.class);turn.setAccessible(true);
            try{
                var worker=Thread.startVirtualThread(()->{try{turn.invoke(extension,root,List.of(),"fixture",false);}catch(Exception e){throw new RuntimeException(e);}});
                CodexCancellationTest.await(()->!Boolean.TRUE.equals(CodexCancellationTest.field(extension,"busy")));
                worker.join(1000);
                CodexCancellationTest.edt(()->{
                    var badge=(JLabel)CodexCancellationTest.field(extension,"turnBadge");
                    assertEquals("Failed",badge.getText());assertTrue(badge.getToolTipText().contains("-32603"));assertTrue(badge.getToolTipText().contains("restricted environment"));
                    assertFalse(((CodexChangeCard)CodexCancellationTest.field(extension,"changeCard")).isVisible());return null;
                });
            }finally{CodexCancellationTest.edt(()->{extension.close();return null;});}
        }
    }
    private static JLabel label(Container parent,String name){return (JLabel)find(parent,name);}
    private static Component find(Container parent,String name){
        for(Component c:parent.getComponents()){if(name.equals(c.getName()))return c;if(c instanceof Container child){var found=find(child,name);if(found!=null)return found;}}
        return null;
    }
    public static final class RejectFixture{
        public static void main(String[] args)throws Exception{
            try(var in=new BufferedReader(new InputStreamReader(System.in));var out=new PrintWriter(System.out,true)){
                for(String line;(line=in.readLine())!=null;){
                    var request=JsonParser.parseString(line).getAsJsonObject();
                    out.println(JSON.toJson(Map.of("id",request.get("id"),"error",Map.of("code",-32603,"message","fixture permission rejection"))));
                }
            }
        }
    }
}
