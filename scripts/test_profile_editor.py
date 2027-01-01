import unittest
from profile_editor import summarize_recording


def sample(thread, *names):
    frames = [{'method': {'type': {'name': name.rsplit('.', 1)[0]}, 'name': name.rsplit('.', 1)[1]}}
              for name in names]
    return {'values': {'sampledThread': {'javaName': thread}, 'stackTrace': {'frames': frames}}}


class ProfileSummaryTest(unittest.TestCase):
    def test_counts_distinct_stack_inclusions_only_on_edt(self):
        events = [sample('AWT-EventQueue-0', 'org/fife/SyntaxView.calculate',
                         'ch/framedev/Editor.open', 'ch/framedev/Editor.open'),
                  sample('AWT-EventQueue-0', 'sun/font/Font.load', 'ch/framedev/Editor.open'),
                  sample('worker', 'ch/framedev/Editor.open')]
        result = summarize_recording({'recording': {'events': events}})
        self.assertEqual(3, result['all_samples'])
        self.assertEqual(2, result['edt_samples'])
        self.assertEqual({'ch.framedev.Editor.open': 2, 'org.fife.SyntaxView.calculate': 1},
                         result['edt_stack_inclusions'])
        self.assertEqual({'org.fife.SyntaxView.calculate': 1, 'sun.font.Font.load': 1}, result['edt_leaves'])

    def test_no_edt_samples_fails_closed(self):
        with self.assertRaisesRegex(ValueError, 'No EDT samples'):
            summarize_recording({'recording': {'events': [sample('worker', 'ch/framedev/Editor.open')]}})


if __name__ == '__main__':
    unittest.main()
