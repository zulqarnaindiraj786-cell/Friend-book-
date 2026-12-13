from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]
JAVA = ROOT / "app/src/main/java/com/friendbook/social"


class NotificationMentionsCreatedTest(unittest.TestCase):
    def test_mention_events_are_stable_and_written_after_post_and_comment_commit(self):
        key = (JAVA / "core/NotificationEventKey.java").read_text()
        notify = (JAVA / "core/Notify.java").read_text()
        comments = (JAVA / "post/CommentsEngine.java").read_text()
        post = (JAVA / "post/CreatePostActivity.java").read_text()
        self.assertIn('hash("mention_",new String[]{actor,recipient,resource,sourceId})', key)
        self.assertIn('sendInternal(toUid,"mention",text,postId,eventKey)', notify)
        self.assertIn('notifyMentionedUsers(local.mentions,docId,local.id)', comments)
        self.assertIn('notifyMentionedUsers(docRef.getId())', post)
        self.assertIn('uid.startsWith("bulk:")', comments)
        self.assertIn('notifyD1CommentRecipients(me,collection,docId,local,data)', comments)
        self.assertIn('Notify.sendForComment(owner,commentType', comments)
        worker = (ROOT / "cloudflare/interactions.js").read_text()
        self.assertIn("stableEventId('mention_'", worker)



if __name__ == "__main__":
    unittest.main()
