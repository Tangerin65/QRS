"use strict";
window.archiveCollections=(()=>{
    const {node,api,print}=window.metaTools,$=id=>document.getElementById(id),form=$("collection-filter");
    const canManage=document.body.dataset.manage==="true";let collection=null,page=1,pages=1,request=0,busy=false;const selected=new Set(),paths=new Map();
    const query=()=>new URLSearchParams(new FormData(form));
    function notice(message="",failed=false){$("collection-feedback").textContent=message;$("collection-feedback").hidden=!message;$("collection-feedback").classList.toggle("error",failed);}
    function syncTabs(){
        const adding=form.elements.candidates.value==="true";
        document.querySelectorAll("#collection-tabs [data-candidates]").forEach(link=>{
            const active=(link.dataset.candidates==="true")===adding;
            link.parentElement.classList.toggle("active",active);
            link.setAttribute("aria-selected",String(active));
        });
    }
    function controls(){const adding=form.elements.candidates.value==="true";
        syncTabs();
        if($("collection-change")){archiveConfig.styleButton($("collection-change"),(adding?"加入合集":"移出合集")+(selected.size?"（"+selected.size+"）":""));$("collection-change").disabled=busy||selected.size===0;}
        for(const id of ["collection-export","collection-print"])if($(id))$(id).hidden=adding;
    }
    async function load(){
        const sequence=++request,params=query();params.set("page",page);selected.clear();controls();notice("正在读取…");
        $("collection-prev").disabled=$("collection-next").disabled=true;
        try{const data=await api(`collections/${collection.id}/members?`+params);if(sequence!==request)return;page=data.page;pages=data.pages;const host=$("collection-rows");host.replaceChildren();
            for(const row of data.rows){const tr=node("tr");if(canManage){const td=node("td"),check=node("input");check.type="checkbox";check.setAttribute("aria-label","选择档案 "+row.archive_id);check.onchange=()=>{if(check.checked)selected.add(Number(row.archive_id));else selected.delete(Number(row.archive_id));controls();};td.append(check);tr.append(td);}
                [row.archive_code,row.title,paths.get(String(row.category_id))||row.category_name,String(row.forming_date||"")].forEach(v=>tr.append(node("td",v)));host.append(tr);}
            if(!data.rows.length){const tr=node("tr"),td=node("td",form.elements.candidates.value==="true"?"暂无可添加的已归档档案":"暂无已收录档案","empty");td.colSpan=canManage?5:4;tr.append(td);host.append(tr);}
            $("collection-count").textContent="共 "+data.total+" 份";$("collection-page").textContent=`第 ${page} / ${pages} 页`;$("collection-prev").disabled=page<=1;$("collection-next").disabled=page>=pages;notice();
        }catch(e){if(sequence===request)notice(e.message,true);}
    }
    async function open(row){collection=row;page=1;form.reset();form.elements.candidates.value="false";selected.clear();notice();$("collection-title").textContent="合集内档案："+row.name;controls();archiveConfig.open("collection-dialog");
        try{const nodes=await api("entries"),index=new Map(nodes.map(n=>[n.id,n]));paths.clear();form.elements.categoryId.replaceChildren(new Option("全部",""));
            for(const n of nodes.filter(n=>n.kind==="category")){let parts=[n.name],parent=n.parentId;const seen=new Set([n.id]);while(parent!=null&&index.has(parent)&&!seen.has(parent)){seen.add(parent);const p=index.get(parent);parts.unshift(p.name);parent=p.parentId;}const path=parts.join(" / ");paths.set(String(n.id),path);form.elements.categoryId.add(new Option(path,String(n.id)));}
            await load();
        }catch(e){notice(e.message,true);}
    }
    form.onsubmit=e=>{e.preventDefault();page=1;void load();};
    document.querySelectorAll("#collection-tabs [data-candidates]").forEach(link=>{
        link.onclick=e=>{
            e.preventDefault();
            if(busy)return;
            const target=link.dataset.candidates==="true"?"true":"false";
            if(form.elements.candidates.value===target)return;
            form.elements.candidates.value=target;
            page=1;
            void load();
        };
    });
    $("collection-prev").onclick=()=>{page--;void load();};$("collection-next").onclick=()=>{page++;void load();};
    if($("collection-change"))$("collection-change").onclick=async()=>{
        if(busy||!selected.size)return;const adding=form.elements.candidates.value==="true";
        if(!adding&&!window.confirm("仅从当前合集移出，原档案仍保留。确认移出？"))return;
        busy=true;controls();try{const count=await api(`collections/${collection.id}/members`+(adding?"":"/remove"),{archiveIds:[...selected]});form.elements.candidates.value="false";page=1;await load();notice((adding?"已加入合集 ":"已移出合集 ")+count+" 份档案");}catch(e){notice(e.message,true);}finally{busy=false;controls();}
    };
    if($("collection-export"))$("collection-export").onclick=()=>{location.href=document.body.dataset.base+`collections/${collection.id}/export?`+query();};
    if($("collection-print"))$("collection-print").onclick=async()=>{try{const rows=await api(`collections/${collection.id}/print?`+query());print(collection.name,["档号","题名","分类","形成日期"],rows.map(r=>[r.archive_code,r.title,paths.get(String(r.category_id))||r.category_name,r.forming_date]));}catch(e){notice(e.message,true);}};
    document.querySelectorAll('[data-collection-close]').forEach(b=>b.onclick=()=>{if(!busy){request++;archiveConfig.close("collection-dialog");}});$("collection-dialog").addEventListener("cancel",e=>{if(busy)e.preventDefault();else request++;});
    return {open};
})();
