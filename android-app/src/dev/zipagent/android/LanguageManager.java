package dev.zipagent.android;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.os.LocaleList;

import java.util.Locale;

final class LanguageManager {
    static final String PREFS = "zipagent";
    static final String KEY_LANGUAGE = "language";
    static final String DEFAULT = "en";
    static final String[] CODES = {"en", "ckb", "kmr", "ar", "fa", "tr", "de", "fr", "es", "ru"};
    static final String[] NAMES = {
            "English",
            "کوردیی سۆرانی",
            "Kurdî (Kurmancî)",
            "العربية",
            "فارسی",
            "Türkçe",
            "Deutsch",
            "Français",
            "Español",
            "Русский"
    };

    private LanguageManager() {
    }

    static String getLanguage(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String code = prefs.getString(KEY_LANGUAGE, DEFAULT);
        if (!isSupported(code)) code = DEFAULT;
        return code;
    }

    static void setLanguage(Context context, String code) {
        if (!isSupported(code)) code = DEFAULT;
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_LANGUAGE, code).apply();
    }

    static boolean isSupported(String code) {
        if (code == null) return false;
        for (String c : CODES) {
            if (c.equals(code)) return true;
        }
        return false;
    }

    static int indexOf(String code) {
        for (int i = 0; i < CODES.length; i++) {
            if (CODES[i].equals(code)) return i;
        }
        return 0;
    }

    static Locale localeFor(String code) {
        return Locale.forLanguageTag(isSupported(code) ? code : DEFAULT);
    }

    static Context wrap(Context base) {
        Locale locale = localeFor(getLanguage(base));
        Locale.setDefault(locale);
        Configuration config = new Configuration(base.getResources().getConfiguration());
        config.setLocales(new LocaleList(locale));
        return base.createConfigurationContext(config);
    }
}
