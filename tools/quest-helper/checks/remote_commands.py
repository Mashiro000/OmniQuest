"""Check that both hosts dispatch the same Quest remote commands."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[1]


def commands(path):
    return set(re.findall(r'^\s*case "([a-z_]+)":', (ROOT / path).read_text(), re.M))


class RemoteCommands(unittest.TestCase):
    def test_shared_commands(self):
        mac = commands('macos/Sources/OmniQuestCompanion/RemoteHostService.swift')
        win = commands('windows/Services/RemoteHostService.cs')
        self.assertTrue({'launch_app', 'resize_window', 'list_installed_apps'} <= win)
        self.assertEqual(mac - {'request_permission', 'screen_recording', 'accessibility'}, win)


if __name__ == '__main__':
    unittest.main()
