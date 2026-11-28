package local.weixindigest;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

final class UiStyle {
    static final int BG_PAGE = 0xFFFAF8F4;
    static final int BG_CARD = 0xFFFFFFFF;
    static final int BG_SUBTLE = 0xFFF3F0E8;
    static final int BG_INPUT = 0xFFFAF8F4;
    static final int BORDER = 0xFFE5E0D5;
    static final int HAIRLINE = 0xFFEDE8DF;

    static final int PRIMARY = 0xFF3B4FE4;
    static final int PRIMARY_SOFT = 0xFFEEF0FD;
    static final int PRIMARY_BORDER = 0xFFD2D8FA;
    static final int PRIMARY_TEXT = 0xFF2B3CC7;
    static final int PRIMARY_RIPPLE = 0x1A3B4FE4;

    static final int TEXT_PRIMARY = 0xFF1E2028;
    static final int TEXT_SECONDARY = 0xFF5C5F6E;
    static final int TEXT_MUTED = 0xFF8B8E9B;

    static final int OK_BG = 0xFFECF8F1;
    static final int OK_BORDER = 0xFFC5EAD4;
    static final int OK_TEXT = 0xFF1A7847;
    static final int WARN_BG = 0xFFFEF7E8;
    static final int WARN_BORDER = 0xFFF4DDB0;
    static final int WARN_TEXT = 0xFF9C5908;
    static final int ERR_BG = 0xFFFDF0F1;
    static final int ERR_BORDER = 0xFFF5C7CB;
    static final int ERR_TEXT = 0xFFB4232C;

    static final int ACCENT_MSG = 0xFF3B4FE4;
    static final int ACCENT_MSG_BG = 0xFFEEF0FD;
    static final int ACCENT_PHOTO = 0xFFB86318;
    static final int ACCENT_PHOTO_BG = 0xFFFEF4E8;
    static final int ACCENT_MEAL = 0xFF1A7F54;
    static final int ACCENT_MEAL_BG = 0xFFECF8F2;
    static final int ACCENT_TODO = 0xFF6344E5;
    static final int ACCENT_TODO_BG = 0xFFF3EEFF;
    static final int ACCENT_HEALTH = 0xFFBE3455;
    static final int ACCENT_HEALTH_BG = 0xFFFFF1F4;
    static final int ACCENT_VITAL = 0xFF0E7490;
    static final int ACCENT_VITAL_BG = 0xFFECFAFD;

    private UiStyle() {}

    static int dp(Context ctx, int value) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, value, ctx.getResources().getDisplayMetrics()));
    }

    static Drawable rounded(Context ctx, int fillColor, int strokeColor, int strokeDp, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(dp(ctx, radiusDp));
        if (strokeDp > 0 && strokeColor != 0) {
            d.setStroke(dp(ctx, strokeDp), strokeColor);
        }
        return d;
    }

    static Drawable rippleRounded(
            Context ctx, int fillColor, int strokeColor, int strokeDp, int radiusDp, int rippleColor) {
        Drawable base = rounded(ctx, fillColor, strokeColor, strokeDp, radiusDp);
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(0xFFFFFFFF);
        mask.setCornerRadius(dp(ctx, radiusDp));
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), base, mask);
    }

    static LinearLayout createCard(Context ctx) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(ctx, BG_CARD, BORDER, 1, 18));
        int p = dp(ctx, 16);
        card.setPadding(p, p, p, p);
        card.setElevation(0f);
        return card;
    }

    static TextView createCardTitle(Context ctx, String title) {
        TextView tv = new TextView(ctx);
        tv.setText(title);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(TEXT_PRIMARY);
        return tv;
    }

    static TextView createSubtleText(Context ctx, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setTextColor(TEXT_SECONDARY);
        tv.setLineSpacing(dp(ctx, 2), 1f);
        return tv;
    }

    static TextView createSectionCaption(Context ctx, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(TEXT_MUTED);
        return tv;
    }

    static Button createPrimaryButton(Context ctx, String label) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setAllCaps(false);
        b.setMaxLines(1);
        b.setEllipsize(TextUtils.TruncateAt.END);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(0xFFFFFFFF);
        b.setBackground(rippleRounded(ctx, PRIMARY, 0, 0, 13, 0x2EFFFFFF));
        b.setStateListAnimator(null);
        b.setMinHeight(dp(ctx, 46));
        b.setMinimumHeight(dp(ctx, 46));
        b.setPadding(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 10));
        return b;
    }

    static Button createTonalButton(Context ctx, String label) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setAllCaps(false);
        b.setMaxLines(1);
        b.setEllipsize(TextUtils.TruncateAt.END);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(PRIMARY_TEXT);
        b.setBackground(rippleRounded(ctx, PRIMARY_SOFT, 0, 0, 13, PRIMARY_RIPPLE));
        b.setStateListAnimator(null);
        b.setMinHeight(dp(ctx, 44));
        b.setMinimumHeight(dp(ctx, 44));
        b.setPadding(dp(ctx, 12), dp(ctx, 9), dp(ctx, 12), dp(ctx, 9));
        return b;
    }

    static Button createSecondaryButton(Context ctx, String label) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setAllCaps(false);
        b.setMaxLines(1);
        b.setEllipsize(TextUtils.TruncateAt.END);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(TEXT_PRIMARY);
        b.setBackground(rippleRounded(ctx, BG_CARD, BORDER, 1, 13, PRIMARY_RIPPLE));
        b.setStateListAnimator(null);
        b.setMinHeight(dp(ctx, 44));
        b.setMinimumHeight(dp(ctx, 44));
        b.setPadding(dp(ctx, 12), dp(ctx, 9), dp(ctx, 12), dp(ctx, 9));
        return b;
    }

    static Button createChipButton(Context ctx, String label) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setAllCaps(false);
        b.setMaxLines(1);
        b.setEllipsize(TextUtils.TruncateAt.END);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(TEXT_SECONDARY);
        b.setBackground(rippleRounded(ctx, BG_SUBTLE, 0, 0, 16, PRIMARY_RIPPLE));
        b.setStateListAnimator(null);
        b.setMinHeight(dp(ctx, 30));
        b.setMinimumHeight(dp(ctx, 30));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(ctx, 11), dp(ctx, 4), dp(ctx, 11), dp(ctx, 4));
        return b;
    }

    static TextView createPillBadge(Context ctx, String text, int bgColor, int textColor) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setTextColor(textColor);
        tv.setBackground(rounded(ctx, bgColor, 0, 0, 20));
        tv.setPadding(dp(ctx, 10), dp(ctx, 4), dp(ctx, 10), dp(ctx, 4));
        tv.setMaxLines(1);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        return tv;
    }

    static LinearLayout createEmptyState(Context ctx, String title, String hint) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setBackground(rounded(ctx, BG_SUBTLE, 0, 0, 12));
        int p = dp(ctx, 16);
        box.setPadding(p, p, p, p);

        TextView titleTv = new TextView(ctx);
        titleTv.setText(title);
        titleTv.setGravity(Gravity.CENTER);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        titleTv.setTextColor(TEXT_SECONDARY);
        box.addView(titleTv);

        if (hint != null && !hint.trim().isEmpty()) {
            TextView hintTv = new TextView(ctx);
            hintTv.setText(hint);
            hintTv.setGravity(Gravity.CENTER);
            hintTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            hintTv.setTextColor(TEXT_MUTED);
            hintTv.setLineSpacing(dp(ctx, 2), 1f);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            hlp.setMargins(0, dp(ctx, 4), 0, 0);
            box.addView(hintTv, hlp);
        }
        return box;
    }

    static View createHairline(Context ctx, int topDp, int bottomDp) {
        View v = new View(ctx);
        v.setBackgroundColor(HAIRLINE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 1));
        lp.setMargins(0, dp(ctx, topDp), 0, dp(ctx, bottomDp));
        v.setLayoutParams(lp);
        return v;
    }

    static EditText addLabeledInput(
            Context ctx, LinearLayout parent, String label, String hint, int inputType) {
        TextView lbl = new TextView(ctx);
        lbl.setText(label);
        lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        lbl.setTypeface(Typeface.DEFAULT_BOLD);
        lbl.setTextColor(TEXT_SECONDARY);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        llp.setMargins(0, dp(ctx, 10), 0, dp(ctx, 4));
        parent.addView(lbl, llp);

        EditText et = new EditText(ctx);
        et.setHint(hint);
        et.setInputType(inputType);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        et.setTextColor(TEXT_PRIMARY);
        et.setHintTextColor(TEXT_MUTED);
        et.setBackground(rounded(ctx, BG_INPUT, BORDER, 1, 11));
        et.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10));
        et.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        parent.addView(et, elp);
        return et;
    }

    static LinearLayout.LayoutParams cardParams(Context ctx) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 0, dp(ctx, 12));
        return lp;
    }

    static EditText createStyledInput(Context ctx, String hint) {
        EditText et = new EditText(ctx);
        et.setHint(hint);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        et.setTextColor(TEXT_PRIMARY);
        et.setHintTextColor(TEXT_MUTED);
        et.setBackground(rounded(ctx, BG_INPUT, BORDER, 1, 12));
        et.setPadding(dp(ctx, 14), dp(ctx, 11), dp(ctx, 14), dp(ctx, 11));
        return et;
    }

    static LinearLayout createDialogCard(Context ctx, String titleText, String badgeText) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(ctx, BG_CARD, BORDER, 1, 20));
        card.setPadding(dp(ctx, 20), dp(ctx, 18), dp(ctx, 20), dp(ctx, 18));

        LinearLayout header = new LinearLayout(ctx);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(ctx);
        title.setText(titleText);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17.5f);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(TEXT_PRIMARY);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        if (badgeText != null && !badgeText.isEmpty()) {
            TextView badge = new TextView(ctx);
            badge.setText(badgeText);
            badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            badge.setTextColor(PRIMARY_TEXT);
            badge.setBackground(rounded(ctx, PRIMARY_SOFT, PRIMARY_BORDER, 1, 10));
            badge.setPadding(dp(ctx, 8), dp(ctx, 3), dp(ctx, 8), dp(ctx, 3));
            header.addView(badge);
        }
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.setMargins(0, 0, 0, dp(ctx, 14));
        card.addView(header, hlp);
        return card;
    }

    static android.app.AlertDialog showCardDialog(Context ctx, View cardView) {
        android.app.AlertDialog dlg = new android.app.AlertDialog.Builder(ctx)
                .setView(cardView)
                .create();
        if (dlg.getWindow() != null) {
            dlg.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
        }
        dlg.show();
        return dlg;
    }
}
