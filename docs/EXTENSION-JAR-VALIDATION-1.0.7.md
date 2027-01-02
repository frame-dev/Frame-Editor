# Local extension JAR validation (1.0.7)

Open Extensions > Validate local JAR to inspect a candidate without installing, enabling, loading classes, running static initializers or granting trust. Install JAR performs the same inspection on a bounded private staging copy before moving it into the extension directory. Existing JARs are never overwritten. Developer mode uses the same checks before its independently reviewed artifact snapshot. A successful inspection is not a security guarantee; Java extensions run with the account's privileges only after explicit trust.

The validator checks identity, numeric semantic version and exclusive API/Frame compatibility ranges, required platform, architecture, Java and capabilities, declared capability syntax, the service descriptor and actual public concrete class/constructor metadata using the JDK class-file parser. It rejects missing or malformed class files, unsafe entry paths, duplicate entries, excessive package sizes, and bundled host API classes (declare the SDK dependency `provided`). A legacy API-1 JAR without metadata can still be inspected and installed with an explicit informational warning. The validator does not load classes, execute arbitrary code, verify every method or resolve transitive Java dependencies; runtime activation remains separate.

Optional properties in `META-INF/frame-editor/extension.properties` use semicolon-separated dependency ranges with an inclusive numeric lower bound and exclusive upper bound:

```properties
dependencies=example.core:1.0.0:2.0.0;example.tools:2.1.0:3.0.0
optionalDependencies=example.theme:1.0.0:2.0.0
```

Invalid, self-referencing, duplicate and reversed ranges are rejected. Static validation reports declarations, not availability; installation does not silently install or update dependencies. For catalog resolution, cycles, explicit installation/update planning and optional dependency handling, use the [reviewed dependency planner](EXTENSION-DEPENDENCIES-1.0.7.md) (3.2). Static inspection itself does not install or enable dependencies.

## Native verification

Exact implementation checkpoint 598578c178d86020d22721a931a0c1ca3483dcd7: Windows 13/13, macOS 13/13 and Arch Hyprland 13/13 focused tests, no errors or skips. ExtensionJarValidatorTest, ExtensionMetadataTest, ExtensionDeveloperModeTest and ExtensionsDialogLayoutTest. Actual file chooser validation and installation of a compiled legacy provider leaves it disabled until explicit reviewed activation; disabling and native close still work at narrow sizes. The synthetic compiled modern provider's static initializer is not executed during validation/install. Invalid packages leave no destination and no existing JAR is overwritten.

See [artifact integrity and activation isolation](EXTENSION-INTEGRITY-1.0.7.md) for runtime snapshots, exact review and interrupted-install protections. Frame rejects external Manifest Class-Path entries; the JAR fingerprint does not cover external dependencies.
