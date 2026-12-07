package com.friendbook.social.profile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.widget.NestedScrollView;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.friendbook.social.bluetick.BlueTickActivity;
import com.friendbook.social.chat.ChatActivity;
import com.friendbook.social.core.Admin;
import com.friendbook.social.core.Cloudinary;
import com.friendbook.social.core.FastCache;
import com.friendbook.social.core.Fb;
import com.friendbook.social.core.Format;
import com.friendbook.social.core.Icons;
import com.friendbook.social.core.Notify;
import com.friendbook.social.core.Ui;
import com.friendbook.social.friends.FollowListActivity;
import com.friendbook.social.friends.UsersAdapter;
import com.friendbook.social.models.Models;
import com.friendbook.social.post.CreatePostActivity;
import com.friendbook.social.post.FeedAdapter;
import com.friendbook.social.post.FullscreenMediaActivity;
import com.friendbook.social.post.PostDetailActivity;
import com.friendbook.social.settings.ArchiveTrashActivity;
import com.friendbook.social.social.PokesActivity;
import com.friendbook.social.story.AddStoryActivity;
import com.friendbook.social.story.StoryViewerActivity;
import com.friendbook.social.d1.documents.DocumentSnapshot;
import com.friendbook.social.d1.documents.FieldValue;
import com.friendbook.social.d1.documents.ListenerRegistration;
import com.friendbook.social.d1.documents.SetOptions;
import com.friendbook.social.d1.documents.WriteBatch;

import java.text.DateFormatSymbols;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Authentic friendbook v525 Pro Profile & Creator Hub:
 * - Top "Data mode" strip + Crisp White Header: [ ‹ ]  User Name  [ ✏️ ] [ 🔍 ] [ ••• ]
 * - Cover photo + bottom-right 📷 camera circle
 * - Left-aligned overlapping 106dp circular Avatar + 📷 camera circle + Right-side Name, Verified Tick & Bold Stats
 * - "🎬 Digital creator" category + Bio
 * - Full-width stacked "[ 📊 Creator Dashboard ]" + "[ ⊕ Add to story ]" buttons (own profile)
 * - Underline Tabs: All | Reels | Photos | Friends | About
 * - "Personal details" card inside All tab (📍 City 🔒 · 🎂 Formatted Birthday · 💞 Relationship · See more details)
 */
public class ProfileActivity extends Activity implements FeedAdapter.Host {

    private static final int REQ_PICK_AVATAR = 801;
    private static final int REQ_PICK_COVER = 802;

    private com.friendbook.social.core.CursorPager postPager,videoPager;
    private TextView moreProfileVideos,moreProfileFriends;
    private com.friendbook.social.core.CursorPager friendPager;
    private String uid;
    private boolean mine;
    private boolean viewAsPublic = false;
    private Models.User user;
    private String attemptedProfileRepairUid = "";
    private String friendState = "none"; // none|friends|outgoing|incoming
    private String incomingRequestId = null;
    private boolean hasOut, hasIn, requestBusy, outgoingKnown;
    private String outgoingRequestId;
    private String requestPendingLabel;
    private int profileAudienceCount=-1;
    private boolean audienceIncludesViewer, viewerFriendKnown;
    private int userPostCount = -1; // unknown until an authenticated D1 count returns
    private ListenerRegistration postCountReg;
    private String profileSearchQuery = "";

    private TextView topTitleTv, editTopIcon, guardBadge;
    private TextView nameT, categoryT, bioT, statsT;
    private String boundAvatarUrl, boundCoverUrl;
    private Map<String, Object> boundProfileFields;
    private ImageView nameTick, cover, avatar;
    private View coverCamBtn, avatarCamBtn;
    private LinearLayout ownActionsCol, visitorActionsRow, moneyRow;
    private TextView creatorDashBtn, addStoryBtn;
    private TextView primaryBtn, messageVisitorBtn, secondaryBtn, modSuspendBtn;
    private TextView subscribeBtn, tickBtn;
    private ListenerRegistration subReg;
    private boolean subscribedActive;

    private final TextView[] tabLabels = new TextView[5];
    private final View[] tabBars = new View[5];
    private int activeTab = 0;

    private LinearLayout allTabBox, reelsBox, photosBox, friendsBox, aboutBox;
    private LinearLayout personalDetailsCard, highlightsWrap, highlightsRow, friendsPreviewCard, emptyPostsBox, viewAsBanner, lockBanner;
    private View tabsRow;
    private TextView pinnedTag, searchFilterBanner;
    private FeedAdapter postsAdapter;
    private UsersAdapter friendsAdapter;
    private PhotosAdapter photosAdapter;
    private ReelsGridAdapter reelsAdapter;

    private final List<Models.Post> allLoadedPosts = new ArrayList<>();
    private ListenerRegistration userReg, friendsReg, ownerFriendsReg, outReg, inReg, postsReg, reelsReg;
    private final List<String> friendIds = new ArrayList<>();
    private final List<String> ownerFriendIds = new ArrayList<>();
    private final Map<String, Models.User> userCache = new HashMap<>();

    private final FastCache.ReactionObserver reactionObserver = (postId, myReact, total) -> {
        if (postsAdapter != null) postsAdapter.onFastReactionUpdate(postId, myReact, total);
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.statusBarLight(this);
        uid = getIntent().getStringExtra("uid");
        if (uid == null) uid = Fb.uid();
        if (uid == null) { finish(); return; }
        mine = uid.equals(Fb.uid());profileActor=Fb.uid();

        LinearLayout root = Ui.col(this);
        root.setBackgroundColor(Ui.bg(this));

        // Crisp White friendbook Profile Header: [ ← ]  User Name   [ ✏️ ] [ 🔍 ] [ ••• ]
        LinearLayout topBar = Ui.row(this);
        topBar.setBackgroundColor(Ui.card(this));
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        Ui.pad(topBar, 6, 6, 10, 6);

        ImageView backBtn = Ui.backArrow(this, Ui.txt(this), v -> finish());
        topBar.addView(backBtn);

        topTitleTv = Ui.tvBold(this, "Profile", 18, Ui.txt(this));
        topTitleTv.setSingleLine(true);
        topBar.addView(topTitleTv, new LinearLayout.LayoutParams(0, -2, 1));

        editTopIcon = Ui.tv(this, "✎", 20, Ui.txt(this));
        Ui.pad(editTopIcon, 10, 4, 10, 4);
        editTopIcon.setVisibility(mine ? View.VISIBLE : View.GONE);
        editTopIcon.setOnClickListener(v -> startActivity(new Intent(this, EditProfileActivity.class)));
        topBar.addView(editTopIcon);

        ImageView searchBtn = Icons.icon(this, Icons.SEARCH, 21, Ui.txt(this));
        searchBtn.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6));
        searchBtn.setOnClickListener(v -> showProfileSearchDialog());
        topBar.addView(searchBtn, new LinearLayout.LayoutParams(Ui.dp(this, 38), Ui.dp(this, 36)));

        TextView topMore = Ui.tvBold(this, "•••", 17, Ui.txt(this));
        Ui.pad(topMore, 10, 4, 8, 4);
        topMore.setOnClickListener(this::moreMenu);
        topBar.addView(topMore);

        root.addView(topBar);
        root.addView(Ui.divider(this));

        // View-As-Public Banner
        viewAsBanner = Ui.row(this);
        viewAsBanner.setBackgroundColor(Ui.BLUE);
        Ui.pad(viewAsBanner, 14, 8, 14, 8);
        viewAsBanner.setVisibility(View.GONE);
        TextView vat = Ui.tvBold(this, "👁 Viewing profile as Public", 13, Color.WHITE);
        viewAsBanner.addView(vat, new LinearLayout.LayoutParams(0, -2, 1));
        TextView exitVa = Ui.roundChip(this, "Exit View As", Color.WHITE, Ui.BLUE, 12);
        Ui.pad(exitVa, 10, 4, 10, 4);
        exitVa.setOnClickListener(v -> {
            viewAsPublic = false;
            viewAsBanner.setVisibility(View.GONE);
            if (user != null) bindUser();
            applyPostsFilter();
        });
        viewAsBanner.addView(exitVa);
        root.addView(viewAsBanner);

        // NestedScrollView ensures 100% of profile posts, reels & photos measure and scroll cleanly!
        NestedScrollView sv = new NestedScrollView(this);
        sv.setFillViewport(true);
        sv.setOnTouchListener((view,event)->{
            if(event.getActionMasked()==android.view.MotionEvent.ACTION_DOWN || event.getActionMasked()==android.view.MotionEvent.ACTION_MOVE)
                profileScrollIntentAt=android.os.SystemClock.elapsedRealtime();
            return false;
        });
        final com.friendbook.social.core.ScrollPageGate[] pageGates={new com.friendbook.social.core.ScrollPageGate(),new com.friendbook.social.core.ScrollPageGate(),new com.friendbook.social.core.ScrollPageGate()};
        sv.setOnScrollChangeListener((androidx.core.widget.NestedScrollView.OnScrollChangeListener)(view,x,y,oldX,oldY)->{
            if(!activeProfile() || android.os.SystemClock.elapsedRealtime()-profileScrollIntentAt>1_000L || y<=oldY || view.getChildCount()==0)return;
            boolean nearEnd=view.getChildAt(0).getBottom()-(y+view.getHeight())<Ui.dp(this,700);
            if(activeTab==0 && postsAdapter!=null && pageGates[0].shouldLoad(y-oldY,nearEnd,postsAdapter.getItemCount()))loadMore();
            else if(activeTab==1 && reelsAdapter!=null && pageGates[1].shouldLoad(y-oldY,nearEnd,reelsAdapter.getItemCount())){if(videoPager!=null)videoPager.next();}
            else if(activeTab==3 && friendsAdapter!=null && pageGates[2].shouldLoad(y-oldY,nearEnd,friendsAdapter.getItemCount())){if(friendPager!=null)friendPager.next();}
        });
        LinearLayout body = Ui.col(this);
        body.setClipChildren(false);
        body.setClipToPadding(false);

        // 3. Unified Hero Stack: Cover Photo (196dp) + White Name Strip + Full Unclipped 136dp Circular Avatar!
        // Using a single FrameLayout with explicit minimumHeight guarantees 100% of the circular
        // profile picture is inside [0..height] bounds and NEVER gets clipped or overlapped by infoCard!
        int coverHeight = Ui.dp(this, 196);
        int avSize = Ui.dp(this, 136);
        int innerAv = Ui.dp(this, 128);
        int belowCoverMinH = (avSize / 2) + Ui.dp(this, 16);

        FrameLayout heroTopStack = new FrameLayout(this);
        heroTopStack.setBackgroundColor(Ui.card(this));
        heroTopStack.setMinimumHeight(coverHeight + belowCoverMinH);
        heroTopStack.setClipChildren(false);
        heroTopStack.setClipToPadding(false);

        FrameLayout coverFrame = new FrameLayout(this);
        cover = new ImageView(this);
        cover.setScaleType(ImageView.ScaleType.CENTER_CROP);
        cover.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                new int[]{0xFF1877F2, 0xFF0E4A9E, 0xFF1A2538}));
        coverFrame.addView(cover, new FrameLayout.LayoutParams(-1, coverHeight));

        FrameLayout coverCamWrap = new FrameLayout(this);
        coverCamWrap.setBackground(Ui.roundStroke(this, Ui.card(this), 19, Ui.div(this), 1));
        ImageView ccIv = Icons.icon(this, Icons.CAMERA, 19, Ui.txt(this));
        coverCamWrap.addView(ccIv, new FrameLayout.LayoutParams(Ui.dp(this, 19), Ui.dp(this, 19), Gravity.CENTER));
        FrameLayout.LayoutParams cclp = new FrameLayout.LayoutParams(Ui.dp(this, 38), Ui.dp(this, 38), Gravity.BOTTOM | Gravity.END);
        cclp.setMargins(0, 0, Ui.dp(this, 12), Ui.dp(this, 10));
        coverCamBtn = coverCamWrap;
        coverFrame.addView(coverCamWrap, cclp);
        heroTopStack.addView(coverFrame, new FrameLayout.LayoutParams(-1, coverHeight, Gravity.TOP));

        // White Name & Stats Strip directly below Cover Photo (right of the 136dp circular avatar)
        LinearLayout rightNameCol = Ui.col(this);
        rightNameCol.setBackgroundColor(Ui.card(this));
        rightNameCol.setMinimumHeight(belowCoverMinH);
        rightNameCol.setPadding(Ui.dp(this, 160), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        FrameLayout.LayoutParams rncLp = new FrameLayout.LayoutParams(-1, -2, Gravity.TOP);
        rncLp.topMargin = coverHeight;

        LinearLayout nameRow = Ui.row(this);
        nameRow.setGravity(Gravity.CENTER_VERTICAL);
        nameT = Ui.tvBold(this, "", 20.5f, Ui.txt(this));
        nameRow.addView(nameT);
        nameTick = new ImageView(this);
        nameTick.setImageResource(com.friendbook.social.R.drawable.ic_verified);
        nameTick.setVisibility(View.GONE);
        int nts = Ui.dp(this, 18);
        LinearLayout.LayoutParams ntp = new LinearLayout.LayoutParams(nts, nts);
        ntp.leftMargin = Ui.dp(this, 5);
        nameRow.addView(nameTick, ntp);
        rightNameCol.addView(nameRow);

        statsT = Ui.tv(this, "", 13.5f, Ui.sub(this));
        statsT.setPadding(0, Ui.dp(this, 4), 0, 0);
        statsT.setLines(2);
        statsT.setEllipsize(android.text.TextUtils.TruncateAt.END);
        rightNameCol.addView(statsT);

        heroTopStack.addView(rightNameCol, rncLp);

        // Full 114dp Circular Profile Picture overlapping bottom-left of Cover Photo & top-left of Name Strip
        FrameLayout avWrap = new FrameLayout(this);
        avWrap.setClipChildren(false);
        avWrap.setClipToPadding(false);
        avWrap.setElevation(Ui.dp(this, 6));
        FrameLayout.LayoutParams avWrapLp = new FrameLayout.LayoutParams(avSize, avSize, Gravity.TOP | Gravity.START);
        avWrapLp.leftMargin = Ui.dp(this, 14);
        avWrapLp.topMargin = coverHeight - (avSize / 2);

        FrameLayout whiteRing = new FrameLayout(this);
        whiteRing.setBackground(Ui.circle(Ui.card(this)));
        avatar = new ImageView(this);
        Ui.avatarLarge(this, avatar, null);
        whiteRing.addView(avatar, new FrameLayout.LayoutParams(innerAv, innerAv, Gravity.CENTER));
        avWrap.addView(whiteRing, new FrameLayout.LayoutParams(avSize, avSize));

        FrameLayout avCamWrap = new FrameLayout(this);
        avCamWrap.setBackground(Ui.roundStroke(this, Ui.inputBg(this), 16, Ui.card(this), 2));
        ImageView acIv = Icons.icon(this, Icons.CAMERA, 16, Ui.txt(this));
        avCamWrap.addView(acIv, new FrameLayout.LayoutParams(Ui.dp(this, 16), Ui.dp(this, 16), Gravity.CENTER));
        FrameLayout.LayoutParams aclp = new FrameLayout.LayoutParams(Ui.dp(this, 32), Ui.dp(this, 32), Gravity.BOTTOM | Gravity.END);
        aclp.setMargins(0, 0, Ui.dp(this, 2), Ui.dp(this, 2));
        avatarCamBtn = avCamWrap;
        avWrap.addView(avCamWrap, aclp);

        guardBadge = Ui.tvBold(this, "🛡️", 13, Color.WHITE);
        guardBadge.setGravity(Gravity.CENTER);
        guardBadge.setBackground(Ui.roundStroke(this, Ui.BLUE, 15, Ui.card(this), 2));
        guardBadge.setVisibility(View.GONE);
        FrameLayout.LayoutParams gblp = new FrameLayout.LayoutParams(Ui.dp(this, 28), Ui.dp(this, 28), Gravity.BOTTOM | Gravity.START);
        gblp.setMargins(Ui.dp(this, 2), 0, 0, Ui.dp(this, 2));
        avWrap.addView(guardBadge, gblp);
        heroTopStack.addView(avWrap, avWrapLp);
        avWrap.bringToFront();
        body.addView(heroTopStack, new LinearLayout.LayoutParams(-1, -2));

        // 4. Hero Info Card (Bio + Action Buttons below the Avatar & Name Strip)
        LinearLayout infoCard = Ui.col(this);
        infoCard.setBackgroundColor(Ui.card(this));
        infoCard.setClipChildren(false);
        infoCard.setClipToPadding(false);
        Ui.pad(infoCard, 14, 2, 14, 14);

        // Category ("🎬 Digital creator") + Bio
        categoryT = Ui.tv(this, "🎬 Digital creator", 14, Ui.txt(this));
        categoryT.setPadding(0, Ui.dp(this, 10), 0, 0);
        infoCard.addView(categoryT);

        bioT = Ui.tv(this, "", 14, Ui.txt(this));
        bioT.setPadding(0, Ui.dp(this, 4), 0, 0);
        bioT.setVisibility(View.GONE);
        infoCard.addView(bioT);

        // 5A. Own Profile Full-Width Stacked Buttons: [ 📊 Creator Dashboard ] + [ ⊕ Add to story ]
        ownActionsCol = Ui.col(this);
        ownActionsCol.setPadding(0, Ui.dp(this, 12), 0, 0);

        creatorDashBtn = Ui.tvBold(this, "📊  Creator Dashboard", 15, Color.WHITE);
        creatorDashBtn.setGravity(Gravity.CENTER);
        creatorDashBtn.setBackground(Ui.round(this, Ui.BLUE, 8));
        creatorDashBtn.setMinHeight(Ui.dp(this, 42));
        creatorDashBtn.setOnClickListener(v -> CreatorDashboardDialog.show(this, () -> {
            if (user != null) bindUser();
        }));
        ownActionsCol.addView(creatorDashBtn, new LinearLayout.LayoutParams(-1, Ui.dp(this, 42)));

        addStoryBtn = Ui.tvBold(this, "⊕  Add to story", 15, Ui.txt(this));
        addStoryBtn.setGravity(Gravity.CENTER);
        addStoryBtn.setBackground(Ui.round(this, Ui.inputBg(this), 8));
        addStoryBtn.setMinHeight(Ui.dp(this, 42));
        LinearLayout.LayoutParams asLp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 42));
        asLp.topMargin = Ui.dp(this, 8);
        addStoryBtn.setOnClickListener(v -> startActivity(new Intent(this, AddStoryActivity.class)));
        ownActionsCol.addView(addStoryBtn, asLp);
        infoCard.addView(ownActionsCol);

        // 5B. Visitor Profile Action Row: [ ＋ Add friend ] [ 💬 Message ] [ ＋ Follow ] [ ••• ]
        visitorActionsRow = Ui.row(this);
        visitorActionsRow.setGravity(Gravity.CENTER_VERTICAL);
        visitorActionsRow.setPadding(0, Ui.dp(this, 12), 0, 0);
        visitorActionsRow.setVisibility(View.GONE);

        primaryBtn = Ui.btn(this, "＋ Add friend");
        messageVisitorBtn = Ui.btnGrey(this, "💬 Message");
        secondaryBtn = Ui.btnGrey(this, "＋ Follow");
        TextView visitorMore = Ui.btnGrey(this, "•••");

        LinearLayout.LayoutParams vb1 = new LinearLayout.LayoutParams(0, Ui.dp(this, 40), 1.15f);
        LinearLayout.LayoutParams vb2 = new LinearLayout.LayoutParams(0, Ui.dp(this, 40), 1f);
        vb2.leftMargin = Ui.dp(this, 6);
        LinearLayout.LayoutParams vb3 = new LinearLayout.LayoutParams(0, Ui.dp(this, 40), 0.9f);
        vb3.leftMargin = Ui.dp(this, 6);
        LinearLayout.LayoutParams vb4 = new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 40));
        vb4.leftMargin = Ui.dp(this, 6);

        primaryBtn.setOnClickListener(v -> primary());
        messageVisitorBtn.setOnClickListener(v -> message());
        secondaryBtn.setOnClickListener(v -> secondary());
        visitorMore.setOnClickListener(this::moreMenu);

        visitorActionsRow.addView(primaryBtn, vb1);
        visitorActionsRow.addView(messageVisitorBtn, vb2);
        visitorActionsRow.addView(secondaryBtn, vb3);
        visitorActionsRow.addView(visitorMore, vb4);
        infoCard.addView(visitorActionsRow);

        // Direct 1-tap Suspend / Unsuspend ID button for Admin & Moderator on user profile
        modSuspendBtn = Ui.tvBold(this, "⏳ Suspend ID", 13.5f, Color.WHITE);
        modSuspendBtn.setGravity(Gravity.CENTER);
        modSuspendBtn.setBackground(Ui.round(this, 0xFFD97706, 8));
        Ui.pad(modSuspendBtn, 12, 9, 12, 9);
        modSuspendBtn.setVisibility(View.GONE);
        LinearLayout.LayoutParams msLp = new LinearLayout.LayoutParams(-1, -2);
        msLp.topMargin = Ui.dp(this, 8);
        modSuspendBtn.setOnClickListener(v -> {
            if (user != null) Admin.showSuspendUserDialog(this, user, this::bindUser);
        });
        infoCard.addView(modSuspendBtn, msLp);

        // Creator Monetization / Tick / Subscribe Quick Strip
        moneyRow = Ui.row(this);
        moneyRow.setGravity(Gravity.CENTER);
        moneyRow.setPadding(0, Ui.dp(this, 8), 0, 0);
        moneyRow.setVisibility(View.GONE);
        tickBtn = Ui.btnGrey(this, "✓ Get a tick");
        tickBtn.setOnClickListener(v -> startActivity(new Intent(this, BlueTickActivity.class)));
        subscribeBtn = Ui.btn(this, "");
        subscribeBtn.setOnClickListener(v -> subscribe());
        moneyRow.addView(tickBtn, new LinearLayout.LayoutParams(0, Ui.dp(this, 36), 1));
        moneyRow.addView(subscribeBtn, new LinearLayout.LayoutParams(0, Ui.dp(this, 36), 1));
        infoCard.addView(moneyRow);

        body.addView(infoCard);

        // 6. Crisp Underline Tabs: All | Reels | Photos | Friends | About
        LinearLayout tabsWrap = Ui.col(this);
        tabsWrap.setBackgroundColor(Ui.card(this));
        tabsWrap.addView(Ui.divider(this));
        LinearLayout tabs = Ui.row(this);
        tabs.setBackgroundColor(Ui.card(this));
        tabsRow = tabsWrap;
        String[] tNames = {"All", "Reels", "Photos", "Friends", "About"};
        for (int i = 0; i < tNames.length; i++) {
            final int tabIdx = i;
            LinearLayout cell = Ui.col(this);
            cell.setGravity(Gravity.CENTER);
            TextView tv = Ui.tvBold(this, tNames[i], 14, Ui.sub(this));
            Ui.pad(tv, 6, 11, 6, 9);
            View bar = new View(this);
            bar.setBackgroundColor(Ui.BLUE);
            bar.setVisibility(View.INVISIBLE);
            cell.addView(tv);
            cell.addView(bar, new LinearLayout.LayoutParams(-1, Ui.dp(this, 3)));
            tabLabels[i] = tv;
            tabBars[i] = bar;
            cell.setOnClickListener(v -> showTab(tabIdx));
            tabs.addView(cell, new LinearLayout.LayoutParams(0, -2, 1));
        }
        tabsWrap.addView(tabs);
        tabsWrap.addView(Ui.divider(this));
        body.addView(tabsWrap);

        // 🔒 Profile Lock Banner (for non-friends when profileLocked == true)
        lockBanner = Ui.col(this);
        lockBanner.setBackgroundColor(Ui.card(this));
        lockBanner.setGravity(Gravity.CENTER);
        Ui.pad(lockBanner, 20, 28, 20, 28);
        lockBanner.setVisibility(View.GONE);
        lockBanner.addView(Ui.tv(this, "🔒", 36, Ui.txt(this)));
        TextView lockTitle = Ui.tvBold(this, "This profile is locked", 16, Ui.txt(this));
        lockTitle.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 4));
        lockBanner.addView(lockTitle);
        TextView lockSub = Ui.tv(this,
                "Only friends can see what they share on their profile.", 13, Ui.sub(this));
        lockSub.setGravity(Gravity.CENTER);
        lockBanner.addView(lockSub);
        body.addView(lockBanner);

        // 7. TAB 0 ("All"): Personal details + Story Highlights + Pinned Post + All User Posts
        allTabBox = Ui.col(this);

        personalDetailsCard = Ui.col(this);
        personalDetailsCard.setBackgroundColor(Ui.card(this));
        Ui.pad(personalDetailsCard, 14, 12, 14, 12);
        allTabBox.addView(personalDetailsCard);

        highlightsWrap = Ui.col(this);
        highlightsWrap.setBackgroundColor(Ui.card(this));
        Ui.pad(highlightsWrap, 14, 4, 14, 12);
        highlightsWrap.setVisibility(View.GONE);
        highlightsWrap.addView(Ui.tvBold(this, "✨ Story Highlights", 14, Ui.txt(this)));
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        highlightsRow = Ui.row(this);
        highlightsRow.setPadding(0, Ui.dp(this, 8), 0, 0);
        hsv.addView(highlightsRow);
        highlightsWrap.addView(hsv);
        allTabBox.addView(highlightsWrap);

        friendsPreviewCard = Ui.col(this);
        friendsPreviewCard.setBackgroundColor(Ui.card(this));
        Ui.pad(friendsPreviewCard, 14, 12, 14, 14);
        friendsPreviewCard.setVisibility(View.GONE);
        allTabBox.addView(friendsPreviewCard);

        allTabBox.addView(gap());

        if (mine) {
            LinearLayout profComposeCard = Ui.col(this);
            profComposeCard.setBackgroundColor(Ui.card(this));
            Ui.pad(profComposeCard, 14, 12, 14, 12);
            profComposeCard.addView(Ui.tvBold(this, "Posts", 16, Ui.txt(this)));

            LinearLayout cRow = Ui.row(this);
            cRow.setGravity(Gravity.CENTER_VERTICAL);
            cRow.setPadding(0, Ui.dp(this, 10), 0, 0);

            ImageView myAv = new ImageView(this);
            Ui.avatar(this, myAv, Fb.myPhoto());
            int cs = Ui.dp(this, 40);
            cRow.addView(myAv, new LinearLayout.LayoutParams(cs, cs));

            TextView cHint = Ui.tv(this, "What's on your mind?", 15, Ui.txt(this));
            cHint.setSingleLine(true);
            cHint.setBackground(Ui.round(this, Ui.inputBg(this), 22));
            cHint.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 16), Ui.dp(this, 10));
            cHint.setOnClickListener(v -> startActivity(new Intent(this, CreatePostActivity.class)));
            LinearLayout.LayoutParams chp = new LinearLayout.LayoutParams(0, -2, 1);
            chp.leftMargin = Ui.dp(this, 10);
            chp.rightMargin = Ui.dp(this, 8);
            cRow.addView(cHint, chp);

            LinearLayout pCol = Ui.col(this);
            pCol.setGravity(Gravity.CENTER);
            pCol.setMinimumWidth(Ui.dp(this, 50));
            Ui.pad(pCol, 6, 4, 4, 4);
            ImageView pvIcon = new ImageView(this);
            pvIcon.setImageResource(com.friendbook.social.R.drawable.ic_fb_photo_video);
            int pvs = Ui.dp(this, 34);
            pCol.addView(pvIcon, new LinearLayout.LayoutParams(pvs, pvs));
            pCol.addView(Ui.tvBold(this, "Photo", 11, Ui.txt(this)));
            pCol.setOnClickListener(v -> {
                Intent i = new Intent(this, CreatePostActivity.class);
                i.putExtra("quick_mode", "photo_video");
                startActivity(i);
            });
            cRow.addView(pCol);

            profComposeCard.addView(cRow);
            allTabBox.addView(profComposeCard);
            allTabBox.addView(gap());
        }

        searchFilterBanner = Ui.tvBold(this, "", 13, Ui.BLUE);
        searchFilterBanner.setBackgroundColor(Ui.card(this));
        Ui.pad(searchFilterBanner, 14, 8, 14, 8);
        searchFilterBanner.setVisibility(View.GONE);
        searchFilterBanner.setOnClickListener(v -> {
            profileSearchQuery = "";
            searchFilterBanner.setVisibility(View.GONE);
            applyPostsFilter();
        });
        allTabBox.addView(searchFilterBanner);

        pinnedTag = Ui.tvBold(this, "📌 Pinned post", 12, Ui.sub(this));
        pinnedTag.setBackgroundColor(Ui.card(this));
        pinnedTag.setVisibility(View.GONE);
        Ui.pad(pinnedTag, 14, 8, 14, 2);
        allTabBox.addView(pinnedTag);

        RecyclerView postsRv = new RecyclerView(this);
        LinearLayoutManager postsLayout=new LinearLayoutManager(this);postsLayout.setItemPrefetchEnabled(false);postsRv.setLayoutManager(postsLayout);
        postsRv.setNestedScrollingEnabled(false);
        postsRv.setItemAnimator(null);
        postsAdapter = new FeedAdapter(this, this);
        // Profile pages already request, seed and hydrate bundled engagement.
        // Rebinding a cached page must not fan out one summary GET per post.
        postsAdapter.feedEngagementInPage = true;
        postsAdapter.showHeader = false;
        postsAdapter.showFooter = true;
        postsRv.setAdapter(postsAdapter);
        allTabBox.addView(postsRv, new LinearLayout.LayoutParams(-1, -2));

        emptyPostsBox = Ui.col(this);
        emptyPostsBox.setBackgroundColor(Ui.card(this));
        Ui.pad(emptyPostsBox, 16, 16, 16, 36);
        emptyPostsBox.addView(Ui.tvBold(this, "Posts", 18, Ui.txt(this)));
        LinearLayout emptyCenter = Ui.col(this);
        emptyCenter.setGravity(Gravity.CENTER);
        Ui.pad(emptyCenter, 12, 26, 12, 12);
        TextView folderIc = Ui.tv(this, "📁", 54, Ui.BLUE);
        folderIc.setGravity(Gravity.CENTER);
        emptyCenter.addView(folderIc);
        TextView noPostsTv = Ui.tvBold(this, "No Posts or Tags", 20, Ui.txt(this));
        noPostsTv.setGravity(Gravity.CENTER);
        noPostsTv.setPadding(0, Ui.dp(this, 10), 0, 0);
        emptyCenter.addView(noPostsTv);
        emptyPostsBox.addView(emptyCenter, new LinearLayout.LayoutParams(-1, -2));
        emptyPostsBox.setVisibility(View.GONE);
        allTabBox.addView(emptyPostsBox, new LinearLayout.LayoutParams(-1, -2));

        body.addView(allTabBox);

        // 8. TAB 1 ("Reels"): 3-Column User Reels Grid
        reelsBox = Ui.col(this);
        reelsBox.setBackgroundColor(Ui.card(this));
        RecyclerView reelsRv = new RecyclerView(this);
        GridLayoutManager reelsLayout=new GridLayoutManager(this,3);reelsLayout.setItemPrefetchEnabled(false);reelsRv.setLayoutManager(reelsLayout);
        reelsRv.setNestedScrollingEnabled(false);
        reelsAdapter = new ReelsGridAdapter();
        reelsRv.setAdapter(reelsAdapter);
        reelsBox.addView(reelsRv, new LinearLayout.LayoutParams(-1, -2));
        moreProfileVideos=Ui.tvBold(this,"Load 10 more videos",14,Ui.BLUE);
        moreProfileVideos.setOnClickListener(v->{if(videoPager!=null)videoPager.next();});reelsBox.addView(moreProfileVideos);
        body.addView(reelsBox);

        // 9. TAB 2 ("Photos"): 3-Column User Media Grid
        photosBox = Ui.col(this);
        photosBox.setBackgroundColor(Ui.card(this));
        RecyclerView prv = new RecyclerView(this);
        GridLayoutManager photosLayout=new GridLayoutManager(this,3);photosLayout.setItemPrefetchEnabled(false);prv.setLayoutManager(photosLayout);
        prv.setNestedScrollingEnabled(false);
        photosAdapter = new PhotosAdapter();
        prv.setAdapter(photosAdapter);
        photosBox.addView(prv, new LinearLayout.LayoutParams(-1, -2));
        body.addView(photosBox);

        // 10. TAB 3 ("Friends")
        friendsBox = Ui.col(this);
        friendsBox.setBackgroundColor(Ui.card(this));
        RecyclerView frv = new RecyclerView(this);
        LinearLayoutManager friendsLayout=new LinearLayoutManager(this);friendsLayout.setItemPrefetchEnabled(false);frv.setLayoutManager(friendsLayout);
        frv.setNestedScrollingEnabled(false);
        friendsAdapter = new UsersAdapter(this, null);
        frv.setAdapter(friendsAdapter);
        friendsBox.addView(frv, new LinearLayout.LayoutParams(-1, -2));
        body.addView(friendsBox);

        // 11. TAB 4 ("About")
        aboutBox = Ui.col(this);
        body.addView(aboutBox);

        sv.addView(body);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);

        // Cover & Avatar taps + Direct Camera Upload Buttons!
        View.OnClickListener coverClick = v -> {
            String currentCover = (user != null && Ui.hasRealPhoto(user.coverUrl))
                    ? user.coverUrl
                    : (user != null && Ui.hasRealPhoto(user.photoUrl) ? user.photoUrl : null);
            if (mine && !viewAsPublic) {
                Ui.choose(this, "Cover photo", new String[]{
                        "👁 View full cover photo (HD)",
                        "🖼 Upload new cover photo"
                }, w -> {
                    if (w == 0) openFullscreenImage(currentCover, "Cover Photo", false);
                    else pickImage(REQ_PICK_COVER);
                });
            } else {
                openFullscreenImage(currentCover,
                        (user != null ? user.displayName + "'s Cover Photo" : "Cover Photo"), false);
            }
        };
        cover.setOnClickListener(v -> {
            String currentCover = (user != null && Ui.hasRealPhoto(user.coverUrl))
                    ? user.coverUrl
                    : (user != null && Ui.hasRealPhoto(user.photoUrl) ? user.photoUrl : null);
            openFullscreenImage(currentCover,
                    (user != null ? user.displayName + "'s Cover Photo" : "Cover Photo"), false);
        });
        coverCamBtn.setOnClickListener(coverClick);

        avatar.setOnClickListener(v -> {
            if (mine && !viewAsPublic) {
                boolean guarded = user != null && user.profilePicGuard;
                Ui.choose(this, "Profile picture (DP)", new String[]{
                        "👁 View full profile picture (HD)",
                        "📷 Select new profile picture",
                        guarded ? "🛡️ Turn OFF Profile Picture Guard" : "🛡️ Turn ON Profile Picture Guard",
                        "📖 View active story"
                }, w -> {
                    if (w == 0) {
                        String dp = (user != null && Ui.hasRealPhoto(user.photoUrl))
                                ? user.photoUrl : Ui.DEFAULT_AVATAR_TOKEN;
                        openFullscreenImage(dp,
                                (user != null ? user.displayName + "'s Profile Picture" : "Profile Picture"), false);
                    } else if (w == 1) {
                        pickImage(REQ_PICK_AVATAR);
                    } else if (w == 2) {
                        boolean next = !guarded;
                        Map<String, Object> up = new HashMap<>();
                        up.put("profilePicGuard", next);
                        Fb.patchMe(up);
                        if (user != null) { user.profilePicGuard = next; bindUser(); }
                        Ui.toast(this, next
                                ? "🛡️ Profile Picture Guard turned ON!"
                                : "Profile Picture Guard turned OFF");
                    } else {
                        Intent si = new Intent(this, StoryViewerActivity.class);
                        si.putExtra("author", uid);
                        startActivity(si);
                    }
                });
            } else {
                boolean guarded = user != null && user.profilePicGuard;
                String dp = (user != null && Ui.hasRealPhoto(user.photoUrl))
                        ? user.photoUrl : Ui.DEFAULT_AVATAR_TOKEN;
                openFullscreenImage(dp,
                        (user != null ? user.displayName + "'s Profile Picture" : "Profile Picture"),
                        guarded);
            }
        });
        avatarCamBtn.setOnClickListener(v -> {
            if (mine && !viewAsPublic) pickImage(REQ_PICK_AVATAR);
        });

        showTab(0);

        // ⚡ 0.0ms Instant Hydration from FastCache!
        Models.User cachedUser = mine ? Fb.me : FastCache.getUser(uid);
        if (cachedUser != null) {
            user = cachedUser;
            bindUser();
        }
        List<Models.Post> cachedPosts = new ArrayList<>();
        for (Models.Post p : FastCache.getFeed()) {
            if (p != null && uid.equals(p.authorId) && cachedPosts.size()<15) cachedPosts.add(p);
        }
        if (!cachedPosts.isEmpty()) {
            allLoadedPosts.addAll(cachedPosts);
            applyPostsFilter();
            if (user != null) updateStatsLine();
        }
    }

    private void pickImage(int reqCode) {
        Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
        pick.setType("image/*");
        startActivityForResult(Intent.createChooser(pick, "Choose image"), reqCode);
    }

    private void openFullscreenImage(String url) {
        openFullscreenImage(url, user != null ? user.displayName : "Photo", false);
    }

    private void openFullscreenImage(String url, String title, boolean guarded) {
        if (url == null || url.isEmpty()) {
            if (mine) pickImage(REQ_PICK_AVATAR);
            else Ui.toast(this, "No profile photo uploaded yet");
            return;
        }
        Intent i = new Intent(this, FullscreenMediaActivity.class);
        i.putExtra("type", "image");
        i.putExtra("url", url);
        i.putExtra("title", title);
        i.putExtra("guarded", guarded);
        startActivity(i);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (res != RESULT_OK || data == null || data.getData() == null || !mine
                || (req!=REQ_PICK_AVATAR && req!=REQ_PICK_COVER) || photoUploadBusy
                || !java.util.Objects.equals(profileActor,Fb.uid())) return;
        final String uploadActor=profileActor;
        photoUploadBusy=true;
        Uri uri = data.getData();
        boolean isAvatar = (req == REQ_PICK_AVATAR);
        Ui.toast(this, isAvatar ? "Uploading HD profile photo…" : "Uploading HD cover photo…");
        String path = (isAvatar ? "avatars/" : "covers/") + uid + "_" + System.currentTimeMillis() + ".jpg";
        Cloudinary.uploadOrFirebase(this, path, uri)
                .addOnSuccessListener(url -> {
                    if(!java.util.Objects.equals(uploadActor,Fb.uid())){photoUploadBusy=false;return;}
                    Map<String, Object> up = new HashMap<>();
                    up.put(isAvatar ? "photoUrl" : "coverUrl", url);
                    Fb.patchMe(up).addOnSuccessListener(saved -> {
                    photoUploadBusy=false;
                    if(!java.util.Objects.equals(uploadActor,Fb.uid()))return;
                    if (user != null) {
                        if (isAvatar) user.photoUrl = url;
                        else user.coverUrl = url;
                        if(activeProfile())bindUser();
                    }
                    // friendbook signature feature: Share full DP / Cover update onto News Feed!
                    if (com.friendbook.social.core.Prefs.shareDpToFeed(ProfileActivity.this)) {
                        Map<String, Object> dpPost = Fb.map(
                                "authorId", uid,
                                "authorName", Fb.myName(),
                                "authorPhotoUrl", isAvatar ? url : Fb.myPhoto(),
                                "authorVerified", Fb.me != null && Fb.me.isVerified,
                                "authorTickLevel", Fb.me != null ? Fb.me.tickLevel : "none",
                                "content", "",
                                "feeling", isAvatar ? "updated their profile picture" : "updated their cover photo",
                                "mediaType", "image",
                                "mediaUrl", url,
                                "privacy", "Public",
                                "likes", 0, "comments", 0, "shares", 0,
                                "savedBy", new ArrayList<String>(),
                                "createdAt", FieldValue.serverTimestamp());
                        Fb.db().collection("posts").add(dpPost)
                                .addOnFailureListener(e -> {if(activeProfile() && java.util.Objects.equals(uploadActor,Fb.uid()))Ui.toast(ProfileActivity.this, "Photo saved, but couldn't share the post.");});
                    }
                    if(activeProfile())Ui.toast(ProfileActivity.this, isAvatar
                            ? "Profile picture updated ✓"
                            : "Cover photo updated ✓");
                    }).addOnFailureListener(e -> {
                        photoUploadBusy=false;
                        if(activeProfile() && java.util.Objects.equals(uploadActor,Fb.uid()))Ui.toast(ProfileActivity.this, "Couldn't save photo. Please try again.");
                    });
                })
                .addOnFailureListener(err -> {
                    photoUploadBusy=false;
                    if(activeProfile() && java.util.Objects.equals(uploadActor,Fb.uid()))Ui.toast(ProfileActivity.this, "Upload failed: " + err.getMessage());
                });
    }

    private void showProfileSearchDialog() {
        EditText e = Ui.input(this, "Search posts on this profile…");
        e.setText(profileSearchQuery);
        LinearLayout box = Ui.col(this);
        Ui.pad(box, 18, 12, 18, 4);
        box.addView(e, new LinearLayout.LayoutParams(-1, -2));
        new AlertDialog.Builder(this)
                .setTitle("🔍 Search profile posts")
                .setView(box)
                .setPositiveButton("Search", (d, w) -> {
                    profileSearchQuery = e.getText().toString().trim();
                    showTab(0);
                    applyPostsFilter();
                })
                .setNeutralButton("Clear", (d, w) -> {
                    profileSearchQuery = "";
                    searchFilterBanner.setVisibility(View.GONE);
                    applyPostsFilter();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private View gap() {
        View v = new View(this);
        v.setBackgroundColor(Ui.bg(this));
        v.setLayoutParams(new LinearLayout.LayoutParams(-1, Ui.dp(this, 6)));
        return v;
    }

    private void showTab(int idx) {
        activeTab = idx;
        allTabBox.setVisibility(idx == 0 ? View.VISIBLE : View.GONE);
        reelsBox.setVisibility(idx == 1 ? View.VISIBLE : View.GONE);
        photosBox.setVisibility(idx == 2 ? View.VISIBLE : View.GONE);
        friendsBox.setVisibility(idx == 3 ? View.VISIBLE : View.GONE);
        aboutBox.setVisibility(idx == 4 ? View.VISIBLE : View.GONE);
        for (int i = 0; i < tabLabels.length; i++) {
            boolean on = i == idx;
            tabLabels[i].setTextColor(on ? Ui.BLUE : Ui.sub(this));
            tabBars[i].setVisibility(on ? View.VISIBLE : View.INVISIBLE);
        }
        if(idx==1 && videoPager==null) startReelsWatcher();
        if(idx==3 && friendPager==null)startFriendPages();
        if (idx == 3) renderFriendsTab();
        if (idx == 4) renderAbout();
    }

    private boolean showAndRepairOwnProfile() {
        com.google.firebase.auth.FirebaseUser authUser = Fb.auth().getCurrentUser();
        if (!mine || authUser == null || !uid.equals(authUser.getUid())) return false;
        Models.User fallback = new Models.User();
        fallback.uid = uid;
        fallback.email = authUser.getEmail() == null ? "" : authUser.getEmail();
        String authName = authUser.getDisplayName();
        fallback.displayName = authName == null || authName.trim().isEmpty()
                ? (!fallback.email.isEmpty() && fallback.email.contains("@") ? fallback.email.substring(0, fallback.email.indexOf('@')) : "friendbook User")
                : authName.trim();
        fallback.photoUrl = authUser.getPhotoUrl() == null ? "" : authUser.getPhotoUrl().toString();
        fallback.bio = "";
        fallback.coverUrl = "";
        fallback.createdAt = System.currentTimeMillis();
        user = fallback;
        FastCache.putUser(fallback);
        FastCache.saveMe(this, fallback);
        bindUser();

        if (!uid.equals(attemptedProfileRepairUid)) {
            attemptedProfileRepairUid = uid;
            Map<String,Object> profile = new HashMap<>();
            profile.put("displayName", fallback.displayName);
            profile.put("email", fallback.email);
            profile.put("photoUrl", fallback.photoUrl);
            profile.put("bio", "");
            profile.put("coverUrl", "");
            profile.put("authProvider", authUser.getProviderId());
            profile.put("emailPrivacy", "Only me");
            profile.put("contactPrivacy", "Only me");
            profile.put("contactInfoPrivacy", "Only me");
            profile.put("friendsListPrivacy", "Public");
            profile.put("lookupPrivacy", "Everyone");
            profile.put("friendsCount", 0);
            profile.put("followers", new ArrayList<String>());
            profile.put("following", new ArrayList<String>());
            profile.put("blockedUsers", new ArrayList<String>());
            profile.put("createdAt", FieldValue.serverTimestamp());
            Fb.db().collection("users").document(uid).create(profile)
                    .addOnFailureListener(error -> {
                        if (error instanceof com.friendbook.social.d1.documents.D1DocumentStoreException
                                && ((com.friendbook.social.d1.documents.D1DocumentStoreException)error).getCode()
                                == com.friendbook.social.d1.documents.D1DocumentStoreException.Code.ALREADY_EXISTS) return;
                        if (uid.equals(Fb.uid())) Ui.toast(this, "Profile sync failed. Check internet and reopen Profile.");
                    });
        }
        return true;
    }

    private int profileStartGeneration;
    private boolean profileStarted,profileResumed,profileInitialStarted,profilePostLoading,profilePostError;
    private com.friendbook.social.d1.documents.ForegroundReadScope profileReadScope;
    private long profileScrollIntentAt=-10_000L;
    private String profileActor;
    private boolean activeProfile(String actor,int generation){
        return profileStarted && generation==profileStartGeneration && java.util.Objects.equals(actor,Fb.uid())
                && !isFinishing() && !isDestroyed();
    }
    private boolean activeProfile(){return activeProfile(profileActor,profileStartGeneration);}
    private final java.util.Set<String> profileUserAttempts=new java.util.HashSet<>(),profileUserQueue=new java.util.HashSet<>();
    private long countFetchedAt=-120_000L,countWriteVersion=-1;
    private boolean countLoading;
    private int subscriptionGeneration=-1;
    private boolean followBusy,subscribeBusy,photoUploadBusy;
    private static final class ProfileCount {final long value,version,at;ProfileCount(long value,long version){this.value=value;this.version=version;this.at=android.os.SystemClock.elapsedRealtime();}}
    private static final android.util.LruCache<List<String>,ProfileCount> PROFILE_COUNTS=new android.util.LruCache<>(64);
    private final Map<String,Models.Story> highlightCache=new java.util.LinkedHashMap<>();
    private final java.util.Set<String> highlightAttempts=new java.util.HashSet<>();
    private int highlightLimit;
    private boolean highlightsBusy,detailsLocked;

    @Override
    protected void onStart() {
        super.onStart();
        String actor=Fb.uid();
        if(actor==null || (profileActor!=null && !java.util.Objects.equals(profileActor,actor))){finish();return;}
        if(profileStarted)return;
        profileActor=actor;profileStarted=true;
        profileReadScope=new com.friendbook.social.d1.documents.ForegroundReadScope();
        FastCache.addReactionObserver(reactionObserver);
        ++profileStartGeneration;
        profileInitialStarted=false;
    }

    @Override protected void onResume() {
        super.onResume();
        profileResumed=true;
        final String actor=profileActor;
        final int generation=profileStartGeneration;
        // Activity onResume runs before the Application's resumed callback.
        // Post until that callback has marked the process foreground.
        new android.os.Handler(android.os.Looper.getMainLooper()).post(
                () -> startResumedProfile(actor,generation));
    }

    private void startResumedProfile(String actor,int generation) {
        if (!profileResumed || profileInitialStarted || !activeProfile(actor,generation)
                || !com.friendbook.social.App.isForeground()) return;
        profileInitialStarted=true;
        // Header and first posts remain independent; a slow page cannot delay the header.
        startProfileListeners();
    }

    @Override protected void onPause() {
        profileResumed=false;
        super.onPause();
    }

    private void startProfileListeners() {
        final String actor=profileActor;final int generation=profileStartGeneration;
        if(!activeProfile(actor,generation))return;
        // Profile audience enumeration is an expensive optional D1 graph query.
        // The profile UI already has a privacy-safe follower/friend count fallback.
        com.friendbook.social.d1.documents.DocumentReference profileRef=Fb.db().collection("users").document(uid);
        com.friendbook.social.d1.documents.EventListener<DocumentSnapshot> profileResult=(d,err)->{
                    if(!activeProfile(actor,generation))return;
                    if (d == null) {
                        // Permission loss must not leave previously visible private data onscreen.
                        if (err != null && err.getCode()==com.friendbook.social.d1.documents.D1DocumentStoreException.Code.PERMISSION_DENIED) { finish(); return; }
                        // A temporary poll failure is not a deleted profile.
                        if (user == null) nameT.setText(err == null ? "Loading profile…" : "Profile unavailable — pull to retry");
                        return;
                    }
                    if (!d.exists()) {
                        // A cached miss is not evidence that the server profile disappeared.
                        if (d.getMetadata().isFromCache()) return;
                        if (showAndRepairOwnProfile()) return;
                        nameT.setText("User not found");
                        return;
                    }
                    Map<String, Object> fields = new java.util.HashMap<>(d.getData());
                    for (String volatileField : new String[]{"lastSeen", "lastSeenMs", "isOnline", "isActive"}) fields.remove(volatileField);
                    if (fields.equals(boundProfileFields)) return;
                    boundProfileFields = fields;
                    user = Models.User.fromDoc(d);
                    Long audienceCount=d.getLong("profileAudienceCount");
                    profileAudienceCount=audienceCount==null?-1:audienceCount.intValue();
                    audienceIncludesViewer=Boolean.TRUE.equals(d.getBoolean("profileAudienceIncludesViewer"));
                    FastCache.putUser(user);
                    if (mine) FastCache.saveMe(this, user);
                    bindUser();
                    applyPostsFilter();
                    if(activeTab==3 && friendPager==null)startFriendPages();
                    if(!mine && user.subscriptionsEnabled)watchSubscription();
        };
        if(mine && profileRef.hasFreshOwnProfileCache()) {
            profileRef.get(com.friendbook.social.d1.documents.Source.CACHE)
                    .addOnSuccessListener(d->profileResult.onEvent(d,null))
                    .addOnFailureListener(error->{if(activeProfile(actor,generation))userReg=profileRef.addSnapshotListener(profileResult);});
        } else userReg=profileRef.addSnapshotListener(profileResult);
        startPostsWatcher();
        if(!mine && user!=null && user.subscriptionsEnabled)watchSubscription();
        String me = Fb.uid();
        if (me != null && !mine) {
            // Relationship existence is a two-user lookup, not a scan of either person's entire friend list.
            Fb.db().collection("friends").whereIn("participants",java.util.Arrays.asList(
                    java.util.Arrays.asList(me,uid),java.util.Arrays.asList(uid,me))).limit(1).getCachedOrFetchAutomatic(profileReadScope,300_000L).addOnSuccessListener(snap->{
                if(!activeProfile(actor,generation) || requestBusy)return;
                if (snap==null) return; // keep the last confirmed relationship on a transient error
                viewerFriendKnown=true;
                friendIds.clear();if(!snap.isEmpty())friendIds.add(uid);
                computeFriendState();applyPostsFilter();renderFriendsTab();
            });
            Fb.db().collection("friend_requests")
                    .whereEqualTo("fromUid", me).whereEqualTo("toUid", uid).whereEqualTo("status", "pending").limit(1)
                    .getCachedOrFetchAutomatic(profileReadScope,300_000L).addOnSuccessListener(snap -> {
                        if(!activeProfile(actor,generation))return;
                        if (snap == null) return;
                        if (requestBusy || !me.equals(Fb.uid())) return;
                        outgoingKnown=true;
                        hasOut = !snap.isEmpty();
                        outgoingRequestId=hasOut?snap.getDocuments().get(0).getId():null;
                        computeFriendState();
                    });
            Fb.db().collection("friend_requests")
                    .whereEqualTo("fromUid", uid).whereEqualTo("toUid", me).whereEqualTo("status", "pending").limit(1)
                    .getCachedOrFetchAutomatic(profileReadScope,300_000L).addOnSuccessListener(snap -> {
                        if(!activeProfile(actor,generation))return;
                        if (snap == null || requestBusy) return;
                        hasIn = !snap.isEmpty();
                        incomingRequestId = hasIn ? snap.getDocuments().get(0).getId() : null;
                        computeFriendState();
                    });
        }
        if(activeTab==3)startFriendPages();
        if(activeTab==1) startReelsWatcher();
    }

    private void startFriendPages() {
        if(!activeProfile() || friendPager!=null)return;
        final String actor=profileActor;final int generation=profileStartGeneration;
        if(user==null || (!mine && ("Only me".equalsIgnoreCase(user.friendsListPrivacy) ||
                ("Friends".equalsIgnoreCase(user.friendsListPrivacy) && !"friends".equals(friendState)))))return;
        if(friendPager!=null)friendPager.close();
        if(moreProfileFriends==null){moreProfileFriends=Ui.tvBold(this,"Load 10 more friends",14,Ui.BLUE);friendsBox.addView(moreProfileFriends);}
        friendPager=new com.friendbook.social.core.CursorPager(Fb.db().collection("friends").whereArrayContains("participants",uid),10,"profile-friends:"+uid,(docs,more,busy,error)->{
            if(!activeProfile(actor,generation))return;
            if(busy){moreProfileFriends.setText("Loading…");moreProfileFriends.setEnabled(false);return;}
            ownerFriendIds.clear();for(DocumentSnapshot doc:docs)for(String other:Models.ChatRoom.fromDoc(doc).participants)
                if(!other.equals(uid) && !ownerFriendIds.contains(other)){ownerFriendIds.add(other);ensureUser(other);}
            hydrateFriendProfiles(actor,generation);
            renderFriendsTab();moreProfileFriends.setText(busy?"Loading…":!error.isEmpty()?"Retry friends":more?"Load 10 more friends":"All loaded");moreProfileFriends.setEnabled(!busy && more);
        });moreProfileFriends.setOnClickListener(v->{if(friendPager!=null)friendPager.next();});friendPager.startCachedForForeground(300_000L);
    }

    private void startPostsWatcher() {
        if(!activeProfile() || postPager!=null)return;
        final String actor=profileActor;
        if(postCountReg!=null)postCountReg.remove();
        final int generation=profileStartGeneration;
        postCountReg=null;
        if(postPager!=null) postPager.close();
        final long requestedAt = android.os.SystemClock.elapsedRealtime();
        postPager=new com.friendbook.social.core.CursorPager(Fb.db().collection("posts").whereEqualTo("authorId",uid)
                .orderBy("createdAt", com.friendbook.social.d1.documents.Query.Direction.DESCENDING).withFeedEngagement(),10,"profile-posts:"+uid,(docs,more,loading,error)-> {
            if(!activeProfile(actor,generation))return;
            profilePostLoading=loading;profilePostError=!error.isEmpty();
            if(postsAdapter!=null)postsAdapter.pagingChanged();
            if(loading)return;
            if (!error.isEmpty() && docs.isEmpty()) {
                Ui.toast(this,error);
                return;
            }

                    allLoadedPosts.clear();
                    if (docs != null) {
                        for (DocumentSnapshot d : docs) {
                            com.friendbook.social.post.D1Reactions.seedFeed(this, d, requestedAt);
                            Models.Post p = Models.Post.fromDoc(d);
                            com.friendbook.social.post.D1Reactions.hydrate(p);
                            allLoadedPosts.add(p);
                        }
                    }
                    Collections.sort(allLoadedPosts, (a, b2) -> Long.compare(b2.createdAt, a.createdAt));
                    String pin = user != null ? user.pinnedPostId : null;
                    if (pin != null && !pin.isEmpty()) {
                        for (int i = 0; i < allLoadedPosts.size(); i++) {
                            if (pin.equals(allLoadedPosts.get(i).id)) {
                                Models.Post pp = allLoadedPosts.remove(i);
                                allLoadedPosts.add(0, pp);
                                break;
                            }
                        }
                    }
                    if (user != null) updateStatsLine();
                    applyPostsFilter();

            if(!error.isEmpty())Ui.toast(this,error);
        });
        postPager.startCachedForForeground(120_000L);
        refreshPostCount(generation);
    }

    private void refreshPostCount(int generation) {
        if(!activeProfile() || countLoading)return;
        final String actor=profileActor;
        final long version=Fb.db().postWriteVersion();
        final List<String> cacheKey=java.util.Arrays.asList(actor,uid);
        ProfileCount saved=PROFILE_COUNTS.get(cacheKey);
        if(saved!=null && saved.version==version && android.os.SystemClock.elapsedRealtime()-saved.at<120_000L){
            userPostCount=(int)Math.min(Integer.MAX_VALUE,saved.value);countWriteVersion=version;countFetchedAt=saved.at;
            if(user!=null)updateStatsLine();return;
        }
        if(userPostCount>=0 && countWriteVersion==version && android.os.SystemClock.elapsedRealtime()-countFetchedAt<120_000L)return;
        countLoading=true;
        if (postCountReg != null) postCountReg.remove();
        // Independent from the page request and canceled when the profile stops.
        postCountReg=com.friendbook.social.core.CountReads.onceAutomatic(Fb.db().collection("posts").whereEqualTo("authorId",uid), profileReadScope, count -> {
            if(!activeProfile(actor,generation))return;
            countLoading=false;countWriteVersion=version;countFetchedAt=android.os.SystemClock.elapsedRealtime();
            PROFILE_COUNTS.put(cacheKey,new ProfileCount(count,version));
            userPostCount=(int)Math.min(Integer.MAX_VALUE,count);
            if(user!=null)updateStatsLine();
        },error->{if(activeProfile(actor,generation))countLoading=false;});
    }

    @Override public void onPostDeleted(String id) {
        countWriteVersion=-1;PROFILE_COUNTS.remove(java.util.Arrays.asList(profileActor,uid));
        if (postPager != null) postPager.forget(id);
        allLoadedPosts.removeIf(post -> id.equals(post.id));
        applyPostsFilter();
        refreshPostCount(profileStartGeneration);
    }

    private void applyPostsFilter() {
        List<Models.Post> shown = new ArrayList<>();
        String q = profileSearchQuery == null ? "" : profileSearchQuery.trim().toLowerCase();
        for (Models.Post p : allLoadedPosts) {
            if(!canSee(p))continue;
            if (q.isEmpty() || (p.content != null && p.content.toLowerCase().contains(q))) {
                shown.add(p);
            }
        }
        if (!q.isEmpty()) {
            searchFilterBanner.setText("🔍 Filtering by \"" + profileSearchQuery + "\" (" + shown.size() + ") · Tap to clear ✕");
            searchFilterBanner.setVisibility(View.VISIBLE);
        } else {
            searchFilterBanner.setVisibility(View.GONE);
        }
        String pin = user != null ? user.pinnedPostId : null;
        boolean hasPin = q.isEmpty() && pin != null && !pin.isEmpty() && !shown.isEmpty()
                && pin.equals(shown.get(0).id);
        if (pinnedTag != null) pinnedTag.setVisibility(hasPin ? View.VISIBLE : View.GONE);
        postsAdapter.setPosts(shown);
        renderVisiblePhotos();
        if (emptyPostsBox != null) {
            emptyPostsBox.setVisibility(shown.isEmpty() ? View.VISIBLE : View.GONE);
        }
    }

    private void renderVisiblePhotos() {
        List<String> media=new ArrayList<>();
        if (user != null) {
            if (Ui.hasRealPhoto(user.photoUrl) && !media.contains(user.photoUrl)) media.add(user.photoUrl);
            if (Ui.hasRealPhoto(user.coverUrl) && !media.contains(user.coverUrl)) media.add(user.coverUrl);
        }
        for(Models.Post post:allLoadedPosts){if(!canSee(post))continue;
            if(post.mediaUrls!=null)for(String url:post.mediaUrls)if(!media.contains(url))media.add(url);
            if(post.mediaUrl!=null && !post.mediaUrl.isEmpty() && !media.contains(post.mediaUrl))media.add(post.mediaUrl);
        }
        photosAdapter.media.clear();photosAdapter.media.addAll(media);photosAdapter.notifyDataSetChanged();
    }

    private void startReelsWatcher() {
        if(!activeProfile() || videoPager!=null)return;
        final String actor=profileActor;final int generation=profileStartGeneration;
        if(videoPager!=null)videoPager.close();
        videoPager=new com.friendbook.social.core.CursorPager(Fb.db().collection("reels").whereEqualTo("authorId",uid)
                .orderBy("createdAt", com.friendbook.social.d1.documents.Query.Direction.DESCENDING),10,"profile-reels:"+uid,(docs,more,loading,error)-> {
            if(!activeProfile(actor,generation))return;
            if(loading){if(moreProfileVideos!=null){moreProfileVideos.setText("Loading…");moreProfileVideos.setEnabled(false);}return;}
            List<Models.Reel> list=new ArrayList<>();for(DocumentSnapshot doc:docs)list.add(Models.Reel.fromDoc(doc));
            list.sort((a,b)->Long.compare(b.createdAt,a.createdAt));
            reelsAdapter.reels.clear();reelsAdapter.reels.addAll(list);reelsAdapter.notifyDataSetChanged();
            if(moreProfileVideos!=null){moreProfileVideos.setText(loading?"Loading…":!error.isEmpty()?"Retry videos":more?"Load 10 more videos":"All videos loaded");moreProfileVideos.setEnabled(!loading && more);}
        });videoPager.startCachedForForeground(120_000L);
    }

    @Override
    protected void onStop() {
        profileStarted=false;countLoading=false;
        if(profileReadScope!=null){profileReadScope.close();profileReadScope=null;}
        profileUserAttempts.clear();profileUserQueue.clear();
        if(highlightsBusy){highlightsBusy=false;highlightLimit=0;highlightAttempts.clear();}
        profileStartGeneration++;
        super.onStop();
        if(friendPager!=null){friendPager.close();friendPager=null;}
        if(postPager!=null){postPager.close();postPager=null;}
        if(postCountReg!=null){postCountReg.remove();postCountReg=null;}
        if(videoPager!=null){videoPager.close();videoPager=null;}
        FastCache.removeReactionObserver(reactionObserver);
        if (userReg != null) userReg.remove();
        if (friendsReg != null) friendsReg.remove();
        if (ownerFriendsReg != null) ownerFriendsReg.remove();
        if (outReg != null) outReg.remove();
        if (inReg != null) inReg.remove();
        if (postsReg != null) postsReg.remove();
        if (reelsReg != null) reelsReg.remove();
        if (subReg != null) subReg.remove();
    }

    private int displayedFollowerCount() {
        boolean viewerCounts=user.followedByMe || hasOut || friendIds.contains(uid);
        if(profileAudienceCount>=0){
            if(!mine && viewerCounts && !audienceIncludesViewer)return profileAudienceCount+1;
            if(!mine && !viewerCounts && outgoingKnown && viewerFriendKnown && audienceIncludesViewer)
                return Math.max(0,profileAudienceCount-1);
            return profileAudienceCount;
        }
        int base=Math.max(user.followerCount, user.friendsCount);
        return base+(!mine && hasOut && !user.followedByMe && !friendIds.contains(uid)?1:0);
    }

    private void updateStatsLine() {
        if (user == null) return;
        int followers = displayedFollowerCount();
        int following = user.followingCount;

        SpannableStringBuilder sb = new SpannableStringBuilder();
        appendBoldStat(sb, Format.count(followers), " followers · ");
        appendBoldStat(sb, Format.count(following), " following · ");
        appendBoldStat(sb, userPostCount<0 ? "—" : Format.count(userPostCount), userPostCount == 1 ? " post" : " posts");
        if (!android.text.TextUtils.equals(statsT.getText(), sb)) statsT.setText(sb);
        statsT.setOnClickListener(v -> Ui.choose(this, user.displayName, new String[]{
                "👥 Followers (" + Format.count(followers) + ")",
                "🚶 Following (" + Format.count(following) + ")",
                "🤝 Friends (" + Format.count(user.friendsCount) + ")"
        }, w -> {
            if (w == 2) {
                showTab(3);
            } else {
                Intent i = new Intent(this, FollowListActivity.class);
                i.putExtra("uid", uid);
                i.putExtra("mode", w == 0 ? "followers" : "following");
                startActivity(i);
            }
        }));
    }

    private void appendBoldStat(SpannableStringBuilder sb, String num, String label) {
        int start = sb.length();
        sb.append(num);
        sb.setSpan(new StyleSpan(Typeface.BOLD), start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.setSpan(new ForegroundColorSpan(Ui.txt(this)), start, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.append(label);
    }

    private void bindUser() {
        if (user == null) return;
        String display = user.displayName != null && !user.displayName.isEmpty() ? user.displayName : "friendbook User";
        topTitleTv.setText(display);
        nameT.setText(display);

        // Verified tick (shows blue/gold/diamond tick, or verified status!)
        String tickLvl = user.tickLevel;
        if ((tickLvl == null || "none".equals(tickLvl)) && user.isVerified) tickLvl = "blue";
        Icons.setTickBadge(nameTick, tickLvl, true);

        updateStatsLine();

        boolean showCreatorCat = user.professionalMode || mine;
        categoryT.setVisibility(showCreatorCat ? View.VISIBLE : View.GONE);
        categoryT.setText(user.isAdmin ? "🎬 Digital creator · 🛡 Official" : "🎬 Digital creator");

        boolean hasBio = user.bio != null && !user.bio.isEmpty();
        bioT.setText(hasBio ? user.bio : "");
        com.friendbook.social.core.LinkUtils.makeLinksClickable(bioT);
        bioT.setVisibility(hasBio ? View.VISIBLE : View.GONE);

        if (!java.util.Objects.equals(boundAvatarUrl, user.photoUrl)) {
            boundAvatarUrl = user.photoUrl;
            Ui.avatarLarge(this, avatar, user.photoUrl);
        }
        if (guardBadge != null) {
            guardBadge.setVisibility(user.profilePicGuard ? View.VISIBLE : View.GONE);
        }
        if (!java.util.Objects.equals(boundCoverUrl, user.coverUrl)) {
            boundCoverUrl = user.coverUrl;
            if (Ui.hasRealPhoto(user.coverUrl)) {
                Ui.img(this, cover, user.coverUrl);
            } else {
                try { com.bumptech.glide.Glide.with(getApplicationContext()).clear(cover); } catch (Throwable ignored) {}
                cover.setImageDrawable(new android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                        new int[]{0xFF1877F2, 0xFF0E4A9E, 0xFF1A2538}));
            }
        }
        renderVisiblePhotos();

        coverCamBtn.setVisibility(mine && !viewAsPublic ? View.VISIBLE : View.GONE);
        avatarCamBtn.setVisibility(mine && !viewAsPublic ? View.VISIBLE : View.GONE);
        editTopIcon.setVisibility(mine && !viewAsPublic ? View.VISIBLE : View.GONE);

        // 🔒 Profile lock check
        boolean stranger = (!mine || viewAsPublic) && !friendIds.contains(uid);
        boolean locked = user.profileLocked && stranger;
        lockBanner.setVisibility(locked ? View.VISIBLE : View.GONE);
        if (tabsRow != null) tabsRow.setVisibility(locked ? View.GONE : View.VISIBLE);

        renderPersonalDetailsAndHighlights(locked);
        if (locked) {
            allTabBox.setVisibility(View.GONE);
            reelsBox.setVisibility(View.GONE);
            photosBox.setVisibility(View.GONE);
            friendsBox.setVisibility(View.GONE);
            aboutBox.setVisibility(View.GONE);
        } else {
            showTab(activeTab);
        }

        if (mine && !viewAsPublic) {
            ownActionsCol.setVisibility(View.VISIBLE);
            visitorActionsRow.setVisibility(View.GONE);
            if (modSuspendBtn != null) modSuspendBtn.setVisibility(View.GONE);
            boolean showTick = user.tickRank() < 3;
            moneyRow.setVisibility(showTick ? View.VISIBLE : View.GONE);
            subscribeBtn.setVisibility(View.GONE);
            tickBtn.setVisibility(showTick ? View.VISIBLE : View.GONE);
        } else {
            ownActionsCol.setVisibility(View.GONE);
            visitorActionsRow.setVisibility(View.VISIBLE);
            if (modSuspendBtn != null) {
                boolean canSuspendTarget = !mine && Admin.canModerate()
                        && !Admin.isOwnerEmail(user.email)
                        && (Admin.isAdmin() || !Admin.isProtectedStaff(user));
                modSuspendBtn.setVisibility(canSuspendTarget ? View.VISIBLE : View.GONE);
                if (canSuspendTarget) {
                    boolean susp = user.isSuspendedNow();
                    modSuspendBtn.setText(susp
                            ? ("✅ Unsuspend ID (Suspended: " + user.suspensionStatusLabel() + ")")
                            : "⏳ Suspend ID (1d · 1w · 30d · 60d · Lifetime)");
                    modSuspendBtn.setBackground(Ui.round(this, susp ? 0xFF059669 : 0xFFD97706, 8));
                }
            }
            tickBtn.setVisibility(View.GONE);
            moneyRow.setVisibility(user.subscriptionsEnabled ? View.VISIBLE : View.GONE);
            subscribeBtn.setVisibility(user.subscriptionsEnabled ? View.VISIBLE : View.GONE);
            updateSubscribeButton();
            refreshButtons();
        }
    }

    /**
     * Exact friendbook Screenshot 1 "Personal details" section inside the All tab:
     * Bold "Personal details" + ✏️ edit icon, 📍 City 🔒, 🎂 Formatted Birthday, 💞 Relationship, "See more details".
     */
    private void renderPersonalDetailsAndHighlights(boolean locked) {
        detailsLocked=locked;
        personalDetailsCard.removeAllViews();
        highlightsRow.removeAllViews();
        if (locked || user == null) {
            personalDetailsCard.setVisibility(View.GONE);
            highlightsWrap.setVisibility(View.GONE);
            return;
        }

        LinearLayout headerRow = Ui.row(this);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        headerRow.addView(Ui.tvBold(this, "Personal details", 17, Ui.txt(this)),
                new LinearLayout.LayoutParams(0, -2, 1));
        if (mine && !viewAsPublic) {
            TextView pencil = Ui.tv(this, "✎", 19, Ui.txt(this));
            Ui.pad(pencil, 8, 2, 4, 2);
            pencil.setOnClickListener(v -> startActivity(new Intent(this, EditProfileActivity.class)));
            headerRow.addView(pencil);
        }
        personalDetailsCard.addView(headerRow);

        int rows = 0;
        String city = (user.currentCity != null && !user.currentCity.isEmpty())
                ? user.currentCity : user.hometown;
        if (city != null && !city.isEmpty()) {
            boolean privLock = !"Public".equalsIgnoreCase(user.contactInfoPrivacy);
            addPersonalDetailRow(personalDetailsCard, "📍", city + (privLock ? "  🔒" : ""));
            rows++;
        }
        if (user.work != null && !user.work.isEmpty()) {
            addPersonalDetailRow(personalDetailsCard, "💼", "Works at " + user.work);
            rows++;
        }
        if (user.education != null && !user.education.isEmpty()) {
            addPersonalDetailRow(personalDetailsCard, "🎓", "Studied at " + user.education);
            rows++;
        }
        boolean canSeeContact = (mine && !viewAsPublic)
                || "Public".equalsIgnoreCase(user.contactInfoPrivacy)
                || ("Friends".equalsIgnoreCase(user.contactInfoPrivacy) && "friends".equals(friendState) && !viewAsPublic);
        if (canSeeContact && user.birthday != null && !user.birthday.isEmpty()) {
            addPersonalDetailRow(personalDetailsCard, "🎂", formatPrettyBirthday(user.birthday));
            rows++;
        }
        if (user.relationship != null && !user.relationship.isEmpty()) {
            addPersonalDetailRow(personalDetailsCard, "💞", user.relationship);
            rows++;
        }
        if (user.website != null && !user.website.isEmpty()) {
            LinearLayout wRow = addPersonalDetailRow(personalDetailsCard, "🌐", user.website);
            wRow.setOnClickListener(v -> Ui.openUrl(this,
                    user.website.startsWith("http") ? user.website : "https://" + user.website));
            rows++;
        }
        if (rows == 0 && mine && !viewAsPublic) {
            LinearLayout addRow = addPersonalDetailRow(personalDetailsCard, "➕",
                    "Add city, birthday & relationship status");
            addRow.setOnClickListener(v -> startActivity(new Intent(this, EditProfileActivity.class)));
            rows++;
        }

        // "See more details" link (exact friendbook Screenshot 1!)
        TextView seeMore = Ui.tv(this, "See more details", 14.5f, Ui.sub(this));
        seeMore.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 2));
        seeMore.setOnClickListener(v -> showTab(4));
        personalDetailsCard.addView(seeMore);
        personalDetailsCard.setVisibility(rows > 0 || (mine && !viewAsPublic) ? View.VISIBLE : View.GONE);

        // Story Highlights rail
        List<String> hiIds = user.highlightStoryIds != null ? user.highlightStoryIds : new ArrayList<>();
        if (hiIds.isEmpty() && (!mine || viewAsPublic)) {
            highlightsWrap.setVisibility(View.GONE);
            return;
        }
        highlightsWrap.setVisibility(View.VISIBLE);
        if (mine && !viewAsPublic) {
            LinearLayout addBubble = Ui.col(this);
            addBubble.setGravity(Gravity.CENTER);
            TextView plus = Ui.tvBold(this, "＋", 22, Ui.txt(this));
            plus.setGravity(Gravity.CENTER);
            plus.setBackground(Ui.roundStroke(this, Ui.inputBg(this), 31, Ui.div(this), 1));
            addBubble.addView(plus, new LinearLayout.LayoutParams(Ui.dp(this, 60), Ui.dp(this, 60)));
            addBubble.addView(Ui.tv(this, "New", 11, Ui.sub(this)));
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-2, -2);
            alp.rightMargin = Ui.dp(this, 10);
            addBubble.setOnClickListener(v -> startActivity(new Intent(this, ArchiveTrashActivity.class)));
            highlightsRow.addView(addBubble, alp);
        }
        int shown=Math.min(highlightLimit,hiIds.size());
        for(String sid:hiIds.subList(0,shown)){
            Models.Story story=highlightCache.get(sid);if(story==null)continue;
            LinearLayout bubble=Ui.col(this);bubble.setGravity(Gravity.CENTER);
            ImageView image=new ImageView(this);image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            String poster="video".equals(story.mediaType)?com.friendbook.social.reels.ReelVideoCache.deriveThumbUrl(story.mediaUrl,""):story.mediaUrl;
            if(poster!=null && !poster.isEmpty())Ui.avatar(this,image,poster);else image.setBackground(Ui.circle(story.bgColor!=0?story.bgColor:Ui.BLUE));
            bubble.addView(image,new LinearLayout.LayoutParams(Ui.dp(this,60),Ui.dp(this,60)));
            TextView caption=Ui.tv(this,story.caption==null || story.caption.isEmpty()?"Story":story.caption,11,Ui.txt(this));caption.setSingleLine(true);caption.setMaxWidth(Ui.dp(this,68));bubble.addView(caption);
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-2,-2);lp.rightMargin=Ui.dp(this,10);
            bubble.setOnClickListener(v->{if(!activeProfile())return;Intent intent=new Intent(this,StoryViewerActivity.class);intent.putExtra("author",uid);intent.putExtra("story_id",sid);startActivity(intent);});
            highlightsRow.addView(bubble,lp);
        }
        if(highlightsBusy || shown<hiIds.size()){
            TextView more=Ui.tvBold(this,highlightsBusy?"Loading highlights…":"Load 10 highlights",12,Ui.BLUE);
            more.setEnabled(!highlightsBusy);more.setOnClickListener(v->loadHighlightPage());highlightsRow.addView(more);
        }
    }

    private void loadHighlightPage(){
        if(!activeProfile() || detailsLocked || user==null || highlightsBusy || user.highlightStoryIds==null)return;
        final String actor=profileActor;final int generation=profileStartGeneration;
        final int previousLimit=highlightLimit;
        int end=Math.min(user.highlightStoryIds.size(),highlightLimit+10);
        List<String> ids=new ArrayList<>();
        for(String id:user.highlightStoryIds.subList(Math.min(highlightLimit,end),end))if(!highlightCache.containsKey(id) && highlightAttempts.add(id))ids.add(id);
        highlightLimit=end;
        if(ids.isEmpty()){renderPersonalDetailsAndHighlights(detailsLocked);return;}
        highlightsBusy=true;renderPersonalDetailsAndHighlights(detailsLocked);
        Fb.db().collection("stories").whereIn(com.friendbook.social.d1.documents.FieldPath.documentId(),ids).limit(10).get()
                .addOnSuccessListener(snap->{
                    if(!activeProfile(actor,generation))return;
                    highlightsBusy=false;for(DocumentSnapshot doc:snap)highlightCache.put(doc.getId(),Models.Story.fromDoc(doc));
                    renderPersonalDetailsAndHighlights(detailsLocked);
                }).addOnFailureListener(error->{
                    if(!activeProfile(actor,generation))return;
                    highlightsBusy=false;highlightLimit=previousLimit;highlightAttempts.removeAll(ids);
                    renderPersonalDetailsAndHighlights(detailsLocked);Ui.toast(this,"Couldn't load highlights. Tap to retry.");
                });
    }

    private LinearLayout addPersonalDetailRow(LinearLayout parent, String icon, String text) {
        LinearLayout row = Ui.row(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 10), 0, 0);
        TextView ic = Ui.tv(this, icon, 17, Ui.txt(this));
        ic.setWidth(Ui.dp(this, 30));
        row.addView(ic);
        TextView tv = Ui.tv(this, text, 15, Ui.txt(this));
        row.addView(tv, new LinearLayout.LayoutParams(0, -2, 1));
        parent.addView(row);
        return row;
    }

    /** Formats "05/02/2004" or "2004-02-05" into "February 5, 2004" (exact Screenshot 1 style!). */
    private String formatPrettyBirthday(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        try {
            String[] months = new DateFormatSymbols().getMonths();
            if (s.contains("/")) {
                String[] p = s.split("/");
                if (p.length == 3) {
                    int d = Integer.parseInt(p[0].trim());
                    int m = Integer.parseInt(p[1].trim());
                    String y = p[2].trim();
                    if (m >= 1 && m <= 12) return months[m - 1] + " " + d + ", " + y;
                }
            } else if (s.contains("-")) {
                String[] p = s.split("-");
                if (p.length == 3 && p[0].length() == 4) {
                    int m = Integer.parseInt(p[1].trim());
                    int d = Integer.parseInt(p[2].trim());
                    if (m >= 1 && m <= 12) return months[m - 1] + " " + d + ", " + p[0].trim();
                }
            }
        } catch (Throwable ignored) { }
        return s;
    }

    private boolean canSee(Models.Post p) {
        if (p.archived || p.trashedAt > 0) return false;
        String me = Fb.uid();
        if (mine && !viewAsPublic) return true;
        if (viewAsPublic) return "Public".equalsIgnoreCase(p.privacy) || p.privacy == null || p.privacy.isEmpty();
        if (p.authorId != null && p.authorId.equals(me)) return true;
        if (user != null && user.restrictedUids != null && me != null && user.restrictedUids.contains(me)) {
            return "Public".equalsIgnoreCase(p.privacy) || p.privacy == null || p.privacy.isEmpty();
        }
        if ("Only me".equalsIgnoreCase(p.privacy)) return false;
        if ("Friends".equalsIgnoreCase(p.privacy)) return friendIds.contains(me) || "friends".equals(friendState);
        return true;
    }

    private void updateSubscribeButton() {
        subscribeBtn.setText(subscribedActive ? "✓ VIP Fan" : "⭐ Join Fan Club (Free)");
    }

    private void subscribe() {
        if(!activeProfile() || user==null || mine || !user.subscriptionsEnabled || subscribeBusy)return;
        if (subscribedActive) {
            Ui.toast(this, "You're already in " + user.displayName + "'s VIP Fan Club ⭐");
            return;
        }
        String me = Fb.uid();
        if (me == null) return;
        final int generation=profileStartGeneration;final String actor=profileActor;
        subscribeBusy=true;
        Map<String, Object> sub = new HashMap<>();
        sub.put("creatorId", uid);
        sub.put("subscriberId", me);
        sub.put("status", "active");
        sub.put("createdAt", FieldValue.serverTimestamp());
        sub.put("expiry", new com.google.firebase.Timestamp(
                new java.util.Date(System.currentTimeMillis() + 30L * 24L * 3600_000L)));
        Fb.db().collection("subscriptions").document(uid + "_" + me).set(sub)
                .addOnSuccessListener(x -> {
                    if(!java.util.Objects.equals(actor,Fb.uid()))return;subscribeBusy=false;
                    if(!activeProfile(actor,generation))return;
                    subscribedActive = true;
                    updateSubscribeButton();
                    Ui.toast(this, "Joined " + user.displayName + "'s VIP Fan Club ⭐");
                })
                .addOnFailureListener(e -> {
                    if(!java.util.Objects.equals(actor,Fb.uid()))return;subscribeBusy=false;
                    if(activeProfile(actor,generation))Ui.toast(this,"Couldn't join right now");
                });
    }

    private void watchSubscription() {
        if(!activeProfile() || mine || user==null || !user.subscriptionsEnabled || subscriptionGeneration==profileStartGeneration)return;
        final String actor=profileActor;final int generation=profileStartGeneration;subscriptionGeneration=generation;
        Fb.db().collection("subscriptions").whereEqualTo("creatorId",uid).whereEqualTo("subscriberId",actor)
                .limit(1).getCachedOrFetchAutomatic(profileReadScope,300_000L).addOnSuccessListener(snap->{
                    if(!activeProfile(actor,generation))return;
                    subscribedActive=false;
                    if(!snap.isEmpty()){
                        Map<String,Object> fields=snap.getDocuments().get(0).getData();
                        long expiry=Format.ts(fields==null?null:fields.get("expiry"));
                        subscribedActive="active".equals(Format.str(fields,"status")) && (expiry==0 || expiry>System.currentTimeMillis());
                    }
                    updateSubscribeButton();
                });
    }

    private void computeFriendState() {
        if (mine) return;
        boolean wasFriend="friends".equals(friendState);
        if (hasIn) friendState = "incoming";
        else if (hasOut) friendState = "outgoing";
        else if (friendIds.contains(uid)) friendState = "friends";
        else friendState = "none";
        refreshButtons();
        if (user != null) {
            if(wasFriend!="friends".equals(friendState))bindUser();
            else updateStatsLine();
        }
    }

    private void refreshButtons() {
        if (mine || user == null) return;
        primaryBtn.setEnabled(!requestBusy);
        if(requestBusy){primaryBtn.setText(requestPendingLabel);return;}
        switch (friendState) {
            case "friends": primaryBtn.setText("✓ Friends"); break;
            case "outgoing": primaryBtn.setText("✓ Requested"); break;
            case "incoming": primaryBtn.setText("✔ Respond"); break;
            default: primaryBtn.setText("＋ Add friend"); break;
        }
        boolean following = user.followedByMe;
        secondaryBtn.setText(following ? "Following ✓" : "＋ Follow");
    }

    private void primary() {
        if (user == null || requestBusy || !activeProfile()) return;
        if (mine) {
            startActivity(new Intent(this, EditProfileActivity.class));
            return;
        }
        switch (friendState) {
            case "friends":
                Ui.choose(this, user.displayName, new String[]{"💬 Message", "Reconfirm friendship", "Unfriend"}, w -> {
                    if (w == 0) message();
                    else if (w == 1) reconfirmFriendship();
                    else unfriend();
                });
                break;
            case "outgoing":
                Ui.confirm(this, "Cancel friend request?", "", "Cancel request", this::cancelOutgoingRequest);
                break;
            case "incoming":
                Ui.choose(this,"Respond to request",new String[]{"✔ Confirm","Delete"},which->respondToIncoming(which==0));
                break;
            default:
                sendProfileRequest(false);
                break;
        }
    }

    private boolean beginRelationshipAction(String label){
        if(!activeProfile() || requestBusy || mine || !com.friendbook.social.core.InteractionCooldown.acquire(profileActor,"profile-friend:"+uid))return false;
        requestBusy=true;requestPendingLabel=label;if(primaryBtn!=null)refreshButtons();return true;
    }
    private void respondToIncoming(boolean accept){
        final String actor=profileActor,requestId=incomingRequestId;final int generation=profileStartGeneration;
        if(requestId==null || !hasIn || !beginRelationshipAction(accept?"Confirming…":"Deleting…"))return;
        com.google.android.gms.tasks.Task<Void> write;
        if(accept){
            WriteBatch batch=Fb.db().batch();
            batch.update(Fb.db().collection("friend_requests").document(requestId),"status","accepted");
            batch.set(Fb.db().collection("friends").document(),Fb.map("participants",java.util.Arrays.asList(actor,uid),"createdAt",FieldValue.serverTimestamp()));
            batch.update(Fb.db().collection("users").document(actor),"friendsCount",FieldValue.increment(1));
            batch.update(Fb.db().collection("users").document(uid),"friendsCount",FieldValue.increment(1));
            write=batch.commit();
        }else write=Fb.db().collection("friend_requests").document(requestId).delete();
        write.addOnCompleteListener(done->{
            if(!java.util.Objects.equals(actor,Fb.uid()))return;requestBusy=false;
            if(!activeProfile(actor,generation))return;
            if(done.isSuccessful()){
                hasIn=false;incomingRequestId=null;
                if(accept){viewerFriendKnown=true;if(!friendIds.contains(uid))friendIds.add(uid);Notify.send(uid,"friend_accept","accepted your friend request");}
                computeFriendState();applyPostsFilter();
            }else {computeFriendState();Ui.toast(this,"Couldn't update request. Please retry.");}
        });
    }
    private void sendProfileRequest(boolean reconfirm){
        final String actor=profileActor;final int generation=profileStartGeneration;
        if(hasOut || (!reconfirm && (hasIn || "friends".equals(friendState))) || !beginRelationshipAction("Sending…"))return;
        Map<String,Object> request=Fb.map("fromUid",actor,"toUid",uid,"fromUserName",Fb.myName(),"fromUserPhotoUrl",Fb.myPhoto(),"status","pending","createdAt",FieldValue.serverTimestamp());
        Fb.db().collection("friend_requests").add(request).addOnSuccessListener(x->{
            if(!java.util.Objects.equals(actor,Fb.uid()))return;requestBusy=false;
            if(!activeProfile(actor,generation))return;
            outgoingKnown=true;hasOut=true;outgoingRequestId=x.getId();computeFriendState();
            Notify.send(uid,"friend_request",reconfirm?"wants to reconfirm your friendship":"sent you a friend request");
            Ui.toast(this,"Friend request sent ✓");
        }).addOnFailureListener(error->{
            if(!java.util.Objects.equals(actor,Fb.uid()))return;requestBusy=false;
            if(activeProfile(actor,generation)){computeFriendState();Ui.toast(this,"Couldn't send friend request. Please retry.");}
        });
    }

    private void cancelOutgoingRequest() {
        String actor=profileActor, requestId=outgoingRequestId;final int generation=profileStartGeneration;
        if(requestId==null || !hasOut || !beginRelationshipAction("Cancelling…"))return;
        // The listener or send acknowledgement already provided the exact ID.
        Fb.db().collection("friend_requests").document(requestId).delete().addOnCompleteListener(result->{
            if(!java.util.Objects.equals(actor,Fb.uid()))return;requestBusy=false;
            if(!activeProfile(actor,generation))return;
            if(result.isSuccessful()){
                outgoingKnown=true;hasOut=false;outgoingRequestId=null;
            }else Ui.toast(this,"Couldn't cancel. Please retry.");
            computeFriendState();
        });
    }

    private void reconfirmFriendship() {
        if(!activeProfile() || requestBusy)return;
        Ui.confirm(this,"Reconfirm friendship?","Send a request to restore friends-only access. Your friend must accept it.","Send",()->sendProfileRequest(true));
    }

    private void secondary() {
        if (user == null) return;
        if (mine) {
            startActivity(new Intent(this, AddStoryActivity.class));
            return;
        }
        final String me=profileActor;final int generation=profileStartGeneration;
        if(!activeProfile() || followBusy)return;
        if(!com.friendbook.social.core.InteractionCooldown.disableBriefly(secondaryBtn))return;
        final boolean following=user.followedByMe;followBusy=true;
        Notify.follow(uid,!following).addOnCompleteListener(done->{
            if(!java.util.Objects.equals(me,Fb.uid()))return;followBusy=false;
            if(!activeProfile(me,generation))return;
            if(done.isSuccessful()){user.followedByMe=!following;refreshButtons();}
            else Ui.toast(this,"Couldn't update follow. Please try again.");
        });
    }

    private void message() {
        Intent i = new Intent(this, ChatActivity.class);
        i.putExtra("uid", uid);
        i.putExtra("name", user != null ? user.displayName : "");
        startActivity(i);
    }

    private void unfriend() {
        if(!activeProfile() || user==null || requestBusy)return;
        final String actor=profileActor;final int generation=profileStartGeneration;
        Ui.confirm(this,"Unfriend "+user.displayName+"?","","Unfriend",()->{
            if(!activeProfile(actor,generation) || !beginRelationshipAction("Unfriending…"))return;
            Fb.db().collection("friends").whereIn("participants",java.util.Arrays.asList(java.util.Arrays.asList(actor,uid),java.util.Arrays.asList(uid,actor)))
                    .limit(10).get().addOnSuccessListener(snap->{
                        if(!activeProfile(actor,generation)){requestBusy=false;return;}
                        if(snap.getMetadata().isFromCache() || snap.size()==10 || snap.isEmpty()){
                            requestBusy=false;refreshButtons();Ui.toast(this,"Couldn't verify all friendship records. Please retry online.");return;
                        }
                        WriteBatch batch=Fb.db().batch();for(DocumentSnapshot doc:snap)batch.delete(doc.getReference());
                        batch.update(Fb.db().collection("users").document(actor),"friendsCount",FieldValue.increment(-snap.size()));
                        batch.update(Fb.db().collection("users").document(uid),"friendsCount",FieldValue.increment(-snap.size()));
                        batch.commit().addOnCompleteListener(done->{
                            if(!java.util.Objects.equals(actor,Fb.uid()))return;requestBusy=false;
                            if(!activeProfile(actor,generation))return;
                            if(done.isSuccessful()){friendIds.clear();computeFriendState();applyPostsFilter();}
                            else {refreshButtons();Ui.toast(this,"Couldn't unfriend. Please retry.");}
                        });
                    }).addOnFailureListener(error->{
                        if(!java.util.Objects.equals(actor,Fb.uid()))return;requestBusy=false;
                        if(activeProfile(actor,generation)){refreshButtons();Ui.toast(this,"Couldn't check friendship. Please retry.");}
                    });
        });
    }

    private static String firstOnly(String n) {
        if (n == null) return "them";
        int i = n.indexOf(' ');
        return i > 0 ? n.substring(0, i) : n;
    }

    private void moreMenu(View v) {
        PopupMenu pm = new PopupMenu(this, v);
        if (!mine) {
            boolean blocked = Fb.me != null && Fb.me.blocked.contains(uid);
            pm.getMenu().add("💬 Message");
            pm.getMenu().add("🖐 Poke " + (user != null ? firstOnly(user.displayName) : "them"));
            pm.getMenu().add(blocked ? "🔓 Unblock user" : "🚫 Block user");
            pm.getMenu().add("💙 See friendship");
            pm.getMenu().add("🔗 Copy app link");
            pm.getMenu().add("🚩 Report profile");
            boolean isFav = Fb.me != null && Fb.me.favoriteUids != null
                    && Fb.me.favoriteUids.contains(uid);
            pm.getMenu().add(isFav ? "✖ Remove from Favorites" : "⭐ Add to Favorites");
            boolean isRestr = Fb.me != null && Fb.me.restrictedUids != null
                    && Fb.me.restrictedUids.contains(uid);
            pm.getMenu().add(isRestr ? "🔓 Remove from Restricted list" : "🙈 Add to Restricted list");
            if (Admin.isAdmin()) {
                pm.getMenu().add("🛡 ✓ Tick level (admin)…");
                pm.getMenu().add(user != null && user.isSuspendedNow()
                        ? ("🛡 ✅ Unsuspend / Change Suspension (" + user.suspensionStatusLabel() + ")…")
                        : "🛡 ⏳ Suspend ID (1d / 1w / 30d / 60d / Lifetime)…");
                pm.getMenu().add(user != null && user.banned
                        ? "🛡 ✓ Unban user" : "🛡 🚫 Ban user");
                pm.getMenu().add(user != null && user.isModerator
                        ? "🛡 ➖ Remove App Moderator" : "🛡 ➕ Make App Moderator");
                pm.getMenu().add("🛡 ⭐ Adjust stars (admin)…");
                pm.getMenu().add("🛡 📢 Send official message (admin)…");
                pm.getMenu().add("🛡 📊 User stats (admin)…");
            } else if (Admin.isModerator() && !Admin.isProtectedStaff(user)) {
                pm.getMenu().add(user != null && user.isSuspendedNow()
                        ? ("🛡 ✅ Unsuspend / Change Suspension (" + user.suspensionStatusLabel() + ")…")
                        : "🛡 ⏳ Suspend ID (1d / 1w / 30d / 60d / Lifetime)…");
                pm.getMenu().add(user != null && user.banned
                        ? "🛡 ✓ Unban user (Moderator)" : "🛡 🚫 Ban user (Moderator)");
            }
        } else {
            pm.getMenu().add("✏️ Edit profile & personal details");
            pm.getMenu().add("📊 Creator Dashboard");
            pm.getMenu().add(user != null && user.professionalMode
                    ? "🎬 Turn off Professional Mode" : "🎬 Turn on Professional Mode");
            pm.getMenu().add("👁 View as Public");
            pm.getMenu().add(user != null && user.profileLocked ? "🔓 Unlock profile" : "🔒 Lock profile");
            pm.getMenu().add("📦 Archive & Recycle Bin");
            pm.getMenu().add("🔗 Copy app link");
            pm.getMenu().add("📷 Change profile photo");
            pm.getMenu().add("🖼 Change cover photo");
        }
        pm.setOnMenuItemClickListener(item -> {
            String t = item.getTitle().toString();
            if (t.contains("Message") && !t.contains("official")) message();
            else if (t.contains("Creator Dashboard")) CreatorDashboardDialog.show(this, this::bindUser);
            else if (t.contains("Professional Mode")) {
                boolean next = !(user != null && user.professionalMode);
                Fb.patchMe(Fb.map("professionalMode", next));
                Ui.toast(this, next ? "Professional Mode ON 🎬" : "Professional Mode OFF");
            } else if (t.contains("Poke")) PokesActivity.sendPoke(
                    this, uid, user != null ? user.displayName : "them");
            else if (t.contains("Unblock")) Fb.patchMe(Fb.map("blockedUsers", FieldValue.arrayRemove(uid)));
            else if (t.contains("Block") && !t.contains("Unblock")) {
                Ui.confirm(this, "Block " + (user != null ? user.displayName : "") + "?", "", "Block", () ->
                        Fb.patchMe(Fb.map("blockedUsers", FieldValue.arrayUnion(uid))));
            } else if (t.contains("See friendship")) showFriendship();
            else if (t.contains("Copy app link")) {
                Ui.copy(this, com.friendbook.social.core.AdsConfig.PLAY_STORE_URL);
            } else if (t.contains("Tick level (admin)")) {
                Ui.choose(this, "🛡 Set tick for " + (user != null ? user.displayName : "user"),
                        new String[]{"✓ Blue tick", "✨ Gold tick", "💎 Diamond tick", "✕ Remove tick"},
                        w -> Admin.setTickLevel(this, uid,
                                user != null ? user.displayName : "user",
                                w == 0 ? "blue" : w == 1 ? "gold" : w == 2 ? "diamond" : "none"));
            } else if (t.contains("App Moderator") && Admin.isAdmin()) {
                boolean make = user == null || !user.isModerator;
                Admin.setGlobalModerator(this, uid, user != null ? user.displayName : "user", make);
                if (user != null) user.isModerator = make;
            } else if (t.contains("Suspend ID") || t.contains("Unsuspend / Change Suspension")) {
                if (user != null) Admin.showSuspendUserDialog(this, user, this::bindUser);
            } else if (t.contains("Ban user") || t.contains("Unban user")) {
                if (!Admin.isAdmin() && Admin.isProtectedStaff(user)) {
                    Ui.toast(this, "Admin accounts cannot be modified");
                    return true;
                }
                boolean unban = t.contains("Unban");
                String name = user != null ? user.displayName : "this user";
                Ui.confirm(this, unban ? "✓ Unban " + name + "?" : "🚫 Ban " + name + "?",
                        unban ? "They can use friendbook again."
                                : "They will be signed out and blocked from using friendbook.",
                        unban ? "Unban" : "Ban", () ->
                                Fb.db().moderate(unban ? "unban_user" : "ban_user", "users", uid)
                                        .addOnSuccessListener(x -> {
                                            if (user != null) user.banned = !unban;
                                            Ui.toast(this, unban ? "Unbanned ✓" : "Banned 🚫");
                                            if (!unban) Notify.sendOfficialTeamMessage(uid, "ban",
                                                    "Your account was suspended for violating community standards.", false);
                                        })
                                        .addOnFailureListener(e -> Ui.toast(this, e.getMessage())));
            } else if (t.contains("Adjust stars")) adminAdjustStars();
            else if (t.contains("official message")) adminMessageDialog();
            else if (t.contains("User stats (admin)")) adminStats();
            else if (t.contains("Favorites")) toggleFavorite();
            else if (t.contains("Restricted list")) {
                boolean rem = Fb.me != null && Fb.me.restrictedUids != null && Fb.me.restrictedUids.contains(uid);
                Fb.db().collection("users").document(Fb.uid())
                        .update("restrictedUids", rem ? FieldValue.arrayRemove(uid) : FieldValue.arrayUnion(uid));
                Ui.toast(this, rem ? "Removed from Restricted list" : "Added to Restricted list");
            } else if (t.contains("View as Public")) {
                viewAsPublic = true;
                viewAsBanner.setVisibility(View.VISIBLE);
                if (user != null) bindUser();
                applyPostsFilter();
            } else if (t.contains("Lock profile") || t.contains("Unlock profile")) {
                boolean next = !(user != null && user.profileLocked);
                Fb.patchMe(Fb.map("profileLocked", next));
                Ui.toast(this, next ? "Profile locked 🔒" : "Profile unlocked 🔓");
            } else if (t.contains("Archive & Recycle Bin")) {
                startActivity(new Intent(this, ArchiveTrashActivity.class));
            } else if (t.contains("Report")) {
                Fb.db().collection("reports").add(Fb.map("uid", uid, "reportedBy", Fb.uid(),
                        "type", "profile", "createdAt", FieldValue.serverTimestamp()))
                        .addOnSuccessListener(ref -> Ui.toast(this, "Reported"))
                        .addOnFailureListener(e -> Ui.toast(this, "Couldn't send report. Please try again."));
            } else if (t.contains("Change profile photo")) {
                pickImage(REQ_PICK_AVATAR);
            } else if (t.contains("Change cover photo")) {
                pickImage(REQ_PICK_COVER);
            } else if (t.contains("Edit profile")) {
                startActivity(new Intent(this, EditProfileActivity.class));
            }
            return true;
        });
        pm.show();
    }

    private void toggleFavorite() {
        if (Fb.me == null) return;
        boolean removing = Fb.me.favoriteUids != null && Fb.me.favoriteUids.contains(uid);
        Fb.db().collection("users").document(Fb.uid())
                .update("favoriteUids", removing
                        ? FieldValue.arrayRemove(uid)
                        : FieldValue.arrayUnion(uid))
                .addOnSuccessListener(x -> {
                    if (removing) Fb.me.favoriteUids.remove(uid);
                    else Fb.me.favoriteUids.add(uid);
                    Ui.toast(this, removing ? "Removed from Favorites"
                            : "⭐ Favorites — " + firstOnly(user != null ? user.displayName : "")
                            + "'s posts show first");
                })
                .addOnFailureListener(e -> Ui.toast(this, e.getMessage()));
    }

    private void adminAdjustStars() {
        int cur = user != null ? user.stars : 0;
        EditText e = Ui.input(this, "e.g. 50 or -20 (current: " + cur + " ⭐)");
        e.setInputType(android.text.InputType.TYPE_CLASS_NUMBER
                | android.text.InputType.TYPE_NUMBER_FLAG_SIGNED);
        LinearLayout box = Ui.col(this);
        Ui.pad(box, 20, 10, 20, 0);
        box.addView(e, new LinearLayout.LayoutParams(-1, -2));
        new AlertDialog.Builder(this)
                .setTitle("🛡 ⭐ Adjust stars")
                .setMessage("For " + (user != null ? user.displayName : "user")
                        + " · current balance " + cur + " ⭐")
                .setView(box)
                .setPositiveButton("Apply", (d, w) -> {
                    String s = e.getText().toString().trim();
                    int delta;
                    try { delta = Integer.parseInt(s); } catch (Exception ex) {
                        Ui.toast(this, "Enter a number like 50 or -20"); return;
                    }
                    if (delta == 0) return;
                    Fb.db().collection("users").document(uid)
                            .update("stars", FieldValue.increment(delta))
                            .addOnSuccessListener(x -> {
                                if (user != null) user.stars += delta;
                                Notify.send(uid, "stars", "⭐ " + delta + " Stars adjusted on your account.", null);
                                Ui.toast(this, "Stars updated ✓ (" + (cur + delta) + ")");
                            })
                            .addOnFailureListener(err -> Ui.toast(this, err.getMessage()));
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void adminMessageDialog() {
        EditText e = Ui.multi(this, "Message from friendbook Team…", 3);
        LinearLayout box = Ui.col(this);
        Ui.pad(box, 20, 10, 20, 0);
        box.addView(e, new LinearLayout.LayoutParams(-1, -2));
        new AlertDialog.Builder(this)
                .setTitle("🛡 📢 Message user")
                .setMessage("Delivered to " + (user != null ? user.displayName : "user")
                        + "'s notifications as from friendbook Team.")
                .setView(box)
                .setPositiveButton("Send", (d, w) -> {
                    String text = e.getText().toString().trim();
                    if (text.isEmpty()) return;
                    Notify.sendOfficialTeamMessage(uid, "team", text, true);
                    Ui.toast(this, "Official friendbook Team message sent ✓");
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void adminStats() {
        Ui.toast(this, "Counting posts…");
        Fb.db().collection("posts").whereEqualTo("authorId", uid).count().get(com.friendbook.social.d1.documents.AggregateSource.SERVER)
                .addOnSuccessListener(snap -> {
                    long pcount = snap.getCount();
                    Ui.info(this, "🛡 📊 " + (user != null ? user.displayName : "User"),
                            "• Posts: " + pcount + "\n"
                            + "• Friends: " + (user != null ? user.friendsCount : 0) + "\n"
                            + "• Followers: " + (user != null && user.followers != null
                                    ? user.followers.size() : 0) + "\n"
                            + "• Stars: " + (user != null ? user.stars : 0) + " ⭐\n"
                            + "• Tick: " + (user != null ? Admin.tickLabel(user.tickLevel) : "none") + "\n"
                            + "• ID: " + uid);
                })
                .addOnFailureListener(e -> Ui.toast(this, e.getMessage()));
    }

    private void showFriendship() {
        if (user == null) return;
        StringBuilder sb = new StringBuilder();
        sb.append(user.displayName).append(" & ").append(Fb.myName()).append("\n\n");
        int mutual = 0;
        if (Fb.me != null)
            for (String f : user.followers)
                if (Fb.me.following.contains(f) || Fb.me.followers.contains(f)) mutual++;
        sb.append("👥 ").append(mutual).append(" mutual connections\n");
        sb.append(friendState.equals("friends") ? "✓ You are friends\n" : "Not friends yet\n");
        if (user.createdAt > 0) sb.append("🗓 Joined ").append(Format.dateTime(user.createdAt));
        Ui.info(this, "💙 Friendship", sb.toString());
    }

    private void renderAbout() {
        aboutBox.removeAllViews();
        if (user == null) return;
        LinearLayout card = Ui.col(this);
        card.setBackgroundColor(Ui.card(this));
        Ui.pad(card, 14, 14, 14, 16);
        card.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));

        LinearLayout hRow = Ui.row(this);
        hRow.setGravity(Gravity.CENTER_VERTICAL);
        hRow.addView(Ui.tvBold(this, "About " + firstOnly(user.displayName), 17, Ui.txt(this)),
                new LinearLayout.LayoutParams(0, -2, 1));
        if (mine && !viewAsPublic) {
            TextView ed = Ui.tvBold(this, "Edit", 14, Ui.BLUE);
            ed.setOnClickListener(v -> startActivity(new Intent(this, EditProfileActivity.class)));
            hRow.addView(ed);
        }
        card.addView(hRow);

        addAboutRow(card, "🎬", user.professionalMode ? "Digital creator · Professional Mode" : "Personal Profile");
        addAboutRow(card, "📝", user.bio == null || user.bio.isEmpty() ? "No bio yet" : user.bio);
        if (user.pronouns != null && !user.pronouns.isEmpty()) addAboutRow(card, "💬", user.pronouns);
        if (user.work != null && !user.work.isEmpty()) addAboutRow(card, "💼", "Works at " + user.work);
        if (user.education != null && !user.education.isEmpty()) addAboutRow(card, "🎓", "Studied at " + user.education);
        if (user.currentCity != null && !user.currentCity.isEmpty()) addAboutRow(card, "📍", "Lives in " + user.currentCity);
        if (user.hometown != null && !user.hometown.isEmpty()) addAboutRow(card, "🏠", "From " + user.hometown);
        if (user.relationship != null && !user.relationship.isEmpty()) addAboutRow(card, "💞", user.relationship);
        if (user.website != null && !user.website.isEmpty()) addAboutRow(card, "🌐", user.website);
        addAboutRow(card, "👥", Format.count(user.friendsCount) + " friends");
        addAboutRow(card, "🚶", Format.count(displayedFollowerCount()) + " followers · " + Format.count(user.followingCount) + " following");

        boolean canSeeContact = (mine && !viewAsPublic)
                || "Public".equalsIgnoreCase(user.contactInfoPrivacy)
                || ("Friends".equalsIgnoreCase(user.contactInfoPrivacy) && "friends".equals(friendState) && !viewAsPublic);
        if (canSeeContact && user.birthday != null && !user.birthday.isEmpty())
            addAboutRow(card, "🎂", formatPrettyBirthday(user.birthday));
        if (user.isAdmin) addAboutRow(card, "🛡", "friendbook Team");

        String ep = (user.emailPrivacy != null && !user.emailPrivacy.isEmpty())
                ? user.emailPrivacy : "Only me";
        boolean canSeeEmail = (mine && !viewAsPublic)
                || "Public".equalsIgnoreCase(ep)
                || ("Friends".equalsIgnoreCase(ep) && "friends".equals(friendState) && !viewAsPublic);
        if (canSeeEmail && user.email != null && !user.email.isEmpty()) {
            String badge = "Public".equalsIgnoreCase(ep) ? "🌍 Public"
                    : ("Friends".equalsIgnoreCase(ep) ? "👥 Friends" : "🔒 Only me");
            String emailLabel = (mine && !viewAsPublic)
                    ? (user.email + "  ·  " + badge) : user.email;
            addAboutRow(card, "📧", emailLabel);
            if (mine && !viewAsPublic && card.getChildCount() > 0) {
                View emailRow = card.getChildAt(card.getChildCount() - 1);
                emailRow.setOnClickListener(v -> {
                    String[] opts = {"🔒 Only me", "👥 Friends", "🌍 Public"};
                    String[] vals = {"Only me", "Friends", "Public"};
                    Ui.choose(this, "Who can see your email?", opts, x -> {
                        Map<String, Object> patch = new HashMap<>();
                        patch.put("emailPrivacy", vals[x]);
                        patch.put("contactPrivacy", vals[x]);
                        patch.put("contactInfoPrivacy", vals[x]);
                        Fb.patchMe(patch);
                        user.emailPrivacy = vals[x];
                        user.contactPrivacy = vals[x];
                        user.contactInfoPrivacy = vals[x];
                        renderAbout();
                        Ui.toast(this, "Email visibility set to " + vals[x] + " ✓");
                    });
                });
            }
        }
        if (user.createdAt > 0) addAboutRow(card, "🗓", "Joined " + Format.dateTime(user.createdAt));

        if (user.hobbies != null && !user.hobbies.isEmpty()) {
            HorizontalScrollView hs = new HorizontalScrollView(this);
            hs.setHorizontalScrollBarEnabled(false);
            LinearLayout hrow = Ui.row(this);
            hrow.setPadding(0, Ui.dp(this, 10), 0, 0);
            for (String hb : user.hobbies) {
                TextView pill = Ui.roundChip(this, "🎯 " + hb, Ui.inputBg(this), Ui.txt(this), 12);
                Ui.pad(pill, 10, 5, 10, 5);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                lp.rightMargin = Ui.dp(this, 6);
                hrow.addView(pill, lp);
            }
            hs.addView(hrow);
            card.addView(hs);
        }
        aboutBox.addView(card);
    }

    private void addAboutRow(LinearLayout card, String icon, String text) {
        LinearLayout row = Ui.row(this);
        row.setPadding(0, Ui.dp(this, 10), 0, 0);
        TextView e = Ui.tv(this, icon, 16, Ui.sub(this));
        e.setPadding(0, 0, Ui.dp(this, 12), 0);
        row.addView(e);
        TextView t = Ui.tv(this, text, 14.5f, Ui.txt(this));
        row.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        card.addView(row);
    }

    private void renderFriendsTab() {
        if (friendsBox == null || getApplicationContext() == null) return;
        List<UsersAdapter.Row> rows = new ArrayList<>();
        boolean canSeeFriends = (mine && !viewAsPublic)
                || user == null
                || "Public".equalsIgnoreCase(user.friendsListPrivacy)
                || ("Friends".equalsIgnoreCase(user.friendsListPrivacy) && "friends".equals(friendState) && !viewAsPublic);
        if (!canSeeFriends) {
            friendsAdapter.setData(rows);
            if (friendsPreviewCard != null) friendsPreviewCard.setVisibility(View.GONE);
            return;
        }
        List<Models.User> friendUsers = new ArrayList<>();
        for (String fid : ownerFriendIds) {
            Models.User u = userCache.get(fid);
            if (u == null) u = FastCache.getUser(fid);
            if (u == null) continue;
            friendUsers.add(u);
            UsersAdapter.Row r = new UsersAdapter.Row();
            r.user = u;
            r.subtitle = "Friend";
            rows.add(r);
        }
        friendsAdapter.setData(rows);

        if (friendsPreviewCard != null) {
            friendsPreviewCard.removeAllViews();
            if (friendUsers.isEmpty()) {
                friendsPreviewCard.setVisibility(View.GONE);
            } else {
                friendsPreviewCard.setVisibility(View.VISIBLE);
                LinearLayout topRow = Ui.row(this);
                topRow.setGravity(Gravity.CENTER_VERTICAL);
                topRow.addView(Ui.tvBold(this, "Friends", 17.5f, Ui.txt(this)),
                        new LinearLayout.LayoutParams(0, -2, 1));
                TextView seeAll = Ui.tv(this, "See all", 15f, Ui.BLUE);
                seeAll.setOnClickListener(v -> showTab(3));
                topRow.addView(seeAll);
                friendsPreviewCard.addView(topRow);

                LinearLayout strip = Ui.row(this);
                strip.setGravity(Gravity.TOP);
                strip.setPadding(0, Ui.dp(this, 12), 0, 0);
                int maxShow = Math.min(4, friendUsers.size());
                for (int i = 0; i < maxShow; i++) {
                    final Models.User fu = friendUsers.get(i);
                    LinearLayout item = Ui.col(this);
                    item.setGravity(Gravity.CENTER_HORIZONTAL);
                    int avSz = Ui.dp(this, 72);
                    FrameLayout ring = new FrameLayout(this);
                    ring.setBackground(Ui.roundStroke(this, Ui.card(this), 36, 0xFFC2C5CA, 1));
                    ImageView av = new ImageView(this);
                    Ui.avatar(this, av, fu.photoUrl);
                    ring.addView(av, new FrameLayout.LayoutParams(avSz - Ui.dp(this, 2), avSz - Ui.dp(this, 2), Gravity.CENTER));
                    item.addView(ring, new LinearLayout.LayoutParams(avSz, avSz));

                    TextView fn = Ui.tvBold(this,
                            fu.displayName != null && !fu.displayName.isEmpty() ? fu.displayName : "User",
                            12.5f, Ui.txt(this));
                    fn.setGravity(Gravity.CENTER);
                    fn.setMaxLines(2);
                    fn.setPadding(Ui.dp(this, 2), Ui.dp(this, 6), Ui.dp(this, 2), 0);
                    item.addView(fn, new LinearLayout.LayoutParams(-1, -2));
                    item.setOnClickListener(v -> openProfile(fu.uid));
                    strip.addView(item, new LinearLayout.LayoutParams(0, -2, 1f));
                }
                friendsPreviewCard.addView(strip);
            }
        }
    }

    private void ensureUser(String fuid) {
        if(fuid==null || userCache.containsKey(fuid))return;
        Models.User cached=FastCache.getUser(fuid);
        if(cached!=null){userCache.put(fuid,cached);return;}
        profileUserQueue.add(fuid);
    }
    private void hydrateFriendProfiles(String actor,int generation){
        List<String> ids=new ArrayList<>();for(String id:profileUserQueue)if(profileUserAttempts.add(id))ids.add(id);
        profileUserQueue.clear();
        for(List<String> chunk:Ui.chunks(ids,10)){
            Fb.db().collection("users").whereIn(com.friendbook.social.d1.documents.FieldPath.documentId(),chunk).limit(10).getAutomatic(profileReadScope)
                    .addOnSuccessListener(snap->{
                        if(!activeProfile(actor,generation))return;
                        for(DocumentSnapshot doc:snap){Models.User u=Models.User.fromDoc(doc);userCache.put(u.uid,u);FastCache.putUser(u);}
                        renderFriendsTab();
                    });
        }
    }

    /** 3-column media grid for the Photos tab. */
    private class PhotosAdapter extends RecyclerView.Adapter<PhotosAdapter.VH> {
        final List<String> media = new ArrayList<>();

        class VH extends RecyclerView.ViewHolder {
            ImageView iv;
            VH(View v) { super(v); iv = (ImageView) v; }
        }

        @NonNull
        @Override public VH onCreateViewHolder(@NonNull ViewGroup p, int t) {
            ImageView iv = new ImageView(p.getContext());
            int s = (getResources().getDisplayMetrics().widthPixels - Ui.dp(ProfileActivity.this, 6)) / 3;
            iv.setLayoutParams(new RecyclerView.LayoutParams(s, s));
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            int gap = Ui.dp(ProfileActivity.this, 1);
            iv.setPadding(gap, gap, gap, gap);
            return new VH(iv);
        }

        @Override public void onBindViewHolder(@NonNull VH h, int i) {
            String url = media.get(i);
            Ui.imgPreview(ProfileActivity.this, h.iv, url);
            h.iv.setOnClickListener(v -> openFullscreenImage(url));
        }

        @Override public int getItemCount() { return media.size(); }
    }

    /** 3-column Reels grid for the Reels tab on Profile! */
    private class ReelsGridAdapter extends RecyclerView.Adapter<ReelsGridAdapter.RVH> {
        final List<Models.Reel> reels = new ArrayList<>();

        class RVH extends RecyclerView.ViewHolder {
            ImageView thumb;
            TextView countTv;
            RVH(FrameLayout f, ImageView t, TextView c) {
                super(f); thumb = t; countTv = c;
            }
        }

        @NonNull
        @Override public RVH onCreateViewHolder(@NonNull ViewGroup p, int viewType) {
            int w = (getResources().getDisplayMetrics().widthPixels - Ui.dp(ProfileActivity.this, 6)) / 3;
            int h = (int) (w * 1.55f);
            FrameLayout cell = new FrameLayout(p.getContext());
            RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(w, h);
            lp.setMargins(1, 1, 1, 1);
            cell.setLayoutParams(lp);
            cell.setBackgroundColor(0xFF18191A);

            ImageView iv = new ImageView(p.getContext());
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            cell.addView(iv, new FrameLayout.LayoutParams(-1, -1));

            TextView badge = Ui.tvBold(p.getContext(), "▶", 12, Color.WHITE);
            badge.setShadowLayer(4f, 0f, 1f, 0xCC000000);
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START);
            blp.setMargins(Ui.dp(ProfileActivity.this, 6), 0, 0, Ui.dp(ProfileActivity.this, 6));
            cell.addView(badge, blp);
            return new RVH(cell, iv, badge);
        }

        @Override public void onBindViewHolder(@NonNull RVH h, int position) {
            Models.Reel r = reels.get(position);
            String rThumb = com.friendbook.social.reels.ReelVideoCache.deriveThumbUrl(r.videoUrl, r.thumbUrl);
            if (!rThumb.isEmpty()) {
                Ui.img(ProfileActivity.this, h.thumb, rThumb);
            } else {
                h.thumb.setImageDrawable(Ui.round(ProfileActivity.this, 0xFF18191A, 0));
            }
            h.countTv.setText("▶ " + Format.count(Math.max(1, r.likes + r.comments)));
            h.itemView.setOnClickListener(v -> {
                Intent in = new Intent(ProfileActivity.this, com.friendbook.social.reels.ReelPlayerActivity.class);
                in.putExtra("reel_id", r.id);
                in.putExtra("is_post", r.isFromPost);
                in.putExtra("video_url", r.videoUrl);
                in.putExtra("author_id", r.authorId);
                in.putExtra("author_name", r.authorName);
                in.putExtra("author_photo", r.authorPhoto);
                in.putExtra("caption", r.caption);
                in.putExtra("likes", r.likes);
                in.putExtra("comments", r.comments);
                in.putExtra("shares", r.shares);
                startActivity(in);
            });
        }

        @Override public int getItemCount() { return reels.size(); }
    }

    // ---------- FeedAdapter.Host ----------
    @Override public void openComments(Models.Post post) {
        Intent i = new Intent(this, PostDetailActivity.class);
        i.putExtra("post_id", post.id);
        startActivity(i);
    }

    @Override public void openProfile(String uid2) {
        if (uid2 == null || uid2.equals(uid)) return;
        Intent i = new Intent(this, ProfileActivity.class);
        i.putExtra("uid", uid2);
        startActivity(i);
    }

    @Override public void editPost(Models.Post post) {
        Intent i = new Intent(this, CreatePostActivity.class);
        i.putExtra("edit_id", post.id);
        startActivity(i);
    }

    @Override public void createStory() {
        startActivity(new Intent(this, AddStoryActivity.class));
    }

    @Override public void openStoryGroup(com.friendbook.social.story.StoriesAdapter.Group g) { }
    @Override public void loadMore() { if(activeProfile() && postPager!=null)postPager.next(); }
    @Override public boolean isLoadingMore(){return profilePostLoading;}
    @Override public boolean hasPageError(){return profilePostError;}
    @Override public boolean hasMore() { return postPager==null || postPager.hasMore(); }
}
