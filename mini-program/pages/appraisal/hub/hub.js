const api = require('../../../utils/appraisal-api');

// M11 独立工作台：到期鉴定 / 期限延期 / 销毁进度。
// 三项都属于「期限鉴定与处置」，权限矩阵统一归档案管理员；无权限账号由入口层拦住。
const SECTIONS = [
  {
    key: 'due',
    title: '到期鉴定',
    desc: '到期档案的处置建议登记与回看',
    path: '/pages/appraisal/due/due',
    glyph: '鉴',
    tone: 'amber',
    valueKey: 'dueTotal',
    valueUnit: '件到期'
  },
  {
    key: 'extend',
    title: '期限延期',
    desc: '申请保管期限延期并查看审批进度',
    path: '/pages/appraisal/extend/extend',
    glyph: '延',
    tone: 'violet',
    valueKey: 'myExtend',
    valueUnit: '条申请'
  },
  {
    key: 'destroy',
    title: '销毁进度',
    desc: '销毁单审批与执行进度（只读，不提供执行）',
    path: '/pages/appraisal/destroy/destroy',
    glyph: '销',
    tone: 'red',
    valueKey: 'destroyOrders',
    valueUnit: '张'
  }
];

function render(summary) {
  return SECTIONS.map((section) => Object.assign({}, section, {
    valueText: Number(summary[section.valueKey] || 0) + ' ' + section.valueUnit
  }));
}

Page({
  data: {
    sections: [],
    status: 'loading',
    error: '',
    serverDate: ''
  },

  onLoad() {
    this._closed = false;
    const app = getApp();
    const ready = app && app.refreshSession ? app.refreshSession().catch(() => {}) : Promise.resolve();
    ready.then(() => {
      if (!this._closed) this.load();
    });
  },

  onUnload() {
    this._closed = true;
  },

  onPullDownRefresh() {
    this.load().then(() => {
      if (wx.stopPullDownRefresh) wx.stopPullDownRefresh();
    });
  },

  load() {
    this.setData({ status: 'loading', error: '' });
    return api.hub().then((summary) => {
      if (this._closed) return;
      this.setData({
        status: 'ready',
        serverDate: (summary && summary.serverDate) || '',
        sections: render(summary || {})
      });
    }).catch((error) => {
      if (this._closed) return;
      this.setData({
        status: 'error',
        error: (error && error.message) || '加载失败，请重试'
      });
    });
  },

  retry() {
    this.load();
  },

  open(event) {
    const key = event.currentTarget.dataset.key;
    const section = SECTIONS.filter((item) => item.key === key)[0];
    if (section) wx.navigateTo({ url: section.path });
  },

  goHome() {
    wx.reLaunch({ url: '/pages/home/home' });
  }
});
