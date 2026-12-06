const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

function reader(pages) {
    const images = [], controls = new Map();
    let printed = 0;
    function element() {
        return { events: {}, disabled: true, value: '',
            on(event, fn) { this.events[event] = fn; return this; },
            prop(name, value) { this[name] = value; return this; },
            text(value) { this.value = value; return this; },
            attr(name, value) { this[name] = value; return this; },
            appendTo() { images.push(this); return this; } };
    }
    const $ = selector => {
        if (typeof selector === 'function') return selector();
        if (selector.startsWith('<img')) return element();
        if (!controls.has(selector)) controls.set(selector, element());
        return controls.get(selector);
    };
    vm.runInNewContext(fs.readFileSync(path.join(__dirname, '../ruoyi-admin/src/main/resources/static/js/archive/reader.js'), 'utf8'), {
        $, readerOptions: { archiveId: 1, fileId: 2, version: 1, pages, action: 'print' }, ctx: '/',
        window: { print() { printed++; } }
    });
    return { images, controls, printed: () => printed };
}

test('全部授权页面加载后自动打开打印窗口，取消后仍可重新打印', () => {
    const h = reader(2);
    assert.equal(h.printed(), 0);
    assert.match(h.images[0].src, /page\/1\?action=print$/);
    h.images[0].events.load();
    assert.equal(h.printed(), 0);
    assert.equal(h.controls.get('#print-document').disabled, true);
    h.images[1].events.load();
    assert.equal(h.printed(), 1);
    assert.equal(h.controls.get('#print-document').disabled, false);
    h.controls.get('#print-document').events.click();
    assert.equal(h.printed(), 2);
});

test('任一打印页面加载失败时不打印残缺内容', () => {
    const h = reader(2);
    h.images[0].events.load();
    h.images[1].events.error();
    assert.equal(h.printed(), 0);
    assert.equal(h.controls.get('#print-document').disabled, true);
    assert.match(h.controls.get('#reader-error').value, /页面加载失败/);
});
