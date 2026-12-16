package local.weixindigest;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SNIServerName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLPeerUnverifiedException;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

final class WebDavClient {
    interface ProgressListener {
        void onProgress(long bytesRead, long totalBytes);
    }

    private static final int MAX_TEXT_BYTES = 2 * 1024 * 1024;
    private static final int MAX_FILE_BYTES = 100 * 1024 * 1024;
    private static final int MAX_REDIRECTS = 5;
    private static final Pattern LOOPBACK_IPV4 =
            Pattern.compile("(?<![\\w.])127(?:\\.[0-9]{1,3}){3}(?![\\w.])");
    private static final String LOOPBACK_HINT =
            "云盘连接指向手机本机，请检查云盘地址、代理、VPN 或 DNS，切换网络后重试";

    private static final class WebDavHttpException extends IOException {
        final int status;

        WebDavHttpException(int status) {
            super("WebDAV 返回 HTTP " + status);
            this.status = status;
        }
    }

    private WebDavClient() {}

    static URL normalizeDirUrl(String rawUrl) throws Exception {
        if (rawUrl == null || rawUrl.trim().isEmpty()) {
            throw new IllegalArgumentException("WebDAV 目录地址不能为空");
        }
        String trimmed = rawUrl.trim();
        if (!trimmed.endsWith("/")) {
            trimmed += "/";
        }
        URI base = new URI(trimmed);
        if (!"https".equalsIgnoreCase(base.getScheme()) || base.getHost() == null
                || base.getUserInfo() != null || base.getQuery() != null || base.getFragment() != null) {
            throw new IllegalArgumentException("WebDAV 地址须为合法的 https:// 目录地址");
        }
        return new URL(base.toASCIIString());
    }

    static String encodePathSegment(String segment) {
        if (segment == null || segment.isEmpty()) return "";
        byte[] bytes = segment.getBytes(StandardCharsets.UTF_8);
        char[] hex = "0123456789ABCDEF".toCharArray();
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            int v = b & 0xFF;
            boolean unreserved = (v >= 'A' && v <= 'Z')
                    || (v >= 'a' && v <= 'z')
                    || (v >= '0' && v <= '9')
                    || v == '-' || v == '.' || v == '_' || v == '~';
            if (unreserved) {
                sb.append((char) v);
            } else {
                sb.append('%').append(hex[(v >>> 4) & 0xF]).append(hex[v & 0xF]);
            }
        }
        return sb.toString();
    }

    static String relativeDayPath(String day, boolean organizeByYearMonth) {
        if (!organizeByYearMonth) {
            return day + ".md";
        }
        return SyncScheduler.yearOf(day) + "/" + SyncScheduler.monthFolderOf(day) + "/" + day + ".md";
    }

    static URL resolveDayUrl(URL baseDir, String day, boolean organizeByYearMonth) throws Exception {
        if (!organizeByYearMonth) {
            return baseDir.toURI().resolve(encodePathSegment(day + ".md")).toURL();
        }
        String year = encodePathSegment(SyncScheduler.yearOf(day));
        String month = encodePathSegment(SyncScheduler.monthFolderOf(day));
        String file = encodePathSegment(day + ".md");
        return baseDir.toURI().resolve(year + "/" + month + "/" + file).toURL();
    }

    static String basicAuthHeader(String username, String password) {
        if (username == null || username.trim().isEmpty() || password == null || password.isEmpty()) {
            throw new IllegalArgumentException("WebDAV 账号和密码不能为空");
        }
        String rawCreds = username.trim() + ":" + password;
        return "Basic " + Base64.getEncoder().encodeToString(rawCreds.getBytes(StandardCharsets.UTF_8));
    }

    static int parseHttpStatusCode(String statusLine) {
        if (statusLine == null) return -1;
        String trimmed = statusLine.trim();
        if (!trimmed.startsWith("HTTP/")) return -1;
        int sp1 = trimmed.indexOf(' ');
        if (sp1 < 0) return -1;
        while (sp1 < trimmed.length() && trimmed.charAt(sp1) == ' ') {
            sp1++;
        }
        int end = sp1;
        while (end < trimmed.length() && Character.isDigit(trimmed.charAt(end))) {
            end++;
        }
        if (end <= sp1) return -1;
        try {
            return Integer.parseInt(trimmed.substring(sp1, end));
        } catch (NumberFormatException ex) {
            return -1;
        }
    }

    private static String readHttpLine(InputStream in) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream(128);
        int b;
        while ((b = in.read()) != -1) {
            if (b == '\n') break;
            if (b != '\r') {
                buf.write(b);
            }
            if (buf.size() > 8192) {
                throw new IOException("HTTP 响应头过长");
            }
        }
        if (b == -1 && buf.size() == 0) {
            return null;
        }
        return new String(buf.toByteArray(), StandardCharsets.US_ASCII);
    }

    private static boolean isNumericIpHost(String host) {
        if (host == null || host.isEmpty()) return false;
        if (host.contains(":")) return true;
        for (int i = 0; i < host.length(); i++) {
            char c = host.charAt(i);
            if ((c < '0' || c > '9') && c != '.') return false;
        }
        return true;
    }

    private static void performProxyConnect(Socket proxySocket, String host, int port) throws IOException {
        String hostPort = (host.contains(":") ? "[" + host + "]" : host) + ":" + port;
        String req = "CONNECT " + hostPort + " HTTP/1.1\r\n"
                + "Host: " + hostPort + "\r\n"
                + "Proxy-Connection: keep-alive\r\n\r\n";
        OutputStream out = proxySocket.getOutputStream();
        out.write(req.getBytes(StandardCharsets.US_ASCII));
        out.flush();

        InputStream in = proxySocket.getInputStream();
        String statusLine = readHttpLine(in);
        int code = parseHttpStatusCode(statusLine);
        if (code < 200 || code >= 300) {
            throw new IOException("代理 CONNECT 失败（HTTP " + code + "）");
        }
        String line;
        while ((line = readHttpLine(in)) != null && !line.isEmpty()) {
            // Drain proxy headers before TLS handshake
        }
    }

    static int mkcolHttps(URL dirUrl, String username, String password) throws Exception {
        return mkcolHttps(
                dirUrl,
                username,
                password,
                HttpsURLConnection.getDefaultSSLSocketFactory(),
                null);
    }

    static int mkcolHttps(
            URL dirUrl,
            String username,
            String password,
            SSLSocketFactory sslFactory,
            HostnameVerifier hostnameVerifier)
            throws Exception {
        if (!"https".equalsIgnoreCase(dirUrl.getProtocol())) {
            throw new IllegalArgumentException("MKCOL 仅支持 https:// 地址");
        }
        String auth = basicAuthHeader(username, password);
        String host = dirUrl.getHost();
        int port = dirUrl.getPort() > 0 ? dirUrl.getPort() : 443;
        String rawPath = dirUrl.toURI().getRawPath();
        if (rawPath == null || rawPath.isEmpty()) rawPath = "/";
        if (!rawPath.endsWith("/")) rawPath += "/";

        Proxy selectedProxy = Proxy.NO_PROXY;
        try {
            List<Proxy> proxies = ProxySelector.getDefault().select(dirUrl.toURI());
            if (proxies != null) {
                for (Proxy p : proxies) {
                    if (p != null && p.type() == Proxy.Type.HTTP && p.address() instanceof InetSocketAddress) {
                        selectedProxy = p;
                        break;
                    }
                }
            }
        } catch (Exception ignored) {
        }

        Socket baseSocket = new Socket();
        SSLSocket sslSocket = null;
        try {
            if (selectedProxy.type() == Proxy.Type.HTTP && selectedProxy.address() instanceof InetSocketAddress) {
                baseSocket.connect(selectedProxy.address(), 10000);
                baseSocket.setSoTimeout(20000);
                performProxyConnect(baseSocket, host, port);
            } else {
                baseSocket.connect(new InetSocketAddress(host, port), 10000);
                baseSocket.setSoTimeout(20000);
            }

            SSLSocketFactory effectiveFactory = (sslFactory != null)
                    ? sslFactory
                    : HttpsURLConnection.getDefaultSSLSocketFactory();

            sslSocket = (SSLSocket) effectiveFactory.createSocket(baseSocket, host, port, true);
            SSLParameters params = sslSocket.getSSLParameters();
            params.setEndpointIdentificationAlgorithm("HTTPS");
            if (!isNumericIpHost(host)) {
                params.setServerNames(Collections.<SNIServerName>singletonList(new SNIHostName(host)));
            }
            sslSocket.setSSLParameters(params);
            sslSocket.startHandshake();
            if (hostnameVerifier != null && !hostnameVerifier.verify(host, sslSocket.getSession())) {
                throw new SSLPeerUnverifiedException("主机名验证失败：" + host);
            }

            String hostHeader = (port == 443) ? host : (host + ":" + port);
            StringBuilder req = new StringBuilder();
            req.append("MKCOL ").append(rawPath).append(" HTTP/1.1\r\n");
            req.append("Host: ").append(hostHeader).append("\r\n");
            req.append("Authorization: ").append(auth).append("\r\n");
            req.append("User-Agent: RiJi-Android/3.3\r\n");
            req.append("Content-Length: 0\r\n");
            req.append("Connection: close\r\n\r\n");

            OutputStream out = sslSocket.getOutputStream();
            out.write(req.toString().getBytes(StandardCharsets.US_ASCII));
            out.flush();

            String statusLine = readHttpLine(sslSocket.getInputStream());
            int code = parseHttpStatusCode(statusLine);
            if (code <= 0) {
                throw new IOException("WebDAV MKCOL 返回无效响应：" + statusLine);
            }
            return code;
        } finally {
            if (sslSocket != null) {
                try {
                    sslSocket.close();
                } catch (Exception ignored) {
                }
            }
            try {
                baseSocket.close();
            } catch (Exception ignored) {
            }
        }
    }

    static void ensureBaseDirectoryPath(URL dirUrl, String username, String password) throws Exception {
        String full = dirUrl.toString();
        int davIdx = full.indexOf("/dav/");
        String rootStr;
        String rel;
        if (davIdx > 0) {
            rootStr = full.substring(0, davIdx + 5);
            rel = full.substring(davIdx + 5);
        } else {
            rootStr = dirUrl.getProtocol() + "://" + dirUrl.getAuthority() + "/";
            rel = dirUrl.getPath();
        }
        String[] rawSegs = rel.split("/");
        java.util.List<String> segs = new java.util.ArrayList<String>();
        for (String s : rawSegs) {
            if (s != null && !s.trim().isEmpty()) {
                segs.add(java.net.URLDecoder.decode(s.trim(), "UTF-8"));
            }
        }
        if (!segs.isEmpty()) {
            ensureSubdirectories(
                    normalizeDirUrl(rootStr),
                    segs.toArray(new String[0]),
                    username,
                    password);
        }
    }

    static void ensureSubdirectories(URL baseDir, String[] segments, String username, String password)
            throws Exception {
        ensureSubdirectories(
                baseDir,
                segments,
                username,
                password,
                HttpsURLConnection.getDefaultSSLSocketFactory(),
                null);
    }

    static void ensureSubdirectories(
            URL baseDir,
            String[] segments,
            String username,
            String password,
            SSLSocketFactory sslFactory,
            HostnameVerifier hostnameVerifier)
            throws Exception {
        if (segments == null || segments.length == 0) return;
        URL cur = baseDir;
        for (String seg : segments) {
            if (seg == null || seg.trim().isEmpty()) continue;
            cur = cur.toURI().resolve(encodePathSegment(seg.trim()) + "/").toURL();
            int status = mkcolHttps(cur, username, password, sslFactory, hostnameVerifier);
            if (status == 200 || status == 201 || status == 204
                    || status == 301 || status == 302 || status == 405) {
                continue;
            }
            throw new IOException("WebDAV 返回 HTTP " + status);
        }
    }

    private static void request(
            String method, URL target, String username, String password, byte[] body, String contentType)
            throws Exception {
        String auth = basicAuthHeader(username, password);
        HttpsURLConnection c = (HttpsURLConnection) target.openConnection();
        try {
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(10000);
            c.setReadTimeout(20000);
            c.setRequestMethod(method);
            c.setRequestProperty("Authorization", auth);
            if (body != null) {
                c.setRequestProperty("Content-Type", contentType);
                c.setFixedLengthStreamingMode(body.length);
                c.setDoOutput(true);
                try (OutputStream out = c.getOutputStream()) {
                    out.write(body);
                }
            }
            int status = c.getResponseCode();
            if (status < 200 || status >= 300) {
                throw new WebDavHttpException(status);
            }
        } finally {
            c.disconnect();
        }
    }


    static void uploadJson(URL target, String username, String password, String json) throws Exception {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        try {
            request("PUT", target, username, password, bytes, "application/json; charset=utf-8");
        } catch (WebDavHttpException ex) {
            if (ex.status != 404 && ex.status != 409) throw ex;
            String full = target.toString();
            int lastSlash = full.lastIndexOf('/');
            if (lastSlash > 0) {
                ensureBaseDirectoryPath(normalizeDirUrl(full.substring(0, lastSlash + 1)), username, password);
            }
            request("PUT", target, username, password, bytes, "application/json; charset=utf-8");
        }
    }

    static void deleteSilently(URL target, String username, String password) {
        try {
            request("DELETE", target, username, password, null, null);
        } catch (Exception ignored) {
        }
    }

    static void uploadMarkdown(
            String dirUrl, String username, String password, String filename, String markdown)
            throws Exception {
        URL base = normalizeDirUrl(dirUrl);
        URL target = base.toURI().resolve(encodePathSegment(filename)).toURL();
        byte[] bytes = markdown.getBytes(StandardCharsets.UTF_8);
        try {
            request("PUT", target, username, password, bytes, "text/markdown; charset=utf-8");
        } catch (WebDavHttpException ex) {
            if (ex.status != 404 && ex.status != 409) throw ex;
            ensureBaseDirectoryPath(base, username, password);
            request("PUT", target, username, password, bytes, "text/markdown; charset=utf-8");
        }
    }

    static String uploadBinary(
            String rootDirUrl,
            String[] subdirs,
            String filename,
            String username,
            String password,
            byte[] bytes,
            String contentType)
            throws Exception {
        URL base = normalizeDirUrl(rootDirUrl);
        StringBuilder rel = new StringBuilder();
        if (subdirs != null) {
            for (String s : subdirs) {
                if (s == null || s.trim().isEmpty()) continue;
                rel.append(encodePathSegment(s.trim())).append('/');
            }
        }
        rel.append(encodePathSegment(filename));
        URL target = base.toURI().resolve(rel.toString()).toURL();
        try {
            request("PUT", target, username, password, bytes, contentType);
        } catch (WebDavHttpException ex) {
            if (ex.status != 404 && ex.status != 409) throw ex;
            ensureBaseDirectoryPath(base, username, password);
            if (subdirs != null && subdirs.length > 0) {
                ensureSubdirectories(base, subdirs, username, password);
            }
            request("PUT", target, username, password, bytes, contentType);
        }
        StringBuilder display = new StringBuilder();
        if (subdirs != null) {
            for (String s : subdirs) {
                if (s != null && !s.trim().isEmpty()) display.append(s.trim()).append('/');
            }
        }
        return display.append(filename).toString();
    }

    static String uploadMarkdown(
            String dirUrl,
            String username,
            String password,
            String day,
            boolean organizeByYearMonth,
            String markdown)
            throws Exception {
        URL base = normalizeDirUrl(dirUrl);
        URL target = resolveDayUrl(base, day, organizeByYearMonth);
        byte[] bytes = markdown.getBytes(StandardCharsets.UTF_8);
        String contentType = "text/markdown; charset=utf-8";
        try {
            request("PUT", target, username, password, bytes, contentType);
        } catch (WebDavHttpException ex) {
            if (ex.status != 404 && ex.status != 409) throw ex;
            ensureBaseDirectoryPath(base, username, password);
            if (organizeByYearMonth) {
                String year = SyncScheduler.yearOf(day);
                String monthFolder = SyncScheduler.monthFolderOf(day);
                ensureSubdirectories(base, new String[]{year, monthFolder}, username, password);
            }
            request("PUT", target, username, password, bytes, contentType);
        }
        return relativeDayPath(day, organizeByYearMonth);
    }

    static boolean isSameOrigin(URL a, URL b) {
        if (a == null || b == null) return false;
        if (!a.getProtocol().equalsIgnoreCase(b.getProtocol())) return false;
        String hostA = a.getHost() == null ? "" : a.getHost().toLowerCase(Locale.ROOT);
        String hostB = b.getHost() == null ? "" : b.getHost().toLowerCase(Locale.ROOT);
        if (!hostA.equals(hostB)) return false;
        int portA = a.getPort() > 0 ? a.getPort() : a.getDefaultPort();
        int portB = b.getPort() > 0 ? b.getPort() : b.getDefaultPort();
        return portA == portB;
    }

    static URL resolveRedirectUrl(URL current, String location) throws Exception {
        if (location == null || location.trim().isEmpty()) {
            throw new IOException("服务端返回重定向但缺少 Location");
        }
        URL next = current.toURI().resolve(location.trim()).toURL();
        if (!"https".equalsIgnoreCase(next.getProtocol()) || next.getHost() == null) {
            throw new IOException("拒绝非 HTTPS 重定向目标");
        }
        return next;
    }

    private static HttpsURLConnection openGetWithRedirects(
            URL initialUrl, String authHeaderOrNull, String acceptOrNull) throws Exception {
        URL current = initialUrl;
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            if (!"https".equalsIgnoreCase(current.getProtocol())) {
                throw new IllegalArgumentException("仅支持 https:// 下载地址");
            }
            HttpsURLConnection c = (HttpsURLConnection) current.openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(15000);
            c.setReadTimeout(30000);
            c.setRequestMethod("GET");
            c.setRequestProperty("User-Agent", "RiJi-Android/3.3");
            if (acceptOrNull != null && !acceptOrNull.trim().isEmpty()) {
                c.setRequestProperty("Accept", acceptOrNull);
            }
            if (authHeaderOrNull != null && !authHeaderOrNull.isEmpty() && isSameOrigin(initialUrl, current)) {
                c.setRequestProperty("Authorization", authHeaderOrNull);
            }
            int status = c.getResponseCode();
            if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                current = resolveRedirectUrl(current, loc);
                continue;
            }
            return c;
        }
        throw new IOException("HTTP 重定向次数过多");
    }

    static String downloadText(URL target, String authHeaderOrNull) throws Exception {
        HttpsURLConnection c = openGetWithRedirects(target, authHeaderOrNull, null);
        try {
            int status = c.getResponseCode();
            if (status == 404 || status == 410) {
                return null;
            }
            if (status < 200 || status >= 300) {
                throw new IOException("HTTP " + status);
            }
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int total = 0;
                int n;
                while ((n = in.read(buf)) != -1) {
                    total += n;
                    if (total > MAX_TEXT_BYTES) {
                        throw new IOException("文本文件过大（超过 2 MB）");
                    }
                    out.write(buf, 0, n);
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            c.disconnect();
        }
    }

    static String downloadDayMarkdown(
            String dirUrl, String username, String password, String day, boolean organizeByYearMonth)
            throws Exception {
        URL base = normalizeDirUrl(dirUrl);
        String auth = basicAuthHeader(username, password);
        URL primary = resolveDayUrl(base, day, organizeByYearMonth);
        try {
            String text = downloadText(primary, auth);
            if (text != null) return text;
        } catch (IOException ex) {
            if (!ex.getMessage().startsWith("HTTP ")) throw ex;
            throw new IOException("WebDAV 返回 " + ex.getMessage());
        }
        URL fallback = resolveDayUrl(base, day, !organizeByYearMonth);
        try {
            return downloadText(fallback, auth);
        } catch (IOException ex) {
            if (!ex.getMessage().startsWith("HTTP ")) throw ex;
            throw new IOException("WebDAV 返回 " + ex.getMessage());
        }
    }

    static String downloadToFile(
            URL target,
            String authHeaderOrNull,
            String acceptOrNull,
            File destFile,
            ProgressListener listener)
            throws Exception {
        File parent = destFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("无法创建下载目录");
        }
        HttpsURLConnection c = openGetWithRedirects(target, authHeaderOrNull, acceptOrNull);
        try {
            int status = c.getResponseCode();
            if (status < 200 || status >= 300) {
                throw new IOException("HTTP " + status);
            }
            long contentLen = c.getContentLengthLong();
            if (contentLen > MAX_FILE_BYTES) {
                throw new IOException("下载文件过大（超过 100 MB）");
            }
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (InputStream in = new BufferedInputStream(c.getInputStream());
                 FileOutputStream out = new FileOutputStream(destFile)) {
                byte[] buf = new byte[16384];
                long total = 0L;
                long lastNotify = 0L;
                int n;
                while ((n = in.read(buf)) != -1) {
                    total += n;
                    if (total > MAX_FILE_BYTES) {
                        throw new IOException("下载文件过大（超过 100 MB）");
                    }
                    md.update(buf, 0, n);
                    out.write(buf, 0, n);
                    if (listener != null && (total - lastNotify >= 65536 || total == contentLen)) {
                        lastNotify = total;
                        listener.onProgress(total, contentLen);
                    }
                }
                if (listener != null) {
                    listener.onProgress(total, contentLen);
                }
                out.getFD().sync();
            }
            byte[] dig = md.digest();
            char[] hexDigits = "0123456789abcdef".toCharArray();
            char[] outHex = new char[dig.length * 2];
            for (int i = 0; i < dig.length; i++) {
                int v = dig[i] & 0xFF;
                outHex[2 * i] = hexDigits[v >>> 4];
                outHex[2 * i + 1] = hexDigits[v & 15];
            }
            return new String(outHex);
        } finally {
            c.disconnect();
        }
    }

    static void testConnection(String dirUrl, String username, String password) throws Exception {
        URL base = normalizeDirUrl(dirUrl);
        byte[] rand = new byte[4];
        new SecureRandom().nextBytes(rand);
        char[] hexDigits = "0123456789abcdef".toCharArray();
        StringBuilder name = new StringBuilder(".probe_");
        for (byte b : rand) {
            name.append(hexDigits[(b & 0xFF) >>> 4]).append(hexDigits[b & 0x0F]);
        }
        name.append(".txt");
        URL target = base.toURI().resolve(name.toString()).toURL();
        byte[] probe = ("probe " + System.currentTimeMillis() + "\n").getBytes(StandardCharsets.UTF_8);
        try {
            request("PUT", target, username, password, probe, "text/plain; charset=utf-8");
        } catch (WebDavHttpException ex) {
            if (ex.status != 404 && ex.status != 409) throw ex;
            ensureBaseDirectoryPath(base, username, password);
            request("PUT", target, username, password, probe, "text/plain; charset=utf-8");
        }
        request("DELETE", target, username, password, null, null);
    }

    static String explainSavedSyncError(String message) {
        if (LOOPBACK_IPV4.matcher(message.trim()).matches()) {
            return LOOPBACK_HINT;
        }
        return message;
    }

    static String explain(Exception ex) {
        if (ex instanceof javax.net.ssl.SSLException) {
            return "HTTPS 证书验证失败，请检查网络或地址";
        }
        if (ex instanceof org.json.JSONException || ex instanceof java.net.URISyntaxException
                || ex instanceof IllegalArgumentException) {
            return ex.getMessage() != null ? ex.getMessage() : "配置格式有误";
        }
        String msg = ex.getMessage();
        if (ex instanceof UnknownHostException || ex instanceof SocketException
                || ex instanceof SocketTimeoutException) {
            if (msg != null && LOOPBACK_IPV4.matcher(msg).find()) return LOOPBACK_HINT;
            if (ex instanceof UnknownHostException) {
                return "无法解析云盘域名，请检查云盘地址及手机网络";
            }
            if (ex instanceof SocketTimeoutException) {
                return "云盘连接超时，请检查手机网络后重试";
            }
            return "无法连接云盘，请检查手机网络及代理设置后重试";
        }
        if (msg != null) {
            if (msg.startsWith("大模型")) {
                return msg;
            }
            if (msg.startsWith("WebDAV 返回 HTTP ") || msg.startsWith("HTTP ")) {
                if (msg.contains("HTTP 401")) return "WebDAV 认证失败（HTTP 401），请核对账号或应用密码";
                if (msg.contains("HTTP 403")) return "WebDAV 无权写入（HTTP 403），请检查目录权限";
                if (msg.contains("HTTP 404") || msg.contains("HTTP 409")) {
                    return "WebDAV 目标目录不存在（" + msg + "），请先在坚果云新建该目录";
                }
                return msg;
            }
            if (!msg.trim().isEmpty()) {
                return explainSavedSyncError(msg);
            }
        }
        return "无法连接网络或目标服务器，请检查手机网络状态与配置";
    }
}
