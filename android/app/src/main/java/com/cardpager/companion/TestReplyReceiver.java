package com.cardpager.companion;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

public class TestReplyReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        Bundle results = RemoteInput.getResultsFromIntent(intent);
        CharSequence reply = results == null ? null : results.getCharSequence("cardpager_test_reply");
        String text = reply == null ? "(empty)" : reply.toString();

        NotificationManager nm = context.getSystemService(NotificationManager.class);
        String channel = "cardpager_test_result";
        nm.createNotificationChannel(new NotificationChannel(channel, "CardPager test result", NotificationManager.IMPORTANCE_HIGH));
        Notification n = new Notification.Builder(context, channel)
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentTitle("Cardputer reply received")
                .setContentText(text)
                .setAutoCancel(true)
                .build();
        nm.notify(902, n);
    }
}
