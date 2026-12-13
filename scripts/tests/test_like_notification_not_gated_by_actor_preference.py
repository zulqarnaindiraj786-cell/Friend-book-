from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]


class LikeNotificationRecipientPreferenceTest(unittest.TestCase):
    def test_actor_preference_does_not_prevent_owner_inbox_event(self):
        source = (ROOT / "app/src/main/java/com/friendbook/social/post/D1Reactions.java").read_text()
        self.assertIn("boolean notifyOwner=!owner.isEmpty() && !owner.equals(uid);", source)
        self.assertNotIn("Prefs.notifLikes(context)", source)


if __name__ == "__main__":
    unittest.main()
