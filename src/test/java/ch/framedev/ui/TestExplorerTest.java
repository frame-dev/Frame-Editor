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

    @Test void externalRelevanceFiltersBuildOutputButIncludesSourceAndDependencies(){
        assertTrue(TestExplorer.relevantExternal(root,root.resolve("src/main/java/Example.java")));
        assertTrue(TestExplorer.relevantExternal(root,root.resolve("src/test/resources/binary.fixture")));
        assertTrue(TestExplorer.relevantExternal(root,root.resolve("pom.xml")));
        assertTrue(TestExplorer.relevantExternal(root,root.resolve("build.gradle.kts")));
        assertFalse(TestExplorer.relevantExternal(root,root.resolve("target/generated.java")));
        assertFalse(TestExplorer.relevantExternal(root,root.resolve("custom/TEST-demo.xml")));
        assertFalse(TestExplorer.relevantExternal(root,root.resolve("README.md")));
        assertFalse(TestExplorer.relevantExternal(root,root.resolve("test-started")));
        assertFalse(TestExplorer.relevantExternal(root,root.resolveSibling("elsewhere/Source.java")));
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
                    <testcase classname="demo.T" name="works" time="0.125"/>
                    <testcase classname="demo.T" name="mixed(int)[1]" time="0.025"/>
                    <testcase classname="demo.T" name="mixed(int)[2]" time="0.075"><failure message="expected 1 but was 2">at demo.T.mixed(T.java:12)</failure></testcase>
                    <testcase classname="demo.T" name="skips"><skipped/></testcase>
                </testsuite>
                """);
        var outcome = TestReports.parseReports(cases, List.of(report), 0);
        assertEquals(State.PASSED, outcome.get(cases.get(0)).state());
        assertEquals(125, outcome.get(cases.get(0)).durationMillis());
        assertEquals(State.FAILED, outcome.get(cases.get(1)).state());
        assertEquals(100, outcome.get(cases.get(1)).durationMillis());
        assertEquals(2, outcome.get(cases.get(1)).executions());
        assertTrue(outcome.get(cases.get(1)).trace().contains("T.java:12"));
        assertTrue(outcome.get(cases.get(1)).detail().contains("expected 1 but was 2"));
        assertEquals(State.SKIPPED, outcome.get(cases.get(2)).state());
        assertEquals(State.UNREPORTED, outcome.get(cases.get(3)).state());
        assertEquals(State.ERROR, TestReports.parseReports(cases, List.of(), 1).get(cases.get(0)).state());
        Path wrong = write("bad.xml", "<!DOCTYPE testsuite [<!ENTITY x SYSTEM 'file:///not-a-test'>]><testsuite>&x;</testsuite>");
        assertEquals(State.UNREPORTED, TestReports.parseReports(cases, List.of(wrong), 0).get(cases.get(0)).state());
    }

    @Test void freshReportPathsAreIsolatedAcrossInvocations() throws Exception {
        Path project=root.resolve("project");
        write("project/pom.xml","<project/>");
        Path source=write("project/src/test/java/demo/T.java","package demo; class T { @Test void testOne(){} }");
        var c=new Case(Kind.MAVEN,project,source,1,"demo.T","testOne","demo.T#testOne");
        var first=TestDiscovery.plan(root,List.of(c),root.resolve("reports")).getFirst();
        var second=TestDiscovery.plan(root,List.of(c),root.resolve("reports")).getFirst();
        assertNotEquals(first.suffix(),second.suffix());
        assertTrue(first.arguments().contains("-Dsurefire.reportNameSuffix="+first.suffix()));
        Path old=write("project/target/surefire-reports/TEST-demo.T.xml",
                "<testsuite><testcase classname=\"demo.T\" name=\"testOne\"/></testsuite>");
        Path current=write("project/target/surefire-reports/TEST-demo.T-"+first.suffix()+".xml",
                "<testsuite><testcase classname=\"demo.T("+first.suffix()+")\" name=\"testOne\" time=\"0.050\"/></testsuite>");
        assertEquals(Set.of(current),TestReports.snapshot(first).keySet());
        assertTrue(TestReports.snapshot(second).isEmpty(),"Second invocation must not consume first invocation's successful report");
        var actual=TestReports.parseReports(List.of(c),List.of(current),0,first.suffix()).get(c);
        assertEquals(State.PASSED,actual.state());
        assertEquals(50,actual.durationMillis());
        assertEquals(State.UNREPORTED,TestReports.parseReports(List.of(c),List.of(),0,second.suffix()).get(c).state());
        Path gradle=root.resolve("gradle");
        write("gradle/build.gradle","plugins { id 'java' }");
        var g=new Case(Kind.GRADLE,gradle,source,1,"demo.T","testOne","demo.T#testOne");
        var gradleRun=TestDiscovery.plan(root,List.of(g),root.resolve("reports")).getFirst();
        assertTrue(gradleRun.arguments().contains("--init-script"));
        assertTrue(gradleRun.report().startsWith(root.resolve("reports")));
        assertTrue(TestReports.snapshot(gradleRun).isEmpty());
        Path fresh=gradleRun.report().resolve("_test/TEST-demo.T.xml");Files.createDirectories(fresh.getParent());Files.writeString(fresh,"<testsuite/>");
        write("gradle/build/test-results/test/TEST-demo.T.xml","<testsuite/>");
        assertEquals(Set.of(fresh),TestReports.snapshot(gradleRun).keySet());
    }

    @Test void truncatedDiscoveryFailsClosed() throws Exception{
        Path deep=root;
        for(int i=0;i<30;i++)deep=deep.resolve("d"+i);
        Files.createDirectories(deep);
        Files.writeString(deep.resolve("test_example.py"),"def test_first(): pass");
        assertThrows(java.io.IOException.class,()->TestDiscovery.discover(root));
    }
    @Test void realGradleTestUsesIsolatedReports() throws Exception {
        try{ch.framedev.config.Runners.executable("gradle");}
        catch(java.io.IOException ex){org.junit.jupiter.api.Assumptions.assumeTrue(false,ex.getMessage());}
        Path project=root.resolve("gradle-fixture");
        write("gradle-fixture/settings.gradle","rootProject.name='explorer-fixture'");
        write("gradle-fixture/build.gradle","""
                plugins { id 'java' }
                repositories { mavenCentral() }
                dependencies {
                    testImplementation 'org.junit.jupiter:junit-jupiter:5.11.4'
                    testRuntimeOnly 'org.junit.platform:junit-platform-launcher:1.11.4'
                }
                test { useJUnitPlatform() }
                """);
        write("gradle-fixture/src/test/java/demo/ExampleTest.java","""
                package demo;
                import org.junit.jupiter.api.Test;
                import static org.junit.jupiter.api.Assertions.*;
                class ExampleTest {
                    @Test void passes(){assertTrue(true);}
                    @Test void fails(){assertEquals(1,2,"actual Gradle fixture failure");}
                }
                """);
        var tests=TestDiscovery.discover(project);
        assertEquals(2,tests.size());
        var invocation=TestDiscovery.plan(project,tests,root.resolve("reports")).getFirst();
        assertTrue(TestReports.snapshot(invocation).isEmpty());
        Path jdk=ch.framedev.config.JdkHomes.choose(8,ch.framedev.config.JdkHomes.gradleMaxJava(project),"FRAME_GRADLE_JAVA_HOME");
        var args=new ArrayList<>(invocation.arguments());
        if(jdk!=null&&args.getFirst().equals("java"))args.set(0,ch.framedev.config.JdkHomes.javaExecutable(jdk).toString());
        Path log=root.resolve("gradle.log");
        var builder=ch.framedev.config.Platform.process(args).directory(project.toFile()).redirectErrorStream(true).redirectOutput(log.toFile());
        if(jdk!=null)builder.environment().put("JAVA_HOME",jdk.toString());
        Process process=builder.start();
        try{
            assertTrue(process.waitFor(120,java.util.concurrent.TimeUnit.SECONDS),"Gradle fixture timed out");
            var reports=TestReports.snapshot(invocation);
            assertFalse(reports.isEmpty(),()->"No isolated Gradle report: "+read(log));
            var actual=TestReports.parseReports(tests,new ArrayList<>(reports.keySet()),process.exitValue());
            TestDiscovery.Case pass=tests.stream().filter(c->c.method().equals("passes")).findFirst().orElseThrow();
            TestDiscovery.Case fail=tests.stream().filter(c->c.method().equals("fails")).findFirst().orElseThrow();
            assertEquals(State.PASSED,actual.get(pass).state(),()->read(log));
            assertEquals(State.FAILED,actual.get(fail).state(),()->read(log));
            assertTrue(actual.get(fail).detail().contains("actual Gradle fixture failure"));
            assertTrue(actual.get(pass).hasDuration());
            assertTrue(TestReports.snapshot(TestDiscovery.plan(project,tests,root.resolve("reports")).getFirst()).isEmpty());
            System.out.println("REAL GRADLE TEST EXPLORER ISOLATED PASS/FAIL REPORT VERIFIED");
        }finally{if(process.isAlive()){process.descendants().forEach(ProcessHandle::destroyForcibly);process.destroyForcibly();}}
    }

    private static String read(Path file){try{return Files.readString(file);}catch(Exception e){return e.toString();}}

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
