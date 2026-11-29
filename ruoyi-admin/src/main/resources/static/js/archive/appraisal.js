var appraisal = (function () {
    var prefix = ctx + "records/appraisal";
    var submitting = false;

    function escape(value) {
        return $('<div>').text(value == null ? "" : value).html();
    }

    function tableParams(formId, params) {
        var data = $.common.formToJSON(formId);
        data.pageSize = params.limit;
        data.pageNum = Math.floor(params.offset / params.limit) + 1;
        return data;
    }

    function responseHandler(res) {
        if (res.code !== 0) {
            $.modal.alertWarning(res.msg || "读取失败");
            return { total: 0, rows: [] };
        }
        return res;
    }

    function postJson(url, data, done) {
        $.ajax({
            url: url,
            type: "POST",
            contentType: "application/json;charset=UTF-8",
            data: JSON.stringify(data),
            success: function (res) {
                if (res.code === 0) done(res);
                else $.modal.alertWarning(res.msg || "操作失败");
            },
            error: function (xhr) {
                var message = xhr.responseJSON && xhr.responseJSON.msg;
                $.modal.alertWarning(message || "请求失败");
            }
        });
    }

    function reload(tableId) {
        $("#" + tableId).bootstrapTable("refreshOptions", { pageNumber: 1 });
    }

    function opinionTone(type) {
        if (type === "SUGGEST_CONTINUE") return "primary";
        if (type === "SUGGEST_OPEN") return "success";
        if (type === "SUGGEST_KEEP_CLOSED") return "warning";
        if (type === "SUGGEST_DESTROY") return "danger";
        return "default";
    }

    function initDueTable() {
        $("#due-table").bootstrapTable({
            url: prefix + "/due/list",
            method: "post",
            contentType: "application/x-www-form-urlencoded",
            sidePagination: "server",
            pagination: true,
            pageSize: 20,
            pageList: [10, 20, 50],
            striped: true,
            escape: true,
            queryParams: function (params) { return tableParams("due-form", params); },
            responseHandler: responseHandler,
            columns: [
                { field: "archiveCode", title: "档号" },
                { field: "title", title: "题名" },
                { field: "retentionName", title: "保管期限" },
                { field: "retentionEndDate", title: "到期日", formatter: function (value) {
                    return '<span class="m11-due">' + escape(value) + '</span>';
                } },
                { title: "操作", align: "center", formatter: function (_, row, index) {
                    if (!appraisalFlags.canRegister) return '<span class="text-muted">无登记权限</span>';
                    return '<a class="btn btn-primary btn-xs" onclick="appraisal.openOpinion(' + index + ')">'
                        + '<i class="fa fa-pencil"></i> 登记意见</a>';
                } }
            ],
            onLoadSuccess: function (data) {
                $("#due-summary").text("共 " + (data.total || 0) + " 条待登记");
            },
            formatNoMatches: function () {
                return '<span class="text-muted">暂无到期且未登记鉴定意见的档案</span>';
            }
        });
    }

    function initOpinionTable() {
        $("#opinion-table").bootstrapTable({
            url: prefix + "/opinions/list",
            method: "post",
            contentType: "application/x-www-form-urlencoded",
            sidePagination: "server",
            pagination: true,
            pageSize: 20,
            pageList: [10, 20, 50],
            striped: true,
            escape: true,
            queryParams: function (params) { return tableParams("opinion-form", params); },
            responseHandler: responseHandler,
            columns: [
                { field: "archiveCode", title: "档号" },
                { field: "title", title: "题名" },
                { field: "opinionLabel", title: "鉴定意见", formatter: function (value, row) {
                    return '<span class="label label-' + opinionTone(row.opinionType) + '">' + escape(value) + '</span>';
                } },
                { field: "dueDate", title: "当次到期日" },
                { field: "basis", title: "依据", formatter: function (value) {
                    return '<span class="m11-basis" title="' + escape(value) + '">' + escape(value) + '</span>';
                } },
                { field: "registrarName", title: "登记人" },
                { field: "registeredAtText", title: "登记时间" }
            ],
            onLoadSuccess: function (data) {
                $("#opinion-summary").text("共 " + (data.total || 0) + " 条意见");
            },
            formatNoMatches: function () {
                return '<span class="text-muted">暂无鉴定意见记录</span>';
            }
        });
    }

    return {
        init: function () {
            initDueTable();
            initOpinionTable();
            $("#opinion-basis").on("input", function () {
                $("#basis-count").text(($(this).val() || "").length);
            });
            $('a[data-toggle="tab"]').on("shown.bs.tab", function () {
                $("#due-table").bootstrapTable("resetView");
                $("#opinion-table").bootstrapTable("resetView");
            });
        },
        searchDue: function () {
            reload("due-table");
        },
        resetDue: function () {
            $("#due-form")[0].reset();
            reload("due-table");
        },
        searchOpinions: function () {
            reload("opinion-table");
        },
        resetOpinions: function () {
            $("#opinion-form")[0].reset();
            reload("opinion-table");
        },
        openOpinion: function (index) {
            var row = $("#due-table").bootstrapTable("getData")[index];
            if (!row) return;
            $("#opinion-archive-id").val(row.archiveId);
            $("#opinion-code-text").text(row.archiveCode || "");
            $("#opinion-title-text").text(row.title || "");
            $("#opinion-retention-text").text(row.retentionName || "");
            $("#opinion-due-text").text(row.retentionEndDate || "");
            $("#opinion-type").val(appraisalFlags.defaultType || "SUGGEST_CONTINUE");
            $("#opinion-basis").val("");
            $("#basis-count").text("0");
            $("#opinion-modal").modal("show");
        },
        submitOpinion: function () {
            if (submitting) return;
            var archiveId = Number($("#opinion-archive-id").val());
            var opinionType = $("#opinion-type").val();
            var basis = $.trim($("#opinion-basis").val() || "");
            if (!archiveId) return $.modal.alertWarning("请选择要登记的档案");
            if (!opinionType) return $.modal.alertWarning("请选择鉴定意见");
            if (!basis) return $.modal.alertWarning("请填写鉴定依据");
            if (basis.length > 500) return $.modal.alertWarning("鉴定依据最多 500 字");
            submitting = true;
            postJson(prefix + "/opinion", {
                archiveId: archiveId,
                opinionType: opinionType,
                basis: basis
            }, function () {
                submitting = false;
                $("#opinion-modal").modal("hide");
                $.modal.msgSuccess("鉴定意见已登记");
                reload("due-table");
                reload("opinion-table");
            });
            setTimeout(function () { submitting = false; }, 3000);
        }
    };
})();

$(function () { appraisal.init(); });
