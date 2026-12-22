package local.weixindigest;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Native 60fps animated visual presentation builder for ArkMind voice calls.
 * Turns silent <ARK_VISUAL>{...}</ARK_VISUAL> JSON payloads (or reply fallback text) into
 * Keynote-style slides, animated timelines, growing KPI bars, side-by-side comparisons,
 * or interactive radiating knowledge star-graphs inside the call stage.
 */
final class VoiceCallVisualStage {

    private static final int BG_CARD = 0xFF141C35;
    private static final int BG_ITEM = 0xFF1B2547;
    private static final int BORDER = 0xFF2E3D6B;
    private static final int TEXT_MAIN = 0xFFF5F3EC;
    private static final int TEXT_SUB = 0xFFA3B1D1;
    private static final int ACCENT_BLUE = 0xFF60A5FA;
    private static final int ACCENT_INDIGO = 0xFF818CF8;
    private static final int ACCENT_EMERALD = 0xFF34D399;
    private static final int ACCENT_AMBER = 0xFFFBBF24;
    private static final int ACCENT_CYAN = 0xFF38BDF8;

    private VoiceCallVisualStage() {}

    static final class VisualSpec {
        final String type; // slide | timeline | metrics | graph | compare
        final String title;
        final String subtitle;
        final String rawJson;

        VisualSpec(String type, String title, String subtitle, String rawJson) {
            this.type = type == null ? "slide" : type;
            this.title = title == null ? "" : title;
            this.subtitle = subtitle == null ? "" : subtitle;
            this.rawJson = rawJson == null ? "" : rawJson;
        }

        String displayTypeLabel() {
            if ("timeline".equals(type)) return "流程时间线";
            if ("metrics".equals(type)) return "数据图解";
            if ("graph".equals(type)) return "知识星图";
            if ("compare".equals(type)) return "对比视图";
            return "要点幻灯片";
        }
    }

    static VisualSpec parseVisualJson(String jsonStr) {
        if (jsonStr == null || jsonStr.trim().isEmpty()) return null;
        String clean = jsonStr.trim();
        if (clean.startsWith("```")) {
            int nl = clean.indexOf('\n');
            if (nl > 0) clean = clean.substring(nl + 1).trim();
            if (clean.endsWith("```")) clean = clean.substring(0, clean.length() - 3).trim();
        }
        try {
            JSONObject obj = new JSONObject(clean);
            String type = obj.optString("type", "slide").trim().toLowerCase(Locale.US);
            if (!"timeline".equals(type) && !"metrics".equals(type)
                    && !"graph".equals(type) && !"compare".equals(type)) {
                type = "slide";
            }
            String title = obj.optString("title", "").trim();
            String subtitle = obj.optString("subtitle", "").trim();
            return new VisualSpec(type, title, subtitle, obj.toString());
        } catch (Throwable ignored) {
            return null;
        }
    }

    static VisualSpec buildFallbackSlide(String userText, String assistantText) {
        try {
            JSONObject obj = new JSONObject();
            obj.put("type", "slide");
            String cleanUser = userText == null ? "" : userText.trim();
            String title = cleanUser.length() > 18 ? cleanUser.substring(0, 18) + "…" : cleanUser;
            if (title.isEmpty()) title = "回答要点";
            obj.put("title", title);

            List<String> sentences = VoiceTtsPlayer.splitIntoSentences(
                    assistantText == null ? "" : assistantText);
            JSONArray points = new JSONArray();
            for (int i = 0; i < sentences.size() && points.length() < 4; i++) {
                String s = sentences.get(i).trim();
                if (s.length() < 4) continue;
                JSONObject p = new JSONObject();
                p.put("label", i == 0 ? "核心结论" : ("要点 " + i));
                p.put("detail", s);
                points.put(p);
            }
            obj.put("points", points);
            return new VisualSpec("slide", title, "", obj.toString());
        } catch (Throwable ignored) {
            return null;
        }
    }

    static View buildAnimatedStageCard(
            final Context ctx,
            final VoiceCallEngine.CallTurn turn,
            int pageIndex,
            int totalPages) {
        VisualSpec spec = turn.visualSpec != null
                ? turn.visualSpec
                : buildFallbackSlide(turn.userText, turn.assistantText);

        LinearLayout outer = new LinearLayout(ctx);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(dp(ctx, 14), dp(ctx, 12), dp(ctx, 14), dp(ctx, 12));
        outer.setBackground(rounded(ctx, BG_CARD, BORDER, 20));

        // Top slide header bar: type badge + page badge + question snippet
        LinearLayout hdr = new LinearLayout(ctx);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);

        TextView typePill = new TextView(ctx);
        String typeLabel = spec != null ? spec.displayTypeLabel() : "要点幻灯片";
        typePill.setText("✦ " + typeLabel);
        typePill.setTextColor(ACCENT_CYAN);
        typePill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        typePill.setTypeface(Typeface.DEFAULT_BOLD);
        typePill.setPadding(dp(ctx, 9), dp(ctx, 4), dp(ctx, 9), dp(ctx, 4));
        typePill.setBackground(rounded(ctx, 0xFF152A4A, 0xFF2F5E94, 10));
        hdr.addView(typePill);

        View sp = new View(ctx);
        hdr.addView(sp, new LinearLayout.LayoutParams(0, dp(ctx, 1), 1f));

        TextView qTag = new TextView(ctx);
        qTag.setText("第 " + (pageIndex + 1) + "/" + Math.max(1, totalPages) + " 页");
        qTag.setTextColor(TEXT_SUB);
        qTag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
        hdr.addView(qTag);

        outer.addView(hdr);

        // Slide Title
        if (spec != null && !spec.title.isEmpty()) {
            TextView titleTv = new TextView(ctx);
            titleTv.setText(spec.title);
            titleTv.setTextColor(TEXT_MAIN);
            titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
            titleTv.setTypeface(Typeface.DEFAULT_BOLD);
            titleTv.setLineSpacing(dp(ctx, 2), 1f);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.topMargin = dp(ctx, 9);
            outer.addView(titleTv, tlp);
        }

        if (spec != null && !spec.subtitle.isEmpty()) {
            TextView subTv = new TextView(ctx);
            subTv.setText(spec.subtitle);
            subTv.setTextColor(TEXT_SUB);
            subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = dp(ctx, 2);
            outer.addView(subTv, slp);
        }

        // Scrollable visual body
        ScrollView bodyScroll = new ScrollView(ctx);
        bodyScroll.setVerticalScrollBarEnabled(false);
        LinearLayout body = new LinearLayout(ctx);
        body.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(ctx, 10);

        if (spec != null) {
            try {
                JSONObject json = new JSONObject(spec.rawJson);
                if ("timeline".equals(spec.type)) {
                    populateTimeline(ctx, body, json.optJSONArray("steps"));
                } else if ("metrics".equals(spec.type)) {
                    populateMetrics(ctx, body, json.optJSONArray("items"));
                } else if ("graph".equals(spec.type)) {
                    populateGraph(ctx, body, json);
                } else if ("compare".equals(spec.type)) {
                    populateCompare(ctx, body, json);
                } else {
                    populateSlidePoints(ctx, body, json.optJSONArray("points"));
                }
            } catch (Throwable ignored) {
                populateFallbackText(ctx, body, turn.assistantText);
            }
        } else {
            populateFallbackText(ctx, body, turn.assistantText);
        }

        // Executed Todo / AI-Suggestion Badges
        if (turn.actionBadges != null && !turn.actionBadges.isEmpty()) {
            LinearLayout actBox = new LinearLayout(ctx);
            actBox.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams abLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            abLp.topMargin = dp(ctx, 10);
            for (int i = 0; i < turn.actionBadges.size(); i++) {
                TextView badge = new TextView(ctx);
                badge.setText(turn.actionBadges.get(i));
                badge.setTextColor(0xFFA7F3D0);
                badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                badge.setTypeface(Typeface.DEFAULT_BOLD);
                badge.setPadding(dp(ctx, 10), dp(ctx, 7), dp(ctx, 10), dp(ctx, 7));
                badge.setBackground(rounded(ctx, 0xFF0E2F26, 0xFF10B981, 12));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i < turn.actionBadges.size() - 1) lp.bottomMargin = dp(ctx, 6);
                actBox.addView(badge, lp);
                animateSlideIn(badge, 240L + i * 90L, dp(ctx, 12));
            }
            body.addView(actBox, abLp);
        }

        // Matched knowledge files strip
        if (turn.refTitles != null && !turn.refTitles.isEmpty()) {
            StringBuilder refSb = new StringBuilder("📄 命中：");
            for (int i = 0; i < turn.refTitles.size(); i++) {
                if (i > 0) refSb.append(" · ");
                refSb.append(turn.refTitles.get(i));
            }
            TextView refsTv = new TextView(ctx);
            refsTv.setText(refSb.toString());
            refsTv.setTextColor(0xFF93C5FD);
            refsTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            refsTv.setMaxLines(2);
            refsTv.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(ctx, 10);
            body.addView(refsTv, rlp);
        }

        // Toggleable verbatim transcript drawer
        final TextView transcriptDrawer = new TextView(ctx);
        transcriptDrawer.setVisibility(View.GONE);
        transcriptDrawer.setText("问：" + turn.userText + "\n\n答：" + turn.assistantText);
        transcriptDrawer.setTextColor(TEXT_SUB);
        transcriptDrawer.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        transcriptDrawer.setLineSpacing(dp(ctx, 3), 1f);
        transcriptDrawer.setPadding(dp(ctx, 11), dp(ctx, 9), dp(ctx, 11), dp(ctx, 9));
        transcriptDrawer.setBackground(rounded(ctx, 0xFF0E1428, 0xFF27345E, 12));

        final TextView toggleBtn = new TextView(ctx);
        toggleBtn.setText("查看原文字幕 ▾");
        toggleBtn.setTextColor(TEXT_SUB);
        toggleBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        toggleBtn.setGravity(Gravity.CENTER);
        toggleBtn.setPadding(dp(ctx, 10), dp(ctx, 6), dp(ctx, 10), dp(ctx, 6));
        toggleBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean show = transcriptDrawer.getVisibility() != View.VISIBLE;
                transcriptDrawer.setVisibility(show ? View.VISIBLE : View.GONE);
                toggleBtn.setText(show ? "收起原文字幕 ▴" : "查看原文字幕 ▾");
            }
        });
        LinearLayout.LayoutParams tgLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tgLp.topMargin = dp(ctx, 8);
        tgLp.gravity = Gravity.CENTER_HORIZONTAL;
        body.addView(toggleBtn, tgLp);

        LinearLayout.LayoutParams tdLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tdLp.topMargin = dp(ctx, 4);
        body.addView(transcriptDrawer, tdLp);

        bodyScroll.addView(body);
        outer.addView(bodyScroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        outer.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Card entry animation
        outer.setAlpha(0f);
        outer.setScaleX(0.96f);
        outer.setScaleY(0.96f);
        outer.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(300)
                .setInterpolator(new DecelerateInterpolator()).start();
        return outer;
    }

    private static void populateSlidePoints(Context ctx, LinearLayout parent, JSONArray points) {
        if (points == null || points.length() == 0) return;
        int[] accents = new int[] { ACCENT_BLUE, ACCENT_EMERALD, ACCENT_AMBER, ACCENT_INDIGO };
        for (int i = 0; i < points.length() && i < 5; i++) {
            JSONObject p = points.optJSONObject(i);
            if (p == null) continue;
            String label = p.optString("label", "").trim();
            String detail = p.optString("detail", "").trim();
            if (label.isEmpty() && detail.isEmpty()) continue;

            LinearLayout card = new LinearLayout(ctx);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));
            card.setBackground(rounded(ctx, BG_ITEM, 0xFF28355E, 14));

            int c = accents[i % accents.length];
            View bar = new View(ctx);
            bar.setBackground(rounded(ctx, c, 0, 3));
            LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(dp(ctx, 4), dp(ctx, 28));
            barLp.rightMargin = dp(ctx, 10);
            card.addView(bar, barLp);

            LinearLayout col = new LinearLayout(ctx);
            col.setOrientation(LinearLayout.VERTICAL);
            if (!label.isEmpty()) {
                TextView ltv = new TextView(ctx);
                ltv.setText(label);
                ltv.setTextColor(c);
                ltv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                ltv.setTypeface(Typeface.DEFAULT_BOLD);
                col.addView(ltv);
            }
            if (!detail.isEmpty()) {
                TextView dtv = new TextView(ctx);
                dtv.setText(detail);
                dtv.setTextColor(TEXT_MAIN);
                dtv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
                dtv.setLineSpacing(dp(ctx, 2), 1f);
                col.addView(dtv);
            }
            card.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = (i == 0 ? dp(ctx, 6) : dp(ctx, 8));
            parent.addView(card, lp);

            animateSlideIn(card, 90L + i * 110L, dp(ctx, 18));
        }
    }

    private static void populateTimeline(Context ctx, LinearLayout parent, JSONArray steps) {
        if (steps == null || steps.length() == 0) return;
        for (int i = 0; i < steps.length() && i < 6; i++) {
            JSONObject st = steps.optJSONObject(i);
            if (st == null) continue;
            String title = st.optString("title", "").trim();
            String detail = st.optString("detail", "").trim();
            String state = st.optString("state", "todo").trim().toLowerCase(Locale.US);
            int nodeColor = "done".equals(state) ? ACCENT_EMERALD
                    : ("active".equals(state) ? ACCENT_AMBER : ACCENT_INDIGO);

            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.TOP);

            // Node + connector column
            LinearLayout rail = new LinearLayout(ctx);
            rail.setOrientation(LinearLayout.VERTICAL);
            rail.setGravity(Gravity.CENTER_HORIZONTAL);
            TextView dot = new TextView(ctx);
            dot.setText("done".equals(state) ? "✓" : String.valueOf(i + 1));
            dot.setTextColor(0xFF0B0F1E);
            dot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            dot.setTypeface(Typeface.DEFAULT_BOLD);
            dot.setGravity(Gravity.CENTER);
            dot.setBackground(rounded(ctx, nodeColor, 0, 12));
            rail.addView(dot, new LinearLayout.LayoutParams(dp(ctx, 22), dp(ctx, 22)));

            if (i < steps.length() - 1) {
                View line = new View(ctx);
                line.setBackgroundColor(0xFF33416E);
                LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(dp(ctx, 2), dp(ctx, 28));
                llp.topMargin = dp(ctx, 3);
                rail.addView(line, llp);
            }
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(dp(ctx, 26), ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.rightMargin = dp(ctx, 10);
            rlp.topMargin = dp(ctx, 6);
            row.addView(rail, rlp);

            LinearLayout box = new LinearLayout(ctx);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(ctx, 12), dp(ctx, 9), dp(ctx, 12), dp(ctx, 9));
            box.setBackground(rounded(ctx, BG_ITEM, "active".equals(state) ? ACCENT_AMBER : 0xFF28355E, 14));

            TextView tv = new TextView(ctx);
            tv.setText(title);
            tv.setTextColor(TEXT_MAIN);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            box.addView(tv);

            if (!detail.isEmpty()) {
                TextView dv = new TextView(ctx);
                dv.setText(detail);
                dv.setTextColor(TEXT_SUB);
                dv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                box.addView(dv);
            }
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            blp.bottomMargin = dp(ctx, 6);
            row.addView(box, blp);

            parent.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            animateSlideIn(row, 80L + i * 120L, dp(ctx, 14));
        }
    }

    private static void populateMetrics(Context ctx, LinearLayout parent, JSONArray items) {
        if (items == null || items.length() == 0) return;
        int[] colors = new int[] { ACCENT_CYAN, ACCENT_EMERALD, ACCENT_AMBER, ACCENT_INDIGO };
        for (int i = 0; i < items.length() && i < 5; i++) {
            JSONObject it = items.optJSONObject(i);
            if (it == null) continue;
            String label = it.optString("label", "").trim();
            String value = it.optString("value", "").trim();
            int pct = Math.max(8, Math.min(100, it.optInt("percent", 65)));
            int color = colors[i % colors.length];

            LinearLayout box = new LinearLayout(ctx);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));
            box.setBackground(rounded(ctx, BG_ITEM, 0xFF28355E, 14));

            LinearLayout top = new LinearLayout(ctx);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);
            TextView ltv = new TextView(ctx);
            ltv.setText(label);
            ltv.setTextColor(TEXT_MAIN);
            ltv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            top.addView(ltv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView vtv = new TextView(ctx);
            vtv.setText(value);
            vtv.setTextColor(color);
            vtv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
            vtv.setTypeface(Typeface.DEFAULT_BOLD);
            top.addView(vtv);
            box.addView(top);

            final View trackBg = new View(ctx);
            trackBg.setBackground(rounded(ctx, 0xFF0E1428, 0, 5));
            final View fillBar = new View(ctx);
            fillBar.setBackground(rounded(ctx, color, 0, 5));

            android.widget.FrameLayout barWrap = new android.widget.FrameLayout(ctx);
            barWrap.addView(trackBg, new android.widget.FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 8)));
            final android.widget.FrameLayout.LayoutParams flp =
                    new android.widget.FrameLayout.LayoutParams(0, dp(ctx, 8));
            barWrap.addView(fillBar, flp);

            LinearLayout.LayoutParams bwlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bwlp.topMargin = dp(ctx, 7);
            box.addView(barWrap, bwlp);

            final int targetPct = pct;
            final long delay = 140L + i * 110L;
            barWrap.post(new Runnable() {
                @Override
                public void run() {
                    final int maxW = barWrap.getWidth();
                    if (maxW <= 0) return;
                    ValueAnimator anim = ValueAnimator.ofInt(0, Math.round(maxW * (targetPct / 100f)));
                    anim.setDuration(680L);
                    anim.setStartDelay(delay);
                    anim.setInterpolator(new DecelerateInterpolator());
                    anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                        @Override
                        public void onAnimationUpdate(ValueAnimator va) {
                            flp.width = (Integer) va.getAnimatedValue();
                            fillBar.setLayoutParams(flp);
                        }
                    });
                    anim.start();
                }
            });

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = (i == 0 ? dp(ctx, 6) : dp(ctx, 8));
            parent.addView(box, lp);
            animateSlideIn(box, 80L + i * 90L, dp(ctx, 12));
        }
    }

    private static void populateCompare(Context ctx, LinearLayout parent, JSONObject json) {
        String leftT = json.optString("leftTitle", "方案 A").trim();
        String rightT = json.optString("rightTitle", "方案 B").trim();
        JSONArray rows = json.optJSONArray("rows");

        LinearLayout hdr = new LinearLayout(ctx);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        TextView lt = new TextView(ctx);
        lt.setText(leftT);
        lt.setTextColor(ACCENT_CYAN);
        lt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        lt.setTypeface(Typeface.DEFAULT_BOLD);
        lt.setGravity(Gravity.CENTER);
        lt.setPadding(dp(ctx, 8), dp(ctx, 7), dp(ctx, 8), dp(ctx, 7));
        lt.setBackground(rounded(ctx, 0xFF152A4A, 0xFF2F5E94, 10));
        LinearLayout.LayoutParams lLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lLp.rightMargin = dp(ctx, 6);
        hdr.addView(lt, lLp);

        TextView rt = new TextView(ctx);
        rt.setText(rightT);
        rt.setTextColor(ACCENT_EMERALD);
        rt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        rt.setTypeface(Typeface.DEFAULT_BOLD);
        rt.setGravity(Gravity.CENTER);
        rt.setPadding(dp(ctx, 8), dp(ctx, 7), dp(ctx, 8), dp(ctx, 7));
        rt.setBackground(rounded(ctx, 0xFF0E2F26, 0xFF10B981, 10));
        hdr.addView(rt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dp(ctx, 6);
        parent.addView(hdr, hlp);

        if (rows == null) return;
        for (int i = 0; i < rows.length() && i < 5; i++) {
            JSONObject r = rows.optJSONObject(i);
            if (r == null) continue;
            LinearLayout card = new LinearLayout(ctx);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 8));
            card.setBackground(rounded(ctx, BG_ITEM, 0xFF28355E, 12));

            String topic = r.optString("topic", "").trim();
            if (!topic.isEmpty()) {
                TextView ttv = new TextView(ctx);
                ttv.setText(topic);
                ttv.setTextColor(ACCENT_AMBER);
                ttv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
                ttv.setTypeface(Typeface.DEFAULT_BOLD);
                ttv.setGravity(Gravity.CENTER);
                card.addView(ttv);
            }

            LinearLayout cols = new LinearLayout(ctx);
            cols.setOrientation(LinearLayout.HORIZONTAL);
            TextView lv = new TextView(ctx);
            lv.setText(r.optString("left", ""));
            lv.setTextColor(TEXT_MAIN);
            lv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            LinearLayout.LayoutParams lvLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lvLp.rightMargin = dp(ctx, 8);
            cols.addView(lv, lvLp);

            TextView rv = new TextView(ctx);
            rv.setText(r.optString("right", ""));
            rv.setTextColor(TEXT_MAIN);
            rv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            cols.addView(rv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.topMargin = dp(ctx, 4);
            card.addView(cols, clp);

            LinearLayout.LayoutParams wrapLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            wrapLp.topMargin = dp(ctx, 7);
            parent.addView(card, wrapLp);
            animateSlideIn(card, 90L + i * 100L, dp(ctx, 14));
        }
    }

    private static void populateGraph(Context ctx, LinearLayout parent, JSONObject json) {
        String center = json.optString("center", "核心主题").trim();
        JSONArray nodes = json.optJSONArray("nodes");
        List<String> nodeLabels = new ArrayList<String>();
        if (nodes != null) {
            for (int i = 0; i < nodes.length() && i < 6; i++) {
                JSONObject n = nodes.optJSONObject(i);
                if (n == null) continue;
                String lbl = n.optString("label", "").trim();
                if (!lbl.isEmpty()) nodeLabels.add(lbl);
            }
        }
        KnowledgeStarGraphView gv = new KnowledgeStarGraphView(ctx, center, nodeLabels);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 210));
        lp.topMargin = dp(ctx, 6);
        parent.addView(gv, lp);

        if (nodes != null) {
            for (int i = 0; i < nodes.length() && i < 4; i++) {
                JSONObject n = nodes.optJSONObject(i);
                if (n == null) continue;
                String lbl = n.optString("label", "").trim();
                String detail = n.optString("detail", n.optString("relation", "")).trim();
                if (detail.isEmpty()) continue;
                TextView noteTv = new TextView(ctx);
                noteTv.setText("• " + lbl + "：" + detail);
                noteTv.setTextColor(TEXT_SUB);
                noteTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                nlp.topMargin = dp(ctx, 4);
                parent.addView(noteTv, nlp);
            }
        }
    }

    private static void populateFallbackText(Context ctx, LinearLayout parent, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text == null ? "" : text);
        tv.setTextColor(TEXT_MAIN);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        tv.setLineSpacing(dp(ctx, 4), 1f);
        parent.addView(tv);
    }

    private static void animateSlideIn(View v, long delayMs, float offsetY) {
        v.setAlpha(0f);
        v.setTranslationY(offsetY);
        v.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(delayMs)
                .setDuration(320L)
                .setInterpolator(new OvershootInterpolator(1.05f))
                .start();
    }

    private static GradientDrawable rounded(Context ctx, int fill, int stroke, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(ctx, radiusDp));
        if (stroke != 0) d.setStroke(dp(ctx, 1), stroke);
        return d;
    }

    private static int dp(Context ctx, int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, ctx.getResources().getDisplayMetrics()));
    }

    /**
     * Animated Canvas star-graph displaying central topic & connected knowledge nodes.
     */
    private static final class KnowledgeStarGraphView extends View {
        private final String center;
        private final List<String> nodes;
        private final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint nodePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint corePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float progress = 0f;
        private ValueAnimator anim;

        KnowledgeStarGraphView(Context ctx, String center, List<String> nodes) {
            super(ctx);
            this.center = center == null ? "" : center;
            this.nodes = nodes == null ? new ArrayList<String>() : nodes;
            edgePaint.setStyle(Paint.Style.STROKE);
            edgePaint.setStrokeWidth(3f);
            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setColor(TEXT_MAIN);
            textPaint.setTypeface(Typeface.DEFAULT_BOLD);
            textPaint.setTextSize(TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP, 11.5f, ctx.getResources().getDisplayMetrics()));
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(750L);
            anim.setInterpolator(new DecelerateInterpolator());
            anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override
                public void onAnimationUpdate(ValueAnimator va) {
                    progress = (Float) va.getAnimatedValue();
                    invalidate();
                }
            });
            anim.start();
        }

        @Override
        protected void onDetachedFromWindow() {
            if (anim != null) anim.cancel();
            super.onDetachedFromWindow();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            float orbit = Math.min(cx, cy) * 0.68f * progress;
            int count = nodes.size();
            int[] palette = new int[] { ACCENT_CYAN, ACCENT_EMERALD, ACCENT_AMBER, ACCENT_INDIGO, ACCENT_BLUE };

            for (int i = 0; i < count; i++) {
                double angle = (2.0 * Math.PI * i / Math.max(1, count)) - Math.PI / 2.0;
                float nx = cx + (float) Math.cos(angle) * orbit;
                float ny = cy + (float) Math.sin(angle) * orbit;
                int c = palette[i % palette.length];
                edgePaint.setColor((0x88 << 24) | (c & 0x00FFFFFF));
                canvas.drawLine(cx, cy, nx, ny, edgePaint);

                nodePaint.setColor(0xFF1A2548);
                canvas.drawCircle(nx, ny, 38f * progress, nodePaint);
                edgePaint.setColor(c);
                canvas.drawCircle(nx, ny, 38f * progress, edgePaint);

                String lbl = nodes.get(i);
                if (lbl.length() > 6) lbl = lbl.substring(0, 6);
                Paint.FontMetrics fm = textPaint.getFontMetrics();
                canvas.drawText(lbl, nx, ny - (fm.ascent + fm.descent) * 0.5f, textPaint);
            }

            corePaint.setColor(0xFF4F46E5);
            canvas.drawCircle(cx, cy, 46f, corePaint);
            edgePaint.setColor(ACCENT_CYAN);
            canvas.drawCircle(cx, cy, 46f, edgePaint);
            String cLbl = center.length() > 6 ? center.substring(0, 6) : center;
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            canvas.drawText(cLbl, cx, cy - (fm.ascent + fm.descent) * 0.5f, textPaint);
        }
    }
}
