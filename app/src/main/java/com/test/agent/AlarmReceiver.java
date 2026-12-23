package com.test.agent;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Wakes the app for "in 5 minutes ..." tasks. */
public class AlarmReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        Agent.get(context).fireDue();
    }
}
