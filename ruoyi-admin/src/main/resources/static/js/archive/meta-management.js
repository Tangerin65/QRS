"use strict";
(() => {
    const {node,api,table,chart,print} = window.metaTools;
    const $ = id => document.getElementById(id), form = $("meta-filters");
    const states = {enabled:"启用",disabled:"停用",empty:"未配置"};
    const canManage = document.body.dataset.manage === "true";
    let page = 1, pages = 1, listRequest = 0, statsRequest = 0;
    const query = () => new URLSearchParams(new FormData(form));
    function notice(id,text="",error=false) {
        $(id).textContent=text; $(id).hidden=!text; $(id).classList.toggle("error",error);
    }
    function button(text,action) {
        const b=archiveConfig.actionButton(text);
        b.onclick=()=>Promise.resolve().then(action).catch(e=>notice(archiveConfig.isOpen("meta-quality-dialog") ? "meta-quality-dialog-feedback" : $("meta-statistics").classList.contains("active") ? "meta-quality-feedback" : "meta-list-feedback",e.message,true));
        return b;
    }
    async function refresh() {
        const sequence=++listRequest,params=query(); params.set("page",page);
        $("meta-prev").disabled=$("meta-next").disabled=true;
        notice("meta-list-feedback","正在读取模板清单…");
        try {
            const result=await api("list?"+params);
            if(sequence!==listRequest)return;
            page=result.page; pages=result.pages; $("meta-list").replaceChildren();
            result.rows.forEach(row=>{
                const tr=node("tr"),category=node("td");
                category.append(node("strong",row.categoryName),node("div",row.categoryCode,"template-note"));
                const count=node("td",row.fieldCount);
                count.title=`必填 ${row.requiredCount} 个，唯一 ${row.uniqueCount} 个`;
                const state=node("td"); state.append(node("span",states[row.state],"status "+row.state));
                tr.append(category,node("td",row.name||"尚未配置"),node("td",row.version?"第 "+row.version+" 版":"—"),count,state);
                const actions=node("td"),box=node("div",null,"meta-actions");
                const link=node("a",canManage?(row.version?"编辑字段":"配置模板"):"查看模板","btn btn-primary btn-xs");
                archiveConfig.styleButton(link,link.textContent,{size:"xs"});
                link.href=document.body.dataset.base+"edit?categoryId="+row.categoryId;
                const history=node("a","历史版本","btn btn-default btn-xs");
                archiveConfig.styleButton(history,history.textContent,{size:"xs"});
                history.href=link.href+"#history";
                box.append(link);
                if(row.version)box.append(history);
                const favorite=button(row.favorite?"取消收藏":"收藏",async()=>{
                    favorite.disabled=true;
                    try { await api(`categories/${row.categoryId}/favorite`,{favorite:!row.favorite}); await refresh(); }
                    finally { favorite.disabled=false; }
                });
                box.append(favorite); actions.append(box); tr.append(actions); $("meta-list").append(tr);
            });
            if(!result.rows.length) {
                const tr=node("tr"),td=node("td","当前条件下暂无分类，请调整条件或在档案分类管理中新增启用的末级分类。","empty");
                td.colSpan=6; tr.append(td); $("meta-list").append(tr);
            }
            $("meta-list-count").textContent=`共 ${result.total} 个分类`;
            $("meta-page").textContent=`第 ${page} / ${pages} 页`;
            $("meta-prev").disabled=page<=1; $("meta-next").disabled=page>=pages;
            notice("meta-list-feedback");
        } catch(e) { if(sequence===listRequest)notice("meta-list-feedback",e.message,true); }
    }
    async function statistics() {
        const sequence=++statsRequest;
        notice("meta-statistics-feedback","正在统计…");
        try {
            const stats=await api("statistics?"+query());
            if(sequence!==statsRequest)return;
            chart($("meta-state-chart"),"模板配置情况",[["启用",stats.states.enabled],["停用",stats.states.disabled],["未配置",stats.states.empty]]);
            chart($("meta-quality-chart"),"档案必填完整性",[["必填完整",stats.complete],["必填缺项",stats.missing],["历史未绑定",stats.legacy]]);
            $("meta-quality-categories").replaceChildren();
            stats.categories.forEach(item=>{
                const tr=node("tr"),action=node("td");
                if(document.body.dataset.queryArchives==="true")action.append(button("查看缺项",()=>quality(item)));
                tr.append(node("td",item.name),node("td",item.total),node("td",item.missing),action);
                $("meta-quality-categories").append(tr);
            });
            if(!stats.categories.length) {
                const tr=node("tr"),td=node("td","当前条件下暂无分类","empty"); td.colSpan=4;tr.append(td);$("meta-quality-categories").append(tr);
            }
            notice("meta-statistics-feedback");
        } catch(e) { if(sequence===statsRequest)notice("meta-statistics-feedback",e.message,true); }
    }
    const qualityUrl=action=>document.body.dataset.base.replace(/archive\/meta-template\/$/,"records/metadata/quality"+action);
    async function report(url) {
        const response=await fetch(url,{headers:{"X-Requested-With":"XMLHttpRequest"}});
        if(!response.headers.get("Content-Type")?.includes("application/json"))throw Error("当前账号没有此清单的访问权限");
        const payload=await response.json();if(!response.ok||payload.code!==0)throw Error(payload.msg||"读取清单失败");
        return payload.data||[];
    }
    const qualityRows=rows=>rows.map(row=>[row.archiveCode,row.title,({DRAFT:"草稿",SUBMITTED:"已提交",ARCHIVED:"已归档"})[row.status]||row.status,row.missing.join("、")]);
    async function quality(item) {
        try {
            notice("meta-quality-feedback"); notice("meta-quality-dialog-feedback");
            const suffix="?categoryId="+item.categoryId,headers=["档号","题名","状态","待补充项目"];
            const rows=qualityRows(await report(qualityUrl("")+suffix)),host=$("meta-quality-content");
            host.replaceChildren(node("p",item.name),table(headers,rows));
            const actions=node("div",null,"actions");
            if(!rows.length)host.append(node("p","未发现必填缺项或未绑定档案。","empty"));
            if(document.body.dataset.printArchives==="true")actions.append(button("打印这份清单",async()=>{
                print("缺项档案清单",headers,qualityRows(await report(qualityUrl("/print")+suffix)),item.name);
            }));
            if(document.body.dataset.exportArchives==="true")actions.append(button("导出这份清单",()=>{location.href=qualityUrl("/export")+suffix;}));
            host.append(actions);archiveConfig.open("meta-quality-dialog");
        } catch(e) { notice("meta-quality-feedback",e.message,true); }
    }
    function reload() { void refresh(); if($("meta-statistics").classList.contains("active"))void statistics(); }
    form.onsubmit=e=>{e.preventDefault();page=1;reload();};
    form.onreset=()=>setTimeout(()=>{page=1;reload();},0);
    $("meta-prev").onclick=()=>{if(page>1){page--;void refresh();}};
    $("meta-next").onclick=()=>{if(page<pages){page++;void refresh();}};
    $("meta-list-export").onclick=()=>{location.href=document.body.dataset.base+"export?"+query();};
    $("meta-list-print").onclick=async()=>{
        try {
            const params=query();params.set("pageSize",50);let data=await api("list?"+params),rows=[...data.rows];
            for(let p=2;p<=data.pages;p++){params.set("page",p);rows.push(...(await api("list?"+params)).rows);}
            print("元数据模板清单",["分类编码","分类路径","模板名称","版本","字段数","必填数","唯一数","状态"],rows.map(r=>[r.categoryCode,r.categoryName,r.name,r.version,r.fieldCount,r.requiredCount,r.uniqueCount,states[r.state]]));
        }catch(e){notice("meta-list-feedback",e.message,true);}
    };
    window.jQuery('#meta-statistics-tab').on('shown.bs.tab',statistics);
    document.querySelectorAll("[data-close]").forEach(b=>b.onclick=()=>archiveConfig.close(b.dataset.close));
    void refresh();
})();
