$(function () {
    var prefix = ctx + 'records/open-api', root = $('#api-workspace');
    var manage = root.attr('data-manage') === 'true', chart, clients = [], calls = [], saving = false;
    var apiNames = {SEARCH: '档案查询', DETAIL: '档案详情', DOWNLOAD: '附件下载'};
    function text(value) { return $('<span>').text(value == null ? '' : value).html(); }
    function display(value) { return text(value == null || value === '' ? '—' : value); }
    function apiLabel(value) { return String(value || '').split(',').map(function (v) { return apiNames[v] || v; }).join('、'); }
    function status(value) { return value === 'active' ? '启用' : '停用'; }
    function query(type) { return $(type === 'calls' ? '#call-search' : '#client-search').serialize(); }
    function get(path, callback) {
        return $.get(prefix + path, function (res) {
            if (res.code !== 0) return $.modal.alertWarning(res.msg);
            callback(res.data);
        });
    }
    function detail(title, row, fields) {
        $('#api-detail-title').text(title); var target = $('#api-detail-content').empty();
        fields.forEach(function (f) { $('<dt>').text(f[1]).appendTo(target); $('<dd>').text(f[2] ? f[2](row[f[0]]) : row[f[0]] == null || row[f[0]] === '' ? '—' : row[f[0]]).appendTo(target); });
        $('#api-detail-modal').modal('show');
    }
    $('#client-table').bootstrapTable({pagination: true, sidePagination: 'client', pageSize: 10, pageList: [10,20,50],
        showColumns: true, uniqueId: 'id', columns: [
            {field:'code',title:'调用方编号',sortable:true,formatter:display},
            {field:'name',title:'调用方名称',sortable:true,formatter:display},
            {field:'userName',title:'平台账号',formatter:display},
            {field:'allowedApis',title:'开放接口',formatter:apiLabel},
            {field:'expiresOn',title:'有效期',sortable:true,formatter:display},
            {field:'status',title:'状态',formatter:function(v,row){return '<span class="label '+(v==='active'?'label-success':'label-default')+' api-status">'+status(v)+'</span>'+(row.expired?'<span class="label label-warning">已到期</span>':'');}},
            {field:'keyConfigured',title:'密钥',formatter:function(v){return v?'已生成':'未生成';}},
            {title:'操作',formatter:function(){return '<button class="btn btn-info btn-xs api-client-detail">详情</button> '+(manage?'<button class="btn btn-primary btn-xs api-client-edit">修改</button> <button class="btn btn-warning btn-xs api-client-status">启停</button> <button class="btn btn-default btn-xs api-client-key">重置密钥</button>':'');},
                events:{'click .api-client-detail':function(e,v,row){get('/clients/'+row.id,function(value){detail('调用方详情',value,[['code','调用方编号'],['name','调用方名称'],['userName','平台账号'],['userId','平台用户ID'],['contact','联系人'],['allowedApis','开放接口',apiLabel],['expiresOn','有效期'],['status','状态',status],['keyVersion','密钥版本'],['remark','备注'],['createBy','创建人'],['createTime','创建时间']]);});},
                    'click .api-client-edit':function(e,v,row){get('/clients/'+row.id,openForm);},
                    'click .api-client-status':function(e,v,row){var next=row.status==='active'?'disabled':'active';$.modal.confirm('确认'+status(next)+'「'+row.name+'」？',function(){$.post(prefix+'/clients/'+row.id+'/status',{revision:row.revision,status:next},saved);});},
                    'click .api-client-key':function(e,v,row){$.modal.confirm('重置后旧密钥立即失效，确认继续？',function(){$.post(prefix+'/clients/'+row.id+'/key',{revision:row.revision},function(res){if(res.code!==0)return $.modal.alertWarning(res.msg);$('#api-key').val(res.data.key);$('#api-key-feedback').text('');$('#api-key-modal').modal('show');loadClients();});});}}}
        ],formatNoMatches:function(){return '暂无调用方，请点击「新增调用方」建立接入信息';}});
    $('#call-table').bootstrapTable({pagination:true,sidePagination:'client',pageSize:10,pageList:[10,20,50],showColumns:true,columns:[
        {field:'createTime',title:'调用时间',sortable:true,formatter:display},
        {field:'clientCode',title:'调用方编号',formatter:display},
        {field:'apiCode',title:'接口',formatter:apiLabel},
        {field:'httpStatus',title:'HTTP状态'},
        {field:'result',title:'结果',formatter:function(v){return '<span class="label '+(v==='success'?'label-success':'label-danger')+'">'+(v==='success'?'成功':'失败')+'</span>';}},
        {field:'durationMs',title:'耗时ms',sortable:true},
        {title:'操作',formatter:function(){return '<button class="btn btn-info btn-xs api-call-detail">详情</button>';},events:{'click .api-call-detail':function(e,v,row){get('/calls/'+row.id,function(value){detail('调用日志详情',value,[['id','记录ID'],['clientCode','调用方编号'],['clientName','调用方名称'],['apiCode','接口',apiLabel],['userId','平台用户ID'],['archiveId','档案ID'],['httpStatus','HTTP状态'],['result','结果',function(v){return v==='success'?'成功':'失败';}],['durationMs','耗时ms'],['remoteIp','来源IP'],['reason','结果说明'],['createTime','调用时间']]);});}}}
    ],formatNoMatches:function(){return '暂无符合条件的调用记录';}});
    function loadClients() {
        get('/clients?'+query('clients'),function(rows){clients=rows;$('#client-table').bootstrapTable('load',rows);$('#api-client-total').text(rows.length);
            $('#api-client-active').text(rows.filter(function(r){return r.usable;}).length);});
    }
    function renderChart() {
        if(!$('#calls-panel').hasClass('active'))return;
        if(!chart)chart=echarts.init(document.getElementById('api-call-chart'));
        var codes=Object.keys(apiNames),success=[],failure=[];
        codes.forEach(function(code){success.push(calls.filter(function(r){return r.apiCode===code&&r.result==='success';}).length);failure.push(calls.filter(function(r){return r.apiCode===code&&r.result==='failure';}).length);});
        chart.resize();chart.setOption({tooltip:{trigger:'axis'},legend:{data:['成功','失败']},xAxis:[{type:'category',data:codes.map(function(k){return apiNames[k];})}],yAxis:[{type:'value',minInterval:1}],series:[{name:'成功',type:'bar',data:success},{name:'失败',type:'bar',data:failure}]},true);
    }
    function loadCalls() {
        get('/calls?'+query('calls'),function(rows){calls=rows;$('#call-table').bootstrapTable('load',rows);$('#api-call-total').text(rows.length);
            $('#api-call-rate').text(rows.length?(100*rows.filter(function(r){return r.result==='success';}).length/rows.length).toFixed(1)+'%':'—');renderChart();});
    }
    function saved(res) { if(res.code!==0)return $.modal.alertWarning(res.msg);$('#client-modal').modal('hide');loadClients();$.modal.msgSuccess(res.msg||'操作成功'); }
    function openForm(row) {
        var f=$('#client-form');f[0].reset();f.find('[name=code]').prop('readonly',!!row);
        ['id','revision','code','name','contact','expiresOn','status','remark'].forEach(function(k){f.find('[name='+k+']').val(row?row[k]:k==='status'?'disabled':k==='revision'?0:'');});
        f.find('[name=api]').prop('checked',false);(row?String(row.allowedApis).split(','):['SEARCH']).forEach(function(code){f.find('[name=api][value='+code+']').prop('checked',true);});
        f.find('[name=userId]').prop('disabled',true);$('#save-client').prop('disabled',true);
        get('/options',function(users){var select=f.find('[name=userId]').empty().append($('<option>').val('').text('请选择'));
            users.forEach(function(u){$('<option>').val(u.id).text(u.name+' · '+u.displayName+'（ID '+u.id+'）').appendTo(select);});
            if(row&&!users.some(function(u){return String(u.id)===String(row.userId);}))$('<option>').val(row.userId).text('原账号已停用或删除，请重新选择').prop('disabled',true).appendTo(select);
            select.val(row?row.userId:'').prop('disabled',false);$('#save-client').prop('disabled',false);
        });
        $('#client-modal-title').text(row?'修改调用方':'新增调用方');$('#client-modal').modal('show');
    }
    $('#client-form').on('submit',function(e){
        e.preventDefault();if(saving)return;var f=$(this),data={};
        ['code','name','contact','expiresOn','status','remark'].forEach(function(k){data[k]=f.find('[name='+k+']').val();});
        data.id=f.find('[name=id]').val()?Number(f.find('[name=id]').val()):null;data.revision=Number(f.find('[name=revision]').val());data.userId=Number(f.find('[name=userId]').val());
        data.allowedApis=f.find('[name=api]:checked').map(function(){return this.value;}).get().join(',');data.expiresOn=data.expiresOn||null;
        if(!data.allowedApis)return $.modal.alertWarning('请至少选择一个开放接口');
        saving=true;$('#save-client').prop('disabled',true);
        $.ajax({url:prefix+'/clients',type:'POST',contentType:'application/json',data:JSON.stringify(data),success:saved}).always(function(){saving=false;$('#save-client').prop('disabled',false);});
    });
    $('#add-client').on('click',function(){openForm(null);});
    $('#client-search').on('submit',function(e){e.preventDefault();loadClients();}).on('reset',function(){setTimeout(loadClients,0);});
    $('#call-search').on('submit',function(e){e.preventDefault();loadCalls();}).on('reset',function(){setTimeout(loadCalls,0);});
    $('a[data-toggle=tab]').on('shown.bs.tab',function(){renderChart();$('#call-table').bootstrapTable('resetView');$('#client-table').bootstrapTable('resetView');});
    $(window).on('resize',function(){if(chart)chart.resize();});
    $('[data-export-type]').on('click',function(){var type=$(this).attr('data-export-type');window.location.href=prefix+'/export?type='+type+'&'+query(type);});
    $('[data-print-type]').on('click',function(){var type=$(this).attr('data-print-type');window.open(prefix+'/print?type='+type+'&'+query(type),'_blank','noopener');});
    $('#api-key-modal').on('hidden.bs.modal',function(){$('#api-key').val('');$('#api-key-feedback').text('');});
    $('#copy-api-key').on('click',function(){var key=document.getElementById('api-key');key.select();
        if(navigator.clipboard)navigator.clipboard.writeText(key.value).then(function(){$('#api-key-feedback').text('已复制');},function(){$('#api-key-feedback').text('请选中密钥后按 Ctrl+C 复制');});
        else $('#api-key-feedback').text('请按 Ctrl+C 复制已选中的密钥');
    });
    $('#import-clients').on('click',function(){$('#client-import-file').val('').click();});
    $('#client-import-file').on('change',function(){var file=this.files[0];if(!file)return;$.modal.confirm('导入仅新增调用方，均为停用状态，确认继续？',function(){
        var body=new FormData();body.append('file',file);$('#import-clients').prop('disabled',true);
        $.ajax({url:prefix+'/import',type:'POST',data:body,contentType:false,processData:false,success:saved}).always(function(){$('#import-clients').prop('disabled',false);});
    });});
    loadClients();loadCalls();
});
