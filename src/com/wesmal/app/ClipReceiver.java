package com.wesmal.app;

import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;

/* Leert nach 2 Minuten den von wesmal kopierten Text, auch wenn die App im Hintergrund ist */
public class ClipReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context ctx, Intent intent) {
        SharedPreferences p = ctx.getSharedPreferences("clip", 0);
        String mine = p.getString("t", null);
        p.edit().remove("t").apply();
        if (mine == null) return;
        try {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            // Im Hintergrund darf Android meist nicht lesen (dann null). Wenn doch lesbar und etwas anderes drin ist: in Ruhe lassen
            ClipData c = null;
            try { c = cm.getPrimaryClip(); } catch (Exception ignored) {}
            if (c != null && c.getItemCount() > 0) {
                CharSequence t = c.getItemAt(0).getText();
                if (t != null && !mine.contentEquals(t)) return;
            }
            if (Build.VERSION.SDK_INT >= 28) cm.clearPrimaryClip();
            else cm.setPrimaryClip(ClipData.newPlainText("", ""));
        } catch (Exception ignored) {}
    }
}
