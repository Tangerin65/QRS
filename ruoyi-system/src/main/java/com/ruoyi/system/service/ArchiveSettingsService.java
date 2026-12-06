package com.ruoyi.system.service;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.common.exception.ServiceException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class ArchiveSettingsService {
    public record Change(String key, String name, String type, Map<String,Object> values, Boolean enabled, Integer order, Integer revision) {}
    public record DictChange(Long id, String type, String label, String value, Boolean enabled, Integer order, String revision) {}
    public record NumberRule(String prefix, String separator, int width) {
        public NumberRule {
            if (prefix == null || !prefix.matches("[A-Za-z0-9_.-]{0,16}") || separator == null || !Set.of("-", "_", ".").contains(separator)
                    || width < 4 || width > 10) throw new ServiceException("档号前缀或流水位数无效");
        }
        public String format(String category, int year, long sequence) {
            if (category == null || !category.matches("[A-Za-z0-9_.-]{1,32}") || year < 1 || year > 9999 || sequence < 1)
                throw new ServiceException("档号参数无效");
            return (prefix.isEmpty() ? "" : prefix + separator) + category + separator
                + String.format(java.util.Locale.ROOT, "%04d%s%0" + width + "d", year, separator, sequence);
        }
    }
    private static final Map<String,String> DEFAULTS = Map.of(
        "numbering", "{\"prefix\":\"\",\"separator\":\"-\",\"width\":6}",
        "archiving", "{\"minimumFiles\":1}",
        "preservation", "{\"scheduled\":false,\"intervalDays\":7,\"minimumFreeMB\":512}",
        "reminder", "{\"advanceDays\":30}",
        "branding", "{\"name\":\"档案管理系统\",\"logo\":\"\"}");
    private static final Map<String,String> BUILTIN_TYPES = Map.of("numbering","NUMBERING","archiving","ARCHIVING",
        "preservation","PRESERVATION","reminder","REMINDER","branding","BRANDING");
    private final JdbcTemplate db;
    private final ArchiveMaintenanceAccess access;
    private final ISysDictTypeService dictTypes;
    public ArchiveSettingsService(JdbcTemplate db, ArchiveMaintenanceAccess access, ISysDictTypeService dictTypes) {
        this.db=db; this.access=access; this.dictTypes=dictTypes;
    }
    public JSONObject values(String key) {
        String raw=null;
        try { raw=db.queryForList("select value_json from arc_maintenance_setting where setting_key=? and enabled=1",String.class,key)
            .stream().findFirst().orElse(null); }
        catch (BadSqlGrammarException e) {
            if (e.getSQLException()==null || !"42S02".equals(e.getSQLException().getSQLState())) throw e;
        }
        return JSON.parseObject(raw == null ? DEFAULTS.getOrDefault(key,"{}") : raw);
    }
    public NumberRule numberRule() { var v=values("numbering");return new NumberRule(v.getString("prefix"),v.getString("separator"),v.getIntValue("width")); }
    public List<Map<String,Object>> settings(String keyword, String type, Boolean enabled) {
        access.requireConfigurationRead(); String q=clean(keyword,100);
        var rows=db.queryForList("""
            select setting_key as `key`,setting_name as name,setting_type as type,value_json,enabled,
                   sort_no as `order`,revision,update_by as updatedBy,update_time as updatedAt
            from arc_maintenance_setting
            where (?='' or locate(?,concat(setting_key,' ',setting_name))>0)
              and (?='' or setting_type=?) and (? is null or enabled=?) order by sort_no,setting_key
            """,q,q,clean(type,20),clean(type,20),enabled,enabled);
        rows.forEach(row->{row.put("values",JSON.parseObject(row.remove("value_json").toString()));row.put("enabled",((Number)row.get("enabled")).intValue()==1);});
        return rows;
    }
    @Transactional
    public Map<String,Object> save(Change change) {
        var actor=access.require("config"); if(change==null)throw new ServiceException("配置不能为空");
        String key=clean(change.key(),80),name=clean(change.name(),100),type=clean(change.type(),20);
        if(!key.matches("[a-z][a-z0-9_.]{0,79}") || name.isBlank() || change.enabled()==null || change.order()==null || change.order()<0)
            throw new ServiceException("请填写有效的配置名称、编码和顺序");
        if(BUILTIN_TYPES.containsKey(key)) {
            if(!BUILTIN_TYPES.get(key).equals(type) || !change.enabled())throw new ServiceException("基础规则不可停用或变更类型");
        } else if(!key.matches("business\\.[a-z][a-z0-9_.]{0,69}") || !"CUSTOM".equals(type))throw new ServiceException("自定义参数编码须以 business. 开头");
        Map<String,Object> value=validate(type,change.values());
        var existing=db.queryForList("select revision,value_json from arc_maintenance_setting where setting_key=? for update",key);
        if(existing.isEmpty()) {
            if(BUILTIN_TYPES.containsKey(key)||change.revision()!=null)throw new ServiceException("配置不存在，请刷新");
            db.update("insert into arc_maintenance_setting(setting_key,setting_name,setting_type,value_json,enabled,sort_no,create_by,update_by) values(?,?,?,?,?,?,?,?)",
                key,name,type,JSON.toJSONString(value),change.enabled(),change.order(),actor.name(),actor.name());
        } else if(change.revision()==null || ((Number)existing.get(0).get("revision")).intValue()!=change.revision()) {
            throw new ServiceException("配置已变更，请刷新后重试");
        } else db.update("update arc_maintenance_setting set setting_name=?,value_json=?,enabled=?,sort_no=?,revision=revision+1,update_by=? where setting_key=?",
            name,JSON.toJSONString(value),change.enabled(),change.order(),actor.name(),key);
        db.update("insert into arc_maintenance_event(event_type,object_id,actor_id,actor_name,detail) values('SETTING_SAVED',?,?,?,?)",
            key,actor.id(),actor.name(),JSON.toJSONString(Map.of("before",existing.isEmpty()?Map.of():JSON.parseObject(existing.get(0).get("value_json").toString()),"after",value)));
        return Map.of("key",key,"values",value);
    }
    public static Map<String,Object> validate(String type, Map<String,Object> raw) {
        if(raw==null)throw new ServiceException("请填写配置内容");
        JSONObject v=new JSONObject(raw); var result=new LinkedHashMap<String,Object>();
        try {
            switch(type) {
                case "NUMBERING" -> { var rule=new NumberRule(clean(v.getString("prefix"),16),v.getString("separator"),integer(v,"width",4,10));
                    result.put("prefix",rule.prefix());result.put("separator",rule.separator());result.put("width",rule.width()); }
                case "ARCHIVING" -> result.put("minimumFiles",integer(v,"minimumFiles",1,100));
                case "PRESERVATION" -> {
                    if(!(v.get("scheduled") instanceof Boolean))throw new ServiceException("请选择是否启用定时巡检");
                    result.put("scheduled",v.getBooleanValue("scheduled"));result.put("intervalDays",integer(v,"intervalDays",1,365));
                    result.put("minimumFreeMB",integer(v,"minimumFreeMB",0,1048576)); }
                case "REMINDER" -> result.put("advanceDays",integer(v,"advanceDays",0,3650));
                case "BRANDING" -> {
                    String name=clean(v.getString("name"),40),logo=clean(v.getString("logo"),255);
                    if(name.isBlank() || (!logo.isEmpty() && (!logo.matches("/(img|profile)/[A-Za-z0-9_./-]+\\.(png|jpg|jpeg|gif|webp)") || logo.contains(".."))))
                        throw new ServiceException("名称必填，Logo请选择系统内的图片路径");
                    result.put("name",name);result.put("logo",logo); }
                case "CUSTOM" -> { String text=clean(v.getString("value"),1000); if(text.isBlank())throw new ServiceException("参数值不能为空");result.put("value",text); }
                default -> throw new ServiceException("配置类型无效");
            }
        } catch(NumberFormatException | ClassCastException e) { throw new ServiceException("配置值类型无效"); }
        if(!result.keySet().equals(raw.keySet()))throw new ServiceException("配置包含未支持的字段");
        return result;
    }
    private static int integer(JSONObject value,String key,int min,int max) {
        Object raw=value.get(key);String text=raw==null?"":raw.toString();
        if(!text.matches("0|[1-9][0-9]{0,9}"))throw new ServiceException("数值须为整数");
        long n=Long.parseLong(text);if(n<min||n>max)throw new ServiceException("配置数值超出范围");return (int)n;
    }
    public List<Map<String,Object>> dictionaryTypes() {
        access.requireConfigurationRead();return db.queryForList("select dict_type as code,dict_name as name from sys_dict_type where left(dict_type,4)='arc_' and status='0' order by dict_id");
    }
    public List<Map<String,Object>> dictionaries(String keyword,String type,Boolean enabled) {
        access.requireConfigurationRead();String q=clean(keyword,100),dict=clean(type,100);
        var rows=db.queryForList("""
            select dict_code as id,dict_type as type,dict_label as label,dict_value as value,dict_sort as `order`,status
            from sys_dict_data where left(dict_type,4)='arc_' and (?='' or dict_type=?)
             and (?='' or locate(?,concat(dict_label,' ',dict_value))>0) and (? is null or status=?) order by dict_type,dict_sort,dict_code
            """,dict,dict,q,q,enabled,Boolean.TRUE.equals(enabled)?"0":"1");
        rows.forEach(row->{row.put("enabled","0".equals(row.remove("status")));row.put("revision",fingerprint(row));});return rows;
    }
    @Transactional
    public void saveDictionary(DictChange change) {
        var actor=access.require("config");if(change==null)throw new ServiceException("字典项不能为空");
        String type=clean(change.type(),100),label=clean(change.label(),100),value=clean(change.value(),100);
        if(!type.matches("arc_[a-z0-9_]{1,60}")||label.isBlank()||value.isBlank()||change.enabled()==null||change.order()==null||change.order()<0)
            throw new ServiceException("请填写有效的字典类型、名称、编码和顺序");
        if(db.queryForList("select dict_id from sys_dict_type where dict_type=? and status='0' for update",type).isEmpty())throw new ServiceException("字典类型不存在或已停用");
        if("arc_secret_level".equals(type) && ArchiveSecretLevels.parseCode(value)==null)throw new ServiceException("密级编码须为0至127的整数");
        if("arc_retention_period".equals(type) && !Set.of("永久","未知","无法识别").contains(label) && !label.matches("[1-9][0-9]{0,2}年"))throw new ServiceException("保管期限名称须为“永久”、“未知”或“数字+年”");
        if(!db.queryForList("select dict_code from sys_dict_data where dict_type=? and dict_value=? and (? is null or dict_code<>?)",type,value,change.id(),change.id()).isEmpty())throw new ServiceException("同一字典的编码不可重复");
        if(change.id()==null)db.update("insert into sys_dict_data(dict_sort,dict_label,dict_value,dict_type,is_default,status,create_by,create_time) values(?,?,?,?,'N',?,?,now())",
            change.order(),label,value,type,change.enabled()?"0":"1",actor.name());
        else {
            var before=dictionaries("",type,null).stream().filter(row->((Number)row.get("id")).longValue()==change.id()).findFirst().orElseThrow(()->new ServiceException("字典项不存在"));
            if(!before.get("revision").equals(change.revision()))throw new ServiceException("字典项已变更，请刷新");
            if("arc_retention_period".equals(type) && !before.get("label").equals(label) && db.queryForObject("select count(*) from arc_archive where retention_code=?",Integer.class,value)>0)throw new ServiceException("已使用的期限不可更改含义，请新增编码");
            if(!before.get("value").equals(value))throw new ServiceException("已有字典项的编码不可变更，请新增后停用旧项");
            if(!change.enabled() && Boolean.TRUE.equals(before.get("enabled")) && Set.of("arc_secret_level","arc_retention_period").contains(type)
                && db.queryForObject("select count(*) from sys_dict_data where dict_type=? and status='0'",Integer.class,type)<=1)throw new ServiceException("至少保留一个启用的字典项");
            db.update("update sys_dict_data set dict_label=?,dict_sort=?,status=?,update_by=?,update_time=now() where dict_code=? and dict_type=?",
                label,change.order(),change.enabled()?"0":"1",actor.name(),change.id(),type);
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization(){@Override public void afterCommit(){dictTypes.clearDictCache();}});
    }
    @Transactional public int importDictionaries(List<DictChange> rows) {
        access.require("config");if(rows==null||rows.isEmpty()||rows.size()>1000)throw new ServiceException("每次导入1至1000行");
        for(int i=0;i<rows.size();i++) { if(rows.get(i).id()!=null)throw new ServiceException("导入仅支持新增字典项");
            try {saveDictionary(rows.get(i));}catch(ServiceException e){throw new ServiceException("第"+(i+2)+"行："+e.getMessage()+"，整批未导入");} }
        return rows.size();
    }
    @Transactional public int importSettings(List<Change> rows) {
        access.require("config");if(rows==null||rows.isEmpty()||rows.size()>1000)throw new ServiceException("每次导入1至1000行");
        var seen=new java.util.HashSet<String>();
        for(int i=0;i<rows.size();i++) {
            var row=rows.get(i);if(!seen.add(row.key()))throw new ServiceException("导入包含重复参数");
            Integer revision=db.queryForList("select revision from arc_maintenance_setting where setting_key=?",Integer.class,row.key()).stream().findFirst().orElse(null);
            try {save(new Change(row.key(),row.name(),row.type(),row.values(),row.enabled(),row.order(),revision));}
            catch(ServiceException e){throw new ServiceException("第"+(i+2)+"行："+e.getMessage()+"，整批未导入");}
        }
        return rows.size();
    }
    private static String fingerprint(Map<String,Object> value) {
        try {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(JSON.toJSONString(value).getBytes(StandardCharsets.UTF_8)));}
        catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
    private static String clean(String value,int max) {
        String s=value==null?"":value.strip();if(s.length()>max)throw new ServiceException("输入内容过长");return s;
    }
}
