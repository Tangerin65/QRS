const createListPage = require('../../archiving/list-page');
const api = require('../../../utils/appraisal-api');

// 延期年限与 PC 页同一组档位（服务端枚举校验）
const YEARS = [1, 3, 5, 10, 30];

Page(createListPage({
  pageSize: 10,
  fetch: (query) => api.extendList(query),
  initial: {
    panelOpen: false,
    candidateStatus: '',
    candidateError: '',
    candidates: [],
    pickedId: '',
    pickedCode: '',
    years: 5,
    yearOptions: YEARS,
    reason: '',
    submitting: false
  },
  methods: {
    openPanel() {
      this.setData({
        panelOpen: true,
        candidateStatus: 'loading',
        candidateError: '',
        candidates: [],
        pickedId: '',
        pickedCode: '',
        reason: '',
        years: 5
      });
      this.loadCandidates();
    },

    closePanel() {
      this.setData({ panelOpen: false, candidateStatus: '', candidateError: '' });
    },

    loadCandidates() {
      this.setData({ candidateStatus: 'loading', candidateError: '' });
      api.extendCandidates({ pageNum: 1, pageSize: 30 })
        .then((result) => {
          if (this._closed) return;
          const candidates = result.rows || [];
          this.setData({
            candidates,
            candidateStatus: candidates.length ? 'ready' : 'empty'
          });
        })
        .catch((error) => {
          if (this._closed) return;
          this.setData({
            candidateStatus: 'error',
            candidateError: (error && error.message) || '候选加载失败'
          });
        });
    },

    pickCandidate(event) {
      const id = String(event.currentTarget.dataset.id || '');
      const code = String(event.currentTarget.dataset.code || '');
      this.setData({ pickedId: this.data.pickedId === id ? '' : id, pickedCode: code });
    },

    pickYears(event) {
      this.setData({ years: Number(event.currentTarget.dataset.value) || 5 });
    },

    onReason(event) {
      this.setData({ reason: event.detail.value });
    },

    submitApply() {
      const archiveId = Number(this.data.pickedId);
      const reason = (this.data.reason || '').trim();
      if (this.data.submitting) return;
      if (!archiveId) {
        wx.showToast({ title: '请先选择档案', icon: 'none' });
        return;
      }
      if (!reason) {
        wx.showToast({ title: '请填写延期理由', icon: 'none' });
        return;
      }
      this.setData({ submitting: true, candidateError: '' });
      api.applyExtend({ archiveId, extendYears: this.data.years, reason })
        .then((result) => {
          if (this._closed) return;
          const data = result || {};
          wx.showModal({
            title: '延期申请已提交',
            content: data.archiveCode + '：' + data.originalDueDate + ' → ' + data.newDueDate + '，等待审批',
            showCancel: false
          });
          this.setData({ panelOpen: false, pickedId: '', reason: '' });
          return this.reload();
        })
        .catch((error) => {
          if (this._closed) return;
          this.setData({ candidateError: (error && error.message) || '提交失败，请稍后重试' });
        })
        .then(() => {
          if (!this._closed) this.setData({ submitting: false });
        });
    }
  }
}));
