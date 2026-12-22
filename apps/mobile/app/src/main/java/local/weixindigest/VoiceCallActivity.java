package local.weixindigest;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Paint;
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
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.util.Locale;

/**
 * Immersive full-screen real-time voice call UI connected to ArkMind's personal knowledge base.
 * Reuses local Silero/Adaptive VAD + SenseVoice offline ASR + Desktop SAG2/Offline RAG + free system TTS.
 */
public final class VoiceCallActivity extends Activity implements VoiceCallEngine.Listener {

    private static final int REQ_RECORD_AUDIO = 4201;

    private static final int BG_DARK = 0xFF101424;
    private static final int BG_PANEL = 0xFF1A2036;
    private static final int BG_USER_BUBBLE = 0xFF283566;
    private static final int BORDER_SUBTLE = 0xFF2B3454;
    private static final int TEXT_LIGHT = 0xFFF5F3EC;
    private static final int TEXT_DIM = 0xFF98A2BE;
    private static final int COLOR_LISTEN = 0xFF5A70FF;
    private static final int COLOR_THINK = 0xFFF59E0B;
    private static final int COLOR_SPEAK = 0xFF22C55E;
    private static final int COLOR_MUTE = 0xFF64748B;
    private static final int COLOR_HANGUP = 0xFFE53E3E;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private VoiceCallEngine engine;
    private AudioManager audioManager;
    private int savedAudioMode = AudioManager.MODE_NORMAL;
    private boolean savedSpeakerOn = false;
    private boolean speakerOn = true;
    private boolean wasVoiceCaptureRunning = false;
    private boolean callStarted = false;
    private boolean finishedCleanly = false;

    private LinearLayout rootView;
    private LinearLayout topBar;
    private LinearLayout bottomDock;
    private TextView modeBadgeView;
    private TextView timerView;
    private TextView statusTextView;
    private TextView errorBannerView;
    private CallOrbView orbView;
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
        if (engine != null) {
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

        // Release background VoiceCaptureService microphone first to avoid dual-AudioRecord conflict
        wasVoiceCaptureRunning = VoiceCaptureService.isRunning();
        if (wasVoiceCaptureRunning) {
            VoiceCaptureService.stop(getApplicationContext());
        }

        configureCallAudioRouting();
        engine = new VoiceCallEngine(this, this);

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
            // Default to speakerphone unless a Bluetooth/wired headset is already connected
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
                    topBar.setPadding(dp(18), sys.top + dp(12), dp(18), dp(10));
                    bottomDock.setPadding(dp(24), dp(14), dp(24), imeVisible ? dp(10) : sys.bottom + dp(18));
                    return WindowInsets.CONSUMED;
                }
                @SuppressWarnings("deprecation")
                int top = insets.getSystemWindowInsetTop();
                @SuppressWarnings("deprecation")
                int bottom = insets.getSystemWindowInsetBottom();
                topBar.setPadding(dp(18), top + dp(12), dp(18), dp(10));
                bottomDock.setPadding(dp(24), dp(14), dp(24), bottom + dp(18));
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
        topBar.setPadding(dp(18), dp(16), dp(18), dp(10));

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);

        TextView titleTv = new TextView(this);
        titleTv.setText("ArkMind 知识通话");
        titleTv.setTextColor(TEXT_LIGHT);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        titleCol.addView(titleTv);

        AppConfig cfg = AppConfig.get(this);
        modeBadgeView = new TextView(this);
        modeBadgeView.setText(cfg.hasDesktopApi() ? "● 实时连线桌面知识库" : "● 本地知识库模式");
        modeBadgeView.setTextColor(cfg.hasDesktopApi() ? COLOR_SPEAK : COLOR_THINK);
        modeBadgeView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        LinearLayout.LayoutParams mbLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mbLp.topMargin = dp(2);
        titleCol.addView(modeBadgeView, mbLp);

        topBar.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        timerView = new TextView(this);
        timerView.setText("00:00");
        timerView.setTextColor(TEXT_DIM);
        timerView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        timerView.setTypeface(Typeface.MONOSPACE);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.rightMargin = dp(12);
        topBar.addView(timerView, tLp);

        TextView kbToggle = new TextView(this);
        kbToggle.setText("键盘");
        kbToggle.setTextColor(TEXT_LIGHT);
        kbToggle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        kbToggle.setPadding(dp(12), dp(6), dp(12), dp(6));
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
        errorBannerView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        errorBannerView.setPadding(dp(14), dp(8), dp(14), dp(8));
        errorBannerView.setBackground(roundedDark(0xFF332712, 0xFF785219, 12));
        LinearLayout.LayoutParams ebLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ebLp.setMargins(dp(18), dp(2), dp(18), dp(6));
        rootView.addView(errorBannerView, ebLp);

        // Centerpiece Orb + Status
        LinearLayout orbBox = new LinearLayout(this);
        orbBox.setOrientation(LinearLayout.VERTICAL);
        orbBox.setGravity(Gravity.CENTER_HORIZONTAL);
        orbBox.setPadding(0, dp(8), 0, dp(6));

        orbView = new CallOrbView(this);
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
                    Toast.makeText(VoiceCallActivity.this, "直接说话即可，停顿约 1 秒会自动提问", Toast.LENGTH_SHORT).show();
                }
            }
        });
        orbBox.addView(orbView, new LinearLayout.LayoutParams(dp(168), dp(168)));

        statusTextView = new TextView(this);
        statusTextView.setText("正在连接麦克风…");
        statusTextView.setTextColor(TEXT_LIGHT);
        statusTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        statusTextView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        stLp.setMargins(dp(20), dp(4), dp(20), dp(4));
        orbBox.addView(statusTextView, stLp);

        rootView.addView(orbBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Scrollable Live Transcript & Knowledge Hits
        transcriptScroll = new ScrollView(this);
        transcriptScroll.setFillViewport(true);
        transcriptList = new LinearLayout(this);
        transcriptList.setOrientation(LinearLayout.VERTICAL);
        transcriptList.setPadding(dp(16), dp(8), dp(16), dp(12));

        TextView welcomeTip = new TextView(this);
        welcomeTip.setText("你可以直接问我：\n“我最近关于某项目的进展到哪了？”\n“今天有哪些待办还没完成？”\n“上周记的那条笔记里写了什么？”");
        welcomeTip.setTextColor(TEXT_DIM);
        welcomeTip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        welcomeTip.setLineSpacing(dp(4), 1f);
        welcomeTip.setGravity(Gravity.CENTER);
        welcomeTip.setPadding(dp(16), dp(18), dp(16), dp(18));
        transcriptList.addView(welcomeTip);

        transcriptScroll.addView(transcriptList, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        rootView.addView(transcriptScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Optional Keyboard Input Bar (hidden by default)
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
        bottomDock.setPadding(dp(24), dp(14), dp(24), dp(24));

        // Mute button
        LinearLayout muteWrap = buildCircleControl("麦", "静音", BG_PANEL, BORDER_SUBTLE, 56, new View.OnClickListener() {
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

        // Hangup button
        LinearLayout hangupWrap = buildCircleControl("挂断", "结束通话", COLOR_HANGUP, 0, 68, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                handleHangupClick();
            }
        });
        bottomDock.addView(hangupWrap, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        // Speaker toggle button
        LinearLayout speakerWrap = buildCircleControl("扬声", "扬声器", COLOR_LISTEN, 0, 56, new View.OnClickListener() {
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
        muteBtnIcon.setBackground(roundedDark(m ? 0xFF475569 : BG_PANEL, m ? 0 : BORDER_SUBTLE, 28));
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
        speakerBtnIcon.setBackground(roundedDark(speakerOn ? COLOR_LISTEN : BG_PANEL, speakerOn ? 0 : BORDER_SUBTLE, 28));
        speakerBtnLabel.setText(speakerOn ? "扬声器开" : "听筒模式");
    }

    private void handleHangupClick() {
        if (finishedCleanly) return;
        int turns = engine != null ? engine.getTurnCount() : 0;
        if (turns <= 0) {
            finishedCleanly = true;
            finish();
            return;
        }
        if (engine != null) {
            engine.setMuted(true);
            engine.interruptAndListen();
        }
        new AlertDialog.Builder(this)
                .setTitle("结束本次知识通话")
                .setMessage("本次共对话 " + turns + " 轮，是否将通话记录保存到今日语音记录（会自动并入今日汇总）？")
                .setPositiveButton("保存并结束", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        boolean ok = engine != null && engine.saveCallToVoiceStore();
                        Toast.makeText(
                                VoiceCallActivity.this,
                                ok ? "已保存到今日语音记录" : "保存失败",
                                Toast.LENGTH_SHORT).show();
                        finishedCleanly = true;
                        finish();
                    }
                })
                .setNegativeButton("直接结束", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        finishedCleanly = true;
                        finish();
                    }
                })
                .setNeutralButton("继续通话", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (engine != null) {
                            engine.setMuted(false);
                            refreshMuteButton();
                        }
                    }
                })
                .show();
    }

    // ---- VoiceCallEngine.Listener callbacks (already on UI thread) ----

    @Override
    public void onStateChanged(VoiceCallEngine.State state, String statusHint) {
        if (statusTextView != null) {
            statusTextView.setText(statusHint);
        }
        if (orbView != null) {
            orbView.setEngineState(state);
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

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        row.addView(bubble);
        transcriptList.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        scrollToBottom();
    }

    @Override
    public void onAssistantReply(VoiceCallEngine.CallTurn turn) {
        clearWelcomeIfNeeded();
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

        TextView body = new TextView(this);
        body.setText(turn.assistantText);
        body.setTextColor(TEXT_LIGHT);
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        body.setLineSpacing(dp(4), 1f);
        card.addView(body);

        if (!turn.refTitles.isEmpty()) {
            StringBuilder refSb = new StringBuilder("命中知识库：");
            for (int i = 0; i < turn.refTitles.size(); i++) {
                if (i > 0) refSb.append(" · ");
                refSb.append(turn.refTitles.get(i));
            }
            TextView refs = new TextView(this);
            refs.setText(refSb.toString());
            refs.setTextColor(0xFFA5B4FC);
            refs.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            refs.setMaxLines(2);
            refs.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(6);
            card.addView(refs, rlp);
        }

        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.rightMargin = dp(24);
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
     * Custom Canvas-drawn animated breathing orb representing live call state and voice energy.
     */
    private static final class CallOrbView extends View {
        private final Paint outerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint midPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint corePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint iconTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        private VoiceCallEngine.State state = VoiceCallEngine.State.LISTENING;
        private float targetLevel = 0f;
        private float smoothLevel = 0f;
        private float phase = 0f;
        private boolean attached = false;

        private final Runnable frameRunnable = new Runnable() {
            @Override
            public void run() {
                if (!attached) return;
                phase += 0.08f;
                smoothLevel = smoothLevel * 0.78f + targetLevel * 0.22f;
                invalidate();
                postOnAnimation(this);
            }
        };

        CallOrbView(Context ctx) {
            super(ctx);
            iconTextPaint.setColor(TEXT_LIGHT);
            iconTextPaint.setTextAlign(Paint.Align.CENTER);
            iconTextPaint.setTypeface(Typeface.DEFAULT_BOLD);
            iconTextPaint.setTextSize(TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP, 15f, ctx.getResources().getDisplayMetrics()));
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
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            float maxR = Math.min(cx, cy) * 0.92f;

            int baseColor;
            String centerLabel;
            float pulse;
            if (state == VoiceCallEngine.State.THINKING || state == VoiceCallEngine.State.TRANSCRIBING) {
                baseColor = COLOR_THINK;
                centerLabel = state == VoiceCallEngine.State.TRANSCRIBING ? "识别中" : "查知识库";
                pulse = 0.5f + 0.5f * (float) Math.sin(phase * 2.1f);
            } else if (state == VoiceCallEngine.State.SPEAKING) {
                baseColor = COLOR_SPEAK;
                centerLabel = "轻点打断";
                pulse = 0.5f + 0.5f * (float) Math.sin(phase * 2.6f);
            } else if (state == VoiceCallEngine.State.MUTED || state == VoiceCallEngine.State.ERROR) {
                baseColor = COLOR_MUTE;
                centerLabel = state == VoiceCallEngine.State.MUTED ? "已静音" : "重试";
                pulse = 0.1f;
            } else {
                baseColor = COLOR_LISTEN;
                centerLabel = "聆听中";
                pulse = Math.max(0.18f + 0.12f * (float) Math.sin(phase), smoothLevel);
            }

            int rgb = baseColor & 0x00FFFFFF;
            outerPaint.setColor((0x24 << 24) | rgb);
            midPaint.setColor((0x48 << 24) | rgb);
            corePaint.setColor((0xFF << 24) | rgb);

            float coreR = maxR * 0.54f;
            float midR = coreR + maxR * (0.14f + 0.16f * pulse);
            float outerR = coreR + maxR * (0.24f + 0.22f * pulse);

            canvas.drawCircle(cx, cy, outerR, outerPaint);
            canvas.drawCircle(cx, cy, midR, midPaint);
            canvas.drawCircle(cx, cy, coreR, corePaint);

            Paint.FontMetrics fm = iconTextPaint.getFontMetrics();
            float textY = cy - (fm.ascent + fm.descent) * 0.5f;
            canvas.drawText(centerLabel, cx, textY, iconTextPaint);
        }
    }
}
