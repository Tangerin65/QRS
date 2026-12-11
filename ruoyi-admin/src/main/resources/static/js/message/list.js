var messagePage = (function () {
    var prefix = ctx + "message";

    function escape(value) {
        return $('<div>').text(value == null ? "" : value).html();
    }

    function dateTime(value) {
        return (value == null ? "" : String(value)).replace("T", " ").replace(/\.\d+$/, "");
    }

    function loadCounts() {
        $.get(prefix + "/statistics", function (res) {
            if (res.code !== 0) return;
            var d = res.data || {};
            $("#counts").text("待处理待办 " + (d.pendingTodo || 0) + " 条（其中逾期 " + (d.overdueTodo || 0) +
                " 条）　未读消息 " + (d.unread || 0) + " 条");
        });
    }

    function initTodoTable() {
        $.table.init({
            id: "todo-table",
            url: prefix + "/todos",
            method: "post",
            formId: "todo-form",
            sortName: "createTime",
            sortOrder: "desc",
            pageSize: 10,
            modalName: "待办",
            columns: [
                { field: "todoType", title: "类型", formatter: function (v) {
                    var map = { APPROVAL: "审批", OVERDUE: "逾期", OCR: "OCR", INSPECT: "巡检", SYSTEM: "系统" };
                    return escape(map[v] || v);
                } },
                { field: "title", title: "标题", sortable: true, formatter: function (v) { return escape(v); } },
                { field: "content", title: "说明", formatter: function (v) { return escape(v); } },
                { field: "dueAt", title: "期限", sortable: true, formatter: function (v) { return dateTime(v); } },
                { field: "createTime", title: "创建时间", sortable: true, formatter: function (v) { return dateTime(v); } },
                { field: "todoStatus", title: "状态", formatter: function (v) {
                    if (v === "PENDING") return '<span class="label label-warning">待处理</span>';
                    if (v === "DONE") return '<span class="label label-success">已办结</span>';
                    return '<span class="label label-default">已取消</span>';
                } },
                { title: "操作", align: "center", formatter: function (v, row) {
                    var buttons = ['<a class="btn btn-info btn-xs" onclick="messagePage.openTodo(' + row.todoId + ')">详情</a>'];
                    if (row.linkUrl) {
                        buttons.push('<a class="btn btn-default btn-xs" target="_blank" href="' + row.linkUrl + '">去处理</a>');
                    }
                    if (row.todoStatus === "PENDING") {
                        buttons.push('<a class="btn btn-primary btn-xs" onclick="messagePage.finish(' + row.todoId + ')">办结</a>');
                    }
                    return buttons.join(" ");
                } }
            ]
        });
    }

    function initMsgTable() {
        $.table.init({
            id: "msg-table",
            url: prefix + "/inbox",
            method: "post",
            formId: "msg-form",
            pageSize: 10,
            modalName: "消息",
            columns: [
                { field: "messageType", title: "类型", formatter: function (v) { return escape(v); } },
                { field: "title", title: "标题", sortable: true, formatter: function (v) { return escape(v); } },
                { field: "content", title: "内容", formatter: function (v) { return escape(v); } },
                { field: "createTime", title: "时间", sortable: true, formatter: function (v) { return dateTime(v); } },
                { field: "readFlag", title: "状态", formatter: function (v) {
                    return v === 1 ? '<span class="label label-default">已读</span>'
                        : '<span class="label label-danger">未读</span>';
                } },
                { title: "操作", align: "center", formatter: function (v, row) {
                    var buttons = ['<a class="btn btn-info btn-xs" onclick="messagePage.openMail(' + row.messageId + ')">详情</a>'];
                    if (row.readFlag !== 1) {
                        buttons.push('<a class="btn btn-primary btn-xs" onclick="messagePage.read(' + row.messageId + ')">标记已读</a>');
                    }
                    return buttons.join(" ");
                } }
            ]
        });
    }

    function loadNotices() {
        $.get(prefix + "/notices", function (res) {
            if (res.code !== 0) return;
            var rows = res.data || [];
            if (!rows.length) {
                $("#notice-list").html('<p class="text-muted">暂无公告</p>');
                return;
            }
            $("#notice-list").html(rows.map(function (n) {
                return '<div class="ibox float-e-margins" style="margin-bottom:12px">' +
                    '<div class="ibox-title"><h5>' + escape(n.noticeTitle) + '</h5>' +
                    '<small class="text-muted">' + dateTime(n.publishTime) + '　' + escape(n.createBy || '') + '</small></div>' +
                    '<div class="ibox-content">' + escape(n.noticeContent) + '</div></div>';
            }).join(""));
        });
    }

    function showDetail(title, rows) {
        $("#detail-title").text(title);
        $("#detail-body").html(rows.map(function (row) {
            return '<tr><th style="width:120px">' + row[0] + '</th><td>' + escape(row[1]) + '</td></tr>';
        }).join(""));
        $("#detail-modal").modal("show");
    }

    function openTodo(id) {
        $.get(prefix + "/todo/" + id, function (res) {
            if (res.code !== 0) return $.modal.alertWarning(res.msg);
            var t = res.data;
            showDetail("待办详情", [
                ["类型", t.todoType], ["标题", t.title], ["说明", t.content],
                ["业务类型", t.businessType], ["业务ID", t.businessId],
                ["状态", t.todoStatus], ["期限", dateTime(t.dueAt)],
                ["创建人", t.createBy], ["创建时间", dateTime(t.createTime)],
                ["办结人", t.finishBy], ["办结时间", dateTime(t.finishTime)]
            ]);
        });
    }

    function openMail(id) {
        $.get(prefix + "/mail/" + id, function (res) {
            if (res.code !== 0) return $.modal.alertWarning(res.msg);
            var m = res.data;
            showDetail("消息详情", [
                ["类型", m.messageType], ["标题", m.title], ["内容", m.content],
                ["状态", m.readFlag === 1 ? "已读" : "未读"],
                ["发送人", m.createBy], ["时间", dateTime(m.createTime)], ["阅读时间", dateTime(m.readTime)]
            ]);
        });
    }

    function exportData(type) {
        var form = type === "message" ? "msg-form" : "todo-form";
        window.location.href = prefix + "/export?type=" + type + "&" + $.param($.common.formToJSON(form));
    }

    function printData(type) {
        var form = type === "message" ? "msg-form" : "todo-form";
        window.open(prefix + "/print?type=" + type + "&" + $.param($.common.formToJSON(form)));
    }

    function finish(todoId) {
        $.modal.confirm("确认办结该待办？", function () {
            $.post(prefix + "/todo/" + todoId + "/finish", {}, function (res) {
                if (res.code !== 0) return $.modal.alertWarning(res.msg);
                $.modal.msgSuccess("已办结");
                $.table.refresh("todo-table");
                loadCounts();
            });
        });
    }

    function readAll() {
        $.post(prefix + "/read-all", {}, function (res) {
            if (res.code !== 0) return $.modal.alertWarning(res.msg);
            $.modal.msgSuccess("已全部标记为已读");
            $.table.refresh("msg-table");
            loadCounts();
        });
    }

    function read(messageId) {
        $.post(prefix + "/read/" + messageId, {}, function (res) {
            if (res.code !== 0) return $.modal.alertWarning(res.msg);
            $.table.refresh("msg-table");
            loadCounts();
        });
    }

    return {
        init: function () {
            initTodoTable();
            initMsgTable();
            loadNotices();
            loadCounts();
            // 页签切换时刷新：隐藏容器里的表格初次渲染宽度为 0，切过去要重算
            $('a[data-toggle="tab"]').on('shown.bs.tab', function (e) {
                var target = $(e.target).attr('href');
                if (target === '#tab-message') {
                    $.table.refresh('msg-table');
                    loadCounts();
                }
                if (target === '#tab-notice') {
                    loadNotices();
                }
            });
        },
        finish: finish,
        read: read,
        readAll: readAll,
        openTodo: openTodo,
        openMail: openMail,
        export: exportData,
        print: printData
    };
})();

$(function () {
    messagePage.init();
});
