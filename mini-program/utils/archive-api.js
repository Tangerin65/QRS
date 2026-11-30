const request = require('./request');

const BASE = '/api/mobile/archives/drafts';

function draftBody({ title, formingDate, categoryId, secretLevel, retentionCode, summary, metadataJson, metadataTemplateVersion, tagIds }) {
  return { title, formingDate, categoryId, secretLevel, retentionCode, summary, metadataJson, metadataTemplateVersion, tagIds };
}

module.exports = {
  list(pageNum) {
    return request.get(BASE, { pageNum });
  },

  options() {
    return request.get(BASE + '/options');
  },

  metadataSchema(categoryId, archiveId) {
    const query = { categoryId };
    if (archiveId) query.archiveId = archiveId;
    return request.get('/api/mobile/archives/metadata-schema', query);
  },

  detail(archiveId) {
    return request.get(BASE + '/' + archiveId);
  },

  create(record) {
    return request.post(BASE, draftBody(record));
  },

  update(record) {
    return request.put(BASE + '/' + record.archiveId, { ...draftBody(record), version: record.version });
  },

  remove(archiveId, version) {
    return request.remove(BASE + '/' + archiveId, { version });
  },

  upload(archiveId, file, onProgress) {
    return request.upload({
      url: BASE + '/' + archiveId + '/files',
      filePath: file.path,
      formData: file.name ? { fileName: file.name } : {},
      onProgress
    });
  }
};
