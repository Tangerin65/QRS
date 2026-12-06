package com.ruoyi.system.service;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.system.domain.ArchiveQuery;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ArchiveCollectionService {
    private final JdbcTemplate db;
    private final ArchiveCatalogService catalog;
    private final ArchivePermissionService permissions;
    public ArchiveCollectionService(JdbcTemplate db,ArchiveCatalogService catalog,ArchivePermissionService permissions) {this.db=db;this.catalog=catalog;this.permissions=permissions;}
    private void node(long id,boolean write) {
        permissions.requireFunction(write?"arc:category:manage":"arc:category:view");
        var row=catalog.get(id);if(!Set.of("collection","folder").contains(row.kind()))throw new ServiceException("请选择档案集或逻辑文件夹");
        if(write) {
            var actor=permissions.actor();if(!actor.isAdmin()&&(actor.has("arc_auditor")||(!actor.has("arc_archivist")&&!actor.has("arc_system"))))throw new ServiceException("当前岗位不可维护档案集");
            if(!"active".equals(row.status()))throw new ServiceException("目录已停用");
            for(Long parent=row.parentId();parent!=null;){var value=catalog.get(parent);if(!"active".equals(value.status()))throw new ServiceException("上级目录已停用");parent=value.parentId();}
        }
    }
    private String scope(ArchivePermissionService.Action action) {var query=new ArchiveQuery();permissions.query(query,action);return query.getParams().get("fullScope").toString();}
    public Map<String,Object> list(long id,String keyword,Long categoryId,boolean candidates,int page,int size) {
        return fetch(id,keyword,categoryId,candidates,page,size,ArchivePermissionService.Action.VIEW);
    }
    private Map<String,Object> fetch(long id,String keyword,Long categoryId,boolean candidates,int page,int size,ArchivePermissionService.Action action) {
        node(id,false);String q=keyword==null?"":keyword.strip();if(q.length()>200)throw new ServiceException("关键词最多200字");
        String condition=" from arc_archive a left join arc_category c on c.category_id=a.category_id where a.del_flag='0' and a.archive_status='ARCHIVED' and ("+scope(action)+")"
            +" and (?='' or locate(?,concat(a.title,' ',a.archive_code))>0) and (? is null or a.category_id=?) and "
            +(candidates?"not ":"")+"exists(select 1 from arc_collection_member m where m.collection_id=? and m.archive_id=a.archive_id)";
        var args=new ArrayList<Object>(java.util.Arrays.asList(q,q,categoryId,categoryId,id));
        long total=db.queryForObject("select count(*)"+condition,Long.class,args.toArray());size=Math.max(1,Math.min(size,100));int pages=(int)Math.max(1,(total+size-1)/size);page=Math.max(1,Math.min(page,pages));
        args.add(size);args.add((page-1)*size);
        var rows=db.queryForList("select a.archive_id,a.archive_code,a.title,a.category_id,a.forming_date,c.category_name"+condition+" order by a.archive_id desc limit ? offset ?",args.toArray());
        return Map.of("rows",rows,"total",total,"page",page,"pages",pages);
    }
    @Transactional public int change(long id,List<Long> archiveIds,boolean add) {
        node(id,true);if(archiveIds==null||archiveIds.isEmpty()||archiveIds.size()>200||archiveIds.stream().anyMatch(v->v==null||v<1)||new java.util.HashSet<>(archiveIds).size()!=archiveIds.size())throw new ServiceException("请选择1至200份不同档案");
        db.queryForList("select category_id from arc_category where category_id=? for update",id);var actor=permissions.actor();int count=0;
        for(Long archive:archiveIds.stream().sorted().toList()) {
            permissions.require(archive,ArchivePermissionService.Action.VIEW);
            var row=db.queryForList("select archive_code,archive_status from arc_archive where archive_id=? and del_flag='0' for update",archive).stream().findFirst().orElseThrow(()->new ServiceException("档案不存在或无权操作"));
            if(!"ARCHIVED".equals(row.get("archive_status")))throw new ServiceException("仅可关联已归档档案");
            int changed=add?db.update("insert ignore into arc_collection_member(collection_id,archive_id,create_by) values(?,?,?)",id,archive,actor.name())
                :db.update("delete from arc_collection_member where collection_id=? and archive_id=?",id,archive);
            if(changed>0){count+=changed;db.update("insert into arc_audit_event(archive_id,archive_code,event_type,actor_id,actor_name,detail) values(?,?,?,?,?,?)",archive,row.get("archive_code"),add?"COLLECTION_ADD":"COLLECTION_REMOVE",actor.id(),actor.name(),"[collection:"+id+"] "+(add?"加入档案集":"移出档案集"));}
        }return count;
    }
    @Transactional(readOnly=true)
    public List<Map<String,Object>> export(long id,String keyword,Long categoryId,String action) {
        permissions.requireFunction("print".equals(action)?"archivePrint":"archiveExport");
        node(id,false);var all=new ArrayList<Map<String,Object>>();int page=1;
        do {var data=fetch(id,keyword,categoryId,false,page,100,"print".equals(action)?ArchivePermissionService.Action.PRINT:ArchivePermissionService.Action.EXPORT);@SuppressWarnings("unchecked") var rows=(List<Map<String,Object>>)data.get("rows");all.addAll(rows);
            if(all.size()>50000)throw new ServiceException("结果超过50000条，请缩小范围");if(page>=((Number)data.get("pages")).intValue())break;page++;
        }while(true);return all;
    }
}
