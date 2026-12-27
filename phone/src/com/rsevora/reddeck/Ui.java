package com.rsevora.reddeck;

import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.StateListAnimator;
import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The look of the app in one place: colours, type and the parts every screen is made of. */
final class Ui {
    static final int BASE = 0xff0d090a, RAISED = 0xff1d1517;
    static final int INK = 0xfffff6f2, SOFT = 0xb8fff6f2, FAINT = 0x73fff6f2;
    static final int GLASS = 0x1ffff6f2, GLASS_ON = 0x3dfff6f2;
    static final int RED = 0xffff5a4d, ON_LIGHT = 0xff1a0c0d;

    final Activity a;
    final Typeface normal, medium, strong;
    private final float density;
    /** When something was last being dragged. */
    long draggedAt;

    Ui(Activity a) {
        this.a = a;
        density = a.getResources().getDisplayMetrics().density;
        normal = font(400);
        medium = font(500);
        strong = font(650);
    }

    private Typeface font(int weight) {
        Typeface t = new Typeface.Builder(a.getAssets(), "outfit.ttf").setFontVariationSettings("'wght' " + weight).build();
        return t != null ? t : Typeface.DEFAULT;
    }

    int dp(float v) {
        return Math.round(v * density);
    }

    LinearLayout column() {
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    LinearLayout row() {
        LinearLayout l = new LinearLayout(a);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    TextView text(String s, float size, int color, Typeface f, int lines) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setTypeface(f);
        t.setMaxLines(lines);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setIncludeFontPadding(false);
        t.setLineSpacing(0, 1.12f);
        return t;
    }

    GradientDrawable round(int color, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radius));
        return g;
    }

    /** A picture without a word; the name is read out aloud and shown on a long press. */
    ImageView button(int icon, String name, float size, float inside, int back, int tint, View.OnClickListener c) {
        ImageView v = new ImageView(a);
        v.setImageResource(icon);
        v.setImageTintList(ColorStateList.valueOf(tint));
        int p = dp((size - inside) / 2);
        v.setPadding(p, p, p, p);
        press(v, back, size / 2, name, c);
        return v;
    }

    /** Colour, ripple, a slight give under the finger and a tick, the same for everything one can tap. */
    void press(View v, int back, float radius, String name, View.OnClickListener c) {
        int wave = Color.alpha(back) > 200 && Color.luminance(back) > .4f ? 0x33000000 : 0x40ffffff;
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(wave), round(back, radius), round(Color.WHITE, radius)));
        v.setContentDescription(name);
        v.setTooltipText(name);
        v.setFocusable(true);
        v.setOnClickListener(x -> {
            x.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
            c.onClick(x);
        });
        StateListAnimator s = new StateListAnimator();
        s.addState(new int[] {android.R.attr.state_pressed}, scale(v, .92f, 90));
        s.addState(new int[0], scale(v, 1, 180));
        v.setStateListAnimator(s);
        v.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View h, android.view.accessibility.AccessibilityNodeInfo i) {
                super.onInitializeAccessibilityNodeInfo(h, i);
                i.setClassName("android.widget.Button");
            }
        });
    }

    private static AnimatorSet scale(View v, float to, int ms) {
        AnimatorSet s = new AnimatorSet();
        s.playTogether(ObjectAnimator.ofFloat(v, View.SCALE_X, to), ObjectAnimator.ofFloat(v, View.SCALE_Y, to));
        s.setDuration(ms);
        return s;
    }

    static void color(View v, int back) {
        if (v.getBackground() instanceof RippleDrawable) {
            ((GradientDrawable) ((RippleDrawable) v.getBackground()).getDrawable(0)).setColor(back);
        }
    }

    static int siteColor(String site) {
        return Color.HSVToColor(new float[] {(site.hashCode() & 0xffff) % 360, .42f, .46f});
    }

    /** The first letter of a site on a colour of its own, where there is no picture of it. */
    void letter(TextView t, String site, float radius) {
        int first = 0;
        while (first < site.length() && !Character.isLetterOrDigit(site.codePointAt(first))) first++;
        t.setText(first < site.length() ? site.substring(first, site.offsetByCodePoints(first, 1)).toUpperCase() : "\u00b7");
        t.setBackground(round(siteColor(site), radius));
    }

    TextView letter(String site, float size, float radius) {
        TextView t = text("", size, INK, strong, 1);
        t.setGravity(Gravity.CENTER);
        letter(t, site, radius);
        return t;
    }

    LinearLayout.LayoutParams box(float w, float h) {
        return new LinearLayout.LayoutParams(w > 0 ? dp(w) : (int) w, h > 0 ? dp(h) : (int) h);
    }

    <T extends ViewGroup.MarginLayoutParams> T margins(T p, float l, float t, float r, float b) {
        p.setMargins(dp(l), dp(t), dp(r), dp(b));
        return p;
    }

    static FrameLayout.LayoutParams fill() {
        return new FrameLayout.LayoutParams(-1, -1);
    }

    static void show(View v, boolean on) {
        v.setVisibility(on ? View.VISIBLE : View.GONE);
    }

    /** The liveliest colour of a picture, made light enough to stand on the dark ground. */
    static int accent(Bitmap b) {
        if (b == null) return RED;
        Bitmap s = Bitmap.createScaledBitmap(b, 20, 20, true);
        float[] weight = new float[12], sat = new float[12], hue = new float[12], h = new float[3];
        for (int y = 0; y < 20; y++) {
            for (int x = 0; x < 20; x++) {
                Color.colorToHSV(s.getPixel(x, y), h);
                int i = (int) (h[0] / 30) % 12;
                float w = h[1] * h[1] * h[2];
                weight[i] += w;
                sat[i] += w * h[1];
                hue[i] += w * h[0];
            }
        }
        int best = 0;
        for (int i = 1; i < 12; i++) if (weight[i] > weight[best]) best = i;
        if (weight[best] < 4) return 0xfff3e7e1; // a grey picture gets a calm, light button
        float w = weight[best];
        return Color.HSVToColor(new float[] {hue[best] / w, Math.min(.62f, Math.max(.38f, sat[best] / w)), 1});
    }

    static String clock(long ms) {
        long s = ms / 1000;
        return s >= 3600 ? String.format("%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String.format("%d:%02d", s / 60, s % 60);
    }

    static String minutes(long ms) {
        long m = Math.max(1, ms / 60000);
        return m >= 60 ? m / 60 + " h " + m % 60 + " min" : m + " min";
    }
}
