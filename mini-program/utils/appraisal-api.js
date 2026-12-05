// M11 期限鉴定与处置的小程序接口封装。
// 契约：成功 {code:200,data:{...}}；失败由 utils/request.js 统一转成中文提示。
// 范围：到期提醒、鉴定意见、延期申请与进度；销毁单只读，不提供执行入口。

const request = require('./request');

const BASE = '/api/mobile/appraisal';

module.exports = {
  hub() {
    return request.get(BASE + '/hub');
  },

  dueList(query) {
    return request.post(BASE + '/due/list', query || {});
  },

  opinions(query) {
    return request.post(BASE + '/opinions/list', query || {});
  },

  register(body) {
    return request.post(BASE + '/opinion', body);
  },

  extendList(query) {
    return request.post(BASE + '/extend/list', query || {});
  },

  extendCandidates(query) {
    return request.post(BASE + '/extend/candidates', query || {});
  },

  applyExtend(body) {
    return request.post(BASE + '/extend/apply', body);
  },

  destroyList(query) {
    return request.post(BASE + '/destroy/list', query || {});
  }
};
