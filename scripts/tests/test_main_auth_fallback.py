import unittest
from pathlib import Path

ROOT = Path('app/src/main/java/com/friendbook/social')


class MainAuthFallback(unittest.TestCase):
    def test_signed_out_main_activity_routes_to_login_instead_of_exiting(self):
        source = (ROOT / 'main/MainActivity.java').read_text()
        block = source.split('if (!Fb.signedIn()) {', 1)[1].split('activeInstance = this;', 1)[0]
        self.assertIn('new Intent(this, com.friendbook.social.auth.LoginActivity.class)', block)
        self.assertIn('finish();', block)
        self.assertNotIn('finish(); return;', block)
