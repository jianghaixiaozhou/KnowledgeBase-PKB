package local.weixindigest;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.Locale;

/**
 * Immersive full-screen real-time voice call UI connected to ArkMind's personal knowledge base.
 * Features a Neural Knowledge Radar & Spectrum Orb, staggered spring-animated matched-file cards,
 * live knowledge-scanning pulse banner, and 4 switchable male/female TTS voice presets.
 */
public final class VoiceCallActivity extends Activity implements VoiceCallEngine.Listener {

    private static final int REQ_RECORD_AUDIO = 4201;

    private static final int BG_DARK = 0xFF0B0F1E;
    private static final int BG_PANEL = 0xFF151C33;
    private static final int BG_USER_BUBBLE = 0xFF233268;
    private static final int BORDER_SUBTLE = 0xFF273257;
    private static final int TEXT_LIGHT = 0xFFF5F3EC;
    private static final int TEXT_DIM = 0xFF94A3C4;
    private static final int COLOR_LISTEN = 0xFF5B73FF;
    private static final int COLOR_LISTEN_ALT = 0xFF38BDF8;
    private static final int COLOR_THINK = 0xFFF59E0B;
    private static final int COLOR_THINK_ALT = 0xFF38BDF8;
    private static final int COLOR_SPEAK = 0xFF10B981;
    private static final int COLOR_SPEAK_ALT = 0xFF34D399;
    private static final int COLOR_MUTE = 0xFF64748B;
    private static final int COLOR_HANGUP = 0xFFE53E3E;

    private static final String[] SEARCH_STEPS = new String[] {
            "✦ 正在扫描知识图谱与语义向量…",
            "✦ 正在检索相关笔记、日记与待办…",
            "✦ 正在汇聚命中片段并组织口语回答…"
    };

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private VoiceCallEngine engine;
    private AudioManager audioManager;
    private int savedAudioMode = AudioManager.MODE_NORMAL;
    private boolean savedSpeakerOn = false;
    private boolean speakerOn = true;
    private boolean wasVoiceCaptureRunning = false;
    private boolean callStarted = false;
    private boolean finishedCleanly = false;
    private int searchStepIdx = 0;

    private LinearLayout rootView;
    private LinearLayout topBar;
    private LinearLayout bottomDock;
    private TextView modeBadgeView;
    private TextView timerView;
    private TextView voicePresetBtn;
    private TextView statusTextView;
    private TextView searchPulsePill;
    private TextView errorBannerView;
    private NeuralKnowledgeOrbView orbView;
    private FrameLayout visualDeckFrame;
    private LinearLayout visualDeckWrap;
    private LinearLayout deckNavRow;
    private TextView deckPrevBtn;
    private TextView deckNextBtn;
    private TextView deckPageLabel;
    private TextView viewModeToggleBtn;
    private boolean showStageMode = true;
    private int currentDeckIndex = -1;
    private final java.util.List<VoiceCallEngine.CallTurn> deckTurns =
            new java.util.ArrayList<VoiceCallEngine.CallTurn>();
    private ScrollView transcriptScroll;
    private LinearLayout transcriptList;
    private LinearLayout textInputRow;
    private EditText textInput;

    private TextView muteBtnIcon;
    private TextView muteBtnLabel;
    private TextView speakerBtnIcon;
    private TextView speakerBtnLabel;

    private final Runnable timerTick = new Runnable() {
        @Override
        public void run() {
            if (engine != null && callStarted && timerView != null) {
                long sec = Math.max(0L, (System.currentTimeMillis() - engine.getCallStartMs()) / 1000L);
                long m = sec / 60L;
                long s = sec % 60L;
                timerView.setText(String.format(Locale.US, "%02d:%02d", m, s));
            }
            if (!isFinishing() && !isDestroyed()) {
                uiHandler.postDelayed(this, 1000L);
            }
        }
    };

    private final Runnable searchCaptionTicker = new Runnable() {
        @Override
        public void run() {
            if (searchPulsePill != null && searchPulsePill.getVisibility() == View.VISIBLE) {
                searchStepIdx = (searchStepIdx + 1) % SEARCH_STEPS.length;
                searchPulsePill.animate().alpha(0.35f).setDuration(180).withEndAction(new Runnable() {
                    @Override
                    public void run() {
                        if (searchPulsePill == null) return;
                        searchPulsePill.setText(SEARCH_STEPS[searchStepIdx]);
                        searchPulsePill.animate().alpha(1f).setDuration(220).start();
                    }
                }).start();
                uiHandler.postDelayed(this, 1300L);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        configureDarkSystemBars();

        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (audioManager != null) {
            savedAudioMode = audioManager.getMode();
            @SuppressWarnings("deprecation")
            boolean sp = audioManager.isSpeakerphoneOn();
            savedSpeakerOn = sp;
        }

        buildUi();
        setContentView(rootView);
        installEdgeToEdgeInsets();

        if (hasRecordAudioPermission()) {
            beginCallSession();
        } else {
            requestPermissions(new String[] { Manifest.permission.RECORD_AUDIO }, REQ_RECORD_AUDIO);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_RECORD_AUDIO) {
            if (grantResults != null && grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                beginCallSession();
            } else {
                Toast.makeText(this, "需要麦克风权限才能进行语音通话", Toast.LENGTH_LONG).show();
                finish();
            }
        }
    }

    @Override
    public void onBackPressed() {
        handleHangupClick();
    }

    @Override
    protected void onDestroy() {
        uiHandler.removeCallbacks(timerTick);
        uiHandler.removeCallbacks(searchCaptionTicker);
        if (engine != null) {
            engine.archiveCallAutomatically();
            engine.stop();
            engine = null;
        }
        restoreAudioRouting();
        if (wasVoiceCaptureRunning) {
            try {
                VoiceCaptureService.start(getApplicationContext());
            } catch (Throwable ignored) {
            }
            wasVoiceCaptureRunning = false;
        }
        super.onDestroy();
    }

    private boolean hasRecordAudioPermission() {
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private void beginCallSession() {
        if (callStarted) return;
        callStarted = true;

        wasVoiceCaptureRunning = VoiceCaptureService.isRunning();
        if (wasVoiceCaptureRunning) {
            VoiceCaptureService.stop(getApplicationContext());
        }

        configureCallAudioRouting();
        engine = new VoiceCallEngine(this, this);
        refreshVoicePresetButton();

        long delayMs = wasVoiceCaptureRunning ? 300L : 50L;
        uiHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!isFinishing() && !isDestroyed() && engine != null) {
                    engine.start();
                    uiHandler.post(timerTick);
                }
            }
        }, delayMs);
    }

    @SuppressWarnings("deprecation")
    private void configureCallAudioRouting() {
        if (audioManager == null) return;
        try {
            audioManager.setMode(AudioManager.MODE_IN_COMMUNICATION);
            boolean hasHeadset = audioManager.isBluetoothScoOn()
                    || audioManager.isBluetoothA2dpOn()
                    || audioManager.isWiredHeadsetOn();
            speakerOn = !hasHeadset;
            audioManager.setSpeakerphoneOn(speakerOn);
            refreshSpeakerButton();
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings("deprecation")
    private void restoreAudioRouting() {
        if (audioManager == null) return;
        try {
            audioManager.setSpeakerphoneOn(savedSpeakerOn);
            audioManager.setMode(savedAudioMode);
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings("deprecation")
    private void configureDarkSystemBars() {
        Window window = getWindow();
        if (window == null) return;
        window.setStatusBarColor(BG_DARK);
        window.setNavigationBarColor(BG_DARK);
        if (Build.VERSION.SDK_INT >= 30) {
            View decor = window.getDecorView();
            WindowInsetsController wic = decor != null ? decor.getWindowInsetsController() : null;
            if (wic != null) {
                wic.setSystemBarsAppearance(0,
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
            }
        }
    }

    private void installEdgeToEdgeInsets() {
        rootView.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                if (Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets sys = insets.getInsets(
                            WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                    android.graphics.Insets ime = insets.getInsets(WindowInsets.Type.ime());
                    boolean imeVisible = insets.isVisible(WindowInsets.Type.ime());
                    rootView.setPadding(sys.left, 0, sys.right, imeVisible ? ime.bottom : 0);
                    topBar.setPadding(dp(16), sys.top + dp(12), dp(16), dp(8));
                    bottomDock.setPadding(dp(24), dp(12), dp(24), imeVisible ? dp(10) : sys.bottom + dp(18));
                    return WindowInsets.CONSUMED;
                }
                @SuppressWarnings("deprecation")
                int top = insets.getSystemWindowInsetTop();
                @SuppressWarnings("deprecation")
                int bottom = insets.getSystemWindowInsetBottom();
                topBar.setPadding(dp(16), top + dp(12), dp(16), dp(8));
                bottomDock.setPadding(dp(24), dp(12), dp(24), bottom + dp(18));
                @SuppressWarnings("deprecation")
                WindowInsets consumed = insets.consumeSystemWindowInsets();
                return consumed;
            }
        });
    }

    private void buildUi() {
        rootView = new LinearLayout(this);
        rootView.setOrientation(LinearLayout.VERTICAL);
        rootView.setBackgroundColor(BG_DARK);

        // Top Bar
        topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(16), dp(14), dp(16), dp(8));

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);

        TextView titleTv = new TextView(this);
        titleTv.setText("ArkMind 知识通话");
        titleTv.setTextColor(TEXT_LIGHT);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        titleCol.addView(titleTv);

        AppConfig cfg = AppConfig.get(this);
        modeBadgeView = new TextView(this);
        modeBadgeView.setText(cfg.hasDesktopApi() ? "● 实时连线桌面知识库" : "● 本地知识库模式");
        modeBadgeView.setTextColor(cfg.hasDesktopApi() ? COLOR_SPEAK : COLOR_THINK);
        modeBadgeView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        LinearLayout.LayoutParams mbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mbLp.topMargin = dp(2);
        titleCol.addView(modeBadgeView, mbLp);

        topBar.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        timerView = new TextView(this);
        timerView.setText("00:00");
        timerView.setTextColor(TEXT_DIM);
        timerView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        timerView.setTypeface(Typeface.MONOSPACE);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.rightMargin = dp(8);
        topBar.addView(timerView, tLp);

        // Voice Preset Switcher Pill
        voicePresetBtn = new TextView(this);
        voicePresetBtn.setText(VoiceTtsPlayer.presetDisplayName(VoiceTtsPlayer.loadSavedPreset(this)) + " ▾");
        voicePresetBtn.setTextColor(0xFFC7D2FE);
        voicePresetBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        voicePresetBtn.setPadding(dp(10), dp(6), dp(10), dp(6));
        voicePresetBtn.setBackground(roundedDark(0xFF1D2647, 0xFF3B4D8A, 14));
        voicePresetBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showVoicePresetDialog();
            }
        });
        LinearLayout.LayoutParams vpLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vpLp.rightMargin = dp(6);
        topBar.addView(voicePresetBtn, vpLp);

        TextView kbToggle = new TextView(this);
        kbToggle.setText("键盘");
        kbToggle.setTextColor(TEXT_LIGHT);
        kbToggle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        kbToggle.setPadding(dp(10), dp(6), dp(10), dp(6));
        kbToggle.setBackground(roundedDark(BG_PANEL, BORDER_SUBTLE, 14));
        kbToggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (textInputRow != null) {
                    int vis = textInputRow.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE;
                    textInputRow.setVisibility(vis);
                    if (vis == View.VISIBLE && textInput != null) {
                        textInput.requestFocus();
                    }
                }
            }
        });
        topBar.addView(kbToggle);
        rootView.addView(topBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Optional error/hint banner
        errorBannerView = new TextView(this);
        errorBannerView.setVisibility(View.GONE);
        errorBannerView.setTextColor(0xFFFDE68A);
        errorBannerView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        errorBannerView.setPadding(dp(14), dp(8), dp(14), dp(8));
        errorBannerView.setBackground(roundedDark(0xFF332712, 0xFF785219, 12));
        LinearLayout.LayoutParams ebLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ebLp.setMargins(dp(16), dp(2), dp(16), dp(4));
        rootView.addView(errorBannerView, ebLp);

        // Centerpiece Neural Knowledge Orb + Live Status + Scanning Pulse Banner
        LinearLayout orbBox = new LinearLayout(this);
        orbBox.setOrientation(LinearLayout.VERTICAL);
        orbBox.setGravity(Gravity.CENTER_HORIZONTAL);
        orbBox.setPadding(0, dp(2), 0, dp(4));

        orbView = new NeuralKnowledgeOrbView(this);
        orbView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (engine == null) return;
                VoiceCallEngine.State st = engine.getState();
                if (st == VoiceCallEngine.State.SPEAKING || st == VoiceCallEngine.State.THINKING) {
                    engine.interruptAndListen();
                } else if (st == VoiceCallEngine.State.MUTED) {
                    engine.setMuted(false);
                    refreshMuteButton();
                } else {
                    Toast.makeText(VoiceCallActivity.this, "直接说话即可，停顿约 1 秒会自动检索知识库", Toast.LENGTH_SHORT).show();
                }
            }
        });
        orbBox.addView(orbView, new LinearLayout.LayoutParams(dp(208), dp(208)));

        statusTextView = new TextView(this);
        statusTextView.setText("正在连接麦克风…");
        statusTextView.setTextColor(TEXT_LIGHT);
        statusTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        statusTextView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.setMargins(dp(20), dp(2), dp(20), dp(4));
        orbBox.addView(statusTextView, stLp);

        // Dynamic live knowledge-searching pulse pill (visible while scanning KB)
        searchPulsePill = new TextView(this);
        searchPulsePill.setVisibility(View.GONE);
        searchPulsePill.setText(SEARCH_STEPS[0]);
        searchPulsePill.setTextColor(0xFFFDE68A);
        searchPulsePill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        searchPulsePill.setGravity(Gravity.CENTER);
        searchPulsePill.setPadding(dp(14), dp(6), dp(14), dp(6));
        searchPulsePill.setBackground(roundedDark(0xFF1F223A, 0xFF92600A, 16));
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        spLp.topMargin = dp(2);
        spLp.bottomMargin = dp(4);
        orbBox.addView(searchPulsePill, spLp);

        rootView.addView(orbBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Dynamic Visual Stage Deck (Keynote slides / Timelines / KPI Bars / Knowledge Star-Graph)
        visualDeckWrap = new LinearLayout(this);
        visualDeckWrap.setOrientation(LinearLayout.VERTICAL);
        visualDeckWrap.setVisibility(View.GONE);
        visualDeckWrap.setPadding(dp(14), dp(2), dp(14), dp(6));

        visualDeckFrame = new FrameLayout(this);
        visualDeckWrap.addView(visualDeckFrame, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        deckNavRow = new LinearLayout(this);
        deckNavRow.setOrientation(LinearLayout.HORIZONTAL);
        deckNavRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams dnrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dnrLp.topMargin = dp(6);

        deckPrevBtn = new TextView(this);
        deckPrevBtn.setText("‹ 上一页");
        deckPrevBtn.setTextColor(TEXT_LIGHT);
        deckPrevBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        deckPrevBtn.setPadding(dp(12), dp(6), dp(12), dp(6));
        deckPrevBtn.setBackground(roundedDark(BG_PANEL, BORDER_SUBTLE, 12));
        deckPrevBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (currentDeckIndex > 0) {
                    showDeckPage(currentDeckIndex - 1);
                }
            }
        });
        deckNavRow.addView(deckPrevBtn);

        deckPageLabel = new TextView(this);
        deckPageLabel.setText("1 / 1");
        deckPageLabel.setTextColor(TEXT_DIM);
        deckPageLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        deckPageLabel.setGravity(Gravity.CENTER);
        deckNavRow.addView(deckPageLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        viewModeToggleBtn = new TextView(this);
        viewModeToggleBtn.setText("全部字幕");
        viewModeToggleBtn.setTextColor(0xFFA5B4FC);
        viewModeToggleBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        viewModeToggleBtn.setPadding(dp(10), dp(6), dp(10), dp(6));
        viewModeToggleBtn.setBackground(roundedDark(0xFF1A2344, 0xFF394B87, 12));
        viewModeToggleBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showStageMode = !showStageMode;
                applyStageOrTranscriptMode();
            }
        });
        LinearLayout.LayoutParams vmLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vmLp.rightMargin = dp(8);
        deckNavRow.addView(viewModeToggleBtn, vmLp);

        deckNextBtn = new TextView(this);
        deckNextBtn.setText("下一页 ›");
        deckNextBtn.setTextColor(TEXT_LIGHT);
        deckNextBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        deckNextBtn.setPadding(dp(12), dp(6), dp(12), dp(6));
        deckNextBtn.setBackground(roundedDark(BG_PANEL, BORDER_SUBTLE, 12));
        deckNextBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (currentDeckIndex + 1 < deckTurns.size()) {
                    showDeckPage(currentDeckIndex + 1);
                }
            }
        });
        deckNavRow.addView(deckNextBtn);
        visualDeckWrap.addView(deckNavRow, dnrLp);

        rootView.addView(visualDeckWrap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Scrollable Live Transcript & Animated Matched-File Cards
        transcriptScroll = new ScrollView(this);
        transcriptScroll.setFillViewport(true);
        transcriptList = new LinearLayout(this);
        transcriptList.setOrientation(LinearLayout.VERTICAL);
        transcriptList.setPadding(dp(16), dp(6), dp(16), dp(12));

        TextView welcomeTip = new TextView(this);
        welcomeTip.setText("你可以直接聊知识库、待办或 AI 小建议：\n“帮我看看今天的待办和 AI 建议”\n“那个方案我做完了，帮我标成已完成并记个新待办”\n（通话结束后自动归档为 Markdown 存入知识库「知识通话」）");
        welcomeTip.setTextColor(TEXT_DIM);
        welcomeTip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        welcomeTip.setLineSpacing(dp(4), 1f);
        welcomeTip.setGravity(Gravity.CENTER);
        welcomeTip.setPadding(dp(16), dp(14), dp(16), dp(14));
        transcriptList.addView(welcomeTip);

        transcriptScroll.addView(transcriptList, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        rootView.addView(transcriptScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Optional Keyboard Input Bar
        textInputRow = new LinearLayout(this);
        textInputRow.setOrientation(LinearLayout.HORIZONTAL);
        textInputRow.setGravity(Gravity.CENTER_VERTICAL);
        textInputRow.setVisibility(View.GONE);
        textInputRow.setPadding(dp(14), dp(6), dp(14), dp(6));

        textInput = new EditText(this);
        textInput.setHint("输入问题直接语音回答…");
        textInput.setHintTextColor(TEXT_DIM);
        textInput.setTextColor(TEXT_LIGHT);
        textInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        textInput.setSingleLine(true);
        textInput.setImeOptions(EditorInfo.IME_ACTION_SEND);
        textInput.setBackground(roundedDark(BG_PANEL, BORDER_SUBTLE, 18));
        textInput.setPadding(dp(14), dp(10), dp(14), dp(10));
        textInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    sendTypedInput();
                    return true;
                }
                return false;
            }
        });
        textInputRow.addView(textInput, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView sendBtn = new TextView(this);
        sendBtn.setText("发送");
        sendBtn.setTextColor(TEXT_LIGHT);
        sendBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        sendBtn.setTypeface(Typeface.DEFAULT_BOLD);
        sendBtn.setPadding(dp(16), dp(10), dp(16), dp(10));
        sendBtn.setBackground(roundedDark(COLOR_LISTEN, 0, 18));
        sendBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sendTypedInput();
            }
        });
        LinearLayout.LayoutParams sbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sbLp.leftMargin = dp(8);
        textInputRow.addView(sendBtn, sbLp);

        rootView.addView(textInputRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Bottom Call Control Dock
        bottomDock = new LinearLayout(this);
        bottomDock.setOrientation(LinearLayout.HORIZONTAL);
        bottomDock.setGravity(Gravity.CENTER);
        bottomDock.setPadding(dp(24), dp(12), dp(24), dp(22));

        LinearLayout muteWrap = buildCircleControl("麦", "静音", BG_PANEL, BORDER_SUBTLE, 54, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (engine == null) return;
                engine.setMuted(!engine.isMuted());
                refreshMuteButton();
            }
        });
        muteBtnIcon = (TextView) muteWrap.getChildAt(0);
        muteBtnLabel = (TextView) muteWrap.getChildAt(1);
        bottomDock.addView(muteWrap, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout hangupWrap = buildCircleControl("挂断", "结束通话", COLOR_HANGUP, 0, 66, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                handleHangupClick();
            }
        });
        bottomDock.addView(hangupWrap, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout speakerWrap = buildCircleControl("扬声", "扬声器", COLOR_LISTEN, 0, 54, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleSpeaker();
            }
        });
        speakerBtnIcon = (TextView) speakerWrap.getChildAt(0);
        speakerBtnLabel = (TextView) speakerWrap.getChildAt(1);
        bottomDock.addView(speakerWrap, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        rootView.addView(bottomDock, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void showVoicePresetDialog() {
        final String cur = engine != null ? engine.getVoicePreset() : VoiceTtsPlayer.loadSavedPreset(this);
        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(18), dp(12), dp(18), dp(22));
        sheet.setBackground(roundedDark(0xFF131A30, 0xFF32406E, 24));

        // Drag handle pill
        View handle = new View(this);
        handle.setBackground(roundedDark(0xFF3E4E7E, 0, 3));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(dp(40), dp(4));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = dp(14);
        sheet.addView(handle, hlp);

        TextView title = new TextView(this);
        title.setText("选择通话音色");
        title.setTextColor(TEXT_LIGHT);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        sheet.addView(title);

        TextView sub = new TextView(this);
        sub.setText("点击任意音色立即保存并试听，下次通话自动记住");
        sub.setTextColor(TEXT_DIM);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = dp(3);
        slp.bottomMargin = dp(14);
        sheet.addView(sub, slp);

        for (int i = 0; i < VoiceTtsPlayer.PRESETS.length; i++) {
            final String presetId = VoiceTtsPlayer.PRESETS[i][0];
            final String presetName = VoiceTtsPlayer.PRESETS[i][1];
            final String presetDesc = VoiceTtsPlayer.PRESETS[i][2];
            boolean selected = presetId.equals(cur);

            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.HORIZONTAL);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(dp(14), dp(12), dp(14), dp(12));
            item.setBackground(roundedDark(
                    selected ? 0xFF1E2B57 : 0xFF19223E,
                    selected ? COLOR_LISTEN : 0xFF283459,
                    16));

            TextView avatar = new TextView(this);
            boolean isMale = presetId.startsWith("male");
            avatar.setText(isMale ? "男" : "女");
            avatar.setTextColor(TEXT_LIGHT);
            avatar.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            avatar.setTypeface(Typeface.DEFAULT_BOLD);
            avatar.setGravity(Gravity.CENTER);
            avatar.setBackground(roundedDark(isMale ? 0xFF2563EB : 0xFF7C3AED, 0, 18));
            LinearLayout.LayoutParams avLp = new LinearLayout.LayoutParams(dp(34), dp(34));
            avLp.rightMargin = dp(12);
            item.addView(avatar, avLp);

            LinearLayout textCol = new LinearLayout(this);
            textCol.setOrientation(LinearLayout.VERTICAL);
            TextView nameTv = new TextView(this);
            nameTv.setText(presetName);
            nameTv.setTextColor(TEXT_LIGHT);
            nameTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
            nameTv.setTypeface(Typeface.DEFAULT_BOLD);
            textCol.addView(nameTv);

            TextView descTv = new TextView(this);
            descTv.setText(presetDesc);
            descTv.setTextColor(TEXT_DIM);
            descTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            textCol.addView(descTv);
            item.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView checkTv = new TextView(this);
            checkTv.setText(selected ? "✓ 当前" : "试听");
            checkTv.setTextColor(selected ? 0xFF7DD3FC : TEXT_DIM);
            checkTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            checkTv.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            item.addView(checkTv);

            item.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (engine != null) {
                        engine.previewVoicePreset(presetId);
                    }
                    refreshVoicePresetButton();
                    dialog.dismiss();
                }
            });

            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ilp.bottomMargin = dp(8);
            sheet.addView(item, ilp);
        }

        TextView cancelBtn = new TextView(this);
        cancelBtn.setText("关闭");
        cancelBtn.setTextColor(TEXT_DIM);
        cancelBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        cancelBtn.setGravity(Gravity.CENTER);
        cancelBtn.setPadding(dp(12), dp(11), dp(12), dp(11));
        cancelBtn.setBackground(roundedDark(0xFF19223E, 0xFF283459, 14));
        cancelBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
            }
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = dp(4);
        sheet.addView(cancelBtn, clp);

        FrameLayout outer = new FrameLayout(this);
        outer.setPadding(dp(12), dp(12), dp(12), dp(14));
        outer.addView(sheet, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        dialog.setContentView(outer);

        Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(0x00000000));
            win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            win.setGravity(Gravity.BOTTOM);
            win.setDimAmount(0.62f);
        }
        dialog.show();
    }

    private void refreshVoicePresetButton() {
        if (voicePresetBtn == null) return;
        String id = engine != null ? engine.getVoicePreset() : VoiceTtsPlayer.loadSavedPreset(this);
        voicePresetBtn.setText(VoiceTtsPlayer.presetDisplayName(id) + " ▾");
    }

    private LinearLayout buildCircleControl(
            String iconText, String labelText, int fill, int stroke, int sizeDp, View.OnClickListener listener) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView circle = new TextView(this);
        circle.setText(iconText);
        circle.setTextColor(TEXT_LIGHT);
        circle.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeDp >= 64 ? 15f : 13.5f);
        circle.setTypeface(Typeface.DEFAULT_BOLD);
        circle.setGravity(Gravity.CENTER);
        circle.setBackground(roundedDark(fill, stroke, sizeDp / 2));
        circle.setOnClickListener(listener);
        col.addView(circle, new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));

        TextView lbl = new TextView(this);
        lbl.setText(labelText);
        lbl.setTextColor(TEXT_DIM);
        lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        lbl.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        col.addView(lbl, lp);

        return col;
    }

    private void sendTypedInput() {
        if (textInput == null || engine == null) return;
        String q = textInput.getText() == null ? "" : textInput.getText().toString().trim();
        if (q.isEmpty()) return;
        textInput.setText("");
        engine.submitTextQuestion(q);
    }

    private void refreshMuteButton() {
        if (muteBtnIcon == null || muteBtnLabel == null || engine == null) return;
        boolean m = engine.isMuted();
        muteBtnIcon.setText(m ? "已静" : "麦");
        muteBtnIcon.setBackground(roundedDark(m ? 0xFF475569 : BG_PANEL, m ? 0 : BORDER_SUBTLE, 27));
        muteBtnLabel.setText(m ? "取消静音" : "静音");
    }

    @SuppressWarnings("deprecation")
    private void toggleSpeaker() {
        speakerOn = !speakerOn;
        if (audioManager != null) {
            try {
                audioManager.setSpeakerphoneOn(speakerOn);
            } catch (Throwable ignored) {
            }
        }
        refreshSpeakerButton();
    }

    private void refreshSpeakerButton() {
        if (speakerBtnIcon == null || speakerBtnLabel == null) return;
        speakerBtnIcon.setText(speakerOn ? "扬声" : "听筒");
        speakerBtnIcon.setBackground(roundedDark(speakerOn ? COLOR_LISTEN : BG_PANEL, speakerOn ? 0 : BORDER_SUBTLE, 27));
        speakerBtnLabel.setText(speakerOn ? "扬声器开" : "听筒模式");
    }

    private void handleHangupClick() {
        if (finishedCleanly) return;
        finishedCleanly = true;
        int turns = engine != null ? engine.getTurnCount() : 0;
        if (turns > 0 && engine != null) {
            engine.archiveCallAutomatically();
            Toast.makeText(
                    VoiceCallActivity.this,
                    "对话已自动保存为 Markdown 并归档至知识库「" + SyncPathResolver.CAT_VOICE_CALL + "」",
                    Toast.LENGTH_LONG).show();
        }
        finish();
    }

    // ---- VoiceCallEngine.Listener callbacks (on UI thread) ----

    @Override
    public void onStateChanged(VoiceCallEngine.State state, String statusHint) {
        if (statusTextView != null) {
            statusTextView.setText(statusHint);
        }
        if (orbView != null) {
            orbView.setEngineState(state);
        }
        if (searchPulsePill != null) {
            uiHandler.removeCallbacks(searchCaptionTicker);
            if (state == VoiceCallEngine.State.THINKING) {
                searchStepIdx = 0;
                searchPulsePill.setText(SEARCH_STEPS[0]);
                searchPulsePill.setAlpha(0f);
                searchPulsePill.setTranslationY(dp(6));
                searchPulsePill.setVisibility(View.VISIBLE);
                searchPulsePill.animate()
                        .alpha(1f)
                        .translationY(0f)
                        .setDuration(260)
                        .setInterpolator(new DecelerateInterpolator())
                        .start();
                uiHandler.postDelayed(searchCaptionTicker, 1200L);
            } else {
                searchPulsePill.setVisibility(View.GONE);
            }
        }
        if (state == VoiceCallEngine.State.LISTENING || state == VoiceCallEngine.State.SPEAKING) {
            if (errorBannerView != null && errorBannerView.getVisibility() == View.VISIBLE) {
                errorBannerView.setVisibility(View.GONE);
            }
        }
    }

    @Override
    public void onAudioLevel(float level) {
        if (orbView != null) {
            orbView.setAudioLevel(level);
        }
    }

    @Override
    public void onUserTranscript(String text) {
        clearWelcomeIfNeeded();
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.END);

        TextView bubble = new TextView(this);
        bubble.setText(text);
        bubble.setTextColor(TEXT_LIGHT);
        bubble.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        bubble.setLineSpacing(dp(3), 1f);
        bubble.setPadding(dp(14), dp(10), dp(14), dp(10));
        bubble.setBackground(roundedDark(BG_USER_BUBBLE, 0xFF3E4F8E, 16));
        bubble.setMaxWidth(dp(275));

        row.addView(bubble);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = dp(10);
        transcriptList.addView(row, rlp);

        row.setAlpha(0f);
        row.setTranslationY(dp(12));
        row.animate().alpha(1f).translationY(0f).setDuration(240)
                .setInterpolator(new DecelerateInterpolator()).start();
        scrollToBottom();
    }

    @Override
    public void onAssistantReply(VoiceCallEngine.CallTurn turn) {
        clearWelcomeIfNeeded();
        if (orbView != null && !turn.refTitles.isEmpty()) {
            orbView.triggerHitBurst(turn.refTitles.size());
        }
        deckTurns.add(turn);
        compactOrbForVisualStage();
        if (showStageMode) {
            showDeckPage(deckTurns.size() - 1);
            applyStageOrTranscriptMode();
        } else {
            refreshDeckNavButtons();
        }
        if (modeBadgeView != null) {
            if (turn.isLiveDesktop) {
                modeBadgeView.setText("● 已直连电脑全量知识库");
                modeBadgeView.setTextColor(COLOR_SPEAK);
            } else {
                modeBadgeView.setText("● 本地缓存与今日记录模式");
                modeBadgeView.setTextColor(COLOR_THINK);
            }
        }

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(11), dp(14), dp(11));
        card.setBackground(roundedDark(BG_PANEL, BORDER_SUBTLE, 16));

        // Animated matched-file rail at top of assistant card so found docs visibly fly in!
        if (!turn.refTitles.isEmpty()) {
            TextView hitLbl = new TextView(this);
            hitLbl.setText("✦ 已命中 " + turn.refTitles.size() + " 份知识文件");
            hitLbl.setTextColor(0xFF7DD3FC);
            hitLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            hitLbl.setTypeface(Typeface.DEFAULT_BOLD);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            hlp.bottomMargin = dp(6);
            card.addView(hitLbl, hlp);

            HorizontalScrollView railScroll = new HorizontalScrollView(this);
            railScroll.setHorizontalScrollBarEnabled(false);
            LinearLayout rail = new LinearLayout(this);
            rail.setOrientation(LinearLayout.HORIZONTAL);
            rail.setGravity(Gravity.CENTER_VERTICAL);

            for (int i = 0; i < turn.refTitles.size(); i++) {
                final String docTitle = turn.refTitles.get(i);
                TextView chip = new TextView(this);
                chip.setText("📄 " + docTitle);
                chip.setTextColor(0xFFE0E7FF);
                chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                chip.setMaxLines(1);
                chip.setEllipsize(TextUtils.TruncateAt.END);
                chip.setMaxWidth(dp(190));
                chip.setPadding(dp(10), dp(6), dp(10), dp(6));
                chip.setBackground(roundedDark(0xFF1E2A4D, 0xFF4F6AD6, 12));

                LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i < turn.refTitles.size() - 1) chipLp.rightMargin = dp(8);
                rail.addView(chip, chipLp);

                // Staggered spring fly-in animation for each found knowledge file
                chip.setAlpha(0f);
                chip.setTranslationX(dp(26));
                chip.setScaleX(0.86f);
                chip.setScaleY(0.86f);
                chip.animate()
                        .alpha(1f)
                        .translationX(0f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .setStartDelay(i * 100L)
                        .setDuration(360)
                        .setInterpolator(new OvershootInterpolator(1.15f))
                        .start();
            }

            railScroll.addView(rail);
            LinearLayout.LayoutParams rslp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rslp.bottomMargin = dp(9);
            card.addView(railScroll, rslp);
        }

        TextView body = new TextView(this);
        body.setText(turn.assistantText);
        body.setTextColor(TEXT_LIGHT);
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        body.setLineSpacing(dp(4), 1f);
        card.addView(body);

        if (turn.actionBadges != null && !turn.actionBadges.isEmpty()) {
            LinearLayout actBox = new LinearLayout(this);
            actBox.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams abLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            abLp.topMargin = dp(8);

            for (int i = 0; i < turn.actionBadges.size(); i++) {
                TextView badge = new TextView(this);
                badge.setText(turn.actionBadges.get(i));
                badge.setTextColor(0xFFA7F3D0);
                badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                badge.setTypeface(Typeface.DEFAULT_BOLD);
                badge.setPadding(dp(10), dp(6), dp(10), dp(6));
                badge.setBackground(roundedDark(0xFF0E2F26, 0xFF10B981, 10));
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i < turn.actionBadges.size() - 1) blp.bottomMargin = dp(5);
                actBox.addView(badge, blp);

                badge.setAlpha(0f);
                badge.setTranslationY(dp(8));
                badge.animate()
                        .alpha(1f)
                        .translationY(0f)
                        .setStartDelay(i * 80L)
                        .setDuration(280)
                        .setInterpolator(new OvershootInterpolator(1.1f))
                        .start();
            }
            card.addView(actBox, abLp);
        }

        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.rightMargin = dp(18);
        clp.bottomMargin = dp(12);
        transcriptList.addView(card, clp);

        card.setAlpha(0f);
        card.setTranslationY(dp(14));
        card.animate().alpha(1f).translationY(0f).setDuration(280)
                .setInterpolator(new DecelerateInterpolator()).start();
        scrollToBottom();
    }

    @Override
    public void onError(String message) {
        if (errorBannerView != null) {
            errorBannerView.setText(message);
            errorBannerView.setVisibility(View.VISIBLE);
        }
    }

    private void compactOrbForVisualStage() {
        if (orbView == null) return;
        ViewGroup.LayoutParams lp = orbView.getLayoutParams();
        int targetSize = dp(126);
        if (lp != null && lp.height != targetSize) {
            lp.width = targetSize;
            lp.height = targetSize;
            orbView.setLayoutParams(lp);
        }
    }

    private void showDeckPage(int index) {
        if (visualDeckFrame == null || deckTurns.isEmpty()) return;
        int safe = Math.max(0, Math.min(deckTurns.size() - 1, index));
        currentDeckIndex = safe;
        visualDeckFrame.removeAllViews();
        View slide = VoiceCallVisualStage.buildAnimatedStageCard(
                this, deckTurns.get(safe), safe, deckTurns.size());
        visualDeckFrame.addView(slide, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        refreshDeckNavButtons();
    }

    private void refreshDeckNavButtons() {
        int total = deckTurns.size();
        if (deckPageLabel != null) {
            deckPageLabel.setText(total > 0 ? ((currentDeckIndex + 1) + " / " + total) : "0 / 0");
        }
        if (deckPrevBtn != null) {
            boolean canPrev = currentDeckIndex > 0;
            deckPrevBtn.setAlpha(canPrev ? 1f : 0.38f);
            deckPrevBtn.setEnabled(canPrev);
        }
        if (deckNextBtn != null) {
            boolean canNext = currentDeckIndex + 1 < total;
            deckNextBtn.setAlpha(canNext ? 1f : 0.38f);
            deckNextBtn.setEnabled(canNext);
        }
    }

    private void applyStageOrTranscriptMode() {
        boolean hasTurns = !deckTurns.isEmpty();
        if (visualDeckWrap != null) {
            visualDeckWrap.setVisibility(hasTurns && showStageMode ? View.VISIBLE : View.GONE);
        }
        if (transcriptScroll != null) {
            transcriptScroll.setVisibility(!hasTurns || !showStageMode ? View.VISIBLE : View.GONE);
        }
        if (viewModeToggleBtn != null) {
            viewModeToggleBtn.setText(showStageMode ? "全部字幕" : "返回幻灯片");
        }
    }

    private void clearWelcomeIfNeeded() {
        if (transcriptList != null && transcriptList.getChildCount() == 1
                && transcriptList.getChildAt(0) instanceof TextView) {
            transcriptList.removeAllViews();
        }
    }

    private void scrollToBottom() {
        if (transcriptScroll == null) return;
        transcriptScroll.post(new Runnable() {
            @Override
            public void run() {
                transcriptScroll.fullScroll(View.FOCUS_DOWN);
            }
        });
    }

    private GradientDrawable roundedDark(int fillColor, int strokeColor, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0) {
            d.setStroke(dp(1), strokeColor);
        }
        return d;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    /**
     * High-craft Canvas-drawn Neural Knowledge Core & Radar Animation:
     * - LISTENING: Luminous aurora gradient core + 32-bar live circular audio spectrum + floating starlight
     * - THINKING / TRANSCRIBING: 360-degree rotating knowledge radar sweep + orbiting neural graph nodes
     *   connected by glowing edges + flying document micro-nodes converging toward the core
     * - SPEAKING: Expanding emerald-cyan harmonic voice ripples + hit-burst shockwave ring
     */
    private static final class NeuralKnowledgeOrbView extends View {
        private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint corePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dashRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint radarPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint nodePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint docCardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint subTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        private final Matrix sweepMatrix = new Matrix();
        private final RectF docRect = new RectF();
        private final float[] spectrumBars = new float[32];

        private VoiceCallEngine.State state = VoiceCallEngine.State.LISTENING;
        private float targetLevel = 0f;
        private float smoothLevel = 0f;
        private float phase = 0f;
        private float hitBurst = 0f;
        private boolean attached = false;

        private final Runnable frameRunnable = new Runnable() {
            @Override
            public void run() {
                if (!attached) return;
                phase += 0.055f;
                smoothLevel = smoothLevel * 0.72f + targetLevel * 0.28f;
                if (hitBurst > 0.01f) {
                    hitBurst *= 0.92f;
                } else {
                    hitBurst = 0f;
                }
                for (int i = 0; i < spectrumBars.length; i++) {
                    float wave = 0.5f + 0.5f * (float) Math.sin(phase * 2.4f + i * 0.58f);
                    float targetBar = (state == VoiceCallEngine.State.LISTENING)
                            ? (0.14f + (0.20f + smoothLevel * 0.95f) * wave)
                            : (state == VoiceCallEngine.State.SPEAKING
                                    ? (0.20f + 0.55f * (0.5f + 0.5f * (float) Math.sin(phase * 3.6f + i * 0.72f)))
                                    : 0.08f);
                    spectrumBars[i] = spectrumBars[i] * 0.75f + targetBar * 0.25f;
                }
                invalidate();
                postOnAnimation(this);
            }
        };

        NeuralKnowledgeOrbView(Context ctx) {
            super(ctx);
            ringPaint.setStyle(Paint.Style.STROKE);
            dashRingPaint.setStyle(Paint.Style.STROKE);
            dashRingPaint.setStrokeWidth(2.2f);
            dashRingPaint.setPathEffect(new DashPathEffect(new float[] { 8f, 10f }, 0f));

            barPaint.setStyle(Paint.Style.STROKE);
            barPaint.setStrokeCap(Paint.Cap.ROUND);

            edgePaint.setStyle(Paint.Style.STROKE);
            edgePaint.setStrokeWidth(2f);

            docCardPaint.setStyle(Paint.Style.FILL);

            textPaint.setColor(TEXT_LIGHT);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setTypeface(Typeface.DEFAULT_BOLD);
            textPaint.setTextSize(TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP, 14.5f, ctx.getResources().getDisplayMetrics()));

            subTextPaint.setColor(0xCCEEF2FF);
            subTextPaint.setTextAlign(Paint.Align.CENTER);
            subTextPaint.setTextSize(TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP, 10.5f, ctx.getResources().getDisplayMetrics()));
        }

        void setEngineState(VoiceCallEngine.State st) {
            this.state = st == null ? VoiceCallEngine.State.LISTENING : st;
            invalidate();
        }

        void setAudioLevel(float level) {
            this.targetLevel = Math.max(0f, Math.min(1f, level));
        }

        void triggerHitBurst(int count) {
            this.hitBurst = Math.min(1f, 0.65f + count * 0.1f);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            attached = true;
            postOnAnimation(frameRunnable);
        }

        @Override
        protected void onDetachedFromWindow() {
            attached = false;
            removeCallbacks(frameRunnable);
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;

            float cx = w * 0.5f;
            float cy = h * 0.5f;
            float maxR = Math.min(cx, cy) * 0.94f;
            float coreR = maxR * 0.38f;

            boolean isSearching = (state == VoiceCallEngine.State.THINKING
                    || state == VoiceCallEngine.State.TRANSCRIBING);
            boolean isSpeaking = (state == VoiceCallEngine.State.SPEAKING);
            boolean isMuted = (state == VoiceCallEngine.State.MUTED || state == VoiceCallEngine.State.ERROR);

            int primaryColor;
            int accentColor;
            String mainLabel;
            String subLabel;

            if (isSearching) {
                primaryColor = COLOR_THINK;
                accentColor = COLOR_THINK_ALT;
                mainLabel = state == VoiceCallEngine.State.TRANSCRIBING ? "识别语义" : "检索知识库";
                subLabel = "SCANNING";
            } else if (isSpeaking) {
                primaryColor = COLOR_SPEAK;
                accentColor = COLOR_SPEAK_ALT;
                mainLabel = "正在回答";
                subLabel = "轻点可打断";
            } else if (isMuted) {
                primaryColor = COLOR_MUTE;
                accentColor = 0xFF94A3B8;
                mainLabel = state == VoiceCallEngine.State.MUTED ? "已静音" : "点此重试";
                subLabel = "PAUSED";
            } else {
                primaryColor = COLOR_LISTEN;
                accentColor = COLOR_LISTEN_ALT;
                mainLabel = "聆听中";
                subLabel = "直接说话";
            }

            int pRgb = primaryColor & 0x00FFFFFF;
            int aRgb = accentColor & 0x00FFFFFF;

            // 1. Soft radial aurora glow behind everything
            float glowRadius = maxR * (0.86f + 0.10f * smoothLevel + 0.04f * (float) Math.sin(phase));
            glowPaint.setShader(new RadialGradient(
                    cx, cy, Math.max(1f, glowRadius),
                    new int[] { (0x55 << 24) | pRgb, (0x22 << 24) | aRgb, 0x00000000 },
                    new float[] { 0.15f, 0.58f, 1f },
                    Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, glowRadius, glowPaint);

            // 2. State-specific dynamic layer
            if (isSearching) {
                drawKnowledgeRadarLayer(canvas, cx, cy, coreR, maxR, pRgb, aRgb);
            } else if (isSpeaking) {
                drawSpeakingRippleLayer(canvas, cx, cy, coreR, maxR, pRgb, aRgb);
            } else if (!isMuted) {
                drawListeningSpectrumLayer(canvas, cx, cy, coreR, maxR, pRgb, aRgb);
            } else {
                dashRingPaint.setColor((0x55 << 24) | pRgb);
                canvas.drawCircle(cx, cy, coreR * 1.45f, dashRingPaint);
            }

            // 3. Hit-burst shockwave ring when knowledge files are found
            if (hitBurst > 0.02f) {
                float burstR = coreR + (maxR - coreR) * (1f - hitBurst);
                int alpha = Math.min(255, (int) (hitBurst * 220));
                ringPaint.setColor((alpha << 24) | 0x38BDF8);
                ringPaint.setStrokeWidth(4.5f * hitBurst + 1.5f);
                canvas.drawCircle(cx, cy, burstR, ringPaint);
            }

            // 4. Luminous gradient core orb
            float breathe = isMuted ? 1f : (1f + 0.05f * (float) Math.sin(phase * 1.8f) + 0.08f * smoothLevel);
            float drawnCoreR = coreR * breathe;
            corePaint.setShader(new RadialGradient(
                    cx - drawnCoreR * 0.25f, cy - drawnCoreR * 0.28f, Math.max(1f, drawnCoreR * 1.35f),
                    new int[] { (0xFF << 24) | aRgb, (0xFF << 24) | pRgb, 0xFF141B36 },
                    new float[] { 0f, 0.62f, 1f },
                    Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, drawnCoreR, corePaint);

            // Crisp specular rim on core
            ringPaint.setColor((0x99 << 24) | aRgb);
            ringPaint.setStrokeWidth(2.4f);
            canvas.drawCircle(cx, cy, drawnCoreR, ringPaint);

            // 5. Center typography
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            float mainY = cy - (fm.ascent + fm.descent) * 0.5f - dpLocal(6);
            canvas.drawText(mainLabel, cx, mainY, textPaint);
            canvas.drawText(subLabel, cx, mainY + dpLocal(17), subTextPaint);
        }

        private void drawListeningSpectrumLayer(
                Canvas canvas, float cx, float cy, float coreR, float maxR, int pRgb, int aRgb) {
            // Subtle outer orbital guide ring
            dashRingPaint.setColor((0x44 << 24) | aRgb);
            canvas.save();
            canvas.rotate(phase * 12f, cx, cy);
            canvas.drawCircle(cx, cy, maxR * 0.88f, dashRingPaint);
            canvas.restore();

            // 32-bar radial equalizer dancing with live voice energy
            barPaint.setStrokeWidth(dpLocal(3));
            float baseR = coreR * 1.24f;
            float maxBarLen = (maxR * 0.84f) - baseR;
            int count = spectrumBars.length;
            for (int i = 0; i < count; i++) {
                double angle = (2.0 * Math.PI * i / count) + phase * 0.25;
                float len = Math.max(dpLocal(4), maxBarLen * spectrumBars[i]);
                float x1 = cx + (float) Math.cos(angle) * baseR;
                float y1 = cy + (float) Math.sin(angle) * baseR;
                float x2 = cx + (float) Math.cos(angle) * (baseR + len);
                float y2 = cy + (float) Math.sin(angle) * (baseR + len);
                int alpha = Math.min(255, (int) (110 + 145 * spectrumBars[i]));
                barPaint.setColor((alpha << 24) | ((i % 2 == 0) ? aRgb : pRgb));
                canvas.drawLine(x1, y1, x2, y2, barPaint);
            }

            // 5 drifting ambient particles
            for (int i = 0; i < 5; i++) {
                double a = phase * (0.6 + i * 0.14) + i * 1.25;
                float r = maxR * (0.72f + 0.16f * (float) Math.sin(phase + i));
                float px = cx + (float) Math.cos(a) * r;
                float py = cy + (float) Math.sin(a) * r;
                nodePaint.setColor((0xAA << 24) | aRgb);
                canvas.drawCircle(px, py, dpLocal(2) + (i % 2), nodePaint);
            }
        }

        private void drawKnowledgeRadarLayer(
                Canvas canvas, float cx, float cy, float coreR, float maxR, int pRgb, int aRgb) {
            // Concentric radar scan rings
            dashRingPaint.setColor((0x55 << 24) | aRgb);
            canvas.drawCircle(cx, cy, maxR * 0.66f, dashRingPaint);
            dashRingPaint.setColor((0x44 << 24) | pRgb);
            canvas.drawCircle(cx, cy, maxR * 0.90f, dashRingPaint);

            // Rotating 360-degree radar sweep fan
            SweepGradient sweep = new SweepGradient(
                    cx, cy,
                    new int[] { 0x00000000, 0x00000000, (0x22 << 24) | pRgb, (0x88 << 24) | aRgb, 0x00000000 },
                    new float[] { 0f, 0.58f, 0.78f, 0.97f, 1f });
            sweepMatrix.setRotate((phase * 145f) % 360f, cx, cy);
            sweep.setLocalMatrix(sweepMatrix);
            radarPaint.setShader(sweep);
            canvas.drawCircle(cx, cy, maxR * 0.90f, radarPaint);

            // 6 orbiting knowledge graph nodes + glowing neural edges + mini doc cards converging inward
            int nodeCount = 6;
            float[] nx = new float[nodeCount];
            float[] ny = new float[nodeCount];
            for (int i = 0; i < nodeCount; i++) {
                double angle = (2.0 * Math.PI * i / nodeCount) + phase * (0.95 + (i % 2) * 0.25);
                float orbitR = maxR * (0.64f + 0.22f * (float) Math.sin(phase * 1.4f + i * 1.1f));
                nx[i] = cx + (float) Math.cos(angle) * orbitR;
                ny[i] = cy + (float) Math.sin(angle) * orbitR;
            }

            // Connect knowledge nodes to core & neighbors (graph feel)
            for (int i = 0; i < nodeCount; i++) {
                edgePaint.setColor((0x55 << 24) | aRgb);
                canvas.drawLine(cx, cy, nx[i], ny[i], edgePaint);
                int next = (i + 1) % nodeCount;
                edgePaint.setColor((0x44 << 24) | pRgb);
                canvas.drawLine(nx[i], ny[i], nx[next], ny[next], edgePaint);
            }

            // Draw mini glowing document badges on alternating nodes
            for (int i = 0; i < nodeCount; i++) {
                if (i % 2 == 0) {
                    float dw = dpLocal(9);
                    float dh = dpLocal(11);
                    docRect.set(nx[i] - dw * 0.5f, ny[i] - dh * 0.5f, nx[i] + dw * 0.5f, ny[i] + dh * 0.5f);
                    docCardPaint.setColor((0xDD << 24) | aRgb);
                    canvas.drawRoundRect(docRect, 3f, 3f, docCardPaint);
                    ringPaint.setColor(0xFFFFFFFF);
                    ringPaint.setStrokeWidth(1.4f);
                    canvas.drawRoundRect(docRect, 3f, 3f, ringPaint);
                } else {
                    nodePaint.setColor((0xEE << 24) | pRgb);
                    canvas.drawCircle(nx[i], ny[i], dpLocal(4), nodePaint);
                }
            }
        }

        private void drawSpeakingRippleLayer(
                Canvas canvas, float cx, float cy, float coreR, float maxR, int pRgb, int aRgb) {
            // 3 expanding harmonic wave rings
            for (int i = 0; i < 3; i++) {
                float progress = ((phase * 0.42f) + i / 3f) % 1f;
                float r = coreR * 1.15f + (maxR * 0.92f - coreR * 1.15f) * progress;
                int alpha = Math.max(0, Math.min(255, (int) ((1f - progress) * 175)));
                ringPaint.setColor((alpha << 24) | ((i % 2 == 0) ? aRgb : pRgb));
                ringPaint.setStrokeWidth(dpLocal(2) + (1f - progress) * dpLocal(2));
                canvas.drawCircle(cx, cy, r, ringPaint);
            }

            // Gentle outer vocal spectrum dots
            int count = spectrumBars.length;
            float baseR = coreR * 1.32f;
            float maxBarLen = (maxR * 0.78f) - baseR;
            barPaint.setStrokeWidth(dpLocal(3));
            for (int i = 0; i < count; i += 2) {
                double angle = (2.0 * Math.PI * i / count) - phase * 0.35;
                float len = Math.max(dpLocal(4), maxBarLen * spectrumBars[i]);
                float x1 = cx + (float) Math.cos(angle) * baseR;
                float y1 = cy + (float) Math.sin(angle) * baseR;
                float x2 = cx + (float) Math.cos(angle) * (baseR + len);
                float y2 = cy + (float) Math.sin(angle) * (baseR + len);
                barPaint.setColor((0xCC << 24) | aRgb);
                canvas.drawLine(x1, y1, x2, y2, barPaint);
            }
        }

        private float dpLocal(int v) {
            return TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
        }
    }
}
