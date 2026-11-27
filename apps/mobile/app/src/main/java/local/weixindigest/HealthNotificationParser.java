package local.weixindigest;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-Java parser for health & wearable notifications (e.g., Honor Health / com.hihonor.health).
 * Keeps zero Android SDK dependencies so it can be verified directly on a desktop JVM.
 */
final class HealthNotificationParser {
    static final String CAT_SLEEP = "sleep";
    static final String CAT_NAP = "sleep_nap";
    static final String CAT_STEPS = "steps";
    static final String CAT_WORKOUT = "workout";
    static final String CAT_HEART = "heart";
    static final String CAT_GENERAL = "general";

    private static final int MAX_STEPS = 500_000;
    private static final int MAX_SLEEP_MINUTES = 24 * 60;

    private static final String DUR_PATTERN_STR =
            "(?:(\\d{1,2})\\s*(?:小时|h|H)\\s*(\\d{1,2})\\s*(?:分钟|分|min|m)"
                    + "|(\\d{1,2}(?:\\.\\d{1,2})?)\\s*(?:小时|h|H)"
                    + "|(\\d{1,4})\\s*(?:分钟|分|min|m))";

    private static final Pattern STEP_FRACTION_RE = Pattern.compile(
            "(?<![0-9/,])(\\d{1,3}(?:,\\d{3})+|\\d{1,6})\\s*(?:步\\s*)?(?:[·•|]\\s*)?/\\s*(?:[·•|]\\s*)?(\\d{1,3}(?:,\\d{3})+|\\d{1,6})\\s*步");
    private static final Pattern STEP_COUNT_RE = Pattern.compile(
            "(还差|只差|仅差|还剩|仅剩|再走|差最后|距离目标|距目标|目标(?:步数)?为?|设定目标)?\\s*[:：]?\\s*(\\d{1,3}(?:,\\d{3})+|\\d{1,6})\\s*步(\\s*目标)?");
    private static final Pattern STEP_LABEL_FALLBACK_RE = Pattern.compile(
            "(?:今日步数|当前步数)\\s*[:：]?\\s*(\\d{1,3}(?:,\\d{3})+|\\d{1,6})");
    private static final Pattern METRIC_FRAGMENT_TITLE_RE = Pattern.compile(
            "^(?:[/·•|]+|(?:\\d{1,3}(?:,\\d{3})+|\\d{1,6})(?:\\.\\d+)?\\s*(?:步|千卡|大卡|卡|kcal|cal|公里|千米|米|km|m|分钟|min|小时|h|次/分|bpm|%)?(?:\\s*[·•|]?\\s*/\\s*[·•|]?\\s*(?:\\d{1,3}(?:,\\d{3})+|\\d{1,6})\\s*步?)?)$",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern DEEP_SLEEP_RE = Pattern.compile(
            "(?:深睡(?:时长)?|深度睡眠)\\s*[:：为]?\\s*" + DUR_PATTERN_STR);
    private static final Pattern LIGHT_SLEEP_RE = Pattern.compile(
            "(?:浅睡(?:时长)?|浅度睡眠)\\s*[:：为]?\\s*" + DUR_PATTERN_STR);
    private static final Pattern REM_SLEEP_RE = Pattern.compile(
            "(?:快速眼动|REM)(?:睡眠)?(?:时长)?\\s*[:：为]?\\s*" + DUR_PATTERN_STR,
            Pattern.CASE_INSENSITIVE);
    private static final Pattern AWAKE_SLEEP_RE = Pattern.compile(
            "清醒(?:时长)?\\s*[:：为]?\\s*" + DUR_PATTERN_STR);
    private static final Pattern TOTAL_SLEEP_RE = Pattern.compile(
            "(?:总睡眠|睡眠时长|总共睡眠|共睡|昨晚睡眠|夜间睡眠|昨晚共睡|睡眠)\\s*[:：为]?\\s*" + DUR_PATTERN_STR);
    private static final Pattern FALLBACK_HOURS_RE = Pattern.compile(
            "(?:(\\d{1,2})\\s*(?:小时|h|H)\\s*(\\d{1,2})\\s*(?:分钟|分|min|m)|(\\d{1,2}(?:\\.\\d{1,2})?)\\s*(?:小时|h|H))");
    private static final Pattern SLEEP_SCORE_RE = Pattern.compile(
            "(?:睡眠)?(?:评分|得分|分数)\\s*[:：为]?\\s*(\\d{1,3})");
    private static final Pattern NAP_CUE_RE = Pattern.compile("午睡|小睡|零星小睡");
    private static final Pattern NIGHT_SLEEP_CUE_RE = Pattern.compile("昨晚|夜间|总睡眠");
    private static final Pattern SLEEP_CONTEXT_RE = Pattern.compile("睡眠|早安|晨报|入睡");
    private static final Pattern STAGE_OR_SPORT_PREFIX_RE = Pattern.compile(
            "(?:深睡|浅睡|REM|快速眼动|清醒|用时|运动|跑步|骑行)\\s*[:：为]?\\s*$");

    private static final Pattern HEART_RATE_RE = Pattern.compile(
            "(?:静息|平均|最高|最低|当前)?心率\\s*[:：偏高低正常为]{0,4}\\s*(\\d{2,3})\\s*(?:次/分|次|bpm)?",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern SPO2_RE = Pattern.compile(
            "血氧(?:饱和度)?\\s*[:：偏低正常为]{0,4}\\s*(\\d{2,3})\\s*%");
    private static final Pattern CALORIES_RE = Pattern.compile(
            "(?:消耗|热量|卡路里)?\\s*[:：]?\\s*(\\d{1,3}(?:,\\d{3})+|\\d{1,5})\\s*(?:千卡|大卡|kcal)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern DISTANCE_RE = Pattern.compile(
            "(\\d{1,3}(?:\\.\\d{1,2})?)\\s*(?:公里|千米|km)",
            Pattern.CASE_INSENSITIVE);

    private static final Pattern SPECIFIC_WORKOUT_RE = Pattern.compile(
            "跑步|骑行|游泳|健走|训练|健身|瑜伽|爬山|徒步|跳绳|椭圆机|划船|动感单车");
    private static final Pattern WORKOUT_RE = Pattern.compile(
            "跑步|骑行|游泳|健走|锻炼|训练|健身|瑜伽|爬山|徒步|跳绳|椭圆机|划船|动感单车|中高强度|三环");
    private static final Pattern DAILY_STEP_APP_TITLE_RE = Pattern.compile(
            "^(?:荣耀运动健康|运动健康|华为运动健康|小米运动健康|健康|步数|今日步数)$");
    private static final Pattern STEP_EVENT_CUE_RE = Pattern.compile(
            "提醒|达标|达成|完成|加油|恭喜|早安|晨报|周报|月报|目标已");
    private static final Pattern BOILERPLATE_NOISE_RE = Pattern.compile(
            "设备已连接|手环已连接|手表已连接|蓝牙已连接|蓝牙连接|保持后台运行|正在后台运行|正在同步|数据同步中|固件更新|固件升级|版本更新|会员|优惠券|限时福利|商城|抽奖|立即领取|点击查看活动|去看看");
    private static final Pattern HEALTH_SIGNAL_RE = Pattern.compile(
            "睡眠|午睡|小睡|零星小睡|健康晨报|久坐|站立|三环|运动|跑步|骑行|步行|健走|游泳|心率|血氧|压力|体脂|体重|体温|血压|呼吸");

    static final class ParsedHealth {
        final boolean relevant;
        final String category;
        final String title;
        final String summary;
        final String rawText;
        final int steps;
        final int stepTarget;
        final int sleepTotalMin;
        final int sleepScore;
        final int sleepDeepMin;
        final int sleepLightMin;
        final int sleepRemMin;
        final int sleepAwakeMin;
        final int heartRateBpm;
        final int spo2Percent;
        final int caloriesKcal;
        final double distanceKm;
        final boolean isOngoingStepsOnly;

        ParsedHealth(
                boolean relevant,
                String category,
                String title,
                String summary,
                String rawText,
                int steps,
                int stepTarget,
                int sleepTotalMin,
                int sleepScore,
                int sleepDeepMin,
                int sleepLightMin,
                int sleepRemMin,
                int sleepAwakeMin,
                int heartRateBpm,
                int spo2Percent,
                int caloriesKcal,
                double distanceKm,
                boolean isOngoingStepsOnly) {
            this.relevant = relevant;
            this.category = normalizeCategory(category);
            this.title = title == null ? "" : title;
            this.summary = summary == null ? "" : summary;
            this.rawText = rawText == null ? "" : rawText;
            this.steps = steps;
            this.stepTarget = stepTarget;
            this.sleepTotalMin = sleepTotalMin;
            this.sleepScore = sleepScore;
            this.sleepDeepMin = sleepDeepMin;
            this.sleepLightMin = sleepLightMin;
            this.sleepRemMin = sleepRemMin;
            this.sleepAwakeMin = sleepAwakeMin;
            this.heartRateBpm = heartRateBpm;
            this.spo2Percent = spo2Percent;
            this.caloriesKcal = caloriesKcal;
            this.distanceKm = distanceKm;
            this.isOngoingStepsOnly = isOngoingStepsOnly;
        }

        static ParsedHealth notRelevant() {
            return new ParsedHealth(
                    false, CAT_GENERAL, "", "", "",
                    -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1, -1.0, false);
        }

        boolean hasSteps() {
            return steps > 0;
        }

        boolean hasSleep() {
            return sleepTotalMin > 0;
        }

        boolean hasAnyMetric() {
            return steps > 0
                    || sleepTotalMin > 0
                    || heartRateBpm > 0
                    || spo2Percent > 0
                    || caloriesKcal > 0
                    || distanceKm > 0.0;
        }
    }

    private HealthNotificationParser() {}

    static String normalizeCategory(String raw) {
        if (raw == null) return CAT_GENERAL;
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if (CAT_SLEEP.equals(s) || "睡眠".equals(s)) return CAT_SLEEP;
        if (CAT_NAP.equals(s) || "小睡".equals(s) || "午睡".equals(s)) return CAT_NAP;
        if (CAT_STEPS.equals(s) || "步数".equals(s)) return CAT_STEPS;
        if (CAT_WORKOUT.equals(s) || "运动".equals(s)) return CAT_WORKOUT;
        if (CAT_HEART.equals(s) || "体征".equals(s) || "心率".equals(s) || "血氧".equals(s)) return CAT_HEART;
        return CAT_GENERAL;
    }

    static String categoryLabel(String cat) {
        String norm = normalizeCategory(cat);
        if (CAT_SLEEP.equals(norm)) return "睡眠";
        if (CAT_NAP.equals(norm)) return "小睡";
        if (CAT_STEPS.equals(norm)) return "步数";
        if (CAT_WORKOUT.equals(norm)) return "运动";
        if (CAT_HEART.equals(norm)) return "体征";
        return "状态";
    }

    static ParsedHealth parse(String rawTitle, String rawBody, boolean isOngoing) {
        String title = DigestFormatter.plain(rawTitle);
        String body = DigestFormatter.plain(rawBody);
        String combined;
        if (title.isEmpty()) {
            combined = body;
        } else if (body.isEmpty() || startsWithSegment(body, title)) {
            combined = body.isEmpty() ? title : body;
        } else {
            combined = title + " " + body;
        }
        if (combined.isEmpty()) {
            return ParsedHealth.notRelevant();
        }

        int steps = parseSteps(combined);
        int stepTarget = parseStepTarget(combined);
        boolean isNap = NAP_CUE_RE.matcher(combined).find()
                && !NIGHT_SLEEP_CUE_RE.matcher(combined).find();

        int sleepDeepMin = -1;
        int sleepLightMin = -1;
        int sleepRemMin = -1;
        int sleepAwakeMin = -1;
        int sleepTotalMin = -1;
        int sleepScore = -1;

        if (!isNap) {
            sleepDeepMin = parseDurationWithPattern(combined, DEEP_SLEEP_RE);
            sleepLightMin = parseDurationWithPattern(combined, LIGHT_SLEEP_RE);
            sleepRemMin = parseDurationWithPattern(combined, REM_SLEEP_RE);
            sleepAwakeMin = parseDurationWithPattern(combined, AWAKE_SLEEP_RE);

            sleepTotalMin = parseDurationWithPattern(combined, TOTAL_SLEEP_RE);
            if (sleepTotalMin <= 0 && SLEEP_CONTEXT_RE.matcher(combined).find()) {
                sleepTotalMin = parseFallbackSleepHours(combined);
            }
            if (sleepTotalMin > 0 || sleepDeepMin > 0 || SLEEP_CONTEXT_RE.matcher(combined).find()) {
                sleepScore = parseScore(combined);
            }
        }

        int heartRateBpm = parseBoundedInt(HEART_RATE_RE, combined, 30, 240);
        int spo2Percent = parseBoundedInt(SPO2_RE, combined, 50, 100);
        int caloriesKcal = parseBoundedIntWithComma(CALORIES_RE, combined, 1, 10_000);
        double distanceKm = parseDistanceKm(combined);

        boolean hasStepFraction = STEP_FRACTION_RE.matcher(combined).find();
        boolean hasSpecificWorkout = SPECIFIC_WORKOUT_RE.matcher(combined).find();
        boolean hasWorkoutKeyword = WORKOUT_RE.matcher(combined).find();
        boolean isDailyStepBar = steps > 0
                && !hasSpecificWorkout
                && sleepTotalMin <= 0
                && heartRateBpm <= 0
                && spo2Percent <= 0
                && (isOngoing || (hasStepFraction
                && (title.isEmpty()
                || isNumericOrMetricFragment(title)
                || DAILY_STEP_APP_TITLE_RE.matcher(title).matches())
                && !STEP_EVENT_CUE_RE.matcher(combined).find()));
        boolean isWorkout = (hasSpecificWorkout
                || (hasWorkoutKeyword && !isDailyStepBar && !(hasStepFraction && steps > 0)))
                || (!isOngoing && distanceKm > 0.0 && steps <= 0 && sleepTotalMin <= 0
                && heartRateBpm <= 0 && spo2Percent <= 0);
        boolean isOngoingStepsOnly = isDailyStepBar && !isWorkout;

        boolean hasMetric = steps > 0
                || sleepTotalMin > 0
                || heartRateBpm > 0
                || spo2Percent > 0
                || caloriesKcal > 0
                || distanceKm > 0.0;

        if (!hasMetric) {
            if (isOngoing) {
                return ParsedHealth.notRelevant();
            }
            if (BOILERPLATE_NOISE_RE.matcher(combined).find()
                    && !isNap
                    && !hasWorkoutKeyword) {
                return ParsedHealth.notRelevant();
            }
            if (!HEALTH_SIGNAL_RE.matcher(combined).find()) {
                return ParsedHealth.notRelevant();
            }
        }

        String category;
        if (sleepTotalMin > 0) {
            category = CAT_SLEEP;
        } else if (isNap) {
            category = CAT_NAP;
        } else if (isWorkout) {
            category = CAT_WORKOUT;
        } else if (heartRateBpm > 0 || spo2Percent > 0) {
            category = CAT_HEART;
        } else if (steps > 0) {
            category = CAT_STEPS;
        } else {
            category = CAT_GENERAL;
        }

        String displayTitle = (title.isEmpty() || isNumericOrMetricFragment(title))
                ? (CAT_STEPS.equals(category) ? "今日步数" : "")
                : title;

        String summary = buildSummary(
                category, body, displayTitle,
                steps, sleepTotalMin, sleepScore,
                sleepDeepMin, sleepLightMin, sleepRemMin, sleepAwakeMin,
                heartRateBpm, spo2Percent, caloriesKcal, distanceKm);

        return new ParsedHealth(
                true,
                category,
                displayTitle,
                summary,
                combined,
                steps,
                stepTarget,
                sleepTotalMin,
                sleepScore,
                sleepDeepMin,
                sleepLightMin,
                sleepRemMin,
                sleepAwakeMin,
                heartRateBpm,
                spo2Percent,
                caloriesKcal,
                distanceKm,
                isOngoingStepsOnly);
    }

    static String buildDedupKey(ParsedHealth parsed, boolean isOngoing) {
        if (parsed != null && parsed.isOngoingStepsOnly) {
            return "ongoing-steps";
        }
        String cat = parsed == null ? CAT_GENERAL : parsed.category;
        String title = parsed == null ? "" : DigestFormatter.plain(parsed.title);
        String raw = parsed == null ? "" : DigestFormatter.plain(parsed.rawText);
        return "notif-" + sha256Hex(cat + "|" + title + "|" + raw);
    }

    static boolean isNumericOrMetricFragment(String raw) {
        String s = DigestFormatter.plain(raw);
        return !s.isEmpty() && METRIC_FRAGMENT_TITLE_RE.matcher(s).matches();
    }

    private static boolean startsWithSegment(String body, String title) {
        if (body.equals(title)) {
            return true;
        }
        if (!body.startsWith(title) || body.length() <= title.length()) {
            return false;
        }
        char next = body.charAt(title.length());
        return Character.isWhitespace(next)
                || next == '·'
                || next == '•'
                || next == '|'
                || next == '/'
                || next == ':'
                || next == '：'
                || next == '-';
    }

    private static int parseStepTarget(String combined) {
        Matcher frac = STEP_FRACTION_RE.matcher(combined);
        if (frac.find()) {
            return parsePositiveCommaInt(frac.group(2), MAX_STEPS);
        }
        return -1;
    }

    private static int parseSteps(String combined) {
        Matcher frac = STEP_FRACTION_RE.matcher(combined);
        if (frac.find()) {
            // Never fall through to STEP_COUNT_RE on "0/12000步" — that would capture the target.
            return parsePositiveCommaInt(frac.group(1), MAX_STEPS);
        }

        boolean goalAchieved = combined.contains("达成") || combined.contains("完成") || combined.contains("达到");
        Matcher m = STEP_COUNT_RE.matcher(combined);
        while (m.find()) {
            String prefix = m.group(1);
            String numStr = m.group(2);
            String suffix = m.group(3);
            if (isPrecededBySlash(combined, m.start(2))) {
                continue;
            }
            if (prefix != null && !prefix.isEmpty()) {
                if (prefix.startsWith("目标") || "设定目标".equals(prefix)) {
                    if (!goalAchieved) continue;
                } else {
                    // Remaining distance phrasing like 还差 / 只差 / 仅差 / 还剩 / 再走 / 距离目标
                    continue;
                }
            }
            if (!goalAchieved) {
                int ctxStart = Math.max(0, m.start(2) - 8);
                String before = combined.substring(ctxStart, m.start(2));
                if (before.contains("目标") || before.contains("还差") || before.contains("只差")
                        || before.contains("仅差") || before.contains("还剩") || before.contains("仅剩")
                        || before.contains("再走")) {
                    continue;
                }
            }
            if (suffix != null && !suffix.trim().isEmpty() && !goalAchieved) {
                continue;
            }
            int val = parsePositiveCommaInt(numStr, MAX_STEPS);
            if (val > 0) return val;
        }

        Matcher fb = STEP_LABEL_FALLBACK_RE.matcher(combined);
        if (fb.find()) {
            return parsePositiveCommaInt(fb.group(1), MAX_STEPS);
        }
        return -1;
    }

    private static boolean isPrecededBySlash(String text, int numStart) {
        int i = numStart - 1;
        while (i >= 0) {
            char ch = text.charAt(i);
            if (Character.isWhitespace(ch) || ch == '·' || ch == '•' || ch == '|') {
                i--;
            } else {
                break;
            }
        }
        return i >= 0 && text.charAt(i) == '/';
    }

    private static int parseDurationWithPattern(String text, Pattern pattern) {
        Matcher m = pattern.matcher(text);
        while (m.find()) {
            int mins = extractDurationFromMatcher(m, 1);
            if (mins > 0 && mins <= MAX_SLEEP_MINUTES) {
                return mins;
            }
        }
        return -1;
    }

    private static int parseFallbackSleepHours(String text) {
        Matcher m = FALLBACK_HOURS_RE.matcher(text);
        while (m.find()) {
            int start = m.start();
            String before = text.substring(Math.max(0, start - 10), start);
            if (STAGE_OR_SPORT_PREFIX_RE.matcher(before).find()) {
                continue;
            }
            int mins;
            if (m.group(1) != null && m.group(2) != null) {
                mins = parseSafeInt(m.group(1)) * 60 + parseSafeInt(m.group(2));
            } else if (m.group(3) != null) {
                mins = parseHoursFloatToMinutes(m.group(3));
            } else {
                mins = -1;
            }
            if (mins > 0 && mins <= MAX_SLEEP_MINUTES) {
                return mins;
            }
        }
        return -1;
    }

    private static int extractDurationFromMatcher(Matcher m, int firstGroupIdx) {
        String h1 = m.group(firstGroupIdx);
        String m1 = m.group(firstGroupIdx + 1);
        String hDec = m.group(firstGroupIdx + 2);
        String mOnly = m.group(firstGroupIdx + 3);
        if (h1 != null && m1 != null) {
            int h = parseSafeInt(h1);
            int min = parseSafeInt(m1);
            if (h < 0 || min < 0 || min >= 60) return -1;
            return h * 60 + min;
        }
        if (hDec != null) {
            return parseHoursFloatToMinutes(hDec);
        }
        if (mOnly != null) {
            return parseSafeInt(mOnly);
        }
        return -1;
    }

    private static int parseHoursFloatToMinutes(String raw) {
        try {
            double h = Double.parseDouble(raw);
            if (h <= 0.0 || h > 24.0) return -1;
            return (int) Math.round(h * 60.0);
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    private static int parseScore(String text) {
        Matcher m = SLEEP_SCORE_RE.matcher(text);
        if (m.find()) {
            int score = parseSafeInt(m.group(1));
            if (score >= 1 && score <= 100) return score;
        }
        return -1;
    }

    private static int parseBoundedInt(Pattern p, String text, int min, int max) {
        Matcher m = p.matcher(text);
        if (m.find()) {
            int val = parseSafeInt(m.group(1));
            if (val >= min && val <= max) return val;
        }
        return -1;
    }

    private static int parseBoundedIntWithComma(Pattern p, String text, int min, int max) {
        Matcher m = p.matcher(text);
        if (m.find()) {
            int val = parsePositiveCommaInt(m.group(1), max);
            if (val >= min && val <= max) return val;
        }
        return -1;
    }

    private static double parseDistanceKm(String text) {
        Matcher m = DISTANCE_RE.matcher(text);
        if (m.find()) {
            try {
                double val = Double.parseDouble(m.group(1));
                if (val >= 0.05 && val <= 200.0) return val;
            } catch (NumberFormatException ignored) {
            }
        }
        return -1.0;
    }

    private static int parsePositiveCommaInt(String raw, int max) {
        if (raw == null || raw.isEmpty()) return -1;
        int val = parseSafeInt(raw.replace(",", ""));
        return (val >= 1 && val <= max) ? val : -1;
    }

    private static int parseSafeInt(String raw) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (Exception ex) {
            return -1;
        }
    }

    private static String buildSummary(
            String category,
            String body,
            String title,
            int steps,
            int sleepTotalMin,
            int sleepScore,
            int sleepDeepMin,
            int sleepLightMin,
            int sleepRemMin,
            int sleepAwakeMin,
            int heartRateBpm,
            int spo2Percent,
            int caloriesKcal,
            double distanceKm) {
        StringBuilder sb = new StringBuilder();
        if (sleepTotalMin > 0) {
            sb.append("睡眠 ").append(HealthImageProcessor.formatSleepDuration(sleepTotalMin));
            if (sleepScore > 0) sb.append("（评分 ").append(sleepScore).append("）");
            if (sleepDeepMin > 0) {
                sb.append("｜深睡 ").append(HealthImageProcessor.formatSleepDuration(sleepDeepMin));
            }
            if (sleepLightMin > 0) {
                sb.append("｜浅睡 ").append(HealthImageProcessor.formatSleepDuration(sleepLightMin));
            }
            if (sleepRemMin > 0) {
                sb.append("｜REM ").append(HealthImageProcessor.formatSleepDuration(sleepRemMin));
            }
            if (sleepAwakeMin > 0) {
                sb.append("｜清醒 ").append(HealthImageProcessor.formatSleepDuration(sleepAwakeMin));
            }
        }
        if (steps > 0) {
            appendPart(sb, (CAT_STEPS.equals(category) ? "今日步数 " : "步数 ")
                    + String.format(Locale.US, "%,d", steps) + " 步");
        }
        if (distanceKm > 0.0) {
            String distStr = (Math.abs(distanceKm - Math.rint(distanceKm)) < 0.05)
                    ? String.format(Locale.US, "%.0f", distanceKm)
                    : String.format(Locale.US, "%.1f", distanceKm);
            if (CAT_WORKOUT.equals(category) && !title.isEmpty()) {
                appendPart(sb, title + " " + distStr + " 公里");
            } else {
                appendPart(sb, distStr + " 公里");
            }
        }
        if (caloriesKcal > 0) {
            appendPart(sb, "消耗 " + caloriesKcal + " 千卡");
        }
        if (heartRateBpm > 0) {
            appendPart(sb, "心率 " + heartRateBpm + " 次/分");
        }
        if (spo2Percent > 0) {
            appendPart(sb, "血氧 " + spo2Percent + "%");
        }
        if (sb.length() > 0) {
            return sb.toString();
        }
        String fallback = !body.isEmpty() ? body : title;
        if (fallback.length() > 180) {
            fallback = fallback.substring(0, 179) + "…";
        }
        return fallback;
    }

    private static void appendPart(StringBuilder sb, String part) {
        if (part == null || part.isEmpty()) return;
        if (sb.length() > 0) sb.append("｜");
        sb.append(part);
    }

    private static String sha256Hex(String input) {
        try {
            byte[] dig = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8));
            char[] hexDigits = "0123456789abcdef".toCharArray();
            char[] out = new char[dig.length * 2];
            for (int i = 0; i < dig.length; i++) {
                int v = dig[i] & 0xFF;
                out[2 * i] = hexDigits[v >>> 4];
                out[2 * i + 1] = hexDigits[v & 15];
            }
            return new String(out);
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
