package com.tvcleanzer.launcher;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 3.19: the day's forecast on the whole screen (OK on the widget): ◀ ▶ the topic, ▲ ▼ the sign,
 *  and the author's QR code. */
public class HoroActivity extends Activity {
    private Prefs prefs;
    private Horoscope.Day day;
    private List<String> signs;
    private int sign, topic;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = new Prefs(this);
        signs = prefs.horoSigns();
        day = Horoscope.today(this);
        if (day == null) { finish(); return; }
        sign = Math.max(0, signs.indexOf(getIntent().getStringExtra("sign")));
        String t = getIntent().getStringExtra("topic");
        topic = Math.max(0, day.topics.indexOf(t != null ? t : day.pick(prefs.horoTopics()).get(0)));
        build();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // the TV slept over midnight with this screen open
        if (day != null && Horoscope.today(this) != day) finish();
    }

    private int dp(float v) { return Ui.dp(this, v); }

    private void build() {
        Skin skin = prefs.skin();
        String id = signs.get(sign), top = day.topics.get(topic);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(56), dp(40), dp(56), dp(32));
        page.setBackground(Ui.background(skin));

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        Horoscope.Glyph g = new Horoscope.Glyph(this, skin.accent);
        g.sign(Horoscope.signIndex(id));
        head.addView(g, new LinearLayout.LayoutParams(dp(52), dp(52)));
        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        names.setPadding(dp(16), 0, dp(16), 0);
        TextView n = Ui.text(this, 34, 0xFFFFFFFF, "sans-serif");
        n.setText(Horoscope.SIGN_NAMES[Horoscope.signIndex(id)]);
        names.addView(n);
        TextView d = Ui.text(this, 16, 0xCCFFFFFF, "sans-serif");
        String date = new SimpleDateFormat("EEEE, d MMMM", new Locale("ru")).format(new Date());
        d.setText(Character.toUpperCase(date.charAt(0)) + date.substring(1));
        d.setPadding(0, dp(4), 0, 0);
        names.addView(d);
        head.addView(names, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (signs.size() > 1) for (int i = 0; i < signs.size(); i++) {
            final int k = i;
            head.addView(pill(skin, Horoscope.SIGN_NAMES[Horoscope.signIndex(signs.get(i))], 15, i == sign, () -> { sign = k; build(); }), gap(i));
        }
        page.addView(head);

        LinearLayout tabs = new LinearLayout(this);
        for (int i = 0; i < day.topics.size(); i++) {
            final int k = i;
            tabs.addView(pill(skin, day.names.get(i), 17, i == topic, () -> { topic = k; build(); }), gap(i));
        }
        LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tl.topMargin = dp(24);
        page.addView(tabs, tl);

        LinearLayout mid = new LinearLayout(this);
        // a long text on a TV with large letters: it can be scrolled with a mouse, never cut
        ScrollView sv = new ScrollView(this);
        sv.setFocusable(false);
        sv.setVerticalScrollBarEnabled(false);
        String words = day.text(top, id);
        TextView text = Ui.text(this, words.length() > 220 ? 21 : 25, 0xFFFFFFFF, "sans-serif-light");
        text.setSingleLine(false);
        text.setEllipsize(null);
        text.setLineSpacing(0, 1.3f);
        text.setText(words);
        sv.addView(text);
        LinearLayout.LayoutParams xl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        xl.rightMargin = dp(44);
        mid.addView(sv, xl);
        boolean[][] code = day.url == null ? null : QrCode.encode(day.url);
        if (code != null) mid.addView(author(skin, code));
        LinearLayout.LayoutParams ml = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        ml.topMargin = dp(24);
        page.addView(mid, ml);

        LinearLayout foot = new LinearLayout(this);
        TextView by = Ui.text(this, 14, 0xCCFFFFFF, "sans-serif");
        by.setText(day.by());
        foot.addView(by, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView keys = Ui.text(this, 14, 0xCCFFFFFF, "sans-serif");
        keys.setText((day.topics.size() > 1 ? "◀ ▶ тема · " : "") + (signs.size() > 1 ? "▲ ▼ знак · " : "") + "«Назад» закрыть");
        foot.addView(keys);
        page.addView(foot);
        setContentView(page);
    }

    private View author(Skin skin, final boolean[][] code) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(18), dp(18), dp(18), dp(16));
        box.setBackground(Ui.round(0x1FFFFFFF, dp(18)));
        final Paint dark = new Paint();
        dark.setColor(0xFF000000);
        View qr = new View(this) {
            @Override protected void onDraw(Canvas c) {
                c.drawColor(0xFFFFFFFF);
                int m = code.length + 8;
                // whole pixels, so the squares have no seams for a camera to stumble on
                int cell = Math.max(1, getWidth() / m), at = (getWidth() - cell * code.length) / 2;
                for (int y = 0; y < code.length; y++) for (int x = 0; x < code.length; x++)
                    if (code[y][x]) c.drawRect(at + x * cell, at + y * cell, at + (x + 1) * cell, at + (y + 1) * cell, dark);
            }
        };
        box.addView(qr, new LinearLayout.LayoutParams(dp(160), dp(160)));
        String who = day.author + (day.title.isEmpty() ? "" : ", " + day.title);
        if (!who.isEmpty()) box.addView(line(Character.toUpperCase(who.charAt(0)) + who.substring(1), 16, 0xFFFFFFFF, 12));
        box.addView(line("Наведите камеру телефона", 13, 0xCCFFFFFF, 4));
        box.addView(line(day.urlLabel, 13, skin.accent, 4));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(220), ViewGroup.LayoutParams.WRAP_CONTENT);
        box.setLayoutParams(lp);
        return box;
    }

    private TextView line(String s, float sp, int color, int above) {
        TextView t = Ui.text(this, sp, color, "sans-serif");
        t.setSingleLine(false); // large letters or a font of the owner's: a second line, not «Наведите камеру те…»
        t.setMaxLines(2);
        t.setGravity(Gravity.CENTER_HORIZONTAL);
        t.setText(s);
        t.setPadding(0, dp(above), 0, 0);
        return t;
    }

    private LinearLayout.LayoutParams gap(int i) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = i == 0 ? 0 : dp(8);
        return lp;
    }

    private TextView pill(Skin skin, String s, float sp, boolean on, final Runnable go) {
        TextView t = Ui.text(this, sp, on ? Ui.ink(skin.accent) : 0xFFFFFFFF, "sans-serif-medium");
        t.setText(s);
        t.setPadding(dp(18), dp(9), dp(18), dp(9));
        t.setBackground(Ui.round(on ? skin.accent : 0x1FFFFFFF, dp(24)));
        t.setOnClickListener(v -> go.run()); // an air mouse; the remote's arrows are below
        t.setFocusable(false);
        return t;
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int dx = 0, dy = 0;
        switch (e.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_LEFT: dx = -1; break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: dx = 1; break;
            case KeyEvent.KEYCODE_DPAD_UP: dy = -1; break;
            case KeyEvent.KEYCODE_DPAD_DOWN: dy = 1; break;
            default: return super.dispatchKeyEvent(e);
        }
        if (e.getAction() == KeyEvent.ACTION_DOWN && day != null) {
            int nt = day.topics.size(), ns = signs.size();
            topic = (topic + dx + nt) % nt;
            sign = (sign + dy + ns) % ns;
            build();
        }
        return true;
    }
}
