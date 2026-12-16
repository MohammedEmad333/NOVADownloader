package com.example.ytdl;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.AdapterView;

/** Offline, on-device preferences for NOVA. All settings are reversible. */
public final class SettingsActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Ui.applyChrome(this);
        buildScreen();
    }

    private String text(String en, String ar) {
        return NovaPreferences.text(this, en, ar);
    }

    private void buildScreen() {
        final ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setFitsSystemWindows(true);
        scroll.setBackgroundColor(Ui.BG);
        final LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Ui.dp(this, 18), Ui.dp(this, 19),
                Ui.dp(this, 18), Ui.dp(this, 28));
        root.setLayoutDirection(NovaPreferences.arabic(this)
                ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        scroll.addView(root);

        final TextView back = Ui.chip(this,
                text("←  Back", "رجوع  →"), Ui.ACCENT);
        back.setMinHeight(Ui.dp(this, 48));
        back.setClickable(true);
        back.setFocusable(true);
        back.setContentDescription(text("Back to downloader", "العودة إلى التطبيق"));
        back.setOnClickListener(v -> finish());
        root.addView(back, new LinearLayout.LayoutParams(-2, -2));

        final LinearLayout heading = Ui.section(this,
                text("SETTINGS / 04", "الإعدادات / ٠٤"),
                text("Make NOVA yours", "اضبط NOVA على راحتك"),
                text("Preferences are saved on this device.",
                        "إعداداتك محفوظة على هذا الجهاز."));
        final LinearLayout.LayoutParams headingParams = new LinearLayout.LayoutParams(-1, -2);
        headingParams.topMargin = Ui.dp(this, 23);
        headingParams.bottomMargin = Ui.dp(this, 12);
        root.addView(heading, headingParams);

        final LinearLayout preferences = Ui.panel(root);
        final TextView languageLabel = addLabel(preferences, text("APP LANGUAGE", "لغة التطبيق"),
                text("Choose English, Arabic, or follow your phone.",
                        "اختر العربية أو الإنجليزية أو لغة جهازك."));
        final String[] languageKeys = {"system", "en", "ar"};
        final Spinner language = spinner(new String[]{
                text("System default", "حسب لغة الجهاز"),
                "English", "العربية"});
        linkLabel(languageLabel, language);
        preferences.addView(language, row());
        language.setSelection(indexOf(languageKeys, NovaPreferences.languageChoice(this)));
        language.setOnItemSelectedListener(new Selected() {
            @Override public void selected(int position) {
                final String next = languageKeys[position];
                if (!next.equals(NovaPreferences.languageChoice(SettingsActivity.this))) {
                    NovaPreferences.setLanguage(SettingsActivity.this, next);
                    buildScreen();
                }
            }
        });

        final TextView videoLabel = addLabel(preferences, text("PREFERRED VIDEO QUALITY", "جودة الفيديو المفضلة"),
                text("Matching video formats appear first when available.",
                        "تظهر الجودة المناسبة أولاً إن كانت متاحة."));
        final int[] qualityValues = {360, 480, 720, 1080, 2160};
        final Spinner quality = spinner(new String[]{
                "360p", "480p", "720p", "1080p", "2160p"});
        linkLabel(videoLabel, quality);
        preferences.addView(quality, row());
        quality.setSelection(indexOf(qualityValues, NovaPreferences.videoHeight(this)));
        quality.setOnItemSelectedListener(new Selected() {
            @Override public void selected(int position) {
                NovaPreferences.setVideoHeight(SettingsActivity.this, qualityValues[position]);
            }
        });

        final TextView mp3Label = addLabel(preferences, text("PREFERRED MP3 QUALITY", "جودة MP3 المفضلة"),
                text("Available MP3 formats will show your preference first.",
                        "ستظهر جودة MP3 المفضلة أولاً."));
        final int[] mp3Values = {128, 192, 320};
        final Spinner mp3 = spinner(new String[]{"128 kbps", "192 kbps", "320 kbps"});
        linkLabel(mp3Label, mp3);
        preferences.addView(mp3, row());
        mp3.setSelection(indexOf(mp3Values, NovaPreferences.mp3Bitrate(this)));
        mp3.setOnItemSelectedListener(new Selected() {
            @Override public void selected(int position) {
                NovaPreferences.setMp3Bitrate(SettingsActivity.this, mp3Values[position]);
            }
        });

        final LinearLayout network = Ui.panel(root);
        addLabel(network, text("NETWORK", "الشبكة"),
                text("Save mobile data when Wi-Fi is unavailable.",
                        "حافظ على بيانات الهاتف عند غياب Wi-Fi."));
        final CheckBox wifi = new CheckBox(this);
        wifi.setText(text("Download over Wi-Fi only", "التنزيل عبر Wi-Fi فقط"));
        wifi.setTextColor(Ui.TEXT);
        wifi.setButtonTintList(ColorStateList.valueOf(Ui.ACCENT));
        wifi.setMinHeight(Ui.dp(this, 52));
        wifi.setChecked(DownloadService.wifiOnly(this));
        wifi.setOnCheckedChangeListener((button, checked) ->
                DownloadService.setWifiOnly(this, checked));
        network.addView(wifi, row());

        final LinearLayout schedule = Ui.panel(root);
        addLabel(schedule, text("DOWNLOAD SCHEDULE", "جدولة التنزيلات"),
                text("Optional daily time window and charging requirement.",
                        "اختَر وقتًا يوميًا محددًا أو اشترط توصيل الشاحن."));
        final CheckBox charging = new CheckBox(this);
        charging.setText(text("Only download while charging", "التنزيل أثناء الشحن فقط"));
        charging.setTextColor(Ui.TEXT);
        charging.setButtonTintList(ColorStateList.valueOf(Ui.ACCENT));
        charging.setMinHeight(Ui.dp(this, 52));
        charging.setChecked(DownloadSchedule.chargingOnly(this));
        charging.setOnCheckedChangeListener((button, checked) ->
                DownloadSchedule.setChargingOnly(this, checked));
        schedule.addView(charging, row());

        final CheckBox daily = new CheckBox(this);
        daily.setText(text("Limit downloads to a daily time window",
                "السماح بالتنزيل خلال فترة يومية"));
        daily.setTextColor(Ui.TEXT);
        daily.setButtonTintList(ColorStateList.valueOf(Ui.ACCENT));
        daily.setChecked(DownloadSchedule.windowEnabled(this));
        daily.setMinHeight(Ui.dp(this, 52));
        schedule.addView(daily, row());

        final String[] hours = new String[24];
        for (int i = 0; i < hours.length; i++) {
            hours[i] = String.format(java.util.Locale.US, "%02d:00", i);
        }
        final Spinner start = spinner(hours);
        final Spinner end = spinner(hours);
        start.setId(View.generateViewId());
        end.setId(View.generateViewId());
        start.setSelection(DownloadSchedule.windowStart(this) / 60);
        end.setSelection(DownloadSchedule.windowEnd(this) / 60);
        final LinearLayout times = new LinearLayout(this);
        times.setOrientation(LinearLayout.HORIZONTAL);
        final LinearLayout startColumn = new LinearLayout(this);
        startColumn.setOrientation(LinearLayout.VERTICAL);
        final TextView startLabel = Ui.sans(this, 13, Ui.TEXT);
        startLabel.setText(text("Start hour", "ساعة البداية"));
        startLabel.setLabelFor(start.getId());
        startColumn.addView(startLabel);
        startColumn.addView(start, row());
        times.addView(startColumn, new LinearLayout.LayoutParams(0, -2, 1f));
        final LinearLayout endColumn = new LinearLayout(this);
        endColumn.setOrientation(LinearLayout.VERTICAL);
        final TextView endLabel = Ui.sans(this, 13, Ui.TEXT);
        endLabel.setText(text("End hour", "ساعة النهاية"));
        endLabel.setLabelFor(end.getId());
        endColumn.addView(endLabel);
        endColumn.addView(end, row());
        final LinearLayout.LayoutParams toParams =
                new LinearLayout.LayoutParams(0, -2, 1f);
        toParams.setMarginStart(Ui.dp(this, 8));
        times.addView(endColumn, toParams);
        schedule.addView(times);
        start.setEnabled(daily.isChecked());
        end.setEnabled(daily.isChecked());

        // Spinner initialization can dispatch selection callbacks. Never persist
        // a schedule merely because Settings was opened or the user browsed hours.
        daily.setOnCheckedChangeListener((button, enabled) -> {
            start.setEnabled(enabled);
            end.setEnabled(enabled);
        });
        final TextView savedSchedule = Ui.sans(this, 13, Ui.TEXT);
        savedSchedule.setText(scheduleSummary());
        savedSchedule.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        final LinearLayout.LayoutParams savedParams = new LinearLayout.LayoutParams(-1, -2);
        savedParams.topMargin = Ui.dp(this, 12);
        schedule.addView(savedSchedule, savedParams);

        final android.widget.Button applySchedule = Ui.button(this,
                text("Save download schedule", "حفظ جدول التنزيلات"), false);
        applySchedule.setMinHeight(Ui.dp(this, 52));
        final LinearLayout.LayoutParams applyParams = new LinearLayout.LayoutParams(-1, -2);
        applyParams.topMargin = Ui.dp(this, 10);
        schedule.addView(applySchedule, applyParams);
        applySchedule.setOnClickListener(v -> {
            final int startHour = start.getSelectedItemPosition();
            final int endHour = end.getSelectedItemPosition();
            if (startHour < 0 || endHour < 0) return;
            final int from = selectedMinute(startHour, DownloadSchedule.windowStart(this));
            final int to = selectedMinute(endHour, DownloadSchedule.windowEnd(this));
            if (daily.isChecked() && from == to) {
                android.widget.Toast.makeText(this,
                        text("Choose different start and end hours.",
                                "اختر ساعة بداية ونهاية مختلفتين."),
                        android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            DownloadSchedule.setWindow(this, daily.isChecked(), from, to);
            savedSchedule.setText(scheduleSummary());
            android.widget.Toast.makeText(this,
                    text("Download schedule saved.", "تم حفظ جدول التنزيلات."),
                    android.widget.Toast.LENGTH_SHORT).show();
        });
        final TextView scheduleNote = Ui.sans(this, 12, Ui.MUTED);
        scheduleNote.setText(text(
                "Select hours, then tap Save download schedule to apply changes. "
                        + "Existing minute precision is retained if the hour stays the same. "
                        + "The end may be next day. Android can delay scheduled reminders.",
                "اختر الساعات ثم اضغط حفظ جدول التنزيلات لتطبيق التغييرات. "
                        + "تُحفظ الدقائق السابقة إذا بقيت الساعة نفسها. "
                        + "يمكن أن تمتد الفترة لليوم التالي وقد يؤخر Android التذكيرات."));
        scheduleNote.setPadding(0, Ui.dp(this, 8), 0, 0);
        schedule.addView(scheduleNote);

        final LinearLayout recovery = Ui.panel(root);
        addLabel(recovery, text("STORAGE & RECOVERY", "التخزين والاستعادة"),
                text("Check disk space and find safe-to-remove temporary files.",
                        "افحص المساحة والملفات المؤقتة الآمنة للتنظيف."));
        final android.widget.Button storage = Ui.button(this,
                text("Open Storage & Recovery", "فتح التخزين والاستعادة"), false);
        storage.setOnClickListener(v -> startActivity(
                new android.content.Intent(this, StorageActivity.class)));
        storage.setMinHeight(Ui.dp(this, 54));
        recovery.addView(storage, new LinearLayout.LayoutParams(-1, -2));

        final TextView note = Ui.sans(this, 12, Ui.MUTED);
        note.setText(text("Default qualities affect the order of offered formats, not "
                        + "the availability of a stream. You can still select any offered format.",
                "الجودة المفضلة تغيّر ترتيب الخيارات فقط ولا تضمن توفر أي صيغة. "
                        + "يمكنك دائماً اختيار أي جودة متاحة."));
        note.setPadding(0, Ui.dp(this, 22), 0, 0);
        root.addView(note);
        setContentView(scroll);
    }

    /** Preserve old minute precision when reopening the hourly settings picker. */
    static int selectedMinute(int selectedHour, int savedMinute) {
        if (selectedHour < 0 || selectedHour > 23) {
            throw new IllegalArgumentException("Invalid hour");
        }
        return DownloadSchedule.validMinute(savedMinute)
                && savedMinute / 60 == selectedHour ? savedMinute : selectedHour * 60;
    }

    private String scheduleSummary() {
        final boolean enabled = DownloadSchedule.windowEnabled(this);
        return text("Saved schedule: ", "الجدولة المحفوظة: ")
                + (enabled ? text("On", "مفعلة") : text("Off", "معطلة"))
                + " · " + DownloadSchedule.clockLabel(DownloadSchedule.windowStart(this))
                + " – " + DownloadSchedule.clockLabel(DownloadSchedule.windowEnd(this));
    }

    private TextView addLabel(LinearLayout root, String title, String detail) {
        final TextView label = Ui.overline(this, title);
        label.setAccessibilityHeading(true);
        final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = Ui.dp(this, 19);
        root.addView(label, lp);
        final TextView description = Ui.sans(this, 12, Ui.MUTED);
        description.setText(detail);
        description.setPadding(0, Ui.dp(this, 4), 0, Ui.dp(this, 8));
        root.addView(description);
        return label;
    }

    private static void linkLabel(TextView label, Spinner spinner) {
        spinner.setId(View.generateViewId());
        label.setLabelFor(spinner.getId());
    }

    private Spinner spinner(String[] labels) {
        final Spinner spinner = new Spinner(this);
        final ArrayAdapter<String> adapter =
                new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, labels) {
                    @Override public View getView(int position, View recycled, android.view.ViewGroup parent) {
                        TextView value = (TextView) super.getView(position, recycled, parent);
                        value.setCompoundDrawablesRelativeWithIntrinsicBounds(
                                0, 0, android.R.drawable.arrow_down_float, 0);
                        value.setCompoundDrawablePadding(Ui.dp(SettingsActivity.this, 6));
                        return value;
                    }
                };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setMinimumHeight(Ui.dp(this, 52));
        Ui.field(spinner);
        return spinner;
    }

    private LinearLayout.LayoutParams row() {
        return new LinearLayout.LayoutParams(-1, -2);
    }

    private static int indexOf(int[] options, int value) {
        for (int i = 0; i < options.length; i++) if (options[i] == value) return i;
        return 0;
    }

    private static int indexOf(String[] options, String value) {
        for (int i = 0; i < options.length; i++)
            if (options[i].equals(value)) return i;
        return 0;
    }

    private abstract static class Selected implements AdapterView.OnItemSelectedListener {
        @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
            selected(position);
        }
        @Override public void onNothingSelected(AdapterView<?> parent) {}
        public abstract void selected(int position);
    }
}
