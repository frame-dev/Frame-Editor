# Java compatibility and annotation processing
Open each folder **as a separate project**: java8, java27, maven-apt or gradle-apt. The preview uses a local benign processor from processor/fixture/Generate.java. Inspect it before enabling annotation processing. Maven and Gradle should generate demo.Generated and the editor should resolve Generated.value() after import. Java 8 and 27 require compatible installed project JDKs; configure the respective project JDK in the runtime settings. The tooling JDK stays separate. For Gradle, configure an installed compatible Gradle distribution. If generation fails, inspect Diagnostics and reload the build project.

## C# and Ruby
Open **csharp** as its own workspace (not the top-level Java project). Demo.csproj targets the installed .NET 11 SDK. Open Program.cs, put the caret after names. and press Ctrl+Space. For Ruby open **ruby** and demo.rb. The initial RubyGems install may compile native dependencies; afterwards the verified local server is reused. Swift requires an installed Swift toolchain containing SourceKit-LSP.

## Swift
Open swift as its own workspace. Package.swift describes a library and XCTest target; open Sources/Demo/Demo.swift, try completion after names., and run swift test with a compatible Swift toolchain. SourceKit-LSP ships with the Swift SDK; Windows needs that toolchain and its prerequisites installed separately.
