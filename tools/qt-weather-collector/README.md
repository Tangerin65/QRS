# Qt 气象采集器（M08）

参考第 10 周 `RealtimeCollector` 的结构：`QTimer` 定时 + `QNetworkAccessManager` 异步请求 + 失败日志。
数据源换为 **Open-Meteo**（免费、免 Key），采集结果通过 **IF-060** 上报到档案管理系统，由服务端幂等入库。

## 编译（Qt 5.10 MinGW）

```powershell
$env:PATH = 'D:\dq2\5.10.0\mingw53_32\bin;D:\dq2\Tools\mingw530_32\bin;' + $env:PATH
cd E:\问题求战\QRS\tools\qt-weather-collector
qmake weather-collector.pro
mingw32-make
```

产物：`release\weather-collector.exe`。

## 运行

```powershell
$env:QRS_API_BASE = 'http://localhost:8081'
$env:QRS_WEATHER_TOKEN = 'qrs-weather-dev-token'
$env:QRS_COLLECT_INTERVAL = '1800'   # 秒，默认 30 分钟
.\release\weather-collector.exe
```

启动后立即采集一次，之后按间隔自动执行；控制台输出每个城市的上报结果。
采集结果可在 PC「气象管理」页面查看，采集状态与失败原因写在 `weather_collect_log`。
