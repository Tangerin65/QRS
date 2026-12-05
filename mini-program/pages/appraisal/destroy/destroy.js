const createListPage = require('../../archiving/list-page');
const api = require('../../../utils/appraisal-api');

// 销毁单只读：小程序不提供审批与执行入口，只展示进度（台账 M11-08 边界）
Page(createListPage({
  pageSize: 10,
  fetch: (query) => api.destroyList(query),
  initial: {
    readonlyNote: '小程序只查看销毁进度，审批与执行须在 PC 受控流程完成。'
  }
}));
