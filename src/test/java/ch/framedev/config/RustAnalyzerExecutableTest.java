package ch.framedev.config;

import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.*;
import static org.junit.jupiter.api.Assertions.*;

class RustAnalyzerExecutableTest {
    @Test void confirmedRustupProxyRequiresSelectedInstalledComponent(@TempDir Path root)throws Exception{
        String suffix=java.io.File.separatorChar=='\\'?".exe":"";
        Path bin=Files.createDirectory(root.resolve("cargo-bin")),rustup=Files.writeString(bin.resolve("rustup"+suffix),"proxy"),analyzer=bin.resolve("rust-analyzer"+suffix);
        try{Files.createLink(analyzer,rustup);}catch(IOException|UnsupportedOperationException unavailable){Assumptions.assumeTrue(false,"Hardlinks unavailable");}
        Path home=Files.createDirectory(root.resolve("rustup")),toolchains=Files.createDirectory(home.resolve("toolchains"));
        String stable="stable-test-host",nightly="nightly-test-host";
        Files.writeString(home.resolve("settings.toml"),"default_toolchain = \""+stable+"\"\n");
        Path stableBin=Files.createDirectories(toolchains.resolve(stable).resolve("bin"));
        assertFalse(RustAnalyzerExecutable.usable(analyzer,home,null),"Rustup proxy alone must not suppress managed fallback");
        Path stableAnalyzer=Files.writeString(stableBin.resolve(analyzer.getFileName()),"component");stableAnalyzer.toFile().setExecutable(true);
        assertTrue(RustAnalyzerExecutable.usable(analyzer,home,null));assertTrue(RustAnalyzerExecutable.usable(analyzer,home,"stable"));
        Files.createDirectories(toolchains.resolve(nightly).resolve("bin"));
        assertFalse(RustAnalyzerExecutable.usable(analyzer,home,nightly));
        assertFalse(RustAnalyzerExecutable.usable(analyzer,home,"../escape"));
        Path standalone=Files.writeString(root.resolve("rust-analyzer"+suffix),"standalone");standalone.toFile().setExecutable(true);
        assertTrue(RustAnalyzerExecutable.usable(standalone,home,null));
    }
}
