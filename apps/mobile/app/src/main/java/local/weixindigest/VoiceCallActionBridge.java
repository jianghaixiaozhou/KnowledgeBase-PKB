package local.weixindigest;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Bridges real-time voice calls with ArkMind's live Todos, AI Suggestions, and Markdown Knowledge Base:
 * 1. Injects current active daily/weekly todos + pending desktop AI suggestions into call context.
 * 2. Parses and executes silent <ARK_ACTIONS>[...]</ARK_ACTIONS> blocks returned by the assistant
 *    so users can discuss real-life progress and mutate todos/suggestions hands-free.
 * 3. Automatically archives completed voice calls as structured Markdown under raw/sources/知识通话/.
 */
final class VoiceCallActionBridge {

    static final class ActionParseResult {
        final String cleanReply;
        final List<String> executedBadges;
        final VoiceCallVisualStage.VisualSpec visualSpec;

        ActionParseResult(
                String cleanReply,
                List<String> executedBadges,
                VoiceCallVisualStage.VisualSpec visualSpec) {
            this.cleanReply = cleanReply == null ? "" : cleanReply;
            this.executedBadges = executedBadges == null ? new ArrayList<String>() : executedBadges;
            this.visualSpec = visualSpec;
        }
    }

    interface OnTodosMutatedListener {
        void onTodosMutated(int changeCount, String summary);
    }

    private static volatile OnTodosMutatedListener sMutationListener;

    static void setOnTodosMutatedListener(OnTodosMutatedListener listener) {
        sMutationListener = listener;
    }

    private static void notifyTodosMutated(final int changeCount, final String summary) {
        final OnTodosMutatedListener l = sMutationListener;
        if (l == null || changeCount <= 0) return;
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override
            public void run() {
                try {
                    l.onTodosMutated(changeCount, summary);
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private VoiceCallActionBridge() {}

    static String buildLiveTodoAndSuggestionContext(Context ctx) {
        Context appCtx = ctx.getApplicationContext();
        String today = SyncScheduler.todayDay(System.currentTimeMillis());
        String weekKey = SyncScheduler.weekStartDay(today);
        EventQueue eq = EventQueue.get(appCtx);
        AppConfig cfg = AppConfig.get(appCtx);

        StringBuilder sb = new StringBuilder();
        try {
            List<EventQueue.TodoItem> activeAll = eq.listAllActiveTodos();
            if (!activeAll.isEmpty()) {
                sb.append("【当前全部活跃待办事项】\n");
                for (int i = 0; i < activeAll.size() && i < 25; i++) {
                    EventQueue.TodoItem t = activeAll.get(i);
                    String tag = EventQueue.TodoItem.SCOPE_WEEKLY.equals(t.scope) ? "本周待办" : ("待办 " + t.targetKey);
                    sb.append("- [").append(tag).append(" id=").append(t.id).append("] ")
                            .append(t.title).append("（状态：").append(statusZh(t.status)).append("）");
                    if (t.note != null && !t.note.trim().isEmpty()) {
                        sb.append(" 备注：").append(t.note.trim());
                    }
                    sb.append("\n");
                }
            }
        } catch (Throwable ignored) {
        }

        try {
            String rawSug = cfg.getCachedDesktopSuggestionsJson();
            if (rawSug != null && !rawSug.trim().isEmpty()) {
                JSONArray rawArr = new JSONArray(rawSug);
                JSONArray overlaid = cfg.overlayLocalHandledSuggestions(rawArr);
                StringBuilder sugSb = new StringBuilder();
                int count = 0;
                for (int i = 0; i < overlaid.length() && count < 10; i++) {
                    JSONObject o = overlaid.optJSONObject(i);
                    if (o == null) continue;
                    String st = o.optString("status", "pending");
                    if (!"pending".equalsIgnoreCase(st) && !"open".equalsIgnoreCase(st) && !st.isEmpty()) {
                        continue;
                    }
                    String id = o.optString("id", "");
                    String title = o.optString("title", "").trim();
                    String action = o.optString("suggestedAction", o.optString("action", "")).trim();
                    String reason = o.optString("reason", o.optString("summary", "")).trim();
                    if (title.isEmpty() && action.isEmpty()) continue;
                    sugSb.append("- [AI小建议 id=").append(id).append("] ")
                            .append(title.isEmpty() ? action : title);
                    if (!action.isEmpty() && !action.equals(title)) {
                        sugSb.append("（建议动作：").append(action).append("）");
                    }
                    if (!reason.isEmpty()) {
                        sugSb.append(" 依据：").append(reason.length() > 80 ? reason.substring(0, 80) + "…" : reason);
                    }
                    sugSb.append("\n");
                    count++;
                }
                if (sugSb.length() > 0) {
                    sb.append("【当前待确认的 AI 小建议】\n").append(sugSb);
                }
            }
        } catch (Throwable ignored) {
        }

        return sb.toString().trim();
    }

    static String buildVisualProtocolInstruction() {
        return "【可视化动画卡片指令】在口语回答末尾，请尽量附带一个简短的静默JSON卡片块（系统会渲染成动态PPT/流程图/图表/星图，不会念出来），"
                + "按最适合当前内容的方式从以下5种type中选1种：\n"
                + "<ARK_VISUAL>{\"type\":\"slide\",\"title\":\"精炼标题\",\"points\":[{\"label\":\"关键点\",\"detail\":\"一句话说明\"}]}</ARK_VISUAL>\n"
                + "或 type=\"timeline\"（steps:[{title,detail,state:\"done|active|todo\"}]）\n"
                + "或 type=\"metrics\"（items:[{label,value,percent:0-100}]）\n"
                + "或 type=\"compare\"（leftTitle,rightTitle,rows:[{topic,left,right}]）\n"
                + "或 type=\"graph\"（center,nodes:[{label,detail}]）\n"
                + "确保 JSON 合法、文字简短清晰（每项不超过22字）。";
    }

    static String buildActionProtocolInstruction() {
        return "【可执行待办与AI建议指令】如果用户在对话中明确告知了某件待办的真实进展（如已完成、正在做、延期、不需要做了）、"
                + "要求新增或修改待办、或者明确采纳/拒绝/暂缓某条 AI 小建议，请在你的口语回答末尾额外附带一个静默指令块"
                + "（系统会自动执行并隐藏，不要在口语里念出标签）：\n"
                + "<ARK_ACTIONS>[{\"op\":\"set_todo_status\",\"id\":\"待办id或标题\",\"status\":\"completed|in_progress|delayed|closed_unnecessary|not_started\"},"
                + "{\"op\":\"add_todo\",\"scope\":\"daily|weekly\",\"title\":\"新待办标题\",\"note\":\"可选备注\"},"
                + "{\"op\":\"update_todo\",\"id\":\"待办id或标题\",\"title\":\"修改后标题\",\"note\":\"修改后备注\"},"
                + "{\"op\":\"handle_suggestion\",\"id\":\"建议id或标题\",\"status\":\"accepted|rejected|deferred\",\"addToTodo\":true}]</ARK_ACTIONS>\n"
                + "若本轮只是普通问答无需修改任何待办或建议，则不要输出 <ARK_ACTIONS> 标签。";
    }

    static ActionParseResult parseAndExecuteActions(Context ctx, String rawReply) {
        if (rawReply == null) {
            return new ActionParseResult("", new ArrayList<String>(), null);
        }
        String working = rawReply;
        VoiceCallVisualStage.VisualSpec visualSpec = null;

        // 1. Extract & strip <ARK_VISUAL>...</ARK_VISUAL>
        int vStart = working.indexOf("<ARK_VISUAL>");
        if (vStart >= 0) {
            int vEnd = working.indexOf("</ARK_VISUAL>", vStart);
            String vJson;
            if (vEnd > vStart) {
                vJson = working.substring(vStart + "<ARK_VISUAL>".length(), vEnd).trim();
                working = (working.substring(0, vStart) + " " + working.substring(vEnd + "</ARK_VISUAL>".length())).trim();
            } else {
                vJson = working.substring(vStart + "<ARK_VISUAL>".length()).trim();
                working = working.substring(0, vStart).trim();
            }
            visualSpec = VoiceCallVisualStage.parseVisualJson(vJson);
        }

        // 2. Extract & execute <ARK_ACTIONS>...</ARK_ACTIONS>
        List<String> badges = new ArrayList<String>();
        int start = working.indexOf("<ARK_ACTIONS>");
        if (start >= 0) {
            int end = working.indexOf("</ARK_ACTIONS>", start);
            String jsonStr;
            if (end > start) {
                jsonStr = working.substring(start + "<ARK_ACTIONS>".length(), end).trim();
                working = (working.substring(0, start) + " " + working.substring(end + "</ARK_ACTIONS>".length())).trim();
            } else {
                jsonStr = working.substring(start + "<ARK_ACTIONS>".length()).trim();
                working = working.substring(0, start).trim();
            }
            try {
                if (jsonStr.startsWith("```")) {
                    int nl = jsonStr.indexOf('\n');
                    if (nl > 0) jsonStr = jsonStr.substring(nl + 1).trim();
                    if (jsonStr.endsWith("```")) jsonStr = jsonStr.substring(0, jsonStr.length() - 3).trim();
                }
                JSONArray arr = new JSONArray(jsonStr);
                if (arr.length() > 0) {
                    executeActionArray(ctx.getApplicationContext(), arr, badges);
                }
            } catch (Throwable ignored) {
            }
        }
        return new ActionParseResult(working.trim(), badges, visualSpec);
    }

    private static void executeActionArray(final Context appCtx, JSONArray arr, List<String> badges) {
        String today = SyncScheduler.todayDay(System.currentTimeMillis());
        String weekKey = SyncScheduler.weekStartDay(today);
        EventQueue eq = EventQueue.get(appCtx);
        AppConfig cfg = AppConfig.get(appCtx);
        boolean mutated = false;

        List<EventQueue.TodoItem> allActive = new ArrayList<EventQueue.TodoItem>();
        try {
            allActive.addAll(eq.listAllActiveTodos());
        } catch (Throwable ignored) {
        }

        for (int i = 0; i < arr.length(); i++) {
            JSONObject act = arr.optJSONObject(i);
            if (act == null) continue;
            String op = act.optString("op", "").trim().toLowerCase(Locale.US);
            try {
                if ("add_todo".equals(op)) {
                    String title = act.optString("title", "").trim();
                    if (title.isEmpty()) continue;
                    String scopeRaw = act.optString("scope", "daily").trim().toLowerCase(Locale.US);
                    String scope = "weekly".equals(scopeRaw)
                            ? EventQueue.TodoItem.SCOPE_WEEKLY : EventQueue.TodoItem.SCOPE_DAILY;
                    String targetKey = EventQueue.TodoItem.SCOPE_WEEKLY.equals(scope) ? weekKey : today;
                    String note = act.optString("note", "").trim();
                    String norm = TodoPlanner.normalizeTitle(title);
                    eq.addTodo(scope, targetKey, title, norm, note, EventQueue.TodoItem.ORIGIN_MANUAL, today);
                    badges.add("＋ 新增" + ("weekly".equals(scopeRaw) ? "本周" : "今日") + "待办：" + title);
                    mutated = true;
                } else if ("set_todo_status".equals(op)) {
                    String idOrTitle = act.optString("id", act.optString("title", "")).trim();
                    String status = act.optString("status", "").trim();
                    if (idOrTitle.isEmpty() || status.isEmpty()) continue;
                    EventQueue.TodoItem match = findMatchingTodo(allActive, idOrTitle);
                    if (match != null) {
                        String normStatus = EventQueue.TodoItem.normalizeStatus(status);
                        eq.setTodoStatus(match.id, normStatus);
                        if (EventQueue.TodoItem.STATUS_CLOSED_UNNECESSARY.equals(normStatus)) {
                            cfg.addSuppressedTodo(match.title);
                        }
                        badges.add("✓ 待办「" + match.title + "」→ " + statusZh(normStatus));
                        mutated = true;
                    }
                } else if ("update_todo".equals(op)) {
                    String idOrTitle = act.optString("id", "").trim();
                    String newTitle = act.optString("title", "").trim();
                    String newNote = act.optString("note", "").trim();
                    EventQueue.TodoItem match = findMatchingTodo(allActive, idOrTitle.isEmpty() ? newTitle : idOrTitle);
                    if (match != null) {
                        String finalTitle = newTitle.isEmpty() ? match.title : newTitle;
                        String finalNote = newNote.isEmpty() ? match.note : newNote;
                        eq.updateTodo(match.id, finalTitle, TodoPlanner.normalizeTitle(finalTitle), finalNote);
                        badges.add("✎ 已更新待办：" + finalTitle);
                        mutated = true;
                    }
                } else if ("handle_suggestion".equals(op)) {
                    String idOrTitle = act.optString("id", act.optString("title", "")).trim();
                    String status = act.optString("status", "accepted").trim().toLowerCase(Locale.US);
                    if ("dismissed".equals(status) || "ignore".equals(status)) status = "rejected";
                    boolean addToTodo = act.optBoolean("addToTodo", "accepted".equals(status));
                    JSONObject sug = findMatchingSuggestion(cfg, idOrTitle);
                    if (sug != null) {
                        String sid = sug.optString("id", "");
                        String stitle = sug.optString("title", "").trim();
                        String sact = sug.optString("suggestedAction", sug.optString("action", "")).trim();
                        String displayTitle = !stitle.isEmpty() ? stitle : sact;
                        cfg.recordHandledDesktopSuggestion(sid, status, stitle, sact);
                        if ("accepted".equals(status) && addToTodo && !displayTitle.isEmpty()) {
                            eq.addTodo(
                                    EventQueue.TodoItem.SCOPE_DAILY,
                                    today,
                                    displayTitle,
                                    TodoPlanner.normalizeTitle(displayTitle),
                                    "来自语音通话采纳 AI 建议",
                                    EventQueue.TodoItem.ORIGIN_MANUAL,
                                    today);
                            badges.add("✓ 已采纳 AI 建议并加入待办：" + displayTitle);
                        } else if ("rejected".equals(status)) {
                            badges.add("✕ 已取消 AI 建议：" + displayTitle);
                        } else {
                            badges.add("⏱ 已暂缓 AI 建议：" + displayTitle);
                        }
                        mutated = true;
                    }
                }
            } catch (Throwable ignored) {
            }
        }

        if (mutated) {
            String firstSummary = badges.isEmpty() ? "已更新待办清单" : badges.get(0);
            notifyTodosMutated(badges.size(), firstSummary);
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        ArkMindSyncBridge.syncTodos(appCtx);
                        notifyTodosMutated(badges.size(), firstSummary);
                    } catch (Throwable ignored) {
                    }
                }
            }, "ArkMindVoiceTodoSync").start();
        }
    }

    private static EventQueue.TodoItem findMatchingTodo(List<EventQueue.TodoItem> list, String idOrTitle) {
        if (list == null || idOrTitle == null || idOrTitle.trim().isEmpty()) return null;
        String needle = idOrTitle.trim();
        for (EventQueue.TodoItem t : list) {
            if (needle.equals(t.id)) return t;
        }
        String normNeedle = TodoPlanner.normalizeTitle(needle);
        for (EventQueue.TodoItem t : list) {
            if (t.title != null && (t.title.equalsIgnoreCase(needle)
                    || t.title.contains(needle) || needle.contains(t.title))) {
                return t;
            }
            if (!normNeedle.isEmpty() && t.normTitle != null
                    && (t.normTitle.contains(normNeedle) || normNeedle.contains(t.normTitle))) {
                return t;
            }
        }
        return null;
    }

    private static JSONObject findMatchingSuggestion(AppConfig cfg, String idOrTitle) {
        if (idOrTitle == null || idOrTitle.trim().isEmpty()) return null;
        String needle = idOrTitle.trim();
        try {
            String rawSug = cfg.getCachedDesktopSuggestionsJson();
            if (rawSug == null || rawSug.trim().isEmpty()) return null;
            JSONArray arr = cfg.overlayLocalHandledSuggestions(new JSONArray(rawSug));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                if (needle.equals(o.optString("id", ""))) return o;
            }
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String t = o.optString("title", "");
                String a = o.optString("suggestedAction", o.optString("action", ""));
                if ((!t.isEmpty() && (t.contains(needle) || needle.contains(t)))
                        || (!a.isEmpty() && (a.contains(needle) || needle.contains(a)))) {
                    return o;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * Automatically archives the voice call conversation as a structured Markdown file:
     * - Local backup under files/voice_calls/
     * - Today's VoiceStore timeline entry
     * - Knowledge Base upload under raw/sources/知识通话/YYYY-MM/YYYY-MM-DD_HHmm_知识通话.md
     */
    /**
     * Automatically reconciles the user's Todo list and AI Suggestions after every voice call ends,
     * extracting any status changes, completions, cancellations, edits, or new tasks implied by the
     * user's latest feedback during the conversation so the user never has to maintain todos manually.
     */
    static void reconcileTodosAfterCallAsync(Context ctx, final List<VoiceCallEngine.CallTurn> turns) {
        if (turns == null || turns.isEmpty()) return;
        final Context appCtx = ctx.getApplicationContext();
        final List<VoiceCallEngine.CallTurn> snapshot = new ArrayList<VoiceCallEngine.CallTurn>(turns);

        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String currentCtx = buildLiveTodoAndSuggestionContext(appCtx);
                    StringBuilder convSb = new StringBuilder();
                    StringBuilder alreadySb = new StringBuilder();
                    for (int i = 0; i < snapshot.size(); i++) {
                        VoiceCallEngine.CallTurn t = snapshot.get(i);
                        convSb.append("用户：").append(t.userText).append("\n");
                        convSb.append("助手：").append(t.assistantText).append("\n");
                        if (t.actionBadges != null) {
                            for (String b : t.actionBadges) {
                                alreadySb.append("- ").append(b).append("\n");
                            }
                        }
                    }

                    String sysPrompt = "你是 ArkMind 待办清单自动对账引擎。请阅读用户刚才与助手的完整对话记录以及当前活跃待办和AI小建议，"
                            + "提取所有根据用户最新反馈应该自动同步到待办清单的变更（包括：已完成、进行中、已延期、不再需要/取消、修改标题或备注、新增待办、以及采纳/拒绝/暂缓AI小建议）。"
                            + "已经执行过的操作不要重复输出。如果对话中没有涉及任何待办或建议变更，请直接返回空数组 []。"
                            + "只输出严格合法的 JSON 数组，不要输出任何解释文字或 Markdown 代码块："
                            + "[{\"op\":\"set_todo_status\",\"id\":\"待办id或标题\",\"status\":\"completed|in_progress|delayed|closed_unnecessary|not_started\"},"
                            + "{\"op\":\"add_todo\",\"scope\":\"daily|weekly\",\"title\":\"新待办标题\",\"note\":\"可选备注\"},"
                            + "{\"op\":\"update_todo\",\"id\":\"待办id或标题\",\"title\":\"新标题\",\"note\":\"新备注\"},"
                            + "{\"op\":\"handle_suggestion\",\"id\":\"建议id或标题\",\"status\":\"accepted|rejected|deferred\",\"addToTodo\":true}]";

                    StringBuilder userSb = new StringBuilder();
                    if (!currentCtx.isEmpty()) {
                        userSb.append(currentCtx).append("\n\n");
                    }
                    if (alreadySb.length() > 0) {
                        userSb.append("【通话中已执行过的操作（勿重复）】\n").append(alreadySb).append("\n");
                    }
                    userSb.append("【本次完整通话记录】\n").append(convSb);

                    String raw = ArkMindSyncBridge.completeQuickJsonPrompt(appCtx, sysPrompt, userSb.toString());
                    if (raw == null || raw.trim().isEmpty()) return;

                    String clean = raw.trim();
                    int l = clean.indexOf('[');
                    int r = clean.lastIndexOf(']');
                    if (l < 0 || r <= l) return;
                    String jsonArrStr = clean.substring(l, r + 1);
                    JSONArray arr = new JSONArray(jsonArrStr);
                    if (arr.length() == 0) return;

                    List<String> badges = new ArrayList<String>();
                    executeActionArray(appCtx, arr, badges);
                } catch (Throwable ignored) {
                }
            }
        }, "ArkMindPostCallReconcile").start();
    }

    private static final Object ARCHIVE_LOCK = new Object();
    private static final String SYNC_QUEUE_PREFS = "arkmind_voice_call_sync_queue";
    private static final String KEY_PENDING_DAYS = "pending_days";
    private static final AtomicBoolean FLUSH_IN_FLIGHT = new AtomicBoolean(false);
    private static volatile ConnectivityManager.NetworkCallback sNetworkCallback;

    static void archiveCallMarkdownAsync(
            Context ctx, final List<VoiceCallEngine.CallTurn> turns, final long callStartMs) {
        if (turns == null || turns.isEmpty()) return;
        final Context appCtx = ctx.getApplicationContext();
        final List<VoiceCallEngine.CallTurn> snapshot = new ArrayList<VoiceCallEngine.CallTurn>(turns);

        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    long now = System.currentTimeMillis();
                    long effectiveStart = callStartMs > 0 ? callStartMs : now;
                    String day = VoiceStore.todayString();

                    // 1. Append session into today's dedicated daily JSON & render merged daily Markdown.
                    //    Strictly isolated from VoiceStore (all-day audio recording / 语音日记).
                    synchronized (ARCHIVE_LOCK) {
                        JSONArray sessions = loadDailySessionsLocked(appCtx, day);
                        JSONObject sessionObj = buildSessionJson(effectiveStart, now, snapshot);
                        sessions.put(sessionObj);
                        saveDailySessionsLocked(appCtx, day, sessions);

                        String mergedMd = buildMergedDailyMarkdown(day, sessions, now);
                        writeUtf8File(getDailyMarkdownFile(appCtx, day), mergedMd);
                        enqueuePendingDayLocked(appCtx, day);
                    }

                    // 2. Immediately push today's merged Markdown to Desktop (or WebDAV fallback).
                    //    If offline / unreachable, keep in persistent queue and auto-flush on reconnect.
                    boolean allSynced = flushPendingVoiceCallsSync(appCtx);
                    if (!allSynced) {
                        UploadJob.scheduleVoiceCallFlush(appCtx);
                        ensureNetworkRetryWatcher(appCtx);
                    }
                } catch (Throwable ignored) {
                }
            }
        }, "ArkMindVoiceCallArchive").start();
    }

    static int pendingVoiceCallSyncCount(Context ctx) {
        if (ctx == null) return 0;
        synchronized (ARCHIVE_LOCK) {
            return getPendingDaysLocked(ctx.getApplicationContext()).size();
        }
    }

    static void flushPendingVoiceCallsAsync(Context ctx) {
        if (ctx == null) return;
        final Context appCtx = ctx.getApplicationContext();
        if (pendingVoiceCallSyncCount(appCtx) <= 0) return;
        ensureNetworkRetryWatcher(appCtx);
        new Thread(new Runnable() {
            @Override
            public void run() {
                boolean allDone = flushPendingVoiceCallsSync(appCtx);
                if (!allDone) {
                    UploadJob.scheduleVoiceCallFlush(appCtx);
                }
            }
        }, "ArkMindVoiceCallFlush").start();
    }

    static boolean flushPendingVoiceCallsSync(Context ctx) {
        if (ctx == null) return true;
        final Context appCtx = ctx.getApplicationContext();
        if (!FLUSH_IN_FLIGHT.compareAndSet(false, true)) {
            return pendingVoiceCallSyncCount(appCtx) == 0;
        }
        try {
            List<String> days;
            synchronized (ARCHIVE_LOCK) {
                days = new ArrayList<String>(getPendingDaysLocked(appCtx));
            }
            if (days.isEmpty()) {
                unregisterNetworkRetryWatcher(appCtx);
                return true;
            }
            Collections.sort(days);

            AppConfig cfg = AppConfig.get(appCtx);
            boolean allOk = true;
            for (String day : days) {
                String md;
                synchronized (ARCHIVE_LOCK) {
                    md = readUtf8File(getDailyMarkdownFile(appCtx, day));
                    if (md == null || md.trim().isEmpty()) {
                        JSONArray sessions = loadDailySessionsLocked(appCtx, day);
                        if (sessions.length() == 0) {
                            removePendingDayLocked(appCtx, day);
                            continue;
                        }
                        md = buildMergedDailyMarkdown(day, sessions, System.currentTimeMillis());
                        writeUtf8File(getDailyMarkdownFile(appCtx, day), md);
                    }
                }

                boolean uploaded = uploadDailyVoiceCallMarkdown(appCtx, cfg, day, md);
                if (uploaded) {
                    synchronized (ARCHIVE_LOCK) {
                        removePendingDayLocked(appCtx, day);
                    }
                } else {
                    allOk = false;
                }
            }

            if (allOk && pendingVoiceCallSyncCount(appCtx) == 0) {
                unregisterNetworkRetryWatcher(appCtx);
                return true;
            }
            ensureNetworkRetryWatcher(appCtx);
            return false;
        } finally {
            FLUSH_IN_FLIGHT.set(false);
        }
    }

    private static boolean uploadDailyVoiceCallMarkdown(
            Context appCtx, AppConfig cfg, String day, String md) {
        boolean uploaded = false;
        String lastErr = "";

        if (cfg.hasDesktopApi()) {
            try {
                String lanDir = SyncPathResolver.resolveLanCategoryDir(
                        cfg.getDesktopLanTargetDir(), SyncPathResolver.CAT_VOICE_CALL);
                String path = ArkMindSyncBridge.uploadDailyViaLan(cfg, day, true, md, lanDir);
                PushLogStore.record(
                        appCtx,
                        day,
                        PushLogStore.CAT_VOICE_CALL,
                        PushLogStore.CH_LAN,
                        true,
                        path != null && !path.isEmpty() ? path : (lanDir + "/" + day + ".md"),
                        "实时同步知识通话日报");
                uploaded = true;
            } catch (Throwable e) {
                lastErr = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            }
        }

        if (!uploaded && cfg.hasWebdav()) {
            try {
                String davDir = SyncPathResolver.resolveWebDavCategoryUrl(
                        cfg.getWebdavUrl(), SyncPathResolver.CAT_VOICE_CALL);
                String relPath = WebDavClient.uploadMarkdown(
                        davDir,
                        cfg.getWebdavUser(),
                        cfg.getWebdavPass(),
                        day,
                        true,
                        md);
                PushLogStore.record(
                        appCtx,
                        day,
                        PushLogStore.CAT_VOICE_CALL,
                        PushLogStore.CH_WEBDAV,
                        true,
                        SyncPathResolver.CAT_VOICE_CALL + "/" + relPath,
                        "WebDAV 同步知识通话日报");
                uploaded = true;
            } catch (Throwable e) {
                lastErr = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
            }
        }

        if (!uploaded && (cfg.hasDesktopApi() || cfg.hasWebdav())) {
            PushLogStore.record(
                    appCtx,
                    day,
                    PushLogStore.CAT_VOICE_CALL,
                    cfg.hasDesktopApi() ? PushLogStore.CH_LAN : PushLogStore.CH_WEBDAV,
                    false,
                    SyncPathResolver.CAT_VOICE_CALL + "/" + day + ".md",
                    "待网络恢复自动补传: " + lastErr);
        }
        return uploaded;
    }

    static void ensureNetworkRetryWatcher(Context ctx) {
        if (ctx == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return;
        final Context appCtx = ctx.getApplicationContext();
        synchronized (ARCHIVE_LOCK) {
            if (sNetworkCallback != null) return;
            try {
                ConnectivityManager cm =
                        (ConnectivityManager) appCtx.getSystemService(Context.CONNECTIVITY_SERVICE);
                if (cm == null) return;
                ConnectivityManager.NetworkCallback cb = new ConnectivityManager.NetworkCallback() {
                    @Override
                    public void onAvailable(Network network) {
                        if (pendingVoiceCallSyncCount(appCtx) > 0) {
                            flushPendingVoiceCallsAsync(appCtx);
                        }
                    }
                };
                cm.registerDefaultNetworkCallback(cb);
                sNetworkCallback = cb;
            } catch (Throwable ignored) {
            }
        }
    }

    private static void unregisterNetworkRetryWatcher(Context ctx) {
        if (ctx == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return;
        synchronized (ARCHIVE_LOCK) {
            if (sNetworkCallback == null) return;
            try {
                ConnectivityManager cm =
                        (ConnectivityManager) ctx.getApplicationContext()
                                .getSystemService(Context.CONNECTIVITY_SERVICE);
                if (cm != null) {
                    cm.unregisterNetworkCallback(sNetworkCallback);
                }
            } catch (Throwable ignored) {
            }
            sNetworkCallback = null;
        }
    }

    private static Set<String> getPendingDaysLocked(Context appCtx) {
        SharedPreferences sp = appCtx.getSharedPreferences(SYNC_QUEUE_PREFS, Context.MODE_PRIVATE);
        Set<String> stored = sp.getStringSet(KEY_PENDING_DAYS, null);
        return stored == null ? new HashSet<String>() : new HashSet<String>(stored);
    }

    private static void enqueuePendingDayLocked(Context appCtx, String day) {
        SharedPreferences sp = appCtx.getSharedPreferences(SYNC_QUEUE_PREFS, Context.MODE_PRIVATE);
        Set<String> next = getPendingDaysLocked(appCtx);
        next.add(day);
        sp.edit().putStringSet(KEY_PENDING_DAYS, next).commit();
    }

    private static void removePendingDayLocked(Context appCtx, String day) {
        SharedPreferences sp = appCtx.getSharedPreferences(SYNC_QUEUE_PREFS, Context.MODE_PRIVATE);
        Set<String> next = getPendingDaysLocked(appCtx);
        if (next.remove(day)) {
            sp.edit().putStringSet(KEY_PENDING_DAYS, next).commit();
        }
    }

    private static File getVoiceCallsDir(Context appCtx) {
        File dir = new File(appCtx.getFilesDir(), "voice_calls");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private static File getDailySessionsFile(Context appCtx, String day) {
        return new File(getVoiceCallsDir(appCtx), day + ".json");
    }

    private static File getDailyMarkdownFile(Context appCtx, String day) {
        return new File(getVoiceCallsDir(appCtx), day + ".md");
    }

    private static JSONArray loadDailySessionsLocked(Context appCtx, String day) {
        String raw = readUtf8File(getDailySessionsFile(appCtx, day));
        if (raw == null || raw.trim().isEmpty()) return new JSONArray();
        try {
            return new JSONArray(raw);
        } catch (Throwable ignored) {
            return new JSONArray();
        }
    }

    private static void saveDailySessionsLocked(Context appCtx, String day, JSONArray sessions) {
        writeUtf8File(getDailySessionsFile(appCtx, day), sessions.toString());
    }

    private static JSONObject buildSessionJson(
            long startMs, long endMs, List<VoiceCallEngine.CallTurn> turns) {
        JSONObject obj = new JSONObject();
        try {
            long mins = Math.max(1L, Math.round(Math.max(0L, endMs - startMs) / 60000.0));
            obj.put("startMs", startMs);
            obj.put("endMs", endMs);
            obj.put("durationMinutes", mins);
            JSONArray tArr = new JSONArray();
            for (VoiceCallEngine.CallTurn t : turns) {
                JSONObject to = new JSONObject();
                to.put("timestampMs", t.timestampMs);
                to.put("userText", t.userText == null ? "" : t.userText);
                to.put("assistantText", t.assistantText == null ? "" : t.assistantText);
                JSONArray refs = new JSONArray();
                if (t.refTitles != null) {
                    for (String r : t.refTitles) refs.put(r);
                }
                to.put("refTitles", refs);
                JSONArray badges = new JSONArray();
                if (t.actionBadges != null) {
                    for (String b : t.actionBadges) badges.put(b);
                }
                to.put("actionBadges", badges);
                tArr.put(to);
            }
            obj.put("turns", tArr);
        } catch (Throwable ignored) {
        }
        return obj;
    }

    private static String buildMergedDailyMarkdown(String day, JSONArray sessions, long updatedMs) {
        SimpleDateFormat hhmm = new SimpleDateFormat("HH:mm", Locale.CHINA);
        SimpleDateFormat fullFmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA);

        int sessionCount = sessions.length();
        int totalTurns = 0;
        long totalMins = 0L;
        List<String> allActions = new ArrayList<String>();

        for (int s = 0; s < sessionCount; s++) {
            JSONObject sess = sessions.optJSONObject(s);
            if (sess == null) continue;
            totalMins += Math.max(1L, sess.optLong("durationMinutes", 1L));
            JSONArray tArr = sess.optJSONArray("turns");
            if (tArr == null) continue;
            totalTurns += tArr.length();
            for (int i = 0; i < tArr.length(); i++) {
                JSONObject to = tArr.optJSONObject(i);
                if (to == null) continue;
                JSONArray badges = to.optJSONArray("actionBadges");
                if (badges != null) {
                    for (int j = 0; j < badges.length(); j++) {
                        String b = badges.optString(j, "").trim();
                        if (!b.isEmpty()) allActions.add(b);
                    }
                }
            }
        }

        StringBuilder sb = new StringBuilder();
        sb.append("---\n");
        sb.append("type: voice-call\n");
        sb.append("category: ").append(SyncPathResolver.CAT_VOICE_CALL).append("\n");
        sb.append("date: ").append(day).append("\n");
        sb.append("sessions: ").append(sessionCount).append("\n");
        sb.append("turns: ").append(totalTurns).append("\n");
        sb.append("duration_minutes: ").append(totalMins).append("\n");
        sb.append("updated_at: \"").append(fullFmt.format(new Date(updatedMs))).append("\"\n");
        sb.append("tags: [知识通话, 语音对话, 个人知识库]\n");
        sb.append("---\n\n");
        sb.append("# 知识通话 · ").append(day).append("\n\n");

        if (!allActions.isEmpty()) {
            sb.append("## 今日通话执行的待办与建议更新\n\n");
            for (String a : allActions) {
                sb.append("- ").append(a).append("\n");
            }
            sb.append("\n");
        }

        for (int s = 0; s < sessionCount; s++) {
            JSONObject sess = sessions.optJSONObject(s);
            if (sess == null) continue;
            long startMs = sess.optLong("startMs", updatedMs);
            long mins = Math.max(1L, sess.optLong("durationMinutes", 1L));
            JSONArray tArr = sess.optJSONArray("turns");
            int tLen = tArr != null ? tArr.length() : 0;

            sb.append("## 第 ").append(s + 1).append(" 次通话（")
                    .append(hhmm.format(new Date(startMs)))
                    .append(" · ").append(mins).append(" 分钟 · ")
                    .append(tLen).append(" 轮）\n\n");

            if (tArr == null) continue;
            for (int i = 0; i < tLen; i++) {
                JSONObject to = tArr.optJSONObject(i);
                if (to == null) continue;
                long ts = to.optLong("timestampMs", startMs);
                sb.append("### 第 ").append(i + 1).append(" 轮（")
                        .append(hhmm.format(new Date(ts))).append("）\n\n");
                sb.append("- **我**：").append(to.optString("userText", "")).append("\n");
                sb.append("- **ArkMind**：").append(to.optString("assistantText", "")).append("\n");

                JSONArray refs = to.optJSONArray("refTitles");
                if (refs != null && refs.length() > 0) {
                    sb.append("- **命中知识文件**：");
                    for (int j = 0; j < refs.length(); j++) {
                        if (j > 0) sb.append("、");
                        sb.append("`").append(refs.optString(j, "")).append("`");
                    }
                    sb.append("\n");
                }
                JSONArray badges = to.optJSONArray("actionBadges");
                if (badges != null && badges.length() > 0) {
                    sb.append("- **实时执行**：");
                    for (int j = 0; j < badges.length(); j++) {
                        if (j > 0) sb.append("；");
                        sb.append(badges.optString(j, ""));
                    }
                    sb.append("\n");
                }
                sb.append("\n");
            }
        }
        return sb.toString();
    }

    private static String readUtf8File(File file) {
        if (file == null || !file.exists()) return null;
        FileInputStream fis = null;
        try {
            fis = new FileInputStream(file);
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = fis.read(buf)) >= 0) {
                baos.write(buf, 0, n);
            }
            return new String(baos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (fis != null) {
                try {
                    fis.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static void writeUtf8File(File file, String content) {
        if (file == null || content == null) return;
        FileOutputStream fos = null;
        try {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            fos = new FileOutputStream(file);
            fos.write(content.getBytes(StandardCharsets.UTF_8));
        } catch (Throwable ignored) {
        } finally {
            if (fos != null) {
                try {
                    fos.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    private static String statusZh(String status) {
        String s = EventQueue.TodoItem.normalizeStatus(status);
        if (EventQueue.TodoItem.STATUS_COMPLETED.equals(s)) return "已完成";
        if (EventQueue.TodoItem.STATUS_IN_PROGRESS.equals(s)) return "进行中";
        if (EventQueue.TodoItem.STATUS_DELAYED.equals(s)) return "已延期";
        if (EventQueue.TodoItem.STATUS_INCOMPLETE.equals(s)) return "未完成";
        if (EventQueue.TodoItem.STATUS_PENDING_CONFIRM.equals(s)) return "待确认";
        if (EventQueue.TodoItem.STATUS_CLOSED_UNNECESSARY.equals(s)) return "已关闭/不需要";
        return "未开始";
    }
}
