"use strict";
(() => {
    const {node,api,table,chart,print}=window.metaTools;
    const $=id=>document.getElementById(id), form=$("meta-filters");
    const states={enabled:"启用",disabled:"停用",empty:"未配置"};
    let page=1,pages=1,listRequest=0,selectionRequest=0,selected=null,config=null,detailTemplate=null;
    const query=()=>new URLSearchParams(new FormData(form));
    function notice(id,message="",failed=false){const host=$(id);host.textContent=message;host.hidden=!message;host.classList.toggle("error",failed);}
    function button(text,action){const b=node("button",text,"button small");b.type="button";b.onclick=()=>Promise.resolve(action()).catch(e=>notice("meta-list-feedback",e.message,true));return b;}
    async function refresh(){
        const sequence=++listRequest,params=query();params.set("page",page);
        $("meta-prev").disabled=$("meta-next").disabled=true;notice("meta-list-feedback","正在读取模板清单…");
        try{
            const [result,stats]=await Promise.all([api("list?"+params),api("statistics?"+params)]);
            if(sequence!==listRequest)return;
            page=result.page;pages=result.pages;$("meta-list").replaceChildren();
            result.rows.forEach(row=>{
                const tr=node("tr"),cat=node("td");cat.append(node("strong",row.categoryName),node("div",row.categoryCode,"template-note"));
                tr.append(cat,node("td",row.name||"尚未配置"),node("td",row.version||"—"),node("td",`${row.fieldCount} / ${row.requiredCount} / ${row.uniqueCount}`),node("td",states[row.state]));
                const actions=node("td"),box=node("div",null,"meta-actions");
                box.append(button(row.version?"查看配置":"配置模板",()=>{
                    if(!discardChanges())return;
                    $("template-category").value=String(row.categoryId);
                    return loadLatest(String(row.categoryId)).then(()=>$("template-category").scrollIntoView({behavior:"smooth",block:"center"}));
                }),button(row.favorite?"取消收藏":"收藏",async()=>{await api(`categories/${row.categoryId}/favorite`,{favorite:!row.favorite});await refresh();}));
                actions.append(box);tr.append(actions);$("meta-list").append(tr);
            });
            if(!result.rows.length){const row=node("tr"),td=node("td","当前条件下暂无模板分类，请调整条件或先在档案分类管理中新增末级分类。","empty");td.colSpan=6;row.append(td);$("meta-list").append(row);}
            $("meta-list-count").textContent=`共 ${result.total} 个分类`;
            $("meta-page").textContent=`第 ${page} / ${pages} 页`;
            $("meta-prev").disabled=page<=1;$("meta-next").disabled=page>=pages;
            chart($("meta-state-chart"),"模板配置情况",[["启用",stats.states.enabled],["停用",stats.states.disabled],["未配置",stats.states.empty]]);
            chart($("meta-quality-chart"),"档案必填完整性",[["必填完整",stats.complete],["必填缺项",stats.missing],["历史未绑定",stats.legacy]]);
            $("meta-quality-categories").replaceChildren();
            stats.categories.forEach(item=>{
                const row=node("tr"),action=node("td");if(document.body.dataset.queryArchives==="true")action.append(button("查看缺项",()=>quality(item)));
                row.append(node("td",item.name),node("td",item.total),node("td",item.missing),action);$("meta-quality-categories").append(row);
            });
            if(!stats.categories.length){const row=node("tr"),td=node("td","当前条件下暂无分类","empty");td.colSpan=4;row.append(td);$("meta-quality-categories").append(row);}
            notice("meta-list-feedback");
        }catch(e){if(sequence===listRequest)notice("meta-list-feedback",e.message,true);}
    }
    async function quality(item){
        notice("meta-quality-feedback");
        const url=document.body.dataset.base.replace(/archive\/meta-template\/$/,"records/metadata/quality")+"?categoryId="+item.categoryId;
        const response=await fetch(url,{headers:{"X-Requested-With":"XMLHttpRequest"}});
        let data;try{data=await response.json();}catch{throw Error("当前账号没有档案登记查询权限");}
        if(!response.ok||data.code!==0){notice("meta-quality-feedback",data.msg||"当前账号没有档案登记查询权限",true);return;}
        const headers=["档号","题名","状态","待补充项目"],rows=(data.data||[]).map(row=>[row.archiveCode,row.title,({DRAFT:"草稿",SUBMITTED:"已提交",ARCHIVED:"已归档"})[row.status]||row.status,row.missing.join("、")]);
        const host=$("meta-quality-content");host.replaceChildren(node("p",item.name),node("p","仅显示当前账号有权查询的档案；已归档数据须按受控更正流程处理。"),table(headers,rows));
        if(!rows.length)host.append(node("p","未发现必填缺项或未绑定档案。","empty"));
        if(document.body.dataset.printArchives==="true")host.append(button("打印这份清单",async()=>{
            const response=await fetch(document.body.dataset.base.replace(/archive\/meta-template\/$/,"records/metadata/quality/print")+"?categoryId="+item.categoryId,{headers:{"X-Requested-With":"XMLHttpRequest"}});
            const payload=await response.json();if(!response.ok||payload.code!==0)throw Error(payload.msg||"没有此清单的打印权限");
            print("缺项档案清单",headers,(payload.data||[]).map(row=>[row.archiveCode,row.title,({DRAFT:"草稿",SUBMITTED:"已提交",ARCHIVED:"已归档"})[row.status]||row.status,row.missing.join("、")]),item.name);
        }));$("meta-quality-dialog").showModal();
        if(document.body.dataset.exportArchives==="true")host.append(button("导出这份清单",()=>{window.location.href=document.body.dataset.base.replace(/archive\/meta-template\/$/,"records/metadata/quality/export")+"?categoryId="+item.categoryId;}));
    }
    form.onsubmit=e=>{e.preventDefault();page=1;void refresh();};form.onreset=()=>setTimeout(()=>{page=1;void refresh();},0);
    $("meta-prev").onclick=()=>{if(page>1){page--;void refresh();}};$("meta-next").onclick=()=>{if(page<pages){page++;void refresh();}};
    $("meta-list-export").onclick=()=>{window.location.href=document.body.dataset.base+"export?"+query();};
    $("meta-list-print").onclick=async()=>{
        try{
            const params=query();params.set("pageSize",50);let data=await api("list?"+params),rows=[...data.rows];
            for(let p=2;p<=data.pages;p++){params.set("page",p);rows.push(...(await api("list?"+params)).rows);}
            print("元数据模板清单",["分类编码","分类路径","模板名称","版本","字段数","必填数","唯一数","状态"],rows.map(r=>[r.categoryCode,r.categoryName,r.name,r.version,r.fieldCount,r.requiredCount,r.uniqueCount,states[r.state]]));
        }catch(e){notice("meta-list-feedback",e.message,true);}
    };
    window.addEventListener("meta-saved",()=>void refresh());
    window.addEventListener("meta-selected",async event=>{
        selected=event.detail;const sequence=++selectionRequest;$("meta-selection").hidden=false;
        try{
            const detail=await api(`categories/${selected.categoryId}/detail`);if(sequence!==selectionRequest)return;
            config=detail.config;$("meta-state").textContent=selected.version?(config.enabled?"模板启用":"模板停用：已有绑定版本仍可维护，新建及重新归类暂停使用") : "尚未配置模板";
            if($("meta-state-toggle")){$("meta-state-toggle").textContent=config.enabled?"停用模板":"启用模板";$("meta-state-toggle").disabled=!selected.version||shownVersion!==latestVersion;}
        }catch(e){notice("template-feedback",e.message,true);}
    });
    $("template-category").addEventListener("change",()=>{if(!$("template-category").value)$("meta-selection").hidden=true;});
    const fieldRows=()=>collectFields().map(f=>[f.key,f.label,fieldTypes[f.type],f.required?"是":"否",f.unique?"是":"否"]);
    $("meta-fields-export").onclick=()=>{
        if(dirty&&!window.confirm("导出的是已保存版本，继续？"))return;
        window.location.href=document.body.dataset.base+`categories/${categoryId}/export`+(shownVersion?"?version="+shownVersion:"");
    };
    $("meta-fields-print").onclick=()=>{
        try{print(templateName.value||"元数据字段配置",["字段键","显示名称","类型","必填","唯一"],fieldRows(),dirty?"当前编辑内容（尚未保存）":"模板版本："+shownVersion);}catch(e){notice("template-feedback",e.message,true);}
    };
    $("meta-detail").onclick=()=>void perform(async()=>{
        const detail=await api(`categories/${categoryId}/detail`+(shownVersion?"?version="+shownVersion:""));
        detailTemplate=detail.template;
        const h=$("meta-detail-content");h.replaceChildren(node("p",detail.template.name||"尚未配置"),node("p","当前查看第 "+detail.template.version+" 版；"+(detail.config.enabled?"启用":"停用")),table(["字段键","显示名称","类型","必填","唯一"],detail.template.fields.map(f=>[f.key,f.label,fieldTypes[f.type],f.required?"是":"否",f.unique?"是":"否"])),node("h3","版本记录"),table(["版本","创建人","创建时间","历史关联次数"],detail.history.map(v=>[v.version,v.creator,v.created,v.bindings])));
        $("meta-detail-dialog").showModal();
    });
    $("meta-detail-print").onclick=()=>{if(detailTemplate)print(detailTemplate.name||"元数据模板",["字段键","显示名称","类型","必填","唯一"],detailTemplate.fields.map(f=>[f.key,f.label,fieldTypes[f.type],f.required?"是":"否",f.unique?"是":"否"]),"模板版本："+detailTemplate.version);};
    $("meta-detail-export").onclick=()=>{if(detailTemplate)window.location.href=document.body.dataset.base+`categories/${detailTemplate.categoryId}/export`+(detailTemplate.version?"?version="+detailTemplate.version:"");};
    if($("meta-state-toggle"))$("meta-state-toggle").onclick=()=>{
        if(!config||!discardChanges()||!window.confirm(config.enabled?"停用后暂停新建和重新归类使用此模板，已有档案保留绑定。确认停用？":"确认启用该模板？"))return;
        void perform(async()=>{config=await api(`categories/${categoryId}/state`,{enabled:!config.enabled,expectedVersion:latestVersion,revision:config.revision});await refresh();show(await api(`categories/${categoryId}`),latestVersion);});
    };
    if($("meta-import")){
        $("meta-import").onclick=()=>{if(!discardChanges())return;$("meta-import-form").reset();$("meta-import-form").elements.name.value=templateName.value;notice("meta-import-feedback");$("meta-import-dialog").showModal();};
        $("meta-import-form").onsubmit=e=>{e.preventDefault();void perform(async()=>{
            const data=new FormData(e.target);data.set("expectedVersion",latestVersion);
            const result=await api(`categories/${categoryId}/import`,data);show(result,result.version);$("meta-import-dialog").close();await refresh();notice("template-feedback","已导入并保存第 "+result.version+" 版");
        },"meta-import-feedback");};
    }
    document.querySelectorAll("[data-close]").forEach(b=>b.onclick=()=>{if(!busy)$(b.dataset.close).close();});
    void refresh();
})();
