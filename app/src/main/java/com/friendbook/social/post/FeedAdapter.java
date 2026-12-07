package com.friendbook.social.post;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.VideoView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.viewpager2.widget.ViewPager2;

import com.friendbook.social.core.Fb;
import com.friendbook.social.core.Format;
import com.friendbook.social.core.Icons;
import com.friendbook.social.core.Notify;
import com.friendbook.social.core.Prefs;
import com.friendbook.social.core.Ui;
import com.friendbook.social.models.Models;
import com.friendbook.social.story.StoriesAdapter;
import com.friendbook.social.d1.documents.FieldValue;
import com.friendbook.social.d1.documents.ListenerRegistration;
import com.friendbook.social.d1.documents.QuerySnapshot;
import com.friendbook.social.d1.documents.SetOptions;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** The feed: header (stories rail + composer), post cards, load-more footer. */
public class FeedAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    public interface Host {
        void openComments(Models.Post post);
        void openProfile(String uid);
        void editPost(Models.Post post);
        void createStory();
        void openStoryGroup(StoriesAdapter.Group g);
        void loadMore();
        boolean hasMore();
        default boolean automaticPaging(){return false;}
        default boolean isLoadingMore(){return false;}
        default boolean hasPageError(){return false;}
        default void onPostDeleted(String id) { }
        default void openFindFriends() { }
        default void onDiscoveryVisible() { }
        default void openReelsTab(Models.Reel featuredReel) { }
        default void loadMoreStories() { }
        default boolean hasMoreStories() { return false; }
    }

    private static final int VT_HEADER = 0, VT_POST = 1, VT_FOOTER = 2, VT_AD = 3;

    private final Activity activity;
    private final Host host;
    private final List<Models.Post> posts = new ArrayList<>();
    // Fetch a missing author at most once per adapter/account; recycled rows must not
    // launch a network request on every bind.
    private final Set<String> requestedAuthors = new HashSet<>();
    /** Explicit user retry only: a missing/offline author must not cause a bind/request loop. */
    private int authorReadGeneration;
    public void resetAuthorLookupAttempts() { authorReadGeneration++; requestedAuthors.clear(); }
    private boolean authorLookupsEnabled=true;
    /** Local-only previews and stopped owners must not start author queries. */
    public void setAuthorLookupsEnabled(boolean enabled) {
        if(authorLookupsEnabled==enabled)return;
        authorLookupsEnabled=enabled;
        if(!enabled)resetAuthorLookupAttempts();
    }
    private List<StoriesAdapter.Group> storyGroups = new ArrayList<>();
    public boolean showHeader = true;
    public boolean showFooter = true;
    public boolean showInlineComments = true;
    /** When >= 0 (in PostDetailActivity for a Sponsored Ad), renders ONLY that 1 real AdVH and ZERO PostVH! */
    public int standaloneAdSlotOrdinal = -1;

    private final com.friendbook.social.core.AnchoredBannerPool feedBanners;
    private final java.util.Set<PostVH> attachedBannerPosts = new java.util.LinkedHashSet<>();
    public void setFeedBannersVisible(boolean visible) {
        if (feedBanners == null) return;
        feedBanners.setActive(visible);
        if (visible) for (PostVH holder : attachedBannerPosts) showFeedBanner(holder);
    }

    private void showFeedBanner(PostVH holder) {
        View anchor = holder.inlineCommentsBox.getVisibility() == View.VISIBLE ? holder.inlineCommentsBox : holder.itemView;
        feedBanners.show(holder.feedBanner, holder.bannerPostId, anchor);
    }

    private View discoveryViewport;
    private void requestVisibleDiscovery() {
        android.graphics.Rect rect=new android.graphics.Rect();
        if (host!=null && discoveryViewport!=null && discoveryViewport.isShown()
                && discoveryViewport.getGlobalVisibleRect(rect) && rect.height()>0)
            host.onDiscoveryVisible();
    }

    public void refreshFeedBannerVisibility() {
        requestVisibleDiscovery();
        if (feedBanners != null) feedBanners.refreshVisibleSlots();
    }

    private boolean nativeAllowedByHost = true;
    private final com.friendbook.social.core.AdsConfig.ChangeListener nativePlacementListener =
            (id, enabled) -> applyAdsConfig(id, enabled && nativeAllowedByHost);

    @Override public void onAttachedToRecyclerView(@NonNull RecyclerView recyclerView) {
        super.onAttachedToRecyclerView(recyclerView);
        // Home can show anchored banners and native feed slots together. Keep the
        // native-ad settings listener active regardless of the banner placement.
        com.friendbook.social.core.AdsConfig.addPlacementListener(nativePlacementListener);
        recyclerView.post(() -> {
            if (recyclerView.getAdapter() == this) nativePlacementListener.onAdsConfigChanged(
                    com.friendbook.social.core.AdsConfig.feedNativeId(), com.friendbook.social.core.AdsConfig.nativeAdsEnabled());
        });
    }

    @Override public void onDetachedFromRecyclerView(@NonNull RecyclerView recyclerView) {
        resetAuthorLookupAttempts();
        com.friendbook.social.core.AdsConfig.removePlacementListener(nativePlacementListener);
        super.onDetachedFromRecyclerView(recyclerView);
    }

    public FeedAdapter(Activity a, Host h) { this(a,h,false); }

    public FeedAdapter(Activity a, Host h, boolean homeBanners) {
        this.activity = a;
        this.host = h;
        feedBanners = homeBanners ? new com.friendbook.social.core.AnchoredBannerPool(a,
                com.friendbook.social.core.AnchoredBannerPool.Placement.FEED) : null;
        adsEnabled = adsEnabled && com.friendbook.social.core.ConsentManager.canRequestAds(a);
        setHasStableIds(true);
        if (com.friendbook.social.core.AdsConfig.nativeAdsEnabled()
                && com.friendbook.social.core.ConsentManager.canRequestAds(a)) {
            com.friendbook.social.core.AdsConfig.preloadFeedBatchNow(a, com.friendbook.social.core.AdsConfig.AD_POOL_SIZE);
        }
    }

    @Override
    public long getItemId(int position) {
        if (showHeader && position == 0) return -100L;
        if (showFooter && position == getItemCount() - 1) return -200L;
        int slot = position - offset();
        if (isAdSlot(slot)) {
            int adSlotOrdinal = standaloneAdSlotOrdinal >= 0
                    ? standaloneAdSlotOrdinal
                    : Math.max(0, slot / NATIVE_AD_STEP);
            return -1000L - adSlotOrdinal;
        }
        int idx = postIndexForSlot(slot);
        if (idx >= 0 && idx < posts.size()) {
            Models.Post p = posts.get(idx);
            if (p != null && p.id != null && !p.id.isEmpty()) {
                long id = 0xcbf29ce484222325L;
                for (int i = 0; i < p.id.length(); i++) id = (id ^ p.id.charAt(i)) * 0x100000001b3L;
                return id & Long.MAX_VALUE;
            }
        }
        return position;
    }

    /** Hydrate only submitted pages, never RecyclerView rendering. Missing names use one query per ten IDs. */
    private void hydrateMissingAuthors(List<Models.Post> page) {
        if(!authorLookupsEnabled || page==null || page.stream().noneMatch(p->p!=null && !p.isPagePost()
                && p.authorId!=null && !p.authorId.isEmpty()
                && (p.authorName==null || p.authorName.isEmpty())))return;
        final String actor=Fb.uid();
        final int generation=authorReadGeneration;
        if(actor==null)return;
        List<String> ids=new ArrayList<>();
        for(Models.Post p:page) {
            if(p!=null && !p.isPagePost() && p.authorId!=null && !p.authorId.isEmpty()
                    && (p.authorName==null || p.authorName.isEmpty())
                    && com.friendbook.social.core.FastCache.getUser(p.authorId)==null
                    && requestedAuthors.add(String.valueOf(actor) + ":" + p.authorId)) ids.add(p.authorId);
        }
        for(List<String> chunk:Ui.chunks(ids,10)) {
            Fb.db().collection("users").whereIn(com.friendbook.social.d1.documents.FieldPath.documentId(),chunk)
                    .limit(10).getCachedOrFetch(false, 300_000L).addOnSuccessListener(loaded->{
                if(generation!=authorReadGeneration || !java.util.Objects.equals(actor, Fb.uid())
                        || activity.isFinishing() || activity.isDestroyed())return;
                for(com.friendbook.social.d1.documents.DocumentSnapshot doc:loaded)
                    com.friendbook.social.core.FastCache.putUser(Models.User.fromDoc(doc));
                if(!loaded.isEmpty())notifyDataSetChanged();
            });
        }
    }

    public void setPosts(List<Models.Post> list) {
        hydrateMissingAuthors(list);
        list = uniquePosts(list, new java.util.HashSet<>());
        // ⚡ Anti-Jump In-Place Diff: if post IDs & order are identical, NEVER call notifyDataSetChanged()!
        if (!posts.isEmpty() && posts.size() == list.size()) {
            boolean sameOrder = true;
            for (int i = 0; i < posts.size(); i++) {
                Models.Post oldP = posts.get(i);
                Models.Post newP = list.get(i);
                String oldId = oldP == null ? null : oldP.id;
                String newId = newP == null ? null : newP.id;
                if (oldId == null || !oldId.equals(newId)) {
                    sameOrder = false;
                    break;
                }
            }
            if (sameOrder) {
                for (int i = 0; i < list.size(); i++) {
                    Models.Post oldP = posts.get(i);
                    Models.Post newP = list.get(i);
                    posts.set(i, newP);
                    boolean metaChanged = oldP.likes != newP.likes
                            || oldP.comments != newP.comments
                            || oldP.shares != newP.shares
                            || (oldP.inlineComments == null ? 0 : oldP.inlineComments.size())
                            != (newP.inlineComments == null ? 0 : newP.inlineComments.size())
                            || !sameReactionsSignature(oldP, newP);
                    if (metaChanged) {
                        notifyItemChanged(offset() + slotForPostIndex(i), "META_ONLY");
                    }
                }
                return;
            }
        }
        List<Long> before=rowIds();
        int oldFirst=posts.isEmpty()?-1:offset();
        posts.clear();
        posts.addAll(list);
        dispatchRowDiff(before,false);
        if(showHeader && !posts.isEmpty() && (oldFirst<0 || before.get(oldFirst)!=getItemId(offset())))
            notifyItemChanged(offset(), "DISCOVERY_SECTION");
    }

    private List<Long> rowIds() {
        List<Long> ids=new ArrayList<>();
        for(int i=0;i<getItemCount();i++) ids.add(getItemId(i));
        return ids;
    }

    private void dispatchRowDiff(List<Long> before, boolean unchangedPosts) {
        List<Long> after=rowIds();
        androidx.recyclerview.widget.DiffUtil.calculateDiff(new androidx.recyclerview.widget.DiffUtil.Callback(){
            public int getOldListSize(){return before.size();}
            public int getNewListSize(){return after.size();}
            public boolean areItemsTheSame(int a,int b){return before.get(a).equals(after.get(b));}
            public boolean areContentsTheSame(int a,int b){return unchangedPosts || before.get(a)<0;}
        }).dispatchUpdatesTo(this);
    }

    private static boolean sameReactionsSignature(Models.Post a, Models.Post b) {
        Map<String, Map<String, Object>> ma = a == null ? null : a.reactionsMap;
        Map<String, Map<String, Object>> mb = b == null ? null : b.reactionsMap;
        int sa = ma == null ? 0 : ma.size();
        int sb = mb == null ? 0 : mb.size();
        if (sa != sb) return false;
        if (sa == 0) return true;
        for (Map.Entry<String, Map<String, Object>> e : ma.entrySet()) {
            Map<String, Object> other = mb.get(e.getKey());
            if (other == null) return false;
            String ta = Format.strOr(e.getValue(), "type", "like");
            String tb = Format.strOr(other, "type", "like");
            if (!ta.equals(tb)) return false;
        }
        return true;
    }

    /** Exact adapter slot (excluding header) for a post index, accounting for Feed Native Ads. */
    private int slotForPostIndex(int postIdx) {
        if (!adsActive() || posts.size() < NATIVE_AD_EVERY_N_POSTS) return postIdx;
        return postIdx + (postIdx / NATIVE_AD_EVERY_N_POSTS);
    }

    /** ⚡ 0.0ms optimistic reaction refresh for a single post slot (payload-only — ZERO height/scroll jump!). */
    public void onFastReactionUpdate(String postId, String mine, int total) {
        if (postId == null) return;
        if (standaloneAdSlotOrdinal >= 0 && postId.startsWith("sponsored_ad_")) {
            notifyItemChanged(0);
            return;
        }
        String me = Fb.uid();
        for (int i = 0; i < posts.size(); i++) {
            Models.Post p = posts.get(i);
            if (p != null && postId.equals(p.id)) {
                p.likes = total;
                if (me != null && !me.isEmpty()) {
                    if (p.reactionsMap == null) p.reactionsMap = new HashMap<>();
                    if (mine == null || mine.isEmpty()) {
                        p.reactionsMap.remove(me);
                    } else {
                        Map<String, Object> entry = p.reactionsMap.get(me);
                        if (entry == null) entry = new HashMap<>();
                        entry.put("userId", me);
                        entry.put("type", mine);
                        p.reactionsMap.put(me, entry);
                    }
                }
                notifyItemChanged(offset() + slotForPostIndex(i), "REACTION_ONLY");
                return;
            }
        }
    }

    /** Removes a post immediately when auto-deleted by ContentSafetyEngine. */
    public void removePostById(String postId) {
        if (postId == null) return;
        for (int i = 0; i < posts.size(); i++) {
            Models.Post p = posts.get(i);
            if (p != null && postId.equals(p.id)) {
                posts.remove(i);
                notifyDataSetChanged();
                return;
            }
        }
    }

    public List<Models.Post> getPosts() {
        return posts;
    }

    /** Home receives engagement with the page; detail adapters still hydrate on demand. */
    public boolean feedEngagementInPage;
    /** Home-page enrichment is best-effort; fill only counters omitted by that page. */
    public boolean fillMissingFeedEngagement;

    private static List<Models.Post> uniquePosts(List<Models.Post> list, java.util.Set<String> seen) {
        List<Models.Post> unique=new ArrayList<>();
        if(list!=null)for(Models.Post post:list)if(post!=null && seen.add(post.id))unique.add(post);
        return unique;
    }

    public void addPosts(List<Models.Post> list) {
        hydrateMissingAuthors(list);
        if (list == null || list.isEmpty()) return;
        java.util.Set<String> existing=new java.util.HashSet<>();
        for(Models.Post post:posts)existing.add(post.id);
        List<Models.Post> page=uniquePosts(list,existing);
        if(page.isEmpty())return;
        int oldItemCount = getItemCount();
        posts.addAll(page);
        int newItemCount = getItemCount();
        if (newItemCount > oldItemCount) {
            int insertStart = Math.max(0, oldItemCount - footerCount());
            notifyItemRangeInserted(insertStart, newItemCount - oldItemCount);
            if (showFooter) notifyItemChanged(newItemCount - 1, "paging");
        } else {
            notifyDataSetChanged();
        }
    }

    public void setStories(List<StoriesAdapter.Group> groups) {
        storyGroups = groups == null ? new ArrayList<>() : groups;
        if (showHeader) notifyItemChanged(0);
    }

    // ---- live + PYMK + Featured Reels rows ----
    private final java.util.List<Models.User> pymkUsers = new ArrayList<>();
    private final java.util.List<Models.Reel> featuredReels = new ArrayList<>();
    private static int featuredReelRotationCursor = (int) ((System.currentTimeMillis() / 1000L) & 0x3FFF);
    private final java.util.List<java.util.Map<String, Object>> activeLives = new ArrayList<>();
    private android.speech.tts.TextToSpeech tts;

    public void advanceFeaturedReelRotation() {
        featuredReelRotationCursor++;
        if (showHeader && !posts.isEmpty()) {
            notifyItemChanged(offset() + slotForPostIndex(0), "DISCOVERY_SECTION");
        }
    }

    public void setPymk(java.util.List<Models.User> users) {
        if ((users == null || users.isEmpty()) && pymkUsers.isEmpty()) return;
        pymkUsers.clear();
        if (users != null) pymkUsers.addAll(users);
        if (showHeader) {
            if (!posts.isEmpty()) {
                notifyItemChanged(offset() + slotForPostIndex(0), "DISCOVERY_SECTION");
            }
            notifyItemChanged(0);
        }
    }

    /**
     * Sets the featured Reel pool for the Home Feed showcase card.
     *
     * The Home Feed performs ZERO view-counter work on purpose: no views request, no D1 read, no D1
     * write, no KV read or write - not on load, not on scroll, not on re-bind. The card shows the
     * Reel, its author and the watch prompt; it does not show a view number. Likes, comments, posts
     * and Reel playback are untouched.
     */
    public void setFeaturedReels(java.util.List<Models.Reel> reels) {
        if ((reels == null || reels.isEmpty()) && featuredReels.isEmpty()) return;
        featuredReels.clear();
        if (reels != null) featuredReels.addAll(reels);
        if (showHeader && !posts.isEmpty()) {
            notifyItemChanged(offset() + slotForPostIndex(0), "DISCOVERY_SECTION");
        }
    }

    public void setLives(java.util.List<java.util.Map<String, Object>> lives) {
        if ((lives == null || lives.isEmpty()) ? activeLives.isEmpty() : activeLives.equals(lives)) return;
        activeLives.clear();
        if (lives != null) activeLives.addAll(lives);
        if (showHeader) notifyItemChanged(0);
    }

    private int offset() { return showHeader ? 1 : 0; }
    private int footerCount() { return showFooter ? 1 : 0; }

    // ---- 📢 Google AdMob Feed Native Ad Slots (`ca-app-pub-3387480177023669/4957447582`) ----
    private static final int NATIVE_AD_EVERY_N_POSTS = 3;
    private static final int NATIVE_AD_STEP = NATIVE_AD_EVERY_N_POSTS + 1; // 3 posts + 1 Native Ad = 4

    private String nativeAdUnitId = com.friendbook.social.core.AdsConfig.feedNativeId();
    private boolean adsEnabled = com.friendbook.social.core.AdsConfig.nativeAdsEnabled();

    public void setAdsConfig(String id, boolean enabled) {
        nativeAllowedByHost = enabled;
        applyAdsConfig(id, enabled);
    }

    private void applyAdsConfig(String id, boolean enabled) {
        String cleanId = com.friendbook.social.core.AdsConfig.isRealProductionUnit(id)
                ? id.trim()
                : com.friendbook.social.core.AdsConfig.FEED_NATIVE_ID;
        boolean nextEnabled = enabled && !cleanId.isEmpty()
                && com.friendbook.social.core.ConsentManager.canRequestAds(activity);
        // A pool request may have been skipped during cold start (consent/SDK/
        // foreground not ready). Re-arm it on every visible Home activation,
        // even when the remote settings values themselves did not change.
        if (nextEnabled) com.friendbook.social.core.AdsConfig.ensureFeedPoolReplenished(activity);
        if (cleanId.equals(nativeAdUnitId) && nextEnabled == adsEnabled) {
            notifyAdSlotsOnly();
            return;
        }
        List<Long> before=rowIds();
        nativeAdUnitId = cleanId;
        adsEnabled = nextEnabled;
        dispatchRowDiff(before,true);
    }

    /** Never rebind or resize Ad slots mid-scroll — slots bind cleanly inside onBindViewHolder with zero layout jump! */
    public void notifyAdSlotsOnly() {
        // Intentional no-op during feed scroll to prevent mid-scroll height jumps & NativeAdView rebind stalls.
    }

    /** Triggers fresh Native Ad requests on Feed refresh — rotates in preloaded ads from pool. */
    public void refreshSponsoredAds() {
        if (!adsActive()) return;
        com.friendbook.social.core.AdsConfig.clearFeedSlotAds(null);
        for (int slot = 0; slot < getItemCount() - offset() - footerCount(); slot++)
            if (isAdSlot(slot)) notifyItemChanged(offset() + slot);
        com.friendbook.social.core.AdsConfig.ensureFeedPoolReplenished(activity);
    }

    public void clearCachedNativeAds() {
        // Fresh-load architecture: no shared NativeAd cache is retained.
    }

    private boolean adsActive() {
        return adsEnabled
                && nativeAdUnitId != null
                && !nativeAdUnitId.isEmpty();
    }

    private int adCount() {
        if (standaloneAdSlotOrdinal >= 0) return 1;
        if (!adsActive() || posts.size() < NATIVE_AD_EVERY_N_POSTS) return 0;
        return posts.size() / NATIVE_AD_EVERY_N_POSTS;
    }

    /** Does this feed slot (after the header) hold a Native Ad (after every 3 posts)? */
    private boolean isAdSlot(int slot) {
        if (standaloneAdSlotOrdinal >= 0) return slot == 0;
        if (!adsActive() || posts.size() < NATIVE_AD_EVERY_N_POSTS) return false;
        return ((slot + 1) % NATIVE_AD_STEP == 0)
                && ((slot / NATIVE_AD_STEP) < adCount());
    }

    private int postIndexForSlot(int slot) {
        if (!adsActive() || posts.size() < NATIVE_AD_EVERY_N_POSTS) return slot;
        return slot - ((slot + 1) / NATIVE_AD_STEP);
    }

    private int slotCount() {
        if (standaloneAdSlotOrdinal >= 0) return 1;
        return posts.size() + adCount();
    }

    @Override public int getItemCount() { return offset() + slotCount() + footerCount(); }

    @Override public int getItemViewType(int position) {
        if (showHeader && position == 0) return VT_HEADER;
        if (showFooter && position == getItemCount() - 1) return VT_FOOTER;
        int slot = position - offset();
        if (isAdSlot(slot)) {
            int adSlotOrdinal = standaloneAdSlotOrdinal >= 0
                    ? standaloneAdSlotOrdinal
                    : Math.max(0, slot / NATIVE_AD_STEP);
            return VT_AD + (adSlotOrdinal % 16);
        }
        return VT_POST;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        Context c = parent.getContext();
        if (viewType == VT_HEADER) return new HeaderVH(c);
        if (viewType == VT_FOOTER) return new FooterVH(c);
        if (viewType >= VT_AD) return new AdVH(parent, this);
        return new PostVH(c);
    }



    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder h, int position,
                                 @NonNull List<Object> payloads) {
        if (!payloads.isEmpty() && h instanceof PostVH) {
            int idx = postIndexForSlot(position - offset());
            if (idx >= 0 && idx < posts.size()) {
                Models.Post p = posts.get(idx);
                PostVH vh = (PostVH) h;
                if (payloads.contains("DISCOVERY_SECTION")) {
                    bindFirstPostDiscoverySection(activity, vh, idx);
                    if (payloads.size() == 1) return;
                }
                Reactions.hydrateFromPostInstant(p);
                int totalLikes = com.friendbook.social.core.FastCache.getReactionTotal(p.id, p.likes);
                String myReact = Reactions.resolveCurrentUserReaction(p);
                renderReactionBar(activity, vh, p, myReact, totalLikes);
                if (payloads.contains("META_ONLY")) {
                    bindInlineComments(activity, vh, p);
                }
                return;
            }
        }
        super.onBindViewHolder(h, position, payloads);
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder h, int position) {
        if (h instanceof HeaderVH) {
            HeaderVH hh = (HeaderVH) h;
            hh.storiesAdapter.setData(storyGroups);
            hh.moreStories.setVisibility(host!=null && host.hasMoreStories()?View.VISIBLE:View.GONE);
            hh.moreStories.setOnClickListener(v -> { if(host!=null) host.loadMoreStories(); });
            hh.storiesAdapter.listener = new StoriesAdapter.Listener() {
                @Override public void onGroup(StoriesAdapter.Group g) { if (host != null) host.openStoryGroup(g); }
                @Override public void onCreate() { if (host != null) host.createStory(); }
                @Override public void onFindFriends() {
                    if (host != null) host.openFindFriends();
                }
            };
            Ui.avatar(activity, hh.composeAvatar, Fb.myPhoto());
            String myFull = Fb.myName();
            String first = (myFull != null && !myFull.trim().isEmpty())
                    ? myFull.trim().split("\\s+")[0] : "";
            hh.composeHint.setText(first.isEmpty() || "FriendBook".equalsIgnoreCase(first)
                    ? "What's on your mind?"
                    : "What's on your mind, " + first + "?");
            // 🔴 live rooms + ALWAYS-VISIBLE Go-Live & Live Hub bar!
            hh.goLiveBtn.setOnClickListener(v -> {
                Intent li = new Intent(activity, com.friendbook.social.live.LiveActivity.class);
                li.putExtra("host", true);
                activity.startActivity(li);
            });
            hh.liveBox.setVisibility(View.VISIBLE);
            hh.liveCards.removeAllViews();
            hh.liveCards.setVisibility(activeLives.isEmpty() ? View.GONE : View.VISIBLE);
            // 👥 People You May Know is shown right AFTER Post #1 on the Home Feed (only fallback here if feed has 0 posts)
            boolean showHeaderPymk = posts.isEmpty() && !pymkUsers.isEmpty();
            hh.pymkBox.setVisibility(showHeaderPymk ? View.VISIBLE : View.GONE);
            hh.pymkCards.removeAllViews();
            if (showHeaderPymk) for (final Models.User u : pymkUsers) {
                LinearLayout card = Ui.col(activity);
                card.setGravity(Gravity.CENTER_HORIZONTAL);
                card.setBackground(Ui.roundStroke(activity, Ui.card(activity), 12, Ui.div(activity), 1));
                Ui.pad(card, 10, 10, 10, 10);
                ImageView av = new ImageView(activity);
                Ui.avatar(activity, av, u.photoUrl);
                int s2 = Ui.dp(activity, 56);
                LinearLayout.LayoutParams avp = new LinearLayout.LayoutParams(s2, s2);
                avp.gravity = Gravity.CENTER;
                card.addView(av, avp);
                TextView nm = Ui.tvBold(activity, u.displayName == null ? "User" : u.displayName, 12, Ui.txt(activity));
                nm.setSingleLine(true);
                nm.setMaxWidth(Ui.dp(activity, 104));
                nm.setPadding(0, Ui.dp(activity, 6), 0, Ui.dp(activity, 6));
                card.addView(nm);
                TextView addBtn = Ui.roundChip(activity, "＋ Add Friend", Ui.BLUE, 0xFFFFFFFF, 11);
                Ui.pad(addBtn, 10, 5, 10, 5);
                addBtn.setOnClickListener(v -> sendQuickFriendRequest(u, addBtn));
                card.addView(addBtn);
                av.setOnClickListener(v -> { if (host != null) host.openProfile(u.uid); });
                nm.setOnClickListener(v -> { if (host != null) host.openProfile(u.uid); });
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(Ui.dp(activity, 118), -2);
                cp.setMargins(Ui.dp(activity, 4), Ui.dp(activity, 2), Ui.dp(activity, 4), Ui.dp(activity, 4));
                hh.pymkCards.addView(card, cp);
            }
            for (final java.util.Map<String, Object> live : activeLives) {
                LinearLayout card = Ui.col(activity);
                card.setGravity(Gravity.CENTER);
                card.setBackground(Ui.roundStroke(activity, Ui.inputBg(activity), 14, 0x55E41E3F, 1));
                Ui.pad(card, 12, 8, 12, 8);
                ImageView av = new ImageView(activity);
                String liveAv = Format.str(live, "hostPhotoUrl");
                if (liveAv.isEmpty()) liveAv = Format.str(live, "hostPhoto");
                Ui.avatar(activity, av, liveAv);
                int s = Ui.dp(activity, 46);
                FrameLayout ring = new FrameLayout(activity);
                ring.setBackground(Ui.roundStroke(activity, 0x00000000, 30, 0xFFE41E3F, 2));
                Ui.pad(ring, 2, 2, 2, 2);
                ring.addView(av, new FrameLayout.LayoutParams(s, s, Gravity.CENTER));
                LinearLayout.LayoutParams avp = new LinearLayout.LayoutParams(-2, -2);
                avp.gravity = Gravity.CENTER;
                card.addView(ring, avp);
                TextView nm = Ui.tvBold(activity, Format.strOr(live, "hostName", "Live"), 11, Ui.txt(activity));
                nm.setSingleLine(true);
                nm.setMaxWidth(Ui.dp(activity, 88));
                nm.setPadding(0, Ui.dp(activity, 3), 0, Ui.dp(activity, 2));
                card.addView(nm);
                int vCnt = Math.max(1, Math.max(Format.intOf(live, "viewers"), Format.intOf(live, "viewerCount")));
                card.addView(com.friendbook.social.core.StudioVectorIcons.iconChip(activity, "dot", Format.count(vCnt),
                        9f, 0xFFE41E3F, 0xFFFFFFFF, 0xFFFFFFFF));
                final String lid = Format.str(live, "_id");
                final String hostId = Format.str(live, "hostId");
                card.setOnClickListener(v -> {
                    Intent li = new Intent(activity, com.friendbook.social.live.LiveActivity.class);
                    li.putExtra("live_id", lid);
                    li.putExtra("host_id", hostId);
                    activity.startActivity(li);
                });
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2);
                cp.setMargins(Ui.dp(activity, 4), Ui.dp(activity, 2), Ui.dp(activity, 4), Ui.dp(activity, 4));
                hh.liveCards.addView(card, cp);
            }
        } else if (h instanceof FooterVH) {
            FooterVH fh = (FooterVH) h;
            boolean more = host != null && host.hasMore();
            boolean loading=host!=null && host.isLoadingMore(), retry=host!=null && host.hasPageError();
            fh.spinner.setVisibility(loading?View.VISIBLE:View.GONE);
            fh.more.setVisibility(!loading && host!=null && (retry || (more && !host.automaticPaging()))?View.VISIBLE:View.GONE);
            fh.more.setText(retry?"Tap to continue loading":"Load more posts");
            fh.end.setVisibility(more || loading || retry?View.GONE:View.VISIBLE);
            // Never leave a blank white feed unexplained — say WHY it's empty
            fh.end.setText(posts.isEmpty()
                    ? "😴 No posts to show yet.\nPull down to refresh.\nIf posts exist but stay missing, check the internet & try re-login."
                    : "You're all caught up 🎉");
            fh.more.setOnClickListener(v -> { if (host != null) host.loadMore(); });
        } else if (h instanceof AdVH) {
            int adSlotOrdinal = standaloneAdSlotOrdinal >= 0
                    ? standaloneAdSlotOrdinal
                    : Math.max(0, (position - offset()) / NATIVE_AD_STEP);
            ((AdVH) h).loadFreshFeedNativeAd(nativeAdUnitId, adSlotOrdinal, standaloneAdSlotOrdinal >= 0);
        } else {
            // Guard: realtime list swaps between measure & bind must not crash the feed.
            // A broken post gets a small placeholder card — NEVER an invisible one
            // (invisible cards made the home feed look like a blank white screen).
            int idx = postIndexForSlot(position - offset());
            if (idx < 0 || idx >= posts.size()) {
                showBrokenCard((PostVH) null, null);
                return;
            }
            try {
                PostVH holder = (PostVH) h;
                holder.bannerPostId = posts.get(idx).id;
                bindPost(holder, posts.get(idx));
                if (feedBanners != null && attachedBannerPosts.contains(holder)) showFeedBanner(holder);
                bindFirstPostDiscoverySection(activity, (PostVH) h, idx);
            } catch (Throwable t) {
                android.util.Log.e("HomeFeed", "bindPost failed for "
                        + (idx < posts.size() ? String.valueOf(posts.get(idx).id) : idx) + ": " + t);
                showBrokenCard((PostVH) h, posts.get(idx));
            }
        }
    }

    /**
     * One-time Facebook-style Discovery Section right AFTER Post #1 on the Home Feed (`idx == 0`):
     *   1. "People You May Know" horizontal suggestion cards with `👤+ Add friend` & `See all ›`
     *   2. "🎬 Reels" tall vertical rounded video preview card with centered `▶` play button & `👁` view counter
     *      (tapping opens the Reels tab!).
     * Never repeats on subsequent posts (`idx > 0`).
     */
    private void bindFirstPostDiscoverySection(Context c, PostVH vh, int postIdx) {
        if (vh == null || vh.firstPostDiscoveryBox == null) return;
        if (!showHeader || standaloneAdSlotOrdinal >= 0 || postIdx != 0) {
            vh.firstPostDiscoveryBox.setVisibility(View.GONE);
            return;
        }
        vh.firstPostDiscoveryBox.setVisibility(View.VISIBLE);
        discoveryViewport=vh.firstPostDiscoveryBox;
        discoveryViewport.post(this::requestVisibleDiscovery);

        // 1. Bind Facebook-Style "People You May Know" horizontal cards
        vh.firstPostPymkRow.removeAllViews();
        if (!pymkUsers.isEmpty()) {
            for (final Models.User u : pymkUsers) {
                if (u == null) continue;
                LinearLayout card = Ui.col(c);
                card.setBackground(Ui.roundStroke(c, Ui.card(c), 12, Ui.div(c), 1));
                card.setClipToOutline(true);

                ImageView photoIv = new ImageView(c);
                photoIv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                photoIv.setBackgroundColor(Ui.inputBg(c));
                if (Ui.hasRealPhoto(u.photoUrl)) {
                    Ui.img(c, photoIv, u.photoUrl);
                } else {
                    Ui.avatar(c, photoIv, u.photoUrl);
                }
                card.addView(photoIv, new LinearLayout.LayoutParams(-1, Ui.dp(c, 144)));

                LinearLayout infoBox = Ui.col(c);
                Ui.pad(infoBox, 10, 8, 10, 10);
                TextView nm = Ui.tvBold(c, u.displayName == null || u.displayName.isEmpty() ? "User" : u.displayName, 14, Ui.txt(c));
                nm.setSingleLine(true);
                nm.setEllipsize(android.text.TextUtils.TruncateAt.END);
                infoBox.addView(nm);

                TextView sub = Ui.tv(c, "Suggested for you", 11.5f, Ui.sub(c));
                sub.setSingleLine(true);
                sub.setPadding(0, Ui.dp(c, 2), 0, Ui.dp(c, 8));
                infoBox.addView(sub);

                final TextView addBtn = Ui.tvBold(c, "👤+  Add friend", 13, Ui.BLUE);
                addBtn.setGravity(Gravity.CENTER);
                addBtn.setBackground(Ui.roundStroke(c, Ui.isDark(c) ? 0x221877F2 : 0xFFE7F3FF, 8, Ui.BLUE, 1));
                Ui.pad(addBtn, 10, 7, 10, 7);
                addBtn.setOnClickListener(v -> sendQuickFriendRequest(u, addBtn));
                infoBox.addView(addBtn, new LinearLayout.LayoutParams(-1, -2));

                card.addView(infoBox, new LinearLayout.LayoutParams(-1, -2));
                View.OnClickListener openProf = v -> { if (host != null) host.openProfile(u.uid); };
                photoIv.setOnClickListener(openProf);
                nm.setOnClickListener(openProf);

                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(Ui.dp(c, 162), -2);
                cp.setMargins(Ui.dp(c, 5), Ui.dp(c, 2), Ui.dp(c, 5), Ui.dp(c, 4));
                vh.firstPostPymkRow.addView(card, cp);
            }
        } else {
            LinearLayout findCard = Ui.col(c);
            findCard.setGravity(Gravity.CENTER);
            findCard.setBackground(Ui.roundStroke(c, Ui.card(c), 12, Ui.div(c), 1));
            Ui.pad(findCard, 18, 16, 18, 16);
            TextView title = Ui.tvBold(c, "Discover People You May Know", 13.5f, Ui.txt(c));
            findCard.addView(title);
            TextView findBtn = Ui.tvBold(c, "👤+  Find friends", 13, Ui.BLUE);
            findBtn.setGravity(Gravity.CENTER);
            findBtn.setBackground(Ui.roundStroke(c, Ui.isDark(c) ? 0x221877F2 : 0xFFE7F3FF, 8, Ui.BLUE, 1));
            Ui.pad(findBtn, 14, 7, 14, 7);
            LinearLayout.LayoutParams fbp = new LinearLayout.LayoutParams(-2, -2);
            fbp.topMargin = Ui.dp(c, 8);
            findBtn.setOnClickListener(v -> { if (host != null) host.openFindFriends(); });
            findCard.addView(findBtn, fbp);
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(Ui.dp(c, 240), -2);
            cp.setMargins(Ui.dp(c, 6), Ui.dp(c, 2), Ui.dp(c, 6), Ui.dp(c, 4));
            vh.firstPostPymkRow.addView(findCard, cp);
        }

        // 2. Bind Facebook-Style "🎬 Reels" Vertical Video Showcase Card (rotates viral & fresh Reels; no view number, no counter read)
        final Models.Reel featured = pickFeaturedReel();
        String posterUrl = resolveFeaturedReelPosterUrl(featured);
        if (posterUrl != null && !posterUrl.isEmpty()) {
            vh.firstPostReelThumbIv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            Ui.img(c, vh.firstPostReelThumbIv, posterUrl);
        } else {
            try { com.bumptech.glide.Glide.with(c.getApplicationContext()).clear(vh.firstPostReelThumbIv); } catch (Throwable ignored) {}
            vh.firstPostReelThumbIv.setImageDrawable(Ui.round(c, 0xFF18191A, 0));
        }
        // No view number on the Home Feed card: showing one would need a counter read, and the Home
        // Feed must cost nothing (no API call, no D1, no KV). The Reel still rotates to a fresh viral
        // video - pickFeaturedReel() scores the stored model fields already in memory.
        if (featured != null && featured.authorName != null && !featured.authorName.isEmpty()) {
            vh.firstPostReelCaptionTv.setText(featured.authorName + "  ·  Watch Reels ›");
        } else {
            vh.firstPostReelCaptionTv.setText("Tap to watch Reels ›");
        }
        View.OnClickListener openReelsClick = v -> {
            if (host != null) host.openReelsTab(featured);
        };
        vh.firstPostReelCard.setOnClickListener(openReelsClick);
        vh.firstPostReelPreviewBox.setOnClickListener(openReelsClick);
    }

    private Models.Reel pickFeaturedReel() {
        java.util.List<Models.Reel> pool = new ArrayList<>();
        java.util.Set<String> seenIds = new java.util.HashSet<>();
        for (Models.Reel r : featuredReels) {
            if (r != null && r.id != null && !r.id.isEmpty() && r.videoUrl != null && !r.videoUrl.isEmpty()
                    && seenIds.add(r.id)) {
                pool.add(r);
            }
        }
        for (Models.Post p : posts) {
            if (p != null && p.id != null && "video".equals(p.mediaType)
                    && p.mediaUrl != null && !p.mediaUrl.isEmpty() && seenIds.add(p.id)) {
                pool.add(Models.Reel.fromVideoPost(p));
            }
        }
        if (pool.isEmpty()) return null;
        // Sort by viral engagement (real views + likes + comments + shares + favorites) + recency
        java.util.Collections.sort(pool, (a, b) -> {
            long scoreA = (long) a.views * 3L + (long) a.likes * 5L + (long) a.comments * 6L
                    + (long) a.shares * 8L + (long) a.favorites * 6L;
            long scoreB = (long) b.views * 3L + (long) b.likes * 5L + (long) b.comments * 6L
                    + (long) b.shares * 8L + (long) b.favorites * 6L;
            if (scoreB != scoreA) return Long.compare(scoreB, scoreA);
            return Long.compare(b.createdAt, a.createdAt);
        });
        int idx = Math.abs(featuredReelRotationCursor) % pool.size();
        return pool.get(idx);
    }

    private String resolveFeaturedReelPosterUrl(Models.Reel r) {
        if (r != null) {
            String derived = com.friendbook.social.reels.ReelVideoCache.deriveThumbUrl(
                    r.videoUrl == null ? "" : r.videoUrl,
                    r.thumbUrl == null ? "" : r.thumbUrl);
            if (derived != null && !derived.isEmpty()) return derived;
            if (Ui.hasRealPhoto(r.authorPhoto)) return r.authorPhoto;
        }
        for (int i = 1; i < posts.size(); i++) {
            Models.Post p = posts.get(i);
            if (p == null) continue;
            if (p.mediaUrls != null && !p.mediaUrls.isEmpty() && Ui.hasRealPhoto(p.mediaUrls.get(0))) {
                return p.mediaUrls.get(0);
            }
            if ("image".equals(p.mediaType) && Ui.hasRealPhoto(p.mediaUrl)) {
                return p.mediaUrl;
            }
        }
        if (!posts.isEmpty() && posts.get(0) != null && Ui.hasRealPhoto(posts.get(0).authorPhoto)) {
            return posts.get(0).authorPhoto;
        }
        return "";
    }

    /** Renders a minimal "something went wrong with this post" card instead of hiding it. */
    private void showBrokenCard(PostVH vh, Models.Post p) {
        if (vh == null) return;
        try {
            vh.image.setImageDrawable(null);
            vh.image.setVisibility(View.GONE);
            vh.playBadge.setVisibility(View.GONE);
            vh.pageBadge.setVisibility(View.GONE);
            vh.mediaWrap.setVisibility(View.GONE);
            if (vh.specialBox != null) vh.specialBox.setVisibility(View.GONE);
            if (vh.firstPostDiscoveryBox != null) vh.firstPostDiscoveryBox.setVisibility(View.GONE);
            vh.pollBox.setVisibility(View.GONE);
            vh.sharedBox.setVisibility(View.GONE);
            vh.tick.setVisibility(View.GONE);
            vh.name.setText(p != null && p.authorName != null ? p.authorName : "friendbook");
            vh.meta.setText(p != null ? Format.ago(p.createdAt) : "");
            vh.content.setVisibility(View.VISIBLE);
            vh.content.setText("⚠ This post couldn't be displayed.\nReport it via shake-to-feedback.");
            vh.content.setTextColor(Ui.sub(activity));
            vh.content.setTextSize(14);
            renderReactionBar(activity, vh, p != null ? p : new Models.Post(), null, 0);
            if (vh.reactSummaryWrap != null) {
                vh.reactSummaryWrap.setVisibility(View.GONE);
            }
            // placeholder cards must still respond — comment/share/⋮ stay usable
            if (p != null) {
                vh.comment.setOnClickListener(v -> { if (host != null) host.openComments(p); });
                vh.content.setOnClickListener(v -> { if (host != null) host.openComments(p); });
                vh.share.setOnClickListener(v -> shareDialog(p));
                vh.more.setOnClickListener(v -> postMenu(vh.more, p));
                vh.like.setOnClickListener(v -> {
                    Ui.haptic(v);
                    Reactions.tapLike(activity, p);
                    renderReactionBar(activity, vh, p,
                            Reactions.resolveCurrentUserReaction(p),
                            com.friendbook.social.core.FastCache.getReactionTotal(p.id, p.likes));
                    animateLikePop(vh);
                });
                vh.like.setOnLongClickListener(null);
            }
        } catch (Throwable ignored) { }
    }

    /**
     * #hashtags aur @mentions ko friendbook jaisa blue+bold style karo.
     * CRITICAL: regex compile per-device fail ho sakta hai (older ICU regex engines
     * reject some script properties) — pattern is precompiled ONCE in a guard and
     * ANY failure falls back to plain text. A styling helper must never break a post.
     */
    private static java.util.regex.Pattern TAG_PATTERN;

    private static java.util.regex.Pattern tagPattern() {
        if (TAG_PATTERN == null) {
            java.util.regex.Pattern tp = null;
            // unicode letters/digits (covers Urdu/Arabic) — works on modern ICU
            try { tp = java.util.regex.Pattern.compile("([#@])([\\p{L}\\p{N}_]+)"); }
            catch (Throwable t) {
                // plain-ASCII fallback for engines without \p{L}
                try { tp = java.util.regex.Pattern.compile("([#@])([A-Za-z0-9_]+)"); }
                catch (Throwable ignored) { tp = java.util.regex.Pattern.compile("a^"); } // never matches
            }
            TAG_PATTERN = tp;
        }
        return TAG_PATTERN;
    }

    static CharSequence styleHashtags(Context ctx, String text) {
        if (text == null || text.isEmpty()) return "";
        if (text.indexOf('#') < 0 && text.indexOf('@') < 0 && text.indexOf('.') < 0 && text.indexOf(':') < 0) {
            return text;
        }
        try {
            android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder(text);
            if (text.indexOf('#') >= 0 || text.indexOf('@') >= 0) {
                java.util.regex.Matcher m = tagPattern().matcher(text);
                while (m.find()) {
                    sb.setSpan(new android.text.style.ForegroundColorSpan(Ui.BLUE), m.start(), m.end(),
                            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    sb.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                            m.start(), m.end(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
            if (text.indexOf('.') >= 0 || text.indexOf(':') >= 0) {
                java.util.regex.Matcher um = android.util.Patterns.WEB_URL.matcher(text);
                while (um.find()) {
                    final String url = um.group();
                    sb.setSpan(new android.text.style.ClickableSpan() {
                        @Override public void onClick(@NonNull View widget) {
                            Ui.openUrl(ctx, url.startsWith("http") ? url : "https://" + url);
                        }
                    }, um.start(), um.end(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
            }
            return sb;
        } catch (Throwable t) {
            return text; // plain post text — styling is optional, the post is not
        }
    }

    private String firstName() {
        String n = Fb.myName();
        int i = n.indexOf(' ');
        return i > 0 ? n.substring(0, i) : n;
    }

    @Override public void onViewAttachedToWindow(@NonNull RecyclerView.ViewHolder holder) {
        super.onViewAttachedToWindow(holder);
        if (feedBanners != null && holder instanceof PostVH) {
            PostVH post = (PostVH) holder;
            attachedBannerPosts.add(post);
            showFeedBanner(post);
            post.itemView.post(this::refreshFeedBannerVisibility);
        }
    }

    @Override public void onViewDetachedFromWindow(@NonNull RecyclerView.ViewHolder holder) {
        if (feedBanners != null && holder instanceof PostVH) {
            PostVH post = (PostVH) holder;
            attachedBannerPosts.remove(post);
            feedBanners.detach(post.feedBanner);
        }
        super.onViewDetachedFromWindow(holder);
    }

    @Override
    public void onViewRecycled(@NonNull RecyclerView.ViewHolder h) {
        super.onViewRecycled(h);
        if (h instanceof AdVH) ((AdVH) h).onRecycled();
        if (h instanceof PostVH) {
            PostVH vh = (PostVH) h;
            if (vh.reactReg != null) { vh.reactReg.remove(); vh.reactReg = null; }
            vh.image.setImageDrawable(null);
            vh.image.setOnClickListener(null);
            vh.mediaWrap.setOnClickListener(null);
            vh.playBadge.setVisibility(View.GONE);
            vh.pageBadge.setVisibility(View.GONE);
        }
    }

    // ================= POST BIND =================

    private void bindPost(PostVH vh, Models.Post p) {
        Context c = activity;
        if (showHeader && p != null && p.id != null) {
            com.friendbook.social.core.FeedAlgorithm.recordPostImpression(c, p.id);
            if ("video".equals(p.mediaType)) {
                com.friendbook.social.core.FeedAlgorithm.recordVideoImpression(c, p.id);
            }
        }

        // ---------- header: 40dp circular avatar · bold name · gray time below · ⋮ ----------
        boolean pagePost = p.isPagePost();
        boolean hasFeeling = p.feeling != null && !p.feeling.isEmpty();
        Models.User author = pagePost || p.authorId == null ? null
                : com.friendbook.social.core.FastCache.getUser(p.authorId);
        String photo = pagePost && p.pagePhoto != null && !p.pagePhoto.isEmpty() ? p.pagePhoto
                : author != null && author.photoUrl != null && !author.photoUrl.isEmpty() ? author.photoUrl : p.authorPhoto;
        Ui.avatar(c, vh.avatar, photo);
        String currentName = author != null && author.displayName != null && !author.displayName.isEmpty()
                ? author.displayName : p.authorName;
        String baseAuthor = pagePost ? ("🚩 " + p.pageName) : (currentName == null || currentName.isEmpty() ? "User" : currentName);
        String nameLine = baseAuthor + (hasFeeling ? " is feeling " + p.feeling : "");
        if (p.taggedNames != null && !p.taggedNames.isEmpty()) {
            nameLine += " — with " + p.taggedNames.get(0)
                    + (p.taggedNames.size() > 2 ? " and " + (p.taggedNames.size() - 1) + " others"
                    : p.taggedNames.size() == 2 ? " and " + p.taggedNames.get(1) : "");
        }
        if (Fb.me != null && Fb.me.favoriteUids != null && Fb.me.favoriteUids.contains(p.authorId))
            nameLine = "⭐ " + nameLine; // favorite friends stand out (they also sort first)
        vh.name.setText(nameLine);
        vh.tick.setImageDrawable(null);
        if (p.authorTickLevel != null && !"none".equals(p.authorTickLevel)) {
            vh.tick.setVisibility(View.VISIBLE);
            vh.tick.setImageResource(com.friendbook.social.core.Icons.badgeFor(p.authorTickLevel));
        } else {
            vh.tick.setVisibility(p.authorVerified ? View.VISIBLE : View.GONE);
            if (p.authorVerified) vh.tick.setImageResource(com.friendbook.social.R.drawable.ic_verified);
        }

        String icon = "🌐";
        if ("Friends".equalsIgnoreCase(p.privacy)) icon = "👥";
        if ("Only me".equalsIgnoreCase(p.privacy)) icon = "🔒";
        String meta = Format.ago(p.createdAt) + " · " + icon
                + (p.sharedFromId != null && !p.sharedFromId.isEmpty() ? " · shared" : "");
        if (p.location != null && !p.location.isEmpty()) meta += " · 📍 " + p.location;
        vh.meta.setText(meta);

        // ---------- taps FIRST — even if anything below fails, buttons stay alive ----------
        View.OnClickListener prof = v -> {
            if (pagePost) {
                Intent pi = new Intent(c, com.friendbook.social.social.PageDetailActivity.class);
                pi.putExtra("page_id", p.pageId);
                c.startActivity(pi);
            } else if (host != null) {
                host.openProfile(p.authorId);
            }
        };
        vh.avatar.setOnClickListener(prof);
        vh.avatar.setOnLongClickListener(v -> {
            String dpUrl = photo;
            if (dpUrl != null && !dpUrl.isEmpty()) {
                Intent fullDp = new Intent(c, FullscreenMediaActivity.class);
                fullDp.putExtra("type", "image");
                fullDp.putExtra("url", dpUrl);
                fullDp.putExtra("title", (pagePost ? p.pageName : p.authorName) + "'s Profile Picture");
                c.startActivity(fullDp);
                return true;
            }
            return false;
        });
        vh.name.setOnClickListener(prof);
        vh.like.setOnClickListener(v -> {
            if(!com.friendbook.social.core.InteractionCooldown.disableBriefly(v))return;
            Ui.haptic(v);
            Reactions.tapLike(c, p);
            renderReactionBar(c, vh, p,
                    Reactions.resolveCurrentUserReaction(p),
                    com.friendbook.social.core.FastCache.getReactionTotal(p.id, p.likes));
            animateLikePop(vh);
        });
        vh.like.setOnLongClickListener(v -> {
            Reactions.show(vh.like, type -> {
                Reactions.apply(c, p, type);
                renderReactionBar(c, vh, p,
                        Reactions.resolveCurrentUserReaction(p),
                        com.friendbook.social.core.FastCache.getReactionTotal(p.id, p.likes));
                animateLikePop(vh);
            });
            return true;
        });
        vh.comment.setOnClickListener(v -> { if (host != null) host.openComments(p); });
        vh.content.setOnClickListener(v -> { if (host != null) host.openComments(p); });
        vh.share.setOnClickListener(v -> shareDialog(p));
        vh.more.setOnClickListener(v -> postMenu(vh.more, p));
        if (vh.closeBtn != null) {
            vh.closeBtn.setVisibility(showHeader ? View.VISIBLE : View.GONE);
            vh.closeBtn.setOnClickListener(v -> {
                Prefs.hidePost(c, p.id);
                final int removedIdx = posts.indexOf(p);
                posts.remove(p);
                notifyDataSetChanged();
                new android.app.AlertDialog.Builder(c)
                        .setTitle("Post hidden")
                        .setMessage("We'll show fewer posts like this in your feed.")
                        .setPositiveButton("OK", null)
                        .setNeutralButton("Undo", (d, w) -> {
                            Prefs.unhidePost(c, p.id);
                            int insertAt = (removedIdx >= 0 && removedIdx <= posts.size()) ? removedIdx : 0;
                            posts.add(insertAt, p);
                            notifyDataSetChanged();
                        })
                        .show();
            });
        }

        // ---------- Special friendbook cards: Life Event / Q&A / Marketplace ----------
        vh.specialBox.removeAllViews();
        vh.specialBox.setVisibility(View.GONE);
        if (p.isLifeEvent()) {
            vh.specialBox.setVisibility(View.VISIBLE);
            LinearLayout le = Ui.col(c);
            le.setGravity(Gravity.CENTER);
            le.setBackground(Ui.roundStroke(c, Ui.inputBg(c), 12, Ui.BLUE, 1));
            Ui.pad(le, 14, 14, 14, 14);
            TextView ic = Ui.tv(c, p.lifeEventIcon == null || p.lifeEventIcon.isEmpty() ? "🎉" : p.lifeEventIcon, 34, Ui.BLUE);
            ic.setGravity(Gravity.CENTER);
            TextView tl = Ui.tvBold(c, p.lifeEventTitle == null || p.lifeEventTitle.isEmpty() ? "Life Event" : p.lifeEventTitle, 17, Ui.txt(c));
            tl.setGravity(Gravity.CENTER);
            le.addView(ic);
            le.addView(tl);
            vh.specialBox.addView(le);
        } else if (p.isQna()) {
            vh.specialBox.setVisibility(View.VISIBLE);
            TextView qBanner = Ui.tvBold(c, "❓ Q&A SESSION · Tap Comment to ask a question", 12, Ui.BLUE);
            qBanner.setGravity(Gravity.CENTER);
            qBanner.setBackground(Ui.round(c, Ui.inputBg(c), 8));
            Ui.pad(qBanner, 10, 6, 10, 6);
            qBanner.setOnClickListener(v -> { if (host != null) host.openComments(p); });
            vh.specialBox.addView(qBanner);
        } else if (p.isMarketplace()) {
            vh.specialBox.setVisibility(View.VISIBLE);
            LinearLayout mk = Ui.row(c);
            mk.setBackground(Ui.roundStroke(c, Ui.inputBg(c), 10, Ui.div(c), 1));
            Ui.pad(mk, 12, 10, 12, 10);
            LinearLayout mcol = Ui.col(c);
            mcol.addView(Ui.tvBold(c, (p.marketSold ? "🔴 SOLD · " : "🛒 ")
                    + (p.marketPrice == null || p.marketPrice.isEmpty() ? "For Sale" : p.marketPrice),
                    15, p.marketSold ? Ui.RED : 0xFF00A400));
            mcol.addView(Ui.tvBold(c, p.marketTitle == null ? "" : p.marketTitle, 14, Ui.txt(c)));
            mk.addView(mcol, new LinearLayout.LayoutParams(0, -2, 1));
            TextView openMk = Ui.roundChip(c, "View item", Ui.BLUE, 0xFFFFFFFF, 12);
            Ui.pad(openMk, 10, 6, 10, 6);
            mk.addView(openMk);
            mk.setOnClickListener(v -> c.startActivity(new Intent(c, com.friendbook.social.settings.MarketplaceActivity.class)));
            vh.specialBox.addView(mk);
        }

        // ---------- content: Colored Background Card OR plain 16sp text ----------
        boolean hasText = p.content != null && !p.content.isEmpty();
        boolean hasMediaAttachment = ("image".equals(p.mediaType) || "images".equals(p.mediaType) || "video".equals(p.mediaType))
                && ((p.mediaUrl != null && !p.mediaUrl.isEmpty()) || (p.mediaUrls != null && !p.mediaUrls.isEmpty()));
        boolean useBgCard = hasText && p.bgColor != 0 && !hasMediaAttachment && p.content.length() <= 280;
        vh.content.setVisibility(hasText ? View.VISIBLE : View.GONE);
        LinearLayout.LayoutParams clp = (LinearLayout.LayoutParams) vh.content.getLayoutParams();
        if (useBgCard) {
            int col = p.bgColor | 0xFF000000;
            vh.content.setBackground(Ui.gradient(col, shade(col, 0.58f), Ui.dp(c, 12)));
            vh.content.setTextColor(0xFFFFFFFF);
            vh.content.setTextSize(21 * Prefs.fontScale(c));
            vh.content.setTypeface(null, android.graphics.Typeface.BOLD);
            vh.content.setGravity(Gravity.CENTER);
            vh.content.setMinHeight(Ui.dp(c, 180));
            clp.setMargins(Ui.dp(c, 12), Ui.dp(c, 4), Ui.dp(c, 12), Ui.dp(c, 8));
            Ui.pad(vh.content, 20, 26, 20, 26);
            vh.content.setText(com.friendbook.social.core.Mentions.styled(p.content, p.mentions));
        } else {
            vh.content.setBackground(null);
            vh.content.setTextColor(Ui.txt(c));
            vh.content.setTextSize(16 * Prefs.fontScale(c));
            vh.content.setTypeface(null, android.graphics.Typeface.NORMAL);
            vh.content.setGravity(Gravity.START | Gravity.TOP);
            vh.content.setMinHeight(0);
            clp.setMargins(0, 0, 0, 0);
            Ui.pad(vh.content, 12, 2, 12, 8);
            CharSequence styled = hasText
                    ? com.friendbook.social.core.Mentions.styled(styleHashtags(c, p.content), p.mentions)
                    : "";
            vh.content.setText(styled);
        }
        vh.content.setLayoutParams(clp);

        // ---------- poll (unchanged logic, simple gray rows) ----------
        vh.pollBox.removeAllViews();
        vh.pollBox.setVisibility(p.isPoll() ? View.VISIBLE : View.GONE);
        if (p.isPoll()) {
            String meId = Fb.uid();
            int total = p.pollVotes != null ? p.pollVotes.size() : 0;
            java.util.Map<String, Integer> perOpt = new HashMap<>();
            if (p.pollVotes != null) {
                for (Long ix : p.pollVotes.values()) {
                    if (ix == null) continue;
                    Integer cur = perOpt.get(String.valueOf(ix.intValue()));
                    perOpt.put(String.valueOf(ix.intValue()), cur == null ? 1 : cur + 1);
                }
            }
            Integer myVote = p.pollVotes != null && meId != null && p.pollVotes.containsKey(meId)
                    ? (p.pollVotes.get(meId) == null ? null : p.pollVotes.get(meId).intValue()) : null;
            for (int i = 0; i < p.pollOptions.size(); i++) {
                final int idx = i;
                Integer count = perOpt.get(String.valueOf(i));
                int votes = count == null ? 0 : count;
                int pct = total == 0 ? 0 : Math.round(votes * 100f / total);
                boolean mine = myVote != null && myVote == i;
                TextView opt = new TextView(c);
                opt.setText((mine ? "✓ " : "") + p.pollOptions.get(i)
                        + (total > 0 ? "  —  " + pct + "% (" + votes + ")" : ""));
                opt.setTextSize(15);
                opt.setTextColor(mine ? Ui.BLUE : Ui.txt(c));
                if (mine) opt.setTypeface(null, android.graphics.Typeface.BOLD);
                opt.setBackground(Ui.roundStroke(c,
                        mine ? Ui.blend(Ui.BLUE, Ui.card(c), 0.18f) : Ui.inputBg(c), 8, Ui.div(c), 1));
                Ui.pad(opt, 12, 10, 12, 10);
                LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(-1, -2);
                olp.bottomMargin = Ui.dp(c, 8);
                opt.setLayoutParams(olp);
                opt.setOnClickListener(v -> votePoll(p, idx));
                vh.pollBox.addView(opt);
            }
            vh.pollBox.addView(Ui.tv(c, total + (total == 1 ? " vote" : " votes")
                    + " · tap to vote / again to undo", 11, Ui.sub(c)));
        }

        // ---------- shared embed (kept, plain gray box) ----------
        boolean isShared = p.sharedFromId != null && !p.sharedFromId.isEmpty();
        vh.sharedBox.setVisibility(isShared ? View.VISIBLE : View.GONE);
        if (isShared) {
            vh.sharedName.setText("Originally shared by "
                    + (p.sharedFromAuthor == null ? "" : p.sharedFromAuthor));
            vh.sharedContent.setText(p.sharedFromContent);
            vh.sharedBox.setOnClickListener(v -> {
                Models.Post orig = new Models.Post();
                orig.id = p.sharedFromId;
                if (host != null) host.openComments(orig);
            });
        }

        // ---------- media: ONE ImageView (fully null-safe) — match_parent × wrap_content ----------
        // pick the image: single photo or the first of a multi-photo album
        String imgUrl = null;
        if (p.mediaUrls != null) {
            for (String u : p.mediaUrls) if (u != null && !u.isEmpty()) { imgUrl = u; break; }
        }
        if (imgUrl == null && "image".equals(p.mediaType)
                && p.mediaUrl != null && !p.mediaUrl.isEmpty()) imgUrl = p.mediaUrl;
        final boolean isVideo = imgUrl == null && "video".equals(p.mediaType)
                && p.mediaUrl != null && !p.mediaUrl.isEmpty();
        final String fImg = imgUrl;

        vh.boundPhotoPost = p;
        vh.boundPhotoUrl = fImg;
        vh.image.setOnClickListener(null);
        vh.image.setOnTouchListener(null);
        vh.mediaWrap.setOnClickListener(null);
        vh.playBadge.setVisibility(View.GONE);
        vh.playBadge.setOnClickListener(null);
        vh.playBadge.setTextSize(44);
        vh.pageBadge.setVisibility(View.GONE);
        int targetMediaH = isVideo ? Ui.dp(c, 240) : (fImg != null ? Ui.dp(c, 420) : 0);
        ViewGroup.LayoutParams wp = vh.mediaWrap.getLayoutParams();
        if (wp.height != targetMediaH) {
            wp.height = targetMediaH;
            vh.mediaWrap.setLayoutParams(wp);
        }
        vh.mediaWrap.setBackgroundColor(Ui.isDark(c) ? 0xFF141518 : 0xFFF0F2F5);
        vh.mediaWrap.setVisibility((fImg != null || isVideo) ? View.VISIBLE : View.GONE);

        if (fImg != null) {
            vh.image.setVisibility(View.VISIBLE);
            vh.image.setScaleType(Prefs.fullPhotoDisplay(c)
                    ? ImageView.ScaleType.FIT_CENTER
                    : ImageView.ScaleType.CENTER_CROP);
            vh.playBadge.setBackgroundColor(0x99000000);
            loadRetryableFeedPhoto(c, vh, p, fImg);
            int album = p.mediaUrls != null ? p.mediaUrls.size() : 0;
            if (album > 1) {
                vh.pageBadge.setVisibility(View.VISIBLE);
                vh.pageBadge.setText(album + " photos");
            }
            vh.image.setOnTouchListener(vh.photoTouchListener);
        } else if (isVideo) {
            // Video posts: instant poster frame without decoding .mp4 files or doing disk I/O during scroll!
            vh.image.setVisibility(View.VISIBLE);
            String vThumb = com.friendbook.social.reels.ReelVideoCache.deriveThumbUrl(p.mediaUrl, "");
            if (!vThumb.isEmpty()) {
                Ui.imgFeed(c, vh.image, vThumb);
            } else {
                try { com.bumptech.glide.Glide.with(c.getApplicationContext()).clear(vh.image); } catch (Throwable ignored) {}
                vh.image.setImageDrawable(Ui.round(c, 0xFF18191A, 0));
            }
            // Poster only. Full media is requested by the user's tap, never by feed binding.
            vh.playBadge.setVisibility(View.VISIBLE);
            vh.playBadge.setBackgroundColor(0x66000000);
            vh.playBadge.setTextSize(15);
            vh.playBadge.setText("Tap to watch Reel");
            View.OnClickListener watchReel = v -> {
                if (!java.util.Objects.equals(p.mediaUrl, com.friendbook.social.core.R2VideoClient.fullPlaybackUrl(p.mediaUrl))) {
                    Intent full = new Intent(c, FullscreenMediaActivity.class);
                    full.putExtra("type", "video");
                    full.putExtra("url", p.mediaUrl);
                    full.putExtra("post_id", p.id);
                    c.startActivity(full);
                    return;
                }
                Intent i = new Intent(c, com.friendbook.social.reels.ReelPlayerActivity.class);
                i.putExtra("reel_id", p.id);
                i.putExtra("is_post", true);
                i.putExtra("video_url", p.mediaUrl);
                i.putExtra("author_id", p.authorId);
                i.putExtra("author_name", p.authorName);
                i.putExtra("author_photo", p.authorPhoto);
                i.putExtra("caption", p.content);
                i.putExtra("likes", p.likes);
                i.putExtra("comments", p.comments);
                i.putExtra("shares", p.shares);
                c.startActivity(i);
            };
            vh.playBadge.setOnClickListener(watchReel);
            vh.image.setOnClickListener(watchReel);
            vh.mediaWrap.setOnClickListener(watchReel);
        }

        // ---------- ⚡ 0.0ms Instant Reaction & Counter Render + Exact Subcollection Sync ----------
        if (vh.reactReg != null) { vh.reactReg.remove(); vh.reactReg = null; }
        vh.itemView.setTag(p.id);
        // Hydrate embedded post.reactionsMap BEFORE reading currentUserId's reaction!
        Reactions.hydrateFromPostInstant(p);
        int totalLikes = com.friendbook.social.core.FastCache.getReactionTotal(p.id, p.likes);
        String myReact = Reactions.resolveCurrentUserReaction(p);
        renderReactionBar(c, vh, p, myReact, totalLikes);
        bindInlineComments(c, vh, p);
        // Home-page enrichment is best-effort; other page types (profile/detail)
        // already provide authoritative summaries and must not fan out reads.
        if ((!feedEngagementInPage || fillMissingFeedEngagement)
                && com.friendbook.social.core.D1Client.enabled("posts")) {
            D1Reactions.loadFeedPost(c, p, () -> {
                if (!p.id.equals(vh.itemView.getTag())) return;
                renderReactionBar(c, vh, p, Reactions.resolveCurrentUserReaction(p),
                        com.friendbook.social.core.FastCache.getReactionTotal(p.id, p.likes));
                bindInlineComments(c, vh, p);
            });
        }

        // Render post counters/embedded own reaction without a 250-document reconciliation per bind.
        // Explicit reaction-detail screens retain their bounded lookups.
    }

    /**
     * 💬 Authentic friendbook Inline Multi-User Comments Preview + Quick Comment Pill right on Home Feed!
     * Uses pre-built ViewHolder rows (ZERO removeAllViews() / ZERO new View() during scroll!).
     */
    private void loadRetryableFeedPhoto(Context context, PostVH holder, Models.Post post, String url) {
        Ui.imgFeed(context, holder.image, url, () -> {
            if (holder.boundPhotoPost != post || !java.util.Objects.equals(holder.boundPhotoUrl, url)) return;
            holder.playBadge.setTextSize(14);
            holder.playBadge.setBackgroundColor(0xCC182438);
            holder.playBadge.setText("Photo couldn’t load · Tap to retry");
            holder.playBadge.setVisibility(View.VISIBLE);
            holder.playBadge.setOnClickListener(v -> {
                if (holder.boundPhotoPost != post || !java.util.Objects.equals(holder.boundPhotoUrl, url)) return;
                holder.playBadge.setVisibility(View.GONE);
                loadRetryableFeedPhoto(context, holder, post, url);
            });
        });
    }

    private void bindInlineComments(Context c, PostVH vh, Models.Post p) {
        if (vh.inlineCommentsBox == null) return;
        if (!showInlineComments || !Prefs.inlineFeedComments(c)) {
            vh.inlineCommentsBox.setVisibility(View.GONE);
            return;
        }
        vh.inlineCommentsBox.setVisibility(View.VISIBLE);

        List<Models.Comment> list = p.inlineComments != null ? p.inlineComments : java.util.Collections.emptyList();
        int total = Math.max(p.comments, list.size());

        // Show "View all X comments" link when more than 2 comments exist or comments need full open
        if (total > 2 || (total > 0 && list.isEmpty())) {
            vh.inlineViewAll.setText("View all " + total + (total == 1 ? " comment…" : " comments…"));
            vh.inlineViewAll.setOnClickListener(v -> { if (host != null) host.openComments(p); });
            vh.inlineViewAll.setVisibility(View.VISIBLE);
        } else {
            vh.inlineViewAll.setVisibility(View.GONE);
        }

        // Show up to the latest 2 comments using pre-built rows!
        int count = Math.min(2, list.size());
        int startIdx = list.size() - count;
        for (int slot = 0; slot < 2; slot++) {
            if (slot < count) {
                final Models.Comment cm = list.get(startIdx + slot);
                if (cm != null) {
                    vh.inlineRows[slot].setVisibility(View.VISIBLE);
                    Models.User cachedU = com.friendbook.social.core.FastCache.getUser(cm.authorId);
                    String uPhoto = (cachedU != null && cachedU.photoUrl != null && !cachedU.photoUrl.isEmpty())
                            ? cachedU.photoUrl : cm.authorPhoto;
                    String uName = (cachedU != null && cachedU.displayName != null && !cachedU.displayName.isEmpty())
                            ? cachedU.displayName : (cm.authorName == null || cm.authorName.isEmpty() ? "friendbook User" : cm.authorName);
                    Ui.avatar(c, vh.inlineAvs[slot], uPhoto);
                    vh.inlineAvs[slot].setOnClickListener(v -> { if (host != null) host.openProfile(cm.authorId); });

                    TextView authorT = vh.inlineAuthors[slot];
                    String authorLabel = (cm.pinned ? "📌 " : "") + uName;
                    if (cm.authorId != null && cm.authorId.equals(p.authorId)) {
                        authorT.setText(authorLabel + "  ◆ Creator");
                        authorT.setTextColor(0xFF1A73E8);
                    } else {
                        authorT.setText(authorLabel);
                        authorT.setTextColor(Ui.txt(c));
                    }
                    authorT.setOnClickListener(v -> { if (host != null) host.openProfile(cm.authorId); });

                    String bodyTxt = cm.content != null && !cm.content.isEmpty()
                            ? cm.content : (cm.imageUrl != null && !cm.imageUrl.isEmpty() ? "📷 Sent a photo" : "");
                    vh.inlineBodies[slot].setText(com.friendbook.social.core.Mentions.styled(bodyTxt, cm.mentions));
                    vh.inlineBubbles[slot].setOnClickListener(v -> { if (host != null) host.openComments(p); });
                    continue;
                }
            }
            vh.inlineRows[slot].setVisibility(View.GONE);
        }

        // Quick "Write a comment…" pill right below every post
        String myPhoto = Fb.myPhoto();
        if (vh.boundMyAvUrl == null || !vh.boundMyAvUrl.equals(myPhoto)) {
            vh.boundMyAvUrl = myPhoto;
            Ui.avatar(c, vh.inlineMyAv, myPhoto);
        }
        vh.inlineQuickRow.setOnClickListener(v -> { if (host != null) host.openComments(p); });
    }

    private static void animateLikePop(PostVH vh) {
        if (vh == null) return;
        View target = vh.likeIcon.getVisibility() == View.VISIBLE ? vh.likeIcon : vh.likeEmojiTv;
        target.setScaleX(0.78f);
        target.setScaleY(0.78f);
        target.animate().scaleX(1.16f).scaleY(1.16f).setDuration(110L)
                .withEndAction(() -> target.animate().scaleX(1f).scaleY(1f).setDuration(90L).start())
                .start();
    }

    private void renderReactionBar(Context c, PostVH vh, Models.Post p, String mine, int total) {
        String currentUid = Fb.uid();
        if (currentUid == null || currentUid.isEmpty()) {
            mine = null;
        }
        boolean hideCounts = Prefs.hideReactionCounts(c)
                || (Fb.me != null && Fb.me.hideReactionCounts);
        boolean iReacted = mine != null && !mine.isEmpty();
        int embeddedReactionCount = p.reactionsMap == null ? 0 : p.reactionsMap.size();
        int knownTotal = Math.max(Math.max(0, total), embeddedReactionCount);
        int effectiveTotal = iReacted ? Math.max(1, knownTotal) : knownTotal;

        // 1. Separate Total Count Summary Row above the buttons:
        //    Shows total count ("1", "5", or "You and 4 others") separately from the user's own reaction button!
        if (effectiveTotal > 0) {
            List<String> activeTypes = com.friendbook.social.core.FastCache.getReactionTypes(p.id);
            if (activeTypes.isEmpty() && p.reactionsMap != null && !p.reactionsMap.isEmpty()) {
                activeTypes = Reactions.computeTopTypesFromMap(p.reactionsMap);
            }
            List<String> displayTypes = new ArrayList<>(activeTypes);
            if (iReacted && !displayTypes.contains(mine)) {
                displayTypes.add(0, mine);
            }
            if (displayTypes.isEmpty()) {
                displayTypes.add(iReacted ? mine : "like");
            }

            boolean showThumbBadge = displayTypes.contains("like");
            StringBuilder extraEmojis = new StringBuilder();
            int emojiCount = showThumbBadge ? 1 : 0;
            for (String rType : displayTypes) {
                if ("like".equals(rType)) continue;
                if (emojiCount >= 3) break;
                extraEmojis.append(Reactions.emojiFor(rType));
                emojiCount++;
            }

            vh.reactBadgeIv.setVisibility(showThumbBadge ? View.VISIBLE : View.GONE);
            if (extraEmojis.length() > 0) {
                vh.extraReactsTv.setText(extraEmojis.toString());
                vh.extraReactsTv.setPadding(showThumbBadge ? Ui.dp(c, 2) : 0, 0, 0, 0);
                vh.extraReactsTv.setVisibility(View.VISIBLE);
            } else {
                vh.extraReactsTv.setText("");
                vh.extraReactsTv.setVisibility(View.GONE);
            }

            String summaryLabel;
            if (iReacted) {
                if (hideCounts) {
                    summaryLabel = effectiveTotal > 1 ? "You and others" : "You";
                } else if (effectiveTotal == 1) {
                    summaryLabel = "You";
                } else if (effectiveTotal == 2) {
                    summaryLabel = "You and 1 other";
                } else {
                    summaryLabel = "You and " + Format.count(effectiveTotal - 1) + " others";
                }
            } else {
                summaryLabel = hideCounts ? "Reactions" : Format.count(effectiveTotal);
            }
            vh.tagSummary.setText(summaryLabel);
            vh.tagSummary.setVisibility(summaryLabel.isEmpty() ? View.GONE : View.VISIBLE);
            vh.reactSummaryWrap.setVisibility(View.VISIBLE);
            vh.reactSummaryWrap.setOnClickListener(v -> Reactions.showWhoReacted(activity, p.id));
        } else {
            vh.reactSummaryWrap.setVisibility(View.GONE);
            vh.reactSummaryWrap.setOnClickListener(null);
        }

        // 2. Right clickable comments & shares summary -> opens PostDetailActivity (All comments)!
        if (vh.commentsSummary != null) {
            StringBuilder right = new StringBuilder();
            int visibleCommentCount = Math.max(p.comments, p.inlineComments == null ? 0 : p.inlineComments.size());
            if (visibleCommentCount > 0) right.append(Format.count(visibleCommentCount))
                    .append(visibleCommentCount == 1 ? " comment" : " comments");
            if (p.shares > 0) {
                if (right.length() > 0) right.append(" · ");
                right.append(Format.count(p.shares)).append(p.shares == 1 ? " share" : " shares");
            }
            vh.commentsSummary.setText(right);
            vh.commentsSummary.setVisibility(right.length() > 0 ? View.VISIBLE : View.GONE);
            vh.commentsSummary.setOnClickListener(v -> { if (host != null) host.openComments(p); });
        }
        if (vh.summaryRow != null) {
            boolean anySummary = effectiveTotal > 0 || Math.max(p.comments, p.inlineComments == null ? 0 : p.inlineComments.size()) > 0 || p.shares > 0;
            vh.summaryRow.setVisibility(anySummary ? View.VISIBLE : View.GONE);
        }

        // 3. Three Rounded Pill Capsule Buttons (#F0F2F5 Light / inputBg Dark):
        //    STRICT PER-USER RULE:
        //    - If `currentUserId` has NOT reacted (`!iReacted`) -> 100% UNCOLORED neutral outline button!
        //    - If `currentUserId` HAS reacted (`iReacted`) -> ONLY `currentUserId`'s own reaction is colored!
        int pillBg = Ui.inputBg(c);
        int iconTint = Ui.txt(c);
        int neutralTint = Ui.sub(c);

        if (!iReacted) {
            vh.like.setBackground(Ui.round(c, pillBg, 20));
            vh.likeIcon.setVisibility(View.VISIBLE);
            vh.likeIcon.setImageResource(com.friendbook.social.R.drawable.ic_like_outline);
            vh.likeIcon.setColorFilter(neutralTint);
            vh.likeEmojiTv.setVisibility(View.GONE);
            vh.likeTxt.setText("Like");
            vh.likeTxt.setTextColor(neutralTint);
            vh.likeTxt.setTypeface(android.graphics.Typeface.DEFAULT);
            vh.likeTxt.setVisibility(View.VISIBLE);
        } else if ("like".equals(mine)) {
            vh.like.setBackground(Ui.roundStroke(c, 0x1A1877F2, 20, 0x551877F2, 1));
            vh.likeIcon.setVisibility(View.VISIBLE);
            vh.likeIcon.setImageResource(com.friendbook.social.R.drawable.ic_like_filled);
            vh.likeIcon.clearColorFilter(); // Pure solid #1877F2 blue vector thumb!
            vh.likeEmojiTv.setVisibility(View.GONE);
            vh.likeTxt.setText("Like");
            vh.likeTxt.setTextColor(Ui.BLUE);
            vh.likeTxt.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            vh.likeTxt.setVisibility(View.VISIBLE);
        } else {
            // Current user's own non-like reaction (❤️ Love, 😂 Haha, 😮 Wow, 😢 Sad, 😡 Angry)
            int rxColor = Reactions.colorFor(mine);
            int tintBg = (rxColor & 0x00FFFFFF) | 0x1A000000;
            int tintStroke = (rxColor & 0x00FFFFFF) | 0x55000000;
            vh.like.setBackground(Ui.roundStroke(c, tintBg, 20, tintStroke, 1));
            vh.likeIcon.setVisibility(View.GONE);
            vh.likeEmojiTv.setText(Reactions.emojiFor(mine));
            vh.likeEmojiTv.setVisibility(View.VISIBLE);
            vh.likeTxt.setText(Reactions.labelFor(mine));
            vh.likeTxt.setTextColor(rxColor);
            vh.likeTxt.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            vh.likeTxt.setVisibility(View.VISIBLE);
        }

        // Pill 2: COMMENT ([Hollow Bubble] + count when > 0)
        vh.comment.setBackground(Ui.round(c, pillBg, 20));
        vh.commentIcon.setColorFilter(iconTint);
        if (p.comments > 0) {
            vh.commentTxt.setText(Format.count(p.comments));
            vh.commentTxt.setTextColor(iconTint);
            vh.commentTxt.setVisibility(View.VISIBLE);
        } else {
            vh.commentTxt.setText("");
            vh.commentTxt.setVisibility(View.GONE);
        }

        // Pill 3: SHARE ([Hollow Curved Arrow] + count when > 0)
        vh.share.setBackground(Ui.round(c, pillBg, 20));
        vh.shareIcon.setColorFilter(iconTint);
        if (p.shares > 0) {
            vh.shareTxt.setText(Format.count(p.shares));
            vh.shareTxt.setTextColor(iconTint);
            vh.shareTxt.setVisibility(View.VISIBLE);
        } else {
            vh.shareTxt.setText("");
            vh.shareTxt.setVisibility(View.GONE);
        }
    }

    private void votePoll(Models.Post p, int idx) {
        String me = Fb.uid();
        if (me == null) return;
        Long cur = p.pollVotes != null ? p.pollVotes.get(me) : null;
        java.util.Map<String, Object> upd = new HashMap<>();
        if (cur != null && cur.intValue() == idx) {
            // toggle off
            upd.put("pollVotes." + me, FieldValue.delete());
            if (p.pollVotes != null) p.pollVotes.remove(me);
        } else {
            upd.put("pollVotes." + me, idx);
            if (p.pollVotes == null) p.pollVotes = new HashMap<>();
            p.pollVotes.put(me, (long) idx);
        }
        Fb.db().collection("posts").document(p.id).update(upd)
                .addOnFailureListener(e -> Ui.toast(activity, "Vote failed: " + e.getMessage()));
        notifyDataSetChanged();
    }

    private static int shade(int color, float factor) {
        int a = (color >> 24) & 0xFF;
        int r = (int) (((color >> 16) & 0xFF) * factor);
        int g = (int) (((color >> 8) & 0xFF) * factor);
        int b = (int) ((color & 0xFF) * factor);
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    /** Tiny pager adapter for multi-photo posts (full-screen zoom on tap). */
    class PhotoPager extends RecyclerView.Adapter<PhotoPager.PVH> {
        final List<String> urls;
        PhotoPager(List<String> urls) { this.urls = urls; }
        @Override public int getItemCount() { return urls.size(); }

        @NonNull
        @Override
        public PVH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            ImageView img = new ImageView(parent.getContext());
            img.setScaleType(ImageView.ScaleType.CENTER_CROP);
            img.setLayoutParams(new ViewGroup.LayoutParams(-1, -1));
            return new PVH(img);
        }

        @Override
        public void onBindViewHolder(@NonNull PVH h, int position) {
            Ui.img(activity, h.img, urls.get(position));
            h.img.setOnClickListener(v -> {
                Intent i = new Intent(activity, FullscreenMediaActivity.class);
                i.putExtra("type", "image");
                i.putExtra("url", urls.get(position));
                i.putExtra("urls", new ArrayList<>(urls));
                i.putExtra("index", position);
                activity.startActivity(i);
            });
        }

        class PVH extends RecyclerView.ViewHolder {
            ImageView img;
            PVH(ImageView v) { super(v); img = v; }
        }
    }

    /** 📖 Share a post to my story (image posts reuse the photo; text → caption story). */
    private void shareToStory(Models.Post p) {
        java.util.Map<String, Object> s = new HashMap<>();
        s.put("authorId", Fb.uid());
        s.put("authorName", Fb.myName());
        s.put("authorPhotoUrl", Fb.myPhoto());
        boolean hasImg = "image".equals(p.mediaType) && p.mediaUrl != null && !p.mediaUrl.isEmpty();
        s.put("mediaUrl", hasImg ? p.mediaUrl : "");
        s.put("mediaType", hasImg ? "image" : "text");
        String cap = p.content == null ? "" : (p.content.length() > 140 ? p.content.substring(0, 140) + "…" : p.content);
        s.put("caption", "📌 " + p.authorName + (cap.isEmpty() ? "" : ": " + cap));
        s.put("sharedPostId", p.id);
        s.put("viewedBy", new ArrayList<String>());
        s.put("createdAt", com.friendbook.social.d1.documents.FieldValue.serverTimestamp());
        s.put("expiresAt", new com.google.firebase.Timestamp(
                new java.util.Date(System.currentTimeMillis() + 24L * 3600_000L)));
        Fb.db().collection("stories").add(s)
                .addOnSuccessListener(x -> Ui.toast(activity, "Shared to your story 📖"))
                .addOnFailureListener(e -> Ui.toast(activity, "Couldn't share: " + e.getMessage()));
    }

    // ---------- post overflow menu ----------
    private void postMenu(View anchor, Models.Post p) {
        Context c = activity;
        boolean mine = p.authorId != null && p.authorId.equals(Fb.uid());
        boolean saved = p.savedBy != null && p.savedBy.contains(Fb.uid());
        boolean isAdmin = com.friendbook.social.core.Admin.isAdmin();
        boolean isModerator = !isAdmin && com.friendbook.social.core.Admin.isModerator();
        PopupMenu menu = new PopupMenu(c, anchor);
        menu.getMenu().add(saved ? "🔖 Unsave post" : "🔖 Save post");
        boolean subscribed = p.subscribedBy != null && Fb.uid() != null && p.subscribedBy.contains(Fb.uid());
        menu.getMenu().add(subscribed ? "🔕 Turn off notifications for this post" : "🔔 Turn on notifications for this post");
        if (mine) {
            boolean pinned = Fb.me != null && p.id != null && p.id.equals(Fb.me.pinnedPostId);
            menu.getMenu().add(pinned ? "📌 Unpin from profile" : "📌 Pin to profile");
            menu.getMenu().add("✏️ Edit post");
            menu.getMenu().add("🌐 Who can see this? (" + p.privacy + ")");
            menu.getMenu().add("📦 Move to Archive");
            menu.getMenu().add("🗑 Move to Recycle Bin (30d)");
            menu.getMenu().add("🗑 Delete permanently");
        } else {
            menu.getMenu().add("➕ Follow " + p.authorName);
            menu.getMenu().add("🙈 Hide this post");
            menu.getMenu().add("😴 Snooze " + p.authorName + " for 30 days");
            menu.getMenu().add("🚫 Block " + p.authorName);
        }
        if (isAdmin && !mine) {
            menu.getMenu().add("🛡 🗑 Delete post (admin)");
        } else if (isModerator && !mine) {
            menu.getMenu().add("🛡 🗑 Delete post (moderator)");
            menu.getMenu().add("🛡 🚫 Ban user (moderator)");
        }
        if (p.content != null && !p.content.isEmpty()) {
            menu.getMenu().add("🔊 Read post aloud");
            menu.getMenu().add("🌐 Translate post");
        }
        menu.getMenu().add("📋 Copy text");
        menu.getMenu().add("🔗 Copy link");
        menu.getMenu().add("📤 Share to other apps");
        menu.getMenu().add("👍 See who reacted");
        menu.getMenu().add("📊 View post insights");
        if (p.authorPhoto != null && !p.authorPhoto.isEmpty()) {
            menu.getMenu().add("👁 View full profile picture");
        }
        menu.getMenu().add("📖 Add to your story");
        if (!mine) menu.getMenu().add("❓ Why am I seeing this?");
        if (!mine) menu.getMenu().add("🚩 Report post");
        menu.setOnMenuItemClickListener(item -> {
            String t = item.getTitle().toString();
            if (t.contains("See who reacted")) Reactions.showWhoReacted(activity, p.id);
            else if (t.contains("View post insights")) {
                int rxCount = com.friendbook.social.core.FastCache.getReactionTotal(p.id, p.likes);
                int cmCount = Math.max(p.comments, p.inlineComments != null ? p.inlineComments.size() : 0);
                // 100% real counters only - never a fabricated/estimated reach number, and no
                // network call from the Home Feed: the views shown here are the post's own stored
                // value, already in memory with the document.
                int viewCount = Math.max(0, p.views);
                new android.app.AlertDialog.Builder(c)
                        .setTitle("Post Insights")
                        .setMessage("Views: " + Format.count(viewCount) + "\n\n"
                                + "Reactions: " + rxCount + "\n"
                                + "Comments: " + cmCount + "\n"
                                + "Shares: " + p.shares + "\n"
                                + "Saves: " + (p.savedBy != null ? p.savedBy.size() : 0))
                        .setPositiveButton("Who Reacted", (d2, w2) -> Reactions.showWhoReacted(activity, p.id))
                        .setNeutralButton("All Comments", (d2, w2) -> { if (host != null) host.openComments(p); })
                        .setNegativeButton("Close", null)
                        .show();
            }
            else if (t.contains("View full profile picture")) {
                Intent fullDp = new Intent(c, FullscreenMediaActivity.class);
                fullDp.putExtra("type", "image");
                fullDp.putExtra("url", p.authorPhoto);
                fullDp.putExtra("title", p.authorName + "'s Profile Picture");
                c.startActivity(fullDp);
            }
            else if (t.contains("Unsave")) toggleSave(p, true);
            else if (t.contains("notifications for this post")) {
                if (Fb.uid() != null) {
                    Fb.db().collection("posts").document(p.id).update("subscribedBy",
                            subscribed ? FieldValue.arrayRemove(Fb.uid()) : FieldValue.arrayUnion(Fb.uid()));
                    Ui.toast(activity, subscribed ? "Post notifications OFF" : "Post notifications ON 🔔");
                }
            }
            else if (t.contains("Move to Archive")) {
                String actor=Fb.uid();
                Fb.db().collection("posts").document(p.id).update("archived", true).addOnSuccessListener(ignored -> {
                    if (!java.util.Objects.equals(actor,Fb.uid())) return;
                    posts.remove(p); notifyDataSetChanged();
                    Ui.toast(activity, "Moved to Archive 📦 (Settings → Archive & Trash)");
                }).addOnFailureListener(error -> Ui.toast(activity,"Couldn't archive post. Please try again."));
            }
            else if (t.contains("Move to Recycle Bin")) {
                String actor=Fb.uid();
                Fb.db().collection("posts").document(p.id).update("trashedAt", System.currentTimeMillis()).addOnSuccessListener(ignored -> {
                    if (!java.util.Objects.equals(actor,Fb.uid())) return;
                    posts.remove(p); notifyDataSetChanged(); Ui.toast(activity, "Moved to Recycle Bin 🗑");
                }).addOnFailureListener(error -> Ui.toast(activity,"Couldn't move post to Recycle Bin. Please try again."));
            }
            else if (t.contains("Read post aloud")) speakPost(p.content);
            else if (t.contains("Translate post")) translatePost(p.content);
            else if (t.contains("Pin to profile") || t.contains("Unpin from profile")) {
                boolean unpin = t.contains("Unpin");
                java.util.Map<String, Object> upd = new HashMap<>();
                upd.put("pinnedPostId", unpin
                        ? com.friendbook.social.d1.documents.FieldValue.delete() : p.id);
                Fb.db().collection("users").document(Fb.uid()).update(upd)
                        .addOnSuccessListener(x -> Ui.toast(activity,
                                unpin ? "Unpinned 📌" : "Post pinned to your profile 📌"))
                        .addOnFailureListener(e -> Ui.toast(activity, e.getMessage()));
            }
            else if (t.contains("Save post")) toggleSave(p, false);
            else if (t.contains("Delete post (moderator)")) deletePost(p, true);
            else if (t.contains("Ban user (moderator)")) {
                Ui.confirm(activity, "Ban " + p.authorName + "?", "This user will be banned from using friendbook.",
                        "Ban User", () -> Fb.db().moderate("ban_user", "users", p.authorId)
                                .addOnSuccessListener(x -> Ui.toast(activity, "User banned"))
                                .addOnFailureListener(e -> Ui.toast(activity, "Couldn't ban this account.")));
            }
            else if (t.contains("Edit post")) { if (host != null) host.editPost(p); }
            else if (t.contains("Who can see")) changePrivacyDialog(p);
            else if (t.contains("Hide this post")) {
                Prefs.hidePost(c, p.id);
                posts.remove(p);
                notifyDataSetChanged();
                Ui.toast(activity, "Hidden. Manage in Settings → Posts you've hidden");
            } else if (t.contains("Snooze")) {
                Prefs.snooze(c, p.authorId, 30);
                Ui.toast(activity, "Snoozed " + p.authorName + " for 30 days 😴");
                java.util.Iterator<Models.Post> it = posts.iterator();
                while (it.hasNext()) if (p.authorId.equals(it.next().authorId)) it.remove();
                notifyDataSetChanged();
            } else if (t.contains("Delete post (admin)")) deletePost(p, true);
            else if (t.contains("Delete")) deletePost(p, false);
            else if (t.contains("Copy link")) copyText("friendbook://post/" + p.id);
            else if (t.contains("Copy text")) copyText(p.content);
            else if (t.contains("Share to other")) {
                Intent send = new Intent(Intent.ACTION_SEND);
                send.setType("text/plain");
                String body = (p.content == null ? "" : p.content)
                        + (p.mediaUrl != null && !p.mediaUrl.isEmpty() ? "\n" + p.mediaUrl : "")
                        + "\n— via friendbook";
                send.putExtra(Intent.EXTRA_TEXT, body.isEmpty() ? "friendbook://post/" + p.id : body);
                activity.startActivity(Intent.createChooser(send, "Share post"));
            }
            else if (t.contains("Add to your story")) shareToStory(p);
            else if (t.contains("Why am I seeing"))
                Ui.info(activity, "Why this post?",
                        (p.sharedFromId != null && !p.sharedFromId.isEmpty()
                                ? "You follow " + p.authorName + " and they shared this post.\n"
                                : "You follow " + p.authorName + ".\n")
                                + ("Friends".equalsIgnoreCase(p.privacy) ? "Audience: friends only.\n"
                                : "Only me".equalsIgnoreCase(p.privacy) ? "Audience: only the author.\n"
                                : "Audience: public.\n")
                                + "Posted " + Format.ago(p.createdAt) + ". Hide, snooze or block from this same menu.");
            else if (t.contains("Follow")) followUser(p.authorId);
            else if (t.contains("Block")) blockUser(p.authorId);
            else if (t.contains("Report")) reportPost(p);
            return true;
        });
        menu.show();
    }

    private void changePrivacyDialog(Models.Post p) {
        String[] opts = {"🌐 Public", "👥 Friends", "🔒 Only me"};
        String[] vals = {"Public", "Friends", "Only me"};
        Ui.choose(activity, "Who can see this post?", opts, w -> {
            Fb.db().collection("posts").document(p.id).update("privacy", vals[w])
                    .addOnSuccessListener(v -> {
                        p.privacy = vals[w];
                        notifyDataSetChanged();
                        Ui.toast(activity, "Privacy updated: " + vals[w]);
                    })
                    .addOnFailureListener(e -> Ui.toast(activity, "Couldn't update privacy. Please try again."));
        });
    }

    private void toggleSave(Models.Post p, boolean unsave) {
        String me = Fb.uid();
        if (me == null) return;
        Fb.db().collection("posts").document(p.id)
                .update("savedBy", unsave ? FieldValue.arrayRemove(me) : FieldValue.arrayUnion(me))
                .addOnSuccessListener(x -> Ui.toast(activity, unsave ? "Removed from Saved" : "Saved ✓"))
                .addOnFailureListener(e -> Ui.toast(activity, "Couldn't update saved posts. Please try again."));
    }

    private void deletePost(Models.Post p, boolean moderation) {
        Ui.confirm(activity, "Delete post?", "This can't be undone.", "Delete", () -> {
            (moderation ? Fb.db().moderate("delete_content", "posts", p.id)
                    : Fb.db().collection("posts").document(p.id).delete())
                    .addOnSuccessListener(v -> {
                        removePostById(p.id);
                        if (host != null) host.onPostDeleted(p.id);
                        com.friendbook.social.core.FastCache.removeFeedPost(activity, p.id);
                        Ui.toast(activity, "Post deleted");
                    })
                    .addOnFailureListener(e -> Ui.toast(activity, "Couldn't delete post. Please try again."));
        });
    }

    private void copyText(String text) {
        if (text == null) return;
        ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("post", text));
        Ui.toast(activity, "Copied");
    }

    private void followUser(String uid) {
        String me = Fb.uid();
        if (me == null || uid == null || uid.isEmpty()) return;
        Notify.follow(uid, true)
                .addOnSuccessListener(v -> { if (me.equals(Fb.uid())) Ui.toast(activity, "Following ✓"); })
                .addOnFailureListener(e -> { if (me.equals(Fb.uid())) Ui.toast(activity, "Couldn't follow. Please try again."); });
    }

    private void blockUser(String uid) {
        Ui.confirm(activity, "Block this user?", "They won't be able to see your posts or message you.",
                "Block", () -> {
                    String me = Fb.uid();
                    if (me == null) return;
                    Fb.db().collection("users").document(me)
                            .set(Fb.map("blockedUsers", FieldValue.arrayUnion(uid)), SetOptions.merge());
                    Ui.toast(activity, "Blocked");
                });
    }

    private void reportPost(Models.Post p) {
        final String[] reasons = {
                "🔞 Nudity or explicit sexual content",
                "🚨 Child safety / CSAE violation (Zero Tolerance)",
                "🩸 Graphic violence, gore or self-harm",
                "😡 Hate speech, bullying or harassment",
                "🎭 Spam, scam or impersonation"
        };
        Ui.choose(activity, "🚩 Report post", reasons, w -> {
            String reason = reasons[w];
            Map<String, Object> m = Fb.map(
                    "postId", p.id,
                    "type", "post",
                    "reason", reason,
                    "reportedBy", Fb.uid(),
                    "authorId", p.authorId,
                    "createdAt", FieldValue.serverTimestamp());
            Fb.db().collection("reports").add(m)
                    .addOnSuccessListener(ref -> Ui.toast(activity, "Post hidden & reported to moderation team ✓"))
                    .addOnFailureListener(e -> Ui.toast(activity, "Post hidden, but the report could not be sent."));
            Prefs.hidePost(activity, p.id);
            removePostById(p.id);
            com.friendbook.social.core.FastCache.removeFeedPost(activity, p.id);
            // A report is an allegation, not authority for the reporter to delete
            // another user's post. Moderation must review it server-side.
        });
    }

    // ---------- share ----------
    private void shareDialog(Models.Post p) {
        String[] opts = {"📤 Share to your feed", "📲 Share via apps…", "📋 Copy text"};
        Ui.choose(activity, "Share post", opts, which -> {
            if (which == 0) shareToFeedDialog(p);
            else if (which == 1) {
                Intent i = new Intent(Intent.ACTION_SEND);
                i.setType("text/plain");
                i.putExtra(Intent.EXTRA_TEXT, p.authorName + ": " + p.content);
                activity.startActivity(Intent.createChooser(i, "Share post"));
            } else copyText(p.content);
        });
    }

    private void shareToFeedDialog(Models.Post p) {
        final String actor=Fb.uid();
        if(actor==null)return;
        Context c = activity;
        LinearLayout box = Ui.col(c);
        Ui.pad(box, 18, 10, 18, 0);
        EditText caption = Ui.multi(c, "Say something about this…", 2);
        box.addView(caption, new LinearLayout.LayoutParams(-1, -2));
        new android.app.AlertDialog.Builder(c)
                .setTitle("Share to your feed")
                .setView(box)
                .setPositiveButton("Share now", (d, w) -> {
                    if(!java.util.Objects.equals(actor,Fb.uid()))return;
                    String baseId = p.sharedFromId != null && !p.sharedFromId.isEmpty() ? p.sharedFromId : p.id;
                    Map<String, Object> m = Fb.map(
                            "authorId", Fb.uid(),
                            "authorName", Fb.myName(),
                            "authorPhotoUrl", Fb.myPhoto(),
                            "authorVerified", Fb.me != null && Fb.me.isVerified,
                            "authorTickLevel", Fb.me != null ? Fb.me.tickLevel : "none",
                            "content", caption.getText().toString().trim(),
                            "mediaType", "none",
                            "mediaUrl", "",
                            "feeling", "",
                            "privacy", Prefs.defaultPrivacy(c),
                            "likes", 0, "comments", 0, "shares", 0,
                            "savedBy", new ArrayList<String>(),
                            "sharedFromId", baseId,
                            "sharedFromAuthor", p.sharedFromId != null && !p.sharedFromId.isEmpty() ? p.sharedFromAuthor : p.authorName,
                            "sharedFromContent", p.sharedFromId != null && !p.sharedFromId.isEmpty() ? p.sharedFromContent : p.content,
                            "sharedFromMediaUrl", p.sharedFromId != null && !p.sharedFromId.isEmpty() ? p.sharedFromMediaUrl : (p.mediaUrl == null ? "" : p.mediaUrl),
                            "sharedFromMediaType", p.sharedFromId != null && !p.sharedFromId.isEmpty() ? p.sharedFromMediaType : p.mediaType,
                            "createdAt", FieldValue.serverTimestamp());
                    submitFeedShare(actor,p,m);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private static final Set<String> pendingFeedShares=java.util.Collections.synchronizedSet(new HashSet<>());
    private void submitFeedShare(String actor,Models.Post post,Map<String,Object> data){
        if(actor==null || post==null || post.id==null || !java.util.Objects.equals(actor,Fb.uid()))return;
        final String key=actor+":"+post.id;
        if(!com.friendbook.social.core.InteractionCooldown.acquire(actor,"feed-share:"+post.id)
                || !pendingFeedShares.add(key))return;
        com.friendbook.social.d1.documents.D1DocumentStore db=Fb.db();
        com.friendbook.social.d1.documents.CollectionReference postsRef=db.collection("posts");
        com.friendbook.social.d1.documents.WriteBatch batch=db.batch();
        batch.set(postsRef.document(),data);
        batch.update(postsRef.document(post.id),"shares",FieldValue.increment(1));
        batch.commit().addOnCompleteListener(task->{
            pendingFeedShares.remove(key);
            if(!java.util.Objects.equals(actor,Fb.uid()))return;
            if(task.isSuccessful()){
                post.shares++;
                Notify.send(post.authorId,"share","shared your post",post.id);
                if(!activity.isFinishing() && !activity.isDestroyed()){
                    notifyDataSetChanged();Ui.toast(activity,"Shared to your feed ✓");
                }
            }else if(!activity.isFinishing() && !activity.isDestroyed()){
                Ui.toast(activity,"Couldn't share. Please try again.");
            }
        });
    }

    private void speakPost(String content) {
        if (content == null || content.isEmpty()) return;
        try {
            if (tts == null) {
                tts = new android.speech.tts.TextToSpeech(activity.getApplicationContext(), st -> {
                    if (st == android.speech.tts.TextToSpeech.SUCCESS && tts != null) {
                        tts.speak(content, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "post_tts");
                    }
                });
            } else {
                tts.speak(content, android.speech.tts.TextToSpeech.QUEUE_FLUSH, null, "post_tts");
            }
            Ui.toast(activity, "🔊 Reading post aloud…");
        } catch (Throwable t) {
            Ui.toast(activity, "Text-to-speech unavailable on this device");
        }
    }

    private void translatePost(String content) {
        if (content == null || content.isEmpty()) return;
        try {
            String q = android.net.Uri.encode(content);
            String lang = Prefs.appLang(activity);
            String tl = "en".equals(lang) || "ur-ro".equals(lang) ? "en" : lang;
            Ui.openUrl(activity, "https://translate.google.com/?sl=auto&tl=" + tl + "&text=" + q + "&op=translate");
        } catch (Throwable t) {
            Ui.toast(activity, "Translation unavailable");
        }
    }

    static boolean isDuplicateFriendRequest(Throwable error) {
        for (Throwable current=error;current!=null;current=current.getCause()) {
            if (current instanceof com.friendbook.social.d1.documents.D1DocumentStoreException
                    && ((com.friendbook.social.d1.documents.D1DocumentStoreException)current).getCode()
                    == com.friendbook.social.d1.documents.D1DocumentStoreException.Code.ALREADY_EXISTS) return true;
        }
        return false;
    }

    private void sendQuickFriendRequest(Models.User target, TextView btn) {
        String me = Fb.uid();
        if (me == null || target == null || target.uid == null) return;
        Map<String, Object> req = Fb.map(
                "fromUid", me,
                "toUid", target.uid,
                "fromUserName", Fb.myName(),
                "fromUserPhotoUrl", Fb.myPhoto(),
                "status", "pending",
                "createdAt", FieldValue.serverTimestamp());
        // The Worker atomically rejects duplicate pending requests. Avoid a
        // preflight SELECT here; disabling the button also prevents local double taps.
        btn.setEnabled(false);
        Fb.db().collection("friend_requests").add(req).addOnSuccessListener(x -> {
            if (!me.equals(Fb.uid())) return;
            btn.setText("Requested ✓");
            btn.setBackground(Ui.round(activity, Ui.inputBg(activity), 12));
            btn.setTextColor(Ui.sub(activity));
            Notify.send(target.uid, "friend_request", "sent you a friend request", "");
        }).addOnFailureListener(error -> {
            if (!me.equals(Fb.uid())) return;
            if (isDuplicateFriendRequest(error)) {
                btn.setText("Requested ✓");
                btn.setBackground(Ui.round(activity, Ui.inputBg(activity), 12));
                btn.setTextColor(Ui.sub(activity));
            } else {
                btn.setEnabled(true);
                Ui.toast(activity, "Couldn't send request");
            }
        });
    }

    // ================= ViewHolders (views built in constructors) =================

    class HeaderVH extends RecyclerView.ViewHolder {
        final StoriesAdapter storiesAdapter;
        final ImageView composeAvatar;
        final TextView composeHint;
        final TextView moreStories;
        final LinearLayout liveBox, pymkBox, liveCards, pymkCards;
        final TextView goLiveBtn;

        HeaderVH(Context c) {
            super(Ui.col(c));
            LinearLayout col = (LinearLayout) itemView;
            col.setLayoutParams(new RecyclerView.LayoutParams(-1, -2));

            // 1. Authentic friendbook Composer Row FIRST (Avatar · "What's on your mind?" · Photo)
            LinearLayout row = Ui.row(c);
            row.setBackgroundColor(Ui.card(c));
            row.setGravity(Gravity.CENTER_VERTICAL);
            Ui.pad(row, 12, 10, 12, 10);

            FrameLayout avWrap = new FrameLayout(c);
            int s = Ui.dp(c, 42);
            composeAvatar = new ImageView(c);
            avWrap.addView(composeAvatar, new FrameLayout.LayoutParams(s, s));
            avWrap.setOnClickListener(v -> {
                if (host != null && Fb.uid() != null) host.openProfile(Fb.uid());
            });
            row.addView(avWrap, new LinearLayout.LayoutParams(s + Ui.dp(c, 2), s + Ui.dp(c, 2)));

            composeHint = Ui.tv(c, "What's on your mind?", 15, Ui.txt(c));
            composeHint.setSingleLine(true);
            composeHint.setEllipsize(android.text.TextUtils.TruncateAt.END);
            composeHint.setBackground(Ui.round(c, Ui.inputBg(c), 22));
            composeHint.setPadding(Ui.dp(c, 16), Ui.dp(c, 11), Ui.dp(c, 16), Ui.dp(c, 11));
            LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(0, -2, 1);
            hp.leftMargin = Ui.dp(c, 10);
            hp.rightMargin = Ui.dp(c, 8);
            row.addView(composeHint, hp);

            // Big, bold friendbook-style Stacked Photo/Video gallery button -> opens Photos + Videos!
            LinearLayout photoCol = Ui.col(c);
            photoCol.setGravity(Gravity.CENTER);
            photoCol.setMinimumWidth(Ui.dp(c, 50));
            Ui.pad(photoCol, 6, 4, 4, 4);
            ImageView photo = new ImageView(c);
            photo.setImageResource(com.friendbook.social.R.drawable.ic_fb_photo_video);
            int pvSize = Ui.dp(c, 34);
            photoCol.addView(photo, new LinearLayout.LayoutParams(pvSize, pvSize));
            TextView photoLbl = Ui.tvBold(c, "Photo", 11, Ui.txt(c));
            photoCol.addView(photoLbl);
            photoCol.setOnClickListener(v -> {
                Intent i = new Intent(c, CreatePostActivity.class);
                i.putExtra("quick_mode", "photo_video");
                c.startActivity(i);
            });
            row.addView(photoCol);

            composeHint.setOnClickListener(v -> c.startActivity(new Intent(c, CreatePostActivity.class)));
            col.addView(row);
            col.addView(Ui.divider(c));

            // 2. Tall Vertical Rounded Story Cards Rail SECOND (108dp × 190dp + "Find friends" card)
            RecyclerView rail = new RecyclerView(c);
            rail.setBackgroundColor(Ui.card(c));
            LinearLayoutManager storyLayout=new LinearLayoutManager(c, RecyclerView.HORIZONTAL, false);
            storyLayout.setItemPrefetchEnabled(false);
            rail.setLayoutManager(storyLayout);
            Ui.pad(rail, 8, 8, 8, 8);
            storiesAdapter = new StoriesAdapter();
            rail.setAdapter(storiesAdapter);
            col.addView(rail, new LinearLayout.LayoutParams(-1, Ui.dp(c, 206)));
            moreStories=Ui.tvBold(c,"More stories ›",13,Ui.BLUE);
            Ui.pad(moreStories,12,8,12,8); col.addView(moreStories);

            View gap = new View(c);
            gap.setBackgroundColor(Ui.bg(c));
            col.addView(gap, new LinearLayout.LayoutParams(-1, Ui.dp(c, 6)));

            // Go Live + Upload Reel + Live Hub strip (2026 vector chips, friendbook style)
            liveBox = Ui.col(c);
            liveBox.setBackgroundColor(Ui.card(c));
            LinearLayout liveTop = Ui.row(c);
            liveTop.setGravity(Gravity.CENTER_VERTICAL);
            Ui.pad(liveTop, 12, 8, 12, 6);
            goLiveBtn = com.friendbook.social.core.StudioVectorIcons.iconChip(c, "dot", "Go Live", 12f, 0xFFE41E3F, 0xFFFFFFFF, 0xFFFFFFFF);
            Ui.pad(goLiveBtn, 12, 7, 12, 7);
            liveTop.addView(goLiveBtn);

            TextView uploadReelChip = com.friendbook.social.core.StudioVectorIcons.iconChip(c, "play", "Upload Reel", 12f, Ui.BLUE, 0xFFFFFFFF, 0xFFFFFFFF);
            Ui.pad(uploadReelChip, 12, 7, 12, 7);
            LinearLayout.LayoutParams urlp = new LinearLayout.LayoutParams(-2, -2);
            urlp.leftMargin = Ui.dp(c, 8);
            uploadReelChip.setOnClickListener(v -> c.startActivity(
                    new Intent(c, com.friendbook.social.reels.AddReelActivity.class)));
            liveTop.addView(uploadReelChip, urlp);

            liveTop.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1f));
            TextView hubBtn = com.friendbook.social.core.StudioVectorIcons.iconChip(c, "camera", "Live Hub", 11f, Ui.inputBg(c), Ui.BLUE, Ui.BLUE);
            Ui.pad(hubBtn, 10, 6, 10, 6);
            hubBtn.setOnClickListener(v -> c.startActivity(
                    new Intent(c, com.friendbook.social.live.LiveHubActivity.class)));
            liveTop.addView(hubBtn);
            liveBox.addView(liveTop);
            android.widget.HorizontalScrollView lsv = new android.widget.HorizontalScrollView(c);
            lsv.setHorizontalScrollBarEnabled(false);
            liveCards = Ui.row(c);
            Ui.pad(liveCards, 8, 0, 8, 8);
            lsv.addView(liveCards);
            liveBox.addView(lsv);
            col.addView(liveBox);

            // 👥 People You May Know strip (friendbook Home suggestion rail)
            pymkBox = Ui.col(c);
            pymkBox.setBackgroundColor(Ui.card(c));
            pymkBox.setVisibility(View.GONE);
            TextView pymkTitle = Ui.tvBold(c, "👥 People You May Know", 14, Ui.txt(c));
            Ui.pad(pymkTitle, 12, 10, 12, 4);
            pymkBox.addView(pymkTitle);
            android.widget.HorizontalScrollView psv = new android.widget.HorizontalScrollView(c);
            psv.setHorizontalScrollBarEnabled(false);
            pymkCards = Ui.row(c);
            Ui.pad(pymkCards, 8, 0, 8, 8);
            psv.addView(pymkCards);
            pymkBox.addView(psv);
            col.addView(pymkBox);
        }

        private TextView quickComposerChip(Context c, String label, Runnable action) {
            TextView t = Ui.tvBold(c, label, 12, Ui.sub(c));
            t.setGravity(Gravity.CENTER);
            Ui.pad(t, 4, 4, 4, 4);
            t.setOnClickListener(v -> action.run());
            return t;
        }
    }

    public void pagingChanged(){if(getItemCount()>0)notifyItemChanged(getItemCount()-1,"paging");}

    class FooterVH extends RecyclerView.ViewHolder {
        final TextView more, end;
        final android.widget.ProgressBar spinner;
        FooterVH(Context c) {
            super(Ui.col(c));
            LinearLayout col = (LinearLayout) itemView;
            col.setGravity(Gravity.CENTER);
            Ui.pad(col, 16, 12, 16, 16);
            col.setLayoutParams(new RecyclerView.LayoutParams(-1, -2));
            spinner=new android.widget.ProgressBar(c);
            spinner.setContentDescription("Loading more posts");
            col.addView(spinner,new LinearLayout.LayoutParams(Ui.dp(c,28),Ui.dp(c,28)));
            more = Ui.btnGrey(c, "Load more posts");
            col.addView(more, new LinearLayout.LayoutParams(-1, Ui.dp(c, 42)));
            end = Ui.tv(c, "You're all caught up 🎉", 13, Ui.sub(c));
            end.setGravity(Gravity.CENTER);
            Ui.pad(end, 0, 10, 0, 0);
            col.addView(end, new LinearLayout.LayoutParams(-1, -2));
        }
    }

    /**
     * 📢 Google AdMob Production Feed Native ViewHolder (`R.layout.native_ad_layout`):
     * - Uses ONLY real production Feed Native ID (`ca-app-pub-3387480177023669/4957447582`).
     * - Loads a FRESH NativeAd via `AdLoader.Builder` on every bind (destroying any previous ad,
     *   never reusing an old or failed ad).
     * - Attaches `AdListener` and prints exact `adError.getCode()` + details in Logcat on failure.
     */
    static class AdVH extends RecyclerView.ViewHolder {

        final com.google.android.gms.ads.nativead.NativeAdView nativeAdView;
        final ImageView iconView;
        final TextView headlineView, advertiserView, bodyView, storeView, priceView, badgeView;
        final android.widget.RatingBar starsView;
        final com.google.android.gms.ads.nativead.MediaView mediaView;
        final android.widget.Button ctaButton;
        final LinearLayout ctaBar;
        final LinearLayout adShowcaseBanner, adInlineCommentsCol;
        final TextView adBannerBadgeTv, adBannerTitleTv, adBannerSubTv;
        final LinearLayout summaryRow, reactSummaryWrap, like, comment, share;
        final ImageView reactBadgeIv, likeIcon, commentIcon, shareIcon;
        final TextView extraReactsTv, tagSummary, commentsSummary, likeEmojiTv, likeTxt, commentTxt, shareTxt;
        com.google.android.gms.ads.nativead.NativeAd currentNativeAd;
        com.google.android.gms.ads.nativead.NativeAd boundNativeAdViewTarget;
        final FeedAdapter owner;
        int requestSeq = 0;
        int boundSlotOrdinal = -1;
        boolean adRequestInFlight = false;
        boolean inDetailScreen = false;
        androidx.recyclerview.widget.RecyclerView pendingRevealList;
        androidx.recyclerview.widget.RecyclerView.OnScrollListener pendingRevealListener;

        AdVH(ViewGroup parent, FeedAdapter owner) {
            super(android.view.LayoutInflater.from(parent.getContext())
                    .inflate(com.friendbook.social.R.layout.native_ad_layout, parent, false));
            this.owner = owner;
            final Context c = parent.getContext();
            nativeAdView = (com.google.android.gms.ads.nativead.NativeAdView) itemView;
            nativeAdView.setBackground(Ui.roundStroke(c, Ui.card(c), 10, Ui.div(c), 1));

            iconView = nativeAdView.findViewById(com.friendbook.social.R.id.ad_app_icon);
            headlineView = nativeAdView.findViewById(com.friendbook.social.R.id.ad_headline);
            advertiserView = nativeAdView.findViewById(com.friendbook.social.R.id.ad_advertiser);
            badgeView = nativeAdView.findViewById(com.friendbook.social.R.id.ad_badge);
            starsView = nativeAdView.findViewById(com.friendbook.social.R.id.ad_stars);
            bodyView = nativeAdView.findViewById(com.friendbook.social.R.id.ad_body);
            mediaView = nativeAdView.findViewById(com.friendbook.social.R.id.ad_media);
            storeView = nativeAdView.findViewById(com.friendbook.social.R.id.ad_store);
            priceView = nativeAdView.findViewById(com.friendbook.social.R.id.ad_price);
            ctaButton = nativeAdView.findViewById(com.friendbook.social.R.id.ad_call_to_action);
            ctaBar = nativeAdView.findViewById(com.friendbook.social.R.id.native_ad_cta_bar);

            // Apply theme colors (Light / Dark mode friendly)
            headlineView.setTextColor(Ui.txt(c));
            bodyView.setTextColor(Ui.txt(c));
            advertiserView.setTextColor(Ui.sub(c));
            storeView.setTextColor(Ui.sub(c));
            priceView.setTextColor(Ui.sub(c));
            badgeView.setBackground(Ui.round(c, 0xFFFFF3CD, 4));
            badgeView.setTextColor(0xFF7A5200);
            ctaBar.setBackgroundColor(Ui.inputBg(c));
            ctaButton.setBackground(Ui.round(c, Ui.BLUE, 8));
            mediaView.setImageScaleType(ImageView.ScaleType.CENTER_CROP);

            LinearLayout cardInner = nativeAdView.findViewById(com.friendbook.social.R.id.native_ad_card_inner);

            // Vibrant Unseen-Ad Visual Banner
            adShowcaseBanner = Ui.col(c);
            adShowcaseBanner.setGravity(Gravity.CENTER_VERTICAL);
            Ui.pad(adShowcaseBanner, 18, 22, 18, 22);
            adBannerBadgeTv = Ui.roundChip(c, "SPONSORED", 0x33FFFFFF, 0xFFFFFFFF, 10.5f);
            Ui.pad(adBannerBadgeTv, 10, 4, 10, 4);
            adShowcaseBanner.addView(adBannerBadgeTv, new LinearLayout.LayoutParams(-2, -2));

            adBannerTitleTv = Ui.tvBold(c, "", 20f, 0xFFFFFFFF);
            adBannerTitleTv.setPadding(0, Ui.dp(c, 10), 0, Ui.dp(c, 4));
            adShowcaseBanner.addView(adBannerTitleTv);

            adBannerSubTv = Ui.tv(c, "", 13f, 0xEEFFFFFF);
            adShowcaseBanner.addView(adBannerSubTv);
            adShowcaseBanner.setVisibility(View.GONE);

            // ---- 100% Identical to PostVH: Clickable Summary Row ([🔵👍 / ❤️😂] "You and X others" | "X comments") ----
            summaryRow = Ui.row(c);
            summaryRow.setGravity(Gravity.CENTER_VERTICAL);
            summaryRow.setMinimumHeight(Ui.dp(c, 32));
            Ui.pad(summaryRow, 12, 6, 12, 4);
            summaryRow.setVisibility(View.GONE);

            reactSummaryWrap = Ui.row(c);
            reactSummaryWrap.setGravity(Gravity.CENTER_VERTICAL);
            reactSummaryWrap.setMinimumHeight(Ui.dp(c, 22));
            reactSummaryWrap.setPadding(0, 0, Ui.dp(c, 12), 0);

            reactBadgeIv = new ImageView(c);
            reactBadgeIv.setImageResource(com.friendbook.social.R.drawable.ic_reaction_like_badge);
            int badgeSz = Ui.dp(c, 18);
            reactSummaryWrap.addView(reactBadgeIv, new LinearLayout.LayoutParams(badgeSz, badgeSz));

            extraReactsTv = Ui.tv(c, "", 13.5f, Ui.txt(c));
            extraReactsTv.setIncludeFontPadding(false);
            extraReactsTv.setGravity(Gravity.CENTER_VERTICAL);
            extraReactsTv.setPadding(Ui.dp(c, 2), 0, 0, 0);
            extraReactsTv.setVisibility(View.GONE);
            reactSummaryWrap.addView(extraReactsTv, new LinearLayout.LayoutParams(-2, Ui.dp(c, 20)));

            tagSummary = Ui.tv(c, "", 13.5f, Ui.sub(c));
            tagSummary.setIncludeFontPadding(false);
            tagSummary.setGravity(Gravity.CENTER_VERTICAL);
            tagSummary.setPadding(Ui.dp(c, 6), 0, 0, 0);
            reactSummaryWrap.addView(tagSummary);

            summaryRow.addView(reactSummaryWrap);
            summaryRow.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1));
            commentsSummary = Ui.tv(c, "", 13.5f, Ui.sub(c));
            commentsSummary.setIncludeFontPadding(false);
            commentsSummary.setPadding(Ui.dp(c, 8), 0, 0, 0);
            summaryRow.addView(commentsSummary);

            // ---- 100% Identical to PostVH: 3 Rounded Pill Capsule Buttons (Like · Comment · Share) ----
            LinearLayout actions = Ui.row(c);
            Ui.pad(actions, 10, 6, 10, 10);

            like = Ui.row(c);
            like.setGravity(Gravity.CENTER);
            like.setBackground(Ui.round(c, Ui.inputBg(c), 20));
            like.setPadding(Ui.dp(c, 10), 0, Ui.dp(c, 10), 0);
            likeIcon = new ImageView(c);
            likeIcon.setImageResource(com.friendbook.social.R.drawable.ic_like_outline);
            like.addView(likeIcon, new LinearLayout.LayoutParams(Ui.dp(c, 20), Ui.dp(c, 20)));
            likeEmojiTv = Ui.tv(c, "", 15.5f, Ui.txt(c));
            likeEmojiTv.setIncludeFontPadding(false);
            likeEmojiTv.setGravity(Gravity.CENTER);
            likeEmojiTv.setVisibility(View.GONE);
            like.addView(likeEmojiTv, new LinearLayout.LayoutParams(Ui.dp(c, 20), Ui.dp(c, 20)));
            likeTxt = Ui.tv(c, "Like", 13.5f, Ui.sub(c));
            likeTxt.setIncludeFontPadding(false);
            likeTxt.setPadding(Ui.dp(c, 6), 0, 0, 0);
            like.addView(likeTxt);

            comment = Ui.row(c);
            comment.setGravity(Gravity.CENTER);
            comment.setBackground(Ui.round(c, Ui.inputBg(c), 20));
            comment.setPadding(Ui.dp(c, 10), 0, Ui.dp(c, 10), 0);
            commentIcon = new ImageView(c);
            commentIcon.setImageResource(com.friendbook.social.R.drawable.ic_comment_bubble_outline);
            comment.addView(commentIcon, new LinearLayout.LayoutParams(Ui.dp(c, 19), Ui.dp(c, 19)));
            commentTxt = Ui.tv(c, "", 13.5f, Ui.txt(c));
            commentTxt.setPadding(Ui.dp(c, 6), 0, 0, 0);
            commentTxt.setVisibility(View.GONE);
            comment.addView(commentTxt);

            share = Ui.row(c);
            share.setGravity(Gravity.CENTER);
            share.setBackground(Ui.round(c, Ui.inputBg(c), 20));
            share.setPadding(Ui.dp(c, 10), 0, Ui.dp(c, 10), 0);
            shareIcon = new ImageView(c);
            shareIcon.setImageResource(com.friendbook.social.R.drawable.ic_share_curved_outline);
            share.addView(shareIcon, new LinearLayout.LayoutParams(Ui.dp(c, 20), Ui.dp(c, 20)));
            shareTxt = Ui.tv(c, "", 13.5f, Ui.txt(c));
            shareTxt.setPadding(Ui.dp(c, 6), 0, 0, 0);
            shareTxt.setVisibility(View.GONE);
            share.addView(shareTxt);

            int pillH = Ui.dp(c, 38);
            LinearLayout.LayoutParams a1 = new LinearLayout.LayoutParams(0, pillH, 1);
            a1.rightMargin = Ui.dp(c, 8);
            LinearLayout.LayoutParams a2 = new LinearLayout.LayoutParams(0, pillH, 1);
            a2.rightMargin = Ui.dp(c, 8);
            LinearLayout.LayoutParams a3 = new LinearLayout.LayoutParams(0, pillH, 1);
            actions.addView(like, a1);
            actions.addView(comment, a2);
            actions.addView(share, a3);

            // ---- 100% Identical to PostVH: Inline Comments + Circular Avatar + "Write a comment…" Bar ----
            adInlineCommentsCol = Ui.col(c);
            adInlineCommentsCol.setBackgroundColor(Ui.card(c));

            if (cardInner != null) {
                int ctaIndex = cardInner.indexOfChild(ctaBar);
                if (ctaIndex >= 0) {
                    cardInner.addView(adShowcaseBanner, ctaIndex, new LinearLayout.LayoutParams(-1, Ui.dp(c, 168)));
                } else {
                    cardInner.addView(adShowcaseBanner, new LinearLayout.LayoutParams(-1, Ui.dp(c, 168)));
                }
                cardInner.addView(summaryRow);
                cardInner.addView(actions);
                cardInner.addView(adInlineCommentsCol);
            }

            like.setOnClickListener(v -> {
                Ui.haptic(v);
                View popTarget = likeIcon.getVisibility() == View.VISIBLE ? likeIcon : likeEmojiTv;
                popTarget.setScaleX(0.78f);
                popTarget.setScaleY(0.78f);
                popTarget.animate().scaleX(1.16f).scaleY(1.16f).setDuration(110L)
                        .withEndAction(() -> popTarget.animate().scaleX(1f).scaleY(1f).setDuration(90L).start())
                        .start();
                com.friendbook.social.core.AdsConfig.setOrToggleAdReaction(
                        c, boundSlotOrdinal, null, () -> refreshAdSocialUi(c));
            });
            like.setOnLongClickListener(v -> {
                Reactions.show(like, picked ->
                        com.friendbook.social.core.AdsConfig.setOrToggleAdReaction(
                                c, boundSlotOrdinal, picked, () -> refreshAdSocialUi(c)));
                return true;
            });
            View.OnClickListener openCmts = v -> {
                if (inDetailScreen) return;
                com.friendbook.social.core.AdsConfig.openFeedAdPostDetail(
                        c, boundSlotOrdinal, () -> refreshAdSocialUi(c));
            };
            comment.setOnClickListener(openCmts);
            commentsSummary.setOnClickListener(openCmts);
            reactSummaryWrap.setOnClickListener(v ->
                    com.friendbook.social.core.AdsConfig.showWhoReactedToAd(c, boundSlotOrdinal));
            share.setOnClickListener(v ->
                    com.friendbook.social.core.AdsConfig.shareSponsoredAd(
                            c, boundSlotOrdinal, headlineView.getText(), bodyView.getText(),
                            () -> refreshAdSocialUi(c)));

            // Register all clickable NativeAdView asset views
            nativeAdView.setHeadlineView(headlineView);
            nativeAdView.setBodyView(bodyView);
            nativeAdView.setCallToActionView(ctaButton);
            nativeAdView.setIconView(iconView);
            nativeAdView.setPriceView(priceView);
            nativeAdView.setStarRatingView(starsView);
            nativeAdView.setStoreView(storeView);
            nativeAdView.setAdvertiserView(advertiserView);
            nativeAdView.setMediaView(mediaView);
        }

        private void refreshAdSocialUi(Context c) {
            com.friendbook.social.core.AdsConfig.resolveUniqueAdId(c, boundSlotOrdinal);
            Models.Post adPost = com.friendbook.social.core.AdsConfig.getOrCreateAdPost(boundSlotOrdinal);
            String mine = com.friendbook.social.core.AdsConfig.getAdMyReaction(c, boundSlotOrdinal);
            if (Fb.uid() == null || Fb.uid().isEmpty()) mine = "";
            boolean iReacted = mine != null && !mine.isEmpty();
            int total = com.friendbook.social.core.AdsConfig.getAdLikeCount(c, boundSlotOrdinal);
            int effectiveTotal = iReacted ? Math.max(1, total) : Math.max(0, total);
            int cmts = com.friendbook.social.core.AdsConfig.getAdCommentCount(c, boundSlotOrdinal);
            int shares = com.friendbook.social.core.AdsConfig.getAdShareCount(c, boundSlotOrdinal);

            // 1. Reaction Summary Row (100% identical to PostVH.renderReactionBar!)
            if (effectiveTotal > 0) {
                List<String> activeTypes = com.friendbook.social.core.FastCache.getReactionTypes(adPost.id);
                if (activeTypes.isEmpty() && adPost.reactionsMap != null && !adPost.reactionsMap.isEmpty()) {
                    activeTypes = Reactions.computeTopTypesFromMap(adPost.reactionsMap);
                }
                List<String> displayTypes = new ArrayList<>(activeTypes);
                if (iReacted && !displayTypes.contains(mine)) displayTypes.add(0, mine);
                if (displayTypes.isEmpty()) displayTypes.add(iReacted ? mine : "like");

                boolean showThumbBadge = displayTypes.contains("like");
                StringBuilder extraEmojis = new StringBuilder();
                int emojiCount = showThumbBadge ? 1 : 0;
                for (String rType : displayTypes) {
                    if ("like".equals(rType)) continue;
                    if (emojiCount >= 3) break;
                    extraEmojis.append(Reactions.emojiFor(rType));
                    emojiCount++;
                }
                reactBadgeIv.setVisibility(showThumbBadge ? View.VISIBLE : View.GONE);
                if (extraEmojis.length() > 0) {
                    extraReactsTv.setText(extraEmojis.toString());
                    extraReactsTv.setPadding(showThumbBadge ? Ui.dp(c, 2) : 0, 0, 0, 0);
                    extraReactsTv.setVisibility(View.VISIBLE);
                } else {
                    extraReactsTv.setText("");
                    extraReactsTv.setVisibility(View.GONE);
                }

                String summaryLabel;
                if (iReacted) {
                    if (effectiveTotal == 1) summaryLabel = "You";
                    else if (effectiveTotal == 2) summaryLabel = "You and 1 other";
                    else summaryLabel = "You and " + Format.count(effectiveTotal - 1) + " others";
                } else {
                    summaryLabel = Format.count(effectiveTotal);
                }
                tagSummary.setText(summaryLabel);
                tagSummary.setVisibility(View.VISIBLE);
                reactSummaryWrap.setVisibility(View.VISIBLE);
            } else {
                reactSummaryWrap.setVisibility(View.GONE);
            }

            StringBuilder right = new StringBuilder();
            if (cmts > 0) right.append(Format.count(cmts)).append(cmts == 1 ? " comment" : " comments");
            if (shares > 0) {
                if (right.length() > 0) right.append(" · ");
                right.append(Format.count(shares)).append(shares == 1 ? " share" : " shares");
            }
            commentsSummary.setText(right);
            commentsSummary.setVisibility(right.length() > 0 ? View.VISIBLE : View.GONE);
            summaryRow.setVisibility((effectiveTotal > 0 || cmts > 0 || shares > 0) ? View.VISIBLE : View.GONE);

            // 2. Three Rounded Pill Capsule Buttons (100% identical to PostVH!)
            int pillBg = Ui.inputBg(c);
            int iconTint = Ui.txt(c);
            int neutralTint = Ui.sub(c);

            if (!iReacted) {
                like.setBackground(Ui.round(c, pillBg, 20));
                likeIcon.setVisibility(View.VISIBLE);
                likeIcon.setImageResource(com.friendbook.social.R.drawable.ic_like_outline);
                likeIcon.setColorFilter(neutralTint);
                likeEmojiTv.setVisibility(View.GONE);
                likeTxt.setText("Like");
                likeTxt.setTextColor(neutralTint);
                likeTxt.setTypeface(android.graphics.Typeface.DEFAULT);
                likeTxt.setVisibility(View.VISIBLE);
            } else if ("like".equals(mine)) {
                like.setBackground(Ui.roundStroke(c, 0x1A1877F2, 20, 0x551877F2, 1));
                likeIcon.setVisibility(View.VISIBLE);
                likeIcon.setImageResource(com.friendbook.social.R.drawable.ic_like_filled);
                likeIcon.clearColorFilter();
                likeEmojiTv.setVisibility(View.GONE);
                likeTxt.setText("Like");
                likeTxt.setTextColor(Ui.BLUE);
                likeTxt.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                likeTxt.setVisibility(View.VISIBLE);
            } else {
                int rxColor = Reactions.colorFor(mine);
                int tintBg = (rxColor & 0x00FFFFFF) | 0x1A000000;
                int tintStroke = (rxColor & 0x00FFFFFF) | 0x55000000;
                like.setBackground(Ui.roundStroke(c, tintBg, 20, tintStroke, 1));
                likeIcon.setVisibility(View.GONE);
                likeEmojiTv.setText(Reactions.emojiFor(mine));
                likeEmojiTv.setVisibility(View.VISIBLE);
                likeTxt.setText(Reactions.labelFor(mine));
                likeTxt.setTextColor(rxColor);
                likeTxt.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                likeTxt.setVisibility(View.VISIBLE);
            }

            comment.setBackground(Ui.round(c, pillBg, 20));
            commentIcon.setColorFilter(iconTint);
            if (cmts > 0) {
                commentTxt.setText(Format.count(cmts));
                commentTxt.setTextColor(iconTint);
                commentTxt.setVisibility(View.VISIBLE);
            } else {
                commentTxt.setText("");
                commentTxt.setVisibility(View.GONE);
            }

            share.setBackground(Ui.round(c, pillBg, 20));
            shareIcon.setColorFilter(iconTint);
            if (shares > 0) {
                shareTxt.setText(Format.count(shares));
                shareTxt.setTextColor(iconTint);
                shareTxt.setVisibility(View.VISIBLE);
            } else {
                shareTxt.setText("");
                shareTxt.setVisibility(View.GONE);
            }

            // 3. Inline Comments + Circular Avatar + "Write a comment…" Bar (100% identical to PostVH!)
            adInlineCommentsCol.removeAllViews();
            if (inDetailScreen) {
                adInlineCommentsCol.setVisibility(View.GONE);
                return;
            }
            adInlineCommentsCol.setVisibility(View.VISIBLE);
            adInlineCommentsCol.addView(Ui.divider(c));

            List<Models.Comment> list = adPost.inlineComments != null ? adPost.inlineComments : new ArrayList<>();
            if (cmts > 2 || (cmts > 0 && list.isEmpty())) {
                TextView viewAll = Ui.tvBold(c, "View all " + cmts + (cmts == 1 ? " comment…" : " comments…"), 13, Ui.sub(c));
                Ui.pad(viewAll, 12, 8, 12, 4);
                viewAll.setOnClickListener(v -> com.friendbook.social.core.AdsConfig.openFeedAdPostDetail(
                        c, boundSlotOrdinal, () -> refreshAdSocialUi(c)));
                adInlineCommentsCol.addView(viewAll);
            }

            int startIdx = Math.max(0, list.size() - 2);
            for (int i = startIdx; i < list.size(); i++) {
                final Models.Comment cm = list.get(i);
                if (cm == null) continue;
                LinearLayout row = Ui.row(c);
                row.setGravity(Gravity.TOP);
                Ui.pad(row, 12, 5, 12, 4);

                ImageView av = new ImageView(c);
                int s = Ui.dp(c, 28);
                row.addView(av, new LinearLayout.LayoutParams(s, s));
                Models.User cachedU = com.friendbook.social.core.FastCache.getUser(cm.authorId);
                String uPhoto = (cachedU != null && cachedU.photoUrl != null && !cachedU.photoUrl.isEmpty())
                        ? cachedU.photoUrl : cm.authorPhoto;
                String uName = (cachedU != null && cachedU.displayName != null && !cachedU.displayName.isEmpty())
                        ? cachedU.displayName : (cm.authorName == null || cm.authorName.isEmpty() ? "friendbook User" : cm.authorName);
                Ui.avatar(c, av, uPhoto);

                LinearLayout bubble = Ui.col(c);
                bubble.setBackground(Ui.round(c, Ui.inputBg(c), 14));
                Ui.pad(bubble, 10, 6, 10, 6);
                LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, -2);
                bp.leftMargin = Ui.dp(c, 8);
                bubble.addView(Ui.tvBold(c, uName, 12.5f, Ui.txt(c)));
                String bodyTxt = cm.content != null && !cm.content.isEmpty()
                        ? cm.content : (cm.imageUrl != null && !cm.imageUrl.isEmpty() ? "📷 Sent a photo" : "");
                TextView bodyT = Ui.tv(c, bodyTxt, 13.5f, Ui.txt(c));
                bodyT.setText(com.friendbook.social.core.Mentions.styled(bodyTxt, cm.mentions));
                bodyT.setMaxLines(3);
                bubble.addView(bodyT);
                bubble.setOnClickListener(v -> com.friendbook.social.core.AdsConfig.openFeedAdPostDetail(
                        c, boundSlotOrdinal, () -> refreshAdSocialUi(c)));
                row.addView(bubble, bp);
                adInlineCommentsCol.addView(row);
            }

            LinearLayout quickRow = Ui.row(c);
            quickRow.setGravity(Gravity.CENTER_VERTICAL);
            Ui.pad(quickRow, 12, 6, 12, 9);
            ImageView myAv = new ImageView(c);
            int ms = Ui.dp(c, 26);
            quickRow.addView(myAv, new LinearLayout.LayoutParams(ms, ms));
            Ui.avatar(c, myAv, Fb.myPhoto());
            TextView hintPill = Ui.tv(c, "Write a comment…", 13, Ui.sub(c));
            hintPill.setBackground(Ui.round(c, Ui.inputBg(c), 18));
            Ui.pad(hintPill, 12, 6, 12, 6);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(0, -2, 1);
            hlp.leftMargin = Ui.dp(c, 8);
            quickRow.addView(hintPill, hlp);
            quickRow.setOnClickListener(v -> com.friendbook.social.core.AdsConfig.openFeedAdPostDetail(
                    c, boundSlotOrdinal, () -> refreshAdSocialUi(c)));
            adInlineCommentsCol.addView(quickRow);
        }

        private void populateShowcaseFallback(Context c, int slotOrdinal) {
            com.friendbook.social.core.AdsConfig.SponsoredCreative cr =
                    com.friendbook.social.core.AdsConfig.getCreativeForSlot(c, slotOrdinal);
            headlineView.setText(cr.headline);
            advertiserView.setText(cr.advertiser + " · Sponsored");
            advertiserView.setVisibility(View.VISIBLE);
            bodyView.setText(cr.body);
            bodyView.setVisibility(View.VISIBLE);
            ctaButton.setText(cr.cta);
            ctaButton.setVisibility(View.VISIBLE);
            iconView.setImageDrawable(com.friendbook.social.core.AdsConfig.createCompanyLogoDrawable(c, cr));
            iconView.setVisibility(View.VISIBLE);
            mediaView.setVisibility(View.GONE);

            android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                    new int[]{cr.bannerColorStart, cr.bannerColorEnd});
            gd.setCornerRadius(0f);
            adShowcaseBanner.setBackground(gd);
            adBannerBadgeTv.setText(cr.bannerBadge);
            adBannerTitleTv.setText(cr.bannerBigTitle);
            adBannerSubTv.setText(cr.bannerSubTitle);
            adShowcaseBanner.setVisibility(View.VISIBLE);

            starsView.setRating(cr.stars);
            starsView.setVisibility(View.VISIBLE);
            storeView.setText(cr.storeOrPrice);
            storeView.setVisibility(View.VISIBLE);
            priceView.setText("Verified Partner");
            priceView.setVisibility(View.VISIBLE);
        }

        private void destroyCurrentAd() {
            if (currentNativeAd != null && !inDetailScreen && boundSlotOrdinal >= 0) {
                com.friendbook.social.core.AdsConfig.disposeShownSlotAd(
                        itemView.getContext(), boundSlotOrdinal, currentNativeAd);
            }
            currentNativeAd = null;
            boundNativeAdViewTarget = null;
        }

        private void collapse() {
            itemView.setVisibility(View.GONE);
            ViewGroup.LayoutParams lp = itemView.getLayoutParams();
            if (lp != null) {
                lp.height = 0;
                if (lp instanceof ViewGroup.MarginLayoutParams) {
                    ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
                    mlp.topMargin = 0;
                    mlp.bottomMargin = 0;
                    mlp.leftMargin = 0;
                    mlp.rightMargin = 0;
                }
                itemView.setLayoutParams(lp);
            }
        }

        private void expand(Context c) {
            itemView.setVisibility(View.VISIBLE);
            ViewGroup.LayoutParams lp = itemView.getLayoutParams();
            if (lp != null) {
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT;
                if (lp instanceof ViewGroup.MarginLayoutParams) {
                    ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
                    // 14dp top & bottom buffer keeps safe policy distance from Like/Comment buttons
                    mlp.topMargin = Ui.dp(c, 14);
                    mlp.bottomMargin = Ui.dp(c, 14);
                    mlp.leftMargin = Ui.dp(c, 8);
                    mlp.rightMargin = Ui.dp(c, 8);
                }
                itemView.setLayoutParams(lp);
            }
        }

        private void clearPendingReveal() {
            if (pendingRevealList != null && pendingRevealListener != null)
                pendingRevealList.removeOnScrollListener(pendingRevealListener);
            pendingRevealList = null;
            pendingRevealListener = null;
        }

        /** A late ad must not stay hidden forever just because it arrived mid-scroll. */
        private void revealAfterSafeScroll(final androidx.recyclerview.widget.RecyclerView list, final int sequence) {
            clearPendingReveal();
            pendingRevealList = list;
            final androidx.recyclerview.widget.RecyclerView.OnScrollListener listener =
                    new androidx.recyclerview.widget.RecyclerView.OnScrollListener() {
                private void tryReveal() {
                    if (sequence != requestSeq || list != itemView.getParent()) {
                        clearPendingReveal();
                        return;
                    }
                    if (list.getScrollState() != androidx.recyclerview.widget.RecyclerView.SCROLL_STATE_IDLE
                            || !(list.getLayoutManager() instanceof androidx.recyclerview.widget.LinearLayoutManager)) return;
                    int position = getBindingAdapterPosition();
                    if (position == androidx.recyclerview.widget.RecyclerView.NO_POSITION) {
                        clearPendingReveal();
                        return;
                    }
                    int first = ((androidx.recyclerview.widget.LinearLayoutManager) list.getLayoutManager())
                            .findFirstVisibleItemPosition();
                    // Only expand below the current reading anchor; if this slot is
                    // currently the anchor, wait for the next safe idle position.
                    if (position <= first) return;
                    clearPendingReveal();
                    list.post(() -> {
                        if (sequence == requestSeq && getBindingAdapterPosition() == position)
                            owner.notifyItemChanged(position);
                    });
                }
                @Override public void onScrollStateChanged(androidx.recyclerview.widget.RecyclerView rv, int state) {
                    if (state == androidx.recyclerview.widget.RecyclerView.SCROLL_STATE_IDLE) tryReveal();
                }
                @Override public void onScrolled(androidx.recyclerview.widget.RecyclerView rv, int dx, int dy) {
                    if (rv.getScrollState() == androidx.recyclerview.widget.RecyclerView.SCROLL_STATE_IDLE) tryReveal();
                }
            };
            pendingRevealListener = listener;
            list.addOnScrollListener(listener);
            list.post(() -> {
                if (list.getScrollState() == androidx.recyclerview.widget.RecyclerView.SCROLL_STATE_IDLE)
                    listener.onScrollStateChanged(list, androidx.recyclerview.widget.RecyclerView.SCROLL_STATE_IDLE);
            });
        }

        void loadFreshFeedNativeAd(final String rawUnitId, final int slotOrdinal) {
            loadFreshFeedNativeAd(rawUnitId, slotOrdinal, false);
        }

        /**
         * Binds a preloaded NativeAd from the 5-ad Feed Pool (`AdsConfig.getOrPollFeedAd`).
         * NEVER calls `loadAd` inside `onBindViewHolder` and NEVER blocks feed scrolling!
         * If no ad is ready (or if ad loading failed), collapses cleanly so posts show without an ad.
         */
        void loadFreshFeedNativeAd(final String rawUnitId, final int slotOrdinal, final boolean preserveExistingSlotAd) {
            this.inDetailScreen = preserveExistingSlotAd;
            final Context ctx = itemView.getContext();
            if (!com.friendbook.social.core.AdsConfig.nativeAdsEnabled()
                    || !com.friendbook.social.core.ConsentManager.canRequestAds(ctx)) {
                ++requestSeq;
                clearPendingReveal();
                destroyCurrentAd();
                collapse();
                return;
            }
            if (this.boundSlotOrdinal == slotOrdinal
                    && com.friendbook.social.core.AdsConfig.isCurrentFeedSlotAd(slotOrdinal, currentNativeAd)) {
                if (boundNativeAdViewTarget != currentNativeAd) {
                    expand(ctx);
                    populateNativeAdView(currentNativeAd, ctx);
                    refreshAdSocialUi(ctx);
                }
                return;
            }

            final int mySeq = ++requestSeq;
            clearPendingReveal();
            destroyCurrentAd();
            this.boundSlotOrdinal = slotOrdinal;
            this.adRequestInFlight = false;

            com.friendbook.social.core.AdsConfig.resolveUniqueAdId(ctx, slotOrdinal);
            com.google.android.gms.ads.nativead.NativeAd preloaded =
                    com.friendbook.social.core.AdsConfig.getOrPollFeedAd(ctx, slotOrdinal);
            if (preloaded != null) {
                currentNativeAd = preloaded;
                expand(ctx);
                populateNativeAdView(preloaded, ctx);
                refreshAdSocialUi(ctx);
                com.friendbook.social.core.AdsConfig.hydrateAdSocialFromFirestore(ctx, slotOrdinal, () -> {
                    if (mySeq == requestSeq && currentNativeAd != null) refreshAdSocialUi(ctx);
                });
                return;
            }

            // No preloaded ad ready yet — collapse immediately so feed scrolling is 100% non-blocking
            // and posts display without an ad if loading fails (no retry loop).
            collapse();
            adRequestInFlight = true;
            com.friendbook.social.core.AdsConfig.registerFeedSlotWaiter(slotOrdinal, readyAd -> {
                if (mySeq != requestSeq) return;
                adRequestInFlight = false;
                if (readyAd == null || currentNativeAd != null || !com.friendbook.social.core.AdsConfig.nativeAdsEnabled()
                        || !com.friendbook.social.core.ConsentManager.canRequestAds(ctx)) {
                    return;
                }
                // Do not grow a zero-height slot during a gesture or above the
                // reading anchor. Queue a one-shot safe rebind instead of silently
                // losing the callback (the old slot could remain blank forever).
                if (!(itemView.getParent() instanceof RecyclerView)) return;
                RecyclerView list=(RecyclerView)itemView.getParent();
                if (list.getScrollState()!=RecyclerView.SCROLL_STATE_IDLE
                        || !(list.getLayoutManager() instanceof androidx.recyclerview.widget.LinearLayoutManager)
                        || getBindingAdapterPosition()<=((androidx.recyclerview.widget.LinearLayoutManager)list.getLayoutManager()).findFirstVisibleItemPosition()) {
                    revealAfterSafeScroll(list,mySeq);
                    return;
                }
                currentNativeAd = readyAd;
                expand(ctx);
                populateNativeAdView(readyAd, ctx);
                refreshAdSocialUi(ctx);
                com.friendbook.social.core.AdsConfig.hydrateAdSocialFromFirestore(ctx, slotOrdinal, () -> {
                    if (mySeq == requestSeq && currentNativeAd != null) refreshAdSocialUi(ctx);
                });
            });
            com.friendbook.social.core.AdsConfig.ensureFeedPoolReplenished(ctx);
        }

        private void populateNativeAdView(com.google.android.gms.ads.nativead.NativeAd ad, Context c) {
            if (boundNativeAdViewTarget == ad) return;
            boundNativeAdViewTarget = ad;
            adShowcaseBanner.setVisibility(View.GONE);
            headlineView.setText(ad.getHeadline() != null ? ad.getHeadline() : "Sponsored");

            if (ad.getMediaContent() != null) {
                mediaView.setMediaContent(ad.getMediaContent());
                mediaView.setVisibility(View.VISIBLE);
            } else {
                mediaView.setVisibility(View.GONE);
            }

            if (ad.getBody() == null || ad.getBody().isEmpty()) {
                bodyView.setVisibility(View.GONE);
            } else {
                bodyView.setVisibility(View.VISIBLE);
                bodyView.setText(ad.getBody());
            }

            if (ad.getCallToAction() == null || ad.getCallToAction().isEmpty()) {
                ctaButton.setVisibility(View.GONE);
            } else {
                ctaButton.setVisibility(View.VISIBLE);
                ctaButton.setText(ad.getCallToAction());
            }

            if (ad.getIcon() == null || ad.getIcon().getDrawable() == null) {
                iconView.setVisibility(View.GONE);
            } else {
                iconView.setImageDrawable(ad.getIcon().getDrawable());
                iconView.setClipToOutline(true);
                iconView.setBackground(Ui.circle(Ui.inputBg(c)));
                iconView.setVisibility(View.VISIBLE);
            }

            if (ad.getAdvertiser() == null || ad.getAdvertiser().isEmpty()) {
                advertiserView.setVisibility(View.GONE);
            } else {
                advertiserView.setText(ad.getAdvertiser());
                advertiserView.setVisibility(View.VISIBLE);
            }

            if (ad.getStarRating() == null) {
                starsView.setVisibility(View.GONE);
            } else {
                starsView.setRating(ad.getStarRating().floatValue());
                starsView.setVisibility(View.VISIBLE);
            }

            if (ad.getStore() == null || ad.getStore().isEmpty()) {
                storeView.setVisibility(View.GONE);
            } else {
                storeView.setVisibility(View.VISIBLE);
                storeView.setText(ad.getStore());
            }

            if (ad.getPrice() == null || ad.getPrice().isEmpty()) {
                priceView.setVisibility(View.GONE);
            } else {
                priceView.setVisibility(View.VISIBLE);
                priceView.setText(ad.getPrice());
            }

            nativeAdView.setNativeAd(ad);
        }

        void onRecycled() {
            requestSeq++;
            clearPendingReveal();
            adRequestInFlight = false;
            if (!inDetailScreen && boundSlotOrdinal >= 0) {
                com.friendbook.social.core.AdsConfig.disposeShownSlotAd(
                        itemView.getContext(), boundSlotOrdinal, currentNativeAd);
            }
            currentNativeAd = null;
            boundNativeAdViewTarget = null;
            collapse();
        }
    }

    class PostVH extends RecyclerView.ViewHolder {
        ImageView avatar, image, tick;
        ImageView reactBadgeIv, likeIcon, commentIcon, shareIcon;
        TextView name, meta, more, closeBtn, content;
        TextView extraReactsTv, likeEmojiTv, likeTxt, commentTxt, shareTxt;
        final FrameLayout feedBanner;
        String bannerPostId;
        TextView tagSummary, commentsSummary;
        TextView sharedName, sharedContent, playBadge, pageBadge;
        LinearLayout like, comment, share, reactSummaryWrap;
        LinearLayout specialBox, sharedBox, pollBox, summaryRow, inlineCommentsBox;
        TextView inlineViewAll;
        final LinearLayout[] inlineRows = new LinearLayout[2];
        final ImageView[] inlineAvs = new ImageView[2];
        final LinearLayout[] inlineBubbles = new LinearLayout[2];
        final TextView[] inlineAuthors = new TextView[2];
        final TextView[] inlineBodies = new TextView[2];
        LinearLayout inlineQuickRow;
        ImageView inlineMyAv;
        TextView inlineHintPill;
        LinearLayout firstPostDiscoveryBox, firstPostPymkCard, firstPostPymkRow, firstPostReelCard;
        FrameLayout firstPostReelPreviewBox;
        ImageView firstPostReelThumbIv;
        TextView firstPostReelCaptionTv;
        String boundMyAvUrl;
        Models.Post boundPhotoPost;
        String boundPhotoUrl;
        View.OnTouchListener photoTouchListener;
        FrameLayout mediaWrap;
        ListenerRegistration reactReg;

        PostVH(Context c) {
            super(cardRoot(c));
            LinearLayout card = (LinearLayout) itemView;

            // ---- top row: 42dp circular avatar · bold name (+time below) · •••  ✕ ----
            LinearLayout head = Ui.row(c);
            head.setGravity(Gravity.CENTER_VERTICAL);
            Ui.pad(head, 12, 10, 8, 6);
            avatar = new ImageView(c);
            int s = Ui.dp(c, 42);
            head.addView(avatar, new LinearLayout.LayoutParams(s, s));
            LinearLayout nameCol = Ui.col(c);
            LinearLayout.LayoutParams ncp = new LinearLayout.LayoutParams(0, -2, 1);
            ncp.leftMargin = Ui.dp(c, 10);
            LinearLayout nameRow = Ui.row(c);
            nameRow.setGravity(Gravity.CENTER_VERTICAL);
            name = Ui.tvBold(c, "", 15, Ui.txt(c));
            tick = new ImageView(c);
            tick.setImageResource(com.friendbook.social.R.drawable.ic_verified);
            tick.setVisibility(View.GONE);
            int ts = Ui.dp(c, 15);
            LinearLayout.LayoutParams tll = new LinearLayout.LayoutParams(ts, ts);
            tll.leftMargin = Ui.dp(c, 5);
            nameRow.addView(name);
            nameRow.addView(tick, tll);
            meta = Ui.tv(c, "", 12, Ui.sub(c));
            nameCol.addView(nameRow);
            nameCol.addView(meta);
            head.addView(nameCol, ncp);
            more = Ui.tvBold(c, "•••", 16, Ui.sub(c));
            more.setPadding(Ui.dp(c, 10), Ui.dp(c, 6), Ui.dp(c, 8), Ui.dp(c, 6));
            head.addView(more);
            closeBtn = Ui.tvBold(c, "✕", 16, Ui.sub(c));
            closeBtn.setPadding(Ui.dp(c, 8), Ui.dp(c, 6), Ui.dp(c, 6), Ui.dp(c, 6));
            head.addView(closeBtn);
            card.addView(head);

            // ---- special friendbook banner (Life Event / Q&A / Marketplace) ----
            specialBox = Ui.col(c);
            Ui.pad(specialBox, 12, 2, 12, 6);
            specialBox.setVisibility(View.GONE);
            card.addView(specialBox);

            // ---- content: 16sp text OR Colored Background Card ----
            content = Ui.tv(c, "", 16, Ui.txt(c));
            Ui.pad(content, 12, 2, 12, 8);
            com.friendbook.social.core.LinkUtils.makeLinksClickable(content);
            card.addView(content, new LinearLayout.LayoutParams(-1, -2));

            // ---- poll rows ----
            pollBox = Ui.col(c);
            Ui.pad(pollBox, 12, 2, 12, 6);
            card.addView(pollBox);

            // ---- shared embed ----
            sharedBox = Ui.col(c);
            sharedBox.setBackground(Ui.roundStroke(c, Ui.bg(c), 10, Ui.div(c), 1));
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
            sp.setMargins(Ui.dp(c, 12), 0, Ui.dp(c, 12), Ui.dp(c, 8));
            sharedBox.setLayoutParams(sp);
            Ui.pad(sharedBox, 10, 10, 10, 10);
            sharedName = Ui.tvBold(c, "", 13, Ui.txt(c));
            sharedContent = Ui.tv(c, "", 13, Ui.sub(c));
            sharedContent.setMaxLines(4);
            sharedBox.addView(sharedName);
            sharedBox.addView(sharedContent);
            card.addView(sharedBox);

            // ---- media: single full-width edge-to-edge image with fixed height (zero scroll height jump!) ----
            mediaWrap = new FrameLayout(c);
            mediaWrap.setBackgroundColor(Ui.isDark(c) ? 0xFF141518 : 0xFFF0F2F5);
            card.addView(mediaWrap, new LinearLayout.LayoutParams(-1, Ui.dp(c, 420)));
            image = new ImageView(c);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            mediaWrap.addView(image, new FrameLayout.LayoutParams(-1, -1));
            final GestureDetector gd = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent e) { return true; }
                @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                    if (boundPhotoPost == null || boundPhotoUrl == null) return false;
                    Intent i = new Intent(c, FullscreenMediaActivity.class);
                    i.putExtra("type", "image");
                    i.putExtra("url", boundPhotoUrl);
                    i.putExtra("post_id", boundPhotoPost.id);
                    i.putExtra("title", boundPhotoPost.authorName);
                    c.startActivity(i);
                    return true;
                }
                @Override public boolean onDoubleTap(MotionEvent e) {
                    if (boundPhotoPost != null && Prefs.doubleTapToLike(c)) {
                        Ui.haptic(image);
                        String curRx = Reactions.resolveCurrentUserReaction(boundPhotoPost);
                        if (!"love".equals(curRx)) {
                            Reactions.apply(c, boundPhotoPost, "love");
                        }
                        renderReactionBar(c, PostVH.this, boundPhotoPost,
                                Reactions.resolveCurrentUserReaction(boundPhotoPost),
                                com.friendbook.social.core.FastCache.getReactionTotal(boundPhotoPost.id, boundPhotoPost.likes));
                        animateLikePop(PostVH.this);
                        Ui.toast(c, "❤️ Loved!");
                        return true;
                    }
                    return false;
                }
            });
            photoTouchListener = (v, ev) -> gd.onTouchEvent(ev);
            playBadge = Ui.tv(c, "", 14, 0xEEFFFFFF);
            playBadge.setGravity(Gravity.CENTER);
            playBadge.setBackgroundColor(0x99000000);
            playBadge.setVisibility(View.GONE);
            mediaWrap.addView(playBadge, new FrameLayout.LayoutParams(-1, -1));
            pageBadge = Ui.tvBold(c, "", 12, 0xFFFFFFFF);
            pageBadge.setBackground(Ui.round(c, 0x99000000, 20));
            Ui.pad(pageBadge, 8, 4, 8, 4);
            pageBadge.setVisibility(View.GONE);
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.TOP);
            blp.setMargins(0, Ui.dp(c, 10), Ui.dp(c, 10), 0);
            mediaWrap.addView(pageBadge, blp);

            // ---- Pro Clickable Summary Row: Left=[🔵👍 / ❤️😂] "2" or "You and 2 others" | Right="2 comments" ----
            summaryRow = Ui.row(c);
            summaryRow.setGravity(Gravity.CENTER_VERTICAL);
            summaryRow.setMinimumHeight(Ui.dp(c, 32));
            Ui.pad(summaryRow, 12, 6, 12, 4);
            summaryRow.setVisibility(View.GONE);

            reactSummaryWrap = Ui.row(c);
            reactSummaryWrap.setGravity(Gravity.CENTER_VERTICAL);
            reactSummaryWrap.setMinimumHeight(Ui.dp(c, 22));
            reactSummaryWrap.setPadding(0, 0, Ui.dp(c, 12), 0);

            reactBadgeIv = new ImageView(c);
            reactBadgeIv.setImageResource(com.friendbook.social.R.drawable.ic_reaction_like_badge);
            int badgeSz = Ui.dp(c, 18);
            reactSummaryWrap.addView(reactBadgeIv, new LinearLayout.LayoutParams(badgeSz, badgeSz));

            extraReactsTv = Ui.tv(c, "", 13.5f, Ui.txt(c));
            extraReactsTv.setIncludeFontPadding(false);
            extraReactsTv.setGravity(Gravity.CENTER_VERTICAL);
            extraReactsTv.setPadding(Ui.dp(c, 2), 0, 0, 0);
            extraReactsTv.setVisibility(View.GONE);
            reactSummaryWrap.addView(extraReactsTv, new LinearLayout.LayoutParams(-2, Ui.dp(c, 20)));

            tagSummary = Ui.tv(c, "", 13.5f, Ui.sub(c));
            tagSummary.setIncludeFontPadding(false);
            tagSummary.setGravity(Gravity.CENTER_VERTICAL);
            tagSummary.setPadding(Ui.dp(c, 6), 0, 0, 0);
            reactSummaryWrap.addView(tagSummary);

            summaryRow.addView(reactSummaryWrap);
            View spacer = new View(c);
            summaryRow.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1));
            commentsSummary = Ui.tv(c, "", 13.5f, Ui.sub(c));
            commentsSummary.setIncludeFontPadding(false);
            commentsSummary.setPadding(Ui.dp(c, 8), 0, 0, 0);
            summaryRow.addView(commentsSummary);
            card.addView(summaryRow);

            // ---- 3 Rounded Pill Capsule Buttons (Hollow Outline Unliked -> Solid #1877F2 Blue Liked / Emoji Reacted!) ----
            LinearLayout actions = Ui.row(c);
            Ui.pad(actions, 10, 4, 10, 10);

            like = pillContainer(c);
            likeIcon = new ImageView(c);
            likeIcon.setImageResource(com.friendbook.social.R.drawable.ic_like_outline);
            like.addView(likeIcon, new LinearLayout.LayoutParams(Ui.dp(c, 20), Ui.dp(c, 20)));
            likeEmojiTv = Ui.tv(c, "", 15.5f, Ui.txt(c));
            likeEmojiTv.setIncludeFontPadding(false);
            likeEmojiTv.setGravity(Gravity.CENTER);
            likeEmojiTv.setVisibility(View.GONE);
            like.addView(likeEmojiTv, new LinearLayout.LayoutParams(Ui.dp(c, 20), Ui.dp(c, 20)));
            likeTxt = Ui.tv(c, "", 13.5f, Ui.txt(c));
            likeTxt.setIncludeFontPadding(false);
            likeTxt.setPadding(Ui.dp(c, 6), 0, 0, 0);
            likeTxt.setVisibility(View.GONE);
            like.addView(likeTxt);

            comment = pillContainer(c);
            commentIcon = new ImageView(c);
            commentIcon.setImageResource(com.friendbook.social.R.drawable.ic_comment_bubble_outline);
            comment.addView(commentIcon, new LinearLayout.LayoutParams(Ui.dp(c, 19), Ui.dp(c, 19)));
            commentTxt = Ui.tv(c, "", 13.5f, Ui.txt(c));
            commentTxt.setPadding(Ui.dp(c, 6), 0, 0, 0);
            commentTxt.setVisibility(View.GONE);
            comment.addView(commentTxt);

            share = pillContainer(c);
            shareIcon = new ImageView(c);
            shareIcon.setImageResource(com.friendbook.social.R.drawable.ic_share_curved_outline);
            share.addView(shareIcon, new LinearLayout.LayoutParams(Ui.dp(c, 20), Ui.dp(c, 20)));
            shareTxt = Ui.tv(c, "", 13.5f, Ui.txt(c));
            shareTxt.setPadding(Ui.dp(c, 6), 0, 0, 0);
            shareTxt.setVisibility(View.GONE);
            share.addView(shareTxt);

            int pillH = Ui.dp(c, 38);
            LinearLayout.LayoutParams a1 = new LinearLayout.LayoutParams(0, pillH, 1);
            a1.rightMargin = Ui.dp(c, 8);
            LinearLayout.LayoutParams a2 = new LinearLayout.LayoutParams(0, pillH, 1);
            a2.rightMargin = Ui.dp(c, 8);
            LinearLayout.LayoutParams a3 = new LinearLayout.LayoutParams(0, pillH, 1);
            actions.addView(like, a1);
            actions.addView(comment, a2);
            actions.addView(share, a3);
            card.addView(actions);

            // ---- Pre-built Inline Multi-User Comments Preview + Quick Comment Bar (ZERO scroll allocations!) ----
            inlineCommentsBox = Ui.col(c);
            inlineCommentsBox.setBackgroundColor(Ui.card(c));
            inlineCommentsBox.setVisibility(View.GONE);
            inlineCommentsBox.addView(Ui.divider(c));

            inlineViewAll = Ui.tvBold(c, "", 13, Ui.sub(c));
            Ui.pad(inlineViewAll, 12, 8, 12, 4);
            inlineViewAll.setVisibility(View.GONE);
            inlineCommentsBox.addView(inlineViewAll);

            for (int i = 0; i < 2; i++) {
                LinearLayout row = Ui.row(c);
                row.setGravity(Gravity.TOP);
                Ui.pad(row, 12, 5, 12, 4);
                row.setVisibility(View.GONE);

                ImageView av = new ImageView(c);
                int avSz = Ui.dp(c, 28);
                row.addView(av, new LinearLayout.LayoutParams(avSz, avSz));

                LinearLayout bubble = Ui.col(c);
                bubble.setBackground(Ui.round(c, Ui.inputBg(c), 14));
                Ui.pad(bubble, 10, 6, 10, 6);
                LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, -2);
                bp.leftMargin = Ui.dp(c, 8);

                TextView authorT = Ui.tvBold(c, "", 12.5f, Ui.txt(c));
                bubble.addView(authorT);

                TextView bodyT = Ui.tv(c, "", 13.5f, Ui.txt(c));
                com.friendbook.social.core.LinkUtils.makeLinksClickable(bodyT);
                bodyT.setMaxLines(3);
                bubble.addView(bodyT);

                row.addView(bubble, bp);
                inlineCommentsBox.addView(row);

                inlineRows[i] = row;
                inlineAvs[i] = av;
                inlineBubbles[i] = bubble;
                inlineAuthors[i] = authorT;
                inlineBodies[i] = bodyT;
            }

            inlineQuickRow = Ui.row(c);
            inlineQuickRow.setGravity(Gravity.CENTER_VERTICAL);
            Ui.pad(inlineQuickRow, 12, 6, 12, 9);
            inlineMyAv = new ImageView(c);
            int ms = Ui.dp(c, 26);
            inlineQuickRow.addView(inlineMyAv, new LinearLayout.LayoutParams(ms, ms));
            inlineHintPill = Ui.tv(c, "Write a comment…", 13, Ui.sub(c));
            inlineHintPill.setBackground(Ui.round(c, Ui.inputBg(c), 18));
            Ui.pad(inlineHintPill, 12, 6, 12, 6);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(0, -2, 1);
            hlp.leftMargin = Ui.dp(c, 8);
            inlineQuickRow.addView(inlineHintPill, hlp);
            inlineCommentsBox.addView(inlineQuickRow);

            card.addView(inlineCommentsBox, new LinearLayout.LayoutParams(-1, -2));

            feedBanner = new FrameLayout(c);
            feedBanner.setVisibility(View.GONE);
            card.addView(feedBanner, new LinearLayout.LayoutParams(-1, -2));

            // friendbook gap between posts
            View gap = new View(c);
            gap.setBackgroundColor(Ui.bg(c));
            card.addView(gap, new LinearLayout.LayoutParams(-1, Ui.dp(c, 6)));

            // ---- One-Time Top Discovery Sequence right after Post #1: People You May Know -> Featured Reels Card ----
            firstPostDiscoveryBox = Ui.col(c);
            firstPostDiscoveryBox.setBackgroundColor(Ui.bg(c));
            firstPostDiscoveryBox.setVisibility(View.GONE);

            // 1. Facebook-Style "People You May Know" Card
            firstPostPymkCard = Ui.col(c);
            firstPostPymkCard.setBackgroundColor(Ui.card(c));

            LinearLayout pymkHead = Ui.row(c);
            pymkHead.setGravity(Gravity.CENTER_VERTICAL);
            Ui.pad(pymkHead, 14, 12, 12, 8);
            pymkHead.addView(Icons.icon(c, Icons.FRIENDS, 20, Ui.txt(c)));
            TextView pymkTitle = Ui.tvBold(c, "People You May Know", 15.5f, Ui.txt(c));
            pymkTitle.setPadding(Ui.dp(c, 8), 0, 0, 0);
            pymkHead.addView(pymkTitle, new LinearLayout.LayoutParams(0, -2, 1f));
            TextView pymkDots = Ui.tvBold(c, "•••", 16, Ui.sub(c));
            pymkDots.setPadding(Ui.dp(c, 8), Ui.dp(c, 4), Ui.dp(c, 4), Ui.dp(c, 4));
            pymkDots.setOnClickListener(v -> { if (host != null) host.openFindFriends(); });
            pymkHead.addView(pymkDots);
            firstPostPymkCard.addView(pymkHead);

            android.widget.HorizontalScrollView pymkScroll = new android.widget.HorizontalScrollView(c);
            pymkScroll.setHorizontalScrollBarEnabled(false);
            firstPostPymkRow = Ui.row(c);
            Ui.pad(firstPostPymkRow, 8, 2, 8, 6);
            pymkScroll.addView(firstPostPymkRow);
            firstPostPymkCard.addView(pymkScroll, new LinearLayout.LayoutParams(-1, -2));

            TextView seeAllBtn = Ui.tvBold(c, "See all  ›", 14, Ui.sub(c));
            seeAllBtn.setGravity(Gravity.CENTER);
            Ui.pad(seeAllBtn, 12, 10, 12, 12);
            seeAllBtn.setOnClickListener(v -> { if (host != null) host.openFindFriends(); });
            firstPostPymkCard.addView(seeAllBtn, new LinearLayout.LayoutParams(-1, -2));

            firstPostDiscoveryBox.addView(firstPostPymkCard, new LinearLayout.LayoutParams(-1, -2));

            View gapMid = new View(c);
            gapMid.setBackgroundColor(Ui.bg(c));
            firstPostDiscoveryBox.addView(gapMid, new LinearLayout.LayoutParams(-1, Ui.dp(c, 8)));

            // 2. Facebook-Style "🎬 Reels" Vertical Video Showcase Card (tap to open Reels tab)
            firstPostReelCard = Ui.col(c);
            firstPostReelCard.setBackgroundColor(Ui.card(c));

            LinearLayout reelHead = Ui.row(c);
            reelHead.setGravity(Gravity.CENTER_VERTICAL);
            Ui.pad(reelHead, 14, 12, 12, 10);
            reelHead.addView(Icons.icon(c, Icons.VIDEO, 22, Ui.txt(c)));
            TextView reelTitle = Ui.tvBold(c, "Reels", 17, Ui.txt(c));
            reelTitle.setPadding(Ui.dp(c, 8), 0, 0, 0);
            reelHead.addView(reelTitle, new LinearLayout.LayoutParams(0, -2, 1f));
            ImageView reelDots = com.friendbook.social.core.StudioVectorIcons.iconView(c, "more", 18, Ui.sub(c));
            reelDots.setPadding(Ui.dp(c, 8), Ui.dp(c, 8), Ui.dp(c, 4), Ui.dp(c, 8));
            reelDots.setOnClickListener(v -> { if (host != null) host.openReelsTab(pickFeaturedReel()); });
            reelHead.addView(reelDots, new LinearLayout.LayoutParams(Ui.dp(c, 30), Ui.dp(c, 30)));
            firstPostReelCard.addView(reelHead);

            firstPostReelPreviewBox = new FrameLayout(c);
            firstPostReelPreviewBox.setBackground(Ui.round(c, 0xFF18191A, 16));
            firstPostReelPreviewBox.setClipToOutline(true);
            LinearLayout.LayoutParams rpp = new LinearLayout.LayoutParams(-1, Ui.dp(c, 430));
            rpp.setMargins(Ui.dp(c, 12), 0, Ui.dp(c, 12), Ui.dp(c, 14));

            firstPostReelThumbIv = new ImageView(c);
            firstPostReelThumbIv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            firstPostReelPreviewBox.addView(firstPostReelThumbIv, new FrameLayout.LayoutParams(-1, -1));

            // Subtle dark gradient scrim at bottom so view count & play button pop cleanly
            View bottomScrim = new View(c);
            android.graphics.drawable.GradientDrawable scrimGd = new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0x18000000, 0x33000000, 0x99000000});
            bottomScrim.setBackground(scrimGd);
            firstPostReelPreviewBox.addView(bottomScrim, new FrameLayout.LayoutParams(-1, -1));

            // Center Circular Play Button (translucent dark circle + white border + white ▶ icon)
            FrameLayout playCircle = new FrameLayout(c);
            playCircle.setBackground(Ui.roundStroke(c, 0x66000000, 34, 0xEEFFFFFF, 2));
            ImageView playTriangle = com.friendbook.social.core.StudioVectorIcons.iconView(c, "play", 26, 0xFFFFFFFF);
            int triSz = Ui.dp(c, 28);
            FrameLayout.LayoutParams triLp = new FrameLayout.LayoutParams(triSz, triSz, Gravity.CENTER);
            triLp.leftMargin = Ui.dp(c, 3);
            playCircle.addView(playTriangle, triLp);
            int playSz = Ui.dp(c, 68);
            firstPostReelPreviewBox.addView(playCircle, new FrameLayout.LayoutParams(playSz, playSz, Gravity.CENTER));

            // Bottom row: watch prompt only. The view-count chip is gone on purpose - the Home Feed
            // shows no view number, so it never needs to read one.
            LinearLayout bottomMetaRow = Ui.row(c);
            bottomMetaRow.setGravity(Gravity.CENTER_VERTICAL);
            Ui.pad(bottomMetaRow, 14, 10, 14, 12);
            bottomMetaRow.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1f));
            firstPostReelCaptionTv = Ui.tvBold(c, "Tap to watch Reels ›", 12.5f, 0xEEFFFFFF);
            firstPostReelCaptionTv.setShadowLayer(4f, 0f, 1f, 0xCC000000);
            bottomMetaRow.addView(firstPostReelCaptionTv);
            firstPostReelPreviewBox.addView(bottomMetaRow,
                    new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

            firstPostReelCard.addView(firstPostReelPreviewBox, rpp);
            firstPostDiscoveryBox.addView(firstPostReelCard, new LinearLayout.LayoutParams(-1, -2));

            View gapAfterReel = new View(c);
            gapAfterReel.setBackgroundColor(Ui.bg(c));
            firstPostDiscoveryBox.addView(gapAfterReel, new LinearLayout.LayoutParams(-1, Ui.dp(c, 6)));

            card.addView(firstPostDiscoveryBox, new LinearLayout.LayoutParams(-1, -2));
        }

        private static View cardRoot(Context c) {
            LinearLayout card = Ui.col(c);
            card.setBackgroundColor(Ui.card(c));
            card.setLayoutParams(new RecyclerView.LayoutParams(-1, -2));
            return card;
        }

        private static LinearLayout pillContainer(Context c) {
            LinearLayout pill = Ui.row(c);
            pill.setGravity(Gravity.CENTER);
            pill.setBackground(Ui.round(c, Ui.inputBg(c), 20));
            pill.setPadding(Ui.dp(c, 10), 0, Ui.dp(c, 10), 0);
            return pill;
        }
    }
}
