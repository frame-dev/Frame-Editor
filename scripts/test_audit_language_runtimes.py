import unittest
from unittest.mock import Mock
import audit_language_runtimes as audit

class AuditLanguageRuntimesTest(unittest.TestCase):
    def test_complete_inventory_matches_source(self):
        packs, tools = audit.source_inventory()
        self.assertEqual(25, len(packs))
        self.assertEqual(set(packs), set(tools))

    def test_broken_pipe_does_not_override_disconnect_receipt(self):
        dead = Mock()
        dead.close.side_effect = BrokenPipeError("peer disconnected")
        other = Mock()
        audit.close_streams(dead, other, None)
        dead.close.assert_called_once()
        other.close.assert_called_once()

if __name__ == "__main__":
    unittest.main()
