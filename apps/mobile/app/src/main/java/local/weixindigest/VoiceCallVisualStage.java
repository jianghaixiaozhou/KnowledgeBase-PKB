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
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Warm editorial Keynote-style visual presentation builder for ArkMind voice calls.
 * Matches ArkMind's tactile papercraft design system (#FAF8F4 canvas, #FFFFFF cards,
 * warm stone borders, refined indigo/sage/amber accents) with gentle, high-craft motion.
 */
final class VoiceCallVisualStage {

    private static final int BG_CARD = 0xFFFFFFFF;
    private static final int BG_ITEM = 0xFFFAF8F4;
    private static final int BORDER = 0xFFE6E0D4;
    private static final int BORDER_SOFT = 0xFFEDE8DF;
    private static final int TEXT_MAIN = 0xFF1E2028;
    private static final int TEXT_SUB = 0xFF5C5F6E;
    private static final int TEXT_MUTED = 0xFF8B8E9B;

    private static final int ACCENT_INDIGO = 0xFF3B4FE4;
    private static final int ACCENT_INDIGO_BG = 0xFFEEF0FD;
    private static final int ACCENT_EMERALD = 0xFF1A7F54;
    private static final int ACCENT_EMERALD_BG = 0xFFECF8F2;
    private static final int ACCENT_AMBER = 0xFFB86318;
    private static final int ACCENT_AMBER_BG = 0xFFFEF6E9;
    private static final int ACCENT_CYAN = 0xFF0E7490;
    private static final int ACCENT_CYAN_BG = 0xFFECFAFD;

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
            if ("graph".equals(type)) return "知识关联";
            if ("compare".equals(type)) return "对比视图";
            return "要点卡片";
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
        outer.setPadding(dp(ctx, 18), dp(ctx, 16), dp(ctx, 18), dp(ctx, 14));
        outer.setBackground(rounded(ctx, BG_CARD, BORDER, 22));
        outer.setElevation(dp(ctx, 2));

        // Top header bar: soft pastel type pill + page counter
        LinearLayout hdr = new LinearLayout(ctx);
        hdr.setOrientation(LinearLayout.HORIZONTAL);
        hdr.setGravity(Gravity.CENTER_VERTICAL);

        TextView typePill = new TextView(ctx);
        String typeLabel = spec != null ? spec.displayTypeLabel() : "要点卡片";
        typePill.setText(typeLabel);
        typePill.setTextColor(ACCENT_INDIGO);
        typePill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        typePill.setTypeface(Typeface.DEFAULT_BOLD);
        typePill.setPadding(dp(ctx, 10), dp(ctx, 4), dp(ctx, 10), dp(ctx, 4));
        typePill.setBackground(rounded(ctx, ACCENT_INDIGO_BG, 0, 10));
        hdr.addView(typePill);

        View sp = new View(ctx);
        hdr.addView(sp, new LinearLayout.LayoutParams(0, dp(ctx, 1), 1f));

        TextView qTag = new TextView(ctx);
        qTag.setText((pageIndex + 1) + " / " + Math.max(1, totalPages));
        qTag.setTextColor(TEXT_MUTED);
        qTag.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        hdr.addView(qTag);

        outer.addView(hdr);

        // Slide Title
        if (spec != null && !spec.title.isEmpty()) {
            TextView titleTv = new TextView(ctx);
            titleTv.setText(spec.title);
            titleTv.setTextColor(TEXT_MAIN);
            titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f);
            titleTv.setTypeface(Typeface.DEFAULT_BOLD);
            titleTv.setLineSpacing(dp(ctx, 3), 1f);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.topMargin = dp(ctx, 10);
            outer.addView(titleTv, tlp);
        }

        if (spec != null && !spec.subtitle.isEmpty()) {
            TextView subTv = new TextView(ctx);
            subTv.setText(spec.subtitle);
            subTv.setTextColor(TEXT_SUB);
            subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.topMargin = dp(ctx, 3);
            outer.addView(subTv, slp);
        }

        // Scrollable visual content
        ScrollView bodyScroll = new ScrollView(ctx);
        bodyScroll.setVerticalScrollBarEnabled(false);
        LinearLayout body = new LinearLayout(ctx);
        body.setOrientation(LinearLayout.VERTICAL);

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
            abLp.topMargin = dp(ctx, 12);
            for (int i = 0; i < turn.actionBadges.size(); i++) {
                TextView badge = new TextView(ctx);
                badge.setText(turn.actionBadges.get(i));
                badge.setTextColor(ACCENT_EMERALD);
                badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                badge.setTypeface(Typeface.DEFAULT_BOLD);
                badge.setPadding(dp(ctx, 12), dp(ctx, 8), dp(ctx, 12), dp(ctx, 8));
                badge.setBackground(rounded(ctx, ACCENT_EMERALD_BG, 0xFFC5EAD4, 12));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                if (i < turn.actionBadges.size() - 1) lp.bottomMargin = dp(ctx, 6);
                actBox.addView(badge, lp);
                animateFadeUp(badge, 180L + i * 70L, dp(ctx, 8));
            }
            body.addView(actBox, abLp);
        }

        // Matched knowledge files strip
        if (turn.refTitles != null && !turn.refTitles.isEmpty()) {
            StringBuilder refSb = new StringBuilder("参考知识：");
            for (int i = 0; i < turn.refTitles.size(); i++) {
                if (i > 0) refSb.append(" · ");
                refSb.append(turn.refTitles.get(i));
            }
            TextView refsTv = new TextView(ctx);
            refsTv.setText(refSb.toString());
            refsTv.setTextColor(TEXT_MUTED);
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
        transcriptDrawer.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));
        transcriptDrawer.setBackground(rounded(ctx, BG_ITEM, BORDER_SOFT, 12));

        final TextView toggleBtn = new TextView(ctx);
        toggleBtn.setText("查看原文字幕 ▾");
        toggleBtn.setTextColor(TEXT_MUTED);
        toggleBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        toggleBtn.setGravity(Gravity.CENTER);
        toggleBtn.setPadding(dp(ctx, 10), dp(ctx, 7), dp(ctx, 10), dp(ctx, 6));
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
        LinearLayout.LayoutParams bsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        bsLp.topMargin = dp(ctx, 10);
        outer.addView(bodyScroll, bsLp);

        outer.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Subtle, refined card fade-in
        outer.setAlpha(0f);
        outer.setTranslationY(dp(ctx, 10));
        outer.animate().alpha(1f).translationY(0f).setDuration(260L)
                .setInterpolator(new DecelerateInterpolator()).start();
        return outer;
    }

    private static void populateSlidePoints(Context ctx, LinearLayout parent, JSONArray points) {
        if (points == null || points.length() == 0) return;
        int[] accents = new int[] { ACCENT_INDIGO, ACCENT_EMERALD, ACCENT_AMBER, ACCENT_CYAN };
        for (int i = 0; i < points.length() && i < 5; i++) {
            JSONObject p = points.optJSONObject(i);
            if (p == null) continue;
            String label = p.optString("label", "").trim();
            String detail = p.optString("detail", "").trim();
            if (label.isEmpty() && detail.isEmpty()) continue;

            LinearLayout card = new LinearLayout(ctx);
            card.setOrientation(LinearLayout.HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(dp(ctx, 12), dp(ctx, 11), dp(ctx, 12), dp(ctx, 11));
            card.setBackground(rounded(ctx, BG_ITEM, BORDER_SOFT, 14));

            int c = accents[i % accents.length];
            View bar = new View(ctx);
            bar.setBackground(rounded(ctx, c, 0, 3));
            LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(dp(ctx, 3), dp(ctx, 26));
            barLp.rightMargin = dp(ctx, 11);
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
                dtv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
                dtv.setLineSpacing(dp(ctx, 2), 1f);
                col.addView(dtv);
            }
            card.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = (i == 0 ? dp(ctx, 4) : dp(ctx, 8));
            parent.addView(card, lp);

            animateFadeUp(card, 70L + i * 85L, dp(ctx, 10));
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

            LinearLayout rail = new LinearLayout(ctx);
            rail.setOrientation(LinearLayout.VERTICAL);
            rail.setGravity(Gravity.CENTER_HORIZONTAL);
            TextView dot = new TextView(ctx);
            dot.setText("done".equals(state) ? "✓" : String.valueOf(i + 1));
            dot.setTextColor(0xFFFFFFFF);
            dot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            dot.setTypeface(Typeface.DEFAULT_BOLD);
            dot.setGravity(Gravity.CENTER);
            dot.setBackground(rounded(ctx, nodeColor, 0, 12));
            rail.addView(dot, new LinearLayout.LayoutParams(dp(ctx, 22), dp(ctx, 22)));

            if (i < steps.length() - 1) {
                View line = new View(ctx);
                line.setBackgroundColor(BORDER);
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
            box.setBackground(rounded(ctx, BG_ITEM, "active".equals(state) ? 0xFFF4DDB0 : BORDER_SOFT, 14));

            TextView tv = new TextView(ctx);
            tv.setText(title);
            tv.setTextColor(TEXT_MAIN);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            tv.setTypeface(Typeface.DEFAULT_BOLD);
            box.addView(tv);

            if (!detail.isEmpty()) {
                TextView dv = new TextView(ctx);
                dv.setText(detail);
                dv.setTextColor(TEXT_SUB);
                dv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
                box.addView(dv);
            }
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            blp.bottomMargin = dp(ctx, 6);
            row.addView(box, blp);

            parent.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            animateFadeUp(row, 60L + i * 90L, dp(ctx, 10));
        }
    }

    private static void populateMetrics(Context ctx, LinearLayout parent, JSONArray items) {
        if (items == null || items.length() == 0) return;
        int[] colors = new int[] { ACCENT_INDIGO, ACCENT_EMERALD, ACCENT_AMBER, ACCENT_CYAN };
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
            box.setBackground(rounded(ctx, BG_ITEM, BORDER_SOFT, 14));

            LinearLayout top = new LinearLayout(ctx);
            top.setOrientation(LinearLayout.HORIZONTAL);
            top.setGravity(Gravity.CENTER_VERTICAL);
            TextView ltv = new TextView(ctx);
            ltv.setText(label);
            ltv.setTextColor(TEXT_MAIN);
            ltv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            top.addView(ltv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView vtv = new TextView(ctx);
            vtv.setText(value);
            vtv.setTextColor(color);
            vtv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
            vtv.setTypeface(Typeface.DEFAULT_BOLD);
            top.addView(vtv);
            box.addView(top);

            final View trackBg = new View(ctx);
            trackBg.setBackground(rounded(ctx, 0xFFEAE5DA, 0, 5));
            final View fillBar = new View(ctx);
            fillBar.setBackground(rounded(ctx, color, 0, 5));

            FrameLayout barWrap = new FrameLayout(ctx);
            barWrap.addView(trackBg, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 8)));
            final FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(0, dp(ctx, 8));
            barWrap.addView(fillBar, flp);

            LinearLayout.LayoutParams bwlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            bwlp.topMargin = dp(ctx, 8);
            box.addView(barWrap, bwlp);

            final int targetPct = pct;
            final long delay = 120L + i * 90L;
            barWrap.post(new Runnable() {
                @Override
                public void run() {
                    final int maxW = barWrap.getWidth();
                    if (maxW <= 0) return;
                    ValueAnimator anim = ValueAnimator.ofInt(0, Math.round(maxW * (targetPct / 100f)));
                    anim.setDuration(620L);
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
            lp.topMargin = (i == 0 ? dp(ctx, 4) : dp(ctx, 8));
            parent.addView(box, lp);
            animateFadeUp(box, 60L + i * 75L, dp(ctx, 8));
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
        lt.setTextColor(ACCENT_INDIGO);
        lt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        lt.setTypeface(Typeface.DEFAULT_BOLD);
        lt.setGravity(Gravity.CENTER);
        lt.setPadding(dp(ctx, 8), dp(ctx, 7), dp(ctx, 8), dp(ctx, 7));
        lt.setBackground(rounded(ctx, ACCENT_INDIGO_BG, 0, 10));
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
        rt.setBackground(rounded(ctx, ACCENT_EMERALD_BG, 0, 10));
        hdr.addView(rt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dp(ctx, 4);
        parent.addView(hdr, hlp);

        if (rows == null) return;
        for (int i = 0; i < rows.length() && i < 5; i++) {
            JSONObject r = rows.optJSONObject(i);
            if (r == null) continue;
            LinearLayout card = new LinearLayout(ctx);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(ctx, 11), dp(ctx, 9), dp(ctx, 11), dp(ctx, 9));
            card.setBackground(rounded(ctx, BG_ITEM, BORDER_SOFT, 12));

            String topic = r.optString("topic", "").trim();
            if (!topic.isEmpty()) {
                TextView ttv = new TextView(ctx);
                ttv.setText(topic);
                ttv.setTextColor(TEXT_MUTED);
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
            lv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            LinearLayout.LayoutParams lvLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lvLp.rightMargin = dp(ctx, 8);
            cols.addView(lv, lvLp);

            TextView rv = new TextView(ctx);
            rv.setText(r.optString("right", ""));
            rv.setTextColor(TEXT_MAIN);
            rv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            cols.addView(rv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.topMargin = dp(ctx, 4);
            card.addView(cols, clp);

            LinearLayout.LayoutParams wrapLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            wrapLp.topMargin = dp(ctx, 7);
            parent.addView(card, wrapLp);
            animateFadeUp(card, 70L + i * 80L, dp(ctx, 10));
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
                ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 200));
        lp.topMargin = dp(ctx, 4);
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
                noteTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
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
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        tv.setLineSpacing(dp(ctx, 4), 1f);
        parent.addView(tv);
    }

    private static void animateFadeUp(View v, long delayMs, float offsetY) {
        v.setAlpha(0f);
        v.setTranslationY(offsetY);
        v.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(delayMs)
                .setDuration(260L)
                .setInterpolator(new DecelerateInterpolator())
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
     * Clean warm-paper Canvas graph displaying central topic & connected knowledge nodes.
     */
    private static final class KnowledgeStarGraphView extends View {
        private final String center;
        private final List<String> nodes;
        private final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint nodeFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint coreFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint coreTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float progress = 0f;
        private ValueAnimator anim;

        KnowledgeStarGraphView(Context ctx, String center, List<String> nodes) {
            super(ctx);
            this.center = center == null ? "" : center;
            this.nodes = nodes == null ? new ArrayList<String>() : nodes;
            edgePaint.setStyle(Paint.Style.STROKE);
            edgePaint.setStrokeWidth(2.6f);

            textPaint.setTextAlign(Paint.Align.CENTER);
            textPaint.setColor(TEXT_MAIN);
            textPaint.setTypeface(Typeface.DEFAULT_BOLD);
            textPaint.setTextSize(TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP, 11f, ctx.getResources().getDisplayMetrics()));

            coreTextPaint.setTextAlign(Paint.Align.CENTER);
            coreTextPaint.setColor(0xFFFFFFFF);
            coreTextPaint.setTypeface(Typeface.DEFAULT_BOLD);
            coreTextPaint.setTextSize(TypedValue.applyDimension(
                    TypedValue.COMPLEX_UNIT_SP, 12f, ctx.getResources().getDisplayMetrics()));
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setDuration(680L);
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
            int[] strokes = new int[] { ACCENT_INDIGO, ACCENT_EMERALD, ACCENT_AMBER, ACCENT_CYAN };
            int[] fills = new int[] { ACCENT_INDIGO_BG, ACCENT_EMERALD_BG, ACCENT_AMBER_BG, ACCENT_CYAN_BG };

            for (int i = 0; i < count; i++) {
                double angle = (2.0 * Math.PI * i / Math.max(1, count)) - Math.PI / 2.0;
                float nx = cx + (float) Math.cos(angle) * orbit;
                float ny = cy + (float) Math.sin(angle) * orbit;
                int c = strokes[i % strokes.length];
                edgePaint.setColor((0x55 << 24) | (c & 0x00FFFFFF));
                canvas.drawLine(cx, cy, nx, ny, edgePaint);

                nodeFillPaint.setColor(fills[i % fills.length]);
                canvas.drawCircle(nx, ny, 38f * progress, nodeFillPaint);
                edgePaint.setColor(c);
                canvas.drawCircle(nx, ny, 38f * progress, edgePaint);

                String lbl = nodes.get(i);
                if (lbl.length() > 6) lbl = lbl.substring(0, 6);
                Paint.FontMetrics fm = textPaint.getFontMetrics();
                canvas.drawText(lbl, nx, ny - (fm.ascent + fm.descent) * 0.5f, textPaint);
            }

            coreFillPaint.setColor(ACCENT_INDIGO);
            canvas.drawCircle(cx, cy, 46f, coreFillPaint);
            String cLbl = center.length() > 6 ? center.substring(0, 6) : center;
            Paint.FontMetrics fm = coreTextPaint.getFontMetrics();
            canvas.drawText(cLbl, cx, cy - (fm.ascent + fm.descent) * 0.5f, coreTextPaint);
        }
    }
}
