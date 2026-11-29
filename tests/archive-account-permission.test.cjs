const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const path = require('node:path');
const source = fs.readFileSync(path.join(__dirname, '../ruoyi-admin/src/main/resources/static/js/archive/permission.js'), 'utf8');

function page({ userId = 3, readOnly = false, sourceFilter = 'USER', status = '' } = {}) {
    const calls = [], tables = [], nodes = new Map();
    const grants = [
        { id: 1, subjectType: 'USER', subjectId: 3, status: '0' },
        { id: 2, subjectType: 'ROLE', subjectId: 8, status: '0' },
        { id: 3, subjectType: 'GROUP', subjectId: 6, status: '1' },
    ];
    function $(selector) {
        if (typeof selector === 'function') return;
        if (!nodes.has(selector)) nodes.set(selector, {
            value: selector === '#grantSource' ? sourceFilter : selector === '#grantSearch [name=status]' ? status : '',
            val() { return this.value; }, text(value) { this.textValue = value; return this; },
            toggle(value) { this.visible = value; return this; },
            bootstrapTable(...args) { this.tableCall = args; return this; },
        });
        return nodes.get(selector);
    }
    $.ajax = options => {
        calls.push(options);
        return { then() { return { done(fn) {
            fn({ data: { user: { login_name: 'user', arc_secret_level: '' }, rows: grants } });
            return { fail() {} };
        } }; } };
    };
    $.table = { init(options) { tables.push(options); } };
    const context = { jQuery: $, window: { permissionApi: { base: '/archive/permission', userId, readOnly } } };
    vm.runInNewContext(source.replace('})(jQuery);', 'window.testApi = {loadGrants, initTables};\n})(jQuery);'), context);
    return { api: context.window.testApi, calls, tables, nodes };
}

test('personal permissions load the exact account and separate direct/inherited grants', () => {
    for (const [sourceFilter, status, expected] of [['USER', '', [1]], ['INHERITED', '', [2, 3]], ['INHERITED', '0', [2]]]) {
        const p = page({ sourceFilter, status });
        p.api.loadGrants();
        assert.equal(p.calls[0].url, '/archive/permission/users/3/overview');
        const rows = p.nodes.get('#grantTable').tableCall[1];
        assert.deepEqual(Array.from(rows, row => row.id), expected);
        assert.equal(p.nodes.get('#newGrant').visible, sourceFilter === 'USER');
        assert.match(p.nodes.get('#permissionClearance').textValue, /尚未核定/);
    }
});

test('personal page does not initialize global grant or group requests', () => {
    const p = page();
    p.api.initTables();
    assert.equal(p.tables.length, 1);
    assert.equal(p.tables[0].url, undefined);
    assert.equal(p.tables[0].sidePagination, 'client');
});

test('inherited and read-only grants have no modify/revoke action', () => {
    for (const readOnly of [false, true]) {
        const p = page({ readOnly });
        p.api.initTables();
        const format = p.tables[0].columns.find(column => column.title === '操作').formatter;
        for (const subjectType of ['ROLE', 'GROUP']) {
            const html = format(null, { id: 2, subjectType, status: '0' });
            assert.match(html, /详情/);
            assert.doesNotMatch(html, /revoke-grant|修改/);
        }
        const direct = format(null, { id: 1, subjectType: 'USER', status: '0' });
        assert.equal(direct.includes('revoke-grant'), !readOnly);
    }
});

test('global permission page retains server pagination and group management', () => {
    const p = page({ userId: null });
    p.api.initTables();
    assert.equal(p.tables.length, 2);
    assert.equal(p.tables[0].url, '/archive/permission/grants');
    assert.equal(p.tables[0].sidePagination, 'server');
});
