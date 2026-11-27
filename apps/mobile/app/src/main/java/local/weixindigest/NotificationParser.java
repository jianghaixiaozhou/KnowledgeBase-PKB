package local.weixindigest;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class NotificationParser {
    static final class Parsed {
        final String chatTitle;
        final String sender;
        final String direction;
        final String body;

        Parsed(String chatTitle, String sender, String direction, String body) {
            this.chatTitle = chatTitle == null ? "" : chatTitle;
            this.sender = sender == null ? "" : sender;
            this.direction = "out".equals(direction) ? "out" : "in";
            this.body = body == null ? "" : body;
        }
    }

    private static final Pattern TRAILING_COUNT_RE = Pattern.compile(
            "(?:\\s*[\\(（\\[]\\s*\\d+\\s*(?:条|条新消息|条未读)?\\s*[\\)）\\]])+$");
    private static final Pattern LEADING_COUNT_RE = Pattern.compile(
            "^[\\[\\(（]\\s*\\d+\\s*条(?:未读|新消息)?\\s*[\\]\\)）]\\s*");
    private static final Pattern SPEAKER_PREFIX_RE = Pattern.compile(
            "^([^:：\\n]{1,32})[:：]\\s*(.+)$");

    private NotificationParser() {}

    static String normalizeChatTitle(String rawTitle) {
        String clean = DigestFormatter.plain(rawTitle);
        if (clean.isEmpty()) return "";
        String stripped = TRAILING_COUNT_RE.matcher(clean).replaceAll("").trim();
        return stripped.isEmpty() ? clean : stripped;
    }

    private static String stripLeadingCount(String cleanBody) {
        if (cleanBody.isEmpty()) return "";
        String stripped = LEADING_COUNT_RE.matcher(cleanBody).replaceFirst("").trim();
        return stripped.isEmpty() ? cleanBody : stripped;
    }

    static Parsed parsePlain(String rawTitle, String rawBody) {
        String chat = normalizeChatTitle(rawTitle);
        String body = stripLeadingCount(DigestFormatter.plain(rawBody));
        String sender = chat;

        if (!body.isEmpty()) {
            Matcher m = SPEAKER_PREFIX_RE.matcher(body);
            if (m.matches()) {
                String candidate = m.group(1).trim();
                String content = m.group(2).trim();
                boolean looksLikeUrlOrTime = content.startsWith("//")
                        || candidate.matches("\\d+")
                        || "http".equalsIgnoreCase(candidate)
                        || "https".equalsIgnoreCase(candidate)
                        || "ftp".equalsIgnoreCase(candidate);
                if (!looksLikeUrlOrTime && !candidate.isEmpty() && !content.isEmpty()) {
                    if (candidate.equals(chat)) {
                        sender = chat;
                        body = content;
                    } else {
                        sender = candidate;
                        body = content;
                    }
                }
            }
        }
        if (chat.isEmpty() && !sender.isEmpty()) {
            chat = sender;
        }
        return new Parsed(chat, sender, "in", body);
    }

    static Parsed parseMessagingMessage(
            String conversationTitle, String baseTitle, String senderName, String selfDisplayName, String text) {
        String cleanConv = normalizeChatTitle(conversationTitle);
        String cleanBase = normalizeChatTitle(baseTitle);
        String cleanSender = DigestFormatter.plain(senderName);
        String cleanSelf = DigestFormatter.plain(selfDisplayName);
        String cleanText = stripLeadingCount(DigestFormatter.plain(text));

        boolean isSelf = !cleanSelf.isEmpty() && cleanSelf.equals(cleanSender);
        String direction = isSelf ? "out" : "in";

        String chat;
        String sender;
        if (!cleanConv.isEmpty()) {
            chat = cleanConv;
            sender = isSelf ? "我" : (!cleanSender.isEmpty() ? cleanSender : cleanConv);
        } else {
            chat = (!isSelf && !cleanSender.isEmpty()) ? cleanSender : cleanBase;
            sender = isSelf ? "我" : (!cleanSender.isEmpty() ? cleanSender : chat);
        }
        if (chat.isEmpty() && !isSelf && !sender.isEmpty()) {
            chat = sender;
        }
        return new Parsed(chat, sender, direction, cleanText);
    }
}
