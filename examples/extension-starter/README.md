# Copyable Frame extension starter

Requires JDK 25, Maven and the 1.0.7 public SDK built locally with `mvn -f sdk/pom.xml clean install` from the Frame repository root. Copy this directory **outside** the editor repository; it has no parent POM or relative dependency on Frame. From the copy:

```sh
mvn clean test package
```

Customize the Maven group/artifact/version, Java package and class, stable ID returned by `FrameExtension.id()`, manifest ID/version/author, and ServiceLoader file's fully qualified class name together. Keep SDK scope `provided`. The test checks command registration without executing the command on activation. The built `target/frame-extension-starter-1.0.0.jar` is a normal extension, not a runnable app.

Open **Extension developer mode** in the palette, opt in, choose the built JAR and explicitly review its SHA-256 before loading. Run **Starter: Say hello** in the palette; it updates the editor status without editing files or executing external programs. Unload or exit mode when finished. New builds require fresh review. API remains 1; the manifest requires `commands.metadata:1`, so unsupported older hosts reject it rather than executing unavailable APIs.

For richer contributions see [workbench example](../workbench-extension), [SDK](../../sdk/README.md), [capability contract](../../docs/EXTENSION-CAPABILITY-CONTRACT.md), and [developer mode](../../docs/EXTENSION-DEVELOPER-MODE-1.0.7.md).