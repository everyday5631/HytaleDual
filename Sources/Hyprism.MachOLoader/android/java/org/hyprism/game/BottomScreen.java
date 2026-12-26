// Copyright (C) 2026 HytaleDual contributors
// SPDX-License-Identifier: GPL-3.0-only

package org.hyprism.game;

import android.app.Presentation;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The control deck on a second screen (AYN Thor). Its window is never focusable, so the game keeps key
 * and gamepad focus while it is touched. Buttons send key presses through GamepadOverlay, the same SDL
 * path as the on-screen hotbar. With one screen this class does nothing.
 */
final class BottomScreen implements DisplayManager.DisplayListener {
    private static final String TAG = "HytaleDual";
    private static final int BG = 0xFF0E1014, TILE = 0xFF262A32, TILE_DOWN = 0xFFF2B33D, TEXT = 0xFFE9ECF2,
        HINT = 0xFF9AA0AB;

    private final HytaleActivity activity;
    private final GamepadOverlay pad;
    private final DisplayManager displays;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Deck deck;
    private boolean started;
    private int focusLosses;
    private boolean focused = true;

    BottomScreen(HytaleActivity activity, GamepadOverlay pad) {
        this.activity = activity;
        this.pad = pad;
        displays = activity.getSystemService(DisplayManager.class);
    }

    void start() {
        if (started)
            return;
        started = true;
        displays.registerDisplayListener(this, handler);
        refresh();
    }

    /** Also covers sleep: the deck is rebuilt when the game comes back. */
    void stop() {
        if (!started)
            return;
        started = false;
        displays.unregisterDisplayListener(this);
        dismiss();
    }

    void focusChanged(boolean hasFocus) {
        if (focused && !hasFocus)
            focusLosses++;
        focused = hasFocus;
        if (deck != null)
            deck.showStatus();
    }

    @Override public void onDisplayAdded(int id) { refresh(); }
    @Override public void onDisplayRemoved(int id) { refresh(); }
    @Override public void onDisplayChanged(int id) { refresh(); }

    private Display secondDisplay() {
        Display own = activity.getDisplay();
        int ownId = own != null ? own.getDisplayId() : Display.DEFAULT_DISPLAY;
        for (Display d : displays.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION))
            if (d.getDisplayId() != ownId && d.isValid())
                return d;
        return null;
    }

    private void refresh() {
        if (!started)
            return;
        Display wanted = secondDisplay();
        if (deck != null && wanted != null && deck.isShowing()
                && deck.getDisplay().getDisplayId() == wanted.getDisplayId())
            return;
        dismiss();
        if (wanted == null) {
            // Logged so that a device whose second screen is not found can be diagnosed with logcat.
            for (Display d : displays.getDisplays())
                Log.i(TAG, "display " + d);
            return;
        }
        Deck next = new Deck(activity, wanted);
        // Android dismisses a Presentation by itself when its display changes size or density.
        next.setOnDismissListener(dialog -> {
            if (deck == next) {
                deck = null;
                handler.post(this::refresh);
            }
        });
        try {
            next.show();
            deck = next;
            Log.i(TAG, "bottom screen on display " + wanted.getDisplayId() + " (" + wanted.getName() + ")");
        } catch (WindowManager.InvalidDisplayException e) {
            Log.w(TAG, "the second screen went away: " + e);
        }
    }

    private void dismiss() {
        if (deck == null)
            return;
        pad.releaseKey();
        deck.dismiss();
        deck = null;
    }

    private final class Deck extends Presentation {
        private FrameLayout root;
        private TextView status;

        Deck(Context context, Display display) {
            super(context, display);
        }

        @Override
        protected void onCreate(Bundle savedInstanceState) {
            super.onCreate(savedInstanceState);
            // Before the window is added: a focusable window here would take the gamepad from the game.
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            root = new FrameLayout(getContext());
            root.setBackgroundColor(BG);
            setContentView(root);
            build();
        }

        private void build() {
            root.removeAllViews();
            status = null;
            if (!GameSettings.bottomScreen(activity)) {
                TextView on = tile("Turn on bottom screen", () -> {
                    GameSettings.setBottomScreen(activity, true);
                    build();
                });
                on.setTextColor(HINT);
                root.addView(on, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
                return;
            }
            LinearLayout column = new LinearLayout(getContext());
            column.setOrientation(LinearLayout.VERTICAL);
            column.setPadding(dp(8), dp(8), dp(8), dp(8));
            status = new TextView(getContext());
            status.setTextColor(HINT);
            status.setTextSize(12);
            column.addView(status);
            showStatus();

            LinearLayout hotbar = row(column, 3);
            for (int i = 0; i < 9; i++)
                key(hotbar, String.valueOf(i + 1), KeyEvent.KEYCODE_1 + i);
            // Hytale's default keyboard bindings; they can be changed in the game under Settings, Controls.
            LinearLayout open = row(column, 3);
            key(open, "Inventory", KeyEvent.KEYCODE_TAB);
            key(open, "Map", KeyEvent.KEYCODE_M);
            key(open, "Menu", KeyEvent.KEYCODE_ESCAPE);
            LinearLayout more = row(column, 2);
            key(more, "Camera", KeyEvent.KEYCODE_V);
            key(more, "Players", KeyEvent.KEYCODE_P);
            add(more, tile("Settings", this::openSettings));
            add(more, tile("Turn off", () -> {
                GameSettings.setBottomScreen(activity, false);
                build();
            }));
            root.addView(column);
        }

        private void openSettings() {
            GameSettingsPanel panel = new GameSettingsPanel(getContext(), activity, pad);
            panel.setOnClosed(() -> root.removeView(panel));
            root.addView(panel);
            panel.show();
        }

        void showStatus() {
            if (status != null)
                status.setText(focusLosses == 0 ? "HytaleDual · game has kept focus"
                    : "HytaleDual · game lost focus " + focusLosses + " time(s)" + (focused ? "" : " · no focus now"));
        }

        private LinearLayout row(LinearLayout column, int weight) {
            LinearLayout row = new LinearLayout(getContext());
            column.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, weight));
            return row;
        }

        private void add(LinearLayout row, View view) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
            lp.setMargins(dp(3), dp(3), dp(3), dp(3));
            row.addView(view, lp);
        }

        // A game key: pressed as soon as the finger lands, released by GamepadOverlay's timer.
        private void key(LinearLayout row, String label, int keycode) {
            TextView t = tile(label, null);
            t.setOnTouchListener((v, e) -> {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    paint((TextView) v, true);
                    pad.tapKey(keycode);
                } else if (e.getActionMasked() == MotionEvent.ACTION_UP
                        || e.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                    paint((TextView) v, false);
                }
                return true;
            });
            add(row, t);
        }

        private TextView tile(String label, Runnable onClick) {
            TextView t = new TextView(getContext());
            t.setText(label);
            t.setTextSize(18);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(8), dp(8), dp(8), dp(8));
            paint(t, false);
            if (onClick != null)
                t.setOnClickListener(v -> onClick.run());
            return t;
        }

        private void paint(TextView t, boolean down) {
            GradientDrawable d = new GradientDrawable();
            d.setColor(down ? TILE_DOWN : TILE);
            d.setCornerRadius(dp(10));
            t.setBackground(d);
            t.setTextColor(down ? Color.BLACK : TEXT);
        }

        private int dp(int v) {
            return Math.round(v * getContext().getResources().getDisplayMetrics().density);
        }
    }
}
