package ch.framedev.ui;

import static ch.framedev.ui.TestDiscovery.*;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.*;

/** Read only isolated, fresh XML reports; never infer success solely from a zero exit code. */
final class TestReports {
    private static final long MAX_REPORT=20_000_000;
    private static final int MAX_TRACE=16_000;
    record Stamp(FileTime modified, long size, Object key) {}
    static Map<Path, Stamp> snapshot(Invocation invocation) {
        var result = new HashMap<Path, Stamp>();
        if (invocation.group().kind() == Kind.PYTEST) {
            stamp(invocation.report(), result);
            return result;
        }
        Path directory = invocation.group().kind() == Kind.MAVEN
                ? invocation.group().module().resolve("target/surefire-reports") : invocation.report();
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) return result;
        // Maven uses Surefire's unique report suffix. Gradle uses a fresh per-invocation
        // output directory with one subdirectory per Test task. An unrelated report cannot match.
        try (var files = Files.walk(directory, invocation.group().kind() == Kind.MAVEN ? 1 : 3)) {
            files.filter(p -> p.getFileName().toString().startsWith("TEST-")
                            && p.getFileName().toString().endsWith(invocation.group().kind() == Kind.MAVEN
                            ? "-" + invocation.suffix() + ".xml" : ".xml"))
                    .forEach(p -> stamp(p, result));
        } catch (IOException ignored) {}
        return result;
    }

    private static void stamp(Path file, Map<Path, Stamp> stamps) {
        try {
            var attrs = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (attrs.isRegularFile() && attrs.size() <= MAX_REPORT)
                stamps.put(file, new Stamp(attrs.lastModifiedTime(), attrs.size(), attrs.fileKey()));
        } catch (IOException ignored) {}
    }

    static Map<Case, Result> parseReports(List<Case> cases, List<Path> files, int exit) {
        return parseReports(cases, files, exit, "");
    }

    static Map<Case, Result> parseReports(List<Case> cases, List<Path> files, int exit, String suffix) {
        var out = new LinkedHashMap<Case, Result>();
        for (Path file : files) {
            try {
                var attrs = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                if (!attrs.isRegularFile() || attrs.size() > MAX_REPORT) continue;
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
                    String classname = withoutSuffix(test.getAttribute("classname"), suffix), name = test.getAttribute("name");
                    for (Case c : cases) if (matches(c, classname, name)) {
                        var failure = test.getElementsByTagName("failure");
                        var error = test.getElementsByTagName("error");
                        var skipped = test.getElementsByTagName("skipped");
                        State state = failure.getLength() > 0 || error.getLength() > 0 ? State.FAILED
                                : skipped.getLength() > 0 ? State.SKIPPED : State.PASSED;
                        var issue = failure.getLength() > 0 ? failure.item(0) :
                                error.getLength() > 0 ? error.item(0) :
                                skipped.getLength() > 0 ? skipped.item(0) : null;
                        String detail = name, trace = "";
                        if (issue instanceof org.w3c.dom.Element element) {
                            String message = element.getAttribute("message");
                            trace = element.getTextContent().strip();
                            if (message.isBlank()) message = trace;
                            if (!message.isBlank()) detail += ": " + bounded(message, 500);
                        }
                        var previous = out.get(c);
                        long duration = duration(test.getAttribute("time"));
                        if (previous != null) {
                            if (!previous.hasDuration() || duration < 0) duration = -1;
                            else duration = previous.durationMillis() > Long.MAX_VALUE-duration ? -1 : previous.durationMillis()+duration;
                            if (rank(previous.state()) >= rank(state)) {
                                state = previous.state();
                                detail = previous.detail();
                            }
                            if (!previous.trace().isBlank())
                                trace = previous.trace() + (trace.isBlank() ? "" : "\n\n" + name + ":\n" + trace);
                        }
                        out.put(c, new Result(state, detail, duration, bounded(trace,MAX_TRACE),
                                previous == null ? 1 : previous.executions()+1));
                    }
                }
            } catch (Exception ignored) { /* malformed XML is not evidence of success */ }
        }
        for (Case c : cases) out.putIfAbsent(c, new Result(exit == 0 ? State.UNREPORTED : State.ERROR,
                exit == 0 ? "No fresh matching XML report (custom report path or no tests)"
                        : "Runner exited " + exit + " without a fresh matching report; test outcome unknown"));
        return out;
    }

    private static String bounded(String value, int max) {
        return value.length() <= max ? value : value.substring(0,max) + "\n... (truncated)";
    }

    private static long duration(String value) {
        try {
            double seconds=Double.parseDouble(value);
            return Double.isFinite(seconds) && seconds >= 0 && seconds <= Long.MAX_VALUE/1000.0
                    ? Math.round(seconds*1000) : -1;
        } catch (NumberFormatException ignored) { return -1; }
    }

    // Surefire adds the configured suffix to classname as well as its report filename.
    private static String withoutSuffix(String name, String suffix) {
        if (suffix.isBlank()) return name;
        for (String tail : List.of("(" + suffix + ")", "-" + suffix))
            if (name.endsWith(tail)) return name.substring(0,name.length()-tail.length()).stripTrailing();
        return name;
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
