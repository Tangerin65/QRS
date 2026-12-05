(function ($) {
    'use strict';
    var base = window.permissionApi.base;
    var readOnly = window.permissionApi.readOnly;
    var canPrint = window.permissionApi.canPrint;
    var token = function () { return $('#csrfToken').val(); };
    var matrix;
    var actionNames = {};

    function request(url, method, data) {
        return $.ajax({
            url: base + url, type: method || 'GET', data: data,
            contentType: method === 'POST' ? 'application/json' : undefined,
            headers: {'X-CSRF-Token': token()}
        }).then(function (res) {
            if (res && res.code !== undefined && res.code !== 0 && res.code !== 200) {
                return $.Deferred().reject({responseJSON: res}).promise();
            }
            return res;
        });
    }
    function esc(value) { return $('<span>').text(value == null ? '' : String(value)).html(); }
    function fail(xhr) {
        var message = xhr.responseJSON && xhr.responseJSON.msg;
        layer.alert(esc(message || '请求失败'), {icon:2, title:'系统提示'});
    }
    function checked(roleId, action) {
        return matrix.checked.some(function (item) {
            return String(item.roleId) === String(roleId) && item.action === action;
        });
    }
    function render() {
        var head = $('#matrixHead').empty().append('<th>档案权限</th>');
        matrix.roles.forEach(function (role) { head.append('<th>' + esc(role.name) + '</th>'); });
        var body = $('#matrixBody').empty();
        matrix.actions.forEach(function (action) {
            var row = $('<tr>').append('<th scope="row">' + esc(action.name) + '</th>');
            matrix.roles.forEach(function (role) {
                var allowed = matrix.editableRoleIds.indexOf(Number(role.id)) >= 0;
                var input = $('<input type="checkbox" class="matrix-check" aria-label="">')
                    .attr('aria-label', role.name + ' - ' + action.name)
                    .attr('data-role-id', role.id).attr('data-action', action.code)
                    .prop('checked', checked(role.id, action.code))
                    .prop('disabled', readOnly || !allowed);
                row.append($('<td>').append(input));
            });
            body.append(row);
        });
        $('#matrixBody input').on('change', function () {
            var roleId = Number($(this).attr('data-role-id'));
            var action = $(this).attr('data-action');
            var selected = [];
            $('#matrixBody input[data-role-id="' + roleId + '"]:checked').each(function () {
                selected.push($(this).attr('data-action'));
            });
            var control = this;
            $(control).prop('disabled', true);
            request('/matrix/' + roleId, 'POST', JSON.stringify({actions:selected})).done(function () {
                matrix.checked = matrix.checked.filter(function (item) {
                    return String(item.roleId) !== String(roleId);
                });
                selected.forEach(function (code) { matrix.checked.push({roleId:roleId, action:code}); });
                $(control).prop('disabled', readOnly);
            }).fail(function (xhr) {
                $(control).prop('checked', !control.checked).prop('disabled', readOnly);
                fail(xhr);
            });
        });
    }
    function load() {
        request('/matrix').done(function (res) {
            matrix = res.data;
            matrix.editableRoleIds = (matrix.editableRoleIds || []).map(Number);
            render();
        }).fail(fail);
    }
    $(function () {
        if (!canPrint) $('#printMatrix').remove();
        $('#printMatrix').on('click', function () { window.print(); });
        load();
    });
})(jQuery);
