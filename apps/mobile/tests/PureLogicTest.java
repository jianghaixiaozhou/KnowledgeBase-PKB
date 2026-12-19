package local.weixindigest;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.LinkedHashSet;
import java.util.concurrent.ConcurrentHashMap;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLServerSocketFactory;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;
import org.json.JSONArray;
import org.json.JSONObject;

public final class PureLogicTest {
    private static int passed = 0;

    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("ASSERTION FAILED: " + msg);
        passed++;
    }

    private static void checkEquals(Object expected, Object actual, String msg) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError("ASSERTION FAILED (" + msg + "): expected=[" + expected + "] actual=[" + actual + "]");
        }
        passed++;
    }

    private static void assertTrue(String msg, boolean cond) {
        check(cond, msg);
    }

    private static void assertEquals(String msg, Object expected, Object actual) {
        checkEquals(expected, actual, msg);
    }

    private static void testSyncSchedulerDates() {
        checkEquals("2026", SyncScheduler.yearOf("2026-11-24"), "yearOf");
        checkEquals("11月", SyncScheduler.monthFolderOf("2026-11-24"), "monthFolderOf 11");
        checkEquals("01月", SyncScheduler.monthFolderOf("2026-01-05"), "monthFolderOf 01");
        checkEquals("2026-11-23", SyncScheduler.daysAgo("2026-11-24", 1), "daysAgo 1");
        checkEquals("2026-10-31", SyncScheduler.daysAgo("2026-11-01", 1), "daysAgo month boundary");

        List<String> past = SyncScheduler.recentPastDays("2026-11-24", 3);
        checkEquals(Arrays.asList("2026-11-21", "2026-11-22", "2026-11-23"), past, "recentPastDays");

        // 2026-11-24 is Tuesday; Monday is 2026-11-23, Sunday is 2026-11-29
        checkEquals("2026-11-23", SyncScheduler.weekStartDay("2026-11-24"), "weekStartDay Tue");
        checkEquals("2026-11-23", SyncScheduler.weekStartDay("2026-11-29"), "weekStartDay Sun");
        checkEquals("2026-11-29", SyncScheduler.weekEndDay("2026-11-24"), "weekEndDay");
        checkEquals("11-23 ~ 11-29", SyncScheduler.weekRangeLabel("2026-11-24"), "weekRangeLabel");
    }

    private static void testWebDavHelpers() throws Exception {
        checkEquals("11%E6%9C%88", WebDavClient.encodePathSegment("11月"), "encodePathSegment");
        checkEquals("2026/11月/2026-11-24.md", WebDavClient.relativeDayPath("2026-11-24", true), "relPath organized");
        checkEquals("2026-11-24.md", WebDavClient.relativeDayPath("2026-11-24", false), "relPath flat");

        URL base = WebDavClient.normalizeDirUrl("https://dav.jianguoyun.com/dav/通知日报");
        URL dayUrl = WebDavClient.resolveDayUrl(base, "2026-11-24", true);
        check(dayUrl.toString().endsWith("/2026/11%E6%9C%88/2026-11-24.md"), "resolveDayUrl encoded: " + dayUrl);

        checkEquals(201, WebDavClient.parseHttpStatusCode("HTTP/1.1 201 Created"), "parse status 201");
        checkEquals(405, WebDavClient.parseHttpStatusCode("HTTP/1.0 405 Method Not Allowed"), "parse status 405");
        checkEquals(-1, WebDavClient.parseHttpStatusCode("INVALID"), "parse status invalid");

        String loopback = "127.124.32.84";
        String loopbackHint = WebDavClient.explainSavedSyncError(loopback);
        check(loopbackHint.contains("手机本机") && loopbackHint.contains("切换网络"),
                "saved loopback error gives a useful next step");
        checkEquals(loopbackHint, WebDavClient.explain(new UnknownHostException(loopback)),
                "new DNS error explains the loopback address");
        checkEquals(loopbackHint, WebDavClient.explain(new SocketTimeoutException("connect to /" + loopback)),
                "new timeout to loopback explains the loopback address");
        checkEquals("WebDAV 认证失败", WebDavClient.explainSavedSyncError("WebDAV 认证失败"),
                "other saved errors retain their text");
        checkEquals("", WebDavClient.explainSavedSyncError(""), "no saved error stays empty");

        check(WebDavClient.isSameOrigin(
                new URL("https://api.github.com/a"), new URL("https://api.github.com/b")), "same origin");
        check(!WebDavClient.isSameOrigin(
                new URL("https://api.github.com/a"), new URL("https://objects.githubusercontent.com/b")), "diff origin");
    }

    private static void testLlmVisionAndText() throws Exception {
        check(LlmClient.isAnthropicProtocol("https://maas.qianwenaiapi.com/apps/anthropic", LlmClient.FORMAT_AUTO), "anthropic auto");
        check(!LlmClient.isAnthropicProtocol("https://openrouter.ai/api/v1", LlmClient.FORMAT_AUTO), "openai auto");

        JSONObject openaiVision = LlmClient.buildVisionRequestBody(
                false,
                "gpt-4o-mini",
                "sys",
                "吃了啥",
                Collections.singletonList(LlmClient.SAMPLE_TINY_JPEG_BASE64),
                500);
        JSONArray oMsgs = openaiVision.optJSONArray("messages");
        checkEquals(2, oMsgs.length(), "openai vision message count");
        JSONArray oContent = oMsgs.getJSONObject(1).optJSONArray("content");
        checkEquals("text", oContent.getJSONObject(0).optString("type"), "openai part0 text");
        checkEquals("image_url", oContent.getJSONObject(1).optString("type"), "openai part1 image_url");
        check(oContent.getJSONObject(1).optJSONObject("image_url").optString("url")
                .startsWith("data:image/jpeg;base64,"), "openai data url");

        JSONObject anthropicVision = LlmClient.buildVisionRequestBody(
                true,
                "claude-sonnet",
                "sys",
                "吃了啥",
                Collections.singletonList(LlmClient.SAMPLE_TINY_JPEG_BASE64),
                500);
        checkEquals("sys", anthropicVision.optString("system"), "anthropic vision system");
        JSONArray aContent = anthropicVision.optJSONArray("messages").getJSONObject(0).optJSONArray("content");
        checkEquals("image", aContent.getJSONObject(0).optString("type"), "anthropic part0 image");
        checkEquals("base64", aContent.getJSONObject(0).optJSONObject("source").optString("type"), "anthropic base64");
        checkEquals("text", aContent.getJSONObject(1).optString("type"), "anthropic part1 text");

        checkEquals("hello", LlmClient.stripCodeFences("```markdown\nhello\n```"), "stripCodeFences");
    }

    private static void testAppUpdater() throws Exception {
        check(AppUpdater.compareVersionNames("3.0.1", "3.0") > 0, "semver 3.0.1 > 3.0");
        check(AppUpdater.compareVersionNames("v3.1", "3.0") > 0, "semver v3.1 > 3.0");
        checkEquals(0, AppUpdater.compareVersionNames("3.0.0", "3.0"), "semver 3.0.0 == 3.0");

        check(AppUpdater.isNewer(6, "3.1", 5, "3.0"), "isNewer code");
        check(!AppUpdater.isNewer(5, "3.0", 5, "3.0"), "isNewer equal");
        check(AppUpdater.isNewer(0, "v3.1", 5, "3.0"), "isNewer github tag without code");

        checkEquals("https://dav.jianguoyun.com/dav/%E6%97%A5%E8%BF%B9%E6%9B%B4%E6%96%B0/",
                AppUpdater.inferDefaultWebdavUpdateUrl("https://dav.jianguoyun.com/dav/%E9%80%9A%E7%9F%A5%E6%97%A5%E6%8A%A5/"),
                "inferDefaultWebdavUpdateUrl");
        checkEquals("https://dav.jianguoyun.com/dav/%E8%88%9F%E6%8A%A5%E6%9B%B4%E6%96%B0/",
                AppUpdater.inferLegacyWebdavUpdateUrl("https://dav.jianguoyun.com/dav/%E9%80%9A%E7%9F%A5%E6%97%A5%E6%8A%A5/"),
                "inferLegacyWebdavUpdateUrl");

        String latestJson = "{\"versionCode\":8,\"versionName\":\"3.3\",\"apkFile\":\"riji-v3.3.apk\",\"sha256\":\"ABCD\",\"changelog\":\"fix\"}";
        AppUpdater.UpdateInfo davInfo = AppUpdater.parseLatestJson(
                latestJson, "https://dav.jianguoyun.com/dav/update/latest.json", "Basic xyz");
        checkEquals(8L, davInfo.versionCode, "latest.json versionCode");
        checkEquals("https://dav.jianguoyun.com/dav/update/riji-v3.3.apk", davInfo.downloadUrl, "latest.json url");
        checkEquals("abcd", davInfo.sha256, "latest.json sha lowercase");

        String ghJson = "{\"tag_name\":\"v3.3\",\"body\":\"versionCode: 8\\nNew release\",\"assets\":[{\"name\":\"日迹.apk\",\"url\":\"https://api.github.com/repos/u/r/releases/assets/123\",\"browser_download_url\":\"https://github.com/u/r/releases/download/v3.3/app.apk\"}]}";
        AppUpdater.UpdateInfo ghPriv = AppUpdater.parseGithubReleaseJson(ghJson, "pat_secret");
        checkEquals(8L, ghPriv.versionCode, "gh private versionCode");
        checkEquals("3.3", ghPriv.versionName, "gh versionName");
        checkEquals("https://api.github.com/repos/u/r/releases/assets/123", ghPriv.downloadUrl, "gh private asset url");
        checkEquals("application/octet-stream", ghPriv.acceptHeader, "gh private accept header");
        checkEquals("Bearer pat_secret", ghPriv.authHeader, "gh private auth header");

        AppUpdater.UpdateInfo ghPub = AppUpdater.parseGithubReleaseJson(ghJson, "");
        checkEquals("https://github.com/u/r/releases/download/v3.3/app.apk", ghPub.downloadUrl, "gh public browser url");
        checkEquals(null, ghPub.authHeader, "gh public no auth");
    }

    private static void testTodoPlanner() throws Exception {
        String n1 = TodoPlanner.normalizeTitle("- [x] **张总**：提交 247 环境验收报告！");
        String n2 = TodoPlanner.normalizeTitle("张总 提交247环境验收报告");
        checkEquals(n1, n2, "normalizeTitle strips checkbox and punctuation");

        Set<String> blocked = new LinkedHashSet<String>();
        blocked.add(n1);
        check(TodoPlanner.isDuplicateTitle(TodoPlanner.normalizeTitle("提交247环境验收报告"), blocked), "dup containment");
        check(!TodoPlanner.isDuplicateTitle(TodoPlanner.normalizeTitle("购买周三下午高铁票"), blocked), "distinct todo");

        String olderMd = "# 日迹 · 2026-11-22\n\n## 要紧的\n- [ ] 完成 247 部署验收\n- [ ] 核对海化车间字典\n\n## 完整收发明细\n- [ ] 群聊转发广告\n";
        String newerMd = "# 日迹 · 2026-11-23\n\n## 今日待办\n- [x] **完成 247 部署验收**\n- [ ] 跟进模型超时排查\n";

        List<String> checked = TodoPlanner.extractCheckedItemsFromMarkdown(newerMd);
        checkEquals(1, checked.size(), "checked count");
        check(checked.get(0).contains("完成 247 部署验收"), "checked item extracted");

        List<TodoPlanner.DayDigest> digests = Arrays.asList(
                new TodoPlanner.DayDigest("2026-11-22", olderMd),
                new TodoPlanner.DayDigest("2026-11-23", newerMd));
        TodoPlanner.PlanOutput fallback = TodoPlanner.buildLocalFallbackPlan(
                digests, Collections.<String>emptyList());
        // Must NOT regenerate "完成 247 部署验收" because newerMd has it [x], and must NOT touch raw section
        boolean foundCompleted = false;
        boolean foundFollowup = false;
        boolean foundRawSpam = false;
        for (TodoPlanner.CandidateTodo c : fallback.dailyTodos) {
            if (c.title.contains("247 部署验收")) foundCompleted = true;
            if (c.title.contains("跟进模型超时排查")) foundFollowup = true;
            if (c.title.contains("群聊转发广告")) foundRawSpam = true;
        }
        check(!foundCompleted, "fallback must skip completed [x] todo");
        check(foundFollowup, "fallback must include open todo");
        check(!foundRawSpam, "fallback must ignore raw details section");

        String llmReply = "```json\n{\"auto_completed_ids\":[\"id-1\"],\"daily_todos\":[{\"title\":\"整理周会材料\",\"note\":\"下午3点前\",\"source_days\":\"2026-11-23\"}],\"weekly_todos\":[{\"title\":\"完成端侧自动升级发布\",\"note\":\"本周五前\",\"source_days\":\"2026-11-21~23\"}]}\n```";
        TodoPlanner.PlanOutput parsed = TodoPlanner.parseTodoLlmResponse(llmReply);
        checkEquals(Collections.singletonList("id-1"), parsed.autoCompletedIds, "parse auto_completed_ids");
        checkEquals(1, parsed.dailyTodos.size(), "parse dailyTodos");
        checkEquals("整理周会材料", parsed.dailyTodos.get(0).title, "daily title");
        checkEquals(1, parsed.weeklyTodos.size(), "parse weeklyTodos");
    }

    private static void testPhotoNoteProcessor() throws Exception {
        checkEquals(EventQueue.PhotoNoteRecord.CAT_WORK,
                EventQueue.PhotoNoteRecord.normalizeCategory("work"), "photo cat work");
        checkEquals(EventQueue.PhotoNoteRecord.CAT_WORK,
                EventQueue.PhotoNoteRecord.normalizeCategory(" 工作/会议 "), "photo cat zh work");
        checkEquals(EventQueue.PhotoNoteRecord.CAT_DOC,
                EventQueue.PhotoNoteRecord.normalizeCategory("资料/摘录"), "photo cat zh doc");
        checkEquals(EventQueue.PhotoNoteRecord.CAT_RECEIPT,
                EventQueue.PhotoNoteRecord.normalizeCategory("发票收据"), "photo cat zh receipt");
        checkEquals(EventQueue.PhotoNoteRecord.CAT_MEMO,
                EventQueue.PhotoNoteRecord.normalizeCategory("unknown"), "photo cat fallback memo");
        checkEquals("工作/会议", EventQueue.PhotoNoteRecord.categoryLabel("work"), "cat label work");
        checkEquals("随记", EventQueue.PhotoNoteRecord.categoryShortLabel("memo"), "cat short memo");

        List<String> points = PhotoNoteProcessor.splitKeyPoints(
                "- 第一条要点\n1. 第二条要点\n• 第三条\n  \n* -12.5 度温度");
        checkEquals(4, points.size(), "splitKeyPoints count");
        checkEquals("第一条要点", points.get(0), "splitKeyPoints dash");
        checkEquals("第二条要点", points.get(1), "splitKeyPoints numbered");
        checkEquals("第三条", points.get(2), "splitKeyPoints bullet");
        checkEquals("-12.5 度温度", points.get(3), "splitKeyPoints keeps negative number");
        checkEquals("第一条要点\n第二条要点\n第三条\n-12.5 度温度",
                PhotoNoteProcessor.joinKeyPoints(points), "joinKeyPoints");

        String sysPrompt = PhotoNoteProcessor.buildPhotoSystemPrompt();
        check(sysPrompt.contains("work|doc|receipt|memo"), "photo system prompt categories");
        String userPromptAuto = PhotoNoteProcessor.buildPhotoUserPrompt(PhotoNoteProcessor.CATEGORY_AUTO, "重点看下日期");
        check(userPromptAuto.contains("自动归类"), "photo user prompt auto");
        check(userPromptAuto.contains("重点看下日期"), "photo user prompt note");
        String userPromptWork = PhotoNoteProcessor.buildPhotoUserPrompt(EventQueue.PhotoNoteRecord.CAT_WORK, "");
        check(userPromptWork.contains("工作/会议"), "photo user prompt explicit cat");

        String fencedJson = "```json\n"
                + "{\"category\":\"work\",\"title\":\"247联调评审白板\","
                + "\"summary\":\"明确本周五前完成接口联调与压测验收。\","
                + "\"key_points\":[\"- 负责人：张工与陈工\",\"1. 联调环境：247 测试集群\",\"负责人：张工与陈工\"],"
                + "\"action_items\":[\"周五前提交247验收报告\"]}\n```";
        PhotoNoteProcessor.AnalysisResult autoRes = PhotoNoteProcessor.parseAnalysisResponse(
                fencedJson, PhotoNoteProcessor.CATEGORY_AUTO);
        checkEquals(EventQueue.PhotoNoteRecord.CAT_WORK, autoRes.category, "parsed auto category");
        checkEquals("247联调评审白板", autoRes.title, "parsed title");
        check(autoRes.summary.contains("接口联调"), "parsed summary");
        checkEquals(2, autoRes.keyPoints.size(), "keyPoints deduplicated and cleaned");
        checkEquals("负责人：张工与陈工", autoRes.keyPoints.get(0), "keyPoint bullet stripped");
        checkEquals(1, autoRes.actionItems.size(), "actionItems parsed");

        PhotoNoteProcessor.AnalysisResult overrideRes = PhotoNoteProcessor.parseAnalysisResponse(
                fencedJson, EventQueue.PhotoNoteRecord.CAT_DOC);
        checkEquals(EventQueue.PhotoNoteRecord.CAT_DOC, overrideRes.category, "explicit category overrides model");

        String noTitleJson = "{\"category\":\"receipt\",\"key_points\":[\"火车票 128 元，上海虹桥至杭州东\"]}";
        PhotoNoteProcessor.AnalysisResult derivedRes = PhotoNoteProcessor.parseAnalysisResponse(
                noTitleJson, PhotoNoteProcessor.CATEGORY_AUTO);
        checkEquals("火车票 128 元，上海虹桥至杭州东", derivedRes.summary, "derived summary from keyPoint");
        check(!derivedRes.title.isEmpty(), "derived title non-empty");

        String plainFallback = "# 仪器参数表\n- 型号 XJ-200\n额定功率 500W";
        PhotoNoteProcessor.AnalysisResult plainRes = PhotoNoteProcessor.parseAnalysisResponse(
                plainFallback, EventQueue.PhotoNoteRecord.CAT_DOC);
        checkEquals(EventQueue.PhotoNoteRecord.CAT_DOC, plainRes.category, "plain fallback keeps category");
        checkEquals("仪器参数表", plainRes.title, "plain fallback title");
        check(plainRes.summary.contains("XJ-200"), "plain fallback summary");

        boolean emptyRejected = false;
        try {
            PhotoNoteProcessor.parseAnalysisResponse("   \n  ", PhotoNoteProcessor.CATEGORY_AUTO);
        } catch (java.io.IOException expected) {
            emptyRejected = true;
        }
        check(emptyRejected, "empty vision response rejected");
    }

    private static void testDigestFormatter() {
        long ts = 1795492800000L; // 2026-11-24 morning
        List<EventQueue.MealRecord> meals = Collections.singletonList(
                new EventQueue.MealRecord("m1", "2026-11-24", ts, EventQueue.MealRecord.MEAL_BREAKFAST,
                        "全麦三明治 1 份、黑咖啡 1 杯（约 380 kcal）", "少糖", "gpt-4o-mini", ts));
        List<EventQueue.PhotoNoteRecord> photoNotes = Collections.singletonList(
                new EventQueue.PhotoNoteRecord(
                        "p1",
                        "2026-11-24",
                        ts,
                        EventQueue.PhotoNoteRecord.CAT_WORK,
                        "项目 #2026 [重点] 评审",
                        "结论 *确认* 完成。",
                        "条目1 [待核]\n条目2 #标签",
                        "白板拍照",
                        "gpt-4o-mini",
                        ts));
        List<EventQueue.TodoItem> dailyTodos = Arrays.asList(
                new EventQueue.TodoItem("t1", "daily", "2026-11-24", "提交海化接口文档", "提交海化接口文档",
                        "发给陈兆瑞", EventQueue.TodoItem.STATUS_OPEN, EventQueue.TodoItem.ORIGIN_AI, "2026-11-23", ts, ts, 0),
                new EventQueue.TodoItem("t2", "daily", "2026-11-24", "确认测试账号", "确认测试账号",
                        "", EventQueue.TodoItem.STATUS_DONE, EventQueue.TodoItem.ORIGIN_MANUAL, "手动", ts, ts, ts));
        List<EventQueue.TodoItem> weeklyTodos = Collections.singletonList(
                new EventQueue.TodoItem("w1", "weekly", "2026-11-23", "推进知识抽取联调", "推进知识抽取联调",
                        "本周五前", EventQueue.TodoItem.STATUS_OPEN, EventQueue.TodoItem.ORIGIN_AI, "2026-11-22", ts, ts, 0));

        String photoSec = DigestFormatter.buildPhotoNoteSection(photoNotes);
        check(photoSec.contains("## 日常小计"), "buildPhotoNoteSection heading");
        check(photoSec.contains("### [工作/会议] 项目 \\#2026 \\[重点\\] 评审"), "photo title escaped");
        check(photoSec.contains("结论 \\*确认\\* 完成。"), "photo summary escaped");
        check(photoSec.contains("- 条目1 \\[待核\\]"), "photo detail1 escaped");
        check(photoSec.contains("- 条目2 \\#标签"), "photo detail2 escaped");
        check(photoSec.contains("- 备注：白板拍照"), "photo note included");

        String baseMd = "# 日迹 · 2026-11-24 周二\n\n## 每日总结\n一切正常。\n\n## 统计\n- 通知总计 3 条\n";
        String once = DigestFormatter.upsertDailySections(baseMd, "2026-11-24", meals, photoNotes, dailyTodos, weeklyTodos);
        String twice = DigestFormatter.upsertDailySections(once, "2026-11-24", meals, photoNotes, dailyTodos, weeklyTodos);
        checkEquals(once, twice, "upsertDailySections idempotent");
        check(once.contains("## 今日待办"), "has todo section");
        check(once.contains("- [ ] **提交海化接口文档**"), "has open daily todo");
        check(once.contains("- [x] **确认测试账号**"), "has done daily todo");
        check(once.contains("### 本周待办"), "has weekly section");
        check(once.contains("## 日常小计"), "has photo note section");
        check(once.contains("## 今日饮食"), "has meal section");
        check(once.contains("**早餐**"), "has meal label");
        check(once.contains("- 饮食记录 1 条｜日常小计 1 条｜当日待办 2 条（已完成 1 条）"), "has updated stat line");
        int idxTodo = once.indexOf("## 今日待办");
        int idxPhoto = once.indexOf("## 日常小计");
        int idxMeal = once.indexOf("## 今日饮食");
        check(idxTodo >= 0 && idxTodo < idxPhoto && idxPhoto < idxMeal, "section ordering todo < photo < meal");

        // Legacy ## 拍照记录 section is upgraded cleanly to ## 日常小计 on upsert
        String legacyBase = "# 日迹 · 2026-11-24 周二\n\n## 拍照记录\n### 旧条\n旧内容\n\n## 统计\n- 通知总计 1 条\n- 拍照记录 1 条\n";
        String migrated = DigestFormatter.upsertDailySections(legacyBase, "2026-11-24", meals, photoNotes, dailyTodos, weeklyTodos);
        check(!migrated.contains("## 拍照记录"), "legacy photo section heading replaced");
        check(!migrated.contains("- 拍照记录 "), "legacy photo stat line replaced");
        check(migrated.contains("## 日常小计"), "upgraded daily note heading present");

        String noNotifMd = DigestFormatter.renderNoNotificationMarkdown(
                "2026-11-24", Collections.singletonList("微信"), meals, photoNotes, dailyTodos, weeklyTodos);
        check(noNotifMd.startsWith("# 日迹 · "), "noNotif uses RiJi title");
        check(!noNotifMd.contains("> 覆盖来源："), "noNotif removes coverage quote");
        check(!noNotifMd.contains("> 说明："), "noNotif removes note quote");
        check(noNotifMd.contains("## 日常小计"), "noNotif includes daily note section");
        check(noNotifMd.contains("日常小计 1 条"), "noNotif includes daily note stat");

        // Removing meals, photoNotes and todos removes sections cleanly
        String cleared = DigestFormatter.upsertDailySections(
                once, "2026-11-24",
                Collections.<EventQueue.MealRecord>emptyList(),
                Collections.<EventQueue.PhotoNoteRecord>emptyList(),
                Collections.<EventQueue.TodoItem>emptyList(),
                Collections.<EventQueue.TodoItem>emptyList());
        check(!cleared.contains("## 今日待办"), "removed todo section");
        check(!cleared.contains("## 日常小计"), "removed photo section");
        check(!cleared.contains("## 今日饮食"), "removed meal section");
        check(!cleared.contains("- 饮食记录 "), "removed extra stat line");
        check(!cleared.contains("- 日常小计 "), "removed photo stat line");
        check(cleared.contains("## 每日总结"), "preserved summary section");

        String fp1 = DigestFormatter.computeFingerprint(
                Collections.singletonList("wechat"), true, "m", true,
                Collections.<DigestFormatter.Item>emptyList(),
                Collections.<EventQueue.MealRecord>emptyList(),
                Collections.<EventQueue.PhotoNoteRecord>emptyList(),
                Collections.<EventQueue.TodoItem>emptyList(),
                Collections.<EventQueue.TodoItem>emptyList());
        String fp2 = DigestFormatter.computeFingerprint(
                Collections.singletonList("wechat"), true, "m", true,
                Collections.<DigestFormatter.Item>emptyList(),
                meals, photoNotes, dailyTodos, weeklyTodos);
        String fp3 = DigestFormatter.computeFingerprint(
                Collections.singletonList("wechat"), true, "m", true,
                Collections.<DigestFormatter.Item>emptyList(),
                meals, Collections.<EventQueue.PhotoNoteRecord>emptyList(), dailyTodos, weeklyTodos);
        check(!fp1.equals(fp2), "fingerprint changes when records change");
        check(!fp2.equals(fp3), "fingerprint changes when photoNotes change");
    }

    private static void testLiveLoopbackTlsWebDavAndRedirectAuthStrip(String keytoolExe) throws Exception {
        File tmpDir = new File(System.getProperty("java.io.tmpdir"), "zb-tls-test-" + System.nanoTime());
        if (!tmpDir.mkdirs()) throw new IllegalStateException("mkdir failed");
        File ksFile = new File(tmpDir, "test.p12");
        try {
            Process p = new ProcessBuilder(
                    keytoolExe, "-genkeypair", "-alias", "srv",
                    "-keystore", ksFile.getAbsolutePath(), "-storetype", "PKCS12",
                    "-storepass", "changeit", "-keyalg", "RSA", "-keysize", "2048",
                    "-validity", "10", "-dname", "CN=localhost",
                    "-ext", "SAN=dns:localhost,ip:127.0.0.1")
                    .redirectErrorStream(true)
                    .start();
            try (InputStream ki = p.getInputStream()) {
                byte[] skip = new byte[1024];
                while (ki.read(skip) != -1) {
                }
            }
            if (p.waitFor() != 0) throw new IllegalStateException("keytool failed");

            KeyStore ks = KeyStore.getInstance("PKCS12");
            try (FileInputStream fis = new FileInputStream(ksFile)) {
                ks.load(fis, "changeit".toCharArray());
            }
            KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            kmf.init(ks, "changeit".toCharArray());
            TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
            tmf.init(ks);

            SSLContext ctx = SSLContext.getInstance("TLS");
            ctx.init(kmf.getKeyManagers(), tmf.getTrustManagers(), null);
            HttpsURLConnection.setDefaultSSLSocketFactory(ctx.getSocketFactory());

            final Set<String> collections = ConcurrentHashMap.newKeySet();
            collections.add("/dav/日报/");
            final Map<String, byte[]> files = new ConcurrentHashMap<String, byte[]>();
            final List<String> targetSeenAuth = Collections.synchronizedList(new ArrayList<String>());
            final List<String> uploadRequests = Collections.synchronizedList(new ArrayList<String>());

            SSLServerSocketFactory ssf = ctx.getServerSocketFactory();
            final SSLServerSocket primarySrv = (SSLServerSocket) ssf.createServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
            final SSLServerSocket cdnSrv = (SSLServerSocket) ssf.createServerSocket(0, 50);
            final int cdnPort = cdnSrv.getLocalPort();

            Thread t1 = startHttpLoop(primarySrv, new HttpHandler() {
                @Override
                public void handle(String method, String path, Map<String, String> headers, byte[] body, OutputStream out) throws Exception {
                    String decoded = java.net.URLDecoder.decode(path, "UTF-8");
                    if ("MKCOL".equals(method)) {
                        uploadRequests.add(method);
                        String norm = decoded.endsWith("/") ? decoded : (decoded + "/");
                        if (collections.contains(norm)) {
                            writeResp(out, "405 Method Not Allowed", "text/plain", new byte[0], null);
                        } else {
                            collections.add(norm);
                            writeResp(out, "201 Created", "text/plain", new byte[0], null);
                        }
                    } else if ("PUT".equals(method)) {
                        uploadRequests.add(method);
                        String parent = decoded.substring(0, decoded.lastIndexOf('/') + 1);
                        if (!WebDavClient.basicAuthHeader("u", "p").equals(headers.get("authorization"))) {
                            writeResp(out, "401 Unauthorized", "text/plain", new byte[0], null);
                        } else if (!collections.contains(parent)) {
                            writeResp(out, "409 Conflict", "text/plain", new byte[0], null);
                        } else {
                            files.put(decoded, body);
                            writeResp(out, "201 Created", "text/plain", new byte[0], null);
                        }
                    } else if ("GET".equals(method)) {
                        if ("/redirect-to-cdn".equals(decoded)) {
                            writeResp(out, "302 Found", "text/plain", new byte[0],
                                    "Location: https://localhost:" + cdnPort + "/asset.bin\r\n");
                        } else {
                            byte[] data = files.get(decoded);
                            if (data == null) writeResp(out, "404 Not Found", "text/plain", new byte[0], null);
                            else writeResp(out, "200 OK", "text/markdown; charset=utf-8", data, null);
                        }
                    }
                }
            });

            Thread t2 = startHttpLoop(cdnSrv, new HttpHandler() {
                @Override
                public void handle(String method, String path, Map<String, String> headers, byte[] body, OutputStream out) throws Exception {
                    targetSeenAuth.add(headers.containsKey("authorization") ? headers.get("authorization") : "NONE");
                    writeResp(out, "200 OK", "application/octet-stream", "APKDATA".getBytes(StandardCharsets.UTF_8), null);
                }
            });

            try {
                int pPort = primarySrv.getLocalPort();
                String davUrl = "https://127.0.0.1:" + pPort + "/dav/日报/";
                String rel = WebDavClient.uploadMarkdown(
                        davUrl, "u", "p", "2026-11-24", true, "# 日迹 · 2026-11-24\n测试内容\n");
                checkEquals("2026/11月/2026-11-24.md", rel, "live upload relPath");
                check(collections.contains("/dav/日报/2026/"), "MKCOL created year dir");
                check(collections.contains("/dav/日报/2026/11月/"), "MKCOL created month dir");

                checkEquals(Arrays.asList("PUT", "MKCOL", "MKCOL", "PUT"), uploadRequests,
                        "missing year/month directories are created after the first PUT reports a conflict");
                uploadRequests.clear();
                WebDavClient.uploadMarkdown(
                        davUrl, "u", "p", "2026-11-24", true, "# 日迹 · 2026-11-24\n第二次\n");
                checkEquals(Collections.singletonList("PUT"), uploadRequests,
                        "existing year/month directories upload without MKCOL");

                uploadRequests.clear();
                try {
                    WebDavClient.uploadMarkdown(
                            davUrl, "u", "wrong", "2026-12-01", true, "# 测试\n");
                    throw new AssertionError("invalid credentials must fail");
                } catch (java.io.IOException ex) {
                    check(WebDavClient.explain(ex).contains("HTTP 401"), "authentication failure remains visible");
                }
                checkEquals(Collections.singletonList("PUT"), uploadRequests,
                        "authentication failure does not attempt directory creation");

                String downloaded = WebDavClient.downloadDayMarkdown(davUrl, "u", "p", "2026-11-24", true);
                check(downloaded != null && downloaded.contains("第二次"), "live downloadDayMarkdown");

                // Redirect from 127.0.0.1 -> localhost (different host!) MUST strip Authorization
                File dlFile = new File(tmpDir, "dl.bin");
                String sha = WebDavClient.downloadToFile(
                        new URL("https://127.0.0.1:" + pPort + "/redirect-to-cdn"),
                        "Bearer secret-token",
                        "application/octet-stream",
                        dlFile,
                        null);
                checkEquals(1, targetSeenAuth.size(), "cdn hit once");
                checkEquals("NONE", targetSeenAuth.get(0), "Authorization stripped across host redirect");
                check(sha.length() == 64, "downloadToFile returned sha256");

                // Hostname mismatch against SAN (127.0.0.2 vs SAN 127.0.0.1) must fail TLS verification
                boolean hostnameRejected = false;
                try {
                    WebDavClient.mkcolHttps(
                            new URL("https://127.0.0.2:" + cdnPort + "/dav/bad/"), "u", "p");
                } catch (javax.net.ssl.SSLException expected) {
                    hostnameRejected = true;
                }
                check(hostnameRejected, "MKCOL rejects SAN hostname mismatch");
            } finally {
                primarySrv.close();
                cdnSrv.close();
                t1.join(2000);
                t2.join(2000);
            }
        } finally {
            deleteRec(tmpDir);
        }
    }

    interface HttpHandler {
        void handle(String method, String path, Map<String, String> headers, byte[] body, OutputStream out) throws Exception;
    }

    private static Thread startHttpLoop(final SSLServerSocket srv, final HttpHandler handler) {
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                while (!srv.isClosed()) {
                    try (SSLSocket sock = (SSLSocket) srv.accept()) {
                        InputStream in = sock.getInputStream();
                        OutputStream out = sock.getOutputStream();
                        String reqLine = readLine(in);
                        if (reqLine == null || reqLine.isEmpty()) continue;
                        String[] parts = reqLine.split(" ");
                        String method = parts[0];
                        String path = parts[1];
                        Map<String, String> headers = new java.util.HashMap<String, String>();
                        int contentLen = 0;
                        String line;
                        while ((line = readLine(in)) != null && !line.isEmpty()) {
                            int colon = line.indexOf(':');
                            if (colon > 0) {
                                String k = line.substring(0, colon).trim().toLowerCase();
                                String v = line.substring(colon + 1).trim();
                                headers.put(k, v);
                                if ("content-length".equals(k)) {
                                    contentLen = Integer.parseInt(v);
                                }
                            }
                        }
                        byte[] body = new byte[contentLen];
                        int read = 0;
                        while (read < contentLen) {
                            int n = in.read(body, read, contentLen - read);
                            if (n < 0) break;
                            read += n;
                        }
                        handler.handle(method, path, headers, body, out);
                    } catch (Exception ignored) {
                    }
                }
            }
        });
        t.setDaemon(true);
        t.start();
        return t;
    }

    private static String readLine(InputStream in) throws Exception {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') break;
            if (b != '\r') baos.write(b);
        }
        if (b == -1 && baos.size() == 0) return null;
        return new String(baos.toByteArray(), StandardCharsets.US_ASCII);
    }

    private static void writeResp(OutputStream out, String status, String ctype, byte[] body, String extraHeaders) throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append("HTTP/1.1 ").append(status).append("\r\n");
        sb.append("Content-Type: ").append(ctype).append("\r\n");
        sb.append("Content-Length: ").append(body.length).append("\r\n");
        if (extraHeaders != null) sb.append(extraHeaders);
        sb.append("Connection: close\r\n\r\n");
        out.write(sb.toString().getBytes(StandardCharsets.US_ASCII));
        if (body.length > 0) out.write(body);
        out.flush();
    }

    private static void deleteRec(File f) {
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) {
                for (File c : children) deleteRec(c);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    private static void testWeatherClient() throws Exception {
        checkEquals("晴", WeatherClient.wmoCodeToChinese(0), "wmo 0");
        checkEquals("多云", WeatherClient.wmoCodeToChinese(2), "wmo 2");
        checkEquals("小雨", WeatherClient.wmoCodeToChinese(61), "wmo 61");
        checkEquals("雷阵雨", WeatherClient.wmoCodeToChinese(95), "wmo 95");
        checkEquals("未知", WeatherClient.wmoCodeToChinese(999), "wmo unknown");

        String geoJson = "{\"results\":[{\"name\":\"济南\",\"admin1\":\"山东\",\"country\":\"中国\",\"latitude\":36.6683,\"longitude\":116.9972},{\"name\":\"Tokyo\",\"admin1\":\"Tokyo\",\"country\":\"Japan\",\"latitude\":35.6895,\"longitude\":139.6917}]}";
        List<WeatherClient.CityResult> cities = WeatherClient.parseGeocodingJson(geoJson);
        checkEquals(2, cities.size(), "geocoding count");
        checkEquals("济南 · 山东", cities.get(0).displayLabel(), "city display China");
        checkEquals("Tokyo (Japan)", cities.get(1).displayLabel(), "city display foreign");

        String forecastJson = "{\"current\":{\"time\":\"2026-11-25T08:30\",\"temperature_2m\":9.0,\"relative_humidity_2m\":48,\"weather_code\":2,\"wind_speed_10m\":12.4},"
                + "\"daily\":{\"time\":[\"2026-11-23\",\"2026-11-24\",\"2026-11-25\"],"
                + "\"weather_code\":[0,1,2],"
                + "\"temperature_2m_max\":[12.0,13.5,14.0],"
                + "\"temperature_2m_min\":[2.0,3.0,4.0],"
                + "\"precipitation_sum\":[0.0,0.0,0.5],"
                + "\"wind_speed_10m_max\":[10.0,11.0,15.0]}}";
        WeatherClient.WeatherSnapshot snap = WeatherClient.parseForecastJson(
                forecastJson, "2026-11-25", "济南", 1795566600000L);
        checkEquals("2026-11-25", snap.day, "forecast matched day");
        checkEquals(2, snap.weatherCode, "forecast weather code");
        checkEquals("多云", snap.conditionText, "forecast condition");
        checkEquals(48, snap.humidity, "forecast humidity");
        String summary = WeatherClient.formatWeatherSummary(snap);
        check(summary.contains("济南 · 多云"), "summary city condition");
        check(summary.contains("4°C ~ 14°C"), "summary temp range");
        check(summary.contains("当前 9°C"), "summary current temp");
        check(summary.contains("湿度 48%"), "summary humidity");
        check(summary.contains("降水 0.5 mm"), "summary precip");
    }

    private static void testStepTracker() {
        long dayStart = SyncScheduler.startOfDayMillis("2026-11-25");
        long nowMorning = dayStart + 8L * 3600L * 1000L;

        // First boot today -> trusts rawTotal
        StepTracker.StepUpdate firstTodayBoot = StepTracker.computeStepUpdate(
                null, "2026-11-25", 1200L, nowMorning, 2L * 3600L * 1000L);
        checkEquals(1200L, firstTodayBoot.currentDaySteps, "first sample booted today");
        checkEquals(null, firstTodayBoot.closedDayOrNull, "no closed day on first sample");

        // First boot yesterday -> baseline starts at 0
        StepTracker.StepUpdate firstOldBoot = StepTracker.computeStepUpdate(
                null, "2026-11-25", 9000L, nowMorning, 36L * 3600L * 1000L);
        checkEquals(0L, firstOldBoot.currentDaySteps, "first sample booted yesterday resets baseline");

        // Normal increment on same day
        StepTracker.StepUpdate inc = StepTracker.computeStepUpdate(
                firstTodayBoot.nextState, "2026-11-25", 2600L, nowMorning + 3600_000L, 3L * 3600L * 1000L);
        checkEquals(2600L, inc.currentDaySteps, "same day increment");

        // Reboot mid-day (sensor counter drops from 2600 to 350)
        StepTracker.StepUpdate rebooted = StepTracker.computeStepUpdate(
                inc.nextState, "2026-11-25", 350L, nowMorning + 7200_000L, 600_000L);
        checkEquals(2950L, rebooted.currentDaySteps, "same day reboot preserves accumulated steps");

        // Next day rollover without reboot (raw 350 -> 950)
        long nextDayMorning = dayStart + 32L * 3600L * 1000L;
        StepTracker.StepUpdate nextDay = StepTracker.computeStepUpdate(
                rebooted.nextState, "2026-11-26", 950L, nextDayMorning, 24L * 3600L * 1000L);
        checkEquals("2026-11-25", nextDay.closedDayOrNull, "rollover closes yesterday");
        checkEquals(2950L, nextDay.closedDaySteps, "rollover closed steps");
        checkEquals(600L, nextDay.currentDaySteps, "rollover new day delta");

        // Multi-day gap without reboot resets baseline cleanly to 0
        long fiveDaysLater = dayStart + 5L * 24L * 3600L * 1000L;
        StepTracker.StepUpdate gapDay = StepTracker.computeStepUpdate(
                nextDay.nextState, "2026-11-30", 8000L, fiveDaysLater, 120L * 3600L * 1000L);
        checkEquals("2026-11-26", gapDay.closedDayOrNull, "gap closes previous recorded day");
        checkEquals(0L, gapDay.currentDaySteps, "gap resets baseline to avoid multi-day dump");
    }

    private static void testPushSectionsAndCleanMarkdown() {
        String sysPrompt = DigestFormatter.buildSystemPrompt();
        check(sysPrompt.contains("日迹"), "system prompt uses RiJi");
        check(sysPrompt.contains("人员信息") && sysPrompt.contains("HH:mm"), "system prompt enforces people & clock");
        check(sysPrompt.contains("## 每日总结"), "system prompt enforces daily summary heading");

        String userPrompt = DigestFormatter.buildUserPrompt(
                "2026-11-25", Collections.singletonList("微信"), "[09:10] 张三 → 我：上午十点评审");
        check(userPrompt.contains("## 每日总结"), "user prompt uses daily summary");
        check(!userPrompt.contains("> 覆盖来源"), "user prompt has no coverage quote");

        String messyAi = "```markdown\n# 舟报 · 2026-11-25\n\n> 覆盖来源：微信\n\n## 今日综述\n上午沟通了项目。\n\n## 今日待办\n- [ ] 假的\n```";
        String normalized = DigestFormatter.normalizeDailySummaryMarkdown(messyAi);
        check(normalized.startsWith("## 每日总结"), "normalized starts with ## 每日总结");
        check(!normalized.contains("# 舟报"), "normalized strips H1");
        check(!normalized.contains("> 覆盖来源"), "normalized strips coverage quote");
        check(!normalized.contains("## 今日待办"), "normalized strips app-managed todo section");
        check(normalized.contains("### 今日综述"), "normalized demotes extra H2");

        long baseTs = SyncScheduler.startOfDayMillis("2026-11-25") + 9L * 3600L * 1000L;
        List<DigestFormatter.Item> items = Arrays.asList(
                new DigestFormatter.Item(baseTs, "wechat", "张三", "张三", "in", "[捂脸]"),
                new DigestFormatter.Item(baseTs + 60_000L, "wechat", "张三", "张三", "in", "10点半在A201核对海化接口文档"),
                new DigestFormatter.Item(baseTs + 120_000L, "wechat", "张三", "我", "out", "好的"),
                new DigestFormatter.Item(baseTs + 180_000L, "ccwork", "研发群", "李工", "in", "已完成247集群联调"));
        String localSum = DigestFormatter.buildLocalDailySummary("2026-11-25", items);
        check(localSum.startsWith("## 每日总结"), "local summary heading");
        check(localSum.contains("09:01") && localSum.contains("张三"), "local summary keeps time and person");
        check(!localSum.contains("[捂脸]"), "local summary filters pure emoji noise");
        check(!localSum.contains("> 说明：AI 总结失败已降级"), "local summary has no degradation banner");

        EventQueue.DailyContext ctx = new EventQueue.DailyContext(
                "2026-11-25", "济南", "济南 · 多云，4°C ~ 14°C", 2, 4.0, 14.0, 9.0, 48, 12.0, 0.0,
                baseTs, 6420, -1, EventQueue.DailyContext.STEP_SRC_SENSOR, baseTs);
        List<EventQueue.MealRecord> meals = Collections.singletonList(
                new EventQueue.MealRecord("m1", "2026-11-25", baseTs, "breakfast", "燕麦牛奶", "", "m", baseTs));
        List<EventQueue.PhotoNoteRecord> photos = Collections.singletonList(
                new EventQueue.PhotoNoteRecord("p1", "2026-11-25", baseTs, "work", "白板记录", "接口确认", "", "", "m", baseTs));
        List<EventQueue.TodoItem> todos = Collections.singletonList(
                new EventQueue.TodoItem("t1", "daily", "2026-11-25", "提交验收", "提交验收", "", "open", "ai", "2026-11-25", baseTs, baseTs, 0));

        DigestFormatter.PushSections allOn = DigestFormatter.PushSections.allEnabled();
        String fullMd = DigestFormatter.assembleDigestMarkdown(
                "2026-11-25", allOn, ctx, localSum, "AI（test）", items, meals, photos, todos, Collections.<EventQueue.TodoItem>emptyList());
        check(fullMd.startsWith("# 日迹 · 2026-11-25"), "fullMd title is RiJi");
        check(!fullMd.contains("> 覆盖来源"), "fullMd has no coverage quote");
        check(!fullMd.contains("AI 总结失败已降级"), "fullMd has no degradation quote");
        check(fullMd.contains("## 天气与身体状况") && fullMd.contains("6,420 步"), "fullMd has weather & steps");
        check(!fullMd.contains("- **睡眠**："), "fullMd without sleep has no sleep line");
        check(fullMd.contains("## 今日待办"), "fullMd has todos");
        check(fullMd.contains("## 每日总结"), "fullMd has daily summary");
        check(fullMd.contains("## 日常小计"), "fullMd has photos");
        check(fullMd.contains("## 今日饮食"), "fullMd has meals");
        check(fullMd.contains("## 完整收发明细"), "fullMd has raw details");
        check(fullMd.contains("## 统计"), "fullMd has stats");

        DigestFormatter.PushSections minimal = new DigestFormatter.PushSections(
                true, false, false, false, false, false, false);
        String minMd = DigestFormatter.assembleDigestMarkdown(
                "2026-11-25", minimal, ctx, localSum, "AI（test）", items, meals, photos, todos, Collections.<EventQueue.TodoItem>emptyList());
        check(minMd.contains("## 每日总结"), "minimal keeps daily summary");
        check(!minMd.contains("## 天气与身体状况"), "minimal excludes weather/body");

        EventQueue.DailyContext sleepCtx = new EventQueue.DailyContext(
                "2026-11-25", "济南", "济南 · 多云，4°C ~ 14°C", 2, 4.0, 14.0, 9.0, 48, 12.0, 0.0,
                baseTs, 6420, 8520, EventQueue.DailyContext.STEP_SRC_WATCH_NOTIF, baseTs,
                452, 85, 82, 250, 108, 12, EventQueue.DailyContext.SLEEP_SRC_WATCH_NOTIF, baseTs,
                68, 98, 310, 5.2, baseTs);
        check(sleepCtx.hasSleep(), "sleep ctx has sleep");
        check(sleepCtx.hasVitals(), "sleep ctx has vitals");
        checkEquals("手表通知", sleepCtx.effectiveStepSourceLabel(), "watch-notif step source label");
        checkEquals("手表通知", sleepCtx.effectiveSleepSourceLabel(), "watch-notif sleep source label");

        List<EventQueue.HealthRecord> healthRecs = Arrays.asList(
                new EventQueue.HealthRecord("h-ongoing", "2026-11-25", baseTs, HealthNotificationParser.CAT_STEPS,
                        EventQueue.HealthRecord.SRC_WATCH_NOTIF, "com.hihonor.health", "今日步数",
                        "今日步数 8,520 步｜消耗 310 千卡", "今日步数 8520 步", "ongoing-steps", baseTs),
                new EventQueue.HealthRecord("h-workout", "2026-11-25", baseTs + 3600_000L, HealthNotificationParser.CAT_WORKOUT,
                        EventQueue.HealthRecord.SRC_WATCH_NOTIF, "com.hihonor.health", "户外跑步",
                        "户外跑步 5.2 公里｜消耗 310 千卡｜心率 148 次/分", "户外跑步 5.2公里", "notif-run", baseTs));

        String sleepMd = DigestFormatter.assembleDigestMarkdown(
                "2026-11-25", allOn, sleepCtx, healthRecs, localSum, "AI（test）",
                items, meals, photos, todos, Collections.<EventQueue.TodoItem>emptyList());
        check(sleepMd.contains("- **睡眠**：7小时32分（评分 85）"), "sleepMd has sleep line");
        check(sleepMd.contains("深睡 1小时22分"), "sleepMd includes sleep breakdown");
        check(sleepMd.contains("- **步数**：8,520 步（手表通知）"), "sleepMd shows watch-notif step source");
        check(sleepMd.contains("- **体征与消耗**：心率 68 次/分｜血氧 98%｜消耗 310 千卡｜距离 5.2 公里"), "sleepMd shows vitals line");
        check(sleepMd.contains("[运动] 户外跑步 5.2 公里"), "sleepMd includes non-ongoing workout record");
        check(!sleepMd.contains("] 今日步数 8,520 步"), "sleepMd skips duplicate ongoing steps bullet");
        check(sleepMd.contains("- 睡眠：7小时32分（评分 85）"), "sleepMd stats has sleep line");
        check(sleepMd.contains("- 身体记录：2 条"), "sleepMd stats has health record count");
        check(!minMd.contains("## 今日待办"), "minimal excludes todos");
        check(!minMd.contains("## 日常小计"), "minimal excludes photos");
        check(!minMd.contains("## 今日饮食"), "minimal excludes meals");
        check(!minMd.contains("## 完整收发明细"), "minimal excludes raw details");
        check(!minMd.contains("## 统计"), "minimal excludes stats");

        String fpAll = DigestFormatter.computeFingerprint(
                Collections.singletonList("wechat"), true, "m", allOn, ctx, "sfp", "AI",
                items, meals, photos, todos, Collections.<EventQueue.TodoItem>emptyList());
        String fpMin = DigestFormatter.computeFingerprint(
                Collections.singletonList("wechat"), true, "m", minimal, ctx, "sfp", "AI",
                items, meals, photos, todos, Collections.<EventQueue.TodoItem>emptyList());
        check(!fpAll.equals(fpMin), "fingerprint changes when push sections change");
        String fpSleep = DigestFormatter.computeFingerprint(
                Collections.singletonList("wechat"), true, "m", allOn, sleepCtx, "sfp", "AI",
                items, meals, photos, todos, Collections.<EventQueue.TodoItem>emptyList());
        check(!fpAll.equals(fpSleep), "fingerprint changes when sleep changes");
        String fpWithHealthRec = DigestFormatter.computeFingerprint(
                Collections.singletonList("wechat"), true, "m", allOn, sleepCtx, healthRecs, "sfp", "AI",
                items, meals, photos, todos, Collections.<EventQueue.TodoItem>emptyList());
        check(!fpSleep.equals(fpWithHealthRec), "fingerprint changes when health records change");
    }

    private static void testHealthNotificationParserAndCatalog() {
        check(SourceCatalog.isHealthPackage("com.hihonor.health", ""), "built-in honor health pkg");
        check(SourceCatalog.isHealthPackage("com.honor.health.global", ""), "built-in honor prefix pkg");
        check(SourceCatalog.isHealthPackage("com.custom.watch", "com.other.app, com.custom.watch"), "custom health pkg");
        check(!SourceCatalog.isHealthPackage("com.tencent.mm", "com.custom.watch"), "wechat is not health pkg");
        check(SourceCatalog.looksLikeHealthPackage("com.oem.sporthealth"), "looksLikeHealthPackage");

        // Ongoing step bar notification
        HealthNotificationParser.ParsedHealth ongoingSteps = HealthNotificationParser.parse(
                "荣耀运动健康", "今日步数：8,520步 | 消耗：312 kcal | 5.8公里", true);
        check(ongoingSteps.relevant, "ongoing steps relevant");
        checkEquals(HealthNotificationParser.CAT_STEPS, ongoingSteps.category, "ongoing steps category");
        checkEquals(8520, ongoingSteps.steps, "ongoing steps count");
        checkEquals(312, ongoingSteps.caloriesKcal, "ongoing calories");
        check(Math.abs(ongoingSteps.distanceKm - 5.8) < 0.01, "ongoing distance");
        check(ongoingSteps.isOngoingStepsOnly, "ongoing steps marked as ongoingStepsOnly");
        checkEquals("ongoing-steps", HealthNotificationParser.buildDedupKey(ongoingSteps, true), "ongoing steps dedupKey");

        // Honor Health real status bar: "2901/12000步 · 锻炼时长8分钟 · 消耗109千卡"
        // Must extract actual steps (2901) NOT target (12000), and classify as ongoing steps NOT workout
        HealthNotificationParser.ParsedHealth honorBarOngoing = HealthNotificationParser.parse(
                "荣耀运动健康", "2901/12000步 · 锻炼时长8分钟 · 消耗109千卡", true);
        check(honorBarOngoing.relevant, "honor bar ongoing relevant");
        checkEquals(2901, honorBarOngoing.steps, "honor bar extracts actual steps not target");
        checkEquals(109, honorBarOngoing.caloriesKcal, "honor bar extracts calories");
        checkEquals(HealthNotificationParser.CAT_STEPS, honorBarOngoing.category, "honor bar category is steps not workout");
        check(honorBarOngoing.isOngoingStepsOnly, "honor bar marked ongoingStepsOnly");
        checkEquals("ongoing-steps", HealthNotificationParser.buildDedupKey(honorBarOngoing, true), "honor bar dedupKey");

        HealthNotificationParser.ParsedHealth honorBarNonOngoing = HealthNotificationParser.parse(
                "荣耀运动健康", "2901/12000步 · 锻炼时长8分钟 · 消耗109千卡", false);
        checkEquals(2901, honorBarNonOngoing.steps, "honor bar non-ongoing extracts actual steps");
        checkEquals(HealthNotificationParser.CAT_STEPS, honorBarNonOngoing.category, "honor bar non-ongoing category is steps");
        check(honorBarNonOngoing.isOngoingStepsOnly, "honor bar non-ongoing deduped as ongoing-steps");

        // Zero steps in fraction "0/12000步" must NOT fall back to denominator 12000
        HealthNotificationParser.ParsedHealth zeroFrac = HealthNotificationParser.parse(
                "荣耀运动健康", "0/12000步 · 锻炼时长0分钟 · 消耗0千卡", true);
        checkEquals(-1, zeroFrac.steps, "zero fraction steps must not grab target 12000");
        check(!zeroFrac.relevant, "zero ongoing bar with no metrics ignored");

        // Split-TextView joined separator between numerator and "/12000步"
        HealthNotificationParser.ParsedHealth splitFrac = HealthNotificationParser.parse(
                "荣耀运动健康", "2901 · /12000步 · 锻炼时长8分钟 · 消耗109千卡", true);
        check(splitFrac.relevant, "split fraction ongoing relevant");
        checkEquals(2901, splitFrac.steps, "split fraction extracts 2901 steps");
        checkEquals(109, splitFrac.caloriesKcal, "split fraction extracts 109 kcal");
        checkEquals(HealthNotificationParser.CAT_STEPS, splitFrac.category, "split fraction category is steps");
        check(splitFrac.isOngoingStepsOnly, "split fraction marked ongoingStepsOnly");

        HealthNotificationParser.ParsedHealth splitZeroFrac = HealthNotificationParser.parse(
                "荣耀运动健康", "0 · /12000步 · 锻炼时长0分钟 · 消耗0千卡", true);
        checkEquals(-1, splitZeroFrac.steps, "split zero fraction ignores target 12000");
        check(!splitZeroFrac.relevant, "split zero fraction ignored");

        HealthNotificationParser.ParsedHealth splitCalOnly = HealthNotificationParser.parse(
                "荣耀运动健康", "消耗 109 千卡 · /12000步", true);
        checkEquals(-1, splitCalOnly.steps, "calories before /12000 must not parse as steps");
        checkEquals(109, splitCalOnly.caloriesKcal, "calories before /12000 still extracted");

        // Exact screenshot repro: Honor Health RemoteViews with spaces and dot separators around "/"
        HealthNotificationParser.ParsedHealth spacedSplitFrac = HealthNotificationParser.parse(
                "5823", "5823 · / · 12000步 · 小走几步，身体更健康", true);
        check(spacedSplitFrac.relevant, "spaced split fraction relevant");
        checkEquals(5823, spacedSplitFrac.steps, "spaced split fraction extracts 5823 steps instead of 12000");
        checkEquals(12000, spacedSplitFrac.stepTarget, "spaced split fraction extracts 12000 stepTarget");
        checkEquals("今日步数", spacedSplitFrac.title, "spaced split fraction normalizes numeric title");
        checkEquals("5823 · / · 12000步 · 小走几步，身体更健康", spacedSplitFrac.rawText,
                "spaced split fraction does not duplicate leading number in rawText");
        checkEquals(HealthNotificationParser.CAT_STEPS, spacedSplitFrac.category,
                "spaced split fraction category is steps");
        check(spacedSplitFrac.isOngoingStepsOnly, "spaced split fraction marked ongoingStepsOnly");

        HealthNotificationParser.ParsedHealth emptyTitleSpacedSplit = HealthNotificationParser.parse(
                "", "5823 · / · 12000步 · 小走几步，身体更健康", false);
        check(emptyTitleSpacedSplit.relevant, "empty title spaced split fraction relevant");
        checkEquals(5823, emptyTitleSpacedSplit.steps, "empty title spaced split extracts 5823 steps");
        checkEquals(12000, emptyTitleSpacedSplit.stepTarget, "empty title spaced split extracts 12000 target");
        checkEquals("今日步数", emptyTitleSpacedSplit.title, "empty title spaced split normalizes title");
        check(emptyTitleSpacedSplit.isOngoingStepsOnly, "empty title spaced split marked ongoingStepsOnly");

        HealthNotificationParser.ParsedHealth spacedZeroFrac = HealthNotificationParser.parse(
                "0", "0 · / · 12000步 · 小走几步，身体更健康", true);
        checkEquals(-1, spacedZeroFrac.steps, "spaced split zero fraction ignores target 12000");
        check(!spacedZeroFrac.relevant, "spaced split zero fraction ignored");

        HealthNotificationParser.ParsedHealth spacedCalOnly = HealthNotificationParser.parse(
                "", "消耗 109 千卡 · / · 12000步", true);
        checkEquals(-1, spacedCalOnly.steps, "calories before / · 12000 must not parse as steps");
        checkEquals(109, spacedCalOnly.caloriesKcal, "calories before / · 12000 still extracted");

        check(HealthNotificationParser.isNumericOrMetricFragment("5823"), "numeric title 5823 detected as fragment");
        check(HealthNotificationParser.isNumericOrMetricFragment("12000步"), "metric title 12000步 detected as fragment");
        check(HealthNotificationParser.isNumericOrMetricFragment("109千卡"), "metric title 109千卡 detected as fragment");
        check(!HealthNotificationParser.isNumericOrMetricFragment("荣耀运动健康"), "app title not metric fragment");
        check(!HealthNotificationParser.isNumericOrMetricFragment(""), "empty title not metric fragment");

        // Explicit target phrasing without achievement must not count as actual steps
        HealthNotificationParser.ParsedHealth goalLabelSteps = HealthNotificationParser.parse(
                "荣耀运动健康", "每日步数目标：12,000 步", false);
        checkEquals(-1, goalLabelSteps.steps, "unachieved goal label must not parse as steps");

        // Progress fraction "7,200/8,000 步" -> must extract 7200, NOT 8000
        HealthNotificationParser.ParsedHealth fracSteps = HealthNotificationParser.parse(
                "步数提醒", "今日步数已完成 7,200/8,000 步，继续加油", false);
        checkEquals(7200, fracSteps.steps, "fraction progress extracts current steps");
        check(!fracSteps.isOngoingStepsOnly, "milestone reminder stays separate record");

        // Remaining-steps phrasing -> must NOT parse 800 as current steps
        HealthNotificationParser.ParsedHealth remainingSteps = HealthNotificationParser.parse(
                "运动激励", "离今日运动小目标只差最后 800 步，动起来吧", false);
        checkEquals(-1, remainingSteps.steps, "remaining steps must not parse gap as total steps");

        // Goal-achieved phrasing -> extracts achieved goal
        HealthNotificationParser.ParsedHealth achievedSteps = HealthNotificationParser.parse(
                "步数达标", "太棒了！您已达成今日 10,000 步目标", false);
        checkEquals(10000, achievedSteps.steps, "achieved step goal parsed");

        // Full sleep report with score and stage breakdown
        HealthNotificationParser.ParsedHealth sleep = HealthNotificationParser.parse(
                "健康晨报",
                "早安！昨晚睡眠 7小时32分，睡眠评分 85，深睡 1小时22分，浅睡 4小时10分，快速眼动 1小时48分，清醒 12分",
                false);
        check(sleep.relevant, "sleep morning brief relevant");
        checkEquals(HealthNotificationParser.CAT_SLEEP, sleep.category, "sleep category");
        checkEquals(452, sleep.sleepTotalMin, "sleep total 452");
        checkEquals(85, sleep.sleepScore, "sleep score 85");
        checkEquals(82, sleep.sleepDeepMin, "sleep deep 82");
        checkEquals(250, sleep.sleepLightMin, "sleep light 250");
        checkEquals(108, sleep.sleepRemMin, "sleep rem 108");
        checkEquals(12, sleep.sleepAwakeMin, "sleep awake 12");
        check(!sleep.isOngoingStepsOnly, "sleep not ongoingStepsOnly");

        // Decimal hours sleep
        HealthNotificationParser.ParsedHealth decimalSleep = HealthNotificationParser.parse(
                "睡眠报告", "昨晚共睡 7.5 小时，休息不错", false);
        checkEquals(450, decimalSleep.sleepTotalMin, "decimal hours 7.5 -> 450");

        // Nap must NOT overwrite night sleep totalMin
        HealthNotificationParser.ParsedHealth nap = HealthNotificationParser.parse(
                "午休记录", "午睡 35 分钟，精神恢复不错", false);
        check(nap.relevant, "nap relevant");
        checkEquals(HealthNotificationParser.CAT_NAP, nap.category, "nap category");
        checkEquals(-1, nap.sleepTotalMin, "nap keeps night sleepTotalMin -1");

        // Workout + HR + SpO2
        HealthNotificationParser.ParsedHealth workout = HealthNotificationParser.parse(
                "户外跑步", "完成户外跑步 5.2 公里，消耗 310 千卡，平均心率 148 次/分，血氧 98%", false);
        check(workout.relevant, "workout relevant");
        checkEquals(HealthNotificationParser.CAT_WORKOUT, workout.category, "workout category");
        check(Math.abs(workout.distanceKm - 5.2) < 0.01, "workout distance 5.2");
        checkEquals(310, workout.caloriesKcal, "workout calories 310");
        checkEquals(148, workout.heartRateBpm, "workout heart rate 148");
        checkEquals(98, workout.spo2Percent, "workout spo2 98");
        check(!workout.isOngoingStepsOnly, "workout not ongoingStepsOnly");

        // Boilerplate / promo noise rejected
        HealthNotificationParser.ParsedHealth ongoingConn = HealthNotificationParser.parse(
                "荣耀运动健康", "手表已连接，保持后台运行中", true);
        check(!ongoingConn.relevant, "ongoing connection status noise ignored");

        HealthNotificationParser.ParsedHealth promo = HealthNotificationParser.parse(
                "福利活动", "会员限时福利优惠券立即领取", false);
        check(!promo.relevant, "promo coupon noise ignored");
    }

    private static void testHealthImageProcessor() throws Exception {
        String valid = "```json\n{\"steps\": 8520, \"sleep\": {\"total_minutes\": 452, \"score\": 85, "
                + "\"deep_minutes\": 82, \"light_minutes\": 250, \"rem_minutes\": 108, \"awake_minutes\": 12}}\n```";
        HealthImageProcessor.HealthSnapshot snap = HealthImageProcessor.parseModelOutput(valid);
        checkEquals(8520, snap.steps, "health steps parsed");
        check(snap.hasSleep(), "health snapshot has sleep");
        checkEquals(452, snap.sleep.totalMinutes, "health sleep total");
        checkEquals(85, snap.sleep.score, "health sleep score");
        checkEquals(82, snap.sleep.deepMinutes, "health sleep deep");
        checkEquals(250, snap.sleep.lightMinutes, "health sleep light");
        checkEquals(108, snap.sleep.remMinutes, "health sleep rem");
        checkEquals(12, snap.sleep.awakeMinutes, "health sleep awake");

        HealthImageProcessor.HealthSnapshot stepsOnly = HealthImageProcessor.parseModelOutput(
                "前缀 {\"steps\": 321, \"sleep\": null} 后缀");
        checkEquals(321, stepsOnly.steps, "health steps only");
        check(!stepsOnly.hasSleep(), "health steps only has no sleep");

        HealthImageProcessor.HealthSnapshot sleepOnly = HealthImageProcessor.parseModelOutput(
                "{\"steps\": null, \"sleep\": {\"total_minutes\": 450}}");
        checkEquals(-1, sleepOnly.steps, "health null steps");
        checkEquals(450, sleepOnly.sleep.totalMinutes, "health sleep only");

        HealthImageProcessor.HealthSnapshot partial = HealthImageProcessor.parseModelOutput(
                "{\"steps\": 600000, \"sleep\": {\"total_minutes\": 400, \"score\": 120}}");
        checkEquals(-1, partial.steps, "health out-of-range steps dropped");
        checkEquals(400, partial.sleep.totalMinutes, "health valid sleep kept");
        checkEquals(-1, partial.sleep.score, "health out-of-range score dropped");

        boolean rejected = false;
        try {
            HealthImageProcessor.parseModelOutput("{\"steps\": null, \"sleep\": null}");
        } catch (java.io.IOException ex) {
            rejected = true;
        }
        check(rejected, "health empty snapshot rejected");

        checkEquals("7小时32分", HealthImageProcessor.formatSleepDuration(452), "format sleep 452");
        checkEquals("8小时", HealthImageProcessor.formatSleepDuration(480), "format sleep 480");
        checkEquals("30分钟", HealthImageProcessor.formatSleepDuration(30), "format sleep 30");
        checkEquals("", HealthImageProcessor.formatSleepDuration(-1), "format sleep negative");
    }

    private static void testStartOfDayMillis() {
        long start = SyncScheduler.startOfDayMillis("2026-11-25");
        long nextStart = SyncScheduler.startOfDayMillis("2026-11-26");
        checkEquals("2026-11-25", SyncScheduler.formatDay(start, SyncScheduler.BJ_TZ), "startOfDay formatDay");
        checkEquals(86400_000L, nextStart - start, "startOfDay 24h delta");
    }

    private static void testLlmReasoningEmptyDiagnostic() throws Exception {
        String openAiReasoningOnly = "{\"choices\":[{\"finish_reason\":\"length\",\"message\":{\"role\":\"assistant\",\"content\":null,\"reasoning_content\":\"thinking\"}}]}";
        boolean caughtOpenAi = false;
        try {
            LlmClient.parseChatCompletionResponse(openAiReasoningOnly);
        } catch (java.io.IOException ex) {
            caughtOpenAi = ex.getMessage().contains("思考过程") && ex.getMessage().contains("finish_reason=length");
        }
        check(caughtOpenAi, "openai reasoning-only diagnostic");

        String anthropicThinkingOnly = "{\"stop_reason\":\"max_tokens\",\"content\":[{\"type\":\"thinking\",\"thinking\":\"...\"}]}";
        boolean caughtAnthropic = false;
        try {
            LlmClient.parseAnthropicResponse(anthropicThinkingOnly);
        } catch (java.io.IOException ex) {
            caughtAnthropic = ex.getMessage().contains("思考过程") && ex.getMessage().contains("stop_reason=max_tokens");
        }
        check(caughtAnthropic, "anthropic thinking-only diagnostic");
    }

    private static void testDailyReview() {
        String day = "2026-11-25";
        long at = SyncScheduler.startOfDayMillis(day) + 9 * 3_600_000L;
        List<EventQueue.PhotoNoteRecord> notes = Arrays.asList(
                new EventQueue.PhotoNoteRecord("n", day, at, "memo", "随手记", "完成采访", "", "", "", at),
                new EventQueue.PhotoNoteRecord("p", day, at + 60_000L, "work", "拍照白板", "确认范围", "", "", "vision", at));
        List<EventQueue.TodoItem> todos = Arrays.asList(
                reviewTodo("提交版本", "done"), reviewTodo("检查安装", "open"), reviewTodo("放弃事项", "dismissed"));
        List<EventQueue.TodoItem> tomorrow = Collections.singletonList(reviewTodo("复测更新", "open"));
        String notification = "## 每日总结\n\n### 时间线与事件详述\n- 10:00 确认发版。";
        String review = DigestFormatter.buildDailyReview(notification, notes, todos, tomorrow);
        check(review.contains("### 今天做了什么") && review.contains("已完成：提交版本"), "review includes work done");
        check(review.contains("09:00｜日常小计｜随手记：完成采访"), "review includes manual notes");
        check(review.contains("09:01｜日常小计｜拍照白板：确认范围"), "review includes processed photos");
        check(review.contains("#### 时间线与事件详述") && review.contains("10:00 确认发版"), "review retains notification evidence");
        check(review.contains("### 还有什么没完成\n- 检查安装") && !review.contains("放弃事项"),
                "review includes open, excludes dismissed");
        check(review.contains("### 明天先做什么\n- 复测更新"), "review prioritizes scheduled tasks");
        checkEquals(review, DigestFormatter.normalizeDailySummaryMarkdown(review), "review survives editor and export normalization");
        check(DigestFormatter.buildDailyReview("", notes, todos, Collections.emptyList())
                .contains("可从「检查安装」继续"), "review works without notifications and explicit next-day tasks");
        check(DigestFormatter.buildDailyReview("", Collections.emptyList(), Collections.emptyList(), tomorrow)
                .contains("复测更新"), "review supports tomorrow-only data");
        checkEquals("", DigestFormatter.buildDailyReview("", Collections.emptyList(),
                Collections.emptyList(), Collections.emptyList()), "empty review is omitted");
        check(new EventQueue.DailySummaryRecord(day, "", EventQueue.DailySummaryRecord.MANUAL_ENGINE,
                review, at).isManual(), "manual record is identifiable");
        check(!new EventQueue.DailySummaryRecord(day, "fp", "AI", review, at).isManual(), "legacy cache stays automatic");
        check(!new EventQueue.ExportRecord(day, "fp", "llm-live", review, at).wasUploaded(),
                "local preview still needs upload");
        check(new EventQueue.ExportRecord(day, "fp", "llm", review, at).wasUploaded(), "successful upload is remembered");
    }

    private static EventQueue.TodoItem reviewTodo(String title, String status) {
        return new EventQueue.TodoItem(title, "daily", "", title, title, "", status, "manual", "", 0, 0, 0);
    }

    private static void testVisionRelayServerAndDesktopForward() throws Exception {
        File tmpDir = java.nio.file.Files.createTempDirectory("arkmind-vision-relay-test").toFile();
        VisionRelayManager.RelayServer relay = new VisionRelayManager.RelayServer(tmpDir, 0, "sec123", null);
        java.net.ServerSocket mockDesktop = new java.net.ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
        final List<String> capturedRequests = Collections.synchronizedList(new ArrayList<String>());
        final java.util.concurrent.atomic.AtomicInteger mockStatus = new java.util.concurrent.atomic.AtomicInteger(200);
        Thread desktopThread = new Thread(new Runnable() {
            @Override
            public void run() {
                while (!mockDesktop.isClosed()) {
                    try {
                        java.net.Socket s = mockDesktop.accept();
                        try {
                            InputStream in = s.getInputStream();
                            ByteArrayOutputStream reqBuf = new ByteArrayOutputStream();
                            byte[] tmp = new byte[4096];
                            s.setSoTimeout(1000);
                            int contentLen = -1;
                            int headerEnd = -1;
                            while (true) {
                                int n = in.read(tmp);
                                if (n < 0) break;
                                reqBuf.write(tmp, 0, n);
                                byte[] cur = reqBuf.toByteArray();
                                if (headerEnd < 0) {
                                    String asStr = new String(cur, StandardCharsets.ISO_8859_1);
                                    int idx = asStr.indexOf("\r\n\r\n");
                                    if (idx >= 0) {
                                        headerEnd = idx + 4;
                                        for (String line : asStr.substring(0, idx).split("\r\n")) {
                                            if (line.toLowerCase(java.util.Locale.ROOT).startsWith("content-length:")) {
                                                contentLen = Integer.parseInt(line.substring(15).trim());
                                            }
                                        }
                                    }
                                }
                                if (headerEnd >= 0 && contentLen >= 0 && cur.length >= headerEnd + contentLen) {
                                    break;
                                }
                            }
                            capturedRequests.add(new String(reqBuf.toByteArray(), StandardCharsets.ISO_8859_1));
                            int code = mockStatus.get();
                            String resp = "HTTP/1.1 " + code + " OK\r\nContent-Type: application/json\r\nContent-Length: 11\r\nConnection: close\r\n\r\n{\"ok\":true}";
                            s.getOutputStream().write(resp.getBytes(StandardCharsets.ISO_8859_1));
                            s.getOutputStream().flush();
                        } finally {
                            s.close();
                        }
                    } catch (Exception ignored) {
                    }
                }
            }
        }, "mock-desktop-upload");
        desktopThread.setDaemon(true);
        desktopThread.start();

        try {
            int port = relay.start();
            check(port > 0, "relay bound to ephemeral port");

            // 1. Unauthorized upload should return 401
            byte[] fakeJpg = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10, 'J', 'F', 'I', 'F', (byte) 0xFF, (byte) 0xD9};
            java.net.HttpURLConnection unauth = (java.net.HttpURLConnection) new URL("http://127.0.0.1:" + port + "/vision/upload").openConnection();
            unauth.setRequestMethod("POST");
            unauth.setRequestProperty("Content-Type", "image/jpeg");
            unauth.setDoOutput(true);
            unauth.getOutputStream().write(fakeJpg);
            checkEquals(401, unauth.getResponseCode(), "relay rejects missing bearer token");
            unauth.disconnect();

            // 2. Authorized upload succeeds, returns X-ArkMind-Epoch, and queues 1 photo
            long capturedEpoch = 1797391200L; // 2026-12-16 in Asia/Shanghai
            for (int attempt = 0; attempt < 2; attempt++) {
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) new URL("http://127.0.0.1:" + port + "/vision/upload").openConnection();
                c.setRequestMethod("POST");
                c.setRequestProperty("Content-Type", "image/jpeg");
                c.setRequestProperty("Authorization", "Bearer sec123");
                c.setRequestProperty("X-ArkMind-Filename", "cam_20261216_112000_000001.jpg");
                c.setRequestProperty("X-ArkMind-Captured-At", String.valueOf(capturedEpoch));
                c.setRequestProperty("X-ArkMind-Idempotency-Key", "timercam-ABC-1");
                c.setRequestProperty("X-ArkMind-Battery-Mv", "4050");
                c.setDoOutput(true);
                c.getOutputStream().write(fakeJpg);
                checkEquals(200, c.getResponseCode(), "relay accepts valid jpeg attempt " + attempt);
                check(c.getHeaderField("X-ArkMind-Epoch") != null, "relay sends X-ArkMind-Epoch header");
                c.disconnect();
            }
            checkEquals(1, VisionRelayManager.listQueue(tmpDir).size(), "idempotency deduplicates duplicate upload");

            // 3. Flush when desktop returns 500 -> retains photo on disk
            mockStatus.set(500);
            String desktopBase = "http://127.0.0.1:" + mockDesktop.getLocalPort();
            VisionRelayManager.FlushResult failRes = VisionRelayManager.flushQueueToDesktop(tmpDir, desktopBase, "desk-tok");
            check(!failRes.ok && failRes.remaining == 1, "desktop 500 retains queued photo");

            // 4. Flush when desktop returns 200 -> sends exact multipart & deletes local queue file
            mockStatus.set(200);
            capturedRequests.clear();
            VisionRelayManager.FlushResult okRes = VisionRelayManager.flushQueueToDesktop(tmpDir, desktopBase, "desk-tok");
            check(okRes.ok && okRes.uploaded == 1 && okRes.remaining == 0, "desktop 200 flushes and cleans queue");
            checkEquals(1, capturedRequests.size(), "desktop received 1 request");
            String rawReq = capturedRequests.get(0);
            check(rawReq.contains("POST /api/v1/projects/current/sources/upload"), "targets sources/upload endpoint");
            check(rawReq.contains("Authorization: Bearer desk-tok"), "forwards desktop bearer token");
            check(rawReq.contains("Idempotency-Key: timercam-ABC-1"), "preserves camera idempotency key");
            check(rawReq.contains("name=\"subdir\"\r\n\r\nvision/2026-12-16"), "routes to vision/YYYY-MM-DD subdir");
            check(rawReq.contains("name=\"trigger_ingest\"\r\n\r\nfalse"), "disables per-photo ingest");
        } finally {
            relay.stop();
            mockDesktop.close();
            File[] leftover = tmpDir.listFiles();
            if (leftover != null) {
                for (File f : leftover) f.delete();
            }
            tmpDir.delete();
        }
    }


    private static void testVoiceVadAndStoreHelpers() throws Exception {
        // Quiet hours wrap-around
        check(VoiceVadFilter.isWithinQuietHours(23, 23, 7), "23:00 inside 23-7 quiet hours");
        check(VoiceVadFilter.isWithinQuietHours(3, 23, 7), "03:00 inside 23-7 quiet hours");
        check(!VoiceVadFilter.isWithinQuietHours(8, 23, 7), "08:00 outside 23-7 quiet hours");
        check(!VoiceVadFilter.isWithinQuietHours(22, 23, 7), "22:00 outside 23-7 quiet hours");

        // Pure-Java adaptive VAD detects loud speech frames and ignores silence
        VoiceVadFilter vad = new VoiceVadFilter();
        short[] silence = new short[512];
        for (int f = 0; f < 5; f++) {
            check(!vad.processFrame(silence, 512), "silence should not trigger speech");
        }
        short[] speech = new short[512];
        for (int i = 0; i < 512; i++) {
            speech[i] = (short) (Math.sin(i * 0.25) * 4500.0);
        }
        boolean triggered = false;
        for (int f = 0; f < 5; f++) {
            if (vad.processFrame(speech, 512)) triggered = true;
        }
        check(triggered, "sustained speech sine wave triggers adaptive VAD");

        // SenseVoice metadata tag stripping
        check(
                "明天下午三点开会。".equals(SherpaOnnxEngine.cleanSenseVoiceOutput("<|zh|><|NEUTRAL|><|Speech|><|withitn|>明天下午三点开会。")),
                "strips SenseVoice metadata tags cleanly");

        // WAV 16kHz mono round-trip
        File tmpWav = File.createTempFile("arkmind_voice_test_", ".wav");
        try {
            short[] pcm = new short[1600];
            pcm[0] = 0;
            pcm[100] = 16384;
            pcm[200] = -16384;
            VoiceStore.writeWav16kMono(tmpWav, pcm, pcm.length);
            float[] decoded = VoiceStore.readWav16kMonoAsFloats(tmpWav);
            check(decoded.length == 1600, "decoded WAV sample count matches");
            check(Math.abs(decoded[100] - 0.5f) < 0.002f, "decoded positive sample matches");
            check(Math.abs(decoded[200] + 0.5f) < 0.002f, "decoded negative sample matches");
        } finally {
            tmpWav.delete();
        }

        // Raw transcript markdown formatting
        java.util.List<VoiceStore.Segment> segs = new java.util.ArrayList<VoiceStore.Segment>();
        segs.add(new VoiceStore.Segment(
                "v1", "2026-12-16", 1765864800000L, 4200,
                "周四把硬件外壳 STL 发给嘉立创打印", false, true, true,
                "", VoiceStore.STATUS_DONE, VoiceTranscriber.ENGINE_LOCAL_SENSEVOICE, ""));
        String md = VoiceStore.buildRawTranscriptMarkdown("2026-12-16", segs);
        check(md.contains("周四把硬件外壳 STL 发给嘉立创打印"), "raw transcript markdown contains utterance");
        check(md.contains("📌") && md.contains("★"), "raw transcript markdown preserves pin and star badges");
    }


    private static void testVoiceprintAndHotwords() {
        java.util.List<VoiceprintStore.SpeakerProfile> profiles = new java.util.ArrayList<VoiceprintStore.SpeakerProfile>();
        java.util.List<float[]> meEmbs = new java.util.ArrayList<float[]>();
        meEmbs.add(VoiceprintStore.l2Normalize(new float[]{1.0f, 0.0f, 0.0f, 0.0f}));
        profiles.add(new VoiceprintStore.SpeakerProfile("我", meEmbs));

        java.util.List<float[]> wangEmbs = new java.util.ArrayList<float[]>();
        wangEmbs.add(VoiceprintStore.l2Normalize(new float[]{0.0f, 1.0f, 0.0f, 0.0f}));
        profiles.add(new VoiceprintStore.SpeakerProfile("老王", wangEmbs));

        VoiceprintStore.MatchResult r1 = VoiceprintStore.identifyInProfiles(
                profiles, new float[]{0.95f, 0.1f, 0.0f, 0.0f}, 0.56f);
        check("我".equals(r1.speaker), "voiceprint identifies speaker '我'");

        VoiceprintStore.MatchResult r2 = VoiceprintStore.identifyInProfiles(
                profiles, new float[]{0.0f, 0.0f, 1.0f, 0.0f}, 0.56f);
        check(r2.speaker.isEmpty(), "voiceprint rejects orthogonal unknown speaker");

        String fixed = VoiceStore.applyHotwords("今天测试套声和阿克迈同步", "套声=涛声\n阿克迈=ArkMind");
        check("今天测试涛声和ArkMind同步".equals(fixed), "hotword rules replace homophones cleanly");
    }


    private static void testAudioDecoderAndSleepMonitor() {
        // Stereo 32kHz -> mono 16kHz resample halves sample count
        byte[] stereo32k = new byte[4 * 320]; // 320 stereo frames
        short[] resampled = AudioDecoder.resamplePcm16To16kMono(stereo32k, 32000, 2);
        check(resampled.length == 160, "stereo 32kHz resamples to 160 mono 16kHz samples");

        // Sleep monitor classifier & markdown
        check(VoiceSleepMonitor.TYPE_TALK.equals(VoiceSleepMonitor.classifySleepBurst(2500, 50, "明天开会")),
                "classifies sleep talk when transcript present");
        check(VoiceSleepMonitor.TYPE_COUGH.equals(VoiceSleepMonitor.classifySleepBurst(800, 62, "")),
                "classifies short loud burst as cough");
        check(VoiceSleepMonitor.TYPE_SNORE.equals(VoiceSleepMonitor.classifySleepBurst(3000, 52, "")),
                "classifies sustained noise as snore");

        java.util.List<VoiceSleepMonitor.SleepEvent> evs = new java.util.ArrayList<VoiceSleepMonitor.SleepEvent>();
        evs.add(new VoiceSleepMonitor.SleepEvent("s1", 1765864800000L, VoiceSleepMonitor.TYPE_TALK, 55, "记得发文件", "", false));
        evs.add(new VoiceSleepMonitor.SleepEvent("s2", 1765865000000L, VoiceSleepMonitor.TYPE_SNORE, 60, "", "", false));
        String smd = VoiceSleepMonitor.buildSleepMarkdown(new VoiceSleepMonitor.SleepNightLog("2026-12-16", null, evs));
        check(smd.contains("记得发文件") && smd.contains("鼾声片段：1"), "sleep markdown summarizes snore & sleep talk");
    }

    public static void main(String[] args) throws Exception {
        String keytoolExe = args.length > 0 ? args[0] : "keytool";
        testSyncSchedulerDates();
        testWebDavHelpers();
        testLlmVisionAndText();
        testAppUpdater();
        testTodoPlanner();
        testPhotoNoteProcessor();
        testDigestFormatter();
        testWeatherClient();
        testStepTracker();
        testPushSectionsAndCleanMarkdown();
        testDailyReview();
        testHealthNotificationParserAndCatalog();
        testHealthImageProcessor();
        testStartOfDayMillis();
        testLlmReasoningEmptyDiagnostic();
        testVisionRelayServerAndDesktopForward();
        testVisionBluetoothSppProtocol();
        testVoiceVadAndStoreHelpers();
        testVoiceprintAndHotwords();
        testAudioDecoderAndSleepMonitor();
        testVoiceprintImporterPureLogic();
        testWebhookPushPayloadBuilder();
        testSyncPathResolver();
        testLiveLoopbackTlsWebDavAndRedirectAuthStrip(keytoolExe);
        System.out.println("ALL JAVA PURE LOGIC TESTS PASSED (" + passed + " assertions).");
    }

    private static void testVoiceprintImporterPureLogic() {
        byte[] enc = "RESOUND-ENC-1\n1234567890123456".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        assertTrue("encrypted header detected", VoiceprintImporter.isEncryptedHeader(enc));
        assertTrue("zip header not encrypted", !VoiceprintImporter.isEncryptedHeader(new byte[]{'P', 'K', 3, 4}));

        java.nio.ByteBuffer buf = java.nio.ByteBuffer.allocate(192 * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < 192; i++) {
            buf.putFloat((i + 1) * 0.01f);
        }
        float[] decoded = VoiceprintImporter.decodeFloatVectorLE(buf.array());
        assertTrue("decoded 192-dim LE float vector", decoded != null && decoded.length == 192);
        assertTrue("decoded value matches", Math.abs(decoded[0] - 0.01f) < 1e-6f && Math.abs(decoded[191] - 1.92f) < 1e-5f);
        assertTrue("reject short blob", VoiceprintImporter.decodeFloatVectorLE(new byte[16]) == null);

        String b64 = java.util.Base64.getEncoder().encodeToString(buf.array());
        String jsonl = "{\"table\":\"voiceprint_people\",\"values\":{\"id\":2,\"name\":\"测试同事\"}}\n"
                + "{\"table\":\"voiceprint_samples\",\"values\":{\"id\":1,\"personId\":0,\"vector\":{\"blob\":\"" + b64 + "\"}}}\n"
                + "{\"table\":\"voiceprint_samples\",\"values\":{\"id\":2,\"personId\":2,\"vector\":{\"blob\":\"" + b64 + "\"}}}\n";
        java.util.Map<String, java.util.List<float[]>> parsed = VoiceprintImporter.parseRowsJsonlText(jsonl);
        assertTrue("parsed owner and named person", parsed.containsKey("我") && parsed.containsKey("测试同事"));
        assertTrue("parsed 192 dims from jsonl", parsed.get("测试同事").get(0).length == 192);
    }

    private static void testSyncPathResolver() {
        assertEquals("default lan root", "raw/sources", SyncPathResolver.normalizeLanRoot(""));
        assertEquals("strip legacy leaf", "raw/sources", SyncPathResolver.normalizeLanRoot("raw/sources/日迹日报"));
        assertEquals("custom mounted root", "MyMount/ArkMind", SyncPathResolver.normalizeLanRoot("/MyMount/ArkMind/"));
        assertEquals("daily lan dir", "raw/sources/通知日记", SyncPathResolver.resolveLanCategoryDir("", SyncPathResolver.CAT_DAILY));
        assertEquals("voice lan custom", "MyMount/语音日记", SyncPathResolver.resolveLanCategoryDir("MyMount", SyncPathResolver.CAT_VOICE));
        assertEquals("camera subdir default", "随身相机/2026-12/2026-12-16",
                SyncPathResolver.resolveLanSourcesSubdir("raw/sources/日迹日报", SyncPathResolver.CAT_CAMERA, "2026-12-16"));
        assertEquals("snapshot subdir custom", "MyMount/随手拍/2026-12/2026-12-16",
                SyncPathResolver.resolveLanSourcesSubdir("MyMount", SyncPathResolver.CAT_SNAPSHOT, "2026-12-16"));
        String davVoice = SyncPathResolver.resolveWebDavCategoryUrl("https://dav.jianguoyun.com/dav/ArkMind/日迹日报/", SyncPathResolver.CAT_VOICE);
        assertTrue("dav voice avoids double nesting", davVoice.startsWith("https://dav.jianguoyun.com/dav/ArkMind/") && !davVoice.contains("日迹日报"));
    }

    private static void testVisionBluetoothSppProtocol() throws Exception {
        java.io.File tmpQueue = java.nio.file.Files.createTempDirectory("arkmind-bt-test").toFile();
        try {
            check(VisionBluetoothProtocol.isArkMindCameraName("ArkMind-Cam-6668"), "camera bt prefix recognized");
            check(!VisionBluetoothProtocol.isArkMindCameraName("AirPods Pro"), "non-camera bt name rejected");
            checkEquals(0, VisionBluetoothProtocol.estimateBatteryPercent(3350), "3350mV -> 0%");
            checkEquals(50, VisionBluetoothProtocol.estimateBatteryPercent(3750), "3750mV -> 50%");
            checkEquals(100, VisionBluetoothProtocol.estimateBatteryPercent(4185), "4185mV -> 100%");
            checkEquals("80 KB", VisionBluetoothProtocol.formatBytesCompact(80 * 1024L), "format 80KB");
            checkEquals("2.06 MB", VisionBluetoothProtocol.formatBytesCompact(2162688L), "format 2.06MB");
            check(VisionBluetoothProtocol.estimateRemainingPhotoCapacity(0L, 2162688L) >= 40, "2.06MB holds >= 40 SXGA JPEGs");

            byte[] fakeJpeg1 = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 1, 2, 3, (byte) 0xFF, (byte) 0xD9};
            byte[] fakeJpeg2 = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE1, 9, 8, 7, 6, (byte) 0xFF, (byte) 0xD9};

            java.io.ByteArrayOutputStream camStream = new java.io.ByteArrayOutputStream();
            String statPre = "STAT bat_mv=4218 bat_pct=100 charging=1 fs_used=98304 fs_total=2162688 queued=2 total_captured=40 interval_sec=120 batch_n=6 chip=1C8F57BD6668 name=ArkMind-Cam-8F1C\n";
            camStream.write(statPre.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            String h1 = "PHOTO " + fakeJpeg1.length + " 1797604116 4185 timercam-6668-1 cam_20261219_165200_000001.jpg\n";
            camStream.write(h1.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            camStream.write(fakeJpeg1);
            // Duplicate idempotency key must dedup cleanly
            camStream.write(h1.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            camStream.write(fakeJpeg1);
            String h2 = "PHOTO " + fakeJpeg2.length + " 1797604236 4179 timercam-6668-2 cam_20261219_165400_000002.jpg\n";
            camStream.write(h2.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            camStream.write(fakeJpeg2);
            String statPost = "STAT bat_mv=4179 bat_pct=100 charging=0 fs_used=0 fs_total=2162688 queued=0 total_captured=40 interval_sec=120 batch_n=6 chip=1C8F57BD6668 name=ArkMind-Cam-6668\n";
            camStream.write(statPost.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            String done = "DONE 2 4179 1C8F57BD6668 ArkMind-Cam-6668\n";
            camStream.write(done.getBytes(java.nio.charset.StandardCharsets.UTF_8));

            java.io.ByteArrayInputStream in = new java.io.ByteArrayInputStream(camStream.toByteArray());
            java.io.ByteArrayOutputStream phoneOut = new java.io.ByteArrayOutputStream();
            final int[] cbCount = new int[]{0};

            VisionBluetoothProtocol.SessionSummary sum = VisionBluetoothProtocol.handleStreamSession(
                    in,
                    phoneOut,
                    tmpQueue,
                    "sec123",
                    new VisionRelayManager.OnPhotoReceivedListener() {
                        @Override
                        public void onPhotoReceived(VisionRelayManager.QueuedPhotoMeta meta, int totalQueued) {
                            cbCount[0]++;
                        }
                    });

            check(sum.ok, "bt spp session ok");
            checkEquals(3, sum.receivedCount, "bt spp processed 3 frames (1 deduped in queue)");
            checkEquals(3, cbCount[0], "bt spp callback fired for each frame");
            checkEquals(4179, sum.batteryMv, "bt spp battery mv parsed from DONE");
            checkEquals("ArkMind-Cam-6668", sum.cameraName, "bt spp camera name parsed");
            check(sum.telemetry != null, "bt spp telemetry parsed");
            checkEquals(100, sum.telemetry.batteryPct, "bt spp post-sync bat_pct");
            checkEquals(0L, sum.telemetry.fsUsedBytes, "bt spp post-sync fs_used cleared");
            checkEquals(2162688L, sum.telemetry.fsTotalBytes, "bt spp post-sync fs_total");
            checkEquals(0, sum.telemetry.camQueuedCount, "bt spp post-sync cam queued cleared");
            checkEquals(40, sum.telemetry.totalCapturedCount, "bt spp total captured count");
            checkEquals(2, VisionRelayManager.listQueue(tmpQueue).size(), "bt spp queue deduped to 2 unique photos");

            String phoneReplies = new String(phoneOut.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
            check(phoneReplies.startsWith("HELLO ARKMIND_PHONE ") && phoneReplies.contains(" sec123\n"),
                    "bt spp greeting includes epoch and token");
            check(phoneReplies.contains("\nOK ") && phoneReplies.endsWith("BYE\n"),
                    "bt spp sent OK ACKs and BYE");
        } finally {
            java.io.File[] files = tmpQueue.listFiles();
            if (files != null) {
                for (java.io.File f : files) f.delete();
            }
            tmpQueue.delete();
        }
    }

    private static void testWebhookPushPayloadBuilder() {
        String fs = WebhookPushClient.buildPayloadJson(
                "https://open.feishu.cn/open-apis/bot/v2/hook/abc", "今日总结", "完成测试");
        assertTrue("feishu payload has msg_type text", fs.contains("\"msg_type\":\"text\"") && fs.contains("今日总结"));

        String dd = WebhookPushClient.buildPayloadJson(
                "https://oapi.dingtalk.com/robot/send?access_token=xyz", "语音日记", "记录内容");
        assertTrue("dingtalk payload has markdown", dd.contains("\"msgtype\":\"markdown\"") && dd.contains("语音日记"));

        String wc = WebhookPushClient.buildPayloadJson(
                "https://qyapi.weixin.qq.com/cgi-bin/webhook/send?key=123", "日报", "内容");
        assertTrue("wecom payload has content", wc.contains("\"msgtype\":\"markdown\"") && wc.contains("### 日报"));

        String gen = WebhookPushClient.buildPayloadJson(
                "https://example.com/hook", "标题", "正文");
        assertTrue("generic payload has source ArkMind", gen.contains("\"source\":\"ArkMind\""));
    }
}
