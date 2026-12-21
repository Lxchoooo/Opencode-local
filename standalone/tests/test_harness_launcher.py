"""Offline launcher and internal routing checks for the Harness app."""
import unittest
from pathlib import Path
from xml.etree import ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
APP = ROOT / 'app/src/main'
CODE = APP / 'kotlin/ai/opencode/app'
A = '{http://schemas.android.com/apk/res/android}'


def check_manifest(test, path):
    app = ET.parse(path).find('application')
    launchers = []
    for activity in [*app.findall('activity'), *app.findall('activity-alias')]:
        for intent in activity.findall('intent-filter'):
            if intent.find(f"category[@{A}name='android.intent.category.LAUNCHER']") is not None:
                test.assertIsNotNone(intent.find(f"action[@{A}name='android.intent.action.MAIN']"))
                launchers.append(activity.get(A+'name').removeprefix('ai.opencode.app'))
    test.assertEqual(launchers, ['.MainActivity'])
    tools = next((a for a in app.findall('activity') if a.get(A+'name').removeprefix('ai.opencode.app') == '.local.LocalToolsActivity'), None)
    test.assertIsNotNone(tools)
    test.assertEqual(tools.get(A+'exported'), 'false')
    test.assertEqual(tools.findall('intent-filter'), [])


class Launcher(unittest.TestCase):
    def test_single_entry(self):
        check_manifest(self, APP / 'AndroidManifest.xml')

    def test_settings_and_notification_routes(self):
        settings = ROOT / 'feature/settings/src/main/kotlin/ai/opencode/feature/settings/SettingsView.kt'
        self.assertIn('deviceSettings()', settings.read_text())
        self.assertIn('LocalSettingsActivity::class.java)', (CODE/'AppView.kt').read_text().split(
            'LocalDeviceSettingsAction provides {')[1].split('}')[0])
        self.assertIn('Action(R.string.local_settings_tools) { startActivity(Intent(this@LocalSettingsActivity, LocalToolsActivity::class.java))',
                      (CODE/'local/LocalSettingsActivity.kt').read_text())
        service = (CODE/'local/LocalEngineService.kt').read_text()
        self.assertIn('Intent(this, LocalToolsActivity::class.java), PendingIntent.FLAG_IMMUTABLE', service)
        self.assertIn('getString(R.string.app_local_tools), tools)', service)


if __name__ == '__main__':
    unittest.main()
