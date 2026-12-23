package com.test.agent;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;

public class InstallReceiver extends BroadcastReceiver {
    @Override
    @SuppressWarnings("deprecation")
    public void onReceive(Context context, Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            AgentService s = AgentService.get();
            if (s != null) s.expectInstallDialog();
            Context from = s != null ? s : context;
            if (confirm != null) from.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } else {
            boolean ok = status == PackageInstaller.STATUS_SUCCESS;
            Agent.get(context).installResult(ok,
                    ok ? "App installed" : "Install fail: " + intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
        }
    }
}
