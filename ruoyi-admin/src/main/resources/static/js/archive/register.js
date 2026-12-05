var archive = (function () {
    var prefix = ctx + "records";
    var importRows = [];
    var statusNames = { DRAFT: "草稿", SUBMITTED: "已提交" };
    var statusColors = { DRAFT: "#5bc0de", SUBMITTED: "#5cb85c" };
    var secretNames = { 0: "公开", 1: "内部", 2: "秘密", 3: "机密" };
    var metadata = { schema: null, categoryId: "", values: {}, request: 0, loading: false, failed: false, saving: false };
    var tagChoices = [], selectedTags = [], retainedTags = [], metadataBatch = null;

    function renderTags() {
        var host = document.getElementById("archive-tags");
        var all = tagChoices.filter(function (tag) { return tag.enabled; });
        retainedTags.forEach(function (tag) { if (!all.some(function (t) { return String(t.id) === String(tag.id); })) all.push(tag); });
        host.replaceChildren();
        all.forEach(function (tag) { var option = new Option(tag.name + (tag.enabled ? "" : "（已停用）"), tag.id); option.selected = selectedTags.map(String).includes(String(tag.id)); host.add(option); });
    }

    function loadTags() {
        $.get(prefix + "/tags?all=true", function (res) {
            if (res.code !== 0) return;
            tagChoices = res.data || [];
            var filter = document.getElementById("filter-tag");
            tagChoices.forEach(function (tag) { filter.add(new Option(tag.name, tag.id)); });
            renderTags();
        });
    }

    function postJson(url, data, done, failed, complete) {
        $.ajax({
            url: prefix + url,
            type: "POST",
            contentType: "application/json;charset=UTF-8",
            data: JSON.stringify(data),
            success: done,
            error: failed,
            complete: complete
        });
    }

    function escape(value) {
        return $('<div>').text(value == null ? "" : value).html();
    }

    function loadCategories() {
        $.get(prefix + "/categories", function (res) {
            if (res.code !== 0) return;
            var formOptions = '<option value="">请选择分类</option>';
            var filterOptions = '<option value="">全部分类</option>';
            $.each(res.data || [], function (_, item) {
                var label = escape(item.path + " [" + item.code + "]");
                formOptions += '<option value="' + item.id + '">' + label + '</option>';
                filterOptions += '<option value="' + item.id + '">' + label + '</option>';
            });
            $('#archive-editor [name="categoryId"]').html(formOptions);
            $('#filter-category').html(filterOptions);
        });
    }

    function showResult(res, onSuccess) {
        if (res.code === 0) onSuccess();
        else $.modal.alertWarning(res.msg || "操作失败");
    }

    function rowActions(row) {
        //按权限生成档案行操作入口
        var html = [];
        if (archiveFlags.canFiles) html.push('<a class="btn btn-default btn-xs" onclick="archive.files(' + row.archiveId + ')"><i class="fa fa-paperclip"></i>附件</a> ');
        if (archiveFlags.canView) html.push('<a class="btn btn-info btn-xs" onclick="archive.detail(' + row.archiveId + ')"><i class="fa fa-eye"></i>详情</a> ');
        if (archiveFlags.canEdit && row.archiveStatus === "DRAFT") html.push('<a class="btn btn-primary btn-xs" onclick="archive.edit(' + row.archiveId + ')"><i class="fa fa-edit"></i>编辑</a> ');
        if (archiveFlags.canSubmit && row.archiveStatus === "DRAFT") html.push('<a class="btn btn-success btn-xs" onclick="archive.submit(' + row.archiveId + ',' + row.version + ')"><i class="fa fa-check"></i>提交</a> ');
        if (archiveFlags.canDelete && row.archiveStatus === "DRAFT") html.push('<a class="btn btn-danger btn-xs" onclick="archive.remove(' + row.archiveId + ',' + row.version + ',false)"><i class="fa fa-remove"></i>撤销</a>');
        if (archiveFlags.canDeleteSubmitted && row.archiveStatus === "SUBMITTED") html.push('<a class="btn btn-danger btn-xs" onclick="archive.remove(' + row.archiveId + ',' + row.version + ',true)"><i class="fa fa-remove"></i>删除</a>');
        return html.join("");
    }

    function editorValues() {
        var data = {};
        $.each($("#archive-editor").serializeArray(), function (_, item) { data[item.name] = item.value; });
        ["archiveId", "version", "categoryId", "secretLevel"].forEach(function (key) {
            if (data[key] !== "") data[key] = Number(data[key]);
        });
        if (!data.metadataJson) data.metadataJson = "{}";
        if (metadata.schema && metadata.schema.version > 0) {
            data.metadataJson = JSON.stringify(metadataValues());
        }
        data.metadataTemplateVersion = metadata.schema ? metadata.schema.version : null;
        data.tagIds = ($("#archive-tags").val() || []).map(Number);
        return data;
    }

    function element(tag, text, className) {
        var item = document.createElement(tag);
        if (text != null) item.textContent = text;
        if (className) item.className = className;
        return item;
    }

    function metadataValues() {
        var values = {};
        document.querySelectorAll("#archive-metadata-fields input").forEach(function (input) {
            Object.defineProperty(values, input.dataset.key, {
                value: input.value, enumerable: true, configurable: true
            });
        });
        return values;
    }

    function parseMetadata(json) {
        try {
            var values = JSON.parse(json || "{}");
            return values && typeof values === "object" && !Array.isArray(values) ? values : {};
        } catch (error) {
            return {};
        }
    }

    function updateSaveState() {
        $("#archive-save").prop("disabled", metadata.loading || metadata.failed || metadata.saving || !metadata.categoryId);
        $("#archive-category").prop("disabled", metadata.saving);
    }

    function legacyMetadata(values) {
        var details = element("details");
        details.append(element("summary", "关联前的扩展信息"),
            element("pre", JSON.stringify(values, null, 2)));
        return details;
    }

    function resetMetadata(record) {
        selectedTags = record && record.tagIds || []; retainedTags = record && record.tags || []; renderTags();
        metadata.request++;
        metadata.schema = null;
        metadata.categoryId = record ? String(record.categoryId) : "";
        metadata.values = parseMetadata(record && record.metadataJson);
        metadata.loading = false;
        metadata.failed = false;
        metadata.saving = false;
        $("#archive-metadata-fields").empty();
        $("#archive-metadata-raw").prop("hidden", true);
        $("#archive-metadata-retry").prop("hidden", true);
        $("#archive-metadata").val(record && record.metadataJson || "{}");
        $("#archive-metadata-notice").text("选择分类后读取字段。").removeClass("text-danger");
        updateSaveState();
    }

    function displayMetadata(schema, values) {
        metadata.schema = schema;
        var host = document.getElementById("archive-metadata-fields");
        host.replaceChildren();
        var templated = schema.version > 0;
        $("#archive-metadata-raw").prop("hidden", templated);
        $('#archive-editor [name="metadataTemplateVersion"]').val(schema.version);
        var notice = templated ? schema.name + " · 第 " + schema.version + " 版" : "该分类尚未配置模板，可填写 JSON 扩展信息。";
        if (schema.bindingRequired) notice += "。保存时关联此模板，原有扩展信息保留在历史记录中。";
        $("#archive-metadata-notice").text(notice).removeClass("text-danger");
        (schema.fields || []).forEach(function (field, index) {
            var wrapper = element("div", null, "form-group");
            var input = element("input", null, "form-control");
            input.type = field.type;
            input.id = "archive-meta-" + index;
            input.dataset.key = field.key;
            input.required = field.required;
            if (field.type === "text") input.maxLength = 1000;
            if (field.type === "number") input.step = "any";
            var value = Object.prototype.hasOwnProperty.call(values, field.key) ? values[field.key] : "";
            input.value = value == null ? "" : String(value);
            var label = element("label", field.label);
            label.htmlFor = input.id;
            if (field.required) label.append(" ", element("span", "必填", "text-danger"));
            if (field.unique) label.append(" ", element("span", "唯一", "text-muted"));
            var error = element("p", "", "help-block text-danger");
            error.id = input.id + "-error";
            error.hidden = true;
            input.setAttribute("aria-describedby", error.id);
            wrapper.append(label, input, error);
            host.append(wrapper);
        });
        if (schema.legacyValues && Object.keys(schema.legacyValues).length) {
            host.append(legacyMetadata(schema.legacyValues));
        }
    }

    function loadMetadata(values) {
        var selected = $("#archive-category").val();
        var sequence = ++metadata.request;
        metadata.categoryId = selected || "";
        metadata.schema = null;
        metadata.failed = false;
        metadata.loading = !!selected;
        $("#archive-metadata-retry").prop("hidden", true);
        $("#archive-metadata-fields").empty();
        $("#archive-metadata-raw").prop("hidden", true);
        $("#archive-metadata-notice").text(selected ? "正在读取字段…" : "选择分类后读取字段。").removeClass("text-danger");
        updateSaveState();
        if (!selected) return;
        var parameters = { categoryId: selected };
        var id = $('#archive-editor [name="archiveId"]').val();
        if (id) parameters.archiveId = id;
        function fail(message) {
            if (sequence !== metadata.request) return;
            metadata.failed = true;
            $("#archive-metadata-notice").text(message).addClass("text-danger");
            $("#archive-metadata-retry").prop("hidden", false);
        }
        $.get(prefix + "/metadata/schema", parameters, function (res) {
            if (sequence !== metadata.request) return;
            if (res.code !== 0) return fail(res.msg || "无法读取字段");
            metadata.values = values || {};
            displayMetadata(res.data, metadata.values);
        }).fail(function (xhr) {
            fail(xhr.responseJSON && xhr.responseJSON.msg || "字段读取失败，请重试");
        }).always(function () {
            if (sequence !== metadata.request) return;
            metadata.loading = false;
            updateSaveState();
        });
    }

    function showMetadataErrors(res) {
        var errors = res && res.data && res.data.errors || {};
        var first = null;
        document.querySelectorAll("#archive-metadata-fields input").forEach(function (input) {
            var message = Object.prototype.hasOwnProperty.call(errors, input.dataset.key) ? errors[input.dataset.key] : "";
            var error = document.getElementById(input.getAttribute("aria-describedby"));
            error.textContent = message;
            error.hidden = !message;
            input.setAttribute("aria-invalid", String(!!message));
            if (message && !first) first = input;
        });
        if (first) first.focus();
    }

    function displayMetadataDetail(record) {
        var host = document.getElementById("detail-metadata");
        host.replaceChildren(element("h5", "扩展字段"));
        if (record.tags && record.tags.length) host.append(element("p", "标签：" + record.tags.map(function (tag) { return tag.name + (tag.enabled ? "" : "（已停用）"); }).join("、")));
        var values = parseMetadata(record.metadataJson);
        var schema = record.metadataSchema;
        if (schema && schema.version > 0) {
            host.append(element("p", schema.name + " · 第 " + schema.version + " 版", "text-muted"));
            var list = element("dl");
            (schema.fields || []).forEach(function (field) {
                var value = Object.prototype.hasOwnProperty.call(values, field.key) ? values[field.key] : "";
                list.append(element("dt", field.label), element("dd", value == null ? "" : String(value)));
            });
            host.append(list);
        } else {
            var label = schema && schema.version === 0 ? "未使用模板" : "历史扩展信息";
            host.append(element("p", label, "text-muted"), element("pre", JSON.stringify(values, null, 2)));
        }
        if (schema && schema.legacyValues && Object.keys(schema.legacyValues).length) {
            host.append(legacyMetadata(schema.legacyValues));
        }
    }

    function initMetadata() {
        $("#archive-category").on("change", function () {
            var selected = this.value;
            var prior = metadata.categoryId;
            if (selected === prior) return;
            var current = metadataValues();
            var populated = metadata.schema && metadata.schema.version > 0 ?
                Object.keys(current).some(function (key) { return current[key] !== ""; }) :
                $("#archive-metadata").val().trim() !== "{}" && $("#archive-metadata").val().trim() !== "";
            if (prior && populated && !window.confirm("更换分类后需要重新填写扩展字段，继续？")) {
                this.value = prior;
                return;
            }
            $("#archive-metadata").val("{}");
            loadMetadata({});
        });
        $("#archive-metadata-retry").on("click", function () { loadMetadata(metadata.values); });
        $("#archive-editor").on("submit", function (event) {
            event.preventDefault();
            archive.save();
        });
        $("#archive-modal").on("hidden.bs.modal", function () {
            metadata.request++;
            metadata.loading = false;
        });
    }

    function loadStatistics() {
        //发送统计的post请求
        $.post(prefix + "/statistics", $.common.formToJSON("archive-form"), function (res) {
            if (res.code !== 0) return;
            var dimension = $("#statistics-by").val() || "status";
            var totals = {};
            $.each(res.data || [], function (_, item) { totals[item.statisticKey] = item.total; });
            var textParts = [];
            $.each(totals, function (key, count) {
                var label = dimension === "status" ? (statusNames[key] || key)
                    : dimension === "secretLevel" ? (secretNames[key] || ("密级 " + key))
                    : "分类 " + key;
                textParts.push(label + "：" + count + "条");
            });
            $("#statistics").text("匹配统计：" + (textParts.join(" / ") || "无数据"));
            var max = Math.max.apply(null, Object.keys(totals).map(function (key) { return totals[key]; }).concat([1]));
            var chartTitle = dimension === "status" ? "档案状态统计" : dimension === "secretLevel" ? "档案密级统计" : "档案分类统计";
            var chartHtml = "<div class=\"panel panel-default\"><div class=\"panel-heading\">" + chartTitle + "</div><div class=\"panel-body\">";
            $.each(totals, function (key, count) {
                var label = dimension === "status" ? (statusNames[key] || key)
                    : dimension === "secretLevel" ? (secretNames[key] || ("密级 " + key))
                    : "分类 " + key;
                var width = Math.round(count * 100 / max);
                chartHtml += "<div class=\"form-group\"><label>" + escape(label) + "：" + count + " 条</label><div class=\"progress\"><div class=\"progress-bar\" role=\"progressbar\" style=\"width:" + width + "%;background-color:" + (statusColors[key] || "#337ab7") + "\">" + count + "</div></div></div>";
            });
            $("#statistics-chart").html(chartHtml + "</div></div>");
        });
    }

    function initDates() {
        //统一日历语言和日期格式
        $(".archive-date").datetimepicker({
            language: "zh-cn",
            format: "yyyy-mm-dd",
            minView: "month",
            autoclose: true,
            todayHighlight: true,
            clearBtn: true,
            forceParse: false
        });
        $("#archive-modal").on("shown.bs.modal", function () {
            $('#archive-editor [name="formingDate"]').datetimepicker("update");
        });
    }

    function initTable() {
        $.table.init({
            url: prefix + "/list",
            method: "post",
            formId: "archive-form",
            sortName: "createTime",
            sortOrder: "desc",
            pageSize: 20,
            columns: [
                { checkbox: true },
                { field: "archiveCode", title: "档号", sortable: true },
                { field: "title", title: "题名", sortable: true },
                { field: "formingDate", title: "形成日期", sortable: true },
                { field: "categoryName", title: "分类" },
                { field: "secretName", title: "密级", formatter: function (value) { return escape(value); } },
                { field: "retentionName", title: "保管期限" },
                { field: "archiveStatus", title: "状态", formatter: function (value) { return value === "DRAFT" ? "草稿" : value; } },
                { field: "createBy", title: "登记人" },
                { field: "createTime", title: "登记时间" },
                { title: "操作", align: "center", formatter: function (_, row) { return rowActions(row); } }
            ],
            onLoadSuccess: function (data) {
                $("#summary").text("当前页 " + (data.rows || []).length + " 条");
            }
        });
    }

    return {
        files: function (id) {
            //打开当前档案的附件页面
            $.modal.openTab("档案附件", prefix + "/files/" + id);
        },
        init: function () {
            initDates();
            initMetadata();
            initTable();
            loadCategories();
            loadTags();
            $("#archive-tags").on("change", function () { selectedTags = $(this).val() || []; });
            $("#metadata-batch-form").on("submit", function (event) {
                event.preventDefault(); if (!metadataBatch) return;
                var values = {};
                document.querySelectorAll("#metadata-batch-fields .metadata-batch-field").forEach(function (row) {
                    if (row.querySelector('[type="checkbox"]').checked) values[row.dataset.key] = row.querySelector('[data-value]').value;
                });
                if (!Object.keys(values).length) return $("#metadata-batch-feedback").text("请至少勾选一个字段");
                $("#metadata-batch-save").prop("disabled", true);
                postJson("/metadata/batch", Object.assign({}, metadataBatch, { values: values }), function (res) {
                    if (res.code !== 0) return $("#metadata-batch-feedback").text(res.msg || "整批保存失败");
                    $("#metadata-batch-modal").modal("hide"); metadataBatch = null; $.table.refresh(); $.modal.msgSuccess("扩展字段已整批保存");
                }, function (xhr) { $("#metadata-batch-feedback").text(xhr.responseJSON && xhr.responseJSON.msg || "请求失败，整批未保存"); }, function () { $("#metadata-batch-save").prop("disabled", false); });
            });
        },
        search: function () {
            $.table.search();
        },
        openMetadataBatch: function () {
            var rows = $("#bootstrap-table").bootstrapTable("getSelections");
            if (!rows.length || rows.length > 100 || rows.some(function (r) { return r.archiveStatus !== "DRAFT"; })) return $.modal.alertWarning("请选择1至100份草稿档案");
            if (rows.some(function (r) { return r.categoryId !== rows[0].categoryId; })) return $.modal.alertWarning("请选择同一分类的草稿");
            $.get(prefix + "/metadata/schema", {categoryId:rows[0].categoryId,archiveId:rows[0].archiveId}, function (res) {
                if (res.code !== 0) return $.modal.alertWarning(res.msg || "无法读取模板");
                if (!res.data.version || res.data.bindingRequired) return $.modal.alertWarning("请先逐份确认所选档案的模板");
                metadataBatch = {categoryId:rows[0].categoryId,records:rows.map(function(r){return {archiveId:r.archiveId,version:r.version};})};
                var host = document.getElementById("metadata-batch-fields");host.replaceChildren();
                res.data.fields.forEach(function(field){
                    var row=element("div",null,"form-group metadata-batch-field"),label=element("label"),check=element("input"),input=element("input",null,"form-control");
                    row.dataset.key=field.key;check.type="checkbox";input.type=field.type;input.dataset.value="true";input.disabled=true;
                    if(field.type==="number")input.step="any";if(field.type==="text")input.maxLength=1000;
                    check.onchange=function(){input.disabled=!check.checked;input.required=check.checked&&field.required;};
                    label.append(check,document.createTextNode(" "+field.label+(field.required?"（必填）":"")+(field.unique?"（唯一）":"")));row.append(label,input);host.append(row);
                });
                $("#metadata-batch-summary").text("已选择 "+rows.length+" 份草稿。不同版本须都包含所修改的字段。");$("#metadata-batch-feedback").text("");$("#metadata-batch-modal").modal("show");
            });
        },
        statistics: function () {
            loadStatistics();
        },
        openAdd: function () {
            $("#archive-editor")[0].reset();
            $('#archive-editor [name="archiveId"], #archive-editor [name="version"]').val("");
            $("#archive-code-preview").val("");
            resetMetadata();
            $("#archive-modal-title").text("新建档案草稿");
            $("#archive-modal").modal("show");
        },
        previewCode: function () {
            var categoryId = $('#archive-editor [name="categoryId"]').val();
            var formingDate = $('#archive-editor [name="formingDate"]').val();
            if (!categoryId) {
                $.modal.alertWarning("请先选择分类");
                $('#archive-editor [name="categoryId"]').focus();
                return;
            }
            if (!formingDate) {
                $.modal.alertWarning("请先填写形成日期");
                $('#archive-editor [name="formingDate"]').focus();
                return;
            }
            $.get(prefix + "/code-preview", { categoryId: categoryId, formingDate: formingDate }, function (res) {
                if (res.code === 0) $("#archive-code-preview").val(res.data);
                else $.modal.alertWarning(res.msg || "档号预览失败");
            }).fail(function (xhr) {
                var message = xhr.responseJSON && xhr.responseJSON.msg;
                $.modal.alertWarning(message || "档号预览请求失败");
            });
        },
        save: function () {
            if (metadata.loading || metadata.failed || metadata.saving || !metadata.schema) return;
            var form = $("#archive-editor")[0];
            if (!form.reportValidity()) return;
            var data = editorValues();
            var activeRequest = metadata.request;
            $.modal.confirm(data.archiveId ? "确认保存对该草稿的修改？" : "确认保存这份档案草稿？", function () {
                if (metadata.saving || activeRequest !== metadata.request) return;
                metadata.saving = true;
                updateSaveState();
                postJson(data.archiveId ? "/edit" : "/add", data, function (res) {
                    showMetadataErrors(res);
                    showResult(res, function () {
                        $("#archive-modal").modal("hide");
                        $.table.refresh();
                        loadStatistics();
                    });
                }, function (xhr) {
                    var response = xhr.responseJSON || {};
                    showMetadataErrors(response);
                    $.modal.alertWarning(response.msg || "保存请求失败，请重试");
                }, function () {
                    metadata.saving = false;
                    updateSaveState();
                });
            });
        },
        edit: function (id) {
            //编辑档案草稿
            $.get(prefix + "/edit/" + id, function (res) {
                if (res.code !== 0) return $.modal.alertWarning(res.msg || "无法读取档案");
                $("#archive-editor")[0].reset();
                $.each(res.data, function (key, value) {
                    var input = $('#archive-editor [name="' + key + '"]');
                    if (input.length && value != null) input.val(value);
                });
                resetMetadata(res.data);
                loadMetadata(metadata.values);
                $("#archive-code-preview").val(res.data.archiveCode || "");
                $("#archive-modal-title").text("修改档案草稿");
                $("#archive-modal").modal("show");
            });
        },
        detail: function (id) {
            $.get(prefix + "/detail/" + id, function (res) {
                if (res.code !== 0) return $.modal.alertWarning(res.msg || "无法读取档案");
                var item = res.data;
                var fields = ["archiveCode", "title", "formingDate", "categoryName", "secretName", "retentionName", "summary", "archiveStatus"];
                var labels = ["档号", "题名", "形成日期", "分类", "密级", "保管期限", "摘要", "状态"];
                var lines = fields.map(function (field, index) { return labels[index] + "：" + (item[field] == null ? "" : item[field]); });
                $("#archive-detail").text(lines.join("\n"));
                displayMetadataDetail(item);
                var auditHtml = "";
                $.each(item.auditEvents || [], function (_, event) {
                    auditHtml += "<tr><td>" + escape(event.eventType) + "</td><td>" + escape(event.actorName) + "</td><td>" + escape(String(event.eventTime || "").replace("T", " ")) + "</td><td>" + escape(event.detail) + "</td></tr>";
                });
                $("#audit-events").html(auditHtml || '<tr><td colspan="4">暂无记录</td></tr>');
                $("#detail-modal").modal("show");
            });
        },
        submit: function (id, version) {
            $.modal.confirm("确认提交该档案？提交后将不能再按草稿修改或撤销。", function () {
                $.ajax({ url: prefix + "/submit", type: "POST", data: { archiveId: id, version: version }, success: function (res) {
                    showResult(res, function () { $.table.refresh(); loadStatistics(); });
                }});
            });
        },
        remove: function (id, version, submitted) {
            var message = submitted ? "确认删除已提交档案？这一操作会被记录" : "确认撤销该档案草稿？";
            $.modal.confirm(message, function () {
                $.ajax({ url: prefix + "/remove", type: "POST", data: { archiveId: id, version: version }, success: function (res) {
                    showResult(res, function () { $.table.refresh(); loadStatistics(); });
                }});
            });
        },
        openBatch: function () {
            var drafts = $("#bootstrap-table").bootstrapTable("getSelections").filter(function (row) { return row.archiveStatus === "DRAFT"; });
            if (!drafts.length) return $.modal.alertWarning("请选择草稿档案");
            $("#batch-secret").val("");
            $("#batch-retention").val("");
            $("#batch-modal").modal("show");
        },
        saveBatch: function () {
            var selected = $("#bootstrap-table").bootstrapTable("getSelections").filter(function (row) { return row.archiveStatus === "DRAFT"; });
            var updates = selected.map(function (row) { return { archiveId: row.archiveId, version: row.version }; });
            var secret = $("#batch-secret").val();
            var retention = $("#batch-retention").val();
            if (!updates.length) return $.modal.alertWarning("请选择草稿档案");
            if (secret === "" && retention === "") return $.modal.alertWarning("请至少填写一个批量修改项");
            postJson("/batch-edit", { updates: updates, secretLevel: secret === "" ? null : Number(secret), retentionCode: retention === "" ? null : retention }, function (res) {
                showResult(res, function () {
                    $("#batch-modal").modal("hide");
                    $.table.refresh();
                    loadStatistics();
                });
            });
        },
        openImport: function () {
            importRows = [];
            $("#import-file").val("");
            $("#import-rows").empty();
            $("#import-confirm").prop("disabled", true);
            $("#import-modal").modal("show");
        },
        previewImport: function () {
            var file = $("#import-file")[0].files[0];
            if (!file) return $.modal.alertWarning("请选择Excel文件");
            var data = new FormData();
            data.append("file", file);
            $.ajax({ url: prefix + "/import/preview", type: "POST", data: data, processData: false, contentType: false, success: function (res) {
                if (res.code !== 0) return $.modal.alertWarning(res.msg || "文件校验失败");
                importRows = res.data || [];
                var html = "";
                var valid = importRows.length > 0;
                $.each(importRows, function (_, line) {
                    var record = line.record || {};
                    var error = line.error || "";
                    if (error) valid = false;
                    html += "<tr><td>" + line.row + "</td><td>" + escape(record.title) + "</td><td>" + escape(record.categoryCode) + "</td><td class='" + (error ? "text-danger" : "text-success") + "'>" + escape(error || "通过") + "</td></tr>";
                });
                $("#import-rows").html(html);
                $("#import-confirm").prop("disabled", !valid);
            }});
        },
        confirmImport: function () {
            var records = importRows.map(function (line) { return line.record; });
            postJson("/import/confirm", records, function (res) {
                showResult(res, function () {
                    $("#import-modal").modal("hide");
                    $.table.refresh();
                    loadStatistics();
                    $.modal.msgSuccess(res.msg);
                });
            });
        },
        export: function () {
            window.location.href = prefix + "/export?" + $.param($.common.formToJSON("archive-form"));
        },
        printPreview: function () {
            window.print();
        }
    };
}());

$(function () {
    archive.init();
});
