const createListPage = require('../../archiving/list-page');
const api = require('../../../utils/appraisal-api');

// 到期鉴定意见：与 PC 页同一组固定枚举，服务端按枚举校验
const OPINIONS = [
  { value: 'SUGGEST_CONTINUE', label: '建议继续保存' },
  { value: 'SUGGEST_OPEN', label: '建议开放' },
  { value: 'SUGGEST_KEEP_CLOSED', label: '建议不开放' },
  { value: 'SUGGEST_DESTROY', label: '建议申请销毁' }
];

Page(createListPage({
  pageSize: 10,
  fetch: (query) => api.dueList(query),
  initial: {
    opinions: OPINIONS,
    opinionType: 'SUGGEST_CONTINUE',
    basis: '',
    submitting: false,
    submittingId: ''
  },
  methods: {
    toggle(event) {
      const id = String(event.currentTarget.dataset.id);
      const opening = this.data.expandedId !== id;
      this.setData({
        expandedId: opening ? id : '',
        actionError: '',
        opinionType: 'SUGGEST_CONTINUE',
        basis: ''
      });
    },

    pickOpinion(event) {
      this.setData({ opinionType: String(event.currentTarget.dataset.value || '') });
    },

    onBasis(event) {
      this.setData({ basis: event.detail.value });
    },

    submitOpinion(event) {
      const archiveId = Number(event.currentTarget.dataset.id);
      const basis = (this.data.basis || '').trim();
      if (this.data.submitting) return;
      if (!basis) {
        wx.showToast({ title: '请填写鉴定依据', icon: 'none' });
        return;
      }
      this.setData({ submitting: true, submittingId: String(archiveId), actionError: '' });
      api.register({ archiveId, opinionType: this.data.opinionType, basis })
        .then(() => {
          if (this._closed) return;
          wx.showToast({ title: '鉴定意见已登记', icon: 'none' });
          this.setData({ expandedId: '', basis: '' });
          return this.reload();
        })
        .catch((error) => {
          if (this._closed) return;
          this.setData({ actionError: (error && error.message) || '登记未完成，请稍后重试' });
        })
        .then(() => {
          if (!this._closed) this.setData({ submitting: false, submittingId: '' });
        });
    }
  }
}));
