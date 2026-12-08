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

    def test_native_pool_requests_are_ump_gated_and_warm_after_consent(self):
        ads = (JAVA / 'core/AdsConfig.java').read_text()
        self.assertIn('preloadBatchIntoPool(appCtx, feedNativeId(), true, 1);', ads)
        self.assertIn('preloadBatchIntoPool(appCtx, reelsNativeId(), false, 1);', ads)
        self.assertIn('!ConsentManager.canRequestAds(context)', ads)
        self.assertIn('!ConsentManager.canRequestAds(appCtx)', ads)
        consent = (JAVA / 'core/ConsentManager.java').read_text()
        self.assertIn('finishConsentFlow(activity, onAdsReady)', consent)
        self.assertIn('initializeMobileAdsOnce(appCtx, null)', consent)
        self.assertIn('preloadAdPools(activity.getApplicationContext())', consent)
        self.assertIn('AdsConfig.warmUpPools(appCtx)', consent)
        main = (JAVA / 'main/MainActivity.java').read_text()
        self.assertNotIn('AdsConfig.preloadFeedBatchNow(this, AdsConfig.AD_POOL_SIZE);',
                         main.split('ConsentManager.gatherConsentAndInitAds(this', 1)[0])
        banner = (JAVA / 'core/AnchoredBannerPool.java').read_text()
        self.assertIn('ConsentManager.canRequestAds(activity)', banner)

    def test_original_adaptive_banner_placements_are_preserved(self):
        banner = (JAVA / 'core/AnchoredBannerPool.java').read_text()
        self.assertIn('FEED("ca-app-pub-3387480177023669/8179691467")', banner)
        self.assertIn('REELS("ca-app-pub-3387480177023669/5275819818")', banner)
        feed = (JAVA / 'post/FeedAdapter.java').read_text()
        reels = (JAVA / 'reels/ReelsFragment.java').read_text()
        self.assertIn('AnchoredBannerPool.Placement.FEED', feed)
        self.assertIn('AnchoredBannerPool.Placement.REELS', reels)
        self.assertIn('new FeedAdapter(a, this, true)', (JAVA / 'main/HomeFragment.java').read_text())

    def test_reels_insert_only_real_ready_ads_and_keep_reels_on_no_fill(self):
        source = (JAVA / 'reels/ReelsFragment.java').read_text()
        ads = (JAVA / 'core/AdsConfig.java').read_text()
        self.assertIn('REELS_PER_AD = 3', source)
        self.assertIn('REEL_AD_STEP = REELS_PER_AD + 1', source)
        active = source.split('private boolean adsActive()', 1)[1].split('void onPoolAdAvailable()', 1)[0]
        self.assertIn('AdsConfig.getReadyReelsAdCount() > 0', active)
        self.assertIn('Math.min(data.size() / REELS_PER_AD, AdsConfig.getReadyReelsAdCount())', source)
        callback = source.split('void onPoolAdAvailable()', 1)[1].split('private int adCount()', 1)[0]
        self.assertIn('readyNow != lastReadyAdsCount', callback)
        self.assertIn('notifyDataSetChanged()', callback)
        self.assertIn('getReadyReelsAdCount()', ads)
        # With zero ready ads, adCount() is zero and the full reel data set remains visible.
        self.assertIn('if (!adsActive() || data.isEmpty()) return 0;', source)


if __name__ == '__main__':
    unittest.main()
