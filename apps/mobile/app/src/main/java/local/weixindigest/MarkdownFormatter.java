package local.weixindigest;

import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.BackgroundColorSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Lightweight native Android Markdown-to-Spannable renderer for daily digests,
 * desktop governance briefs, and AI answers. Strips raw #, ##, **, --- syntax
 * and supports warm-amber search keyword highlighting.
 */
final class MarkdownFormatter {
    private static final int HIGHLIGHT_BG = 0xFFFFF0B3;
    private static final int HIGHLIGHT_FG = 0xFF1E2028;
    private static final int CODE_BG = 0xFFF0EDE6;
    private static final Pattern LINK_PATTERN = Pattern.compile("\\[([^\\]]+)\\]\\(([^)]+)\\)");

    private MarkdownFormatter() {}

    static CharSequence highlightText(String text, String queryStr) {
        if (text == null) return "";
        if (queryStr == null || queryStr.trim().isEmpty()) return text;
        SearchScorer.Query q = SearchScorer.parse(queryStr);
        SpannableStringBuilder ssb = new SpannableStringBuilder(text);
        applyHighlights(ssb, q);
        return ssb;
    }

    static CharSequence renderMarkdown(String rawMd, boolean collapsed, int maxPreviewLines, String highlightQuery) {
        if (rawMd == null || rawMd.trim().isEmpty()) return "";
        String[] rawLines = rawMd.split("\\r?\\n");
        List<String> cleanLines = new ArrayList<String>();
        for (String ln : rawLines) {
            String t = ln.trim();
            if (t.isEmpty()) continue;
            // Skip raw markdown horizontal rules
            if (t.matches("^[-*_]{3,}$")) continue;
            cleanLines.add(t);
        }

        // In collapsed mode, skip redundant top-level date-only H1 boilerplate if real lines follow
        int startIdx = 0;
        if (collapsed && cleanLines.size() > 2 && cleanLines.get(0).startsWith("# ")) {
            startIdx = 1;
        }

        SpannableStringBuilder out = new SpannableStringBuilder();
        int rendered = 0;
        int totalRemaining = Math.max(0, cleanLines.size() - startIdx);
        boolean truncated = false;

        for (int i = startIdx; i < cleanLines.size(); i++) {
            if (collapsed && maxPreviewLines > 0 && rendered >= maxPreviewLines) {
                truncated = true;
                break;
            }
            String line = cleanLines.get(i);
            if (rendered > 0) {
                // Extra breathing room before section headings
                if (line.startsWith("## ") || line.startsWith("### ") || line.startsWith("# ")) {
                    out.append("\n\n");
                } else {
                    out.append("\n");
                }
            }
            appendFormattedLine(out, line);
            rendered++;
        }

        if (truncated) {
            int hidden = totalRemaining - rendered;
            if (hidden > 0) {
                int s = out.length();
                out.append("\n… 还有 ").append(String.valueOf(hidden)).append(" 条内容，点击展开全文");
                out.setSpan(new ForegroundColorSpan(UiStyle.TEXT_MUTED), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new RelativeSizeSpan(0.90f), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }

        if (highlightQuery != null && !highlightQuery.trim().isEmpty()) {
            applyHighlights(out, SearchScorer.parse(highlightQuery));
        }
        return out;
    }

    /**
     * Renders only the matching lines from a markdown document with clean formatting & highlights.
     */
    static CharSequence renderSearchMatches(String rawMd, SearchScorer.Query q, int maxHits, int[] outHitCount) {
        if (rawMd == null || rawMd.trim().isEmpty() || q == null || q.isEmpty()) {
            if (outHitCount != null && outHitCount.length > 0) outHitCount[0] = 0;
            return "";
        }
        String[] rawLines = rawMd.split("\\r?\\n");
        SpannableStringBuilder out = new SpannableStringBuilder();
        int hits = 0;
        for (String ln : rawLines) {
            String t = ln.trim();
            if (t.isEmpty() || t.matches("^[-*_]{3,}$")) continue;
            if (SearchScorer.score(q, "", "", t) > 0) {
                hits++;
                if (hits <= maxHits) {
                    if (hits > 1) out.append("\n");
                    appendFormattedLine(out, t);
                }
            }
        }
        if (outHitCount != null && outHitCount.length > 0) outHitCount[0] = hits;
        if (hits > maxHits) {
            int s = out.length();
            out.append("\n… 共命中 ").append(String.valueOf(hits)).append(" 处");
            out.setSpan(new ForegroundColorSpan(UiStyle.TEXT_MUTED), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            out.setSpan(new RelativeSizeSpan(0.90f), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        applyHighlights(out, q);
        return out;
    }

    private static void appendFormattedLine(SpannableStringBuilder out, String line) {
        int lineStart = out.length();
        if (line.startsWith("# ")) {
            String text = stripInlineSyntax(line.substring(2).trim());
            out.append(text);
            out.setSpan(new StyleSpan(Typeface.BOLD), lineStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            out.setSpan(new RelativeSizeSpan(1.10f), lineStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            out.setSpan(new ForegroundColorSpan(UiStyle.TEXT_PRIMARY), lineStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        } else if (line.startsWith("## ")) {
            String text = stripInlineSyntax(line.substring(3).trim());
            out.append(text);
            out.setSpan(new StyleSpan(Typeface.BOLD), lineStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            out.setSpan(new RelativeSizeSpan(1.06f), lineStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            out.setSpan(new ForegroundColorSpan(UiStyle.PRIMARY_TEXT), lineStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        } else if (line.startsWith("### ") || line.startsWith("#### ")) {
            String text = stripInlineSyntax(line.replaceFirst("^#{3,4}\\s+", "").trim());
            out.append(text);
            out.setSpan(new StyleSpan(Typeface.BOLD), lineStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            out.setSpan(new ForegroundColorSpan(UiStyle.TEXT_PRIMARY), lineStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        } else if (line.startsWith("> ")) {
            String text = line.substring(2).trim();
            out.append("▎ ");
            out.setSpan(new ForegroundColorSpan(UiStyle.PRIMARY_BORDER), lineStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            int bodyStart = out.length();
            appendInlineRich(out, text);
            out.setSpan(new ForegroundColorSpan(UiStyle.TEXT_SECONDARY), bodyStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        } else if (line.startsWith("- ") || line.startsWith("* ") || line.startsWith("+ ")) {
            String text = line.substring(2).trim();
            out.append("• ");
            out.setSpan(new ForegroundColorSpan(UiStyle.PRIMARY), lineStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            out.setSpan(new StyleSpan(Typeface.BOLD), lineStart, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            appendInlineRich(out, text);
        } else {
            appendInlineRich(out, line);
        }
    }

    private static String stripInlineSyntax(String s) {
        String clean = LINK_PATTERN.matcher(s).replaceAll("$1");
        clean = clean.replace("**", "").replace("__", "").replace("`", "");
        return clean.trim();
    }

    private static void appendInlineRich(SpannableStringBuilder out, String text) {
        String pre = LINK_PATTERN.matcher(text).replaceAll("$1");
        int i = 0;
        int len = pre.length();
        while (i < len) {
            if (i + 1 < len && pre.charAt(i) == '*' && pre.charAt(i + 1) == '*') {
                int end = pre.indexOf("**", i + 2);
                if (end > i + 2) {
                    int s = out.length();
                    out.append(pre.substring(i + 2, end));
                    out.setSpan(new StyleSpan(Typeface.BOLD), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    out.setSpan(new ForegroundColorSpan(UiStyle.TEXT_PRIMARY), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    i = end + 2;
                    continue;
                }
            }
            if (pre.charAt(i) == '`') {
                int end = pre.indexOf('`', i + 1);
                if (end > i + 1) {
                    int s = out.length();
                    out.append(pre.substring(i + 1, end));
                    out.setSpan(new BackgroundColorSpan(CODE_BG), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    out.setSpan(new ForegroundColorSpan(UiStyle.PRIMARY_TEXT), s, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    i = end + 1;
                    continue;
                }
            }
            out.append(pre.charAt(i));
            i++;
        }
    }

    private static void applyHighlights(SpannableStringBuilder ssb, SearchScorer.Query q) {
        if (q == null || q.isEmpty() || ssb.length() == 0) return;
        List<int[]> ranges = SearchScorer.findHighlightRanges(q, ssb.toString());
        for (int[] r : ranges) {
            if (r[0] >= 0 && r[1] <= ssb.length() && r[0] < r[1]) {
                ssb.setSpan(new BackgroundColorSpan(HIGHLIGHT_BG), r[0], r[1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                ssb.setSpan(new ForegroundColorSpan(HIGHLIGHT_FG), r[0], r[1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                ssb.setSpan(new StyleSpan(Typeface.BOLD), r[0], r[1], Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
    }
}
