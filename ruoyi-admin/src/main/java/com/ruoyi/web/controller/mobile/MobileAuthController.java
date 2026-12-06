package com.ruoyi.web.controller.mobile;

import java.util.LinkedHashMap;
import java.util.Map;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.ruoyi.common.annotation.Anonymous;
import com.ruoyi.common.exception.ArchiveBizException;
import com.ruoyi.common.utils.StringUtils;
import com.ruoyi.common.constant.Constants;
import com.ruoyi.framework.manager.AsyncManager;
import com.ruoyi.framework.manager.factory.AsyncFactory;
import com.ruoyi.system.service.IArchiveBindingService;

/**
 * M12-B 小程序认证接口。
 *
 * 路径与成员3 的建议契约一致（doc/team/小程序公共部分接入说明.md）：
 *   POST /api/mobile/auth/login    微信免登：code → 未绑定 {bound:false}，已绑定返回会话
 *   POST /api/mobile/auth/logout   撤销 Bearer Token
 *   POST /api/mobile/account/bind  code + userNo + 账号口令 → 首次绑定并返回会话
 *
 * 说明：这些接口按 Anonymous 放行（小程序没有 Shiro 会话），鉴权完全由本控制器用
 * Bearer 令牌完成；因此每个方法内部都必须先校验令牌，不能依赖 Shiro 过滤器。
 *
 * @author member6
 */
@RestController
@RequestMapping("/api/mobile")
public class MobileAuthController extends MobileApiSupport
{
    /** 客户端类型，用于令牌归属以后区分小程序与 PC 扫码 */
    private static final String CLIENT_TYPE = "miniapp";

    private final IArchiveBindingService bindingService;

    //注入小程序认证服务
    public MobileAuthController(IArchiveBindingService bindingService)
    {
        this.bindingService = bindingService;
    }

    //小程序免登并记录成功或失败
    @Anonymous
    @PostMapping("/auth/login")
    public Object login(@RequestBody(required = false) Map<String, String> body)
    {
        String code = body == null ? null : body.get("code");
        try {
            Map<String, Object> session = bindingService.login(code, CLIENT_TYPE);
            boolean bound = session.containsKey("token");
            recordLogin(bound ? session.get("loginName").toString() : "未绑定", bound,
                    bound ? "小程序登录成功" : "小程序未绑定账号");
            return ok(session);
        } catch (RuntimeException e) {
            recordLogin("小程序用户", false, "小程序登录失败：" + e.getMessage());
            throw e;
        }
    }

    //绑定账号并记录登录结果
    @Anonymous
    @PostMapping("/account/bind")
    public Object bind(@RequestBody(required = false) Map<String, String> body)
    {
        if (body == null)
        {
            throw new ArchiveBizException(4001, "请提交绑定所需信息");
        }
        String code = body.get("code");
        String userNo = body.get("userNo");
        // 兼容两种字段名，前端主用 password；userPwd 是老版本兼容写法
        String password = StringUtils.isNotEmpty(body.get("password")) ? body.get("password") : body.get("userPwd");
        try {
            Map<String, Object> session = bindingService.bind(code, userNo, password, CLIENT_TYPE);
            recordLogin(session.get("loginName").toString(), true, "小程序绑定并登录成功");
            return ok("绑定成功", session);
        } catch (RuntimeException e) {
            recordLogin(userNo, false, "小程序绑定登录失败：" + e.getMessage());
            throw e;
        }
    }

    /**
     * 撤销令牌（主动退出）。
     *
     * 请求头：Authorization: Bearer <token>
     */
    @Anonymous
    @PostMapping("/auth/logout")
    public Object logout(HttpServletRequest request)
    {
        String token = bearerToken(request);
        // 令牌为空也返回成功：本地已退出，服务端无需失败告警
        if (StringUtils.isNotEmpty(token))
        {
            bindingService.logout(token);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("revoked", true);
        return ok("已退出登录", data);
    }

    //复用若依异步登录日志，不保存口令和令牌
    private void recordLogin(String account, boolean success, String message) {
        AsyncManager.me().execute(AsyncFactory.recordLogininfor(account,
                success ? Constants.LOGIN_SUCCESS : Constants.LOGIN_FAIL, message));
    }

    /**
     * 从 Authorization 头提取 Bearer 令牌。
     *
     * @param request 当前请求
     * @return 令牌原文，缺失时返回空串
     */
    private static String bearerToken(HttpServletRequest request)
    {
        String header = request.getHeader("Authorization");
        if (StringUtils.isEmpty(header))
        {
            return "";
        }
        String prefix = "Bearer ";
        return header.regionMatches(true, 0, prefix, 0, prefix.length())
                ? StringUtils.strip(header.substring(prefix.length())) : "";
    }
}
