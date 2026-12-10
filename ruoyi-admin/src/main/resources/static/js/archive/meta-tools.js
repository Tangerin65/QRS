"use strict";
window.metaTools = (() => {
    const node = (tag, text, cls) => { const n = document.createElement(tag); if (text != null) n.textContent = text; if (cls) n.className = cls; if(tag==="i")n.setAttribute("aria-hidden","true"); return n; };
    async function api(path, data) {
        const headers = {"X-Requested-With":"XMLHttpRequest"}; const options = {headers};
        if (data !== undefined) {
            options.method = "POST"; headers["X-CSRF-Token"] = document.querySelector('meta[name="csrf-token"]').content;
            if (data instanceof FormData) options.body = data;
            else { headers["Content-Type"] = "application/json"; options.body = JSON.stringify(data); }
        }
        const response = await fetch(document.body.dataset.base + path, options);
        if (!response.headers.get("Content-Type")?.includes("application/json")) throw Error("登录已失效或当前账号没有操作权限");
        const payload = await response.json();
        if (!response.ok || payload.code !== 0) throw Error(payload.msg || "操作失败，请重试");
        return payload.data;
    }
    function table(headers, rows) {
        const table = node("table", null, "table table-hover config-table"), head = node("thead"), tr = node("tr"), body = node("tbody");
        headers.forEach(h => tr.append(node("th",h))); head.append(tr);
        rows.forEach(values => { const row=node("tr"); values.forEach(v=>row.append(node("td",v))); body.append(row); });
        table.append(head,body); return table;
    }
    function chart(host, title, values) {
        host.replaceChildren(); host.className="meta-chart"; host.setAttribute("role","img");
        host.setAttribute("aria-label",title+"："+values.map(v=>v[0]+v[1]).join("，"));
        const max=Math.max(0,...values.map(v=>Number(v[1])));
        if(!max) {host.append(node("p","当前条件下暂无数据","meta-chart-empty"));return;}
        values.forEach(([name,count],index)=>{
            const row=node("div",null,"meta-chart-row"),track=node("div",null,"meta-chart-track"),fill=node("div",null,"meta-chart-fill");
            fill.style.width=(Number(count)/max*100)+"%";fill.style.background=["#1ab394","#1c84c6","#f8ac59","#23c6c8","#ed5565","#777777"][index%6];
            track.append(fill);row.append(node("span",name),track,node("strong",count));host.append(row);
        });
    }
    function print(title, headers, rows, note="") {
        const preview=window.open("about:blank","_blank"); if(!preview)throw Error("请允许弹出打印预览窗口");
        preview.opener=null; preview.document.write('<!doctype html><html lang="zh-CN"><head><meta charset="utf-8"><title>打印预览</title><style>body{font:14px/1.6 "Microsoft YaHei",sans-serif;color:#172630;margin:28px}table{width:100%;border-collapse:collapse}td,th{border:1px solid #b9c7cf;padding:8px;text-align:left;word-break:break-word}thead{display:table-header-group}tr{break-inside:avoid}button{padding:8px 16px;margin:12px 0}@media print{button{display:none}body{margin:0}@page{size:A4 landscape;margin:15mm}}</style></head><body></body></html>');
        preview.document.close(); preview.document.title=title;
        const b=preview.document.body; b.append(node("h1",title),node("p",note||("共 "+rows.length+" 条，生成时间："+new Date().toLocaleString())));
        const button=node("button","打印");button.onclick=()=>preview.print();b.append(button,table(headers,rows));
    }
    return {node,api,table,chart,print};
})();
