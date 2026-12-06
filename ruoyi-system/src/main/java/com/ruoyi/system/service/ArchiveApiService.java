package com.ruoyi.system.service;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.system.service.support.ArchiveCryptoUtils;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ArchiveApiService {
    public record Client(Long id, String code, String name, Long userId, String contact, String allowedApis,
                         LocalDate expiresOn, String status, String remark, int revision) {}
    public record Filter(String keyword, String status, String clientCode, String apiCode, String result,
                         @org.springframework.format.annotation.DateTimeFormat(iso=org.springframework.format.annotation.DateTimeFormat.ISO.DATE) LocalDate from,
                         @org.springframework.format.annotation.DateTimeFormat(iso=org.springframework.format.annotation.DateTimeFormat.ISO.DATE) LocalDate to, String sort) {}
    public record Endpoint(String code, String name, String method, String path, String description) {}
    public record Identity(long clientId, String code, String name, long userId, int keyVersion) {}
    public static final List<Endpoint> ENDPOINTS = List.of(
        new Endpoint("SEARCH", "档案查询", "GET", "/api/archive/v1/archives", "按关键词、分类和日期筛选，分页返回授权目录"),
        new Endpoint("DETAIL", "档案详情", "GET", "/api/archive/v1/archives/{archiveId}", "读取授权档案及附件目录"),
        new Endpoint("DOWNLOAD", "附件下载", "GET", "/api/archive/v1/archives/{archiveId}/files/{fileId}/versions/{version}/download", "下载已获授权的档案附件原件"));
    private static final Set<String> CODES = Set.of("SEARCH", "DETAIL", "DOWNLOAD");
    private static final String CLIENT_COLUMNS = """
        c.client_id id,c.client_code code,c.client_name name,c.user_id userId,u.login_name userName,
        c.contact,c.allowed_apis allowedApis,date_format(c.expires_at,'%Y-%m-%d') expiresOn,
        c.status,c.remark,c.revision,c.key_version keyVersion,(c.token_digest is not null) keyConfigured,
        (c.expires_at is not null and c.expires_at<current_date()) expired,
        (c.status='active' and c.token_digest is not null and (c.expires_at is null or c.expires_at>=current_date())
            and u.status='0' and u.del_flag='0') usable,
        c.create_by createBy,date_format(c.create_time,'%Y-%m-%d %H:%i:%s') createTime
        """;
    private final JdbcTemplate db;
    public ArchiveApiService(JdbcTemplate db) { this.db = db; }

    public List<Map<String, Object>> users() {
        return db.queryForList("select user_id id,login_name name,user_name displayName from sys_user where status='0' and del_flag='0' and user_id<>1 order by login_name");
    }

    public List<Map<String, Object>> clients(Filter filter) {
        var args = new ArrayList<Object>();
        StringBuilder sql = new StringBuilder("select " + CLIENT_COLUMNS + " from arc_api_client c left join sys_user u on u.user_id=c.user_id where 1=1");
        if (!text(filter.keyword()).isEmpty()) {
            sql.append(" and (locate(?,c.client_name)>0 or locate(?,c.client_code)>0)");
            args.add(text(filter.keyword())); args.add(text(filter.keyword()));
        }
        if (!text(filter.status()).isEmpty()) { sql.append(" and c.status=?"); args.add(filter.status()); }
        String order = switch (text(filter.sort())) { case "code" -> "c.client_code"; case "name" -> "c.client_name";
            case "expiry" -> "c.expires_at,c.client_id"; default -> "c.client_id desc"; };
        sql.append(" order by ").append(order).append(" limit 1001");
        return bounded(db.queryForList(sql.toString(), args.toArray()));
    }

    public Map<String, Object> client(long id) {
        var rows = db.queryForList("select " + CLIENT_COLUMNS + " from arc_api_client c left join sys_user u on u.user_id=c.user_id where c.client_id=?", id);
        if (rows.isEmpty()) throw new ServiceException("调用方不存在");
        return rows.get(0);
    }

    @Transactional
    public void save(Client client, String operator) {
        validate(client);
        if (client.id() == null) {
            if (db.queryForObject("select count(*) from arc_api_client where client_code=?", Integer.class, client.code()) > 0)
                throw new ServiceException("调用方编号已存在");
            db.update("""
                insert into arc_api_client(client_code,client_name,user_id,contact,allowed_apis,expires_at,status,remark,create_by)
                values(?,?,?,?,?,?,?,?,?)
                """, client.code(), client.name().strip(), client.userId(), text(client.contact()), client.allowedApis(),
                expiry(client.expiresOn()), client.status(), text(client.remark()), operator);
        } else {
            var old = client(client.id());
            if (!old.get("code").equals(client.code())) throw new ServiceException("调用方编号创建后不可修改");
            if (db.update("""
                update arc_api_client set client_name=?,user_id=?,contact=?,allowed_apis=?,expires_at=?,status=?,remark=?,
                revision=revision+1,update_by=?,update_time=now() where client_id=? and revision=?
                """, client.name().strip(), client.userId(), text(client.contact()), client.allowedApis(), expiry(client.expiresOn()),
                client.status(), text(client.remark()), operator, client.id(), client.revision()) == 0)
                throw new ServiceException("调用方已被修改，请刷新后重试");
        }
    }

    public void validate(Client c) {
        if (c == null || !text(c.code()).matches("[A-Za-z0-9_-]{3,48}") || text(c.name()).isEmpty() || text(c.name()).length() > 80)
            throw new ServiceException("请填写3至48位调用方编号及80字以内名称");
        if (!Set.of("active", "disabled").contains(text(c.status())) || text(c.contact()).length() > 80 || text(c.remark()).length() > 500)
            throw new ServiceException("调用方状态、联系人或备注无效");
        var apis = List.of(text(c.allowedApis()).split(","));
        if (apis.isEmpty() || !CODES.containsAll(apis) || apis.stream().distinct().count() != apis.size())
            throw new ServiceException("请选择有效且不重复的接口权限");
        if (c.userId() == null || c.userId() == 1 || db.queryForObject("select count(*) from sys_user where user_id=? and status='0' and del_flag='0'", Integer.class, c.userId()) != 1)
            throw new ServiceException("请选择正常的平台业务账号，不能使用内置超级管理员");
    }

    @Transactional
    public void status(long id, int revision, String status, String operator) {
        if (!Set.of("active", "disabled").contains(status)) throw new ServiceException("调用方状态无效");
        if (db.update("update arc_api_client set status=?,revision=revision+1,update_by=?,update_time=now() where client_id=? and revision=?",
                status, operator, id, revision) == 0) throw new ServiceException("调用方已被修改，请刷新后重试");
    }

    @Transactional
    public String rotate(long id, int revision, String operator) {
        byte[] bytes = new byte[32]; new SecureRandom().nextBytes(bytes);
        String key = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        if (db.update("""
            update arc_api_client set token_digest=?,key_version=key_version+1,revision=revision+1,
            update_by=?,update_time=now() where client_id=? and revision=?
            """, ArchiveCryptoUtils.sha256Hex(key), operator, id, revision) == 0)
            throw new ServiceException("调用方已被修改，请刷新后重试");
        return key;
    }

    @Transactional
    public int importClients(List<Client> rows, String operator) {
        if (rows.isEmpty() || rows.size() > 500) throw new ServiceException("每次导入1至500条调用方");
        var codes = new java.util.HashSet<String>();
        for (Client row : rows) {
            validate(row);
            if (!codes.add(row.code())) throw new ServiceException("导入文件中有重复调用方编号");
            if (db.queryForObject("select count(*) from arc_api_client where client_code=?", Integer.class, row.code()) > 0)
                throw new ServiceException("编号 " + row.code() + " 已存在，请在页面修改");
        }
        for (Client row : rows) save(new Client(null,row.code(),row.name(),row.userId(),row.contact(),row.allowedApis(),row.expiresOn(),"disabled",row.remark(),0), operator);
        return rows.size();
    }

    public List<Map<String, Object>> calls(Filter f) {
        var args = new ArrayList<Object>();
        StringBuilder sql = new StringBuilder("""
            select call_id id,client_code clientCode,client_name clientName,api_code apiCode,actor_id userId,
            archive_id archiveId,http_status httpStatus,result,duration_ms durationMs,remote_ip remoteIp,reason,source,
            date_format(create_time,'%Y-%m-%d %H:%i:%s') createTime from arc_api_call where 1=1
            """);
        for (var condition : List.of(new String[]{"client_code",text(f.clientCode())},new String[]{"api_code",text(f.apiCode())},new String[]{"result",text(f.result())})) {
            if (!condition[1].isEmpty()) { sql.append(" and ").append(condition[0]).append("=?"); args.add(condition[1]); }
        }
        if (f.from() != null && f.to() != null && f.from().isAfter(f.to())) throw new ServiceException("开始日期不能晚于结束日期");
        if (f.from() != null) { sql.append(" and create_time>=?"); args.add(Timestamp.valueOf(f.from().atStartOfDay())); }
        if (f.to() != null) { sql.append(" and create_time<date_add(?,interval 1 day)"); args.add(Timestamp.valueOf(f.to().atStartOfDay())); }
        sql.append(" order by ").append("duration".equals(f.sort()) ? "duration_ms desc,call_id desc" : "call_id desc").append(" limit 1001");
        return bounded(db.queryForList(sql.toString(), args.toArray()));
    }

    public Map<String, Object> call(long id) {
        var rows = db.queryForList("select call_id id,client_code clientCode,client_name clientName,api_code apiCode,actor_id userId,archive_id archiveId,http_status httpStatus,result,duration_ms durationMs,remote_ip remoteIp,reason,source,date_format(create_time,'%Y-%m-%d %H:%i:%s') createTime from arc_api_call where call_id=?", id);
        if (rows.isEmpty()) throw new ServiceException("调用记录不存在");
        return rows.get(0);
    }

    public Identity authenticate(String code, String authorization, String apiCode) {
        if (authorization == null || !authorization.startsWith("Bearer ") || authorization.length() > 100)
            throw new ServiceException("调用凭证无效");
        var rows = db.queryForList("""
            select c.client_id,c.client_code,c.client_name,c.user_id,c.key_version,c.allowed_apis
            from arc_api_client c join sys_user u on u.user_id=c.user_id
            where c.client_code=? and c.token_digest=? and c.status='active'
              and (c.expires_at is null or c.expires_at>=current_date()) and u.status='0' and u.del_flag='0'
            """, text(code), ArchiveCryptoUtils.sha256Hex(authorization.substring(7)));
        if (rows.isEmpty()) throw new ServiceException("调用凭证无效、已停用或已过期");
        var row = rows.get(0);
        if (!List.of(row.get("allowed_apis").toString().split(",")).contains(apiCode)) throw new ServiceException("调用方没有此接口权限");
        return new Identity(((Number)row.get("client_id")).longValue(),row.get("client_code").toString(),row.get("client_name").toString(),
            ((Number)row.get("user_id")).longValue(),((Number)row.get("key_version")).intValue());
    }

    public void log(Identity identity, String code, String api, Long archiveId, int status, long duration, String ip, String reason) {
        db.update("""
            insert into arc_api_call(client_code,client_name,api_code,actor_id,archive_id,http_status,result,duration_ms,remote_ip,reason)
            values(?,?,?,?,?,?,?,?,?,?)
            """, cut(text(code),48),identity == null ? "" : identity.name(),api,identity == null ? null : identity.userId(),archiveId,
            status,status < 400 ? "success" : "failure",duration,cut(text(ip),64),cut(text(reason),200));
    }

    private List<Map<String,Object>> bounded(List<Map<String,Object>> rows) {
        if (rows.size() > 1000) throw new ServiceException("结果超过1000条，请缩小查询范围");
        return rows;
    }
    private Timestamp expiry(LocalDate date) { return date == null ? null : Timestamp.valueOf(date.atStartOfDay()); }
    private static String cut(String s, int length) { return s.substring(0,Math.min(s.length(),length)); }
    private static String text(String s) { return s == null ? "" : s.strip(); }
}
