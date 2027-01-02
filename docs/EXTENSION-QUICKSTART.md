# Erweiterungen für Frame Editor erstellen – Schritt für Schritt

**Für den 1.0.7-Entwicklungsstand:** [aktuelles deutsches Handbuch](EXTENSION-HANDBOOK-1.0.7-DE.md) / [English](EXTENSION-HANDBOOK-1.0.7-EN.md). Nutze dessen eigenständiges SDK und Starter-Projekt; die ältere Anleitung unten bleibt zur historischen Einordnung erhalten.

Diese Anleitung ist für Personen gedacht, die noch nie eine Erweiterung gebaut haben.
Du musst weder das LSP-Protokoll noch Swing kennen, um deine erste Extension zu schreiben.

## 1. Was kann ich mit einer Extension machen?

Eine Extension ist eine **kleine Java-Anwendung ohne eigenes Hauptfenster**, die Frame Editor beim Aktivieren lädt.

| Ich möchte … | Dafür verwende ich … | Voraussetzung |
| --- | --- | --- |
| Eine Aktion in die Command Palette hinzufügen | `registerCommand` | Java |
| Text in der geöffneten Datei lesen | `activeText` | Eine Datei oder ein Editor-Tab |
| Text an der Cursorposition einfügen | `replaceSelection` | Ein Editor-Tab |
| Einen Projektpfad oder eine Datei finden | `projectFolder`, `activeFile` | Projekt/File geöffnet |
| Eine andere Datei öffnen | `open` | Existierender Pfad |
| Eine Meldung unten anzeigen | `status` | Keine spezielle Voraussetzung |
| Ein eigenes Design bereitstellen | `registerTheme` | YAML, keine Java-GUI erforderlich |
| LSP für eine Programmiersprache hinzufügen | `registerLanguageServer` | Ein Language Server über stdio |
| Einen npm-Server installierbar machen | `registerNpmLanguageServer` | Node.js/npm |
| Benutzer zur Server-Konfiguration führen | `openLanguageExtensions` | Installierte Extension |

**Was ist (noch) nicht Teil der öffentlichen API?** Vollständige VS-Code-Extension-Kompatibilität, beliebiger Zugriff auf interne Editor-Klassen, neue Debugger-Protokolle oder ein offener Marketplace-Publishing-Backend. Frame 1.0.3 stellt eigene registrierte Workbench-Panels und Konsolen bereit. Solche Funktionen werden erst dokumentiert, wenn sie tatsächlich vorhanden sind. Für Konfigurations- und Theme-Dateien gibt es zusätzlich die [API-Referenz](EXTENSION-API.md).

## 2. Die drei Dinge, die du brauchst

1. **JDK 25** mit Java-Compiler.
2. **Maven** zum Bauen von JAR-Dateien.
3. Den **Frame Editor-Quellcode** oder dessen installiertes Maven-Artefakt.

Öffne ein Terminal und überprüfe:

```sh
java -version
javac -version
mvn -version
```

Auf allen Plattformen sollten Java und javac verfügbar sein. Wenn Maven fehlt, installiere Maven und stelle sicher, dass es im PATH gefunden wird. Du kannst auch den Maven-Wrapper eines vorhandenen Projekts verwenden.

Gehe im Terminal in den Ordner des Frame Editor-Projekts und führe einmal aus:

```sh
mvn install
```

Das kompiliert Frame Editor, führt die Tests aus und installiert das Artefakt `ch.framedev:frame-editor:1.0.5` in deinem lokalen Maven-Repository. Erst dadurch kann ein eigenständiges Extension-Projekt die Java-Schnittstellen verwenden. Ein lokales Maven-Repository ist kein öffentliches GitHub-Repository.

## 3. Erstelle deine erste Extension

### Schritt 1: Ordnerstruktur

Erstelle einen neuen Ordner `my-first-extension`. Lege diese Struktur an:

```text
my-first-extension/
├── pom.xml
└── src/
    └── main/
        ├── java/
        │   └── example/
        │       └── FirstExtension.java
        └── resources/
            └── META-INF/
                └── services/
                    └── ch.framedev.extensions.FrameExtension
```

Die Verzeichnisstruktur ist wichtig. Die Datei in `META-INF/services` ist **keine .txt-Datei**. Windows blendet Dateiendungen manchmal aus, also kontrolliere den vollständigen Namen.

### Schritt 2: Die Maven-Konfiguration

Kopiere folgende Datei als `pom.xml` in deinen neuen Ordner:

```xml
<project xmlns="http://maven.apache.org/POM/4.0.0">
    <modelVersion>4.0.0</modelVersion>

    <groupId>example</groupId>
    <artifactId>my-first-extension</artifactId>
    <version>1.0.0</version>
    <name>My First Frame Extension</name>

    <properties>
        <maven.compiler.release>25</maven.compiler.release>
        <project.build.sourceEncoding>UTF-8</project.build.sourceEncoding>
    </properties>

    <dependencies>
        <dependency>
            <groupId>ch.framedev</groupId>
            <artifactId>frame-editor</artifactId>
            <version>1.0.5</version>
            <scope>provided</scope>
        </dependency>
    </dependencies>
</project>
```

Was bedeuten diese Zeilen?

- `groupId` ist dein Namensraum, z.B. deine Domain.
- `artifactId` ist der Name deiner Erweiterungs-JAR.
- `version` ist deine eigene Extension-Version.
- `provided` bedeutet, dass Frame die API schon zur Laufzeit bereitstellt. **Frame darf nicht als komplette Kopie in deiner JAR enthalten sein.**

### Schritt 3: Java-Code

Speichere den folgenden Code in `src/main/java/example/FirstExtension.java`.

```java
package example;

import ch.framedev.extensions.ExtensionContext;
import ch.framedev.extensions.FrameExtension;

public final class FirstExtension implements FrameExtension {

    // Eindeutiger und stabiler technischer Name.
    @Override
    public String id() {
        return "example.first";
    }

    // Der Name, den der Benutzer sieht.
    @Override
    public String name() {
        return "My First Extension";
    }

    // Wird aufgerufen, nachdem der Benutzer die JAR aktiviert hat.
    @Override
    public void activate(ExtensionContext context) {

        // Registriert eine Aktion in der Command Palette.
        context.registerCommand(
            "hello",
            "Say hello",
            () -> context.status("Hello from my extension!")
        );

        // Eine zweite Aktion verändert den aktuell geöffneten Editor-Tab.
        context.registerCommand(
            "insert",
            "Insert example text",
            () -> {
                if (context.activeText().isEmpty()) {
                    context.status("Open a file first");
                    return;
                }
                context.replaceSelection("Hello Frame Editor!");
            }
        );
    }

    @Override
    public void close() {
        // Hier später eigene Timer oder Hintergrundaufgaben beenden.
    }
}
```

Du musst keinen eigenen `main()` schreiben: Frame ruft `activate` auf.

### Schritt 4: Die Provider-Datei

In `src/main/resources/META-INF/services/ch.framedev.extensions.FrameExtension` steht exakt:

```text
example.FirstExtension
```

Warum? Java verwendet ServiceLoader, um deine Klasse zu finden. Ohne diese Datei kann die JAR korrekt kompiliert sein und trotzdem keine Extension enthalten.

### Schritt 5: Baue deine JAR

Öffne ein Terminal im Ordner `my-first-extension`:

```sh
mvn package
```

Bei Erfolg steht am Ende `BUILD SUCCESS`. Die JAR liegt hier:

```text
target/my-first-extension-1.0.0.jar
```

Du kannst den Inhalt kontrollieren:

```sh
jar tf target/my-first-extension-1.0.0.jar
```

Die Liste muss mindestens `example/FirstExtension.class` und die Provider-Datei enthalten.

### Schritt 6: Installiere und teste die Extension

1. Öffne Frame Editor.
2. Wähle **View > Extensions**.
3. Klicke **Install JAR**.
4. Wähle deine eben gebaute Datei.
5. Wähle die Extension in der Liste und klicke **Enable**.
6. Bestätige nur, wenn du dieser JAR vertraust.
7. Öffne die Command Palette und suche **My First Extension: Say hello**.
8. Führe den Befehl aus. Unten sollte eine Meldung erscheinen.
9. Öffne eine Testdatei, markiere Text und führe **Insert example text** aus.

Wichtig: Eine installierte Extension ist nicht automatisch aktiviert. Das ist Absicht. JAR-Code hat die gleichen Benutzerrechte wie Frame Editor.

## 4. Eine Erweiterung ändern

1. Ändere `FirstExtension.java`.
2. Baue erneut mit `mvn package`.
3. Deaktiviere die alte Extension im Manager.
4. Installiere die neue JAR und aktiviere sie erneut.

Frame prüft, ob eine bereits aktivierte JAR verändert wurde. Ein geänderter Hash ist eine erneute Vertrauensentscheidung, kein Build-Fehler. Erhöhe die Version, wenn du eine neue veröffentlichte Version verteilst.

## 5. Ein Theme erstellen – ohne neue Java-Klasse

Du kannst Themes zunächst direkt testen. Wähle **View > Show Configuration Folder** und öffne den Ordner `themes`. Lege zum Beispiel eine Kopie von `ShadesOfPurple.yml` unter einem **neuen** Namen an. Ändere den YAML-Namen und die Farben, speichere die Datei und wähle sie über **View > Themes**. Über **Back to Project** kommst du wieder zum Projektordner.

Die [Theme-Referenz](THEME-REFERENCE.md) erklärt jedes Feld. Wenn dein Theme funktioniert, füge die YAML-Datei deinem Extension-Projekt als Ressource hinzu und registriere sie über `registerTheme`. Eine vollständige Anleitung steht in den [Extension-Rezepten](EXTENSION-RECIPES.md).

## 6. Einen Language Server einbinden

Ein Language Server ist das Programm, welches Code analysiert und Vorschläge zurückgibt. Die Extension ist der Adapter zwischen Frame und diesem Programm.

Ein Beispiel: Python verwendet **Pyright**. Die Extension enthält nicht das gesamte Python-Sprachmodell oder den Typechecker. Sie teilt Frame mit, welcher Befehl gestartet werden muss und welches npm-Paket installiert werden kann.

```java
context.registerNpmLanguageServer(
    "python",
    java.util.List.of("pyright-langserver", "--stdio"),
    java.util.List.of("pyright@1.1.414")
);
```

Das ist eine konkrete Anbindung, keine simulierte Autocompletion.

Ablauf:

1. Baue die JAR mit der Server-Registrierung.
2. Installiere und aktiviere die JAR in Frame.
3. Öffne **Language Extensions**.
4. Wähle Python; wenn der Runtime fehlt, klicke **Install** und erlaube die lokale Installation.
5. Klicke **Save**.
6. Öffne eine Python-Datei.
7. Schreibe `value = "hello"` und danach `value.uppe`.
8. Drücke Ctrl+Space. Ein funktionierender Pyright-Server sollte `upper` vorschlagen.

Für npm-basierte Server muss Node.js/npm installiert sein. Andere Server installierst du über deren offiziellen Paketmanager und registrierst den stdio-Befehl über `registerLanguageServer`. Siehe [Rezepte](EXTENSION-RECIPES.md) für Python, HTML, CSS, PHP, TypeScript und andere Sprachen.

## 7. Fehler beheben

| Fehler / Verhalten | Ursache | So gehst du weiter |
| --- | --- | --- |
| `mvn: command not found` | Maven fehlt im PATH | Maven installieren und Terminal neu starten |
| `Could not resolve ch.framedev:frame-editor` | Hauptprojekt wurde noch nicht installiert | Im Frame-Projekt `mvn install` ausführen |
| Java-Version zu alt | JDK < 25 | JDK 25 installieren und Maven-Version kontrollieren |
| No extension provider found | Provider-Datei fehlt/falscher Name | `jar tf ...` prüfen |
| Unsupported extension API | API-Version stimmt nicht | `apiVersion() == 1` verwenden |
| Invalid extension ID | Ungültige Zeichen oder fehlender ID | Buchstaben, Zahlen, Punkt, Bindestrich, Unterstrich |
| Extension ist installiert, aber ohne Wirkung | JAR nicht aktiviert | Im Extensions-Manager **Enable** |
| npm executable missing | Node/npm fehlen oder falscher Pfad | Node.js installieren oder `executables.yml` prüfen |
| LSP ready, aber keine Vorschläge | Falscher Sprach-ID/Server, Indexierung, fehlende Projektdaten | Richtigen Typ prüfen, Projekt öffnen, warten, Ctrl+Space |
| Theme already exists | Name ist belegt | Einzigartigen Theme-Namen verwenden |
| Theme key needs quoted #RRGGBB | YAML-Farbwert ungültig | Farbe z.B. `'#B362FF'` mit Anführungszeichen |
| Änderung am Code wird nicht geladen | Alte JAR aktiv oder nicht neu gebaut | Build, alte Version deaktivieren, neue JAR installieren und aktivieren |

## 8. Sicherheitsregeln

- Installiere keine nicht vertrauenswürdigen JARs.
- Keine Passwörter, Tokens oder privaten Schlüssel in Extension-Code, Themes, Run-Profilen oder Git.
- LSP-Server immer aus vertrauenswürdigen Upstream-Quellen beziehen.
- Optionale Server können von einer vertrauenswürdigen, aktivierten Extension Frame-lokal vorbereitet werden. Prüfe die Upstream-Quelle und die heruntergeladenen Artefakte.
- Wenn du eine Erweiterung verteilst, gib die Lizenz, Voraussetzungen, Version und Installationsanleitung an.
- Teste dein Plugin in einem separaten Testprojekt; keine produktiven Dateien beim Experimentieren ändern.

## 9. Wo findest du mehr?

- [Komplette öffentliche API](EXTENSION-API.md)
- [Praktische Extension-Rezepte](EXTENSION-RECIPES.md)
- [Theme-Referenz mit allen Feldern](THEME-REFERENCE.md)
- [Language-Server Developer Guide](../extensions/README.md)
- [Bestehende Extension-Projekte](../extensions/)
- [Frame Editor README](../README.md)


## Versionskompatibilität und Update (ab Frame 1.0.2)

Jede neue Extension enthält `src/main/resources/META-INF/frame-editor/extension.properties` mit stabiler ID, Autor, eigener Version sowie minimaler (inklusiv) und maximaler (exklusiv) Frame-/API-Version. Eine neue Version baut man mit `mvn package` und installiert die JAR bewusst als Update in Frame. Einstellungen bleiben an der Extension-ID erhalten. Offizielle, bereits installierte Frame-Extensions können nach ausdrücklicher Prüfung aktualisiert oder zurückgesetzt werden; automatische Prüfungen melden nur verfügbare Versionen. Eigene Extensions werden nie ungefragt ersetzt. Siehe [Metadaten](EXTENSION-API.md#independent-extension-versions-and-compatibility) und das [vollständige Runner-Beispiel](../examples/runner-extension/README.md).

For older locally built official-named extensions with no verified published checksum, the extension manager offers **Replace with official release**. Confirm the replacement once to adopt the verified compatible official JAR directly in Frame; subsequent indexed official versions can be reviewed explicitly. Custom JARs are never overwritten silently.


## Offizielle Extensions finden (Frame 1.0.3)

Öffne **View > Extensions** und **Browse official extensions** (Official Extension Browser). Suche, filtere und prüfe die Kompatibilität. Installieren und Aktivieren sind getrennte Schritte; erst **Enable in profile** erlaubt den Java-Code im eigenen Benutzerkonto. **Uninstall** entfernt die ausgewählte Extension nach Bestätigung. Eigene JARs installierst du weiterhin über **Install JAR**. Frame prüft offizielle Downloads, führt Extensions jedoch nicht in einer Sandbox aus.

Alte kompatible 1.0.2-Extensions funktionieren weiterhin; nur neue 1.0.3-Methoden brauchen minFrameVersion=1.0.3. Die unabhängige Extension-Version ist nicht die Frame-Version.

## Eigene Workbench-Funktionen (Frame 1.0.3)

Das [Hello-Beispiel](../examples/hello-extension/) enthält eine Aktion für Menü, Toolbar und Editor-Kontextmenü, ein eigenes Einstellungs-Panel links und eine Console unten mit Eingabe und Fortschritt. Baue zuerst Frame, dann führe im Beispielordner `mvn clean package` aus. Installiere die JAR im Extensions-Manager und aktiviere sie ausdrücklich. Suche **Show greeting panel**, **Show greeting console** oder **Insert greeting** in der Command Palette. Verschiebe die Panels über die vorhandenen Docking-Bedienelemente; die gespeicherte Benutzerposition hat Vorrang. Deaktiviere die Extension und überprüfe, dass ihre Panels/Commands verschwinden. Das Beispiel registriert Workspace-Events, schliesst die Console samt Eingabeabonnement in `close()` und besitzt eigene JUnit-Tests.

Das [Runner-Beispiel](../examples/runner-extension/) zeigt zusätzlich Projekterkennung, Run-Konfigurationsvorlagen und echte Parser-Diagnostics aus Compiler-Ausgabe. Für ältere Frame-1.0.2-Versionen verwende eine ältere kompatible Beispiel-JAR; neue 1.0.3-Aufrufe werden erst ab ihrer angegebenen Mindestversion unterstützt.

### Einstellungsformular, Aktionsgruppen und Datei-Ereignisse

Installiere und aktiviere Hello 1.2.0. Wähle die Extension unter **View > Extensions** und öffne **Extension settings**. Die Checkbox **Log file events in greeting console** wird mit der typisierten `ExtensionSetting.bool`-Definition erstellt. Speichere die Einstellung und öffne **Show greeting console**. Öffne, speichere und schliesse Dateien: FILE_OPENED, FILE_SAVED und FILE_CLOSED erscheinen bei aktivierter Checkbox in der Console. Bei deaktivierter Checkbox bleibt die Console für normale Eingabe verfügbar. Das ursprüngliche Greeting-Panel zeigt weiterhin die getrennten, untypisierten Legacy-Einstellungen.

Die Aktion **Insert greeting** bildet mit dem zusätzlichen Gruppenparameter **Greetings** eine Extension-lokale Menügruppe und verwendet ein 16×16-Pixel-Icon. Die gespeicherten Dock-/Toolbar-Einstellungen bleiben massgebend. Beispiele für alle vier Einstellungstypen und die Datei-Ereignisse stehen in der [API-Referenz](EXTENSION-API.md).
