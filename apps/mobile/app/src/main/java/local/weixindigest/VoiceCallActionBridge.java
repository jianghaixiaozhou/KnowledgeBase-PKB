package local.weixindigest;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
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
                    String day = VoiceStore.todayString();
                    SimpleDateFormat hmFmt = new SimpleDateFormat("HH-mm", Locale.CHINA);
                    SimpleDateFormat hmColonFmt = new SimpleDateFormat("HH:mm", Locale.CHINA);
                    String timeSlug = hmFmt.format(new Date(callStartMs > 0 ? callStartMs : now));
                    String timeLabel = hmColonFmt.format(new Date(callStartMs > 0 ? callStartMs : now));
                    String fileSlug = day + "_" + timeSlug + "_知识通话";

                    String md = buildCallMarkdown(day, timeLabel, snapshot, now - callStartMs);

                    // 1. Save local backup Markdown
                    try {
                        File dir = new File(appCtx.getFilesDir(), "voice_calls");
                        if (!dir.exists()) dir.mkdirs();
                        File out = new File(dir, fileSlug + ".md");
                        FileOutputStream fos = new FileOutputStream(out);
                        fos.write(md.getBytes(StandardCharsets.UTF_8));
                        fos.close();
                    } catch (Throwable ignored) {
                    }

                    // 2. Save concise entry to today's VoiceStore timeline
                    try {
                        int durMs = (int) Math.max(1000L, now - callStartMs);
                        StringBuilder vsb = new StringBuilder();
                        vsb.append("【知识通话归档（共 ").append(snapshot.size()).append(" 轮 · ")
                                .append(SyncPathResolver.CAT_VOICE_CALL).append("）】\n");
                        for (int i = 0; i < snapshot.size(); i++) {
                            VoiceCallEngine.CallTurn t = snapshot.get(i);
                            vsb.append("问：").append(t.userText).append("\n");
                            vsb.append("答：").append(t.assistantText);
                            if (i < snapshot.size() - 1) vsb.append("\n");
                        }
                        VoiceStore.Segment seg = VoiceStore.addPendingSegment(
                                appCtx, day, now, durMs, null, true, SyncPathResolver.CAT_VOICE_CALL, false);
                        VoiceStore.markTranscribed(
                                appCtx, day, seg.id, vsb.toString(), "voice-call", "知识通话", false);
                    } catch (Throwable ignored) {
                    }

                    // 3. Upload Markdown to Personal Knowledge Base (raw/sources/知识通话/)
                    AppConfig cfg = AppConfig.get(appCtx);
                    boolean uploaded = false;
                    if (cfg.hasDesktopApi()) {
                        try {
                            String lanDir = SyncPathResolver.resolveLanCategoryDir(
                                    cfg.getDesktopLanTargetDir(), SyncPathResolver.CAT_VOICE_CALL);
                            ArkMindSyncBridge.uploadDailyViaLan(cfg, fileSlug, true, md, lanDir);
                            uploaded = true;
                        } catch (Throwable ignored) {
                        }
                    }
                    if (!uploaded && cfg.hasWebdav()) {
                        try {
                            String davDir = SyncPathResolver.resolveWebDavCategoryUrl(
                                    cfg.getWebdavUrl(), SyncPathResolver.CAT_VOICE_CALL);
                            WebDavClient.uploadMarkdown(
                                    davDir,
                                    cfg.getWebdavUser(),
                                    cfg.getWebdavPass(),
                                    fileSlug,
                                    true,
                                    md);
                        } catch (Throwable ignored) {
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        }, "ArkMindVoiceCallArchive").start();
    }

    private static String buildCallMarkdown(
            String day, String timeLabel, List<VoiceCallEngine.CallTurn> turns, long durationMs) {
        SimpleDateFormat hhmm = new SimpleDateFormat("HH:mm", Locale.CHINA);
        long mins = Math.max(1L, Math.round(Math.max(0L, durationMs) / 60000.0));

        StringBuilder sb = new StringBuilder();
        sb.append("---\n");
        sb.append("type: voice-call\n");
        sb.append("category: ").append(SyncPathResolver.CAT_VOICE_CALL).append("\n");
        sb.append("date: ").append(day).append("\n");
        sb.append("time: \"").append(timeLabel).append("\"\n");
        sb.append("turns: ").append(turns.size()).append("\n");
        sb.append("duration_minutes: ").append(mins).append("\n");
        sb.append("tags: [知识通话, 语音对话, 个人知识库]\n");
        sb.append("---\n\n");
        sb.append("# 知识库实时通话 · ").append(day).append(" ").append(timeLabel).append("\n\n");

        List<String> allActions = new ArrayList<String>();
        for (VoiceCallEngine.CallTurn t : turns) {
            if (t.actionBadges != null) allActions.addAll(t.actionBadges);
        }
        if (!allActions.isEmpty()) {
            sb.append("## 通话中执行的待办与建议更新\n\n");
            for (String a : allActions) {
                sb.append("- ").append(a).append("\n");
            }
            sb.append("\n");
        }

        sb.append("## 对话全文\n\n");
        for (int i = 0; i < turns.size(); i++) {
            VoiceCallEngine.CallTurn t = turns.get(i);
            sb.append("### 第 ").append(i + 1).append(" 轮（")
                    .append(hhmm.format(new Date(t.timestampMs))).append("）\n\n");
            sb.append("- **我**：").append(t.userText).append("\n");
            sb.append("- **ArkMind**：").append(t.assistantText).append("\n");
            if (t.refTitles != null && !t.refTitles.isEmpty()) {
                sb.append("- **命中知识文件**：");
                for (int j = 0; j < t.refTitles.size(); j++) {
                    if (j > 0) sb.append("、");
                    sb.append("`").append(t.refTitles.get(j)).append("`");
                }
                sb.append("\n");
            }
            if (t.actionBadges != null && !t.actionBadges.isEmpty()) {
                sb.append("- **实时执行**：");
                for (int j = 0; j < t.actionBadges.size(); j++) {
                    if (j > 0) sb.append("；");
                    sb.append(t.actionBadges.get(j));
                }
                sb.append("\n");
            }
            sb.append("\n");
        }
        return sb.toString();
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
