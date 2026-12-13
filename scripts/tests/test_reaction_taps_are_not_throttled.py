from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]


class ReactionTapThrottleTest(unittest.TestCase):
    def test_reaction_mutations_accept_rapid_taps_into_the_coalescing_queue(self):
        source = (ROOT / "app/src/main/java/com/friendbook/social/post/D1Reactions.java").read_text()
        start = source.index("private static void apply(Context context,String collection,String id,String requested")
        end = source.index("private static final class PendingReaction", start)
        apply = source[start:end]
        self.assertNotIn("InteractionCooldown.acquire", apply)
        self.assertIn("if(running!=null){running.add(requested,onlyAdd,toggleAny,render);return;}", apply)
        self.assertIn("mutation.add(requested,onlyAdd,toggleAny,render);", apply)


if __name__ == "__main__":
    unittest.main()
