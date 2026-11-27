package org.json;

import java.util.LinkedHashMap;
import java.util.Map;

public class JSONObject {
    public static final Object NULL = new Object() {
        @Override
        public String toString() {
            return "null";
        }
    };

    final Map<String, Object> map = new LinkedHashMap<String, Object>();

    public JSONObject() {}

    public JSONObject(String json) {
        if (json == null) throw new JSONException("Null JSON");
        JSONParser p = new JSONParser(json);
        JSONObject parsed = p.parseObjectTop();
        map.putAll(parsed.map);
    }

    public JSONObject put(String key, Object value) {
        if (key == null) throw new JSONException("Null key");
        map.put(key, value == null ? NULL : value);
        return this;
    }

    public JSONObject put(String key, int value) {
        return put(key, Integer.valueOf(value));
    }

    public JSONObject put(String key, long value) {
        return put(key, Long.valueOf(value));
    }

    public JSONObject put(String key, double value) {
        return put(key, Double.valueOf(value));
    }

    public JSONObject put(String key, boolean value) {
        return put(key, Boolean.valueOf(value));
    }

    public boolean has(String key) {
        return map.containsKey(key);
    }

    public Object opt(String key) {
        Object v = map.get(key);
        return v == NULL ? null : v;
    }

    public Object get(String key) {
        if (!map.containsKey(key)) throw new JSONException("No value for " + key);
        return map.get(key);
    }

    public String getString(String key) {
        Object v = get(key);
        if (v instanceof String) return (String) v;
        throw new JSONException("Not a string: " + key);
    }

    public String optString(String key) {
        return optString(key, "");
    }

    public String optString(String key, String fallback) {
        Object v = opt(key);
        return v == null ? fallback : String.valueOf(v);
    }

    public int optInt(String key, int fallback) {
        Object v = opt(key);
        if (v instanceof Number) return ((Number) v).intValue();
        if (v instanceof String) {
            try {
                return Integer.parseInt((String) v);
            } catch (NumberFormatException ignored) {
            }
        }
        return fallback;
    }

    public long optLong(String key, long fallback) {
        Object v = opt(key);
        if (v instanceof Number) return ((Number) v).longValue();
        if (v instanceof String) {
            try {
                return Long.parseLong((String) v);
            } catch (NumberFormatException ignored) {
            }
        }
        return fallback;
    }

    public boolean optBoolean(String key, boolean fallback) {
        Object v = opt(key);
        if (v instanceof Boolean) return ((Boolean) v).booleanValue();
        if (v instanceof String) {
            if ("true".equalsIgnoreCase((String) v)) return true;
            if ("false".equalsIgnoreCase((String) v)) return false;
        }
        return fallback;
    }

    public JSONObject optJSONObject(String key) {
        Object v = opt(key);
        return (v instanceof JSONObject) ? (JSONObject) v : null;
    }

    public JSONArray optJSONArray(String key) {
        Object v = opt(key);
        return (v instanceof JSONArray) ? (JSONArray) v : null;
    }

    static String quote(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 4);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\b': sb.append("\\b"); break;
                case '\f': sb.append("\\f"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    static String valueToString(Object v) {
        if (v == null || v == NULL) return "null";
        if (v instanceof JSONObject || v instanceof JSONArray || v instanceof Number || v instanceof Boolean) {
            return v.toString();
        }
        return quote(String.valueOf(v));
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> e : map.entrySet()) {
            if (!first) sb.append(',');
            first = false;
            sb.append(quote(e.getKey())).append(':').append(valueToString(e.getValue()));
        }
        sb.append('}');
        return sb.toString();
    }
}
