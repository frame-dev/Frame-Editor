# Frame Editor 1.0.3 — Handbuch für eigene Extensions

**Aktuelles 1.0.7-Entwicklungshandbuch:** [Deutsch](EXTENSION-HANDBOOK-1.0.7-DE.md) / [English](EXTENSION-HANDBOOK-1.0.7-EN.md). Dort stehen aktuelle SDK-Koordinaten, Capability-Anforderungen und ausführbare Beispiele; der ältere Text unten dokumentiert historische Einführung.

Dieses Handbuch beschreibt die öffentliche Java-API im kommenden 1.0.5-Quellstand. Als 1.0.5 bezeichnete Methoden sind nicht im veröffentlichten 1.0.4 Build 27 enthalten. Die API-Nummer bleibt 1; die lokalen Maven-Koordinaten des Entwicklungsstands lauten jetzt 1.0.5, noch nicht veröffentlicht. Es unterscheidet die unterstützten Erweiterungspunkte von eingebauten Editorfunktionen und nicht unterstützten internen Schnittstellen. Quellcode, vollständige Beispiele und die API befinden sich im Repository [frame-dev/Frame-Editor](https://github.com/frame-dev/Frame-Editor).

Zum 1.0.7-Entwicklungsstand siehe den [versionierten Capability-Vertrag inkl. Kompatibilitätsregeln (DE/EN)](EXTENSION-CAPABILITY-CONTRACT.md). Die historischen Versionsangaben dieses Handbuchs beschreiben die Einführung früherer Schnittstellen.

## 1. Was lässt sich mit Extensions entwickeln?

| Anwendungsfall | Unterstützte Schnittstelle |
|---|---|
| Code generieren, Text einfügen oder ein Dokument bearbeiten | Befehle, Dokument-Snapshots und revisionsgeprüfte Bearbeitung |
| Eigene Aktionen für Menü, Toolbar, Activity Bar oder Editor-Kontextmenü | Workbench-Aktionen, optionale Gruppe, Icon und Tastenkürzel |
| Eigener Projekt-Browser, Assistent, Datenbank-Betrachter, Werkzeugbereich | Eigene Swing-Panels innerhalb der Workbench |
| Build-Ausgabe, Werkzeugkonsole, Zeileneingabe | ExtensionConsole mit explizitem Prozessstart und Stop |
| Anbindung einer Programmiersprache | Stdio-LSP-Adapter; lokale Sprach-YAML oder aktivierungsgebundene Syntaxregistrierung (1.0.5) |
| Formatierungswerkzeug | Formatter-Callback, optional mit lokal verwaltetem Werkzeug |
| Eigene Build-, Run- und Debug-Funktion | ProjectRunner mit unveränderlichen, vom Host ausgeführten Befehlsplänen |
| Einstellungen und Benutzerpräferenzen | Typisierte Einstellungen, eigenes Konfigurationsfenster (1.0.5) oder privater Schlüssel/Wert-Speicher |
| Auf Projekt- und Dateiänderungen reagieren | Workspace-Events, Dokument-/Auswahl-Snapshots und aktives Profil (Auswahl/Profil: 1.0.5) |
| Lokale oder asynchrone Einfügevorschläge | Zustimmungsabhängiger Tipp-Callback, revisionsgeprüfter Ghost-Text, Tab/Escape (1.0.5) |
| Optionale Werkzeuge installieren | Verwaltete native Werkzeuge, npm-Sprachserver, Provisioner |
| Designs bereitstellen | Validierte Frame-YAML-Themes |
| Benutzer informieren | Statusmeldungen und Benachrichtigungen mit Aktion |

Eine Frame-Extension ist vertrauenswürdiger Java-Code und weder eine VS-Code-Extension noch ein IntelliJ-Plugin oder Browser-Skript. Java-Bibliotheken, die Java-Datei-/Prozess-API und Netzwerkzugriffe sind entsprechend den Berechtigungen des Benutzerkontos möglich. **Es gibt keine Sicherheitssandbox.** Nutze deshalb die öffentlichen Frame-Schnittstellen statt per Reflection auf private Editor-Klassen zuzugreifen.

## 2. Erste Extension bauen, installieren und aktualisieren

Voraussetzungen: JDK 25, Maven und das passende Frame-Maven-Artefakt. Führe zunächst im Quellcode-Hauptordner von Frame Editor aus:

```sh
mvn clean install
```

Erstelle danach ein eigenes Maven-Projekt. Name und Version gehören der Extension, nicht der Anwendung Frame Editor. Verwende die Frame-Abhängigkeit mit Scope `provided`: Der Editor liefert die API zur Laufzeit; du sollst keine zweite Kopie des Editors in deiner Extension ausliefern.

```xml
<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>
  <groupId>com.example</groupId>
  <artifactId>hello-frame</artifactId>
  <version>1.0.0</version>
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

Erstelle `src/main/java/com/example/HelloFrame.java`:

```java
package com.example;
import ch.framedev.extensions.*;

public final class HelloFrame implements FrameExtension {
    public String id() { return "com.example.hello"; }
    public String name() { return "Hello Frame"; }
    public void activate(ExtensionContext context) {
        context.registerCommand("hello", "Insert greeting", () -> {
            if (context.activeDocument().isEmpty()) {
                context.status("Öffne zuerst ein Dokument.");
                return;
            }
            context.replaceSelection("Hallo Frame!");
        });
    }
    public void close() { /* Eigene Ressourcen freigeben */ }
}
```

Erstelle die ServiceLoader-Provider-Datei
`src/main/resources/META-INF/services/ch.framedev.extensions.FrameExtension`. Sie enthält genau den vollständigen Klassennamen:

```text
com.example.HelloFrame
```

Die Provider-Klasse muss öffentlich sein und einen erreichbaren parameterlosen Konstruktor besitzen. Lege zusätzlich `src/main/resources/META-INF/frame-editor/extension.properties` an:

```properties
id=com.example.hello
version=1.0.0
author=Example Developer
minFrameVersion=1.0.3
maxFrameVersion=2.0.0
minApiVersion=1
maxApiVersion=2
```

`apiVersion()` hat standardmäßig den Wert 1. Die ID muss stabil bleiben und zur tatsächlichen Provider-ID passen. Die eigenständige semantische Extension-Version ist unabhängig von der Frame-Version. Beide Minimalgrenzen sind inklusiv, beide Maximalgrenzen exklusiv. Nutzt du erstmals Methoden aus 1.0.3, deklarierst du minFrameVersion=1.0.3, auch wenn die API-Nummer 1 unverändert ist. Bereits kompatible 1.0.2-Extensions bleiben unterstützt; ältere API-1-JARs ohne Metadaten unterliegen weiterhin der Vertrauens- und Kompatibilitätsprüfung. Erhöhe die Mindestversion nicht unnötig bei Code, der keine neueren Methoden benutzt. Für zwingend benötigte 1.0.5-APIs muss die spätere Release-JAR minFrameVersion=1.0.5 deklarieren; optionale, abgesicherte Funktionen dürfen die ältere Mindestversion behalten. Die lokalen Entwicklungskoordinaten lauten jetzt 1.0.5; die Veröffentlichung bleibt ein eigener Schritt. Siehe [Kompatibilitätsplan](../roadmaps/EXTENSION-COMPATIBILITY-1.0.5.md).

Baue die JAR mit `mvn clean package` und kontrolliere den Inhalt mit `jar tf target/hello-frame-1.0.0.jar`. In Frame wählst du **View > Extensions > Install JAR**, prüfst die Vertrauensfrage und aktivierst die JAR im gewünschten Profil ausdrücklich. In der Command Palette findest du **Hello Frame: Insert greeting**. Deaktivieren entfernt die zugehörigen Beiträge, erneutes Aktivieren lädt sie wieder. Für ein Update erhöhst du die Extension-Version im POM und in den Metadaten, behältst dieselbe ID und installierst die neue JAR bewusst als Ersatz. Inkompatible Extensions bleiben installiert, aber inaktiv.

**Offizielle Suche:** Öffne **View > Extensions > Browse official extensions**. Suche nach ID, Autor oder Version und filtere Installed/Available/Compatible. **Install** lädt ein kompatibles offizielles Artefakt anhand des verifizierten Release-Index und SHA-256 herunter. Es bleibt zunächst deaktiviert. Die Vertrauensentscheidung **Enable in profile** ist separat. **Uninstall** entfernt nach Bestätigung die gewählte Installation aus allen Profilen; Einstellungen bleiben erhalten. Automatische offizielle Updates gelten nur für erkannte vertrauenswürdige offizielle Distributionen. Eigene JARs werden nicht stillschweigend ersetzt. Eine offene externe Marketplace-Publishing-API gibt es nicht.

## 3. Lebenszyklus, Threads und Sicherheit

- Der Provider-Vertrag besteht aus `FrameExtension.id()`, `name()`, `apiVersion()`, `activate(ExtensionContext)` und `close()`.
- Registriere Befehle, Aktionen, Einstellungs-Schemas, Workspace-Listener, Formatter, LSPs, Provisioner und Runner innerhalb von activate(). Aktivierung und UI-Befehle laufen auf dem Swing Event Dispatch Thread (EDT); halte sie kurz.
- Zeige Panels und Konsolen erst aus einem registrierten Befehl nach der Aktivierung an. Swing-Änderungen gehören auf den EDT. Für kurze spätere UI-Arbeit steht `runOnUiThread(Runnable)` zur Verfügung. Veraltete Aufrufe deaktivierter Extensions werden ignoriert.
- Formatter, Provisioner, Runner-Vorbereitung und Runner-Ereignisse laufen im Hintergrund. Dort nicht direkt auf Swing zugreifen. Nutze kooperative Abbrüche und begrenzte Verarbeitung; warte niemals im EDT auf einen lang laufenden Prozess.
- Beim Deaktivieren, Profilwechsel oder Schließen entfernt Frame seine zugehörigen Registrierungen und Konsolen. Eigene Threads, Timer, Listener, Streams und Prozesse musst du in close() freigeben. Ein bereits laufender vertrauenswürdiger Callback kann eventuell noch zu Ende laufen; implementiere daher selbst eine zuverlässige Abbruchmöglichkeit.
- Speichere niemals persönliche Tokens, Passwörter oder Schlüssel in Einstellungen, Metadaten, JARs, Befehlsargumenten, Ausgabe oder Git. Prüfe Download-Artefakte und frage vor unerwartet destruktiven Vorgängen.

## 4. Befehle, Menüs, Toolbar, Activity Bar, Kontextmenü und Tastenkürzel

`registerCommand(id,title,Runnable)` erstellt eine Aktion für die Command Palette. Ihre global eindeutige ID lautet `extension.<extension-id>.<id>`.

```java
import java.util.EnumSet;

context.registerWorkbenchAction("report", "Show project report",
    EnumSet.of(ExtensionContext.ActionPlacement.MENU,
               ExtensionContext.ActionPlacement.TOOLBAR,
               ExtensionContext.ActionPlacement.ACTIVITY,
               ExtensionContext.ActionPlacement.EDITOR_CONTEXT),
    null, "Reports", null,
    () -> {
        var root = context.projectFolder();
        context.status(root == null ? "Zuerst ein Projekt öffnen" : "Projekt: " + root);
    });
```

Es existieren zwei Überladungen: `registerWorkbenchAction(id,title,placements,shortcut,action)` und die obige Version mit `group` und `javax.swing.Icon`. MENU, TOOLBAR, ACTIVITY und EDITOR_CONTEXT sind die unterstützten Positionen. Die optionale Gruppe ist ausschließlich innerhalb der Extension gültig (maximal 80 Zeichen; null/leerer Wert bedeutet keine Gruppe). Icons müssen zwischen 1 und 24 Pixeln groß sein und sollten die Farben des aktiven Themes berücksichtigen. Ein gültiges Desktop-Tastenkürzel kann angegeben werden, beispielsweise `ctrl shift R`; es überschreibt jedoch keine vorhandene Belegung. Wenn kein Kürzel nötig ist, verwende null. Benutzerkonfiguration und gespeicherte Einstellungen haben Vorrang. Die Schnittstelle erlaubt keinen uneingeschränkten Eingriff in private Editor-Menüs.

## 5. Eigene Werkzeugfenster, Docking und Konsolen

Erstelle eine Swing-Komponente und übergib sie aus einem Befehl an die Workbench:

```java
context.registerCommand("panel", "Show tools", () -> {
    var panel = new javax.swing.JPanel(new java.awt.BorderLayout());
    panel.add(new javax.swing.JLabel("Projektwerkzeuge"));
    context.showToolPanel("tools", "My tools", panel,
        ExtensionContext.DockPosition.LEFT);
});
```

Unterstützt werden `showToolPanel(id,title,JComponent)`, die Überladung mit DockPosition LEFT/RIGHT/BOTTOM, `showRightToolPanel(...)` und `hideToolPanel(id)`. Mehrere Panels einer Extension benötigen unterschiedliche stabile IDs. Benutzer können diese über die Workbench-Bedienelemente verschieben, abdocken, frei positionieren, wieder andocken, einklappen und wiederherstellen. Die Position ist ein Startwert, keine erzwungene Benutzereinstellung. Frame entfernt die zugehörigen Panels beim Deaktivieren.

Die öffentliche Textkonsole ist vom integrierten PTY-Terminal getrennt:

```java
ExtensionConsole console = context.openConsole(
    "report-console", "Report", ExtensionContext.DockPosition.BOTTOM);
console.status("Bereit");
console.progress(100, "Bereit");
console.append("Gib eine Zeile ein und drücke Enter.\n");
AutoCloseable input = console.onInput(line ->
    console.append("Eingabe: " + line + "\n"));
```

Öffne die Konsole aus einem Befehl nach Aktivierung. Speichere beide Referenzen und schließe Abonnement sowie Konsole in close(). Es gibt auch `openConsole(id,title)` mit der anfänglichen unteren Dock-Position. Die Konsolenoperationen sind thread-sicher; onInput-Listener laufen auf dem EDT und erhalten die eingegebene Zeile ohne abschließenden Zeilenumbruch.

Methoden: append(text), status(message), progress(percent,message) (-1 unbestimmt oder 0–100), onInput(Consumer), launch(ProcessSpec), sendInput(text), stop(), running(), close(). Einen vertrauenswürdigen Prozess startest du nur aus einer ausdrücklichen Benutzeraktion. `executable` und `project` sind geprüfte Pfade:

```java
var spec = new ExtensionConsole.ProcessSpec(
    java.util.List.of(executable.toString(), "--version"),
    project, java.util.Map.of());
console.launch(spec).whenComplete((exit, error) ->
    console.status(error == null ? "Exit " + exit : error.getMessage()));
```

Der Host verwaltet pro Konsole höchstens einen Prozess, begrenzte UTF-8-Ausgabe und Stop. sendInput bietet Eingaben nicht-blockierend an und kann false zurückgeben, wenn keine Annahme möglich ist. Es gibt keine (automatisch zwischengeschaltete) Shell. Warte nicht im EDT auf das Future. Für projektbezogenes Build/Run/Debug ist ProjectRunner vorgesehen.

## 6. Dokumentzugriff, sichere Änderungen und Workspace-Events

Basisfunktionen: `projectFolder()` liefert den ausdrücklich geöffneten Workspace-Stammordner, oder `null`, wenn kein Projekt geöffnet ist. Ein vorübergehend angezeigter Konfigurationsordner ändert den Projektpfad nicht; auch `WorkspaceEvent.project()` kann `null` sein. `activeFile()` und `activeText()` liefern Optional-Werte; der Text enthält auch ungespeicherte Änderungen. `open(Path)` öffnet eine vorhandene Datei oder einen Ordner. `replaceSelection(String)` bearbeitet den aktuellen Editor-Puffer. `status(String)` zeigt eine Statusmeldung.

Nutze revisionsgeprüfte Änderungen bei asynchroner Verarbeitung:

```java
context.activeDocument().ifPresent(doc -> {
    if (!doc.readOnly()) {
        boolean changed = context.editDocument(
            doc.id(), doc.revision(), 0, 0, "// geprüft\n");
        if (!changed) context.status("Das Dokument wurde geändert; erneut versuchen.");
    }
});
```

`DocumentSnapshot(id, Optional<Path> path, language, text, revision, readOnly)` ist unveränderlich. `activeDocument()` und `openDocuments()` enthalten auch unbenannte und schreibgeschützte Tabs; `dirtyDocumentPaths()` liefert die Pfade geöffneter Dateien mit ungespeicherten Änderungen. Dokumentoperationen laufen auf dem EDT. Erfasse den Snapshot dort, analysiere den unveränderlichen Text im Hintergrund und rufe danach editDocument über runOnUiThread mit derselben ID und Revision auf. Die Offsets entsprechen UTF-16-Indizes eines Java-Strings; das Ende ist exklusiv. Geschlossene, inzwischen veränderte oder schreibgeschützte Dokumente lehnen den Edit ab. Es wird der Editor-Puffer, nicht zwingend die Datei auf dem Datenträger bearbeitet; lasse Benutzer speichern. Überschreibe keine Datei auf dem Datenträger hinter einem ungespeicherten Tab.

```java
context.onWorkspaceEvent(event -> {
    if (event.type() == ExtensionContext.WorkspaceEventType.FILE_SAVED
            && event.file() != null) {
        context.status("Gespeichert: " + event.file().getFileName());
    }
});
```

Registriere den Listener während activate(). Typen: PROJECT_CHANGED, ACTIVE_FILE_CHANGED, FILE_OPENED, FILE_SAVED, FILE_CLOSED. `WorkspaceEvent(type,project,activeFile,file)` liefert den aktiven Tab zum Zeitpunkt der Benachrichtigung und die konkrete betroffene Datei beim Datei-Ereignis; die beiden Pfade können verschieden oder null sein. Beachte unbenannte Tabs. Listener laufen auf dem EDT und werden beim Deaktivieren entfernt. Das ist weder eine allgemeine Dateisystem-Watcher-API noch ein vollständiger Strom aller möglichen Editor-Ereignisse.

## 7. Einstellungen, persistente Daten und Benachrichtigungen

Ein während activate() registriertes typisiertes Einstellungsschema erzeugt ein validiertes Einstellungsformular:

```java
private static final ExtensionSetting<Boolean> SHOW_DETAILS =
    ExtensionSetting.bool("details", "Details anzeigen", true);

// Innerhalb activate(context):
context.registerSetting(SHOW_DETAILS);
// In einem späteren Befehl:
boolean enabled = context.settingValue(SHOW_DETAILS);
```

Weitere Factory-Methoden: string(id,label,defaultValue), integer(id,label,defaultValue,min,max), choice(id,label,defaultValue,List<ExtensionSetting.Choice>). Choice enthält den tatsächlichen Bindungswert und die Anzeigebezeichnung. Pro Extension maximal 64 unterschiedliche Schemas; IDs, Bezeichnungen, Wertebereiche und Auswahlwerte werden geprüft. Verwende beim Lesen über settingValue exakt dasselbe registrierte Schema-Objekt. Fehlende oder ungültige ältere Speicherwerte fallen auf den deklarierten Standardwert zurück. Benutzer wählen die aktivierte Extension unter Extensions > **Extension settings**, ändern die Werte und klicken Save; Cancel verwirft Änderungen. Es gibt keine programmatische Schreibmethode für typisierte Einstellungen. Lies sie bei der Aktion neu, damit Änderungen ohne veralteten Cache greifen.

`dataDirectory()` liefert einen dauerhaften Extension-eigenen Speicherordner außerhalb des Projektordners (zwischen Profilen geteilt). Legacy-`readSetting(String)` liefert Optional<String>; `writeSetting(key,value)` speichert Text (null entfernt den Eintrag). Diese Werte sind unabhängig von typisierten Einstellungen. Nutze sie beispielsweise für einen selbst gestalteten Einstellungsdialog, nicht für Geheimnisse; behandle IOException und verwende stabile IDs.

```java
context.notifyUser("Meine Extension", "Bericht ist bereit", false,
    "Öffnen", () -> context.open(reportPath));
```

notifyUser(title,message,error,actionLabel,Runnable) erzeugt eine Benachrichtigung mit optionaler Aktion. Die Aktion wird auf dem EDT ausgeführt, solange die Extension aktiviert ist. Für kurzes Feedback eignet sich status. Keine vertraulichen Pfade/Tokens in solchen Meldungen oder Logs.

### Eigene Konfigurationsfenster (Frame 1.0.5)

Extensions können zusätzliche eigene Konfigurationsoberflächen als Swing-Komponenten registrieren, neben den typisierten Einstellungen. Öffne die aktivierte Extension unter **View > Extensions > Extension settings** oder registriere einen eigenen Befehl:

```java
context.registerConfiguration("custom", "Meine Einstellungen", () -> {
    var panel = new javax.swing.JPanel();
    panel.add(new javax.swing.JLabel("Eigene Konfigurationsfelder"));
    return new ExtensionContext.ConfigurationPage(panel);
});
context.registerCommand("configure", "Einstellungen öffnen", () -> context.showConfiguration("custom"));
```

Die Factory läuft erst beim Öffnen auf dem EDT und liefert jedes Mal eine neue, noch nicht eingebundene Komponente. Frame stellt das thematisch passende, nichtmodale Fenster, die Schliessen-Schaltfläche und die Fenster-Lebensdauer bereit. Erneutes Öffnen zeigt das bereits offene Fenster. Für eigene Timer, Listener oder Worker verwende `new ConfigurationPage(panel, cleanup)`; der Cleanup wird einmal beim Schliessen, Deaktivieren, Profilentladen, Deinstallieren oder Editor-Ende ausgeführt. Die Extension implementiert Validierung und explizites Speichern über ihre öffentliche Settings-/Daten-API selbst. Schliessen speichert nichts automatisch. Interne Editor-Komponenten bleiben unzugänglich; die bisherigen typisierten Einstellungen funktionieren weiterhin.

### Inline-Codevorschläge (Frame 1.0.5)

Eine Extension kann einen lokalen oder asynchronen Einfügevorschlag über einen ausdrücklichen Befehl oder eine unabhängig aktivierte automatische Funktion anbieten. `beginInlineSuggestion(onCancel)` erfasst auf dem EDT das beschreibbare Dokument und die Cursorposition, die Berechnung läuft im Hintergrund, `showInlineSuggestion(request, insertion)` zeigt den Vorschlag auf dem EDT. Der Abbruch-Callback kann einen Grund ohne Quelltext liefern. Frame überträgt keinen Quelltext und fügt nichts automatisch ein. **Tab** oder **Ctrl+Alt+Enter** übernimmt nur einen sichtbaren, gültigen Ghost-Text als rückgängig machbaren Edit; **Escape** verwirft ihn. Explizite normale Completion und Snippets haben Vorrang; ohne sichtbaren gültigen Vorschlag bleibt Tab unverändert.

```java
context.registerCommand("suggest", "Code vorschlagen", () ->
    context.beginInlineSuggestion(reason -> {}).ifPresent(request ->
        context.showInlineSuggestion(request, " // Beispielvorschlag")));
```

Registriere `onInlineSuggestionTrigger(Runnable)` oder `onInlineSuggestionTriggerRetry(BooleanSupplier)` während der Aktivierung. Der Callback nach einer Tipp-Pause wird ohne Quelltext aufgerufen. Bei der Retry-Variante bedeutet false einen kurzen erneuten Versuch am unveränderten Cursor (z.B. bei laufendem Abbruch oder Rate-Limit); true verbraucht oder überspringt den Trigger. Frame beendet die Wiederholung bei geänderter Revision, Fokus oder Cursor beziehungsweise nach einer begrenzten Frist. Externe Anbieter müssen vor jeder automatischen Übertragung eine ausdrückliche informierte Zustimmung haben: Ziel/Account, begrenzter Textausschnitt und Verbrauch erläutern, sensible Inhalte herausfiltern und eine unabhängige Abschaltmöglichkeit anbieten. Ein Snapshot ist keine Erlaubnis zum Hochladen. Deaktivieren, Abbruch, Projekt- oder Cursorwechsel machen alte Ergebnisse ungültig. Ergebnisse über `runOnUiThread` zurückgeben; `cancelInlineSuggestion` bricht den Request ab.

`activeSelection()` und `activeProfileName()` liefern auf dem EDT eine unveränderliche Auswahl und das aktuelle Profil. Der Datenspeicher bleibt profilübergreifend; Histories und Einstellungen müssen selbst passend abgegrenzt werden. Optionale neue Funktionen auf älteren Hosts absichern, oder in der späteren 1.0.5-Release-JAR die passende Mindestversion deklarieren. Details: [API-Referenz](EXTENSION-API.md).
## 8. Programmiersprachen, eigene Syntax und Themes

Frame 1.0.5 bietet `registerSyntax(String yaml)` für die automatische Registrierung eigener Syntax beim Aktivieren einer Extension. Dieselbe Sprach-YAML kann auch manuell verwendet werden. Lege diese im Ordner `languages/` der Konfiguration ab (View > Show Configuration Folder, danach Back to Project). Beispiel `example.yml`:

```yaml
name: Example
extensions: [example, exm]
keywords: [define, import, return]
comments:
  line: "//"
strings: ['"', "'"]
rules:
  number: '\b\d+\b'
  annotation: '@\w+'
```

Lege die YAML als Ressource in deiner Extension ab und registriere sie automatisch in `activate()`:

```java
try (var in = getClass().getResourceAsStream("/languages/example.yml")) {
    if (in == null) throw new java.io.IOException("Missing syntax resource");
    context.registerSyntax(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
}
```

Verwende konkrete, eindeutige Dateiendungen ohne Punkt, Wildcard oder Pfad. Explizite lokale Benutzer-YAML haben Vorrang; danach gelten aktive JARs in lexikografischer Dateinamen-Reihenfolge, dann die eingebaute Syntax und der generische Fallback. Doppelte Zuordnungen innerhalb einer JAR werden abgelehnt. Die Registrierung bleibt im Arbeitsspeicher, aktualisiert auch bereits geöffnete Tabs ohne Inhaltsverlust und wird beim Deaktivieren, Profilwechsel oder Deinstallieren automatisch entfernt. Die Benutzer-YAML bleibt unverändert. Siehe die vollständige API-Referenz und das lauffähige [Hello-Extension-Beispiel](../examples/hello-extension/README.md).

Der API-Sprach-ID entspricht dem erkannten Sprachnamen in Kleinbuchstaben (hier example). YAML erlaubt Schlüsselwörter, Zeilenkommentar- und Zeichenkettenbegrenzer sowie geordnete Regex-Tokenregeln; das ist keine freie TextMate-Grammatik oder beliebige Parser-Injektion. Lade die Konfiguration bei manuellen YAML-Änderungen neu; Extension-Registrierungen aktualisieren geöffnete Tabs automatisch. Teste echte Beispiele. Syntax-Highlighting und Code-Folding sind Editorfunktionen; ein neu registrierter LSP erzeugt allein noch keine Syntax-Grammatik. Verwende die tatsächliche erkannte Sprach-ID und die vorhandenen Aliasse.

### Language Server Protocol (LSP)

```java
context.registerLanguageServer("example",
    java.util.List.of("example-lsp", "--stdio"));
```

Der ausführbare Server muss verfügbar oder vom Benutzer konfiguriert sein. Explizite Benutzerkonfiguration hat Vorrang. Für npm-basierte Sprachserver:

```java
context.registerNpmLanguageServer("python",
    java.util.List.of("pyright-langserver", "--stdio"),
    java.util.List.of("pyright@1.1.414"));
```

Node/npm ist Voraussetzung. Vertrauenswürdige, aktivierte Adapter können bei aktivierten automatischen Server-Updates Frame-lokale Pakete vorbereiten. Frame übernimmt Dokument-Anbindung, JSON-RPC, Workspace-Änderungen/Indexierungshinweise und Prozesslebenszyklus. `openLanguageExtensions(language)` öffnet die Sprachserver-Verwaltung. Completion, Diagnostik, Symbole, Navigation, Rename, Code Actions/Quick Fixes, Hover-Dokumentation und Formatierung hängen von den tatsächlichen Fähigkeiten des Servers ab. Eine öffentliche API zum Austausch des LSP-Clients oder Einschleusen beliebiger LSP-Middleware gibt es nicht.

Ein nativer Sprachserver kann mit plattformspezifischen, SHA-256-geprüften Artefakten registriert werden:

```java
// Nur Platzhalter — echte Upstream-URL und echte SHA-256 einsetzen.
var artifacts = java.util.List.of(new ExtensionContext.ManagedArtifact(
    "linux", "x64", "https://example.invalid/example-lsp.tar.gz",
    "<echte 64-stellige hexadezimale SHA-256>", "bin/example-lsp"));
context.registerManagedLanguageServer("example",
    java.util.List.of("example-lsp", "--stdio"), artifacts);
```

Verwende HTTPS, eine echte Prüfsumme und einen paketrelativen ausführbaren Pfad. Betriebssysteme: windows/linux/macos; Architekturen: x64/arm64/any. Unterstützt werden ZIP, tar.gz, tar.xz, gzip und rohe ausführbare Dateien. Deklariere nur tatsächlich passende Upstream-Artefakte. Verwende nie absichtlich ein unpassendes Plattformpaket. Für nicht unterstützte Systeme bzw. fehlende Voraussetzungen gib einen klaren manuellen Lösungsweg an.

### Eigene Themes

Füge eine vollständige Frame-YAML als Ressource in deine Extension ein und registriere sie über `registerTheme(String yaml)`, z. B. indem du `/themes/MyTheme.yml` beim Aktivieren als UTF-8 einliest. Die vollständigen Farbfelder, Syntax-Kategorien, Fonts und Komponenten-Einstellungen stehen im Repository unter `docs/THEME-REFERENCE.md` und `src/main/resources/themes/ShadesOfPurple.yml`. Verwende einen eigenen Theme-Namen und RGB-Werte in Anführungszeichen, z. B. '#B362FF'. Importierte Themes werden im Konfigurationsordner erhalten und können unabhängig vom aktuellen Aktivierungsstatus der Extension verfügbar bleiben. Die Theme-API erlaubt weder beliebiges CSS noch den Austausch interner Frame-Komponenten.

## 9. Eigene Formatter und verwaltete Werkzeuge

Ein Formatter nimmt unveränderlichen Quelltext und Tabbreite entgegen und liefert formatierten Text im Hintergrund zurück (oder meldet Fehler per Exception). Registriere eine Sprache und einen Anzeigenamen:

```java
context.registerFormatter("example", "Example formatter", (source, tabWidth) -> {
    // Durch eine echte grammatikbewusste Formatierungs-Engine ersetzen.
    return source;
});
```

Dieser minimale Platzhalter verändert absichtlich keinen Code. Ein realer Formatter soll Semantik, Kommentare, Unicode und nötige Zeilenumbrüche erhalten und Fehler melden, statt teilweise formatierten oder beschädigten Code zurückzugeben. Der Editor übernimmt das Anwenden des Ergebnisses im Formatierungsablauf. Greife im Formatter-Callback nicht direkt auf UI oder Editor-Puffer zu.

Externe Formatter oder CLI-Werkzeuge kannst du mit verwalteten Artefakten und Provisionern vorbereiten:

```java
context.registerProvisioner("prepare-tool", "Prepare Example tool", () -> {
    context.installManagedTool("tool", artifacts);
});
context.registerCommand("prepare", "Prepare Example tool",
    () -> context.requestProvisioning("prepare-tool"));
```

`installManagedTool(id,List<ManagedArtifact>)` läuft nur auf dem Worker-Thread und liefert den geprüften installierten Pfad. `availableManagedTool` sucht eine vorhandene verifizierte Installation, ohne herunterzuladen. Provisioner registrierst du während activate(); sie laufen idempotent im Hintergrund bei aktiviertem automatischem Update von Sprachservern. requestProvisioning erlaubt bewusstes Ausführen/Wiederholen über einen Befehl, unabhängig von dieser Automatik. Fehler werden in Notifications angezeigt. Verwende Frame-lokale, Extension-eigene Ordner, statt systemweite PATH-Einstellungen, globale Maven/npm/pip-Pakete oder Systemkonfigurationen zu verändern. Berücksichtige Abbrüche und ändere im Provisioner keine Swing-UI.

## 10. Eigene Build-, Run- und Debug-Funktionen mit Diagnostik

ProjectRunner erstellt im Hintergrund einen unveränderlichen Befehlsplan. Der Host führt die Prozesse aus. Registriere ausschließlich Modi, die wirklich implementiert sind:

```java
import ch.framedev.extensions.ProjectRunner;
import java.util.*;

context.registerProjectRunner("lua", "Lua script",
    EnumSet.of(ProjectRunner.Mode.RUN, ProjectRunner.Mode.BUILD),
    (request, tools) -> {
        if (tools.cancelled()) throw new InterruptedException();
        var args = new ArrayList<String>();
        boolean build = request.mode() == ProjectRunner.Mode.BUILD;
        args.add(tools.executable(build ? "luac" : "lua").toString());
        if (build) args.add("-p");
        args.add(request.source().toString());
        if (!build) args.addAll(request.arguments());
        return new ProjectRunner.Plan(List.of(
            new ProjectRunner.Command(request.runDirectory(request.source().getParent()),
                args, request.environment())));
    });
```

Request enthält mode, projectDirectory, gespeicherten Quellpfad, language, das konfigurierte target, Argumentliste, Umgebungsvariablen und optional workingDirectory. Command(directory, arguments, environment) ist ein unveränderlicher Befehls-Argumentvektor. Plan enthält 1–32 aufeinanderfolgende Befehle; bei einem Fehlercode werden nachfolgende Befehle nicht ausgeführt. Der Host verwaltet Prozessstart, Terminal-Ausgabe und Stop. Starte in prepare() keine eigenen unkontrollierten Prozesse. Tools enthält executable(name), pythonInterpreter(project,source), cancelled() und provision(id,artifacts) zur expliziten SHA-256-geprüften Vorbereitung eines Werkzeugs beim Start. Verwende geprüfte Arbeitsordner und einzelne Argumente statt freier Shell-Zeichenketten.

Modi: RUN, BUILD, DEBUG. Registriere DEBUG nur, wenn tatsächlich ein Debugger gestartet wird. Der eingebaute grafische Java-JDI-Debugger ist eine separate Frame-Funktion. Externe CLI-Debugger können beispielsweise pdb, GDB, LLDB oder NetCoreDbg sein, sofern vorhanden. Die öffentliche Runner-API ist kein vollständiger Debug Adapter Protocol Host und besitzt keine allgemeine grafische Breakpoint-/Variablen-Schnittstelle. Stop bricht wartende Vorbereitung ab und beendet vom Host verwaltete Prozessbäume; prüfe tools.cancelled regelmäßig.

### Projekttypen und Run-Konfigurationsvorlagen

Implementiere optional descriptor() in einer konkreten ProjectRunner-Klasse:

```java
@Override public Descriptor descriptor() {
    return new Descriptor(
        List.of(new ProjectType("lua-project", "Lua project", List.of("*.lua", "*.rockspec"))),
        List.of(new ConfigTemplate("run-script", "Run example", "",
            List.of("hello"), Map.of(), ".")));
}
```

ProjectType-Marker sind Dateinamen/einfache Globs im Projektstamm und dienen als Hinweis, nicht als beliebig rekursive Suche. ConfigTemplate(id,title,target,arguments,environment,directory) liefert auswählbare Vorgaben, führt aber nichts automatisch aus und überschreibt keine bestehenden Profile ohne Benutzerauswahl. Die Benutzerkonfiguration hat Vorrang. descriptor() ist standardmäßig leer; ältere funktionale Runner aus 1.0.2 bleiben kompatibel.

### Runner-Events und Compiler-Diagnostik

```java
@Override public List<Diagnostic> onEvent(Event event) {
    if (event.phase() != Phase.OUTPUT) return List.of();
    // Nur eindeutig erkennbare Compiler-Meldungen analysieren.
    return List.of();
}
```

Event(request,phase,text,exitCode) unterstützt PREPARING, STARTED, OUTPUT, STOP_REQUESTED, FINISHED, CANCELLED, FAILED. exitCode ist optional (null, solange bzw. wenn kein Wert verfügbar ist). Output kann zusammengeführte dekodierte PTY-Zeilen bzw. begrenzte Textabschnitte enthalten; bei hoher Last dürfen zusätzliche Ausgabeereignisse verworfen werden, damit ein langsamer Listener nicht das Terminal blockiert. Das Terminal bleibt die maßgebliche Ausgabe. Der Listener läuft außerhalb des EDT. Liefere nur echte erkannte Diagnostic(file,line,column,severity,message) mit einbasierter Zeile/Spalte und INFO/WARNING/ERROR. Relative Dateipfade werden unter dem Projektstamm aufgelöst. Das getestete Lua-Beispiel analysiert konkrete luac-Compiler-Fehler.

## 11. Vollständige Beispiele und Tests

Im Repository:
- `examples/hello-extension` (1.2.0): Befehle/Positionen, Themes, Legacy-Einstellungs-Panel, Console mit Eingabe und Cleanup, typisierter Schalter für Datei-Ereignisse, Menügruppe/Icon.
- `examples/runner-extension` (1.1.0): Lua Run-/Build-Pläne, Projekterkennung, Konfigurationsvorlage und Compiler-Diagnostik.
- `extensions/`: offizielle Sprachadapter, Formatter und Assistenten. Deren Quellcode zeigt konkrete Implementierungen ihrer Fähigkeiten, nicht automatisch Zugang zu privaten Editor-Interna.
- `docs/EXTENSION-API.md`, `EXTENSION-QUICKSTART.md`, `EXTENSION-RECIPES.md`, `RUNNER-API.md` und `THEME-REFERENCE.md`.

Installiere zuerst das passende Hauptartefakt mit Maven und baue jedes eigenständige Beispiel mit `mvn clean test package`. Für einen echten Lua-Interpreter-Test installiere vertrauenswürdiges lua und luac, stelle PATH bereit und führe `mvn -Dframe.example.lua.integration=true test` aus. Die JUnit-Schnittstellentests verwenden einen TestContext, keine echte Sandbox.

Manuelle Abnahme mit einem Wegwerf-Projekt: Installation/Aktivierung, jeden Befehl testen, Docking und zwei Profile ausprobieren, ungespeicherte/unbenannte/schreibgeschützte Dokumente prüfen, ungültige Einstellungen und fehlende Werkzeuge behandeln, Stop und Compiler-Fehler prüfen, deaktivieren/erneut aktivieren, inkompatible Updates ablehnen und gespeicherte Einstellungen kontrollieren. Teste auf den vorgesehenen Betriebssystemen/Architekturen. Experimentiere zunächst nicht mit produktiven Dateien. Gib die Lizenz deiner Extension und erforderliche Drittlizenzen an.

## 12. Bewusste Grenzen

Die öffentliche API unterstützt die oben beschriebenen Beiträge. Nicht Teil des Vertrages sind beliebiger Zugriff auf private Editor-Klassen, eine offene Marketplace-Publishing-API, VS-Code-Kompatibilität, beliebige Syntax-Grammatik-Injektion, Austausch des LSP-Clients, unbegrenzte private Workbench-Manipulation oder ein neues grafisches Debugger-Protokoll. Eingebaute Funktionen wie Refactoring, Completion, Git, Suche, Formatierung und Java-Debugging sind nicht automatisch eigene Registrierungs-APIs, nur weil sie im Editor verfügbar sind. Wo etwas fehlt, sollte dafür eine dokumentierte und getestete öffentliche Host-Schnittstelle ergänzt werden.

Vertrauenswürdiger Java-Code kann technisch weitreichende Systemoperationen ausführen. Das ist keine Sicherheitsfreigabe innerhalb einer Sandbox und keine Garantie für stabilen Zugriff auf die internen Klassen des Editors.

## Anhang: Eigene sprachabhängige Formatierungsstile

Ja: Eine Extension kann einen benannten Formatter für eine bestimmte erkannte Programmiersprache registrieren. Verschiedene Stile oder Regeln können als separate Formatter angeboten werden; der Benutzer wählt unter **Code > Format document with...**. **Code > Format document** verwendet den verfügbaren Formatter beziehungsweise bietet bei mehreren eine Auswahl an. Die Eingaben eines Formatter-Callbacks sind der aktuelle Quelltext und die konfigurierte tabWidth. Der Callback gibt einen neuen Text zurück und bearbeitet weder den Editor noch den Datenträger direkt.

Das Beispiel implementiert die Einrückung einer absichtlich einfachen zeilenorientierten Beispielsprache. Ihre alleinstehenden Zeilen `begin` und `end` bilden Blöcke; führende Leerzeichen sind dort nicht semantisch relevant. Es prüft die Verschachtelung, verwendet tabWidth für die Einrückung mit Leerzeichen, erhält den restlichen Zeileninhalt und weist ungültige Eingaben zurück. Es ist kein allgemeiner Java-/XML-/Python-Formatter. Für eine echte Programmiersprache ist eine syntaxbewusste Implementierung beziehungsweise ein spezialisiertes Werkzeug wie rustfmt oder StyLua nötig.

```java
context.registerFormatter("example", "Example block indentation", (source, tabWidth) -> {
    if (tabWidth < 1 || tabWidth > 16) {
        throw new IllegalArgumentException("Invalid tab width");
    }
    if (source.indexOf('\r') >= 0 && !source.contains("\r\n")) {
        throw new IllegalArgumentException("Unsupported line endings");
    }
    String newline = source.contains("\r\n") ? "\r\n" : "\n";
    var result = new java.util.ArrayList<String>();
    int depth = 0;
    for (String line : source.split("\\r?\\n", -1)) {
        String content = line.stripLeading();
        if (content.equals("end")) {
            if (depth == 0) throw new IllegalArgumentException("Unexpected end");
            depth--;
        }
        result.add(content.isEmpty() ? "" : " ".repeat(depth * tabWidth) + content);
        if (content.equals("begin") && ++depth > 100) {
            throw new IllegalArgumentException("Block nesting is too deep");
        }
    }
    if (depth != 0) throw new IllegalArgumentException("Unclosed block");
    return String.join(newline, result);
});
```

Teste mit JUnit gültige Verschachtelung, leere Dateien, ungültig abgeschlossene Blöcke und mehrfaches Formatieren (Idempotenz). Wähle den Formatter anschließend im Editor. Echte Sprachen brauchen grammatikbewusste Formatierungsregeln, die Zeichenketten, Kommentare, signifikante Einrückungen und Daten-Semantik schützen. Wirf bei Fehlern eine Exception, statt zu raten oder nur teilweise formatierten Code zurückzugeben. Der Callback bleibt eine begrenzte reine Texttransformation im Hintergrund, ohne UI- oder Dateisystem-Seiteneffekte. Frame übernimmt die Anwendung des zurückgegebenen Ergebnisses im Editor-Puffer.

## Ergänzung: Werkzeugfenster beim ausdrücklichen Aktivieren

"context.onExplicitEnable(Runnable action)" registriert während der Aktivierung einen Callback. Er läuft auf dem EDT erst nach erfolgreichem ausdrücklichem Aktivieren durch den Benutzer. Damit lässt sich z. B. das eigene Chat-Panel automatisch rechts öffnen. Beim normalen Programmstart, Profilwechsel oder Update wird der Callback nicht ausgeführt. Vorhandene Docking-Einstellungen bleiben gültig; das Öffnen eines Panels darf keine automatische Anmeldung oder Übertragung von Projektdaten auslösen.

## Ergänzung: Überprüfung mehrerer KI-Änderungen

Frame Editor 1.0.3 bietet eine gemeinsame sichere Transaktion für Codex und Copilot: Vorschläge werden im isolierten Projektstand erzeugt und erst über Apply selected auf ausdrücklich ausgewählte Dateien angewandt. Der Diff pro Datei, Select all, Clear selection, Discard proposal und erneutes Öffnen eines ausstehenden Reviews sorgen für Übersicht. Ungültige, nachträglich geänderte oder ungespeicherte Zielinhalte werden nicht überschrieben. Die Chat-Panels liegen standardmässig rechts; der Zugang bleibt über die Activity Bar und Extension Actions. Benutzerbestätigte zusätzliche Codex-Berechtigungen sind auf den verifizierten Einzelfall oder den aktuellen Turn begrenzt; es gibt keinen unbeschränkten Fallback.

## Formatierte Benachrichtigungen (1.0.3)

Extensions können mit `context.notifyRich(...)` eigene Titel, Fehler- und Statusmeldungen, Markdown oder lokal formatiertes HTML ausgeben. Toast und Benachrichtigungsverlauf verwenden dieselbe native Darstellung. Beispiel:

```java
context.notifyRich("Build fehlgeschlagen",
    NotificationContent.markdown("**Fehler:** Bitte prüfe die Build-Ausgabe."),
    true, "Ausgabe öffnen", () -> openOutput());
```

`NotificationContent.html(...)` unterstützt eine begrenzte Auswahl lokaler HTML- und CSS-Textformatierungen (z.B. Farbe, Schriftgewicht und Hintergrundfarbe). Skripte, externe Ressourcen und automatisch ausgeführte Links sind ausgeschlossen. Die bestehende Klartext-API bleibt kompatibel.


`activeSelection()` (1.0.5) liefert auf dem EDT einen unveränderlichen Dokumentsnapshot mit einem nichtleeren UTF-16-Auswahlbereich. `selectedText()` gibt den ausgewählten Text zurück. Die API erteilt keine automatische Berechtigung zum Übertragen oder Verändern der Daten.
