package ch.framedev.update;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import static org.junit.jupiter.api.Assertions.*;

class AppUpdaterTest {
    @Test void versionsAndChecksums() throws Exception {
        assertTrue(AppUpdater.Version.parse("v1.0.2-build.19").compareTo(AppUpdater.Version.parse("v1.0.1-build.30"))>0);
        assertTrue(AppUpdater.Version.parse("v1.0.2-build.19").compareTo(AppUpdater.Version.parse("v1.0.2-build.18"))>0);
        assertEquals("FrameEditor-macOS-arm64.zip",AppUpdater.assetName("mac os x","aarch64"));
        String sha="a".repeat(64);
        assertEquals(sha,AppUpdater.checksum(sha+"  FrameEditor-Windows-x64.zip\n","FrameEditor-Windows-x64.zip"));
        assertThrows(java.io.IOException.class,()->AppUpdater.checksum(sha+"  different.zip","wanted.zip"));
    }
    @Test void rejectsTraversal(@TempDir Path root)throws Exception{
        Path archive=root.resolve("archive.zip");
        try(var out=new ZipOutputStream(Files.newOutputStream(archive))){out.putNextEntry(new ZipEntry("FrameEditor/../../escape"));out.write(1);out.closeEntry();}
        assertThrows(java.io.IOException.class,()->AppUpdater.unpack(archive,root,false));
        assertFalse(Files.exists(root.getParent().resolve("escape")));
    }
    @Test void swapsTwoVersionsAndRestoresWorkingVersionOnFailure(@TempDir Path root)throws Exception{
        root=root.toRealPath();
        boolean win=System.getProperty("os.name").startsWith("Windows");
        String launcher=win?"FrameEditor.exe":"bin/FrameEditor";
        Path original=root.resolve("FrameEditor"),one=root.resolve(".frame-update-one"),two=root.resolve(".frame-update-two"),bad=root.resolve(".frame-update-bad");
        fixture(original,launcher,"1",true);fixture(one.resolve("FrameEditor"),launcher,"2",true);
        assertTrue(UpdateInstaller.install(original,one,launcher,5));
        assertEquals("2",Files.readString(original.resolve("version")));
        assertEquals("1",Files.readString(root.resolve("FrameEditor.frame-backup/version")));
        fixture(two.resolve("FrameEditor"),launcher,"3",true);
        assertTrue(UpdateInstaller.install(original,two,launcher,5));
        assertEquals("3",Files.readString(original.resolve("version")));
        assertEquals("2",Files.readString(root.resolve("FrameEditor.frame-backup/version")));
        fixture(bad.resolve("FrameEditor"),launcher,"4",false);
        assertFalse(UpdateInstaller.install(original,bad,launcher,5));
        assertEquals("3",Files.readString(original.resolve("version")));
        assertEquals("2",Files.readString(root.resolve("FrameEditor.frame-backup/version")));
        awaitReleased(original.resolve(launcher));
    }
    @Test void embeddedVersionMustBeExact(@TempDir Path root)throws Exception{
        Path jar=root.resolve("app.jar");
        try(var out=new java.util.jar.JarOutputStream(Files.newOutputStream(jar))){
            out.putNextEntry(new java.util.jar.JarEntry("META-INF/frame-editor/version.properties"));
            out.write("frame.version=1.0.2\nframe.build=44\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));out.closeEntry();
        }
        assertEquals(AppUpdater.Version.parse("v1.0.2-build.44"),AppUpdater.embeddedVersion(jar));
        assertNotEquals(AppUpdater.Version.parse("v1.0.2-build.43"),AppUpdater.embeddedVersion(jar));
    }
    @Test void signedMacBundleRoundTrip(@TempDir Path scratch)throws Exception{
        Assumptions.assumeTrue(System.getProperty("os.name").startsWith("Mac"));
        Path input=Files.createDirectory(scratch.resolve("input"));
        Path app=input.resolve("Frame Editor.app");
        Path executable=app.resolve("Contents/MacOS/Frame Editor");
        Path resources=app.resolve("Contents/Resources");
        Files.createDirectories(executable.getParent());Files.createDirectories(resources);
        Files.copy(Path.of("/usr/bin/true"),executable,StandardCopyOption.COPY_ATTRIBUTES);
        Files.writeString(app.resolve("Contents/Info.plist"),"""
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
                <plist version="1.0"><dict>
                <key>CFBundleIdentifier</key><string>ch.framedev.updater.fixture</string>
                <key>CFBundleExecutable</key><string>Frame Editor</string>
                <key>CFBundleName</key><string>Frame Editor</string>
                <key>CFBundlePackageType</key><string>APPL</string>
                <key>CFBundleVersion</key><string>1</string>
                </dict></plist>
                """);
        Files.writeString(resources.resolve("data.txt"),"signed data");
        Files.createSymbolicLink(resources.resolve("link.txt"),Path.of("data.txt"));
        assertEquals(0,new ProcessBuilder("/usr/bin/codesign","--force","--sign","-",app.toString()).inheritIO().start().waitFor());
        Path archive=scratch.resolve("signed.zip");
        assertEquals(0,new ProcessBuilder("/usr/bin/ditto","-c","-k","--keepParent",app.toString(),archive.toString()).inheritIO().start().waitFor());
        Path output=Files.createDirectory(scratch.resolve("output"));
        AppUpdater.unpackMac(archive,output);
        Path restored=output.resolve("Frame Editor.app");
        assertTrue(Files.isExecutable(restored.resolve("Contents/MacOS/Frame Editor")));
        assertTrue(Files.isSymbolicLink(restored.resolve("Contents/Resources/link.txt")));
        assertEquals("signed data",Files.readString(restored.resolve("Contents/Resources/link.txt")));
        AppUpdater.verifyMac(restored);
        Files.writeString(restored.resolve("Contents/Resources/data.txt"),"tampered");
        assertThrows(java.io.IOException.class,()->AppUpdater.verifyMac(restored));
    }
    @Test void macArchiveTraversalRejectedBeforeNativeExtraction(@TempDir Path root)throws Exception{
        Path archive=root.resolve("bad.zip");
        try(var out=new ZipOutputStream(Files.newOutputStream(archive))){out.putNextEntry(new ZipEntry("Frame Editor.app/../../escape"));out.write(1);out.closeEntry();}
        assertThrows(java.io.IOException.class,()->AppUpdater.unpackMac(archive,root));
    }

    @Test void macArchiveEscapingLinkRejectedBeforeExtraction(@TempDir Path root)throws Exception{
        Path archive=root.resolve("link.zip");
        try(var out=new org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream(archive.toFile())){
            var link=new org.apache.commons.compress.archivers.zip.ZipArchiveEntry("Frame Editor.app/Contents/link");
            link.setUnixMode(0120777);out.putArchiveEntry(link);out.write("../../../outside".getBytes(java.nio.charset.StandardCharsets.UTF_8));out.closeArchiveEntry();
        }
        assertThrows(java.io.IOException.class,()->AppUpdater.unpackMac(archive,root));
    }
    @Test void canonicalizesAncestorAliasesButRejectsSymlinkedApp(@TempDir Path root)throws Exception{
        Path real=Files.createDirectory(root.resolve("real"));Path app=Files.createDirectory(real.resolve("FrameEditor"));
        Path alias=root.resolve("alias"),leaf=root.resolve("linked-app");
        try{Files.createSymbolicLink(alias,real);Files.createSymbolicLink(leaf,app);}
        catch(java.io.IOException|UnsupportedOperationException ex){Assumptions.assumeTrue(false,"Symbolic links unavailable");}
        assertEquals(app.toRealPath(),UpdateInstaller.canonicalLeaf(alias.resolve("FrameEditor")));
        assertThrows(java.io.IOException.class,()->UpdateInstaller.canonicalLeaf(leaf));
    }
    private static void awaitReleased(Path source)throws Exception{
        long end=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
        for(;;)try{Files.delete(source);return;}catch(java.nio.file.FileSystemException ex){if(System.nanoTime()>end)throw ex;Thread.sleep(100);}
    }
    private static void fixture(Path root,String launcher,String version,boolean ok)throws Exception{
        Path executable=root.resolve(launcher), jar=root.resolve(launcher.endsWith(".exe")?"app/FrameEditor.jar":"lib/app/FrameEditor.jar");
        Files.createDirectories(executable.getParent());Files.createDirectories(jar.getParent());Files.writeString(jar,"fixture");Files.writeString(root.resolve("version"),version);
        if(launcher.endsWith(".exe")){
            Path csc=Path.of(System.getenv("SystemRoot"),"Microsoft.NET/Framework64/v4.0.30319/csc.exe");
            Assumptions.assumeTrue(Files.isRegularFile(csc),"Windows fixture compiler unavailable");
            Path source=root.resolve("fixture.cs");
            Files.writeString(source,"class P { static int Main() { "+(ok?"var p=System.Environment.GetEnvironmentVariable(\"FRAME_UPDATE_HEALTH\"); if(p!=null) System.IO.File.WriteAllText(p,\"healthy\"); return 0;":"return 1;")+" } }");
            var p=new ProcessBuilder(csc.toString(),"/nologo","/out:"+executable,source.toString()).redirectErrorStream(true).start();
            assertEquals(0,p.waitFor(),new String(p.getInputStream().readAllBytes()));Files.delete(source);
        }else{Files.writeString(executable,"#!/bin/sh\n"+(ok?"if [ -n \"$FRAME_UPDATE_HEALTH\" ]; then printf healthy > \"$FRAME_UPDATE_HEALTH\"; fi\nexit 0\n":"exit 1\n"));executable.toFile().setExecutable(true);}
    }
}
