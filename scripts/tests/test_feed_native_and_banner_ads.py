from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]
JAVA = ROOT / 'app/src/main/java/com/friendbook/social/post/FeedAdapter.java'


class FeedNativeAndBannerAdsTest(unittest.TestCase):
    def test_home_keeps_native_slots_enabled_alongside_anchored_banners(self):
        source = JAVA.read_text()
        self.assertIn('feedBanners = homeBanners ?', source)
        self.assertIn('preloadFeedBatchNow(a, com.friendbook.social.core.AdsConfig.AD_POOL_SIZE)', source)
        self.assertNotIn('if (!homeBanners) com.friendbook.social.core.AdsConfig.preloadFeedBatchNow', source)
        self.assertNotIn('return feedBanners == null && adsEnabled', source)
        self.assertIn('return adsEnabled\n                && nativeAdUnitId != null', source)
        config = source.split('public void setAdsConfig(String id, boolean enabled)', 1)[1].split('private void applyAdsConfig', 1)[0]
        self.assertNotIn('if (feedBanners != null)', config)
        self.assertIn('AdsConfig.addPlacementListener(nativePlacementListener)', source)

    def test_banner_slots_remain_independent(self):
        source = JAVA.read_text()
        self.assertIn('if (feedBanners != null && attachedBannerPosts.contains(holder)) showFeedBanner(holder);', source)
        self.assertIn('feedBanners.show(holder.feedBanner, holder.bannerPostId, anchor);', source)

    def test_delayed_native_ad_is_rebound_after_safe_scroll_idle(self):
        source = JAVA.read_text()
        self.assertIn('revealAfterSafeScroll(list,mySeq);', source)
        self.assertIn('FeedAdapter.this.notifyItemChanged(position);', source)
        self.assertIn('AdsConfig.ensureFeedPoolReplenished(activity);', source)
        config = source.split('private void applyAdsConfig', 1)[1].split('public void notifyAdSlotsOnly', 1)[0]
        self.assertLess(config.index('ensureFeedPoolReplenished(activity)'), config.index('notifyAdSlotsOnly();'))


if __name__ == '__main__':
    unittest.main()
