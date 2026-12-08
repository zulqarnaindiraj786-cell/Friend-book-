"""Native ad placements must not wait for banner/native pool readiness."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]
JAVA = ROOT / 'app/src/main/java/com/friendbook/social'


class NativeAdPlacementTests(unittest.TestCase):
    def test_gma_sdk_is_newer_than_the_sunset_22_5_release(self):
        build = (ROOT / 'app/build.gradle').read_text()
        self.assertIn("play-services-ads:24.9.0", build)
        self.assertNotIn("play-services-ads:22.5.0", build)

    def test_feed_keeps_three_posts_then_native_ad_cadence(self):
        source = (JAVA / 'post/FeedAdapter.java').read_text()
        self.assertIn('NATIVE_AD_EVERY_N_POSTS = 3', source)
        self.assertIn('NATIVE_AD_STEP = NATIVE_AD_EVERY_N_POSTS + 1', source)
        self.assertIn('((slot + 1) % NATIVE_AD_STEP == 0)', source)
        self.assertIn('return adsEnabled', source)

    def test_reels_ad_pages_do_not_depend_on_pool_ready_or_banner_pool(self):
        source = (JAVA / 'reels/ReelsFragment.java').read_text()
        self.assertIn('REELS_PER_AD = 3', source)
        self.assertIn('REEL_AD_STEP = REELS_PER_AD + 1', source)
        active = source.split('private boolean adsActive()', 1)[1].split('void onPoolAdAvailable()', 1)[0]
        self.assertIn('return AdsConfig.nativeAdsEnabled();', active)
        self.assertNotIn('hasReadyReelsSlotOrPoolAd', active)
        # Existing pool callback updates switch changes, but does not gate slot creation on fill.
        callback = source.split('void onPoolAdAvailable()', 1)[1].split('private int adCount()', 1)[0]
        self.assertIn('notifyDataSetChanged()', callback)
        self.assertNotIn('hasReadyReelsSlotOrPoolAd', callback)


if __name__ == '__main__':
    unittest.main()
