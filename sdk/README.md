# Frame Editor public extension SDK

Builds only the actual public Java sources under `ch.framedev.extensions`, including the API-1 contract, value objects and capability negotiation. No private editor classes, application resources or dependencies outside JDK 25. It is not the editor, a Java sandbox, or a standalone application.

From the repository root with JDK 25 and Maven:

```sh
mvn -f sdk/pom.xml clean install
```

This installs the independent local Maven coordinate `ch.framedev:frame-extension-api:1.0.7` and creates `sdk/target/frame-extension-api-1.0.7.jar`. No editor build, installation, release or upload is required. The SDK is built from actual host sources; artifact version tracks the intended release, while extension API remains 1.

Use it as a **provided** dependency in an independent Maven project: [extension-starter](../examples/extension-starter) and [workbench-extension](../examples/workbench-extension). Never bundle Frame API classes into an extension. Use manifest capability requirements for new APIs rather than assuming every API-1 host implements them. A development host may still report 1.0.6 while implementing the new capabilities; the released 1.0.6 host does not satisfy them.

See [capability contract](../docs/EXTENSION-CAPABILITY-CONTRACT.md) and [developer mode](../docs/EXTENSION-DEVELOPER-MODE-1.0.7.md). Existing API-1 examples and their full-editor provided dependency remain compatible.