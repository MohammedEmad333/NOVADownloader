package com.example.ytdl;

import android.content.Context;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.Shape;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Shared three-destination navigation for Explore, Transfers and Library. */
final class NovaNavigation {
    static final int EXPLORE = 0;
    static final int TRANSFERS = 1;
    static final int LIBRARY = 2;
    static final String EXTRA_DESTINATION = "nova_navigation_destination";

    private NovaNavigation() {}

    static Intent mainIntent(Context context, int destination) {
        if (destination != EXPLORE && destination != TRANSFERS) {
            throw new IllegalArgumentException("Invalid Main destination");
        }
        return new Intent(context, MainActivity.class)
                .putExtra(EXTRA_DESTINATION, destination)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
    }

    static int requestedDestination(Intent intent) {
        if (intent == null || !intent.hasExtra(EXTRA_DESTINATION)) return -1;
        final int destination = intent.getIntExtra(EXTRA_DESTINATION, -1);
        return destination == EXPLORE || destination == TRANSFERS ? destination : -1;
    }

    static TextView tab(Context context, String label, boolean active,
                        View.OnClickListener clicked) {
        final TextView view = Ui.mono(context, 12, Ui.MUTED);
        view.setText(label);
        view.setGravity(Gravity.CENTER);
        view.setMinHeight(Ui.dp(context, 48));
        view.setPadding(0, Ui.dp(context, 5), 0, Ui.dp(context, 5));
        view.setClickable(true);
        view.setFocusable(true);
        view.setContentDescription(label.trim());
        view.setOnClickListener(clicked);
        style(context, view, active);
        return view;
    }

    static void style(Context context, TextView tab, boolean active) {
        tab.setTextColor(active ? Ui.ACCENT : Ui.MUTED);
        tab.setBackground(Ui.pressable(context, active
                ? Ui.ACCENT_SOFT : Ui.SURFACE, Ui.SURFACE_RAISED, 14));
        tab.setSelected(active);
        final String state = NovaPreferences.text(context,
                active ? "Selected" : "Not selected",
                active ? "محدد" : "غير محدد");
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            tab.setStateDescription(state);
            // Avoid duplicate announcements on Android 11+.
            tab.setContentDescription(tab.getText().toString().trim());
        } else {
            // Android 10 has no View.setStateDescription. Keep the selected
            // state discoverable to TalkBack without changing the visible label.
            tab.setContentDescription(tab.getText().toString().trim() + ", " + state);
        }
    }

    private static ShapeDrawable icon(Context context, int destination, TextView label) {
        ShapeDrawable drawable = new ShapeDrawable(new Shape() {
            @Override public void draw(Canvas canvas, Paint paint) {
                int saved = canvas.save();
                canvas.scale(getWidth() / 24f, getHeight() / 24f);
                paint.setAntiAlias(true);
                paint.setStrokeWidth(2f);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStyle(Paint.Style.STROKE);
                paint.setColor(label.getCurrentTextColor());
                if (destination == EXPLORE) {
                    canvas.drawCircle(10, 10, 7, paint);
                    canvas.drawLine(15, 15, 21, 21, paint);
                } else if (destination == TRANSFERS) {
                    canvas.drawLine(12, 3, 12, 15, paint);
                    canvas.drawLine(7, 10, 12, 15, paint);
                    canvas.drawLine(17, 10, 12, 15, paint);
                    canvas.drawLine(4, 20, 20, 20, paint);
                } else {
                    canvas.drawRoundRect(3, 5, 21, 20, 3, 3, paint);
                    canvas.drawLine(8, 2, 16, 2, paint);
                    paint.setStyle(Paint.Style.FILL);
                    android.graphics.Path play = new android.graphics.Path();
                    play.moveTo(10, 9);
                    play.lineTo(16, 12.5f);
                    play.lineTo(10, 16);
                    play.close();
                    canvas.drawPath(play, paint);
                }
                canvas.restoreToCount(saved);
            }
        });
        int size = Ui.dp(context, 21);
        drawable.setBounds(0, 0, size, size);
        return drawable;
    }

    static LinearLayout bar(Context context, TextView explore, TextView transfers,
                            TextView library) {
        final LinearLayout wrap = new LinearLayout(context);
        wrap.setOrientation(LinearLayout.HORIZONTAL);
        wrap.setLayoutDirection(NovaPreferences.arabic(context)
                ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        wrap.setGravity(Gravity.CENTER_VERTICAL);
        wrap.setPadding(Ui.dp(context, 10), Ui.dp(context, 6),
                Ui.dp(context, 10), Ui.dp(context, 6));
        wrap.setBackgroundColor(Ui.SURFACE);
        TextView[] tabs = {explore, transfers, library};
        for (int i = 0; i < tabs.length; i++) {
            TextView tab = tabs[i];
            tab.setMinHeight(Ui.dp(context, 52));
            tab.setCompoundDrawablePadding(Ui.dp(context, 3));
            tab.setCompoundDrawables(null, icon(context, i, tab), null, null);
        }
        wrap.addView(explore, new LinearLayout.LayoutParams(0, -2, 1f));
        final LinearLayout.LayoutParams second = new LinearLayout.LayoutParams(0, -2, 1f);
        second.setMarginStart(Ui.dp(context, 7));
        wrap.addView(transfers, second);
        final LinearLayout.LayoutParams third = new LinearLayout.LayoutParams(0, -2, 1f);
        third.setMarginStart(Ui.dp(context, 7));
        wrap.addView(library, third);
        return wrap;
    }
}
