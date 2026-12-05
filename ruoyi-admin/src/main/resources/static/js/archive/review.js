var structReview = (function () {
    //M19B 识读结果复核：探伤标记半自动确认 + 涂装日期人工校正
    var opts = window.structOptions || { archiveId: 0, fileId: 0, available: false };
    var prefix = ctx + "records/struct/" + opts.archiveId + "/" + opts.fileId;
    var state = { pages: [], pageNo: null, figureNo: 1, marks: [] };
    var symbols = ["CIRCLE", "ARROW", "DASH"];
    var symbolText = { CIRCLE: "○", ARROW: "→", DASH: "—" };
    //网格与模板一致：8 行（A–H，自上往下）× 12 列（1–12，自左往右）
    var ROWS = 8, COLS = 12, ROW_NAMES = "ABCDEFGH";

    function cellOf(x, y) {
        //按相对比例换算格号，落在图外时夹到边界格
        var row = Math.max(0, Math.min(ROWS - 1, Math.floor(y * ROWS)));
        var col = Math.max(0, Math.min(COLS - 1, Math.floor(x * COLS)));
        return ROW_NAMES.charAt(row) + (col + 1);
    }

    function drawGrid() {
        //在位置图上叠加 8×12 网格与行/列标注，纯百分比定位，缩放后仍对齐
        var html = "";
        var i;
        for (i = 1; i < COLS; i++) {
            html += '<div style="position:absolute;top:0;left:' + (i / COLS * 100) + '%;width:1px;height:100%;background:rgba(0,0,0,.30)"></div>';
        }
        for (i = 1; i < ROWS; i++) {
            html += '<div style="position:absolute;left:0;top:' + (i / ROWS * 100) + '%;height:1px;width:100%;background:rgba(0,0,0,.30)"></div>';
        }
        for (i = 0; i < ROWS; i++) {
            html += '<div style="position:absolute;left:2px;top:' + ((i + 0.5) / ROWS * 100) + '%;transform:translateY(-50%);'
                + 'font-size:12px;font-weight:bold;color:#1ab394;background:rgba(255,255,255,.8);padding:0 2px">'
                + ROW_NAMES.charAt(i) + '</div>';
        }
        for (i = 1; i <= COLS; i++) {
            html += '<div style="position:absolute;top:2px;left:' + ((i - 0.5) / COLS * 100) + '%;transform:translateX(-50%);'
                + 'font-size:12px;font-weight:bold;color:#1ab394;background:rgba(255,255,255,.8);padding:0 2px">'
                + i + '</div>';
        }
        $("#grid-layer").html(html);
    }

    function highlightCell(cell) {
        //按格号高亮对应格子，并在下方说明行列表述
        if (!cell) { $("#cell-hi").hide(); return; }
        var name = cell.charAt(0);
        var row = ROW_NAMES.indexOf(name);
        var col = parseInt(cell.slice(1), 10) - 1;
        if (row < 0 || col < 0 || col >= COLS) { $("#cell-hi").hide(); return; }
        $("#cell-hi").css({
            left: (col / COLS * 100) + "%", top: (row / ROWS * 100) + "%",
            width: (100 / COLS) + "%", height: (100 / ROWS) + "%"
        }).show();
        $("#cell-tip").text("当前格子 " + cell + "：第 " + (row + 1) + " 行（" + name + "），第 " + (col + 1) + " 列");
    }

    function locate(id) {
        //表格里点格号，定位到图上对应格子
        var mark = state.marks.filter(function (m) { return String(m.id) === String(id); })[0];
        if (!mark) return;
        if (mark.figureNo !== state.figureNo) {
            $("#figure-select").val(String(mark.figureNo));
            state.figureNo = mark.figureNo;
            $("#figure-image").attr("src", prefix + "/figure/" + state.pageNo + "/" + state.figureNo + "?t=" + Date.now());
            renderBoxes();
        }
        highlightCell(mark.cell || cellOf(mark.xPct, mark.yPct));
    }

    function escape(value) {
        //转义表格里的HTML字符
        return $("<div>").text(value == null ? "" : value).html();
    }

    function badge(status) {
        //标记状态与解析状态的中文标签
        var map = {
            PENDING: '<span class="label label-warning">待确认</span>',
            CONFIRMED: '<span class="label label-success">已确认</span>',
            IGNORED: '<span class="label label-default">已忽略</span>',
            OK: '<span class="label label-success">完整</span>',
            PARTIAL: '<span class="label label-warning">缺结束</span>',
            FAILED: '<span class="label label-danger">失败</span>'
        };
        return map[status] || '<span class="label label-default">' + escape(status) + '</span>';
    }

    function refreshSummary() {
        //拉取汇总，渲染状态与页清单
        $.get(prefix + "/summary", function (res) {
            if (res.code !== 0) return $.modal.alertWarning(res.msg || "读取汇总失败");
            var data = res.data || {};
            var pages = data.pages || [];
            state.pages = pages;
            $("#struct-status").html("探伤页 " + (data.probePages || 0) + " 页，涂装页 " + (data.coatingPages || 0)
                + " 页；标记待确认 " + (data.marksPending || 0) + " 个，已确认 " + (data.marksConfirmed || 0)
                + " 个；日期 " + (data.datesTotal || 0) + " 条，其中未解析 " + (data.datesFailed || 0) + " 条"
                + (data.running ? '　<span class="label label-warning">抽取中</span>' : "")
                + ((data.probePages || 0) === 0 ? '　<span class="label label-info">本文件没有探伤记录页</span>' : ""));
            renderPageList(pages);
            if (!state.pageNo) {
                var first = pages.filter(function (p) { return p.pageKind === "PROBE"; })[0];
                if (first) selectPage(first.pageNo);
            }
            loadFields();
            loadDates();
        });
    }

    function renderPageList(pages) {
        //按探伤页/涂装页分组显示，点击切换到该页
        var probe = "";
        var coating = "";
        pages.forEach(function (page) {
            var label = "第 " + page.pageNo + " 页" + (page.templateCode ? "　" + page.templateCode : "")
                + '　<span class="text-muted">图' + (page.figureCount || 0) + "</span>";
            var html = '<a href="javascript:;" class="list-group-item' + (page.pageNo === state.pageNo ? " active" : "")
                + '" onclick="structReview.selectPage(' + page.pageNo + ')">' + label + "</a>";
            if (page.pageKind === "PROBE") probe += html;
            else if (page.pageKind === "COATING") coating += html;
        });
        $("#probe-pages").html(probe || '<p class="text-muted">无</p>');
        $("#coating-pages").html(coating || '<p class="text-muted">无</p>');
    }

    function selectPage(pageNo) {
        //切换当前复核页，重置位置图选择
        state.pageNo = pageNo;
        state.figureNo = 1;
        renderPageList(state.pages);
        var page = currentPage();
        var figures = (page && page.figureCount) || 0;
        var options = "";
        for (var i = 1; i <= Math.max(figures, 1); i++) {
            options += '<option value="' + i + '">位置图 ' + i + "</option>";
        }
        $("#figure-select").html(options);
        loadMarks();
        loadDates();
    }

    function currentPage() {
        //按页码找页元数据
        return state.pages.filter(function (p) { return p.pageNo === state.pageNo; })[0];
    }

    function loadMarks() {
        //取整页标记（含其它位置图），再渲染当前位置图
        if (!state.pageNo) return;
        $.get(prefix + "/marks", { pageNo: state.pageNo }, function (res) {
            if (res.code !== 0) return $.modal.alertWarning(res.msg || "读取标记失败");
            state.marks = (res.data || []).map(normalizeMark);
            loadFigure();
            renderMarkTable();
        });
    }

    function normalizeMark(mark) {
        //坐标缺失时按格号中心兜底，保证框能画出来、也能原样存回去
        var x = Number(mark.xPct);
        var y = Number(mark.yPct);
        if (!isFinite(x) || !isFinite(y) || x < 0 || x > 1 || y < 0 || y > 1) {
            var anchor = cellAnchor(mark.cell);
            x = anchor.x;
            y = anchor.y;
            mark.cell = anchor.cell;
        }
        mark.xPct = x;
        mark.yPct = y;
        mark.wPct = isFinite(Number(mark.wPct)) ? Number(mark.wPct) : 0.03;
        mark.hPct = isFinite(Number(mark.hPct)) ? Number(mark.hPct) : 0.03;
        return mark;
    }

    function cellAnchor(cell) {
        //格号 → 该格中心点（列 A-L、行 1-8）
        var text = String(cell || "").toUpperCase();
        var row = text.charCodeAt(0) - 65;
        var col = parseInt(text.substring(1), 10) - 1;
        if (!(row >= 0 && row < 8 && col >= 0 && col < 12)) {
            return { x: 0.5, y: 0.5, cell: "" };
        }
        return { x: (col + 0.5) / 12, y: (row + 0.5) / 8, cell: String.fromCharCode(65 + row) + (col + 1) };
    }

    function loadFigure() {
        //渲染当前位置图与叠加框
        if (!state.pageNo) return;
        state.figureNo = parseInt($("#figure-select").val() || "1", 10);
        $("#figure-image").attr("src", prefix + "/figure/" + state.pageNo + "/" + state.figureNo + "?t=" + Date.now());
        drawGrid();
        $("#cell-hi").hide();
        renderBoxes();
    }

    function renderBoxes() {
        //按百分比坐标画框，坐标以裁切后的位置图为基准
        var marks = state.marks.filter(function (m) { return m.figureNo === state.figureNo; });
        var html = marks.map(function (mark) {
            //格号以库里的为准，没有就按坐标算
            var cell = mark.cell || cellOf(mark.xPct, mark.yPct);
            var style = "position:absolute;left:" + (mark.xPct * 100) + "%;top:" + (mark.yPct * 100) + "%"
                + ";width:" + Math.max(mark.wPct * 100, 2.5) + "%;height:" + Math.max(mark.hPct * 100, 3) + "%"
                + ";border:1px solid " + (mark.status === "CONFIRMED" ? "#1ab394" : "#f8ac59")
                + ";background:rgba(255,255,255,.15);cursor:pointer;font-size:12px;color:#c00"
                + ";display:flex;align-items:center;justify-content:center;z-index:2";
            return '<div class="mark-box" style="' + style + '" data-id="' + mark.id + '" data-cell="' + escape(cell)
                + '" title="' + escape(cell) + '">' + symbolText[mark.symbol] + "</div>";
        }).join("");
        $("#mark-layer").html(html);
    }

    function addMark(event) {
        if (!opts.canCorrect) return;
        //点击空白处新增一个标记，坐标为点击点
        var layer = $("#mark-layer");
        var offset = layer.offset();
        var width = layer.width();
        var height = layer.height();
        if (!offset || !width || !height) {
            //图还没加载完时容器宽高是 0，算出来是 NaN，之前就是这么把坐标写成 null 的
            $.modal.alertWarning("位置图还没显示出来，稍等一下再点");
            return;
        }
        var x = (event.pageX - offset.left) / width;
        var y = (event.pageY - offset.top) / height;
        if (!isFinite(x) || !isFinite(y) || x < 0 || x > 1 || y < 0 || y > 1) return;
        var mark = {
            id: "new" + (state.marks.length + 1),
            pageNo: state.pageNo,
            figureNo: state.figureNo,
            cell: cellOf(x, y),
            xPct: round(x - 0.015),
            yPct: round(y - 0.015),
            wPct: 0.03,
            hPct: 0.03,
            symbol: $("#symbol-select").val(),
            source: "MANUAL",
            status: "CONFIRMED"
        };
        state.marks.push(mark);
        renderBoxes();
        renderMarkTable();
        highlightCell(mark.cell);
    }

    function round(value) {
        //坐标保留四位小数，与数据库精度一致；非法值返回 null，由调用方兜底
        if (typeof value !== "number" || !isFinite(value)) return null;
        return Math.max(0, Math.min(1, Math.round(value * 10000) / 10000));
    }

    function cycleSymbol(id) {
        if (!opts.canCorrect) return;
        //单击已有框循环切换符号
        var mark = state.marks.filter(function (m) { return String(m.id) === String(id); })[0];
        if (!mark) return;
        var index = symbols.indexOf(mark.symbol);
        mark.symbol = symbols[(index + 1) % symbols.length];
        mark.source = "MANUAL";
        renderBoxes();
        renderMarkTable();
        highlightCell(mark.cell || cellOf(mark.xPct, mark.yPct));
    }

    function removeMark(id) {
        if (!opts.canCorrect) return;
        //右键删除标记
        state.marks = state.marks.filter(function (m) { return String(m.id) !== String(id); });
        renderBoxes();
        renderMarkTable();
    }

    function sourceText(source) {
        //标记来源：视觉模型给的候选、人工新增、人工改过
        var map = { AUTO: "视觉模型", MANUAL: "人工", VISION: "视觉模型" };
        return map[source] || (source || "");
    }

    function renderMarkTable() {
        //标记明细表，按格号排序
        var marks = state.marks.filter(function (m) { return m.figureNo === state.figureNo; })
            .sort(function (a, b) { return (a.yPct * 100 + a.xPct) - (b.yPct * 100 + b.xPct); });
        var html = marks.map(function (mark) {
            //格号可点，点了在图上高亮该格
            var cell = mark.cell || cellOf(mark.xPct, mark.yPct);
            return '<tr><td><a href="javascript:;" onclick="structReview.locate(' + JSON.stringify(mark.id) + ')">'
                + escape(cell) + "</a></td><td>" + (symbolText[mark.symbol] || escape(mark.symbol))
                + "</td><td>" + escape(mark.meaning || "") + "</td><td>" + (mark.confidence == null ? "" : mark.confidence)
                + "</td><td>" + escape(sourceText(mark.source)) + "</td><td>" + badge(mark.status)
                + '</td><td><button class="btn btn-danger btn-xs" onclick="structReview.removeMark(' + JSON.stringify(mark.id)
                + ')"><i class="fa fa-trash"></i></button></td></tr>';
        }).join("");
        $("#mark-rows").html(html || '<tr><td colspan="7" class="text-center text-muted">本图暂无标记'
            + (opts.markAuto ? "" : "，视觉模型未配置，请在图上点选添加") + "</td></tr>");
    }

    function saveMarks() {
        if (!opts.canCorrect) return;
        //整页覆盖保存：先确认再提交
        if (!state.pageNo) return $.modal.alertWarning("请先选择要复核的页");
        var payload = state.marks.map(function (mark) {
            return {
                pageNo: state.pageNo,
                figureNo: mark.figureNo,
                cell: mark.cell || cellOf(mark.xPct, mark.yPct),
                xPct: mark.xPct, yPct: mark.yPct, wPct: mark.wPct, hPct: mark.hPct,
                symbol: mark.symbol, confidence: mark.confidence
            };
        });
        $.ajax({
            url: prefix + "/marks/" + state.pageNo,
            type: "POST",
            contentType: "application/json",
            data: JSON.stringify(payload),
            success: function (res) {
                if (res.code !== 0) return $.modal.alertWarning(res.msg || "保存失败");
                $.modal.alertSuccess("已保存本页标记");
                loadMarks();
                refreshSummary();
            },
            error: function (xhr) {
                $.modal.alertWarning((xhr.responseJSON && xhr.responseJSON.msg) || "保存失败");
            }
        });
    }

    function loadFields() {
        //探伤字段结果
        $.get(prefix + "/fields", function (res) {
            if (res.code !== 0) return;
            var html = (res.data || []).map(function (field) {
                return "<tr><td>" + field.pageNo + "</td><td>" + escape(field.fieldLabel) + "</td><td>"
                    + escape(field.rawText) + "</td><td>" + escape(field.normValue) + "</td><td>"
                    + (field.confidence == null ? "" : field.confidence) + "</td></tr>";
            }).join("");
            $("#field-rows").html(html || '<tr><td colspan="5" class="text-center text-muted">暂无字段</td></tr>');
        });
    }

    function loadDates() {
        //涂装日期结果，起止时间可直接编辑；默认只看当前选中的页，避免几十页混在一起看不懂
        $("#export-dates").attr("href", prefix + "/dates/export");
        $.get(prefix + "/dates", function (res) {
            if (res.code !== 0) return;
            var rows = res.data || [];
            if ($("#dates-only-page").prop("checked") && state.pageNo) {
                rows = rows.filter(function (date) { return date.pageNo === state.pageNo; });
            }
            var html = rows.map(function (date) {
                var key = date.id;
                return "<tr><td>" + date.pageNo + "</td><td>" + escape(date.recordCode) + "</td><td>"
                    + escape(date.tableName) + "</td><td>" + (date.rowNo == null ? "" : date.rowNo) + "</td><td>"
                    + escape(date.itemName) + '</td><td style="white-space:nowrap">' + escape(fieldLabel(date.fieldName)) + "</td>"
                    + '<td style="max-width:180px;word-break:break-all">' + escape(date.rawText) + "</td>"
                    + '<td><input class="form-control input-sm start-' + key + '" value="' + escape(date.startTime) + '"></td>'
                    + '<td><input class="form-control input-sm end-' + key + '" value="' + escape(date.endTime) + '"></td>'
                    + "<td>" + badge(date.parseStatus) + "</td>"
                    + '<td><button ' + (opts.canCorrect ? '' : 'disabled ') + 'class="btn btn-primary btn-xs" onclick="structReview.saveDate(' + key + ')">'
                    + '<i class="fa fa-save"></i> 保存</button></td></tr>';
            }).join("");
            $("#date-rows").html(html || '<tr><td colspan="11" class="text-center text-muted">'
                + ($("#dates-only-page").prop("checked") ? "本页没有抽到日期" : "暂无日期") + "</td></tr>");
        });
    }

    function fieldLabel(name) {
        //把内部列名换成页面上的说法
        var map = { "自检时间": "自检", "互检时间": "互检", "专检时间": "专检" };
        return map[name] || (name || "");
    }

    function saveDate(id) {
        if (!opts.canCorrect) return;
        //保存人工修订的起止时间
        var start = $(".start-" + id).val();
        var end = $(".end-" + id).val();
        var status = start && end ? "OK" : (start || end ? "PARTIAL" : "FAILED");
        var query = "?startTime=" + encodeURIComponent(start || "") + "&endTime=" + encodeURIComponent(end || "")
            + "&parseStatus=" + status;
        $.ajax({
            url: prefix + "/dates/" + id + query,
            type: "PUT",
            success: function (res) {
                if (res.code !== 0) return $.modal.alertWarning(res.msg || "保存失败");
                $.modal.alertSuccess("已保存");
                loadDates();
            },
            error: function (xhr) {
                $.modal.alertWarning((xhr.responseJSON && xhr.responseJSON.msg) || "保存失败");
            }
        });
    }

    function start() {
        //触发后台抽取并轮询
        if (!opts.available) return $.modal.alertWarning("未配置视觉识别服务，请先在 application.yml 的 vision.ocr 填 base-url、api-key、model");
        $.ajax({
            url: prefix + "/start",
            type: "POST",
            success: function (res) {
                if (res.code !== 0) return $.modal.alertWarning(res.msg || "提交失败");
                $.modal.alertSuccess("已提交抽取，完成后请刷新");
                poll(0);
            },
            error: function (xhr) {
                $.modal.alertWarning((xhr.responseJSON && xhr.responseJSON.msg) || "提交失败");
            }
        });
    }

    function poll(tick) {
        //每 5 秒查一次汇总，最多约 8 分钟
        if (tick > 100) return;
        setTimeout(function () {
            $.get(prefix + "/summary", function (res) {
                if (res.code !== 0) return;
                var data = res.data || {};
                if (data.running || (data.probePages || 0) + (data.coatingPages || 0) === 0) {
                    $("#struct-status").html('抽取中，请稍候… <span class="label label-warning">RUNNING</span>');
                    poll(tick + 1);
                } else {
                    refreshSummary();
                }
            });
        }, 5000);
    }

    return {
        init: function () {
            //绑定交互并首次加载
            $("#mark-layer").on("click", ".mark-box", function (event) {
                event.stopPropagation();
                cycleSymbol($(this).data("id"));
            });
            $("#mark-layer").on("contextmenu", ".mark-box", function (event) {
                event.preventDefault();
                event.stopPropagation();
                removeMark($(this).data("id"));
            });
            $("#mark-layer").on("click", addMark);
            refreshSummary();
        },
        refreshAll: refreshSummary,
        selectPage: selectPage,
        loadMarks: loadMarks,
        loadFigure: loadFigure,
        loadDates: loadDates,
        saveMarks: saveMarks,
        removeMark: removeMark,
        locate: locate,
        saveDate: saveDate,
        start: start
    };
})();
$(structReview.init);

