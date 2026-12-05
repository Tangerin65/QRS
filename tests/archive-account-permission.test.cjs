const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const root = path.join(__dirname, '..');
const js = fs.readFileSync(path.join(root, 'ruoyi-admin/src/main/resources/static/js/archive/permission.js'), 'utf8');
const html = fs.readFileSync(path.join(root, 'ruoyi-admin/src/main/resources/templates/archive/permission.html'), 'utf8');
const printHtml = fs.readFileSync(path.join(root, 'ruoyi-admin/src/main/resources/templates/archive/permission-print.html'), 'utf8');
const controller = fs.readFileSync(path.join(root, 'ruoyi-admin/src/main/java/com/ruoyi/web/controller/archive/ArchivePermissionController.java'), 'utf8');
const service = fs.readFileSync(path.join(root, 'ruoyi-system/src/main/java/com/ruoyi/system/service/ArchivePermissionService.java'), 'utf8');

test('permission page contains only matrix and print control', () => {
    assert.match(html, /id="permissionMatrix"/);
    assert.match(html, /id="printMatrix"/);
    assert.doesNotMatch(html, /用户组|统计|CSV|授权清单|grantModal|groupModal/);
    assert.match(js, /request\('\/matrix'\)/);
    assert.match(js, /request\('\/matrix\/' \+ roleId, 'POST'/);
    assert.match(printHtml, /档案角色权限矩阵/);
});

test('matrix shows every non-admin role and all 17 archive actions', () => {
    assert.match(service, /role_key<>'admin'/);
    assert.match(service, /for \(Action action : Action\.values\(\)\)/);
    assert.match(service, /"editableRoleIds"\s*,\s*editableRoles/);
    assert.equal((service.match(/^\s{8}[A-Z_]+\("archive/gm) || []).length, 17);
});

test('system admin may edit only user and archivist roles; auditors are read only', () => {
    assert.match(service, /USER\.equals\(roleKey\)\s*\|\|\s*ARCHIVIST\.equals\(roleKey\)/);
    assert.match(service, /current\.has\(SYSTEM\) && !current\.has\(AUDITOR\)/);
    assert.match(service, /desk\(true\)/);
    assert.match(controller, /@PostMapping\("\/matrix\/\{roleId\}"\)/);
    assert.match(controller, /@RequiresPermissions\(MANAGE\)/);
});

test('matrix update changes only action menu links, preserves range grants and records history', () => {
    assert.match(service, /delete from sys_role_menu where role_id=\? and menu_id=\?/);
    assert.match(service, /insert into sys_role_menu\(role_id,menu_id\)/);
    assert.match(service, /ROLE_PERMISSION_MATRIX/);
    assert.match(controller, /clearAllCachedAuthorizationInfo\(\)/);
    assert.match(service, /updateRolePermissionMatrix/);
});
