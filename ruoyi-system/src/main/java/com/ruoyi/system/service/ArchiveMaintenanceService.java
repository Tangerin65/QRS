package com.ruoyi.system.service;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.system.domain.SysOperLog;
import com.ruoyi.system.domain.ArchiveQuery;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ArchiveMaintenanceService {
    public record Filter(String keyword,String type,String status,String dateFrom,String dateTo,String sort,Integer page,Integer pageSize) {}
    public record AlertEvent(long id,String key,String receiverRole,String objectType,String objectId,String title,String message) {}
    private record Clause(String sql,List<Object> args) {}
    private static final Set<String> TYPES=Set.of("BACKUP","VERIFY","RESTORE","INSPECT","RECHECK");
    private static final Set<String> STATUSES=Set.of("PENDING","REQUESTED","APPROVED","RUNNING","SUCCESS","FAILED","CANCELLED");
    private final JdbcTemplate db;
    private final ArchiveMaintenanceAccess access;
    private final ArchivePermissionService permissions;
    private final ArchiveSettingsService settings;
    private final ArchiveStorageFiles files;
    private final ArchiveSnapshotService snapshots;
    private final ArchiveMaintenanceGate gate;
    private final Executor executor;
    private final ISysOperLogService logs;
    private final ApplicationEventPublisher events;
    private final AtomicBoolean scheduled=new AtomicBoolean();
    private volatile LocalDateTime nextReminders=LocalDateTime.MIN;
    public ArchiveMaintenanceService(JdbcTemplate db,ArchiveMaintenanceAccess access,ArchivePermissionService permissions,ArchiveSettingsService settings,
            ArchiveStorageFiles files,ArchiveSnapshotService snapshots,ArchiveMaintenanceGate gate,
            @Qualifier("threadPoolTaskExecutor") Executor executor,ISysOperLogService logs,ApplicationEventPublisher events) {
        this.db=db;this.access=access;this.permissions=permissions;this.settings=settings;this.files=files;this.snapshots=snapshots;this.gate=gate;
        this.executor=executor;this.logs=logs;this.events=events;
    }
    private Clause clause(Filter f) {
        if(f==null)f=new Filter(null,null,null,null,null,null,null,null);
        var args=new ArrayList<Object>();var sql=new StringBuilder(" where 1=1");
        String type=text(f.type()),status=text(f.status()),keyword=text(f.keyword());
        if(keyword.length()>100)throw new ServiceException("关键词最多100个字符");
        if(!type.isEmpty()){if(!TYPES.contains(type))throw new ServiceException("任务类型无效");sql.append(" and job_type=?");args.add(type);}
        if(!status.isEmpty()){if(!STATUSES.contains(status))throw new ServiceException("任务状态无效");sql.append(" and status=?");args.add(status);}
        if(!keyword.isEmpty()){sql.append(" and (locate(?,job_id)>0 or locate(?,actor_name)>0)");args.add(keyword);args.add(keyword);}
        LocalDate from=date(f.dateFrom()),to=date(f.dateTo());if(from!=null&&to!=null&&from.isAfter(to))throw new ServiceException("日期范围无效");
        if(from!=null){sql.append(" and create_time>=?");args.add(Timestamp.valueOf(from.atStartOfDay()));}
        if(to!=null){sql.append(" and create_time<?");args.add(Timestamp.valueOf(to.plusDays(1).atStartOfDay()));}
        return new Clause(sql.toString(),args);
    }
    public Map<String,Object> list(Filter filter) {
        access.require("view");Clause c=clause(filter);int page=filter==null||filter.page()==null?1:Math.max(1,filter.page());
        int size=filter==null||filter.pageSize()==null?15:Math.max(1,Math.min(100,filter.pageSize()));
        long total=db.queryForObject("select count(*) from arc_maintenance_job"+c.sql(),Long.class,c.args().toArray());
        int pages=(int)Math.max(1,(total+size-1)/size);page=Math.min(page,pages);
        var args=new ArrayList<>(c.args());args.add(size);args.add((page-1)*size);
        String order=filter!=null&&"oldest".equals(filter.sort())?"asc":"desc";
        var rows=db.queryForList("select * from arc_maintenance_job"+c.sql()+" order by create_time "+order+",job_id limit ? offset ?",args.toArray());
        rows.forEach(this::decode);return Map.of("rows",rows,"total",total,"page",page,"pages",pages);
    }
    public List<Map<String,Object>> all(Filter filter,String action) {
        access.require(action);Clause c=clause(filter);
        if(db.queryForObject("select count(*) from arc_maintenance_job"+c.sql(),Long.class,c.args().toArray())>50000)throw new ServiceException("结果超过50000条，请缩小查询范围");
        var rows=db.queryForList("select * from arc_maintenance_job"+c.sql()+" order by create_time desc,job_id",c.args().toArray());rows.forEach(this::decode);return rows;
    }
    public Map<String,Object> statistics(Filter filter) {
        access.require("view");Clause c=clause(filter);
        var rows=db.queryForList("select job_type as type,status,count(*) as total from arc_maintenance_job"+c.sql()+" group by job_type,status",c.args().toArray());
        return Map.of("groups",rows,"total",rows.stream().mapToLong(row->((Number)row.get("total")).longValue()).sum());
    }
    public Map<String,Object> detail(String id) {
        access.require("view");var row=job(id);decode(row);
        row.put("events",db.queryForList("select event_type,actor_name,detail,create_time from arc_maintenance_event where object_id=? order by event_id",id));return row;
    }
    private Map<String,Object> job(String id) {
        validateId(id);return db.queryForList("select * from arc_maintenance_job where job_id=?",id).stream().findFirst().orElseThrow(()->new ServiceException("任务不存在"));
    }
    private void decode(Map<String,Object> row) {
        Object result=row.remove("result_json");row.put("result",result==null?Map.of():JSON.parseObject(result.toString()));
    }
    private Map<String,Object> backup(String id) {
        var row=job(id);if(!"BACKUP".equals(row.get("job_type"))||!"SUCCESS".equals(row.get("status")))throw new ServiceException("请选择成功的备份");return row;
    }
    public String start(String type,String source) {
        if(!Set.of("BACKUP","VERIFY","INSPECT").contains(type))throw new ServiceException("任务类型无效");
        var actor=access.require(switch(type){case "BACKUP"->"backup";case "VERIFY"->"verify";default->"inspect";});
        if(type.equals("VERIFY"))backup(source);
        String id=create(type,"PENDING",source,actor);queue(id,actor,null);return id;
    }
    public String requestRestore(String backupId) {
        var actor=access.require("restore");backup(backupId);return create("RESTORE","REQUESTED",backupId,actor);
    }
    @Transactional public void approve(String id,int revision) {
        var actor=access.require("approve");var row=job(id);
        if(!"RESTORE".equals(row.get("job_type"))||!"REQUESTED".equals(row.get("status")))throw new ServiceException("当前任务不可核准");
        if(((Number)row.get("actor_id")).longValue()==actor.id())throw new ServiceException("申请人与核准人须不同");
        if(db.update("update arc_maintenance_job set status='APPROVED',approved_by=?,approved_name=?,approved_time=now(),revision=revision+1 where job_id=? and status='REQUESTED' and revision=?",actor.id(),actor.name(),id,revision)!=1)
            throw new ServiceException("任务已变更，请刷新");
        event("RESTORE_APPROVED",id,actor,Map.of());
    }
    public void executeRestore(String id,String confirmation) {
        var actor=access.require("restore");var row=job(id);
        if(!"RESTORE".equals(row.get("job_type"))||!"APPROVED".equals(row.get("status")))throw new ServiceException("恢复尚未核准或已经执行");
        if(!row.get("source_id").equals(confirmation))throw new ServiceException("请输入所选备份的完整编号");
        if(db.update("update arc_maintenance_job set status='PENDING',revision=revision+1 where job_id=? and status='APPROVED'",id)!=1)throw new ServiceException("任务已变更");
        event("RESTORE_EXECUTED",id,actor,Map.of());queue(id,actor,null);
    }
    public void cancel(String id,int revision) {
        var actor=access.require("restore");
        if(db.update("update arc_maintenance_job set status='CANCELLED',finished_time=now(),revision=revision+1 where job_id=? and revision=? and status in ('REQUESTED','APPROVED','PENDING')",id,revision)!=1)
            throw new ServiceException("仅可撤销尚未执行的任务");
        event("CANCELLED",id,actor,Map.of());
    }
    public String recheck(long itemId,String note) {
        var actor=access.require("resolve");String text=text(note);if(text.isEmpty()||text.length()>500)throw new ServiceException("请填写1至500字处理意见");
        if(db.queryForList("select item_id from arc_maintenance_inspection where item_id=? and outcome='FAILED'",itemId).isEmpty())throw new ServiceException("异常记录不存在");
        String id=create("RECHECK","PENDING",String.valueOf(itemId),actor);queue(id,actor,text);return id;
    }
    private String create(String type,String status,String source,ArchivePermissionService.Actor actor) {
        String id=UUID.randomUUID().toString();db.update("insert into arc_maintenance_job(job_id,job_type,status,source_id,actor_id,actor_name) values(?,?,?,?,?,?)",id,type,status,source,actor.id(),actor.name());
        event("CREATED",id,actor,Map.of("type",type));return id;
    }
    private void queue(String id,ArchivePermissionService.Actor actor,String note) {
        try {executor.execute(()->run(id,actor,note));}
        catch(RuntimeException e){failed(id,actor,new ServiceException("维护队列繁忙，请稍后重试"));}
    }
    private void run(String id,ArchivePermissionService.Actor actor,String note) {
        if(db.update("update arc_maintenance_job set status='RUNNING',started_time=now(),revision=revision+1 where job_id=? and status='PENDING'",id)!=1)return;
        try {
            var row=job(id);String type=row.get("job_type").toString(),source=(String)row.get("source_id");Map<String,Object> result;
            switch(type) {
                case "BACKUP" -> result=snapshots.create(id);
                case "VERIFY" -> {var b=backup(source);result=snapshots.verify(source,JSON.parseObject(b.get("result_json").toString()));}
                case "RESTORE" -> {var b=backup(source);result=snapshots.restore(source,JSON.parseObject(b.get("result_json").toString()));}
                case "INSPECT" -> result=inspect(id,null);
                case "RECHECK" -> {
                    var original=db.queryForList("select * from arc_maintenance_inspection where item_id=?",Long.parseLong(source)).stream().findFirst().orElseThrow(()->new ServiceException("原巡检记录不存在"));
                    result=inspect(id,reference(original));boolean passed=((Number)result.get("failed")).longValue()==0;
                    db.update("insert into arc_maintenance_issue_action(item_id,note,recheck_job_id,passed,actor_id,actor_name) values(?,?,?,?,?,?)",Long.parseLong(source),note,id,passed,actor.id(),actor.name());
                    if(passed){db.update("update arc_maintenance_inspection set resolved=1 where item_id=?",Long.parseLong(source));
                        if(db.queryForObject("select count(*) from arc_maintenance_inspection where job_id=? and outcome='FAILED' and resolved=0",Integer.class,original.get("job_id"))==0)
                            db.update("update arc_maintenance_alert set resolved_time=now() where job_id=? and resolved_time is null",original.get("job_id"));}
                }
                default -> throw new ServiceException("任务类型无效");
            }
            db.update("update arc_maintenance_job set status='SUCCESS',finished_time=now(),result_json=?,revision=revision+1 where job_id=?",JSON.toJSONString(result),id);
            event("COMPLETED",id,actor,result);operation(actor,type,id,true,result);
        } catch(Exception e){failed(id,actor,e);}
    }
    private void failed(String id,ArchivePermissionService.Actor actor,Exception error) {
        String message=error instanceof ServiceException?ArchiveStorageFiles.shortText(error.getMessage()):"执行失败，请检查数据库、维护目录和工具配置";
        LoggerFactory.getLogger(getClass()).error("维护任务失败 {}",id,error);
        if(db.update("update arc_maintenance_job set status='FAILED',finished_time=now(),error_message=?,revision=revision+1 where job_id=? and status in ('PENDING','RUNNING')",message,id)!=1)return;
        event("FAILED",id,actor,Map.of("message",message));operation(actor,"FAILED",id,false,Map.of("message",message));
        alert("FAILED_"+id,id,"JOB",id,"arc_system","ERROR","维护任务失败",message);
    }
    private Map<String,Object> inspect(String id,ArchiveStorageFiles.Reference single) throws Exception {
        gate.beginSnapshot();
        try {
            List<ArchiveStorageFiles.Reference> refs=single==null?files.references():List.of(single);
            int passed=0,failed=0,warnings=0;
            for(var ref:refs) {
                var check=files.check(ref);switch(check.outcome()){case "PASSED"->passed++;case "FAILED"->failed++;default->warnings++;}
                db.update("""
                    insert into arc_maintenance_inspection(job_id,archive_id,file_id,version_no,reference_kind,file_name,store_key,
                     expected_size,expected_sha,actual_size,actual_sha,outcome,issue,format_check) values(?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """,id,ref.archiveId(),ref.fileId(),ref.version(),ref.kind(),ref.name()==null?"":ref.name(),ref.key()==null?"":ref.key(),ref.bytes(),ref.sha256(),check.bytes(),check.sha256(),check.outcome(),check.issue(),check.format());
            }
            long free=java.nio.file.Files.exists(files.uploads())?java.nio.file.Files.getFileStore(files.uploads()).getUsableSpace():java.nio.file.Files.getFileStore(snapshots.root()).getUsableSpace();
            long minimum=settings.values("preservation").getLongValue("minimumFreeMB")*1024*1024;
            if(free<minimum)alert("SPACE_"+id,id,"JOB",id,"arc_system","WARNING","存储空间不足","可用空间低于设置阈值");
            else db.update("update arc_maintenance_alert set resolved_time=now() where left(event_key,6)='SPACE_' and resolved_time is null");
            if(failed>0)alert("INSPECT_"+id,id,"JOB",id,"arc_system","ERROR","保存巡检发现异常",failed+" 个文件引用检查失败");
            return Map.of("checked",refs.size(),"passed",passed,"failed",failed,"warnings",warnings,"freeBytes",free,"minimumFreeBytes",minimum);
        } finally {gate.endSnapshot();}
    }
    private ArchiveStorageFiles.Reference reference(Map<String,Object> row) {
        Long archive=row.get("archive_id")==null?null:((Number)row.get("archive_id")).longValue();long file=((Number)row.get("file_id")).longValue();
        boolean linked=archive!=null&&db.queryForObject("select count(*) from arc_file f join arc_archive a on a.archive_id=f.archive_id where f.file_id=? and a.archive_id=?",Integer.class,file,archive)>0;
        return new ArchiveStorageFiles.Reference(archive,file,((Number)row.get("version_no")).intValue(),row.get("reference_kind").toString(),row.get("file_name").toString(),row.get("store_key").toString(),
            row.get("expected_size")==null?null:((Number)row.get("expected_size")).longValue(),(String)row.get("expected_sha"),linked);
    }
    private Clause itemClause(String id,String outcome,String keyword) {
        job(id);String status=text(outcome),q=text(keyword);
        if(!status.isEmpty()&&!Set.of("PASSED","FAILED","WARNING").contains(status))throw new ServiceException("检查结果无效");
        if(q.length()>200)throw new ServiceException("关键词最多200字");
        var query=new ArchiveQuery();permissions.query(query,ArchivePermissionService.Action.VIEW);
        String visible=query.getParams().get("fullScope").toString();
        // 文件名称的查询范围与展示范围一致，避免通过命中数量推断受限文件名。
        return new Clause(" where i.job_id=? and (?='' or i.outcome=?) and (?='' or locate(?,cast(i.file_id as char))>0 or "
            +"(locate(?,i.file_name)>0 and exists(select 1 from arc_archive a where a.archive_id=i.archive_id and ("+visible+"))))",
            new ArrayList<>(java.util.Arrays.asList(id,status,status,q,q,q)));
    }
    private void maskItems(List<Map<String,Object>> rows,ArchivePermissionService.Actor actor) {
        if(!actor.isAdmin())for(var row:rows) {
            Object archive=row.get("archive_id");
            if(archive==null||!permissions.allowed(((Number)archive).longValue(),ArchivePermissionService.Action.VIEW))row.put("file_name","附件 #"+row.get("file_id"));
        }
    }
    public Map<String,Object> itemPage(String id,String outcome,String keyword,int page,int pageSize) {
        var actor=access.require("view");var c=itemClause(id,outcome,keyword);pageSize=Math.max(1,Math.min(100,pageSize));
        long count=db.queryForObject("select count(*) from arc_maintenance_inspection i"+c.sql(),Long.class,c.args().toArray());
        int pages=(int)Math.max(1,(count+pageSize-1)/pageSize);page=Math.max(1,Math.min(page,pages));
        c.args().add(pageSize);c.args().add((page-1)*pageSize);
        var rows=db.queryForList("select i.* from arc_maintenance_inspection i"+c.sql()+" order by item_id limit ? offset ?",c.args().toArray());
        maskItems(rows,actor);return Map.of("rows",rows,"total",count,"page",page,"pages",pages);
    }
    public List<Map<String,Object>> items(String id,String outcome,String keyword,String action) {
        var actor=access.require(action);var c=itemClause(id,outcome,keyword);
        var rows=db.queryForList("select i.* from arc_maintenance_inspection i"+c.sql()+" order by item_id",c.args().toArray());maskItems(rows,actor);return rows;
    }
    public List<Map<String,Object>> actions(long itemId) {
        access.require("view");return db.queryForList("select note,recheck_job_id,passed,actor_name,create_time from arc_maintenance_issue_action where item_id=? order by action_id",itemId);
    }
    public List<Map<String,Object>> alerts(boolean unread) {
        var actor=access.require("view");var result=db.queryForList("""
            select a.*,r.read_time as personal_read_time from arc_maintenance_alert a
            left join arc_maintenance_alert_read r on r.alert_id=a.alert_id and r.user_id=?
            where (?=0 or r.alert_id is null) order by a.create_time desc,a.alert_id desc limit 1000
            """,actor.id(),unread);
        result.removeIf(row->"ARCHIVE".equals(row.get("object_type"))&&!actor.isAdmin()&&!permissions.allowed(Long.parseLong(row.get("object_id").toString()),ArchivePermissionService.Action.TITLE));
        return result;
    }
    public void readAlert(long id) {
        var actor=access.require("view");
        var row=db.queryForList("select object_type,object_id from arc_maintenance_alert where alert_id=?",id).stream().findFirst().orElseThrow(()->new ServiceException("提醒不存在"));
        if("ARCHIVE".equals(row.get("object_type"))&&!actor.isAdmin()&&!permissions.allowed(Long.parseLong(row.get("object_id").toString()),ArchivePermissionService.Action.TITLE))throw new ServiceException("提醒不存在或无权查看");
        db.update("insert ignore into arc_maintenance_alert_read(alert_id,user_id) values(?,?)",id,actor.id());
    }
    private void alert(String key,String job,String objectType,String objectId,String role,String severity,String title,String message) {
        if(db.update("insert ignore into arc_maintenance_alert(event_key,job_id,object_type,object_id,receiver_role,severity,title,message) values(?,?,?,?,?,?,?,?)",key,job,objectType,objectId,role,severity,title,message)==1) {
            long id=db.queryForObject("select alert_id from arc_maintenance_alert where event_key=?",Long.class,key);
            try {events.publishEvent(new AlertEvent(id,key,role,objectType,objectId,title,message));}
            catch(RuntimeException e){LoggerFactory.getLogger(getClass()).warn("维护提醒已保存，消息订阅方处理失败 {}",id,e);}
        }
    }
    private void event(String type,String id,ArchivePermissionService.Actor actor,Map<String,?> detail) {
        db.update("insert into arc_maintenance_event(event_type,object_id,actor_id,actor_name,detail) values(?,?,?,?,?)",type,id,actor.id(),actor.name(),JSON.toJSONString(detail));
    }
    private void operation(ArchivePermissionService.Actor actor,String type,String id,boolean success,Map<String,?> result) {
        try {var log=new SysOperLog();log.setTitle("系统维护");log.setBusinessType(0);log.setMethod("ArchiveMaintenanceService."+type);
            log.setRequestMethod("JOB");log.setOperatorType(1);log.setOperName(actor.name());log.setOperUrl("/archive/maintenance/jobs/"+id);
            log.setOperParam(JSON.toJSONString(Map.of("jobId",id)));log.setJsonResult(JSON.toJSONString(Map.of("jobId",id,"success",success)));log.setStatus(success?0:1);log.setOperTime(new Date());logs.insertOperlog(log);
        } catch(RuntimeException e){LoggerFactory.getLogger(getClass()).error("维护操作日志写入失败 {}",id,e);}
    }
    @Scheduled(initialDelay=60000,fixedDelay=60000)
    public void periodic() {
        if(!scheduled.compareAndSet(false,true))return;
        try {
            if(db.queryForObject("select count(*) from information_schema.tables where table_schema=database() and table_name='arc_maintenance_job'",Integer.class)==0)return;
            var actor=new ArchivePermissionService.Actor(0,"系统任务",null,Integer.MAX_VALUE,Set.of("arc_system"));
            var config=settings.values("preservation");
            if(config.getBooleanValue("scheduled")&&db.queryForObject("select count(*) from arc_maintenance_job where job_type in ('INSPECT','RECHECK') and status in ('PENDING','RUNNING')",Integer.class)==0) {
                Timestamp last=db.queryForObject("select max(create_time) from arc_maintenance_job where job_type='INSPECT'",Timestamp.class);
                if(last==null||last.toLocalDateTime().plusDays(config.getIntValue("intervalDays")).isBefore(LocalDateTime.now())) {
                    String id=create("INSPECT","PENDING",null,actor);queue(id,actor,null);
                }
            }
            if(LocalDateTime.now().isAfter(nextReminders)) {
                reminders();nextReminders=LocalDateTime.now().plusHours(1);
            }
        } catch(RuntimeException e){LoggerFactory.getLogger(getClass()).warn("维护调度暂未完成",e);}
        finally {scheduled.set(false);}
    }
    public int remindersNow() {access.require("config");return reminders();}
    private int reminders() {
        int days=settings.values("reminder").getIntValue("advanceDays");int count=0;
        for(var row:db.queryForList("select archive_id,archive_code,retention_end_date from arc_archive where archive_status='ARCHIVED' and del_flag='0' and retention_end_date is not null and retention_end_date<=?",java.sql.Date.valueOf(LocalDate.now().plusDays(days)))) {
            String id=row.get("archive_id").toString(),date=row.get("retention_end_date").toString();
            alert("RETENTION_"+id+"_"+date,null,"ARCHIVE",id,"arc_archivist","WARNING","保管期限提醒",row.get("archive_code")+" 将于 "+date+" 到期");count++;
        }
        db.update("""
            update arc_maintenance_alert n left join arc_archive a on n.object_type='ARCHIVE' and n.object_id=cast(a.archive_id as char)
            set n.resolved_time=now() where n.object_type='ARCHIVE' and n.resolved_time is null
             and (a.archive_id is null or a.del_flag<>'0' or a.archive_status<>'ARCHIVED' or a.retention_end_date is null
                  or n.event_key<>concat('RETENTION_',a.archive_id,'_',a.retention_end_date))
            """);
        return count;
    }
    private static String text(String s){return s==null?"":s.strip();}
    private static LocalDate date(String s){if(s==null||s.isBlank())return null;try{return LocalDate.parse(s);}catch(RuntimeException e){throw new ServiceException("日期格式无效");}}
    private static void validateId(String id){try{if(!UUID.fromString(id).toString().equals(id))throw new IllegalArgumentException();}catch(RuntimeException e){throw new ServiceException("任务编号无效");}}
}
