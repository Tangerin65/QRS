const config = require('../config/index');
const session = require('./session');

function remove(path) {
  if (path) wx.getFileSystemManager().unlink({ filePath: path, fail() {} });
}

function download(path) {
  const token = session.token();
  const revision = session.revision();
  const base = (config.baseUrl || '').replace(/\/+$/, '');
  return new Promise((resolve, reject) => {
    if (!token) return reject(new Error('请先登录'));
    wx.downloadFile({
      url: base + path,
      header: { Authorization: 'Bearer ' + token },
      timeout: 30000,
      success(response) {
        if (revision !== session.revision()) {
          remove(response.tempFilePath);
          return reject(new Error('账号状态已变化，请重新打开档案'));
        }
        if (response.statusCode === 200) return resolve(response.tempFilePath);
        if (response.statusCode === 401) session.clear('expired');
        remove(response.tempFilePath);
        reject(new Error('文件读取失败，权限或文件状态可能已变化，请返回后重试'));
      },
      fail() { reject(new Error('文件读取失败，请检查网络后重试')); }
    });
  });
}

module.exports = { download, remove };
