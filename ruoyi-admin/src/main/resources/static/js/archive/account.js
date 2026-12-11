"use strict";

/**
 * 用户账号管理（M12-A 账号模块，M14 合并若依用户管理入口）。
 *
 * 页面只负责账号资料的增删改查、启停、导入导出、微信绑定/解绑/二维码；
 * 角色清单来自“角色管理”页，账号模块只做选择，不维护角色与权限矩阵。
 */
var account = (function () {
    var prefix = ctx + "archive/account/";
    var body = $("body");
    var canManage = String(body.attr("data-manage")) === "true";
    var canExport = String(body.attr("data-export")) === "true";
    var canViewPermissions = String(body.attr("data-permissions")) === "true";
    var csrf = $('meta[name="csrf-token"]').attr("content");
    var state = {
        depts: [],
        roles: [],
        current: null,
        resetUser: null,
        deleteUser: null,
        qrUser: null,
        qrUrl: null,
        statsSeq: 0,
        saveBusy: false,
        importBusy: false,
        tableReady: false
    };

    function url(path) {
        var root = prefix.replace(/\/+$/, "");
        var suffix = String(path || "").replace(/^\/+/, "");
        return suffix ? root + "/" + suffix : root;
    }

    function queryString(path, params) {
        var query = $.param(params || {});
        return path + (query ? (path.indexOf("?") >= 0 ? "&" : "?") + query : "");
    }

    function esc(value) {
        return $.common.escapeHtml(value == null ? "" : String(value));
    }

    function fetchJson(method, path, data) {
        var headers = { "X-Requested-With": "XMLHttpRequest" };
        if (csrf) {
            headers["X-CSRF-Token"] = csrf;
        }
        var options = { method: method, headers: headers };
        if (data !== undefined) {
            headers["Content-Type"] = "application/json";
            options.body = JSON.stringify(data);
        }
        return fetch(url(path), options).then(function (response) {
            return response.json().catch(function () { return null; }).then(function (answer) {
                if (response.redirected || response.status === 401) {
                    throw new Error("会话已过期，请重新登录。");
                }
                if (!response.ok || !answer || typeof answer !== "object") {
                    throw new Error(answer && answer.msg ? answer.msg : "请求失败，请重试。");
                }
                if (answer.code !== 0) {
                    throw new Error(answer.msg || "请求失败，请重试。");
                }
                return answer;
            });
        });
    }

    function request(path, data) {
        return fetchJson(data === undefined ? "GET" : "POST", path, data).then(function (answer) {
            return answer.data !== undefined && answer.data !== null ? answer.data : answer.msg;
        });
    }

    function formParams() {
        var params = {};
        $("#account-form").serializeArray().forEach(function (item) {
            var value = String(item.value == null ? "" : item.value).trim();
            if (value) {
                params[item.name] = value;
            }
        });
        return params;
    }

    function flattenDepts(nodes, prefixLabel) {
        var flat = [];
        (nodes || []).forEach(function (node) {
            var label = (prefixLabel ? prefixLabel + " / " : "") + (node.name || "");
            flat.push({ id: node.id, label: label, status: node.status });
            if (node.children && node.children.length) {
                flat = flat.concat(flattenDepts(node.children, label));
            }
        });
        return flat;
    }

    function roleLabel(role) {
        var name = role.roleName || role.roleKey || "";
        var sameName = state.roles.filter(function (item) {
            return (item.roleName || item.roleKey || "") === name;
        }).length > 1;
        return sameName ? name + "（" + (role.roleKey || role.roleId) + "）" : name;
    }

    function renderDeptOptions() {
        var filter = $("#dept-filter").empty().append('<option value="">全部部门</option>');
        var editor = $("#account-dept").empty().append('<option value="">请选择部门</option>');
        state.depts.forEach(function (dept) {
            filter.append($("<option>").val(dept.id).text(dept.label));
            editor.append($("<option>").val(dept.id)
                .text(dept.label + (dept.status === "1" ? "（已停用）" : "")));
        });
    }

    function renderRoleOptions() {
        var select = $("#role-filter").empty().append('<option value="">全部角色</option>');
        state.roles.forEach(function (role) {
            select.append($("<option>").val(role.roleId).text(roleLabel(role)));
        });
    }

    function loadOptions() {
        return Promise.all([
            request("deptTree").catch(function () { return []; }),
            request("roles").catch(function () { return []; })
        ]).then(function (results) {
            state.depts = flattenDepts(results[0] || []);
            state.roles = Array.isArray(results[1]) ? results[1] : [];
            renderDeptOptions();
            renderRoleOptions();
        });
    }

    function renderRoleBoxes(selectedIds) {
        var selected = (selectedIds || []).map(Number);
        var box = $("#account-role-boxes").empty();
        if (!state.roles.length) {
            box.append($("<span>").addClass("text-danger").text("角色清单加载失败，请刷新页面后重试"));
            return;
        }
        state.roles.forEach(function (role, index) {
            var id = "account-role-" + role.roleId + "-" + index;
            var disabled = role.assignable === false;
            var label = $("<label>").addClass("role-chip").attr("for", id);
            var input = $("<input>").attr({ type: "checkbox", id: id, value: role.roleId });
            if (selected.indexOf(Number(role.roleId)) >= 0) {
                input.prop("checked", true);
            }
            if (disabled) {
                input.prop("disabled", true);
                label.attr("title", Number(role.roleId) === 1
                    ? "超级管理员只能由 1 号账号持有"
                    : "当前账号无权分配该角色");
            }
            label.append(input).append(document.createTextNode(roleLabel(role)));
            box.append(label);
        });
    }

    function rowActions(row) {
        var html = '<a class="btn btn-info btn-xs" href="javascript:void(0)" onclick="account.detail('
            + Number(row.userId) + ')"><i class="fa fa-search"></i> 详情</a>';
        if (canManage && Number(row.userId) !== 1) {
            html += ' <a class="btn btn-primary btn-xs" href="javascript:void(0)" onclick="account.edit('
                + Number(row.userId) + ')"><i class="fa fa-edit"></i> 编辑</a>';
            html += ' <a class="btn btn-default btn-xs" href="javascript:void(0)" onclick="account.resetPassword('
                + Number(row.userId) + ')"><i class="fa fa-key"></i> 重置密码</a>';
            var disabling = row.status === "0";
            html += ' <a class="btn ' + (disabling ? "btn-warning" : "btn-success")
                + ' btn-xs" href="javascript:void(0)" onclick="account.changeStatus('
                + Number(row.userId) + ',\'' + (row.status || "0") + '\')"><i class="fa '
                + (disabling ? "fa-lock" : "fa-unlock") + '"></i> ' + (disabling ? "停用" : "启用") + '</a>';
        }
        return html;
    }

    function initTable() {
        if (state.tableReady) {
            return;
        }
        state.tableReady = true;
        $.table.init({
            url: url("list"),
            method: "get",
            formId: "account-form",
            sortName: "createTime",
            sortOrder: "desc",
            pageSize: 10,
            columns: [
                { field: "userNo", title: "用户编号", sortable: true },
                { field: "loginName", title: "登录账号", sortable: true },
                { field: "userName", title: "姓名", sortable: true },
                {
                    field: "deptName", title: "部门",
                    formatter: function (_, row) {
                        return esc(row.dept && row.dept.deptName ? row.dept.deptName : "—");
                    }
                },
                {
                    field: "roles", title: "角色",
                    formatter: function (_, row) {
                        var names = (row.roles || []).map(function (role) { return role.roleName; })
                            .filter(function (name) { return !!name; });
                        return names.length ? esc(names.join("、")) : "—";
                    }
                },
                {
                    field: "status", title: "状态", align: "center",
                    formatter: function (_, row) {
                        if (row.status === "0") {
                            return '<span class="status active">正常</span>';
                        }
                        if (row.status === "1") {
                            return '<span class="status disabled">停用</span>';
                        }
                        return "—";
                    }
                },
                {
                    field: "arcArchivist", title: "档案员", align: "center",
                    formatter: function (_, row) { return row.arcArchivist === "1" ? "是" : "否"; }
                },
                {
                    field: "wxBound", title: "微信绑定", align: "center",
                    formatter: function (_, row) {
                        return row.wxBound === "1"
                            ? '<span class="status active">已绑定</span>'
                            : '<span class="status disabled">未绑定</span>';
                    }
                },
                {
                    field: "loginDate", title: "最近登录",
                    formatter: function (value) { return esc(value || "—"); }
                },
                { title: "操作", align: "center", formatter: function (_, row) { return rowActions(row); } }
            ],
            onLoadSuccess: function () {
                loadStats();
            }
        });
    }

    function loadStats() {
        var sequence = ++state.statsSeq;
        var path = queryString("statistics", formParams());
        request(path).then(function (stats) {
            if (sequence !== state.statsSeq) {
                return;
            }
            var data = stats || {};
            $("#metric-total").text(data.total == null ? "—" : data.total);
            $("#metric-active").text(data.active == null ? "—" : data.active);
            $("#metric-disabled").text(data.disabled == null ? "—" : data.disabled);
            $("#metric-archivist").text(data.archivist == null ? "—" : data.archivist);
            $("#metric-bound").text(data.wxBound == null ? "—" : data.wxBound);
        }).catch(function () {
            if (sequence !== state.statsSeq) {
                return;
            }
            ["total", "active", "disabled", "archivist", "bound"].forEach(function (key) {
                $("#metric-" + key).text("—");
            });
        });
    }

    function hideEditorError() {
        $("#account-editor-error").prop("hidden", true).text("");
        $("#account-user-no-hint").prop("hidden", true).text("");
    }

    function showEditorError(message) {
        $("#account-editor-error").text(message).prop("hidden", false);
    }

    function resetEditor() {
        $("#account-editor")[0].reset();
        $("#account-editor [name=userId]").val("");
        $("#account-editor-title").text("新增账号");
        $("#account-login-name").prop("disabled", false);
        hideEditorError();
    }

    function loadNextUserNo() {
        request("nextUserNo").then(function (no) {
            $("#account-user-no").val(no || "");
        }).catch(function (error) {
            showEditorError(error.message);
        });
    }

    function checkUserNo() {
        var value = $.trim($("#account-user-no").val());
        if (!value) {
            $("#account-user-no-hint").prop("hidden", true).text("");
            return;
        }
        var userId = $("#account-editor [name=userId]").val() || "0";
        request("checkUserNo?userId=" + encodeURIComponent(userId)
            + "&userNo=" + encodeURIComponent(value)).then(function (info) {
            var message = info && info.available === false ? (info.message || "该用户编号已被占用") : "";
            $("#account-user-no-hint").text(message).prop("hidden", !message);
        }).catch(function () {
            // 失焦校验失败不打断填写
        });
    }

    function openAdd() {
        resetEditor();
        renderRoleBoxes([]);
        $("#account-dept").val("");
        $("#account-editor-modal").modal("show");
        loadNextUserNo();
    }

    function fillEditor(detail) {
        resetEditor();
        $("#account-editor-title").text("编辑账号");
        $("#account-editor [name=userId]").val(detail.userId);
        $("#account-user-no").val(detail.userNo || "");
        $("#account-login-name").val(detail.loginName || "").prop("disabled", true);
        $("#account-user-name").val(detail.userName || "");
        $("#account-dept").val(detail.deptId ? String(detail.deptId) : "");
        $("#account-phone").val(detail.phonenumber || "");
        $("#account-email").val(detail.email || "");
        $("#account-archivist").val(detail.arcArchivist === "1" ? "1" : "0");
        $("#account-remark").val(detail.remark || "");
        var roleIds = detail.roleIds || (detail.roles || []).map(function (role) { return role.roleId; });
        renderRoleBoxes(roleIds);
        $("#account-editor-modal").modal("show");
    }

    function fetchDetail(userId) {
        return request(String(userId));
    }

    function edit(userId) {
        $("#account-detail-modal").modal("hide");
        fetchDetail(userId).then(fillEditor).catch(function (error) {
            $.modal.alertError(error.message);
        });
    }

    function save() {
        if (state.saveBusy) {
            return;
        }
        var creating = !$("#account-editor [name=userId]").val();
        var loginName = $.trim($("#account-login-name").val());
        if (creating && (loginName.length < 5 || loginName.length > 20)) {
            showEditorError("登录账号长度须为 5-20 位；初始密码与登录账号相同。");
            return;
        }
        var form = $("#account-editor")[0];
        if (!form.reportValidity()) {
            return;
        }
        var roleIds = $("#account-role-boxes input:checked").map(function () {
            return Number(this.value);
        }).get();
        if (!roleIds.length) {
            showEditorError("请至少选择一个角色");
            return;
        }
        var userId = $("#account-editor [name=userId]").val();
        var payload = {
            userId: userId ? Number(userId) : null,
            userNo: $.trim($("#account-user-no").val()),
            userName: $.trim($("#account-user-name").val()),
            deptId: $("#account-dept").val() ? Number($("#account-dept").val()) : null,
            roleIds: roleIds,
            phonenumber: $.trim($("#account-phone").val()),
            email: $.trim($("#account-email").val()),
            arcArchivist: $("#account-archivist").val(),
            remark: $.trim($("#account-remark").val())
        };
        if (creating) {
            payload.loginName = loginName;
        }
        state.saveBusy = true;
        $("#account-save").prop("disabled", true);
        hideEditorError();
        fetchJson(creating ? "POST" : "PUT", "", payload).then(function () {
            $("#account-editor-modal").modal("hide");
            $.modal.msgSuccess(creating ? "账号已新增，初始口令与登录账号一致" : "账号已更新");
            $.table.refresh();
        }).catch(function (error) {
            showEditorError(error.message);
        }).finally(function () {
            state.saveBusy = false;
            $("#account-save").prop("disabled", false);
        });
    }

    function appendDetail(list, label, value) {
        list.append($("<dt>").text(label));
        list.append($("<dd>").text(value == null || value === "" ? "—" : String(value)));
    }

    function renderDetail(detail) {
        var list = $("<dl>").addClass("detail-list");
        appendDetail(list, "用户编号", detail.userNo);
        appendDetail(list, "登录账号", detail.loginName);
        appendDetail(list, "姓名", detail.userName);
        appendDetail(list, "部门", detail.deptName);
        appendDetail(list, "角色", detail.roleNames);
        appendDetail(list, "手机号码", detail.phonenumber);
        appendDetail(list, "邮箱", detail.email);
        appendDetail(list, "状态", detail.statusLabel || (detail.status === "0" ? "正常" : "停用"));
        appendDetail(list, "档案员", detail.arcArchivist === "1" ? "是" : "否");
        appendDetail(list, "密级上限", detail.arcSecretLevel || "—（由权限模块维护）");
        appendDetail(list, "微信绑定", detail.wxBound ? "已绑定" : "未绑定");
        appendDetail(list, "最近登录", detail.loginDate
            ? detail.loginDate + "（" + (detail.loginIp || "未知IP") + "）"
            : "从未登录");
        appendDetail(list, "在线会话", detail.onlineSessions == null ? 0 : detail.onlineSessions);
        appendDetail(list, "创建", ((detail.createBy || "") + " " + (detail.createTime || "")).trim());
        appendDetail(list, "备注", detail.remark);
        $("#account-detail-body").empty().append(list);

        var actions = $("#account-detail-actions").empty();
        var builtInAdmin = Number(detail.userId) === 1;
        if (canManage && !builtInAdmin) {
            actions.append($('<button class="btn btn-primary" type="button">编辑</button>')
                .on("click", function () { edit(detail.userId); }));
            actions.append($('<button class="btn btn-default" type="button">重置密码</button>')
                .on("click", function () { resetPassword(detail.userId); }));
            var disabling = detail.status === "0";
            actions.append($('<button class="btn ' + (disabling ? "btn-warning" : "btn-success")
                + '" type="button">' + (disabling ? "停用" : "启用") + '</button>')
                .on("click", function () { changeStatus(detail.userId, detail.status); }));
            actions.append($('<button class="btn btn-default" type="button">绑定二维码</button>')
                .on("click", function () { openQr(detail); }));
            if (detail.wxBound) {
                actions.append($('<button class="btn btn-default" type="button">解除微信绑定</button>')
                    .on("click", function () { unbind(detail); }));
            }
            actions.append($('<button class="btn btn-danger" type="button">删除账号</button>')
                .on("click", function () { openDelete(detail); }));
        }
        actions.append($('<button class="btn btn-default" type="button" data-dismiss="modal">关闭</button>'));
    }

    function detail(userId) {
        fetchDetail(userId).then(function (detailData) {
            state.current = detailData;
            renderDetail(detailData);
            $("#account-detail-modal").modal("show");
        }).catch(function (error) {
            $.modal.alertError(error.message);
        });
    }

    function resetPassword(userId) {
        fetchDetail(userId).then(function (detailData) {
            state.resetUser = detailData;
            $("#account-detail-modal").modal("hide");
            $("#account-reset-name").text(detailData.userName || detailData.loginName || "");
            $("#account-reset-password, #account-reset-confirm").val("");
            $("#account-reset-error").prop("hidden", true).text("");
            $("#account-reset-modal").modal("show");
        }).catch(function (error) {
            $.modal.alertError(error.message);
        });
    }

    function submitReset() {
        if (!state.resetUser) {
            return;
        }
        var password = $("#account-reset-password").val() || "";
        var confirm = $("#account-reset-confirm").val() || "";
        var error = $("#account-reset-error");
        if (password.length < 5 || password.length > 20) {
            error.text("新密码长度须为 5-20 位").prop("hidden", false);
            return;
        }
        if (password !== confirm) {
            error.text("两次输入的新密码不一致").prop("hidden", false);
            return;
        }
        error.prop("hidden", true);
        $("#account-reset-submit").prop("disabled", true);
        fetchJson("POST", "resetPwd", { userId: state.resetUser.userId, password: password }).then(function () {
            $("#account-reset-modal").modal("hide");
            $.modal.msgSuccess("密码已重置");
            $.table.refresh();
        }).catch(function (ex) {
            error.text(ex.message).prop("hidden", false);
        }).finally(function () {
            $("#account-reset-submit").prop("disabled", false);
        });
    }

    function changeStatus(userId, status) {
        fetchDetail(userId).then(function (detailData) {
            var disabling = detailData.status === "0";
            $("#account-detail-modal").modal("hide");
            $.modal.confirm((detailData.loginName || "") + "。" + (disabling
                ? "停用后该账号立即无法登录，微信小程序会话同时失效；记录与审计保留，可随时恢复。"
                : "启用后该账号可正常登录，微信绑定关系保持不变。"), function () {
                fetchJson("PUT", "status", {
                    userId: detailData.userId,
                    status: disabling ? "1" : "0"
                }).then(function () {
                    $.modal.msgSuccess(disabling ? "账号已停用" : "账号已启用");
                    $.table.refresh();
                }).catch(function (error) {
                    $.modal.alertError(error.message);
                });
            });
        }).catch(function (error) {
            $.modal.alertError(error.message);
        });
    }

    function unbind(detailData) {
        $.modal.confirm("解除后该账号的小程序令牌立即失效，用户需要重新扫码绑定。是否继续？", function () {
            fetchJson("POST", "unbind/" + Number(detailData.userId)).then(function () {
                $("#account-detail-modal").modal("hide");
                $.modal.msgSuccess("已解除该账号的微信绑定");
                $.table.refresh();
            }).catch(function (error) {
                $.modal.alertError(error.message);
            });
        });
    }

    function openDelete(detailData) {
        state.deleteUser = detailData;
        $("#account-detail-modal").modal("hide");
        $("#account-delete-name").text(detailData.loginName || "");
        $("#account-delete-confirm").val("");
        $("#account-delete-error").prop("hidden", true).text("");
        $("#account-delete-modal").modal("show");
    }

    function submitDelete() {
        if (!state.deleteUser) {
            return;
        }
        var input = $.trim($("#account-delete-confirm").val());
        var error = $("#account-delete-error");
        if (input !== (state.deleteUser.loginName || "")) {
            error.text("输入的登录账号不一致，已取消删除").prop("hidden", false);
            return;
        }
        error.prop("hidden", true);
        $("#account-delete-submit").prop("disabled", true);
        fetchJson("DELETE", String(state.deleteUser.userId)).then(function (answer) {
            if (answer.data === true) {
                location.href = ctx + "logout";
                return;
            }
            $("#account-delete-modal").modal("hide");
            $.modal.msgSuccess("账号已删除");
            $.table.refresh();
        }).catch(function (ex) {
            error.text(ex.message).prop("hidden", false);
        }).finally(function () {
            $("#account-delete-submit").prop("disabled", false);
        });
    }

    function revokeQr() {
        if (state.qrUrl) {
            URL.revokeObjectURL(state.qrUrl);
            state.qrUrl = null;
        }
    }

    function openQr(detailData) {
        state.qrUser = detailData;
        revokeQr();
        $("#account-detail-modal").modal("hide");
        $("#account-qr-no").text(detailData.userNo || "");
        var holder = $("#account-qr-holder").text("正在生成二维码…");
        $("#account-qr-modal").modal("show");
        var headers = { "X-Requested-With": "XMLHttpRequest" };
        if (csrf) {
            headers["X-CSRF-Token"] = csrf;
        }
        fetch(url("bindqrcode?userNo=" + encodeURIComponent(detailData.userNo || "")), { headers: headers })
            .then(function (response) {
                if (!response.ok) {
                    throw new Error("二维码生成失败，请检查用户编号。");
                }
                return response.blob();
            }).then(function (blob) {
                state.qrUrl = URL.createObjectURL(blob);
                var image = $("<img>").attr({
                    alt: "用户编号 " + (detailData.userNo || "") + " 的绑定二维码",
                    src: state.qrUrl
                });
                holder.empty().append(image);
            }).catch(function (error) {
                holder.text(error.message);
            });
    }

    function showImportResult(message, failed) {
        $("#account-import-result").text(message)
            .prop("hidden", false)
            .toggleClass("text-danger", !!failed)
            .toggleClass("text-muted", !failed);
    }

    function submitImport() {
        if (state.importBusy) {
            return;
        }
        var file = $("#account-import-file")[0].files[0];
        if (!file) {
            showImportResult("请选择 .xlsx 文件", true);
            return;
        }
        var body = new FormData();
        body.append("file", file);
        var headers = { "X-Requested-With": "XMLHttpRequest" };
        if (csrf) {
            headers["X-CSRF-Token"] = csrf;
        }
        state.importBusy = true;
        $("#account-import-submit").prop("disabled", true);
        showImportResult("正在导入…", false);
        fetch(url("import"), { method: "POST", headers: headers, body: body })
            .then(function (response) {
                return response.json().catch(function () { return null; }).then(function (answer) {
                    if (response.redirected || response.status === 401) {
                        throw new Error("会话已过期，请重新登录。");
                    }
                    if (!response.ok || !answer || answer.code !== 0) {
                        throw new Error(answer && answer.msg ? answer.msg : "导入失败，请重试。");
                    }
                    return answer;
                });
            }).then(function (answer) {
                var summary = answer.data || {};
                var lines = ["导入完成：成功 " + (summary.success || 0) + " 条（新增 "
                    + (summary.created || 0) + "，更新 " + (summary.updated || 0) + "），失败 "
                    + (summary.failed || 0) + " 条。"];
                (summary.failures || []).forEach(function (item) {
                    lines.push("第" + item.row + "行（" + (item.userNo || "—") + "）：" + item.reason);
                });
                showImportResult(lines.join("\n"), (summary.failed || 0) > 0);
                $.table.refresh();
            }).catch(function (error) {
                showImportResult(error.message, true);
            }).finally(function () {
                state.importBusy = false;
                $("#account-import-submit").prop("disabled", false);
            });
    }

    function openImport() {
        $("#account-import-file").val("");
        $("#account-import-result").prop("hidden", true).text("");
        $("#account-import-submit").prop("disabled", false);
        $("#account-import-modal").modal("show");
    }

    function exportData() {
        var query = $.param(formParams());
        location.href = url("export") + (query ? "?" + query : "");
    }

    function renderPrintView(rows) {
        var container = $("#account-print-view").empty();
        container.append($("<h4>").text("用户账号清单"));
        container.append($("<p>").text("共 " + rows.length + " 条 · " + new Date().toLocaleString("zh-CN")));
        if (!rows.length) {
            container.append($("<p>").text("没有符合条件的账号。"));
            return;
        }
        var table = $("<table>").addClass("table table-bordered");
        var headers = ["用户编号", "登录账号", "姓名", "部门", "角色", "状态", "档案员", "微信绑定", "最近登录"];
        var headRow = $("<tr>");
        headers.forEach(function (label) {
            headRow.append($("<th>").text(label));
        });
        table.append($("<thead>").append(headRow));
        var tbody = $("<tbody>");
        rows.forEach(function (row) {
            var tr = $("<tr>");
            [row.userNo || "—", row.loginName || "", row.userName || "",
                row.dept && row.dept.deptName ? row.dept.deptName : "—",
                (row.roles || []).map(function (role) { return role.roleName; }).join("、") || "—",
                row.status === "0" ? "正常" : "停用",
                row.arcArchivist === "1" ? "是" : "否",
                row.wxBound === "1" ? "已绑定" : "未绑定",
                row.loginDate || "—"].forEach(function (value) {
                tr.append($("<td>").text(value));
            });
            tbody.append(tr);
        });
        table.append(tbody);
        container.append(table);
    }

    function printResult() {
        request(queryString("all", formParams())).then(function (rows) {
            renderPrintView(rows || []);
            $("body").addClass("printing");
            window.print();
            window.setTimeout(function () { $("body").removeClass("printing"); }, 800);
        }).catch(function (error) {
            $.modal.alertError(error.message);
        });
    }

    function openPermissions() {
        $.modal.openTab("权限管理", ctx + "archive/permission");
    }

    function bindEvents() {
        $("#account-next-no").on("click", loadNextUserNo);
        $("#account-save").on("click", save);
        $("#account-editor").on("submit", function (event) {
            event.preventDefault();
            save();
        });
        $("#account-user-no").on("blur", checkUserNo);
        $("#account-import-submit").on("click", submitImport);
        $("#account-reset-submit").on("click", submitReset);
        $("#account-delete-submit").on("click", submitDelete);
        $("#account-qr-modal").on("hidden.bs.modal", function () {
            revokeQr();
            state.qrUser = null;
            $("#account-qr-holder").empty().text("正在生成二维码…");
        });
        $("#account-detail-modal").on("hidden.bs.modal", function () {
            state.current = null;
        });
        $("#account-reset-modal").on("hidden.bs.modal", function () {
            state.resetUser = null;
        });
        $("#account-delete-modal").on("hidden.bs.modal", function () {
            state.deleteUser = null;
        });
        $("#account-editor-modal").on("hidden.bs.modal", hideEditorError);
    }

    function init() {
        bindEvents();
        loadOptions().then(initTable).catch(initTable);
    }

    $(function () {
        init();
    });

    return {
        search: function () { $.table.search("account-form"); },
        reset: function () {
            $("#account-form")[0].reset();
            $.table.search("account-form");
        },
        openAdd: openAdd,
        edit: edit,
        detail: detail,
        resetPassword: resetPassword,
        changeStatus: changeStatus,
        openImport: openImport,
        exportData: exportData,
        printResult: printResult,
        openPermissions: openPermissions
    };
})();
