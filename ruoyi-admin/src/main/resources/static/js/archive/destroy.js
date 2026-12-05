var destroyPage = (function () {
    var prefix = ctx + "records";

    var state = {
        currentDestroy: null,
        currentExtend: null,
        candidates: [],
        extendCandidates: [],
        busy: false
    };

    function escape(value) {
        return $('<div>').text(value == null ? "" : value).html();
    }

    function postJson(url, data, done, fail) {
        $.ajax({
            url: url,
            type: "POST",
            contentType: "application/json;charset=UTF-8",
            data: JSON.stringify(data || {}),
            success: function (res) {
                if (res.code === 0) {
                    if (done) done(res);
                } else {
                    $.modal.alertWarning(res.msg || "操作失败");
                    if (fail) fail(res);
                }
            },
            error: function (xhr) {
                var message = xhr.responseJSON && xhr.responseJSON.msg;
                $.modal.alertWarning(message || "请求失败");
                if (fail) fail(xhr.responseJSON || {});
            }
        });
    }

    function postForm(url, formId, params, done) {
        var data = $.common.formToJSON(formId);
        data.pageSize = params.limit;
        data.pageNum = Math.floor(params.offset / params.limit) + 1;
        $.ajax({
            url: url,
            type: "POST",
            data: data,
            success: function (res) {
                if (res.code !== 0) {
                    $.modal.alertWarning(res.msg || "读取失败");
                    if (done) done({ total: 0, rows: [] });
                    return;
                }
                if (done) done(res);
            },
            error: function () {
                if (done) done({ total: 0, rows: [] });
            }
        });
    }

    function responseHandler(done) {
        return function (res) {
            if (res.code !== 0) {
                $.modal.alertWarning(res.msg || "读取失败");
                return { total: 0, rows: [] };
            }
            return res;
        };
    }

    function reload(tableId) {
        $("#" + tableId).bootstrapTable("refreshOptions", { pageNumber: 1 });
    }

    function statusTone(status) {
        if (status === "PENDING") return "warning";
        if (status === "APPROVING") return "info";
        if (status === "APPROVED") return "primary";
        if (status === "EXECUTED") return "success";
        if (status === "REJECTED") return "danger";
        return "default";
    }

    function statusLabel(res) {
        return '<span class="label label-' + statusTone(res.status) + '">' + escape(res.statusLabel || res.status) + '</span>';
    }

    function loadStatistics() {
        $.ajax({
            url: prefix + "/destroy/statistics",
            type: "POST",
            success: function (res) {
                if (res.code !== 0 || !res.data) return;
                var parts = [];
                var total = 0;
                res.data.forEach(function (item) {
                    total += Number(item.count || 0);
                    parts.push(escape(item.label) + " <strong>" + Number(item.count || 0) + "</strong>");
                });
                $("#destroy-stats").html(total === 0
                    ? '<span class="text-muted">暂无销毁单</span>'
                    : "销毁单合计 <strong>" + total + "</strong> 张：" + parts.join("　"));
            }
        });
    }

    // ---------------- 销毁单 ----------------

    function initDestroyTable() {
        $("#destroy-table").bootstrapTable({
            url: prefix + "/destroy/list",
            method: "post",
            contentType: "application/x-www-form-urlencoded",
            sidePagination: "server",
            pagination: true,
            pageSize: 20,
            pageList: [10, 20, 50],
            striped: true,
            escape: true,
            queryParams: function (params) {
                var data = $.common.formToJSON("destroy-form");
                data.pageSize = params.limit;
                data.pageNum = Math.floor(params.offset / params.limit) + 1;
                return data;
            },
            responseHandler: responseHandler(),
            columns: [
                { field: "destroyNo", title: "单号" },
                { field: "archiveCount", title: "档案数", align: "center" },
                { field: "statusLabel", title: "状态", formatter: function (v, row) { return statusLabel(row); } },
                { field: "applicantName", title: "申请人" },
                { field: "applyTimeText", title: "申请时间" },
                { field: "firstApproverName", title: "一级审批" },
                { field: "secondApproverName", title: "二级审批" },
                { field: "executeTimeText", title: "执行时间" },
                { title: "操作", align: "center", formatter: function (v, row) {
                    return '<button type="button" class="btn btn-primary btn-xs" onclick="destroyPage.openDetail(' + row.destroyId + ')">'
                        + '<i class="fa fa-search"></i> 详情</button>';
                } }
            ],
            onLoadSuccess: function (data) {
                $("#destroy-summary").text("共 " + (data.total || 0) + " 张");
            },
            formatNoMatches: function () {
                return '<span class="text-muted">暂无销毁单</span>';
            }
        });
    }

    function renderDetail(destroy) {
        var html = '';
        html += '<dl class="dl-horizontal m11-detail">';
        html += '<dt>单号</dt><dd>' + escape(destroy.destroyNo) + '</dd>';
        html += '<dt>状态</dt><dd>' + statusLabel(destroy) + '</dd>';
        html += '<dt>档案数</dt><dd>' + escape(destroy.archiveCount) + '</dd>';
        html += '<dt>申请人</dt><dd>' + escape(destroy.applicantName) + '（' + escape(destroy.applyTimeText) + '）</dd>';
        html += '<dt>销毁原因</dt><dd>' + escape(destroy.reason) + '</dd>';
        if (destroy.basis) html += '<dt>销毁依据</dt><dd>' + escape(destroy.basis) + '</dd>';
        if (destroy.firstApproverName) {
            html += '<dt>一级审批</dt><dd>' + escape(destroy.firstApproverName) + '（'
                + escape(destroy.firstApproveTimeText) + '）' + escape(destroy.firstOpinion) + '</dd>';
        }
        if (destroy.secondApproverName) {
            html += '<dt>二级审批</dt><dd>' + escape(destroy.secondApproverName) + '（'
                + escape(destroy.secondApproveTimeText) + '）' + escape(destroy.secondOpinion) + '</dd>';
        }
        if (destroy.rejectReason) html += '<dt>驳回原因</dt><dd>' + escape(destroy.rejectReason) + '</dd>';
        if (destroy.withdrawReason) html += '<dt>撤回原因</dt><dd>' + escape(destroy.withdrawReason) + '</dd>';
        if (destroy.executeTimeText) {
            html += '<dt>执行人</dt><dd>' + escape(destroy.executorName) + '（' + escape(destroy.executeTimeText) + '）</dd>';
            html += '<dt>处置范围</dt><dd>' + escape(destroy.executeScope) + '</dd>';
            html += '<dt>执行前复核</dt><dd>' + escape(destroy.reviewDetail) + '</dd>';
        }
        html += '</dl>';

        html += '<table class="table table-bordered table-condensed"><thead><tr>'
            + '<th>档号</th><th>题名</th><th>保管期限</th><th>到期日</th><th>结果</th></tr></thead><tbody>';
        (destroy.items || []).forEach(function (item) {
            var result = item.itemResult === "EXECUTED" ? '<span class="label label-success">已执行</span>'
                : item.itemResult === "SKIPPED" ? '<span class="label label-default">跳过</span>'
                    : '<span class="label label-default">待执行</span>';
            html += '<tr><td>' + escape(item.archiveCode) + '</td><td>' + escape(item.title) + '</td>'
                + '<td>' + escape(item.retentionName) + '</td><td>' + escape(item.retentionEndDate) + '</td>'
                + '<td>' + result + '</td></tr>';
        });
        html += '</tbody></table>';
        $("#detail-body").html(html);

        var status = destroy.status;
        $("#btn-approve-first").toggle(destroyFlags.canApprove && status === "PENDING");
        $("#btn-approve-second").toggle(destroyFlags.canApprove && status === "APPROVING");
        $("#btn-reject").toggle(destroyFlags.canApprove && (status === "PENDING" || status === "APPROVING"));
        $("#btn-withdraw").toggle(destroyFlags.canApply && (status === "PENDING" || status === "APPROVING"));
        $("#btn-execute").toggle(destroyFlags.canExecute && status === "APPROVED");
    }

    // ---------------- 候选 ----------------

    function candidateRows(list, bodyId, name) {
        if (!list.length) {
            $("#" + bodyId).html('<tr><td colspan="5" class="text-muted">没有符合条件的档案</td></tr>');
            return;
        }
        var html = '';
        list.forEach(function (row, index) {
            html += '<tr><td><input type="checkbox" name="' + name + '" value="' + row.archiveId + '" id="'
                + name + '-' + index + '"></td>'
                + '<td><label for="' + name + '-' + index + '" style="font-weight:normal;margin:0;">' + escape(row.archiveCode) + '</label></td>'
                + '<td>' + escape(row.title) + '</td>'
                + '<td>' + escape(row.retentionName) + '</td>'
                + '<td>' + escape(row.retentionEndDate) + '</td></tr>';
        });
        $("#" + bodyId).html(html);
    }

    function checkedIds(name) {
        return $('input[name="' + name + '"]:checked').map(function () {
            return Number(this.value);
        }).get();
    }

    return {
        init: function () {
            initDestroyTable();
            initExtendTable();
            loadStatistics();
            $('a[data-toggle="tab"]').on("shown.bs.tab", function () {
                $("#destroy-table").bootstrapTable("resetView");
                $("#extend-table").bootstrapTable("resetView");
            });
        },

        // ---- 销毁 ----
        searchDestroy: function () { reload("destroy-table"); },
        resetDestroy: function () {
            $("#destroy-form")[0].reset();
            reload("destroy-table");
        },
        openApply: function () {
            $("#apply-reason").val("");
            $("#apply-basis").val("");
            $("#apply-code").val("");
            $("#apply-title").val("");
            $("#candidate-body").html('<tr><td colspan="5" class="text-muted">点击“加载候选”查看可申请档案</td></tr>');
            $("#candidate-summary").text("");
            $("#apply-modal").modal("show");
            this.loadCandidates();
        },
        loadCandidates: function () {
            var params = {
                pageSize: 500, pageNum: 1,
                archiveCode: $.trim($("#apply-code").val() || ""),
                title: $.trim($("#apply-title").val() || "")
            };
            $.ajax({
                url: prefix + "/destroy/candidates",
                type: "POST",
                data: params,
                success: function (res) {
                    if (res.code !== 0) {
                        $.modal.alertWarning(res.msg || "加载候选失败");
                        return;
                    }
                    state.candidates = res.data || [];
                    candidateRows(state.candidates, "candidate-body", "destroy-pick");
                    $("#candidate-summary").text("共 " + state.candidates.length + " 件可申请");
                }
            });
        },
        submitApply: function () {
            var ids = checkedIds("destroy-pick");
            var reason = $.trim($("#apply-reason").val() || "");
            if (!ids.length) return $.modal.alertWarning("请勾选要销毁的档案");
            if (!reason) return $.modal.alertWarning("请填写销毁原因");
            $.modal.confirm("确认对 " + ids.length + " 件档案发起销毁申请？", function () {
                postJson(prefix + "/destroy/apply", {
                    archiveIds: ids, reason: reason, basis: $.trim($("#apply-basis").val() || "")
                }, function () {
                    $("#apply-modal").modal("hide");
                    $.modal.msgSuccess("销毁申请已提交");
                    reload("destroy-table");
                    loadStatistics();
                });
            });
        },
        openDetail: function (destroyId) {
            $.ajax({
                url: prefix + "/destroy/detail",
                type: "GET",
                data: { destroyId: destroyId },
                success: function (res) {
                    if (res.code !== 0) {
                        $.modal.alertWarning(res.msg || "读取失败");
                        return;
                    }
                    state.currentDestroy = res.data;
                    renderDetail(res.data);
                    $("#detail-modal").modal("show");
                }
            });
        },
        approveFirst: function () {
            var destroy = state.currentDestroy;
            if (!destroy) return;
            $.modal.confirm("确认一级审批通过？", function () {
                postJson(prefix + "/destroy/approve-first",
                    { destroyId: destroy.destroyId, opinion: $.trim($("#detail-opinion").val() || "") },
                    function () {
                        $("#detail-modal").modal("hide");
                        $.modal.msgSuccess("一级审批通过");
                        reload("destroy-table");
                        loadStatistics();
                    });
            });
        },
        approveSecond: function () {
            var destroy = state.currentDestroy;
            if (!destroy) return;
            $.modal.confirm("确认二级审批通过？通过后可执行销毁。", function () {
                postJson(prefix + "/destroy/approve-second",
                    { destroyId: destroy.destroyId, opinion: $.trim($("#detail-opinion").val() || "") },
                    function () {
                        $("#detail-modal").modal("hide");
                        $.modal.msgSuccess("二级审批通过，可执行销毁");
                        reload("destroy-table");
                        loadStatistics();
                    });
            });
        },
        rejectFirst: function () {
            var destroy = state.currentDestroy;
            if (!destroy) return;
            var reason = $.trim($("#detail-opinion").val() || "");
            if (!reason) return $.modal.alertWarning("请先填写驳回原因");
            $.modal.confirm("确认驳回该销毁单？", function () {
                postJson(prefix + "/destroy/reject", { destroyId: destroy.destroyId, reason: reason },
                    function () {
                        $("#detail-modal").modal("hide");
                        $.modal.msgSuccess("已驳回");
                        reload("destroy-table");
                        loadStatistics();
                    });
            });
        },
        withdraw: function () {
            var destroy = state.currentDestroy;
            if (!destroy) return;
            $.modal.confirm("确认撤回该销毁单？", function () {
                postJson(prefix + "/destroy/withdraw",
                    { destroyId: destroy.destroyId, reason: $.trim($("#detail-opinion").val() || "") },
                    function () {
                        $("#detail-modal").modal("hide");
                        $.modal.msgSuccess("已撤回");
                        reload("destroy-table");
                        loadStatistics();
                    });
            });
        },
        execute: function () {
            var destroy = state.currentDestroy;
            if (!destroy) return;
            $.modal.confirm("执行后将把 " + destroy.archiveCount + " 件档案置为“已销毁”（保留目录，不物理清除附件）。确认执行？", function () {
                postJson(prefix + "/destroy/execute", { destroyId: destroy.destroyId, scopeNote: "" },
                    function () {
                        $("#detail-modal").modal("hide");
                        $.modal.msgSuccess("销毁登记已执行");
                        reload("destroy-table");
                        loadStatistics();
                    });
            });
        },

        // ---- 延期 ----
        searchExtend: function () { reload("extend-table"); },
        resetExtend: function () {
            $("#extend-form")[0].reset();
            reload("extend-table");
        },
        openExtendApply: function () {
            $("#extend-reason").val("");
            $("#extend-apply-code").val("");
            $("#extend-candidate-body").html('<tr><td colspan="5" class="text-muted">点击“加载候选”查看可申请档案</td></tr>');
            $("#extend-apply-modal").modal("show");
            this.loadExtendCandidates();
        },
        loadExtendCandidates: function () {
            $.ajax({
                url: prefix + "/extend/candidates",
                type: "POST",
                data: {
                    pageSize: 500, pageNum: 1,
                    archiveCode: $.trim($("#extend-apply-code").val() || "")
                },
                success: function (res) {
                    if (res.code !== 0) {
                        $.modal.alertWarning(res.msg || "加载候选失败");
                        return;
                    }
                    state.extendCandidates = res.data || [];
                    candidateRows(state.extendCandidates, "extend-candidate-body", "extend-pick");
                }
            });
        },
        submitExtendApply: function () {
            var ids = checkedIds("extend-pick");
            var years = Number($("#extend-years").val());
            var reason = $.trim($("#extend-reason").val() || "");
            if (ids.length !== 1) return $.modal.alertWarning("一次只能为一件档案申请延期");
            if (!years) return $.modal.alertWarning("请选择延期年限");
            if (!reason) return $.modal.alertWarning("请填写延期理由");
            postJson(prefix + "/extend/apply", { archiveId: ids[0], extendYears: years, reason: reason },
                function () {
                    $("#extend-apply-modal").modal("hide");
                    $.modal.msgSuccess("延期申请已提交");
                    reload("extend-table");
                });
        },
        openExtendApprove: function (extendId) {
            var row = null;
            $("#extend-table").bootstrapTable("getData").forEach(function (item) {
                if (item.extendId === extendId) row = item;
            });
            if (!row) return;
            state.currentExtend = row;
            $("#extend-approve-info").html(
                '<dt>档号</dt><dd>' + escape(row.archiveCode) + '</dd>'
                + '<dt>题名</dt><dd>' + escape(row.title) + '</dd>'
                + '<dt>当前到期日</dt><dd>' + escape(row.originalDueDate) + '</dd>'
                + '<dt>申请延期</dt><dd>' + escape(row.extendYears) + ' 年 → ' + escape(row.newDueDate) + '</dd>'
                + '<dt>理由</dt><dd>' + escape(row.reason) + '</dd>');
            $("#extend-opinion").val("");
            $("#extend-approve-modal").modal("show");
        },
        approveExtend: function () {
            if (!state.currentExtend) return;
            $.modal.confirm("批准后档案到期日将顺延为 " + state.currentExtend.newDueDate + "，确认？", function () {
                postJson(prefix + "/extend/approve", {
                    extendId: state.currentExtend.extendId,
                    opinion: $.trim($("#extend-opinion").val() || "")
                }, function () {
                    $("#extend-approve-modal").modal("hide");
                    $.modal.msgSuccess("延期已批准");
                    reload("extend-table");
                });
            });
        },
        rejectExtend: function () {
            if (!state.currentExtend) return;
            postJson(prefix + "/extend/reject", {
                extendId: state.currentExtend.extendId,
                opinion: $.trim($("#extend-opinion").val() || "")
            }, function () {
                $("#extend-approve-modal").modal("hide");
                $.modal.msgSuccess("延期已驳回");
                reload("extend-table");
            });
        },
        withdrawExtend: function (extendId) {
            postJson(prefix + "/extend/withdraw", { extendId: extendId }, function () {
                $.modal.msgSuccess("延期申请已撤回");
                reload("extend-table");
            });
        }
    };

    function initExtendTable() {
        $("#extend-table").bootstrapTable({
            url: prefix + "/extend/list",
            method: "post",
            contentType: "application/x-www-form-urlencoded",
            sidePagination: "server",
            pagination: true,
            pageSize: 20,
            pageList: [10, 20, 50],
            striped: true,
            escape: true,
            queryParams: function (params) {
                var data = $.common.formToJSON("extend-form");
                data.pageSize = params.limit;
                data.pageNum = Math.floor(params.offset / params.limit) + 1;
                return data;
            },
            responseHandler: responseHandler(),
            columns: [
                { field: "archiveCode", title: "档号" },
                { field: "title", title: "题名" },
                { field: "originalDueDate", title: "原到期日" },
                { field: "extendYears", title: "延期", align: "center", formatter: function (v) { return escape(v) + " 年"; } },
                { field: "newDueDate", title: "新到期日" },
                { field: "statusLabel", title: "状态", formatter: function (v, row) {
                    var tone = row.status === "APPROVED" ? "success" : row.status === "REJECTED" ? "danger"
                        : row.status === "WITHDRAWN" ? "default" : "warning";
                    return '<span class="label label-' + tone + '">' + escape(row.statusLabel || row.status) + '</span>';
                } },
                { field: "applicantName", title: "申请人" },
                { field: "applyTimeText", title: "申请时间" },
                { title: "操作", align: "center", formatter: function (v, row) {
                    var buttons = '';
                    if (destroyFlags.canExtendApprove && row.status === "PENDING") {
                        buttons += '<button type="button" class="btn btn-primary btn-xs" onclick="destroyPage.openExtendApprove(' + row.extendId + ')">'
                            + '<i class="fa fa-gavel"></i> 审批</button> ';
                    }
                    if (destroyFlags.canExtendApply && row.status === "PENDING") {
                        buttons += '<button type="button" class="btn btn-default btn-xs" onclick="destroyPage.withdrawExtend(' + row.extendId + ')">'
                            + '<i class="fa fa-reply"></i> 撤回</button>';
                    }
                    return buttons || '<span class="text-muted">—</span>';
                } }
            ],
            onLoadSuccess: function (data) {
                $("#extend-summary").text("共 " + (data.total || 0) + " 条");
            },
            formatNoMatches: function () {
                return '<span class="text-muted">暂无延期申请</span>';
            }
        });
    }
})();

$(function () { destroyPage.init(); });
