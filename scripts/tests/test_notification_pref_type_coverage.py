from pathlib import Path
import unittest


class NotificationInboxPreferenceTest(unittest.TestCase):
    def test_saved_notification_history_is_not_hidden_by_local_push_preferences(self):
        source = (Path(__file__).parents[2] / "app/src/main/java/com/friendbook/social/main/NotificationsFragment.java").read_text()
        self.assertIn("if(!unreadOnly || !n.isRead)next.add(n);", source)
        self.assertNotIn("allowedByPrefs(act,n.type)", source)
        self.assertNotIn("private boolean allowedByPrefs", source)


if __name__ == "__main__":
    unittest.main()
