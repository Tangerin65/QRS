//初始化用户组管理页面
(function ($) {
    'use strict';
    var base = window.groupApi.base;
    var readOnly = window.groupApi.readOnly;
    var groups = [];
    var grants = [];
    var users = [];
    var selected;
    var editingGroup;
    var editingGrant;
    var modal;

    //转义页面文本
    function esc(value) {
        return $('<span>').text(value == null ? '' : value).html();
    }

    //发送请求并显示服务端错误
    function request(path, data) {
        return $.ajax({url: base + path, type: data === undefined ? 'GET' : 'POST',
            contentType: 'application/json', data: data === undefined ? undefined : JSON.stringify(data),
            headers: {'X-CSRF-Token': $('#csrfToken').val()}}).then(function (response) {
                if (response.code !== 0 && response.code !== 200) return $.Deferred().reject({responseJSON: response}).promise();
                return response;
            }).fail(function (xhr) { layer.alert(esc(xhr.responseJSON ? xhr.responseJSON.msg : '请求失败')); });
    }

    //生成部门和密级选择项
    function optionHtml(rows, key, label) {
        var html = '';
        //生成单个选项
        rows.forEach(function (row) {
            html += '<option value="' + row[key] + '">' + esc(row[label]) + '</option>';
        });
        return html;
    }

    //加载页面需要的选择项
    function receiveOptions(response) {
        var options = response.data;
        var depts = '<option value="">请选择部门</option>' + optionHtml(options.depts, 'dept_id', 'dept_name');
        $('#userDept, #groupForm [name=deptId]').html(depts);
        $('#grantForm [name=maxSecret]').html(optionHtml(options.levels, 'dict_value', 'dict_label'));
        $('#grantCategories').html(checkHtml(options.categories, 'category_id', 'category_name'));
        $('#grantActions').html(checkHtml(options.actions, 'code', 'name'));
        loadGroups();
    }

    //生成授权范围和操作复选框
    function checkHtml(rows, key, label) {
        var html = '';
        //生成一个复选项
        rows.forEach(function (row) {
            html += '<label><input type="checkbox" value="' + esc(row[key]) + '"> ' + esc(row[label]) + '</label>';
        });
        return html;
    }

    //查询用户组
    function loadGroups() {
        var query = '?name=' + encodeURIComponent($('#groupSearch').val());
        query += '&type=' + encodeURIComponent($('#filterType').val()) + '&status=' + encodeURIComponent($('#filterStatus').val());
        request('/list' + query).done(receiveGroups);
    }

    //刷新组列表并保留当前选择
    function receiveGroups(response) {
        groups = response.data;
        var html = '';
        var current = selected ? selected.group_id : null;
        groups.forEach(function (group) {
            html += '<tr class="group-row" data-id="' + group.group_id + '"><td>' + esc(group.group_name)
                + '<br><small>' + esc(group.group_code) + '</small></td><td>' + (group.group_type === 'DEPT' ? '部门组' : '团队组')
                + '</td><td>' + group.member_count + '</td><td>' + (group.status === '0' ? '启用' : '停用') + '</td></tr>';
        });
        $('#groupRows').html(html);
        $('#groupEmpty').text(groups.length ? '' : '暂无用户组');
        selected = groups.find(function (group) { return group.group_id === current; }) || groups[0];
        $('#groupDetail').prop('hidden', !selected);
        if (selected) showGroup();
        else $('#groupTitle').text('请选择用户组');
    }

    //切换选中的组
    function selectGroup() {
        var id = Number($(this).attr('data-id'));
        selected = groups.find(function (group) { return Number(group.group_id) === id; });
        showGroup();
    }

    //显示组信息并加载成员、授权和历史
    function showGroup() {
        $('#groupTitle').text(selected.group_name);
        $('#groupRows tr').removeClass('active').filter('[data-id="' + selected.group_id + '"]').addClass('active');
        $('#groupInfo').html('<p>编码：' + esc(selected.group_code) + '</p><p>关联部门：' + esc(selected.dept_name || '无')
            + '</p><p>状态：' + (selected.status === '0' ? '启用' : '停用') + '</p><p>说明：' + esc(selected.remark) + '</p>');
        $('#toggleGroup').text(selected.status === '0' ? '停用' : '启用');
        loadUsers();
        loadGrants();
    }

    //打开可复用的编辑弹窗
    function openEditor(id, title) {
        $(id).show();
        modal = layer.open({type: 1, title: title, area: ['650px', '85%'], content: $(id), end: closeEditor});
    }

    //关闭后隐藏表单容器
    function closeEditor() {
        $('#groupEditor, #grantEditor').hide().prop('hidden', true);
    }

    //打开新建组表单
    function newGroup() {
        editGroup(null);
    }

    //打开当前组编辑表单
    function editSelectedGroup() {
        editGroup(selected);
    }

    //填充组编辑表单
    function editGroup(group) {
        editingGroup = group;
        var form = $('#groupForm')[0];
        form.reset();
        if (group) {
            form.elements.name.value = group.group_name;
            form.elements.code.value = group.group_code;
            form.elements.type.value = group.group_type;
            form.elements.deptId.value = group.dept_id || '';
            form.elements.includeChildren.checked = Boolean(Number(group.include_children));
            form.elements.status.value = group.status;
            form.elements.remark.value = group.remark;
        }
        toggleDepartment();
        openEditor('#groupEditor', group ? '编辑用户组' : '新建用户组');
    }

    //部门组要求选择关联部门
    function toggleDepartment() {
        var form = $('#groupForm')[0];
        form.elements.deptId.required = form.elements.type.value === 'DEPT';
        form.elements.deptId.disabled = form.elements.type.value !== 'DEPT';
    }

    //提交组信息
    function saveGroup(event) {
        event.preventDefault();
        var form = this.elements;
        request('', {id: editingGroup ? editingGroup.group_id : null, name: form.name.value, code: form.code.value,
            type: form.type.value, deptId: form.deptId.value ? Number(form.deptId.value) : null,
            includeChildren: form.includeChildren.checked, status: form.status.value, remark: form.remark.value}).done(saved);
    }

    //保存成功后关闭弹窗并刷新列表
    function saved() {
        layer.close(modal);
        loadGroups();
    }

    //切换组启停状态
    function toggleGroup() {
        request('', {id: selected.group_id, name: selected.group_name, code: selected.group_code, type: selected.group_type,
            deptId: selected.dept_id, includeChildren: Boolean(Number(selected.include_children)),
            status: selected.status === '0' ? '1' : '0', remark: selected.remark}).done(loadGroups);
    }

    //删除当前组
    function deleteGroup() {
        layer.confirm('删除该用户组？有成员或有效授权时请使用停用。', confirmDelete);
    }

    //确认后提交删除
    function confirmDelete(index) {
        layer.close(index);
        request('/' + selected.group_id + '/delete', {}).done(loadGroups);
    }

    //按筛选条件查询成员和候选用户
    function loadUsers() {
        var query = '?name=' + encodeURIComponent($('#userSearch').val());
        if ($('#userDept').val()) query += '&deptId=' + $('#userDept').val();
        request('/' + selected.group_id + '/users' + query).done(function (response) {
            users = response.data;
            renderUsers();
        });
    }

    //展示查询结果及入组状态
    function renderUsers() {
        var html = '';
        users.forEach(function (user) {
            var member = Boolean(Number(user.selected));
            html += '<tr><td><input type="checkbox" value="' + user.user_id + '"></td><td>' + esc(user.user_name)
                + '</td><td>' + esc(user.login_name) + '</td><td>' + esc(user.dept_name) + '</td><td>' + (member ? '是' : '否') + '</td></tr>';
        });
        $('#userRows').html(html || '<tr><td colspan="5" class="text-center text-muted">没有符合条件的用户</td></tr>');
        $('#allUsers').prop('checked', false);
        if (readOnly) $('#userRows input, #allUsers').prop('disabled', true);
    }

    //切换当前列表全选
    function selectAllUsers() {
        $('#userRows input').prop('checked', this.checked);
    }

    //批量添加或移除已勾选用户
    function changeMembers() {
        var ids = [];
        //收集选中的用户编号
        $('#userRows input:checked').each(function () { ids.push(Number(this.value)); });
        if (!ids.length) return layer.msg('请先勾选用户');
        request('/' + selected.group_id + '/members', {userIds: ids, add: this.id === 'addMembers'}).done(loadGroups);
    }

    //查询当前组授权
    function loadGrants() {
        request('/' + selected.group_id + '/grants').done(function (response) {
            grants = response.data;
            var html = '';
            grants.forEach(function (grant) {
                html += '<div class="well"><p>授权 #' + grant.grant_id + ' · ' + (grant.status === '2' ? '已撤销' : '启用')
                    + ' · 分类：' + (grant.category_mode === 'ALL' ? '全部' : grant.category_rules.length + ' 项') + '</p><p>'
                    + esc(grant.actions.join('、')) + '</p><p>有效期：' + esc(grant.start_time || '不限') + ' 至 ' + esc(grant.end_time || '不限') + '</p>';
                if (!readOnly && grant.status !== '2') html += '<button class="btn btn-default edit-grant" data-id="' + grant.grant_id + '">编辑</button> <button class="btn btn-warning revoke-grant" data-id="' + grant.grant_id + '">撤销</button>';
                html += '</div>';
            });
            $('#grantRows').html(html || '<p>暂无组授权</p>');
        });
    }

    //打开新增授权表单
    function newGrant() {
        editGrant(null);
    }

    //按授权编号打开编辑表单
    function editSelectedGrant() {
        var id = Number($(this).attr('data-id'));
        //查找需要编辑的授权
        grants.forEach(function (grant) { if (Number(grant.grant_id) === id) editGrant(grant); });
    }

    //勾选指定授权范围，保留每个节点的下级标记
    function fillNodes(selector, nodes) {
        //逐个恢复节点选择及下级配置
        nodes.forEach(function (node) {
            $(selector + ' input[value="' + node.id + '"]').prop('checked', true).attr('data-children', String(node.children));
        });
    }

    //填充授权表单
    function editGrant(grant) {
        editingGrant = grant;
        var form = $('#grantForm')[0];
        form.reset();
        $('#grantForm input[type=checkbox]').prop('checked', false).removeAttr('data-children');
        if (grant) {
            form.elements.categoryMode.value = grant.category_mode;
            form.elements.maxSecret.value = grant.max_secret_level;
            fillNodes('#grantCategories', grant.category_rules);
            //恢复允许操作
            grant.actions.forEach(function (action) { $('#grantActions input[value="' + action + '"]').prop('checked', true); });
            form.elements.start.value = grant.start_time || '';
            form.elements.end.value = grant.end_time || '';
        }
        $('#grantImpact').text('将作用于当前 ' + selected.member_count + ' 名成员及后续加入的成员，仍受角色功能与个人密级限制。');
        openEditor('#grantEditor', grant ? '编辑组授权' : '新增组授权');
    }

    //收集授权范围，未改动的节点保留原下级标记
    function nodes(selector, children) {
        var result = [];
        //读取选中节点
        $(selector + ' input:checked').each(function () {
            result.push({id: Number(this.value), children: $(this).attr('data-children') === 'true' || children});
        });
        return result;
    }

    //统一调整分类范围是否包含下级
    function changeChildren() {
        $('#grantCategories input').attr('data-children', String(this.checked));
    }

    //提交组授权
    function saveGrant(event) {
        event.preventDefault();
        var form = this.elements;
        var actions = [];
        //收集允许操作
        $('#grantActions input:checked').each(function () { actions.push(this.value); });
        var categories = nodes('#grantCategories', form.categoryChildren.checked);
        if (!actions.length || (form.categoryMode.value === 'SELECT' && !categories.length)) {
            return layer.msg('请选择允许操作及分类范围');
        }
        if (form.start.value && form.end.value && form.end.value <= form.start.value) return layer.msg('截止时间须晚于生效时间');
        request('/' + selected.group_id + '/grants', {id: editingGrant ? editingGrant.grant_id : null,
            deptMode: 'ALL', depts: [], categoryMode: form.categoryMode.value, categories: categories,
            maxSecret: Number(form.maxSecret.value), actions: actions,
            titleOnly: false, noDownload: false, noPrint: false,
            start: form.start.value || null, end: form.end.value || null}).done(saved);
    }

    //撤销当前授权并刷新列表
    function revokeGrant() {
        request('/' + selected.group_id + '/grants/' + $(this).attr('data-id') + '/revoke', {}).done(loadGrants);
    }

    //导出当前筛选结果为CSV
    function exportGroups() {
        var rows = [['名称', '编码', '类型', '部门', '成员数', '状态', '说明']];
        groups.forEach(function (group) {
            rows.push([group.group_name, group.group_code, group.group_type === 'DEPT' ? '部门组' : '团队组', group.dept_name,
                group.member_count, group.status === '0' ? '启用' : '停用', group.remark]);
        });
        var csv = '\ufeff' + rows.map(function (row) {
            return row.map(function (cell) { return '"' + String(cell == null ? '' : cell).replace(/"/g, '""') + '"'; }).join(',');
        }).join('\r\n');
        var link = document.createElement('a');
        link.href = URL.createObjectURL(new Blob([csv], {type: 'text/csv;charset=utf-8'}));
        link.download = '用户组.csv';
        link.click();
        setTimeout(function () { URL.revokeObjectURL(link.href); }, 0);
    }

    //打开当前结果的表格打印预览
    function printGroups() {
        var preview = window.open('', '_blank');
        var rows = groups.map(function (group) {
            return '<tr><td>' + esc(group.group_name) + '</td><td>' + esc(group.group_code) + '</td><td>'
                + esc(group.group_type === 'DEPT' ? '部门组' : '团队组') + '</td><td>' + esc(group.dept_name) + '</td><td>'
                + esc(group.member_count) + '</td><td>' + esc(group.status === '0' ? '启用' : '停用') + '</td><td>' + esc(group.remark) + '</td></tr>';
        }).join('');
        preview.document.write('<title>用户组打印预览</title><style>body{font:14px Arial;padding:20px}table{width:100%;border-collapse:collapse}th,td{border:1px solid #777;padding:8px;text-align:left}th{background:#eee}@media print{button{display:none}}</style><h2>用户组清单</h2><button onclick="print()">打印</button><table><thead><tr><th>名称</th><th>编码</th><th>类型</th><th>部门</th><th>成员数</th><th>状态</th><th>说明</th></tr></thead><tbody>' + rows + '</tbody></table>');
        preview.document.close();
    }

    //按类型和状态统计并绘制图表
    function statistics() {
        var depts = {};
        groups.forEach(function (group) {
            var dept = group.dept_name || '未关联部门';
            depts[dept] = (depts[dept] || 0) + 1;
        });
        var instance;
        layer.open({type: 1, title: '用户组条件统计', area: ['720px', '520px'],
            content: '<div style="padding:20px"><div id="groupChart" style="height:400px"></div></div>',
            end: function () { if (instance) instance.dispose(); }});
        instance = echarts.init(document.getElementById('groupChart'));
        instance.setOption({tooltip: {trigger: 'axis'}, xAxis: {type: 'category', data: Object.keys(depts)}, yAxis: {type: 'value'},
            series: [{name: '用户组数', type: 'bar', data: Object.keys(depts).map(function (dept) { return depts[dept]; })}]});
    }

    //绑定页面事件并开始加载
    function init() {
        if (typeof echarts === 'undefined') $('#statsGroups').prop('disabled', true);
        if (readOnly) $('.group-write').hide();
        $('#searchGroups').on('click', loadGroups);
        $('#exportGroups').on('click', exportGroups);
        $('#printGroups').on('click', printGroups);
        $('#statsGroups').on('click', statistics);
        $('#groupRows').on('click', 'tr', selectGroup);
        $('#newGroup').on('click', newGroup);
        $('#editGroup').on('click', editSelectedGroup);
        $('#groupForm').on('submit', saveGroup).find('[name=type]').on('change', toggleDepartment);
        $('#toggleGroup').on('click', toggleGroup);
        $('#deleteGroup').on('click', deleteGroup);
        $('#searchUsers').on('click', loadUsers);
        $('#allUsers').on('change', selectAllUsers);
        $('#addMembers, #removeMembers').on('click', changeMembers);
        $('#newGrant').on('click', newGrant);
        $('#grantRows').on('click', '.edit-grant', editSelectedGrant).on('click', '.revoke-grant', revokeGrant);
        $('#grantForm').on('submit', saveGrant).find('[name=categoryChildren]').on('change', changeChildren);
        request('/options').done(receiveOptions);
    }

    $(init);
})(jQuery);
