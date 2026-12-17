package com.example.ytdl;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import android.util.LruCache;

import org.schabi.newpipe.extractor.ListExtractor;
import org.schabi.newpipe.extractor.Page;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.StreamingService;
import org.schabi.newpipe.extractor.playlist.PlaylistInfo;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.extractor.stream.SubtitlesStream;
import org.schabi.newpipe.extractor.stream.VideoStream;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.Request;
import okhttp3.Response;

public class MainActivity extends Activity {
    private static final int PLAYLIST_CAP = 200;
    private static final String PREFS = "downloader_prefs";
    private static final String RECENTS = "recent_searches";
    private static final String RECENT_DELIM = "\u001f";
    private static final int RECENT_LIMIT = 10;
    private static final LruCache<String, Bitmap> THUMB_CACHE =
            new LruCache<String, Bitmap>(12 * 1024 * 1024) {
                @Override protected int sizeOf(final String key, final Bitmap value) {
                    return value == null ? 0 : value.getAllocationByteCount();
                }
            };

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicBoolean fetchInProgress = new AtomicBoolean(false);
    private final SearchLoadGate searchLoadGate = new SearchLoadGate();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Option> options = new ArrayList<>();
    private final java.util.IdentityHashMap<Option, Integer> twitterClips =
            new java.util.IdentityHashMap<>();
    private final java.util.IdentityHashMap<Option, String> twitterQuality =
            new java.util.IdentityHashMap<>();
    private final List<AudioStream> audioTracks = new ArrayList<>();
    private final List<Entry> playlist = new ArrayList<>();
    private final List<Entry> collectionAll = new ArrayList<>();
    private List<DownloadService.Task> queueSnapshot = new ArrayList<>();

    private EditText urlInput;
    private TextView status;
    private ImageView preview;
    private Spinner audioSpinner;
    private Spinner searchSourceSpinner;
    private Spinner searchDurationSpinner;
    private Spinner searchSortSpinner;
    private TextView fetchTabLabel;
    private TextView queueTabLabel;
    private TextView libraryTabLabel;
    private View fetchPane;
    private View queuePane;
    private FormatAdapter formatAdapter;
    private QueueAdapter queueAdapter;
    private Spinner queueFilterSpinner;
    private Spinner queueSortSpinner;
    private TextView queueSummary;
    private LinearLayout queueFooter, queueFilters;
    private Button filtersToggle;
    private boolean noFilterMatches;
    private LinearLayout queueActions, queueUtilities;
    private Button pauseAll, resumeAll, cancelAll, pauseAfterCurrent, retryFailed;
    private ArrayAdapter<String> audioAdapter;
    private Button fetchButton;
    private String appliedLanguage;

    private String tr(String english, String arabic) {
        return NovaPreferences.text(this, english, arabic);
    }

    private String pageUrl = "";
    private String videoTitle = "media";
    private String currentArtist = "";
    private String currentCover = "";
    private String collectionName = "";
    private boolean collectionAudioOnly;
    private MediaSearch.Session youtubeSearchSession;
    private MediaSearch.Session soundCloudSearchSession;
    private final List<MediaSearch.Result> searchResults = new ArrayList<>();

    @Override
    protected void onCreate(final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Net.ensureExtractor();
        DownloadService.ensureLoaded(this);
        Ui.applyChrome(this);
        appliedLanguage = NovaPreferences.language(this);
        setContentView(buildUi());
        trimThumbnailCache();
        final int requested = NovaNavigation.requestedDestination(getIntent());
        selectTab(requested != NovaNavigation.TRANSFERS);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
        handleShare(getIntent());
    }

    @Override protected void onNewIntent(final Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        final int requested = NovaNavigation.requestedDestination(intent);
        if (requested >= 0) selectTab(requested == NovaNavigation.EXPLORE);
        handleShare(intent);
    }

    @Override protected void onResume() {
        super.onResume();
        // Settings may change language while MainActivity remains in the back stack.
        if (appliedLanguage != null
                && !appliedLanguage.equals(NovaPreferences.language(this))) {
            recreate();
            return;
        }
        main.post(queuePoll);
        // Scheduled work is resumed on a real foreground visit, not a prohibited
        // background start of a data-sync foreground service.
        DownloadService.pokeIfReady(this);
    }

    @Override protected void onPause() {
        super.onPause();
        main.removeCallbacks(queuePoll);
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }

    private void handleShare(final Intent intent) {
        if (intent == null || !Intent.ACTION_SEND.equals(intent.getAction())) return;
        final String text = intent.getStringExtra(Intent.EXTRA_TEXT);
        if (text == null) return;
        final String url = LinkParser.firstSupportedMediaLink(text);
        if (url == null) return;
        urlInput.setText(url);
        selectTab(true);
        fetch(url);
    }

    private View buildUi() {
        final LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        root.setLayoutDirection(NovaPreferences.arabic(this)
                ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        root.setFitsSystemWindows(true);
        root.addView(buildHeader());
        fetchPane = buildFetchPane();
        queuePane = buildQueuePane();
        final SwipePager content = new SwipePager(this);
        content.addView(fetchPane);
        content.addView(queuePane);
        root.addView(content, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        // Persistent three-destination navigation stays visible above system controls.
        root.addView(buildTabs());
        return root;
    }

    private View buildHeader() {
        final LinearLayout banner = new LinearLayout(this);
        banner.setGravity(Gravity.CENTER_VERTICAL);
        int side = Ui.dp(this, 18);
        int vertical = Ui.dp(this, getResources().getConfiguration().screenHeightDp < 480 ? 2 : 10);
        banner.setPadding(side, vertical, side, vertical);
        final TextView emblem = Ui.headline(this, 24);
        emblem.setText("✦");
        emblem.setTextColor(Ui.BG);
        emblem.setGravity(Gravity.CENTER);
        emblem.setBackground(Ui.glow(this));
        emblem.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        banner.addView(emblem, new LinearLayout.LayoutParams(Ui.dp(this, 38), Ui.dp(this, 38)));
        final TextView title = Ui.headline(this, 22);
        title.setText("NOVA");
        title.setLetterSpacing(.10f);
        title.setSingleLine();
        final LinearLayout.LayoutParams brand = new LinearLayout.LayoutParams(0, -2, 1f);
        brand.setMarginStart(Ui.dp(this, 12));
        banner.addView(title, brand);
        final TextView settings = Ui.chip(this, "⚙", Ui.ACCENT);
        settings.setMinHeight(Ui.dp(this, 48));
        settings.setMinWidth(Ui.dp(this, 48));
        settings.setContentDescription(tr("Open settings", "فتح الإعدادات"));
        settings.setClickable(true);
        settings.setFocusable(true);
        settings.setBackground(Ui.pressable(this, Ui.SURFACE_RAISED, Ui.ACCENT_SOFT, 15));
        settings.setOnClickListener(v -> startActivity(new Intent(this, SettingsActivity.class)));
        final LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-2, -2);
        sp.setMarginStart(Ui.dp(this, 7));
        banner.addView(settings, sp);
        settings.setTextSize(21);
        return banner;
    }

    private void openLibrary() {
        startActivity(new Intent(this, HistoryActivity.class));
    }

    private View buildTabs() {
        fetchTabLabel = NovaNavigation.tab(this, tr("Explore", "استكشف"),
                true, v -> selectTab(true));
        queueTabLabel = NovaNavigation.tab(this, tr("Transfers", "التنزيلات"),
                false, v -> selectTab(false));
        libraryTabLabel = NovaNavigation.tab(this, tr("Library", "المكتبة"),
                false, v -> openLibrary());
        return NovaNavigation.bar(this, fetchTabLabel, queueTabLabel, libraryTabLabel);
    }

    private void selectTab(final boolean fetch) {
        fetchPane.setVisibility(fetch ? View.VISIBLE : View.GONE);
        queuePane.setVisibility(fetch ? View.GONE : View.VISIBLE);
        NovaNavigation.style(this, fetchTabLabel, fetch);
        NovaNavigation.style(this, queueTabLabel, !fetch);
        NovaNavigation.style(this, libraryTabLabel, false);
    }

    private final class SwipePager extends FrameLayout {
        private final GestureDetector detector;
        SwipePager(final Context context) {
            super(context);
            final float minVelocity = ViewConfiguration.get(context).getScaledMinimumFlingVelocity() * 1.5f;
            detector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onFling(final MotionEvent down, final MotionEvent up,
                                                 final float vx, final float vy) {
                    if (down == null || up == null || Math.abs(vx) < minVelocity
                            || Math.abs(vx) < Math.abs(vy) * 1.5f) return false;
                    selectTab(vx > 0);
                    return true;
                }
            });
        }
        @Override public boolean dispatchTouchEvent(final MotionEvent e) {
            detector.onTouchEvent(e);
            return super.dispatchTouchEvent(e);
        }
    }

    private View buildFetchPane() {
        final LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Ui.dp(this, 18), Ui.dp(this, 8),
                Ui.dp(this, 18), Ui.dp(this, 6));

        final LinearLayout intro = Ui.section(this,
                tr("EXPLORE / 01", "استكشف / ٠١"),
                tr("Find it. Save it.", "ابحث واحفظ."),
                tr("One search for the media you want to keep.",
                        "ابحث أو ألصق رابطًا للوسائط التي تريد حفظها."));
        final LinearLayout.LayoutParams introParams = new LinearLayout.LayoutParams(-1, -2);
        introParams.bottomMargin = Ui.dp(this, 11);
        root.addView(intro, introParams);

        final TextView sources = Ui.mono(this, 12, Ui.SECONDARY);
        sources.setText("YouTube   ·   SoundCloud   ·   Spotify   ·   X");
        sources.setTextDirection(View.TEXT_DIRECTION_LTR);
        sources.setPadding(0, 0, 0, Ui.dp(this, 12));
        root.addView(sources);

        urlInput = new EditText(this);
        urlInput.setHint(tr("Search anything or drop a link…",
                "ابحث عن عنوان أو ألصق رابطًا…"));
        urlInput.setHintTextColor(Ui.MUTED);
        urlInput.setTextColor(Ui.TEXT);
        urlInput.setTextSize(Ui.size(15));
        urlInput.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL));
        urlInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        urlInput.setSingleLine(false);
        urlInput.setMaxLines(2);
        urlInput.setMinHeight(Ui.dp(this, 54));
        Ui.field(urlInput);
        urlInput.setPadding(Ui.dp(this, 16), Ui.dp(this, 11),
                Ui.dp(this, 16), Ui.dp(this, 11));
        root.addView(urlInput, new LinearLayout.LayoutParams(-1, -2));

        final LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setBaselineAligned(false);
        final Button recent = Ui.button(this, tr("Recent", "الأخيرة"), false);
        recent.setOnClickListener(v -> showRecentSearches());
        fetchButton = Ui.button(this, tr("Discover media  →", "اكتشف الوسائط  ←"), true);
        fetchButton.setOnClickListener(v -> fetch(urlInput.getText().toString().trim()));
        final LinearLayout.LayoutParams recentParams = new LinearLayout.LayoutParams(0, -2, .8f);
        final LinearLayout.LayoutParams fetchParams = new LinearLayout.LayoutParams(0, -2, 1.5f);
        fetchParams.setMarginStart(Ui.dp(this, 9));
        actions.addView(recent, recentParams);
        actions.addView(fetchButton, fetchParams);
        final LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(-1, -2);
        actionParams.topMargin = Ui.dp(this, 9);
        root.addView(actions, actionParams);

        final LinearLayout quick = new LinearLayout(this);
        quick.setOrientation(LinearLayout.HORIZONTAL);
        quick.setBaselineAligned(false);
        final Button paste = Ui.button(this, tr("Paste", "لصق"), false);
        paste.setOnClickListener(v -> pasteFromClipboard());
        final Button pasteFetch = Ui.button(this, tr("Paste & preview", "لصق ومعاينة"), false);
        pasteFetch.setOnClickListener(v -> pasteAndFetchFromClipboard());
        final LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(0, -2, 1f);
        final LinearLayout.LayoutParams p2 = new LinearLayout.LayoutParams(0, -2, 1f);
        p2.setMarginStart(Ui.dp(this, 9));
        quick.addView(paste, p1);
        quick.addView(pasteFetch, p2);
        final LinearLayout.LayoutParams quickParams = new LinearLayout.LayoutParams(-1, -2);
        quickParams.topMargin = Ui.dp(this, 9);
        root.addView(quick, quickParams);

        final LinearLayout localTools = new LinearLayout(this);
        localTools.setOrientation(LinearLayout.HORIZONTAL);
        localTools.setBaselineAligned(false);
        final Button openX = Ui.button(this,
                tr("Open post in X", "فتح المنشور في X"), false);
        openX.setOnClickListener(v -> openPostInX());
        localTools.addView(openX, new LinearLayout.LayoutParams(0, -2, 1f));
        final Button importLocal = Ui.button(this,
                tr("Import saved video", "استيراد فيديو محفوظ"), false);
        importLocal.setOnClickListener(v -> startActivity(
                new Intent(this, HistoryActivity.class)
                        .putExtra(HistoryActivity.EXTRA_START_IMPORT, true)));
        final LinearLayout.LayoutParams localParams =
                new LinearLayout.LayoutParams(0, -2, 1f);
        localParams.setMarginStart(Ui.dp(this, 8));
        localTools.addView(importLocal, localParams);
        final LinearLayout.LayoutParams toolsParams =
                new LinearLayout.LayoutParams(-1, -2);
        toolsParams.topMargin = Ui.dp(this, 9);
        final Button tools = Ui.button(this, tr("More tools  +", "أدوات إضافية  +"), false);
        tools.setOnClickListener(v -> {
            boolean expanded = localTools.getVisibility() == View.GONE;
            localTools.setVisibility(expanded ? View.VISIBLE : View.GONE);
            tools.setText(expanded ? tr("Hide tools  −", "إخفاء الأدوات  −")
                    : tr("More tools  +", "أدوات إضافية  +"));
        });
        localTools.setVisibility(View.GONE);

        final Button toggleFilters = Ui.button(this,
                tr("Refine search   +", "تصفية البحث   +"), false);
        toggleFilters.setTextColor(Ui.MUTED);
        final LinearLayout.LayoutParams toggleParams = new LinearLayout.LayoutParams(-1, Ui.dp(this, 48));
        toggleParams.topMargin = Ui.dp(this, 9);
        LinearLayout toolRow = new LinearLayout(this);
        toolRow.setBaselineAligned(false);
        toolRow.addView(tools, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams refine = new LinearLayout.LayoutParams(0, -2, 1);
        refine.setMarginStart(Ui.dp(this, 8));
        toolRow.addView(toggleFilters, refine);
        toggleParams.height = -2;
        root.addView(toolRow, toggleParams);
        root.addView(localTools, toolsParams);
        final LinearLayout filters = new LinearLayout(this);
        filters.setOrientation(LinearLayout.VERTICAL);
        filters.setPadding(Ui.dp(this, 12), Ui.dp(this, 10),
                Ui.dp(this, 12), Ui.dp(this, 10));
        filters.setBackground(Ui.box(this, Ui.SURFACE, Ui.LINE, 16));
        filters.setVisibility(View.GONE);
        final LinearLayout.LayoutParams filterParams = new LinearLayout.LayoutParams(-1, -2);
        filterParams.topMargin = Ui.dp(this, 8);
        root.addView(filters, filterParams);
        toggleFilters.setOnClickListener(v -> {
            final boolean open = filters.getVisibility() != View.VISIBLE;
            filters.setVisibility(open ? View.VISIBLE : View.GONE);
            toggleFilters.setText(open
                    ? tr("Refine search   −", "تصفية البحث   −")
                    : tr("Refine search   +", "تصفية البحث   +"));
        });

        searchSourceSpinner = compactSpinner(new String[]{
                tr("All sources", "كل المصادر"), "YouTube", "SoundCloud"});
        filters.addView(searchSourceSpinner, new LinearLayout.LayoutParams(-1, Ui.dp(this, 48)));
        searchDurationSpinner = compactSpinner(new String[]{
                tr("Any duration", "كل المدد"), tr("Under 4 min", "أقل من ٤ دقائق"),
                tr("4–20 min", "٤–٢٠ دقيقة"), tr("20+ min", "أكثر من ٢٠ دقيقة")
        });
        searchDurationSpinner.setOnItemSelectedListener(searchRefreshListener());
        final LinearLayout.LayoutParams dParams = new LinearLayout.LayoutParams(-1, Ui.dp(this, 48));
        dParams.topMargin = Ui.dp(this, 7);
        filters.addView(searchDurationSpinner, dParams);
        searchSortSpinner = compactSpinner(new String[]{
                tr("Relevance", "الأكثر صلة"),
                tr("Shortest first", "الأقصر أولاً"),
                tr("Longest first", "الأطول أولاً")
        });
        searchSortSpinner.setOnItemSelectedListener(searchRefreshListener());
        final LinearLayout.LayoutParams sParams = new LinearLayout.LayoutParams(-1, Ui.dp(this, 48));
        sParams.topMargin = Ui.dp(this, 7);
        filters.addView(searchSortSpinner, sParams);

        preview = new ImageView(this);
        preview.setAdjustViewBounds(true);
        preview.setScaleType(ImageView.ScaleType.CENTER_CROP);
        preview.setVisibility(View.GONE);
        preview.setBackground(Ui.box(this, Ui.SURFACE, Ui.LINE, 20));
        preview.setClipToOutline(true);
        final LinearLayout.LayoutParams imageParams = new LinearLayout.LayoutParams(-1, Ui.dp(this, 152));
        imageParams.topMargin = Ui.dp(this, 12);
        root.addView(preview, imageParams);

        status = Ui.sans(this, 13, Ui.MUTED);
        status.setText(tr("Ready when you are. Pick a result to choose its format.",
                "جاهز للبحث. اختر نتيجة ثم الصيغة المناسبة."));
        status.setLineSpacing(Ui.dp(this, 2), 1f);
        status.setPadding(Ui.dp(this, 13), Ui.dp(this, 12),
                Ui.dp(this, 13), Ui.dp(this, 12));
        status.setBackground(Ui.box(this, Ui.SURFACE, Ui.LINE, 14));
        final LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(-1, -2);
        statusParams.topMargin = Ui.dp(this, 10);
        root.addView(status, statusParams);

        audioSpinner = compactSpinner(new String[]{});
        audioAdapter = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item,
                new ArrayList<>()) {
            @Override public View getView(final int position, final View convertView,
                                          final ViewGroup parent) {
                final TextView v = (TextView) super.getView(position, convertView, parent);
                v.setTextColor(Ui.TEXT);
                v.setTextSize(Ui.size(13));
                return v;
            }
        };
        audioAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        audioSpinner.setAdapter(audioAdapter);
        audioSpinner.setVisibility(View.GONE);
        final LinearLayout.LayoutParams audioParams = new LinearLayout.LayoutParams(-1, Ui.dp(this, 48));
        audioParams.topMargin = Ui.dp(this, 8);
        root.addView(audioSpinner, audioParams);

        final ListView list = new ListView(this);
        formatAdapter = new FormatAdapter();
        list.setDivider(null);
        list.setSelector(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        list.setBackgroundColor(Color.TRANSPARENT);
        list.setClipToPadding(false);
        list.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 16));
        list.setVerticalScrollBarEnabled(false);
        // NOVA's search controls belong to the same scrollable surface as results.
        // Otherwise fixed-height controls squeeze the result list to zero on short
        // screens or when Android's font size is increased.
        list.addHeaderView(root, null, false);
        list.setAdapter(formatAdapter);
        list.setOnItemClickListener((p, v, position, id) -> {
            final int index = optionIndexForListPosition(
                    position, list.getHeaderViewsCount(), options.size());
            if (index >= 0) activate(options.get(index));
        });
        return list;
    }

    static int optionIndexForListPosition(final int position,
                                          final int headerCount, final int optionCount) {
        final int index = position - headerCount;
        return index >= 0 && index < optionCount ? index : -1;
    }

    private void openPostInX() {
        final String input = urlInput.getText().toString().trim();
        final String link = LinkParser.firstSupportedMediaLink(input);
        final String id = TwitterVideo.statusId(link);
        if (id == null) {
            Toast.makeText(this,
                    tr("Paste a public or accessible X post link first",
                            "ألصق رابط منشور X أولاً"),
                    Toast.LENGTH_LONG).show();
            return;
        }
        // Canonical link without share tokens or NOVA's internal clip parameter.
        // Android chooses X if installed, otherwise the user's browser.
        final Intent view = new Intent(Intent.ACTION_VIEW,
                android.net.Uri.parse("https://x.com/i/status/" + id));
        view.addCategory(Intent.CATEGORY_BROWSABLE);
        try {
            startActivity(view);
        } catch (android.content.ActivityNotFoundException unavailable) {
            Toast.makeText(this,
                    tr("No browser available to open X", "لا يوجد متصفح لفتح X"),
                    Toast.LENGTH_LONG).show();
        }
    }

    private String clipboardText() {
        final android.content.ClipboardManager clipboard =
                getSystemService(android.content.ClipboardManager.class);
        if (clipboard == null || !clipboard.hasPrimaryClip()
                || clipboard.getPrimaryClip() == null
                || clipboard.getPrimaryClip().getItemCount() == 0) {
            return null;
        }
        final CharSequence text = clipboard.getPrimaryClip().getItemAt(0).coerceToText(this);
        if (text == null) return null;
        final String value = text.toString().trim();
        return value.isEmpty() ? null : value;
    }

    private void pasteFromClipboard() {
        final String value = clipboardText();
        if (value == null) {
            Toast.makeText(this, "Clipboard has no text", Toast.LENGTH_SHORT).show();
            return;
        }
        urlInput.setText(value);
        urlInput.setSelection(value.length());
    }

    private void pasteAndFetchFromClipboard() {
        final String value = clipboardText();
        if (value == null) {
            Toast.makeText(this, "Clipboard has no text", Toast.LENGTH_SHORT).show();
            return;
        }
        final String link = LinkParser.firstSupportedMediaLink(value);
        if (link == null) {
            Toast.makeText(this, tr("Clipboard has no web video link",
                            "الحافظة لا تحتوي رابط فيديو ويب"),
                    Toast.LENGTH_SHORT).show();
            return;
        }
        urlInput.setText(link);
        urlInput.setSelection(link.length());
        fetch(link);
    }

    private AdapterView.OnItemSelectedListener queueRefreshListener() {
        return new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(final AdapterView<?> parent, final View view,
                                                 final int position, final long id) {
                refreshQueue();
            }

            @Override public void onNothingSelected(final AdapterView<?> parent) {}
        };
    }

    private AdapterView.OnItemSelectedListener searchRefreshListener() {
        return new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(final AdapterView<?> parent, final View view,
                                                 final int position, final long id) {
                if (!searchResults.isEmpty()) showSearch(new ArrayList<>(searchResults));
            }

            @Override public void onNothingSelected(final AdapterView<?> parent) {}
        };
    }

    private Spinner compactSpinner(final String[] labels) {
        final Spinner spinner = new Spinner(this);
        final ArrayAdapter<String> adapter = new ArrayAdapter<String>(
                this, android.R.layout.simple_spinner_item, labels) {
            @Override public View getView(final int position, final View convertView,
                                          final ViewGroup parent) {
                final TextView v = (TextView) super.getView(position, convertView, parent);
                v.setTextColor(Ui.TEXT);
                v.setTypeface(Typeface.DEFAULT);
                v.setTextSize(Ui.size(12));
                return v;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        Ui.field(spinner);
        return spinner;
    }

    private View buildQueuePane() {
        final LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(Ui.dp(this, 18), Ui.dp(this, 8),
                Ui.dp(this, 18), Ui.dp(this, 5));

        final LinearLayout intro = Ui.section(this,
                tr("TRANSFERS / 02", "التنزيلات / ٠٢"),
                tr("In motion", "قيد التنزيل"),
                tr("Every transfer, pause and retry in one place.",
                        "تحكّم بالإيقاف والاستئناف وإعادة المحاولة."));
        final LinearLayout.LayoutParams introParams = new LinearLayout.LayoutParams(-1, -2);
        introParams.bottomMargin = Ui.dp(this, 12);
        root.addView(intro, introParams);

        queueSummary = Ui.mono(this, 13, Ui.TEXT);
        queueSummary.setMinHeight(Ui.dp(this, 59));
        queueSummary.setGravity(Gravity.CENTER_VERTICAL);
        queueSummary.setPadding(Ui.dp(this, 15), Ui.dp(this, 9),
                Ui.dp(this, 15), Ui.dp(this, 9));
        queueSummary.setBackground(Ui.hero(this));
        root.addView(queueSummary, new LinearLayout.LayoutParams(-1, -2));

        final CheckBox wifiOnly = new CheckBox(this);
        wifiOnly.setText(tr("Download over Wi-Fi only", "التنزيل عبر Wi-Fi فقط"));
        wifiOnly.setTextColor(Ui.TEXT);
        wifiOnly.setTextSize(Ui.size(13));
        wifiOnly.setButtonTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
        wifiOnly.setChecked(DownloadService.wifiOnly(this));
        wifiOnly.setMinHeight(Ui.dp(this, 48));
        wifiOnly.setOnCheckedChangeListener((button, checked) ->
                DownloadService.setWifiOnly(this, checked));
        root.addView(wifiOnly, new LinearLayout.LayoutParams(-1, Ui.dp(this, 48)));

        filtersToggle = Ui.button(this,
                tr("Filter & sort  +", "تصفية وترتيب  +"), false);
        filtersToggle.setTextColor(Ui.MUTED);
        root.addView(filtersToggle, new LinearLayout.LayoutParams(-1, Ui.dp(this, 48)));

        final LinearLayout filters = new LinearLayout(this);
        queueFilters = filters;
        filters.setOrientation(LinearLayout.VERTICAL);
        filters.setPadding(Ui.dp(this, 12), Ui.dp(this, 9),
                Ui.dp(this, 12), Ui.dp(this, 9));
        filters.setBackground(Ui.box(this, Ui.SURFACE, Ui.LINE, 16));
        filters.setVisibility(View.GONE);
        root.addView(filters);
        filtersToggle.setOnClickListener(v -> {
            final boolean expanded = filters.getVisibility() != View.VISIBLE;
            filters.setVisibility(expanded ? View.VISIBLE : View.GONE);
            filtersToggle.setText(expanded
                    ? tr("Filter & sort  −", "تصفية وترتيب  −")
                    : tr("Filter & sort  +", "تصفية وترتيب  +"));
        });
        queueFilterSpinner = compactSpinner(new String[]{
                tr("All downloads", "كل التنزيلات"),
                tr("Active", "نشطة"),
                tr("Queued / paused", "قيد الانتظار / متوقفة"),
                tr("Finished", "مكتملة"),
                tr("Failed", "فاشلة")
        });
        queueFilterSpinner.setOnItemSelectedListener(queueRefreshListener());
        filters.addView(queueFilterSpinner, new LinearLayout.LayoutParams(-1, Ui.dp(this, 48)));
        queueSortSpinner = compactSpinner(new String[]{
                tr("Queue order", "ترتيب القائمة"),
                tr("Newest first", "الأحدث أولاً"),
                tr("Oldest first", "الأقدم أولاً"),
                tr("Progress high → low", "التقدم من الأعلى إلى الأقل")
        });
        queueSortSpinner.setOnItemSelectedListener(queueRefreshListener());
        final LinearLayout.LayoutParams sortParams = new LinearLayout.LayoutParams(-1, Ui.dp(this, 48));
        sortParams.topMargin = Ui.dp(this, 8);
        filters.addView(queueSortSpinner, sortParams);

        final LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setBaselineAligned(false);
        pauseAll = Ui.button(this, tr("Pause all", "إيقاف الكل"), false);
        pauseAll.setOnClickListener(v -> { BatchControls.pauseAll(this); refreshQueue(); });
        resumeAll = Ui.button(this, tr("Resume all", "استئناف الكل"), true);
        resumeAll.setOnClickListener(v -> { BatchControls.resumeAll(this); refreshQueue(); });
        cancelAll = Ui.button(this, tr("Cancel all", "إلغاء الكل"), false);
        cancelAll.setTextColor(Ui.ERR);
        cancelAll.setOnClickListener(v -> {
            new android.app.AlertDialog.Builder(this)
                    .setTitle("Cancel all downloads?")
                    .setMessage("This will stop and remove incomplete transfers.")
                    .setPositiveButton("Cancel downloads", (dialog, which) -> {
                        BatchControls.cancelAll(this);
                        refreshQueue();
                    })
                    .setNegativeButton("Keep downloads", null)
                    .show();
        });
        actions.addView(pauseAll, new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1f));
        final LinearLayout.LayoutParams resumeParams = new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1f);
        resumeParams.setMarginStart(Ui.dp(this, 7));
        actions.addView(resumeAll, resumeParams);
        final LinearLayout.LayoutParams cancelParams = new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1f);
        cancelParams.setMarginStart(Ui.dp(this, 7));
        actions.addView(cancelAll, cancelParams);
        final LinearLayout.LayoutParams actionsParams = new LinearLayout.LayoutParams(-1, -2);
        actionsParams.topMargin = Ui.dp(this, 8);
        queueActions = actions;
        root.addView(actions, actionsParams);

        final LinearLayout utilities = new LinearLayout(this);
        utilities.setOrientation(LinearLayout.HORIZONTAL);
        pauseAfterCurrent = Ui.button(this, tr("Pause next", "إيقاف التالي"), false);
        pauseAfterCurrent.setOnClickListener(v -> {
            if (DownloadService.isPauseAfterCurrentPending()) {
                DownloadService.cancelPauseAfterCurrent(this);
                Toast.makeText(this, "Auto pause cancelled", Toast.LENGTH_SHORT).show();
            } else {
                final boolean armed = DownloadService.pauseAfterCurrent(this);
                Toast.makeText(this, armed ? "Will pause after current download"
                        : "No queued downloads", Toast.LENGTH_SHORT).show();
            }
            refreshQueue();
        });
        retryFailed = Ui.button(this, tr("Retry failed", "إعادة الفاشلة"), false);
        retryFailed.setOnClickListener(v -> {
            final int count = BatchControls.retryFailed(this);
            Toast.makeText(this, count == 0 ? "No failed downloads"
                    : "Retrying " + count + " downloads", Toast.LENGTH_SHORT).show();
            refreshQueue();
        });
        utilities.addView(pauseAfterCurrent, new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1f));
        final LinearLayout.LayoutParams retryParams = new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1f);
        retryParams.setMarginStart(Ui.dp(this, 8));
        utilities.addView(retryFailed, retryParams);
        final LinearLayout.LayoutParams utilityParams = new LinearLayout.LayoutParams(-1, -2);
        utilityParams.topMargin = Ui.dp(this, 8);
        queueUtilities = utilities;
        root.addView(utilities, utilityParams);

        final ListView list = new ListView(this);
        queueAdapter = new QueueAdapter();
        list.setDivider(null);
        list.setSelector(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        list.setBackgroundColor(Color.TRANSPARENT);
        list.setClipToPadding(false);
        list.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 10));
        list.setVerticalScrollBarEnabled(false);

        final Button clear = Ui.button(this,
                tr("Clear finished entries", "مسح السجل المكتمل"), false);
        clear.setTextColor(Ui.MUTED);
        clear.setOnClickListener(v -> {
            new android.app.AlertDialog.Builder(this)
                    .setTitle(tr("Clear all finished entries?", "مسح جميع السجلات المنتهية؟"))
                    .setMessage(tr("This removes saved, failed and cancelled entries from Transfers and Library, including hidden entries. Files stay on your device.",
                            "سيتم مسح السجلات المحفوظة والفاشلة والملغاة من التنزيلات والمكتبة، بما فيها المخفية. ستبقى الملفات على جهازك."))
                    .setPositiveButton(tr("Clear history", "مسح السجل"), (dialog, which) -> {
                        DownloadService.clearFinished(this);
                        refreshQueue();
                    })
                    .setNegativeButton(tr("Keep history", "الاحتفاظ بالسجل"), null)
                    .show();
        });
        // Headers, queue rows and the clear-history footer now scroll together,
        // keeping every control reachable on phones with limited vertical space.
        list.addHeaderView(root, null, false);
        final LinearLayout footer = new LinearLayout(this);
        queueFooter = footer;
        footer.setVisibility(View.GONE);
        footer.setPadding(Ui.dp(this, 18), Ui.dp(this, 3),
                Ui.dp(this, 18), Ui.dp(this, 12));
        footer.addView(clear, new LinearLayout.LayoutParams(-1, Ui.dp(this, 48)));
        list.addFooterView(footer, null, false);
        list.setAdapter(queueAdapter);
        refreshQueue();
        return list;
    }

    private void fetch(final String rawInput) {
        final String input = PublicUrls.upgradeKnownShare(rawInput);
        if (input.regionMatches(true, 0, "http://", 0, 7)) {
            status.setText(tr("Use a secure HTTPS link.", "استخدم رابط HTTPS آمنًا."));
            return;
        }
        if (input.isEmpty()) {
            status.setText("Paste a link or type something to search.");
            return;
        }
        if (!fetchInProgress.compareAndSet(false, true)) {
            Toast.makeText(this, "Already fetching", Toast.LENGTH_SHORT).show();
            return;
        }
        final int generation = searchLoadGate.reset();
        final int selectedSource = searchSourceSpinner == null ? 0
                : searchSourceSpinner.getSelectedItemPosition();
        resetFetch();
        setFetchBusy(true);
        status.setText("Fetching…");
        executor.execute(() -> {
            try {
                final String megaInput = MegaPublicFile.canonicalShareUrl(input);
                if (MegaPublicFile.isMegaUrl(megaInput)) {
                    final MegaPublicFile.Info file = MegaPublicFile.inspect(megaInput);
                    main.post(() -> {
                        if (!searchLoadGate.isCurrent(generation)) return;
                        pageUrl = megaInput;
                        showMegaFile(file);
                    });
                    return;
                }

                if (Spotify.isSpotifyUrl(input)) {
                    final Spotify.Result spotify = Spotify.resolveWithSummary(input);
                    final List<Spotify.Match> matches = spotify.matches;
                    if (!spotify.collection) {
                        final Spotify.Match match = matches.get(0);
                        final StreamInfo info = StreamInfo.getInfo(ServiceList.YouTube, match.youtubeUrl);
                        main.post(() -> {
                            if (!searchLoadGate.isCurrent(generation)) return;
                            pageUrl = match.youtubeUrl;
                            showMedia(info, "Spotify → YouTube", match.spotifyTitle,
                                    match.artist, match.coverUrl);
                        });
                    } else {
                        final List<Entry> entries = new ArrayList<>();
                        for (final Spotify.Match match : matches) {
                            entries.add(new Entry(match.youtubeUrl, Streams.sanitize(match.spotifyTitle),
                                    match.artist, match.coverUrl));
                        }
                        main.post(() -> {
                            if (!searchLoadGate.isCurrent(generation)) return;
                            showCollection(tr("Spotify collection", "مجموعة Spotify"), entries, true);
                            status.append("\n" + tr("Metadata found: ", "بيانات متاحة: ")
                                    + spotify.metadataCount + tr(" · No match: ", " · دون مطابقة: ")
                                    + spotify.unmatched + tr(" · Missing metadata: ", " · بيانات غير متاحة: ")
                                    + spotify.missingMetadata);
                        });
                    }
                    return;
                }

                if (Pornhub.owns(input)) {
                    final Pornhub.Video video = Pornhub.fetch(input);
                    main.post(() -> {
                        if (searchLoadGate.isCurrent(generation)) showPornhubVideo(video);
                    });
                    return;
                }

                if (TwitterVideo.isPostUrl(input)) {
                    final TwitterVideo.Post post = TwitterVideo.fetch(input);
                    main.post(() -> {
                        if (!searchLoadGate.isCurrent(generation)) return;
                        showTwitterPost(post);
                    });
                    return;
                }

                if (!looksLikeUrl(input)) {
                    rememberSearch(input);
                    final int source = selectedSource;
                    youtubeSearchSession = null;
                    soundCloudSearchSession = null;
                    searchResults.clear();
                    if (source == 0 || source == 1) {
                        youtubeSearchSession = MediaSearch.youtubeSession(input);
                        appendUniqueSearchResults(searchResults, youtubeSearchSession.first());
                    }
                    if (source == 0 || source == 2) {
                        try {
                            soundCloudSearchSession = MediaSearch.soundCloudSession(input);
                            appendUniqueSearchResults(searchResults, soundCloudSearchSession.first());
                        } catch (final Exception e) {
                            if (source == 2) throw e;
                        }
                    }
                    final List<MediaSearch.Result> snapshot = new ArrayList<>(searchResults);
                    main.post(() -> {
                        if (searchLoadGate.isCurrent(generation)) showSearch(snapshot);
                    });
                    return;
                }

                if (PublicVideoLinks.isGenericLink(input)) {
                    final PublicVideoLinks.Result direct = PublicVideoLinks.inspect(input);
                    main.post(() -> {
                        if (!searchLoadGate.isCurrent(generation)) return;
                        pageUrl = input;
                        showPublicVideos(direct);
                    });
                    return;
                }

                final StreamingService service = serviceFor(input);
                if (service == ServiceList.YouTube && linkType(service, input) == StreamingService.LinkType.PLAYLIST) {
                    fetchPlaylist(input, generation);
                    return;
                }
                final StreamInfo info = StreamInfo.getInfo(service, input);
                main.post(() -> {
                    if (!searchLoadGate.isCurrent(generation)) return;
                    pageUrl = input;
                    showMedia(info, service.getServiceInfo().getName());
                });
            } catch (final Exception e) {
                main.post(() -> {
                    if (searchLoadGate.isCurrent(generation))
                        status.setText(SourceFeedback.message(this, input, e));
                });
            } finally {
                main.post(() -> {
                    if (searchLoadGate.isCurrent(generation)) {
                        fetchInProgress.set(false);
                        setFetchBusy(false);
                    }
                });
            }
        });
    }

    private void setFetchBusy(final boolean busy) {
        if (fetchButton == null) return;
        fetchButton.setEnabled(!busy);
        fetchButton.setAlpha(busy ? 0.65f : 1f);
        fetchButton.setText(busy
                ? tr("Searching the universe…", "جاري البحث…")
                : tr("Discover media  →", "اكتشف الوسائط  ←"));
    }

    private void resetFetch() {
        pageUrl = "";
        videoTitle = "media";
        currentArtist = "";
        currentCover = "";
        options.clear();
        twitterClips.clear();
        twitterQuality.clear();
        playlist.clear();
        collectionAll.clear();
        collectionName = "";
        collectionAudioOnly = false;
        youtubeSearchSession = null;
        soundCloudSearchSession = null;
        searchResults.clear();
        audioTracks.clear();
        audioAdapter.clear();
        audioSpinner.setVisibility(View.GONE);
        preview.setImageDrawable(null);
        preview.setVisibility(View.GONE);
        formatAdapter.notifyDataSetChanged();
    }

    private static boolean looksLikeUrl(final String value) {
        return value.startsWith("http://") || value.startsWith("https://");
    }

    private static StreamingService serviceFor(final String url) {
        for (final StreamingService service : ServiceList.all()) {
            try {
                if (service.getLinkTypeByUrl(url) != StreamingService.LinkType.NONE) {
                    return service;
                }
            } catch (final Exception ignored) {}
        }
        throw new IllegalArgumentException("No supported video-page extractor for this URL");
    }

    private static StreamingService.LinkType linkType(final StreamingService service, final String url) {
        try { return service.getLinkTypeByUrl(url); }
        catch (final Exception e) { return StreamingService.LinkType.NONE; }
    }

    private void fetchPlaylist(final String url, final int generation) throws Exception {
        final PlaylistInfo info = PlaylistInfo.getInfo(ServiceList.YouTube, url);
        final List<Entry> entries = new ArrayList<>();
        for (final StreamInfoItem item : info.getRelatedItems()) {
            entries.add(new Entry(item.getUrl(), Streams.sanitize(item.getName())));
        }
        Page next = info.getNextPage();
        while (next != null && entries.size() < PLAYLIST_CAP) {
            final ListExtractor.InfoItemsPage<StreamInfoItem> more =
                    PlaylistInfo.getMoreItems(ServiceList.YouTube, url, next);
            for (final StreamInfoItem item : more.getItems()) {
                if (entries.size() >= PLAYLIST_CAP) break;
                entries.add(new Entry(item.getUrl(), Streams.sanitize(item.getName())));
            }
            next = more.getNextPage();
        }
        main.post(() -> {
            if (searchLoadGate.isCurrent(generation))
                showCollection(info.getName(), entries, false);
        });
    }

    private void showSearch(final List<MediaSearch.Result> results) {
        options.clear();
        playlist.clear();

        final List<MediaSearch.Result> visible = new ArrayList<>();
        final int durationFilter = searchDurationSpinner == null ? 0
                : searchDurationSpinner.getSelectedItemPosition();
        for (final MediaSearch.Result result : results) {
            if (matchesDuration(result.duration, durationFilter)) visible.add(result);
        }

        final int sort = searchSortSpinner == null ? 0 : searchSortSpinner.getSelectedItemPosition();
        if (sort == 1) {
            visible.sort((a, b) -> compareDuration(a.duration, b.duration, false));
        } else if (sort == 2) {
            visible.sort((a, b) -> compareDuration(a.duration, b.duration, true));
        }

        status.setText(visible.isEmpty()
                ? (results.isEmpty() ? "No search results." : "No results match these filters.")
                : "Search results · " + visible.size() + " shown · tap one to preview formats.");
        for (final MediaSearch.Result result : visible) {
            final StringBuilder detail = new StringBuilder(result.source);
            if (!result.uploader.isEmpty()) detail.append(" · ").append(result.uploader);
            if (result.duration > 0) detail.append(" · ").append(formatDuration(result.duration));
            detail.append(" · tap to preview");
            options.add(Option.navigate(result.title, detail.toString(), result.url,
                    result.thumbnailUrl));
        }
        final boolean more = (youtubeSearchSession != null && youtubeSearchSession.hasMore())
                || (soundCloudSearchSession != null && soundCloudSearchSession.hasMore());
        if (more) options.add(Option.loadMore());
        formatAdapter.notifyDataSetChanged();
    }

    private static boolean matchesDuration(final long duration, final int filter) {
        if (filter == 0) return true;
        if (duration <= 0) return false;
        if (filter == 1) return duration < 4 * 60;
        if (filter == 2) return duration >= 4 * 60 && duration <= 20 * 60;
        return duration > 20 * 60;
    }

    private static int compareDuration(final long a, final long b, final boolean descending) {
        final boolean unknownA = a <= 0;
        final boolean unknownB = b <= 0;
        if (unknownA != unknownB) return unknownA ? 1 : -1;
        if (unknownA) return 0;
        return descending ? Long.compare(b, a) : Long.compare(a, b);
    }

    private static void appendUniqueSearchResults(final List<MediaSearch.Result> target,
                                                  final List<MediaSearch.Result> incoming) {
        for (final MediaSearch.Result candidate : incoming) {
            boolean duplicate = false;
            for (final MediaSearch.Result existing : target) {
                if (candidate.url.equals(existing.url)) {
                    duplicate = true;
                    break;
                }
            }
            if (!duplicate) target.add(candidate);
        }
    }

    private void loadMoreSearch() {
        // Ignore repeat taps and invalidate queued results when a fresh fetch starts.
        if (!searchLoadGate.tryBeginMore()) return;
        final int generation = searchLoadGate.current();
        final MediaSearch.Session youtube = youtubeSearchSession;
        final MediaSearch.Session soundCloud = soundCloudSearchSession;
        status.setText("Loading more…");
        executor.execute(() -> {
            try {
                final List<MediaSearch.Result> more = new ArrayList<>();
                if (youtube != null && youtube.hasMore()) more.addAll(youtube.next());
                if (soundCloud != null && soundCloud.hasMore()) more.addAll(soundCloud.next());
                main.post(() -> {
                    if (!searchLoadGate.isCurrent(generation)) return;
                    searchLoadGate.finishMore(generation);
                    appendUniqueSearchResults(searchResults, more);
                    showSearch(new ArrayList<>(searchResults));
                });
            } catch (final Exception e) {
                main.post(() -> {
                    if (!searchLoadGate.isCurrent(generation)) return;
                    searchLoadGate.finishMore(generation);
                    status.setText("Couldn't load more: " + safeMessage(e));
                });
            }
        });
    }

    private void rememberSearch(final String query) {
        final List<String> recent = recentSearches();
        recent.remove(query);
        recent.add(0, query);
        while (recent.size() > RECENT_LIMIT) recent.remove(recent.size() - 1);
        getPreferences(MODE_PRIVATE).edit()
                .putString(RECENTS, android.text.TextUtils.join(RECENT_DELIM, recent))
                .apply();
    }

    private List<String> recentSearches() {
        final String raw = getPreferences(MODE_PRIVATE).getString(RECENTS, "");
        final List<String> out = new ArrayList<>();
        if (raw == null || raw.isEmpty()) return out;
        for (final String item : raw.split(RECENT_DELIM, -1)) {
            if (!item.trim().isEmpty() && !out.contains(item)) out.add(item);
            if (out.size() >= RECENT_LIMIT) break;
        }
        return out;
    }

    private void showRecentSearches() {
        final List<String> recent = recentSearches();
        if (recent.isEmpty()) {
            Toast.makeText(this, "No recent searches", Toast.LENGTH_SHORT).show();
            return;
        }
        new android.app.AlertDialog.Builder(this)
                .setTitle("Recent searches")
                .setItems(recent.toArray(new String[0]), (d, which) -> {
                    final String query = recent.get(which);
                    urlInput.setText(query);
                    fetch(query);
                })
                .setNeutralButton("Clear", (d, which) -> {
                    getPreferences(MODE_PRIVATE).edit().remove(RECENTS).apply();
                    Toast.makeText(this, "Recent searches cleared", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void showCollection(final String name, final List<Entry> entries,
                                final boolean audioOnly) {
        collectionAll.clear();
        collectionAll.addAll(PlaylistTools.uniqueByUrl(entries, item -> item.url));
        playlist.clear();
        playlist.addAll(collectionAll);
        collectionName = name;
        collectionAudioOnly = audioOnly;
        renderCollectionOptions();
    }

    private void renderCollectionOptions() {
        options.clear();
        if (collectionAll.isEmpty()) {
            status.setText("That collection came back empty.");
            formatAdapter.notifyDataSetChanged();
            return;
        }

        final int selected = playlist.size();
        status.setText(collectionName + "\n" + collectionAll.size()
                + (collectionAudioOnly ? " tracks" : " videos")
                + "\n" + selected + " selected · choose items or pick a format.");

        options.add(Option.chooseCollection("Choose items",
                selected + " of " + collectionAll.size() + " selected"));

        if (selected > 0 && !collectionAudioOnly) {
            for (final int height : new int[]{2160, 1080, 720, 480, 360}) {
                options.add(new Option(height + "p", "merge with audio · queue " + selected,
                        DownloadService.Spec.merge(height, null, height + "p"), null, null,
                        "mp4", "video/mp4", null, false));
            }
        }
        if (selected > 0) {
            options.add(new Option("Audio", "best available · queue " + selected,
                    DownloadService.Spec.audio(null, "Audio"), null, null,
                    "m4a", "audio/mp4", null, false));
            for (final int bitrate : new int[]{320, 192, 128}) {
                options.add(new Option("MP3 " + bitrate,
                        "encode MP3 · queue " + selected
                                + (collectionAudioOnly ? " · preserve Spotify metadata" : ""),
                        null, null, null, "mp3", "audio/mpeg", null, true, bitrate));
            }
        }
        prioritizeQualityOptions(true);
        formatAdapter.notifyDataSetChanged();
    }

    private void showCollectionPicker() {
        if (collectionAll.isEmpty()) return;
        final String[] labels = new String[collectionAll.size()];
        final boolean[] checked = new boolean[collectionAll.size()];
        final List<String> titles = new ArrayList<>();
        for (int i = 0; i < collectionAll.size(); i++) {
            final Entry entry = collectionAll.get(i);
            labels[i] = entry.title;
            titles.add(entry.title);
            checked[i] = playlist.contains(entry);
        }

        final LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(Ui.dp(this, 14), Ui.dp(this, 8),
                Ui.dp(this, 14), Ui.dp(this, 8));
        final EditText query = new EditText(this);
        query.setSingleLine(true);
        query.setHint(tr("Search within collection", "ابحث داخل القائمة"));
        content.addView(query, new LinearLayout.LayoutParams(-1, Ui.dp(this, 52)));

        final android.widget.ListView visibleList = new android.widget.ListView(this);
        visibleList.setChoiceMode(android.widget.ListView.CHOICE_MODE_MULTIPLE);
        final android.widget.ArrayAdapter<String> adapter =
                new android.widget.ArrayAdapter<>(this,
                        android.R.layout.simple_list_item_multiple_choice,
                        new ArrayList<>());
        visibleList.setAdapter(adapter);
        final LinearLayout.LayoutParams listParams = new LinearLayout.LayoutParams(
                -1, 0, 1f);
        content.addView(visibleList, listParams);

        final List<Integer> visibleIndices = new ArrayList<>();
        final Runnable refreshVisible = () -> {
            visibleIndices.clear();
            visibleIndices.addAll(PlaylistTools.matches(titles, query.getText().toString()));
            adapter.clear();
            for (int index : visibleIndices) adapter.add(labels[index]);
            adapter.notifyDataSetChanged();
            for (int i = 0; i < visibleIndices.size(); i++) {
                visibleList.setItemChecked(i, checked[visibleIndices.get(i)]);
            }
        };
        visibleList.setOnItemClickListener((parent, view, position, id) -> {
            if (position < visibleIndices.size()) {
                checked[visibleIndices.get(position)] = visibleList.isItemChecked(position);
            }
        });
        query.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start,
                                                    int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start,
                                                int before, int count) {
                refreshVisible.run();
            }
            @Override public void afterTextChanged(android.text.Editable value) {}
        });
        refreshVisible.run();

        final android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(this)
                .setTitle(tr("Choose items", "اختر العناصر"))
                .setView(content)
                .setPositiveButton(tr("Apply", "تطبيق"), (d, which) -> {
                    playlist.clear();
                    for (int i = 0; i < collectionAll.size(); i++) {
                        if (checked[i]) playlist.add(collectionAll.get(i));
                    }
                    renderCollectionOptions();
                })
                .setNegativeButton(tr("Cancel", "إلغاء"), null)
                .setNeutralButton(tr("Select shown", "تحديد الظاهر"), null)
                .create();
        dialog.setOnShowListener(ignored -> {
            dialog.getWindow().setSoftInputMode(
                    android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
            final android.view.WindowManager.LayoutParams size = dialog.getWindow().getAttributes();
            size.height = android.view.WindowManager.LayoutParams.MATCH_PARENT;
            dialog.getWindow().setAttributes(size);
            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v -> {
                final boolean select = !PlaylistTools.allSelected(checked, visibleIndices);
                PlaylistTools.selectVisible(checked, visibleIndices, select);
                refreshVisible.run();
                dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setText(
                        select ? tr("Clear shown", "إلغاء تحديد الظاهر")
                                : tr("Select shown", "تحديد الظاهر"));
            });
        });
        dialog.show();
    }

    private void showMegaFile(final MegaPublicFile.Info file) {
        options.clear();
        playlist.clear();
        audioTracks.clear();
        audioAdapter.clear();
        audioSpinner.setVisibility(View.GONE);
        preview.setVisibility(View.GONE);
        videoTitle = file.title;
        currentArtist = "";
        currentCover = "";
        status.setText(tr("MEGA public video", "فيديو MEGA عام")
                + "\n" + file.name + size(file.size)
                + "\n" + tr("Tap the file below to download and verify it.",
                        "اضغط الملف أدناه لتنزيله والتحقق من سلامته."));
        options.add(new Option(file.extension.toUpperCase(java.util.Locale.ROOT),
                tr("Encrypted transfer · decrypt and verify on device",
                        "تنزيل مشفر · فك التشفير والتحقق على الجهاز"),
                DownloadService.Spec.mega(), null, null,
                file.extension, file.mime, null, false));
        formatAdapter.notifyDataSetChanged();
    }

    private void showPublicVideos(final PublicVideoLinks.Result result) {
        options.clear();
        playlist.clear();
        audioTracks.clear();
        audioAdapter.clear();
        audioSpinner.setVisibility(View.GONE);
        preview.setVisibility(View.GONE);
        videoTitle = Streams.sanitize(result.title);
        currentArtist = "";
        currentCover = "";
        status.setText(tr("Public video link", "رابط فيديو عام") + "\n"
                + videoTitle + "\n"
                + tr("Choose a video format below to download.",
                        "اختر صيغة الفيديو أدناه لبدء التنزيل."));
        for (int i = 0; i < result.videos.size(); i++) {
            final PublicVideoLinks.Video video = result.videos.get(i);
            final String label = video.label + (result.videos.size() > 1
                    ? " · " + (i + 1) : "");
            options.add(new Option(label,
                    tr("Direct public video · tap to download",
                            "فيديو عام مباشر · اضغط للتنزيل"),
                    DownloadService.Spec.direct(i, label), video.url, null,
                    video.extension, video.mime, null, false));
        }
        formatAdapter.notifyDataSetChanged();
    }

    private void showPornhubVideo(final Pornhub.Video video) {
        resetFetch();
        pageUrl = video.pageUrl;
        videoTitle = video.title;
        status.setText(tr("Pornhub public video", "فيديو عام من Pornhub")
                + "\n" + videoTitle + "\n" + video.qualities.size()
                + tr(" quality option(s) · choose below", " خيار جودة · اختر أدناه"));
        for (Pornhub.Quality q : video.qualities) {
            // Keep only the stable selection in the preview and queue.
            options.add(new Option(q.label, q.progressive
                    ? tr("Progressive MP4", "ملف MP4 مباشر")
                    : tr("HLS conversion", "تحويل HLS"),
                    DownloadService.Spec.muxed(q.height, q.label),
                    q.queueUrl(pageUrl), null, "mp4", "video/mp4", null, false));
        }
        formatAdapter.notifyDataSetChanged();
    }

    private void showTwitterPost(final TwitterVideo.Post post) {
        resetFetch();
        pageUrl = post.canonicalUrl;
        videoTitle = Streams.sanitize(post.title);
        currentArtist = post.author;
        status.setText(tr("X / Twitter public video", "فيديو عام من إكس / تويتر")
                + "\n" + post.title
                + (post.author.isEmpty() ? "" : "\n" + post.author)
                + "\n" + post.videos.size()
                + tr(" video(s) available · choose one below",
                        " فيديو متاح · اختر الفيديو أدناه"));
        if (!post.videos.isEmpty()) loadThumbnail(post.videos.get(0).thumbnail);
        for (int i = 0; i < post.videos.size(); i++) {
            final TwitterVideo.Video video = post.videos.get(i);
            final List<TwitterVideo.Video> variants = TwitterVideo.qualityOptions(video);
            for (TwitterVideo.Video variant : variants) {
                final String label = tr("Video ", "فيديو ") + (i + 1)
                        + (variants.size() > 1 ? " · " + variant.label() : "");
                final String detail = variant.label()
                        + (TwitterVideo.isHlsUrl(variant.url)
                        ? tr(" · HLS conversion", " · تحويل HLS") : "")
                        + tr(" · public post", " · منشور عام");
                final Option option = new Option(label, detail,
                        DownloadService.Spec.muxed(variant.height, label),
                        variant.url, null, "mp4", "video/mp4", null, false);
                options.add(option);
                twitterClips.put(option, i);
                twitterQuality.put(option, TwitterVideo.qualityToken(variant));
            }
        }
        formatAdapter.notifyDataSetChanged();
    }

    private void showMedia(final StreamInfo info, final String source) {
        showMedia(info, source, "", "", "");
    }

    private void showMedia(final StreamInfo info, final String source, final String titleOverride,
                           final String artistOverride, final String coverOverride) {
        options.clear();
        playlist.clear();
        audioTracks.clear();
        audioAdapter.clear();
        final String sourceTitle = titleOverride == null || titleOverride.trim().isEmpty()
                ? info.getName() : titleOverride;
        videoTitle = Streams.sanitize(sourceTitle);
        currentArtist = artistOverride == null || artistOverride.trim().isEmpty()
                ? (info.getUploaderName() == null ? "" : info.getUploaderName()) : artistOverride;
        currentCover = coverOverride == null || coverOverride.trim().isEmpty()
                ? firstThumbnail(info) : coverOverride;
        loadThumbnail(currentCover);

        audioTracks.addAll(Streams.mergeAudio(info));
        for (final AudioStream a : audioTracks) audioAdapter.add(Streams.trackLabel(a));
        audioAdapter.notifyDataSetChanged();
        audioSpinner.setVisibility(audioTracks.isEmpty() ? View.GONE : View.VISIBLE);
        if (!audioTracks.isEmpty()) audioSpinner.setSelection(0);

        final String hlsUrl = info.getHlsUrl();
        if (hlsUrl != null && !hlsUrl.trim().isEmpty()) {
            options.add(new Option("HLS · Auto quality",
                    tr("Public VOD · download and remux",
                            "بث عام مسجل · تنزيل وتجميع"),
                    DownloadService.Spec.hls(), hlsUrl, null,
                    "m3u8", "application/vnd.apple.mpegurl", null, false));
        }

        final long duration = info.getDuration();
        final StringBuilder header = new StringBuilder(source).append("\n")
                .append(sourceTitle);
        if (!currentArtist.isEmpty()) header.append("\n").append(currentArtist);
        if (duration > 0) header.append("\n").append(formatDuration(duration));
        status.setText(header.toString());

        final List<AudioStream> allAudio = Streams.allAudio(info);
        if (!allAudio.isEmpty()) {
            final AudioStream best = allAudio.get(0);
            for (final int bitrate : new int[]{320, 192, 128}) {
                options.add(new Option("MP3 " + bitrate,
                        "metadata + cover art · Music/YTDL",
                        null, best.getContent(), null, "mp3", "audio/mpeg", null, true, bitrate));
            }
        }

        final long mergeAudioBytes = audioTracks.isEmpty() ? -1 : Streams.sizeOf(audioTracks.get(0));
        if (!audioTracks.isEmpty()) {
            for (final VideoStream v : Streams.videoOnly(info)) {
                final long vb = Streams.sizeOf(v);
                final long combined = vb < 0 || mergeAudioBytes < 0 ? -1 : vb + mergeAudioBytes;
                options.add(new Option(v.getResolution(),
                        Streams.formatName(v.getFormat()) + " · merge with audio" + size(combined),
                        DownloadService.Spec.merge(Streams.heightOf(v.getResolution()), null, v.getResolution()),
                        v.getContent(), null, "mp4", "video/mp4", null, false));
            }
        }
        for (final VideoStream v : Streams.muxed(info)) {
            options.add(new Option(v.getResolution(),
                    Streams.formatName(v.getFormat()) + " · direct" + size(Streams.sizeOf(v)),
                    DownloadService.Spec.muxed(Streams.heightOf(v.getResolution()), v.getResolution()),
                    v.getContent(), null, Streams.suffix(v.getFormat(), "mp4"), "video/mp4", null, false));
        }
        for (final AudioStream a : allAudio) {
            options.add(new Option("Audio", Streams.trackLabel(a) + " · "
                    + Streams.formatName(a.getFormat()) + size(Streams.sizeOf(a)),
                    DownloadService.Spec.audio(a.getAudioTrackId(), "Audio"),
                    a.getContent(), null, Streams.suffix(a.getFormat(), "m4a"),
                    a.getFormat() == null ? "audio/*" : a.getFormat().getMimeType(), null, false));
        }
        for (final SubtitlesStream sub : Streams.subtitles(info)) {
            options.add(new Option("Subtitles", Streams.subtitleLabel(sub) + " · "
                    + Streams.formatName(sub.getFormat()),
                    DownloadService.Spec.subtitle(sub.getLanguageTag(), "Subtitles " + sub.getLanguageTag()),
                    sub.getContent(), null, sub.getLanguageTag() + "."
                    + Streams.suffix(sub.getFormat(), "ttml"),
                    sub.getFormat() == null ? "text/plain" : sub.getFormat().getMimeType(), null, false));
        }
        if (options.isEmpty()) status.append("\nNo directly downloadable streams found.");
        prioritizeQualityOptions(false);
        formatAdapter.notifyDataSetChanged();
    }

    private void prioritizeQualityOptions(boolean collection) {
        final int start = collection ? 1 : 0;
        if (options.size() <= start) return;
        // Stable sort: keep other formats in their original relative order and
        // preserve the collection's choose-items action at the top.
        options.subList(start, options.size()).sort((a, b) -> {
            final int ap = a.mp3
                    ? NovaPreferences.formatPriority(this, DownloadService.Kind.MP3, 0, a.mp3Kbps)
                    : a.spec == null ? 1
                    : NovaPreferences.formatPriority(this, a.spec.kind, a.spec.height, 0);
            final int bp = b.mp3
                    ? NovaPreferences.formatPriority(this, DownloadService.Kind.MP3, 0, b.mp3Kbps)
                    : b.spec == null ? 1
                    : NovaPreferences.formatPriority(this, b.spec.kind, b.spec.height, 0);
            return Integer.compare(ap, bp);
        });
    }

    private static String firstThumbnail(final StreamInfo info) {
        try {
            if (info.getThumbnails() != null && !info.getThumbnails().isEmpty()) {
                return info.getThumbnails().get(0).getUrl();
            }
        } catch (final Exception ignored) {}
        return "";
    }

    private void loadThumbnail(final String url) {
        if (url == null || url.isEmpty()) {
            preview.setVisibility(View.GONE);
            return;
        }
        executor.execute(() -> {
            try (Response response = Net.HTTP.newCall(new Request.Builder()
                    .url(url).header("User-Agent", Net.USER_AGENT).build()).execute()) {
                if (!response.isSuccessful() || response.body() == null) return;
                try (InputStream in = response.body().byteStream()) {
                    final Bitmap bitmap = BitmapFactory.decodeStream(in);
                    if (bitmap != null) main.post(() -> {
                        preview.setImageBitmap(bitmap);
                        preview.setVisibility(View.VISIBLE);
                    });
                }
            } catch (final Exception ignored) {}
        });
    }

    private void trimThumbnailCache() {
        executor.execute(() -> {
            final File[] files = getCacheDir().listFiles(
                    file -> file.getName().startsWith("thumb-"));
            if (files == null || files.length == 0) return;
            java.util.Arrays.sort(files,
                    (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            final long cutoff = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000;
            for (int i = 0; i < files.length; i++) {
                if (i >= 100 || files[i].lastModified() < cutoff) files[i].delete();
            }
        });
    }

    private void loadThumbnailInto(final String url, final ImageView target) {
        if (url == null || url.isEmpty() || target == null) return;
        target.setTag(url);
        final Bitmap memory = THUMB_CACHE.get(url);
        if (memory != null) {
            target.setImageBitmap(memory);
            return;
        }
        executor.execute(() -> {
            final File cached = new File(getCacheDir(), "thumb-" + Integer.toHexString(url.hashCode()));
            try {
                Bitmap bitmap = null;
                if (cached.exists() && cached.length() > 0) {
                    try (InputStream in = new FileInputStream(cached)) {
                        bitmap = BitmapFactory.decodeStream(in);
                    }
                }
                if (bitmap == null) {
                    try (Response response = Net.HTTP.newCall(new Request.Builder()
                            .url(url).header("User-Agent", Net.USER_AGENT).build()).execute()) {
                        if (!response.isSuccessful() || response.body() == null) return;
                        final byte[] bytes = response.body().bytes();
                        bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                        if (bitmap != null) {
                            try (FileOutputStream out = new FileOutputStream(cached)) {
                                out.write(bytes);
                            }
                        }
                    }
                }
                if (bitmap != null) {
                    THUMB_CACHE.put(url, bitmap);
                    final Bitmap ready = bitmap;
                    main.post(() -> {
                        if (url.equals(target.getTag())) target.setImageBitmap(ready);
                    });
                }
            } catch (final Exception ignored) {}
        });
    }

    private void activate(final Option option) {
        if (option.loadMore) {
            loadMoreSearch();
            return;
        }
        if (option.selectCollection) {
            showCollectionPicker();
            return;
        }
        if (option.navigateUrl != null) {
            urlInput.setText(option.navigateUrl);
            fetch(option.navigateUrl);
            return;
        }
        if (option.mp3) {
            enqueueMp3(option);
            return;
        }
        enqueue(option);
    }

    private void enqueueMp3(final Option option) {
        final DownloadService.Spec spec = DownloadService.Spec.mp3(option.mp3Kbps);
        if (!playlist.isEmpty()) {
            int added = 0;
            for (final Entry entry : playlist) {
                final DownloadService.Task task = new DownloadService.Task(
                        entry.url, entry.title, spec).metadata(entry.artist, entry.coverUrl);
                if (DownloadService.enqueue(this, task)) added++;
            }
            Toast.makeText(this, added == 0 ? "All MP3s are already in queue"
                    : "Queued " + added + " MP3" + (added == 1 ? "" : "s"),
                    Toast.LENGTH_SHORT).show();
            refreshQueue();
            selectTab(false);
            return;
        }

        final DownloadService.Task task = new DownloadService.Task(
                pageUrl, videoTitle, spec).metadata(currentArtist, currentCover);
        task.preResolve(option.videoUrl, null, "mp3", "audio/mpeg");
        final boolean added = DownloadService.enqueue(this, task);
        Toast.makeText(this, added ? "MP3 queued" : "MP3 already in queue",
                Toast.LENGTH_SHORT).show();
        refreshQueue();
        selectTab(false);
    }

    private void enqueue(final Option option) {
        if (!playlist.isEmpty()) {
            int added = 0;
            for (final Entry entry : playlist) {
                if (DownloadService.enqueue(this,
                        new DownloadService.Task(entry.url, entry.title, option.spec))) {
                    added++;
                }
            }
            Toast.makeText(this, added == 0 ? "All items are already in queue"
                    : "Queued " + added + (added < playlist.size()
                    ? " · skipped " + (playlist.size() - added) + " duplicates" : ""),
                    Toast.LENGTH_SHORT).show();
            refreshQueue();
            selectTab(false);
            return;
        }
        String audioUrl = option.audioUrl;
        DownloadService.Spec spec = option.spec;
        if (spec != null && spec.kind == DownloadService.Kind.MERGE) {
            final int selected = audioSpinner.getSelectedItemPosition();
            if (selected < 0 || selected >= audioTracks.size()) {
                status.setText("Pick an audio track first.");
                return;
            }
            final AudioStream track = audioTracks.get(selected);
            audioUrl = track.getContent();
            spec = DownloadService.Spec.merge(spec.height, track.getAudioTrackId(), spec.label);
        }
        final Integer clip = twitterClips.get(option);
        final String chosenQuality = clip == null ? null : twitterQuality.get(option);
        final boolean publicViewkey = Pornhub.isPornhubUrl(pageUrl);
        final String taskUrl = publicViewkey ? option.videoUrl : clip == null ? pageUrl
                : TwitterVideo.pageUrlFor(pageUrl, clip, chosenQuality);
        final String taskTitle = clip == null ? videoTitle
                : Streams.sanitize(videoTitle + " - Video " + (clip + 1));
        final DownloadService.Task task = new DownloadService.Task(taskUrl, taskTitle, spec);
        if (!publicViewkey) {
            task.preResolve(option.videoUrl, audioUrl, option.extension, option.mimeType);
        }
        final boolean added = DownloadService.enqueue(this, task);
        Toast.makeText(this, added ? "Queued" : "Already in queue",
                Toast.LENGTH_SHORT).show();
        refreshQueue();
        selectTab(false);
    }

    private final class FormatAdapter extends BaseAdapter {
        @Override public int getCount() { return options.size(); }
        @Override public Object getItem(final int p) { return options.get(p); }
        @Override public long getItemId(final int p) { return p; }
        @Override public View getView(final int position, final View convertView, final ViewGroup parent) {
            final Option option = options.get(position);
            final LinearLayout card = new LinearLayout(MainActivity.this);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setBackground(Ui.pressable(MainActivity.this,
                    Ui.SURFACE, Ui.SURFACE_RAISED, 20));
            card.setPadding(Ui.dp(MainActivity.this, 13), Ui.dp(MainActivity.this, 13),
                    Ui.dp(MainActivity.this, 13), Ui.dp(MainActivity.this, 13));
            card.setMinimumHeight(Ui.dp(MainActivity.this, 82));
            if (option.thumbnailUrl != null && !option.thumbnailUrl.isEmpty()) {
                final ImageView thumb = new ImageView(MainActivity.this);
                thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
                thumb.setBackground(Ui.box(MainActivity.this, Ui.SURFACE_RAISED, Ui.LINE, 13));
                thumb.setClipToOutline(true);
                final LinearLayout.LayoutParams thumbParams = new LinearLayout.LayoutParams(
                        Ui.dp(MainActivity.this, 96), Ui.dp(MainActivity.this, 62));
                thumbParams.rightMargin = Ui.dp(MainActivity.this, 13);
                card.addView(thumb, thumbParams);
                loadThumbnailInto(option.thumbnailUrl, thumb);
            } else {
                final TextView icon = Ui.headline(MainActivity.this, 23);
                icon.setText("↓");
                icon.setTextColor(Ui.ACCENT);
                icon.setGravity(Gravity.CENTER);
                icon.setBackground(Ui.box(MainActivity.this, Ui.ACCENT_SOFT,
                        Color.TRANSPARENT, 13));
                final LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(
                        Ui.dp(MainActivity.this, 48), Ui.dp(MainActivity.this, 48));
                iconParams.rightMargin = Ui.dp(MainActivity.this, 13);
                card.addView(icon, iconParams);
            }
            final LinearLayout info = new LinearLayout(MainActivity.this);
            info.setOrientation(LinearLayout.VERTICAL);
            final TextView title = Ui.headline(MainActivity.this, 14);
            title.setText(option.primary);
            title.setMaxLines(2);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            info.addView(title);
            final TextView subtitle = Ui.sans(MainActivity.this, 12, Ui.MUTED);
            subtitle.setText(option.detail);
            subtitle.setMaxLines(2);
            subtitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
            final LinearLayout.LayoutParams subtitleParams = new LinearLayout.LayoutParams(-1, -2);
            subtitleParams.topMargin = Ui.dp(MainActivity.this, 5);
            info.addView(subtitle, subtitleParams);
            card.addView(info, new LinearLayout.LayoutParams(0, -2, 1f));
            final TextView arrow = Ui.headline(MainActivity.this, 20);
            arrow.setText("›");
            arrow.setTextColor(Ui.ACCENT);
            arrow.setGravity(Gravity.CENTER);
            card.addView(arrow, new LinearLayout.LayoutParams(
                    Ui.dp(MainActivity.this, 30), Ui.dp(MainActivity.this, 48)));
            final LinearLayout wrap = new LinearLayout(MainActivity.this);
            wrap.setPadding(0, 0, 0, Ui.dp(MainActivity.this, 10));
            wrap.addView(card, new LinearLayout.LayoutParams(-1, -2));
            return wrap;
        }
    }

    private final class QueueAdapter extends BaseAdapter {
        @Override public int getCount() { return Math.max(1, queueSnapshot.size()); }
        @Override public Object getItem(final int p) {
            return p < queueSnapshot.size() ? queueSnapshot.get(p) : null;
        }
        @Override public long getItemId(final int p) { return p; }
        @Override public View getView(final int position, final View convertView, final ViewGroup parent) {
            if (queueSnapshot.isEmpty()) {
                final boolean filtered = noFilterMatches;
                final LinearLayout empty = Ui.section(MainActivity.this,
                        filtered ? tr("Filters", "الفلاتر") : tr("Transfers", "التنزيلات"),
                        filtered ? tr("No matching downloads", "لا توجد تنزيلات مطابقة")
                                : tr("No downloads yet", "لا توجد تنزيلات بعد"), null);
                int edge = Ui.dp(MainActivity.this, 18);
                empty.setPadding(edge, edge, edge, edge);
                empty.setBackground(Ui.box(MainActivity.this, Ui.SURFACE, Ui.LINE, 20));
                Button next = Ui.button(MainActivity.this, filtered
                        ? tr("Show all downloads", "عرض كل التنزيلات")
                        : tr("Explore media", "استكشف الوسائط"), true);
                next.setOnClickListener(v -> {
                    if (filtered) {
                        queueFilterSpinner.setSelection(0);
                        refreshQueue();
                    } else selectTab(true);
                });
                LinearLayout.LayoutParams button = new LinearLayout.LayoutParams(-1, -2);
                button.topMargin = Ui.dp(MainActivity.this, 14);
                empty.addView(next, button);
                LinearLayout wrap = new LinearLayout(MainActivity.this);
                wrap.setPadding(edge, Ui.dp(MainActivity.this, 8), edge, 0);
                wrap.addView(empty, new LinearLayout.LayoutParams(-1, -2));
                return wrap;
            }
            final DownloadService.Task task = queueSnapshot.get(position);
            final LinearLayout card = new LinearLayout(MainActivity.this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(Ui.box(MainActivity.this, Ui.SURFACE, Ui.LINE, 20));
            card.setPadding(Ui.dp(MainActivity.this, 16), Ui.dp(MainActivity.this, 15),
                    Ui.dp(MainActivity.this, 16), Ui.dp(MainActivity.this, 15));

            final LinearLayout top = new LinearLayout(MainActivity.this);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);
            final TextView title = Ui.headline(MainActivity.this, 15);
            title.setText(task.title == null ? "Untitled download" : task.title);
            title.setMaxLines(2);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            top.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));

            final TextView state = Ui.chip(MainActivity.this,
                    task.state.label, stateColor(task.state));
            final LinearLayout.LayoutParams stateParams = new LinearLayout.LayoutParams(-2, -2);
            stateParams.setMarginStart(Ui.dp(MainActivity.this, 8));
            top.addView(state, stateParams);
            card.addView(top);

            final TextView meta = Ui.sans(MainActivity.this, 12, Ui.MUTED);
            meta.setText(metaLine(task));
            meta.setMaxLines(task.error != null || task.recoveryDetail() != null ? 4 : 3);
            final LinearLayout.LayoutParams metaParams = new LinearLayout.LayoutParams(-1, -2);
            metaParams.topMargin = Ui.dp(MainActivity.this, 8);
            metaParams.bottomMargin = Ui.dp(MainActivity.this, 12);
            card.addView(meta, metaParams);

            if (!task.state.finished()) card.addView(progressRule(task));
            if (!task.state.finished()) card.addView(controls(task));
            else if (task.state == DownloadService.State.FAILED) card.addView(retryControls(task));
            else if (task.state == DownloadService.State.DONE && task.outputUri != null) {
                card.addView(doneControls(task));
            }

            final LinearLayout wrap = new LinearLayout(MainActivity.this);
            int edge = Ui.dp(MainActivity.this, 18);
            wrap.setPadding(edge, 0, edge, Ui.dp(MainActivity.this, 10));
            wrap.addView(card, new LinearLayout.LayoutParams(-1, -2));
            return wrap;
        }
    }

    private View progressRule(final DownloadService.Task task) {
        final int percent = Math.max(0, Math.min(100,
                task.displayedPercent()));
        final android.widget.ProgressBar bar =
                new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgress(percent);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(stateColor(task.state)));
        bar.setProgressBackgroundTintList(
                android.content.res.ColorStateList.valueOf(Ui.LINE));
        bar.setContentDescription(tr(percent + "% completed", "تم تنزيل " + percent + "٪"));
        final LinearLayout wrap = new LinearLayout(this);
        wrap.setGravity(Gravity.CENTER_VERTICAL);
        wrap.addView(bar, new LinearLayout.LayoutParams(0, Ui.dp(this, 8), 1f));
        final TextView amount = Ui.mono(this, 12, stateColor(task.state));
        amount.setText(percent + "%");
        amount.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams label = new LinearLayout.LayoutParams(-2, -2);
        label.setMarginStart(Ui.dp(this, 12));
        wrap.addView(amount, label);
        return wrap;
    }

    private View controls(final DownloadService.Task task) {
        final LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, Ui.dp(this, 12), 0, 0);
        final boolean paused = task.state == DownloadService.State.PAUSED;
        row.addView(smallButton(this, paused ? tr("Resume", "استئناف") : tr("Pause", "إيقاف"), Ui.ACCENT, v -> {
            if (paused) DownloadService.resume(this, task);
            else DownloadService.pause(this, task);
            refreshQueue();
        }));
        row.addView(smallButton(this, tr("Cancel", "إلغاء"), Ui.ERR, v -> {
            DownloadService.cancel(this, task); refreshQueue();
        }));
        if (task.state == DownloadService.State.QUEUED || paused) {
            row.addView(smallButton(this, tr("Top", "إلى البداية"), Ui.MUTED, v -> {
                DownloadService.moveToTop(this, task); refreshQueue();
            }));
            row.addView(smallButton(this, tr("Up", "لأعلى"), Ui.MUTED, v -> {
                DownloadService.moveUp(this, task); refreshQueue();
            }));
            row.addView(smallButton(this, tr("Down", "لأسفل"), Ui.MUTED, v -> {
                DownloadService.moveDown(this, task); refreshQueue();
            }));
        }
        return Ui.fileActions(row);
    }

    private View retryControls(final DownloadService.Task task) {
        final LinearLayout row = new LinearLayout(this);
        row.setPadding(0, Ui.dp(this, 12), 0, 0);
        row.addView(smallButton(this, tr("Retry download", "إعادة التنزيل"), Ui.ACCENT, v -> {
            DownloadService.retry(this, task); refreshQueue();
        }));
        return Ui.fileActions(row);
    }

    private View doneControls(final DownloadService.Task task) {
        final LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, Ui.dp(this, 12), 0, 0);
        row.addView(smallButton(this, tr("Open", "فتح"), Ui.OK, v -> openSaved(task)));
        row.addView(smallButton(this, tr("Share file", "مشاركة"), Ui.ACCENT, v -> shareSaved(task)));
        if (task.pageUrl != null && !task.pageUrl.startsWith("local-import://")) {
            row.addView(smallButton(this, tr("Copy link", "نسخ الرابط"), Ui.MUTED, v -> copySourceLink(task)));
            row.addView(smallButton(this, tr("Share source", "مشاركة المصدر"), Ui.MUTED, v -> shareSourceLink(task)));
        }
        return Ui.fileActions(row);
    }

    private void openSaved(final DownloadService.Task task) {
        try {
            final android.net.Uri uri = android.net.Uri.parse(task.outputUri);
            final Intent intent = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, task.mimeType)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(intent);
        } catch (final Exception e) {
            Toast.makeText(this, "No app can open this file", Toast.LENGTH_SHORT).show();
        }
    }

    private void shareSaved(final DownloadService.Task task) {
        try {
            final android.net.Uri uri = android.net.Uri.parse(task.outputUri);
            final Intent intent = new Intent(Intent.ACTION_SEND)
                    .setType(task.mimeType)
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(intent, "Share file"));
        } catch (final Exception e) {
            Toast.makeText(this, "Couldn't share this file", Toast.LENGTH_SHORT).show();
        }
    }

    private void copySourceLink(final DownloadService.Task task) {
        final android.content.ClipboardManager clipboard =
                getSystemService(android.content.ClipboardManager.class);
        if (clipboard == null) {
            Toast.makeText(this, "Clipboard unavailable", Toast.LENGTH_SHORT).show();
            return;
        }
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText(
                "Source link", task.pageUrl));
        Toast.makeText(this, "Source link copied", Toast.LENGTH_SHORT).show();
    }

    private void shareSourceLink(final DownloadService.Task task) {
        try {
            final Intent intent = new Intent(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, task.pageUrl);
            startActivity(Intent.createChooser(intent, "Share source link"));
        } catch (final Exception e) {
            Toast.makeText(this, "Couldn't share source link", Toast.LENGTH_SHORT).show();
        }
    }

    private View smallButton(final Context c, final String text, final int color,
                             final View.OnClickListener click) {
        final TextView b = Ui.mono(c, 12, color);
        b.setText(text);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(Ui.dp(c, 48));
        b.setMinWidth(Ui.dp(c, 48));
        b.setPadding(Ui.dp(c, 14), Ui.dp(c, 9), Ui.dp(c, 14), Ui.dp(c, 9));
        b.setBackground(Ui.pressable(c, Ui.SURFACE_RAISED, Ui.ACCENT_SOFT, 14));
        b.setClickable(true);
        b.setFocusable(true);
        b.setOnClickListener(click);
        final LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                -2, Ui.dp(c, 48));
        p.rightMargin = Ui.dp(c, 8);
        b.setLayoutParams(p);
        return b;
    }

    private final Runnable queuePoll = new Runnable() {
        @Override public void run() {
            refreshQueue();
            main.postDelayed(this, 500);
        }
    };

    private void refreshQueue() {
        final List<DownloadService.Task> all = DownloadService.snapshot();
        int pausedCount = 0;
        int remaining = 0;
        int active = 0;
        int waiting = 0;
        int failed = 0;
        int saved = 0;
        for (final DownloadService.Task task : all) {
            if (task.state == DownloadService.State.PAUSED) pausedCount++;
            if (!task.state.finished()) remaining++;
            if (task.state.active()) {
                active++;
            } else if (task.state == DownloadService.State.QUEUED
                    || task.state == DownloadService.State.PAUSED) {
                waiting++;
            } else if (task.state == DownloadService.State.FAILED) {
                failed++;
            } else if (task.state == DownloadService.State.DONE) {
                saved++;
            }
        }

        if (queueActions != null && queueUtilities != null) {
            boolean armed = DownloadService.isPauseAfterCurrentPending();
            boolean hasNext = waiting > pausedCount || armed;
            queueActions.setVisibility(remaining > 0 ? View.VISIBLE : View.GONE);
            pauseAll.setVisibility(remaining > pausedCount ? View.VISIBLE : View.GONE);
            resumeAll.setVisibility(pausedCount > 0 ? View.VISIBLE : View.GONE);
            queueUtilities.setVisibility(hasNext || failed > 0 ? View.VISIBLE : View.GONE);
            pauseAfterCurrent.setVisibility(hasNext ? View.VISIBLE : View.GONE);
            pauseAfterCurrent.setText(armed ? tr("Cancel auto-pause", "إلغاء الإيقاف التلقائي")
                    : tr("Pause next", "إيقاف التالي"));
            retryFailed.setVisibility(failed > 0 ? View.VISIBLE : View.GONE);
        }
        if (queueSummary != null) {
            final boolean waitingForInternet = waiting > 0
                    && !DownloadService.isInternetConnectedForUi(this);
            final boolean waitingForWifi = !waitingForInternet
                    && DownloadService.wifiOnly(this) && waiting > 0
                    && !DownloadService.isWifiConnectedForUi(this);
            queueSummary.setText((DownloadService.requiresForegroundResume(this)
                    ? tr("Android paused background downloads. Choose Resume to continue. · ",
                            "أوقف Android التنزيلات بالخلفية. اختر استئناف للمتابعة. · ")
                    : "")
                    + (waitingForInternet
                    ? NovaPreferences.text(this, "Waiting for internet · " ,
                            "بانتظار الإنترنت · ")
                    : waitingForWifi
                    ? NovaPreferences.text(this, "Waiting for Wi-Fi · ",
                            "بانتظار واي فاي · ") : "")
                    + (DownloadService.isPauseAfterCurrentPending()
                    ? tr("Auto-pause on · ", "الإيقاف التلقائي مفعّل · ") : "")
                    + (remaining == 0 && failed == 0
                    ? tr(saved + " saved", saved + " محفوظ")
                    : tr(active + " active · " + waiting + " waiting · " + failed + " failed · " + saved + " saved",
                            active + " نشط · " + waiting + " بانتظار التنزيل · " + failed + " فشل · " + saved + " محفوظ")));
        }

        final int filter = queueFilterSpinner == null ? 0
                : queueFilterSpinner.getSelectedItemPosition();
        final List<DownloadService.Task> visible = new ArrayList<>();
        for (final DownloadService.Task task : all) {
            if (matchesQueueFilter(task, filter)) visible.add(task);
        }

        final int sort = queueSortSpinner == null ? 0 : queueSortSpinner.getSelectedItemPosition();
        if (sort == 1) {
            visible.sort((a, b) -> Long.compare(b.id, a.id));
        } else if (sort == 2) {
            visible.sort((a, b) -> Long.compare(a.id, b.id));
        } else if (sort == 3) {
            visible.sort((a, b) -> Integer.compare(b.percent(), a.percent()));
        }

        queueSnapshot = visible;
        noFilterMatches = !all.isEmpty() && visible.isEmpty();
        if (queueFooter != null) {
            // Clearing is global. Never offer it while a filter hides other entries.
            queueFooter.setVisibility(all.size() > remaining && filter == 0 ? View.VISIBLE : View.GONE);
            queueSummary.setVisibility(all.isEmpty() ? View.GONE : View.VISIBLE);
            if (all.isEmpty() && filter > 0) queueFilterSpinner.setSelection(0);
            filtersToggle.setVisibility(all.isEmpty() ? View.GONE : View.VISIBLE);
            if (all.isEmpty() && queueFilters.getVisibility() == View.VISIBLE) {
                queueFilters.setVisibility(View.GONE);
                filtersToggle.setText(tr("Filter & sort  +", "تصفية وترتيب  +"));
            }
        }
        if (queueTabLabel != null) {
            final String title = tr("Transfers", "التنزيلات");
            queueTabLabel.setText(remaining > 0 ? title + " · " + remaining : title);
        }
        if (queueAdapter != null) queueAdapter.notifyDataSetChanged();
    }

    private static boolean matchesQueueFilter(final DownloadService.Task task, final int filter) {
        if (filter == 0) return true;
        if (filter == 1) return task.state.active();
        if (filter == 2) {
            return task.state == DownloadService.State.QUEUED
                    || task.state == DownloadService.State.PAUSED;
        }
        if (filter == 3) {
            return task.state == DownloadService.State.DONE
                    || task.state == DownloadService.State.CANCELLED;
        }
        return task.state == DownloadService.State.FAILED;
    }

    private static String metaLine(final DownloadService.Task task) {
        final StringBuilder s = new StringBuilder(task.formatLabel());
        if (task.state == DownloadService.State.VIDEO && task.hlsActivity > 0) {
            s.append("\n").append(task.hlsStatus(android.os.SystemClock.elapsedRealtime()));
        } else if (task.state.transferring() && task.total > 0) {
            s.append("  ").append(Ui.bytes(task.done)).append(" / ").append(Ui.bytes(task.total));
            if (task.bytesPerSecond > 0) {
                s.append("  ").append(Ui.bytes(task.bytesPerSecond)).append("/s");
                if (task.done < task.total) {
                    final long eta = (task.total - task.done + task.bytesPerSecond - 1)
                            / task.bytesPerSecond;
                    s.append("  ETA ").append(formatDuration(eta));
                }
            }
        }
        String recovery = task.recoveryDetail();
        if (recovery != null && task.error == null) s.append("\n").append(recovery);
        if (task.error != null) s.append("  ").append(task.error);
        return s.toString();
    }

    private static int stateColor(final DownloadService.State state) {
        if (state == DownloadService.State.DONE) return Ui.OK;
        if (state == DownloadService.State.FAILED) return Ui.ERR;
        if (state.active()) return Ui.ACCENT;
        return Ui.MUTED;
    }

    private static String size(final long bytes) { return bytes < 0 ? "" : " · " + Ui.bytes(bytes); }

    private static String formatDuration(final long seconds) {
        final long h = seconds / 3600;
        final long m = (seconds % 3600) / 60;
        final long s = seconds % 60;
        return h > 0 ? String.format(Locale.US, "%d:%02d:%02d", h, m, s)
                : String.format(Locale.US, "%d:%02d", m, s);
    }

    private static String safeMessage(final Exception e) {
        return e.getMessage() == null || e.getMessage().trim().isEmpty()
                ? e.getClass().getSimpleName() : e.getMessage();
    }

    private static final class Entry {
        final String url;
        final String title;
        final String artist;
        final String coverUrl;

        Entry(final String url, final String title) {
            this(url, title, "", "");
        }

        Entry(final String url, final String title, final String artist, final String coverUrl) {
            this.url = url;
            this.title = title;
            this.artist = artist == null ? "" : artist;
            this.coverUrl = coverUrl == null ? "" : coverUrl;
        }
    }

    private static final class Option {
        final String primary;
        final String detail;
        final DownloadService.Spec spec;
        final String videoUrl;
        final String audioUrl;
        final String extension;
        final String mimeType;
        final String navigateUrl;
        final boolean mp3;
        final int mp3Kbps;
        final String thumbnailUrl;
        final boolean selectCollection;
        final boolean loadMore;

        Option(final String primary, final String detail, final DownloadService.Spec spec,
               final String videoUrl, final String audioUrl, final String extension,
               final String mimeType, final String navigateUrl, final boolean mp3) {
            this(primary, detail, spec, videoUrl, audioUrl, extension, mimeType,
                    navigateUrl, mp3, mp3 ? 192 : 0, "", false, false);
        }

        Option(final String primary, final String detail, final DownloadService.Spec spec,
               final String videoUrl, final String audioUrl, final String extension,
               final String mimeType, final String navigateUrl, final boolean mp3,
               final int mp3Kbps) {
            this(primary, detail, spec, videoUrl, audioUrl, extension, mimeType,
                    navigateUrl, mp3, mp3Kbps, "", false, false);
        }

        Option(final String primary, final String detail, final DownloadService.Spec spec,
               final String videoUrl, final String audioUrl, final String extension,
               final String mimeType, final String navigateUrl, final boolean mp3,
               final int mp3Kbps, final String thumbnailUrl, final boolean selectCollection,
               final boolean loadMore) {
            this.primary = primary;
            this.detail = detail;
            this.spec = spec;
            this.videoUrl = videoUrl;
            this.audioUrl = audioUrl;
            this.extension = extension;
            this.mimeType = mimeType;
            this.navigateUrl = navigateUrl;
            this.mp3 = mp3;
            this.mp3Kbps = mp3Kbps;
            this.thumbnailUrl = thumbnailUrl == null ? "" : thumbnailUrl;
            this.selectCollection = selectCollection;
            this.loadMore = loadMore;
        }

        static Option navigate(final String title, final String detail, final String url,
                               final String thumbnailUrl) {
            return new Option(title, detail, null, null, null, "", "", url,
                    false, 0, thumbnailUrl, false, false);
        }

        static Option chooseCollection(final String title, final String detail) {
            return new Option(title, detail, null, null, null, "", "", null,
                    false, 0, "", true, false);
        }

        static Option loadMore() {
            return new Option("Load more", "Fetch the next result page", null,
                    null, null, "", "", null, false, 0, "", false, true);
        }
    }
}
