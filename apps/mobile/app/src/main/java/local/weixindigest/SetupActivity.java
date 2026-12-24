package local.weixindigest;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.TimePickerDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.TimePicker;
import android.widget.Toast;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

public final class SetupActivity extends Activity {
    private static final int REQ_OPEN_CONFIG = 101;
    private static final int REQ_CAPTURE_MEAL_PHOTO = 102;
    private static final int REQ_PICK_MEAL_IMAGES = 103;
    private static final int REQ_UNKNOWN_APP_SOURCES = 104;
    private static final int REQ_CAPTURE_PHOTO_NOTE = 105;
    private static final int REQ_PICK_PHOTO_NOTE_IMAGES = 106;
    private static final int REQ_PICK_HEALTH_IMAGES = 107;
    private static final int REQ_PICK_AUDIO_IMPORT = 108;
    private static final int REQ_PICK_VOICEPRINT_IMPORT = 109;
    private static final int REQ_PERM_ACTIVITY = 201;
    private static final int REQ_PERM_LOCATION = 202;
    private static final int REQ_PERM_RECORD_AUDIO = 203;
    private static final int REQ_PERM_VISION_BT = 204;
    private boolean pendingVisionBtScanBind = false;

    private static final int MAX_CONFIG_BYTES = 64 * 1024;
    private static final long AUTO_UPDATE_INTERVAL_MS = 6L * 3600L * 1000L;

    private static final int TAB_HOME = 0;
    private static final int TAB_RECORD = 1;
    private static final int TAB_TODO = 2;
    private static final int TAB_SETTINGS = 3;

    private static final String SUBTAB_VOICE = "voice";
    private static final String SUBTAB_PHOTO = "photo";
    private static final String SUBTAB_MEAL = "meal";
    private static final String SUBTAB_HEALTH = "health";

    private static final String SUBSET_MENU = "menu";
    private static final String SUBSET_VOICE = "voice";
    private static final String SUBSET_CAMERA = "camera";
    private static final String SUBSET_SYNC = "sync";
    private static final String SUBSET_PUSH = "push";
    private static final String SUBSET_AI = "ai";
    private static final String SUBSET_SYSTEM = "system";

    private LinearLayout rootShell;
    private LinearLayout topHeaderBar;
    private LinearLayout bottomNavBar;
    private TextView headerPermBadge;
    private ScrollView[] pages;
    private LinearLayout[] navButtons;
    private LinearLayout[] navIconWraps;
    private ImageView[] navIconViews;
    private TextView[] navLabels;
    private int currentTab = TAB_HOME;

    // Home page views
    private LinearLayout updateBanner;
    private TextView updateBannerText;
    private LinearLayout permBanner;
    private LinearLayout reconnectBanner;
    private LinearLayout v1MigrationBanner;
    private LinearLayout errorBanner;
    private TextView errorBannerText;
    private TextView overviewSubtitle;
    private TextView todayMsgMetricVal;
    private TextView todayPhotoMetricVal;
    private TextView todayMealMetricVal;
    private TextView todayTodoMetricVal;
    private TextView overviewMetaText;
    private final Map<String, Switch> sourceSwitches = new LinkedHashMap<String, Switch>();
    private final Map<String, TextView> sourceCounts = new LinkedHashMap<String, TextView>();
    private Switch healthSourceSwitch;
    private TextView healthSourceCountTv;
    private LinearLayout monitoredAppsContainer;
    private LinearLayout feedContainer;

    // Record tab views (日常小计 + 三餐饮食 + 身体状况)
    private final Map<String, TextView> recordSubTabBtns = new LinkedHashMap<String, TextView>();
    private String selectedRecordSubTab = SUBTAB_PHOTO;
    private LinearLayout voiceSubPage;
    private LinearLayout photoNoteSubPage;
    private TextView voiceStatusText;
    private Button voiceToggleBtn;
    private TextView voiceModelStatusText;
    private Button voiceDownloadModelBtn;
    private Switch voiceQuietSwitch;
    private Switch voiceUseCloudSwitch;
    private LinearLayout voiceCloudBox;
    private EditText voiceCloudUrlInput;
    private EditText voiceCloudModelInput;
    private EditText voiceCloudKeyInput;
    private LinearLayout voiceTimelineContainer;
    private AtomicBoolean voiceModelDownloadCancel;
    private MediaPlayer voicePlayer;
    private Button voiceTopicBtn;
    private TextView voiceDayLabel;
    private EditText voiceSearchInput;
    private String selectedVoiceDay = "";
    private String voiceSearchQuery = "";
    private LinearLayout settingsSubTabRow;
    private LinearLayout settingsMenuContainer;
    private LinearLayout settingsDetailBarHolder;
    private LinearLayout settingsVoiceSubPage;
    private LinearLayout settingsCameraSubPage;
    private LinearLayout settingsTopToolsCard;
    private TextView voiceLivePill;
    private TextView voiceTopicTileLabel;
    private VoiceChartView voiceHourlyChart;
    private TextView voiceChartMetaText;
    private int selectedVoiceHour = -1;
    private int voiceVisibleLimit = 40;
    private LinearLayout voiceHourFilterBar;
    private TextView voiceHourFilterText;
    private TextView voiceStatSegments;
    private TextView voiceStatMinutes;
    private TextView voiceStatSpeakers;
    private TextView todoHeroSubText;
    private LinearLayout todoAdvancedBody;
    private TextView todoAdvancedToggleText;
    private EditText homeSearchInput;
    private String homeSearchQuery = "";
    private LinearLayout homeCrossSearchBox;
    private LinearLayout homeInlineQaBox;
    private LinearLayout homeFeedFilterRow;
    private TextView homeDigestText;
    private TextView homeDigestTogglePill;
    private boolean homeDigestExpanded = false;
    private TextView homeFeedTogglePill;
    private boolean homeFeedExpanded = false;
    private String homeFeedFilter = "all";
    private final Map<String, TextView> homeFeedFilterBtns = new LinkedHashMap<String, TextView>();
    private TextView voiceModelBannerSub;
    private TextView voiceModelBannerBadge;
    private Switch voiceSleepSwitch;
    private TextView voicePlaybackPolicyValue;
    private LinearLayout settingsHealthRow;
    private EditText settingsSearchInput;
    private TextView settingsSearchEmptyText;
    private LinearLayout mealSubPage;
    private LinearLayout healthSubPage;

    // Daily note (日常小计) views
    private TextView photoVisionBannerText;
    private final Map<String, TextView> photoCategorySegmentBtns = new LinkedHashMap<String, TextView>();
    private String selectedPhotoCategory = PhotoNoteProcessor.CATEGORY_AUTO;
    private EditText photoNoteInput;
    private final Map<String, TextView> photoDayFilterBtns = new LinkedHashMap<String, TextView>();
    private boolean photoViewToday = true;
    private LinearLayout photoListContainer;

    // Meal page views
    private TextView mealVisionBannerText;
    private final Map<String, TextView> mealTypeSegmentBtns = new LinkedHashMap<String, TextView>();
    private String selectedMealType = EventQueue.MealRecord.MEAL_LUNCH;
    private EditText mealNoteInput;
    private final Map<String, TextView> mealDayFilterBtns = new LinkedHashMap<String, TextView>();
    private boolean mealViewToday = true;
    private LinearLayout mealListContainer;

    // Health page (身体状况) views
    private final Map<String, TextView> healthDayFilterBtns = new LinkedHashMap<String, TextView>();
    private boolean healthViewToday = true;
    private TextView healthSleepValTv;
    private TextView healthSleepSubTv;
    private TextView healthStepsValTv;
    private TextView healthStepsSubTv;
    private TextView healthVitalValTv;
    private TextView healthVitalSubTv;
    private VoiceChartView.SleepStageBarView healthSleepStageBar;
    private TextView healthSleepStageText;
    private Switch healthNotifSwitch;
    private LinearLayout healthListContainer;

    // Todo page views
    private final Map<Integer, TextView> todoLookbackChips = new LinkedHashMap<Integer, TextView>();
    private Button generateTodoBtn;
    private TextView todoGenMetaText;
    private final Map<String, TextView> todoFilterBtns = new LinkedHashMap<String, TextView>();
    private String selectedTodoFilter = "daily";
    private long lastSilentTodoSyncMs = 0L;
    private String selectedTodoStatusFilter = "active";
    private LinearLayout todoStatusFilterBar;
    private TextView todoScopeHeaderText;
    private TextView todoAutoEvolveBanner;
    private boolean expandAllActiveTodos = false;
    private static final int FOCUS_TODO_LIMIT = 5;
    private LinearLayout todoSuggestionsContainer;
    private LinearLayout todoListContainer;

    // Settings sub-tabs
    private final Map<String, TextView> settingsSubTabBtns = new LinkedHashMap<String, TextView>();
    private String selectedSettingsSubTab = SUBSET_MENU;
    private LinearLayout settingsSyncSubPage;
    private LinearLayout settingsPushSubPage;
    private LinearLayout settingsAiSubPage;
    private LinearLayout settingsSystemSubPage;

    // Sync & WebDAV views (inside Settings -> 同步与云盘)
    private final Map<String, TextView> modeSegmentBtns = new LinkedHashMap<String, TextView>();
    private String selectedSyncMode = SyncScheduler.MODE_DAILY;
    private LinearLayout dailyPanel;
    private LinearLayout intervalPanel;
    private LinearLayout manualPanel;
    private TextView dailyClockValue;
    private EditText intervalInput;
    private TextView schedulePreviewText;
    private Switch todoAutoOnSyncSwitch;
    private int pendingDailyHour;
    private int pendingDailyMinute;
    private TextView syncChannelDescText;
    private Switch lanSyncEnableSwitch;
    private Switch cloudSyncEnableSwitch;
    private Switch lanFirstNoDupSwitch;
    private boolean updatingSyncSwitches = false;
    private EditText lanUrlInput;
    private EditText lanTokenInput;
    private EditText lanTargetDirInput;
    private TextView lanStatusText;
    private TextView visionRelayStatusText;
    private TextView visionPhotoStatsText;
    private TextView camRemoteCfgStatusText;
    private TextView camFrameDescText;
    private TextView camOtaStatusText;
    private Button camOtaCheckBtn;
    private Button camOtaFlashBtn;
    private final java.util.List<Button> visionRetentionButtons = new java.util.ArrayList<Button>();
    private final java.util.List<Button> camIntervalButtons = new java.util.ArrayList<Button>();
    private final java.util.List<Button> camBatchButtons = new java.util.ArrayList<Button>();
    private final java.util.List<Button> camFrameButtons = new java.util.ArrayList<Button>();
    private final java.util.List<Button> camQualityButtons = new java.util.ArrayList<Button>();
    private final java.util.List<Button> camDiffButtons = new java.util.ArrayList<Button>();
    private Switch camLedStealthSwitch;
    private int pendingCamIntervalSec = 120;
    private int pendingCamBatchSize = 6;
    private int pendingCamFrameSize = 1;
    private int pendingCamQuality = 14;
    private int pendingCamDiff = 11;
    private EditText visionRelayTokenInput;
    private Button visionRelayToggleBtn;
    private Button visionBtBindBtn;
    private TextView camDashTitleTv;
    private TextView camDashBadgeTv;
    private TextView camDashSubTv;
    private TextView camBatValTv;
    private TextView camBatSubTv;
    private View camBatFillView;
    private View camBatEmptyView;
    private TextView camMemValTv;
    private TextView camMemSubTv;
    private View camMemFillView;
    private View camMemEmptyView;
    private TextView camPhotoValTv;
    private TextView camPhotoSubTv;
    private TextView camTodayValTv;
    private TextView camTodaySubTv;
    private EditText webdavUrlInput;
    private EditText webdavUserInput;
    private EditText webdavPassInput;
    private Switch organizeByYmSwitch;
    private TextView webdavPathPreviewText;

    // Push content categories (inside Settings -> 同步与云盘)
    private Switch pushSummarySwitch;
    private Switch pushWeatherStepsSwitch;
    private Switch pushTodosSwitch;
    private Switch pushPhotosSwitch;
    private Switch pushMealsSwitch;
    private Switch pushRawSwitch;
    private Switch pushStatsSwitch;
    private Switch pushVoiceMergeSwitch;
    private Switch pushRawPhotosSwitch;
    private Switch pushVoiceSummarySwitch;
    private Switch pushVoiceTranscriptSwitch;
    private Switch pushVoiceSleepSwitch;
    private Switch pushVoiceSkillsSwitch;
    private final Map<String, TextView> voicePushModeBtns = new LinkedHashMap<String, TextView>();
    private Switch pushCameraDiarySwitch;
    private Switch pushCameraAudioAlignSwitch;
    private Switch pushCameraActionsSwitch;
    private Switch pushCameraWebhookSwitch;
    private final Map<String, TextView> cameraPushModeBtns = new LinkedHashMap<String, TextView>();
    private TextView syncMethodSummaryText;
    private final Map<String, TextView> syncMethodBtns = new LinkedHashMap<String, TextView>();
    private final Map<String, LinearLayout> syncMethodCards = new LinkedHashMap<String, LinearLayout>();
    private String selectedSyncMethod = "lan";

    private TextView pushLogStatsText;
    private final Map<String, TextView> pushModuleBtns = new LinkedHashMap<String, TextView>();
    private final Map<String, LinearLayout> pushModuleCards = new LinkedHashMap<String, LinearLayout>();
    private final Map<String, Switch> modFollowGlobalSwitches = new LinkedHashMap<String, Switch>();
    private final Map<String, TextView> modInheritHints = new LinkedHashMap<String, TextView>();
    private final Map<String, LinearLayout> modOverridePanels = new LinkedHashMap<String, LinearLayout>();
    private final Map<String, Switch> modLanSwitches = new LinkedHashMap<String, Switch>();
    private final Map<String, Switch> modCloudSwitches = new LinkedHashMap<String, Switch>();
    private final Map<String, Switch> modWebhookSwitches = new LinkedHashMap<String, Switch>();
    private final Map<String, Map<String, TextView>> modTimingBtns = new LinkedHashMap<String, Map<String, TextView>>();
    private String selectedPushModule = "daily";
    private Switch webhookEnableSwitch;
    private EditText webhookUrlInput;
    private EditText webhookSecretInput;
    private boolean updatingPushSwitches = false;

    // Settings page views (Text LLM)
    private Switch llmEnableSwitch;
    private Switch llmFallbackSwitch;
    private final Map<String, TextView> llmFormatSegmentBtns = new LinkedHashMap<String, TextView>();
    private String selectedLlmFormat = LlmClient.FORMAT_AUTO;
    private EditText llmBaseUrlInput;
    private EditText llmModelInput;
    private EditText llmApiKeyInput;

    // Settings page views (Vision LLM)
    private Switch visionUseMainSwitch;
    private final Map<String, TextView> visionFormatSegmentBtns = new LinkedHashMap<String, TextView>();
    private String selectedVisionFormat = LlmClient.FORMAT_AUTO;
    private EditText visionBaseUrlInput;
    private EditText visionModelInput;
    private EditText visionApiKeyInput;

    // Settings page views (Auto-Update)
    private TextView updateCurrentVerText;
    private Switch autoUpdateSwitch;
    private final Map<String, TextView> updateChannelBtns = new LinkedHashMap<String, TextView>();
    private String selectedUpdateChannel = AppConfig.UPDATE_CHANNEL_WEBDAV;
    private LinearLayout updateWebdavPanel;
    private LinearLayout updateGithubPanel;
    private LinearLayout updateCustomPanel;
    private EditText updateWebdavUrlInput;
    private EditText updateGithubRepoInput;
    private EditText updateGithubTokenInput;
    private EditText updateCustomUrlInput;

    // Weather & Steps views (inside Settings -> 系统与更新)
    private Switch weatherAutoLocSwitch;
    private EditText weatherCityInput;
    private TextView weatherCachePreviewText;
    private Switch stepsAutoSwitch;
    private TextView stepsPermAndValPreviewText;

    private TextView settingsPermState;
    private TextView settingsTotalCacheText;

    private final List<Button> busyLockButtons = new ArrayList<Button>();

    private AppUpdater.UpdateInfo pendingBannerUpdate;
    private boolean pendingInstallAfterPerm = false;
    private boolean autoUpdateCheckStarted = false;
    private boolean weatherAutoInitStarted = false;
    private boolean autoReconnectTriggeredInResume = false;
    private final Runnable listenerStateCallback = new Runnable() {
        @Override
        public void run() {
            if (!isFinishing() && !isDestroyed()) {
                refreshStatus();
            }
        }
    };

    private int dp(int v) {
        return UiStyle.dp(this, v);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        configureSystemBarAppearance();

        rootShell = new LinearLayout(this);
        rootShell.setOrientation(LinearLayout.VERTICAL);
        rootShell.setBackgroundColor(UiStyle.BG_PAGE);

        topHeaderBar = buildTopHeader();
        rootShell.addView(topHeaderBar);

        FrameLayout contentFrame = new FrameLayout(this);
        pages = new ScrollView[]{
                buildHomePage(),
                buildRecordPage(),
                buildTodoPage(),
                buildSettingsPage()
        };
        for (int i = 0; i < pages.length; i++) {
            pages[i].setVisibility(i == 0 ? View.VISIBLE : View.GONE);
            contentFrame.addView(pages[i], new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        rootShell.addView(contentFrame, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        bottomNavBar = buildBottomNav();
        rootShell.addView(bottomNavBar);

        installEdgeToEdgeInsets();

        loadInputsFromConfig();
        switchTab(TAB_HOME);
        setContentView(rootShell);
        rootShell.requestApplyInsets();
        handleIncomingShareIntent(getIntent());
        VoiceCallActionBridge.setOnTodosMutatedListener(new VoiceCallActionBridge.OnTodosMutatedListener() {
            @Override
            public void onTodosMutated(int changeCount, String summary) {
                if (isFinishing() || isDestroyed()) return;
                refreshTodoList();
                Toast.makeText(
                        SetupActivity.this,
                        "已根据通话反馈自动更新 " + changeCount + " 项待办",
                        Toast.LENGTH_SHORT).show();
            }
        });
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingShareIntent(intent);
    }

    @SuppressWarnings("deprecation")
    private void configureSystemBarAppearance() {
        Window window = getWindow();
        if (window == null) return;
        window.setStatusBarColor(UiStyle.BG_PAGE);
        window.setNavigationBarColor(UiStyle.BG_CARD);
        if (Build.VERSION.SDK_INT >= 30) {
            View decor = window.getDecorView();
            WindowInsetsController wic = decor != null ? decor.getWindowInsetsController() : null;
            if (wic != null) {
                int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                wic.setSystemBarsAppearance(mask, mask);
            }
        } else {
            View decor = window.getDecorView();
            if (decor != null) {
                int flags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                if (Build.VERSION.SDK_INT >= 27) {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
                decor.setSystemUiVisibility(flags);
            }
        }
    }

    private void installEdgeToEdgeInsets() {
        rootShell.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                if (Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets sys = insets.getInsets(
                            WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                    android.graphics.Insets ime = insets.getInsets(WindowInsets.Type.ime());
                    boolean imeVisible = insets.isVisible(WindowInsets.Type.ime());

                    rootShell.setPadding(sys.left, 0, sys.right, imeVisible ? ime.bottom : 0);
                    topHeaderBar.setPadding(dp(16), sys.top + dp(10), dp(16), dp(10));
                    bottomNavBar.setPadding(0, 0, 0, sys.bottom);
                    bottomNavBar.setVisibility(imeVisible ? View.GONE : View.VISIBLE);
                    return WindowInsets.CONSUMED;
                }
                @SuppressWarnings("deprecation")
                int top = insets.getSystemWindowInsetTop();
                @SuppressWarnings("deprecation")
                int bottom = insets.getSystemWindowInsetBottom();
                @SuppressWarnings("deprecation")
                int left = insets.getSystemWindowInsetLeft();
                @SuppressWarnings("deprecation")
                int right = insets.getSystemWindowInsetRight();
                if (Build.VERSION.SDK_INT >= 28 && insets.getDisplayCutout() != null) {
                    top = Math.max(top, insets.getDisplayCutout().getSafeInsetTop());
                }
                rootShell.setPadding(left, 0, right, 0);
                topHeaderBar.setPadding(dp(16), top + dp(12), dp(16), dp(10));
                bottomNavBar.setPadding(0, 0, 0, bottom);
                @SuppressWarnings("deprecation")
                WindowInsets consumed = insets.consumeSystemWindowInsets();
                return consumed;
            }
        });
    }

    private LinearLayout buildTopHeader() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(UiStyle.BG_PAGE);
        bar.setPadding(dp(16), dp(14), dp(16), dp(10));

        LinearLayout left = new LinearLayout(this);
        left.setOrientation(LinearLayout.HORIZONTAL);
        left.setGravity(Gravity.CENTER_VERTICAL);

        android.widget.ImageView brandIcon = new android.widget.ImageView(this);
        brandIcon.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        int iconResId = getResources().getIdentifier("ic_arkmind_logo", "drawable", getPackageName());
        if (iconResId != 0) {
            brandIcon.setImageResource(iconResId);
        }
        UiStyle.clipRounded(brandIcon, 8);
        LinearLayout.LayoutParams bilp = new LinearLayout.LayoutParams(dp(28), dp(28));
        bilp.setMargins(0, 0, dp(9), 0);
        left.addView(brandIcon, bilp);

        TextView title = new TextView(this);
        title.setText("ArkMind");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(UiStyle.TEXT_PRIMARY);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        left.addView(title);

        TextView ver = new TextView(this);
        ver.setText("v" + AppUpdater.currentVersionName(this));
        ver.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        ver.setTextColor(UiStyle.TEXT_MUTED);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vlp.setMargins(dp(8), dp(2), 0, 0);
        left.addView(ver, vlp);

        LinearLayout.LayoutParams leftLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        leftLp.setMargins(0, 0, dp(8), 0);
        bar.addView(left, leftLp);

        headerPermBadge = UiStyle.createPillBadge(this, "检查中", UiStyle.WARN_BG, UiStyle.WARN_TEXT);
        headerPermBadge.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!WeixinListener.enabled(SetupActivity.this)) {
                    startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                } else if (!WeixinListener.isConnected()) {
                    attemptForceReconnectListener();
                } else {
                    openSettingsSection(SUBSET_SYSTEM);
                }
            }
        });
        bar.addView(headerPermBadge);
        return bar;
    }

    private LinearLayout buildBottomNav() {
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setBackgroundColor(UiStyle.BG_CARD);

        View topLine = new View(this);
        topLine.setBackgroundColor(UiStyle.HAIRLINE);
        container.addView(topLine, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(1)));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(8), dp(6), dp(8), dp(6));

        String[] labels = new String[]{"今日", "记录", "待办", "设置"};
        String[] iconNames = new String[]{
                "ic_nav_home",
                "ic_nav_record",
                "ic_nav_todo",
                "ic_nav_settings"
        };
        navButtons = new LinearLayout[labels.length];
        navIconWraps = new LinearLayout[labels.length];
        navIconViews = new ImageView[labels.length];
        navLabels = new TextView[labels.length];

        for (int i = 0; i < labels.length; i++) {
            final int tabIdx = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setPadding(dp(4), dp(4), dp(4), dp(4));
            item.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    v.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
                    if (currentTab == tabIdx) {
                        if (tabIdx == TAB_SETTINGS && !SUBSET_MENU.equals(selectedSettingsSubTab)) {
                            switchSettingsSubTab(SUBSET_MENU);
                        } else if (pages != null && tabIdx < pages.length && pages[tabIdx] instanceof ScrollView) {
                            ((ScrollView) pages[tabIdx]).smoothScrollTo(0, 0);
                        }
                    } else {
                        switchTab(tabIdx);
                    }
                }
            });

            LinearLayout pill = new LinearLayout(this);
            pill.setGravity(Gravity.CENTER);
            ImageView iv = new ImageView(this);
            int iconResId = getResources().getIdentifier(iconNames[i], "drawable", getPackageName());
            if (iconResId != 0) {
                iv.setImageResource(iconResId);
            }
            pill.addView(iv, new LinearLayout.LayoutParams(dp(20), dp(20)));
            item.addView(pill, new LinearLayout.LayoutParams(dp(52), dp(28)));

            TextView tv = new TextView(this);
            tv.setText(labels[i]);
            tv.setGravity(Gravity.CENTER);
            tv.setMaxLines(1);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.setMargins(0, dp(3), 0, 0);
            item.addView(tv, tlp);

            row.addView(item, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            navButtons[i] = item;
            navIconWraps[i] = pill;
            navIconViews[i] = iv;
            navLabels[i] = tv;
        }
        container.addView(row);
        return container;
    }

    private void switchTab(int index) {
        currentTab = index;
        if (index == 2) {
            expandAllActiveTodos = false;
            runSyncTodosWithDesktop(true);
            TodoPlanner.triggerDynamicRefreshThrottledAsync(
                    this,
                    new Runnable() {
                        @Override
                        public void run() {
                            if (todoAutoEvolveBanner != null) {
                                todoAutoEvolveBanner.setText("正在读取最新记录与知识库，自动刷新待办状态…");
                                todoAutoEvolveBanner.setVisibility(View.VISIBLE);
                            }
                        }
                    },
                    new Runnable() {
                        @Override
                        public void run() {
                            if (todoAutoEvolveBanner != null) {
                                todoAutoEvolveBanner.setVisibility(View.GONE);
                            }
                            refreshStatus();
                        }
                    });
        }
        for (int i = 0; i < pages.length; i++) {
            boolean active = (i == index);
            pages[i].setVisibility(active ? View.VISIBLE : View.GONE);
            if (active) {
                navIconWraps[i].setBackground(UiStyle.rounded(this, UiStyle.PRIMARY_SOFT, 0, 0, 14));
                tintNavIcon(navIconViews[i], UiStyle.PRIMARY);
                navLabels[i].setTextColor(UiStyle.PRIMARY);
                navLabels[i].setTypeface(Typeface.DEFAULT_BOLD);
            } else {
                navIconWraps[i].setBackgroundColor(0x00000000);
                tintNavIcon(navIconViews[i], UiStyle.TEXT_MUTED);
                navLabels[i].setTextColor(UiStyle.TEXT_SECONDARY);
                navLabels[i].setTypeface(Typeface.DEFAULT);
            }
        }
    }

    private void tintNavIcon(ImageView iv, int color) {
        if (iv == null) return;
        Drawable d = iv.getDrawable();
        if (d != null) {
            Drawable mutated = d.mutate();
            mutated.setTint(color);
            iv.setImageDrawable(mutated);
        }
    }

    private void switchRecordSubTab(String subTab) {
        if (SUBTAB_VOICE.equals(subTab)) selectedRecordSubTab = SUBTAB_VOICE;
        else if (SUBTAB_MEAL.equals(subTab)) selectedRecordSubTab = SUBTAB_MEAL;
        else if (SUBTAB_HEALTH.equals(subTab)) selectedRecordSubTab = SUBTAB_HEALTH;
        else selectedRecordSubTab = SUBTAB_PHOTO;

        if (voiceSubPage != null) {
            voiceSubPage.setVisibility(
                    SUBTAB_VOICE.equals(selectedRecordSubTab) ? View.VISIBLE : View.GONE);
            if (SUBTAB_VOICE.equals(selectedRecordSubTab)) {
                updateVoiceUi();
            }
        }
        if (photoNoteSubPage != null) {
            photoNoteSubPage.setVisibility(
                    SUBTAB_PHOTO.equals(selectedRecordSubTab) ? View.VISIBLE : View.GONE);
        }
        if (mealSubPage != null) {
            mealSubPage.setVisibility(
                    SUBTAB_MEAL.equals(selectedRecordSubTab) ? View.VISIBLE : View.GONE);
        }
        if (healthSubPage != null) {
            healthSubPage.setVisibility(
                    SUBTAB_HEALTH.equals(selectedRecordSubTab) ? View.VISIBLE : View.GONE);
        }
        if (!recordSubTabBtns.isEmpty()) {
            styleSegmentButtons(recordSubTabBtns, selectedRecordSubTab);
        }
    }

    private void switchSettingsSubTab(String subTab) {
        if (SUBSET_VOICE.equals(subTab)) selectedSettingsSubTab = SUBSET_VOICE;
        else if (SUBSET_CAMERA.equals(subTab)) selectedSettingsSubTab = SUBSET_CAMERA;
        else if (SUBSET_AI.equals(subTab)) selectedSettingsSubTab = SUBSET_AI;
        else if (SUBSET_SYSTEM.equals(subTab)) selectedSettingsSubTab = SUBSET_SYSTEM;
        else if (SUBSET_SYNC.equals(subTab)) selectedSettingsSubTab = SUBSET_SYNC;
        else if (SUBSET_PUSH.equals(subTab)) selectedSettingsSubTab = SUBSET_PUSH;
        else selectedSettingsSubTab = SUBSET_MENU;

        boolean isMenu = SUBSET_MENU.equals(selectedSettingsSubTab);
        if (settingsTopToolsCard != null) {
            settingsTopToolsCard.setVisibility(isMenu ? View.VISIBLE : View.GONE);
        }
        if (settingsMenuContainer != null) {
            settingsMenuContainer.setVisibility(isMenu ? View.VISIBLE : View.GONE);
            if (isMenu) rebuildSettingsCategoryMenu();
        }
        if (settingsDetailBarHolder != null) {
            settingsDetailBarHolder.removeAllViews();
            if (!isMenu) {
                String title = SUBSET_VOICE.equals(selectedSettingsSubTab) ? "语音与声纹"
                        : SUBSET_CAMERA.equals(selectedSettingsSubTab) ? "随身相机"
                        : SUBSET_SYNC.equals(selectedSettingsSubTab) ? "同步方式"
                        : SUBSET_PUSH.equals(selectedSettingsSubTab) ? "推送设置"
                        : SUBSET_AI.equals(selectedSettingsSubTab) ? "AI 模型"
                        : "系统与更新";
                LinearLayout topBar = UiStyle.createSubPageTopBar(this, title, new View.OnClickListener() {
                    @Override public void onClick(View v) { switchSettingsSubTab(SUBSET_MENU); }
                });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lp.setMargins(0, 0, 0, dp(12));
                settingsDetailBarHolder.addView(topBar, lp);
                settingsDetailBarHolder.setVisibility(View.VISIBLE);
            } else {
                settingsDetailBarHolder.setVisibility(View.GONE);
            }
        }
        if (settingsVoiceSubPage != null) {
            settingsVoiceSubPage.setVisibility(
                    SUBSET_VOICE.equals(selectedSettingsSubTab) ? View.VISIBLE : View.GONE);
        }
        if (settingsCameraSubPage != null) {
            boolean showCam = SUBSET_CAMERA.equals(selectedSettingsSubTab);
            settingsCameraSubPage.setVisibility(showCam ? View.VISIBLE : View.GONE);
            if (showCam) updateVisionRelayCardUi();
        }
        if (settingsSyncSubPage != null) {
            boolean showSync = SUBSET_SYNC.equals(selectedSettingsSubTab);
            settingsSyncSubPage.setVisibility(showSync ? View.VISIBLE : View.GONE);
            if (showSync) refreshSyncMethodOverview();
        }
        if (settingsPushSubPage != null) {
            boolean showPush = SUBSET_PUSH.equals(selectedSettingsSubTab);
            settingsPushSubPage.setVisibility(showPush ? View.VISIBLE : View.GONE);
            if (showPush) refreshPushLogPreview();
        }
        if (settingsAiSubPage != null) {
            settingsAiSubPage.setVisibility(
                    SUBSET_AI.equals(selectedSettingsSubTab) ? View.VISIBLE : View.GONE);
        }
        if (settingsSystemSubPage != null) {
            settingsSystemSubPage.setVisibility(
                    SUBSET_SYSTEM.equals(selectedSettingsSubTab) ? View.VISIBLE : View.GONE);
        }
    }

    private void openSettingsSection(String subTab) {
        switchTab(TAB_SETTINGS);
        switchSettingsSubTab(subTab);
    }

    private ScrollView wrapScroll(LinearLayout inner) {
        ScrollView sv = new ScrollView(this);
        sv.setFillViewport(true);
        inner.setPadding(dp(16), dp(4), dp(16), dp(20));
        sv.addView(inner, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return sv;
    }

    private LinearLayout createSegmentedTrack() {
        LinearLayout track = new LinearLayout(this);
        track.setOrientation(LinearLayout.HORIZONTAL);
        track.setBackground(UiStyle.rounded(this, UiStyle.BG_SUBTLE, 0, 0, 13));
        track.setPadding(dp(3), dp(3), dp(3), dp(3));
        return track;
    }

    private void styleSegmentButtons(Map<String, TextView> map, String activeKey) {
        for (Map.Entry<String, TextView> e : map.entrySet()) {
            boolean active = e.getKey().equals(activeKey);
            TextView tv = e.getValue();
            if (active) {
                tv.setBackground(UiStyle.rounded(this, UiStyle.BG_CARD, UiStyle.HAIRLINE, 1, 10));
                tv.setTextColor(UiStyle.PRIMARY);
                tv.setTypeface(Typeface.DEFAULT_BOLD);
            } else {
                tv.setBackgroundColor(0x00000000);
                tv.setTextColor(UiStyle.TEXT_SECONDARY);
                tv.setTypeface(Typeface.DEFAULT);
            }
        }
    }

    private LinearLayout buildDayFilterSwitch(
            final Map<String, TextView> btnMap,
            final boolean isTodaySelected,
            final Runnable onSelectToday,
            final Runnable onSelectYesterday) {
        LinearLayout daySwitch = new LinearLayout(this);
        daySwitch.setOrientation(LinearLayout.HORIZONTAL);
        daySwitch.setBackground(UiStyle.rounded(this, UiStyle.BG_SUBTLE, 0, 0, 10));
        daySwitch.setPadding(dp(3), dp(3), dp(3), dp(3));
        String[][] dayOpts = new String[][]{{"today", "今日"}, {"yesterday", "昨日"}};
        for (final String[] opt : dayOpts) {
            TextView tv = new TextView(this);
            tv.setText(opt[1]);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            tv.setPadding(dp(10), dp(4), dp(10), dp(4));
            tv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    styleSegmentButtons(btnMap, opt[0]);
                    if ("today".equals(opt[0])) {
                        onSelectToday.run();
                    } else {
                        onSelectYesterday.run();
                    }
                }
            });
            btnMap.put(opt[0], tv);
            daySwitch.addView(tv);
        }
        styleSegmentButtons(btnMap, isTodaySelected ? "today" : "yesterday");
        return daySwitch;
    }

    // ==================== TAB 0: HOME (今日) ====================

    private TextView buildOverviewTile(
            LinearLayout row,
            String label,
            int accentColor,
            int bgColor,
            boolean addRightMargin,
            View.OnClickListener listener) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER);
        tile.setBackground(UiStyle.rippleRounded(
                this, bgColor, 0, 0, 14, UiStyle.PRIMARY_RIPPLE));
        tile.setPadding(dp(6), dp(11), dp(6), dp(11));
        tile.setOnClickListener(listener);

        TextView val = new TextView(this);
        val.setText("0");
        val.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
        val.setTypeface(Typeface.DEFAULT_BOLD);
        val.setTextColor(accentColor);
        tile.addView(val);

        TextView lbl = new TextView(this);
        lbl.setText(label);
        lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        lbl.setTextColor(UiStyle.TEXT_SECONDARY);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.setMargins(0, dp(2), 0, 0);
        tile.addView(lbl, llp);

        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (addRightMargin) tlp.setMargins(0, 0, dp(7), 0);
        row.addView(tile, tlp);
        return val;
    }

    private ScrollView buildHomePage() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        // Banner 0: App Update available
        updateBanner = new LinearLayout(this);
        updateBanner.setOrientation(LinearLayout.HORIZONTAL);
        updateBanner.setGravity(Gravity.CENTER_VERTICAL);
        updateBanner.setBackground(UiStyle.rounded(this, UiStyle.OK_BG, UiStyle.OK_BORDER, 1, 14));
        updateBanner.setPadding(dp(14), dp(10), dp(14), dp(10));
        updateBanner.setVisibility(View.GONE);
        updateBannerText = new TextView(this);
        updateBannerText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        updateBannerText.setTextColor(UiStyle.OK_TEXT);
        updateBanner.addView(updateBannerText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button updBtn = UiStyle.createChipButton(this, "升级");
        updBtn.setTextColor(UiStyle.OK_TEXT);
        updBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (pendingBannerUpdate != null) {
                    showUpdateDialog(pendingBannerUpdate);
                }
            }
        });
        updateBanner.addView(updBtn);
        root.addView(updateBanner, UiStyle.cardParams(this));

        // Banner 1: permission missing
        permBanner = new LinearLayout(this);
        permBanner.setOrientation(LinearLayout.HORIZONTAL);
        permBanner.setGravity(Gravity.CENTER_VERTICAL);
        permBanner.setBackground(UiStyle.rounded(this, UiStyle.WARN_BG, UiStyle.WARN_BORDER, 1, 14));
        permBanner.setPadding(dp(14), dp(12), dp(14), dp(12));
        TextView permMsg = new TextView(this);
        permMsg.setText("尚未开启“通知使用权”，日迹无法捕捉微信 / QQ / 云上协同 / 荣耀运动健康消息");
        permMsg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        permMsg.setTextColor(UiStyle.WARN_TEXT);
        permBanner.addView(permMsg, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button permGoBtn = UiStyle.createChipButton(this, "立即开启");
        permGoBtn.setTextColor(UiStyle.WARN_TEXT);
        permGoBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            }
        });
        permBanner.addView(permGoBtn);
        root.addView(permBanner, UiStyle.cardParams(this));

        // Banner 1b: permission granted, but listener disconnected (e.g. after APK upgrade or system kill)
        reconnectBanner = new LinearLayout(this);
        reconnectBanner.setOrientation(LinearLayout.HORIZONTAL);
        reconnectBanner.setGravity(Gravity.CENTER_VERTICAL);
        reconnectBanner.setBackground(UiStyle.rounded(this, UiStyle.ERR_BG, UiStyle.ERR_BORDER, 1, 14));
        reconnectBanner.setPadding(dp(14), dp(12), dp(14), dp(12));
        reconnectBanner.setVisibility(View.GONE);
        TextView reconnectMsg = new TextView(this);
        reconnectMsg.setText("通知使用权已开启，但监听服务未连接（覆盖升级或系统清理后台后常见），消息将无法捕捉");
        reconnectMsg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        reconnectMsg.setTextColor(UiStyle.ERR_TEXT);
        reconnectBanner.addView(reconnectMsg, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button reconnectBtn = UiStyle.createChipButton(this, "一键重连");
        reconnectBtn.setTextColor(UiStyle.ERR_TEXT);
        reconnectBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                attemptForceReconnectListener();
            }
        });
        reconnectBanner.addView(reconnectBtn);
        root.addView(reconnectBanner, UiStyle.cardParams(this));

        // Banner 2: v1 migration notice
        v1MigrationBanner = new LinearLayout(this);
        v1MigrationBanner.setOrientation(LinearLayout.HORIZONTAL);
        v1MigrationBanner.setGravity(Gravity.CENTER_VERTICAL);
        v1MigrationBanner.setBackground(UiStyle.rounded(this, UiStyle.PRIMARY_SOFT, UiStyle.PRIMARY_BORDER, 1, 14));
        v1MigrationBanner.setPadding(dp(14), dp(12), dp(14), dp(12));
        TextView migMsg = new TextView(this);
        migMsg.setText("已沿用旧版坚果云账号，请到「设置 → 同步与云盘」把目录改为专门存放 .md 的 /dav/通知日报/");
        migMsg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        migMsg.setTextColor(UiStyle.PRIMARY_TEXT);
        v1MigrationBanner.addView(migMsg, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button migBtn = UiStyle.createChipButton(this, "去设置");
        migBtn.setTextColor(UiStyle.PRIMARY_TEXT);
        migBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openSettingsSection(SUBSET_SYNC);
            }
        });
        v1MigrationBanner.addView(migBtn);
        root.addView(v1MigrationBanner, UiStyle.cardParams(this));

        // Banner 3: recent error (tap to dismiss)
        errorBanner = new LinearLayout(this);
        errorBanner.setOrientation(LinearLayout.HORIZONTAL);
        errorBanner.setGravity(Gravity.CENTER_VERTICAL);
        errorBanner.setBackground(UiStyle.rippleRounded(this, UiStyle.ERR_BG, UiStyle.ERR_BORDER, 1, 14, UiStyle.PRIMARY_RIPPLE));
        errorBanner.setPadding(dp(14), dp(10), dp(10), dp(10));
        errorBanner.setClickable(true);
        errorBanner.setFocusable(true);
        errorBannerText = new TextView(this);
        errorBannerText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        errorBannerText.setTextColor(UiStyle.ERR_TEXT);
        errorBanner.addView(errorBannerText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView dismissErrTv = new TextView(this);
        dismissErrTv.setText("✕");
        dismissErrTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        dismissErrTv.setTextColor(UiStyle.ERR_TEXT);
        dismissErrTv.setPadding(dp(8), dp(2), dp(4), dp(2));
        errorBanner.addView(dismissErrTv);
        errorBanner.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                AppConfig.get(SetupActivity.this).clearLastError();
                errorBanner.setVisibility(View.GONE);
            }
        });
        root.addView(errorBanner, UiStyle.cardParams(this));

        // Card 1: Clean, uncluttered today overview & actions
        LinearLayout overviewCard = UiStyle.createCard(this);
        LinearLayout topRow = new LinearLayout(this);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView cardTitle = UiStyle.createCardTitle(this, "今日概览");
        topRow.addView(cardTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        overviewSubtitle = UiStyle.createSubtleText(this, "");
        topRow.addView(overviewSubtitle);
        overviewCard.addView(topRow);

        LinearLayout metricsRow = new LinearLayout(this);
        metricsRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.setMargins(0, dp(12), 0, dp(10));

        todayMsgMetricVal = buildOverviewTile(
                metricsRow, "消息", UiStyle.ACCENT_MSG, UiStyle.ACCENT_MSG_BG, true,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        showAllTodayEventsDialog();
                    }
                });
        todayPhotoMetricVal = buildOverviewTile(
                metricsRow, "小计", UiStyle.ACCENT_PHOTO, UiStyle.ACCENT_PHOTO_BG, true,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        switchTab(TAB_RECORD);
                        switchRecordSubTab(SUBTAB_PHOTO);
                    }
                });
        todayMealMetricVal = buildOverviewTile(
                metricsRow, "饮食", UiStyle.ACCENT_MEAL, UiStyle.ACCENT_MEAL_BG, true,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        switchTab(TAB_RECORD);
                        switchRecordSubTab(SUBTAB_MEAL);
                    }
                });
        todayTodoMetricVal = buildOverviewTile(
                metricsRow, "待办", UiStyle.ACCENT_TODO, UiStyle.ACCENT_TODO_BG, false,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        switchTab(TAB_TODO);
                    }
                });
        overviewCard.addView(metricsRow, mlp);

        LinearLayout metaPill = new LinearLayout(this);
        metaPill.setOrientation(LinearLayout.HORIZONTAL);
        metaPill.setGravity(Gravity.CENTER_VERTICAL);
        metaPill.setBackground(UiStyle.rounded(this, UiStyle.BG_SUBTLE, 0, 0, 10));
        metaPill.setPadding(dp(12), dp(8), dp(12), dp(8));

        overviewMetaText = UiStyle.createSubtleText(this, "");
        overviewMetaText.setMaxLines(2);
        overviewMetaText.setEllipsize(TextUtils.TruncateAt.END);
        overviewMetaText.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                AppConfig cfg = AppConfig.get(SetupActivity.this);
                if (cfg.hasWebdav() && cfg.getLastSyncMs() > 0L) {
                    showLatestPreview();
                } else {
                    openSettingsSection(SUBSET_SYNC);
                }
            }
        });
        metaPill.addView(overviewMetaText, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // Subtle inline manual-sync chip tucked on the right of the auto-sync status bar
        Button quickSyncBtn = UiStyle.createChipButton(this, "同步");
        quickSyncBtn.setTextColor(UiStyle.PRIMARY_TEXT);
        quickSyncBtn.setBackground(UiStyle.rippleRounded(this, UiStyle.PRIMARY_SOFT, UiStyle.PRIMARY_BORDER, 1, 10, UiStyle.PRIMARY_RIPPLE));
        quickSyncBtn.setPadding(dp(10), dp(5), dp(10), dp(5));
        UiStyle.setLeadingIcon(this, quickSyncBtn, "refresh", 13, UiStyle.PRIMARY_TEXT);
        quickSyncBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runManualSync(SyncScheduler.todayDay(System.currentTimeMillis()));
            }
        });
        busyLockButtons.add(quickSyncBtn);
        LinearLayout.LayoutParams qslp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qslp.setMargins(dp(8), 0, 0, 0);
        metaPill.addView(quickSyncBtn, qslp);

        overviewCard.addView(metaPill, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(overviewCard, UiStyle.cardParams(this));

        // Card 2: Unified Search & Knowledge Base (replaces separate KB card + Today-only search bar)
        LinearLayout searchCard = UiStyle.createCard(this);
        LinearLayout searchHeader = new LinearLayout(this);
        searchHeader.setOrientation(LinearLayout.HORIZONTAL);
        searchHeader.setGravity(Gravity.CENTER_VERTICAL);
        searchHeader.addView(UiStyle.createCardTitle(this, "检索与知识库"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView openKbPill = UiStyle.createPillBadge(this, "电脑全库 / AI 问答 ↗", UiStyle.PRIMARY_SOFT, UiStyle.PRIMARY_TEXT);
        openKbPill.setClickable(true);
        openKbPill.setFocusable(true);
        openKbPill.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showArkMindKnowledgeFeedDialog(homeSearchQuery, false);
            }
        });
        searchHeader.addView(openKbPill);
        LinearLayout.LayoutParams shlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        shlp.setMargins(0, 0, 0, dp(10));
        searchCard.addView(searchHeader, shlp);

        homeSearchInput = UiStyle.createStyledInput(this, "输入问题向知识库提问，或搜今日记录 / Wiki…");
        homeSearchInput.setSingleLine(true);
        homeSearchInput.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEND);
        homeSearchInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent event) {
                if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEND
                        || actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {
                    homeSearchQuery = v.getText() == null ? "" : v.getText().toString().trim();
                    android.view.inputmethod.InputMethodManager imm =
                            (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                    if (imm != null) imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
                    if (!homeSearchQuery.isEmpty()) {
                        runHomeInlineKnowledgeQa(homeSearchQuery);
                    }
                    return true;
                }
                return false;
            }
        });
        homeSearchInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence cs, int st, int c, int a) {}
            @Override public void onTextChanged(CharSequence cs, int st, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable ed) {
                homeSearchQuery = ed == null ? "" : ed.toString().trim();
                refreshHomeDigestAndFeed();
            }
        });
        searchCard.addView(UiStyle.wrapClearableSearchInput(this, homeSearchInput), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Action row: Text Q&A answer + Real-time Voice Call
        LinearLayout kbActionRow = new LinearLayout(this);
        kbActionRow.setOrientation(LinearLayout.HORIZONTAL);
        kbActionRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams kbarLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        kbarLp.setMargins(0, dp(10), 0, 0);

        Button askBtn = UiStyle.createSecondaryButton(this, "文字提问回答");
        askBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String q = homeSearchInput.getText() == null ? "" : homeSearchInput.getText().toString().trim();
                android.view.inputmethod.InputMethodManager imm =
                        (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (imm != null) imm.hideSoftInputFromWindow(homeSearchInput.getWindowToken(), 0);
                if (q.isEmpty()) {
                    Toast.makeText(SetupActivity.this, "请先在上方输入你想问知识库的问题", Toast.LENGTH_SHORT).show();
                    homeSearchInput.requestFocus();
                    return;
                }
                runHomeInlineKnowledgeQa(q);
            }
        });
        LinearLayout.LayoutParams askLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        askLp.rightMargin = dp(8);
        kbActionRow.addView(askBtn, askLp);

        Button voiceCallBtn = UiStyle.createPrimaryButton(this, "● 实时语音通话");
        voiceCallBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(SetupActivity.this, VoiceCallActivity.class));
            }
        });
        kbActionRow.addView(voiceCallBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        searchCard.addView(kbActionRow, kbarLp);

        homeInlineQaBox = new LinearLayout(this);
        homeInlineQaBox.setOrientation(LinearLayout.VERTICAL);
        homeInlineQaBox.setVisibility(View.GONE);
        LinearLayout.LayoutParams qalp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qalp.setMargins(0, dp(10), 0, 0);
        searchCard.addView(homeInlineQaBox, qalp);

        homeCrossSearchBox = new LinearLayout(this);
        homeCrossSearchBox.setOrientation(LinearLayout.VERTICAL);
        homeCrossSearchBox.setVisibility(View.GONE);
        LinearLayout.LayoutParams cslp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cslp.setMargins(0, dp(10), 0, 0);
        searchCard.addView(homeCrossSearchBox, cslp);
        root.addView(searchCard, UiStyle.cardParams(this));

        // Daily digest preview card removed from Today; accessible via sync status bar or unified search

        // Card 3: Collapsible Live Feed of Today's Collected Details (Messages + Voice)
        LinearLayout feedCard = UiStyle.createCard(this);
        LinearLayout feedHeader = new LinearLayout(this);
        feedHeader.setOrientation(LinearLayout.HORIZONTAL);
        feedHeader.setGravity(Gravity.CENTER_VERTICAL);
        feedHeader.addView(UiStyle.createCardTitle(this, "今日收集详情"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        homeFeedTogglePill = UiStyle.createPillBadge(this, "展开全部 ▾", UiStyle.BG_SUBTLE, UiStyle.TEXT_SECONDARY);
        feedHeader.addView(homeFeedTogglePill);
        feedHeader.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                homeFeedExpanded = !homeFeedExpanded;
                refreshHomeDigestAndFeed();
            }
        });
        feedCard.addView(feedHeader);

        homeFeedFilterRow = createSegmentedTrack();
        LinearLayout feedFilterRow = homeFeedFilterRow;
        String[][] feedFilters = new String[][]{
                {"all", "全部"},
                {"notif", "通知"},
                {"voice", "语音"}
        };
        homeFeedFilterBtns.clear();
        for (final String[] ff : feedFilters) {
            TextView seg = new TextView(this);
            seg.setText(ff[1]);
            seg.setGravity(Gravity.CENTER);
            seg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            seg.setPadding(dp(8), dp(6), dp(8), dp(6));
            seg.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                    homeFeedFilter = ff[0];
                    styleSegmentButtons(homeFeedFilterBtns, homeFeedFilter);
                    refreshHomeDigestAndFeed();
                }
            });
            homeFeedFilterBtns.put(ff[0], seg);
            feedFilterRow.addView(seg, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        styleSegmentButtons(homeFeedFilterBtns, homeFeedFilter);
        LinearLayout.LayoutParams ffrlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ffrlp.setMargins(0, dp(10), 0, dp(8));
        feedCard.addView(feedFilterRow, ffrlp);

        feedContainer = new LinearLayout(this);
        feedContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.setMargins(0, dp(2), 0, 0);
        feedCard.addView(feedContainer, flp);
        root.addView(feedCard, UiStyle.cardParams(this));

        return wrapScroll(root);
    }

    // ==================== TAB 1: RECORD (记录：日常小计 + 三餐饮食 + 身体状况) ====================

    private ScrollView buildRecordPage() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        LinearLayout subTabRow = createSegmentedTrack();
        String[][] subTabs = new String[][]{
                {SUBTAB_VOICE, "全天收音"},
                {SUBTAB_PHOTO, "日常小计"},
                {SUBTAB_MEAL, "三餐饮食"},
                {SUBTAB_HEALTH, "身体状况"}
        };
        for (final String[] st : subTabs) {
            TextView tv = new TextView(this);
            tv.setText(st[1]);
            tv.setGravity(Gravity.CENTER);
            tv.setMaxLines(1);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            tv.setPadding(dp(4), dp(8), dp(4), dp(8));
            tv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    switchRecordSubTab(st[0]);
                }
            });
            recordSubTabBtns.put(st[0], tv);
            subTabRow.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stlp.setMargins(0, dp(2), 0, dp(12));
        root.addView(subTabRow, stlp);

        voiceSubPage = buildVoiceSubPage();
        photoNoteSubPage = buildPhotoNoteSubPage();
        mealSubPage = buildMealSubPage();
        healthSubPage = buildHealthSubPage();
        root.addView(voiceSubPage);
        root.addView(photoNoteSubPage);
        root.addView(mealSubPage);
        root.addView(healthSubPage);
        switchRecordSubTab(selectedRecordSubTab);

        return wrapScroll(root);
    }

    private LinearLayout buildPhotoNoteSubPage() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        // Card 1: Capture / pick info photo
        LinearLayout entryCard = UiStyle.createCard(this);
        entryCard.addView(UiStyle.createCardTitle(this, "日常小计"));
        TextView sub = UiStyle.createSubtleText(this,
                "拍下白板、PPT、文档、票据或随手记，自动提炼要点与待办写入今日日报；原图识别后即清理，不上传云端。");
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.setMargins(0, dp(4), 0, dp(10));
        entryCard.addView(sub, slp);

        photoVisionBannerText = new TextView(this);
        photoVisionBannerText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        photoVisionBannerText.setPadding(dp(12), dp(8), dp(12), dp(8));
        photoVisionBannerText.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openSettingsSection(SUBSET_AI);
            }
        });
        LinearLayout.LayoutParams vblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vblp.setMargins(0, 0, 0, dp(10));
        entryCard.addView(photoVisionBannerText, vblp);

        LinearLayout catSegRow = createSegmentedTrack();
        String[][] cats = new String[][]{
                {PhotoNoteProcessor.CATEGORY_AUTO, "自动"},
                {EventQueue.PhotoNoteRecord.CAT_WORK, "工作"},
                {EventQueue.PhotoNoteRecord.CAT_DOC, "资料"},
                {EventQueue.PhotoNoteRecord.CAT_RECEIPT, "票据"},
                {EventQueue.PhotoNoteRecord.CAT_MEMO, "随记"}
        };
        for (final String[] c : cats) {
            TextView tv = new TextView(this);
            tv.setText(c[1]);
            tv.setGravity(Gravity.CENTER);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            tv.setPadding(dp(2), dp(8), dp(2), dp(8));
            tv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectedPhotoCategory = c[0];
                    styleSegmentButtons(photoCategorySegmentBtns, selectedPhotoCategory);
                }
            });
            photoCategorySegmentBtns.put(c[0], tv);
            catSegRow.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        styleSegmentButtons(photoCategorySegmentBtns, selectedPhotoCategory);
        entryCard.addView(catSegRow);

        photoNoteInput = UiStyle.addLabeledInput(
                this, entryCard, "补充背景 / 重点（可选）", "例如：评审会白板、提取关键参数或截止时间",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);

        LinearLayout photoBtnRow = new LinearLayout(this);
        photoBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams pblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pblp.setMargins(0, dp(12), 0, dp(8));

        Button cameraBtn = UiStyle.createPrimaryButton(this, "拍照识图");
        UiStyle.setLeadingIcon(this, cameraBtn, "camera", 17, 0xFFFFFFFF);
        cameraBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                launchPhotoNoteCamera();
            }
        });
        busyLockButtons.add(cameraBtn);
        LinearLayout.LayoutParams cl1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cl1.setMargins(0, 0, dp(5), 0);
        photoBtnRow.addView(cameraBtn, cl1);

        Button albumBtn = UiStyle.createTonalButton(this, "相册选图");
        UiStyle.setLeadingIcon(this, albumBtn, "image", 17, UiStyle.PRIMARY_TEXT);
        albumBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                launchPhotoNoteAlbumPicker();
            }
        });
        busyLockButtons.add(albumBtn);
        LinearLayout.LayoutParams cl2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cl2.setMargins(dp(5), 0, 0, 0);
        photoBtnRow.addView(albumBtn, cl2);
        entryCard.addView(photoBtnRow, pblp);

        Button textOnlyPhotoBtn = UiStyle.createSecondaryButton(this, "纯文字记一条（不拍图）");
        textOnlyPhotoBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String initCat = PhotoNoteProcessor.CATEGORY_AUTO.equals(selectedPhotoCategory)
                        ? EventQueue.PhotoNoteRecord.CAT_MEMO : selectedPhotoCategory;
                showPhotoNoteEditDialog(
                        null, initCat, "", photoNoteInput.getText().toString().trim(), "", "", null);
            }
        });
        entryCard.addView(textOnlyPhotoBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(entryCard, UiStyle.cardParams(this));

        // Card 2: Daily note list
        LinearLayout listCard = UiStyle.createCard(this);
        LinearLayout listHeader = new LinearLayout(this);
        listHeader.setOrientation(LinearLayout.HORIZONTAL);
        listHeader.setGravity(Gravity.CENTER_VERTICAL);
        listHeader.addView(UiStyle.createCardTitle(this, "已保存日常小计"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        listHeader.addView(buildDayFilterSwitch(
                photoDayFilterBtns,
                photoViewToday,
                new Runnable() {
                    @Override
                    public void run() {
                        photoViewToday = true;
                        refreshPhotoNoteList();
                    }
                },
                new Runnable() {
                    @Override
                    public void run() {
                        photoViewToday = false;
                        refreshPhotoNoteList();
                    }
                }));
        listCard.addView(listHeader);

        photoListContainer = new LinearLayout(this);
        photoListContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams pllp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pllp.setMargins(0, dp(10), 0, 0);
        listCard.addView(photoListContainer, pllp);
        root.addView(listCard, UiStyle.cardParams(this));

        return root;
    }

    private LinearLayout buildMealSubPage() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        // Card 1: Capture / pick meal image
        LinearLayout entryCard = UiStyle.createCard(this);
        entryCard.addView(UiStyle.createCardTitle(this, "三餐与额外饮食"));
        TextView sub = UiStyle.createSubtleText(this,
                "拍照或选择饮食照片，由视觉模型提炼吃了什么写入今日日报；原图本地识别后即清除，不上传云端。");
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.setMargins(0, dp(4), 0, dp(10));
        entryCard.addView(sub, slp);

        mealVisionBannerText = new TextView(this);
        mealVisionBannerText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        mealVisionBannerText.setPadding(dp(12), dp(8), dp(12), dp(8));
        mealVisionBannerText.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openSettingsSection(SUBSET_AI);
            }
        });
        LinearLayout.LayoutParams vblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vblp.setMargins(0, 0, 0, dp(10));
        entryCard.addView(mealVisionBannerText, vblp);

        LinearLayout mealSegRow = createSegmentedTrack();
        for (final String mType : EventQueue.MealRecord.ALL_MEAL_TYPES) {
            TextView tv = new TextView(this);
            tv.setText(EventQueue.MealRecord.mealTypeLabel(mType));
            tv.setGravity(Gravity.CENTER);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            tv.setPadding(dp(4), dp(8), dp(4), dp(8));
            tv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectedMealType = mType;
                    styleSegmentButtons(mealTypeSegmentBtns, selectedMealType);
                }
            });
            mealTypeSegmentBtns.put(mType, tv);
            mealSegRow.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        styleSegmentButtons(mealTypeSegmentBtns, selectedMealType);
        entryCard.addView(mealSegRow);

        mealNoteInput = UiStyle.addLabeledInput(
                this, entryCard, "饮食补充说明（可选）", "例如：少油少盐、喝了一杯无糖拿铁",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);

        LinearLayout photoBtnRow = new LinearLayout(this);
        photoBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams pblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pblp.setMargins(0, dp(12), 0, dp(8));

        Button cameraBtn = UiStyle.createPrimaryButton(this, "拍照识图");
        UiStyle.setLeadingIcon(this, cameraBtn, "camera", 17, 0xFFFFFFFF);
        cameraBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                launchMealCamera();
            }
        });
        busyLockButtons.add(cameraBtn);
        LinearLayout.LayoutParams cl1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cl1.setMargins(0, 0, dp(5), 0);
        photoBtnRow.addView(cameraBtn, cl1);

        Button albumBtn = UiStyle.createTonalButton(this, "相册选图");
        UiStyle.setLeadingIcon(this, albumBtn, "image", 17, UiStyle.PRIMARY_TEXT);
        albumBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                launchMealAlbumPicker();
            }
        });
        busyLockButtons.add(albumBtn);
        LinearLayout.LayoutParams cl2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cl2.setMargins(dp(5), 0, 0, 0);
        photoBtnRow.addView(albumBtn, cl2);
        entryCard.addView(photoBtnRow, pblp);

        Button textOnlyMealBtn = UiStyle.createSecondaryButton(this, "纯文字记录饮食（不拍图）");
        textOnlyMealBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showMealEditDialog(null, selectedMealType, mealNoteInput.getText().toString().trim(), "");
            }
        });
        entryCard.addView(textOnlyMealBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        root.addView(entryCard, UiStyle.cardParams(this));

        // Card 2: Meal records list
        LinearLayout listCard = UiStyle.createCard(this);
        LinearLayout listHeader = new LinearLayout(this);
        listHeader.setOrientation(LinearLayout.HORIZONTAL);
        listHeader.setGravity(Gravity.CENTER_VERTICAL);
        listHeader.addView(UiStyle.createCardTitle(this, "已保存饮食记录"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        listHeader.addView(buildDayFilterSwitch(
                mealDayFilterBtns,
                mealViewToday,
                new Runnable() {
                    @Override
                    public void run() {
                        mealViewToday = true;
                        refreshMealList();
                    }
                },
                new Runnable() {
                    @Override
                    public void run() {
                        mealViewToday = false;
                        refreshMealList();
                    }
                }));
        listCard.addView(listHeader);

        mealListContainer = new LinearLayout(this);
        mealListContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams mllp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mllp.setMargins(0, dp(10), 0, 0);
        listCard.addView(mealListContainer, mllp);
        root.addView(listCard, UiStyle.cardParams(this));

        return root;
    }

    private TextView[] buildHealthTile(
            LinearLayout row, String label, int accentColor, int bgColor, boolean addRightMargin) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER);
        tile.setBackground(UiStyle.rippleRounded(this, bgColor, 0, 0, 14, UiStyle.PRIMARY_RIPPLE));
        tile.setPadding(dp(8), dp(12), dp(8), dp(10));
        tile.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                long now = System.currentTimeMillis();
                String targetDay = healthViewToday
                        ? SyncScheduler.todayDay(now) : SyncScheduler.yesterdayDay(now);
                showHealthMetricsEditDialog(targetDay);
            }
        });

        TextView val = new TextView(this);
        val.setText("--");
        val.setGravity(Gravity.CENTER);
        val.setMaxLines(1);
        val.setEllipsize(TextUtils.TruncateAt.END);
        val.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17.5f);
        val.setTypeface(Typeface.DEFAULT_BOLD);
        val.setTextColor(accentColor);
        tile.addView(val);

        TextView sub = new TextView(this);
        sub.setText(label);
        sub.setGravity(Gravity.CENTER);
        sub.setMaxLines(1);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        sub.setTextColor(UiStyle.TEXT_SECONDARY);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.setMargins(0, dp(3), 0, 0);
        tile.addView(sub, slp);

        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (addRightMargin) tlp.setMargins(0, 0, dp(7), 0);
        row.addView(tile, tlp);
        return new TextView[]{val, sub};
    }

    private LinearLayout buildHealthSubPage() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        // Card 1: Body status overview & actions
        LinearLayout overviewCard = UiStyle.createCard(this);
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(UiStyle.createCardTitle(this, "身体状况概览"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        header.addView(buildDayFilterSwitch(
                healthDayFilterBtns,
                healthViewToday,
                new Runnable() {
                    @Override
                    public void run() {
                        healthViewToday = true;
                        refreshHealthSubPage();
                    }
                },
                new Runnable() {
                    @Override
                    public void run() {
                        healthViewToday = false;
                        refreshHealthSubPage();
                    }
                }));
        overviewCard.addView(header);

        LinearLayout metricsRow = new LinearLayout(this);
        metricsRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.setMargins(0, dp(12), 0, dp(8));

        TextView[] sleepPair = buildHealthTile(
                metricsRow, "睡眠", UiStyle.ACCENT_HEALTH, UiStyle.ACCENT_HEALTH_BG, true);
        healthSleepValTv = sleepPair[0];
        healthSleepSubTv = sleepPair[1];

        TextView[] stepPair = buildHealthTile(
                metricsRow, "步数", UiStyle.ACCENT_MSG, UiStyle.ACCENT_MSG_BG, true);
        healthStepsValTv = stepPair[0];
        healthStepsSubTv = stepPair[1];

        TextView[] vitalPair = buildHealthTile(
                metricsRow, "体征", UiStyle.ACCENT_VITAL, UiStyle.ACCENT_VITAL_BG, false);
        healthVitalValTv = vitalPair[0];
        healthVitalSubTv = vitalPair[1];
        overviewCard.addView(metricsRow, mlp);

        healthSleepStageBar = new VoiceChartView.SleepStageBarView(this);
        healthSleepStageBar.setVisibility(View.GONE);
        LinearLayout.LayoutParams sblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(10));
        sblp.setMargins(0, 0, 0, dp(8));
        overviewCard.addView(healthSleepStageBar, sblp);

        healthSleepStageText = UiStyle.createSubtleText(this, "");
        healthSleepStageText.setBackground(UiStyle.rounded(this, UiStyle.BG_SUBTLE, 0, 0, 10));
        healthSleepStageText.setPadding(dp(12), dp(8), dp(12), dp(8));
        healthSleepStageText.setVisibility(View.GONE);
        LinearLayout.LayoutParams sslp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sslp.setMargins(0, 0, 0, dp(10));
        overviewCard.addView(healthSleepStageText, sslp);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams brlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        brlp.setMargins(0, dp(2), 0, 0);

        Button editBtn = UiStyle.createTonalButton(this, "手动记录 / 修改");
        editBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                long now = System.currentTimeMillis();
                String targetDay = healthViewToday
                        ? SyncScheduler.todayDay(now) : SyncScheduler.yesterdayDay(now);
                showHealthMetricsEditDialog(targetDay);
            }
        });
        btnRow.addView(editBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        overviewCard.addView(btnRow, brlp);

        overviewCard.addView(UiStyle.createHairline(this, 12, 8));
        LinearLayout linksRow = new LinearLayout(this);
        linksRow.setOrientation(LinearLayout.HORIZONTAL);
        linksRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView shotLink = new TextView(this);
        shotLink.setText("截图识别（可选）›");
        shotLink.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        shotLink.setTypeface(Typeface.DEFAULT_BOLD);
        shotLink.setTextColor(UiStyle.PRIMARY);
        shotLink.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (ensureVisionReadyOrJump()) {
                    launchImageDocumentPicker(REQ_PICK_HEALTH_IMAGES);
                }
            }
        });
        linksRow.addView(shotLink, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView pkgLink = new TextView(this);
        pkgLink.setText("健康应用包名 ›");
        pkgLink.setGravity(Gravity.END);
        pkgLink.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        pkgLink.setTypeface(Typeface.DEFAULT_BOLD);
        pkgLink.setTextColor(UiStyle.PRIMARY);
        pkgLink.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showHealthPackagesDialog();
            }
        });
        linksRow.addView(pkgLink);
        overviewCard.addView(linksRow);

        root.addView(overviewCard, UiStyle.cardParams(this));

        // Honor Health auto-capture setting moved to Settings -> 系统与更新

        // Card 3: Captured health records list
        LinearLayout listCard = UiStyle.createCard(this);
        LinearLayout listHeader = new LinearLayout(this);
        listHeader.setOrientation(LinearLayout.HORIZONTAL);
        listHeader.setGravity(Gravity.CENTER_VERTICAL);
        listHeader.addView(UiStyle.createCardTitle(this, "健康通知与记录明细"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button addNoteBtn = UiStyle.createChipButton(this, "+ 记一条");
        addNoteBtn.setTextColor(UiStyle.PRIMARY_TEXT);
        addNoteBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                long now = System.currentTimeMillis();
                String targetDay = healthViewToday
                        ? SyncScheduler.todayDay(now) : SyncScheduler.yesterdayDay(now);
                showHealthRecordNoteDialog(null, targetDay);
            }
        });
        listHeader.addView(addNoteBtn);
        listCard.addView(listHeader);

        healthListContainer = new LinearLayout(this);
        healthListContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams hllp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hllp.setMargins(0, dp(10), 0, 0);
        listCard.addView(healthListContainer, hllp);
        root.addView(listCard, UiStyle.cardParams(this));

        return root;
    }

    // ==================== TAB 2: TODO (待办) ====================

    private ScrollView buildTodoPage() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        // Card 1 (Top): Clean Focus Todo Workspace
        LinearLayout listCard = UiStyle.createCard(this);

        LinearLayout quickHeader = new LinearLayout(this);
        quickHeader.setOrientation(LinearLayout.HORIZONTAL);
        quickHeader.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.addView(UiStyle.createCardTitle(this, "待办清单"));
        todoHeroSubText = UiStyle.createSubtleText(this, "轻点圆圈完成 · 点击内容编辑 · 右滑完成");
        todoHeroSubText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        titleCol.addView(todoHeroSubText);
        quickHeader.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button quickVoiceTodoBtn = UiStyle.createChipButton(this, "语音更新");
        quickVoiceTodoBtn.setBackground(UiStyle.rippleRounded(
                this, UiStyle.OK_BG, UiStyle.OK_BORDER, 1, 12, UiStyle.PRIMARY_RIPPLE));
        quickVoiceTodoBtn.setTextColor(UiStyle.OK_TEXT);
        quickVoiceTodoBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new Intent(SetupActivity.this, VoiceCallActivity.class));
            }
        });
        quickHeader.addView(quickVoiceTodoBtn);

        Button quickEvolveBtn = UiStyle.createChipButton(this, "梳理");
        UiStyle.setLeadingIcon(this, quickEvolveBtn, "sparkles", 14, 0xFFFFFFFF);
        quickEvolveBtn.setBackground(UiStyle.rippleRounded(this, UiStyle.PRIMARY, 0, 0, 12, UiStyle.PRIMARY_RIPPLE));
        quickEvolveBtn.setTextColor(0xFFFFFFFF);
        quickEvolveBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { runGenerateTodos(); }
        });
        busyLockButtons.add(quickEvolveBtn);
        LinearLayout.LayoutParams qelp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qelp.setMargins(dp(6), 0, dp(6), 0);
        quickHeader.addView(quickEvolveBtn, qelp);

        Button quickSyncBtn = UiStyle.createChipButton(this, "同步");
        UiStyle.setLeadingIcon(this, quickSyncBtn, "refresh", 14, UiStyle.PRIMARY_TEXT);
        quickSyncBtn.setTextColor(UiStyle.PRIMARY_TEXT);
        quickSyncBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { runSyncTodosWithDesktop(false); }
        });
        quickHeader.addView(quickSyncBtn);
        LinearLayout.LayoutParams qhlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qhlp.setMargins(0, 0, 0, dp(10));
        listCard.addView(quickHeader, qhlp);

        todoAutoEvolveBanner = new TextView(this);
        todoAutoEvolveBanner.setText("正在读取最新记录与知识库，自动刷新待办状态…");
        todoAutoEvolveBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        todoAutoEvolveBanner.setTextColor(UiStyle.PRIMARY_TEXT);
        todoAutoEvolveBanner.setBackground(UiStyle.rounded(this, UiStyle.PRIMARY_SOFT, UiStyle.BORDER, 1, 10));
        todoAutoEvolveBanner.setPadding(dp(10), dp(6), dp(10), dp(6));
        todoAutoEvolveBanner.setVisibility(View.GONE);
        LinearLayout.LayoutParams ablp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ablp.setMargins(0, 0, 0, dp(8));
        listCard.addView(todoAutoEvolveBanner, ablp);

        // Frictionless Inline Quick-Add Row
        LinearLayout quickAddRow = new LinearLayout(this);
        quickAddRow.setOrientation(LinearLayout.HORIZONTAL);
        quickAddRow.setGravity(Gravity.CENTER_VERTICAL);
        final EditText quickTodoInput = UiStyle.createStyledInput(this, "记一件待办（如「明天回电话」）…");
        quickTodoInput.setSingleLine(true);
        quickTodoInput.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        LinearLayout.LayoutParams qilp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        qilp.setMargins(0, 0, dp(8), 0);
        quickAddRow.addView(quickTodoInput, qilp);
        final Button quickAddBtn = UiStyle.createPrimaryButton(this, "记下");
        quickTodoInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent event) {
                if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                    quickAddBtn.performClick();
                    return true;
                }
                return false;
            }
        });
        UiStyle.setLeadingIcon(this, quickAddBtn, "plus", 15, 0xFFFFFFFF);
        quickAddBtn.setMinHeight(dp(42));
        quickAddBtn.setMinimumHeight(dp(42));
        quickAddBtn.setPadding(dp(14), dp(6), dp(14), dp(8));
        quickAddBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String title = quickTodoInput.getText().toString().trim();
                if (title.isEmpty()) {
                    String defaultScope = "weekly".equals(selectedTodoFilter)
                            ? EventQueue.TodoItem.SCOPE_WEEKLY : EventQueue.TodoItem.SCOPE_DAILY;
                    showTodoEditDialog(null, defaultScope);
                    return;
                }
                long nowMs = System.currentTimeMillis();
                String today = SyncScheduler.todayDay(nowMs);
                boolean isLaterHint = (title.contains("明天") || title.contains("后天") || title.contains("下周")
                        || title.contains("以后") || title.contains("稍后") || title.contains("等待"))
                        && !title.contains("今天");
                boolean putInLater = "weekly".equals(selectedTodoFilter) || isLaterHint;
                String norm = TodoPlanner.normalizeTitle(title);
                EventQueue q = EventQueue.get(SetupActivity.this);
                java.util.List<EventQueue.TodoItem> existing = q.listAllTodosForSync(nowMs - 7L * 86_400_000L);
                java.util.List<String> existNorms = new java.util.ArrayList<String>();
                for (EventQueue.TodoItem ex : existing) {
                    if (!EventQueue.TodoItem.isTerminal(ex.status)) {
                        existNorms.add(ex.normTitle.isEmpty() ? TodoPlanner.normalizeTitle(ex.title) : ex.normTitle);
                    }
                }
                if (TodoPlanner.isDuplicateTitle(norm, existNorms)) {
                    Toast.makeText(SetupActivity.this, "清单中已有相近事项，未重复添加", Toast.LENGTH_SHORT).show();
                    return;
                }
                EventQueue.TodoItem created = q.addTodo(
                        EventQueue.TodoItem.SCOPE_DAILY,
                        today,
                        title,
                        norm,
                        putInLater ? "以后 / 等待 · 手机添加" : "今日聚焦 · 手机添加",
                        EventQueue.TodoItem.ORIGIN_MANUAL,
                        today);
                q.setTodoStatus(
                        created.id,
                        putInLater
                                ? EventQueue.TodoItem.STATUS_NOT_STARTED
                                : EventQueue.TodoItem.STATUS_IN_PROGRESS);
                quickTodoInput.setText("");
                selectedTodoFilter = putInLater ? "weekly" : "daily";
                styleSegmentButtons(todoFilterBtns, selectedTodoFilter);
                refreshStatus();
                runSyncTodosWithDesktop(true);
                refreshTodayDigestAsync(putInLater ? "已加入「以后/等待」并同步" : "已加入「今天做」并同步");
            }
        });
        quickAddRow.addView(quickAddBtn);
        LinearLayout.LayoutParams qarlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qarlp.setMargins(0, 0, 0, dp(6));
        listCard.addView(quickAddRow, qarlp);

        // Quick-prefix helper pills (1-tap Today / Tomorrow / Detailed Dialog)
        LinearLayout quickHintRow = new LinearLayout(this);
        quickHintRow.setOrientation(LinearLayout.HORIZONTAL);
        quickHintRow.setGravity(Gravity.CENTER_VERTICAL);
        String[][] quickTags = new String[][]{
                {"今天 ", "☀ 今天"},
                {"明天 ", "🌤 明天"},
                {"下周 ", "📅 下周"}
        };
        for (final String[] qt : quickTags) {
            TextView tagChip = makeVoiceMiniChip(qt[1], new View.OnClickListener() {
                @Override public void onClick(View v) {
                    String cur = quickTodoInput.getText().toString();
                    if (!cur.startsWith(qt[0])) {
                        quickTodoInput.setText(qt[0] + cur);
                        quickTodoInput.setSelection(quickTodoInput.getText().length());
                    }
                    quickTodoInput.requestFocus();
                }
            });
            quickHintRow.addView(tagChip);
        }
        TextView detailAddChip = makeVoiceMiniChip("✎ 详细新建", new View.OnClickListener() {
            @Override public void onClick(View v) {
                String defaultScope = "weekly".equals(selectedTodoFilter)
                        ? EventQueue.TodoItem.SCOPE_WEEKLY : EventQueue.TodoItem.SCOPE_DAILY;
                showTodoEditDialog(null, defaultScope);
            }
        });
        detailAddChip.setTextColor(UiStyle.PRIMARY_TEXT);
        quickHintRow.addView(detailAddChip);
        LinearLayout.LayoutParams qhrlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qhrlp.setMargins(0, 0, 0, dp(10));
        listCard.addView(quickHintRow, qhrlp);

        todoSuggestionsContainer = new LinearLayout(this);
        todoSuggestionsContainer.setOrientation(LinearLayout.VERTICAL);
        todoSuggestionsContainer.setVisibility(View.GONE);
        LinearLayout.LayoutParams sgclp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sgclp.setMargins(0, 0, 0, dp(10));
        listCard.addView(todoSuggestionsContainer, sgclp);

        // 3-bucket Segmented Tabs (live counts updated in refreshTodoList)
        LinearLayout segRow = createSegmentedTrack();
        String[][] filters = new String[][]{
                {"daily", "今天做"},
                {"weekly", "以后 / 等待"},
                {"history", "已完成"}
        };
        for (final String[] f : filters) {
            TextView tv = new TextView(this);
            tv.setText(f[1]);
            tv.setGravity(Gravity.CENTER);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            tv.setPadding(dp(4), dp(8), dp(4), dp(8));
            tv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectedTodoFilter = f[0];
                    styleSegmentButtons(todoFilterBtns, selectedTodoFilter);
                    refreshTodoList();
                }
            });
            todoFilterBtns.put(f[0], tv);
            segRow.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        styleSegmentButtons(todoFilterBtns, selectedTodoFilter);
        listCard.addView(segRow);

        android.widget.HorizontalScrollView statusScroll = new android.widget.HorizontalScrollView(this);
        statusScroll.setHorizontalScrollBarEnabled(false);
        todoStatusFilterBar = new LinearLayout(this);
        todoStatusFilterBar.setOrientation(LinearLayout.HORIZONTAL);
        todoStatusFilterBar.setPadding(0, dp(8), 0, dp(2));
        statusScroll.addView(todoStatusFilterBar);
        statusScroll.setVisibility(View.GONE);
        listCard.addView(statusScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        todoScopeHeaderText = UiStyle.createSubtleText(this, "");
        todoScopeHeaderText.setVisibility(View.GONE);
        listCard.addView(todoScopeHeaderText);

        todoListContainer = new LinearLayout(this);
        todoListContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams tllp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tllp.setMargins(0, dp(10), 0, 0);
        listCard.addView(todoListContainer, tllp);

        generateTodoBtn = null;
        root.addView(listCard, UiStyle.cardParams(this));

        return wrapScroll(root);
    }

    // ==================== TAB 3: SETTINGS (设置：同步与云盘 / 模型配置 / 系统与更新) ====================

    private ScrollView buildSettingsPage() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        // TaoSheng-inspired: Settings Search + One-Tap Health Check card
        LinearLayout topToolsCard = UiStyle.createCard(this);
        settingsSearchInput = UiStyle.createStyledInput(
                this, "搜设置：语音、声纹、推送、局域网、坚果云、模型、更新...");
        settingsSearchInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                applySettingsSearchFilter(s == null ? "" : s.toString());
            }
        });
        topToolsCard.addView(UiStyle.wrapClearableSearchInput(this, settingsSearchInput), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        settingsSearchEmptyText = UiStyle.createSubtleText(this, "未找到匹配的设置项，换个关键词试试（如：语音、局域网、模型、更新）");
        settingsSearchEmptyText.setVisibility(View.GONE);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        elp.setMargins(0, dp(8), 0, 0);
        topToolsCard.addView(settingsSearchEmptyText, elp);

        settingsTopToolsCard = topToolsCard;
        root.addView(topToolsCard, UiStyle.cardParams(this));

        settingsMenuContainer = new LinearLayout(this);
        settingsMenuContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(settingsMenuContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        settingsDetailBarHolder = new LinearLayout(this);
        settingsDetailBarHolder.setOrientation(LinearLayout.VERTICAL);
        settingsDetailBarHolder.setVisibility(View.GONE);
        root.addView(settingsDetailBarHolder, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        settingsVoiceSubPage = buildSettingsVoiceSubPage();
        settingsCameraSubPage = buildSettingsCameraSubPage();
        settingsSyncSubPage = buildSettingsSyncSubPage();
        settingsPushSubPage = buildSettingsPushSubPage();
        settingsAiSubPage = buildSettingsAiSubPage();
        settingsSystemSubPage = buildSettingsSystemSubPage();
        root.addView(settingsVoiceSubPage);
        root.addView(settingsCameraSubPage);
        root.addView(settingsSyncSubPage);
        root.addView(settingsPushSubPage);
        root.addView(settingsAiSubPage);
        root.addView(settingsSystemSubPage);
        switchSettingsSubTab(selectedSettingsSubTab);
        refreshSettingsHealthBar();

        return wrapScroll(root);
    }

    private LinearLayout buildCameraMetricTile(
            String label,
            TextView valueTv,
            TextView subTv,
            View barFillOrNull,
            View barEmptyOrNull,
            int barFillColor) {
        LinearLayout tile = new LinearLayout(this);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setBackground(UiStyle.rounded(this, UiStyle.BG_SUBTLE, UiStyle.BORDER, 1, 14));
        int p = dp(12);
        tile.setPadding(p, dp(10), p, dp(10));

        TextView cap = new TextView(this);
        cap.setText(label);
        cap.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        cap.setTypeface(Typeface.DEFAULT_BOLD);
        cap.setTextColor(UiStyle.TEXT_MUTED);
        tile.addView(cap);

        valueTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18.5f);
        valueTv.setTypeface(Typeface.DEFAULT_BOLD);
        valueTv.setTextColor(UiStyle.TEXT_PRIMARY);
        valueTv.setMaxLines(1);
        valueTv.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vlp.setMargins(0, dp(3), 0, dp(4));
        tile.addView(valueTv, vlp);

        if (barFillOrNull != null && barEmptyOrNull != null) {
            LinearLayout track = new LinearLayout(this);
            track.setOrientation(LinearLayout.HORIZONTAL);
            track.setBackground(UiStyle.rounded(this, UiStyle.BORDER, 0, 0, 4));
            UiStyle.clipRounded(track, 4);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(5));
            tlp.setMargins(0, 0, 0, dp(5));
            barFillOrNull.setBackground(UiStyle.rounded(this, barFillColor, 0, 0, 4));
            track.addView(barFillOrNull, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 0f));
            track.addView(barEmptyOrNull, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 100f));
            tile.addView(track, tlp);
        }

        subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        subTv.setTextColor(UiStyle.TEXT_SECONDARY);
        subTv.setLineSpacing(dp(1), 1f);
        tile.addView(subTv);
        return tile;
    }

    private LinearLayout buildSettingsCameraSubPage() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        // Card 1: Hardware Telemetry Dashboard (Battery %, Flash Memory, Photo Counts, Today's Diary)
        LinearLayout dashCard = UiStyle.createCard(this);

        LinearLayout hdrRow = new LinearLayout(this);
        hdrRow.setOrientation(LinearLayout.HORIZONTAL);
        hdrRow.setGravity(Gravity.CENTER_VERTICAL);
        camDashTitleTv = UiStyle.createCardTitle(this, "随身相机硬件状态");
        hdrRow.addView(camDashTitleTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        camDashBadgeTv = UiStyle.createPillBadge(this, "未绑定", UiStyle.BG_SUBTLE, UiStyle.TEXT_MUTED);
        hdrRow.addView(camDashBadgeTv);
        dashCard.addView(hdrRow);

        camDashSubTv = UiStyle.createSubtleText(this, "");
        LinearLayout.LayoutParams dslp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dslp.setMargins(0, dp(4), 0, dp(10));
        dashCard.addView(camDashSubTv, dslp);

        // Row 1 of 2x2 Grid: Battery % + Flash Storage
        LinearLayout gridRow1 = new LinearLayout(this);
        gridRow1.setOrientation(LinearLayout.HORIZONTAL);
        camBatValTv = new TextView(this);
        camBatSubTv = new TextView(this);
        camBatFillView = new View(this);
        camBatEmptyView = new View(this);
        LinearLayout batTile = buildCameraMetricTile(
                "相机电量", camBatValTv, camBatSubTv, camBatFillView, camBatEmptyView, UiStyle.OK_TEXT);

        camMemValTv = new TextView(this);
        camMemSubTv = new TextView(this);
        camMemFillView = new View(this);
        camMemEmptyView = new View(this);
        LinearLayout memTile = buildCameraMetricTile(
                "机身闪存 / 内存", camMemValTv, camMemSubTv, camMemFillView, camMemEmptyView, UiStyle.PRIMARY);

        LinearLayout.LayoutParams colLeft1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        colLeft1.setMargins(0, 0, dp(5), 0);
        LinearLayout.LayoutParams colRight1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        colRight1.setMargins(dp(5), 0, 0, 0);
        gridRow1.addView(batTile, colLeft1);
        gridRow1.addView(memTile, colRight1);
        dashCard.addView(gridRow1);

        // Row 2 of 2x2 Grid: Camera & Queue Photo Count + Today's Visual Diary Stats
        LinearLayout gridRow2 = new LinearLayout(this);
        gridRow2.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams gr2Lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gr2Lp.setMargins(0, dp(10), 0, 0);

        camPhotoValTv = new TextView(this);
        camPhotoSubTv = new TextView(this);
        LinearLayout photoTile = buildCameraMetricTile(
                "图片队列与累计", camPhotoValTv, camPhotoSubTv, null, null, 0);

        camTodayValTv = new TextView(this);
        camTodaySubTv = new TextView(this);
        LinearLayout todayTile = buildCameraMetricTile(
                "今日视觉提炼", camTodayValTv, camTodaySubTv, null, null, 0);

        LinearLayout.LayoutParams colLeft2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        colLeft2.setMargins(0, 0, dp(5), 0);
        LinearLayout.LayoutParams colRight2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
        colRight2.setMargins(dp(5), 0, 0, 0);
        gridRow2.addView(photoTile, colLeft2);
        gridRow2.addView(todayTile, colRight2);
        dashCard.addView(gridRow2, gr2Lp);

        visionBtBindBtn = UiStyle.createPrimaryButton(this, "蓝牙刷新相机状态 / 立即拉取（免热点）");
        LinearLayout.LayoutParams btBtnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btBtnLp.setMargins(0, dp(12), 0, 0);
        visionBtBindBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runScanAndBindVisionCameraBt();
            }
        });
        busyLockButtons.add(visionBtBindBtn);
        dashCard.addView(visionBtBindBtn, btBtnLp);

        Button camGuideBtn = UiStyle.createTonalButton(this, "按钮与指示灯使用说明");
        LinearLayout.LayoutParams guideBtnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        guideBtnLp.setMargins(0, dp(8), 0, 0);
        camGuideBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showCameraUsageGuideDialog();
            }
        });
        dashCard.addView(camGuideBtn, guideBtnLp);

        root.addView(dashCard, UiStyle.cardParams(this));

        // Card 2: Receiver Controls & Optional Security Token
        LinearLayout visionCard = UiStyle.createCard(this);
        visionCard.addView(UiStyle.createCardTitle(this, "后台蓝牙接收与日记提炼"));
        TextView visionTip = UiStyle.createSubtleText(this,
                "绑定完成后外出无需开启手机热点，保持手机蓝牙开启即可自动收图；满 4 张有效画面（或点下方按钮）将在端侧结合声纹提炼进当日唯一的 随身相机/YYYY-MM-DD.md 并阅后即焚删原图。");
        LinearLayout.LayoutParams vtlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vtlp.setMargins(0, dp(4), 0, dp(6));
        visionCard.addView(visionTip, vtlp);

        visionRelayStatusText = UiStyle.createSubtleText(this, "");
        LinearLayout.LayoutParams vslp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vslp.setMargins(0, 0, 0, dp(4));
        visionCard.addView(visionRelayStatusText, vslp);

        visionRelayTokenInput = UiStyle.addLabeledInput(
                this, visionCard, "相机通讯密钥（可选，蓝牙与热点共用）", "留空表示免密接收",
                InputType.TYPE_CLASS_TEXT);

        LinearLayout visionBtnRow = new LinearLayout(this);
        visionBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams vbp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vbp.setMargins(0, dp(10), 0, dp(2));
        LinearLayout.LayoutParams lh1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lh1.setMargins(0, 0, dp(6), 0);
        LinearLayout.LayoutParams lh2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lh2.setMargins(dp(6), 0, 0, 0);
        visionRelayToggleBtn = UiStyle.createTonalButton(this, "开启后台接收");
        visionRelayToggleBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleVisionRelayService();
            }
        });
        Button visionFlushBtn = UiStyle.createTonalButton(this, "立即提炼并同步日记");
        visionFlushBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runFlushVisionRelayNow();
            }
        });
        busyLockButtons.add(visionFlushBtn);
        visionBtnRow.addView(visionRelayToggleBtn, lh1);
        visionBtnRow.addView(visionFlushBtn, lh2);
        visionCard.addView(visionBtnRow, vbp);

        root.addView(visionCard, UiStyle.cardParams(this));

        // Card 3: Received Photo Gallery & Cleanup Policy
        LinearLayout galleryCard = UiStyle.createCard(this);
        galleryCard.addView(UiStyle.createCardTitle(this, "已传照片与清理策略"));
        visionPhotoStatsText = UiStyle.createSubtleText(this, "");
        LinearLayout.LayoutParams gslp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gslp.setMargins(0, dp(4), 0, dp(8));
        galleryCard.addView(visionPhotoStatsText, gslp);

        TextView retLabel = UiStyle.createSubtleText(this, "提炼完成后的原图保留方式：");
        galleryCard.addView(retLabel);
        LinearLayout retRow = new LinearLayout(this);
        retRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rrlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rrlp.setMargins(0, dp(6), 0, dp(10));
        visionRetentionButtons.clear();
        final String[][] retOpts = new String[][]{
                {AppConfig.VISION_RETENTION_BURN, "即焚"},
                {AppConfig.VISION_RETENTION_24H, "留24h"},
                {AppConfig.VISION_RETENTION_7D, "留7天"},
                {AppConfig.VISION_RETENTION_MANUAL, "手动清"}
        };
        for (int i = 0; i < retOpts.length; i++) {
            final String modeKey = retOpts[i][0];
            Button rb = UiStyle.createChipButton(this, retOpts[i][1]);
            rb.setTag(modeKey);
            rb.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    AppConfig c = AppConfig.get(SetupActivity.this);
                    c.setVisionPhotoRetention(modeKey);
                    VisionRelayManager.purgeExpiredGalleryPhotos(
                            VisionRelayService.getQueueDir(SetupActivity.this), modeKey);
                    refreshVisionPhotoAndCamCfgUi();
                    Toast.makeText(SetupActivity.this,
                            "已切换照片清理策略：" + AppConfig.visionRetentionLabel(modeKey),
                            Toast.LENGTH_SHORT).show();
                }
            });
            LinearLayout.LayoutParams rblp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            rblp.setMargins(i == 0 ? 0 : dp(4), 0, 0, 0);
            retRow.addView(rb, rblp);
            visionRetentionButtons.add(rb);
        }
        galleryCard.addView(retRow, rrlp);

        LinearLayout galleryBtnRow = new LinearLayout(this);
        galleryBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        Button viewPhotosBtn = UiStyle.createPrimaryButton(this, "查看已传照片");
        viewPhotosBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showVisionPhotoGalleryDialog();
            }
        });
        Button clearPhotosBtn = UiStyle.createTonalButton(this, "一键清空照片");
        clearPhotosBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                confirmClearVisionPhotos();
            }
        });
        LinearLayout.LayoutParams gb1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        gb1.setMargins(0, 0, dp(6), 0);
        LinearLayout.LayoutParams gb2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        gb2.setMargins(dp(6), 0, 0, 0);
        galleryBtnRow.addView(viewPhotosBtn, gb1);
        galleryBtnRow.addView(clearPhotosBtn, gb2);
        galleryCard.addView(galleryBtnRow);
        root.addView(galleryCard, UiStyle.cardParams(this));

        // Card 4: Camera Hardware Parameters (Bluetooth Remote Sync)
        LinearLayout hwCard = UiStyle.createCard(this);
        hwCard.addView(UiStyle.createCardTitle(this, "相机硬件参数（蓝牙自动下发）"));
        TextView hwTip = UiStyle.createSubtleText(this,
                "修改后点保存，下次蓝牙连上相机（或按一下相机按键）自动写入相机闪存生效，无需再连热点配网。");
        LinearLayout.LayoutParams htlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        htlp.setMargins(0, dp(4), 0, dp(6));
        hwCard.addView(hwTip, htlp);

        camRemoteCfgStatusText = UiStyle.createSubtleText(this, "");
        hwCard.addView(camRemoteCfgStatusText);

        AppConfig initCfg = AppConfig.get(this);
        pendingCamIntervalSec = initCfg.getCamCfgIntervalSec();
        pendingCamBatchSize = initCfg.getCamCfgBatchSize();
        pendingCamFrameSize = initCfg.getCamCfgFrameSize();
        pendingCamQuality = initCfg.getCamCfgJpegQuality();
        pendingCamDiff = initCfg.getCamCfgDiffThreshold();

        addCamOptionGrid(hwCard, "定时抓拍间隔", camIntervalButtons,
                new String[]{"15秒", "30秒", "45秒", "60秒", "2分", "5分", "10分", "30分"},
                new int[]{15, 30, 45, 60, 120, 300, 600, 1800},
                4,
                false,
                new Runnable() { @Override public void run() { highlightCamCfgButtons(); } }, 1);
        TextView intervalTip = UiStyle.createSubtleText(this,
                "支持 15/30/45 秒高频抓拍（适合开会、看展）；140mAh 电池日常建议 60秒～2分钟更省电。");
        LinearLayout.LayoutParams itlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        itlp.setMargins(0, dp(4), 0, 0);
        hwCard.addView(intervalTip, itlp);

        addCamOptionRow(hwCard, "攒批蓝牙传图张数（机身快存满会自动提前蓝牙传图）", camBatchButtons,
                new String[]{"3张", "6张", "10张", "20张"},
                new int[]{3, 6, 10, 20},
                new Runnable() { @Override public void run() { highlightCamCfgButtons(); } }, 2);

        addCamOptionGrid(hwCard, "拍摄分辨率（清晰度 / 离线存图数量）", camFrameButtons,
                new String[]{"省流\n1024×768", "均衡（推荐）\n1280×1024", "高清\n1600×1200"},
                new int[]{0, 1, 2},
                3,
                true,
                new Runnable() { @Override public void run() { highlightCamCfgButtons(); } }, 3);
        camFrameDescText = new TextView(this);
        camFrameDescText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        camFrameDescText.setTextColor(UiStyle.TEXT_SECONDARY);
        camFrameDescText.setLineSpacing(dp(2), 1f);
        camFrameDescText.setBackground(UiStyle.rounded(this, UiStyle.BG_SUBTLE, UiStyle.BORDER, 1, 8));
        camFrameDescText.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams fdlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fdlp.setMargins(0, dp(6), 0, 0);
        hwCard.addView(camFrameDescText, fdlp);

        addCamOptionRow(hwCard, "JPEG 画质", camQualityButtons,
                new String[]{"高清", "标准", "省流"},
                new int[]{12, 14, 20},
                new Runnable() { @Override public void run() { highlightCamCfgButtons(); } }, 4);
        addCamOptionRow(hwCard, "静止画面去重灵敏度", camDiffButtons,
                new String[]{"关闭", "高敏", "标准", "省电"},
                new int[]{0, 6, 11, 18},
                new Runnable() { @Override public void run() { highlightCamCfgButtons(); } }, 5);

        LinearLayout stealthRow = new LinearLayout(this);
        stealthRow.setOrientation(LinearLayout.HORIZONTAL);
        stealthRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams srlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        srlp.setMargins(0, dp(10), 0, dp(8));
        TextView stealthLbl = new TextView(this);
        stealthLbl.setText("隐身模式（定时拍照与蓝牙同步不亮 LED 灯）");
        stealthLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        stealthLbl.setTextColor(UiStyle.TEXT_PRIMARY);
        stealthRow.addView(stealthLbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        camLedStealthSwitch = new Switch(this);
        camLedStealthSwitch.setChecked(initCfg.isCamCfgLedStealth());
        stealthRow.addView(camLedStealthSwitch);
        hwCard.addView(stealthRow, srlp);

        Button saveHwBtn = UiStyle.createPrimaryButton(this, "保存相机参数（下次蓝牙自动下发）");
        saveHwBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean stealth = camLedStealthSwitch == null || camLedStealthSwitch.isChecked();
                AppConfig.get(SetupActivity.this).saveCamRemoteConfig(
                        pendingCamIntervalSec,
                        pendingCamBatchSize,
                        pendingCamFrameSize,
                        pendingCamQuality,
                        pendingCamDiff,
                        stealth,
                        true);
                refreshVisionPhotoAndCamCfgUi();
                Toast.makeText(SetupActivity.this,
                        "已保存相机参数，下次蓝牙连上相机将自动写入生效",
                        Toast.LENGTH_LONG).show();
            }
        });
        hwCard.addView(saveHwBtn);
        root.addView(hwCard, UiStyle.cardParams(this));

        // Card 5: Camera Firmware Bluetooth OTA Upgrade (Scheme B dual-partition)
        LinearLayout otaCard = UiStyle.createCard(this);
        otaCard.addView(UiStyle.createCardTitle(this, "相机固件无线升级（蓝牙 OTA）"));
        TextView otaTip = UiStyle.createSubtleText(this,
                "纯蓝牙双分区安全升级（升级中断自动保留旧固件，约 50～70 秒）。升级前请确保相机插电或电量 ≥ 40%。");
        LinearLayout.LayoutParams otlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        otlp.setMargins(0, dp(4), 0, dp(6));
        otaCard.addView(otaTip, otlp);

        camOtaStatusText = UiStyle.createSubtleText(this, "");
        LinearLayout.LayoutParams oslp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        oslp.setMargins(0, 0, 0, dp(10));
        otaCard.addView(camOtaStatusText, oslp);

        LinearLayout otaBtnRow = new LinearLayout(this);
        otaBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        camOtaCheckBtn = UiStyle.createTonalButton(this, "检查最新固件");
        camOtaCheckBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runCheckCamFirmware();
            }
        });
        camOtaFlashBtn = UiStyle.createPrimaryButton(this, "立即蓝牙升级");
        camOtaFlashBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runPushCamFirmwareNow();
            }
        });
        LinearLayout.LayoutParams ob1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ob1.setMargins(0, 0, dp(6), 0);
        LinearLayout.LayoutParams ob2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ob2.setMargins(dp(6), 0, 0, 0);
        otaBtnRow.addView(camOtaCheckBtn, ob1);
        otaBtnRow.addView(camOtaFlashBtn, ob2);
        otaCard.addView(otaBtnRow);
        root.addView(otaCard, UiStyle.cardParams(this));

        refreshVisionPhotoAndCamCfgUi();
        return root;
    }

    private void addCamOptionRow(
            LinearLayout parent,
            String label,
            final java.util.List<Button> bucket,
            String[] labels,
            final int[] values,
            final Runnable onSelect,
            final int fieldKind) {
        addCamOptionGrid(parent, label, bucket, labels, values, labels.length, false, onSelect, fieldKind);
    }

    private void addCamOptionGrid(
            LinearLayout parent,
            String label,
            final java.util.List<Button> bucket,
            String[] labels,
            final int[] values,
            int columns,
            boolean twoLine,
            final Runnable onSelect,
            final int fieldKind) {
        TextView tv = UiStyle.createSubtleText(this, label);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.setMargins(0, dp(8), 0, dp(4));
        parent.addView(tv, tlp);

        bucket.clear();
        int cols = Math.max(1, columns);
        for (int start = 0; start < labels.length; start += cols) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.setMargins(0, start == 0 ? 0 : dp(5), 0, 0);
            for (int c = 0; c < cols; c++) {
                int i = start + c;
                if (i >= labels.length) {
                    View spacer = new View(this);
                    LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(0, 0, 1f);
                    slp.setMargins(c == 0 ? 0 : dp(4), 0, 0, 0);
                    row.addView(spacer, slp);
                    continue;
                }
                final int val = values[i];
                Button btn = UiStyle.createChipButton(this, labels[i]);
                if (twoLine) {
                    btn.setSingleLine(false);
                    btn.setMaxLines(2);
                    btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                    btn.setGravity(Gravity.CENTER);
                    btn.setPadding(dp(4), dp(6), dp(4), dp(6));
                    btn.setLineSpacing(dp(1), 1f);
                }
                btn.setTag(Integer.valueOf(val));
                btn.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (fieldKind == 1) pendingCamIntervalSec = val;
                        else if (fieldKind == 2) pendingCamBatchSize = val;
                        else if (fieldKind == 3) pendingCamFrameSize = val;
                        else if (fieldKind == 4) pendingCamQuality = val;
                        else if (fieldKind == 5) pendingCamDiff = val;
                        if (onSelect != null) onSelect.run();
                    }
                });
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                blp.setMargins(c == 0 ? 0 : dp(4), 0, 0, 0);
                row.addView(btn, blp);
                bucket.add(btn);
            }
            parent.addView(row, rlp);
        }
    }

    private void styleOptionChip(Button b, boolean selected) {
        if (selected) {
            b.setBackground(UiStyle.rounded(this, UiStyle.PRIMARY, UiStyle.PRIMARY, 1, 10));
            b.setTextColor(0xFFFFFFFF);
        } else {
            b.setBackground(UiStyle.rounded(this, UiStyle.BG_SUBTLE, UiStyle.BORDER, 1, 10));
            b.setTextColor(UiStyle.TEXT_PRIMARY);
        }
    }

    private void highlightCamCfgButtons() {
        for (Button b : camIntervalButtons) {
            styleOptionChip(b, Integer.valueOf(pendingCamIntervalSec).equals(b.getTag()));
        }
        for (Button b : camBatchButtons) {
            styleOptionChip(b, Integer.valueOf(pendingCamBatchSize).equals(b.getTag()));
        }
        for (Button b : camFrameButtons) {
            styleOptionChip(b, Integer.valueOf(pendingCamFrameSize).equals(b.getTag()));
        }
        for (Button b : camQualityButtons) {
            styleOptionChip(b, Integer.valueOf(pendingCamQuality).equals(b.getTag()));
        }
        for (Button b : camDiffButtons) {
            styleOptionChip(b, Integer.valueOf(pendingCamDiff).equals(b.getTag()));
        }
        if (camFrameDescText != null) {
            String p0 = (pendingCamFrameSize == 0 ? "▸ " : "  ")
                    + "省流 (XGA 1024×768 · 约80万像素)：单张约40–65KB，双分区闪存离线约存15–22张；传图最快最省电，适合日常随手拍。";
            String p1 = (pendingCamFrameSize == 1 ? "▸ " : "  ")
                    + "均衡 (SXGA 1280×1024 · 约130万像素 · 推荐)：单张约70–105KB，离线约存9–14张；文字清晰度与续航最平衡。";
            String p2 = (pendingCamFrameSize == 2 ? "▸ " : "  ")
                    + "高清 (UXGA 1600×1200 · 约200万像素)：单张约110–160KB，离线约存6–9张；适合密字白板/PPT/书页，传图与满存触发更频。";
            camFrameDescText.setText(p0 + "\n" + p1 + "\n" + p2);
        }
    }

    private void showCameraUsageGuideDialog() {
        LinearLayout card = UiStyle.createDialogCard(
                this,
                "随身相机 · 按钮与指示灯说明",
                "M5Stack Timer Camera X · 纯蓝牙双分区版");
        ScrollView sv = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);

        addGuideSection(body, "一、侧面按钮怎么用（整机唯一按键）",
                "• 按住 1～1.5 秒松开（手动抓拍 + 立即蓝牙传图）\n"
                        + "  电池休眠时是硬件彻底断电，轻点太短可能来不及上电。按住看到蓝灯亮 1 下后松手，相机会强制拍 1 张（跳过静止去重）并立刻连手机蓝牙传图；未绑定或连不上时会自动进入 25～60 秒慢闪配对窗口。\n\n"
                        + "• 醒着期间再按第 2 下（蓝牙配对 / 固件升级窗口）\n"
                        + "  先按 1 下看到蓝灯闪 1 下醒来，趁 2～3 秒内再按 1 下，蓝灯转为规律慢闪 60 秒，可在手机 App 一键重新绑定手机或蓝牙升级固件。\n\n"
                        + "• 不用时怎么关机？\n"
                        + "  没有传统关机键，拍完自动进入 2µA 断电休眠（几乎不耗电）。摘下扣放桌面或镜头朝下即可，全黑/静止画面会自动去重丢弃。");

        addGuideSection(body, "二、正面蓝灯怎么亮（灯语对照）",
                "• 平时完全不亮：正常工作中\n"
                        + "  默认开启了「隐身模式」，定时自动抓拍和后台蓝牙传图时故意不闪灯避免尴尬。如需观察每次抓拍，可关闭下方隐身模式开关。\n\n"
                        + "• 闪 1 下：收到按键唤醒，已完成抓拍并存入机身闪存。\n"
                        + "• 连闪 2 下：照片已成功通过蓝牙传到手机并清空机身缓存。\n"
                        + "• 连闪 3 下：首次蓝牙绑定手机成功！\n"
                        + "• 规律慢闪（约每 0.4 秒）：等待手机蓝牙绑定、手动拉取或固件升级。\n"
                        + "• 快速交替闪烁：正在通过蓝牙无线写入新固件，请勿断电！\n"
                        + "• 连闪 4 下：固件校验成功，正在自动重启切换到新版本！\n"
                        + "• 连闪 5 下：机身存储异常，请插电脑 USB 检查。\n"
                        + "• 按下去完全不亮：内置 140mAh 电池已没电触发低压保护，插 Type-C 充电即自动恢复并传图。");

        addGuideSection(body, "三、什么时候会自动连手机蓝牙传图？",
                "只要保持手机系统蓝牙开启（无需开个人热点），满足任一条件相机就会自动回连传图：\n"
                        + "1. 攒够「攒批蓝牙传图张数」；\n"
                        + "2. 机身存储接近存满（剩余 < 300KB 或占用 ≥ 72%）会自动提前蓝牙传图腾空间，避免旧图被覆盖；\n"
                        + "3. 插上 Type-C 充电；\n"
                        + "4. 手动按住侧键 1～1.5 秒；\n"
                        + "5. 断电重启后尚未校准时钟。");

        addGuideSection(body, "四、佩戴与无线升级小贴士",
                "• 佩戴方向：镜头圆孔朝上、Type-C 充电口朝下，画面自动正立。\n"
                        + "• 手机蓝牙无线升级：当前为纯蓝牙双分区固件（约 1.1MB 离线存图空间），以后新固件直接在下方「检查最新固件 → 立即蓝牙升级」无线更新即可。");

        sv.addView(body);
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(400));
        svLp.setMargins(0, dp(8), 0, dp(10));
        card.addView(sv, svLp);

        Button closeBtn = UiStyle.createPrimaryButton(this, "我知道了");
        card.addView(closeBtn);
        final AlertDialog dlg = UiStyle.showCardDialog(this, card);
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dlg.dismiss();
            }
        });
    }

    private void addGuideSection(LinearLayout parent, String title, String content) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(UiStyle.rounded(this, UiStyle.BG_SUBTLE, UiStyle.BORDER, 1, 10));
        box.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.setMargins(0, 0, 0, dp(10));

        TextView tvTitle = new TextView(this);
        tvTitle.setText(title);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tvTitle.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        tvTitle.setTextColor(UiStyle.TEXT_PRIMARY);
        box.addView(tvTitle);

        TextView tvBody = new TextView(this);
        tvBody.setText(content);
        tvBody.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tvBody.setTextColor(UiStyle.TEXT_SECONDARY);
        tvBody.setLineSpacing(dp(2), 1.05f);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.setMargins(0, dp(6), 0, 0);
        box.addView(tvBody, tlp);

        parent.addView(box, blp);
    }

    private void refreshVisionPhotoAndCamCfgUi() {
        AppConfig cfg = AppConfig.get(this);
        String retMode = cfg.getVisionPhotoRetention();
        for (Button b : visionRetentionButtons) {
            styleOptionChip(b, retMode.equals(b.getTag()));
        }
        if (visionPhotoStatsText != null) {
            java.util.List<VisionRelayManager.StoredVisionPhoto> all =
                    VisionRelayManager.listAllStoredPhotos(VisionRelayService.getQueueDir(this));
            int pendingCnt = 0;
            int archivedCnt = 0;
            long totalBytes = 0L;
            for (VisionRelayManager.StoredVisionPhoto p : all) {
                if (p.archived) archivedCnt++;
                else pendingCnt++;
                if (p.jpegFile != null && p.jpegFile.exists()) totalBytes += p.jpegFile.length();
            }
            String sizeStr = totalBytes >= 1024L * 1024L
                    ? String.format(Locale.US, "%.1f MB", totalBytes / (1024.0 * 1024.0))
                    : ((totalBytes / 1024L) + " KB");
            visionPhotoStatsText.setText("当前手机端存有 " + all.size() + " 张照片（待提炼 "
                    + pendingCnt + " 张 · 已提炼保留 " + archivedCnt + " 张 · " + sizeStr
                    + "）\n当前策略：" + AppConfig.visionRetentionLabel(retMode));
        }
        if (camRemoteCfgStatusText != null) {
            if (cfg.isCamCfgPendingSync()) {
                camRemoteCfgStatusText.setText("状态：有新参数待下发（下次蓝牙连上相机自动写入）");
                camRemoteCfgStatusText.setTextColor(UiStyle.PRIMARY_TEXT);
            } else if (cfg.getCamCfgSyncedMs() > 0L) {
                String ts = new java.text.SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)
                        .format(new java.util.Date(cfg.getCamCfgSyncedMs()));
                camRemoteCfgStatusText.setText("状态：已于 " + ts + " 通过蓝牙同步到相机");
                camRemoteCfgStatusText.setTextColor(UiStyle.TEXT_SECONDARY);
            } else {
                camRemoteCfgStatusText.setText("状态：默认参数（2分钟拍1张 · 攒6张蓝牙传图 · 隐身灯开）");
                camRemoteCfgStatusText.setTextColor(UiStyle.TEXT_SECONDARY);
            }
        }
        highlightCamCfgButtons();
        refreshCamOtaCardUi();
    }

    private void refreshCamOtaCardUi() {
        if (camOtaStatusText == null) return;
        AppConfig cfg = AppConfig.get(this);
        int fwCode = cfg.getVisionCamFwVerCode();
        String fwName = cfg.getVisionCamFwVerName();
        boolean otaOk = cfg.isVisionCamOtaSupported();
        StringBuilder sb = new StringBuilder();
        if (fwCode > 0) {
            sb.append("当前相机固件：v").append(fwName.isEmpty() ? ("#" + fwCode) : fwName)
                    .append("（Code ").append(fwCode).append("）")
                    .append(otaOk ? " · 支持蓝牙无线升级" : " · 旧版单分区（需 USB 升一次）");
        } else {
            sb.append("当前相机固件：尚未上报版本（连一次蓝牙后自动识别）");
        }
        if (cfg.hasPendingCamOta()) {
            sb.append("\n已缓存新固件：v").append(cfg.getPendingCamOtaVerName())
                    .append("（Code ").append(cfg.getPendingCamOtaVerCode()).append("）· 可点击「立即蓝牙升级」");
        }
        camOtaStatusText.setText(sb.toString());
        if (camOtaFlashBtn != null) {
            camOtaFlashBtn.setEnabled(cfg.hasPendingCamOta());
            camOtaFlashBtn.setAlpha(cfg.hasPendingCamOta() ? 1f : 0.55f);
        }
    }

    private void runCheckCamFirmware() {
        if (camOtaCheckBtn != null) camOtaCheckBtn.setEnabled(false);
        Toast.makeText(this, "正在检查最新相机固件...", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final CameraFirmwareUpdater.CheckResult cr =
                            CameraFirmwareUpdater.checkLatestFirmware(SetupActivity.this);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (camOtaCheckBtn != null) camOtaCheckBtn.setEnabled(true);
                            if (isFinishing() || isDestroyed()) return;
                            String sizeStr = VisionBluetoothProtocol.formatBytesCompact(cr.info.sizeBytes);
                            String body = cr.message
                                    + "\n固件大小：" + sizeStr
                                    + (cr.info.changelog.isEmpty() ? "" : ("\n\n说明：\n" + cr.info.changelog));
                            AlertDialog.Builder b = new AlertDialog.Builder(SetupActivity.this)
                                    .setTitle("相机固件检查")
                                    .setMessage(body)
                                    .setNegativeButton("关闭", null);
                            b.setPositiveButton(cr.hasUpdate ? "下载新固件" : "仍下载缓存",
                                    new DialogInterface.OnClickListener() {
                                        @Override
                                        public void onClick(DialogInterface dialog, int which) {
                                            runDownloadCamFirmware(cr.info);
                                        }
                                    });
                            b.show();
                        }
                    });
                } catch (final Exception ex) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (camOtaCheckBtn != null) camOtaCheckBtn.setEnabled(true);
                            if (isFinishing() || isDestroyed()) return;
                            Toast.makeText(SetupActivity.this,
                                    "检查失败：" + ex.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }, "cam-fw-check").start();
    }

    private void runDownloadCamFirmware(final CameraFirmwareUpdater.FirmwareInfo info) {
        LinearLayout card = UiStyle.createDialogCard(this, "下载相机固件", "v" + info.versionName);
        final TextView msgTv = UiStyle.createSubtleText(this, "正在从 GitHub 下载并校验 MD5 / SHA-256...");
        card.addView(msgTv);
        final AlertDialog dlg = UiStyle.showCardDialog(this, card);
        dlg.setCancelable(false);

        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    CameraFirmwareUpdater.downloadAndStageFirmware(
                            SetupActivity.this,
                            info,
                            new WebDavClient.ProgressListener() {
                                @Override
                                public void onProgress(final long done, final long total) {
                                    runOnUiThread(new Runnable() {
                                        @Override
                                        public void run() {
                                            if (total > 0) {
                                                int pct = (int) Math.min(100, done * 100L / total);
                                                msgTv.setText("下载中 " + pct + "% ("
                                                        + VisionBluetoothProtocol.formatBytesCompact(done)
                                                        + " / " + VisionBluetoothProtocol.formatBytesCompact(total) + ")");
                                            }
                                        }
                                    });
                                }
                            });
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            dlg.dismiss();
                            refreshCamOtaCardUi();
                            Toast.makeText(SetupActivity.this,
                                    "固件校验通过！唤醒相机（或插电）后点「立即蓝牙升级」", Toast.LENGTH_LONG).show();
                        }
                    });
                } catch (final Exception ex) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            dlg.dismiss();
                            Toast.makeText(SetupActivity.this,
                                    "下载失败：" + ex.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }, "cam-fw-dl").start();
    }

    private void runPushCamFirmwareNow() {
        if (!VisionBluetoothRelay.hasScanPermission(this)) {
            requestPermissions(VisionBluetoothRelay.requiredPermissions(), REQ_PERM_VISION_BT);
            return;
        }
        AppConfig cfg = AppConfig.get(this);
        if (!cfg.hasPendingCamOta()) {
            Toast.makeText(this, "请先点击「检查最新固件」并下载固件", Toast.LENGTH_SHORT).show();
            return;
        }
        LinearLayout card = UiStyle.createDialogCard(
                this,
                "蓝牙无线升级相机固件",
                "目标 v" + cfg.getPendingCamOtaVerName());
        final TextView msgTv = UiStyle.createSubtleText(
                this, "等待相机自动连入蓝牙…\n请按住相机侧键约 1 秒（看到蓝灯亮 1 下后松手），相机会在 2～3 秒内自动连上手机并开始无线升级（全程约 50～70 秒，期间请保持屏幕开启且勿断电）。");
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.setMargins(0, dp(4), 0, dp(12));
        card.addView(msgTv, mlp);

        Button cancelBtn = UiStyle.createTonalButton(this, "取消等待");
        card.addView(cancelBtn);

        final AlertDialog dlg = UiStyle.showCardDialog(this, card);
        dlg.setCancelable(false);
        final java.util.concurrent.atomic.AtomicBoolean finished =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        final java.util.concurrent.atomic.AtomicBoolean transferStarted =
                new java.util.concurrent.atomic.AtomicBoolean(false);

        final Runnable finishUi = new Runnable() {
            @Override
            public void run() {
                VisionRelayService.disarmInteractiveOta();
                if (!isFinishing() && !isDestroyed()) {
                    try { dlg.dismiss(); } catch (Exception ignored) {}
                    refreshVisionPhotoAndCamCfgUi();
                    updateVisionRelayCardUi();
                }
            }
        };

        cancelBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finished.set(true);
                finishUi.run();
                Toast.makeText(SetupActivity.this, "已取消本次升级等待", Toast.LENGTH_SHORT).show();
            }
        });

        final VisionBluetoothProtocol.OtaPayload payload = CameraFirmwareUpdater.loadPendingOtaPayload(
                SetupActivity.this,
                new VisionBluetoothProtocol.OtaProgressListener() {
                    @Override
                    public void onOtaProgress(long written, long total, final String text) {
                        transferStarted.set(true);
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (!finished.get()) {
                                    msgTv.setText(text);
                                }
                            }
                        });
                    }
                });
        if (payload == null) {
            finished.set(true);
            finishUi.run();
            Toast.makeText(SetupActivity.this, "本地缓存固件已失效，请重新下载", Toast.LENGTH_LONG).show();
            return;
        }

        // Arm passive Bluetooth receiver so a SINGLE button press (or next wake) upgrades seamlessly!
        VisionRelayService.armInteractiveOta(
                SetupActivity.this,
                payload,
                new VisionBluetoothRelay.OtaSessionCallback() {
                    @Override
                    public void onOtaFinished(final VisionBluetoothRelay.ConnectResult res) {
                        if (!finished.compareAndSet(false, true)) return;
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                finishUi.run();
                                Toast.makeText(SetupActivity.this, res.message, Toast.LENGTH_LONG).show();
                            }
                        });
                    }
                });

        // Idle wait timeout guard (90s only if camera never started connecting/transferring)
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override
            public void run() {
                if (transferStarted.get() || !finished.compareAndSet(false, true)) return;
                finishUi.run();
                Toast.makeText(SetupActivity.this,
                        "等待超时（90 秒内未检测到相机蓝牙连接）：请确认相机有电并按住侧键 1 秒后再试",
                        Toast.LENGTH_LONG).show();
            }
        }, 90000L);
    }

    private void confirmClearVisionPhotos() {
        new AlertDialog.Builder(this)
                .setTitle("清空随身相机照片")
                .setMessage("将删除手机端所有暂存和保留的随身相机照片（已生成的视觉日记 Markdown 不受影响），确定清空吗？")
                .setPositiveButton("确定清空", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        int n = VisionRelayManager.clearAllStoredPhotos(
                                VisionRelayService.getQueueDir(SetupActivity.this));
                        refreshVisionPhotoAndCamCfgUi();
                        updateVisionRelayCardUi();
                        Toast.makeText(SetupActivity.this, "已清空 " + n + " 张照片", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void showVisionPhotoGalleryDialog() {
        final java.util.List<VisionRelayManager.StoredVisionPhoto> photos =
                VisionRelayManager.listAllStoredPhotos(VisionRelayService.getQueueDir(this));
        if (photos.isEmpty()) {
            Toast.makeText(this, "当前手机端还没有保存的随身相机照片", Toast.LENGTH_SHORT).show();
            return;
        }
        LinearLayout card = UiStyle.createDialogCard(
                this,
                "随身相机已传照片 (" + photos.size() + " 张)",
                "点任意缩略图查看大图或单独删除");
        ScrollView sv = new ScrollView(this);
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);

        final java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat("MM-dd HH:mm", Locale.CHINA);
        final AlertDialog[] holder = new AlertDialog[1];

        int cols = 3;
        int limit = Math.min(photos.size(), 60);
        for (int i = 0; i < limit; i += cols) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.setMargins(0, 0, 0, dp(8));
            for (int c = 0; c < cols; c++) {
                int idx = i + c;
                LinearLayout cell = new LinearLayout(this);
                cell.setOrientation(LinearLayout.VERTICAL);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                clp.setMargins(c == 0 ? 0 : dp(4), 0, c == cols - 1 ? 0 : dp(4), 0);
                if (idx < limit) {
                    final VisionRelayManager.StoredVisionPhoto p = photos.get(idx);
                    cell.setBackground(UiStyle.rounded(this, UiStyle.BG_SUBTLE, UiStyle.BORDER, 1, 8));
                    cell.setPadding(dp(4), dp(4), dp(4), dp(4));

                    android.widget.ImageView iv = new android.widget.ImageView(this);
                    iv.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
                    try {
                        android.graphics.BitmapFactory.Options opts = new android.graphics.BitmapFactory.Options();
                        opts.inSampleSize = 4;
                        android.graphics.Bitmap bmp = android.graphics.BitmapFactory.decodeFile(
                                p.jpegFile.getAbsolutePath(), opts);
                        if (bmp != null) iv.setImageBitmap(bmp);
                    } catch (Exception ignored) {
                    }
                    cell.addView(iv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(82)));

                    TextView cap = new TextView(this);
                    String timeStr = p.displayTimeMs() > 0L ? fmt.format(new java.util.Date(p.displayTimeMs())) : "";
                    cap.setText((p.archived ? "已提炼 " : "待提炼 ") + timeStr);
                    cap.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
                    cap.setTextColor(p.archived ? UiStyle.TEXT_MUTED : UiStyle.PRIMARY_TEXT);
                    cap.setMaxLines(1);
                    cell.addView(cap);

                    cell.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            showSingleVisionPhotoDialog(p, new Runnable() {
                                @Override
                                public void run() {
                                    if (holder[0] != null) holder[0].dismiss();
                                    refreshVisionPhotoAndCamCfgUi();
                                    updateVisionRelayCardUi();
                                    showVisionPhotoGalleryDialog();
                                }
                            });
                        }
                    });
                }
                row.addView(cell, clp);
            }
            grid.addView(row, rlp);
        }

        sv.addView(grid);
        LinearLayout.LayoutParams svLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(380));
        svLp.setMargins(0, dp(8), 0, dp(10));
        card.addView(sv, svLp);

        Button closeBtn = UiStyle.createTonalButton(this, "关闭");
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (holder[0] != null) holder[0].dismiss();
            }
        });
        card.addView(closeBtn);
        holder[0] = UiStyle.showCardDialog(this, card);
    }

    private void showSingleVisionPhotoDialog(
            final VisionRelayManager.StoredVisionPhoto photo,
            final Runnable onDeleted) {
        String timeStr = photo.displayTimeMs() > 0L
                ? new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
                        .format(new java.util.Date(photo.displayTimeMs()))
                : "";
        String batStr = (photo.meta != null && photo.meta.batteryMv > 0)
                ? (" · 电量 " + VisionBluetoothProtocol.estimateBatteryPercent(photo.meta.batteryMv) + "%")
                : "";
        LinearLayout card = UiStyle.createDialogCard(
                this,
                photo.archived ? "已提炼保留照片" : "待提炼照片",
                timeStr + batStr);

        android.widget.ImageView iv = new android.widget.ImageView(this);
        iv.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        try {
            android.graphics.BitmapFactory.Options opts = new android.graphics.BitmapFactory.Options();
            opts.inSampleSize = 2;
            android.graphics.Bitmap bmp = android.graphics.BitmapFactory.decodeFile(
                    photo.jpegFile.getAbsolutePath(), opts);
            if (bmp != null) iv.setImageBitmap(bmp);
        } catch (Exception ignored) {
        }
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(280));
        ilp.setMargins(0, dp(8), 0, dp(10));
        card.addView(iv, ilp);

        final AlertDialog[] holder = new AlertDialog[1];
        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        Button delBtn = UiStyle.createTonalButton(this, "删除这张");
        delBtn.setTextColor(UiStyle.ERR_TEXT);
        delBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                VisionRelayManager.deleteStoredPhoto(photo);
                if (holder[0] != null) holder[0].dismiss();
                Toast.makeText(SetupActivity.this, "已删除照片", Toast.LENGTH_SHORT).show();
                if (onDeleted != null) onDeleted.run();
            }
        });
        Button closeBtn = UiStyle.createPrimaryButton(this, "关闭");
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (holder[0] != null) holder[0].dismiss();
            }
        });
        LinearLayout.LayoutParams b1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        b1.setMargins(0, 0, dp(6), 0);
        LinearLayout.LayoutParams b2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        b2.setMargins(dp(6), 0, 0, 0);
        btnRow.addView(delBtn, b1);
        btnRow.addView(closeBtn, b2);
        card.addView(btnRow);
        holder[0] = UiStyle.showCardDialog(this, card);
    }

    private LinearLayout buildSettingsSyncSubPage() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        // Top compact status bar for all 3 sync/push methods
        LinearLayout overviewCard = UiStyle.createCard(this);
        overviewCard.addView(UiStyle.createCardTitle(this, "同步方式连接状态"));
        syncMethodSummaryText = UiStyle.createSubtleText(this, "");
        LinearLayout.LayoutParams oslp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        oslp.setMargins(0, dp(4), 0, dp(8));
        overviewCard.addView(syncMethodSummaryText, oslp);

        LinearLayout methodTrack = createSegmentedTrack();
        String[][] methods = new String[][]{
                {"lan", "局域网 / Tailscale"},
                {"cloud", "坚果云 / WebDAV"},
                {"webhook", "外部 Webhook"}
        };
        syncMethodBtns.clear();
        syncMethodCards.clear();
        for (final String[] m : methods) {
            TextView seg = new TextView(this);
            seg.setText(m[1]);
            seg.setGravity(Gravity.CENTER);
            seg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            seg.setPadding(dp(4), dp(8), dp(4), dp(8));
            seg.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    applySyncMethodSelection(m[0]);
                }
            });
            syncMethodBtns.put(m[0], seg);
            methodTrack.addView(seg, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        overviewCard.addView(methodTrack);
        root.addView(overviewCard, UiStyle.cardParams(this));

        // Method 1: LAN / Tailscale Direct Sync
        LinearLayout lanCard = UiStyle.createCard(this);
        lanCard.addView(UiStyle.createCardTitle(this, "局域网 / Tailscale 直连桌面端"));
        TextView lanTip = UiStyle.createSubtleText(this,
                "同一 Wi-Fi 或 Tailscale 下直接把日报、语音与视觉日记传到电脑端知识库目录，无需经过云盘。");
        LinearLayout.LayoutParams ltlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ltlp.setMargins(0, dp(4), 0, dp(6));
        lanCard.addView(lanTip, ltlp);

        lanStatusText = UiStyle.createSubtleText(this, "");
        LinearLayout.LayoutParams lslp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lslp.setMargins(0, 0, 0, dp(4));
        lanCard.addView(lanStatusText, lslp);

        lanUrlInput = UiStyle.addLabeledInput(
                this, lanCard, "桌面端地址（局域网或 Tailscale IP）", "http://192.168.0.100:19828",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        lanTokenInput = UiStyle.addLabeledInput(
                this, lanCard, "鉴权 Token（可选）", "留空表示无 Token 或保持已保存值",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        lanTargetDirInput = UiStyle.addLabeledInput(
                this, lanCard, "同步总根目录（自动分 通知日记 / 语音日记 / 随身相机 / 随手拍）", "留空默认 raw/sources，其下自动按类型与年月分目录",
                InputType.TYPE_CLASS_TEXT);

        LinearLayout lanBtnRow1 = new LinearLayout(this);
        lanBtnRow1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lb1p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lb1p.setMargins(0, dp(10), 0, dp(8));
        Button testLanBtn = UiStyle.createTonalButton(this, "测试直连 / 选目录");
        testLanBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { runTestLanAndPickFolder(); }
        });
        busyLockButtons.add(testLanBtn);
        Button saveLanBtn = UiStyle.createPrimaryButton(this, "保存局域网配置");
        saveLanBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                saveLanFromUi();
                refreshSyncMethodOverview();
            }
        });
        LinearLayout.LayoutParams lh1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lh1.setMargins(0, 0, dp(5), 0);
        LinearLayout.LayoutParams lh2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lh2.setMargins(dp(5), 0, 0, 0);
        lanBtnRow1.addView(testLanBtn, lh1);
        lanBtnRow1.addView(saveLanBtn, lh2);
        lanCard.addView(lanBtnRow1, lb1p);

        Button lanPairBtn = UiStyle.createSecondaryButton(this, "粘贴桌面配对串（一键绑定）");
        lanPairBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showArkMindPairingDialog(); }
        });
        lanCard.addView(lanPairBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        syncMethodCards.put("lan", lanCard);
        root.addView(lanCard, UiStyle.cardParams(this));

        // Method 2: WebDAV / Jianguoyun Cloud
        LinearLayout davCard = UiStyle.createCard(this);
        davCard.addView(UiStyle.createCardTitle(this, "坚果云 / WebDAV 云盘"));
        TextView davTip = UiStyle.createSubtleText(this,
                "建议新建专门目录（如 https://dav.jianguoyun.com/dav/ArkMind/），电脑端绑定同步到知识库。");
        LinearLayout.LayoutParams dtlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dtlp.setMargins(0, dp(4), 0, dp(2));
        davCard.addView(davTip, dtlp);

        webdavUrlInput = UiStyle.addLabeledInput(
                this, davCard, "WebDAV 目录地址", "https://dav.jianguoyun.com/dav/ArkMind/",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        webdavUserInput = UiStyle.addLabeledInput(
                this, davCard, "WebDAV 账号 / 邮箱", "example@qq.com",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        webdavPassInput = UiStyle.addLabeledInput(
                this, davCard, "第三方应用密码", "请输入应用密码",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);

        davCard.addView(UiStyle.createHairline(this, 10, 4));
        organizeByYmSwitch = addSwitchRow(
                davCard,
                "按年/月文件夹自动归档",
                "自动创建并上传到 YYYY/MM月/YYYY-MM-DD.md（如 2026/12月/2026-12-19.md）");
        organizeByYmSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                AppConfig.get(SetupActivity.this).setOrganizeByYearMonth(isChecked);
                updateWebdavPathPreview();
                refreshStatus();
            }
        });

        webdavPathPreviewText = UiStyle.createSubtleText(this, "");
        LinearLayout.LayoutParams wplp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wplp.setMargins(0, dp(4), 0, dp(2));
        davCard.addView(webdavPathPreviewText, wplp);

        LinearLayout davBtns = new LinearLayout(this);
        davBtns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams dblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dblp.setMargins(0, dp(12), 0, dp(4));

        Button testDavBtn = UiStyle.createTonalButton(this, "测试连接");
        testDavBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { runTestWebdav(); }
        });
        busyLockButtons.add(testDavBtn);
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        hl.setMargins(0, 0, dp(5), 0);
        davBtns.addView(testDavBtn, hl);

        Button saveDavBtn = UiStyle.createPrimaryButton(this, "保存云盘配置");
        saveDavBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                saveWebdavFromUi();
                refreshSyncMethodOverview();
            }
        });
        LinearLayout.LayoutParams hr = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        hr.setMargins(dp(5), 0, 0, 0);
        davBtns.addView(saveDavBtn, hr);
        davCard.addView(davBtns, dblp);
        syncMethodCards.put("cloud", davCard);
        root.addView(davCard, UiStyle.cardParams(this));

        // Method 3: External Webhook (Feishu / DingTalk / WeCom / Custom JSON)
        LinearLayout whCard = UiStyle.createCard(this);
        whCard.addView(UiStyle.createCardTitle(this, "外部 Webhook 通道"));
        TextView whTip = UiStyle.createSubtleText(this,
                "配置飞书、钉钉、企业微信群机器人或自定义 Webhook 地址（自动识别格式），具体推送开关请在「推送设置」中控制。");
        LinearLayout.LayoutParams whtlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        whtlp.setMargins(0, dp(4), 0, dp(6));
        whCard.addView(whTip, whtlp);

        webhookUrlInput = UiStyle.addLabeledInput(
                this, whCard, "Webhook URL", "https://open.feishu.cn/open-apis/bot/v2/hook/...",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        webhookSecretInput = UiStyle.addLabeledInput(
                this, whCard, "可选鉴权 Token / Secret（Bearer）", "留空表示无鉴权",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);

        LinearLayout whBtnRow = new LinearLayout(this);
        whBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        Button testWhBtn = UiStyle.createTonalButton(this, "发送测试推送");
        UiStyle.setLeadingIcon(this, testWhBtn, "send", 16, UiStyle.PRIMARY_TEXT);
        testWhBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final String url = webhookUrlInput.getText().toString().trim();
                final String sec = webhookSecretInput.getText().toString().trim();
                if (url.isEmpty()) {
                    Toast.makeText(SetupActivity.this, "请先填写 Webhook URL", Toast.LENGTH_SHORT).show();
                    return;
                }
                Toast.makeText(SetupActivity.this, "正在发送测试推送…", Toast.LENGTH_SHORT).show();
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        final WebhookPushClient.PushResult res = WebhookPushClient.pushMarkdownDirect(
                                url, sec,
                                "ArkMind 测试推送",
                                "### ArkMind 推送通道连通测试\n\n- 状态：连接正常\n- 说明：后续日报、语音与视觉日记将按推送设置发送至此通道。");
                        PushLogStore.record(SetupActivity.this,
                                VisionRelayManager.formatLocalDay(System.currentTimeMillis() / 1000L),
                                PushLogStore.CAT_WEBHOOK, PushLogStore.CH_WEBHOOK,
                                res.ok, "测试推送", res.message);
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                refreshPushLogPreview();
                                Toast.makeText(
                                        SetupActivity.this,
                                        res.ok ? ("✅ " + res.message) : ("❌ " + res.message),
                                        Toast.LENGTH_LONG).show();
                            }
                        });
                    }
                }).start();
            }
        });
        LinearLayout.LayoutParams whb1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        whb1.setMargins(0, 0, dp(5), 0);
        whBtnRow.addView(testWhBtn, whb1);

        Button saveWhBtn = UiStyle.createPrimaryButton(this, "保存 Webhook");
        saveWhBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String url = webhookUrlInput.getText().toString().trim();
                String sec = webhookSecretInput.getText().toString().trim();
                AppConfig cfg = AppConfig.get(SetupActivity.this);
                boolean en = !url.isEmpty() && (cfg.isWebhookEnabled() || (webhookEnableSwitch != null && webhookEnableSwitch.isChecked()));
                cfg.saveWebhookConfig(en, url, sec);
                refreshSyncMethodOverview();
                refreshPushLogPreview();
                Toast.makeText(SetupActivity.this, "Webhook 地址已保存", Toast.LENGTH_SHORT).show();
            }
        });
        LinearLayout.LayoutParams whb2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        whb2.setMargins(dp(5), 0, 0, 0);
        whBtnRow.addView(saveWhBtn, whb2);
        LinearLayout.LayoutParams whRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        whRowLp.setMargins(0, dp(12), 0, dp(4));
        whCard.addView(whBtnRow, whRowLp);
        syncMethodCards.put("webhook", whCard);
        root.addView(whCard, UiStyle.cardParams(this));

        applySyncMethodSelection(selectedSyncMethod);
        refreshSyncMethodOverview();
        return root;
    }

    private void applySyncMethodSelection(String methodKey) {
        selectedSyncMethod = syncMethodCards.containsKey(methodKey) ? methodKey : "lan";
        styleSegmentButtons(syncMethodBtns, selectedSyncMethod);
        for (Map.Entry<String, LinearLayout> e : syncMethodCards.entrySet()) {
            e.getValue().setVisibility(e.getKey().equals(selectedSyncMethod) ? View.VISIBLE : View.GONE);
        }
    }

    private void refreshSyncMethodOverview() {
        if (syncMethodSummaryText == null) return;
        AppConfig cfg = AppConfig.get(this);
        String lan = cfg.hasDesktopApi() ? "局域网已配" : "局域网未配";
        String dav = cfg.hasWebdav() ? "坚果云已配" : "坚果云未配";
        String wh = !cfg.getWebhookUrl().isEmpty() ? "Webhook已配" : "Webhook未配";
        syncMethodSummaryText.setText(lan + " · " + dav + " · " + wh);
    }

    private LinearLayout buildSettingsPushSubPage() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        // =====================================================================
        // Tier 1: Global Push Settings (Default Channels + Schedule + Logs)
        // =====================================================================
        LinearLayout globalCard = UiStyle.createCard(this);
        globalCard.addView(UiStyle.createCardTitle(this, "全局推送设置（所有模块默认遵循）"));

        // 1A. Default push channels
        syncChannelDescText = UiStyle.createSubtleText(this, "");
        LinearLayout.LayoutParams cdlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cdlp.setMargins(0, dp(4), 0, dp(6));
        globalCard.addView(syncChannelDescText, cdlp);

        lanSyncEnableSwitch = addSwitchRow(
                globalCard, "默认推送到局域网 / Tailscale", "直传到电脑端知识库目录");
        globalCard.addView(UiStyle.createHairline(this, 4, 4));
        cloudSyncEnableSwitch = addSwitchRow(
                globalCard, "默认推送到坚果云 / WebDAV", "同步至云盘目录作为跨设备备份");
        globalCard.addView(UiStyle.createHairline(this, 4, 4));
        lanFirstNoDupSwitch = addSwitchRow(
                globalCard, "局域网成功时跳过云盘（双开生效）", "关闭则同时双写备份");
        globalCard.addView(UiStyle.createHairline(this, 4, 4));
        webhookEnableSwitch = addSwitchRow(
                globalCard, "默认推送到外部 Webhook", "同步发送摘要到飞书 / 钉钉 / 企微群机器人");

        CompoundButton.OnCheckedChangeListener syncSwitchListener = new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                if (updatingSyncSwitches) return;
                applySyncChannelFromSwitches();
                refreshPushLogPreview();
            }
        };
        lanSyncEnableSwitch.setOnCheckedChangeListener(syncSwitchListener);
        cloudSyncEnableSwitch.setOnCheckedChangeListener(syncSwitchListener);
        lanFirstNoDupSwitch.setOnCheckedChangeListener(syncSwitchListener);
        webhookEnableSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                if (updatingPushSwitches) return;
                AppConfig cfg = AppConfig.get(SetupActivity.this);
                if (isChecked && cfg.getWebhookUrl().isEmpty()) {
                    Toast.makeText(SetupActivity.this, "请先在「同步方式 → 外部 Webhook」填写地址", Toast.LENGTH_SHORT).show();
                }
                cfg.setWebhookEnabled(isChecked);
                refreshPushLogPreview();
            }
        });

        // Quick link to Sync Methods + Push Log entry
        LinearLayout quickRow = new LinearLayout(this);
        quickRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams qrlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        qrlp.setMargins(0, dp(8), 0, dp(8));

        Button goSyncBtn = UiStyle.createTonalButton(this, "配置同步方式 ›");
        goSyncBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { switchSettingsSubTab(SUBSET_SYNC); }
        });
        LinearLayout.LayoutParams qb1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        qb1.setMargins(0, 0, dp(6), 0);
        quickRow.addView(goSyncBtn, qb1);

        Button viewLogBtn = UiStyle.createTonalButton(this, "查看推送日志 ›");
        viewLogBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showPushLogDialog(); }
        });
        LinearLayout.LayoutParams qb2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        qb2.setMargins(dp(6), 0, 0, 0);
        quickRow.addView(viewLogBtn, qb2);
        globalCard.addView(quickRow, qrlp);

        pushLogStatsText = UiStyle.createSubtleText(this, "");
        globalCard.addView(pushLogStatsText);

        globalCard.addView(UiStyle.createHairline(this, 10, 8));

        // 1B. Default Auto-Sync Schedule
        TextView schedTitle = new TextView(this);
        schedTitle.setText("默认推送周期");
        schedTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        schedTitle.setTypeface(Typeface.DEFAULT_BOLD);
        schedTitle.setTextColor(UiStyle.TEXT_PRIMARY);
        globalCard.addView(schedTitle);

        TextView schedSub = UiStyle.createSubtleText(this, "所有选择「跟随全局」的模块都会按以下节奏自动同步");
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.setMargins(0, dp(2), 0, dp(8));
        globalCard.addView(schedSub, slp);

        LinearLayout segRow = createSegmentedTrack();
        String[][] modes = new String[][]{
                {SyncScheduler.MODE_DAILY, "每日定时"},
                {SyncScheduler.MODE_INTERVAL, "固定间隔"},
                {SyncScheduler.MODE_OFF, "仅手动"}
        };
        modeSegmentBtns.clear();
        for (final String[] entry : modes) {
            TextView tv = new TextView(this);
            tv.setText(entry[1]);
            tv.setGravity(Gravity.CENTER);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            tv.setPadding(dp(6), dp(8), dp(6), dp(8));
            tv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    applySyncModeSelection(entry[0]);
                }
            });
            modeSegmentBtns.put(entry[0], tv);
            segRow.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        globalCard.addView(segRow);

        dailyPanel = new LinearLayout(this);
        dailyPanel.setOrientation(LinearLayout.VERTICAL);
        dailyPanel.setGravity(Gravity.CENTER);
        dailyPanel.setBackground(UiStyle.rippleRounded(
                this, UiStyle.BG_SUBTLE, UiStyle.BORDER, 1, 12, UiStyle.PRIMARY_RIPPLE));
        dailyPanel.setPadding(dp(16), dp(12), dp(16), dp(12));
        dailyClockValue = new TextView(this);
        dailyClockValue.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f);
        dailyClockValue.setTypeface(Typeface.DEFAULT_BOLD);
        dailyClockValue.setTextColor(UiStyle.PRIMARY);
        dailyPanel.addView(dailyClockValue);
        dailyPanel.addView(UiStyle.createSubtleText(this, "点击修改每天自动汇总并推送的时间"));
        dailyPanel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                new TimePickerDialog(
                        SetupActivity.this,
                        new TimePickerDialog.OnTimeSetListener() {
                            @Override
                            public void onTimeSet(TimePicker view, int hourOfDay, int minute) {
                                pendingDailyHour = hourOfDay;
                                pendingDailyMinute = minute;
                                updateScheduleControls();
                            }
                        },
                        pendingDailyHour,
                        pendingDailyMinute,
                        true).show();
            }
        });
        LinearLayout.LayoutParams dailyPlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dailyPlp.setMargins(0, dp(10), 0, 0);
        globalCard.addView(dailyPanel, dailyPlp);

        intervalPanel = new LinearLayout(this);
        intervalPanel.setOrientation(LinearLayout.VERTICAL);
        LinearLayout chipRow = new LinearLayout(this);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        int[] presetMins = new int[]{15, 30, 60, 120, 240};
        String[] presetNames = new String[]{"15分", "30分", "1小时", "2小时", "4小时"};
        for (int i = 0; i < presetMins.length; i++) {
            final int mins = presetMins[i];
            Button chip = UiStyle.createChipButton(this, presetNames[i]);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    intervalInput.setText(String.valueOf(mins));
                }
            });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i < presetMins.length - 1) clp.setMargins(0, 0, dp(4), 0);
            chipRow.addView(chip, clp);
        }
        intervalPanel.addView(chipRow);
        intervalInput = UiStyle.addLabeledInput(
                this, intervalPanel, "间隔分钟数（至少 15 分钟）", "例如 60", InputType.TYPE_CLASS_NUMBER);
        LinearLayout.LayoutParams intPlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        intPlp.setMargins(0, dp(10), 0, 0);
        globalCard.addView(intervalPanel, intPlp);

        manualPanel = new LinearLayout(this);
        manualPanel.setOrientation(LinearLayout.VERTICAL);
        manualPanel.setBackground(UiStyle.rounded(this, UiStyle.BG_SUBTLE, UiStyle.HAIRLINE, 1, 10));
        manualPanel.setPadding(dp(12), dp(10), dp(12), dp(10));
        manualPanel.addView(UiStyle.createSubtleText(this, "当前全局为仅手动同步，只在你主动点击同步或某模块单独覆盖了周期时运行。"));
        LinearLayout.LayoutParams manPlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        manPlp.setMargins(0, dp(10), 0, 0);
        globalCard.addView(manualPanel, manPlp);

        schedulePreviewText = UiStyle.createSubtleText(this, "");
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        spLp.setMargins(0, dp(8), 0, dp(6));
        globalCard.addView(schedulePreviewText, spLp);

        todoAutoOnSyncSwitch = addSwitchRow(
                globalCard,
                "每日自动同步时参考往日日报更新待办",
                "自动补全当日/当周待办，已完结事项不重复生成");
        todoAutoOnSyncSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                AppConfig.get(SetupActivity.this).setTodoAutoOnSync(isChecked);
            }
        });

        Button saveSchedBtn = UiStyle.createPrimaryButton(this, "保存全局推送周期");
        saveSchedBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                saveScheduleFromUi();
                refreshPushLogPreview();
            }
        });
        LinearLayout.LayoutParams sslp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sslp.setMargins(0, dp(8), 0, 0);
        globalCard.addView(saveSchedBtn, sslp);

        root.addView(globalCard, UiStyle.cardParams(this));

        // =====================================================================
        // Tier 2: Per-Module Independent Settings (Follow Global OR Override)
        // =====================================================================
        root.addView(UiStyle.createSectionCaption(this, "各模块独立推送（默认跟随全局，可按需覆盖）"));

        LinearLayout moduleTrack = createSegmentedTrack();
        String[][] modules = new String[][]{
                {AppConfig.MOD_DAILY, "通知日报"},
                {AppConfig.MOD_VOICE, "语音日记"},
                {AppConfig.MOD_CAMERA, "随身相机"},
                {AppConfig.MOD_SNAPSHOT, "随手拍"}
        };
        pushModuleBtns.clear();
        pushModuleCards.clear();
        modFollowGlobalSwitches.clear();
        modInheritHints.clear();
        modOverridePanels.clear();
        modLanSwitches.clear();
        modCloudSwitches.clear();
        modWebhookSwitches.clear();
        modTimingBtns.clear();

        for (final String[] mod : modules) {
            TextView seg = new TextView(this);
            seg.setText(mod[1]);
            seg.setGravity(Gravity.CENTER);
            seg.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            seg.setPadding(dp(4), dp(8), dp(4), dp(8));
            seg.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    applyPushModuleSelection(mod[0]);
                }
            });
            pushModuleBtns.put(mod[0], seg);
            moduleTrack.addView(seg, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        LinearLayout.LayoutParams mtLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mtLp.setMargins(0, dp(2), 0, dp(10));
        root.addView(moduleTrack, mtLp);

        // Module 1: 通知日报
        LinearLayout dailyCard = UiStyle.createCard(this);
        dailyCard.addView(UiStyle.createCardTitle(this, "通知日报（通知日记/YYYY-MM-DD.md）"));
        addModuleOverrideSection(dailyCard, AppConfig.MOD_DAILY, true, new String[][]{
                {"sync", "随全局周期"},
                {"manual", "仅手动同步"}
        });
        dailyCard.addView(UiStyle.createHairline(this, 8, 6));
        pushSummarySwitch = addSwitchRow(
                dailyCard, "每日总结", "按今日进展、未完成和明日安排汇总通知、小计与待办");
        dailyCard.addView(UiStyle.createHairline(this, 4, 4));
        pushWeatherStepsSwitch = addSwitchRow(
                dailyCard, "天气与身体状况", "记录当日天气实况、睡眠、步数、运动及健康通知");
        dailyCard.addView(UiStyle.createHairline(this, 4, 4));
        pushTodosSwitch = addSwitchRow(
                dailyCard, "今日待办", "包含当日待办与本周进行中待办");
        dailyCard.addView(UiStyle.createHairline(this, 4, 4));
        pushPhotosSwitch = addSwitchRow(
                dailyCard, "日常小计", "已识别提炼的日常小计与关键要点");
        dailyCard.addView(UiStyle.createHairline(this, 4, 4));
        pushMealsSwitch = addSwitchRow(
                dailyCard, "今日饮食", "三餐与额外饮食提炼记录");
        dailyCard.addView(UiStyle.createHairline(this, 4, 4));
        pushRawSwitch = addSwitchRow(
                dailyCard, "原始内容（收发明细）", "在日报末尾保留按会话整理的全部收发原文");
        dailyCard.addView(UiStyle.createHairline(this, 4, 4));
        pushStatsSwitch = addSwitchRow(
                dailyCard, "统计摘要", "消息条数、会话数量与每日记录统计");
        dailyCard.addView(UiStyle.createHairline(this, 4, 4));
        pushVoiceMergeSwitch = addSwitchRow(
                dailyCard, "附带今日语音摘录",
                "默认语音与通知分目录同步；开启后在日报中额外附带语音要点");

        Switch[] pushSwitches = new Switch[]{
                pushSummarySwitch, pushWeatherStepsSwitch, pushTodosSwitch,
                pushPhotosSwitch, pushMealsSwitch, pushRawSwitch, pushStatsSwitch
        };
        for (final Switch sw : pushSwitches) {
            sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                    onPushSectionToggleChanged(sw);
                }
            });
        }
        pushVoiceMergeSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                if (updatingPushSwitches) return;
                AppConfig.get(SetupActivity.this).setPushVoiceMergeIntoDigest(isChecked);
            }
        });
        pushModuleCards.put(AppConfig.MOD_DAILY, dailyCard);
        root.addView(dailyCard, UiStyle.cardParams(this));

        // Module 2: 语音日记
        LinearLayout voiceCard = UiStyle.createCard(this);
        voiceCard.addView(UiStyle.createCardTitle(this, "语音日记（语音日记/YYYY-MM-DD.md）"));
        addModuleOverrideSection(voiceCard, AppConfig.MOD_VOICE, true, new String[][]{
                {AppConfig.VOICE_PUSH_AUTO, "随日报自动"},
                {AppConfig.VOICE_PUSH_HOURLY, "每小时增量"},
                {AppConfig.VOICE_PUSH_MANUAL, "仅手动"}
        });
        voiceCard.addView(UiStyle.createHairline(this, 8, 6));
        pushVoiceSummarySwitch = addSwitchRow(
                voiceCard, "语音 AI 总结", "自动提炼当日谈话主题、关键结论与行动项");
        voiceCard.addView(UiStyle.createHairline(this, 4, 4));
        pushVoiceTranscriptSwitch = addSwitchRow(
                voiceCard, "完整语音原话（含说话人）", "保留按时间线与声纹说话人标注的逐句转写记录");
        voiceCard.addView(UiStyle.createHairline(this, 4, 4));
        pushVoiceSleepSwitch = addSwitchRow(
                voiceCard, "夜间睡眠声音报告", "包含夜间鼾声、梦话片段与声音分贝分析");
        voiceCard.addView(UiStyle.createHairline(this, 4, 4));
        pushVoiceSkillsSwitch = addSwitchRow(
                voiceCard, "技能卡片与专题纪要", "会议纪要、金句提炼等技能卡片自动写入电脑端");

        pushVoiceSummarySwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean c) {
                if (!updatingPushSwitches) AppConfig.get(SetupActivity.this).setPushVoiceSummary(c);
            }
        });
        pushVoiceTranscriptSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean c) {
                if (!updatingPushSwitches) AppConfig.get(SetupActivity.this).setPushVoiceTranscript(c);
            }
        });
        pushVoiceSleepSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean c) {
                if (!updatingPushSwitches) AppConfig.get(SetupActivity.this).setPushVoiceSleep(c);
            }
        });
        pushVoiceSkillsSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean c) {
                if (!updatingPushSwitches) AppConfig.get(SetupActivity.this).setPushVoiceSkills(c);
            }
        });
        pushModuleCards.put(AppConfig.MOD_VOICE, voiceCard);
        root.addView(voiceCard, UiStyle.cardParams(this));

        // Module 3: 随身相机
        LinearLayout camCard = UiStyle.createCard(this);
        camCard.addView(UiStyle.createCardTitle(this, "随身相机（随身相机/YYYY-MM-DD.md）"));
        addModuleOverrideSection(camCard, AppConfig.MOD_CAMERA, true, new String[][]{
                {AppConfig.CAMERA_PUSH_AUTO, "攒批自动"},
                {AppConfig.CAMERA_PUSH_SYNC, "随同步一起"},
                {AppConfig.CAMERA_PUSH_MANUAL, "仅手动"}
        });
        camCard.addView(UiStyle.createHairline(this, 8, 6));
        pushCameraDiarySwitch = addSwitchRow(
                camCard, "启用视觉日记远端同步", "关闭后仅在手机本地提炼保存，不上传电脑或云盘");
        camCard.addView(UiStyle.createHairline(this, 4, 4));
        pushCameraAudioAlignSwitch = addSwitchRow(
                camCard, "声画人物对齐（结合同期声纹）", "自动引入 ±3 分钟内的声纹人名与对话语境");
        camCard.addView(UiStyle.createHairline(this, 4, 4));
        pushCameraActionsSwitch = addSwitchRow(
                camCard, "保留「今日待跟进线索」板块", "在视觉日记顶部汇总白板/文档/对话中的待办线索");
        camCard.addView(UiStyle.createHairline(this, 4, 4));
        pushCameraWebhookSwitch = addSwitchRow(
                camCard, "跟随全局时同步到 Webhook", "仅在跟随全局且全局 Webhook 开启时生效");

        pushCameraDiarySwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean c) {
                if (!updatingPushSwitches) AppConfig.get(SetupActivity.this).setPushCameraDiary(c);
            }
        });
        pushCameraAudioAlignSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean c) {
                if (!updatingPushSwitches) AppConfig.get(SetupActivity.this).setPushCameraAudioAlign(c);
            }
        });
        pushCameraActionsSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean c) {
                if (!updatingPushSwitches) AppConfig.get(SetupActivity.this).setPushCameraActions(c);
            }
        });
        pushCameraWebhookSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean c) {
                if (!updatingPushSwitches) AppConfig.get(SetupActivity.this).setPushCameraWebhook(c);
            }
        });
        pushModuleCards.put(AppConfig.MOD_CAMERA, camCard);
        root.addView(camCard, UiStyle.cardParams(this));

        // Module 4: 随手拍
        LinearLayout snapCard = UiStyle.createCard(this);
        snapCard.addView(UiStyle.createCardTitle(this, "随手拍（随手拍/YYYY-MM/YYYY-MM-DD/）"));
        addModuleOverrideSection(snapCard, AppConfig.MOD_SNAPSHOT, false, new String[][]{
                {"sync", "随全局周期"},
                {"manual", "仅手动同步"}
        });
        snapCard.addView(UiStyle.createHairline(this, 8, 6));
        pushRawPhotosSwitch = addSwitchRow(
                snapCard, "同步随手拍原图（日常小计 / 饮食）",
                "默认仅提炼文字写入日报；开启后额外归档原图至「随手拍」目录");
        pushRawPhotosSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                if (updatingPushSwitches) return;
                AppConfig.get(SetupActivity.this).setPushRawPhotos(isChecked);
            }
        });
        pushModuleCards.put(AppConfig.MOD_SNAPSHOT, snapCard);
        root.addView(snapCard, UiStyle.cardParams(this));

        applyPushModuleSelection(selectedPushModule);
        refreshPushLogPreview();
        return root;
    }

    private void addModuleOverrideSection(
            LinearLayout parent,
            final String modKey,
            boolean supportsWebhook,
            String[][] timingOpts) {
        Switch followSw = addSwitchRow(
                parent, "跟随全局推送设置", "默认继承上方全局推送通道与周期；关闭后可单独定制");
        modFollowGlobalSwitches.put(modKey, followSw);

        TextView inheritHint = UiStyle.createSubtleText(this, "");
        inheritHint.setBackground(UiStyle.rounded(this, UiStyle.BG_SUBTLE, UiStyle.HAIRLINE, 1, 8));
        inheritHint.setPadding(dp(10), dp(7), dp(10), dp(7));
        LinearLayout.LayoutParams ihlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ihlp.setMargins(0, dp(4), 0, 0);
        parent.addView(inheritHint, ihlp);
        modInheritHints.put(modKey, inheritHint);

        final LinearLayout overrideBox = new LinearLayout(this);
        overrideBox.setOrientation(LinearLayout.VERTICAL);
        overrideBox.setBackground(UiStyle.rounded(this, UiStyle.BG_SUBTLE, UiStyle.HAIRLINE, 1, 10));
        overrideBox.setPadding(dp(10), dp(8), dp(10), dp(10));
        LinearLayout.LayoutParams oblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        oblp.setMargins(0, dp(6), 0, 0);

        TextView chHeader = UiStyle.createSubtleText(this, "独立推送通道");
        chHeader.setTypeface(Typeface.DEFAULT_BOLD);
        chHeader.setTextColor(UiStyle.TEXT_PRIMARY);
        overrideBox.addView(chHeader);

        Switch lanSw = addSwitchRow(overrideBox, "局域网 / Tailscale", "单独推送到此通道");
        Switch cloudSw = addSwitchRow(overrideBox, "坚果云 / WebDAV", "单独同步到云盘");
        modLanSwitches.put(modKey, lanSw);
        modCloudSwitches.put(modKey, cloudSw);
        lanSw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean c) {
                if (!updatingPushSwitches) AppConfig.get(SetupActivity.this).setModuleUseLan(modKey, c);
            }
        });
        cloudSw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean c) {
                if (!updatingPushSwitches) AppConfig.get(SetupActivity.this).setModuleUseCloud(modKey, c);
            }
        });

        if (supportsWebhook) {
            Switch whSw = addSwitchRow(overrideBox, "外部 Webhook", "单独发送到群机器人");
            modWebhookSwitches.put(modKey, whSw);
            whSw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override public void onCheckedChanged(CompoundButton b, boolean c) {
                    if (!updatingPushSwitches) AppConfig.get(SetupActivity.this).setModuleUseWebhook(modKey, c);
                }
            });
        }

        if (timingOpts != null && timingOpts.length > 0) {
            TextView tHeader = UiStyle.createSubtleText(this, "独立推送周期");
            tHeader.setTypeface(Typeface.DEFAULT_BOLD);
            tHeader.setTextColor(UiStyle.TEXT_PRIMARY);
            LinearLayout.LayoutParams thlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            thlp.setMargins(0, dp(6), 0, dp(4));
            overrideBox.addView(tHeader, thlp);

            LinearLayout tTrack = createSegmentedTrack();
            final Map<String, TextView> btnMap = new LinkedHashMap<String, TextView>();
            for (final String[] opt : timingOpts) {
                TextView tv = new TextView(this);
                tv.setText(opt[1]);
                tv.setGravity(Gravity.CENTER);
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                tv.setPadding(dp(6), dp(7), dp(6), dp(7));
                tv.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        AppConfig.get(SetupActivity.this).setModuleTiming(modKey, opt[0]);
                        styleSegmentButtons(btnMap, opt[0]);
                    }
                });
                btnMap.put(opt[0], tv);
                tTrack.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            }
            modTimingBtns.put(modKey, btnMap);
            overrideBox.addView(tTrack);
        }

        parent.addView(overrideBox, oblp);
        modOverridePanels.put(modKey, overrideBox);

        followSw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                if (!updatingPushSwitches) {
                    AppConfig.get(SetupActivity.this).setModuleFollowGlobal(modKey, isChecked);
                }
                updateModuleOverrideVisibility(modKey, isChecked);
            }
        });
    }

    private void updateModuleOverrideVisibility(String modKey, boolean followGlobal) {
        TextView hint = modInheritHints.get(modKey);
        LinearLayout panel = modOverridePanels.get(modKey);
        if (hint != null) {
            hint.setVisibility(followGlobal ? View.VISIBLE : View.GONE);
            if (followGlobal) {
                hint.setText("当前跟随全局：" + AppConfig.get(this).describeGlobalPushSummary());
            }
        }
        if (panel != null) {
            panel.setVisibility(followGlobal ? View.GONE : View.VISIBLE);
        }
    }

    private void applyPushModuleSelection(String moduleKey) {
        selectedPushModule = pushModuleCards.containsKey(moduleKey) ? moduleKey : AppConfig.MOD_DAILY;
        styleSegmentButtons(pushModuleBtns, selectedPushModule);
        for (Map.Entry<String, LinearLayout> e : pushModuleCards.entrySet()) {
            e.getValue().setVisibility(e.getKey().equals(selectedPushModule) ? View.VISIBLE : View.GONE);
        }
    }

    private void applyCameraPushModeSelection(String mode) {
        String target = (mode == null || mode.isEmpty()) ? AppConfig.CAMERA_PUSH_AUTO : mode;
        styleSegmentButtons(cameraPushModeBtns, target);
    }

    private void refreshPushLogPreview() {
        refreshSyncMethodOverview();
        if (pushLogStatsText != null) {
            pushLogStatsText.setText(PushLogStore.formatStatsLine(this));
        }
        AppConfig cfg = AppConfig.get(this);
        String[] mods = new String[]{
                AppConfig.MOD_DAILY, AppConfig.MOD_VOICE, AppConfig.MOD_CAMERA, AppConfig.MOD_SNAPSHOT
        };
        for (String mod : mods) {
            updateModuleOverrideVisibility(mod, cfg.isModuleFollowGlobal(mod));
        }
    }

    private LinearLayout buildPushLogItemView(PushLogStore.Entry e) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(UiStyle.rounded(this, UiStyle.BG_SUBTLE, UiStyle.HAIRLINE, 1, 10));
        card.setPadding(dp(10), dp(8), dp(10), dp(8));

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        TextView statusBadge = new TextView(this);
        statusBadge.setText(e.ok ? "成功" : "失败");
        statusBadge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
        statusBadge.setTypeface(Typeface.DEFAULT_BOLD);
        statusBadge.setTextColor(e.ok ? UiStyle.OK_TEXT : UiStyle.ERR_TEXT);
        statusBadge.setBackground(UiStyle.rounded(
                this,
                e.ok ? UiStyle.OK_BG : UiStyle.ERR_BG,
                e.ok ? UiStyle.OK_BORDER : UiStyle.ERR_BORDER,
                1, 6));
        statusBadge.setPadding(dp(6), dp(2), dp(6), dp(2));
        top.addView(statusBadge);

        TextView title = new TextView(this);
        title.setText(" " + PushLogStore.categoryLabel(e.category) + " · " + PushLogStore.channelLabel(e.channel));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(UiStyle.TEXT_PRIMARY);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.setMargins(dp(4), 0, dp(6), 0);
        top.addView(title, tlp);

        TextView clock = new TextView(this);
        clock.setText(PushLogStore.formatClock(e.timestampMs));
        clock.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        clock.setTextColor(UiStyle.TEXT_MUTED);
        top.addView(clock);
        card.addView(top);

        StringBuilder meta = new StringBuilder();
        if (!e.target.isEmpty()) meta.append(e.target);
        if (!e.detail.isEmpty()) {
            if (meta.length() > 0) meta.append("\n");
            meta.append(e.detail);
        }
        if (meta.length() > 0) {
            TextView detailTv = new TextView(this);
            detailTv.setText(meta.toString());
            detailTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            detailTv.setTextColor(e.ok ? UiStyle.TEXT_SECONDARY : UiStyle.ERR_TEXT);
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dlp.setMargins(0, dp(4), 0, 0);
            card.addView(detailTv, dlp);
        }
        return card;
    }

    private void showPushLogDialog() {
        final List<PushLogStore.Entry> allEntries = PushLogStore.list(this);
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(16), dp(12), dp(16), dp(8));

        TextView statsTv = UiStyle.createSubtleText(this, PushLogStore.formatStatsLine(this));
        wrap.addView(statsTv);

        // Filter chips
        final String[][] filters = new String[][]{
                {"all", "全部"},
                {PushLogStore.CAT_DAILY, "日报"},
                {PushLogStore.CAT_VOICE, "语音"},
                {PushLogStore.CAT_CAMERA, "相机"},
                {"fail", "仅失败"}
        };
        final Map<String, TextView> chipBtns = new LinkedHashMap<String, TextView>();
        final LinearLayout listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        final String[] activeFilter = new String[]{"all"};

        final Runnable renderList = new Runnable() {
            @Override
            public void run() {
                styleSegmentButtons(chipBtns, activeFilter[0]);
                listContainer.removeAllViews();
                List<PushLogStore.Entry> filtered = new ArrayList<PushLogStore.Entry>();
                for (PushLogStore.Entry e : allEntries) {
                    if ("all".equals(activeFilter[0])
                            || ("fail".equals(activeFilter[0]) && !e.ok)
                            || activeFilter[0].equals(e.category)) {
                        filtered.add(e);
                    }
                }
                if (filtered.isEmpty()) {
                    TextView empty = UiStyle.createSubtleText(SetupActivity.this, "该筛选条件下暂无推送记录");
                    empty.setPadding(dp(8), dp(16), dp(8), dp(16));
                    empty.setGravity(Gravity.CENTER);
                    listContainer.addView(empty);
                    return;
                }
                for (int i = 0; i < filtered.size(); i++) {
                    LinearLayout item = buildPushLogItemView(filtered.get(i));
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    if (i > 0) lp.setMargins(0, dp(6), 0, 0);
                    listContainer.addView(item, lp);
                }
            }
        };

        LinearLayout chipTrack = createSegmentedTrack();
        for (final String[] f : filters) {
            TextView tv = new TextView(this);
            tv.setText(f[1]);
            tv.setGravity(Gravity.CENTER);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            tv.setPadding(dp(4), dp(6), dp(4), dp(6));
            tv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    activeFilter[0] = f[0];
                    renderList.run();
                }
            });
            chipBtns.put(f[0], tv);
            chipTrack.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        LinearLayout.LayoutParams ctlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ctlp.setMargins(0, dp(10), 0, dp(10));
        wrap.addView(chipTrack, ctlp);

        ScrollView sv = new ScrollView(this);
        sv.addView(listContainer, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams svlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(360));
        wrap.addView(sv, svlp);

        renderList.run();

        new AlertDialog.Builder(this)
                .setTitle("全部推送日志")
                .setView(wrap)
                .setPositiveButton("关闭", null)
                .setNeutralButton("复制日志", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        android.content.ClipboardManager cm =
                                (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                        if (cm != null) {
                            cm.setPrimaryClip(ClipData.newPlainText(
                                    "ArkMind 推送日志", PushLogStore.formatPlainTextReport(allEntries)));
                            Toast.makeText(SetupActivity.this, "已复制全部推送日志", Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton("清空记录", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        PushLogStore.clear(SetupActivity.this);
                        refreshPushLogPreview();
                        Toast.makeText(SetupActivity.this, "推送日志已清空", Toast.LENGTH_SHORT).show();
                    }
                })
                .show();
    }

    private void applyVoicePushModeSelection(String mode) {
        String target = (mode == null || mode.isEmpty()) ? AppConfig.VOICE_PUSH_AUTO : mode;
        styleSegmentButtons(voicePushModeBtns, target);
    }

    private Switch addSwitchRow(LinearLayout parent, String title, String subtitle) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(4), 0, dp(4));

        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextColor(UiStyle.TEXT_PRIMARY);
        textCol.addView(t);
        if (subtitle != null && !subtitle.isEmpty()) {
            textCol.addView(UiStyle.createSubtleText(this, subtitle));
        }
        row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Switch sw = new Switch(this);
        row.addView(sw);
        parent.addView(row);
        return sw;
    }

    private LinearLayout buildSettingsAiSubPage() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        // Card 1: Text AI config
        LinearLayout llmCard = UiStyle.createCard(this);
        llmCard.addView(UiStyle.createCardTitle(this, "AI 大模型总结（OpenAI / Anthropic）"));
        llmCard.addView(UiStyle.createHairline(this, 8, 4));
        llmEnableSwitch = addSwitchRow(llmCard, "启用 AI 大模型总结", "自动提炼谁发了什么、我回复了什么与待办");
        llmCard.addView(UiStyle.createHairline(this, 4, 4));
        llmFallbackSwitch = addSwitchRow(llmCard, "AI 失败时自动降级本地汇总", "网络限流或超时时仍保留本地事件汇总并上传");
        llmCard.addView(UiStyle.createHairline(this, 6, 8));

        llmCard.addView(UiStyle.createSubtleText(this, "接口协议："));

        LinearLayout fmtSegRow = createSegmentedTrack();
        String[][] llmFormats = new String[][]{
                {LlmClient.FORMAT_AUTO, "自动识别"},
                {LlmClient.FORMAT_OPENAI, "OpenAI"},
                {LlmClient.FORMAT_ANTHROPIC, "Anthropic"}
        };
        for (final String[] entry : llmFormats) {
            TextView tv = new TextView(this);
            tv.setText(entry[1]);
            tv.setGravity(Gravity.CENTER);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            tv.setPadding(dp(6), dp(8), dp(6), dp(8));
            tv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    applyLlmFormatSelection(entry[0]);
                }
            });
            llmFormatSegmentBtns.put(entry[0], tv);
            fmtSegRow.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        LinearLayout.LayoutParams fslp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fslp.setMargins(0, dp(6), 0, dp(4));
        llmCard.addView(fmtSegRow, fslp);

        TextView fmtTip = UiStyle.createSubtleText(
                this, "自动识别会根据 URL 自动区分 OpenAI (/chat/completions) 与 Anthropic (/v1/messages)");
        LinearLayout.LayoutParams ftlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ftlp.setMargins(0, 0, 0, dp(8));
        llmCard.addView(fmtTip, ftlp);

        llmCard.addView(UiStyle.createSubtleText(this, "常用接口快速填充："));

        LinearLayout presetRow = new LinearLayout(this);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams prlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        prlp.setMargins(0, dp(6), 0, dp(2));

        Button openRouterBtn = UiStyle.createChipButton(this, "OpenRouter (免费模型)");
        openRouterBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                applyLlmFormatSelection(LlmClient.FORMAT_AUTO);
                llmBaseUrlInput.setText(AppConfig.DEFAULT_LLM_BASE_URL);
                llmModelInput.setText(AppConfig.DEFAULT_LLM_MODEL);
            }
        });
        LinearLayout.LayoutParams pl1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        pl1.setMargins(0, 0, dp(6), 0);
        presetRow.addView(openRouterBtn, pl1);

        Button deepSeekBtn = UiStyle.createChipButton(this, "DeepSeek 官方");
        deepSeekBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                applyLlmFormatSelection(LlmClient.FORMAT_AUTO);
                llmBaseUrlInput.setText("https://api.deepseek.com/v1");
                llmModelInput.setText("deepseek-chat");
            }
        });
        LinearLayout.LayoutParams pl2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        pl2.setMargins(dp(6), 0, 0, 0);
        presetRow.addView(deepSeekBtn, pl2);
        llmCard.addView(presetRow, prlp);

        llmBaseUrlInput = UiStyle.addLabeledInput(
                this, llmCard, "API Base URL", "https://openrouter.ai/api/v1",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        llmModelInput = UiStyle.addLabeledInput(
                this, llmCard, "模型名称", "nvidia/nemotron-3-ultra-550b-a55b:free",
                InputType.TYPE_CLASS_TEXT);
        llmApiKeyInput = UiStyle.addLabeledInput(
                this, llmCard, "API Key", "请输入 API Key",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);

        LinearLayout llmBtns = new LinearLayout(this);
        llmBtns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lblp.setMargins(0, dp(14), 0, 0);

        Button testLlmBtn = UiStyle.createTonalButton(this, "测试大模型");
        testLlmBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runTestLlm();
            }
        });
        busyLockButtons.add(testLlmBtn);
        LinearLayout.LayoutParams lhl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lhl.setMargins(0, 0, dp(5), 0);
        llmBtns.addView(testLlmBtn, lhl);

        Button saveLlmBtn = UiStyle.createPrimaryButton(this, "保存 AI 配置");
        saveLlmBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                saveLlmFromUi();
            }
        });
        LinearLayout.LayoutParams lhr = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lhr.setMargins(dp(5), 0, 0, 0);
        llmBtns.addView(saveLlmBtn, lhr);
        llmCard.addView(llmBtns, lblp);

        root.addView(llmCard, UiStyle.cardParams(this));

        // Card 2: Multimodal Vision LLM (for daily notes & meal image extraction)
        LinearLayout visionCard = UiStyle.createCard(this);
        visionCard.addView(UiStyle.createCardTitle(this, "多模态视觉大模型（日常小计 / 饮食识图）"));
        visionCard.addView(UiStyle.createHairline(this, 8, 4));
        visionUseMainSwitch = addSwitchRow(
                visionCard,
                "复用主 AI 接口地址与 API Key",
                "可仅填视觉模型名，或关闭后单独配置独立多模态接口");
        visionUseMainSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                updateVisionInputStates();
            }
        });
        visionCard.addView(UiStyle.createHairline(this, 4, 8));

        visionCard.addView(UiStyle.createSubtleText(this, "视觉接口协议："));
        LinearLayout vFmtRow = createSegmentedTrack();
        for (final String[] entry : llmFormats) {
            TextView tv = new TextView(this);
            tv.setText(entry[1]);
            tv.setGravity(Gravity.CENTER);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            tv.setPadding(dp(6), dp(8), dp(6), dp(8));
            tv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (!visionUseMainSwitch.isChecked()) {
                        selectedVisionFormat = LlmClient.normalizeFormat(entry[0]);
                        styleSegmentButtons(visionFormatSegmentBtns, selectedVisionFormat);
                    }
                }
            });
            visionFormatSegmentBtns.put(entry[0], tv);
            vFmtRow.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        LinearLayout.LayoutParams vfslp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vfslp.setMargins(0, dp(6), 0, dp(4));
        visionCard.addView(vFmtRow, vfslp);

        visionBaseUrlInput = UiStyle.addLabeledInput(
                this, visionCard, "视觉 API Base URL", "https://openrouter.ai/api/v1",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        visionModelInput = UiStyle.addLabeledInput(
                this, visionCard, "视觉模型名称", "例如 gpt-4o-mini / qwen-vl-max / claude-sonnet",
                InputType.TYPE_CLASS_TEXT);
        visionApiKeyInput = UiStyle.addLabeledInput(
                this, visionCard, "视觉 API Key", "请输入 API Key",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);

        LinearLayout vBtns = new LinearLayout(this);
        vBtns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams vblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vblp.setMargins(0, dp(14), 0, 0);

        Button testVisionBtn = UiStyle.createTonalButton(this, "测试视觉模型");
        testVisionBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runTestVisionLlm();
            }
        });
        busyLockButtons.add(testVisionBtn);
        LinearLayout.LayoutParams vhl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        vhl.setMargins(0, 0, dp(5), 0);
        vBtns.addView(testVisionBtn, vhl);

        Button saveVisionBtn = UiStyle.createPrimaryButton(this, "保存视觉配置");
        saveVisionBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                saveVisionFromUi();
            }
        });
        LinearLayout.LayoutParams vhr = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        vhr.setMargins(dp(5), 0, 0, 0);
        vBtns.addView(saveVisionBtn, vhr);
        visionCard.addView(vBtns, vblp);

        root.addView(visionCard, UiStyle.cardParams(this));

        // Relocated from Todo tab: AI Todo Lookback & Local Auto-Dynamic Settings
        LinearLayout genCard = UiStyle.createCard(this);
        genCard.addView(UiStyle.createCardTitle(this, "待办智能梳理偏好与统计"));
        todoGenMetaText = UiStyle.createSubtleText(this, "");
        LinearLayout.LayoutParams gmlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gmlp.setMargins(0, dp(4), 0, 0);
        genCard.addView(todoGenMetaText, gmlp);

        todoAdvancedBody = new LinearLayout(this);
        todoAdvancedBody.setOrientation(LinearLayout.VERTICAL);

        TextView rangeLabel = UiStyle.createSubtleText(this, "参考往日日报时间范围：");
        LinearLayout.LayoutParams rllp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rllp.setMargins(0, dp(10), 0, 0);
        todoAdvancedBody.addView(rangeLabel, rllp);

        LinearLayout chipRow = createSegmentedTrack();
        LinearLayout.LayoutParams crlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        crlp.setMargins(0, dp(6), 0, dp(10));
        int[] lookbacks = new int[]{3, 7, 14, 30};
        for (int i = 0; i < lookbacks.length; i++) {
            final int days = lookbacks[i];
            TextView chip = new TextView(this);
            chip.setText("近 " + days + " 天");
            chip.setGravity(Gravity.CENTER);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            chip.setPadding(dp(4), dp(7), dp(4), dp(7));
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    AppConfig.get(SetupActivity.this).setTodoLookbackDays(days);
                    updateTodoLookbackChips();
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            todoLookbackChips.put(days, chip);
            chipRow.addView(chip, lp);
        }
        todoAdvancedBody.addView(chipRow, crlp);

        LinearLayout dynRow = new LinearLayout(this);
        dynRow.setOrientation(LinearLayout.HORIZONTAL);
        dynRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout dynCol = new LinearLayout(this);
        dynCol.setOrientation(LinearLayout.VERTICAL);
        TextView dynTitle = new TextView(this);
        dynTitle.setText("手机端自动动态更新待办");
        dynTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        dynTitle.setTypeface(Typeface.DEFAULT_BOLD);
        dynTitle.setTextColor(UiStyle.TEXT_PRIMARY);
        dynCol.addView(dynTitle);
        dynCol.addView(UiStyle.createSubtleText(this, "默认关闭（推荐由电脑端单脑去重并推送到建议箱）"));
        dynRow.addView(dynCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Switch dynSwitch = new Switch(this);
        UiStyle.styleSwitch(this, dynSwitch);
        dynSwitch.setChecked(AppConfig.get(this).isAutoDynamicTodoEnabled());
        dynSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                AppConfig.get(SetupActivity.this).setAutoDynamicTodoEnabled(isChecked);
                if (isChecked) {
                    TodoPlanner.triggerDynamicRefreshThrottledAsync(SetupActivity.this, new Runnable() {
                        @Override public void run() { refreshStatus(); }
                    });
                }
            }
        });
        dynRow.addView(dynSwitch);
        todoAdvancedBody.addView(dynRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        genCard.addView(todoAdvancedBody);
        root.addView(genCard, UiStyle.cardParams(this));

        return root;
    }

    private LinearLayout buildNotificationSourcesCard() {
        LinearLayout sourceCard = UiStyle.createCard(this);
        LinearLayout srcHeader = new LinearLayout(this);
        srcHeader.setOrientation(LinearLayout.HORIZONTAL);
        srcHeader.setGravity(Gravity.CENTER_VERTICAL);
        srcHeader.addView(UiStyle.createCardTitle(this, "监听软件与通知来源"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        srcHeader.addView(UiStyle.createSubtleText(this, "实时生效"));
        sourceCard.addView(srcHeader);

        AppConfig cfg = AppConfig.get(this);
        for (int i = 0; i < SourceCatalog.ALL_SOURCES.size(); i++) {
            final String src = SourceCatalog.ALL_SOURCES.get(i);
            sourceCard.addView(UiStyle.createHairline(this, i == 0 ? 10 : 6, 6));

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(4), 0, dp(4));

            View dot = new View(this);
            dot.setBackground(UiStyle.rounded(this, SourceCatalog.colorOf(src), 0, 0, 5));
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(10), dp(10));
            dlp.setMargins(0, 0, dp(10), 0);
            row.addView(dot, dlp);

            LinearLayout textCol = new LinearLayout(this);
            textCol.setOrientation(LinearLayout.VERTICAL);
            TextView nameTv = new TextView(this);
            nameTv.setText(SourceCatalog.labelOf(src));
            nameTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
            nameTv.setTypeface(Typeface.DEFAULT_BOLD);
            nameTv.setTextColor(UiStyle.TEXT_PRIMARY);
            textCol.addView(nameTv);

            TextView cntTv = UiStyle.createSubtleText(this, "今日 0 条 · 昨日 0 条");
            textCol.addView(cntTv);
            sourceCounts.put(src, cntTv);

            row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            Switch sw = new Switch(this);
            UiStyle.styleSwitch(this, sw);
            sw.setChecked(cfg.isSourceEnabled(src));
            sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                    AppConfig.get(SetupActivity.this).setSourceEnabled(src, isChecked);
                    refreshStatus();
                }
            });
            sourceSwitches.put(src, sw);
            row.addView(sw);
            sourceCard.addView(row);
        }

        sourceCard.addView(UiStyle.createHairline(this, 6, 6));
        LinearLayout healthSrcRow = new LinearLayout(this);
        healthSrcRow.setOrientation(LinearLayout.HORIZONTAL);
        healthSrcRow.setGravity(Gravity.CENTER_VERTICAL);
        healthSrcRow.setPadding(0, dp(4), 0, dp(4));

        View healthDot = new View(this);
        healthDot.setBackground(UiStyle.rounded(this, UiStyle.ACCENT_HEALTH, 0, 0, 5));
        LinearLayout.LayoutParams hdlp = new LinearLayout.LayoutParams(dp(10), dp(10));
        hdlp.setMargins(0, 0, dp(10), 0);
        healthSrcRow.addView(healthDot, hdlp);

        LinearLayout healthTextCol = new LinearLayout(this);
        healthTextCol.setOrientation(LinearLayout.VERTICAL);
        TextView healthNameTv = new TextView(this);
        healthNameTv.setText("荣耀运动健康");
        healthNameTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        healthNameTv.setTypeface(Typeface.DEFAULT_BOLD);
        healthNameTv.setTextColor(UiStyle.TEXT_PRIMARY);
        healthTextCol.addView(healthNameTv);

        healthSourceCountTv = UiStyle.createSubtleText(this, "今日 0 条 · 昨日 0 条");
        healthTextCol.addView(healthSourceCountTv);
        healthSrcRow.addView(healthTextCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        healthSourceSwitch = new Switch(this);
        UiStyle.styleSwitch(this, healthSourceSwitch);
        healthSourceSwitch.setChecked(cfg.isHealthNotifEnabled());
        healthSourceSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                AppConfig c = AppConfig.get(SetupActivity.this);
                if (c.isHealthNotifEnabled() == isChecked) return;
                c.setHealthNotifEnabled(isChecked);
                refreshStatus();
            }
        });
        healthSrcRow.addView(healthSourceSwitch);
        sourceCard.addView(healthSrcRow);

        sourceCard.addView(UiStyle.createHairline(this, 6, 8));
        monitoredAppsContainer = new LinearLayout(this);
        monitoredAppsContainer.setOrientation(LinearLayout.VERTICAL);
        sourceCard.addView(monitoredAppsContainer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        renderMonitoredAppsOnHome();

        Button manageAllAppsBtn = UiStyle.createTonalButton(this, "管理全部手机应用通知监控（自动扫描本机应用）");
        manageAllAppsBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showInstalledAppsMonitorDialog(); }
        });
        sourceCard.addView(manageAllAppsBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        sourceCard.addView(UiStyle.createHairline(this, 8, 8));
        TextView ccworkLink = new TextView(this);
        ccworkLink.setText("核对 / 自定义「云上协同」包名 ›");
        ccworkLink.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        ccworkLink.setTypeface(Typeface.DEFAULT_BOLD);
        ccworkLink.setTextColor(UiStyle.PRIMARY);
        ccworkLink.setPadding(0, dp(4), 0, dp(2));
        ccworkLink.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showCcworkPackagesDialog(); }
        });
        sourceCard.addView(ccworkLink);

        TextView healthPkgLink = new TextView(this);
        healthPkgLink.setText("核对 / 自定义「荣耀运动健康」包名 ›");
        healthPkgLink.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        healthPkgLink.setTypeface(Typeface.DEFAULT_BOLD);
        healthPkgLink.setTextColor(UiStyle.PRIMARY);
        healthPkgLink.setPadding(0, dp(6), 0, dp(2));
        healthPkgLink.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showHealthPackagesDialog(); }
        });
        sourceCard.addView(healthPkgLink);
        return sourceCard;
    }

    private LinearLayout buildSettingsSystemSubPage() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        // Card -1: Notification Sources & Monitored Apps (moved from Home to Settings)
        root.addView(buildNotificationSourcesCard(), UiStyle.cardParams(this));

        // Card 0: Weather & phone step sensor
        LinearLayout wsCard = UiStyle.createCard(this);
        wsCard.addView(UiStyle.createCardTitle(this, "天气与手机计步"));
        TextView wsSub = UiStyle.createSubtleText(this,
                "每日天气自动接入免费 Open-Meteo 实况预报；手机计步传感器可在未收到手表步数通知时作为兜底。");
        LinearLayout.LayoutParams wsubLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wsubLp.setMargins(0, dp(4), 0, dp(6));
        wsCard.addView(wsSub, wsubLp);

        weatherAutoLocSwitch = addSwitchRow(
                wsCard, "自动使用手机定位获取天气", "仅申请粗略定位权限用于匹配城市坐标");
        weatherAutoLocSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                AppConfig.get(SetupActivity.this).setWeatherAutoLocation(isChecked);
                refreshStatus();
            }
        });

        weatherCityInput = UiStyle.addLabeledInput(
                this, wsCard, "默认城市（无定位权限或手动指定城市）", "例如：济南 / 北京 / 上海",
                InputType.TYPE_CLASS_TEXT);

        LinearLayout weatherBtnRow = new LinearLayout(this);
        weatherBtnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams wbrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wbrLp.setMargins(0, dp(10), 0, dp(6));

        Button locRefreshBtn = UiStyle.createTonalButton(this, "授权定位并刷新");
        locRefreshBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestLocationAndRefreshWeather();
            }
        });
        busyLockButtons.add(locRefreshBtn);
        LinearLayout.LayoutParams wl1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        wl1.setMargins(0, 0, dp(5), 0);
        weatherBtnRow.addView(locRefreshBtn, wl1);

        Button searchCityBtn = UiStyle.createPrimaryButton(this, "搜索城市并查天气");
        searchCityBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runSearchCityWeather();
            }
        });
        busyLockButtons.add(searchCityBtn);
        LinearLayout.LayoutParams wl2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        wl2.setMargins(dp(5), 0, 0, 0);
        weatherBtnRow.addView(searchCityBtn, wl2);
        wsCard.addView(weatherBtnRow, wbrLp);

        weatherCachePreviewText = UiStyle.createSubtleText(this, "");
        wsCard.addView(weatherCachePreviewText);

        wsCard.addView(UiStyle.createHairline(this, 10, 4));
        stepsAutoSwitch = addSwitchRow(
                wsCard, "启用手机计步传感器兜底", "当今日尚未收到荣耀运动健康步数通知时，自动读取手机步数");
        stepsAutoSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                AppConfig.get(SetupActivity.this).setStepsAutoEnabled(isChecked);
                refreshStatus();
            }
        });

        stepsPermAndValPreviewText = UiStyle.createSubtleText(this, "");
        LinearLayout.LayoutParams spvLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        spvLp.setMargins(0, dp(4), 0, dp(8));
        wsCard.addView(stepsPermAndValPreviewText, spvLp);

        Button reqStepsBtn = UiStyle.createTonalButton(this, "授权计步权限并采集一次");
        reqStepsBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestActivityAndSampleSteps();
            }
        });
        busyLockButtons.add(reqStepsBtn);
        wsCard.addView(reqStepsBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView goHealthTv = new TextView(this);
        goHealthTv.setText("前往「记录 → 身体状况」查看睡眠、健康通知与手表步数 ›");
        goHealthTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        goHealthTv.setTypeface(Typeface.DEFAULT_BOLD);
        goHealthTv.setTextColor(UiStyle.PRIMARY);
        goHealthTv.setPadding(0, dp(10), 0, dp(2));
        goHealthTv.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                switchTab(TAB_RECORD);
                switchRecordSubTab(SUBTAB_HEALTH);
            }
        });
        wsCard.addView(goHealthTv);

        root.addView(wsCard, UiStyle.cardParams(this));

        // Relocated from Health sub-tab: Honor Health auto-capture setting & guidance
        LinearLayout healthAutoCard = UiStyle.createCard(this);
        healthAutoCard.addView(UiStyle.createCardTitle(this, "荣耀运动健康自动收集"));
        healthAutoCard.addView(UiStyle.createHairline(this, 8, 4));
        healthNotifSwitch = addSwitchRow(
                healthAutoCard,
                "自动收集健康通知",
                "自动解析荣耀运动健康的常驻步数栏、睡眠晨报、运动总结与心率提醒");
        healthNotifSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                AppConfig c = AppConfig.get(SetupActivity.this);
                if (c.isHealthNotifEnabled() == isChecked) return;
                c.setHealthNotifEnabled(isChecked);
                refreshStatus();
            }
        });
        LinearLayout guideBox = new LinearLayout(this);
        guideBox.setOrientation(LinearLayout.VERTICAL);
        guideBox.setBackground(UiStyle.rounded(this, UiStyle.BG_SUBTLE, 0, 0, 10));
        guideBox.setPadding(dp(12), dp(10), dp(12), dp(10));
        TextView guideTv = UiStyle.createSubtleText(this,
                "开启建议：在「荣耀运动健康 → 我的 → 设置」中开启“消息通知”与“计步通知栏常驻/动态步数”，并在手机系统通知管理中允许荣耀运动健康通知及后台保活。");
        guideBox.addView(guideTv);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        glp.setMargins(0, dp(8), 0, 0);
        healthAutoCard.addView(guideBox, glp);
        root.addView(healthAutoCard, UiStyle.cardParams(this));

        // Card 1: In-app auto-updater
        LinearLayout updCard = UiStyle.createCard(this);
        updCard.addView(UiStyle.createCardTitle(this, "端侧自动升级"));
        updateCurrentVerText = UiStyle.createSubtleText(this, "");
        LinearLayout.LayoutParams uvlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        uvlp.setMargins(0, dp(4), 0, dp(4));
        updCard.addView(updateCurrentVerText, uvlp);

        autoUpdateSwitch = addSwitchRow(updCard, "启动时自动检查更新", "定期检查更新源并提示一键下载安装");
        updCard.addView(UiStyle.createHairline(this, 6, 8));

        updCard.addView(UiStyle.createSubtleText(this, "更新源通道："));
        LinearLayout chSegRow = createSegmentedTrack();
        String[][] channels = new String[][]{
                {AppConfig.UPDATE_CHANNEL_WEBDAV, "WebDAV"},
                {AppConfig.UPDATE_CHANNEL_GITHUB, "GitHub"},
                {AppConfig.UPDATE_CHANNEL_CUSTOM, "自定义 URL"}
        };
        for (final String[] entry : channels) {
            TextView tv = new TextView(this);
            tv.setText(entry[1]);
            tv.setGravity(Gravity.CENTER);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            tv.setPadding(dp(4), dp(8), dp(4), dp(8));
            tv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    applyUpdateChannelSelection(entry[0]);
                }
            });
            updateChannelBtns.put(entry[0], tv);
            chSegRow.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        LinearLayout.LayoutParams chlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chlp.setMargins(0, dp(6), 0, dp(4));
        updCard.addView(chSegRow, chlp);

        // WebDAV update panel
        updateWebdavPanel = new LinearLayout(this);
        updateWebdavPanel.setOrientation(LinearLayout.VERTICAL);
        updateWebdavUrlInput = UiStyle.addLabeledInput(
                this, updateWebdavPanel, "WebDAV 更新目录（含 latest.json 与 APK）",
                "留空默认使用 …/日迹更新/",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);

        updCard.addView(updateWebdavPanel);

        // GitHub Release update panel
        updateGithubPanel = new LinearLayout(this);
        updateGithubPanel.setOrientation(LinearLayout.VERTICAL);
        updateGithubRepoInput = UiStyle.addLabeledInput(
                this, updateGithubPanel, "GitHub 仓库 (owner/repo)",
                AppConfig.DEFAULT_GITHUB_REPO, InputType.TYPE_CLASS_TEXT);
        updateGithubTokenInput = UiStyle.addLabeledInput(
                this, updateGithubPanel, "GitHub Token（私有仓库必填，公开可留空）",
                "github_pat_...", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        updCard.addView(updateGithubPanel);

        // Custom URL panel
        updateCustomPanel = new LinearLayout(this);
        updateCustomPanel.setOrientation(LinearLayout.VERTICAL);
        updateCustomUrlInput = UiStyle.addLabeledInput(
                this, updateCustomPanel, "更新清单 JSON 地址 (https://.../latest.json)",
                "https://example.com/riji/latest.json",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        updCard.addView(updateCustomPanel);

        LinearLayout updBtns = new LinearLayout(this);
        updBtns.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams ublp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ublp.setMargins(0, dp(14), 0, 0);

        Button checkUpdBtn = UiStyle.createTonalButton(this, "立即检查更新");
        checkUpdBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                saveUpdateFromUiSilent(false);
                runCheckUpdate(false);
            }
        });
        busyLockButtons.add(checkUpdBtn);
        LinearLayout.LayoutParams uhl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        uhl.setMargins(0, 0, dp(5), 0);
        updBtns.addView(checkUpdBtn, uhl);

        Button saveUpdBtn = UiStyle.createPrimaryButton(this, "保存更新配置");
        saveUpdBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                saveUpdateFromUiSilent(true);
            }
        });
        LinearLayout.LayoutParams uhr = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        uhr.setMargins(dp(5), 0, 0, 0);
        updBtns.addView(saveUpdBtn, uhr);
        updCard.addView(updBtns, ublp);

        root.addView(updCard, UiStyle.cardParams(this));

        // Card 2: Permissions & battery
        LinearLayout permCard = UiStyle.createCard(this);
        permCard.addView(UiStyle.createCardTitle(this, "系统权限与后台保活"));

        LinearLayout permRow = new LinearLayout(this);
        permRow.setOrientation(LinearLayout.HORIZONTAL);
        permRow.setGravity(Gravity.CENTER_VERTICAL);
        permRow.setPadding(0, dp(10), 0, dp(6));
        settingsPermState = new TextView(this);
        settingsPermState.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        settingsPermState.setTextColor(UiStyle.TEXT_PRIMARY);
        permRow.addView(settingsPermState, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button openPermBtn = UiStyle.createChipButton(this, "通知使用权 ›");
        openPermBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            }
        });
        permRow.addView(openPermBtn);
        permCard.addView(permRow);

        permCard.addView(UiStyle.createHairline(this, 4, 8));
        TextView tip = UiStyle.createSubtleText(this,
                "1. 在微信 / QQ / 荣耀运动健康及已监控应用内开启「通知显示详情 / 消息通知」\n"
                + "2. 荣耀 MagicOS / 华为手机：应用启动管理关闭“自动管理”，手动开启自启动、关联启动、后台活动；电池策略设为「无限制」\n"
                + "3. Android 13–15 遇“受限设置”：打开下方应用信息 → 右上角 ⋮ → 允许受限设置；覆盖升级后若提示未连接，先点一键重连或在通知使用权中关闭再重开「ArkMind」");
        tip.setLineSpacing(dp(3), 1f);
        permCard.addView(tip);



        Button appInfoBtn = UiStyle.createSecondaryButton(this, "打开应用信息（受限设置 / 电池无限制）");
        appInfoBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.fromParts("package", getPackageName(), null));
                startActivity(intent);
            }
        });
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        alp.setMargins(0, dp(10), 0, 0);
        permCard.addView(appInfoBtn, alp);
        root.addView(permCard, UiStyle.cardParams(this));


        return root;
    }

    private void applySyncModeSelection(String mode) {
        selectedSyncMode = mode;
        styleSegmentButtons(modeSegmentBtns, mode);
        dailyPanel.setVisibility(SyncScheduler.MODE_DAILY.equals(mode) ? View.VISIBLE : View.GONE);
        intervalPanel.setVisibility(SyncScheduler.MODE_INTERVAL.equals(mode) ? View.VISIBLE : View.GONE);
        manualPanel.setVisibility(SyncScheduler.MODE_OFF.equals(mode) ? View.VISIBLE : View.GONE);
        updateScheduleControls();
    }

    private void onPushSectionToggleChanged(Switch changedSwitch) {
        if (updatingPushSwitches) return;
        DigestFormatter.PushSections sec = new DigestFormatter.PushSections(
                pushSummarySwitch.isChecked(),
                pushWeatherStepsSwitch.isChecked(),
                pushTodosSwitch.isChecked(),
                pushPhotosSwitch.isChecked(),
                pushMealsSwitch.isChecked(),
                pushRawSwitch.isChecked(),
                pushStatsSwitch.isChecked());
        if (!sec.anyEnabled()) {
            updatingPushSwitches = true;
            changedSwitch.setChecked(true);
            updatingPushSwitches = false;
            Toast.makeText(this, "请至少保留一个日报推送内容大类", Toast.LENGTH_SHORT).show();
            return;
        }
        AppConfig.get(this).savePushSections(sec);
        UploadJob.reschedule(this);
        refreshTodayDigestSilentLocal();
    }

    private void refreshTodayDigestSilentLocal() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                UploadJob.refreshTodayDigestAfterDataChange(SetupActivity.this, false);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        refreshStatus();
                    }
                });
            }
        }, "rj-local-preview").start();
    }

    private void updateScheduleControls() {
        dailyClockValue.setText(SyncScheduler.formatClock(pendingDailyHour, pendingDailyMinute));
        int interval = AppConfig.get(this).getIntervalMinutes();
        String typed = intervalInput.getText().toString().trim();
        if (!typed.isEmpty()) {
            try {
                interval = Integer.parseInt(typed);
            } catch (NumberFormatException ignored) {
            }
        }
        String preview = SyncScheduler.formatNextRunDescription(
                selectedSyncMode, pendingDailyHour, pendingDailyMinute, interval, System.currentTimeMillis());
        schedulePreviewText.setText("计划预览：" + preview);
    }

    private void applyLlmFormatSelection(String format) {
        selectedLlmFormat = LlmClient.normalizeFormat(format);
        styleSegmentButtons(llmFormatSegmentBtns, selectedLlmFormat);
    }

    private void updateVisionInputStates() {
        boolean reuse = visionUseMainSwitch.isChecked();
        AppConfig cfg = AppConfig.get(this);
        visionBaseUrlInput.setEnabled(!reuse);
        visionBaseUrlInput.setAlpha(reuse ? 0.55f : 1.0f);
        visionApiKeyInput.setEnabled(!reuse);
        visionApiKeyInput.setAlpha(reuse ? 0.55f : 1.0f);
        for (TextView tv : visionFormatSegmentBtns.values()) {
            tv.setAlpha(reuse ? 0.55f : 1.0f);
        }
        if (reuse) {
            styleSegmentButtons(visionFormatSegmentBtns, selectedLlmFormat);
            visionModelInput.setHint("留空则复用主模型（" + cfg.getLlmModel() + "）");
        } else {
            styleSegmentButtons(visionFormatSegmentBtns, selectedVisionFormat);
            visionModelInput.setHint("例如 gpt-4o-mini / qwen-vl-max / claude-sonnet");
        }
    }

    private void applyUpdateChannelSelection(String channel) {
        selectedUpdateChannel = channel;
        styleSegmentButtons(updateChannelBtns, channel);
        updateWebdavPanel.setVisibility(AppConfig.UPDATE_CHANNEL_WEBDAV.equals(channel) ? View.VISIBLE : View.GONE);
        updateGithubPanel.setVisibility(AppConfig.UPDATE_CHANNEL_GITHUB.equals(channel) ? View.VISIBLE : View.GONE);
        updateCustomPanel.setVisibility(AppConfig.UPDATE_CHANNEL_CUSTOM.equals(channel) ? View.VISIBLE : View.GONE);
    }

    private void updateWebdavPathPreview() {
        String today = SyncScheduler.todayDay(System.currentTimeMillis());
        String baseRaw = webdavUrlInput.getText().toString().trim();
        if (baseRaw.isEmpty()) baseRaw = "https://dav.jianguoyun.com/dav/ArkMind/";
        while (baseRaw.endsWith("/")) baseRaw = baseRaw.substring(0, baseRaw.length() - 1);
        String rel = WebDavClient.relativeDayPath(today, organizeByYmSwitch.isChecked());
        webdavPathPreviewText.setText(
                "今日上传路径：" + baseRaw + "/" + SyncPathResolver.CAT_DAILY + "/" + rel
                        + "\n（语音日记 / 随身相机 / 随手拍同级自动分目录）");
    }

    private void updateTodoLookbackChips() {
        int active = AppConfig.get(this).getTodoLookbackDays();
        for (Map.Entry<Integer, TextView> e : todoLookbackChips.entrySet()) {
            boolean sel = (e.getKey() == active);
            TextView tv = e.getValue();
            if (sel) {
                tv.setBackground(UiStyle.rounded(this, UiStyle.BG_CARD, UiStyle.HAIRLINE, 1, 10));
                tv.setTextColor(UiStyle.PRIMARY);
                tv.setTypeface(Typeface.DEFAULT_BOLD);
            } else {
                tv.setBackgroundColor(0x00000000);
                tv.setTextColor(UiStyle.TEXT_SECONDARY);
                tv.setTypeface(Typeface.DEFAULT);
            }
        }
        if (generateTodoBtn != null) {
            generateTodoBtn.setText("根据近 " + active + " 天日报生成当日/当周待办");
        }
    }

    private void loadInputsFromConfig() {
        AppConfig cfg = AppConfig.get(this);
        pendingDailyHour = cfg.getDailyHour();
        pendingDailyMinute = cfg.getDailyMinute();
        intervalInput.setText(String.valueOf(cfg.getIntervalMinutes()));
        if (visionRelayTokenInput != null) {
            visionRelayTokenInput.setText(cfg.getVisionRelayToken());
        }
        applySyncModeSelection(cfg.getSyncMode());
        todoAutoOnSyncSwitch.setChecked(cfg.isTodoAutoOnSync());

        updatingPushSwitches = true;
        DigestFormatter.PushSections sec = cfg.getPushSections();
        pushSummarySwitch.setChecked(sec.dailySummary);
        pushWeatherStepsSwitch.setChecked(sec.weatherSteps);
        pushTodosSwitch.setChecked(sec.todos);
        pushPhotosSwitch.setChecked(sec.photoNotes);
        pushMealsSwitch.setChecked(sec.meals);
        pushRawSwitch.setChecked(sec.rawDetails);
        pushStatsSwitch.setChecked(sec.stats);
        if (pushVoiceMergeSwitch != null) pushVoiceMergeSwitch.setChecked(cfg.isPushVoiceMergeIntoDigest());
        if (pushRawPhotosSwitch != null) pushRawPhotosSwitch.setChecked(cfg.isPushRawPhotos());
        if (pushVoiceSummarySwitch != null) pushVoiceSummarySwitch.setChecked(cfg.isPushVoiceSummary());
        if (pushVoiceTranscriptSwitch != null) pushVoiceTranscriptSwitch.setChecked(cfg.isPushVoiceTranscript());
        if (pushVoiceSleepSwitch != null) pushVoiceSleepSwitch.setChecked(cfg.isPushVoiceSleep());
        if (pushVoiceSkillsSwitch != null) pushVoiceSkillsSwitch.setChecked(cfg.isPushVoiceSkills());
        applyVoicePushModeSelection(cfg.getVoicePushMode());
        if (pushCameraDiarySwitch != null) pushCameraDiarySwitch.setChecked(cfg.isPushCameraDiary());
        if (pushCameraAudioAlignSwitch != null) pushCameraAudioAlignSwitch.setChecked(cfg.isPushCameraAudioAlign());
        if (pushCameraActionsSwitch != null) pushCameraActionsSwitch.setChecked(cfg.isPushCameraActions());
        if (pushCameraWebhookSwitch != null) pushCameraWebhookSwitch.setChecked(cfg.isPushCameraWebhook());
        applyCameraPushModeSelection(cfg.getCameraPushMode());
        String[] allMods = new String[]{
                AppConfig.MOD_DAILY, AppConfig.MOD_VOICE, AppConfig.MOD_CAMERA, AppConfig.MOD_SNAPSHOT
        };
        for (String mod : allMods) {
            boolean follow = cfg.isModuleFollowGlobal(mod);
            Switch fSw = modFollowGlobalSwitches.get(mod);
            if (fSw != null) fSw.setChecked(follow);
            Switch lSw = modLanSwitches.get(mod);
            if (lSw != null) lSw.setChecked(cfg.isModuleUseLan(mod));
            Switch cSw = modCloudSwitches.get(mod);
            if (cSw != null) cSw.setChecked(cfg.isModuleUseCloud(mod));
            Switch wSw = modWebhookSwitches.get(mod);
            if (wSw != null) wSw.setChecked(cfg.isModuleUseWebhook(mod));
            Map<String, TextView> tBtns = modTimingBtns.get(mod);
            if (tBtns != null && !tBtns.isEmpty()) {
                styleSegmentButtons(tBtns, cfg.getModuleTiming(mod));
            }
            updateModuleOverrideVisibility(mod, follow);
        }
        refreshPushLogPreview();
        if (webhookEnableSwitch != null) webhookEnableSwitch.setChecked(cfg.isWebhookEnabled());
        if (webhookUrlInput != null) webhookUrlInput.setText(cfg.getWebhookUrl());
        if (webhookSecretInput != null) webhookSecretInput.setText(cfg.getWebhookSecret());
        updatingPushSwitches = false;

        if (healthNotifSwitch != null) {
            healthNotifSwitch.setChecked(cfg.isHealthNotifEnabled());
        }

        weatherAutoLocSwitch.setChecked(cfg.isWeatherAutoLocation());
        weatherCityInput.setText(cfg.getWeatherCity());
        stepsAutoSwitch.setChecked(cfg.isStepsAutoEnabled());

        llmEnableSwitch.setChecked(cfg.isLlmEnabled());
        llmFallbackSwitch.setChecked(cfg.isLlmFallbackLocal());
        applyLlmFormatSelection(cfg.getLlmApiFormat());
        llmBaseUrlInput.setText(cfg.getLlmBaseUrl());
        llmModelInput.setText(cfg.getLlmModel());
        llmApiKeyInput.setText("");
        llmApiKeyInput.setHint(cfg.getLlmApiKey().isEmpty()
                ? "请输入 API Key（例如 sk-or-v1-...）"
                : "API Key 已保存（" + cfg.maskedApiKey() + "，留空则保持不变）");

        visionUseMainSwitch.setChecked(cfg.isVisionUseMainApi());
        selectedVisionFormat = cfg.getVisionApiFormat();
        visionBaseUrlInput.setText(cfg.getVisionBaseUrl());
        visionModelInput.setText(cfg.getVisionModel());
        visionApiKeyInput.setText("");
        visionApiKeyInput.setHint(cfg.getVisionApiKey().isEmpty()
                ? "请输入独立视觉 API Key"
                : "API Key 已保存（" + cfg.maskedVisionApiKey() + "，留空则保持不变）");
        updateVisionInputStates();

        autoUpdateSwitch.setChecked(cfg.isAutoUpdateEnabled());
        applyUpdateChannelSelection(cfg.getUpdateChannel());
        updateWebdavUrlInput.setText(cfg.getUpdateWebdavUrl());
        updateGithubRepoInput.setText(cfg.getUpdateGithubRepo());
        updateGithubTokenInput.setText("");
        updateGithubTokenInput.setHint(cfg.getUpdateGithubToken().isEmpty()
                ? "私有仓库填入 GitHub Token（公开可留空）"
                : "Token 已保存（" + cfg.maskedGithubToken() + "，留空则保持不变）");
        updateCustomUrlInput.setText(cfg.getUpdateCustomJsonUrl());

        updateLanUiFromConfig(cfg);
        webdavUrlInput.setText(cfg.getWebdavUrl());
        webdavUserInput.setText(cfg.getWebdavUser());
        webdavPassInput.setText("");
        webdavPassInput.setHint(cfg.getWebdavPass().isEmpty()
                ? "请输入应用密码"
                : "密码已保存（留空则保持不变）");
        organizeByYmSwitch.setChecked(cfg.isOrganizeByYearMonth());
        updateWebdavPathPreview();
        updateTodoLookbackChips();

        for (Map.Entry<String, Switch> entry : sourceSwitches.entrySet()) {
            entry.getValue().setChecked(cfg.isSourceEnabled(entry.getKey()));
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        try {
            EventQueue.get(this).applyAutoDateAging(SyncScheduler.todayDay(System.currentTimeMillis()));
        } catch (Throwable ignored) {
        }
        try {
            VoiceCallActionBridge.flushPendingVoiceCallsAsync(this);
        } catch (Throwable ignored) {
        }
        refreshTodoList();
        WeixinListener.addStateListener(listenerStateCallback);
        Runnable voiceRefreshCb = new Runnable() {
            @Override
            public void run() {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!isFinishing() && !isDestroyed()) {
                            updateVoiceUi();
                        }
                    }
                });
            }
        };
        VoiceCaptureService.setStatusListener(voiceRefreshCb);
        VoiceTranscriber.setUiListener(voiceRefreshCb);
        VisionRelayService.setStatusListener(new Runnable() {
            @Override
            public void run() {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!isFinishing() && !isDestroyed()) {
                            updateVisionRelayCardUi();
                        }
                    }
                });
            }
        });
        if (WeixinListener.enabled(this)) {
            if (!WeixinListener.isConnected()) {
                if (!autoReconnectTriggeredInResume) {
                    autoReconnectTriggeredInResume = true;
                    WeixinListener.forceReconnectIfDisconnected(this, false);
                } else {
                    WeixinListener.requestRebindIfEnabled(this);
                }
                if (rootShell != null) {
                    rootShell.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if (!isFinishing() && !isDestroyed()) {
                                refreshStatus();
                            }
                        }
                    }, 1200L);
                    rootShell.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if (!isFinishing() && !isDestroyed()) {
                                refreshStatus();
                            }
                        }
                    }, 3000L);
                }
            } else {
                autoReconnectTriggeredInResume = false;
            }
            UploadJob.reschedule(this);
        } else {
            autoReconnectTriggeredInResume = false;
        }
        if (pendingInstallAfterPerm && AppUpdater.canRequestPackageInstalls(this)) {
            pendingInstallAfterPerm = false;
            try {
                startActivity(AppUpdater.createInstallIntent());
            } catch (Exception ex) {
                Toast.makeText(this, "启动安装失败：" + ex.getMessage(), Toast.LENGTH_LONG).show();
            }
        }
        refreshStatus();
        long nowResume = System.currentTimeMillis();
        if (nowResume - lastSilentTodoSyncMs > 15_000L) {
            lastSilentTodoSyncMs = nowResume;
            runSyncTodosWithDesktop(true);
        }
        maybeCheckUpdateSilently();
        StepTracker.sampleThrottledAsync(this);
        maybeRefreshTodayWeatherSilently();
        if (AppConfig.get(this).isVisionRelayAutoStart() && !VisionRelayService.isRunning()) {
            try {
                VisionRelayService.startRelay(this);
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    protected void onPause() {
        WeixinListener.removeStateListener(listenerStateCallback);
        VisionRelayService.setStatusListener(null);
        VoiceCaptureService.setStatusListener(null);
        VoiceTranscriber.setUiListener(null);
        stopVoicePlayback();
        super.onPause();
    }

    private static String formatRelativeSyncTime(long syncMs) {
        if (syncMs <= 0L) return "尚未同步";
        long diffSec = Math.max(0L, (System.currentTimeMillis() - syncMs) / 1000L);
        SimpleDateFormat hm = new SimpleDateFormat("HH:mm", Locale.US);
        String clock = hm.format(new Date(syncMs));
        if (diffSec < 60L) return "刚刚 (" + clock + ")";
        if (diffSec < 3600L) return (diffSec / 60L) + " 分钟前 (" + clock + ")";
        if (diffSec < 86400L) return (diffSec / 3600L) + " 小时前 (" + clock + ")";
        SimpleDateFormat mdHm = new SimpleDateFormat("MM-dd HH:mm", Locale.US);
        return mdHm.format(new Date(syncMs));
    }

    private void setProgressBarPercent(View fillView, View emptyView, int pct, int fillColor) {
        if (fillView == null || emptyView == null) return;
        int clamped = Math.max(0, Math.min(100, pct));
        fillView.setBackground(UiStyle.rounded(this, fillColor, 0, 0, 4));
        ViewGroup.LayoutParams flp = fillView.getLayoutParams();
        ViewGroup.LayoutParams elp = emptyView.getLayoutParams();
        if (flp instanceof LinearLayout.LayoutParams && elp instanceof LinearLayout.LayoutParams) {
            ((LinearLayout.LayoutParams) flp).weight = clamped;
            ((LinearLayout.LayoutParams) elp).weight = 100 - clamped;
            fillView.setLayoutParams(flp);
            emptyView.setLayoutParams(elp);
        }
    }

    private void updateVisionRelayCardUi() {
        if (visionRelayStatusText == null || visionRelayToggleBtn == null) return;
        AppConfig cfg = AppConfig.get(this);
        boolean running = VisionRelayService.isRunning();
        boolean btListening = VisionRelayService.isBtListening();
        int port = running ? VisionRelayService.getBoundPort() : cfg.getVisionRelayPort();
        int pending = VisionRelayService.pendingCount(this);
        int sessionRec = VisionRelayService.getSessionReceivedCount();
        String boundName = cfg.getVisionBtBoundName();
        String boundMac = cfg.getVisionBtBoundMac();
        boolean isBound = !boundMac.isEmpty();
        int lastBatMv = cfg.getVisionBtLastBatteryMv();
        int lastBatPct = cfg.getVisionBtLastBatteryPct();
        boolean charging = cfg.isVisionCamCharging();
        long fsUsed = cfg.getVisionCamFsUsedBytes();
        long fsTotal = cfg.getVisionCamFsTotalBytes();
        int camQueued = cfg.getVisionCamQueuedCount();
        int totalCaptured = cfg.getVisionCamTotalCaptured();
        int intervalSec = cfg.getVisionCamIntervalSec();
        int batchSize = cfg.getVisionCamBatchSize();
        long lastSyncMs = cfg.getVisionBtLastSyncMs();
        String lastMsg = cfg.getVisionRelayLastStatus();
        VisionDiaryProcessor.TodayCameraStats todayStats = VisionDiaryProcessor.getTodayStats(this);

        // 1. Update Hardware Status Dashboard Card
        if (camDashTitleTv != null) {
            String displayName = isBound
                    ? (boundName.isEmpty() ? "ArkMind-Cam" : boundName)
                    : "随身相机（未绑定）";
            camDashTitleTv.setText(displayName);
        }
        if (camDashBadgeTv != null) {
            if (!isBound) {
                camDashBadgeTv.setText("○ 待绑定");
                camDashBadgeTv.setTextColor(UiStyle.TEXT_MUTED);
                camDashBadgeTv.setBackground(UiStyle.rounded(this, UiStyle.BG_SUBTLE, 0, 0, 20));
            } else if (running && btListening) {
                camDashBadgeTv.setText(charging ? "⚡ 充电中 · 蓝牙就绪" : "● 已绑定 · 蓝牙就绪");
                camDashBadgeTv.setTextColor(UiStyle.OK_TEXT);
                camDashBadgeTv.setBackground(UiStyle.rounded(this, UiStyle.OK_BG, 0, 0, 20));
            } else if (running) {
                camDashBadgeTv.setText("● 热点接收运行中");
                camDashBadgeTv.setTextColor(UiStyle.PRIMARY_TEXT);
                camDashBadgeTv.setBackground(UiStyle.rounded(this, UiStyle.PRIMARY_SOFT, 0, 0, 20));
            } else {
                camDashBadgeTv.setText("● 已绑定 · 接收已停");
                camDashBadgeTv.setTextColor(UiStyle.WARN_TEXT);
                camDashBadgeTv.setBackground(UiStyle.rounded(this, UiStyle.WARN_BG, 0, 0, 20));
            }
        }
        if (camDashSubTv != null) {
            if (isBound) {
                camDashSubTv.setText("蓝牙地址 " + boundMac
                        + " · 最近通信：" + formatRelativeSyncTime(lastSyncMs)
                        + "\n采集节奏：每 " + intervalSec + " 秒自动抓拍 · 满 " + batchSize + " 张免热点自动回传");
            } else {
                camDashSubTv.setText("按住相机侧键 1.5 秒（或插上 USB 电）看到蓝灯慢闪后，点击下方按钮一键绑定");
            }
        }

        // Tile 1: Battery % + Voltage + Charging state
        if (camBatValTv != null && camBatSubTv != null) {
            if (lastBatPct >= 0) {
                camBatValTv.setText(lastBatPct + "%" + (charging ? " ⚡" : ""));
                int batColor = lastBatPct <= 20 ? UiStyle.ERR_TEXT
                        : (lastBatPct <= 40 ? UiStyle.WARN_TEXT : UiStyle.OK_TEXT);
                camBatValTv.setTextColor(batColor);
                setProgressBarPercent(camBatFillView, camBatEmptyView, lastBatPct, batColor);
                String voltStr = lastBatMv > 0
                        ? String.format(Locale.US, "%.2fV", lastBatMv / 1000.0)
                        : "";
                String stateNote = charging ? "USB 供电/充电中"
                        : (lastBatPct <= 20 ? "电量偏低，建议充电" : "休眠续航正常");
                camBatSubTv.setText((voltStr.isEmpty() ? "" : (voltStr + " · ")) + stateNote);
            } else {
                camBatValTv.setText("--%");
                camBatValTv.setTextColor(UiStyle.TEXT_MUTED);
                setProgressBarPercent(camBatFillView, camBatEmptyView, 0, UiStyle.TEXT_MUTED);
                camBatSubTv.setText("下次连接相机后自动同步电量");
            }
        }

        // Tile 2: Camera Flash / Memory usage & estimated offline capacity
        if (camMemValTv != null && camMemSubTv != null) {
            if (fsTotal > 0) {
                long safeUsed = Math.max(0L, Math.min(fsTotal, fsUsed));
                long freeBytes = Math.max(0L, fsTotal - safeUsed);
                int usedPct = Math.round(safeUsed * 100f / (float) fsTotal);
                int freePhotos = VisionBluetoothProtocol.estimateRemainingPhotoCapacity(safeUsed, fsTotal);
                camMemValTv.setText("空闲 " + VisionBluetoothProtocol.formatBytesCompact(freeBytes));
                int memColor = usedPct >= 85 ? UiStyle.WARN_TEXT : UiStyle.PRIMARY;
                camMemValTv.setTextColor(UiStyle.TEXT_PRIMARY);
                setProgressBarPercent(camMemFillView, camMemEmptyView, Math.max(usedPct, safeUsed > 0 ? 3 : 0), memColor);
                camMemSubTv.setText("已用 " + VisionBluetoothProtocol.formatBytesCompact(safeUsed)
                        + " / " + VisionBluetoothProtocol.formatBytesCompact(fsTotal)
                        + " (" + usedPct + "%)\n还可离线缓存约 " + Math.max(0, freePhotos) + " 张");
            } else {
                camMemValTv.setText(isBound ? "约 2.06 MB" : "--");
                camMemValTv.setTextColor(isBound ? UiStyle.TEXT_PRIMARY : UiStyle.TEXT_MUTED);
                setProgressBarPercent(camMemFillView, camMemEmptyView, 0, UiStyle.PRIMARY);
                camMemSubTv.setText(isBound ? "下次相机回传后显示精确闪存占用" : "内置 2MB 环形闪存（约存 43 张）");
            }
        }

        // Tile 3: Camera Queued Photos + Phone Pending Queue + Total Lifetime Captures
        if (camPhotoValTv != null && camPhotoSubTv != null) {
            int camQ = Math.max(0, camQueued);
            if (pending > 0) {
                camPhotoValTv.setText("手机待提炼 " + pending + " 张");
                camPhotoValTv.setTextColor(UiStyle.ACCENT_PHOTO);
            } else if (camQ > 0) {
                camPhotoValTv.setText("机身待传 " + camQ + " 张");
                camPhotoValTv.setTextColor(UiStyle.PRIMARY_TEXT);
            } else {
                camPhotoValTv.setText(isBound ? "队列已清空 (0)" : "--");
                camPhotoValTv.setTextColor(isBound ? UiStyle.OK_TEXT : UiStyle.TEXT_MUTED);
            }
            StringBuilder psb = new StringBuilder();
            psb.append("机身积压：").append(camQueued >= 0 ? (camQueued + " 张") : "0 张");
            psb.append(" · 手机待炼：").append(pending).append(" 张");
            if (totalCaptured >= 0) {
                psb.append("\n相机累计抓拍：").append(totalCaptured).append(" 张");
            } else if (sessionRec > 0) {
                psb.append("\n本次运行已收：").append(sessionRec).append(" 张");
            }
            camPhotoSubTv.setText(psb.toString());
        }

        // Tile 4: Today's Visual Diary Statistics
        if (camTodayValTv != null && camTodaySubTv != null) {
            camTodayValTv.setText("今日收 " + todayStats.receivedCount + " 张");
            camTodayValTv.setTextColor(todayStats.receivedCount > 0 ? UiStyle.TEXT_PRIMARY : UiStyle.TEXT_MUTED);
            int filtered = todayStats.filteredJunkCount + todayStats.filteredDupCount;
            camTodaySubTv.setText("提炼高价值记录：" + todayStats.distilledEntryCount + " 条"
                    + "\n自动筛除废片/重复：" + filtered + " 张");
        }

        if (visionBtBindBtn != null) {
            visionBtBindBtn.setText(isBound
                    ? "蓝牙立即连接相机（刷新电量内存 & 拉取新图）"
                    : "蓝牙一键绑定相机 / 立即拉取（免热点）");
        }

        // 2. Update Receiver Service Status Card
        StringBuilder sb = new StringBuilder();
        sb.append(running ? "● 后台接收服务运行中" : "○ 后台接收服务已停止")
                .append(btListening ? "（蓝牙免热点就绪" : "（")
                .append(btListening ? " · 备用端口 " : "端口 ").append(port).append("）");
        if (running) {
            List<String> ips = VisionRelayManager.listLocalIpv4Hints();
            if (!ips.isEmpty()) {
                sb.append("\n备用热点地址：").append(ips.get(0)).append(":").append(port);
            }
        }
        if (!lastMsg.isEmpty()) {
            sb.append("\n最近动态：").append(lastMsg);
        }
        visionRelayStatusText.setText(sb.toString());
        refreshVisionPhotoAndCamCfgUi();
        visionRelayToggleBtn.setText(running ? "停止后台接收" : "开启后台接收");
    }

    private void toggleVisionRelayService() {
        AppConfig cfg = AppConfig.get(this);
        if (visionRelayTokenInput != null) {
            cfg.setVisionRelayToken(visionRelayTokenInput.getText().toString().trim());
        }
        saveLanFromUiSilent();
        if (VisionRelayService.isRunning()) {
            VisionRelayService.stopRelay(this);
            Toast.makeText(this, "已停止随身相机接收服务", Toast.LENGTH_SHORT).show();
        } else {
            if (!VisionBluetoothRelay.hasConnectPermission(this)) {
                pendingVisionBtScanBind = false;
                requestPermissions(VisionBluetoothRelay.requiredPermissions(), REQ_PERM_VISION_BT);
                return;
            }
            VisionRelayService.startRelay(this);
            Toast.makeText(this, "随身相机蓝牙免热点接收已开启", Toast.LENGTH_SHORT).show();
        }
        if (rootShell != null) {
            rootShell.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (!isFinishing() && !isDestroyed()) updateVisionRelayCardUi();
                }
            }, 350L);
        }
    }

    private void runScanAndBindVisionCameraBt() {
        AppConfig cfg = AppConfig.get(this);
        if (visionRelayTokenInput != null) {
            cfg.setVisionRelayToken(visionRelayTokenInput.getText().toString().trim());
        }
        saveLanFromUiSilent();
        if (!VisionBluetoothRelay.hasScanPermission(this)) {
            pendingVisionBtScanBind = true;
            requestPermissions(VisionBluetoothRelay.requiredPermissions(), REQ_PERM_VISION_BT);
            return;
        }
        setBusy(true);
        Toast.makeText(this, "正在扫描并蓝牙连接 ArkMind-Cam（请确保相机蓝灯闪烁或插电唤醒）...", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final VisionBluetoothRelay.ConnectResult res =
                        VisionRelayService.scanAndBindBluetoothCamera(SetupActivity.this);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false);
                        updateVisionRelayCardUi();
                        Toast.makeText(SetupActivity.this, res.message, Toast.LENGTH_LONG).show();
                    }
                });
            }
        }, "vision-bt-scan-bind").start();
    }

    private void runFlushVisionRelayNow() {
        saveLanFromUiSilent();
        setBusy(true);
        Toast.makeText(this, "正在端侧提炼随身相机视觉日记并同步...", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final VisionRelayManager.FlushResult res = VisionRelayService.flushPending(SetupActivity.this);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false);
                        updateVisionRelayCardUi();
                        Toast.makeText(SetupActivity.this, res.message, Toast.LENGTH_LONG).show();
                    }
                });
            }
        }, "vision-relay-manual-flush").start();
    }

    private void attemptForceReconnectListener() {
        if (!WeixinListener.enabled(this)) {
            Toast.makeText(this, "请先开启系统“通知使用权”", Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            return;
        }
        if (WeixinListener.isConnected()) {
            Toast.makeText(this, "通知监听服务运行正常", Toast.LENGTH_SHORT).show();
            refreshStatus();
            return;
        }
        WeixinListener.forceReconnectIfDisconnected(this, true);
        Toast.makeText(this, "正在重新绑定通知监听服务…", Toast.LENGTH_SHORT).show();
        if (rootShell != null) {
            rootShell.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (isFinishing() || isDestroyed()) return;
                    refreshStatus();
                    if (WeixinListener.isConnected()) {
                        Toast.makeText(SetupActivity.this, "通知监听服务已恢复连接！", Toast.LENGTH_SHORT).show();
                    } else {
                        new AlertDialog.Builder(SetupActivity.this)
                                .setTitle("仍未连接到系统通知服务")
                                .setMessage("覆盖升级或系统限制后，系统可能尚未恢复绑定。\n\n请在下一步「通知使用权」中将「ArkMind」关闭再重新开启即可立即恢复；荣耀手机也请确认「应用启动管理 → ArkMind」已关闭自动管理并允许后台活动。")
                                .setPositiveButton("去通知使用权", new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface dialog, int which) {
                                        startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                                    }
                                })
                                .setNegativeButton("稍后", null)
                                .show();
                    }
                }
            }, 1800L);
        }
    }

    private void maybeRefreshTodayWeatherSilently() {
        if (weatherAutoInitStarted) return;
        final AppConfig cfg = AppConfig.get(this);
        if (!cfg.isPushWeatherSteps()) return;
        boolean canResolve = cfg.hasWeatherCoords()
                || (cfg.isWeatherAutoLocation() && WeatherClient.hasLocationPermission(this))
                || !cfg.getWeatherCity().trim().isEmpty();
        if (!canResolve) return;

        final String today = SyncScheduler.todayDay(System.currentTimeMillis());
        EventQueue.DailyContext existing = EventQueue.get(this).getDailyContext(today);
        if (existing != null && existing.hasWeather()
                && (System.currentTimeMillis() - existing.weatherUpdatedMs < WeatherClient.CACHE_TTL_MS)) {
            return;
        }
        weatherAutoInitStarted = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                WeatherClient.WeatherSnapshot snap = WeatherClient.refreshDayWeather(
                        SetupActivity.this, today, false);
                if (snap != null) {
                    UploadJob.refreshTodayDigestAfterDataChange(SetupActivity.this, false);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            refreshStatus();
                        }
                    });
                }
            }
        }, "rj-weather-init").start();
    }

    @Override
    public void onRequestPermissionsResult(
            int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERM_ACTIVITY) {
            if (StepTracker.hasPermission(this)) {
                sampleStepsAndUpdateUi();
            } else {
                Toast.makeText(this, "未授予健身运动权限，无法读取手机计步器", Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQ_PERM_LOCATION) {
            if (WeatherClient.hasLocationPermission(this)) {
                refreshTodayWeatherInteractive();
            } else {
                Toast.makeText(this, "未授予定位权限，可在下方输入默认城市获取天气", Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQ_PERM_RECORD_AUDIO) {
            if (grantResults != null && grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                VoiceCaptureService.start(this);
                updateVoiceUi();
                Toast.makeText(this, "已开启全天语音收音", Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, "未授予麦克风权限，无法开启全天收音", Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQ_PERM_VISION_BT) {
            if (VisionBluetoothRelay.hasConnectPermission(this)) {
                if (pendingVisionBtScanBind && VisionBluetoothRelay.hasScanPermission(this)) {
                    pendingVisionBtScanBind = false;
                    runScanAndBindVisionCameraBt();
                } else {
                    pendingVisionBtScanBind = false;
                    VisionRelayService.startRelay(this);
                    updateVisionRelayCardUi();
                    Toast.makeText(this, "已开启随身相机蓝牙免热点接收服务", Toast.LENGTH_SHORT).show();
                }
            } else {
                pendingVisionBtScanBind = false;
                VisionRelayService.startRelay(this);
                updateVisionRelayCardUi();
                Toast.makeText(this, "未授予附近设备蓝牙权限，仅开启热点端口接收", Toast.LENGTH_LONG).show();
            }
        }
    }

    private void maybeCheckUpdateSilently() {
        if (autoUpdateCheckStarted) return;
        AppConfig cfg = AppConfig.get(this);
        if (!cfg.isAutoUpdateEnabled()) return;
        long elapsed = System.currentTimeMillis() - cfg.getLastUpdateCheckMs();
        if (elapsed >= 0 && elapsed < AUTO_UPDATE_INTERVAL_MS) return;

        // Ensure configured channel actually has a valid endpoint before background check
        String ch = cfg.getUpdateChannel();
        if (AppConfig.UPDATE_CHANNEL_WEBDAV.equals(ch) && !cfg.hasWebdav()) return;
        if (AppConfig.UPDATE_CHANNEL_CUSTOM.equals(ch) && cfg.getUpdateCustomJsonUrl().isEmpty()) return;

        autoUpdateCheckStarted = true;
        runCheckUpdate(true);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_OPEN_CONFIG) {
            if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
            Uri uri = data.getData();
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IllegalArgumentException("无法读取所选文件");
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int total = 0;
                int n;
                while ((n = in.read(buf)) != -1) {
                    total += n;
                    if (total > MAX_CONFIG_BYTES) throw new IllegalArgumentException("文件过大，不是有效的配置文件");
                    out.write(buf, 0, n);
                }
                String imported = AppConfig.importJson(this, new String(out.toByteArray(), StandardCharsets.UTF_8));
                UploadJob.reschedule(this);
                loadInputsFromConfig();
                refreshStatus();
                Toast.makeText(this, "已导入：" + imported, Toast.LENGTH_LONG).show();
            } catch (Exception ex) {
                Toast.makeText(this, "导入失败：" + WebDavClient.explain(ex), Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQ_CAPTURE_MEAL_PHOTO) {
            if (resultCode == RESULT_OK) {
                processMealImageUris(Collections.singletonList(AppFileProvider.cameraUri()));
            } else {
                AppFileProvider.clearCameraFile(this);
            }
        } else if (requestCode == REQ_PICK_MEAL_IMAGES) {
            if (resultCode != RESULT_OK || data == null) return;
            List<Uri> uris = extractUrisFromPickerIntent(data, MealImageProcessor.MAX_IMAGES_PER_ENTRY);
            if (!uris.isEmpty()) {
                processMealImageUris(uris);
            }
        } else if (requestCode == REQ_CAPTURE_PHOTO_NOTE) {
            if (resultCode == RESULT_OK) {
                switchTab(TAB_RECORD);
                switchRecordSubTab(SUBTAB_PHOTO);
                processPhotoNoteImageUris(Collections.singletonList(AppFileProvider.photoNoteCameraUri()));
            } else {
                AppFileProvider.clearPhotoNoteCameraFile(this);
            }
        } else if (requestCode == REQ_PICK_PHOTO_NOTE_IMAGES) {
            if (resultCode != RESULT_OK || data == null) return;
            List<Uri> uris = extractUrisFromPickerIntent(data, PhotoNoteProcessor.MAX_IMAGES_PER_ENTRY);
            if (!uris.isEmpty()) {
                switchTab(TAB_RECORD);
                switchRecordSubTab(SUBTAB_PHOTO);
                processPhotoNoteImageUris(uris);
            }
        } else if (requestCode == REQ_PICK_AUDIO_IMPORT) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                importExternalAudioUri(data.getData());
            }
        } else if (requestCode == REQ_PICK_VOICEPRINT_IMPORT) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                importVoiceprintFromUri(data.getData(), null);
            }
        } else if (requestCode == REQ_PICK_HEALTH_IMAGES) {
            if (resultCode != RESULT_OK || data == null) return;
            List<Uri> uris = extractUrisFromPickerIntent(data, HealthImageProcessor.MAX_IMAGES);
            if (!uris.isEmpty()) {
                switchTab(TAB_RECORD);
                switchRecordSubTab(SUBTAB_HEALTH);
                processHealthImageUris(uris);
            }
        } else if (requestCode == REQ_UNKNOWN_APP_SOURCES) {
            if (pendingInstallAfterPerm && AppUpdater.canRequestPackageInstalls(this)) {
                pendingInstallAfterPerm = false;
                try {
                    startActivity(AppUpdater.createInstallIntent());
                } catch (Exception ex) {
                    Toast.makeText(this, "启动安装失败：" + ex.getMessage(), Toast.LENGTH_LONG).show();
                }
            }
        }
    }

    private static List<Uri> extractUrisFromPickerIntent(Intent data, int maxImages) {
        List<Uri> uris = new ArrayList<Uri>();
        if (data == null) return uris;
        ClipData clip = data.getClipData();
        if (clip != null && clip.getItemCount() > 0) {
            int count = Math.min(maxImages, clip.getItemCount());
            for (int i = 0; i < count; i++) {
                Uri u = clip.getItemAt(i).getUri();
                if (u != null) uris.add(u);
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        return uris;
    }

    @SuppressWarnings("deprecation")
    private static Uri getParcelableUriExtra(Intent intent, String key) {
        if (Build.VERSION.SDK_INT >= 33) {
            return intent.getParcelableExtra(key, Uri.class);
        }
        Object val = intent.getParcelableExtra(key);
        return val instanceof Uri ? (Uri) val : null;
    }

    @SuppressWarnings("deprecation")
    private static ArrayList<Uri> getParcelableUriListExtra(Intent intent, String key) {
        if (Build.VERSION.SDK_INT >= 33) {
            return intent.getParcelableArrayListExtra(key, Uri.class);
        }
        return intent.getParcelableArrayListExtra(key);
    }

    private List<Uri> extractSharedImageUris(Intent intent) {
        Set<Uri> deduped = new LinkedHashSet<Uri>();
        String action = intent.getAction();
        if (Intent.ACTION_SEND.equals(action)) {
            Uri single = getParcelableUriExtra(intent, Intent.EXTRA_STREAM);
            if (single != null) deduped.add(single);
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            ArrayList<Uri> many = getParcelableUriListExtra(intent, Intent.EXTRA_STREAM);
            if (many != null) {
                for (Uri u : many) {
                    if (u != null) {
                        deduped.add(u);
                        if (deduped.size() >= PhotoNoteProcessor.MAX_IMAGES_PER_ENTRY) break;
                    }
                }
            }
        }
        ClipData clip = intent.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount()
                    && deduped.size() < PhotoNoteProcessor.MAX_IMAGES_PER_ENTRY; i++) {
                Uri u = clip.getItemAt(i).getUri();
                if (u != null) deduped.add(u);
            }
        }
        return new ArrayList<Uri>(deduped);
    }

    private void handleIncomingShareIntent(Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (!Intent.ACTION_SEND.equals(action) && !Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            return;
        }
        String type = intent.getType();
        if (type != null && type.startsWith("audio/")) {
            Uri audioUri = getParcelableUriExtra(intent, Intent.EXTRA_STREAM);
            intent.setAction(null);
            if (audioUri != null) {
                switchTab(TAB_RECORD);
                switchRecordSubTab(SUBTAB_VOICE);
                importExternalAudioUri(audioUri);
            } else {
                Toast.makeText(this, "未在分享内容中检测到可用音频", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        if (type != null && !type.startsWith("image/") && !"*/*".equals(type)) {
            return;
        }
        final List<Uri> sharedUris = extractSharedImageUris(intent);
        intent.setAction(null);
        if (sharedUris.isEmpty()) {
            Toast.makeText(this, "未在分享内容中检测到可用图片", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("收到分享图片（" + sharedUris.size() + " 张）")
                .setMessage("请选择识别类型（原图仅用于本次识别，不保存、不同步上传）：")
                .setItems(new CharSequence[]{
                        "识别为日常小计",
                        "识别为饮食记录",
                        "识别为身体状况（步数+睡眠）"
                }, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            switchTab(TAB_RECORD);
                            switchRecordSubTab(SUBTAB_PHOTO);
                            if (ensureVisionReadyOrJump()) {
                                processPhotoNoteImageUris(sharedUris);
                            }
                        } else if (which == 1) {
                            switchTab(TAB_RECORD);
                            switchRecordSubTab(SUBTAB_MEAL);
                            if (ensureVisionReadyOrJump()) {
                                processMealImageUris(sharedUris);
                            }
                        } else {
                            switchTab(TAB_RECORD);
                            switchRecordSubTab(SUBTAB_HEALTH);
                            if (ensureVisionReadyOrJump()) {
                                processHealthImageUris(sharedUris);
                            }
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ==================== PHOTO NOTE & MEAL ACTIONS ====================

    private boolean ensureVisionReadyOrJump() {
        AppConfig cfg = AppConfig.get(this);
        if (cfg.hasVisionConfigured()) return true;
        Toast.makeText(this, "请先在「设置 → 模型配置」中配置视觉模型与 API Key", Toast.LENGTH_LONG).show();
        openSettingsSection(SUBSET_AI);
        return false;
    }

    private void launchSystemCamera(Uri captureUri, String clipLabel, int requestCode) {
        if (!ensureVisionReadyOrJump()) return;
        try {
            Intent intent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            intent.putExtra(MediaStore.EXTRA_OUTPUT, captureUri);
            intent.setClipData(ClipData.newRawUri(clipLabel, captureUri));
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            startActivityForResult(intent, requestCode);
        } catch (ActivityNotFoundException ex) {
            Toast.makeText(this, "未找到系统相机应用，请尝试「相册选图」", Toast.LENGTH_LONG).show();
        } catch (Exception ex) {
            Toast.makeText(this, "启动相机失败：" + ex.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void launchImageDocumentPicker(int requestCode) {
        if (!ensureVisionReadyOrJump()) return;
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("image/*");
            intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(intent, requestCode);
        } catch (Exception ex) {
            Toast.makeText(this, "打开相册失败：" + ex.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void launchPhotoNoteCamera() {
        launchSystemCamera(AppFileProvider.photoNoteCameraUri(), "photo_note_capture", REQ_CAPTURE_PHOTO_NOTE);
    }

    private void launchPhotoNoteAlbumPicker() {
        launchImageDocumentPicker(REQ_PICK_PHOTO_NOTE_IMAGES);
    }

    private void archiveSnapshotPhotosIfEnabled(List<Uri> uris, String tag) {
        AppConfig cfg = AppConfig.get(this);
        if (!cfg.isPushRawPhotos() || uris == null || uris.isEmpty()) return;
        String day = SyncScheduler.todayDay(System.currentTimeMillis());
        String clock = new java.text.SimpleDateFormat("HHmmss", Locale.US).format(new java.util.Date());
        int idx = 0;
        for (Uri u : uris) {
            if (u == null) continue;
            idx++;
            try {
                java.io.InputStream is = getContentResolver().openInputStream(u);
                if (is == null) continue;
                java.io.ByteArrayOutputStream baos = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = is.read(buf)) >= 0) baos.write(buf, 0, n);
                is.close();
                byte[] bytes = baos.toByteArray();
                if (bytes.length == 0) continue;
                String filename = tag + "_" + clock + "_" + idx + ".jpg";
                boolean lanDone = false;
                if (cfg.allowLanSync() && cfg.hasDesktopApi()) {
                    try {
                        ArkMindSyncBridge.uploadMediaViaLan(
                                cfg, SyncPathResolver.CAT_SNAPSHOT, day, filename, bytes, "image/jpeg");
                        lanDone = true;
                    } catch (Exception ignored) {}
                }
                String mode = cfg.getSyncChannelMode();
                boolean shouldCloud = cfg.allowCloudSync() && cfg.hasWebdav()
                        && (AppConfig.SYNC_CHANNEL_BOTH.equals(mode) || !lanDone);
                if (shouldCloud) {
                    try {
                        String[] subdirs = SyncPathResolver.buildWebDavMediaSubdirs(
                                SyncPathResolver.CAT_SNAPSHOT, day);
                        WebDavClient.uploadBinary(
                                cfg.getWebdavUrl(), subdirs, filename,
                                cfg.getWebdavUser(), cfg.getWebdavPass(), bytes, "image/jpeg");
                    } catch (Exception ignored) {}
                }
            } catch (Exception ignored) {}
        }
    }

    private void processPhotoNoteImageUris(final List<Uri> uris) {
        final String catHint = selectedPhotoCategory;
        final String note = photoNoteInput.getText().toString().trim();
        final AlertDialog waitDlg = new AlertDialog.Builder(this)
                .setTitle("正在识别并总结图片信息")
                .setMessage("正在用视觉大模型提取主题、要点与待办…\n原图仅用于本次识别，完成后会立即清理，不会同步上传。")
                .setCancelable(false)
                .show();
        setBusy(true);
        new Thread(new Runnable() {
            @Override
            public void run() {
                PhotoNoteProcessor.AnalysisResult result = null;
                String err = null;
                try {
                    result = PhotoNoteProcessor.analyzeImages(SetupActivity.this, catHint, uris, note);
                    archiveSnapshotPhotosIfEnabled(uris, "note");
                } catch (Exception ex) {
                    err = LlmClient.explain(ex);
                } finally {
                    AppFileProvider.clearPhotoNoteCameraFile(SetupActivity.this);
                }
                final PhotoNoteProcessor.AnalysisResult finalResult = result;
                final String finalErr = err;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false);
                        try {
                            waitDlg.dismiss();
                        } catch (Exception ignored) {
                        }
                        if (finalErr != null) {
                            Toast.makeText(SetupActivity.this, "拍照识图失败：" + finalErr, Toast.LENGTH_LONG).show();
                        } else if (finalResult != null) {
                            showPhotoNoteEditDialog(
                                    null,
                                    finalResult.category,
                                    finalResult.title,
                                    finalResult.summary,
                                    finalResult.joinedKeyPoints(),
                                    note,
                                    finalResult.actionItems);
                        }
                    }
                });
            }
        }, "zb-photo-vision").start();
    }

    private int addExtractedActionItemsAsTodayTodos(
            EventQueue queue, String today, List<String> actionItems) {
        if (actionItems == null || actionItems.isEmpty()) return 0;
        String weekKey = SyncScheduler.weekStartDay(today);
        long thirtyDaysAgo = System.currentTimeMillis() - 30L * 24L * 3600L * 1000L;
        Set<String> blockedNorms = new LinkedHashSet<String>();
        for (EventQueue.TodoItem t : queue.openTodosForScopeAndTarget(EventQueue.TodoItem.SCOPE_DAILY, today)) {
            blockedNorms.add(t.normTitle.isEmpty() ? TodoPlanner.normalizeTitle(t.title) : t.normTitle);
        }
        for (EventQueue.TodoItem t : queue.openTodosForScopeAndTarget(EventQueue.TodoItem.SCOPE_WEEKLY, weekKey)) {
            blockedNorms.add(t.normTitle.isEmpty() ? TodoPlanner.normalizeTitle(t.title) : t.normTitle);
        }
        for (EventQueue.TodoItem t : queue.recentTodosByStatus(EventQueue.TodoItem.STATUS_DONE, thirtyDaysAgo)) {
            blockedNorms.add(t.normTitle.isEmpty() ? TodoPlanner.normalizeTitle(t.title) : t.normTitle);
        }
        for (EventQueue.TodoItem t : queue.recentTodosByStatus(EventQueue.TodoItem.STATUS_DISMISSED, thirtyDaysAgo)) {
            blockedNorms.add(t.normTitle.isEmpty() ? TodoPlanner.normalizeTitle(t.title) : t.normTitle);
        }

        int added = 0;
        for (String raw : actionItems) {
            String clean = PhotoNoteProcessor.cleanBulletPrefix(raw);
            if (clean.isEmpty()) continue;
            if (clean.length() > 60) clean = clean.substring(0, 60) + "…";
            String norm = TodoPlanner.normalizeTitle(clean);
            if (TodoPlanner.isDuplicateTitle(norm, blockedNorms)) continue;
            blockedNorms.add(norm);
            queue.addTodo(
                    EventQueue.TodoItem.SCOPE_DAILY,
                    today,
                    clean,
                    norm,
                    "来自日常小计提取",
                    EventQueue.TodoItem.ORIGIN_AI,
                    "日常小计");
            added++;
        }
        return added;
    }

    private void showPhotoNoteEditDialog(
            final EventQueue.PhotoNoteRecord existing,
            String initialCategory,
            String initialTitle,
            String initialSummary,
            String initialDetails,
            String initialNote,
            final List<String> detectedActionItems) {
        ScrollView sv = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = dp(16);
        box.setPadding(p, dp(12), p, dp(8));

        final String[] pickedCat = new String[]{
                EventQueue.PhotoNoteRecord.normalizeCategory(
                        existing != null ? existing.category : initialCategory)
        };
        final Map<String, TextView> dlgCatBtns = new LinkedHashMap<String, TextView>();
        LinearLayout segRow = createSegmentedTrack();
        for (final String cat : EventQueue.PhotoNoteRecord.ALL_CATEGORIES) {
            TextView tv = new TextView(this);
            tv.setText(EventQueue.PhotoNoteRecord.categoryShortLabel(cat));
            tv.setGravity(Gravity.CENTER);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            tv.setPadding(dp(4), dp(7), dp(4), dp(7));
            tv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    pickedCat[0] = cat;
                    styleSegmentButtons(dlgCatBtns, cat);
                }
            });
            dlgCatBtns.put(cat, tv);
            segRow.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        styleSegmentButtons(dlgCatBtns, pickedCat[0]);
        box.addView(segRow);

        final EditText titleEt = UiStyle.addLabeledInput(
                this, box, "主题标题", "例如：海化联调评审会白板结论", InputType.TYPE_CLASS_TEXT);
        titleEt.setText(existing != null ? existing.title : (initialTitle == null ? "" : initialTitle));

        final EditText summaryEt = UiStyle.addLabeledInput(
                this, box, "核心总结（将写入日报「日常小计」）", "简明概括图片主要信息、时间、人名或结论",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        summaryEt.setMinLines(2);
        summaryEt.setText(existing != null ? existing.summary : (initialSummary == null ? "" : initialSummary));

        final EditText detailsEt = UiStyle.addLabeledInput(
                this, box, "关键要点（每行一条，可选）", "每行一条要点，留空则仅保留上方总结",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        detailsEt.setMinLines(3);
        detailsEt.setText(existing != null ? existing.details : (initialDetails == null ? "" : initialDetails));

        final EditText noteEt = UiStyle.addLabeledInput(
                this, box, "补充备注（可选）", "例如：会议室白板、文件页码等上下文",
                InputType.TYPE_CLASS_TEXT);
        noteEt.setText(existing != null ? existing.note : (initialNote == null ? "" : initialNote));

        final CheckBox addTodosCb;
        if (existing == null && detectedActionItems != null && !detectedActionItems.isEmpty()) {
            addTodosCb = new CheckBox(this);
            addTodosCb.setChecked(true);
            addTodosCb.setText("同时将识别出的 " + detectedActionItems.size() + " 条待办加入今日待办");
            addTodosCb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            addTodosCb.setTextColor(UiStyle.TEXT_PRIMARY);
            LinearLayout.LayoutParams cblp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cblp.setMargins(0, dp(10), 0, dp(2));
            box.addView(addTodosCb, cblp);

            StringBuilder todoPreview = new StringBuilder();
            for (String ai : detectedActionItems) {
                if (todoPreview.length() > 0) todoPreview.append('\n');
                todoPreview.append("• ").append(ai);
            }
            TextView previewTv = UiStyle.createSubtleText(this, todoPreview.toString());
            previewTv.setPadding(dp(8), 0, 0, dp(2));
            box.addView(previewTv);
        } else {
            addTodosCb = null;
        }

        sv.addView(box);

        new AlertDialog.Builder(this)
                .setTitle(existing == null ? "确认保存日常小计" : "编辑日常小计")
                .setView(sv)
                .setPositiveButton("保存并更新日报", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String title = titleEt.getText().toString().trim();
                        String sum = summaryEt.getText().toString().trim();
                        if (title.isEmpty() && sum.isEmpty()) {
                            Toast.makeText(SetupActivity.this, "主题或总结内容至少填写一项", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        if (title.isEmpty()) {
                            title = PhotoNoteProcessor.deriveTitleFromText(sum, 24);
                        }
                        if (sum.isEmpty()) {
                            sum = title;
                        }
                        String details = PhotoNoteProcessor.joinKeyPoints(
                                PhotoNoteProcessor.splitKeyPoints(detailsEt.getText().toString()));
                        String nt = noteEt.getText().toString().trim();

                        EventQueue queue = EventQueue.get(SetupActivity.this);
                        AppConfig cfg = AppConfig.get(SetupActivity.this);
                        String today = SyncScheduler.todayDay(System.currentTimeMillis());
                        boolean affectsToday;
                        int addedTodos = 0;
                        if (existing == null) {
                            queue.addPhotoNote(
                                    today,
                                    System.currentTimeMillis(),
                                    pickedCat[0],
                                    title,
                                    sum,
                                    details,
                                    nt,
                                    cfg.hasVisionConfigured() ? cfg.getEffectiveVisionModel() : "手动记录");
                            if (addTodosCb != null && addTodosCb.isChecked()) {
                                addedTodos = addExtractedActionItemsAsTodayTodos(
                                        queue, today, detectedActionItems);
                            }
                            photoNoteInput.setText("");
                            photoViewToday = true;
                            styleSegmentButtons(photoDayFilterBtns, "today");
                            affectsToday = true;
                        } else {
                            queue.updatePhotoNote(existing.id, pickedCat[0], title, sum, details, nt);
                            affectsToday = today.equals(existing.day);
                        }
                        refreshStatus();
                        if (affectsToday) {
                            String toastMsg = addedTodos > 0
                                    ? ("已保存日常小计并同步今日日报（新增 " + addedTodos + " 条待办）")
                                    : "已保存日常小计并同步今日日报";
                            refreshTodayDigestAsync(toastMsg);
                        } else {
                            Toast.makeText(SetupActivity.this, "已更新日常小计", Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void launchMealCamera() {
        launchSystemCamera(AppFileProvider.cameraUri(), "meal_capture", REQ_CAPTURE_MEAL_PHOTO);
    }

    private void launchMealAlbumPicker() {
        launchImageDocumentPicker(REQ_PICK_MEAL_IMAGES);
    }

    private void processMealImageUris(final List<Uri> uris) {
        final String mealType = selectedMealType;
        final String note = mealNoteInput.getText().toString().trim();
        final AlertDialog waitDlg = new AlertDialog.Builder(this)
                .setTitle("正在识别饮食内容")
                .setMessage("正在用视觉大模型提炼吃了什么…\n原图仅用于本次识别，完成后会立即清理，不会同步上传。")
                .setCancelable(false)
                .show();
        setBusy(true);
        new Thread(new Runnable() {
            @Override
            public void run() {
                String extracted = null;
                String err = null;
                try {
                    extracted = MealImageProcessor.analyzeImages(SetupActivity.this, mealType, uris, note);
                    archiveSnapshotPhotosIfEnabled(uris, "meal");
                } catch (Exception ex) {
                    err = LlmClient.explain(ex);
                } finally {
                    AppFileProvider.clearCameraFile(SetupActivity.this);
                }
                final String finalExtracted = extracted;
                final String finalErr = err;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false);
                        try {
                            waitDlg.dismiss();
                        } catch (Exception ignored) {
                        }
                        if (finalErr != null) {
                            Toast.makeText(SetupActivity.this, "饮食识图失败：" + finalErr, Toast.LENGTH_LONG).show();
                        } else {
                            showMealEditDialog(null, mealType, finalExtracted, note);
                        }
                    }
                });
            }
        }, "zb-meal-vision").start();
    }

    private void showMealEditDialog(
            final EventQueue.MealRecord existing,
            String initialMealType,
            String initialSummary,
            String initialNote) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = dp(16);
        box.setPadding(p, dp(12), p, dp(8));

        final String[] pickedType = new String[]{
                EventQueue.MealRecord.normalizeMealType(
                        existing != null ? existing.mealType : initialMealType)
        };
        final Map<String, TextView> dlgTypeBtns = new LinkedHashMap<String, TextView>();
        LinearLayout segRow = new LinearLayout(this);
        segRow.setOrientation(LinearLayout.HORIZONTAL);
        segRow.setBackground(UiStyle.rounded(this, UiStyle.BG_SUBTLE, UiStyle.BORDER, 1, 10));
        segRow.setPadding(dp(3), dp(3), dp(3), dp(3));
        for (final String mt : EventQueue.MealRecord.ALL_MEAL_TYPES) {
            TextView tv = new TextView(this);
            tv.setText(EventQueue.MealRecord.mealTypeLabel(mt));
            tv.setGravity(Gravity.CENTER);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            tv.setPadding(dp(4), dp(7), dp(4), dp(7));
            tv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    pickedType[0] = mt;
                    styleSegmentButtons(dlgTypeBtns, mt);
                }
            });
            dlgTypeBtns.put(mt, tv);
            segRow.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        styleSegmentButtons(dlgTypeBtns, pickedType[0]);
        box.addView(segRow);

        final EditText summaryEt = UiStyle.addLabeledInput(
                this, box, "吃了什么（将写入日报「今日饮食」）", "例如：鸡蛋煎饼 1 个、无糖豆浆 1 杯（约 420 kcal）",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        summaryEt.setMinLines(2);
        summaryEt.setText(existing != null ? existing.summary : (initialSummary == null ? "" : initialSummary));

        final EditText noteEt = UiStyle.addLabeledInput(
                this, box, "补充备注（可选）", "例如：少油、和朋友聚餐",
                InputType.TYPE_CLASS_TEXT);
        noteEt.setText(existing != null ? existing.note : (initialNote == null ? "" : initialNote));

        new AlertDialog.Builder(this)
                .setTitle(existing == null ? "确认保存饮食记录" : "编辑饮食记录")
                .setView(box)
                .setPositiveButton("保存并更新日报", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String sum = summaryEt.getText().toString().trim();
                        if (sum.isEmpty()) {
                            Toast.makeText(SetupActivity.this, "饮食内容不能为空", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        String nt = noteEt.getText().toString().trim();
                        EventQueue queue = EventQueue.get(SetupActivity.this);
                        AppConfig cfg = AppConfig.get(SetupActivity.this);
                        String today = SyncScheduler.todayDay(System.currentTimeMillis());
                        boolean affectsToday;
                        if (existing == null) {
                            queue.addMeal(
                                    today,
                                    System.currentTimeMillis(),
                                    pickedType[0],
                                    sum,
                                    nt,
                                    cfg.hasVisionConfigured() ? cfg.getEffectiveVisionModel() : "手动记录");
                            mealNoteInput.setText("");
                            mealViewToday = true;
                            styleSegmentButtons(mealDayFilterBtns, "today");
                            affectsToday = true;
                        } else {
                            queue.updateMeal(existing.id, pickedType[0], sum, nt);
                            affectsToday = today.equals(existing.day);
                        }
                        refreshStatus();
                        if (affectsToday) {
                            refreshTodayDigestAsync("已记录饮食并同步今日日报");
                        } else {
                            Toast.makeText(SetupActivity.this, "已更新饮食记录", Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ==================== TODO ACTIONS ====================

    private void runGenerateTodos() {
        final int lookback = AppConfig.get(this).getTodoLookbackDays();
        setBusy(true);
        if (todoAutoEvolveBanner != null) {
            todoAutoEvolveBanner.setText("正在读取近 " + lookback + " 天记录与知识库，动态生成并刷新待办…");
            todoAutoEvolveBanner.setVisibility(View.VISIBLE);
        }
        Toast.makeText(this, "正在结合近 " + lookback + " 天记录与知识库动态更新待办…", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final TodoPlanner.GenerationReport rep = TodoPlanner.generateAndSync(SetupActivity.this, lookback);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false);
                        if (todoAutoEvolveBanner != null) {
                            todoAutoEvolveBanner.setVisibility(View.GONE);
                        }
                        refreshStatus();
                        Toast.makeText(
                                SetupActivity.this,
                                rep.ok ? rep.summary : ("生成失败：" + rep.summary),
                                Toast.LENGTH_LONG).show();
                    }
                });
            }
        }, "zb-todo-gen").start();
    }

    private void showTodoEditDialog(final EventQueue.TodoItem existing, String defaultScope) {
        showTodoEditDialog(existing, defaultScope, "", "");
    }

    private void showTodoEditDialog(
            final EventQueue.TodoItem existing,
            String defaultScope,
            String initialTitle,
            String initialNote) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = dp(16);
        box.setPadding(p, dp(12), p, dp(8));

        final String[] pickedScope = new String[]{
                existing != null ? existing.scope : defaultScope
        };
        if (existing == null) {
            final Map<String, TextView> dlgScopeBtns = new LinkedHashMap<String, TextView>();
            LinearLayout segRow = new LinearLayout(this);
            segRow.setOrientation(LinearLayout.HORIZONTAL);
            segRow.setBackground(UiStyle.rounded(this, UiStyle.BG_SUBTLE, UiStyle.BORDER, 1, 10));
            segRow.setPadding(dp(3), dp(3), dp(3), dp(3));
            String[][] scopes = new String[][]{
                    {EventQueue.TodoItem.SCOPE_DAILY, "当日待办"},
                    {EventQueue.TodoItem.SCOPE_WEEKLY, "当周待办"}
            };
            for (final String[] sc : scopes) {
                TextView tv = new TextView(this);
                tv.setText(sc[1]);
                tv.setGravity(Gravity.CENTER);
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                tv.setPadding(dp(4), dp(7), dp(4), dp(7));
                tv.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        pickedScope[0] = sc[0];
                        styleSegmentButtons(dlgScopeBtns, sc[0]);
                    }
                });
                dlgScopeBtns.put(sc[0], tv);
                segRow.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            }
            styleSegmentButtons(dlgScopeBtns, pickedScope[0]);
            box.addView(segRow);
        }

        final EditText titleEt = UiStyle.addLabeledInput(
                this, box, "待办标题", "例如：确认 247 环境部署接口状态", InputType.TYPE_CLASS_TEXT);
        titleEt.setText(existing != null ? existing.title : (initialTitle == null ? "" : initialTitle));

        final EditText noteEt = UiStyle.addLabeledInput(
                this, box, "备注说明（可选）", "例如：干系人、截止时间或上下文",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        noteEt.setText(existing != null ? existing.note : (initialNote == null ? "" : initialNote));

        new AlertDialog.Builder(this)
                .setTitle(existing == null ? "新增待办事项" : "编辑待办事项")
                .setView(box)
                .setPositiveButton("保存并更新日报", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String title = titleEt.getText().toString().trim();
                        if (title.isEmpty()) {
                            Toast.makeText(SetupActivity.this, "待办标题不能为空", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        String note = noteEt.getText().toString().trim();
                        String norm = TodoPlanner.normalizeTitle(title);
                        EventQueue queue = EventQueue.get(SetupActivity.this);
                        if (existing == null) {
                            String today = SyncScheduler.todayDay(System.currentTimeMillis());
                            String targetKey = EventQueue.TodoItem.SCOPE_WEEKLY.equals(pickedScope[0])
                                    ? SyncScheduler.weekStartDay(today) : today;
                            queue.addTodo(
                                    pickedScope[0],
                                    targetKey,
                                    title,
                                    norm,
                                    note,
                                    EventQueue.TodoItem.ORIGIN_MANUAL,
                                    "手动");
                            selectedTodoFilter = EventQueue.TodoItem.SCOPE_WEEKLY.equals(pickedScope[0])
                                    ? "weekly" : "daily";
                            styleSegmentButtons(todoFilterBtns, selectedTodoFilter);
                        } else {
                            queue.updateTodo(existing.id, title, norm, note);
                        }
                        refreshStatus();
                        runSyncTodosWithDesktop(true);
                        refreshTodayDigestAsync("已保存待办并同步电脑");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void refreshTodayDigestAsync(final String successToast) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                final UploadJob.SyncResult res = UploadJob.refreshTodayDigestAfterDataChange(
                        SetupActivity.this, true);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        refreshStatus();
                        if (res.ok) {
                            Toast.makeText(SetupActivity.this, successToast, Toast.LENGTH_SHORT).show();
                        } else {
                            Toast.makeText(
                                    SetupActivity.this,
                                    "已保存本地（上传日报失败：" + res.message + "）",
                                    Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        }, "zb-live-refresh").start();
    }

    // ==================== SETTINGS & SYNC SAVE/TEST ====================

    private void saveScheduleFromUi() {
        int interval = 60;
        String rawInterval = intervalInput.getText().toString().trim();
        if (!rawInterval.isEmpty()) {
            try {
                interval = Integer.parseInt(rawInterval);
            } catch (NumberFormatException ex) {
                Toast.makeText(this, "间隔分钟数请输入整数", Toast.LENGTH_SHORT).show();
                return;
            }
        }
        AppConfig cfg = AppConfig.get(this);
        cfg.saveSchedule(selectedSyncMode, pendingDailyHour, pendingDailyMinute, interval);
        cfg.setTodoAutoOnSync(todoAutoOnSyncSwitch.isChecked());
        intervalInput.setText(String.valueOf(cfg.getIntervalMinutes()));
        UploadJob.reschedule(this);
        updateScheduleControls();
        refreshStatus();
        Toast.makeText(this, "已保存自动同步计划", Toast.LENGTH_SHORT).show();
    }

    private void saveLlmFromUi() {
        try {
            AppConfig cfg = AppConfig.get(this);
            cfg.saveLlm(
                    llmEnableSwitch.isChecked(),
                    llmFallbackSwitch.isChecked(),
                    cfg.isIncludeRawDetails(),
                    llmBaseUrlInput.getText().toString(),
                    llmModelInput.getText().toString(),
                    llmApiKeyInput.getText().toString(),
                    selectedLlmFormat);
            llmApiKeyInput.setText("");
            loadInputsFromConfig();
            refreshStatus();
            Toast.makeText(this, "已保存 AI 配置", Toast.LENGTH_SHORT).show();
        } catch (Exception ex) {
            Toast.makeText(this, "保存失败：" + LlmClient.explain(ex), Toast.LENGTH_LONG).show();
        }
    }

    private void saveVisionFromUi() {
        try {
            AppConfig.get(this).saveVision(
                    visionUseMainSwitch.isChecked(),
                    visionBaseUrlInput.getText().toString(),
                    visionModelInput.getText().toString(),
                    visionApiKeyInput.getText().toString(),
                    selectedVisionFormat);
            visionApiKeyInput.setText("");
            loadInputsFromConfig();
            refreshStatus();
            Toast.makeText(this, "已保存视觉模型配置", Toast.LENGTH_SHORT).show();
        } catch (Exception ex) {
            Toast.makeText(this, "保存失败：" + LlmClient.explain(ex), Toast.LENGTH_LONG).show();
        }
    }

    private boolean saveUpdateFromUiSilent(boolean showOkToast) {
        try {
            AppConfig.get(this).saveUpdateConfig(
                    autoUpdateSwitch.isChecked(),
                    selectedUpdateChannel,
                    updateWebdavUrlInput.getText().toString(),
                    updateGithubRepoInput.getText().toString(),
                    updateGithubTokenInput.getText().toString(),
                    updateCustomUrlInput.getText().toString());
            updateGithubTokenInput.setText("");
            loadInputsFromConfig();
            refreshStatus();
            if (showOkToast) {
                Toast.makeText(this, "已保存更新配置", Toast.LENGTH_SHORT).show();
            }
            return true;
        } catch (Exception ex) {
            Toast.makeText(this, "更新配置有误：" + ex.getMessage(), Toast.LENGTH_LONG).show();
            return false;
        }
    }

    private void saveWebdavFromUi() {
        try {
            AppConfig.get(this).saveWebdav(
                    webdavUrlInput.getText().toString(),
                    webdavUserInput.getText().toString(),
                    webdavPassInput.getText().toString(),
                    organizeByYmSwitch.isChecked());
            webdavPassInput.setText("");
            UploadJob.reschedule(this);
            loadInputsFromConfig();
            refreshStatus();
            Toast.makeText(this, "已保存 WebDAV 配置", Toast.LENGTH_SHORT).show();
        } catch (Exception ex) {
            Toast.makeText(this, "保存失败：" + WebDavClient.explain(ex), Toast.LENGTH_LONG).show();
        }
    }

    private void runTestLlm() {
        AppConfig cfg = AppConfig.get(this);
        final String baseUrl = llmBaseUrlInput.getText().toString().trim();
        final String model = llmModelInput.getText().toString().trim();
        final String format = selectedLlmFormat;
        String typedKey = llmApiKeyInput.getText().toString().trim();
        final String apiKey = typedKey.isEmpty() ? cfg.getLlmApiKey() : typedKey;
        runLlmConnectionTest(baseUrl, model, apiKey, format, false);
    }

    private void runTestVisionLlm() {
        AppConfig cfg = AppConfig.get(this);
        boolean reuse = visionUseMainSwitch.isChecked();
        String typedModel = visionModelInput.getText().toString().trim();
        final String baseUrl = reuse ? llmBaseUrlInput.getText().toString().trim()
                : visionBaseUrlInput.getText().toString().trim();
        final String model = typedModel.isEmpty() && reuse
                ? llmModelInput.getText().toString().trim() : typedModel;
        final String format = reuse ? selectedLlmFormat : selectedVisionFormat;
        String typedKey = reuse ? llmApiKeyInput.getText().toString().trim()
                : visionApiKeyInput.getText().toString().trim();
        final String fallbackKey = reuse ? cfg.getLlmApiKey() : cfg.getVisionApiKey();
        final String apiKey = typedKey.isEmpty() ? fallbackKey : typedKey;
        runLlmConnectionTest(baseUrl, model, apiKey, format, true);
    }

    private void runLlmConnectionTest(
            final String baseUrl,
            final String model,
            final String apiKey,
            final String format,
            final boolean isVision) {
        setBusy(true);
        new Thread(new Runnable() {
            @Override
            public void run() {
                String okMsg = null;
                String errDetail = null;
                try {
                    okMsg = isVision
                            ? LlmClient.testVisionConnection(baseUrl, model, apiKey, format)
                            : LlmClient.testConnection(baseUrl, model, apiKey, format);
                } catch (Exception ex) {
                    boolean anthropic = LlmClient.isAnthropicProtocol(baseUrl, format);
                    String resolvedUrl;
                    try {
                        resolvedUrl = LlmClient.resolveEndpointUrl(baseUrl, format);
                    } catch (Exception urlEx) {
                        resolvedUrl = "无法解析（" + urlEx.getMessage() + "）";
                    }
                    String protoLabel = anthropic ? "Anthropic (/v1/messages)" : "OpenAI (/chat/completions)";
                    if (LlmClient.FORMAT_AUTO.equals(format)) {
                        protoLabel = "自动识别 → " + protoLabel;
                    }
                    errDetail = "失败原因：\n" + LlmClient.explain(ex)
                            + "\n\n当前协议：" + protoLabel
                            + "\n实际请求地址：\n" + resolvedUrl
                            + "\n模型名称：" + (model.isEmpty() ? "未填写" : model);
                }
                final String finalOk = okMsg;
                final String finalErr = errDetail;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false);
                        if (finalOk != null) {
                            Toast.makeText(SetupActivity.this, finalOk, Toast.LENGTH_LONG).show();
                        } else {
                            ScrollView sv = new ScrollView(SetupActivity.this);
                            TextView tv = new TextView(SetupActivity.this);
                            tv.setText(finalErr);
                            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
                            tv.setTextColor(UiStyle.TEXT_PRIMARY);
                            tv.setTextIsSelectable(true);
                            tv.setLineSpacing(dp(3), 1f);
                            int p = dp(16);
                            tv.setPadding(p, p, p, p);
                            sv.addView(tv);
                            new AlertDialog.Builder(SetupActivity.this)
                                    .setTitle(isVision ? "视觉模型连接测试失败" : "大模型连接测试失败")
                                    .setView(sv)
                                    .setPositiveButton("知道了", null)
                                    .show();
                        }
                    }
                });
            }
        }, "zb-test-llm").start();
    }

    private void runTestWebdav() {
        AppConfig cfg = AppConfig.get(this);
        final String url = webdavUrlInput.getText().toString().trim();
        final String user = webdavUserInput.getText().toString().trim();
        String typedPass = webdavPassInput.getText().toString();
        final String pass = typedPass.isEmpty() ? cfg.getWebdavPass() : typedPass;

        setBusy(true);
        new Thread(new Runnable() {
            @Override
            public void run() {
                String msg;
                try {
                    WebDavClient.testConnection(url, user, pass);
                    AppConfig.get(SetupActivity.this).clearLastError();
                    msg = "WebDAV 连接与写入删除测试成功！";
                } catch (Exception ex) {
                    msg = "WebDAV 测试失败：" + WebDavClient.explain(ex);
                }
                final String out = msg;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false);
                        refreshStatus();
                        Toast.makeText(SetupActivity.this, out, Toast.LENGTH_LONG).show();
                    }
                });
            }
        }, "zb-test-dav").start();
    }

    private void runManualSync(final String day) {
        setBusy(true);
        new Thread(new Runnable() {
            @Override
            public void run() {
                final UploadJob.SyncResult res = UploadJob.syncDay(SetupActivity.this, day, true);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false);
                        refreshStatus();
                        Toast.makeText(SetupActivity.this,
                                res.ok ? res.message : ("失败：" + res.message),
                                Toast.LENGTH_LONG).show();
                    }
                });
            }
        }, "zb-manual-sync").start();
    }

    private void runGenerateDailySummary(final String day) {
        setBusy(true);
        Toast.makeText(this, "正在生成每日总结…", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final UploadJob.SyncResult res = UploadJob.generateDailySummary(SetupActivity.this, day);
                final EventQueue.DailySummaryRecord draft = res.ok
                        ? UploadJob.dailyReviewDraft(SetupActivity.this, day) : null;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false);
                        refreshStatus();
                        Toast.makeText(SetupActivity.this,
                                res.ok ? res.message : ("生成失败：" + res.message),
                                Toast.LENGTH_LONG).show();
                        if (draft != null && !isFinishing() && !isDestroyed()) showDailyReviewEditor(draft);
                    }
                });
            }
        }, "rj-gen-summary").start();
    }

    private void openDailyReviewEditor(final String day) {
        setBusy(true);
        new Thread(new Runnable() {
            @Override
            public void run() {
                final EventQueue.DailySummaryRecord draft = UploadJob.dailyReviewDraft(SetupActivity.this, day);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false);
                        if (!isFinishing() && !isDestroyed()) showDailyReviewEditor(draft);
                    }
                });
            }
        }, "rj-open-summary").start();
    }

    private void showDailyReviewEditor(final EventQueue.DailySummaryRecord draft) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), dp(8));
        box.setFocusableInTouchMode(true);
        box.addView(UiStyle.createSubtleText(this,
                "保存后会保留你的修改。启用「每日总结」时，日报会使用这份内容。"));
        EditText content = UiStyle.addLabeledInput(this, box, "总结正文",
                "今天做了什么？还有什么没完成？明天先做什么？",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        content.setGravity(Gravity.TOP | Gravity.START);
        content.setMinLines(5);
        content.setMaxLines(10);
        content.setText(draft.markdown.replaceFirst("^## 每日总结\\s*", ""));
        box.requestFocus();

        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle("编辑每日总结 · " + draft.day)
                .setView(box)
                .setPositiveButton("保存", null)
                .setNegativeButton("取消", null);
        if (draft.isManual()) {
            builder.setNeutralButton("恢复自动", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    confirmResetDailyReview(draft.day);
                }
            });
        }
        AlertDialog editor = builder.show();
        Button save = editor.getButton(DialogInterface.BUTTON_POSITIVE);
        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                String markdown = DigestFormatter.normalizeDailySummaryMarkdown(content.getText().toString());
                if (markdown.isEmpty() || "## 每日总结".equals(markdown)) {
                    content.setError("请填写总结正文");
                    return;
                }
                if (markdown.equals(draft.markdown)) {
                    editor.dismiss();
                    return;
                }
                save.setEnabled(false);
                updateDailyReview(draft.day, markdown, editor);
            }
        });
    }

    private void confirmResetDailyReview(final String day) {
        new AlertDialog.Builder(this)
                .setMessage("恢复自动总结会清除这天手动保存的修改。")
                .setNegativeButton("取消", null)
                .setPositiveButton("恢复", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        updateDailyReview(day, null, null);
                    }
                })
                .show();
    }

    private void updateDailyReview(final String day, final String markdown, final AlertDialog editor) {
        setBusy(true);
        new Thread(new Runnable() {
            @Override
            public void run() {
                final UploadJob.SyncResult result = UploadJob.saveDailyReview(SetupActivity.this, day, markdown);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false);
                        if (isFinishing() || isDestroyed()) return;
                        if (editor != null && editor.isShowing()) {
                            if (result.ok) editor.dismiss();
                            else editor.getButton(DialogInterface.BUTTON_POSITIVE).setEnabled(true);
                        }
                        refreshStatus();
                        Toast.makeText(SetupActivity.this, result.message, Toast.LENGTH_LONG).show();
                    }
                });
            }
        }, "rj-save-summary").start();
    }

    private void requestLocationAndRefreshWeather() {
        if (!WeatherClient.hasLocationPermission(this)) {
            requestPermissions(
                    new String[]{Manifest.permission.ACCESS_COARSE_LOCATION},
                    REQ_PERM_LOCATION);
            return;
        }
        refreshTodayWeatherInteractive();
    }

    private void refreshTodayWeatherInteractive() {
        setBusy(true);
        Toast.makeText(this, "正在获取今日天气…", Toast.LENGTH_SHORT).show();
        final String today = SyncScheduler.todayDay(System.currentTimeMillis());
        new Thread(new Runnable() {
            @Override
            public void run() {
                final WeatherClient.WeatherSnapshot snap = WeatherClient.refreshDayWeather(
                        SetupActivity.this, today, true);
                if (snap != null) {
                    UploadJob.refreshTodayDigestAfterDataChange(SetupActivity.this, false);
                }
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false);
                        refreshStatus();
                        if (snap != null) {
                            weatherCityInput.setText(AppConfig.get(SetupActivity.this).getWeatherCity());
                            Toast.makeText(
                                    SetupActivity.this,
                                    "天气已更新：" + WeatherClient.formatWeatherSummary(snap),
                                    Toast.LENGTH_LONG).show();
                        } else {
                            Toast.makeText(
                                    SetupActivity.this,
                                    "未能获取定位或天气，请在下方输入城市名搜索",
                                    Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        }, "rj-weather-refresh").start();
    }

    private void runSearchCityWeather() {
        final String query = weatherCityInput.getText().toString().trim();
        if (query.isEmpty()) {
            Toast.makeText(this, "请先输入城市名称（如 济南）", Toast.LENGTH_SHORT).show();
            return;
        }
        setBusy(true);
        new Thread(new Runnable() {
            @Override
            public void run() {
                List<WeatherClient.CityResult> cities = null;
                String err = null;
                try {
                    cities = WeatherClient.searchCity(query);
                } catch (Exception ex) {
                    err = WebDavClient.explain(ex);
                }
                final List<WeatherClient.CityResult> finalCities = cities;
                final String finalErr = err;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false);
                        if (finalErr != null) {
                            Toast.makeText(SetupActivity.this, "搜索城市失败：" + finalErr, Toast.LENGTH_LONG).show();
                            return;
                        }
                        if (finalCities == null || finalCities.isEmpty()) {
                            Toast.makeText(SetupActivity.this, "未找到匹配城市：" + query, Toast.LENGTH_LONG).show();
                            return;
                        }
                        if (finalCities.size() == 1) {
                            applySelectedCityAndFetchWeather(finalCities.get(0));
                            return;
                        }
                        String[] labels = new String[finalCities.size()];
                        for (int i = 0; i < finalCities.size(); i++) {
                            labels[i] = finalCities.get(i).displayLabel();
                        }
                        new AlertDialog.Builder(SetupActivity.this)
                                .setTitle("选择城市")
                                .setItems(labels, new DialogInterface.OnClickListener() {
                                    @Override
                                    public void onClick(DialogInterface dialog, int which) {
                                        applySelectedCityAndFetchWeather(finalCities.get(which));
                                    }
                                })
                                .setNegativeButton("取消", null)
                                .show();
                    }
                });
            }
        }, "rj-city-search").start();
    }

    private void applySelectedCityAndFetchWeather(final WeatherClient.CityResult city) {
        AppConfig cfg = AppConfig.get(this);
        cfg.saveWeatherLocation(city.name, city.lat, city.lon);
        weatherCityInput.setText(city.name);
        setBusy(true);
        final String today = SyncScheduler.todayDay(System.currentTimeMillis());
        new Thread(new Runnable() {
            @Override
            public void run() {
                WeatherClient.WeatherSnapshot snap = null;
                String err = null;
                try {
                    snap = WeatherClient.fetchWeather(city.lat, city.lon, today, city.name);
                    EventQueue.get(SetupActivity.this).saveDailyWeather(today, snap);
                    UploadJob.refreshTodayDigestAfterDataChange(SetupActivity.this, false);
                } catch (Exception ex) {
                    err = WebDavClient.explain(ex);
                }
                final WeatherClient.WeatherSnapshot finalSnap = snap;
                final String finalErr = err;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false);
                        refreshStatus();
                        if (finalErr != null) {
                            Toast.makeText(SetupActivity.this, "获取天气失败：" + finalErr, Toast.LENGTH_LONG).show();
                        } else if (finalSnap != null) {
                            Toast.makeText(
                                    SetupActivity.this,
                                    "已获取天气：" + WeatherClient.formatWeatherSummary(finalSnap),
                                    Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        }, "rj-city-weather").start();
    }

    private void requestActivityAndSampleSteps() {
        if (!StepTracker.hasHardwareSensor(this)) {
            Toast.makeText(this, "当前设备未检测到硬件计步传感器，可在首页手动录入或修正步数", Toast.LENGTH_LONG).show();
            return;
        }
        if (!StepTracker.hasPermission(this)) {
            if (Build.VERSION.SDK_INT >= 29) {
                requestPermissions(
                        new String[]{Manifest.permission.ACTIVITY_RECOGNITION},
                        REQ_PERM_ACTIVITY);
                return;
            }
        }
        sampleStepsAndUpdateUi();
    }

    private void sampleStepsAndUpdateUi() {
        setBusy(true);
        new Thread(new Runnable() {
            @Override
            public void run() {
                final int steps = StepTracker.sampleSync(SetupActivity.this, 3000L);
                if (steps >= 0) {
                    UploadJob.refreshTodayDigestAfterDataChange(SetupActivity.this, false);
                }
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false);
                        refreshStatus();
                        if (steps >= 0) {
                            Toast.makeText(
                                    SetupActivity.this,
                                    "已更新手机今日步数：" + String.format(Locale.US, "%,d", steps) + " 步",
                                    Toast.LENGTH_SHORT).show();
                        } else {
                            Toast.makeText(
                                    SetupActivity.this,
                                    "暂未读到新步数（请开启权限或走动几步后重试）",
                                    Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        }, "rj-step-now").start();
    }

    private void processHealthImageUris(final List<Uri> uris) {
        if (uris == null || uris.isEmpty()) return;
        final AlertDialog waitDlg = new AlertDialog.Builder(this)
                .setTitle("正在识别荣耀健康截图")
                .setMessage("正在提取步数与睡眠数据…\n原图仅用于本次识别，不保存、不同步上传。")
                .setCancelable(false)
                .show();
        setBusy(true);
        new Thread(new Runnable() {
            @Override
            public void run() {
                HealthImageProcessor.HealthSnapshot snapshot = null;
                String err = null;
                try {
                    snapshot = HealthImageProcessor.analyzeImages(SetupActivity.this, uris);
                } catch (Exception ex) {
                    err = LlmClient.explain(ex);
                }
                final HealthImageProcessor.HealthSnapshot finalSnapshot = snapshot;
                final String finalErr = err;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false);
                        try {
                            waitDlg.dismiss();
                        } catch (Exception ignored) {
                        }
                        if (finalErr != null) {
                            Toast.makeText(
                                    SetupActivity.this,
                                    "健康截图识别失败：" + finalErr,
                                    Toast.LENGTH_LONG).show();
                        } else if (finalSnapshot != null) {
                            showHealthConfirmDialog(finalSnapshot);
                        }
                    }
                });
            }
        }, "rj-health-vision").start();
    }

    private static String describeSleep(HealthImageProcessor.SleepData sleep) {
        if (sleep == null) return "";
        StringBuilder sb = new StringBuilder();
        if (sleep.score >= 0) sb.append("评分 ").append(sleep.score);
        appendSleepPart(sb, "深睡", sleep.deepMinutes);
        appendSleepPart(sb, "浅睡", sleep.lightMinutes);
        appendSleepPart(sb, "REM", sleep.remMinutes);
        appendSleepPart(sb, "清醒", sleep.awakeMinutes);
        return sb.toString();
    }

    private static void appendSleepPart(StringBuilder sb, String label, int minutes) {
        if (minutes < 0) return;
        if (sb.length() > 0) sb.append("｜");
        sb.append(label).append(' ').append(HealthImageProcessor.formatSleepDuration(minutes));
    }

    private void showHealthConfirmDialog(final HealthImageProcessor.HealthSnapshot snapshot) {
        if (snapshot == null) return;
        final String today = SyncScheduler.todayDay(System.currentTimeMillis());
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = dp(16);
        box.setPadding(p, dp(12), p, dp(8));

        TextView infoTv = UiStyle.createSubtleText(this,
                "记入日期：今天（" + today + "）\n原图仅用于本次识别，不保存、不同步上传。");
        infoTv.setLineSpacing(dp(2), 1f);
        box.addView(infoTv);

        final EditText stepsEt = UiStyle.addLabeledInput(
                this, box, "今日步数（留空则不修改手表步数）", "例如 8520", InputType.TYPE_CLASS_NUMBER);
        if (snapshot.hasSteps()) {
            stepsEt.setText(String.valueOf(snapshot.steps));
        }

        final EditText hoursEt = UiStyle.addLabeledInput(
                this, box, "睡眠时长 · 小时", "例如 7", InputType.TYPE_CLASS_NUMBER);
        final EditText minutesEt = UiStyle.addLabeledInput(
                this, box, "睡眠时长 · 分钟", "例如 32", InputType.TYPE_CLASS_NUMBER);
        if (snapshot.hasSleep()) {
            hoursEt.setText(String.valueOf(snapshot.sleep.totalMinutes / 60));
            minutesEt.setText(String.valueOf(snapshot.sleep.totalMinutes % 60));
            String detail = describeSleep(snapshot.sleep);
            if (!detail.isEmpty()) {
                TextView detailTv = UiStyle.createSubtleText(this, "截图识别：" + detail);
                detailTv.setLineSpacing(dp(2), 1f);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                dlp.setMargins(0, dp(8), 0, 0);
                box.addView(detailTv, dlp);
            }
        } else {
            hoursEt.setHint("未识别到，可手动填写");
            minutesEt.setHint("未识别到");
        }

        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);

        new AlertDialog.Builder(this)
                .setTitle("识别结果确认")
                .setView(scroll)
                .setPositiveButton("保存并更新日报", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        saveHealthSnapshot(today, snapshot, stepsEt, hoursEt, minutesEt);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void saveHealthSnapshot(
            String today,
            HealthImageProcessor.HealthSnapshot snapshot,
            EditText stepsEt,
            EditText hoursEt,
            EditText minutesEt) {
        String rawSteps = stepsEt.getText().toString().trim();
        String rawHours = hoursEt.getText().toString().trim();
        String rawMinutes = minutesEt.getText().toString().trim();
        if (rawSteps.isEmpty() && rawHours.isEmpty() && rawMinutes.isEmpty()) {
            Toast.makeText(this, "没有可保存的数据", Toast.LENGTH_SHORT).show();
            return;
        }

        int stepsToSave = -1;
        if (!rawSteps.isEmpty()) {
            try {
                stepsToSave = Integer.parseInt(rawSteps);
            } catch (NumberFormatException ex) {
                Toast.makeText(this, "请输入有效整数步数", Toast.LENGTH_SHORT).show();
                return;
            }
            if (stepsToSave < 0 || stepsToSave > StepTracker.MAX_REASONABLE_DAILY_STEPS) {
                Toast.makeText(this, "步数范围应在 0 ~ 500000", Toast.LENGTH_SHORT).show();
                return;
            }
        }

        int sleepTotal = -1;
        if (!rawHours.isEmpty() || !rawMinutes.isEmpty()) {
            int hours;
            int minutes;
            try {
                hours = rawHours.isEmpty() ? 0 : Integer.parseInt(rawHours);
                minutes = rawMinutes.isEmpty() ? 0 : Integer.parseInt(rawMinutes);
            } catch (NumberFormatException ex) {
                Toast.makeText(this, "请输入有效的睡眠小时/分钟", Toast.LENGTH_SHORT).show();
                return;
            }
            if (hours < 0 || hours > 24 || minutes < 0 || minutes > 59) {
                Toast.makeText(this, "睡眠时长应在 0~24 小时、0~59 分钟", Toast.LENGTH_SHORT).show();
                return;
            }
            sleepTotal = hours * 60 + minutes;
            if (sleepTotal <= 0) {
                Toast.makeText(this, "睡眠时长应大于 0 分钟", Toast.LENGTH_SHORT).show();
                return;
            }
        }

        EventQueue queue = EventQueue.get(this);
        if (stepsToSave >= 0) {
            queue.saveDailyManualSteps(today, stepsToSave, EventQueue.DailyContext.STEP_SRC_WATCH);
        }
        if (sleepTotal > 0) {
            int score = -1;
            int deep = -1;
            int light = -1;
            int rem = -1;
            int awake = -1;
            if (snapshot.hasSleep()) {
                score = snapshot.sleep.score;
                deep = snapshot.sleep.deepMinutes;
                light = snapshot.sleep.lightMinutes;
                rem = snapshot.sleep.remMinutes;
                awake = snapshot.sleep.awakeMinutes;
            }
            queue.saveDailySleep(
                    today, sleepTotal, score, deep, light, rem, awake,
                    EventQueue.DailyContext.SLEEP_SRC_WATCH_SCREENSHOT);
        }
        refreshStatus();
        refreshTodayDigestAsync("已更新今日步数与睡眠并同步日报");
    }

    private void runScanActiveHealthNotifications() {
        if (!WeixinListener.enabled(this)) {
            Toast.makeText(this, "请先开启顶部“通知使用权”，才能读取系统通知栏", Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
            return;
        }
        setBusy(true);
        new Thread(new Runnable() {
            @Override
            public void run() {
                int count = WeixinListener.scanActiveHealthNotifications(SetupActivity.this);
                if (count > 0) {
                    UploadJob.refreshTodayDigestAfterDataChange(SetupActivity.this, true);
                }
                final int finalCount = count;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false);
                        refreshStatus();
                        if (finalCount < 0) {
                            Toast.makeText(
                                    SetupActivity.this,
                                    "通知监听服务正在重连，请稍候 1~2 秒再点一次「读取通知栏」",
                                    Toast.LENGTH_LONG).show();
                        } else if (finalCount == 0) {
                            Toast.makeText(
                                    SetupActivity.this,
                                    "当前通知栏未发现新的荣耀健康通知（开启常驻步数或收到新通知后会自动收集）",
                                    Toast.LENGTH_LONG).show();
                        } else {
                            Toast.makeText(
                                    SetupActivity.this,
                                    "已从通知栏采集并更新 " + finalCount + " 条身体状况记录",
                                    Toast.LENGTH_SHORT).show();
                        }
                    }
                });
            }
        }, "rj-health-scan").start();
    }

    private void showHealthMetricsEditDialog(final String targetDay) {
        EventQueue queue = EventQueue.get(this);
        EventQueue.DailyContext ctx = queue.getDailyContext(targetDay);
        final String today = SyncScheduler.todayDay(System.currentTimeMillis());

        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = dp(16);
        box.setPadding(p, dp(12), p, dp(8));

        TextView dateInfo = UiStyle.createSubtleText(this, "记录日期：" + DigestFormatter.dayWithWeekday(targetDay));
        box.addView(dateInfo);

        final EditText stepsEt = UiStyle.addLabeledInput(
                this,
                box,
                "手表 / 手动步数（留空则使用手机计步）",
                "例如 8520",
                InputType.TYPE_CLASS_NUMBER);
        if (ctx != null && ctx.manualSteps >= 0) {
            stepsEt.setText(String.valueOf(ctx.manualSteps));
        }

        final EditText sleepHoursEt = UiStyle.addLabeledInput(
                this,
                box,
                "睡眠时长 · 小时（留空则清除睡眠）",
                "例如 7",
                InputType.TYPE_CLASS_NUMBER);
        final EditText sleepMinutesEt = UiStyle.addLabeledInput(
                this,
                box,
                "睡眠时长 · 分钟",
                "例如 32",
                InputType.TYPE_CLASS_NUMBER);
        final EditText sleepScoreEt = UiStyle.addLabeledInput(
                this,
                box,
                "睡眠评分（可选，1-100）",
                "例如 85",
                InputType.TYPE_CLASS_NUMBER);
        if (ctx != null && ctx.hasSleep()) {
            sleepHoursEt.setText(String.valueOf(ctx.sleepTotalMin / 60));
            sleepMinutesEt.setText(String.valueOf(ctx.sleepTotalMin % 60));
            if (ctx.sleepScore > 0) {
                sleepScoreEt.setText(String.valueOf(ctx.sleepScore));
            }
        }

        final EditText hrEt = UiStyle.addLabeledInput(
                this,
                box,
                "心率（次/分，可选）",
                "例如 68",
                InputType.TYPE_CLASS_NUMBER);
        final EditText spo2Et = UiStyle.addLabeledInput(
                this,
                box,
                "血氧饱和度（%，可选）",
                "例如 98",
                InputType.TYPE_CLASS_NUMBER);
        final EditText calEt = UiStyle.addLabeledInput(
                this,
                box,
                "活动消耗（千卡，可选）",
                "例如 310",
                InputType.TYPE_CLASS_NUMBER);
        if (ctx != null) {
            if (ctx.heartRateBpm > 0) hrEt.setText(String.valueOf(ctx.heartRateBpm));
            if (ctx.spo2Percent > 0) spo2Et.setText(String.valueOf(ctx.spo2Percent));
            if (ctx.caloriesKcal > 0) calEt.setText(String.valueOf(ctx.caloriesKcal));
        }

        final int existingSleepDeep = ctx != null ? ctx.sleepDeepMin : -1;
        final int existingSleepLight = ctx != null ? ctx.sleepLightMin : -1;
        final int existingSleepRem = ctx != null ? ctx.sleepRemMin : -1;
        final int existingSleepAwake = ctx != null ? ctx.sleepAwakeMin : -1;
        final double existingDistKm = ctx != null ? ctx.distanceKm : -1.0;

        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);

        new AlertDialog.Builder(this)
                .setTitle("记录 / 修改身体状况")
                .setView(scroll)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String rawSteps = stepsEt.getText().toString().trim();
                        String rawHours = sleepHoursEt.getText().toString().trim();
                        String rawMinutes = sleepMinutesEt.getText().toString().trim();
                        String rawScore = sleepScoreEt.getText().toString().trim();
                        String rawHr = hrEt.getText().toString().trim();
                        String rawSpo2 = spo2Et.getText().toString().trim();
                        String rawCal = calEt.getText().toString().trim();

                        EventQueue q = EventQueue.get(SetupActivity.this);
                        if (rawSteps.isEmpty()) {
                            q.saveDailyManualSteps(targetDay, -1, "");
                        } else {
                            int stepsVal = parseBoundedField(rawSteps, 0,
                                    (int) StepTracker.MAX_REASONABLE_DAILY_STEPS);
                            if (stepsVal < 0) {
                                Toast.makeText(SetupActivity.this, "步数范围应在 0 ~ 500000", Toast.LENGTH_SHORT).show();
                                return;
                            }
                            q.saveDailyManualSteps(targetDay, stepsVal, EventQueue.DailyContext.STEP_SRC_MANUAL);
                        }

                        if (rawHours.isEmpty() && rawMinutes.isEmpty()) {
                            q.saveDailySleep(targetDay, -1, -1, -1, -1, -1, -1, "");
                        } else {
                            int hours = rawHours.isEmpty() ? 0 : parseBoundedField(rawHours, 0, 24);
                            int minutes = rawMinutes.isEmpty() ? 0 : parseBoundedField(rawMinutes, 0, 59);
                            if (hours < 0 || minutes < 0) {
                                Toast.makeText(SetupActivity.this, "睡眠时长应在 0~24 小时、0~59 分钟", Toast.LENGTH_SHORT).show();
                                return;
                            }
                            int total = hours * 60 + minutes;
                            int score = rawScore.isEmpty() ? -1 : parseBoundedField(rawScore, 1, 100);
                            if (!rawScore.isEmpty() && score < 0) {
                                Toast.makeText(SetupActivity.this, "睡眠评分应在 1 ~ 100", Toast.LENGTH_SHORT).show();
                                return;
                            }
                            if (total <= 0) {
                                q.saveDailySleep(targetDay, -1, -1, -1, -1, -1, -1, "");
                            } else {
                                q.saveDailySleep(
                                        targetDay, total, score,
                                        existingSleepDeep, existingSleepLight, existingSleepRem, existingSleepAwake,
                                        EventQueue.DailyContext.SLEEP_SRC_MANUAL);
                            }
                        }

                        int hrVal = rawHr.isEmpty() ? -1 : parseBoundedField(rawHr, 30, 240);
                        if (!rawHr.isEmpty() && hrVal < 0) {
                            Toast.makeText(SetupActivity.this, "心率范围应在 30 ~ 240", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        int spo2Val = rawSpo2.isEmpty() ? -1 : parseBoundedField(rawSpo2, 50, 100);
                        if (!rawSpo2.isEmpty() && spo2Val < 0) {
                            Toast.makeText(SetupActivity.this, "血氧范围应在 50 ~ 100", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        int calVal = rawCal.isEmpty() ? -1 : parseBoundedField(rawCal, 1, 10000);
                        if (!rawCal.isEmpty() && calVal < 0) {
                            Toast.makeText(SetupActivity.this, "消耗千卡范围应在 1 ~ 10000", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        q.saveDailyVitals(targetDay, hrVal, spo2Val, calVal, existingDistKm, true);

                        refreshStatus();
                        if (today.equals(targetDay)) {
                            refreshTodayDigestAsync("已更新身体状况并同步今日日报");
                        } else {
                            Toast.makeText(SetupActivity.this, "已更新 " + targetDay + " 身体状况", Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private static int parseBoundedField(String raw, int min, int max) {
        try {
            int val = Integer.parseInt(raw.trim());
            return (val >= min && val <= max) ? val : -1;
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    private void showHealthRecordNoteDialog(
            final EventQueue.HealthRecord existing, final String targetDay) {
        final String today = SyncScheduler.todayDay(System.currentTimeMillis());
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = dp(16);
        box.setPadding(p, dp(12), p, dp(8));

        final String[] pickedCat = new String[]{
                existing != null ? existing.category : HealthNotificationParser.CAT_GENERAL
        };
        final Map<String, TextView> dlgCatBtns = new LinkedHashMap<String, TextView>();
        LinearLayout segRow = createSegmentedTrack();
        String[] cats = new String[]{
                HealthNotificationParser.CAT_GENERAL,
                HealthNotificationParser.CAT_SLEEP,
                HealthNotificationParser.CAT_NAP,
                HealthNotificationParser.CAT_WORKOUT,
                HealthNotificationParser.CAT_HEART
        };
        for (final String cat : cats) {
            TextView tv = new TextView(this);
            tv.setText(HealthNotificationParser.categoryLabel(cat));
            tv.setGravity(Gravity.CENTER);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            tv.setPadding(dp(3), dp(7), dp(3), dp(7));
            tv.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    pickedCat[0] = cat;
                    styleSegmentButtons(dlgCatBtns, cat);
                }
            });
            dlgCatBtns.put(cat, tv);
            segRow.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        styleSegmentButtons(dlgCatBtns, pickedCat[0]);
        box.addView(segRow);

        final EditText titleEt = UiStyle.addLabeledInput(
                this, box, "标题（可选）", "例如：午休小睡 / 晚上跑步 5 公里 / 身体感受",
                InputType.TYPE_CLASS_TEXT);
        titleEt.setText(existing != null ? existing.title : "");

        final EditText summaryEt = UiStyle.addLabeledInput(
                this, box, "内容说明", "例如：精神不错、午休 35 分钟、右肩略酸",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        summaryEt.setMinLines(2);
        summaryEt.setText(existing != null ? existing.summary : "");

        new AlertDialog.Builder(this)
                .setTitle(existing == null ? "新增身体状况记录" : "编辑身体状况记录")
                .setView(box)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String sum = summaryEt.getText().toString().trim();
                        String title = titleEt.getText().toString().trim();
                        if (sum.isEmpty() && title.isEmpty()) {
                            Toast.makeText(SetupActivity.this, "内容或标题至少填写一项", Toast.LENGTH_SHORT).show();
                            return;
                        }
                        if (sum.isEmpty()) sum = title;
                        EventQueue q = EventQueue.get(SetupActivity.this);
                        String recordDay = existing != null ? existing.day : targetDay;
                        if (existing == null) {
                            q.addManualHealthRecord(recordDay, System.currentTimeMillis(), pickedCat[0], title, sum);
                        } else {
                            q.updateHealthRecord(existing.id, pickedCat[0], title, sum);
                        }
                        refreshStatus();
                        if (today.equals(recordDay)) {
                            refreshTodayDigestAsync("已保存身体状况并同步今日日报");
                        } else {
                            Toast.makeText(SetupActivity.this, "已更新身体状况记录", Toast.LENGTH_SHORT).show();
                        }
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ==================== AUTO-UPDATE FLOW ====================

    private void runCheckUpdate(final boolean silent) {
        if (!silent) {
            setBusy(true);
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                AppUpdater.CheckOutcome outcome = null;
                String err = null;
                try {
                    outcome = AppUpdater.checkForUpdate(SetupActivity.this);
                } catch (Exception ex) {
                    err = AppUpdater.explain(ex);
                }
                final AppUpdater.CheckOutcome finalOutcome = outcome;
                final String finalErr = err;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!silent) {
                            setBusy(false);
                        }
                        if (finalErr != null) {
                            if (!silent) {
                                Toast.makeText(SetupActivity.this, "检查更新失败：" + finalErr, Toast.LENGTH_LONG).show();
                            }
                            return;
                        }
                        if (finalOutcome == null) return;
                        if (finalOutcome.hasUpdate && finalOutcome.info != null) {
                            AppConfig cfg = AppConfig.get(SetupActivity.this);
                            if (silent) {
                                if (finalOutcome.info.versionCode > 0
                                        && finalOutcome.info.versionCode == cfg.getIgnoredUpdateVersionCode()) {
                                    return;
                                }
                                pendingBannerUpdate = finalOutcome.info;
                                updateBannerText.setText("发现日迹新版本 v" + finalOutcome.info.versionName + "，点击立即升级");
                                updateBanner.setVisibility(View.VISIBLE);
                            } else {
                                showUpdateDialog(finalOutcome.info);
                            }
                        } else if (!silent) {
                            Toast.makeText(SetupActivity.this, finalOutcome.summaryMessage, Toast.LENGTH_LONG).show();
                        }
                        refreshStatus();
                    }
                });
            }
        }, "zb-check-update").start();
    }

    private void showUpdateDialog(final AppUpdater.UpdateInfo info) {
        StringBuilder msg = new StringBuilder();
        msg.append("来源：").append(info.sourceLabel).append('\n');
        msg.append("新版本：v").append(info.versionName);
        if (info.versionCode > 0) {
            msg.append(" (Build ").append(info.versionCode).append(")");
        }
        if (!info.changelog.isEmpty()) {
            msg.append("\n\n更新内容：\n").append(info.changelog);
        }
        AlertDialog.Builder b = new AlertDialog.Builder(this)
                .setTitle("发现新版本")
                .setMessage(msg.toString())
                .setPositiveButton("立即下载安装", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        startUpdateDownloadAndInstall(info);
                    }
                })
                .setNegativeButton("稍后", null);
        if (info.versionCode > 0) {
            b.setNeutralButton("忽略此版本", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    AppConfig.get(SetupActivity.this).setIgnoredUpdateVersionCode(info.versionCode);
                    pendingBannerUpdate = null;
                    updateBanner.setVisibility(View.GONE);
                }
            });
        }
        b.show();
    }

    private void startUpdateDownloadAndInstall(final AppUpdater.UpdateInfo info) {
        final TextView progTv = new TextView(this);
        progTv.setText("正在连接更新服务器并下载安装包…");
        progTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        progTv.setTextColor(UiStyle.TEXT_PRIMARY);
        int p = dp(18);
        progTv.setPadding(p, dp(14), p, dp(14));

        final AlertDialog progDlg = new AlertDialog.Builder(this)
                .setTitle("正在下载 ArkMind v" + info.versionName)
                .setView(progTv)
                .setCancelable(false)
                .show();

        setBusy(true);
        new Thread(new Runnable() {
            @Override
            public void run() {
                String err = null;
                try {
                    AppUpdater.downloadUpdate(
                            SetupActivity.this,
                            info,
                            new WebDavClient.ProgressListener() {
                                @Override
                                public void onProgress(final long bytesRead, final long totalBytes) {
                                    runOnUiThread(new Runnable() {
                                        @Override
                                        public void run() {
                                            double mbRead = bytesRead / (1024.0 * 1024.0);
                                            if (totalBytes > 0) {
                                                double mbTotal = totalBytes / (1024.0 * 1024.0);
                                                int pct = (int) Math.min(100L, (bytesRead * 100L) / totalBytes);
                                                progTv.setText(String.format(
                                                        Locale.CHINA,
                                                        "已下载 %.2f MB / %.2f MB（%d%%）",
                                                        mbRead, mbTotal, pct));
                                            } else {
                                                progTv.setText(String.format(
                                                        Locale.CHINA, "已下载 %.2f MB…", mbRead));
                                            }
                                        }
                                    });
                                }
                            });
                } catch (Exception ex) {
                    err = AppUpdater.explain(ex);
                }
                final String finalErr = err;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        setBusy(false);
                        try {
                            progDlg.dismiss();
                        } catch (Exception ignored) {
                        }
                        if (finalErr != null) {
                            Toast.makeText(SetupActivity.this, "下载升级包失败：" + finalErr, Toast.LENGTH_LONG).show();
                            return;
                        }
                        if (!AppUpdater.canRequestPackageInstalls(SetupActivity.this)) {
                            pendingInstallAfterPerm = true;
                            new AlertDialog.Builder(SetupActivity.this)
                                    .setTitle("需要允许安装应用")
                                    .setMessage("安装包已校验完成。请在下一步系统设置中开启「允许来自此来源的应用」，返回后将自动调起安装。")
                                    .setPositiveButton("去开启", new DialogInterface.OnClickListener() {
                                        @Override
                                        public void onClick(DialogInterface dialog, int which) {
                                            startActivityForResult(
                                                    AppUpdater.createUnknownSourcesIntent(SetupActivity.this),
                                                    REQ_UNKNOWN_APP_SOURCES);
                                        }
                                    })
                                    .setNegativeButton("取消", new DialogInterface.OnClickListener() {
                                        @Override
                                        public void onClick(DialogInterface dialog, int which) {
                                            pendingInstallAfterPerm = false;
                                        }
                                    })
                                    .show();
                            return;
                        }
                        try {
                            startActivity(AppUpdater.createInstallIntent());
                        } catch (Exception ex) {
                            Toast.makeText(SetupActivity.this, "调起系统安装器失败：" + ex.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    }
                });
            }
        }, "zb-download-apk").start();
    }

    // ==================== DIALOGS ====================

    private void showLatestPreview() {
        EventQueue.ExportRecord rec = EventQueue.get(this).latestExport();
        if (rec == null) {
            Toast.makeText(this, "暂无已生成的日报记录", Toast.LENGTH_SHORT).show();
            return;
        }
        ScrollView sv = new ScrollView(this);
        TextView tv = new TextView(this);
        tv.setText(rec.markdown);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setTextColor(UiStyle.TEXT_PRIMARY);
        tv.setTextIsSelectable(true);
        tv.setLineSpacing(dp(3), 1f);
        int p = dp(16);
        tv.setPadding(p, p, p, p);
        sv.addView(tv);
        AlertDialog.Builder preview = new AlertDialog.Builder(this)
                .setTitle("最近日报：" + rec.day + ".md")
                .setView(sv)
                .setPositiveButton("关闭", null);
        if (rec.day.equals(SyncScheduler.todayDay(System.currentTimeMillis()))) {
            preview.setNeutralButton("编辑总结", new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    openDailyReviewEditor(rec.day);
                }
            });
        }
        preview.show();
    }

    private void showAllTodayEventsDialog() {
        long now = System.currentTimeMillis();
        String today = SyncScheduler.todayDay(now);
        List<DigestFormatter.Item> items = EventQueue.get(this).recentEventsForDay(
                today, SourceCatalog.ALL_SOURCES, 200);
        if (items.isEmpty()) {
            Toast.makeText(this, "今日暂未捕捉到通知消息", Toast.LENGTH_SHORT).show();
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (DigestFormatter.Item it : items) {
            boolean grp = !"out".equals(it.direction)
                    && !it.sender.isEmpty() && !it.sender.equals(it.title);
            String attr = DigestFormatter.formatAttribution(it, grp);
            String titlePrefix = grp ? ("[" + it.title + "] ") : "";
            sb.append(DigestFormatter.formatClock(it.ts))
                    .append(" · [").append(SourceCatalog.labelOf(it.source)).append("] ")
                    .append(titlePrefix).append(attr).append("：")
                    .append(DigestFormatter.plain(it.body))
                    .append("\n\n");
        }
        ScrollView sv = new ScrollView(this);
        TextView tv = new TextView(this);
        tv.setText(sb.toString().trim());
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setTextColor(UiStyle.TEXT_PRIMARY);
        tv.setTextIsSelectable(true);
        int p = dp(16);
        tv.setPadding(p, p, p, p);
        sv.addView(tv);
        new AlertDialog.Builder(this)
                .setTitle("今日已捕捉通知（共 " + items.size() + " 条）")
                .setView(sv)
                .setPositiveButton("关闭", null)
                .show();
    }

    private interface PackageSaveCallback {
        void onSave(String rawPackages);
    }

    private void showCcworkPackagesDialog() {
        final AppConfig cfg = AppConfig.get(this);
        showPackagePickerDialog(
                "云上协同包名设置",
                "已内置匹配 com.inspur.playwork* / com.inspur.ccwork* / com.inspur.cloudwork* / com.inspur.htime*。\n"
                        + "如企业定制版包名不同，可从下方最近通知中点选追加：",
                cfg.getCustomCcworkPkgs(),
                false,
                new PackageSaveCallback() {
                    @Override
                    public void onSave(String rawPackages) {
                        cfg.setCustomCcworkPkgs(rawPackages);
                        refreshStatus();
                        Toast.makeText(SetupActivity.this, "已保存自定义包名", Toast.LENGTH_SHORT).show();
                    }
                });
    }

    private void showHealthPackagesDialog() {
        final AppConfig cfg = AppConfig.get(this);
        showPackagePickerDialog(
                "健康应用包名设置",
                "已内置匹配荣耀运动健康（com.hihonor.health / com.honor.health）。\n"
                        + "若手机端包名不同，可从下方最近通知应用中点选追加：",
                cfg.getCustomHealthPkgs(),
                true,
                new PackageSaveCallback() {
                    @Override
                    public void onSave(String rawPackages) {
                        cfg.setCustomHealthPkgs(rawPackages);
                        refreshStatus();
                        Toast.makeText(SetupActivity.this, "已保存健康应用包名", Toast.LENGTH_SHORT).show();
                    }
                });
    }

    private void showPackagePickerDialog(
            String dialogTitle,
            String introText,
            String currentCustomPkgs,
            boolean isHealthPicker,
            final PackageSaveCallback onSave) {
        final AppConfig cfg = AppConfig.get(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int p = dp(16);
        box.setPadding(p, p, p, p);

        box.addView(UiStyle.createSubtleText(this, introText));

        final EditText input = new EditText(this);
        input.setHint("自定义包名，多个可用逗号分隔");
        input.setText(currentCustomPkgs);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        input.setBackground(UiStyle.rounded(this, UiStyle.BG_INPUT, UiStyle.BORDER, 1, 10));
        input.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.setMargins(0, dp(8), 0, dp(8));
        box.addView(input, ilp);

        List<EventQueue.SeenPkg> recent = EventQueue.get(this).recentSeenPackages();
        if (!recent.isEmpty()) {
            box.addView(UiStyle.createSubtleText(this, "最近收到通知的应用（点击追加）："));

            ScrollView listScroll = new ScrollView(this);
            LinearLayout listBox = new LinearLayout(this);
            listBox.setOrientation(LinearLayout.VERTICAL);
            for (final EventQueue.SeenPkg sp : recent) {
                Button b = UiStyle.createChipButton(this, "");
                String tag;
                if (SourceCatalog.isHealthPackage(sp.pkg, cfg.getCustomHealthPkgs())) {
                    tag = "健康通知";
                } else {
                    String matched = SourceCatalog.classifyPackage(sp.pkg, cfg.getCustomCcworkPkgs());
                    if (matched != null) {
                        tag = SourceCatalog.labelOf(matched);
                    } else if (isHealthPicker && SourceCatalog.looksLikeHealthPackage(sp.pkg)) {
                        tag = "疑似健康";
                    } else {
                        tag = "未归类";
                    }
                }
                String sample = DigestFormatter.plain(sp.sampleTitle);
                if (sample.length() > 14) sample = sample.substring(0, 14) + "…";
                b.setText("[" + tag + "] " + sp.pkg + (sample.isEmpty() ? "" : " (" + sample + ")"));
                b.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        String cur = input.getText().toString().trim();
                        if (!cur.contains(sp.pkg)) {
                            input.setText(cur.isEmpty() ? sp.pkg : (cur + ", " + sp.pkg));
                        }
                    }
                });
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                blp.setMargins(0, dp(4), 0, 0);
                listBox.addView(b, blp);
            }
            listScroll.addView(listBox);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(220));
            lp.setMargins(0, dp(4), 0, 0);
            box.addView(listScroll, lp);
        }

        new AlertDialog.Builder(this)
                .setTitle(dialogTitle)
                .setView(box)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        onSave.onSave(input.getText().toString());
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void setBusy(boolean busy) {
        for (Button b : busyLockButtons) {
            b.setEnabled(!busy);
            b.setAlpha(busy ? 0.55f : 1.0f);
        }
    }

    // ==================== REFRESH LISTS & STATUS ====================

    private void refreshPhotoNoteList() {
        AppConfig cfg = AppConfig.get(this);
        if (cfg.hasVisionConfigured()) {
            photoVisionBannerText.setText("当前视觉模型：" + cfg.getEffectiveVisionModel() + "（仅提炼文字写入日报）");
            photoVisionBannerText.setBackground(UiStyle.rounded(this, UiStyle.PRIMARY_SOFT, UiStyle.PRIMARY_BORDER, 1, 10));
            photoVisionBannerText.setTextColor(UiStyle.PRIMARY_TEXT);
        } else {
            photoVisionBannerText.setText("尚未配置多模态视觉大模型，点此去「设置 → 模型配置」配置后再拍照识图 ›");
            photoVisionBannerText.setBackground(UiStyle.rounded(this, UiStyle.WARN_BG, UiStyle.WARN_BORDER, 1, 10));
            photoVisionBannerText.setTextColor(UiStyle.WARN_TEXT);
        }

        photoListContainer.removeAllViews();
        long now = System.currentTimeMillis();
        final String targetDay = photoViewToday ? SyncScheduler.todayDay(now) : SyncScheduler.yesterdayDay(now);
        final String today = SyncScheduler.todayDay(now);
        List<EventQueue.PhotoNoteRecord> notes = EventQueue.get(this).photoNotesForDay(targetDay);
        if (notes.isEmpty()) {
            photoListContainer.addView(UiStyle.createEmptyState(
                    this,
                    targetDay + " 暂无日常小计",
                    "点击上方拍照识图、相册选图或纯文字快速记录"));
            return;
        }
        for (int i = 0; i < notes.size(); i++) {
            if (i > 0) photoListContainer.addView(UiStyle.createHairline(this, 8, 8));
            final EventQueue.PhotoNoteRecord p = notes.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);

            LinearLayout top = new LinearLayout(this);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);
            TextView badge = UiStyle.createPillBadge(
                    this,
                    EventQueue.PhotoNoteRecord.categoryLabel(p.category),
                    UiStyle.PRIMARY_SOFT,
                    UiStyle.PRIMARY_TEXT);
            badge.setPadding(dp(8), dp(3), dp(8), dp(3));
            top.addView(badge);

            TextView meta = UiStyle.createSubtleText(
                    this,
                    "  " + DigestFormatter.formatClock(p.atMs)
                            + (p.model.isEmpty() ? "" : (" · " + p.model)));
            meta.setMaxLines(1);
            meta.setEllipsize(TextUtils.TruncateAt.END);
            top.addView(meta, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(top);

            String displayTitle = p.title.isEmpty() ? "信息记录" : p.title;
            TextView titleTv = new TextView(this);
            titleTv.setText(displayTitle);
            titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
            titleTv.setTypeface(Typeface.DEFAULT_BOLD);
            titleTv.setTextColor(UiStyle.TEXT_PRIMARY);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.setMargins(0, dp(6), 0, 0);
            row.addView(titleTv, tlp);

            if (!p.summary.isEmpty() && !p.summary.equals(displayTitle)) {
                TextView sumTv = new TextView(this);
                sumTv.setText(p.summary);
                sumTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                sumTv.setTextColor(UiStyle.TEXT_PRIMARY);
                sumTv.setLineSpacing(dp(2), 1f);
                LinearLayout.LayoutParams sulp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                sulp.setMargins(0, dp(4), 0, 0);
                row.addView(sumTv, sulp);
            }

            List<String> points = PhotoNoteProcessor.splitKeyPoints(p.details);
            if (!points.isEmpty()) {
                StringBuilder pts = new StringBuilder();
                for (String pt : points) {
                    if (pts.length() > 0) pts.append('\n');
                    pts.append("• ").append(pt);
                }
                TextView ptsTv = UiStyle.createSubtleText(this, pts.toString());
                ptsTv.setLineSpacing(dp(2), 1f);
                LinearLayout.LayoutParams ptlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                ptlp.setMargins(0, dp(4), 0, 0);
                row.addView(ptsTv, ptlp);
            }

            if (!p.note.isEmpty()) {
                TextView noteTv = UiStyle.createSubtleText(this, "备注：" + p.note);
                LinearLayout.LayoutParams nulp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                nulp.setMargins(0, dp(2), 0, 0);
                row.addView(noteTv, nulp);
            }

            LinearLayout actRow = new LinearLayout(this);
            actRow.setOrientation(LinearLayout.HORIZONTAL);
            actRow.setGravity(Gravity.END);
            LinearLayout.LayoutParams arlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            arlp.setMargins(0, dp(6), 0, 0);

            Button editBtn = UiStyle.createChipButton(this, "编辑");
            editBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showPhotoNoteEditDialog(p, p.category, p.title, p.summary, p.details, p.note, null);
                }
            });
            actRow.addView(editBtn);

            Button toTodoBtn = UiStyle.createChipButton(this, "转待办");
            toTodoBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showTodoEditDialog(null, EventQueue.TodoItem.SCOPE_DAILY, p.title, p.summary);
                }
            });
            LinearLayout.LayoutParams ttlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ttlp.setMargins(dp(6), 0, 0, 0);
            actRow.addView(toTodoBtn, ttlp);

            Button delBtn = UiStyle.createChipButton(this, "删除");
            delBtn.setTextColor(UiStyle.ERR_TEXT);
            delBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    EventQueue.get(SetupActivity.this).deletePhotoNote(p.id);
                    refreshStatus();
                    if (today.equals(p.day)) {
                        refreshTodayDigestAsync("已删除日常小计并同步今日日报");
                    } else {
                        Toast.makeText(SetupActivity.this, "已删除日常小计", Toast.LENGTH_SHORT).show();
                    }
                }
            });
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dlp.setMargins(dp(6), 0, 0, 0);
            actRow.addView(delBtn, dlp);
            row.addView(actRow, arlp);

            photoListContainer.addView(row);
        }
    }

    private void refreshMealList() {
        AppConfig cfg = AppConfig.get(this);
        if (cfg.hasVisionConfigured()) {
            mealVisionBannerText.setText("当前视觉模型：" + cfg.getEffectiveVisionModel() + "（仅提炼文字写入日报）");
            mealVisionBannerText.setBackground(UiStyle.rounded(this, UiStyle.PRIMARY_SOFT, UiStyle.PRIMARY_BORDER, 1, 10));
            mealVisionBannerText.setTextColor(UiStyle.PRIMARY_TEXT);
        } else {
            mealVisionBannerText.setText("尚未配置多模态视觉大模型，点此去「设置 → 模型配置」配置后再拍照识图 ›");
            mealVisionBannerText.setBackground(UiStyle.rounded(this, UiStyle.WARN_BG, UiStyle.WARN_BORDER, 1, 10));
            mealVisionBannerText.setTextColor(UiStyle.WARN_TEXT);
        }

        mealListContainer.removeAllViews();
        long now = System.currentTimeMillis();
        final String targetDay = mealViewToday ? SyncScheduler.todayDay(now) : SyncScheduler.yesterdayDay(now);
        final String today = SyncScheduler.todayDay(now);
        List<EventQueue.MealRecord> meals = EventQueue.get(this).mealsForDay(targetDay);
        if (meals.isEmpty()) {
            mealListContainer.addView(UiStyle.createEmptyState(
                    this,
                    targetDay + " 暂无饮食记录",
                    "选择餐次后拍照或相册选图，自动提炼记录饮食"));
            return;
        }
        for (int i = 0; i < meals.size(); i++) {
            if (i > 0) mealListContainer.addView(UiStyle.createHairline(this, 8, 8));
            final EventQueue.MealRecord m = meals.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);

            LinearLayout top = new LinearLayout(this);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);
            TextView badge = UiStyle.createPillBadge(
                    this,
                    EventQueue.MealRecord.mealTypeLabel(m.mealType),
                    UiStyle.PRIMARY_SOFT,
                    UiStyle.PRIMARY_TEXT);
            badge.setPadding(dp(8), dp(3), dp(8), dp(3));
            top.addView(badge);

            TextView meta = UiStyle.createSubtleText(
                    this,
                    "  " + DigestFormatter.formatClock(m.atMs)
                            + (m.model.isEmpty() ? "" : (" · " + m.model)));
            meta.setMaxLines(1);
            meta.setEllipsize(TextUtils.TruncateAt.END);
            top.addView(meta, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(top);

            TextView sumTv = new TextView(this);
            sumTv.setText(m.summary);
            sumTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            sumTv.setTextColor(UiStyle.TEXT_PRIMARY);
            sumTv.setLineSpacing(dp(2), 1f);
            LinearLayout.LayoutParams sulp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            sulp.setMargins(0, dp(6), 0, 0);
            row.addView(sumTv, sulp);

            if (!m.note.isEmpty()) {
                TextView noteTv = UiStyle.createSubtleText(this, "备注：" + m.note);
                LinearLayout.LayoutParams nulp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                nulp.setMargins(0, dp(2), 0, 0);
                row.addView(noteTv, nulp);
            }

            LinearLayout actRow = new LinearLayout(this);
            actRow.setOrientation(LinearLayout.HORIZONTAL);
            actRow.setGravity(Gravity.END);
            LinearLayout.LayoutParams arlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            arlp.setMargins(0, dp(6), 0, 0);

            Button editBtn = UiStyle.createChipButton(this, "编辑");
            editBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showMealEditDialog(m, m.mealType, m.summary, m.note);
                }
            });
            actRow.addView(editBtn);

            Button delBtn = UiStyle.createChipButton(this, "删除");
            delBtn.setTextColor(UiStyle.ERR_TEXT);
            delBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    EventQueue.get(SetupActivity.this).deleteMeal(m.id);
                    refreshStatus();
                    if (today.equals(m.day)) {
                        refreshTodayDigestAsync("已删除饮食记录并同步今日日报");
                    } else {
                        Toast.makeText(SetupActivity.this, "已删除饮食记录", Toast.LENGTH_SHORT).show();
                    }
                }
            });
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dlp.setMargins(dp(6), 0, 0, 0);
            actRow.addView(delBtn, dlp);
            row.addView(actRow, arlp);

            mealListContainer.addView(row);
        }
    }

    private void refreshHealthSubPage() {
        if (healthListContainer == null) return;
        AppConfig cfg = AppConfig.get(this);
        EventQueue queue = EventQueue.get(this);
        long now = System.currentTimeMillis();
        final String today = SyncScheduler.todayDay(now);
        final String targetDay = healthViewToday ? today : SyncScheduler.yesterdayDay(now);
        EventQueue.DailyContext ctx = queue.getDailyContext(targetDay);

        if (healthSleepValTv != null && healthSleepSubTv != null) {
            if (ctx != null && ctx.hasSleep()) {
                int h = ctx.sleepTotalMin / 60;
                int m = ctx.sleepTotalMin % 60;
                healthSleepValTv.setText(h + "h" + (m < 10 ? "0" : "") + m + "m");
                String src = ctx.effectiveSleepSourceLabel();
                String sub = ctx.sleepScore > 0 ? ("睡眠 · 评分 " + ctx.sleepScore) : "睡眠";
                if (!src.isEmpty()) sub += " · " + src;
                healthSleepSubTv.setText(sub);
            } else {
                healthSleepValTv.setText("--");
                healthSleepSubTv.setText("睡眠 · 未记录");
            }
        }

        if (healthStepsValTv != null && healthStepsSubTv != null) {
            int effSteps = ctx != null ? ctx.effectiveSteps() : -1;
            if (effSteps >= 0) {
                healthStepsValTv.setText(String.format(Locale.US, "%,d", effSteps));
                String src = ctx.effectiveStepSourceLabel();
                healthStepsSubTv.setText(src.isEmpty() ? "步数" : ("步数 · " + src));
            } else {
                healthStepsValTv.setText("--");
                healthStepsSubTv.setText("步数 · 未记录");
            }
        }

        List<EventQueue.HealthRecord> records = queue.healthRecordsForDay(targetDay);
        if (healthVitalValTv != null && healthVitalSubTv != null) {
            if (ctx != null && ctx.heartRateBpm > 0) {
                healthVitalValTv.setText(ctx.heartRateBpm + " bpm");
                StringBuilder vs = new StringBuilder("心率");
                if (ctx.spo2Percent > 0) vs.append(" · 血氧 ").append(ctx.spo2Percent).append('%');
                else if (ctx.caloriesKcal > 0) vs.append(" · ").append(ctx.caloriesKcal).append(" 千卡");
                healthVitalSubTv.setText(vs.toString());
            } else if (ctx != null && ctx.spo2Percent > 0) {
                healthVitalValTv.setText(ctx.spo2Percent + "%");
                healthVitalSubTv.setText("血氧");
            } else if (ctx != null && ctx.caloriesKcal > 0) {
                healthVitalValTv.setText(ctx.caloriesKcal + " 千卡");
                healthVitalSubTv.setText("活动消耗");
            } else {
                healthVitalValTv.setText(records.isEmpty() ? "--" : (records.size() + " 条"));
                healthVitalSubTv.setText(records.isEmpty() ? "体征 · 未记录" : "健康记录");
            }
        }

        if (healthSleepStageText != null) {
            if (ctx != null && ctx.hasSleep() && (ctx.sleepDeepMin > 0 || ctx.sleepLightMin > 0
                    || ctx.sleepRemMin > 0 || ctx.sleepAwakeMin > 0)) {
                StringBuilder stage = new StringBuilder("睡眠分期：");
                if (ctx.sleepDeepMin > 0) {
                    stage.append("深睡 ").append(HealthImageProcessor.formatSleepDuration(ctx.sleepDeepMin));
                }
                if (ctx.sleepLightMin > 0) {
                    if (stage.length() > 5) stage.append("｜");
                    stage.append("浅睡 ").append(HealthImageProcessor.formatSleepDuration(ctx.sleepLightMin));
                }
                if (ctx.sleepRemMin > 0) {
                    if (stage.length() > 5) stage.append("｜");
                    stage.append("REM ").append(HealthImageProcessor.formatSleepDuration(ctx.sleepRemMin));
                }
                if (ctx.sleepAwakeMin > 0) {
                    if (stage.length() > 5) stage.append("｜");
                    stage.append("清醒 ").append(HealthImageProcessor.formatSleepDuration(ctx.sleepAwakeMin));
                }
                healthSleepStageText.setText(stage.toString());
                healthSleepStageText.setVisibility(View.VISIBLE);
                if (healthSleepStageBar != null) {
                    healthSleepStageBar.setStages(ctx.sleepDeepMin, ctx.sleepLightMin, ctx.sleepRemMin, ctx.sleepAwakeMin);
                    healthSleepStageBar.setVisibility(View.VISIBLE);
                }
            } else {
                healthSleepStageText.setVisibility(View.GONE);
                if (healthSleepStageBar != null) healthSleepStageBar.setVisibility(View.GONE);
            }
        }

        if (healthNotifSwitch != null && healthNotifSwitch.isChecked() != cfg.isHealthNotifEnabled()) {
            healthNotifSwitch.setChecked(cfg.isHealthNotifEnabled());
        }

        healthListContainer.removeAllViews();
        if (records.isEmpty()) {
            healthListContainer.addView(UiStyle.createEmptyState(
                    this,
                    targetDay + " 暂无健康通知或身体记录",
                    "荣耀运动健康推送步数/睡眠/运动通知时会自动记录，或点上方「读取通知栏」「手动记录」补充"));
            return;
        }
        for (int i = 0; i < records.size(); i++) {
            if (i > 0) healthListContainer.addView(UiStyle.createHairline(this, 8, 8));
            final EventQueue.HealthRecord rec = records.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);

            LinearLayout top = new LinearLayout(this);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);

            int badgeBg = UiStyle.PRIMARY_SOFT;
            int badgeFg = UiStyle.PRIMARY_TEXT;
            if (HealthNotificationParser.CAT_SLEEP.equals(rec.category)
                    || HealthNotificationParser.CAT_NAP.equals(rec.category)) {
                badgeBg = UiStyle.ACCENT_HEALTH_BG;
                badgeFg = UiStyle.ACCENT_HEALTH;
            } else if (HealthNotificationParser.CAT_WORKOUT.equals(rec.category)) {
                badgeBg = UiStyle.ACCENT_MEAL_BG;
                badgeFg = UiStyle.ACCENT_MEAL;
            } else if (HealthNotificationParser.CAT_HEART.equals(rec.category)) {
                badgeBg = UiStyle.ACCENT_VITAL_BG;
                badgeFg = UiStyle.ACCENT_VITAL;
            }
            TextView catBadge = UiStyle.createPillBadge(
                    this, HealthNotificationParser.categoryLabel(rec.category), badgeBg, badgeFg);
            catBadge.setPadding(dp(8), dp(3), dp(8), dp(3));
            top.addView(catBadge);

            TextView meta = UiStyle.createSubtleText(
                    this,
                    "  " + DigestFormatter.formatClock(rec.atMs)
                            + " · " + EventQueue.HealthRecord.sourceLabel(rec.source));
            meta.setMaxLines(1);
            meta.setEllipsize(TextUtils.TruncateAt.END);
            top.addView(meta, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.addView(top);

            String displaySummary = rec.summary.isEmpty() ? rec.title : rec.summary;
            if (!rec.title.isEmpty() && !displaySummary.contains(rec.title)) {
                TextView tTv = new TextView(this);
                tTv.setText(rec.title);
                tTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
                tTv.setTypeface(Typeface.DEFAULT_BOLD);
                tTv.setTextColor(UiStyle.TEXT_PRIMARY);
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                tlp.setMargins(0, dp(6), 0, 0);
                row.addView(tTv, tlp);
            }

            if (!displaySummary.isEmpty()) {
                TextView sTv = new TextView(this);
                sTv.setText(displaySummary);
                sTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                sTv.setTextColor(UiStyle.TEXT_PRIMARY);
                sTv.setLineSpacing(dp(2), 1f);
                LinearLayout.LayoutParams sulp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                sulp.setMargins(0, dp(4), 0, 0);
                row.addView(sTv, sulp);
            }

            if (!rec.rawText.isEmpty() && !rec.rawText.equals(displaySummary)) {
                TextView rawTv = UiStyle.createSubtleText(this, "原通知：" + rec.rawText);
                rawTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                rawTv.setTextColor(UiStyle.TEXT_MUTED);
                rawTv.setMaxLines(2);
                rawTv.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.setMargins(0, dp(3), 0, 0);
                row.addView(rawTv, rlp);
            }

            LinearLayout actRow = new LinearLayout(this);
            actRow.setOrientation(LinearLayout.HORIZONTAL);
            actRow.setGravity(Gravity.END);
            LinearLayout.LayoutParams arlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            arlp.setMargins(0, dp(6), 0, 0);

            Button editBtn = UiStyle.createChipButton(this, "编辑");
            editBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showHealthRecordNoteDialog(rec, rec.day);
                }
            });
            actRow.addView(editBtn);

            Button delBtn = UiStyle.createChipButton(this, "删除");
            delBtn.setTextColor(UiStyle.ERR_TEXT);
            delBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    EventQueue.get(SetupActivity.this).deleteHealthRecord(rec.id);
                    refreshStatus();
                    if (today.equals(rec.day)) {
                        refreshTodayDigestAsync("已删除身体记录并同步今日日报");
                    } else {
                        Toast.makeText(SetupActivity.this, "已删除身体记录", Toast.LENGTH_SHORT).show();
                    }
                }
            });
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            dlp.setMargins(dp(6), 0, 0, 0);
            actRow.addView(delBtn, dlp);
            row.addView(actRow, arlp);

            healthListContainer.addView(row);
        }
    }

    private int todoStatusBgColor(String status) {
        String n = EventQueue.TodoItem.normalizeStatus(status);
        if (EventQueue.TodoItem.STATUS_IN_PROGRESS.equals(n)) return 0x1F3B4FE4;
        if (EventQueue.TodoItem.STATUS_DELAYED.equals(n)) return 0x1FE11D48;
        if (EventQueue.TodoItem.STATUS_INCOMPLETE.equals(n)) return 0x1FEA580C;
        if (EventQueue.TodoItem.STATUS_PENDING_CONFIRM.equals(n)) return 0x1FD97706;
        if (EventQueue.TodoItem.STATUS_COMPLETED.equals(n)) return UiStyle.OK_BG;
        if (EventQueue.TodoItem.STATUS_CLOSED_UNNECESSARY.equals(n)) return UiStyle.BG_SUBTLE;
        return 0x1A64748B;
    }

    private int todoStatusTextColor(String status) {
        String n = EventQueue.TodoItem.normalizeStatus(status);
        if (EventQueue.TodoItem.STATUS_IN_PROGRESS.equals(n)) return 0xFF3B4FE4;
        if (EventQueue.TodoItem.STATUS_DELAYED.equals(n)) return 0xFFBE123C;
        if (EventQueue.TodoItem.STATUS_INCOMPLETE.equals(n)) return 0xFFC2410C;
        if (EventQueue.TodoItem.STATUS_PENDING_CONFIRM.equals(n)) return 0xFFB45309;
        if (EventQueue.TodoItem.STATUS_COMPLETED.equals(n)) return UiStyle.OK_TEXT;
        if (EventQueue.TodoItem.STATUS_CLOSED_UNNECESSARY.equals(n)) return UiStyle.TEXT_SECONDARY;
        return 0xFF475569;
    }

    private void showTodoStatusPicker(final EventQueue.TodoItem item) {
        final String[] statuses = EventQueue.TodoItem.ALL_STATUSES;
        final String[] labels = new String[statuses.length];
        int checked = 0;
        for (int i = 0; i < statuses.length; i++) {
            labels[i] = EventQueue.TodoItem.statusLabel(statuses[i]);
            if (statuses[i].equals(item.status)) checked = i;
        }
        new AlertDialog.Builder(this)
                .setTitle("切换待办状态")
                .setSingleChoiceItems(labels, checked, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        String nextStatus = statuses[which];
                        EventQueue.get(SetupActivity.this).setTodoStatus(item.id, nextStatus);
                        dialog.dismiss();
                        refreshStatus();
                        refreshTodayDigestAsync("已更新为「" + labels[which] + "」并同步");
                        runSyncTodosWithDesktop(true);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void runSyncTodosWithDesktop(final boolean silent) {
        if (!silent) {
            setBusy(true);
            Toast.makeText(this, "正在与电脑端双向同步 7 状态待办...", Toast.LENGTH_SHORT).show();
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                final ArkMindSyncBridge.TodoSyncResult res =
                        ArkMindSyncBridge.syncTodos(getApplicationContext());
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (!silent) {
                            setBusy(false);
                            Toast.makeText(SetupActivity.this, res.message, Toast.LENGTH_LONG).show();
                        }
                        if (res.ok) {
                            refreshStatus();
                        }
                    }
                });
            }
        }).start();
    }

    private void refreshTodoList() {
        AppConfig cfg = AppConfig.get(this);
        EventQueue queue = EventQueue.get(this);
        long now = System.currentTimeMillis();
        String today = SyncScheduler.todayDay(now);
        queue.applyAutoDateAging(today);
        String weekKey = SyncScheduler.weekStartDay(today);
        long cutoff7 = now - 7L * 24L * 3600L * 1000L;
        long cutoff30 = now - 30L * 24L * 3600L * 1000L;

        List<EventQueue.TodoItem> baseList;
        if ("history".equals(selectedTodoFilter)) {
            todoScopeHeaderText.setText("最近 30 天已完成或已结束（非必要）事项");
            baseList = new ArrayList<EventQueue.TodoItem>();
            baseList.addAll(queue.recentTodosByStatus(EventQueue.TodoItem.STATUS_COMPLETED, cutoff30));
            baseList.addAll(queue.recentTodosByStatus(EventQueue.TodoItem.STATUS_CLOSED_UNNECESSARY, cutoff30));
        } else if ("weekly".equals(selectedTodoFilter)) {
            todoScopeHeaderText.setText("本周范围：" + SyncScheduler.weekRangeLabel(weekKey));
            baseList = queue.todosForScopeAndTarget(EventQueue.TodoItem.SCOPE_WEEKLY, weekKey);
        } else {
            todoScopeHeaderText.setText("默认聚焦最相关 " + FOCUS_TODO_LIMIT + " 条（近 7 天 · 逾 5 天未动自动归档）");
            baseList = queue.listAllTodosForSync(cutoff7);
        }

        // Count all 7 statuses on baseList
        final Map<String, Integer> counts = new LinkedHashMap<String, Integer>();
        for (String st : EventQueue.TodoItem.ALL_STATUSES) {
            counts.put(st, 0);
        }
        int activeCount = 0;
        int doneCount = 0;
        for (EventQueue.TodoItem t : baseList) {
            String n = EventQueue.TodoItem.normalizeStatus(t.status);
            Integer c = counts.get(n);
            counts.put(n, (c == null ? 0 : c) + 1);
            if (EventQueue.TodoItem.isCompleted(n)) doneCount++;
            else if (EventQueue.TodoItem.isActive(n)) activeCount++;
        }

        String lastGen = cfg.getLastTodoGenSummary();
        String meta = "待处理：" + activeCount + " 条 · 已完成：" + doneCount + " 条 · 共 " + baseList.size() + " 条";
        if (!lastGen.isEmpty()) {
            meta += "\n最近梳理：" + lastGen;
        }
        todoGenMetaText.setText(meta);
        updateTodoLookbackChips();

        // Render 7-state filter bar
        if (todoStatusFilterBar != null) {
            todoStatusFilterBar.removeAllViews();
            String[] filterKeys = new String[2 + EventQueue.TodoItem.ALL_STATUSES.length];
            filterKeys[0] = "active";
            filterKeys[1] = "all";
            System.arraycopy(EventQueue.TodoItem.ALL_STATUSES, 0, filterKeys, 2, EventQueue.TodoItem.ALL_STATUSES.length);
            for (final String key : filterKeys) {
                boolean active = key.equals(selectedTodoStatusFilter);
                int cnt = "active".equals(key)
                        ? activeCount
                        : ("all".equals(key) ? baseList.size() : (counts.get(key) == null ? 0 : counts.get(key)));
                String label = "active".equals(key)
                        ? "待处理"
                        : ("all".equals(key) ? "全部" : EventQueue.TodoItem.statusShortLabel(key));
                String text = label + " (" + cnt + ")";
                boolean isSpecial = "active".equals(key) || "all".equals(key);
                int bg = active
                        ? (isSpecial ? UiStyle.PRIMARY : todoStatusBgColor(key))
                        : UiStyle.BG_SUBTLE;
                int fg = active
                        ? (isSpecial ? 0xFFFFFFFF : todoStatusTextColor(key))
                        : UiStyle.TEXT_SECONDARY;
                TextView pill = UiStyle.createPillBadge(this, text, bg, fg);
                pill.setPadding(dp(9), dp(5), dp(9), dp(5));
                pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                pill.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        selectedTodoStatusFilter = key;
                        expandAllActiveTodos = false;
                        refreshTodoList();
                    }
                });
                LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                plp.setMargins(0, 0, dp(6), 0);
                todoStatusFilterBar.addView(pill, plp);
            }
        }

        // Render Desktop AI Suggestions Inbox (separate from confirmed user list)
        renderMobileSuggestionsInbox(cfg);

        // Clean 3-bucket filtering across all recent todos (no 7-state clutter)
        final List<EventQueue.TodoItem> allRecent = queue.listAllTodosForSync(cutoff7);
        final List<EventQueue.TodoItem> list = new ArrayList<EventQueue.TodoItem>();
        int todayCnt = 0, laterCnt = 0, doneCnt2 = 0;
        for (EventQueue.TodoItem t : allRecent) {
            String normSt = EventQueue.TodoItem.normalizeStatus(t.status);
            boolean isDoneItem = EventQueue.TodoItem.isTerminal(normSt);
            boolean isLaterItem = !isDoneItem && (EventQueue.TodoItem.STATUS_NOT_STARTED.equals(normSt)
                    || EventQueue.TodoItem.STATUS_PENDING_CONFIRM.equals(normSt));
            if (isDoneItem) doneCnt2++;
            else if (isLaterItem) laterCnt++;
            else todayCnt++;

            if ("history".equals(selectedTodoFilter)) {
                if (isDoneItem) list.add(t);
            } else if ("weekly".equals(selectedTodoFilter)) {
                if (isLaterItem) list.add(t);
            } else {
                if (!isDoneItem && !isLaterItem) list.add(t);
            }
        }
        TextView dailyTabTv = todoFilterBtns.get("daily");
        if (dailyTabTv != null) dailyTabTv.setText("今天做 (" + todayCnt + ")");
        TextView weeklyTabTv = todoFilterBtns.get("weekly");
        if (weeklyTabTv != null) weeklyTabTv.setText("以后 / 等待 (" + laterCnt + ")");
        TextView histTabTv = todoFilterBtns.get("history");
        if (histTabTv != null) histTabTv.setText("已完成 (" + doneCnt2 + ")");
        if (todoHeroSubText != null) {
            todoHeroSubText.setText("今日 " + todayCnt + " 项 · 待办共 " + (todayCnt + laterCnt) + " 项 · 点击内容编辑 · 右滑完成");
        }
        todoScopeHeaderText.setText("今天做 " + todayCnt + " · 以后/等待 " + laterCnt + " · 已完成 " + doneCnt2);

        todoListContainer.removeAllViews();
        boolean showVoiceClusters = !"history".equals(selectedTodoFilter) && !"weekly".equals(selectedTodoFilter);
        List<VoiceprintClusterStore.UnknownCluster> voiceClusters = showVoiceClusters
                ? VoiceprintClusterStore.listActionableClusters(this)
                : new ArrayList<VoiceprintClusterStore.UnknownCluster>();
        if (!voiceClusters.isEmpty()) {
            renderVoiceClusterClaimCards(voiceClusters);
        }
        if (list.isEmpty()) {
            if (!voiceClusters.isEmpty()) {
                return;
            }
            String emptyTitle = baseList.isEmpty() ? "暂无待办事项" : "当前状态下暂无待办";
            String emptyHint = baseList.isEmpty()
                    ? "点击上方「与电脑端双向同步 7 状态待办」或手动新增一条"
                    : "可切换上方状态标签查看其他状态的待办事项";
            todoListContainer.addView(UiStyle.createEmptyState(this, emptyTitle, emptyHint));
            return;
        }

        final long sortNow = now;
        final String sortToday = today;
        java.util.Collections.sort(list, new java.util.Comparator<EventQueue.TodoItem>() {
            private int score(EventQueue.TodoItem it) {
                String st = EventQueue.TodoItem.normalizeStatus(it.status);
                if (EventQueue.TodoItem.isTerminal(st)) return -100;
                int s = 0;
                if (EventQueue.TodoItem.STATUS_IN_PROGRESS.equals(st)) s += 30;
                else if (EventQueue.TodoItem.STATUS_NOT_STARTED.equals(st)) s += 24;
                else if (EventQueue.TodoItem.STATUS_DELAYED.equals(st)) s += 18;
                else if (EventQueue.TodoItem.STATUS_INCOMPLETE.equals(st)) s += 14;
                else if (EventQueue.TodoItem.STATUS_PENDING_CONFIRM.equals(st)) s += 10;
                if (sortToday.equals(it.targetKey)) s += 45;
                else {
                    long hoursOld = Math.max(0L, (sortNow - it.updatedAtMs) / 3_600_000L);
                    if (hoursOld <= 24L) s += 34;
                    else if (hoursOld <= 72L) s += 18;
                    else s += 4;
                }
                if (EventQueue.TodoItem.ORIGIN_MANUAL.equals(it.origin)) s += 10;
                return s;
            }

            @Override
            public int compare(EventQueue.TodoItem a, EventQueue.TodoItem b) {
                int diff = score(b) - score(a);
                if (diff != 0) return diff;
                return Long.compare(b.updatedAtMs, a.updatedAtMs);
            }
        });

        final boolean capActive = "active".equals(selectedTodoStatusFilter) && !expandAllActiveTodos;
        final int renderLimit = capActive ? Math.min(FOCUS_TODO_LIMIT, list.size()) : list.size();
        for (int i = 0; i < renderLimit; i++) {
            final EventQueue.TodoItem item = list.get(i);
            final boolean isTerminal = EventQueue.TodoItem.isTerminal(item.status);
            final boolean isDoneCheck = EventQueue.TodoItem.isCompleted(item.status);

            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(11), dp(10), dp(11));
            row.setBackground(UiStyle.rippleRounded(
                    this,
                    isTerminal ? UiStyle.BG_SUBTLE : UiStyle.BG_CARD,
                    UiStyle.BORDER, 1, 14, UiStyle.PRIMARY_RIPPLE));

            // Custom warm-paper circular checkbox (replaces native CheckBox)
            TextView circleCheck = UiStyle.createCircleCheck(this, isDoneCheck, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    boolean nextDone = !isDoneCheck;
                    EventQueue.get(SetupActivity.this).setTodoStatus(
                            item.id,
                            nextDone
                                    ? EventQueue.TodoItem.STATUS_COMPLETED
                                    : EventQueue.TodoItem.STATUS_IN_PROGRESS);
                    refreshStatus();
                    runSyncTodosWithDesktop(true);
                    refreshTodayDigestAsync(nextDone ? "已完成并同步电脑" : "已恢复为进行中并同步");
                }
            });
            LinearLayout.LayoutParams cblp = new LinearLayout.LayoutParams(dp(26), dp(26));
            cblp.setMargins(0, 0, dp(10), 0);
            row.addView(circleCheck, cblp);

            // Clean 3-state swipe gestures (right=done, left=defer/archive)
            final boolean isLaterBucket = !isTerminal && (
                    EventQueue.TodoItem.STATUS_NOT_STARTED.equals(EventQueue.TodoItem.normalizeStatus(item.status))
                            || EventQueue.TodoItem.STATUS_PENDING_CONFIRM.equals(EventQueue.TodoItem.normalizeStatus(item.status)));
            final float swipeThresholdPx = dp(64);
            final float[] touchDown = new float[]{0f, 0f};
            row.setOnTouchListener(new View.OnTouchListener() {
                @Override
                public boolean onTouch(View v, android.view.MotionEvent ev) {
                    int act = ev.getActionMasked();
                    if (act == android.view.MotionEvent.ACTION_DOWN) {
                        touchDown[0] = ev.getRawX();
                        touchDown[1] = ev.getRawY();
                    } else if (act == android.view.MotionEvent.ACTION_UP) {
                        float dx = ev.getRawX() - touchDown[0];
                        float dy = Math.abs(ev.getRawY() - touchDown[1]);
                        if (Math.abs(dx) > swipeThresholdPx && Math.abs(dx) > dy * 1.6f) {
                            if (dx > 0) {
                                EventQueue.get(SetupActivity.this).setTodoStatus(
                                        item.id, EventQueue.TodoItem.STATUS_COMPLETED);
                                refreshStatus();
                                runSyncTodosWithDesktop(true);
                                Toast.makeText(SetupActivity.this, "右滑已完成 ✓", Toast.LENGTH_SHORT).show();
                            } else {
                                String nextSt = isLaterBucket
                                        ? EventQueue.TodoItem.STATUS_CLOSED_UNNECESSARY
                                        : EventQueue.TodoItem.STATUS_NOT_STARTED;
                                EventQueue.get(SetupActivity.this).setTodoStatus(item.id, nextSt);
                                refreshStatus();
                                runSyncTodosWithDesktop(true);
                                Toast.makeText(SetupActivity.this,
                                        isLaterBucket ? "左滑已归档" : "左滑已移至「以后/等待」",
                                        Toast.LENGTH_SHORT).show();
                            }
                            return true;
                        }
                    }
                    return false;
                }
            });

            // Center text column — tap anywhere to edit/manage
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showTodoEditDialog(item, item.scope); }
            });
            TextView titleTv = new TextView(this);
            titleTv.setText(item.title);
            titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.2f);
            titleTv.setTypeface(Typeface.DEFAULT_BOLD);
            titleTv.setTextColor(isTerminal ? UiStyle.TEXT_MUTED : UiStyle.TEXT_PRIMARY);
            if (isTerminal) {
                titleTv.setPaintFlags(titleTv.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG);
            }
            col.addView(titleTv);

            if (!item.note.isEmpty()) {
                TextView noteTv = UiStyle.createSubtleText(this, item.note);
                noteTv.setMaxLines(2);
                noteTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                nlp.setMargins(0, dp(2), 0, 0);
                col.addView(noteTv, nlp);
            }

            String originText = EventQueue.TodoItem.ORIGIN_MANUAL.equals(item.origin)
                    ? "手动"
                    : (EventQueue.TodoItem.ORIGIN_DESKTOP.equals(item.origin) ? "电脑同步" : "日报提炼");
            TextView srcTv = UiStyle.createSubtleText(this, originText + " · " + item.targetKey);
            srcTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            srcTv.setTextColor(UiStyle.TEXT_MUTED);
            LinearLayout.LayoutParams srlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            srlp.setMargins(0, dp(3), 0, 0);
            col.addView(srcTv, srlp);

            row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            // Single clean right-side quick action pill (no 3-button clutter)
            if (!isTerminal) {
                TextView movePill = makeVoiceMiniChip(isLaterBucket ? "↑今天" : "→以后", new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        EventQueue.get(SetupActivity.this).setTodoStatus(
                                item.id,
                                isLaterBucket
                                        ? EventQueue.TodoItem.STATUS_IN_PROGRESS
                                        : EventQueue.TodoItem.STATUS_NOT_STARTED);
                        refreshStatus();
                        runSyncTodosWithDesktop(true);
                    }
                });
                movePill.setTextColor(UiStyle.PRIMARY_TEXT);
                LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                mlp.setMargins(dp(8), 0, 0, 0);
                row.addView(movePill, mlp);
            } else {
                TextView delPill = makeVoiceMiniChip("清除", new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        EventQueue.get(SetupActivity.this).deleteTodoPermanent(item.id);
                        refreshStatus();
                        refreshTodayDigestAsync("已彻底清除待办");
                    }
                });
                delPill.setTextColor(UiStyle.ERR_TEXT);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                dlp.setMargins(dp(8), 0, 0, 0);
                row.addView(delPill, dlp);
            }

            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.setMargins(0, 0, 0, dp(8));
            todoListContainer.addView(row, rlp);
        }

        if ("active".equals(selectedTodoStatusFilter) && list.size() > FOCUS_TODO_LIMIT) {
            int hiddenCnt = list.size() - FOCUS_TODO_LIMIT;
            Button toggleOverflowBtn = UiStyle.createTonalButton(
                    this,
                    expandAllActiveTodos
                            ? ("收起，仅聚焦最相关 " + FOCUS_TODO_LIMIT + " 条")
                            : ("展开其余 " + hiddenCnt + " 条较早待办（共 " + list.size() + " 条）"));
            toggleOverflowBtn.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    expandAllActiveTodos = !expandAllActiveTodos;
                    refreshTodoList();
                }
            });
            LinearLayout.LayoutParams tolp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tolp.setMargins(0, dp(10), 0, dp(2));
            todoListContainer.addView(toggleOverflowBtn, tolp);
        }
    }

    private void renderMobileSuggestionsInbox(final AppConfig cfg) {
        if (todoSuggestionsContainer == null) return;
        todoSuggestionsContainer.removeAllViews();
        String raw = cfg.getCachedDesktopSuggestionsJson();
        if (raw == null || raw.trim().isEmpty() || "[]".equals(raw.trim())) {
            todoSuggestionsContainer.setVisibility(View.GONE);
            return;
        }
        try {
            org.json.JSONArray arr = new org.json.JSONArray(raw);
            java.util.List<org.json.JSONObject> forecasts = new java.util.ArrayList<org.json.JSONObject>();
            java.util.List<org.json.JSONObject> todoSuggs = new java.util.ArrayList<org.json.JSONObject>();
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject o = arr.optJSONObject(i);
                if (o == null || !"pending".equals(o.optString("status", "pending"))) continue;
                String kind = o.optString("kind", "new_todo");
                if ("forecast".equals(kind)) {
                    if (forecasts.size() < 4) forecasts.add(o);
                } else {
                    if (todoSuggs.size() < 3) todoSuggs.add(o);
                }
            }
            if (forecasts.isEmpty() && todoSuggs.isEmpty()) {
                todoSuggestionsContainer.setVisibility(View.GONE);
                return;
            }
            todoSuggestionsContainer.setVisibility(View.VISIBLE);
            todoSuggestionsContainer.setBackground(null);
            todoSuggestionsContainer.setPadding(0, 0, 0, 0);

            // Section 1: Dynamic Knowledge-Based Forecasts ("近期预判 · 提前准备")
            if (!forecasts.isEmpty()) {
                LinearLayout fcBox = new LinearLayout(this);
                fcBox.setOrientation(LinearLayout.VERTICAL);
                fcBox.setBackground(UiStyle.rounded(this, UiStyle.WARN_BG, UiStyle.WARN_BORDER, 1, 12));
                fcBox.setPadding(dp(10), dp(10), dp(10), dp(10));

                LinearLayout fcHdrRow = new LinearLayout(this);
                fcHdrRow.setOrientation(LinearLayout.HORIZONTAL);
                fcHdrRow.setGravity(Gravity.CENTER_VERTICAL);
                android.widget.ImageView fcIcon = new android.widget.ImageView(this);
                fcIcon.setImageDrawable(UiIcons.get(this, "sparkles", 14, UiStyle.WARN_TEXT));
                LinearLayout.LayoutParams filp = new LinearLayout.LayoutParams(dp(16), dp(16));
                filp.setMargins(0, 0, dp(5), 0);
                fcHdrRow.addView(fcIcon, filp);
                TextView fcHdr = new TextView(this);
                fcHdr.setText("近期预判 · 提前准备 (" + forecasts.size() + ")");
                fcHdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                fcHdr.setTypeface(Typeface.DEFAULT_BOLD);
                fcHdr.setTextColor(UiStyle.WARN_TEXT);
                fcHdrRow.addView(fcHdr);
                fcBox.addView(fcHdrRow);

                for (final org.json.JSONObject fObj : forecasts) {
                    final String sId = fObj.optString("id", "");
                    final String sTitle = fObj.optString("title", "").trim();
                    final String sReason = fObj.optString("reason", "").trim();
                    final String sWindow = fObj.optString("timeWindow", "").trim();
                    final String sTag = fObj.optString("signalTag", "趋势预判").trim();
                    final String sConf = fObj.optString("confidence", "").trim();
                    final String sAction = fObj.optString("suggestedAction", "").trim();
                    if (sTitle.isEmpty()) continue;

                    LinearLayout card = new LinearLayout(this);
                    card.setOrientation(LinearLayout.VERTICAL);
                    card.setBackground(UiStyle.rounded(this, 0xFFFFFFFF, UiStyle.WARN_BORDER, 1, 10));
                    card.setPadding(dp(10), dp(8), dp(10), dp(8));
                    LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    clp.setMargins(0, dp(6), 0, 0);

                    LinearLayout pillRow = new LinearLayout(this);
                    pillRow.setOrientation(LinearLayout.HORIZONTAL);
                    pillRow.setGravity(Gravity.CENTER_VERTICAL);
                    TextView tagBadge = UiStyle.createPillBadge(this, sTag.isEmpty() ? "趋势预判" : sTag, UiStyle.WARN_BG, UiStyle.WARN_TEXT);
                    tagBadge.setPadding(dp(6), dp(2), dp(6), dp(2));
                    pillRow.addView(tagBadge);
                    if (!sWindow.isEmpty()) {
                        TextView winBadge = UiStyle.createPillBadge(this, sWindow, UiStyle.BG_SUBTLE, UiStyle.TEXT_SECONDARY);
                        winBadge.setPadding(dp(6), dp(2), dp(6), dp(2));
                        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        wlp.setMargins(dp(5), 0, 0, 0);
                        pillRow.addView(winBadge, wlp);
                    }
                    if ("high".equals(sConf)) {
                        TextView confBadge = UiStyle.createPillBadge(this, "高概率", UiStyle.OK_BG, UiStyle.OK_TEXT);
                        confBadge.setPadding(dp(6), dp(2), dp(6), dp(2));
                        LinearLayout.LayoutParams cflp = new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        cflp.setMargins(dp(5), 0, 0, 0);
                        pillRow.addView(confBadge, cflp);
                    }
                    card.addView(pillRow);

                    TextView tTv = new TextView(this);
                    tTv.setText(sTitle);
                    tTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                    tTv.setTypeface(Typeface.DEFAULT_BOLD);
                    tTv.setTextColor(UiStyle.TEXT_PRIMARY);
                    tTv.setPadding(0, dp(5), 0, 0);
                    card.addView(tTv);

                    if (!sReason.isEmpty()) {
                        TextView rTv = UiStyle.createSubtleText(this, "依据：" + sReason);
                        rTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                        rTv.setPadding(0, dp(3), 0, 0);
                        card.addView(rTv);
                    }
                    if (!sAction.isEmpty()) {
                        TextView aTv = new TextView(this);
                        aTv.setText("建议准备：" + sAction);
                        aTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                        aTv.setTypeface(Typeface.DEFAULT_BOLD);
                        aTv.setTextColor(UiStyle.PRIMARY_TEXT);
                        aTv.setPadding(0, dp(3), 0, 0);
                        card.addView(aTv);
                    }

                    LinearLayout btnRow = new LinearLayout(this);
                    btnRow.setOrientation(LinearLayout.HORIZONTAL);
                    btnRow.setGravity(Gravity.END);
                    LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    blp.setMargins(0, dp(6), 0, 0);

                    Button acceptBtn = UiStyle.createChipButton(this, "✓ 转为待办");
                    acceptBtn.setBackground(UiStyle.rounded(this, UiStyle.ACCENT_PHOTO, 0, 0, 12));
                    acceptBtn.setTextColor(0xFFFFFFFF);
                    acceptBtn.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            markMobileSuggestionHandled(cfg, sId, "accepted");
                            String today = SyncScheduler.todayDay(System.currentTimeMillis());
                            String finalTitle = !sAction.isEmpty() ? sAction : sTitle;
                            String finalNote = "预判（" + (sWindow.isEmpty() ? "近期" : sWindow) + "）：" + sTitle
                                    + (sReason.isEmpty() ? "" : (" · " + sReason));
                            EventQueue q = EventQueue.get(SetupActivity.this);
                            EventQueue.TodoItem created = q.addTodo(
                                    EventQueue.TodoItem.SCOPE_DAILY,
                                    today,
                                    finalTitle,
                                    TodoPlanner.normalizeTitle(finalTitle),
                                    finalNote,
                                    EventQueue.TodoItem.ORIGIN_MANUAL,
                                    today);
                            q.setTodoStatus(created.id, EventQueue.TodoItem.STATUS_IN_PROGRESS);
                            refreshStatus();
                            runSyncTodosWithDesktop(true);
                        }
                    });
                    btnRow.addView(acceptBtn);

                    Button dismissBtn = UiStyle.createChipButton(this, "✕ 忽略");
                    dismissBtn.setTextColor(UiStyle.TEXT_MUTED);
                    dismissBtn.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            markMobileSuggestionHandled(cfg, sId, "rejected");
                            refreshTodoList();
                            runSyncTodosWithDesktop(true);
                        }
                    });
                    LinearLayout.LayoutParams dlp2 = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    dlp2.setMargins(dp(6), 0, 0, 0);
                    btnRow.addView(dismissBtn, dlp2);

                    card.addView(btnRow, blp);
                    fcBox.addView(card, clp);
                }

                LinearLayout.LayoutParams fblp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                fblp.setMargins(0, 0, 0, todoSuggs.isEmpty() ? 0 : dp(8));
                todoSuggestionsContainer.addView(fcBox, fblp);
            }

            // Section 2: Confirmed-Type AI Todo Suggestions ("AI 先想一步 · 待办建议")
            if (!todoSuggs.isEmpty()) {
                LinearLayout sgBox = new LinearLayout(this);
                sgBox.setOrientation(LinearLayout.VERTICAL);
                sgBox.setBackground(UiStyle.rounded(this, UiStyle.PRIMARY_SOFT, UiStyle.BORDER, 1, 12));
                sgBox.setPadding(dp(10), dp(10), dp(10), dp(10));

                TextView hdr = new TextView(this);
                hdr.setText("AI 先想一步 · 待办建议 (" + todoSuggs.size() + ")");
                hdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                hdr.setTypeface(Typeface.DEFAULT_BOLD);
                hdr.setTextColor(UiStyle.PRIMARY_TEXT);
                sgBox.addView(hdr);

                for (final org.json.JSONObject sObj : todoSuggs) {
                    final String sId = sObj.optString("id", "");
                    final String sTitle = sObj.optString("title", "").trim();
                    final String sReason = sObj.optString("reason", "").trim();
                    final String sKind = sObj.optString("kind", "new_todo");
                    if (sTitle.isEmpty()) continue;

                    LinearLayout card = new LinearLayout(this);
                    card.setOrientation(LinearLayout.VERTICAL);
                    card.setBackground(UiStyle.rounded(this, 0xFFFFFFFF, UiStyle.BORDER, 1, 10));
                    card.setPadding(dp(10), dp(8), dp(10), dp(8));
                    LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    clp.setMargins(0, dp(6), 0, 0);

                    TextView tTv = new TextView(this);
                    tTv.setText(("complete_existing".equals(sKind) ? "[似乎已完成] " : "") + sTitle);
                    tTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
                    tTv.setTypeface(Typeface.DEFAULT_BOLD);
                    tTv.setTextColor(UiStyle.TEXT_PRIMARY);
                    card.addView(tTv);

                    if (!sReason.isEmpty()) {
                        TextView rTv = UiStyle.createSubtleText(this, sReason);
                        rTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                        card.addView(rTv);
                    }

                    LinearLayout btnRow = new LinearLayout(this);
                    btnRow.setOrientation(LinearLayout.HORIZONTAL);
                    btnRow.setGravity(Gravity.END);
                    LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    blp.setMargins(0, dp(6), 0, 0);

                    Button acceptBtn = UiStyle.createChipButton(this, "complete_existing".equals(sKind) ? "✓ 确认完成" : "✓ 收下");
                    acceptBtn.setBackground(UiStyle.rounded(this, UiStyle.PRIMARY, 0, 0, 12));
                    acceptBtn.setTextColor(0xFFFFFFFF);
                    acceptBtn.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            markMobileSuggestionHandled(cfg, sId, "accepted");
                            String today = SyncScheduler.todayDay(System.currentTimeMillis());
                            EventQueue q = EventQueue.get(SetupActivity.this);
                            EventQueue.TodoItem created = q.addTodo(
                                    EventQueue.TodoItem.SCOPE_DAILY,
                                    today,
                                    sTitle,
                                    TodoPlanner.normalizeTitle(sTitle),
                                    sReason.isEmpty() ? "采纳自 AI 建议箱" : sReason,
                                    EventQueue.TodoItem.ORIGIN_MANUAL,
                                    today);
                            q.setTodoStatus(created.id, "complete_existing".equals(sKind)
                                    ? EventQueue.TodoItem.STATUS_COMPLETED
                                    : EventQueue.TodoItem.STATUS_IN_PROGRESS);
                            refreshStatus();
                            runSyncTodosWithDesktop(true);
                        }
                    });
                    btnRow.addView(acceptBtn);

                    Button dismissBtn = UiStyle.createChipButton(this, "✕ 不需要");
                    dismissBtn.setTextColor(UiStyle.TEXT_MUTED);
                    dismissBtn.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            markMobileSuggestionHandled(cfg, sId, "rejected");
                            refreshTodoList();
                            runSyncTodosWithDesktop(true);
                        }
                    });
                    LinearLayout.LayoutParams dlp2 = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    dlp2.setMargins(dp(6), 0, 0, 0);
                    btnRow.addView(dismissBtn, dlp2);

                    card.addView(btnRow, blp);
                    sgBox.addView(card, clp);
                }

                todoSuggestionsContainer.addView(sgBox, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
        } catch (Exception ignored) {
            todoSuggestionsContainer.setVisibility(View.GONE);
        }
    }

    private void markMobileSuggestionHandled(AppConfig cfg, String suggestionId, String nextStatus) {
        try {
            org.json.JSONArray arr = new org.json.JSONArray(cfg.getCachedDesktopSuggestionsJson());
            String matchedTitle = "";
            String matchedAction = "";
            for (int i = 0; i < arr.length(); i++) {
                org.json.JSONObject o = arr.optJSONObject(i);
                if (o != null && suggestionId.equals(o.optString("id", ""))) {
                    o.put("status", nextStatus);
                    matchedTitle = o.optString("title", "");
                    matchedAction = o.optString("suggestedAction", "");
                }
            }
            cfg.setCachedDesktopSuggestionsJson(arr.toString());
            cfg.recordHandledDesktopSuggestion(suggestionId, nextStatus, matchedTitle, matchedAction);
        } catch (Exception ignored) {
        }
    }

    private void showSearchHitDetailDialog(final String title, final String subtitle, final String fullText, final String queryStr) {
        LinearLayout card = UiStyle.createDialogCard(this, title, subtitle);
        ScrollView sv = new ScrollView(this);
        TextView bodyTv = new TextView(this);
        bodyTv.setText(MarkdownFormatter.renderMarkdown(fullText, false, 0, queryStr));
        bodyTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        bodyTv.setTextColor(UiStyle.TEXT_PRIMARY);
        bodyTv.setLineSpacing(dp(4), 1f);
        bodyTv.setTextIsSelectable(true);
        bodyTv.setPadding(dp(2), dp(2), dp(2), dp(4));
        sv.addView(bodyTv);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(340));
        slp.setMargins(0, 0, 0, dp(12));
        card.addView(sv, slp);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button copyBtn = UiStyle.createSecondaryButton(this, "复制内容");
        Button closeBtn = UiStyle.createPrimaryButton(this, "关闭");
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bl.setMargins(0, 0, dp(6), 0);
        LinearLayout.LayoutParams br = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        br.setMargins(dp(6), 0, 0, 0);
        row.addView(copyBtn, bl);
        row.addView(closeBtn, br);
        card.addView(row);

        final AlertDialog dlg = UiStyle.showCardDialog(this, card);
        copyBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(android.content.ClipData.newPlainText(title, fullText));
                    Toast.makeText(SetupActivity.this, "已复制到剪贴板", Toast.LENGTH_SHORT).show();
                }
            }
        });
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
    }

    private void renderCrossDaySearchHits(EventQueue queue, String today, final SearchScorer.Query parsedQuery) {
        if (homeCrossSearchBox == null) return;
        homeCrossSearchBox.removeAllViews();
        if (parsedQuery == null || parsedQuery.isEmpty()) {
            homeCrossSearchBox.setVisibility(View.GONE);
            return;
        }
        homeCrossSearchBox.setVisibility(View.VISIBLE);

        List<Object[]> hits = new ArrayList<Object[]>();
        List<ArkMindSyncBridge.WikiFeedHit> wikiHits = ArkMindSyncBridge.searchCachedWikiFeed(this, parsedQuery.raw);
        for (int i = 0; i < wikiHits.size() && i < 6; i++) {
            ArkMindSyncBridge.WikiFeedHit w = wikiHits.get(i);
            int s = SearchScorer.score(parsedQuery, w.title, w.relPath, w.excerpt);
            hits.add(new Object[]{Integer.valueOf(s + 10), "Wiki", Integer.valueOf(UiStyle.PRIMARY), w.title, w.relPath, w.excerpt, w.excerpt});
        }
        try {
            List<String> days = SyncScheduler.recentPastDays(today, 7);
            if (!days.isEmpty()) {
                List<EventQueue.ExportRecord> exports = queue.exportsInRange(days.get(0), today);
                for (int i = exports.size() - 1; i >= 0; i--) {
                    EventQueue.ExportRecord rec = exports.get(i);
                    if (rec.markdown == null || rec.markdown.trim().isEmpty()) continue;
                    int s = SearchScorer.score(parsedQuery, rec.day + " 日志", rec.day, rec.markdown);
                    if (s > 0) {
                        String shortDay = rec.day.length() >= 10 ? rec.day.substring(5) : rec.day;
                        String snip = SearchScorer.buildSnippet(parsedQuery, rec.markdown, 110);
                        hits.add(new Object[]{Integer.valueOf(s), shortDay + " 日志", Integer.valueOf(UiStyle.ACCENT_PHOTO), rec.day + " 每日日志", "本地日报归档", snip, rec.markdown});
                    }
                }
            }
        } catch (Exception ignored) {
        }
        try {
            long cutoff = System.currentTimeMillis() - 60L * 24L * 3600L * 1000L;
            List<EventQueue.TodoItem> todos = queue.listAllTodosForSync(cutoff);
            for (EventQueue.TodoItem td : todos) {
                int s = SearchScorer.score(parsedQuery, td.title, td.targetKey, td.note);
                if (s > 0) {
                    String snip = td.note != null && !td.note.trim().isEmpty()
                            ? SearchScorer.buildSnippet(parsedQuery, td.note, 90)
                            : ("日期：" + td.targetKey);
                    hits.add(new Object[]{Integer.valueOf(s), "待办", Integer.valueOf(UiStyle.ACCENT_TODO), td.title, td.targetKey, snip, td.title + (td.note.isEmpty() ? "" : ("\n\n" + td.note))});
                }
            }
        } catch (Exception ignored) {
        }

        java.util.Collections.sort(hits, new java.util.Comparator<Object[]>() {
            @Override
            public int compare(Object[] a, Object[] b) {
                return Integer.compare(((Integer) b[0]).intValue(), ((Integer) a[0]).intValue());
            }
        });

        if (!hits.isEmpty()) {
            TextView hdr = UiStyle.createSubtleText(this, "跨天日志、待办与 Wiki 命中 " + hits.size() + " 条");
            hdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            hdr.setPadding(dp(2), 0, 0, dp(6));
            homeCrossSearchBox.addView(hdr);

            int showMax = Math.min(hits.size(), 5);
            for (int i = 0; i < showMax; i++) {
                final Object[] h = hits.get(i);
                final String badge = (String) h[1];
                final int color = ((Integer) h[2]).intValue();
                final String title = (String) h[3];
                final String sub = (String) h[4];
                final String snip = (String) h[5];
                final String full = (String) h[6];

                LinearLayout rowCard = new LinearLayout(this);
                rowCard.setOrientation(LinearLayout.VERTICAL);
                rowCard.setBackground(UiStyle.rippleRounded(this, UiStyle.BG_PAGE, UiStyle.BORDER, 1, 10, UiStyle.PRIMARY_RIPPLE));
                rowCard.setPadding(dp(10), dp(8), dp(10), dp(8));
                rowCard.setClickable(true);
                rowCard.setFocusable(true);
                rowCard.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        showSearchHitDetailDialog(title, badge + (sub.isEmpty() ? "" : (" · " + sub)), full, parsedQuery.raw);
                    }
                });

                LinearLayout top = new LinearLayout(this);
                top.setOrientation(LinearLayout.HORIZONTAL);
                top.setGravity(Gravity.CENTER_VERTICAL);
                TextView badgeTv = UiStyle.createPillBadge(this, badge, 0xFFFFFFFF, color);
                badgeTv.setPadding(dp(6), dp(2), dp(6), dp(2));
                LinearLayout.LayoutParams btlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                btlp.setMargins(0, 0, dp(6), 0);
                top.addView(badgeTv, btlp);

                TextView tTv = new TextView(this);
                tTv.setText(MarkdownFormatter.highlightText(title, parsedQuery.raw));
                tTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
                tTv.setTypeface(Typeface.DEFAULT_BOLD);
                tTv.setTextColor(UiStyle.TEXT_PRIMARY);
                tTv.setMaxLines(1);
                tTv.setEllipsize(TextUtils.TruncateAt.END);
                top.addView(tTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                rowCard.addView(top);

                if (snip != null && !snip.isEmpty()) {
                    TextView sTv = new TextView(this);
                    sTv.setText(MarkdownFormatter.highlightText(snip, parsedQuery.raw));
                    sTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                    sTv.setTextColor(UiStyle.TEXT_SECONDARY);
                    sTv.setMaxLines(2);
                    sTv.setEllipsize(TextUtils.TruncateAt.END);
                    sTv.setPadding(0, dp(3), 0, 0);
                    rowCard.addView(sTv);
                }
                LinearLayout.LayoutParams rclp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rclp.setMargins(0, 0, 0, dp(6));
                homeCrossSearchBox.addView(rowCard, rclp);
            }
        }

        Button liveBtn = UiStyle.createTonalButton(this, "实时查电脑全库「" + parsedQuery.raw + "」/ AI 回答 →");
        liveBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showArkMindKnowledgeFeedDialog(parsedQuery.raw, true);
            }
        });
        LinearLayout.LayoutParams lblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lblp.setMargins(0, dp(2), 0, 0);
        homeCrossSearchBox.addView(liveBtn, lblp);
    }

    private void runHomeInlineKnowledgeQa(final String question) {
        if (homeInlineQaBox == null) return;
        final String q = question == null ? "" : question.trim();
        if (q.isEmpty()) return;

        homeInlineQaBox.removeAllViews();
        homeInlineQaBox.setVisibility(View.VISIBLE);

        LinearLayout loadingBox = new LinearLayout(this);
        loadingBox.setOrientation(LinearLayout.VERTICAL);
        loadingBox.setBackground(UiStyle.rounded(this, UiStyle.PRIMARY_SOFT, UiStyle.PRIMARY_BORDER, 1, 14));
        loadingBox.setPadding(dp(12), dp(10), dp(12), dp(10));
        loadingBox.addView(UiStyle.createSubtleText(this, "正在检索知识库并生成回答…"));
        homeInlineQaBox.addView(loadingBox);

        new Thread(new Runnable() {
            @Override
            public void run() {
                ArkMindSyncBridge.QaResult res = null;
                String err = null;
                try {
                    res = ArkMindSyncBridge.askKnowledgeBaseLive(SetupActivity.this, q);
                } catch (Exception ex) {
                    err = ex.getMessage() != null ? ex.getMessage() : "知识库问答失败";
                }
                final ArkMindSyncBridge.QaResult finalRes = res;
                final String finalErr = err;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed() || homeInlineQaBox == null) return;
                        homeInlineQaBox.removeAllViews();
                        homeInlineQaBox.setVisibility(View.VISIBLE);

                        LinearLayout box = new LinearLayout(SetupActivity.this);
                        box.setOrientation(LinearLayout.VERTICAL);
                        box.setPadding(dp(12), dp(11), dp(12), dp(11));

                        if (finalErr != null || finalRes == null) {
                            box.setBackground(UiStyle.rounded(
                                    SetupActivity.this, UiStyle.ERR_BG, UiStyle.ERR_BORDER, 1, 14));
                            TextView errTv = new TextView(SetupActivity.this);
                            errTv.setText(finalErr != null ? finalErr : "未能获取知识库回答");
                            errTv.setTextColor(UiStyle.ERR_TEXT);
                            errTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
                            box.addView(errTv);
                            homeInlineQaBox.addView(box);
                            return;
                        }

                        box.setBackground(UiStyle.rounded(
                                SetupActivity.this, UiStyle.BG_SUBTLE, UiStyle.PRIMARY_BORDER, 1, 14));

                        LinearLayout hdr = new LinearLayout(SetupActivity.this);
                        hdr.setOrientation(LinearLayout.HORIZONTAL);
                        hdr.setGravity(Gravity.CENTER_VERTICAL);
                        String ch = (finalRes.search != null && finalRes.search.isLiveDesktop)
                                ? "知识库直连回答" : "本地知识库回答";
                        TextView badge = UiStyle.createPillBadge(
                                SetupActivity.this, ch, UiStyle.PRIMARY_SOFT, UiStyle.PRIMARY_TEXT);
                        hdr.addView(badge);
                        View spacer = new View(SetupActivity.this);
                        hdr.addView(spacer, new LinearLayout.LayoutParams(0, dp(1), 1f));
                        TextView closeBtn = UiStyle.createPillBadge(
                                SetupActivity.this, "收起", UiStyle.BG_CARD, UiStyle.TEXT_MUTED);
                        closeBtn.setOnClickListener(new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                homeInlineQaBox.setVisibility(View.GONE);
                                homeInlineQaBox.removeAllViews();
                            }
                        });
                        hdr.addView(closeBtn);
                        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                        hlp.bottomMargin = dp(8);
                        box.addView(hdr, hlp);

                        TextView ansTv = new TextView(SetupActivity.this);
                        ansTv.setText(MarkdownFormatter.renderMarkdown(
                                finalRes.answer == null ? "" : finalRes.answer.trim(), false, 0, ""));
                        ansTv.setTextColor(UiStyle.TEXT_PRIMARY);
                        ansTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                        ansTv.setLineSpacing(dp(3), 1f);
                        ansTv.setTextIsSelectable(true);
                        box.addView(ansTv);

                        if (finalRes.search != null && finalRes.search.hits != null
                                && !finalRes.search.hits.isEmpty()) {
                            StringBuilder srcSb = new StringBuilder("参考来源：");
                            int added = 0;
                            for (int i = 0; i < finalRes.search.hits.size() && added < 4; i++) {
                                ArkMindSyncBridge.LiveSearchHit h = finalRes.search.hits.get(i);
                                if (h == null || h.title == null || h.title.trim().isEmpty()) continue;
                                if (added > 0) srcSb.append(" · ");
                                srcSb.append(h.title.trim());
                                added++;
                            }
                            if (added > 0) {
                                TextView srcTv = UiStyle.createSubtleText(SetupActivity.this, srcSb.toString());
                                srcTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                                slp.topMargin = dp(8);
                                box.addView(srcTv, slp);
                            }
                        }

                        homeInlineQaBox.addView(box);
                    }
                });
            }
        }, "ArkMindHomeInlineQa").start();
    }

    private void refreshHomeDigestAndFeed() {
        EventQueue queue = EventQueue.get(this);
        String today = SyncScheduler.todayDay(System.currentTimeMillis());
        SearchScorer.Query parsedQuery = SearchScorer.parse(homeSearchQuery);
        boolean searching = !parsedQuery.isEmpty();

        renderCrossDaySearchHits(queue, today, parsedQuery);

        // 1. Render Today Summary & Log (clean native Markdown rendering + collapsible + searchable)
        if (homeDigestText != null) {
            EventQueue.ExportRecord rec = queue.latestExport();
            String md = (rec != null && rec.markdown != null) ? rec.markdown.trim() : "";
            if (md.isEmpty()) {
                homeDigestText.setText("暂无已生成的今日总结，将按自动同步计划自动提炼，也可点击概览右侧「同步」立即生成。");
                homeDigestText.setTextColor(UiStyle.TEXT_SECONDARY);
                if (homeDigestTogglePill != null) homeDigestTogglePill.setVisibility(View.GONE);
            } else {
                homeDigestText.setTextColor(UiStyle.TEXT_PRIMARY);
                if (searching) {
                    int[] hitCount = new int[1];
                    CharSequence renderedMatches = MarkdownFormatter.renderSearchMatches(md, parsedQuery, 12, hitCount);
                    if (hitCount[0] == 0) {
                        homeDigestText.setText("今日总结中未匹配到「" + homeSearchQuery + "」");
                        homeDigestText.setTextColor(UiStyle.TEXT_SECONDARY);
                    } else {
                        homeDigestText.setText(renderedMatches);
                    }
                    if (homeDigestTogglePill != null) {
                        homeDigestTogglePill.setVisibility(View.VISIBLE);
                        homeDigestTogglePill.setText("命中 " + hitCount[0] + " 处");
                    }
                } else {
                    if (homeDigestTogglePill != null) {
                        homeDigestTogglePill.setVisibility(View.VISIBLE);
                        homeDigestTogglePill.setText(homeDigestExpanded ? "收起 ▴" : "展开全文 ▾");
                    }
                    homeDigestText.setText(MarkdownFormatter.renderMarkdown(md, !homeDigestExpanded, 6, null));
                }
            }
        }

        // 2. Render Today Collected Details (Messages + Voice, scored + highlighted)
        if (feedContainer == null) return;
        feedContainer.removeAllViews();

        List<DigestFormatter.Item> allMsg = queue.recentEventsForDay(today, SourceCatalog.ALL_SOURCES, 120);
        List<VoiceStore.Segment> allVoice = VoiceStore.loadSegments(this, today);

        List<String[]> unified = new ArrayList<String[]>();
        int notifMatchCount = 0;
        int voiceMatchCount = 0;
        final java.util.Map<String, VoiceStore.Segment> voiceById = new java.util.HashMap<String, VoiceStore.Segment>();
        for (DigestFormatter.Item it : allMsg) {
            boolean grp = !"out".equals(it.direction) && !it.sender.isEmpty() && !it.sender.equals(it.title);
            String who = (grp ? (it.title + " · ") : "") + DigestFormatter.formatAttribution(it, grp);
            String body = it.body == null ? "" : it.body.trim();
            String srcLbl = SourceCatalog.labelOf(it.source);
            int relScore = searching ? SearchScorer.score(parsedQuery, who, srcLbl, body) : 1;
            if (searching && relScore <= 0) {
                continue;
            }
            notifMatchCount++;
            if ("voice".equals(homeFeedFilter)) continue;
            unified.add(new String[]{
                    String.valueOf(it.ts),
                    srcLbl,
                    String.valueOf(SourceCatalog.colorOf(it.source)),
                    who,
                    body,
                    "notif",
                    "",
                    String.valueOf(relScore),
                    "",
                    ""
            });
        }
        for (VoiceStore.Segment seg : allVoice) {
            if (seg.text == null || seg.text.trim().isEmpty()) continue;
            voiceById.put(seg.id, seg);
            String spk = seg.speaker == null ? "" : seg.speaker.trim();
            boolean isMedia = seg.mediaPlayback || "媒体".equals(spk);
            boolean hasPerson = !spk.isEmpty() && !"媒体".equals(spk);
            String who;
            if (hasPerson && isMedia) {
                who = spk + " · 媒体";
            } else if (hasPerson) {
                who = spk;
            } else if (isMedia) {
                who = "媒体";
            } else {
                who = "未识别人声";
            }
            String badgeLbl = isMedia ? "媒体" : (hasPerson ? "声纹" : "语音");
            int accentColor = isMedia
                    ? UiStyle.ACCENT_VITAL
                    : (hasPerson && !"我".equals(spk) ? UiStyle.OK_TEXT : UiStyle.PRIMARY);
            int relScore = searching ? SearchScorer.score(parsedQuery, who, badgeLbl + " 语音", seg.text) : 1;
            if (searching && relScore <= 0) {
                continue;
            }
            voiceMatchCount++;
            if ("notif".equals(homeFeedFilter)) continue;
            unified.add(new String[]{
                    String.valueOf(seg.timestampMs),
                    badgeLbl,
                    String.valueOf(accentColor),
                    who,
                    seg.text.trim(),
                    "voice",
                    seg.pinned ? "1" : "",
                    String.valueOf(relScore),
                    isMedia ? "1" : "",
                    seg.id
            });
        }
        TextView allBtn = homeFeedFilterBtns.get("all");
        TextView notifBtn = homeFeedFilterBtns.get("notif");
        TextView voiceBtn = homeFeedFilterBtns.get("voice");
        if (allBtn != null) allBtn.setText("全部 " + (notifMatchCount + voiceMatchCount));
        if (notifBtn != null) notifBtn.setText("通知 " + notifMatchCount);
        if (voiceBtn != null) voiceBtn.setText("语音 " + voiceMatchCount);

        final boolean sortByScore = searching;
        java.util.Collections.sort(unified, new java.util.Comparator<String[]>() {
            @Override public int compare(String[] a, String[] b) {
                if (sortByScore) {
                    int cmp = Integer.compare(Integer.parseInt(b[7]), Integer.parseInt(a[7]));
                    if (cmp != 0) return cmp;
                }
                return Long.compare(Long.parseLong(b[0]), Long.parseLong(a[0]));
            }
        });

        int total = unified.size();
        boolean showFeedBody = homeFeedExpanded || searching;
        if (homeFeedTogglePill != null) {
            if (searching) {
                homeFeedTogglePill.setText("匹配 " + total + " 条");
            } else if (homeFeedExpanded) {
                homeFeedTogglePill.setText("收起 ▴");
            } else {
                homeFeedTogglePill.setText("展开 (" + total + ") ▾");
            }
        }
        if (homeFeedFilterRow != null) {
            homeFeedFilterRow.setVisibility(showFeedBody ? View.VISIBLE : View.GONE);
        }
        feedContainer.setVisibility(showFeedBody ? View.VISIBLE : View.GONE);
        if (!showFeedBody) {
            return;
        }

        if (total == 0) {
            feedContainer.addView(UiStyle.createEmptyState(
                    this,
                    searching ? "未找到匹配的今日记录" : "暂无该类今日记录",
                    searching ? "换个关键词试试，或清空搜索框查看今日全部内容"
                              : "开启全天收音或通知监听后，今日的消息与语音转写将实时汇总在此"));
            return;
        }

        int limit = Math.min(total, 50);
        SimpleDateFormat hhmm = new SimpleDateFormat("HH:mm", Locale.CHINA);
        for (int i = 0; i < limit; i++) {
            String[] item = unified.get(i);
            long ts = Long.parseLong(item[0]);
            String badgeLbl = item[1];
            int accentColor = Integer.parseInt(item[2]);
            String who = item[3];
            String body = item[4];
            boolean isVoice = "voice".equals(item[5]);
            boolean isPinned = "1".equals(item[6]);
            boolean isMedia = item.length > 8 && "1".equals(item[8]);
            final String segIdForItem = item.length > 9 ? item[9] : "";

            // Warm editorial sub-card with left color accent bar
            LinearLayout cardWrap = new LinearLayout(this);
            cardWrap.setOrientation(LinearLayout.HORIZONTAL);
            int cardBg = isMedia ? 0xFFEDF8FA : (isVoice ? 0xFFF5F6FC : 0xFFFBF9F5);
            int cardBorder = isMedia ? 0xFFCBEBF0 : (isVoice ? 0xFFDCE0F4 : UiStyle.BORDER);
            cardWrap.setBackground(UiStyle.rippleRounded(this, cardBg, cardBorder, 1, 12, UiStyle.PRIMARY_RIPPLE));
            cardWrap.setClickable(true);
            cardWrap.setFocusable(true);
            if (isVoice && !segIdForItem.isEmpty()) {
                final String dayForAssign = today;
                cardWrap.setOnLongClickListener(new View.OnLongClickListener() {
                    @Override
                    public boolean onLongClick(View v) {
                        VoiceStore.Segment segObj = voiceById.get(segIdForItem);
                        if (segObj != null) {
                            showAssignSpeakerDialog(dayForAssign, segObj);
                            return true;
                        }
                        return false;
                    }
                });
            }
            LinearLayout.LayoutParams cwlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cwlp.setMargins(0, 0, 0, (i < limit - 1) ? dp(8) : 0);

            View stripe = new View(this);
            stripe.setBackground(UiStyle.rounded(this, accentColor, 0, 0, 4));
            LinearLayout.LayoutParams stlp = new LinearLayout.LayoutParams(dp(3), ViewGroup.LayoutParams.MATCH_PARENT);
            stlp.setMargins(dp(8), dp(10), 0, dp(10));
            cardWrap.addView(stripe, stlp);

            LinearLayout contentCol = new LinearLayout(this);
            contentCol.setOrientation(LinearLayout.VERTICAL);
            contentCol.setPadding(dp(10), dp(10), dp(12), dp(10));

            LinearLayout top = new LinearLayout(this);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);

            android.widget.ImageView iconIv = new android.widget.ImageView(this);
            String iconName = isMedia ? "media" : (isVoice ? "mic" : "bell");
            int iconBg = isMedia ? UiStyle.ACCENT_VITAL_BG : (isVoice ? UiStyle.PRIMARY_SOFT : 0xFFFFFFFF);
            iconIv.setImageDrawable(UiIcons.get(this, iconName, 13, accentColor));
            iconIv.setScaleType(android.widget.ImageView.ScaleType.CENTER);
            iconIv.setBackground(UiStyle.rounded(this, iconBg, cardBorder, 1, 12));
            LinearLayout.LayoutParams iclp = new LinearLayout.LayoutParams(dp(22), dp(22));
            iclp.setMargins(0, 0, dp(7), 0);
            top.addView(iconIv, iclp);

            TextView whoTv = new TextView(this);
            whoTv.setText(searching ? MarkdownFormatter.highlightText(who, homeSearchQuery) : who);
            whoTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            whoTv.setTypeface(Typeface.DEFAULT_BOLD);
            whoTv.setTextColor(UiStyle.TEXT_PRIMARY);
            whoTv.setMaxLines(1);
            whoTv.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            wlp.setMargins(0, 0, dp(6), 0);
            top.addView(whoTv, wlp);

            if (isPinned) {
                TextView pinBadge = UiStyle.createPillBadge(this, "重点", UiStyle.ACCENT_PHOTO_BG, UiStyle.ACCENT_PHOTO);
                pinBadge.setPadding(dp(6), dp(2), dp(6), dp(2));
                LinearLayout.LayoutParams pblp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                pblp.setMargins(0, 0, dp(5), 0);
                top.addView(pinBadge, pblp);
            }

            TextView tag = UiStyle.createPillBadge(this, badgeLbl, 0xFFFFFFFF, accentColor);
            tag.setPadding(dp(7), dp(2), dp(7), dp(2));
            LinearLayout.LayoutParams tglp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tglp.setMargins(0, 0, dp(6), 0);
            top.addView(tag, tglp);

            TextView timeTv = UiStyle.createSubtleText(this, hhmm.format(new Date(ts)));
            timeTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            top.addView(timeTv);
            contentCol.addView(top);

            final TextView bodyTv = new TextView(this);
            bodyTv.setText(searching ? MarkdownFormatter.highlightText(body, homeSearchQuery) : body);
            bodyTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            bodyTv.setTextColor(UiStyle.TEXT_PRIMARY);
            bodyTv.setLineSpacing(dp(3), 1f);
            final int collapsedLines = (homeFeedExpanded || searching) ? 5 : 3;
            bodyTv.setMaxLines(collapsedLines);
            bodyTv.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.setMargins(0, dp(6), 0, 0);
            contentCol.addView(bodyTv, blp);

            cardWrap.setOnClickListener(new View.OnClickListener() {
                private boolean itemExpanded = false;
                @Override
                public void onClick(View v) {
                    v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                    itemExpanded = !itemExpanded;
                    bodyTv.setMaxLines(itemExpanded ? 40 : collapsedLines);
                }
            });

            cardWrap.addView(contentCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            feedContainer.addView(cardWrap, cwlp);
        }
    }

    private void refreshStatus() {
        AppConfig cfg = AppConfig.get(this);
        EventQueue queue = EventQueue.get(this);
        long now = System.currentTimeMillis();
        String today = SyncScheduler.todayDay(now);
        String yesterday = SyncScheduler.yesterdayDay(now);
        boolean perm = WeixinListener.enabled(this);
        boolean connected = perm && WeixinListener.isConnected();
        long lastNotifTs = Math.max(WeixinListener.getLastNotificationAtMs(), queue.latestSeenPackageTs());
        String lastSeenNote = lastNotifTs > 0L
                ? ("\n最近捕捉系统通知：" + new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date(lastNotifTs)))
                : "\n最近尚未捕捉到系统通知";

        updateVisionRelayCardUi();
        // Header badge & banners
        if (connected) {
            headerPermBadge.setText("● 监听运行中");
            headerPermBadge.setBackground(UiStyle.rounded(this, UiStyle.OK_BG, 0, 0, 20));
            headerPermBadge.setTextColor(UiStyle.OK_TEXT);
            permBanner.setVisibility(View.GONE);
            if (reconnectBanner != null) reconnectBanner.setVisibility(View.GONE);
            settingsPermState.setText("通知使用权：已授权 · 监听已连接" + lastSeenNote);
            settingsPermState.setTextColor(UiStyle.OK_TEXT);
        } else if (perm) {
            headerPermBadge.setText("● 监听未连接");
            headerPermBadge.setBackground(UiStyle.rounded(this, UiStyle.ERR_BG, 0, 0, 20));
            headerPermBadge.setTextColor(UiStyle.ERR_TEXT);
            permBanner.setVisibility(View.GONE);
            if (reconnectBanner != null) reconnectBanner.setVisibility(View.VISIBLE);
            settingsPermState.setText("通知使用权：已授权，但监听服务未连接" + lastSeenNote);
            settingsPermState.setTextColor(UiStyle.ERR_TEXT);
        } else {
            headerPermBadge.setText("● 未授权通知");
            headerPermBadge.setBackground(UiStyle.rounded(this, UiStyle.WARN_BG, 0, 0, 20));
            headerPermBadge.setTextColor(UiStyle.WARN_TEXT);
            permBanner.setVisibility(View.VISIBLE);
            if (reconnectBanner != null) reconnectBanner.setVisibility(View.GONE);
            settingsPermState.setText("通知使用权：未开启");
            settingsPermState.setTextColor(UiStyle.WARN_TEXT);
        }
        v1MigrationBanner.setVisibility(cfg.isV1MigratedNotice() ? View.VISIBLE : View.GONE);

        String err = cfg.getLastError();
        if (err.isEmpty()) {
            errorBanner.setVisibility(View.GONE);
        } else {
            errorBanner.setVisibility(View.VISIBLE);
            errorBannerText.setText("最近失败：" + err);
        }

        // Metrics & source switches
        overviewSubtitle.setText(DigestFormatter.dayWithWeekday(today));
        List<String> enabledSrcs = cfg.getEnabledSources();
        int todayTotalEvents = 0;
        for (String src : SourceCatalog.ALL_SOURCES) {
            int cToday = queue.countBySourceForDay(today, src);
            int cYest = queue.countBySourceForDay(yesterday, src);
            if (enabledSrcs.contains(src)) {
                todayTotalEvents += cToday;
            }
            TextView sc = sourceCounts.get(src);
            if (sc != null) sc.setText("今日 " + cToday + " 条 · 昨日 " + cYest + " 条");
        }
        for (String pkg : cfg.getMonitoredAppsMap().keySet()) {
            todayTotalEvents += queue.countBySourceForDay(today, SourceCatalog.appSourceId(pkg));
        }
        renderMonitoredAppsOnHome();
                if (healthSourceCountTv != null) {
            int hToday = queue.countHealthNotifRecordsForDay(today);
            int hYest = queue.countHealthNotifRecordsForDay(yesterday);
            healthSourceCountTv.setText("今日 " + hToday + " 条 · 昨日 " + hYest + " 条");
        }
        if (healthSourceSwitch != null && healthSourceSwitch.isChecked() != cfg.isHealthNotifEnabled()) {
            healthSourceSwitch.setChecked(cfg.isHealthNotifEnabled());
        }

        int todayPhotos = queue.countPhotoNotesForDay(today);
        int todayMeals = queue.countMealsForDay(today);
        int todayTodoAll = queue.countTodosForDay(today, null);
        int todayTodoDone = queue.countTodosForDay(today, EventQueue.TodoItem.STATUS_DONE);

        todayMsgMetricVal.setText(String.valueOf(todayTotalEvents));
        todayPhotoMetricVal.setText(String.valueOf(todayPhotos));
        todayMealMetricVal.setText(String.valueOf(todayMeals));
        todayTodoMetricVal.setText(todayTodoDone + "/" + todayTodoAll);

        String shortEngine = (cfg.isLlmEnabled() && cfg.hasLlmCredentials()) ? "AI 总结" : "本地规则";
        String syncMode = cfg.getSyncMode();
        String shortSched;
        if (SyncScheduler.MODE_OFF.equals(syncMode)) {
            shortSched = "仅手动";
        } else if (SyncScheduler.MODE_INTERVAL.equals(syncMode)) {
            shortSched = "每 " + cfg.getIntervalMinutes() + " 分";
        } else {
            shortSched = "每日 " + SyncScheduler.formatClock(cfg.getDailyHour(), cfg.getDailyMinute());
        }
        EventQueue.DailyContext todayCtx = queue.getDailyContext(today);
        if (weatherCachePreviewText != null) {
            if (todayCtx != null && todayCtx.hasWeather()) {
                weatherCachePreviewText.setText("今日实况：" + todayCtx.weatherSummary);
                weatherCachePreviewText.setTextColor(UiStyle.OK_TEXT);
            } else {
                weatherCachePreviewText.setText("今日暂未获取天气（可授权粗定位或搜索城市）");
                weatherCachePreviewText.setTextColor(UiStyle.TEXT_SECONDARY);
            }
        }
        if (stepsPermAndValPreviewText != null) {
            String permStr = StepTracker.hasPermission(this) ? "已授权" : "未授权";
            String hwStr = StepTracker.hasHardwareSensor(this) ? "传感器可用" : "无计步传感器";
            String valStr = (todayCtx != null && todayCtx.effectiveSteps() >= 0)
                    ? (String.format(Locale.US, "%,d", todayCtx.effectiveSteps()) + " 步（" + todayCtx.effectiveStepSourceLabel() + "）")
                    : "暂无步数";
            stepsPermAndValPreviewText.setText("计步权限：" + permStr + "（" + hwStr + "） · 今日：" + valStr);
        }

        long lastSync = cfg.getLastSyncMs();
        String sumNotice = cfg.getLastSummaryNotice();
        String noticeSuffix = sumNotice.isEmpty() ? "" : (" · " + sumNotice);
        if (!cfg.hasWebdav()) {
            overviewMetaText.setText("尚未配置坚果云同步 · 点此前往设置 ›");
        } else if (lastSync > 0L) {
            String lastTime = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date(lastSync));
            overviewMetaText.setText("上次同步 " + lastTime + " · " + shortEngine + " · " + shortSched + noticeSuffix);
        } else {
            overviewMetaText.setText("今日尚未上传 · " + shortEngine + " · " + shortSched + noticeSuffix);
        }

        updateWebdavPathPreview();

        long lastUpd = cfg.getLastUpdateCheckMs();
        String lastUpdStr = lastUpd > 0L
                ? new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new Date(lastUpd))
                : "尚未检查";
        updateCurrentVerText.setText("当前版本：v" + AppUpdater.currentVersionName(this)
                + " (Build " + AppUpdater.currentVersionCode(this) + ") · 上次检查：" + lastUpdStr);

        if (settingsTotalCacheText != null) settingsTotalCacheText.setText("本地缓存：消息 " + queue.totalCount()
                + " 条 · 小计 " + queue.totalPhotoNoteCount()
                + " 条 · 饮食 " + queue.totalMealCount()
                + " 条 · 身体 " + queue.totalHealthRecordCount()
                + " 条 · 待办 " + queue.totalTodoCount() + " 条");

        refreshHomeDigestAndFeed();

        refreshPhotoNoteList();
        refreshMealList();
        refreshHealthSubPage();
        refreshTodoList();
    }

    private void applySyncChannelFromSwitches() {
        boolean lanOn = lanSyncEnableSwitch != null && lanSyncEnableSwitch.isChecked();
        boolean cloudOn = cloudSyncEnableSwitch != null && cloudSyncEnableSwitch.isChecked();
        boolean lanFirst = lanFirstNoDupSwitch == null || lanFirstNoDupSwitch.isChecked();
        String mode;
        if (!lanOn && !cloudOn) {
            mode = AppConfig.SYNC_CHANNEL_PAUSED;
        } else if (lanOn && !cloudOn) {
            mode = AppConfig.SYNC_CHANNEL_LAN_ONLY;
        } else if (!lanOn) {
            mode = AppConfig.SYNC_CHANNEL_CLOUD_ONLY;
        } else {
            mode = lanFirst ? AppConfig.SYNC_CHANNEL_LAN_FIRST : AppConfig.SYNC_CHANNEL_BOTH;
        }
        AppConfig cfg = AppConfig.get(this);
        cfg.setSyncChannelMode(mode);
        updateSyncChannelChips();
        UploadJob.reschedule(this);
        refreshStatus();
        Toast.makeText(this, "当前同步状态：" + cfg.syncChannelLabel(), Toast.LENGTH_SHORT).show();
    }

    private void updateSyncChannelChips() {
        AppConfig cfg = AppConfig.get(this);
        String active = cfg.getSyncChannelMode();
        boolean lanOn = cfg.allowLanSync();
        boolean cloudOn = cfg.allowCloudSync();
        updatingSyncSwitches = true;
        try {
            if (lanSyncEnableSwitch != null) lanSyncEnableSwitch.setChecked(lanOn);
            if (cloudSyncEnableSwitch != null) cloudSyncEnableSwitch.setChecked(cloudOn);
            if (lanFirstNoDupSwitch != null) {
                lanFirstNoDupSwitch.setChecked(!AppConfig.SYNC_CHANNEL_BOTH.equals(active));
                lanFirstNoDupSwitch.setEnabled(lanOn && cloudOn);
            }
        } finally {
            updatingSyncSwitches = false;
        }
        if (syncChannelDescText != null) {
            if (AppConfig.SYNC_CHANNEL_PAUSED.equals(active)) {
                syncChannelDescText.setText("当前状态：已关闭全部同步 — 不会自动上传日报或同步待办，已填配置仍保留。");
            } else if (AppConfig.SYNC_CHANNEL_LAN_ONLY.equals(active)) {
                syncChannelDescText.setText("当前状态：仅局域网直连 — 只走局域网/Tailscale 传给电脑端，不上传坚果云。");
            } else if (AppConfig.SYNC_CHANNEL_CLOUD_ONLY.equals(active)) {
                syncChannelDescText.setText("当前状态：仅坚果云 / WebDAV — 只走云盘同步，不连接局域网电脑。");
            } else if (AppConfig.SYNC_CHANNEL_BOTH.equals(active)) {
                syncChannelDescText.setText("当前状态：局域网 + 云盘双通道同时同步。");
            } else {
                syncChannelDescText.setText("当前状态：局域网优先 — 局域网直传成功不重复传云盘，离线时自动回退坚果云。");
            }
        }
    }

    private void updateLanUiFromConfig(AppConfig cfg) {
        updateSyncChannelChips();
        if (lanUrlInput != null) {
            lanUrlInput.setText(cfg.getDesktopApiUrl());
        }
        if (lanTokenInput != null) {
            lanTokenInput.setText("");
            lanTokenInput.setHint(cfg.getDesktopApiToken().isEmpty()
                    ? "留空表示无 Token"
                    : "Token 已保存（留空则保持不变）");
        }
        if (lanTargetDirInput != null) {
            lanTargetDirInput.setText(cfg.getDesktopLanTargetDir());
        }
        if (lanStatusText != null) {
            if (cfg.hasDesktopApi()) {
                String dir = cfg.getDesktopLanTargetDir();
                lanStatusText.setText("当前状态：已绑定 " + cfg.getDesktopApiUrl()
                        + (dir.isEmpty() ? "（目录：跟随电脑端默认）" : ("（目录：" + dir + "）")));
            } else {
                lanStatusText.setText("当前状态：尚未绑定桌面端局域网地址");
            }
        }
    }

    private void saveLanFromUiSilent() {
        if (lanUrlInput == null) return;
        AppConfig cfg = AppConfig.get(this);
        String url = lanUrlInput.getText().toString().trim();
        String tokInput = lanTokenInput != null ? lanTokenInput.getText().toString().trim() : "";
        String finalTok = tokInput.isEmpty() ? cfg.getDesktopApiToken() : tokInput;
        String dir = lanTargetDirInput != null ? lanTargetDirInput.getText().toString().trim() : "";
        cfg.saveDesktopApiConfig(url, finalTok);
        cfg.setDesktopLanTargetDir(dir);
        updateLanUiFromConfig(cfg);
    }

    private void saveLanFromUi() {
        if (lanUrlInput == null) return;
        String url = lanUrlInput.getText().toString().trim();
        if (!url.isEmpty() && !url.startsWith("http://") && !url.startsWith("https://")) {
            Toast.makeText(this, "局域网地址须以 http:// 或 https:// 开头", Toast.LENGTH_LONG).show();
            return;
        }
        saveLanFromUiSilent();
        UploadJob.reschedule(this);
        refreshStatus();
        Toast.makeText(this, url.isEmpty() ? "已清空局域网直连地址" : "已保存局域网直连配置", Toast.LENGTH_SHORT).show();
    }

    private void runTestLanAndPickFolder() {
        saveLanFromUiSilent();
        final AppConfig cfg = AppConfig.get(this);
        if (!cfg.hasDesktopApi()) {
            Toast.makeText(this, "请先填写或粘贴桌面端局域网地址", Toast.LENGTH_LONG).show();
            return;
        }
        setBusy(true);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    final ArkMindSyncBridge.LanConfigInfo info = ArkMindSyncBridge.fetchLanConfig(cfg);
                    cfg.clearLastError();
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            setBusy(false);
                            if (info.folderLabels.size() > 1) {
                                final String[] labels = info.folderLabels.toArray(new String[0]);
                                new AlertDialog.Builder(SetupActivity.this)
                                        .setTitle("已连上「" + info.projectName + "」，选择日报目标文件夹")
                                        .setItems(labels, new android.content.DialogInterface.OnClickListener() {
                                            @Override
                                            public void onClick(android.content.DialogInterface dialog, int which) {
                                                String chosen = info.folderNames.get(which);
                                                cfg.setDesktopLanTargetDir(chosen);
                                                updateLanUiFromConfig(cfg);
                                                Toast.makeText(SetupActivity.this,
                                                        "已切换目标目录：" + labels[which],
                                                        Toast.LENGTH_SHORT).show();
                                            }
                                        })
                                        .setNegativeButton("取消", null)
                                        .show();
                            } else {
                                Toast.makeText(SetupActivity.this,
                                        "局域网连接成功！知识库：" + info.projectName + "，默认目录：" + info.lanDailySubdir,
                                        Toast.LENGTH_LONG).show();
                            }
                        }
                    });
                } catch (final Exception ex) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            setBusy(false);
                            Toast.makeText(SetupActivity.this,
                                    "局域网连接失败：" + ex.getMessage(),
                                    Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }, "zb-test-lan").start();
    }

    private void showArkMindPairingDialog() {
        LinearLayout card = UiStyle.createDialogCard(this, "绑定 ArkMind 桌面端", "同账号同步");

        TextView desc = UiStyle.createSubtleText(this,
                "支持两种配对串：在电脑端「设置 → 手机局域网直连」生成的 arkmind://lan?...（同 Wi-Fi 免云直连），或在「云同步」生成的 arkmind://sync?...（同云账号同步）。");
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dlp.setMargins(0, 0, 0, dp(12));
        card.addView(desc, dlp);

        final EditText input = UiStyle.createStyledInput(this, "粘贴 arkmind://lan?... 或 arkmind://sync?... 配对串");
        input.setMinLines(3);
        input.setMaxLines(6);
        input.setGravity(Gravity.TOP | Gravity.START);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.setMargins(0, 0, 0, dp(16));
        card.addView(input, ilp);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        Button cancelBtn = UiStyle.createSecondaryButton(this, "取消");
        Button okBtn = UiStyle.createPrimaryButton(this, "一键绑定");
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bl.setMargins(0, 0, dp(6), 0);
        LinearLayout.LayoutParams br = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        br.setMargins(dp(6), 0, 0, 0);
        btnRow.addView(cancelBtn, bl);
        btnRow.addView(okBtn, br);
        card.addView(btnRow);

        final AlertDialog dlg = UiStyle.showCardDialog(this, card);
        cancelBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        okBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    ArkMindSyncBridge.PairingConfig cfg =
                            ArkMindSyncBridge.applyPairingUri(SetupActivity.this, input.getText().toString());
                    if ("lan_direct".equals(cfg.provider)) {
                        updateLanUiFromConfig(AppConfig.get(SetupActivity.this));
                        Toast.makeText(SetupActivity.this, "已绑定局域网桌面端：" + cfg.webdavRoot, Toast.LENGTH_LONG).show();
                        UploadJob.reschedule(SetupActivity.this);
                        refreshStatus();
                        runSyncTodosWithDesktop(true);
                        dlg.dismiss();
                        return;
                    }
                    if (webdavUrlInput != null) {
                        webdavUrlInput.setText(cfg.fullDailyDirUrl());
                    }
                    Toast.makeText(SetupActivity.this, "已绑定 ArkMind 同账号：" + cfg.username, Toast.LENGTH_LONG).show();
                    UploadJob.reschedule(SetupActivity.this);
                    refreshStatus();
                    dlg.dismiss();
                } catch (Exception ex) {
                    Toast.makeText(SetupActivity.this, "配对失败：" + ex.getMessage(), Toast.LENGTH_LONG).show();
                }
            }
        });
    }

    private void showArkMindKnowledgeFeedDialog() {
        showArkMindKnowledgeFeedDialog("", false);
    }

    private void showArkMindKnowledgeFeedDialog(final String initialQuery, final boolean autoRunLiveSearch) {
        LinearLayout card = UiStyle.createDialogCard(this, "ArkMind 知识检索与问答", "双端联动");

        final EditText searchInput = UiStyle.createStyledInput(this, "输入关键词搜原文，或直接提问让 AI 回答…");
        searchInput.setSingleLine(true);
        searchInput.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        if (initialQuery != null && !initialQuery.trim().isEmpty()) {
            searchInput.setText(initialQuery.trim());
            searchInput.setSelection(searchInput.getText().length());
        }
        LinearLayout.LayoutParams silp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        silp.setMargins(0, 0, 0, dp(8));
        card.addView(UiStyle.wrapClearableSearchInput(this, searchInput), silp);

        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        final Button liveSearchBtn = UiStyle.createTonalButton(this, "实时搜电脑原文");
        final Button askBtn = UiStyle.createPrimaryButton(this, "AI 综合回答");
        LinearLayout.LayoutParams al = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        al.setMargins(0, 0, dp(5), 0);
        LinearLayout.LayoutParams ar = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ar.setMargins(dp(5), 0, 0, 0);
        actionRow.addView(liveSearchBtn, al);
        actionRow.addView(askBtn, ar);
        LinearLayout.LayoutParams ablp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ablp.setMargins(0, 0, 0, dp(10));
        card.addView(actionRow, ablp);

        final LinearLayout qaAnswerWrap = new LinearLayout(this);
        qaAnswerWrap.setOrientation(LinearLayout.VERTICAL);
        qaAnswerWrap.setVisibility(View.GONE);

        final LinearLayout scrollInner = new LinearLayout(this);
        scrollInner.setOrientation(LinearLayout.VERTICAL);
        scrollInner.addView(qaAnswerWrap);
        final LinearLayout contentBox = new LinearLayout(this);
        contentBox.setOrientation(LinearLayout.VERTICAL);
        scrollInner.addView(contentBox);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(scrollInner);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(340));
        slp.setMargins(0, 0, 0, dp(12));
        card.addView(scroll, slp);

        final Runnable renderFeed = new Runnable() {
            @Override
            public void run() {
                contentBox.removeAllViews();
                final String q = searchInput.getText().toString().trim();
                java.util.List<ArkMindSyncBridge.WikiFeedHit> hits =
                        ArkMindSyncBridge.searchCachedWikiFeed(SetupActivity.this, q);
                if (!q.isEmpty()) {
                    TextView headerTv = UiStyle.createSubtleText(SetupActivity.this, "离线 Wiki 缓存命中 " + hits.size() + " 条（点条目看全文）");
                    headerTv.setPadding(dp(2), 0, 0, dp(8));
                    contentBox.addView(headerTv);
                    if (hits.isEmpty()) {
                        LinearLayout empty = new LinearLayout(SetupActivity.this);
                        empty.setBackground(UiStyle.rounded(SetupActivity.this, UiStyle.BG_PAGE, UiStyle.BORDER, 1, 12));
                        empty.setPadding(dp(12), dp(14), dp(12), dp(14));
                        empty.addView(UiStyle.createSubtleText(SetupActivity.this,
                                "离线缓存未命中，可点上方「实时搜电脑原文」直连检索全量知识库，或点下方「刷新缓存」。"));
                        contentBox.addView(empty);
                    } else {
                        for (final ArkMindSyncBridge.WikiFeedHit h : hits) {
                            LinearLayout itemCard = new LinearLayout(SetupActivity.this);
                            itemCard.setOrientation(LinearLayout.VERTICAL);
                            itemCard.setBackground(UiStyle.rippleRounded(SetupActivity.this, UiStyle.BG_PAGE, UiStyle.BORDER, 1, 12, UiStyle.PRIMARY_RIPPLE));
                            itemCard.setPadding(dp(12), dp(10), dp(12), dp(10));
                            itemCard.setClickable(true);
                            itemCard.setFocusable(true);
                            itemCard.setOnClickListener(new View.OnClickListener() {
                                @Override
                                public void onClick(View v) {
                                    showSearchHitDetailDialog(h.title, h.relPath, h.excerpt, q);
                                }
                            });
                            TextView tTv = new TextView(SetupActivity.this);
                            tTv.setText(MarkdownFormatter.highlightText(h.title, q));
                            tTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
                            tTv.setTypeface(Typeface.DEFAULT_BOLD);
                            tTv.setTextColor(UiStyle.TEXT_PRIMARY);
                            itemCard.addView(tTv);
                            TextView pTv = UiStyle.createSubtleText(SetupActivity.this, h.relPath);
                            pTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                            itemCard.addView(pTv);
                            if (!h.excerpt.isEmpty()) {
                                TextView eTv = new TextView(SetupActivity.this);
                                eTv.setText(MarkdownFormatter.highlightText(h.excerpt, q));
                                eTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                                eTv.setTextColor(UiStyle.TEXT_SECONDARY);
                                eTv.setMaxLines(3);
                                eTv.setEllipsize(TextUtils.TruncateAt.END);
                                eTv.setPadding(0, dp(4), 0, 0);
                                itemCard.addView(eTv);
                            }
                            LinearLayout.LayoutParams iclp = new LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                            iclp.setMargins(0, 0, 0, dp(8));
                            contentBox.addView(itemCard, iclp);
                        }
                    }
                } else {
                    String digest = ArkMindSyncBridge.loadCachedDigest(SetupActivity.this);
                    if (!digest.isEmpty()) {
                        LinearLayout digestCard = new LinearLayout(SetupActivity.this);
                        digestCard.setOrientation(LinearLayout.VERTICAL);
                        digestCard.setBackground(UiStyle.rounded(SetupActivity.this, UiStyle.BG_PAGE, UiStyle.BORDER, 1, 14));
                        digestCard.setPadding(dp(14), dp(12), dp(14), dp(12));
                        TextView dTitle = new TextView(SetupActivity.this);
                        dTitle.setText("桌面端动态治理简报");
                        dTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
                        dTitle.setTypeface(Typeface.DEFAULT_BOLD);
                        dTitle.setTextColor(UiStyle.PRIMARY_TEXT);
                        digestCard.addView(dTitle);
                        TextView dBody = new TextView(SetupActivity.this);
                        dBody.setText(MarkdownFormatter.renderMarkdown(digest, false, 0, null));
                        dBody.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
                        dBody.setLineSpacing(dp(3), 1f);
                        dBody.setTextColor(UiStyle.TEXT_PRIMARY);
                        dBody.setTextIsSelectable(true);
                        dBody.setPadding(0, dp(8), 0, 0);
                        digestCard.addView(dBody);
                        contentBox.addView(digestCard);
                    } else if (!hits.isEmpty()) {
                        TextView headerTv = UiStyle.createSubtleText(SetupActivity.this,
                                "最近同步的桌面 Wiki 词条（共 " + hits.size() + " 条）");
                        headerTv.setPadding(dp(2), 0, 0, dp(8));
                        contentBox.addView(headerTv);
                        for (final ArkMindSyncBridge.WikiFeedHit h : hits) {
                            LinearLayout itemCard = new LinearLayout(SetupActivity.this);
                            itemCard.setOrientation(LinearLayout.VERTICAL);
                            itemCard.setBackground(UiStyle.rippleRounded(SetupActivity.this, UiStyle.BG_PAGE, UiStyle.BORDER, 1, 12, UiStyle.PRIMARY_RIPPLE));
                            itemCard.setPadding(dp(12), dp(10), dp(12), dp(10));
                            itemCard.setClickable(true);
                            itemCard.setFocusable(true);
                            itemCard.setOnClickListener(new View.OnClickListener() {
                                @Override
                                public void onClick(View v) {
                                    showSearchHitDetailDialog(h.title, h.relPath, h.excerpt, null);
                                }
                            });
                            TextView tTv = new TextView(SetupActivity.this);
                            tTv.setText(h.title);
                            tTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
                            tTv.setTypeface(Typeface.DEFAULT_BOLD);
                            tTv.setTextColor(UiStyle.TEXT_PRIMARY);
                            itemCard.addView(tTv);
                            if (!h.excerpt.isEmpty()) {
                                TextView eTv = new TextView(SetupActivity.this);
                                eTv.setText(h.excerpt);
                                eTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                                eTv.setTextColor(UiStyle.TEXT_SECONDARY);
                                eTv.setMaxLines(2);
                                eTv.setEllipsize(TextUtils.TruncateAt.END);
                                eTv.setPadding(0, dp(4), 0, 0);
                                itemCard.addView(eTv);
                            }
                            LinearLayout.LayoutParams iclp = new LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                            iclp.setMargins(0, 0, 0, dp(8));
                            contentBox.addView(itemCard, iclp);
                        }
                    } else {
                        LinearLayout empty = new LinearLayout(SetupActivity.this);
                        empty.setOrientation(LinearLayout.VERTICAL);
                        empty.setBackground(UiStyle.rounded(SetupActivity.this, UiStyle.BG_PAGE, UiStyle.BORDER, 1, 14));
                        empty.setPadding(dp(16), dp(18), dp(16), dp(18));
                        TextView et1 = new TextView(SetupActivity.this);
                        et1.setText("暂无本地知识简报缓存");
                        et1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
                        et1.setTypeface(Typeface.DEFAULT_BOLD);
                        et1.setTextColor(UiStyle.TEXT_PRIMARY);
                        empty.addView(et1);
                        TextView et2 = UiStyle.createSubtleText(SetupActivity.this,
                                "可直接输入关键词点「实时搜电脑原文」，或点下方「刷新缓存」拉取桌面 Wiki 索引与简报。");
                        et2.setPadding(0, dp(6), 0, 0);
                        empty.addView(et2);
                        contentBox.addView(empty);
                    }
                }
            }
        };
        renderFeed.run();

        final Runnable runLiveSearch = new Runnable() {
            @Override
            public void run() {
                final String q = searchInput.getText().toString().trim();
                if (q.isEmpty()) {
                    Toast.makeText(SetupActivity.this, "请先输入检索关键词", Toast.LENGTH_SHORT).show();
                    return;
                }
                liveSearchBtn.setEnabled(false);
                liveSearchBtn.setText("正在检索…");
                qaAnswerWrap.setVisibility(View.VISIBLE);
                qaAnswerWrap.removeAllViews();
                LinearLayout loadingCard = new LinearLayout(SetupActivity.this);
                loadingCard.setBackground(UiStyle.rounded(SetupActivity.this, UiStyle.PRIMARY_SOFT, UiStyle.PRIMARY_BORDER, 1, 12));
                loadingCard.setPadding(dp(12), dp(10), dp(12), dp(10));
                loadingCard.addView(UiStyle.createSubtleText(SetupActivity.this, "正在直连电脑端检索全量知识库原文…"));
                LinearLayout.LayoutParams lclp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lclp.setMargins(0, 0, 0, dp(10));
                qaAnswerWrap.addView(loadingCard, lclp);

                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        final ArkMindSyncBridge.LiveSearchResult res =
                                ArkMindSyncBridge.searchDesktopLive(SetupActivity.this, q, 12);
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                liveSearchBtn.setEnabled(true);
                                liveSearchBtn.setText("实时搜电脑原文");
                                qaAnswerWrap.removeAllViews();
                                TextView srcHdr = UiStyle.createSubtleText(SetupActivity.this,
                                        res.channelLabel + " · 命中 " + res.hits.size() + " 处原文（点条目看全文）");
                                srcHdr.setTextColor(UiStyle.PRIMARY_TEXT);
                                srcHdr.setPadding(dp(2), 0, 0, dp(6));
                                qaAnswerWrap.addView(srcHdr);
                                if (res.hits.isEmpty()) {
                                    LinearLayout empty = new LinearLayout(SetupActivity.this);
                                    empty.setBackground(UiStyle.rounded(SetupActivity.this, UiStyle.BG_PAGE, UiStyle.BORDER, 1, 12));
                                    empty.setPadding(dp(12), dp(12), dp(12), dp(12));
                                    empty.addView(UiStyle.createSubtleText(SetupActivity.this,
                                            "未在电脑知识库中搜到「" + q + "」，可尝试换个更短的关键词或点「AI 综合回答」。"));
                                    LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                                    elp.setMargins(0, 0, 0, dp(10));
                                    qaAnswerWrap.addView(empty, elp);
                                    return;
                                }
                                SearchScorer.Query pq = SearchScorer.parse(q);
                                for (final ArkMindSyncBridge.LiveSearchHit h : res.hits) {
                                    final String fullTxt = !h.content.isEmpty() ? h.content : h.snippet;
                                    final String previewTxt = SearchScorer.buildSnippet(pq, fullTxt, 180);
                                    LinearLayout hc = new LinearLayout(SetupActivity.this);
                                    hc.setOrientation(LinearLayout.VERTICAL);
                                    hc.setBackground(UiStyle.rippleRounded(SetupActivity.this, UiStyle.PRIMARY_SOFT, UiStyle.PRIMARY_BORDER, 1, 12, UiStyle.PRIMARY_RIPPLE));
                                    hc.setPadding(dp(12), dp(10), dp(12), dp(10));
                                    hc.setClickable(true);
                                    hc.setFocusable(true);
                                    hc.setOnClickListener(new View.OnClickListener() {
                                        @Override
                                        public void onClick(View v) {
                                            showSearchHitDetailDialog(h.title, h.locationLabel(), fullTxt, q);
                                        }
                                    });
                                    TextView ht = new TextView(SetupActivity.this);
                                    ht.setText(MarkdownFormatter.highlightText(h.title, q));
                                    ht.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                                    ht.setTypeface(Typeface.DEFAULT_BOLD);
                                    ht.setTextColor(UiStyle.TEXT_PRIMARY);
                                    hc.addView(ht);
                                    TextView hl = UiStyle.createSubtleText(SetupActivity.this, h.locationLabel());
                                    hl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                                    hc.addView(hl);
                                    if (!previewTxt.isEmpty()) {
                                        TextView hb = new TextView(SetupActivity.this);
                                        hb.setText(MarkdownFormatter.highlightText(previewTxt, q));
                                        hb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                                        hb.setTextColor(UiStyle.TEXT_SECONDARY);
                                        hb.setMaxLines(4);
                                        hb.setEllipsize(TextUtils.TruncateAt.END);
                                        hb.setPadding(0, dp(4), 0, 0);
                                        hc.addView(hb);
                                    }
                                    LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                                    hlp.setMargins(0, 0, 0, dp(8));
                                    qaAnswerWrap.addView(hc, hlp);
                                }
                            }
                        });
                    }
                }).start();
            }
        };

        liveSearchBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                runLiveSearch.run();
            }
        });

        searchInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, android.view.KeyEvent event) {
                if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {
                    runLiveSearch.run();
                    return true;
                }
                return false;
            }
        });

        askBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final String q = searchInput.getText().toString().trim();
                if (q.isEmpty()) {
                    Toast.makeText(SetupActivity.this, "请先在上方输入框输入你的问题", Toast.LENGTH_SHORT).show();
                    return;
                }
                askBtn.setEnabled(false);
                askBtn.setText("正在思考…");
                qaAnswerWrap.setVisibility(View.VISIBLE);
                qaAnswerWrap.removeAllViews();
                LinearLayout loadingCard = new LinearLayout(SetupActivity.this);
                loadingCard.setBackground(UiStyle.rounded(SetupActivity.this, UiStyle.PRIMARY_SOFT, UiStyle.PRIMARY_BORDER, 1, 14));
                loadingCard.setPadding(dp(14), dp(12), dp(14), dp(12));
                loadingCard.addView(UiStyle.createSubtleText(SetupActivity.this, "正在实时连接电脑端全量知识库（SAG2）检索原文并生成回答…"));
                LinearLayout.LayoutParams lclp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                lclp.setMargins(0, 0, 0, dp(10));
                qaAnswerWrap.addView(loadingCard, lclp);

                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        ArkMindSyncBridge.QaResult qaRes = null;
                        String error = null;
                        try {
                            qaRes = ArkMindSyncBridge.askKnowledgeBaseLive(SetupActivity.this, q);
                        } catch (Exception ex) {
                            error = ex.getMessage() != null ? ex.getMessage() : String.valueOf(ex);
                        }
                        final ArkMindSyncBridge.QaResult finalQa = qaRes;
                        final String finalError = error;
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                askBtn.setEnabled(true);
                                askBtn.setText("AI 综合回答");
                                qaAnswerWrap.removeAllViews();
                                LinearLayout ansCard = new LinearLayout(SetupActivity.this);
                                ansCard.setOrientation(LinearLayout.VERTICAL);
                                ansCard.setBackground(UiStyle.rounded(
                                        SetupActivity.this,
                                        finalError != null ? UiStyle.ERR_BG : UiStyle.PRIMARY_SOFT,
                                        finalError != null ? UiStyle.ERR_BORDER : UiStyle.PRIMARY_BORDER,
                                        1,
                                        14));
                                ansCard.setPadding(dp(14), dp(12), dp(14), dp(12));
                                TextView hdr = new TextView(SetupActivity.this);
                                String channelBadge = (finalQa != null && finalQa.search != null)
                                        ? (" · " + finalQa.search.channelLabel + " (" + finalQa.search.hits.size() + "处原文)")
                                        : "";
                                hdr.setText(finalError != null ? "查询失败" : ("ArkMind AI 回答" + channelBadge));
                                hdr.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
                                hdr.setTypeface(Typeface.DEFAULT_BOLD);
                                hdr.setTextColor(finalError != null ? UiStyle.ERR_TEXT : UiStyle.PRIMARY_TEXT);
                                ansCard.addView(hdr);

                                TextView bodyTv = new TextView(SetupActivity.this);
                                bodyTv.setText(finalError != null
                                        ? finalError
                                        : MarkdownFormatter.renderMarkdown(finalQa.answer, false, 0, null));
                                bodyTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                                bodyTv.setLineSpacing(dp(3), 1f);
                                bodyTv.setTextColor(UiStyle.TEXT_PRIMARY);
                                bodyTv.setTextIsSelectable(true);
                                bodyTv.setPadding(0, dp(6), 0, 0);
                                ansCard.addView(bodyTv);

                                LinearLayout.LayoutParams aclp = new LinearLayout.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                                aclp.setMargins(0, 0, 0, dp(10));
                                qaAnswerWrap.addView(ansCard, aclp);

                                if (finalQa != null && finalQa.search != null && !finalQa.search.hits.isEmpty()) {
                                    TextView srcHdr = UiStyle.createSubtleText(SetupActivity.this, "命中的电脑知识库原文出处（点条目看全文）：");
                                    srcHdr.setPadding(dp(2), 0, 0, dp(6));
                                    qaAnswerWrap.addView(srcHdr);
                                    for (final ArkMindSyncBridge.LiveSearchHit h : finalQa.search.hits) {
                                        final String fullTxt = !h.content.isEmpty() ? h.content : h.snippet;
                                        LinearLayout hc = new LinearLayout(SetupActivity.this);
                                        hc.setOrientation(LinearLayout.VERTICAL);
                                        hc.setBackground(UiStyle.rippleRounded(SetupActivity.this, UiStyle.BG_PAGE, UiStyle.BORDER, 1, 12, UiStyle.PRIMARY_RIPPLE));
                                        hc.setPadding(dp(12), dp(10), dp(12), dp(10));
                                        hc.setClickable(true);
                                        hc.setFocusable(true);
                                        hc.setOnClickListener(new View.OnClickListener() {
                                            @Override
                                            public void onClick(View v) {
                                                showSearchHitDetailDialog(h.title, h.locationLabel(), fullTxt, q);
                                            }
                                        });
                                        TextView ht = new TextView(SetupActivity.this);
                                        ht.setText(h.title);
                                        ht.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                                        ht.setTypeface(Typeface.DEFAULT_BOLD);
                                        ht.setTextColor(UiStyle.TEXT_PRIMARY);
                                        hc.addView(ht);
                                        TextView hl = UiStyle.createSubtleText(SetupActivity.this, h.locationLabel());
                                        hl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
                                        hc.addView(hl);
                                        String txt = fullTxt.length() > 240 ? (fullTxt.substring(0, 240) + "…") : fullTxt;
                                        if (!txt.isEmpty()) {
                                            TextView hb = new TextView(SetupActivity.this);
                                            hb.setText(txt);
                                            hb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                                            hb.setTextColor(UiStyle.TEXT_SECONDARY);
                                            hb.setPadding(0, dp(4), 0, 0);
                                            hc.addView(hb);
                                        }
                                        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                                                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                                        hlp.setMargins(0, 0, 0, dp(8));
                                        qaAnswerWrap.addView(hc, hlp);
                                    }
                                }
                            }
                        });
                    }
                }).start();
            }
        });

        searchInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) { renderFeed.run(); }
        });

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        Button closeBtn = UiStyle.createSecondaryButton(this, "关闭");
        final Button refreshBtn = UiStyle.createTonalButton(this, "刷新缓存");
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        bl.setMargins(0, 0, dp(6), 0);
        LinearLayout.LayoutParams br = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f);
        br.setMargins(dp(6), 0, 0, 0);
        btnRow.addView(closeBtn, bl);
        btnRow.addView(refreshBtn, br);
        card.addView(btnRow);

        final AlertDialog dlg = UiStyle.showCardDialog(this, card);
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { dlg.dismiss(); }
        });
        refreshBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                refreshBtn.setEnabled(false);
                refreshBtn.setText("正在拉取…");
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        final ArkMindSyncBridge.FeedSyncResult res =
                                ArkMindSyncBridge.fetchDesktopKnowledgeFeed(SetupActivity.this);
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                refreshBtn.setEnabled(true);
                                refreshBtn.setText("刷新缓存");
                                Toast.makeText(SetupActivity.this, res.message, Toast.LENGTH_LONG).show();
                                if (res.ok) {
                                    renderFeed.run();
                                }
                            }
                        });
                    }
                }).start();
            }
        });

        // Auto-fetch offline cache in background if empty so retrieval works without manual clicks
        if (!ArkMindSyncBridge.hasCachedWikiFeed(this)) {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    final ArkMindSyncBridge.FeedSyncResult res =
                            ArkMindSyncBridge.fetchDesktopKnowledgeFeed(SetupActivity.this);
                    if (res != null && res.ok) {
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                renderFeed.run();
                            }
                        });
                    }
                }
            }).start();
        }
        if (autoRunLiveSearch && initialQuery != null && !initialQuery.trim().isEmpty()) {
            runLiveSearch.run();
        }
    }

    private void renderMonitoredAppsOnHome() {
        if (monitoredAppsContainer == null) return;
        monitoredAppsContainer.removeAllViews();
        AppConfig cfg = AppConfig.get(this);
        java.util.Map<String, String> monitored = cfg.getMonitoredAppsMap();
        if (monitored.isEmpty()) return;

        EventQueue q = EventQueue.get(this);
        long now = System.currentTimeMillis();
        String today = SyncScheduler.todayDay(now);
        String yesterday = SyncScheduler.yesterdayDay(now);

        for (java.util.Map.Entry<String, String> e : monitored.entrySet()) {
            final String pkg = e.getKey();
            final String label = e.getValue();
            final String srcId = SourceCatalog.appSourceId(pkg);

            monitoredAppsContainer.addView(UiStyle.createHairline(this, 6, 6));
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(4), 0, dp(4));

            android.graphics.drawable.Drawable icon = InstalledAppScanner.loadAppIcon(this, pkg);
            if (icon != null) {
                android.widget.ImageView iv = new android.widget.ImageView(this);
                iv.setImageDrawable(icon);
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(26), dp(26));
                ilp.setMargins(0, 0, dp(10), 0);
                row.addView(iv, ilp);
            } else {
                View dot = new View(this);
                dot.setBackground(UiStyle.rounded(this, SourceCatalog.colorOf(srcId), 0, 0, 5));
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(10), dp(10));
                dlp.setMargins(0, 0, dp(10), 0);
                row.addView(dot, dlp);
            }

            LinearLayout textCol = new LinearLayout(this);
            textCol.setOrientation(LinearLayout.VERTICAL);
            TextView nameTv = new TextView(this);
            nameTv.setText(label);
            nameTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
            nameTv.setTypeface(Typeface.DEFAULT_BOLD);
            nameTv.setTextColor(UiStyle.TEXT_PRIMARY);
            textCol.addView(nameTv);

            int todayCnt = q.countBySourceForDay(today, srcId);
            int yestCnt = q.countBySourceForDay(yesterday, srcId);
            TextView cntTv = UiStyle.createSubtleText(this, "今日 " + todayCnt + " 条 · 昨日 " + yestCnt + " 条");
            textCol.addView(cntTv);

            row.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            Switch sw = new Switch(this);
            sw.setChecked(true);
            sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                @Override
                public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                    AppConfig.get(SetupActivity.this).setAppMonitored(pkg, label, isChecked);
                    refreshStatus();
                }
            });
            row.addView(sw);
            monitoredAppsContainer.addView(row);
        }
    }

    private void showInstalledAppsMonitorDialog() {
        LinearLayout card = UiStyle.createDialogCard(this, "通知监控应用管理", "自动扫描");

        final EditText searchInput = UiStyle.createStyledInput(this, "搜索手机已安装应用（如 钉钉、飞书、企微…）");
        searchInput.setSingleLine(true);
        LinearLayout.LayoutParams silp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        silp.setMargins(0, 0, 0, dp(8));
        card.addView(searchInput, silp);

        LinearLayout filterRow = new LinearLayout(this);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        filterRow.setGravity(Gravity.CENTER_VERTICAL);
        final TextView countHint = UiStyle.createSubtleText(this, "正在扫描手机已安装应用…");
        filterRow.addView(countHint, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        final CheckBox showSysCb = new CheckBox(this);
        showSysCb.setText("系统应用");
        showSysCb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        showSysCb.setTextColor(UiStyle.TEXT_SECONDARY);
        filterRow.addView(showSysCb);
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flp.setMargins(0, 0, 0, dp(8));
        card.addView(filterRow, flp);

        final LinearLayout listContainer = new LinearLayout(this);
        listContainer.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(listContainer);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(360));
        slp.setMargins(0, 0, 0, dp(14));
        card.addView(scroll, slp);

        final java.util.List<InstalledAppScanner.AppEntry> allApps = new java.util.ArrayList<InstalledAppScanner.AppEntry>();

        final Runnable renderList = new Runnable() {
            @Override
            public void run() {
                listContainer.removeAllViews();
                String q = searchInput.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
                AppConfig cfg = AppConfig.get(SetupActivity.this);
                int shown = 0;
                int enabledCount = 0;
                for (final InstalledAppScanner.AppEntry entry : allApps) {
                    boolean enabled = InstalledAppScanner.isEntryEnabled(cfg, entry);
                    if (enabled) enabledCount++;
                    if (!q.isEmpty()
                            && !entry.label.toLowerCase(java.util.Locale.ROOT).contains(q)
                            && !entry.packageName.toLowerCase(java.util.Locale.ROOT).contains(q)) {
                        continue;
                    }
                    shown++;
                    LinearLayout row = new LinearLayout(SetupActivity.this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setBackground(UiStyle.rounded(
                            SetupActivity.this,
                            enabled ? UiStyle.PRIMARY_SOFT : UiStyle.BG_PAGE,
                            enabled ? UiStyle.PRIMARY_BORDER : UiStyle.BORDER,
                            1,
                            12));
                    row.setPadding(dp(10), dp(8), dp(10), dp(8));

                    android.widget.ImageView appIconView = new android.widget.ImageView(SetupActivity.this);
                    if (entry.icon != null) {
                        appIconView.setImageDrawable(entry.icon);
                    } else {
                        appIconView.setBackground(UiStyle.rounded(SetupActivity.this, UiStyle.BG_SUBTLE, UiStyle.BORDER, 1, 10));
                    }
                    LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(dp(34), dp(34));
                    ilp.setMargins(0, 0, dp(10), 0);
                    row.addView(appIconView, ilp);

                    LinearLayout col = new LinearLayout(SetupActivity.this);
                    col.setOrientation(LinearLayout.VERTICAL);
                    TextView nameTv = new TextView(SetupActivity.this);
                    nameTv.setText(entry.label + (entry.builtInSource != null ? " · 内置" : ""));
                    nameTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
                    nameTv.setTypeface(Typeface.DEFAULT_BOLD);
                    nameTv.setTextColor(UiStyle.TEXT_PRIMARY);
                    col.addView(nameTv);

                    TextView pkgTv = UiStyle.createSubtleText(SetupActivity.this, entry.packageName);
                    pkgTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f);
                    col.addView(pkgTv);

                    row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                    Switch sw = new Switch(SetupActivity.this);
                    sw.setChecked(enabled);
                    sw.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
                        @Override
                        public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                            AppConfig c = AppConfig.get(SetupActivity.this);
                            InstalledAppScanner.setEntryEnabled(c, entry, isChecked);
                            if (entry.builtInSource != null && sourceSwitches.containsKey(entry.builtInSource)) {
                                sourceSwitches.get(entry.builtInSource).setChecked(isChecked);
                            }
                            refreshStatus();
                        }
                    });
                    row.addView(sw);

                    LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                    rlp.setMargins(0, 0, 0, dp(7));
                    listContainer.addView(row, rlp);
                }
                countHint.setText("已扫描 " + allApps.size() + " 个 · 已开启 " + enabledCount + " 个"
                        + (q.isEmpty() ? "" : (" · 匹配 " + shown)));
            }
        };

        final Runnable triggerScan = new Runnable() {
            @Override
            public void run() {
                final boolean includeSys = showSysCb.isChecked();
                countHint.setText("正在扫描手机已安装应用…");
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        final java.util.List<InstalledAppScanner.AppEntry> scanned =
                                InstalledAppScanner.scanApps(SetupActivity.this, includeSys);
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                allApps.clear();
                                allApps.addAll(scanned);
                                renderList.run();
                            }
                        });
                    }
                }).start();
            }
        };

        searchInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) { renderList.run(); }
        });
        showSysCb.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton buttonView, boolean isChecked) {
                triggerScan.run();
            }
        });

        triggerScan.run();

        Button doneBtn = UiStyle.createPrimaryButton(this, "完成");
        card.addView(doneBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final AlertDialog dlg = UiStyle.showCardDialog(this, card);
        doneBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                refreshStatus();
                dlg.dismiss();
            }
        });
    }

    private LinearLayout buildVoiceSubPage() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        // Card 1: Bespoke 2.5D Warm-Paper Hero Control Deck
        LinearLayout heroCard = UiStyle.createCard(this);
        LinearLayout heroHead = new LinearLayout(this);
        heroHead.setOrientation(LinearLayout.HORIZONTAL);
        heroHead.setGravity(Gravity.CENTER_VERTICAL);
        heroHead.addView(UiStyle.createCardTitle(this, "全天语音记忆"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        voiceLivePill = UiStyle.createPillBadge(this, "未开启", UiStyle.BG_SUBTLE, UiStyle.TEXT_SECONDARY);
        heroHead.addView(voiceLivePill);
        heroCard.addView(heroHead);

        voiceStatusText = UiStyle.createSubtleText(this, "");
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.setMargins(0, dp(6), 0, dp(12));
        heroCard.addView(voiceStatusText, slp);

        voiceToggleBtn = UiStyle.createPrimaryButton(this, "开启全天收音");
        UiStyle.setLeadingIcon(this, voiceToggleBtn, "mic", 18, 0xFFFFFFFF);
        voiceToggleBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { toggleVoiceCaptureService(); }
        });
        heroCard.addView(voiceToggleBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 2x2 Tactile Action Grid (Vector Icons)
        LinearLayout.LayoutParams lh1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lh1.setMargins(0, 0, dp(5), 0);
        LinearLayout.LayoutParams lh2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lh2.setMargins(dp(5), 0, 0, 0);

        LinearLayout gridRow1 = new LinearLayout(this);
        gridRow1.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams gr1p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gr1p.setMargins(0, dp(10), 0, dp(8));
        gridRow1.addView(UiStyle.createActionTile(
                this, "pin", "记一下", UiStyle.ACCENT_PHOTO_BG, UiStyle.ACCENT_PHOTO,
                new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        VoiceCaptureService.pinMoment(SetupActivity.this);
                        Toast.makeText(SetupActivity.this, "已打点标记最近/下一段语音为重点", Toast.LENGTH_SHORT).show();
                        updateVoiceUi();
                    }
                }), lh1);
        LinearLayout topicTile = UiStyle.createActionTile(
                this, "target", "专题录音", UiStyle.BG_SUBTLE, UiStyle.TEXT_PRIMARY,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { onToggleVoiceTopic(); }
                });
        voiceTopicTileLabel = (TextView) topicTile.getChildAt(1);
        gridRow1.addView(topicTile, lh2);
        heroCard.addView(gridRow1, gr1p);

        LinearLayout gridRow2 = new LinearLayout(this);
        gridRow2.setOrientation(LinearLayout.HORIZONTAL);
        gridRow2.addView(UiStyle.createActionTile(
                this, "sparkles", "AI 问问", UiStyle.PRIMARY_SOFT, UiStyle.PRIMARY_TEXT,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { showVoiceAskDialog(); }
                }), lh1);
        gridRow2.addView(UiStyle.createActionTile(
                this, "layers", "技能卡片", UiStyle.ACCENT_TODO_BG, UiStyle.ACCENT_TODO,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { showVoiceSkillsDialog(); }
                }), lh2);
        heroCard.addView(gridRow2);

        // Compact Utility Strip (essential actions only)
        LinearLayout utilStrip = new LinearLayout(this);
        utilStrip.setOrientation(LinearLayout.HORIZONTAL);
        TextView syncVoiceChip = makeVoiceMiniChip("同步语音总结", new View.OnClickListener() {
            @Override public void onClick(View v) { runVoiceSummaryAndSyncNow(); }
        });
        UiStyle.setLeadingIcon(this, syncVoiceChip, "cloud", 14, UiStyle.PRIMARY_TEXT);
        utilStrip.addView(syncVoiceChip);

        TextView importAudioChip = makeVoiceMiniChip("导入音频", new View.OnClickListener() {
            @Override public void onClick(View v) { launchAudioImportPicker(); }
        });
        UiStyle.setLeadingIcon(this, importAudioChip, "download", 14, UiStyle.TEXT_PRIMARY);
        utilStrip.addView(importAudioChip);
        android.widget.HorizontalScrollView utilScroll = new android.widget.HorizontalScrollView(this);
        utilScroll.setHorizontalScrollBarEnabled(false);
        utilScroll.addView(utilStrip);
        LinearLayout.LayoutParams uslp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        uslp.setMargins(0, dp(10), 0, 0);
        heroCard.addView(utilScroll, uslp);

        root.addView(heroCard, UiStyle.cardParams(this));

        // Card 2.5: 24-Hour Voice Activity Canvas Chart + KPI Strip
        LinearLayout chartCard = UiStyle.createCard(this);
        LinearLayout chartHead = new LinearLayout(this);
        chartHead.setOrientation(LinearLayout.HORIZONTAL);
        chartHead.setGravity(Gravity.CENTER_VERTICAL);
        chartHead.addView(UiStyle.createCardTitle(this, "今日语音活跃分布"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        voiceChartMetaText = UiStyle.createSubtleText(this, "24 小时时段");
        voiceChartMetaText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        chartHead.addView(voiceChartMetaText);
        chartCard.addView(chartHead);

        LinearLayout statRow = new LinearLayout(this);
        statRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams statRowLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statRowLp.setMargins(0, dp(8), 0, dp(10));
        LinearLayout.LayoutParams sChipLp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        sChipLp1.setMargins(0, 0, dp(5), 0);
        LinearLayout.LayoutParams sChipLp2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        sChipLp2.setMargins(dp(3), 0, dp(3), 0);
        LinearLayout.LayoutParams sChipLp3 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        sChipLp3.setMargins(dp(5), 0, 0, 0);

        LinearLayout stat1 = UiStyle.createStatChip(this, "0 段", "已录片段", UiStyle.PRIMARY_SOFT, UiStyle.PRIMARY_TEXT);
        voiceStatSegments = (TextView) stat1.getChildAt(0);
        LinearLayout stat2 = UiStyle.createStatChip(this, "0 分", "语音时长", UiStyle.ACCENT_PHOTO_BG, UiStyle.ACCENT_PHOTO);
        voiceStatMinutes = (TextView) stat2.getChildAt(0);
        LinearLayout stat3 = UiStyle.createStatChip(this, "0 人", "已认人物", UiStyle.OK_BG, UiStyle.OK_TEXT);
        voiceStatSpeakers = (TextView) stat3.getChildAt(0);
        statRow.addView(stat1, sChipLp1);
        statRow.addView(stat2, sChipLp2);
        statRow.addView(stat3, sChipLp3);
        chartCard.addView(statRow, statRowLp);

        voiceHourlyChart = new VoiceChartView(this, VoiceChartView.MODE_HOURLY_ACTIVITY);
        voiceHourlyChart.setBackground(UiStyle.rounded(this, UiStyle.BG_SUBTLE, UiStyle.BORDER, 1, 12));
        voiceHourlyChart.setOnHourSelectedListener(new VoiceChartView.OnHourSelectedListener() {
            @Override
            public void onHourSelected(int hour) {
                selectedVoiceHour = hour;
                voiceVisibleLimit = 40;
                updateVoiceUi();
            }
        });
        chartCard.addView(voiceHourlyChart, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(104)));
        TextView chartTip = UiStyle.createSubtleText(this, "点按任意柱子即可筛选对应时段的全部录音，再次点击取消筛选");
        chartTip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        LinearLayout.LayoutParams ctlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ctlp.setMargins(0, dp(6), 0, 0);
        chartCard.addView(chartTip, ctlp);
        root.addView(chartCard, UiStyle.cardParams(this));

        // Card 3: Cross-day transcript timeline with search & speaker recognition
        LinearLayout timelineCard = UiStyle.createCard(this);
        timelineCard.addView(UiStyle.createCardTitle(this, "原话时间轴"));

        LinearLayout dayBar = new LinearLayout(this);
        dayBar.setOrientation(LinearLayout.HORIZONTAL);
        dayBar.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams dblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dblp.setMargins(0, dp(8), 0, dp(8));

        TextView prevDayBtn = makeVoiceMiniChip("◀ 前一天", new View.OnClickListener() {
            @Override public void onClick(View v) { shiftSelectedVoiceDay(-1); }
        });
        voiceDayLabel = makeVoiceBodyText(VoiceStore.todayString());
        voiceDayLabel.setGravity(Gravity.CENTER);
        voiceDayLabel.setTypeface(Typeface.DEFAULT_BOLD);
        TextView nextDayBtn = makeVoiceMiniChip("后一天 ▶", new View.OnClickListener() {
            @Override public void onClick(View v) { shiftSelectedVoiceDay(1); }
        });
        dayBar.addView(prevDayBtn);
        dayBar.addView(voiceDayLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        dayBar.addView(nextDayBtn);
        timelineCard.addView(dayBar, dblp);

        voiceSearchInput = UiStyle.createStyledInput(this, "🔍 跨日期搜索原话、人物姓名或专题...");
        voiceSearchInput.setSingleLine(true);
        voiceSearchInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                voiceSearchQuery = s == null ? "" : s.toString().trim();
                updateVoiceUi();
            }
        });
        timelineCard.addView(voiceSearchInput, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        voiceHourFilterBar = new LinearLayout(this);
        voiceHourFilterBar.setOrientation(LinearLayout.HORIZONTAL);
        voiceHourFilterBar.setGravity(Gravity.CENTER_VERTICAL);
        voiceHourFilterBar.setPadding(dp(10), dp(7), dp(10), dp(7));
        voiceHourFilterBar.setBackground(UiStyle.rounded(this, UiStyle.PRIMARY_SOFT, UiStyle.PRIMARY_BORDER, 1, 10));
        voiceHourFilterText = new TextView(this);
        voiceHourFilterText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        voiceHourFilterText.setTypeface(Typeface.DEFAULT_BOLD);
        voiceHourFilterText.setTextColor(UiStyle.PRIMARY_TEXT);
        voiceHourFilterBar.addView(voiceHourFilterText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView clearHourChip = makeVoiceMiniChip("显示全天", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                selectedVoiceHour = -1;
                voiceVisibleLimit = 40;
                if (voiceHourlyChart != null) voiceHourlyChart.setSelectedIndex(-1);
                updateVoiceUi();
            }
        });
        clearHourChip.setTextColor(UiStyle.PRIMARY_TEXT);
        voiceHourFilterBar.addView(clearHourChip);
        LinearLayout.LayoutParams hflp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hflp.setMargins(0, dp(8), 0, 0);
        voiceHourFilterBar.setVisibility(View.GONE);
        timelineCard.addView(voiceHourFilterBar, hflp);

        voiceTimelineContainer = new LinearLayout(this);
        voiceTimelineContainer.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams vtlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vtlp.setMargins(0, dp(10), 0, 0);
        timelineCard.addView(voiceTimelineContainer, vtlp);
        root.addView(timelineCard, UiStyle.cardParams(this));

        updateVoiceUi();
        return root;
    }

    private void toggleVoiceCaptureService() {
        if (VoiceCaptureService.isRunning()) {
            VoiceCaptureService.stop(this);
            Toast.makeText(this, "已停止全天语音收音", Toast.LENGTH_SHORT).show();
            updateVoiceUi();
            return;
        }
        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_PERM_RECORD_AUDIO);
            return;
        }
        VoiceCaptureService.start(this);
        Toast.makeText(this, "已开启全天语音收音", Toast.LENGTH_SHORT).show();
        updateVoiceUi();
    }

    private void onDownloadOrManageVoiceModels() {
        if (VoiceModelManager.isDownloading()) {
            if (voiceModelDownloadCancel != null) {
                voiceModelDownloadCancel.set(true);
            }
            Toast.makeText(this, "正在取消下载...", Toast.LENGTH_SHORT).show();
            return;
        }
        if (VoiceModelManager.areAllModelsReady(this)) {
            new AlertDialog.Builder(this)
                    .setTitle("本地离线模型已就绪")
                    .setMessage(VoiceModelManager.statusSummary(this) + "\n\n是否要删除本地模型以释放空间？")
                    .setPositiveButton("保留", null)
                    .setNegativeButton("删除模型", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            VoiceModelManager.deleteAllModels(SetupActivity.this);
                            Toast.makeText(SetupActivity.this, "已清理本地离线模型", Toast.LENGTH_SHORT).show();
                            updateVoiceUi();
                        }
                    })
                    .show();
            return;
        }
        voiceModelDownloadCancel = new AtomicBoolean(false);
        voiceDownloadModelBtn.setText("取消下载");
        voiceModelStatusText.setText("正在连接国内镜像下载 Silero VAD + SenseVoice int8...");
        final AtomicBoolean cancelFlag = voiceModelDownloadCancel;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    VoiceModelManager.downloadAllModels(
                            SetupActivity.this, cancelFlag, new VoiceModelManager.ProgressListener() {
                                @Override
                                public void onProgress(
                                        final String stage, final int percent,
                                        final long downloadedBytes, final long totalBytes) {
                                    runOnUiThread(new Runnable() {
                                        @Override
                                        public void run() {
                                            if (isFinishing() || isDestroyed() || voiceModelStatusText == null) return;
                                            long mbDone = downloadedBytes / (1024L * 1024L);
                                            long mbTotal = totalBytes > 0 ? (totalBytes / (1024L * 1024L)) : 0;
                                            String sizeInfo = mbTotal > 0 ? (" " + mbDone + "/" + mbTotal + " MB") : "";
                                            voiceModelStatusText.setText(stage + "：" + percent + "%" + sizeInfo);
                                        }
                                    });
                                }
                            });
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || isDestroyed()) return;
                            Toast.makeText(SetupActivity.this, "离线模型下载完成，可断网本地转写！", Toast.LENGTH_LONG).show();
                            updateVoiceUi();
                            VoiceTranscriber.triggerPendingTranscription(SetupActivity.this, VoiceStore.todayString());
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (isFinishing() || isDestroyed()) return;
                            Toast.makeText(SetupActivity.this, "模型下载未完成：" + e.getMessage(), Toast.LENGTH_LONG).show();
                            updateVoiceUi();
                        }
                    });
                }
            }
        }, "arkmind-asr-download").start();
    }

    private void confirmWipeRecentVoice() {
        LinearLayout card = UiStyle.createDialogCard(this, "抹除最近 5 分钟录音", "隐私保护");
        final android.app.AlertDialog[] holder = new android.app.AlertDialog[1];
        TextView msg = makeVoiceBodyText("将永久删除最近 5 分钟内的原音频和转写文字，删除后不可恢复。");
        msg.setTextColor(UiStyle.TEXT_SECONDARY);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.setMargins(0, 0, 0, dp(14));
        card.addView(msg, mlp);
        Button okBtn = UiStyle.createPrimaryButton(this, "确认彻底抹除");
        okBtn.setBackground(UiStyle.rippleRounded(this, UiStyle.ERR_TEXT, 0, 0, 12, UiStyle.PRIMARY_RIPPLE));
        okBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                int removed = VoiceStore.deleteRecentMinutes(SetupActivity.this, 5);
                Toast.makeText(SetupActivity.this, "已彻底抹除 " + removed + " 段录音", Toast.LENGTH_SHORT).show();
                updateVoiceUi();
                if (holder[0] != null) holder[0].dismiss();
            }
        });
        card.addView(okBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        holder[0] = UiStyle.showCardDialog(this, card);
    }

    private void runVoiceSummaryAndSyncNow() {
        setBusy(true);
        new Thread(new Runnable() {
            @Override
            public void run() {
                final UploadJob.SyncResult res = VoiceTranscriber.generateAndSyncDailyVoiceSummary(
                        SetupActivity.this, VoiceStore.todayString(), true);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        setBusy(false);
                        Toast.makeText(SetupActivity.this, res.message, Toast.LENGTH_LONG).show();
                        updateVoiceUi();
                    }
                });
            }
        }, "arkmind-voice-sync").start();
    }

    private void updateVoiceUi() {
        if (voiceStatusText == null || voiceToggleBtn == null) return;
        AppConfig cfg = AppConfig.get(this);
        String today = VoiceStore.todayString();
        if (selectedVoiceDay == null || selectedVoiceDay.isEmpty()) selectedVoiceDay = today;
        if (voiceDayLabel != null) {
            voiceDayLabel.setText(selectedVoiceDay.equals(today) ? (today + "（今天）") : selectedVoiceDay);
        }
        List<VoiceStore.Segment> segments = (voiceSearchQuery != null && !voiceSearchQuery.isEmpty())
                ? VoiceStore.searchSegments(this, voiceSearchQuery)
                : VoiceStore.loadSegments(this, selectedVoiceDay);
        String activeTopicNow = VoiceCaptureService.getActiveTopic();
        if (voiceTopicTileLabel != null) {
            voiceTopicTileLabel.setText(activeTopicNow.isEmpty() ? "专题录音" : ("结束：" + activeTopicNow));
        }
        if (voiceTopicBtn != null) {
            voiceTopicBtn.setText(activeTopicNow.isEmpty() ? "🎯 开启专题录音" : ("结束专题：" + activeTopicNow));
        }
        refreshSettingsHealthBar();
        int doneCnt = 0;
        int pendingCnt = 0;
        for (VoiceStore.Segment s : segments) {
            if (VoiceStore.STATUS_DONE.equals(s.status)) doneCnt++;
            else pendingCnt++;
        }

        boolean running = VoiceCaptureService.isRunning();
        StringBuilder sb = new StringBuilder();
        sb.append(running ? "状态：🎙️ 全天收音运行中" : "状态：未开启");
        if (running) {
            sb.append(VoiceCaptureService.isUsingSileroVad() ? "（Silero VAD）" : "（轻量 VAD）");
        }
        sb.append(" · 今日已录 ").append(segments.size()).append(" 段（已转写 ").append(doneCnt)
                .append(pendingCnt > 0 ? (" / 待转写 " + pendingCnt) : "").append("）");
        String last = cfg.getVoiceLastStatus();
        if (!last.isEmpty()) {
            sb.append("\n").append(last);
        }
        voiceStatusText.setText(sb.toString());
        voiceToggleBtn.setText(running ? "停止全天收音" : "开启全天收音");
        if (voiceLivePill != null) {
            if (running) {
                voiceLivePill.setText(VoiceCaptureService.isUsingSileroVad() ? "● Silero VAD 运行中" : "● 收音运行中");
                voiceLivePill.setTextColor(UiStyle.OK_TEXT);
                voiceLivePill.setBackground(UiStyle.rounded(this, UiStyle.OK_BG, UiStyle.OK_BORDER, 1, 10));
            } else {
                voiceLivePill.setText("未开启");
                voiceLivePill.setTextColor(UiStyle.TEXT_SECONDARY);
                voiceLivePill.setBackground(UiStyle.rounded(this, UiStyle.BG_SUBTLE, UiStyle.BORDER, 1, 10));
            }
        }

        if (voiceModelStatusText != null && !VoiceModelManager.isDownloading()) {
            voiceModelStatusText.setText(VoiceModelManager.statusSummary(this));
        }
        if (voiceDownloadModelBtn != null) {
            if (VoiceModelManager.isDownloading()) {
                voiceDownloadModelBtn.setText("取消下载");
            } else if (VoiceModelManager.areAllModelsReady(this)) {
                voiceDownloadModelBtn.setText("模型已就绪");
            } else {
                voiceDownloadModelBtn.setText("一键下载离线模型");
            }
        }

        // Update 24-hour activity chart & KPI stat strip
        int[] hourly = new int[24];
        long totalMs = 0L;
        java.util.Set<String> spkSet = new java.util.HashSet<String>();
        java.util.Calendar cal = java.util.Calendar.getInstance();
        for (VoiceStore.Segment seg : segments) {
            totalMs += Math.max(0L, seg.durationMs);
            if (seg.speaker != null && !seg.speaker.trim().isEmpty()) {
                spkSet.add(seg.speaker.trim());
            }
            if (seg.timestampMs > 0L) {
                cal.setTimeInMillis(seg.timestampMs);
                int hr = cal.get(java.util.Calendar.HOUR_OF_DAY);
                if (hr >= 0 && hr < 24) hourly[hr]++;
            }
        }
        if (voiceStatSegments != null) voiceStatSegments.setText(segments.size() + " 段");
        if (voiceStatMinutes != null) {
            long mins = (totalMs + 30_000L) / 60_000L;
            if (mins == 0 && totalMs > 0) voiceStatMinutes.setText("<1 分");
            else voiceStatMinutes.setText(mins + " 分");
        }
        if (voiceStatSpeakers != null) {
            int knownPeople = VoiceprintStore.listSpeakerNames(this).size();
            voiceStatSpeakers.setText(Math.max(spkSet.size(), knownPeople) + " 人");
        }
        if (voiceHourlyChart != null) {
            voiceHourlyChart.setValues(hourly, "开启收音后自动绘制 24 小时活跃图");
        }
        if (voiceChartMetaText != null) {
            voiceChartMetaText.setText(selectedVoiceDay.equals(today) ? "今日 24 小时" : (selectedVoiceDay + " 分布"));
        }

        renderVoiceTimeline(selectedVoiceDay, segments);
    }

    private void renderVoiceTimeline(final String day, List<VoiceStore.Segment> segments) {
        if (voiceTimelineContainer == null) return;
        voiceTimelineContainer.removeAllViews();
        if (segments == null || segments.isEmpty()) {
            if (voiceHourFilterBar != null) voiceHourFilterBar.setVisibility(View.GONE);
            voiceTimelineContainer.addView(UiStyle.createEmptyState(
                    this, "暂无语音片段", "先下载本机离线模型，开启全天收音或点「导入音频」即可开始记录。"));
            return;
        }

        final List<VoiceStore.Segment> filtered = new ArrayList<VoiceStore.Segment>();
        if (selectedVoiceHour >= 0 && selectedVoiceHour < 24) {
            java.util.Calendar cal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("Asia/Shanghai"));
            for (VoiceStore.Segment s : segments) {
                cal.setTimeInMillis(s.timestampMs);
                if (cal.get(java.util.Calendar.HOUR_OF_DAY) == selectedVoiceHour) {
                    filtered.add(s);
                }
            }
            if (voiceHourFilterBar != null && voiceHourFilterText != null) {
                String hrStr = (selectedVoiceHour < 10 ? "0" : "") + selectedVoiceHour;
                voiceHourFilterText.setText("已筛选 " + hrStr + ":00 - " + hrStr + ":59（共 " + filtered.size() + " 条）");
                voiceHourFilterBar.setVisibility(View.VISIBLE);
            }
            if (filtered.isEmpty()) {
                String hrStr = (selectedVoiceHour < 10 ? "0" : "") + selectedVoiceHour;
                voiceTimelineContainer.addView(UiStyle.createEmptyState(
                        this,
                        hrStr + ":00 时段暂无录音",
                        "点击上方 24 小时柱状图其他有记录的时段，或点击「显示全天」查看全部。"));
                return;
            }
        } else {
            if (voiceHourFilterBar != null) voiceHourFilterBar.setVisibility(View.GONE);
            filtered.addAll(segments);
        }

        // When a specific hour is selected, show ALL segments in that hour;
        // when viewing whole day, show up to voiceVisibleLimit with "Load More / Show All" controls.
        int maxToShow = (selectedVoiceHour >= 0) ? filtered.size() : Math.min(filtered.size(), Math.max(40, voiceVisibleLimit));
        int shown = 0;
        for (int i = filtered.size() - 1; i >= 0 && shown < maxToShow; i--) {
            final VoiceStore.Segment seg = filtered.get(i);
            shown++;
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(12), dp(10), dp(12), dp(10));
            card.setBackground(UiStyle.rounded(
                    this,
                    seg.pinned ? UiStyle.PRIMARY_SOFT : UiStyle.BG_SUBTLE,
                    seg.pinned ? UiStyle.PRIMARY_BORDER : UiStyle.BORDER,
                    1, 14));

            // Top row: Circular Speaker Avatar + Clock/Duration/Tags
            LinearLayout headRow = new LinearLayout(this);
            headRow.setOrientation(LinearLayout.HORIZONTAL);
            headRow.setGravity(Gravity.CENTER_VERTICAL);

            boolean hasSpk = seg.speaker != null && !seg.speaker.trim().isEmpty();
            String avatarChar = hasSpk ? seg.speaker.trim().substring(0, 1) : (seg.mediaPlayback ? "📺" : "🎙");
            TextView avatar = new TextView(this);
            avatar.setText(avatarChar);
            avatar.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            avatar.setTypeface(Typeface.DEFAULT_BOLD);
            avatar.setGravity(Gravity.CENTER);
            avatar.setTextColor(hasSpk ? 0xFFFFFFFF : UiStyle.TEXT_SECONDARY);
            avatar.setBackground(UiStyle.rounded(
                    this,
                    hasSpk ? ("我".equals(seg.speaker.trim()) ? UiStyle.PRIMARY : UiStyle.OK_TEXT) : UiStyle.BG_CARD,
                    hasSpk ? 0 : UiStyle.BORDER, hasSpk ? 0 : 1, 13));
            LinearLayout.LayoutParams avlp = new LinearLayout.LayoutParams(dp(26), dp(26));
            avlp.setMargins(0, 0, dp(8), 0);
            headRow.addView(avatar, avlp);

            int sec = Math.max(1, (seg.durationMs + 500) / 1000);
            String dayPrefix = (voiceSearchQuery != null && !voiceSearchQuery.isEmpty() && seg.day != null && !seg.day.isEmpty())
                    ? (seg.day + " ") : "";
            StringBuilder meta = new StringBuilder();
            if (hasSpk) meta.append(seg.speaker.trim()).append(" · ");
            meta.append(dayPrefix).append(VoiceStore.formatClockTime(seg.timestampMs)).append(" · ").append(sec).append("s");
            if (seg.topic != null && !seg.topic.isEmpty()) meta.append(" · 🎯").append(seg.topic);
            if (seg.mediaPlayback) meta.append(" · 📺外放");
            if (seg.pinned) meta.append(" · 📌重点");
            if (seg.starred) meta.append(" · ★");
            if (seg.edited) meta.append(" · 已修正");
            TextView metaTv = UiStyle.createSubtleText(this, meta.toString());
            metaTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            headRow.addView(metaTv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            card.addView(headRow);

            String displayTxt;
            if (VoiceStore.STATUS_DONE.equals(seg.status)) {
                displayTxt = seg.text;
            } else if (VoiceStore.STATUS_ERROR.equals(seg.status)) {
                displayTxt = "（待重试：" + seg.errorMsg + "）";
            } else {
                displayTxt = "（正在离线转写...）";
            }
            TextView bodyTv = makeVoiceBodyText(displayTxt);
            bodyTv.setLineSpacing(dp(2), 1f);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.setMargins(0, dp(6), 0, dp(8));
            card.addView(bodyTv, blp);

            LinearLayout actions = new LinearLayout(this);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            if (seg.audioPath != null && !seg.audioPath.isEmpty() && new java.io.File(seg.audioPath).isFile()) {
                TextView playChip = makeVoiceMiniChip("▶ 回听", new View.OnClickListener() {
                    @Override public void onClick(View v) { playVoiceClip(seg.audioPath); }
                });
                playChip.setTextColor(UiStyle.PRIMARY_TEXT);
                actions.addView(playChip);
            }
            final String segDay = (seg.day != null && !seg.day.isEmpty()) ? seg.day : day;
            actions.addView(makeVoiceMiniChip(
                    hasSpk ? ("👤 " + seg.speaker.trim()) : "👤 认人",
                    new View.OnClickListener() {
                        @Override public void onClick(View v) { showAssignSpeakerDialog(segDay, seg); }
                    }));
            actions.addView(makeVoiceMiniChip("改字", new View.OnClickListener() {
                @Override public void onClick(View v) { showEditVoiceTextDialog(segDay, seg); }
            }));
            actions.addView(makeVoiceMiniChip(seg.starred ? "★已标" : "☆标星", new View.OnClickListener() {
                @Override public void onClick(View v) {
                    VoiceStore.toggleStar(SetupActivity.this, segDay, seg.id);
                    updateVoiceUi();
                }
            }));
            TextView delChip = makeVoiceMiniChip("删除", new View.OnClickListener() {
                @Override public void onClick(View v) {
                    VoiceStore.deleteSegment(SetupActivity.this, segDay, seg.id);
                    updateVoiceUi();
                }
            });
            delChip.setTextColor(UiStyle.ERR_TEXT);
            actions.addView(delChip);
            card.addView(actions);

            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.setMargins(0, 0, 0, dp(9));
            voiceTimelineContainer.addView(card, rlp);
        }

        if (selectedVoiceHour < 0 && filtered.size() > maxToShow) {
            final int remaining = filtered.size() - maxToShow;
            LinearLayout moreRow = new LinearLayout(this);
            moreRow.setOrientation(LinearLayout.HORIZONTAL);
            moreRow.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams mrlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            mrlp.setMargins(0, dp(4), 0, dp(4));

            TextView loadMoreBtn = makeVoiceMiniChip("展开更多（剩余 " + remaining + " 条）", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    voiceVisibleLimit += 60;
                    updateVoiceUi();
                }
            });
            loadMoreBtn.setTextColor(UiStyle.PRIMARY_TEXT);
            moreRow.addView(loadMoreBtn);

            TextView showAllBtn = makeVoiceMiniChip("显示全天全部（" + filtered.size() + " 条）", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    voiceVisibleLimit = filtered.size() + 100;
                    updateVoiceUi();
                }
            });
            moreRow.addView(showAllBtn);
            voiceTimelineContainer.addView(moreRow, mrlp);
        }
    }

    private TextView makeVoiceMiniChip(String label, View.OnClickListener listener) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tv.setTextColor(UiStyle.TEXT_PRIMARY);
        tv.setPadding(dp(8), dp(4), dp(8), dp(4));
        tv.setBackground(UiStyle.rippleRounded(this, UiStyle.BG_CARD, UiStyle.BORDER, 1, 9, UiStyle.PRIMARY_RIPPLE));
        tv.setOnClickListener(listener);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, dp(6), 0);
        tv.setLayoutParams(lp);
        return tv;
    }

    private void playVoiceClip(String audioPath) {
        stopVoicePlayback();
        try {
            voicePlayer = new MediaPlayer();
            voicePlayer.setDataSource(audioPath);
            voicePlayer.setOnCompletionListener(new MediaPlayer.OnCompletionListener() {
                @Override
                public void onCompletion(MediaPlayer mp) {
                    stopVoicePlayback();
                }
            });
            voicePlayer.prepare();
            voicePlayer.start();
            Toast.makeText(this, "正在回听原声...", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            stopVoicePlayback();
            Toast.makeText(this, "无法播放该录音：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void stopVoicePlayback() {
        if (voicePlayer != null) {
            try { voicePlayer.stop(); } catch (Exception ignored) {}
            try { voicePlayer.release(); } catch (Exception ignored) {}
            voicePlayer = null;
        }
    }

    private void showEditVoiceTextDialog(final String day, final VoiceStore.Segment seg) {
        final EditText input = new EditText(this);
        input.setText(seg.text);
        input.setSelection(input.getText().length());
        new AlertDialog.Builder(this)
                .setTitle("修正语音原话")
                .setView(input)
                .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        VoiceStore.updateText(SetupActivity.this, day, seg.id, input.getText().toString());
                        updateVoiceUi();
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private TextView makeVoiceBodyText(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tv.setTextColor(UiStyle.TEXT_PRIMARY);
        return tv;
    }

    private void shiftSelectedVoiceDay(int delta) {
        List<String> days = VoiceStore.listAvailableDays(this);
        if (days.isEmpty()) return;
        String cur = (selectedVoiceDay == null || selectedVoiceDay.isEmpty())
                ? VoiceStore.todayString() : selectedVoiceDay;
        int idx = days.indexOf(cur);
        if (idx < 0) idx = days.size() - 1;
        int next = idx + delta;
        if (next < 0) next = 0;
        if (next >= days.size()) next = days.size() - 1;
        selectedVoiceDay = days.get(next);
        selectedVoiceHour = -1;
        voiceVisibleLimit = 40;
        if (voiceHourlyChart != null) voiceHourlyChart.setSelectedIndex(-1);
        voiceSearchQuery = "";
        if (voiceSearchInput != null) voiceSearchInput.setText("");
        updateVoiceUi();
    }

    private void onToggleVoiceTopic() {
        final String active = VoiceCaptureService.getActiveTopic();
        if (!active.isEmpty()) {
            new AlertDialog.Builder(this)
                    .setTitle("结束专题：「" + active + "」")
                    .setMessage("结束后将立即把该专题下的所有原话整理为专题纪要并同步至桌面端。")
                    .setPositiveButton("结束并出纪要", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            VoiceCaptureService.setActiveTopic("");
                            updateVoiceUi();
                            setBusy(true);
                            new Thread(new Runnable() {
                                @Override
                                public void run() {
                                    final UploadJob.SyncResult res = VoiceTranscriber.generateAndSyncTopicMemo(
                                            SetupActivity.this, VoiceStore.todayString(), active);
                                    runOnUiThread(new Runnable() {
                                        @Override
                                        public void run() {
                                            if (isFinishing() || isDestroyed()) return;
                                            setBusy(false);
                                            Toast.makeText(SetupActivity.this, res.message, Toast.LENGTH_LONG).show();
                                            updateVoiceUi();
                                        }
                                    });
                                }
                            }, "arkmind-topic-memo").start();
                        }
                    })
                    .setNegativeButton("仅关闭标签", new DialogInterface.OnClickListener() {
                        @Override
                        public void onClick(DialogInterface dialog, int which) {
                            VoiceCaptureService.setActiveTopic("");
                            updateVoiceUi();
                        }
                    })
                    .show();
            return;
        }
        final String[] presets = new String[]{"会议", "培训", "访谈", "口播", "自定义专题..."};
        new AlertDialog.Builder(this)
                .setTitle("开启专题录音")
                .setItems(presets, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == presets.length - 1) {
                            final EditText et = new EditText(SetupActivity.this);
                            et.setHint("输入专题名称（如：产品评审会）");
                            new AlertDialog.Builder(SetupActivity.this)
                                    .setTitle("自定义专题名称")
                                    .setView(et)
                                    .setPositiveButton("开始", new DialogInterface.OnClickListener() {
                                        @Override
                                        public void onClick(DialogInterface d, int w) {
                                            String name = et.getText().toString().trim();
                                            if (!name.isEmpty()) {
                                                VoiceCaptureService.setActiveTopic(name);
                                                if (!VoiceCaptureService.isRunning()) toggleVoiceCaptureService();
                                                updateVoiceUi();
                                            }
                                        }
                                    })
                                    .setNegativeButton("取消", null)
                                    .show();
                        } else {
                            VoiceCaptureService.setActiveTopic(presets[which]);
                            if (!VoiceCaptureService.isRunning()) toggleVoiceCaptureService();
                            Toast.makeText(SetupActivity.this, "已开启专题：" + presets[which], Toast.LENGTH_SHORT).show();
                            updateVoiceUi();
                        }
                    }
                })
                .show();
    }

    private void showAssignSpeakerDialog(final String day, final VoiceStore.Segment seg) {
        List<String> names = VoiceprintStore.listSpeakerNames(this);
        final List<String> choices = new ArrayList<String>();
        choices.add("我");
        for (String n : names) {
            if (!"我".equals(n)) choices.add(n);
        }
        final String MEDIA_CHOICE = "标记为媒体（外界外放/视频）";
        choices.add(MEDIA_CHOICE);
        choices.add("➕ 新建人物名称...");
        final String[] arr = choices.toArray(new String[0]);
        new AlertDialog.Builder(this)
                .setTitle("指定说话人或来源（自动学习声纹）")
                .setItems(arr, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (MEDIA_CHOICE.equals(arr[which])) {
                            VoiceStore.updateMediaPlayback(SetupActivity.this, day, seg.id, true);
                            updateVoiceUi();
                            refreshHomeDigestAndFeed();
                            Toast.makeText(SetupActivity.this, "已标记为「媒体」（不录入人声声纹）", Toast.LENGTH_SHORT).show();
                        } else if (which == arr.length - 1) {
                            final EditText et = new EditText(SetupActivity.this);
                            et.setHint("输入人物名称（如：老王 / 产品经理）");
                            new AlertDialog.Builder(SetupActivity.this)
                                    .setTitle("新建人物并学习声纹")
                                    .setView(et)
                                    .setPositiveButton("确认学习", new DialogInterface.OnClickListener() {
                                        @Override
                                        public void onClick(DialogInterface d, int w) {
                                            String name = et.getText().toString().trim();
                                            if (!name.isEmpty()) {
                                                assignAndLearnSpeaker(day, seg, name);
                                            }
                                        }
                                    })
                                    .setNegativeButton("取消", null)
                                    .show();
                        } else {
                            assignAndLearnSpeaker(day, seg, arr[which]);
                        }
                    }
                })
                .show();
    }

    private void assignAndLearnSpeaker(final String day, final VoiceStore.Segment seg, final String speakerName) {
        VoiceStore.updateMediaPlayback(this, day, seg.id, false);
        VoiceStore.updateSpeaker(this, day, seg.id, speakerName);
        updateVoiceUi();
        refreshHomeDigestAndFeed();
        if (seg.audioPath == null || seg.audioPath.isEmpty() || !new java.io.File(seg.audioPath).isFile()) {
            Toast.makeText(this, "已标记为「" + speakerName + "」（该片段无原音频，未提取声纹）", Toast.LENGTH_SHORT).show();
            return;
        }
        new Thread(new Runnable() {
            @Override
            public void run() {
                float[] emb = SherpaOnnxEngine.extractSpeakerEmbedding(SetupActivity.this, new java.io.File(seg.audioPath));
                final boolean learned = (emb != null && emb.length > 0);
                int autoMatched = 0;
                if (learned) {
                    VoiceprintStore.enrollSample(SetupActivity.this, speakerName, emb);
                    autoMatched = VoiceprintClusterStore.reconcileWithKnownProfiles(SetupActivity.this);
                }
                final int finalAutoMatched = autoMatched;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        if (finalAutoMatched > 0) {
                            updateVoiceUi();
                            refreshTodoList();
                        }
                        Toast.makeText(SetupActivity.this,
                                learned
                                        ? (finalAutoMatched > 0
                                                ? ("已学会「" + speakerName + "」声纹，并自动归并识别了 " + finalAutoMatched + " 条历史录音")
                                                : ("已学会「" + speakerName + "」的声纹，后续将自动识别"))
                                        : ("已标记为「" + speakerName + "」（请先下载 CAM++ 声纹模型或选≥1秒片段）"),
                                Toast.LENGTH_LONG).show();
                    }
                });
            }
        }, "arkmind-spk-learn").start();
    }

    private void renderVoiceClusterClaimCards(List<VoiceprintClusterStore.UnknownCluster> clusters) {
        if (todoListContainer == null || clusters == null || clusters.isEmpty()) return;
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView hdrTv = new TextView(this);
        hdrTv.setText("🎙 声纹待认领（" + clusters.size() + " 位未识别声音 · 认领后自动学习并批量回填）");
        hdrTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        hdrTv.setTypeface(Typeface.DEFAULT_BOLD);
        hdrTv.setTextColor(UiStyle.PRIMARY_TEXT);
        header.addView(hdrTv);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.setMargins(0, 0, 0, dp(8));
        todoListContainer.addView(header, hlp);

        int maxCards = Math.min(clusters.size(), 5);
        for (int i = 0; i < maxCards; i++) {
            final VoiceprintClusterStore.UnknownCluster cluster = clusters.get(i);
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(12), dp(11), dp(12), dp(11));
            card.setBackground(UiStyle.rounded(this, UiStyle.PRIMARY_SOFT, UiStyle.PRIMARY_BORDER, 1, 14));

            final String suggestedName = cluster.topSuggestedName();
            boolean hasSuggestion = !suggestedName.isEmpty();

            TextView titleTv = new TextView(this);
            if (hasSuggestion) {
                String reason = (cluster.hintReason != null && !cluster.hintReason.isEmpty())
                        ? (" · " + cluster.hintReason) : "";
                titleTv.setText("疑似「" + suggestedName + "」的声音？（" + cluster.samples.size() + " 条" + reason + "）");
            } else {
                titleTv.setText("这是谁的声音？ · 已自动合并 " + cluster.samples.size() + " 条同声录音");
            }
            titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            titleTv.setTypeface(Typeface.DEFAULT_BOLD);
            titleTv.setTextColor(UiStyle.TEXT_PRIMARY);
            card.addView(titleTv);

            TextView quoteTv = UiStyle.createSubtleText(this,
                    "「" + cluster.bestPreviewExcerpt() + "」 · 最近 " + VoiceStore.formatClockTime(cluster.lastSeenMs));
            quoteTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            qlp.setMargins(0, dp(4), 0, dp(9));
            card.addView(quoteTv, qlp);

            LinearLayout actions = new LinearLayout(this);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            if (hasSuggestion) {
                TextView quickConfirmBtn = makeVoiceMiniChip("✓ 确认是" + suggestedName, new View.OnClickListener() {
                    @Override public void onClick(View v) { claimVoiceClusterAsync(cluster.id, suggestedName); }
                });
                quickConfirmBtn.setTextColor(0xFFFFFFFF);
                quickConfirmBtn.setBackground(UiStyle.rounded(this, UiStyle.OK_TEXT, 0, 0, 14));
                actions.addView(quickConfirmBtn);
            }
            final String previewAudio = cluster.bestPreviewAudioPath();
            if (!previewAudio.isEmpty()) {
                TextView playBtn = makeVoiceMiniChip("▶ 试听", new View.OnClickListener() {
                    @Override public void onClick(View v) { playVoiceClip(previewAudio); }
                });
                playBtn.setTextColor(UiStyle.PRIMARY_TEXT);
                actions.addView(playBtn);
            }

            TextView claimBtn = makeVoiceMiniChip(hasSuggestion ? "换个人名" : "👤 认领人名", new View.OnClickListener() {
                @Override public void onClick(View v) { showClaimVoiceClusterDialog(cluster); }
            });
            if (!hasSuggestion) {
                claimBtn.setTextColor(0xFFFFFFFF);
                claimBtn.setBackground(UiStyle.rounded(this, UiStyle.PRIMARY, 0, 0, 14));
            }
            actions.addView(claimBtn);

            TextView ignoreBtn = makeVoiceMiniChip("外放/忽略", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    VoiceprintClusterStore.dismissCluster(SetupActivity.this, cluster.id, true);
                    refreshTodoList();
                    updateVoiceUi();
                    Toast.makeText(SetupActivity.this, "已归为外放/忽略，不再提示该声音", Toast.LENGTH_SHORT).show();
                }
            });
            ignoreBtn.setTextColor(UiStyle.TEXT_MUTED);
            actions.addView(ignoreBtn);

            card.addView(actions);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.setMargins(0, 0, 0, dp(9));
            todoListContainer.addView(card, clp);
        }
    }

    private void showClaimVoiceClusterDialog(final VoiceprintClusterStore.UnknownCluster cluster) {
        List<String> names = VoiceprintStore.listSpeakerNames(this);
        final List<String> choices = new ArrayList<String>();
        choices.add("我");
        for (String n : names) {
            if (!"我".equals(n)) choices.add(n);
        }
        final String NEW_PERSON = "➕ 输入新人名并建立声纹...";
        choices.add(NEW_PERSON);
        final String[] arr = choices.toArray(new String[0]);

        new AlertDialog.Builder(this)
                .setTitle("确认说话人（将合并学习 " + cluster.samples.size() + " 条录音）")
                .setItems(arr, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (NEW_PERSON.equals(arr[which])) {
                            final EditText et = new EditText(SetupActivity.this);
                            et.setHint("输入人名（如：老王 / 妈妈 / 产品经理）");
                            new AlertDialog.Builder(SetupActivity.this)
                                    .setTitle("新建人物并自动学习声纹")
                                    .setView(et)
                                    .setPositiveButton("确认认领", new DialogInterface.OnClickListener() {
                                        @Override
                                        public void onClick(DialogInterface d, int w) {
                                            String name = et.getText().toString().trim();
                                            if (!name.isEmpty()) {
                                                claimVoiceClusterAsync(cluster.id, name);
                                            }
                                        }
                                    })
                                    .setNegativeButton("取消", null)
                                    .show();
                        } else {
                            claimVoiceClusterAsync(cluster.id, arr[which]);
                        }
                    }
                })
                .show();
    }

    private void claimVoiceClusterAsync(final String clusterId, final String speakerName) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                final VoiceprintClusterStore.ClaimResult res =
                        VoiceprintClusterStore.claimCluster(SetupActivity.this, clusterId, speakerName);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        refreshTodoList();
                        updateVoiceUi();
                        refreshHomeDigestAndFeed();
                        Toast.makeText(
                                SetupActivity.this,
                                "已将 " + res.labeledSegments + " 条录音归入「" + speakerName
                                        + "」，并录入 " + res.enrolledSamples + " 组声纹样本持续优化识别",
                                Toast.LENGTH_LONG).show();
                    }
                });
            }
        }, "arkmind-cluster-claim").start();
    }

    private void showVoiceprintManagerDialog() {
        final List<VoiceprintStore.SpeakerProfile> profiles = VoiceprintStore.loadProfiles(this);
        LinearLayout card = UiStyle.createDialogCard(
                this, "本机人物声纹库", profiles.size() + " 位人物");
        final android.app.AlertDialog[] holder = new android.app.AlertDialog[1];

        Button importBtn = UiStyle.createPrimaryButton(this, "导入声纹（支持 .zip 压缩包）");
        UiStyle.setLeadingIcon(this, importBtn, "download", 17, 0xFFFFFFFF);
        importBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (holder[0] != null) holder[0].dismiss();
                launchVoiceprintImportPicker();
            }
        });
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.setMargins(0, 0, 0, dp(10));
        card.addView(importBtn, ilp);

        if (profiles.isEmpty()) {
            card.addView(UiStyle.createEmptyState(
                    this,
                    "还没有已学习的声纹",
                    "可点击上方「导入声纹」直接导入 .zip 声纹包；或在原话时间轴里点「👤 认人」，系统会自动用 CAM++ 学习该人物声纹。"));
            holder[0] = UiStyle.showCardDialog(this, card);
            return;
        }

        LinearLayout listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        for (final VoiceprintStore.SpeakerProfile prof : profiles) {
            LinearLayout row = UiStyle.createSettingsCategoryRow(
                    this, "👤", UiStyle.PRIMARY_SOFT,
                    prof.name,
                    "已学习 " + prof.embeddings.size() + " 条声纹特征向量",
                    "管理", true,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            if (holder[0] != null) holder[0].dismiss();
                            showEditSpeakerProfileDialog(prof.name);
                        }
                    });
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.setMargins(0, 0, 0, dp(8));
            listBox.addView(row, rlp);
        }
        ScrollView sv = new ScrollView(this);
        sv.addView(listBox);
        card.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.min(dp(280), dp(72 * profiles.size() + 12))));
        holder[0] = UiStyle.showCardDialog(this, card);
    }

    private void showEditSpeakerProfileDialog(final String oldName) {
        LinearLayout card = UiStyle.createDialogCard(this, "管理人物声纹", oldName);
        final android.app.AlertDialog[] holder = new android.app.AlertDialog[1];
        final EditText et = UiStyle.createStyledInput(this, "输入新的人物名称");
        et.setText(oldName);
        et.setSingleLine(true);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        elp.setMargins(0, 0, 0, dp(12));
        card.addView(et, elp);

        Button saveBtn = UiStyle.createPrimaryButton(this, "保存新名称");
        saveBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String nn = et.getText().toString().trim();
                if (!nn.isEmpty() && !nn.equals(oldName)) {
                    VoiceprintStore.renameSpeaker(SetupActivity.this, oldName, nn);
                    Toast.makeText(SetupActivity.this, "已改名为：" + nn, Toast.LENGTH_SHORT).show();
                    updateVoiceUi();
                }
                if (holder[0] != null) holder[0].dismiss();
            }
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.setMargins(0, 0, 0, dp(8));
        card.addView(saveBtn, slp);

        Button delBtn = UiStyle.createTonalButton(this, "删除该人物声纹");
        delBtn.setTextColor(UiStyle.ERR_TEXT);
        delBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                VoiceprintStore.deleteSpeaker(SetupActivity.this, oldName);
                Toast.makeText(SetupActivity.this, "已删除人物声纹：" + oldName, Toast.LENGTH_SHORT).show();
                updateVoiceUi();
                if (holder[0] != null) holder[0].dismiss();
            }
        });
        card.addView(delBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        holder[0] = UiStyle.showCardDialog(this, card);
    }

    private void showVoiceHotwordsDialog() {
        LinearLayout card = UiStyle.createDialogCard(this, "热词与同音纠错", "转写后自动替换");
        final android.app.AlertDialog[] holder = new android.app.AlertDialog[1];
        final EditText et = UiStyle.createStyledInput(this, "每行一条，例如：\n套声=涛声\n阿克迈=ArkMind");
        et.setMinLines(5);
        et.setGravity(Gravity.TOP | Gravity.START);
        et.setText(AppConfig.get(this).getVoiceHotwords());
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        elp.setMargins(0, 0, 0, dp(12));
        card.addView(et, elp);

        Button saveBtn = UiStyle.createPrimaryButton(this, "保存纠错规则");
        saveBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                AppConfig.get(SetupActivity.this).setVoiceHotwords(et.getText().toString());
                Toast.makeText(SetupActivity.this, "已保存热词纠错规则", Toast.LENGTH_SHORT).show();
                if (holder[0] != null) holder[0].dismiss();
            }
        });
        card.addView(saveBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        holder[0] = UiStyle.showCardDialog(this, card);
    }

    private void launchVoiceprintImportPicker() {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("*/*");
            intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                    "application/zip",
                    "application/x-zip-compressed",
                    "application/octet-stream",
                    "application/json"
            });
            startActivityForResult(intent, REQ_PICK_VOICEPRINT_IMPORT);
        } catch (Exception e) {
            Toast.makeText(this, "无法打开文件选择器：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void importVoiceprintFromUri(final android.net.Uri uri, final String passphrase) {
        Toast.makeText(this, "正在解析并导入声纹...", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override public void run() {
                final VoiceprintImporter.ImportResult res =
                        VoiceprintImporter.importFromUri(SetupActivity.this, uri, passphrase);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        if (res.needPassphrase) {
                            showVoiceprintPassphraseDialog(uri, res.message);
                            return;
                        }
                        Toast.makeText(SetupActivity.this, res.message, Toast.LENGTH_LONG).show();
                        if (res.ok) {
                            updateVoiceUi();
                            rebuildSettingsCategoryMenu();
                        }
                    }
                });
            }
        }, "arkmind-voiceprint-import").start();
    }

    private void showVoiceprintPassphraseDialog(final android.net.Uri uri, String hintMsg) {
        LinearLayout card = UiStyle.createDialogCard(this, "导入声纹 · 输入解密口令", "已加密");
        final android.app.AlertDialog[] holder = new android.app.AlertDialog[1];
        TextView tip = makeVoiceBodyText(hintMsg == null || hintMsg.isEmpty()
                ? "该声纹压缩包已开启加密，请输入导出时设置的口令：" : hintMsg);
        tip.setTextColor(UiStyle.TEXT_SECONDARY);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.setMargins(0, 0, 0, dp(10));
        card.addView(tip, tlp);

        final EditText pwInput = UiStyle.createStyledInput(this, "请输入口令");
        pwInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        pwInput.setSingleLine(true);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.setMargins(0, 0, 0, dp(12));
        card.addView(pwInput, plp);

        Button goBtn = UiStyle.createPrimaryButton(this, "解密并导入声纹");
        goBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                String pw = pwInput.getText().toString();
                if (pw.isEmpty()) return;
                if (holder[0] != null) holder[0].dismiss();
                importVoiceprintFromUri(uri, pw);
            }
        });
        card.addView(goBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        holder[0] = UiStyle.showCardDialog(this, card);
    }

    private void refreshSettingsHealthBar() {
        if (settingsHealthRow == null) return;
        settingsHealthRow.removeAllViews();
        AppConfig cfg = AppConfig.get(this);

        boolean voiceOn = VoiceCaptureService.isRunning();
        addHealthPill(voiceOn ? "🎙️ 收音中" : "🎙️ 收音未开", voiceOn, new View.OnClickListener() {
            @Override public void onClick(View v) {
                switchTab(TAB_RECORD);
                switchRecordSubTab(SUBTAB_VOICE);
            }
        });

        boolean modelsOk = VoiceModelManager.areAllModelsReady(this);
        addHealthPill(modelsOk ? "🧠 离线模型就绪" : "🧠 模型待下载", modelsOk, new View.OnClickListener() {
            @Override public void onClick(View v) {
                switchTab(TAB_RECORD);
                switchRecordSubTab(SUBTAB_VOICE);
            }
        });

        boolean notifOk = WeixinListener.enabled(this);
        addHealthPill(notifOk ? "🔔 通知监听正常" : "🔔 通知待授权", notifOk, new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (!WeixinListener.enabled(SetupActivity.this)) {
                    try {
                        startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                    } catch (Exception ignored) {}
                } else {
                    Toast.makeText(SetupActivity.this, "通知监听已开启", Toast.LENGTH_SHORT).show();
                }
            }
        });

        boolean syncOk = cfg.hasAnyActiveSyncTarget();
        addHealthPill(syncOk ? "☁️ 同步已配" : "☁️ 同步未配", syncOk, new View.OnClickListener() {
            @Override public void onClick(View v) {
                switchSettingsSubTab(SUBSET_SYNC);
            }
        });

        addHealthPill("🔋 保活指南", true, new View.OnClickListener() {
            @Override public void onClick(View v) {
                showKeepAliveGuideDialog();
            }
        });
    }

    private void addHealthPill(String label, boolean ok, View.OnClickListener onClick) {
        TextView pill = UiStyle.createPillBadge(
                this, label,
                ok ? UiStyle.OK_BG : UiStyle.WARN_BG,
                ok ? UiStyle.OK_TEXT : UiStyle.WARN_TEXT);
        pill.setOnClickListener(onClick);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, dp(6), 0);
        settingsHealthRow.addView(pill, lp);
    }

    private void showKeepAliveGuideDialog() {
        new AlertDialog.Builder(this)
                .setTitle("后台保活与省电设置指南")
                .setMessage(
                        "为确保全天收音与通知监听不被系统清理，请按手机品牌完成以下 2 步：\n\n"
                        + "1. 电池优化：将 ArkMind 设为「无限制 / 允许后台高耗电」。\n"
                        + "2. 多任务锁定：在最近任务界面下拉锁定 ArkMind 卡片。\n"
                        + "3. 荣耀/华为/小米：在「应用启动管理」中关闭自动管理，开启「允许自启动」与「允许后台活动」。")
                .setPositiveButton("去设置电池优化", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        try {
                            Intent i = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
                            startActivity(i);
                        } catch (Exception e) {
                            try {
                                startActivity(new Intent(Settings.ACTION_SETTINGS));
                            } catch (Exception ignored) {}
                        }
                    }
                })
                .setNegativeButton("知道了", null)
                .show();
    }

    private void applySettingsSearchFilter(String rawQuery) {
        String q = rawQuery == null ? "" : rawQuery.trim().toLowerCase(Locale.ROOT);
        LinearLayout[] pages = new LinearLayout[]{
                settingsVoiceSubPage, settingsCameraSubPage, settingsSyncSubPage, settingsPushSubPage, settingsAiSubPage, settingsSystemSubPage
        };
        if (q.isEmpty()) {
            if (settingsSearchEmptyText != null) settingsSearchEmptyText.setVisibility(View.GONE);
            for (LinearLayout page : pages) {
                if (page == null) continue;
                for (int i = 0; i < page.getChildCount(); i++) {
                    page.getChildAt(i).setVisibility(View.VISIBLE);
                }
            }
            switchSettingsSubTab(SUBSET_MENU);
            return;
        }
        if (settingsMenuContainer != null) settingsMenuContainer.setVisibility(View.GONE);
        if (settingsDetailBarHolder != null) settingsDetailBarHolder.setVisibility(View.GONE);
        int totalMatches = 0;
        for (LinearLayout page : pages) {
            if (page == null) continue;
            int pageMatches = 0;
            for (int i = 0; i < page.getChildCount(); i++) {
                View card = page.getChildAt(i);
                String text = collectViewText(card).toLowerCase(Locale.ROOT);
                boolean hit = text.contains(q);
                card.setVisibility(hit ? View.VISIBLE : View.GONE);
                if (hit) pageMatches++;
            }
            page.setVisibility(pageMatches > 0 ? View.VISIBLE : View.GONE);
            totalMatches += pageMatches;
        }
        if (settingsSearchEmptyText != null) {
            settingsSearchEmptyText.setVisibility(totalMatches == 0 ? View.VISIBLE : View.GONE);
        }
    }

    private static String collectViewText(View v) {
        if (v == null) return "";
        StringBuilder sb = new StringBuilder();
        if (v instanceof TextView) {
            CharSequence t = ((TextView) v).getText();
            if (t != null) sb.append(t).append(' ');
            CharSequence h = ((TextView) v).getHint();
            if (h != null) sb.append(h).append(' ');
        }
        if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                sb.append(collectViewText(vg.getChildAt(i)));
            }
        }
        return sb.toString();
    }

    @Override
    public void onBackPressed() {
        if (currentTab == TAB_SETTINGS && !SUBSET_MENU.equals(selectedSettingsSubTab)) {
            switchSettingsSubTab(SUBSET_MENU);
            return;
        }
        super.onBackPressed();
    }

    private void rebuildSettingsCategoryMenu() {
        if (settingsMenuContainer == null) return;
        settingsMenuContainer.removeAllViews();
        AppConfig cfg = AppConfig.get(this);

        // Group 1: Capture
        settingsMenuContainer.addView(UiStyle.createSectionCaption(this, "采集"));
        int spkCount = VoiceprintStore.listSpeakerNames(this).size();
        boolean voiceReady = VoiceModelManager.areAllModelsReady(this);
        String voiceSub = (VoiceCaptureService.isRunning() ? "收音中" : "未收音")
                + " · " + (voiceReady ? "模型就绪" : "待下载")
                + " · " + spkCount + " 位声纹";
        addSettingsMenuRow(
                "mic", UiStyle.PRIMARY_SOFT, UiStyle.PRIMARY,
                "语音与声纹", voiceSub,
                voiceReady ? "就绪" : "待配", voiceReady,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { switchSettingsSubTab(SUBSET_VOICE); }
                });

        boolean relayOn = VisionRelayService.isRunning();
        String camBoundName = cfg.getVisionBtBoundName();
        String camBoundMac = cfg.getVisionBtBoundMac();
        int camBatPct = cfg.getVisionBtLastBatteryPct();
        VisionDiaryProcessor.TodayCameraStats camToday = VisionDiaryProcessor.getTodayStats(this);
        String camSub;
        if (!camBoundMac.isEmpty()) {
            camSub = (camBoundName.isEmpty() ? "已绑定相机" : camBoundName)
                    + (camBatPct >= 0 ? (" · 电量 " + camBatPct + "%") : "")
                    + " · 今日已收 " + camToday.receivedCount + " 张";
        } else if (relayOn) {
            camSub = "蓝牙免热点接收中 · 端口 " + VisionRelayService.getBoundPort();
        } else {
            camSub = "蓝牙免热点传图 · 端侧提炼每日视觉日记";
        }
        String camBadge = (camBatPct >= 0 && !camBoundMac.isEmpty())
                ? ("电量 " + camBatPct + "%")
                : (relayOn ? "运行中" : "");
        addSettingsMenuRow(
                "camera", UiStyle.ACCENT_PHOTO_BG, UiStyle.ACCENT_PHOTO,
                "随身相机",
                camSub,
                camBadge, relayOn || !camBoundMac.isEmpty(),
                new View.OnClickListener() {
                    @Override public void onClick(View v) { switchSettingsSubTab(SUBSET_CAMERA); }
                });

        // Group 2: Sync & Push
        settingsMenuContainer.addView(UiStyle.createSectionCaption(this, "同步与推送"));
        boolean syncOk = cfg.hasAnyActiveSyncTarget();
        String syncSub = (cfg.hasDesktopApi() ? "局域网已配" : "局域网未配")
                + " · " + (cfg.hasWebdav() ? "坚果云已配" : "坚果云未配")
                + " · " + (!cfg.getWebhookUrl().isEmpty() ? "Webhook已配" : "Webhook未配");
        addSettingsMenuRow(
                "cloud", UiStyle.ACCENT_VITAL_BG, UiStyle.ACCENT_VITAL,
                "同步方式", syncSub,
                syncOk ? "已连通" : "待配", syncOk,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { switchSettingsSubTab(SUBSET_SYNC); }
                });

        boolean whOn = cfg.isWebhookEnabled() && !cfg.getWebhookUrl().isEmpty();
        String pushSubDesc = (cfg.isPushVoiceMergeIntoDigest() ? "语音合入日报" : "通知语音分目录")
                + " · " + (whOn ? "Webhook 已启" : "可配群机器人");
        addSettingsMenuRow(
                "send", UiStyle.ACCENT_MEAL_BG, UiStyle.ACCENT_MEAL,
                "推送设置", pushSubDesc,
                whOn ? "已启用" : "", true,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { switchSettingsSubTab(SUBSET_PUSH); }
                });

        // Group 3: AI
        settingsMenuContainer.addView(UiStyle.createSectionCaption(this, "智能"));
        boolean llmOk = cfg.isLlmEnabled() && cfg.hasLlmCredentials();
        String aiSub = llmOk ? ("当前：" + cfg.getLlmModel()) : "配置总结与识图大模型";
        addSettingsMenuRow(
                "sparkles", UiStyle.ACCENT_TODO_BG, UiStyle.ACCENT_TODO,
                "AI 模型", aiSub,
                llmOk ? "已启用" : "未配", llmOk,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { switchSettingsSubTab(SUBSET_AI); }
                });

        // Group 4: System
        settingsMenuContainer.addView(UiStyle.createSectionCaption(this, "系统"));
        boolean notifOk = WeixinListener.enabled(this);
        addSettingsMenuRow(
                "shield", UiStyle.BG_SUBTLE, UiStyle.TEXT_PRIMARY,
                "系统与更新",
                notifOk ? "监听正常 · 通知源、保活与更新" : "通知未授权 · 点击前往开启",
                notifOk ? "正常" : "需授权", notifOk,
                new View.OnClickListener() {
                    @Override public void onClick(View v) { switchSettingsSubTab(SUBSET_SYSTEM); }
                });
    }

    private void addSettingsMenuRow(
            String iconName, int iconBg, int iconTint, String title, String subtitle,
            String badge, boolean badgeOk, View.OnClickListener onClick) {
        LinearLayout row = UiStyle.createSettingsCategoryRow(
                this, iconName, iconBg, iconTint, title, subtitle, badge, badgeOk, onClick);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(8));
        settingsMenuContainer.addView(row, lp);
    }

    private LinearLayout buildSettingsVoiceSubPage() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        final AppConfig cfg = AppConfig.get(this);

        // Card 1: Offline Models (Silero VAD + SenseVoice + CAM++ Speaker)
        LinearLayout modelCard = UiStyle.createCard(this);
        modelCard.addView(UiStyle.createCardTitle(this, "本机离线模型（免费、录音不出手机）"));
        voiceModelStatusText = UiStyle.createSubtleText(this, VoiceModelManager.statusSummary(this));
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mlp.setMargins(0, dp(4), 0, dp(10));
        modelCard.addView(voiceModelStatusText, mlp);

        LinearLayout.LayoutParams lh1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lh1.setMargins(0, 0, dp(6), 0);
        LinearLayout.LayoutParams lh2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lh2.setMargins(dp(6), 0, 0, 0);

        voiceDownloadModelBtn = UiStyle.createPrimaryButton(this, "一键下载离线模型");
        UiStyle.setLeadingIcon(this, voiceDownloadModelBtn, "download", 17, 0xFFFFFFFF);
        voiceDownloadModelBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { onDownloadOrManageVoiceModels(); }
        });
        modelCard.addView(voiceDownloadModelBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(modelCard, UiStyle.cardParams(this));

        // Card 2: Speaker Voiceprints, Hotwords, Playback & Sleep Behavior
        LinearLayout behavCard = UiStyle.createCard(this);
        behavCard.addView(UiStyle.createCardTitle(this, "声纹认人、外放过滤与夜间睡眠"));

        LinearLayout spkHotRow = new LinearLayout(this);
        spkHotRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams shlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        shlp.setMargins(0, dp(8), 0, dp(10));
        Button spkBtn = UiStyle.createTonalButton(this, "管理人物声纹");
        UiStyle.setLeadingIcon(this, spkBtn, "users", 16, UiStyle.PRIMARY_TEXT);
        spkBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showVoiceprintManagerDialog(); }
        });
        Button hotBtn = UiStyle.createTonalButton(this, "热词纠错规则");
        UiStyle.setLeadingIcon(this, hotBtn, "type", 16, UiStyle.PRIMARY_TEXT);
        hotBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showVoiceHotwordsDialog(); }
        });
        spkHotRow.addView(spkBtn, lh1);
        spkHotRow.addView(hotBtn, lh2);
        behavCard.addView(spkHotRow, shlp);

        Button importVpBtn = UiStyle.createPrimaryButton(this, "导入声纹");
        UiStyle.setLeadingIcon(this, importVpBtn, "download", 17, 0xFFFFFFFF);
        importVpBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { launchVoiceprintImportPicker(); }
        });
        LinearLayout.LayoutParams ivplp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ivplp.setMargins(0, 0, 0, dp(10));
        behavCard.addView(importVpBtn, ivplp);

        // Playback policy row
        LinearLayout pbRow = new LinearLayout(this);
        pbRow.setOrientation(LinearLayout.HORIZONTAL);
        pbRow.setGravity(Gravity.CENTER_VERTICAL);
        pbRow.setPadding(0, dp(6), 0, dp(6));
        TextView pbLbl = makeVoiceBodyText("手机外放声音处理（刷视频/听播客）");
        voicePlaybackPolicyValue = UiStyle.createPillBadge(
                this, formatPlaybackPolicy(cfg.getVoicePlaybackPolicy()),
                UiStyle.PRIMARY_SOFT, UiStyle.PRIMARY_TEXT);
        pbRow.addView(pbLbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        pbRow.addView(voicePlaybackPolicyValue);
        pbRow.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showPlaybackPolicyDialog(); }
        });
        behavCard.addView(pbRow);
        behavCard.addView(UiStyle.createHairline(this, 4, 4));

        // Night quiet hours switch
        LinearLayout quietRow = new LinearLayout(this);
        quietRow.setOrientation(LinearLayout.HORIZONTAL);
        quietRow.setGravity(Gravity.CENTER_VERTICAL);
        quietRow.addView(makeVoiceBodyText("夜间静默时段（23:00–07:00 自动停录）"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        voiceQuietSwitch = new Switch(this);
        UiStyle.styleSwitch(this, voiceQuietSwitch);
        voiceQuietSwitch.setChecked(cfg.isVoiceQuietEnabled());
        voiceQuietSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean isChecked) {
                AppConfig.get(SetupActivity.this).setVoiceQuietEnabled(isChecked);
            }
        });
        quietRow.addView(voiceQuietSwitch);
        behavCard.addView(quietRow);
        behavCard.addView(UiStyle.createHairline(this, 4, 4));

        // Sleep monitor switch
        LinearLayout sleepRow = new LinearLayout(this);
        sleepRow.setOrientation(LinearLayout.HORIZONTAL);
        sleepRow.setGravity(Gravity.CENTER_VERTICAL);
        sleepRow.addView(makeVoiceBodyText("夜间自动睡眠监测（记鼾声、梦话与声音地图）"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        voiceSleepSwitch = new Switch(this);
        UiStyle.styleSwitch(this, voiceSleepSwitch);
        voiceSleepSwitch.setChecked(cfg.isVoiceSleepMonitorEnabled());
        voiceSleepSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean isChecked) {
                AppConfig.get(SetupActivity.this).setVoiceSleepMonitorEnabled(isChecked);
            }
        });
        sleepRow.addView(voiceSleepSwitch);
        behavCard.addView(sleepRow);
        root.addView(behavCard, UiStyle.cardParams(this));

        // Card 3: Optional Cloud OpenAI-compatible ASR fallback
        LinearLayout cloudCard = UiStyle.createCard(this);
        LinearLayout engineRow = new LinearLayout(this);
        engineRow.setOrientation(LinearLayout.HORIZONTAL);
        engineRow.setGravity(Gravity.CENTER_VERTICAL);
        engineRow.addView(UiStyle.createCardTitle(this, "改用云端转写（可选备选）"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        voiceUseCloudSwitch = new Switch(this);
        UiStyle.styleSwitch(this, voiceUseCloudSwitch);
        boolean isCloud = VoiceTranscriber.ENGINE_CLOUD_OPENAI.equals(cfg.getVoiceAsrMode());
        voiceUseCloudSwitch.setChecked(isCloud);
        engineRow.addView(voiceUseCloudSwitch);
        cloudCard.addView(engineRow);

        voiceCloudBox = new LinearLayout(this);
        voiceCloudBox.setOrientation(LinearLayout.VERTICAL);
        voiceCloudBox.setVisibility(isCloud ? View.VISIBLE : View.GONE);
        voiceCloudUrlInput = UiStyle.addLabeledInput(
                this, voiceCloudBox, "云端转写 Base URL", "https://api.siliconflow.cn/v1",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        voiceCloudUrlInput.setText(cfg.getVoiceCloudBaseUrl());
        voiceCloudModelInput = UiStyle.addLabeledInput(
                this, voiceCloudBox, "转写模型", "FunAudioLLM/SenseVoiceSmall", InputType.TYPE_CLASS_TEXT);
        voiceCloudModelInput.setText(cfg.getVoiceCloudModel());
        voiceCloudKeyInput = UiStyle.addLabeledInput(
                this, voiceCloudBox, "API Key", "sk-...",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        voiceCloudKeyInput.setText(cfg.getVoiceCloudApiKey());
        Button saveCloudBtn = UiStyle.createTonalButton(this, "保存云端转写配置");
        saveCloudBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                AppConfig.get(SetupActivity.this).saveVoiceCloudConfig(
                        voiceCloudUrlInput.getText().toString(),
                        voiceCloudModelInput.getText().toString(),
                        voiceCloudKeyInput.getText().toString());
                Toast.makeText(SetupActivity.this, "已保存云端转写配置", Toast.LENGTH_SHORT).show();
            }
        });
        LinearLayout.LayoutParams sclp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sclp.setMargins(0, dp(8), 0, 0);
        voiceCloudBox.addView(saveCloudBtn, sclp);
        cloudCard.addView(voiceCloudBox);

        voiceUseCloudSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean isChecked) {
                AppConfig.get(SetupActivity.this).setVoiceAsrMode(
                        isChecked ? VoiceTranscriber.ENGINE_CLOUD_OPENAI : VoiceTranscriber.ENGINE_LOCAL_SENSEVOICE);
                voiceCloudBox.setVisibility(isChecked ? View.VISIBLE : View.GONE);
                updateVoiceUi();
            }
        });
        root.addView(cloudCard, UiStyle.cardParams(this));
        return root;
    }

    private static String formatPlaybackPolicy(String policy) {
        if (AppConfig.PLAYBACK_SKIP.equals(policy)) return "不录外放";
        if (AppConfig.PLAYBACK_NORMAL.equals(policy)) return "照常记录";
        return "标出外放";
    }

    private void showPlaybackPolicyDialog() {
        LinearLayout card = UiStyle.createDialogCard(this, "手机外放声音处理", "防混入");
        final android.app.AlertDialog[] holder = new android.app.AlertDialog[1];
        String[][] opts = new String[][]{
                {AppConfig.PLAYBACK_TAG, "照常转写并标出「📺外放」（推荐）", "听播客/看视频也能回顾，但不会混成你自己说的话"},
                {AppConfig.PLAYBACK_SKIP, "检测到外放时跳过不录", "最省电，彻底忽略刷短视频或外放音乐"},
                {AppConfig.PLAYBACK_NORMAL, "按普通声音照常记录", "不做外放区分"}
        };
        for (final String[] opt : opts) {
            LinearLayout row = UiStyle.createSettingsCategoryRow(
                    this, "📺", UiStyle.BG_SUBTLE, opt[1], opt[2], "", true,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            AppConfig.get(SetupActivity.this).setVoicePlaybackPolicy(opt[0]);
                            if (voicePlaybackPolicyValue != null) {
                                voicePlaybackPolicyValue.setText(formatPlaybackPolicy(opt[0]));
                            }
                            if (holder[0] != null) holder[0].dismiss();
                        }
                    });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, 0, dp(8));
            card.addView(row, lp);
        }
        holder[0] = UiStyle.showCardDialog(this, card);
    }

    private void showVoiceAskDialog() {
        LinearLayout card = UiStyle.createDialogCard(this, "AI 问问 · 反查语音记忆", "附原话出处");
        final EditText qInput = UiStyle.createStyledInput(
                this, "例如：上周答应老王什么了？今天会议定了啥？");
        card.addView(qInput, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final TextView answerTv = makeVoiceBodyText("输入问题后点击提问，将跨所有日期搜索原话并给出带时间点的回答。");
        answerTv.setTextColor(UiStyle.TEXT_SECONDARY);
        ScrollView ansScroll = new ScrollView(this);
        ansScroll.addView(answerTv);
        LinearLayout.LayoutParams aslp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(220));
        aslp.setMargins(0, dp(10), 0, dp(10));
        card.addView(ansScroll, aslp);

        final Button askBtn = UiStyle.createPrimaryButton(this, "立即反查");
        UiStyle.setLeadingIcon(this, askBtn, "search", 16, 0xFFFFFFFF);
        card.addView(askBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        UiStyle.showCardDialog(this, card);

        askBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                final String q = qInput.getText().toString().trim();
                if (q.isEmpty()) return;
                askBtn.setEnabled(false);
                answerTv.setTextColor(UiStyle.TEXT_SECONDARY);
                answerTv.setText("正在检索跨日期原话并请 AI 整理...");
                new Thread(new Runnable() {
                    @Override public void run() {
                        final VoiceTranscriber.AskResult res = VoiceTranscriber.askVoiceMemory(SetupActivity.this, q);
                        runOnUiThread(new Runnable() {
                            @Override public void run() {
                                if (isFinishing() || isDestroyed()) return;
                                askBtn.setEnabled(true);
                                answerTv.setTextColor(UiStyle.TEXT_PRIMARY);
                                StringBuilder sb = new StringBuilder();
                                sb.append(res.answer);
                                if (!res.citations.isEmpty()) {
                                    sb.append("\n\n——— 匹配原话出处 ———\n");
                                    for (int i = 0; i < Math.min(8, res.citations.size()); i++) {
                                        VoiceStore.Segment s = res.citations.get(i);
                                        sb.append("• [").append(s.day).append(" ")
                                                .append(VoiceStore.formatClockTime(s.timestampMs)).append("]");
                                        if (s.speaker != null && !s.speaker.isEmpty()) sb.append(" 【").append(s.speaker).append("】");
                                        sb.append(" ").append(s.text).append("\n");
                                    }
                                }
                                answerTv.setText(sb.toString());
                            }
                        });
                    }
                }, "arkmind-voice-ask").start();
            }
        });
    }

    private void showVoiceSkillsDialog() {
        LinearLayout card = UiStyle.createDialogCard(this, "语音技能卡片", "一键整理");
        final android.app.AlertDialog[] holder = new android.app.AlertDialog[1];
        final Object[][] skills = new Object[][]{
                {"📝", "会议速记", "整理今天涉及沟通、评审或会议的原话：列出议题、核心结论、分工与待确认事项。", 1},
                {"🌇", "收工打卡", "用 3 分钟复盘视角总结我今天完成了什么、卡点在哪、明天第一件事该做什么。", 1},
                {"💚", "情绪与精力日记", "从今天的说话内容里观察我的情绪起伏、精力高点与消耗源，给 1 条温和建议。", 1},
                {"📅", "每周语音回顾", "汇总最近 7 天所有语音原话：本周最重要的 3 件事、高频关注主题与未闭环约定。", 7},
                {"✨", "自定义技能", AppConfig.get(this).getVoiceCustomSkillPrompt(), 1}
        };
        for (final Object[] sk : skills) {
            final String emoji = (String) sk[0];
            final String title = (String) sk[1];
            final String prompt = (String) sk[2];
            final int days = (Integer) sk[3];
            LinearLayout row = UiStyle.createSettingsCategoryRow(
                    this, emoji, UiStyle.BG_SUBTLE, title, prompt,
                    days > 1 ? "近7天" : "今日", true,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            if (holder[0] != null) holder[0].dismiss();
                            runVoiceSkillInteractive(title, prompt, days);
                        }
                    });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, 0, dp(8));
            card.addView(row, lp);
        }
        holder[0] = UiStyle.showCardDialog(this, card);
    }

    private void runVoiceSkillInteractive(final String title, final String prompt, final int lookbackDays) {
        LinearLayout card = UiStyle.createDialogCard(this, title, "生成中");
        final TextView outTv = makeVoiceBodyText("正在基于真实原话生成「" + title + "」...");
        ScrollView sv = new ScrollView(this);
        sv.addView(outTv);
        LinearLayout.LayoutParams svlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(260));
        svlp.setMargins(0, 0, 0, dp(10));
        card.addView(sv, svlp);

        final Button copyBtn = UiStyle.createTonalButton(this, "复制结果");
        copyBtn.setEnabled(false);
        card.addView(copyBtn, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        UiStyle.showCardDialog(this, card);

        new Thread(new Runnable() {
            @Override public void run() {
                final UploadJob.SyncResult res = VoiceTranscriber.runVoiceSkill(
                        SetupActivity.this, title, prompt, lookbackDays, true);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) return;
                        outTv.setText(res.message);
                        copyBtn.setEnabled(res.ok);
                        copyBtn.setOnClickListener(new View.OnClickListener() {
                            @Override public void onClick(View v) {
                                android.content.ClipboardManager cm =
                                        (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                                if (cm != null) {
                                    cm.setPrimaryClip(ClipData.newPlainText(title, res.message));
                                    Toast.makeText(SetupActivity.this, "已复制技能卡片内容", Toast.LENGTH_SHORT).show();
                                }
                            }
                        });
                    }
                });
            }
        }, "arkmind-voice-skill").start();
    }

    private void showSleepSoundMapDialog() {
        final String day = (selectedVoiceDay == null || selectedVoiceDay.isEmpty())
                ? VoiceStore.todayString() : selectedVoiceDay;
        VoiceSleepMonitor.SleepNightLog log = VoiceSleepMonitor.loadNight(this, day);
        LinearLayout card = UiStyle.createDialogCard(this, "🌙 夜间睡眠声音地图", day);

        // Bespoke anti-aliased Canvas dB loudness chart
        VoiceChartView sleepChart = new VoiceChartView(this, VoiceChartView.MODE_SLEEP_DB);
        sleepChart.setBackground(UiStyle.rounded(this, UiStyle.BG_SUBTLE, UiStyle.BORDER, 1, 14));
        int[] dbArr;
        if (log.dbTimeline.isEmpty()) {
            dbArr = new int[0];
        } else {
            int maxBars = Math.min(48, log.dbTimeline.size());
            int step = Math.max(1, log.dbTimeline.size() / maxBars);
            java.util.List<Integer> sampled = new java.util.ArrayList<Integer>();
            for (int i = 0; i < log.dbTimeline.size(); i += step) {
                sampled.add(log.dbTimeline.get(i));
            }
            dbArr = new int[sampled.size()];
            for (int i = 0; i < sampled.size(); i++) dbArr[i] = sampled.get(i);
        }
        sleepChart.setValues(dbArr, "暂无夜间采样，请在「设置 → 全天语音」开启夜间睡眠监测");
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(122));
        clp.setMargins(0, 0, 0, dp(6));
        card.addView(sleepChart, clp);

        TextView legend = UiStyle.createSubtleText(this, "🟢 安静 (<42 dB)   🟡 轻响 (42–58 dB)   🔴 明显声响 (>58 dB)");
        legend.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        legend.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lglp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lglp.setMargins(0, 0, 0, dp(10));
        card.addView(legend, lglp);

        LinearLayout evList = new LinearLayout(this);
        evList.setOrientation(LinearLayout.VERTICAL);
        int shown = 0;
        for (final VoiceSleepMonitor.SleepEvent ev : log.events) {
            if (ev.dismissed) continue;
            shown++;
            String label = VoiceSleepMonitor.TYPE_TALK.equals(ev.type) ? "🗣️ 梦话"
                    : VoiceSleepMonitor.TYPE_COUGH.equals(ev.type) ? "💨 咳嗽/短响" : "😴 鼾声";
            String desc = VoiceStore.formatClockTime(ev.timestampMs) + " · " + ev.peakDb + " dB"
                    + (ev.transcript.isEmpty() ? "" : (" · " + ev.transcript));
            LinearLayout row = UiStyle.createSettingsCategoryRow(
                    this, VoiceSleepMonitor.TYPE_TALK.equals(ev.type) ? "🗣️" : "🌙",
                    UiStyle.BG_SUBTLE, label, desc, "▶回听", true,
                    new View.OnClickListener() {
                        @Override public void onClick(View v) {
                            if (ev.audioPath != null && !ev.audioPath.isEmpty()) {
                                playVoiceClip(ev.audioPath);
                            }
                        }
                    });
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.setMargins(0, 0, 0, dp(6));
            evList.addView(row, rlp);
        }
        if (shown == 0) {
            evList.addView(UiStyle.createSubtleText(this, "当晚未检测到明显鼾声或梦话事件。"));
        }
        ScrollView sv = new ScrollView(this);
        sv.addView(evList);
        card.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(190)));
        UiStyle.showCardDialog(this, card);
    }

    private void launchAudioImportPicker() {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            intent.setType("audio/*");
            startActivityForResult(intent, REQ_PICK_AUDIO_IMPORT);
        } catch (Exception e) {
            Toast.makeText(this, "无法打开音频选择器：" + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void importExternalAudioUri(final Uri audioUri) {
        Toast.makeText(this, "正在解码并转写导入音频...", Toast.LENGTH_SHORT).show();
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    String day = VoiceStore.todayString();
                    long now = System.currentTimeMillis();
                    java.io.File outWav = new java.io.File(VoiceStore.audioDirForDay(SetupActivity.this, day), "imp_" + now + ".wav");
                    AudioDecoder.decodeUriToWav16kMono(SetupActivity.this, audioUri, outWav);
                    float[] samples = VoiceStore.readWav16kMonoAsFloats(outWav);
                    int durMs = Math.max(1000, (int) ((samples.length * 1000L) / 16000L));
                    VoiceStore.addPendingSegment(SetupActivity.this, day, now, durMs, outWav, true, "外部导入", false);
                    VoiceTranscriber.triggerPendingTranscription(SetupActivity.this, day);
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (isFinishing() || isDestroyed()) return;
                            Toast.makeText(SetupActivity.this, "音频导入成功，正在用本地 SenseVoice 转写...", Toast.LENGTH_LONG).show();
                            updateVoiceUi();
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override public void run() {
                            if (isFinishing() || isDestroyed()) return;
                            Toast.makeText(SetupActivity.this, "导入音频失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    });
                }
            }
        }, "arkmind-audio-import").start();
    }

    private void copyTodayVoiceMarkdown() {
        String day = (selectedVoiceDay == null || selectedVoiceDay.isEmpty())
                ? VoiceStore.todayString() : selectedVoiceDay;
        String summary = VoiceStore.loadDailySummary(this, day);
        if (summary.isEmpty()) {
            summary = VoiceStore.buildRawTranscriptMarkdown(day, VoiceStore.loadSegments(this, day));
        }
        android.content.ClipboardManager cm =
                (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("ArkMind 语音日记 " + day, summary));
            Toast.makeText(this, "已复制 " + day + " 语音原话与总结", Toast.LENGTH_SHORT).show();
        }
    }
}
