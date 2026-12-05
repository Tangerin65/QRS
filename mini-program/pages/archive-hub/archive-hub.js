const api = require('../archiving/api');
const appraisalApi = require('../../utils/appraisal-api');
const sections = require('./sections');

function render(list, summary) {
  return list.map((section) => {
    const value = Number(summary[section.valueKey] || 0);
    const hintValue = section.hintKey ? Number(summary[section.hintKey] || 0) : 0;
    return {
      key: section.key,
      module: section.module,
      title: section.title,
      desc: section.desc,
      path: section.path,
      glyph: section.glyph,
      tone: section.tone,
      disabled: Boolean(section.disabled),
      valueText: section.valueUnit ? value + ' ' + section.valueUnit : String(value),
      hint: section.hint ? section.hint.replace('{n}', hintValue) : ''
    };
  });
}

Page({
  data: {
    sections: [],
    summary: { pending: 0, batchOpen: 0, batchReturned: 0, locationAvailable: 0 },
    status: 'loading',
    error: ''
  },

  onLoad() {
    this._closed = false;
    // 会话只在内存里：冷启动直接进 hub 时先用 wx.login 恢复绑定，再拉汇总（与其他页一致）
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
    // M11 的汇总与 M10 分开取：没有鉴定处置权限的账号拿不到 M11 数据，此时不显示 M11 入口
    return Promise.all([
      api.hub().catch(() => ({})),
      appraisalApi.hub().catch(() => null)
    ]).then(([summary, appraisal]) => {
      if (this._closed) return;
      const hasM11 = Boolean(appraisal);
      const merged = hasM11
        ? Object.assign({}, summary, {
          dueTotal: Number(appraisal.dueTotal || 0),
          myExtend: Number(appraisal.myExtend || 0),
          destroyOrders: Number(appraisal.destroyOrders || 0)
        })
        : summary;
      const visible = sections.filter((section) => section.module !== 'M11' || hasM11);
      this.setData({
        status: 'ready',
        summary: merged,
        sections: render(visible, merged)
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
    const section = this.data.sections.filter((item) => item.key === key)[0];
    if (!section) return;
    if (section.disabled) {
      wx.showToast({ title: '该入口待接入', icon: 'none' });
      return;
    }
    wx.navigateTo({ url: section.path });
  },

  goHome() {
    wx.reLaunch({ url: '/pages/home/home' });
  }
});
