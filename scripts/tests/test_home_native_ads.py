import pathlib
import unittest


ROOT = pathlib.Path(__file__).resolve().parents[2]
ADAPTER = ROOT / "app/src/main/java/com/friendbook/social/post/FeedAdapter.java"
REELS = ROOT / "app/src/main/java/com/friendbook/social/reels/ReelsFragment.java"


class HomeNativeAdsTests(unittest.TestCase):
    def test_home_native_ads_are_not_suppressed_by_banner_pool(self):
        source = ADAPTER.read_text()
        self.assertIn("return adsEnabled && nativeAdUnitId != null", source)
        self.assertNotIn("return feedBanners == null && adsEnabled", source)

    def test_native_ads_use_separate_config_listener_alongside_banners(self):
        source = ADAPTER.read_text()
        self.assertIn("AdsConfig.addPlacementListener(nativePlacementListener);", source)
        self.assertIn("applyAdsConfig(id, enabled);", source)
        self.assertIn("for (PostVH holder : attachedBannerPosts) showFeedBanner(holder);", source)

    def test_native_ads_are_after_three_posts_in_all_feed_variants(self):
        source = ADAPTER.read_text()
        self.assertIn("private static final int NATIVE_AD_EVERY_N_POSTS = 3;", source)
        self.assertIn("nativeAdEveryNPosts() { return NATIVE_AD_EVERY_N_POSTS; }", source)
        self.assertIn("int step = nativeAdStep();", source)

    def test_reels_have_native_ad_pages_after_each_three_reels(self):
        source = REELS.read_text()
        self.assertIn("private static final int NATIVE_AD_EVERY_REELS = 3;", source)
        self.assertIn("private static final int NATIVE_AD_STEP = NATIVE_AD_EVERY_REELS + 1;", source)
        self.assertIn("data.size() / NATIVE_AD_EVERY_REELS", source)
        self.assertIn("AdsConfig.getOrPollReelsAd(activity, slot)", source)
        self.assertIn("AdsConfig.registerReelsSlotWaiter(slot, ad ->", source)
        self.assertIn("AdsConfig.ensureReelsPoolReplenished(activity)", source)
        self.assertIn("adView.setNativeAd(ad);", source)


if __name__ == "__main__":
    unittest.main()
