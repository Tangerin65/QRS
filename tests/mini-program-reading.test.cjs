const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

function harness() {
  const deleted = [], downloads = [], metadata = [];
  let revision = 1, token = 'test-token', subscriber, definition;
  const session = { token: () => token, revision: () => revision, clear() { token = ''; revision++; if (subscriber) subscriber(); } };
  const wx = { getFileSystemManager: () => ({ unlink(options) { deleted.push(options.filePath); } }),
    downloadFile: options => downloads.push(options), shareFileMessage: options => options.success() };
  const context = vm.createContext({ wx, console, getApp: () => ({ subscribeSession(fn) { subscriber = fn; return () => {}; } }),
    Page(value) { definition = value; } });
  const config = { baseUrl: 'https://archive.example.test' };
  const assetModule = { exports: {} };
  const assetFn = vm.runInContext('(function(require,module,exports){' + fs.readFileSync(path.join(__dirname, '../mini-program/utils/reading-assets.js'), 'utf8') + '\n})', context);
  assetFn(id => id.includes('session') ? session : config, assetModule, assetModule.exports);
  const request = { get: url => new Promise((resolve, reject) => metadata.push({ url, resolve, reject })) };
  const pageFn = vm.runInContext('(function(require){' + fs.readFileSync(path.join(__dirname, '../mini-program/pages/reading/reading.js'), 'utf8') + '\n})', context);
  pageFn(id => id.includes('reading-assets') ? assetModule.exports : id.includes('session') ? session : request);
  const page = Object.assign({}, definition, { data: structuredClone(definition.data), setData(value) { Object.assign(this.data, value); } });
  page.onLoad({ archiveId: '9001' });
  page.data.archive = { files: [{ fileId: '31', version: 1, name: 'sample.pdf', preview: true, download: false }] };
  const event = { currentTarget: { dataset: { id: '31' } } };
  const flush = async () => { for (let n = 0; n < 8; n++) await Promise.resolve(); };
  return { page, assets: assetModule.exports, event, downloads, metadata, deleted, session, flush,
    switchAccount() { revision++; token = 'another-token'; if (subscriber) subscriber(); } };
}

test('小程序预览用Authorization取阅读副本，离开页面删除临时文件', async () => {
  const h = harness();
  const pending = h.page.preview(h.event);
  h.metadata[0].resolve({ name: 'sample.pdf', pages: 2 }); await h.flush();
  assert.equal(h.downloads.length, 1);
  assert.equal(h.downloads[0].header.Authorization, 'Bearer test-token');
  assert.match(h.downloads[0].url, /\/version\/1\/page\/1$/);
  h.downloads[0].success({ statusCode: 200, tempFilePath: 'private-page.png' }); await pending;
  assert.equal(h.page.data.imagePath, 'private-page.png');
  h.page.onHide();
  assert.equal(h.page.data.document, null); assert.equal(h.page.data.imagePath, '');
  assert.ok(h.deleted.includes('private-page.png'));
});

test('切换账号后，延迟返回的文件立即清理且不显示', async () => {
  const h = harness(); const pending = h.page.preview(h.event);
  h.metadata[0].resolve({ name: 'sample.pdf', pages: 1 }); await h.flush();
  h.switchAccount();
  h.downloads[0].success({ statusCode: 200, tempFilePath: 'old-account.png' }); await pending;
  assert.equal(h.page.data.archive, null); assert.equal(h.page.data.imagePath, '');
  assert.ok(h.deleted.includes('old-account.png'));
});

test('退出后延迟返回的文档信息不会继续下载页面', async () => {
  const h = harness(); const pending = h.page.preview(h.event); h.session.clear();
  h.metadata[0].resolve({ name: 'sample.pdf', pages: 1 }); await pending;
  assert.equal(h.downloads.length, 0); assert.equal(h.page.data.document, null);
});

test('只有预览权限时不发起原件导出请求', async () => {
  const h = harness(); await h.page.download(h.event);
  assert.equal(h.downloads.length, 0);
});

test('旧账号的下载401不会清除新账号会话', async () => {
  const h = harness(); const pending = h.assets.download('/api/mobile/reading/9001/file/31/version/1/page/1');
  h.switchAccount();
  h.downloads[0].success({ statusCode: 401, tempFilePath: 'error.tmp' });
  await assert.rejects(pending, /账号状态已变化/);
  assert.equal(h.session.token(), 'another-token'); assert.ok(h.deleted.includes('error.tmp'));
});

test('当前账号的下载401使会话失效并清除阅览内容', async () => {
  const h = harness(); const pending = h.assets.download('/api/mobile/reading/9001/file/31/version/1/page/1');
  h.downloads[0].success({ statusCode: 401, tempFilePath: 'error.tmp' });
  await assert.rejects(pending, /文件读取失败/);
  assert.equal(h.session.token(), ''); assert.equal(h.page.data.archive, null);
});
