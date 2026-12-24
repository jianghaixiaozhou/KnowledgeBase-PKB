package local.weixindigest;

import android.content.Context;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Semantic speaker inference engine for dual-track voice identification.
 *
 * Combines:
 * 1. Personal people roster (VoiceprintStore + recent WeChat/DingTalk/Feishu senders from EventQueue).
 * 2. Conversational vocative turn-taking ("黄老师，你听我说..." -> next non-self reply is likely 黄老师).
 * 3. Direct self-introduction cues ("你好，我是张明...").
 * 4. Anti-false-positive guards against 3rd-person indirect speech ("我跟黄老师说...", "黄老师昨天...").
 */
public final class SpeakerSemanticResolver {
    private static final long MAX_TURN_GAP_MS = 35_000L;

    public static final class SemanticHint {
        public final String name;
        public final String reason;

        public SemanticHint(String name, String reason) {
            this.name = name == null ? "" : name.trim();
            this.reason = reason == null ? "" : reason.trim();
        }
    }

    private static final Pattern VOCATIVE_TITLE_PATTERN = Pattern.compile(
            "^(?:喂|哎|诶|嗨|哈喽|你好|您好|那个|请问|麻烦|拜托|我说)?[\\s，,、]*"
                    + "([\\u4e00-\\u9fa5]{1,2}(?:老师|总|经理|主任|医生|大夫|教授|校长|老板|师傅|教练|哥|姐|叔|姨|伯|嫂|弟|妹)"
                    + "|(?:老|小|阿)[\\u4e00-\\u9fa5]"
                    + "|爸爸|妈妈|爸|妈|老婆|老公|媳妇|宝贝|闺女|儿子)"
                    + "(?:[，,：:！!？?、\\s]|你|您|咱|帮|看|听|说|来|等|在吗|辛苦|觉得|怎么|方便|好)");

    private static final Pattern SELF_INTRO_PATTERN = Pattern.compile(
            "^(?:喂|哎|你好|您好|哈喽)?[\\s，,、]*我是([\\u4e00-\\u9fa5]{2,4})(?:[，,。！!、\\s]|$)");

    private static final Set<String> NON_NAME_STOPWORDS = new HashSet<String>(Arrays.asList(
            "老师们", "大家", "同学", "哥们", "小姐", "老实", "老人", "小孩", "小时", "小心",
            "老是", "老家", "老大", "小声", "小事", "小伙", "小明", "老外", "老天", "老板",
            "东西", "时候", "地方", "问题", "意思", "知道", "没有", "不是", "可以", "这个",
            "那个", "什么", "怎么", "为什么", "一下", "一点", "一起", "一般", "一定", "微信",
            "钉钉", "飞书", "系统", "通知", "客服", "助手", "群聊", "文件", "公众号", "服务号"
    ));

    private static final Set<String> SELF_INTRO_STOPWORDS = new HashSet<String>(Arrays.asList(
            "我是说", "觉得", "想说", "过来", "真的", "不是", "没有", "给你", "帮你", "问你",
            "怕你", "看你", "听你", "跟你说", "今天", "明天", "昨天", "现在", "刚才", "已经",
            "准备", "打算", "想要", "希望", "觉得", "以为", "听说", "知道", "感觉", "意思"
    ));

    private static final String THIRD_PERSON_PREFIXES = "跟和找给让叫向听比像把对替为从被";
    private static final Pattern THIRD_PERSON_SUFFIX = Pattern.compile(
            "^(?:昨天|前天|刚才|上次|之前|以前|刚刚|那边|他们|她们|家里|公司|已经|还没|说他|说她|告诉我|发消息|打电话|让我)");

    private SpeakerSemanticResolver() {}

    /**
     * Collects a deduplicated, longest-first list of known people around the user
     * from VoiceprintStore and recent notification senders in EventQueue.
     */
    public static List<String> collectKnownPeopleRoster(Context ctx) {
        LinkedHashSet<String> set = new LinkedHashSet<String>();
        if (ctx == null) return new ArrayList<String>();

        // 1. Enrolled voiceprint speakers (highest priority)
        try {
            List<String> vpNames = VoiceprintStore.listSpeakerNames(ctx);
            for (String n : vpNames) {
                String clean = sanitizeCandidateName(n);
                if (!clean.isEmpty() && !"我".equals(clean)) {
                    set.add(clean);
                }
            }
        } catch (Throwable ignored) {
        }

        // 2. Recent chat/message senders from local EventQueue notifications
        try {
            List<String> senders = EventQueue.get(ctx).listRecentSenders(80);
            for (String s : senders) {
                String clean = sanitizeCandidateName(s);
                if (!clean.isEmpty() && !"我".equals(clean)) {
                    set.add(clean);
                }
            }
        } catch (Throwable ignored) {
        }

        List<String> list = new ArrayList<String>(set);
        Collections.sort(list, new Comparator<String>() {
            @Override
            public int compare(String a, String b) {
                return Integer.compare(b.length(), a.length());
            }
        });
        return list;
    }

    /**
     * Infers a likely speaker candidate for the current utterance based on:
     * (1) Explicit self-introduction in the current utterance, or
     * (2) Direct vocative addressing in the immediately preceding turn (within 35s).
     */
    public static SemanticHint inferSpeakerHint(
            Context ctx,
            VoiceStore.Segment prevSeg,
            long curTimestampMs,
            String curText) {
        // 1. Explicit self-introduction in current utterance ("你好，我是黄老师")
        if (curText != null && !curText.trim().isEmpty()) {
            String trimmedCur = curText.trim();
            Matcher sm = SELF_INTRO_PATTERN.matcher(trimmedCur);
            if (sm.find()) {
                String selfName = sanitizeCandidateName(sm.group(1));
                if (!selfName.isEmpty() && !SELF_INTRO_STOPWORDS.contains(selfName)) {
                    return new SemanticHint(selfName, "对话中自称「" + selfName + "」");
                }
            }
        }

        // 2. Turn-taking vocative addressing in the immediately preceding turn
        if (prevSeg == null || prevSeg.text == null || prevSeg.text.trim().isEmpty()) {
            return null;
        }
        long gap = curTimestampMs - prevSeg.timestampMs;
        if (gap < 0 || gap > MAX_TURN_GAP_MS) {
            return null;
        }
        String prevText = prevSeg.text.trim();
        if (prevText.length() < 2) return null;

        // 2a. Match against known people roster first (exact high-precision match)
        List<String> roster = collectKnownPeopleRoster(ctx);
        for (String person : roster) {
            if (isVocativeAddressTo(prevText, person)) {
                return new SemanticHint(person, "前一句呼唤了「" + person + "」");
            }
        }

        // 2b. Fallback to general Chinese honorific / relationship vocatives ("黄老师，你看..." / "老王，...")
        Matcher vm = VOCATIVE_TITLE_PATTERN.matcher(prevText);
        if (vm.find()) {
            String name = sanitizeCandidateName(vm.group(1));
            if (!name.isEmpty() && isSafeVocativeOccurrence(prevText, vm.start(1), vm.end(1))) {
                return new SemanticHint(name, "前一句点名呼唤「" + name + "」");
            }
        }

        return null;
    }

    private static boolean isVocativeAddressTo(String text, String name) {
        if (text == null || name == null || name.isEmpty()) return false;
        int idx = text.indexOf(name);
        while (idx >= 0) {
            int end = idx + name.length();
            if (isSafeVocativeOccurrence(text, idx, end)) {
                // Case 1: Near sentence start (only optional greeting filler before name)
                String before = text.substring(0, idx).trim();
                boolean atStart = before.isEmpty()
                        || before.matches("^(?:喂|哎|诶|嗨|哈喽|你好|您好|那个|请问|麻烦|拜托|我说)[\\s，,、]*$");
                // Check what follows the name
                String after = end < text.length() ? text.substring(end) : "";
                boolean vocativeAfter = after.isEmpty()
                        || after.matches("^[\\s，,：:！!？?、。].*")
                        || after.matches("^(?:你|您|咱|帮|看|听|说|来|等|在吗|辛苦|觉得|怎么|方便|好).*");

                if (atStart && vocativeAfter) {
                    return true;
                }
                // Case 2: Direct trailing vocative ("这个方案你看行不行，黄老师？")
                boolean commaBefore = idx > 0 && "，,、 ".indexOf(text.charAt(idx - 1)) >= 0;
                boolean atEnd = after.matches("^[？?！!。\\s]*$");
                if (commaBefore && atEnd) {
                    return true;
                }
            }
            idx = text.indexOf(name, idx + 1);
        }
        return false;
    }

    private static boolean isSafeVocativeOccurrence(String text, int start, int end) {
        if (start > 0) {
            char prev = text.charAt(start - 1);
            if (THIRD_PERSON_PREFIXES.indexOf(prev) >= 0) {
                return false;
            }
        }
        if (end < text.length()) {
            String after = text.substring(end).trim();
            if (THIRD_PERSON_SUFFIX.matcher(after).find()) {
                return false;
            }
        }
        return true;
    }

    private static String sanitizeCandidateName(String raw) {
        if (raw == null) return "";
        String s = raw.trim();
        // Strip trailing parenthetical remarks like "老王(产品)"
        int p = s.indexOf('(');
        if (p > 0) s = s.substring(0, p).trim();
        int p2 = s.indexOf('（');
        if (p2 > 0) s = s.substring(0, p2).trim();
        if (s.length() < 2 || s.length() > 5) return "";
        // Reject digits, URLs, or punctuation-heavy strings (e.g. group chat names, system senders)
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isDigit(c) || c == '@' || c == '#' || c == '/' || c == ':' || c == '：'
                    || c == '[' || c == ']' || c == '【' || c == '】' || c == '-' || c == '_') {
                return "";
            }
        }
        if (NON_NAME_STOPWORDS.contains(s)) return "";
        return s;
    }
}
