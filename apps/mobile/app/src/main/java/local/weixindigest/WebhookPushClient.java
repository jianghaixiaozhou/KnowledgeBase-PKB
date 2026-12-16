package local.weixindigest;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import org.json.JSONObject;

/**
 * Outbound Webhook push client supporting Feishu/Lark, DingTalk, WeCom (企业微信),
 * and generic JSON webhook endpoints (e.g. OpenClaw / n8n / Bark / custom bots).
 */
public final class WebhookPushClient {
    public static final class PushResult {
        public final boolean ok;
        public final String message;

        public PushResult(boolean ok, String message) {
            this.ok = ok;
            this.message = message == null ? "" : message;
        }
    }

    private WebhookPushClient() {}

    /**
     * Pure-logic payload builder auto-detecting Feishu, DingTalk, WeCom, or generic JSON webhook format.
     */
    public static String buildPayloadJson(String url, String title, String markdown) {
        String safeUrl = url == null ? "" : url.trim().toLowerCase();
        String safeTitle = (title == null || title.trim().isEmpty()) ? "ArkMind 推送" : title.trim();
        String safeBody = markdown == null ? "" : markdown.trim();
        if (safeBody.length() > 3800) {
            safeBody = safeBody.substring(0, 3800) + "\n\n...（内容较长已截断，完整版已同步至电脑端）";
        }
        try {
            JSONObject root = new JSONObject();
            if (safeUrl.contains("feishu.cn") || safeUrl.contains("larksuite.com")) {
                // Feishu / Lark custom bot text message
                root.put("msg_type", "text");
                JSONObject content = new JSONObject();
                content.put("text", "【" + safeTitle + "】\n\n" + safeBody);
                root.put("content", content);
            } else if (safeUrl.contains("oapi.dingtalk.com")) {
                // DingTalk markdown bot
                root.put("msgtype", "markdown");
                JSONObject md = new JSONObject();
                md.put("title", safeTitle);
                md.put("text", "### " + safeTitle + "\n\n" + safeBody);
                root.put("markdown", md);
            } else if (safeUrl.contains("qyapi.weixin.qq.com")) {
                // WeCom (企业微信) markdown bot
                root.put("msgtype", "markdown");
                JSONObject md = new JSONObject();
                md.put("content", "### " + safeTitle + "\n" + safeBody);
                root.put("markdown", md);
            } else {
                // Generic webhook JSON
                root.put("source", "ArkMind");
                root.put("title", safeTitle);
                root.put("markdown", safeBody);
                root.put("text", "【" + safeTitle + "】\n\n" + safeBody);
            }
            return root.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    public static PushResult pushMarkdown(Context ctx, String title, String markdown) {
        if (ctx == null) return new PushResult(false, "上下文无效");
        AppConfig cfg = AppConfig.get(ctx);
        if (!cfg.isWebhookEnabled()) {
            return new PushResult(false, "外部 Webhook 推送未开启");
        }
        return pushMarkdownDirect(cfg.getWebhookUrl(), cfg.getWebhookSecret(), title, markdown);
    }

    public static PushResult pushMarkdownDirect(String rawUrl, String secret, String title, String markdown) {
        String urlStr = rawUrl == null ? "" : rawUrl.trim();
        if (urlStr.isEmpty() || (!urlStr.startsWith("http://") && !urlStr.startsWith("https://"))) {
            return new PushResult(false, "请先填写有效的 http(s) Webhook 地址");
        }
        HttpURLConnection conn = null;
        try {
            String payload = buildPayloadJson(urlStr, title, markdown);
            byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);

            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(10_000);
            conn.setReadTimeout(15_000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            if (secret != null && !secret.trim().isEmpty()) {
                conn.setRequestProperty("Authorization", "Bearer " + secret.trim());
            }
            conn.setFixedLengthStreamingMode(bytes.length);
            OutputStream os = conn.getOutputStream();
            try {
                os.write(bytes);
                os.flush();
            } finally {
                os.close();
            }

            int code = conn.getResponseCode();
            InputStream is = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            String respText = "";
            if (is != null) {
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                try {
                    byte[] buf = new byte[2048];
                    int n;
                    while ((n = is.read(buf)) >= 0) baos.write(buf, 0, n);
                } finally {
                    is.close();
                }
                respText = new String(baos.toByteArray(), StandardCharsets.UTF_8).trim();
            }
            if (code >= 200 && code < 300) {
                return new PushResult(true, "Webhook 推送成功（HTTP " + code + "）");
            }
            return new PushResult(false, "Webhook 推送失败（HTTP " + code + "）"
                    + (respText.isEmpty() ? "" : ("：" + respText.substring(0, Math.min(120, respText.length())))));
        } catch (Exception e) {
            return new PushResult(false, "Webhook 推送异常：" + e.getMessage());
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
