package com.yejun.onembps;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

/**
 * Media URL / HLS playlist helpers shared by MainActivity and
 * VideoPlayerActivity. Pure Java + org.json (part of the Android framework)
 * so everything here is easy to unit-test on a desktop JVM too.
 */
public final class MediaUtils {

    private MediaUtils() {}

    public static class Variant {
        public String url = "";
        public int width = 0;
        public int height = 0;
        public int bandwidth = 0;
        public int averageBandwidth = 0;
        public String label = "";

        public Variant() {}

        public Variant(String url, int width, int height, int bandwidth, int averageBandwidth, String label) {
            this.url = url;
            this.width = width;
            this.height = height;
            this.bandwidth = bandwidth;
            this.averageBandwidth = averageBandwidth;
            this.label = label;
        }
    }

    /** "hls" | "dash" | "mp4" | "webm" | "mov" | "" — based on the URL only. */
    public static String mediaKind(String url) {
        if (url == null) return "";
        String s = url.toLowerCase(Locale.ROOT).trim();
        if (s.isEmpty()) return "";
        if (s.startsWith("blob:") || s.startsWith("data:") || s.startsWith("file:")
                || s.startsWith("about:") || s.startsWith("javascript:")) return "";
        int hash = s.indexOf('#');
        if (hash >= 0) s = s.substring(0, hash);
        String path = s;
        String query = "";
        int q = path.indexOf('?');
        if (q >= 0) {
            query = path.substring(q + 1);
            path = path.substring(0, q);
        }
        if (path.endsWith(".m3u8")) return "hls";
        if (path.endsWith(".mpd")) return "dash";
        if (path.endsWith(".mp4") || path.endsWith(".m4v")) return "mp4";
        if (path.endsWith(".webm")) return "webm";
        if (path.endsWith(".mov")) return "mov";
        if (query.contains("format=m3u8") || query.contains("type=m3u8")
                || query.contains("ext=m3u8") || query.contains("output=m3u8")) return "hls";
        if (query.contains("format=mpd") || query.contains("type=mpd")
                || query.contains("ext=mpd") || query.contains("output=mpd")) return "dash";
        if (query.contains("format=mp4") || query.contains("type=mp4")
                || query.contains("ext=mp4") || query.contains("output=mp4")) return "mp4";
        return "";
    }

    public static boolean isMediaUrl(String url) {
        return !mediaKind(url).isEmpty();
    }

    /** MIME type for an external ACTION_VIEW intent. */
    public static String mimeForUrl(String url, String fallbackKind) {
        String kind = mediaKind(url);
        if (kind.isEmpty()) kind = fallbackKind == null ? "" : fallbackKind.toLowerCase(Locale.ROOT);
        if ("hls".equals(kind)) return "application/x-mpegURL";
        if ("dash".equals(kind)) return "application/dash+xml";
        if ("webm".equals(kind)) return "video/webm";
        if ("mp4".equals(kind) || "mov".equals(kind)) return "video/mp4";
        return "video/*";
    }

    public static String kindLabel(String kind) {
        if (kind == null) return "VIDEO";
        String k = kind.toLowerCase(Locale.ROOT);
        if ("hls".equals(k)) return "HLS";
        if ("dash".equals(k)) return "DASH";
        if ("mp4".equals(k)) return "MP4";
        if ("webm".equals(k)) return "WEBM";
        if ("mov".equals(k)) return "MOV";
        if ("net".equals(k) || k.isEmpty()) return "VIDEO";
        return k.toUpperCase(Locale.ROOT);
    }

    /** Bitrate ceiling (bps) used when no HLS variant list is available. */
    public static int presetBitrateForHeight(int height) {
        if (height <= 0) return 0;
        if (height <= 144) return 300000;
        if (height <= 240) return 500000;
        if (height <= 360) return 850000;
        if (height <= 480) return 1200000;
        if (height <= 720) return 2500000;
        return 5000000;
    }

    /** Resolves a (possibly relative) URI from an HLS playlist against its URL. */
    public static String resolveUrl(String baseUrl, String reference) {
        if (reference == null) return "";
        String ref = reference.trim();
        if (ref.isEmpty()) return "";
        String lower = ref.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")) return ref;
        try {
            if (baseUrl != null && !baseUrl.isEmpty()) {
                URI base = URI.create(baseUrl);
                URI resolved = base.resolve(ref);
                if (resolved != null) return resolved.toString();
            }
        } catch (Exception ignored) {}
        return ref;
    }

    private static String parseAttr(String attrs, String key) {
        if (attrs == null) return "";
        String target = key.toUpperCase(Locale.ROOT);
        int i = 0;
        int n = attrs.length();
        while (i < n) {
            while (i < n && (attrs.charAt(i) == ' ' || attrs.charAt(i) == ',')) i++;
            if (i >= n) break;
            int eq = attrs.indexOf('=', i);
            if (eq < 0) break;
            String k = attrs.substring(i, eq).trim().toUpperCase(Locale.ROOT);
            i = eq + 1;
            String val;
            if (i < n && attrs.charAt(i) == '"') {
                int end = attrs.indexOf('"', i + 1);
                if (end < 0) {
                    val = attrs.substring(i + 1);
                    i = n;
                } else {
                    val = attrs.substring(i + 1, end);
                    i = end + 1;
                }
            } else {
                int comma = attrs.indexOf(',', i);
                if (comma < 0) {
                    val = attrs.substring(i);
                    i = n;
                } else {
                    val = attrs.substring(i, comma);
                    i = comma;
                }
            }
            if (k.equals(target)) return val.trim();
            if (i < n && attrs.charAt(i) == ',') i++;
        }
        return "";
    }

    private static int resolutionPart(String res, boolean height) {
        if (res == null) return 0;
        int x = res.toLowerCase(Locale.ROOT).indexOf('x');
        if (x <= 0) return 0;
        try {
            return height
                    ? Integer.parseInt(res.substring(x + 1).trim())
                    : Integer.parseInt(res.substring(0, x).trim());
        } catch (Exception e) {
            return 0;
        }
    }

    public static int parseHeightFromResolution(String res) {
        return resolutionPart(res, true);
    }

    public static int parseWidthFromResolution(String res) {
        return resolutionPart(res, false);
    }

    /** Parses every #EXT-X-STREAM-INF variant of an HLS master playlist. */
    public static List<Variant> parseMasterPlaylist(String text, String baseUrl) {
        List<Variant> list = new ArrayList<>();
        if (text == null || text.indexOf("#EXT-X-STREAM-INF") < 0) return list;
        String[] lines = text.split("\\r?\n");
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (!line.startsWith("#EXT-X-STREAM-INF")) continue;
            int colon = line.indexOf(':');
            String attrs = colon < 0 ? "" : line.substring(colon + 1);
            int j = i + 1;
            while (j < lines.length && lines[j].trim().isEmpty()) j++;
            if (j >= lines.length || lines[j].trim().startsWith("#")) continue;
            String uri = lines[j].trim();
            Variant v = new Variant();
            v.url = resolveUrl(baseUrl, uri);
            String res = parseAttr(attrs, "RESOLUTION");
            v.width = parseWidthFromResolution(res);
            v.height = parseHeightFromResolution(res);
            v.bandwidth = parsePositiveInt(parseAttr(attrs, "BANDWIDTH"));
            v.averageBandwidth = parsePositiveInt(parseAttr(attrs, "AVERAGE-BANDWIDTH"));
            if (v.bandwidth <= 0) v.bandwidth = v.averageBandwidth;
            if (v.height > 0) v.label = v.height + "p";
            else if (v.bandwidth > 0) v.label = Math.round(v.bandwidth / 1000f) + "k";
            else v.label = "자동";
            list.add(v);
            i = j;
        }
        return dedupeAndSort(list);
    }

    private static int parsePositiveInt(String s) {
        try {
            int n = Integer.parseInt(s.trim());
            return Math.max(0, n);
        } catch (Exception e) {
            return 0;
        }
    }

    private static List<Variant> dedupeAndSort(List<Variant> in) {
        List<Variant> out = new ArrayList<>();
        if (in == null) return out;
        for (Variant v : in) {
            if (v == null || v.url == null || v.url.isEmpty()) continue;
            boolean dup = false;
            for (Variant e : out) {
                if (e.url.equals(v.url)) { dup = true; break; }
            }
            if (!dup) out.add(v);
        }
        Collections.sort(out, new Comparator<Variant>() {
            @Override
            public int compare(Variant a, Variant b) {
                if (a.height != b.height) return Integer.compare(a.height, b.height);
                return Integer.compare(a.bandwidth, b.bandwidth);
            }
        });
        return out;
    }

    public static String variantsToJson(List<Variant> list) {
        JSONArray arr = new JSONArray();
        if (list != null) {
            for (Variant v : list) {
                if (v == null) continue;
                try {
                    JSONObject o = new JSONObject();
                    o.put("url", v.url == null ? "" : v.url);
                    o.put("width", v.width);
                    o.put("height", v.height);
                    o.put("bandwidth", v.bandwidth);
                    o.put("averageBandwidth", v.averageBandwidth);
                    o.put("label", v.label == null ? "" : v.label);
                    arr.put(o);
                } catch (Exception ignored) {}
            }
        }
        return arr.toString();
    }

    public static List<Variant> variantsFromJson(String json) {
        List<Variant> out = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Variant v = new Variant();
                v.url = o.optString("url", "");
                if (v.url.isEmpty()) continue;
                v.width = o.optInt("width", 0);
                v.height = o.optInt("height", 0);
                v.bandwidth = o.optInt("bandwidth", 0);
                v.averageBandwidth = o.optInt("averageBandwidth", 0);
                if (v.bandwidth <= 0) v.bandwidth = v.averageBandwidth;
                v.label = o.optString("label", "");
                if (v.label.isEmpty()) {
                    if (v.height > 0) v.label = v.height + "p";
                    else if (v.bandwidth > 0) v.label = Math.round(v.bandwidth / 1000f) + "k";
                    else v.label = "자동";
                }
                out.add(v);
            }
        } catch (Exception ignored) {}
        return dedupeAndSort(out);
    }

    private static long qualityScore(Variant v) {
        long h = Math.max(0, v.height);
        long bw = Math.max(0, v.bandwidth);
        return (h << 32) + bw;
    }

    /**
     * Best variant for a height ceiling: the highest-quality variant whose
     * height is <= maxHeight; if none fits, the lowest variant overall.
     * Returns null when there are no variants.
     */
    public static Variant pickVariantForHeight(List<Variant> variants, int maxHeight) {
        if (variants == null || variants.isEmpty()) return null;
        Variant best = null;
        Variant lowest = null;
        for (Variant v : variants) {
            if (lowest == null || qualityScore(v) < qualityScore(lowest)) lowest = v;
            if (v.height > 0 && v.height <= maxHeight) {
                if (best == null || qualityScore(v) > qualityScore(best)) best = v;
            }
        }
        return best != null ? best : lowest;
    }

    /** Sorted unique heights (>0) of the variants. */
    public static List<Integer> distinctHeights(List<Variant> variants) {
        TreeSet<Integer> set = new TreeSet<>();
        if (variants != null) {
            for (Variant v : variants) {
                if (v.height > 0) set.add(v.height);
            }
        }
        return new ArrayList<>(set);
    }

    /** Short label like "HLS 1080p" or "MP4" for the browser toolbar button. */
    public static String summaryLabel(String kind, String variantsJson) {
        List<Variant> vs = variantsFromJson(variantsJson);
        int maxH = 0;
        for (Variant v : vs) maxH = Math.max(maxH, v.height);
        String k = kindLabel(kind);
        if (maxH > 0) return k + " " + maxH + "p";
        return k;
    }

    /**
     * "scheme://host[:port]" of a page URL, sent as the Origin header so
     * player requests look like the page's own requests to the stream host.
     */
    public static String originOfUrl(String url) {
        if (url == null || url.isEmpty()) return "";
        try {
            URI u = URI.create(url.trim());
            String scheme = u.getScheme();
            String host = u.getHost();
            if (scheme == null || host == null || scheme.isEmpty() || host.isEmpty()) return "";
            int port = u.getPort();
            if (port > 0) return scheme.toLowerCase(Locale.ROOT) + "://" + host + ":" + port;
            return scheme.toLowerCase(Locale.ROOT) + "://" + host;
        } catch (Exception e) {
            return "";
        }
    }

    /** Merges several Cookie header strings, keeping the first value of each name. */
    public static String mergeCookieHeaders(String... cookieHeaders) {
        LinkedHashMap<String, String> map = new LinkedHashMap<>();
        if (cookieHeaders != null) {
            for (String header : cookieHeaders) {
                if (header == null || header.isEmpty()) continue;
                String[] parts = header.split(";");
                for (String p : parts) {
                    int eq = p.indexOf('=');
                    if (eq <= 0) continue;
                    String k = p.substring(0, eq).trim();
                    String v = p.substring(eq + 1).trim();
                    if (!k.isEmpty() && !map.containsKey(k)) map.put(k, v);
                }
            }
        }
        if (map.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : map.entrySet()) {
            if (sb.length() > 0) sb.append("; ");
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return sb.toString();
    }

    /** Human hint for an HTTP status code received by the player. */
    public static String httpErrorHint(int code) {
        if (code == 400) return "잘못된 요청";
        if (code == 401) return "인증 필요 — 로그인·토큰 만료 가능";
        if (code == 403) return "거부됨 — Origin/Referer 또는 토큰 만료 가능";
        if (code == 404) return "찾을 수 없음 — 주소 만료·삭제 가능";
        if (code == 410) return "만료된 링크";
        if (code == 429) return "요청이 너무 많아요 — 잠시 후 다시 시도";
        if (code >= 500 && code <= 599) return "사이트 서버 오류 — 잠시 후 다시 시도";
        if (code >= 400 && code <= 499) return "요청이 거부됨";
        return "요청 실패";
    }

    /** host + shortened path of a URL, without query tokens (for the error screen). */
    public static String shortHostPath(String url) {
        if (url == null || url.isEmpty()) return "";
        try {
            URI u = URI.create(url.trim());
            String host = u.getHost();
            if (host == null || host.isEmpty()) return "";
            String path = u.getPath() == null ? "" : u.getPath();
            if (path.length() > 48) path = "…" + path.substring(path.length() - 47);
            return host + path;
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * Error screen detail text.
     *
     * @param codeName       PlaybackException.getErrorCodeName()
     * @param httpCode       HttpDataSource.InvalidResponseCodeException.responseCode (0 if none)
     * @param responseMessage HTTP response message (may be empty)
     * @param failedUrl      URL from the failing DataSpec (may be empty)
     * @param pageHttpStatus HTTP status the WebView page received for the same stream (0 if unknown)
     * @param causeMessage   cause exception message when there was no HTTP response
     */
    public static String describePlaybackError(String codeName, int httpCode, String responseMessage,
                                               String failedUrl, int pageHttpStatus, String causeMessage) {
        StringBuilder sb = new StringBuilder();
        if (httpCode > 0) {
            sb.append("HTTP ").append(httpCode).append(' ').append(httpErrorHint(httpCode));
            if (responseMessage != null && !responseMessage.trim().isEmpty()) {
                sb.append(" (").append(responseMessage.trim()).append(')');
            }
            sb.append('\n');
        } else {
            sb.append(codeName == null || codeName.isEmpty() ? "PLAYBACK_ERROR" : codeName);
            if (causeMessage != null && !causeMessage.trim().isEmpty()) {
                sb.append('\n').append(causeMessage.trim());
            }
            sb.append('\n');
        }
        String hostPath = shortHostPath(failedUrl);
        if (!hostPath.isEmpty()) sb.append("실패한 주소: ").append(hostPath).append('\n');
        if (httpCode >= 400 && pageHttpStatus >= 200 && pageHttpStatus < 300) {
            sb.append("페이지에선 HTTP ").append(pageHttpStatus)
                    .append(" OK로 받았어요 → 플레이어 요청의 Origin/헤더·쿠키가 다르거나 토큰이 만료됐을 수 있어요.\n");
        }
        return sb.toString().trim();
    }
}
