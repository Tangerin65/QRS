package com.ruoyi.web.controller.archive;

import com.ruoyi.common.annotation.Anonymous;
import com.ruoyi.common.core.controller.BaseController;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.system.domain.ArchiveQuery;
import com.ruoyi.system.service.ArchiveApiService;
import com.ruoyi.system.service.ArchiveApiService.Identity;
import com.ruoyi.system.service.ArchivePermissionService;
import com.ruoyi.system.service.ArchivePermissionService.Action;
import com.ruoyi.system.service.ArchiveReadingAccess;
import com.ruoyi.system.service.ArchiveReadingService;
import com.ruoyi.system.service.IArchiveService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.UncheckedIOException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.*;

@Anonymous
@RestController
@RequestMapping("/api/archive/v1/archives")
public class ExternalArchiveApiController extends BaseController {
    private final ArchiveApiService clients;
    private final ArchivePermissionService permissions;
    private final IArchiveService archives;
    private final ArchiveReadingAccess access;
    private final ArchiveReadingService reading;
    public ExternalArchiveApiController(ArchiveApiService clients,ArchivePermissionService permissions,
            IArchiveService archives,ArchiveReadingAccess access,ArchiveReadingService reading) {
        this.clients=clients;this.permissions=permissions;this.archives=archives;this.access=access;this.reading=reading;
    }

    @InitBinder("openQuery")
    public void query(WebDataBinder binder) {
        binder.setAllowedFields("keyword","categoryId","dateFrom","dateTo","pageNum","pageSize","orderByColumn","isAsc");
    }

    @GetMapping
    public AjaxResult list(@ModelAttribute("openQuery") ArchiveQuery query,HttpServletRequest request) {
        return execute("SEARCH",null,request,who -> {
            query.setSearchAttachments(false);
            query.setPageSize(query.getPageSize()==null?20:Math.max(1,Math.min(50,query.getPageSize())));
            var rows=archives.selectArchiveList(query,Action.TITLE);
            return AjaxResult.success(java.util.Map.of("total",getDataTable(rows).getTotal(),
                "rows",rows.stream().map(ArchiveController.SearchRow::from).toList()));
        });
    }

    @GetMapping("/{archiveId}")
    public AjaxResult detail(@PathVariable long archiveId,HttpServletRequest request) {
        return execute("DETAIL",archiveId,request,who -> AjaxResult.success(reading.detail(archiveId,access.actor(who.userId()))));
    }

    @GetMapping("/{archiveId}/files/{fileId}/versions/{version}/download")
    public void download(@PathVariable long archiveId,@PathVariable long fileId,@PathVariable int version,
                         HttpServletRequest request,HttpServletResponse response) {
        execute("DOWNLOAD",archiveId,request,who -> {
            try { ArchiveReadingController.download(reading,archiveId,fileId,version,access.actor(who.userId()),response); }
            catch(IOException e) { throw new UncheckedIOException(e); }
            return null;
        });
    }

    private <T> T execute(String api,Long archiveId,HttpServletRequest request,java.util.function.Function<Identity,T> work) {
        long start=System.nanoTime();Identity who=null;int status=200;String reason="调用成功";
        String code=request.getHeader("X-Client-Id");
        try {
            who=clients.authenticate(code,request.getHeader("Authorization"),api);
            Identity identity=who;
            return permissions.withUser(identity.userId(),() -> work.apply(identity));
        } catch (ServiceException e) {
            status=403;reason=e.getMessage();throw e;
        } catch (RuntimeException e) {
            status=500;reason="接口执行失败";throw e;
        } finally {
            clients.log(who,code,api,archiveId,status,(System.nanoTime()-start)/1_000_000,request.getRemoteAddr(),reason);
        }
    }

    @ExceptionHandler(ServiceException.class)
    public ResponseEntity<AjaxResult> rejected(ServiceException e) {
        var result=AjaxResult.error(e.getMessage());result.put("code",403);
        return ResponseEntity.status(403).body(result);
    }

    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<AjaxResult> failed(RuntimeException e) {
        var result=AjaxResult.error("接口执行失败，请联系管理员查看调用日志");result.put("code",500);
        return ResponseEntity.internalServerError().body(result);
    }
}
