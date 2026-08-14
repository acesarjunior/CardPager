package com.cardpager.companion;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

public class TestNotificationHelper {
    private static final String CHANNEL = "cardpager_test";
    private static final String REPLY_KEY = "cardpager_test_reply";

    private static Notification build(Context context, int id, String title, String text) {
        RemoteInput remoteInput = new RemoteInput.Builder(REPLY_KEY)
                .setLabel("Reply from Cardputer")
                .setAllowFreeFormInput(true)
                .build();

        Intent replyIntent = new Intent(context, TestReplyReceiver.class);
        replyIntent.putExtra("cardpager_test_id", id);
        PendingIntent replyPi = PendingIntent.getBroadcast(
                context, id, replyIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);

        Notification.Action replyAction = new Notification.Action.Builder(
                android.R.drawable.ic_menu_send, "Reply", replyPi)
                .addRemoteInput(remoteInput)
                .build();

        Bundle extras = new Bundle();
        extras.putBoolean("cardpager_test", true);

        return new Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentTitle(title)
                .setContentText(text)
                .setAutoCancel(true)
                .setExtras(extras)
                .addAction(replyAction)
                .build();
    }

    private static NotificationManager manager(Context context) {
        NotificationManager nm = context.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(
                CHANNEL, "CardPager test notifications", NotificationManager.IMPORTANCE_HIGH));
        return nm;
    }

    public static void post(Context context) {
        manager(context).notify(901, build(
                context, 901, "CardPager TEST",
                "Olá! Você está chegando? Příliš žluťoučký kůň."));
    }

    public static void postQueue(Context context) {
        NotificationManager nm = manager(context);
        nm.notify(911, build(context, 911, "Šárka", "Přijdu později, ještě něco koupím."));
        nm.notify(912, build(context, 912, "João", "Você pode confirmar o horário?"));
        nm.notify(913, build(context, 913, "Grupo Nerd", "Atenção: české znaky č ř š ž ě ů."));
    }
}
