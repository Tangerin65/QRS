package com.ruoyi.web.controller.archive;

/**
 * 账号密码重置请求体。
 *
 * <p>SysUser#getPassword() 带有 @JsonIgnore，直接把 JSON 反序列化为 SysUser 时
 * password 会被丢弃，导致后端始终收到空密码。这里用独立请求对象只接收
 * userId 和 password，避免改动公共用户实体的序列化规则。</p>
 */
public class ArchivePasswordResetRequest
{
    private Long userId;

    private String password;

    public Long getUserId()
    {
        return userId;
    }

    public void setUserId(Long userId)
    {
        this.userId = userId;
    }

    public String getPassword()
    {
        return password;
    }

    public void setPassword(String password)
    {
        this.password = password;
    }
}
