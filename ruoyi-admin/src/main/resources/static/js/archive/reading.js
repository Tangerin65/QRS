$(function () {
    function text(value) { return $('<span>').text(value || '—').html(); }
    $.table.init({url: ctx + 'records/reading/list', method: 'post', pageSize: 20,
        sortName: 'createTime', sortOrder: 'desc', queryParams: function (params) {
            return {keyword: $('#reading-search [name=keyword]').val(), pageNum: params.offset / params.limit + 1,
                pageSize: params.limit, orderByColumn: params.sort, isAsc: params.order};
        }, columns: [
            {field: 'archiveCode', title: '档号', sortable: true, formatter: text},
            {field: 'title', title: '题名', sortable: true, formatter: text},
            {field: 'categoryName', title: '分类', formatter: text},
            {field: 'formingDate', title: '形成日期', sortable: true},
            {field: 'secretName', title: '密级', formatter: text},
            {title: '操作', formatter: function () { return '<button class="btn btn-primary btn-xs read-archive"><i class="fa fa-book"></i> 阅览附件</button>'; },
                events: {'click .read-archive': function (event, value, row) {
                    window.open(ctx + 'records/reading/' + encodeURIComponent(row.archiveId), '_blank', 'noopener');
                }}}
        ]});
    $('#reading-search').on('submit', function (e) { e.preventDefault(); $('#bootstrap-table').bootstrapTable('refresh', {pageNumber: 1}); });
    $('#reading-search').on('reset', function () { setTimeout(function () { $('#bootstrap-table').bootstrapTable('refresh', {pageNumber: 1}); }, 0); });
    var chart = echarts.init(document.getElementById('reading-chart'));
    function statistics() {
        $.get(ctx + 'records/reading/statistics', $('#reading-statistics').serialize(), function (res) {
            if (res.code !== 0) return $.modal.alertWarning(res.msg);
            var counts = {preview: [0,0], download: [0,0], print: [0,0]};
            (res.data || []).forEach(function (row) { if (counts[row.action]) counts[row.action][row.result === 'success' ? 0 : 1] = Number(row.total); });
            var actions = ['preview', 'download', 'print'], labels = ['预览', '下载', '打印请求'];
            $('#reading-stat-rows').empty();
            actions.forEach(function (action, i) { $('<tr>').append($('<td>').text(labels[i]), $('<td>').text(counts[action][0]), $('<td>').text(counts[action][1])).appendTo('#reading-stat-rows'); });
            chart.setOption({tooltip: {trigger: 'axis'}, legend: {data: ['成功','失败']}, xAxis: [{type: 'category', data: labels}],
                yAxis: [{type: 'value', minInterval: 1}], series: [
                    {name: '成功', type: 'bar', data: actions.map(function(a) { return counts[a][0]; })},
                    {name: '失败', type: 'bar', data: actions.map(function(a) { return counts[a][1]; })}]}, true);
        });
    }
    $('#reading-statistics').on('submit', function(e) { e.preventDefault(); statistics(); });
    $(window).on('resize', function() { chart.resize(); }); statistics();
});
