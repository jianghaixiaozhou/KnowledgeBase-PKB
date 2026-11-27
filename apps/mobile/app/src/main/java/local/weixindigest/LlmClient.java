package local.weixindigest;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLException;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class LlmClient {
    static final String FORMAT_AUTO = "auto";
    static final String FORMAT_OPENAI = "openai";
    static final String FORMAT_ANTHROPIC = "anthropic";

    static final String SAMPLE_TINY_JPEG_BASE64 =
            "/9j/4AAQSkZJRgABAQEAYABgAAD/2wBDAAMCAgMCAgMDAwMEAwMEBQgFBQQEBQoHBwYIDAoMDAsKCwsNDhIQDQ4RDgsLEBYQERMUFRUVDA8XGBYUGBIUFRT/2wBDAQMEBAUEBQkFBQkUDQsNFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBQUFBT/wAARCAAQABADASIAAhEBAxEB/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUFBAQAAAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3ODk6Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi4+Tl5ufo6erx8vP09fb3+Pn6/8QAHwEAAwEBAQEBAQEBAQAAAAAAAAECAwQFBgcICQoL/8QAtREAAgECBAQDBAcFBAQAAQJ3AAECAxEEBSExBhJBUQdhcRMiMoEIFEKRobHBCSMzUvAVYnLRChYkNOEl8RcYGRomJygpKjU2Nzg5OkNERUZHSElKU1RVVldYWVpjZGVmZ2hpanN0dXZ3eHl6goOEhYaHiImKkpOUlZaXmJmaoqOkpaanqKmqsrO0tba3uLm6wsPExcbHyMnK0tPU1dbX2Nna4uPk5ebn6Onq8vP09fb3+Pn6/9oADAMBAAIRAxEAPwD8qqKKKAP/2Q==";

    private static final String ANTHROPIC_VERSION = "2023-06-01";
    private static final int MAX_RETRIES = 2;
    private static final int[] RETRY_DELAYS_MS = new int[]{2000, 5000};

    private LlmClient() {}

    static String normalizeFormat(String apiFormat) {
        if (apiFormat == null) return FORMAT_AUTO;
        String v = apiFormat.trim().toLowerCase(Locale.ROOT);
        if (FORMAT_OPENAI.equals(v)) return FORMAT_OPENAI;
        if (FORMAT_ANTHROPIC.equals(v)) return FORMAT_ANTHROPIC;
        return FORMAT_AUTO;
    }

    static boolean isAnthropicProtocol(String baseUrl, String apiFormat) {
        String fmt = normalizeFormat(apiFormat);
        if (FORMAT_ANTHROPIC.equals(fmt)) return true;
        if (FORMAT_OPENAI.equals(fmt)) return false;

        String raw = baseUrl == null ? "" : baseUrl.trim();
        if (raw.isEmpty()) return false;
        try {
            URI uri = new URI(raw);
            String host = uri.getHost();
            String path = uri.getPath();
            if (host != null || path != null) {
                String h = host == null ? "" : host.toLowerCase(Locale.ROOT);
                String p = path == null ? "" : path.toLowerCase(Locale.ROOT);
                while (p.endsWith("/")) {
                    p = p.substring(0, p.length() - 1);
                }
                if ("api.anthropic.com".equals(h) || h.endsWith(".anthropic.com")) {
                    return true;
                }
                if (p.endsWith("/messages") || p.endsWith("/v1/messages")
                        || "/anthropic".equals(p) || p.endsWith("/anthropic")
                        || p.contains("/anthropic/")) {
                    return true;
                }
                return false;
            }
        } catch (Exception ignored) {
        }

        String lower = raw.toLowerCase(Locale.ROOT);
        while (lower.endsWith("/")) {
            lower = lower.substring(0, lower.length() - 1);
        }
        return lower.contains("://api.anthropic.com")
                || lower.contains(".anthropic.com/")
                || lower.endsWith(".anthropic.com")
                || lower.endsWith("/messages")
                || lower.endsWith("/v1/messages")
                || lower.endsWith("/anthropic")
                || lower.contains("/anthropic/");
    }

    static String resolveEndpointUrl(String baseUrl, String apiFormat) throws Exception {
        if (baseUrl == null) throw new IllegalArgumentException("Base URL 不能为空");
        String raw = baseUrl.trim();
        if (raw.isEmpty()) throw new IllegalArgumentException("Base URL 不能为空");
        URI uri = new URI(raw);
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null) {
            throw new IllegalArgumentException("API Base URL 必须使用合法的 https:// 地址");
        }
        String normalized = uri.toASCIIString();
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        boolean anthropic = isAnthropicProtocol(normalized, apiFormat);
        if (anthropic) {
            if (normalized.endsWith("/v1/messages") || normalized.endsWith("/messages")) {
                return normalized;
            }
            if (normalized.endsWith("/v1")) {
                return normalized + "/messages";
            }
            return normalized + "/v1/messages";
        }
        if (normalized.endsWith("/chat/completions")) {
            return normalized;
        }
        return normalized + "/chat/completions";
    }

    static String resolveChatUrl(String baseUrl) throws Exception {
        return resolveEndpointUrl(baseUrl, FORMAT_AUTO);
    }

    static String stripCodeFences(String text) {
        if (text == null) return "";
        String s = text.trim();
        if (s.startsWith("```")) {
            int firstNl = s.indexOf('\n');
            if (firstNl > 0) {
                String afterFirst = s.substring(firstNl + 1);
                String trimmedEnd = afterFirst.trim();
                if (trimmedEnd.endsWith("```")) {
                    return trimmedEnd.substring(0, trimmedEnd.length() - 3).trim();
                }
            }
        }
        return s;
    }

    static String parseChatCompletionResponse(String responseJson) throws Exception {
        JSONObject root = new JSONObject(responseJson);
        JSONArray choices = root.optJSONArray("choices");
        if (choices == null || choices.length() == 0) {
            throw new IOException("大模型未返回有效 choices");
        }
        JSONObject first = choices.getJSONObject(0);
        JSONObject msg = first.optJSONObject("message");
        if (msg == null) {
            throw new IOException("大模型返回缺少 message 字段");
        }
        Object rawContent = msg.opt("content");
        if (rawContent == JSONObject.NULL) {
            rawContent = null;
        }
        String content = null;
        if (rawContent instanceof String) {
            content = (String) rawContent;
        } else if (rawContent instanceof JSONArray) {
            JSONArray parts = (JSONArray) rawContent;
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < parts.length(); i++) {
                Object part = parts.opt(i);
                if (part instanceof JSONObject) {
                    String t = ((JSONObject) part).optString("text", "");
                    if (!t.isEmpty()) sb.append(t);
                }
            }
            content = sb.toString();
        }
        if (content == null || content.trim().isEmpty()) {
            String reasoning = msg.optString("reasoning_content", "").trim();
            if (reasoning.isEmpty()) {
                reasoning = msg.optString("reasoning", "").trim();
            }
            if (!reasoning.isEmpty()) {
                String finishReason = first.optString("finish_reason", "").trim();
                String suffix = finishReason.isEmpty() ? "" : ("finish_reason=" + finishReason + "，");
                throw new IOException("大模型仅输出了思考过程未输出正文（" + suffix + "建议调大输出上限或更换模型）");
            }
            throw new IOException("大模型返回内容为空");
        }
        return content.trim();
    }

    static String parseAnthropicResponse(String responseJson) throws Exception {
        JSONObject root = new JSONObject(responseJson);
        JSONArray content = root.optJSONArray("content");
        if (content == null) {
            if (root.has("choices")) {
                return parseChatCompletionResponse(responseJson);
            }
            throw new IOException("大模型未返回有效 content");
        }
        StringBuilder sb = new StringBuilder();
        boolean sawThinking = false;
        for (int i = 0; i < content.length(); i++) {
            Object item = content.opt(i);
            if (!(item instanceof JSONObject)) continue;
            JSONObject block = (JSONObject) item;
            String type = block.optString("type", "").trim();
            if ("thinking".equals(type) || "redacted_thinking".equals(type)) {
                sawThinking = true;
            } else if ("text".equals(type) || type.isEmpty()) {
                String t = block.optString("text", "");
                if (!t.isEmpty()) sb.append(t);
            }
        }
        String text = sb.toString().trim();
        if (text.isEmpty()) {
            if (sawThinking) {
                String stopReason = root.optString("stop_reason", "").trim();
                String suffix = stopReason.isEmpty() ? "" : ("stop_reason=" + stopReason + "，");
                throw new IOException("大模型仅输出了思考过程未输出正文（" + suffix + "建议调大输出上限或更换模型）");
            }
            throw new IOException("大模型返回内容为空");
        }
        return text;
    }

    static String extractErrorMessage(int status, String errorBody) {
        String detail = "";
        if (errorBody != null && !errorBody.trim().isEmpty()) {
            try {
                JSONObject obj = new JSONObject(errorBody);
                JSONObject err = obj.optJSONObject("error");
                if (err != null) {
                    detail = err.optString("message", "").trim();
                }
                if (detail.isEmpty()) {
                    detail = obj.optString("message", "").trim();
                }
                if (detail.isEmpty() && err != null) {
                    detail = err.optString("type", "").trim();
                }
            } catch (Exception ignored) {
                detail = errorBody.replace('\n', ' ').replace('\r', ' ').trim();
            }
        }
        if (detail.length() > 180) {
            detail = detail.substring(0, 180) + "…";
        }
        return detail.isEmpty() ? ("HTTP " + status) : ("HTTP " + status + ": " + detail);
    }

    private static String readAll(InputStream in) throws IOException {
        if (in == null) return "";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int total = 0;
        int n;
        while ((n = in.read(buf)) != -1) {
            total += n;
            if (total > 2 * 1024 * 1024) {
                throw new IOException("大模型响应体过大");
            }
            out.write(buf, 0, n);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    static JSONObject buildTextRequestBody(
            boolean anthropic, String model, String systemPrompt, String userPrompt, int maxTokens)
            throws JSONException {
        String safeUser = userPrompt == null ? "" : userPrompt;
        if (anthropic) {
            JSONObject reqBody = new JSONObject()
                    .put("model", model.trim())
                    .put("max_tokens", maxTokens)
                    .put("temperature", 0.2);
            if (systemPrompt != null && !systemPrompt.trim().isEmpty()) {
                reqBody.put("system", systemPrompt);
            }
            reqBody.put("messages", new JSONArray()
                    .put(new JSONObject().put("role", "user").put("content", safeUser)));
            return reqBody;
        }
        JSONArray msgs = new JSONArray();
        if (systemPrompt != null && !systemPrompt.trim().isEmpty()) {
            msgs.put(new JSONObject().put("role", "system").put("content", systemPrompt));
        }
        msgs.put(new JSONObject().put("role", "user").put("content", safeUser));
        return new JSONObject()
                .put("model", model.trim())
                .put("temperature", 0.2)
                .put("max_tokens", maxTokens)
                .put("messages", msgs);
    }

    static JSONObject buildVisionRequestBody(
            boolean anthropic,
            String model,
            String systemPrompt,
            String userPrompt,
            List<String> base64Jpegs,
            int maxTokens)
            throws JSONException {
        if (base64Jpegs == null || base64Jpegs.isEmpty()) {
            throw new IllegalArgumentException("请至少提供一张图片");
        }
        String safeUser = userPrompt == null ? "" : userPrompt;
        JSONArray contentArr = new JSONArray();
        if (anthropic) {
            int addedImages = 0;
            for (String b64 : base64Jpegs) {
                if (b64 == null || b64.trim().isEmpty()) continue;
                contentArr.put(new JSONObject()
                        .put("type", "image")
                        .put("source", new JSONObject()
                                .put("type", "base64")
                                .put("media_type", "image/jpeg")
                                .put("data", b64.trim())));
                addedImages++;
            }
            if (addedImages == 0) {
                throw new IllegalArgumentException("请至少提供一张有效图片");
            }
            contentArr.put(new JSONObject()
                    .put("type", "text")
                    .put("text", safeUser));
            JSONObject reqBody = new JSONObject()
                    .put("model", model.trim())
                    .put("max_tokens", maxTokens)
                    .put("temperature", 0.2);
            if (systemPrompt != null && !systemPrompt.trim().isEmpty()) {
                reqBody.put("system", systemPrompt);
            }
            reqBody.put("messages", new JSONArray()
                    .put(new JSONObject().put("role", "user").put("content", contentArr)));
            return reqBody;
        }

        contentArr.put(new JSONObject().put("type", "text").put("text", safeUser));
        int addedImages = 0;
        for (String b64 : base64Jpegs) {
            if (b64 == null || b64.trim().isEmpty()) continue;
            contentArr.put(new JSONObject()
                    .put("type", "image_url")
                    .put("image_url", new JSONObject()
                            .put("url", "data:image/jpeg;base64," + b64.trim())));
            addedImages++;
        }
        if (addedImages == 0) {
            throw new IllegalArgumentException("请至少提供一张有效图片");
        }
        JSONArray msgs = new JSONArray();
        if (systemPrompt != null && !systemPrompt.trim().isEmpty()) {
            msgs.put(new JSONObject().put("role", "system").put("content", systemPrompt));
        }
        msgs.put(new JSONObject().put("role", "user").put("content", contentArr));
        return new JSONObject()
                .put("model", model.trim())
                .put("temperature", 0.2)
                .put("max_tokens", maxTokens)
                .put("messages", msgs);
    }

    private static String completeOnce(
            URL endpoint,
            boolean anthropic,
            boolean useBearerForAnthropic,
            String apiKey,
            JSONObject reqBody)
            throws Exception {
        byte[] bytes = reqBody.toString().getBytes(StandardCharsets.UTF_8);

        HttpsURLConnection c = (HttpsURLConnection) endpoint.openConnection();
        try {
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(15000);
            c.setReadTimeout(120000);
            c.setRequestMethod("POST");
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            if (anthropic) {
                c.setRequestProperty("anthropic-version", ANTHROPIC_VERSION);
                if (useBearerForAnthropic) {
                    c.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
                } else {
                    c.setRequestProperty("x-api-key", apiKey.trim());
                }
            } else {
                c.setRequestProperty("Authorization", "Bearer " + apiKey.trim());
            }
            c.setFixedLengthStreamingMode(bytes.length);
            c.setDoOutput(true);
            try (OutputStream out = c.getOutputStream()) {
                out.write(bytes);
            }
            int status = c.getResponseCode();
            if (status >= 200 && status < 300) {
                String body = readAll(c.getInputStream());
                return anthropic ? parseAnthropicResponse(body) : parseChatCompletionResponse(body);
            }
            String errBody = readAll(c.getErrorStream());
            String errText = extractErrorMessage(status, errBody);
            if (anthropic && status == 401 && !useBearerForAnthropic) {
                throw new AnthropicAuthFallbackException("大模型调用失败（" + errText + "）");
            }
            if (status == 429 || status >= 500) {
                throw new RetryableLlmException("大模型暂不可用（" + errText + "）");
            }
            throw new IOException("大模型调用失败（" + errText + "）");
        } finally {
            c.disconnect();
        }
    }

    private static String executeWithRetries(
            URL endpoint, boolean anthropic, String apiKey, JSONObject reqBody) throws Exception {
        boolean useBearerForAnthropic = false;
        Exception lastErr = null;
        for (int attempt = 0; attempt <= MAX_RETRIES; attempt++) {
            try {
                try {
                    return completeOnce(endpoint, anthropic, useBearerForAnthropic, apiKey, reqBody);
                } catch (AnthropicAuthFallbackException authEx) {
                    useBearerForAnthropic = true;
                    return completeOnce(endpoint, anthropic, true, apiKey, reqBody);
                }
            } catch (RetryableLlmException ex) {
                lastErr = ex;
            } catch (IOException ex) {
                // Non-retryable 4xx uses message prefix "大模型调用失败（"
                String msg = ex.getMessage();
                if (msg != null && msg.startsWith("大模型调用失败（")) {
                    throw ex;
                }
                lastErr = ex;
            }
            if (attempt < MAX_RETRIES) {
                try {
                    Thread.sleep(RETRY_DELAYS_MS[attempt]);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw ie;
                }
            }
        }
        throw lastErr;
    }

    static String complete(
            String baseUrl, String model, String apiKey, String systemPrompt, String userPrompt, int maxTokens)
            throws Exception {
        return complete(baseUrl, model, apiKey, FORMAT_AUTO, systemPrompt, userPrompt, maxTokens);
    }

    static String complete(
            String baseUrl,
            String model,
            String apiKey,
            String apiFormat,
            String systemPrompt,
            String userPrompt,
            int maxTokens)
            throws Exception {
        if (model == null || model.trim().isEmpty()) {
            throw new IllegalArgumentException("模型名称不能为空");
        }
        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new IllegalArgumentException("API Key 不能为空");
        }
        boolean anthropic = isAnthropicProtocol(baseUrl, apiFormat);
        URL endpoint = new URL(resolveEndpointUrl(baseUrl, apiFormat));
        JSONObject reqBody = buildTextRequestBody(anthropic, model, systemPrompt, userPrompt, maxTokens);
        return executeWithRetries(endpoint, anthropic, apiKey, reqBody);
    }

    static String completeVision(
            String baseUrl,
            String model,
            String apiKey,
            String apiFormat,
            String systemPrompt,
            String userPrompt,
            List<String> base64Jpegs,
            int maxTokens)
            throws Exception {
        if (model == null || model.trim().isEmpty()) {
            throw new IllegalArgumentException("视觉模型名称不能为空");
        }
        if (apiKey == null || apiKey.trim().isEmpty()) {
            throw new IllegalArgumentException("视觉模型 API Key 不能为空");
        }
        boolean anthropic = isAnthropicProtocol(baseUrl, apiFormat);
        URL endpoint = new URL(resolveEndpointUrl(baseUrl, apiFormat));
        JSONObject reqBody = buildVisionRequestBody(
                anthropic, model, systemPrompt, userPrompt, base64Jpegs, maxTokens);
        return executeWithRetries(endpoint, anthropic, apiKey, reqBody);
    }

    static String testConnection(String baseUrl, String model, String apiKey) throws Exception {
        return testConnection(baseUrl, model, apiKey, FORMAT_AUTO);
    }

    static String testConnection(String baseUrl, String model, String apiKey, String apiFormat)
            throws Exception {
        boolean anthropic = isAnthropicProtocol(baseUrl, apiFormat);
        long start = System.currentTimeMillis();
        String reply = complete(baseUrl, model, apiKey, apiFormat, "你是连接测试助手", "请只回复 OK", 64);
        long elapsed = System.currentTimeMillis() - start;
        String cleanReply = DigestFormatter.plain(reply);
        if (cleanReply.length() > 40) cleanReply = cleanReply.substring(0, 40) + "…";
        return "连接成功（" + (anthropic ? "Anthropic" : "OpenAI")
                + " 协议，耗时 " + elapsed + " ms，模型回复：" + cleanReply + "）";
    }

    static String testVisionConnection(String baseUrl, String model, String apiKey, String apiFormat)
            throws Exception {
        boolean anthropic = isAnthropicProtocol(baseUrl, apiFormat);
        long start = System.currentTimeMillis();
        String reply = completeVision(
                baseUrl,
                model,
                apiKey,
                apiFormat,
                "你是视觉模型连接测试助手",
                "这是一张测试纯色图片，请只回复 OK",
                Collections.singletonList(SAMPLE_TINY_JPEG_BASE64),
                64);
        long elapsed = System.currentTimeMillis() - start;
        String cleanReply = DigestFormatter.plain(reply);
        if (cleanReply.length() > 40) cleanReply = cleanReply.substring(0, 40) + "…";
        return "视觉连接成功（" + (anthropic ? "Anthropic" : "OpenAI")
                + " 协议，耗时 " + elapsed + " ms，模型回复：" + cleanReply + "）";
    }

    static String explain(Exception ex) {
        if (ex instanceof SSLException) {
            return "HTTPS 证书验证失败，请检查网络或 API Base URL";
        }
        if (ex instanceof UnknownHostException) {
            return "无法解析大模型服务器域名，请检查网络或 API Base URL";
        }
        if (ex instanceof SocketTimeoutException) {
            return "大模型请求超时，请稍后重试或更换模型";
        }
        if (ex instanceof IllegalArgumentException || ex instanceof URISyntaxException
                || ex instanceof JSONException) {
            String msg = ex.getMessage();
            return (msg != null && !msg.trim().isEmpty()) ? msg : "AI 配置格式有误";
        }
        String msg = ex.getMessage();
        if (msg != null && msg.startsWith("大模型")) {
            if (msg.contains("HTTP 404")) {
                return msg + "。请核对 API Base URL、接口协议（OpenAI / Anthropic）与模型名称";
            }
            if (msg.contains("HTTP 401") || msg.contains("HTTP 403")) {
                return msg + "。请核对 API Key 是否有效或有该模型权限";
            }
            return msg;
        }
        return "无法连接大模型接口（" + ex.getClass().getSimpleName()
                + (msg != null && !msg.isEmpty() ? ": " + msg : "") + "）";
    }

    private static final class RetryableLlmException extends IOException {
        RetryableLlmException(String message) {
            super(message);
        }
    }

    private static final class AnthropicAuthFallbackException extends IOException {
        AnthropicAuthFallbackException(String message) {
            super(message);
        }
    }
}
