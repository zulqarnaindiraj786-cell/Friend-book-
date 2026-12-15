"""Source contract guards for fast ad first-fill (no retry loops, no premature SDK requests)."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]
JAVA = ROOT / 'app/src/main/java/com/friendbook/social'


class AdsFastFirstFillGuards(unittest.TestCase):
    def test_empty_pool_asks_for_one_ad_and_tops_up_after_it_lands(self):
        source = (JAVA / 'core/AdsConfig.java').read_text()
        self.assertIn('preloadMediatedAd(appCtx, feedNativeId(), true)', source)
        self.assertIn('preloadMediatedAd(appCtx, reelsNativeId(), false)', source)
        self.assertIn('if (isFeedPool) ensureFeedPoolReplenished(appCtx);', source)
        self.assertIn('else ensureReelsPoolReplenished(appCtx);', source)

    def test_pool_retries_one_failed_request_after_a_bounded_foreground_cooldown(self):
        source = (JAVA / 'core/AdsConfig.java').read_text()
        failed = source.split('public void onAdFailedToLoad', 1)[1].split('.withNativeAdOptions', 1)[0]
        self.assertIn('schedulePoolRetry(appCtx,isFeedPool,failedAt)', failed)
        self.assertIn('FAIL_COOLDOWN_MS', source)
        self.assertIn('latest!=failedAt || size>=AD_POOL_SIZE', source)
        self.assertNotIn('REQUEST_BUDGET.tryRequest(isFeedPool)', source)

    def test_first_request_waits_for_the_real_sdk_initialization(self):
        ads = (JAVA / 'core/AdsConfig.java').read_text()
        self.assertIn('if (!ConsentManager.isAdsSdkInitialized())', ads)
        self.assertIn('ConsentManager.runWhenSdkInitialized(appCtx,', ads)
        consent = (JAVA / 'core/ConsentManager.java').read_text()
        self.assertIn('public static boolean isAdsSdkInitialized()', consent)
        self.assertIn('private static final long SDK_BOOT_PRELOAD_FALLBACK_MS = 4_000L;', consent)
        self.assertIn('markReadyAndFlush(appCtx, true)', consent)
        # The 900ms unblock still exists so no UI waiter can hang, but it no longer fires ads early.
        self.assertIn('markReadyAndFlush(appCtx, false), 900L', consent)
        self.assertIn('flushSdkReadyCallbacks();', consent)
        self.assertIn('if (sdkInitCompleted.compareAndSet(false, true))', consent)

    def test_home_shows_banner_on_each_post_and_native_every_three_posts(self):
        self.assertIn('ConsentManager.ensureInitialized(this)', (JAVA / 'App.java').read_text())
        consent = (JAVA / 'core/ConsentManager.java').read_text()
        main = (JAVA / 'main/MainActivity.java').read_text()
        self.assertNotIn('preloadFeedBatchNow', consent + main)
        self.assertNotIn('preloadReelsBatchNow', consent + main)
        pool = (JAVA / 'core/AnchoredBannerPool.java').read_text()
        self.assertIn('PRELOAD = 1', pool)
        self.assertIn('One screen-owned view per placement', pool)
        ads = (JAVA / 'core/AdsConfig.java').read_text()
        self.assertIn('public static boolean nativeAdsEnabled() {\n        return masterSwitchEnabled;\n    }', ads)
        feed = (JAVA / 'post/FeedAdapter.java').read_text()
        self.assertIn('nativeAdEveryNPosts(){return NATIVE_AD_EVERY_N_POSTS;}', feed)
        self.assertIn('if(postIndex<0){feedBanners.clear(holder.feedBanner);return;}', feed)
        self.assertIn('NATIVE_AD_EVERY_N_POSTS = 3', feed)
        self.assertIn('AdsConfig.preloadFeedBatchNow(a, com.friendbook.social.core.AdsConfig.AD_POOL_SIZE)', feed)
        self.assertIn('PRELOAD - ready.size() - loading.size()', pool)
        self.assertIn('RETRY_MS = 8_000L', pool)
        self.assertIn('LOAD_TIMEOUT_MS = 10_000L', pool)
        self.assertIn('static AdSize bannerSize() { return AdSize.BANNER; }', pool)
        self.assertIn('ad.setAdSize(bannerSize())', pool)
        self.assertIn('detachedFeed.remove(slot.key)', pool)
        self.assertIn('if (next == null) continue;', pool)
        self.assertIn('Math.max(0, 1 - loading.size())', pool)
        self.assertIn('getGlobalVisibleRect', pool)
        self.assertIn('ConsentManager.canRequestAds(activity)', pool)
        self.assertIn('FEED("ca-app-pub-3387480177023669/8179691467")', pool)
        self.assertIn('REELS("ca-app-pub-3387480177023669/5275819818")', pool)

    def test_native_ad_waiter_does_not_drop_a_fill_during_a_scroll_gesture(self):
        feed = (JAVA / 'post/FeedAdapter.java').read_text()
        callback = feed.split('registerFeedSlotWaiter(slotOrdinal, readyAd -> {', 1)[1].split('});', 1)[0]
        self.assertIn('postDelayed(this,200L)', callback)
        self.assertIn('loadFreshFeedNativeAd(rawUnitId,slotOrdinal,preserveExistingSlotAd)', callback)
        self.assertNotIn('if (list.getScrollState()!=RecyclerView.SCROLL_STATE_IDLE) return;', callback)

    def test_banner_slots_are_separate_from_post_and_reel_controls(self):
        feed = (JAVA / 'post/FeedAdapter.java').read_text()
        self.assertLess(feed.index('card.addView(inlineCommentsBox'), feed.index('card.addView(feedBanner'))
        self.assertIn('Placement.FEED', feed)
        reels = (JAVA / 'reels/ReelsFragment.java').read_text()
        self.assertNotIn('quickCommentPill', reels)
        self.assertNotIn('ReelAdVH', reels)
        self.assertIn('Placement.REELS', reels)
        self.assertIn('screen.addView(reelBannerSlot', reels)
        self.assertIn('commentBtnBox.setOnClickListener', reels)
        gradle = (ROOT / 'app/build.gradle').read_text()
        self.assertNotIn('mediation:facebook', gradle)
        self.assertNotIn('mediation:applovin', gradle)


if __name__ == '__main__':
    unittest.main()
