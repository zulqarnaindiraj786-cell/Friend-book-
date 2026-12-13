from pathlib import Path
import unittest

JAVA = Path(__file__).resolve().parents[2] / 'app/src/main/java/com/friendbook/social'

class PkAndInboxCacheTest(unittest.TestCase):
    def test_home_tab_switch_closes_inline_network_ownership(self):
        friends = (JAVA / 'friends/FriendsFragment.java').read_text()
        self.assertIn('closePage(false);', friends)
        self.assertIn('suggestionPager.startCachedForForeground(300_000L)',friends)
        self.assertIn('!keepInline && suggestionPager!=null', friends)
        self.assertIn('me.equals(pageActor)', friends)
        self.assertIn('.orderBy("createdAt",Query.Direction.DESCENDING)', friends)

    def test_notification_head_forces_server_refresh_after_cache_invalidation_misses(self):
        notifications = (JAVA / 'main/NotificationsFragment.java').read_text()
        start = notifications.split('private void startPages(boolean full)', 1)[1].split('private void setUnreadOnly', 1)[0]
        self.assertIn('pager.refreshOnDemand()', start)
        self.assertIn('Always verify the first page against the server on entry', start)
        self.assertNotIn('pager.startCachedForForeground(60_000L)', start)
        self.assertNotIn('pager.start()', start)
        self.assertNotIn('addSnapshotListener', start)

    def test_pk_search_is_bounded_and_guest_pause_uses_guest_engine(self):
        sheet = (JAVA / 'live/LivePkAndGiftsUi.java').read_text()
        self.assertIn('pkPeoplePrefix(typed).get()', sheet)
        self.assertIn('name + "\\uf8ff").limit(10)', sheet)
        live = (JAVA / 'live/LiveActivity.java').read_text()
        toggle = live.split('private void toggleActiveUserCameraPause()', 1)[1].split('private void toggleHostMic', 1)[0]
        self.assertIn('pkGuestEngine.setCameraPaused(paused)', toggle)
        self.assertIn('toggleHostCameraPause()', toggle)
        self.assertNotIn('setMicMuted', toggle)
