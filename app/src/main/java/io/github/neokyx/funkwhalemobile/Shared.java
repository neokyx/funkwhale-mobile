package io.github.neokyx.funkwhalemobile;

import android.content.Context;
import android.content.pm.PackageManager;

import java.io.File;

/** Ce que l'écran et le lecteur utilisent ensemble : une seule session, un seul cache. */
final class Shared {

    private static Shared instance;

    final FunkwhaleApi api;
    final CoverCache covers;

    private Shared(Context context) {
        api = new FunkwhaleApi(new KeyVault(context), version(context));
        covers = new CoverCache(new File(context.getCacheDir(), "covers"), api);
    }

    static synchronized Shared get(Context context) {
        if (instance == null) instance = new Shared(context.getApplicationContext());
        return instance;
    }

    static String version(Context context) {
        try {
            return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "";
        }
    }
}
