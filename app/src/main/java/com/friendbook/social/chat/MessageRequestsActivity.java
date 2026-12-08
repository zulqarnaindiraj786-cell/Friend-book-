package com.friendbook.social.chat;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.friendbook.social.core.Fb;
import com.friendbook.social.core.Ui;
import com.friendbook.social.d1.documents.DocumentSnapshot;
import com.friendbook.social.d1.documents.FieldValue;
import com.friendbook.social.d1.documents.ListenerRegistration;
import com.friendbook.social.d1.documents.SetOptions;
import com.friendbook.social.d1.documents.WriteBatch;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/** Inbox for first-contact messages. A request becomes a normal chat only after acceptance. */
public final class MessageRequestsActivity extends Activity {
    private LinearLayout rows;
    private ListenerRegistration registration;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Ui.statusBarBlue(this);
        LinearLayout root = Ui.col(this);
        root.setBackgroundColor(Ui.bg(this));
        root.addView(Ui.pageBar(this, "Message Requests"));
        TextView hint = Ui.tv(this, "Messages from people who are not your friends stay here until you accept.", 13, Ui.sub(this));
        Ui.pad(hint, 14, 10, 14, 8);
        root.addView(hint);
        rows = Ui.col(this);
        root.addView(rows, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
    }

    @Override protected void onStart() {
        super.onStart();
        String me = Fb.uid();
        if (me == null) { finish(); return; }
        registration = Fb.db().collection("message_requests").whereEqualTo("toUid", me)
                .whereEqualTo("status", "pending").addSnapshotListener((snapshot, error) -> {
                    if (snapshot == null || isFinishing() || !me.equals(Fb.uid())) return;
                    rows.removeAllViews();
                    if (snapshot.isEmpty()) {
                        TextView empty = Ui.tv(this, "No message requests", 15, Ui.sub(this));
                        empty.setGravity(Gravity.CENTER);
                        rows.addView(empty, new LinearLayout.LayoutParams(-1, Ui.dp(this, 150)));
                        return;
                    }
                    for (DocumentSnapshot request : snapshot) addRow(request);
                });
    }

    private void addRow(DocumentSnapshot request) {
        String from = request.getString("fromUid");
        if (from == null || from.isEmpty()) return;
        LinearLayout card = Ui.col(this);
        Ui.pad(card, 14, 12, 14, 12);
        card.setBackgroundColor(Ui.card(this));
        String name = request.getString("fromUserName");
        TextView title = Ui.tvBold(this, name == null || name.isEmpty() ? "Someone" : name, 16, Ui.txt(this));
        card.addView(title);
        String body = request.getString("message");
        TextView message = Ui.tv(this, body == null || body.isEmpty() ? "Sent you a message request" : body, 14, Ui.sub(this));
        Ui.pad(message, 0, 5, 0, 9);
        card.addView(message);
        LinearLayout actions = Ui.row(this);
        TextView accept = Ui.roundChip(this, "Accept", Ui.BLUE, 0xFFFFFFFF, 13);
        Ui.pad(accept, 14, 7, 14, 7);
        TextView delete = Ui.roundChip(this, "Delete", Ui.inputBg(this), Ui.txt(this), 13);
        Ui.pad(delete, 14, 7, 14, 7);
        actions.addView(accept);
        LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(-2, -2);
        dp.leftMargin = Ui.dp(this, 8);
        actions.addView(delete, dp);
        card.addView(actions);
        Ui.pad(rows, 0, 0, 0, 8);
        rows.addView(card);
        accept.setOnClickListener(v -> acceptRequest(request, from, accept));
        delete.setOnClickListener(v -> request.getReference().delete());
    }

    private void acceptRequest(DocumentSnapshot request, String from, TextView button) {
        String me = Fb.uid();
        if (me == null || from.equals(me)) return;
        button.setEnabled(false);
        String chatId = Fb.chatId(me, from);
        String firstText = request.getString("message");
        long now = System.currentTimeMillis();
        Map<String, Object> names = new HashMap<>();
        names.put(me, Fb.myName());
        Map<String, Object> photos = new HashMap<>();
        photos.put(me, Fb.myPhoto());
        String senderName = request.getString("fromUserName");
        String senderPhoto = request.getString("fromUserPhotoUrl");
        names.put(from, senderName == null ? "Friend" : senderName);
        photos.put(from, senderPhoto == null ? "" : senderPhoto);
        Map<String, Object> unread = new HashMap<>(); unread.put(me, 0); unread.put(from, 1);
        Map<String, Object> chat = Fb.map("participants", Arrays.asList(me, from), "participantNames", names,
                "participantPhotos", photos, "lastMessage", firstText == null ? "" : firstText,
                "lastMessageTime", FieldValue.serverTimestamp(), "lastMessageTimeMs", now,
                "unreadCount", unread, "typing", new HashMap<String, Object>(), "messageRequestAccepted", true);
        WriteBatch batch = Fb.db().batch();
        if (firstText != null && !firstText.isEmpty()) {
            String imageUrl = request.getString("imageUrl");
            String type = request.getString("messageType");
            if (type == null || type.isEmpty()) type = "text";
            batch.set(Fb.db().collection("chats").document(chatId).collection("messages").document(),
                    Fb.map("senderId", from, "senderName", senderName == null ? "Friend" : senderName,
                            "senderPhoto", senderPhoto == null ? "" : senderPhoto, "receiverId", me,
                            "text", firstText, "imageUrl", imageUrl == null ? "" : imageUrl,
                            "voiceUrl", "voice".equals(type) && imageUrl != null ? imageUrl : "", "type", type,
                            "isSeen", false, "isDelivered", false, "isDeleted", false,
                            "createdAtMs", now, "createdAt", FieldValue.serverTimestamp()));
        }
        batch.set(Fb.db().collection("chats").document(chatId), chat, SetOptions.merge());
        batch.delete(request.getReference());
        batch.commit().addOnSuccessListener(v -> {
            if (!me.equals(Fb.uid())) return;
            startActivity(new android.content.Intent(this, ChatActivity.class).putExtra("uid", from)
                    .putExtra("name", senderName == null ? "Friend" : senderName));
        }).addOnFailureListener(e -> { button.setEnabled(true); Ui.toast(this, "Could not accept request. Try again."); });
    }

    @Override protected void onStop() {
        if (registration != null) { registration.remove(); registration = null; }
        super.onStop();
    }
}
