package com.example.lib;

import android.content.Context;

public final class Lib {
    private Lib() {}
    public static String greeting(Context context) {
        return "from-lib:" + context.getPackageName().length();
    }
}
