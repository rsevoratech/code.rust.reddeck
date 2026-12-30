package com.rsevora.reddeck;

import android.content.Context;
import android.content.res.ColorStateList;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONObject;

/**
 * Typing on the phone for the text box that is chosen in the service on the TV. Every change goes to the PC, which puts
 * it into that box only. Nothing is kept here, and the phone's keyboard is asked not to learn from it.
 */
final class Typing {
    final FrameLayout view;
    private static final int LONGEST = 200;
    private final MainActivity app;
    private final TextView title, under, note;
    private final EditText text;
    private final LinearLayout figures;
    private final boolean wide;
    /** The box typed for now, and the one that was left for the arrows; 0 for none. */
    private long box, left;
    private String kind = "", was = "";
    /** Text is being put in here, not typed. */
    private boolean own;

    Typing(MainActivity app, Ui ui, boolean wide) {
        this.app = app;
        view = new FrameLayout(app);
        LinearLayout l = ui.column(), head = ui.row(), names = ui.column(), field = ui.row();
        l.setPadding(ui.dp(wide ? 32 : 20), ui.dp(wide ? 8 : 20), ui.dp(wide ? 32 : 20), ui.dp(wide ? 0 : 16));
        head.addView(ui.button(R.drawable.ic_back, "Back to the arrows", 48, 24, Ui.GLASS, Ui.INK, v -> leave()), ui.box(48, 48));
        title = ui.text("", 24, Ui.INK, ui.strong, 1);
        under = ui.text("", 16, Ui.SOFT, ui.normal, 1);
        names.addView(title);
        names.addView(under, ui.margins(ui.box(-2, -2), 0, 2, 0, 0));
        head.addView(names, ui.margins(new LinearLayout.LayoutParams(0, -2, 1), 14, 0, 0, 0));
        l.addView(head);

        android.graphics.drawable.GradientDrawable ground = ui.round(Ui.RAISED, 22);
        ground.setStroke(ui.dp(2), Ui.RED);
        field.setBackground(ground);
        field.setPadding(ui.dp(20), 0, ui.dp(8), 0);
        text = new EditText(app);
        text.setBackground(null);
        text.setPadding(0, 0, 0, 0);
        text.setTextColor(Ui.INK);
        text.setTextSize(26);
        text.setHighlightColor(0x66ff5a4d);
        text.setSingleLine(true);
        text.setSaveEnabled(false);
        text.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        text.setFilters(new InputFilter[] {new InputFilter.LengthFilter(LONGEST)});
        text.setContentDescription("Text for the TV");
        text.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (!own && box != 0) app.type(box, s.toString().replaceAll("\\p{Cntrl}", " "));
            }
        });
        text.setOnEditorActionListener((v, action, e) -> {
            if (e != null && e.getAction() != android.view.KeyEvent.ACTION_DOWN) return true;
            if (box == 0) return true;
            app.enter(box);
            // The results are for the arrows. In a form the PC says what comes next.
            if (kind.equals("search")) leave();
            return true;
        });
        field.addView(text, new LinearLayout.LayoutParams(0, -1, 1));
        field.addView(ui.button(R.drawable.ic_close, "Clear", 48, 22, 0, Ui.SOFT, v -> text.setText("")), ui.box(48, 48));
        l.addView(field, ui.margins(ui.box(-1, wide ? 60 : 68), 0, wide ? 8 : 22, 0, 0));
        // Figures without looking for them on the keyboard. Sideways there is no room, and a number has them anyway.
        figures = ui.row();
        for (int i = 1; i <= 10; i++) {
            String s = String.valueOf(i % 10);
            TextView t = ui.text(s, 21, Ui.INK, ui.medium, 1);
            t.setGravity(Gravity.CENTER);
            ui.press(t, Ui.GLASS, 14, s, v -> figure(s));
            figures.addView(t, ui.margins(new LinearLayout.LayoutParams(0, -1, 1), i == 1 ? 0 : 5, 0, 0, 0));
        }
        l.addView(figures, ui.margins(ui.box(-1, 50), 0, 14, 0, 0));
        this.wide = wide;
        if (!wide) l.addView(ui.text("It shows on the TV as you type.", 17, Ui.SOFT, ui.normal, 1), ui.margins(ui.box(-1, -2), 0, 20, 0, 0));
        l.addView(new View(app), new LinearLayout.LayoutParams(1, 0, 1));

        LinearLayout safe = ui.row();
        safe.setBackground(ui.round(Ui.RAISED, 20));
        safe.setPadding(ui.dp(16), ui.dp(14), ui.dp(16), ui.dp(14));
        ImageView lock = new ImageView(app);
        lock.setImageResource(R.drawable.ic_lock);
        lock.setImageTintList(ColorStateList.valueOf(Ui.SOFT));
        safe.addView(lock, ui.box(22, 22));
        note = ui.text("", 15, Ui.SOFT, ui.normal, 3);
        safe.addView(note, ui.margins(new LinearLayout.LayoutParams(0, -2, 1), 12, 0, 0, 0));
        Ui.show(safe, !wide); // sideways the keyboard leaves no room for it
        l.addView(safe);
        view.addView(l, Ui.fill());
        view.setBackgroundColor(Ui.BASE);
        view.setClickable(true); // nothing behind it can be touched
        Ui.show(view, false);
    }

    /** Puts a figure where the cursor is. */
    private void figure(String s) {
        int a = Math.max(0, text.getSelectionStart()), b = Math.max(0, text.getSelectionEnd());
        text.getText().replace(Math.min(a, b), Math.max(a, b), s);
    }

    boolean open() {
        return view.getVisibility() == View.VISIBLE;
    }

    /** The box the PC tells of, or null: {"n": its number, "kind", "hint", "text"}, and the service it is in. */
    void set(JSONObject b, String service) {
        long n = b == null ? 0 : b.optLong("n");
        if (n == 0) {
            left = 0;
            was = "";
            close();
            return;
        }
        if (n == left || n == box && open()) return;
        boolean again = n == box; // the phone was turned meanwhile
        box = n;
        left = 0;
        kind = b.optString("kind");
        String hint = b.optString("hint");
        title.setText(kind.equals("search") ? "Search" : kind.equals("password") ? "Password" : kind.equals("pin") ? "PIN" : hint.isEmpty() ? "Type" : hint);
        under.setText(service + " on the TV");
        note.setText("Goes only into " + service + " on the TV, never into Windows. Red Deck keeps none of it.");
        boolean search = kind.equals("search"), secret = kind.equals("password") || kind.equals("pin");
        Ui.show(figures, !wide && !kind.equals("number") && !kind.equals("pin"));
        text.setInputType(kind.equals("number") ? InputType.TYPE_CLASS_PHONE : kind.equals("pin") ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD
                : InputType.TYPE_CLASS_TEXT | (search ? 0 : kind.equals("password") ? InputType.TYPE_TEXT_VARIATION_PASSWORD
                : kind.equals("email") ? InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS : InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
        text.setImeOptions((search ? EditorInfo.IME_ACTION_SEARCH : EditorInfo.IME_ACTION_NEXT) | EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                | EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_FLAG_NO_FULLSCREEN);
        text.setTypeface(ui().medium); // a password's kind of text brings its own
        if (!again) put(was.isEmpty() ? b.optString("text") : was);
        was = "";
        if (secret) app.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        else app.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        Ui.show(view, true);
        text.requestFocus();
        keys().restartInput(text);
        text.post(() -> {
            if (open()) keys().showSoftInput(text, 0);
        });
    }

    private Ui ui() {
        return app.ui();
    }

    private void put(String s) {
        own = true;
        text.setText(s);
        text.setSelection(text.length());
        own = false;
    }

    private InputMethodManager keys() {
        return (InputMethodManager) app.getSystemService(Context.INPUT_METHOD_SERVICE);
    }

    /** Back to the arrows; OK on the box, or the keyboard key, brings this again. */
    void leave() {
        left = box;
        was = kind.equals("search") ? text.getText().toString() : "";
        close();
    }

    /** Whether there is a box that was left. */
    boolean waits() {
        return left != 0;
    }

    void again() {
        left = 0;
    }

    /** The phone was turned: goes on with what was typed on the screen before. */
    void from(Typing old) {
        left = old.left;
        was = old.was;
        if (!old.open()) return;
        box = old.box;
        put(old.text.getText().toString());
    }

    void close() {
        if (!open()) return;
        box = 0;
        put("");
        // Some phones have a keyboard of their own for passwords; it is not to stay behind.
        text.setInputType(InputType.TYPE_CLASS_TEXT);
        keys().restartInput(text);
        keys().hideSoftInputFromWindow(text.getWindowToken(), 0);
        text.clearFocus();
        app.getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        Ui.show(view, false);
    }
}
