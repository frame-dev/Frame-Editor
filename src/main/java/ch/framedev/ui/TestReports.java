package ch.framedev.ui;

import static ch.framedev.ui.TestDiscovery.*;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;

/** Read only fresh XML reports; never infer success solely from a zero exit code. */
final class TestReports {
    record Stamp(long modified, long size, Object key) {}
    static Map<Path, Stamp> snapshot(Invocation invocation) {
        var result = new HashMap<Path, Stamp>();
        if (invocation.report() != null) {
            stamp(invocation.report(), result);
            return result;
        }
        Path directory = invocation.group().module().resolve(invocation.group().kind() == Kind.MAVEN
                ? "target/surefire-reports" : "build/test-results/test");
        if (!Files.isDirectory(directory)) return result;
        try (var files = Files.list(directory)) {
            files.filter(p -> p.getFileName().toString().startsWith("TEST-") && p.toString().endsWith(".xml"))
                    .forEach(p -> stamp(p, result));
        } catch (IOException ignored) {}
        return result;
    }

    private static void stamp(Path file, Map<Path, Stamp> stamps) {
        try {
            var attrs = Files.readAttributes(file, BasicFileAttributes.class);
            if (attrs.isRegularFile() && attrs.size() <= 20_000_000)
                stamps.put(file, new Stamp(attrs.lastModifiedTime().toMillis(), attrs.size(), attrs.fileKey()));
        } catch (IOException ignored) {}
    }

    static Map<Case, Result> parseReports(List<Case> cases, List<Path> files, int exit) {
        var out = new LinkedHashMap<Case, Result>();
        for (Path file : files) {
            try {
                var factory = DocumentBuilderFactory.newInstance();
                factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
                factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
                factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
                factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
                factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
                var builder = factory.newDocumentBuilder();
                builder.setErrorHandler(new org.xml.sax.helpers.DefaultHandler());
                var document = builder.parse(file.toFile());
                var tests = document.getElementsByTagName("testcase");
                for (int i = 0; i < tests.getLength(); i++) {
                    var test = (org.w3c.dom.Element) tests.item(i);
                    String classname = test.getAttribute("classname"), name = test.getAttribute("name");
                    for (Case c : cases) if (matches(c, classname, name)) {
                        var failure = test.getElementsByTagName("failure");
                        var error = test.getElementsByTagName("error");
                        var skipped = test.getElementsByTagName("skipped");
                        State state = failure.getLength() > 0 || error.getLength() > 0 ? State.FAILED
                                : skipped.getLength() > 0 ? State.SKIPPED : State.PASSED;
                        Result previous = out.get(c);
                        if (previous == null || rank(state) > rank(previous.state())) {
                            var issue = failure.getLength() > 0 ? failure.item(0) :
                                    error.getLength() > 0 ? error.item(0) :
                                    skipped.getLength() > 0 ? skipped.item(0) : null;
                            String detail = name;
                            if (issue instanceof org.w3c.dom.Element element) {
                                String message = element.getAttribute("message");
                                if (message.isBlank()) message = element.getTextContent().strip();
                                if (message.length() > 500) message = message.substring(0, 500) + "...";
                                if (!message.isBlank()) detail += ": " + message;
                            }
                            out.put(c, new Result(state, detail));
                        }
                    }
                }
            } catch (Exception ignored) { /* malformed XML is not evidence of success */ }
        }
        for (Case c : cases) out.putIfAbsent(c, new Result(exit == 0 ? State.UNREPORTED : State.FAILED,
                exit == 0 ? "No fresh matching XML report (custom report path or no tests)" : "Runner exited " + exit));
        return out;
    }

    private static boolean matches(Case c, String classname, String method) {
        if (!(method.equals(c.method()) || method.startsWith(c.method() + "(") || method.startsWith(c.method() + "["))) return false;
        if (c.kind() != Kind.PYTEST) return classname.equals(c.owner());
        String expected = c.owner().replace(".py", "").replace('/', '.').replace("::", ".");
        return classname.equals(expected) || classname.endsWith("." + expected);
    }

    private static int rank(State state) { return switch (state) {
        case FAILED -> 3; case PASSED -> 2; case SKIPPED -> 1; default -> 0;
    }; }
}
