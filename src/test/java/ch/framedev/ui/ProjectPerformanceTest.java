package ch.framedev.ui;

import static org.junit.jupiter.api.Assertions.*;
import java.awt.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import javax.swing.*;
import javax.swing.tree.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

class ProjectPerformanceTest {
    @Test void searchStreamsAndPreservesDirtyBuffers(@TempDir Path root) throws Exception {
        Path current = Files.writeString(root.resolve("main.txt"), "disk contents\n");
        Path ignored = Files.createDirectories(root.resolve("target")).resolve("generated.txt");
        Files.writeString(ignored, "needle\n");
        var index = ProjectFiles.index(root, () -> false);
        assertEquals(List.of(current), index.files().stream().map(ProjectFiles.Choice::value).toList());
        var result = ProjectFiles.search(root, "needle", Map.of(current, "unsaved needle\n"), () -> false);
        assertEquals(1, result.hits().size());
        assertEquals(8, result.hits().getFirst().column());
        assertEquals("disk contents\n", Files.readString(current));
        Files.writeString(current, "needle ".repeat(1100));
        var capped = ProjectFiles.search(root, "needle", Map.of(), () -> false);
        assertEquals(ProjectFiles.MAX_MATCHES, capped.hits().size());
        assertTrue(capped.walk().stopped());
        assertTrue(capped.hits().stream().allMatch(h -> h.text().length() <= 701));
        assertTrue(ProjectFiles.index(root, () -> true).files().isEmpty());
    }

    @Test void boundedRankingMatchesOldOrdering() {
        var random = new Random(17);
        var data = new ArrayList<ProjectFiles.Choice<Integer>>();
        for(int i = 0; i < 30_000; i++) {
            String path = "x".repeat(random.nextInt(30)) + (i % 9 == 0 ? "nomatch" : "needle") + i;
            data.add(new ProjectFiles.Choice<>(path, i));
        }
        var expected = data.stream().filter(v -> v.normalized().contains("needle"))
                .sorted(Comparator.comparingInt(v -> v.normalized().indexOf("needle")))
                .limit(300).map(ProjectFiles.Choice::value).toList();
        assertEquals(expected, ProjectFiles.top(data, "needle", 300, () -> false));
        assertEquals(List.of(), ProjectFiles.top(data, "", 300, () -> true));
    }

    @Test void wideExplorerAndQuickOpenRemainResponsive(@TempDir Path root) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path sub = Files.createDirectories(root.resolve("wide"));
        for(int i = 0; i < 200; i++) {
            Files.writeString(root.resolve("root-"+i+".txt"), "root");
            Files.writeString(sub.resolve("leaf-"+i+".txt"), "nested");
        }
        Files.writeString(sub.resolve("uniquefile.txt"), "unique");
        var editor = edt(() -> {
            var value = new Editor(new String[0]);
            value.setSize(900, 650);
            value.addNotify();
            value.folder(root);
            return value;
        });
        try {
            var tree = edt(() -> (JTree)editor.explorer.getViewport().getView());
            await(() -> edt(() -> tree.getRowCount() == 202));
            edt(() -> {
                tree.expandRow(1);
                return null;
            });
            await(() -> edt(() -> tree.getRowCount() == 403));
            Files.writeString(sub.resolve("new-file.txt"), "new");
            edt(() -> { editor.explorer.refresh(sub.resolve("new-file.txt")); return null; });
            await(() -> edt(() -> tree.getRowCount() == 404
                    && tree.getSelectionPath().getLastPathComponent().toString().equals("new-file.txt")));
            edt(() -> {
                SwingUtilities.invokeLater(() -> editor.actions.get("quickOpen").actionPerformed(null));
                return null;
            });
            await(() -> edt(() -> find(editor.getOwnedWindows(), "quick-open-query") instanceof JTextField));
            edt(() -> {
                ((JTextField)find(editor.getOwnedWindows(), "quick-open-query")).setText("uniquefile");
                return null;
            });
            await(() -> edt(() -> {
                var list = (JList<?>)find(editor.getOwnedWindows(), "quick-open-results");
                return list != null && list.getModel().getSize() == 1
                        && list.getModel().getElementAt(0).toString().contains("uniquefile");
            }));
            // Switching the project must not apply an outdated asynchronous refresh.
            edt(() -> {
                for (Window child : editor.getOwnedWindows()) child.dispose();
                editor.explorer.refresh(null);
                editor.explorer.showFolder(sub, editor::open);
                return null;
            });
            await(() -> edt(() -> {
                var newer = (JTree)editor.explorer.getViewport().getView();
                return newer.getRowCount() == 203 && editor.explorer.directory().equals(sub);
            }));
        } finally {
            edt(() -> {
                for(Window child : editor.getOwnedWindows()) child.dispose();
                editor.dispose(); return null;
            });
        }
    }

    @Test void explorerDoubleClickStillOpensFilesAfterRepeatedRefreshes(@TempDir Path folder) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path root=folder.toRealPath();
        for(int i=0;i<10;i++)Files.writeString(root.resolve("file-"+i+".txt"),"content "+i);
        var editor=edt(()->{
            var value=new Editor(new String[0]);value.setSize(900,650);value.setVisible(true);
            value.folder(root);return value;
        });
        try {
            var tree=edt(()->(JTree)editor.explorer.getViewport().getView());
            for(int i=0;i<10;i++){
                String name="file-"+i+".txt";Path target=root.resolve(name);
                if(i%2==0){
                    String fresh="refresh-"+i+".txt";
                    Files.writeString(root.resolve(fresh),"new");
                    edt(()->{editor.explorer.refresh(root.resolve(fresh));return null;});
                    await(()->edt(()->rowByName(tree,fresh)>=0));
                }
                await(()->edt(()->rowByName(tree,name)>=0));
                edt(()->{
                    int row=rowByName(tree,name);tree.scrollRowToVisible(row);
                    var bounds=tree.getRowBounds(row);
                    int x=bounds.x+bounds.width+8;
                    assertTrue(x<tree.getWidth(),"Fixture must double-click full row outside the label");
                    int y=bounds.y+bounds.height/2;
                    tree.dispatchEvent(new java.awt.event.MouseEvent(tree,java.awt.event.MouseEvent.MOUSE_CLICKED,
                            System.currentTimeMillis(),0,x,y,2,false,java.awt.event.MouseEvent.BUTTON1));
                    return null;
                });
                await(()->edt(()->editor.current()!=null&&target.equals(editor.current().path)&&!editor.hasPendingInteractiveOpen()));
                assertEquals("content "+i,edt(()->editor.current().area.getText()));
            }
            edt(()->{
                var last=tree.getRowBounds(tree.getRowCount()-1);
                int y=last.y+last.height+4;
                if(y<tree.getHeight()){
                    int count=editor.documents.size();
                    tree.dispatchEvent(new java.awt.event.MouseEvent(tree,java.awt.event.MouseEvent.MOUSE_CLICKED,
                            System.currentTimeMillis(),0,last.x+8,y,2,false,java.awt.event.MouseEvent.BUTTON1));
                    assertEquals(count,editor.documents.size());assertFalse(editor.hasPendingInteractiveOpen());
                }
                return null;
            });
        }finally{edt(()->{editor.dispose();return null;});}
    }

    private static int rowByName(JTree tree,String name){
        for(int row=0;row<tree.getRowCount();row++)
            if(name.equals(tree.getPathForRow(row).getLastPathComponent().toString()))return row;
        return -1;
    }

    private static Component find(Component[] roots, String name) {
        for(var component : roots) {
            if(name.equals(component.getName())) return component;
            if(component instanceof Container parent) {
                var found = find(parent.getComponents(), name);
                if(found!=null)return found;
            }
        }
        return null;
    }
    private static <T> T edt(Callable<T> task) throws Exception {
        var future = new FutureTask<>(task);
        SwingUtilities.invokeAndWait(future);
        return future.get();
    }
    private static void await(Callable<Boolean> condition) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while(System.nanoTime()<end) {
            if(condition.call()) return;
            Thread.sleep(30);
        }
        fail("Project UI did not finish loading");
    }
}
