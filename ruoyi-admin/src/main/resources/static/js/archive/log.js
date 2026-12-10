var logPrefix = ctx + 'archive/log';
var logChart;

//初始化列表和系统日志图表
$(function () {
    var columns = [
        {field: 'event_time', title: '时间'},
        {field: 'title', title: '事件'},
        {field: 'actor_name', title: '账号'},
        {field: 'result', title: '结果'},
        {field: 'ip_address', title: 'IP地址'},
        {field: 'record_type', title: '记录来源'},
        {title: '操作', formatter: detailButton}
    ];
    if (!logLogin) columns.splice(1, 0, {field: 'category', title: '日志类型'});
    $.table.init({url: logPrefix + '/list', formId: 'log-form', modalName: '日志',
        escape: true, showSearch: false, showToggle: false, columns: columns});
    if (!logLogin) {
        logChart = echarts.init(document.getElementById('log-chart'));
        loadChart();
        $(window).on('resize', resizeChart);
        $('#chart-box').on('shown.bs.collapse', resizeChart);
    }
});

//调整统计图宽度
function resizeChart() {
    logChart.resize();
}

//生成详情入口
function detailButton(value, row) {
    return '<a class="btn btn-info btn-xs" target="_blank" href="' + logPrefix + '/detail/' + row.source + '/' + row.id + '">详情</a>';
}

//获取当前查询条件
function logQuery() {
    return $('#log-form').serialize();
}

//刷新列表和系统统计
function searchLogs() {
    $.table.search('log-form');
    if (!logLogin) loadChart();
}

//清空查询条件
function resetLogs() {
    $('#log-form')[0].reset();
    searchLogs();
}

//绘制当前条件类型数量
function drawChart(rows) {
    logChart.setOption({tooltip: {}, grid: {left: 55, right: 25, bottom: 30, top: 20},
        xAxis: {type: 'category', data: rows.map(categoryName)},
        yAxis: {type: 'value', minInterval: 1},
        series: [{type: 'bar', barMaxWidth: 65, data: rows.map(categoryTotal), itemStyle: {color: '#1ab394'}}]});
}

//读取分类名称
function categoryName(row) {
    return row.category;
}

//读取分类数量
function categoryTotal(row) {
    return row.total;
}

//加载系统日志统计
function loadChart() {
    $.post(logPrefix + '/statistics', logQuery(), drawChart);
}

//打开人工运行记录表单
function openNote() {
    $.modal.open('新增运行记录', logPrefix + '/form', 760, 580);
}

//提交查询条件并下载文件
function exportLogs() {
    var form = $('<form method="post"></form>').attr('action', logPrefix + '/export').appendTo('body');
    var values = $('#log-form').serializeArray();
    values.forEach(appendField);
    form[0].submit();
    form.remove();

    //复制导出参数
    function appendField(field) {
        $('<input type="hidden">').attr('name', field.name).val(field.value).appendTo(form);
    }
}

//打开查询结果并直接调起打印
function printLogs() {
    window.open(logPrefix + '/print?' + logQuery(), '_blank');
}

//显示日志清理周期
function openPolicy() {
    $.get(logPrefix + '/policy', displayPolicy);
}

//填充策略弹窗
function displayPolicy(data) {
    $('#retention-days').val(data.policy.retention_days);
    $('#expired-tip').text('当前预计到期记录：' + data.expired + '条');
    layer.open({type: 1, title: '清理周期', area: ['500px', '280px'], content: $('#policy-box')});
}

//确认保存期变更
function savePolicy() {
    $.modal.confirm('新策略将影响下次清理范围，到期删除不可恢复，确认保存？', submitPolicy);
}

//提交保存策略
function submitPolicy() {
    $.post(logPrefix + '/policy', {days: $('#retention-days').val()}, policySaved);
}

//反馈策略保存结果
function policySaved(result) {
    if (result.code !== 0) return $.modal.alertError(result.msg);
    layer.closeAll();
    $.modal.msgSuccess('设置已保存');
}

//读取待清理数量
function cleanLogs() {
    $.get(logPrefix + '/policy', confirmClean);
}

//确认按当前策略清理
function confirmClean(data) {
    $.modal.confirm('按' + data.policy.retention_days + '天策略清理，预计' + data.expired + '条到期记录，删除不可恢复，是否继续？', submitClean);
}

//执行到期清理
function submitClean() {
    $.post(logPrefix + '/clean', {}, cleanFinished);
}

//反馈清理结果并刷新
function cleanFinished(result) {
    if (result.code !== 0) return $.modal.alertError(result.msg);
    $.modal.msgSuccess(result.msg);
    searchLogs();
}

//读取清理执行记录
function showCleanups() {
    $.get(logPrefix + '/cleanups', displayCleanups);
}

//构建清理记录弹窗表格
function displayCleanups(rows) {
    var table = $('<table class="table table-bordered table-striped"><thead><tr><th>时间</th><th>截止时间</th><th>删除数量</th><th>结果</th><th>执行者</th><th>说明</th></tr></thead><tbody></tbody></table>');
    rows.forEach(appendCleanup);
    layer.open({type: 1, title: '最近100次清理记录', area: ['1000px', '500px'], content: $('<div style="padding:15px"></div>').append(table)});

    //添加执行结果行
    function appendCleanup(row) {
        var tr = $('<tr></tr>').appendTo(table.find('tbody'));
        [row.event_time, row.cutoff_time, row.deleted_count, row.result, row.actor_name, row.detail].forEach(appendCell);

        //填充清理结果单元格
        function appendCell(value) {
            $('<td></td>').text(value).appendTo(tr);
        }
    }
}
