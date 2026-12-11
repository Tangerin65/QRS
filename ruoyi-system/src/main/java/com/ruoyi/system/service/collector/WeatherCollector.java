package com.ruoyi.system.service.collector;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ruoyi.system.domain.WeatherCity;
import com.ruoyi.system.mapper.WeatherMapper;
import com.ruoyi.system.service.IWeatherService;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * M08 气象采集器（服务端兜底实现）：按周期拉取 Open-Meteo 预报，经 IF-060 同一套
 * 幂等逻辑写入 weather_forecast，并记录 weather_collect_log。
 *
 * 说明：课程分工要求 Qt/C++ 采集器；本类作为服务端自动采集与演示兜底，
 * Qt 程序接同一个上报接口即可替换或并行。
 */
@Component
public class WeatherCollector {

    private static final Logger log = LoggerFactory.getLogger(WeatherCollector.class);

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd 00:00:00");

    private static final Map<Integer, String> WMO = new LinkedHashMap<>();

    static {
        WMO.put(0, "晴");
        WMO.put(1, "大部晴朗");
        WMO.put(2, "多云");
        WMO.put(3, "阴");
        WMO.put(45, "雾");
        WMO.put(48, "雾凇");
        WMO.put(51, "毛毛雨");
        WMO.put(53, "小雨");
        WMO.put(55, "中雨");
        WMO.put(61, "小雨");
        WMO.put(63, "中雨");
        WMO.put(65, "大雨");
        WMO.put(71, "小雪");
        WMO.put(73, "中雪");
        WMO.put(75, "大雪");
        WMO.put(77, "雪粒");
        WMO.put(85, "阵雪");
        WMO.put(86, "强阵雪");
        WMO.put(56, "冻毛毛雨");
        WMO.put(57, "强冻毛毛雨");
        WMO.put(66, "冻雨");
        WMO.put(67, "强冻雨");
        WMO.put(80, "阵雨");
        WMO.put(81, "强阵雨");
        WMO.put(82, "暴雨");
        WMO.put(95, "雷阵雨");
        WMO.put(96, "雷阵雨伴冰雹");
        WMO.put(99, "强雷阵雨");
    }

    private final WeatherMapper mapper;
    private final IWeatherService weathers;
    private final ObjectMapper json = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .build();

    @Value("${weather.source-url:https://api.open-meteo.com/v1/forecast}")
    private String sourceUrl;

    @Value("${weather.collect.enabled:true}")
    private boolean enabled;

    @Value("${weather.collect.days:7}")
    private int days;

    private volatile boolean running = false;

    public WeatherCollector(WeatherMapper mapper, IWeatherService weathers) {
        this.mapper = mapper;
        this.weathers = weathers;
    }

    /** 默认每 30 分钟采集一次；可在 application.yml 关闭或改 cron。 */
    @Scheduled(cron = "${weather.collect.cron:0 0/30 * * * ?}")
    public void scheduledCollect() {
        if (!enabled) return;
        collectAll();
    }

    public Map<String, Object> collectAll() {
        Map<String, Object> result = new LinkedHashMap<>();
        List<String> cities = new ArrayList<>();
        int accepted = 0;
        int failed = 0;
        int skipped = 0;
        if (running) {
            result.put("busy", true);
            result.put("message", "上一次采集尚未完成");
            return result;
        }
        running = true;
        try {
            List<WeatherCity> cityList = mapper.selectCityList();
            result.put("citiesTotal", cityList.size());
            for (WeatherCity city : cityList) {
                if (city.getEnabled() != null && city.getEnabled() == 0) {
                    skipped++;
                    continue;
                }
                if (city.getLatitude() == null || city.getLongitude() == null) {
                    skipped++;
                    continue;
                }
                try {
                    int count = 0;
                    for (int attempt = 1; attempt <= 3; attempt++) {
                        try { count = collectCity(city); break; }
                        catch (RuntimeException e) {
                            if (attempt == 3) throw e;
                            try { Thread.sleep(2000L * attempt); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); throw e; }
                        }
                    }
                    accepted += count;
                    cities.add(city.getCityName() + ":" + count);
                } catch (RuntimeException e) {
                    failed++;
                    log.warn("天气采集失败 {}: {}", city.getCityCode(), e.getMessage());
                }
            }
        } finally {
            running = false;
        }
        result.put("accepted", accepted);
        result.put("cities", cities);
        result.put("failed", failed);
        result.put("skipped", skipped);
        result.put("collectTime", LocalDateTime.now());
        return result;
    }

    private int collectCity(WeatherCity city) {
        try {
            String url = String.format("%s?latitude=%s&longitude=%s&daily=weather_code,temperature_2m_max,temperature_2m_min,wind_speed_10m_max&timezone=Asia%%2FShanghai&forecast_days=%d",
                    sourceUrl, city.getLatitude(), city.getLongitude(), days);
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(12))
                    .GET().build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new IllegalStateException("天气源返回 HTTP " + response.statusCode());
            }
            JsonNode root = json.readTree(response.body());
            JsonNode daily = root.path("daily");
            JsonNode times = daily.path("time");
            JsonNode codes = daily.path("weather_code");
            JsonNode maxes = daily.path("temperature_2m_max");
            JsonNode mins = daily.path("temperature_2m_min");
            JsonNode winds = daily.path("wind_speed_10m_max");
            List<Map<String, Object>> forecasts = new ArrayList<>();
            for (int i = 0; i < times.size(); i++) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("forecastTime", times.get(i).asText() + " 00:00:00");
                int code = codes.path(i).asInt(-1);
                row.put("weatherText", WMO.getOrDefault(code, "未知(" + code + ")"));
                row.put("tempMin", mins.path(i).asDouble());
                row.put("tempMax", maxes.path(i).asDouble());
                row.put("windLevel", windLevel(winds.path(i).asDouble(0)));
                forecasts.add(row);
            }
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("cityCode", city.getCityCode());
            payload.put("dataSource", "open-meteo");
            payload.put("requestId", "collect-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss")));
            payload.put("forecasts", forecasts);
            Object accepted = weathers.report(payload).get("accepted");
            return accepted instanceof Number ? ((Number) accepted).intValue() : 0;
        } catch (java.io.IOException | InterruptedException e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new IllegalStateException("天气源请求失败：" + e.getMessage(), e);
        }
    }

    private String windLevel(double kmh) {
        if (kmh < 12) return "1级";
        if (kmh < 20) return "2级";
        if (kmh < 29) return "3级";
        if (kmh < 39) return "4级";
        if (kmh < 50) return "5级";
        return "6级及以上";
    }
}
