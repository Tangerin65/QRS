var noticePage = (function () {
    var prefix = ctx + "notice";

    function escape(value) {
        return $('<div>').text(value == null ? "" : value).html();
    }

    function dateTime(value) {
        return (value == null ? "" : String(value)).replace("T", " ").replace(/\.\d+$/, "");
    }

    function initTable() {
        $.table.init({
            id: "notice-table",
            url: prefix + "/list",
            method: "post",
            formId: "notice-form",
            toolbar: "#toolbar",
            pageSize: 10,
            modalName: "公告",
            columns: [
                { field: "noticeTitle", title: "标题", sortable: true, formatter: function (v) { return escape(v); } },
                { field: "noticeType", title: "类型", formatter: function (v) {
                    return v === "ANNOUNCE" ? "公告" : "通知";
                } },
                { field: "audienceType", title: "可见范围", formatter: function (v, row) {
                    if (v === "DEPT") return "部门 " + escape(row.audienceValue || "");
                    if (v === "ROLE") return "角色 " + escape(row.audienceValue || "");
                    return "全部";
                } },
                { field: "noticeStatus", title: "状态", formatter: function (v) {
                    if (v === "PUBLISHED") return '<span class="label label-success">已发布</span>';
                    if (v === "WITHDRAWN") return '<span class="label label-default">已撤回</span>';
                    return '<span class="label label-warning">草稿</span>';
                } },
                { field: "publishTime", title: "发布时间", sortable: true, formatter: function (v) { return dateTime(v); } },
                { field: "createBy", title: "创建人" },
                { title: "操作", align: "center", formatter: function (v, row) {
                    if (!window.noticeCanManage) return "";
                    var buttons = ['<a class="btn btn-info btn-xs" onclick="noticePage.openEdit(' + row.noticeId + ')">编辑</a>'];
                    if (row.noticeStatus !== "PUBLISHED") {
                        buttons.push('<a class="btn btn-success btn-xs" onclick="noticePage.publish(' + row.noticeId + ')">发布</a>');
                    }
                    if (row.noticeStatus === "PUBLISHED") {
                        buttons.push('<a class="btn btn-warning btn-xs" onclick="noticePage.withdraw(' + row.noticeId + ')">撤回</a>');
                    }
                    return buttons.join(" ");
                } }
            ]
        });
    }

    function openAdd() {
        $("#notice-id").val("");
        $("#notice-title").val("");
        $("#notice-type").val("NOTICE");
        $("#notice-audience").val("ALL");
        $("#notice-audience-value").val("");
        $("#notice-content").val("");
        $("#notice-publish").prop("checked", false);
        $("#notice-modal .modal-title").text("新增公告");
        $("#notice-modal").modal("show");
    }

    function openEdit(id) {
        $.get(prefix + "/" + id, function (res) {
            if (res.code !== 0) return $.modal.alertWarning(res.msg);
            var n = res.data;
            $("#notice-id").val(n.noticeId);
            $("#notice-title").val(n.noticeTitle);
            $("#notice-type").val(n.noticeType || "NOTICE");
            $("#notice-audience").val(n.audienceType || "ALL");
            $("#notice-audience-value").val(n.audienceValue || "");
            $("#notice-content").val(n.noticeContent || "");
            $("#notice-publish").prop("checked", false);
            $("#notice-modal .modal-title").text("编辑公告");
            $("#notice-modal").modal("show");
        });
    }

    function save() {
        var data = {
            noticeId: $("#notice-id").val() || null,
            noticeTitle: $.trim($("#notice-title").val()),
            noticeType: $("#notice-type").val(),
            audienceType: $("#notice-audience").val(),
            audienceValue: $.trim($("#notice-audience-value").val()),
            noticeContent: $("#notice-content").val(),
            noticeStatus: $("#notice-publish").prop("checked") ? "PUBLISHED" : "DRAFT"
        };
        if (!data.noticeTitle) return $.modal.alertWarning("请填写标题");
        if (data.audienceType !== "ALL" && !data.audienceValue) {
            return $.modal.alertWarning("请填写可见范围对应的部门或角色ID");
        }
        $.ajax({
            url: prefix + "/save",
            type: "POST",
            contentType: "application/json",
            data: JSON.stringify(data),
            success: function (res) {
                if (res.code !== 0) return $.modal.alertWarning(res.msg);
                $("#notice-modal").modal("hide");
                $.modal.msgSuccess("保存成功");
                $.table.refresh("notice-table");
            }
        });
    }

    function publish(id) {
        $.post(prefix + "/" + id + "/publish", {}, function (res) {
            if (res.code !== 0) return $.modal.alertWarning(res.msg);
            $.modal.msgSuccess("已发布");
            $.table.refresh("notice-table");
        });
    }

    function withdraw(id) {
        $.modal.confirm("确认撤回该公告？撤回只影响展示，不删除历史记录。", function () {
            $.post(prefix + "/" + id + "/withdraw", {}, function (res) {
                if (res.code !== 0) return $.modal.alertWarning(res.msg);
                $.modal.msgSuccess("已撤回");
                $.table.refresh("notice-table");
            });
        });
    }

    function openImport() {
        $("#import-result").text("");
        $("#import-file").val("");
        $("#import-modal").modal("show");
    }

    function downloadTemplate() {
        window.location.href = prefix + "/import/template";
    }

    function doImport() {
        var file = $("#import-file")[0].files[0];
        if (!file) return $.modal.alertWarning("请选择文件");
        var formData = new FormData();
        formData.append("file", file);
        $.ajax({
            url: prefix + "/import",
            type: "POST",
            data: formData,
            processData: false,
            contentType: false,
            success: function (res) {
                if (res.code !== 0) return $.modal.alertWarning(res.msg);
                var d = res.data || {};
                $("#import-result").html("导入完成：成功 " + (d.success || 0) + " 行，失败 " + (d.failed || 0) + " 行" +
                    (d.errors && d.errors.length ? "<br>" + d.errors.map(escape).join("<br>") : ""));
                $.table.refresh("notice-table");
            }
        });
    }

    function exportExcel() {
        window.location.href = prefix + "/export?" + $.param($.common.formToJSON("notice-form"));
    }

    function print() {
        window.open(prefix + "/print?" + $.param($.common.formToJSON("notice-form")));
    }

    return {
        init: initTable,
        openAdd: openAdd,
        openEdit: openEdit,
        save: save,
        publish: publish,
        withdraw: withdraw,
        openImport: openImport,
        downloadTemplate: downloadTemplate,
        doImport: doImport,
        exportExcel: exportExcel,
        print: print
    };
})();

$(function () {
    noticePage.init();
});
