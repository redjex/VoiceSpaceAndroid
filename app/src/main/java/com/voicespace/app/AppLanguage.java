package com.voicespace.app;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Configuration;
import android.os.LocaleList;
import java.util.Locale;

/** Explicit app language, independent of the speech recognition model. */
final class AppLanguage {
    interface Listener { void onAppLanguageChanged(); }
    private AppLanguage() { }

    static String selected(Context context) {
        String language = context.getSharedPreferences("interface", Context.MODE_PRIVATE)
                .getString("language", "ru");
        return "en".equals(language) ? "en" : "ru";
    }

    static Context wrap(Context base) {
        Configuration configuration = new Configuration(base.getResources().getConfiguration());
        configuration.setLocales(new LocaleList(Locale.forLanguageTag(selected(base))));
        return base.createConfigurationContext(configuration);
    }

    static void toggle(Context context) {
        String language = "en".equals(selected(context)) ? "ru" : "en";
        context.getSharedPreferences("interface", Context.MODE_PRIVATE)
                .edit().putString("language", language).apply();
        update(context, language);
        Context owner = context;
        while (owner instanceof ContextWrapper && !(owner instanceof Activity))
            owner = ((ContextWrapper) owner).getBaseContext();
        if (owner != context) update(owner, language);
        if (owner instanceof Listener) ((Listener) owner).onAppLanguageChanged();
    }

    @SuppressWarnings("deprecation")
    private static void update(Context context, String language) {
        Configuration configuration = new Configuration(context.getResources().getConfiguration());
        configuration.setLocales(new LocaleList(Locale.forLanguageTag(language)));
        context.getResources().updateConfiguration(configuration, context.getResources().getDisplayMetrics());
    }
}
