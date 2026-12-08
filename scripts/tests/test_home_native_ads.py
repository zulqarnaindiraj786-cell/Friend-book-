import pathlib
import unittest


ROOT = pathlib.Path(__file__).resolve().parents[2]
ADAPTER = ROOT / "app/src/main/java/com/friendbook/social/post/FeedAdapter.java"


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

    def test_home_feed_keeps_more_space_between_native_and_banner_ads(self):
        source = ADAPTER.read_text()
        self.assertIn("nativeAdEveryNPosts() { return feedBanners != null ? 6 : NATIVE_AD_EVERY_N_POSTS; }", source)
        self.assertIn("int step = nativeAdStep();", source)


if __name__ == "__main__":
    unittest.main()
