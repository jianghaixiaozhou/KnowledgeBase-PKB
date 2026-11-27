package local.weixindigest;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

final class SyncScheduler {
    static final String MODE_OFF = "off";
    static final String MODE_DAILY = "daily";
    static final String MODE_INTERVAL = "interval";
    static final int MIN_INTERVAL_MINUTES = 15;
    static final TimeZone BJ_TZ = TimeZone.getTimeZone("GMT+8");

    private SyncScheduler() {}

    static int clampHour(int hour) {
        return Math.max(0, Math.min(23, hour));
    }

    static int clampMinute(int minute) {
        return Math.max(0, Math.min(59, minute));
    }

    static int clampIntervalMinutes(int minutes) {
        return Math.max(MIN_INTERVAL_MINUTES, Math.min(24 * 60, minutes));
    }

    static long millisUntilNextDaily(long nowMs, int hour, int minute, TimeZone tz) {
        TimeZone effectiveTz = (tz == null) ? BJ_TZ : tz;
        int h = clampHour(hour);
        int m = clampMinute(minute);
        Calendar cal = Calendar.getInstance(effectiveTz);
        cal.setTimeInMillis(nowMs);
        cal.set(Calendar.HOUR_OF_DAY, h);
        cal.set(Calendar.MINUTE, m);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        if (cal.getTimeInMillis() <= nowMs + 60_000L) {
            cal.add(Calendar.DAY_OF_MONTH, 1);
        }
        return cal.getTimeInMillis() - nowMs;
    }

    static String formatDay(long epochMs, TimeZone tz) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        fmt.setTimeZone(tz == null ? BJ_TZ : tz);
        return fmt.format(new Date(epochMs));
    }

    static String todayDay(long nowMs) {
        return formatDay(nowMs, BJ_TZ);
    }

    static String yesterdayDay(long nowMs) {
        Calendar cal = Calendar.getInstance(BJ_TZ);
        cal.setTimeInMillis(nowMs);
        cal.add(Calendar.DAY_OF_MONTH, -1);
        return formatDay(cal.getTimeInMillis(), BJ_TZ);
    }

    private static Calendar parseDayCal(String day) {
        if (day == null || day.trim().isEmpty()) {
            throw new IllegalArgumentException("日期不能为空");
        }
        try {
            SimpleDateFormat parser = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
            parser.setTimeZone(BJ_TZ);
            parser.setLenient(false);
            Date d = parser.parse(day.trim());
            if (d == null) {
                throw new IllegalArgumentException("无效日期：" + day);
            }
            Calendar cal = Calendar.getInstance(BJ_TZ);
            cal.setTime(d);
            return cal;
        } catch (IllegalArgumentException ex) {
            throw ex;
        } catch (Exception ex) {
            throw new IllegalArgumentException("无效日期格式：" + day);
        }
    }

    static String yearOf(String day) {
        Calendar cal = parseDayCal(day);
        return String.format(Locale.US, "%04d", cal.get(Calendar.YEAR));
    }

    static String monthFolderOf(String day) {
        Calendar cal = parseDayCal(day);
        int month = cal.get(Calendar.MONTH) + 1;
        return String.format(Locale.US, "%02d月", month);
    }

    static String daysAgo(String anchorDay, int offset) {
        Calendar cal = parseDayCal(anchorDay);
        cal.add(Calendar.DAY_OF_MONTH, -offset);
        return formatDay(cal.getTimeInMillis(), BJ_TZ);
    }

    static List<String> recentPastDays(String anchorDay, int count) {
        List<String> days = new ArrayList<String>();
        if (count <= 0) return days;
        for (int i = count; i >= 1; i--) {
            days.add(daysAgo(anchorDay, i));
        }
        return days;
    }

    static String weekStartDay(String day) {
        Calendar cal = parseDayCal(day);
        while (cal.get(Calendar.DAY_OF_WEEK) != Calendar.MONDAY) {
            cal.add(Calendar.DAY_OF_MONTH, -1);
        }
        return formatDay(cal.getTimeInMillis(), BJ_TZ);
    }

    static String weekEndDay(String day) {
        Calendar cal = parseDayCal(weekStartDay(day));
        cal.add(Calendar.DAY_OF_MONTH, 6);
        return formatDay(cal.getTimeInMillis(), BJ_TZ);
    }

    static String weekRangeLabel(String weekStartDay) {
        String start = weekStartDay(weekStartDay);
        String end = weekEndDay(start);
        return start.substring(5) + " ~ " + end.substring(5);
    }

    static String formatClock(int hour, int minute) {
        return String.format(Locale.US, "%02d:%02d", clampHour(hour), clampMinute(minute));
    }

    static long startOfDayMillis(String day) {
        Calendar cal = parseDayCal(day);
        cal.set(Calendar.HOUR_OF_DAY, 0);
        cal.set(Calendar.MINUTE, 0);
        cal.set(Calendar.SECOND, 0);
        cal.set(Calendar.MILLISECOND, 0);
        return cal.getTimeInMillis();
    }

    static String formatNextRunDescription(
            String mode, int hour, int minute, int intervalMinutes, long nowMs) {
        if (MODE_OFF.equals(mode)) {
            return "仅手动同步（不自动触发）";
        }
        if (MODE_INTERVAL.equals(mode)) {
            return "每 " + clampIntervalMinutes(intervalMinutes) + " 分钟自动汇总并同步";
        }
        long delayMs = millisUntilNextDaily(nowMs, hour, minute, BJ_TZ);
        long nextAt = nowMs + delayMs;
        String today = todayDay(nowMs);
        String nextDay = formatDay(nextAt, BJ_TZ);
        String dayPrefix = today.equals(nextDay) ? "今日" : "明日 (" + nextDay + ")";
        return "每天 " + formatClock(hour, minute) + " 自动同步（下次：" + dayPrefix + " " + formatClock(hour, minute) + "）";
    }
}
