package org.json;

import java.util.ArrayList;
import java.util.List;

public class JSONArray {
    final List<Object> items = new ArrayList<Object>();

    public JSONArray() {}

    public JSONArray(String json) {
        if (json == null) throw new JSONException("Null JSON");
        JSONParser p = new JSONParser(json);
        JSONArray parsed = p.parseArrayTop();
        items.addAll(parsed.items);
    }

    public int length() {
        return items.size();
    }

    public JSONArray put(Object value) {
        items.add(value == null ? JSONObject.NULL : value);
        return this;
    }

    public JSONArray put(int value) {
        items.add(Integer.valueOf(value));
        return this;
    }

    public JSONArray put(long value) {
        items.add(Long.valueOf(value));
        return this;
    }

    public JSONArray put(boolean value) {
        items.add(Boolean.valueOf(value));
        return this;
    }

    public Object opt(int index) {
        if (index < 0 || index >= items.size()) return null;
        Object v = items.get(index);
        return v == JSONObject.NULL ? null : v;
    }

    public String optString(int index) {
        return optString(index, "");
    }

    public String optString(int index, String fallback) {
        Object v = opt(index);
        return v == null ? fallback : String.valueOf(v);
    }

    public JSONObject optJSONObject(int index) {
        Object v = opt(index);
        return (v instanceof JSONObject) ? (JSONObject) v : null;
    }

    public JSONObject getJSONObject(int index) {
        Object v = opt(index);
        if (v instanceof JSONObject) return (JSONObject) v;
        throw new JSONException("Value at " + index + " is not a JSONObject");
    }

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append(JSONObject.valueToString(items.get(i)));
        }
        sb.append(']');
        return sb.toString();
    }
}
