package ch.framedev.ui;

import ch.framedev.config.Yaml;
import com.google.gson.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.*;
import java.io.IOException;
import java.net.URI;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.concurrent.*;
import static org.junit.jupiter.api.Assertions.*;

class ExtensionVersionReviewTest {
    @TempDir static Path home;
    @BeforeAll static void setup()throws Exception{
        System.setProperty("user.home",home.toString());assertTrue(Yaml.HOME.startsWith(home));Yaml.install();
        Path settings=Yaml.HOME.resolve("settings.yml");var cfg=Yaml.read(settings);cfg.data().put("autoUpdateExtensions",false);cfg.data().put("autoUpdateLanguageServers",false);Files.writeString(settings,cfg.dump());
    }
    static OfficialExtensionHistory.Version version(OfficialExtensionUpdates.Indexed entry,String tag){
        var a=entry.asset();return new OfficialExtensionHistory.Version(new OfficialExtensionUpdates.Indexed(entry.metadata(),new OfficialExtensionUpdates.Asset(a.name(),a.hash(),URI.create(OfficialExtensionUpdates.REPO+tag+"/"+a.name()))),tag,"2026-01-01T00:00:00Z","Release-wide changelog for "+tag);
    }
    static void release(JsonArray raw,OfficialExtensionHistory.Version v,boolean prerelease){
        var obj=new JsonObject();obj.addProperty("tag_name",v.tag());obj.addProperty("published_at",v.published());obj.addProperty("body",v.notes());obj.addProperty("draft",false);obj.addProperty("prerelease",prerelease);
        var assets=new JsonArray();for(var a:List.of(v.indexed().asset(),new OfficialExtensionUpdates.Asset(OfficialExtensionUpdates.INDEX,"a".repeat(64),URI.create(OfficialExtensionUpdates.REPO+v.tag()+"/"+OfficialExtensionUpdates.INDEX)))){
            var value=new JsonObject();value.addProperty("name",a.name());value.addProperty("digest","sha256:"+a.hash());value.addProperty("browser_download_url",a.url().toString());assets.add(value);
        }obj.add("assets",assets);raw.add(obj);
    }
    @Test void verifiedHistorySortsDeduplicatesAndCachesAcrossReopen(@TempDir Path root)throws Exception{
        var old=version(ExtensionDependencyPlanTest.fixture(root,"frame-python-lsp","1.0.0","",""),"build-1");
        var next=version(ExtensionDependencyPlanTest.fixture(root,"frame-python-lsp","2.0.0","",""),"build-2");
        var pre=version(ExtensionDependencyPlanTest.fixture(root,"frame-python-lsp","3.0.0","",""),"preview");
        var repeat=version(old.indexed(),"build-repeat");
        var raw=new JsonArray();release(raw,old,false);release(raw,pre,true);release(raw,next,false);release(raw,repeat,false);
        var online=OfficialExtensionHistory.fetchFromReleases(root,"frame-python-lsp",raw,(release,dir)->{
            var a=release.assets().get("frame-python-lsp.jar");var entry=a.hash().equals(old.indexed().asset().hash())?old.indexed():next.indexed();
            return Map.of(entry.metadata().id(),new OfficialExtensionUpdates.Indexed(entry.metadata(),a));
        });
        assertTrue(online.fresh());assertEquals(List.of("2.0.0","1.0.0"),online.versions().stream().map(v->v.indexed().metadata().version()).toList());
        assertEquals(next.notes(),online.versions().getFirst().notes());
        var offline=OfficialExtensionHistory.cachedHistory(root,"frame-python-lsp");assertFalse(offline.fresh());assertEquals(online.versions(),offline.versions());
        assertThrows(IOException.class,()->ExtensionVersionReview.prepare(root,offline,offline.versions().getFirst(),"Default"));
        OfficialExtensionHistory.saveCatalog(root,List.of(next.indexed()));assertEquals(List.of(next.indexed()),OfficialExtensionHistory.cachedCatalog(root));
        var cache=root.resolve(".official-catalog.json");Files.writeString(cache,Files.readString(cache).replace("https://github.com/","https://example.invalid/"));assertTrue(OfficialExtensionHistory.cachedCatalog(root).isEmpty());
        Files.writeString(root.resolve(".official-history-frame-python-lsp.json"),"invalid");assertTrue(OfficialExtensionHistory.cachedHistory(root,"frame-python-lsp").versions().isEmpty());
    }
    @Test void reviewedRealUpdateRollbackAndStaleProfileProtection(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());Path directory=Files.createDirectory(root.resolve("extensions"));
        var old=ExtensionDependencyPlanTest.fixture(root,"frame-python-lsp","1.0.0","","");var next=ExtensionDependencyPlanTest.fixture(root,"frame-python-lsp","2.0.0","","");
        var first=version(old,"build-1");var second=version(next,"build-2");var history=new OfficialExtensionHistory.Snapshot(List.of(second,first),true);
        Path installed=Files.copy(Path.of(old.asset().url()),directory.resolve(old.asset().name()));
        var profiles=ExtensionProfiles.open(directory);profiles.enable(old.asset().name(),old.asset().hash());profiles.create("Second enabled",true);profiles.create("Disabled",false);profiles.select("Default");
        var editor=ExtensionDependencyPlanTest.edt(()->new Editor(new String[0]));var host=ExtensionDependencyPlanTest.edt(()->{var h=new ExtensionHost(editor,directory);h.start();return h;});
        try{
            var review=ExtensionVersionReview.prepare(directory,history,second,host.activeProfile());assertEquals("Update",review.action());assertTrue(ExtensionVersionReview.report(review).contains(old.asset().hash()));assertTrue(ExtensionVersionReview.report(review).contains(second.notes()));
            Path stage=Files.createTempFile(directory,".official-install-",".tmp");Files.copy(Path.of(next.asset().url()),stage,StandardCopyOption.REPLACE_EXISTING);
            ExtensionDependencyPlanTest.edt(()->{ExtensionVersionReview.apply(host,directory,history,review,stage);return null;});
            assertEquals(next.asset().hash(),ExtensionHost.digest(installed));assertEquals("Enabled",ExtensionDependencyPlanTest.edt(()->host.extensionStatus(old.asset().name())));
            var rollback=ExtensionVersionReview.prepare(directory,history,first,host.activeProfile());assertEquals("Rollback",rollback.action());
            Path prior=Files.createTempFile(directory,".official-install-",".tmp");Files.copy(Path.of(old.asset().url()),prior,StandardCopyOption.REPLACE_EXISTING);
            ExtensionDependencyPlanTest.edt(()->{host.selectProfile("Second enabled");return null;});
            assertThrows(ExecutionException.class,()->ExtensionDependencyPlanTest.edt(()->{ExtensionVersionReview.apply(host,directory,history,rollback,prior);return null;}));assertEquals(next.asset().hash(),ExtensionHost.digest(installed));
            var reviewedAgain=ExtensionVersionReview.prepare(directory,history,first,host.activeProfile());
            ExtensionDependencyPlanTest.edt(()->{ExtensionVersionReview.apply(host,directory,history,reviewedAgain,prior);return null;});
            assertEquals(old.asset().hash(),ExtensionHost.digest(installed));var after=ExtensionProfiles.open(directory);assertEquals(old.asset().hash(),after.enabled("Default").get(old.asset().name()));assertEquals(old.asset().hash(),after.enabled("Second enabled").get(old.asset().name()));assertTrue(after.enabled("Disabled").isEmpty());
            assertEquals("Enabled",ExtensionDependencyPlanTest.edt(()->host.extensionStatus(old.asset().name())));
            assertThrows(IOException.class,()->ExtensionVersionReview.prepare(directory,history,first,host.activeProfile()));
        }finally{ExtensionDependencyPlanTest.edt(()->{host.close();editor.dispose();return null;});}
    }
    @Test void customAndConflictingRequiredDependencyNeverReplaced(@TempDir Path root)throws Exception{
        var directory=Files.createDirectory(root.resolve("extensions"));ExtensionProfiles.open(directory);
        var old=ExtensionDependencyPlanTest.fixture(root,"frame-python-lsp","2.0.0","","");var next=ExtensionDependencyPlanTest.fixture(root,"frame-python-lsp","1.0.0","","");
        var first=version(old,"build-2");var second=version(next,"build-1");var history=new OfficialExtensionHistory.Snapshot(List.of(first,second),true);
        var custom=Files.copy(Path.of(old.asset().url()),directory.resolve("custom.jar"));
        assertThrows(IOException.class,()->ExtensionVersionReview.prepare(directory,history,second,"Default"));assertEquals(old.asset().hash(),ExtensionHost.digest(custom));Files.delete(custom);
        var installed=Files.copy(Path.of(old.asset().url()),directory.resolve(old.asset().name()));
        var dependent=ExtensionDependencyPlanTest.fixture(root,"frame-csharp-lsp","1.0.0","frame-python-lsp:2.0.0:3.0.0","");
        Files.copy(Path.of(dependent.asset().url()),directory.resolve(dependent.asset().name()));
        assertTrue(assertThrows(IOException.class,()->ExtensionVersionReview.prepare(directory,history,second,"Default")).getMessage().contains("Would break installed"));
        assertEquals(old.asset().hash(),ExtensionHost.digest(installed));
    }
    @Test void nativeHistoryShowsChangelogAndRequiresReviewCancel(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());var directory=Files.createDirectory(root.resolve("extensions"));ExtensionProfiles.open(directory);
        var old=ExtensionDependencyPlanTest.fixture(root,"frame-python-lsp","1.0.0","","");var next=ExtensionDependencyPlanTest.fixture(root,"frame-python-lsp","2.0.0","","");
        Files.copy(Path.of(old.asset().url()),directory.resolve(old.asset().name()));var first=version(old,"build-1");var second=version(next,"build-2");
        var online=new OfficialExtensionHistory.Snapshot(List.of(second,first),true);
        var result=new CompletableFuture<Void>();var work=new FutureTask<Void>(()->{
            int[] step={0};var timer=new javax.swing.Timer(40,null);timer.addActionListener(e->{
                var dialog=ExtensionSettingsTest.dialog("Extension version history");if(dialog==null)return;
                try{
                    var button=OfficialExtensionBrowserTest.find(dialog,JButton.class,"extensionVersionReview");
                    var detail=OfficialExtensionBrowserTest.find(dialog,JTextArea.class,"extensionVersionDetail");
                    if(step[0]==0&&button.isEnabled()){assertTrue(detail.getText().contains(second.notes()));assertEquals("Review update",button.getText());step[0]=1;SwingUtilities.invokeLater(()->button.doClick(0));}
                    else if(step[0]==1){var approval=ExtensionSettingsTest.dialog("Approve update");if(approval==null)return;var text=OfficialExtensionBrowserTest.find(approval,JTextArea.class,"extensionVersionApproval");assertTrue(text.getText().contains(old.asset().hash()));assertTrue(text.getText().contains(next.asset().hash()));step[0]=2;approval.dispose();}
                    else if(step[0]==2){result.complete(null);OfficialExtensionBrowserTest.find(dialog,JButton.class,"extensionVersionClose").doClick(0);}
                }catch(Throwable failure){result.completeExceptionally(failure);dialog.dispose();}
            });timer.start();var timeout=new javax.swing.Timer(10000,e->{if(!result.isDone()){result.completeExceptionally(new AssertionError("Version dialog did not finish at "+step[0]));for(Window w:Window.getWindows())if(w instanceof JDialog d&&(d.getTitle().equals("Extension version history")||d.getTitle().equals("Approve update")))d.dispose();}});timeout.setRepeats(false);timeout.start();
            assertNull(ExtensionVersionReview.show(null,directory,online,"Default"));timer.stop();timeout.stop();result.get(1,TimeUnit.SECONDS);return null;
        });SwingUtilities.invokeAndWait(work);work.get();
        assertEquals(old.asset().hash(),ExtensionHost.digest(directory.resolve(old.asset().name())));
    }
    @Test void realBrowserUpdateApprovalThenOfflineReopen(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());var dir=Files.createDirectory(root.resolve("extensions"));
        var old=ExtensionDependencyPlanTest.fixture(root,"frame-python-lsp","1.0.0","","");var next=ExtensionDependencyPlanTest.fixture(root,"frame-python-lsp","2.0.0","","");
        Path installed=Files.copy(Path.of(old.asset().url()),dir.resolve(old.asset().name()));var first=version(old,"build-1");var second=version(next,"build-2");
        var history=new OfficialExtensionHistory.Snapshot(List.of(second,first),true);var stages=new java.util.concurrent.atomic.AtomicInteger();
        var work=new FutureTask<Void>(()->{
            var editor=new Editor(new String[0]);try(var host=new ExtensionHost(editor,dir)){
                host.start();host.enableReviewedExtension(old.asset().name(),old.asset().hash(),host.activeProfile());
                var result=new CompletableFuture<Void>();int[] step={0};var timer=new javax.swing.Timer(40,null);
                timer.addActionListener(e->{
                    var browser=ExtensionSettingsTest.dialog("Official Extension Browser");if(browser==null)return;
                    try{
                        var status=OfficialExtensionBrowserTest.find(browser,JLabel.class,"officialExtensionStatus");
                        if(step[0]==0&&status.getText().startsWith("1 official extensions")&&OfficialExtensionBrowserTest.find(browser,JButton.class,"officialRefresh").isEnabled()){
                            step[0]=1;SwingUtilities.invokeLater(()->OfficialExtensionBrowserTest.find(browser,JButton.class,"officialVersionHistory").doClick(0));
                        }else if(step[0]==1){
                            var d=ExtensionSettingsTest.dialog("Extension version history");if(d==null)return;var button=OfficialExtensionBrowserTest.find(d,JButton.class,"extensionVersionReview");if(!button.isEnabled())return;
                            step[0]=2;SwingUtilities.invokeLater(()->button.doClick(0));
                        }else if(step[0]==2){
                            var approval=ExtensionSettingsTest.dialog("Approve update");if(approval==null)return;
                            assertEquals(0,stages.get());assertEquals(old.asset().hash(),ExtensionHost.digest(installed));
                            var pane=searchPane(approval);assertNotNull(pane);step[0]=3;pane.setValue(JOptionPane.OK_OPTION);
                        }else if(step[0]==3&&status.getText().startsWith("Update completed:")&&OfficialExtensionBrowserTest.find(browser,JButton.class,"officialRefresh").isEnabled()){
                            assertEquals(1,stages.get());assertEquals(next.asset().hash(),ExtensionHost.digest(installed));assertEquals("Enabled",host.extensionStatus(old.asset().name()));result.complete(null);browser.dispose();
                        }
                    }catch(Throwable failure){result.completeExceptionally(failure);for(Window w:Window.getWindows())if(w instanceof JDialog d&&Set.of("Official Extension Browser","Extension version history","Approve update").contains(d.getTitle()))d.dispose();}
                });timer.start();var timeout=new javax.swing.Timer(15000,e->{if(!result.isDone()){result.completeExceptionally(new AssertionError("Browser version workflow stopped at "+step[0]));for(Window w:Window.getWindows())if(w instanceof JDialog d&&Set.of("Official Extension Browser","Extension version history","Approve update").contains(d.getTitle()))d.dispose();}});timeout.setRepeats(false);timeout.start();
                OfficialExtensionBrowser.show(editor,host,dir,()->{},()->List.of(second.indexed()),OfficialExtensionUpdates::stageReviewedDependency,(path,id)->{OfficialExtensionHistory.saveHistory(path,id,history.versions());return history;},(path,review)->{
                    stages.incrementAndGet();Path stage=Files.createTempFile(path,".official-install-",".tmp");Files.copy(Path.of(next.asset().url()),stage,StandardCopyOption.REPLACE_EXISTING);return stage;
                });timer.stop();timeout.stop();result.get(1,TimeUnit.SECONDS);
                var offline=new CompletableFuture<Void>();int[] phase={0};var retry=new javax.swing.Timer(40,null);
                retry.addActionListener(e->{var browser=ExtensionSettingsTest.dialog("Official Extension Browser");if(browser==null)return;
                    try{
                        if(phase[0]==0){var status=OfficialExtensionBrowserTest.find(browser,JLabel.class,"officialExtensionStatus");if(!status.getText().startsWith("Catalog unavailable")||!OfficialExtensionBrowserTest.find(browser,JButton.class,"officialRefresh").isEnabled())return;
                            assertEquals(1,OfficialExtensionBrowserTest.find(browser,JList.class,"officialExtensionList").getModel().getSize());assertFalse(OfficialExtensionBrowserTest.find(browser,JButton.class,"officialInstall").isEnabled());assertFalse(OfficialExtensionBrowserTest.find(browser,JButton.class,"officialUninstall").isEnabled());
                            phase[0]=1;SwingUtilities.invokeLater(()->OfficialExtensionBrowserTest.find(browser,JButton.class,"officialVersionHistory").doClick(0));
                        }else {var d=ExtensionSettingsTest.dialog("Extension version history");if(d==null)return;
                            assertTrue(OfficialExtensionBrowserTest.find(d,JLabel.class,"extensionVersionStatus").getText().contains("Offline cached"));
                            assertEquals(2,OfficialExtensionBrowserTest.find(d,JList.class,"extensionVersionList").getModel().getSize());
                            assertFalse(OfficialExtensionBrowserTest.find(d,JButton.class,"extensionVersionReview").isEnabled());assertEquals(1,stages.get());offline.complete(null);d.dispose();browser.dispose();}
                    }catch(Throwable failure){offline.completeExceptionally(failure);for(Window w:Window.getWindows())if(w instanceof JDialog d&&Set.of("Official Extension Browser","Extension version history").contains(d.getTitle()))d.dispose();}
                });retry.start();var deadline=new javax.swing.Timer(10000,e->{if(!offline.isDone()){offline.completeExceptionally(new AssertionError("Offline browser did not return"));for(Window w:Window.getWindows())if(w instanceof JDialog d&&Set.of("Official Extension Browser","Extension version history").contains(d.getTitle()))d.dispose();}});deadline.setRepeats(false);deadline.start();
                OfficialExtensionBrowser.show(editor,host,dir,()->{},()->{throw new IOException("offline fixture");},OfficialExtensionUpdates::stageReviewedDependency,(path,id)->{throw new IOException("offline fixture");},(path,r)->{throw new AssertionError("Offline stage must not execute");});retry.stop();deadline.stop();offline.get(1,TimeUnit.SECONDS);
            }finally{editor.dispose();}return null;
        });SwingUtilities.invokeAndWait(work);work.get();
    }
    private static JOptionPane searchPane(Container container){for(Component c:container.getComponents()){if(c instanceof JOptionPane p)return p;if(c instanceof Container nested){var found=searchPane(nested);if(found!=null)return found;}}return null;}
    @Test void backgroundAvailabilityCheckNeverOverwritesReviewedRollback(@TempDir Path root)throws Exception{
        Assumptions.assumeFalse(GraphicsEnvironment.isHeadless());var dir=Files.createDirectory(root.resolve("extensions"));
        var old=ExtensionDependencyPlanTest.fixture(root,"frame-python-lsp","1.0.0","","");var next=ExtensionDependencyPlanTest.fixture(root,"frame-python-lsp","2.0.0","","");
        Path installed=Files.copy(Path.of(old.asset().url()),dir.resolve(old.asset().name()));
        var editor=ExtensionDependencyPlanTest.edt(()->new Editor(new String[0]));var host=ExtensionDependencyPlanTest.edt(()->{var h=new ExtensionHost(editor,dir);h.start();h.enableReviewedExtension(old.asset().name(),old.asset().hash(),h.activeProfile());return h;});
        try{
            String profileHash=ExtensionDependencyExecutor.profileFingerprint(dir);var checked=new CountDownLatch(1);
            ExtensionDependencyPlanTest.edt(()->{editor.config.settings.data().put("autoUpdateExtensions",true);host.checkOfficialUpdates(false,()->{checked.countDown();return List.of(version(next,"build-2").indexed());});return null;});
            assertTrue(checked.await(5,TimeUnit.SECONDS));long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
            while(OfficialExtensionHistory.cachedCatalog(dir).isEmpty()&&System.nanoTime()<until)Thread.sleep(30);
            assertFalse(OfficialExtensionHistory.cachedCatalog(dir).isEmpty());
            var field=ExtensionHost.class.getDeclaredField("updateRunning");field.setAccessible(true);
            while(ExtensionDependencyPlanTest.edt(()->field.getBoolean(host))&&System.nanoTime()<until)Thread.sleep(30);
            assertFalse(ExtensionDependencyPlanTest.edt(()->field.getBoolean(host)));assertEquals(old.asset().hash(),ExtensionHost.digest(installed));assertEquals(profileHash,ExtensionDependencyExecutor.profileFingerprint(dir));
            assertEquals("Enabled",ExtensionDependencyPlanTest.edt(()->host.extensionStatus(old.asset().name())));
        }finally{ExtensionDependencyPlanTest.edt(()->{editor.config.settings.data().put("autoUpdateExtensions",false);host.close();editor.dispose();return null;});}
    }
    @Test @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named="frame.live.history",matches="true")
    void actualPublishedHistoryAndIndexedJarChecksum(@TempDir Path dir)throws Exception{
        String snapshot=System.getenv("FRAME_TEST_OFFICIAL_RELEASES_JSON");
        var history=snapshot==null||snapshot.isBlank()?OfficialExtensionHistory.fetch(dir,"frame-python-lsp"):
                OfficialExtensionHistory.fetchFromReleases(dir,"frame-python-lsp",JsonParser.parseString(Files.readString(Path.of(snapshot))).getAsJsonArray(),OfficialExtensionUpdates::fetchIndex);
        assertTrue(history.fresh());assertFalse(history.versions().isEmpty());
        var candidate=history.versions().stream().filter(v->v.indexed().metadata().compatible(ExtensionMetadata.frameVersion(),ExtensionMetadata.API)).findFirst().orElseThrow();
        Path staged=OfficialExtensionUpdates.stageInstall(dir,candidate.indexed());
        try{assertEquals(candidate.indexed().asset().hash(),ExtensionHost.digest(staged));assertEquals(candidate.indexed().metadata(),ExtensionJarValidator.inspect(staged).metadata());}
        finally{Files.deleteIfExists(staged);}
        assertEquals(history.versions(),OfficialExtensionHistory.cachedHistory(dir,"frame-python-lsp").versions());
        System.out.println("Verified published Python extension history: "+history.versions().size()+" unique indexed digests; selected "+candidate.indexed().metadata().version()+" "+candidate.tag());
    }
}
