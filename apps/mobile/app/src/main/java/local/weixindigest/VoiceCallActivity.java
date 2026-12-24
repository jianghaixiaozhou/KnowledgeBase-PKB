package local.weixindigest;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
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
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Serene, warm editorial voice call interface unified with ArkMind's tactile papercraft design.
 * Features a warm ivory canvas, an organic liquid-glass breathing pearl orb, crisp white
 * Keynote-style visual slide stage, and a floating frosted bottom dock.
 */
public final class VoiceCallActivity extends Activity implements VoiceCallEngine.Listener {

    private static final int REQ_RECORD_AUDIO = 4201;

    // Warm Editorial Paper Palette (unified with UiStyle)
    private static final int BG_PAPER_TOP = 0xFFFAF8F4;
    private static final int BG_PAPER_BOTTOM = 0xFFF2EDE3;
    private static final int BG_CARD = 0xFFFFFFFF;
    private static final int BG_SUBTLE = 0xFFF3EFE6;
    private static final int BORDER = 0xFFE6E0D4;
    private static final int BORDER_SOFT = 0xFFEDE8DF;

    private static final int TEXT_PRIMARY = 0xFF1E2028;
    private static final int TEXT_SECONDARY = 0xFF5C5F6E;
    private static final int TEXT_MUTED = 0xFF8B8E9B;

    private static final int INDIGO = 0xFF3B4FE4;
    private static final int INDIGO_SOFT = 0xFFEEF0FD;
    private static final int INDIGO_BORDER = 0xFFD2D8FA;
    private static final int EMERALD = 0xFF1A7F54;
    private static final int EMERALD_SOFT = 0xFFECF8F2;
    private static final int AMBER = 0xFFB86318;
    private static final int AMBER_SOFT = 0xFFFEF6E9;
    private static final int CORAL = 0xFFE5484D;

    private static final String[] SEARCH_STEPS = new String[] {
            "正在翻阅你的知识库与笔记…",
            "正在核对相关上下文与待办…",
            "正在整理简洁要点并准备回答…"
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
    private LinearLayout bottomDockWrap;
    private TextView modeBadgeView;
    private TextView timerView;
    private TextView voicePresetBtn;
    private TextView statusTextView;
    private TextView searchPulsePill;
    private TextView errorBannerView;
    private LiquidPearlOrbView orbView;

    private FrameLayout visualDeckFrame;
    private LinearLayout visualDeckWrap;
    private LinearLayout deckNavRow;
    private TextView deckPrevBtn;
    private TextView deckNextBtn;
    private TextView deckPageLabel;
    private TextView viewModeToggleBtn;
    private boolean showStageMode = true;
    private int currentDeckIndex = -1;
    private final List<VoiceCallEngine.CallTurn> deckTurns = new ArrayList<VoiceCallEngine.CallTurn>();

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
                searchPulsePill.animate().alpha(0.4f).setDuration(180).withEndAction(new Runnable() {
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
        configureLightSystemBars();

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
    private void configureLightSystemBars() {
        Window window = getWindow();
        if (window == null) return;
        window.setStatusBarColor(BG_PAPER_TOP);
        window.setNavigationBarColor(BG_PAPER_BOTTOM);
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
        rootView.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                if (Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets sys = insets.getInsets(
                            WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                    android.graphics.Insets ime = insets.getInsets(WindowInsets.Type.ime());
                    boolean imeVisible = insets.isVisible(WindowInsets.Type.ime());
                    rootView.setPadding(sys.left, 0, sys.right, imeVisible ? ime.bottom : 0);
                    topBar.setPadding(dp(18), sys.top + dp(12), dp(18), dp(8));
                    bottomDockWrap.setPadding(dp(18), dp(6), dp(18), imeVisible ? dp(8) : sys.bottom + dp(14));
                    return WindowInsets.CONSUMED;
                }
                @SuppressWarnings("deprecation")
                int top = insets.getSystemWindowInsetTop();
                @SuppressWarnings("deprecation")
                int bottom = insets.getSystemWindowInsetBottom();
                topBar.setPadding(dp(18), top + dp(12), dp(18), dp(8));
                bottomDockWrap.setPadding(dp(18), dp(6), dp(18), bottom + dp(14));
                @SuppressWarnings("deprecation")
                WindowInsets consumed = insets.consumeSystemWindowInsets();
                return consumed;
            }
        });
    }

    private void buildUi() {
        rootView = new LinearLayout(this);
        rootView.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bgGrad = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[] { BG_PAPER_TOP, BG_PAPER_BOTTOM });
        rootView.setBackground(bgGrad);

        // Top Bar
        topBar = new LinearLayout(this);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(dp(18), dp(14), dp(18), dp(8));

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);

        TextView titleTv = new TextView(this);
        titleTv.setText("知识通话");
        titleTv.setTextColor(TEXT_PRIMARY);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        titleCol.addView(titleTv);

        AppConfig cfg = AppConfig.get(this);
        modeBadgeView = new TextView(this);
        modeBadgeView.setText(cfg.hasDesktopApi() ? "● 实时连线桌面知识库" : "● 本地知识库模式");
        modeBadgeView.setTextColor(cfg.hasDesktopApi() ? EMERALD : AMBER);
        modeBadgeView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        LinearLayout.LayoutParams mbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mbLp.topMargin = dp(2);
        titleCol.addView(modeBadgeView, mbLp);

        topBar.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        timerView = new TextView(this);
        timerView.setText("00:00");
        timerView.setTextColor(TEXT_MUTED);
        timerView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        timerView.setTypeface(Typeface.MONOSPACE);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.rightMargin = dp(8);
        topBar.addView(timerView, tLp);

        voicePresetBtn = new TextView(this);
        voicePresetBtn.setText(VoiceTtsPlayer.presetDisplayName(VoiceTtsPlayer.loadSavedPreset(this)) + " ▾");
        voicePresetBtn.setTextColor(INDIGO);
        voicePresetBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        voicePresetBtn.setTypeface(Typeface.DEFAULT_BOLD);
        voicePresetBtn.setPadding(dp(11), dp(6), dp(11), dp(6));
        voicePresetBtn.setBackground(roundedLight(BG_CARD, INDIGO_BORDER, 14));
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
        kbToggle.setTextColor(TEXT_SECONDARY);
        kbToggle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        kbToggle.setPadding(dp(11), dp(6), dp(11), dp(6));
        kbToggle.setBackground(roundedLight(BG_CARD, BORDER, 14));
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

        // Optional Error / Hint Banner
        errorBannerView = new TextView(this);
        errorBannerView.setVisibility(View.GONE);
        errorBannerView.setTextColor(AMBER);
        errorBannerView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        errorBannerView.setPadding(dp(14), dp(8), dp(14), dp(8));
        errorBannerView.setBackground(roundedLight(AMBER_SOFT, 0xFFF4DDB0, 12));
        LinearLayout.LayoutParams ebLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ebLp.setMargins(dp(18), dp(2), dp(18), dp(4));
        rootView.addView(errorBannerView, ebLp);

        // Centerpiece Organic Liquid-Glass Pearl Orb + Calm Status
        LinearLayout orbBox = new LinearLayout(this);
        orbBox.setOrientation(LinearLayout.VERTICAL);
        orbBox.setGravity(Gravity.CENTER_HORIZONTAL);
        orbBox.setPadding(0, dp(4), 0, dp(4));

        orbView = new LiquidPearlOrbView(this);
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
                    Toast.makeText(VoiceCallActivity.this, "直接说话即可，停顿约 1 秒自动发问", Toast.LENGTH_SHORT).show();
                }
            }
        });
        orbBox.addView(orbView, new LinearLayout.LayoutParams(dp(176), dp(176)));

        statusTextView = new TextView(this);
        statusTextView.setText("正在连接麦克风…");
        statusTextView.setTextColor(TEXT_PRIMARY);
        statusTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        statusTextView.setTypeface(Typeface.DEFAULT_BOLD);
        statusTextView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.setMargins(dp(20), dp(2), dp(20), dp(4));
        orbBox.addView(statusTextView, stLp);

        searchPulsePill = new TextView(this);
        searchPulsePill.setVisibility(View.GONE);
        searchPulsePill.setText(SEARCH_STEPS[0]);
        searchPulsePill.setTextColor(AMBER);
        searchPulsePill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        searchPulsePill.setGravity(Gravity.CENTER);
        searchPulsePill.setPadding(dp(14), dp(6), dp(14), dp(6));
        searchPulsePill.setBackground(roundedLight(AMBER_SOFT, 0xFFF4DDB0, 16));
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        spLp.topMargin = dp(2);
        spLp.bottomMargin = dp(4);
        orbBox.addView(searchPulsePill, spLp);

        rootView.addView(orbBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Editorial Visual Stage Deck
        visualDeckWrap = new LinearLayout(this);
        visualDeckWrap.setOrientation(LinearLayout.VERTICAL);
        visualDeckWrap.setVisibility(View.GONE);
        visualDeckWrap.setPadding(dp(16), dp(2), dp(16), dp(4));

        visualDeckFrame = new FrameLayout(this);
        visualDeckWrap.addView(visualDeckFrame, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        deckNavRow = new LinearLayout(this);
        deckNavRow.setOrientation(LinearLayout.HORIZONTAL);
        deckNavRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams dnrLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dnrLp.topMargin = dp(8);

        deckPrevBtn = new TextView(this);
        deckPrevBtn.setText("‹ 上一页");
        deckPrevBtn.setTextColor(TEXT_PRIMARY);
        deckPrevBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        deckPrevBtn.setPadding(dp(12), dp(6), dp(12), dp(6));
        deckPrevBtn.setBackground(roundedLight(BG_CARD, BORDER, 12));
        deckPrevBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (currentDeckIndex > 0) showDeckPage(currentDeckIndex - 1);
            }
        });
        deckNavRow.addView(deckPrevBtn);

        deckPageLabel = new TextView(this);
        deckPageLabel.setText("1 / 1");
        deckPageLabel.setTextColor(TEXT_MUTED);
        deckPageLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        deckPageLabel.setGravity(Gravity.CENTER);
        deckNavRow.addView(deckPageLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        viewModeToggleBtn = new TextView(this);
        viewModeToggleBtn.setText("全部字幕");
        viewModeToggleBtn.setTextColor(INDIGO);
        viewModeToggleBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        viewModeToggleBtn.setTypeface(Typeface.DEFAULT_BOLD);
        viewModeToggleBtn.setPadding(dp(11), dp(6), dp(11), dp(6));
        viewModeToggleBtn.setBackground(roundedLight(INDIGO_SOFT, INDIGO_BORDER, 12));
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
        deckNextBtn.setTextColor(TEXT_PRIMARY);
        deckNextBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        deckNextBtn.setPadding(dp(12), dp(6), dp(12), dp(6));
        deckNextBtn.setBackground(roundedLight(BG_CARD, BORDER, 12));
        deckNextBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (currentDeckIndex + 1 < deckTurns.size()) showDeckPage(currentDeckIndex + 1);
            }
        });
        deckNavRow.addView(deckNextBtn);
        visualDeckWrap.addView(deckNavRow, dnrLp);

        rootView.addView(visualDeckWrap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Scrollable Full Transcript & Welcome Prompts
        transcriptScroll = new ScrollView(this);
        transcriptScroll.setFillViewport(true);
        transcriptScroll.setVerticalScrollBarEnabled(false);
        transcriptList = new LinearLayout(this);
        transcriptList.setOrientation(LinearLayout.VERTICAL);
        transcriptList.setPadding(dp(18), dp(8), dp(18), dp(12));

        LinearLayout welcomeCard = new LinearLayout(this);
        welcomeCard.setOrientation(LinearLayout.VERTICAL);
        welcomeCard.setPadding(dp(18), dp(16), dp(18), dp(16));
        welcomeCard.setBackground(roundedLight(BG_CARD, BORDER, 18));

        TextView wTitle = new TextView(this);
        wTitle.setText("你可以直接这样聊");
        wTitle.setTextColor(TEXT_PRIMARY);
        wTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        wTitle.setTypeface(Typeface.DEFAULT_BOLD);
        welcomeCard.addView(wTitle);

        TextView wBody = new TextView(this);
        wBody.setText("• “帮我看看今天的待办和 AI 小建议”\n• “XX 事项我已经做完了，帮我划掉并记个新待办”\n• “我最近关于某项目的笔记里有哪些关键结论？”\n\n当天多次通话自动合并至「知识通话」独立文档并实时同步电脑端（断网自动排队补传）");
        wBody.setTextColor(TEXT_SECONDARY);
        wBody.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        wBody.setLineSpacing(dp(4), 1f);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        wlp.topMargin = dp(8);
        welcomeCard.addView(wBody, wlp);

        transcriptList.addView(welcomeCard);

        transcriptScroll.addView(transcriptList, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        rootView.addView(transcriptScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Optional Keyboard Input Bar
        textInputRow = new LinearLayout(this);
        textInputRow.setOrientation(LinearLayout.HORIZONTAL);
        textInputRow.setGravity(Gravity.CENTER_VERTICAL);
        textInputRow.setVisibility(View.GONE);
        textInputRow.setPadding(dp(16), dp(6), dp(16), dp(4));

        textInput = new EditText(this);
        textInput.setHint("输入问题直接语音回答…");
        textInput.setHintTextColor(TEXT_MUTED);
        textInput.setTextColor(TEXT_PRIMARY);
        textInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        textInput.setSingleLine(true);
        textInput.setImeOptions(EditorInfo.IME_ACTION_SEND);
        textInput.setBackground(roundedLight(BG_CARD, BORDER, 18));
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
        sendBtn.setTextColor(0xFFFFFFFF);
        sendBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        sendBtn.setTypeface(Typeface.DEFAULT_BOLD);
        sendBtn.setPadding(dp(16), dp(10), dp(16), dp(10));
        sendBtn.setBackground(roundedLight(INDIGO, 0, 18));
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

        // Floating Elevated White Pill Control Dock
        bottomDockWrap = new LinearLayout(this);
        bottomDockWrap.setOrientation(LinearLayout.VERTICAL);
        bottomDockWrap.setPadding(dp(18), dp(6), dp(18), dp(16));

        LinearLayout dockPill = new LinearLayout(this);
        dockPill.setOrientation(LinearLayout.HORIZONTAL);
        dockPill.setGravity(Gravity.CENTER);
        dockPill.setPadding(dp(14), dp(12), dp(14), dp(12));
        dockPill.setBackground(roundedLight(BG_CARD, BORDER, 30));
        dockPill.setElevation(dp(3));

        LinearLayout muteWrap = buildCircleControl("麦", "静音", BG_SUBTLE, BORDER, TEXT_PRIMARY, 50,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (engine == null) return;
                        engine.setMuted(!engine.isMuted());
                        refreshMuteButton();
                    }
                });
        muteBtnIcon = (TextView) muteWrap.getChildAt(0);
        muteBtnLabel = (TextView) muteWrap.getChildAt(1);
        dockPill.addView(muteWrap, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout hangupWrap = buildCircleControl("挂断", "结束归档", CORAL, 0, 0xFFFFFFFF, 58,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        handleHangupClick();
                    }
                });
        dockPill.addView(hangupWrap, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout speakerWrap = buildCircleControl("扬声", "扬声器开", INDIGO_SOFT, INDIGO_BORDER, INDIGO, 50,
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        toggleSpeaker();
                    }
                });
        speakerBtnIcon = (TextView) speakerWrap.getChildAt(0);
        speakerBtnLabel = (TextView) speakerWrap.getChildAt(1);
        dockPill.addView(speakerWrap, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        bottomDockWrap.addView(dockPill, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        rootView.addView(bottomDockWrap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
    }

    private void showVoicePresetDialog() {
        final String cur = engine != null ? engine.getVoicePreset() : VoiceTtsPlayer.loadSavedPreset(this);
        final Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout sheet = new LinearLayout(this);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(18), dp(12), dp(18), dp(20));
        sheet.setBackground(roundedLight(BG_CARD, BORDER, 24));

        View handle = new View(this);
        handle.setBackground(roundedLight(0xFFD6D0C4, 0, 3));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(dp(40), dp(4));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = dp(14);
        sheet.addView(handle, hlp);

        TextView title = new TextView(this);
        title.setText("选择通话音色");
        title.setTextColor(TEXT_PRIMARY);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        sheet.addView(title);

        TextView sub = new TextView(this);
        sub.setText("点选即可试听并自动保存偏好");
        sub.setTextColor(TEXT_MUTED);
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
            item.setBackground(roundedLight(
                    selected ? INDIGO_SOFT : BG_PAPER_TOP,
                    selected ? INDIGO : BORDER_SOFT,
                    16));

            TextView avatar = new TextView(this);
            boolean isMale = presetId.startsWith("male");
            avatar.setText(isMale ? "男" : "女");
            avatar.setTextColor(0xFFFFFFFF);
            avatar.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            avatar.setTypeface(Typeface.DEFAULT_BOLD);
            avatar.setGravity(Gravity.CENTER);
            avatar.setBackground(roundedLight(isMale ? INDIGO : 0xFF8B5CF6, 0, 17));
            LinearLayout.LayoutParams avLp = new LinearLayout.LayoutParams(dp(34), dp(34));
            avLp.rightMargin = dp(12);
            item.addView(avatar, avLp);

            LinearLayout textCol = new LinearLayout(this);
            textCol.setOrientation(LinearLayout.VERTICAL);
            TextView nameTv = new TextView(this);
            nameTv.setText(presetName);
            nameTv.setTextColor(TEXT_PRIMARY);
            nameTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
            nameTv.setTypeface(Typeface.DEFAULT_BOLD);
            textCol.addView(nameTv);

            TextView descTv = new TextView(this);
            descTv.setText(presetDesc);
            descTv.setTextColor(TEXT_SECONDARY);
            descTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            textCol.addView(descTv);
            item.addView(textCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView checkTv = new TextView(this);
            checkTv.setText(selected ? "✓ 当前" : "试听");
            checkTv.setTextColor(selected ? INDIGO : TEXT_MUTED);
            checkTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            checkTv.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            item.addView(checkTv);

            item.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (engine != null) engine.previewVoicePreset(presetId);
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
        cancelBtn.setTextColor(TEXT_SECONDARY);
        cancelBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        cancelBtn.setGravity(Gravity.CENTER);
        cancelBtn.setPadding(dp(12), dp(11), dp(12), dp(11));
        cancelBtn.setBackground(roundedLight(BG_SUBTLE, 0, 14));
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
            win.setDimAmount(0.35f);
        }
        dialog.show();
    }

    private void refreshVoicePresetButton() {
        if (voicePresetBtn == null) return;
        String id = engine != null ? engine.getVoicePreset() : VoiceTtsPlayer.loadSavedPreset(this);
        voicePresetBtn.setText(VoiceTtsPlayer.presetDisplayName(id) + " ▾");
    }

    private LinearLayout buildCircleControl(
            String iconText, String labelText, int fill, int stroke, int textColor, int sizeDp,
            View.OnClickListener listener) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);

        TextView circle = new TextView(this);
        circle.setText(iconText);
        circle.setTextColor(textColor);
        circle.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeDp >= 56 ? 14f : 13f);
        circle.setTypeface(Typeface.DEFAULT_BOLD);
        circle.setGravity(Gravity.CENTER);
        circle.setBackground(roundedLight(fill, stroke, sizeDp / 2));
        circle.setOnClickListener(listener);
        col.addView(circle, new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));

        TextView lbl = new TextView(this);
        lbl.setText(labelText);
        lbl.setTextColor(TEXT_MUTED);
        lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        lbl.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(5);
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
        muteBtnIcon.setTextColor(m ? 0xFFFFFFFF : TEXT_PRIMARY);
        muteBtnIcon.setBackground(roundedLight(m ? TEXT_SECONDARY : BG_SUBTLE, m ? 0 : BORDER, 25));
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
        speakerBtnIcon.setTextColor(speakerOn ? INDIGO : TEXT_PRIMARY);
        speakerBtnIcon.setBackground(roundedLight(
                speakerOn ? INDIGO_SOFT : BG_SUBTLE,
                speakerOn ? INDIGO_BORDER : BORDER,
                25));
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
                    "已合并归档至当日「" + SyncPathResolver.CAT_VOICE_CALL + "」并实时同步电脑端（断网自动补传）",
                    Toast.LENGTH_LONG).show();
        }
        finish();
    }

    // ---- VoiceCallEngine.Listener ----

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
                searchPulsePill.setVisibility(View.VISIBLE);
                searchPulsePill.animate().alpha(1f).setDuration(240).start();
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
        bubble.setTextColor(0xFFFFFFFF);
        bubble.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        bubble.setLineSpacing(dp(3), 1f);
        bubble.setPadding(dp(14), dp(10), dp(14), dp(10));
        bubble.setBackground(roundedLight(INDIGO, 0, 16));
        bubble.setMaxWidth(dp(275));

        row.addView(bubble);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.bottomMargin = dp(10);
        transcriptList.addView(row, rlp);
        scrollToBottom();
    }

    @Override
    public void onAssistantReply(VoiceCallEngine.CallTurn turn) {
        clearWelcomeIfNeeded();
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
                modeBadgeView.setTextColor(EMERALD);
            } else {
                modeBadgeView.setText("● 本地缓存与今日记录模式");
                modeBadgeView.setTextColor(AMBER);
            }
        }

        // Also keep clean transcript entry for "全部字幕" view
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        card.setBackground(roundedLight(BG_CARD, BORDER, 16));

        if (!turn.refTitles.isEmpty()) {
            HorizontalScrollView railScroll = new HorizontalScrollView(this);
            railScroll.setHorizontalScrollBarEnabled(false);
            LinearLayout rail = new LinearLayout(this);
            rail.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = 0; i < turn.refTitles.size(); i++) {
                TextView chip = new TextView(this);
                chip.setText("📄 " + turn.refTitles.get(i));
                chip.setTextColor(INDIGO);
                chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                chip.setMaxLines(1);
                chip.setEllipsize(TextUtils.TruncateAt.END);
                chip.setMaxWidth(dp(180));
                chip.setPadding(dp(9), dp(5), dp(9), dp(5));
                chip.setBackground(roundedLight(INDIGO_SOFT, 0, 10));
                LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i < turn.refTitles.size() - 1) chipLp.rightMargin = dp(6);
                rail.addView(chip, chipLp);
            }
            railScroll.addView(rail);
            LinearLayout.LayoutParams rslp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rslp.bottomMargin = dp(8);
            card.addView(railScroll, rslp);
        }

        TextView body = new TextView(this);
        body.setText(turn.assistantText);
        body.setTextColor(TEXT_PRIMARY);
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        body.setLineSpacing(dp(4), 1f);
        card.addView(body);

        if (turn.actionBadges != null && !turn.actionBadges.isEmpty()) {
            for (String b : turn.actionBadges) {
                TextView badge = new TextView(this);
                badge.setText(b);
                badge.setTextColor(EMERALD);
                badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                badge.setTypeface(Typeface.DEFAULT_BOLD);
                badge.setPadding(dp(10), dp(6), dp(10), dp(6));
                badge.setBackground(roundedLight(EMERALD_SOFT, 0xFFC5EAD4, 10));
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                blp.topMargin = dp(7);
                card.addView(badge, blp);
            }
        }

        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.rightMargin = dp(18);
        clp.bottomMargin = dp(12);
        transcriptList.addView(card, clp);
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
        int targetSize = dp(104);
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
            viewModeToggleBtn.setText(showStageMode ? "全部字幕" : "返回卡片");
        }
    }

    private void clearWelcomeIfNeeded() {
        if (transcriptList != null && transcriptList.getChildCount() == 1
                && transcriptList.getChildAt(0) instanceof LinearLayout
                && deckTurns.isEmpty()) {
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

    private GradientDrawable roundedLight(int fillColor, int strokeColor, int radiusDp) {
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
     * Calm, organic Liquid-Glass Pearl Orb inspired by modern ceramic/watercolor voice UIs.
     * Smooth morphing translucent fluid blobs + soft ambient watercolor halo + crisp specular gloss,
     * with zero harsh neon lines or visual clutter.
     */
    private static final class LiquidPearlOrbView extends View {
        private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint blobPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint corePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glossPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ripplePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pearlDotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path blobPath = new Path();

        private VoiceCallEngine.State state = VoiceCallEngine.State.LISTENING;
        private float targetLevel = 0f;
        private float smoothLevel = 0f;
        private float phase = 0f;
        private boolean attached = false;

        private final Runnable frameRunnable = new Runnable() {
            @Override
            public void run() {
                if (!attached) return;
                phase += 0.036f;
                smoothLevel = smoothLevel * 0.80f + targetLevel * 0.20f;
                invalidate();
                postOnAnimation(this);
            }
        };

        LiquidPearlOrbView(Context ctx) {
            super(ctx);
            ripplePaint.setStyle(Paint.Style.STROKE);
            ripplePaint.setStrokeWidth(2.4f);
        }

        void setEngineState(VoiceCallEngine.State st) {
            this.state = st == null ? VoiceCallEngine.State.LISTENING : st;
            invalidate();
        }

        void setAudioLevel(float level) {
            this.targetLevel = Math.max(0f, Math.min(1f, level));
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
            float maxR = Math.min(cx, cy) * 0.90f;
            float baseR = maxR * 0.54f;

            boolean isThinking = (state == VoiceCallEngine.State.THINKING
                    || state == VoiceCallEngine.State.TRANSCRIBING);
            boolean isSpeaking = (state == VoiceCallEngine.State.SPEAKING);
            boolean isMuted = (state == VoiceCallEngine.State.MUTED || state == VoiceCallEngine.State.ERROR);

            int cMain;
            int cSoft;
            int cDeep;
            if (isThinking) {
                cMain = 0xFFF59E0B;
                cSoft = 0xFFFDE68A;
                cDeep = 0xFFD97706;
            } else if (isSpeaking) {
                cMain = 0xFF10B981;
                cSoft = 0xFFA7F3D0;
                cDeep = 0xFF059669;
            } else if (isMuted) {
                cMain = 0xFF94A3B8;
                cSoft = 0xFFE2E8F0;
                cDeep = 0xFF64748B;
            } else {
                cMain = 0xFF5B6CF9;
                cSoft = 0xFFBAE6FD;
                cDeep = 0xFF3B4FE4;
            }

            int mainRgb = cMain & 0x00FFFFFF;
            int softRgb = cSoft & 0x00FFFFFF;

            // 1. Soft watercolor ambient halo on warm paper
            float haloR = maxR * (0.86f + 0.12f * smoothLevel + 0.03f * (float) Math.sin(phase));
            haloPaint.setShader(new RadialGradient(
                    cx, cy, Math.max(1f, haloR),
                    new int[] { (0x36 << 24) | mainRgb, (0x18 << 24) | softRgb, 0x00000000 },
                    new float[] { 0.25f, 0.65f, 1f },
                    Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, haloR, haloPaint);

            // 2. Gentle concentric watercolor ripples when speaking
            if (isSpeaking) {
                for (int i = 0; i < 2; i++) {
                    float p = ((phase * 0.35f) + i * 0.5f) % 1f;
                    float r = baseR * 1.05f + (maxR * 0.92f - baseR * 1.05f) * p;
                    int alpha = Math.max(0, Math.min(255, (int) ((1f - p) * 110)));
                    ripplePaint.setColor((alpha << 24) | mainRgb);
                    canvas.drawCircle(cx, cy, r, ripplePaint);
                }
            }

            // 3. Two organic morphing liquid-glass aura layers
            float amp = isMuted ? 0.01f : (isSpeaking ? 0.085f : (0.045f + smoothLevel * 0.11f));
            drawOrganicBlob(canvas, cx, cy, baseR * (1.10f + smoothLevel * 0.10f), amp, phase, (0x38 << 24) | softRgb);
            drawOrganicBlob(canvas, cx, cy, baseR * (1.03f + smoothLevel * 0.06f), amp * 0.85f, -phase * 1.25f + 1.4f, (0x55 << 24) | mainRgb);

            // 4. Luminous liquid-pearl core sphere
            float coreScale = isMuted ? 1f : (1f + 0.035f * (float) Math.sin(phase * 1.6f) + 0.07f * smoothLevel);
            float coreR = baseR * coreScale;
            float lightX = cx - coreR * 0.32f;
            float lightY = cy - coreR * 0.34f;
            corePaint.setShader(new RadialGradient(
                    lightX, lightY, Math.max(1f, coreR * 1.45f),
                    new int[] { 0xFFFFFFFF, cSoft, cMain, cDeep },
                    new float[] { 0f, 0.28f, 0.72f, 1f },
                    Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, coreR, corePaint);

            // 5. Subtle frosted glass top-left specular sheen
            glossPaint.setShader(new RadialGradient(
                    cx - coreR * 0.28f, cy - coreR * 0.35f, Math.max(1f, coreR * 0.55f),
                    new int[] { 0x99FFFFFF, 0x00FFFFFF },
                    new float[] { 0f, 1f },
                    Shader.TileMode.CLAMP));
            canvas.drawCircle(cx - coreR * 0.22f, cy - coreR * 0.28f, coreR * 0.45f, glossPaint);

            // 6. Two minimal orbiting pearls when searching knowledge base
            if (isThinking) {
                for (int i = 0; i < 2; i++) {
                    double a = phase * 2.2 + i * Math.PI;
                    float orbitR = baseR * 1.32f;
                    float px = cx + (float) Math.cos(a) * orbitR;
                    float py = cy + (float) Math.sin(a) * orbitR;
                    pearlDotPaint.setColor((0xCC << 24) | mainRgb);
                    canvas.drawCircle(px, py, Math.max(4f, baseR * 0.09f), pearlDotPaint);
                }
            }
        }

        private void drawOrganicBlob(
                Canvas canvas, float cx, float cy, float radius, float amp, float t, int color) {
            blobPath.reset();
            int steps = 48;
            for (int i = 0; i <= steps; i++) {
                double theta = (2.0 * Math.PI * i) / steps;
                float r = radius * (1f
                        + amp * (float) Math.sin(3.0 * theta + t)
                        + amp * 0.55f * (float) Math.cos(2.0 * theta - t * 1.3));
                float x = cx + (float) Math.cos(theta) * r;
                float y = cy + (float) Math.sin(theta) * r;
                if (i == 0) {
                    blobPath.moveTo(x, y);
                } else {
                    blobPath.lineTo(x, y);
                }
            }
            blobPath.close();
            blobPaint.setColor(color);
            canvas.drawPath(blobPath, blobPaint);
        }
    }
}
