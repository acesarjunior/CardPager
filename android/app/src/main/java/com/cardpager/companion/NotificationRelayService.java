package com.cardpager.companion;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Intent;
import android.os.Bundle;
import android.os.Parcelable;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

public class NotificationRelayService extends NotificationListenerService {
    private static volatile NotificationRelayService INSTANCE;
    private static volatile boolean CONNECTED = false;
    private static volatile String LAST_EVENT = "No notification received yet";

    private static class ReplyTarget {
        final Notification.Action action;
        ReplyTarget(Notification.Action action) { this.action = action; }
    }
    private static class MsgPart {
        final String text;
        final String mid;
        MsgPart(String text, String mid) { this.text = text; this.mid = mid; }
    }
    private static final Map<String, ReplyTarget> replies = new ConcurrentHashMap<>();
    // Active Android call-style notifications. We track their keys so removal
    // can immediately clear the temporary call overlay on the Cardputer.
    private static final Map<String, Boolean> activeCalls = new ConcurrentHashMap<>();

    public static boolean isConnected() { return CONNECTED; }
    public static String getLastEvent() { return LAST_EVENT; }

    @Override public void onListenerConnected() {
        super.onListenerConnected();
        INSTANCE = this; CONNECTED = true; LAST_EVENT = "Notification listener connected";
        BleBridgeService.migrateEnableIfUnset(this); BleBridgeService.ensureStarted(this); resendAllWhatsApp();
    }

    @Override public void onListenerDisconnected() {
        CONNECTED = false; INSTANCE = null; activeCalls.clear(); LAST_EVENT = "Notification listener disconnected"; super.onListenerDisconnected();
    }

    @Override public void onNotificationPosted(StatusBarNotification sbn) {
        // Missed-call notifications are separate from the live CallStyle notification
        // on many dialers. Detect them first so they are not mistaken for an active call.
        if (sbn != null && isMissedCallNotification(sbn)) {
            relayMissedCall(sbn);
            return;
        }
        if (sbn != null && isCallNotification(sbn.getNotification())) {
            relayCall(sbn);
            return;
        }
        relay(sbn, false);
    }

    @Override public void onNotificationRemoved(StatusBarNotification sbn) {
        if (sbn != null && activeCalls.remove(sbn.getKey()) != null) sendCallEnd(sbn.getKey());
    }

    private boolean isCallNotification(Notification n) {
        if (n == null) return false;
        if (Notification.CATEGORY_CALL.equals(n.category)) return true;
        // Some OEM dialers omit category but still use the platform CallStyle
        // template. EXTRA_TEMPLATE exists on every Android version supported by
        // this app, so this fallback does not add a new runtime permission/API risk.
        try {
            Bundle e = n.extras;
            String template = e == null ? null : e.getString(Notification.EXTRA_TEMPLATE);
            return template != null && template.contains("CallStyle");
        } catch (Throwable ignored) { return false; }
    }

    private String notificationTextBlob(Notification n) {
        if (n == null || n.extras == null) return "";
        Bundle e = n.extras;
        StringBuilder b = new StringBuilder();
        CharSequence[] fields = new CharSequence[] {
                e.getCharSequence(Notification.EXTRA_TITLE),
                e.getCharSequence(Notification.EXTRA_TITLE_BIG),
                e.getCharSequence(Notification.EXTRA_TEXT),
                e.getCharSequence(Notification.EXTRA_BIG_TEXT),
                e.getCharSequence(Notification.EXTRA_SUB_TEXT),
                e.getCharSequence(Notification.EXTRA_INFO_TEXT)
        };
        for (CharSequence cs : fields) if (cs != null) b.append(' ').append(cs);
        CharSequence[] lines = e.getCharSequenceArray(Notification.EXTRA_TEXT_LINES);
        if (lines != null) for (CharSequence cs : lines) if (cs != null) b.append(' ').append(cs);
        return b.toString().toLowerCase(Locale.ROOT);
    }

    private boolean isMissedCallNotification(StatusBarNotification sbn) {
        if (sbn == null) return false;
        Notification n = sbn.getNotification();
        if (n == null) return false;
        String blob = notificationTextBlob(n);

        // Common wording used by Android dialers in the user's languages plus
        // several frequent variants. This also catches missed calls from VoIP
        // apps when they expose a normal Android notification.
        String[] markers = new String[] {
                "missed call", "missed calls",
                "chamada perdida", "chamadas perdidas",
                "ligação perdida", "ligacao perdida",
                "não atendida", "nao atendida", "não atendido", "nao atendido",
                "zmeškaný hovor", "zmeškané hovory", "zmeškané volání",
                "zmeskany hovor", "zmeskane hovory", "zmeskane volani",
                "nepřijatý hovor", "nepřijaté hovory", "neprijaty hovor",
                "verpasster anruf", "verpasste anrufe"
        };
        for (String marker : markers) if (blob.contains(marker)) return true;

        // OEM fallback: a non-ongoing CATEGORY_CALL notification which is not
        // CallStyle is normally the post-call/missed-call record notification.
        boolean callCategory = Notification.CATEGORY_CALL.equals(n.category);
        boolean ongoing = (n.flags & Notification.FLAG_ONGOING_EVENT) != 0;
        String template = null;
        try { template = n.extras == null ? null : n.extras.getString(Notification.EXTRA_TEMPLATE); }
        catch (Throwable ignored) {}
        boolean callStyle = template != null && template.contains("CallStyle");
        return callCategory && !ongoing && !callStyle;
    }

    private void relayCall(StatusBarNotification sbn) {
        Notification n = sbn.getNotification(); if (n == null) return;
        Bundle e = n.extras == null ? new Bundle() : n.extras;
        String title = asString(e.getCharSequence(Notification.EXTRA_TITLE), "Incoming call");
        String text = asString(e.getCharSequence(Notification.EXTRA_TEXT), "");
        if (text.isEmpty()) text = asString(e.getCharSequence(Notification.EXTRA_BIG_TEXT), "");
        if (text.isEmpty()) text = asString(e.getCharSequence(Notification.EXTRA_SUB_TEXT), "");
        String id = sbn.getKey(); activeCalls.put(id, true);
        try {
            JSONObject o = new JSONObject();
            o.put("type", "call"); o.put("id", id); o.put("title", title); o.put("text", text);
            o.put("pkg", sbn.getPackageName());
            BleBridgeService.sendToCardputer(o.toString());
            LAST_EVENT = "Call: " + title + (text.isEmpty() ? "" : " — " + text);
        } catch (Exception ignored) {}
    }

    private void sendCallEnd(String id) {
        try {
            JSONObject o = new JSONObject(); o.put("type", "call_end"); o.put("id", id);
            BleBridgeService.sendToCardputer(o.toString());
            LAST_EVENT = "Call ended";
        } catch (Exception ignored) {}
    }

    private void relayMissedCall(StatusBarNotification sbn) {
        Notification n = sbn.getNotification(); if (n == null) return;
        Bundle e = n.extras == null ? new Bundle() : n.extras;
        String title = asString(e.getCharSequence(Notification.EXTRA_TITLE), "Missed call");
        String text = asString(e.getCharSequence(Notification.EXTRA_TEXT), "");
        if (text.isEmpty()) text = asString(e.getCharSequence(Notification.EXTRA_BIG_TEXT), "");
        if (text.isEmpty()) text = asString(e.getCharSequence(Notification.EXTRA_SUB_TEXT), "");
        String id = sbn.getKey();
        try {
            JSONObject o = new JSONObject();
            o.put("type", "missed_call"); o.put("id", id); o.put("title", title); o.put("text", text);
            o.put("mid", "missed:" + id + ":" + sbn.getPostTime());
            o.put("pkg", sbn.getPackageName());
            BleBridgeService.sendToCardputer(o.toString());
            LAST_EVENT = "Missed call: " + title + (text.isEmpty() ? "" : " — " + text);
        } catch (Exception ignored) {}
    }

    private void relay(StatusBarNotification sbn, boolean fromResend) {
        if (sbn == null) return;
        String pkg = sbn.getPackageName(); Notification n = sbn.getNotification(); if (n == null) return;
        boolean whatsapp = "com.whatsapp".equals(pkg) || "com.whatsapp.w4b".equals(pkg);
        boolean test = "com.cardpager.companion".equals(pkg) && n.extras != null && n.extras.getBoolean("cardpager_test", false);
        if (!whatsapp && !test) return;
        if ((n.flags & Notification.FLAG_GROUP_SUMMARY) != 0) return;

        Bundle e = n.extras == null ? new Bundle() : n.extras;
        String title = asString(e.getCharSequence(Notification.EXTRA_TITLE), test ? "CardPager TEST" : "WhatsApp");
        Notification.Action replyAction = findReplyAction(n.actions);
        boolean replyable = replyAction != null;
        String id = sbn.getKey();
        if (replyable) {
            if (replies.size() > 120) replies.clear();
            replies.put(id, new ReplyTarget(replyAction));
        }

        List<MsgPart> parts = messagingParts(e, id);
        if (parts.isEmpty()) {
            String text = asString(e.getCharSequence(Notification.EXTRA_BIG_TEXT), "");
            if (text.isEmpty()) text = asString(e.getCharSequence(Notification.EXTRA_TEXT), "");
            if (!text.isEmpty()) parts.add(new MsgPart(text, id + ":" + sbn.getPostTime() + ":" + text.hashCode()));
        }
        if (parts.isEmpty()) return;

        // Live updates send only the newest item. Reconnect/resend sends the whole
        // MessagingStyle history. Cardputer v1.7 deduplicates by mid, so reconnect
        // does not create duplicate history entries.
        int start = fromResend ? 0 : parts.size() - 1;
        for (int i = start; i < parts.size(); i++) {
            MsgPart p = parts.get(i);
            sendOne(id, title, p.text, p.mid, replyable);
        }
        MsgPart newest = parts.get(parts.size() - 1);
        LAST_EVENT = (test ? "TEST" : "WhatsApp") + ": " + title + " — " + newest.text;
    }

    private void sendOne(String id, String title, String text, String mid, boolean replyable) {
        try {
            JSONObject o = new JSONObject();
            o.put("type", "notification"); o.put("id", id); o.put("mid", mid);
            o.put("title", title); o.put("text", text); o.put("reply", replyable);
            BleBridgeService.sendToCardputer(o.toString());
        } catch (Exception ignored) {}
    }

    private List<MsgPart> messagingParts(Bundle e, String notificationId) {
        List<MsgPart> out = new ArrayList<>();
        try {
            Parcelable[] messages = e.getParcelableArray(Notification.EXTRA_MESSAGES);
            if (messages == null) return out;
            int pos = 0;
            for (Parcelable p : messages) {
                if (!(p instanceof Bundle)) { pos++; continue; }
                Bundle b = (Bundle)p;
                CharSequence cs = b.getCharSequence("text");
                if (cs == null || cs.length() == 0) { pos++; continue; }
                String text = cs.toString();
                long time = b.getLong("time", 0L);
                String mid = notificationId + ":" + time + ":" + pos + ":" + text.hashCode();
                out.add(new MsgPart(text, mid));
                pos++;
            }
        } catch (Exception ignored) {}
        return out;
    }

    private String asString(CharSequence cs, String fallback) { return cs == null ? fallback : cs.toString(); }

    private Notification.Action findReplyAction(Notification.Action[] actions) {
        if (actions == null) return null;
        for (Notification.Action a : actions) {
            RemoteInput[] ri = a.getRemoteInputs(); if (ri == null || ri.length == 0) continue;
            for (RemoteInput input : ri) if (input.getAllowFreeFormInput()) return a;
        }
        return null;
    }

    public static void resendAllWhatsApp() {
        NotificationRelayService s = INSTANCE; if (s == null) return;
        try {
            StatusBarNotification[] active = s.getActiveNotifications(); if (active == null) return;
            java.util.Arrays.sort(active, (a,b) -> Long.compare(a.getPostTime(), b.getPostTime()));
            for (StatusBarNotification item : active) {
                String pkg = item.getPackageName(); Notification n = item.getNotification();
                if (s.isCallNotification(n)) { s.relayCall(item); continue; }
                boolean whatsapp = "com.whatsapp".equals(pkg) || "com.whatsapp.w4b".equals(pkg);
                boolean test = "com.cardpager.companion".equals(pkg) && n != null && n.extras != null && n.extras.getBoolean("cardpager_test", false);
                if (whatsapp || test) s.relay(item, true);
            }
        } catch (Exception ignored) {}
    }
    public static void resendLatestWhatsApp() { resendAllWhatsApp(); }

    public static boolean reply(String id, String text) {
        ReplyTarget target = replies.get(id); if (target == null || target.action == null) return false;
        RemoteInput[] inputs = target.action.getRemoteInputs(); if (inputs == null || inputs.length == 0) return false;
        try {
            Intent fillIn = new Intent(); Bundle results = new Bundle();
            for (RemoteInput input : inputs) if (input.getAllowFreeFormInput()) results.putCharSequence(input.getResultKey(), text);
            RemoteInput.addResultsToIntent(inputs, fillIn, results);
            PendingIntent pi = target.action.actionIntent; NotificationRelayService context = INSTANCE; if (context == null) return false;
            pi.send(context, 0, fillIn); LAST_EVENT = "Reply delivered: " + text; return true;
        } catch (PendingIntent.CanceledException e) {
            replies.remove(id); LAST_EVENT = "Reply action expired"; return false;
        }
    }
}
