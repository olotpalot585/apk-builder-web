package com.apkbuilder.web;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** ছোট ও নির্ভরতাহীন JSON parser ও writer। */
public final class JsonUtil {

    /** JSON string → Map (root object)। */
    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseObject(String s) {
        Parser p = new Parser(s);
        Object o = p.parseValue();
        p.skipWs();
        if (!(o instanceof Map)) throw new IllegalArgumentException("Not a JSON root object");
        return (Map<String, Object>) o;
    }

    public static String str(Object o) { return o == null ? null : o.toString(); }

    public static boolean bool(Object o) {
        if (o instanceof Boolean) return (Boolean) o;
        return o != null && "true".equals(o.toString());
    }

    /** JSON string value-তে বসানোর জন্য escape। */
    public static String esc(String v) {
        if (v == null) return "";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default:
                    if (c < 0x20) b.append(String.format("\\u%04x", (int) c));
                    else b.append(c);
            }
        }
        return b.toString();
    }

    private static final class Parser {
        private final String s;
        private int i = 0;

        Parser(String s) { this.s = s; }

        Object parseValue() {
            skipWs();
            char c = peek();
            switch (c) {
                case '{': return parseObject();
                case '[': return parseArray();
                case '"': return parseString();
                case 't': expect("true"); return Boolean.TRUE;
                case 'f': expect("false"); return Boolean.FALSE;
                case 'n': expect("null"); return null;
                default: return parseNumber();
            }
        }

        private Map<String, Object> parseObject() {
            Map<String, Object> m = new LinkedHashMap<>();
            i++; // {
            skipWs();
            if (peek() == '}') { i++; return m; }
            while (true) {
                skipWs();
                String key = parseString();
                skipWs();
                if (peek() != ':') throw err("':' expected");
                i++;
                m.put(key, parseValue());
                skipWs();
                char c = peek();
                if (c == ',') { i++; continue; }
                if (c == '}') { i++; return m; }
                throw err("',' or '}' expected");
            }
        }

        private List<Object> parseArray() {
            List<Object> l = new ArrayList<>();
            i++; // [
            skipWs();
            if (peek() == ']') { i++; return l; }
            while (true) {
                l.add(parseValue());
                skipWs();
                char c = peek();
                if (c == ',') { i++; continue; }
                if (c == ']') { i++; return l; }
                throw err("',' or ']' expected");
            }
        }

        private String parseString() {
            if (peek() != '"') throw err("string expected");
            i++;
            StringBuilder b = new StringBuilder();
            while (true) {
                char c = s.charAt(i++);
                if (c == '"') return b.toString();
                if (c == '\\') {
                    char e = s.charAt(i++);
                    switch (e) {
                        case '"': b.append('"'); break;
                        case '\\': b.append('\\'); break;
                        case '/': b.append('/'); break;
                        case 'n': b.append('\n'); break;
                        case 'r': b.append('\r'); break;
                        case 't': b.append('\t'); break;
                        case 'b': b.append('\b'); break;
                        case 'f': b.append('\f'); break;
                        case 'u':
                            b.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                            i += 4;
                            break;
                        default: throw err("Unknown escape: \\" + e);
                    }
                } else b.append(c);
            }
        }

        private Object parseNumber() {
            int start = i;
            while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
            String n = s.substring(start, i);
            if (n.isEmpty()) throw err("Expected a value");
            if (n.indexOf('.') < 0 && n.indexOf('e') < 0 && n.indexOf('E') < 0) {
                try { return Long.parseLong(n); } catch (NumberFormatException ignore) { }
            }
            return Double.parseDouble(n);
        }

        private void expect(String word) {
            if (!s.startsWith(word, i)) throw err("'" + word + "' expected");
            i += word.length();
        }

        private char peek() {
            if (i >= s.length()) throw err("Unexpected end of input");
            return s.charAt(i);
        }

        private void skipWs() {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        }

        private IllegalArgumentException err(String msg) {
            return new IllegalArgumentException("JSON parse error (position " + i + "): " + msg);
        }
    }
}
