package local.weixindigest;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Pure-Java multi-token + CJK bigram relevance scorer and snippet extractor.
 * Solves exact-substring retrieval misses for multi-word queries and natural Chinese phrases.
 */
final class SearchScorer {
    private static final Set<String> CN_STOPWORDS = new HashSet<String>(Arrays.asList(
            "的", "了", "吗", "呢", "啊", "吧", "呀", "哦", "在", "是", "有", "和", "与", "跟", "把", "被",
            "请问", "帮我", "查一下", "搜一下", "找一下", "看看", "一下", "什么", "怎么", "如何", "为什么",
            "有没有", "关于", "哪个", "哪些", "哪里", "多少"
    ));

    static final class Query {
        final String raw;
        final String normalized;
        final List<String> terms;
        final List<String> bigrams;

        Query(String raw, String normalized, List<String> terms, List<String> bigrams) {
            this.raw = raw;
            this.normalized = normalized;
            this.terms = terms;
            this.bigrams = bigrams;
        }

        boolean isEmpty() {
            return normalized.isEmpty();
        }
    }

    private SearchScorer() {}

    static Query parse(String rawQuery) {
        String raw = rawQuery == null ? "" : rawQuery.trim();
        String norm = normalize(raw);
        if (norm.isEmpty()) {
            return new Query(raw, "", new ArrayList<String>(), new ArrayList<String>());
        }
        String[] parts = norm.split("[\\s,，。？?！!、：:；;（）()\\[\\]【】《》“”\"'\\-_/|]+");
        List<String> rawTerms = new ArrayList<String>();
        LinkedHashSet<String> filtered = new LinkedHashSet<String>();
        for (String p : parts) {
            String t = p.trim();
            if (t.isEmpty()) continue;
            rawTerms.add(t);
            if (!CN_STOPWORDS.contains(t)) {
                filtered.add(t);
            }
        }
        List<String> terms = filtered.isEmpty() ? rawTerms : new ArrayList<String>(filtered);

        LinkedHashSet<String> bgSet = new LinkedHashSet<String>();
        for (String term : terms) {
            extractCjkBigrams(term, bgSet);
        }
        return new Query(raw, norm, terms, new ArrayList<String>(bgSet));
    }

    static String normalize(String s) {
        if (s == null) return "";
        String t = s.replace('\u3000', ' ').trim().toLowerCase(Locale.ROOT);
        return t.replaceAll("\\s+", " ");
    }

    private static boolean isCjk(char c) {
        return (c >= '\u4e00' && c <= '\u9fff')
                || (c >= '\u3400' && c <= '\u4dbf');
    }

    private static void extractCjkBigrams(String term, Set<String> out) {
        StringBuilder run = new StringBuilder();
        for (int i = 0; i < term.length(); i++) {
            char c = term.charAt(i);
            if (isCjk(c)) {
                run.append(c);
            } else {
                flushCjkRun(run, out);
                run.setLength(0);
            }
        }
        flushCjkRun(run, out);
    }

    private static void flushCjkRun(StringBuilder run, Set<String> out) {
        if (run.length() < 3) return;
        for (int i = 0; i <= run.length() - 2; i++) {
            String bg = run.substring(i, i + 2);
            if (!CN_STOPWORDS.contains(bg)) {
                out.add(bg);
            }
        }
    }

    /**
     * Scores a document across title, metadata (path/sender/source), and body text.
     * Returns 0 if not relevant, or a positive integer relevance score.
     */
    static int score(Query q, String title, String meta, String body) {
        if (q == null || q.isEmpty()) return 1;
        String t = title == null ? "" : title.toLowerCase(Locale.ROOT);
        String m = meta == null ? "" : meta.toLowerCase(Locale.ROOT);
        String b = body == null ? "" : body.toLowerCase(Locale.ROOT);

        int score = 0;

        // 1. Exact full normalized query match
        if (t.contains(q.normalized)) score += 120;
        if (m.contains(q.normalized)) score += 75;
        if (b.contains(q.normalized)) score += 55;

        // 2. Multi-token match
        int matchedTerms = 0;
        int termScore = 0;
        for (String term : q.terms) {
            boolean hit = false;
            if (t.contains(term)) {
                termScore += 36;
                hit = true;
            }
            if (m.contains(term)) {
                termScore += 22;
                hit = true;
            }
            if (b.contains(term)) {
                termScore += 14;
                hit = true;
            }
            if (hit) matchedTerms++;
        }

        if (q.terms.size() == 1) {
            score += termScore;
        } else if (q.terms.size() >= 2) {
            if (matchedTerms == q.terms.size()) {
                score += termScore + 50;
            } else if (matchedTerms * 2 >= q.terms.size()) {
                score += termScore;
            }
        }

        // 3. CJK bigram fuzzy fallback for long unspaced Chinese phrases (e.g. "同步报错" -> "同步时发生报错")
        if (score == 0 && !q.bigrams.isEmpty()) {
            int bgHits = 0;
            int bgScore = 0;
            for (String bg : q.bigrams) {
                boolean hit = false;
                if (t.contains(bg)) {
                    bgScore += 20;
                    hit = true;
                } else if (m.contains(bg)) {
                    bgScore += 12;
                    hit = true;
                } else if (b.contains(bg)) {
                    bgScore += 9;
                    hit = true;
                }
                if (hit) bgHits++;
            }
            int minRequired = q.bigrams.size() <= 2
                    ? 1
                    : Math.max(2, (int) Math.ceil(q.bigrams.size() * 0.45));
            if (bgHits >= minRequired) {
                score += bgScore;
            }
        }

        return score;
    }

    /**
     * Extracts a centered snippet around the first matching token so users see why a result matched.
     */
    static String buildSnippet(Query q, String text, int maxLen) {
        if (text == null) return "";
        String clean = text.replace('\r', ' ').replace('\n', ' ').replaceAll("\\s+", " ").trim();
        if (clean.length() <= maxLen) return clean;
        if (q == null || q.isEmpty()) {
            return clean.substring(0, maxLen) + "…";
        }
        String lower = clean.toLowerCase(Locale.ROOT);
        int idx = lower.indexOf(q.normalized);
        if (idx < 0) {
            for (String term : q.terms) {
                idx = lower.indexOf(term);
                if (idx >= 0) break;
            }
        }
        if (idx < 0) {
            for (String bg : q.bigrams) {
                idx = lower.indexOf(bg);
                if (idx >= 0) break;
            }
        }
        if (idx < 0) {
            return clean.substring(0, maxLen) + "…";
        }
        int lead = Math.min(28, maxLen / 4);
        int start = Math.max(0, idx - lead);
        int end = Math.min(clean.length(), start + maxLen);
        if (end - start < maxLen && start > 0) {
            start = Math.max(0, end - maxLen);
        }
        StringBuilder sb = new StringBuilder();
        if (start > 0) sb.append("…");
        sb.append(clean.substring(start, end));
        if (end < clean.length()) sb.append("…");
        return sb.toString();
    }

    /**
     * Finds non-overlapping [start, end] highlight ranges in text for a parsed query.
     */
    static List<int[]> findHighlightRanges(Query q, String text) {
        List<int[]> ranges = new ArrayList<int[]>();
        if (q == null || q.isEmpty() || text == null || text.isEmpty()) return ranges;
        String lower = text.toLowerCase(Locale.ROOT);

        List<String> needles = new ArrayList<String>();
        for (String t : q.terms) {
            if (!t.isEmpty()) needles.add(t);
        }
        collectRanges(lower, needles, ranges);
        if (ranges.isEmpty() && !q.bigrams.isEmpty()) {
            collectRanges(lower, q.bigrams, ranges);
        }
        return ranges;
    }

    private static void collectRanges(String lower, List<String> needles, List<int[]> out) {
        int len = lower.length();
        boolean[] marked = new boolean[len];
        for (String needle : needles) {
            int nLen = needle.length();
            if (nLen == 0) continue;
            int from = 0;
            while (from < len) {
                int idx = lower.indexOf(needle, from);
                if (idx < 0) break;
                for (int k = idx; k < idx + nLen && k < len; k++) {
                    marked[k] = true;
                }
                from = idx + nLen;
            }
        }
        int i = 0;
        while (i < len) {
            if (!marked[i]) {
                i++;
                continue;
            }
            int start = i;
            while (i < len && marked[i]) i++;
            out.add(new int[]{start, i});
        }
    }
}
