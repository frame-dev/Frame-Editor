"""Fail closed if a test is accidentally omitted or scheduled twice."""
import unittest
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
NS = {"m": "http://maven.apache.org/POM/4.0.0"}


def listed(name):
    lines = [line.strip() for line in (ROOT / "scripts" / name).read_text(encoding="utf-8").splitlines()
             if line.strip() and not line.startswith("#")]
    if len(lines) != len(set(lines)):
        raise ValueError(f"Duplicate test in {name}")
    return set(lines)


class SchedulingTest(unittest.TestCase):
    def test_serial_exclusions_are_exactly_the_other_two_groups(self):
        reused = listed("reusable-unit-tests.txt")
        parallel = listed("parallel-integration-tests.txt")
        excluded = listed("serial-excluded-tests.txt")
        self.assertTrue(reused and parallel)
        self.assertFalse(reused & parallel)
        self.assertEqual(reused | parallel, excluded)
        for source in excluded:
            self.assertTrue((ROOT / "src/test/java" / source).is_file(), source)

    def test_parallel_forks_keep_separate_homes(self):
        pom = ET.parse(ROOT / "pom.xml")
        execution = pom.find("m:build/m:plugins/m:plugin[m:artifactId='maven-surefire-plugin']/m:executions/m:execution[m:id='parallel-integration']", NS)
        self.assertIsNotNone(execution)
        self.assertEqual("none", execution.findtext("m:phase", namespaces=NS))
        config = execution.find("m:configuration", NS)
        self.assertEqual("false", config.findtext("m:reuseForks", namespaces=NS))
        self.assertEqual("2", config.findtext("m:forkCount", namespaces=NS))
        self.assertIn("parallel-test-homes/${surefire.forkNumber}",config.findtext("m:argLine",namespaces=NS))
        self.assertEqual("${project.build.directory}/parallel-test-homes/${surefire.forkNumber}",config.findtext("m:systemPropertyVariables/m:frame.test.home",namespaces=NS))
        self.assertTrue(config.findtext("m:includesFile",namespaces=NS).endswith("/parallel-integration-tests.txt"))

    def test_full_suite_binds_all_three_executions_only_without_explicit_test(self):
        pom = ET.parse(ROOT / "pom.xml")
        profile = pom.find("m:profiles/m:profile[m:id='reusable-unit-tests']", NS)
        self.assertEqual("!test", profile.findtext("m:activation/m:property/m:name",namespaces=NS))
        executions = {e.findtext("m:id",namespaces=NS):e for e in profile.findall("m:build/m:plugins/m:plugin[m:artifactId='maven-surefire-plugin']/m:executions/m:execution",NS)}
        self.assertEqual({"default-test","reusable-unit-tests","parallel-integration"},set(executions))
        self.assertTrue(executions["default-test"].findtext("m:configuration/m:excludesFile",namespaces=NS).endswith("/serial-excluded-tests.txt"))
        self.assertTrue(executions["reusable-unit-tests"].findtext("m:configuration/m:includesFile",namespaces=NS).endswith("/reusable-unit-tests.txt"))
        self.assertEqual("test",executions["parallel-integration"].findtext("m:phase",namespaces=NS))
        self.assertEqual("test",executions["reusable-unit-tests"].findtext("m:phase",namespaces=NS))


if __name__=="__main__":
    unittest.main()
