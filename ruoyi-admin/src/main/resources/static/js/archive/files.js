var archiveFiles = (function () {
    var prefix = ctx + "records/files/" + archiveFileOptions.archiveId;
    var uploading = false;
    var versionUploading = false;
    function escape(value) {
        return $("<div>").text(value == null ? "" : value).html();
    }
    function sizeText(bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return (bytes / 1024).toFixed(1) + " KB";
        return (bytes / 1024 / 1024).toFixed(1) + " MB";
    }
    function requestError(xhr) {
        $.modal.alertWarning((xhr.responseJSON && xhr.responseJSON.msg) || "请求失败，请稍后重试");
    }
    function button(label, action, fileId) {
        return '<button type="button" class="btn btn-default btn-xs" data-action="' + action
            + '" data-file-id="' + fileId + '">' + label + '</button> ';
    }
    function refresh() {
        return $.get(prefix + "/list", function (res) {
            if (res.code !== 0) return $.modal.alertWarning(res.msg || "附件查询失败");
            var html = (res.data || []).map(function (file) {
                var id = file.fileId, version = file.currentVersionNo;
                var actions = button("版本", "versions", id);
                if (version) {
                    if (archiveFileOptions.canPreview) actions += button("预览", "preview", id);
                    if (archiveFileOptions.canDownload) actions += button("下载", "download", id);
                    if (archiveFileOptions.canPrint) actions += button("打印", "print", id);
                    if (archiveFileOptions.canUpload) actions += button("新增版本", "addVersion", id);
                }
                if (archiveFileOptions.canDeleteFiles) actions += button("撤销", "revoke", id);
                return '<tr data-version="' + (version || 0) + '"><td>' + escape(file.displayName)
                    + '</td><td>' + escape(file.relativePath) + '</td><td>' + escape(file.fileType)
                    + '</td><td>' + sizeText(file.fileSize) + '</td><td>' + (version ? 'V' + version : '待迁移')
                    + '</td><td>' + ocrCell(file)
                    + '</td><td>' + escape(file.createBy) + '</td><td>' + escape(file.createTime)
                    + '</td><td>' + actions + '</td></tr>';
            }).join("");
            $("#attachment-rows").html(html || '<tr><td colspan="9" class="text-center">暂无附件</td></tr>');
        }).fail(requestError);
    }

    function ocrCell(file) {
        //识读入口：PDF 才显示，点击进入探伤/涂装复核页
        if (file.fileType !== "pdf" || !archiveFileOptions.canOcrRead) return '<span class="text-muted">—</span>';
        var pages = file.structPages || 0;
        var badge = pages > 0
            ? '<span class="label label-success">已识读 ' + pages + ' 页</span>'
            : '<span class="label label-default">未识读</span>';
        var link = '<a class="btn btn-success btn-xs" target="_blank" href="' + ctx + "records/struct/"
            + archiveFileOptions.archiveId + "/" + file.fileId + '"><i class="fa fa-table"></i> 识读结果</a>';
        return badge + " " + link;
    }

    //刷新附件列表
    function changed() { refresh(); }
    //按顺序上传附件
    function uploadQueue(selectedFiles) {
        var queue = Array.from(selectedFiles);
        if (!queue.length || uploading) return;
        uploading = true;
        $("#upload-panel button").prop("disabled", true);
        $("#upload-queue").show();
        $("#upload-rows").html(queue.map(function (file, index) {
            return '<tr id="upload-row-' + index + '"><td>' + escape(file.webkitRelativePath || file.name)
                + '</td><td>' + sizeText(file.size) + '</td><td class="upload-progress">0%</td><td class="upload-result">等待上传</td></tr>';
        }).join(""));
        var success = 0, failed = 0;
        function next(index) {
            $("#upload-summary").text("共 " + queue.length + " 个，成功 " + success + " 个，失败 " + failed + " 个");
            if (index === queue.length) {
                uploading = false;
                $("#upload-panel button").prop("disabled", false);
                changed();
                return;
            }
            var file = queue[index], row = $("#upload-row-" + index);
            if (!file.size || file.size > archiveFileOptions.maxFileSize) {
                row.find(".upload-result").addClass("text-danger").text(!file.size ? "空文件" : "超过单文件大小限制");
                failed++;
                // 异步继续，避免大量无效文件造成递归栈过深。
                setTimeout(function () { next(index + 1); }, 0);
                return;
            }
            var data = new FormData();
            data.append("file", file, file.name);
            data.append("relativePath", file.webkitRelativePath || file.name);
            row.find(".upload-result").text("正在上传");
            $.ajax({url: prefix + "/upload", type: "POST", data: data, processData: false, contentType: false,
                xhr: function () {
                    var xhr = $.ajaxSettings.xhr();
                    xhr.upload.addEventListener("progress", function (event) {
                        if (event.lengthComputable) row.find(".upload-progress").text(Math.round(event.loaded * 100 / event.total) + "%");
                    });
                    return xhr;
                }, success: function (res) {
                    if (res.code === 0) {
                        success++; row.find(".upload-progress").text("100%");
                        row.find(".upload-result").addClass("text-success").text("上传成功");
                    } else {
                        failed++; row.find(".upload-result").addClass("text-danger").text(res.msg || "上传失败");
                    }
                }, error: function (xhr) {
                    failed++; row.find(".upload-result").addClass("text-danger").text((xhr.responseJSON && xhr.responseJSON.msg) || "上传请求失败");
                }, complete: function () { next(index + 1); }
            });
        }
        next(0);
    }
    function addVersion(fileId) {
        if (versionUploading) return $.modal.alertWarning("请等待当前版本上传完成");
        var input = $('<input type="file">');
        input.on("change", function () {
            var file = this.files[0];
            if (!file) return;
            if (!file.size || file.size > archiveFileOptions.maxFileSize) return $.modal.alertWarning("文件为空或超过大小限制");
            var data = new FormData(); data.append("file", file, file.name);
            versionUploading = true;
            $.ajax({url: prefix + "/file/" + fileId + "/versions", type: "POST", data: data,
                processData: false, contentType: false,
                success: function (res) { if (res.code === 0) changed(); else $.modal.alertWarning(res.msg); },
                error: requestError, complete: function () { versionUploading = false; }
            });
        });
        input[0].click();
    }
    function revoke(fileId) {
        var reason = window.prompt("请输入撤销原因（可留空）");
        if (reason === null) return;
        $.modal.confirm("撤销后该附件将不再用于预览、下载和打印，确认继续？", function () {
            $.post(prefix + "/file/" + fileId + "/revoke", {reason: reason}, function (res) {
                if (res.code === 0) changed(); else $.modal.alertWarning(res.msg);
            }).fail(requestError);
        });
    }
    return {
        init: function () {
            var folderInput = document.getElementById("folder-files");
            if (folderInput) folderInput.setAttribute("webkitdirectory", "");
            $("#file-size-limit").text(sizeText(archiveFileOptions.maxFileSize));
            $("#single-file, #multiple-files, #folder-files").on("change", function () { uploadQueue(this.files); this.value = ""; });
            $("#attachment-rows").on("click", "button[data-action]", function () {
                var id = $(this).data("file-id"), action = $(this).data("action");
                var version = $(this).closest("tr").data("version");
                if (action === "versions") window.open(prefix + "/file/" + id + "/versions/page", "_blank", "noopener");
                else if (action === "addVersion") addVersion(id);
                else if (action === "revoke") revoke(id);
                else if (["preview", "download", "print"].indexOf(action) >= 0) {
                    window.open(prefix + "/file/" + id + "/version/" + version + "/" + action, "_blank", "noopener");
                }
            });
            $(window).on("focus", changed);
            refresh();
        },
        pick: function (inputId) { if (!uploading) document.getElementById(inputId).click(); },
        refresh: changed
    };
})();
$(archiveFiles.init);
