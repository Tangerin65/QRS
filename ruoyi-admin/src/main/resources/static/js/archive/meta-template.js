"use strict";

const byId = id => document.getElementById(id);
const category = byId("template-category");
const version = byId("template-version");
const reload = byId("template-reload");
const editor = byId("template-editor");
const fieldList = byId("template-fields");
const previewFields = byId("preview-fields");
const templateName = byId("template-name");
const add = byId("template-add");
const save = byId("template-save");
const previewButton = byId("preview-validate");
const content = byId("template-content");
const canManage = document.body.dataset.manage === "true";
const fieldTypes = {text: "文本", number: "数字", date: "日期"};

let categoryId = "";
let latestVersion = 0;
let shownVersion = 0;
let busy = false;
let dirty = false;
let savedDefinition = "";

function node(tag, text, className) {
    const element = document.createElement(tag);
    if (text !== undefined && text !== null) element.textContent = text;
    if (className) element.className = className;
    return element;
}

function label(text, input, className) {
    const wrapper = node("label", text, className);
    wrapper.append(input);
    return wrapper;
}

function button(text, onClick) {
    const control = archiveConfig.actionButton(text);
    control.type = "button";
    control.addEventListener("click", onClick);
    return control;
}

function feedback(id, text = "", failed = false) {
    const message = byId(id);
    message.hidden = !text;
    message.textContent = text;
    message.classList.toggle("error", failed);
}

async function request(path, data) {
    const headers = {"X-Requested-With": "XMLHttpRequest"};
    const options = {headers};
    if (data !== undefined) {
        options.method = "POST";
        headers["Content-Type"] = "application/json";
        headers["X-CSRF-Token"] = document.querySelector('meta[name="csrf-token"]').content;
        options.body = JSON.stringify(data);
    }
    const response = await fetch(document.body.dataset.base + path, options);
    if (!response.headers.get("Content-Type")?.includes("application/json")) {
        throw new Error("无法读取模板，请确认登录状态和操作权限");
    }
    const result = await response.json();
    if (!response.ok || result.code !== 0) throw new Error(result.msg || "操作失败");
    return result.data;
}

function updateControls() {
    const editable = canManage && shownVersion === latestVersion;
    category.disabled = busy;
    version.disabled = busy || latestVersion === 0;
    reload.disabled = busy || !categoryId;
    byId("template-editable").disabled = busy || !editable;
    content.classList.toggle("template-readonly", !editable);
    if (add) add.disabled = busy || !editable || fieldList.children.length >= 100;
    if (save) {
        save.hidden = !editable || !categoryId;
        save.disabled = busy || !dirty;
        archiveConfig.styleButton(save,latestVersion === 0 ? "保存模板" : "保存为第 " + (latestVersion + 1) + " 版");
    }
    previewButton.disabled = busy;
    byId("template-save-note").textContent = !canManage ? "只读" : shownVersion < latestVersion ? "历史版本只读" : dirty ? "有未保存修改" : "";
    if (byId("meta-import")) byId("meta-import").disabled = busy || shownVersion !== latestVersion;
    if (byId("meta-state-toggle")) byId("meta-state-toggle").disabled = busy || !shownVersion || shownVersion !== latestVersion;
}

async function perform(action, feedbackId = "template-feedback") {
    if (busy) return;
    busy = true;
    feedback(feedbackId);
    updateControls();
    try {
        await action();
    } catch (error) {
        feedback(feedbackId, error.message, true);
    } finally {
        busy = false;
        category.value = categoryId;
        version.value = String(shownVersion);
        updateControls();
    }
}

function collectFields() {
    return Array.from(fieldList.children, row => ({
        key: row.querySelector('[name="key"]').value.trim(),
        label: row.querySelector('[name="label"]').value.trim(),
        type: row.querySelector('[name="type"]').value,
        required: row.querySelector('[name="required"]').checked,
        unique: row.querySelector('[name="unique"]').checked
    }));
}

function buildField(field) {
    const row=node("tr",null,"template-field");
    row.append(node("td","","template-field-number"));
    function textInput(name,value,maxLength,title) {
        const input=node("input",null,"form-control input-sm");
        input.name=name; input.value=value; input.maxLength=maxLength; input.required=true;
        input.setAttribute("aria-label",title);
        if(name==="unique")input.title="同一分类内不可重复，空值除外";
        const cell=node("td");cell.append(input);row.append(cell);return input;
    }
    textInput("label",field.label,120,"字段名称").placeholder="例如：合同编号";
    const key=textInput("key",field.key,32,"字段标识");
    key.placeholder="例如：contract_no";key.pattern="[A-Za-z][A-Za-z0-9_]{0,31}";
    key.title="字母开头，最多32位字母、数字或下划线";
    const type=node("select",null,"form-control input-sm");type.name="type";type.setAttribute("aria-label","字段类型");
    for(const [value,text] of Object.entries(fieldTypes))type.add(new Option(text,value));
    type.value=field.type;const typeCell=node("td");typeCell.append(type);row.append(typeCell);
    for(const [name,title] of [["required","必填"],["unique","唯一"]]) {
        const input=node("input");input.type="checkbox";input.name=name;input.checked=!!field[name];input.setAttribute("aria-label",title);
        if(name==="unique")input.title="同一分类内不可重复，空值除外";
        const cell=node("td",null,"field-check");cell.append(input);row.append(cell);
    }
    const cell=node("td"),actions=node("div",null,"template-field-actions");
    if(canManage) {
        const up=button("上移",()=>{row.previousElementSibling?.before(row);markEdited();});up.dataset.move="up";
        const down=button("下移",()=>{row.nextElementSibling?.after(row);markEdited();});down.dataset.move="down";
        actions.append(up,down,button("移除",()=>{row.remove();markEdited();}));
    }
    cell.append(actions);row.append(cell);return row;
}

function renderPreview() {
    // 使用编辑区当前的字段配置生成预览，未保存的调整也会立即显示。
    const fields = collectFields();
    previewFields.replaceChildren();
    for (const [index, field] of fields.entries()) {
        const row = fieldList.children[index];
        row.querySelector(".template-field-number").textContent = String(index + 1);
        if (canManage) {
            row.querySelector('[data-move="up"]').disabled = index === 0;
            row.querySelector('[data-move="down"]').disabled = index === fields.length - 1;
        }
        const input = node("input", null, "form-control input-sm");
        input.type = field.type;
        input.dataset.key = field.key;
        input.required = field.required;
        if (field.type === "text") input.maxLength = 1000;
        if (field.type === "number") input.step = "any";
        const wrapper = node("div");
        const title = label("", input);
        const caption = node("span", field.label || "字段 " + (index + 1));
        if (field.required) caption.append(" ", node("span", "必填", "preview-required"));
        if (field.unique) caption.append(" ", node("span", "唯一", "template-note"));
        title.prepend(caption);
        const error = node("p", "", "preview-error");
        error.id = "field-error-" + index;
        error.hidden = true;
        input.setAttribute("aria-describedby", error.id);
        wrapper.append(title, error);
        previewFields.append(wrapper);
    }
    byId("preview-empty").textContent = fields.length ? "" : "暂无配置字段。";
    byId("preview-empty").hidden = fields.length > 0;
    previewButton.hidden = fields.length === 0;
    feedback("preview-feedback");
    byId("template-fields-empty").hidden = fields.length > 0;
    byId("template-field-count").textContent = "共 " + fields.length + " 个字段";
}

function markEdited(event) {
    dirty = JSON.stringify({name: templateName.value.trim(), fields: collectFields()}) !== savedDefinition;
    if (event?.target !== templateName) renderPreview();
    updateControls();
}

function show(template, newest) {
    categoryId = String(template.categoryId);
    category.value = categoryId;
    // 查看旧版时保留最新版本号，用于版本下拉和可编辑状态判断。
    latestVersion = newest;
    shownVersion = template.version;
    version.value = String(shownVersion);
    version.replaceChildren();
    if (newest === 0) version.add(new Option("未保存", "0"));
    for (let i = newest; i >= 1; i--) {
        version.add(new Option("第 " + i + " 版" + (i === newest ? "（当前）" : "（历史，只读）"), String(i)));
    }
    version.value = String(shownVersion);
    templateName.value = template.name;
    fieldList.replaceChildren(...template.fields.map(buildField));
    content.hidden = false;
    byId("template-empty").hidden = true;
    dirty = false;
    savedDefinition = JSON.stringify({name: templateName.value.trim(), fields: collectFields()});
    renderPreview();
    window.dispatchEvent(new CustomEvent("meta-selected", {detail: template}));
}

function discardChanges() {
    return !dirty || window.confirm("当前修改尚未保存，放弃修改？");
}

function loadLatest(selected) {
    return perform(async () => {
        if (!selected) {
            categoryId = "";
            latestVersion = shownVersion = 0;
            dirty = false;
            content.hidden = true;
            byId("template-empty").hidden = false;
            version.replaceChildren(new Option("未保存", "0"));
            return;
        }
        // 下拉项的值是分类 ID，未指定版本时后端返回该分类的最新模板。
        const template = await request("categories/" + selected);
        show(template, template.version);
    });
}

category.addEventListener("change", () => {
    if (discardChanges()) void loadLatest(category.value);
    else category.value = categoryId;
});

version.addEventListener("change", () => {
    if (!discardChanges()) {
        version.value = String(shownVersion);
        return;
    }
    const selected = version.value;
    void perform(async () => {
        const template = await request("categories/" + categoryId + "?version=" + selected);
        show(template, latestVersion);
    });
});

reload.addEventListener("click", () => {
    if (discardChanges()) void loadLatest(categoryId);
});

if (canManage) {
    add.addEventListener("click", () => {
        const row = buildField({key: "", label: "", type: "text", required: false});
        fieldList.append(row);
        markEdited();
        row.querySelector("input").focus();
    });
    editor.addEventListener("input", markEdited);
    editor.addEventListener("submit", event => {
        event.preventDefault();
        if (shownVersion !== latestVersion || !dirty || busy) return;
        void perform(async () => {
            // 保存配置与试填校验使用不同请求，试填内容不写入档案。
            const template = await request("categories/" + categoryId, {
                expectedVersion: latestVersion,
                name: templateName.value,
                fields: collectFields()
            });
            show(template, template.version);
            feedback("template-feedback", "已保存第 " + template.version + " 版");
            window.dispatchEvent(new Event("meta-saved"));
        });
    });
}

byId("template-preview").addEventListener("submit", event => {
    event.preventDefault();
    void perform(async () => {
        const inputs = Array.from(previewFields.querySelectorAll("input"));
        const values = Object.fromEntries(inputs.map(input => [input.dataset.key, input.value]));
        const errors = await request("categories/" + categoryId + "/validate", {fields: collectFields(), values});
        let failed = false;
        for (const input of inputs) {
            const message = byId(input.getAttribute("aria-describedby"));
            message.textContent = Object.hasOwn(errors, input.dataset.key) ? errors[input.dataset.key] : "";
            // 浏览器可能把无法解析的输入读成空字符串，用 badInput 区分无效输入和留空。
            if (input.validity.badInput) {
                message.textContent = input.type === "date" ? "请输入有效日期" : "请输入有效数字";
            }
            message.hidden = !message.textContent;
            failed ||= !message.hidden;
            input.setAttribute("aria-invalid", String(!message.hidden));
        }
        feedback("preview-feedback", failed ? "请检查标出的字段" : "校验通过", failed);
    }, "preview-feedback");
});

window.addEventListener("beforeunload", event => {
    if (dirty) { event.preventDefault(); event.returnValue = ""; }
});
document.querySelectorAll(".editor-leave").forEach(link => link.addEventListener("click", event => {
    if (!discardChanges()) event.preventDefault(); else dirty = false;
}));
const initialCategory = new URLSearchParams(location.search).get("categoryId");
if (initialCategory && Array.from(category.options).some(option => option.value === initialCategory)) {
    category.value = initialCategory;
    void loadLatest(initialCategory);
} else if (initialCategory) {
    feedback("template-feedback", "该分类已停用、不是末级分类或当前账号无权访问，请重新选择。", true);
}
