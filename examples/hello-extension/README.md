# Hello Extension
Build the Frame Editor first with Maven. From this directory, use JDK 25 or later:
\`\`\`sh
mkdir -p target/classes
javac --release 25 -cp ../../target/FrameEditor.jar -d target/classes src/main/java/demo/HelloExtension.java
jar --create --file target/hello-extension.jar -C target/classes . -C src/main/resources .
\`\`\`
Then choose View > Extensions > Install JAR, select target/hello-extension.jar, and click Enable.
Open a file or create a new one, then use Ctrl+Shift+P and run Hello Extension: Insert greeting.
Only install trusted plugins.

The sample also imports Hello Purple. ExtensionContext.registerTheme accepts a complete Frame YAML theme. Imported themes remain available independently of the extension's activation; choose them from Themes.
