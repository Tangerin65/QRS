"use strict";
(() => {
    const {api,table,print}=window.metaTools,$=id=>document.getElementById(id);
    let config=null,selection=0;
    const rows=()=>collectFields().map(f=>[f.key,f.label,fieldTypes[f.type],f.required?"是":"否",f.unique?"是":"否"]);
    async function detail() {
        const sequence=++selection;
        try {
            const data=await api(`categories/${categoryId}/detail`);
            if(sequence!==selection)return;
            config=data.config;$("meta-selection").hidden=false;
            $("meta-state").textContent=!latestVersion?"尚未配置":(config.enabled?"已启用":"已停用");
            const host=$("meta-history-content");host.replaceChildren();
            if(!data.history.length)host.append(node("p","暂无版本记录","empty"));
            else {
                const history=table(["版本","创建人","保存时间","历史关联次数","操作"],[]),body=history.tBodies[0];
                data.history.forEach(v=>{
                    const tr=body.insertRow();["第 "+v.version+" 版",v.creator,v.created,v.bindings].forEach(value=>tr.append(node("td",value)));
                    const td=node("td"),view=button(Number(v.version)===latestVersion?"查看当前版":"查看此版本",()=>{
                        version.value=String(v.version);version.dispatchEvent(new Event("change"));
                        window.jQuery('a[href="#template-fields-panel"]').tab("show");
                    });
                    td.append(view);tr.append(td);
                });
                host.append(history);
            }
            if($("meta-state-toggle"))archiveConfig.styleButton($("meta-state-toggle"),config.enabled?"停用模板":"启用模板");
            updateControls();
        } catch(e) { feedback("template-feedback",e.message,true); }
    }
    window.addEventListener("meta-selected",()=>void detail());
    category.addEventListener("change",()=>{if(!category.value){$("meta-selection").hidden=true;$("meta-state").textContent="";}});
    $("meta-fields-export").onclick=()=>{
        if(dirty&&!window.confirm("导出的是已保存版本，继续？"))return;
        location.href=document.body.dataset.base+`categories/${categoryId}/export`+(shownVersion?"?version="+shownVersion:"");
    };
    $("meta-fields-print").onclick=()=>{
        try { print(templateName.value||"元数据字段配置",["字段标识","字段名称","类型","必填","唯一"],rows(),dirty?"当前编辑内容（尚未保存）":"模板版本："+shownVersion); }
        catch(e) { feedback("template-feedback",e.message,true); }
    };
    if($("meta-state-toggle"))$("meta-state-toggle").onclick=()=>{
        if(!config||!discardChanges()||!window.confirm(config.enabled?"停用后暂停新建和重新归类使用，已有档案保留绑定。确认停用？":"确认启用模板？"))return;
        void perform(async()=>{
            await api(`categories/${categoryId}/state`,{enabled:!config.enabled,expectedVersion:latestVersion,revision:config.revision});
            show(await api(`categories/${categoryId}`),latestVersion);
        });
    };
    if($("meta-import")) {
        $("meta-import").onclick=()=>{
            if(!discardChanges())return;
            $("meta-import-form").reset();$("meta-import-form").elements.name.value=templateName.value;
            feedback("meta-import-feedback");archiveConfig.open("meta-import-dialog");
        };
        $("meta-import-form").onsubmit=e=>{
            e.preventDefault();void perform(async()=>{
                const data=new FormData(e.target);data.set("expectedVersion",latestVersion);
                const result=await api(`categories/${categoryId}/import`,data);
                show(result,result.version);archiveConfig.close("meta-import-dialog");
                feedback("template-feedback","已导入并保存第 "+result.version+" 版");
            },"meta-import-feedback");
        };
    }
    document.querySelectorAll("[data-close]").forEach(b=>b.onclick=()=>{if(!busy)archiveConfig.close(b.dataset.close);});
    document.querySelectorAll(".config-modal").forEach(modal=>modal.addEventListener("cancel",e=>{if(busy)e.preventDefault();}));
    if(location.hash==="#history")window.jQuery('#template-history-tab').tab("show");
})();
