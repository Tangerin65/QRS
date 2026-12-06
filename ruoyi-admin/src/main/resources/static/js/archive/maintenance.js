"use strict";
(() => {
    const {node,api,table,chart,print}=window.metaTools,$=id=>document.getElementById(id);
    const can=key=>document.body.dataset["can"+key[0].toUpperCase()+key.slice(1)]==="true",actor=Number(document.body.dataset.actor),base=document.body.dataset.base;
    const typeLabels={NUMBERING:"档号规则",ARCHIVING:"归档规则",PRESERVATION:"巡检计划",REMINDER:"期限提醒",BRANDING:"系统标识",CUSTOM:"其他参数"};
    const jobLabels={BACKUP:"全量备份",VERIFY:"备份校验",RESTORE:"恢复验证",INSPECT:"保存巡检",RECHECK:"异常复检"};
    const statusLabels={PENDING:"排队中",REQUESTED:"待核准",APPROVED:"已核准",RUNNING:"执行中",SUCCESS:"已完成",FAILED:"执行失败",CANCELLED:"已撤销"};
    const outcomes={PASSED:"通过",FAILED:"异常",WARNING:"需关注"};
    const state={dictionary:{rows:[],page:1,request:0},setting:{rows:[],page:1,request:0},backup:{page:1,request:0},inspect:{page:1,request:0},alerts:{rows:[],page:1,request:0}};
    const forms={dictionary:$("dictionary-filter"),setting:$("setting-filter"),backup:$("backup-filter"),inspect:$("inspect-filter")};
    let editingDict=null,editingSetting=null,importKind="",restoreBackup="",restoreJob=null,detailJob=null,itemPage=1,itemPages=1,selectedIssue=null,saving=false,logoPending=false,poll=null,itemRequest=0;
    const text=value=>value==null?"—":String(value).replace("T"," ");
    const query=mode=>{const params=new URLSearchParams(new FormData(forms[mode]));for(const [key,value] of [...params])if(value==="")params.delete(key);return params;};
    const active=()=>document.querySelector('.tab-pane.active')?.id.replace("maintenance-","");
    function notice(id,message="",failed=false){if(!$(id))return;$(id).textContent=message;$(id).hidden=!message;$(id).classList.toggle("error",failed);}
    function empty(host,columns,message="暂无数据"){const tr=node("tr"),td=node("td",message,"empty");td.colSpan=columns;tr.append(td);host.append(tr);}
    function errorBox(){return archiveConfig.isOpen("maintenance-job-dialog")?"maintenance-job-feedback":(active()||"backup")+"-feedback";}
    function button(label,run){
        const b=archiveConfig.actionButton(label);
        b.onclick=async()=>{if(saving)return;b.disabled=true;try{await run();}catch(e){notice(errorBox(),e.message,true);}finally{b.disabled=false;}};return b;
    }
    async function submit(form,feedback,work){
        if(saving||!form.reportValidity())return;saving=true;notice(feedback);const control=form.querySelector('[type=submit]');if(control)control.disabled=true;
        try{await work();}catch(e){notice(feedback,e.message,true);}finally{saving=false;if(control)control.disabled=false;}
    }
    function formatBytes(value){if(value==null)return "—";const n=Number(value);return n>=1073741824?(n/1073741824).toFixed(2)+" GB":n>=1048576?(n/1048576).toFixed(2)+" MB":n>=1024?(n/1024).toFixed(1)+" KB":n+" B";}
    function paramsSummary(row){const v=row.values;switch(row.type){case "NUMBERING":return (v.prefix?v.prefix+v.separator:"")+"分类"+v.separator+"年度"+v.separator+v.width+"位流水";case "ARCHIVING":return "至少 "+v.minimumFiles+" 个附件";case "PRESERVATION":return (v.scheduled?"每 "+v.intervalDays+" 天巡检":"手动巡检")+"；空间阈值 "+v.minimumFreeMB+" MB";case "REMINDER":return "提前 "+v.advanceDays+" 天";case "BRANDING":return v.name;default:return v.value;}}
    const dictionaryName=type=>Array.from(document.querySelectorAll('#dictionary-filter [name=type] option')).find(o=>o.value===type)?.textContent.trim()||type;
    async function loadConfiguration(mode){
        const s=state[mode],sequence=++s.request;notice(mode+"-feedback","正在读取…");
        try {const rows=await api((mode==="dictionary"?"dictionaries":"settings")+"?"+query(mode));if(sequence!==s.request)return;s.rows=rows;s.page=1;renderConfiguration(mode);notice(mode+"-feedback");}
        catch(e){if(sequence===s.request){$(mode+"-rows").replaceChildren();notice(mode+"-feedback",e.message,true);}}
    }
    function renderConfiguration(mode){
        const s=state[mode],host=$(mode+"-rows"),pages=Math.max(1,Math.ceil(s.rows.length/15));s.page=Math.min(s.page,pages);host.replaceChildren();
        s.rows.slice((s.page-1)*15,s.page*15).forEach(row=>{
            const tr=node("tr"),values=mode==="dictionary"?[dictionaryName(row.type),row.label,row.value,row.order]:[row.name,row.key,typeLabels[row.type],paramsSummary(row)];
            values.forEach(v=>tr.append(node("td",v)));const enabled=node("td");enabled.append(node("span",row.enabled?"启用":"停用","status "+(row.enabled?"active":"disabled")));tr.append(enabled);
            const action=node("td"),box=node("div",null,"meta-actions");box.append(button("详情",()=>mode==="dictionary"?openDictionary(row,true):openSetting(row,true)));
            if(can("config"))box.append(button("修改",()=>mode==="dictionary"?openDictionary(row):openSetting(row)));
            if(can("config")&&(mode==="dictionary"||row.type==="CUSTOM"))box.append(button(row.enabled?"停用":"启用",async()=>{
                if(!window.confirm(row.enabled?"确认停用？":"确认启用？"))return;
                await api(mode==="dictionary"?"dictionaries":"settings",{...row,enabled:!row.enabled});await loadConfiguration(mode);
            }));action.append(box);tr.append(action);host.append(tr);
        });
        if(!s.rows.length)empty(host,6);$(mode+"-count").textContent="共 "+s.rows.length+" 项";
        $(mode+"-page").textContent=`第 ${s.page} / ${pages} 页`;$(mode+"-prev").disabled=s.page===1;$(mode+"-next").disabled=s.page>=pages;
    }
    function openDictionary(row,readOnly=false){
        editingDict=row;const form=$("dictionary-form");form.reset();
        if(row){for(const key of ["type","label","value","order"])form.elements[key].value=row[key];form.elements.enabled.value=String(row.enabled);}
        form.elements.type.disabled=!!row;form.elements.value.readOnly=!!row;$("dictionary-controls").disabled=readOnly;$("dictionary-save").hidden=readOnly;
        notice("dictionary-editor-feedback");archiveConfig.open("dictionary-dialog");
    }
    if($("dictionary-add"))$("dictionary-add").onclick=()=>openDictionary(null);
    $("dictionary-form").onsubmit=e=>{e.preventDefault();const form=e.target;void submit(form,"dictionary-editor-feedback",async()=>{
        await api("dictionaries",{id:editingDict?.id??null,revision:editingDict?.revision??null,type:form.elements.type.value,label:form.elements.label.value,value:form.elements.value.value,order:Number(form.elements.order.value),enabled:form.elements.enabled.value==="true"});
        archiveConfig.close("dictionary-dialog");await loadConfiguration("dictionary");
    });};
    const fields={
        NUMBERING:[["prefix","前缀","text",0,16],["separator","分隔符","separator"],["width","流水位数","number",4,10]],
        ARCHIVING:[["minimumFiles","最少附件数","number",1,100]],
        PRESERVATION:[["scheduled","定时巡检","boolean"],["intervalDays","巡检间隔（天）","number",1,365],["minimumFreeMB","空间阈值（MB）","number",0,1048576]],
        REMINDER:[["advanceDays","提前提醒（天）","number",0,3650]],
        BRANDING:[["name","系统名称","text",1,40],["logo","Logo","logo"]],CUSTOM:[["value","参数值","textarea",1,1000]]
    };
    function settingValues(){
        const result={};for(const [key,,kind]of fields[editingSetting?.type||"CUSTOM"]) {const input=$("setting-fields").querySelector(`[name="${key}"]`);result[key]=kind==="boolean"?input.value==="true":kind==="number"?Number(input.value):input.value;}
        return result;
    }
    function openSetting(row,readOnly=false){
        editingSetting=row;const form=$("setting-form"),type=row?.type||"CUSTOM";form.reset();form.elements.key.value=row?.key||"business.";form.elements.key.readOnly=!!row;form.elements.key.pattern=row?".*":"business\\.[a-z][a-z0-9_.]{0,69}";
        form.elements.name.value=row?.name||"";form.elements.type.value=typeLabels[type];form.elements.order.value=row?.order??0;form.elements.enabled.value=String(row?.enabled??true);form.elements.enabled.disabled=type!=="CUSTOM";
        const host=$("setting-fields");host.replaceChildren();
        for(const [key,title,kind,min,max]of fields[type]) {
            const label=node("label",title),input=node(kind==="textarea"?"textarea":kind==="separator"||kind==="boolean"?"select":"input",null,"form-control input-sm");input.name=key;
            if(kind==="separator")for(const s of ["-","_","."])input.add(new Option(s,s));
            else if(kind==="boolean"){input.add(new Option("关闭","false"));input.add(new Option("开启","true"));}
            else if(kind==="number"){input.type="number";input.min=min;input.max=max;input.required=true;}
            else if(kind==="text"||kind==="textarea"){if(kind==="text")input.type="text";input.maxLength=max;input.required=min>0;}
            if(kind==="logo"){
                input.type="hidden";const upload=node("input",null,"form-control input-sm"),image=node("img",null,"maintenance-logo");upload.type="file";upload.accept=".png,.jpg,.jpeg,.gif";
                image.alt="Logo";image.hidden=!row?.values.logo;if(row?.values.logo)image.src=row.values.logo;
                upload.onchange=async()=>{if(!upload.files.length||saving)return;logoPending=true;upload.disabled=true;$("setting-save").disabled=true;try{const data=new FormData();data.append("file",upload.files[0]);const saved=await api("branding/logo",data);input.value=saved.path;image.src=saved.path;image.hidden=false;}catch(e){notice("setting-editor-feedback",e.message,true);}finally{upload.disabled=false;logoPending=false;$("setting-save").disabled=false;}};
                label.append(upload,image);
            }
            input.value=String(row?.values[key]??(kind==="boolean"?false:""));if(input.required)label.append(node("span"," *","text-danger"));label.append(input);host.append(label);
        }
        $("setting-controls").disabled=readOnly;$("setting-save").hidden=readOnly;$("numbering-preview").hidden=type!=="NUMBERING";
        notice("setting-editor-feedback");
        async function preview(){if(type!=="NUMBERING")return;try{$("numbering-preview").textContent="示例："+await api("settings/numbering/preview",settingValues());}catch{$("numbering-preview").textContent="";}}
        host.onchange=()=>void preview();void preview();archiveConfig.open("setting-dialog");
    }
    if($("setting-add"))$("setting-add").onclick=()=>openSetting(null);
    $("setting-form").onsubmit=e=>{e.preventDefault();if(logoPending)return;const form=e.target;void submit(form,"setting-editor-feedback",async()=>{
        await api("settings",{key:form.elements.key.value,name:form.elements.name.value,type:editingSetting?.type||"CUSTOM",values:settingValues(),enabled:form.elements.enabled.value==="true",order:Number(form.elements.order.value),revision:editingSetting?.revision??null});
        archiveConfig.close("setting-dialog");await loadConfiguration("setting");
    });};
    function resultText(row){const v=row.result||{};if(row.error_message)return row.error_message;if(row.status!=="SUCCESS")return "—";
        switch(row.job_type){case "BACKUP":return v.fileCount+" 个文件，"+formatBytes(v.bytes);case "VERIFY":return v.tableCount+" 张表，"+v.fileCount+" 个文件";case "RESTORE":return v.database||"—";default:return `检查 ${v.checked}，异常 ${v.failed}，关注 ${v.warnings}`;}}
    async function loadJobs(mode){
        const s=state[mode],request=++s.request,params=query(mode);params.set("page",s.page);clearTimeout(poll);notice(mode+"-feedback","正在读取…");
        try {const data=await api("jobs?"+params);if(request!==s.request)return;s.page=data.page;s.pages=data.pages;s.rows=data.rows;const host=$(mode+"-rows");host.replaceChildren();
            for(const row of data.rows){const tr=node("tr"),id=node("td"),code=node("code",row.job_id.slice(0,8));code.title=row.job_id;id.append(code);const status=node("td");status.append(node("span",statusLabels[row.status],"status "+row.status));
                tr.append(id,node("td",jobLabels[row.job_type]),status,node("td",row.actor_name),node("td",text(row.create_time)),node("td",resultText(row),"maintenance-job-result"));
                const action=node("td"),box=node("div",null,"meta-actions");box.append(button("详情",()=>openJob(row.job_id)));
                if(row.job_type==="BACKUP"&&row.status==="SUCCESS"){
                    if(can("verify"))box.append(button("校验",async()=>{await api("jobs",{type:"VERIFY",sourceId:row.job_id});forms.backup.elements.type.value="VERIFY";s.page=1;await loadJobs("backup");}));
                    if(can("restore"))box.append(button("申请恢复",()=>{restoreBackup=row.job_id;$("restore-backup-id").textContent=row.job_id;notice("restore-feedback");archiveConfig.open("restore-dialog");}));
                }
                if(row.job_type==="RESTORE"&&row.status==="REQUESTED"&&can("approve")&&Number(row.actor_id)!==actor)box.append(button("核准",async()=>{
                    if(!window.confirm("确认核准此恢复申请？"))return;await api(`jobs/${row.job_id}/approve`,{revision:row.revision});await loadJobs(mode);
                }));
                if(row.job_type==="RESTORE"&&row.status==="APPROVED"&&can("restore"))box.append(button("执行恢复",()=>{restoreJob=row;$("execute-backup-id").textContent=row.source_id;$("restore-execute-form").reset();notice("execute-feedback");archiveConfig.open("restore-execute-dialog");}));
                if(["REQUESTED","APPROVED","PENDING"].includes(row.status)&&can("restore"))box.append(button("撤销",async()=>{if(!window.confirm("确认撤销任务？"))return;await api(`jobs/${row.job_id}/cancel`,{revision:row.revision});await loadJobs(mode);}));
                action.append(box);tr.append(action);host.append(tr);
            }
            if(!data.rows.length)empty(host,7);$(mode+"-count").textContent="共 "+data.total+" 条";$(mode+"-page").textContent=`第 ${data.page} / ${data.pages} 页`;$(mode+"-prev").disabled=data.page<=1;$(mode+"-next").disabled=data.page>=data.pages;notice(mode+"-feedback");
            if(active()===mode&&data.rows.some(row=>["RUNNING","PENDING"].includes(row.status)))poll=setTimeout(()=>void loadJobs(mode),2500);
        }catch(e){if(request===s.request)notice(mode+"-feedback",e.message,true);}
    }
    for(const mode of ["backup","inspect"]){
        if($(mode+"-start"))$(mode+"-start").onclick=async()=>{const b=$(mode+"-start");if(b.disabled)return;b.disabled=true;try{await api("jobs",{type:mode==="backup"?"BACKUP":"INSPECT"});forms[mode].elements.type.value=mode==="backup"?"BACKUP":"INSPECT";state[mode].page=1;await loadJobs(mode);}catch(e){notice(mode+"-feedback",e.message,true);}finally{b.disabled=false;}};
        $(mode+"-refresh").onclick=()=>void loadJobs(mode);
    }
    $("restore-form").onsubmit=e=>{e.preventDefault();void submit(e.target,"restore-feedback",async()=>{await api("restores",{backupId:restoreBackup});archiveConfig.close("restore-dialog");forms.backup.elements.type.value="RESTORE";state.backup.page=1;await loadJobs("backup");});};
    $("restore-execute-form").onsubmit=e=>{e.preventDefault();void submit(e.target,"execute-feedback",async()=>{await api(`jobs/${restoreJob.job_id}/execute`,{confirmation:e.target.elements.confirmation.value});archiveConfig.close("restore-execute-dialog");await loadJobs("backup");});};
    function dl(values){const element=node("dl");values.forEach(([label,value])=>{if(value!=null&&value!=="")element.append(node("dt",label),node("dd",text(value)));});return element;}
    async function openJob(id){
        notice("maintenance-job-feedback");detailJob=await api("jobs/"+id);const row=detailJob,v=row.result||{};
        const values=[["任务编号",row.job_id],["类型",jobLabels[row.job_type]],["状态",statusLabels[row.status]],["执行人",row.actor_name],["创建时间",row.create_time],["完成时间",row.finished_time],["来源编号",row.source_id],["核准人",row.approved_name]];
        if(v.database)values.push(["恢复数据库",v.database],["附件目录",v.filesDirectory],["公共文件目录",v.profileDirectory],["恢复校验",v.verified?"通过":"未通过"]);
        if(v.bytes!=null)values.push(["备份大小",formatBytes(v.bytes)],["SHA-256",v.sha256]);
        if(v.fileCount!=null)values.push(["文件数",v.fileCount]);if(v.tableCount!=null||v.tables)values.push(["数据库表数",v.tableCount??Object.keys(v.tables).length]);
        if(v.checked!=null)values.push(["检查引用数",v.checked],["通过",v.passed],["异常",v.failed],["需关注",v.warnings],["可用空间",formatBytes(v.freeBytes)]);
        $("maintenance-job-summary").replaceChildren(dl(values));if(row.error_message)notice("maintenance-job-feedback",row.error_message,true);
        const labels={CREATED:"创建",RESTORE_APPROVED:"核准恢复",RESTORE_EXECUTED:"执行恢复",CANCELLED:"撤销",COMPLETED:"完成",FAILED:"失败"};
        $("maintenance-job-events").replaceChildren(table(["操作","操作人","时间"],(row.events||[]).map(v=>[labels[v.event_type]||v.event_type,v.actor_name,text(v.create_time)])));
        $("inspection-detail").hidden=!["INSPECT","RECHECK"].includes(row.job_type);$("issue-detail").hidden=true;
        if(!$("inspection-detail").hidden){$("inspection-item-filter").reset();itemPage=1;await loadItems();}
        archiveConfig.open("maintenance-job-dialog");
    }
    const itemQuery=()=>new URLSearchParams(new FormData($("inspection-item-filter")));
    async function loadItems(){
        const sequence=++itemRequest,id=detailJob.job_id,params=itemQuery();params.set("page",itemPage);
        try{const data=await api(`jobs/${id}/items?`+params);if(sequence!==itemRequest||detailJob.job_id!==id)return;itemPage=data.page;itemPages=data.pages;const host=$("inspection-item-rows");host.replaceChildren();
            for(const row of data.rows){const tr=node("tr");tr.append(node("td",row.file_id),node("td",Number(row.version_no)===0?"当前":row.version_no),node("td",row.file_name),node("td",formatBytes(row.actual_size)),node("td",outcomes[row.outcome]),node("td",row.issue||"—"),node("td",Number(row.resolved)===1?"已处理":"—"));
                const action=node("td");action.append(button("详情",()=>openIssue(row)));tr.append(action);host.append(tr);}
            if(!data.rows.length)empty(host,8);$("inspection-item-page").textContent=`第 ${data.page} / ${data.pages} 页，共 ${data.total} 条`;$("inspection-item-prev").disabled=data.page<=1;$("inspection-item-next").disabled=data.page>=data.pages;
        }catch(e){notice("maintenance-job-feedback",e.message,true);}
    }
    async function openIssue(row){selectedIssue=row;$("issue-values").replaceChildren(dl([["附件编号",row.file_id],["存储标识",row.store_key],["检查结果",outcomes[row.outcome]],["预期摘要",row.expected_sha],["实际摘要",row.actual_sha],["问题",row.issue],["格式检查",row.format_check]]));
        const history=await api(`issues/${row.item_id}/actions`);$("issue-history").replaceChildren(table(["处理意见","复检结果","处理人","时间"],history.map(v=>[v.note,v.passed?"通过":"未通过",v.actor_name,text(v.create_time)])));
        if($("issue-form")){$("issue-form").hidden=row.outcome!=="FAILED"||Number(row.resolved)===1;$("issue-form").reset();}$("issue-detail").hidden=false;$("issue-detail").scrollIntoView({block:"nearest",behavior:"smooth"});
    }
    $("inspection-item-filter").onsubmit=e=>{e.preventDefault();itemPage=1;$("issue-detail").hidden=true;void loadItems();};$("inspection-item-prev").onclick=()=>{itemPage--;void loadItems();};$("inspection-item-next").onclick=()=>{itemPage++;void loadItems();};
    if($("issue-form"))$("issue-form").onsubmit=e=>{e.preventDefault();void submit(e.target,"maintenance-job-feedback",async()=>{const saved=await api("issues/recheck",{itemId:selectedIssue.item_id,note:e.target.elements.note.value});$("issue-form").hidden=true;notice("maintenance-job-feedback","已提交复检 "+saved.id.slice(0,8));setTimeout(()=>void loadItems(),2000);});};
    if($("inspection-export"))$("inspection-export").onclick=()=>{location.href=base+`jobs/${detailJob.job_id}/items/export?`+itemQuery();};
    if($("inspection-print"))$("inspection-print").onclick=async()=>{try{const rows=await api(`jobs/${detailJob.job_id}/items/print?`+itemQuery());print("保存巡检报告",["附件","版本","文件名称","结果","问题"],rows.map(r=>[r.file_id,Number(r.version_no)===0?"当前":r.version_no,r.file_name,outcomes[r.outcome],r.issue]),"任务："+detailJob.job_id);}catch(e){notice("maintenance-job-feedback",e.message,true);}};
    function renderAlerts(){
        const current=state.alerts,pages=Math.max(1,Math.ceil(current.rows.length/15));current.page=Math.max(1,Math.min(current.page,pages));
        const host=$("alert-rows");host.replaceChildren();
        for(const row of current.rows.slice((current.page-1)*15,current.page*15)){
            const tr=node("tr"),title=node("td");title.append(node("strong",row.title),node("div",row.message,"template-note"));
            tr.append(node("td",text(row.create_time)),node("td",row.severity==="ERROR"?"异常":"提醒"),title,node("td",row.personal_read_time?"已读":"未读"),node("td",row.resolved_time?"已处理":"待处理"));
            const actions=node("td"),box=node("div",null,"meta-actions");
            if(!row.personal_read_time)box.append(button("标记已读",async()=>{await api(`alerts/${row.alert_id}/read`,{});await loadAlerts();}));
            if(row.job_id)box.append(button("查看任务",()=>openJob(row.job_id)));actions.append(box);tr.append(actions);host.append(tr);
        }
        if(!current.rows.length)empty(host,6);
        $("alert-count").textContent="最近 "+current.rows.length+" 条提醒";$("alert-page").textContent=`第 ${current.page} / ${pages} 页`;
        $("alert-prev").disabled=current.page<=1;$("alert-next").disabled=current.page>=pages;
    }
    async function loadAlerts(){
        const sequence=++state.alerts.request;notice("alerts-feedback","正在读取…");
        try{const rows=await api("alerts?"+new URLSearchParams(new FormData($("alert-filter"))));if(sequence!==state.alerts.request)return;state.alerts.rows=rows;renderAlerts();notice("alerts-feedback");}
        catch(e){if(sequence===state.alerts.request)notice("alerts-feedback",e.message,true);}
    }
    $("alert-filter").onsubmit=e=>{e.preventDefault();state.alerts.page=1;void loadAlerts();};
    $("alert-filter").onreset=()=>setTimeout(()=>{state.alerts.page=1;void loadAlerts();},0);
    $("alert-prev").onclick=()=>{state.alerts.page--;renderAlerts();};$("alert-next").onclick=()=>{state.alerts.page++;renderAlerts();};
    if($("reminder-now"))$("reminder-now").onclick=async()=>{try{const count=await api("reminders",{});await loadAlerts();notice("alerts-feedback","已检查 "+count+" 份到期档案");}catch(e){notice("alerts-feedback",e.message,true);}};
    document.querySelectorAll('button[data-import]').forEach(b=>b.onclick=()=>{importKind=b.dataset.import;$("maintenance-import-form").reset();notice("maintenance-import-feedback");archiveConfig.open("maintenance-import-dialog");});
    $("maintenance-import-form").onsubmit=e=>{e.preventDefault();void submit(e.target,"maintenance-import-feedback",async()=>{const count=await api(importKind+"/import",new FormData(e.target));archiveConfig.close("maintenance-import-dialog");const mode=importKind==="settings"?"setting":"dictionary";await loadConfiguration(mode);notice(mode+"-feedback","已导入 "+count+" 项");});};
    document.querySelectorAll('button[data-download]').forEach(b=>b.onclick=()=>{location.href=base+b.dataset.download+"/export?form=true";});
    document.querySelectorAll('button[data-export]').forEach(b=>b.onclick=()=>{const mode=b.dataset.export;location.href=base+(["backup","inspect"].includes(mode)?"jobs":mode)+"/export?"+query(mode==="dictionaries"?"dictionary":mode==="settings"?"setting":mode);});
    document.querySelectorAll('button[data-print]').forEach(b=>b.onclick=async()=>{const mode=b.dataset.print;try{
        if(["backup","inspect"].includes(mode)){const rows=await api("jobs/print?"+query(mode));print("维护任务清单",["编号","类型","状态","执行人","创建时间","结果"],rows.map(r=>[r.job_id,jobLabels[r.job_type],statusLabels[r.status],r.actor_name,text(r.create_time),resultText(r)]));}
        else if(mode==="dictionaries"){const rows=await api("dictionaries/print?"+query("dictionary"));print("业务字典",["类型","名称","编码","顺序","状态"],rows.map(r=>[dictionaryName(r.type),r.label,r.value,r.order,r.enabled?"启用":"停用"]));}
        else{const rows=await api("settings/print?"+query("setting"));print("规则参数",["名称","编码","类型","设置","状态"],rows.map(r=>[r.name,r.key,typeLabels[r.type],paramsSummary(r),r.enabled?"启用":"停用"]));}
    }catch(e){notice(errorBox(),e.message,true);}});
    document.querySelectorAll('button[data-statistics]').forEach(b=>b.onclick=async()=>{const mode=b.dataset.statistics;try{const host=$("maintenance-stats-chart");host.replaceChildren();
        if(["backup","inspect"].includes(mode)){const result=await api("jobs/statistics?"+query(mode)),counts=new Map();result.groups.forEach(v=>counts.set(v.status,(counts.get(v.status)||0)+Number(v.total)));chart(host,"任务状态",[...counts].map(([key,count])=>[statusLabels[key],count]));}
        else {const rows=state[mode].rows;chart(host,mode==="dictionary"?"字典项状态":"参数状态",[["启用",rows.filter(r=>r.enabled).length],["停用",rows.filter(r=>!r.enabled).length]]);}
        archiveConfig.open("maintenance-stats-dialog");
    }catch(e){notice(errorBox(),e.message,true);}});
    for(const [mode,form] of Object.entries(forms)){if(!form)continue;form.onsubmit=e=>{e.preventDefault();state[mode].page=1;void (["backup","inspect"].includes(mode)?loadJobs(mode):loadConfiguration(mode));};form.onreset=()=>setTimeout(()=>{state[mode].page=1;void (["backup","inspect"].includes(mode)?loadJobs(mode):loadConfiguration(mode));},0);
        $(mode+"-prev").onclick=()=>{state[mode].page--;if(["backup","inspect"].includes(mode))void loadJobs(mode);else renderConfiguration(mode);};$(mode+"-next").onclick=()=>{state[mode].page++;if(["backup","inspect"].includes(mode))void loadJobs(mode);else renderConfiguration(mode);};}
    document.querySelectorAll('button[data-close]').forEach(b=>b.onclick=()=>{if(!saving)archiveConfig.close(b.dataset.close);});document.querySelectorAll('.config-modal').forEach(m=>m.addEventListener("cancel",e=>{if(saving)e.preventDefault();}));
    function loadActive(){clearTimeout(poll);const mode=active();if(mode==="dictionary"||mode==="setting")void loadConfiguration(mode);else if(mode==="backup"||mode==="inspect")void loadJobs(mode);else if(mode==="alerts")void loadAlerts();}
    window.jQuery('a[data-toggle=tab]').on('shown.bs.tab',loadActive);window.jQuery('.nav-tabs a').first().tab("show");
    if(!active())loadActive();window.addEventListener('beforeunload',()=>clearTimeout(poll));
})();
