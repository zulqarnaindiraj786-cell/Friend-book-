import unittest
from pathlib import Path

JAVA = Path(__file__).resolve().parents[2] / 'app/src/main/java/com/friendbook/social'

class ReactionRetry(unittest.TestCase):
    def test_retry_reuses_absolute_target_and_reconciles_before_rollback(self):
        reactions=(JAVA/'post/D1Reactions.java').read_text()
        recovery=reactions.split('void recover(',1)[1].split('void failed(',1)[0]
        self.assertIn('sendTarget(target,1)',recovery)
        self.assertIn('Objects.equals(target.type,mine(data))',recovery)
        self.assertNotIn('queue.add(',recovery)
        self.assertIn('D1Client.isRetryableReactionFailure(e)',reactions)

    def test_ad_no_fill_retries_one_placement_request_after_ten_seconds(self):
        ads=(JAVA/'core/AdsConfig.java').read_text()
        retry=ads.split('private static void schedulePoolRetry(',1)[1].split('// One immediate recovery',1)[0]
        for token in ['latest!=failedAt', 'size>=AD_POOL_SIZE', 'App.isForeground()', 'ConsentManager.canRequestAds(appContext)', 'FAIL_COOLDOWN_MS']:
            self.assertIn(token,retry)
        self.assertIn('FAIL_COOLDOWN_MS = 10_000L',ads)
        self.assertNotIn('REQUEST_BUDGET.tryRequest',ads)
