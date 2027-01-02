package ch.framedev.ui;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.io.CleanupMode;
import ch.framedev.config.Yaml;
import ch.framedev.theme.Theme;
import javax.swing.tree.*;
import java.awt.image.BufferedImage;
import java.awt.event.ComponentEvent;
import javax.swing.*;
import java.awt.*;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

class TestExplorerGuiTest {
    @TempDir static Path home;
    // Keep synthetic Maven/Surefire workspaces on failure so hs_err/replay remain available.
    @TempDir(cleanup = CleanupMode.ON_SUCCESS) Path project;

    @BeforeAll static void settings() throws Exception {
        String original = System.getProperty("user.home");
        try {
            System.setProperty("user.home", home.toString());
            Yaml.install();
            Path settings = Yaml.HOME.resolve("settings.yml");
            Files.writeString(settings, Files.readString(settings)
                    .replace("autoUpdateLanguageServers: true", "autoUpdateLanguageServers: false"));
        } finally { System.setProperty("user.home", original); }
    }

    @Test void mavenForkAbortIsOnlyRecognizedFromActualCrashIndicators(){
        assertTrue(TestExplorer.possibleMavenJvmAbort("[ERROR] Process Exit Code: 134"));
        assertTrue(TestExplorer.possibleMavenJvmAbort("#  SIGSEGV (0xb) at pc=0x1234"));
        assertTrue(TestExplorer.possibleMavenJvmAbort("# A fatal error has been detected by the Java Runtime Environment:"));
        assertFalse(TestExplorer.possibleMavenJvmAbort("Process Exit Code: 1"));
        assertFalse(TestExplorer.possibleMavenJvmAbort("expected 1 but was 134"));
    }
    @Test void testExplorerRunsRealJUnitAndShowsFailure() throws Exception {
        verifyRealJUnitAndSourceInvalidation(project);
    }

    @Test void testExplorerTracksUnsavedSourceThroughAliasedProjectRoot() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Path real=Files.createDirectory(project.resolve("real-project"));
        Path alias=project.resolve("aliased-project");
        try { Files.createSymbolicLink(alias,real); }
        catch (java.io.IOException | UnsupportedOperationException | SecurityException unavailable) {
            Assumptions.assumeTrue(false,"Directory symlinks unavailable on this executor");
        }
        assertNotEquals(alias.toAbsolutePath().normalize(),alias.toRealPath());
        // Editor documents use canonical paths while the project selection can retain a symlink alias.
        verifyRealJUnitAndSourceInvalidation(alias);
    }

    private void verifyRealJUnitAndSourceInvalidation(Path project) throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Files.writeString(project.resolve("pom.xml"), """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                  <modelVersion>4.0.0</modelVersion>
                  <groupId>frame.test</groupId><artifactId>explorer-smoke</artifactId><version>1</version>
                  <properties><maven.compiler.release>17</maven.compiler.release></properties>
                  <dependencies><dependency><groupId>org.junit.jupiter</groupId><artifactId>junit-jupiter</artifactId>
                  <version>5.11.4</version><scope>test</scope></dependency></dependencies>
                  <build><plugins>
                    <plugin><groupId>org.apache.maven.plugins</groupId><artifactId>maven-compiler-plugin</artifactId><version>3.16.0</version></plugin>
                    <plugin><groupId>org.apache.maven.plugins</groupId><artifactId>maven-surefire-plugin</artifactId><version>3.5.2</version></plugin>
                  </plugins></build>
                </project>
                """);
        Path file = project.resolve("src/test/java/example/ExplorerFixtureTest.java");
        Files.createDirectories(file.getParent());
        Files.writeString(file, """
                package example;
                import org.junit.jupiter.api.Test;
                import static org.junit.jupiter.api.Assertions.*;
                class ExplorerFixtureTest {
                    @Test void passes() throws Exception {
                        String selected = System.getenv("JAVA_HOME");
                        assertNotNull(selected,"Maven process must identify its chosen runtime");
                        assertEquals(java.nio.file.Path.of(selected).toRealPath(),java.nio.file.Path.of(System.getProperty("java.home")).toRealPath());
                        System.out.println("FRAME_FIXTURE_JVM "+System.getProperty("java.vendor")+" "+System.getProperty("java.version"));
                        assertTrue(true);
                    }
                    @Test void fails() { assertEquals(1, 2, "intentional failure"); }
                }
                """);
        System.out.println("TEST EXPLORER SYNTHETIC PROJECT (retained on failure): "+project);
        var ref = new AtomicReference<Editor>();
        try {
            SwingUtilities.invokeAndWait(() -> {
                try {
                    var editor = new Editor(new String[0]);
                    ref.set(editor);
                    editor.folder(project);
                    editor.actions.get("testExplorer").actionPerformed(null);
                } catch (Exception ex) { throw new AssertionError(ex); }
            });
            Editor editor = ref.get();
            var status = new AtomicReference<JLabel>();
            var output = new AtomicReference<JTextArea>();
            var run = new AtomicReference<JButton>();
            SwingUtilities.invokeAndWait(() -> {
                status.set((JLabel) component(editor.terminals, "testExplorerStatus"));
                output.set((JTextArea) component(editor.terminals, "testExplorerOutput"));
                run.set(button(editor.terminals, "Run all"));
                assertNotNull(status.get());
                assertNotNull(output.get());
                assertNotNull(run.get());
            });
            waitEdt(() -> run.get().isEnabled(), 15_000);
            SwingUtilities.invokeAndWait(() -> {
                assertEquals("2 tests discovered", status.get().getText());
                run.get().doClick();
            });
            waitEdt(() -> !editor.tests.hasActiveRun() && status.get().getText().contains(" passed"), 120_000);
            SwingUtilities.invokeAndWait(() -> {
                assertTrue(status.get().getText().contains("1 passed | 1 failed"), status.get().getText()
                        + "\n" + output.get().getText());
                assertTrue(output.get().getText().contains("intentional failure"), output.get().getText());
                assertTrue(output.get().getText().contains("Maven Java runtime:"), output.get().getText());
                assertTrue(output.get().getText().contains("FRAME_FIXTURE_JVM"), output.get().getText());
            });
            var testPanel=new AtomicReference<JPanel>();
            var testsTree=new AtomicReference<JTree>();
            var failedButton=new AtomicReference<JButton>();
            SwingUtilities.invokeAndWait(()->{
                testPanel.set((JPanel)component(editor.terminals,"testExplorer"));
                testsTree.set((JTree)component(testPanel.get(),"testExplorerTree"));
                var byState=(JComboBox<?>)component(testPanel.get(),"testExplorerStateFilter");
                byState.setSelectedIndex(1);
                failedButton.set(button(testPanel.get(),"testExplorerRunFailed"));
                assertTrue(failedButton.get().isEnabled());
                assertEquals(1,caseRows(testsTree.get()).size());
                int row=caseRows(testsTree.get()).getFirst();
                testsTree.get().setSelectionRow(row);
                var detail=(JTextArea)component(testPanel.get(),"testExplorerDetails");
                assertTrue(detail.getText().contains("intentional failure"),detail.getText());
                assertTrue(detail.getText().contains("Failure details / stack trace"),detail.getText());
                var search=(JTextField)component(testPanel.get(),"testExplorerOutputSearch");
                search.setText("intentional failure");search.postActionEvent();
                assertEquals("intentional failure",output.get().getSelectedText());
                failedButton.get().doClick();
                assertTrue(editor.tests.hasActiveRun());
                var progress=(JProgressBar)component(testPanel.get(),"testExplorerProgress");
                assertTrue(progress.isVisible());assertEquals(1,progress.getMaximum());
            });
            waitEdt(()->!editor.tests.hasActiveRun()&&status.get().getText().contains("0 passed | 1 failed"),120_000);
            SwingUtilities.invokeAndWait(()->{
                var byState=(JComboBox<?>)component(testPanel.get(),"testExplorerStateFilter");
                byState.setSelectedIndex(0);
                assertEquals(2,caseRows(testsTree.get()).size());
                var filter=(JTextField)component(testPanel.get(),"testExplorerFilter");
                filter.setText("passes");
            });
            waitEdt(()->caseRows(testsTree.get()).size()==1,5000);
            SwingUtilities.invokeAndWait(()->{
                var filter=(JTextField)component(testPanel.get(),"testExplorerFilter");filter.setText("");
            });
            waitEdt(()->caseRows(testsTree.get()).size()==2,5000);
            verifyDockThemes(editor, output.get());
            Path generated=project.resolve("target/generated-noise.java");
            Files.createDirectories(generated.getParent());Files.writeString(generated,"// build artifact");
            Thread.sleep(400);
            SwingUtilities.invokeAndWait(()->assertTrue(failedButton.get().isEnabled(),"Build output must not invalidate results"));
            Files.writeString(file,Files.readString(file)+"\n// externally modified test source\n");
            waitEdt(()->status.get().getText().contains("Project changed; rerun tests"),10000);
            SwingUtilities.invokeAndWait(()->{
                assertFalse(failedButton.get().isEnabled());
                button(testPanel.get(),"testExplorerRerunLast").doClick();
            });
            waitEdt(()->!editor.tests.hasActiveRun()&&status.get().getText().contains("0 passed | 1 failed"),120_000);
            SwingUtilities.invokeAndWait(()->{
                editor.open(file);
                editor.current().area.append("\n// edit after test run\n");
                assertEquals("Project changed; rerun tests to refresh results.",status.get().getText());
                assertFalse(failedButton.get().isEnabled());
            });
            SwingUtilities.invokeAndWait(()->button(testPanel.get(),"Refresh").doClick());
            waitEdt(()->status.get().getText().equals("2 tests discovered"),15000);
            SwingUtilities.invokeAndWait(()->{
                for(int row:caseRows(testsTree.get())){
                    Object node=testsTree.get().getPathForRow(row).getLastPathComponent();
                    var rendered=(DockStyle.Row)testsTree.get().getCellRenderer().getTreeCellRendererComponent(testsTree.get(),node,false,false,true,row,false);
                    assertEquals("Stale",rendered.detail.getText(),"Refresh must not present old successful results as current");
                }
                assertFalse(failedButton.get().isEnabled());
            });
            System.out.println("TEST EXPLORER REAL JUNIT PASS/FAIL AND DARK/LIGHT DOCKS VERIFIED");
        } finally {
            if (ref.get() != null) SwingUtilities.invokeAndWait(() -> ref.get().dispose());
        }
    }

    @Test void cancellingRealJUnitRunNeverShowsPass() throws Exception {
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());
        Files.writeString(project.resolve("pom.xml"),"""
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                  <modelVersion>4.0.0</modelVersion>
                  <groupId>frame.test</groupId><artifactId>explorer-cancel</artifactId><version>1</version>
                  <properties><maven.compiler.release>17</maven.compiler.release></properties>
                  <dependencies><dependency><groupId>org.junit.jupiter</groupId><artifactId>junit-jupiter</artifactId>
                  <version>5.11.4</version><scope>test</scope></dependency></dependencies>
                  <build><plugins>
                    <plugin><groupId>org.apache.maven.plugins</groupId><artifactId>maven-compiler-plugin</artifactId><version>3.16.0</version></plugin>
                    <plugin><groupId>org.apache.maven.plugins</groupId><artifactId>maven-surefire-plugin</artifactId><version>3.5.2</version></plugin>
                  </plugins></build>
                </project>
                """);
        Path file=project.resolve("src/test/java/example/SlowTest.java");
        Files.createDirectories(file.getParent());
        Files.writeString(file,"""
                package example;
                import org.junit.jupiter.api.Test;
                class SlowTest {
                    @Test void slow() throws Exception {
                        java.nio.file.Files.writeString(java.nio.file.Path.of("test-started"),"fixture");
                        Thread.sleep(30000);
                    }
                }
                """);
        var ref=new AtomicReference<Editor>();
        try{
            SwingUtilities.invokeAndWait(()->{
                try{var editor=new Editor(new String[0]);ref.set(editor);editor.folder(project);editor.actions.get("testExplorer").actionPerformed(null);}
                catch(Exception ex){throw new AssertionError(ex);}
            });
            var editor=ref.get();
            var panel=new AtomicReference<JPanel>();
            var status=new AtomicReference<JLabel>();
            var run=new AtomicReference<JButton>();
            SwingUtilities.invokeAndWait(()->{
                panel.set((JPanel)component(editor.terminals,"testExplorer"));
                status.set((JLabel)component(panel.get(),"testExplorerStatus"));
                run.set(button(panel.get(),"Run all"));
            });
            waitEdt(()->run.get().isEnabled(),15000);
            SwingUtilities.invokeAndWait(()->run.get().doClick());
            waitEdt(()->Files.isRegularFile(project.resolve("test-started")),60000);
            SwingUtilities.invokeAndWait(()->{
                assertTrue(editor.tests.hasActiveRun());
                button(panel.get(),"Stop").doClick();
                assertFalse(button(panel.get(),"Stop").isEnabled());
            });
            waitEdt(()->!editor.tests.hasActiveRun()&&status.get().getText().contains("1 cancelled"),20000);
            SwingUtilities.invokeAndWait(()->{
                assertTrue(status.get().getText().contains("0 passed"),status.get().getText());
                JTree tree=(JTree)component(panel.get(),"testExplorerTree");
                int row=caseRows(tree).getFirst();
                Object node=tree.getPathForRow(row).getLastPathComponent();
                var rendered=(DockStyle.Row)tree.getCellRenderer().getTreeCellRendererComponent(tree,node,false,false,true,row,false);
                assertEquals("Cancelled",rendered.detail.getText());
            });
            System.out.println("REAL JUNIT CANCELLATION VERIFIED; NO PASS REPORTED");
        }finally{if(ref.get()!=null)SwingUtilities.invokeAndWait(()->ref.get().dispose());}
    }

    private static java.util.List<Integer> caseRows(JTree tree){
        var rows=new java.util.ArrayList<Integer>();
        for(int row=0;row<tree.getRowCount();row++)if(((DefaultMutableTreeNode)tree.getPathForRow(row).getLastPathComponent()).getUserObject() instanceof TestDiscovery.Case)rows.add(row);
        return rows;
    }

    private void verifyDockThemes(Editor editor, JTextArea output) throws Exception {
        Path sample = Files.writeString(project.resolve("StructureFixture.txt"), """
                class Calculator:
                    def calculate(self):
                        return 1
                    def reset(self):
                        pass
                """);
        SwingUtilities.invokeAndWait(() -> {
            editor.open(sample);
            editor.current().language = "Python";
            editor.actions.get("structure").actionPerformed(null);
            assertTrue(editor.navigation.structureVisible());
            JPanel structure = editor.navigation.structurePanel();
            JPanel tests = (JPanel) component(editor.terminals, "testExplorer");
            JTree structureTree = (JTree) component(structure, "structureTree");
            JTree testsTree = (JTree) component(tests, "testExplorerTree");
            JTextField filter = (JTextField) component(structure, "structureFilter");
            assertNotNull(tests);
            assertNotNull(structureTree);
            assertNotNull(testsTree);
            assertNotNull(filter);
            filter.setText("calculate");
            int methodRow = -1;
            for (int row = 0; row < structureTree.getRowCount(); row++) {
                var node = (DefaultMutableTreeNode) structureTree.getPathForRow(row).getLastPathComponent();
                if (node.getUserObject() instanceof OutlineView.Symbol symbol) {
                    assertNotEquals("reset", symbol.name(), "filter must hide unrelated symbols");
                    if (symbol.name().equals("calculate")) methodRow = row;
                }
            }
            assertTrue(methodRow >= 0, "Structure shows the matching method");
            structureTree.setSelectionRow(methodRow);
            assertEquals(1, editor.current().area.getCaretLineNumber(), "Structure navigation must still jump to source");
            filter.setText("");
            for (String themeName : java.util.List.of("Shades of Purple", "Light")) {
                Theme theme = editor.config.themes.get(themeName);
                assertNotNull(theme);
                editor.apply(theme);
                assertEquals(theme.color("sidebar"), structure.getBackground());
                assertEquals(theme.color("sidebar"), testsTree.getBackground());
                assertEquals(theme.color("background"), output.getBackground());
                assertEquals(theme.color("background"), filter.getBackground());
                assertEquals(27, testsTree.getRowHeight());
                assertEquals(27, structureTree.getRowHeight());
                java.util.Set<String> states = new java.util.HashSet<>();
                for (int row = 0; row < testsTree.getRowCount(); row++) {
                    Object node = testsTree.getPathForRow(row).getLastPathComponent();
                    if (!(((DefaultMutableTreeNode) node).getUserObject() instanceof TestDiscovery.Case)) continue;
                    for (boolean selected : new boolean[] {false, true}) {
                        var rendered = (DockStyle.Row) testsTree.getCellRenderer().getTreeCellRendererComponent(
                                testsTree, node, selected, false, true, row, false);
                        String label=rendered.detail.getText();
                        assertTrue(label.matches("(Passed|Failed) \\| [0-9.]+ (ms|s)"),label);
                        states.add(label.substring(0,label.indexOf(" | ")));
                        assertNotNull(rendered.name.getIcon());
                        assertPaintedRow(rendered);
                        assertTrue(DockStyle.contrast(rendered.detail.getForeground(), rendered.getBackground()) >= 4.5);
                        assertTrue(DockStyle.contrast(rendered.name.getForeground(), rendered.getBackground()) >= 4.5);
                        if (selected) assertEquals(theme.color("selection"), rendered.getBackground());
                    }
                }
                assertEquals(java.util.Set.of("Passed", "Failed"), states);
                for (int row = 0; row < structureTree.getRowCount(); row++) {
                    Object node = structureTree.getPathForRow(row).getLastPathComponent();
                    var rendered = (DockStyle.Row) structureTree.getCellRenderer().getTreeCellRendererComponent(
                            structureTree, node, true, false, false, row, false);
                    assertEquals(theme.color("selection"), rendered.getBackground());
                    assertPaintedRow(rendered);
                    assertTrue(DockStyle.contrast(rendered.name.getForeground(), rendered.getBackground()) >= 4.5);
                }
                layout(tests, 900, 290);
                var outputPane = (JScrollPane) SwingUtilities.getAncestorOfClass(JScrollPane.class, output);
                outputPane.getVerticalScrollBar().setValue(outputPane.getVerticalScrollBar().getMaximum());
                screenshot(tests, "tests-" + themeName.replace(' ', '-'));
                layout(structure, 280, 290);
                screenshot(structure, "structure-" + themeName.replace(' ', '-'));

                // At narrow widths tools switch to icons, retaining accessible names.
                layout(tests, 245, 440);
                var split = (JSplitPane) component(tests, "testExplorerSplit");
                assertEquals(JSplitPane.VERTICAL_SPLIT, split.getOrientation(), "sidebar must stack test list and output");
                var treeViewport = (JViewport) SwingUtilities.getAncestorOfClass(JViewport.class, testsTree);
                assertTrue(treeViewport.getExtentSize().width >= 190, "test names need nearly the entire sidebar: " + treeViewport.getExtentSize());
                assertTrue(treeViewport.getExtentSize().height >= 80, "test list must remain visible: " + treeViewport.getExtentSize());
                assertTrue(outputPane.getWidth() >= 190, "output must not squeeze test names");
                screenshot(tests, "tests-sidebar-" + themeName.replace(' ', '-'));
                for (String name : java.util.List.of("Run all", "Run selected", "Refresh", "Stop", "Open source")) {
                    JButton b = button(tests, name);
                    assertNotNull(b);
                    assertEquals(name, b.getAccessibleContext().getAccessibleName());
                    assertNotNull(b.getIcon());
                    Rectangle bounds = SwingUtilities.convertRectangle(b.getParent(), b.getBounds(), tests);
                    assertTrue(bounds.x >= 0 && bounds.x + bounds.width <= tests.getWidth(), name + " clipped: " + bounds);
                }
                layout(tests, 900, 290);
            }
            editor.apply(editor.config.theme);
        });
    }

    private static void assertPaintedRow(DockStyle.Row row) {
        // CellRendererPane does not validate child containers. Prove the actual paint
        // pass lays out both labels instead of leaving visually blank tree rows.
        Dimension size = row.getPreferredSize();
        row.setSize(Math.max(1, size.width), Math.max(27, size.height));
        row.name.setBounds(0, 0, 0, 0);
        row.detail.setBounds(0, 0, 0, 0);
        var image = new BufferedImage(row.getWidth(), row.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        try { row.printAll(g); } finally { g.dispose(); }
        assertTrue(row.name.getWidth() > 0 && row.name.getHeight() > 0, "tree row name wasn't painted");
        if (row.detail.isVisible()) assertTrue(row.detail.getWidth() > 0 && row.detail.getHeight() > 0,
                "tree row status/line wasn't painted");
    }
    private static void layout(JComponent component, int width, int height) {
        component.setSize(width, height);
        component.dispatchEvent(new ComponentEvent(component, ComponentEvent.COMPONENT_RESIZED));
        layoutDeep(component);
    }

    private static void layoutDeep(Container container) {
        container.doLayout();
        for (Component child : container.getComponents()) if (child instanceof Container next) layoutDeep(next);
    }

    private static void screenshot(JComponent component, String name) {
        String path = System.getProperty("frame.dock.screenshotDirectory");
        if (path == null || path.isBlank()) return;
        try {
            Path dir = Path.of(path);
            Files.createDirectories(dir);
            var image = new BufferedImage(component.getWidth(), component.getHeight(), BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = image.createGraphics();
            component.printAll(g);
            g.dispose();
            javax.imageio.ImageIO.write(image, "png", dir.resolve(name + ".png").toFile());
        } catch (Exception e) { throw new AssertionError("Cannot save dock review screenshot", e); }
    }
    static void waitEdt(BooleanSupplier check, long timeout) throws Exception {
        long end = System.nanoTime() + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(timeout);
        while (System.nanoTime() < end) {
            var result = new AtomicReference<>(false);
            SwingUtilities.invokeAndWait(() -> result.set(check.getAsBoolean()));
            if (result.get()) return;
            Thread.sleep(60);
        }
        fail("Timed out waiting for Test Explorer");
    }

    static Component component(Container container, String name) {
        for (Component c : container.getComponents()) {
            if (name.equals(c.getName())) return c;
            if (c instanceof Container nested) {
                Component found = component(nested, name);
                if (found != null) return found;
            }
        }
        return null;
    }

    static JButton button(Container container, String label) {
        for (Component c : container.getComponents()) {
            if (c instanceof JButton b && (label.equals(b.getText()) || label.equals(b.getName()))) return b;
            if (c instanceof Container nested) {
                JButton found = button(nested, label);
                if (found != null) return found;
            }
        }
        return null;
    }
}
