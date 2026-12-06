package com.ruoyi.web.controller.archive;

import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.system.service.ArchiveMaintenanceGate;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class ArchiveMaintenanceWebConfig implements WebMvcConfigurer {
    private final ArchiveMaintenanceGate gate;
    public ArchiveMaintenanceWebConfig(ArchiveMaintenanceGate gate) {this.gate=gate;}
    @Override public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override public boolean preHandle(HttpServletRequest request,HttpServletResponse response,Object handler) {
                if(java.util.Set.of("GET","HEAD","OPTIONS").contains(request.getMethod()) || (request.getServletPath().startsWith("/archive/maintenance")&&!request.getServletPath().endsWith("/branding/logo")))return true;
                if(!gate.enterRequest())throw new ServiceException("系统正在维护，请稍后重试");
                request.setAttribute(ArchiveMaintenanceGate.class.getName(),Boolean.TRUE);return true;
            }
            @Override public void afterCompletion(HttpServletRequest request,HttpServletResponse response,Object handler,Exception error) {
                if(Boolean.TRUE.equals(request.getAttribute(ArchiveMaintenanceGate.class.getName()))) {
                    request.removeAttribute(ArchiveMaintenanceGate.class.getName());gate.leaveRequest();
                }
            }
        }).addPathPatterns("/**").order(-100);
    }
}
