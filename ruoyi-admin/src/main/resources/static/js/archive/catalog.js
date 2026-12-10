"use strict";

const section = document.body;
const base = section.dataset.base;
const canManage = section.dataset.manage === "true";
const csrf = document.querySelector('meta[name="csrf-token"]').content;
const byId = id => document.getElementById(id);
const form = byId("filters");
const dialog = byId("editor-dialog");
const content = byId("catalog-content");
const kinds = {fond:"全宗", category:"分类", collection:"档案集", folder:"逻辑文件夹"};
const kindIcons = {fond:"fa fa-bank kind-icon", category:"fa fa-folder-o kind-icon", collection:"fa fa-briefcase kind-icon", folder:"fa fa-folder-open-o kind-icon"};
const tabGroups = {
    category: {label:"分类目录", addLabel:"新增目录", printTitle:"档案分类目录", kinds:["fond","category"], defaultKind:"fond"},
    collection: {label:"档案合集", addLabel:"新增合集", printTitle:"档案合集", kinds:["collection","folder"], defaultKind:"collection"}
};
const statuses = {active:"启用", disabled:"停用"};
const state = {rows:[], all:[], tab:"category", mode:"tree", page:1, params:"", request:0, onSave:null, busy:false, loading:false};
const pageSize = 15;
const collapsed = new Set();

function element(tag, text, css) {
    const node = document.createElement(tag);
    if (text !== undefined) node.textContent = text;
    if (css) node.className = css;
    if (tag === "i") node.setAttribute("aria-hidden", "true");
    return node;
}

function button(text, click, css = "") {
    const node = css.includes("tree-toggle") ? element("button",text,"btn btn-default btn-xs tree-toggle") : archiveConfig.actionButton(text,{size:css.includes("small")?"sm":"xs"});
    node.type = "button";
    node.addEventListener("click", click);
    return node;
}

async function request(path, data) {
    const headers = {"X-Requested-With":"XMLHttpRequest"};
    if (csrf) headers["X-CSRF-Token"] = csrf;
    let body = data;
    if (data !== undefined && !(data instanceof FormData)) {
        headers["Content-Type"] = "application/json";
        body = JSON.stringify(data);
    }
    const response = await fetch(base + path, {method:data === undefined ? "GET" : "POST", headers, body});
    const answer = await response.json().catch(() => null);
    if (response.redirected || response.status === 401) throw new Error("会话已过期，请重新登录。");
    if (!response.ok || !answer || answer.code !== 0) throw new Error(answer?.msg || "请求失败，请重试。");
    return answer.data ?? answer.msg;
}

function feedback(text, failed = false) {
    const output = byId("feedback");
    output.textContent = text;
    output.hidden = !text;
    output.classList.toggle("error", failed);
}

function catalogPath(row, index) {
    const parts = [row.name];
    const seen = new Set([row.id]);
    let ancestor = row.parentId;
    while (ancestor !== null && !seen.has(ancestor) && index.has(ancestor)) {
        const parent = index.get(ancestor);
        parts.unshift(parent.name);
        seen.add(ancestor);
        ancestor = parent.parentId;
    }
    return parts.join(" / ");
}

async function load(params = state.params) {
    const sequence = ++state.request;
    state.loading = true;
    content.replaceChildren(element("p","正在读取目录…","empty"));
    byId("pagination").hidden = true;
    byId("export").disabled = true;
    byId("print").disabled = true;
    byId("mode").disabled = true;
    if (canManage) byId("add").disabled = true;
    try {
        const rows = request("entries" + (params ? "?" + params : ""));
        const [visible, all] = await Promise.all([rows, params ? request("entries") : rows]);
        if (sequence !== state.request) return;
        state.rows = visible;
        state.all = all;
        state.params = params;
        state.page = 1;
        state.loading = false;
        byId("mode").disabled = false;
        byId("export").disabled = visible.length === 0;
        byId("print").disabled = visible.length === 0;
        if (canManage) byId("add").disabled = false;
        render();
    } catch (error) {
        if (sequence !== state.request) return;
        state.loading = false;
        const message = element("p",error.message,"empty");
        message.append(" ",button("重试",() => load(params),"small"));
        content.replaceChildren(message);
        for (const key of ["total","active","disabled"]) byId("metric-" + key).textContent = "—";
    }
}

function currentTab() {
    return tabGroups[state.tab] || tabGroups.category;
}

function visibleRows() {
    const allowed = currentTab().kinds;
    return state.rows.filter(row => allowed.includes(row.kind));
}

function buildParams() {
    const params = new URLSearchParams();
    for (const [key,value] of new FormData(form)) if (String(value).trim()) params.set(key,String(value).trim());
    return params.toString();
}

function syncTabUI() {
    const group = currentTab();
    document.querySelectorAll("#catalog-tabs [data-catalog-tab]").forEach(link => {
        const active = link.dataset.catalogTab === state.tab;
        link.parentElement.classList.toggle("active", active);
        link.setAttribute("aria-selected", String(active));
    });
    const kindSelect = byId("catalog-kind");
    const previousKind = kindSelect.value;
    kindSelect.replaceChildren(new Option("全部类型", ""));
    for (const key of group.kinds) kindSelect.add(new Option(kinds[key], key));
    kindSelect.value = group.kinds.includes(previousKind) ? previousKind : "";
    if (canManage && byId("add")) archiveConfig.styleButton(byId("add"), group.addLabel, {size:"sm"});
}

function render() {
    if (state.loading) return;
    const rows = visibleRows();
    const active = rows.filter(row => row.status === "active").length;
    byId("metric-total").textContent = rows.length;
    byId("metric-active").textContent = active;
    byId("metric-disabled").textContent = rows.length - active;
    byId("export").disabled = rows.length === 0;
    byId("print").disabled = rows.length === 0;
    if (window.metaTools) {
        metaTools.chart(byId("catalog-status-chart"),"目录状态",[["启用",active],["停用",rows.length-active]]);
        metaTools.chart(byId("catalog-kind-chart"),"目录类型",currentTab().kinds.map(key=>[kinds[key],rows.filter(row=>row.kind===key).length]));
    }
    const navigation = byId("pagination");
    navigation.replaceChildren();
    navigation.hidden = true;
    if (!rows.length) {
        const message = state.params ? "没有符合条件的记录。" : (state.tab === "collection" ? "暂无档案合集。" : "暂无分类目录。");
        content.replaceChildren(element("p",message,"empty"));
        return;
    }
    if (state.mode === "tree") {
        content.replaceChildren(renderTree(rows));
        return;
    }
    const pages = Math.ceil(rows.length / pageSize);
    if (state.page > pages) state.page = pages;
    const start = (state.page - 1) * pageSize;
    content.replaceChildren(makeTable(rows.slice(start, start + pageSize), true));
    if (pages < 2) return;
    const previous = button("上一页",() => { state.page--; render(); },"small");
    const next = button("下一页",() => { state.page++; render(); },"small");
    previous.disabled = state.page === 1;
    next.disabled = state.page === pages;
    const actions = element("div",undefined,"actions");
    actions.append(previous,next);
    navigation.append(element("span","第 " + state.page + " / " + pages + " 页"),actions);
    navigation.hidden = false;
}

function makeTable(rows, interactive) {
    const table = element("table", undefined, "table table-bordered table-hover config-table");
    const head = table.createTHead().insertRow();
    for (const label of ["名称","编码","类型","目录路径","状态","显示顺序",...(interactive ? ["操作"] : [])]) {
        const header = element("th",label);
        header.scope = "col";
        head.append(header);
    }
    const data = table.createTBody();
    const index = new Map(state.all.map(row => [row.id,row]));
    for (const row of rows) {
        const item = data.insertRow();
        item.insertCell().textContent = row.name;
        item.insertCell().textContent = row.code;
        const kindCell = item.insertCell();
        if (interactive) kindCell.append(element("span",kinds[row.kind],"kind-badge kind-" + row.kind));
        else kindCell.textContent = kinds[row.kind];
        item.insertCell().textContent = catalogPath(row,index);
        const statusCell = item.insertCell();
        if (interactive) statusCell.append(element("span",statuses[row.status],"status " + row.status));
        else statusCell.textContent = statuses[row.status];
        item.insertCell().textContent = row.sortOrder;
        if (interactive) item.insertCell().append(rowActions(row));
    }
    return table;
}

function templateEligible(row) {
    if (section.dataset.templates !== "true" || row.kind !== "category" || row.status !== "active") return false;
    if (state.all.some(child => child.parentId === row.id && child.kind === "category" && child.status === "active")) return false;
    const index = new Map(state.all.map(item => [item.id,item])), seen = new Set([row.id]);
    for (let id = row.parentId; id !== null;) {
        const parent=index.get(id);
        if (!parent || seen.has(id) || parent.status !== "active") return false;
        seen.add(id);id=parent.parentId;
    }
    return true;
}
function rowActions(row) {
    const actions=element("div",undefined,"meta-actions");
    actions.append(button("详情",()=>void openDetails(row.id)));
    if(canManage)actions.append(button("编辑",()=>openEditor(row)));
    if(canManage&&row.status==="active"&&["fond","category"].includes(row.kind))actions.append(button("新增下级",()=>openEditor(null,row.id)));
    if(["collection","folder"].includes(row.kind)&&section.dataset.collections==="true")actions.append(button(canManage?"管理档案":"查看档案",()=>window.archiveCollections.open(row)));
    if(templateEligible(row)) {
        const link=element("a",undefined,"btn btn-primary btn-xs");
        link.append(element("i",undefined,"fa fa-cog"),document.createTextNode(" 配置模板"));
        archiveConfig.styleButton(link,"配置模板",{size:"xs"});
        link.href=section.dataset.templateUrl+"?categoryId="+row.id;
        actions.append(link);
    }
    return actions;
}
function renderTree(rows = visibleRows()) {
    const table=element("table",undefined,"table table-bordered table-hover tree-table config-table");
    const head=table.createTHead().insertRow();
    ["名称","编码","类型","状态","操作"].forEach(text=>head.append(element("th",text)));
    const body=table.createTBody(),visible=new Set(rows.map(row=>row.id)),parents=new Map();
    for(const row of rows) {
        const key=visible.has(row.parentId)?row.parentId:null;
        if(!parents.has(key))parents.set(key,[]);
        parents.get(key).push(row);
    }
    const index=new Map(state.all.map(row=>[row.id,row]));
    function branch(parent,depth) {
        for(const row of parents.get(parent)||[]) {
            const tr=body.insertRow(),cell=tr.insertCell(),name=element("div",undefined,"tree-name");
            name.style.paddingLeft=depth*22+"px";name.title=catalogPath(row,index);
            const children=parents.has(row.id),toggle=button(children?(collapsed.has(row.id)?"▸":"▾"):"",()=>{
                if(collapsed.has(row.id))collapsed.delete(row.id);else collapsed.add(row.id);render();
            },"tree-toggle");
            toggle.disabled=!children;toggle.setAttribute("aria-label",(collapsed.has(row.id)?"展开":"收起")+row.name);
            if(children)toggle.setAttribute("aria-expanded",String(!collapsed.has(row.id)));
            name.append(toggle,element("i",undefined,kindIcons[row.kind]),element("span",row.name));cell.append(name);
            const kindCell=tr.insertCell();kindCell.append(element("span",kinds[row.kind],"kind-badge kind-"+row.kind));
            tr.insertBefore(element("td",row.code,"tree-code"),kindCell);
            const status=tr.insertCell();status.append(element("span",statuses[row.status],"status "+row.status));
            tr.insertCell().append(rowActions(row));
            if(children&&!collapsed.has(row.id))branch(row.id,depth+1);
        }
    }
    branch(null,0);return table;
}

function openDialog(title, parts, submit, label = "保存") {
    byId("dialog-title").textContent = title;
    byId("dialog-content").replaceChildren(...parts);
    byId("dialog-error").hidden = true;
    byId("save").hidden = !submit;
    archiveConfig.styleButton(byId("save"),label);
    state.onSave = submit;
    if (!archiveConfig.isOpen(dialog)) archiveConfig.open(dialog);
}

async function openDetails(id) {
    const loading = element("p","正在读取详情…");
    openDialog("目录详情",[loading]);
    try {
        const row = await request("entries/" + id);
        if (!loading.isConnected || !archiveConfig.isOpen(dialog)) return;
        const index = new Map(state.all.map(item => [item.id,item]));
        const details = element("dl");
        for (const [label,value] of [["名称",row.name],["编码",row.code],["类型",kinds[row.kind]],
            ["目录路径",catalogPath(row,index)],["状态",statuses[row.status]],["显示顺序",row.sortOrder],["备注",row.remark || "—"]]) {
            details.append(element("dt",label),element("dd",value));
        }
        const items = [details];
        if (canManage) {
            const actions = element("div",undefined,"actions");
            actions.append(button("编辑",() => openEditor(row)));
            const active = row.status === "active";
            if (active) actions.append(button("新增下级",() => openEditor(null,row.id)));
            actions.append(button(active ? "停用" : "启用",() => {
                const title = active ? "停用目录" : "启用目录";
                const description = active ? "停用后从新建档案的可选项中移除，历史目录仍保留。"
                    : "启用后，满足条件的分类可用于新建档案。";
                openDialog(title,[element("p",row.name + "。"+description)], async () => {
                    await request("entries",{...row,status:active ? "disabled" : "active"});
                    return active ? "目录已停用。" : "目录已启用。";
                },active ? "确认停用" : "确认启用");
            }));
            items.push(actions);
        }
        if (templateEligible(row)) {
            const link = element("a", "配置元数据模板", "btn btn-primary btn-sm");
            link.href = section.dataset.templateUrl + "?categoryId=" + row.id;
            items.push(link);
        }
        openDialog("目录详情",items);
    } catch (error) { loading.textContent = error.message; }
}

function field(label, control) {
    const wrapper = element("label",label);
    control.classList.add("form-control", "input-sm");
    const required=element("span"," *","text-danger field-required");required.hidden=!control.required;required.setAttribute("aria-hidden","true");
    wrapper.append(required,control);
    return wrapper;
}

function input(type, name, value, maxLength) {
    const control = element("input");
    control.type = type;
    control.name = name;
    control.value = value;
    if (maxLength) control.maxLength = maxLength;
    return control;
}

function openEditor(row, inheritedParent = null) {
    const code = input("text","code",row?.code || "",32);
    code.title = "最多 32 位字母、数字、点、横线或下划线";
    code.pattern = "[A-Za-z0-9_.\\-]+";
    code.required = true;
    const name = input("text","name",row?.name || "",120);
    name.required = true;
    const kind = element("select");
    const inherited = state.all.find(item => item.id === inheritedParent);
    const kindChoices = row ? Object.keys(kinds) : (inherited ? (["fond","category"].includes(inherited.kind) ? ["category"] : ["folder"]) : currentTab().kinds);
    for (const value of kindChoices) kind.add(new Option(kinds[value],value));
    kind.value = row?.kind || (inherited ? (["fond","category"].includes(inherited.kind) ? "category" : "folder") : currentTab().defaultKind);
    kind.disabled = !!row;
    const parent = element("select");
    const parentField = field("上级目录",parent);
    const status = element("select");
    for (const [value,label] of Object.entries(statuses)) status.add(new Option(label,value));
    status.value = row?.status || "active";
    const index = new Map(state.all.map(item => [item.id,item]));
    for (const item of state.all) {
        if (row && (item.id === row.id || item.categoryPath.startsWith(row.categoryPath + "/"))) continue;
        const suffix = item.status === "disabled" ? " · 已停用" : "";
        const choice = new Option(catalogPath(item,index) + "（" + item.code + "）" + suffix,String(item.id));
        choice.dataset.kind = item.kind;
        choice.dataset.status = item.status;
        parent.add(choice);
    }
    parent.add(new Option("请选择上级目录",""),0);
    parent.value = String(row?.parentId ?? inheritedParent ?? "");
    function updateParent() {
        parentField.hidden = kind.value === "fond";
        parent.required = !parentField.hidden;
        parentField.querySelector(".field-required").hidden=!parent.required;
        for (const option of parent.options) {
            option.disabled = option.value !== "" &&
                ((kind.value === "category" && !["fond","category"].includes(option.dataset.kind)) ||
                    (status.value === "active" && option.dataset.status === "disabled"));
        }
        if (parent.selectedOptions[0]?.disabled) parent.value = "";
    }
    kind.addEventListener("change",updateParent);
    status.addEventListener("change",updateParent);
    updateParent();
    const order = input("number","sortOrder",row?.sortOrder ?? 0);
    order.min = "0";
    order.max = "2147483647";
    order.required = true;
    const remark = element("textarea");
    remark.value = row?.remark || "";
    remark.maxLength = 1000;
    const dialogTitle = row
        ? (["collection","folder"].includes(row.kind) ? "编辑合集" : "编辑目录")
        : (inheritedParent ? "新增下级" : currentTab().addLabel);
    openDialog(dialogTitle,
        [field("编码",code),field("名称",name),field("类型",kind),parentField,
            field("状态",status),field("显示顺序",order),field("备注",remark)],
        async () => {
            await request("entries",{id:row?.id,revision:row?.revision,code:code.value,name:name.value,
                kind:kind.value,parentId:kind.value === "fond" || !parent.value ? null : Number(parent.value),
                status:status.value,sortOrder:Number(order.value),remark:remark.value});
            return row ? "已更新。" : "已新增。";
        });
}

function openImport() {
    const file = input("file","file","");
    file.accept = ".xlsx";
    file.required = true;
    openDialog("Excel 导入",[
        element("p","请使用下载的模板。上级记录排在下级之前，遇到错误会撤回本批全部数据。"),
        field("选择目录工作簿",file)
    ],async () => {
        const body = new FormData();
        body.append("file",file.files[0]);
        return request("import",body);
    },"导入");
}

form.addEventListener("submit",event => {
    event.preventDefault();
    feedback("");
    void load(buildParams());
});
byId("clear").addEventListener("click",() => { form.reset(); syncTabUI(); feedback(""); void load(""); });
document.querySelectorAll("#catalog-tabs [data-catalog-tab]").forEach(link => {
    link.addEventListener("click", event => {
        event.preventDefault();
        const nextTab = link.dataset.catalogTab;
        if (!tabGroups[nextTab] || nextTab === state.tab) return;
        state.tab = nextTab;
        state.page = 1;
        const hadKind = !!byId("catalog-kind").value;
        syncTabUI();
        feedback("");
        if (hadKind) void load(buildParams());
        else render();
    });
});
byId("mode").addEventListener("click",event => {
    state.mode = state.mode === "tree" ? "list" : "tree";
    const icon=element("i",undefined,state.mode === "tree" ? "fa fa-list" : "fa fa-sitemap");
    event.currentTarget.replaceChildren(icon,document.createTextNode(state.mode === "tree" ? " 切换列表" : " 切换目录树"));
    event.currentTarget.setAttribute("aria-pressed",String(state.mode === "list"));
    render();
});
byId("export").addEventListener("click",() => {
    const params = new URLSearchParams(state.params);
    if (!params.get("kind")) params.set("group", state.tab);
    location.href = base + "export?" + params.toString();
});
byId("print").addEventListener("click",() => {
    const rows = visibleRows();
    const heading = element("h1",currentTab().printTitle);
    const summary = element("p","共 " + rows.length + " 条 · " + new Date().toLocaleString("zh-CN"));
    byId("print-view").replaceChildren(heading,summary,makeTable(rows,false));
    window.print();
});
if (canManage) {
    byId("add").addEventListener("click",() => openEditor(null));
    byId("import").addEventListener("click",openImport);
}
for (const id of ["cancel-dialog","close-dialog"]) byId(id).addEventListener("click",() => archiveConfig.close(dialog));
dialog.addEventListener("cancel",event => { if (state.busy) event.preventDefault(); });
byId("editor").addEventListener("submit", async event => {
    event.preventDefault();
    if (state.busy || !state.onSave) return;
    state.busy = true;
    const controls = ["save","cancel-dialog","close-dialog"].map(byId);
    for (const control of controls) control.disabled = true;
    const errorBox = byId("dialog-error");
    errorBox.hidden = true;
    try {
        const done = await state.onSave();
        archiveConfig.close(dialog);
        feedback(done);
        await load();
    } catch (error) {
        errorBox.textContent = error.message;
        errorBox.hidden = false;
    } finally {
        state.busy = false;
        for (const control of controls) control.disabled = false;
    }
});
syncTabUI();
void load();
