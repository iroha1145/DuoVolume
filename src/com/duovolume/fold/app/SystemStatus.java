package com.duovolume.fold.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;

import com.duovolume.fold.core.Decision;
import com.duovolume.fold.core.Panel;
import com.duovolume.fold.core.StatusContract;

import java.util.function.Consumer;

/** system_server 里模块的实时状态。 */
record SystemStatus(int version, boolean swap, Decision.Reason reason, Panel panel, int rotation, int uiRotation,
                    String uniqueId, int upDevice, int downDevice, int keepAliveHits, int comboHits,
                    String problems) {

    /** 向 system_server 查询一次。系统里没有加载模块时回调 null。 */
    static void query(Context context, Handler handler, Consumer<SystemStatus> callback) {
        Intent query = new Intent(StatusContract.ACTION_QUERY)
                .setPackage("android")
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
        context.sendOrderedBroadcast(query, null, new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent intent) {
                Bundle extras = getResultExtras(false);
                callback.accept(extras == null ? null : from(extras));
            }
        }, handler, 0, null, null);
    }

    private static SystemStatus from(Bundle extras) {
        return new SystemStatus(
                extras.getInt(StatusContract.VERSION),
                extras.getBoolean(StatusContract.SWAP),
                Decision.Reason.valueOf(extras.getString(StatusContract.REASON)),
                Panel.valueOf(extras.getString(StatusContract.PANEL)),
                extras.getInt(StatusContract.ROTATION),
                extras.getInt(StatusContract.UI_ROTATION),
                extras.getString(StatusContract.UNIQUE_ID),
                extras.getInt(StatusContract.DEVICE_UP),
                extras.getInt(StatusContract.DEVICE_DOWN),
                extras.getInt(StatusContract.KEEP_ALIVE_HITS),
                extras.getInt(StatusContract.COMBO_HITS),
                extras.getString(StatusContract.PROBLEMS, ""));
    }

    boolean hasPosture() {
        return panel != Panel.UNKNOWN && rotation >= 0 && rotation <= 3;
    }
}
