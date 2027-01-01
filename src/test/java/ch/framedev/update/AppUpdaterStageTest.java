package ch.framedev.update;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.*;
import org.apache.commons.compress.archivers.tar.*;
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream;
import static org.junit.jupiter.api.Assertions.*;

/** The real stage pipeline, with a byte-stream transport and disposable native-launcher fixtures. */
class AppUpdaterStageTest {
    private static final String REPO="https://github.com/frame-dev/Frame-Editor/releases/";
    private static AppUpdater.Version version(int build){return AppUpdater.Version.parse("v1.0.4-build."+build);}
    private static String filename(){return AppUpdater.assetName(System.getProperty("os.name").toLowerCase(Locale.ROOT),System.getProperty("os.arch").toLowerCase(Locale.ROOT));}
    private static AppUpdater.Release release(int build){return release(build,filename());}
    private static AppUpdater.Release release(int build,String filename){String tag="v"+version(build);return new AppUpdater.Release(version(build),tag,"## Fixture changes\n\n- Build "+build,URI.create(REPO+"tag/"+tag),URI.create(REPO+"download/"+tag+"/"+filename),URI.create(REPO+"download/"+tag+"/SHA256SUMS.txt"),filename);}
    private static String sha(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
    private static AppUpdater.Source source(AppUpdater.Release release,byte[] archive,String checksum){
        return uri->{if(uri.equals(release.sums()))return new ByteArrayInputStream((checksum+"  "+release.filename()+"\n").getBytes(StandardCharsets.UTF_8));
            if(uri.equals(release.asset()))return new ByteArrayInputStream(archive);throw new IOException("Unexpected URL in fixture");};
    }
    private static String metadata(AppUpdater.Release release,boolean draft,boolean pre,String assetUrl){return "{\"draft\":"+draft+",\"prerelease\":"+pre+",\"tag_name\":\""+release.tag()+"\",\"body\":\"Notes\",\"assets\":[{\"name\":\""+release.filename()+"\",\"browser_download_url\":\""+assetUrl+"\"},{\"name\":\"SHA256SUMS.txt\",\"browser_download_url\":\""+release.sums()+"\"}]}";}
    @Test void stableOnlyAndCompatibleChecksumManifestSelection()throws Exception{
        var value=release(27,"FrameEditor-Windows-x64.zip");String json=metadata(value,false,false,value.asset().toString());
        assertEquals(value.version(),AppUpdater.parseRelease(json,value.filename()).orElseThrow().version());
        assertTrue(AppUpdater.parseRelease(metadata(value,true,false,value.asset().toString()),value.filename()).isEmpty());
        assertTrue(AppUpdater.parseRelease(metadata(value,false,true,value.asset().toString()),value.filename()).isEmpty());
        assertTrue(AppUpdater.parseRelease(json,"FrameEditor-Windows-arm64.zip").isEmpty());
        assertTrue(AppUpdater.parseRelease(json,null).isEmpty());
        assertTrue(AppUpdater.parseRelease(metadata(value,false,false,"https://example.invalid/asset"),value.filename()).isEmpty());
        assertTrue(AppUpdater.parseRelease(json.replace("SHA256SUMS.txt","other.txt"),value.filename()).isEmpty());
        String sha="a".repeat(64);assertThrows(IOException.class,()->AppUpdater.checksum(sha+"  "+value.filename()+"\n"+sha+"  "+value.filename(),value.filename()));
        assertEquals("FrameEditor-Linux-aarch64.tar.gz",AppUpdater.assetName("linux","aarch64"));assertEquals("FrameEditor-macOS-x86_64.zip",AppUpdater.assetName("mac os x","x86_64"));assertNull(AppUpdater.assetName("linux","riscv64"));
    }
    @Test void checksumAndTransportFailureNeverChangeInstalledImage(@TempDir Path folder)throws Exception{
        Assumptions.assumeTrue(filename()!=null);Path root=folder.toRealPath();var installed=fixture(root.resolve("installed"),26,true,true);
        byte[] original=Files.readAllBytes(installed.jar());var update=release(27);byte[] archive="not an archive".getBytes(StandardCharsets.UTF_8);
        assertThrows(IOException.class,()->AppUpdater.stage(update,installed,version(26),source(update,archive,"0".repeat(64))));
        assertArrayEquals(original,Files.readAllBytes(installed.jar()));assertNoStage(root);
        var broken=(AppUpdater.Source)uri->{if(uri.equals(update.sums()))return source(update,archive,sha(archive)).open(uri);return new InputStream(){int count;public int read()throws IOException{if(count++<5)return 1;throw new IOException("Fixture transfer interrupted");}};};
        assertThrows(IOException.class,()->AppUpdater.stage(update,installed,version(26),broken));assertArrayEquals(original,Files.readAllBytes(installed.jar()));assertNoStage(root);
        assertThrows(IOException.class,()->AppUpdater.stage(release(26),installed,version(26),uri->{throw new AssertionError("Older release must not perform network IO");}));
        assertThrows(IOException.class,()->AppUpdater.stage(update,installed,version(25),uri->{throw new AssertionError("Wrong installed version must not perform network IO");}));
        var wrong=new AppUpdater.Release(update.version(),update.tag(),update.notes(),update.page(),URI.create("https://example.invalid/asset"),update.sums(),update.filename());
        assertThrows(IOException.class,()->AppUpdater.stage(wrong,installed,version(26),uri->{throw new AssertionError("Nonofficial URI must not be used");}));assertNoStage(root);
    }
    @Test void stagedPackageVersionSelfTestDiscardInstallAndRollback(@TempDir Path folder)throws Exception{
        Assumptions.assumeTrue(filename()!=null&&!System.getProperty("os.name").startsWith("Mac"),"Signed Mac app uses native roundtrip test");
        Path root=folder.toRealPath(),packages=Files.createDirectory(root.resolve("packages"));
        var installed=fixture(root.resolve("installed"),26,true,true);byte[] before=Files.readAllBytes(installed.jar());var update=release(27);
        byte[] wrongVersion=archive(packages,"wrong",28,true,true);
        assertThrows(IOException.class,()->AppUpdater.stage(update,installed,version(26),source(update,wrongVersion,sha(wrongVersion))));assertArrayEquals(before,Files.readAllBytes(installed.jar()));assertNoStage(root);
        byte[] failsSelfTest=archive(packages,"selftest",27,true,false);
        assertThrows(IOException.class,()->AppUpdater.stage(update,installed,version(26),source(update,failsSelfTest,sha(failsSelfTest))));assertArrayEquals(before,Files.readAllBytes(installed.jar()));assertNoStage(root);
        byte[] good=archive(packages,"good",27,true,true);
        var staged=AppUpdater.stage(update,installed,version(26),source(update,good,sha(good)));
        assertEquals(version(26),AppUpdater.embeddedVersion(installed.jar()));assertEquals(update.notes(),Files.readString(staged.directory().resolve("release-notes.txt")));
        assertTrue(AppUpdater.startupNotes(installed,version(27),staged.directory().resolve("healthy")).isEmpty());
        Files.writeString(staged.directory().resolve("healthy"),"healthy");
        assertEquals(update.notes(),AppUpdater.startupNotes(installed,version(27),staged.directory().resolve("healthy")).orElseThrow());
        assertTrue(AppUpdater.startupNotes(installed,version(26),staged.directory().resolve("healthy")).isEmpty());
        AppUpdater.discard(staged);assertFalse(Files.exists(staged.directory()));assertArrayEquals(before,Files.readAllBytes(installed.jar()));
        staged=AppUpdater.stage(update,installed,version(26),source(update,good,sha(good)));
        assertTrue(UpdateInstaller.install(installed.root(),staged.directory(),installed.launcher(),8));
        assertEquals(version(27),AppUpdater.embeddedVersion(installed.jar()));Path backup=installed.root().resolveSibling("installed.frame-backup");
        assertEquals(version(26),AppUpdater.embeddedVersion(backup.resolve(installed.root().relativize(installed.jar()))));
        byte[] bad=archive(packages,"bad-launch",28,false,true);var next=release(28);
        var failing=AppUpdater.stage(next,installed,version(27),source(next,bad,sha(bad)));
        assertFalse(UpdateInstaller.install(installed.root(),failing.directory(),installed.launcher(),8));
        assertEquals(version(27),AppUpdater.embeddedVersion(installed.jar()));assertEquals(version(26),AppUpdater.embeddedVersion(backup.resolve(installed.root().relativize(installed.jar()))));
        assertTrue(Files.readString(failing.directory().resolve("complete")).startsWith("rolled back"));
        // Wait for Windows to release the synthetic rollback launcher before JUnit cleans the fixture.
        long until=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
        while(ProcessHandle.allProcesses().anyMatch(p->p.info().command().map(c->c.startsWith(installed.root().toString())).orElse(false))&&System.nanoTime()<until)Thread.sleep(30);
    }
    @Test void helperCancellationWinsEvenWithProceedAndWrongOwnerNeverRuns(@TempDir Path folder)throws Exception{
        Assumptions.assumeTrue(filename()!=null);Path root=folder.toRealPath();
        var installed=fixture(root.resolve("installed"),26,true,true);var stage=Files.createDirectory(root.resolve(".frame-update-cancelled"));
        Files.writeString(stage.resolve("frame-update-owner"),installed.root().toString());Files.writeString(stage.resolve("cancel"),"cancelled");Files.writeString(stage.resolve("proceed"),"yes");
        byte[] before=Files.readAllBytes(installed.jar());
        String[] args={installed.root().toString(),stage.toString(),"0","0",installed.launcher()};
        UpdateInstaller.main(args);assertEquals("cancelled",Files.readString(stage.resolve("complete")));assertArrayEquals(before,Files.readAllBytes(installed.jar()));
        Files.writeString(stage.resolve("frame-update-owner"),root.resolve("different").toString());
        assertThrows(IOException.class,()->UpdateInstaller.main(args));assertArrayEquals(before,Files.readAllBytes(installed.jar()));
        AppUpdater.discard(new AppUpdater.Staged(installed,stage,release(27)));assertTrue(Files.isDirectory(stage),"Foreign-owned stages must not be removed");
    }
    @Test @org.junit.jupiter.api.condition.EnabledIfSystemProperty(named="frame.live.app.update.metadata",matches="true") void officialLatestMetadataWithoutDownloadingOrInstalling()throws Exception{
        var current=AppUpdater.latest().orElseThrow();assertEquals(filename(),current.filename());assertEquals(current.version(),AppUpdater.Version.parse(current.tag()));
        assertEquals(REPO+"download/"+current.tag()+"/"+filename(),current.asset().toString());System.out.println("Official latest stable metadata: "+current.tag()+" / "+current.filename());
    }
    private static void assertNoStage(Path root)throws IOException{try(var paths=Files.list(root)){assertTrue(paths.noneMatch(p->p.getFileName().toString().startsWith(".frame-update-")));}}
    private static AppUpdater.Image fixture(Path root,int build,boolean launch,boolean selftest)throws Exception{
        boolean windows=System.getProperty("os.name").startsWith("Windows"),mac=System.getProperty("os.name").startsWith("Mac");
        String launcher=windows?"FrameEditor.exe":mac?"Contents/MacOS/Frame Editor":"bin/FrameEditor";
        Path jar=root.resolve(windows?"app/FrameEditor.jar":mac?"Contents/app/FrameEditor.jar":"lib/app/FrameEditor.jar"),runtime=root.resolve(windows?"runtime":mac?"Contents/runtime/Contents/Home":"lib/runtime");
        Path exe=root.resolve(launcher),java=runtime.resolve("bin/"+(windows?"java.exe":"java"));Files.createDirectories(jar.getParent());Files.createDirectories(exe.getParent());Files.createDirectories(java.getParent());
        try(var out=new java.util.jar.JarOutputStream(Files.newOutputStream(jar))){out.putNextEntry(new java.util.jar.JarEntry("META-INF/frame-editor/version.properties"));out.write(("frame.version=1.0.4\nframe.build="+build+"\n").getBytes(StandardCharsets.UTF_8));out.closeEntry();}
        if(windows){compile(exe,launch?"var p=System.Environment.GetEnvironmentVariable(\"FRAME_UPDATE_HEALTH\"); if(p!=null) System.IO.File.WriteAllText(p,\"healthy\"); return 0;":"return 1;");compile(java,selftest?"return args.Length>0 && args[args.Length-1]==\"--self-test\" ? 0 : 1;":"return 1;");}
        else{Files.writeString(exe,"#!/bin/sh\n"+(launch?"if [ -n \"$FRAME_UPDATE_HEALTH\" ]; then printf healthy > \"$FRAME_UPDATE_HEALTH\"; fi\nexit 0\n":"exit 1\n"));exe.toFile().setExecutable(true);Files.writeString(java,"#!/bin/sh\n"+(selftest?"for last; do :; done\n[ \"$last\" = --self-test ]\n":"exit 1\n"));java.toFile().setExecutable(true);}
        return new AppUpdater.Image(root,launcher,runtime,jar);
    }
    private static void compile(Path executable,String body)throws Exception{
        Path csc=Path.of(System.getenv("SystemRoot"),"Microsoft.NET/Framework64/v4.0.30319/csc.exe");Assumptions.assumeTrue(Files.isRegularFile(csc),"Windows fixture compiler unavailable");
        Path source=Files.createTempFile(executable.getParent(),"fixture-",".cs");
        try{Files.writeString(source,"class P { static int Main(string[] args) { "+body+" } }");var p=new ProcessBuilder(csc.toString(),"/nologo","/out:"+executable,source.toString()).redirectErrorStream(true).start();assertEquals(0,p.waitFor(),new String(p.getInputStream().readAllBytes()));}finally{Files.delete(source);}
    }
    private static byte[] archive(Path packages,String name,int build,boolean launch,boolean selftest)throws Exception{
        Path base=Files.createDirectory(packages.resolve(name));var image=fixture(base.resolve("FrameEditor"),build,launch,selftest);var bytes=new ByteArrayOutputStream();
        try(var stream=Files.walk(image.root())){
            var paths=stream.filter(Files::isRegularFile).toList();
            if(filename().endsWith(".zip")){try(var out=new ZipOutputStream(bytes)){for(Path file:paths){out.putNextEntry(new ZipEntry("FrameEditor/"+image.root().relativize(file).toString().replace('\\','/')));Files.copy(file,out);out.closeEntry();}}}
            else{try(var out=new TarArchiveOutputStream(new GzipCompressorOutputStream(bytes))){for(Path file:paths){var entry=new TarArchiveEntry("FrameEditor/"+image.root().relativize(file).toString().replace('\\','/'));entry.setSize(Files.size(file));entry.setMode(Files.isExecutable(file)?0755:0644);out.putArchiveEntry(entry);Files.copy(file,out);out.closeArchiveEntry();}}}
        }
        return bytes.toByteArray();
    }
}
