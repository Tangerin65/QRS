# M08 气象数据采集与管理 模块说明

1 城市配置：先确定“采集哪些城市”，维护城市编码、名称、经纬度和启用状态。只有启用的城市、且填了经纬度，才会参与采集。

2 采集：服务端每 30 分钟按城市经纬度拉一次 Open-Meteo 预报，取未来 7 天的天气码、最高温、最低温和最大风速，把天气码翻译成中文（晴/多云/小雨…），风速换算成风力等级（1 级～6 级及以上）。也可以点页面上的“立即采集”马上执行一次。

3 上报与入库：采集器把整批数据 POST 到 /api/weather/report，请求头带专用令牌。服务端按“城市 + 预报时间”做幂等：同一城市同一天重复上报只更新，不新增；一次上报的多条数据要么整批接收，要么整批拒绝。

4 失败处理：某个城市拉取失败或数据不合格，只写一条采集日志（FAILED），不覆盖已有的预报数据；页面能看到每个城市的采集状态和最近成功时间。

5 管理页九项：新增记录、撤销（逻辑撤销，不物理删除）、修改、组合查询（城市/天气/预报时间/状态）、Excel 导入、导出、打印统计、详情、排序。

6 展示口径：PC 和小程序统一显示数据来源（open-meteo）、城市、预报时间、天气、温度、湿度、风力和采集状态，避免两边说法不一致。

7 驾驶舱与入口：借阅驾驶舱显示各城市天气与采集状态卡片；工作台“气象信息”卡片可直接进入气象管理页。

8 角色与可见性：普通用户、档案管理员、安全审计员可以查询；采集、新增、修改、撤销、导入导出限档案管理员；系统管理员全部可见。

9 数据结构：
- weather_city：城市配置，city_code、city_name、latitude、longitude、enabled
- weather_forecast：预报记录，city_code、forecast_time、weather_text、temp_min、temp_max、humidity、wind_level、data_source、version、status，唯一键 (city_code, forecast_time)
- weather_collect_log：采集日志，collect_status、forecast_count、accepted_count、error_code、message、collect_time

10 如何对接：
- 采集器：IF-060 上报接口 POST /api/weather/report，请求头 X-Collect-Token；服务端定时任务与 Qt 采集器都走这一条
- PC 页面：/weather/list（管理页）、/weather/print（打印）
- Qt 采集器：tools/qt-weather-collector，QTimer 定时、拉 Open-Meteo、映射字段后上报
- 权限点：weatherQuery、weatherManage、weatherExport、weatherCollect
