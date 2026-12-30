package ch.framedev.ui;

import static org.junit.jupiter.api.Assertions.*;
import static ch.framedev.ui.TestDiscovery.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import java.util.*;

class TestExplorerTest {
    @TempDir Path root;

    private Path write(String relative, String contents) throws Exception {
        Path path = root.resolve(relative);
        Files.createDirectories(path.getParent());
        Files.writeString(path, contents);
        return path;
    }

    @Test void discoverAndPlanRealSelectors() throws Exception {
        write("java-maven/pom.xml", "<project/>");
        Path java = write("java-maven/src/test/java/demo/Example.java", """
                package demo;
                class Example {
                    // @Test void fake() {}
                    String source = "@Test void notATest() {}";
                    @org.junit.jupiter.api.Test
                    void pass() {}
                    @ParameterizedTest(name = "{0}")
                    @ValueSource(strings = {"a", "b"})
                    void parameterized(String value) {}
                    @Test void fail() {}
                    void helper() {}
                }
                class Other { @Test void another() {} }
                """);
        write("java-maven/target/generated-test-sources/src/test/java/Ignore.java",
                "class Ignore { @Test void ignore(){} }");
        write("java-gradle/build.gradle.kts", "plugins { java }");
        write("java-gradle/src/test/java/demo/GradleTest.java",
                "package demo; class GradleTest { @Test void check(){} }");
        write("py/pyproject.toml", "[tool.pytest.ini_options]\n");
        write("py/test_helpers.py", """
                def test_function():
                    def test_nested():
                        pass
                class TestHelpers:
                    def test_in_class(self):
                        pass
                def unrelated():
                    pass
                async def test_async():
                    pass
                # def test_false():
                """);
        write("py/.venv/lib/test_ignored.py", "def test_ignored(): pass");
        List<Case> tests = TestDiscovery.discover(root);
        assertEquals(8, tests.size(), tests.toString());
        assertEquals(List.of("pass", "parameterized", "fail", "another"), tests.stream()
                .filter(c -> c.file().equals(java)).map(Case::method).toList());
        assertEquals(6, tests.stream().filter(c -> c.method().equals("pass")).findFirst().orElseThrow().line());
        var planned = TestDiscovery.plan(root, tests, root.resolve("reports"));
        assertEquals(3, planned.size());
        var maven = planned.stream().filter(i -> i.group().kind() == Kind.MAVEN).findFirst().orElseThrow();
        assertEquals(root.resolve("java-maven"), maven.group().module());
        assertTrue(maven.arguments().contains("-Dtest=demo.Example#pass,demo.Example#parameterized,demo.Example#fail,demo.Other#another"));
        var gradle = planned.stream().filter(i -> i.group().kind() == Kind.GRADLE).findFirst().orElseThrow();
        assertTrue(gradle.arguments().contains("demo.GradleTest.check"));
        var python = planned.stream().filter(i -> i.group().kind() == Kind.PYTEST).findFirst().orElseThrow();
        assertTrue(python.arguments().contains("test_helpers.py::TestHelpers::test_in_class"));
        assertTrue(python.arguments().contains("test_helpers.py::test_async"));
        assertTrue(python.arguments().contains("test_helpers.py::test_function"));
        assertEquals(1, TestDiscovery.plan(root, List.of(tests.getFirst()), root).getFirst().tests().size());
    }

    @Test void reportsUseRealResultAndDoNotInventPasses() throws Exception {
        var cases = List.of(new Case(Kind.MAVEN, root, root.resolve("T.java"), 1, "demo.T", "works", "demo.T#works"),
                new Case(Kind.MAVEN, root, root.resolve("T.java"), 2, "demo.T", "mixed", "demo.T#mixed"),
                new Case(Kind.MAVEN, root, root.resolve("T.java"), 3, "demo.T", "skips", "demo.T#skips"),
                new Case(Kind.MAVEN, root, root.resolve("T.java"), 4, "demo.T", "missing", "demo.T#missing"));
        Path report = write("target/surefire-reports/TEST-demo.T.xml", """
                <testsuite tests="4">
                    <testcase classname="demo.T" name="works"/>
                    <testcase classname="demo.T" name="mixed(int)[1]"/>
                    <testcase classname="demo.T" name="mixed(int)[2]"><failure message="expected 1 but was 2"/></testcase>
                    <testcase classname="demo.T" name="skips"><skipped/></testcase>
                </testsuite>
                """);
        var outcome = TestReports.parseReports(cases, List.of(report), 0);
        assertEquals(State.PASSED, outcome.get(cases.get(0)).state());
        assertEquals(State.FAILED, outcome.get(cases.get(1)).state());
        assertTrue(outcome.get(cases.get(1)).detail().contains("expected 1 but was 2"));
        assertEquals(State.SKIPPED, outcome.get(cases.get(2)).state());
        assertEquals(State.UNREPORTED, outcome.get(cases.get(3)).state());
        assertEquals(State.FAILED, TestReports.parseReports(cases, List.of(), 1).get(cases.get(0)).state());
        Path wrong = write("bad.xml", "<!DOCTYPE testsuite [<!ENTITY x SYSTEM 'file:///not-a-test'>]><testsuite>&x;</testsuite>");
        assertEquals(State.UNREPORTED, TestReports.parseReports(cases, List.of(wrong), 0).get(cases.get(0)).state());
    }

    @Test void pytestReportMatchesFunctionsAndClasses() throws Exception {
        Path file = root.resolve("tests/test_something.py");
        List<Case> cases = List.of(
                new Case(Kind.PYTEST, root, file, 1, "tests/test_something.py", "test_fn", "tests/test_something.py::test_fn"),
                new Case(Kind.PYTEST, root, file, 2, "tests/test_something.py::TestStuff", "test_fn",
                        "tests/test_something.py::TestStuff::test_fn"));
        Path xml = write("report.xml", """
                <testsuites><testsuite>
                    <testcase classname="tests.test_something" name="test_fn[1]"/>
                    <testcase classname="tests.test_something.TestStuff" name="test_fn"><failure message="oops"/></testcase>
                </testsuite></testsuites>
                """);
        var results = TestReports.parseReports(cases, List.of(xml), 1);
        assertEquals(State.PASSED, results.get(cases.get(0)).state());
        assertEquals(State.FAILED, results.get(cases.get(1)).state());
    }
}
