from pathlib import Path
import unittest


class NotificationPreferenceTypeCoverageTest(unittest.TestCase):
    def test_action_type_aliases_map_to_expected_notification_preferences(self):
        source = (Path(__file__).parents[2] / "app/src/main/java/com/friendbook/social/main/NotificationsFragment.java").read_text()
        start = source.index('private boolean allowedByPrefs')
        end = source.index('\n    }', start)
        body = source[start:end]
        likes = body[body.index('case "like":'):body.index('case "friend_request":')]
        comments = body[body.index('case "comment":'):body.index('case "friend_request":')]
        for event_type in ("like", "reaction", "reel_like", "story_reaction", "comment_like"):
            self.assertIn(f'case "{event_type}"', likes)
        for event_type in ("comment", "comment_reply", "reply", "reel_comment", "reel_comment_reply"):
            self.assertIn(f'case "{event_type}"', comments)
        self.assertIn("Prefs.notifLikes(a)", likes)
        self.assertIn("Prefs.notifComments(a)", comments)


if __name__ == "__main__":
    unittest.main()
