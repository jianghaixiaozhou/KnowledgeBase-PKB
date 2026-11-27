package org.json;

final class JSONParser {
    private final String src;
    private int pos;

    JSONParser(String src) {
        this.src = src;
        this.pos = 0;
    }

    private void skipWs() {
        while (pos < src.length()) {
            char c = src.charAt(pos);
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r') pos++;
            else break;
        }
    }

    JSONObject parseObjectTop() {
        skipWs();
        JSONObject obj = parseObject();
        skipWs();
        if (pos != src.length()) throw new JSONException("Trailing characters at " + pos);
        return obj;
    }

    JSONArray parseArrayTop() {
        skipWs();
        JSONArray arr = parseArray();
        skipWs();
        if (pos != src.length()) throw new JSONException("Trailing characters at " + pos);
        return arr;
    }

    private Object parseValue() {
        skipWs();
        if (pos >= src.length()) throw new JSONException("Unexpected EOF");
        char c = src.charAt(pos);
        if (c == '{') return parseObject();
        if (c == '[') return parseArray();
        if (c == '"') return parseString();
        if (c == 't' && src.startsWith("true", pos)) {
            pos += 4;
            return Boolean.TRUE;
        }
        if (c == 'f' && src.startsWith("false", pos)) {
            pos += 5;
            return Boolean.FALSE;
        }
        if (c == 'n' && src.startsWith("null", pos)) {
            pos += 4;
            return JSONObject.NULL;
        }
        if (c == '-' || (c >= '0' && c <= '9')) return parseNumber();
        throw new JSONException("Unexpected char '" + c + "' at " + pos);
    }

    private JSONObject parseObject() {
        pos++; // '{'
        JSONObject obj = new JSONObject();
        skipWs();
        if (pos < src.length() && src.charAt(pos) == '}') {
            pos++;
            return obj;
        }
        while (true) {
            skipWs();
            if (pos >= src.length() || src.charAt(pos) != '"') {
                throw new JSONException("Expected key at " + pos);
            }
            String key = parseString();
            skipWs();
            if (pos >= src.length() || src.charAt(pos) != ':') {
                throw new JSONException("Expected ':' at " + pos);
            }
            pos++;
            Object val = parseValue();
            obj.map.put(key, val);
            skipWs();
            if (pos >= src.length()) throw new JSONException("Unterminated object");
            char next = src.charAt(pos++);
            if (next == '}') return obj;
            if (next != ',') throw new JSONException("Expected ',' or '}' at " + (pos - 1));
        }
    }

    private JSONArray parseArray() {
        pos++; // '['
        JSONArray arr = new JSONArray();
        skipWs();
        if (pos < src.length() && src.charAt(pos) == ']') {
            pos++;
            return arr;
        }
        while (true) {
            Object val = parseValue();
            arr.items.add(val);
            skipWs();
            if (pos >= src.length()) throw new JSONException("Unterminated array");
            char next = src.charAt(pos++);
            if (next == ']') return arr;
            if (next != ',') throw new JSONException("Expected ',' or ']' at " + (pos - 1));
        }
    }

    private String parseString() {
        pos++; // '"'
        StringBuilder sb = new StringBuilder();
        while (pos < src.length()) {
            char c = src.charAt(pos++);
            if (c == '"') return sb.toString();
            if (c == '\\') {
                if (pos >= src.length()) throw new JSONException("Unterminated escape");
                char esc = src.charAt(pos++);
                switch (esc) {
                    case '"': sb.append('"'); break;
                    case '\\': sb.append('\\'); break;
                    case '/': sb.append('/'); break;
                    case 'b': sb.append('\b'); break;
                    case 'f': sb.append('\f'); break;
                    case 'n': sb.append('\n'); break;
                    case 'r': sb.append('\r'); break;
                    case 't': sb.append('\t'); break;
                    case 'u':
                        if (pos + 4 > src.length()) throw new JSONException("Bad \\u escape");
                        sb.append((char) Integer.parseInt(src.substring(pos, pos + 4), 16));
                        pos += 4;
                        break;
                    default:
                        throw new JSONException("Invalid escape \\" + esc);
                }
            } else {
                sb.append(c);
            }
        }
        throw new JSONException("Unterminated string");
    }

    private Number parseNumber() {
        int start = pos;
        if (src.charAt(pos) == '-') pos++;
        while (pos < src.length() && Character.isDigit(src.charAt(pos))) pos++;
        boolean isFloat = false;
        if (pos < src.length() && src.charAt(pos) == '.') {
            isFloat = true;
            pos++;
            while (pos < src.length() && Character.isDigit(src.charAt(pos))) pos++;
        }
        if (pos < src.length() && (src.charAt(pos) == 'e' || src.charAt(pos) == 'E')) {
            isFloat = true;
            pos++;
            if (pos < src.length() && (src.charAt(pos) == '+' || src.charAt(pos) == '-')) pos++;
            while (pos < src.length() && Character.isDigit(src.charAt(pos))) pos++;
        }
        String raw = src.substring(start, pos);
        try {
            if (isFloat) return Double.valueOf(raw);
            long lv = Long.parseLong(raw);
            if (lv >= Integer.MIN_VALUE && lv <= Integer.MAX_VALUE) {
                return Integer.valueOf((int) lv);
            }
            return Long.valueOf(lv);
        } catch (NumberFormatException ex) {
            throw new JSONException("Invalid number: " + raw, ex);
        }
    }
}
