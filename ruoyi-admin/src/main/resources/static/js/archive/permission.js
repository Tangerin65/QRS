(function ($) {
    'use strict';

    var base = window.permissionApi.base;
    var options = {};
    var userId = window.permissionApi.userId;
    var personal = userId != null;
    var personalUser = {};
    var readOnly = window.permissionApi.readOnly;
    function label(kind, id) {
        var item = (options[kind] || []).filter(function (v) { return String(v.id) === String(id); })[0];
        return item ? item.label + ' (' + id + ')' : String(id);
    }
    var actions = [
        ['TITLE', '只看标题'], ['VIEW', '查看详情'], ['PREVIEW', '在线预览'],
        ['DOWNLOAD', '下载'], ['PRINT', '打印'], ['EXPORT', '导出'],
        ['CREATE', '新建'], ['EDIT', '编辑'], ['SUBMIT', '提交'],
        ['CANCEL', '撤销草稿'], ['REVIEW', '审查'], ['ARCHIVE', '归档'],
        ['RETURN', '退回补正'], ['OCR_READ', '查看OCR'], ['OCR_SUBMIT', '提交OCR'],
        ['OCR_CORRECT', '校正OCR'], ['OCR_EXPORT', '导出OCR']
    ];

    function token() {
        return $('#csrfToken').val();
    }

    function request(url, method, data, contentType) {
        return $.ajax({
            url: base + url,
            type: method || 'GET',
            data: data,
            contentType: contentType,
            headers: {'X-CSRF-Token': token()}
        }).then(function (res) {
            if (res && res.code !== undefined && res.code !== 0 && res.code !== 200) {
                return $.Deferred().reject({responseJSON: res}).promise();
            }
            return res;
        });
    }

    function esc(value) {
        return $('<span>').text(value == null ? '' : String(value)).html().replace(/"/g, '&quot;').replace(/'/g, '&#39;');
    }

    function notifyError(xhr) {
        var msg = xhr.responseJSON && xhr.responseJSON.msg;
        layer.alert(esc(msg || '请求失败'), {icon:2, title:'系统提示'});
    }

    function renderActions(selected) {
        $('#actionChecks').empty();
        actions.forEach(function (item) {
            var checked = selected && selected.indexOf(item[0]) >= 0 ? ' checked' : '';
            $('#actionChecks').append('<label class="col-sm-3 checkbox-inline"><input type="checkbox" value="' + item[0] + '"' + checked + '> ' + item[1] + '</label>');
        });
    }

    function loadOptions() {
        request('/options').done(function (res) {
            options = res.data;
            var levels = options.secretLevels || {};
            ["users", "roles", "groups"].forEach(function (kind) {
                $("#" + kind + "Options").html((options[kind] || []).map(function (v) {
                    return '<option value="' + esc(v.id) + '">' + esc(v.label) + '</option>';
                }).join(""));
            });
            $('#grantForm select[data-kind]').each(function () {
                var picker = $(this), kind = picker.data('kind');
                picker.find('option:not(:first)').remove();
                (options[kind] || []).forEach(function (v) {
                    picker.append('<option value="' + esc(v.id) + '">' + esc(v.label) + ' (' + esc(v.id) + ')</option>');
                });
            });
            $('#secretLevels,#clearanceLevels').empty();
            Object.keys(levels).forEach(function (key) {
                var option = '<option value="' + esc(key) + '">' + esc(levels[key]) + '</option>';
                $('#secretLevels,#clearanceLevels').append(option);
            });
            loadGrants();
        }).fail(notifyError);
    }

    function loadGrants() {
        if (!personal) { $('#grantTable').bootstrapTable('refresh', {pageNumber: 1}); return; }
        request('/users/' + userId + '/overview').done(function(res) {
            personalUser = res.data.user;
            $('#permissionUser').text((personalUser.user_name || personalUser.login_name) + '（' + personalUser.login_name + '）');
            var level = personalUser.arc_secret_level;
            $('#permissionClearance').text('个人最高密级：' + ((options.secretLevels || {})[level] || '尚未核定'));
            var inherited = $('#grantSource').val() === 'INHERITED';
            var status = $('#grantSearch [name=status]').val();
            var rows = res.data.rows.filter(function(g) {
                return (inherited ? g.subjectType !== 'USER' : g.subjectType === 'USER') && (!status || g.status === status);
            });
            $('#grantTable').bootstrapTable('load', rows);
            $('#newGrant').toggle(!inherited);
        }).fail(notifyError);
    }

    function initTables() {
        $.table.init({
            id: 'grantTable', toolbar: 'grantToolbar', formId: 'grantSearch',
            url: personal ? undefined : base + '/grants', sidePagination: personal ? 'client' : 'server', method: 'get', sortName: 'id', sortOrder: 'desc',
            queryParams: function (p) {
                return {pageNum:p.offset / p.limit + 1, pageSize:p.limit, sort:p.sort, order:p.order,
                    keyword:$('#grantSearch [name=keyword]').val(), status:$('#grantSearch [name=status]').val()};
            },
            responseHandler: function (res) {
                if (Array.isArray(res)) return res;
                if (res.data) { res.rows = res.data.rows; res.total = res.data.total; }
                return res;
            },
            columns: [
                {field:'id', title:'授权编号', sortable:true},
                {field:'subjectType', title:'对象类型', sortable:true, formatter:function(v) { return {USER:'用户',ROLE:'角色',GROUP:'用户组'}[v] || esc(v); }},
                {field:'subjectId', title:'授权对象', sortable:true, formatter:function(v,r) { return esc(label({USER:'users',ROLE:'roles',GROUP:'groups'}[r.subjectType],v)); }},
                {title:'范围', formatter:function(v,r) { return (r.deptMode === 'ALL' ? '全部部门' : '指定部门') + ' / ' + (r.categoryMode === 'ALL' ? '全部分类' : '指定分类'); }},
                {field:'secret', title:'最高密级', sortable:true, formatter:function(v,r) { return esc((options.secretLevels || {})[r.maxSecret] || r.maxSecret); }},
                {field:'actions', title:'允许动作', formatter:function(v) { return esc((v || []).map(function(a) { var found = actions.filter(function(x) { return x[0] === a; })[0]; return found ? found[1] : a; }).join('、')); }},
                {field:'status', title:'状态', sortable:true, formatter:function(v) { return '<span class="badge badge-' + (v === '0' ? 'primary' : 'warning') + '">' + ({'0':'启用','1':'停用','2':'已撤销'}[v] || esc(v)) + '</span>'; }},
                {title:'有效期', formatter:function(v,r) {
                    var now = Date.now(), start = r.start && Date.parse(r.start.replace(' ', 'T')), end = r.end && Date.parse(r.end.replace(' ', 'T'));
                    var state = r.status !== '0' ? '' : start > now ? '（尚未开始）' : end && end < now ? '（已过期）' : '（有效期内）';
                    return esc(r.start || '不限') + ' 至 ' + esc(r.end || '不限') + state;
                }},
                {title:'操作', formatter:function(v,r) { return '<a class="btn btn-success btn-xs edit-grant" data-id="' + r.id + '"><i class="fa fa-edit"></i> ' + (readOnly || (personal && r.subjectType !== 'USER') || r.status === '2' ? '详情' : '修改') + '</a> ' + (!readOnly && (!personal || r.subjectType === 'USER') && r.status !== '2' ? '<a class="btn btn-warning btn-xs revoke-grant" data-id="' + r.id + '"><i class="fa fa-ban"></i> 撤销</a>' : ''); }}
            ]
        });
        if (personal) return;
        $.table.init({
            id:'groupTable', toolbar:'groupToolbar', formId:'groupSearch', sidePagination:'client',
            url:base + '/groups', method:'get', queryParams:function() { return {keyword:$('#groupSearch [name=keyword]').val()}; },
            responseHandler:function(res) { res.rows = res.data || []; },
            columns:[
                {field:'code',title:'编码',escape:true}, {field:'name',title:'名称',escape:true},
                {field:'users',title:'成员数',formatter:function(v) { return (v || []).length; }},
                {field:'status',title:'状态',formatter:function(v) { return v === '0' ? '启用' : '停用'; }},
                {field:'sort',title:'排序',sortable:true}, {field:'remark',title:'备注',escape:true},
                {title:'操作',formatter:function(v,g) { return '<a class="btn btn-success btn-xs edit-group" data-json="' + esc(JSON.stringify(g)) + '"><i class="fa fa-edit"></i> ' + (readOnly ? '详情' : '修改') + '</a> ' + (!readOnly && g.status === '0' ? '<a class="btn btn-warning btn-xs stop-group" data-id="' + g.id + '">停用</a>' : ''); }}
            ]
        });
    }

    function fillRange(name, mode, nodes) {
        var field = $('#grantForm [name=' + name + ']');
        field.find('option[data-existing]').remove();
        field.removeData('existing');
        if (mode === 'ALL') { field.val('ALL'); return; }
        nodes = nodes || [];
        var id = nodes.length === 1 && !nodes[0].children ? String(nodes[0].id) : null;
        if (id && field.find('option').filter(function () { return this.value === id; }).length) {
            field.val(id);
        } else {
            var kind = field.data('kind');
            var text = nodes.map(function (n) { return label(kind, n.id) + (n.children ? '（含下级）' : ''); }).join('、');
            field.append($('<option>').val('EXISTING').attr('data-existing', 'true').text('原范围：' + text));
            field.data('existing', nodes).val('EXISTING');
        }
    }

    function selectedRange(name) {
        var field = $('#grantForm [name=' + name + ']'), value = field.val();
        if (value === 'ALL') return {mode:'ALL', nodes:[]};
        if (value === 'EXISTING') return {mode:'SELECT', nodes:field.data('existing')};
        return {mode:'SELECT', nodes:[{id:Number(value), children:false}]};
    }

    function fillGrant(g) {
        var f = $('#grantForm')[0];
        $(f).find(':input').prop('disabled', false);
        f.reset();
        $(f).find('[name=status] option[value="2"]').remove();
        renderActions(g.actions || []);
        Object.keys(g).forEach(function (key) {
            var field = f.elements.namedItem(key);
            if (!field) return;
            if (key === 'start' || key === 'end') field.value = (g[key] || '').replace(' ', 'T');
            else if (field.type === 'checkbox') field.checked = !!g[key];
            else field.value = g[key] == null ? '' : g[key];
        });
        fillRange('deptRange', g.deptMode, g.depts);
        fillRange('categoryRange', g.categoryMode, g.categories);
        $('#grantForm [name=subjectType]').trigger('change');
        if (g.status === '2') $(f).find('[name=status]').append('<option value="2">已撤销</option>').val('2');
        var locked = readOnly || g.status === '2' || (personal && g.subjectType !== 'USER');
        $(f).find('input,select,textarea').prop('disabled', locked);
        $(f).find('[type=submit]').toggle(!locked);
        if (personal) $(f).find('[name=subjectType],[name=subjectId]').prop('disabled', true);
        $('#grantModal').modal('show');
    }

    function grantPayload() {
        var f = $('#grantForm');
        var actionsSelected = $('#actionChecks input:checked').map(function () { return this.value; }).get();
        var dept = selectedRange('deptRange'), category = selectedRange('categoryRange');
        return {
            id: Number(f.find('[name=id]').val()) || null,
            subjectType: personal ? 'USER' : f.find('[name=subjectType]').val(),
            subjectId: personal ? Number(userId) : Number(f.find('[name=subjectId]').val()),
            status: f.find('[name=status]').val(),
            deptMode: dept.mode, depts: dept.nodes,
            categoryMode: category.mode, categories: category.nodes,
            maxSecret: Number(f.find('[name=maxSecret]').val()), actions: actionsSelected,
            titleOnly: f.find('[name=titleOnly]').prop('checked'),
            noDownload: f.find('[name=noDownload]').prop('checked'),
            noPrint: f.find('[name=noPrint]').prop('checked'),
            start: f.find('[name=start]').val() || null,
            end: f.find('[name=end]').val() || null,
            reason: ''
        };
    }

    function loadGroups() {
        $('#groupTable').bootstrapTable('refresh');
    }

    function loadStats() {
        request('/stats').done(function (res) {
            var data = res.data || {};
            var html = '<table class="table table-condensed"><tbody>';
            Object.keys(data).forEach(function (key) {
                var names = {grants:'授权状态',subjects:'授权对象',expired:'已过期',effective:'有效授权',groups:'用户组状态'};
                var value = data[key];
                if (Array.isArray(value)) value = value.map(function (row) {
                    return ({'0':'启用','1':'停用','2':'已撤销',USER:'用户',ROLE:'角色',GROUP:'用户组'}[row.status || row.subject_type] || row.status || row.subject_type) + '：' + row.total;
                }).join('；');
                html += '<tr><th>' + esc(names[key] || key) + '</th><td>' + esc(value) + '</td></tr>';
            });
            $('#statsContent').html(html + '</tbody></table>');
        }).fail(notifyError);
    }

    $(function () {
        renderActions([]);
        initTables();
        loadOptions();
        $('a[data-toggle="tab"]').on('shown.bs.tab', function (e) {
            var target = $(e.target).attr('href');
            if (target === '#groups') loadGroups();
            if (target === '#stats') loadStats();
            $(target).find('table').bootstrapTable('resetView');
        });
        $('#grantSearch').on('submit', function(e) { e.preventDefault(); loadGrants(); });
        $('#searchGrants').on('click', loadGrants);
        $('#grantSource').on('change', loadGrants);
        $('#resetGrants').on('click', function() { $('#grantSearch')[0].reset(); loadGrants(); });
        $('#groupSearch').on('submit', function(e) { e.preventDefault(); loadGroups(); });
        $('#searchGroups').on('click', loadGroups);
        $('#resetGroups').on('click', function() { $('#groupSearch')[0].reset(); loadGroups(); });
        $('#csvTemplate').attr('href', base + '/template');
        $('#newGrant').on('click', function () { fillGrant({subjectType:'USER', subjectId:personal ? userId : '', status:'0', deptMode:'ALL', categoryMode:'ALL', maxSecret:$('#secretLevels option:first').val(), actions:[]}); });
        $('#newGroup').on('click', function () { $('#groupForm :input').prop('disabled', false); $('#groupForm [type=submit]').show(); $('#groupForm')[0].reset(); $('#groupForm [name=id]').val(''); $('#groupModal').modal('show'); });
        $('#grantTable').on('click', '.edit-grant', function () {
            request('/grants/' + $(this).data('id')).done(function (res) { fillGrant(res.data); }).fail(notifyError);
        });
        $('#grantTable').on('click', '.revoke-grant', function () {
            var id = $(this).data('id');
            layer.prompt({title:'撤销后不能恢复，请填写撤销原因', formType:2}, function(reason, index) {
                if (!reason.trim()) return;
                request('/grants/' + id + '/revoke', 'POST', {reason:reason}).done(function() { layer.close(index); loadGrants(); }).fail(notifyError);
            });
        });
        $('#grantForm').on('submit', function (e) {
            e.preventDefault();
            request('/grants', 'POST', JSON.stringify(grantPayload()), 'application/json').done(function () {
                $('#grantModal').modal('hide'); loadGrants();
            }).fail(notifyError);
        });
        $('#groupTable').on('click', '.edit-group', function () {
            var g = JSON.parse($(this).attr('data-json'));
            var f = $('#groupForm');
            f.find('[name=id]').val(g.id);
            f.find('[name=code]').val(g.code); f.find('[name=name]').val(g.name);
            f.find('[name=status]').val(g.status); f.find('[name=users]').val((g.users || []).join(','));
            f.find('[name=sort]').val(g.sort);
            f.find('input,select,textarea').prop('disabled', readOnly); f.find('[type=submit]').toggle(!readOnly);
            f.find('[name=remark]').val(g.remark || ''); $('#groupModal').modal('show');
        });
        $('#groupForm').on('submit', function (e) {
            e.preventDefault();
            var f = $('#groupForm');
            var payload = {id:Number(f.find('[name=id]').val()) || null,
                code:f.find('[name=code]').val(), name:f.find('[name=name]').val(), status:f.find('[name=status]').val(),
                sort:Number(f.find('[name=sort]').val()), users:f.find('[name=users]').val().split(',').map(Number).filter(Boolean), remark:f.find('[name=remark]').val()};
            request('/groups', 'POST', JSON.stringify(payload), 'application/json').done(function () {
                $('#groupModal').modal('hide'); loadGroups(); loadOptions();
            }).fail(notifyError);
        });
        $('#groupTable').on('click', '.stop-group', function () {
            request('/groups/' + $(this).data('id') + '/stop', 'POST').done(loadGroups).fail(notifyError);
        });
        $('#exportGrant').on('click', function () {
            window.location.href = base + '/export?' + $('#grantSearch').serialize();
        });
        $('#importGrant').on('click', function () { $('#importModal').modal('show'); });
        $('#importForm').on('submit', function (e) {
            e.preventDefault();
            var data = new FormData(this);
            $.ajax({url:base + '/import', type:'POST', data:data, processData:false, contentType:false,
                headers:{'X-CSRF-Token':token()}}).done(function (res) {
                    if (res.code !== 0 && res.code !== 200) { notifyError({responseJSON:res}); return; }
                    $('#importModal').modal('hide'); loadGrants();
                }).fail(notifyError);
        });
        $('#printGrant').on('click', function () { window.open(base + '/print?' + $('#grantSearch').serialize(), '_blank'); });
        $('#clearanceEdit').on('click', function () {
            $('#clearanceForm [name=userId]').val(userId).prop('readonly', true);
            $('#clearanceLevels').val(personalUser.arc_secret_level);
            $('#clearanceModal').modal('show');
        });
        $('#clearanceForm').on('submit', function (e) {
            e.preventDefault();
            request('/users/' + $(this).find('[name=userId]').val() + '/secret', 'POST', {level:$(this).find('[name=level]').val()})
                .done(function () { $('#clearanceModal').modal('hide'); loadGrants(); }).fail(notifyError);
        });
        $('#grantForm [name=subjectType]').on('change', function () {
            $('#grantForm [name=subjectId]').attr('list', {USER:'usersOptions',ROLE:'rolesOptions',GROUP:'groupsOptions'}[this.value]);
        });
    });
})(jQuery);
