(function () {
    "use strict";

    var root = document.getElementById("cockpitShell");
    if (!root) {
        return;
    }

    var ctxPath = (typeof ctx !== "undefined" && ctx) ? ctx : "/";
    if (ctxPath.charAt(ctxPath.length - 1) !== "/") {
        ctxPath += "/";
    }

    var charts = {};
    var currentData = null;
    var loading = false;

    var colors = {
        cyan: "#37d6ff",
        blue: "#2d7dff",
        teal: "#21e6c1",
        yellow: "#ffd166",
        red: "#ff5b6e",
        purple: "#9b8cff",
        muted: "#5c86a8"
    };

    var palette = [colors.cyan, colors.blue, colors.teal, colors.yellow, colors.purple, colors.red, "#6fa8ff"];

    function $(id) {
        return document.getElementById(id);
    }

    function pad(value) {
        return value < 10 ? "0" + value : String(value);
    }

    function lastDays(count) {
        var result = [];
        var now = new Date();
        for (var i = count - 1; i >= 0; i--) {
            var d = new Date(now.getFullYear(), now.getMonth(), now.getDate() - i);
            result.push(pad(d.getMonth() + 1) + "-" + pad(d.getDate()));
        }
        return result;
    }

    function demoData() {
        var labels = lastDays(7);
        return {
            generatedAt: "演示数据",
            demo: true,
            kpi: {
                archiveTotal: 1286,
                archived: 1188,
                pending: 98,
                archiveRate: 92.4,
                metadataRate: 94.2,
                metadataMissing: 12,
                readingTotal: 486,
                readingSuccessRate: 95.1,
                overdueAppraisal: 7,
                accountTotal: 26,
                accountEnabled: 24,
                accountBound: 18
            },
            archiveStatus: [
                { name: "已归档", value: 1188 },
                { name: "待归档", value: 68 },
                { name: "草稿", value: 30 }
            ],
            categoryTop: [
                { name: "科研档案", value: 542, percent: 42.1 },
                { name: "教学档案", value: 316, percent: 24.6 },
                { name: "行政档案", value: 188, percent: 14.6 },
                { name: "人事档案", value: 126, percent: 9.8 },
                { name: "财务档案", value: 76, percent: 5.9 },
                { name: "其他", value: 38, percent: 3.0 }
            ],
            metadata: { complete: 1188, missing: 12, legacy: 86, denominator: 1200, rate: 99.0 },
            logTrend: {
                labels: labels,
                runtime: [2, 4, 3, 6, 2, 5, 3],
                operationFail: [4, 3, 6, 4, 7, 3, 5],
                permissionDenied: [1, 0, 2, 1, 0, 2, 1],
                total: 62
            },
            reading: {
                labels: labels,
                preview: [24, 31, 28, 42, 36, 48, 41],
                download: [8, 11, 9, 15, 12, 18, 16],
                print: [3, 4, 2, 6, 5, 7, 6],
                actions: [
                    { name: "预览", total: 286, success: 274, failure: 12 },
                    { name: "下载", total: 118, success: 110, failure: 8 },
                    { name: "打印", total: 82, success: 78, failure: 4 }
                ],
                total: 486,
                success: 462,
                failure: 24,
                successRate: 95.1
            },
            archiving: { archived: 1188, pending: 98, rate: 92.4 },
            overdue: {
                count: 7,
                items: [
                    { code: "0002-2026-000018", title: "科研项目结题材料", dueDate: "2026-11-18", days: 23 },
                    { code: "0002-2026-000041", title: "实验室建设方案", dueDate: "2026-11-25", days: 16 },
                    { code: "0001-2026-000007", title: "年度教学计划", dueDate: "2026-12-01", days: 10 }
                ]
            },
            account: {
                total: 26,
                enabled: 24,
                disabled: 2,
                archivist: 8,
                bound: 18,
                roles: [
                    { name: "普通用户", value: 11 },
                    { name: "档案管理员", value: 8 },
                    { name: "系统管理员", value: 3 },
                    { name: "安全审计员", value: 2 },
                    { name: "普通角色", value: 2 }
                ],
                departments: []
            },
            borrow: {
                total: 36,
                pending: 6,
                lent: 9,
                overdue: 3,
                series: [
                    { name: "待审批", value: 6 },
                    { name: "已借出", value: 9 },
                    { name: "已归还", value: 15 },
                    { name: "已驳回", value: 3 },
                    { name: "已撤回", value: 3 }
                ]
            }
        };
    }

    function normalize(raw) {
        if (!raw || !raw.kpi) {
            return { data: demoData(), fallback: true };
        }
        return { data: raw, fallback: false };
    }

    function setMode(text, isFallback) {
        var mode = $("cockpit-mode");
        if (!mode) {
            return;
        }
        mode.textContent = text;
        mode.style.color = isFallback ? "#ffb86b" : "";
    }

    function setText(id, value) {
        var el = $(id);
        if (el) {
            el.textContent = value;
        }
    }

    function number(value) {
        return typeof value === "number" ? value : Number(value || 0);
    }

    function percent(value) {
        return Math.round(number(value) * 10) / 10;
    }

    function chart(id) {
        var el = $(id);
        if (!el) {
            return null;
        }
        if (!charts[id]) {
            charts[id] = echarts.init(el);
        }
        return charts[id];
    }

    function baseAxis(extra) {
        var axis = {
            axisLine: { lineStyle: { color: "rgba(93, 143, 181, .35)" } },
            axisTick: { show: false },
            axisLabel: { color: "#7da4c3", fontSize: 10 },
            splitLine: { lineStyle: { color: "rgba(77, 130, 170, .13)", type: "dashed" } }
        };
        if (extra) {
            Object.keys(extra).forEach(function (key) {
                axis[key] = extra[key];
            });
        }
        return axis;
    }

    function tooltip() {
        return {
            trigger: "axis",
            backgroundColor: "rgba(4, 19, 35, .94)",
            borderColor: "rgba(55, 214, 255, .45)",
            textStyle: { color: "#d8ebff", fontSize: 11 },
            axisPointer: { lineStyle: { color: "rgba(55, 214, 255, .45)" } }
        };
    }

    function donutOption(items, centerText, subText, centerTop) {
        var total = items.reduce(function (sum, item) { return sum + number(item.value); }, 0);
        var chartData = items.length ? items : [{ name: "暂无数据", value: 1, itemStyle: { color: "rgba(76, 117, 148, .45)" } }];
        return {
            color: palette,
            tooltip: {
                trigger: "item",
                backgroundColor: "rgba(4, 19, 35, .94)",
                borderColor: "rgba(55, 214, 255, .45)",
                textStyle: { color: "#d8ebff", fontSize: 11 },
                formatter: function (params) {
                    if (!items.length) {
                        return "暂无数据";
                    }
                    return params.name + "：" + params.value + "（" + params.percent + "%）";
                }
            },
            legend: {
                bottom: 0,
                left: "center",
                itemWidth: 8,
                itemHeight: 8,
                itemGap: 10,
                textStyle: { color: "#8db1ce", fontSize: 10 }
            },
            series: [{
                type: "pie",
                radius: ["52%", "72%"],
                center: ["50%", centerTop || "43%"],
                avoidLabelOverlap: true,
                label: { show: false },
                labelLine: { show: false },
                data: chartData
            }],
            graphic: [
                {
                    type: "text",
                    left: "center",
                    top: centerTop === "43%" ? "35%" : "34%",
                    style: {
                        text: centerText,
                        fill: "#f2fbff",
                        font: "700 22px 'DIN Alternate', Consolas, sans-serif",
                        textAlign: "center"
                    }
                },
                {
                    type: "text",
                    left: "center",
                    top: centerTop === "43%" ? "46%" : "45%",
                    style: {
                        text: subText || "",
                        fill: "#6f98b8",
                        font: "10px 'Microsoft YaHei', sans-serif",
                        textAlign: "center"
                    }
                }
            ],
            animationDuration: 700
        };
    }

    function renderKpis(data) {
        var kpi = data.kpi || {};
        setText("kpi-archive-total", number(kpi.archiveTotal));
        setText("kpi-archived", number(kpi.archived));
        setText("kpi-pending", number(kpi.pending));
        setText("kpi-account-total", number(kpi.accountTotal));
        setText("kpi-account-bound", number(kpi.accountBound));
        setText("kpi-overdue", number(kpi.overdueAppraisal));
        setText("kpi-archive-rate", "归档完成率 " + (kpi.archiveRate == null ? "--" : percent(kpi.archiveRate) + "%"));
        setText("kpi-account-enabled", "启用 " + number(kpi.accountEnabled));
    }

    function emptyChart(instance, text) {
        if (!instance) {
            return;
        }
        instance.clear();
        instance.setOption({
            graphic: [{
                type: "text",
                left: "center",
                top: "middle",
                style: {
                    text: text || "暂无数据",
                    fill: "#537b99",
                    font: "12px 'Microsoft YaHei', sans-serif",
                    textAlign: "center"
                }
            }]
        }, true);
    }

    function renderCategory(data) {
        var instance = chart("categoryChart");
        if (!instance) {
            return;
        }
        var items = (data.categoryTop || []).slice(0, 6);
        if (!items.length) {
            emptyChart(instance, "暂无可见档案");
            return;
        }
        var names = items.map(function (item) { return item.name; }).reverse();
        var values = items.map(function (item) { return item.value; }).reverse();
        instance.setOption({
            grid: { left: 112, right: 82, top: 8, bottom: 4, containLabel: false },
            tooltip: tooltip(),
            xAxis: {
                type: "value",
                show: false,
                max: function (value) { return value.max * 1.2; }
            },
            yAxis: baseAxis({
                type: "category",
                data: names,
                axisLine: { show: false },
                axisLabel: { color: "#9bbdd7", fontSize: 9, width: 104, overflow: "truncate" }
            }),
            series: [{
                type: "bar",
                data: values,
                barWidth: 11,
                showBackground: true,
                backgroundStyle: { color: "rgba(41, 92, 132, .18)" },
                itemStyle: {
                    borderRadius: [0, 5, 5, 0],
                    color: new echarts.graphic.LinearGradient(0, 0, 1, 0, [
                        { offset: 0, color: "rgba(45, 125, 255, .42)" },
                        { offset: 1, color: "#37d6ff" }
                    ])
                },
                label: {
                    show: true,
                    position: "right",
                    distance: 8,
                    color: "#a9d5f3",
                    fontSize: 10,
                    formatter: function (params) {
                        var item = items[items.length - 1 - params.dataIndex];
                        return item ? item.value + " 份 (" + item.percent + "%)" : "";
                    }
                }
            }]
        }, true);
    }

    function renderStatus(data) {
        var instance = chart("statusChart");
        if (!instance) {
            return;
        }
        var total = (data.archiveStatus || []).reduce(function (sum, item) { return sum + number(item.value); }, 0);
        instance.setOption(donutOption(
            data.archiveStatus || [],
            String(total),
            "档案总量"
        ), true);
    }

    function renderMetadata(data) {
        var instance = chart("metadataChart");
        if (!instance) {
            return;
        }
        var metadata = data.metadata || {};
        var rate = metadata.rate == null ? null : percent(metadata.rate);
        var complete = number(metadata.complete);
        var missing = number(metadata.missing);
        var denominator = number(metadata.denominator);
        var displayRate = rate == null ? "—" : rate + "%";
        var subText = denominator ? "缺项 " + missing + " 份" : "暂无模板绑定";
        var chartData = rate == null
            ? [{ name: "无数据", value: 1, itemStyle: { color: "rgba(83, 124, 153, .35)" } }]
            : [
                { name: "完整", value: complete, itemStyle: { color: colors.teal } },
                { name: "缺项", value: missing, itemStyle: { color: colors.red } }
            ];
        instance.setOption({
            color: [colors.teal, colors.red],
            tooltip: {
                trigger: "item",
                backgroundColor: "rgba(4, 19, 35, .94)",
                borderColor: "rgba(55, 214, 255, .45)",
                textStyle: { color: "#d8ebff", fontSize: 11 },
                formatter: function (params) {
                    return rate == null ? "暂无模板绑定" : params.name + "：" + params.value + " 份";
                }
            },
            series: [{
                type: "pie",
                radius: ["66%", "82%"],
                center: ["50%", "48%"],
                label: { show: false },
                labelLine: { show: false },
                data: chartData
            }],
            graphic: [
                {
                    type: "text",
                    left: "center",
                    top: "37%",
                    style: {
                        text: displayRate,
                        fill: "#f2fbff",
                        font: "700 22px 'DIN Alternate', Consolas, sans-serif",
                        textAlign: "center"
                    }
                },
                {
                    type: "text",
                    left: "center",
                    top: "54%",
                    style: {
                        text: subText,
                        fill: "#6f98b8",
                        font: "10px 'Microsoft YaHei', sans-serif",
                        textAlign: "center"
                    }
                }
            ]
        }, true);
        setText("metadata-summary", denominator ? "完整率 " + displayRate : "暂无模板");
    }

    function renderLog(data) {
        var instance = chart("logChart");
        if (!instance) {
            return;
        }
        var trend = data.logTrend || {};
        instance.setOption({
            color: [colors.red, colors.yellow, colors.purple],
            tooltip: tooltip(),
            legend: {
                top: 0,
                right: 2,
                itemWidth: 8,
                itemHeight: 8,
                itemGap: 12,
                textStyle: { color: "#86abc8", fontSize: 10 }
            },
            grid: { left: 36, right: 16, top: 30, bottom: 22 },
            xAxis: baseAxis({
                type: "category",
                data: trend.labels || [],
                axisLabel: { color: "#7da4c3", fontSize: 10 }
            }),
            yAxis: baseAxis({ type: "value", minInterval: 1 }),
            series: [
                { name: "运行异常", type: "bar", stack: "log", barWidth: 12, data: trend.runtime || [] },
                { name: "操作失败", type: "bar", stack: "log", barWidth: 12, data: trend.operationFail || [] },
                { name: "权限拒绝", type: "bar", stack: "log", barWidth: 12, data: trend.permissionDenied || [] }
            ]
        }, true);
    }

    function renderReadingTrend(data) {
        var instance = chart("readingTrendChart");
        if (!instance) {
            return;
        }
        var reading = data.reading || {};
        var hasReading = (reading.preview || []).concat(reading.download || [], reading.print || [])
            .some(function (value) { return number(value) > 0; });
        if (!hasReading) {
            emptyChart(instance, "近 7 天暂无阅览记录");
            return;
        }
        instance.setOption({
            color: [colors.cyan, colors.blue, colors.purple],
            tooltip: tooltip(),
            legend: {
                top: 0,
                right: 2,
                itemWidth: 8,
                itemHeight: 8,
                itemGap: 12,
                textStyle: { color: "#86abc8", fontSize: 10 }
            },
            grid: { left: 36, right: 16, top: 30, bottom: 22 },
            xAxis: baseAxis({
                type: "category",
                data: reading.labels || [],
                axisLabel: { color: "#7da4c3", fontSize: 10 }
            }),
            yAxis: baseAxis({ type: "value", minInterval: 1 }),
            series: [
                { name: "预览", type: "bar", stack: "reading", barWidth: 13, data: reading.preview || [] },
                { name: "下载", type: "bar", stack: "reading", barWidth: 13, data: reading.download || [] },
                { name: "打印", type: "bar", stack: "reading", barWidth: 13, data: reading.print || [] }
            ]
        }, true);
    }

    function renderReadingResult(data) {
        var actionChart = chart("readingActionChart");
        var rateChart = chart("readingRateChart");
        var reading = data.reading || {};
        if (actionChart) {
            var actions = (reading.actions || []).map(function (item) {
                return { name: item.name, value: number(item.total) };
            });
            actionChart.setOption(donutOption(actions, String(number(reading.total)), "阅览请求", "42%"), true);
        }
        if (rateChart) {
            var success = number(reading.success);
            var failure = number(reading.failure);
            var total = success + failure;
            var rate = total ? percent(success * 100 / total) : 0;
            rateChart.setOption({
                color: [colors.teal, "rgba(255, 91, 110, .7)"],
                tooltip: {
                    trigger: "item",
                    backgroundColor: "rgba(4, 19, 35, .94)",
                    borderColor: "rgba(55, 214, 255, .45)",
                    textStyle: { color: "#d8ebff", fontSize: 11 },
                    formatter: "{b}：{c}"
                },
                series: [{
                    type: "pie",
                    radius: ["64%", "80%"],
                    center: ["50%", "45%"],
                    label: { show: false },
                    labelLine: { show: false },
                    data: total
                        ? [{ name: "成功", value: success }, { name: "失败", value: failure }]
                        : [{ name: "暂无数据", value: 1, itemStyle: { color: "rgba(83, 124, 153, .35)" } }]
                }],
                graphic: [
                    {
                        type: "text",
                        left: "center",
                        top: "35%",
                        style: {
                            text: total ? rate + "%" : "—",
                            fill: "#f2fbff",
                            font: "700 19px 'DIN Alternate', Consolas, sans-serif",
                            textAlign: "center"
                        }
                    },
                    {
                        type: "text",
                        left: "center",
                        top: "51%",
                        style: {
                            text: "成功率",
                            fill: "#6f98b8",
                            font: "10px 'Microsoft YaHei', sans-serif",
                            textAlign: "center"
                        }
                    }
                ]
            }, true);
        }
        setText("reading-summary", "总计 " + number(reading.total) + " 次 · 成功率 " + (reading.total ? percent(reading.successRate) + "%" : "—"));
    }

    function renderArchiving(data) {
        var instance = chart("archivingChart");
        var archiving = data.archiving || {};
        var rate = percent(archiving.rate);
        var archived = number(archiving.archived);
        var pending = number(archiving.pending);
        if (instance) {
            instance.setOption({
                color: [colors.cyan, "rgba(55, 214, 255, .12)"],
                tooltip: {
                    trigger: "item",
                    backgroundColor: "rgba(4, 19, 35, .94)",
                    borderColor: "rgba(55, 214, 255, .45)",
                    textStyle: { color: "#d8ebff", fontSize: 11 },
                    formatter: function (params) {
                        return params.name + "：" + params.value + " 份";
                    }
                },
                series: [{
                    type: "pie",
                    radius: ["62%", "80%"],
                    center: ["50%", "46%"],
                    startAngle: 90,
                    label: { show: false },
                    labelLine: { show: false },
                    data: [
                        { name: "已归档", value: archived },
                        { name: "待归档", value: pending }
                    ]
                }],
                graphic: [
                    {
                        type: "text",
                        left: "center",
                        top: "34%",
                        style: {
                            text: rate + "%",
                            fill: "#f2fbff",
                            font: "700 24px 'DIN Alternate', Consolas, sans-serif",
                            textAlign: "center"
                        }
                    },
                    {
                        type: "text",
                        left: "center",
                        top: "52%",
                        style: {
                            text: "归档完成率",
                            fill: "#6f98b8",
                            font: "10px 'Microsoft YaHei', sans-serif",
                            textAlign: "center"
                        }
                    }
                ]
            }, true);
        }
        setText("archiving-foot", "已归档 " + archived + " · 待归档 " + pending);
    }

    function renderOverdue(data) {
        var overdue = data.overdue || {};
        setText("overdue-count", number(overdue.count));
        var list = $("overdueList");
        if (!list) {
            return;
        }
        var items = overdue.items || [];
        if (!items.length) {
            list.innerHTML = '<div class="cockpit-overdue-empty">暂无到期未鉴定档案</div>';
            return;
        }
        list.innerHTML = items.map(function (item) {
            return '<div class="cockpit-overdue-item">' +
                '<span class="cockpit-overdue-code">' + escapeHtml(item.code || "") + '</span>' +
                '<span class="cockpit-overdue-title">' + escapeHtml(item.title || "") + '</span>' +
                '<span class="cockpit-overdue-days">已逾期 ' + number(item.days) + ' 天</span>' +
                '</div>';
        }).join("");
    }

    function renderAccount(data) {
        var instance = chart("accountChart");
        var account = data.account || {};
        if (instance) {
            var roles = (account.roles || []).map(function (item) {
                return { name: item.name, value: number(item.value) };
            });
            instance.setOption(donutOption(roles, String(number(account.total)), "账号总数", "42%"), true);
        }
        setText("account-summary", "启用 " + number(account.enabled) + " · 档案员 " + number(account.archivist) + " · 绑定 " + number(account.bound));
    }

    function renderBorrow(data) {
        var instance = chart("borrowChart");
        var borrow = data.borrow || {};
        if (instance) {
            var series = (borrow.series || []).map(function (item) {
                return { name: item.name, value: number(item.value) };
            });
            instance.setOption(donutOption(series, String(number(borrow.total)), "借阅单", "38%"), true);
        }
        setText("borrow-pending", number(borrow.pending));
        setText("borrow-lent", number(borrow.lent));
        setText("borrow-overdue", number(borrow.overdue));
        setText("borrow-summary", "共 " + number(borrow.total) + " 笔借阅");
    }

    function render(data) {
        currentData = data;
        renderKpis(data);
        renderCategory(data);
        renderStatus(data);
        renderMetadata(data);
        renderLog(data);
        renderReadingTrend(data);
        renderReadingResult(data);
        renderArchiving(data);
        renderOverdue(data);
        renderAccount(data);
        renderBorrow(data);
        setText("cockpit-updated", "最近更新 " + (data.generatedAt || "--"));
    }

    function loadData() {
        if (loading) {
            return;
        }
        loading = true;
        setMode("数据加载中", false);
        var button = $("cockpit-refresh");
        if (button) {
            button.disabled = true;
        }
        fetch(ctxPath + "records/cockpit/data", {
            method: "GET",
            credentials: "same-origin",
            headers: { "X-Requested-With": "XMLHttpRequest" }
        }).then(function (response) {
            if (!response.ok) {
                throw new Error("HTTP " + response.status);
            }
            return response.json();
        }).then(function (result) {
            if (!result || (result.code !== 0 && result.code !== 200)) {
                throw new Error((result && result.msg) || "接口返回异常");
            }
            var normalized = normalize(result.data);
            render(normalized.data);
            if (normalized.fallback) {
                setMode("含演示数据", true);
            } else if (normalized.data.demo) {
                setMode("含演示数据", true);
            } else {
                setMode("实时数据", false);
            }
        }).catch(function () {
            var normalized = normalize(null);
            render(normalized.data);
            setMode("演示数据（接口未连接）", true);
        }).finally(function () {
            loading = false;
            if (button) {
                button.disabled = false;
            }
        });
    }

    function escapeHtml(value) {
        return String(value)
            .replace(/&/g, "&amp;")
            .replace(/</g, "&lt;")
            .replace(/>/g, "&gt;")
            .replace(/"/g, "&quot;")
            .replace(/'/g, "&#39;");
    }

    function updateClock() {
        var now = new Date();
        var weekdays = ["日", "一", "二", "三", "四", "五", "六"];
        setText("cockpit-clock", now.getFullYear() + "-" + pad(now.getMonth() + 1) + "-" + pad(now.getDate())
            + " " + pad(now.getHours()) + ":" + pad(now.getMinutes()) + ":" + pad(now.getSeconds())
            + " 周" + weekdays[now.getDay()]);
    }

    function toggleFullscreen() {
        if (window.self !== window.top) {
            window.open(ctxPath + "records/cockpit?fullscreen=1", "_blank");
            return;
        }
        if (!document.fullscreenElement) {
            if (document.documentElement.requestFullscreen) {
                document.documentElement.requestFullscreen();
            }
        } else if (document.exitFullscreen) {
            document.exitFullscreen();
        }
    }

    function resizeCharts() {
        Object.keys(charts).forEach(function (key) {
            try {
                charts[key].resize();
            } catch (ignored) {
                // 面板隐藏时忽略
            }
        });
    }

    function bindEvents() {
        var refresh = $("cockpit-refresh");
        if (refresh) {
            refresh.addEventListener("click", loadData);
        }
        var fullscreen = $("cockpit-fullscreen");
        if (fullscreen) {
            fullscreen.addEventListener("click", toggleFullscreen);
        }
        var timer = null;
        window.addEventListener("resize", function () {
            clearTimeout(timer);
            timer = setTimeout(resizeCharts, 180);
        });
    }

    updateClock();
    setInterval(updateClock, 1000);
    bindEvents();
    loadData();
})();
