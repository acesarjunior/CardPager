package com.cardpager.companion;

import android.content.ComponentName;
import android.content.Context;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;

import java.util.List;

public final class MediaControl {
    private MediaControl() {}

    public static boolean run(Context context, String command) {
        try {
            MediaSessionManager manager = (MediaSessionManager) context.getSystemService(Context.MEDIA_SESSION_SERVICE);
            ComponentName listener = new ComponentName(context, NotificationRelayService.class);
            List<MediaController> controllers = manager.getActiveSessions(listener);
            if (controllers == null || controllers.isEmpty()) return false;
            MediaController controller = controllers.get(0);
            MediaController.TransportControls controls = controller.getTransportControls();
            switch (command) {
                case "next": controls.skipToNext(); return true;
                case "prev": controls.skipToPrevious(); return true;
                case "playpause":
                    PlaybackState state = controller.getPlaybackState();
                    if (state != null && state.getState() == PlaybackState.STATE_PLAYING) controls.pause();
                    else controls.play();
                    return true;
                default: return false;
            }
        } catch (SecurityException e) {
            return false;
        }
    }
}
