package local.weixindigest;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.location.LocationManager;
import android.os.Build;
import android.os.CancellationSignal;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import javax.net.ssl.HttpsURLConnection;
import org.json.JSONArray;
import org.json.JSONObject;

final class WeatherClient {
    static final double MISSING_TEMP = -999.0;
    static final double MISSING_WIND = -1.0;
    static final int MISSING_INT = -1;
    static final long CACHE_TTL_MS = 2L * 3600L * 1000L;

    static final class CityResult {
        final String name;
        final String admin1;
        final String country;
        final double lat;
        final double lon;

        CityResult(String name, String admin1, String country, double lat, double lon) {
            this.name = name == null ? "" : name.trim();
            this.admin1 = admin1 == null ? "" : admin1.trim();
            this.country = country == null ? "" : country.trim();
            this.lat = lat;
            this.lon = lon;
        }

        String displayLabel() {
            StringBuilder sb = new StringBuilder(name);
            if (!admin1.isEmpty() && !admin1.equals(name)) {
                sb.append(" · ").append(admin1);
            }
            if (!country.isEmpty() && !"中国".equals(country) && !"China".equalsIgnoreCase(country)) {
                sb.append(" (").append(country).append(")");
            }
            return sb.toString();
        }
    }

    static final class WeatherSnapshot {
        final String day;
        final String city;
        final int weatherCode;
        final String conditionText;
        final double tempMin;
        final double tempMax;
        final double tempCurrent;
        final int humidity;
        final double windKmh;
        final double precipMm;
        final long fetchedAtMs;

        WeatherSnapshot(
                String day,
                String city,
                int weatherCode,
                String conditionText,
                double tempMin,
                double tempMax,
                double tempCurrent,
                int humidity,
                double windKmh,
                double precipMm,
                long fetchedAtMs) {
            this.day = day == null ? "" : day.trim();
            this.city = city == null ? "" : city.trim();
            this.weatherCode = weatherCode;
            this.conditionText = (conditionText == null || conditionText.trim().isEmpty())
                    ? wmoCodeToChinese(weatherCode)
                    : conditionText.trim();
            this.tempMin = tempMin;
            this.tempMax = tempMax;
            this.tempCurrent = tempCurrent;
            this.humidity = humidity;
            this.windKmh = windKmh;
            this.precipMm = precipMm;
            this.fetchedAtMs = fetchedAtMs;
        }
    }

    private WeatherClient() {}

    static String wmoCodeToChinese(int code) {
        switch (code) {
            case 0: return "晴";
            case 1: return "大部晴朗";
            case 2: return "多云";
            case 3: return "阴";
            case 45:
            case 48: return "雾";
            case 51: return "毛毛雨";
            case 53: return "小毛毛雨";
            case 55: return "中毛毛雨";
            case 56:
            case 57: return "冻毛毛雨";
            case 61: return "小雨";
            case 63: return "中雨";
            case 65: return "大雨";
            case 66:
            case 67: return "冻雨";
            case 71: return "小雪";
            case 73: return "中雪";
            case 75: return "大雪";
            case 77: return "米雪";
            case 80: return "阵雨";
            case 81: return "中阵雨";
            case 82: return "强阵雨";
            case 85:
            case 86: return "阵雪";
            case 95: return "雷阵雨";
            case 96:
            case 99: return "雷阵雨伴冰雹";
            default: return "未知";
        }
    }

    private static double readDouble(Object val, double fallback) {
        if (val instanceof Number) return ((Number) val).doubleValue();
        if (val instanceof String) {
            try {
                return Double.parseDouble(((String) val).trim());
            } catch (NumberFormatException ignored) {
            }
        }
        return fallback;
    }

    private static int readInt(Object val, int fallback) {
        if (val instanceof Number) return ((Number) val).intValue();
        if (val instanceof String) {
            try {
                return (int) Math.round(Double.parseDouble(((String) val).trim()));
            } catch (NumberFormatException ignored) {
            }
        }
        return fallback;
    }

    private static double optJsonDouble(JSONObject obj, String key, double fallback) {
        return obj == null ? fallback : readDouble(obj.opt(key), fallback);
    }

    private static double optArrayDouble(JSONArray arr, int idx, double fallback) {
        if (arr == null || idx < 0 || idx >= arr.length()) return fallback;
        return readDouble(arr.opt(idx), fallback);
    }

    private static int optArrayInt(JSONArray arr, int idx, int fallback) {
        if (arr == null || idx < 0 || idx >= arr.length()) return fallback;
        return readInt(arr.opt(idx), fallback);
    }

    static List<CityResult> parseGeocodingJson(String json) throws Exception {
        List<CityResult> out = new ArrayList<CityResult>();
        if (json == null || json.trim().isEmpty()) return out;
        JSONObject root = new JSONObject(json.trim());
        JSONArray results = root.optJSONArray("results");
        if (results == null) return out;
        for (int i = 0; i < results.length(); i++) {
            JSONObject item = results.optJSONObject(i);
            if (item == null) continue;
            String name = item.optString("name", "").trim();
            double lat = optJsonDouble(item, "latitude", Double.NaN);
            double lon = optJsonDouble(item, "longitude", Double.NaN);
            if (name.isEmpty() || Double.isNaN(lat) || Double.isNaN(lon)) continue;
            String admin1 = item.optString("admin1", "").trim();
            String country = item.optString("country", "").trim();
            out.add(new CityResult(name, admin1, country, lat, lon));
        }
        return out;
    }

    static WeatherSnapshot parseForecastJson(
            String json, String targetDay, String cityName, long nowMs) throws Exception {
        if (json == null || json.trim().isEmpty()) {
            throw new IOException("天气接口返回为空");
        }
        JSONObject root = new JSONObject(json.trim());
        JSONObject daily = root.optJSONObject("daily");
        if (daily == null) {
            throw new IOException("天气返回缺少 daily 字段");
        }
        JSONArray times = daily.optJSONArray("time");
        if (times == null || times.length() == 0) {
            throw new IOException("天气返回缺少日期列表");
        }
        int matchIdx = -1;
        for (int i = 0; i < times.length(); i++) {
            if (targetDay != null && targetDay.equals(times.optString(i, "").trim())) {
                matchIdx = i;
                break;
            }
        }
        if (matchIdx < 0) {
            matchIdx = times.length() - 1;
        }
        String resolvedDay = times.optString(matchIdx, targetDay == null ? "" : targetDay).trim();
        int dailyCode = optArrayInt(daily.optJSONArray("weather_code"), matchIdx, MISSING_INT);
        double tMin = optArrayDouble(daily.optJSONArray("temperature_2m_min"), matchIdx, MISSING_TEMP);
        double tMax = optArrayDouble(daily.optJSONArray("temperature_2m_max"), matchIdx, MISSING_TEMP);
        double precip = optArrayDouble(daily.optJSONArray("precipitation_sum"), matchIdx, 0.0);
        double dailyWind = optArrayDouble(daily.optJSONArray("wind_speed_10m_max"), matchIdx, MISSING_WIND);

        double tCurr = MISSING_TEMP;
        int humidity = MISSING_INT;
        double currWind = MISSING_WIND;
        int currCode = MISSING_INT;
        JSONObject current = root.optJSONObject("current");
        if (current != null) {
            String curTime = current.optString("time", "").trim();
            if (resolvedDay.isEmpty() || curTime.startsWith(resolvedDay)) {
                tCurr = optJsonDouble(current, "temperature_2m", MISSING_TEMP);
                humidity = readInt(current.opt("relative_humidity_2m"), MISSING_INT);
                currWind = optJsonDouble(current, "wind_speed_10m", MISSING_WIND);
                currCode = readInt(current.opt("weather_code"), MISSING_INT);
            }
        }

        int effectiveCode = dailyCode >= 0 ? dailyCode : currCode;
        double effectiveWind = currWind >= 0 ? currWind : dailyWind;
        return new WeatherSnapshot(
                resolvedDay,
                cityName,
                effectiveCode,
                wmoCodeToChinese(effectiveCode),
                tMin,
                tMax,
                tCurr,
                humidity,
                effectiveWind,
                Math.max(0.0, precip),
                nowMs);
    }

    private static String formatNumber(double value) {
        if (Math.abs(value - Math.rint(value)) < 0.05) {
            return String.format(Locale.US, "%.0f", value);
        }
        return String.format(Locale.US, "%.1f", value);
    }

    static String formatWeatherSummary(WeatherSnapshot w) {
        if (w == null) return "";
        StringBuilder sb = new StringBuilder();
        if (!w.city.isEmpty()) {
            sb.append(w.city).append(" · ");
        }
        sb.append(w.conditionText.isEmpty() ? "未知" : w.conditionText);
        if (w.tempMin > -200.0 && w.tempMax > -200.0) {
            sb.append("，").append(formatNumber(w.tempMin)).append("°C ~ ")
                    .append(formatNumber(w.tempMax)).append("°C");
        } else if (w.tempCurrent > -200.0) {
            sb.append("，").append(formatNumber(w.tempCurrent)).append("°C");
        }

        List<String> extras = new ArrayList<String>();
        if (w.tempCurrent > -200.0 && w.tempMin > -200.0 && w.tempMax > -200.0) {
            extras.add("当前 " + formatNumber(w.tempCurrent) + "°C");
        }
        if (w.humidity >= 0) {
            extras.add("湿度 " + w.humidity + "%");
        }
        if (w.windKmh >= 0.0) {
            extras.add("风速 " + formatNumber(w.windKmh) + " km/h");
        }
        if (w.precipMm >= 0.1) {
            extras.add("降水 " + String.format(Locale.US, "%.1f", w.precipMm) + " mm");
        }
        if (!extras.isEmpty()) {
            sb.append("（");
            for (int i = 0; i < extras.size(); i++) {
                if (i > 0) sb.append("，");
                sb.append(extras.get(i));
            }
            sb.append("）");
        }
        return sb.toString();
    }

    private static String httpGetHttps(String rawUrl) throws Exception {
        URL url = new URL(rawUrl);
        if (!"https".equalsIgnoreCase(url.getProtocol())) {
            throw new IllegalArgumentException("仅允许 HTTPS 请求");
        }
        HttpsURLConnection c = (HttpsURLConnection) url.openConnection();
        try {
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(10000);
            c.setReadTimeout(15000);
            c.setRequestMethod("GET");
            c.setRequestProperty("User-Agent", "RiJi-Android/3.3");
            int status = c.getResponseCode();
            if (status < 200 || status >= 300) {
                throw new IOException("天气接口返回 HTTP " + status);
            }
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int total = 0;
                int n;
                while ((n = in.read(buf)) != -1) {
                    total += n;
                    if (total > 512 * 1024) {
                        throw new IOException("天气响应体过大");
                    }
                    out.write(buf, 0, n);
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally {
            c.disconnect();
        }
    }

    static List<CityResult> searchCity(String query) throws Exception {
        String q = query == null ? "" : query.trim();
        if (q.isEmpty()) return new ArrayList<CityResult>();
        String encoded = URLEncoder.encode(q, "UTF-8");
        String url = "https://geocoding-api.open-meteo.com/v1/search?name="
                + encoded + "&count=5&language=zh&format=json";
        String body = httpGetHttps(url);
        return parseGeocodingJson(body);
    }

    static WeatherSnapshot fetchWeather(
            double lat, double lon, String targetDay, String cityName) throws Exception {
        String url = String.format(
                Locale.US,
                "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                        + "&current=temperature_2m,relative_humidity_2m,weather_code,wind_speed_10m"
                        + "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_sum,wind_speed_10m_max"
                        + "&timezone=Asia%%2FShanghai&past_days=2&forecast_days=1",
                lat, lon);
        String body = httpGetHttps(url);
        return parseForecastJson(body, targetDay, cityName, System.currentTimeMillis());
    }

    static boolean hasLocationPermission(Context context) {
        return AndroidLocationBridge.hasLocationPermission(context);
    }

    static double[] resolveDeviceLocation(Context context) {
        return AndroidLocationBridge.resolveDeviceLocation(context);
    }

    static String reverseGeocodeCity(Context context, double lat, double lon) {
        return AndroidLocationBridge.reverseGeocodeCity(context, lat, lon);
    }

    static WeatherSnapshot refreshDayWeather(
            Context context, String day, boolean forceNetwork) {
        if (context == null || day == null || day.trim().isEmpty()) return null;
        Context appCtx = context.getApplicationContext();
        AppConfig cfg = AppConfig.get(appCtx);
        EventQueue queue = EventQueue.get(appCtx);
        long now = System.currentTimeMillis();
        String today = SyncScheduler.todayDay(now);

        if (!forceNetwork) {
            EventQueue.DailyContext cached = queue.getDailyContext(day);
            if (cached != null && cached.hasWeather()) {
                if (!day.equals(today) || (now - cached.weatherUpdatedMs < CACHE_TTL_MS)) {
                    return new WeatherSnapshot(
                            cached.day,
                            cached.weatherCity,
                            cached.weatherCode,
                            wmoCodeToChinese(cached.weatherCode),
                            cached.tempMin,
                            cached.tempMax,
                            cached.tempCurrent,
                            cached.humidity,
                            cached.windKmh,
                            cached.precipMm,
                            cached.weatherUpdatedMs);
                }
            }
        }

        try {
            if (cfg.isWeatherAutoLocation() && AndroidLocationBridge.hasLocationPermission(appCtx)) {
                double[] coords = AndroidLocationBridge.resolveDeviceLocation(appCtx);
                if (coords != null && coords.length == 2) {
                    String city = AndroidLocationBridge.reverseGeocodeCity(appCtx, coords[0], coords[1]);
                    if (city.isEmpty()) {
                        city = cfg.getWeatherCity().trim();
                    }
                    if (city.isEmpty()) {
                        city = "当前位置";
                    }
                    cfg.saveWeatherLocation(city, coords[0], coords[1]);
                }
            }

            if (!cfg.hasWeatherCoords()) {
                String savedCity = cfg.getWeatherCity().trim();
                if (!savedCity.isEmpty()) {
                    List<CityResult> hits = searchCity(savedCity);
                    if (!hits.isEmpty()) {
                        CityResult first = hits.get(0);
                        cfg.saveWeatherLocation(first.name, first.lat, first.lon);
                    }
                }
            }

            if (!cfg.hasWeatherCoords()) {
                return null;
            }
            WeatherSnapshot snap = fetchWeather(
                    cfg.getWeatherLat(),
                    cfg.getWeatherLon(),
                    day,
                    cfg.getWeatherCity());
            queue.saveDailyWeather(day, snap);
            return snap;
        } catch (Exception ignored) {
            EventQueue.DailyContext fallback = queue.getDailyContext(day);
            if (fallback != null && fallback.hasWeather()) {
                return new WeatherSnapshot(
                        fallback.day,
                        fallback.weatherCity,
                        fallback.weatherCode,
                        wmoCodeToChinese(fallback.weatherCode),
                        fallback.tempMin,
                        fallback.tempMax,
                        fallback.tempCurrent,
                        fallback.humidity,
                        fallback.windKmh,
                        fallback.precipMm,
                        fallback.weatherUpdatedMs);
            }
            return null;
        }
    }

    private static final class AndroidLocationBridge {
        static boolean hasLocationPermission(Context context) {
            if (context == null) return false;
            return context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                    == PackageManager.PERMISSION_GRANTED
                    || context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                    == PackageManager.PERMISSION_GRANTED;
        }

        @SuppressWarnings("MissingPermission")
        static double[] resolveDeviceLocation(Context context) {
            if (!hasLocationPermission(context)) return null;
            try {
                LocationManager lm = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
                if (lm == null) return null;
                List<String> providers = lm.getProviders(true);
                Location best = null;
                if (providers != null) {
                    for (String p : providers) {
                        try {
                            Location loc = lm.getLastKnownLocation(p);
                            if (loc != null && (best == null || loc.getTime() > best.getTime())) {
                                best = loc;
                            }
                        } catch (SecurityException ignored) {
                        }
                    }
                }
                if (best != null) {
                    return new double[]{best.getLatitude(), best.getLongitude()};
                }
                if (Build.VERSION.SDK_INT >= 30) {
                    String provider = LocationManager.NETWORK_PROVIDER;
                    if (Build.VERSION.SDK_INT >= 31 && lm.hasProvider(LocationManager.FUSED_PROVIDER)) {
                        provider = LocationManager.FUSED_PROVIDER;
                    } else if (!lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
                            && lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                        provider = LocationManager.GPS_PROVIDER;
                    }
                    final AtomicReference<Location> ref = new AtomicReference<Location>(null);
                    final CountDownLatch latch = new CountDownLatch(1);
                    CancellationSignal signal = new CancellationSignal();
                    try {
                        lm.getCurrentLocation(
                                provider,
                                signal,
                                new Executor() {
                                    @Override
                                    public void execute(Runnable command) {
                                        command.run();
                                    }
                                },
                                new Consumer<Location>() {
                                    @Override
                                    public void accept(Location location) {
                                        ref.set(location);
                                        latch.countDown();
                                    }
                                });
                        if (!latch.await(4, TimeUnit.SECONDS)) {
                            signal.cancel();
                        }
                    } catch (Exception ignored) {
                        signal.cancel();
                    }
                    Location curr = ref.get();
                    if (curr != null) {
                        return new double[]{curr.getLatitude(), curr.getLongitude()};
                    }
                }
            } catch (Exception ignored) {
            }
            return null;
        }

        private static String extractCityFromAddresses(List<Address> list) {
            if (list == null || list.isEmpty()) return "";
            Address addr = list.get(0);
            if (addr == null) return "";
            String[] candidates = new String[]{
                    addr.getLocality(),
                    addr.getSubAdminArea(),
                    addr.getAdminArea()
            };
            for (String c : candidates) {
                if (c != null && !c.trim().isEmpty()) {
                    return c.trim();
                }
            }
            return "";
        }

        @SuppressWarnings("deprecation")
        static String reverseGeocodeCity(Context context, double lat, double lon) {
            if (context == null || !Geocoder.isPresent()) return "";
            try {
                Geocoder geocoder = new Geocoder(context, Locale.CHINA);
                if (Build.VERSION.SDK_INT >= 33) {
                    final AtomicReference<String> cityRef = new AtomicReference<String>("");
                    final CountDownLatch latch = new CountDownLatch(1);
                    geocoder.getFromLocation(lat, lon, 1, new Geocoder.GeocodeListener() {
                        @Override
                        public void onGeocode(List<Address> addresses) {
                            cityRef.set(extractCityFromAddresses(addresses));
                            latch.countDown();
                        }

                        @Override
                        public void onError(String errorMessage) {
                            latch.countDown();
                        }
                    });
                    latch.await(3, TimeUnit.SECONDS);
                    return cityRef.get();
                }
                return extractCityFromAddresses(geocoder.getFromLocation(lat, lon, 1));
            } catch (Exception ignored) {
                return "";
            }
        }
    }
}
