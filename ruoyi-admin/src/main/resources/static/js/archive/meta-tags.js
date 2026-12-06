"use strict";
(()=>{
    const {node,api,table,chart,print}=window.metaTools,$=id=>document.getElementById(id),canManage=document.body.dataset.manage==="true";
    const colors={green:"绿色",blue:"蓝色",orange:"橙色",purple:"紫色",red:"红色",gray:"灰色"};
    const filters=$("tag-filters"),form=$("tag-form");let rows=[],page=1,editing=null,detailIndex=0,busy=false,sequence=0;
    function feedback(id,text="",error=false){$(id).textContent=text;$(id).hidden=!text;$(id).classList.toggle("error",error);}
    const query=()=>{const p=new URLSearchParams(new FormData(filters));if(!p.get("enabled"))p.delete("enabled");return p;};
    function action(text,run){const b=archiveConfig.actionButton(text);b.onclick=()=>{if(!busy)Promise.resolve(run()).catch(e=>feedback("tag-feedback",e.message,true));};return b;}
    async function load(){
        const n=++sequence;feedback("tag-feedback","正在读取标签…");
        try{const data=await api("tags/list?"+query());if(n!==sequence)return;
            rows=data;const sort=filters.elements.sort.value;
            rows.sort((a,b)=>sort==="state"?Number(b.enabled)-Number(a.enabled)||a.name.localeCompare(b.name,"zh-CN"):(sort==="nameDesc"?-1:1)*a.name.localeCompare(b.name,"zh-CN"));
            render();feedback("tag-feedback");
        }catch(e){if(n===sequence)feedback("tag-feedback",e.message,true);}
    }
    function values(row){return [row.name,colors[row.color],row.enabled?"启用":"停用"];}
    function render(){
        const pages=Math.max(1,Math.ceil(rows.length/10));page=Math.min(page,pages);$("tag-list").replaceChildren();
        rows.slice((page-1)*10,page*10).forEach(row=>{
            const tr=node("tr"),name=node("td"),tag=node("span",row.name,"meta-tag");tag.dataset.color=row.color;name.append(tag);
            const actions=node("td"),box=node("div",null,"meta-actions");
            box.append(action("详情",()=>{detailIndex=rows.indexOf(row);showDetail();archiveConfig.open("tag-detail-dialog");}));
            if(canManage)box.append(action("修改",()=>open(row)),action(row.enabled?"停用":"启用",async()=>{
                if(!window.confirm(row.enabled?"确认停用标签？已有档案保留关联。":"确认启用标签？"))return;
                busy=true;try{await api("tags/save",{...row,enabled:!row.enabled});await load();}finally{busy=false;}
            }));
            actions.append(box);tr.append(name,node("td",colors[row.color]),node("td",row.enabled?"启用":"停用"),actions);$("tag-list").append(tr);
        });
        if(!rows.length){const tr=node("tr"),td=node("td","当前条件下暂无标签","empty");td.colSpan=4;tr.append(td);$("tag-list").append(tr);}
        $("tag-count").textContent=`共 ${rows.length} 个标签`;$("tag-page").textContent=`第 ${page} / ${pages} 页`;$("tag-prev").disabled=page===1;$("tag-next").disabled=page===pages;
        chart($("tag-state-chart"),"标签状态分布",[["启用",rows.filter(r=>r.enabled).length],["停用",rows.filter(r=>!r.enabled).length]]);
        chart($("tag-color-chart"),"标签颜色分布",Object.entries(colors).map(([color,label])=>[label,rows.filter(r=>r.color===color).length]));
    }
    function open(row){editing=row;form.reset();if(row){form.elements.name.value=row.name;form.elements.color.value=row.color;form.elements.enabled.value=String(row.enabled);}$("tag-dialog-title").textContent=row?"修改标签":"新增标签";feedback("tag-form-feedback");archiveConfig.open("tag-dialog");}
    function showDetail(){
        const row=rows[detailIndex];$("tag-detail-content").replaceChildren(table(["项目","内容"],[["名称",row.name],["颜色",colors[row.color]],["状态",row.enabled?"启用":"停用"],["修订号",row.revision]]));
        $("tag-first").disabled=$("tag-before").disabled=detailIndex===0;$("tag-last").disabled=$("tag-after").disabled=detailIndex===rows.length-1;
    }
    filters.onsubmit=e=>{e.preventDefault();page=1;void load();};filters.onreset=()=>setTimeout(()=>{page=1;void load();},0);
    $("tag-prev").onclick=()=>{page--;render();};$("tag-next").onclick=()=>{page++;render();};
    $("tag-export").onclick=()=>window.location.href=document.body.dataset.base+"tags/export?"+query();
    $("tag-print").onclick=()=>{try{print("档案标签清单",["标签名称","颜色","状态"],rows.map(values));}catch(e){feedback("tag-feedback",e.message,true);}};
    $("tag-first").onclick=()=>{detailIndex=0;showDetail();};$("tag-last").onclick=()=>{detailIndex=rows.length-1;showDetail();};$("tag-before").onclick=()=>{detailIndex--;showDetail();};$("tag-after").onclick=()=>{detailIndex++;showDetail();};
    $("tag-detail-print").onclick=()=>print("档案标签详情",["标签名称","颜色","状态"],[values(rows[detailIndex])]);
    $("tag-detail-export").onclick=()=>window.location.href=document.body.dataset.base+"tags/export?tagId="+rows[detailIndex].id;
    if(canManage){
        $("tag-add").onclick=()=>{if(!busy)open(null);};
        form.onsubmit=async e=>{e.preventDefault();if(busy)return;busy=true;form.querySelector('[type=submit]').disabled=true;
            try{await api("tags/save",{id:editing?.id||null,revision:editing?.revision??null,name:form.elements.name.value,color:form.elements.color.value,enabled:form.elements.enabled.value==="true"});archiveConfig.close("tag-dialog");await load();}catch(e){feedback("tag-form-feedback",e.message,true);}finally{busy=false;form.querySelector('[type=submit]').disabled=false;}
        };
        $("tag-import-open").onclick=()=>{if(busy)return;$("tag-import-form").reset();feedback("tag-import-feedback");archiveConfig.open("tag-import-dialog");};
        $("tag-import-form").onsubmit=async e=>{e.preventDefault();if(busy)return;busy=true;e.target.querySelector('[type=submit]').disabled=true;
            try{const count=await api("tags/import",new FormData(e.target));archiveConfig.close("tag-import-dialog");await load();feedback("tag-feedback","已导入 "+count+" 个标签");}catch(e){feedback("tag-import-feedback",e.message,true);}finally{busy=false;e.target.querySelector('[type=submit]').disabled=false;}
        };
    }
    document.querySelectorAll(".config-modal").forEach(modal=>modal.addEventListener("cancel",e=>{if(busy)e.preventDefault();}));
    document.querySelectorAll("[data-close]").forEach(b=>b.onclick=()=>{if(!busy)archiveConfig.close(b.dataset.close);});void load();
})();
