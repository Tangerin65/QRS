const request = require('../../utils/request');
const session = require('../../utils/session');
const assets = require('../../utils/reading-assets');
const app = getApp();

Page({
  data: { status: 'loading', message: '', archive: null, document: null, imagePath: '', page: 1, zoom: 1, rotation: 0, busy: false },
  onLoad(options) {
    this._archiveId = /^\d+$/.test(options.archiveId || '') ? options.archiveId : '';
    if (!this._archiveId) this.setData({ status: 'error', message: '档案编号无效，请返回查档页' });
    this._generation = 0;
    this._revision = session.revision();
    this._unsubscribe = app.subscribeSession(() => {
      if (this._revision === session.revision()) return;
      this._revision = session.revision();
      this.clearDocument();
      this.setData({ archive: null, status: 'error', message: '账号状态已变化，请返回查档页重新打开' });
    });
  },
  onShow() { this._hidden = false; if (!this.data.archive && this._archiveId) this.load(); },
  onHide() { this._hidden = true; this.clearDocument(); },
  onUnload() { this._closed = true; this.clearDocument(); if (this._unsubscribe) this._unsubscribe(); },
  clearDocument() {
    this._generation++;
    assets.remove(this.data.imagePath);
    this._file = null;
    if (!this._closed) this.setData({ document: null, imagePath: '', busy: false });
  },
  async load() {
    if (!session.token()) return this.setData({ status: 'error', message: '请返回「我的」页登录后再阅览' });
    const generation = ++this._generation;
    this.setData({ status: 'loading', message: '' });
    try {
      const archive = await request.get('/api/mobile/reading/' + this._archiveId);
      if (generation !== this._generation || this._closed || this._hidden) return;
      archive.files = archive.files.map(file => ({ ...file, sizeText: file.size < 1024 * 1024 ? (file.size / 1024).toFixed(1) + ' KB' : (file.size / 1024 / 1024).toFixed(1) + ' MB' }));
      this.setData({ archive, status: 'success' });
    } catch (error) {
      if (generation === this._generation && !this._closed) this.setData({ status: 'error', message: error.message });
    }
  },
  retry() { return this.load(); },
  prefix(file) { return '/api/mobile/reading/' + this._archiveId + '/file/' + file.fileId + '/version/' + file.version; },
  async preview(event) {
    if (this.data.busy) return;
    const file = this.data.archive.files.find(item => item.fileId === event.currentTarget.dataset.id);
    if (!file || !file.preview) return;
    this.clearDocument();
    const generation = this._generation;
    this._file = file;
    this.setData({ busy: true, message: '' });
    try {
      const document = await request.get(this.prefix(file) + '/info');
      if (generation !== this._generation || this._closed || this._hidden) return;
      this.setData({ document, page: 1, rotation: 0, zoom: 1 });
      await this.loadPage(1);
    } catch (error) {
      if (generation === this._generation && !this._closed) this.setData({ message: error.message, busy: false });
    }
  },
  async loadPage(page) {
    if (!this._file) return;
    const generation = ++this._generation;
    assets.remove(this.data.imagePath);
    this.setData({ imagePath: '', busy: true, message: '' });
    try {
      const path = await assets.download(this.prefix(this._file) + '/page/' + page);
      if (generation !== this._generation || this._closed || this._hidden) { assets.remove(path); return; }
      this.setData({ imagePath: path, page, busy: false });
    } catch (error) {
      if (generation === this._generation && !this._closed) this.setData({ message: error.message, busy: false });
    }
  },
  previous() { if (!this.data.busy && this.data.page > 1) this.loadPage(this.data.page - 1); },
  next() { if (!this.data.busy && this.data.document && this.data.page < this.data.document.pages) this.loadPage(this.data.page + 1); },
  zoomIn() { this.setData({ zoom: Math.min(3, this.data.zoom + 0.25) }); },
  zoomOut() { this.setData({ zoom: Math.max(0.5, this.data.zoom - 0.25) }); },
  rotate() { this.setData({ rotation: (this.data.rotation + 90) % 360 }); },
  closePreview() { this.clearDocument(); },
  async download(event) {
    if (this.data.busy) return;
    const file = this.data.archive.files.find(item => item.fileId === event.currentTarget.dataset.id);
    if (!file || !file.download) return;
    if (!wx.shareFileMessage) return wx.showToast({ title: '当前微信版本不支持导出文件，请在电脑端下载', icon: 'none' });
    const generation = ++this._generation;
    this.setData({ busy: true, message: '' });
    let path;
    try {
      path = await assets.download(this.prefix(file) + '/download');
      if (generation !== this._generation || this._closed || this._hidden) return;
      await new Promise((resolve, reject) => wx.shareFileMessage({ filePath: path, fileName: file.name,
        success: resolve, fail: error => /cancel/.test(error.errMsg || '') ? resolve() : reject(new Error('文件导出失败，请重试')) }));
    } catch (error) {
      if (generation === this._generation && !this._closed) this.setData({ message: error.message });
    } finally {
      assets.remove(path);
      if (generation === this._generation && !this._closed) this.setData({ busy: false });
    }
  }
});
