package com.cardpager.companion;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;

public final class WhatsAppLauncher {
    private static final String CHANNEL = "cardpager_new_message";
    private WhatsAppLauncher() {}

    private static Intent makeIntent(String phone, String text) {
        String digits = ContactBook.normalize(phone);
        Uri uri = Uri.parse("https://wa.me/" + digits + "?text=" + Uri.encode(text == null ? "" : text));
        Intent i = new Intent(Intent.ACTION_VIEW, uri);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return i;
    }

    public static boolean prepare(Context context, String phone, String text, String name) {
        String digits = ContactBook.normalize(phone);
        if (digits.length() < 7) return false;
        Intent generic = makeIntent(digits, text);
        Intent preferred = makeIntent(digits, text);
        preferred.setPackage("com.whatsapp");

        boolean launched = false;
        try {
            if (preferred.resolveActivity(context.getPackageManager()) != null) {
                context.startActivity(preferred);
                launched = true;
            } else if (generic.resolveActivity(context.getPackageManager()) != null) {
                context.startActivity(generic);
                launched = true;
            }
        } catch (Exception ignored) {}

        // Android can suppress background activity launches even from a foreground
        // service. Always leave a small fallback notification the user can tap.
        try {
            NotificationManager nm = context.getSystemService(NotificationManager.class);
            if (Build.VERSION.SDK_INT >= 26) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL, "CardPager new WhatsApp", NotificationManager.IMPORTANCE_DEFAULT);
                nm.createNotificationChannel(ch);
            }
            PendingIntent pi = PendingIntent.getActivity(
                    context, (int)(System.currentTimeMillis() & 0x7fffffff), generic,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            android.app.Notification n = new android.app.Notification.Builder(context, CHANNEL)
                    .setSmallIcon(android.R.drawable.stat_notify_chat)
                    .setContentTitle("CardPager: " + (name == null || name.isEmpty() ? digits : name))
                    .setContentText("Tap to open WhatsApp with the message prepared")
                    .setAutoCancel(true)
                    .setContentIntent(pi)
                    .build();
            nm.notify(1701, n);
        } catch (Exception ignored) {}
        return launched;
    }
}
