from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]
JAVA = ROOT / "app/src/main/java/com/friendbook/social"


class NotificationInboxPushRefreshTest(unittest.TestCase):
    def test_push_invalidates_background_cache_and_refreshes_visible_inbox(self):
        service = (JAVA / "push/FriendMessagingService.java").read_text()
        fragment = (JAVA / "main/NotificationsFragment.java").read_text()
        store = (JAVA / "d1/documents/D1DocumentStore.java").read_text()
        self.assertIn("currentActor && (data.get(\"notificationId\")!=null", service)
        self.assertIn("refreshInboxFromPush(type)", service)
        self.assertIn('invalidated_"+cacheHash(actor+"|notifications")', store)
        self.assertIn("public static void refreshVisibleFromPush()", fragment)
        self.assertIn("fragment.startPages()", fragment)
        self.assertIn("NotificationsFragment.refreshVisibleFromPush()", service)
        self.assertIn("private static final int PAGE_SIZE = 10", fragment)
        self.assertNotIn("addSnapshotListener", fragment)


if __name__ == "__main__":
    unittest.main()
