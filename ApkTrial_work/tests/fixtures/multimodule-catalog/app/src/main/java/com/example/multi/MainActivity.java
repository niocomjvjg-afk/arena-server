package com.example.multi;

import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;
import com.example.lib.Lib;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {
    public record Info(int version, String name) {}

    public sealed interface State permits Ready, Busy {}
    public static final class Ready implements State {}
    public static final class Busy implements State {}

    private static String describe(Object o) {
        String value = o instanceof String s ? s : String.valueOf(o);
        int code = switch (value) {
            case "a" -> 1;
            case "b" -> 2;
            default -> 0;
        };
        return value + ":" + code;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        var info = new Info(17, Lib.greeting(this));
        List<String> items = new ArrayList<>();
        items.add(describe(info.name()));
        items.add(getString(R.string.app_name));
        items.add(getString(R.string.lib_name));
        TextView text = new TextView(this);
        text.setText(String.join(" / ", items));
        setContentView(text);
    }
}
