from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]


class ReactionButtonRapidTapTest(unittest.TestCase):
    def test_feed_and_reels_like_buttons_do_not_hide_user_taps_behind_cooldown(self):
        feed = (ROOT / "app/src/main/java/com/friendbook/social/post/FeedAdapter.java").read_text()
        reels = (ROOT / "app/src/main/java/com/friendbook/social/reels/ReelsFragment.java").read_text()
        marker = "vh.like.setOnClickListener(v -> {"
        feed_like = feed[feed.rfind(marker):].split("vh.like.setOnLongClickListener", 1)[0]
        reels_like = reels.split("likeBtnBox.setOnClickListener(v -> {", 1)[1].split("likeBtnBox.setOnLongClickListener", 1)[0]
        self.assertNotIn("disableBriefly", feed_like)
        self.assertNotIn("disableBriefly", reels_like)
        self.assertIn("Reactions.tapLike(c, p);", feed_like)
        self.assertIn('applyReelReaction(cur != null ? null : "like", false);', reels_like)


if __name__ == "__main__":
    unittest.main()
