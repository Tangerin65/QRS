$(function() {
    var prefix=ctx+'records/preview-rules', rows=[], editing=false;
    function text(value){return $('<span>').text(value==null?'':value).html();}
    function flag(value){return value?'是':'否';}
    function query(){return $('#rule-search').serialize();}
    $.table.init({data:[], sidePagination:'client', pagination:true, pageSize:20, columns:[
        {field:'name',title:'规则名称',formatter:text},{field:'extension',title:'格式',sortable:true,formatter:text},
        {field:'preview',title:'预览',formatter:flag},{field:'download',title:'下载',formatter:flag},
        {field:'print',title:'打印',formatter:flag},{field:'watermark',title:'水印',formatter:flag},
        {field:'status',title:'状态',formatter:function(v){return v==='active'?'启用':'停用';}},
        {field:'sortOrder',title:'排序',sortable:true},
        {title:'操作',formatter:function(v,row){return '<button class="btn btn-default btn-xs rule-detail">详情</button> '
            +'<button class="btn btn-primary btn-xs rule-edit">修改</button> '
            +(row.status==='active'?'<button class="btn btn-warning btn-xs rule-disable">停用</button>':'');},
            events:{'click .rule-detail':function(e,v,row){open(row,true);},'click .rule-edit':function(e,v,row){open(row,false);},
                'click .rule-disable':function(e,v,row){$.modal.confirm('停用后，该格式将不能预览、下载或打印，确认继续？',function(){
                    $.post(prefix+'/'+row.id+'/disable',{revision:row.revision},done);});}}}
    ]});
    function load(){
        $.get(prefix+'/list?'+query(),function(res){
            if(res.code!==0)return $.modal.alertWarning(res.msg);
            rows=res.data||[]; $('#bootstrap-table').bootstrapTable('load',rows);
            var active=rows.filter(function(r){return r.status==='active';}).length;
            $('#rule-summary').text('符合条件的规则 '+rows.length+' 条；启用 '+active+' 条；停用 '+(rows.length-active)+' 条；允许预览 '+rows.filter(function(r){return r.status==='active'&&r.preview;}).length+' 种格式。');
        });
    }
    function done(res){if(res.code!==0)return $.modal.alertWarning(res.msg);$('#rule-modal').modal('hide');load();}
    function open(row,readonly){
        var form=$('#rule-form');form[0].reset();form.find(':input').prop('disabled',false);
        var value=row||{id:'',revision:0,name:'',extension:'',preview:true,download:false,print:false,watermark:true,watermarkText:'档案阅览',status:'active',sortOrder:0};
        Object.keys(value).forEach(function(key){var input=form.find('[name='+key+']');if(input.attr('type')==='checkbox')input.prop('checked',value[key]);else input.val(value[key]);});
        if(readonly)form.find('input,select').prop('disabled',true);
        $('#save-rule').toggle(!readonly);$('#rule-modal-title').text(readonly?'规则详情':row?'修改规则':'新增规则');$('#rule-modal').modal('show');
    }
    $('#add-rule').on('click',function(){open(null,false);});
    $('#rule-search').on('submit',function(e){e.preventDefault();load();}).on('reset',function(){setTimeout(load,0);});
    $('#rule-form').on('submit',function(e){
        e.preventDefault();if(editing)return;
        var form=$(this),data={};['name','extension','watermarkText','status'].forEach(function(k){data[k]=form.find('[name='+k+']').val();});
        ['preview','download','print','watermark'].forEach(function(k){data[k]=form.find('[name='+k+']').prop('checked');});
        data.id=form.find('[name=id]').val()?Number(form.find('[name=id]').val()):null;
        data.revision=Number(form.find('[name=revision]').val());data.sortOrder=Number(form.find('[name=sortOrder]').val());
        editing=true;$('#save-rule').prop('disabled',true);
        $.ajax({url:prefix+'/save',type:'POST',contentType:'application/json',data:JSON.stringify(data),success:done})
            .always(function(){editing=false;$('#save-rule').prop('disabled',false);});
    });
    $('#export-rules').on('click',function(){window.location.href=prefix+'/export?'+query();});
    $('#print-rules').on('click',function(){window.open(prefix+'/print?'+query(),'_blank','noopener');});
    $('#import-rules').on('click',function(){$('#rule-import-file').click();});
    $('#rule-import-file').on('change',function(){
        var file=this.files[0];if(!file)return;var input=this;
        $.modal.confirm('同格式规则将被更新，确认导入？',function(){
            var data=new FormData();data.append('file',file);$('#import-rules').prop('disabled',true);
            $.ajax({url:prefix+'/import',type:'POST',data:data,processData:false,contentType:false,success:function(res){done(res);if(res.code===0)$.modal.msgSuccess(res.msg);}})
                .always(function(){$('#import-rules').prop('disabled',false);input.value='';});
        });
    });load();
});
