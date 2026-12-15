from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]


class LikeNotificationRecipientPreferenceTest(unittest.TestCase):
    def test_actor_preference_does_not_prevent_owner_inbox_event(self):
        source = (ROOT / "app/src/main/java/com/friendbook/social/post/D1Reactions.java").read_text()
        self.assertIn('D1Client.object("type",target.type,"notify",true)', source)
        self.assertIn("context.owner!==identity.uid", (ROOT / "cloudflare/interactions.js").read_text())
        self.assertNotIn("Prefs.notifLikes(context)", source)
        reaction_write = source.split('D1Client.requestInteractive(collection,id,"reactions","PUT"', 1)[1]
        success = reaction_write.split('.addOnSuccessListener(data->{', 1)[1].split('if(!current())return;', 1)[0]
        self.assertIn('Notify.send(recipient,eventType,Fb.myName()+" liked "+subject,id)', success)
        self.assertIn('same stable', success)


if __name__ == "__main__":
    unittest.main()
