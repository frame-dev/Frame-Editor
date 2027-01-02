# Frame Editor public extension SDK

Builds only the actual public Java sources under `ch.framedev.extensions`, including the API-1 contract, value objects and capability negotiation. No private editor classes, application resources or dependencies outside JDK 25. It is not the editor, a Java sandbox, or a standalone application.

From the repository root with JDK 25 and Maven:

```sh
mvn -f sdk/pom.xml clean install
```

This installs the independent local Maven coordinate `ch.framedev:frame-extension-api:1.0.7` and creates `sdk/target/frame-extension-api-1.0.7.jar`. No editor build, installation, release or upload is required. The SDK is built from actual host sources; artifact version tracks the intended release, while extension API remains 1.

Use it as a **provided** dependency in an independent Maven project: [extension-starter](../examples/extension-starter) and [workbench-extension](../examples/workbench-extension). Never bundle Frame API classes into an extension. Use manifest capability requirements for new APIs rather than assuming every API-1 host implements them. A development host may still report 1.0.6 while implementing the new capabilities; the released 1.0.6 host does not satisfy them.

See [capability contract](../docs/EXTENSION-CAPABILITY-CONTRACT.md) and [developer mode](../docs/EXTENSION-DEVELOPER-MODE-1.0.7.md). Existing API-1 examples and their full-editor provided dependency remain compatible.
## Native verification (roadmap 2.2)

Code checkpoint `f6a9f04`; tested checkout `ba18d8d2ec256e467d599b1dc99c9e2eb710bc4f` (contains only the independent new Arch quality roadmap item beyond the implementation). Windows, macOS and native Arch Hyprland each built the SDK and copied both example POMs and sources into a fresh temporary directory *outside* the editor checkout, then built and tested them with Maven against the separately installed provided SDK: starter 1/1, workbench 3/3. The exact resulting JARs were loaded in a real isolated Frame Editor: 6/6 host/API tests per platform, zero failures/errors/skips (30 tests in total across the three platforms). The host test requires `FRAME_SDK_API_JAR`, `FRAME_SDK_STARTER_JAR`, `FRAME_SDK_WORKBENCH_JAR` and `FRAME_REQUIRE_SDK_EXAMPLES=true`; an ordinary run without the separately built artifacts skips the opt-in examples instead of pretending to package them.

The artifact test verifies that only public ABI classes are present in SDK and no SDK classes are bundled in the extension JARs. Actual host test executes the starter command, opens the Notes dock, reads typed preferences, receives genuine `review` completion from the shaded Java stdio LSP, invokes the formatter without writing the dirty buffer, explicitly saves and runs the real JDK checker, then disables/uninstalls both while preserving the other extension. An initial Windows failure showed the LSP JVM held its classpath JAR open after disabling; the sample now uses its own content-addressed, digest-verified private runtime copy, and actual uninstall passed. No full CI or release was run.

## Native development/test harness

Run the [focused extension development harness](../docs/EXTENSION-TEST-HARNESS-1.0.7.md) against synthetic projects and explicitly fingerprinted local examples, using isolated temporary editor settings. This does not run the release matrix or grant normal-profile trust.

## Current bilingual authoring handbook

[English](../docs/EXTENSION-HANDBOOK-1.0.7-EN.md) · [Deutsch](../docs/EXTENSION-HANDBOOK-1.0.7-DE.md) · [Additional API tour](../examples/api-tour-extension). Generate strict API HTML via `javadoc -Werror -Xdoclint:all -d target/extension-api-docs -sourcepath src/main/java ch.framedev.extensions`.

## Native verification (roadmap 2.5)

Exact implementation 41764168efb8e99a89ee016999f180a35588e330: initial JavaDoc inventory found 475 missing-documentation warnings; all public source declarations now pass strict -Werror -Xdoclint:all with zero warnings/errors on Windows JDK 25, Mac JDK 27 and Arch JDK 25. All eight public Java source files were verified to retain identical non-comment lexical implementation tokens; the existing 329 frozen public ABI signatures still pass. The bilingual handbook audit documents all 50 actual revision-1 host capabilities and checks local links/anchors on all three platforms. SDK locally installed; the starter, workbench and new API tour examples were extracted to independent temporary directories outside the editor checkout and built with standalone Maven: 1/1, 3/3, 1/1 on each platform. Actual JAR host migration, real native command/tree/marker/snippet/template, dirty buffer and unload, legacy API compatibility and package validation: Windows 20/20 (plus independent extracted tour result 1/1), macOS 20/20, Arch Hyprland 20/20, no errors/failures/skips. Earlier full contribution scope tests remain in the respective points; no full CI or release was run.
