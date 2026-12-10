"use strict";
window.archiveConfig = (() => {
    const closing = new WeakSet();
    const focusTargets = new WeakMap();
    const target = value => typeof value === "string" ? document.getElementById(value) : value;
    function appearance(label) {
        label=label.replace(/^确认/,"");
        if (/^(新增|新建|配置分类)/.test(label)) return ["success","plus"];
        if (/^下载.*模板$/.test(label)) return ["default","file-excel-o"];
        if (/^加入/.test(label)) return ["success","plus"];
        if (/^移出/.test(label)) return ["warning","minus"];
        if (/^导入/.test(label)) return ["info","upload"];
        if (/^导出/.test(label)) return ["warning","download"];
        if (/^打印/.test(label)) return ["default","print"];
        if (/统计/.test(label)) return ["info","bar-chart"];
        if (/^(查询|搜索)/.test(label)) return ["primary","search"];
        if (/^重置/.test(label)) return ["warning","refresh"];
        if (/^(保存|校验并保存|提交)/.test(label)) return ["primary","save"];
        if (/^(返回|上一页)/.test(label)) return ["default","arrow-left"];
        if (/^下一页/.test(label)) return ["default","arrow-right"];
        if (/^(详情|查看)/.test(label)) return ["info","eye"];
        if (/^(编辑|修改|配置.*模板)/.test(label)) return ["success","edit"];
        if (/^历史版本/.test(label)) return ["default","history"];
        if (/^停用/.test(label)) return ["warning","pause"];
        if (/^启用/.test(label)) return ["success","play"];
        if (/^移除/.test(label)) return ["danger","trash"];
        if (label==="执行恢复") return ["warning","undo"];
        if (/^(撤销|申请恢复)/.test(label)) return ["warning","undo"];
        if (/^(核准|校验|复检)/.test(label)) return ["info","check-circle-o"];
        if (/^(刷新|重新读取)/.test(label)) return ["default","refresh"];
        if (/收藏/.test(label)) return ["default",label.startsWith("取消")?"star":"star-o"];
        if (label==="上移" || label==="下移") return ["default",label==="上移"?"arrow-up":"arrow-down"];
        if (label==="管理档案" || label==="查看档案" || label==="档案成员") return ["primary","folder-open"];
        if (label==="标记已读") return ["default","check"];
        if (label==="生成期限提醒") return ["info","bell-o"];
        return ["default",null];
    }
    function styleButton(control,label=control.textContent.trim(),options={}) {
        const [tone,icon]=appearance(label),extra=[...control.classList].filter(c=>c!=="btn"&&!/^btn-(default|primary|success|info|warning|danger|xs|sm|lg|rounded)$/.test(c));
        control.className=["btn","btn-"+(options.tone||tone),"btn-"+(options.size||"sm"),...extra].join(" ");
        if(control.closest(".config-filters"))control.classList.add("btn-rounded");
        control.replaceChildren();
        if(options.icon||icon){const i=document.createElement("i");i.className="fa fa-"+(options.icon||icon);i.setAttribute("aria-hidden","true");control.append(i,document.createTextNode(" "));}
        control.append(document.createTextNode(label));return control;
    }
    function actionButton(label,options={}) {
        const control=document.createElement("button");control.type="button";return styleButton(control,label,{size:"xs",...options});
    }
    document.querySelectorAll(".config-toolbar > button,.config-toolbar > a,.config-filters button,.template-toolbar > button,.editor-footer button,.editor-footer a,.config-heading a,.config-modal .modal-footer button,.config-pagination > button").forEach(control=>styleButton(control));
    // 若依默认拦截回车提交；筛选表单单独支持回车查询。
    document.querySelectorAll("form.config-filters,.search-collapse form").forEach(form=>form.addEventListener("keydown",event=>{
        if(event.key!=="Enter"||event.isComposing||event.repeat||!(event.target instanceof HTMLInputElement))return;
        if(!["text","search","number","date","datetime-local"].includes(event.target.type))return;
        const submit=form.querySelector('button[type="submit"]');
        if(submit&&!submit.disabled){event.preventDefault();form.requestSubmit(submit);}
    }));
    document.querySelectorAll('a[data-toggle="tab"]').forEach(tab=>tab.setAttribute("aria-selected",String(tab.parentElement.classList.contains("active"))));
    $('a[data-toggle="tab"]').on("shown.bs.tab.archiveConfig",event=>{
        const group=event.target.closest('[role="tablist"]');
        if(group)group.querySelectorAll('a[data-toggle="tab"]').forEach(tab=>tab.setAttribute("aria-selected",String(tab===event.target)));
    });
    document.querySelectorAll(".config-modal").forEach(modal => {
        $(modal).on("hide.bs.modal", event => {
            if (!closing.has(modal) && !modal.dispatchEvent(new Event("cancel", {cancelable:true}))) event.preventDefault();
        });
        $(modal).on("hidden.bs.modal",()=>{
            const control=focusTargets.get(modal);focusTargets.delete(modal);
            if(control?.isConnected&&!control.disabled)control.focus({preventScroll:true});
        });
    });
    return {
        styleButton,actionButton,
        open(value) { const modal=target(value);if(!$(modal).data("bs.modal")?.isShown)focusTargets.set(modal,document.activeElement);$(modal).modal({backdrop:"static",keyboard:true}); },
        close(value) { const modal=target(value); closing.add(modal); $(modal).modal("hide"); closing.delete(modal); },
        isOpen(value) {
            const modal=target(value),instance=$(modal).data("bs.modal");
            // show 状态先于淡入动画生效，快速响应也应能填入刚打开的弹窗。
            return instance ? instance.isShown === true : modal.classList.contains("in");
        }
    };
})();
