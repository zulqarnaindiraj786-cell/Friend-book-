from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]
JAVA = ROOT / 'app/src/main/java/com/friendbook/social'


class TextModeRetirementAndGroupsTest(unittest.TestCase):
    def test_text_only_mode_is_not_exposed_or_used_by_feed(self):
        feed = (JAVA / 'post/FeedAdapter.java').read_text()
        settings = (JAVA / 'settings/SettingsActivity.java').read_text()
        menu = (JAVA / 'main/MenuFragment.java').read_text()
        main = (JAVA / 'main/MainActivity.java').read_text()
        fast_cache = (JAVA / 'core/FastCache.java').read_text()
        prefs = (JAVA / 'core/Prefs.java').read_text()
        self.assertNotIn('textOnlyMode', feed + settings + menu + main + fast_cache + prefs)
        self.assertNotIn('Text-Only Basic 2G Mode', settings + menu + fast_cache)
        self.assertIn('if (fImg != null) {', feed)
        self.assertIn('loadRetryableFeedPhoto(c, vh, p, fImg);', feed)

    def test_group_post_composer_and_admin_controls_remain_full_featured(self):
        detail = (JAVA / 'groups/GroupDetailActivity.java').read_text()
        create = (JAVA / 'groups/GroupsActivity.java').read_text()
        composer = (JAVA / 'post/CreatePostActivity.java').read_text()
        self.assertIn('i.putExtra("group_id", id);', detail)
        self.assertIn('new Intent(this, CreatePostActivity.class)', detail)
        for feature in ['"privacy"', '"postPermission"', '"requirePostApproval"', '"requireJoinApproval"', '"rules"']:
            self.assertIn(feature, detail)
        self.assertIn('pickImage(PICK_GROUP_COVER)', detail)
        self.assertIn('pickImage(PICK_GROUP_ICON)', detail)
        for feature in ['🖼️ Photo/Video', '🎥 Video', '📷 Camera', '📊 Poll', '🎨 Background']:
            self.assertIn(feature, composer)
        self.assertIn('m.put("groupId", groupId);', composer)
        self.assertIn('"requirePostApproval"', create)


if __name__ == '__main__':
    unittest.main()
