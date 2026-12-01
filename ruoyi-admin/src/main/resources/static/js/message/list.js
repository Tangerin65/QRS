var messagePage = (function () {
    var prefix = ctx + "message";

    function escape(value) {
        return $('<div>').text(value == null ? "" : value).html();
    }

    function dateTime(value) {
        return (value == null ? "" : String(value)).replace("T", " ").replace(/\.\d+$/, "");
    }

    function loadCounts() {
        $.get(prefix + "/inbox/count", function (res) {
            if (res.code !== 0) return;
            var d = res.data || {};
            $("#counts").text("待处理待办 " + (d.todo || 0) + " 条　未读消息 " + (d.unread || 0) + " 条");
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
                { field: "title", title: "标题", formatter: function (v) { return escape(v); } },
                { field: "content", title: "说明", formatter: function (v) { return escape(v); } },
                { field: "dueAt", title: "期限", formatter: function (v) { return dateTime(v); } },
                { field: "createTime", title: "创建时间", formatter: function (v) { return dateTime(v); } },
                { field: "todoStatus", title: "状态", formatter: function (v) {
                    if (v === "PENDING") return '<span class="label label-warning">待处理</span>';
                    if (v === "DONE") return '<span class="label label-success">已办结</span>';
                    return '<span class="label label-default">已取消</span>';
                } },
                { title: "操作", align: "center", formatter: function (v, row) {
                    var buttons = [];
                    if (row.linkUrl) {
                        buttons.push('<a class="btn btn-info btn-xs" target="_blank" href="' + row.linkUrl + '">去处理</a>');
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
                { field: "title", title: "标题", formatter: function (v) { return escape(v); } },
                { field: "content", title: "内容", formatter: function (v) { return escape(v); } },
                { field: "createTime", title: "时间", formatter: function (v) { return dateTime(v); } },
                { field: "readFlag", title: "状态", formatter: function (v) {
                    return v === 1 ? '<span class="label label-default">已读</span>'
                        : '<span class="label label-danger">未读</span>';
                } },
                { title: "操作", align: "center", formatter: function (v, row) {
                    return row.readFlag === 1 ? ''
                        : '<a class="btn btn-primary btn-xs" onclick="messagePage.read(' + row.messageId + ')">标记已读</a>';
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
        },
        finish: finish,
        read: read
    };
})();

$(function () {
    messagePage.init();
});
