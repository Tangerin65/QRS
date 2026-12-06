package com.ruoyi.system.service.impl;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.exception.MetadataValidationException;
import com.ruoyi.system.domain.ArchiveBatchEdit;
import com.ruoyi.system.domain.ArchiveQuery;
import com.ruoyi.system.domain.ArchiveRecord;
import com.ruoyi.system.mapper.ArchiveMapper;
import com.ruoyi.system.service.ArchiveCatalogService;
import com.ruoyi.system.service.ArchiveCatalogService.Catalog;
import com.ruoyi.system.service.ArchiveCatalogService.Choice;
import com.ruoyi.system.service.ArchiveImportValidator.ImportLine;
import com.ruoyi.system.service.ArchiveImportValidator;
import com.ruoyi.system.service.ArchiveSecretLevels;
import com.ruoyi.system.service.ArchiveMetadataService;
import com.ruoyi.system.service.ArchiveTagService;
import com.ruoyi.system.service.ArchivePermissionService;
import com.ruoyi.system.service.ArchivePermissionService.Action;
import com.ruoyi.system.service.IArchiveService;
import com.ruoyi.system.service.ISysDictTypeService;
import com.ruoyi.common.core.domain.entity.SysDictData;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import com.github.pagehelper.PageHelper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

@Service
public class ArchiveServiceImpl implements IArchiveService {
    private static final int MAX_IMPORT_ROWS = 1000;
    private com.ruoyi.system.service.ArchiveSettingsService maintenanceSettings;
    @org.springframework.beans.factory.annotation.Autowired
    public void setMaintenanceSettings(com.ruoyi.system.service.ArchiveSettingsService settings) {this.maintenanceSettings=settings;}
    private com.ruoyi.system.service.ArchiveSettingsService.NumberRule numberRule() {
        return maintenanceSettings==null?new com.ruoyi.system.service.ArchiveSettingsService.NumberRule("","-",6):maintenanceSettings.numberRule();
    }
    private final ArchiveMapper mapper;
    private final ArchiveCatalogService catalog;
    private final ISysDictTypeService dictTypes;
    private final ArchiveSecretLevels secretLevels;
    private final ArchiveMetadataService metadata;
    private final ArchiveTagService tags;

    private final ArchivePermissionService permissions;

    public ArchiveServiceImpl(ArchiveMapper mapper, ArchiveCatalogService catalog, ISysDictTypeService dictTypes,
                              ArchiveSecretLevels secretLevels, ArchiveMetadataService metadata, ArchiveTagService tags, ArchivePermissionService permissions) {
        this.mapper = mapper;
        this.catalog = catalog;
        this.dictTypes = dictTypes;
        this.secretLevels = secretLevels;
        this.metadata = metadata;
        this.tags = tags;
        this.permissions = permissions;
    }

    @Override
    public List<ArchiveRecord> selectArchiveList(ArchiveQuery query) {
        return selectArchiveList(query, Action.TITLE);
    }

    /** 为列表、导出分别生成服务器端范围条件，再执行分页查询。 */
    public List<ArchiveRecord> selectArchiveList(ArchiveQuery query, Action action) {
        return selectArchiveList(query, action, false);
    }

    public List<ArchiveRecord> selectArchiveList(ArchiveQuery query, Action action, boolean export) {
        validateQuery(query);
        permissions.query(query, action, export);
        int pageNum = query.getMaxRows() > 0 ? 1 : query.getPageNum();
        int pageSize = query.getMaxRows() > 0 ? query.getMaxRows() : query.getPageSize();
        // 导出和报告只取限定行数，避免对权限表达式进行无用的总数解析。
        PageHelper.startPage(pageNum, pageSize, query.getMaxRows() <= 0);
        List<ArchiveRecord> rows = mapper.selectArchiveList(query);
        Map<Integer, String> labels = secretLevels.options();
        rows.forEach(record -> record.setSecretName(ArchiveSecretLevels.label(record.getSecretLevel(), labels)));
        return rows;
    }

    @Override
    public ArchiveRecord selectArchiveDetail(long archiveId, String ownerName, long actorId, boolean admin,
                                             java.util.function.LongPredicate allowedCategory, int maxSecretLevel) {
        return selectArchiveDetail(archiveId, Action.VIEW);
    }

    //归档详情使用归档校验权限，日常详情仍使用查看权限
    @Override
    public ArchiveRecord selectArchiveDetail(long archiveId, Action action) {
        if (action != Action.VIEW && action != Action.REVIEW) throw new ServiceException("不支持的详情操作");
        permissions.require(archiveId, action);
        ArchivePermissionService.Actor current = permissions.actor();
        long actorId = current.id();
        String ownerName = current.name();
        ArchiveRecord record = requireVisible(archiveId, ownerName, true);
        record.setSecretName(displaySecretName(record.getSecretLevel()));
        record.setAuditEvents(mapper.selectAuditEvents(archiveId));
        mapper.insertAudit(archiveId, record.getArchiveCode(), "VIEW", actorId, ownerName, "查看档案详情");
        return record;
    }

    @Override
    public ArchiveRecord selectDraftForEdit(long archiveId, String ownerName, boolean admin,
                                             java.util.function.LongPredicate allowedCategory, int maxSecretLevel) {
        permissions.require(archiveId, Action.EDIT);
        ArchiveRecord record = requireVisible(archiveId, ownerName, true);
        record.setSecretName(displaySecretName(record.getSecretLevel()));
        if (!"DRAFT".equals(record.getArchiveStatus())) throw new ServiceException("仅草稿档案可以修改");
        return record;
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ArchiveRecord createDraft(ArchiveRecord record, String actorName, long actorId, long deptId,
                                     java.util.function.LongPredicate allowedCategory, int maxSecretLevel) {
        validateRecord(record);
        ArchivePermissionService.Actor current = permissions.actor();
        Catalog category = catalog.requireRegistrationCategory(record.getCategoryId(), id -> true);
        permissions.target(current.dept(), category.id(), record.getSecretLevel(), Action.CREATE);
        record.setCategoryCode(category.code());
        record.setRetentionName(resolveRetentionName(record.getRetentionCode()));
        record.setArchiveCode(nextCode(category, record.getFormingDate()));
        record.setArchiveStatus("DRAFT");
        record.setVersion(1);
        record.setDeptId(current.dept());
        record.setCreateBy(current.name());
        actorId = current.id();
        actorName = current.name();
        metadata.prepareCreate(record);
        try {
            mapper.insertArchive(record);
        } catch (DuplicateKeyException e) {
            throw new ServiceException("档号冲突，请重新提交");
        }
        metadata.persistBinding(record, null, actorName);
        tags.replace(record, actorName, actorId);
        metadata.decorate(record, true);
        tags.decorate(record);
        mapper.insertAudit(record.getArchiveId(), record.getArchiveCode(), "CREATE_DRAFT", actorId, actorName, "创建档案草稿");
        return record;
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public ArchiveRecord updateDraft(ArchiveRecord record, String actorName, long actorId, boolean admin,
                                     java.util.function.LongPredicate allowedCategory, int maxSecretLevel) {
        permissions.require(record.getArchiveId(), Action.EDIT);
        ArchivePermissionService.Actor current = permissions.actor();
        actorName = current.name();
        actorId = current.id();
        ArchiveRecord existing = requireLocked(record.getArchiveId(), actorName, true);
        if (!"DRAFT".equals(existing.getArchiveStatus())) throw new ServiceException("仅草稿档案可以修改");
        validateRecord(record);
        Catalog category = catalog.requireRegistrationCategory(record.getCategoryId(), id -> true);
        permissions.target(existing.getDeptId(), category.id(), record.getSecretLevel(), Action.EDIT);
        record.setCategoryCode(category.code());
        record.setRetentionName(resolveRetentionName(record.getRetentionCode()));
        record.setArchiveCode(existing.getArchiveCode());
        record.setDeptId(existing.getDeptId());
        record.setCreateBy(existing.getCreateBy());
        record.setArchiveStatus(existing.getArchiveStatus());
        record.setUpdateBy(actorName);
        metadata.prepareUpdate(record, existing);
        if (mapper.updateArchive(record) == 0) throw new ServiceException("档案已被修改，刷新后重试");
        if (metadata.persistBinding(record, existing, actorName)) {
            mapper.insertAudit(record.getArchiveId(), record.getArchiveCode(), "BIND_METADATA_TEMPLATE",
                actorId, actorName, "分类 " + record.getCategoryId() + "，模板版本 " + record.getMetadataTemplateVersion()
                    + "，关联前扩展信息已保留");
        }
        mapper.insertAudit(record.getArchiveId(), record.getArchiveCode(), "UPDATE_DRAFT", actorId, actorName, "修改档案草稿");
        tags.replace(record, actorName, actorId);
        ArchiveRecord saved = requireLocked(record.getArchiveId(), actorName, true);
        metadata.decorate(saved, true);
        tags.decorate(saved);
        return saved;
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void submitDraft(long archiveId, int version, String actorName, long actorId, boolean admin,
                            java.util.function.LongPredicate allowedCategory, int maxSecretLevel) {
        permissions.require(archiveId, Action.SUBMIT);
        ArchivePermissionService.Actor current = permissions.actor();
        actorName = current.name();
        actorId = current.id();
        ArchiveRecord record = requireLocked(archiveId, actorName, true);
        if (!"DRAFT".equals(record.getArchiveStatus())) throw new ServiceException("仅草稿档案可以提交");
        metadata.validateStored(record);
        if (mapper.submitDraft(archiveId, current.name(), current.isAdmin(), version, current.name()) == 0)
            throw new ServiceException("档案已被修改，刷新后重试");
        mapper.insertAudit(archiveId, record.getArchiveCode(), "SUBMIT", actorId, actorName, "提交档案");
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void deleteArchive(long archiveId, int version, String actorName, long actorId, boolean admin,
                             java.util.function.LongPredicate allowedCategory, int maxSecretLevel) {
        permissions.require(archiveId, Action.CANCEL);
        ArchivePermissionService.Actor current = permissions.actor();
        actorName = current.name();
        actorId = current.id();
        ArchiveRecord existing = requireVisible(archiveId, actorName, true);
        String status = existing.getArchiveStatus();
        if (!"DRAFT".equals(status)) throw new ServiceException("仅草稿档案可以撤销");
        if (mapper.softDeleteArchive(archiveId, current.name(), current.isAdmin(), version, current.name()) == 0)
            throw new ServiceException("档案已被修改，刷新后重试");
        mapper.insertAudit(archiveId, existing.getArchiveCode(), "CANCEL_DRAFT", actorId, actorName, "撤销档案草稿");
    }

    @Override
    public String previewCode(long categoryId, LocalDate formingDate, java.util.function.LongPredicate allowedCategory) {
        int lowest = secretLevels.options().keySet().stream().mapToInt(Integer::intValue).min().orElse(-1);
        permissions.target(permissions.actor().dept(), categoryId, lowest, Action.CREATE);
        Catalog category = catalog.requireRegistrationCategory(categoryId, id -> true);
        int year = formingDate == null ? LocalDate.now().getYear() : formingDate.getYear();
        Integer next = mapper.selectSequence(categoryId, year);
        return numberRule().format(category.code(),year,next == null ? 1 : next);
    }

    @Override
    public List<Map<String, Object>> statistics(ArchiveQuery query) {
        validateQuery(query);
        permissions.query(query, Action.VIEW);
        return mapper.selectStatistics(query);
    }

    @Override
    public List<Map<String, Object>> statistics(ArchiveQuery query, Action action) {
        validateQuery(query);
        permissions.query(query, action);
        return mapper.selectStatistics(query);
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public int importDrafts(List<ArchiveRecord> records, String actorName, long actorId, long deptId,
                            java.util.function.LongPredicate allowedCategory, int maxSecretLevel) {
        permissions.requireFunction("archiveImport");
        if (records.isEmpty() || records.size() > MAX_IMPORT_ROWS) throw new ServiceException("每次导入1至1000条档案");
        for (int index = 0; index < records.size(); index++) {
            try {
                ArchiveRecord record = records.get(index);
                record.setArchiveId(null);
                record.setArchiveCode(null);
                record.setCategoryCode(null);
                record.setRetentionName(null);
                record.setArchiveStatus(null);
                record.setVersion(null);
                record.setDeptId(null);
                record.setCreateBy(null);
                record.setMetadataTemplateVersion(null);
                record.setMetadataSchema(null);
                createDraft(record, actorName, actorId, deptId, allowedCategory, maxSecretLevel);
            } catch (ServiceException | MetadataValidationException e) {
                throw new ServiceException("第" + (index + 2) + "行：" + e.getMessage() + "，整批未导入");
            }
        }
        return records.size();
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public int batchEdit(ArchiveBatchEdit edit, String actorName, long actorId, boolean admin,
                         java.util.function.LongPredicate allowedCategory, int maxSecretLevel) {
        if (edit.getUpdates() == null || edit.getUpdates().isEmpty() || edit.getUpdates().size() > MAX_IMPORT_ROWS)
            throw new ServiceException("请选择1至1000条档案");
        if (edit.getSecretLevel() == null && edit.getRetentionCode() == null)
            throw new ServiceException("请至少填写一个批量修改项");
        permissions.requireFunction("archiveEdit");
        if (edit.getSecretLevel() != null) secretLevels.requireEnabled(edit.getSecretLevel());
        ArchivePermissionService.Actor current = permissions.actor();
        actorName = current.name();
        actorId = current.id();
        if (edit.getRetentionCode() != null && edit.getRetentionCode().length() > 32)
            throw new ServiceException("保管期限编码最多32个字符");
        String retentionName = edit.getRetentionCode() == null ? null : resolveRetentionName(edit.getRetentionCode());
        java.util.Set<Long> ids = new java.util.HashSet<>();
        List<ArchiveRecord> records = new java.util.ArrayList<>();
        for (ArchiveBatchEdit.Item item : edit.getUpdates()) {
            if (item == null || item.getArchiveId() == null || item.getVersion() == null || !ids.add(item.getArchiveId()))
                throw new ServiceException("批量修改档案参数无效");
            permissions.require(item.getArchiveId(), Action.EDIT);
            ArchiveRecord record = requireLocked(item.getArchiveId(), actorName, true);
            if (!"DRAFT".equals(record.getArchiveStatus())) throw new ServiceException("仅草稿档案可以批量修改");
            int nextSecret = edit.getSecretLevel() == null ? record.getSecretLevel() : edit.getSecretLevel();
            permissions.target(record.getDeptId(), record.getCategoryId(), nextSecret, Action.EDIT);
            metadata.validateStored(record);
            records.add(record);
        }
        for (int index = 0; index < edit.getUpdates().size(); index++) {
            ArchiveBatchEdit.Item item = edit.getUpdates().get(index);
            ArchiveRecord record = records.get(index);
            if (mapper.batchEditDraft(item.getArchiveId(), actorName, current.isAdmin(), item.getVersion(),
                    edit.getSecretLevel(), edit.getRetentionCode(), retentionName, actorName) == 0)
                throw new ServiceException("档案已被修改或无权操作，整批未更新");
            mapper.insertAudit(item.getArchiveId(), record.getArchiveCode(), "BATCH_UPDATE_DRAFT", actorId, actorName, "批量修改档案草稿");
        }
        return edit.getUpdates().size();
    }

    @Override
    public List<ImportLine> validateImport(org.springframework.web.multipart.MultipartFile file,
                                           java.util.function.LongPredicate allowedCategory, int maxSecretLevel) {
        permissions.requireFunction("archiveImport");
        List<ImportLine> rows = ArchiveImportValidator.read(file, secretLevels.options().keySet());
        List<Choice> choices = catalog.registrationChoices("", id -> true);
        List<ImportLine> checked = new java.util.ArrayList<>();
        for (ImportLine line : rows) {
            String error = line.error();
            ArchiveRecord record = line.record();
            if (error.isEmpty() && (record.getRetentionCode() == null || record.getRetentionCode().isBlank()))
                error = "保管期限编码必填";
            if (error.isEmpty()) {
                try {
                    record.setRetentionName(resolveRetentionName(record.getRetentionCode()));
                } catch (ServiceException e) {
                    error = e.getMessage();
                }
            }
            if (error.isEmpty()) {
                ArchiveCatalogService.Choice choice = choices.stream()
                    .filter(item -> item.code().equals(record.getCategoryCode())).findFirst().orElse(null);
                if (choice == null) error = "分类编码不存在、未启用或无建档权限";
                else {
                    record.setCategoryId(choice.id());
                    try {
                        permissions.target(permissions.actor().dept(), choice.id(), record.getSecretLevel(), Action.CREATE);
                    } catch (ServiceException e) {
                        error = e.getMessage();
                    }
                }
            }
            if (error.isEmpty()) {
                try {
                    metadata.prepareCreate(record);
                } catch (ServiceException | MetadataValidationException e) {
                    error = e.getMessage();
                }
            }
            checked.add(new ImportLine(line.row(), record, error));
        }
        return checked;
    }

    private ArchiveRecord requireVisible(long id, String ownerName, boolean admin) {
        ArchiveRecord record = mapper.selectArchiveById(id, ownerName, admin);
        if (record == null) throw new ServiceException("档案不存在或无权访问");
        metadata.decorate(record);
        tags.decorate(record);
        return record;
    }

    private ArchiveRecord requireLocked(long id, String ownerName, boolean admin) {
        ArchiveRecord record = mapper.selectArchiveForUpdate(id, ownerName, admin);
        if (record == null) throw new ServiceException("档案不存在或无权访问");
        return record;
    }

    private String nextCode(Catalog category, LocalDate formingDate) {
        int year = formingDate.getYear();
        mapper.insertSequence(category.id(), year);
        int sequence = mapper.selectNextSequence(category.id(), year);
        mapper.incrementSequence(category.id(), year);
        return numberRule().format(category.code(),year,sequence);
    }

    private String displaySecretName(Integer secretLevel) {
        //查询与导出使用同一套密级字典名称
        return ArchiveSecretLevels.label(secretLevel, secretLevels.options());
    }

    private String resolveRetentionName(String retentionCode) {
        if (retentionCode == null || retentionCode.isBlank()) return "";
        List<SysDictData> options = dictTypes.selectDictDataByType("arc_retention_period");
        if (options == null) throw new ServiceException("请先配置保管期限字典");
        return options.stream()
            .filter(item -> "0".equals(item.getStatus()) && retentionCode.equals(item.getDictValue()))
            .map(SysDictData::getDictLabel)
            .findFirst()
            .orElseThrow(() -> new ServiceException("请选择有效的保管期限"));
    }

    private void validateRecord(ArchiveRecord record) {
        if (record.getTitle() == null || record.getTitle().isBlank() || record.getTitle().length() > 200)
            throw new ServiceException("题名必填且最多200个字符");
        if (record.getCategoryId() == null || record.getFormingDate() == null)
            throw new ServiceException("分类和形成日期必填");
        secretLevels.requireEnabled(record.getSecretLevel());
        if (record.getRetentionCode() == null || record.getRetentionCode().isBlank())
            throw new ServiceException("保管期限必选");
        if (record.getRetentionCode().length() > 32) throw new ServiceException("保管期限编码最多32个字符");
        if (record.getSummary() == null) record.setSummary("");
        if (record.getSummary().length() > 1000) throw new ServiceException("摘要最多1000个字符");
    }

    private void validateQuery(ArchiveQuery query) {
        if (query.getDateFrom() != null && query.getDateTo() != null && query.getDateFrom().isAfter(query.getDateTo()))
            throw new ServiceException("起始日期不能晚于结束日期");
        if (query.getSecretLevel() != null && (query.getSecretLevel() < 0 || query.getSecretLevel() > Byte.MAX_VALUE))
            throw new ServiceException("密级编码须为0至127的整数");
        if (!List.of("status", "secretLevel", "category").contains(query.getStatisticBy()))
            query.setStatisticBy("status");
        String sort = query.getSortBy();
        if (!List.of("", "archiveCode", "title", "formingDate", "createTime").contains(sort == null ? "" : sort))
            query.setSortBy("createTime");
        String requestedSort = query.getOrderByColumn();
        query.setSortBy(switch (requestedSort == null ? "" : requestedSort) {
            case "archiveCode", "archive_code" -> "archiveCode";
            case "title" -> "title";
            case "formingDate", "forming_date" -> "formingDate";
            default -> "createTime";
        });
        query.setSortOrder("asc".equalsIgnoreCase(query.getIsAsc()) ? "asc" : "desc");
        query.setPageNum(query.getPageNum() == null || query.getPageNum() < 1 ? 1 : query.getPageNum());
        query.setPageSize(query.getPageSize() == null ? 20 : Math.max(1, Math.min(200, query.getPageSize())));
    }
}
